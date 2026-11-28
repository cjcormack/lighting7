package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.Scantastic4Fixture
import uk.me.cormack.lighting7.fixture.dmx.ShowSoundLedBeamRingFixture
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Moving-head-fx plan P3: fine position changes no coarse byte. Path as it shipped
 * (`src/test/resources/fx/legacy/Path.fx.kts`) through [LegacyPositionTarget], a frozen copy of the
 * 8-bit `PositionTarget` write, against today's Path through today's [PositionTarget], on a head with
 * fine channels (a Beam Ring) and one without (a Scantastic head), at every phase (a spread or a
 * Direction only moves which phase a head reads), shape, blend and base. The coarse bytes are equal;
 * the fine bytes alone move.
 *
 * Two rows are not on the grid for a head with fine channels, each because the old byte was a rounding
 * rather than the value: MULTIPLY (meaningless on an axis), whose exact product can floor one step above
 * the old one taken of a truncated output, and a weight below 1, whose old weigh rounded to the nearest
 * byte where today's is exact. A Palette Steps crossing is a third: the old one rounded the coarse lerp.
 * Each is held to its own rule below; a coarse-only head writes the old byte.
 */
class PositionFineEquivalenceTest {

    private companion object {
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
        val PHASES: List<Double> = (0 until 384).map { it / 384.0 } + listOf(1e-12, 0.25 - 1e-12, 0.5 - 1e-12, 1.0 - 1e-12)
        val BASES: List<UByte> = listOf(128u, 37u, 250u)
        val MODES = listOf(BlendMode.OVERRIDE, BlendMode.ADDITIVE, BlendMode.MAX, BlendMode.MIN)
    }

    /** `PositionTarget.applyValueToFixture` and `FxBlend.positionAxis` as they were before fine position. */
    private object LegacyPositionTarget {
        fun axis(before: UByte, output: UByte, blend: BlendMode, weight: Double): UByte {
            val blended = when (blend) {
                BlendMode.OVERRIDE -> output
                BlendMode.ADDITIVE -> (before.toInt() + output.toInt() - 128).coerceIn(0, 255).toUByte()
                BlendMode.MULTIPLY -> ((before.toInt() * output.toInt()) / 255).toUByte()
                BlendMode.MAX -> maxOf(before, output)
                BlendMode.MIN -> minOf(before, output)
            }
            return if (weight >= 1.0) blended
            else (before.toInt() + (blended.toInt() - before.toInt()) * weight).roundToInt().coerceIn(0, 255).toUByte()
        }
    }

    /** Path's script as it shipped, compiled once. */
    private val legacyFactory: FxFactory by lazy {
        val text = checkNotNull(javaClass.classLoader.getResource("fx/legacy/Path.fx.kts")).readText()
        val (metadata, body) = FxFileLoader.parseFxFile(text)
        val compiled = FxScriptCompiler().compile(body, FxMode.valueOf(metadata.fxMode))
        assertTrue(compiled.isSuccess, "fx/legacy/Path compiles: ${compiled.diagnostics}")
        ScriptFxAdapter.createFactory(
            compiled, metadata.parameters.map(FxFileParameter::toParameterInfo), metadata.name, FxOutputType.valueOf(metadata.outputType),
        )
    }

    private fun legacyPath(params: Map<String, String>): Fx = legacyFactory(params, null, null)

    private fun grids(): List<Map<String, String>> = buildList {
        add(emptyMap())
        for (shape in listOf("CIRCLE", "FIGURE_8", "RANDOM")) {
            for ((centre, size) in listOf(("128" to "64"), ("40" to "100"), ("250" to "30"), ("128" to "255"), ("0" to "0"), ("77" to "3"))) {
                add(mapOf("shape" to shape, "panCentre" to centre, "tiltCentre" to centre, "panSize" to size, "tiltSize" to size))
            }
        }
        for (curve in EasingCurve.entries) {
            add(mapOf("shape" to "LINE", "startPan" to "10", "endPan" to "240", "startTilt" to "200", "endTilt" to "199", "curve" to curve.name))
        }
        add(mapOf("shape" to "LINE", "startPan" to "100", "endPan" to "101", "startTilt" to "0", "endTilt" to "255", "curve" to "LINEAR"))
    }

    private class Heads(val fine: GroupableFixture, val coarse: GroupableFixture, val tx: ControllerTransaction)

    private fun heads(): Heads {
        val universe = Universe(0, 0)
        val fixtures = Fixtures()
        fixtures.register {
            addController(MockDmxController(universe))
            addFixture(ShowSoundLedBeamRingFixture.Mode14Ch(universe, "beam", "Beam", 1))
            addFixture(Scantastic4Fixture.Mode12Ch(universe, "scan", "Scan", 100))
        }
        val tx = ControllerTransaction(fixtures.controllers)
        val withTx = fixtures.withTransaction(tx)
        return Heads(withTx.untypedGroupableFixture("beam"), withTx.untypedGroupableFixture("scan.scanner-0"), tx)
    }

    /** [head]'s pan and tilt after today's target writes [output] over a base of [base] (fine 0). */
    private fun written(head: GroupableFixture, base: UByte, output: FxOutput, mode: BlendMode, weight: Double): Pair<UByte, UByte> {
        val position = head as WithPosition
        position.pan.value = base
        position.tilt.value = base
        PositionFine.of(head).let { it.pan?.value = 0u; it.tilt?.value = 0u }
        PositionTarget(head.targetKey).applyValueToFixture(head, output, mode, weight)
        return position.pan.value!! to position.tilt.value!!
    }

    @Test
    fun `today's Path writes the coarse bytes the 8-bit Path wrote, on fine and coarse-only heads`() {
        val heads = heads()
        val failures = ArrayList<String>()
        for (params in grids()) {
            val old = legacyPath(params)
            val new = registry.createFx("Path", params)
            for (phase in PHASES) {
                val oldOut = old.calculate(phase, FxContext.SINGLE) as FxOutput.Position
                val newOut = new.calculate(phase, FxContext.SINGLE)
                for (base in BASES) for (mode in MODES) {
                    val expected = LegacyPositionTarget.axis(base, oldOut.pan, mode, 1.0) to LegacyPositionTarget.axis(base, oldOut.tilt, mode, 1.0)
                    for (head in listOf(heads.fine, heads.coarse)) {
                        val actual = written(head, base, newOut, mode, 1.0)
                        if (actual != expected && failures.size < 20) {
                            failures += "$params at $phase, base $base, $mode on ${head.targetKey}: old $expected, new $actual"
                        }
                    }
                }
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun `MULTIPLY and a partial weight floor the exact value on a fine head, and write the old byte on a coarse one`() {
        val heads = heads()
        val circle = registry.createFx("Path", mapOf("shape" to "CIRCLE", "panSize" to "100", "tiltSize" to "90"))
        val old = legacyPath(mapOf("shape" to "CIRCLE", "panSize" to "100", "tiltSize" to "90"))
        for (phase in PHASES) {
            val newOut = circle.calculate(phase, FxContext.SINGLE) as FxOutput.Position
            val oldOut = old.calculate(phase, FxContext.SINGLE) as FxOutput.Position
            for (base in BASES) for ((mode, weight) in listOf(BlendMode.MULTIPLY to 1.0, BlendMode.OVERRIDE to 0.5, BlendMode.ADDITIVE to 0.3)) {
                val exact = FxBlend.positionAxis(base.toDouble(), newOut.panExact, mode, weight)
                val sixteen = floor(exact * 256).toInt()
                val beam = heads.fine as ShowSoundLedBeamRingFixture.Mode14Ch
                val (pan, _) = written(beam, base, newOut, mode, weight)
                assertEquals(sixteen, pan.toInt() * 256 + beam.panFine.value!!.toInt(), "$mode at $weight, phase $phase: the exact value, floored")
                val oldPan = LegacyPositionTarget.axis(base, oldOut.pan, mode, weight).toInt()
                assertTrue(kotlin.math.abs(pan.toInt() - oldPan) <= 1, "$mode at $weight, phase $phase: $pan against the old $oldPan")
                val (coarsePan, _) = written(heads.coarse, base, newOut, mode, weight)
                assertEquals(oldPan, coarsePan.toInt(), "$mode at $weight, phase $phase: a coarse-only head writes the old byte")
            }
        }
    }

    /** Two position steps, each the same palette on every head. */
    private class TwoPositions(val from: Pair<UByte, UByte>, val to: Pair<UByte, UByte>) : StepList {
        override val size = 2
        override fun valueFor(index: Int, fixture: GroupableFixture, attribute: String) =
            (if (index == 0) from else to).let { (pan, tilt) -> CueAssignmentResolver.AttributeValue.Position(pan, tilt) }
    }

    @Test
    fun `a Steps crossing writes the old rounded byte on a coarse-only head, and the exact crossing on a fine head`() {
        val heads = heads()
        val beam = heads.fine as ShowSoundLedBeamRingFixture.Mode14Ch
        val crossings = listOf((10u.toUByte() to 200u.toUByte()) to (20u.toUByte() to 7u.toUByte()), (0u.toUByte() to 255u.toUByte()) to (255u.toUByte() to 0u.toUByte()), (100u.toUByte() to 100u.toUByte()) to (101u.toUByte() to 99u.toUByte()))
        val blends = (1 until 200).map { it / 200.0 } + listOf(0.55, 0.5, 1e-9, 1 - 1e-9)
        for ((from, to) in crossings) for (blend in blends) for (base in BASES) for ((mode, weight) in listOf(BlendMode.OVERRIDE to 1.0, BlendMode.MAX to 1.0, BlendMode.OVERRIDE to 0.5)) {
            val output = FxOutput.Steps(0, 1, blend, TwoPositions(from, to))
            val oldPan = LegacyPositionTarget.axis(base, lerpByte(from.first, to.first, blend), mode, weight)
            val oldTilt = LegacyPositionTarget.axis(base, lerpByte(from.second, to.second, blend), mode, weight)
            val at = "$from to $to at $blend, base $base, $mode at $weight"
            assertEquals(oldPan to oldTilt, written(heads.coarse, base, output, mode, weight), "$at: a coarse-only head writes the old byte")

            val (pan, tilt) = written(beam, base, output, mode, weight)
            for ((axis, coarse, fine, old, ends) in listOf(
                Axis("pan", pan, beam.panFine.value!!, oldPan, from.first to to.first),
                Axis("tilt", tilt, beam.tiltFine.value!!, oldTilt, from.second to to.second),
            )) {
                val crossing = ends.first.toDouble() + (ends.second.toDouble() - ends.first.toDouble()) * blend
                val sixteen = floor(FxBlend.positionAxis(base.toDouble(), crossing, mode, weight) * 256).toInt()
                assertEquals(sixteen, coarse.toInt() * 256 + fine.toInt(), "$at, $axis: the exact crossing to the fine step")
                assertTrue(kotlin.math.abs(coarse.toInt() - old.toInt()) <= 1, "$at, $axis: $coarse against the old $old")
            }
        }
        val output = FxOutput.Steps(0, 1, 0.55, TwoPositions(10u.toUByte() to 10u.toUByte(), 20u.toUByte() to 20u.toUByte()))
        assertEquals(16u.toUByte() to 16u.toUByte(), written(heads.coarse, 128u, output, BlendMode.OVERRIDE, 1.0))
        assertEquals(15u.toUByte() to 15u.toUByte(), written(beam, 128u, output, BlendMode.OVERRIDE, 1.0))
        assertEquals(128, beam.panFine.value!!.toInt())
    }

    private data class Axis(val name: String, val coarse: UByte, val fine: UByte, val old: UByte, val ends: Pair<UByte, UByte>)

    @Test
    fun `an 8-bit output writes fine 0, and Around the centre keeps the fine underneath`() {
        val beam = heads().fine as ShowSoundLedBeamRingFixture.Mode14Ch
        beam.pan.value = 90u
        beam.panFine.value = 200u
        beam.tilt.value = 40u
        beam.tiltFine.value = 17u
        PositionTarget("beam").applyValueToFixture(beam, FxOutput.Position(128u, 128u), BlendMode.ADDITIVE, 1.0)
        assertEquals(listOf(90, 200, 40, 17), listOf(beam.pan.value, beam.panFine.value, beam.tilt.value, beam.tiltFine.value).map { it!!.toInt() })

        PositionTarget("beam").applyValueToFixture(beam, FxOutput.Position(100u, 60u), BlendMode.OVERRIDE, 1.0)
        assertEquals(listOf(100, 0, 60, 0), listOf(beam.pan.value, beam.panFine.value, beam.tilt.value, beam.tiltFine.value).map { it!!.toInt() })
    }
}
