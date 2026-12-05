package uk.me.cormack.lighting7.fx

/**
 * What an FX's `cycle` counts (beat-timing plan D8): the whole cycle, or one of the FX's own steps
 * ([Fx.stepCount]), the cycle it runs then being `cycle × steps` ([resolve]), counted where a
 * [SpreadUnit.STEP] spread counts them. Beats a step on a beat FX, seconds a step on a wall-clock one.
 *
 * A step FX's rows hold one or the other (D9). Null there, on an FX of a project's definitions whose
 * steps only a compile counts, runs as [CYCLE]; the desk writes no new null ([toStored]). An FX with
 * no steps holds null, and `STEP` on one is refused at the write boundary
 * ([FxSpecCoercion.Strict.cycleProblem]), as is `STEP` beside *Count by: Head* (D12).
 */
enum class CycleUnit {
    CYCLE,
    STEP,
    ;

    companion object {
        /** A new step FX's cycle (D10): one beat a step, or one second on a wall-clock FX. */
        const val NEW_STEP_CYCLE = 1.0

        /** The unit [name] spells (any case), or null. */
        fun byName(name: String): CycleUnit? = entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

        /** A stored column's value: null when null or unknown, which runs as [CYCLE]. */
        fun stored(name: String?): CycleUnit? = name?.let(::byName)

        /**
         * What a home stores for [unit] on an FX that [steps] or not (D9): null on one with no steps, and
         * [CYCLE], which it runs as, for a step FX's null (a script's `FxTiming` names no unit).
         */
        fun toStored(unit: CycleUnit?, steps: Boolean): String? = if (steps) (unit ?: CYCLE).name else null

        /**
         * [raw], a write boundary has checked, as a row of an FX that [steps] (null where the type is
         * unknown) stores it: canonical case, and nothing on an FX with no steps.
         */
        fun canonical(raw: String?, steps: Boolean?): String? = if (steps == false) null else stored(raw)?.name

        /** A stored unit as two runs are compared: on an FX that [steps], null is `CYCLE`, which it runs as. */
        fun comparable(stored: String?, steps: Boolean): String? = if (steps) stored ?: CYCLE.name else stored

        /**
         * The cycle [cycle] under [unit] comes to for an FX of [steps] steps: `cycle × steps` under
         * [STEP] with at least one step, else [cycle], as a `STEP` spread with no count runs as `CYCLE`.
         * Beat ticks are taken of the product ([FxPhase.beatCycleTicks]), so a per-step cycle that is
         * not whole ticks runs exactly as the whole cycle it came from (P1).
         */
        fun resolve(cycle: Double, unit: CycleUnit?, steps: Int?): Double =
            if (steps != null && perStep(unit, steps)) cycle * steps else cycle

        /**
         * A new FX's cycle and unit, shared by the add routes, MCP and scripts. The unit is none on an
         * FX without steps ([steps] false), else [named]; left unnamed, `STEP` on a step FX with no
         * [cycle] that is not counted by [head], `CYCLE` on any other, none where [steps] is unknown. An
         * unnamed cycle is [NEW_STEP_CYCLE] under `STEP`, else [defaultCycle]. Refusing `STEP` where it
         * cannot go is the caller's.
         */
        fun forNewFx(
            cycle: Double?,
            named: CycleUnit?,
            steps: Boolean?,
            head: Boolean,
            defaultCycle: Double?,
        ): Pair<Double, CycleUnit?> {
            val unit = when {
                steps == false -> null
                named != null -> named
                steps == null -> null
                cycle == null && !head -> STEP
                else -> CYCLE
            }
            return (cycle ?: if (unit == STEP) NEW_STEP_CYCLE else defaultCycle ?: CycleLength.FOUR_BEATS) to unit
        }

        /** Whether a cycle under [unit] on an FX of [steps] steps counts one step: [STEP] with at least one. */
        fun perStep(unit: CycleUnit?, steps: Int?): Boolean = unit == STEP && steps != null && steps >= 1
    }
}
