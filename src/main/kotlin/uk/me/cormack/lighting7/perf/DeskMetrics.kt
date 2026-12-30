package uk.me.cormack.lighting7.perf

import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.sync.SyncOutcome
import uk.me.cormack.lighting7.sync.SyncTrigger
import uk.me.cormack.lighting7.telemetry.ScriptCacheProbe
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/**
 * The desk's metric recorders (Sentry plan §3.4), written where each thing happens and read only by
 * [MetricsReporter] and, for the transmit beats, [ArtNetStallWatchdog]. A recording is an atomic increment into a structure allocated up front, so the
 * FX tick and ArtNet's send loop can make one per pass: no allocation, no lock, no Sentry. Every
 * attribute comes from the enums and universe numbers here, never a fixture key or uuid.
 */
class DeskMetrics {
    /** One universe's Art-Net frames, taken at controller construction rather than per frame. */
    class ArtNetFrames internal constructor(val universe: Universe) {
        /** How late each frame went out against its deadline. */
        val lateness = LatencyHistogram()
        internal val overruns = AtomicLong()

        /** The loop fell more than a whole interval behind and re-based its deadline. */
        fun overrun() {
            overruns.incrementAndGet()
        }
    }

    private val artNet = ConcurrentHashMap<Universe, ArtNetFrames>()

    fun artNet(universe: Universe): ArtNetFrames = artNet.computeIfAbsent(universe, ::ArtNetFrames)

    internal val artNetUniverses: Collection<ArtNetFrames> get() = artNet.values

    /**
     * Where a frame's time goes, every universe's together: [ArtNetFrames.lateness] says a frame went
     * out late, these whether some universe's frame ran long in one part. Pooled, they cannot say
     * which universe's.
     */
    class ArtNetFrameParts internal constructor() {
        /** Building the frame: the park and hold overlays and every transmit modifier. */
        val compose = LatencyHistogram()

        val send = LatencyHistogram()

        /** Telling the channel listeners what changed, on a frame that changed something and has a listener. */
        val notify = LatencyHistogram()
    }

    val artNetFrame = ArtNetFrameParts()

    /** One running transmit loop's progress, written by the loop and read by [ArtNetStallWatchdog]. Each loop has its own. */
    class TransmitBeat internal constructor(val universe: Universe, val thread: Thread, due: Long) {
        /** The deadline of the frame the loop owes: the current frame's while inside one, else the next. */
        @Volatile
        var dueNanos = due
            private set

        /** When the frame in progress started, or [BETWEEN_FRAMES]. */
        @Volatile
        var frameStartedNanos = BETWEEN_FRAMES
            private set

        fun frameStarted(now: Long) {
            frameStartedNanos = now
        }

        fun frameFinished(nextDue: Long) {
            dueNanos = nextDue
            frameStartedNanos = BETWEEN_FRAMES
        }

        companion object {
            const val BETWEEN_FRAMES = Long.MIN_VALUE
        }
    }

    private val transmitBeats = ConcurrentHashMap.newKeySet<TransmitBeat>()

    /** Called on the transmit thread as its loop starts; pair with [endTransmitBeat] as it ends. */
    fun startTransmitBeat(universe: Universe, thread: Thread, due: Long): TransmitBeat =
        TransmitBeat(universe, thread, due).also { transmitBeats.add(it) }

    fun endTransmitBeat(beat: TransmitBeat) {
        transmitBeats.remove(beat)
    }

    internal val runningTransmitBeats: Collection<TransmitBeat> get() = transmitBeats

    enum class FxLoop(val tag: String) { BEAT("beat"), WALL_CLOCK("wall_clock") }

    private val fxTicks = Array(FxLoop.entries.size) { LatencyHistogram() }

    fun fxTick(loop: FxLoop): LatencyHistogram = fxTicks[loop.ordinal]

    /** How long a [uk.me.cormack.lighting7.dmx.ControllerTransaction]'s commit waited for every universe to take its writes. */
    val dmxApplyWait = LatencyHistogram()

    /** The wait for the pool's one connection, from Hikari ([DbConnectionMetrics]). */
    val dbConnectionWait = LatencyHistogram()

    enum class GcKind(val tag: String) { MINOR("minor"), MAJOR("major") }

    private val gcPauses = Array(GcKind.entries.size) { LatencyHistogram() }

    fun gcPause(kind: GcKind): LatencyHistogram = gcPauses[kind.ordinal]

    /** Sockets past the warm-up gate. */
    val wsClients = AtomicInteger()

    enum class WsDrop(val tag: String) {
        /** Skipped by a DROP_OLDEST flow while the socket was still sending an earlier frame. */
        CONFLATED("conflated"),

        /** Lost to a send that raced the connection closing. */
        CLOSED("closed"),
    }

    private val wsDropped = ConcurrentHashMap<Pair<String, WsDrop>, AtomicLong>()

    /** [type] is an outbound frame's `@SerialName`: a closed set of compiled message types. */
    fun wsDropped(type: String, reason: WsDrop, frames: Long = 1) {
        if (frames > 0) wsDropped.computeIfAbsent(type to reason) { AtomicLong() }.addAndGet(frames)
    }

    internal fun drainWsDropped(): Map<Pair<String, WsDrop>, Long> = drain(wsDropped)

    private val scriptCache = AtomicLongArray(ScriptCacheProbe.Source.entries.size)
    private val scriptsCompiled = AtomicLong()

    fun scriptCache(source: ScriptCacheProbe.Source) {
        scriptCache.incrementAndGet(source.ordinal)
        if (source == ScriptCacheProbe.Source.COMPILED) scriptsCompiled.incrementAndGet()
    }

    /** Every compile the Kotlin compiler ran since the process started; never reset. */
    val compiledTotal: Long get() = scriptsCompiled.get()

    internal fun drainScriptCache(): Map<ScriptCacheProbe.Source, Long> =
        ScriptCacheProbe.Source.entries.associateWith { scriptCache.getAndSet(it.ordinal, 0) }.filterValues { it > 0 }

    private val syncRuns = ConcurrentHashMap<Pair<String, SyncTrigger>, AtomicLong>()

    /** A finished sync run; null [outcome] is one that failed. */
    fun syncRun(outcome: SyncOutcome?, trigger: SyncTrigger) {
        syncRuns.computeIfAbsent((outcome?.name ?: FAILED) to trigger) { AtomicLong() }.incrementAndGet()
    }

    internal fun drainSyncRuns(): Map<Pair<String, SyncTrigger>, Long> = drain(syncRuns)

    /** One sync run's length and its holds of the writer by phase, as `WriterHolds` measured them. */
    @Serializable
    data class SyncRunTiming(
        val projectId: Int,
        val trigger: SyncTrigger,
        /** A [SyncOutcome] name, or `FAILED`. */
        val outcome: String,
        val startedAtEpochMs: Long,
        val durationNanos: Long,
        val longestHoldNanos: Map<String, Long>,
        val totalHoldNanos: Map<String, Long>,
    )

    private val syncTimings = ConcurrentLinkedDeque<SyncRunTiming>()

    /** Keeps the last [RECENT_SYNC_RUNS], for `GET /api/rest/perf/desk`; never sent to Sentry. */
    fun syncRunTimed(timing: SyncRunTiming) {
        syncTimings.addLast(timing)
        while (syncTimings.size > RECENT_SYNC_RUNS) syncTimings.pollFirst()
    }

    /** The most recent sync runs, oldest first. */
    fun recentSyncRuns(): List<SyncRunTiming> = syncTimings.toList()

    enum class OscResult(val tag: String) {
        /** A message from an allowlisted sender, handed to the collector. */
        RECEIVED("received"),

        /** A message the full channel dropped before the collector reached it. */
        DROPPED("dropped"),

        /** A packet from a sender not on the allowlist, dropped unread. */
        REFUSED("refused"),
    }

    private val oscCounts = AtomicLongArray(OscResult.entries.size)

    /** One OSC message (or, for [OscResult.REFUSED], packet) — from the receive threads, so an atomic add and nothing else. */
    fun osc(result: OscResult) {
        oscCounts.incrementAndGet(result.ordinal)
    }

    internal fun drainOsc(): Map<OscResult, Long> =
        OscResult.entries.associateWith { oscCounts.getAndSet(it.ordinal, 0) }.filterValues { it > 0 }

    /** How long each MIDI input event waited between its device's input thread and the surface's collector. */
    val midiQueueWait = LatencyHistogram()

    /** MIDI inputs that arrived with more than a device's usual 256 waiting: none is dropped, but the surface is behind. */
    val midiBacklog = AtomicLong()

    /** How many times each surface press took the writer connection on its own thread ([PressClock]). */
    val pressWriterTakes = EventSamples()

    /** Surface presses that reached a binding since the desk started; never reset. */
    val surfacePresses = AtomicLong()

    /** The writer connections those presses took, in all; never reset. */
    val surfacePressWriterTakes = AtomicLong()

    /** One surface press that reached a binding, and how many times it took the writer. */
    fun surfacePress(writerTakes: Int) {
        surfacePresses.incrementAndGet()
        surfacePressWriterTakes.addAndGet(writerTakes.toLong())
        pressWriterTakes.record(writerTakes.toDouble())
    }

    /** Each GO's duration, from the call to the cue being live. */
    val cueGo = EventSamples()

    enum class BootCache(val tag: String) {
        /** Every script came from a cache. */
        WARM("warm"),

        /** The Kotlin compiler ran at least once. */
        COLD("cold"),
    }

    private val boots = Array(BootCache.entries.size) { EventSamples(capacity = 4) }

    fun boot(cache: BootCache): EventSamples = boots[cache.ordinal]

    private fun <K> drain(counters: ConcurrentHashMap<K, AtomicLong>): Map<K, Long> =
        counters.entries.associate { (key, count) -> key to count.getAndSet(0) }.filterValues { it > 0 }

    companion object {
        /** The process's recorders, which every hook writes to. */
        val global = DeskMetrics()

        private const val FAILED = "FAILED"

        const val RECENT_SYNC_RUNS = 64
    }
}

/**
 * Values of a rare event, each one sent as it was rather than summarised. At most [capacity] are kept
 * between flushes, so a storm of them costs a bounded number of samples.
 */
class EventSamples(private val capacity: Int = 50) {
    private val values = ConcurrentLinkedQueue<Double>()
    private val held = AtomicInteger()

    fun record(value: Double) {
        if (held.incrementAndGet() <= capacity) values.add(value) else held.decrementAndGet()
    }

    internal fun drain(): List<Double> = buildList {
        while (true) {
            add(values.poll() ?: break)
            held.decrementAndGet()
        }
    }
}
