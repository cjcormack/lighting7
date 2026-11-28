package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.ChannelChange
import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.dmx.ShowSoundLedBeamRingFixture
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Moving-head-fx plan D6–D8: a position FX writes a head's fine pan and tilt, Path moves in exact
 * steps, a programmer fine entry holds a position FX back, and a cue crossfade moves a head's
 * position and fine rows as one 16-bit value per axis. A Beam Ring at channel 1: pan 1, pan fine 2,
 * tilt 3, tilt fine 4.
 */
class PositionFineTest {

    private companion object {
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
    }

    private val universe = Universe(0, 0)

    private class Rig(val controller: MockDmxController, val fixtures: Fixtures, val engine: FxEngine)

    private fun rig(): Rig {
        val controller = MockDmxController(universe)
        val fixtures = Fixtures()
        fixtures.register {
            addController(controller)
            addFixture(ShowSoundLedBeamRingFixture.Mode14Ch(universe, "beam", "Beam", 1))
        }
        val programmerStore = ProgrammerStore()
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = SpeedMasterBank(),
            programmerStore = programmerStore,
            layerResolver = LayerResolver(CueAssignmentResolver(), programmerStore),
        )
        return Rig(controller, fixtures, engine)
    }

    private fun tick(n: Long) = MasterClock.ClockTick(
        tickNumber = n, beatNumber = 0, tickInBeat = n.toInt(), phase = 0.0,
        timestampMs = 1_000_000L + n * 20L,
    )

    private fun Rig.channels(): List<Int> = (1..4).map { controller.currentValues[it]?.toInt() ?: 0 }

    private fun Rig.beam(): ShowSoundLedBeamRingFixture.Mode14Ch = fixtures.fixture("beam")

    /** A position FX that holds one exact place. */
    private fun holding(pan: Double, tilt: Double) = object : Fx {
        override val name = "Hold"
        override val outputType = FxOutputType.POSITION
        override fun calculate(phase: Double, context: FxContext): FxOutput = FxOutput.Position.exact(pan, tilt)
    }

    @Test
    fun `a slow Path on a Beam Ring writes a smooth 16-bit ramp`() {
        val fixtures = Fixtures()
        fixtures.register {
            addController(MockDmxController(universe))
            addFixture(ShowSoundLedBeamRingFixture.Mode14Ch(universe, "beam", "Beam", 1))
        }
        val beam = fixtures.withTransaction(ControllerTransaction(fixtures.controllers)).fixture<ShowSoundLedBeamRingFixture.Mode14Ch>("beam")
        val path = registry.createFx(
            "Path", mapOf("shape" to "LINE", "startPan" to "100", "endPan" to "102", "startTilt" to "60", "endTilt" to "60", "curve" to "LINEAR"),
        )
        val target = PositionTarget("beam")
        val pans = (0..1024).map { i ->
            target.applyValueToFixture(beam, path.calculate(i / 1024.0, FxContext.SINGLE), BlendMode.OVERRIDE, 1.0)
            beam.pan.value!!.toInt() * 256 + beam.panFine.value!!.toInt()
        }
        assertEquals(100 * 256, pans.first())
        assertEquals(102 * 256, pans.last())
        val steps = pans.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it in 0..1 }, "every frame moves at most one fine step, never back: ${steps.distinct()}")
        assertEquals(60, beam.tilt.value!!.toInt())
        assertEquals(0, beam.tiltFine.value!!.toInt())
    }

    @Test
    fun `a position FX lands on the fine channels`() {
        val rig = rig()
        rig.engine.addFx(FxInstance(holding(100.25, 60.75), PositionTarget("beam"), FxTiming(cycle = CycleLength.ONE_BEAT)))
        rig.engine.processBeatTick(tick(0))
        assertEquals(listOf(100, 64, 60, 192), rig.channels())
    }

    @Test
    fun `a programmer fine entry holds a Path back, and lands under the position below`() {
        val rig = rig()
        rig.engine.addFx(FxInstance(holding(200.5, 20.5), PositionTarget("beam"), FxTiming(cycle = CycleLength.ONE_BEAT)))
        rig.engine.processBeatTick(tick(0))
        assertEquals(listOf(200, 128, 20, 128), rig.channels(), "the FX paints")

        rig.engine.programmer.writeAttribute(ProgrammerOwner.WEB, rig.beam(), "panFine", CueAssignmentResolver.AttributeValue.Slider(77u))
        rig.engine.processBeatTick(tick(1))
        assertEquals(listOf(128, 77, 128, 0), rig.channels(), "held back: the baseline's coarse, the programmer's fine")
        assertTrue("position" in rig.engine.programmerSuppression()["beam"].orEmpty())
    }

    @Test
    fun `Around the centre keeps a cue's fine rows`() {
        val rig = rig()
        fun row(attribute: String, category: AttributeCategory, value: CueAssignmentResolver.AttributeValue) =
            CueAssignmentResolver.Assignment(
                cueId = 1, priority = 1, fadeWeight = 1.0, targetKey = "beam", targetIsGroup = false,
                attribute = attribute, category = category, value = value,
            )
        rig.engine.layerResolver.applyAssignments(listOf(
            row("position", AttributeCategory.PAN, CueAssignmentResolver.AttributeValue.Position(90u, 40u)),
            row("panFine", AttributeCategory.PAN_FINE, CueAssignmentResolver.AttributeValue.Slider(200u)),
            row("tiltFine", AttributeCategory.TILT_FINE, CueAssignmentResolver.AttributeValue.Slider(17u)),
        ))
        rig.engine.addFx(FxInstance(holding(128.0, 128.5), PositionTarget("beam"), FxTiming(cycle = CycleLength.ONE_BEAT), blendMode = BlendMode.ADDITIVE))
        rig.engine.processBeatTick(tick(0))
        assertEquals(listOf(90, 200, 40, 17 + 128), rig.channels())
    }

    @Test
    fun `a faded publish of a position fades each axis as one 16-bit value`() {
        val rig = rig()
        val tx = ControllerTransaction(rig.fixtures.controllers)
        val beam = rig.fixtures.withTransaction(tx).fixture<ShowSoundLedBeamRingFixture.Mode14Ch>("beam")
        PositionTarget("beam").resetToFallback(beam, FxOutput.Position.exact(101.0, 60.5), 1000, EasingCurve.LINEAR)
        tx.apply()
        assertEquals(
            listOf(ChannelChange(101u, 1000, EasingCurve.LINEAR, ChannelChange.Fine(2, 0u))),
            rig.controller.changesTo(1),
        )
        assertEquals(
            listOf(ChannelChange(60u, 1000, EasingCurve.LINEAR, ChannelChange.Fine(4, 128u))),
            rig.controller.changesTo(3),
        )
        assertEquals(listOf(101, 0, 60, 128), rig.channels())
    }

    @Test
    fun `a crossfade between two aimed positions moves each axis as one 16-bit value`() {
        val resolver = CueAssignmentResolver()
        fun rows(cueId: Int, priority: Int, weight: Double, pan: Int, panFine: Int, tilt: Int, tiltFine: Int) = listOf(
            CueAssignmentResolver.Assignment(
                cueId = cueId, priority = priority, fadeWeight = weight, targetKey = "beam", targetIsGroup = false,
                attribute = "position", category = AttributeCategory.PAN,
                value = CueAssignmentResolver.AttributeValue.Position(pan.toUByte(), tilt.toUByte()),
            ),
            CueAssignmentResolver.Assignment(
                cueId = cueId, priority = priority, fadeWeight = weight, targetKey = "beam", targetIsGroup = false,
                attribute = "panFine", category = AttributeCategory.PAN_FINE,
                value = CueAssignmentResolver.AttributeValue.Slider(panFine.toUByte()),
            ),
            CueAssignmentResolver.Assignment(
                cueId = cueId, priority = priority, fadeWeight = weight, targetKey = "beam", targetIsGroup = false,
                attribute = "tiltFine", category = AttributeCategory.TILT_FINE,
                value = CueAssignmentResolver.AttributeValue.Slider(tiltFine.toUByte()),
            ),
        )

        fun sixteenAt(t: Double): Pair<Int, Int> {
            val composed = resolver.resolveIndexed(rows(1, 1, 1.0, pan = 100, panFine = 200, tilt = 90, tiltFine = 10) +
                rows(2, 2, t, pan = 104, panFine = 50, tilt = 87, tiltFine = 240))["beam"]!!
            val position = composed["position"] as CueAssignmentResolver.AttributeValue.Position
            val panFine = (composed["panFine"] as CueAssignmentResolver.AttributeValue.Slider).value.toInt()
            val tiltFine = (composed["tiltFine"] as CueAssignmentResolver.AttributeValue.Slider).value.toInt()
            return position.pan.toInt() * 256 + panFine to position.tilt.toInt() * 256 + tiltFine
        }

        val frames = (0..400).map { sixteenAt(it / 400.0) }
        assertEquals(100 * 256 + 200 to 90 * 256 + 10, frames.first())
        assertEquals(104 * 256 + 50 to 87 * 256 + 240, frames.last())
        val pans = frames.map { it.first }
        val tilts = frames.map { it.second }
        assertTrue(pans.zipWithNext().all { (a, b) -> b >= a }, "pan never steps back")
        assertTrue(tilts.zipWithNext().all { (a, b) -> b <= a }, "tilt never steps back")
        assertTrue(pans.zipWithNext().all { (a, b) -> b - a <= 3 }, "pan moves smoothly")
    }

    @Test
    fun `a crossfade with a fine row on one side only blends from or to fine 0`() {
        val resolver = CueAssignmentResolver()
        fun position(cueId: Int, priority: Int, weight: Double, pan: Int) = CueAssignmentResolver.Assignment(
            cueId = cueId, priority = priority, fadeWeight = weight, targetKey = "beam", targetIsGroup = false,
            attribute = "position", category = AttributeCategory.PAN,
            value = CueAssignmentResolver.AttributeValue.Position(pan.toUByte(), 90u),
        )
        fun panFine(cueId: Int, priority: Int, weight: Double, fine: Int) = CueAssignmentResolver.Assignment(
            cueId = cueId, priority = priority, fadeWeight = weight, targetKey = "beam", targetIsGroup = false,
            attribute = "panFine", category = AttributeCategory.PAN_FINE,
            value = CueAssignmentResolver.AttributeValue.Slider(fine.toUByte()),
        )
        fun panAt(rows: List<CueAssignmentResolver.Assignment>): Int {
            val composed = resolver.resolveIndexed(rows)["beam"]!!
            val coarse = (composed["position"] as CueAssignmentResolver.AttributeValue.Position).pan.toInt()
            return coarse * 256 + ((composed["panFine"] as? CueAssignmentResolver.AttributeValue.Slider)?.value?.toInt() ?: 0)
        }

        val into = (0..400).map { i ->
            val t = i / 400.0
            panAt(listOf(position(1, 1, 1.0, 100), position(2, 2, t, 101), panFine(2, 2, t, 128)))
        }
        assertEquals(100 * 256, into.first())
        assertEquals(101 * 256 + 128, into.last())
        assertTrue(into.zipWithNext().all { (a, b) -> b - a in 0..1 }, "into a fine row: smooth, never back")

        val outOf = (0 until 400).map { i ->
            val t = i / 400.0
            panAt(listOf(position(1, 1, 1.0, 101), panFine(1, 1, 1.0, 128), position(2, 2, t, 103)))
        }
        assertEquals(101 * 256 + 128, outOf.first())
        assertTrue(outOf.zipWithNext().all { (a, b) -> b - a in 0..2 }, "out of a fine row: smooth, never back")
        assertTrue(outOf.last() >= 103 * 256 - 2, "ends at the incoming position's fine 0: ${outOf.last()}")
    }

    @Test
    fun `provenance and the key stack name a running position FX on a fine key`() {
        val rig = rig()
        rig.engine.layerResolver.applyAssignments(listOf(
            CueAssignmentResolver.Assignment(
                cueId = 1, priority = 1, fadeWeight = 1.0, targetKey = "beam", targetIsGroup = false,
                attribute = "panFine", category = AttributeCategory.PAN_FINE, value = CueAssignmentResolver.AttributeValue.Slider(200u),
            ),
        ))
        val fxId = rig.engine.addFx(FxInstance(holding(100.0, 60.0), PositionTarget("beam"), FxTiming(cycle = CycleLength.ONE_BEAT)))

        val entry = rig.engine.provenance.compute().single { it.targetKey == "beam" && it.attribute == "panFine" }
        assertEquals(ProvenanceSource.FX, entry.source)
        assertEquals(fxId, entry.fxId)

        val fx = rig.engine.provenance.keyStack("beam", "panFine")!!.layers.single { it.kind == KeyStackLayer.Kind.FX }
        assertEquals(fxId, fx.effect?.id)
        assertTrue(fx.onStage)
        assertEquals(false, fx.heldBack)

        rig.engine.programmer.writeAttribute(ProgrammerOwner.WEB, rig.beam(), "panFine", CueAssignmentResolver.AttributeValue.Slider(77u))
        val held = rig.engine.provenance.keyStack("beam", "panFine")!!.layers.single { it.kind == KeyStackLayer.Kind.FX }
        assertTrue(held.heldBack)
        assertEquals(false, held.onStage)
        assertEquals(
            ProvenanceSource.PROGRAMMER,
            rig.engine.provenance.compute().single { it.targetKey == "beam" && it.attribute == "panFine" }.source,
        )
    }
}
