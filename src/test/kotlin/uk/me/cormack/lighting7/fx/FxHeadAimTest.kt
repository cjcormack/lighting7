package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.ShowSoundLedBeamRingFixture
import uk.me.cormack.lighting7.show.AimPlacement
import uk.me.cormack.lighting7.show.AimSolution
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.StagePoint
import uk.me.cormack.lighting7.show.aimAt
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Moving-head FX plan D10–D12: an FX knows its head, aims it at a stage point through the aim
 * solver, stays on one solution along a path, follows a re-hang, and Stage Path traces points with
 * no pan flip. Four Beam Rings (pan 0–540°, tilt 0–180°, both with fine) hung on a bar 4 m up.
 */
class FxHeadAimTest {

    private companion object {
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
        val KEYS = listOf("ring-1", "ring-2", "ring-3", "ring-4")
    }

    private val universe = Universe(0, 0)

    private class Rig(val fixtures: Fixtures, val engine: FxEngine, val placements: MutableMap<String, AimPlacement>) {
        fun ring(key: String): ShowSoundLedBeamRingFixture.Mode14Ch =
            fixtures.withTransaction(ControllerTransaction(fixtures.controllers)).fixture(key)
    }

    private fun hung(x: Double) = AimPlacement(StagePoint(x, 0.0, 4.0), null, 180.0, null)

    private fun register(fixtures: Fixtures, order: List<String>) {
        fixtures.register {
            addController(MockDmxController(universe))
            val rings = KEYS.mapIndexed { i, key -> addFixture(ShowSoundLedBeamRingFixture.Mode14Ch(universe, key, key, 1 + i * 14)) }
            createGroup<ShowSoundLedBeamRingFixture.Mode14Ch>("rings") { addSpread(order.map { key -> rings[KEYS.indexOf(key)] }) }
        }
    }

    private fun rig(): Rig {
        val fixtures = Fixtures()
        register(fixtures, KEYS)
        val placements = KEYS.withIndex().associateTo(HashMap()) { (i, key) -> key to hung(-1.5 + i) }
        val store = ProgrammerStore()
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = SpeedMasterBank(),
            programmerStore = store,
            layerResolver = LayerResolver(CueAssignmentResolver(), store),
            headPlacements = { placements[it] },
        )
        return Rig(fixtures, engine, placements)
    }

    private fun tick(n: Long) = MasterClock.ClockTick(n, 0, n.toInt(), 0.0, 1_000_000L + n * 20L)

    private fun groupFx(fx: Fx) = FxInstance(fx, PositionTarget(FxTargetRef.group("rings")), FxTiming(cycle = CycleLength.ONE_BEAT))

    private fun contexts(rig: Rig, effect: FxInstance): Map<String, FxContext> =
        rig.engine.paintedHeads(effect).associate { it.key to it.context }

    /** Fine steps of a 16-bit axis an exact value lands on. */
    private fun sixteen(exact: Double) = (exact * 256).toInt()

    @Test
    fun `each member's context names its head`() {
        val rig = rig()
        val contexts = contexts(rig, groupFx(StandardHold))
        assertEquals(KEYS, contexts.values.map { it.head!!.fixtureKey })
        assertTrue(contexts.values.all { it.head!!.elementKey == null })
    }

    @Test
    fun `a direct fixture FX has its head too`() {
        val rig = rig()
        val effect = FxInstance(StandardHold, PositionTarget("ring-2"), FxTiming(cycle = CycleLength.ONE_BEAT))
        assertEquals("ring-2", rig.engine.paintedHeads(effect).single().context.head!!.fixtureKey)
    }

    @Test
    fun `a per-head table keyed by fixture survives a group reorder`() {
        val rig = rig()
        val counter = PerHeadCounter()
        rig.engine.addFx(groupFx(counter))
        rig.engine.processBeatTick(tick(0))
        val before = counter.indices.toMap()

        register(rig.fixtures, KEYS.reversed())
        rig.engine.processBeatTick(tick(1))

        assertEquals(KEYS.associateWith { 2 }, counter.counts, "every head's own entry counted both passes")
        assertEquals(KEYS.associateWith { KEYS.size - 1 - before.getValue(it) }, counter.indices, "while each memberIndex moved")
    }

    @Test
    fun `aimAt answers what the aim solver writes, to the fine step`() {
        val rig = rig()
        val head = contexts(rig, groupFx(StandardHold)).getValue("ring-1").head!!
        val point = StagePoint(0.3, 3.0, 1.2)
        val ring = rig.fixtures.fixture<ShowSoundLedBeamRingFixture.Mode14Ch>("ring-1")
        val rig1 = AimRig.of(ring) as AimRig
        val placement = rig.placements.getValue("ring-1")
        val expected = aimAt(placement.world!!, null, 180.0, point, rig1.panAxis, rig1.tiltAxis, null, rig1.signed(rig1.current(rig.fixtures)))
        val solved = rig1.exactOf(expected as AimSolution.Aimed)

        val aim = assertNotNull(head.aimAt(point.x, point.y, point.z))
        assertEquals(sixteen(solved.pan), sixteen(aim.pan))
        assertEquals(sixteen(solved.tilt), sixteen(aim.tilt))
    }

    @Test
    fun `a point out of reach answers null and an unplaced head has no aim`() {
        val rig = rig()
        val heads = contexts(rig, groupFx(StandardHold))
        // Tilt 0–180° on a hung head reaches the lower half only: straight up is out of reach.
        assertNull(heads.getValue("ring-1").head!!.aimAt(-1.5, 0.0, 9.0))
        rig.placements.remove("ring-2")
        assertNull(heads.getValue("ring-2").head!!.aimAt(0.0, 3.0, 1.0))
    }

    @Test
    fun `a head re-hung mid-run aims from its new place`() {
        val rig = rig()
        val head = contexts(rig, groupFx(StandardHold)).getValue("ring-3").head!!
        val first = assertNotNull(head.aimAt(0.0, 3.0, 1.0))
        rig.placements["ring-3"] = AimPlacement(StagePoint(3.0, 0.0, 4.0), null, 180.0, null)
        val moved = assertNotNull(head.aimAt(0.0, 3.0, 1.0))
        assertTrue(abs(moved.pan - first.pan) > 1.0, "pan follows the head to its new place: $first → $moved")
    }

    @Test
    fun `with no near an aim stays nearest its previous answer`() {
        val rig = rig()
        val head = contexts(rig, groupFx(StandardHold)).getValue("ring-1").head!!
        val ring = rig.fixtures.fixture<ShowSoundLedBeamRingFixture.Mode14Ch>("ring-1")
        val rig1 = AimRig.of(ring) as AimRig
        val first = assertNotNull(head.aimAt(-1.5, 3.0, 1.0))
        // The other family: pan half a turn (85 of 255 over 540°) away, tilt mirrored about its centre.
        val halfTurn = 255.0 * 180.0 / 540.0
        val other = FxAim(if (first.pan + halfTurn <= 255.0) first.pan + halfTurn else first.pan - halfTurn, 255.0 - first.tilt)
        val forced = assertNotNull(head.aimAt(-1.5, 3.0, 1.0, near = other))
        assertTrue(abs(forced.pan - first.pan) > 40.0, "near chose the other family: $first, $forced")
        val next = assertNotNull(head.aimAt(-1.4, 3.0, 1.0))
        assertTrue(abs(next.pan - forced.pan) < 2.0, "stays on the forced family: $forced → $next")
        assertTrue(abs(rig1.signed(next).tiltDeg - rig1.signed(forced).tiltDeg) < 5.0)
    }

    @Test
    fun `Stage Path traces a 2 m S on a cloth 3 m off with no flip and no step over a fine unit`() {
        val rig = rig()
        val path = registry.createFx(
            "StagePath",
            mapOf("shape" to "SPLINE", "points" to "1 3 3; -1 3 2.5; 1 3 1.5; -1 3 1", "curve" to "LINEAR"),
        )
        val effect = groupFx(path)
        val contexts = contexts(rig, effect)
        val frames = 60_000
        for (key in listOf("ring-1", "ring-4")) {
            val context = contexts.getValue(key)
            val outputs = (0..frames).map { path.calculate(it.toDouble() / frames, context) as FxOutput.Position }
            val pans = outputs.map { sixteen(it.panExact) }
            val tilts = outputs.map { sixteen(it.tiltExact) }
            val worstPan = pans.zipWithNext { a, b -> abs(b - a) }.max()
            val worstTilt = tilts.zipWithNext { a, b -> abs(b - a) }.max()
            assertTrue(worstPan <= 1, "$key pan never steps more than one fine unit a frame: $worstPan")
            assertTrue(worstTilt <= 1, "$key tilt never steps more than one fine unit a frame: $worstTilt")
            assertTrue(pans.max() - pans.min() < 256 * 64, "$key pan stays on one family: ${pans.min()}..${pans.max()}")
        }
    }

    @Test
    fun `Stage Path holds where a head cannot reach and the preview says so`() {
        val rig = rig()
        // Above every head: tilt 0–180° on a hung head cannot look up.
        val path = registry.createFx("StagePath", mapOf("points" to "0 0 8; 0 1 8"))
        val effect = groupFx(path)
        assertEquals(FxOutput.Hold, path.calculate(0.5, contexts(rig, effect).getValue("ring-1")))

        val clock = FxSampleClock(ticks = { 1_000L }, msPerTicks = { 20.0 }, rateScales = { 1.0 })
        val samples = rig.engine.sampler { registry.createFx(it.fxTypeId, it.effect.parameters) }
            .sampleAt(listOf(effect), FxSampleRequest.Include.ONLY, null, clock, DoubleArray(24) { it * 20.0 }, 20.0)
        val row = samples.attribute("position")!!.row("ring-1")!!
        assertEquals(listOf(FxWheelNote.OutOfReach), row.fx.single().notes)
        assertEquals(listOf(0..23), row.fx.single().holding)
    }

    @Test
    fun `a preview's aims leave the stage's memory alone`() {
        val rig = rig()
        val path = registry.createFx("StagePath", mapOf("points" to "-1 3 1; 1 3 1"))
        val effect = groupFx(path)
        val clock = FxSampleClock(ticks = { 1_000L }, msPerTicks = { 20.0 }, rateScales = { 1.0 })
        rig.engine.sampler { registry.createFx(it.fxTypeId, it.effect.parameters) }
            .sampleAt(listOf(effect), FxSampleRequest.Include.ONLY, null, clock, DoubleArray(24) { it * 20.0 }, 20.0)
        assertNull(effect.aimMemory.last("ring-1"))
    }

    @Test
    fun `a head's key is its element's where it has one`() {
        assertEquals("pod.cell-2", FxHead("pod", "pod.cell-2", null, AimMemory()).key)
        assertEquals("pod", FxHead("pod", null, null, AimMemory()).key)
    }

    @Test
    fun `Stage Path on one fixture aims, and its preview says where it cannot reach`() {
        val rig = rig()
        val clock = FxSampleClock(ticks = { 1_000L }, msPerTicks = { 20.0 }, rateScales = { 1.0 })
        val sampler = rig.engine.sampler { registry.createFx(it.fxTypeId, it.effect.parameters) }
        fun row(points: String): FxRowOutput {
            val effect = FxInstance(registry.createFx("StagePath", mapOf("points" to points)), PositionTarget("ring-2"), FxTiming(cycle = CycleLength.ONE_BEAT))
            return sampler.sampleAt(listOf(effect), FxSampleRequest.Include.ONLY, null, clock, DoubleArray(24) { it * 20.0 }, 20.0)
                .attribute("position")!!.row("ring-2")!!.fx.single()
        }
        val reached = row("-1 3 1; 1 3 1")
        assertTrue(reached.holding.isEmpty(), "a reachable path paints: ${reached.holding}")
        // Its one sample-long swing from the path's end back to its start is beyond any pan.
        assertEquals(listOf(FxWheelNote.PositionTooFast("PAN", 807, 20)), reached.notes)
        assertEquals(listOf(FxWheelNote.OutOfReach), row("0 0 8; 0 1 8").notes)
    }

    @Test
    fun `an unplaced head holds without an out-of-reach note`() {
        val rig = rig()
        rig.placements.remove("ring-1")
        val effect = groupFx(registry.createFx("StagePath", mapOf("points" to "-1 3 1; 1 3 1")))
        val clock = FxSampleClock(ticks = { 1_000L }, msPerTicks = { 20.0 }, rateScales = { 1.0 })
        val row = rig.engine.sampler { registry.createFx(it.fxTypeId, it.effect.parameters) }
            .sampleAt(listOf(effect), FxSampleRequest.Include.ONLY, null, clock, DoubleArray(24) { it * 20.0 }, 20.0)
            .attribute("position")!!.row("ring-1")!!.fx.single()
        assertEquals(listOf(0..23), row.holding)
        assertTrue(row.notes.isEmpty(), "no note for a head that cannot aim at all: ${row.notes}")
    }

    @Test
    fun `a split-off copy's head answers from the copy's own memory`() {
        val rig = rig()
        val effect = groupFx(StandardHold)
        val copy = rig.engine.headCopies(effect).first { it.target.targetKey == "ring-1" }
        val head = copy.splitMember!!.context.head!!
        assertNotNull(head.aimAt(-1.5, 3.0, 1.0))
        assertNotNull(copy.aimMemory.last("ring-1"))
        assertNull(effect.aimMemory.last("ring-1"))
        assertEquals(contexts(rig, effect).getValue("ring-1").head, head, "a head is equal to its rebound self")
    }

    /** A position FX that holds the centre. */
    private object StandardHold : Fx {
        override val name = "Hold"
        override val outputType = FxOutputType.POSITION
        override fun calculate(phase: Double, context: FxContext): FxOutput = FxOutput.Position(128u, 128u)
    }

    /** A stateful FX that counts its passes per head, keyed as the guide says. */
    private class PerHeadCounter : StatefulFx {
        override val name = "Counter"
        override val outputType = FxOutputType.POSITION
        val counts = HashMap<String, Int>()
        val indices = HashMap<String, Int>()
        override fun calculateStateful(tick: MasterClock.ClockTick, deltaMs: Long, context: FxContext): FxOutput {
            val key = context.head!!.key
            counts[key] = (counts[key] ?: 0) + 1
            indices[key] = context.memberIndex
            return FxOutput.Position(128u, 128u)
        }
    }
}
