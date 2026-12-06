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
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `set_busk_layout` (busk-surface-mcp plan D2, D4). */
class McpBuskLayoutTest : RouteIntegrationTest() {

    private val tools by lazy { AiTools(state) }

    private fun call(arguments: String): ToolExecutionResult = runBlocking {
        tools.executeTool("set_busk_layout", Json.parseToJsonElement(arguments).jsonObject)
    }

    private fun ok(arguments: String): JsonObject {
        val result = call(arguments)
        assertTrue(result.success, result.result)
        return Json.parseToJsonElement(result.result).jsonObject
    }

    private fun lookId(name: String): Int = transaction(state.database) {
        DaoLook.new { project = DaoProject[projectId]; this.name = name }.id.value
    }

    private fun page(answer: JsonObject, name: String): JsonObject =
        answer["pages"]!!.jsonArray.map { it.jsonObject }.single { it["name"]!!.jsonPrimitive.content == name }

    private fun rows(page: JsonObject) = page["rows"]!!.jsonArray.map { row -> row.jsonObject["columns"]!!.jsonArray.map { it.jsonObject } }

    private fun banks(column: JsonObject) = column["banks"]!!.jsonArray.map { it.jsonObject }

    private fun names(objects: List<JsonObject>) = objects.map { it["name"]!!.jsonPrimitive.content }

    private fun id(obj: JsonObject, field: String) = obj[field]!!.jsonPrimitive.int

    private fun pageNames(): List<String> = transaction(state.database) {
        DaoBuskPage.all().sortedBy { it.sortOrder }.map { it.name }
    }

    @Test
    fun `a page is created filled, then its rows, columns and banks are added, moved, edited and deleted`() {
        val warm = lookId("Warm")
        val cool = lookId("Cool")
        val created = ok(
            """{"operations":[{"op":"CREATE_PAGE","name":"Act 1","rows":[
                {"columns":[{"width":6,"banks":[{"name":"Looks","pads":[{"lookId":$warm},{"lookId":$cool}]}]},
                            {"width":6,"banks":[{"name":"Moments","solo":true,"flow":"COLUMN"}]}]}
            ]}]}""",
        )
        val act = page(created, "Act 1")
        val pageId = id(act, "pageId")
        assertEquals(listOf(pageId), created["createdPageIds"]!!.jsonArray.map { it.jsonPrimitive.int })
        val (looksColumn, momentsColumn) = rows(act).single()
        val looks = banks(looksColumn).single()
        val moments = banks(momentsColumn).single()
        assertEquals(listOf("Warm", "Cool"), names(looks["pads"]!!.jsonArray.map { it.jsonObject }))
        assertEquals("COLUMN", moments["flow"]!!.jsonPrimitive.content)

        val edited = page(
            ok(
                """{"operations":[
                    {"op":"ADD_ROW","pageName":"Act 1","position":0,"columns":[{"width":12,"banks":[{"name":"Top"}]}]},
                    {"op":"ADD_COLUMN","pageId":$pageId,"row":1,"position":1,"width":3,"banks":[{"name":"Middle"}]},
                    {"op":"SET_COLUMN","columnId":${id(momentsColumn, "columnId")},"width":4},
                    {"op":"ADD_BANK","columnId":${id(looksColumn, "columnId")},"position":0,"name":"Specials","solo":true},
                    {"op":"SET_BANK","bankId":${id(moments, "bankId")},"name":"Cues","flow":"SCROLL"},
                    {"op":"MOVE_ROW","pageId":$pageId,"row":0,"position":1}
                ]}""",
            ),
            "Act 1",
        )
        val (first, second) = rows(edited)
        assertEquals(listOf(6, 3, 4), first.map { id(it, "width") }, "the original row, with Middle at 1 and Moments narrowed")
        assertEquals(listOf("Specials", "Looks"), names(banks(first[0])))
        assertEquals(listOf("Middle"), names(banks(first[1])))
        assertEquals("Cues", names(banks(first[2])).single())
        assertEquals("SCROLL", banks(first[2]).single()["flow"]!!.jsonPrimitive.content)
        assertEquals(listOf("Top"), names(banks(second.single())), "the new row moved below")
        assertEquals(id(looks, "bankId"), id(banks(first[0])[1], "bankId"), "an existing bank keeps its id")

        val pruned = page(
            ok(
                """{"operations":[
                    {"op":"SET_BANK","bankId":${id(looks, "bankId")},"columnId":${id(momentsColumn, "columnId")},"position":0},
                    {"op":"DELETE_BANK","bankId":${id(banks(first[0])[0], "bankId")}},
                    {"op":"DELETE_ROW","pageId":$pageId,"row":1},
                    {"op":"SET_COLUMN","columnId":${id(first[1], "columnId")},"row":0,"newRow":true}
                ]}""",
            ),
            "Act 1",
        )
        val prunedRows = rows(pruned)
        assertEquals(listOf(listOf("Middle"), listOf("Looks", "Cues")), prunedRows.map { row -> row.flatMap { names(banks(it)) } },
            "Looks moved into the Cues column, its emptied column went, the Top row went, Middle took a new row above")
        assertEquals(2, banks(prunedRows[1].single()).first()["pads"]!!.jsonArray.size, "Looks kept its pads")
    }

    @Test
    fun `pages are renamed, reordered and deleted`() {
        ok("""{"operations":[{"op":"CREATE_PAGE","name":"A"},{"op":"CREATE_PAGE","name":"B"},{"op":"CREATE_PAGE","name":"C","position":0}]}""")
        assertEquals(listOf("C", "A", "B"), pageNames())
        val a = transaction(state.database) { DaoBuskPage.all().single { it.name == "A" }.id.value }
        val changed = mutableListOf<List<Int>>()
        state.show.fixtures.registerListener(object : FixturesChangeListener {
            override fun buskLayoutChanged(pageIds: List<Int>) { changed += pageIds }
        })
        val answer = ok(
            """{"operations":[{"op":"RENAME_PAGE","pageName":"B","name":"Bee"},{"op":"MOVE_PAGE","pageName":"Bee","position":0},
                {"op":"DELETE_PAGE","pageId":$a}]}""",
        )
        assertEquals(listOf("Bee", "C"), pageNames())
        assertEquals(listOf(a), answer["deletedPageIds"]!!.jsonArray.map { it.jsonPrimitive.int })
        assertEquals(1, changed.size, "one broadcast")
        assertTrue(a in changed.single(), "naming the deleted page")
        transaction(state.database) { assertEquals(listOf(0, 1), DaoBuskPage.all().sortedBy { it.sortOrder }.map { it.sortOrder }) }
    }

    @Test
    fun `deleting a page takes its columns, banks and pads`() {
        val warm = lookId("Warm")
        ok("""{"operations":[{"op":"CREATE_PAGE","name":"Gone","rows":[{"columns":[{"width":12,"banks":[{"name":"B","pads":[{"lookId":$warm}]}]}]}]}]}""")
        ok("""{"operations":[{"op":"DELETE_PAGE","pageName":"Gone"}]}""")
        transaction(state.database) {
            assertTrue(DaoBuskPage.all().empty() && DaoBuskColumn.all().empty() && DaoBuskBank.all().empty() && DaoBuskPad.all().empty())
        }
    }

    @Test
    fun `every problem is answered at once and nothing is kept`() {
        ok("""{"operations":[{"op":"CREATE_PAGE","name":"Taken","rows":[{"columns":[{"width":12,"banks":[{"name":"B"}]}]}]}]}""")
        val other = transaction(state.database) {
            val page = DaoBuskPage.new { project = DaoProject[projectId]; name = "Other"; sortOrder = 1 }
            DaoBuskColumn.new { this.page = page; row = 0; sortOrder = 0; width = 12 }.id.value
        }
        val bank = transaction(state.database) { DaoBuskBank.all().single().id.value }
        val refused = call(
            """{"operations":[
                {"op":"CREATE_PAGE","name":"Fresh"},
                {"op":"CREATE_PAGE","name":"Taken"},
                {"op":"ADD_COLUMN","pageName":"Taken","row":0,"width":5,"banks":[{"name":"X"}]},
                {"op":"SET_BANK","bankId":$bank,"columnId":$other},
                {"op":"DELETE_BANK","bankId":4242},
                {"op":"ADD_BANK","columnId":$other,"name":"Y","pads":[{"lookId":9999}]},
                {"op":"SPIN_PAGE"},
                {"op":"RENAME_PAGE","pageId":1,"pageName":"Taken","name":"Z"},
                {"op":"MOVE_ROW","pageName":"Taken","row":0,"position":0,"colour":"red"}
            ]}""",
        )
        assertFalse(refused.success)
        listOf(
            "operations[1]: a busk page named 'Taken' already exists",
            "operations[2]: Width 5",
            "operations[3]: column $other is on another page",
            "operations[4]: no busk bank 4242",
            "operations[5]: Layout names records not in this project",
            "operations[6].op must be one of",
            "operations[7]: name the page by exactly one of pageId and pageName",
            "operations[8]: colour is not a field of MOVE_ROW",
        ).forEach { assertTrue(it in refused.description, "names '$it': ${refused.description}") }
        assertEquals(listOf("Taken", "Other"), pageNames(), "Fresh was rolled back")
    }

    @Test
    fun `a Running bank is placed, keeps its kind through later edits, and holds no pads`() {
        val warm = lookId("Warm")
        val created = page(
            ok(
                """{"operations":[{"op":"CREATE_PAGE","name":"Act 1","rows":[{"columns":[{"width":12,"banks":[
                    {"name":"Looks","pads":[{"lookId":$warm}]},
                    {"name":"Running","kind":"RUNNING","offPageOnly":false}
                ]}]}]}]}""",
            ),
            "Act 1",
        )
        val column = rows(created).single().single()
        val (looks, running) = banks(column)
        assertEquals("RUNNING", running["kind"]!!.jsonPrimitive.content)

        // An edit elsewhere on the page rewrites the whole page; the Running bank keeps its kind and filter.
        ok("""{"operations":[{"op":"SET_BANK","bankId":${id(looks, "bankId")},"name":"Specials"}]}""")
        transaction(state.database) {
            val stored = DaoBuskBank[id(running, "bankId")]
            assertEquals("RUNNING" to false, stored.kind to stored.offPageOnly)
        }
        ok("""{"operations":[{"op":"SET_BANK","bankId":${id(running, "bankId")},"offPageOnly":true}]}""")
        transaction(state.database) { assertTrue(DaoBuskBank[id(running, "bankId")].offPageOnly) }

        val refused = call(
            """{"operations":[
                {"op":"ADD_BANK","columnId":${id(column, "columnId")},"name":"Busy","kind":"RUNNING","pads":[{"lookId":$warm}]},
                {"op":"SET_BANK","bankId":${id(looks, "bankId")},"kind":"RUNNING"},
                {"op":"ADD_BANK","columnId":${id(column, "columnId")},"name":"Clock","kind":"CLOCK"}
            ]}""",
        )
        assertFalse(refused.success)
        listOf(
            "operations[0]: Bank 'Busy' is a Running bank, which holds no pads",
            "operations[1]: Bank 'Specials' holds 1 pad(s); remove them with set_busk_pads before it becomes a Running bank",
            "operations[2]: kind must be one of PADS, RUNNING",
        ).forEach { assertTrue(it in refused.description, "names '$it': ${refused.description}") }
    }

    @Test
    fun `a dry run answers the page and keeps nothing`() {
        val before = state.history.entries(projectId).size
        val answer = ok("""{"dryRun":true,"operations":[{"op":"CREATE_PAGE","name":"Maybe","rows":[{"columns":[{"width":12,"banks":[{"name":"B"}]}]}]}]}""")
        assertEquals("true", answer["dryRun"]!!.jsonPrimitive.content)
        assertEquals(listOf("B"), names(banks(rows(page(answer, "Maybe")).single().single())))
        assertTrue(pageNames().isEmpty())
        assertEquals(before, state.history.entries(projectId).size)
    }

    @Test
    fun `a set_busk_layout call is one History entry`() {
        val claude = AuthenticatedUser(1, UUID.randomUUID(), "chris", "Chris", UserRole.ADMIN, "cloud-grant:7")
        val before = state.history.entries(projectId).size
        val answer = runBlocking {
            McpProtocol(state).handle(
                Json.parseToJsonElement(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"set_busk_layout","arguments":{"operations":[
                        {"op":"CREATE_PAGE","name":"P","rows":[{"columns":[{"width":12,"banks":[{"name":"B"}]}]}]},
                        {"op":"ADD_ROW","pageName":"P","columns":[{"width":6,"banks":[{"name":"C"}]}]}]}}}""",
                ),
                claude,
            )
        }
        assertEquals("false", answer!!["result"]!!.jsonObject["isError"]!!.jsonPrimitive.content, "$answer")
        assertEquals(before + 1, state.history.entries(projectId).size)
    }

    @Test
    fun `a bank is created holding the arm pad, and a re-sent page keeps it`() {
        val created = page(ok("""{"operations":[{"op":"CREATE_PAGE","name":"Pyro","rows":[{"columns":[{"width":12,"banks":[{"name":"Arm","pads":[{"function":"effectsArm"}]}]}]}]}]}"""), "Pyro")
        val bank = banks(rows(created).single().single()).single()
        val pad = bank["pads"]!!.jsonArray.single().jsonObject
        assertEquals("effectsArm", pad["function"]!!.jsonPrimitive.content)

        val renamed = page(ok("""{"operations":[{"op":"SET_BANK","bankId":${id(bank, "bankId")},"name":"Pyro arm"}]}"""), "Pyro")
        assertEquals(id(pad, "padId"), id(banks(rows(renamed).single().single()).single()["pads"]!!.jsonArray.single().jsonObject, "padId"), "the arm pad kept its id")
    }
}
