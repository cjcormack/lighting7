package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.SliderStep
import java.awt.Color
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * An FX's blend and weight (effects plan P3) as pure functions of what is underneath, the FX's
 * output on one head, its [BlendMode] and its weight: what every [FxTarget.applyValueToFixture]
 * writes, and what [FxSampler] folds. One copy, so a preview cannot drift from the stage.
 */
internal object FxBlend {
    /** An FX's weight on one pass (P3): its Amount × its envelope × its stack's FX amount (D10), in `[0, 1]`. */
    fun weight(amount: Double, envelope: Double, stackAmount: Double): Double =
        (amount * envelope * stackAmount).coerceIn(0.0, 1.0)

    /**
     * A byte channel — a slider, or a colour's bundled W, A or UV — blended, then weighed; or, where its
     * [step] has nothing between the two, the blend from half weight up ([weighDiscrete]).
     *
     * A blend that leaves the slider's normal range is weighed as the range's edge below half weight, so an
     * oscillating FX passing the edge moves smoothly, and sent as it is from half weight up.
     */
    fun slider(before: UByte, output: UByte, blend: BlendMode, weight: Double, step: SliderStep? = null): UByte {
        val blended = blendByte(before, output, blend)
        if (step != null && step.takesOverFrom(before.toInt())) return if (weighDiscrete(weight)) blended else before
        if (step is SliderStep.InRange && blended.toInt() !in step.range) {
            return if (weighDiscrete(weight)) blended else weigh(before, blended.toInt().coerceIn(step.range).toUByte(), weight)
        }
        return weigh(before, blended, weight)
    }

    /** RGB, blended, then each channel weighed on its own. */
    fun rgb(before: Color, output: Color, blend: BlendMode, weight: Double): Color {
        val blended = blendRgb(before, output, blend)
        return if (weight >= 1.0) blended else Color(
            weigh(before.red, blended.red, weight),
            weigh(before.green, blended.green, weight),
            weigh(before.blue, blended.blue, weight),
        )
    }

    /**
     * One axis of a position, exact in coarse-DMX units ([FxOutput.Position]). An *Around* FX (ADDITIVE)
     * moves about the centre, 128, so weighed after its blend it has its offset scaled: a circle at 50 %
     * has half its radius about what is underneath. [output] is taken at the step the head shows it at:
     * the fine step where the axis has a [fine] channel, else the coarse byte, weighed then rounded to it.
     */
    fun positionAxis(before: Double, output: Double, blend: BlendMode, weight: Double, fine: Boolean = true): Double {
        val effect = if (fine) FxOutput.Position.fineStepOf(output) else floor(FxOutput.Position.clampAxis(output))
        val exact = FxOutput.Position.clampAxis(blendAxis(before, effect, blend))
        val blended = if (fine) exact else floor(exact)
        return when {
            weight >= 1.0 -> blended
            weight <= 0.0 -> before
            fine -> before + (blended - before) * weight
            else -> (before + (blended - before) * weight).roundToInt().toDouble()
        }
    }

    /** A setting's slot: no blend and no halfway, so the FX's level from half weight up ([weighDiscrete]). */
    fun setting(before: UByte, output: UByte, weight: Double): UByte = if (weighDiscrete(weight)) output else before

    private fun blendByte(base: UByte, effect: UByte, mode: BlendMode): UByte = when (mode) {
        BlendMode.OVERRIDE -> effect
        BlendMode.ADDITIVE -> (base.toInt() + effect.toInt()).coerceIn(0, 255).toUByte()
        BlendMode.MULTIPLY -> ((base.toInt() * effect.toInt()) / 255).toUByte()
        BlendMode.MAX -> maxOf(base, effect)
        BlendMode.MIN -> minOf(base, effect)
    }

    /** [blendByte]'s rules on an exact axis, Around (ADDITIVE) moving about the centre, 128. */
    private fun blendAxis(base: Double, effect: Double, mode: BlendMode): Double = when (mode) {
        BlendMode.OVERRIDE -> effect
        BlendMode.ADDITIVE -> base + effect - 128.0
        BlendMode.MULTIPLY -> base * effect / 255.0
        BlendMode.MAX -> maxOf(base, effect)
        BlendMode.MIN -> minOf(base, effect)
    }

    private fun blendRgb(base: Color, effect: Color, mode: BlendMode): Color = when (mode) {
        BlendMode.OVERRIDE -> effect
        BlendMode.ADDITIVE -> Color(
            (base.red + effect.red).coerceIn(0, 255),
            (base.green + effect.green).coerceIn(0, 255),
            (base.blue + effect.blue).coerceIn(0, 255),
        )
        BlendMode.MULTIPLY -> Color(
            (base.red * effect.red) / 255,
            (base.green * effect.green) / 255,
            (base.blue * effect.blue) / 255,
        )
        BlendMode.MAX -> Color(
            maxOf(base.red, effect.red),
            maxOf(base.green, effect.green),
            maxOf(base.blue, effect.blue),
        )
        BlendMode.MIN -> Color(
            minOf(base.red, effect.red),
            minOf(base.green, effect.green),
            minOf(base.blue, effect.blue),
        )
    }
}

/**
 * One channel of an effect weighted over what is underneath (effects plan P3): `before + (blended −
 * before) × weight`, rounded, applied after the blend. Weight 1 is the blend as it was; 0 is
 * [before] untouched.
 */
internal fun weigh(before: Int, blended: Int, weight: Double): Int = when {
    weight >= 1.0 -> blended
    weight <= 0.0 -> before
    else -> (before + (blended - before) * weight).roundToInt().coerceIn(0, 255)
}

/** [weigh] for a byte channel. */
internal fun weigh(before: UByte, blended: UByte, weight: Double): UByte =
    if (weight >= 1.0) blended else weigh(before.toInt(), blended.toInt(), weight).toUByte()

/**
 * Whether a discrete channel — a setting's slot, a slider that steps — takes an effect at [weight]: from half up. A slot
 * cannot sit between two values, so P3's weight becomes a threshold there, and a Size or (session 4)
 * an envelope moving through 0.5 switches it, as a cue fade switches a discrete value part-way.
 */
internal fun weighDiscrete(weight: Double): Boolean = weight >= 0.5
