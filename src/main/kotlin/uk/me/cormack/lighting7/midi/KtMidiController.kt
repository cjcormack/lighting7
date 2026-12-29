package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ticker
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import uk.me.cormack.lighting7.dmx.PacketRateCounter
import uk.me.cormack.lighting7.perf.MidiLatencyStage
import uk.me.cormack.lighting7.perf.MidiLatencyTracker
import uk.me.cormack.lighting7.process.timedDispatcher
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Transport implementation backed by an abstracted [MidiSendTarget] / [MidiInputSource]
 * pair. Production wires these to ktmidi's [MidiOutput] / [MidiInput]; tests inject doubles.
 *
 * Concurrency shape mirrors
 * [uk.me.cormack.lighting7.dmx.ArtNetController]:
 * - one dedicated single-thread context per device for the transmission loop
 * - per-[MidiControlKey] conflated channel for outbound queueing (last-write-wins)
 * - a [Channel.CONFLATED] `pendingSignal` acts as the "there's work" flag; on each tick the
 *   loop drains only when this flag is set, so idle ticks do no work
 * - delta suppression against `lastSentBytes` before calling [MidiSendTarget.send]
 * - consecutive-error backoff
 */
@OptIn(DelicateCoroutinesApi::class, ObsoleteCoroutinesApi::class)
class KtMidiController internal constructor(
    override val handle: MidiDeviceHandle,
    private val sendTarget: MidiSendTarget?,
    private val inputSource: MidiInputSource?,
    private val transmitIntervalMs: Long = DEFAULT_TRANSMIT_INTERVAL_MS,
    parentScope: CoroutineScope = GlobalScope,
    // Invoked once when the transmission loop gives up; the registry surfaces a Disconnected
    // event for a port libremidi still lists but can no longer write to. A backstop, not a
    // hot-plug detector: it fires only after 20 consecutive send *failures*, and a send happens
    // only when a value changes — so a surface pulled while nothing moves is never seen here, and
    // a replug gives the device a fresh endpoint that this controller's stale one never writes
    // to at all. Noticing either is CoreMidiHotPlug's job.
    private val onTransmissionGaveUp: (() -> Unit)? = null,
    /** Times each light's and motor's change from queued to sent; null times nothing. */
    private val latencyTracker: MidiLatencyTracker? = null,
) : MidiController {

    companion object {
        /**
         * Every byte in and out of a device, under its own logger name so it can be switched on
         * alone: `uk.me.cormack.lighting7.midi.raw` at DEBUG. What the parser and the router make
         * of the traffic is logged by them; this is the wire itself, for the day a device
         * misbehaves and the question is what it actually sent.
         */
        private val rawLogger = org.slf4j.LoggerFactory.getLogger("uk.me.cormack.lighting7.midi.raw")

        private fun hex(bytes: ByteArray, offset: Int, length: Int): String =
            (offset until offset + length).joinToString(" ") { "%02x".format(bytes[it].toInt() and 0xFF) }

        /** 60 Hz — matches the feel of the ArtNet 25 ms loop, slightly faster to keep LED response crisp. */
        const val DEFAULT_TRANSMIT_INTERVAL_MS: Long = 17L
    }

    private val _input = MutableSharedFlow<ReceivedMidi>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val input: SharedFlow<ReceivedMidi> = _input.asSharedFlow()
    private val inputSeq = AtomicLong()

    override val inboundCcRate: PacketRateCounter = PacketRateCounter()
    override val outboundCcRate: PacketRateCounter = PacketRateCounter()

    private val parser = MidiMessageParser()

    private val perKeyChannels = ConcurrentHashMap<MidiControlKey, Channel<MidiFeedbackMessage>>()

    /**
     * When each key's oldest unsent change was queued, 0 while none waits; stamped before the change is
     * queued. A send racing a drain can go untimed, or leave its stamp to the key's next change, so a
     * figure is at most one tick too long.
     */
    private val queuedAt = ConcurrentHashMap<MidiControlKey, AtomicLong>()
    private val lastSentBytes = ConcurrentHashMap<MidiControlKey, ByteArray>()
    private val pendingSignal = Channel<Unit>(Channel.CONFLATED)

    internal val threadContext = timedDispatcher("MidiThread-${handle.displayKey}")
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val transmitJob: Job
    private var closed = false

    init {
        inputSource?.setListener { bytes, offset, length ->
            if (rawLogger.isDebugEnabled) rawLogger.debug("midi-raw in  {}: {}", handle.displayKey, hex(bytes, offset, length))
            parser.parse(bytes, offset, length) { event ->
                if (event is MidiInputEvent.ControlChange) inboundCcRate.record()
                _input.tryEmit(ReceivedMidi(event, inputSeq.getAndIncrement(), System.nanoTime()))
            }
        }

        transmitJob = if (sendTarget != null) {
            scope.launch(threadContext) { runTransmissionLoop(sendTarget) }
        } else {
            Job().apply { complete() }
        }
    }

    override fun sendFeedback(message: MidiFeedbackMessage) {
        if (closed || sendTarget == null) return
        val key = message.controlKey
        val channel = perKeyChannels.computeIfAbsent(key) { Channel(Channel.CONFLATED) }
        if (latencyTracker != null) queuedAt.computeIfAbsent(key) { AtomicLong() }.compareAndSet(0L, System.nanoTime())
        channel.trySend(message)
        pendingSignal.trySend(Unit)
    }

    override fun invalidateFeedbackCache(key: MidiControlKey) {
        lastSentBytes.remove(key)
    }

    override fun invalidateAllFeedback() {
        lastSentBytes.clear()
    }

    override fun close() {
        if (closed) return
        closed = true
        pendingSignal.close()
        perKeyChannels.values.forEach { it.close() }
        inputSource?.close()
        scope.cancel()
        threadContext.close()
    }

    private suspend fun runTransmissionLoop(target: MidiSendTarget) {
        // Default initialDelayMillis == delayMillis, so a long transmitIntervalMs in tests
        // means the first tick is also far in the future — tests drive drains via flushForTest().
        val tick = ticker(delayMillis = transmitIntervalMs, context = threadContext)
        var consecutiveErrors = 0
        try {
            while (currentCoroutineContext().isActive) {
                val result = tick.receiveCatching()
                if (result.isClosed) break
                try {
                    if (pendingSignal.tryReceive().isSuccess) {
                        drainAndSend(target)
                    }
                    consecutiveErrors = 0
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    consecutiveErrors++
                    if (consecutiveErrors == 1) t.printStackTrace()
                    if (consecutiveErrors > 20) {
                        System.err.println("KtMidiController[${handle.displayKey}] giving up after $consecutiveErrors consecutive errors")
                        onTransmissionGaveUp?.invoke()
                        break
                    }
                    delay(transmitIntervalMs)
                }
            }
        } finally {
            tick.cancel()
        }
    }

    private fun drainAndSend(target: MidiSendTarget) {
        val pending = HashMap<MidiControlKey, MidiFeedbackMessage>()
        val since = HashMap<MidiControlKey, Long>()
        for ((key, channel) in perKeyChannels) {
            val stamp = queuedAt[key]?.getAndSet(0L) ?: 0L
            var latest: MidiFeedbackMessage? = null
            while (true) {
                val result = channel.tryReceive()
                if (result.isSuccess) latest = result.getOrNull()
                else break
            }
            if (latest != null) {
                pending[key] = latest
                if (stamp != 0L) since[key] = stamp
            }
        }

        for ((key, message) in pending) {
            val bytes = message.encode()
            val previous = lastSentBytes[key]
            if (previous != null && previous.contentEquals(bytes)) continue
            if (rawLogger.isDebugEnabled) rawLogger.debug("midi-raw out {}: {}", handle.displayKey, hex(bytes, 0, bytes.size))
            target.send(bytes)
            if (message is MidiFeedbackMessage.ControlChangeFeedback) outboundCcRate.record()
            lastSentBytes[key] = bytes
            val stamp = since[key]
            if (latencyTracker != null && stamp != null) sentStage(message)?.let { latencyTracker.record(it, System.nanoTime() - stamp) }
        }
    }

    private fun sentStage(message: MidiFeedbackMessage): MidiLatencyStage? = when (message) {
        is MidiFeedbackMessage.NoteOnFeedback, is MidiFeedbackMessage.NoteOffFeedback -> MidiLatencyStage.EGRESS_LED_SENT
        is MidiFeedbackMessage.ControlChangeFeedback, is MidiFeedbackMessage.PitchBendFeedback -> MidiLatencyStage.EGRESS_MOTOR_SENT
        is MidiFeedbackMessage.SysExFeedback -> null
    }

    // Test seam — drains deterministically without waiting on the real ticker.
    internal fun flushForTest() {
        val target = sendTarget ?: return
        drainAndSend(target)
    }
}
