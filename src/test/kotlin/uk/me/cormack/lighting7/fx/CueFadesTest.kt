package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import kotlin.test.Test
import java.awt.Color
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A cue's weights on each lane, where [CueFades] is told of it out of the ordinary run of a GO. */
class CueFadesTest {

    private val rig = object : TransitionPlan.Rig {
        override val fixtures: List<String> = listOf("a")
        override fun membersOf(group: String): Set<String> = emptySet()
        override fun elementsOf(fixture: String): List<String> = emptyList()
        override fun parentOf(key: String): String? = null
    }

    @Test
    fun `a cue with no rows until part way through its fade has them where the fade has reached`() {
        val out = Assignment(
            cueId = 1, priority = 1, fadeWeight = 1.0, targetKey = "a", targetIsGroup = false,
            attribute = "dimmer", category = AttributeCategory.DIMMER, value = AttributeValue.Slider(200u),
        )
        val plan = assertNotNull(
            TransitionPlan.compile(
                listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 4_000), TransitionLaneDto(TransitionKind.DOWN, timeMs = 4_000)),
                4_000, EasingCurve.LINEAR, TransitionPlan.Change(listOf(out), emptyList()), rig,
            ),
        )
        fun incoming(ms: Long) = CueFades.Move(2, leaves = false, weight = ms / 4_000.0, progress = ms / 4_000.0, frame = plan.at(ms))
        val fades = CueFades()
        fades.install(plan)
        fades.mark(listOf(2))

        fades.put(incoming(1_000))
        assertEquals(0.25, fades.weightOf(2))

        fades.advance(listOf(incoming(2_000)))
        assertEquals(0.5, fades.weightOf(2))
    }

    /** Red to blue over 4 s by [path]. */
    private fun colourPlan(path: ColourPath): TransitionPlan {
        fun colour(cueId: Int, colour: Color) = Assignment(
            cueId = cueId, priority = cueId, fadeWeight = 1.0, targetKey = "a", targetIsGroup = false,
            attribute = "rgbColour", category = AttributeCategory.COLOUR, value = AttributeValue.Colour(ExtendedColour(colour)),
        )
        return assertNotNull(
            TransitionPlan.compile(
                listOf(TransitionLaneDto(TransitionKind.COLOUR, timeMs = 4_000, colourPath = path)),
                4_000, EasingCurve.LINEAR, TransitionPlan.Change(listOf(colour(1, Color.RED)), listOf(colour(2, Color.BLUE))), rig,
            ),
        )
    }

    private fun CueFades.pathOf(cueId: Int): ColourPath = weights(null).at("a", AttributeFamily.COLOUR).colourPath(cueId)

    private fun comingIn(cueId: Int, plan: TransitionPlan, ms: Long) =
        CueFades.Move(cueId, leaves = false, weight = ms / 4_000.0, progress = ms / 4_000.0, frame = plan.at(ms))

    @Test
    fun `a cue let go of part way across keeps the way its colour was going`() {
        val plan = colourPlan(ColourPath.LONG)
        val fades = CueFades()
        fades.put(2, 0.0)
        fades.install(plan)
        fun path(family: AttributeFamily = AttributeFamily.COLOUR) = fades.weights(null).at("a", family).colourPath(2)
        fades.advance(listOf(CueFades.Move(2, leaves = false, weight = 0.5, progress = 0.5, frame = plan.at(2_000))))
        assertEquals(ColourPath.LONG, path())
        assertEquals(ColourPath.STRAIGHT, path(AttributeFamily.INTENSITY), "another lane's")

        fades.mark(listOf(2))
        fades.drop(plan)
        fades.advance(listOf(CueFades.Move(2, leaves = true, weight = 0.4, progress = 0.2)))
        assertEquals(ColourPath.LONG, path())

        fades.forget(2)
        assertEquals(ColourPath.STRAIGHT, path())
    }

    @Test
    fun `a cue another GO's lanes let go of keeps its colour's way from part way in, and takes theirs from full`() {
        for ((before, reachedMs, after) in listOf(
            Triple(ColourPath.LONG, 2_000L, ColourPath.LONG),
            Triple(ColourPath.STRAIGHT, 2_000L, ColourPath.STRAIGHT),
            Triple(ColourPath.LONG, 4_000L, ColourPath.SHORT),
        )) {
            val own = colourPlan(before)
            val releasing = colourPlan(ColourPath.SHORT)
            val fades = CueFades()
            fades.put(2, 0.0)
            fades.install(own)
            fades.mark(listOf(2))
            fades.advance(listOf(comingIn(2, own, reachedMs)))

            fades.install(releasing)
            fades.mark(listOf(2), releasing.at(0))
            fades.drop(own)
            fades.advance(listOf(CueFades.Move(2, leaves = true, weight = 0.4, progress = 0.2, frame = releasing.at(800), released = true)))
            assertEquals(after, fades.pathOf(2), "$before, cut at $reachedMs ms")
        }
    }

    @Test
    fun `a cue fully in has no way of its own left for a later release, though another stack still fades`() {
        val plan = colourPlan(ColourPath.LONG)
        for (publishedLate in listOf(false, true)) {
            val fades = CueFades()
            fades.put(2, 0.0)
            fades.put(9, 0.5)
            fades.install(plan)
            fades.mark(listOf(2))
            fades.advance(listOf(comingIn(2, plan, 2_000)))
            assertEquals(ColourPath.LONG, fades.pathOf(2))
            if (publishedLate) fades.put(comingIn(2, plan, 4_000)) else fades.advance(listOf(comingIn(2, plan, 4_000)))
            assertEquals(ColourPath.STRAIGHT, fades.pathOf(2))

            fades.drop(plan)
            fades.mark(listOf(2))
            fades.advance(listOf(CueFades.Move(2, leaves = true, weight = 0.8, progress = 0.2)))
            assertEquals(ColourPath.STRAIGHT, fades.pathOf(2))
        }
    }
}
