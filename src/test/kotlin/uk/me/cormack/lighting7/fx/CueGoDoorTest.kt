package uk.me.cormack.lighting7.fx

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.perf.PressClock
import uk.me.cormack.lighting7.telemetry.CueDoor
import uk.me.cormack.lighting7.telemetry.TraceSampling
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.withTestSentry
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** A GO's `cue.go` says which door it came through, and stamps a press's cue as applied when it lands. */
class CueGoDoorTest : RouteIntegrationTest() {
    private val manager get() = state.show.cueStackManager

    private fun seed(): Pair<Int, List<Int>> {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        return transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val stack = DaoCueStack.new {
                this.project = project
                name = "S"; loop = false; type = CueStackType.STACK.name; sortOrder = 0
            }
            val entries = listOf("200", "100").mapIndexed { i, level ->
                val cue = DaoCue.new { this.project = project; name = "C$i" }
                DaoCueAttributeAssignment.new {
                    this.cue = cue
                    targetType = "fixture"; targetKey = "hex-1"
                    attribute = "dimmer"; value = level; sortOrder = 0
                }
                DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = i + 1.0; cueNumber = "${i + 1}" }.id.value
            }
            stack.id.value to entries
        }
    }

    @Test
    fun `a surface's GO says surface, a GO nobody pressed says desk, and a press reads its cue applied`() {
        val (stack, entries) = seed()
        val transactions = withTestSentry { captured ->
            PressClock.begin()
            WriteOrigin.with(WriteOrigin(HistorySource.surface("X-Touch"))) { manager.activateEntry(state, stack, entries[0]) }
            val reading = PressClock.end()!!
            assertNotEquals(0L, reading.cueAppliedAt)
            assertTrue(reading.writerTakes > 0, "the GO took the writer: ${reading.writerTakes}")
            manager.activateEntry(state, stack, entries[1], operator = false)
            captured.transactions.filter { it.contexts.trace?.operation == TraceSampling.OP_CUE_GO }
        }
        assertEquals(listOf("surface", "desk"), transactions.map { it.getTag(CueDoor.TAG) })
    }
}
