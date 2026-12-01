package uk.me.cormack.lighting7.routes

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Update's baseline after a Record is what that Record wrote, not what the programmer holds once it
 * has finished: a fader moved while a Record runs is written by the next Update.
 *
 * The Record is held at its write by holding the pool's one connection, and the fader moves while
 * it waits there.
 */
class RecordBaselineRaceTest : RouteIntegrationTest() {

    private val actions by lazy { DefaultSurfaceActions(state) }

    private fun level(value: Int) = actions.writeLevel(Subject.Fixture("hex-1"), "dimmer", value.toUByte())

    /** The row a Record of the programmer's hex-1 dimmer writes now. */
    private fun programmerHex1() =
        collectProgrammerEntries(state, RecordSource.TOUCHED, mask = null).first.single { it.fixtureKey == "hex-1" }.storedValue()

    private fun cueHex1() = transaction(state.database) {
        DaoCue.all().single().attributeAssignments.single { it.targetKey == "hex-1" }.value
    }

    private fun lookHex1() = transaction(state.database) {
        DaoLook.all().single().rows.single { it.targetKey == "hex-1" }.value
    }

    @Test
    fun `a value moved while a Record runs is written by the next Update`() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val stackId = transaction(state.database) {
            DaoCueStack.new {
                project = DaoProject.findById(projectId)!!
                name = "Act 1"; loop = false; type = CueStackType.STACK.name; sortOrder = 0
            }.id.value
        }
        val project = state.projectManager.currentProject
        level(100)

        var result: RecordCoreResult? = null
        val connection = ConnectionHold().apply { take() }
        var recorder: Thread? = null
        try {
            recorder = thread(name = "record") {
                result = performProgrammerRecord(
                    state, project,
                    mode = RecordMode.CREATE,
                    source = RecordSource.TOUCHED,
                    cueType = CueType.STANDARD,
                    cueStackId = stackId,
                    cueId = null,
                    mask = null,
                    includeFx = true,
                    name = null,
                    cueNumber = null,
                    sortOrder = null,
                    targets = null,
                )
            }
            awaitBlockedInWrite(recorder, "performProgrammerRecord")
            level(30)
        } finally {
            connection.release()
            recorder?.join(30_000)
        }
        assertIs<RecordCoreResult.Ok>(result)
        val moved = programmerHex1()

        assertIs<UpdateCoreResult.CuesUpdated>(
            performProgrammerUpdate(state, project, targets = null, mask = null, preview = false, includeFx = true),
        )
        assertEquals(moved, cueHex1(), "Update writes the level moved while the Record ran")
    }

    @Test
    fun `a value moved while a Record into a Look runs is written by the next Update`() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        val project = state.projectManager.currentProject
        level(100)

        // Record into a Look reads the database before it collects, so it is first held inside its
        // collection by the patch's lock, and only then at its write by the connection.
        val patchHeld = CountDownLatch(1)
        val patchRelease = CountDownLatch(1)
        val patchHolder = thread(name = "hold-patch") {
            state.show.fixtures.register(removeUnused = false) {
                patchHeld.countDown()
                patchRelease.await()
            }
        }
        var result: RecordLookCoreResult? = null
        val connection = ConnectionHold()
        var recorder: Thread? = null
        try {
            assertTrue(patchHeld.await(10, TimeUnit.SECONDS), "the patch's lock is held")
            recorder = thread(name = "record-look") {
                result = performProgrammerRecordLook(
                    state, project,
                    mode = RecordMode.CREATE,
                    source = RecordSource.TOUCHED,
                    lookId = null,
                    name = "Warm",
                    notes = null,
                    mask = null,
                    targets = null,
                    fxIds = emptyList(),
                    scenery = false,
                    retarget = true,
                    asLayer = false,
                )
            }
            awaitBlockedInCollection(recorder)
            connection.take()
            patchRelease.countDown()
            awaitBlockedInWrite(recorder, "performProgrammerRecordLook")
            level(30)
        } finally {
            patchRelease.countDown()
            connection.release()
            recorder?.join(30_000)
            patchHolder.join(10_000)
        }
        assertIs<RecordLookCoreResult.Ok>(result)
        val moved = programmerHex1()

        assertIs<UpdateCoreResult.LookUpdated>(
            performProgrammerUpdate(state, project, targets = null, mask = null, preview = false, includeFx = true),
        )
        assertEquals(moved, lookHex1(), "Update writes the level moved while the Record ran")
    }

    /** The pool's one connection, held on a thread of its own from [take] until [release]. */
    private inner class ConnectionHold {
        private val held = CountDownLatch(1)
        private val released = CountDownLatch(1)
        private var holder: Thread? = null

        fun take() {
            holder = thread(name = "hold-connection") {
                transaction(state.database) {
                    DaoProject.findById(projectId)
                    held.countDown()
                    released.await()
                }
            }
            assertTrue(held.await(10, TimeUnit.SECONDS), "the connection is held")
        }

        fun release() {
            released.countDown()
            holder?.join(10_000)
        }
    }

    private fun awaitBlockedInCollection(thread: Thread) = awaitStack(thread, "waits for the patch inside its collection") { frames ->
        frames.any { it.className.startsWith("java.util.concurrent.locks.ReentrantReadWriteLock") } &&
            frames.any { it.methodName == "collectProgrammerEntries" }
    }

    /** Until [thread] waits for the pool's connection inside [record], its collection finished. */
    private fun awaitBlockedInWrite(thread: Thread, record: String) = awaitStack(thread, "waits for the connection after collecting") { frames ->
        frames.any { it.className == "com.zaxxer.hikari.pool.HikariPool" && it.methodName == "getConnection" } &&
            frames.any { it.methodName == record } &&
            frames.none { it.methodName in COLLECTION || it.className.endsWith("ProgrammerSnapshot\$Companion") }
    }

    private fun awaitStack(thread: Thread, what: String, matches: (Array<StackTraceElement>) -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var frames = thread.stackTrace
        while (System.nanoTime() < deadline) {
            frames = thread.stackTrace
            if (matches(frames)) return
            if (!thread.isAlive) fail("The Record finished before it ${what}")
            Thread.sleep(5)
        }
        fail("The Record never ${what}; it is at:\n${frames.joinToString("\n") { "  at $it" }}")
    }

    private companion object {
        val COLLECTION = setOf("collectProgrammerRecording", "collectProgrammerEntries")
    }
}
