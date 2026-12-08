package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.auth.AuthenticatedUser
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntries
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.routes.performShowActivate
import uk.me.cormack.lighting7.routes.performShowStop
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.inStack
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Show time over MCP: `get_current_state`'s `showTime`, `get_show_runs`
 * and `set_show_run`, through the MCP server on a fixed clock. With no prompt book each stack is an act
 * (D8), and the last entry of the last stack is Down.
 */
class McpShowTimeTest : RouteIntegrationTest() {

    private class TestClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = now
    }

    private val clock = TestClock(Instant.parse("2026-12-05T19:00:00Z"))
    private val recorder get() = state.show.showRunRecorder
    private val user = AuthenticatedUser(1, UUID.randomUUID(), "tester", "Tester", UserRole.ADMIN, "test")
    private val protocol by lazy { McpProtocol(state) }
    private val entryIds = mutableMapOf<String, Int>()

    @Before
    fun seedEvening() {
        recorder.clock = clock
        transaction(state.database) {
            val project = DaoProject[projectId]
            fun stack(name: String, sort: Int) = DaoCueStack.new {
                this.project = project; this.name = name; type = CueStackType.STACK.name; sortOrder = sort
            }
            val one = stack("Act One", 0)
            val two = stack("Act Two", 1)
            for ((stack, n) in listOf(one to "1", one to "2", two to "10", two to "11")) {
                DaoCue.new { this.project = project; name = "Q$n" }.inStack(stack, cueNumber = n)
                entryIds[n] = DaoCueStackEntry.find { DaoCueStackEntries.stack eq stack.id }.maxBy { it.ordinal }.id.value
            }
        }
        state.show.fixtures.cueStackListChanged()
    }

    private fun at(time: String) { clock.now = Instant.parse(time) }

    private fun project() = transaction(state.database) { DaoProject[projectId] }

    private fun start() = runBlocking { performShowActivate(state, project()); recorder.flush() }

    private fun go(number: String) = runBlocking {
        val id = entryIds.getValue(number)
        val stack = transaction(state.database) { DaoCueStackEntry[id].stackId }
        state.show.cueStackManager.activateEntry(state, stack, id, fireEvents = true, operator = true)
        recorder.flush()
    }

    private class Answer(val isError: Boolean, val text: String) {
        fun json(): JsonObject = Json.parseToJsonElement(text).jsonObject
    }

    private fun call(name: String, arguments: String = "{}"): Answer {
        val result = runBlocking {
            protocol.handle(
                Json.parseToJsonElement("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$arguments}}"""),
                user,
            )
        }!!["result"]!!.jsonObject
        return Answer(
            result["isError"]!!.jsonPrimitive.boolean,
            result["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content,
        )
    }

    private fun showTime() = call("get_current_state", """{"include":["show_time"]}""").json()["showTime"]!!.jsonObject

    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.content

    /** Pre-show-less evening: Act One from Start, Act Two at 19:40, Down at 20:20. */
    private fun runEvening(): String {
        at("2026-12-05T19:00:00Z"); start()
        at("2026-12-05T19:40:00Z"); go("10")
        at("2026-12-05T20:20:00Z"); go("11")
        return transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.single().uuid.toString() }
    }

    @Test
    fun `the server offers the show-time tools, and only get_show_runs is read-only`() {
        val listed = runBlocking {
            protocol.handle(Json.parseToJsonElement("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""), user)
        }!!["result"]!!.jsonObject["tools"]!!.jsonArray.associateBy { it.jsonObject["name"]!!.jsonPrimitive.content }
        fun readOnly(name: String) =
            listed.getValue(name).jsonObject["annotations"]?.jsonObject?.get("readOnlyHint")?.jsonPrimitive?.boolean == true
        assertTrue(readOnly("get_show_runs"))
        assertFalse(readOnly("set_show_run"))
        val include = listed.getValue("get_current_state").jsonObject["inputSchema"]!!.jsonObject["properties"]!!
            .jsonObject["include"]!!.jsonObject["items"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue("show_time" in include)
    }

    @Test
    fun `the instructions say where show time and a run's report come from`() {
        val instructions = runBlocking {
            protocol.handle(Json.parseToJsonElement("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"""), user)
        }!!["result"]!!.jsonObject["instructions"]!!.jsonPrimitive.content
        assertTrue("act bookmarks" in instructions && "how long did Act 1 run" in instructions, instructions)
    }

    @Test
    fun `get_current_state's showTime follows the evening`() {
        val stopped = showTime()
        assertFalse(stopped["running"]!!.jsonPrimitive.boolean)
        assertNull(stopped["phase"], "a stopped show has no phase")

        at("2026-12-05T19:00:00Z"); start()
        at("2026-12-05T19:05:00Z")
        showTime().let {
            assertEquals("ACT", it.text("phase"))
            assertEquals("Act One", it.text("act"))
            assertEquals(5 * 60_000L, it["elapsedMs"]!!.jsonPrimitive.long, "as of the call, on the desk's clock")
            assertEquals(ShowRunKind.TECH.name, it.text("kind"), "a show's first run is a tech run")
            assertTrue(it["recorded"]!!.jsonPrimitive.boolean)
            assertTrue(it.text("runId") != null)
        }

        at("2026-12-05T19:40:00Z"); go("10")
        at("2026-12-05T20:20:00Z"); go("11")
        showTime().let {
            assertEquals("DOWN", it.text("phase"))
            assertEquals(80 * 60_000L, it["totalMs"]!!.jsonPrimitive.long)
            assertTrue(it["cameDown"]!!.jsonPrimitive.boolean)
        }
    }

    @Test
    fun `get_show_runs lists the runs, and one run answers with each mark's length`() {
        val uuid = runEvening()

        val listed = call("get_show_runs")
        assertFalse(listed.isError, listed.text)
        val run = listed.json()["runs"]!!.jsonArray.single().jsonObject
        assertEquals(uuid, run.text("runId"))
        assertEquals("TECH", run.text("kind"))
        assertEquals("DOWN", run.text("endedBy"))
        assertTrue(run["current"]!!.jsonPrimitive.boolean, "the clock still holds the run that came down")
        assertNull(run["marks"], "the list leaves the marks out")

        val one = call("get_show_runs", """{"runId":"$uuid"}""")
        assertFalse(one.isError, one.text)
        val marks = one.json()["marks"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("ACT", "ACT", "DOWN"), marks.map { it.text("phase") })
        assertEquals(listOf("Act One", "Act Two"), marks.take(2).map { it.text("title") })
        assertEquals(listOf(40 * 60_000L, 40 * 60_000L), marks.take(2).map { it["lengthMs"]!!.jsonPrimitive.long })
        assertEquals("10", marks[1].text("cueNumber"))

        assertTrue(call("get_show_runs", """{"runId":"${UUID.randomUUID()}"}""").isError)
        assertTrue(call("get_show_runs", """{"limit":0}""").isError)
    }

    @Test
    fun `set_show_run tags tonight's run and writes its show report, out of the show history`() {
        at("2026-12-05T19:00:00Z"); start()
        at("2026-12-05T19:05:00Z")
        val uuid = showTime().text("runId")!!

        val tagged = call("set_show_run", """{"kind":"PREVIEW","showReport":"Quiet house"}""")
        assertFalse(tagged.isError, tagged.text)
        assertEquals(uuid, tagged.json().text("runId"), "without runId, tonight's run")
        transaction(state.database) {
            val run = DaoShowRun.find { DaoShowRuns.project eq projectId }.single()
            assertEquals(ShowRunKind.PREVIEW, run.kind)
            assertEquals("Quiet house", run.showReport)
        }
        assertEquals("PREVIEW", showTime().text("kind"), "the clock reads the new type")

        val cleared = call("set_show_run", """{"runId":"$uuid","showReport":""}""")
        assertFalse(cleared.isError, cleared.text)
        assertNull(cleared.json()["showReport"])
        assertEquals("PREVIEW", cleared.json().text("kind"), "a field not given is left alone")

        assertTrue(state.history.entries(projectId).isEmpty(), "a run is a log: no history entry")
    }

    @Test
    fun `after Down, set_show_run needs the runId`() {
        val uuid = runEvening()

        val refused = call("set_show_run", """{"kind":"PREVIEW"}""")
        assertTrue(refused.isError)
        assertTrue("come down" in refused.text && "runId" in refused.text, refused.text)

        val named = call("set_show_run", """{"runId":"$uuid","kind":"PREVIEW"}""")
        assertFalse(named.isError, named.text)
        assertEquals("PREVIEW", named.json().text("kind"))
    }

    @Test
    fun `without runId, set_show_run takes a run stopped today but not one from another show day`() {
        at("2026-12-05T19:00:00Z"); start()
        at("2026-12-05T19:10:00Z"); runBlocking { performShowStop(state, project()); recorder.flush() }

        at("2026-12-05T19:20:00Z")
        val sameDay = call("set_show_run", """{"kind":"PREVIEW"}""")
        assertFalse(sameDay.isError, sameDay.text)

        at("2026-12-06T19:00:00Z")
        val nextDay = call("set_show_run", """{"kind":"PERFORMANCE"}""")
        assertTrue(nextDay.isError)
        assertTrue("another show day" in nextDay.text, nextDay.text)
        assertEquals(ShowRunKind.PREVIEW, transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.single().kind })
    }

    @Test
    fun `set_show_run refuses a runId or kind that is not a string`() {
        at("2026-12-05T19:00:00Z"); start()
        for (arguments in listOf(
            """{"runId":{"id":"x"},"kind":"PREVIEW"}""",
            """{"runId":["x"],"kind":"PREVIEW"}""",
            """{"kind":["PREVIEW"],"showReport":"x"}""",
        )) {
            val answer = call("set_show_run", arguments)
            assertTrue(answer.isError, arguments)
            assertTrue("is a string" in answer.text, answer.text)
        }
        assertEquals(ShowRunKind.TECH, transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.single().kind })
    }

    @Test
    fun `set_show_run refuses what it cannot write`() {
        val nothing = call("set_show_run", """{"kind":"PREVIEW"}""")
        assertTrue(nothing.isError)
        assertTrue("No run tonight" in nothing.text, nothing.text)

        val uuid = runEvening()
        for (arguments in listOf(
            """{"runId":"$uuid"}""",
            """{"runId":"$uuid","kind":"GALA"}""",
            """{"runId":"$uuid","showReport":"${"x".repeat(20_001)}"}""",
            """{"runId":"${UUID.randomUUID()}","kind":"PREVIEW"}""",
        )) {
            assertTrue(call("set_show_run", arguments).isError, arguments.take(60))
        }
        assertEquals(ShowRunKind.TECH, transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.single().kind })
    }

    @Test
    fun `a run that is not recorded has nothing for set_show_run to change`() {
        at("2026-12-05T19:00:00Z"); start()
        assertTrue(runBlocking { recorder.setRecording(false, null) })

        val refused = call("set_show_run", """{"kind":"PREVIEW"}""")
        assertTrue(refused.isError)
        assertTrue("not recorded" in refused.text, refused.text)
        assertFalse(showTime()["recorded"]!!.jsonPrimitive.boolean)
        assertEquals(0, call("get_show_runs").json()["runs"]!!.jsonArray.size, "a run not recorded is never listed")
        runBlocking { performShowStop(state, project()); recorder.flush() }
    }
}
