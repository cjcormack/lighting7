package uk.me.cormack.lighting7.perf

import uk.me.cormack.lighting7.dmx.ArtNetController
import uk.me.cormack.lighting7.dmx.ArtNetTransport
import uk.me.cormack.lighting7.dmx.ChannelChangeListener
import uk.me.cormack.lighting7.dmx.Universe
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A transmit thread held past its deadline is reported once, with what held it, and no more often
 * than the rate limit allows. Real threads, a fake sink.
 */
class ArtNetStallWatchdogTest {
    private class RecordingSink(override var enabled: Boolean = true) : StallSink {
        val reports = CopyOnWriteArrayList<StallReport>()
        override fun send(report: StallReport) {
            reports += report
        }
    }

    private class BlockingTransport : ArtNetTransport {
        @Volatile
        var gate: CountDownLatch? = null
        val blocked = CountDownLatch(1)

        override fun start() {}
        override fun stop() {}

        override fun broadcastDmx(subnet: Int, universe: Int, dmxData: ByteArray) {
            gate?.let {
                blocked.countDown()
                it.await(10, TimeUnit.SECONDS)
            }
        }

        override fun unicastDmx(address: String, subnet: Int, universe: Int, dmxData: ByteArray) =
            broadcastDmx(subnet, universe, dmxData)
    }

    private fun awaitBeats(metrics: DeskMetrics, n: Int) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (metrics.runningTransmitBeats.size < n && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(n, metrics.runningTransmitBeats.size, "running transmit loops")
    }

    @Test
    fun `a blocked send is reported once, inside a frame, with its stack`() {
        val metrics = DeskMetrics()
        val sink = RecordingSink()
        val transport = BlockingTransport()
        val controller = ArtNetController(Universe(0, 3), transport = transport, metrics = metrics)
        // No rate limit, so a second report could only be the same stall's.
        val watchdog = ArtNetStallWatchdog(metrics, sink, minIntervalNanos = 0)
        val gate = CountDownLatch(1)
        try {
            awaitBeats(metrics, 1)
            transport.gate = gate
            assertTrue(transport.blocked.await(5, TimeUnit.SECONDS), "the send blocked")
            // Long enough in the frame that however late it started, the frame is what is holding it.
            Thread.sleep(300)
            watchdog.start()
            val deadline = System.nanoTime() + 5_000_000_000L
            while (sink.reports.isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
            // The stall goes on well past the first report; it must not be reported again.
            Thread.sleep(500)
            assertEquals(1, sink.reports.size, "reports for one stall")

            val stall = sink.reports.single().stalls.single()
            assertEquals(Universe(0, 3), stall.universe)
            assertEquals(TransmitStall.Kind.IN_FRAME, stall.kind)
            assertTrue(stall.overdueMs >= ArtNetStallWatchdog.THRESHOLD_MS, "overdue ${stall.overdueMs} ms")
            assertNotNull(stall.inFrameMs)
            assertTrue(stall.thread.name.startsWith("ArtNetThread-0-3"), "thread ${stall.thread.name}")
            assertTrue(stall.thread.stack.any { it.methodName == "broadcastDmx" }, "stack: ${stall.thread.stack}")
        } finally {
            gate.countDown()
            watchdog.stop()
            controller.close()
        }
        assertTrue(controller.awaitClosed(10_000), "the loop ended")
        assertTrue(metrics.runningTransmitBeats.isEmpty(), "a closed controller's beat is dropped")
    }

    @Test
    fun `a listener waiting on a lock names the lock and its holder`() {
        val metrics = DeskMetrics()
        val sink = RecordingSink()
        val controller = ArtNetController(Universe(0, 4), transport = BlockingTransport(), metrics = metrics)
        val watchdog = ArtNetStallWatchdog(metrics, sink)
        val lock = ReentrantReadWriteLock()
        try {
            awaitBeats(metrics, 1)
            controller.registerListener(object : ChannelChangeListener {
                override fun channelsChanged(changes: Map<Int, UByte>) {
                    lock.read { }
                }
            })
            lock.writeLock().lock()
            try {
                controller.setValue(1, 255u)
                // As in the blocked-send test: long enough in the frame to outweigh a late start.
                Thread.sleep(300)
                val deadline = System.nanoTime() + 5_000_000_000L
                var report: StallReport? = null
                while (report == null && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                    report = watchdog.check()
                }
                val stall = assertNotNull(report).stalls.single()
                assertEquals(TransmitStall.Kind.IN_FRAME, stall.kind)
                assertEquals(Thread.State.WAITING, stall.thread.state)
                assertTrue(stall.thread.waitingOn.orEmpty().contains("ReentrantReadWriteLock"), "waiting on ${stall.thread.waitingOn}")
                assertEquals(Thread.currentThread().name, stall.lockOwner?.name)
                assertTrue(stall.lockOwner!!.holds.any { it.contains("ReentrantReadWriteLock") }, "holds ${stall.lockOwner.holds}")
            } finally {
                lock.writeLock().unlock()
            }
        } finally {
            controller.close()
        }
    }

    @Test
    fun `a loop asleep past its deadline is a late wake-up`() {
        val metrics = DeskMetrics()
        val sink = RecordingSink()
        val sleeper = Thread { runCatching { Thread.sleep(10_000) } }.apply { isDaemon = true; start() }
        try {
            while (sleeper.state != Thread.State.TIMED_WAITING) Thread.sleep(1)
            metrics.startTransmitBeat(Universe(0, 1), sleeper, System.nanoTime() - 1_000_000_000L)
            val stall = assertNotNull(ArtNetStallWatchdog(metrics, sink).check()).stalls.single()
            assertEquals(TransmitStall.Kind.LATE_WAKE_UP, stall.kind)
            assertNull(stall.inFrameMs)
            assertEquals(Thread.State.TIMED_WAITING, stall.thread.state)
            assertTrue(stall.overdueMs >= 1_000, "overdue ${stall.overdueMs} ms")
            assertTrue(sink.reports.single().cpu.machine.let { it == null || it in 0.0..1.0 })
        } finally {
            sleeper.interrupt()
        }
    }

    @Test
    fun `every stalled universe goes in one report, and the next waits out the interval`() {
        val metrics = DeskMetrics()
        val sink = RecordingSink()
        var offset = 0L
        val watchdog = ArtNetStallWatchdog(metrics, sink, clock = { System.nanoTime() + offset })
        val thread = Thread.currentThread()
        val longAgo = System.nanoTime() - 1_000_000_000L
        val a = metrics.startTransmitBeat(Universe(0, 1), thread, longAgo)
        metrics.startTransmitBeat(Universe(0, 2), thread, longAgo)

        assertEquals(2, assertNotNull(watchdog.check()).stalls.size)

        // A new stall inside the interval waits it out, and is sent then if it is still going.
        a.frameFinished(System.nanoTime() - 500_000_000L)
        assertNull(watchdog.check())
        offset = TimeUnit.MILLISECONDS.toNanos(ArtNetStallWatchdog.MIN_INTERVAL_MS + 1_000)
        assertEquals(listOf(Universe(0, 1)), assertNotNull(watchdog.check()).stalls.map { it.universe })

        // Once.
        offset *= 2
        assertNull(watchdog.check())
        assertEquals(2, sink.reports.size)
    }

    @Test
    fun `a stall that ends inside the interval is not sent`() {
        val metrics = DeskMetrics()
        val sink = RecordingSink()
        var offset = 0L
        val watchdog = ArtNetStallWatchdog(metrics, sink, clock = { System.nanoTime() + offset })
        val a = metrics.startTransmitBeat(Universe(0, 1), Thread.currentThread(), System.nanoTime() - 1_000_000_000L)
        assertNotNull(watchdog.check())

        a.frameFinished(System.nanoTime() - 500_000_000L)
        assertNull(watchdog.check())
        offset = TimeUnit.MILLISECONDS.toNanos(ArtNetStallWatchdog.MIN_INTERVAL_MS + 1_000)
        a.frameFinished(System.nanoTime() + offset)
        assertNull(watchdog.check())
        assertEquals(1, sink.reports.size)
    }

    @Test
    fun `a frame that started late is a late wake-up until it has run longer than it was late`() {
        val metrics = DeskMetrics()
        val sink = RecordingSink()
        var offset = 0L
        val watchdog = ArtNetStallWatchdog(metrics, sink, minIntervalNanos = 0, clock = { System.nanoTime() + offset })
        val due = System.nanoTime()
        val beat = metrics.startTransmitBeat(Universe(0, 1), Thread.currentThread(), due)
        beat.frameStarted(due + 140_000_000L)

        offset = 160_000_000L
        assertEquals(TransmitStall.Kind.LATE_WAKE_UP, assertNotNull(watchdog.check()).stalls.single().kind)

        beat.frameFinished(due + 10_000_000L)
        beat.frameStarted(due + 20_000_000L)
        offset = 200_000_000L
        assertEquals(TransmitStall.Kind.IN_FRAME, assertNotNull(watchdog.check()).stalls.single().kind)
    }

    @Test
    fun `nothing is captured or sent while telemetry is off`() {
        val metrics = DeskMetrics()
        val sink = RecordingSink(enabled = false)
        val watchdog = ArtNetStallWatchdog(metrics, sink)
        metrics.startTransmitBeat(Universe(0, 1), Thread.currentThread(), System.nanoTime() - 1_000_000_000L)
        assertNull(watchdog.check())
        assertTrue(sink.reports.isEmpty())

        // Turned on mid-stall, the stall is still reported.
        sink.enabled = true
        assertNotNull(watchdog.check())
    }

    @Test
    fun `the Sentry event carries each stalled thread and its lock holder`() {
        val frame = StackTraceElement("uk.me.cormack.lighting7.dmx.ArtNetController", "sendCurrentValues", "ArtNetController.kt", 500)
        val outer = StackTraceElement("java.lang.Thread", "run", "Thread.java", 1)
        val stalled = CapturedThread(7, "ArtNetThread-0-1", Thread.State.WAITING, listOf(frame, outer), "lock@1", emptyList())
        val owner = CapturedThread(9, "sync", Thread.State.RUNNABLE, listOf(outer), null, listOf("lock@1"))
        val report = StallReport(
            listOf(TransmitStall(Universe(0, 1), TransmitStall.Kind.IN_FRAME, 180.0, 170.0, stalled, owner)),
            CpuLoad(0.5, null),
        )

        val event = SentryStallSink.toEvents(report).single()

        assertEquals(listOf("artnet-stall", "in_frame"), event.fingerprints)
        assertEquals("in_frame", event.getTag("stall.kind"))
        assertEquals(listOf("ArtNetThread-0-1", "sync"), event.threads!!.map { it.name })
        val frames = event.threads!!.first().stacktrace!!.frames!!
        assertEquals(listOf("run", "sendCurrentValues"), frames.map { it.function }, "outermost frame first")
        assertEquals(true, frames.last().isInApp)
        assertEquals(false, frames.first().isInApp)
        @Suppress("UNCHECKED_CAST")
        val context = event.contexts["artnet_stall"] as Map<String, Any?>
        assertEquals(0.5, context["cpu_machine"])
    }

    @Test
    fun `each kind in a report is its own Sentry event`() {
        val thread = CapturedThread(7, "ArtNetThread-0-1", Thread.State.TIMED_WAITING, emptyList(), null, emptyList())
        val report = StallReport(
            listOf(
                TransmitStall(Universe(0, 1), TransmitStall.Kind.IN_FRAME, 300.0, 290.0, thread, null),
                TransmitStall(Universe(0, 2), TransmitStall.Kind.LATE_WAKE_UP, 200.0, null, thread.copy(id = 8), null),
                TransmitStall(Universe(0, 3), TransmitStall.Kind.IN_FRAME, 180.0, 170.0, thread.copy(id = 9), null),
            ),
            CpuLoad(null, null),
        )

        val events = SentryStallSink.toEvents(report)

        assertEquals(listOf(listOf("artnet-stall", "in_frame"), listOf("artnet-stall", "late_wake_up")), events.map { it.fingerprints })
        assertEquals(listOf("2", "1"), events.map { it.getTag("stall.universes") })
    }
}
