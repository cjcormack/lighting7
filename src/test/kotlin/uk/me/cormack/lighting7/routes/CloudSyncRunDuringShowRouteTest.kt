package uk.me.cormack.lighting7.routes

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.server.testing.testApplication
import org.eclipse.jgit.api.Git
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.sync.GitCredentials
import uk.me.cormack.lighting7.sync.JGitClient
import uk.me.cormack.lighting7.sync.SyncOutcome
import uk.me.cormack.lighting7.sync.SyncRunResult
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.inStack
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.nio.file.Files
import kotlin.test.assertEquals

/** `POST …/sync/run` with a cue stack running: it sends and leaves the rest, until asked to take it. */
class CloudSyncRunDuringShowRouteTest : RouteIntegrationTest() {

    private val tmp = Files.createTempDirectory("lighting7-run-during-show-")
    private val bare = tmp.resolve("show.git")

    override val localSyncRepos = true
    override val extraConfig get() = listOf("sync.workingTreeRoot" to tmp.resolve("sync").toString())

    @Before
    fun attachRepo() {
        Git.init().setBare(true).setDirectory(bare.toFile()).setInitialBranch("main").call().close()
        transaction(state.database) { DaoSyncConfig.new { project = DaoProject[projectId]; repoUrl = bare.toUri().toString() } }
    }

    @After
    fun deleteRepos() {
        tmp.toFile().deleteRecursively()
    }

    private fun peerRenames(from: String, to: String) {
        val clone = tmp.resolve("peer")
        Git.cloneRepository().setURI(bare.toUri().toString()).setDirectory(clone.toFile()).setBranch("main").call().use { git ->
            val file = Files.list(clone.resolve("cueStacks")).use { it.toList() }.single { "\"$from\"" in Files.readString(it) }
            Files.writeString(file, Files.readString(file).replace("\"$from\"", "\"$to\""))
            JGitClient.stageAll(git.repository)
            JGitClient.commit(git.repository, "Peer", "peer@example.com", "A peer's change")
            JGitClient.push(git.repository, "origin", "main", GitCredentials("", ""))
        }
    }

    @Test
    fun `a run leaves another desk's change waiting, and take=true brings it in`() = testApplication {
        mountTestApp(state)
        val client = jsonClient()
        val (stackId, cueId) = transaction(state.database) {
            val project = DaoProject[projectId]
            val stack = DaoCueStack.new { this.project = project; name = "Act 1" }
            DaoCueStack.new { this.project = project; name = "Theirs" }
            stack.id.value to DaoCue.new { this.project = project; name = "Opening" }.inStack(stack, sortOrder = 0).id.value
        }
        client.run()
        peerRenames("Theirs", "Theirs 2")
        state.show.cueStackManager.activateEntry(state, stackId, state.entryIdOf(cueId))

        val waited = client.run()
        assertEquals(SyncOutcome.NO_OP, waited.outcome)
        assertEquals(1, waited.waiting)
        assertEquals(setOf("Act 1", "Theirs"), stacks())

        val taken = client.run("?take=true")
        assertEquals(SyncOutcome.FAST_FORWARDED, taken.outcome)
        assertEquals(0, taken.waiting)
        assertEquals(setOf("Act 1", "Theirs 2"), stacks())
        assertEquals(setOf(stackId), state.show.cueStackManager.getActiveStackIds())
    }

    private suspend fun HttpClient.run(query: String = ""): SyncRunResult = post("/api/rest/projects/$projectId/sync/run$query").body()

    private fun stacks() = transaction(state.database) { DaoProject[projectId].cueStacks.map { it.name }.toSet() }
}
