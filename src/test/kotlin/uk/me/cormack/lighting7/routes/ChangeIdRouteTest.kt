package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import org.junit.Test
import uk.me.cormack.lighting7.plugins.CHANGE_GESTURE_HEADER
import uk.me.cormack.lighting7.plugins.CHANGE_ID_HEADER
import uk.me.cormack.lighting7.plugins.HISTORY_ENTRY_HEADER
import uk.me.cormack.lighting7.plugins.SAVED_REVISION_HEADER
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A change that carries an id (`X-Change-Id`, ui-latency plan P2, P3): applied once however often it is
 * sent, a show entry of its own, and answerable for by `GET …/history/changes/{id}` until the history
 * that remembers it is cleared.
 */
class ChangeIdRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"

    private suspend fun HttpClient.stack(): Int = post("$base/cue-stacks") {
        contentType(ContentType.Application.Json)
        setBody(NewCueStack(name = "Act 1"))
    }.body<CueStackDetails>().id

    private suspend fun HttpClient.cue(stackId: Int, name: String = "Q1"): Int = post("$base/cues") {
        contentType(ContentType.Application.Json)
        setBody(NewCue(name = name, cueStackId = stackId))
    }.body<CueDetails>().id

    private suspend fun HttpClient.edit(stackId: Int, op: JsonObject, changeId: String?, open: Int? = null): HttpResponse =
        post("$base/cue-stacks/$stackId/timeline/edit") {
            contentType(ContentType.Application.Json)
            changeId?.let { header(CHANGE_ID_HEADER, it) }
            setBody(buildJsonObject { putJsonArray("ops") { add(op) }; open?.let { putJsonArray("open") { add(it) } } })
        }

    /** A toggle, so a change applied twice shows. */
    private fun press(cueId: Int, lookId: Int) = buildJsonObject {
        put("op", "layerPress"); put("cueId", cueId)
        putJsonObject("source") { put("kind", "LOOK"); put("id", lookId) }
    }

    private suspend fun HttpClient.look(): Int = post("$base/looks") {
        contentType(ContentType.Application.Json)
        setBody(CreateLookRequest(name = "Warm", rows = listOf(uk.me.cormack.lighting7.models.LookRowDto("fixture", "hex-1", "dimmer", "200"))))
    }.body<LookDetails>().id

    private suspend fun HttpClient.layers(cueId: Int): Int = get("$base/cues/$cueId").body<CueDetails>().layers.size

    private suspend fun HttpClient.stateOf(changeId: String, ageMs: Long = 0): String =
        (get("$base/history/changes/$changeId?ageMs=$ageMs").body<JsonObject>()["state"] as JsonPrimitive).content

    private fun seedRig() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        state.show.fixtures.patchListChanged()
    }

    @Test
    fun `the same change sent again is answered as the first time and applied once`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)
        val warm = client.look()

        val first = client.edit(act, press(q1, warm), "change-0001")
        val again = client.edit(act, press(q1, warm), "change-0001")

        assertEquals(HttpStatusCode.OK, first.status, first.bodyAsText())
        assertEquals(first.status, again.status)
        assertEquals(first.bodyAsText(), again.bodyAsText())
        assertEquals(first.headers[HISTORY_ENTRY_HEADER], again.headers[HISTORY_ENTRY_HEADER])
        assertEquals(first.headers[SAVED_REVISION_HEADER], again.headers[SAVED_REVISION_HEADER])
        assertEquals(ContentType.Application.Json, again.contentType()?.withoutParameters())
        assertEquals(1, client.layers(q1), "on once, not on and off again")
        assertEquals("SAVED", client.stateOf("change-0001"))
    }

    @Test
    fun `copies of one change sent at once are applied once`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)
        val warm = client.look()

        val answers = coroutineScope { (1..4).map { async { client.edit(act, press(q1, warm), "change-0001") } }.awaitAll() }

        assertEquals(1, answers.map { it.bodyAsText() }.distinct().size)
        assertEquals(1, client.layers(q1))
    }

    @Test
    fun `a refused change is remembered by nothing, so it may be sent again until it is asked about`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)

        assertEquals(HttpStatusCode.BadRequest, client.edit(act, press(q1, 999), "change-0001").status)
        assertEquals(HttpStatusCode.BadRequest, client.edit(act, press(q1, 999), "change-0001").status)
        assertEquals("UNSAVED", client.stateOf("change-0001"))
        assertEquals(HttpStatusCode.Conflict, client.edit(act, press(q1, 999), "change-0001").status)
    }

    @Test
    fun `a change that arrives after its window was told it was not saved is refused and writes nothing`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)
        val warm = client.look()

        assertEquals("UNSAVED", client.stateOf("change-0001"))
        state.history.clear(projectId, "Restored")
        assertEquals("UNKNOWN", client.stateOf("change-0002", ageMs = 60_000))

        for (id in listOf("change-0001", "change-0002")) {
            val late = client.edit(act, press(q1, warm), id)
            assertEquals(HttpStatusCode.Conflict, late.status)
            assertEquals("CHANGE_DROPPED", late.body<ErrorResponse>().code)
        }
        assertEquals(0, client.layers(q1))
        assertEquals("UNSAVED", client.stateOf("change-0001"))

        // Sent again, it goes under a new id.
        assertEquals(HttpStatusCode.OK, client.edit(act, press(q1, warm), "change-0003").status)
        assertEquals(1, client.layers(q1))
    }

    @Test
    fun `a change older than the memory is unknown after a history clear, and a new one is not`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)
        val warm = client.look()
        client.edit(act, press(q1, warm), "change-0001")

        state.history.clear(projectId, "Restored")

        assertEquals("UNKNOWN", client.stateOf("change-0001", ageMs = 60_000))
        assertEquals("UNSAVED", client.stateOf("change-0002"))
        assertEquals(HttpStatusCode.Conflict, client.edit(act, press(q1, warm), "change-0001").status)
        assertEquals(1, client.layers(q1), "saved before the clear, so not pressed off again")
    }

    @Test
    fun `two changes to one record in quick succession are two entries on any route`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)
        state.ensureHistory(projectId)

        suspend fun rename(name: String, changeId: String?) = client.patch("$base/cues/$q1") {
            contentType(ContentType.Application.Json)
            changeId?.let { header(CHANGE_ID_HEADER, it) }
            setBody(buildJsonObject { put("name", name) })
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.headers[HISTORY_ENTRY_HEADER]!!

        val ids = listOf(rename("One", "change-0001"), rename("Two", "change-0002"))

        val entries = ids.map { id -> state.history.entries(projectId).single { id in it.requestIds } }
        assertEquals(2, entries.map { it.id }.distinct().size)
    }

    @Test
    fun `the saves of one gesture are one entry, and another gesture's or none's are not in it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)
        state.ensureHistory(projectId)

        suspend fun note(notes: String, changeId: String, gesture: String?): String = client.patch("$base/cues/$q1") {
            contentType(ContentType.Application.Json)
            header(CHANGE_ID_HEADER, changeId)
            gesture?.let { header(CHANGE_GESTURE_HEADER, it) }
            setBody(buildJsonObject { put("notes", notes) })
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.headers[HISTORY_ENTRY_HEADER]!!

        val requests = listOf(
            note("Stand", "change-0001", "gesture-1"),
            note("Stand by", "change-0002", "gesture-1"),
            note("Stand by LX", "change-0003", "gesture-2"),
            note("Stand by LX 4", "change-0004", null),
            note("Stand by LX 5", "change-0005", "gesture-2"),
        )

        val entries = requests.map { id -> state.history.entries(projectId).single { id in it.requestIds } }
        assertEquals(entries[0].id, entries[1].id)
        assertEquals(listOf(entries[0], entries[2], entries[3], entries[4]).map { it.id }, entries.map { it.id }.distinct())
        assertEquals(4, entries.map { it.id }.distinct().size)
    }

    @Test
    fun `a read that began before a save says a lower count than the save, and one after it does not`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)
        val warm = client.look()
        suspend fun read() = client.get("$base/cue-stacks/$act/timeline").headers[SAVED_REVISION_HEADER]!!.toLong()

        val before = read()
        val saved = client.edit(act, press(q1, warm), "change-0001").headers[SAVED_REVISION_HEADER]!!.toLong()

        assertTrue(before < saved, "$before < $saved")
        assertTrue(read() >= saved)
    }

    @Test
    fun `an answer carries what the stack's reads answer next, and a dry run carries nothing`() = testApplication {
        mountTestApp(state)
        seedRig()
        val client = jsonClient()
        val act = client.stack()
        val q1 = client.cue(act)
        val q2 = client.cue(act, "Q2")
        val warm = client.look()
        client.put("$base/cue-stacks/$act/timeline/rig-columns") {
            contentType(ContentType.Application.Json)
            setBody(TimelineRigColumnsRequest(listOf(TimelineRigColumnWriteDto(targetType = "fixture", targetKey = "hex-1"))))
        }.also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }

        val after = assertNotNull(client.edit(act, press(q1, warm), "change-0001", open = q1).body<TimelineEditResponse>().after)

        val timeline = client.get("$base/cue-stacks/$act/timeline").body<CueStackTimelineDto>()
        val rig = client.get("$base/cue-stacks/$act/timeline/rig").body<TimelineRigDto>()
        assertEquals(timeline.entries.filter { it.cueId == q1 }, after.entries)
        assertEquals(rig.entries.filter { it.cueId == q1 }, after.rigEntries)
        assertTrue(after.rigEntries.single().cells.isNotEmpty())
        assertEquals(client.get("$base/cue-stacks/$act/move-in-dark").body<StackMoveInDarkPlanDto>(), after.moveInDark)
        assertTrue(timeline.entries.any { it.cueId == q2 })
        val stack = client.get("$base/cue-stacks/$act").body<CueStackDetails>()
        assertEquals(stack.cues.filter { it.id == q1 }, after.rows)
        assertEquals(1, after.rows.single().layerCount)
        assertEquals(
            listOf(OpenCueDto(client.get("$base/cues/$q1").body(), client.get("$base/cues/$q1/cooked").body())),
            after.cues, "the cue the window has open, whole",
        )

        assertEquals(after, client.get("$base/cue-stacks/$act/timeline/cues?ids=$q1&open=$q1").body<StackCuesDto>(), "as any other window reads it")
        assertEquals(timeline.entries, client.get("$base/cue-stacks/$act/timeline/cues?ids=$q1&scenery=true").body<StackCuesDto>().entries)
        assertEquals(HttpStatusCode.BadRequest, client.get("$base/cue-stacks/$act/timeline/cues?ids=x").status)
        assertEquals(HttpStatusCode.NotFound, client.get("$base/cue-stacks/99999/timeline/cues?ids=$q1").status)

        val dry = client.post("$base/cue-stacks/$act/timeline/edit") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { putJsonArray("ops") { add(press(q2, warm)) }; put("dryRun", true) })
        }
        assertNull(dry.body<TimelineEditResponse>().after)
    }
}
