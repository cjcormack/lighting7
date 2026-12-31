package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve

/**
 * An effect's **envelope** (effects plan §3.1, §3.5): the runtime factor of its weight that a fade
 * moves — a cue's GO and a programmer gesture (D1, D13). Never stored, never recorded.
 *
 * A function of the clock rather than a value something ticks: a fade is one immutable ramp, from
 * [from] to [to] over [durationMs] on [curve], read wherever the weight is read
 * ([FxInstance.intensityMultiplier]). So a fade needs no driver of its own and cannot be left behind
 * by one, an edit that swaps the instance ([FxEngine.updateFx]) carries the ramp by carrying the
 * object, and every change of fade is one compare-and-set on the instance ([FxInstance.updateEnvelope]).
 *
 * A [leaving] envelope belongs to an instance that is on its way out: its owner — a cue whose last
 * hold went, a programmer layer released — has let it go, and nothing but the fade holds it. It is
 * removed once it has run to 0 ([FxEngine.retireFinishedLeaving]), or at once by whatever takes its
 * owner down without a fade. [RETIRED] marks one removed that way, so a cue brought back on in the
 * same instant cannot reclaim an instance the engine has already let go of.
 */
class FxEnvelope private constructor(
    val from: Double,
    val to: Double,
    val startMs: Long,
    val durationMs: Long,
    val curve: EasingCurve,
    val leaving: Boolean,
    /** While the GO that brings the effect on from nothing is under way, when that ends; else 0. */
    val arrivingUntilMs: Long = 0,
) {
    /** True when this envelope reads [to] at every instant — no ramp is running. */
    val isConstant: Boolean get() = durationMs <= 0 || from == to

    /** The level at [nowMs], in `[0, 1]`. */
    fun at(nowMs: Long): Double {
        if (isConstant) return to
        val progress = ((nowMs - startMs).toDouble() / durationMs).coerceIn(0.0, 1.0)
        return (from + (to - from) * curve.apply(progress)).coerceIn(0.0, 1.0)
    }

    /** True once the ramp has run its course. */
    fun finished(nowMs: Long): Boolean = isConstant || nowMs - startMs >= durationMs

    /** A leaving envelope that has reached 0: the instance can go. */
    fun spentAt(nowMs: Long): Boolean = leaving && to <= 0.0 && finished(nowMs)

    /** Not yet started: at nothing until [startMs]. */
    fun waiting(nowMs: Long): Boolean = !leaving && !isConstant && from <= 0.0 && nowMs < startMs

    /** Whether the effect was on before the GO under way at [nowMs] began. */
    fun wasOn(nowMs: Long): Boolean = leaving || (nowMs >= arrivingUntilMs && (from > 0.0 || finished(nowMs)))

    /** This, brought on from nothing by a GO that ends at [untilMs]. */
    fun arriving(untilMs: Long): FxEnvelope = FxEnvelope(from, to, startMs, durationMs, curve, leaving, untilMs)

    override fun toString(): String =
        if (this === RETIRED) "FxEnvelope(RETIRED)"
        else "FxEnvelope($from→$to over ${durationMs}ms, ${curve.name}${if (leaving) ", leaving" else ""})"

    companion object {
        /** Full, the envelope every instance starts at. */
        val FULL: FxEnvelope = constant(1.0)

        /** The mark of an instance taken out of the engine as leaving; never reclaimed. */
        val RETIRED: FxEnvelope = FxEnvelope(0.0, 0.0, 0, 0, EasingCurve.LINEAR, leaving = true)

        /** A level that does not move. */
        fun constant(level: Double, leaving: Boolean = false): FxEnvelope {
            val l = level.coerceIn(0.0, 1.0)
            return FxEnvelope(l, l, 0, 0, EasingCurve.LINEAR, leaving)
        }

        /** From [from] to [to] over [durationMs] on [curve], starting at [nowMs]; a 0 ms fade lands on [to]. */
        fun ramp(
            from: Double,
            to: Double,
            durationMs: Long,
            curve: EasingCurve,
            nowMs: Long = System.currentTimeMillis(),
            leaving: Boolean = false,
        ): FxEnvelope =
            if (durationMs <= 0) constant(to, leaving)
            else FxEnvelope(from.coerceIn(0.0, 1.0), to.coerceIn(0.0, 1.0), nowMs, durationMs, curve, leaving)

        /** From [from] to [to] as [slot] times it after a GO at [goMs], at [from] until it starts; one that ends with the GO lands on [to]. */
        internal fun ramp(from: Double, to: Double, slot: TransitionPlan.Slot, goMs: Long, leaving: Boolean = false): FxEnvelope =
            if (slot.endMs <= 0) constant(to, leaving)
            else ramp(from, to, slot.timeMs.coerceAtLeast(1), slot.curve, goMs + slot.startMs, leaving)
    }
}
