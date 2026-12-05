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
import uk.me.cormack.lighting7.show.CheckNudge
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.programmerChannel
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Check's REST doors (phone-views plan §3): start, step, settings, marks, jump, end, reset, and what each refuses. */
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
    fun `the state carries the pad for a fixture that pans and tilts, and none for one that does not`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "martin-mac-250-mode-4", "mac-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-a", 40)
        val client = jsonClient()

        client.send("/start")
        val mover: CheckStateDto = client.send("/step", """{"direction":"NEXT"}""").body()
        assertEquals("mac-1", mover.current)
        val pad = assertNotNull(mover.pad)
        assertEquals(128.0, pad.tilt.locate, "tilt locates to its centre")
        assertEquals(128.0, pad.tilt.centre)
        assertEquals(0.0, pad.tilt.min)
        assertEquals(255.0, pad.tilt.max)
        assertNull(mover.nudge)

        state.show.let { it.checkManager.nudge(it.checkRig, "mac-1", CheckNudge(2.0, -1.0), pad.pan.locate, pad.tilt.locate) }
        val nudged: CheckStateDto = client.get(base).body()
        assertEquals(CheckNudgeDto(2.0, -1.0), nudged.nudge)

        val hex: CheckStateDto = client.send("/step", """{"direction":"NEXT"}""").body()
        assertEquals("hex-a", hex.current)
        assertNull(hex.pad, "a fixture with no pan and tilt has no pad")
        assertNull(hex.nudge, "and the step dropped the nudge")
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

    @Test
    fun `an order, a mark, a jump and New check through the doors`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-b", 20)
        LocateTestSupport.seedGroup(state, projectId, "front", "hex-b", "hex-a")
        val client = jsonClient()

        val started: CheckStateDto = client.send("/start", """{"order":"GROUP","group":"front"}""").body()
        assertEquals("GROUP", started.order)
        assertEquals("front", started.group)
        assertEquals(listOf("hex-b", "hex-a"), started.list)
        assertTrue(started.apart.isEmpty())

        client.send("/step", """{"direction":"NEXT"}""")
        val marked: CheckStateDto = client.send("/step", """{"direction":"NEXT","mark":"OK"}""").body()
        assertEquals("hex-a", marked.current)
        assertEquals(mapOf("hex-b" to "OK"), marked.marks)

        val unmarked: CheckStateDto = client.send("/mark", """{"key":"hex-b","mark":null}""").body()
        assertTrue(unmarked.marks.isEmpty())
        val remarked: CheckStateDto = client.send("/mark", """{"key":"hex-a","mark":"OK"}""").body()
        assertEquals(mapOf("hex-a" to "OK"), remarked.marks)

        val jumped: CheckStateDto = client.send("/go-to", """{"key":"hex-b"}""").body()
        assertEquals("hex-b", jumped.current)
        assertEquals(255u.toUByte(), programmerChannel(state, 0, 20))

        val reordered: CheckStateDto = client.send("", """{"order":"ADDRESS"}""", put = true).body()
        assertEquals("ADDRESS", reordered.order)
        assertNull(reordered.group)
        assertEquals(listOf("hex-a", "hex-b"), reordered.list)
        assertEquals("hex-b", reordered.current, "kept where the new list has it")

        val noGroup = client.send("", """{"order":"GROUP"}""", put = true)
        assertEquals(HttpStatusCode.BadRequest, noGroup.status)
        assertTrue("CHECK_GROUP_REQUIRED" in noGroup.bodyAsText())
        val unknown = client.send("", """{"order":"GROUP","group":"nope"}""", put = true)
        assertEquals(HttpStatusCode.NotFound, unknown.status)
        assertTrue("CHECK_GROUP_UNKNOWN" in unknown.bodyAsText())
        val loneGroup = client.send("", """{"group":"front","alone":false}""", put = true)
        assertEquals(HttpStatusCode.BadRequest, loneGroup.status)
        assertTrue("CHECK_GROUP_WITHOUT_ORDER" in loneGroup.bodyAsText())
        val both: CheckStateDto = client.send("", """{"order":"GROUP","group":"front","alone":false}""", put = true).body()
        assertEquals(listOf("hex-b", "hex-a"), both.list)
        assertFalse(both.alone)
        val missing = client.send("/go-to", """{"key":"no-such"}""")
        assertEquals(HttpStatusCode.NotFound, missing.status)

        val reset: CheckStateDto = client.send("/reset").body()
        assertFalse(reset.active)
        assertTrue(reset.list.isEmpty() && reset.marks.isEmpty())
        assertNull(programmerChannel(state, 0, 20))
    }
}
