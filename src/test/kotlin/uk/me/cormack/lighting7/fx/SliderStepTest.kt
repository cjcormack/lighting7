package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.ChannelChange
import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fixture.TestStrobeShutterHead
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.testsupport.WindowedSlider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A slider that is not one smooth range, through every fade but a strobe's crossfade ([StrobeStepTest]).
 *
 * The Robe's iris is open at 0, narrows over 1–179 and pulses above. The Shehds' control mode is a list. The
 * MAC 250's speeds run over 3–245. The Orbit's strobe is closed 0–7, strobes 16–131, pulses 140–181 and is
 * open 248–255.
 */
class SliderStepTest {

    private val controller = MockDmxController(Universe(0, 0))
    private val fixtures = Fixtures().apply {
        register {
            addController(controller)
            fun add(typeKey: String, key: String, channel: Int) =
                addFixture(FixtureTypeRegistry.instantiateByTypeKey(typeKey, Universe(0, 0), key, key, channel))
            add("gear4music-orbit-70-13ch", ORBIT, 1)
            add("robe-color-spot-575-mode-2", ROBE, 21)
            add("shehds-led19-rgbw-16ch", SHEHDS, 61)
            add("martin-mac-250-mode-4", MAC, 101)
            add("etc-source4-revolution-base-frame", REVOLUTION, 131)
            add("imgstageline-wash-42led-13ch", WASH, 181)
            addFixture(TestStrobeShutterHead(Universe(0, 0), SHUTTER, 201))
        }
    }
    private val store = ProgrammerStore()
    private val resolver = CueAssignmentResolver()
    private val engine = FxEngine(fixtures, SpeedMasterBank(), store, layerResolver = LayerResolver(resolver, store))

    private fun rows(cueId: Int, head: String, vararg values: Pair<String, Int>, fadeMs: Long? = null, rank: Int = 0): List<Assignment> =
        buildCueAssignmentsForCue(
            fixtures,
            CueApplyData(
                cueId = cueId,
                cueName = "cue $cueId",
                adHocFx = emptyList(),
                attributeAssignments = values.map { (attribute, value) ->
                    CueAttributeAssignmentDto(targetType = "fixture", targetKey = head, attribute = attribute, value = "$value", fadeDurationMs = fadeMs)
                },
                cueStackId = rank + 1,
                sortOrder = cueId,
            ),
        ).map { it.copy(priority = rank * STACK_PRIORITY_BAND + cueId * 1000) }

    /** [attribute] at each tenth of a crossfade from [from] to [to], between its ends. */
    private fun crossfade(head: String, attribute: String, from: Int, to: Int, map: (Assignment) -> Assignment = { it }): List<Int> {
        val cook = resolver.cook((rows(1, head, attribute to from) + rows(2, head, attribute to to)).map(map))
        return (1..9).map { step ->
            val at = mapOf(1 to 1 - step / 10.0, 2 to step / 10.0)
            val crossings = CueCrossings(at).apply { turn(at.keys, setOf(1)) }
            val composed = resolver.compose(cook, CueAssignmentResolver.FadeWeights(at, crossings))
            (composed.getValue(head).getValue(attribute) as AttributeValue.Slider).value.toInt()
        }
    }

    private fun halfWay(from: Int, to: Int) = List(4) { from } + List(5) { to }

    // ─── A cue crossfade ─────────────────────────────────────────────────────────────────────

    @Test
    fun `an iris steps half way between a pulse and open, and fades inside its range`() {
        assertEquals(halfWay(200, 0), crossfade(ROBE, "iris", 200, 0), "left")
        assertEquals(halfWay(100, 200), crossfade(ROBE, "iris", 100, 200), "entered")
        assertEquals(halfWay(200, 240), crossfade(ROBE, "iris", 200, 240), "outside it throughout")
        assertEquals((1..9).map { 170 - it * 10 }, crossfade(ROBE, "iris", 170, 70), "inside")
        assertEquals((1..9).map { it * 10 }, crossfade(ROBE, "iris", 0, 100), "from open")
        assertEquals((1..9).map { 100 - it * 10 }, crossfade(ROBE, "frost", 100, 0), "to none")
    }

    @Test
    fun `a speed fades inside its band and steps to what lies outside it`() {
        assertEquals((1..9).map { 40 + it * 10 }, crossfade(MAC, "effectSpeed", 40, 140))
        assertEquals(halfWay(0, 100), crossfade(MAC, "effectSpeed", 0, 100), "from tracking")
        assertEquals(halfWay(100, 250), crossfade(MAC, "panTiltSpeed", 100, 250), "to blackout while moving")
        assertEquals(halfWay(255, 5), crossfade(REVOLUTION, "focusTime", 255, 5), "255 is as fast as it can")
        assertEquals((1..9).map { it * 10 }, crossfade(REVOLUTION, "focusTime", 0, 100))
    }

    @Test
    fun `a list steps half way, in a stack that replaces too`() {
        assertEquals(halfWay(20, 220), crossfade(SHEHDS, "controlMode", 20, 220))
        assertEquals(halfWay(20, 220), crossfade(SHEHDS, "controlMode", 20, 220) { if (it.cueId == 2) it.copy(replaceGroup = 9) else it })
    }

    // ─── A fade that ramps one channel (D7) ──────────────────────────────────────────────────

    private fun head(key: String) = fixtures.untypedGroupableFixture(key)

    private fun channel(head: String, attribute: String): Int = AttributeChannelWriter.channelsFor(head(head), attribute).single().channel

    /** The last write to [attribute]'s channel. */
    private fun last(head: String, attribute: String): ChannelChange = controller.changesTo(channel(head, attribute)).last()

    private fun set(head: String, attribute: String, level: Int, fadeMs: Long = 0): ChannelChange {
        val value = level.toUByte()
        engine.programmer.writeAttribute(
            ProgrammerOwner.WEB, head(head), attribute,
            if (head == SHUTTER) AttributeValue.Setting(value) else AttributeValue.Slider(value), fadeMs = fadeMs,
        )
        return last(head, attribute)
    }

    private fun at(level: Int) = ChannelChange(level.toUByte(), 0, EasingCurve.LINEAR)
    private fun ramp(level: Int) = ChannelChange(level.toUByte(), FADE, EasingCurve.LINEAR)
    private fun atTheEnd(level: Int) = ChannelChange(level.toUByte(), FADE, EasingCurve.STEP)

    @Test
    fun `a programmer fade of a strobe steps at once, to closed at the end, and ramps inside a band`() {
        set(ORBIT, "strobe", 60)
        assertEquals(ramp(120), set(ORBIT, "strobe", 120, FADE), "faster")
        assertEquals(at(160), set(ORBIT, "strobe", 160, FADE), "to pulses")
        assertEquals(atTheEnd(0), set(ORBIT, "strobe", 0, FADE), "to closed")
        assertEquals(at(248), set(ORBIT, "strobe", 248, FADE), "to open")
    }

    @Test
    fun `a strobe on a setting closes at the end`() {
        set(SHUTTER, "shutter", 128)
        assertEquals(64 to 0L, set(SHUTTER, "shutter", 64, FADE).let { it.newValue.toInt() to it.fadeMs })
        assertEquals(atTheEnd(0), set(SHUTTER, "shutter", 0, FADE))
    }

    @Test
    fun `a programmer fade of an iris or a list steps at once`() {
        set(ROBE, "iris", 200)
        assertEquals(at(0), set(ROBE, "iris", 0, FADE))
        assertEquals(ramp(100), set(ROBE, "iris", 100, FADE))
        assertEquals(at(200), set(ROBE, "iris", 200, FADE))
        assertEquals(at(120), set(SHEHDS, "controlMode", 120, FADE))
        assertEquals(at(90), set(ORBIT, "staticColour", 90, FADE))
    }

    @Test
    fun `clearing a strobing head stops the strobe at once and fades the light`() {
        set(ORBIT, "strobe", 60)
        set(ORBIT, "dimmer", 200)
        engine.programmer.clearAll(FADE)
        assertEquals(at(248), last(ORBIT, "strobe"))
        assertEquals(ramp(0), last(ORBIT, "dimmer"))
    }

    @Test
    fun `clearing a strobing Wash 42 to its dimmer never ramps down through the strobe`() {
        set(WASH, "strobe", 200)
        engine.cueLayer.setAssignments(1, rows(1, WASH, "dimmer" to 100))
        assertEquals(200, last(WASH, "strobe").newValue.toInt())
        engine.programmer.clearAttribute(ProgrammerOwner.WEB, head(WASH), "strobe", FADE)
        assertEquals(at(100), last(WASH, "strobe"))

        set(WASH, "strobe", 200)
        set(WASH, "dimmer", 50)
        set(WASH, "strobe", 200)
        val from = controller.changeLog.size
        engine.programmer.clearAll(FADE)
        val writes = controller.changeLog.drop(from).filter { it.first == channel(WASH, "dimmer") }.map { it.second }
        assertEquals(listOf(at(100)), writes, "strobe and dimmer cleared together")
    }

    @Test
    fun `a row's own fade steps, over another cue's strobe too`() {
        engine.cueLayer.setAssignments(1, rows(1, ORBIT, "strobe" to 60), honourRowFades = true)
        fun land(cueId: Int, level: Int): ChannelChange {
            engine.cueLayer.setAssignments(cueId, rows(cueId, ORBIT, "strobe" to level, fadeMs = FADE, rank = cueId), honourRowFades = true)
            return last(ORBIT, "strobe")
        }
        assertEquals(ramp(120), land(2, 120))
        assertEquals(at(248), land(3, 248))
        assertEquals(atTheEnd(0), land(4, 0))
    }

    @Test
    fun `Update stage steps`() {
        engine.cueLayer.setAssignments(1, rows(1, ROBE, "iris" to 200, "focus" to 10))
        engine.cueLayer.restageAssignments(
            1, rows(1, ROBE, "iris" to 50, "focus" to 90), emptyMap(), TransmitFade(FADE, EasingCurve.LINEAR), { true }, { null },
        )
        assertEquals(at(50), last(ROBE, "iris"))
        assertEquals(ramp(90), last(ROBE, "focus"))
    }

    // ─── An FX's weight ──────────────────────────────────────────────────────────────────────

    /** What an FX sending [output] at [weight] over [before] leaves on the channel. */
    private fun fx(head: String, attribute: String, before: Int, output: Int, weight: Double, blend: BlendMode = BlendMode.OVERRIDE): Int {
        val transaction = ControllerTransaction(fixtures.controllers)
        val target = SliderTarget(head, attribute)
        val on = fixtures.withTransaction(transaction)
        target.resetToFallback(on, head, FxOutput.Slider(before.toUByte()))
        target.applyValue(on, head, FxOutput.Slider(output.toUByte()), blend, weight)
        return transaction.getValue(Universe(0, 0), channel(head, attribute)).toInt()
    }

    @Test
    fun `an FX on a strobe or a list takes over at half weight`() {
        for ((head, attribute) in listOf(ORBIT to "strobe", SHEHDS to "controlMode")) {
            assertEquals(listOf(248, 248, 60, 60, 60), listOf(0.1, 0.49, 0.5, 0.9, 1.0).map { fx(head, attribute, 248, 60, it) }, attribute)
        }
        assertEquals(20, fx(ORBIT, "strobe", 20, 120, 0.3), "inside a band too")
        assertEquals(70, fx(ORBIT, "strobe", 60, 10, 0.6, BlendMode.ADDITIVE), "its blend still applies")
    }

    @Test
    fun `an FX on an iris mixes inside its range, and steps at half weight to or from what lies outside it`() {
        assertEquals(80, fx(ROBE, "iris", 100, 50, 0.4))
        assertEquals(40, fx(ROBE, "iris", 0, 100, 0.4), "from open")
        assertEquals(listOf(200, 100), listOf(0.4, 0.6).map { fx(ROBE, "iris", 200, 100, it) })
        assertEquals(listOf(132, 200), listOf(0.4, 0.6).map { fx(ROBE, "iris", 100, 200, it) }, "toward the edge, then across it")
        assertEquals(listOf(147, 180), listOf(179, 180).map { fx(ROBE, "iris", 100, it, 0.6) }, "each side of the edge")
        assertEquals(60, fx(ROBE, "focus", 100, 0, 0.4), "an ordinary slider mixes")
    }

    @Test
    fun `an oscillating FX under half weight moves an iris without a jump and stays in its range`() {
        for ((beneath, top) in listOf(100 to 132, 170 to 174)) {
            val sent = (0..255).map { fx(ROBE, "iris", beneath, it, 0.4) }
            assertTrue(sent.zipWithNext().all { (a, b) -> b - a in 0..1 }, "over $beneath: $sent")
            assertEquals(top, sent.last(), "over $beneath")
        }
    }

    @Test
    fun `an FX under half weight mixes toward the bottom of a range that starts above 0`() {
        assertEquals(61, fx(MAC, "effectSpeed", 100, 0, 0.4))
        assertEquals(61, fx(MAC, "effectSpeed", 100, 3, 0.4), "as at the edge itself")
        assertEquals(0, fx(MAC, "effectSpeed", 100, 0, 0.6))
    }

    @Test
    fun `an FX over an iris outside its range is on stage from half weight, as it is sent`() {
        engine.cueLayer.setAssignments(1, rows(1, ROBE, "iris" to 200))
        val effect = FxInstance(WindowedSlider(100u), SliderTarget(ROBE, "iris"), FxTiming(cycle = CycleLength.ONE_BEAT))
        engine.addFx(effect)
        fun onStage(amount: Double): Pair<Int, List<KeyStackLayer.Kind>> {
            effect.updateDynamics { it.copy(amount = amount) }
            engine.processBeatTick(MasterClock.ClockTick(tickNumber = 1, beatNumber = 0, tickInBeat = 1, phase = 0.0, timestampMs = 1_000_000L))
            val layers = engine.provenance.keyStack(ROBE, "iris")!!.layers
            return controller.currentValues.getValue(channel(ROBE, "iris")).toInt() to layers.filter { it.onStage }.map { it.kind }
        }
        assertEquals(200 to listOf(KeyStackLayer.Kind.CUE), onStage(0.4))
        assertEquals(100 to listOf(KeyStackLayer.Kind.FX), onStage(0.6))

        set(ROBE, "iris", 50)
        engine.programmer.setBlind(true)
        assertEquals(200 to listOf(KeyStackLayer.Kind.CUE), onStage(0.4), "a blind value is not what is underneath")
        engine.programmer.setBlind(false)
        engine.programmer.clearAll(0)

        engine.cueLayer.setAssignments(1, rows(1, ROBE, "iris" to 50))
        assertEquals(70 to listOf(KeyStackLayer.Kind.FX, KeyStackLayer.Kind.CUE), onStage(0.4), "inside its range they mix")
    }

    private companion object {
        const val ORBIT = "orbit"
        const val ROBE = "robe"
        const val SHEHDS = "shehds"
        const val MAC = "mac"
        const val REVOLUTION = "revolution"
        const val WASH = "wash"
        const val SHUTTER = "shutter"
        const val FADE = 2_000L
    }
}
