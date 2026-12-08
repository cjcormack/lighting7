package uk.me.cormack.lighting7.dmx

import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uk.me.cormack.lighting7.testsupport.RecordingTransport
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The transmit and fade timer threads time their own `delay`s. A dispatcher whose executor is not a
 * [ScheduledExecutorService] has every `delay` timed by kotlinx's one shared `DefaultExecutor` thread,
 * so any stall there holds every universe's frame.
 */
class ArtNetDispatcherTest {

    private data class ThreadFacts(val name: String, val daemon: Boolean, val priority: Int)

    /** Debug mode, on under the tests, appends the running coroutine to a thread's name. */
    private fun currentThreadFacts() =
        Thread.currentThread().let { ThreadFacts(it.name.substringBefore(" @"), it.isDaemon, it.priority) }

    @Test
    fun `the transmit thread keeps its own timer, its name and the top priority`() {
        val controller = ArtNetController(Universe(0, 2), transport = RecordingTransport())
        try {
            assertTrue(controller.artNetDispatcher.executor is ScheduledExecutorService)
            val facts = runBlocking { withContext(controller.artNetDispatcher) { currentThreadFacts() } }
            assertEquals(ThreadFacts("ArtNetThread-0-2", daemon = true, priority = Thread.MAX_PRIORITY), facts)
        } finally {
            controller.close()
        }
    }

    @Test
    fun `the changers run on their own pool at normal priority`() {
        val facts = runBlocking { withContext(ArtNetController.changerDispatcher) { currentThreadFacts() } }
        assertTrue(facts.name.matches(Regex("ArtNet-changer-\\d+")), facts.name)
        assertTrue(facts.daemon)
        assertEquals(Thread.NORM_PRIORITY, facts.priority)
    }

    @Test
    fun `the fade timer threads keep their own timer at normal priority`() {
        assertTrue(ArtNetController.fadeTimerDispatcher.executor is ScheduledExecutorService)
        val facts = runBlocking { withContext(ArtNetController.fadeTimerDispatcher) { currentThreadFacts() } }
        assertTrue(facts.name.matches(Regex("ArtNet-fade-timer-\\d+")), facts.name)
        assertTrue(facts.daemon)
        assertEquals(Thread.NORM_PRIORITY, facts.priority)
    }

    @Test
    fun `close releases the transmit thread`() {
        val controller = ArtNetController(Universe(0, 0), transport = RecordingTransport())
        controller.close()
        assertTrue(controller.awaitClosed(5_000))
        val executor = controller.artNetDispatcher.executor as ExecutorService
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "the transmit thread outlived close()")
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun `frames keep coming while kotlinx's shared timer thread is blocked`() {
        val transport = RecordingTransport()
        val controller = ArtNetController(Universe(0, 0), transport = transport)
        val blocking = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            runBlocking {
                withTimeoutOrNull(5_000) { transport.frames.receive() } ?: error("no first frame")

                // An Unconfined coroutine resumes on the thread that times its delay: here kotlinx's
                // `DefaultExecutor`, which it then holds until released.
                GlobalScope.launch(Dispatchers.Unconfined) {
                    delay(1)
                    blocking.countDown()
                    release.await(BLOCK_MS, TimeUnit.MILLISECONDS)
                }
                assertTrue(blocking.await(5, TimeUnit.SECONDS), "DefaultExecutor never ran the blocker")
                while (transport.frames.tryReceive().isSuccess) continue

                // runBlocking's own event loop times these waits, not DefaultExecutor.
                val windowStart = System.nanoTime()
                var last = windowStart
                var longestGapMs = 0L
                var frames = 0
                while (true) {
                    val leftMs = WINDOW_MS - (System.nanoTime() - windowStart) / 1_000_000
                    if (leftMs <= 0) break
                    withTimeoutOrNull(leftMs) { transport.frames.receive() } ?: break
                    val now = System.nanoTime()
                    longestGapMs = maxOf(longestGapMs, (now - last) / 1_000_000)
                    last = now
                    frames++
                }
                longestGapMs = maxOf(longestGapMs, (System.nanoTime() - last) / 1_000_000)

                assertTrue(frames >= 5, "only $frames frames in ${WINDOW_MS} ms while DefaultExecutor was blocked")
                assertTrue(longestGapMs < 400, "a ${longestGapMs} ms gap between frames while DefaultExecutor was blocked")
            }
        } finally {
            release.countDown()
            controller.close()
        }
    }

    private companion object {
        /** How long `DefaultExecutor` is held; longer than [WINDOW_MS], so the whole window is blocked. */
        const val BLOCK_MS = 1_500L
        const val WINDOW_MS = 800L
    }
}
