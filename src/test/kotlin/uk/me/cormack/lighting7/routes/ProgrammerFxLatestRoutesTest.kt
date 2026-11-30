package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.statement.bodyAsText
import io.ktor.client.plugins.websocket.sendSerialized
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.ExtendedColour
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LookFxDto
import uk.me.cormack.lighting7.models.PaletteFxDto
import uk.me.cormack.lighting7.plugins.FxChangeType
import uk.me.cormack.lighting7.plugins.FxChangedOutMessage
import uk.me.cormack.lighting7.plugins.FxErrorOutMessage
import uk.me.cormack.lighting7.plugins.InMessage
import uk.me.cormack.lighting7.plugins.KeyStackLayerDto
import uk.me.cormack.lighting7.plugins.ProgrammerFxToFrontInMessage
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.plugins.ProgrammerKeyStackInMessage
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.awaitOfType
import uk.me.cormack.lighting7.testsupport.createWsClient
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Values and programmer FX by latest (hall-notes D1–D5) through the doors that make them: a busk, a
 * Look layer press and `programmer.fxToFront`. `programmer.keyStack` is the desk's own answer to
 * whether an FX is held back, read by the same rule the tick applies, so these read it rather than a
 * channel the engine's live loops would race. The DMX half is `ProgrammerFxLatestTest`'s.
 */
class ProgrammerFxLatestRoutesTest : RouteIntegrationTest() {

    private val fxEngine get() = state.show.fxEngine

    private fun fxLayer(fxId: Long, head: String = "hex-1", attribute: String = "dimmer"): KeyStackLayerDto {
        val answer = ProgrammerHandler.keyStack(
            state, ProgrammerKeyStackInMessage("fixture", head, attribute, requestId = "r"),
        )
        return answer.stacks.single().layers.single { it.fxId == fxId }
    }

    private suspend fun HttpClient.busk(blendMode: String = "OVERRIDE"): FxInstance {
        val response = post("/api/rest/fx/add") {
            contentType(ContentType.Application.Json)
            setBody(AddFxRequest(fxType = "Wave", fixtureKey = "hex-1", attribute = "dimmer", blendMode = blendMode, programmerOwned = true))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return fxEngine.getActiveFx().single()
    }

    private suspend fun HttpClient.lookLayer(withFx: Boolean) {
        val look = ProgrammerRouteTestSupport.createLookBoundTo(
            this, projectId, "Warm ${fxEngine.getActiveFx().size}", rows = mapOf("dimmer" to "200"),
            effects = if (!withFx) emptyList() else listOf(
                LookFxDto(
                    targetType = "fixture", targetKey = "hex-1",
                    fxType = "Wave", family = "intensity", attribute = "dimmer",
                    cycle = 0.5, blendMode = "OVERRIDE", order = "NORMAL",
                ),
            ),
        )
        state.show.programmerLayerStack.add(
            source = LayerSource.look(look.id, UUID.fromString(look.uuid), look.name),
            targets = listOf(CueTargetDto("fixture", "hex-1")),
        )
    }

    /** A palette holding one colour Replace effect, which a press puts on as a layer and widens. */
    private suspend fun HttpClient.effectPalette(name: String): LayerSource {
        val response = post("/api/rest/projects/$projectId/palettes") {
            contentType(ContentType.Application.Json)
            setBody(
                PaletteInput(
                    name = name,
                    fx = PaletteFxDto(
                        fxType = "ColourCycle", family = "colour", attribute = "rgbColour",
                        cycle = 0.5, blendMode = "OVERRIDE", order = "NORMAL",
                    ),
                ),
            )
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        val palette = response.body<PaletteDto>()
        return LayerSource.palette(palette.id, UUID.fromString(palette.uuid), palette.name)
    }

    private fun writeDimmer(value: Int) = fxEngine.programmer.writeAttribute(
        ProgrammerOwner.WEB, state.show.fixtures.untypedGroupableFixture("hex-1"), "dimmer",
        CueAssignmentResolver.AttributeValue.Slider(value.toUByte()),
    )

    @Test
    fun `a Look pressed after an Override busk takes its attribute`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val busk = client.busk()
        assertEquals(false, fxLayer(busk.id).heldBack, "nothing written after it")

        client.lookLayer(withFx = false)
        val layer = fxLayer(busk.id)
        assertEquals(true, layer.heldBack)
        assertEquals("PROGRAMMER", layer.heldBackReason)
    }

    @Test
    fun `an Add busk rides on a Look pressed after it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val busk = client.busk(blendMode = "ADDITIVE")
        client.lookLayer(withFx = false)
        assertEquals(false, fxLayer(busk.id).heldBack)
    }

    @Test
    fun `a layer's own FX is over its own value`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        client.lookLayer(withFx = true)
        val spawned = fxEngine.getActiveFx().single()
        assertNotNull(spawned.programmerLayerId)
        assertEquals(false, fxLayer(spawned.id).heldBack, "the layer's FX is dated after its press")

        writeDimmer(90)
        assertEquals(true, fxLayer(spawned.id).heldBack, "a value written after the press holds it back")
    }

    @Test
    fun `Detach keeps a layer's FX over the values it had`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        client.lookLayer(withFx = true)
        val spawned = fxEngine.getActiveFx().single()
        val layerId = assertNotNull(spawned.programmerLayerId)

        assertNotNull(state.show.programmerLayerStack.detach(layerId))
        assertEquals(ProgrammerOwner.WEB, state.show.programmerStore.get("hex-1", "dimmer")?.owner, "the value is Local now")
        assertEquals(false, fxLayer(spawned.id).heldBack, "and still under the FX it was under")
    }

    @Test
    fun `widening a layer onto another head leaves the heads it held as dated as they were`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        val cycle = client.effectPalette("Cycle")
        val stack = state.show.programmerLayerStack
        stack.toggle(cycle, listOf(CueTargetDto("fixture", "hex-1")))
        val onHex1 = fxEngine.getActiveFx().single()
        fxEngine.programmer.writeAttribute(
            ProgrammerOwner.WEB, state.show.fixtures.untypedGroupableFixture("hex-1"), "rgbColour",
            CueAssignmentResolver.AttributeValue.Colour(ExtendedColour(java.awt.Color.RED)),
        )
        assertEquals(true, fxLayer(onHex1.id, attribute = "rgbColour").heldBack, "a value written after the press")

        stack.toggle(cycle, listOf(CueTargetDto("fixture", "hex-2")))
        assertEquals(1, state.show.programmerStore.layers.size, "the layer widened")
        assertEquals(onHex1, fxEngine.getFx(onHex1.id), "its FX on Hex 1 kept")
        assertEquals(true, fxLayer(onHex1.id, attribute = "rgbColour").heldBack, "and as dated as it was on Hex 1")
    }

    @Test
    fun `a restored layer is as late as it was`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        client.lookLayer(withFx = false)
        val busk = client.busk()
        assertEquals(false, fxLayer(busk.id).heldBack, "the busk started after the Look")
        val snapshot = state.show.programmerStore.snapshot()

        state.show.programmerLayerStack.remove(state.show.programmerStore.layers.single().layerId)
        fxEngine.programmer.restore(snapshot)
        state.show.programmerLayerStack.reinstate()

        assertEquals(1, state.show.programmerStore.layers.size)
        assertEquals(false, fxLayer(busk.id).heldBack, "the Look comes back with its own date, under the busk")
    }

    @Test
    fun `fxToFront takes back the keys a later value held, and refuses what it cannot date`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val busk = client.busk()
        writeDimmer(180)
        assertEquals(true, fxLayer(busk.id).heldBack)

        createWsClient().webSocket("/api") {
            sendSerialized<InMessage>(ProgrammerFxToFrontInMessage(busk.id))
            val changed = awaitOfType<FxChangedOutMessage>()
            assertEquals(FxChangeType.UPDATED, changed.changeType)
            assertEquals(busk.id, changed.fxId)
            assertEquals(false, fxLayer(busk.id).heldBack, "brought to front")

            sendSerialized<InMessage>(ProgrammerFxToFrontInMessage(987_654L))
            assertEquals(CODE_FX_NOT_FOUND, awaitOfType<FxErrorOutMessage>().code)
        }

        writeDimmer(60)
        assertEquals(true, fxLayer(busk.id).heldBack, "until a value is written after it")
    }
}
