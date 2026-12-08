package uk.me.cormack.lighting7.show

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Scripts run, and time their `delay`s, on the show's own runner thread; closing the show cancels them and releases it. */
class ShowRunnerPoolTest : RouteIntegrationTest() {

    @Test
    fun `the runner pool keeps its own timer and is released with the show`() {
        val show = state.show
        assertTrue(show.runnerPool.executor is ScheduledExecutorService)
        val name = runBlocking { withContext(show.runnerPool) { Thread.currentThread().name } }
        assertEquals("lighting-running-pool", name.substringBefore(" @"))

        show.close()
        val executor = show.runnerPool.executor as ExecutorService
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "the runner thread outlived the show")
    }

    @Test
    fun `closing the show cancels a script still waiting`() {
        val show = state.show
        val waiting = CountDownLatch(1)
        val finished = CompletableFuture<Unit>()
        val job = CoroutineScope(show.runnerPool + show.runnerJob).launch {
            try {
                waiting.countDown()
                delay(60_000)
            } finally {
                finished.complete(Unit)
            }
        }
        assertTrue(waiting.await(5, TimeUnit.SECONDS))

        show.close()
        finished.get(5, TimeUnit.SECONDS)
        assertTrue(job.isCancelled)
    }
}
