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
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.addJsonObject
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.SceneryChangeDto
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.state.SceneryService
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import uk.me.cormack.lighting7.testsupport.entryIdOf

/**
 * Scenery on cues, stacks and Looks (stage-view plan session 8), end to end over a real desk: the
 * whole-list `PUT`s and their refusals, a GO through an act moving the tabs on their own clock, GO TO
 * landing the tracked set, a stack stopping, the Next GO preview, a Look pressed in the programmer,
 * the AI's `apply_cue` and `set_scenery`, and an element delete sweeping its changes.
 */
class SceneryRoutesTest : RouteIntegrationTest() {

    private suspend fun element(client: HttpClient, body: JsonObject): Pair<Int, String> {
        val resp = client.post("/api/rest/projects/$projectId/stage-elements") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertEquals(HttpStatusCode.Created, resp.status, resp.bodyAsText())
        val dto = resp.body<StageElementDto>()
        return dto.id to dto.uuid
    }

    private suspend fun tabsAndMoon(client: HttpClient): Pair<String, String> {
        val (_, tabs) = element(client, buildJsonObject {
            put("name", "House tabs"); put("kind", "DRAPE"); put("layer", "VENUE")
            put("widthM", 8.0); put("depthM", 0.1); put("heightM", 5.0)
            putJsonObject("params") { put("role", "TABS"); put("operation", "DRAW"); putJsonObject("states") { put("open", 1.0) } }
        })
        val (_, moon) = element(client, buildJsonObject {
            put("name", "Moon"); put("kind", "OBJECT"); put("layer", "SET")
            put("positionZ", 3.0); put("widthM", 1.0); put("depthM", 0.05); put("heightM", 1.0)
            putJsonObject("params") { put("shape", "DISC"); put("flies", true); putJsonObject("states") { put("trimM", 7.0) } }
        })
        return tabs to moon
    }

    private suspend fun stack(client: HttpClient, name: String): Int =
        client.post("/api/rest/projects/$projectId/cue-stacks") {
            contentType(ContentType.Application.Json)
            setBody(NewCueStack(name = name))
        }.body<CueStackDetails>().id

    private suspend fun cue(client: HttpClient, stackId: Int, name: String, fadeMs: Long? = null): Int =
        client.post("/api/rest/projects/$projectId/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = name, cueStackId = stackId, cueNumber = name.removePrefix("Q"), fadeDurationMs = fadeMs))
        }.body<CueDetails>().id

    private fun change(elementUuid: String, state: JsonObject, transitionMs: Long? = null) = buildJsonObject {
        put("elementUuid", elementUuid)
        put("state", state)
        transitionMs?.let { put("transitionMs", it) }
    }

    private suspend fun putScenery(client: HttpClient, path: String, vararg items: JsonObject): HttpResponse =
        client.put("/api/rest/projects/$projectId/$path/scenery") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { putJsonArray("scenery") { items.forEach { add(it) } } })
        }

    private fun open(v: Double) = buildJsonObject { put("open", v) }
    private fun trim(v: Double) = buildJsonObject { put("trimM", v) }

    /** The live entry for [uuid], once every recompute queued so far has run (they run on the service's worker). */
    private fun entry(uuid: String): SceneryService.Entry {
        state.sceneryService.awaitIdle()
        return state.sceneryService.frame.value.entries.single { it.elementUuid.toString() == uuid }
    }

    /** The service recomputes off the programmer's layer flow on a coroutine: wait for it. */
    private fun awaitEntry(uuid: String, predicate: (SceneryService.Entry) -> Boolean) = runBlocking {
        repeat(100) {
            if (state.sceneryService.frame.value.entries.any { it.elementUuid.toString() == uuid && predicate(it) }) return@runBlocking
            delay(20)
        }
        error("scenery for $uuid never matched: ${state.sceneryService.frame.value}")
    }

    @Test
    fun `a write is checked against each element's kind, every problem at once, and touches nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, moon) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")

        val refused = putScenery(
            client, "cues/$q1",
            change(tabs, trim(3.0)),
            change(moon, open(0.5)),
            change(moon, buildJsonObject { put("visible", false) }),
            change("00000000-0000-0000-0000-000000000000", open(0.0)),
            change(tabs, buildJsonObject { put("open", 2.0) }),
        )
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        val text = refused.bodyAsText()
        for (expected in listOf(
            "trimM is a flown piece's",
            "open is a drawn drape's",
            "names an element this list already names",
            "names no stage element in this project",
            "open must be between 0.0 and 1.0",
        )) assertTrue(expected in text, "'$expected' in $text")

        val stackRefused = putScenery(client, "cue-stacks/$s", change(tabs, open(0.0), transitionMs = 4000))
        assertEquals(HttpStatusCode.BadRequest, stackRefused.status)
        assertTrue("a cue stack's scenery has no clock" in stackRefused.bodyAsText())

        val details = client.get("/api/rest/projects/$projectId/cues/$q1").body<CueDetails>()
        assertTrue(details.scenery.isEmpty(), "a refused write wrote nothing")

        val ok = putScenery(client, "cues/$q1", change(tabs, open(0.0), transitionMs = 4000))
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        val first = ok.body<List<SceneryChangeDto>>().single()
        assertEquals(4000L, first.transitionMs)
        // A re-save keeps the row, so an unchanged list exports byte-for-byte as before.
        val again = putScenery(client, "cues/$q1", change(tabs, open(0.0), transitionMs = 4000)).body<List<SceneryChangeDto>>().single()
        assertEquals(first.uuid, again.uuid)
    }

    @Test
    fun `the stack list carries each cue's own changes, and a cue scenery write announces the list`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, moon) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        val q2 = cue(client, s, "Q2")
        var announced = 0
        val listener = object : FixturesChangeListener {
            override fun cueStackListChanged() { announced++ }
        }
        state.show.fixtures.registerListener(listener)
        try {
            assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q2", change(moon, trim(3.0), transitionMs = 4000), change(tabs, open(0.0))).status)
            assertTrue(announced > 0, "a cue scenery write fires cueStackListChanged — the list carries it")
        } finally {
            state.show.fixtures.unregisterListener(listener)
        }

        val listed = client.get("/api/rest/projects/$projectId/cue-stacks")
        val stackDto = listed.body<List<CueStackDetails>>().single { it.id == s }
        val byId = stackDto.cues.associateBy { it.id }
        assertTrue(byId.getValue(q1).scenery.isEmpty())
        val own = byId.getValue(q2).scenery
        assertEquals(listOf(moon, tabs), own.map { it.elementUuid }, "the cue's own order")
        assertEquals(4000L, own.first().transitionMs)
        assertEquals(null, own.last().transitionMs, "a change on the cue's clock")
        // An empty list is on the wire, not left out (`@EncodeDefault(ALWAYS)`).
        val raw = Json.parseToJsonElement(listed.bodyAsText()).jsonArray
            .single { it.jsonObject["id"]!!.jsonPrimitive.int == s }.jsonObject["cues"]!!.jsonArray
            .single { it.jsonObject["id"]!!.jsonPrimitive.int == q1 }.jsonObject
        assertEquals(JsonArray(emptyList()), raw["scenery"], "Q1's empty list is sent: $raw")
    }

    @Test
    fun `GO through an act moves the tabs on their own clock, GO TO lands the tracked set, stop lets go`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, moon) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        val q2 = cue(client, s, "Q2", fadeMs = 1500)
        val q3 = cue(client, s, "Q3")
        val q4 = cue(client, s, "Q4")
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q1", change(tabs, open(0.0))).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q2", change(tabs, open(1.0), transitionMs = 4000)).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q3", change(moon, trim(3.0), transitionMs = 6000)).status)

        client.post("/api/rest/projects/$projectId/cue-stacks/$s/activate") {
            contentType(ContentType.Application.Json)
            setBody(ActivateCueStackRequest(entryId = state.entryIdOf(q1)))
        }
        assertEquals(0.0, entry(tabs).state.open, "Q1 closes the tabs")
        assertEquals(7.0, entry(moon).state.trimM, "the moon is out")

        // The Next GO preview: Q2's tabs, drawn over Q2's own 4 s, from where they are now.
        val preview = client.get("/api/rest/projects/$projectId/cue-stacks/$s/preview").body<PreviewCueResponse>()
        val previewTabs = preview.scenery.single { it.elementUuid == tabs }
        assertEquals(1.0, previewTabs.state["open"]!!.jsonPrimitive.content.toDouble())
        assertEquals(0.0, previewTabs.from["open"]!!.jsonPrimitive.content.toDouble())
        assertEquals(4000L, previewTabs.durationMs)
        assertEquals(0.0, entry(tabs).state.open, "a preview moves nothing")

        client.post("/api/rest/projects/$projectId/cue-stacks/$s/advance") {
            contentType(ContentType.Application.Json)
            setBody(AdvanceCueStackRequest(direction = "FORWARD"))
        }
        val drawing = entry(tabs)
        assertEquals(1.0 to 0.0, drawing.state.open to drawing.from.open)
        assertEquals(4000L, drawing.durationMs, "the tabs' own clock, not the cue's 1.5 s fade")

        client.post("/api/rest/projects/$projectId/cue-stacks/$s/go-to") {
            contentType(ContentType.Application.Json)
            setBody(GoToCueRequest(entryId = state.entryIdOf(q4)))
        }
        assertEquals(1.0, entry(tabs).state.open, "Q4 leaves the tabs where Q2 put them")
        assertEquals(3.0, entry(moon).state.trimM, "GO TO Q4 lands Q3's moon")
        assertEquals(0L, entry(moon).durationMs, "a change the GO'd cue did not make lands, not flies")

        client.post("/api/rest/projects/$projectId/cue-stacks/$s/deactivate")
        assertEquals(1.0, entry(tabs).state.open, "back to the tabs' base")
        assertEquals(7.0, entry(moon).state.trimM, "back to the moon's base")

        val card = client.get("/api/rest/projects/$projectId/cues/$q4").body<CueDetails>()
        val tracked = card.trackedScenery.associateBy { it.elementName }
        assertEquals("2", tracked.getValue("House tabs").fromCueLabel)
        assertEquals("3", tracked.getValue("Moon").fromCueLabel)
    }

    @Test
    fun `a Stop straight behind a GO leaves the scenery stopped`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, _) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q1", change(tabs, open(0.0))).status)
        val held = CountDownLatch(1)
        state.followOn.submit("held") { held.await(10, TimeUnit.SECONDS) }

        state.show.cueStackManager.activateEntry(state, s, state.entryIdOf(q1))
        state.show.cueStackManager.deactivateStack(s, state)
        assertEquals(1.0, state.sceneryService.frame.value.entries.single { it.elementUuid.toString() == tabs }.state.open)
        held.countDown()

        assertEquals(1.0, entry(tabs).state.open, "back to the tabs' base")
    }

    @Test
    fun `a Look pressed in the programmer flies its piece in over the stack, and out again`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (_, moon) = tabsAndMoon(client)
        val lookId = client.post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("name", "Night") })
        }.body<JsonObject>()["id"]!!.jsonPrimitive.content.toInt()
        assertEquals(HttpStatusCode.OK, putScenery(client, "looks/$lookId", change(moon, trim(3.0))).status)
        val look = transaction(state.database) { DaoLook[lookId].let { LayerSource.look(it.id.value, it.uuid, it.name) } }

        val (layer, _) = state.show.programmerLayerStack.add(look)
        awaitEntry(moon) { it.state.trimM == 3.0 }
        state.show.programmerLayerStack.remove(layer.layerId)
        awaitEntry(moon) { it.state.trimM == 7.0 }
    }

    @Test
    fun `a Look that only carries scenery presses with no selection, and its pad's second press takes it off`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (_, moon) = tabsAndMoon(client)
        val lookId = client.post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("name", "Night") })
        }.body<JsonObject>()["id"]!!.jsonPrimitive.content.toInt()
        assertEquals(HttpStatusCode.OK, putScenery(client, "looks/$lookId", change(moon, trim(3.0))).status)

        suspend fun press(families: List<String>? = null) = client.post("/api/rest/projects/$projectId/looks/$lookId/toggle") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                putJsonArray("targets") {}
                families?.let { f -> putJsonArray("families") { f.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } } }
            })
        }
        val on = press(families = listOf("COLOUR"))
        assertEquals(HttpStatusCode.OK, on.status, on.bodyAsText())
        assertTrue("applied" in on.bodyAsText())
        awaitEntry(moon) { it.state.trimM == 3.0 }
        val off = press()
        assertTrue("removed" in off.bodyAsText(), off.bodyAsText())
        awaitEntry(moon) { it.state.trimM == 7.0 }
    }

    @Test
    fun `the AI's apply_cue goes through the same hook, and set_scenery writes as the route does`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, _) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        val tools = AiTools(state)

        val set = tools.executeTool("set_scenery", buildJsonObject {
            put("cueId", q1)
            putJsonArray("scenery") { addJsonObject { put("element", "house tabs"); put("open", 0.0); put("transitionSeconds", 2.5) } }
        })
        assertTrue(set.success, set.description)
        val refused = tools.executeTool("set_scenery", buildJsonObject {
            put("stackId", s)
            putJsonArray("scenery") { addJsonObject { put("element", "Moon"); put("open", 0.0) } }
        })
        assertTrue(!refused.success && "open is a drawn drape's" in refused.description, refused.description)
        val look: LookDetails = client.post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(CreateLookRequest(name = "Night"))
        }.body()
        val layering: CueDetails = client.post("/api/rest/projects/$projectId/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = "Layers it", layers = listOf(CueLayerDto(lookId = look.id))))
        }.body()
        val counted = tools.executeTool("set_scenery", buildJsonObject {
            put("lookId", look.id)
            putJsonArray("scenery") { addJsonObject { put("element", "house tabs"); put("open", 0.0) } }
        })
        assertTrue(counted.success, counted.description)
        val impact = Json.parseToJsonElement(counted.result).jsonObject.getValue("impact").jsonObject
        assertEquals(listOf(layering.id), impact.getValue("changed").jsonArray.map { it.jsonObject.getValue("cueId").jsonPrimitive.int })
        // The write's own recompute, still queued, would otherwise read the applied cue and snap it.
        state.sceneryService.awaitIdle()

        val applied = tools.executeTool("apply_cue", buildJsonObject { put("cueId", q1) })
        assertTrue(applied.success, applied.description)
        assertEquals(0.0, entry(tabs).state.open)
        assertEquals(2500L, entry(tabs).durationMs)

        tools.executeTool("stop_cue", buildJsonObject { put("cueId", q1) })
        assertEquals(1.0, entry(tabs).state.open, "a stopped applied cue lets its scenery go")
    }

    /**
     * Two GOs that land before the worker has read the first — a quick double press, an auto-follow
     * right behind a GO. The first run already sees the second cue live, so it is the run that starts
     * that cue's moves, on that cue's clocks; judged against the first cue, the moon would snap there
     * and the second run would find nothing left to move.
     */
    @Test
    fun `a second GO queued behind the first still flies on its own clock`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, moon) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        val q2 = cue(client, s, "Q2")
        val q3 = cue(client, s, "Q3")
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q2", change(tabs, open(0.0), transitionMs = 4000)).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q3", change(moon, trim(3.0), transitionMs = 6000)).status)
        client.post("/api/rest/projects/$projectId/cue-stacks/$s/activate") {
            contentType(ContentType.Application.Json)
            setBody(ActivateCueStackRequest(entryId = state.entryIdOf(q1)))
        }
        assertEquals(7.0, entry(moon).state.trimM)

        val release = state.sceneryService.holdWorker()
        repeat(2) {
            client.post("/api/rest/projects/$projectId/cue-stacks/$s/advance") {
                contentType(ContentType.Application.Json)
                setBody(AdvanceCueStackRequest(direction = "FORWARD"))
            }
        }
        release()
        val flying = entry(moon)
        assertEquals(3.0 to 7.0, flying.state.trimM to flying.from.trimM)
        assertEquals(6000L, flying.durationMs, "Q3's moon flies on Q3's clock")
        assertEquals(0.0, entry(tabs).state.open, "Q2's tabs, overtaken, land")
    }

    /**
     * An edit whose recompute is still queued when a GO lands. That run reads the stack as the GO
     * left it, but it is not the GO's run: were it to resolve the new cue, its moves would snap there
     * and the GO's own run would find nothing left to move.
     */
    @Test
    fun `an edit queued ahead of a GO leaves the GO's moves to the GO`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, _) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        val q2 = cue(client, s, "Q2")
        client.post("/api/rest/projects/$projectId/cue-stacks/$s/activate") {
            contentType(ContentType.Application.Json)
            setBody(ActivateCueStackRequest(entryId = state.entryIdOf(q1)))
        }
        state.sceneryService.awaitIdle()

        val release = state.sceneryService.holdWorker()
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q2", change(tabs, open(0.0), transitionMs = 4000)).status)
        client.post("/api/rest/projects/$projectId/cue-stacks/$s/advance") {
            contentType(ContentType.Application.Json)
            setBody(AdvanceCueStackRequest(direction = "FORWARD"))
        }
        release()
        val drawing = entry(tabs)
        assertEquals(0.0 to 1.0, drawing.state.open to drawing.from.open)
        assertEquals(4000L, drawing.durationMs, "Q2's tabs draw on Q2's clock")
    }

    @Test
    fun `two stacks that go in one burst each fly on their own cue's clock`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, moon) = tabsAndMoon(client)
        val a = stack(client, "Act 1")
        val a1 = cue(client, a, "Q1")
        val a2 = cue(client, a, "Q2")
        val b = stack(client, "Effects")
        val b1 = cue(client, b, "Q1")
        val b2 = cue(client, b, "Q2")
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$a2", change(tabs, open(0.0), transitionMs = 4000)).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$b2", change(moon, trim(3.0), transitionMs = 6000)).status)
        for ((stackId, cueId) in listOf(a to a1, b to b1)) {
            client.post("/api/rest/projects/$projectId/cue-stacks/$stackId/activate") {
                contentType(ContentType.Application.Json)
                setBody(ActivateCueStackRequest(entryId = state.entryIdOf(cueId)))
            }
        }
        state.sceneryService.awaitIdle()

        val release = state.sceneryService.holdWorker()
        for (stackId in listOf(a, b)) {
            client.post("/api/rest/projects/$projectId/cue-stacks/$stackId/advance") {
                contentType(ContentType.Application.Json)
                setBody(AdvanceCueStackRequest(direction = "FORWARD"))
            }
        }
        release()
        assertEquals(4000L, entry(tabs).durationMs, "Act 1's tabs on its Q2's clock")
        assertEquals(6000L, entry(moon).durationMs, "the effects stack's moon on its Q2's clock")
    }

    @Test
    fun `an edit queued ahead of the AI's apply_cue leaves the cue's moves to the apply`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, _) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        val tools = AiTools(state)
        state.sceneryService.awaitIdle()

        val release = state.sceneryService.holdWorker()
        val set = tools.executeTool("set_scenery", buildJsonObject {
            put("cueId", q1)
            putJsonArray("scenery") { addJsonObject { put("element", "house tabs"); put("open", 0.0); put("transitionSeconds", 2.5) } }
        })
        assertTrue(set.success, set.description)
        val applied = tools.executeTool("apply_cue", buildJsonObject { put("cueId", q1) })
        assertTrue(applied.success, applied.description)
        release()
        val drawing = entry(tabs)
        assertEquals(0.0 to 1.0, drawing.state.open to drawing.from.open)
        assertEquals(2500L, drawing.durationMs)
    }

    /**
     * A hook fired from inside a transaction — a stack delete calls `deactivateStack` inside its own —
     * while another thread is reading for a preview. The pool is one connection, so a hook that
     * waited on a lock the reader held while the reader waited for that connection would stall both
     * until Hikari gave up. The hook only queues, and the reader holds no lock while it reads.
     */
    @Test
    fun `a hook fired inside a transaction does not wait on a preview reading beside it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, _) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q1", change(tabs, open(0.0))).status)

        val holding = java.util.concurrent.CountDownLatch(1)
        val readerStarted = java.util.concurrent.CountDownLatch(1)
        var hookMs = -1L
        val holder = Thread {
            transaction(state.database) {
                holding.countDown()
                readerStarted.await()
                Thread.sleep(200) // let the reader reach the pool
                val started = System.nanoTime()
                state.sceneryService.onStackStopped(s)
                hookMs = (System.nanoTime() - started) / 1_000_000
            }
        }
        holder.start()
        holding.await()
        val reader = Thread {
            readerStarted.countDown()
            state.sceneryService.preview(s, state.entryIdOf(q1), q1)
        }
        reader.start()
        holder.join(20_000)
        reader.join(20_000)
        assertTrue(hookMs in 0..2000, "the hook returned in ${hookMs} ms")
        assertEquals(1.0, entry(tabs).state.open, "and the recompute it queued still ran")
    }

    @Test
    fun `an element's scenery read lists every owner that moves it, in show order`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (tabs, moon) = tabsAndMoon(client)
        val act2 = stack(client, "Act 2")
        val act1 = stack(client, "Act 1")
        // Act 2 was made first; put it after Act 1 in the show.
        client.post("/api/rest/projects/$projectId/cue-stacks/reorder") {
            contentType(ContentType.Application.Json)
            setBody(ReorderStacksRequest(stackIds = listOf(act1, act2)))
        }
        val q1 = cue(client, act1, "Q1")
        val q2 = cue(client, act1, "Q2")
        val q9 = cue(client, act2, "Q9")
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q9", change(moon, trim(3.0))).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q2", change(moon, trim(7.0), transitionMs = 4000)).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q1", change(tabs, open(0.0))).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "cue-stacks/$act1", change(moon, buildJsonObject { put("visible", false) })).status)
        suspend fun look(name: String) = client.post("/api/rest/projects/$projectId/looks") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("name", name) })
        }.body<JsonObject>()["id"]!!.jsonPrimitive.content.toInt()
        val night = look("night")
        val dusk = look("Dusk")
        assertEquals(HttpStatusCode.OK, putScenery(client, "looks/$night", change(moon, trim(3.0))).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "looks/$dusk", change(moon, trim(5.0))).status)
        // A loose cue moves it too, when pressed: after the stacks', under no stack.
        val loose = client.post("/api/rest/projects/$projectId/cues") {
            contentType(ContentType.Application.Json)
            setBody(NewCue(name = "Moonrise"))
        }.body<CueDetails>().id
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$loose", change(moon, trim(4.0))).status)

        val moonId = client.get("/api/rest/projects/$projectId/stage-elements").body<List<StageElementDto>>().single { it.uuid == moon }.id
        val resp = client.get("/api/rest/projects/$projectId/stage-elements/$moonId/scenery")
        assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
        val read = resp.body<ElementSceneryDto>()

        // Act 1's Q2 before Act 2's Q9: the stacks' order, not the rows'. Q1 moves only the tabs.
        assertEquals(listOf(q2 to "2", q9 to "9", loose to "Moonrise"), read.cues.map { it.cueId to it.label })
        assertEquals(listOf(act1, act2, null), read.cues.map { it.stackId })
        assertEquals(4000L, read.cues.first().transitionMs)
        assertEquals(null, read.cues[1].transitionMs, "no clock of its own: moves with the cue's fade")
        assertEquals("7.0", read.cues.first().state["trimM"]!!.jsonPrimitive.content)
        assertEquals(listOf(act1 to "Act 1"), read.sets.map { it.stackId to it.name })
        assertEquals("false", read.sets.single().state["visible"]!!.jsonPrimitive.content)
        assertEquals(listOf(dusk to "Dusk", night to "night"), read.looks.map { it.lookId to it.name }, "Looks by name, any case")

        // The tabs: one cue, and no set or Look.
        val tabsId = client.get("/api/rest/projects/$projectId/stage-elements").body<List<StageElementDto>>().single { it.uuid == tabs }.id
        val tabsRead = client.get("/api/rest/projects/$projectId/stage-elements/$tabsId/scenery").body<ElementSceneryDto>()
        assertEquals(listOf(q1), tabsRead.cues.map { it.cueId })
        assertTrue(tabsRead.sets.isEmpty() && tabsRead.looks.isEmpty())

        // A piece nothing moves answers three empty lists, not a 404.
        val (sofaId, _) = element(client, buildJsonObject {
            put("name", "Sofa"); put("kind", "OBJECT"); put("layer", "SET")
            put("widthM", 2.0); put("depthM", 0.9); put("heightM", 0.8)
        })
        val sofaRead = client.get("/api/rest/projects/$projectId/stage-elements/$sofaId/scenery")
        assertEquals(HttpStatusCode.OK, sofaRead.status, sofaRead.bodyAsText())
        val sofa = sofaRead.body<ElementSceneryDto>()
        assertTrue(sofa.cues.isEmpty() && sofa.sets.isEmpty() && sofa.looks.isEmpty())

        assertEquals(
            HttpStatusCode.NotFound,
            client.get("/api/rest/projects/$projectId/stage-elements/999999/scenery").status,
        )
    }

    @Test
    fun `deleting an element sweeps its scenery, and announces the lists that carried it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (_, moon) = tabsAndMoon(client)
        val s = stack(client, "Act 1")
        val q1 = cue(client, s, "Q1")
        assertEquals(HttpStatusCode.OK, putScenery(client, "cues/$q1", change(moon, trim(3.0))).status)
        assertEquals(HttpStatusCode.OK, putScenery(client, "cue-stacks/$s", change(moon, buildJsonObject { put("visible", false) })).status)

        val moonId = client.get("/api/rest/projects/$projectId/stage-elements").body<List<StageElementDto>>().single { it.uuid == moon }.id
        val announced = mutableListOf<String>()
        val listener = object : FixturesChangeListener {
            override fun cueListChanged() { announced += "cues" }
            override fun cueStackListChanged() { announced += "stacks" }
            override fun lookListChanged() { announced += "looks" }
        }
        state.show.fixtures.registerListener(listener)
        try {
            assertEquals(HttpStatusCode.NoContent, client.delete("/api/rest/projects/$projectId/stage-elements/$moonId").status)
        } finally {
            state.show.fixtures.unregisterListener(listener)
        }
        // Every list that carried a swept row is announced, so no window keeps editing a row for an
        // element that is gone (a whole-list PUT naming one is refused).
        assertTrue(announced.containsAll(listOf("cues", "stacks", "looks")), "announced $announced")

        assertTrue(client.get("/api/rest/projects/$projectId/cues/$q1").body<CueDetails>().scenery.isEmpty())
        val stackDto = client.get("/api/rest/projects/$projectId/cue-stacks/$s").body<CueStackDetails>()
        assertTrue(stackDto.scenery.isEmpty())
        assertTrue(stackDto.cues.single { it.id == q1 }.scenery.isEmpty(), "the stack list's cue entry lost its row too")
    }

    @Test
    fun `deleting an element no change names announces only the element list`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (_, moon) = tabsAndMoon(client)
        val moonId = client.get("/api/rest/projects/$projectId/stage-elements").body<List<StageElementDto>>().single { it.uuid == moon }.id
        var cueLists = 0
        val listener = object : FixturesChangeListener {
            override fun cueStackListChanged() { cueLists++ }
        }
        state.show.fixtures.registerListener(listener)
        try {
            assertEquals(HttpStatusCode.NoContent, client.delete("/api/rest/projects/$projectId/stage-elements/$moonId").status)
        } finally {
            state.show.fixtures.unregisterListener(listener)
        }
        assertEquals(0, cueLists)
    }
}
