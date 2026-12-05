package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.models.Timing
import uk.me.cormack.lighting7.routes.requestedCycle
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Speed per step (beat-timing plan D8 to D12): a step FX's `cycle` as beats a step. */
class CycleUnitStepTest {

    private val universe = Universe(0, 0)

    private class Rig(val engine: FxEngine, val bank: SpeedMasterBank)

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
        return Rig(engine, bank)
    }

    private fun Rig.at(n: Long) {
        bank.master1().driveTo(n, 1_000_000L + n * 20L)
        engine.processBeatTick(bank.master1().currentTick)
    }

    private fun Rig.tick() = bank.master1().currentTick

    private fun colours(n: Int) = listOf("#ff0000", "#00ff00", "#0000ff", "#ffffff", "#ff00ff").take(n).joinToString(",")

    private fun chase(colours: Int, cycle: Double = 1.0, unit: CycleUnit? = CycleUnit.STEP) = FxInstance(
        registry.createFx("ColourCycle", mapOf("colours" to colours(colours), "between" to "CUT")),
        ColourTarget(FxTargetRef.fixture("hex")),
        FxTiming(cycle = cycle, cycleUnit = unit),
    ).apply { timingSource = TimingSource.BEAT }

    /** The step [fx] is on at master tick [n]. */
    private fun Rig.stepAt(fx: FxInstance, n: Long): Int {
        at(n)
        return floor(fx.calculatePhase(tick()) * assertNotNull(fx.effect.stepCount) + 1e-9).toInt()
    }

    /** The master ticks within [range] where [fx] moves to another step. */
    private fun Rig.changes(fx: FxInstance, range: LongRange): List<Long> {
        var last = stepAt(fx, range.first - 1)
        return range.filter { n -> stepAt(fx, n).let { step -> (step != last).also { last = step } } }
    }

    private fun beatsIn(range: LongRange) = range.filter { FxPhase.freeElapsed(it) % MasterClock.TICKS_PER_BEAT == 0L }

    @Test
    fun `a STEP chase at one beat a step steps on every beat at 2, 3, 4 and 5 colours`() {
        for (n in 2..5) {
            val rig = newRig()
            val fx = chase(n)
            rig.engine.addFx(fx)
            assertEquals(n.toDouble(), fx.runCycle, "$n colours run an $n-beat cycle")
            val range = 1_000L..1_000L + 24L * 2 * n
            assertEquals(beatsIn(range), rig.changes(fx, range), "$n colours")
        }
    }

    @Test
    fun `a whole cycle and a null unit run the cycle as written`() {
        assertEquals(4.0, chase(3, cycle = 4.0, unit = CycleUnit.CYCLE).runCycle)
        assertEquals(4.0, chase(3, cycle = 4.0, unit = null).runCycle)
    }

    @Test
    fun `the resolved cycle truncates on the product, so a per-step cycle off whole ticks plays as its whole cycle (P1)`() {
        for ((whole, steps) in listOf(4.0 to 3, 3.0 to 5, 0.7916666666666666 to 3, 2.0 to 5)) {
            val asWhole = chase(steps, cycle = whole, unit = CycleUnit.CYCLE)
            val asStep = chase(steps, cycle = whole / steps, unit = CycleUnit.STEP)
            assertEquals(FxPhase.beatCycleTicks(asWhole.runCycle), FxPhase.beatCycleTicks(asStep.runCycle), "$whole over $steps")
        }
    }

    @Test
    fun `adding a colour keeps the step boundary on the beat and the step it was on`() {
        for (from in 2..4) {
            val rig = newRig()
            val fx = chase(from)
            rig.engine.addFx(fx)
            val mid = 1_000L + 24L * 3 + 10
            val before = rig.stepAt(fx, mid)
            val beforePhase = fx.calculatePhase(rig.tick()) * from
            val more = registry.createFx("ColourCycle", mapOf("colours" to colours(from + 1), "between" to "CUT"))
            val edited = assertNotNull(rig.engine.updateFx(fx.id, newFx = more))
            assertEquals((from + 1).toDouble(), edited.runCycle)
            rig.at(mid)
            val afterPhase = edited.calculatePhase(rig.tick()) * (from + 1)
            assertTrue(abs((afterPhase - floor(afterPhase)) - (beforePhase - floor(beforePhase))) < 1e-9, "$from → ${from + 1}: as far into the step")
            assertEquals(before, floor(afterPhase).toInt(), "$from → ${from + 1}: on the same step")
            val range = mid + 1..mid + 24L * 3 * (from + 1)
            assertEquals(beatsIn(range), rig.changes(edited, range), "$from → ${from + 1}: on the beat")
        }
    }

    @Test
    fun `removing a colour keeps the step boundary on the beat`() {
        val rig = newRig()
        val fx = chase(5)
        rig.engine.addFx(fx)
        val mid = 1_000L + 24L * 4 + 7
        rig.at(mid)
        val fewer = registry.createFx("ColourCycle", mapOf("colours" to colours(3), "between" to "CUT"))
        val edited = assertNotNull(rig.engine.updateFx(fx.id, newFx = fewer))
        val range = mid + 1..mid + 24L * 9
        assertEquals(beatsIn(range), rig.changes(edited, range))
    }

    @Test
    fun `a STEP chase with Each head runs a step as a step, not times the heads`() {
        val dyn = FxDynamics(timing = Timing.HEAD)
        assertEquals(3.0, FxPhase.memberDivision(3.0, dyn, 4, CycleUnit.perStep(CycleUnit.STEP, 3)))
        assertEquals(12.0, FxPhase.memberDivision(3.0, dyn, 4, CycleUnit.perStep(CycleUnit.CYCLE, 3)))
        assertEquals(12.0, FxPhase.memberDivision(3.0, dyn, 4, CycleUnit.perStep(CycleUnit.STEP, 0)), "STEP with no step runs as CYCLE")
    }

    @Test
    fun `STEP is refused on an FX with no steps and beside Each head`() {
        val noSteps = assertNotNull(FxSpecCoercion.Strict.cycleProblem(CycleUnit.STEP, null, "Wave", false))
        assertTrue("send CYCLE" in noSteps, noSteps)
        val head = assertNotNull(FxSpecCoercion.Strict.cycleProblem(CycleUnit.STEP, Timing.HEAD, "ColourCycle", true))
        assertTrue("HEAD" in head, head)
        assertNull(FxSpecCoercion.Strict.cycleProblem(CycleUnit.CYCLE, Timing.HEAD, "ColourCycle", true))
        assertNull(FxSpecCoercion.Strict.cycleProblem(CycleUnit.STEP, Timing.CYCLE, "ColourCycle", true))
        assertNotNull(FxSpecCoercion.Strict.problem(cycleUnit = "STEP", fxType = "Wave", fxSteps = false))
        assertNotNull(FxSpecCoercion.Strict.problem(cycleUnit = "SOMETIMES", fxType = "ColourCycle", fxSteps = true))
        assertNotNull(FxSpecCoercion.Strict.problem(cycleUnit = "STEP", timing = Timing.HEAD, fxType = "ColourCycle", fxSteps = true))
    }

    @Test
    fun `a spawn runs STEP on an FX with no steps as the whole cycle`() {
        assertNull(FxSpecCoercion.Lenient.cycleUnit("STEP", false, null) { "test" })
        assertNull(FxSpecCoercion.Lenient.cycleUnit("SOMETIMES", true, null) { "test" })
        assertEquals(CycleUnit.STEP, FxSpecCoercion.Lenient.cycleUnit("step", true, null) { "test" })
    }

    @Test
    fun `a new step FX with no cycle is one beat a step, and a cycle with no unit is the whole cycle (D10)`() {
        assertEquals(1.0 to CycleUnit.STEP, requestedCycle(null, null, true, 4.0, null, "ColourCycle"))
        assertEquals(3.0 to CycleUnit.CYCLE, requestedCycle(3.0, null, true, 4.0, null, "ColourCycle"))
        assertEquals(0.5 to CycleUnit.STEP, requestedCycle(0.5, "STEP", true, 4.0, null, "ColourCycle"))
        assertEquals(4.0 to CycleUnit.CYCLE, requestedCycle(null, null, true, 4.0, Timing.HEAD, "ColourCycle"))
        assertEquals(4.0 to null, requestedCycle(null, null, false, 4.0, null, "Wave"))
        assertFailsWith<IllegalArgumentException> { requestedCycle(null, "STEP", false, 4.0, null, "Wave") }
        assertFailsWith<IllegalArgumentException> { requestedCycle(1.0, "STEP", true, 4.0, Timing.HEAD, "ColourCycle") }
    }

    @Test
    fun `an FX with no steps stores no unit, and a step FX stores the one it runs`() {
        assertNull(CycleUnit.toStored(CycleUnit.STEP, steps = false))
        assertEquals("STEP", chase(3).storedCycleUnit)
        assertEquals("CYCLE", chase(3, unit = null).storedCycleUnit, "a script's FX names no unit and stores the whole cycle it runs")
        assertEquals("STEP", chase(3).lookFxSettings().cycleUnit)
    }

    companion object {
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
    }
}
