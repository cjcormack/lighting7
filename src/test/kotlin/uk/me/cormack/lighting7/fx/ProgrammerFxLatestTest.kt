package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.testsupport.WindowedSlider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A programmer value and a programmer FX on one key, latest takes it (hall-notes D1–D5), to the DMX
 * value on synthetic ticks. Hex A's dimmer is channel 1, Hex B's channel 13.
 */
class ProgrammerFxLatestTest {

    private val universe = Universe(0, 0)

    private class Rig(val controller: MockDmxController, val fixtures: Fixtures, val engine: FxEngine, val store: ProgrammerStore)

    private fun newRig(): Rig {
        val controller = MockDmxController(universe)
        val fixtures = Fixtures()
        fixtures.register {
            addController(controller)
            val a = addFixture(HexFixture(universe, "hex-a", "Hex A", 1))
            val b = addFixture(HexFixture(universe, "hex-b", "Hex B", 13))
            createGroup<HexFixture>("pair") { addSpread(listOf(a, b)) }
        }
        val store = ProgrammerStore()
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = SpeedMasterBank(),
            programmerStore = store,
            layerResolver = LayerResolver(CueAssignmentResolver(), store),
        )
        return Rig(controller, fixtures, engine, store)
    }

    private var tickNo = 0L

    private fun Rig.pass() {
        val n = tickNo++
        engine.processBeatTick(
            MasterClock.ClockTick(
                tickNumber = n, beatNumber = 0, tickInBeat = n.toInt(), phase = 0.0,
                timestampMs = 1_000_000L + n * 20L,
            ),
        )
    }

    private fun Rig.dimmer(key: String, value: Int) = engine.programmer.writeAttribute(
        ProgrammerOwner.WEB, fixtures.fixture<HexFixture>(key), "dimmer",
        CueAssignmentResolver.AttributeValue.Slider(value.toUByte()),
    )

    private fun programmerFx(
        value: Int,
        blendMode: BlendMode = BlendMode.OVERRIDE,
        target: FxTargetRef = FxTargetRef.fixture("hex-a"),
    ) = FxInstance(
        effect = WindowedSlider(value.toUByte()),
        target = SliderTarget(target, "dimmer"),
        timing = FxTiming(cycle = CycleLength.ONE_BEAT),
        blendMode = blendMode,
    ).also { it.priority = FxEngine.PROGRAMMER_FX_PRIORITY_BASE }

    private fun Rig.out(channel: Int): Int = controller.currentValues[channel]?.toInt() ?: 0

    @Test
    fun `the page's four presses — value, FX, later value, FX to front`() {
        val rig = newRig()
        rig.dimmer("hex-a", 100)
        rig.pass()
        assertEquals(100, rig.out(1), "1: the value")

        val fx = programmerFx(30)
        val id = rig.engine.addFx(fx)
        rig.pass()
        assertEquals(30, rig.out(1), "2: the FX started after the value takes it")
        assertEquals(emptyList(), fx.heldBackHeads)

        rig.dimmer("hex-a", 180)
        rig.pass()
        assertEquals(180, rig.out(1), "3: the value written after the FX takes it")
        assertEquals(listOf(HeldBackHead("hex-a", "dimmer")), fx.heldBackHeads, "the FX says where it is held back")
        assertEquals(listOf(HeldBackHead("hex-a", "dimmer")), rig.engine.fxDto(fx).heldBackHeads, "and the FX list reports it")

        assertIs<FxEngine.ToFrontOutcome.Brought>(rig.engine.bringFxToFront(id))
        rig.pass()
        assertEquals(30, rig.out(1), "4: brought to front, the FX takes it back")
        assertEquals(emptyList(), fx.heldBackHeads)
    }

    @Test
    fun `clearing the later value lets the same FX through`() {
        val rig = newRig()
        val fx = programmerFx(30)
        val id = rig.engine.addFx(fx)
        rig.dimmer("hex-a", 180)
        rig.pass()
        assertEquals(180, rig.out(1))

        rig.engine.programmer.clearAttribute(ProgrammerOwner.WEB, rig.fixtures.fixture<HexFixture>("hex-a"), "dimmer")
        rig.pass()
        assertEquals(30, rig.out(1), "held back, never stopped")
        assertEquals(id, rig.engine.getActiveFx().single().id)
    }

    @Test
    fun `an Add FX rides on a later value`() {
        val rig = newRig()
        rig.engine.addFx(programmerFx(30, BlendMode.ADDITIVE))
        rig.dimmer("hex-a", 150)
        rig.pass()
        assertEquals(180, rig.out(1), "150 + 30: an Add FX is never held back by a programmer value")
    }

    @Test
    fun `a group FX is held back on the member with a later value only`() {
        val rig = newRig()
        val fx = programmerFx(30, target = FxTargetRef.group("pair"))
        rig.engine.addFx(fx)
        rig.dimmer("hex-b", 200)
        rig.pass()
        assertEquals(30, rig.out(1), "Hex A has no value: the FX paints")
        assertEquals(200, rig.out(13), "Hex B's later value holds the FX back there")
        assertEquals(listOf(HeldBackHead("hex-b", "dimmer")), fx.heldBackHeads)
    }

    @Test
    fun `a paused FX is held back nowhere, and the FX list hears it`() {
        val rig = newRig()
        val fx = programmerFx(30)
        val id = rig.engine.addFx(fx)
        rig.dimmer("hex-a", 180)
        rig.pass()
        assertEquals(listOf(HeldBackHead("hex-a", "dimmer")), rig.engine.fxStateFlow.value.fxStates.getValue(id).heldBackHeads)

        rig.engine.pauseFx(id)
        assertEquals(emptyList(), rig.engine.fxStateFlow.value.fxStates.getValue(id).heldBackHeads, "paused, it paints nothing")

        // Paused beside a running FX, the pass runs and clears it; cleared, it stays so on resume.
        rig.engine.addFx(programmerFx(10, target = FxTargetRef.fixture("hex-b")))
        rig.pass()
        assertEquals(emptyList(), fx.heldBackHeads)
        rig.engine.programmer.clearAttribute(ProgrammerOwner.WEB, rig.fixtures.fixture<HexFixture>("hex-a"), "dimmer")
        rig.engine.resumeFx(id)
        rig.pass()
        assertEquals(emptyList(), rig.engine.fxStateFlow.value.fxStates.getValue(id).heldBackHeads)
        assertEquals(30, rig.out(1))
    }

    @Test
    fun `an edit that swaps the instance keeps where it is held back`() {
        val rig = newRig()
        val id = rig.engine.addFx(programmerFx(30))
        rig.dimmer("hex-a", 180)
        rig.pass()

        rig.engine.updateFx(id, FxEngine.FxEdit(newFx = WindowedSlider(40u)))!!
        assertEquals(listOf(HeldBackHead("hex-a", "dimmer")), rig.engine.fxStateFlow.value.fxStates.getValue(id).heldBackHeads)
    }

    @Test
    fun `a parameter edit does not re-date the FX`() {
        val rig = newRig()
        val fx = programmerFx(30)
        val id = rig.engine.addFx(fx)
        rig.dimmer("hex-a", 180)
        val dated = fx.latestSeq

        val edited = rig.engine.updateFx(id, FxEngine.FxEdit(newFx = WindowedSlider(40u)))!!
        rig.pass()
        assertEquals(dated, edited.latestSeq)
        assertEquals(180, rig.out(1), "still held back by the value written after it started")
    }

    @Test
    fun `a programmer FX is dated when it starts, and a value written after it is later`() {
        val rig = newRig()
        val fx = programmerFx(30)
        rig.engine.addFx(fx)
        assertTrue(fx.latestSeq > 0, "a programmer FX is dated when it starts")
        rig.dimmer("hex-a", 90)
        assertTrue(rig.store.topSeq("hex-a", "dimmer")!! > fx.latestSeq)
    }

    @Test
    fun `layer slots are dated by their press against an FX, and a layer's own FX is over its value`() {
        val rig = newRig()
        val fx = programmerFx(30)
        rig.engine.addFx(fx)

        // A layer pressed after the FX: its value is later.
        val later = rig.store.pressLayer(1)
        rig.store.putLayerSlots(
            listOf(ProgrammerStore.LayerSlotWrite("hex-a", "dimmer", CueAssignmentResolver.AttributeValue.Slider(120u), 0, later.press)),
        )
        rig.engine.programmer.republishKeys(setOf(CueAssignmentResolver.Key.fixture("hex-a", "dimmer")), 0L)
        rig.pass()
        assertEquals(120, rig.out(1), "a Look pressed after an Override FX takes its attribute")

        // The FX dated as the layer's own: one after its press.
        fx.latestSeq = later.fx
        rig.pass()
        assertEquals(30, rig.out(1), "within a layer the FX is over the value")

        // A local write still sits over the layer for value against value, and is later than both.
        rig.dimmer("hex-a", 60)
        rig.pass()
        assertEquals(60, rig.out(1))
    }

    @Test
    fun `bring to front refuses an FX below the programmer band and one that is not running`() {
        val rig = newRig()
        val manual = programmerFx(30).also { it.priority = 0 }
        val id = rig.engine.addFx(manual)
        assertIs<FxEngine.ToFrontOutcome.NotProgrammer>(rig.engine.bringFxToFront(id))
        assertIs<FxEngine.ToFrontOutcome.NotFound>(rig.engine.bringFxToFront(987_654L))
        assertEquals(0L, manual.latestSeq, "only a programmer FX is dated")
    }
}
