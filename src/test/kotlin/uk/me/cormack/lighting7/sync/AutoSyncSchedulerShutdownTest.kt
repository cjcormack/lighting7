package uk.me.cormack.lighting7.sync

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoSyncConfigs
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * What a loop's tick throws, or its activity row fails with, must not leak out of the loop: a tick
 * blocked in JDBC or JGit does not see [AutoSyncScheduler.stop]'s cancel and runs on after
 * [State.shutdown] has closed the pool, and a running loop must outlive a row it cannot write.
 */
class AutoSyncSchedulerShutdownTest {

    private lateinit var workingRoot: Path
    private lateinit var state: State
    private val leaked = ConcurrentLinkedQueue<Throwable>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob() + CoroutineExceptionHandler { _, e -> leaked += e })
    private val nudges = SyncNudges()

    @Before
    fun setUp() {
        IntegrationTestDb.reset()
        workingRoot = Files.createTempDirectory("lighting7-autosync-stop-")
        state = State(testAppConfig("sync.workingTreeRoot" to workingRoot.toString()))
    }

    @After
    fun tearDown() {
        runCatching { state.shutdown() }
        runCatching { workingRoot.toFile().deleteRecursively() }
    }

    @Test
    fun `a tick that runs on past shutdown ends without leaking what the closed pool throws`() {
        val projectId = seedMinimalProject(state)
        enableAutoSync(projectId)
        val inTick = CountDownLatch(1)
        val release = CountDownLatch(1)
        val scheduler = scheduler { id ->
            inTick.countDown()
            // Blocking, as JDBC and JGit are: the cancel cannot reach it.
            release.await()
            transaction(state.database) { DaoProject.findById(id) }
        }
        scheduler.start()
        assertTrue(nudges.offer(REPO_URL))
        assertTrue(inTick.await(30, TimeUnit.SECONDS), "the nudge started a tick")

        try {
            // State.shutdown's order: stop the scheduler, then close the pool.
            scheduler.stop()
            state.shutdown()
        } finally {
            release.countDown()
        }
        runBlocking { withTimeout(30.seconds) { scope.coroutineContext.job.join() } }

        assertEquals(emptyList(), leaked.map { it.toString() })
    }

    @Test
    fun `a running loop outlives an activity row it cannot write`() {
        val projectId = seedMinimalProject(state)
        enableAutoSync(projectId)
        transaction(state.database) {
            exec("CREATE TRIGGER refuse_sync_log BEFORE INSERT ON sync_log_entry BEGIN SELECT RAISE(ABORT, 'refused'); END")
        }
        val pastRow = CountDownLatch(1)
        val scheduler = scheduler {
            throw object : RuntimeException("unexpected") {
                // The catch-all reads this for its result only after writing its RUN_FAILED row.
                override fun toString() = super.toString().also { pastRow.countDown() }
            }
        }
        try {
            scheduler.start()
            assertTrue(nudges.offer(REPO_URL))
            assertTrue(pastRow.await(30, TimeUnit.SECONDS), "the tick got past the row it could not write")

            assertEquals(emptyList(), leaked.map { it.toString() })
            assertEquals(2, scope.coroutineContext.job.children.count { it.isActive }, "the nudge listener and the loop run on")
        } finally {
            scheduler.stop()
        }
    }

    private fun enableAutoSync(projectId: Int) = transaction(state.database) {
        val project = DaoProject.findById(projectId)!!
        val cfg = DaoSyncConfig.find { DaoSyncConfigs.project eq project.id }.firstOrNull()
            ?: DaoSyncConfig.new { this.project = project }
        cfg.repoUrl = REPO_URL
        cfg.autoSyncEnabled = true
    }

    private fun scheduler(runSync: suspend (projectId: Int) -> Unit) = AutoSyncScheduler(
        state, RemoteSyncEngine(state, AuthResolver(cloud = null, localRepos = true)), nudges, CLOUD,
        scope = scope,
        runSync = { id, _, _, _ -> runSync(id) },
    )

    private companion object {
        const val CLOUD = "https://cloud.test"
        const val REPO_URL = "$CLOUD/git/org-1/show.git"
    }
}
