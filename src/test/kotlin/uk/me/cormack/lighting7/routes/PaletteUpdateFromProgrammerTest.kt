package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.ProgrammerValue
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.PaletteFxDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Record into an existing palette (`POST …/palettes/{id}/from-programmer`): the merge rule, a head
 * already on the palette, *Use it on these heads*, the republish, and the refusals.
 */
class PaletteUpdateFromProgrammerTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun seedRig(vararg keys: String = arrayOf("hex-1", "hex-2")) {
        keys.forEachIndexed { i, key -> LocateTestSupport.seedHex(state, projectId, key, startChannel = 1 + i * 16) }
        state.show.fixtures.patchListChanged()
    }

    private fun generic(attribute: String, value: String) = PaletteRowDto(DEFERRED_TARGET_TYPE, "", attribute, value)
    private fun bound(key: String, attribute: String, value: String) = PaletteRowDto(TargetRef.Fixture.TYPE, key, attribute, value)

    private suspend fun HttpClient.palette(name: String, vararg rows: PaletteRowDto): PaletteDto {
        val resp = post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = name, rows = rows.toList()))
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private suspend fun HttpClient.press(palette: PaletteDto, vararg keys: String) {
        val resp = post("$base/palettes/${palette.id}/toggle") {
            contentType(ContentType.Application.Json)
            setBody(TogglePaletteRequest(targets = keys.map { PaletteTargetDto("fixture", it) }))
        }
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
    }

    private suspend fun HttpClient.update(paletteId: Int, vararg keys: String, asReference: Boolean = false): HttpResponse =
        post("$base/palettes/$paletteId/from-programmer") {
            contentType(ContentType.Application.Json)
            setBody(PaletteUpdateFromProgrammerRequest(targets = keys.map { CueTargetDto("fixture", it) }, asReference = asReference))
        }

    private suspend fun HttpClient.updated(palette: PaletteDto, vararg keys: String, asReference: Boolean = false): PaletteUpdateFromProgrammerResponse {
        val resp = update(palette.id, *keys, asReference = asReference)
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private fun setDimmer(key: String, level: Int) = ProgrammerHandler.set(state, TargetRef.Fixture(key), "dimmer", "$level", 0)

    private fun dimmer(key: String) =
        (state.show.programmerStore.get(key, "dimmer")?.value?.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value?.toInt()

    private fun PaletteDto.words() = rows.map { "${it.targetKey.ifEmpty { "*" }}.${it.attribute}=${it.value}" }

    @Test
    fun `a generic palette stays generic when the heads agree, and every reference to it moves`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig("hex-1", "hex-2", "hex-3")
        val half = client.palette("Half", generic("dimmer", "pct:50"))
        client.press(half, "hex-3")
        setDimmer("hex-1", 204)
        setDimmer("hex-2", 204)

        val answer = client.updated(half, "hex-1", "hex-2")
        assertTrue(answer.changed)
        assertEquals(2, answer.heads)
        assertEquals(listOf("*.dimmer=pct:80"), answer.palette.words())
        assertEquals(204, dimmer("hex-3"), "hex-3's reference re-resolves to the new value")
    }

    @Test
    fun `a per-fixture palette takes the recorded head's row and keeps the rest`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val focus = client.palette("Focus", bound("hex-1", "dimmer", "pct:10"), bound("hex-2", "dimmer", "pct:20"))
        setDimmer("hex-1", 255)

        val answer = client.updated(focus, "hex-1")
        assertEquals(listOf("hex-1.dimmer=pct:100", "hex-2.dimmer=pct:20"), answer.palette.words())
    }

    @Test
    fun `heads that disagree on a generic palette get rows of their own, and a head already on it writes none`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val half = client.palette("Half", generic("dimmer", "pct:50"))
        client.press(half, "hex-1", "hex-2")
        setDimmer("hex-1", 255)

        val answer = client.updated(half, "hex-1", "hex-2")
        assertEquals(listOf("*.dimmer=pct:50", "hex-1.dimmer=pct:100"), answer.palette.words())
    }

    @Test
    fun `heads that only reference the palette leave it as it was`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val half = client.palette("Half", generic("dimmer", "pct:50"))
        client.press(half, "hex-1", "hex-2")

        val answer = client.updated(half, "hex-1", "hex-2")
        assertFalse(answer.changed, "a read-back of pct:50 is not a new value: ${answer.palette.words()}")
        assertEquals(0, answer.heads)
        assertEquals(listOf("*.dimmer=pct:50"), answer.palette.words())
    }

    @Test
    fun `a UV nudged on a head whose colour references the palette is recorded`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val violet = client.palette("Violet", generic("rgbColour", "#8000FF;policy=rgbonly"), generic("uv", "dmx:0"))
        client.press(violet, "hex-1")
        ProgrammerHandler.set(state, TargetRef.Fixture("hex-1"), "uv", "200", 0)

        val answer = client.updated(violet, "hex-1")
        assertTrue("*.uv=dmx:200" in answer.palette.words(), answer.palette.words().toString())
    }

    @Test
    fun `heads outside the selection are not reported as skipped`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val half = client.palette("Half", generic("dimmer", "pct:50"))
        setDimmer("hex-1", 255)
        setDimmer("hex-2", 255)

        val answer = client.updated(half, "hex-1")
        assertEquals(emptyList(), answer.skipped)
    }

    @Test
    fun `a colour palette an FX takes as one colour refuses heads that differ`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val amber = client.palette("Amber", generic("rgbColour", "#FF9D4A;policy=rgbonly"))
        val wave = client.post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(
                PaletteInput(
                    name = "Wave",
                    fx = PaletteFxDto(
                        fxType = "ColourWave", family = "colour", attribute = "rgbColour", cycle = 0.5,
                        blendMode = "OVERRIDE", order = "UNIFIED", parameters = mapOf("colourA" to "pal:${amber.uuid}"),
                    ),
                ),
            )
        }
        assertEquals(HttpStatusCode.Created, wave.status, wave.bodyAsText())
        ProgrammerHandler.set(state, TargetRef.Fixture("hex-1"), "rgbColour", "#ff0000", 0)
        ProgrammerHandler.set(state, TargetRef.Fixture("hex-2"), "rgbColour", "#0000ff", 0)

        val refused = client.update(amber.id, "hex-1", "hex-2")
        assertEquals(HttpStatusCode.BadRequest, refused.status, refused.bodyAsText())
        assertTrue("1 FX parameter" in refused.bodyAsText(), refused.bodyAsText())
        assertEquals(HttpStatusCode.OK, client.update(amber.id, "hex-1").status, "one head keeps it one colour")
    }

    @Test
    fun `use it on these heads makes the recorded values references, and nothing moves`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val half = client.palette("Half", generic("dimmer", "pct:50"))
        setDimmer("hex-1", 204)
        setDimmer("hex-2", 204)

        val answer = client.updated(half, "hex-1", "hex-2", asReference = true)
        assertEquals(2, answer.referenced)
        for (key in listOf("hex-1", "hex-2")) {
            val value = state.show.programmerStore.get(key, "dimmer")!!.value
            assertTrue(value is ProgrammerValue.Reference && value.paletteUuid.toString() == half.uuid, "$key: $value")
            assertEquals(204, dimmer(key))
        }
    }

    @Test
    fun `a palette that already holds the selection's values is not written`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val full = client.palette("Full", generic("dimmer", "pct:100"))
        setDimmer("hex-1", 255)

        val answer = client.updated(full, "hex-1")
        assertFalse(answer.changed)
        assertEquals(listOf("*.dimmer=pct:100"), answer.palette.words())
    }

    @Test
    fun `an FX palette, a palette of another family, an empty selection and an unknown palette are refused`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        setDimmer("hex-1", 255)
        val wave = client.post("$base/palettes") {
            contentType(ContentType.Application.Json)
            setBody(
                PaletteInput(
                    name = "Wave",
                    fx = PaletteFxDto(
                        fxType = "ColourWave", family = "colour", attribute = "rgbColour", cycle = 0.5,
                        blendMode = "OVERRIDE", order = "UNIFIED",
                    ),
                ),
            )
        }.body<PaletteDto>()
        val amber = client.palette("Amber", generic("rgbColour", "#FF9D4A;policy=extract"))

        val fx = client.update(wave.id, "hex-1")
        assertEquals(HttpStatusCode.BadRequest, fx.status)
        assertTrue("FX editor" in fx.bodyAsText(), fx.bodyAsText())
        val family = client.update(amber.id, "hex-1")
        assertEquals(HttpStatusCode.BadRequest, family.status)
        assertTrue("colour values" in family.bodyAsText(), family.bodyAsText())
        assertEquals(HttpStatusCode.BadRequest, client.update(amber.id).status)
        assertEquals(HttpStatusCode.NotFound, client.update(9999, "hex-1").status)
    }

    @Test
    fun `a property the palette lacks is added per head to a per-fixture palette`() {
        val merged = mergeIntoPaletteRows(
            existing = listOf(bound("hex-1", "rgbColour", "#FF0000;policy=rgbonly")),
            byAttribute = mapOf(
                "uv" to mapOf("hex-1" to uk.me.cormack.lighting7.fx.PaletteIntent.Level(80)),
            ),
        )
        assertEquals(
            listOf("hex-1.rgbColour", "hex-1.uv"),
            merged.map { "${it.targetKey}.${it.attribute}" },
            "a generic uv row would turn UV on for heads the palette never named",
        )
        assertEquals(listOf(0, 1), merged.map { it.sortOrder })
    }

    @Test
    fun `a head recorded at the generic value is not pinned`() {
        val merged = mergeIntoPaletteRows(
            existing = listOf(generic("dimmer", "pct:50"), bound("hex-2", "dimmer", "pct:20")),
            byAttribute = mapOf(
                "dimmer" to mapOf(
                    "hex-1" to uk.me.cormack.lighting7.fx.PaletteIntent.Percent(50.0),
                    "hex-3" to uk.me.cormack.lighting7.fx.PaletteIntent.Percent(70.0),
                ),
            ),
        )
        assertEquals(
            listOf("*.dimmer=pct:50", "hex-2.dimmer=pct:20", "hex-3.dimmer=pct:70"),
            merged.map { "${it.targetKey.ifEmpty { "*" }}.${it.attribute}=${it.value}" },
        )
    }
}
