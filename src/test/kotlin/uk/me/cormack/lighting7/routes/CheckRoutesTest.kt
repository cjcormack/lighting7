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
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.programmerChannel
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Check's REST doors (phone-views plan §3): start, step, settings, end, and what each refuses. */
class CheckRoutesTest : RouteIntegrationTest() {
    private val base get() = "/api/rest/projects/$projectId/check"

    private suspend fun HttpClient.send(path: String, body: String = "{}", put: Boolean = false): HttpResponse {
        val url = "$base$path"
        return if (put) {
            put(url) { contentType(ContentType.Application.Json); setBody(body) }
        } else {
            post(url) { contentType(ContentType.Application.Json); setBody(body) }
        }
    }

    @Test
    fun `start, step, Alone and End through the doors`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-b", 20)
        val client = jsonClient()

        val idle: CheckStateDto = client.get(base).body()
        assertFalse(idle.active)

        val started: CheckStateDto = client.send("/start").body()
        assertTrue(started.active)
        assertEquals(listOf("hex-a", "hex-b"), started.list, "By bar: no riggings, so patch order")
        assertNull(started.current)
        assertEquals("Desk", started.startedBy, "a desk with no accounts starts as the desk")
        assertEquals(255, started.level)
        assertTrue(started.alone)

        val stepped: CheckStateDto = client.send("/step", """{"direction":"NEXT"}""").body()
        assertEquals("hex-a", stepped.current)
        assertEquals(255u.toUByte(), programmerChannel(state, 0, 1))
        assertEquals(0u.toUByte(), programmerChannel(state, 0, 20))

        val alone: CheckStateDto = client.send("", """{"alone":false}""", put = true).body()
        assertFalse(alone.alone)
        assertNull(programmerChannel(state, 0, 20))

        val ended: CheckStateDto = client.send("/end").body()
        assertFalse(ended.active)
        assertEquals("hex-a", ended.current, "the place is kept for the next start")
        assertNull(programmerChannel(state, 0, 1))
    }

    @Test
    fun `a step with no check, a start under Blind and another project are refused`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        val client = jsonClient()

        val noCheck = client.send("/step", """{"direction":"NEXT"}""")
        assertEquals(HttpStatusCode.Conflict, noCheck.status)
        assertTrue("CHECK_NOT_STARTED" in noCheck.bodyAsText())

        setProgrammerBlind(state, true)
        val blind = client.send("/start")
        assertEquals(HttpStatusCode.Conflict, blind.status)
        assertTrue("CHECK_BLIND" in blind.bodyAsText())
        setProgrammerBlind(state, false)

        val missing = client.send("/start", """{"at":"no-such"}""")
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertTrue("CHECK_NOT_IN_LIST" in missing.bodyAsText())

        val other = transaction(state.database) { DaoProject.new { name = "Other" }.id.value }
        val elsewhere = client.post("/api/rest/projects/$other/check/start") {
            contentType(ContentType.Application.Json); setBody("{}")
        }
        assertEquals(HttpStatusCode.Conflict, elsewhere.status)
        assertFalse(state.show.checkManager.state.value.active)
    }
}
