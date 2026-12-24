package uk.me.cormack.lighting7.history

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueSceneryRow
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackSceneryRow
import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoStageElement
import uk.me.cormack.lighting7.models.DaoStageElements
import uk.me.cormack.lighting7.models.ElementStates
import uk.me.cormack.lighting7.models.encodeSceneryState
import uk.me.cormack.lighting7.routes.CueStackDetails
import uk.me.cormack.lighting7.sync.ProjectExporter
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.inStack
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedRichProject
import uk.me.cormack.lighting7.testsupport.statementsOf
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The queries a save and the stack list make do not grow with the show (UI latency plan P5: CI counts
 * queries, which are the same on any machine).
 */
class SaveQueryCountTest : RouteIntegrationTest() {

    /** [count] stacks of three cues, each cue with a layer, an FX and scenery, and each stack with scenery. */
    private fun grow(project: Int, count: Int) = asDesk {
        val owner = DaoProject[project]
        val palette = DaoPalette.find { DaoPalettes.project eq project }.first()
        val elements = DaoStageElement.find { DaoStageElements.project eq project }.toList()
        val held = DaoCueStack.count()
        repeat(count) { s ->
            val stack = DaoCueStack.new { this.project = owner; name = "Grown $held.$s"; sortOrder = 100 + s }
            DaoCueStackSceneryRow.new {
                this.stack = stack; element = elements[s % elements.size]; stateJson = encodeSceneryState(ElementStates(visible = false))
            }
            repeat(3) { c ->
                val cue = DaoCue.new { this.project = owner; name = "Grown $held.$s.$c" }.inStack(stack)
                DaoCueLayer.new { this.cue = cue; this.palette = palette; targets = emptyList() }
                DaoCueSceneryRow.new {
                    this.cue = cue; element = elements[c % elements.size]; stateJson = encodeSceneryState(ElementStates(visible = false))
                }
                DaoCueAdHocFxEntity.new {
                    this.cue = cue; targetType = "fixture"; targetKey = "hex-1"; fxType = "Wave"; family = "intensity"; cycle = 0.5
                    blendMode = "OVERRIDE"; order = "NORMAL"; parameters = emptyMap()
                }
            }
        }
    }

    /** [write] as a commit the history records; one it did not could clear it. */
    private fun <T> asDesk(write: () -> T): T =
        WriteOrigin.with(WriteOrigin(HistorySource.DESK)) { transaction(state.database) { write() } }

    private fun rename(project: Int, name: String): List<String> = statementsOf {
        asDesk {
            val cue = DaoCues.select(DaoCues.id).where { DaoCues.project eq project }.first()[DaoCues.id]
            DaoCues.update({ DaoCues.id eq cue }) { it[DaoCues.name] = name }
        }
    }.second

    @Test
    fun `a cue's save makes the same queries however many cues the show has`() {
        val project = seedRichProject(state)
        state.history.ensure(project)
        val before = rename(project, "Once")
        grow(project, 10)
        val after = rename(project, "Twice")
        assertEquals(before.map(::shape), after.map(::shape))
        assertTrue(after.size <= MOST_SAVE_QUERIES, "${after.size}:\n${after.joinToString("\n")}")
    }

    @Test
    fun `a whole export makes the same queries however many cues the show has`() {
        val project = seedRichProject(state)
        grow(project, 1)
        val exporter = ProjectExporter(state)
        val before = statementsOf { exporter.exportRecords(project) }.second
        grow(project, 10)
        val after = statementsOf { exporter.exportRecords(project) }.second
        assertEquals(before.map(::shape), after.map(::shape))
    }

    @Test
    fun `the stack list makes the same queries however many stacks the show has`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val project = seedRichProject(state)
        grow(project, 1)
        suspend fun list() = client.get("/api/rest/projects/$project/cue-stacks").body<List<CueStackDetails>>()
        list()
        val before = statementsOf("FROM cue_stack_scenery") { runBlocking { list() } }.second
        grow(project, 10)
        val (stacks, after) = statementsOf("FROM cue_stack_scenery") { runBlocking { list() } }
        assertEquals(before.map(::shape), after.map(::shape))

        for (stack in stacks) {
            assertEquals(client.get("/api/rest/projects/$project/cue-stacks/${stack.id}").body<CueStackDetails>(), stack)
        }
        val counts = transaction(state.database) { DaoCue.all().associate { it.id.value to (it.layers.count().toInt() to it.adHocFx.count().toInt()) } }
        val rows = stacks.flatMap { it.cues }.filter { it.id != null }
        assertEquals(rows.map { counts.getValue(it.id!!) }, rows.map { it.layerCount to it.adHocFxCount })
        assertTrue(rows.any { it.layerCount > 1 } && stacks.any { it.scenery.isNotEmpty() } && rows.any { it.scenery.isNotEmpty() })
    }

    /** [sql] without its values: the ids it asks for, one row's or many's, and any text. */
    private fun shape(sql: String) = sql.replace(VALUES, " ?")

    private companion object {
        val VALUES = Regex("""( = |= | )?(\d+|IN \([\d, ]+\)|'[^']*')""")

        /** The save's own two, and the journal's reads of the project, the cue, and what the cue embeds and names. */
        const val MOST_SAVE_QUERIES = 10
    }
}
