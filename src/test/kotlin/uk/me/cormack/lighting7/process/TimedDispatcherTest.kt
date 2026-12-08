package uk.me.cormack.lighting7.process

import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TimedDispatcherTest {

    @Test
    fun `one thread keeps its own timer, takes the name alone and the given priority`() {
        val dispatcher = timedDispatcher("timed-one", priority = Thread.MAX_PRIORITY)
        try {
            assertTrue(dispatcher.executor is ScheduledExecutorService)
            val thread = runBlocking { withContext(dispatcher) { delay(1); Thread.currentThread() } }
            assertEquals("timed-one", thread.name.substringBefore(" @"))
            assertTrue(thread.isDaemon)
            assertEquals(Thread.MAX_PRIORITY, thread.priority)
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun `several threads are numbered`() {
        val dispatcher = timedDispatcher("timed-pool", threads = 3)
        try {
            assertTrue(dispatcher.executor is ScheduledExecutorService)
            val names = runBlocking {
                (1..12).map {
                    async(dispatcher) { Thread.sleep(20); Thread.currentThread().name.substringBefore(" @") }
                }.awaitAll()
            }.toSet()
            assertEquals(setOf("timed-pool-1", "timed-pool-2", "timed-pool-3"), names)
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun `close releases the threads`() {
        val dispatcher = timedDispatcher("timed-closed")
        runBlocking { withContext(dispatcher) {} }
        dispatcher.close()
        assertTrue((dispatcher.executor as ExecutorService).awaitTermination(5, TimeUnit.SECONDS))
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun `close drops a pending delay rather than resuming it on the closed thread`() {
        val dispatcher = timedDispatcher("timed-pending")
        val waiting = CountDownLatch(1)
        val resumed = AtomicBoolean(false)
        val job = GlobalScope.launch(dispatcher) {
            waiting.countDown()
            delay(60_000)
            resumed.set(true)
        }
        assertTrue(waiting.await(5, TimeUnit.SECONDS))
        val executor = dispatcher.executor as ScheduledThreadPoolExecutor
        val deadline = System.nanoTime() + 5_000_000_000
        while (executor.queue.isEmpty() && System.nanoTime() < deadline) Thread.sleep(1)
        assertTrue(executor.queue.isNotEmpty(), "the delay was never scheduled")
        dispatcher.close()

        assertTrue(
            executor.awaitTermination(5, TimeUnit.SECONDS),
            "the closed thread waited for the pending delay",
        )
        assertTrue(job.isActive, "the coroutine ended without being cancelled")
        assertFalse(resumed.get())
        job.cancel()
        assertTrue(runBlocking { withTimeoutOrNull(5_000) { job.join() } } != null, "a cancel no longer reached it")
        assertFalse(resumed.get())
    }
}
