package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.SetupTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `go_cue_stack` onto a cue in a show stack that is not live: the playhead moves as the Show view
 * moves it, standing by or firing, and a busk stack has no playhead to stand by on.
 */
class McpGoToCueTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }
    private val setup by lazy { SetupTools(state, tools) }
    private val manager get() = state.show.cueStackManager

    private fun call(name: String, arguments: String): ToolExecutionResult = runBlocking {
        val input = Json.parseToJsonElement(arguments).jsonObject
        if (setup.toolDefs.any { it.name == name }) setup.executeTool(name, input) else tools.executeTool(name, input)
    }

    private fun ok(name: String, arguments: String): JsonObject {
        val result = call(name, arguments)
        assertTrue(result.success, "$name: ${result.result}")
        return Json.parseToJsonElement(result.result).jsonObject
    }

    private fun playhead(): Int? = transaction(state.database) { DaoProject[projectId].activeStackId }

    private fun build(name: String, vararg numbers: String, extra: String = ""): Pair<Int, List<Int>> {
        val cues = numbers.joinToString(",") { """{"number":"$it","name":"$name Q$it"}""" }
        val built = ok("build_cue_stack", """{"stackName":"$name"$extra,"cues":[$cues]}""")
        return built["stackId"]!!.jsonPrimitive.int to built["cues"]!!.jsonArray.map { it.jsonObject["cueId"]!!.jsonPrimitive.int }
    }

    @Test
    fun `STANDBY by number moves the playhead and arms the cue, and FIRE goes there at once`() {
        val (act1, act1Cues) = build("Act 1", "1")
        val (act2, act2Cues) = build("Act 2", "1", "8")
        ok("go_cue_stack", """{"stackId":$act1}""")
        // The MCP GO on a stopped show stack starts it without moving the playhead; put it there.
        transaction(state.database) { DaoProject[projectId].activeStackId = act1 }

        val standby = call("go_cue_stack", """{"stackId":$act2,"number":"8","mode":"STANDBY"}""")
        assertTrue(standby.success, standby.result)
        assertTrue("nothing on stage changes until GO" in standby.description, standby.description)
        assertEquals(act2, playhead())
        assertEquals(act1Cues.single(), manager.getActiveCueId(act1), "Act 1 keeps the stage")
        assertNull(manager.getActiveCueId(act2))
        assertEquals(act2Cues[1], manager.runState.getStandbyCueId(act2))

        val go = ok("go_cue_stack", """{"stackId":$act2}""")
        assertEquals(act2Cues[1], go["cueId"]!!.jsonPrimitive.int, "the GO fires Q8")
        assertNull(manager.getActiveCueId(act1), "and lets Act 1 go")

        val fire = ok("go_cue_stack", """{"stackId":$act1,"number":"1"}""")
        assertEquals(act1, playhead(), "a show stack off the playhead moves it while the show runs")
        assertEquals(act1Cues.single(), fire["cueId"]!!.jsonPrimitive.int)
        assertNull(manager.getActiveCueId(act2))
    }

    @Test
    fun `go_cue_stack moves run state and never announces the stack list`() {
        val (act, _) = build("Act 1", "1", "2")
        var announced = 0
        val listener = object : FixturesChangeListener {
            override fun cueStackListChanged() { announced++ }
        }
        state.show.fixtures.registerListener(listener)
        try {
            ok("go_cue_stack", """{"stackId":$act}""")
            ok("go_cue_stack", """{"stackId":$act}""")
        } finally {
            state.show.fixtures.unregisterListener(listener)
        }
        assertEquals(0, announced)
    }

    @Test
    fun `a plain GO on a live show stack off the playhead fires its next cue and leaves the playhead`() {
        val (act1, _) = build("Act 1", "1")
        val (act2, act2Cues) = build("Act 2", "1", "2")
        ok("go_cue_stack", """{"stackId":$act2}""")
        ok("go_cue_stack", """{"stackId":$act1}""")
        transaction(state.database) { DaoProject[projectId].activeStackId = act1 }

        val go = ok("go_cue_stack", """{"stackId":$act2}""")
        assertEquals(act2Cues[1], go["cueId"]!!.jsonPrimitive.int, "Act 2 fires its next cue")
        assertEquals(act1, playhead())
        assertTrue(manager.isStackActive(act1))
    }

    @Test
    fun `STANDBY off a playhead that is not live lets nothing go`() {
        val (act1, _) = build("Act 1", "1")
        val (act2, _) = build("Act 2", "1")
        transaction(state.database) { DaoProject[projectId].activeStackId = act1 }

        val standby = call("go_cue_stack", """{"stackId":$act2,"number":"1","mode":"STANDBY"}""")
        assertTrue(standby.success, standby.result)
        assertFalse("Act 1" in standby.description, standby.description)
        assertNull(Json.parseToJsonElement(standby.result).jsonObject["leftStackId"])
    }

    @Test
    fun `STANDBY on a busk stack is refused`() {
        val (song, _) = build("Song", "1", extra = ""","inRunningOrder":false""")
        val refused = call("go_cue_stack", """{"stackId":$song,"number":"1","mode":"STANDBY"}""")
        assertFalse(refused.success)
        assertTrue("set_standby" in refused.description || "set_standby" in refused.result, refused.description)
        assertNull(playhead())
    }
}
