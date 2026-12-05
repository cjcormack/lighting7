package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.FxPhase
import uk.me.cormack.lighting7.fx.FxSpeed
import uk.me.cormack.lighting7.fx.SpeedCount
import uk.me.cormack.lighting7.fx.TargetCoverage
import uk.me.cormack.lighting7.fx.TimingSource
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.Timing
import uk.me.cormack.lighting7.routes.FxUpdateOutcome
import uk.me.cormack.lighting7.routes.UpdateFxRequest
import uk.me.cormack.lighting7.routes.applyFxUpdate
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.state.BuskRigOrder
import uk.me.cormack.lighting7.state.State
import java.lang.ref.WeakReference
import kotlin.math.abs

/** What an *FX speed* control's ring shows: the feedback publisher's half of [SelectionFxSpeed]. */
interface FxSpeedRing {
    /** Stamped when a ring should be re-fed though no FX moved — a turn refused as stale. */
    val shown: StateFlow<Long>

    /** The lead FX's Speed in its own count ([FxSpeed.speedOf]), or null when no Local FX paints [on]'s heads. */
    fun leadSpeed(on: Subject = Subject.Selection): Double?

    /** The lead FX's Amount, or null when no Local FX paints [on]'s heads. */
    fun leadAmount(on: Subject = Subject.Selection): Double? = null
}

/**
 * The surface's **FX speed** (fx-speed plan D13): a control bound to [Does.FxSpeed] moves the Speed
 * of every Local FX ([FxInstance.isLocalFx]) painting a head of its subject — the desk selection, a
 * group or a fixture. Each FX moves whole ([applyFxUpdate] with no targets), so one partly inside
 * the subject changes on every head it paints. A layer's, a cue's or a Look's FX is not Local and is
 * left alone, and so is one at its own pace (`ownPace`), which has no Speed.
 *
 * Each FX moves in its own count (beats-everywhere plan D8, [SpeedCount]): a chase counting by step
 * by its step, one counting by head by its head, any other by its whole cycle — the cycle it stores,
 * written back with its unit and its timing. An **encoder** moves each one's stored cycle a quarter of
 * an octave a detent ([FxSpeed.stepSpeed], each sticking at its own powers of two), read as the change
 * from where its ring shows the **lead FX**: the one painting the subject's first head in rig order,
 * the lowest Local rank where two do. A **fader** sets every one to its position in its own count
 * ([FxSpeed.faderCycle]): mid-travel is one beat a step on a chase and four beats a cycle on a wave,
 * picked up by soft takeover at the lead's position in its count. Each writes a cycle of whole ticks
 * (D1), and the engine keeps each FX's elapsed cycles across the change (D6).
 */
class SelectionFxSpeed(private val state: State) : FxSpeedRing {
    private val logger = LoggerFactory.getLogger(SelectionFxSpeed::class.java)

    private var stamp = 0L
    private val _shown = MutableStateFlow(0L)
    override val shown: StateFlow<Long> = _shown.asStateFlow()

    /**
     * The rig order read once per show, and again after a rig or patch change, so a ring re-fed on
     * every FX change costs no database read, however many subjects are bound.
     */
    private class RigOrderOnce(val show: WeakReference<Show>, val order: BuskRigOrder)

    @Volatile
    private var rigOrder: RigOrderOnce? = null

    /** The show whose fixtures [rigListener] is registered on. */
    private var listening: WeakReference<Show>? = null

    private val rigListener = object : FixturesChangeListener {
        override fun buskRigChanged() { rigOrder = null }
        override fun patchListChanged() { rigOrder = null }
        override fun fixturesChanged() { rigOrder = null }
    }

    /** The targets an FX speed control on [on] reaches: the desk selection now, or the one group or fixture. */
    private fun targetsOf(on: Subject): List<CueTargetDto> = on.targets { state.deskSelection.state.value.targets }

    @Synchronized
    override fun leadSpeed(on: Subject): Double? {
        val targets = targetsOf(on)
        if (targets.isEmpty()) return null
        val painting = painting(targets)
        return lead(targets, painting)?.let { speedOf(it) }
    }

    @Synchronized
    override fun leadAmount(on: Subject): Double? {
        val targets = targetsOf(on)
        if (targets.isEmpty()) return null
        return lead(targets, painting(targets, withSpeed = false))?.dynamics?.amount
    }

    /**
     * *FX size* (busk-surface-mcp plan D17): set the Amount of every Local FX painting a head of [on] to
     * [amount], 0–1, an FX at its own pace included. Answers how many FX moved, or null when none paints them.
     */
    @Synchronized
    fun setAmount(amount: Double, on: Subject = Subject.Selection): Int? {
        val targets = targetsOf(on)
        if (targets.isEmpty()) return null
        val painting = painting(targets, withSpeed = false)
        if (painting.isEmpty()) return null
        val next = amount.coerceIn(0.0, 1.0)
        var moved = 0
        for (fx in painting.keys) {
            if (abs(fx.dynamics.amount - next) < 1e-9) continue
            when (val outcome = applyFxUpdate(state, fx.id, UpdateFxRequest(amount = next))) {
                is FxUpdateOutcome.Refused -> logger.debug("Surface FX size refused on {}: {}", fx.id, outcome.message)
                is FxUpdateOutcome.Conflict -> logger.debug("Surface FX size refused on {}: {}", fx.id, outcome.message)
                else -> moved++
            }
        }
        return moved
    }

    /** One move of a control on [on] at [value7Bit]; [encoder] says whether it is an encoder's turn or a fader's. */
    @Synchronized
    fun turn(value7Bit: UByte, encoder: Boolean, on: Subject = Subject.Selection) {
        val targets = targetsOf(on)
        if (targets.isEmpty()) {
            logger.debug("Surface FX speed dropped: nothing to move on {}", on)
            return
        }
        val painting = painting(targets)
        if (painting.isEmpty()) {
            logger.debug("Surface FX speed dropped: no Local FX paints {}", on)
            return
        }
        val cycles: Map<FxInstance, Double> = if (encoder) {
            val lead = lead(targets, painting) ?: return
            // A turn far from where the ring was shown is the jump rule's to refuse ([JumpPolicy]).
            val delta = value7Bit.toInt() - FxSpeed.ringPosition(speedOf(lead))
            if (delta == 0) return
            painting.keys.associateWith { FxSpeed.stepCycle(it.timing.cycle, delta, isWallClock(it), countOf(it)) }
        } else {
            painting.keys.associateWith { FxSpeed.faderCycle(value7Bit.toInt(), isWallClock(it), countOf(it)) }
        }
        for ((fx, cycle) in cycles) {
            if (sameCycle(fx.timing.cycle, cycle, isWallClock(fx))) continue
            val request = UpdateFxRequest(cycle = cycle, cycleUnit = fx.timing.cycleUnit?.name)
            when (val outcome = applyFxUpdate(state, fx.id, request)) {
                is FxUpdateOutcome.Refused -> logger.debug("Surface FX speed refused on {}: {}", fx.id, outcome.message)
                is FxUpdateOutcome.Conflict -> logger.debug("Surface FX speed refused on {}: {}", fx.id, outcome.message)
                else -> {}
            }
        }
        // A lead that did not land where the device counted — held at an end of its range, rounded to whole
        // ticks, or refused — leaves the device off its ring; re-show it, or the next detent counts double.
        if (encoder && leadSpeed(on)?.let(FxSpeed::ringPosition) != value7Bit.toInt()) _shown.value = ++stamp
    }

    /** Every Local FX with a Speed (any, without [withSpeed]) that paints a head of [targets], with the keys it paints. */
    private fun painting(targets: List<CueTargetDto>, withSpeed: Boolean = true): Map<FxInstance, Set<String>> {
        val show = state.show
        val engine = show.fxEngine
        val coverage = coverage(show)
        val selected = coverage.expand(targets).toSet()
        val selectedParents = selected.mapNotNullTo(HashSet()) { coverage.parentOf(it)?.key }
        val out = LinkedHashMap<FxInstance, Set<String>>()
        for (fx in engine.getActiveFx()) {
            if (!fx.isLocalFx || (withSpeed && ownPace(show, fx))) continue
            val keys = engine.paintedHeads(fx).mapTo(LinkedHashSet()) { it.key }
            val paints = keys.any { key -> key in selectedParents || coverage.covers(selected, fixture(key)) }
            if (paints) out[fx] = keys
        }
        return out
    }

    /** The Local FX painting the first head of [targets] in rig order, the lowest Local rank where two do. */
    private fun lead(targets: List<CueTargetDto>, painting: Map<FxInstance, Set<String>>): FxInstance? {
        if (painting.isEmpty()) return null
        val show = state.show
        val coverage = coverage(show)
        val heads = coverage.expand(targets).distinct()
        val ordered = rigOrderFor(show)?.sort(heads) ?: heads
        val byRank = painting.entries.sortedWith(compareBy({ it.key.priority }, { it.key.id }))
        for (head in ordered) {
            val parent = coverage.parentOf(head)?.key
            byRank.firstOrNull { (_, keys) ->
                head.key in keys || (parent != null && parent in keys) ||
                    keys.any { coverage.parentOf(fixture(it))?.key == head.key }
            }?.let { return it.key }
        }
        return byRank.first().key
    }

    private fun rigOrderFor(show: Show): BuskRigOrder? {
        val held = rigOrder
        if (held != null && held.show.get() === show) return held.order
        if (listening?.get() !== show) {
            listening?.get()?.fixtures?.unregisterListener(rigListener)
            show.fixtures.registerListener(rigListener)
            listening = WeakReference(show)
        }
        // A failed read (the show mid-load) is not kept: the next asks again.
        val order = state.buskRigOrder() ?: return null
        rigOrder = RigOrderOnce(WeakReference(show), order)
        return order
    }

    private fun coverage(show: Show) = TargetCoverage { show.fixtures }

    private fun ownPace(show: Show, fx: FxInstance): Boolean =
        show.fxRegistry.getRegistration(fx.fxTypeId)?.ownPace == true

    private fun isWallClock(fx: FxInstance) = fx.registrationTimingSource == TimingSource.WALL_CLOCK

    /** What [fx]'s stored cycle counts: a step where it runs per step, a head under *Count by: Head*, else the whole cycle. */
    private fun countOf(fx: FxInstance): SpeedCount = when {
        fx.runsPerStep -> SpeedCount.STEP
        fx.dynamics.timing == Timing.HEAD -> SpeedCount.HEAD
        else -> SpeedCount.CYCLE
    }

    private fun speedOf(fx: FxInstance) = FxSpeed.runningSpeed(fx.timing.cycle, isWallClock(fx), countOf(fx))

    private fun sameCycle(current: Double, next: Double, wallClock: Boolean): Boolean =
        if (wallClock) abs(current - next) < 1e-9 else FxPhase.beatCycleTicks(current) == FxPhase.beatCycleTicks(next)

    private fun fixture(key: String) = CueTargetDto(TargetRef.Fixture.TYPE, key)
}
