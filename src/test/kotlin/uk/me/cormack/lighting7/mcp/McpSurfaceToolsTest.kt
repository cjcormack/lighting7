package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.SetupTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.auth.AuthenticatedUser
import uk.me.cormack.lighting7.midi.ControlPart
import uk.me.cormack.lighting7.midi.Does
import uk.me.cormack.lighting7.midi.How
import uk.me.cormack.lighting7.midi.JobItem
import uk.me.cormack.lighting7.midi.JobKind
import uk.me.cormack.lighting7.midi.RecordKind
import uk.me.cormack.lighting7.midi.SelectionMove
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `list_surfaces`, `get_surface_mapping` and `set_surface_mapping` (busk-surface-mcp plan D9). */
class McpSurfaceToolsTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }
    private val service get() = state.controlSurfaceBindingService
    private val xTouch = "x-touch-compact-standard"

    private fun call(name: String, arguments: String): ToolExecutionResult =
        runBlocking { tools.executeTool(name, Json.parseToJsonElement(arguments).jsonObject) }

    private fun ok(name: String, arguments: String): JsonObject {
        val result = call(name, arguments)
        assertTrue(result.success, "$name: ${result.result}")
        return Json.parseToJsonElement(result.result).jsonObject
    }

    private fun patchRig() {
        val patched = runBlocking {
            SetupTools(state, tools).executeTool(
                "patch_fixtures",
                Json.parseToJsonElement(
                    """{"fixtures":[
                        {"key":"foh-1","name":"FOH 1","fixtureTypeKey":"generic-dimmer","universe":0,"startChannel":1,"groups":["FOH"]},
                        {"key":"haze","name":"Hazer","fixtureTypeKey":"generic-dimmer","universe":0,"startChannel":2,"groups":["Hazer"]}
                    ]}""",
                ).jsonObject,
            )
        }
        assertTrue(patched.success, patched.result)
    }

    private fun stack(name: String): UUID = transaction(state.database) {
        DaoCueStack.new {
            project = DaoProject[projectId]; this.name = name; type = CueStackType.STACK.name; sortOrder = 0; loop = false
        }.uuid
    }

    private fun bindingAt(controlId: String, bank: String?, part: ControlPart = ControlPart.MAIN) =
        service.rowAt(projectId, xTouch, controlId, part, bank)?.binding

    private fun controls(answer: JsonObject, layer: String): Map<String, JsonObject> =
        answer["layers"]!!.jsonArray.map { it.jsonObject }.single { it["layer"]!!.jsonPrimitive.content == layer }["controls"]!!
            .jsonArray.associate { it.jsonObject["control"]!!.jsonPrimitive.content to it.jsonObject }

    @Test
    fun `list_surfaces names the X-Touch's controls by where they sit`() {
        val answer = ok("list_surfaces", "{}")
        assertTrue(answer["devices"]!!.jsonArray.isEmpty(), "no MIDI in a test")
        val profile = answer["profiles"]!!.jsonArray.map { it.jsonObject }.single { it["deviceTypeKey"]!!.jsonPrimitive.content == xTouch }
        assertEquals(listOf("A", "B"), profile["layers"]!!.jsonArray.map { it.jsonPrimitive.content })
        val names = profile["controls"]!!.jsonArray.map { it.jsonPrimitive.content }
        listOf("fader 1", "main fader", "encoder 16 push", "row 4 strip 8", "main button", "transport play").forEach {
            assertTrue(it in names, "$it in $names")
        }
    }

    @Test
    fun `set_surface_mapping binds by position and friendly subject, and get_surface_mapping reads it back`() {
        patchRig()
        val act = stack("Act 1")
        val amber = transaction(state.database) { DaoPalette.new { project = DaoProject[projectId]; name = "Amber" }.uuid }

        val written = ok(
            "set_surface_mapping",
            """{"mappings":[
                {"control":"fader 1","layer":"A","binding":{"does":{"type":"level","attribute":"dimmer"},"on":{"group":"FOH"}}},
                {"control":"row 4 strip 1","binding":{"does":"select","on":{"group":"FOH"},"how":"TOGGLE_HOLD_REPLACES"}},
                {"control":"main button","layer":"A","binding":{"does":"showGo","holdToFire":true}},
                {"control":"encoder 1 push","layer":"A","binding":{"does":{"type":"selection","step":"NEXT"}}},
                {"control":"transport play","layer":"B","binding":{"does":"go","on":{"stack":"Act 1"}}},
                {"control":"row 1 strip 2","layer":"A","binding":{"does":{"type":"palette","palette":"pal:$amber"},"on":"selection"}},
                {"control":"row 3 strip 8","layer":"A","binding":{"does":{"type":"levelTo","attribute":"dimmer","percent":0},"on":{"group":"Hazer"}}},
                {"control":"encoder 7","layer":"A","binding":{"does":"tempo","on":{"master":1}}}
            ]}""",
        )
        assertEquals(8, written["mappings"]!!.jsonArray.size)

        assertEquals(Does.Level("dimmer"), bindingAt("fader-1", "layer-a")?.does)
        assertEquals(Subject.Group("FOH"), bindingAt("fader-1", "layer-a")?.on)
        assertEquals(How.TOGGLE_HOLD_REPLACES, bindingAt("btn-25", null)?.how)
        assertTrue(bindingAt("btn-33", "layer-a")!!.holdToFire)
        assertEquals(Does.SelectionStep(SelectionMove.NEXT), bindingAt("enc-1", "layer-a", ControlPart.PUSH)?.does)
        assertEquals(Subject.Record(RecordKind.STACK, act), bindingAt("btn-39", "layer-b")?.on)
        assertEquals(Does.Palette(amber), bindingAt("btn-2", "layer-a")?.does)
        assertTrue(bindingAt("enc-7", "layer-a")?.on.let { it is Subject.Record && it.kind == RecordKind.MASTER })

        val a = controls(ok("get_surface_mapping", """{"layer":"A"}"""), "A")
        assertEquals("Dimmer · FOH", a.getValue("fader 1")["label"]!!.jsonPrimitive.content)
        assertEquals("both", a.getValue("row 4 strip 1")["storedOn"]!!.jsonPrimitive.content, "a both binding reads on A")
        assertEquals("true", a.getValue("main button")["holdToFire"]!!.jsonPrimitive.content)
        assertEquals("FOH", a.getValue("fader 1")["on"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue("transport play" !in a, "a B binding is not on A")
        val b = controls(ok("get_surface_mapping", "{}"), "B")
        assertEquals("GO · Act 1", b.getValue("transport play")["label"]!!.jsonPrimitive.content)
    }

    @Test
    fun `every problem is answered at once and nothing is written`() {
        patchRig()
        stack("Act 1")
        val refused = call(
            "set_surface_mapping",
            """{"mappings":[
                {"control":"fader 99","binding":{"does":"showGo"}},
                {"control":"main button","layer":"A","binding":{"does":"record","on":{"stack":"Act 1"}}},
                {"control":"row 1 strip 1","layer":"A","binding":{"does":{"type":"level","attribute":"dimmer"},"on":{"group":"FOH"}}},
                {"control":"row 1 strip 2","layer":"A","binding":{"does":"select","on":{"group":"Nope"}}},
                {"control":"row 1 strip 3","layer":"C","binding":{"does":"showGo","how":"SIDEWAYS"}},
                {"control":"row 1 strip 4","layer":"A","binding":{"does":"fly"}},
                {"control":"fader 2","layer":"A","binding":{"does":{"type":"level","attribute":"dimmer"},"holdToFire":true,"on":"selection"}},
                {"control":"fader 3","binding":{"does":"showGo"},"clear":true}
            ]}""",
        )
        assertFalse(refused.success)
        listOf(
            "no control 'fader 99'",
            "record writes the show",
            "cannot drive level",
            "no group 'Nope'",
            "layer 'C'",
            "how must be one of",
            "no function 'fly'",
            "only a button press can be held to fire",
            "either clears or gives a binding",
        ).forEach { assertTrue(it in refused.description, "names '$it': ${refused.description}") }
        assertTrue(service.list(projectId).isEmpty(), "nothing written")
    }

    @Test
    fun `showSelect on a stack outside the running order and a head the rig lacks are refused`() {
        patchRig()
        transaction(state.database) {
            DaoCueStack.new {
                project = DaoProject[projectId]; name = "Busk"; type = CueStackType.STACK.name; sortOrder = 1; loop = false
                inRunningOrder = false
            }
        }
        val refused = call(
            "set_surface_mapping",
            """{"mappings":[
                {"control":"row 3 strip 6","layer":"A","binding":{"does":"showSelect","on":{"stack":"Busk"}}},
                {"control":"fader 1","layer":"A","binding":{"does":{"type":"level","attribute":"dimmer"},"on":{"fixture":"foh-1.9"}}},
                {"control":"fader 2","layer":"A","binding":{"does":{"type":"level","attribute":"dimmer"},"on":{"fixture":"nope.1"}}}
            ]}""",
        )
        assertFalse(refused.success)
        listOf("Busk is not in the running order", "no fixture 'foh-1.9'", "no fixture 'nope.1'").forEach {
            assertTrue(it in refused.description, "names '$it': ${refused.description}")
        }
        assertTrue(service.list(projectId).isEmpty(), "nothing written")
    }

    @Test
    fun `clearing a control a job fills says the job still fills it`() {
        patchRig()
        service.putJob(projectId, xTouch, "strips", null, JobKind.GROUPS.id, listOf(JobItem.Group("FOH")))
        val answer = ok("set_surface_mapping", """{"mappings":[{"control":"fader 1","layer":"A","clear":true}]}""")
        val cleared = answer["mappings"]!!.jsonArray.single().jsonObject
        assertEquals("false", cleared["cleared"]!!.jsonPrimitive.content)
        assertTrue("change the job" in cleared["stillFromJob"]!!.jsonPrimitive.content, cleared.toString())
    }

    @Test
    fun `the busk encoder and playback functions bind by name, and fine only on an encoder's push`() {
        patchRig()
        val written = ok(
            "set_surface_mapping",
            """{"mappings":[
                {"control":"fader 1","layer":"A","binding":{"does":{"type":"playbackLevel","attribute":"dimmer"},"on":{"group":"FOH"}}},
                {"control":"row 3 strip 8","layer":"A","binding":{"does":{"type":"playbackLevel","attribute":"dimmer","percent":0},"on":{"fixture":"haze"}}},
                {"control":"encoder 7","layer":"A","binding":{"does":"tempoNudge","on":{"master":1}}},
                {"control":"encoder 1 push","binding":{"does":"fine"}},
                {"control":"encoder 9","layer":"B","binding":{"does":{"type":"fadeTime","which":"IN"}}},
                {"control":"encoder 12","layer":"B","binding":{"does":"fxSize","on":"selection"}},
                {"control":"encoder 16","layer":"B","binding":{"does":"cueScroll"}},
                {"control":"row 3 strip 4","layer":"B","binding":{"does":"highlight","on":"selection"}}
            ]}""",
        )
        assertEquals(
            listOf("Dimmer playback · FOH", "Dimmer playback to 0% · Hazer", "Fine", "Fade in", "FX size · The selection", "Cue scroll", "Highlight"),
            written["mappings"]!!.jsonArray.map { it.jsonObject["label"]!!.jsonPrimitive.content }.filterNot { it.startsWith("Tempo nudge") },
        )
        assertEquals(Does.Fine, bindingAt("enc-1", null, ControlPart.PUSH)?.does)
        assertEquals(Does.PlaybackLevel("dimmer", 0), bindingAt("btn-24", "layer-a")?.does)

        val refused = call("set_surface_mapping", """{"mappings":[{"control":"row 1 strip 1","binding":{"does":"fine"}}]}""")
        assertFalse(refused.success)
        assertTrue("encoder's push" in refused.result, refused.result)
    }

    @Test
    fun `record is bound only when the call says the operator asked`() {
        val act = stack("Act 1")
        ok(
            "set_surface_mapping",
            """{"allowRecordAndUpdate":true,"mappings":[{"control":"transport rec","layer":"B","binding":{"does":"record","on":{"stack":"Act 1"},"holdToFire":true}}]}""",
        )
        assertEquals(Subject.Record(RecordKind.STACK, act), bindingAt("btn-37", "layer-b")?.on)
    }

    @Test
    fun `a dry run writes nothing, both clears the layer rows, and clear removes`() {
        val dry = ok("set_surface_mapping", """{"dryRun":true,"mappings":[{"control":"main button","layer":"A","binding":{"does":"showGo"}}]}""")
        assertEquals("true", dry["dryRun"]!!.jsonPrimitive.content)
        assertEquals("Show GO", dry["mappings"]!!.jsonArray.single().jsonObject["label"]!!.jsonPrimitive.content)
        assertTrue(service.list(projectId).isEmpty())

        ok("set_surface_mapping", """{"mappings":[{"control":"main button","layer":"A","binding":{"does":"showGo"}}]}""")
        ok("set_surface_mapping", """{"mappings":[{"control":"main button","binding":{"does":"showStop"}}]}""")
        assertNull(bindingAt("btn-33", "layer-a"), "the A row went with 'both'")
        assertEquals(Does.ShowStop, bindingAt("btn-33", null)?.does)

        ok("set_surface_mapping", """{"mappings":[{"control":"main button","clear":true}]}""")
        assertTrue(service.list(projectId).isEmpty())
    }

    @Test
    fun `a set_surface_mapping call is one History entry`() {
        val claude = AuthenticatedUser(1, UUID.randomUUID(), "chris", "Chris", UserRole.ADMIN, "cloud-grant:7")
        val before = state.history.entries(projectId).size
        val answer = runBlocking {
            McpProtocol(state).handle(
                Json.parseToJsonElement(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"set_surface_mapping","arguments":{"mappings":[
                        {"control":"main button","layer":"A","binding":{"does":"showGo"}},
                        {"control":"main button","layer":"B","binding":{"does":"showBack"}}]}}}""",
                ),
                claude,
            )
        }
        assertEquals("false", answer!!["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content, "$answer")
        assertEquals(before + 1, state.history.entries(projectId).size)
    }
}
