package uk.me.cormack.lighting7.fx

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.LookFxDto
import uk.me.cormack.lighting7.plugins.ProgrammerClearTargetInMessage
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.routes.CueDetails
import uk.me.cormack.lighting7.routes.NewCue
import uk.me.cormack.lighting7.routes.ProgrammerIncludeRequest
import uk.me.cormack.lighting7.routes.ProgrammerRouteTestSupport
import uk.me.cormack.lighting7.routes.clearProgrammerCompletely
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A pause is the programmer's while it holds an FX (beat-timing plan D15): an effect Include took from
 * a live cue goes back to the cue running or paused as it was when Include took it, whatever the
 * programmer did to it meanwhile, by each of the three ways back — Clear, a Release of its heads and
 * its programmer layer dropping it.
 */
class AdoptedPauseTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"
    private val fxEngine get() = state.show.fxEngine

    private val wave = CueAdHocFxDto(
        targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity",
        attribute = "dimmer", cycle = 1.0, blendMode = "ADDITIVE", order = "NORMAL", parameters = mapOf("low" to "40", "high" to "40"),
    )

    private fun live(): FxInstance = fxEngine.getActiveFx().single { !it.leaving }

    private suspend fun HttpClient.cue(name: String, adHocFx: List<CueAdHocFxDto> = emptyList(), layers: List<CueLayerDto> = emptyList()): Int {
        val stack = ProgrammerRouteTestSupport.createStack(this, projectId, "stack-for-$name")
        return post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = name, cueStackId = stack, adHocFx = adHocFx, layers = layers))
        }.body<CueDetails>().id
    }

    /** Fire [cueId] and answer its running effect once it has one. */
    private suspend fun HttpClient.fire(cueId: Int): FxInstance {
        assertEquals(HttpStatusCode.OK, post("$base/cues/$cueId/apply").status)
        val deadline = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < deadline) {
            fxEngine.getActiveFx().singleOrNull { it.cueId == cueId && !it.leaving }?.let { return it }
            Thread.sleep(10)
        }
        error("cue $cueId never ran its effect")
    }

    private suspend fun HttpClient.include(cueId: Int) =
        assertEquals(
            HttpStatusCode.OK,
            post("/api/rest/programmer/include") {
                contentType(ContentType.Application.Json)
                setBody(ProgrammerIncludeRequest(projectId = projectId.toString(), cueId = cueId))
            }.status,
        )

    /** A live cue running [wave], included, and its effect paused in the programmer. Answers it and the cue. */
    private suspend fun HttpClient.includedThenPaused(): Pair<FxInstance, Int> {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val cueId = cue("paused", adHocFx = listOf(wave))
        val running = fire(cueId)
        include(cueId)
        fxEngine.pauseFx(running.id)
        assertFalse(live().isRunning)
        return running to cueId
    }

    private fun assertBackRunning(running: FxInstance, cueId: Int) {
        val back = live()
        assertEquals(running.id, back.id, "handed back, not restarted")
        assertEquals(cueId, back.cueId)
        assertNull(back.adoptedFrom)
        assertTrue(back.isRunning, "running, as the cue had it")
        assertTrue(fxEngine.fxDtos(listOf(back)).single().isRunning, "and the FX list says so")
    }

    @Test
    fun `Clear hands a paused adopted effect back running`() = testApplication {
        mountTestApp(state)
        val (running, cueId) = jsonClient().includedThenPaused()

        clearProgrammerCompletely(state)

        assertBackRunning(running, cueId)
    }

    @Test
    fun `a Release of its heads hands a paused adopted effect back running`() = testApplication {
        mountTestApp(state)
        val (running, cueId) = jsonClient().includedThenPaused()

        ProgrammerHandler.clearTarget(state, ProgrammerClearTargetInMessage("fixture", "hex-1"))

        assertBackRunning(running, cueId)
    }

    @Test
    fun `a programmer layer dropping a paused adopted effect hands it back running`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val look = ProgrammerRouteTestSupport.createLookBoundTo(
            client, projectId, "Glow", rows = mapOf("dimmer" to "100"),
            effects = listOf(
                LookFxDto(
                    targetType = "fixture", targetKey = "hex-1", fxType = "Wave", family = "intensity",
                    attribute = "dimmer", cycle = 1.0, blendMode = "ADDITIVE", order = "NORMAL", parameters = mapOf("low" to "30", "high" to "30"),
                ),
            ),
        )
        val cueId = client.cue("layered", layers = listOf(CueLayerDto(lookId = look.id, sortOrder = 0)))
        val running = client.fire(cueId)
        client.include(cueId)
        fxEngine.pauseFx(running.id)

        state.show.programmerLayerStack.remove(state.show.programmerStore.layers.single().layerId)

        assertBackRunning(running, cueId)
    }

    @Test
    fun `an effect paused on its cue before Include goes back paused`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val cueId = client.cue("held", adHocFx = listOf(wave))
        val running = client.fire(cueId)
        fxEngine.pauseFx(running.id)
        client.include(cueId)
        fxEngine.resumeFx(running.id)
        assertTrue(live().isRunning)

        clearProgrammerCompletely(state)

        val back = live()
        assertEquals(running.id, back.id)
        assertEquals(cueId, back.cueId)
        assertFalse(back.isRunning, "paused, as the cue had it")
    }

    @Test
    fun `an effect the engine paused after failures is not resumed by the hand-back`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val cueId = client.cue("failing", adHocFx = listOf(wave))
        val running = client.fire(cueId)
        client.include(cueId)
        running.pause()
        running.pausedByFailure = true

        clearProgrammerCompletely(state)

        val back = live()
        assertEquals(cueId, back.cueId)
        assertFalse(back.isRunning, "still paused by the failure path")
    }
}
