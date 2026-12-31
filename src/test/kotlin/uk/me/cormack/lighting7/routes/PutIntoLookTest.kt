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
import uk.me.cormack.lighting7.fx.takeLooseCue
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LookFxDto
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * *Put into the Look*: an own value goes into the Look under it, nothing moves where it was, every
 * other cue is counted as it will be, and whatever would move something is refused with its reason.
 */
class PutIntoLookTest : RouteIntegrationTest() {

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 21)
        LocateTestSupport.seedGroup(state, projectId, "Front", "hex-1", "hex-2")
    }

    private fun rig(block: suspend (HttpClient) -> Unit) = testApplication {
        mountTestApp(state)
        seedRig()
        block(jsonClient())
    }

    private fun level(channel: Int) =
        (state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController).getEffectiveValue(channel).toInt()

    private fun dimmer(key: String, value: String, type: String = "fixture") = LookRowDto(type, key, "dimmer", value)

    private suspend inline fun <reified T> HttpClient.send(path: String, body: T) = post("/api/rest$path") {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun HttpClient.look(name: String, vararg rows: LookRowDto, fx: List<LookFxDto> = emptyList()): LookDetails =
        send("/projects/$projectId/looks", CreateLookRequest(name = name, rows = rows.toList(), fx = fx)).body()

    private suspend fun HttpClient.rows(look: LookDetails): List<Triple<String, String, String>> =
        get("/api/rest/projects/$projectId/looks/${look.id}").body<LookDetails>().rows.map { Triple(it.targetKey, it.attribute, it.value) }

    private suspend fun HttpClient.cue(name: String, vararg layers: CueLayerDto, own: List<CueAttributeAssignmentDto> = emptyList()): Int =
        ProgrammerRouteTestSupport.createCue(this, projectId, name, rows = own, layers = layers.toList())

    private fun own(key: String, value: String, type: String = "fixture", attribute: String = "dimmer") =
        CueAttributeAssignmentDto(targetType = type, targetKey = key, attribute = attribute, value = value)

    private fun LookDetails.source() = LayerSource.look(id, UUID.fromString(uuid), name)
    private fun LookDetails.layer(order: Int = 0) = CueLayerDto(lookId = id, sortOrder = order)

    private fun layer(look: LookDetails) = state.show.programmerLayerStack.add(source = look.source(), targets = emptyList())

    private fun hold(key: String, value: String, attribute: String = "dimmer") {
        ProgrammerHandler.set(state, TargetRef.Fixture(key), attribute, value, 0)
    }

    private suspend fun HttpClient.put(vararg keys: String, addTo: Int? = null, token: String? = null, attribute: String = "dimmer"): PutIntoLookResponse {
        val response = send(
            "/programmer/put-into-look",
            ProgrammerPutIntoLookRequest(projectId.toString(), keys.map { PutValueDto(targetKey = it, attribute = attribute) }, addTo, token),
        )
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return response.body()
    }

    private suspend fun HttpClient.putCue(cueId: Int, vararg values: PutValueDto, addTo: Int? = null, token: String? = null): PutIntoLookResponse {
        val response = send("/projects/$projectId/cues/$cueId/put-into-look", PutIntoLookRequest(values.toList(), addTo, token))
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return response.body()
    }

    private suspend fun HttpClient.include(cueId: Int) {
        val response = send("/programmer/include", ProgrammerIncludeRequest(projectId = projectId.toString(), cueId = cueId))
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    private suspend fun HttpClient.undo() {
        val response = send("/projects/$projectId/history/undo", kotlinx.serialization.json.JsonObject(emptyMap()))
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    private fun ownKeys() = ProgrammerHandler.stateSnapshot(state).entries.filter { it.owner != "layers" }.map { it.targetKey to it.attribute }

    private fun PutIntoLookResponse.code() = refusals.single().code

    // ─── The programmer ─────────────────────────────────────────────────

    @Test
    fun `a value goes into the Look, other cues are counted, and nothing moves here`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"), dimmer("hex-2", "100"))
        val special = client.look("Special", dimmer("hex-1", "250"))
        val here = client.cue("Here", wash.layer())
        val follows = client.cue("Follows", wash.layer())
        client.cue("Own", wash.layer(), own = listOf(own("hex-1", "30")))
        client.cue("Higher", wash.layer(), special.layer(1))
        client.cue("Elsewhere", special.layer())
        client.include(here)
        hold("hex-1", "180")

        val plan = client.put("hex-1")
        assertFalse(plan.applied)
        val into = plan.looks.single()
        assertEquals("Wash" to 1, into.lookName to into.values)
        assertEquals(listOf("Follows"), into.changed.map { it.cueName }, "the included cue is not one of the others")
        assertEquals(listOf("Own", "Higher"), into.kept.map { it.cueName })
        assertTrue(into.kept[0].keptByOwn)
        assertEquals(listOf("Special"), into.kept[1].keptByLayers)
        assertEquals(listOf(100, 100), client.rows(wash).map { it.third.toInt() }, "a plan writes nothing")
        assertEquals(180, level(1))

        val done = client.put("hex-1", token = plan.token)
        assertTrue(done.applied)
        assertEquals("180", client.rows(wash).single { it.first == "hex-1" }.third)
        assertEquals(180, level(1))
        assertEquals(emptyList(), ownKeys(), "the own value left the programmer")
        val cooked: CueCookedResponse = client.get("/api/rest/projects/$projectId/cues/$follows/cooked").body()
        assertEquals("180", cooked.rows.single { it.targetKey == "hex-1" }.value)
    }

    @Test
    fun `a running cue is counted and moves at once`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"), dimmer("hex-2", "100"))
        val running = client.cue("Running", wash.layer())
        state.show.cueStackManager.holds.takeLooseCue(state, running)
        val here = client.cue("Here", wash.layer(), own = listOf(own("hex-2", "10")))
        client.include(here)
        hold("hex-2", "77")
        val plan = client.put("hex-2")
        assertTrue(plan.looks.single().changed.single().running)
        assertTrue(client.put("hex-2", token = plan.token).applied)
        state.show.fxEngine.programmer.clearAll()
        assertEquals(100, level(1))
        assertEquals(77, level(21))
    }

    @Test
    fun `an included cue's own row goes when Update writes the cue`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        val here = client.cue("Here", wash.layer(), own = listOf(own("hex-1", "180")))
        client.include(here)
        val plan = client.put("hex-1")
        assertTrue(client.put("hex-1", token = plan.token).applied)
        assertEquals(180, level(1))
        client.send("/programmer/update", ProgrammerUpdateRequest(projectId = projectId.toString()))
        val cue: CueDetails = client.get("/api/rest/projects/$projectId/cues/$here").body()
        assertEquals(emptyList(), cue.attributeAssignments)
        assertEquals("180", client.rows(wash).single().third)
    }

    @Test
    fun `the top Look setting a value takes it, and each Look has its own count`() = rig { client ->
        val wash = client.look("Wash", dimmer("Front", "100", "group"))
        val special = client.look("Special", dimmer("hex-1", "250"))
        layer(wash); layer(special)
        hold("hex-1", "60"); hold("hex-2", "61")
        val plan = client.put("hex-1", "hex-2")
        assertEquals(listOf("Special" to 1, "Wash" to 1), plan.looks.map { it.lookName to it.values })
        assertTrue(client.put("hex-1", "hex-2", token = plan.token).applied)
        assertEquals("60", client.rows(special).single().third)
        assertEquals(setOf("Front" to "100", "hex-2" to "61"), client.rows(wash).map { it.first to it.third }.toSet())
        assertEquals(60 to 61, level(1) to level(21))
    }

    @Test
    fun `a group row every member agrees on keeps its shape`() = rig { client ->
        val wash = client.look("Wash", dimmer("Front", "100", "group"))
        layer(wash)
        hold("hex-1", "60"); hold("hex-2", "60")
        val plan = client.put("hex-1", "hex-2")
        assertTrue(client.put("hex-1", "hex-2", token = plan.token).applied)
        assertEquals(listOf(Triple("Front", "dimmer", "60")), client.rows(wash))
    }

    @Test
    fun `a value no Look sets asks which Look takes it`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        layer(wash)
        hold("hex-2", "61")
        val plan = client.put("hex-2")
        assertNull(plan.token)
        assertEquals(listOf(wash.id), assertNotNull(plan.unset).candidates.map { it.lookId })
        val chosen = client.put("hex-2", addTo = wash.id)
        assertTrue(client.put("hex-2", addTo = wash.id, token = chosen.token).applied)
        assertEquals("61", client.rows(wash).single { it.first == "hex-2" }.third)
        val other = client.look("Other")
        hold("hex-2", "9", "strobe")
        assertEquals(PUT_LOOK_NOT_HERE, client.put("hex-2", addTo = other.id, attribute = "strobe").code())
    }

    @Test
    fun `what would move something is refused with the reason, and nothing is written`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        val top = client.look("Top", dimmer("hex-2", "40"))
        val stack = state.show.programmerLayerStack
        assertEquals(PUT_NOTHING_OWN, client.put("hex-1").code())
        hold("hex-1", "180")
        assertEquals(PUT_NO_LOOK, client.put("hex-1").code())

        layer(client.look("Base", dimmer("hex-1", "100")))
        layer(wash)
        val layerId = state.show.programmerStore.layers.last().layerId
        stack.patch(layerId, amount = 0.5)
        assertEquals(PUT_LAYER_AMOUNT, client.put("hex-1").code())
        stack.patch(layerId, amount = 1.0, blendMode = "MULTIPLY")
        assertEquals(PUT_LAYER_BLEND, client.put("hex-1").code())
        stack.patch(layerId, blendMode = "OVERRIDE")

        layer(top)
        hold("hex-2", "90")
        val under = client.put("hex-2", addTo = wash.id)
        assertEquals("Top", under.looks.single().lookName, "a Look that sets it takes it whatever was chosen")
        assertEquals(listOf("100"), client.rows(wash).map { it.third })
        assertEquals(180, level(1))
    }

    @Test
    fun `a palette above the Look is named, and the Look is not written`() = rig { client ->
        val wash = client.look("Wash", LookRowDto("fixture", "hex-1", "uv", "10"))
        val glow: PaletteDto = client.send(
            "/projects/$projectId/palettes",
            PaletteInput(name = "Glow", rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "uv", "dmx:90"))),
        ).body()
        layer(wash)
        state.show.programmerLayerStack.add(
            source = LayerSource.palette(glow.id, UUID.fromString(glow.uuid), glow.name), targets = listOf(CueTargetDto("fixture", "hex-1")),
        )
        hold("hex-1", "20", "uv")
        val refused = client.put("hex-1", attribute = "uv")
        assertEquals(PUT_UNDER_LAYER, refused.code())
        assertTrue("Glow" in refused.refusals.single().message)
        assertNull(refused.token)
        assertEquals("10", client.rows(wash).single().third)
    }

    @Test
    fun `an FX the own value holds back refuses it`() = rig { client ->
        val pulse = client.look(
            "Pulse", dimmer("hex-1", "100"),
            fx = listOf(LookFxDto(targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity", attribute = "dimmer", cycle = 1.0, blendMode = "OVERRIDE", order = "NORMAL")),
        )
        layer(pulse)
        hold("hex-1", "180")
        assertEquals(PUT_FX_SHOWS, client.put("hex-1").code())
    }

    @Test
    fun `a Look that moved since the plan is planned afresh`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        layer(wash)
        hold("hex-1", "180")
        val plan = client.put("hex-1")
        client.put("/api/rest/projects/$projectId/looks/${wash.id}") {
            contentType(ContentType.Application.Json)
            setBody("""{"rows":[{"targetType":"fixture","targetKey":"hex-1","attribute":"dimmer","value":"64"}]}""")
        }
        val again = client.put("hex-1", token = plan.token)
        assertFalse(again.applied)
        assertTrue(again.stale)
        assertEquals("64", client.rows(wash).single().third)
        assertTrue(client.put("hex-1", token = again.token).applied)
    }

    @Test
    fun `a cell's own value goes into the Look's row for that cell`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "led-lightbar-12-pixel-48ch", "bar-1", 101)
        val client = jsonClient()
        val cell = "bar-1.pixel-2"
        val wash = client.look("Wash", LookRowDto("fixture", "bar-1", "rgbColour", "#0000ff", elementKey = cell))
        layer(wash)
        hold(cell, "#00ff00", "rgbColour")
        val plan = client.put(cell, attribute = "rgbColour")
        assertTrue(client.put(cell, attribute = "rgbColour", token = plan.token).applied)
        val stored = client.get("/api/rest/projects/$projectId/looks/${wash.id}").body<LookDetails>().rows.single()
        assertEquals(cell, stored.elementKey)
        assertTrue(stored.value.startsWith("#00ff00"))
    }

    @Test
    fun `an FX the Look's later press would hold back refuses it`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        hold("hex-1", "180")
        val added = client.send("/fx/add", AddFxRequest(fxType = "Wave", fixtureKey = "hex-1", attribute = "dimmer", blendMode = "OVERRIDE", programmerOwned = true))
        assertEquals(HttpStatusCode.OK, added.status, added.bodyAsText())
        layer(wash)
        val refused = client.put("hex-1")
        assertEquals(PUT_FX_SHOWS, refused.code())
        assertTrue("would be held back" in refused.refusals.single().message, refused.refusals.single().message)
        assertEquals("100", client.rows(wash).single().third)
    }

    // ─── A stored cue ───────────────────────────────────────────────────

    @Test
    fun `a palette reference landing on a head's cells leaves the cue for the cells put in`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "shehds-led19-rgbw-24ch", "shehds-1", 101)
        LocateTestSupport.seedFixture(state, projectId, "shehds-led19-rgbw-24ch", "shehds-2", 131)
        LocateTestSupport.seedGroup(state, projectId, "Wash", "shehds-1", "shehds-2")
        val client = jsonClient()
        val red: PaletteDto = client.send(
            "/projects/$projectId/palettes",
            PaletteInput(name = "Red", rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "rgbColour", "#ff0000"))),
        ).body()
        fun cellsOf(key: String) = (state.show.fixtures.untypedFixture(key) as MultiElementFixture<*>).elements.map { it.targetKey }
        suspend fun shown(cueId: Int) = client.get("/api/rest/projects/$projectId/cues/$cueId/cooked").body<CueCookedResponse>().rows
            .filter { it.attribute == "rgbColour" }.associate { it.targetKey to it.value }

        for ((type, key) in listOf("fixture" to "shehds-1", "group" to "Wash")) {
            val base = client.look("Base $key", LookRowDto("fixture", "shehds-1", "dimmer", "10"))
            val cueId = client.cue("Here $key", base.layer(), own = listOf(own(key, "pal:${red.uuid}", type, "rgbColour")))
            val before = shown(cueId)
            assertTrue(before.keys.containsAll(cellsOf("shehds-1")), "$before")
            val cell = PutValueDto(targetKey = cellsOf("shehds-1").first(), attribute = "rgbColour")
            val plan = client.putCue(cueId, cell, addTo = base.id)
            assertEquals(emptyList(), plan.refusals)
            assertTrue(client.putCue(cueId, cell, addTo = base.id, token = plan.token).applied)
            assertEquals(before, shown(cueId))
            val left = client.get("/api/rest/projects/$projectId/cues/$cueId").body<CueDetails>().attributeAssignments.map { it.targetKey }
            assertEquals(cellsOf("shehds-1").drop(1) + (if (type == "group") listOf("shehds-2") else emptyList()), left)
        }

        val base = client.look("Base", LookRowDto("fixture", "shehds-1", "dimmer", "10"))
        val cueId = client.cue("Whole", base.layer(), own = listOf(own("shehds-1", "pal:${red.uuid}", attribute = "rgbColour")))
        val whole = PutValueDto(targetKey = "shehds-1", attribute = "rgbColour")
        val plan = client.putCue(cueId, whole, addTo = base.id)
        assertTrue(client.putCue(cueId, whole, addTo = base.id, token = plan.token).applied)
        assertEquals(emptyList(), client.get("/api/rest/projects/$projectId/cues/$cueId").body<CueDetails>().attributeAssignments)
    }

    @Test
    fun `a cue's own value moves into the Look in one write, and one undo puts both back`() = rig { client ->
        val wash = client.look("Wash", dimmer("Front", "100", "group"))
        val cueId = client.cue("Here", wash.layer(), own = listOf(own("hex-1", "180")))
        client.cue("Follows", wash.layer())
        val value = PutValueDto(targetKey = "hex-1", attribute = "dimmer")
        val plan = client.putCue(cueId, value)
        assertEquals(listOf("Follows"), plan.looks.single().changed.map { it.cueName })
        assertTrue(client.putCue(cueId, value, token = plan.token).applied)

        suspend fun ownRows() = client.get("/api/rest/projects/$projectId/cues/$cueId").body<CueDetails>().attributeAssignments.size
        suspend fun shown() = client.get("/api/rest/projects/$projectId/cues/$cueId/cooked").body<CueCookedResponse>().rows
            .filter { it.attribute == "dimmer" }.associate { it.targetKey to it.value }
        assertEquals(0, ownRows())
        assertEquals(mapOf("hex-1" to "180", "hex-2" to "100"), shown())

        client.undo()
        assertEquals(1, ownRows())
        assertEquals(listOf(Triple("Front", "dimmer", "100")), client.rows(wash))
    }

    @Test
    fun `a group's own row goes in for its members, and a mask or a timed layer refuses it`() = rig { client ->
        val wash = client.look("Wash", dimmer("Front", "100", "group"))
        val value = PutValueDto("group", "Front", "dimmer")
        val group = listOf(own("Front", "180", "group"))
        val fine = client.cue("Fine", wash.layer(), own = group)
        val masked = client.cue("Masked", wash.layer().copy(attributeMask = "COLOUR"), own = group)
        val timed = client.cue("Timed", wash.layer().copy(delayMs = 5000), own = group)

        assertEquals(PUT_LAYER_MASK, client.putCue(masked, value, addTo = wash.id).code())
        assertEquals(PUT_LAYER_TIMED, client.putCue(timed, value).code())
        val plan = client.putCue(fine, value)
        assertEquals(2, plan.looks.single().values)
        assertTrue(client.putCue(fine, value, token = plan.token).applied)
        assertEquals(listOf(Triple("Front", "dimmer", "180")), client.rows(wash))
        assertEquals(HttpStatusCode.NotFound, client.send("/projects/$projectId/cues/9999/put-into-look", PutIntoLookRequest(listOf(value))).status)
    }

    // ─── The other ways of writing a Look ───────────────────────────────

    @Test
    fun `an edit's counts are answered without writing it`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        val here = client.cue("Here", wash.layer())
        client.cue("Follows", wash.layer())
        client.cue("Own", wash.layer(), own = listOf(own("hex-1", "30")))
        val body = """{"rows":[{"targetType":"fixture","targetKey":"hex-1","attribute":"dimmer","value":"64"}]}"""
        val response = client.post("/api/rest/projects/$projectId/looks/${wash.id}/impact?exceptCueId=$here") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val impact: LookImpactDto = response.body()
        assertEquals(listOf("Follows"), impact.changed.map { it.cueName })
        assertEquals(listOf("Own"), impact.kept.map { it.cueName })
        assertEquals("100", client.rows(wash).single().third)
    }

    @Test
    fun `Record into a Look counts before it writes and says so after`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        client.cue("Follows", wash.layer())
        client.cue("Own", wash.layer(), own = listOf(own("hex-1", "30")))
        hold("hex-1", "180")
        val request = ProgrammerRecordLookRequest(projectId = projectId.toString(), mode = "MERGE", lookId = wash.id)
        val impact: LookImpactDto = client.send("/programmer/record-look/impact", request).body()
        assertEquals(listOf("Follows") to listOf("Own"), impact.changed.map { it.cueName } to impact.kept.map { it.cueName })
        assertEquals("100", client.rows(wash).single().third)
        val recorded: ProgrammerRecordLookResponse = client.send("/programmer/record-look", request).body()
        assertEquals(impact, recorded.impact)
    }

    @Test
    fun `Update into an included Look counts on the preview and says so after`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        client.cue("Follows", wash.layer())
        client.send("/programmer/include", ProgrammerIncludeRequest(projectId = projectId.toString(), lookId = wash.id))
        hold("hex-1", "180")
        val request = ProgrammerUpdateRequest(projectId = projectId.toString())
        val preview: ProgrammerUpdateResponse = client.send("/programmer/update", request.copy(preview = true)).body()
        assertEquals(listOf("Follows"), assertNotNull(preview.lookImpact).changed.map { it.cueName })
        assertEquals("100", client.rows(wash).single().third)
        val updated: ProgrammerUpdateResponse = client.send("/programmer/update", request).body()
        assertEquals(preview.lookImpact, updated.lookResult?.impact)
    }

    @Test
    fun `a palette pressed into a Look counts before it writes`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        val here = client.cue("Here", wash.layer())
        client.cue("Follows", wash.layer())
        client.cue("Own", wash.layer(), own = listOf(own("hex-1", "30")))
        val half: PaletteDto = client.send(
            "/projects/$projectId/palettes",
            PaletteInput(name = "Half", rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "dimmer", "pct:50"))),
        ).body()
        val press = LookPressRequest(paletteId = half.id, targets = listOf(CueTargetDto("fixture", "hex-1")))
        val impact: LookImpactDto = client.send("/projects/$projectId/looks/${wash.id}/press/impact?exceptCueId=$here", press).body()
        assertEquals(listOf("Follows") to listOf("Own"), impact.changed.map { it.cueName } to impact.kept.map { it.cueName })
        assertEquals("100", client.rows(wash).single().third)
        val unknown = client.send("/projects/$projectId/looks/${wash.id}/press/impact", press.copy(paletteId = 9999))
        assertEquals(HttpStatusCode.NotFound, unknown.status, "refused as the press is")
    }

    @Test
    fun `a Look's scenery counts before it writes`() = rig { client ->
        val sofa: StageElementDto = client.send(
            "/projects/$projectId/stage-elements",
            buildJsonObject { put("name", "Sofa"); put("kind", "OBJECT"); put("layer", "SET"); put("widthM", 1.0); put("depthM", 1.0); put("heightM", 1.0) },
        ).body()
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        val here = client.cue("Here", wash.layer())
        client.cue("Follows", wash.layer())
        fun body(hidden: Boolean) = buildJsonObject {
            putJsonArray("scenery") { addJsonObject { put("elementUuid", sofa.uuid); putJsonObject("state") { put(if (hidden) "visible" else "open", false) } } }
        }
        val path = "/projects/$projectId/looks/${wash.id}/scenery/impact?exceptCueId=$here"
        val impact: LookImpactDto = client.send(path, body(hidden = true)).body()
        assertEquals(listOf("Follows"), impact.changed.map { it.cueName })
        assertTrue(client.get("/api/rest/projects/$projectId/looks/${wash.id}").body<LookDetails>().scenery.isEmpty())
        assertEquals(HttpStatusCode.BadRequest, client.send(path, body(hidden = false)).status)
    }

    @Test
    fun `an FX moved into a Look counts before it writes, and stays the operator's`() = rig { client ->
        val wash = client.look("Wash", dimmer("hex-1", "100"))
        val here = client.cue("Here", wash.layer())
        client.cue("Follows", wash.layer())
        val added = client.send("/fx/add", AddFxRequest(fxType = "Wave", fixtureKey = "hex-1", attribute = "dimmer", programmerOwned = true))
        assertEquals(HttpStatusCode.OK, added.status, added.bodyAsText())
        val fx = state.show.fxEngine.getActiveFx().single()
        val impact: LookImpactDto = client.send(
            "/projects/$projectId/looks/${wash.id}/absorb-fx/impact?exceptCueId=$here", LookAbsorbFxRequest(listOf(fx.id)),
        ).body()
        assertEquals(listOf("Follows"), impact.changed.map { it.cueName })
        val stored: LookDetails = client.get("/api/rest/projects/$projectId/looks/${wash.id}").body()
        assertTrue(stored.fx.isEmpty())
        assertTrue(assertNotNull(state.show.fxEngine.getFx(fx.id)).isLocalFx)
    }
}
