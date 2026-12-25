package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.Test
import uk.me.cormack.lighting7.plugins.CHANGE_ID_HEADER
import uk.me.cormack.lighting7.plugins.HISTORY_ENTRY_HEADER
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What a stack or cue write answers when it is asked what it left (`?after=`), and each such write as an Undo step of its own. */
class ShowEditAnswerRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private suspend fun HttpClient.stack(name: String): Int = post("$base/cue-stacks") {
        contentType(ContentType.Application.Json)
        setBody(NewCueStack(name = name))
    }.body<CueStackDetails>().id

    private suspend fun HttpClient.cue(stackId: Int, name: String): Int = post("$base/cues") {
        contentType(ContentType.Application.Json)
        setBody(NewCue(name = name, cueStackId = stackId))
    }.body<CueDetails>().id

    private suspend fun HttpClient.patchCue(cueId: Int, body: String, query: String = "", changeId: String? = null): HttpResponse =
        patch("$base/cues/$cueId$query") {
            contentType(ContentType.Application.Json)
            changeId?.let { header(CHANGE_ID_HEADER, it) }
            setBody(body)
        }

    private suspend fun HttpClient.list(): List<CueStackDetails> = get("$base/cue-stacks").body()

    private suspend fun HttpClient.undo(entryId: String) = post("$base/history/undo") {
        contentType(ContentType.Application.Json)
        setBody("""{"entryId":"$entryId","confirm":true}""")
    }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }

    @Test
    fun `a write that does not ask is answered as it always was`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Opener")
        assertEquals("Storm", client.patchCue(q1, """{"name":"Storm"}""").body<CueDetails>().name)
        val entry = client.list().single().cues.single().entryId
        val removed = client.delete("$base/cue-stacks/$act/entries/$entry")
        assertEquals(HttpStatusCode.NoContent, removed.status)
        assertEquals("", removed.bodyAsText())
    }

    @Test
    fun `a cue's fields answer the cue in the stack asked for, and whole where it is open`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Opener")
        client.cue(act, "Other")

        val cues = assertNotNull(client.patchCue(q1, """{"name":"Storm"}""", "?after=cues&stack=$act&open=$q1").body<ShowEditAnswer>().cues)
        assertEquals(listOf("Storm"), cues.rows.map { it.name })
        assertEquals(listOf(q1), cues.cues.map { it.cue.id })

        val closed = assertNotNull(client.patchCue(q1, """{"name":"Rain"}""", "?after=cues&stack=$act").body<ShowEditAnswer>().cues)
        assertEquals(emptyList(), closed.cues)
    }

    @Test
    fun `a stack that is not the project's is answered nothing, and the write still saves`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val q1 = client.cue(client.stack("Act 1"), "Opener")
        val answer = client.patchCue(q1, """{"name":"Storm"}""", "?after=cues&stack=99999")
        assertEquals(HttpStatusCode.OK, answer.status)
        assertNull(answer.body<ShowEditAnswer>().cues)
        assertEquals("Storm", client.list().single().cues.single().name)
    }

    @Test
    fun `a write with an empty answer has a body when it asks, and names the stacks it changed alone`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack("Act 1")
        val other = client.stack("Act 2")
        client.cue(act, "Opener")
        client.cue(act, "Storm")
        val entry = client.list().first { it.id == act }.cues.first().entryId

        val answer = client.delete("$base/cue-stacks/$act/entries/$entry?after=stacks&dark=$act,$other")
        assertEquals(HttpStatusCode.OK, answer.status)
        val after = assertNotNull(answer.body<ShowEditAnswer>().stacks)
        assertEquals(client.list().filter { it.id == act }, after.changed)
        assertEquals(listOf(act, other), after.order.map { it.id })
        assertEquals(listOf(act), after.moveInDark.map { it.stackId })
    }

    @Test
    fun `two edits of one cue sent together from a backlog are undone one at a time`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Opener")

        val first = client.patchCue(q1, """{"name":"Storm"}""", "?after=cues&stack=$act", "change-0001")
        val second = client.patchCue(q1, """{"fadeDurationMs":2500}""", "?after=cues&stack=$act", "change-0002")
        val entries = listOf(first, second).map { answer ->
            state.history.entries(projectId).single { answer.headers[HISTORY_ENTRY_HEADER] in it.requestIds }.id
        }
        assertNotEquals(entries[0], entries[1])

        suspend fun row() = client.list().single().cues.single().let { it.name to it.fadeDurationMs }
        assertEquals("Storm" to 2500L, row())
        client.undo(entries[1])
        assertEquals("Storm" to null, row())
        client.undo(entries[0])
        assertEquals("Opener" to null, row())
    }

    @Test
    fun `the same edit sent again is answered with the same stacks and makes one marker`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack("Act 1")
        val answers = List(2) {
            client.post("$base/cue-stacks/$act/markers?after=stacks") {
                contentType(ContentType.Application.Json)
                header(CHANGE_ID_HEADER, "change-0001")
                setBody("""{"label":"Interval"}""")
            }
        }
        assertEquals(answers[0].bodyAsText(), answers[1].bodyAsText())
        assertEquals(listOf("Interval"), client.list().single().cues.map { it.name })
    }
}
