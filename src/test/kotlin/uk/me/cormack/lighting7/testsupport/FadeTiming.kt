package uk.me.cormack.lighting7.testsupport

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import uk.me.cormack.lighting7.dmx.ArtNetController
import uk.me.cormack.lighting7.dmx.ArtNetSocket
import uk.me.cormack.lighting7.dmx.ArtNetTransport
import uk.me.cormack.lighting7.dmx.DefaultArtNetTransport
import uk.me.cormack.lighting7.dmx.Universe
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.locks.LockSupport
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * A fade's Art-Net frames, timed, for the tests that hold the show's output to what it is with
 * nothing else running (NFR-SAFE-1, -2): `CloudOutageOutputTimingTest`, `LinkSidecarSafetyTest` and
 * the OSC, Art-Net poller and MCP relay tests that hold their subjects to the same.
 * Wall clock, so each test compares its runs with a baseline it takes itself, under generous margins
 * (`docs/testing-engineering.md` §"Tests that assert real elapsed time").
 *
 * Time the whole process stood still (a GC or safepoint pause, or the OS holding the JVM) is taken out
 * of each fade before it is compared, because it costs a run frames whatever the subject does, but a run
 * may be excused at most [STALL_BUDGET_MS] more than its baseline. A stall only the output sees is
 * left in, so what the subject costs the output still shows.
 */
object FadeTiming {
    const val FADE_MS = 3_000L
    private const val END_MARGIN_MS = 500.0
    private const val GAP_MARGIN_MS = 50.0
    private const val MAX_GAP_MARGIN_MS = 100.0
    private const val FRAME_MARGIN = 5

    /** Above the longest GC pause measured in a fade, a forced full GC of up to 240 ms. */
    const val STALL_BUDGET_MS = 300.0
    private const val PERIOD_NS = ArtNetController.DEFAULT_REFRESH_INTERVAL_MS * 1_000_000L

    /** One frame on the wire: when, and channel 1's value. */
    private data class Sent(val atNanos: Long, val level: Int)

    private class TimedTransport(private val onSend: () -> Unit) : ArtNetTransport {
        val frames = CopyOnWriteArrayList<Sent>()
        override fun start() {}
        override fun stop() {}
        override fun broadcastDmx(subnet: Int, universe: Int, dmxData: ByteArray) {
            onSend()
            frames += Sent(System.nanoTime(), dmxData[0].toInt() and 0xff)
        }
        override fun unicastDmx(address: String, subnet: Int, universe: Int, dmxData: ByteArray) =
            broadcastDmx(0, universe, dmxData)
    }

    /**
     * A thread that does nothing but wake every millisecond, so a wake-up more than [LATE_NS] late is a
     * stall every thread in the process saw. Each is kept as the span it could have fallen in.
     */
    private class StallProbe : AutoCloseable {
        private val stalls = CopyOnWriteArrayList<LongRange>()

        @Volatile
        private var running = true
        private val thread = Thread({
            var last = System.nanoTime()
            while (running) {
                LockSupport.parkNanos(PARK_NS)
                val now = System.nanoTime()
                if (now - last > PARK_NS + LATE_NS) stalls += (last + PARK_NS)..now
                last = now
            }
        }, "fade-stall-probe").apply { isDaemon = true; start() }

        fun stalls(): List<LongRange> = stalls.toList()

        override fun close() {
            running = false
            thread.join(1000)
        }

        companion object {
            const val PARK_NS = 1_000_000L
            const val LATE_NS = 5_000_000L
        }
    }

    /**
     * One fade's measurements, from the write to the first frame at full, with [stalledMs] (the time the
     * probe saw the process stand still) taken out. [sent] is the frames that went out; [frames] adds those
     * a stall cost. [excusedMs] is the stalled time in the gaps the controller dropped frames in: the probe
     * is also late when the machine is merely busy, and only there does taking that time out change a count.
     */
    data class Fade(
        val endMs: Double,
        val frames: Int,
        val p99GapMs: Double,
        val maxGapMs: Double,
        val monotonic: Boolean,
        val sent: Int,
        val stalledMs: Double,
        val excusedMs: Double,
    )

    /** Fade channel 1 from 0 to full over [FADE_MS], running [midway] halfway through. */
    fun fade(midway: () -> Unit = {}): Fade = fade(midway, onSend = {})

    /** As [fade], with [onSend] run on the transmit thread before each frame is taken. */
    internal fun fade(midway: () -> Unit, onSend: () -> Unit): Fade {
        val transport = TimedTransport(onSend)
        return measure(transport, transport.frames, midway)
    }

    /**
     * The same fade sent for real through [socket] to a loopback receiver, each frame timed as it
     * arrives: for what else reads or sends on the socket, `ArtNetPoller` beside a fade.
     */
    fun fadeThrough(socket: ArtNetSocket, midway: () -> Unit = {}): Fade {
        val rx = DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).apply { soTimeout = 50 }
        val frames = CopyOnWriteArrayList<Sent>()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val reader = Thread {
            val buffer = ByteArray(600)
            while (running.get()) {
                val p = DatagramPacket(buffer, buffer.size)
                try {
                    rx.receive(p)
                } catch (_: Exception) {
                    continue
                }
                if (p.length > 18) frames += Sent(System.nanoTime(), buffer[18].toInt() and 0xff)
            }
        }.apply { isDaemon = true; start() }
        try {
            return measure(DefaultArtNetTransport(socket, rx.localPort, InetAddress.getLoopbackAddress()), frames, midway)
        } finally {
            running.set(false)
            reader.join(1000)
            rx.close()
        }
    }

    private fun measure(transport: ArtNetTransport, frames: List<Sent>, midway: () -> Unit): Fade {
        val controller = ArtNetController(Universe(0, 0), transport = transport)
        val probe = StallProbe()
        try {
            runBlocking { withTimeout(2.seconds) { while (frames.size < 4) delay(5) } }
            val start = System.nanoTime()
            controller.setValue(1, 255u, FADE_MS)
            Thread.sleep(FADE_MS / 2)
            midway()
            runBlocking {
                withTimeout(10.seconds) {
                    while (frames.none { it.atNanos > start && it.level == 255 }) delay(5)
                }
            }
            probe.close()
            val during = frames.filter { it.atNanos >= start }
            val end = during.first { it.level == 255 }
            val window = during.filter { it.atNanos <= end.atNanos }
            val monotonic = window.zipWithNext().all { (a, b) -> b.level >= a.level }
            return summarise(start, window.map { it.atNanos }, probe.stalls(), monotonic)
        } finally {
            probe.close()
            controller.close()
        }
    }

    /**
     * Summarise frames sent at [sentAt] after [start], taking [stalls] out: each gap loses the stall time
     * inside it, and is credited the frames the controller dropped for that time, up to the frames the run
     * is short of one every period. The fade is placed by the wall clock, so only stall time in the last gap
     * delays the frame at full.
     */
    internal fun summarise(start: Long, sentAt: List<Long>, stalls: List<LongRange>, monotonic: Boolean): Fade {
        fun stalledIn(from: Long, to: Long) =
            stalls.sumOf { (minOf(to, it.last) - maxOf(from, it.first)).coerceAtLeast(0) }
        // The controller drops frames only once it is more than a period behind (more than three periods
        // since the last frame), and then every frame due in the gap but the one it sends.
        fun dropped(gapNs: Long) = if (gapNs > 3 * PERIOD_NS) gapNs / PERIOD_NS - 1 else 0L

        val end = sentAt.last()
        val pairs = sentAt.zipWithNext()
        val gaps = pairs.map { (a, b) -> b - a - stalledIn(a, b) }
        val credited = pairs.zip(gaps).sumOf { (pair, gap) -> dropped(pair.second - pair.first) - dropped(gap) }
        val short = ((end - start) / PERIOD_NS + 1 - sentAt.size).coerceAtLeast(0)
        val stalled = stalledIn(start, end)
        val excused = pairs.filter { (a, b) -> dropped(b - a) > 0 }.sumOf { (a, b) -> stalledIn(a, b) }
        val stalledAtEnd = pairs.lastOrNull()?.let { (a, b) -> stalledIn(a, b) } ?: 0
        val sorted = gaps.map { it / 1e6 }.sorted()
        return Fade(
            endMs = (end - start - stalledAtEnd) / 1e6,
            frames = sentAt.size + minOf(credited, short).toInt(),
            p99GapMs = sorted[((sorted.size - 1) * 0.99).toInt()],
            maxGapMs = sorted.last(),
            monotonic = monotonic,
            sent = sentAt.size,
            stalledMs = stalled / 1e6,
            excusedMs = excused / 1e6,
        )
    }

    fun assertLike(baseline: Fade, run: Fade, what: String) {
        val both = "($run against $baseline)"
        assertTrue(run.monotonic, "$what: the fade went backwards $both")
        assertTrue(
            run.excusedMs <= baseline.excusedMs + STALL_BUDGET_MS,
            "$what: ${run.excusedMs} ms of dropped frames excused as stalls, baseline ${baseline.excusedMs} ms $both",
        )
        // The controller drops the frames a stall costs rather than bursting them, so a lost frame shows in the count.
        assertTrue(run.frames >= baseline.frames - FRAME_MARGIN, "$what: ${run.frames} frames, baseline ${baseline.frames} $both")
        assertTrue(run.maxGapMs <= baseline.maxGapMs + MAX_GAP_MARGIN_MS, "$what: longest gap ${run.maxGapMs} ms, baseline ${baseline.maxGapMs} ms $both")
        assertTrue(run.endMs <= baseline.endMs + END_MARGIN_MS, "$what: ended at ${run.endMs} ms, baseline ${baseline.endMs} ms $both")
        assertTrue(run.p99GapMs <= baseline.p99GapMs + GAP_MARGIN_MS, "$what: p99 gap ${run.p99GapMs} ms, baseline ${baseline.p99GapMs} ms $both")
    }
}
