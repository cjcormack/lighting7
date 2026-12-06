package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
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
import io.ktor.http.isSuccess
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.FixtureNoteKind
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.plugins.FixtureNotesChangedOutMessage
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.ProjectCloner
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.loginCookieHeader
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedShowOnVenue
import uk.me.cormack.lighting7.testsupport.seedUser
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Notes against fixtures (phone-views plan D22 to D24): the doors and what each refuses, both roles,
 * the broadcast, and the uuid key — a note outlives its patch, stays with a detached show and does
 * not follow a clone.
 */
class FixtureNotesRoutesTest : RouteIntegrationTest() {
    private val base = "/api/rest/fixture-notes"

    private suspend fun HttpClient.create(body: String, cookie: String? = null): HttpResponse = post(base) {
        contentType(ContentType.Application.Json); setBody(body)
        if (cookie != null) header(HttpHeaders.Cookie, cookie)
    }

    private suspend fun HttpClient.change(id: Int, body: String, cookie: String? = null): HttpResponse = put("$base/$id") {
        contentType(ContentType.Application.Json); setBody(body)
        if (cookie != null) header(HttpHeaders.Cookie, cookie)
    }

    private fun patchUuid(key: String, project: Int = projectId): UUID = transaction(state.database) {
        DaoFixturePatch.find { (DaoFixturePatches.project eq project) and (DaoFixturePatches.key eq key) }.single().uuid
    }

    @Test
    fun `a note is written, changed, ticked off, reopened and deleted`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val uuid = UUID.randomUUID()

        val created = client.create("""{"patchUuid":"$uuid","fixtureLabel":" LX1 Fresnel C ","kind":"LAMP","text":"  blown  "}""")
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val note: FixtureNoteDto = created.body()
        assertEquals(uuid.toString(), note.patchUuid)
        assertEquals("LX1 Fresnel C", note.fixtureLabel)
        assertEquals(FixtureNoteKind.LAMP, note.kind)
        assertEquals("blown", note.text)
        assertEquals("Desk", note.createdBy, "a desk with no accounts writes as the desk")
        assertNull(note.resolvedAt, "a new note is open")
        assertEquals(listOf(note), client.get(base).body<List<FixtureNoteDto>>())

        val changed: FixtureNoteDto = client.change(note.id, """{"kind":"GEL","text":"L201 faded"}""").body()
        assertEquals(FixtureNoteKind.GEL, changed.kind)
        assertEquals("L201 faded", changed.text)
        assertNull(changed.resolvedAt)

        val resolved: FixtureNoteDto = client.change(note.id, """{"resolved":true}""").body()
        assertNotNull(resolved.resolvedAt)
        assertEquals("Desk", resolved.resolvedBy)
        assertEquals("L201 faded", resolved.text, "ticking off leaves the text")
        val again: FixtureNoteDto = client.change(note.id, """{"resolved":true}""").body()
        assertEquals(resolved.resolvedAt, again.resolvedAt, "ticking off a done note keeps when it was done")

        val reopened: FixtureNoteDto = client.change(note.id, """{"resolved":false,"text":""}""").body()
        assertNull(reopened.resolvedAt)
        assertNull(reopened.resolvedBy)
        assertNull(reopened.text, "an empty text clears it")

        assertEquals(HttpStatusCode.NoContent, client.delete("$base/${note.id}").status)
        assertEquals(emptyList(), client.get(base).body<List<FixtureNoteDto>>())
        assertEquals(HttpStatusCode.NotFound, client.delete("$base/${note.id}").status)
        val gone = client.change(note.id, """{"resolved":true}""")
        assertEquals(HttpStatusCode.NotFound, gone.status)
        assertTrue(FIXTURE_NOTE_NOT_FOUND in gone.bodyAsText())
    }

    @Test
    fun `a body that does not hold is refused and writes nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val uuid = UUID.randomUUID()

        val notUuid = client.create("""{"patchUuid":"lx1","fixtureLabel":"LX1","kind":"LAMP"}""")
        assertEquals(HttpStatusCode.BadRequest, notUuid.status)
        assertTrue(FIXTURE_NOTE_INVALID in notUuid.bodyAsText())

        val noLabel = client.create("""{"patchUuid":"$uuid","fixtureLabel":"  ","kind":"LAMP"}""")
        assertEquals(HttpStatusCode.BadRequest, noLabel.status)

        val long = "x".repeat(501)
        val tooLong = client.create("""{"patchUuid":"$uuid","fixtureLabel":"LX1","kind":"OTHER","text":"$long"}""")
        assertEquals(HttpStatusCode.BadRequest, tooLong.status)

        val badKind = client.create("""{"patchUuid":"$uuid","fixtureLabel":"LX1","kind":"SMOKE"}""")
        assertEquals(HttpStatusCode.BadRequest, badKind.status)
        assertTrue(FIXTURE_NOTE_INVALID in badKind.bodyAsText(), "a body that does not decode answers the route's own code")

        val missing = client.create("""{"patchUuid":"$uuid","kind":"LAMP"}""")
        assertEquals(HttpStatusCode.BadRequest, missing.status)
        assertTrue(FIXTURE_NOTE_INVALID in missing.bodyAsText())

        assertEquals(emptyList(), client.get(base).body<List<FixtureNoteDto>>())

        val note: FixtureNoteDto = client.create("""{"patchUuid":"$uuid","fixtureLabel":"LX1","kind":"FOCUS"}""").body()
        assertEquals(HttpStatusCode.BadRequest, client.change(note.id, """{"text":"$long"}""").status)
        val badChange = client.change(note.id, """{"kind":"SMOKE"}""")
        assertEquals(HttpStatusCode.BadRequest, badChange.status)
        assertTrue(FIXTURE_NOTE_INVALID in badChange.bodyAsText())
        assertNull(client.get(base).body<List<FixtureNoteDto>>().single().text)
    }

    @Test
    fun `an operator writes and ticks off notes under their own name`() = testApplication {
        seedUser(state, "admin")
        seedUser(state, "op", role = UserRole.OPERATOR)
        mountTestApp(state)
        val client = jsonClient()
        val op = client.loginCookieHeader("op")

        val created = client.create("""{"patchUuid":"${UUID.randomUUID()}","fixtureLabel":"LX1","kind":"DATA"}""", op)
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val note: FixtureNoteDto = created.body()
        assertEquals("Test op", note.createdBy)
        val resolved: FixtureNoteDto = client.change(note.id, """{"resolved":true}""", op).body()
        assertEquals("Test op", resolved.resolvedBy)
        val list = client.get(base) { header(HttpHeaders.Cookie, op) }
        assertEquals(HttpStatusCode.OK, list.status)
    }

    @Test
    fun `every write tells every socket`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        suspend fun heard(write: suspend () -> HttpResponse) = coroutineScope {
            val changed = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(5_000) { state.machineEventsFlow.first { it is FixtureNotesChangedOutMessage } }
            }
            assertTrue(write().status.isSuccess())
            changed.await()
        }

        var id = 0
        heard {
            client.create("""{"patchUuid":"${UUID.randomUUID()}","fixtureLabel":"LX1","kind":"LAMP"}""").also {
                id = it.body<FixtureNoteDto>().id
            }
        }
        heard { client.change(id, """{"resolved":true}""") }
        heard { client.delete("$base/$id") }
    }

    @Test
    fun `a note outlives its patch, and a clone starts with none`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        val client = jsonClient()
        val uuid = patchUuid("hex-a")
        val note: FixtureNoteDto = client.create("""{"patchUuid":"$uuid","fixtureLabel":"Hex A","kind":"LAMP"}""").body()

        val clone = ProjectCloner(state).clone(projectId, "Copy", null)
        val cloneUuid = patchUuid("hex-a", clone.projectId)
        assertTrue(cloneUuid != uuid, "a clone's patches have new uuids")
        val afterClone = client.get(base).body<List<FixtureNoteDto>>()
        assertEquals(listOf(note), afterClone, "the clone copied no note")
        assertTrue(afterClone.none { it.patchUuid == cloneUuid.toString() })

        val patchId = transaction(state.database) { DaoFixturePatch.find { DaoFixturePatches.uuid eq uuid }.single().id.value }
        val deleted = client.delete("/api/rest/projects/$projectId/patches/$patchId")
        assertEquals(HttpStatusCode.NoContent, deleted.status, deleted.bodyAsText())
        assertEquals(listOf(note), client.get(base).body<List<FixtureNoteDto>>(), "the note stays, for Not in this rig")
    }

    @Test
    fun `a detached show keeps the notes on its venue's fixtures`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val f = seedShowOnVenue(state)
        val note: FixtureNoteDto = client.create(
            """{"patchUuid":"${f.overriddenUuid}","fixtureLabel":"House","kind":"FOCUS","text":"drifted"}""",
        ).body()

        val detached = client.post("/api/rest/projects/${f.showId}/detach") {
            contentType(ContentType.Application.Json); setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, detached.status, detached.bodyAsText())

        transaction(state.database) {
            val own = DaoFixturePatch.find { (DaoFixturePatches.project eq f.showId) and (DaoFixturePatches.uuid eq f.overriddenUuid) }
            assertEquals(1, own.count().toInt(), "the show's own row carries the venue patch's uuid")
        }
        assertEquals(listOf(note), client.get(base).body<List<FixtureNoteDto>>())
    }

    /** Over a never-started State, so the warm-up gate is live: notes need no rig and answer anyway. */
    @Test
    fun `notes answer while the show is not ready`() = testApplication {
        val unstarted = State(testAppConfig())
        try {
            assertEquals(false, unstarted.isShowReady, "the gate must actually be closed")
            mountTestApp(unstarted)
            val client = jsonClient()
            val created = client.create("""{"patchUuid":"${UUID.randomUUID()}","fixtureLabel":"LX1","kind":"LAMP"}""")
            assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
            val id = created.body<FixtureNoteDto>().id
            assertEquals(HttpStatusCode.OK, client.get(base).status)
            assertEquals(HttpStatusCode.OK, client.change(id, """{"resolved":true}""").status)
        } finally {
            runCatching { unstarted.shutdown() }
        }
    }
}
