package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.ProgrammerWriter
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.ProgrammerEntryDto
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An own value over a Look says which layer's value it covers and what that value is: the
 * programmer's entries (`programmer.state`) and a cue's `GET …/cooked`, the same either side of
 * Record.
 */
class OwnValueOverLayerTest : RouteIntegrationTest() {

    /** What a cell draws: the value, the layer that set it where one did, and what an own one covers. */
    private data class Drawn(val value: String, val layer: String?, val covers: String?)

    private val cell = "bar-1.pixel-2"

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 21)
        LocateTestSupport.seedFixture(state, projectId, "led-lightbar-12-pixel-48ch", "bar-1", 101)
        LocateTestSupport.seedGroup(state, projectId, "Front", "hex-1", "hex-2")
    }

    private fun level(channel: Int) =
        (state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController).getEffectiveValue(channel).toInt()

    private suspend fun HttpClient.look(name: String, vararg rows: LookRowDto): LookDetails =
        post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = name, rows = rows.toList()))
        }.body()

    private suspend fun HttpClient.palette(name: String, attribute: String, value: String): PaletteDto =
        post("/api/rest/projects/$projectId/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = name, rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", attribute, value))))
        }.body()

    private fun LookDetails.source() = LayerSource.look(id, UUID.fromString(uuid), name)

    private fun setOwn(target: TargetRef, attribute: String, value: String) {
        ProgrammerHandler.set(state, target, attribute, value, 0)
    }

    private fun entries(): List<ProgrammerEntryDto> = ProgrammerHandler.stateSnapshot(state).entries

    private fun entry(key: String, attribute: String) = entries().single { it.targetKey == key && it.attribute == attribute }

    private fun drawnInProgrammer(): Map<Pair<String, String>, Drawn> = entries().associate { entry ->
        val fromLayer = entry.owner == "layers"
        val layer = entry.layer
        (entry.targetKey to entry.attribute) to Drawn(
            value = entry.value,
            layer = layer?.layerSource?.name?.takeIf { fromLayer },
            covers = layer?.takeIf { !fromLayer }?.let { "${it.layerSource.name} ${it.value}" },
        )
    }

    private suspend fun HttpClient.cooked(cueId: Int): List<CookedRowDto> {
        val response = get("/api/rest/projects/$projectId/cues/$cueId/cooked")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return response.body<CueCookedResponse>().rows
    }

    private suspend fun HttpClient.drawnInCue(cueId: Int): Map<Pair<String, String>, Drawn> = cooked(cueId).associate { row ->
        (row.targetKey to row.attribute) to Drawn(
            value = row.value,
            layer = row.layerSource?.name,
            covers = row.covers?.let { "${it.layerSource.name} ${it.value}" },
        )
    }

    @Test
    fun `the programmer's entries draw what Record writes, for two Looks, a palette and own values`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val stage = client.look(
            "Whole Stage",
            LookRowDto("group", "Front", "dimmer", "191", sortOrder = 0),
            LookRowDto("fixture", "bar-1", "rgbColour", "#0000ff", elementKey = cell, sortOrder = 1),
            LookRowDto("group", "Front", "rgbColour", "#ff0000", sortOrder = 2),
        )
        val special = client.look("Special", LookRowDto("fixture", "hex-1", "dimmer", "230"))
        val uv = client.palette("Glow", "uv", "dmx:90")
        val stack = state.show.programmerLayerStack
        stack.add(source = stage.source(), targets = emptyList())
        stack.add(source = special.source(), targets = emptyList())
        stack.add(source = LayerSource.palette(uv.id, UUID.fromString(uv.uuid), uv.name), targets = listOf(CueTargetDto("group", "Front")))
        setOwn(TargetRef.Fixture("hex-1"), "dimmer", "140")
        setOwn(TargetRef.Group("Front"), "uv", "20")
        setOwn(TargetRef.Fixture(cell), "rgbColour", "#00ff00")
        setOwn(TargetRef.Fixture("hex-2"), "strobe", "10")

        val drawn = drawnInProgrammer()
        assertEquals(Drawn("140", layer = null, covers = "Special 230"), drawn["hex-1" to "dimmer"], "the top Look is named")
        assertEquals(Drawn("191", layer = "Whole Stage", covers = null), drawn["hex-2" to "dimmer"])
        assertEquals(Drawn("20", layer = null, covers = "Glow 90"), drawn["hex-1" to "uv"], "a palette layer is named as a Look is")
        assertEquals(Drawn("20", layer = null, covers = "Glow 90"), drawn["hex-2" to "uv"], "an own value on a group, on each head")
        assertEquals("Whole Stage", drawn["hex-1" to "rgbColour"]?.layer)
        assertTrue(drawn[cell to "rgbColour"]?.covers.orEmpty().startsWith("Whole Stage #0000ff"), "${drawn[cell to "rgbColour"]}")
        assertEquals(Drawn("10", layer = null, covers = null), drawn["hex-2" to "strobe"], "nothing beneath, nothing said")

        val cueStackId = ProgrammerRouteTestSupport.createStack(client, projectId, "Act 1")
        val recorded: ProgrammerRecordResponse = client.post("/api/rest/programmer/record") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerRecordRequest(projectId = projectId.toString(), mode = "CREATE", cueStackId = cueStackId, name = "Q1"))
        }.body()
        assertEquals(drawn, client.drawnInCue(recorded.cue.id))
    }

    @Test
    fun `an own value taken off gives the Look's back, on stage and in the entries`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val stage = client.look("Whole Stage", LookRowDto("group", "Front", "dimmer", "191"))
        state.show.programmerLayerStack.add(source = stage.source(), targets = emptyList())
        setOwn(TargetRef.Fixture("hex-1"), "dimmer", "140")
        assertEquals(140, level(1))

        ProgrammerHandler.clearEntry(state, TargetRef.Fixture("hex-1"), "dimmer", 0)

        assertEquals(191, level(1))
        assertEquals(Drawn("191", layer = "Whole Stage", covers = null), drawnInProgrammer()["hex-1" to "dimmer"])
        ProgrammerHandler.clearEntry(state, TargetRef.Fixture("hex-1"), "dimmer", 0)
        assertEquals(191, level(1), "there is nothing of the operator's left to take off")
    }

    @Test
    fun `a Look edited elsewhere changes the value under an own one, and the clients are told`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val stage = client.look("Whole Stage", LookRowDto("fixture", "hex-1", "dimmer", "191"))
        state.show.programmerLayerStack.add(source = stage.source(), targets = emptyList())
        setOwn(TargetRef.Fixture("hex-1"), "dimmer", "140")
        val before = state.show.fxEngine.provenance.currentProgrammerRevision

        val edited = client.put("/api/rest/projects/$projectId/looks/${stage.id}") {
            contentType(ContentType.Application.Json)
            setBody("""{"rows":[{"targetType":"fixture","targetKey":"hex-1","attribute":"dimmer","value":"64"}]}""")
        }
        assertEquals(HttpStatusCode.OK, edited.status, edited.bodyAsText())

        assertEquals("64", entry("hex-1", "dimmer").layer?.value)
        assertEquals(140, level(1), "the own value still wins the stage")
        assertTrue(state.show.fxEngine.provenance.currentProgrammerRevision > before)
    }

    @Test
    fun `a layer change with nothing to publish still tells the clients what lies beneath`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val stage = client.look("Whole Stage", LookRowDto("fixture", "hex-1", "dimmer", "191"))
        val special = client.look("Special", LookRowDto("fixture", "hex-1", "dimmer", "230"))
        setOwn(TargetRef.Fixture("hex-1"), "dimmer", "140")
        state.show.programmerLayerStack.add(source = stage.source(), targets = emptyList())
        state.show.programmerLayerStack.add(source = special.source(), targets = emptyList())
        assertEquals("Special", entry("hex-1", "dimmer").layer?.layerSource?.name)
        val top = state.show.programmerStore.layers.last()
        val before = state.show.fxEngine.provenance.currentProgrammerRevision

        state.show.programmerLayerStack.patch(top.layerId, enabled = false)

        assertEquals("Whole Stage", entry("hex-1", "dimmer").layer?.layerSource?.name)
        assertEquals("191", entry("hex-1", "dimmer").layer?.value)
        assertTrue(state.show.fxEngine.provenance.currentProgrammerRevision > before)
    }

    @Test
    fun `blind, the entries still say what an own value covers`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val stage = client.look("Whole Stage", LookRowDto("fixture", "hex-1", "dimmer", "191"))
        state.show.fxEngine.programmer.setBlind(true)
        state.show.programmerLayerStack.add(source = stage.source(), targets = emptyList())
        setOwn(TargetRef.Fixture("hex-1"), "dimmer", "140")

        assertEquals(0, level(1))
        assertEquals(Drawn("140", layer = null, covers = "Whole Stage 191"), drawnInProgrammer()["hex-1" to "dimmer"])
    }

    @Test
    fun `a check over an own value still sends the own value, which Record takes`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val stage = client.look("Whole Stage", LookRowDto("group", "Front", "dimmer", "191"))
        state.show.programmerLayerStack.add(source = stage.source(), targets = emptyList())
        setOwn(TargetRef.Fixture("hex-1"), "dimmer", "140")
        val writes = listOf("hex-1", "hex-2").map {
            ProgrammerWriter.AttributeWrite(
                state.show.fixtures.untypedGroupableFixture(it), "dimmer", CueAssignmentResolver.AttributeValue.Slider(255u),
            )
        }
        state.show.fxEngine.programmer.assertOwner(ProgrammerOwner.CHECK, writes, touched = false)

        val over = entry("hex-1", "dimmer")
        assertEquals("check" to "255", over.owner to over.value)
        assertEquals("web" to "140", over.underCheck?.let { it.owner to it.value })
        assertEquals("191", over.layer?.value)
        assertNull(entry("hex-2", "dimmer").underCheck, "a layer's value alone is `layer`'s to say")

        val cueStackId = ProgrammerRouteTestSupport.createStack(client, projectId, "Act 1")
        val recorded: ProgrammerRecordResponse = client.post("/api/rest/programmer/record") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerRecordRequest(projectId = projectId.toString(), mode = "CREATE", cueStackId = cueStackId, name = "Q1"))
        }.body()
        val drawn = client.drawnInCue(recorded.cue.id)
        assertEquals(Drawn("140", layer = null, covers = "Whole Stage 191"), drawn["hex-1" to "dimmer"])
        assertEquals(Drawn("191", layer = "Whole Stage", covers = null), drawn["hex-2" to "dimmer"])
    }

    @Test
    fun `a cue's own row says the layer it covers, and the group's own row it goes back to first`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val stage = client.look("Whole Stage", LookRowDto("group", "Front", "dimmer", "191"))
        val special = client.look("Special", LookRowDto("fixture", "hex-1", "dimmer", "230"))
        val cueId = ProgrammerRouteTestSupport.createCue(
            client, projectId, "Q1",
            rows = listOf(
                CueAttributeAssignmentDto(targetType = "group", targetKey = "Front", attribute = "dimmer", value = "120", sortOrder = 0),
                CueAttributeAssignmentDto(targetType = "fixture", targetKey = "hex-1", attribute = "dimmer", value = "200", sortOrder = 1),
                CueAttributeAssignmentDto(targetType = "fixture", targetKey = "hex-2", attribute = "strobe", value = "9", sortOrder = 2),
            ),
            layers = listOf(CueLayerDto(lookId = stage.id, sortOrder = 0), CueLayerDto(lookId = special.id, sortOrder = 1)),
        )

        val drawn = client.drawnInCue(cueId)
        assertEquals(Drawn("200", layer = null, covers = "Special 230"), drawn["hex-1" to "dimmer"])
        assertEquals(Drawn("120", layer = null, covers = "Whole Stage 191"), drawn["hex-2" to "dimmer"])
        val rows = client.cooked(cueId)
        assertNull(rows.single { it.attribute == "strobe" }.covers)
        val dimmers = rows.filter { it.attribute == "dimmer" }.associateBy { it.targetKey }
        assertEquals(CoveredRowDto("group", "Front", "120"), dimmers.getValue("hex-1").coversRow)
        assertNull(dimmers.getValue("hex-2").coversRow, "the group's row sits straight over the layer")
    }
}
