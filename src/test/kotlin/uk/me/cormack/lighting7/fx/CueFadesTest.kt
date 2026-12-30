package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A cue's weights on each lane, where [CueFades] is told of it out of the ordinary run of a GO. */
class CueFadesTest {

    private val rig = object : TransitionPlan.Rig {
        override fun membersOf(group: String): Set<String> = emptySet()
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
}
