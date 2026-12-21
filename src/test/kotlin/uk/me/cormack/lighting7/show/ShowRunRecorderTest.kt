package uk.me.cormack.lighting7.show

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.fx.CueStackManager
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntries
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoPromptBook
import uk.me.cormack.lighting7.models.DaoPromptBookAnchor
import uk.me.cormack.lighting7.models.DaoPromptBookBookmark
import uk.me.cormack.lighting7.models.DaoPromptBookBookmarks
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind
import uk.me.cormack.lighting7.models.PromptBookRectDto
import uk.me.cormack.lighting7.models.ShowPhase
import uk.me.cormack.lighting7.models.ShowRunEnd
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.ShowRunMarkKind
import uk.me.cormack.lighting7.plugins.toMessage
import uk.me.cormack.lighting7.routes.announceCueStacksDeleted
import uk.me.cormack.lighting7.routes.deleteCueStackRows
import uk.me.cormack.lighting7.routes.performShowActivate
import uk.me.cormack.lighting7.routes.performShowStop
import uk.me.cormack.lighting7.sync.ProjectExporter
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.inStack
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The run recorder on a live show, driven through the real Start, Stop and GO doors on a fixed clock:
 * an evening of two acts, each stack opening with house cues, Act 1 with two scenes, and house lights
 * to full as Down.
 */
class ShowRunRecorderTest : RouteIntegrationTest() {

    private class TestClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = now
    }

    private val clock = TestClock(Instant.parse("2026-12-05T19:00:00Z"))
    private val recorder get() = state.show.showRunRecorder
    private val manager get() = state.show.cueStackManager

    private var act1Stack = 0
    private var act2Stack = 0
    private var buskStack = 0
    private val entryIds = mutableMapOf<String, Int>()

    @Before
    fun seedEvening() {
        recorder.clock = clock
        transaction(state.database) {
            val project = DaoProject[projectId]
            project.curtainTime = "19:30"
            project.intervalLength = Duration.ofMinutes(15)
            fun stack(name: String, sort: Int, inRunningOrder: Boolean = true) = DaoCueStack.new {
                this.project = project; this.name = name; type = CueStackType.STACK.name; sortOrder = sort
                this.inRunningOrder = inRunningOrder
            }
            val s1 = stack("Act 1", 0)
            val s2 = stack("Act 2", 1)
            val busk = stack("Busk", 2, inRunningOrder = false)
            act1Stack = s1.id.value; act2Stack = s2.id.value; buskStack = busk.id.value
            fun cue(name: String, stack: DaoCueStack, number: String) {
                DaoCue.new { this.project = project; this.name = name }.inStack(stack, cueNumber = number)
                entryIds[name] = DaoCueStackEntry.find { DaoCueStackEntries.stack eq stack.id }.maxBy { it.ordinal }.id.value
            }
            cue("walk-in", s1, "1"); cue("preset", s1, "2"); cue("q10", s1, "10"); cue("q11", s1, "11"); cue("q12", s1, "12")
            cue("interval", s2, "50"); cue("q60", s2, "60"); cue("q61", s2, "61"); cue("houseFull", s2, "70")
            cue("bump", busk, "1")

            val book = DaoPromptBook.new { this.project = project; scriptHash = "a".repeat(64); pageCount = 10; coverPages = 0 }
            fun bookmark(kind: PromptBookBookmarkKind, title: String, page: Int, y: Double) = DaoPromptBookBookmark.new {
                promptBook = book; this.kind = kind.name; this.title = title; this.page = page; this.y = y
            }
            bookmark(PromptBookBookmarkKind.ACT, "Act 1", 1, 0.05)
            bookmark(PromptBookBookmarkKind.SCENE, "The garden", 1, 0.2)
            bookmark(PromptBookBookmarkKind.SCENE, "The ball", 2, 0.0)
            bookmark(PromptBookBookmarkKind.ACT, "Act 2", 5, 0.0)
            fun anchor(name: String, page: Int, y: Double) = DaoPromptBookAnchor.new {
                promptBook = book; this.entry = DaoCueStackEntry[entryIds.getValue(name)]
                region = listOf(PromptBookRectDto(page, 0.1, y, 0.5, 0.02))
            }
            anchor("q10", 1, 0.1); anchor("q11", 1, 0.3); anchor("q12", 2, 0.4); anchor("q60", 5, 0.2)
        }
        state.show.fixtures.cueStackListChanged()
    }

    private fun at(time: String) { clock.now = Instant.parse(time) }

    private fun project() = transaction(state.database) { DaoProject[projectId] }

    private fun start() = runBlocking { performShowActivate(state, project()); recorder.flush() }
    private fun stop() = runBlocking { performShowStop(state, project()); recorder.flush() }

    private fun go(name: String, fireEvents: Boolean = true) = runBlocking {
        val id = entryIds.getValue(name)
        val stack = transaction(state.database) { DaoCueStackEntry[id].stackId }
        manager.activateEntry(state, stack, id, fireEvents = fireEvents, operator = fireEvents)
        recorder.flush()
    }

    private data class MarkRow(val kind: ShowRunMarkKind, val phase: ShowPhase?, val title: String?, val cue: String?, val start: String, val end: String?)

    private fun runs() = transaction(state.database) {
        DaoShowRun.find { DaoShowRuns.project eq projectId }.sortedBy { it.startedAt }.map { run ->
            run to run.orderedMarks().map { MarkRow(it.kind, it.phase, it.title, it.cueNumber, it.startedAt.toString(), it.endedAt?.toString()) }
        }
    }

    private fun frame() = recorder.state.value.toMessage(clock.now)

    @Test
    fun `an evening records its pre-show, acts with their scenes, the interval and Down`() {
        start() // GOes the walk-in
        frame().let {
            assertEquals(ShowPhase.PRE_SHOW, it.phase)
            assertEquals(Duration.ofMinutes(30).toMillis(), it.remainingMs, "pre-show counts down to curtain up")
            assertEquals("Act 1", it.targetLabel)
        }
        at("2026-12-05T19:20:00Z"); go("preset")
        at("2026-12-05T19:32:00Z"); go("q10")
        assertEquals("Act 1", frame().actLabel)
        at("2026-12-05T19:40:00Z"); go("q11")
        assertEquals("The garden", frame().sceneLabel)
        at("2026-12-05T20:10:00Z"); go("q12")
        at("2026-12-05T20:30:00Z"); go("interval")
        frame().let {
            assertEquals(ShowPhase.INTERVAL, it.phase)
            assertEquals("Act 2", it.targetLabel)
            assertEquals(Duration.ofMinutes(15).toMillis(), it.remainingMs)
        }
        at("2026-12-05T20:47:00Z")
        assertEquals(-Duration.ofMinutes(2).toMillis(), frame().remainingMs, "over its booked length, the interval counts on")
        go("q60")
        at("2026-12-05T21:20:00Z"); go("q61")
        at("2026-12-05T21:40:00Z"); go("houseFull")

        val (run, marks) = runs().single()
        assertEquals(ShowRunEnd.DOWN, run.endedBy)
        assertEquals(Instant.parse("2026-12-05T21:40:00Z"), run.endedAt)
        assertEquals(Instant.parse("2026-12-05T19:30:00Z"), run.curtainAt)
        assertEquals(Duration.ofMinutes(15), run.intervalLength)
        assertEquals(
            listOf(
                MarkRow(ShowRunMarkKind.PHASE, ShowPhase.PRE_SHOW, null, "1", "2026-12-05T19:00:00Z", "2026-12-05T19:32:00Z"),
                MarkRow(ShowRunMarkKind.PHASE, ShowPhase.ACT, "Act 1", "10", "2026-12-05T19:32:00Z", "2026-12-05T20:30:00Z"),
                MarkRow(ShowRunMarkKind.SCENE, null, "The garden", "11", "2026-12-05T19:40:00Z", "2026-12-05T20:10:00Z"),
                MarkRow(ShowRunMarkKind.SCENE, null, "The ball", "12", "2026-12-05T20:10:00Z", "2026-12-05T20:30:00Z"),
                MarkRow(ShowRunMarkKind.PHASE, ShowPhase.INTERVAL, null, "50", "2026-12-05T20:30:00Z", "2026-12-05T20:47:00Z"),
                MarkRow(ShowRunMarkKind.PHASE, ShowPhase.ACT, "Act 2", "60", "2026-12-05T20:47:00Z", "2026-12-05T21:40:00Z"),
                MarkRow(ShowRunMarkKind.PHASE, ShowPhase.DOWN, null, "70", "2026-12-05T21:40:00Z", "2026-12-05T21:40:00Z"),
            ),
            marks,
        )
        frame().let {
            assertEquals(ShowPhase.DOWN, it.phase)
            assertEquals(Duration.ofMinutes(128).toMillis(), it.totalMs, "Act 1's start to Down")
        }
        stop()
        assertEquals(ShowRunEnd.DOWN, runs().single().first.endedBy, "a Stop after Down leaves the run ended at Down")
        assertNull(frame().phase)
    }

    @Test
    fun `GO BACK, a reload's re-GO and a busk stack's GO move nothing`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T19:40:00Z")
        go("preset", fireEvents = false)
        go("interval", fireEvents = false)
        go("bump")
        val marks = runs().single().second
        assertEquals(listOf(ShowPhase.PRE_SHOW, ShowPhase.ACT), marks.map { it.phase })
        assertNull(marks.last().end)
    }

    @Test
    fun `a Stop then a Start on the same show day resume the run with a stop mark, the next day opens a new one`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T23:50:00Z"); stop()
        runs().single().first.let {
            assertEquals(ShowRunEnd.STOPPED, it.endedBy)
            assertEquals(Instant.parse("2026-12-05T23:50:00Z"), it.endedAt)
        }

        at("2026-12-06T03:30:00Z"); start() // before 04:00: still the same show day
        val (run, marks) = runs().single()
        assertNull(run.endedAt)
        assertNull(run.endedBy)
        val gap = marks.single { it.kind == ShowRunMarkKind.STOP }
        assertEquals("2026-12-05T23:50:00Z" to "2026-12-06T03:30:00Z", gap.start to gap.end)

        transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.single().kind = ShowRunKind.PREVIEW }
        at("2026-12-06T03:40:00Z"); stop()
        at("2026-12-06T19:00:00Z"); start()
        val both = runs()
        assertEquals(2, both.size, "a new show day opens a new run")
        assertEquals(ShowRunKind.PREVIEW, both[1].first.kind, "taking the last run's type")
        assertEquals(Instant.parse("2026-12-06T19:30:00Z"), both[1].first.curtainAt)
    }

    @Test
    fun `New run while stopped starts the next Start afresh`() {
        start()
        at("2026-12-05T19:10:00Z"); stop()
        runBlocking { recorder.newRun() }
        at("2026-12-05T19:20:00Z"); start()
        assertEquals(2, runs().size)
    }

    @Test
    fun `Start act now opens the next act without firing its cue, and its GO then moves nothing`() {
        start()
        at("2026-12-05T19:31:00Z")
        val outcome = runBlocking { recorder.startActNow() }
        assertEquals(ShowRunRecorder.StartActOutcome.Started("Act 1"), outcome)
        assertFalse(manager.isStackActive(act1Stack) && manager.getActiveEntryId(act1Stack) == entryIds["q10"], "q10 is not fired")
        at("2026-12-05T19:33:00Z"); go("q10")
        val marks = runs().single().second
        assertEquals(listOf(ShowPhase.PRE_SHOW, ShowPhase.ACT), marks.map { it.phase })
        assertEquals("2026-12-05T19:31:00Z", marks[1].start)
        assertEquals("10", marks[1].cue)
    }

    @Test
    fun `a run not recorded writes nothing, and the export has no showRuns folder`() {
        start()
        assertTrue(runBlocking { recorder.setRecording(false, null) })
        assertTrue(runs().isEmpty(), "the run written at Start is discarded")
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T20:30:00Z"); go("interval")
        at("2026-12-05T20:47:00Z"); go("q60")
        at("2026-12-05T21:40:00Z"); go("houseFull")
        stop()
        assertTrue(runs().isEmpty())
        frame().let {
            assertFalse(it.recorded)
            assertNull(it.runId)
        }
        val dir = Files.createTempDirectory("show-runs-export")
        ProjectExporter(state).export(projectId, dir)
        assertFalse(Files.exists(dir.resolve("showRuns")))
    }

    @Test
    fun `choosing a type at the interval writes the run from its Start`() {
        start()
        runBlocking { recorder.setRecording(false, null) }
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T20:30:00Z"); go("interval")
        assertTrue(runs().isEmpty())
        assertTrue(runBlocking { recorder.setRecording(true, ShowRunKind.DRESS) })
        val (run, marks) = runs().single()
        assertEquals(ShowRunKind.DRESS, run.kind)
        assertEquals(Instant.parse("2026-12-05T19:00:00Z"), run.startedAt)
        assertEquals(listOf(ShowPhase.PRE_SHOW, ShowPhase.ACT, ShowPhase.INTERVAL), marks.map { it.phase })
        assertEquals("2026-12-05T20:30:00Z", marks[1].end)
    }

    @Test
    fun `choosing Not recorded mid-run deletes the run`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        assertEquals(1, runs().size)
        runBlocking { recorder.setRecording(false, null) }
        assertTrue(runs().isEmpty())
        at("2026-12-05T20:30:00Z"); go("interval")
        assertTrue(runs().isEmpty(), "and writes nothing after")
        assertEquals(ShowPhase.INTERVAL, frame().phase, "while the clock keeps counting")
    }

    @Test
    fun `Not recorded carries to the next Start that show day, and the next day takes the last recorded type`() {
        start()
        transaction(state.database) { DaoShowRun.find { DaoShowRuns.project eq projectId }.single().kind = ShowRunKind.PREVIEW }
        at("2026-12-05T21:00:00Z"); stop()

        runBlocking { recorder.newRun() }
        at("2026-12-05T22:00:00Z"); start()
        runBlocking { recorder.setRecording(false, null) }
        at("2026-12-05T22:30:00Z"); stop()
        runBlocking { recorder.newRun() }
        at("2026-12-05T23:00:00Z"); start()
        assertFalse(frame().recorded, "the same show day's next run is not recorded")
        assertEquals(1, runs().size)
        at("2026-12-05T23:30:00Z"); stop()

        at("2026-12-06T19:00:00Z"); start()
        frame().let {
            assertTrue(it.recorded, "a new show day's first run is recorded")
            assertEquals(ShowRunKind.PREVIEW, it.kind)
        }
        assertEquals(listOf(ShowRunKind.PREVIEW, ShowRunKind.PREVIEW), runs().map { it.first.kind })
    }

    @Test
    fun `a recorded run left open by a stopped desk is closed as stopped when the next recorder loads`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        val uuid = runs().single().first.uuid
        // A desk that died mid-show, restarted with the show stopped.
        transaction(state.database) { DaoProject[projectId].activeStackId = null }
        val next = ShowRunRecorder(projectId, state.database, state.show.fixtures, clock)
        next.start()
        runBlocking { next.flush() }
        next.stop()
        val run = transaction(state.database) { DaoShowRun.find { DaoShowRuns.uuid eq uuid }.single() }
        assertEquals(ShowRunEnd.STOPPED, run.endedBy)
        assertEquals(Instant.parse("2026-12-05T19:32:00Z"), run.endedAt)
    }

    private fun separateRecorder(carried: ShowRunRecorder.Carry? = null) =
        ShowRunRecorder(projectId, state.database, state.show.fixtures, clock, carried)

    @Test
    fun `a playhead cleared by deleting its stack stops the recorder, and the next Start runs again`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T19:40:00Z")
        val deleted = transaction(state.database) { deleteCueStackRows(state, DaoProject[projectId], DaoCueStack[act1Stack]) }
        announceCueStacksDeleted(state, deleted)
        runBlocking { recorder.flush() }
        assertNull(frame().phase, "the clock stops with the playhead")
        runs().single().first.let {
            assertEquals(ShowRunEnd.STOPPED, it.endedBy)
            assertEquals(Instant.parse("2026-12-05T19:40:00Z"), it.endedAt)
        }

        at("2026-12-05T19:45:00Z"); start() // the running order is now Act 2 alone: its first GO is the interval
        val (run, marks) = runs().single()
        assertNull(run.endedAt, "the run resumes")
        assertEquals("2026-12-05T19:40:00Z" to "2026-12-05T19:45:00Z", marks.single { it.kind == ShowRunMarkKind.STOP }.let { it.start to it.end })
        assertEquals(ShowPhase.INTERVAL, frame().phase)
    }

    @Test
    fun `a Start heard while the recorder thinks the show is running stops and starts it`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        transaction(state.database) { DaoProject[projectId].activeStackId = null } // cleared, no one told
        at("2026-12-05T19:50:00Z"); start()
        val (run, marks) = runs().single()
        assertNull(run.endedAt)
        assertTrue(marks.none { it.kind == ShowRunMarkKind.STOP }, "a stop of no length writes no mark")
        assertEquals(ShowPhase.INTERVAL, frame().phase, "the walk-in GO after an act opens the interval")
    }

    @Test
    fun `a carried running recorder whose playhead is gone takes up the run stopped`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        val carried = recorder.carry()
        transaction(state.database) { DaoProject[projectId].activeStackId = null }
        at("2026-12-05T19:35:00Z")
        val next = separateRecorder(carried)
        next.start()
        runBlocking { next.flush() }
        assertNull(next.state.value.phase)
        runs().single().first.let {
            assertEquals(ShowRunEnd.STOPPED, it.endedBy)
            assertEquals(Instant.parse("2026-12-05T19:35:00Z"), it.endedAt)
        }
        next.stop()
    }

    @Test
    fun `drain handles every queued event, so the carry has them and their replies complete`() = runBlocking {
        val r = separateRecorder()
        r.start()
        r.showStarted()
        at("2026-12-05T19:32:00Z")
        r.goLanded(CueStackManager.LandedGo(act1Stack, entryIds.getValue("q10"), inRunningOrder = true, fireEvents = true))
        at("2026-12-05T19:40:00Z")
        val reply = async(start = CoroutineStart.UNDISPATCHED) { r.startActNow() }
        r.drain()
        assertEquals(ShowRunRecorder.StartActOutcome.Started("Act 2"), reply.await())
        val carried = assertNotNull(r.carry().run)
        assertEquals(listOf("Act 1", "Act 2"), carried.marks.filter { it.phase == ShowPhase.ACT }.map { it.title })
        assertEquals(ShowRunRecorder.StartActOutcome.Refused("The show is reloading"), r.startActNow(), "nothing is handled after")
    }

    @Test
    fun `a recorder stopped before it ran answers the replies queued on it`() = runBlocking {
        val r = separateRecorder()
        val reply = async(start = CoroutineStart.UNDISPATCHED) { r.setRecording(false, null) }
        r.stop()
        assertFalse(reply.await())
    }

    @Test
    fun `a same-project reload carries every GO sent before it`() {
        start()
        at("2026-12-05T19:32:00Z")
        val id = entryIds.getValue("q10")
        manager.activateEntry(state, act1Stack, id, fireEvents = true, operator = true)
        runBlocking { state.projectManager.switchProject(projectId, reload = true) }
        state.show.showRunRecorder.clock = clock
        runBlocking { state.show.showRunRecorder.flush() }
        assertEquals("Act 1", frame().actLabel)
    }

    @Test
    fun `a run deleted through the recorder is not written back by its next GO`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        val uuid = runs().single().first.uuid
        assertEquals(true, runBlocking { recorder.deleteRun(uuid) })
        at("2026-12-05T19:40:00Z"); go("q11")
        assertTrue(runs().isEmpty())
        assertEquals("The garden", frame().sceneLabel, "while the clock keeps counting")
    }

    @Test
    fun `Not recorded on an ended run keeps it, and the next run is not recorded`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T20:30:00Z"); go("interval")
        at("2026-12-05T20:47:00Z"); go("q60")
        at("2026-12-05T21:40:00Z"); go("houseFull")
        assertTrue(runBlocking { recorder.setRecording(false, null) })
        val (run, _) = runs().single()
        assertEquals(ShowRunEnd.DOWN, run.endedBy, "a finished run is not discarded")
        frame().let {
            assertTrue(it.recorded, "the finished run is still recorded")
            assertEquals(run.uuid.toString(), it.runId)
            assertFalse(it.nextRecorded)
            assertTrue(it.cameDown)
        }
        at("2026-12-05T21:45:00Z"); stop()
        assertTrue(frame().cameDown, "a Stop after Down leaves it a run that came down")
        at("2026-12-05T22:00:00Z"); start()
        assertEquals(1, runs().size)
        assertFalse(frame().recorded)
    }

    @Test
    fun `a type chosen after Not recorded on an ended run turns the next Start's recording back on and leaves the run's type`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T21:40:00Z"); go("houseFull")
        runBlocking { recorder.setRecording(false, null) }
        assertTrue(runBlocking { recorder.setRecording(true, ShowRunKind.PERFORMANCE) })
        val (run, _) = runs().single()
        assertEquals(ShowRunKind.TECH, run.kind, "the finished run's type is PATCH's")
        assertTrue(frame().nextRecorded)
        at("2026-12-05T21:45:00Z"); stop()
        at("2026-12-05T22:00:00Z"); start()
        assertEquals(2, runs().size, "the next Start records")
        assertTrue(frame().recorded)
    }

    @Test
    fun `Not recorded after a Stop discards the stopped run, and the next Start resumes it not recorded`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T20:00:00Z"); stop()
        assertFalse(frame().cameDown)
        assertTrue(runBlocking { recorder.setRecording(false, null) })
        assertTrue(runs().isEmpty(), "the stopped run is discarded, as mid-run")
        frame().let {
            assertFalse(it.recorded)
            assertNull(it.runId)
        }
        at("2026-12-05T20:10:00Z"); start()
        at("2026-12-05T20:20:00Z"); go("q11")
        assertTrue(runs().isEmpty())
        frame().let {
            assertFalse(it.recorded)
            assertEquals("Act 1", it.actLabel, "while the clock counts")
        }
        runBlocking { recorder.setRecording(true, null) }
        val (run, marks) = runs().single()
        assertEquals(Instant.parse("2026-12-05T19:00:00Z"), run.startedAt, "the stopped run was resumed")
        val gap = marks.single { it.kind == ShowRunMarkKind.STOP }
        assertEquals("2026-12-05T20:00:00Z" to "2026-12-05T20:10:00Z", gap.start to gap.end)
    }

    @Test
    fun `a type chosen on a stopped run not recorded writes it and its marks, and the next Start resumes it`() {
        start()
        runBlocking { recorder.setRecording(false, null) }
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T20:00:00Z"); stop()
        assertTrue(runs().isEmpty())
        assertTrue(runBlocking { recorder.setRecording(true, ShowRunKind.DRESS) })
        runs().single().let { (run, marks) ->
            assertEquals(ShowRunKind.DRESS, run.kind)
            assertEquals(ShowRunEnd.STOPPED, run.endedBy)
            assertEquals(Instant.parse("2026-12-05T20:00:00Z"), run.endedAt)
            assertEquals(listOf(ShowPhase.PRE_SHOW, ShowPhase.ACT), marks.map { it.phase })
        }
        frame().let {
            assertTrue(it.recorded)
            assertEquals(runs().single().first.uuid.toString(), it.runId)
        }
        at("2026-12-05T20:10:00Z"); start()
        val (run, marks) = runs().single()
        assertNull(run.endedAt, "the next Start resumes it")
        assertEquals(ShowRunKind.DRESS, run.kind)
        val gap = marks.single { it.kind == ShowRunMarkKind.STOP }
        assertEquals("2026-12-05T20:00:00Z" to "2026-12-05T20:10:00Z", gap.start to gap.end)
    }

    @Test
    fun `a run open with no phase yet says the show is running and names the act Start act now opens`() {
        start()
        at("2026-12-05T19:10:00Z")
        runBlocking { recorder.newRun() }
        frame().let {
            assertTrue(it.running)
            assertNull(it.phase)
            assertEquals("Act 1", it.targetLabel)
        }
        assertEquals(ShowRunRecorder.StartActOutcome.Started("Act 1"), runBlocking { recorder.startActNow() })
        stop()
        assertFalse(frame().running)
    }

    @Test
    fun `a restart with the playhead set and no open run times the show as a fresh run not recorded`() {
        start()
        runBlocking { recorder.setRecording(false, null) }
        at("2026-12-05T19:32:00Z")
        val next = separateRecorder()
        next.start()
        next.goLanded(CueStackManager.LandedGo(act1Stack, entryIds.getValue("q10"), inRunningOrder = true, fireEvents = true))
        runBlocking { next.flush() }
        next.state.value.toMessage(clock.now).let {
            assertTrue(it.running)
            assertFalse(it.recorded)
            assertEquals("Act 1", it.actLabel, "its GOs are timed")
        }
        assertTrue(runs().isEmpty())
        next.stop()
    }

    @Test
    fun `a Start sent before the recorder loads is a recorded run, not a show left running`() {
        transaction(state.database) { DaoProject[projectId].activeStackId = act1Stack }
        val next = separateRecorder()
        next.showStarted()
        next.start()
        next.goLanded(CueStackManager.LandedGo(act1Stack, entryIds.getValue("preset"), inRunningOrder = true, fireEvents = true))
        runBlocking { next.flush() }
        next.state.value.toMessage(clock.now).let {
            assertTrue(it.running)
            assertTrue(it.recorded)
            assertTrue(it.nextRecorded)
        }
        val (run, marks) = runs().single()
        assertNull(run.endedAt)
        assertEquals(Instant.parse("2026-12-05T19:00:00Z"), run.startedAt)
        assertEquals(listOf(ShowPhase.PRE_SHOW), marks.map { it.phase })
        next.stop()
    }

    @Test
    fun `a restart that opens a run not recorded keeps the day not recorded, so Stop then Start resumes it, not the day's stopped run`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T20:00:00Z"); stop()
        runBlocking { recorder.newRun() }
        at("2026-12-05T20:10:00Z"); start()
        runBlocking { recorder.setRecording(false, null) }
        val stopped = runs().single()
        at("2026-12-05T20:20:00Z")
        val next = separateRecorder()
        next.start()
        runBlocking { next.flush() }
        next.state.value.toMessage(clock.now).let {
            assertFalse(it.recorded)
            assertFalse(it.nextRecorded, "the run the restart opened is not recorded, and so is the day")
        }
        at("2026-12-05T20:30:00Z"); next.showStopped()
        at("2026-12-05T20:40:00Z"); next.showStarted()
        runBlocking { next.flush() }
        assertFalse(next.state.value.toMessage(clock.now).recorded)
        val (run, marks) = runs().single()
        assertEquals(stopped.first.uuid, run.uuid)
        assertEquals(ShowRunEnd.STOPPED, run.endedBy, "the day's stopped recorded run is not resumed")
        assertEquals(stopped.second, marks)
        next.stop()
    }

    @Test
    fun `a type chosen after Down on a run not recorded is the next run's`() {
        start()
        runBlocking { recorder.setRecording(false, null) }
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T21:40:00Z"); go("houseFull")
        assertTrue(runs().isEmpty())
        assertTrue(runBlocking { recorder.setRecording(true, ShowRunKind.PREVIEW) })
        runBlocking { recorder.flush() }
        frame().let {
            assertTrue(it.cameDown)
            assertTrue(it.nextRecorded)
            assertEquals(ShowRunKind.PREVIEW, it.kind, "the select shows the next Start's choice")
        }
        at("2026-12-05T21:45:00Z"); stop()
        at("2026-12-05T22:00:00Z"); start()
        val (run, _) = runs().single()
        assertEquals(ShowRunKind.PREVIEW, run.kind)
        assertEquals(Instant.parse("2026-12-05T22:00:00Z"), run.startedAt)
    }

    @Test
    fun `deleting the held ended run takes its runId off the frame`() {
        start()
        at("2026-12-05T19:32:00Z"); go("q10")
        at("2026-12-05T20:00:00Z"); stop()
        val uuid = runs().single().first.uuid
        assertEquals(uuid.toString(), frame().runId)
        assertEquals(true, runBlocking { recorder.deleteRun(uuid) })
        frame().let {
            assertNull(it.runId)
            assertFalse(it.recorded)
        }
    }

    @Test
    fun `with no act bookmarks a one-cue final stack is Down, never an act, and Start act now will not reach it`() {
        transaction(state.database) {
            DaoPromptBookBookmarks.deleteWhere { DaoPromptBookBookmarks.kind eq PromptBookBookmarkKind.ACT.name }
            val project = DaoProject[projectId]
            val bows = DaoCueStack.new {
                this.project = project; name = "Bows"; type = CueStackType.STACK.name; sortOrder = 3; inRunningOrder = true
            }
            DaoCue.new { this.project = project; name = "bows" }.inStack(bows, cueNumber = "90")
            entryIds["bows"] = DaoCueStackEntry.find { DaoCueStackEntries.stack eq bows.id }.single().id.value
        }
        state.show.fixtures.cueStackListChanged()
        start()
        at("2026-12-05T20:47:00Z"); go("q60")
        assertEquals("Act 2", frame().actLabel)
        at("2026-12-05T21:00:00Z")
        assertEquals(ShowRunRecorder.StartActOutcome.Refused("There is no next act"), runBlocking { recorder.startActNow() })
        assertNull(runs().single().first.endedAt, "the run stays open")
        at("2026-12-05T21:40:00Z"); go("bows")
        val (run, marks) = runs().single()
        assertEquals(ShowRunEnd.DOWN, run.endedBy)
        assertEquals(listOf(ShowPhase.ACT, ShowPhase.ACT, ShowPhase.DOWN), marks.filter { it.kind == ShowRunMarkKind.PHASE }.map { it.phase })
        assertTrue(marks.none { it.title == "Bows" })
    }
}
