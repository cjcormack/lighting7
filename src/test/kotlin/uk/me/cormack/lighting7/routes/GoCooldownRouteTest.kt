package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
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
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.fx.CODE_GO_TOO_SOON
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** An operator GO too soon after the last on its stack is refused, through every door that presses GO. */
class GoCooldownRouteTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"
    private val manager get() = state.show.cueStackManager

    // Long enough that no test outruns it: the timing itself is GoCooldownTest's.
    @Before fun cooldownOn() { state.goCooldown.window = 1.minutes }
    @After fun cooldownOff() { state.goCooldown.window = Duration.ZERO }

    private suspend fun HttpClient.send(path: String, body: String = "{}"): HttpResponse = post("$base$path") {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun HttpClient.createStack(name: String): CueStackDetails {
        val resp = send("/cue-stacks", """{"name":"$name"}""")
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body()
    }

    private suspend fun HttpClient.createCue(name: String, stackId: Int): Int {
        val resp = send("/cues", """{"name":"$name","cueStackId":$stackId}""")
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        val id = resp.body<CueDetails>().id
        transaction(state.database) {
            DaoCueAttributeAssignment.new {
                cue = DaoCue[id]
                targetType = "fixture"; targetKey = "hex-1"; attribute = "dimmer"; value = "200"; sortOrder = 0
            }
        }
        return id
    }

    private suspend fun HttpResponse.code(): String? =
        Json.parseToJsonElement(bodyAsText()).jsonObject["code"]?.jsonPrimitive?.content

    private fun playhead(): Int? = transaction(state.database) { DaoProject[projectId].activeStackId }

    private suspend fun HttpResponse.assertTooSoon() {
        assertEquals(HttpStatusCode.Conflict, status, bodyAsText())
        assertEquals(CODE_GO_TOO_SOON, code())
    }

    @Test
    fun `a second GO on a stack is refused, and BACK and go-to are not`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val stack = client.createStack("Act 1").id
        val q1 = client.createCue("q1", stack)
        val q2 = client.createCue("q2", stack)
        client.createCue("q3", stack)

        assertEquals(HttpStatusCode.OK, client.send("/cue-stacks/$stack/activate").status)
        client.send("/cue-stacks/$stack/advance", """{"direction":"FORWARD"}""").assertTooSoon()
        assertEquals(q1, manager.getActiveCueId(stack))

        state.goCooldown.window = Duration.ZERO
        assertEquals(HttpStatusCode.OK, client.send("/cue-stacks/$stack/advance", """{"direction":"FORWARD"}""").status)
        state.goCooldown.window = 1.minutes
        assertEquals(q2, manager.getActiveCueId(stack))

        assertEquals(HttpStatusCode.OK, client.send("/cue-stacks/$stack/advance", """{"direction":"BACKWARD"}""").status)
        assertEquals(q1, manager.getActiveCueId(stack))
        assertEquals(HttpStatusCode.OK, client.send("/cue-stacks/$stack/go-to", """{"entryId":${state.entryIdOf(q2)}}""").status)
        assertEquals(q2, manager.getActiveCueId(stack))
    }

    @Test
    fun `a GO straight after the show starts, and a boundary GO straight after the last cue's, are refused`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val act1 = client.createStack("Act 1").id
        val act2 = client.createStack("Act 2").id
        val a1 = client.createCue("a1", act1)
        val a2 = client.createCue("a2", act1)
        client.createCue("b1", act2)

        assertEquals(HttpStatusCode.OK, client.send("/show/activate").status)
        client.send("/cue-stacks/$act1/advance", """{"direction":"FORWARD"}""").assertTooSoon()
        assertEquals(a1, manager.getActiveCueId(act1))

        state.goCooldown.window = Duration.ZERO
        client.send("/cue-stacks/$act1/advance", """{"direction":"FORWARD"}""")
        state.goCooldown.window = 1.minutes
        assertEquals(a2, manager.getActiveCueId(act1))

        // a2 is the last cue: the operator's next press is the boundary GO, and it is a press on Act 1.
        state.goCooldown.landed(act1)
        client.send("/show/advance", """{"direction":"FORWARD"}""").assertTooSoon()
        assertEquals(act1, playhead())
        assertEquals(a2, manager.getActiveCueId(act1))
    }

    @Test
    fun `a surface's show GO and stack GO share the stack's window`() = testApplication {
        mountTestApp(state)
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val client = jsonClient()
        val act1 = client.createStack("Act 1")
        val a1 = client.createCue("a1", act1.id)
        client.createCue("a2", act1.id)
        val surface = DefaultSurfaceActions(state)

        assertEquals(ActionOutcome.DONE, surface.showGo())
        assertEquals(act1.id, playhead())
        val refused = surface.cueStackGo(UUID.fromString(act1.uuid!!))
        assertEquals(CODE_GO_TOO_SOON, (refused as ActionOutcome.Refused).code)
        assertEquals(CODE_GO_TOO_SOON, (surface.showGo() as ActionOutcome.Refused).code)
        assertEquals(a1, manager.getActiveCueId(act1.id))
    }
}
