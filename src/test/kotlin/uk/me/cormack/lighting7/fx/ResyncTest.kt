package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.runBlocking
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.models.SpeedMasterSource
import uk.me.cormack.lighting7.show.Fixtures
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Resync restarts every beat FX on a master from the top of its cycle (beat-timing D6), on the beat
 * nearest the press, and a follower's with its leader, on the follower's own nearest beat.
 *
 * The chase is a two-colour Cut Colour Cycle over two beats: red for the beat from its phase 0, then
 * blue. Master 1 is driven a tick at a time at 120 BPM, its beats on ticks 1, 25, 49 …; the ½
 * follower's beats fall on master 1's ticks 1, 49, 97 ….
 */
class ResyncTest {
    private val universe = Universe(0, 0)
    private val master1 = UUID.nameUUIDFromBytes("master-1".toByteArray())
    private val half = UUID.nameUUIDFromBytes("half".toByteArray())

    private class Rig(val controller: MockDmxController, val engine: FxEngine, val bank: SpeedMasterBank) {
        val beats = HashMap<UUID, MutableList<Long>>()
        val red: Boolean get() = (controller.currentValues[2]?.toInt() ?: 0) > 127
        fun clock(uuid: UUID) = bank.clockFor(bank.slotFor(uuid))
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
        bank.load(
            listOf(
                SpeedMasterSnapshot(master1, 1, "Master 1", 120.0, SpeedMasterSource.MANUAL),
                SpeedMasterSnapshot(half, 2, "Half", 60.0, SpeedMasterSource.MANUAL, null, 1, 2, master1),
            ),
        )
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = bank,
            programmerStore = programmer,
            layerResolver = LayerResolver(CueAssignmentResolver(), programmer),
        )
        val rig = Rig(controller, engine, bank)
        for (uuid in listOf(master1, half)) {
            val clock = rig.clock(uuid)
            val fanOut = clock.onBeat
            clock.onBeat = { beat ->
                rig.beats.getOrPut(uuid) { ArrayList() } += bank.master1().currentTick.tickNumber
                fanOut?.invoke(beat)
            }
        }
        return rig
    }

    private fun Rig.at(n: Long) {
        val clock = bank.master1()
        clock.driveTo(n, 1_000_000L + n * 20L)
        clock.onTick?.invoke()
        runBlocking { engine.processBeatTickSuspend(bank.snapshotFrame()) }
    }

    private fun Rig.runTo(from: Long, to: Long) {
        for (n in from..to) at(n)
    }

    private fun Rig.chase(start: FxStart, master: UUID): FxInstance {
        val fx = FxInstance(
            FxSamplerParityTest.registry.createFx("ColourCycle", mapOf("colours" to "#ff0000,#0000ff", "between" to "CUT")),
            ColourTarget(FxTargetRef.fixture("hex")),
            FxTiming(cycle = 2.0),
            BlendMode.OVERRIDE,
        )
        fx.speedMasterUuid = master
        fx.updateDynamics { it.copy(start = start) }
        engine.addFx(fx)
        return fx
    }

    /** Master 1's ticks after [from], to [to], at which the chase changed colour. */
    private fun Rig.stepTicks(from: Long, to: Long): List<Long> {
        val steps = ArrayList<Long>()
        var last = red
        for (n in from + 1..to) {
            at(n)
            if (red != last) steps += n
            last = red
        }
        return steps
    }

    @Test
    fun `a press puts the origin on the nearest beat`() {
        val rig = newRig()
        rig.runTo(1, 36)
        rig.bank.resync(null)
        assertEquals(25L, rig.clock(master1).originTick, "half a beat in, the beat just gone")
        rig.at(37)
        rig.bank.resync(master1)
        assertEquals(49L, rig.clock(master1).originTick, "from half way, the beat to come")
    }

    @Test
    fun `a FREE chase restarts on the press and steps on its master's beats`() {
        val rig = newRig()
        rig.chase(FxStart.FREE, master1)
        rig.runTo(1, 30)
        assertTrue(!rig.red, "its second beat")
        rig.bank.resync(master1)
        rig.at(31)
        assertTrue(rig.red, "back to its first colour")
        val steps = rig.stepTicks(31, 200)
        assertEquals(listOf(49L, 73L, 97L, 121L, 145L, 169L, 193L), steps)
        assertTrue(steps.all { it in rig.beats.getValue(master1) })
    }

    @Test
    fun `a press just ahead of a beat restarts the chase on that beat`() {
        val rig = newRig()
        rig.chase(FxStart.FREE, master1)
        rig.runTo(1, 37)
        rig.bank.resync(master1)
        assertEquals(listOf(49L, 73L, 97L), rig.stepTicks(37, 100), "blue to the beat, then red from it")
    }

    @Test
    fun `an anchored chase re-anchors on the press`() {
        val rig = newRig()
        rig.runTo(1, 37)
        val fx = rig.chase(FxStart.NEXT_BEAT, master1)
        rig.runTo(38, 80)
        assertEquals(49L, fx.anchorTick)
        assertTrue(!rig.red, "its second beat from its anchor")
        rig.bank.resync(master1)
        rig.at(81)
        assertTrue(rig.red, "its first colour from the press")
        assertEquals(listOf(97L, 121L), rig.stepTicks(81, 130))
    }

    @Test
    fun `a chase started after the press counts from its own anchor`() {
        val rig = newRig()
        rig.runTo(1, 30)
        rig.bank.resync(master1)
        rig.runTo(31, 37)
        val fx = rig.chase(FxStart.NEXT_BEAT, master1)
        rig.at(38)
        assertEquals(49L, fx.anchorTick, "the next beat on the new grid")
        assertEquals(listOf(73L, 97L), rig.stepTicks(38, 100))
    }

    @Test
    fun `a NEXT_BAR chase still waiting moves to the next bar of the new grid`() {
        val rig = newRig()
        rig.runTo(1, 109)
        val fx = rig.chase(FxStart.NEXT_BAR, master1)
        rig.runTo(110, 150)
        assertEquals(193L, fx.anchorTick)
        rig.bank.resync(master1)
        assertEquals(145L, rig.clock(master1).originTick)
        rig.at(151)
        assertEquals(241L, fx.anchorTick, "the new grid's next bar, not beat 3 of it")
        assertEquals(listOf(265L, 289L), rig.stepTicks(151, 300))
    }

    @Test
    fun `a NEXT_BAR chase anchored while a Resync is pending starts on its beat`() {
        val rig = newRig()
        rig.runTo(1, 140)
        rig.bank.resync(master1)
        assertEquals(145L, rig.clock(master1).originTick)
        val fx = rig.chase(FxStart.NEXT_BAR, master1)
        rig.runTo(141, 144)
        assertEquals(193L, fx.anchorTick, "taken on the grid the count is still on")
        rig.at(145)
        assertEquals(145L, fx.anchorTick)
        assertEquals(listOf(169L, 193L), rig.stepTicks(145, 200))
    }

    @Test
    fun `a chase moved onto a master resynced since keeps its count`() {
        val rig = newRig()
        rig.runTo(1, 30)
        rig.bank.resync(master1)
        rig.runTo(31, 39)
        val fx = rig.chase(FxStart.RESTART, master1)
        rig.runTo(40, 400)
        assertEquals(40L, fx.anchorTick)

        val moved = rig.engine.updateFx(fx.id, FxEngine.FxEdit(newSpeedMasterUuid = half))!!
        val tick = rig.clock(half).currentTick
        assertTrue(tick.tickNumber - tick.originTick < 360, "the follower has counted fewer ticks since its origin")
        val phase = moved.calculatePhaseForMember(tick, 1, moved.dynamics, 0.0)
        assertEquals(0.5, phase, 1e-9, "360 ticks into a 48-tick cycle, as on master 1")
    }

    @Test
    fun `a Resync after a change of cycle leaves the spent N-shot spent`() {
        val fx = FxInstance(
            FxSamplerParityTest.registry.createFx("ColourCycle", mapOf("colours" to "#ff0000,#0000ff", "between" to "CUT")),
            ColourTarget(FxTargetRef.fixture("hex")),
            FxTiming(cycle = 4.0),
            BlendMode.OVERRIDE,
        )
        fx.updateDynamics { it.copy(runs = 1) }
        fun phaseAt(n: Long, origin: Long) = fx.calculatePhaseForMember(
            MasterClock.ClockTick(n, n / 24, (n % 24).toInt(), 0.0, n * 20L, originTick = origin), 1, fx.dynamics, 0.0,
        )
        phaseAt(1, 1)
        // As a change of cycle after a Resync at 25 leaves it: 60 ticks ahead of the count from there.
        fx.cycleShift = CycleShift(60.0, originTick = 25)
        assertTrue(!phaseAt(30, 25).isNaN(), "running")
        assertTrue(phaseAt(61, 25).isNaN(), "its one run done")
        fx.spent = true
        assertTrue(phaseAt(62, 25).isNaN(), "and it stays done")
    }

    @Test
    fun `a follower is resynced with its leader`() {
        val rig = newRig()
        rig.chase(FxStart.FREE, half)
        rig.runTo(1, 50)
        assertTrue(!rig.red, "its second follower beat")
        rig.bank.resync(master1)
        assertEquals(49L, rig.clock(master1).originTick)
        assertEquals(25L, rig.clock(half).originTick, "master 1's 49 is the follower's 25")
        rig.at(51)
        assertTrue(rig.red, "restarted")
        val steps = rig.stepTicks(51, 300)
        assertEquals(listOf(97L, 145L, 193L, 241L, 289L), steps)
        assertTrue(steps.all { it in rig.beats.getValue(half) }, "every step on the follower's beat lamp")
    }

    @Test
    fun `a follower pressed between its beats restarts on its nearest one`() {
        val rig = newRig()
        rig.chase(FxStart.FREE, half)
        rig.runTo(1, 26)
        rig.bank.resync(master1)
        assertEquals(25L, rig.clock(master1).originTick)
        assertEquals(25L, rig.clock(half).originTick, "master 1's 25 is the follower's 13, half way to its beat at 25")
        val steps = rig.stepTicks(26, 200)
        assertEquals(listOf(97L, 145L, 193L), steps, "red through its beat at master 1's 49, where it restarts")
        assertTrue(steps.all { it in rig.beats.getValue(half) }, "every step on the follower's beat lamp")
    }

    @Test
    fun `a follower's own resync is refused and names its leader`() {
        val rig = newRig()
        rig.runTo(1, 30)
        val outcome = assertIs<SpeedMasterBank.TempoWriteOutcome.RefusedFollower>(rig.bank.resync(half))
        assertEquals("Half follows Master 1 at 1/2 — resync Master 1 to restart its FX", outcome.describeResync)
        assertEquals(FxPhase.ORIGIN_TICK, rig.clock(half).originTick)
        assertEquals(FxPhase.ORIGIN_TICK, rig.clock(master1).originTick)
    }

    @Test
    fun `an unknown master is reported`() {
        val rig = newRig()
        assertIs<SpeedMasterBank.TempoWriteOutcome.UnknownMaster>(rig.bank.resync(UUID.randomUUID()))
    }

    @Test
    fun `a reload re-derives the follower's origin from its leader's`() {
        val rig = newRig()
        rig.runTo(1, 50)
        rig.bank.resync(master1)
        rig.bank.load(
            listOf(
                SpeedMasterSnapshot(master1, 1, "Master 1", 120.0, SpeedMasterSource.MANUAL),
                SpeedMasterSnapshot(half, 2, "Half", 60.0, SpeedMasterSource.MANUAL, null, 1, 2, master1),
            ),
        )
        assertEquals(49L, rig.clock(master1).originTick, "a reload keeps the leader's clock")
        assertEquals(25L, rig.clock(half).originTick)
    }
}
