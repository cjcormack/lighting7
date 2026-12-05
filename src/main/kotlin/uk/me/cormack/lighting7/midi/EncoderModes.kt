package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * What the surface keeps per continuous control to read an absolute encoder as steps
 * (busk-surface-mcp plan D15, D16): each control's last position, and which encoders are in **fine**.
 *
 * The X-Touch's encoders send where they are, 0–127, not a step. A relative function — a tempo nudge,
 * cue scroll — reads the change since the last move ([Moved.delta]); the first move after a start has
 * none. A ring the desk sets moves the device's own count, so [shown] puts the last position there.
 *
 * Fine is per encoder, toggled by its push ([Does.Fine]). In fine each step moves a fine position a
 * [FINE_STEPS]th of a coarse step, from where the encoder stood when fine went on, and the function
 * reads that position ([Moved.fine]) instead of the raw one. While an encoder is in fine its ring is
 * not echoed (the publisher leaves it), so the device's count and [last] stay one.
 *
 * Runtime only; a device that goes away loses its modes.
 */
class EncoderModes {
    data class Key(val displayKey: String, val controlId: String)

    /** One move read: the steps since the last ([delta], null for the first) and, in fine, the fine position. */
    data class Moved(val delta: Int?, val fine: Double?)

    private val last = ConcurrentHashMap<Key, Int>()

    // The fine position per encoder in fine; NaN until anchored by a position.
    private val fine = ConcurrentHashMap<Key, Double>()

    private val revision = MutableStateFlow(0L)

    /** Moves when an encoder goes into or out of fine: its push LED and its ring re-read. */
    val changes: StateFlow<Long> get() = revision

    fun isFine(key: Key): Boolean = fine.containsKey(key)

    /** Put [key] into fine or take it out; answers whether it changed. */
    fun setFine(key: Key, on: Boolean): Boolean {
        val changed = if (on) fine.putIfAbsent(key, last[key]?.toDouble() ?: Double.NaN) == null else fine.remove(key) != null
        if (changed) revision.update { it + 1 }
        return changed
    }

    /** Toggle [key]'s fine; answers whether it is on now. */
    fun toggleFine(key: Key): Boolean = (!isFine(key)).also { setFine(key, it) }

    /** One move of [key] to [value]. */
    fun move(key: Key, value: Int): Moved {
        val previous = last.put(key, value)
        val delta = previous?.let { value - it }
        val anchored = fine[key] ?: return Moved(delta, null)
        val from = if (anchored.isNaN()) (previous ?: value).toDouble() else anchored
        val next = (from + (delta ?: 0) / FINE_STEPS).coerceIn(0.0, 127.0)
        fine[key] = next
        return Moved(delta, next)
    }

    /** The device was shown [value]: its next move counts from there. */
    fun shown(key: Key, value: Int) {
        last[key] = value
    }

    fun releaseDevice(displayKey: String) {
        last.keys.removeIf { it.displayKey == displayKey }
        if (fine.keys.removeIf { it.displayKey == displayKey }) revision.update { it + 1 }
    }

    fun clearAll() {
        last.clear()
        if (fine.isNotEmpty()) {
            fine.clear()
            revision.update { it + 1 }
        }
    }

    companion object {
        /** How many fine steps make one coarse step: on an 8-bit level, half a DMX step a detent. */
        const val FINE_STEPS = 4.0
    }
}

/**
 * The surface's fade times (busk-surface-mcp plan D17): the fade **in** a cue the surface records is
 * given, and the fade **out** a surface Clear or Release takes when its binding names none. Set by
 * the *Fade in* and *Fade out* encoders ([Does.FadeTime]). Desk-wide and runtime only.
 */
class SurfaceFadeTimes {
    data class Times(val fadeIn: Double = 0.0, val fadeOut: Double = 0.0)

    private val _times = MutableStateFlow(Times())
    val times: StateFlow<Times> get() = _times

    fun of(kind: FadeKind): Double = when (kind) {
        FadeKind.IN -> _times.value.fadeIn
        FadeKind.OUT -> _times.value.fadeOut
    }

    /** Set [kind] to [seconds], rounded to a tenth and held within the programmer's fade range; answers what it holds. */
    fun set(kind: FadeKind, seconds: Double): Double {
        val held = (Math.round(seconds.coerceIn(0.0, MAX_SECONDS) * 10) / 10.0)
        _times.update { if (kind == FadeKind.IN) it.copy(fadeIn = held) else it.copy(fadeOut = held) }
        return held
    }

    companion object {
        val MAX_SECONDS: Double get() = uk.me.cormack.lighting7.routes.MAX_PROGRAMMER_FADE_SECONDS
    }
}
