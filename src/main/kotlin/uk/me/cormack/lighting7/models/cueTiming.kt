package uk.me.cormack.lighting7.models

import uk.me.cormack.lighting7.dmx.EasingCurve

// A cue's timing as one value, and what an edit makes of it: the writes the Transition tab's ops and
// Claude's tools share.

/** A cue's lanes with the fade and curve they inherit; [fadeMs] is null for a snap. */
data class CueTiming(val lanes: List<TransitionLaneDto>, val fadeMs: Long?, val curve: String)

/** Must be read and written inside a transaction. */
var DaoCue.timing: CueTiming
    get() = CueTiming(transition, fadeDuration?.toMillis(), fadeCurve)
    set(value) {
        if (value.lanes != transition) transition = value.lanes
        if (value.fadeMs != fadeDuration?.toMillis()) fadeDuration = value.fadeMs.asDuration()
        if (value.curve != fadeCurve) fadeCurve = value.curve
    }

/** A ready-made set of lanes, named as its menu names it. */
enum class TransitionShape(val label: String) {
    LEAD_WITH_POSITION("Lead with position"),
    OUT_THEN_IN("Out then in"),
    COLOUR_LAST("Colour last"),
    ROLL_ACROSS_HEADS("Roll across the heads"),
    ;

    /** This shape's lanes over a fade of [fadeMs]. */
    internal fun lanesOver(fadeMs: Long): List<TransitionLaneDto> {
        fun of(share: Double) = fadeMs.stretchedBy(share)
        return when (this) {
            LEAD_WITH_POSITION -> listOf(
                TransitionLaneDto(TransitionKind.UP, startMs = of(0.4)),
                TransitionLaneDto(TransitionKind.COLOUR, startMs = of(0.3)),
                TransitionLaneDto(TransitionKind.POSITION, timeMs = of(0.5), curve = EasingCurve.QUAD_IN_OUT),
                TransitionLaneDto(TransitionKind.BEAM, timeMs = of(0.4), settingsAt = SettingsAt.START),
            )
            OUT_THEN_IN -> listOf(
                TransitionLaneDto(TransitionKind.UP, startMs = of(0.5), timeMs = of(0.7), curve = EasingCurve.SINE_OUT),
                TransitionLaneDto(TransitionKind.DOWN, timeMs = of(0.5), curve = EasingCurve.SINE_IN),
                TransitionLaneDto(TransitionKind.FX_IN, startMs = of(0.9), timeMs = of(0.4)),
                TransitionLaneDto(TransitionKind.FX_OUT, timeMs = of(0.5)),
            )
            COLOUR_LAST -> listOf(
                TransitionLaneDto(TransitionKind.COLOUR, startMs = of(0.8), timeMs = of(0.8), colourPath = ColourPath.SHORT),
            )
            ROLL_ACROSS_HEADS ->
                listOf(TransitionKind.UP, TransitionKind.DOWN, TransitionKind.COLOUR, TransitionKind.POSITION)
                    .map { TransitionLaneDto(it, timeMs = of(0.5), perHeadMs = of(0.14)) }
        }
    }

    companion object {
        /** The fade a shape is worked out over on a snap cue. */
        const val SNAP_FADE_MS = 5_000L

        fun ofOrNull(name: String): TransitionShape? = entries.firstOrNull { it.name == name.trim().uppercase() }
    }
}

/**
 * This timing with [shape]'s lanes in place of its own. A lane that would take the time of a cue that snaps
 * is given one, so that what the shape names fades and the rest still snaps.
 */
fun CueTiming.shaped(shape: TransitionShape): Result<CueTiming> {
    val snaps = (fadeMs ?: 0L) == 0L
    val over = if (snaps) TransitionShape.SNAP_FADE_MS else fadeMs!!
    val lanes = shape.lanesOver(over).map { if (snaps && it.timeMs == null) it.copy(timeMs = over) else it }
    if (lanes.any { !it.isInLimits }) return refused("The cue's fade is too long for ${shape.label}: a lane would be longer than the desk takes")
    return Result.success(copy(lanes = lanes))
}

/** This timing without the lane of [kind] and [target]; [kind] alone is the kind's own, [target] alone all of its, and neither every lane. */
fun CueTiming.cleared(kind: TransitionKind?, target: CueTargetDto?): CueTiming = copy(
    lanes = lanes.filterNot { lane ->
        (kind == null || lane.kind == kind) && (if (target == null) kind == null || lane.target == null else lane.target == target)
    },
)

/** This timing, which takes [lengthMs], with its fade and every lane's times scaled by one ratio to take [toMs]. */
fun CueTiming.stretched(lengthMs: Long, toMs: Long): Result<CueTiming> {
    if (lengthMs == 0L) return refused("This transition takes no time, so there is nothing to stretch")
    // Rounding would still move a time that is off the step.
    if (lengthMs == toMs) return Result.success(this)
    val ratio = toMs.toDouble() / lengthMs
    val scaled = copy(lanes = lanes.map { it.stretched(ratio) }, fadeMs = fadeMs?.stretchedBy(ratio))
    if (scaled.lanes.any { !it.isInLimits } || (scaled.fadeMs ?: 0) > TransitionLimits.MAX_TIME_MS) {
        return refused("Stretched to $toMs ms, a lane or the fade would be longer than the desk takes")
    }
    return Result.success(scaled)
}

private fun refused(message: String): Result<CueTiming> = Result.failure(TransitionInvalid(listOf(message)))
