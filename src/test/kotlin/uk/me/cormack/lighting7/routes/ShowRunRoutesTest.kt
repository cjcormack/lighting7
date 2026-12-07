package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRunMark
import uk.me.cormack.lighting7.models.DaoShowRunMarks
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.models.ShowPhase
import uk.me.cormack.lighting7.models.ShowRunEnd
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.ShowRunMarkKind
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.loginCookieHeader
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedUser
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A show's runs and its show settings over REST (show-time plan §3, D10, D16): each door, what it refuses, the broadcast. */
class ShowRunRoutesTest : RouteIntegrationTest() {
    private val runs get() = "/api/rest/projects/$projectId/show-runs"
    private val settings get() = "/api/rest/projects/$projectId/show-settings"

    private val announced = mutableListOf<Int>()

    @Before
    fun listen() {
        state.show.fixtures.registerListener(object : FixturesChangeListener {
            override fun showRunsChanged(projectId: Int) { announced += projectId }
        })
    }

    private fun seedRun(kind: ShowRunKind = ShowRunKind.PERFORMANCE, startedAt: String = "2026-12-05T18:55:00Z"): UUID =
        transaction(state.database) {
            val run = DaoShowRun.new {
                project = DaoProject[projectId]; this.kind = kind; this.startedAt = Instant.parse(startedAt)
                endedAt = Instant.parse(startedAt).plusSeconds(3600); endedBy = ShowRunEnd.DOWN
                curtainAt = Instant.parse(startedAt).plusSeconds(1800); intervalLength = Duration.ofMinutes(15)
            }
            DaoShowRunMark.new {
                this.run = run; this.kind = ShowRunMarkKind.PHASE; phase = ShowPhase.PRE_SHOW
                this.startedAt = Instant.parse(startedAt); cueNumber = "1"
            }
            run.uuid
        }

    private suspend fun HttpClient.change(uuid: Any, body: String, cookie: String? = null): HttpResponse = patch("$runs/$uuid") {
        contentType(ContentType.Application.Json); setBody(body)
        if (cookie != null) header(HttpHeaders.Cookie, cookie)
    }

    private suspend fun HttpClient.putSettings(body: String): HttpResponse = put(settings) {
        contentType(ContentType.Application.Json); setBody(body)
    }

    @Test
    fun `runs list newest first with their marks, and one reads by uuid`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val older = seedRun(ShowRunKind.TECH, "2026-12-03T14:00:00Z")
        val newer = seedRun()

        val list: List<ShowRunDto> = client.get(runs).body()
        assertEquals(listOf(newer.toString(), older.toString()), list.map { it.uuid })
        val run = list.first()
        assertEquals(ShowRunKind.PERFORMANCE, run.kind)
        assertEquals("2026-12-05T18:55:00.000Z", run.startedAt)
        assertEquals("2026-12-05T19:25:00.000Z", run.curtainAt)
        assertEquals(15 * 60_000L, run.intervalLengthMs)
        assertEquals(ShowRunEnd.DOWN, run.endedBy)
        assertEquals(listOf(ShowPhase.PRE_SHOW), run.marks.map { it.phase })
        assertEquals(run, client.get("$runs/$newer").body<ShowRunDto>())

        val missing = client.get("$runs/${UUID.randomUUID()}")
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertTrue(SHOW_RUN_NOT_FOUND in missing.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.get("$runs/not-a-uuid").status)
    }

    @Test
    fun `a run's type, show report and curtain change, and each change is announced`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val uuid = seedRun()

        val changed: ShowRunDto = client.change(uuid, """{"kind":"PREVIEW","showReport":"Quiet house","curtainAt":"2026-12-05T19:35:00Z"}""").body()
        assertEquals(ShowRunKind.PREVIEW, changed.kind)
        assertEquals("Quiet house", changed.showReport)
        assertEquals("2026-12-05T19:35:00.000Z", changed.curtainAt)
        assertEquals(1, changed.marks.size, "the marks are left alone")

        val kept: ShowRunDto = client.change(uuid, """{}""").body()
        assertEquals(changed, kept, "absent leaves every field")

        val cleared: ShowRunDto = client.change(uuid, """{"showReport":"","curtainAt":""}""").body()
        assertNull(cleared.showReport)
        assertNull(cleared.curtainAt)
        assertEquals(listOf(projectId, projectId, projectId), announced)
    }

    @Test
    fun `a change that does not hold is refused and writes nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val uuid = seedRun()

        for (body in listOf("""{"kind":"GALA"}""", """{"curtainAt":"tonight"}""", """{"showReport":"${"x".repeat(20_001)}"}""", "[]")) {
            val refused = client.change(uuid, body)
            assertEquals(HttpStatusCode.BadRequest, refused.status, body.take(40))
            assertTrue(SHOW_RUN_INVALID in refused.bodyAsText())
        }
        val gone = client.change(UUID.randomUUID(), """{"kind":"TECH"}""")
        assertEquals(HttpStatusCode.NotFound, gone.status)
        assertEquals(ShowRunKind.PERFORMANCE, client.get("$runs/$uuid").body<ShowRunDto>().kind)
        assertTrue(announced.isEmpty())
    }

    @Test
    fun `an operator edits a run, and only an admin deletes one with its marks`() = testApplication {
        seedUser(state, "admin")
        seedUser(state, "op", role = UserRole.OPERATOR)
        mountTestApp(state)
        val client = jsonClient()
        val admin = client.loginCookieHeader("admin")
        val op = client.loginCookieHeader("op")
        val uuid = seedRun()

        assertEquals(HttpStatusCode.OK, client.change(uuid, """{"kind":"DRESS"}""", op).status)
        val opPut = client.put(settings) {
            contentType(ContentType.Application.Json); setBody("""{"curtainTime":"19:30"}"""); header(HttpHeaders.Cookie, op)
        }
        assertEquals(HttpStatusCode.OK, opPut.status, "an operator sets the show settings")
        assertEquals(HttpStatusCode.Forbidden, client.delete("$runs/$uuid") { header(HttpHeaders.Cookie, op) }.status)

        assertEquals(HttpStatusCode.NoContent, client.delete("$runs/$uuid") { header(HttpHeaders.Cookie, admin) }.status)
        transaction(state.database) {
            assertTrue(DaoShowRun.find { DaoShowRuns.uuid eq uuid }.empty())
            assertTrue(DaoShowRunMark.all().empty(), "its marks went with it")
        }
        assertEquals(HttpStatusCode.NotFound, client.delete("$runs/$uuid") { header(HttpHeaders.Cookie, admin) }.status)
        assertEquals(listOf(projectId, projectId), announced, "the edit and the delete")
    }

    @Test
    fun `the show settings read, replace and refuse what does not hold`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        assertEquals(ShowSettingsDto(), client.get(settings).body<ShowSettingsDto>())

        val set: ShowSettingsDto = client.putSettings("""{"curtainTime":"19:30","intervalLengthMs":1200000}""").body()
        assertEquals(ShowSettingsDto("19:30", 1_200_000), set)
        assertEquals(set, client.get(settings).body<ShowSettingsDto>())
        transaction(state.database) {
            assertEquals("19:30", DaoProject[projectId].curtainTime)
            assertEquals(Duration.ofMinutes(20), DaoProject[projectId].intervalLength)
        }

        for (body in listOf("""{"curtainTime":"7:30"}""", """{"curtainTime":"24:00"}""", """{"intervalLengthMs":0}""", """{"intervalLengthMs":14400001}""", "[]")) {
            val refused = client.putSettings(body)
            assertEquals(HttpStatusCode.BadRequest, refused.status, body)
            assertTrue(SHOW_SETTINGS_INVALID in refused.bodyAsText())
        }
        assertEquals(set, client.get(settings).body<ShowSettingsDto>(), "a refusal writes nothing")

        val cleared: ShowSettingsDto = client.putSettings("""{"curtainTime":"20:00"}""").body()
        assertEquals(ShowSettingsDto("20:00", null), cleared, "a PUT replaces both")
    }

    @Test
    fun `a venue has no show settings`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val venueId = transaction(state.database) { DaoProject.new { name = "The hall"; kind = ProjectKind.VENUE }.id.value }
        val refused = client.put("/api/rest/projects/$venueId/show-settings") {
            contentType(ContentType.Application.Json); setBody("""{"curtainTime":"19:30"}""")
        }
        assertEquals(HttpStatusCode.Conflict, refused.status)
        assertTrue(SHOW_SETTINGS_NOT_A_SHOW in refused.bodyAsText())
        transaction(state.database) { assertNull(DaoProject[venueId].curtainTime) }
        assertEquals(emptyList(), client.get("/api/rest/projects/$venueId/show-runs").body<List<ShowRunDto>>())
    }

    @Test
    fun `another project's run is not found under this one`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val uuid = seedRun()
        val otherId = transaction(state.database) { DaoProject.new { name = "Other show" }.id.value }
        assertEquals(HttpStatusCode.NotFound, client.get("/api/rest/projects/$otherId/show-runs/$uuid").status)
        val elsewhere = client.patch("/api/rest/projects/$otherId/show-runs/$uuid") {
            contentType(ContentType.Application.Json); setBody("""{"kind":"TECH"}""")
        }
        assertEquals(HttpStatusCode.NotFound, elsewhere.status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/rest/projects/$otherId/show-runs/$uuid").status)
        transaction(state.database) {
            val run = DaoShowRun.find { DaoShowRuns.uuid eq uuid }.single()
            assertEquals(ShowRunKind.PERFORMANCE, run.kind)
            assertTrue(DaoShowRunMark.find { DaoShowRunMarks.run eq run.id }.any())
        }
    }
}
