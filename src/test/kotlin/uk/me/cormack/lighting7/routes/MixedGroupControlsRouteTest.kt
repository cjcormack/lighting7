package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.models.AssignmentHealth
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.LookRowDto
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A group holding a moving head and then a fog machine: a value on an attribute only one of them has
 * goes to that one and skips the other, set, released, recorded and played back.
 */
class MixedGroupControlsRouteTest : RouteIntegrationTest() {

    private fun seedRig() {
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot-1", 1)
        LocateTestSupport.seedFixture(state, projectId, "adj-fog-fury-jett-7ch", "jett-1", 40)
        LocateTestSupport.seedGroup(state, projectId, "haze", "spot-1", "jett-1")
    }

    private fun row(type: String, key: String, attribute: String, value: String) =
        CueAttributeAssignmentDto(targetType = type, targetKey = key, attribute = attribute, value = value)

    private suspend fun HttpClient.cueRows(cueId: Int) =
        get("/api/rest/projects/$projectId/cues/$cueId").body<CueDetails>().attributeAssignments

    private suspend fun HttpClient.updateCue(): ProgrammerUpdateResponse =
        post("/api/rest/programmer/update") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerUpdateRequest(projectId = projectId.toString()))
        }.body()

    /** The jett's fog channel, as the desk sends it. */
    private fun fogOut() =
        (state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController).getValue(40).toInt()

    @Test
    fun `a control its first member lacks is set, recorded as the group's row, and plays back`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()

        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "180", 0)
        assertEquals(180, fogOut())
        val recorded: ProgrammerRecordResponse = client.post("/api/rest/programmer/record") {
            contentType(ContentType.Application.Json)
            setBody(
                ProgrammerRecordRequest(
                    projectId = projectId.toString(), mode = "CREATE",
                    cueStackId = ProgrammerRouteTestSupport.createStack(client, projectId, "stack"),
                )
            )
        }.body()
        val stored = recorded.cue.attributeAssignments.single()
        assertEquals(listOf("group", "haze", "fog", "180"), listOf(stored.targetType, stored.targetKey, stored.attribute, stored.value))

        ProgrammerHandler.clearEntry(state, TargetRef.Group("haze"), "fog", 0)
        assertNull(state.show.programmerStore.get("jett-1", "fog"))
        assertEquals(0, fogOut())

        client.post("/api/rest/projects/$projectId/cues/${recorded.cue.id}/apply")
        assertEquals(180, fogOut())
        assertEquals(listOf("jett-1"), state.show.fxEngine.cueLayer.assignmentsOf(recorded.cue.id).map { it.targetKey })
    }

    @Test
    fun `a stored group row is healthy whichever member has its attribute`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val cueId = ProgrammerRouteTestSupport.createCue(
            client, projectId, "look",
            rows = listOf(row("group", "haze", "fog", "90"), row("group", "haze", "prism", "0"), row("group", "haze", "nonsense", "1")),
        )
        assertEquals(
            mapOf("fog" to true, "prism" to true, "nonsense" to false),
            client.cueRows(cueId).associate { it.attribute to (it.health == AssignmentHealth.Ok) },
        )
    }

    @Test
    fun `clearing the member that has it leaves no row on the one that does not`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val cueId = ProgrammerRouteTestSupport.createCue(
            client, projectId, "look", rows = listOf(row("group", "haze", "fog", "90")),
        )
        client.post("/api/rest/programmer/include") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerIncludeRequest(projectId = projectId.toString(), cueId = cueId))
        }
        ProgrammerHandler.clearEntry(state, TargetRef.Fixture("jett-1"), "fog", 0)
        client.updateCue()
        assertEquals(emptyList(), client.cueRows(cueId))
    }

    private val jettOnly = listOf(CueTargetDto("fixture", "jett-1"))

    private suspend fun HttpClient.record(
        mode: String, cueId: Int? = null, source: String = "TOUCHED", mask: List<String>? = null, targets: List<CueTargetDto>? = null,
    ): ProgrammerRecordResponse {
        val stackId = if (mode == "CREATE") ProgrammerRouteTestSupport.createStack(this, projectId, "stack-$source") else null
        return post("/api/rest/programmer/record") {
            contentType(ContentType.Application.Json)
            setBody(
                ProgrammerRecordRequest(
                    projectId = projectId.toString(), mode = mode, source = source, cueId = cueId,
                    cueStackId = stackId, mask = mask, targets = targets,
                )
            )
        }.body()
    }

    private suspend fun HttpClient.recordLook(
        mode: String, lookId: Int? = null, targets: List<CueTargetDto>? = null, asLayer: Boolean = false,
    ): ProgrammerRecordLookResponse = post("/api/rest/programmer/record-look") {
        contentType(ContentType.Application.Json)
        setBody(
            ProgrammerRecordLookRequest(
                projectId = projectId.toString(), mode = mode, lookId = lookId, name = "Fogged", targets = targets, asLayer = asLayer,
            )
        )
    }.body()

    private suspend fun HttpClient.include(cueId: Int, mask: List<String>? = null) =
        post("/api/rest/programmer/include") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerIncludeRequest(projectId = projectId.toString(), cueId = cueId, mask = mask))
        }

    /** Rows as `type:key attribute=value`. */
    private fun List<CueAttributeAssignmentDto>.words() = map { "${it.targetType}:${it.targetKey} ${it.attribute}=${it.value}" }
    private fun LookDetails.words() = rows.map { "${it.targetType}:${it.targetKey} ${it.attribute}=${it.value}" }

    @Test
    fun `a Record of the only member with a control replaces the group's row`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val cueId = ProgrammerRouteTestSupport.createCue(
            client, projectId, "look", rows = listOf(row("group", "haze", "fog", "180"), row("group", "haze", "dimmer", "50")),
        )
        val lookId = ProgrammerRouteTestSupport.createLookBoundTo(
            client, projectId, "Haze", mapOf("fog" to "180", "dimmer" to "50"), targetKey = "haze", targetType = "group",
        ).id
        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "90", 0)

        client.record("UPDATE_EXISTING", cueId, targets = jettOnly)
        assertEquals(setOf("group:haze fog=90", "group:haze dimmer=50"), client.cueRows(cueId).words().toSet(), "the spot is unselected and has a dimmer")
        assertEquals(2, client.cueRows(cueId).size)

        val look = client.recordLook("UPDATE_EXISTING", lookId, targets = jettOnly).look
        assertEquals(listOf("group:haze dimmer=50", "group:haze fog=90"), look.words().sorted())
    }

    @Test
    fun `a scoped stage snapshot keeps the value of the only member with a control`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "90", 0)
        val recorded = client.record("CREATE", source = "STAGE_SNAPSHOT", targets = jettOnly)
        assertEquals(listOf("group:haze fog=90"), recorded.cue.attributeAssignments.words())
    }

    @Test
    fun `a group position lands on no member without pan and tilt, and a stage snapshot keeps its shape`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val cueId = ProgrammerRouteTestSupport.createCue(
            client, projectId, "look", rows = listOf(row("group", "haze", "position", "100,50")),
        )
        client.post("/api/rest/projects/$projectId/cues/$cueId/apply")
        assertEquals(listOf("spot-1"), state.show.fxEngine.cueLayer.assignmentsOf(cueId).map { it.targetKey })
        val recorded = client.record("CREATE", source = "STAGE_SNAPSHOT")
        assertEquals(listOf("group:haze position=100,50"), recorded.cue.attributeAssignments.words())
    }

    @Test
    fun `an FX on a control the first member lacks passes its family's mask`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val cueId = ProgrammerRouteTestSupport.createCue(
            client, projectId, "look", adHoc = listOf(CueAdHocFxSpec("group", "haze", "Wave", "fog", category = "controls")),
        )
        client.include(cueId, mask = listOf("BEAM"))
        assertEquals(listOf("fog"), state.show.fxEngine.getActiveFx().map { it.target.attribute }, "Include")
        val recorded = client.record("CREATE", mask = listOf("BEAM"))
        assertEquals(listOf("fog"), recorded.cue.adHocFx.map { it.attribute }, "Record")
        client.record("UPDATE_EXISTING", recorded.cue.id, mask = listOf("BEAM"))
        assertEquals(1, client.get("/api/rest/projects/$projectId/cues/${recorded.cue.id}").body<CueDetails>().adHocFx.size)

        val planner = StateCopyPlanner(state.show.fixtures, { emptyMap() }) { error("unused") }
        assertEquals(AttributeFamily.BEAM, planner.fxFamilyOf(recorded.cue.adHocFx.single().copy(family = "")))
    }

    @Test
    fun `a Look recorded from the group is banked under its control's family`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "90", 0)
        val look = client.recordLook("CREATE").look
        assertEquals(listOf("group:haze fog=90"), look.words())
        assertEquals(listOf("BEAM"), look.families)
    }

    @Test
    fun `Merge, Update and Remove reach the member rows an earlier recording stored`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val cueId = ProgrammerRouteTestSupport.createCue(
            client, projectId, "look", rows = listOf(row("fixture", "jett-1", "fog", "100")),
        )
        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "200", 0)
        client.record("MERGE", cueId)
        assertEquals(listOf("fixture:jett-1 fog=200"), client.cueRows(cueId).words())

        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "150", 0)
        client.updateCue()
        assertEquals(listOf("fixture:jett-1 fog=150"), client.cueRows(cueId).words())

        client.record("REMOVE", cueId)
        assertEquals(emptyList(), client.cueRows(cueId))
    }

    @Test
    fun `Merge and Remove into a Look reach its member rows`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val lookId = ProgrammerRouteTestSupport.createLookBoundTo(client, projectId, "Haze", mapOf("fog" to "100"), targetKey = "jett-1").id
        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "200", 0)
        val merged = client.recordLook("MERGE", lookId)
        assertEquals(listOf("fixture:jett-1 fog=200"), merged.look.words())
        assertEquals(0, merged.groupRowsEmitted)
        assertEquals(emptyList(), client.recordLook("REMOVE", lookId).look.words())
    }

    private suspend fun HttpClient.includeLook(lookId: Int): ProgrammerIncludeResponse =
        post("/api/rest/programmer/include") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerIncludeRequest(projectId = projectId.toString(), lookId = lookId))
        }.body()

    private suspend fun HttpClient.look(name: String, vararg rows: LookRowDto): LookDetails =
        post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = name, rows = rows.toList()))
        }.body()

    @Test
    fun `a Look recorded as a layer releases one key per member it lands on and includes with no skip`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "90", 0)
        val recorded = client.recordLook("CREATE", asLayer = true)
        assertEquals(1, recorded.keysReleased)

        val included = client.includeLook(recorded.look.id)
        assertEquals(emptyList(), included.skipped)
        assertEquals(listOf("jett-1"), included.fixtureKeys)
    }

    @Test
    fun `including a Look still reports a row nothing it names can take`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val look = client.look(
            "Dead rows", LookRowDto("group", "haze", "nonsense", "1"), LookRowDto("fixture", "spot-1", "fog", "90"),
        )
        assertEquals(
            setOf("spot-1.nonsense", "jett-1.nonsense", "spot-1.fog"),
            client.includeLook(look.id).skipped.map { "${it.targetKey}.${it.attribute}" }.toSet(),
        )
    }

    @Test
    fun `a Look's group position lands on no member without pan and tilt`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val look = client.look("Aim", LookRowDto("group", "haze", "position", "100,50"))
        val cueId = ProgrammerRouteTestSupport.createCue(client, projectId, "look", layers = listOf(CueLayerDto(lookId = look.id)))
        client.post("/api/rest/projects/$projectId/cues/$cueId/apply")
        assertEquals(listOf("spot-1"), state.show.fxEngine.cueLayer.assignmentsOf(cueId).map { it.targetKey })
        assertEquals(listOf("spot-1"), client.includeLook(look.id).fixtureKeys)
    }

    @Test
    fun `a Look reaches only the members its group row lands on`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        ProgrammerHandler.set(state, TargetRef.Group("haze"), "fog", "90", 0)
        val look = client.recordLook("CREATE", asLayer = true).look
        val stack = ProgrammerRouteTestSupport.createStack(client, projectId, "act")
        val cueId = ProgrammerRouteTestSupport.createCue(client, projectId, "look", stackId = stack)

        val recorded = client.record("UPDATE_EXISTING", cueId, targets = jettOnly)
        assertEquals(listOf<Int?>(look.id), recorded.cue.layers.map { it.lookId }, "a Record of the jett alone takes the Look")
        assertEquals(emptyList(), recorded.warnings)
        val timeline = client.get("/api/rest/projects/$projectId/cue-stacks/$stack/timeline").body<CueStackTimelineDto>()
        assertEquals(listOf("jett-1"), timeline.entries.single().layers.single().heads)
    }

    @Test
    fun `a palette pressed on the only member with its attribute replaces the group's row`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        seedRig()
        val palette: PaletteDto = client.post("/api/rest/projects/$projectId/palettes") {
            contentType(ContentType.Application.Json)
            setBody(PaletteInput(name = "Centre", rows = listOf(PaletteRowDto(DEFERRED_TARGET_TYPE, "", "position", "pos:50,50"))))
        }.body()
        val look = client.look("Aim", LookRowDto("group", "haze", "position", "100,50"))
        val pressed: LookPressResponse = client.post("/api/rest/projects/$projectId/looks/${look.id}/press") {
            contentType(ContentType.Application.Json)
            setBody(LookPressRequest(paletteId = palette.id, targets = listOf(CueTargetDto("fixture", "spot-1"))))
        }.body()
        assertEquals(listOf("fixture:spot-1 position=pal:${palette.uuid}"), pressed.look.words())
    }
}
