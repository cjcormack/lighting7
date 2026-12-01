package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.testsupport.WindowedSlider
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * D2 inside the pad tier (hall-notes D6): a loose hold's Override effect and a later loose press's
 * value on one key, the press order being the loose priority. Hex A's dimmer is channel 1.
 */
class PadTierLatestTest {

    private val universe = Universe(0, 0)

    private class Rig(val controller: MockDmxController, val fixtures: Fixtures, val engine: FxEngine)

    private fun newRig(): Rig {
        val controller = MockDmxController(universe)
        val fixtures = Fixtures()
        fixtures.register {
            addController(controller)
            addFixture(HexFixture(universe, "hex-a", "Hex A", 1))
        }
        val store = ProgrammerStore()
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = SpeedMasterBank(),
            programmerStore = store,
            layerResolver = LayerResolver(CueAssignmentResolver(), store),
        )
        return Rig(controller, fixtures, engine)
    }

    private var tickNo = 0L

    private fun Rig.pass() {
        val n = tickNo++
        engine.processBeatTick(
            MasterClock.ClockTick(tickNumber = n, beatNumber = 0, tickInBeat = n.toInt(), phase = 0.0, timestampMs = 1_000_000L + n * 20L),
        )
    }

    private fun Rig.out(channel: Int): Int = controller.currentValues[channel]?.toInt() ?: 0

    /** A pad's value on Hex A's dimmer, held at loose seq [seq] under contributor [cueId]. */
    private fun Rig.padValue(cueId: Int, seq: Long, value: Int) = engine.cueLayer.setAssignments(
        cueId,
        listOf(
            CueAssignmentResolver.Assignment(
                cueId = cueId, priority = CueHolds.loosePriority(seq), fadeWeight = 1.0, targetKey = "hex-a",
                targetIsGroup = false, attribute = "dimmer", category = AttributeCategory.DIMMER,
                value = CueAssignmentResolver.AttributeValue.Slider(value.toUByte()),
            ),
        ),
    )

    /** A pad's effect on Hex A's dimmer at loose seq [seq]. */
    private fun Rig.padFx(cueId: Int, seq: Long, value: Int, blendMode: BlendMode = BlendMode.OVERRIDE): FxInstance =
        FxInstance(
            effect = WindowedSlider(value.toUByte()),
            target = SliderTarget(FxTargetRef.fixture("hex-a"), "dimmer"),
            timing = FxTiming(cycle = CycleLength.ONE_BEAT),
            blendMode = blendMode,
        ).also {
            it.priority = CueHolds.loosePriority(seq)
            it.cueId = cueId
            engine.addFx(it)
        }

    @Test
    fun `a later pad's value holds an earlier pad's Override effect back, and letting it go lets it through`() {
        val rig = newRig()
        rig.padFx(cueId = -1_000_000_001, seq = 1, value = 30)
        rig.pass()
        assertEquals(30, rig.out(1), "the first pad's effect")

        rig.padValue(cueId = -1_000_000_002, seq = 2, value = 180)
        rig.pass()
        assertEquals(180, rig.out(1), "the later pad's value takes it")

        rig.engine.cueLayer.removeAssignments(-1_000_000_002)
        rig.pass()
        assertEquals(30, rig.out(1), "held back, never stopped")
    }

    @Test
    fun `a later pad's effect paints over an earlier pad's value`() {
        val rig = newRig()
        rig.padValue(cueId = -1_000_000_001, seq = 1, value = 180)
        rig.padFx(cueId = -1_000_000_002, seq = 2, value = 30)
        rig.pass()
        assertEquals(30, rig.out(1))
    }

    @Test
    fun `a pad's own value sits under its own effect`() {
        val rig = newRig()
        rig.padValue(cueId = -1_000_000_001, seq = 1, value = 180)
        rig.padFx(cueId = -1_000_000_001, seq = 1, value = 30)
        rig.pass()
        assertEquals(30, rig.out(1), "within one hold the effect is over the value, as in a layer")
    }

    @Test
    fun `an Add effect rides on a later pad's value`() {
        val rig = newRig()
        rig.padFx(cueId = -1_000_000_001, seq = 1, value = 30, blendMode = BlendMode.ADDITIVE)
        rig.padValue(cueId = -1_000_000_002, seq = 2, value = 150)
        rig.pass()
        assertEquals(180, rig.out(1), "150 + 30")
    }

    @Test
    fun `a later cue pad's HTP value blended with an earlier one's holds no effect back`() {
        val rig = newRig()
        rig.padValue(cueId = 11, seq = 1, value = 100)
        rig.padFx(cueId = 11, seq = 1, value = 30)
        rig.padValue(cueId = 12, seq = 2, value = 180)
        rig.pass()
        assertEquals(30, rig.out(1), "the dimmer is both cues' HTP, so neither one's is later than the effect")
    }

    @Test
    fun `a stack's value never holds a pad's effect back`() {
        val rig = newRig()
        rig.padFx(cueId = -1_000_000_001, seq = 1, value = 30)
        rig.engine.cueLayer.setAssignments(
            7,
            listOf(
                CueAssignmentResolver.Assignment(
                    cueId = 7, priority = 1_000, fadeWeight = 1.0, targetKey = "hex-a", targetIsGroup = false,
                    attribute = "dimmer", category = AttributeCategory.DIMMER,
                    value = CueAssignmentResolver.AttributeValue.Slider(200u),
                ),
            ),
        )
        rig.pass()
        assertEquals(30, rig.out(1), "the stacks are below the pad tier")
    }
}
