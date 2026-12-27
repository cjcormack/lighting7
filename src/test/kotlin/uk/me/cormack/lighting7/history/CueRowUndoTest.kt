package uk.me.cormack.lighting7.history

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.sync.RecordFolders
import uk.me.cormack.lighting7.sync.ProjectExporter
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.loginCookieHeader
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedUser
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Back-to-here over a cue's local rows: a Timeline cell turned off deletes its row, and turned on again
 * writes one with a new uuid, so one cell's edits make and delete several records, and no undo or redo
 * may leave two of them in the one place.
 */
class CueRowUndoTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private fun snapshot() =
        ProjectExporter(state).exportRecords(projectId).images.mapValues { (_, image) -> image.hash to image.rowId }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private suspend fun HttpClient.ok(path: String, body: String): HttpResponse =
        post("$base$path") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.also { assertTrue(it.status.value in 200..299, "$path: ${it.status} ${it.bodyAsText()}") }

    /** Three pairs of presses of one palette on one cell of a cue, then back to the first of them, then all of them again. */
    private fun backOverThreePairs(startsOn: Boolean) = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        LocateTestSupport.seedHex(state, projectId, "ring", 25)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val palette = client.ok(
            "/palettes",
            """{"name":"Lilac","rows":[{"targetType":"deferred","targetKey":"","attribute":"rgbColour","value":"#8f7bff"}]}""",
        ).json()
        val lilac = "pal:" + palette["uuid"]!!.jsonPrimitive.content
        val paletteId = palette["id"]!!.jsonPrimitive.int
        val stack = client.ok("/cue-stacks", """{"name":"Act 1"}""").json()["id"]!!.jsonPrimitive.int
        val rows = listOf("hex-1", "hex-2", "ring")
            .flatMap { listOf(Triple(it, "dimmer", "200"), Triple(it, "rgbColour", lilac)) }
            .filter { (key, attribute) -> startsOn || key != "ring" || attribute != "rgbColour" }
            .joinToString(",") { (key, attribute, value) ->
                """{"targetType":"fixture","targetKey":"$key","attribute":"$attribute","value":"$value"}"""
            }
        val cue = client.ok("/cues", """{"name":"Q1","cueStackId":$stack,"attributeAssignments":[$rows]}""").json()["id"]!!.jsonPrimitive.int
        val before = snapshot()

        repeat(6) { press ->
            val op = if ((press % 2 == 0) == startsOn) "layerOff" else "layerOn"
            client.ok(
                "/cue-stacks/$stack/timeline/edit",
                """{"ops":[{"op":"$op","cueId":$cue,"source":{"kind":"PALETTE","id":$paletteId},"target":{"type":"fixture","key":"ring"}}]}""",
            )
        }
        val after = snapshot().mapValues { (_, image) -> image.first }
        val sixth = state.history.entries(projectId)[5].id

        val answer = client.ok("/history/undo", """{"entryId":"$sixth","backToHere":true,"confirm":true}""").json()
        assertEquals(6, answer["undone"]!!.jsonArray.size)
        assertEquals(before, snapshot(), "the rows the cue had, and no other")

        repeat(6) { client.ok("/history/redo", "{}") }
        assertEquals(after, snapshot().mapValues { (_, image) -> image.first }, "and each press redone in turn")
    }

    @Test
    fun `back to here over a cell turned off and on again leaves its one row`() = backOverThreePairs(startsOn = true)

    @Test
    fun `back to here over a cell turned on and off again leaves no row`() = backOverThreePairs(startsOn = false)

    /** A cue of three heads, a dimmer and a Lilac colour on each, and two signed-in users. */
    private inner class Cells(val client: HttpClient, val chris: String, val sam: String, val stack: Int, val cue: Int, val palette: Int) {
        suspend fun press(op: String, head: String, cookie: String): HistoryEntry {
            send(
                "/cue-stacks/$stack/timeline/edit",
                """{"ops":[{"op":"$op","cueId":$cue,"source":{"kind":"PALETTE","id":$palette},"target":{"type":"fixture","key":"$head"}}]}""",
                cookie,
            ).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
            return state.history.entries(projectId).first()
        }

        suspend fun send(path: String, body: String, cookie: String): HttpResponse = client.post("$base$path") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Cookie, cookie)
            setBody(body)
        }

        suspend fun undo(entry: HistoryEntry, cookie: String, backToHere: Boolean = false) =
            send("/history/undo", """{"entryId":"${entry.id}","backToHere":$backToHere,"confirm":true}""", cookie)

        suspend fun redo(entry: HistoryEntry, cookie: String) =
            send("/history/redo", """{"entryId":"${entry.id}","confirm":true}""", cookie)
    }

    /** A cue with a row for each of [levels] on one cell, as an old show may hold: written before the history begins. */
    private fun oldCue(vararg levels: String): Int {
        val id = transaction(state.database) {
            val cue = DaoCue.new { project = DaoProject[projectId]; name = "Old" }
            for (level in levels) DaoCueAttributeAssignment.new {
                this.cue = cue
                targetType = "fixture"; targetKey = "ring"; attribute = "dimmer"; value = level; sortOrder = 0
            }
            cue.id.value
        }
        state.ensureHistory(projectId)
        return id
    }

    /** [oldCue] saved with a row for each of [levels], and the entry that made. */
    private suspend fun Cells.levels(old: Int, cookie: String, vararg levels: String): HistoryEntry {
        val rows = levels.joinToString(",") { """{"targetType":"fixture","targetKey":"ring","attribute":"dimmer","value":"$it"}""" }
        client.put("$base/cues/$old") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Cookie, cookie)
            setBody("""{"name":"Old","attributeAssignments":[$rows]}""")
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        return state.history.entries(projectId).first()
    }

    /** [test] on [Cells], the colour cell of [off] left empty. */
    private fun cells(off: String? = null, test: suspend Cells.() -> Unit) = testApplication {
        mountTestApp(state)
        seedUser(state, "chris")
        seedUser(state, "sam")
        for ((i, key) in HEADS.withIndex()) LocateTestSupport.seedHex(state, projectId, key, 1 + 12 * i)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val chris = client.loginCookieHeader("chris")
        val sam = client.loginCookieHeader("sam")
        suspend fun made(path: String, body: String): JsonObject = client.post("$base$path") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Cookie, chris)
            setBody(body)
        }.also { assertTrue(it.status.value in 200..299, "$path: ${it.status} ${it.bodyAsText()}") }.json()
        val palette = made(
            "/palettes",
            """{"name":"Lilac","rows":[{"targetType":"deferred","targetKey":"","attribute":"rgbColour","value":"#8f7bff"}]}""",
        )
        val lilac = "pal:" + palette["uuid"]!!.jsonPrimitive.content
        val rows = HEADS.flatMap { listOf(Triple(it, "dimmer", "200"), Triple(it, "rgbColour", lilac)) }
            .filterNot { (key, attribute) -> key == off && attribute == "rgbColour" }
            .joinToString(",") { (key, attribute, value) ->
                """{"targetType":"fixture","targetKey":"$key","attribute":"$attribute","value":"$value"}"""
            }
        val stack = made("/cue-stacks", """{"name":"Act 1"}""")["id"]!!.jsonPrimitive.int
        val cue = made("/cues", """{"name":"Q1","cueStackId":$stack,"attributeAssignments":[$rows]}""")["id"]!!.jsonPrimitive.int
        Cells(client, chris, sam, stack, cue, palette["id"]!!.jsonPrimitive.int).test()
    }

    private suspend fun assertConflict(answer: HttpResponse, vararg later: HistoryEntry) {
        assertEquals(HttpStatusCode.Conflict, answer.status, answer.bodyAsText())
        val body = answer.json()
        assertEquals("HISTORY_CONFLICT", body["code"]!!.jsonPrimitive.content)
        assertEquals(later.map { it.id }, body["later"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    private suspend fun assertPlaceTaken(answer: HttpResponse) {
        assertEquals(HttpStatusCode.Conflict, answer.status, answer.bodyAsText())
        val body = answer.json()
        assertEquals("HISTORY_UNDO_BLOCKED", body["code"]!!.jsonPrimitive.content)
        assertEquals("Something else has taken its place since", body["reason"]!!.jsonPrimitive.content)
    }

    @Test
    fun `another user's back to here over a cell turned off and on takes both, and each is redone`() = cells {
        val before = snapshot()
        val off = press("layerOff", "ring", chris)
        val on = press("layerOn", "ring", chris)
        val after = snapshot().mapValues { (_, image) -> image.first }

        assertConflict(undo(off, sam), on)
        assertEquals(after, snapshot().mapValues { (_, image) -> image.first }, "a refused undo moves nothing")

        val answer = undo(off, sam, backToHere = true)
        assertEquals(HttpStatusCode.OK, answer.status, answer.bodyAsText())
        assertEquals(before, snapshot(), "the rows the cue had, and no other")
        assertTrue(state.history.entries(projectId).filter { it.id in setOf(off.id, on.id) }.all { it.undone })

        assertConflict(redo(on, chris), off)
        assertEquals(before, snapshot(), "a refused redo moves nothing")
        for (entry in listOf(off, on)) redo(entry, chris).let { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        assertEquals(after, snapshot().mapValues { (_, image) -> image.first })
    }

    @Test
    fun `every later edit of the cell is taken, though the row one of them made has gone`() = cells {
        val before = snapshot()
        val off = press("layerOff", "ring", chris)
        val rest = listOf(press("layerOn", "ring", sam), press("layerOff", "ring", chris), press("layerOn", "ring", sam))
        assertConflict(undo(off, sam), *rest.reversed().toTypedArray())
        assertEquals(HttpStatusCode.OK, undo(off, sam, backToHere = true).status)
        assertEquals(before, snapshot())
    }

    @Test
    fun `an edit of another cell or another attribute does not collide`() = cells(off = "hex-1") {
        val off = press("layerOff", "ring", chris)
        press("layerOn", "hex-1", chris)
        send(
            "/cue-stacks/$stack/timeline/edit",
            """{"ops":[{"op":"stateSet","cueId":$cue,"target":{"type":"fixture","key":"ring"},"attribute":"dimmer","value":"90"}]}""",
            sam,
        ).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        val answer = undo(off, sam)
        assertEquals(HttpStatusCode.OK, answer.status, answer.bodyAsText())
        assertEquals(1, answer.json()["undone"]!!.jsonArray.size)
        transaction(state.database) {
            val rows = DaoCue[cue].attributeAssignments.map { it.targetKey to it.attribute }
            assertEquals(HEADS.flatMap { listOf(it to "dimmer", it to "rgbColour") }.toSet(), rows.toSet())
            assertEquals(6, rows.size)
        }
    }

    @Test
    fun `a redo into a cell someone has filled since is a conflict`() = cells(off = "ring") {
        val on = press("layerOn", "ring", chris)
        assertEquals(HttpStatusCode.OK, undo(on, chris).status)
        val again = press("layerOn", "ring", sam)
        val standing = snapshot()
        assertConflict(redo(on, chris), again)
        assertEquals(standing, snapshot())
    }

    @Test
    fun `a row no entry holds in the place is refused`() = cells {
        val old = oldCue("10", "20")
        val before = snapshot()

        val dropped = levels(old, chris, "10")
        val one = snapshot()
        assertEquals(before.size - 1, one.size)
        assertPlaceTaken(undo(dropped, sam, backToHere = true))
        assertEquals(one, snapshot())
    }

    @Test
    fun `a cue deleted with two rows of one place comes back with both`() = cells {
        val old = oldCue("10", "20")
        val before = snapshot()
        client.delete("$base/cues/$old") { header(HttpHeaders.Cookie, chris) }.also { assertTrue(it.status.value in 200..299, it.bodyAsText()) }
        val answer = undo(state.history.entries(projectId).first(), sam)
        assertEquals(HttpStatusCode.OK, answer.status, answer.bodyAsText())
        assertEquals(before, snapshot())
    }

    @Test
    fun `two rows of one place dropped in turn come back together`() = cells {
        val old = oldCue("10", "20")
        val before = snapshot()
        val first = levels(old, chris, "10")
        levels(old, chris)
        val answer = undo(first, chris, backToHere = true)
        assertEquals(HttpStatusCode.OK, answer.status, answer.bodyAsText())
        assertEquals(before, snapshot())
    }

    @Test
    fun `two rows that never stood in the place together do not go back into it`() = cells(off = "ring") {
        val sams = press("layerOn", "ring", sam)
        assertEquals(HttpStatusCode.OK, undo(sams, sam).status)
        press("layerOn", "ring", chris)
        val off = press("layerOff", "ring", chris)
        redo(sams, sam).let { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        press("layerOff", "ring", chris)
        val empty = snapshot()
        assertPlaceTaken(undo(off, chris, backToHere = true))
        assertEquals(empty, snapshot())
    }

    @Test
    fun `edits of two rows of one place are independent`() = cells {
        val old = oldCue("10", "20")
        val chriss = levels(old, chris, "11", "20")
        val sams = levels(old, sam, "11", "21")
        assertEquals(listOf(1, 1), listOf(chriss, sams).map { it.changes.size })
        val answer = undo(chriss, chris)
        assertEquals(HttpStatusCode.OK, answer.status, answer.bodyAsText())
        assertEquals(listOf("10", "21"), transaction(state.database) { DaoCue[old].attributeAssignments.map { it.value }.sorted() })
    }

    @Test
    fun `a row added beside one already in its place is undone and redone`() = cells {
        val old = oldCue("10")
        val added = levels(old, chris, "10", "20")
        val both = snapshot().mapValues { (_, image) -> image.first }
        assertEquals(HttpStatusCode.OK, undo(added, chris).status)
        redo(added, chris).let { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        assertEquals(both, snapshot().mapValues { (_, image) -> image.first })
    }

    @Test
    fun `a layer goes back beside a later one of the same Look, which a cue may hold twice`() = cells {
        val look = transaction(state.database) {
            val look = DaoLook.new { project = DaoProject[projectId]; name = "Warm wash" }
            DaoCueLayer.new { this.cue = DaoCue[this@cells.cue]; this.look = look; sortOrder = 0; targets = emptyList() }
            look.id.value
        }
        state.ensureHistory(projectId)
        suspend fun layers(body: String) = client.put("$base/cues/$cue") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Cookie, chris)
            setBody("""{"name":"Q1","layers":[$body]}""")
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        layers("")
        val taken = state.history.entries(projectId).first()
        layers("""{"lookId":$look,"delayMs":2000}""")
        val answer = undo(taken, sam)
        assertEquals(HttpStatusCode.OK, answer.status, answer.bodyAsText())
        assertEquals(2, snapshot().keys.count { it.tableName == RecordFolders.CUE_LAYERS })
    }

    private companion object {
        val HEADS = listOf("hex-1", "hex-2", "ring")
    }
}
