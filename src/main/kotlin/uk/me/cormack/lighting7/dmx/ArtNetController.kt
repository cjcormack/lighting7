package uk.me.cormack.lighting7.dmx

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.selects.select
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.process.timedDispatcher
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray
import kotlin.math.max
import kotlin.time.Duration.Companion.nanoseconds

@OptIn(DelicateCoroutinesApi::class)
class ArtNetController(
    override val universe: Universe,
    val address: String? = null,
    refreshIntervalMs: Int = DEFAULT_REFRESH_INTERVAL_MS,
    /**
     * Channel values to seed the buffer with *before* the first frame goes out — the
     * snapshot a fixture reload carries across a controller rebuild.
     *
     * Prefer this to calling [restoreState] after construction: the transmission loop
     * starts transmitting immediately, so a post-construction restore races it and can let
     * one all-zero frame reach the rig before the real values land.
     */
    initialValues: Map<Int, UByte> = emptyMap(),
    private val parkSource: ParkSource? = null,
    private val transport: ArtNetTransport = DefaultArtNetTransport(),
    /**
     * The show's hold (venue plan P5): read once per frame, above every modifier; a parked channel
     * gets through it. Null — tests, and anything built outside a show — is never held.
     */
    private val hold: OutputHold? = null,
    private val metrics: DeskMetrics = DeskMetrics.global,
): DmxController {
    companion object {
        /** Default Art-Net frame interval: 40 Hz. */
        const val DEFAULT_REFRESH_INTERVAL_MS = 25

        /**
         * A full 513-slot DMX512 frame at 250 kbit/s occupies ~22.6 ms on the wire, so a
         * node physically cannot emit more than ~44 frames/sec however fast we feed it —
         * which is also where the Art-Net spec caps a controller. Below this, every extra
         * packet is one the node discards, at a real network and CPU cost now that output
         * is a continuous stream rather than change-driven.
         */
        const val MIN_REFRESH_INTERVAL_MS = 23

        /** Nodes commonly fail-safe after ~4 s of silence; 1 Hz keeps 4x headroom. */
        const val MAX_REFRESH_INTERVAL_MS = 1000

        private const val MAX_CONSECUTIVE_ERRORS = 20

        /** A frame period and the cancel's dispatch, with room to spare; a wedged thread costs this much. */
        const val AWAIT_CLOSED_TIMEOUT_MS = 250L

        private val log = LoggerFactory.getLogger(ArtNetController::class.java)

        private val changerThreads = max(2, Runtime.getRuntime().availableProcessors())

        /**
         * Where every controller's changers run. Not `Dispatchers.Default`: callers block on a write
         * from `Default` workers, some while holding the publish lock others wait on, and a changer
         * that needs one of those workers to accept the write would never run. A plain pool rather
         * than a scheduled one, whose single delay queue makes a write's fan-out to 512 changers
         * several times slower.
         *
         * It and [fadeTimerDispatcher] stay at normal priority, unlike the transmit threads: their
         * work grows with every channel fading, and raised they could take every core from the FX pass.
         */
        internal val changerDispatcher: ExecutorCoroutineDispatcher = run {
            val threads = AtomicInteger()
            Executors.newFixedThreadPool(changerThreads) { r ->
                Thread(r, "ArtNet-changer-${threads.incrementAndGet()}").apply {
                    isDaemon = true
                    // Not inherited from whichever thread, perhaps a transmit thread, grows the pool.
                    priority = Thread.NORM_PRIORITY
                }
            }.asCoroutineDispatcher()
        }

        /** Where the fade tickers time their steps; each step then wakes its changer. */
        internal val fadeTimerDispatcher: ExecutorCoroutineDispatcher =
            timedDispatcher("ArtNet-fade-timer", threads = changerThreads)
    }

    internal val fadeTickMs = 10

    private val frameMetrics = metrics.artNet(universe)
    private val frameParts = metrics.artNetFrame

    private val channelChangeChannels: Map<Int, Channel<ChannelUpdatePayload>>

    /** One changer failing stops only its own channel. */
    private val changerJob = SupervisorJob()
    private val changerScope = CoroutineScope(
        changerJob + changerDispatcher + CoroutineExceptionHandler { context, e ->
            log.error("{} failed; that channel takes no more writes", context[CoroutineName]?.name, e)
        }
    )

    /** Called as a changer takes each write; a test's way to make one fail. */
    @Volatile
    internal var onWriteTaken: ((channelNo: Int) -> Unit)? = null

    @Volatile
    private var refreshInterval: Int =
        refreshIntervalMs.coerceIn(MIN_REFRESH_INTERVAL_MS, MAX_REFRESH_INTERVAL_MS)

    /**
     * Machine-local transmit period, re-read by the transmission loop once per frame, so a
     * change takes effect on the next tick without rebuilding the controller.
     *
     * Clamped on write as well as on construction: the backing value is a machine-local
     * override row a user can hand-edit, and a `1` there would pin a core at 1000 packets
     * per second on this universe.
     */
    var refreshIntervalMs: Int
        get() = refreshInterval
        set(value) {
            refreshInterval = value.coerceIn(MIN_REFRESH_INTERVAL_MS, MAX_REFRESH_INTERVAL_MS)
        }

    override val currentValues = ConcurrentHashMap<Int, UByte>(512)

    /**
     * Per channel, a count of the writes taken for it, its own and a 16-bit fade's on its fine
     * channel: a ramp writes a channel only while the count is the one it started on.
     */
    internal val writeEpochs = AtomicLongArray(513)

    override val held: Boolean get() = hold?.isHeld == true

    /** Built on the [SilentArtNetTransport] (`dmx.mock`): nothing this controller transmits leaves the machine. */
    internal val mockOutput: Boolean get() = transport === SilentArtNetTransport

    private val transmitModifiers = java.util.concurrent.CopyOnWriteArrayList<TransmitModifier>()

    private var previousSentDmxData = ByteArray(512)

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<ChannelChangeListener>()

    private val packetCounter = PacketRateCounter()

    /**
     * The dedicated transmit thread, held as a field so [close] can actually release it.
     * It used to be created inline at the `launch` site, which left no handle to close and
     * leaked a thread — plus a socket and 512 coroutines — on every controller rebuild.
     */
    internal val artNetDispatcher =
        timedDispatcher("ArtNetThread-${universe.subnet}-${universe.universe}", priority = Thread.MAX_PRIORITY)

    /**
     * Assigned synchronously below. If it were assigned from inside the launched coroutine,
     * a construct-then-immediately-close would observe `null` and leak the loop.
     */
    private val transmissionJob: Job

    /**
     * The frame this controller goes out with from now on, whatever is written to its buffer — set
     * by [freeze] as a show is torn down, so nothing the teardown writes (an effect's reset, the FX
     * engine's stop) reaches the wire before the controller's last frame. Park is still overlaid.
     */
    @Volatile
    private var frozenFrame: Map<Int, UByte>? = null

    /** Counted down once the last frame has gone out, so [awaitClosed] can order it before a successor's first. */
    private val finalFrameSent = CountDownLatch(1)

    val packetsPerSecond: Double get() = packetCounter.packetsPerSecond()
    val totalPacketsSent: Long get() = packetCounter.total

    init {
        transport.start()

        // Built synchronously: a write arriving during the construction window must not race
        // an async populate and trip `checkNotNull` in doSetChannelSuspend.
        channelChangeChannels = (1..512).associateWith { settlingChannel() }

        for (channelNo in 1..512) {
            currentValues[channelNo] = 0u
        }
        // Seeded before the loop is launched, so the bootstrap frame carries the restored
        // rig state rather than 512 zeroes.
        for ((channelNo, value) in initialValues) {
            if (channelNo in 1..512) currentValues[channelNo] = value
        }

        // A loop that bails out is logged, not left to the transmit thread's uncaught-exception handler.
        val bailedOut = CoroutineExceptionHandler { _, e ->
            ArtNetLogThread.log { log.error("ArtNet {}:{} stopped transmitting", universe.subnet, universe.universe, e) }
        }
        transmissionJob = GlobalScope.launch(artNetDispatcher + bailedOut) { runTransmissionLoop() }

        // Runs exactly once however the job ends — normal exit, error bail-out, or a cancel
        // that landed before the body ever started. That last case is why this is a
        // completion handler and not a `finally` inside the loop.
        transmissionJob.invokeOnCompletion {
            // One final frame, so whatever was last written actually reaches the wire.
            // `ProjectManager.shutdownShow` freezes every controller on the frame it leaves
            // (a blackout, bar the incoming project's parks, on a switch) and *then* tears
            // them down: without this flush the cancel can beat the next tick and that frame
            // never transmits, leaving any universe the incoming project doesn't cover holding
            // its last look. `Fixtures.register` waits for it ([awaitClosed]) before building a
            // successor. Best-effort — the transport may already be broken if the loop bailed
            // out on repeated errors.
            runCatching { sendCurrentValues() }
            runCatching { transport.stop() }
            artNetDispatcher.close()
            finalFrameSent.countDown()
        }

        channelChangeChannels.forEach { (channelNo, channel) ->
            changerScope.runChannelChangerChannel(channelNo, channel)
        }
    }

    override fun setValues(valuesToSet: List<Pair<Int, ChannelChange>>) {
        runBlocking { setValuesSuspend(valuesToSet) }
    }

    // Writers only update `currentValues`; they never signal the transmission loop. Under
    // continuous streaming the next frame is at most one `refreshIntervalMs` away and goes
    // out whether or not anything changed, so there is nothing to wake.

    override suspend fun setValuesSuspend(valuesToSet: List<Pair<Int, ChannelChange>>) {
        if (valuesToSet.isEmpty()) return

        coroutineScope {
            for ((channelNo, channelChange) in valuesToSet) {
                launch {
                    doSetChannelSuspend(channelNo, channelChange)
                }
            }
        }
    }

    override fun setValue(channelNo: Int, channelChange: ChannelChange) {
        runBlocking {
            doSetChannelSuspend(channelNo, channelChange)
        }
    }

    override fun setValue(channelNo: Int, channelValue: UByte, fadeMs: Long) {
        setValue(channelNo, ChannelChange(channelValue, fadeMs))
    }

    private suspend fun doSetChannelSuspend(channelNo: Int, channelChange: ChannelChange): Boolean {
        if (channelNo < 1 || channelNo > 512) {
            return false
        }
        if (channelChange.newValue < 0u || channelChange.newValue > 255u) {
            return false
        }

        val changeChannel = channelChangeChannels[channelNo]
        checkNotNull(changeChannel)

        val payload = ChannelUpdatePayload(channelChange)
        try {
            changeChannel.send(payload)
        } catch (_: ClosedSendChannelException) {
            // The controller was closed underneath us. Reachable in normal operation: a
            // patch edit rebuilds controllers while the FX engine is still ticking, and
            // this write targets the controller being discarded. Report "not applied"
            // rather than letting it propagate into the FX loop.
            return false
        }
        payload.settled.await()

        return true
    }

    override fun getValue(channelNo: Int): UByte {
        return parkSource?.getParkedValue(universe.universe, channelNo)
            ?: currentValues[channelNo]
            ?: 0u
    }

    override fun restoreState(values: Map<Int, UByte>) {
        for ((channelNo, value) in values) {
            if (channelNo in 1..512) currentValues[channelNo] = value
        }
        // No transmission trigger needed: output is a continuous stream, so the next frame
        // picks this up within one refreshIntervalMs.
        //
        // This does *race* the bootstrap frame, though — the loop starts transmitting as
        // soon as the controller is constructed. To carry state across a controller rebuild
        // without a zero frame escaping first, pass `initialValues` to the constructor
        // instead of restoring afterwards.
    }

    fun registerListener(listener: ChannelChangeListener) {
        listeners.addIfAbsent(listener)
    }

    fun unregisterListener(listener: ChannelChangeListener) {
        listeners.remove(listener)
    }

    override fun addTransmitModifier(modifier: TransmitModifier) {
        if (!transmitModifiers.contains(modifier)) {
            transmitModifiers.add(modifier)
        }
    }

    override fun removeTransmitModifier(modifier: TransmitModifier) {
        transmitModifiers.remove(modifier)
    }

    /**
     * Stop transmitting and release the transmit thread and socket. Idempotent: the
     * project-switch path closes controllers through [Fixtures.register]'s `removeUnused`
     * block and shutdown closes them again through `Show.close()`.
     */
    fun close() {
        transmissionJob.cancel()
        // Closed rather than cancelled, so each changer still applies the write it has buffered;
        // a racing sender gets a ClosedSendChannelException, which `doSetChannelSuspend` turns
        // into `false`. The supervisor completes once every changer has drained.
        channelChangeChannels.values.forEach { it.close() }
        changerJob.complete()
    }

    /**
     * Wait — at most [timeoutMs] — for the last frame [close] sends to have gone out. Without it a
     * controller rebuilt on the same universe can transmit first and the old controller's final
     * frame lands *after* it, putting the old buffer back on the rig for one frame: on a project
     * switch that is a frame of blackout on a channel the incoming project parks. True when the
     * frame went out in time. Call after [close], and never while holding a lock the controller's
     * channel listeners take.
     */
    fun awaitClosed(timeoutMs: Long = AWAIT_CLOSED_TIMEOUT_MS): Boolean =
        finalFrameSent.await(timeoutMs, TimeUnit.MILLISECONDS)

    override fun freeze(values: Map<Int, UByte>?) {
        // Every channel, as the live buffer has: the transmit loop walks the frame's entries, so a
        // channel left out would never reach the wire at all — not even at its park.
        frozenFrame = values?.let { frame -> (1..512).associateWith { frame[it] ?: 0u } }
    }

    /**
     * Continuous streaming: one Art-Net frame for this universe every [refreshIntervalMs],
     * unconditionally, whether or not any channel changed.
     *
     * This used to be change-driven — a 25 ms throttle followed by a block until something
     * wrote — which meant an idle universe transmitted nothing at all. Art-Net is UDP with
     * no retransmission, so a single dropped datagram then left the node holding a stale
     * value until the next time that channel happened to change: a blackout that silently
     * doesn't take on one universe. Streaming repairs any lost frame on the next tick, and
     * is what the node's own continuous DMX512 output expects to be fed.
     */
    private suspend fun runTransmissionLoop() {
        val beat = metrics.startTransmitBeat(universe, Thread.currentThread(), System.nanoTime())
        try {
            transmitFrames(beat)
        } finally {
            metrics.endTransmitBeat(beat)
        }
    }

    private suspend fun transmitFrames(beat: DeskMetrics.TransmitBeat) {
        var consecutiveErrors = 0

        // Absolute deadlines rather than `delay(interval)` after each send: the per-frame
        // work and scheduler jitter would otherwise accumulate into drift. This is the
        // fixed-period semantic the old `ticker(25)` gave us, reimplemented because the
        // period is now mutable and a ticker cannot be retuned in place.
        var nextFrameNanos = beat.dueNanos

        while (currentCoroutineContext().isActive) {
            val frameStarted = System.nanoTime()
            frameMetrics.lateness.record(frameStarted - nextFrameNanos)
            beat.frameStarted(frameStarted)
            try {
                // The first pass is the bootstrap frame, on the dedicated ArtNet thread so
                // it has the same affinity as every subsequent transmit. `sendCurrentValues()`
                // is the only path to `transport.broadcast/unicastDmx`, and it overlays the
                // [parkSource] view — the park bootstrap safety property.
                sendCurrentValues()
                consecutiveErrors = 0
            } catch (e: CancellationException) {
                // close() cancels the job; the generic handler below would otherwise
                // swallow it and retry, leaving the loop running after close().
                throw e
            } catch (e: Exception) {
                if (consecutiveErrors == 0) {
                    e.printStackTrace()
                }
                consecutiveErrors++

                if (consecutiveErrors > MAX_CONSECUTIVE_ERRORS) {
                    // if too many errors, we'll bail out and let this thing stop. A restart of NK is needed.
                    println("ArtNet ${universe.subnet}:${universe.universe} — too many consecutive errors")
                    throw e
                }
            }

            val periodNanos = refreshInterval.toLong() * 1_000_000L
            nextFrameNanos += periodNanos
            val now = System.nanoTime()
            if (nextFrameNanos - now < -periodNanos) {
                // More than a whole period behind: a GC pause, a suspended laptop, or the
                // interval was just shortened. Re-base instead of firing a catch-up burst —
                // after a long stall a naive `next += period` would dump thousands of
                // frames onto the wire as fast as the socket accepted them.
                nextFrameNanos = now + periodNanos
                frameMetrics.overrun()
            }
            beat.frameFinished(nextFrameNanos)
            val sleepNanos = nextFrameNanos - System.nanoTime()
            if (sleepNanos > 0) delay(sleepNanos.nanoseconds)
        }
    }

    private fun CoroutineScope.runChannelChangerChannel(channelNo: Int, channel: Channel<ChannelUpdatePayload>) {
        var isClosed = false

        launch(CoroutineName("ArtNet changer ${universe.subnet}:${universe.universe}/$channelNo")) {
            var tickerState: TickerState? = null

            try {
                while (isActive && !isClosed) {
                    select<Unit> {
                        channel.onReceiveCatching {
                            if (it.isClosed) {
                                isClosed = true
                                return@onReceiveCatching
                            }

                            val result = it.getOrThrow()
                            try {
                                onWriteTaken?.invoke(channelNo)

                                tickerState?.ticker?.cancel()
                                tickerState = null

                                val epoch = writeEpochs.incrementAndGet(channelNo)
                                val fine = result.change.fine?.takeIf { f -> f.channelNo in 1..512 && f.channelNo != channelNo }
                                val fineEpoch = fine?.let { f -> writeEpochs.incrementAndGet(f.channelNo) }

                                val numberOfSteps = if (result.change.fadeMs == 0L) {
                                    1
                                } else {
                                    max(1, (result.change.fadeMs / fadeTickMs).toInt())
                                }

                                if (numberOfSteps > 1) {
                                    tickerState = TickerState(
                                        this@ArtNetController, coroutineContext + fadeTimerDispatcher, channelNo, numberOfSteps,
                                        result, epoch, fineEpoch,
                                    )
                                    if (tickerState!!.setValue(0)) {
                                        tickerState = null
                                    }
                                } else {
                                    currentValues[channelNo] = result.change.newValue
                                    fine?.let { f -> currentValues[f.channelNo] = f.newValue }
                                }
                            } finally {
                                result.settled.complete(Unit)
                            }
                        }

                        if (tickerState != null) {
                            tickerState!!.ticker.onReceive {
                                if (tickerState!!.setValue()) {
                                    tickerState = null
                                }
                            }

                        }
                    }
                }
            } finally {
                // However the changer ends, no later write may wait on it. Closed before it is
                // cancelled, so a racing send gets a ClosedSendChannelException rather than the
                // cancel's CancellationException; the cancel settles what is buffered.
                tickerState?.ticker?.cancel()
                channel.close()
                channel.cancel()
            }
        }
    }

    private fun sendCurrentValues() {
        val started = System.nanoTime()
        val changes = HashMap<Int, UByte>()
        val dmxData = ByteArray(512)

        // Grab the universe park snapshot once per frame: at 40 Hz x 512 channels x N
        // controllers, dropping the per-channel outer-map lookup is meaningful.
        val parkedView = parkSource?.universeView(universe.universe)
        // The show's hold, likewise once per frame (venue plan P5): the reserved channels of a show
        // running against an older pin, and whether it is held outright.
        val reservedView = hold?.reservedView(universe.universe)
        val heldNow = hold?.isHeld == true

        (frozenFrame ?: currentValues).forEach { (channelNo, channelValue) ->
            val parked = parkedView?.get(channelNo)
            val composed = if (parked != null) {
                parked
            } else {
                var v = channelValue
                for (mod in transmitModifiers) v = mod.modify(universe, channelNo, v)
                v
            }
            // A reserved channel is what the wire carries, so the listeners see it too.
            val outputValue = reservedView?.get(channelNo)?.guard(composed) ?: composed
            val byteValue = outputValue.toByte()
            dmxData[channelNo - 1] = byteValue

            if (previousSentDmxData[channelNo - 1] != byteValue) {
                changes[channelNo] = outputValue
            }
        }
        previousSentDmxData = dmxData

        // Held, the wire carries zeros on every channel but a parked one — while the listeners
        // below still hear what the show composed, so every view keeps drawing it. Park gets
        // through: it is the operator's hand on the channel, and a hard-powered fixture parked on
        // a dimmer must not be power-cycled because its show opened behind its venue.
        val wire = if (heldNow) heldFrame(dmxData) else dmxData
        val sending = System.nanoTime()
        frameParts.compose.record(sending - started)
        try {
            if (address == null) {
                transport.broadcastDmx(universe.subnet, universe.universe, wire)
            } else {
                transport.unicastDmx(address, universe.subnet, universe.universe, wire)
            }
        } finally {
            frameParts.send.record(System.nanoTime() - sending)
        }
        packetCounter.record()

        // Load-bearing, not an optimisation. Under continuous streaming this method runs on
        // every tick, so without the guard an idle universe would broadcast a WebSocket
        // channel update to every connected client 40 times a second. `previousSentDmxData`
        // is reassigned above unconditionally, so a repeat frame yields an empty `changes`
        // and no listener call at all.
        if (changes.isNotEmpty() && listeners.isNotEmpty()) {
            val notifying = System.nanoTime()
            try {
                listeners.forEach {
                    it.channelsChanged(changes)
                }
            } finally {
                frameParts.notify.record(System.nanoTime() - notifying)
            }
        }
    }

    /** [composed] with every channel but a parked one zeroed: what a held show puts on the wire. */
    private fun heldFrame(composed: ByteArray): ByteArray {
        val wire = ByteArray(512)
        val parks = parkSource ?: return wire
        for (channelNo in 1..512) {
            if (parks.isParked(universe.universe, channelNo)) wire[channelNo - 1] = composed[channelNo - 1]
        }
        return wire
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ArtNetController

        if (universe != other.universe) return false
        if (address != other.address) return false

        return true
    }

    override fun hashCode(): Int {
        return universe.hashCode()
    }
}

/** A write to one channel; [settled] completes once the changer has taken it or the queue has dropped it. */
internal class ChannelUpdatePayload(val change: ChannelChange) {
    val settled = CompletableDeferred<Unit>()
}

/** A conflated queue, so the last write wins; a write it drops is settled, or its caller waits forever. */
internal fun settlingChannel(): Channel<ChannelUpdatePayload> =
    Channel(Channel.CONFLATED) { dropped -> dropped.settled.complete(Unit) }
