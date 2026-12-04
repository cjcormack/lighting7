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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A master's beat event and an FX's phase 0 are one tick (beat-timing plan D7): a two-colour Cut
 * Colour Cycle a beat a colour changes colour on the tick its master's beat lamp fires, whether it
 * runs FREE, waits for the next beat or bar, or runs on a ½ follower.
 *
 * Master 1 is driven a tick at a time, and its tick callback drives the follower, as its timer would.
 */
class BeatStepTickTest {
    private val universe = Universe(0, 0)
    private val master1 = UUID.nameUUIDFromBytes("master-1".toByteArray())
    private val half = UUID.nameUUIDFromBytes("half".toByteArray())

    private class Rig(val controller: MockDmxController, val engine: FxEngine, val bank: SpeedMasterBank) {
        /** Each master's beat events: master 1's tick each fired on, to its beat number. */
        val beats = HashMap<UUID, LinkedHashMap<Long, Long>>()

        fun beatTicks(master: UUID): List<Long> = beats[master].orEmpty().keys.toList()
        val red: Int get() = controller.currentValues[2]?.toInt() ?: 0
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
                SpeedMasterSnapshot(master1, 1, "Master 1", 120.0, SpeedMasterSource.MANUAL, null, null, null, null),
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
            val clock = bank.clockFor(bank.slotFor(uuid))
            val fanOut = clock.onBeat
            clock.onBeat = { beat ->
                rig.beats.getOrPut(uuid) { LinkedHashMap() }[bank.master1().currentTick.tickNumber] = beat.beatNumber
                fanOut?.invoke(beat)
            }
        }
        return rig
    }

    /** Master 1 at tick [n], its followers driven from it, then one engine pass over every master. */
    private fun Rig.at(n: Long) {
        val clock = bank.master1()
        clock.driveTo(n, 1_000_000L + n * 20L)
        clock.onTick?.invoke()
        runBlocking { engine.processBeatTickSuspend(bank.snapshotFrame()) }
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

    /** Master 1's ticks, from [from] to [to], at which the chase changed colour. */
    private fun Rig.stepTicks(from: Long, to: Long): List<Long> {
        val steps = ArrayList<Long>()
        at(from)
        var last = red
        for (n in from + 1..to) {
            at(n)
            if (red != last) steps += n
            last = red
        }
        return steps
    }

    private fun assertStepsOnBeats(rig: Rig, steps: List<Long>, beatsOf: UUID, expected: Int) {
        val beats = rig.beatTicks(beatsOf)
        assertTrue(steps.size >= expected, "the chase must step, got $steps")
        assertEquals(emptyList(), steps.filter { it !in beats }, "every step on a beat lamp's tick; beats at ${beats.take(12)}")
    }

    @Test
    fun `a FREE chase steps on its master's beat`() {
        val rig = newRig()
        rig.chase(FxStart.FREE, master1)
        val steps = rig.stepTicks(1, 300)
        assertStepsOnBeats(rig, steps, master1, expected = 10)
        assertEquals(rig.beatTicks(master1).filter { it in 2..300 }, steps, "and on every one")
    }

    @Test
    fun `a NEXT_BEAT chase anchors on the beat lamp's tick and steps on its beats`() {
        val rig = newRig()
        rig.at(37)
        val fx = rig.chase(FxStart.NEXT_BEAT, master1)
        val steps = rig.stepTicks(37, 300)
        assertTrue(fx.anchorTick in rig.beatTicks(master1), "anchored at ${fx.anchorTick}")
        assertStepsOnBeats(rig, steps, master1, expected = 8)
    }

    @Test
    fun `a NEXT_BAR chase anchors on a bar's beat lamp and steps on its beats`() {
        val rig = newRig()
        rig.at(37)
        val fx = rig.chase(FxStart.NEXT_BAR, master1)
        val steps = rig.stepTicks(37, 400)
        val beat = assertNotNull(rig.beats.getValue(master1)[fx.anchorTick], "anchored at ${fx.anchorTick}, a beat lamp's tick")
        assertEquals(0L, beat % 4, "on the first beat of a bar")
        assertStepsOnBeats(rig, steps, master1, expected = 8)
    }

    @Test
    fun `a chase on a half follower steps on the follower's beat`() {
        val rig = newRig()
        rig.chase(FxStart.FREE, half)
        val steps = rig.stepTicks(1, 600)
        assertStepsOnBeats(rig, steps, half, expected = 10)
        assertEquals(rig.beatTicks(half).filter { it in 2..600 }, steps, "and on every one")
    }
}
