package uk.me.cormack.lighting7.fx

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.routes.CueDetails
import uk.me.cormack.lighting7.routes.NewCue
import uk.me.cormack.lighting7.routes.ProgrammerIncludeRequest
import uk.me.cormack.lighting7.routes.ProgrammerRecordRequest
import uk.me.cormack.lighting7.routes.ProgrammerRecordResponse
import uk.me.cormack.lighting7.routes.ProgrammerRouteTestSupport
import uk.me.cormack.lighting7.routes.clearProgrammerCompletely
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Bypass is the programmer's alone: it is no edit, a cue never takes an effect back bypassed, and a
 * Record writes a bypassed effect running and says so.
 */
class FxBypassTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"
    private val fxEngine get() = state.show.fxEngine

    private val wave = CueAdHocFxDto(
        targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity",
        attribute = "dimmer", cycle = 1.0, blendMode = "ADDITIVE", order = "NORMAL", parameters = mapOf("low" to "40", "high" to "40"),
    )

    private fun live(): FxInstance = fxEngine.getActiveFx().single { !it.leaving }

    private fun dto(effect: FxInstance): FxDto = fxEngine.fxDtos(listOf(effect)).single()

    /** A live cue running [wave], included, its effect bypassed through the route. Answers it and the cue. */
    private suspend fun HttpClient.includedThenBypassed(): Pair<FxInstance, Int> {
        val (running, cueId) = cueRunning()
        assertEquals(
            HttpStatusCode.OK,
            post("/api/rest/programmer/include") {
                contentType(ContentType.Application.Json)
                setBody(ProgrammerIncludeRequest(projectId = projectId.toString(), cueId = cueId))
            }.status,
        )
        assertEquals(HttpStatusCode.OK, post("/api/rest/fx/${running.id}/bypass").status)
        return running to cueId
    }

    /** A live cue running [wave]. Answers its effect and the cue. */
    private suspend fun HttpClient.cueRunning(): Pair<FxInstance, Int> {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val stack = ProgrammerRouteTestSupport.createStack(this, projectId, "stack")
        val cueId = post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = "waving", cueStackId = stack, adHocFx = listOf(wave)))
        }.body<CueDetails>().id
        assertEquals(HttpStatusCode.OK, post("$base/cues/$cueId/apply").status)
        val deadline = System.currentTimeMillis() + 3_000
        var running: FxInstance? = null
        while (running == null && System.currentTimeMillis() < deadline) {
            running = fxEngine.getActiveFx().singleOrNull { it.cueId == cueId && !it.leaving }
            if (running == null) Thread.sleep(10)
        }
        running ?: error("cue $cueId never ran its effect")
        return running to cueId
    }

    @Test
    fun `a cue's own effect is not the programmer's to bypass`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (running, _) = client.cueRunning()

        val refused = client.post("/api/rest/fx/${running.id}/bypass")
        assertEquals(HttpStatusCode.Conflict, refused.status)
        assertTrue("FX_NOT_PROGRAMMER" in refused.body<String>())
        assertFalse(live().dynamics.bypassed)
        assertEquals(HttpStatusCode.OK, client.delete("/api/rest/fx/${running.id}/bypass").status, "ending a bypass is never refused")
    }

    @Test
    fun `bypass is reported, is no edit since Include, and ends through its own route`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (running, _) = client.includedThenBypassed()

        val bypassed = dto(live())
        assertTrue(bypassed.bypassed)
        assertTrue(bypassed.isRunning, "its clock still runs")
        assertFalse(bypassed.editedSinceInclude, "Update has nothing to write for a bypass")

        assertEquals(HttpStatusCode.OK, client.delete("/api/rest/fx/${running.id}/bypass").status)
        assertFalse(dto(live()).bypassed)
        assertEquals(HttpStatusCode.NotFound, client.post("/api/rest/fx/987654/bypass").status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/rest/fx/987654/bypass").status)
    }

    @Test
    fun `Clear hands a bypassed adopted effect back to its cue on stage`() = testApplication {
        mountTestApp(state)
        val (running, cueId) = jsonClient().includedThenBypassed()

        clearProgrammerCompletely(state)

        val back = live()
        assertEquals(running.id, back.id, "handed back, not restarted")
        assertEquals(cueId, back.cueId)
        assertFalse(back.dynamics.bypassed, "a cue never runs an effect bypassed")
    }

    @Test
    fun `Record writes a bypassed effect running and warns that it did`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.includedThenBypassed()
        val into = ProgrammerRouteTestSupport.createStack(client, projectId, "recorded")

        val response = client.post("/api/rest/programmer/record") {
            contentType(ContentType.Application.Json)
            setBody(ProgrammerRecordRequest(projectId = projectId.toString(), mode = "CREATE", cueStackId = into, name = "Copy"))
        }
        assertEquals(HttpStatusCode.Created, response.status)
        val recorded = response.body<ProgrammerRecordResponse>()

        assertEquals(1, recorded.fxWritten)
        assertTrue(
            recorded.warnings.any { "recorded running" in it && "bypassed" in it },
            "warnings: ${recorded.warnings}",
        )
        val cue = client.get("$base/cues/${recorded.cue.id}").body<CueDetails>()
        assertEquals(1.0, cue.adHocFx.single().amount, "at its own Amount, not at nothing")
    }
}
