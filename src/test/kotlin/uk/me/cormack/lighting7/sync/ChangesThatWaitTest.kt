package uk.me.cormack.lighting7.sync

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.eclipse.jgit.api.Git
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** Other desks' changes wait while a show is on, are counted, and come in when it ends. */
class ChangesThatWaitTest {

    private val tmp: Path = Files.createTempDirectory("lighting7-waiting-")
    private val bare = tmp.resolve("show.git")
    private val states = mutableListOf<State>()

    @Before
    fun setUp() = Git.init().setBare(true).setDirectory(bare.toFile()).setInitialBranch("main").call().close()

    @After
    fun tearDown() {
        states.forEach { runCatching { it.shutdown() } }
        tmp.toFile().deleteRecursively()
    }

    private inner class Desk(val name: String) {
        var state = open()
        val auth = AuthResolver(cloud = null, localRepos = true)
        var engine = RemoteSyncEngine(state, auth)
        var projectId = 0
        var clock = 0L

        fun open() = State(
            testAppConfig(
                "database.path" to tmp.resolve("$name.db").toString(),
                "sync.workingTreeRoot" to tmp.resolve("$name-sync").toString(),
                "promptBooks.scriptStoreRoot" to tmp.resolve("$name-scripts").toString(),
                "stage.sceneImageStoreRoot" to tmp.resolve("$name-images").toString(),
            ),
        ).also { states += it; aim(it) }

        /** The end-of-show runs go through this desk's engine, and its clock is the test's. */
        private fun aim(state: State) {
            state.showEndSync.run = { id -> runSync(id) }
            state.showOn.nanoClock = { clock }
        }

        fun <T> db(block: () -> T): T = transaction(state.database) { block() }

        suspend fun runSync(id: Int, take: Boolean = false): SyncRunResult {
            val (uuid, install) = db { DaoProject[id].uuid to DaoInstall.all().first() }
            return engine.runSync(id, uuid, install.uuid, install.friendlyName, take = take)
        }

        fun sync(): SyncRunResult = runBlocking { runSync(projectId) }

        fun seed() = apply {
            projectId = seedMinimalProject(state)
            db { DaoSyncConfig.new { project = DaoProject[projectId]; repoUrl = bare.toUri().toString() } }
            listOf("Shared", "Theirs").forEach { add(it) }
            assertEquals(SyncOutcome.PUSHED, sync().outcome)
        }

        fun join() = apply {
            projectId = runBlocking { CloudSyncImporter(state, auth).import(bare.toUri().toString(), null, null) }.projectId
        }

        /** The desk stopped and started again on the same database. */
        fun restart() {
            state.showOn.flush()
            state.shutdown()
            state = open()
            engine = RemoteSyncEngine(state, auth)
            state.showOn.restore()
            runBlocking { state.waitingChanges.recountAll() }
        }

        fun add(name: String) = db { DaoCueStack.new { project = DaoProject[projectId]; this.name = name } }

        fun rename(from: String, to: String) = db { DaoProject[projectId].cueStacks.single { it.name == from }.name = to }

        fun names() = db { DaoProject[projectId].cueStacks.map { it.name }.toSet() }

        fun apply(take: Boolean = false, expect: String? = null): SyncRunResult {
            val (uuid, install) = db { DaoProject[projectId].uuid to DaoInstall.all().first() }
            return runBlocking { engine.applySession(projectId, uuid, install.uuid, install.friendlyName, take, expect) }
        }

        fun review() = runBlocking { state.waitingChanges.review(projectId) }

        fun waiting() = state.waitingChanges.of(projectId)

        fun taken() = runBlocking { state.showEndSync.awaitTaken() }
    }

    /** Desk A with a show on, holding desk B's rename of "Theirs" as waiting. */
    private fun waitingOnA(): Pair<Desk, Desk> {
        val a = Desk("a").seed()
        val b = Desk("b").join()
        b.rename("Theirs", "Theirs 2")
        assertEquals(SyncOutcome.PUSHED, b.sync().outcome)
        a.state.showOn.stackStarted()
        assertEquals(1, a.sync().waiting)
        assertEquals(1, a.waiting().count)
        return a to b
    }

    @Test
    fun `the changes come in after 30 quiet minutes, and not at 29`() {
        val (a, _) = waitingOnA()
        a.state.showOn.stackStopped()
        a.clock += 29.minutes.inWholeNanoseconds
        assertTrue(a.state.showOn.isOn())
        a.taken()
        assertEquals(setOf("Shared", "Theirs"), a.names())

        a.clock += 1.minutes.inWholeNanoseconds
        assertFalse(a.state.showOn.isOn())
        a.taken()
        assertEquals(setOf("Shared", "Theirs 2"), a.names())
        assertEquals(WaitingSummary.NONE, a.waiting())
    }

    @Test
    fun `a restart with changes waiting counts them again and takes nothing`() {
        val (a, b) = waitingOnA()
        val from = a.waiting().from
        a.restart()
        assertTrue(a.state.showOn.isOn())
        assertEquals(WaitingSummary(1, from), a.waiting())
        assertEquals(listOf(b.db { DaoInstall.all().first().friendlyName }), from)
        a.taken()
        assertEquals(setOf("Shared", "Theirs"), a.names())

        a.state.showOn.stopPressed()
        a.taken()
        assertEquals(setOf("Shared", "Theirs 2"), a.names())
    }

    @Test
    fun `this desk's own edit since its send is not counted as waiting`() {
        val (a, _) = waitingOnA()
        a.add("Mine")
        a.sync()
        assertEquals(1, a.waiting().count)
    }

    @Test
    fun `nothing is counted while no show is on`() {
        val a = Desk("a").seed()
        val b = Desk("b").join()
        b.rename("Theirs", "Theirs 2")
        b.sync()
        runBlocking { a.state.waitingChanges.recount(a.projectId) }
        assertEquals(WaitingSummary.NONE, a.waiting())
    }

    @Test
    fun `a show-end run that fails keeps its count and is tried again`() {
        val (a, _) = waitingOnA()
        var tries = 0
        a.state.showEndSync.retryAfter = 10.milliseconds
        a.state.showEndSync.run = { id ->
            if (++tries == 1) throw SyncException(SyncErrorCode.PUSH_REJECTED, "The cloud refused it.")
            assertTrue(a.state.showEndSync.owes(id))
            assertEquals(1, a.waiting().count, "a failed run leaves the count")
            a.runSync(id)
        }
        a.state.showOn.stopPressed()
        a.taken()
        assertEquals(2, tries)
        assertEquals(setOf("Shared", "Theirs 2"), a.names())
        assertFalse(a.state.showEndSync.owes(a.projectId))
        assertEquals(WaitingSummary.NONE, a.waiting())
    }

    @Test
    fun `a show that starts and ends while the last end's run finishes still has its changes taken`() {
        val (a, _) = waitingOnA()
        var tries = 0
        var endAfterRead = false
        a.state.showEndSync.run = { id ->
            if (++tries == 1) {
                a.state.showOn.stackStarted()
                endAfterRead = true
            }
            a.runSync(id)
        }
        a.state.showEndSync.showIsOn = {
            a.state.showOn.isOn().also {
                if (endAfterRead) {
                    endAfterRead = false
                    thread { a.state.showOn.stopPressed() }.join()
                }
            }
        }
        a.state.showOn.stopPressed()
        a.taken()
        assertEquals(2, tries)
        assertEquals(setOf("Shared", "Theirs 2"), a.names())
        assertEquals(WaitingSummary.NONE, a.waiting())
    }

    @Test
    fun `a show that starts and ends during a show-end run has its changes taken`() {
        val (a, _) = waitingOnA()
        var tries = 0
        a.state.showEndSync.run = { id ->
            if (++tries == 1) {
                a.state.showOn.stackStarted()
                assertEquals(1, a.runSync(id).waiting)
                a.state.showOn.stopPressed()
            } else {
                a.runSync(id)
            }
        }
        a.state.showOn.stopPressed()
        a.taken()
        assertEquals(2, tries)
        assertEquals(setOf("Shared", "Theirs 2"), a.names())
        assertEquals(WaitingSummary.NONE, a.waiting())
    }

    @Test
    fun `a show that ends while a failed run waits to try again takes its changes at once`() {
        val (a, _) = waitingOnA()
        var tries = 0
        val failed = CountDownLatch(1)
        a.state.showEndSync.retryAfter = 10.minutes
        a.state.showEndSync.run = { id ->
            if (++tries == 1) {
                failed.countDown()
                throw SyncException(SyncErrorCode.PUSH_REJECTED, "The cloud refused it.")
            }
            a.runSync(id)
        }
        a.state.showOn.stopPressed()
        failed.await()
        Thread.sleep(200) // so that the job is waiting to try again; the end must reach it there
        a.state.showOn.stackStarted()
        a.state.showOn.stopPressed()
        runBlocking { withTimeout(1.minutes) { a.state.showEndSync.awaitTaken() } }
        assertEquals(2, tries)
        assertEquals(setOf("Shared", "Theirs 2"), a.names())
        assertEquals(WaitingSummary.NONE, a.waiting())
    }

    @Test
    fun `applying a conflict during a show needs the take, held to the review, and counts again`() {
        val (a, _) = waitingOnA()
        a.rename("Theirs", "Mine")
        assertEquals(SyncOutcome.CONFLICTS_PENDING, a.sync().outcome)
        val stack = a.db { DaoProject[a.projectId].cueStacks.single { it.name == "Mine" }.uuid }
        a.db {
            ConflictSession.resolve(
                ConflictSession.findActive(a.projectId)!!,
                listOf(ResolutionEntry(RecordFolders.CUE_STACKS, stack, ConflictResolution.REMOTE.name)),
            )
        }
        assertEquals(1, a.waiting().count)

        assertEquals(SyncErrorCode.WAITING_UNCONFIRMED, assertFailsWith<SyncException> { a.apply() }.code)
        assertEquals(SyncErrorCode.WAITING_CHANGED, assertFailsWith<SyncException> { a.apply(take = true, expect = "stale") }.code)
        assertEquals(setOf("Shared", "Mine"), a.names())

        assertEquals(SyncOutcome.MERGED, a.apply(take = true, expect = a.review().token).outcome)
        assertEquals(setOf("Shared", "Theirs 2"), a.names())
        assertEquals(WaitingSummary.NONE, a.waiting())
    }

    @Test
    fun `this desk's unsent change to the show's origin does not read as a whole-show reload`() {
        val (a, _) = waitingOnA()
        a.db {
            DaoProject[a.projectId].detachedFromVenueUuid = java.util.UUID.randomUUID()
            DaoProject[a.projectId].detachedFromVersion = 2
        }
        runBlocking { a.engine.snapshotHeld(a.projectId) }
        val review = a.review()
        assertEquals(1, review.count)
        assertFalse(review.reloadsShow)
        assertFalse(review.mayHoldGo)
    }
}
