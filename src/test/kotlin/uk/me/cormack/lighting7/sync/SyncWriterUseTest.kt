package uk.me.cormack.lighting7.sync

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.eclipse.jgit.api.Git
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoProjects
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoSyncState
import uk.me.cormack.lighting7.models.DaoSyncStates
import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.state.WriterHolds
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.testsupport.ConnectionHold
import uk.me.cormack.lighting7.testsupport.assertExportsEqual
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.seedRichProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import uk.me.cormack.lighting7.testsupport.withTestSentry
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a sync run does on the one connection a GO needs: its bookkeeping, and never a read of the show. */
class SyncWriterUseTest {
    private val tmp = Files.createTempDirectory("lighting7-sync-writer-")
    private val bare = tmp.resolve("show.git")
    private lateinit var state: State
    private lateinit var engine: RemoteSyncEngine

    @Before
    fun setUp() {
        Git.init().setBare(true).setDirectory(bare.toFile()).setInitialBranch("main").call().close()
        state = State(testAppConfig("database.path" to tmp.resolve("desk.db").toString(), "sync.workingTreeRoot" to tmp.resolve("sync").toString()))
        engine = RemoteSyncEngine(state, AuthResolver(cloud = null, localRepos = true))
    }

    @After
    fun tearDown() {
        runCatching { state.shutdown() }
        tmp.toFile().deleteRecursively()
    }

    private fun attach(projectId: Int) = transaction(state.database) {
        DaoSyncConfig.new { project = DaoProject[projectId]; repoUrl = bare.toUri().toString() }
    }

    private fun identity(projectId: Int) = transaction(state.database) {
        DaoInstall.all().first().let { Triple(DaoProject[projectId].uuid, it.uuid, it.friendlyName) }
    }

    private fun sync(projectId: Int) = identity(projectId).let { (project, install, name) ->
        runBlocking { engine.runSync(projectId, project, install, name) }
    }

    private fun addStacks(projectId: Int, names: List<String>) = transaction(state.database) {
        names.forEach { DaoCueStack.new { project = DaoProject[projectId]; name = it } }
    }

    /** The statements [block]'s sync run makes on the writer, their values left out. */
    private fun onTheWriter(block: () -> Unit): List<String> {
        val statements = CopyOnWriteArrayList<String>()
        val logger = LoggerFactory.getLogger("Exposed") as Logger // Exposed writes each statement to it at debug.
        val level = logger.level
        // Called on the thread that runs the statement, so it sees that thread's lane.
        val appender = object : AppenderBase<ILoggingEvent>() {
            override fun append(event: ILoggingEvent) {
                if (WriterHolds.isMeasuring && DbLane.current == null) statements += event.formattedMessage.replace(VALUES, "?")
            }
        }.apply { start() }
        logger.addAppender(appender)
        logger.level = Level.DEBUG
        try {
            block()
        } finally {
            logger.level = level
            logger.detachAppender(appender)
        }
        return statements
    }

    private val showTables = ProjectExporter.KINDS.flatMap { it.tables }.toSet() - DaoProjects

    private fun List<String>.reading(tables: Collection<String>) =
        filter { statement -> tables.any { Regex("\\b$it\\b").containsMatchIn(statement) } }

    @Test
    fun `a run with nothing new uses the writer the same however big the show, and reads neither it nor sync_state there`() {
        val projectId = seedMinimalProject(state)
        attach(projectId)
        addStacks(projectId, listOf("One"))
        sync(projectId)
        val small = onTheWriter { assertEquals(SyncOutcome.NO_OP, sync(projectId).outcome) }

        addStacks(projectId, List(200) { "Stack $it" })
        sync(projectId)
        val large = onTheWriter { assertEquals(SyncOutcome.NO_OP, sync(projectId).outcome) }

        assertTrue(small.isNotEmpty(), "the run was watched")
        assertEquals(small, large)
        assertEquals(emptyList(), large.reading(showTables.map { it.tableName } + DaoSyncStates.tableName))
    }

    @Test
    fun `a push writes the sync_state rows of what it sent, and no others`() {
        val projectId = seedMinimalProject(state)
        attach(projectId)
        addStacks(projectId, List(50) { "Stack $it" })
        sync(projectId)
        fun ids() = transaction(state.database) { DaoSyncState.find { DaoSyncStates.project eq projectId }.map { it.id.value }.toSet() }
        val before = ids()
        transaction(state.database) { DaoProject[projectId].cueStacks.first().name = "Renamed" }

        val used = onTheWriter { assertEquals(SyncOutcome.PUSHED, sync(projectId).outcome) }

        assertEquals(before.size - 1, (before intersect ids()).size)
        assertEquals(emptyList(), used.reading(showTables.map { it.tableName }))
        assertEquals(2, used.reading(listOf(DaoSyncStates.tableName)).size, "a delete and an insert: $used")
    }

    @Test
    fun `a snapshot is taken while the writer is held, and holds what an export on it does`() {
        val projectId = seedRichProject(state)
        val (project, install, name) = identity(projectId)
        val engine = SnapshotEngine(state)
        runBlocking { engine.snapshot(projectId, project, install, name, message = null) }
        val exported = tmp.resolve("exported")
        ProjectExporter(state).export(projectId, exported)
        val committed = tmp.resolve("committed")
        JGitClient.open(SyncWorkingTree(state).pathFor(project))!!.use { repo ->
            for ((path, content) in JGitClient.walkTree(repo, "HEAD")) {
                if (path.startsWith(".git")) continue
                Files.createDirectories(committed.resolve(path).parent)
                Files.writeString(committed.resolve(path), content)
            }
        }
        RecordHasher.BINARY_DIRS.forEach { exported.resolve(it).toFile().deleteRecursively() }
        assertExportsEqual(exported, committed)

        val hold = ConnectionHold(state.database).apply { take() }
        try {
            val again = runBlocking {
                withTimeout(20_000) { engine.snapshot(projectId, project, install, name, message = null, logNoop = false) }
            }
            assertTrue(again.noChanges)
        } finally {
            hold.release()
        }
    }

    @Test
    fun `a row whose commit the repo has lost is written again`() {
        val projectId = seedMinimalProject(state)
        attach(projectId)
        addStacks(projectId, listOf("One", "Two"))
        sync(projectId)
        transaction(state.database) {
            DaoSyncState.find { DaoSyncStates.project eq projectId }.forEach { it.lastSyncedSha = "0".repeat(40) }
        }
        transaction(state.database) { DaoProject[projectId].cueStacks.first().name = "Renamed" }

        val head = sync(projectId).headSha

        assertEquals(setOf(head), transaction(state.database) { DaoSyncState.find { DaoSyncStates.project eq projectId }.map { it.lastSyncedSha }.toSet() })
    }

    @Test
    fun `a push brings the rows to what it sent even when the config names that commit already`() {
        val projectId = seedMinimalProject(state)
        attach(projectId)
        addStacks(projectId, listOf("One"))
        sync(projectId)
        addStacks(projectId, listOf("Two"))
        val (project, install, name) = identity(projectId)
        runBlocking { SnapshotEngine(state).snapshot(projectId, project, install, name, message = null) }
        JGitClient.open(SyncWorkingTree(state).pathFor(project))!!.use { repo ->
            val head = JGitClient.head(repo)!!.sha
            transaction(state.database) { DaoSyncConfig.all().single().lastSyncedSha = head }

            val pushed = sync(projectId)

            assertEquals(SyncOutcome.PUSHED to head, pushed.outcome to pushed.headSha)
            assertEquals(
                RecordHasher.fromRef(repo, head).mapValues { it.value.toMeta() },
                SyncStateBookkeeping.readMeta(state.database, projectId, repo),
            )
        }
    }

    @Test
    fun `a run's trace says how long each phase held the writer`() {
        val projectId = seedMinimalProject(state)
        attach(projectId)
        val run = withTestSentry { captured ->
            sync(projectId)
            captured.transactions.single { it.transaction == "sync.run" }
        }
        val held = run.contexts.trace!!.data.filterKeys { it.startsWith("sync.writer_hold.") }
        // The first sync writes every sync_state row, and the snapshot that committed is logged.
        assertEquals(listOf(SyncHoldPhase.OTHER, SyncHoldPhase.SNAPSHOT, SyncHoldPhase.SYNC_STATE).map(SyncHoldPhase::dataKey).toSet(), held.keys)
        assertTrue(held.values.all { (it as Double) > 0 }, "$held")
    }

    private companion object {
        val VALUES = Regex("""'[^']*'|\b\d+\b|x'[0-9a-f]*'""")
    }
}
