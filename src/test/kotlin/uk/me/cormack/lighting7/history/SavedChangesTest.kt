package uk.me.cormack.lighting7.history

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class SavedChangesTest {
    private var now = 1_000L
    private val changes = SavedChanges(clock = { now }, maxPerProject = 2, maxDropped = 3)

    private fun saved(id: String) = SavedAnswer(200, null, null, id, 1)

    private fun run(id: String) = assertIs<SavedChanges.Claim.Run>(changes.claim(1, id)).ticket

    @Test
    fun `a repeat waits for the change being applied and takes its answer`() = runBlocking {
        val ticket = run("a")
        val repeat = assertIs<SavedChanges.Claim.Repeat>(changes.claim(1, "a"))
        val state = async { changes.stateOf(1, "a", 0) }
        yield()
        assertFalse(state.isCompleted)

        val answer = saved("a")
        ticket.finish(answer)

        assertSame(answer, repeat.answer.await())
        assertEquals(ChangeState.SAVED, state.await())
        assertSame(answer, assertIs<SavedChanges.Claim.Repeat>(changes.claim(1, "a")).answer.await())
    }

    @Test
    fun `a change that saved nothing may be tried again`() = runBlocking {
        val ticket = run("a")
        val repeat = assertIs<SavedChanges.Claim.Repeat>(changes.claim(1, "a"))
        ticket.finish(null)
        assertNull(repeat.answer.await())
        run("a")
        Unit
    }

    @Test
    fun `a change asked about before it arrives is refused when it does, and answered the same again`() = runBlocking {
        assertEquals(ChangeState.UNSAVED, changes.stateOf(1, "a", ageMs = 0))
        assertIs<SavedChanges.Claim.Dropped>(changes.claim(1, "a"))
        now += 100
        changes.forget(1)
        assertIs<SavedChanges.Claim.Dropped>(changes.claim(1, "a"), "a clear point does not let it in")
        assertEquals(ChangeState.UNSAVED, changes.stateOf(1, "a", ageMs = 500))
        run("b")
        assertIs<SavedChanges.Claim.Run>(changes.claim(2, "a"), "another project's is its own")
        Unit
    }

    @Test
    fun `a change asked about while it runs is refused after it saves nothing`() = runBlocking {
        val ticket = run("a")
        val state = async { changes.stateOf(1, "a", 0) }
        yield()
        ticket.finish(null)
        assertEquals(ChangeState.UNSAVED, state.await())
        assertIs<SavedChanges.Claim.Dropped>(changes.claim(1, "a"))
        Unit
    }

    @Test
    fun `the oldest dropped ids are the first forgotten`() = runBlocking {
        for (id in listOf("a", "b", "c", "d")) changes.stateOf(1, id, 0)
        run("a")
        assertIs<SavedChanges.Claim.Dropped>(changes.claim(1, "b"))
        Unit
    }

    @Test
    fun `a clear point forgets what is saved and what is being saved`() = runBlocking {
        run("a").finish(saved("a"))
        val running = run("b")
        now += 100
        changes.forget(1)
        assertIs<SavedChanges.Claim.Repeat>(changes.claim(1, "b"), "a repeat of the running one is still not applied beside it")
        running.finish(saved("b"))
        now += 100

        assertEquals(ChangeState.UNKNOWN, changes.stateOf(1, "a", ageMs = 300))
        assertEquals(ChangeState.UNKNOWN, changes.stateOf(1, "b", ageMs = 300))
        for (id in listOf("a", "b")) assertIs<SavedChanges.Claim.Dropped>(changes.claim(1, id), "saved once, so not applied again")
        assertEquals(ChangeState.UNSAVED, changes.stateOf(1, "c", ageMs = 50))
        assertEquals(ChangeState.UNSAVED, changes.stateOf(2, "a", ageMs = 0), "another project's memory is its own")
    }

    @Test
    fun `an id dropped to the cap is unknown rather than unsaved`() = runBlocking {
        for (id in listOf("a", "b", "c")) {
            now += 10
            run(id).finish(saved(id))
        }
        now += 10
        assertEquals(ChangeState.UNKNOWN, changes.stateOf(1, "a", ageMs = 30))
        assertEquals(ChangeState.SAVED, changes.stateOf(1, "c", ageMs = 10))
        assertEquals(ChangeState.UNSAVED, changes.stateOf(1, "d", ageMs = 0))
    }
}
