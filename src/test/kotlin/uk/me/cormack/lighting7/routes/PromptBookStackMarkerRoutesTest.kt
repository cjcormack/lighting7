package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.plugins.HISTORY_ENTRY_HEADER
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** *Add as stack marker* (prompt-book navigation plan D4): where the marker goes, and why it is never doubled. */
class PromptBookStackMarkerRoutesTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun stack(name: String, sort: Int, inRunningOrder: Boolean = true): Int = transaction(state.database) {
        DaoCueStack.new {
            project = DaoProject[projectId]
            this.name = name; loop = false
            type = CueStackType.STACK.name; sortOrder = sort
            this.inRunningOrder = inRunningOrder
        }.id.value
    }

    /** A cue entry at the end of [stackId], anchored at ([page], [y]) when [page] is given. */
    private fun entry(stackId: Int, name: String, page: Int? = null, y: Double = 0.0): Int = transaction(state.database) {
        val stack = DaoCueStack[stackId]
        val cue = DaoCue.new { project = DaoProject[projectId]; this.name = name }
        val existing = entriesOf(stack)
        val entry = DaoCueStackEntry.new {
            this.stack = stack; this.cue = cue
            kind = CueStackEntryKind.CUE.name; ordinal = 0.0
        }
        writeEntryOrder(existing + entry, fresh = listOf(entry))
        if (page != null) {
            DaoPromptBookAnchor.new {
                promptBook = DaoPromptBook.all().single(); this.entry = entry
                region = listOf(PromptBookRectDto(page = page, x = 0.1, y = y, w = 0.5, h = 0.02))
            }
        }
        entry.id.value
    }

    private fun book() = transaction(state.database) {
        DaoPromptBook.new { project = DaoProject[projectId]; scriptHash = "c".repeat(64); pageCount = 10 }
    }

    private fun bookmark(kind: String, title: String, page: Int, y: Double): Int = transaction(state.database) {
        DaoPromptBookBookmark.new {
            promptBook = DaoPromptBook.all().single(); this.kind = kind; this.title = title; this.page = page; this.y = y
        }.id.value
    }

    /** [stackId]'s list as names, a marker in brackets. */
    private suspend fun HttpClient.list(stackId: Int): List<String> =
        get("$base/cue-stacks/$stackId").body<CueStackDetails>().cues.map { if (it.id == null) "[${it.name}]" else it.name }

    private suspend fun HttpClient.marker(bookmarkId: Int, stackId: Int? = null): HttpResponse =
        post("$base/prompt-book/bookmarks/$bookmarkId/marker") {
            contentType(ContentType.Application.Json)
            setBody(BookmarkMarkerRequest(stackId))
        }

    private suspend fun HttpClient.markers(ids: List<Int>, stackId: Int? = null): HttpResponse =
        post("$base/prompt-book/bookmarks/markers") {
            contentType(ContentType.Application.Json)
            setBody(BookmarkMarkersRequest(ids, stackId))
        }

    @Test
    fun `the marker goes before the first cue anchored after the bookmark, once`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val one = stack("Act One", 0)
        val two = stack("Act Two", 1)
        entry(one, "Q1", page = 0, y = 0.2)
        entry(one, "Q2", page = 3, y = 0.5)
        val q3 = entry(two, "Q3", page = 5, y = 0.1)
        entry(two, "Q4", page = 6, y = 0.4)
        val kitchen = bookmark("SCENE", "The Kitchen", page = 4, y = 0.9)

        val added = client.marker(kitchen)
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        val dto = added.body<BookmarkMarkerDto>()
        assertEquals(two to q3, dto.stackId to dto.beforeEntryId, "the cue after it is in the second stack")
        assertEquals(listOf("[The Kitchen]", "Q3", "Q4"), client.list(two))
        assertEquals(listOf("Q1", "Q2"), client.list(one))
        val entry = state.history.entries(projectId).single { added.headers[HISTORY_ENTRY_HEADER] in it.requestIds }
        assertEquals("Stack marker “The Kitchen” added", entry.label)

        transaction(state.database) { DaoCueStackEntry[dto.markerEntryId].label = "  the kitchen " }
        val again = client.marker(kitchen)
        assertEquals(HttpStatusCode.OK, again.status, again.bodyAsText())
        assertEquals(dto.markerEntryId, again.body<BookmarkMarkerDto>().markerEntryId, "the marker already there is answered")
        assertEquals(3, client.list(two).size, "nothing added")

        val undo = client.post("$base/history/undo") {
            contentType(ContentType.Application.Json)
            setBody("""{"entryId":"${entry.id}"}""")
        }
        assertEquals(HttpStatusCode.OK, undo.status, undo.bodyAsText())
        assertEquals(listOf("Q3", "Q4"), client.list(two), "⌘Z takes the marker back")
    }

    @Test
    fun `a stack named takes its own first cue after the bookmark`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val main = stack("Main", 0)
        val busk = stack("Busk", 1, inRunningOrder = false)
        entry(busk, "B1", page = 2, y = 0.1)
        entry(main, "Q1", page = 2, y = 0.5)
        val act = bookmark("ACT", "Act 2", page = 2, y = 0.0)

        assertEquals(HttpStatusCode.Created, client.marker(act).status)
        assertEquals(listOf("[Act 2]", "Q1"), client.list(main), "a busk stack is out of the running order, so not searched unnamed")
        assertEquals(HttpStatusCode.Created, client.marker(act, stackId = busk).status)
        assertEquals(listOf("[Act 2]", "B1"), client.list(busk))
        assertEquals(HttpStatusCode.BadRequest, client.marker(act, stackId = 9999).status)
    }

    @Test
    fun `with no cue anchored after it the bookmark is refused`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val main = stack("Main", 0)
        entry(main, "Q1", page = 1, y = 0.5)
        entry(main, "Q2")
        val finale = bookmark("NUMBER", "Finale", page = 8, y = 0.0)
        val refused = client.marker(finale)
        assertEquals(HttpStatusCode.Conflict, refused.status)
        assertTrue("Finale" in refused.bodyAsText())
        assertEquals(listOf("Q1", "Q2"), client.list(main))
        assertEquals(HttpStatusCode.NotFound, client.marker(9999).status)
    }

    @Test
    fun `a follower is never the cue, its anchor being inactive`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val main = stack("Main", 0)
        val head = entry(main, "Q1", page = 1, y = 0.1)
        entry(main, "Q1.5", page = 2, y = 0.5)
        entry(main, "Q2", page = 3, y = 0.1)
        transaction(state.database) {
            DaoCueStackEntry[head].autoAdvance = true
            DaoCueStackEntry[head].autoAdvanceDelay = java.time.Duration.ofSeconds(1)
        }
        val scene = bookmark("SCENE", "Scene 2", page = 2, y = 0.0)
        assertEquals(HttpStatusCode.Created, client.marker(scene).status)
        assertEquals(listOf("Q1", "Q1.5", "[Scene 2]", "Q2"), client.list(main))
    }

    @Test
    fun `several in one write land in script order and a second run adds none`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        book()
        val main = stack("Main", 0)
        entry(main, "Q1", page = 0, y = 0.5)
        entry(main, "Q2", page = 4, y = 0.5)
        val scene = bookmark("SCENE", "Scene 1", page = 4, y = 0.1)
        val act = bookmark("ACT", "Act 2", page = 4, y = 0.0)
        val coda = bookmark("NUMBER", "Coda", page = 9, y = 0.0)

        val first = client.markers(listOf(scene, act, coda))
        assertEquals(HttpStatusCode.OK, first.status, first.bodyAsText())
        val answer = first.body<BookmarkMarkersResponse>()
        assertEquals(listOf("Act 2", "Scene 1"), answer.markers.map { it.title })
        assertTrue(answer.markers.all { it.added })
        assertEquals(listOf("Coda"), answer.noCueAfter.map { it.title })
        assertEquals(listOf("Q1", "[Act 2]", "[Scene 1]", "Q2"), client.list(main))

        val second = client.markers(listOf(act, scene)).body<BookmarkMarkersResponse>()
        assertTrue(second.markers.none { it.added }, "both are already among the markers before Q2")
        assertEquals(4, client.list(main).size)
        assertEquals(HttpStatusCode.BadRequest, client.markers(emptyList()).status)
    }
}
