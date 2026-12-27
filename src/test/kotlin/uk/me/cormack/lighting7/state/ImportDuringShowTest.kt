package uk.me.cormack.lighting7.state

import kotlinx.coroutines.runBlocking
import org.eclipse.jgit.api.Git
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.PlaybackLevels
import uk.me.cormack.lighting7.fx.takeLooseCue
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntries
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRunMark
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.sync.ConflictResolution
import uk.me.cormack.lighting7.sync.ConflictSession
import uk.me.cormack.lighting7.sync.GitCredentials
import uk.me.cormack.lighting7.sync.JGitClient
import uk.me.cormack.lighting7.sync.RemoteSyncEngine
import uk.me.cormack.lighting7.sync.ResolutionEntry
import uk.me.cormack.lighting7.sync.SnapshotEngine
import uk.me.cormack.lighting7.sync.SyncOutcome
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.inStack
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An import into the running show — a pull, a merge, an applied conflict, a restored snapshot, a
 * venue's Discard — reloads it with everything it was running still up: `ProjectImporter` gives each
 * record back its row id, which is what `ShowCarry` names it by.
 */
class ImportDuringShowTest : RouteIntegrationTest() {

    private val trees: Path = Files.createTempDirectory("lighting7-import-show-")
    private val bare: Path = Files.createTempDirectory("lighting7-import-show-bare-")

    override val extraConfig get() = listOf("sync.workingTreeRoot" to trees.toString())

    private val engine by lazy { RemoteSyncEngine(state, AuthResolver(cloud = null, localRepos = true)) }

    @Before
    fun attachRepo() {
        Git.init().setBare(true).setDirectory(bare.toFile()).setInitialBranch("main").call().close()
        transaction(state.database) {
            DaoSyncConfig.new { project = DaoProject[projectId]; repoUrl = bare.toUri().toString() }
        }
    }

    @After
    fun deleteRepos() {
        trees.toFile().deleteRecursively()
        bare.toFile().deleteRecursively()
    }

    // ── The running show ────────────────────────────────────────────────────

    private class Rig(
        val mainStack: Int, val liveCue: Int, val standby: Int, val otherStack: Int, val otherCue: Int, val looseCue: Int,
        val mainUuid: UUID, val otherUuid: UUID, val liveCueUuid: UUID,
    )

    /** The dimmers: the playhead's stack, another stack, a loose hold, a playback level, a Look in the programmer. */
    private val dimmers = listOf(MAIN, OTHER, LOOSE, PLAYBACK, LAYER)
    private val levelKey = PlaybackLevels.Key(CueTargetDto("fixture", "hex-4"), "dimmer")
    private val selected = listOf(CueTargetDto("fixture", "hex-1"))

    private fun mock() = state.show.fixtures.controller(Universe(0, 0)) as MockDmxController

    private fun levels() = dimmers.associateWith { mock().getEffectiveValue(it).toInt() }

    /** Seed the rig, and run it. The arm is on the third cue, so a standby worked out again would be another. */
    private fun startShow(): Rig {
        listOf(MAIN, OTHER, LOOSE, PLAYBACK, LAYER).forEachIndexed { i, channel ->
            LocateTestSupport.seedHex(state, projectId, "hex-${i + 1}", startChannel = channel)
        }
        lateinit var look: LayerSource
        val rig = transaction(state.database) {
            val project = DaoProject[projectId]
            fun cue(name: String, fixture: String, level: Int) = DaoCue.new { this.project = project; this.name = name }.also { cue ->
                DaoCueAttributeAssignment.new {
                    this.cue = cue
                    targetType = "fixture"; targetKey = fixture
                    attribute = "dimmer"; value = "$level"; sortOrder = 0
                }
            }
            fun stack(name: String, order: Int) = DaoCueStack.new {
                this.project = project
                this.name = name; loop = false
                type = CueStackType.STACK.name; sortOrder = order
            }
            val main = stack("Main", 0)
            val live = cue("Live", "hex-1", 200).inStack(main, sortOrder = 0)
            cue("Next", "hex-1", 90).inStack(main, sortOrder = 1)
            val third = cue("Third", "hex-1", 60).inStack(main, sortOrder = 2)
            val other = stack("Other", 1)
            val otherCue = cue("Other live", "hex-2", 150).inStack(other, sortOrder = 0)
            val loose = cue("Loose", "hex-3", 120)
            val dao = DaoLook.new { this.project = project; name = "Layer" }
            DaoLookRow.new {
                this.look = dao
                targetType = "fixture"; targetKey = "hex-5"
                attribute = "dimmer"; value = "110"; sortOrder = 0
            }
            look = LayerSource.look(dao.id.value, dao.uuid, dao.name)
            project.activeStackId = main.id.value
            Rig(
                main.id.value, live.id.value,
                DaoCueStackEntry.find { DaoCueStackEntries.cue eq third.id }.single().id.value,
                other.id.value, otherCue.id.value, loose.id.value,
                main.uuid, other.uuid, live.uuid,
            )
        }
        val manager = state.show.cueStackManager
        manager.activateEntry(state, rig.mainStack, state.entryIdOf(rig.liveCue))
        manager.activateEntry(state, rig.otherStack, state.entryIdOf(rig.otherCue))
        manager.runState.setStandby(state, rig.mainStack, rig.standby)
        manager.holds.takeLooseCue(state, rig.looseCue)
        assertTrue(state.show.playbackLevels.set(levelKey, 0.5))
        state.show.programmerLayerStack.toggle(look, listOf(CueTargetDto("fixture", "hex-5")))
        state.deskSelection.set(selected)
        assertEquals(listOf(200, 150, 120, 110), levels().filterKeys { it != PLAYBACK }.values.toList())
        assertTrue(levels().getValue(PLAYBACK) > 0)
        return rig
    }

    /** What [import] leaves running is what ran before it, with no frame of a lit dimmer at zero on the way. */
    private fun assertCarried(rig: Rig, import: () -> Unit) {
        val show = state.show
        val before = levels()
        val outgoing = mock()
        val layer = show.programmerStore.layers.single()

        import()

        assertNotSame(show, state.show, "the show was rebuilt")
        assertOffZero(outgoing, before)
        assertEquals(before, levels())
        assertRunning(rig)
        assertEquals(layer, state.show.programmerStore.layers.single())
        assertNotNull(transaction(state.database) { DaoLook.findById(layer.source.id) }, "the layer still names its Look")
    }

    /** [outgoing] sends the frame it was frozen at until the new show takes over, whatever its teardown writes behind it. */
    private fun assertOffZero(outgoing: MockDmxController, before: Map<Int, Int>, channels: Set<Int> = before.keys) {
        for (channel in channels) {
            assertEquals(before[channel], outgoing.frozen!![channel]?.toInt(), "channel $channel is held as the old show goes")
            assertTrue(mock().writesTo(channel).none { it == 0u.toUByte() }, "nor does the new show write it to zero: ${mock().writesTo(channel)}")
        }
    }

    private fun assertRunning(rig: Rig) {
        val manager = state.show.cueStackManager
        assertEquals(rig.liveCue, manager.getActiveCueId(rig.mainStack))
        assertEquals(rig.standby, manager.runState.getStandbyEntryId(rig.mainStack))
        assertEquals(rig.mainStack, playhead())
        assertOthersRunning(rig)
    }

    private fun assertOthersRunning(rig: Rig) {
        val manager = state.show.cueStackManager
        assertEquals(rig.otherCue, manager.getActiveCueId(rig.otherStack))
        assertEquals(listOf(rig.looseCue), manager.holds.looseCueIdsInPressOrder())
        assertEquals(0.5, state.show.playbackLevels.levelOf(levelKey))
        assertEquals(selected, state.deskSelection.state.value.targets)
    }

    private fun playhead(): Int? = transaction(state.database) { DaoProject[projectId].activeStackId }

    // ── Sync ────────────────────────────────────────────────────────────────

    private fun ids(): Triple<UUID, UUID, String> = transaction(state.database) {
        val install = DaoInstall.all().first()
        Triple(DaoProject[projectId].uuid, install.uuid, install.friendlyName)
    }

    private fun sync() = ids().let { (project, install, name) -> runBlocking { engine.runSync(projectId, project, install, name) } }

    /** Another desk's commit: [edit] its working tree, and push. */
    private fun peer(edit: (Path) -> Unit) {
        val clone = Files.createTempDirectory("lighting7-import-show-peer-")
        try {
            Git.cloneRepository().setURI(bare.toUri().toString()).setDirectory(clone.toFile()).setBranch("main").call().use { git ->
                edit(clone)
                JGitClient.stageAll(git.repository)
                JGitClient.commit(git.repository, "Peer", "peer@example.com", "A peer's change")
                JGitClient.push(git.repository, "origin", "main", GitCredentials("", ""))
            }
        } finally {
            clone.toFile().deleteRecursively()
        }
    }

    private fun Path.rename(folder: String, uuid: UUID, from: String, to: String) {
        val file = resolve("$folder/$uuid.json")
        val text = Files.readString(file)
        assertTrue("\"$from\"" in text)
        Files.writeString(file, text.replace("\"$from\"", "\"$to\""))
    }

    /** A stack of the peer's own, which takes a new row id beside the kept ones. */
    private fun Path.addStack() {
        val uuid = UUID.randomUUID()
        Files.writeString(resolve("cueStacks/$uuid.json"), """{"loop":false,"name":"From the peer","uuid":"$uuid"}""" + "\n")
    }

    /** Take [cue] out as the peer's own delete does, with its rows and its place in the stack. */
    private fun Path.deleteCue(cue: UUID) {
        Files.delete(resolve("cues/$cue.json"))
        for (folder in listOf("cueStackEntries", "cueAttributeAssignments")) {
            Files.list(resolve(folder)).use { files -> files.toList() }
                .filter { cue.toString() in Files.readString(it) }.forEach(Files::delete)
        }
    }

    private fun Path.deleteStack(stack: UUID) {
        Files.delete(resolve("cueStacks/$stack.json"))
        Files.list(resolve("cueStackEntries")).use { files -> files.toList() }
            .filter { stack.toString() in Files.readString(it) }.forEach(Files::delete)
    }

    private fun stackNames() = transaction(state.database) { DaoProject[projectId].cueStacks.map { it.name }.toSet() }

    private fun renameStack(stack: Int, name: String) = transaction(state.database) { DaoCueStack[stack].name = name }

    @Test
    fun `a pull leaves the show running`() {
        val rig = startShow()
        sync()
        peer { it.rename("cueStacks", rig.mainUuid, "Main", "Renamed"); it.addStack() }

        assertCarried(rig) { assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome) }

        assertEquals(setOf("Renamed", "Other", "From the peer"), stackNames())
    }

    @Test
    fun `a merge leaves the show running`() {
        val rig = startShow()
        sync()
        peer { it.rename("cueStacks", rig.mainUuid, "Main", "Renamed") }
        renameStack(rig.otherStack, "Mine")

        assertCarried(rig) { assertEquals(SyncOutcome.MERGED, sync().outcome) }

        assertEquals(setOf("Renamed", "Mine"), stackNames())
    }

    @Test
    fun `an applied conflict leaves the show running`() {
        val rig = startShow()
        sync()
        peer { it.rename("cueStacks", rig.mainUuid, "Main", "Theirs") }
        renameStack(rig.mainStack, "Mine")
        assertEquals(SyncOutcome.CONFLICTS_PENDING, sync().outcome)
        transaction(state.database) {
            ConflictSession.resolve(
                ConflictSession.findActive(projectId)!!,
                listOf(ResolutionEntry("cueStacks", rig.mainUuid, ConflictResolution.REMOTE.name)),
            )
        }

        assertCarried(rig) {
            val (project, install, name) = ids()
            assertEquals(SyncOutcome.MERGED, runBlocking { engine.applySession(projectId, project, install, name) }.outcome)
        }

        assertEquals(setOf("Theirs", "Other"), stackNames())
    }

    @Test
    fun `GOs in a recorded show during a pull neither start it again nor lose a mark`() {
        val rig = startShow()
        val recorder = state.show.showRunRecorder
        recorder.showStarted()
        runBlocking { recorder.flush() }
        fun marks() = transaction(state.database) { DaoShowRunMark.all().associate { it.uuid to it.endedAt } }
        val before = marks()
        sync()
        peer { it.rename("cueStacks", rig.otherUuid, "Other", "Renamed") }
        var imports = 0
        var sent = before
        engine.beforeImport = {
            imports++
            val manager = state.show.cueStackManager
            runBlocking {
                manager.activateEntry(state, rig.mainStack, rig.standby, operator = true)
                recorder.flush()
            }
            sent = marks()
        }
        lateinit var marked: Map<UUID, Instant?>
        engine.afterImport = { marked = marks() }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertEquals(1, imports)
        assertTrue(sent != before, "the GO wrote to the run")
        assertEquals(sent, marked, "and the import kept it")
        assertEquals(1, transaction(state.database) { DaoShowRun.all().count() })
        assertEquals("Renamed", transaction(state.database) { DaoCueStack[rig.otherStack].name })
        assertEquals(rig.standby, state.entryIdOf(state.show.cueStackManager.getActiveCueId(rig.mainStack)!!))
    }

    @Test
    fun `a restored snapshot leaves the show running`() {
        val rig = startShow()
        val (project, install, name) = ids()
        val target = runBlocking { SnapshotEngine(state).snapshot(projectId, project, install, name, null) }.commit!!
        renameStack(rig.mainStack, "Since")
        transaction(state.database) { DaoCueStack.new { this.project = DaoProject[projectId]; this.name = "Added since" } }
        runBlocking { SnapshotEngine(state).snapshot(projectId, project, install, name, null) }

        assertCarried(rig) {
            runBlocking {
                val review = engine.reviewRestore(projectId, target.sha)
                engine.restore(projectId, project, install, name, target.sha, review.token, null)
            }
        }

        assertEquals(setOf("Main", "Other"), stackNames())
    }

    @Test
    fun `a venue's Discard leaves what it was running up`() {
        val rig = startShow()
        transaction(state.database) {
            DaoSyncConfig.all().forEach { it.delete() }
            DaoProject[projectId].kind = ProjectKind.VENUE
        }
        runBlocking { state.venueVersions.publish(projectId, "One", "Test") }
        renameStack(rig.mainStack, "Drafted")

        assertCarried(rig) { runBlocking { state.venueVersions.discard(projectId) } }

        assertEquals(setOf("Main", "Other"), stackNames())
    }

    @Test
    fun `a pull that deletes the live cue lets its light go and keeps the playhead and everything else`() {
        val rig = startShow()
        sync()
        peer { it.deleteCue(rig.liveCueUuid) }
        val outgoing = mock()
        val before = levels()

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertNull(state.show.cueStackManager.getActiveCueId(rig.mainStack))
        assertEquals(rig.standby, state.show.cueStackManager.runState.getStandbyEntryId(rig.mainStack))
        assertEquals(rig.mainStack, playhead(), "its stack is still there")
        assertEquals(before + (MAIN to 0), levels())
        assertTrue(mock().changesTo(MAIN).last().fadeMs > 0, "on a fade")
        assertOffZero(outgoing, before, before.keys - MAIN)
        assertOthersRunning(rig)
    }

    @Test
    fun `a pull that deletes the playhead's stack clears the playhead and keeps everything else`() {
        val rig = startShow()
        sync()
        val before = levels()
        peer { it.deleteStack(rig.mainUuid) }
        val outgoing = mock()

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertNull(playhead())
        assertNull(state.show.cueStackManager.getActiveCueId(rig.mainStack))
        assertEquals(before + (MAIN to 0), levels())
        assertOffZero(outgoing, before, before.keys - MAIN)
        assertOthersRunning(rig)
    }

    @Test
    fun `a pull that deletes the playhead's stack lets go what was held for its next GO`() {
        val rig = startShow()
        sync()
        holdOther(rig)
        val before = levels()
        peer { it.deleteStack(rig.mainUuid) }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        val manager = state.show.cueStackManager
        assertNull(playhead())
        assertNull(manager.getActiveCueId(rig.otherStack))
        assertNull(manager.runState.getStandbyEntryId(rig.otherStack))
        assertEquals(emptySet(), manager.heldUntilPlayheadGo())
        assertEquals(before + (MAIN to 0) + (OTHER to 0), levels())
        assertTrue(mock().changesTo(OTHER).last().fadeMs > 0, "on a fade")
        assertEquals(listOf(rig.looseCue), manager.holds.looseCueIdsInPressOrder())
    }

    @Test
    fun `a pull that keeps the playhead keeps what is held for its next GO`() {
        val rig = startShow()
        sync()
        holdOther(rig)
        peer { it.rename("cueStacks", rig.mainUuid, "Main", "Renamed") }

        assertCarried(rig) { assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome) }

        assertEquals(setOf(rig.otherStack), state.show.cueStackManager.heldUntilPlayheadGo())
    }

    /** As a go-to that moved the playhead from the other stack to the main one leaves it. */
    private fun holdOther(rig: Rig) {
        val manager = state.show.cueStackManager
        assertEquals(rig.otherStack, manager.holdUntilPlayheadGo(rig.otherStack, rig.mainStack))
        manager.runState.setStandby(state, rig.otherStack, state.entryIdOf(rig.otherCue))
    }

    private companion object {
        const val MAIN = 1
        const val OTHER = 20
        const val LOOSE = 40
        const val PLAYBACK = 60
        const val LAYER = 80
    }
}
