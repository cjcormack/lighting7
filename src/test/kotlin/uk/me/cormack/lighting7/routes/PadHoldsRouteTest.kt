package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.PadHolds
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Busk pads as playback (hall-notes D6, D7): a palette or Look pad takes a pad hold above the stacks
 * and below the programmer, writes what it wrote from the programmer (P2), and Clear and Record leave
 * it alone. Hex 1's dimmer is channel 1, its red channel 2; Hex 2's dimmer is channel 13.
 */
class PadHoldsRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        state.show.fixtures.patchListChanged()
    }

    private fun dmx(): Map<Int, UByte> =
        (state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController).currentValues.toMap()

    private fun channel(n: Int): Int = dmx()[n]?.toInt() ?: 0

    private suspend fun HttpClient.palette(name: String, attribute: String, value: String): PaletteDto {
        val resp = post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = name, rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", attribute, value))))
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private suspend fun HttpClient.look(name: String, vararg rows: LookRowDto): LookDetails {
        val resp = post("$base/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = name, rows = rows.toList()))
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private fun dimmerRow(key: String, value: String) = LookRowDto("fixture", key, "dimmer", value)

    /** One page, one column, one bank holding [pads]; returns the pad ids in order. */
    private var pageCount = 0

    private suspend fun HttpClient.bank(solo: Boolean, vararg pads: BuskLayoutPad): List<Int> {
        val page = post("$base/busk/pages") {
            contentType(ContentType.Application.Json)
            setBody(CreateBuskPageRequest("pads ${++pageCount}"))
        }.body<BuskPageDto>()
        val resp = put("$base/busk/pages/${page.id}/layout") {
            contentType(ContentType.Application.Json)
            val bank = BuskLayoutBank(name = "pads", solo = solo, pads = pads.toList())
            setBody(BuskLayoutRequest(listOf(BuskLayoutRow(listOf(BuskLayoutColumn(width = 12, banks = listOf(bank)))))))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body<BuskPageDto>().rows.single().columns.single().banks.single().pads.map { it.id }
    }

    private suspend fun HttpClient.press(padId: Int, vararg keys: String): BuskPressResponse {
        val resp = post("$base/busk/pads/$padId/press") {
            contentType(ContentType.Application.Json)
            setBody(BuskPressRequest(targets = keys.map { CueTargetDto("fixture", it) }))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private fun programmerEmpty(): Boolean =
        state.show.programmerStore.layers.isEmpty() && state.show.programmerStore.entries().isEmpty()

    @Test
    fun `a value palette pad writes the DMX its programmer press wrote, and touches no programmer value`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val red = client.palette("Red", "rgbColour", "#ff0000")
        val (pad) = client.bank(solo = false, BuskLayoutPad(paletteId = red.id))

        state.show.programmerLayerStack.toggle(LayerSource.palette(red.id, UUID.fromString(red.uuid), "Red"), listOf(CueTargetDto("fixture", "hex-1")))
        val fromProgrammer = dmx()
        state.show.programmerLayerStack.toggle(LayerSource.palette(red.id, UUID.fromString(red.uuid), "Red"), listOf(CueTargetDto("fixture", "hex-1")))
        assertTrue(programmerEmpty())

        assertEquals("applied", client.press(pad, "hex-1").action)
        assertEquals(fromProgrammer, dmx(), "the same frame")
        assertTrue(programmerEmpty(), "a pad is playback")
    }

    @Test
    fun `a Look pad writes the DMX its programmer press wrote`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"), dimmerRow("hex-2", "90"))
        val (pad) = client.bank(solo = false, BuskLayoutPad(lookId = warm.id))
        val source = LayerSource.look(warm.id, UUID.fromString(warm.uuid), "Warm")

        state.show.programmerLayerStack.toggle(source, emptyList())
        val fromProgrammer = dmx()
        state.show.programmerLayerStack.toggle(source, emptyList())

        client.press(pad)
        assertEquals(fromProgrammer, dmx(), "the same frame")
        assertEquals(200, channel(1))
        assertEquals(90, channel(13))
    }

    @Test
    fun `two pads on one attribute are latest press on top, and releasing the top one shows the other`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val bright = client.look("Bright", dimmerRow("hex-1", "200"))
        val dim = client.look("Dim", dimmerRow("hex-1", "60"))
        val (brightPad, dimPad) = client.bank(solo = false, BuskLayoutPad(lookId = bright.id), BuskLayoutPad(lookId = dim.id))

        client.press(brightPad)
        client.press(dimPad)
        assertEquals(60, channel(1), "the later press")

        client.press(brightPad)
        assertEquals(60, channel(1), "Bright released, Dim stays")
        client.press(brightPad)
        assertEquals(200, channel(1), "Bright pressed again is on top")

        client.press(brightPad)
        assertEquals(60, channel(1))
    }

    @Test
    fun `a programmer value beats a pad, and Clear leaves the pad`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val (pad) = client.bank(solo = false, BuskLayoutPad(lookId = warm.id))

        client.press(pad)
        ProgrammerHandler.set(state, TargetRef.Fixture("hex-1"), "dimmer", "50", 0)
        assertEquals(50, channel(1), "the programmer is over the pad tier")

        clearProgrammerCompletely(state)
        assertEquals(200, channel(1), "Clear lets the programmer go and the pad shows")
        assertTrue(state.show.padHolds.isHeld(UUID.fromString(warm.uuid)))
    }

    @Test
    fun `a pad is over a running stack's cue`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val (pad) = client.bank(solo = false, BuskLayoutPad(lookId = warm.id))
        val stackId = client.post("$base/cue-stacks") {
            contentType(ContentType.Application.Json)
            setBody(NewCueStack(name = "Main"))
        }.body<CueStackDetails>().id
        client.post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = "Q1", cueStackId = stackId, attributeAssignments = listOf(CueAttributeAssignmentDto("fixture", "hex-1", "dimmer", "30"))))
        }
        state.show.cueStackManager.go(state, stackId)
        assertEquals(30, channel(1))

        client.press(pad)
        assertEquals(200, channel(1), "pads are above the cue stacks")
        client.press(pad)
        assertEquals(30, channel(1), "and the stack shows again when the pad lets go")
    }

    @Test
    fun `Record reads the programmer, never a pad`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val (pad) = client.bank(solo = false, BuskLayoutPad(lookId = warm.id))
        client.press(pad)
        ProgrammerHandler.set(state, TargetRef.Fixture("hex-2"), "dimmer", "51", 0)

        val resp = client.post("/api/rest/programmer/record") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerRecordRequest(mode = "CREATE"))
        }
        assertTrue(resp.status.value in 200..201, resp.bodyAsText())
        val recorded = resp.body<ProgrammerRecordResponse>()
        assertEquals(0, recorded.layersWritten, "no Look layer from the pad")
        assertEquals(listOf("hex-2"), recorded.cue.attributeAssignments.map { it.targetKey }.distinct())
    }

    @Test
    fun `release-all lets every pad hold and cue pad go, and leaves the programmer`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val red = client.palette("Red", "rgbColour", "#ff0000")
        val cueId = client.post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = "Loose", attributeAssignments = listOf(CueAttributeAssignmentDto("fixture", "hex-2", "dimmer", "70"))))
        }.body<CueDetails>().id
        val (lookPad, redPad, cuePad) = client.bank(
            solo = false, BuskLayoutPad(lookId = warm.id), BuskLayoutPad(paletteId = red.id), BuskLayoutPad(cueId = cueId),
        )
        client.press(lookPad)
        client.press(redPad, "hex-2")
        client.press(cuePad)
        ProgrammerHandler.set(state, TargetRef.Fixture("hex-1"), "dimmer", "40", 0)

        val resp = client.post("$base/busk/pads/release-all")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        assertEquals(BuskReleaseAllResponse(padHolds = 2, cues = 1), resp.body<BuskReleaseAllResponse>())
        assertTrue(state.show.padHolds.layers().isEmpty())
        assertFalse(state.show.cueStackManager.holds.looseHeld(cueId))
        assertEquals(40, channel(1), "the programmer's value stays")
        assertEquals(0, channel(13))
    }

    @Test
    fun `a Look edit reaches the pad holding it, in its place`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val dim = client.look("Dim", dimmerRow("hex-1", "60"))
        val (warmPad, dimPad) = client.bank(solo = false, BuskLayoutPad(lookId = warm.id), BuskLayoutPad(lookId = dim.id))
        client.press(warmPad)
        client.press(dimPad)

        val put = client.put("$base/looks/${warm.id}") {
            contentType(ContentType.Application.Json)
            setBody(mapOf("rows" to listOf(dimmerRow("hex-1", "120"), dimmerRow("hex-2", "120"))))
        }
        assertEquals(HttpStatusCode.OK, put.status, put.bodyAsText())
        assertEquals(60, channel(1), "Warm stays under Dim")
        assertEquals(120, channel(13), "and lands its new row")
    }

    @Test
    fun `a pad's held cue is no stored cue on the holds frame or the Update checklist`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val (pad) = client.bank(solo = false, BuskLayoutPad(lookId = warm.id))
        client.press(pad)

        assertTrue(state.show.cueStackManager.holds.heldCueIds().any { PadHolds.isPadCueId(it) }, "held as a loose hold")
        assertTrue(state.cueHoldsFrame.value.cues.none { PadHolds.isPadCueId(it.cueId) }, "but not a cue on the wire")

        ProgrammerHandler.set(state, TargetRef.Fixture("hex-1"), "dimmer", "50", 0)
        val checklist = buildUpdateChecklist(state, null)
        assertTrue(checklist.stacks.isEmpty(), "a key over a pad is not attributed to a cue")
        assertEquals(listOf("hex-1"), checklist.unattributed.map { it.targetKey })
    }

    @Test
    fun `a family replacement narrows a pad below and keeps its place`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val half = client.palette("Half", "dimmer", "pct:50")
        val warm = client.look("Warm", dimmerRow("hex-2", "200"))
        val (halfPad, warmPad) = client.bank(solo = false, BuskLayoutPad(paletteId = half.id), BuskLayoutPad(lookId = warm.id))
        client.press(halfPad, "hex-1", "hex-2")
        client.press(warmPad)
        assertEquals(200, channel(13), "Warm over Half on hex-2")

        // A second dimmer palette replaces Half on hex-1 alone (its family); Half keeps hex-2 below Warm.
        val full = client.palette("Full", "dimmer", "pct:100")
        val (fullPad) = client.bank(solo = false, BuskLayoutPad(paletteId = full.id))
        assertEquals(1, client.press(fullPad, "hex-1").released)
        assertEquals(255, channel(1))
        assertEquals(200, channel(13), "Half, narrowed, stays under Warm")
        client.press(warmPad)
        assertEquals(128, channel(13), "and shows when Warm lets go")
        assertEquals(setOf("Full@hex-1", "Half@hex-2"), state.show.padHolds.layers().map { "${it.source.name}@${it.targets.joinToString("+") { t -> t.key }}" }.toSet())
    }

    @Test
    fun `a Look pad's effect runs in the pad tier, and Clear leaves it`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val resp = client.post("$base/looks") {
            contentType(ContentType.Application.Json)
            setBody(
                CreateLookRequest(
                    name = "Pulse",
                    rows = listOf(dimmerRow("hex-1", "200")),
                    fx = listOf(
                        uk.me.cormack.lighting7.models.LookFxDto(
                            targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity",
                            attribute = "dimmer", cycle = 0.5, blendMode = "OVERRIDE", order = "NORMAL",
                        ),
                    ),
                ),
            )
        }
        val pulse = resp.body<LookDetails>()
        val (pad) = client.bank(solo = false, BuskLayoutPad(lookId = pulse.id))

        assertEquals(1, client.press(pad).fxCount)
        val effect = state.show.fxEngine.getActiveFx().single()
        assertTrue(PadHolds.isPadCueId(effect.cueId), "the pad's hold runs it")
        assertFalse(uk.me.cormack.lighting7.fx.FxEngine.isProgrammerFxPriority(effect.priority), "below the programmer band")

        clearProgrammerCompletely(state)
        assertEquals(listOf(effect.id), state.show.fxEngine.getActiveFx().map { it.id }, "Clear leaves a pad's effect")

        client.press(pad)
        assertTrue(state.show.fxEngine.getActiveFx().isEmpty(), "letting the pad go stops it")
    }

    @Test
    fun `a reload takes the pad holds again, in press order among the cue pads`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val bright = client.look("Bright", dimmerRow("hex-1", "200"))
        val dim = client.look("Dim", dimmerRow("hex-1", "60"))
        val (brightPad, dimPad) = client.bank(solo = false, BuskLayoutPad(lookId = bright.id), BuskLayoutPad(lookId = dim.id))
        client.press(brightPad)
        client.press(dimPad)

        kotlinx.coroutines.runBlocking { state.projectManager.switchProject(projectId, reload = true) }

        assertEquals(listOf("Bright", "Dim"), state.show.padHolds.layers().map { it.source.name })
        assertEquals(60, channel(1), "Dim still on top")
    }

    @Test
    fun `widening a held pad takes the new heads over a cue pad pressed since`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val half = client.palette("Half", "dimmer", "pct:50")
        val cueId = client.post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = "Loose", attributeAssignments = listOf(CueAttributeAssignmentDto("fixture", "hex-2", "dimmer", "200"))))
        }.body<CueDetails>().id
        val (halfPad, cuePad) = client.bank(solo = false, BuskLayoutPad(paletteId = half.id), BuskLayoutPad(cueId = cueId))
        client.press(halfPad, "hex-1")
        client.press(cuePad)
        assertEquals(200, channel(13))

        assertEquals("applied", client.press(halfPad, "hex-1", "hex-2").action)
        assertEquals(128, channel(13), "the widening press is the later one")
        assertEquals(1, state.show.padHolds.layers().size, "widened, not a second layer")
    }

    @Test
    fun `a Look pad moves its Look's scenery, under Blind too, and letting it go brings it home`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val moon = client.post("$base/stage-elements") {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("name", "Moon"); put("kind", "OBJECT"); put("layer", "SET")
                    put("positionZ", 3.0); put("widthM", 1.0); put("depthM", 0.05); put("heightM", 1.0)
                    putJsonObject("params") {
                        put("shape", "DISC"); put("flies", true)
                        putJsonObject("states") { put("trimM", 7.0) }
                    }
                },
            )
        }.body<StageElementDto>().uuid
        val night = client.look("Night")
        val scenery = client.put("$base/looks/${night.id}/scenery") {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    putJsonArray("scenery") {
                        add(buildJsonObject { put("elementUuid", moon); putJsonObject("state") { put("trimM", 5.0) } })
                    }
                },
            )
        }
        assertEquals(HttpStatusCode.OK, scenery.status, scenery.bodyAsText())
        val (pad) = client.bank(solo = false, BuskLayoutPad(lookId = night.id))
        state.show.fxEngine.programmer.setBlind(true)
        state.sceneryService.onBlindChanged()

        client.press(pad)
        assertEquals(5.0, awaitMoon(moon) { it == 5.0 })
        client.press(pad)
        assertEquals(7.0, awaitMoon(moon) { it == 7.0 })
    }

    /** The moon's trim on the live frame once [predicate] holds; pad changes reach the service on a coroutine. */
    private fun awaitMoon(uuid: String, predicate: (Double?) -> Boolean): Double? = kotlinx.coroutines.runBlocking {
        repeat(150) {
            state.sceneryService.awaitIdle()
            val trim = state.sceneryService.frame.value.entries.singleOrNull { it.elementUuid.toString() == uuid }?.state?.trimM ?: 7.0
            if (predicate(trim)) return@runBlocking trim
            kotlinx.coroutines.delay(20)
        }
        error("the moon never matched: ${state.sceneryService.frame.value}")
    }

    @Test
    fun `a surface's pad press under Blind goes live and says so`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val warm = client.look("Warm", dimmerRow("hex-1", "200"))
        val (pad) = client.bank(solo = false, BuskLayoutPad(lookId = warm.id))
        state.show.fxEngine.programmer.setBlind(true)
        val uuid = transaction(state.database) { DaoBuskPad[pad].uuid }

        assertEquals(ActionOutcome.Done("applied"), DefaultSurfaceActions(state).pressPad(uuid))
        assertEquals(200, channel(1), "a pad hold is playback, which Blind does not hold back")
    }
}
