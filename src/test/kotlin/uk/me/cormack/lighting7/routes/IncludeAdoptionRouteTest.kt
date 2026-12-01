package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.BlendMode
import uk.me.cormack.lighting7.fx.FxEngine
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.toggleLooseCue
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.LookFxDto
import uk.me.cormack.lighting7.plugins.ProgrammerClearTargetInMessage
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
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
 * Loading a cue gives one shape, live or not (hall-notes D15, D16, P2): a live cue's own effects are
 * adopted into the programmer in place, so the stage does not move, and Clear hands them back.
 *
 * Every effect here is a Wave whose low and high are equal, so its output is one level at any phase
 * and a frame can be compared while the engine runs in real time. Hex 1's dimmer is channel 1.
 */
class IncludeAdoptionRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun dmx(): Map<Int, UByte> =
        (state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController).currentValues.toMap()

    private fun channel(n: Int): Int = dmx()[n]?.toInt() ?: 0

    /** Wait for the engine's passes to settle channel 1 on [level]. */
    private fun settle(level: Int) {
        val deadline = System.currentTimeMillis() + 3_000
        while (channel(1) != level && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(level, channel(1), "channel 1 settles")
    }

    /** Every frame for [ms] is [expected]: nothing moved, not even for a pass. */
    private fun assertFrameHolds(expected: Map<Int, UByte>, ms: Long = 300) {
        val deadline = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < deadline) {
            assertEquals(expected, dmx(), "the frame")
            Thread.sleep(5)
        }
    }

    private fun flat(level: Int) = mapOf("low" to "$level", "high" to "$level")

    private fun adHoc(level: Int, blendMode: String) = CueAdHocFxDto(
        targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity",
        attribute = "dimmer", cycle = 1.0, blendMode = blendMode, order = "NORMAL", parameters = flat(level),
    )

    private suspend fun HttpClient.cue(
        name: String,
        rows: List<CueAttributeAssignmentDto> = emptyList(),
        adHocFx: List<CueAdHocFxDto> = emptyList(),
        layers: List<CueLayerDto> = emptyList(),
    ): Int {
        val stack = ProgrammerRouteTestSupport.createStack(this, projectId, "stack-for-$name")
        return post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = name, cueStackId = stack, attributeAssignments = rows, adHocFx = adHocFx, layers = layers))
        }.body<CueDetails>().id
    }

    private suspend fun HttpClient.include(cueId: Int): ProgrammerIncludeResponse =
        post("/api/rest/programmer/include") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerIncludeRequest(projectId = projectId.toString(), cueId = cueId))
        }.body()

    private suspend fun HttpClient.fire(cueId: Int) = post("$base/cues/$cueId/apply")

    private fun dimmer(value: String) = CueAttributeAssignmentDto(targetType = "fixture", targetKey = "hex-1", attribute = "dimmer", value = value)

    private fun only(): FxInstance = state.show.fxEngine.getActiveFx().filter { !it.leaving }.single()

    private fun seed() = LocateTestSupport.seedHex(state, projectId, "hex-1", 1)

    private fun live(): List<FxInstance> = state.show.fxEngine.getActiveFx().filter { !it.leaving }

    /** GO [cueId] on its own stack, as a stack's hold rather than a loose press. Answers the stack. */
    private fun go(cueId: Int): Int {
        val (stackId, entryId) = transaction(state.database) {
            DaoCueStackEntry.all().single { it.cue?.id?.value == cueId }.let { it.stackId to it.id.value }
        }
        state.show.cueStackManager.activateEntry(state, stackId, entryId)
        return stackId
    }

    private suspend fun HttpClient.update() = post("/api/rest/programmer/update") {
        contentType(ContentType.Application.Json)
        setBody(ProgrammerUpdateRequest(projectId = projectId.toString()))
    }

    @Test
    fun `including a live cue's Add effect takes the running instance over and the frame holds`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("add", rows = listOf(dimmer("100")), adHocFx = listOf(adHoc(40, "ADDITIVE")))
        client.fire(cueId)
        settle(140)
        val running = only()
        val before = dmx()

        val response = client.include(cueId)

        assertFrameHolds(before)
        assertEquals(1, response.fxSpawned, "the adopted effect is the programmer's now")
        assertEquals(0, response.fxAlreadyRunning)
        val adopted = only()
        assertTrue(adopted === running, "the same instance, phase and all")
        assertNull(adopted.cueId)
        assertTrue(adopted.isLocalFx)
        assertEquals(cueId, adopted.programmerOrigin?.cueId)
    }

    @Test
    fun `including a live cue whose row and Override effect share a key leaves the effect on top`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("over", rows = listOf(dimmer("200")), adHocFx = listOf(adHoc(60, "OVERRIDE")))
        client.fire(cueId)
        settle(60)
        val before = dmx()

        client.include(cueId)

        // The included value is dated before the adopted effect (D1), so the effect is not held back.
        assertFrameHolds(before)
        assertTrue(only().heldBackHeads.isEmpty())
    }

    @Test
    fun `including a live cue's Look layer with an Add effect hands the layer the cue's instance`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val look = ProgrammerRouteTestSupport.createLookBoundTo(
            client, projectId, "Glow", rows = mapOf("dimmer" to "100"),
            effects = listOf(
                LookFxDto(
                    targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity",
                    attribute = "dimmer", cycle = 1.0, blendMode = "ADDITIVE", order = "NORMAL", parameters = flat(30),
                ),
            ),
        )
        val cueId = client.cue("layered", layers = listOf(CueLayerDto(lookId = look.id, sortOrder = 0)))
        client.fire(cueId)
        settle(130)
        val running = only()
        val before = dmx()

        client.include(cueId)

        assertFrameHolds(before)
        val adopted = only()
        assertTrue(adopted === running, "adopted, never doubled")
        assertNull(adopted.cueId)
        assertNotNull(adopted.programmerLayerFxKey)
        assertTrue(FxEngine.isProgrammerFxPriority(adopted.priority))
    }

    @Test
    fun `a cue loaded live or not arrives as the same card`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("same", adHocFx = listOf(adHoc(40, "ADDITIVE")))

        client.include(cueId)
        val notLive = only()
        clearProgrammerCompletely(state)
        client.fire(cueId)
        settle(40)
        client.include(cueId)
        val live = only()

        for (effect in listOf(notLive, live)) {
            assertTrue(effect.isLocalFx)
            assertNull(effect.cueId)
            assertEquals(cueId, effect.programmerOrigin?.cueId)
        }
        val dto = state.show.fxEngine.fxDtos(listOf(live)).single()
        assertEquals(cueId, dto.programmerOrigin?.cueId)
        assertFalse(dto.editedSinceInclude)
    }

    @Test
    fun `Clear hands an adopted effect back to its live cue in phase, edits undone`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("back", rows = listOf(dimmer("100")), adHocFx = listOf(adHoc(40, "ADDITIVE")))
        client.fire(cueId)
        settle(140)
        val running = only()
        val startedAt = running.startedAtMs
        val before = dmx()
        client.include(cueId)

        state.show.fxEngine.updateFx(running.id, newBlendMode = BlendMode.MAX)
        assertTrue(state.show.fxEngine.fxDtos(listOf(only())).single().editedSinceInclude, "an edit is a change to write back")

        clearProgrammerCompletely(state)

        val back = only()
        assertEquals(running.id, back.id)
        assertEquals(startedAt, back.startedAtMs, "not restarted")
        assertEquals(cueId, back.cueId)
        assertEquals(state.show.cueStackManager.holds.priorityOf(cueId), back.priority)
        assertEquals(BlendMode.ADDITIVE, back.blendMode, "as the cue stores it")
        assertNull(back.programmerOrigin)
        settle(140)
        assertEquals(before, dmx())
    }

    @Test
    fun `Clear stops an adopted effect whose cue has gone`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("gone", adHocFx = listOf(adHoc(40, "ADDITIVE")))
        client.fire(cueId)
        settle(40)
        client.include(cueId)
        state.show.cueStackManager.holds.toggleLooseCue(state, cueId)
        assertFalse(state.show.cueStackManager.holds.isHeld(cueId))
        assertEquals(1, state.show.fxEngine.getActiveFx().size, "the programmer keeps it while the cue is off")

        clearProgrammerCompletely(state)

        assertTrue(state.show.fxEngine.getActiveFx().none { !it.leaving })
    }

    @Test
    fun `firing the cue again while the programmer holds its effect does not start a second`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("again", rows = listOf(dimmer("100")), adHocFx = listOf(adHoc(40, "ADDITIVE")))
        client.fire(cueId)
        settle(140)
        client.include(cueId)
        val holds = state.show.cueStackManager.holds

        holds.toggleLooseCue(state, cueId)
        holds.toggleLooseCue(state, cueId)

        assertTrue(holds.isHeld(cueId))
        assertEquals(1, state.show.fxEngine.getActiveFx().count { !it.leaving }, "one instance, the programmer's")
        clearProgrammerCompletely(state)
        assertEquals(cueId, only().cueId, "and the cue has it back")
    }

    @Test
    fun `removing a layer that took a live cue's effect hands it back`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val look = ProgrammerRouteTestSupport.createLookBoundTo(
            client, projectId, "Glow", rows = mapOf("dimmer" to "100"),
            effects = listOf(
                LookFxDto(
                    targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity",
                    attribute = "dimmer", cycle = 1.0, blendMode = "ADDITIVE", order = "NORMAL", parameters = flat(30),
                ),
            ),
        )
        val cueId = client.cue("layered", layers = listOf(CueLayerDto(lookId = look.id, sortOrder = 0)))
        client.fire(cueId)
        settle(130)
        val running = only()
        client.include(cueId)

        val layer = state.show.programmerStore.layers.single()
        state.show.programmerLayerStack.remove(layer.layerId)

        val back = only()
        assertTrue(back.id == running.id)
        assertEquals(cueId, back.cueId)
        assertNull(back.programmerLayerFxKey)
    }

    @Test
    fun `including a live cue on a stack below full FX amount keeps its weight`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("half", rows = listOf(dimmer("100")), adHocFx = listOf(adHoc(40, "ADDITIVE")))
        val stackId = go(cueId)
        state.show.cueStackManager.setFxAmount(stackId, 0.5)
        settle(120)
        val before = dmx()

        client.include(cueId)

        assertNull(only().cueId)
        assertFrameHolds(before)
    }

    @Test
    fun `two children on one key are each adopted as the child they are`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue(
            "twins", rows = listOf(dimmer("100")),
            adHocFx = listOf(adHoc(20, "ADDITIVE"), adHoc(30, "ADDITIVE")),
        )
        client.fire(cueId)
        settle(150)

        client.include(cueId)

        val adopted = live()
        assertEquals(2, adopted.size)
        for (effect in adopted) {
            assertEquals(effect.layerFxUuid?.toString(), effect.programmerOrigin?.childUuid, "paired by its row")
        }
        assertTrue(state.show.fxEngine.fxDtos(adopted).none { it.editedSinceInclude })
    }

    @Test
    fun `a child edited since the GO is adopted as it runs and reads as edited`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("stale", rows = listOf(dimmer("100")), adHocFx = listOf(adHoc(40, "ADDITIVE")))
        client.fire(cueId)
        settle(140)
        transaction(state.database) { DaoCueAdHocFxEntity.all().single { it.cue.id.value == cueId }.blendMode = "MAX" }
        val before = dmx()

        client.include(cueId)

        assertFrameHolds(before)
        val adopted = only()
        assertEquals(BlendMode.ADDITIVE, adopted.blendMode, "the stage does not move")
        assertTrue(state.show.fxEngine.fxDtos(listOf(adopted)).single().editedSinceInclude, "the difference is shown")
    }

    @Test
    fun `Clear after an Update hands the effect back as the cue now stores it`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("written", rows = listOf(dimmer("100")), adHocFx = listOf(adHoc(40, "ADDITIVE")))
        client.fire(cueId)
        settle(140)
        val running = only()
        client.include(cueId)
        state.show.fxEngine.updateFx(running.id, newBlendMode = BlendMode.MAX)

        client.update()
        assertEquals("MAX", transaction(state.database) { DaoCueAdHocFxEntity.all().single { it.cue.id.value == cueId }.blendMode })
        clearProgrammerCompletely(state)

        val back = live().single()
        assertEquals(running.id, back.id)
        assertEquals(cueId, back.cueId)
        assertEquals(BlendMode.MAX, back.blendMode, "as the cue stores it now")
    }

    @Test
    fun `releasing the heads of an adopted effect hands it back to its cue`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("release", adHocFx = listOf(adHoc(40, "ADDITIVE")))
        client.fire(cueId)
        settle(40)
        val running = only()
        client.include(cueId)

        val answer = ProgrammerHandler.clearTarget(state, ProgrammerClearTargetInMessage("fixture", "hex-1"))

        assertEquals(1, answer.fx)
        val back = only()
        assertEquals(running.id, back.id)
        assertEquals(cueId, back.cueId)
        assertNull(back.adoptedFrom)
    }

    @Test
    fun `a programmer copy of an effect its cue runs again is stopped on Clear, not handed back`() = testApplication {
        mountTestApp(state)
        seed()
        val client = jsonClient()
        val cueId = client.cue("undo", rows = listOf(dimmer("100")), adHocFx = listOf(adHoc(40, "ADDITIVE")))
        client.fire(cueId)
        settle(140)
        client.include(cueId)
        val engine = state.show.fxEngine
        val beforeClear = engine.localFxSnapshot()
        clearProgrammerCompletely(state)
        engine.restoreLocalFx(beforeClear, fadeMs = 0) { _, _ -> false }
        assertEquals(2, live().size, "the undo's copy beside the cue's own")

        clearProgrammerCompletely(state)

        assertEquals(cueId, live().single().cueId, "one, the cue's")
    }
}
