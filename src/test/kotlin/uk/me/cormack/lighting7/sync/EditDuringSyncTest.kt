package uk.me.cormack.lighting7.sync

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.eclipse.jgit.api.Git
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.dao.flushCache
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.models.CueStackEntryKind
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRunMark
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoSyncConfigs
import uk.me.cormack.lighting7.models.DaoSyncState
import uk.me.cormack.lighting7.models.DaoSyncStates
import uk.me.cormack.lighting7.models.ShowPhase
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.ShowRunMarkKind
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.sync.dto.TombstoneJson
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An edit saved while a sync runs, landed just before the import on every path that imports: it is kept,
 * merged or a conflict, and never written over or sent back as a revert of the other desk's work.
 */
class EditDuringSyncTest {

    /** The paths a show's sync imports on. */
    private enum class Route(val landsAt: Int) {
        FAST_FORWARD(1), MERGE(1),

        /** A merge whose push the peer beat, so its second import is the retry's. */
        RETRY(2), APPLY(1),
    }

    private val tmp = Files.createTempDirectory("lighting7-edit-during-sync-")
    private val bare = tmp.resolve("show.git")
    private lateinit var state: State
    private lateinit var engine: RemoteSyncEngine
    private var projectId = 0
    private var imports = 0

    @Before
    fun setUp() = openDesk()

    @After
    fun tearDown() {
        runCatching { state.shutdown() }
        tmp.toFile().deleteRecursively()
    }

    private fun openDesk() {
        bare.toFile().deleteRecursively()
        Git.init().setBare(true).setDirectory(bare.toFile()).setInitialBranch("main").call().close()
        val desk = Files.createTempDirectory(tmp, "desk-")
        state = State(testAppConfig("database.path" to desk.resolve("desk.db").toString(), "sync.workingTreeRoot" to desk.resolve("sync").toString()))
        engine = RemoteSyncEngine(state, AuthResolver(cloud = null, localRepos = true))
        projectId = seedMinimalProject(state)
        imports = 0
        engine.beforeImport = { imports++ }
        transaction(state.database) {
            DaoSyncConfig.new { project = DaoProject[projectId]; repoUrl = bare.toUri().toString() }
        }
        listOf("Shared", "Mine", "Target", "Doomed", "Contest").forEach(::add)
    }

    /** [test] on a fresh desk for each route. */
    private fun onEachRoute(routes: List<Route> = Route.entries, test: (Route) -> Unit) {
        routes.forEachIndexed { i, route ->
            if (i > 0) {
                state.shutdown()
                openDesk()
            }
            try {
                test(route)
            } catch (e: Throwable) {
                throw AssertionError("$route: ${e.message}", e)
            }
        }
    }

    // ── The two desks ───────────────────────────────────────────────────────

    private fun add(name: String): UUID = transaction(state.database) {
        DaoCueStack.new { project = DaoProject[projectId]; this.name = name }.uuid
    }

    private fun rename(from: String, to: String) = transaction(state.database) { stack(from).name = to }

    private fun delete(name: String) = transaction(state.database) { stack(name).delete() }

    private fun stack(name: String) = DaoProject[projectId].cueStacks.single { it.name == name }

    private fun names(): Set<String> = transaction(state.database) { DaoProject[projectId].cueStacks.map { it.name }.toSet() }

    private fun install() = transaction(state.database) {
        DaoInstall.all().first().let { Triple(DaoProject[projectId].uuid, it.uuid, it.friendlyName) }
    }

    private fun sync() = install().let { (project, install, name) -> runBlocking { engine.runSync(projectId, project, install, name) } }

    private fun apply() = install().let { (project, install, name) -> runBlocking { engine.applySession(projectId, project, install, name) } }

    /** Another desk's push: the stack called [from] renamed. */
    private fun peerRename(from: String, to: String) = peer { tree ->
        val file = Files.list(tree.resolve("cueStacks")).use { files -> files.toList() }.single { "\"$from\"" in Files.readString(it) }
        Files.writeString(file, Files.readString(file).replace("\"$from\"", "\"$to\""))
    }

    /** Another desk one format behind, whose pushes replace the show whole. */
    private fun peerDowngrade() = peer { tree ->
        val file = tree.resolve("formatVersion.json")
        Files.writeString(file, Files.readString(file).replace("$SUPPORTED_FORMAT_VERSION", "${SUPPORTED_FORMAT_VERSION - 1}"))
    }

    private fun peer(edit: (Path) -> Unit) {
        val clone = Files.createTempDirectory(tmp, "peer-")
        Git.cloneRepository().setURI(bare.toUri().toString()).setDirectory(clone.toFile()).setBranch("main").call().use { git ->
            edit(clone)
            JGitClient.stageAll(git.repository)
            JGitClient.commit(git.repository, "Peer", "peer@example.com", "A peer's change")
            JGitClient.push(git.repository, "origin", "main", GitCredentials("", ""))
        }
    }

    private fun remoteTree(): Map<String, String> = Git.open(bare.toFile()).use { JGitClient.walkTree(it.repository, "refs/heads/main") }

    private fun remoteNames(): Set<String> = remoteTree().filterKeys { it.startsWith("cueStacks/") }.values
        .map { canonicalJson.parseToJsonElement(it).jsonObject.getValue("name").jsonPrimitive.content }.toSet()

    private fun headHas(sha: String): Boolean = JGitClient.open(SyncWorkingTree(state).pathFor(install().first))!!.use { repo ->
        JGitClient.classify(repo, "HEAD", sha).let { it is HistoryRelation.LocalAhead || it == HistoryRelation.Equal }
    }

    private fun remoteHead(): String = Git.open(bare.toFile()).use { it.repository.resolve("refs/heads/main").name }

    // ── A run on each route ─────────────────────────────────────────────────

    /**
     * Leave the two desks so the next [run] imports by [route], the peer's *Shared* renamed *Theirs*, and
     * with [whole] in a format whose tree must be imported whole.
     */
    private fun arrange(route: Route, whole: Boolean = false) {
        sync()
        peerRename("Shared", "Theirs")
        if (whole) peerDowngrade()
        when (route) {
            Route.FAST_FORWARD -> Unit
            Route.MERGE -> rename("Mine", "Mine 2")
            Route.RETRY -> {
                rename("Mine", "Mine 2")
                engine.beforePush = {
                    engine.beforePush = null
                    peerRename("Theirs", "Theirs 2")
                }
            }
            Route.APPLY -> {
                peerRename("Contest", "Contest theirs")
                rename("Contest", "Contest mine")
                assertEquals(SyncOutcome.CONFLICTS_PENDING, sync().outcome)
                resolve("Contest mine", ConflictResolution.LOCAL)
            }
        }
        imports = 0
    }

    private fun run(route: Route): SyncRunResult = if (route == Route.APPLY) apply() else sync()

    /** Run [edit] as the import [route] is tested on, and with [everyTry] each one after it, is about to start. */
    private fun landing(route: Route, everyTry: Boolean = false, edit: (Int) -> Unit) {
        engine.beforeImport = {
            imports++
            if (imports == route.landsAt || (everyTry && imports > route.landsAt)) edit(imports)
        }
    }

    private fun resolve(name: String, choice: ConflictResolution) = transaction(state.database) {
        ConflictSession.resolve(ConflictSession.findActive(projectId)!!, listOf(ResolutionEntry("cueStacks", stack(name).uuid, choice.name)))
    }

    private fun session() = transaction(state.database) {
        ConflictSession.findActive(projectId)?.let { session ->
            session.state to ConflictSession.listConflicts(session).associate { it.recordUuid to it.resolution }
        }
    }

    private fun uuidOf(name: String) = transaction(state.database) { stack(name).uuid }

    private fun theirs(route: Route) = if (route == Route.RETRY) "Theirs 2" else "Theirs"

    private fun mine(route: Route) = if (route == Route.FAST_FORWARD || route == Route.APPLY) "Mine" else "Mine 2"

    private fun contest(route: Route) = if (route == Route.APPLY) "Contest mine" else "Contest"

    @Test
    fun `an edit, an add and a delete elsewhere in the show restart nothing, and go out with the next sync`() = onEachRoute { route ->
        arrange(route)
        landing(route) {
            rename("Target", "Edited")
            add("Added")
            delete("Doomed")
        }

        assertEquals(if (route == Route.FAST_FORWARD) SyncOutcome.FAST_FORWARDED else SyncOutcome.MERGED, run(route).outcome)

        val both = setOf(theirs(route), mine(route), "Edited", "Added", contest(route))
        assertEquals(both, names())
        assertEquals(route.landsAt, imports)
        engine.beforeImport = null
        assertEquals(SyncOutcome.PUSHED, sync().outcome)
        assertEquals(both, names())
        assertEquals(both, remoteNames(), "the other desk is sent them")
    }

    @Test
    fun `an edit, an add and a delete landing before a whole import are kept and sent`() = onEachRoute { route ->
        arrange(route, whole = true)
        landing(route) {
            rename("Target", "Edited")
            add("Added")
            delete("Doomed")
        }

        assertEquals(SyncOutcome.MERGED, run(route).outcome)

        val both = setOf(theirs(route), mine(route), "Edited", "Added", contest(route))
        assertEquals(both, names())
        assertEquals(both, remoteNames(), "the other desk is sent them")
        assertEquals(route.landsAt + 1, imports, "one more try, from a new snapshot")
        engine.beforeImport = null
        assertEquals(SyncOutcome.NO_OP, sync().outcome)
    }

    @Test
    fun `an edit under way as the snapshot is read, and saved after, is kept`() {
        val snapshot = SnapshotEngine(state)
        val guard = EditGuard(state, projectId)
        val (project, install, name) = install()
        val writing = CountDownLatch(1)
        val read = CountDownLatch(1)
        guard.startTry()
        val edit = thread {
            transaction(state.database) {
                stack("Target").name = "Edited"
                TransactionManager.current().flushCache()
                writing.countDown()
                read.await(10, TimeUnit.SECONDS)
            }
        }
        assertTrue(writing.await(5, TimeUnit.SECONDS))
        val taking = thread { runBlocking { snapshot.snapshot(projectId, project, install, name, message = null) } }
        // It logs on the writer once it has committed.
        val tree = SyncWorkingTree(state).pathFor(project)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (JGitClient.open(tree)?.use(JGitClient::head) == null && System.nanoTime() < deadline) Thread.sleep(5)
        read.countDown()
        listOf(edit, taking).forEach { it.join() }

        JGitClient.open(tree)!!.use { repo ->
            val standing = CommittedShow.at(repo, JGitClient.head(repo)!!.sha)
            assertFailsWith<EditLanded> { transaction(state.database) { guard.check(standing, tree) } }
        }
    }

    @Test
    fun `sync_state reads as the agreed commit's tree after each route, its other rows left alone`() = onEachRoute { route ->
        arrange(route)
        delete("Doomed")
        val firstSync = states().values.map { it.lastSyncedSha }.toSet()

        run(route)

        val agreed = transaction(state.database) { DaoProject[projectId].let { p -> DaoSyncConfig.find { DaoSyncConfigs.project eq p.id }.single().lastSyncedSha!! } }
        val tree = JGitClient.open(SyncWorkingTree(state).pathFor(install().first))!!.use { RecordHasher.fromRef(it, agreed) }
        assertEquals(tree.mapValues { it.value.toMeta() }, states().mapValues { SnapshotMeta(it.value.lastSyncedHash, it.value.lastSyncedIsDeleted) })
        assertTrue(states().getValue(RecordKey("cueStacks", uuidOf("Target"))).lastSyncedSha in firstSync)
        assertFalse(states().getValue(RecordKey("cueStacks", uuidOf(theirs(route)))).lastSyncedSha in firstSync)
    }

    private fun states(): Map<RecordKey, DaoSyncState> = transaction(state.database) {
        DaoSyncState.find { DaoSyncStates.project eq projectId }.associateBy { RecordKey(it.tableName, it.recordUuid) }
    }

    @Test
    fun `the record the other desk changed, edited here during the sync, is a conflict`() = onEachRoute { route ->
        arrange(route)
        landing(route) { rename(if (route == Route.RETRY) "Theirs" else "Shared", "Ours") }

        val result = run(route)

        assertEquals(SyncOutcome.CONFLICTS_PENDING, result.outcome)
        assertEquals(1, result.conflictCount)
        assertTrue("Ours" in names())
        assertTrue(theirs(route) in remoteNames())
        val (state, rows) = session()!!
        assertEquals(SessionState.CONFLICTS_PENDING.name, state)
        assertNull(rows.getValue(uuidOf("Ours")))
        if (route == Route.APPLY) assertEquals(ConflictResolution.LOCAL.name, rows[uuidOf("Contest mine")], "its record has not moved, so the choice stands")

        engine.beforeImport = null
        resolve("Ours", ConflictResolution.REMOTE)
        assertEquals(SyncOutcome.MERGED, apply().outcome)
        assertEquals(setOf(theirs(route), mine(route), "Target", "Doomed", contest(route)), names())
        assertEquals(names(), remoteNames())
    }

    @Test
    fun `an edit on every try gives up with nothing changed, and the next sync reverts nothing`() = onEachRoute { route ->
        arrange(route, whole = true)
        landing(route, everyTry = true) { add("Edit $it") }

        val refused = assertFailsWith<SyncException> { run(route) }

        assertEquals(SyncErrorCode.SHOW_BEING_EDITED, refused.code)
        val edits = (route.landsAt until route.landsAt + EditGuard.MAX_TRIES).map { "Edit $it" }.toSet()
        // A retry's first merge is in already; the peer's later change is what waits.
        assertEquals(setOf(if (route == Route.RETRY) "Theirs" else "Shared", mine(route), "Target", "Doomed", contest(route)) + edits, names())
        assertFalse(headHas(remoteHead()), "git has not taken the other desk's commit")
        if (route == Route.APPLY) {
            val (state, rows) = session()!!
            assertEquals(SessionState.CONFLICTS_PENDING.name, state)
            assertEquals(ConflictResolution.LOCAL.name, rows.values.single())
        } else {
            assertNull(session())
        }

        engine.beforeImport = null
        assertEquals(SyncOutcome.MERGED, run(route).outcome)
        assertEquals(setOf(theirs(route), mine(route), "Target", "Doomed", contest(route)) + edits, names())
        assertEquals(names(), remoteNames())
    }

    @Test
    fun `an edit to the pulled record is a conflict from the next try on, and never written over`() {
        arrange(Route.FAST_FORWARD)
        var name = "Shared"
        landing(Route.FAST_FORWARD, everyTry = true) { "Ours $it".let { next -> rename(name, next); name = next } }

        assertEquals(SyncOutcome.CONFLICTS_PENDING, sync().outcome)

        assertTrue("Ours 1" in names())
        assertFalse(headHas(remoteHead()))
    }

    @Test
    fun `a stack placed on during the sync that takes it away starts the sync again`() {
        val doomed = uuidOf("Doomed")
        arrange(Route.FAST_FORWARD)
        peer { tree ->
            Files.delete(tree.resolve("cueStacks/$doomed.json"))
            val tombstone = tree.resolve(RecordHasher.tombstonePathFor(RecordKey("cueStacks", doomed)))
            Files.createDirectories(tombstone.parent)
            Files.writeString(tombstone, canonicalEncode(TombstoneJson.serializer(), TombstoneJson()))
        }
        landing(Route.FAST_FORWARD) {
            transaction(state.database) {
                DaoCueStackEntry.new {
                    stack = stack("Doomed")
                    kind = CueStackEntryKind.MARKER.name
                    label = "Interval"
                    ordinal = 0.0
                }
            }
        }

        val result = sync()

        assertEquals(2, imports)
        assertFalse("Doomed" in names(), "$result")
        assertEquals(0, transaction(state.database) { DaoCueStackEntry.all().count() }, "nothing is left naming it")
    }

    @Test
    fun `an applied conflict whose retry keeps meeting edits is applied, and its push waits`() {
        arrange(Route.APPLY, whole = true)
        engine.beforePush = {
            engine.beforePush = null
            peerRename("Theirs", "Theirs 2")
        }
        engine.beforeImport = { if (++imports > 1) add("Edit $imports") }

        assertEquals(SyncErrorCode.SHOW_BEING_EDITED, assertFailsWith<SyncException> { apply() }.code)

        assertNull(session(), "the choices are in the show, so nothing is left to ask")
        assertTrue("Contest mine" in names())
        engine.beforeImport = null
        assertEquals(SyncOutcome.MERGED, sync().outcome)
        assertEquals(setOf("Theirs 2", "Mine", "Target", "Doomed", "Contest mine", "Edit 2", "Edit 3", "Edit 4"), names())
        assertEquals(names(), remoteNames())
    }

    @Test
    fun `a desk stopped between the import and git's move sends no revert`() = onEachRoute { route ->
        arrange(route)
        engine.afterImport = { if (imports == route.landsAt) throw PowerCut() }

        assertFailsWith<PowerCut> { run(route) }
        assertFalse(headHas(remoteHead()))
        assertTrue(theirs(route) in names(), "the import is in")
        engine.afterImport = null
        engine.beforeImport = null

        if (route == Route.APPLY) {
            ConflictSession.recoverFromCrash(state)
            runBlocking { engine.abortSession(projectId, install().first) }
            assertEquals(SyncOutcome.CONFLICTS_PENDING, sync().outcome, "its choice was never sent, so it is asked again")
            resolve("Contest mine", ConflictResolution.LOCAL)
        }
        assertEquals(SyncOutcome.MERGED, run(route).outcome)
        assertEquals(setOf(theirs(route), mine(route), "Target", "Doomed", contest(route)), names())
        assertEquals(names(), remoteNames())
    }

    private class PowerCut : RuntimeException("stopped")

    @Test
    fun `a record edited after it was resolved is asked about again, whichever side was chosen`() {
        for ((i, choice) in listOf(ConflictResolution.REMOTE, ConflictResolution.LOCAL).withIndex()) {
            if (i > 0) {
                state.shutdown()
                openDesk()
            }
            arrange(Route.APPLY)
            resolve("Contest mine", choice)
            rename("Contest mine", "Contest again")
            rename("Target", "Edited")

            assertEquals(SyncOutcome.CONFLICTS_PENDING, apply().outcome)

            assertEquals(0, imports)
            assertEquals(mapOf<UUID, String?>(uuidOf("Contest again") to null), session()!!.second)
            resolve("Contest again", ConflictResolution.LOCAL)
            assertEquals(SyncOutcome.MERGED, apply().outcome)
            assertEquals(setOf("Theirs", "Mine", "Edited", "Doomed", "Contest again"), names())
            assertEquals(names(), remoteNames())
        }
    }

    @Test
    fun `a choice for a record put back as it last synced stands when another is asked again`() {
        sync()
        peerRename("Shared", "Theirs")
        peerRename("Contest", "Contest theirs")
        rename("Shared", "Ours")
        rename("Contest", "Contest mine")
        assertEquals(SyncOutcome.CONFLICTS_PENDING, sync().outcome)
        resolve("Ours", ConflictResolution.LOCAL)
        resolve("Contest mine", ConflictResolution.LOCAL)

        rename("Ours", "Shared")
        assertEquals(SyncOutcome.CONFLICTS_PENDING, apply().outcome)
        assertEquals(mapOf(uuidOf("Shared") to null, uuidOf("Contest mine") to "LOCAL"), session()!!.second)
        resolve("Shared", ConflictResolution.LOCAL)

        rename("Contest mine", "Contest again")
        assertEquals(SyncOutcome.CONFLICTS_PENDING, apply().outcome)
        assertEquals(mapOf(uuidOf("Shared") to "LOCAL", uuidOf("Contest again") to null), session()!!.second)
        resolve("Contest again", ConflictResolution.LOCAL)

        assertEquals(SyncOutcome.MERGED, apply().outcome)
        assertEquals(setOf("Shared", "Mine", "Target", "Doomed", "Contest again"), names())
        assertEquals(names(), remoteNames())
    }

    @Test
    fun `a choice stands while the other desk pushes elsewhere, and is asked again once it pushes that record`() {
        arrange(Route.APPLY)
        peerRename("Contest theirs", "Contest theirs 2")
        assertEquals(SyncOutcome.CONFLICTS_PENDING, apply().outcome)
        resolve("Contest mine", ConflictResolution.LOCAL)
        peerRename("Mine", "Mine theirs")

        assertEquals(SyncOutcome.MERGED, apply().outcome)

        assertEquals(setOf("Theirs", "Mine theirs", "Target", "Doomed", "Contest mine"), names())
        assertEquals(names(), remoteNames())
    }

    // ── What is not an edit ─────────────────────────────────────────────────

    @Test
    fun `the playhead, another project and a value set to itself restart nothing`() {
        arrange(Route.FAST_FORWARD)
        landing(Route.FAST_FORWARD) {
            transaction(state.database) {
                DaoProject[projectId].activeStackId = stack("Mine").id.value
                val other = DaoProject.new { name = "Another"; isCurrent = false }
                DaoCueStack.new { project = other; name = "Elsewhere" }
            }
            rename("Target", "Moved")
            rename("Moved", "Target")
        }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)
        assertEquals(1, imports)
        transaction(state.database) { assertEquals(stack("Mine").id.value, DaoProject[projectId].activeStackId) }
    }

    @Test
    fun `a project setting saved during a sync is kept`() {
        arrange(Route.FAST_FORWARD)
        landing(Route.FAST_FORWARD) { transaction(state.database) { DaoProject[projectId].curtainTime = "19:30" } }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)
        assertEquals("19:30", transaction(state.database) { DaoProject[projectId].curtainTime })
    }

    private fun startRun(): UUID = transaction(state.database) {
        DaoShowRun.new {
            project = DaoProject[projectId]
            kind = ShowRunKind.PERFORMANCE
            startedAt = Instant.parse("2026-12-05T19:00:00Z")
        }.uuid
    }

    private fun mark(run: UUID, title: String) = transaction(state.database) {
        DaoShowRunMark.new {
            this.run = DaoShowRun.find { DaoShowRuns.uuid eq run }.single()
            kind = ShowRunMarkKind.PHASE
            phase = ShowPhase.ACT
            this.title = title
            startedAt = Instant.parse("2026-12-05T19:30:00Z")
        }
    }

    private fun marks(run: UUID): Set<String?> = transaction(state.database) {
        DaoShowRunMark.all().filter { it.run.uuid == run }.map { it.title }.toSet()
    }

    @Test
    fun `runs marked, started and deleted during a sync are kept without starting it again`() = onEachRoute { route ->
        val marked = startRun()
        val deleted = startRun()
        arrange(route)
        lateinit var started: UUID
        landing(route) {
            mark(marked, "Act 1")
            started = startRun()
            transaction(state.database) { DaoShowRun.find { DaoShowRuns.uuid eq deleted }.single().delete() }
        }

        run(route)

        assertEquals(route.landsAt, imports)
        assertEquals(setOf<String?>("Act 1"), marks(marked))
        assertEquals(setOf(marked, started), transaction(state.database) { DaoShowRun.all().map { it.uuid }.toSet() })
        assertTrue(theirs(route) in names())

        assertEquals(SyncOutcome.PUSHED, sync().outcome)
        val remote = remoteTree().filterKeys { it.startsWith("showRuns/") }
        assertEquals(setOf("showRuns/$marked.json", "showRuns/$started.json"), remote.keys)
        assertTrue("Act 1" in remote.getValue("showRuns/$marked.json"))
    }

    @Test
    fun `a run both desks changed starts the sync again, as an edit does`() {
        val run = startRun()
        arrange(Route.FAST_FORWARD)
        peer { tree ->
            val file = tree.resolve("showRuns/$run.json")
            Files.writeString(file, Files.readString(file).replace("PERFORMANCE", "PREVIEW"))
        }
        landing(Route.FAST_FORWARD) { mark(run, "Act 1") }

        val result = sync()

        assertEquals(SyncOutcome.CONFLICTS_PENDING, result.outcome)
        assertEquals(setOf<String?>("Act 1"), marks(run))
        assertNotNull(session()!!.second.keys.singleOrNull { it == run })
    }
}
