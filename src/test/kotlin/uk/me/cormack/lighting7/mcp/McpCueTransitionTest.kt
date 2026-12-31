package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.SetupTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.auth.AuthenticatedUser
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.CueTiming
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.models.timing
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `get_cue_transition`, `set_cue_transition`, and the lanes `build_cue_stack` takes. */
class McpCueTransitionTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }
    private val setup by lazy { SetupTools(state, tools) }
    private val claude = AuthenticatedUser(1, UUID.randomUUID(), "chris", "Chris", UserRole.ADMIN, "cloud-grant:7")

    private fun call(name: String, arguments: String): ToolExecutionResult = runBlocking {
        val input = Json.parseToJsonElement(arguments).jsonObject
        if (setup.toolDefs.any { it.name == name }) setup.executeTool(name, input) else tools.executeTool(name, input)
    }

    private fun ok(name: String, arguments: String): JsonObject {
        val result = call(name, arguments)
        assertTrue(result.success, "$name: ${result.result}")
        return Json.parseToJsonElement(result.result).jsonObject
    }

    private fun refused(name: String, arguments: String): String {
        val result = call(name, arguments)
        assertFalse(result.success, result.result)
        return result.result
    }

    /** One tool call through the MCP server, as Claude makes it. */
    private fun mcp(name: String, arguments: String) {
        val request = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$arguments}}"""
        val answer = runBlocking { McpProtocol(state).handle(Json.parseToJsonElement(request), claude) }
        assertEquals("false", answer!!["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content, "$answer")
    }

    /** A stack of a dark cue, a lit one with a 4 s fade, and a snap. */
    private fun buildAct(name: String): List<Int> {
        val built = ok(
            "build_cue_stack",
            """{"stackName":"$name","cues":[
                {"number":"1","name":"Dark","values":[{"target":{"type":"fixture","key":"hex-1"},"attribute":"dimmer","value":"pct:0"}]},
                {"number":"2","name":"Up","fadeSeconds":4,"values":[{"target":{"type":"fixture","key":"hex-1"},"attribute":"dimmer","value":"pct:100"}]},
                {"number":"3","name":"Snap"}]}""",
        )
        return built["cues"]!!.jsonArray.map { it.jsonObject["cueId"]!!.jsonPrimitive.int }
    }

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        state.show.fixtures.patchListChanged()
    }

    private fun timingOf(cueId: Int): CueTiming = transaction(state.database) { DaoCue[cueId].timing }

    @Test
    fun `colour last over an act is one entry, and one undo takes it back`() {
        seedRig()
        val cues = buildAct("Act 2")
        runBlocking { state.ensureHistory(projectId) }
        val before = cues.map(::timingOf)
        val entries = state.history.entries(projectId).size
        mcp("set_cue_transition", """{"cueIds":$cues,"shape":"COLOUR_LAST"}""")
        assertEquals(listOf(4_000L, 3_200L, 4_000L), cues.map { timingOf(it).lanes.single().startMs }, "over each cue's own fade")
        assertEquals(entries + 1, state.history.entries(projectId).size)
        assertEquals("Colour last on 3 cues", state.history.entries(projectId).maxBy { it.at }.label)

        // Hard on the heels of the first, and still an entry of its own.
        val shaped = cues.map(::timingOf)
        mcp("set_cue_transition", """{"cueIds":$cues,"lanes":[{"kind":"COLOUR","curve":"SINE_IN"}]}""")
        mcp("undo_changes", "{}")
        assertEquals(shaped, cues.map(::timingOf))
        mcp("undo_changes", "{}")
        assertEquals(before, cues.map(::timingOf))
    }

    @Test
    fun `lanes are written over the cue's in seconds, cleared, copied across stacks and stretched`() {
        seedRig()
        val (_, up, snap) = buildAct("Act 1")
        val far = buildAct("Act 2").last()
        val hex = """{"type":"fixture","key":"hex-1"}"""
        ok("set_cue_transition", """{"cueIds":[$up],"lanes":[{"kind":"UP","startSeconds":1,"timeSeconds":3},{"kind":"COLOUR","target":$hex,"perHeadSeconds":0.25,"order":"REVERSE"}]}""")
        val answer = ok("set_cue_transition", """{"cueIds":[$up],"lanes":[{"kind":"UP","timeSeconds":null,"curve":"SINE_IN"},{"kind":"COLOUR","timeSeconds":2,"colourPath":"SHORT"}]}""")
        assertEquals(
            listOf("UP", "COLOUR", "COLOUR"),
            answer["cues"]!!.jsonArray.single().jsonObject["transition"]!!.jsonArray.map { it.jsonObject["kind"]!!.jsonPrimitive.content },
        )
        val lanes = timingOf(up).lanes
        assertEquals(1_000L to null, lanes[0].startMs to lanes[0].timeMs)
        assertEquals(TransitionLaneDto(TransitionKind.COLOUR, CueTargetDto("fixture", "hex-1"), perHeadMs = 250, order = "REVERSE"), lanes[1])

        ok("set_cue_transition", """{"cueIds":[$snap,$far],"copyFromCueId":$up,"clear":[{"kind":"COLOUR","target":{"type":"fixture","key":" hex-1 "}}],"lanes":[{"kind":"BEAM","settingsAt":"START"}]}""")
        for (cueId in listOf(snap, far)) {
            assertEquals(4_000, timingOf(cueId).fadeMs)
            assertEquals(listOf(TransitionKind.UP, TransitionKind.COLOUR, TransitionKind.BEAM), timingOf(cueId).lanes.map { it.kind })
        }

        ok("set_cue_transition", """{"cueIds":[$up],"clear":[{}],"lanes":[{"kind":"UP","startSeconds":1,"timeSeconds":3}],"stretchToSeconds":8}""")
        assertEquals(CueTiming(listOf(TransitionLaneDto(TransitionKind.UP, startMs = 2_000, timeMs = 6_000)), 8_000, "LINEAR"), timingOf(up))
        assertEquals(0, ok("set_cue_transition", """{"cueIds":[$up],"lanes":[{"kind":"UP","timeSeconds":6}]}""")["changed"]!!.jsonPrimitive.int)
    }

    @Test
    fun `get_cue_transition reads the lanes and what the GO moves, from the entry above`() {
        seedRig()
        val (dark, up, _) = buildAct("Act 1")
        ok("set_cue_transition", """{"cueIds":[$up],"lanes":[{"kind":"UP","startSeconds":1},{"kind":"COLOUR","target":{"type":"group","key":"Gone"},"timeSeconds":2}]}""")
        val read = ok("get_cue_transition", """{"cueId":$up}""")
        assertEquals(4.0, read["fadeSeconds"]!!.jsonPrimitive.double)
        assertEquals("Gone", read["unknownTargets"]!!.jsonArray.single().jsonObject["key"]!!.jsonPrimitive.content)
        val go = read["go"]!!.jsonObject
        assertEquals(5.0, go["lengthSeconds"]!!.jsonPrimitive.double)
        assertTrue("fromEntryId" in go)
        val kinds = go["kinds"]!!.jsonArray.map { it.jsonObject }.associateBy { it["kind"]!!.jsonPrimitive.content }
        assertEquals(setOf("UP", "COLOUR"), kinds.keys, "$kinds")
        val moves = kinds.getValue("UP")["moves"]!!.jsonArray.single().jsonObject
        assertEquals("hex-1", moves["target"]!!.jsonObject["key"]!!.jsonPrimitive.content)
        assertEquals(1.0, moves["startSeconds"]!!.jsonPrimitive.double)
        assertEquals("FADE", moves["changes"]!!.jsonArray.single().jsonObject["how"]!!.jsonPrimitive.content)

        ok("set_cue_transition", """{"cueIds":[$up],"lanes":${read["transition"]}}""")
        val loose = ok("create_cue", """{"name":"Loose","fadeSeconds":2}""")["cueId"]!!.jsonPrimitive.int
        assertTrue("stackId" !in ok("get_cue_transition", """{"cueId":$loose}""")["go"]!!.jsonObject)

        assertTrue("No cue 9999" in refused("get_cue_transition", """{"cueId":9999}"""))
        assertTrue("not a place" in refused("get_cue_transition", """{"cueId":$dark,"entryId":9999}"""))
        assertTrue("fromEntryId" in refused("get_cue_transition", """{"cueId":$up,"fromEntryId":9999}"""))
    }

    @Test
    fun `a refused call names every problem and writes nothing`() {
        seedRig()
        val (dark, up, snap) = buildAct("Act 1")
        val before = listOf(dark, up, snap).map(::timingOf)
        val problems = refused(
            "set_cue_transition",
            """{"cueIds":[$up,9999],"copyFromCueId":$dark,"shape":"SPIRAL","clear":[{"kind":"SIDEWAYS"}],
                "lanes":[{"kind":"UP","startSeconds":-1},{"kind":"FX_IN","perHeadSeconds":1},{"kind":"BEAM","timeSeconds":601}],"stretchToSeconds":0}""",
        )
        for (part in listOf(
            "no cue 9999", "shape must be one of", "not both", "clear[0].kind", "lanes[0].startSeconds", "lanes[1].perHeadSeconds is not for", "lanes[2].timeSeconds", "stretchToSeconds must be",
        )) assertTrue(part in problems, "'$part' in $problems")
        assertFalse("Ms" in problems, problems)
        assertTrue("startMs" in refused("set_cue_transition", """{"cueIds":[$up],"lanes":[{"kind":"UP","startMs":100}]}"""))
        assertTrue("at least one" in refused("set_cue_transition", """{"cueIds":[$up]}"""))
        // The first cue could be stretched; the snap has nothing to stretch, so neither is.
        assertTrue("cue $snap ('Snap')" in refused("set_cue_transition", """{"cueIds":[$up,$snap],"stretchToSeconds":9}"""))
        assertEquals(before, listOf(dark, up, snap).map(::timingOf))
    }

    @Test
    fun `a clear item with an unknown field is refused by name and clears nothing`() {
        seedRig()
        val cues = buildAct("Act 1")
        ok("set_cue_transition", """{"cueIds":$cues,"lanes":[{"kind":"UP","startSeconds":1},{"kind":"COLOUR","target":{"type":"group","key":"Wash"},"timeSeconds":2}]}""")
        val before = cues.map(::timingOf)
        for ((item, field) in listOf("""{"type":"group","key":"Wash"}""" to "type", """{"lane":"COLOUR"}""" to "lane")) {
            val problem = refused("set_cue_transition", """{"cueIds":$cues,"clear":[$item]}""")
            assertTrue("clear[0].$field" in problem, problem)
            assertEquals(before, cues.map(::timingOf), item)
        }
    }

    @Test
    fun `build_cue_stack takes a cue's lanes, and not on a marker or a shared row`() {
        val lanes = """[{"kind":"COLOUR","startSeconds":1.5,"colourPath":"LONG"}]"""
        val built = ok("build_cue_stack", """{"stackName":"Act 1","cues":[{"number":"1","name":"Dawn","fadeSeconds":3,"transition":$lanes}]}""")
        val cueId = built["cues"]!!.jsonArray.single().jsonObject["cueId"]!!.jsonPrimitive.int
        assertEquals(listOf(TransitionLaneDto(TransitionKind.COLOUR, startMs = 1_500, colourPath = ColourPath.LONG)), timingOf(cueId).lanes)

        val problems = refused(
            "build_cue_stack",
            """{"stackName":"Act 2","cues":[{"name":"Interval","marker":true,"transition":$lanes},{"cueId":$cueId,"transition":$lanes},
                {"name":"Bad","transition":[{"kind":"UP","timeSeconds":"3"}]}]}""",
        )
        for (part in listOf("a marker cannot carry a transition", "transition would change the cue in every place", "transition[0].timeSeconds")) assertTrue(part in problems, "'$part' in $problems")
    }
}
