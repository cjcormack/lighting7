package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.SetupTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.fxAttributeFamily
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * An FX stored or run over MCP is checked against its targets by the engine's own membership
 * (moving-head FX plan D1–D3): the colour family runs on colour-wheel heads, an FX no head can take
 * is refused, and the heads one skips are answered. And Record counts layers apart from FX (D4).
 *
 * The rig: four LEDBEAMRINGs (colour wheel, no mix) in `LX3`, two hexes in `pars`, and a Shehds wash
 * (zoom, RGBW) first in `mixed` with a hex after it.
 */
class McpFxLandingTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }

    private fun call(name: String, arguments: String): ToolExecutionResult =
        runBlocking { tools.executeTool(name, Json.parseToJsonElement(arguments).jsonObject) }

    private fun ok(name: String, arguments: String): JsonObject {
        val result = call(name, arguments)
        assertTrue(result.success, "$name: ${result.result}")
        return Json.parseToJsonElement(result.result).jsonObject
    }

    private fun refused(name: String, arguments: String): String {
        val result = call(name, arguments)
        assertFalse(result.success, "$name should be refused: ${result.result}")
        return Json.parseToJsonElement(result.result).jsonObject["error"]!!.jsonPrimitive.content
    }

    private fun patchRig() {
        val rings = (1..4).joinToString(",") { i ->
            """{"key":"ring-$i","name":"Ring $i","fixtureTypeKey":"show-sound-ledbeamring-14ch","universe":0,"startChannel":${1 + (i - 1) * 14},"groups":["LX3"]}"""
        }
        val patched = runBlocking {
            SetupTools(state, tools).executeTool(
                "patch_fixtures",
                Json.parseToJsonElement(
                    """{"fixtures":[$rings,
                        {"key":"wash-1","name":"Wash 1","fixtureTypeKey":"shehds-led19-rgbw-24ch","universe":0,"startChannel":201,"groups":["mixed"]},
                        {"key":"hex-1","name":"Hex 1","fixtureTypeKey":"hex","universe":0,"startChannel":101,"groups":["pars","mixed"]},
                        {"key":"hex-2","name":"Hex 2","fixtureTypeKey":"hex","universe":0,"startChannel":121,"groups":["pars"]}
                    ]}""",
                ).jsonObject,
            )
        }
        assertTrue(patched.success, patched.result)
    }

    private fun colourCycle(target: String) =
        """{$target,"fxType":"ColourCycle","family":"colour","cycle":2.0,"blendMode":"OVERRIDE","parameters":{"colours":"#ff0000,#0000ff","between":"CUT"}}"""

    private fun zoomWave(target: String) =
        """{$target,"fxType":"Wave","family":"intensity","attribute":"zoom","cycle":1.0,"blendMode":"OVERRIDE","parameters":{}}"""

    private fun activeFx(): List<JsonObject> =
        ok("get_current_state", """{"include":["active_fx"]}""")["activeFx"]!!.jsonArray.map { it.jsonObject }

    private fun storedAttribute(look: String): String? = transaction(state.database) {
        DaoLook.find { DaoLooks.name eq look }.single().effects.single().attribute
    }

    @Test
    fun `a ColourCycle Look with no attribute runs on the Beam Rings' wheels`() {
        patchRig()
        val created = ok("create_look", """{"name":"Chase","fx":[${colourCycle(""""targetType":"group","targetKey":"LX3"""")}]}""")
        assertEquals("rgbColour", storedAttribute("Chase"), "the attribute that runs is the one stored")
        assertTrue("fxSkipped" !in created, "every ring takes it: $created")

        ok("apply_look", """{"lookId":${created["lookId"]!!.jsonPrimitive.int}}""")
        val running = activeFx().single()
        assertEquals("ColourCycle" to "LX3", running["fxType"]!!.jsonPrimitive.content to running["targetKey"]!!.jsonPrimitive.content)
        assertEquals("rgbColour", running["attribute"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the same on one fixture and on a selection`() {
        patchRig()
        val onFixture = ok("create_look", """{"name":"One","fx":[${colourCycle(""""targetType":"fixture","targetKey":"ring-1"""")}]}""")
        val onSelection = ok(
            "create_look",
            """{"name":"Two","fx":[${colourCycle(""""targets":[{"type":"fixture","key":"ring-1"},{"type":"fixture","key":"ring-3"}]""")}]}""",
        )
        assertEquals("rgbColour", storedAttribute("One"))
        assertEquals("rgbColour", storedAttribute("Two"))

        ok("apply_look", """{"lookId":${onFixture["lookId"]!!.jsonPrimitive.int}}""")
        ok("apply_look", """{"lookId":${onSelection["lookId"]!!.jsonPrimitive.int}}""")
        assertEquals(2, activeFx().size, "${activeFx()}")
        assertTrue(activeFx().all { it["attribute"]!!.jsonPrimitive.content == "rgbColour" })
    }

    @Test
    fun `a stored colour row, and one stored with no attribute, still run on the wheels`() {
        patchRig()
        for ((name, attribute) in listOf("Old" to "colour", "Older" to null)) {
            val lookId = ok("create_look", """{"name":"$name","fx":[${colourCycle(""""targetType":"group","targetKey":"LX3"""")}]}""")["lookId"]!!.jsonPrimitive.int
            transaction(state.database) { DaoLook.find { DaoLooks.name eq name }.single().effects.single().attribute = attribute }
            state.show.lookRegistry.invalidateAll()
            ok("apply_look", """{"lookId":$lookId}""")
            val running = activeFx().single { it["targetKey"]!!.jsonPrimitive.content == "LX3" }
            val attribute = running["attribute"]!!.jsonPrimitive.content
            assertEquals("rgbColour", attribute, name)
            assertEquals(AttributeFamily.COLOUR, fxAttributeFamily("colour", attribute), "$name keys and masks as colour")
            ok("clear_programmer", "{}")
        }
    }

    @Test
    fun `an FX on a group that is not patched is refused with the tool's own message`() {
        patchRig()
        val looked = refused("create_look", """{"name":"Ghost","fx":[${colourCycle(""""targetType":"group","targetKey":"ghost"""")}]}""")
        assertTrue(looked.startsWith("fx[0]: ") && "rgbColour" in looked && "no group 'ghost' is patched" in looked, looked)

        val pressed = refused(
            "apply_fx",
            """{"targets":[{"type":"group","key":"ghost"}],"fxType":"Wave","attribute":"dimmer","parameters":{}}""",
        )
        assertTrue(pressed.startsWith("apply_fx: ") && "dimmer" in pressed && "no group 'ghost' is patched" in pressed, pressed)
    }

    @Test
    fun `update_look re-sending an FX stored with no attribute keeps its row`() {
        patchRig()
        val lookId = ok("create_look", """{"name":"Kept","fx":[${colourCycle(""""targetType":"group","targetKey":"LX3"""")}]}""")["lookId"]!!.jsonPrimitive.int
        val uuid = transaction(state.database) {
            DaoLook.find { DaoLooks.name eq "Kept" }.single().effects.single().also { it.attribute = null }.uuid
        }
        state.show.lookRegistry.invalidateAll()

        ok("update_look", """{"lookId":$lookId,"fx":[${colourCycle(""""targetType":"group","targetKey":"LX3"""")}]}""")
        transaction(state.database) {
            val effect = DaoLook.find { DaoLooks.name eq "Kept" }.single().effects.single()
            assertEquals(uuid, effect.uuid, "the re-sent FX pairs with the row it was")
            assertEquals(null, effect.attribute)
        }
    }

    @Test
    fun `an FX on zoom over the pars is refused, naming the attribute and the targets`() {
        patchRig()
        val message = refused("create_look", """{"name":"Zoom","fx":[${zoomWave(""""targetType":"group","targetKey":"pars"""")}]}""")
        assertTrue("fx[0]" in message && "zoom" in message && "group 'pars'" in message, message)
        assertTrue("has no zoom" in message, message)
        assertTrue(transaction(state.database) { DaoLook.find { DaoLooks.name eq "Zoom" }.empty() }, "nothing is written")
    }

    @Test
    fun `over a mixed group the heads skipped are listed`() {
        patchRig()
        val created = ok("create_look", """{"name":"Mixed","fx":[${zoomWave(""""targetType":"group","targetKey":"mixed"""")}]}""")
        val skipped = created["fxSkipped"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("hex-1"), skipped.map { it["fixture"]!!.jsonPrimitive.content }, "$created")
        assertEquals("fx[0]", skipped.single()["fx"]!!.jsonPrimitive.content)
        assertEquals("zoom", skipped.single()["attribute"]!!.jsonPrimitive.content)
    }

    @Test
    fun `every tool that stores or runs an FX refuses one that lands nowhere`() {
        patchRig()
        val onPars = """"targetType":"group","targetKey":"pars""""
        val lookId = ok("create_look", """{"name":"Fine","fx":[${colourCycle(onPars)}]}""")["lookId"]!!.jsonPrimitive.int

        assertTrue("zoom" in refused("update_look", """{"lookId":$lookId,"fx":[${zoomWave(onPars)}]}"""))
        assertEquals("rgbColour", storedAttribute("Fine"), "the refused edit wrote nothing")

        assertTrue("adHocFx[0]" in refused("create_cue", """{"name":"Q1","adHocFx":[${zoomWave(onPars)}]}"""))

        val paletteId = ok(
            "create_palette",
            """{"name":"Breathe zoom","fx":{"fxType":"Wave","family":"intensity","attribute":"zoom","cycle":1.0,"blendMode":"OVERRIDE","parameters":{}}}""",
        )["paletteId"]!!.jsonPrimitive.int
        val layered = refused(
            "create_cue",
            """{"name":"Q2","layers":[{"paletteId":$paletteId,"targets":[{"type":"group","key":"pars"}]}]}""",
        )
        assertTrue("layers[0]" in layered && "zoom" in layered, layered)

        val pressed = refused(
            "apply_fx",
            """{"targets":[{"type":"group","key":"pars"}],"fxType":"Wave","attribute":"zoom","parameters":{}}""",
        )
        assertTrue("zoom" in pressed && "group 'pars'" in pressed, pressed)
        assertTrue(activeFx().isEmpty(), "nothing ran")

        val palette = refused(
            "create_palette",
            """{"name":"Nowhere","fx":{"fxType":"Wave","family":"intensity","attribute":"frost","cycle":1.0,"blendMode":"OVERRIDE","parameters":{}}}""",
        )
        assertTrue("no fixture in the patch" in palette, palette)
    }

    @Test
    fun `MERGE with includeFx false over a Look layer counts the layer, not an FX`() {
        patchRig()
        val lookId = ok("create_look", """{"name":"Chase","fx":[${colourCycle(""""targetType":"group","targetKey":"LX3"""")}]}""")["lookId"]!!.jsonPrimitive.int
        val cueId = ok("create_cue", """{"name":"Q1"}""")["cueId"]!!.jsonPrimitive.int
        ok("apply_look", """{"lookId":$lookId}""")

        val merged = ok("record_cue", """{"mode":"MERGE","cueId":$cueId,"includeFx":false}""")
        assertEquals(1, merged["layersWritten"]!!.jsonPrimitive.int, "$merged")
        assertEquals(0, merged["fxWritten"]!!.jsonPrimitive.int, "$merged")
    }
}
