package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.auth.AuthenticatedUser
import uk.me.cormack.lighting7.models.DaoBuskBank
import uk.me.cormack.lighting7.models.DaoBuskColumn
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPage
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `get_busk_pads` and `set_busk_pads` (moving-head-fx plan D17, busk-surface-mcp plan D3). */
class McpBuskPadsTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }

    private fun call(name: String, arguments: String): ToolExecutionResult = runBlocking {
        tools.executeTool(name, Json.parseToJsonElement(arguments).jsonObject)
    }

    private fun ok(name: String, arguments: String): JsonObject {
        val result = call(name, arguments)
        assertTrue(result.success, "$name: ${result.result}")
        return Json.parseToJsonElement(result.result).jsonObject
    }

    private data class Layout(val pageId: Int, val bankA: Int, val bankB: Int)

    /** One page of one column holding two banks, as the desk lays them out. */
    private fun layout(): Layout = transaction(state.database) {
        val page = DaoBuskPage.new { project = DaoProject[projectId]; name = "Songs"; sortOrder = 0 }
        val column = DaoBuskColumn.new { this.page = page; row = 0; sortOrder = 0; width = 12 }
        val a = DaoBuskBank.new { this.column = column; sortOrder = 0; name = "Looks"; solo = false; flow = "WRAP" }
        val b = DaoBuskBank.new { this.column = column; sortOrder = 1; name = "Moments"; solo = true; flow = "WRAP" }
        Layout(page.id.value, a.id.value, b.id.value)
    }

    private fun lookId(name: String): Int = transaction(state.database) {
        uk.me.cormack.lighting7.models.DaoLook.new { project = DaoProject[projectId]; this.name = name }.id.value
    }

    private fun cueId(name: String): Int = ok("create_cue", """{"name":"$name"}""")["cueId"]!!.jsonPrimitive.int

    private fun pads(page: JsonObject, bankId: Int): List<JsonObject> =
        page["rows"]!!.jsonArray.flatMap { it.jsonObject["columns"]!!.jsonArray }
            .flatMap { it.jsonObject["banks"]!!.jsonArray }.map { it.jsonObject }
            .single { it["bankId"]!!.jsonPrimitive.int == bankId }["pads"]!!.jsonArray.map { it.jsonObject }

    private fun onlyPage(answer: JsonObject): JsonObject = answer["pages"]!!.jsonArray.single().jsonObject

    @Test
    fun `set_busk_pads adds, replaces and removes pads, and get_busk_pads reads them back`() {
        val l = layout()
        val warm = lookId("Warm")
        val cool = lookId("Cool")
        val storm = cueId("Storm")
        val song = ok("create_cue_stack", """{"name":"Song","inRunningOrder":false}""")["stackId"]!!.jsonPrimitive.int
        val changed = mutableListOf<List<Int>>()
        state.show.fixtures.registerListener(object : FixturesChangeListener {
            override fun buskLayoutChanged(pageIds: List<Int>) { changed += pageIds }
        })

        val added = onlyPage(
            ok(
                "set_busk_pads",
                """{"changes":[
                    {"action":"ADD","bankId":${l.bankA},"lookId":$warm},
                    {"action":"ADD","bankId":${l.bankA},"lookId":$cool},
                    {"action":"ADD","bankId":${l.bankB},"cueId":$storm},
                    {"action":"ADD","bankId":${l.bankB},"cueStackId":$song}
                ]}""",
            ),
        )
        assertEquals(listOf(listOf(l.pageId)), changed, "one broadcast for the page")
        assertEquals(listOf("Warm", "Cool"), pads(added, l.bankA).map { it["name"]!!.jsonPrimitive.content }, "appended in order")
        assertEquals(listOf("CUE", "CUE_STACK"), pads(added, l.bankB).map { it["kind"]!!.jsonPrimitive.content })
        val (warmPad, coolPad) = pads(added, l.bankA).map { it["padId"]!!.jsonPrimitive.int }

        ok("set_busk_pads", """{"changes":[{"action":"REPLACE","padId":$coolPad,"cueId":$storm},{"action":"REMOVE","padId":$warmPad}]}""")

        val read = onlyPage(ok("get_busk_pads", "{}"))
        val bankA = pads(read, l.bankA)
        assertEquals(listOf(coolPad), bankA.map { it["padId"]!!.jsonPrimitive.int }, "the removed pad is gone")
        assertEquals(storm, bankA.single()["cueId"]!!.jsonPrimitive.int, "and the other presses the cue now")
        transaction(state.database) {
            assertEquals(0, DaoBuskPad[coolPad].sortOrder, "the bank closes up")
        }
    }

    @Test
    fun `set_busk_pads places the arm pad by its function, get_busk_pads reports it held while armed, and an unknown function is refused`() {
        val l = layout()
        val pad = pads(onlyPage(ok("set_busk_pads", """{"changes":[{"action":"ADD","bankId":${l.bankA},"function":"effectsArm"}]}""")), l.bankA).single()
        assertEquals(listOf("DESK_FUNCTION", "effectsArm", "Arm pyro"), listOf("kind", "function", "name").map { pad[it]!!.jsonPrimitive.content })
        assertEquals("false", pad["held"]!!.jsonPrimitive.content)

        state.effectsService.arm()
        assertEquals("true", pads(onlyPage(ok("get_busk_pads", "{}")), l.bankA).single()["held"]!!.jsonPrimitive.content)
        state.effectsService.disarm("test")

        val unknown = call("set_busk_pads", """{"changes":[{"action":"ADD","bankId":${l.bankA},"function":"blackout"}]}""")
        assertFalse(unknown.success)
        assertTrue("changes[0].function must be one of effectsArm" in unknown.description, unknown.description)
        val both = call("set_busk_pads", """{"changes":[{"action":"ADD","bankId":${l.bankA},"function":"effectsArm","lookId":${lookId("Warm")}}]}""")
        assertFalse(both.success)
        assertTrue("exactly one of paletteId, lookId, cueId, cueStackId or function" in both.description, both.description)
    }

    private fun ids(page: JsonObject, bankId: Int): List<Int> = pads(page, bankId).map { it["padId"]!!.jsonPrimitive.int }

    @Test
    fun `an ADD lands at its position and a MOVE reorders a bank, crosses banks and crosses pages`() {
        val l = layout()
        val (a, b, c) = listOf("A", "B", "C").map { lookId(it) }
        val first = onlyPage(
            ok(
                "set_busk_pads",
                """{"changes":[
                    {"action":"ADD","bankId":${l.bankA},"lookId":$a},
                    {"action":"ADD","bankId":${l.bankA},"lookId":$b},
                    {"action":"ADD","bankId":${l.bankA},"lookId":$c,"position":0}
                ]}""",
            ),
        )
        assertEquals(listOf("C", "A", "B"), pads(first, l.bankA).map { it["name"]!!.jsonPrimitive.content }, "C went in at 0")
        val (padC, padA, padB) = ids(first, l.bankA)

        val moved = onlyPage(
            ok(
                "set_busk_pads",
                """{"changes":[
                    {"action":"MOVE","padId":$padB,"position":0},
                    {"action":"MOVE","padId":$padC,"bankId":${l.bankB}}
                ]}""",
            ),
        )
        assertEquals(listOf(padB, padA), ids(moved, l.bankA), "B to the front, C gone")
        assertEquals(listOf(padC), ids(moved, l.bankB), "C keeps its id in the other bank")
        transaction(state.database) {
            assertEquals(listOf(0, 1), listOf(DaoBuskPad[padB].sortOrder, DaoBuskPad[padA].sortOrder), "the old bank renumbered")
        }

        val other = transaction(state.database) {
            val page = DaoBuskPage.new { project = DaoProject[projectId]; name = "Other"; sortOrder = 1 }
            val column = DaoBuskColumn.new { this.page = page; row = 0; sortOrder = 0; width = 6 }
            DaoBuskBank.new { this.column = column; sortOrder = 0; name = "There"; solo = false; flow = "WRAP" }.id.value
        }
        val across = ok("set_busk_pads", """{"changes":[{"action":"MOVE","padId":$padA,"bankId":$other}]}""")
        assertEquals(2, across["pages"]!!.jsonArray.size, "both pages are answered")
        transaction(state.database) { assertEquals(other, DaoBuskPad[padA].bank.id.value) }
    }

    @Test
    fun `a position past the end refuses the batch and keeps nothing`() {
        val l = layout()
        val warm = lookId("Warm")
        val refused = call(
            "set_busk_pads",
            """{"changes":[{"action":"ADD","bankId":${l.bankA},"lookId":$warm},{"action":"ADD","bankId":${l.bankA},"lookId":$warm,"position":5}]}""",
        )
        assertFalse(refused.success)
        assertTrue("changes[1].position 5 is past the end" in refused.description, refused.description)
        transaction(state.database) { assertTrue(DaoBuskPad.all().empty(), "the first ADD was rolled back too") }
    }

    @Test
    fun `a palette is named by its id or its pal uuid, and a pad answers both`() {
        val l = layout()
        val (id, uuid) = transaction(state.database) {
            val palette = DaoPalette.new { project = DaoProject[projectId]; name = "Amber" }
            palette.id.value to palette.uuid
        }
        val page = onlyPage(
            ok(
                "set_busk_pads",
                """{"changes":[{"action":"ADD","bankId":${l.bankA},"paletteId":"pal:$uuid"},{"action":"ADD","bankId":${l.bankA},"paletteId":$id}]}""",
            ),
        )
        pads(page, l.bankA).forEach {
            assertEquals(id, it["paletteId"]!!.jsonPrimitive.int)
            assertEquals("pal:$uuid", it["paletteRef"]!!.jsonPrimitive.content)
        }
        val missing = call("set_busk_pads", """{"changes":[{"action":"ADD","bankId":${l.bankA},"paletteId":"pal:${UUID.randomUUID()}"}]}""")
        assertFalse(missing.success)
        assertTrue("that is not in this project" in missing.description, missing.description)
    }

    @Test
    fun `a dry run answers the page as it would be and keeps nothing`() {
        val l = layout()
        val warm = lookId("Warm")
        val changed = mutableListOf<List<Int>>()
        state.show.fixtures.registerListener(object : FixturesChangeListener {
            override fun buskLayoutChanged(pageIds: List<Int>) { changed += pageIds }
        })
        val before = state.history.entries(projectId).size
        val answer = ok("set_busk_pads", """{"dryRun":true,"changes":[{"action":"ADD","bankId":${l.bankA},"lookId":$warm}]}""")
        assertEquals("true", answer["dryRun"]!!.jsonPrimitive.content)
        assertEquals(listOf("Warm"), pads(onlyPage(answer), l.bankA).map { it["name"]!!.jsonPrimitive.content })
        transaction(state.database) { assertTrue(DaoBuskPad.all().empty(), "nothing kept") }
        assertTrue(changed.isEmpty(), "no broadcast")
        assertEquals(before, state.history.entries(projectId).size, "no History entry")
    }

    @Test
    fun `a change naming a missing record refuses the batch before any row is written`() {
        val l = layout()
        val warm = lookId("Warm")
        val runningOrder = ok("create_cue_stack", """{"name":"Act 1"}""")["stackId"]!!.jsonPrimitive.int
        val refused = call(
            "set_busk_pads",
            """{"changes":[
                {"action":"ADD","bankId":${l.bankA},"lookId":$warm},
                {"action":"ADD","bankId":${l.bankA},"paletteId":9999},
                {"action":"ADD","bankId":${l.bankB},"cueStackId":$runningOrder},
                {"action":"ADD","bankId":${l.bankB},"lookId":$warm,"cueId":1},
                {"action":"REMOVE","padId":4242},
                {"action":"ADD","bankId":7777,"lookId":8888}
            ]}""",
        )
        assertFalse(refused.success)
        listOf("palette (9999) that is not in this project", "'Act 1' is in the running order", "exactly one of", "no busk pad 4242",
            "no busk bank 7777", "look (8888) that is not in this project").forEach {
            assertTrue(it in refused.description, "names $it: ${refused.description}")
        }
        transaction(state.database) { assertTrue(DaoBuskPad.all().empty(), "nothing was written") }
    }

    @Test
    fun `get_busk_pads writes each bank's kind, and set_busk_pads refuses a pad into a Running bank`() {
        val l = layout()
        val running = transaction(state.database) {
            val column = DaoBuskBank[l.bankA].column
            DaoBuskBank.new {
                this.column = column; sortOrder = 2; name = "Running"; solo = false; flow = "WRAP"
                kind = "RUNNING"; offPageOnly = false
            }.id.value
        }
        val warm = lookId("Warm")
        ok("set_busk_pads", """{"changes":[{"action":"ADD","bankId":${l.bankA},"lookId":$warm}]}""")

        val banks = onlyPage(ok("get_busk_pads", "{}"))["rows"]!!.jsonArray.flatMap { it.jsonObject["columns"]!!.jsonArray }
            .flatMap { it.jsonObject["banks"]!!.jsonArray }.map { it.jsonObject }.associateBy { it["bankId"]!!.jsonPrimitive.int }
        assertEquals("PADS", banks.getValue(l.bankA)["kind"]!!.jsonPrimitive.content)
        assertFalse("offPageOnly" in banks.getValue(l.bankA), "a pad bank's filter is not read, so not written")
        assertEquals("RUNNING", banks.getValue(running)["kind"]!!.jsonPrimitive.content)
        assertEquals("false", banks.getValue(running)["offPageOnly"]!!.jsonPrimitive.content)

        val padId = pads(onlyPage(ok("get_busk_pads", "{}")), l.bankA).single()["padId"]!!.jsonPrimitive.int
        val refused = call(
            "set_busk_pads",
            """{"changes":[
                {"action":"ADD","bankId":$running,"lookId":$warm},
                {"action":"MOVE","padId":$padId,"bankId":$running}
            ]}""",
        )
        assertFalse(refused.success)
        listOf("changes[0]: Bank 'Running' is a Running bank", "changes[1]: Bank 'Running' is a Running bank").forEach {
            assertTrue(it in refused.description, "names $it: ${refused.description}")
        }
        transaction(state.database) {
            assertEquals(l.bankA, DaoBuskPad[padId].bank.id.value, "the pad stayed where it was")
            assertTrue(DaoBuskPad.all().none { it.bank.id.value == running })
        }
    }

    @Test
    fun `a required id sent as null is refused as missing`() {
        val refused = call("set_busk_pads", """{"changes":[{"action":"REMOVE","padId":null}]}""")
        assertFalse(refused.success)
        assertTrue("changes[0].padId is required" in refused.description, refused.description)
    }

    @Test
    fun `a null bankId beside a valid change refuses the whole batch`() {
        val l = layout()
        val warm = lookId("Warm")
        val refused = call(
            "set_busk_pads",
            """{"changes":[
                {"action":"ADD","bankId":${l.bankA},"lookId":$warm},
                {"action":"ADD","bankId":null,"lookId":$warm}
            ]}""",
        )
        assertFalse(refused.success)
        assertTrue("changes[1].bankId is required" in refused.description, refused.description)
        transaction(state.database) { assertTrue(DaoBuskPad.all().empty(), "nothing was written") }
    }

    @Test
    fun `a set_busk_pads call is one History entry`() {
        val l = layout()
        val warm = lookId("Warm")
        val claude = AuthenticatedUser(1, UUID.randomUUID(), "chris", "Chris", UserRole.ADMIN, "cloud-grant:7")
        val before = state.history.entries(projectId).size
        val answer = runBlocking {
            McpProtocol(state).handle(
                Json.parseToJsonElement(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"set_busk_pads","arguments":{"changes":[{"action":"ADD","bankId":${l.bankA},"lookId":$warm}]}}}""",
                ),
                claude,
            )
        }
        assertEquals("false", answer!!["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content, "$answer")
        assertEquals(before + 1, state.history.entries(projectId).size)
    }
}
