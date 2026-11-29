package uk.me.cormack.lighting7.fx

import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.ShowSoundLedBeamRingFixture
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.fx.KeyStackLayer.HeldBackReason
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The preview's travel check (moving-head FX plan D19): a position FX that moves a head faster than its
 * type's top pan or tilt speed is noted once, with the worst move; one the head can follow is not.
 *
 * The rig: one LEDBEAMRING at 1 — pan 540° and tilt 180° over 0–255, at an estimated 180°/150° a second.
 */
class PositionNotesTest {

    private val universe = Universe(0, 0)

    private val registry get() = FxSamplerParityTest.registry

    private fun circle(cycle: Double) = FxInstance(
        registry.createFx("Path", mapOf("shape" to "CIRCLE", "panSize" to "64", "tiltSize" to "64")),
        PositionTarget(FxTargetRef.fixture("ring")),
        FxTiming(cycle = cycle),
    )

    private fun rows(vararg effects: FxInstance, programmer: ProgrammerStore = ProgrammerStore()): List<FxRowOutput> {
        val fixtures = Fixtures()
        fixtures.register {
            addController(MockDmxController(universe))
            addFixture(ShowSoundLedBeamRingFixture.Mode14Ch(universe, "ring", "Ring", 1))
        }
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = SpeedMasterBank(),
            programmerStore = programmer,
            layerResolver = LayerResolver(CueAssignmentResolver(), programmer),
        )
        val samples = engine.sampler { if (it.effect is HalfHold) it.effect else registry.createFx(it.fxTypeId, it.effect.parameters) }
            .sample(FxSampleRequest(effects.toList()))
        return assertNotNull(samples.attribute("position")?.row("ring"), "ring's position").fx
    }

    private fun notes(effect: FxInstance): List<FxWheelNote> = rows(effect).single().notes

    private fun tooFast(row: FxRowOutput) = row.notes.filterIsInstance<FxWheelNote.PositionTooFast>()

    @Test
    fun `a Path faster than the Beam Ring pans is noted once, on its worst axis`() {
        val note = notes(circle(cycle = 1.0)).filterIsInstance<FxWheelNote.PositionTooFast>().single()
        // 64 steps either side is ±135° of pan but only ±45° of tilt, so pan is the axis that cannot keep up.
        assertEquals("PAN", note.axis)
        assertTrue(note.needMs > note.stepMs, "$note")
    }

    @Test
    fun `a slow Path is not noted`() {
        assertEquals(emptyList(), notes(circle(cycle = 16.0)).filterIsInstance<FxWheelNote.PositionTooFast>())
    }

    @Test
    fun `a step lasts until the next move, so a slow step chase is not flagged for its jump`() {
        val pan = doubleArrayOf(0.0, 0.0, 200.0, 200.0, 200.0, 200.0, 200.0, 200.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        val tilt = DoubleArray(pan.size)
        val ring = ShowSoundLedBeamRingFixture.Mode14Ch(universe, "probe", "Probe", 1)
        val offsets = DoubleArray(pan.size) { it * 500.0 }
        // 200 steps is 424° of pan: 2.4 s at 180°/s, inside a 3 s step.
        assertNull(PositionNotes.of(ring, pan, tilt, offsets, 500.0, null))
        val quick = DoubleArray(pan.size) { it * 100.0 }
        val note = assertNotNull(PositionNotes.of(ring, pan, tilt, quick, 100.0, null))
        assertEquals(FxWheelNote.PositionTooFast("PAN", 2353, 600), note)
    }

    @Test
    fun `a lone jump near the window's end is not judged against the time left`() {
        val pan = DoubleArray(10) { if (it == 9) 200.0 else 0.0 }
        val ring = ShowSoundLedBeamRingFixture.Mode14Ch(universe, "probe", "Probe", 1)
        val offsets = DoubleArray(pan.size) { it * 500.0 }
        // A 10 s step chase seen for 5 s: when it next moves is past the window.
        assertNull(PositionNotes.of(ring, pan, DoubleArray(pan.size), offsets, 500.0, 10_000.0))
        assertNull(PositionNotes.of(ring, pan, DoubleArray(pan.size), offsets, 500.0, null))
    }

    @Test
    fun `the last move's time comes from the FX's repeat, so a short last step is still judged`() {
        // A 6 s cycle at 0.5 s a sample: 0 for ten samples, 120 for two; the window starts on the 120s.
        val pan = DoubleArray(13) { if (it < 2 || it == 12) 120.0 else 0.0 }
        val ring = ShowSoundLedBeamRingFixture.Mode14Ch(universe, "probe", "Probe", 1)
        val offsets = DoubleArray(pan.size) { it * 500.0 }
        // 120 steps is 254° of pan, 1.4 s at 180°/s, and the head is back at 0 a second after it lands.
        assertEquals(FxWheelNote.PositionTooFast("PAN", 1412, 1000), PositionNotes.of(ring, pan, DoubleArray(pan.size), offsets, 500.0, 6_000.0))
    }

    @Test
    fun `small moves add up, however densely they are sampled`() {
        val ring = ShowSoundLedBeamRingFixture.Mode14Ch(universe, "probe", "Probe", 1)
        fun sweep(stepsPerS: Double, ms: Double) = PositionNotes.of(
            ring, DoubleArray(20_000) { it * stepsPerS * ms / 1000 }, DoubleArray(20_000), DoubleArray(20_000) { it * ms }, ms, null,
        )
        // 128 steps a second is 271°/s of pan: too fast, even sampled finer than a fine step a sample.
        assertNotNull(sweep(128.0, 10.0))
        assertNotNull(sweep(128.0, 0.01))
        // 12.8 steps a second is 27°/s.
        assertNull(sweep(12.8, 0.1))
    }

    @Test
    fun `a Path at half Amount is judged at half its size`() {
        val full = tooFast(rows(circle(cycle = 1.0)).single()).single()
        val half = tooFast(rows(circle(cycle = 1.0).apply { updateDynamics { it.copy(amount = 0.5) } }).single()).single()
        assertTrue(abs(2 * half.needMs - full.needMs) <= 2, "full $full, half $half")
    }

    @Test
    fun `a held-back Path is not noted`() {
        val programmer = ProgrammerStore()
        programmer.put(ProgrammerOwner.WEB, "ring", "position", CueAssignmentResolver.AttributeValue.Position(100u, 100u))
        val row = rows(circle(cycle = 1.0), programmer = programmer).single()
        assertEquals(HeldBackReason.PROGRAMMER, row.heldBack)
        assertEquals(emptyList(), tooFast(row))
    }

    @Test
    fun `an FX that holds over a fast one is not noted for the motion underneath`() {
        val fast = circle(cycle = 1.0)
        val top = FxInstance(HalfHold, PositionTarget(FxTargetRef.fixture("ring")), FxTiming(cycle = 1.0))
        val (under, over) = rows(fast, top)
        assertEquals(listOf(fast, top), listOf(under.fx, over.fx))
        assertTrue(over.holding.isNotEmpty(), "the top FX holds for half its cycle")
        assertEquals(1, tooFast(under).size)
        assertEquals(emptyList(), tooFast(over))
    }

    /** A position FX that holds the centre for half its cycle and paints nothing for the rest. */
    private object HalfHold : Fx {
        override val name = "HalfHold"
        override val outputType = FxOutputType.POSITION
        override fun calculate(phase: Double, context: FxContext): FxOutput =
            if (phase < 0.5) FxOutput.Position(128u, 128u) else FxOutput.Hold
    }
}
