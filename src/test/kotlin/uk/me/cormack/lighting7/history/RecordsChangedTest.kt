package uk.me.cormack.lighting7.history

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.plugins.websocket.sendSerialized
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.auth.AuthenticatedUser
import uk.me.cormack.lighting7.mcp.McpProtocol
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.ActiveBankState
import uk.me.cormack.lighting7.midi.EncoderBankState
import uk.me.cormack.lighting7.midi.SurfaceDispatch
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStacks
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoSpeedMaster
import uk.me.cormack.lighting7.models.DaoSpeedMasters
import uk.me.cormack.lighting7.models.UserRole
import uk.me.cormack.lighting7.osc.OscHandler
import uk.me.cormack.lighting7.osc.OscInbound
import uk.me.cormack.lighting7.osc.OscMessage
import uk.me.cormack.lighting7.osc.OscPacket
import uk.me.cormack.lighting7.osc.OscSender
import uk.me.cormack.lighting7.plugins.CHANGE_ID_HEADER
import uk.me.cormack.lighting7.plugins.DESK_WINDOW_HEADER
import uk.me.cormack.lighting7.plugins.HistoryStateOutMessage
import uk.me.cormack.lighting7.plugins.InMessage
import uk.me.cormack.lighting7.plugins.ParkChannelInMessage
import uk.me.cormack.lighting7.plugins.PatchListChangedOutMessage
import uk.me.cormack.lighting7.plugins.RecordsChangedOutMessage
import uk.me.cormack.lighting7.plugins.ScriptListChangedOutMessage
import uk.me.cormack.lighting7.plugins.SpeedMasterListChangedOutMessage
import uk.me.cormack.lighting7.sync.ProjectExporter
import uk.me.cormack.lighting7.sync.ProjectImporter
import uk.me.cormack.lighting7.sync.RecordFolders
import uk.me.cormack.lighting7.testsupport.RecordingSurfaceActions
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.awaitOfType
import uk.me.cormack.lighting7.testsupport.collectUntilOfType
import uk.me.cormack.lighting7.testsupport.createWsClient
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.seedRichProject
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `records.changed` (UI latency plan D6): a commit through any door names the records it changed, once the
 * door is done, and one too large or that the history could not follow says everything.
 */
class RecordsChangedTest : RouteIntegrationTest() {

    private val told = CopyOnWriteArrayList<RecordsChanged>()

    private fun listen() = state.history.announcements.listen { told += it }

    /** What was told since the last call. */
    private fun taken(): List<RecordsChanged> = told.toList().also { told.clear() }

    private suspend fun HttpClient.send(method: String, path: String, body: String? = null, vararg headers: Pair<String, String>): HttpResponse {
        val answer = request("/api/rest/projects/$projectId$path") {
            this.method = HttpMethod.parse(method)
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            headers.forEach { (name, value) -> header(name, value) }
        }
        assertTrue(answer.status.value in 200..299, "$method $path: ${answer.status} ${answer.bodyAsText()}")
        return answer
    }

    private suspend fun HttpResponse.id(): Int = Json.parseToJsonElement(bodyAsText()).jsonObject["id"]!!.jsonPrimitive.int

    private fun RecordsChanged.names() = records.map { "${it.kind} ${it.folder}" }.toSet()

    @Test
    fun `a REST write names its records, its window and its change, in one message`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val stack = client.send("POST", "/cue-stacks", """{"name":"Act 1"}""").id()
        val look = client.send("POST", "/looks", """{"name":"Warm","rows":[]}""").id()
        listen()
        val cue = client.send("POST", "/cues", """{"name":"Q1","cueStackId":$stack}""").id()
        val made = taken().single()
        assertEquals(projectId, made.projectId)
        assertEquals(setOf("ADDED cues", "ADDED cueStackEntries"), made.names())
        val entry = made.records.single { it.folder == RecordFolders.CUE_STACK_ENTRIES }
        assertEquals(cue to stack, entry.cueId to entry.stackId, "an entry says where it is")

        client.send(
            "POST", "/cue-stacks/$stack/timeline/edit",
            """{"ops":[{"op":"layerOn","cueId":$cue,"source":{"kind":"LOOK","id":$look}}]}""",
            DESK_WINDOW_HEADER to "w-1", CHANGE_ID_HEADER to "change-0001",
        )
        val pressed = taken().single()
        assertEquals(listOf("w-1", "change-0001"), listOf(pressed.window, pressed.changeId))
        assertEquals(setOf("ADDED cueLayers"), pressed.names())
        assertEquals(cue, pressed.records.single().cueId, "a layer says whose it is")

        client.send("PATCH", "/cues/$cue", """{"name":"Storm"}""")
        val renamed = taken().single().records.single()
        assertEquals(cue to setOf("name"), renamed.id to renamed.fields)

        client.send("PATCH", "/cues/$cue", """{"name":"Storm"}""")
        assertEquals(emptyList(), taken(), "a write that changed nothing says nothing")

        client.send("DELETE", "/cues/$cue?force=true")
        assertTrue("REMOVED cues" in taken().single().names())
    }

    @Test
    fun `a commit is told once the request is done, with every commit it made`() {
        listen()
        val origin = WriteOrigin(HistorySource.DESK, window = "w-1")
        state.history.ensure(projectId)
        fun look(name: String) = transaction(state.database) {
            uk.me.cormack.lighting7.models.DaoLook.new { project = DaoProject[projectId]; this.name = name }
        }
        WriteOrigin.with(origin) {
            state.history.announcements.whileOpen(origin) {
                look("One")
                // As an undo writes: under an origin of its own, inside the request's.
                WriteOrigin.with(WriteOrigin(HistorySource.DESK, kind = WriteOrigin.Kind.UNTRACKED)) { look("Two") }
                assertEquals(emptyList(), taken())
            }
            val both = taken().single()
            assertEquals(2 to "w-1", both.records.size to both.window)
            look("Three")
            assertEquals("w-1", taken().single().window, "what a finished request set off is told at once")
        }
    }

    @Test
    fun `a record made and taken away in one request is told as nothing, and one changed twice once`() {
        val uuid = UUID.randomUUID()
        fun one(kind: ChangedRecord.Kind, vararg fields: String) =
            RecordsChanged(1, everything = false, listOf(ChangedRecord("looks", 4, uuid, kind, fields.toSet())))
        fun merged(vararg changes: RecordsChanged) = RecordAnnouncements.merged(changes.toList())

        assertEquals(emptyList(), merged(one(ChangedRecord.Kind.ADDED), one(ChangedRecord.Kind.REMOVED)))
        assertEquals(listOf(one(ChangedRecord.Kind.ADDED)), merged(one(ChangedRecord.Kind.ADDED), one(ChangedRecord.Kind.CHANGED, "name")))
        assertEquals(
            listOf(one(ChangedRecord.Kind.CHANGED, "name", "rows")),
            merged(one(ChangedRecord.Kind.CHANGED, "name"), one(ChangedRecord.Kind.CHANGED, "rows")),
        )
        val all = RecordsChanged(1, everything = true)
        assertEquals(listOf(all), merged(one(ChangedRecord.Kind.ADDED), all))
        assertEquals(listOf(RecordsChanged(null, everything = true)), merged(one(ChangedRecord.Kind.ADDED), RecordsChanged(null, everything = true)))
    }

    @Test
    fun `a socket frame, a Claude tool, a surface input, an OSC message and an undo each name theirs`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        listen()
        createWsClient().webSocket("/api") {
            sendSerialized<InMessage>(ParkChannelInMessage(universe = 0, channel = 5, value = 100u))
            val frame = awaitOfType<RecordsChangedOutMessage>()
            assertEquals(listOf("added" to "parkedChannels"), frame.records.map { it.change to it.folder })
            assertEquals(projectId to false, frame.projectId to frame.everything)
        }
        taken()

        val claude = AuthenticatedUser(1, UUID.randomUUID(), "chris", "Chris", UserRole.ADMIN, "cloud-grant:7")
        runBlocking {
            McpProtocol(state).handle(
                Json.parseToJsonElement(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"create_cue_stack","arguments":{"name":"Act 1"}}}""",
                ),
                claude,
            )
        }
        assertEquals(setOf("ADDED cueStacks"), taken().single().names())

        val writing = object : RecordingSurfaceActions() {
            init {
                outcome = {
                    transaction(state.database) { DaoCueStack.find { DaoCueStacks.project eq projectId }.first().let { it.name += "!" } }
                    ActionOutcome.DONE
                }
            }
        }
        val osc = OscHandler(
            state.database, { projectId }, SurfaceDispatch(writing, ActiveBankState(), EncoderBankState()),
            announcements = state.history.announcements,
        )
        osc.handle(OscInbound(Instant.now(), OscSender(1, "QLab", "127.0.0.1"), OscPacket.Item.Message(OscMessage("/lighting7/stack/act-1/go", emptyList()))))
        assertEquals(setOf("CHANGED cueStacks"), taken().single().names())

        val entry = state.history.entries(projectId).first()
        client.send("POST", "/history/undo", """{"entryId":"${entry.id}"}""", DESK_WINDOW_HEADER to "w-1")
        val undone = taken().single { it.records.isNotEmpty() }
        assertEquals("w-1", undone.window)
        assertTrue(undone.records.all { it.folder == RecordFolders.CUE_STACKS })
    }

    @Test
    fun `an import, a clear, a bulk change and a project with no history each say everything`() {
        val rich = seedRichProject(state)
        val other = seedMinimalProject(state, projectName = "Other show").also {
            transaction(state.database) { DaoProject[it].isCurrent = false }
        }
        fun stackIn(project: Int, count: Int = 1) = transaction(state.database) {
            repeat(count) { DaoCueStack.new { this.project = DaoProject[project]; name = "New ${UUID.randomUUID()}"; sortOrder = 50 + it } }
        }
        listen()
        stackIn(other)
        assertEquals(RecordsChanged(null, everything = true), taken().single(), "nothing is journaled")

        state.history.ensure(rich)
        stackIn(other)
        assertEquals(RecordsChanged(null, everything = true), taken().single(), "another project is")
        stackIn(rich)
        assertEquals(rich to 1, taken().single().let { it.projectId to it.records.size })
        stackIn(rich, RecordAnnouncements.MOST_RECORDS + 1)
        assertEquals(RecordsChanged(rich, everything = true), taken().single())

        state.history.clear(rich, "Pulled")
        assertEquals(RecordsChanged(rich, everything = true), taken().single())

        val dir = java.nio.file.Files.createTempDirectory("records-changed")
        try {
            ProjectExporter(state).export(rich, dir)
            state.history.ensure(rich)
            ProjectImporter(state).replaceFromWorkingTree(rich, dir)
            assertTrue(taken().last().let { it.everything && it.projectId == rich })
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `a rollback says nothing`() {
        state.history.ensure(projectId)
        listen()
        transaction(state.database) {
            DaoCueStack.new { project = DaoProject[projectId]; name = "Gone" }
            rollback()
        }
        assertEquals(emptyList(), taken())
    }

    @Test
    fun `a tapped tempo with no history built says nothing, and a palette press names no record`() = testApplication {
        val rich = seedRichProject(state)
        listen()
        transaction(state.database) { DaoSpeedMaster.find { DaoSpeedMasters.project eq rich }.first().bpm = 141.0 }
        assertEquals(emptyList(), taken())
        state.history.ensure(rich)
        transaction(state.database) {
            DaoPalette.find { DaoPalettes.project eq rich }.first().lastPressedAt = uk.me.cormack.lighting7.models.nowUtc()
        }
        assertEquals(emptyList(), taken(), "`palettePressed` tells of it")
    }

    @Test
    fun `a universe's address names no record, and tells other windows by its own message`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        state.history.ensure(projectId)
        listen()
        createWsClient().webSocket("/api") {
            awaitOfType<HistoryStateOutMessage>()
            val universe = Json.parseToJsonElement(client.send("GET", "/universe-configs").bodyAsText()).jsonArray.first().jsonObject["id"]!!.jsonPrimitive.int
            client.send("PUT", "/universe-configs/$universe", """{"address":"10.0.0.9"}""")
            assertTrue(collectUntilOfType<PatchListChangedOutMessage>().none { it is RecordsChangedOutMessage })
        }
        assertEquals(emptyList(), taken())
    }

    @Test
    fun `the patch's, speed masters' and scripts' own messages carry the id a change was sent under`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val master = client.send("POST", "/speed-masters", """{"name":"Chases"}""").id()
        val script = client.send("POST", "/scripts", """{"name":"Sweep","script":"","scriptType":"GENERAL"}""").id()
        val universe = Json.parseToJsonElement(client.send("GET", "/universe-configs").bodyAsText()).jsonArray.first().jsonObject["id"]!!.jsonPrimitive.int
        createWsClient().webSocket("/api") {
            awaitOfType<HistoryStateOutMessage>()
            client.send("PUT", "/universe-configs/$universe", """{"address":"10.0.0.9"}""", CHANGE_ID_HEADER to "change-0001")
            assertEquals("change-0001", awaitOfType<PatchListChangedOutMessage>().changeId)
            client.send("PUT", "/speed-masters/$master", """{"name":"Slow"}""", CHANGE_ID_HEADER to "change-0002")
            assertEquals("change-0002", awaitOfType<SpeedMasterListChangedOutMessage>().changeId)
            client.send("PUT", "/scripts/$script", """{"name":"Sweeps","script":"","scriptType":"GENERAL"}""", CHANGE_ID_HEADER to "change-0003")
            assertEquals("change-0003", awaitOfType<ScriptListChangedOutMessage>().changeId)
            client.send("PUT", "/speed-masters/$master", """{"name":"Slower"}""")
            assertNull(awaitOfType<SpeedMasterListChangedOutMessage>().changeId, "sent by a client that gave none")
        }
    }

    @Test
    fun `a deleted cue's layers say which cue they were on`() {
        val rich = seedRichProject(state)
        state.history.ensure(rich)
        val (layer, cue) = transaction(state.database) { DaoCueLayer.all().first { it.cue.project.id.value == rich }.let { it.id.value to it.cue.id.value } }
        listen()
        transaction(state.database) { DaoCueLayer[layer].delete() }
        val gone = assertNotNull(taken().single().records.singleOrNull { it.folder == RecordFolders.CUE_LAYERS })
        assertEquals(listOf(layer, cue), listOf(gone.id, gone.cueId))
        assertNull(gone.stackId)
        assertNotNull(transaction(state.database) { DaoCue.findById(cue) })
    }
}
