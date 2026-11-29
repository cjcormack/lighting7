package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.TravelInfo
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Whether a head can keep up with a position FX (moving-head FX plan D19): each move the FX gives the
 * head, in travel degrees, against the type's top speed (`Travel.panDegPerS` / `tiltDegPerS`). A move
 * is measured from where the axis last moved and lasts until it next moves, so a continuous path has
 * one sample per move and a step has its whole step. It reads the type's top speed, never a speed
 * channel, so a head it flags is late at best.
 */
internal object PositionNotes {
    /**
     * The worst shortfall of [fixture] following [pan] and [tilt] (exact coarse-DMX units, sampled at
     * [offsetsMs], the last sample lasting [sampleMs], NaN where the FX paints nothing), or null where it
     * keeps up, has no declared speed, or no degree range. The last move's time is read from the FX's
     * repeat every [periodMs] once the window covers more than one; otherwise that move is not judged.
     */
    fun of(
        fixture: GroupableFixture,
        pan: DoubleArray,
        tilt: DoubleArray,
        offsetsMs: DoubleArray,
        sampleMs: Double,
        periodMs: Double?,
    ): FxWheelNote.PositionTooFast? {
        val travel = travelOf(fixture) ?: return null
        val position = fixture as? WithPosition ?: return null
        val candidates = listOfNotNull(
            worst("PAN", pan, degreesPerStep(fixture, AttributeCategory.PAN, position.pan as? DmxSlider), travel.panDegPerS, offsetsMs, sampleMs, periodMs),
            worst("TILT", tilt, degreesPerStep(fixture, AttributeCategory.TILT, position.tilt as? DmxSlider), travel.tiltDegPerS, offsetsMs, sampleMs, periodMs),
        )
        return candidates.maxByOrNull { it.needMs - it.stepMs }
    }

    private fun worst(
        axis: String,
        values: DoubleArray,
        degreesPerStep: Double?,
        degPerS: Double?,
        offsetsMs: DoubleArray,
        sampleMs: Double,
        periodMs: Double?,
    ): FxWheelNote.PositionTooFast? {
        if (degreesPerStep == null || degPerS == null || values.size < 2) return null
        val changes = ArrayList<Int>()
        val sizes = ArrayList<Double>()
        var from = Double.NaN
        for ((s, value) in values.withIndex()) {
            when {
                value.isNaN() || from.isNaN() -> from = value
                abs(value - from) > MOVED -> {
                    changes += s
                    sizes += abs(value - from)
                    from = value
                }
            }
        }
        val end = offsetsMs.last() + sampleMs
        var worst: FxWheelNote.PositionTooFast? = null
        for ((k, s) in changes.withIndex()) {
            val next = changes.getOrNull(k + 1)?.let { offsetsMs[it] } ?: nextAfterWindow(changes, offsetsMs, end, periodMs) ?: continue
            val stepMs = next - offsetsMs[s]
            val needMs = sizes[k] * degreesPerStep / degPerS * 1000.0
            if (needMs <= stepMs) continue
            if (worst == null || needMs - stepMs > worst.needMs - worst.stepMs) {
                worst = FxWheelNote.PositionTooFast(axis, needMs.roundToLong(), stepMs.roundToLong())
            }
        }
        return worst
    }

    /**
     * When the axis next moves after the window's last move: the first move of the window's last period,
     * one period on. Null where the window covers no more than a period, or the FX has none.
     */
    private fun nextAfterWindow(changes: List<Int>, offsetsMs: DoubleArray, end: Double, periodMs: Double?): Double? {
        if (periodMs == null || periodMs <= 0.0 || end - periodMs <= offsetsMs.first() + EPSILON_MS) return null
        return changes.firstOrNull { offsetsMs[it] >= end - periodMs - EPSILON_MS }?.let { offsetsMs[it] + periodMs }
    }

    /** Travel degrees per coarse DMX step of [fixture]'s [category] axis; null with no degree range. */
    private fun degreesPerStep(fixture: GroupableFixture, category: AttributeCategory, slider: DmxSlider?): Double? {
        slider ?: return null
        val attribute = FixtureAttributeCatalogue.of(fixture::class).all.firstOrNull { it.category == category } ?: return null
        val min = attribute.degMin ?: return null
        val max = attribute.degMax ?: return null
        val span = slider.max.toInt() - slider.min.toInt()
        if (span <= 0 || min == max) return null
        return abs(max - min) / span
    }

    /** The travel [fixture]'s type declares, a cell's its parent's; null for none. */
    private fun travelOf(fixture: GroupableFixture): TravelInfo? {
        val owner: Any = (fixture as? FixtureElement<*>)?.parentFixture ?: fixture
        val typeKey = FixtureTypeRegistry.typeKeyForClass(owner::class) ?: return null
        return FixtureTypeRegistry.typeInfoForKey(typeKey)?.travel
    }

    /** Less than a fine step: the axis held still. */
    private const val MOVED = 1.0 / 512

    private const val EPSILON_MS = 1e-6
}
