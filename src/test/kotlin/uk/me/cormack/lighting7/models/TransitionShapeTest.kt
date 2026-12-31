package uk.me.cormack.lighting7.models

import org.junit.Test
import uk.me.cormack.lighting7.dmx.EasingCurve
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The lanes each ready-made shape gives a cue, worked out over its fade. */
class TransitionShapeTest {
    private fun lanes(shape: TransitionShape, fadeMs: Long?) = CueTiming(emptyList(), fadeMs, "LINEAR").shaped(shape).getOrThrow().lanes

    private val overFive = mapOf(
        TransitionShape.LEAD_WITH_POSITION to listOf(
            TransitionLaneDto(TransitionKind.UP, startMs = 2_000),
            TransitionLaneDto(TransitionKind.COLOUR, startMs = 1_500),
            TransitionLaneDto(TransitionKind.POSITION, timeMs = 2_500, curve = EasingCurve.QUAD_IN_OUT),
            TransitionLaneDto(TransitionKind.BEAM, timeMs = 2_000, settingsAt = SettingsAt.START),
        ),
        TransitionShape.OUT_THEN_IN to listOf(
            TransitionLaneDto(TransitionKind.UP, startMs = 2_500, timeMs = 3_500, curve = EasingCurve.SINE_OUT),
            TransitionLaneDto(TransitionKind.DOWN, timeMs = 2_500, curve = EasingCurve.SINE_IN),
            TransitionLaneDto(TransitionKind.FX_IN, startMs = 4_500, timeMs = 2_000),
            TransitionLaneDto(TransitionKind.FX_OUT, timeMs = 2_500),
        ),
        TransitionShape.COLOUR_LAST to listOf(
            TransitionLaneDto(TransitionKind.COLOUR, startMs = 4_000, timeMs = 4_000, colourPath = ColourPath.SHORT),
        ),
        TransitionShape.ROLL_ACROSS_HEADS to listOf(TransitionKind.UP, TransitionKind.DOWN, TransitionKind.COLOUR, TransitionKind.POSITION)
            .map { TransitionLaneDto(it, timeMs = 2_500, perHeadMs = 700) },
    )

    @Test
    fun `each shape's lanes over a five second fade`() {
        for (shape in TransitionShape.entries) assertEquals(overFive[shape], lanes(shape, 5_000), shape.name)
    }

    @Test
    fun `a snap cue gets the same lanes, with a time on each that would take the cue's`() {
        for (fadeMs in listOf(null, 0L)) for (shape in TransitionShape.entries) {
            assertEquals(overFive.getValue(shape).map { it.copy(timeMs = it.timeMs ?: 5_000) }, lanes(shape, fadeMs), "$shape over $fadeMs")
        }
    }

    @Test
    fun `times are to the nearest step, and a fade no lane can follow is refused`() {
        assertEquals(TransitionLaneDto(TransitionKind.COLOUR, startMs = 990, timeMs = 990, colourPath = ColourPath.SHORT), lanes(TransitionShape.COLOUR_LAST, 1_234).single())
        assertTrue(CueTiming(emptyList(), 590_000, "LINEAR").shaped(TransitionShape.ROLL_ACROSS_HEADS).isFailure)
    }
}
