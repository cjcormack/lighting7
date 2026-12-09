package uk.me.cormack.lighting7.fx

import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

const val CODE_GO_TOO_SOON = "GO_TOO_SOON"

/** An operator GO on a stack within [GoCooldown.window] of the last GO that stack took. */
class GoTooSoonException : IllegalStateException("GO ignored: too soon after the last GO")

/**
 * Refuses a second operator GO on the same stack inside [window], so a bouncing surface button or a
 * double-click fires one cue, not two. A refused GO does not restart the window, and a GO that fails
 * for another reason leaves the stack's last GO as it was. A [window] of zero turns the guard off.
 *
 * Only the doors an operator presses go through [press]: auto-follow, Continue, Back and go-to-entry
 * never do.
 */
class GoCooldown(
    @Volatile var window: Duration = DEFAULT,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val lastGo = ConcurrentHashMap<Int, Long>()

    /** A press [admit] let through, which [rollback] takes back if it came to nothing. */
    class Admission internal constructor(val stackId: Int, internal val at: Long, internal val previous: Long?)

    /**
     * Start [stackId]'s window as an operator GO, or throw [GoTooSoonException] if it is too soon.
     * Null when the guard is off.
     */
    fun admit(stackId: Int): Admission? {
        val windowNs = window.inWholeNanoseconds
        if (windowNs <= 0) return null
        val now = nanoTime()
        var previous: Long? = null
        var admitted = false
        lastGo.compute(stackId) { _, last ->
            previous = last
            if (last != null && now - last < windowNs) last else now.also { admitted = true }
        }
        if (!admitted) throw GoTooSoonException()
        return Admission(stackId, now, previous)
    }

    /** Put [admission]'s stack back to the GO before it, unless another GO has started since. */
    fun rollback(admission: Admission?) {
        if (admission == null) return
        lastGo.compute(admission.stackId) { _, current -> if (current == admission.at) admission.previous else current }
    }

    /**
     * Run [go] as an operator GO on [stackId], or throw [GoTooSoonException] if it is too soon.
     * [landedOn] names the stack the GO ended up firing when that is another one (a boundary GO or
     * Continue into the next stack), so a second press there is refused as well. A [go] that throws
     * or returns null does not count.
     */
    fun <T> press(stackId: Int, landedOn: (T) -> Int? = { null }, go: () -> T): T {
        val admission = admit(stackId) ?: return go()
        val result = try {
            go()
        } catch (e: Throwable) {
            rollback(admission)
            throw e
        }
        if (result == null) {
            rollback(admission)
            return result
        }
        landedOn(result)?.takeIf { it != stackId }?.let(::landed)
        return result
    }

    /** Start [stackId]'s window without asking: an operator GO that fired it through another door. */
    fun landed(stackId: Int) {
        if (window.isPositive()) lastGo[stackId] = nanoTime()
    }

    companion object {
        val DEFAULT: Duration = 400.milliseconds

        /** The longest window `show.goCooldown` may set; a longer one would swallow real GOs. */
        val MAX: Duration = 5.seconds

        private val logger = LoggerFactory.getLogger(GoCooldown::class.java)

        /**
         * `show.goCooldown` as written in `local.conf`: a Kotlin duration (`400ms`, `0.5s`) or a bare
         * number of milliseconds, clamped to [MAX]. Null for a value that is neither, is negative or
         * is infinite.
         */
        fun parse(raw: String): Duration? {
            val text = raw.trim()
            val parsed = text.toLongOrNull()?.milliseconds ?: Duration.parseOrNull(text)
            if (parsed == null || parsed.isNegative() || parsed.isInfinite()) return null
            if (parsed > MAX) {
                logger.warn("show.goCooldown '{}' is longer than {}; using {}", raw, MAX, MAX)
                return MAX
            }
            return parsed
        }
    }
}
