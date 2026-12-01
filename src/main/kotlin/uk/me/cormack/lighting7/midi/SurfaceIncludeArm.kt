package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A surface's **Include key** (hall-notes D9), per attached device (`displayKey`): one press arms it
 * for the next pad press the desk accepts; a second press within [DOUBLE_PRESS_MS] latches it until
 * pressed again. Armed, a pad press on that device loads the pad into the programmer (D8) rather than
 * holding it.
 *
 * Session state: never stored, cleared on a project switch and dropped when its device detaches.
 */
class SurfaceIncludeArm(private val now: () -> Long = System::currentTimeMillis) {
    enum class Mode { OFF, ARMED, LATCHED }

    private data class Arm(val mode: Mode, val armedAt: Long)

    private val arms = MutableStateFlow<Map<String, Arm>>(emptyMap())

    /** Moves on every change, for the key's LED. */
    val changes: StateFlow<*> get() = arms.asStateFlow()

    fun mode(displayKey: String): Mode = arms.value[displayKey]?.mode ?: Mode.OFF

    /** The Include key pressed on [displayKey]; answers the mode it is now in. */
    fun press(displayKey: String): Mode {
        val at = now()
        var next = Mode.OFF
        arms.update { current ->
            val was = current[displayKey]
            next = when (was?.mode) {
                null, Mode.OFF -> Mode.ARMED
                Mode.ARMED -> if (at - was.armedAt <= DOUBLE_PRESS_MS) Mode.LATCHED else Mode.OFF
                Mode.LATCHED -> Mode.OFF
            }
            if (next == Mode.OFF) current - displayKey else current + (displayKey to Arm(next, at))
        }
        return next
    }

    /** Whether a pad pressed on [displayKey] is an Include. Reads only: [spend] once the press is accepted. */
    fun isArmed(displayKey: String): Boolean = mode(displayKey) != Mode.OFF

    /** An Include press on [displayKey] was accepted: a one-shot arm is spent, a latch stays. */
    fun spend(displayKey: String) {
        arms.update { current -> if (current[displayKey]?.mode == Mode.ARMED) current - displayKey else current }
    }

    /** [displayKey]'s device detached. */
    fun clear(displayKey: String) {
        arms.update { it - displayKey }
    }

    /** Every device's arm let go: a project switch. */
    fun clearAll() {
        arms.value = emptyMap()
    }

    companion object {
        /** A second press this soon after arming latches. */
        const val DOUBLE_PRESS_MS = 400L
    }
}
