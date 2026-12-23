package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.history.HistoryMove
import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.testsupport.ConnectionHold
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.concurrent.TimeUnit
import kotlin.test.assertNotNull
import kotlin.test.fail

/**
 * A press still waiting for its desk's connection when that desk shuts down waits on for the pool's
 * whole 30 s connection timeout, since closing the pool does not wake it.
 */
class SurfaceLaneTest : RouteIntegrationTest() {

    private val surface = HistorySource.surface("x-touch")

    @Test
    fun `a press stuck on a closed desk's database does not hold up the next desk's`() {
        state.ensureHistory(projectId)
        WriteOrigin.with(WriteOrigin(surface)) {
            transaction(state.database) {
                DaoLook.new { project = DaoProject[projectId]; name = "Wash" }
            }
        }
        val connection = ConnectionHold(state.database).apply { take() }
        try {
            assertNotNull(DefaultSurfaceActions(state).launchHistoryMove(surface, HistoryMove(undo = true)))
            awaitUndoWaitingForConnection()
            tearDownIntegrationTest()
        } finally {
            connection.release()
        }

        setUpIntegrationTest()
        val act1 = transaction(state.database) {
            DaoCueStack.new {
                project = DaoProject[projectId]
                name = "Act 1"; loop = false; type = CueStackType.STACK.name; sortOrder = 0
            }.uuid
        }
        DefaultSurfaceActions(state).record(act1)

        // Short of the 30 s the stuck press waits, by more than the second desk takes to start.
        val recorded = runBlocking {
            withTimeoutOrNull(15_000) { while (transaction(state.database) { DaoCue.count() } == 0L) delay(10) }
        }
        assertNotNull(recorded, "the second desk's Record waited behind the first desk's undo")
    }

    private fun awaitUndoWaitingForConnection() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val waiting = Thread.getAllStackTraces().values.any { frames ->
                frames.any { it.className == "com.zaxxer.hikari.pool.HikariPool" && it.methodName == "getConnection" } &&
                    frames.any { it.methodName == "moveHistory" }
            }
            if (waiting) return
            Thread.sleep(5)
        }
        fail("The undo never waited for the connection")
    }
}
