package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.perf.DeskMetrics

/**
 * One device's inputs waiting for its collector, in the order made. Nothing is dropped: past [BACKLOG]
 * waiting the queue grows, counted (`midi.backlog`) and logged.
 *
 * A fader's move replaces that fader's move still waiting, since only where it ends up matters. A press,
 * a release, a touch or a layer change is a barrier no move is merged across, so a fader moved before a
 * GO still lands before it. Nor is a merge made that could change what the jump rule ([JumpPolicy])
 * says: an encoder's moves and a motor fader's with no finger on it are never merged, since the longer
 * step could be refused as a jump, and a motorless fader's are only while it keeps going one way, since
 * it picks up by crossing a value. [unmerge] is for when what the jump rule knows is cleared.
 */
internal class SurfaceInputQueue(
    private val displayKey: String,
    private val metrics: DeskMetrics,
    private val clock: () -> Long = System::nanoTime,
) {
    /** An input and when it reached the desk: for a merged move, when the first of those moves did. */
    class Waiting(val input: ControlInputIndex.Input, val receivedAtNanos: Long)

    /** A fader's last move queued, under [id], and where the fader was before it, as far as is known. */
    private class LastMove(val id: Long, val from: Int?, val to: Int)

    /** What waits, by id: an input, or the moves merged into one, in the order made. */
    private val waiting = LinkedHashMap<Long, MutableList<Waiting>>()
    private var nextId = 0L

    /** Each fader's last move, by control. */
    private val lastMoves = HashMap<String, LastMove>()

    /** Moves queued before this id are the far side of the last barrier. */
    private var barrier = 0L

    /** The faders under a finger as of the newest input queued. */
    private val touched = HashSet<String>()

    /** The most that have waited in the backlog under way; 0 when there is none. */
    private var longest = 0

    private val arrived = Channel<Unit>(Channel.CONFLATED)

    /** Queue [input]. Called on the device's input thread; never blocks on the collector's work. */
    fun offer(input: ControlInputIndex.Input, receivedAtNanos: Long) {
        synchronized(waiting) {
            var merged: MutableList<Waiting>? = null
            when (input) {
                is ControlInputIndex.Input.Move -> if (input.control is FaderDescriptor) {
                    val id = input.control.controlId
                    val to = input.value7Bit.toInt()
                    val last = lastMoves[id]
                    merged = last?.takeIf { it.id >= barrier && merges(input.control, it, to) }?.let { waiting.remove(it.id) }
                    lastMoves[id] = LastMove(nextId, from = if (merged != null) last?.from else last?.to, to = to)
                }
                is ControlInputIndex.Input.Touch -> {
                    if (input.down) touched += input.control.controlId else touched -= input.control.controlId
                    barrier = nextId
                }
                else -> barrier = nextId
            }
            waiting[nextId++] = (merged ?: ArrayList(1)).apply { add(Waiting(input, receivedAtNanos)) }
            if (waiting.size > BACKLOG) {
                metrics.midiBacklog.incrementAndGet()
                if (longest == 0) logger.warn("{}: more than {} inputs waiting", displayKey, BACKLOG)
                longest = maxOf(longest, waiting.size)
            }
        }
        arrived.trySend(Unit)
    }

    /**
     * The jump rule has forgotten where the faders are and which are held: the moves merged on what it
     * knew wait singly again, and none merges across this.
     */
    fun unmerge() {
        synchronized(waiting) {
            val each = waiting.values.flatten()
            waiting.clear()
            for (one in each) waiting[nextId++] = arrayListOf(one)
            barrier = nextId
            lastMoves.clear()
            touched.clear()
        }
    }

    private fun merges(fader: FaderDescriptor, last: LastMove, to: Int): Boolean {
        if (fader.hasMotor) return fader.controlId in touched
        val from = last.from ?: return false
        return (last.to - from) * (to - last.to) >= 0
    }

    /** The oldest input waiting, or null; records how long it waited (`midi.queue_wait`). */
    fun take(): Waiting? {
        val next = synchronized(waiting) {
            val next = waiting.pollFirstEntry()?.value?.let { Waiting(it.last().input, it.first().receivedAtNanos) }
            if (waiting.isEmpty() && longest > 0) {
                logger.info("{}: caught up; at most {} inputs waited", displayKey, longest)
                longest = 0
            }
            next
        } ?: return null
        metrics.midiQueueWait.record(clock() - next.receivedAtNanos)
        return next
    }

    /** Hand each input to [handle] as it comes, until cancelled. */
    suspend fun collect(handle: (Waiting) -> Unit) {
        for (signal in arrived) {
            while (true) {
                currentCoroutineContext().ensureActive()
                handle(take() ?: break)
            }
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(SurfaceInputQueue::class.java)

        const val BACKLOG = 256
    }
}
