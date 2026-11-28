package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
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
import uk.me.cormack.lighting7.history.HistoryEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoPromptBook
import uk.me.cormack.lighting7.models.DaoPromptBookBookmark
import uk.me.cormack.lighting7.plugins.HISTORY_ENTRY_HEADER
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Bookmark CRUD, the whole-outline write and their show-history entries. */
class PromptBookBookmarkRoutesTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId/prompt-book"

    private fun book(pages: Int = 10) = transaction(state.database) {
        DaoPromptBook.new {
            project = DaoProject[projectId]
            scriptHash = "c".repeat(64)
            pageCount = pages
        }.id.value
    }

    private suspend fun HttpClient.write(method: String, path: String, body: Any? = null): HttpResponse {
        val url = "$base$path"
        return when (method) {
            "POST" -> post(url) { contentType(ContentType.Application.Json); setBody(body) }
            "PUT" -> put(url) { contentType(ContentType.Application.Json); setBody(body) }
            "DELETE" -> delete(url)
            else -> error(method)
        }
    }

    private suspend fun HttpClient.undo(entry: HistoryEntry): HttpResponse =
        post("/api/rest/projects/$projectId/history/undo") {
            contentType(ContentType.Application.Json)
            setBody("""{"entryId":"${entry.id}"}""")
        }

    private fun entryOf(answer: HttpResponse): HistoryEntry =
        state.history.entries(projectId).single { answer.headers[HISTORY_ENTRY_HEADER] in it.requestIds }

    private fun titles(): List<String> = transaction(state.database) { DaoPromptBookBookmark.all().map { it.title } }

    @Test
    fun `bookmarks are added, changed and deleted, each checked like an anchor's place`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        assertEquals(HttpStatusCode.NotFound, client.write("POST", "/bookmarks", BookmarkRequest("ACT", "Act One", page = 0, y = 0.1)).status)
        book()

        val second = client.write("POST", "/bookmarks", BookmarkRequest("scene", "  The Kitchen ", label = " I.2 ", page = 4, y = 0.5))
        assertEquals(HttpStatusCode.Created, second.status, second.bodyAsText())
        val kitchen = second.body<PromptBookBookmarkDto>()
        assertEquals(PromptBookBookmarkDto(kitchen.id, "SCENE", "The Kitchen", "I.2", 4, 0.5), kitchen, "trimmed, the kind upper-cased")
        val act = client.write("POST", "/bookmarks", BookmarkRequest("ACT", "Act One", label = "", page = 0, y = 0.1)).body<PromptBookBookmarkDto>()
        assertNull(act.label, "an empty label is none")
        assertEquals(listOf("Act One", "The Kitchen"), client.get(base).body<PromptBookDetails>().bookmarks.map { it.title }, "in script order")

        for (bad in listOf(
            BookmarkRequest("CHAPTER", "x", page = 0, y = 0.1),
            BookmarkRequest("ACT", "  ", page = 0, y = 0.1),
            BookmarkRequest("ACT", "x", page = 10, y = 0.1),
            BookmarkRequest("ACT", "x", page = 0, y = 1.5),
            BookmarkRequest("ACT", "x".repeat(201), page = 0, y = 0.1),
        )) {
            assertEquals(HttpStatusCode.BadRequest, client.write("POST", "/bookmarks", bad).status, bad.toString())
        }

        val moved = client.write("PUT", "/bookmarks/${kitchen.id}", BookmarkRequest("SCENE", "The Kitchen", label = "I.2", page = 5, y = 0.2))
        assertEquals(HttpStatusCode.OK, moved.status, moved.bodyAsText())
        assertEquals(5, moved.body<PromptBookBookmarkDto>().page)
        assertEquals(HttpStatusCode.NotFound, client.write("PUT", "/bookmarks/9999", BookmarkRequest("ACT", "x", page = 0, y = 0.1)).status)
        assertEquals(HttpStatusCode.BadRequest, client.write("PUT", "/bookmarks/${kitchen.id}", BookmarkRequest("SCENE", "x", page = 0, y = -0.1)).status)

        assertEquals(HttpStatusCode.NoContent, client.write("DELETE", "/bookmarks/${kitchen.id}").status)
        assertEquals(HttpStatusCode.NotFound, client.write("DELETE", "/bookmarks/${kitchen.id}").status)
        assertEquals(listOf("Act One"), titles())
    }

    @Test
    fun `the whole outline is one write that keeps the bookmarks it names`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val act = client.write("POST", "/bookmarks", BookmarkRequest("ACT", "Act One", page = 0, y = 0.1)).body<PromptBookBookmarkDto>()
        client.write("POST", "/bookmarks", BookmarkRequest("SCENE", "Gone", page = 1, y = 0.1))

        val answer = client.write(
            "PUT", "/bookmarks",
            ReplaceBookmarksRequest(
                listOf(
                    BookmarkRequest("ACT", "Act 1", page = 0, y = 0.05, id = act.id),
                    BookmarkRequest("NUMBER", "Overture", label = "#1", page = 0, y = 0.3),
                ),
            ),
        )
        assertEquals(HttpStatusCode.OK, answer.status, answer.bodyAsText())
        val outline = answer.body<List<PromptBookBookmarkDto>>()
        assertEquals(listOf("Act 1", "Overture"), outline.map { it.title })
        assertEquals(act.id, outline.first().id, "the named bookmark keeps its identity")
        assertEquals("Bookmarks set (2)", entryOf(answer).label)

        val refused = client.write("PUT", "/bookmarks", ReplaceBookmarksRequest(listOf(BookmarkRequest("ACT", "x", page = 0, y = 0.1, id = 9999))))
        assertEquals(HttpStatusCode.NotFound, refused.status)
        val invalid = client.write("PUT", "/bookmarks", ReplaceBookmarksRequest(listOf(BookmarkRequest("ACT", "x", page = 99, y = 0.1))))
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        assertTrue("bookmarks[0]" in invalid.bodyAsText())
        assertEquals(listOf("Act 1", "Overture"), titles().sorted(), "a refused outline writes nothing")
    }

    @Test
    fun `undoing a bookmark's add takes it away`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val added = client.write("POST", "/bookmarks", BookmarkRequest("NUMBER", "Overture", page = 0, y = 0.1))
        val entry = entryOf(added)
        assertEquals("Bookmark “Overture” added", entry.label)
        assertEquals(HttpStatusCode.OK, client.undo(entry).status)
        assertEquals(emptyList(), titles())
    }

    @Test
    fun `undoing a bookmark's move puts it back where it was`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val id = transaction(state.database) {
            DaoPromptBookBookmark.new {
                promptBook = DaoPromptBook.all().single(); kind = "SCENE"; title = "The Kitchen"; page = 2; y = 0.4
            }.id.value
        }
        val moved = client.write("PUT", "/bookmarks/$id", BookmarkRequest("SCENE", "The Kitchen", page = 3, y = 0.6))
        val entry = entryOf(moved)
        assertEquals("Bookmark “The Kitchen” moved", entry.label)
        assertEquals(HttpStatusCode.OK, client.undo(entry).status)
        transaction(state.database) {
            val back = DaoPromptBookBookmark[id]
            assertEquals(2 to 0.4, back.page to back.y)
        }
    }

    @Test
    fun `undoing a bookmark's delete brings it back with its id`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val id = transaction(state.database) {
            DaoPromptBookBookmark.new {
                promptBook = DaoPromptBook.all().single(); kind = "ACT"; title = "Act Two"; label = "II"; page = 6; y = 0.0
            }.id.value
        }
        val deleted = client.write("DELETE", "/bookmarks/$id")
        val entry = entryOf(deleted)
        assertEquals("Bookmark “Act Two” deleted", entry.label)
        assertEquals(HttpStatusCode.OK, client.undo(entry).status)
        transaction(state.database) {
            val back = DaoPromptBookBookmark.findById(id)
            assertEquals("II", back?.label)
        }
    }

    @Test
    fun `a shorter script keeps each bookmark past its end on its last page`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        client.write("POST", "/bookmarks", BookmarkRequest("ACT", "Act One", page = 1, y = 0.2))
        client.write("POST", "/bookmarks", BookmarkRequest("ACT", "Act Two", page = 8, y = 0.3))
        val replaced = client.write("PUT", "", NewPromptBook(scriptHash = "d".repeat(64), pageCount = 5))
        assertEquals(HttpStatusCode.OK, replaced.status, replaced.bodyAsText())
        val pages = transaction(state.database) { DaoPromptBookBookmark.all().associate { it.title to (it.page to it.y) } }
        assertEquals(mapOf("Act One" to (1 to 0.2), "Act Two" to (4 to 0.3)), pages)
    }
}
