package uk.me.cormack.lighting7.history

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred

/** The answer a saved change was given, kept to give again. [body] is null where it could not be read back. */
class SavedAnswer(
    val status: Int,
    val contentType: String?,
    val body: ByteArray?,
    val requestId: String,
    val revision: Long,
)

/** What the desk can say of a change a window sent and heard nothing about. Any but [SAVED] is the last word on its id. */
enum class ChangeState {
    SAVED,
    UNSAVED,

    /** The memory is younger than the change: it was cleared, or the desk restarted, since it was sent. */
    UNKNOWN,
}

/**
 * The changes each project has saved, by the id the window that made them gave each, so one sent twice
 * is applied once. Runtime memory with the history: the restart or clear point that drops a project's
 * history drops this too, and a change older than what is left is [ChangeState.UNKNOWN].
 *
 * An id asked about and not saved is dropped: the window goes on without it, and its request may still
 * be unread. So may a repeat of one a clear point forgot. Neither is applied when it arrives.
 */
class SavedChanges(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxPerProject: Int = MAX_PER_PROJECT,
    private val maxDropped: Int = MAX_DROPPED,
) {
    private class Memory(var since: Long) {
        val saved = LinkedHashMap<String, SavedAnswer>()
        val running = HashMap<String, Ticket>()

        /** The ids never to be applied, each with what the desk said of it. */
        val dropped = LinkedHashMap<String, ChangeState>()
    }

    /** One change being applied now: [finish] settles it, and a repeat waits for [answer]. */
    inner class Ticket internal constructor(private val projectId: Int, private val id: String) {
        internal val answer = CompletableDeferred<SavedAnswer?>()

        /** A clear point came while it ran: what it saved may have gone with the rest, so it is not remembered. */
        internal var cleared = false

        /** Remember [saved], or — null, a change that saved nothing — nothing, so its repeat is tried again. */
        fun finish(saved: SavedAnswer?) {
            synchronized(this@SavedChanges) {
                val memory = memoryOf(projectId)
                memory.running.remove(id)
                when {
                    saved == null -> Unit
                    cleared -> memory.drop(id, ChangeState.UNKNOWN)
                    else -> memory.remember(id, saved)
                }
            }
            answer.complete(saved)
        }
    }

    sealed interface Claim {
        /** Not seen: apply it, then [Ticket.finish]. */
        class Run(val ticket: Ticket) : Claim

        /** Applied already, or being applied: its answer, null when it turned out to save nothing. */
        class Repeat(val answer: Deferred<SavedAnswer?>) : Claim

        /** The window that made it has been told it is not saved: refuse it. */
        data object Dropped : Claim
    }

    private val startedAt = clock()
    private val memories = HashMap<Int, Memory>()

    fun claim(projectId: Int, id: String): Claim = synchronized(this) {
        val memory = memoryOf(projectId)
        memory.saved[id]?.let { return Claim.Repeat(CompletableDeferred(it)) }
        memory.running[id]?.let { return Claim.Repeat(it.answer) }
        if (id in memory.dropped) return Claim.Dropped
        Claim.Run(Ticket(projectId, id).also { memory.running[id] = it })
    }

    /**
     * What became of change [id], first sent [ageMs] ago; one being applied now is waited for. One not
     * known to be saved is dropped as it is answered, so the answer stays true.
     */
    suspend fun stateOf(projectId: Int, id: String, ageMs: Long): ChangeState {
        val sentAt = clock() - ageMs
        while (true) {
            val running = synchronized(this) {
                val memory = memoryOf(projectId)
                if (id in memory.saved) return ChangeState.SAVED
                memory.dropped[id]?.let { return it }
                memory.running[id] ?: return (if (sentAt < memory.since) ChangeState.UNKNOWN else ChangeState.UNSAVED)
                    .also { memory.drop(id, it) }
            }
            running.answer.await()
        }
    }

    /** Drop what [projectId] has saved, at a clear point of its history. */
    fun forget(projectId: Int): Unit = synchronized(this) {
        val memory = memoryOf(projectId)
        memory.running.values.forEach { it.cleared = true }
        memory.saved.keys.forEach { memory.drop(it, ChangeState.UNKNOWN) }
        memory.saved.clear()
        memory.since = clock()
    }

    private fun memoryOf(projectId: Int) = memories.getOrPut(projectId) { Memory(startedAt) }

    private fun Memory.remember(id: String, answer: SavedAnswer) {
        saved[id] = answer
        while (saved.size > maxPerProject) {
            saved.remove(saved.keys.first())
            // An id forgotten to the cap can only be told from one never seen by its age.
            since = maxOf(since, clock())
        }
    }

    private fun Memory.drop(id: String, state: ChangeState) {
        dropped[id] = state
        while (dropped.size > maxDropped) dropped.remove(dropped.keys.first())
    }

    private companion object {
        /** More than every window's unsaved changes at once, each window sending one at a time. */
        const val MAX_PER_PROJECT = 64

        /** Far more than a stall leaves unread: each window drops one an attempt to reach the desk. */
        const val MAX_DROPPED = 1024
    }
}
