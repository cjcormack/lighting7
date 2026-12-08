package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.ScheduledExecutorService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The FX engine's wall-clock ticker runs on its own thread, which keeps its own deadlines. */
class FxTimerTest {

    @Test
    fun `the ticker's thread keeps its own timer`() {
        assertTrue(FxEngine.tickerDispatcher.executor is ScheduledExecutorService)
        val thread = runBlocking { withContext(FxEngine.tickerDispatcher) { Thread.currentThread() } }
        assertEquals("fx-timer", thread.name.substringBefore(" @"))
        assertTrue(thread.isDaemon)
    }
}
