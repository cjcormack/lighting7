package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.fx.CycleLength
import uk.me.cormack.lighting7.fx.Fx
import uk.me.cormack.lighting7.fx.FxContext
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.FxOutput
import uk.me.cormack.lighting7.fx.FxOutputType
import uk.me.cormack.lighting7.fx.FxTargetRef
import uk.me.cormack.lighting7.fx.FxTiming
import uk.me.cormack.lighting7.fx.PositionTarget
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoRigging
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Moving-head FX plan D11 against the desk: an FX's [uk.me.cormack.lighting7.fx.FxHead.aimAt] on the
 * show's own engine answers the pan, tilt and fine bytes `aim_fixtures` writes for the same point,
 * from the placements the show holds in memory, a rigging's pose included, and a re-hang reaches it.
 */
class McpFxHeadAimTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }

    private fun place(key: String, x: Double, y: Double, z: Double, riggingName: String? = null) {
        transaction(state.database) {
            val patch = DaoFixturePatch.find { DaoFixturePatches.key eq key }.first()
            patch.stageX = x
            patch.stageY = y
            patch.stageZ = z
            patch.basePitchDeg = 180.0
            if (riggingName != null) patch.rigging = DaoRigging.all().first { it.name == riggingName }
        }
    }

    private fun seed() {
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot-fine", 1)
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-5ch", "spot-truss", 30)
        LocateTestSupport.seedGroup(state, projectId, "spots", "spot-fine", "spot-truss")
        transaction(state.database) {
            DaoRigging.new {
                project = DaoProject.findById(projectId)!!
                name = "LX1"
                positionX = -2.0; positionY = 6.0; positionZ = 7.0
                yawDeg = 30.0; pitchDeg = 0.0; rollDeg = 0.0
            }
        }
        place("spot-fine", 0.0, 4.0, 6.0)
        place("spot-truss", 1.5, 0.0, -0.2, riggingName = "LX1")
        LocateTestSupport.reloadFixtures(state, projectId)
        state.show.fixtures.patchListChanged()
        awaitPlaced("spot-fine") { it?.world != null }
        awaitPlaced("spot-truss") { it?.world != null }
    }

    /**
     * Waits until the show's placement for [key] meets [done]. Placements are read on their own worker,
     * and a read queued by an earlier reload can land after a later change.
     */
    private fun awaitPlaced(key: String, done: (uk.me.cormack.lighting7.show.AimPlacement?) -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done(state.show.rigPlacements.placementOf(key))) {
            check(System.currentTimeMillis() < deadline) { "placement for $key never met the condition" }
            Thread.sleep(10)
        }
    }

    private fun aimed(point: String): Map<String, JsonObject> {
        val result = runBlocking {
            tools.executeTool(
                "aim_fixtures",
                Json.parseToJsonElement("""{"targets":[{"type":"group","key":"spots"}],$point,"near":"current","dryRun":true}""").jsonObject,
            )
        }
        assertTrue(result.success, result.result)
        return Json.parseToJsonElement(result.result).jsonObject["aimed"]!!.jsonArray
            .associate { it.jsonObject["fixture"]!!.jsonPrimitive.content to it.jsonObject }
    }

    private object Centre : Fx {
        override val name = "Centre"
        override val outputType = FxOutputType.POSITION
        override fun calculate(phase: Double, context: FxContext): FxOutput = FxOutput.Position(128u, 128u)
    }

    private fun heads() = state.show.fxEngine
        .paintedHeads(FxInstance(Centre, PositionTarget(FxTargetRef.group("spots")), FxTiming(cycle = CycleLength.ONE_BEAT)))
        .associate { it.key to it.context.head!! }

    private fun JsonObject.int(name: String): Int? = this[name]?.jsonPrimitive?.content?.toIntOrNull()

    @Test
    fun `aimAt lands the bytes aim_fixtures writes`() {
        seed()
        val expected = aimed(""""x":0.4,"y":2.5,"z":0.3""")
        val heads = heads()
        for (key in listOf("spot-fine", "spot-truss")) {
            val aim = assertNotNull(heads.getValue(key).aimAt(0.4, 2.5, 0.3), key)
            val position = FxOutput.Position.exact(aim.pan, aim.tilt)
            val want = expected.getValue(key)
            assertEquals(want["position"]!!.jsonPrimitive.content, "${position.pan},${position.tilt}", key)
            if (want.int("panFine") != null) {
                assertEquals(want.int("panFine"), position.panFine.toInt(), key)
                assertEquals(want.int("tiltFine"), position.tiltFine.toInt(), key)
            } else {
                assertEquals(0, position.panFine.toInt(), "$key has no fine: its aim is whole steps")
            }
        }
    }

    @Test
    fun `a re-hang reaches a running FX's aim`() {
        seed()
        val head = heads().getValue("spot-fine")
        val before = assertNotNull(head.aimAt(0.0, 2.0, 0.0))
        place("spot-fine", 3.0, 4.0, 6.0)
        state.show.fixtures.patchListChanged()
        awaitPlaced("spot-fine") { it?.world?.x == 3.0 }
        val after = assertNotNull(head.aimAt(0.0, 2.0, 0.0))
        assertTrue(after != before, "the head aims from where it now hangs: $before → $after")
    }
}
