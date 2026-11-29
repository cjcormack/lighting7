package uk.me.cormack.lighting7.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.ai.SetupTools
import uk.me.cormack.lighting7.ai.ToolExecutionResult
import uk.me.cormack.lighting7.models.CueStackEntryKind
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoPromptBook
import uk.me.cormack.lighting7.models.DaoPromptBookBookmark
import uk.me.cormack.lighting7.models.entriesOf
import uk.me.cormack.lighting7.models.writeEntryOrder
import uk.me.cormack.lighting7.promptbook.ScriptTextStore
import uk.me.cormack.lighting7.testsupport.HeldExecutor
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Claude populating the script's contents: `mark_up_prompt_book`'s
 * bookmarks and their key, `get_prompt_book`'s bookmarks with the cues inside, and the bookmark each
 * `search_prompt_book` hit falls under, over `typed-script.pdf`.
 */
class McpPromptBookBookmarksTest : RouteIntegrationTest() {

    private val storeRoot: Path = Files.createTempDirectory("mcp-bookmarks-")
    override val extraConfig = listOf("promptBooks.scriptStoreRoot" to storeRoot.toString())

    private val builds = HeldExecutor()
    private val tools by lazy { SetupTools(state, AiTools(state)) }
    private val hash = "e".repeat(64)

    @After
    fun removeStore() {
        storeRoot.toFile().deleteRecursively()
    }

    private fun call(name: String, arguments: String): ToolExecutionResult =
        runBlocking { tools.executeTool(name, Json.parseToJsonElement(arguments).jsonObject) }

    private fun ToolExecutionResult.json(): JsonObject = Json.parseToJsonElement(result).jsonObject

    private fun ToolExecutionResult.problems(): List<String> =
        json()["problems"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()

    private fun book() {
        state.scriptText = ScriptTextStore(state::promptScriptPath, builds)
        val uuid = transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            DaoPromptBook.new {
                this.project = project
                scriptHash = hash
                pageCount = 3
            }
            project.uuid.toString()
        }
        val path = state.promptScriptPath(uuid, hash)
        Files.createDirectories(path.parent)
        Files.copy(checkNotNull(javaClass.getResourceAsStream("/promptBook/typed-script.pdf")), path)
        state.scriptText.request(uuid, hash)
        builds.runAll()
    }

    private data class Stored(val kind: String, val title: String, val label: String?, val page: Int, val y: Double)

    private fun stored(): List<Stored> = transaction(state.database) {
        DaoPromptBookBookmark.all().map { Stored(it.kind, it.title, it.label, it.page, it.y) }.sortedWith(compareBy({ it.page }, { it.y }))
    }

    @Test
    fun `a second run moves rather than doubles, and a corrected label doubles nothing`() {
        book()
        val first = call(
            "mark_up_prompt_book",
            """{"bookmarks":[{"kind":"ACT","title":"Act One","at":{"pdfPage":1,"y":0.05}},{"kind":"SCENE","title":"The Battlements","at":{"text":"Who’s there?"}}]}""",
        )
        assertTrue(first.success, first.result)
        assertEquals(2, first.json()["bookmarksAdded"]!!.jsonPrimitive.int)
        val scene = stored().single { it.kind == "SCENE" }
        assertEquals(0, scene.page)
        assertEquals((792.0 - 680) / 792, scene.y, 0.02, "a quote marks its line's real place")

        val again = call(
            "mark_up_prompt_book",
            """{"bookmarks":[{"kind":"act","title":"act one ","at":{"pdfPage":1,"y":0.05}},{"kind":"SCENE","title":"The Battlements","at":{"pdfPage":2,"y":0.5}}]}""",
        )
        assertTrue(again.success, again.result)
        assertEquals(0, again.json()["bookmarksAdded"]!!.jsonPrimitive.int)
        assertEquals(2, again.json()["bookmarksUpdated"]!!.jsonPrimitive.int)
        assertEquals(2, stored().size)
        assertEquals(1 to 0.5, stored().single { it.kind == "SCENE" }.let { it.page to it.y }, "moved")
        assertEquals("act one", stored().single { it.kind == "ACT" }.title, "found by its key, it takes the row's title as written")

        val relabelled = call("mark_up_prompt_book", """{"bookmarks":[{"kind":"SCENE","title":"The Battlements","label":"I.1"}]}""")
        assertTrue(relabelled.success, relabelled.result)
        assertEquals(listOf(Stored("ACT", "act one", null, 0, 0.05), Stored("SCENE", "The Battlements", "I.1", 1, 0.5)), stored())

        val missingAt = call("mark_up_prompt_book", """{"bookmarks":[{"kind":"NUMBER","title":"New"}]}""")
        assertTrue(missingAt.problems().single().contains("needs 'at'"), missingAt.result)
    }

    @Test
    fun `a reprise named without an id is refused, naming both`() {
        book()
        val built = call(
            "mark_up_prompt_book",
            """{"replaceBookmarks":true,"bookmarks":[{"kind":"NUMBER","title":"Reprise","at":{"pdfPage":1,"y":0.2}},{"kind":"NUMBER","title":"Reprise","at":{"pdfPage":3,"y":0.2}}]}""",
        )
        assertTrue(built.success, built.result)
        val ids = built.json()["bookmarks"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.int }
        assertEquals(2, ids.size)

        val moved = call("mark_up_prompt_book", """{"bookmarks":[{"kind":"NUMBER","title":"reprise","at":{"pdfPage":2,"y":0.2}}]}""")
        assertFalse(moved.success)
        val problem = moved.problems().single()
        assertTrue(ids.all { "id $it" in problem } && "pdfPage 1" in problem && "pdfPage 3" in problem, problem)
        val removed = call("mark_up_prompt_book", """{"removeBookmarks":[{"kind":"NUMBER","title":"Reprise"}]}""")
        assertFalse(removed.success, removed.result)
        assertEquals(2, stored().size, "nothing was written")

        val byId = call("mark_up_prompt_book", """{"bookmarks":[{"id":${ids[1]},"at":{"pdfPage":2,"y":0.2}}]}""")
        assertTrue(byId.success, byId.result)
        assertEquals(listOf(0, 1), stored().map { it.page })

        val two = call(
            "mark_up_prompt_book",
            """{"bookmarks":[{"kind":"SCENE","title":"Twice","at":{"pdfPage":1,"y":0.1}},{"kind":"SCENE","title":"twice","at":{"pdfPage":2,"y":0.1}}]}""",
        )
        assertFalse(two.success, "two new rows of one key are a reprise the next run could not name")
    }

    @Test
    fun `replaceBookmarks rebuilds the outline, keeping what it names`() {
        book()
        call("mark_up_prompt_book", """{"bookmarks":[{"kind":"ACT","title":"Act One","at":{"pdfPage":1,"y":0.05}},{"kind":"OTHER","title":"Gone","at":{"pdfPage":2,"y":0.05}}]}""")
        val keptId = transaction(state.database) { DaoPromptBookBookmark.all().single { it.title == "Act One" }.id.value }
        val replaced = call(
            "mark_up_prompt_book",
            """{"replaceBookmarks":true,"bookmarks":[{"kind":"ACT","title":"Act One","label":"I"},{"kind":"SCENE","title":"Elsinore","at":{"pdfPage":2,"y":0.1}}]}""",
        )
        assertTrue(replaced.success, replaced.result)
        assertEquals(listOf("Gone"), replaced.json()["bookmarksRemoved"]!!.jsonArray.map { it.jsonObject["title"]!!.jsonPrimitive.content })
        assertEquals(listOf("Act One", "Elsinore"), stored().map { it.title })
        transaction(state.database) { assertEquals("I", DaoPromptBookBookmark[keptId].label, "the act kept its identity") }

        val withRemove = call("mark_up_prompt_book", """{"replaceBookmarks":true,"bookmarks":[],"removeBookmarks":[{"id":$keptId}]}""")
        assertFalse(withRemove.success, withRemove.result)
        assertTrue(call("mark_up_prompt_book", """{"removeBookmarks":[{"id":$keptId}]}""").success)
        assertEquals(listOf("Elsinore"), stored().map { it.title })
    }

    @Test
    fun `get_prompt_book lists each bookmark with the cues inside, and a search hit names its sections`() {
        book()
        val built = call(
            "build_cue_stack",
            """{"stackName":"Show","cues":[{"number":"1","name":"Guards","at":{"text":"Who’s there?"}},{"number":"2","name":"Soliloquy","at":{"pdfPage":2,"y":0.3}},{"number":"3","name":"Nunnery","at":{"pdfPage":3,"y":0.3}}]}""",
        )
        assertTrue(built.success, built.result)
        val marked = call(
            "mark_up_prompt_book",
            """{"bookmarks":[{"kind":"ACT","title":"Act One","label":"I","at":{"pdfPage":1,"y":0.0}},{"kind":"SCENE","title":"Battlements","at":{"pdfPage":1,"y":0.0}},{"kind":"SCENE","title":"A Room","at":{"pdfPage":2,"y":0.0}},{"kind":"NUMBER","title":"Song","at":{"pdfPage":2,"y":0.05}},{"kind":"ACT","title":"Act Two","at":{"pdfPage":3,"y":0.0}}]}""",
        )
        assertTrue(marked.success, marked.result)

        val bookmarks = call("get_prompt_book", "{}").json()["bookmarks"]!!.jsonArray.map { it.jsonObject }
        fun cuesIn(title: String) = bookmarks.single { it["title"]!!.jsonPrimitive.content == title }["entries"]!!.jsonArray
            .map { it.jsonObject["cueNumber"]!!.jsonPrimitive.content }
        assertEquals(listOf("Act One", "Battlements", "A Room", "Song", "Act Two"), bookmarks.map { it["title"]!!.jsonPrimitive.content })
        assertEquals(listOf("1", "2"), cuesIn("Act One"))
        assertEquals(listOf("1"), cuesIn("Battlements"))
        assertEquals(listOf("2"), cuesIn("A Room"))
        assertEquals(listOf("2"), cuesIn("Song"), "a number runs on to the next act, not the next scene")
        assertEquals(listOf("3"), cuesIn("Act Two"))
        assertEquals(1, bookmarks.first()["pdfPage"]!!.jsonPrimitive.int)

        val hit = call("search_prompt_book", """{"query":"that is the question"}""").json()["hits"]!!.jsonArray.single().jsonObject
        assertEquals(listOf("Act One", "A Room", "Song"), hit["under"]!!.jsonArray.map { it.jsonObject["title"]!!.jsonPrimitive.content })
    }

    @Test
    fun `a follower's inactive anchor is not among a bookmark's cues`() {
        book()
        val built = call(
            "build_cue_stack",
            """{"stackName":"Show","cues":[{"number":"1","name":"Storm","followSeconds":1,"at":{"pdfPage":1,"y":0.2}},{"number":"2","name":"Calm","at":{"pdfPage":1,"y":0.4}}]}""",
        )
        assertTrue(built.success, built.result)
        assertTrue(call("mark_up_prompt_book", """{"bookmarks":[{"kind":"ACT","title":"Act One","at":{"pdfPage":1,"y":0.0}}]}""").success)
        val act = call("get_prompt_book", "{}").json()["bookmarks"]!!.jsonArray.single().jsonObject
        assertEquals(listOf("1"), act["entries"]!!.jsonArray.map { it.jsonObject["cueNumber"]!!.jsonPrimitive.content })
    }

    @Test
    fun `an id of null names no bookmark`() {
        book()
        val replaced = call(
            "mark_up_prompt_book",
            """{"replaceBookmarks":true,"bookmarks":[{"id":null,"kind":"ACT","title":"Act One","at":{"pdfPage":1,"y":0.05}}]}""",
        )
        assertTrue(replaced.success, replaced.result)
        assertEquals(listOf("Act One"), stored().map { it.title })

        val removed = call("mark_up_prompt_book", """{"removeBookmarks":[{"id":null}]}""")
        assertFalse(removed.success, "a row naming nothing is refused, not dropped")
        assertTrue(removed.problems().single().contains("give the bookmark's id, or its kind and title"), removed.result)
        assertEquals(1, stored().size)
    }

    @Test
    fun `replaceBookmarks needs the outline it replaces with`() {
        book()
        call("mark_up_prompt_book", """{"bookmarks":[{"kind":"ACT","title":"Act One","at":{"pdfPage":1,"y":0.05}}]}""")
        val bare = call("mark_up_prompt_book", """{"replaceBookmarks":true}""")
        assertFalse(bare.success, bare.result)
        assertEquals(1, stored().size, "nothing was removed")
        assertTrue(call("mark_up_prompt_book", """{"replaceBookmarks":true,"bookmarks":[]}""").success, "an empty list still clears")
        assertEquals(0, stored().size)
    }

    @Test
    fun `markers copies each bookmark into its stack once, and a second run names the markers already there`() {
        book()
        val (stackId, q1, q2) = transaction(state.database) {
            val stack = DaoCueStack.new {
                project = DaoProject[projectId]; name = "Main"; loop = false
                type = CueStackType.STACK.name; sortOrder = 0
            }
            val entries = listOf("Q1", "Q2").map { name ->
                val cue = DaoCue.new { project = DaoProject[projectId]; this.name = name }
                DaoCueStackEntry.new { this.stack = stack; this.cue = cue; kind = CueStackEntryKind.CUE.name; ordinal = 0.0 }
            }
            writeEntryOrder(entries, fresh = entries)
            Triple(stack.id.value, entries[0].id.value, entries[1].id.value)
        }
        val request = """{"anchors":[{"entryId":$q1,"at":{"pdfPage":1,"y":0.3}},{"entryId":$q2,"at":{"pdfPage":2,"y":0.4}}],""" +
            """"bookmarks":[{"kind":"SCENE","title":"Scene 2","at":{"pdfPage":2,"y":0.1}},{"kind":"NUMBER","title":"Coda","at":{"pdfPage":3,"y":0.1}}],"markers":true}"""
        val first = call("mark_up_prompt_book", request)
        assertTrue(first.success, first.result)
        val markers = first.json()["markers"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Scene 2" to "added"), markers.map { it["title"]!!.jsonPrimitive.content to it["action"]!!.jsonPrimitive.content })
        assertEquals(q2, markers.single()["beforeEntryId"]!!.jsonPrimitive.int)
        assertEquals(listOf("Coda"), first.json()["markersSkipped"]!!.jsonArray.map { it.jsonObject["title"]!!.jsonPrimitive.content })

        val second = call("mark_up_prompt_book", """{"markers":true}""")
        assertTrue(second.success, second.result)
        assertEquals("already there", second.json()["markers"]!!.jsonArray.single().jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals("Main", second.json()["markers"]!!.jsonArray.single().jsonObject["stack"]!!.jsonPrimitive.content)
        val list = transaction(state.database) { entriesOf(DaoCueStack[stackId]).map { if (it.isMarker) "[${it.label}]" else it.displayName } }
        assertEquals(listOf("Q1", "[Scene 2]", "Q2"), list)
    }

    @Test
    fun `markers with only a removal places every bookmark left`() {
        book()
        val (stackId, q1) = transaction(state.database) {
            val stack = DaoCueStack.new {
                project = DaoProject[projectId]; name = "Main"; loop = false
                type = CueStackType.STACK.name; sortOrder = 0
            }
            val cue = DaoCue.new { project = DaoProject[projectId]; name = "Q1" }
            val entry = DaoCueStackEntry.new { this.stack = stack; this.cue = cue; kind = CueStackEntryKind.CUE.name; ordinal = 0.0 }
            writeEntryOrder(listOf(entry), fresh = listOf(entry))
            stack.id.value to entry.id.value
        }
        assertTrue(
            call(
                "mark_up_prompt_book",
                """{"anchors":[{"entryId":$q1,"at":{"pdfPage":2,"y":0.4}}],""" +
                    """"bookmarks":[{"kind":"SCENE","title":"Scene 2","at":{"pdfPage":2,"y":0.1}},{"kind":"NUMBER","title":"Coda","at":{"pdfPage":3,"y":0.1}}]}""",
            ).success,
        )
        val removal = call("mark_up_prompt_book", """{"removeBookmarks":[{"kind":"NUMBER","title":"Coda"}],"markers":true}""")
        assertTrue(removal.success, removal.result)
        assertEquals(listOf("Scene 2"), removal.json()["markers"]!!.jsonArray.map { it.jsonObject["title"]!!.jsonPrimitive.content })
        val list = transaction(state.database) { entriesOf(DaoCueStack[stackId]).map { if (it.isMarker) "[${it.label}]" else it.displayName } }
        assertEquals(listOf("[Scene 2]", "Q1"), list)
    }
}
