package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.Binding
import uk.me.cormack.lighting7.midi.BindingJson
import uk.me.cormack.lighting7.midi.Does
import uk.me.cormack.lighting7.midi.RecordKind
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.midi.SurfaceLabels
import uk.me.cormack.lighting7.midi.SurfaceNames
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.midi.SurfaceIncludeArm
import uk.me.cormack.lighting7.models.AssignmentHealth
import uk.me.cormack.lighting7.models.BuskPadKind
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.state.HandState
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.TestJson
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The arm pad (pyro plan D9, D10): a desk-function busk pad placed, read back and re-sent like any
 * other, whose press toggles the desk's arm through `EffectsService` and touches nothing else — no
 * solo sibling, no hold, no hand. Its remote and venue-hold refusals are in `RemoteSessionsTest` and
 * `VenueHoldTest`, beside the arm route's.
 */
class BuskArmPadTest : RouteIntegrationTest() {

    private fun pages() = "/api/rest/projects/$projectId/busk/pages"

    private val arm = BuskLayoutPad(deskFunction = "EFFECTS_ARM")

    private var pageCount = 0

    private fun armed(): Boolean = state.effectsService.armed.value.armed

    private suspend fun HttpClient.createPalette(name: String): Int {
        val resp = post("/api/rest/projects/$projectId/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = name, rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "rgbColour", "#ff8800"))))
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body<PaletteDto>().id
    }

    private suspend fun HttpClient.layout(pageId: Int, solo: Boolean, pads: List<BuskLayoutPad>, bankId: Int? = null, columnId: Int? = null): HttpResponse =
        put("${pages()}/$pageId/layout") {
            contentType(ContentType.Application.Json)
            val bank = BuskLayoutBank(bankId = bankId, name = "keys", solo = solo, pads = pads)
            setBody(BuskLayoutRequest(listOf(BuskLayoutRow(listOf(BuskLayoutColumn(columnId = columnId, width = 12, banks = listOf(bank)))))))
        }

    /** One page, one column, one bank holding [pads]; returns the page as written. */
    private suspend fun HttpClient.bank(solo: Boolean, vararg pads: BuskLayoutPad): BuskPageDto {
        val created = post(pages()) {
            contentType(ContentType.Application.Json)
            setBody(CreateBuskPageRequest("busk ${pageCount++}"))
        }
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val page = created.body<BuskPageDto>()
        val resp = layout(page.id, solo, pads.toList())
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private fun BuskPageDto.pads() = rows.single().columns.single().banks.single().pads

    private suspend fun HttpClient.press(padId: Int, include: Boolean = false, vararg keys: String): HttpResponse =
        post("/api/rest/projects/$projectId/busk/pads/$padId/press") {
            contentType(ContentType.Application.Json)
            setBody(BuskPressRequest(targets = keys.map { CueTargetDto("fixture", it) }, include = include))
        }

    private suspend fun HttpClient.pressed(padId: Int, vararg keys: String): BuskPressResponse {
        val resp = press(padId, false, *keys)
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private suspend fun code(resp: HttpResponse): String? =
        TestJson.parseToJsonElement(resp.bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content

    @Test
    fun `the arm pad is placed, read back by its function, and kept by a re-sent layout`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val page = client.bank(solo = false, arm)
        val pad = page.pads().single()
        assertEquals(BuskPadKind.DESK_FUNCTION.name, pad.kind)
        assertEquals("EFFECTS_ARM", pad.deskFunction)
        assertNull(pad.palette ?: pad.look ?: pad.cue ?: pad.cueStack)

        val column = page.rows.single().columns.single()
        val again = client.layout(page.id, solo = false, listOf(BuskLayoutPad(padId = pad.id, deskFunction = pad.deskFunction)), column.banks.single().id, column.id)
        assertEquals(HttpStatusCode.OK, again.status, again.bodyAsText())
        assertEquals(pad, again.body<BuskPageDto>().pads().single())

        val bankId = column.banks.single().id
        val appended = client.post("/api/rest/projects/$projectId/busk/banks/$bankId/pads") {
            contentType(ContentType.Application.Json)
            setBody(AddBuskPadRequest(deskFunction = "EFFECTS_ARM"))
        }
        assertEquals(HttpStatusCode.Created, appended.status, appended.bodyAsText())
        assertEquals(listOf("EFFECTS_ARM", "EFFECTS_ARM"), appended.body<BuskPageDto>().pads().map { it.deskFunction })
    }

    @Test
    fun `a desk function the desk does not know, or one beside a record, is refused`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val page = client.bank(solo = false)
        val unknown = client.layout(page.id, solo = false, listOf(BuskLayoutPad(deskFunction = "BLACKOUT")))
        assertEquals(HttpStatusCode.BadRequest, unknown.status, unknown.bodyAsText())
        assertEquals(CODE_BUSK_LAYOUT_INVALID, code(unknown))
        assertTrue("BLACKOUT" in unknown.bodyAsText(), unknown.bodyAsText())

        val amber = client.createPalette("amber")
        val two = client.layout(page.id, solo = false, listOf(BuskLayoutPad(paletteId = amber, deskFunction = "EFFECTS_ARM")))
        assertEquals(HttpStatusCode.BadRequest, two.status, two.bodyAsText())

        val bankId = client.bank(solo = false, arm).rows.single().columns.single().banks.single().id
        val append = client.post("/api/rest/projects/$projectId/busk/banks/$bankId/pads") {
            contentType(ContentType.Application.Json)
            setBody(AddBuskPadRequest(deskFunction = "BLACKOUT"))
        }
        assertEquals(HttpStatusCode.BadRequest, append.status, append.bodyAsText())
    }

    @Test
    fun `a press arms the desk and the next disarms it, firing nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val pad = client.bank(solo = false, arm).pads().single()
        assertFalse(armed())

        val on = client.pressed(pad.id)
        assertEquals(BuskPressResponse(BuskPadKind.DESK_FUNCTION.name, "armed", 0), on)
        assertTrue(armed())
        val until = state.effectsService.armed.value.armedUntilMs

        val off = client.pressed(pad.id)
        assertEquals("disarmed", off.action)
        assertFalse(armed())
        assertTrue(until != null, "the press armed for the desk's own length")
    }

    @Test
    fun `the arm pad takes no part in its bank's solo`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val amber = client.createPalette("amber")
        val (amberPad, armPad) = client.bank(solo = true, BuskLayoutPad(paletteId = amber), arm).pads().map { it.id }

        client.pressed(amberPad, "hex-1")
        val on = client.pressed(armPad)
        assertEquals(0, on.released, "the arm pad released no sibling")
        assertTrue(state.show.padHolds.layers().any { it.source.name == "amber" }, "amber is still held")
        assertTrue(armed())

        val off = client.pressed(amberPad, "hex-1")
        assertEquals("removed", off.action)
        assertTrue(armed(), "a sibling's press leaves the arm alone")
    }

    @Test
    fun `an Include press on the arm pad is refused and arms nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val pad = client.bank(solo = false, arm).pads().single()
        val resp = client.press(pad.id, include = true)
        assertEquals(HttpStatusCode.BadRequest, resp.status, resp.bodyAsText())
        assertEquals(CODE_INCLUDE_NEEDS_CUE, code(resp))
        assertFalse(armed())
    }

    @Test
    fun `a surface press toggles the arm through the same press`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val pad = client.bank(solo = false, arm).pads().single()
        val actions = DefaultSurfaceActions(state)

        actions.pressPad(UUID.fromString(pad.uuid))
        assertTrue(armed())
        actions.pressPad(UUID.fromString(pad.uuid))
        assertFalse(armed())
    }

    @Test
    fun `a surface press with Include latched toggles the arm and leaves the latch`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val pad = UUID.fromString(client.bank(solo = false, arm).pads().single().uuid)
        val actions = DefaultSurfaceActions(state)
        actions.armInclude("x-touch")
        actions.armInclude("x-touch")
        assertEquals(SurfaceIncludeArm.Mode.LATCHED, state.surfaceIncludeArm.mode("x-touch"))

        assertEquals(ActionOutcome.Done("armed"), actions.pressPad(pad, "x-touch"))
        assertTrue(armed())
        assertEquals(ActionOutcome.Done("disarmed"), actions.pressPad(pad, "x-touch"))
        assertFalse(armed())
        assertEquals(SurfaceIncludeArm.Mode.LATCHED, state.surfaceIncludeArm.mode("x-touch"))
    }

    @Test
    fun `a surface binding on the arm pad is healthy and named Arm pyro`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val pad = UUID.fromString(client.bank(solo = false, arm).pads().single().uuid)
        val onArm = Binding(Does.Pad, Subject.Record(RecordKind.PAD, pad))
        val onMissing = Binding(Does.Pad, Subject.Record(RecordKind.PAD, UUID.randomUUID()))
        for ((control, binding) in listOf("btn-1" to onArm, "btn-2" to onMissing)) {
            val resp = client.put("/api/rest/projects/$projectId/surface-bindings/slot") {
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("deviceTypeKey", JsonPrimitive("x-touch-compact-standard"))
                    put("controlId", JsonPrimitive(control))
                    put("part", JsonPrimitive("MAIN"))
                    put("binding", BindingJson.encodeToJsonElement(Binding.serializer(), binding))
                })
            }
            assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        }

        state.controlSurfaceBindingService.invalidateHealth(projectId)
        val health = state.controlSurfaceBindingService.list(projectId).associate { it.controlId to it.health }
        assertEquals(AssignmentHealth.Ok, health["btn-1"])
        assertIs<AssignmentHealth.MissingPad>(health["btn-2"], "a pad that is not there is not healthy")

        val names = transaction(state.database) { SurfaceNames.read(projectId) }
        assertEquals("Pad · Arm pyro", SurfaceLabels.label(onArm, names))
        assertEquals("Lit while the pyro is armed.", SurfaceLabels.shows(onArm, null, names))
    }

    @Test
    fun `the hand never carries the arm pad`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val pad = client.bank(solo = false, arm).pads().single()

        assertNull(HandService.resolveByPadUuid(state, projectId, UUID.fromString(pad.uuid), pickedUpOn = null))
        assertNull(HandService.resolve(state, projectId, BuskPadKind.DESK_FUNCTION, pad.id, pickedUpOn = null))
        assertFailsWith<IllegalArgumentException> { HandState.Held(BuskPadKind.DESK_FUNCTION, pad.id, pad.uuid) }
        assertEquals(listOf("EFFECTS_ARM"), client.get(pages()).body<List<BuskPageDto>>().single().pads().map { it.deskFunction })
    }
}
