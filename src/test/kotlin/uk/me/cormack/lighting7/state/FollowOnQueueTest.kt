package uk.me.cormack.lighting7.state

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import uk.me.cormack.lighting7.testsupport.captureLogs
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class FollowOnQueueTest {
    private val queue = FollowOnQueue()
    private val ran = CopyOnWriteArrayList<String>()

    @After
    fun close() = queue.close()

    /** A piece that runs until the answer is counted down; returns once it has begun. */
    private fun blocked(): CountDownLatch {
        val begun = CountDownLatch(1)
        val release = CountDownLatch(1)
        queue.submit("blocked") { begun.countDown(); release.await(10, TimeUnit.SECONDS); ran += "blocked" }
        assertTrue(begun.await(5, TimeUnit.SECONDS))
        return release
    }

    @Test
    fun `pieces run in order on one thread, off the caller's`() = runBlocking {
        val threads = CopyOnWriteArrayList<Thread>()
        repeat(50) { queue.submit("piece") { ran += "$it"; threads += Thread.currentThread() } }
        assertTrue(queue.finish())
        assertEquals(List(50) { "$it" }, ran.toList())
        assertEquals(1, threads.distinct().size)
        assertFalse(Thread.currentThread() in threads)
    }

    @Test
    fun `a piece that throws is logged and the next runs`() {
        val (_, logged) = captureLogs(FollowOnQueue::class.java.name) {
            queue.submit("the broken piece") { error("no such stack") }
            queue.submit("next") { ran += "next" }
            assertTrue(runBlocking { queue.finish() })
        }
        assertEquals(listOf("next"), ran.toList())
        assertTrue(logged.any { "the broken piece" in it }, logged.toString())
    }

    @Test
    fun `a slow piece is logged and holds up only the queue`() {
        val (_, logged) = captureLogs(FollowOnQueue::class.java.name) {
            val before = System.nanoTime()
            queue.submit("the slow piece") { Thread.sleep(600) }
            queue.submit("next") { ran += "next" }
            assertTrue(System.nanoTime() - before < TimeUnit.MILLISECONDS.toNanos(400), "the caller waited")
            assertTrue(runBlocking { queue.finish() })
        }
        assertEquals(listOf("next"), ran.toList())
        assertTrue(logged.any { "the slow piece" in it }, logged.toString())
    }

    @Test
    fun `finish gives up after its limit`() = runBlocking {
        val release = blocked()
        assertFalse(queue.finish(50.milliseconds))
        release.countDown()
        assertTrue(queue.finish())
    }

    @Test
    fun `drop forgets what waits, lets the running piece end, and takes more`() = runBlocking {
        val release = blocked()
        queue.submit("dropped") { ran += "dropped" }
        queue.drop()
        queue.submit("after") { ran += "after" }
        release.countDown()
        assertTrue(queue.finish())
        assertEquals(listOf("blocked", "after"), ran.toList())
    }

    @Test
    fun `close forgets what waits, returns at once, and takes no more`() {
        val release = blocked()
        queue.submit("dropped") { ran += "dropped" }
        queue.close()
        assertFalse(queue.submit("late") { ran += "late" })
        assertTrue(runBlocking { queue.finish() }, "nothing to wait for")
        release.countDown()
        Thread.sleep(100)
        assertEquals(listOf("blocked"), ran.toList())
    }
}
