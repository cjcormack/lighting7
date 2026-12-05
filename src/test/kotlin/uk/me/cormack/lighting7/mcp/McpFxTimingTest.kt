package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.SetupTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.fx.CycleLength
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.routes.CreateSpeedMasterOutcome
import uk.me.cormack.lighting7.routes.CreateSpeedMasterRequest
import uk.me.cormack.lighting7.routes.createSpeedMaster
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The MCP effect tools and venue-visit plan S15: an effect may run on *Seconds* (D7), and a new
 * effect is one bar on the master tagged for its family's usage, else master 1 (D16) — stamped as a
 * uuid when the effect is written, as the effect editor stamps one, so null still means master 1.
 */
class McpFxTimingTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }

    private fun call(name: String, arguments: String): ToolExecutionResult =
        runBlocking { tools.executeTool(name, Json.parseToJsonElement(arguments).jsonObject) }

    private data class StoredFx(val cycle: Double, val speedMasterUuid: String?, val ownBpm: Double?)

    private fun storedFx(look: String): StoredFx = transaction(state.database) {
        val effect = DaoLook.find { DaoLooks.name eq look }.single().effects.single()
        StoredFx(effect.cycle, effect.speedMasterUuid?.toString(), effect.ownBpm)
    }

    /** `foh-1` as [typeKey]: an FX is refused where no head of its target can take it. */
    private fun patchFoh(typeKey: String) {
        val patched = runBlocking {
            SetupTools(state, tools).executeTool(
                "patch_fixtures",
                Json.parseToJsonElement(
                    """{"fixtures":[{"key":"foh-1","name":"FOH 1","fixtureTypeKey":"$typeKey","universe":0,"startChannel":1}]}""",
                ).jsonObject,
            )
        }
        assertTrue(patched.success, patched.result)
    }

    private fun effect(type: String, category: String, extra: String = "") =
        """{"targetType":"fixture","targetKey":"foh-1","fxType":"$type","family":"$category","blendMode":"OVERRIDE","parameters":{}$extra}"""

    @Test
    fun `a new effect is one bar, a step FX one beat a step, on its family's usage master, else master 1`() {
        patchFoh("hex")
        val colourMaster = assertIs<CreateSpeedMasterOutcome.Created>(
            createSpeedMaster(state, state.projectManager.currentProject, CreateSpeedMasterRequest(name = "Colour", family = "colour")),
        ).dto.uuid

        val cycle = call("create_look", """{"name":"Cycle","fx":[${effect("ColourCycle", "colour")}]}""")
        assertTrue(cycle.success, cycle.result)
        // A step FX is one beat a step (beat-timing plan D10).
        assertEquals(StoredFx(1.0, colourMaster, null), storedFx("Cycle"))
        val unit = transaction(state.database) { DaoLook.find { DaoLooks.name eq "Cycle" }.single().effects.single().cycleUnit }
        assertEquals("STEP", unit)

        // No master is tagged intensity, so an intensity effect stays on master 1 — null, as everywhere.
        val pulse = call("create_look", """{"name":"Pulse","fx":[${effect("Wave", "intensity")}]}""")
        assertTrue(pulse.success, pulse.result)
        assertEquals(StoredFx(CycleLength.FOUR_BEATS, null, null), storedFx("Pulse"))
    }

    @Test
    fun `an effect's start is stored canonically, omitted for FREE, and an unknown one refused by name`() {
        patchFoh("hex")
        val bar = call("create_look", """{"name":"Bar","fx":[${effect("Wave", "intensity", ""","start":"next_bar"""")}]}""")
        assertTrue(bar.success, bar.result)
        val free = call("create_look", """{"name":"Free","fx":[${effect("Wave", "intensity")}]}""")
        assertTrue(free.success, free.result)
        val starts = transaction(state.database) {
            listOf("Bar", "Free").map { name -> DaoLook.find { DaoLooks.name eq name }.single().effects.single().start }
        }
        assertEquals(listOf("NEXT_BAR", null), starts)

        val wrong = call("create_look", """{"name":"Wrong","fx":[${effect("Wave", "intensity", ""","start":"SOON"""")}]}""")
        assertFalse(wrong.success)
        val said = "${wrong.description} ${wrong.result}"
        assertTrue("start" in said && "SOON" in said, said)
    }

    @Test
    fun `a Beam master takes a new beam effect`() {
        patchFoh("shehds-led19-rgbw-24ch")
        val beamMaster = assertIs<CreateSpeedMasterOutcome.Created>(
            createSpeedMaster(state, state.projectManager.currentProject, CreateSpeedMasterRequest(name = "Beam", family = "beam")),
        ).dto.uuid

        val zoom = call("create_look", """{"name":"Zoom","fx":[${effect("Wave", "intensity", ""","attribute":"zoom"""")}]}""")
        assertTrue(zoom.success, zoom.result)
        assertEquals(StoredFx(CycleLength.FOUR_BEATS, beamMaster, null), storedFx("Zoom"))
    }

    @Test
    fun `an old level wave from a tool runs as Wave, an old Focus Pull at its half-bar Bounce though cycle and direction are null`() {
        patchFoh("robe-color-spot-575-mode-2")
        val beamMaster = assertIs<CreateSpeedMasterOutcome.Created>(
            createSpeedMaster(state, state.projectManager.currentProject, CreateSpeedMasterRequest(name = "Beam", family = "beam")),
        ).dto.uuid
        val pull = call("create_look", """{"name":"Pull","fx":[${effect("FocusPull", "beam", ""","cycle":null,"direction":null""")}]}""")
        assertTrue(pull.success, pull.result)
        transaction(state.database) {
            val stored = DaoLook.find { DaoLooks.name eq "Pull" }.single().effects.single()
            assertEquals("Wave", stored.fxType)
            assertEquals("intensity", stored.family)
            assertEquals("focus", stored.attribute)
            assertEquals(2.0, stored.cycle)
            assertEquals("BOUNCE", stored.direction)
            assertEquals(beamMaster, stored.speedMasterUuid?.toString())
            assertEquals(mapOf("shape" to "RAMP_UP", "low" to "64", "high" to "192", "curve" to "SINE_IN_OUT"), stored.parameters)
        }
    }

    @Test
    fun `an old movement from a tool runs as Path, an old Pan Sweep at its half-bar Bounce`() {
        patchFoh("robe-color-spot-575-mode-2")
        val sweep = call(
            "create_look",
            """{"name":"Sweep","fx":[{"targetType":"fixture","targetKey":"foh-1","fxType":"PanSweep","family":"position",""" +
                """"attribute":"position","blendMode":"OVERRIDE","parameters":{"tilt":"90"}}]}""",
        )
        assertTrue(sweep.success, sweep.result)
        transaction(state.database) {
            val stored = DaoLook.find { DaoLooks.name eq "Sweep" }.single().effects.single()
            assertEquals("Path", stored.fxType)
            assertEquals("position", stored.family)
            assertEquals(2.0 to "BOUNCE", stored.cycle to stored.direction)
            assertEquals(
                mapOf("shape" to "LINE", "startPan" to "64", "endPan" to "192", "startTilt" to "90", "endTilt" to "90", "curve" to "SINE_IN_OUT"),
                stored.parameters,
            )
        }
        // A renamed parameter from a tool takes its new name.
        val flicker = call(
            "create_look",
            """{"name":"Flicker","fx":[{"targetType":"fixture","targetKey":"foh-1","fxType":"Flicker","family":"intensity",""" +
                """"blendMode":"OVERRIDE","parameters":{"min":"40"}}]}""",
        )
        assertTrue(flicker.success, flicker.result)
        transaction(state.database) {
            assertEquals(mapOf("low" to "40"), DaoLook.find { DaoLooks.name eq "Flicker" }.single().effects.single().parameters)
        }
    }

    @Test
    fun `an effect on Own tempo follows no master, and asking for both is refused`() {
        patchFoh("hex")
        createSpeedMaster(state, state.projectManager.currentProject, CreateSpeedMasterRequest(name = "Dim", family = "intensity"))

        val breathe = call(
            "create_look",
            """{"name":"Breathe","fx":[${effect("Wave", "intensity", ""","cycle":4,"ownBpm":30""")}]}""",
        )
        assertTrue(breathe.success, breathe.result)
        assertEquals(
            StoredFx(4.0, null, 30.0), storedFx("Breathe"),
            "the usage stamp is for an effect on a master, not one on Own tempo",
        )

        val master = state.show.fxEngine.speedMasters.masterStates().first().uuid.toString()
        val both = call(
            "create_look",
            """{"name":"Both","fx":[${effect("Wave", "intensity", ""","ownBpm":96,"speedMasterUuid":"$master"""")}]}""",
        )
        assertFalse(both.success, "Own tempo beside a master is two answers to one question")
        assertTrue(both.description.contains("ownBpm") || both.result.contains("ownBpm"), both.toString())

        val flicker = call(
            "create_look",
            """{"name":"Wall","fx":[${effect("FluorescentFlicker", "intensity", ""","ownBpm":96""")}]}""",
        )
        assertFalse(flicker.success, "a wall-clock effect has no Own tempo")
    }

    @Test
    fun `the old seconds is read as Own tempo 120 at twice the cycle`() {
        patchFoh("hex")
        val breathe = call(
            "create_look",
            """{"name":"Breathe","fx":[${effect("Wave", "intensity", ""","cycle":12,"seconds":true""")}]}""",
        )
        assertTrue(breathe.success, breathe.result)
        assertEquals(StoredFx(24.0, null, 120.0), storedFx("Breathe"))

        val master = state.show.fxEngine.speedMasters.masterStates().first().uuid.toString()
        val both = call(
            "create_look",
            """{"name":"Both","fx":[${effect("Wave", "intensity", ""","seconds":true,"speedMasterUuid":"$master"""")}]}""",
        )
        assertFalse(both.success)
    }
}
