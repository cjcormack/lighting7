package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.IncludedTarget
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.midi.SurfaceIncludeArm
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Include, then a pad (hall-notes D8): a palette or Look pad goes into the programmer as its tile
 * does, a cue pad runs the programmer's Include of its cue, a stack pad is refused, and *Include all
 * pads* loads every held palette and Look pad in press order and lets the holds go. Hex 1's dimmer is
 * channel 1; Hex 2's is channel 13.
 */
class IncludeFromPadRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        state.show.fixtures.patchListChanged()
    }

    private fun channel(n: Int): Int =
        (state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController).currentValues[n]?.toInt() ?: 0

    private suspend fun HttpClient.palette(name: String, attribute: String, value: String): PaletteDto =
        post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = name, rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", attribute, value))))
        }.body()

    private suspend fun HttpClient.look(name: String, vararg rows: LookRowDto): LookDetails =
        post("$base/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = name, rows = rows.toList()))
        }.body()

    private fun dimmerRow(key: String, value: String) = LookRowDto("fixture", key, "dimmer", value)

    private suspend fun HttpClient.bank(vararg pads: BuskLayoutPad): List<Int> {
        val page = post("$base/busk/pages") {
            contentType(ContentType.Application.Json)
            setBody(CreateBuskPageRequest("pads"))
        }.body<BuskPageDto>()
        val resp = put("$base/busk/pages/${page.id}/layout") {
            contentType(ContentType.Application.Json)
            val bank = BuskLayoutBank(name = "pads", solo = false, pads = pads.toList())
            setBody(BuskLayoutRequest(listOf(BuskLayoutRow(listOf(BuskLayoutColumn(width = 12, banks = listOf(bank)))))))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body<BuskPageDto>().rows.single().columns.single().banks.single().pads.map { it.id }
    }

    private suspend fun HttpClient.pressRaw(
        padId: Int,
        include: Boolean,
        vararg keys: String,
        families: List<String>? = null,
    ): HttpResponse =
        post("$base/busk/pads/$padId/press") {
            contentType(ContentType.Application.Json)
            setBody(BuskPressRequest(targets = keys.map { CueTargetDto("fixture", it) }, families = families, include = include))
        }

    private suspend fun HttpClient.press(
        padId: Int,
        include: Boolean,
        vararg keys: String,
        families: List<String>? = null,
    ): BuskPressResponse {
        val resp = pressRaw(padId, include, *keys, families = families)
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private suspend fun HttpClient.cue(name: String, key: String, value: String, stackId: Int? = null): Int =
        post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = name, cueStackId = stackId, attributeAssignments = listOf(CueAttributeAssignmentDto("fixture", key, "dimmer", value))))
        }.body<CueDetails>().id

    @Test
    fun `an included palette pad lands in the programmer and is not held`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val half = client.palette("Half", "dimmer", "pct:50")
        val (pad) = client.bank(BuskLayoutPad(paletteId = half.id))

        val answer = client.press(pad, include = true, "hex-1")
        assertEquals("applied", answer.action)
        assertTrue(answer.include)
        assertFalse(state.show.padHolds.isHeld(UUID.fromString(half.uuid)), "no pad hold")
        assertTrue(state.show.programmerStore.entries().any { it.fixtureKey == "hex-1" && it.attribute == "dimmer" }, "a programmer value")
        assertEquals(128, channel(1))
    }

    @Test
    fun `an included Look pad becomes a programmer layer, and a plain press of it is still a hold`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val (pad) = client.bank(BuskLayoutPad(lookId = warm.id))

        client.press(pad, include = true)
        assertEquals(listOf("Warm"), state.show.programmerStore.layers.map { it.source.name })
        assertTrue(state.show.padHolds.layers().isEmpty())

        client.press(pad, include = false)
        assertEquals(listOf("Warm"), state.show.padHolds.layers().map { it.source.name }, "without Include a pad is playback")
        assertEquals(200, channel(1))
    }

    @Test
    fun `a cue pad under Include runs the programmer's Include of its cue`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val cueId = client.cue("Loose", "hex-2", "70")
        val (pad) = client.bank(BuskLayoutPad(cueId = cueId))

        val answer = client.press(pad, include = true)
        assertEquals("included", answer.action)
        assertFalse(state.show.cueStackManager.holds.looseHeld(cueId), "no loose hold")
        assertEquals(IncludedTarget.Kind.CUE, state.show.programmerStore.lastIncludedTarget?.kind)
        assertEquals(cueId, state.show.programmerStore.lastIncludedTarget?.targetId)
        assertEquals(70, channel(13))
    }

    @Test
    fun `a cue pad's Include takes the press's mask`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val cueId = client.post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(
                NewCue(
                    name = "Loose",
                    attributeAssignments = listOf(
                        CueAttributeAssignmentDto("fixture", "hex-2", "dimmer", "70"),
                        CueAttributeAssignmentDto("fixture", "hex-2", "rgbColour", "#ff0000"),
                    ),
                ),
            )
        }.body<CueDetails>().id
        val (pad) = client.bank(BuskLayoutPad(cueId = cueId))

        assertEquals("included", client.press(pad, include = true, families = listOf("INTENSITY")).action)
        val included = state.show.programmerStore.entries().filter { it.fixtureKey == "hex-2" }.map { it.attribute }
        assertEquals(listOf("dimmer"), included, "only the masked family comes in")
    }

    @Test
    fun `a stack pad under Include is refused and its stack does not move`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val stackId = client.post("$base/cue-stacks") {
            contentType(ContentType.Application.Json)
            setBody(NewCueStack(name = "Song", inRunningOrder = false))
        }.body<CueStackDetails>().id
        client.cue("Verse", "hex-1", "90", stackId)
        val (pad) = client.bank(BuskLayoutPad(cueStackId = stackId))

        val resp = client.pressRaw(pad, include = true)
        assertEquals(HttpStatusCode.BadRequest, resp.status)
        assertEquals(CODE_INCLUDE_NEEDS_CUE, Json.parseToJsonElement(resp.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content)
        assertFalse(state.show.cueStackManager.isStackActive(stackId))
    }

    @Test
    fun `Include all pads loads the held pads in press order and lets the holds go`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val bright = client.look("Bright", dimmerRow("hex-1", "200"))
        val dim = client.look("Dim", dimmerRow("hex-1", "60"))
        val red = client.palette("Red", "rgbColour", "#ff0000")
        val cueId = client.cue("Loose", "hex-2", "70")
        val (brightPad, dimPad, redPad, cuePad) = client.bank(
            BuskLayoutPad(lookId = bright.id), BuskLayoutPad(lookId = dim.id), BuskLayoutPad(paletteId = red.id), BuskLayoutPad(cueId = cueId),
        )
        client.press(dimPad, include = false)
        client.press(redPad, include = false, "hex-2")
        client.press(brightPad, include = false)
        client.press(cuePad, include = false)
        assertEquals(200, channel(1), "Bright pressed last")

        val resp = client.post("$base/busk/pads/include-all")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        assertEquals(BuskIncludeAllResponse(included = 3, released = 3), resp.body<BuskIncludeAllResponse>())

        assertEquals(listOf("Dim", "Bright"), state.show.programmerStore.layers.map { it.source.name }, "press order, latest on top")
        assertTrue(state.show.programmerStore.entries().any { it.fixtureKey == "hex-2" && it.attribute == "rgbColour" }, "the value palette as a value")
        assertTrue(state.show.padHolds.layers().isEmpty(), "the holds let go")
        assertTrue(state.show.cueStackManager.holds.looseHeld(cueId), "a cue pad's loose hold is not a pad hold")
        assertEquals(200, channel(1), "the stage reads as it did")
    }

    @Test
    fun `Include all pads counts and lets go each layer it loaded, not each record`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val red = client.palette("Red", "rgbColour", "#ff0000")
        val dim = client.look("Dim", dimmerRow("hex-1", "60"))
        val (redPad, dimPad) = client.bank(BuskLayoutPad(paletteId = red.id), BuskLayoutPad(lookId = dim.id))
        client.press(redPad, include = false, "hex-1")
        client.press(dimPad, include = false)
        client.press(redPad, include = false, "hex-2")
        assertEquals(listOf("Red", "Dim", "Red"), state.show.padHolds.layers().map { it.source.name }, "Red not on top: a second layer")

        val result = client.post("$base/busk/pads/include-all").body<BuskIncludeAllResponse>()
        assertEquals(BuskIncludeAllResponse(included = 3, released = 3), result)
        assertTrue(state.show.padHolds.layers().isEmpty())
    }

    @Test
    fun `releasing pad layers by identity keeps another layer of the same record`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val red = client.palette("Red", "rgbColour", "#ff0000")
        val dim = client.look("Dim", dimmerRow("hex-1", "60"))
        val (redPad, dimPad) = client.bank(BuskLayoutPad(paletteId = red.id), BuskLayoutPad(lookId = dim.id))
        client.press(redPad, include = false, "hex-1")
        client.press(dimPad, include = false)
        client.press(redPad, include = false, "hex-2")
        val (firstRed, _, secondRed) = state.show.padHolds.layers()

        assertEquals(1, state.show.padHolds.releaseLayers(listOf(firstRed)))
        assertEquals(listOf(secondRed.layerId), state.show.padHolds.layers().filter { it.source.name == "Red" }.map { it.layerId })
    }

    @Test
    fun `Include all pads leaves a pad the programmer already holds on, rather than toggling it off`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val (pad) = client.bank(BuskLayoutPad(lookId = warm.id))
        client.press(pad, include = true)
        client.press(pad, include = false)

        val result = client.post("$base/busk/pads/include-all").body<BuskIncludeAllResponse>()
        assertEquals(BuskIncludeAllResponse(included = 1, released = 1), result)
        assertEquals(listOf("Warm"), state.show.programmerStore.layers.map { it.source.name })
        assertEquals(200, channel(1))
    }

    @Test
    fun `a surface's Include key spends a one-shot arm on its next pad, on its own device`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val dim = client.look("Dim", dimmerRow("hex-2", "60"))
        val (warmPad, dimPad) = client.bank(BuskLayoutPad(lookId = warm.id), BuskLayoutPad(lookId = dim.id))
        val (warmUuid, dimUuid) = transaction(state.database) { DaoBuskPad[warmPad].uuid to DaoBuskPad[dimPad].uuid }
        val actions = DefaultSurfaceActions(state)

        assertEquals(ActionOutcome.Done("armed"), actions.armInclude("x-touch"))
        assertEquals(ActionOutcome.Done("applied"), actions.pressPad(warmUuid, "other"))
        assertEquals(listOf("Warm"), state.show.padHolds.layers().map { it.source.name }, "another device's key is not armed")

        assertEquals(ActionOutcome.Done("applied"), actions.pressPad(dimUuid, "x-touch"))
        assertEquals(listOf("Dim"), state.show.programmerStore.layers.map { it.source.name }, "the armed device's pad is included")
        assertEquals(SurfaceIncludeArm.Mode.OFF, state.surfaceIncludeArm.mode("x-touch"), "and the arm is spent")
    }

    @Test
    fun `a refused pad press leaves a surface's one-shot arm armed`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val half = client.palette("Half", "dimmer", "pct:50")
        val (pad) = client.bank(BuskLayoutPad(paletteId = half.id))
        val padUuid = transaction(state.database) { DaoBuskPad[pad].uuid }
        val actions = DefaultSurfaceActions(state)
        state.deskSelection.clear()

        actions.armInclude("x-touch")
        val refused = actions.pressPad(padUuid, "x-touch")
        assertTrue(refused is ActionOutcome.Refused, "a generic palette with nothing selected: $refused")
        assertEquals(SurfaceIncludeArm.Mode.ARMED, state.surfaceIncludeArm.mode("x-touch"), "the arm waits for a press the desk takes")
    }
}
