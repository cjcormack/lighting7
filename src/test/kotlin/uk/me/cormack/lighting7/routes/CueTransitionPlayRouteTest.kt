package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.fx.CueStackManager
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueSceneryRow
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoStageElement
import uk.me.cormack.lighting7.models.ElementStates
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.encodeSceneryState
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `POST …/cue-stacks/{sid}/transition/play`: one transition tried out on the rig, outside the show. */
class CueTransitionPlayRouteTest : RouteIntegrationTest() {

    private val manager get() = state.show.cueStackManager

    private class Rig(val stack: Int, val cues: List<Int>, val entries: List<Int>)

    /** Three cues, the second with a 400 ms lane and a follow of 100 ms after it, as has the first. */
    private fun seed(): Rig = transaction(state.database) {
        val project = DaoProject.findById(projectId)!!
        val stack = DaoCueStack.new { this.project = project; name = "Act 1"; type = CueStackType.STACK.name; loop = false }
        val made = (1..3).map { n ->
            val cue = DaoCue.new {
                this.project = project; name = "Q$n"; fadeDuration = Duration.ofMillis(200)
                if (n == 2) transition = listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 400))
            }
            DaoCueAttributeAssignment.new {
                this.cue = cue; targetType = "fixture"; targetKey = "hex"; attribute = "dimmer"; value = "${n * 50}"
            }
            val entry = DaoCueStackEntry.new {
                this.stack = stack; this.cue = cue; ordinal = n.toDouble(); cueNumber = "$n"
                autoAdvance = true; autoAdvanceDelay = Duration.ofMillis(100)
            }
            cue.id.value to entry.id.value
        }
        Rig(stack.id.value, made.map { it.first }, made.map { it.second })
    }

    private fun patchHex() = LocateTestSupport.seedHex(state, projectId, "hex", 41)

    private suspend fun HttpClient.play(rig: Rig, to: Int, from: Int? = null, confirm: Boolean = false): HttpResponse =
        post("/api/rest/projects/$projectId/cue-stacks/${rig.stack}/transition/play") {
            contentType(ContentType.Application.Json)
            setBody(PlayTransitionRequest(rig.entries[to], from?.let(rig.entries::get), confirm))
        }

    private suspend fun HttpResponse.assertPlays() = assertEquals(HttpStatusCode.OK, status, bodyAsText())

    private suspend fun HttpResponse.assertRefused(code: String): String {
        assertEquals(HttpStatusCode.Conflict, status, bodyAsText())
        return body<ErrorResponse>().also { assertEquals(code, it.code) }.error
    }

    private fun live(rig: Rig): Int? = manager.getActiveEntryId(rig.stack)?.let(rig.entries::indexOf)

    private suspend fun awaitLive(rig: Rig, index: Int) {
        withTimeoutOrNull(3_000) { while (live(rig) != index) delay(5) }
        assertEquals(index, live(rig))
    }

    private fun setPlayhead(stackId: Int?) = transaction(state.database) { DaoProject.findById(projectId)!!.activeStackId = stackId }

    /** Every GO that lands from now on. */
    private fun landings(rig: Rig): List<Pair<Int, Boolean>> {
        val seen = CopyOnWriteArrayList<Pair<Int, Boolean>>()
        manager.onGoLanded = { seen += rig.entries.indexOf(it.entryId) to it.fireEvents }
        return seen
    }

    @Test
    fun `it snaps to the cue above, holds, then goes on the lanes, with no event, no follow and the playhead still`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        val landed = landings(rig)
        jsonClient().play(rig, to = 1).assertPlays()

        assertEquals(0, live(rig))
        assertEquals(1.0, state.show.fxEngine.cueLayer.fadeWeightOf(rig.cues[0]), "it snaps")
        delay(200)
        assertEquals(0, live(rig), "its follow would have fired")
        awaitLive(rig, 1)
        assertEquals(400, manager.runState.runStateFor(state, rig.stack).transitionDurationMs, "on its lanes")
        delay(300)
        assertEquals(1, live(rig), "its follow would have fired")
        assertEquals(listOf(0 to false, 1 to false), landed)
        assertNull(transaction(state.database) { DaoProject.findById(projectId)!!.activeStackId })
    }

    @Test
    fun `an armed cannon does not fire from either cue`() = testApplication {
        mountTestApp(state)
        patchHex()
        val client = jsonClient()
        val rig = seed()
        val patch = client.post("/api/rest/projects/$projectId/patches") {
            contentType(ContentType.Application.Json)
            setBody(CreatePatchRequest(universe = 0, fixtureTypeKey = "equinox-twin-shot-mkii", key = "cannon", name = "Cannon", startChannel = 1))
        }.body<FixturePatchDto>().id
        suspend fun put(path: String, body: String) = client.put("/api/rest/projects/$projectId/$path") { contentType(ContentType.Application.Json); setBody(body) }
        for (cue in rig.cues.take(2)) {
            assertEquals(HttpStatusCode.OK, put("cues/$cue/events", """{"events":[{"patchId":$patch,"trigger":"A","offsetMs":0}]}""").status)
        }
        val fitted = withTimeoutOrNull(3_000) {
            while (put("patches/$patch/cartridges", """{"fitted":true}""").status != HttpStatusCode.OK) delay(10)
            true
        }
        assertEquals(true, fitted)
        state.effectsService.arm(30)

        client.play(rig, to = 1).assertPlays()
        awaitLive(rig, 1)
        delay(200)
        assertTrue(state.effectsService.armed.value.tubes.isNotEmpty())
        assertTrue(state.effectsService.armed.value.tubes.all { it.lastFiredAt == null })
    }

    @Test
    fun `the first cue goes from the stack stopped, and a chosen one from where it is told`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        val client = jsonClient()
        manager.activateEntry(state, rig.stack, rig.entries[0])
        manager.pauseAutoAdvance(state, rig.stack)
        client.play(rig, to = 0).assertPlays()
        assertNull(live(rig))
        awaitLive(rig, 0)

        client.play(rig, to = 0, from = 1).assertPlays()
        assertEquals(1, live(rig))
        awaitLive(rig, 0)
    }

    @Test
    fun `it is refused while the show is started, and asks before it takes another cue off`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        val client = jsonClient()
        manager.activateEntry(state, rig.stack, rig.entries[2])
        val asked = client.play(rig, to = 1).assertRefused(CODE_WOULD_TAKE_OFF)
        assertTrue("Q3" in asked, asked)
        assertEquals(2, live(rig))

        setPlayhead(rig.stack)
        client.play(rig, to = 1, confirm = true).assertRefused(CODE_RUN_UNDER_WAY)
        assertEquals(2, live(rig))

        setPlayhead(null)
        client.play(rig, to = 1, confirm = true).assertPlays()
        assertEquals(0, live(rig))
        assertEquals(HttpStatusCode.BadRequest, client.play(rig, to = 1, from = 1).status)
        val missing = client.post("/api/rest/projects/$projectId/cue-stacks/${rig.stack}/transition/play") {
            contentType(ContentType.Application.Json)
            setBody(PlayTransitionRequest(entryId = 99_999))
        }
        assertEquals(HttpStatusCode.NotFound, missing.status)
    }

    @Test
    fun `a press while it plays starts it again`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        val landed = landings(rig)
        val client = jsonClient()
        client.play(rig, to = 1).assertPlays()
        delay(300)
        client.play(rig, to = 1).assertPlays()
        delay(300)
        assertEquals(0, live(rig), "the first press's GO never comes")
        awaitLive(rig, 1)
        client.play(rig, to = 1).assertPlays()
        assertEquals(0, live(rig), "and again from where it ended")
        awaitLive(rig, 1)
        assertEquals(listOf(0, 0, 1, 0, 1), landed.map { it.first })
    }

    @Test
    fun `a GO, a stop, and the show starting each end it`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        val client = jsonClient()
        client.play(rig, to = 1).assertPlays()
        manager.goToEntry(state, rig.stack, rig.entries[2])
        delay(700)
        assertEquals(2, live(rig), "the GO wins")

        client.play(rig, to = 1, confirm = true).assertPlays()
        manager.stopStack(state, rig.stack)
        delay(700)
        assertNull(live(rig), "a stop stops it")

        client.play(rig, to = 0).assertPlays()
        manager.stopStack(state, rig.stack)
        delay(700)
        assertNull(live(rig), "as it does before the first cue, with the stack stopped already")

        client.play(rig, to = 1).assertPlays()
        setPlayhead(rig.stack)
        delay(700)
        assertEquals(0, live(rig), "a show started during it is not moved")
    }

    @Test
    fun `a show that has just started keeps its stack, though the play was asked for before it`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        manager.activateEntry(state, rig.stack, rig.entries[0])
        manager.pauseAutoAdvance(state, rig.stack)
        setPlayhead(rig.stack)
        manager.playTransition(state, rig.stack, rig.entries[1], fromEntryId = null)
        assertEquals(0, live(rig))
        delay(700)
        assertEquals(0, live(rig))
    }

    @Test
    fun `a reload does not start the follow it left out, and a real GO does`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        jsonClient().play(rig, to = 1).assertPlays()
        awaitLive(rig, 1)
        repeat(2) {
            state.projectManager.switchProject(projectId, reload = true)
            delay(300)
            assertEquals(1, live(rig))
        }
        assertFalse(manager.resumeAutoAdvance(state, rig.stack))
        manager.goToEntry(state, rig.stack, rig.entries[1])
        awaitLive(rig, 2)
    }

    @Test
    fun `scenery is in place at once for the cue it goes from, or with the stack stopped, then moves over its own time`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        val client = jsonClient()
        val uuid = transaction(state.database) {
            val tabs = DaoStageElement.new {
                project = DaoProject.findById(projectId)!!; name = "Tabs"; kind = "DRAPE"; layer = "SET"
                params = """{"operation":"DRAW","role":"TABS","travelS":30}"""
            }
            listOf(0.4, 1.0).forEachIndexed { i, open ->
                DaoCueSceneryRow.new {
                    cue = DaoCue[rig.cues[i]]; element = tabs; stateJson = encodeSceneryState(ElementStates(open = open)); transition = Duration.ofSeconds(20)
                }
            }
            tabs.uuid
        }
        fun tabs() = state.sceneryService.run { awaitIdle(); frame.value.entries.singleOrNull { it.elementUuid == uuid } }
        repeat(2) {
            client.play(rig, to = 1).assertPlays()
            assertEquals(0.4 to 0L, tabs()!!.let { it.state.open to it.durationMs })
            awaitLive(rig, 1)
            assertEquals(listOf<Any?>(0.4, 1.0, 20_000L), tabs()!!.let { listOf(it.from.open, it.state.open, it.durationMs) })
        }

        client.play(rig, to = 0, confirm = true).assertPlays()
        assertNull(live(rig))
        assertTrue(tabs().let { it == null || it.durationMs == 0L })
        awaitLive(rig, 0)
        assertEquals(0.0 to 20_000L, tabs()!!.let { it.from.open to it.durationMs })
    }

    @Test
    fun `GO BACK at the top of the stack ends it, though it goes nowhere`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        jsonClient().play(rig, to = 1).assertPlays()
        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.BACKWARD)
        delay(700)
        assertEquals(0, live(rig))
    }

    @Test
    fun `a cue deleted during it is not gone to`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        val client = jsonClient()
        client.play(rig, to = 1).assertPlays()
        val deleted = client.delete("/api/rest/projects/$projectId/cues/${rig.cues[1]}?force=true")
        assertTrue(deleted.status.value in 200..299, deleted.bodyAsText())
        delay(700)
        assertEquals(0, live(rig))
        client.play(rig, to = 2).assertPlays()
        awaitLive(rig, 2)
    }

    @Test
    fun `a show that closes takes it along`() = testApplication {
        mountTestApp(state)
        patchHex()
        val rig = seed()
        jsonClient().play(rig, to = 1).assertPlays()
        manager.endPlays()
        delay(700)
        assertEquals(0, live(rig))
    }
}
