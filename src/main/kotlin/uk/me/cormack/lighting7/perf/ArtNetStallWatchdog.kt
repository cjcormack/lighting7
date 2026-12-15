package uk.me.cormack.lighting7.perf

import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.protocol.Message
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import io.sentry.protocol.SentryThread
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.dmx.Universe
import java.lang.management.ManagementFactory
import java.lang.management.ThreadInfo
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Each thread's state and the holder of the lock it waits on, with no stack, which needs no safepoint. */
internal fun mxLockOwners(ids: LongArray): List<ThreadInfo?> =
    ManagementFactory.getThreadMXBean().getThreadInfo(ids, 0).toList()

/**
 * Each thread's stack and the monitors it holds, all from one safepoint. Never asks for locked
 * synchronizers: finding those walks the whole heap with every thread paused.
 */
internal fun mxStacks(ids: LongArray): List<ThreadInfo?> {
    val bean = ManagementFactory.getThreadMXBean()
    return bean.getThreadInfo(ids, bean.isObjectMonitorUsageSupported, false).toList()
}

// Named into the telemetry package, whose loggers never reach Sentry.
private val logger = LoggerFactory.getLogger("uk.me.cormack.lighting7.telemetry.ArtNetStallWatchdog")

/** One transmit thread found stalled, as captured while the stall was happening. */
data class TransmitStall(
    val universe: Universe,
    val kind: Kind,
    /** How long past its deadline the frame the loop owes is. */
    val overdueMs: Double,
    /** How long the frame in progress has run, or null when the loop was between frames. */
    val inFrameMs: Double?,
    val thread: CapturedThread,
    /** The thread holding the lock [thread] waits on, if the JVM can name one. */
    val lockOwner: CapturedThread?,
) {
    enum class Kind(val tag: String) {
        /** The frame has run longer than it started late: composing, sending or notifying held it. */
        IN_FRAME("in_frame"),

        /** The loop is asleep past its deadline, or woke later than its frame has since run: its thread was not run in time. */
        LATE_WAKE_UP("late_wake_up"),
    }
}

data class CapturedThread(
    val id: Long,
    val name: String,
    val state: Thread.State,
    val stack: List<StackTraceElement>,
    /** The lock this thread waits on, as the JVM names it. */
    val waitingOn: String?,
    /** The monitors this thread holds; not its `java.util.concurrent` locks. */
    val monitorsHeld: List<String>,
)

/** Machine-wide and desk-process CPU, each 0–1, or null where the platform can't say. */
data class CpuLoad(val machine: Double?, val process: Double?)

data class StallReport(val stalls: List<TransmitStall>, val cpu: CpuLoad)

/** Where a report goes: Sentry, or a test's list. */
interface StallSink {
    val enabled: Boolean

    fun send(report: StallReport)
}

object SentryStallSink : StallSink {
    override val enabled: Boolean get() = Sentry.isEnabled()

    override fun send(report: StallReport) {
        toEvents(report).forEach { Sentry.captureEvent(it) }
    }

    /** One event per kind, so each kind is its own Sentry issue. */
    internal fun toEvents(report: StallReport): List<SentryEvent> =
        report.stalls.groupBy { it.kind }.map { (kind, stalls) -> toEvent(kind, stalls, report.cpu) }

    private fun toEvent(kind: TransmitStall.Kind, stalls: List<TransmitStall>, cpu: CpuLoad): SentryEvent =
        SentryEvent().apply {
            level = SentryLevel.WARNING
            this.logger = ArtNetStallWatchdog::class.java.name
            message = Message().apply { formatted = "Art-Net transmit stalled (${kind.tag})" }
            fingerprints = listOf("artnet-stall", kind.tag)
            setTag("stall.kind", kind.tag)
            setTag("stall.universes", stalls.size.toString())
            threads = buildList {
                stalls.forEachIndexed { i, stall ->
                    add(sentryThread(stall.thread, current = i == 0))
                    stall.lockOwner?.let { add(sentryThread(it, current = false)) }
                }
            }.distinctBy { it.id }
            contexts.put("artnet_stall", mapOf(
                "cpu_machine" to cpu.machine,
                "cpu_process" to cpu.process,
                "stalls" to stalls.map { stall ->
                    mapOf(
                        "universe" to "${stall.universe.subnet}:${stall.universe.universe}",
                        "kind" to stall.kind.tag,
                        "overdue_ms" to stall.overdueMs,
                        "in_frame_ms" to stall.inFrameMs,
                        "thread" to stall.thread.name,
                        "state" to stall.thread.state.name,
                        "waiting_on" to stall.thread.waitingOn,
                        "monitors_held" to stall.thread.monitorsHeld,
                        "lock_owner" to stall.lockOwner?.name,
                    )
                },
            ))
        }

    private fun sentryThread(captured: CapturedThread, current: Boolean) = SentryThread().apply {
        id = captured.id
        name = captured.name
        state = captured.state.name
        setCurrent(current)
        setCrashed(false)
        // Sentry wants the outermost frame first.
        stacktrace = SentryStackTrace(captured.stack.asReversed().map { element ->
            SentryStackFrame().apply {
                module = element.className
                function = element.methodName
                filename = element.fileName
                lineno = element.lineNumber.takeIf { it >= 0 }
                setInApp(element.className.startsWith(IN_APP_PREFIX))
            }
        })
    }

    private const val IN_APP_PREFIX = "uk.me.cormack.lighting7."
}

/**
 * Reports a stalled Art-Net transmit thread to Sentry while the stall is still happening, with its
 * stack, the lock it waits on and that lock's holder, and CPU load. Each stall is sent at most once,
 * and at most one report goes out every [MIN_INTERVAL_MS]. See docs/observability-engineering.md
 * §"The Art-Net stall watchdog".
 */
class ArtNetStallWatchdog(
    private val metrics: DeskMetrics = DeskMetrics.global,
    private val sink: StallSink = SentryStallSink,
    private val thresholdNanos: Long = TimeUnit.MILLISECONDS.toNanos(THRESHOLD_MS),
    private val minIntervalNanos: Long = TimeUnit.MILLISECONDS.toNanos(MIN_INTERVAL_MS),
    private val clock: () -> Long = System::nanoTime,
    private val lookUpLockOwners: (LongArray) -> List<ThreadInfo?> = ::mxLockOwners,
    private val takeStacks: (LongArray) -> List<ThreadInfo?> = ::mxStacks,
) {
    private val lifecycle = Any()
    private var executor: ScheduledExecutorService? = null

    private val os = ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean

    // Touched only by check(), which runs on one thread at a time.
    private val reportedDue = HashMap<DeskMetrics.TransmitBeat, Long>()
    private var lastReportNanos: Long? = null
    private var lastCpuReadNanos: Long? = null

    fun start() {
        synchronized(lifecycle) {
            if (executor != null) return
            executor = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "artnet-watchdog").apply { isDaemon = true } }
                .also { it.scheduleWithFixedDelay(::tick, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS) }
        }
    }

    fun stop() {
        val stopping = synchronized(lifecycle) { executor.also { executor = null } } ?: return
        stopping.shutdownNow()
        try {
            stopping.awaitTermination(1, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun tick() {
        try {
            check()
        } catch (e: Throwable) {
            logger.warn("Stall check failed: {}", e.toString())
        }
    }

    /** One pass: the report it sent, if any. */
    @Synchronized
    internal fun check(): StallReport? {
        val now = clock()
        keepCpuWindowShort(now)
        val beats = metrics.runningTransmitBeats.toList()
        reportedDue.keys.retainAll(beats.toSet())
        if (!sink.enabled) return null

        val stalled = beats.mapNotNull { beat ->
            val due = beat.dueNanos
            (beat to due).takeIf { now - due > thresholdNanos && reportedDue[beat] != due }
        }
        if (stalled.isEmpty()) return null
        lastReportNanos?.let { if (now - it < minIntervalNanos) return null }

        val captured = capture(stalled).onEach { reportedDue[it.beat] = it.due }.map { it.stall }
            .sortedByDescending { it.overdueMs }
        if (captured.isEmpty()) return null
        lastReportNanos = now
        val report = StallReport(captured, readCpu())
        lastCpuReadNanos = now
        sink.send(report)
        return report
    }

    private class Captured(val beat: DeskMetrics.TransmitBeat, val due: Long, val stall: TransmitStall)

    /**
     * Every stalled thread's stack, and the stacks of the lock holders they wait on, in one call, so
     * the report shows one moment and pauses every thread once. A stack-less lookup first finds the
     * holders. A waiter's holder is read from the stacks' call; if it is not a thread whose stack was
     * taken (the lock changed hands after the lookup), the stall names no holder.
     *
     * Each deadline in [stalled] is the one [check] read, before the start: `frameFinished` moves the
     * deadline first, so if neither has moved once the stacks are taken, the beat's stack is the
     * stall's. A beat that moved is left out, to be looked at again on the next check.
     */
    private fun capture(stalled: List<Pair<DeskMetrics.TransmitBeat, Long>>): List<Captured> {
        val starts = stalled.map { (beat, _) -> beat.frameStartedNanos }
        val ids = stalled.map { (beat, _) -> beat.thread.threadId() }
        val ownerIds = lookUpLockOwners(ids.toLongArray()).mapNotNull { it?.lockOwnerId?.takeIf { id -> id >= 0 } }
            .filter { it !in ids }.distinct()
        val fetched = ids + ownerIds
        val infos = takeStacks(fetched.toLongArray())
        val now = clock()
        val byId = fetched.zip(infos).mapNotNull { (id, info) -> info?.let { id to it } }.toMap()
        return stalled.indices.mapNotNull { i ->
            val (beat, due) = stalled[i]
            val started = starts[i]
            val info = infos[i] ?: return@mapNotNull null
            if (beat.dueNanos != due || beat.frameStartedNanos != started) return@mapNotNull null
            val inFrame = started != DeskMetrics.TransmitBeat.BETWEEN_FRAMES
            val blamesFrame = inFrame && now - started >= started - due
            Captured(beat, due, TransmitStall(
                universe = beat.universe,
                kind = if (blamesFrame) TransmitStall.Kind.IN_FRAME else TransmitStall.Kind.LATE_WAKE_UP,
                overdueMs = (now - due) / 1e6,
                inFrameMs = if (inFrame) (now - started) / 1e6 else null,
                thread = info.toCaptured(),
                lockOwner = byId[info.lockOwnerId]?.toCaptured(),
            ))
        }
    }

    private fun ThreadInfo.toCaptured() = CapturedThread(
        id = threadId,
        name = threadName,
        state = threadState,
        stack = stackTrace.toList(),
        waitingOn = lockName,
        monitorsHeld = lockedMonitors.map { it.toString() },
    )

    /** Both loads measure since the previous read, so reading once a second keeps a stall's read to under a second. */
    private fun keepCpuWindowShort(now: Long) {
        val last = lastCpuReadNanos
        if (last != null && now - last < TimeUnit.MILLISECONDS.toNanos(CPU_READ_MS)) return
        readCpu()
        lastCpuReadNanos = now
    }

    private fun readCpu() = CpuLoad(
        machine = os?.cpuLoad?.takeIf { it >= 0 },
        process = os?.processCpuLoad?.takeIf { it >= 0 },
    )

    companion object {
        const val TICK_MS = 10L

        /** Four frames at the default 25 ms. */
        const val THRESHOLD_MS = 100L

        const val MIN_INTERVAL_MS = 60_000L

        private const val CPU_READ_MS = 1_000L
    }
}
