package uk.me.cormack.lighting7.perf

/**
 * One surface press, timed on the thread that handles it: when the
 * first GO it made had its cue on stage, and how many times it took the writer connection. A press
 * opens it, [CueStackManager][uk.me.cormack.lighting7.fx.CueStackManager] (before a GO tells anyone of
 * it) and [DbConnectionMetrics] mark it, and the press reads it back as it ends. Work the press hands to
 * another thread is not seen. With no press open, a mark does nothing.
 */
object PressClock {
    private class Open {
        var open = false
        var cueAppliedAt = 0L
        var writerTakes = 0
    }

    /** What one press did, as [end] reads it. [cueAppliedAt] is 0 when it applied no cue. */
    data class Reading(val cueAppliedAt: Long, val writerTakes: Int)

    private val current = ThreadLocal.withInitial(::Open)

    /** Opens a press on this thread, forgetting any reading left open on it. */
    fun begin() {
        current.get().apply {
            open = true
            cueAppliedAt = 0L
            writerTakes = 0
        }
    }

    /** A GO's cue is on stage: the first one in an open press stamps when. */
    fun cueApplied() {
        val press = current.get()
        if (press.open && press.cueAppliedAt == 0L) press.cueAppliedAt = System.nanoTime()
    }

    /** This thread was handed the writer connection. */
    fun writerTaken() {
        val press = current.get()
        if (press.open) press.writerTakes++
    }

    /** Closes this thread's press and says what it did; null when none was open. */
    fun end(): Reading? {
        val press = current.get()
        if (!press.open) return null
        press.open = false
        return Reading(press.cueAppliedAt, press.writerTakes)
    }
}
