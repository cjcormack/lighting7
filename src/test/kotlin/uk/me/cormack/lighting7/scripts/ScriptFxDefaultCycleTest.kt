package uk.me.cormack.lighting7.scripts

import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.fx.CycleLength
import uk.me.cormack.lighting7.fx.CycleUnit
import uk.me.cormack.lighting7.fx.Fx
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.FxTiming
import uk.me.cormack.lighting7.models.Timing
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A script's FX with no cycle takes the desk's rule (beats-everywhere plan D10): the FX's
 * `defaultCycle`, or one beat a step on a step FX, as the add routes give it.
 */
class ScriptFxDefaultCycleTest : RouteIntegrationTest() {

    private fun script(): FxApplicationScript {
        LocateTestSupport.seedFixture(state, projectId, "hex", "h1", 1)
        state.show.fixtures.patchListChanged()
        return object : FxApplicationScript(state.show, state.show.fxEngine, "probe", 0) {}
    }

    private fun fx(id: Long): FxInstance = state.show.fxEngine.getFx(id)!!

    @Test
    fun `an FX applied with no cycle runs four beats a cycle, its own default where it names one`() {
        val script = script()
        with(script) {
            val hex = fixture<HexFixture>("h1")
            val wave = fx(hex.dimmerFx(effect("Wave")))
            assertEquals(CycleLength.FOUR_BEATS, wave.timing.cycle)
            assertNull(wave.timing.cycleUnit, "an FX with no steps holds no unit")

            val fade = fx(hex.colourFx(effect("ColourFade")))
            assertEquals(2.0, fade.timing.cycle, "Colour Fade's frontmatter names two beats")
        }
    }

    @Test
    fun `a step FX applied with no cycle runs a beat a step`() {
        val script = script()
        with(script) {
            val hex = fixture<HexFixture>("h1")
            val chase = fx(hex.colourFx(effect("ColourCycle", "colours" to "#ff0000,#00ff00,#0000ff")))
            assertEquals(1.0 to CycleUnit.STEP, chase.timing.cycle to chase.timing.cycleUnit)
            assertEquals(3.0, chase.runCycle, "three colours, three beats a cycle")

            var built = 0L
            hex.fx { built = colour(effect("ColourCycle", "colours" to "#ff0000,#00ff00")) }
            assertEquals(1.0 to CycleUnit.STEP, fx(built).timing.let { it.cycle to it.cycleUnit }, "the builder's default too")
        }
    }

    @Test
    fun `a named cycle is the whole cycle unless it names its unit`() {
        val script = script()
        with(script) {
            val hex = fixture<HexFixture>("h1")
            val colours = "#ff0000,#00ff00,#0000ff"
            val whole = fx(hex.colourFx(effect("ColourCycle", "colours" to colours), FxTiming(CycleLength.FOUR_BEATS)))
            assertEquals(4.0, whole.runCycle)
            val perStep = fx(hex.colourFx(effect("ColourCycle", "colours" to colours), FxTiming(0.5, cycleUnit = CycleUnit.STEP)))
            assertEquals(1.5, perStep.runCycle, "half a beat a colour")
            val unitOnly = fx(hex.colourFx(effect("ColourCycle", "colours" to colours), FxTiming(cycleUnit = CycleUnit.CYCLE)))
            assertEquals(CycleLength.FOUR_BEATS to CycleUnit.CYCLE, unitOnly.timing.let { it.cycle to it.cycleUnit })
        }
    }

    @Test
    fun `a script's STEP is refused where the write doors refuse it`() {
        val script = script()
        with(script) {
            val hex = fixture<HexFixture>("h1")
            val before = state.show.fxEngine.getActiveFx().size
            val noSteps = assertFailsWith<IllegalArgumentException> {
                hex.dimmerFx(effect("Wave"), FxTiming(1.0, cycleUnit = CycleUnit.STEP))
            }
            assertTrue("has none" in noSteps.message.orEmpty(), noSteps.message)

            val chase = effect("ColourCycle", "colours" to "#ff0000,#00ff00")
            val byHead = object : Fx by chase {
                override val defaultTiming: Timing get() = Timing.HEAD
            }
            val beside = assertFailsWith<IllegalArgumentException> {
                hex.colourFx(byHead, FxTiming(cycleUnit = CycleUnit.STEP))
            }
            assertTrue("timing HEAD" in beside.message.orEmpty(), beside.message)
            assertEquals(before, state.show.fxEngine.getActiveFx().size, "nothing was added")
        }
    }

    @Test
    fun `a timing that names no cycle has none to read until resolved`() {
        assertFailsWith<IllegalStateException> { FxTiming().cycle }
        val (cycle, onBeat, unit) = FxTiming(2.0).copy(cycle = 3.0, cycleUnit = CycleUnit.STEP)
        assertEquals(Triple(3.0, true, CycleUnit.STEP), Triple(cycle, onBeat, unit), "copy and destructuring still compile")
        assertEquals(CycleLength.ONE_BAR, CycleLength.FOUR_BEATS, "the old name is an alias")
        assertEquals(CycleLength.TWO_BARS, CycleLength.EIGHT_BEATS)
    }
}
