package uk.me.cormack.lighting7.show

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uk.me.cormack.lighting7.fx.ProgrammerWriter
import kotlin.math.abs

/**
 * How a check's list is ordered (phone-views plan D14): along the bars, by DMX address, a group's
 * member order, or the desk's selection when the list is built.
 */
enum class CheckOrder { BAR, ADDRESS, GROUP, SELECTION }

/**
 * Why the fixture up cannot show, named on its card in place of the level (phone-views plan D20),
 * widest first: the card names the first that applies.
 */
enum class CheckReason { VENUE_HOLD, RIG_SAFE, BLACKOUT, GRAND_MASTER, BLIND, PARKED }

/** A fixture's mark in a check (D15): OK, or none. */
enum class CheckMark { OK }

/**
 * A list the check steps along, and the fixtures its order named that Locate can bring nothing up on,
 * listed [apart] and never stepped to (D14).
 */
data class CheckListing(val list: List<String>, val apart: List<String> = emptyList())

/** A step's direction: along the list, or back. */
enum class CheckDirection { NEXT, LAST }

/**
 * The pad's nudge of the fixture up (phone-views plan D21): how far every pan and tilt unit of it moves
 * off its locate, in coarse DMX steps, a fine step being 1/256 of one.
 */
data class CheckNudge(val pan: Double, val tilt: Double)

/** One axis of the pad's unit: where Locate puts it, its range and its centre, in coarse DMX steps. */
data class CheckAxis(val locate: Double, val min: Double, val max: Double, val centre: Double)

/**
 * The unit the pad aims, the fixture's own pan and tilt, else its first head's, skipping one whose
 * position is parked: the others move by the same nudge.
 */
data class CheckPad(val pan: CheckAxis, val tilt: CheckAxis)

/**
 * The check as the desk holds it (phone-views plan §3). [list] is fixed when the check is first
 * started or its order changes, and survives an *End*, with [current] and [marks], so the next start
 * resumes where it left off.
 */
data class CheckState(
    val active: Boolean = false,
    val order: CheckOrder = CheckOrder.BAR,
    /** The group whose member order [list] is in, for [CheckOrder.GROUP]. */
    val group: String? = null,
    /** The patches' keys in step order. */
    val list: List<String> = emptyList(),
    /** The fixtures [order] named that Locate can bring nothing up on: listed, never stepped to. */
    val apart: List<String> = emptyList(),
    /** The key that is up, or null for a check started and not yet stepped. */
    val current: String? = null,
    /** The dimmer level the fixture up is at, 0–255. */
    val level: Int = FULL,
    /** Every other fixture in the rig out while a light is up. */
    val alone: Boolean = true,
    /** The desk user who started it. */
    val startedBy: String? = null,
    /**
     * The fixtures marked, kept across an *End* and a new order until *New check* ([CheckManager.reset]).
     * A key the patch has lost goes with it.
     */
    val marks: Map<String, CheckMark> = emptyMap(),
    /** The pad's nudge of [current], dropped when [current] changes or the check ends. */
    val nudge: CheckNudge? = null,
    /**
     * The unit the pad aims on [current] while the check runs, or null when it has none it can move.
     * Read when [current] changes, its locate moves or the rig moves under it, not on every send.
     */
    val pad: CheckPad? = null,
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

    /**
     * The writes that put [current] up at [level], moved by [nudge], and, with [alone], every other
     * fixture out.
     */
    fun assertion(current: String, level: Int, alone: Boolean, nudge: CheckNudge?): List<ProgrammerWriter.AttributeWrite>

    /** The unit the pad aims on [key], or null for a fixture with no pan and tilt it can move. */
    fun pad(key: String): CheckPad?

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
     * yet builds one with [buildList], in [order] or the order it last had, and starts at full with
     * *Alone* on; one resumed keeps its list, level, *Alone* and marks. An [order] given rebuilds the
     * list of a resumed check too, as [reorder] does. A list rebuilt in the order it last had, whose
     * group the rig no longer has, is built [CheckOrder.BAR] instead. Refused under Blind
     * ([CODE_BLIND]), for an [at] not in the list, and for a [group] without [CheckOrder.GROUP]
     * ([CODE_GROUP_WITHOUT_ORDER]).
     */
    fun start(
        rig: CheckRig,
        startedBy: String?,
        at: String?,
        order: CheckOrder? = null,
        group: String? = null,
        buildList: (CheckOrder, String?) -> CheckListing,
    ): CheckState = synchronized(lock) {
        if (rig.blind) throw Refused(CODE_BLIND, "Blind is on: a check would light nothing. Turn Blind off first")
        requireGroupOrder(order, group)
        val was = _state.value
        val fresh = was.list.isEmpty()
        val listed = when {
            order != null -> reordered(rig, was, order, group, buildList)
            fresh -> try {
                reordered(rig, was, was.order, was.group, buildList)
            } catch (refused: Refused) {
                if (was.order != CheckOrder.GROUP) throw refused
                reordered(rig, was, CheckOrder.BAR, null, buildList)
            }
            else -> was.copy(
                list = was.list.filter(rig::has),
                apart = was.apart.filter(rig::has),
                marks = was.marks.filterKeys(rig::has),
            )
        }
        if (at != null && at !in listed.list) throw Refused(CODE_NOT_IN_LIST, "'$at' is not in the check's list")
        val next = listed.copy(
            active = true,
            current = at ?: listed.current?.takeIf { it in listed.list },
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
    fun step(rig: CheckRig, direction: CheckDirection, mark: CheckMark? = null): CheckState = synchronized(lock) {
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
        val marks = was.marks.filterKeys(rig::has).let { kept ->
            val left = was.current
            if (mark != null && left != null && left in pruned) kept + (left to mark) else kept
        }
        val current = target ?: was.current?.takeIf { it in pruned }
        apply(rig, was.copy(list = pruned, apart = was.apart.filter(rig::has), current = current, marks = marks))
    }

    /** Bring [key] up, letting the fixture up go, in one publish. Refused for a key not in the list. */
    fun goTo(rig: CheckRig, key: String): CheckState = synchronized(lock) {
        val was = requireActive()
        val list = was.list.filter { it == key || rig.has(it) }
        if (key !in list || !rig.has(key)) throw Refused(CODE_NOT_IN_LIST, "'$key' is not in the check's list")
        apply(rig, was.copy(list = list, apart = was.apart.filter(rig::has), current = key, marks = was.marks.filterKeys(rig::has)))
    }

    /**
     * Mark [key] [mark], or clear its mark with null, without stepping. Running or ended alike: the marks
     * are the check's until *New check*. Refused for a key not in the list.
     */
    fun mark(key: String, mark: CheckMark?): CheckState = synchronized(lock) {
        val was = _state.value
        if (key !in was.list) throw Refused(CODE_NOT_IN_LIST, "'$key' is not in the check's list")
        val marks = if (mark == null) was.marks - key else was.marks + (key to mark)
        was.copy(marks = marks).also { _state.value = it }
    }

    /**
     * Rebuild the list in [order] ([group]'s member order for [CheckOrder.GROUP]), keeping the fixture up
     * where the new list has it; one it has not is let go. The marks are kept. Running or ended alike.
     */
    fun reorder(rig: CheckRig, order: CheckOrder, group: String?, buildList: (CheckOrder, String?) -> CheckListing): CheckState =
        synchronized(lock) {
            val next = reordered(rig, _state.value, order, group, buildList)
            apply(rig, next.copy(current = next.current?.takeIf { it in next.list }))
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
     * Change the settings given, in one publish: [order] rebuilds the list as [reorder] does, and [alone]
     * turns *Alone* on or off. Running or ended alike. Refused for a [group] without [CheckOrder.GROUP]
     * ([CODE_GROUP_WITHOUT_ORDER]).
     */
    fun settings(
        rig: CheckRig,
        order: CheckOrder?,
        group: String?,
        alone: Boolean?,
        buildList: (CheckOrder, String?) -> CheckListing,
    ): CheckState = synchronized(lock) {
        requireGroupOrder(order, group)
        val was = _state.value
        val listed = if (order == null) was else reordered(rig, was, order, group, buildList).let { next ->
            next.copy(current = next.current?.takeIf { it in next.list })
        }
        apply(rig, listed.copy(alone = alone ?: listed.alone))
    }

    /**
     * Move the fixture up off its locate by [nudge], kept inside the pad unit's range. Ignored unless
     * [key] is the fixture up and has a pad whose locate is [locatePan], [locateTilt], so a drag still in
     * flight from a phone that has not seen a step, or a store of the locate, lands nowhere.
     */
    fun nudge(rig: CheckRig, key: String, nudge: CheckNudge, locatePan: Double, locateTilt: Double): CheckState =
        synchronized(lock) {
            val was = _state.value
            val pad = was.pad
            if (!was.active || was.current != key || pad == null || !nudge.pan.isFinite() || !nudge.tilt.isFinite()) {
                return@synchronized was
            }
            if (abs(pad.pan.locate - locatePan) > HALF_FINE || abs(pad.tilt.locate - locateTilt) > HALF_FINE) return@synchronized was
            apply(rig, was.copy(nudge = CheckNudge(within(nudge.pan, pad.pan), within(nudge.tilt, pad.tilt))))
        }

    /**
     * The patches keyed [patchKeys] may have changed: the fixture up, if one of them, is asserted again
     * with its pad read again. Its nudge goes only if its stored locate moved, as Locate's value is then
     * where the nudge stood.
     */
    fun locateMoved(rig: CheckRig, patchKeys: Set<String>) {
        synchronized(lock) {
            val was = _state.value
            val current = was.current
            if (!was.active || current == null || current !in patchKeys) return
            val pad = rig.pad(current)
            val nudge = was.nudge?.takeIf { pad != null && was.pad != null && !locateMoved(was.pad, pad) }
                ?.let { CheckNudge(within(it.pan, pad!!.pan), within(it.tilt, pad.tilt)) }
            apply(rig, was.copy(nudge = nudge, pad = pad))
        }
    }

    private fun locateMoved(was: CheckPad, now: CheckPad): Boolean =
        abs(was.pan.locate - now.pan.locate) > HALF_FINE || abs(was.tilt.locate - now.tilt.locate) > HALF_FINE

    /**
     * End the check: every slot it holds is released in one publish, and the list and the place in it
     * are kept for the next start. A no-op when no check runs.
     */
    fun end(rig: CheckRig): CheckState = synchronized(lock) {
        val was = _state.value
        if (!was.active) return@synchronized was
        rig.assert(emptyList())
        was.copy(active = false, nudge = null, pad = null).also { _state.value = it }
    }

    /**
     * End the check by [sweep], which takes every owner's slots, the check's with them: Clear (D18).
     * The sweep runs under the manager's lock, so no change lands between it and the end.
     */
    fun <T> endSwept(sweep: () -> T): T = synchronized(lock) {
        val swept = sweep()
        _state.value.let { if (it.active) _state.value = it.copy(active = false, nudge = null, pad = null) }
        swept
    }

    /**
     * Assert what the running check asks for again, on a rig that has moved under it: a park or an
     * unpark, or a same-project reload's new show. A no-op when no check runs.
     */
    fun reassert(rig: CheckRig) {
        synchronized(lock) {
            val was = _state.value
            if (was.active) apply(rig, was, repad = true)
        }
    }

    /**
     * *New check*: end the check, and clear its list, its place and its marks, so the next start builds a
     * new list in the order this one had.
     */
    fun reset(rig: CheckRig): CheckState = synchronized(lock) {
        val was = _state.value
        if (was.active) rig.assert(emptyList())
        CheckState(order = was.order, group = was.group).also { _state.value = it }
    }

    /** Re-send the state: something its reasons read has changed (Blind). */
    fun reasonsChanged() = synchronized(lock) {
        _state.value.let { if (it.active) _state.value = it.copy(revision = it.revision + 1) }
    }

    private fun reordered(
        rig: CheckRig,
        was: CheckState,
        order: CheckOrder,
        group: String?,
        buildList: (CheckOrder, String?) -> CheckListing,
    ): CheckState {
        val groupOf = group.takeIf { order == CheckOrder.GROUP }
        val listing = buildList(order, groupOf)
        return was.copy(order = order, group = groupOf, list = listing.list, apart = listing.apart, marks = was.marks.filterKeys(rig::has))
    }

    private fun requireGroupOrder(order: CheckOrder?, group: String?) {
        if (group != null && order != CheckOrder.GROUP) {
            throw Refused(CODE_GROUP_WITHOUT_ORDER, "A group names the list only with the order GROUP")
        }
    }

    private fun requireActive(): CheckState =
        _state.value.takeIf { it.active } ?: throw Refused(CODE_NOT_STARTED, "No check is running: start one first")

    /**
     * Assert [next] and make it the state, dropping the nudge when [CheckState.current] changes. The pad is
     * read again when the fixture up changes, the check starts, or [repad] says the rig moved; otherwise
     * [next]'s is kept.
     */
    private fun apply(rig: CheckRig, next: CheckState, repad: Boolean = false): CheckState {
        val was = _state.value
        val moved = next.current != was.current
        val current = next.current
        val pad = when {
            !next.active || current == null -> null
            repad || moved || !was.active -> rig.pad(current)
            else -> next.pad
        }
        val settled = next.copy(nudge = if (moved) null else next.nudge, pad = pad)
        if (settled.active) {
            val current = settled.current
            rig.assert(
                if (current == null || !rig.has(current)) emptyList()
                else rig.assertion(current, settled.level, settled.alone, settled.nudge),
            )
        }
        _state.value = settled
        return settled
    }

    private fun within(offset: Double, axis: CheckAxis): Double =
        offset.coerceIn(axis.min - axis.locate, axis.max - axis.locate)

    companion object {
        private const val HALF_FINE = 1.0 / 512

        const val CODE_BLIND = "CHECK_BLIND"
        const val CODE_NOT_STARTED = "CHECK_NOT_STARTED"
        const val CODE_NOT_IN_LIST = "CHECK_NOT_IN_LIST"
        const val CODE_GROUP_REQUIRED = "CHECK_GROUP_REQUIRED"
        const val CODE_GROUP_UNKNOWN = "CHECK_GROUP_UNKNOWN"
        const val CODE_GROUP_WITHOUT_ORDER = "CHECK_GROUP_WITHOUT_ORDER"
    }
}
