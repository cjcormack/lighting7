package uk.me.cormack.lighting7.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.DaoInstall
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds

/**
 * Whether a show is on at this desk, which is what makes another desk's changes wait
 * (`docs/sync-engineering.md` §"Changes that wait"). It is on from the first cue stack that starts until
 * someone presses Stop on the show, or [QUIET_LIMIT] passes with no stack running. Stop ends it even if a
 * stack started outside the show still runs.
 *
 * Saved in `installs.show_on`, so a restart keeps it and the quiet time starts again. The save is made off
 * the caller's thread, which may be a GO's.
 */
class ShowOn(private val state: State) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val saves = LatestWinsWriter<Unit, Boolean>(scope) { _, value ->
        transaction(state.database) { DaoInstall.all().firstOrNull()?.showOn = value }
    }

    /** Told when the show ends, from whichever thread ended it and outside this object's lock; it must not block. */
    @Volatile var onEnded: (() -> Unit)? = null

    /** A monotonic clock in nanoseconds, which a test steps. */
    @Volatile internal var nanoClock: () -> Long = System::nanoTime

    private var on = false
    private var lastRunning = 0L
    private var watch: Job? = null

    /** Take up what the desk saved before it restarted. */
    fun restore() {
        if (transaction(state.database) { DaoInstall.all().firstOrNull()?.showOn == true }) turnOn(save = false)
    }

    /** A cue stack that was not running has started. */
    fun stackStarted() = turnOn(save = true)

    /** A cue stack has stopped: the quiet time counts from the last of these. */
    @Synchronized
    fun stackStopped() {
        lastRunning = nanoClock()
    }

    /** Someone pressed Stop on the show. */
    fun stopPressed() {
        val ended = synchronized(this) { on.also { if (it) turnOff() } }
        if (ended) onEnded?.invoke()
    }

    fun isOn(): Boolean {
        var ended = false
        val result = synchronized(this) {
            if (!on) return false
            val now = nanoClock()
            when {
                stackRunning() -> lastRunning = now
                (now - lastRunning).nanoseconds >= QUIET_LIMIT -> {
                    turnOff()
                    ended = true
                }
            }
            on
        }
        if (ended) onEnded?.invoke()
        return result
    }

    private fun stackRunning(): Boolean = state.showOrNull?.cueStackManager?.getActiveStackIds()?.isNotEmpty() == true

    @Synchronized
    private fun turnOn(save: Boolean) {
        lastRunning = nanoClock()
        if (on) return
        on = true
        if (save) saves.submit(Unit, true)
        // Ends the show on time though nothing asks, so that a restart after it does not bring it back.
        watch = scope.launch {
            while (isActive) {
                delay(WATCH_INTERVAL)
                isOn()
            }
        }
    }

    private fun turnOff() {
        on = false
        saves.submit(Unit, false)
        watch?.cancel()
        watch = null
    }

    /** Write a pending save now. */
    internal fun flush() = saves.flush()

    /** Write a pending save and stop watching. */
    fun close() {
        saves.close()
        scope.cancel()
    }

    companion object {
        /** How long the desk may go with no stack running before the show is over. */
        val QUIET_LIMIT: Duration = 30.minutes

        private val WATCH_INTERVAL: Duration = 1.minutes
    }
}
