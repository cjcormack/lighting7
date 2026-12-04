package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.models.SpeedMasterSource
import uk.me.cormack.lighting7.show.Fixtures
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Where an FX starts (moving-head-fx plan D13): FREE runs on its master's grid, RESTART from its first
 * step at the press, NEXT_BEAT and NEXT_BAR hold the first step until the master's next boundary. Runs
 * count from the start, and only a spawn anchors.
 *
 * The master is driven to each tick, so nothing here waits on the real clock.
 */
class FxStartTest {
    private val universe = Universe(0, 0)

    /** Paints its phase on the dimmer, 0–250: 0 is its first step. */
    private class PhaseSlider : Fx {
        override val name = "Phase Slider"
        override val outputType = FxOutputType.SLIDER
        override fun calculate(phase: Double, context: FxContext): FxOutput =
            FxOutput.Slider((phase * 250).toInt().coerceIn(0, 255).toUByte())
    }

    private class Rig(val controller: MockDmxController, val engine: FxEngine, val bank: SpeedMasterBank) {
        val dimmer: Int get() = controller.currentValues.getValue(1).toInt()
    }

    private fun newRig(): Rig {
        val controller = MockDmxController(universe)
        val fixtures = Fixtures()
        fixtures.register {
            addController(controller)
            addFixture(HexFixture(universe, "hex", "Hex", 1))
        }
        val programmer = ProgrammerStore()
        val bank = SpeedMasterBank()
        bank.master1().adoptDriven()
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = bank,
            programmerStore = programmer,
            layerResolver = LayerResolver(CueAssignmentResolver(), programmer),
        )
        return Rig(controller, engine, bank)
    }

    private fun Rig.at(n: Long) {
        bank.master1().driveTo(n, 1_000_000L + n * 20L)
        engine.processBeatTick(bank.master1().currentTick)
    }

    private fun Rig.press(start: FxStart, cycle: Double, runs: Int? = null): FxInstance {
        val fx = FxInstance(PhaseSlider(), SliderTarget("hex", "dimmer"), FxTiming(cycle = cycle), BlendMode.OVERRIDE)
        fx.updateDynamics { it.copy(start = start, runs = runs) }
        engine.addFx(fx)
        return fx
    }

    /** The dimmer [PhaseSlider] paints at [phase]. */
    private fun painted(phase: Double) = (phase * 250).toInt()

    @Test
    fun `a RESTART FX starts on its first step at any beat`() {
        for (pressedAt in listOf(0L, 13L, 37L, 48L, 95L, 1_001L)) {
            val rig = newRig()
            rig.at(pressedAt)
            val fx = rig.press(FxStart.RESTART, cycle = 4.0)
            rig.at(pressedAt)
            assertEquals(0, rig.dimmer, "pressed at tick $pressedAt, it paints its first step")
            assertEquals(pressedAt, fx.anchorTick)
            rig.at(pressedAt + 24)
            assertEquals(painted(0.25), rig.dimmer, "a beat later, a quarter of its bar")
        }
    }

    @Test
    fun `a FREE FX comes in where its master's grid is`() {
        val rig = newRig()
        val fx = rig.press(FxStart.FREE, cycle = 4.0)
        rig.at(37)
        assertEquals(painted(36.0 / 96), rig.dimmer, "counting from tick 1, where its master's first beat lands")
        assertEquals(FxInstance.UNANCHORED, fx.anchorTick, "a forever FREE FX counts from its master's origin")
    }

    @Test
    fun `NEXT_BAR holds its first step until the bar`() {
        val rig = newRig()
        val fx = rig.press(FxStart.NEXT_BAR, cycle = 1.0)
        for (tick in listOf(37L, 60L, 96L, 97L)) {
            rig.at(tick)
            assertEquals(0, rig.dimmer, "step one held at tick $tick")
        }
        assertEquals(97L, fx.anchorTick, "anchored on the master's next bar, beat 4's tick")
        rig.at(103)
        assertEquals(painted(0.25), rig.dimmer, "running from the bar")
    }

    @Test
    fun `NEXT_BEAT anchors on the next beat, or on this one when pressed on it`() {
        val off = newRig()
        val late = off.press(FxStart.NEXT_BEAT, cycle = 1.0)
        off.at(37)
        assertEquals(49L, late.anchorTick)

        val on = newRig()
        val onBeat = on.press(FxStart.NEXT_BEAT, cycle = 1.0)
        on.at(73)
        assertEquals(73L, onBeat.anchorTick, "pressed on a beat, it starts at once")
        on.at(79)
        assertEquals(painted(0.25), on.dimmer)
    }

    @Test
    fun `runs 1 with NEXT_BEAT finishes one cycle after the beat`() {
        val rig = newRig()
        val fx = rig.press(FxStart.NEXT_BEAT, cycle = 1.0, runs = 1)
        for (tick in 37L until 73L) {
            rig.at(tick)
            assertNotNull(rig.engine.getFx(fx.id), "waiting for its beat or in its one cycle at tick $tick")
        }
        assertEquals(49L, fx.anchorTick)
        rig.at(73)
        assertNull(rig.engine.getFx(fx.id), "one cycle after the beat it started on, it is done")
    }

    @Test
    fun `a speed change keeps a RESTART FX's place, with no glide`() {
        val rig = newRig()
        val fx = rig.press(FxStart.RESTART, cycle = 4.0)
        rig.at(37)
        rig.at(61)
        assertEquals(painted(0.25), rig.dimmer)

        val updated = assertNotNull(rig.engine.updateFx(fx.id, newTiming = FxTiming(cycle = 2.0)))
        rig.at(61)
        assertEquals(painted(0.25), rig.dimmer, "no jump")
        assertEquals(37L, updated.anchorTick, "the anchor is carried")
        assertEquals(CycleShift.NO_GLIDE, assertNotNull(updated.cycleShift).glideFromTick, "nothing glides it to the grid")
        rig.at(61 + 24)
        assertEquals(painted(0.75), rig.dimmer, "a beat is half its new cycle on from where it was")
    }

    @Test
    fun `a swap keeps the anchor, and a new start counts again`() {
        val rig = newRig()
        val fx = rig.press(FxStart.NEXT_BAR, cycle = 1.0)
        rig.at(37)
        assertEquals(97L, fx.anchorTick)

        val swapped = assertNotNull(rig.engine.updateFx(fx.id, newBlendMode = BlendMode.MAX))
        assertTrue(swapped !== fx, "a blend change swaps the instance")
        assertEquals(97L, swapped.anchorTick, "the swap is not a spawn")

        val restarted = assertNotNull(rig.engine.updateFx(fx.id, newStart = FxStart.RESTART))
        assertSame(swapped, restarted, "a start is a dynamics field, edited in place")
        rig.at(130)
        assertEquals(130L, restarted.anchorTick, "re-anchored at the next pass under the new start")
        assertEquals(0, rig.dimmer)
    }

    @Test
    fun `a move to another master keeps an anchored FX's count, and one still waiting waits for the new grid`() {
        val rig = newRig()
        val other = UUID.randomUUID()
        rig.bank.load(
            listOf(
                SpeedMasterSnapshot(UUID.randomUUID(), 1, "M1", 120.0, SpeedMasterSource.MANUAL),
                SpeedMasterSnapshot(other, 2, "M2", 90.0, SpeedMasterSource.MANUAL),
            ),
        )
        rig.bank.master1().adoptDriven()
        rig.bank.clockFor(rig.bank.slotFor(other)).apply {
            adoptDriven()
            driveTo(500, 1_000_000L)
        }
        val running = rig.press(FxStart.RESTART, cycle = 4.0)
        val waiting = rig.press(FxStart.NEXT_BAR, cycle = 4.0)
        rig.at(37)
        rig.at(61)
        assertEquals(37L, running.anchorTick)
        assertEquals(97L, waiting.anchorTick)

        val moved = assertNotNull(rig.engine.updateFx(running.id, newSpeedMasterUuid = other))
        assertEquals(500L - 24, moved.anchorTick, "a beat run on the new master too")
        val movedWaiting = assertNotNull(rig.engine.updateFx(waiting.id, newSpeedMasterUuid = other))
        assertEquals(FxInstance.UNANCHORED, movedWaiting.anchorTick, "anchored afresh on the new master's next bar")
    }

    @Test
    fun `a running NEXT_ FX re-anchors when its master counts back before its anchor`() {
        val rig = newRig()
        val fx = rig.press(FxStart.NEXT_BEAT, cycle = 1.0)
        rig.at(37)
        fx.anchorTick = 50
        rig.at(60)
        assertEquals(50L, fx.anchorTick)
        rig.bank.master1().adoptDriven(snap = true)
        rig.at(30)
        assertEquals(49L, fx.anchorTick, "a reload waits for its next beat")
    }

    @Test
    fun `a wall-clock FX runs NEXT_BAR as RESTART`() {
        val fx = FxInstance(PhaseSlider(), SliderTarget("hex", "dimmer"), FxTiming(cycle = 4.0), BlendMode.OVERRIDE)
        fx.timingSource = TimingSource.WALL_CLOCK
        fx.updateDynamics { it.copy(start = FxStart.NEXT_BAR) }
        fx.accumulatedScaledMs = 1_300.0
        assertEquals(0.0, fx.calculateWallClockPhase(), "from its first step at once")
        assertEquals(1_300.0, fx.anchorScaledMs)
        fx.advanceWallClock(1_000)
        assertTrue(kotlin.math.abs(fx.calculateWallClockPhase() - 0.25) < 1e-9)
    }

    @Test
    fun `FxStart rounds up to the boundary it waits for`() {
        assertEquals(37L, FxStart.RESTART.anchorAt(37))
        assertEquals(49L, FxStart.NEXT_BEAT.anchorAt(37))
        assertEquals(49L, FxStart.NEXT_BEAT.anchorAt(49), "a beat event's tick is its own boundary")
        assertEquals(73L, FxStart.NEXT_BEAT.anchorAt(50))
        assertEquals(97L, FxStart.NEXT_BAR.anchorAt(2))
        assertEquals(1L, FxStart.NEXT_BAR.anchorAt(1), "the clock's first tick is its first bar")
        assertEquals(1L, FxStart.NEXT_BAR.anchorAt(0))
        assertEquals(FxStart.FREE, FxStart.stored(null))
        assertEquals(null, FxStart.canonical("free"))
        assertEquals("NEXT_BAR", FxStart.canonical("next_bar"))
    }
}
