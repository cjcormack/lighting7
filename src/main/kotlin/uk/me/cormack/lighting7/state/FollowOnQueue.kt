package uk.me.cormack.lighting7.state

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What follows a change to playback and only tells others of it: run state and the playhead to the
 * screens, the surfaces' lights, the scenery. One thread for the desk runs it in the order submitted,
 * whatever door the change came through, so a press waits for its own light and nothing after it.
 *
 * Nothing that changes the stage belongs here, nor anything timed by when it is told (the run recorder).
 * A piece that throws or runs long is logged, and holds up only what is queued behind it.
 */
class FollowOnQueue {
    private val worker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) { runnable ->
        Thread(runnable, "follow-on").apply { isDaemon = true }
    }

    /** Queue [block], named [what] in the log. False, running nothing, once closed. */
    fun submit(what: String, block: () -> Unit): Boolean = try {
        worker.execute { run(what, block) }
        true
    } catch (_: RejectedExecutionException) {
        false
    }

    private fun run(what: String, block: () -> Unit) {
        val started = System.nanoTime()
        try {
            block()
        } catch (e: Exception) {
            logger.warn("Follow-on work failed: {}", what, e)
        }
        val took = (System.nanoTime() - started).nanoseconds
        if (took >= SLOW) logger.warn("Follow-on work took {}: {}", took, what)
    }

    /** Wait until everything queued so far has run. False when that took longer than [limit]. */
    suspend fun finish(limit: Duration = FINISH_LIMIT): Boolean {
        val done = CompletableDeferred<Unit>()
        if (!submit("finish") { done.complete(Unit) }) return true
        val finished = withTimeoutOrNull(limit) { done.await() } != null
        if (!finished) logger.warn("Follow-on work did not finish within {}", limit)
        return finished
    }

    /** Forget everything queued; a piece already running finishes. */
    fun drop() {
        worker.queue.clear()
    }

    /** [drop], and take nothing more. */
    fun close() {
        worker.shutdown()
        drop()
    }

    private companion object {
        val logger = LoggerFactory.getLogger(FollowOnQueue::class.java)
        val SLOW = 500.milliseconds
        val FINISH_LIMIT = 5.seconds
    }
}
