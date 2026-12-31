package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.history.HistoryEntry
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.timing
import uk.me.cormack.lighting7.plugins.HISTORY_ENTRY_HEADER
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The Timeline's Undo is the History's (timeline-rig plan D23, §3.6): each `timeline/edit` request is a
 * show-history entry of its own, found by its `X-History-Entry`, which an undo by entry takes back
 * alone and a redo puts back — and a held cue an entry undo moves is marked edited since GO.
 */
class CueStackTimelineHistoryTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private suspend fun HttpClient.stack(name: String): Int =
        post("$base/cue-stacks") {
            contentType(ContentType.Application.Json)
            setBody(NewCueStack(name = name))
        }.body<CueStackDetails>().id

    private suspend fun HttpClient.cue(stackId: Int, name: String, rows: List<CueAttributeAssignmentDto> = emptyList()): Int =
        post("$base/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = name, cueStackId = stackId, attributeAssignments = rows))
        }.also { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }.body<CueDetails>().id

    private suspend fun HttpClient.edit(stackId: Int, vararg ops: JsonObject): HttpResponse =
        post("$base/cue-stacks/$stackId/timeline/edit") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("ops", JsonArray(ops.toList())) })
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }

    private fun stateSet(cueId: Int, value: String) = buildJsonObject {
        put("op", "stateSet"); put("cueId", cueId)
        put("target", buildJsonObject { put("type", "fixture"); put("key", "hex-1") })
        put("attribute", "dimmer"); put("value", value)
    }

    private fun entryOf(answer: HttpResponse): HistoryEntry =
        state.history.entries(projectId).single { answer.headers[HISTORY_ENTRY_HEADER] in it.requestIds }

    private suspend fun HttpClient.move(direction: String, entryId: String): HttpResponse =
        post("$base/history/$direction") {
            contentType(ContentType.Application.Json)
            setBody("""{"entryId":"$entryId","confirm":true}""")
        }

    private suspend fun HttpClient.dimmer(cueId: Int): String? =
        get("$base/cues/$cueId").body<CueDetails>().attributeAssignments
            .singleOrNull { it.targetKey == "hex-1" && it.attribute == "dimmer" }?.value

    @Test
    fun `two edits of one cell inside the merge window are two entries, and undoing the second leaves the first`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")
        state.ensureHistory(projectId)

        val first = client.edit(act, stateSet(q1, "100"))
        val second = client.edit(act, stateSet(q1, "200"))

        assertNotEquals(entryOf(first).id, entryOf(second).id, "one entry per request, though one source wrote the same record within 1.5 s")
        assertEquals("200", client.dimmer(q1))

        val undone = client.move("undo", entryOf(second).id)
        assertEquals(HttpStatusCode.OK, undone.status, undone.bodyAsText())
        assertEquals("100", client.dimmer(q1), "only the second edit taken back")
        assertFalse(entryOf(first).undone)
    }

    @Test
    fun `a later write from the same source does not fold into a timeline entry`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")
        state.ensureHistory(projectId)

        val edit = client.edit(act, stateSet(q1, "100"))
        val rename = client.patch("$base/cues/$q1") { contentType(ContentType.Application.Json); setBody("""{"name":"Q1 renamed"}""") }
        assertEquals(HttpStatusCode.OK, rename.status, rename.bodyAsText())
        assertEquals(setOf(edit.headers[HISTORY_ENTRY_HEADER]), entryOf(edit).requestIds, "the rename made its own entry")
        assertNotEquals(entryOf(edit).id, entryOf(rename).id)
    }

    @Test
    fun `an edit undone and redone through the History by its entry`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1", rows = listOf(CueAttributeAssignmentDto("fixture", "hex-1", "dimmer", "50")))
        state.ensureHistory(projectId)

        val edit = client.edit(act, stateSet(q1, "180"))
        val id = entryOf(edit).id

        assertEquals(HttpStatusCode.OK, client.move("undo", id).status)
        assertEquals("50", client.dimmer(q1))
        assertEquals(HttpStatusCode.OK, client.move("redo", id).status)
        assertEquals("180", client.dimmer(q1))
    }

    @Test
    fun `an entry undo that moves a held cue's stage content marks it edited since GO`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Q1")
        state.ensureHistory(projectId)

        val edit = client.edit(act, stateSet(q1, "180"))
        val entry = get("$base/cues/$q1", client).entries.single().entryId
        state.show.cueStackManager.activateEntry(state, act, entry)
        assertFalse(state.show.cueStackManager.holds.isEdited(q1), "held as stored")

        val undone = client.move("undo", entryOf(edit).id)
        assertEquals(HttpStatusCode.OK, undone.status, undone.bodyAsText())
        assertEquals(null, client.dimmer(q1))
        assertTrue(state.show.cueStackManager.holds.isEdited(q1), "the stage still shows what the undo took away")
    }

    private suspend fun get(path: String, client: HttpClient): CueDetails = client.get(path).body()

    private fun transitionOp(op: String, cueId: Int, body: String) =
        JsonObject(mapOf("op" to JsonPrimitive(op), "cueId" to JsonPrimitive(cueId)) + Json.parseToJsonElement(body).jsonObject)

    @Test
    fun `an edit of a transition is one entry named by what it did, and undo and redo carry the lanes and the fade`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        state.show.fixtures.patchListChanged()
        val client = jsonClient()
        val act = client.stack("Act 1")
        val q1 = client.cue(act, "Look one", rows = listOf(CueAttributeAssignmentDto("fixture", "hex-1", "dimmer", "255")))
        transaction(state.database) {
            DaoCue[q1].fadeDuration = Duration.ofSeconds(4)
            DaoCueStackEntry.all().single { it.cueId == q1 }.cueNumber = "13"
        }
        state.ensureHistory(projectId)
        fun stored() = transaction(state.database) { DaoCue[q1].run { transition.map { Triple(it.kind, it.startMs, it.timeMs) } to fadeDuration?.toMillis() } }
        val hexName = state.show.fixtures.untypedGroupableFixture("hex-1").displayName
        suspend fun labelOf(op: String, body: String) = entryOf(client.edit(act, transitionOp(op, q1, body))).label

        assertEquals("Q13: Colour starts at 1.5s", labelOf("transitionSet", """{"lanes":[{"kind":"COLOUR","startMs":1500}]}"""))
        assertEquals("Q13: Colour runs from 2s to 5.25s", labelOf("transitionSet", """{"lanes":[{"kind":"COLOUR","startMs":2000,"timeMs":3250}]}"""))
        assertEquals("Q13: Intensity up · $hexName is on Sine In/Out", labelOf("transitionSet", """{"lanes":[{"kind":"UP","target":{"type":"fixture","key":"hex-1"},"curve":"SINE_IN_OUT"}]}"""))
        val rolls = """{"kind":"POSITION","perHeadMs":400,"order":"CENTRE_OUT"}"""
        assertEquals("Q13: Position starts each head 0.4s later, goes in Centre out order", labelOf("transitionSet", """{"lanes":[$rolls]}"""))
        assertEquals("Q13: Position uses the cue's", labelOf("transitionClear", """{"kind":"POSITION"}"""))
        assertEquals("Q13: Colour crosses round the wheel", labelOf("transitionSet", """{"lanes":[{"kind":"COLOUR","startMs":2000,"timeMs":3250,"colourPath":"SHORT"}]}"""))
        assertEquals("Q13: 2 lanes changed", labelOf("transitionSet", """{"lanes":[{"kind":"COLOUR","timeMs":1000},{"kind":"BEAM","settingsAt":"END"}]}"""))
        assertEquals("Q13: Beam uses the cue's", labelOf("transitionClear", """{"kind":"BEAM"}"""))
        assertEquals("Q13: Every lane uses the cue's", labelOf("transitionClear", "{}"))

        val set = client.edit(act, transitionOp("transitionSet", q1, """{"lanes":[{"kind":"UP","startMs":1000,"timeMs":4000}]}"""))
        val stretch = client.edit(act, transitionOp("transitionStretch", q1, """{"toMs":10000}"""))
        assertEquals("Q13: Stretched to 10s", entryOf(stretch).label)
        val after = listOf(Triple(TransitionKind.UP, 2_000L, 8_000L)) to 8_000L
        assertEquals(after, stored())

        val id = entryOf(stretch).id
        assertEquals(HttpStatusCode.OK, client.move("undo", id).status)
        assertEquals(listOf(Triple(TransitionKind.UP, 1_000L, 4_000L)) to 4_000L, stored())
        assertFalse(entryOf(set).undone)
        assertEquals(HttpStatusCode.OK, client.move("redo", id).status)
        assertEquals(after, stored())
    }

    @Test
    fun `a shape is named as its menu names it, and a copy to several cues is one entry undo takes back whole`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack("Act 1")
        val act2 = client.stack("Act 2")
        val q1 = client.cue(act, "Look one")
        val q2 = client.cue(act, "Look two")
        val far = client.cue(act2, "Far")
        transaction(state.database) {
            DaoCue[q1].fadeDuration = Duration.ofSeconds(4)
            DaoCueStackEntry.all().forEach { it.cueNumber = mapOf(q1 to "13", q2 to "14", far to "1")[it.cueId] }
        }
        state.ensureHistory(projectId)
        fun timings() = transaction(state.database) { listOf(q2, far).map { DaoCue[it].timing } }
        fun copyTo(vararg cueIds: Int) = Json.parseToJsonElement("""{"op":"transitionCopy","fromCueId":$q1,"cueIds":${cueIds.toList()}}""").jsonObject

        assertEquals("Q13: Colour last", entryOf(client.edit(act, transitionOp("transitionShape", q1, """{"shape":"COLOUR_LAST"}"""))).label)
        assertEquals("Copied timing from Q13 to Q14", entryOf(client.edit(act, copyTo(q2))).label)
        client.edit(act, transitionOp("transitionClear", q2, "{}"))
        assertEquals("Copied timing from Q13 to Q1", entryOf(client.edit(act, copyTo(far))).label)
        client.edit(act2, transitionOp("transitionClear", far, "{}"))

        val before = timings()
        val copy = entryOf(client.edit(act, copyTo(q2, far)))
        assertEquals("Copied timing from Q13 to 2 cues", copy.label)
        val source = transaction(state.database) { DaoCue[q1].timing }
        assertEquals(listOf(source, source), timings())
        assertEquals(HttpStatusCode.OK, client.move("undo", copy.id).status)
        assertEquals(before, timings())
    }
}
