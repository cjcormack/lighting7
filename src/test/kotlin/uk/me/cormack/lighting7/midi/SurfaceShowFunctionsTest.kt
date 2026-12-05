package uk.me.cormack.lighting7.midi

import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The show's playhead from a surface (busk-surface-mcp plan D10), through [DefaultSurfaceActions]. */
class SurfaceShowFunctionsTest : RouteIntegrationTest() {

    private val manager get() = state.show.cueStackManager
    private val origin = SurfaceDispatch.Origin("x-touch-compact-standard", HistorySource.surface("x-touch"))

    private fun press(does: Does, on: Subject = Subject.None): ActionOutcome =
        SurfaceDispatch(DefaultSurfaceActions(state), state.activeBankState, state.encoderBankState, state.surfaceHolds)
            .dispatch(Binding(does, on), SurfaceDispatch.Input.Press, origin)

    private data class Stack(val id: Int, val uuid: UUID, val entries: List<Int>)

    private fun stack(name: String, order: Int, cues: Int, inRunningOrder: Boolean = true): Stack = transaction(state.database) {
        val project = DaoProject.findById(projectId)!!
        val stack = DaoCueStack.new {
            this.project = project
            this.name = name; loop = false; type = CueStackType.STACK.name; sortOrder = order
            this.inRunningOrder = inRunningOrder
        }
        val entries = (1..cues).map { n ->
            val cue = DaoCue.new { this.project = project; this.name = "$name $n" }
            DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = n.toDouble(); cueNumber = "$n" }.id.value
        }
        Stack(stack.id.value, stack.uuid, entries)
    }

    private fun playhead(): Int? = transaction(state.database) { DaoProject.findById(projectId)!!.activeStackId }

    @Test
    fun `show GO starts the show, steps the playhead stack and crosses when nothing is on deck`() = testApplication {
        mountTestApp(state)
        val act1 = stack("Act 1", 0, cues = 2)
        val act2 = stack("Act 2", 1, cues = 1)

        assertEquals(ActionOutcome.DONE, press(Does.ShowGo))
        assertEquals(act1.id, playhead(), "the show started")
        assertEquals(act1.entries[0], manager.getActiveEntryId(act1.id))

        assertEquals(ActionOutcome.DONE, press(Does.ShowGo))
        assertEquals(act1.entries[1], manager.getActiveEntryId(act1.id), "GO on the playhead's stack")

        assertEquals(ActionOutcome.DONE, press(Does.ShowGo))
        assertEquals(act2.id, playhead(), "nothing on deck: crossed into Act 2")
        assertEquals(act2.entries[0], manager.getActiveEntryId(act2.id))

        assertEquals(ActionOutcome.Done("end of the running order"), press(Does.ShowGo))
        assertEquals(act2.id, playhead(), "the end of the running order goes nowhere")

        assertFalse(press(Does.ShowBack) is ActionOutcome.Refused)

        assertEquals(ActionOutcome.DONE, press(Does.ShowStop))
        assertNull(playhead())
        assertFalse(manager.isStackActive(act2.id))
        assertIs<ActionOutcome.Refused>(press(Does.ShowBack), "no playhead to go back on")
        assertEquals(ActionOutcome.Done("the show was not running"), press(Does.ShowStop))
    }

    @Test
    fun `show GO that cannot cross for any reason but the end of the running order is refused`() = testApplication {
        mountTestApp(state)
        val act1 = stack("Act 1", 0, cues = 1)
        stack("Act 2", 1, cues = 1)
        assertEquals(ActionOutcome.DONE, press(Does.ShowGo))
        assertEquals(act1.id, playhead())
        transaction(state.database) { DaoCueStack.findById(act1.id)!!.inRunningOrder = false }

        val refused = press(Does.ShowGo)
        assertIs<ActionOutcome.Refused>(refused)
        assertEquals(ActionOutcome.GO_REFUSED, refused.code)
        assertEquals(act1.id, playhead())
    }

    @Test
    fun `show select makes a stack the playhead without firing, and refuses a busk stack`() = testApplication {
        mountTestApp(state)
        stack("Act 1", 0, cues = 1)
        val act2 = stack("Act 2", 1, cues = 2)
        val busk = stack("Busk", 2, cues = 1, inRunningOrder = false)

        assertEquals(ActionOutcome.DONE, press(Does.ShowSelect, Subject.Record(RecordKind.STACK, act2.uuid)))
        assertEquals(act2.id, playhead())
        assertFalse(manager.isStackActive(act2.id), "stood by, not fired")

        assertEquals(ActionOutcome.DONE, press(Does.ShowGo))
        assertEquals(act2.entries[0], manager.getActiveEntryId(act2.id), "the next GO starts it")

        val refused = press(Does.ShowSelect, Subject.Record(RecordKind.STACK, busk.uuid))
        assertIs<ActionOutcome.Refused>(refused)
        assertTrue("running order" in refused.message, refused.message)
        assertEquals(act2.id, playhead())
    }
}
