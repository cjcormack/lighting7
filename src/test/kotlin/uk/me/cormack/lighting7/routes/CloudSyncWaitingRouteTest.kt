package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.eclipse.jgit.api.Git
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoSyncConfigs
import uk.me.cormack.lighting7.sync.ConflictResolution
import uk.me.cormack.lighting7.sync.ConflictSession
import uk.me.cormack.lighting7.sync.GitCredentials
import uk.me.cormack.lighting7.sync.JGitClient
import uk.me.cormack.lighting7.sync.RecordHasher
import uk.me.cormack.lighting7.sync.ResolutionEntry
import uk.me.cormack.lighting7.sync.SyncOutcome
import uk.me.cormack.lighting7.sync.SyncRunResult
import uk.me.cormack.lighting7.sync.WaitingChange
import uk.me.cormack.lighting7.sync.WaitingCountDto
import uk.me.cormack.lighting7.sync.WaitingReviewDto
import uk.me.cormack.lighting7.sync.canonicalEncode
import uk.me.cormack.lighting7.sync.dto.TombstoneJson
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.TestJson
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.inStack
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Changes that wait: the count, *Sync now*'s review of what waits and what it would
 * move, *Take them now* held to that review, and the changes coming in at the show's end.
 */
class CloudSyncWaitingRouteTest : RouteIntegrationTest() {

    private val tmp = Files.createTempDirectory("lighting7-waiting-")
    private val bare = tmp.resolve("show.git")
    private var peers = 0

    override val localSyncRepos = true
    override val extraConfig get() = listOf("sync.workingTreeRoot" to tmp.resolve("sync").toString())

    private var stackId = 0
    private var cueId = 0

    @Before
    fun attachRepo() {
        Git.init().setBare(true).setDirectory(bare.toFile()).setInitialBranch("main").call().close()
        transaction(state.database) {
            DaoSyncConfig.new { project = DaoProject[projectId]; repoUrl = bare.toUri().toString() }
            val project = DaoProject[projectId]
            val stack = DaoCueStack.new { this.project = project; name = "Act 1" }
            DaoCueStack.new { this.project = project; name = "Theirs" }
            stackId = stack.id.value
            cueId = DaoCue.new { this.project = project; name = "Opening" }.inStack(stack, sortOrder = 0).id.value
        }
    }

    @After
    fun deleteRepos() {
        tmp.toFile().deleteRecursively()
    }

    /** Another desk, "Office desk", makes [change] in a clone of the remote and pushes it. */
    private fun peer(change: (Path) -> Unit) {
        val clone = tmp.resolve("peer-${peers++}")
        Git.cloneRepository().setURI(bare.toUri().toString()).setDirectory(clone.toFile()).setBranch("main").call().use { git ->
            change(clone)
            JGitClient.stageAll(git.repository)
            JGitClient.commit(git.repository, "Office desk", "office@example.com", "Office desk's change")
            JGitClient.push(git.repository, "origin", "main", GitCredentials("", ""))
        }
    }

    private fun recordFile(dir: Path, folder: String, quoted: String): Path =
        Files.list(dir.resolve(folder)).use { it.toList() }.single { "\"$quoted\"" in Files.readString(it) }

    private fun renames(from: String, to: String) = peer { dir ->
        val file = recordFile(dir, "cueStacks", from)
        Files.writeString(file, Files.readString(file).replace("\"$from\"", "\"$to\""))
    }

    private fun deletes(dir: Path, file: Path, folder: String) {
        Files.delete(file)
        val tombstone = dir.resolve(RecordHasher.TOMBSTONES_DIR).resolve(folder).resolve(file.fileName.toString())
        Files.createDirectories(tombstone.parent)
        Files.writeString(tombstone, canonicalEncode(TombstoneJson.serializer(), TombstoneJson()))
    }

    private fun startShow() = state.show.cueStackManager.activateEntry(state, stackId, state.entryIdOf(cueId))

    @Test
    fun `the count and the review name what waits, and a take held to its token brings it in`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.run()
        renames("Theirs", "Theirs 2")
        startShow()

        assertEquals(1, client.run().waiting)
        assertEquals(WaitingCountDto(1, listOf("Office desk"), showOn = true), client.get("$sync/waiting").body())
        val review = client.review()
        assertEquals(1, review.count)
        assertEquals(listOf("Office desk"), review.from)
        val record = review.kinds.single { it.folder == "cueStacks" }.records.single()
        assertEquals("Stack “Theirs 2”" to WaitingChange.CHANGED, record.label to record.change)
        assertTrue(review.moves.isEmpty(), review.moves.toString())
        assertFalse(review.mayHoldGo)

        val taken = client.run("?take=true&expect=${review.token}")
        assertEquals(SyncOutcome.FAST_FORWARDED, taken.outcome)
        assertEquals(setOf("Act 1", "Theirs 2"), stacks())
        assertEquals(0, client.get("$sync/waiting").body<WaitingCountDto>().count)
        assertEquals(setOf(stackId), state.show.cueStackManager.getActiveStackIds())
    }

    @Test
    fun `a take whose changes moved since the review is refused, and takes nothing`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.run()
        renames("Theirs", "Theirs 2")
        startShow()
        client.run()
        val review = client.review()
        renames("Theirs 2", "Theirs 3")

        val refused = client.post("$sync/run?take=true&expect=${review.token}")
        assertEquals(HttpStatusCode.Conflict, refused.status, refused.bodyAsText())
        assertTrue("WAITING_CHANGED" in refused.bodyAsText())
        assertEquals(setOf("Act 1", "Theirs"), stacks())
        val again = client.review()
        assertNotEquals(review.token, again.token)
        assertEquals("Stack “Theirs 3”", again.kinds.single().records.single().label)
    }

    @Test
    fun `a pull that takes away the running stack and its held cue names both`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.run()
        peer { dir ->
            val cue = recordFile(dir, "cues", "Opening")
            val entry = Files.list(dir.resolve("cueStackEntries")).use { it.toList() }.single()
            deletes(dir, recordFile(dir, "cueStacks", "Act 1"), "cueStacks")
            deletes(dir, entry, "cueStackEntries")
            deletes(dir, cue, "cues")
        }
        startShow()
        client.run()

        val review = client.review()
        assertEquals(setOf(WaitingChange.REMOVED), review.kinds.flatMap { it.records }.map { it.change }.toSet())
        assertEquals(listOf("cueStacks", "cues"), review.kinds.map { it.folder }.sorted(), "the entry is its cue's place")
        assertEquals(2, review.count)
        assertTrue("The running stack “Act 1” stops" in review.moves, review.moves.toString())
        assertTrue("The held cue “Opening” goes from the stage" in review.moves, review.moves.toString())
        assertEquals(setOf("Act 1", "Theirs"), stacks(), "nothing taken by the review")
    }

    @Test
    fun `a change to a stack entry alone is counted as its stack's`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.run()
        peer { dir ->
            val entry = Files.list(dir.resolve("cueStackEntries")).use { it.toList() }.single()
            val json = Json.parseToJsonElement(Files.readString(entry)).jsonObject
            Files.writeString(entry, canonicalEncode(JsonObject.serializer(), JsonObject(json + ("cueNumber" to JsonPrimitive("5")))))
        }
        startShow()
        assertEquals(1, client.run().waiting)

        val review = client.review()
        assertEquals(1, review.count)
        val record = review.kinds.single().records.single()
        assertEquals("cueStacks", review.kinds.single().folder)
        assertEquals("Stack “Act 1”" to WaitingChange.CHANGED, record.label to record.change)
        assertEquals(1, client.get("$sync/waiting").body<WaitingCountDto>().count)
    }

    @Test
    fun `applying a conflict during a show is refused until confirmed, and the count follows it`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        client.run()
        renames("Theirs", "Theirs 2")
        transaction(state.database) { DaoProject[projectId].cueStacks.single { it.name == "Theirs" }.name = "Mine" }
        startShow()
        assertEquals(SyncOutcome.CONFLICTS_PENDING, client.run().outcome)
        val stack = transaction(state.database) { DaoProject[projectId].cueStacks.single { it.name == "Mine" }.uuid }
        transaction(state.database) {
            ConflictSession.resolve(
                ConflictSession.findActive(projectId)!!,
                listOf(ResolutionEntry("cueStacks", stack, ConflictResolution.REMOTE.name)),
            )
        }
        assertEquals(1, client.get("$sync/waiting").body<WaitingCountDto>().count)

        val unconfirmed = client.post("$sync/apply")
        assertEquals(HttpStatusCode.Conflict, unconfirmed.status, unconfirmed.bodyAsText())
        assertTrue("WAITING_UNCONFIRMED" in unconfirmed.bodyAsText())
        val stale = client.post("$sync/apply?take=true&expect=stale")
        assertEquals(HttpStatusCode.Conflict, stale.status, stale.bodyAsText())
        assertTrue("WAITING_CHANGED" in stale.bodyAsText())
        assertEquals(setOf("Act 1", "Mine"), stacks())

        val applied = client.post("$sync/apply?take=true&expect=${client.review().token}")
        assertEquals(HttpStatusCode.OK, applied.status, applied.bodyAsText())
        assertEquals(setOf("Act 1", "Theirs 2"), stacks())
        assertEquals(0, client.get("$sync/waiting").body<WaitingCountDto>().count)
    }

    @Test
    fun `a new fixture is named as one that would reload`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        client.run()
        peer { dir ->
            val existing = Files.list(dir.resolve("fixturePatches")).use { it.toList() }.single()
            val json = Json.parseToJsonElement(Files.readString(existing)).jsonObject
            val fresh = java.util.UUID.randomUUID().toString()
            val copy = JsonObject(json + mapOf("uuid" to JsonPrimitive(fresh), "key" to JsonPrimitive("office-1"), "startChannel" to JsonPrimitive(400)))
            Files.writeString(dir.resolve("fixturePatches").resolve("$fresh.json"), canonicalEncode(JsonObject.serializer(), copy))
        }
        startShow()
        client.run()

        val review = client.review()
        assertEquals(WaitingChange.ADDED, review.kinds.single { it.folder == "fixturePatches" }.records.single().change)
        assertTrue(review.fixtures.single().contains("office-1"), review.fixtures.toString())
        assertTrue(review.moves.none { "reload" in it }, "named once, as fixtures: ${review.moves}")
    }

    @Test
    fun `the changes come in when the show stops, with auto-sync off`() = changesComeInAtStop(autoSync = false)

    @Test
    fun `the changes come in when the show stops, with auto-sync on`() = changesComeInAtStop(autoSync = true)

    private fun changesComeInAtStop(autoSync: Boolean) = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        transaction(state.database) { DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.single().autoSyncEnabled = autoSync }
        client.run()
        renames("Theirs", "Theirs 2")
        startShow()
        assertEquals(1, client.run().waiting)
        state.show.cueStackManager.deactivateStack(stackId, state)
        assertTrue(state.showOn.isOn(), "a stack stopping is not the show's end")
        kotlinx.coroutines.runBlocking { state.showEndSync.awaitTaken() }
        assertEquals(setOf("Act 1", "Theirs"), stacks())

        client.post("/api/rest/projects/$projectId/show/deactivate")
        kotlinx.coroutines.runBlocking { state.showEndSync.awaitTaken() }
        assertFalse(state.showOn.isOn())
        assertEquals(setOf("Act 1", "Theirs 2"), stacks())
        assertEquals(0, client.get("$sync/waiting").body<WaitingCountDto>().count)
    }

    private val sync get() = "/api/rest/projects/$projectId/sync"

    private suspend fun HttpClient.run(query: String = ""): SyncRunResult {
        val response: HttpResponse = post("$sync/run$query")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return TestJson.decodeFromString(SyncRunResult.serializer(), response.bodyAsText())
    }

    private suspend fun HttpClient.review(): WaitingReviewDto = get("$sync/waiting/review").body()

    private fun stacks() = transaction(state.database) { DaoProject[projectId].cueStacks.map { it.name }.toSet() }
}
