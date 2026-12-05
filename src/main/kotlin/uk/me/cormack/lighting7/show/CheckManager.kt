package uk.me.cormack.lighting7.show

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uk.me.cormack.lighting7.fx.ProgrammerWriter

/** How a check's list is ordered (phone-views plan D14). */
enum class CheckOrder { BAR }

/** Why the fixture up cannot show, named on its card in place of the level (phone-views plan D20). */
enum class CheckReason { PARKED, BLIND }

/** A step's direction: along the list, or back. */
enum class CheckDirection { NEXT, LAST }

/**
 * The check as the desk holds it (phone-views plan §3). [list] is fixed when the check is first
 * started and survives an *End*, with [current], so the next start resumes where it left off.
 */
data class CheckState(
    val active: Boolean = false,
    val order: CheckOrder = CheckOrder.BAR,
    /** The patches' keys in step order. */
    val list: List<String> = emptyList(),
    /** The key that is up, or null for a check started and not yet stepped. */
    val current: String? = null,
    /** The dimmer level the fixture up is at, 0–255. */
    val level: Int = FULL,
    /** Every other fixture in the rig out while a light is up. */
    val alone: Boolean = true,
    /** The desk user who started it. */
    val startedBy: String? = null,
    /** Moves when something the reasons read changes without the state itself changing (Blind). */
    val revision: Long = 0,
) {
    companion object {
        const val FULL = 255
    }
}

/**
 * What the check writes through and reads from: the live show's rig, store and writer. Asked afresh
 * on every change, because the manager outlives a same-project reload (`ShowCarry`) and the show it
 * writes through is whichever is live.
 */
interface CheckRig {
    /** Whether [key] is still a fixture of the rig. */
    fun has(key: String): Boolean

    /** The writes that put [current] up at [level] and, with [alone], every other fixture out. */
    fun assertion(current: String, level: Int, alone: Boolean): List<ProgrammerWriter.AttributeWrite>

    /** Make the check's slots exactly [writes], in one publish. */
    fun assert(writes: List<ProgrammerWriter.AttributeWrite>)

    /** Whether the programmer is Blind. */
    val blind: Boolean
}

/**
 * Check's one light at a time (phone-views plan D10 to D19): the desk holds one check, which every
 * window sees and any phone may drive. It asserts the fixture up — Locate's values with the dimmer at
 * the check's level — and, with *Alone*, every other fixture out, all under `ProgrammerOwner.CHECK`;
 * every change makes the check's slots exactly what it now asserts in one publish, so a step never
 * shows both fixtures or neither between them.
 *
 * In memory, as the store it writes into: a desk restart or a project switch drops it, and a
 * same-project reload carries both ([ShowCarry]). It is held by nothing a phone owns, so a socket
 * closing changes nothing (D17).
 */
class CheckManager {
    /** A change the manager would not make, and why. */
    class Refused(val code: String, message: String) : Exception(message)

    private val lock = Any()
    private val _state = MutableStateFlow(CheckState())

    val state: StateFlow<CheckState> = _state.asStateFlow()

    /**
     * Start the check, or resume it: at [at] when given, else where it left off. A check with no list
     * yet builds one with [buildList] and starts at full with *Alone* on; one resumed keeps its list,
     * level and *Alone*. Refused under Blind ([CODE_BLIND]), and for an [at] not in the list.
     */
    fun start(rig: CheckRig, startedBy: String?, at: String?, buildList: () -> List<String>): CheckState = synchronized(lock) {
        if (rig.blind) throw Refused(CODE_BLIND, "Blind is on: a check would light nothing. Turn Blind off first")
        val was = _state.value
        val fresh = was.list.isEmpty()
        val list = if (fresh) buildList() else was.list.filter(rig::has)
        if (at != null && at !in list) throw Refused(CODE_NOT_IN_LIST, "'$at' is not in the check's list")
        val next = was.copy(
            active = true,
            list = list,
            current = at ?: was.current?.takeIf { it in list },
            level = if (fresh) CheckState.FULL else was.level,
            alone = if (fresh) true else was.alone,
            startedBy = startedBy,
        )
        apply(rig, next)
    }

    /**
     * Let the fixture up go and bring its neighbour up, in one publish. A key the patch has lost is
     * skipped and pruned from the list. Stops at the ends: a step past one leaves the check where it is.
     * A check not yet stepped goes to the first fixture either way.
     */
    fun step(rig: CheckRig, direction: CheckDirection): CheckState = synchronized(lock) {
        val was = requireActive()
        val list = was.list.filter { it == was.current || rig.has(it) }
        val at = was.current?.let(list::indexOf) ?: -1
        val candidates = when {
            at < 0 -> list
            direction == CheckDirection.NEXT -> list.drop(at + 1)
            else -> list.take(at).reversed()
        }
        val target = candidates.firstOrNull(rig::has)
        val pruned = list.filter { it == target || rig.has(it) }
        apply(rig, was.copy(list = pruned, current = target ?: was.current?.takeIf { it in pruned }))
    }

    /** Set the level of the fixture up, 0–255, clamped. Kept across steps; held when no check runs. */
    fun setLevel(rig: CheckRig, level: Int): CheckState = synchronized(lock) {
        apply(rig, _state.value.copy(level = level.coerceIn(0, CheckState.FULL)))
    }

    /** Turn *Alone* on or off. Held when no check runs. */
    fun setAlone(rig: CheckRig, alone: Boolean): CheckState = synchronized(lock) {
        apply(rig, _state.value.copy(alone = alone))
    }

    /**
     * End the check: every slot it holds is released in one publish, and the list and the place in it
     * are kept for the next start. A no-op when no check runs.
     */
    fun end(rig: CheckRig): CheckState = synchronized(lock) {
        val was = _state.value
        if (!was.active) return@synchronized was
        rig.assert(emptyList())
        was.copy(active = false).also { _state.value = it }
    }

    /**
     * End the check by [sweep], which takes every owner's slots, the check's with them: Clear (D18).
     * The sweep runs under the manager's lock, so no change lands between it and the end.
     */
    fun <T> endSwept(sweep: () -> T): T = synchronized(lock) {
        val swept = sweep()
        _state.value.let { if (it.active) _state.value = it.copy(active = false) }
        swept
    }

    /**
     * Assert what the running check asks for again, on a rig that has moved under it: a park or an
     * unpark, or a same-project reload's new show. A no-op when no check runs.
     */
    fun reassert(rig: CheckRig) {
        synchronized(lock) {
            val was = _state.value
            if (was.active) apply(rig, was)
        }
    }

    /** Re-send the state: something its reasons read has changed (Blind). */
    fun reasonsChanged() = synchronized(lock) {
        _state.value.let { if (it.active) _state.value = it.copy(revision = it.revision + 1) }
    }

    private fun requireActive(): CheckState =
        _state.value.takeIf { it.active } ?: throw Refused(CODE_NOT_STARTED, "No check is running: start one first")

    private fun apply(rig: CheckRig, next: CheckState): CheckState {
        if (next.active) {
            val current = next.current
            rig.assert(if (current == null || !rig.has(current)) emptyList() else rig.assertion(current, next.level, next.alone))
        }
        _state.value = next
        return next
    }

    companion object {
        const val CODE_BLIND = "CHECK_BLIND"
        const val CODE_NOT_STARTED = "CHECK_NOT_STARTED"
        const val CODE_NOT_IN_LIST = "CHECK_NOT_IN_LIST"
    }
}
