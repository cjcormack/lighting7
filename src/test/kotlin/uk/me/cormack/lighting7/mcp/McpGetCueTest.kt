package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.SetupTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.ai.toolValueOf
import uk.me.cormack.lighting7.models.CueSpeedMasterDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFx
import uk.me.cormack.lighting7.routes.CreateSpeedMasterRequest
import uk.me.cormack.lighting7.routes.createSpeedMaster
import uk.me.cormack.lighting7.sync.ProjectExporter
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `get_cue` (moving-head-fx plan D16): a cue read in `create_cue`'s shapes, so the answer's `cue`
 * fed back to `create_cue` makes the same cue.
 */
class McpGetCueTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }
    private val setup by lazy { SetupTools(state, tools) }

    private fun call(name: String, arguments: String): ToolExecutionResult = runBlocking {
        val input = Json.parseToJsonElement(arguments).jsonObject
        if (setup.toolDefs.any { it.name == name }) setup.executeTool(name, input) else tools.executeTool(name, input)
    }

    private fun ok(name: String, arguments: String): JsonObject {
        val result = call(name, arguments)
        assertTrue(result.success, "$name: ${result.result}")
        return Json.parseToJsonElement(result.result).jsonObject
    }

    /** Two pars in a group, a moving head with fine pan and tilt, a confetti cannon, and a flown cloth. */
    private fun rig() {
        ok(
            "patch_fixtures",
            """{"fixtures":[
                {"key":"hex-1","name":"Hex 1","fixtureTypeKey":"hex","universe":0,"startChannel":1,"groups":["Wash"]},
                {"key":"hex-2","name":"Hex 2","fixtureTypeKey":"hex","universe":0,"startChannel":20,"groups":["Wash"]},
                {"key":"cannon","name":"Cannon","fixtureTypeKey":"equinox-twin-shot-mkii","universe":0,"startChannel":90}
            ]}""",
        )
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot", 40)
        ok(
            "set_scene",
            """{"elements":[{"name":"Gauze","kind":"DRAPE","x":0,"y":3,"z":0,"widthM":10,"depthM":0.05,"heightM":5,
                "params":{"role":"BACKCLOTH","operation":"FLY","fabric":"sharkstooth"}}]}""",
        )
    }

    /** Every child kind create_cue takes, each off its default. */
    private fun everyKindArguments(lookId: Int, paletteId: Int, stackId: Int) = """{
        "name":"Q1",
        "notes":"Dawn breaks",
        "fadeSeconds":2.5,
        "fadeCurve":"SINE_IN_OUT",
        "transition":[{"kind":"COLOUR","target":{"type":"group","key":"Wash"},"startSeconds":1.25,"timeSeconds":2,"curve":"SINE_IN",
            "perHeadSeconds":0.4,"order":"REVERSE","colourPath":"SHORT","settingsAt":"END"},{"kind":"FX_IN","startSeconds":2}],
        "layers":[
            {"lookId":$lookId,"blendMode":"MAX","amount":0.75,"attributeMask":"INTENSITY"},
            {"paletteId":$paletteId,"targets":[{"type":"group","key":"Wash"}],"sortOrder":3}
        ],
        "values":[
            {"target":{"type":"group","key":"Wash"},"attribute":"dimmer","value":"pct:80"},
            {"target":{"type":"fixture","key":"hex-1"},"attribute":"rgbColour","value":"#ff8800;w40"},
            {"target":{"type":"fixture","key":"spot"},"attribute":"position","value":"pos:12,-30"},
            {"target":{"type":"fixture","key":"spot"},"attribute":"panFine","value":"dmx:64"}
        ],
        "adHocFx":[
            {"targetType":"group","targetKey":"Wash","fxType":"Wave","family":"intensity","cycle":2.0,"blendMode":"ADDITIVE",
             "order":"NORMAL","spread":0.5,"start":"RESTART","runs":3,"amount":0.5,"parameters":{}}
        ],
        "scenery":[{"element":"Gauze","trimM":2.0,"transitionSeconds":4}],
        "events":[{"fixture":"cannon","trigger":"output1","offsetSeconds":1.5},{"all":true,"offsetSeconds":3}],
        "speedMasters":[{"masterIndex":1,"bpm":128}],
        "moveInDark":{"mode":"EARLY","delayMs":500,"live":["spot"]},
        "stackId":$stackId,
        "number":"7"
    }"""

    private fun everyKindCue(): Int {
        rig()
        val lookId = ok("create_look", """{"name":"Base","values":[{"target":{"type":"group","key":"Wash"},"attribute":"dimmer","value":"pct:50"}]}""")["lookId"]!!.jsonPrimitive.int
        val paletteId = ok("create_palette", """{"name":"Amber","rows":[{"attribute":"rgbColour","value":"#ffaa00"}]}""")["paletteId"]!!.jsonPrimitive.int
        val stackId = ok("create_cue_stack", """{"name":"Act 1"}""")["stackId"]!!.jsonPrimitive.int
        return ok("create_cue", everyKindArguments(lookId, paletteId, stackId))["cueId"]!!.jsonPrimitive.int
    }

    @Test
    fun `get_cue names the Look an own value covers, and its value there`() {
        rig()
        val lookId = ok("create_look", """{"name":"Base","values":[{"target":{"type":"group","key":"Wash"},"attribute":"dimmer","value":"dmx:191"}]}""")["lookId"]!!.jsonPrimitive.int
        val cueId = ok(
            "create_cue",
            """{"name":"Q1","layers":[{"lookId":$lookId}],"values":[
                {"target":{"type":"fixture","key":"hex-1"},"attribute":"dimmer","value":"dmx:140"},
                {"target":{"type":"fixture","key":"hex-1"},"attribute":"rgbColour","value":"#ff8800"}
            ]}""",
        )["cueId"]!!.jsonPrimitive.int

        val covered = ok("get_cue", """{"cueId":$cueId}""")["covered"]!!.jsonArray.single().jsonObject
        assertEquals("hex-1", covered["targetKey"]!!.jsonPrimitive.content)
        assertEquals("dimmer", covered["attribute"]!!.jsonPrimitive.content)
        assertEquals(toolValueOf("dimmer", "140"), covered["value"]!!.jsonPrimitive.content)
        val covers = covered["covers"]!!.jsonObject
        assertEquals("Base", covers["sourceName"]!!.jsonPrimitive.content)
        assertEquals(lookId, covers["sourceId"]!!.jsonPrimitive.int)
        assertEquals(toolValueOf("dimmer", "191"), covers["value"]!!.jsonPrimitive.content)
    }

    @Test
    fun `get_cue names the group's own value a head goes back to before the Look's`() {
        rig()
        val lookId = ok("create_look", """{"name":"Base","values":[{"target":{"type":"group","key":"Wash"},"attribute":"dimmer","value":"dmx:191"}]}""")["lookId"]!!.jsonPrimitive.int
        val cueId = ok(
            "create_cue",
            """{"name":"Q1","layers":[{"lookId":$lookId}],"values":[
                {"target":{"type":"group","key":"Wash"},"attribute":"dimmer","value":"dmx:102"},
                {"target":{"type":"fixture","key":"hex-1"},"attribute":"dimmer","value":"dmx:140"}
            ]}""",
        )["cueId"]!!.jsonPrimitive.int

        val covers = ok("get_cue", """{"cueId":$cueId}""")["covered"]!!.jsonArray
            .associate { it.jsonObject["targetKey"]!!.jsonPrimitive.content to it.jsonObject["covers"]!!.jsonObject }
        val head = covers.getValue("hex-1")
        assertEquals("Wash", head["target"]!!.jsonObject["key"]!!.jsonPrimitive.content)
        assertEquals(toolValueOf("dimmer", "102"), head["value"]!!.jsonPrimitive.content)
        assertTrue("sourceName" !in head, "the Look is not what it goes back to: $head")
        assertEquals("Base", covers.entries.first { it.key != "hex-1" }.value["sourceName"]!!.jsonPrimitive.content)
    }

    @Test
    fun `get_cue reads every child kind in create_cue's shapes, and where the cue sits`() {
        val cueId = everyKindCue()
        val answer = ok("get_cue", """{"cueId":$cueId}""")
        val cue = answer["cue"]!!.jsonObject

        assertEquals("Q1", cue["name"]!!.jsonPrimitive.content)
        assertEquals("Dawn breaks", cue["notes"]!!.jsonPrimitive.content)
        assertEquals(2.5, cue["fadeSeconds"]!!.jsonPrimitive.double)
        assertEquals("SINE_IN_OUT", cue["fadeCurve"]!!.jsonPrimitive.content)

        val (colour, fxIn) = cue["transition"]!!.jsonArray.map { it.jsonObject }
        assertEquals("Wash", colour["target"]!!.jsonObject["key"]!!.jsonPrimitive.content)
        assertEquals(1.25, colour["startSeconds"]!!.jsonPrimitive.double)
        assertEquals(0.4, colour["perHeadSeconds"]!!.jsonPrimitive.double)
        assertEquals(setOf("kind", "startSeconds"), fxIn.keys)

        val layers = cue["layers"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("MAX", "OVERRIDE"), layers.map { it["blendMode"]!!.jsonPrimitive.content })
        assertEquals(0.75, layers[0]["amount"]!!.jsonPrimitive.double)
        assertEquals("INTENSITY", layers[0]["attributeMask"]!!.jsonPrimitive.content)
        assertEquals("Wash", layers[1]["targets"]!!.jsonArray.single().jsonObject["key"]!!.jsonPrimitive.content)

        val values = cue["values"]!!.jsonArray.map { it.jsonObject }
        fun valueOf(key: String, attribute: String) = values.single {
            it["target"]!!.jsonObject["key"]!!.jsonPrimitive.content == key && it["attribute"]!!.jsonPrimitive.content == attribute
        }["value"]!!.jsonPrimitive.content
        assertTrue(valueOf("Wash", "dimmer").startsWith("dmx:"), "a level reads back as the DMX it holds")
        assertEquals("#ff8800;w40", valueOf("hex-1", "rgbColour"))
        assertEquals("pos:12,-30", valueOf("spot", "position"))
        assertEquals("dmx:64", valueOf("spot", "panFine"))

        val fx = cue["adHocFx"]!!.jsonArray.single().jsonObject
        assertEquals("RESTART", fx["start"]!!.jsonPrimitive.content)
        assertEquals(3, fx["runs"]!!.jsonPrimitive.int)
        assertEquals(0.5, fx["spread"]!!.jsonPrimitive.double)

        val scenery = cue["scenery"]!!.jsonArray.single().jsonObject
        assertEquals(2.0, scenery["trimM"]!!.jsonPrimitive.double)
        assertEquals(4.0, scenery["transitionSeconds"]!!.jsonPrimitive.double)
        val (event, all) = cue["events"]!!.jsonArray.map { it.jsonObject }
        assertEquals("cannon", event["fixture"]!!.jsonPrimitive.content)
        assertEquals(1.5, event["offsetSeconds"]!!.jsonPrimitive.double)
        assertEquals(setOf("all", "offsetSeconds"), all.keys, "all loaded tubes names no fixture or trigger")
        assertEquals(3.0, all["offsetSeconds"]!!.jsonPrimitive.double)
        assertEquals(128.0, cue["speedMasters"]!!.jsonArray.single().jsonObject["bpm"]!!.jsonPrimitive.double)
        val moveInDark = cue["moveInDark"]!!.jsonObject
        assertEquals("EARLY", moveInDark["mode"]!!.jsonPrimitive.content)
        assertEquals("spot", moveInDark["live"]!!.jsonArray.single().jsonPrimitive.content)

        val entry = answer["entries"]!!.jsonArray.single().jsonObject
        assertEquals("Act 1", entry["stackName"]!!.jsonPrimitive.content)
        assertEquals("7", entry["number"]!!.jsonPrimitive.content)
        assertFalse("notCarried" in answer, "${answer["notCarried"]}")
    }

    @Test
    fun `create_cue fed get_cue's answer makes a cue that exports the same`() {
        val first = everyKindCue()
        val read = ok("get_cue", """{"cueId":$first}""")["cue"]!!.jsonObject
        val again = JsonObject(read + ("name" to JsonPrimitive("Q1 copy")))
        val second = ok("create_cue", again.toString())["cueId"]!!.jsonPrimitive.int

        val cues = ProjectExporter(state).exportKinds(projectId, setOf("cues"))
        assertEquals(cues.getValue(first), cues.getValue(second))

        val readAgain = ok("get_cue", """{"cueId":$second}""")["cue"]!!.jsonObject
        assertEquals(JsonObject(read - "name"), JsonObject(readAgain - "name"), "and reads back the same")
    }

    @Test
    fun `what create_cue would refuse or read otherwise is answered as it plays`() {
        val first = everyKindCue()
        val goneMaster = "1b4e28ba-2fa1-11d2-883f-0016d3cca427"
        transaction(state.database) {
            DaoCueAdHocFx.update({ DaoCueAdHocFx.cue eq first }) { it[elementMode] = null }
            val cue = DaoCue.findById(first)!!
            cue.fadeDuration = Duration.ofSeconds(4000)
            cue.speedMasters = cue.speedMasters + CueSpeedMasterDto(goneMaster, 90.0)
        }
        val answer = ok("get_cue", """{"cueId":$first}""")
        val read = answer["cue"]!!.jsonObject

        assertEquals("PER_FIXTURE", read["adHocFx"]!!.jsonArray.single().jsonObject["elementMode"]!!.jsonPrimitive.content)
        assertFalse("fadeSeconds" in read, "a fade over create_cue's limit is not an argument")
        assertEquals(listOf(128.0), read["speedMasters"]!!.jsonArray.map { it.jsonObject["bpm"]!!.jsonPrimitive.double })
        val notCarried = answer["notCarried"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue(notCarried.any { it.startsWith("fadeSeconds:") }, "$notCarried")
        assertTrue(notCarried.any { goneMaster in it }, "$notCarried")

        val second = ok("create_cue", JsonObject(read + ("name" to JsonPrimitive("Q1 copy"))).toString())["cueId"]!!.jsonPrimitive.int
        val readAgain = ok("get_cue", """{"cueId":$second}""")["cue"]!!.jsonObject
        assertEquals("PER_FIXTURE", readAgain["adHocFx"]!!.jsonArray.single().jsonObject["elementMode"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an FX on master 1 is copied onto master 1, not the master tagged for its family`() {
        val first = everyKindCue()
        transaction(state.database) {
            DaoCueAdHocFx.update({ DaoCueAdHocFx.cue eq first }) { it[speedMasterUuid] = null }
        }
        createSpeedMaster(state, state.projectManager.currentProject, CreateSpeedMasterRequest(name = "Dim", family = "intensity"))
        val masterOne = state.show.fxEngine.speedMasters.masterStates().first().uuid!!

        val answer = ok("get_cue", """{"cueId":$first}""")
        val read = answer["cue"]!!.jsonObject
        assertEquals(masterOne.toString(), read["adHocFx"]!!.jsonArray.single().jsonObject["speedMasterUuid"]!!.jsonPrimitive.content)
        assertFalse("notCarried" in answer, "${answer["notCarried"]}")

        val second = ok("create_cue", JsonObject(read + ("name" to JsonPrimitive("Q1 copy"))).toString())["cueId"]!!.jsonPrimitive.int
        val copied = transaction(state.database) {
            DaoCueAdHocFx.selectAll().where { DaoCueAdHocFx.cue eq second }.single()[DaoCueAdHocFx.speedMasterUuid]
        }
        assertEquals(masterOne, copied)
    }

    @Test
    fun `get_cue refuses a cue the project does not have`() {
        val missing = call("get_cue", """{"cueId":9999}""")
        assertFalse(missing.success)
        assertTrue("No cue 9999" in missing.description, missing.description)
    }

    @Test
    fun `a stored literal reads back in the grammar that resolves to it`() {
        assertEquals("dmx:180", toolValueOf("dimmer", "180"))
        assertEquals("pos:-128,127", toolValueOf("position", "0,255"))
        assertEquals("#102030;w5;uv9", toolValueOf("rgbColour", "#102030;w5;uv9"))
        assertEquals("pal:1b4e28ba-2fa1-11d2-883f-0016d3cca427", toolValueOf("rgbColour", "pal:1b4e28ba-2fa1-11d2-883f-0016d3cca427"))
    }

    /** The cues folder's records by cue row id, each with its own and its children's uuids and its name taken out. */
    private fun ProjectExporter.exportKinds(projectId: Int, folders: Set<String>): Map<Int, JsonElement> {
        val sink = uk.me.cormack.lighting7.sync.MapSink()
        exportKinds(projectId, folders, sink)
        return sink.images.values.associate { it.rowId to JsonObject(withoutUuids(Json.parseToJsonElement(it.json)).jsonObject - "name") }
    }

    private fun withoutUuids(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.filterKeys { it != "uuid" }.mapValues { withoutUuids(it.value) })
        is JsonArray -> JsonArray(element.map(::withoutUuids))
        else -> element
    }
}
