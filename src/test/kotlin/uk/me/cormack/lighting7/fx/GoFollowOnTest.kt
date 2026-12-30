package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.ShowRunEnd
import uk.me.cormack.lighting7.perf.PressClock
import uk.me.cormack.lighting7.routes.performShowActivate
import uk.me.cormack.lighting7.routes.performShowStop
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.awaitFollowOn
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/** What a GO leaves to the follow-on queue, with the queue held: the stage never waits for it, and it tells the desk in order. */
class GoFollowOnTest : RouteIntegrationTest() {
    private class Seeded(val stackId: Int, val uuid: UUID, val entries: List<Int>)

    private val manager get() = state.show.cueStackManager
    private lateinit var act: Seeded
    private lateinit var busk: Seeded
    private val held = CountDownLatch(1)

    /** Every frame the screens were sent: a run state, or the playhead's stack. */
    private val runStates = CopyOnWriteArrayList<CueRunState>()
    private val playheads = CopyOnWriteArrayList<Int?>()
    private val listener = object : FixturesChangeListener {
        override fun cueRunStateChanged(runState: CueRunState) { runStates += runState }
        override fun showChanged(projectId: Int, activeStackId: Int?, activeStackName: String?) { playheads += activeStackId }
    }

    @Before
    fun seed() {
        state.goCooldown.window = Duration.ZERO
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        act = seedStack("Act 1", 0, inRunningOrder = true)
        busk = seedStack("Busk", 1, inRunningOrder = false)
        state.show.fixtures.registerListener(listener)
    }

    @After
    fun letGo() = held.countDown()

    private fun seedStack(name: String, sort: Int, inRunningOrder: Boolean) = transaction(state.database) {
        val project = DaoProject.findById(projectId)!!
        val stack = DaoCueStack.new {
            this.project = project
            this.name = name; loop = false; type = CueStackType.STACK.name; sortOrder = sort
            this.inRunningOrder = inRunningOrder
        }
        val entries = listOf("255", "128", "64").mapIndexed { i, level ->
            val cue = DaoCue.new { this.project = project; this.name = "$name Q${i + 1}" }
            DaoCueAttributeAssignment.new {
                this.cue = cue
                targetType = "fixture"; targetKey = "hex-1"
                attribute = "dimmer"; value = level; sortOrder = 0
            }
            DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = i + 1.0; cueNumber = "${i + 1}" }.id.value
        }
        Seeded(stack.id.value, stack.uuid, entries)
    }

    private fun holdQueue() {
        state.awaitFollowOn()
        val begun = CountDownLatch(1)
        state.followOn.submit("held") { begun.countDown(); held.await(20, TimeUnit.SECONDS) }
        assertTrue(begun.await(5, TimeUnit.SECONDS))
    }

    private fun letQueueRun() {
        held.countDown()
        state.awaitFollowOn()
    }

    private fun project() = DbLane.showRead { transaction(state.database) { DaoProject[projectId] } }

    @Test
    fun `with the queue held, GOs, a stop, an arm and a flash still act, and are announced in order after`() {
        holdQueue()
        val surface = DefaultSurfaceActions(state)
        assertEquals(ActionOutcome.DONE, surface.cueStackGo(act.uuid))
        assertEquals(act.entries[0], manager.getActiveEntryId(act.stackId))
        assertEquals(ActionOutcome.DONE, surface.cueStackGo(busk.uuid))
        assertEquals(busk.entries[0], manager.getActiveEntryId(busk.stackId))
        manager.runState.setStandby(state, act.stackId, act.entries[2])
        assertEquals(ActionOutcome.DONE, surface.cueStackGo(act.uuid))
        assertEquals(act.entries[2], manager.getActiveEntryId(act.stackId), "the armed cue fired")
        assertNotNull(surface.flashPress(Subject.Fixture("hex-1"), "dimmer", 100))()
        assertEquals(ActionOutcome.DONE, surface.cueStackStop(busk.uuid))
        assertFalse(manager.isStackActive(busk.stackId))
        assertTrue(runStates.isEmpty(), "nothing told yet")

        letQueueRun()

        assertEquals(
            listOf(
                act.stackId to act.entries[0],
                busk.stackId to busk.entries[0],
                act.stackId to act.entries[0],
                act.stackId to act.entries[2],
                busk.stackId to null,
            ),
            runStates.map { it.stackId to it.activeEntryId },
            "each frame says what its own action made",
        )
        assertEquals(runStates.map { it.seq }.sorted(), runStates.map { it.seq }, "in the order of their stamps")
        assertEquals(listOf(act.entries[1], busk.entries[1], act.entries[2], null, busk.entries[0]), runStates.map { it.nextEntryId })
        assertEquals(listOf(true, true, false, true, false), runStates.map { it.transition })
    }

    @Test
    fun `a Start, a GO and a Stop at once leave the show stopped, the last word said and the run recorded`() {
        holdQueue()
        val recorder = state.show.showRunRecorder
        runBlocking {
            performShowActivate(state, project())
            performShowStop(state, project())
            recorder.flush()
        }
        assertFalse(manager.isStackActive(act.stackId))
        val run = transaction(state.database) { DaoShowRun.all().single() }
        assertEquals(ShowRunEnd.STOPPED, run.endedBy, "the run record waited for nothing")
        assertNotNull(run.endedAt)
        assertTrue(playheads.isEmpty())

        letQueueRun()

        assertEquals(listOf(act.stackId, null), playheads.toList())
        assertNull(runStates.last { it.stackId == act.stackId }.activeEntryId, "stopped is the last word")
    }

    @Test
    fun `what follows a GO is timed in the queue`() {
        var followed = 0L
        val told = CountDownLatch(1)
        holdQueue()
        PressClock.begin { followed = it; told.countDown() }
        manager.go(state, act.stackId)
        assertTrue(PressClock.end()!!.cueAppliedAt != 0L)
        assertEquals(1L, told.count, "not before the queue has run")
        Thread.sleep(50)
        letQueueRun()
        assertEquals(0L, told.count)
        assertTrue(followed >= TimeUnit.MILLISECONDS.toNanos(50), "the wait counts: $followed ns")
    }

    @Test
    fun `an announcement made inside a transaction says what that transaction wrote`() {
        manager.go(state, act.stackId)
        state.awaitFollowOn()
        runStates.clear()
        transaction(state.database) {
            DaoCueStackEntry[act.entries[1]].delete()
            manager.runState.publishRunState(state, act.stackId)
            assertEquals(act.entries[2], manager.runState.effectiveNext(state, act.stackId)?.entryId)
            rollback()
        }
        state.awaitFollowOn()
        assertEquals(act.entries[2], runStates.single().nextEntryId)
    }

    @Test
    fun `a reload finishes what is queued first, and a switch forgets it`() = runBlocking {
        manager.go(state, act.stackId)
        val ran = CopyOnWriteArrayList<String>()
        state.followOn.submit("slow") { Thread.sleep(200) }
        state.followOn.submit("last") { ran += "before the reload" }
        val outgoing = state.show
        state.followOn.submit("still the old show") { if (state.show === outgoing) ran += "on the old show" }
        state.projectManager.switchProject(projectId, reload = true)
        assertEquals(listOf("before the reload", "on the old show"), ran.toList())
        assertEquals(act.entries[0], manager.getActiveEntryId(act.stackId), "the live cue came across")

        val other = transaction(state.database) {
            DaoProject.new { name = "Other"; description = ""; isCurrent = false }.id.value
        }
        holdQueue()
        state.followOn.submit("dropped") { ran += "after the switch" }
        state.projectManager.switchProject(other)
        letQueueRun()
        assertEquals(2, ran.size, ran.toString())
    }

    @Test
    fun `a quit with work queued drops it and closes at once`() {
        holdQueue()
        manager.go(state, act.stackId)
        val before = System.nanoTime()
        assertTrue(state.closeDatabase())
        assertTrue(System.nanoTime() - before < TimeUnit.SECONDS.toNanos(5), "the quit waited for the queue")
        held.countDown()
        Thread.sleep(200)
        assertTrue(runStates.isEmpty(), runStates.toString())
    }
}
