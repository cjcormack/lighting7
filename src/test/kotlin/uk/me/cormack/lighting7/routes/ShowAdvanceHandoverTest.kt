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
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.awaitFollowOn
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The act break (show-run-fixes D3, D4): `POST /show/advance` from Act 1's last cue keeps Act 1 on
 * until Act 2's first cue is, then takes it out over that cue's fade, so a level both acts hold is
 * written at that level and nothing else (P1).
 */
class ShowAdvanceHandoverTest : RouteIntegrationTest() {

    private val base get() = "/api/rest/projects/$projectId"
    private val manager get() = state.show.cueStackManager

    private fun controller() = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController

    private suspend fun HttpClient.send(path: String, body: String = "{}"): HttpResponse =
        post("$base$path") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    private suspend fun HttpClient.createStack(name: String): Int {
        val resp = send("/cue-stacks", """{"name":"$name"}""")
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        return resp.body<CueStackDetails>().id
    }

    /** A cue in [stackId] with [fadeMs], setting each fixture's dimmer to its level in [levels]. */
    private suspend fun HttpClient.createCue(name: String, stackId: Int, fadeMs: Long?, levels: Map<String, Int>): Int {
        val resp = send("/cues", """{"name":"$name","cueStackId":$stackId}""")
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        val id = resp.body<CueDetails>().id
        transaction(state.database) {
            DaoCue[id].fadeDuration = fadeMs?.let { Duration.ofMillis(it) }
            levels.entries.forEachIndexed { i, (key, level) ->
                DaoCueAttributeAssignment.new {
                    cue = DaoCue[id]
                    targetType = "fixture"; targetKey = key; attribute = "dimmer"; value = "$level"; sortOrder = i
                }
            }
        }
        return id
    }

    private suspend fun HttpClient.activeCueOf(stackId: Int): Int? =
        get("$base/cue-stacks/$stackId").body<CueStackDetails>().activeCueId

    private fun awaitUntil(what: String, timeoutMs: Long = 8_000, check: () -> Boolean) = runBlocking {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("timed out waiting for $what")
            delay(10)
        }
    }

    private data class Acts(val act1: Int, val act2: Int, val a1: Int, val b1: Int)

    /**
     * Act 1's last (only) cue holds hex-1 at 40 % and hex-2 at 200; Act 2's Q1, with [fadeMs], holds
     * hex-1 at 40 % and hex-2 at 50. Act 1 is live and its channels written before this returns.
     */
    private suspend fun HttpClient.twoActs(fadeMs: Long?): Acts {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 21)
        val act1 = createStack("Act 1")
        val act2 = createStack("Act 2")
        val a1 = createCue("a1", act1, null, mapOf("hex-1" to FORTY, "hex-2" to 200))
        val b1 = createCue("b1", act2, fadeMs, mapOf("hex-1" to FORTY, "hex-2" to 50))
        assertEquals(HttpStatusCode.OK, send("/show/activate").status)
        assertEquals(a1, activeCueOf(act1))
        assertEquals(FORTY, controller().getEffectiveValue(1).toInt())
        assertEquals(200, controller().getEffectiveValue(21).toInt())
        return Acts(act1, act2, a1, b1)
    }

    private suspend fun HttpClient.advance(body: String = """{"direction":"FORWARD"}""") {
        val resp = send("/show/advance", body)
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
    }

    private fun assertSteady(writes: List<UByte>) {
        assertTrue(
            writes.all { it.toInt() == FORTY },
            "hex-1's dimmer is at 40 % in both acts, so every write is 40 %: ${writes.map { it.toInt() }}",
        )
    }

    @Test
    fun `a level both acts hold is never written as anything else across a 0 s Q1`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs(fadeMs = 0)
        controller().reset()

        client.advance()

        assertEquals(acts.b1, client.activeCueOf(acts.act2))
        assertNull(client.activeCueOf(acts.act1), "Act 1 is let go once Act 2 is on")
        assertFalse(state.show.fxEngine.cueLayer.hasAssignments(acts.a1))
        assertSteady(controller().writesTo(1))
        assertEquals(50, controller().getEffectiveValue(21).toInt())
    }

    @Test
    fun `a level both acts hold is never written as anything else across a fading Q1, and one that differs crossfades`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs(fadeMs = 3_000)
        controller().reset()

        val startedAt = System.currentTimeMillis()
        client.advance()

        assertEquals(acts.b1, client.activeCueOf(acts.act2))
        assertNull(client.activeCueOf(acts.act1), "Act 1 reads stopped at once")
        assertTrue(manager.isReleasing(acts.act1), "and goes out over Q1's fade")
        awaitUntil("Act 1's release to end") {
            !manager.isReleasing(acts.act1) && !state.show.fxEngine.cueLayer.hasAssignments(acts.a1)
        }
        assertTrue(System.currentTimeMillis() - startedAt >= 2_900, "Act 1 went out over Q1's 3 s, not at once")

        assertSteady(controller().writesTo(1))
        val other = controller().writesTo(21).map { it.toInt() }
        assertEquals(50, controller().getEffectiveValue(21).toInt())
        assertTrue(other.any { it in 60..190 }, "hex-2 crossfades from 200 to 50: $other")
        assertEquals(other.sortedDescending(), other, "and only goes down on the way: $other")
    }

    @Test
    fun `deactivatePrevious false leaves Act 1 on`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val acts = client.twoActs(fadeMs = 0)

        client.advance("""{"direction":"FORWARD","deactivatePrevious":false}""")

        assertEquals(acts.b1, client.activeCueOf(acts.act2))
        assertEquals(acts.a1, client.activeCueOf(acts.act1), "Act 1 keeps running")
        assertFalse(manager.isReleasing(acts.act1))
        assertEquals(200, controller().getEffectiveValue(21).toInt(), "HTP: Act 1's 200 over Act 2's 50")
    }

    @Test
    fun `an Act 2 with no cues lets Act 1 go, as advance did before`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val act1 = client.createStack("Act 1")
        val act2 = client.createStack("Act 2")
        client.createCue("a1", act1, null, mapOf("hex-1" to FORTY))
        assertEquals(HttpStatusCode.OK, client.send("/show/activate").status)

        val resp = client.send("/show/advance", """{"direction":"FORWARD"}""")

        assertEquals(HttpStatusCode.BadRequest, resp.status, resp.bodyAsText())
        assertNull(client.activeCueOf(act1))
        assertNull(client.activeCueOf(act2))
        assertTrue(manager.heldUntilPlayheadGo().isEmpty())
        assertEquals(0, controller().getEffectiveValue(1).toInt())
    }

    /**
     * Act 1 live on a1 at 40 %, the playhead on it; Act 2 holds b1 and b2 at 40 %, b2 with [b2FadeMs].
     * Act 2 is not yet started.
     */
    private suspend fun HttpClient.actsAtForty(b1FadeMs: Long?, b2FadeMs: Long?): Pair<Acts, Int> {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val act1 = createStack("Act 1")
        val act2 = createStack("Act 2")
        val a1 = createCue("a1", act1, null, mapOf("hex-1" to FORTY))
        val b1 = createCue("b1", act2, b1FadeMs, mapOf("hex-1" to FORTY))
        val b2 = createCue("b2", act2, b2FadeMs, mapOf("hex-1" to FORTY))
        assertEquals(HttpStatusCode.OK, send("/show/activate").status)
        assertEquals(a1, activeCueOf(act1))
        return Acts(act1, act2, a1, b1) to b2
    }

    private suspend fun HttpClient.fire(stackId: Int, cueId: Int) {
        val resp = send("/show/go-to", """{"stackId":$stackId,"entryId":${state.entryIdOf(cueId)},"mode":"FIRE"}""")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
    }

    @Test
    fun `a level held by the held stack and both cues of a GO on a live playhead stack stays steady`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (acts, b2) = client.actsAtForty(b1FadeMs = null, b2FadeMs = 1_500)
        manager.activateEntry(state, acts.act2, state.entryIdOf(acts.b1))
        assertEquals(acts.b1, client.activeCueOf(acts.act2), "Act 2 started from its own GO")
        controller().reset()

        client.fire(acts.act2, b2)

        assertTrue(manager.isReleasing(acts.act1), "Act 1 goes out over b2's fade, beside b1")
        awaitUntil("Act 1's release and b1's fade to end") {
            !manager.isReleasing(acts.act1) &&
                !state.show.fxEngine.cueLayer.hasAssignments(acts.a1) &&
                !state.show.fxEngine.cueLayer.hasAssignments(acts.b1)
        }
        assertSteady(controller().writesTo(1))
    }

    @Test
    fun `a level the held stack shares with a cue its own stack was releasing stays steady as the GO brings it back`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (acts, _) = client.actsAtForty(b1FadeMs = 1_000, b2FadeMs = null)
        transaction(state.database) { DaoCueStack[acts.act2].releaseTime = Duration.ofMillis(3_000) }
        manager.activateEntry(state, acts.act2, state.entryIdOf(acts.b1))
        awaitUntil("b1 to be in") { state.show.fxEngine.cueLayer.fadeWeightOf(acts.b1) >= 1.0 }
        manager.stopStack(state, acts.act2)
        runBlocking { delay(600) }
        val stood = state.show.fxEngine.cueLayer.fadeWeightOf(acts.b1)
        assertTrue(stood in 0.5..0.95, "b1 part way down, at $stood")
        controller().reset()

        client.fire(acts.act2, acts.b1)

        assertTrue(manager.isReleasing(acts.act1))
        awaitUntil("Act 1's release to end") {
            !manager.isReleasing(acts.act1) && !state.show.fxEngine.cueLayer.hasAssignments(acts.a1)
        }
        assertSteady(controller().writesTo(1))
        assertEquals(1.0, state.show.fxEngine.cueLayer.fadeWeightOf(acts.b1))
    }

    @Test
    fun `a held stack cut mid-handover leaves the incoming cue's level rising with its own fade`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 21)
        val act1 = client.createStack("Act 1")
        val act2 = client.createStack("Act 2")
        client.createCue("a1", act1, null, mapOf("hex-1" to FORTY))
        val b1 = client.createCue("b1", act2, 3_000, mapOf("hex-1" to FORTY, "hex-2" to 200))
        assertEquals(HttpStatusCode.OK, client.send("/show/activate").status)
        client.advance()
        assertTrue(manager.isReleasing(act1))
        runBlocking { delay(900) }

        manager.deactivateStack(act1, state)
        val cutAt = controller().getEffectiveValue(21).toInt()
        controller().reset()
        awaitUntil("b1's fade to end") { state.show.fxEngine.cueLayer.fadeWeightOf(b1) >= 1.0 }

        val after = controller().writesTo(21).map { it.toInt() }
        assertEquals(200, controller().getEffectiveValue(21).toInt())
        assertTrue(cutAt in 20..140, "hex-2 part way up when Act 1 is cut, at $cutAt")
        assertTrue(after.any { it in (cutAt + 20)..180 }, "hex-2 rises on from $cutAt, not held there: $after")
        assertEquals(after.sorted(), after, "and only goes up: $after")
    }

    @Test
    fun `an advance whose GO fails still tells every session the playhead moved`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val act1 = client.createStack("Act 1")
        val act2 = client.createStack("Act 2")
        client.createCue("a1", act1, null, mapOf("hex-1" to FORTY))
        assertEquals(HttpStatusCode.OK, client.send("/show/activate").status)
        state.awaitFollowOn()
        val heard = mutableListOf<Int?>()
        val listener = object : FixturesChangeListener {
            override fun showChanged(projectId: Int, activeStackId: Int?, activeStackName: String?) { heard += activeStackId }
        }
        state.show.fixtures.registerListener(listener)
        val resp = try {
            client.send("/show/advance", """{"direction":"FORWARD"}""")
        } finally {
            state.awaitFollowOn()
            state.show.fixtures.unregisterListener(listener)
        }

        assertEquals(HttpStatusCode.BadRequest, resp.status, resp.bodyAsText())
        assertEquals(listOf<Int?>(act2), heard)
    }

    private companion object {
        /** 40 % of a dimmer's 255. */
        const val FORTY = 102
    }
}
