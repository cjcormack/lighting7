package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.models.CODE_CUE_STACK_INVALID
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStackEntry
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
 * *After the last cue: Continue*: past the last cue of the playhead's stack, a follow or a GO crosses
 * into the next stack in the running order as the show's boundary GO does, and the setting's refusals.
 */
class ShowContinueTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"
    private val manager get() = state.show.cueStackManager

    private suspend fun HttpClient.send(method: String, path: String, body: String = "{}"): HttpResponse {
        val build: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        return when (method) {
            "POST" -> post("$base$path", build)
            "PUT" -> put("$base$path", build)
            else -> error(method)
        }
    }

    private suspend fun HttpClient.createStack(name: String, extra: String = ""): CueStackDetails {
        val resp = send("POST", "/cue-stacks", """{"name":"$name"$extra}""")
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private suspend fun HttpClient.createCue(name: String, stackId: Int): Int {
        val resp = send("POST", "/cues", """{"name":"$name","cueStackId":$stackId}""")
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        val id = resp.body<CueDetails>().id
        transaction(state.database) {
            DaoCueAttributeAssignment.new {
                cue = DaoCue[id]
                targetType = "fixture"; targetKey = "hex-1"; attribute = "dimmer"; value = "200"; sortOrder = 0
            }
        }
        return id
    }

    private suspend fun HttpResponse.code(): String? =
        Json.parseToJsonElement(bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content

    private fun playhead(): Int? = transaction(state.database) { DaoProject[projectId].activeStackId }

    private fun follow(cueId: Int, delayMs: Long) = transaction(state.database) {
        DaoCueStackEntry[state.entryIdOf(cueId)].apply {
            autoAdvance = true
            autoAdvanceDelay = Duration.ofMillis(delayMs)
        }
    }

    private fun awaitUntil(what: String, timeoutMs: Long = 8_000, check: () -> Boolean) = runBlocking {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("timed out waiting for $what")
            delay(10)
        }
    }

    @Test
    fun `a follow off the last cue of a stack set to Continue crosses into the next stack`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val act1 = client.createStack("Act 1", ""","continueAtEnd":true""")
        assertTrue(act1.continueAtEnd)
        val act2 = client.createStack("Act 2").id
        val a1 = client.createCue("a1", act1.id)
        val b1 = client.createCue("b1", act2)
        client.createCue("b2", act2)
        follow(a1, 50)

        assertEquals(HttpStatusCode.OK, client.send("POST", "/show/activate").status)
        awaitUntil("the follow to cross into Act 2") { playhead() == act2 && manager.getActiveCueId(act2) == b1 }
        awaitUntil("Act 1 to be let go once Act 2 is on") { !manager.isStackActive(act1.id) }
    }

    @Test
    fun `a GO past the last cue of the playhead's stack set to Continue crosses, and on the last stack stays`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val act1 = client.createStack("Act 1", ""","continueAtEnd":true""").id
        val act2 = client.createStack("Act 2", ""","continueAtEnd":true""").id
        client.createCue("a1", act1)
        val b1 = client.createCue("b1", act2)
        client.send("POST", "/show/activate")
        assertEquals(act1, playhead())

        val go = client.send("POST", "/cue-stacks/$act1/advance", """{"direction":"FORWARD"}""")
        assertEquals(HttpStatusCode.OK, go.status, go.bodyAsText())
        assertEquals(act2, playhead())
        assertEquals(b1, manager.getActiveCueId(act2))
        awaitUntil("Act 1 to be let go") { !manager.isStackActive(act1) }

        client.send("POST", "/cue-stacks/$act2/advance", """{"direction":"FORWARD"}""")
        assertEquals(act2, playhead(), "the last stack in the running order has no stack to cross into")
        assertEquals(b1, manager.getActiveCueId(act2))
    }

    @Test
    fun `a GO that cannot start the next stack is refused and leaves the stack and the playhead as they were`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val act1 = client.createStack("Act 1", ""","continueAtEnd":true""").id
        client.createStack("Act 2")
        val a1 = client.createCue("a1", act1)
        client.send("POST", "/show/activate")

        val go = client.send("POST", "/cue-stacks/$act1/advance", """{"direction":"FORWARD"}""")
        assertEquals(HttpStatusCode.BadRequest, go.status, go.bodyAsText())
        assertEquals(act1, playhead())
        assertTrue(manager.isStackActive(act1))
        assertEquals(a1, manager.getActiveCueId(act1))
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }

    @Test
    fun `a follow that crosses lets the stack it left go, and the next stack's own follow runs on`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val act1 = client.createStack("Act 1", ""","continueAtEnd":true,"releaseTimeMs":0""").id
        val act2 = client.createStack("Act 2").id
        val a1 = client.createCue("a1", act1)
        val a2 = client.createCue("a2", act1)
        val b1 = client.createCue("b1", act2)
        val b2 = client.createCue("b2", act2)
        follow(a1, 20)
        follow(a2, 20)
        follow(b1, 20)

        client.send("POST", "/show/activate")
        awaitUntil("the follows to run through into Act 2") { manager.getActiveCueId(act2) == b2 }
        assertEquals(act2, playhead())
        assertFalse(manager.isStackActive(act1))
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
    }

    @Test
    fun `a surface GO past the last cue crosses, on the stack's own GO and on the show's`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val act1 = client.createStack("Act 1", ""","continueAtEnd":true""")
        val act2 = client.createStack("Act 2", ""","continueAtEnd":true""").id
        val act3 = client.createStack("Act 3").id
        client.createCue("a1", act1.id)
        val b1 = client.createCue("b1", act2)
        val c1 = client.createCue("c1", act3)
        val surface = DefaultSurfaceActions(state)
        client.send("POST", "/show/activate")

        assertEquals(ActionOutcome.DONE, surface.cueStackGo(java.util.UUID.fromString(act1.uuid!!)))
        assertEquals(act2, playhead())
        assertEquals(b1, manager.getActiveCueId(act2))

        assertEquals(ActionOutcome.DONE, surface.showGo())
        assertEquals(act3, playhead())
        assertEquals(c1, manager.getActiveCueId(act3))
    }

    @Test
    fun `a stack set to Continue that is not the playhead's stays at its end`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val act1 = client.createStack("Act 1", ""","continueAtEnd":true""").id
        val act2 = client.createStack("Act 2").id
        val a1 = client.createCue("a1", act1)
        client.createCue("b1", act2)
        client.send("POST", "/cue-stacks/$act1/activate", """{}""")
        assertNull(playhead())

        client.send("POST", "/cue-stacks/$act1/advance", """{"direction":"FORWARD"}""")
        assertEquals(a1, manager.getActiveCueId(act1))
        assertFalse(manager.isStackActive(act2))
    }

    @Test
    fun `Continue is refused beside Loop or Release and on a busk stack, and a busk stack clears it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()

        for (extra in listOf(""","loop":true""", ""","releaseAtEnd":true""", ""","inRunningOrder":false""")) {
            val resp = client.send("POST", "/cue-stacks", """{"name":"X","continueAtEnd":true$extra}""")
            assertEquals(HttpStatusCode.BadRequest, resp.status, extra)
            assertEquals(CODE_CUE_STACK_INVALID, resp.code())
        }

        val id = client.createStack("Act 1", ""","continueAtEnd":true""").id
        val renamed = client.send("PUT", "/cue-stacks/$id", """{"name":"Act One"}""").body<CueStackDetails>()
        assertTrue(renamed.continueAtEnd, "a PUT that names none keeps it")
        val release = client.send("PUT", "/cue-stacks/$id", """{"name":"Act One","releaseAtEnd":true}""")
        assertEquals(HttpStatusCode.BadRequest, release.status, "judged on the merged result")
        val busk = client.send("PUT", "/cue-stacks/$id", """{"name":"Act One","inRunningOrder":false}""").body<CueStackDetails>()
        assertFalse(busk.continueAtEnd, "a busk stack never continues")
        assertTrue(busk.releaseAtEnd)
    }
}
