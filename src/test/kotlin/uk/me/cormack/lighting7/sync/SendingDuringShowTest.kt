package uk.me.cormack.lighting7.sync

import kotlinx.coroutines.runBlocking
import org.eclipse.jgit.api.Git
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoPromptBook
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoStageElement
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoSyncConfigs
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.StageElementKind
import uk.me.cormack.lighting7.models.StageElementLayer
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.testsupport.scenePng
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A sync while a show is on: this desk's changes go out merged with the other desks', whose own changes wait. */
class SendingDuringShowTest {

    private val tmp: Path = Files.createTempDirectory("lighting7-sending-")
    private val bare = tmp.resolve("show.git")
    private val desks = mutableListOf<Desk>()

    @Before
    fun setUp() = Git.init().setBare(true).setDirectory(bare.toFile()).setInitialBranch("main").call().close()

    @After
    fun tearDown() {
        desks.forEach { runCatching { it.state.shutdown() } }
        tmp.toFile().deleteRecursively()
    }

    private inner class Desk(name: String, push: Boolean = true) {
        val state = State(
            testAppConfig(
                "database.path" to tmp.resolve("$name.db").toString(),
                "sync.workingTreeRoot" to tmp.resolve("$name-sync").toString(),
                "promptBooks.scriptStoreRoot" to tmp.resolve("$name-scripts").toString(),
                "stage.sceneImageStoreRoot" to tmp.resolve("$name-images").toString(),
                "sync.push" to push.toString(),
            ),
        ).also { desks += this }
        val auth = AuthResolver(cloud = null, localRepos = true)
        val engine = RemoteSyncEngine(state, auth)
        var projectId = 0

        fun <T> db(block: () -> T): T = transaction(state.database) { block() }

        fun seed() = apply {
            projectId = seedMinimalProject(state)
            db { DaoSyncConfig.new { project = DaoProject[projectId]; repoUrl = bare.toUri().toString() } }
            listOf("Shared", "Mine", "Theirs").forEach(::add)
            assertEquals(SyncOutcome.PUSHED, sync().outcome)
        }

        fun join() = apply {
            projectId = runBlocking { CloudSyncImporter(state, auth).import(bare.toUri().toString(), null, null) }.projectId
        }

        fun sync(take: Boolean = false): SyncRunResult {
            val (uuid, install) = db { DaoProject[projectId].uuid to DaoInstall.all().first() }
            return runBlocking { engine.runSync(projectId, uuid, install.uuid, install.friendlyName, take = take) }
        }

        /** One tick of auto-sync. */
        fun tick(): AutoSyncScheduler.TickResult {
            db { config().autoSyncEnabled = true }
            val scheduler = AutoSyncScheduler(state, engine)
            return try {
                runBlocking { scheduler.runOneTick(projectId) }
            } finally {
                scheduler.stop()
            }
        }

        fun log() = SyncLogger(state).list(projectId).map { it.event }

        /** A sync that lands, with the rows and the watermark then as they stood before it. */
        fun syncLosingTheAnswer() {
            val before = db { config().lastSyncedSha }!!
            sync()
            JGitClient.open(SyncWorkingTree(state).pathFor(db { DaoProject[projectId].uuid }))!!.use {
                SyncStateBookkeeping.bootstrapAt(state.database, projectId, it, before)
            }
            db { config().lastSyncedSha = before }
        }

        private fun config() = DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.single()

        fun times(curtain: String, intervalMinutes: Long) = db {
            DaoProject[projectId].apply { curtainTime = curtain; intervalLength = Duration.ofMinutes(intervalMinutes) }
        }

        fun times() = db { DaoProject[projectId].let { it.curtainTime to it.intervalLength } }

        fun showOn() = state.showOn.stackStarted()

        fun showOver() = state.showOn.stopPressed()

        fun add(name: String) = db { DaoCueStack.new { project = DaoProject[projectId]; this.name = name }.uuid }

        fun rename(from: String, to: String) = db { DaoProject[projectId].cueStacks.single { it.name == from }.name = to }

        fun names() = db { DaoProject[projectId].cueStacks.map { it.name }.toSet() }

        fun head() = JGitClient.open(SyncWorkingTree(state).pathFor(db { DaoProject[projectId].uuid }))!!.use { JGitClient.head(it)!!.sha }

        fun session() = db { ConflictSession.findActive(projectId)?.id?.value }
    }

    private fun remoteHead(): String = Git.open(bare.toFile()).use { it.repository.resolve("refs/heads/main").name }

    private fun remoteFile(path: String): ByteArray? = Git.open(bare.toFile()).use { git ->
        val repo = git.repository
        val tree = tmp.resolve("tree-${System.nanoTime()}")
        JGitClient.extractTree(repo, "refs/heads/main", tree)
        tree.resolve(path).takeIf(Files::exists)?.let(Files::readAllBytes)
    }

    /** Desk A with a show on, and desk B, each on the same show; B's [theirs] is on the remote. */
    private fun duringShow(theirs: Desk.() -> Unit = { rename("Theirs", "Theirs 2") }): Pair<Desk, Desk> {
        val a = Desk("a").seed()
        val b = Desk("b").join()
        b.theirs()
        assertEquals(SyncOutcome.PUSHED, b.sync().outcome)
        a.showOn()
        return a to b
    }

    @Test
    fun `with changes on each side ours go out, theirs wait, and the same record edited again goes out too`() {
        val (a, b) = duringShow()
        a.rename("Mine", "Mine 2")

        val sent = a.sync()

        assertEquals(SyncOutcome.PUSHED, sent.outcome)
        assertEquals(1, sent.waiting)
        assertTrue("1 change from other desks waits" in sent.message, sent.message)
        assertEquals(remoteHead(), sent.headSha)
        assertEquals(setOf("Shared", "Mine 2", "Theirs"), a.names(), "nothing came in")
        assertTrue(a.head() != remoteHead(), "this desk's branch stays where its show is")

        a.rename("Mine 2", "Mine 3")
        val again = a.sync()
        assertEquals(SyncOutcome.PUSHED, again.outcome, again.message)
        assertEquals(1, again.waiting)
        assertNull(a.session())

        b.sync()
        assertEquals(setOf("Shared", "Mine 3", "Theirs 2"), b.names())
        val c = Desk("c").join()
        assertEquals(b.names(), c.names(), "a third desk takes the merge")

        a.showOver()
        assertEquals(SyncOutcome.FAST_FORWARDED, a.sync().outcome)
        assertEquals(b.names(), a.names())
        assertEquals(remoteHead(), a.head())
    }

    @Test
    fun `two runs in a row send once and go on saying what waits`() {
        val (a, _) = duringShow()
        a.rename("Mine", "Mine 2")
        a.sync()
        val tip = remoteHead()

        val second = a.sync()

        assertEquals(SyncOutcome.NO_OP, second.outcome)
        assertEquals(1, second.waiting)
        assertEquals(tip, remoteHead())
    }

    @Test
    fun `an auto-sync tick sends an edit and takes nothing, and the first after the show takes what waited`() {
        val (a, b) = duringShow()
        a.rename("Mine", "Mine 2")

        assertEquals(AutoSyncScheduler.TickResult.Ran, a.tick())

        assertEquals(setOf("Shared", "Mine 2", "Theirs"), a.names(), "nothing came in")
        b.sync()
        assertEquals(setOf("Shared", "Mine 2", "Theirs 2"), b.names(), "the edit went out")
        val before = a.log()
        val tip = remoteHead()
        assertEquals(AutoSyncScheduler.TickResult.Ran, a.tick())
        assertEquals(before, a.log(), "a tick with nothing new to send writes no row, though changes wait")
        assertEquals(tip, remoteHead())

        a.showOver()
        assertEquals(AutoSyncScheduler.TickResult.Ran, a.tick())
        assertEquals(b.names(), a.names())
    }

    @Test
    fun `a run that asks to take does, with the show still on`() {
        val (a, _) = duringShow()
        a.rename("Mine", "Mine 2")

        assertEquals(SyncOutcome.MERGED, a.sync(take = true).outcome)

        assertEquals(setOf("Shared", "Mine 2", "Theirs 2"), a.names())
    }

    @Test
    fun `a show that starts as a merge is about to come in makes it wait`() {
        val (a, _) = duringShow()
        a.showOver()
        a.rename("Mine", "Mine 2")
        a.engine.beforeImport = { a.showOn() }

        val result = a.sync()

        assertEquals(SyncOutcome.PUSHED, result.outcome)
        assertEquals(1, result.waiting)
        assertEquals(setOf("Shared", "Mine 2", "Theirs"), a.names())
    }

    @Test
    fun `another desk's push between the merge and ours is merged with too`() {
        val (a, b) = duringShow()
        a.rename("Mine", "Mine 2")
        a.engine.beforePush = {
            a.engine.beforePush = null
            b.rename("Shared", "Shared 2")
            b.sync()
        }

        val result = a.sync()

        assertEquals(SyncOutcome.PUSHED, result.outcome)
        assertEquals(2, result.waiting)
        b.sync()
        assertEquals(setOf("Shared 2", "Mine 2", "Theirs 2"), b.names())
        assertEquals(setOf("Shared", "Mine 2", "Theirs"), a.names())
    }

    @Test
    fun `a send whose answer was lost is no conflict when its record is edited again`() {
        val (a, _) = duringShow()
        a.rename("Mine", "Mine 2")
        a.syncLosingTheAnswer()
        a.rename("Mine 2", "Mine 3")

        assertEquals(SyncOutcome.PUSHED, a.sync().outcome)
        assertNull(a.session())
    }

    @Test
    fun `a send whose answer was lost is no conflict once the show is over either`() {
        val (a, _) = duringShow()
        a.rename("Mine", "Mine 2")
        a.syncLosingTheAnswer()
        a.showOver()
        a.rename("Mine 2", "Mine 3")

        val result = a.sync()

        assertEquals(SyncOutcome.MERGED, result.outcome, result.message)
        assertEquals(setOf("Shared", "Mine 3", "Theirs 2"), a.names())
    }

    @Test
    fun `a record sent with a lost answer and then deleted stays deleted`() {
        val (a, b) = duringShow()
        a.add("Extra")
        a.syncLosingTheAnswer()
        a.db { DaoProject[a.projectId].cueStacks.single { it.name == "Extra" }.delete() }

        val result = a.sync()

        assertEquals(SyncOutcome.PUSHED, result.outcome, result.message)
        assertEquals(1, result.waiting)
        b.sync()
        assertEquals(setOf("Shared", "Mine", "Theirs 2"), b.names())
        a.showOver()
        a.sync()
        assertEquals(b.names(), a.names())
    }

    @Test
    fun `a record both desks edited alike is no conflict when edited again`() {
        val (a, b) = duringShow { rename("Shared", "Shared 2") }
        a.rename("Shared", "Shared 2")
        assertEquals(SyncOutcome.NO_OP, a.sync().outcome)
        a.rename("Shared 2", "Shared 3")

        val result = a.sync()

        assertEquals(SyncOutcome.PUSHED, result.outcome, result.message)
        b.sync()
        assertEquals(setOf("Shared 3", "Mine", "Theirs"), b.names())
    }

    @Test
    fun `times set here during the show go out over another desk's that wait`() {
        val (a, b) = duringShow { times("19:45", 15) }
        assertEquals(1, a.sync().waiting)
        a.times("20:00", 25)

        val result = a.sync()

        assertEquals(SyncOutcome.PUSHED, result.outcome, result.message)
        assertEquals(0, result.waiting)
        b.sync()
        assertEquals("20:00" to Duration.ofMinutes(25), b.times())
        a.showOver()
        a.sync()
        assertEquals("20:00" to Duration.ofMinutes(25), a.times())
    }

    @Test
    fun `a time another desk changes after both had set it alike is not put back`() {
        val (a, b) = duringShow { times("20:00", 15) }
        a.times("20:00", 15)
        assertEquals(SyncOutcome.NO_OP, a.sync().outcome)
        b.times("20:15", 15)
        b.sync()
        a.rename("Mine", "Mine 2")

        assertEquals(1, a.sync().waiting)

        b.sync()
        assertEquals("20:15" to Duration.ofMinutes(15), b.times())
    }

    @Test
    fun `a rehearsal leaves no copy of the database behind`() {
        val (a, _) = duringShow()
        a.rename("Mine", "Mine 2")
        a.sync()

        assertEquals(emptyList(), Files.list(a.state.rehearsalRoot).use { it.toList() })
    }

    @Test
    fun `the same record changed on both desks is a conflict, and nothing goes out`() {
        val (a, _) = duringShow()
        a.rename("Theirs", "Ours")
        val tip = remoteHead()

        assertEquals(SyncOutcome.CONFLICTS_PENDING, a.sync().outcome)
        assertEquals(tip, remoteHead())
    }

    @Test
    fun `a Look deleted here while another desk adds a layer using it is not pushed`() {
        val a = Desk("a").seed()
        a.db {
            val project = DaoProject[a.projectId]
            DaoLook.new { this.project = project; name = "Wash" }
            DaoCue.new { this.project = project; name = "Opening" }
        }
        a.sync()
        val b = Desk("b").join()
        b.db {
            val project = DaoProject[b.projectId]
            DaoCueLayer.new { cue = project.cues.single(); look = project.looks.single(); targets = emptyList(); sortOrder = 0 }
        }
        b.sync()
        a.showOn()
        a.db { DaoProject[a.projectId].looks.single().delete() }
        val tip = remoteHead()

        assertFails { a.sync() }

        assertEquals(tip, remoteHead())
        assertTrue(a.db { DaoProject[a.projectId].looks.empty() }, "this desk's show is as it was")
    }

    @Test
    fun `the other desk's new script PDF and scene image stay in the pushed tree`() {
        val pdf = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".toByteArray()
        val pdfHash = RecordHasher.sha256Hex(pdf)
        val image = scenePng(16, 8)
        lateinit var imageHash: String
        val (a, _) = duringShow {
            val uuid = db { DaoProject[projectId].uuid }.toString()
            val stored = state.promptScriptPath(uuid, pdfHash)
            Files.createDirectories(stored.parent)
            Files.write(stored, pdf)
            imageHash = state.sceneImages.store(uuid, image, "image/png").hash
            db {
                DaoPromptBook.new { project = DaoProject[projectId]; scriptHash = pdfHash; scriptFileName = "act.pdf"; pageCount = 1; coverPages = 0 }
                DaoStageElement.new {
                    project = DaoProject[projectId]
                    name = "Cloth"; kind = StageElementKind.DRAPE.name; layer = StageElementLayer.SET.name
                    params = """{"role":"BACKCLOTH","paint":{"front":"$imageHash"}}"""
                }
            }
        }
        a.rename("Mine", "Mine 2")

        assertEquals(SyncOutcome.PUSHED, a.sync().outcome)

        assertContentEquals(pdf, remoteFile("promptScripts/$pdfHash.pdf"))
        assertContentEquals(image, remoteFile("sceneImages/$imageHash.png"))
    }

    @Test
    fun `another desk's run records are not counted`() {
        val (a, _) = duringShow {
            db { DaoShowRun.new { project = DaoProject[projectId]; kind = ShowRunKind.PERFORMANCE; startedAt = Instant.now() } }
        }

        val result = a.sync()

        assertEquals(SyncOutcome.NO_OP, result.outcome)
        assertEquals(0, result.waiting)
        assertEquals("Nothing to send.", result.message)
    }

    @Test
    fun `a pull-only desk takes nothing and sends nothing`() {
        val a = Desk("a").seed()
        val pullOnly = Desk("p", push = false).join()
        a.rename("Theirs", "Theirs 2")
        a.sync()
        pullOnly.showOn()
        pullOnly.rename("Mine", "Mine 2")
        val tip = remoteHead()

        val result = pullOnly.sync()

        assertEquals(SyncOutcome.NO_OP, result.outcome)
        assertEquals(1, result.waiting)
        assertEquals(tip, remoteHead())
        pullOnly.showOver()
        assertEquals(SyncOutcome.MERGED, pullOnly.sync().outcome)
        assertEquals(setOf("Shared", "Mine 2", "Theirs 2"), pullOnly.names())
    }
}
