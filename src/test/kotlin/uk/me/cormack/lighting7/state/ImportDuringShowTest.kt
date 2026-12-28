package uk.me.cormack.lighting7.state

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import org.eclipse.jgit.api.Git
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.DmxFixture
import uk.me.cormack.lighting7.fx.FxOutputType
import uk.me.cormack.lighting7.fx.PlaybackLevels
import uk.me.cormack.lighting7.fx.takeLooseCue
import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.history.RecordRestorer
import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntries
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoCueTrigger
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookFxEntity
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoScript
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRunMark
import uk.me.cormack.lighting7.models.DaoSpeedMaster
import uk.me.cormack.lighting7.models.DaoSpeedMasters
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoUniverseConfig
import uk.me.cormack.lighting7.models.DaoUniverseConfigs
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.models.TriggerType
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.scripts.ScriptType
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.sync.ConflictResolution
import uk.me.cormack.lighting7.sync.ConflictSession
import uk.me.cormack.lighting7.sync.GitCredentials
import uk.me.cormack.lighting7.sync.JGitClient
import uk.me.cormack.lighting7.sync.ProjectExporter
import uk.me.cormack.lighting7.sync.RemoteSyncEngine
import uk.me.cormack.lighting7.sync.ResolutionEntry
import uk.me.cormack.lighting7.sync.SUPPORTED_FORMAT_VERSION
import uk.me.cormack.lighting7.sync.SnapshotEngine
import uk.me.cormack.lighting7.sync.SyncOutcome
import uk.me.cormack.lighting7.sync.SyncWorkingTree
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.sync.canonicalDecode
import uk.me.cormack.lighting7.sync.canonicalEncode
import uk.me.cormack.lighting7.sync.dto.CueStackEntryJson
import uk.me.cormack.lighting7.sync.dto.CueStackJson
import uk.me.cormack.lighting7.sync.dto.FxDefinitionJson
import uk.me.cormack.lighting7.sync.dto.SpeedMasterJson
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.entryIdOf
import uk.me.cormack.lighting7.testsupport.inStack
import uk.me.cormack.lighting7.testsupport.seedMinimalProject
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * An import into the running show. A pull, a merge and an applied conflict put in only what they change,
 * and the show runs on. A restored snapshot, a venue's Discard and a pull that must be imported whole
 * reload it with everything it was running still up: `ProjectImporter` gives each record back its row id,
 * which is what `ShowCarry` names it by.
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
    private fun assertCarried(rig: Rig, reloaded: Boolean = false, import: () -> Unit) {
        val show = state.show
        val before = levels()
        val outgoing = mock()
        val layer = show.programmerStore.layers.single()

        import()

        if (reloaded) {
            assertNotSame(show, state.show, "the show was rebuilt")
            assertOffZero(outgoing, before)
        } else {
            assertSame(show, state.show, "the show runs on")
            assertSame(outgoing, mock(), "with its output as it was")
        }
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

    /** The levels come to [expected], once a release has run its time. */
    private fun assertLevels(expected: Map<Int, Int>) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (levels() != expected && System.nanoTime() < deadline) Thread.sleep(20)
        assertEquals(expected, levels())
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

    /** A run that takes: these tests are about an import into the running show, which a plain run leaves until it ends. */
    private fun sync() = ids().let { (project, install, name) -> runBlocking { engine.runSync(projectId, project, install, name, take = true) } }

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
        Files.writeString(resolve("cueStacks/$uuid.json"), canonicalEncode(CueStackJson.serializer(), CueStackJson(uuid = uuid.toString(), name = "From the peer")))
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

    /** Set the one level [cue] holds. */
    private fun Path.setLevel(cue: UUID, from: Int, to: Int) {
        val row = Files.list(resolve("cueAttributeAssignments")).use { it.toList() }.single { cue.toString() in Files.readString(it) }
        val text = Files.readString(row)
        assertTrue("\"$from\"" in text)
        Files.writeString(row, text.replace("\"$from\"", "\"$to\""))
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
            assertEquals(SyncOutcome.MERGED, runBlocking { engine.applySession(projectId, project, install, name, take = true) }.outcome)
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

        assertCarried(rig, reloaded = true) {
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

        assertCarried(rig, reloaded = true) { runBlocking { state.venueVersions.discard(projectId) } }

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

        val manager = state.show.cueStackManager
        assertFalse(manager.holds.isHeld(rig.liveCue))
        assertTrue(manager.isStackActive(rig.mainStack), "its stack plays on from where the cue stood, as after a delete by hand")
        assertEquals(setOf(rig.mainStack), manager.detachedPlaces().keys)
        assertEquals(rig.standby, manager.runState.getStandbyEntryId(rig.mainStack))
        assertEquals(rig.mainStack, playhead(), "its stack is still there")
        assertSame(outgoing, mock())
        assertLevels(before + (MAIN to 0))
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
        assertSame(outgoing, mock())
        assertLevels(before + (MAIN to 0))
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
        assertLevels(before + (MAIN to 0) + (OTHER to 0))
        assertTrue(mock().writesTo(OTHER).any { it.toInt() in 1..<before.getValue(OTHER) }, "on a fade")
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

    @Test
    fun `a pull in another desk's older format reloads the show with everything still up`() {
        val rig = startShow()
        sync()
        peer {
            it.rename("cueStacks", rig.mainUuid, "Main", "Renamed")
            val format = it.resolve("formatVersion.json")
            Files.writeString(format, Files.readString(format).replace("$SUPPORTED_FORMAT_VERSION", "${SUPPORTED_FORMAT_VERSION - 1}"))
        }

        assertCarried(rig, reloaded = true) { assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome) }

        assertEquals(setOf("Renamed", "Other"), stackNames())
    }

    @Test
    fun `a live cue the pull changes is marked edited since its GO, and stays on stage as it was`() {
        val rig = startShow()
        sync()
        peer { it.setLevel(rig.liveCueUuid, 200, 30) }

        assertCarried(rig) { assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome) }

        assertTrue(state.show.cueStackManager.holds.isEdited(rig.liveCue))
    }

    @Test
    fun `a pulled address rebuilds the fixtures in the running show`() {
        val rig = startShow()
        sync()
        peer { it.readdress("hex-1", MAIN, 101) }
        val show = state.show

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertSame(show, state.show)
        assertEquals(rig.liveCue, state.show.cueStackManager.getActiveCueId(rig.mainStack))
        assertEquals(101, (state.show.fixtures.untypedFixture("hex-1") as DmxFixture).firstChannel)
        assertOthersRunning(rig)
    }

    // ── A live entry moved to another stack ─────────────────────────────────

    private fun Path.moveEntry(cue: UUID, to: UUID) {
        val file = Files.list(resolve("cueStackEntries")).use { it.toList() }.single { cue.toString() in Files.readString(it) }
        val entry = canonicalDecode(CueStackEntryJson.serializer(), Files.readString(file))
        Files.writeString(file, canonicalEncode(CueStackEntryJson.serializer(), entry.copy(cueStackUuid = to.toString(), ordinal = 5.0)))
    }

    /** The entry that places the cue called [name], and the cue. */
    private fun entryNamed(name: String): Pair<Int, UUID> = transaction(state.database) {
        DaoCueStackEntry.all().single { it.cue?.name == name }.let { it.id.value to it.cue!!.uuid }
    }

    @Test
    fun `a stack whose live entry a pull moves to another stack plays on from where it stood`() {
        val rig = startShow()
        val manager = state.show.cueStackManager
        val (next, nextCue) = entryNamed("Next")
        manager.activateEntry(state, rig.mainStack, next)
        sync()
        peer { it.moveEntry(nextCue, rig.otherUuid) }
        val show = state.show

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertSame(show, state.show)
        assertEquals(next, manager.getActiveEntryId(rig.mainStack), "it still holds the cue")
        assertEquals(entryNamed("Third").first, manager.runState.effectiveNext(state, rig.mainStack)?.entryId)
    }

    @Test
    fun `a standby a pull moves to another stack is let go`() {
        val rig = startShow()
        sync()
        val (_, third) = entryNamed("Third")
        peer { it.moveEntry(third, rig.otherUuid) }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        val runState = state.show.cueStackManager.runState
        assertNull(runState.getStandbyEntryId(rig.mainStack))
        assertEquals(entryNamed("Next").first, runState.effectiveNext(state, rig.mainStack)?.entryId)
    }

    @Test
    fun `an undo that moves a live entry back leaves its stack playing on from where it stood`() {
        val rig = startShow()
        state.history.ensure(projectId)
        val third = entryNamed("Third").first
        // Between two of its new stack's own, so its place is neither the first nor the last.
        val after = transaction(state.database) {
            val other = DaoCueStack[rig.otherStack]
            DaoCue.new { project = DaoProject[projectId]; name = "After" }.inStack(other, sortOrder = 4)
        }.let { entryNamed("After").first }
        byHand { DaoCueStackEntry[third].apply { stack = DaoCueStack[rig.otherStack]; ordinal = 2.5 } }
        val manager = state.show.cueStackManager
        manager.activateEntry(state, rig.otherStack, third)

        assertIs<RecordRestorer.Outcome.Done>(undo())

        assertEquals(rig.mainStack, transaction(state.database) { DaoCueStackEntry[third].stackId })
        assertEquals(after, manager.runState.effectiveNext(state, rig.otherStack)?.entryId)
    }

    // ── A project switch while a pull finishes ──────────────────────────────

    private fun Path.readdress(fixture: String, from: Int, to: Int) {
        val patch = Files.list(resolve("fixturePatches")).use { it.toList() }.single { "\"$fixture\"" in Files.readString(it) }
        Files.writeString(patch, Files.readString(patch).replace(Regex("\"startChannel\": *$from\\b"), "\"startChannel\": $to"))
    }

    private fun switchTo(project: Int) = runBlocking { state.projectManager.switchProject(project) }

    @Test
    fun `a pull that finishes after a switch leaves the other project's show alone`() {
        val other = seedMinimalProject(state, projectName = "Elsewhere")
        transaction(state.database) {
            val project = DaoProject[other]
            DaoFixturePatch.new {
                this.project = project
                universeConfig = DaoUniverseConfig.find { DaoUniverseConfigs.project eq other }.single()
                fixtureTypeKey = "hex"; key = "else-1"; displayName = "else-1"; startChannel = 1; sortOrder = 0
            }
        }
        startShow()
        sync()
        peer { it.readdress("hex-1", MAIN, 101) }
        engine.afterImport = { switchTo(other) }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertEquals(other, state.show.project.id.value)
        assertEquals(setOf("else-1"), state.show.fixtures.fixtures.mapTo(HashSet()) { it.key })
    }

    @Test
    fun `a show loaded while a pull goes in is reloaded with it`() {
        startShow()
        val other = seedMinimalProject(state, projectName = "Elsewhere")
        sync()
        peer { it.readdress("hex-1", MAIN, 101) }
        lateinit var loaded: Show
        engine.afterImport = { switchTo(other); loaded = switchTo(projectId) }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertNotSame(loaded, state.show)
        assertEquals(101, (state.show.fixtures.untypedFixture("hex-1") as DmxFixture).firstChannel)
    }

    // ── Effects, scripts and tempos ─────────────────────────────────────────

    @Test
    fun `a held pad takes up an effect pulled together with its definition`() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", startChannel = MAIN)
        val source = transaction(state.database) {
            val look = DaoLook.new { project = DaoProject[projectId]; name = "Chase" }
            DaoLookFxEntity.new {
                this.look = look; targetType = "fixture"; targetKey = "hex-1"
                fxType = "Wave"; family = "intensity"; attribute = "dimmer"
                cycle = 1.0; blendMode = "OVERRIDE"; order = "NORMAL"; parameters = emptyMap(); sortOrder = 0
            }
            LayerSource.look(look.id.value, look.uuid, look.name)
        }
        state.show.padHolds.toggle(source, emptyList())
        assertEquals(listOf("Wave"), state.show.fxEngine.getActiveFx().map { it.effect.name })
        sync()
        peer { tree ->
            tree.rename("looks", source.uuid, "Wave", "pulled-fx")
            val uuid = UUID.randomUUID()
            Files.createDirectories(tree.resolve("fxDefinitions"))
            Files.writeString(
                tree.resolve("fxDefinitions/$uuid.json"),
                canonicalEncode(
                    FxDefinitionJson.serializer(),
                    FxDefinitionJson(
                        uuid = "$uuid", fxId = "pulled-fx", name = "Pulled", family = "intensity",
                        outputType = FxOutputType.SLIDER, parameters = JsonArray(emptyList()), compatibleAttributes = listOf("dimmer"),
                        script = "FxOutput.Slider(200u)",
                    ),
                ),
            )
        }
        val show = state.show

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertSame(show, state.show)
        assertEquals(listOf("Pulled"), show.fxEngine.getActiveFx().map { it.effect.name })
    }

    @Test
    fun `a trigger's script a pull changes is compiled before its cue's GO`() {
        val rig = startShow()
        val script = transaction(state.database) {
            val script = DaoScript.new { project = DaoProject[projectId]; name = "Storm"; script = "// before"; scriptType = ScriptType.FX_APPLICATION }
            DaoCueTrigger.new { cue = DaoCue[rig.liveCue]; triggerType = TriggerType.ACTIVATION; this.script = script }
            script.uuid
        }
        sync()
        // Its own text each run, so no cache of an earlier one answers for it.
        peer { Files.writeString(it.resolve("scripts/$script.kts"), "// ${UUID.randomUUID()}\n") }
        val compiled = DeskMetrics.global.compiledTotal

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (DeskMetrics.global.compiledTotal == compiled && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(DeskMetrics.global.compiledTotal > compiled)
    }

    private fun masterRow() = transaction(state.database) {
        DaoSpeedMaster.find { DaoSpeedMasters.project eq projectId }.single { it.masterIndex == 1 }.let { Triple(it.uuid, it.bpm, it.source) }
    }

    private fun Path.tapTempo(master: UUID, bpm: Double) {
        val file = resolve("speedMasters/$master.json")
        val json = canonicalDecode(SpeedMasterJson.serializer(), Files.readString(file))
        Files.writeString(file, canonicalEncode(SpeedMasterJson.serializer(), json.copy(bpm = bpm, source = "TAP")))
    }

    @Test
    fun `a pulled tempo retunes the clock while no stack runs, and is no edit`() {
        state.history.ensure(projectId)
        val (master, was) = masterRow()
        sync()
        peer { it.tapTempo(master, 90.0) }
        assertEquals(was, state.show.speedMasterBank.master1().bpm.value)

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertEquals(90.0, state.show.speedMasterBank.master1().bpm.value)
        runBlocking { state.show.finishWrites() }
        assertEquals(Triple(master, 90.0, "TAP"), masterRow())
        assertEquals(emptyList(), state.history.entries(projectId))
        assertEquals(SyncOutcome.NO_OP, sync().outcome, "nothing to send back")
    }

    @Test
    fun `a pulled tempo waits for the next load while a stack runs`() {
        startShow()
        val (master, was) = masterRow()
        sync()
        peer { it.tapTempo(master, 90.0) }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertEquals(was, state.show.speedMasterBank.master1().bpm.value)
        runBlocking { state.show.finishWrites() }
        assertEquals(Triple(master, 90.0, "TAP"), masterRow())
        switchTo(projectId)
        assertEquals(90.0, state.show.speedMasterBank.master1().bpm.value)
    }

    // ── What a pull that fails leaves ───────────────────────────────────────

    @Test
    fun `a pull that fails part way leaves the show, its stage and git as they were`() {
        val rig = startShow()
        sync()
        // The live cue goes, and a row that stays names a cue no desk holds, which both ways in refuse.
        peer { tree ->
            tree.deleteCue(rig.liveCueUuid)
            val row = Files.list(tree.resolve("cueAttributeAssignments")).use { it.toList() }.first()
            Files.writeString(row, Files.readString(row).replace(Regex("\"cueUuid\": *\"[^\"]*\""), "\"cueUuid\": \"${UUID.randomUUID()}\""))
        }
        val before = ProjectExporter(state).exportRecords(projectId).images
        val head = headSha()

        assertCarried(rig) { assertFailsWith<Exception> { sync() } }

        assertEquals(before, ProjectExporter(state).exportRecords(projectId).images)
        assertEquals(emptyMap(), state.show.cueStackManager.detachedPlaces())
        assertEquals(head, headSha())
    }

    private fun headSha() = JGitClient.open(SyncWorkingTree(state).pathFor(ids().first))!!.use { JGitClient.head(it)!!.sha }

    // ── The undo history ────────────────────────────────────────────────────

    private fun <T> byHand(write: () -> T): T = WriteOrigin.with(WriteOrigin(HistorySource.DESK)) { transaction(state.database) { write() } }

    private fun undo() = runBlocking { RecordRestorer(state).undo(projectId, null, HistorySource.DESK, null, backToHere = false, confirm = true) }

    @Test
    fun `an undo after a pull takes back the operator's last edit, and never the pull`() {
        val rig = startShow()
        state.history.ensure(projectId)
        byHand { DaoCueStack[rig.otherStack].name = "Mine" }
        sync()
        peer { it.rename("cueStacks", rig.mainUuid, "Main", "Renamed"); it.addStack(); it.deleteCue(rig.liveCueUuid) }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertEquals(1, state.history.entries(projectId).size)
        assertIs<RecordRestorer.Outcome.Done>(undo())
        assertEquals(setOf("Renamed", "Other", "From the peer"), stackNames())
        assertNull(transaction(state.database) { DaoCue.findById(rig.liveCue) })
        assertIs<RecordRestorer.Outcome.Empty>(undo())
    }

    @Test
    fun `a record the pull changes where the operator had leaves the history, and the edit before it is what undo takes`() {
        val rig = startShow()
        state.history.ensure(projectId)
        byHand { DaoCueStack[rig.otherStack].name = "Mine" }
        val look = byHand { DaoLook.all().single().also { it.rows.single().value = "100" }.uuid }
        sync()
        peer { tree -> tree.resolve("looks/$look.json").let { Files.writeString(it, Files.readString(it).replace("\"100\"", "\"70\"")) } }

        assertEquals(SyncOutcome.FAST_FORWARDED, sync().outcome)

        assertIs<RecordRestorer.Outcome.Done>(undo())
        assertEquals(setOf("Main", "Other"), stackNames())
        assertEquals("70", transaction(state.database) { DaoLook.all().single().rows.single().value })
        assertIs<RecordRestorer.Outcome.Empty>(undo())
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
