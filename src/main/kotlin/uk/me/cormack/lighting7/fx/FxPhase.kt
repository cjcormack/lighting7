package uk.me.cormack.lighting7.fx

import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.round
import uk.me.cormack.lighting7.models.Timing

/**
 * An FX member's phase as a pure function of one reading of its clock, its dynamics and its N-shot
 * anchor: what [FxInstance]'s phase functions answer on every pass, and what [FxSampler] answers for
 * a moment the stage has not reached. The instance keeps its own writes — its anchor,
 * [FxInstance.lastPhase] — outside these, and hears an N-shot member's runs through [RunsTally].
 */
internal object FxPhase {
    /**
     * A beat FX's member phase at master tick [ticks], or NaN while the member holds ([FxInstance.isHolding]).
     * [anchorTick] is where the FX's count began, read only when [countsFromAnchor]; [originTick] is its
     * master's ([MasterClock.ClockTick.originTick]), which a Resync moves ([countedFrom]).
     * Integer arithmetic, as [MasterClock.phaseForDivision] is, and counted from the same origin tick.
     */
    fun beatPhaseAt(
        ticks: Long,
        anchorTick: Long,
        division: Double,
        groupSize: Int,
        dynamics: FxDynamics,
        distributionOffset: Double,
        tally: RunsTally? = null,
        shift: CycleShift? = null,
        originTick: Long = ORIGIN_TICK,
    ): Double {
        val ticksPerCycle = beatCycleTicks(division)
        if (ticksPerCycle <= 0) return 0.0
        return beatClock(ticks, anchorTick, originTick, ticksPerCycle, dynamics, shift) { cycles, basePhase ->
            shape(
                cycles = cycles,
                basePhase = basePhase,
                dynamics = dynamics,
                distributionOffset = distributionOffset,
                groupSize = groupSize,
                tally = tally,
            )
        }
    }

    /** [beatPhaseAt]'s wall-clock twin, over [scaledMs] of the FX's scaled clock and its anchor [anchorMs]. */
    fun wallClockPhaseAt(
        scaledMs: Double,
        anchorMs: Double,
        division: Double,
        groupSize: Int,
        dynamics: FxDynamics,
        distributionOffset: Double,
        tally: RunsTally? = null,
    ): Double {
        val cycleDurationMs = wallClockCycleMs(division)
        if (cycleDurationMs <= 0.0) return 0.0
        val elapsed = elapsed(scaledMs, anchorMs, dynamics)
        return shape(
            cycles = floor(elapsed / cycleDurationMs).toLong(),
            basePhase = (elapsed % cycleDurationMs) / cycleDurationMs,
            dynamics = dynamics,
            distributionOffset = distributionOffset,
            groupSize = groupSize,
            tally = tally,
        )
    }

    /**
     * A beat FX member's own clock at master tick [ticks], in cycles — the FX's, less the member's
     * offset, plus its Phase: the clock [beatPhaseAt] counts Bounce on (Runs counts it less Phase), so
     * the member's own cycle begins each time this crosses a whole number — under a triangle Order
     * (Ping-pong) the sweep's turnarounds fall elsewhere. 0 where the cycle is empty.
     */
    fun beatOwnCyclesAt(
        ticks: Long,
        anchorTick: Long,
        division: Double,
        dynamics: FxDynamics,
        distributionOffset: Double,
        shift: CycleShift? = null,
        originTick: Long = ORIGIN_TICK,
    ): Double {
        val ticksPerCycle = beatCycleTicks(division)
        if (ticksPerCycle <= 0) return 0.0
        return beatClock(ticks, anchorTick, originTick, ticksPerCycle, dynamics, shift) { cycles, basePhase ->
            own(cycles, basePhase, distributionOffset) + dynamics.phaseOffset
        }
    }

    /**
     * A beat FX's whole cycles and the phase of the current one at [ticks], handed to [use]: integer
     * arithmetic with no [shift], as [MasterClock.phaseForDivision] is, so an FX never sped up
     * agrees with it. A shift made before the master's last Resync is let go. Inline, so the
     * per-member pass allocates nothing.
     */
    private inline fun beatClock(
        ticks: Long,
        anchorTick: Long,
        originTick: Long,
        ticksPerCycle: Long,
        dynamics: FxDynamics,
        shift: CycleShift?,
        use: (cycles: Long, basePhase: Double) -> Double,
    ): Double {
        val elapsed = elapsed(ticks, anchorTick, originTick, dynamics)
        val offset = shift.offsetAt(ticks, originTick)
        if (offset == 0.0) return use(elapsed / ticksPerCycle, (elapsed % ticksPerCycle).toDouble() / ticksPerCycle)
        val shifted = elapsed + offset
        val cycles = floor(shifted / ticksPerCycle)
        return use(cycles.toLong(), (shifted - cycles * ticksPerCycle) / ticksPerCycle)
    }

    /**
     * Whether a beat cycle of [division] beats is a power of two of a beat (a snapped Speed, D1), the
     * cycles a forever FX glides back onto its master's grid at (D6). Within a millionth, as the
     * editor writes whole ticks; ⅛ beat is three.
     */
    fun isSnappedCycle(division: Double): Boolean {
        if (division <= 0.0 || !division.isFinite()) return false
        val exponent = log2(division)
        return kotlin.math.abs(exponent - round(exponent)) < 1e-6
    }

    /**
     * Where [elapsed] of a cycle [from] long lands on one [to] long when steps are added or removed and
     * each lasts as long as it did (beat-timing plan D11): the same whole cycles, and the same distance
     * into the cycle, wrapped where the cycle got shorter. So the step boundaries stay where they were
     * — on the master's beats for a chase on whole beats — the FX stays on the step it was on, and its
     * runs and Bounce count no cycle twice.
     */
    fun keepSteps(elapsed: Double, from: Double, to: Double): Double {
        val cycles = floor(elapsed / from)
        val into = elapsed - cycles * from
        return cycles * to + (into - floor(into / to) * to)
    }

    /** The cycles a glide aligns to (D6): two under Bounce, so its forward cycles start on an unmoved one's. */
    fun glideGridCycles(direction: FxDirection): Int = if (direction == FxDirection.BOUNCE) 2 else 1

    /** [beatOwnCyclesAt]'s wall-clock twin. */
    fun wallClockOwnCyclesAt(scaledMs: Double, anchorMs: Double, division: Double, dynamics: FxDynamics, distributionOffset: Double): Double {
        val cycleDurationMs = wallClockCycleMs(division)
        if (cycleDurationMs <= 0.0) return 0.0
        val elapsed = elapsed(scaledMs, anchorMs, dynamics)
        val basePhase = (elapsed % cycleDurationMs) / cycleDurationMs
        return own(floor(elapsed / cycleDurationMs).toLong(), basePhase, distributionOffset) + dynamics.phaseOffset
    }

    /**
     * Whether [dynamics] counts from the instance's anchor (an N-shot, or a start other than
     * [FxStart.FREE]) rather than its clock's origin ([ORIGIN_TICK]).
     */
    fun countsFromAnchor(dynamics: FxDynamics): Boolean = dynamics.runs != null || dynamics.start.anchored

    /**
     * Ticks since the anchor, or since [originTick] where a Resync put it later, held at 0 before a
     * `NEXT_` start's boundary; a free forever FX's [freeElapsed].
     */
    private fun elapsed(ticks: Long, anchorTick: Long, originTick: Long, dynamics: FxDynamics): Long =
        if (countsFromAnchor(dynamics)) anchoredElapsed(ticks, anchorTick, originTick) else freeElapsed(ticks, originTick)

    /**
     * The master tick a free beat FX counts from, and every beat grid starts on, until a Resync moves
     * it ([MasterClock.originTick]): the clock's first, where its first beat event fires ([MasterClock]
     * numbers ticks from 1). So an FX's phase 0 and its master's beat lamp are one tick, on a follower
     * too ([SpeedMasterBank]'s mapping keeps the 1).
     */
    const val ORIGIN_TICK = 1L

    /** A free beat FX's elapsed ticks at master tick [ticks]: since [originTick], 0 before it. */
    fun freeElapsed(ticks: Long, originTick: Long = ORIGIN_TICK): Long = (ticks - originTick).coerceAtLeast(0L)

    /** An anchored beat FX's elapsed ticks: since [countedFrom], 0 before. */
    fun anchoredElapsed(ticks: Long, anchorTick: Long, originTick: Long = ORIGIN_TICK): Long =
        (ticks - countedFrom(anchorTick, originTick)).coerceAtLeast(0L)

    /**
     * The tick an anchored beat FX counts from: its anchor, or its master's origin where a Resync put
     * that later. An unmoved origin never counts, so an FX anchored before the clock's first tick keeps it.
     */
    fun countedFrom(anchorTick: Long, originTick: Long): Long =
        if (originTick != ORIGIN_TICK && originTick > anchorTick) originTick else anchorTick

    private fun elapsed(scaledMs: Double, anchorMs: Double, dynamics: FxDynamics): Double =
        if (countsFromAnchor(dynamics)) (scaledMs - anchorMs).coerceAtLeast(0.0) else scaledMs

    /** The member's own clock, in cycles: the FX's, less this member's offset. */
    private fun own(cycles: Long, basePhase: Double, distributionOffset: Double): Double = cycles + basePhase - distributionOffset

    /**
     * A beat cycle of [division] beats in master ticks; at or below 0 the phase is always 0. A cycle of
     * whole ticks lands on them, though `n / 24 × slots` is not exact in binary (fx-speed plan D1), so a
     * step-timed FX runs the Speed its chip says; anything shorter of a tick than [TICK_EPSILON] is truncated.
     */
    fun beatCycleTicks(division: Double): Long = (MasterClock.TICKS_PER_BEAT * division + TICK_EPSILON).toLong()

    /** How far below a whole tick a cycle may fall and still be that tick: far above a double's error, far below a tick. */
    private const val TICK_EPSILON = 1e-6

    /** A wall-clock cycle of [division] seconds in milliseconds; at or below 0 the phase is always 0. */
    fun wallClockCycleMs(division: Double): Double = division * 1000.0

    /**
     * The cycle length a member pass runs on: [division], scaled for a step-timed (*One cycle for: Each head*)
     * effect by the number of distinct slots after the spread's shape (effects plan §3.3), so it is
     * the time per step rather than the whole cycle, and a chase over Segments or Parts has no empty steps.
     * Never where [perStep] ([CycleUnit.perStep]), whose cycle already says how long a step is
     * (beat-timing plan D12).
     */
    fun memberDivision(division: Double, dynamics: FxDynamics, groupSize: Int, perStep: Boolean = false): Double =
        if (dynamics.timing == Timing.HEAD && !perStep && groupSize > 1) {
            division * dynamics.distinctSlots(groupSize)
        } else {
            division
        }

    /**
     * The member-phase shaping shared by the beat and wall-clock forms, which differ only in where
     * the clock comes from: [cycles] whole cycles and [basePhase] of the current one.
     *
     * In order (effects plan §3.3): the distribution's own shaping and offset — the offset already
     * shaped by Spread, Wings, Segments and Parts (steps 2–5, in [DistributionPlan]); then N-shot
     * (D9), whose member runs while its own clock — the effect's less its offset — is in `[0, N)`,
     * holding underneath before and after (NaN); then direction (D5, step 6), Bounce counting
     * cycles on that same own clock.
     */
    private fun shape(
        cycles: Long,
        basePhase: Double,
        dynamics: FxDynamics,
        distributionOffset: Double,
        groupSize: Int,
        tally: RunsTally?,
    ): Double {
        // PING_PONG: apply triangle wave remap to the base clock phase so that
        // ALL effects (not just static ones) sweep forward then backward.
        // Scale to [0, (N-1)/N] to match the NORMAL offset range and avoid
        // wrapping artifacts at the turnaround points. N is the Order's own slot count, never the
        // spread's shape: Spread, Wings, Segments and Parts set the members' offsets, as under every
        // other Order, and leave the sweep alone (effects plan §3.3) — so the sweep is never scaled
        // to nothing, and an effect that names no shape bounces bit for bit as before (P6).
        var shaped = basePhase
        if (dynamics.order.usesTrianglePhase && groupSize > 1) {
            val slots = dynamics.order.distinctSlots(groupSize)
            val tri = if (shaped < 0.5) shaped * 2.0 else 2.0 * (1.0 - shaped)
            shaped = tri * (slots - 1.0) / slots
        }

        // Subtract distribution offset so that higher-offset members are *behind*
        // in the cycle, making the visual sweep flow in the natural direction
        // (element 0 → element N for NORMAL, etc.).
        val phase = ((shaped + dynamics.phaseOffset - distributionOffset) % 1.0 + 1.0) % 1.0

        val own = own(cycles, basePhase, distributionOffset)
        dynamics.runs?.let { runs ->
            tally?.note(pending = own < runs)
            if (own < 0.0 || own >= runs) return Double.NaN
        }
        val ownCycle = floor(own + dynamics.phaseOffset).toLong()
        return dynamics.direction.apply(phase, ownCycle)
    }
}

/**
 * A beat FX's runtime offset onto its master's ticks (fx-speed plan D6), in ticks: what keeps its
 * elapsed cycles, whole and fraction, across a change of cycle. Never stored, so a re-GO or a reload
 * starts on the grid.
 *
 * With a glide it moves, over [glideTicks] from [glideFromTick] (one cycle), to the nearest multiple
 * of [gridTicks], where its phase is an unmoved FX's. It never runs backwards: the grid is at most two
 * cycles, so it moves at most one cycle in one.
 */
internal data class CycleShift(
    val ticks: Double,
    val glideFromTick: Long = NO_GLIDE,
    val glideTicks: Long = 0,
    val gridTicks: Long = 0,
    /** Its master's origin when it was made: a Resync since has restarted the count it kept. */
    val originTick: Long = FxPhase.ORIGIN_TICK,
) {
    /** The offset at master tick [tick]. */
    fun at(tick: Long): Double {
        if (glideFromTick == NO_GLIDE || glideTicks <= 0 || gridTicks <= 0) return ticks
        val target = round(ticks / gridTicks) * gridTicks
        val progress = ((tick - glideFromTick).toDouble() / glideTicks).coerceIn(0.0, 1.0)
        return ticks + (target - ticks) * progress
    }

    companion object {
        const val NO_GLIDE: Long = Long.MIN_VALUE

        /**
         * The shift that keeps [elapsed] ticks, run with [from] on a cycle of [fromTicksPerCycle] ticks, on
         * the step it was in on a cycle of [toTicksPerCycle] whose steps are as long ([FxPhase.keepSteps]),
         * at master tick [tick]. It never glides: a glide would carry the step boundaries off the beat.
         */
        fun keepingSteps(
            tick: Long,
            elapsed: Long,
            from: CycleShift?,
            fromTicksPerCycle: Long,
            toTicksPerCycle: Long,
            originTick: Long = FxPhase.ORIGIN_TICK,
        ): CycleShift? {
            val kept = from?.takeIf { it.originTick == originTick }
            if (fromTicksPerCycle <= 0 || toTicksPerCycle <= 0) return kept
            val position = elapsed + kept.offsetAt(tick, originTick)
            val ticks = FxPhase.keepSteps(position, fromTicksPerCycle.toDouble(), toTicksPerCycle.toDouble()) - elapsed
            return CycleShift(ticks, originTick = originTick).takeUnless { ticks == 0.0 }
        }

        /**
         * The shift that keeps [elapsed] ticks run with [from] on a cycle of [fromTicksPerCycle] ticks
         * at the same elapsed cycles on a cycle of [toTicksPerCycle], at master tick [tick]; gliding onto
         * a grid of [gridCycles] new cycles when it is set. Null where nothing is shifted.
         */
        fun across(
            tick: Long,
            elapsed: Long,
            from: CycleShift?,
            fromTicksPerCycle: Long,
            toTicksPerCycle: Long,
            gridCycles: Int?,
            originTick: Long = FxPhase.ORIGIN_TICK,
        ): CycleShift? {
            val kept = from?.takeIf { it.originTick == originTick }
            if (fromTicksPerCycle <= 0 || toTicksPerCycle <= 0) return kept
            val cycles = (elapsed + kept.offsetAt(tick, originTick)) / fromTicksPerCycle
            val ticks = cycles * toTicksPerCycle - elapsed
            return if (gridCycles == null) {
                CycleShift(ticks, originTick = originTick).takeUnless { ticks == 0.0 }
            } else {
                CycleShift(
                    ticks, glideFromTick = tick, glideTicks = toTicksPerCycle, gridTicks = gridCycles * toTicksPerCycle,
                    originTick = originTick,
                )
            }
        }
    }
}

/** A [CycleShift]'s offset at master tick [tick], or 0 for none or one made before the origin [originTick]. */
internal fun CycleShift?.offsetAt(tick: Long, originTick: Long): Double =
    if (this == null || this.originTick != originTick) 0.0 else at(tick)

/**
 * Hears an N-shot member's phase being computed (D9): [note] with whether it has runs still to finish
 * — running, or waiting for its offset to come round. The engine's instance counts them to end a
 * spent N-shot ([FxInstance.runsPending]); the sampler passes none.
 */
internal fun interface RunsTally {
    fun note(pending: Boolean)
}
