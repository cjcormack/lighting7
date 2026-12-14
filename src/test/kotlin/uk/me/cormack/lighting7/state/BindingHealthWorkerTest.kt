package uk.me.cormack.lighting7.state

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import org.junit.Test
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertTrue

/**
 * Binding health is re-judged by a background throttle, not in the announcement: a list change is
 * answered within a bounded time, and a burst of them costs far fewer refreshes than announcements.
 */
class BindingHealthWorkerTest : RouteIntegrationTest() {

    private suspend fun awaitRefreshes(atLeast: Long) {
        repeat(100) {
            if (state.bindingHealthRefreshes.get() >= atLeast) return
            delay(20)
        }
    }

    @Test
    fun `a list change is followed by a refresh within a bounded time`() = runBlocking {
        val before = state.bindingHealthRefreshes.get()
        state.show.fixtures.cueStackListChanged()
        awaitRefreshes(before + 1)
        assertTrue(state.bindingHealthRefreshes.get() > before, "health was never re-judged")
    }

    @Test
    fun `a burst of announcements is answered by far fewer refreshes`() = runBlocking {
        delay(200)
        val before = state.bindingHealthRefreshes.get()
        repeat(200) { state.show.fixtures.cueStackListChanged() }
        delay(500)
        val refreshes = state.bindingHealthRefreshes.get() - before
        assertTrue(refreshes >= 1, "the burst was never answered")
        assertTrue(refreshes < 20, "200 announcements cost $refreshes refreshes")
    }
}
