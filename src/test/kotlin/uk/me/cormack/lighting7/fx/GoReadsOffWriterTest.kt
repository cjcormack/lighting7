package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoCueTrigger
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoScript
import uk.me.cormack.lighting7.models.TriggerType
import uk.me.cormack.lighting7.perf.PressClock
import uk.me.cormack.lighting7.scripts.ScriptType
import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.state.ReadLane
import uk.me.cormack.lighting7.testsupport.ConnectionHold
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * A GO reads on the show lane: it lands while the writer is held, sees an edit once it commits and not
 * before, and a GO within a stack takes the writer not at all.
 */
class GoReadsOffWriterTest : RouteIntegrationTest() {
    private val manager get() = state.show.cueStackManager
    private var stackId = 0
    private lateinit var entries: List<Int>

    @Before
    fun seed() {
        state.goCooldown.window = Duration.ZERO
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val stack = DaoCueStack.new {
                this.project = project
                name = "Act 1"; loop = false; type = CueStackType.STACK.name; sortOrder = 0
            }
            entries = listOf("255", "128", "64").mapIndexed { i, level ->
                val cue = DaoCue.new { this.project = project; name = "Q${i + 1}" }
                DaoCueAttributeAssignment.new {
                    this.cue = cue
                    targetType = "fixture"; targetKey = "hex-1"
                    attribute = "dimmer"; value = level; sortOrder = 0
                }
                DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = i + 1.0; cueNumber = "${i + 1}" }.id.value
            }
            stackId = stack.id.value
            project.activeStackId = stackId
        }
    }

    private fun live(): Int? = manager.getActiveEntryId(stackId)

    /** [action] on a thread of its own, which must finish within a few seconds. */
    private fun <T> landsWithin(action: () -> T): T {
        var result: Result<T>? = null
        val worker = thread(name = "go") { result = runCatching(action) }
        worker.join(TimeUnit.SECONDS.toMillis(5))
        assertTrue(!worker.isAlive, "the GO waited")
        return result!!.getOrThrow()
    }

    /** A new entry for a new cue between the first and the second, in a transaction the caller holds open or not. */
    private fun insertEntry(name: String): Int {
        val project = DaoProject.findById(projectId)!!
        val cue = DaoCue.new { this.project = project; this.name = name }
        val stack = DaoCueStack.findById(stackId)!!
        return DaoCueStackEntry.new {
            this.stack = stack
            this.cue = cue
            ordinal = 1.5
            cueNumber = "1.5"
        }.id.value
    }

    @Test
    fun `a GO, GO BACK and the stack's own go-to land while the writer is held`() {
        manager.go(state, stackId)
        val hold = ConnectionHold(state.database)
        hold.take()
        try {
            landsWithin { manager.go(state, stackId) }
            assertEquals(entries[1], live())
            landsWithin { manager.advanceStack(state, stackId, CueStackManager.AdvanceDirection.BACKWARD) }
            assertEquals(entries[0], live())
            landsWithin { manager.goToEntry(state, stackId, entries[2]) }
            assertEquals(entries[2], live())
            val surface = DefaultSurfaceActions(state)
            landsWithin { surface.cueStackBack(DbLane.showRead { transaction(state.database) { DaoCueStack.findById(stackId)!!.uuid } }) }
            assertEquals(entries[1], live())
            assertEquals(ActionOutcome.DONE, landsWithin { surface.showGo() })
            assertEquals(entries[2], live())
        } finally {
            hold.release()
        }
    }

    @Test
    fun `a GO fires its cue's activation and deactivation scripts while the writer is held`() {
        val key = "go-reads-${UUID.randomUUID()}"
        val cueId = transaction(state.database) {
            val cue = DaoCueStackEntry[entries[1]].cue!!
            for ((type, value) in listOf(TriggerType.ACTIVATION to "on", TriggerType.DEACTIVATION to "off")) {
                val script = DaoScript.new {
                    project = DaoProject[projectId]
                    name = "Set $value"
                    script = "System.setProperty(\"$key\", \"$value\")"
                    scriptType = ScriptType.FX_APPLICATION
                }
                DaoCueTrigger.new { this.cue = cue; triggerType = type; this.script = script }
            }
            cue.id.value
        }
        manager.go(state, stackId)
        manager.go(state, stackId)
        manager.goToEntry(state, stackId, entries[0])
        assertEquals("off", System.getProperty(key))

        val hold = ConnectionHold(state.database)
        hold.take()
        try {
            landsWithin { manager.go(state, stackId) }
            assertEquals(entries[1], live())
            assertEquals("on", System.getProperty(key), "cue $cueId's activation script ran")
            landsWithin { manager.go(state, stackId) }
            assertEquals("off", System.getProperty(key))
        } finally {
            hold.release()
            System.clearProperty(key)
        }
    }

    @Test
    fun `a GO straight after an edit commits fires the edited cue`() {
        manager.go(state, stackId)
        val added = transaction(state.database) { insertEntry("Q1.5") }
        val result = manager.go(state, stackId)!!
        assertEquals(added, result.entryId)
        assertEquals("Q1.5", result.cueName)
    }

    @Test
    fun `an edit still uncommitted leaves the GO on the old one`() {
        manager.go(state, stackId)
        val written = CountDownLatch(1)
        val release = CountDownLatch(1)
        val editor = thread(name = "edit") {
            transaction(state.database) {
                insertEntry("Q1.5")
                written.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        try {
            assertTrue(written.await(5, TimeUnit.SECONDS))
            val result = landsWithin { manager.go(state, stackId)!! }
            assertEquals(entries[1], result.entryId)
            assertEquals("Q2", result.cueName)
        } finally {
            release.countDown()
            editor.join(10_000)
        }
    }

    @Test
    fun `a GO within a stack takes the writer not at all`() {
        manager.go(state, stackId)
        val surface = DefaultSurfaceActions(state)
        for (go in listOf<() -> Unit>(
            { manager.go(state, stackId) },
            { manager.advanceStack(state, stackId, CueStackManager.AdvanceDirection.BACKWARD) },
            { manager.goToEntry(state, stackId, entries[2]) },
            { surface.cueStackBack(DbLane.showRead { transaction(state.database) { DaoCueStack.findById(stackId)!!.uuid } }) },
            { surface.showGo() },
        )) {
            PressClock.begin()
            go()
            val reading = PressClock.end()!!
            assertTrue(reading.cueAppliedAt != 0L, "the GO landed")
            assertEquals(0, reading.writerTakes)
        }
    }

    @Test
    fun `a GO lands while every screen connection and the writer are busy`() {
        manager.go(state, stackId)
        val held = CountDownLatch(ReadLane.SCREENS.connections)
        val release = CountDownLatch(1)
        val screens = List(ReadLane.SCREENS.connections) {
            thread(name = "screen-$it") {
                runBlocking {
                    withContext(DbLane.screenRead()) {
                        transaction(state.database) {
                            exec("SELECT 1") { it.next() }
                            held.countDown()
                            release.await(10, TimeUnit.SECONDS)
                        }
                    }
                }
            }
        }
        val hold = ConnectionHold(state.database)
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS))
            hold.take()
            landsWithin { manager.go(state, stackId) }
            assertEquals(entries[1], live())
        } finally {
            hold.release()
            release.countDown()
            screens.forEach { it.join(10_000) }
        }
    }
}
