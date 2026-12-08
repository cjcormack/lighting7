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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntries
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.ShowPhase
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.plugins.ShowTimeStateOutMessage
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.inStack
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Show time over REST: the clock with its act boundaries, and the
 * panel's writes. With no prompt book each stack is an act, which is all these need.
 */
class ShowTimeRoutesTest : RouteIntegrationTest() {
    private val base get() = "/api/rest/projects/$projectId"
    private var stackA = 0
    private var stackB = 0
    private val entries = mutableListOf<Int>()

    @Before
    fun seedStacks() {
        transaction(state.database) {
            val project = DaoProject[projectId]
            fun stack(name: String, sort: Int) = DaoCueStack.new {
                this.project = project; this.name = name; type = CueStackType.STACK.name; sortOrder = sort
            }
            val a = stack("Act One", 0)
            val b = stack("Act Two", 1)
            stackA = a.id.value; stackB = b.id.value
            for ((stack, n) in listOf(a to "1", a to "2", b to "10", b to "11")) {
                DaoCue.new { this.project = project; name = "Q$n" }.inStack(stack, cueNumber = n)
            }
            entries += listOf(a, b).flatMap { s -> DaoCueStackEntry.find { DaoCueStackEntries.stack eq s.id }.sortedBy { it.ordinal }.map { it.id.value } }
        }
        state.show.fixtures.cueStackListChanged()
    }

    private suspend fun HttpClient.send(path: String, body: String = "{}", put: Boolean = false): HttpResponse {
        val block: io.ktor.client.request.HttpRequestBuilder.() -> Unit = { contentType(ContentType.Application.Json); setBody(body) }
        return if (put) put("$base$path", block) else post("$base$path", block)
    }

    private suspend fun HttpResponse.code(): String? = Json.parseToJsonElement(bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content

    @Test
    fun `GET show-time sends the stopped clock, each stack's act start and Down`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val details = client.get("$base/show-time").also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body<ShowTimeDetails>()
        assertNull(details.clock.phase)
        assertEquals(projectId, details.clock.projectId)
        assertEquals(
            listOf(ShowTimeActBoundary(stackA, entries[0], "Act One"), ShowTimeActBoundary(stackB, entries[2], "Act Two")),
            details.acts,
        )
        assertEquals(ShowTimeEntryRef(stackB, entries[3]), details.down)
    }

    @Test
    fun `the writes refuse a show that has not started`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.send("/show-time/start-act").let {
            assertEquals(HttpStatusCode.Conflict, it.status)
            assertEquals(SHOW_TIME_NO_ACT, it.code())
        }
        client.send("/show-time/recording", """{"recorded":false}""", put = true).let {
            assertEquals(HttpStatusCode.Conflict, it.status)
            assertEquals(SHOW_TIME_NO_RUN, it.code())
        }
        client.send("/show-time/recording", """{"recorded":"maybe"}""", put = true).let {
            assertEquals(HttpStatusCode.BadRequest, it.status)
            assertEquals(SHOW_TIME_INVALID, it.code())
        }
    }

    @Test
    fun `start-act, recording and new-run answer the clock as it now stands`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        assertEquals(HttpStatusCode.OK, client.send("/show/activate").status)
        state.show.showRunRecorder.flush()
        assertEquals("Act One", client.get("$base/show-time").body<ShowTimeDetails>().clock.actLabel, "with no book, the first GO is an act's")

        client.send("/show-time/start-act").let {
            assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText())
            val clock = it.body<ShowTimeStateOutMessage>()
            assertEquals(ShowPhase.ACT, clock.phase)
            assertEquals("Act Two", clock.actLabel)
        }
        client.send("/show-time/start-act").let { assertEquals(SHOW_TIME_NO_ACT, it.code(), "no act after the last") }

        client.send("/show-time/recording", """{"recorded":false}""", put = true).let {
            assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText())
            val clock = it.body<ShowTimeStateOutMessage>()
            assertFalse(clock.recorded)
            assertNull(clock.runId)
        }
        assertTrue(transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.empty() })

        client.send("/show-time/recording", """{"recorded":true,"kind":"DRESS"}""", put = true).let {
            val clock = it.body<ShowTimeStateOutMessage>()
            assertTrue(clock.recorded)
            assertEquals(ShowRunKind.DRESS, clock.kind)
            val run = transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.single() }
            assertEquals(run.uuid.toString(), clock.runId)
            assertEquals(ShowRunKind.DRESS, run.kind)
        }

        client.send("/show-time/new-run").let {
            assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText())
            assertNull(it.body<ShowTimeStateOutMessage>().phase, "a fresh run has no phase until the next GO")
        }
        assertEquals(2, transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.count() })
    }
}
