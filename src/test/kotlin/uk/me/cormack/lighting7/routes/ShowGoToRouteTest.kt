package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.CueStackManager.AdvanceDirection
import uk.me.cormack.lighting7.models.CODE_CUE_NOT_IN_STACK
import uk.me.cormack.lighting7.models.CODE_CUE_STACK_NOT_IN_SHOW
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `POST /show/go-to` with a cue and a mode: `STANDBY` moves the playhead and arms the cue with nothing
 * on stage moving, and the next GO lands it and lets the old stack go; `FIRE` does
 * both at once.
 */
class ShowGoToRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"
    private val manager get() = state.show.cueStackManager

    private fun controller() = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController

    /** hex-1's twelve channels as sent. */
    private fun channels() = (1..12).map { controller().getEffectiveValue(it) }

    private fun dimmer() = controller().getEffectiveValue(1).toInt()

    private suspend fun HttpClient.send(path: String, body: String = "{}"): HttpResponse =
        post("$base$path") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    private suspend fun HttpClient.createStack(name: String, extra: String = ""): Int {
        val resp = send("/cue-stacks", """{"name":"$name"$extra}""")
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body<CueStackDetails>().id
    }

    /** A cue in [stackId] setting hex-1's dimmer to [level]. */
    private suspend fun HttpClient.createCue(name: String, stackId: Int, level: Int): Int {
        val resp = send("/cues", """{"name":"$name","cueStackId":$stackId}""")
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        val id = resp.body<CueDetails>().id
        transaction(state.database) {
            DaoCueAttributeAssignment.new {
                cue = DaoCue[id]
                targetType = "fixture"; targetKey = "hex-1"; attribute = "dimmer"; value = "$level"; sortOrder = 0
            }
        }
        return id
    }

    private suspend fun HttpClient.activeCueOf(stackId: Int): Int? =
        get("$base/cue-stacks/$stackId").body<CueStackDetails>().activeCueId

    private suspend fun HttpResponse.code(): String? =
        Json.parseToJsonElement(bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content

    private fun playhead(): Int? = transaction(state.database) { DaoProject[projectId].activeStackId }

    private data class TwoActs(val act1: Int, val act2: Int, val a1: Int, val b1: Int, val b8: Int)

    /** Act 1 Q1 live at 200; Act 2 holds Q1 at 50 and Q8 at 120. */
    private suspend fun HttpClient.twoActs(): TwoActs {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val act1 = createStack("Act 1")
        val act2 = createStack("Act 2")
        val a1 = createCue("a1", act1, 200)
        val b1 = createCue("b1", act2, 50)
        val b8 = createCue("b8", act2, 120)
        assertEquals(HttpStatusCode.OK, send("/show/activate").status)
        assertEquals(a1, activeCueOf(act1))
        assertEquals(200, dimmer())
        return TwoActs(act1, act2, a1, b1, b8)
    }

    @Test
    fun `STANDBY on Act 2 Q8 leaves every channel as it was, and the next GO lands Q8 and lets Act 1 go`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        val q8 = state.entryIdOf(acts.b8)
        val before = channels()

        val resp = client.send("/show/go-to", """{"stackId":${acts.act2},"entryId":$q8,"mode":"STANDBY"}""")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        assertEquals(acts.act2, resp.body<ShowActivateResponse>().activeStackId)
        assertEquals(acts.act2, playhead())
        assertEquals(before, channels(), "nothing on stage moved")
        assertEquals(acts.a1, client.activeCueOf(acts.act1), "Act 1 keeps the stage")
        assertNull(client.activeCueOf(acts.act2), "Act 2 is not fired")
        assertEquals(q8, manager.runState.getStandbyEntryId(acts.act2), "Q8 is next")
        assertEquals(setOf(acts.act1), manager.heldUntilPlayheadGo())

        // The show's GO on a stopped playhead stack, as the client sends it.
        assertEquals(HttpStatusCode.OK, client.send("/cue-stacks/${acts.act2}/activate").status)
        assertEquals(acts.b8, client.activeCueOf(acts.act2), "GO lands Q8")
        assertNull(client.activeCueOf(acts.act1), "and lets Act 1 go")
        assertFalse(state.show.fxEngine.cueLayer.hasAssignments(acts.a1))
        assertEquals(120, dimmer())
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }

    @Test
    fun `the GO after a STANDBY takes the held stack out over the incoming cue's fade`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        transaction(state.database) { DaoCue[acts.b8].fadeDuration = Duration.ofMillis(1_000) }
        client.send("/show/go-to", """{"stackId":${acts.act2},"entryId":${state.entryIdOf(acts.b8)},"mode":"STANDBY"}""")

        assertEquals(HttpStatusCode.OK, client.send("/cue-stacks/${acts.act2}/activate").status)
        assertNull(client.activeCueOf(acts.act1), "Act 1 reads stopped at once")
        assertTrue(manager.isReleasing(acts.act1), "and goes out over Q8's 1 s, not at once")
        assertTrue(state.show.fxEngine.cueLayer.hasAssignments(acts.a1))
        runBlocking {
            val deadline = System.currentTimeMillis() + 5_000
            while (manager.isReleasing(acts.act1) && System.currentTimeMillis() < deadline) delay(10)
        }
        assertFalse(manager.isReleasing(acts.act1))
        assertFalse(state.show.fxEngine.cueLayer.hasAssignments(acts.a1))
        assertEquals(120, dimmer())
    }

    @Test
    fun `FIRE goes to the named cue at once and lets the old stack go`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()

        val resp = client.send("/show/go-to", """{"stackId":${acts.act2},"entryId":${state.entryIdOf(acts.b8)},"mode":"FIRE"}""")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        assertEquals(acts.act2, playhead())
        assertEquals(acts.b8, client.activeCueOf(acts.act2))
        assertNull(client.activeCueOf(acts.act1))
        assertEquals(120, dimmer())
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }

    @Test
    fun `no entry stands by on the stack without the blip, and its GO starts at its first cue`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        val before = channels()

        val resp = client.send("/show/go-to", """{"stackId":${acts.act2},"mode":"STANDBY"}""")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        assertEquals(acts.act2, playhead())
        assertEquals(before, channels(), "Act 2's first cue never fired")
        assertEquals(acts.a1, client.activeCueOf(acts.act1))
        assertNull(client.activeCueOf(acts.act2))

        client.send("/cue-stacks/${acts.act2}/activate")
        assertEquals(acts.b1, client.activeCueOf(acts.act2))
        assertNull(client.activeCueOf(acts.act1))
        assertEquals(50, dimmer())
    }

    @Test
    fun `a second stand-by keeps the stack on stage held, and the show's stop stops it too`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        val act3 = client.createStack("Act 3", ""","releaseTimeMs":0""")
        client.createCue("c1", act3, 10)

        client.send("/show/go-to", """{"stackId":${acts.act2},"mode":"STANDBY"}""")
        client.send("/show/go-to", """{"stackId":$act3,"mode":"STANDBY"}""")
        assertEquals(act3, playhead())
        assertEquals(setOf(acts.act1), manager.heldUntilPlayheadGo(), "Act 1, the stack on stage, is still the one held")
        assertEquals(200, dimmer())

        assertEquals(HttpStatusCode.OK, client.send("/show/deactivate").status)
        assertNull(client.activeCueOf(acts.act1), "the show's stop takes the held stack with it")
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }

    @Test
    fun `a follow on either stack keeps the hold, and only the operator's GO on the playhead lets it go`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        val a2 = client.createCue("a2", acts.act1, 180)

        client.send("/show/go-to", """{"stackId":${acts.act2},"mode":"STANDBY"}""")
        manager.advanceStack(state, acts.act1, AdvanceDirection.FORWARD, operator = false)
        assertEquals(a2, client.activeCueOf(acts.act1))
        assertEquals(setOf(acts.act1), manager.heldUntilPlayheadGo(), "Act 1's own follow keeps it held")

        manager.activateEntry(state, acts.act2, state.entryIdOf(acts.b1), operator = false)
        assertEquals(setOf(acts.act1), manager.heldUntilPlayheadGo(), "a follow or re-GO on the playhead is not its GO")
        assertEquals(a2, client.activeCueOf(acts.act1))

        manager.go(state, acts.act2)
        assertEquals(acts.b8, client.activeCueOf(acts.act2))
        assertNull(client.activeCueOf(acts.act1))
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }

    @Test
    fun `a GO that lands nothing new on the playhead still lets the held stack go`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        client.send("/show/go-to", """{"stackId":${acts.act2},"entryId":${state.entryIdOf(acts.b8)},"mode":"FIRE"}""")
        assertEquals(HttpStatusCode.OK, client.send("/cue-stacks/${acts.act1}/activate").status)
        transaction(state.database) { DaoProject[projectId].activeStackId = acts.act1 }

        client.send("/show/go-to", """{"stackId":${acts.act2},"mode":"STANDBY"}""")
        assertEquals(setOf(acts.act1), manager.heldUntilPlayheadGo())
        manager.go(state, acts.act2)
        assertEquals(acts.b8, client.activeCueOf(acts.act2), "Q8 is the last cue: the GO stays on it")
        assertNull(client.activeCueOf(acts.act1))
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }

    @Test
    fun `a same-project reload carries the hold`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        client.send("/show/go-to", """{"stackId":${acts.act2},"entryId":${state.entryIdOf(acts.b8)},"mode":"STANDBY"}""")

        runBlocking { state.projectManager.switchProject(projectId, reload = true) }
        assertEquals(acts.a1, manager.getActiveCueId(acts.act1))
        assertEquals(setOf(acts.act1), manager.heldUntilPlayheadGo())

        manager.go(state, acts.act2)
        assertEquals(acts.b8, manager.getActiveCueId(acts.act2))
        assertNull(manager.getActiveCueId(acts.act1))
    }

    @Test
    fun `deleting the playhead's stack stops the held stack`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        client.send("/show/go-to", """{"stackId":${acts.act2},"mode":"STANDBY"}""")

        val resp = client.delete("$base/cue-stacks/${acts.act2}")
        assertTrue(resp.status.isSuccess(), resp.bodyAsText())
        assertNull(playhead())
        assertNull(client.activeCueOf(acts.act1))
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }

    @Test
    fun `the show's stop reaches a held stack when the playhead is gone`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        client.send("/show/go-to", """{"stackId":${acts.act2},"mode":"STANDBY"}""")
        transaction(state.database) { DaoProject[projectId].activeStackId = null }

        assertEquals(HttpStatusCode.OK, client.send("/show/deactivate").status)
        assertNull(client.activeCueOf(acts.act1))
        assertEquals(HttpStatusCode.NotFound, client.send("/show/deactivate").status)
    }

    @Test
    fun `back onto the stack on stage holds nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()

        client.send("/show/go-to", """{"stackId":${acts.act2},"mode":"STANDBY"}""")
        client.send("/show/go-to", """{"stackId":${acts.act1},"mode":"STANDBY"}""")
        assertEquals(acts.act1, playhead())
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
        assertEquals(acts.a1, client.activeCueOf(acts.act1))
    }

    @Test
    fun `an entry of another stack is 404, and a busk stack is refused, with the playhead left alone`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs()
        val song = client.createStack("Song", ""","inRunningOrder":false""")
        client.createCue("s1", song, 90)

        val wrong = client.send("/show/go-to", """{"stackId":${acts.act2},"entryId":${state.entryIdOf(acts.a1)},"mode":"STANDBY"}""")
        assertEquals(HttpStatusCode.NotFound, wrong.status)
        assertEquals(CODE_CUE_NOT_IN_STACK, wrong.code())
        assertEquals(acts.act1, playhead())

        val busk = client.send("/show/go-to", """{"stackId":$song,"mode":"STANDBY"}""")
        assertEquals(HttpStatusCode.Conflict, busk.status)
        assertEquals(CODE_CUE_STACK_NOT_IN_SHOW, busk.code())
        assertEquals(acts.act1, playhead())
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }
}
