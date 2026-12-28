package uk.me.cormack.lighting7.state

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.routes.performShowStop
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.inStack
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShowOnTest : RouteIntegrationTest() {

    private var now = 0L

    private fun pass(minutes: Long) {
        now += TimeUnit.MINUTES.toNanos(minutes)
    }

    @Before
    fun stepTheClock() {
        state.showOn.nanoClock = { now }
    }

    private fun stack(name: String): Pair<Int, Int> = transaction(state.database) {
        val project = DaoProject[projectId]
        val stack = DaoCueStack.new { this.project = project; this.name = name }
        val cue = DaoCue.new { this.project = project; this.name = "$name cue" }.inStack(stack, sortOrder = 0)
        stack.id.value to cue.id.value
    }

    private fun Pair<Int, Int>.go() = state.show.cueStackManager.activateEntry(state, first, state.entryIdOf(second))

    private fun Pair<Int, Int>.stop() = state.show.cueStackManager.stopStack(state, first)

    private fun saved(): Boolean {
        state.showOn.flush()
        return transaction(state.database) { DaoInstall.all().first().showOn }
    }

    @Test
    fun `a show is on from the first stack, across the gap to the next, until 30 quiet minutes`() {
        val act1 = stack("Act 1")
        assertFalse(state.showOn.isOn())

        act1.go()
        assertTrue(saved())
        pass(90)
        assertTrue(state.showOn.isOn(), "a stack is running, however long")

        act1.stop()
        pass(29)
        assertTrue(state.showOn.isOn())
        val act2 = stack("Act 2")
        act2.go()
        act2.stop()
        pass(29)
        assertTrue(state.showOn.isOn(), "the quiet time counts from the last stack")
        pass(1)
        assertFalse(state.showOn.isOn())
        assertFalse(saved())
    }

    @Test
    fun `Stop ends it though a stack started outside the show still runs`() {
        val outside = stack("Foyer")
        outside.go()

        performShowStop(state, transaction(state.database) { DaoProject[projectId] })

        assertEquals(setOf(outside.first), state.show.cueStackManager.getActiveStackIds())
        assertFalse(state.showOn.isOn())
        assertFalse(saved())
        stack("Next").go()
        assertTrue(state.showOn.isOn())
    }

    @Test
    fun `a restart keeps it, with the quiet time starting again`() {
        val act1 = stack("Act 1")
        act1.go()
        act1.stop()
        pass(29)
        assertTrue(saved())

        val restarted = ShowOn(state).apply { nanoClock = { now }; restore() }

        pass(29)
        assertTrue(restarted.isOn())
        pass(1)
        assertFalse(restarted.isOn())
        restarted.close()
    }

    @Test
    fun `the show's reload after Stop does not start it again`() {
        val outside = stack("Foyer")
        outside.go()
        performShowStop(state, transaction(state.database) { DaoProject[projectId] })

        kotlinx.coroutines.runBlocking { state.projectManager.switchProject(projectId, reload = true) }

        assertEquals(setOf(outside.first), state.show.cueStackManager.getActiveStackIds())
        assertFalse(state.showOn.isOn())
    }
}
