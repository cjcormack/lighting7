package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.models.CODE_TRANSITION_INVALID
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A cue's fade curve and transition lanes on the wire: what its POST, PUT and PATCH take, refuse and answer. */
class CueTransitionRoutesTest : RouteIntegrationTest() {

    private val cues get() = "/api/rest/projects/$projectId/cues"

    private suspend fun HttpClient.send(method: HttpMethod, path: String, body: String): HttpResponse = request(path) {
        this.method = method
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun HttpClient.make(body: String): CueDetails {
        val response = send(HttpMethod.Post, cues, body)
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return response.body()
    }

    private fun stored(cueId: Int) = transaction(state.database) { DaoCue[cueId].let { Triple(it.name, it.fadeCurve, it.transition) } }

    @Test
    fun `lanes round-trip, a target the rig lacks is kept and reported, and only a write that names them changes them`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedGroup(state, projectId, "wash", "hex-1")
        val client = jsonClient()
        val lanes = listOf(
            TransitionLaneDto(TransitionKind.UP, CueTargetDto("group", "wash"), startMs = 250, curve = EasingCurve.QUAD_IN),
            TransitionLaneDto(TransitionKind.DOWN, CueTargetDto("fixture", "hex-1"), timeMs = 800),
            TransitionLaneDto(TransitionKind.BEAM, CueTargetDto("group", "ghosts"), timeMs = 900),
            TransitionLaneDto(TransitionKind.UP, CueTargetDto("fixture", "hex-9"), timeMs = 100),
        )
        val made = client.make(
            """{"name":"Dawn","transition":[{"kind":"up","target":{"type":"group","key":"wash"},"startMs":250,"curve":"quad_in"},
                {"kind":"DOWN","target":{"type":"fixture","key":"hex-1"},"timeMs":800},
                {"kind":"BEAM","target":{"type":"group","key":"ghosts"},"timeMs":900},
                {"kind":"UP","target":{"type":"fixture","key":"hex-9"},"timeMs":100},{"kind":"COLOUR"}]}""",
        )
        assertEquals(lanes, made.transition)
        assertEquals(listOf(CueTargetDto("group", "ghosts"), CueTargetDto("fixture", "hex-9")), made.unknownTargets)
        assertEquals(made.transition, client.get("$cues/${made.id}").body<CueDetails>().transition)

        assertEquals(HttpStatusCode.OK, client.send(HttpMethod.Put, "$cues/${made.id}", """{"name":"Dawn 2","transition":null}""").status)
        assertEquals(HttpStatusCode.OK, client.send(HttpMethod.Patch, "$cues/${made.id}", """{"notes":"slow"}""").status)
        assertEquals(lanes, stored(made.id).third)

        val patched = client.send(HttpMethod.Patch, "$cues/${made.id}", """{"transition":[{"kind":"UP","timeMs":5}]}""").body<CueDetails>()
        assertEquals(listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 5)), patched.transition, "the whole list is written")
        val put = client.send(HttpMethod.Put, "$cues/${made.id}", """{"name":"Dawn 2","transition":[]}""")
        assertEquals(HttpStatusCode.OK, put.status)
        assertEquals(emptyList(), stored(made.id).third)
        assertEquals(emptyList(), put.body<CueDetails>().unknownTargets)

        client.send(HttpMethod.Patch, "$cues/${made.id}", """{"transition":[{"kind":"UP","timeMs":5}]}""")
        assertEquals(1, stored(made.id).third.size)
        client.send(HttpMethod.Patch, "$cues/${made.id}", """{"transition":null}""")
        assertEquals(emptyList(), stored(made.id).third)
    }

    @Test
    fun `an element of a patched fixture is not reported as missing, and one it lacks is`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedFixture(state, projectId, "led-lightbar-12-pixel-48ch", "bar-1", 1)
        val made = jsonClient().make(
            """{"name":"Dawn","transition":[{"kind":"UP","target":{"type":"fixture","key":"bar-1.pixel-0"},"timeMs":5},
                {"kind":"UP","target":{"type":"fixture","key":"bar-1.pixel-99"},"timeMs":5}]}""",
        )
        assertEquals(listOf(CueTargetDto("fixture", "bar-1.pixel-99")), made.unknownTargets)
    }

    @Test
    fun `a transition that breaks a rule is refused by every write, naming every problem, and writes nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val made = client.make("""{"name":"Good","transition":[{"kind":"UP","timeMs":5}]}""")
        val before = stored(made.id)
        val body = """{"name":"Bad","transition":[{"kind":"FX_IN","order":"NORMAL"},{"kind":"UP","timeMs":-1}]}"""
        for ((method, path) in listOf(HttpMethod.Post to cues, HttpMethod.Put to "$cues/${made.id}", HttpMethod.Patch to "$cues/${made.id}")) {
            val refused = client.send(method, path, body)
            assertEquals(HttpStatusCode.BadRequest, refused.status, "$method")
            val error = refused.body<ErrorResponse>()
            assertEquals(CODE_TRANSITION_INVALID, error.code)
            assertTrue("transition[0].order" in error.error && "transition[1].timeMs" in error.error, error.error)
        }
        assertEquals(before, stored(made.id))
        transaction(state.database) { assertTrue(DaoCue.all().none { it.name == "Bad" }) }
    }

    @Test
    fun `an unknown fade curve is refused by every write, naming the curves, and writes nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val made = client.make("""{"name":"Good","fadeCurve":"cubic_in"}""")
        assertEquals("CUBIC_IN", made.fadeCurve)
        for ((method, path) in listOf(HttpMethod.Post to cues, HttpMethod.Put to "$cues/${made.id}", HttpMethod.Patch to "$cues/${made.id}")) {
            val refused = client.send(method, path, """{"name":"Bad","fadeCurve":"EASE_IN"}""")
            assertEquals(HttpStatusCode.BadRequest, refused.status, "$method")
            val error = refused.body<ErrorResponse>()
            assertEquals(CODE_FADE_CURVE_UNKNOWN, error.code)
            assertTrue(EasingCurve.entries.all { it.name in error.error } && "EASE_IN" in error.error, error.error)
        }
        for (value in listOf("null", "3", "[]")) {
            assertEquals(HttpStatusCode.BadRequest, client.send(HttpMethod.Patch, "$cues/${made.id}", """{"fadeCurve":$value}""").status, value)
        }
        assertEquals("Good" to "CUBIC_IN", stored(made.id).let { it.first to it.second })
        transaction(state.database) { assertTrue(DaoCue.all().none { it.name == "Bad" }) }
        for (curve in EasingCurve.entries) {
            assertEquals(curve.name, client.send(HttpMethod.Patch, "$cues/${made.id}", """{"fadeCurve":"$curve"}""").body<CueDetails>().fadeCurve)
        }
    }

    @Test
    fun `Duplicate and a copy from another show carry the lanes, and the copy reports a target this rig lacks`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val lanes = listOf(
            TransitionLaneDto(TransitionKind.UP, timeMs = 5),
            TransitionLaneDto(TransitionKind.UP, CueTargetDto("group", "ghosts"), timeMs = 9),
        )
        val (other, theirs) = transaction(state.database) {
            val project = DaoProject.new { name = "Other"; description = "copy source"; isCurrent = false }
            project.id.value to DaoCue.new { this.project = project; name = "Dusk"; transition = lanes }.id.value
        }
        val copied = client.send(HttpMethod.Post, "$cues/copy-from", """{"fromProjectId":$other,"cueIds":[$theirs]}""")
        assertEquals(HttpStatusCode.Created, copied.status, copied.bodyAsText())
        val copy = copied.body<CopyCuesFromResponse>()
        val mine = copy.copied.single().cueId
        assertEquals(lanes, stored(mine).third)
        assertTrue(copy.unresolved.any { "ghosts" in it.problem }, "$copy")

        val duplicate = client.send(HttpMethod.Post, "$cues/$mine/duplicate", "{}").body<DuplicateCueResponse>().cueId
        assertEquals(lanes, stored(duplicate).third)
    }
}
