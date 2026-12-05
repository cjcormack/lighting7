package uk.me.cormack.lighting7.routes

import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.fx.CycleUnit
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.FxSpawner
import uk.me.cormack.lighting7.fx.FxTargetFactory
import uk.me.cormack.lighting7.fx.FxTiming
import uk.me.cormack.lighting7.fx.lookFxSettings
import uk.me.cormack.lighting7.fx.settingsSnapshot
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.LookFxSpec
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.Timing
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Speed per step at the desk's doors (beat-timing plan D9, D10, D12): a new step FX is one beat a
 * step, a cycle sent with no unit is the whole cycle, and `STEP` is refused where it cannot mean
 * anything.
 */
class CycleUnitDoorsRoutesTest : RouteIntegrationTest() {

    private val engine get() = state.show.fxEngine

    private fun seedRig() {
        for (i in 0 until 4) LocateTestSupport.seedFixture(state, projectId, "hex", "hex-$i", 1 + 12 * i)
        LocateTestSupport.seedGroup(state, projectId, "hexes", "hex-0", "hex-1", "hex-2", "hex-3")
    }

    private val four = (0 until 4).map { CueTargetDto(TargetRef.Fixture.TYPE, "hex-$it") }

    @kotlinx.serialization.Serializable
    private data class AddFxRequestAnswer(val fxId: Long)

    private suspend fun HttpResponse.fxId(): Long {
        assertEquals(HttpStatusCode.OK, status, bodyAsText())
        return body<AddFxRequestAnswer>().fxId
    }

    private fun timingOf(fxId: Long) = assertNotNull(engine.getFx(fxId)).timing

    @Test
    fun `POST fx add starts a step FX at one beat a step, and a cycle sent alone is the whole cycle`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        suspend fun add(request: AddFxRequest) = client.post("/api/rest/fx/add") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }

        val chase = add(AddFxRequest(fxType = "ColourCycle", attribute = "rgbColour", targets = four)).fxId()
        assertEquals(1.0 to CycleUnit.STEP, timingOf(chase).let { it.cycle to it.cycleUnit })
        assertEquals(3.0, assertNotNull(engine.getFx(chase)).runCycle, "three colours, one beat each")
        assertEquals("STEP", engine.fxDto(assertNotNull(engine.getFx(chase))).cycleUnit)

        val whole = add(AddFxRequest(fxType = "ColourCycle", attribute = "rgbColour", targets = four, cycle = 4.0)).fxId()
        assertEquals(4.0 to CycleUnit.CYCLE, timingOf(whole).let { it.cycle to it.cycleUnit })

        val wave = add(AddFxRequest(fxType = "Wave", attribute = "dimmer", targets = four)).fxId()
        assertNull(timingOf(wave).cycleUnit)
        assertNull(engine.fxDto(assertNotNull(engine.getFx(wave))).cycleUnit)

        val refused = add(AddFxRequest(fxType = "Wave", attribute = "dimmer", targets = four, cycleUnit = "STEP"))
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        assertTrue("Wave" in refused.bodyAsText(), refused.bodyAsText())
        val head = add(
            AddFxRequest(fxType = "ColourCycle", attribute = "rgbColour", targets = four, cycleUnit = "STEP", timing = Timing.HEAD),
        )
        assertEquals(HttpStatusCode.BadRequest, head.status)
        assertTrue("HEAD" in head.bodyAsText(), head.bodyAsText())
    }

    @Test
    fun `the bare press and the group route start a step FX at one beat a step`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val press = client.post("/api/rest/projects/$projectId/programmer/fx") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerFxRequest(fxType = "ColourCycle", attribute = "rgbColour", targets = four))
        }
        assertEquals(HttpStatusCode.OK, press.status, press.bodyAsText())
        assertEquals(CycleUnit.STEP, timingOf(press.body<ProgrammerFxResponse>().fxId).cycleUnit)

        val group = client.post("/api/rest/groups/hexes/fx") {
            contentType(ContentType.Application.Json)
            setBody(AddGroupFxRequest(fxType = "ColourCycle", attribute = "rgbColour"))
        }
        assertEquals(HttpStatusCode.OK, group.status, group.bodyAsText())
        assertEquals(1.0 to CycleUnit.STEP, timingOf(group.body<AddGroupFxResponse>().fxId).let { it.cycle to it.cycleUnit })
    }

    @Test
    fun `PUT fx moves the unit keeping the running cycle, and refuses STEP where it cannot go`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        suspend fun put(id: Long, request: UpdateFxRequest) = client.put("/api/rest/fx/$id") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        val chase = client.post("/api/rest/fx/add") {
            contentType(ContentType.Application.Json)
            setBody(AddFxRequest(fxType = "ColourCycle", attribute = "rgbColour", targets = four))
        }.fxId()

        assertEquals(HttpStatusCode.OK, put(chase, UpdateFxRequest(cycleUnit = "CYCLE")).status)
        assertEquals(3.0 to CycleUnit.CYCLE, timingOf(chase).let { it.cycle to it.cycleUnit }, "Whole cycle keeps three beats")
        assertEquals(HttpStatusCode.OK, put(chase, UpdateFxRequest(cycleUnit = "STEP")).status)
        assertEquals(1.0 to CycleUnit.STEP, timingOf(chase).let { it.cycle to it.cycleUnit }, "Step keeps a beat a colour")
        assertEquals(HttpStatusCode.OK, put(chase, UpdateFxRequest(cycle = 0.5, cycleUnit = "STEP")).status)
        assertEquals(1.5, assertNotNull(engine.getFx(chase)).runCycle)
        assertEquals(HttpStatusCode.OK, put(chase, UpdateFxRequest(cycle = 4.0)).status)
        assertEquals(4.0 to CycleUnit.CYCLE, timingOf(chase).let { it.cycle to it.cycleUnit }, "a cycle sent alone is the whole cycle")

        assertEquals(HttpStatusCode.OK, put(chase, UpdateFxRequest(cycleUnit = "STEP")).status)
        val head = put(chase, UpdateFxRequest(timing = Timing.HEAD))
        assertFalse(head.status.isSuccess(), head.bodyAsText())
        assertEquals(CycleUnit.STEP, timingOf(chase).cycleUnit)

        assertEquals(HttpStatusCode.OK, put(chase, UpdateFxRequest(fxType = "RainbowCycle")).status)
        assertNull(assertNotNull(engine.getFx(chase)).storedCycleUnit, "an FX with no steps stores no unit")
        val refused = put(chase, UpdateFxRequest(cycleUnit = "STEP"))
        assertFalse(refused.status.isSuccess(), refused.bodyAsText())
    }

    @Test
    fun `a type swap that moves the unit and the clock keeps the time a cycle takes`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        suspend fun put(id: Long, request: UpdateFxRequest) = client.put("/api/rest/fx/$id") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        suspend fun add(request: AddFxRequest) = client.post("/api/rest/fx/add") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.fxId()

        // One beat a step at Own tempo 96 is 0.625 s; onto a wall-clock FX it is seconds.
        val steps = add(AddFxRequest(fxType = "PaletteSteps", attribute = "dimmer", targets = four, ownBpm = 96.0))
        assertEquals(CycleUnit.STEP, timingOf(steps).cycleUnit)
        assertEquals(HttpStatusCode.OK, put(steps, UpdateFxRequest(fxType = "FluorescentFlicker")).status)
        assertEquals(0.625 to null, timingOf(steps).let { it.cycle to it.cycleUnit })

        // Three seconds on Natural is six beats at the Own tempo 120 it lands on.
        val flicker = add(AddFxRequest(fxType = "FluorescentFlicker", attribute = "dimmer", targets = four, cycle = 3.0))
        assertEquals(HttpStatusCode.OK, put(flicker, UpdateFxRequest(fxType = "PaletteSteps")).status)
        assertEquals(6.0 to CycleUnit.CYCLE, timingOf(flicker).let { it.cycle to it.cycleUnit })
    }

    @Test
    fun `Record stores a script's step FX, which names no unit, as the whole cycle`() = testApplication {
        mountTestApp(state)
        seedRig()
        val target = FxTargetFactory.forFixture("hex-0", "rgbColour", null, state.show.fixtures.untypedGroupableFixture("hex-0"))
        val chase = FxInstance(state.show.fxRegistry.createFx("ColourCycle", emptyMap()), target, FxTiming(4.0))
        val (_, child) = fxInstancesToCueChildren(listOf(chase), null, state.show.fixtures).single()
        assertEquals(4.0 to "CYCLE", child.cycle to child.cycleUnit)
        assertEquals("CYCLE", chase.lookFxSettings().cycleUnit)
    }

    @Test
    fun `a GO reads a pre-plan null unit and CYCLE as one run, and sends STEP with its cycle`() = testApplication {
        mountTestApp(state)
        seedRig()
        val master1 = engine.speedMasters.masterStates().first().uuid
        val spec = LookFxSpec(
            fxType = "ColourCycle", family = "colour", attribute = "rgbColour", cycle = 4.0,
            blendMode = "OVERRIDE", order = "NORMAL",
        )
        val target = FxTargetFactory.forFixture("hex-0", "rgbColour", null, state.show.fixtures.untypedGroupableFixture("hex-0"))
        fun spawn(spec: LookFxSpec) = FxSpawner.createFxInstance(spec, target, state).settingsSnapshot(master1)
        val preplan = spawn(spec)
        val whole = spawn(spec.copy(cycleUnit = "CYCLE"))
        assertEquals(preplan.settings, whole.settings)
        assertNull(alignmentRequest(preplan, whole).cycle)

        val stepped = alignmentRequest(preplan, spawn(spec.copy(cycle = 1.0, cycleUnit = "STEP")))
        assertEquals(1.0 to "STEP", stepped.cycle to stepped.cycleUnit)
        val back = alignmentRequest(spawn(spec.copy(cycle = 1.0, cycleUnit = "STEP")), preplan)
        assertEquals(4.0, back.cycle)
        assertNull(back.cycleUnit, "a cycle alone is the whole cycle")
    }
}

