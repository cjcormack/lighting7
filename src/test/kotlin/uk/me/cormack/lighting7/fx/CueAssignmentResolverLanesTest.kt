package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TransitionKind.BEAM
import uk.me.cormack.lighting7.models.TransitionKind.COLOUR
import uk.me.cormack.lighting7.models.TransitionKind.DOWN
import uk.me.cormack.lighting7.models.TransitionKind.POSITION
import uk.me.cormack.lighting7.models.TransitionKind.UP
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What a GO with transition lanes composes to at each moment ([CueFades] over a [TransitionPlan]): cue 1 goes
 * out and cue 2 comes in, over a cue fade of 1 s.
 *
 * The Orbit's strobe is closed 0–7, strobes 16–131 and is open 248–255. The Robe's iris is open at 0, narrows
 * over 1–179 and pulses above.
 */
class CueAssignmentResolverLanesTest {

    private val fixtures = Fixtures().apply {
        register {
            fun add(typeKey: String, key: String, channel: Int) =
                addFixture(FixtureTypeRegistry.instantiateByTypeKey(typeKey, Universe(0, 0), key, key, channel))
            add("gear4music-orbit-70-13ch", ORBIT, 1)
            add("robe-color-spot-575-mode-2", ROBE, 21)
            add("lightstrip-rgb", STRIP, 61)
            add("fusion-100-spot-mkii-15ch", SPOT, 81)
            addFixture(HexFixture(Universe(0, 0), HEX, HEX, 101))
        }
    }

    private val resolver = CueAssignmentResolver()

    private fun rows(cueId: Int, head: String, values: Map<String, String>, rank: Int = 0): List<Assignment> =
        buildCueAssignmentsForCue(
            fixtures,
            CueApplyData(
                cueId = cueId,
                cueName = "cue $cueId",
                adHocFx = emptyList(),
                attributeAssignments = values.map { (attribute, value) ->
                    CueAttributeAssignmentDto(targetType = "fixture", targetKey = head, attribute = attribute, value = value)
                },
                cueStackId = rank + 1,
                sortOrder = cueId,
            ),
        ).map { it.copy(priority = (rank + 1) * STACK_PRIORITY_BAND + cueId * 1000) }

    /** A GO from [from]'s rows to [to]'s, over [beside]'s, read at any moment after it. */
    private inner class Go(
        from: List<Assignment>,
        to: List<Assignment>,
        beside: List<Assignment> = emptyList(),
        vararg lanes: TransitionLaneDto,
        released: List<Assignment> = emptyList(),
        curve: EasingCurve = EasingCurve.LINEAR,
    ) {
        private val rows = from + to + beside + released
        private val cook = resolver.cook(rows)
        private lateinit var fades: CueFades
        private var last = Long.MAX_VALUE
        val plan = assertNotNull(
            TransitionPlan.compile(
                lanes.toList(), FADE_MS, curve,
                TransitionPlan.Change(from, to, beside + released, released), TransitionPlan.Rig.of(fixtures),
            ),
        )
        private val releasedCues = released.map { it.cueId }.distinct()

        /** The stage [ms] after the GO; a moment before the last one asked for starts the GO again. */
        fun at(ms: Long): Map<String, Map<String, AttributeValue>> {
            if (ms < last) {
                fades = CueFades().apply {
                    put(2, 0.0)
                    install(plan)
                    mark(releasedCues, plan.at(0))
                }
            }
            last = ms
            val frame = plan.at(ms)
            fades.advance(
                listOf(
                    CueFades.Move(1, leaves = true, weight = 0.0, frame = frame),
                    CueFades.Move(2, leaves = false, weight = 0.0, frame = frame),
                ) + releasedCues.map { CueFades.Move(it, leaves = true, weight = 0.0, frame = frame, released = true) },
            )
            return resolver.compose(cook, fades.weights(null))
        }

        fun level(ms: Long, head: String, attribute: String): Int = when (val value = at(ms)[head]?.get(attribute)) {
            is AttributeValue.Slider -> value.value.toInt()
            is AttributeValue.Setting -> value.channelValue.toInt()
            else -> error("$attribute on $head is $value")
        }

        fun levels(head: String, attribute: String, vararg at: Long): List<Int> = at.map { level(it, head, attribute) }

        fun colour(ms: Long, head: String): List<Int> =
            (at(ms).getValue(head).getValue("rgbColour") as AttributeValue.Colour).value.color.let { listOf(it.red, it.green, it.blue) }
    }

    private fun go(head: String, from: Map<String, String>, to: Map<String, String>, vararg lanes: TransitionLaneDto, beside: List<Assignment> = emptyList()) =
        Go(rows(1, head, from), rows(2, head, to), beside, *lanes)

    private val up = TransitionLaneDto(UP, startMs = 500, timeMs = 4_000, curve = EasingCurve.SINE_IN_OUT)
    private val down = TransitionLaneDto(DOWN, timeMs = 2_000)

    // ─── Levels ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a level both sides hold stays put under any lanes`() {
        val level = mapOf("dimmer" to "204")
        for (lanes in listOf(arrayOf(up), arrayOf(down), arrayOf(up, down), arrayOf(TransitionLaneDto(UP, startMs = 900, timeMs = 0)))) {
            for (group in listOf(null, 9)) {
                val go = Go(
                    rows(1, HEX, level).map { it.copy(replaceGroup = group) }, rows(2, HEX, level).map { it.copy(replaceGroup = group) },
                    rows(3, HEX, mapOf("dimmer" to "40"), rank = -1), *lanes,
                )
                for (ms in 0L..5_000 step 16) assertEquals(204, go.level(ms, HEX, "dimmer"), "at $ms ms of ${lanes.toList()}, group $group")
            }
        }
    }

    @Test
    fun `heads going up and heads going down each keep to their own lane`() {
        val go = Go(
            rows(1, HEX, mapOf("dimmer" to "200")) + rows(1, ORBIT, mapOf("dimmer" to "0")),
            rows(2, HEX, mapOf("dimmer" to "0")) + rows(2, ORBIT, mapOf("dimmer" to "200")),
            emptyList(), TransitionLaneDto(DOWN, timeMs = 2_000), TransitionLaneDto(UP, startMs = 1_000, timeMs = 4_000),
        )
        assertEquals(listOf(200, 150, 100, 0, 0), go.levels(HEX, "dimmer", 0, 500, 1_000, 2_000, 5_000))
        assertEquals(listOf(0, 0, 0, 50, 200), go.levels(ORBIT, "dimmer", 0, 500, 1_000, 2_000, 5_000))
        assertEquals(5_000, go.plan.lengthMs)
    }

    @Test
    fun `a colour with no dimmer comes up on Up and changes on Colour`() {
        val lanes = arrayOf(TransitionLaneDto(UP, timeMs = 4_000), TransitionLaneDto(DOWN, timeMs = 500), TransitionLaneDto(COLOUR, timeMs = 2_000))
        assertEquals(listOf(50, 0, 0), go(STRIP, emptyMap(), mapOf("rgbColour" to "#c80000"), *lanes).colour(1_000, STRIP))
        assertEquals(listOf(100, 0, 0), go(STRIP, mapOf("rgbColour" to "#c80000"), mapOf("rgbColour" to "#000000"), *lanes).colour(250, STRIP))
        assertEquals(listOf(100, 0, 100), go(STRIP, mapOf("rgbColour" to "#c80000"), mapOf("rgbColour" to "#0000c8"), *lanes).colour(1_000, STRIP))
    }

    @Test
    fun `a bundled emitter goes with the colour, not the dimmer`() {
        val go = go(
            HEX, mapOf("dimmer" to "0", "rgbColour" to "#000000", "white" to "0"), mapOf("dimmer" to "200", "rgbColour" to "#c80000", "white" to "200"),
            TransitionLaneDto(UP, timeMs = 1_000), TransitionLaneDto(COLOUR, timeMs = 4_000),
        )
        assertEquals(200, go.level(1_000, HEX, "dimmer"))
        assertEquals(50, go.level(1_000, HEX, "white"))
        val colour = go.at(1_000).getValue(HEX).getValue("rgbColour") as AttributeValue.Colour
        assertEquals(50 to 50, colour.value.color.red to colour.value.white.toInt())
    }

    @Test
    fun `position and its fine channels are one value on their lane`() {
        val go = go(
            SPOT, mapOf("dimmer" to "0", "position" to "10,0", "panFine" to "0"), mapOf("dimmer" to "255", "position" to "12,0", "panFine" to "128"),
            TransitionLaneDto(POSITION, startMs = 1_000, timeMs = 2_000), TransitionLaneDto(UP, timeMs = 100),
        )
        fun pan(ms: Long): Int = go.at(ms).getValue(SPOT).let {
            (it.getValue("position") as AttributeValue.Position).pan.toInt() * 256 + (it.getValue("panFine") as AttributeValue.Slider).value.toInt()
        }
        assertEquals(listOf(2_560, 2_560, 2_880, 3_200), listOf(500L, 1_000, 2_000, 3_000).map(::pan))
        var last = 0
        for (ms in 0L..3_000 step 16) pan(ms).let { assertTrue(it >= last, "back at $ms ms"); last = it }
    }

    @Test
    fun `a replacing stack crosses key by key and lets nothing beneath through`() {
        val beneath = rows(3, HEX, mapOf("dimmer" to "255", "rgbColour" to "#00ff00"), rank = -1)
        val go = Go(
            rows(1, HEX, mapOf("dimmer" to "200", "rgbColour" to "#c80000")).map { it.copy(replaceGroup = 9) },
            rows(2, HEX, mapOf("dimmer" to "100", "rgbColour" to "#0000c8")).map { it.copy(replaceGroup = 9) },
            beneath, TransitionLaneDto(DOWN, timeMs = 2_000), TransitionLaneDto(COLOUR, startMs = 1_000, timeMs = 1_000),
        )
        assertEquals(listOf(200, 150, 100), go.levels(HEX, "dimmer", 0, 1_000, 2_000))
        assertEquals(listOf(200, 0, 0), go.colour(1_000, HEX))
        assertEquals(listOf(100, 0, 100), go.colour(1_500, HEX))
    }

    @Test
    fun `a released stack crosses on the lane of what replaces it and goes on Down elsewhere`() {
        val go = Go(
            emptyList(), rows(2, HEX, mapOf("dimmer" to "200")), emptyList(),
            TransitionLaneDto(UP, startMs = 1_000, timeMs = 4_000), TransitionLaneDto(DOWN, timeMs = 2_000),
            released = rows(9, HEX, mapOf("dimmer" to "200"), rank = -1) + rows(9, ORBIT, mapOf("dimmer" to "200"), rank = -1),
        )
        assertEquals(listOf(200, 200, 200, 200), go.levels(HEX, "dimmer", 0, 1_000, 3_000, 5_000))
        assertEquals(listOf(200, 100, 0), go.levels(ORBIT, "dimmer", 0, 1_000, 2_000))
    }

    // ─── The colour path ─────────────────────────────────────────────────────────────────────

    private fun crossing(head: String, from: String, to: String, path: ColourPath, group: Int? = null) = Go(
        rows(1, head, mapOf("rgbColour" to from)).map { it.copy(replaceGroup = group) },
        rows(2, head, mapOf("rgbColour" to to)).map { it.copy(replaceGroup = group) },
        emptyList(), TransitionLaneDto(COLOUR, startMs = 500, timeMs = 2_000, colourPath = path),
    )

    @Test
    fun `a colour crosses by its lane's path, exact at both ends, on a head with a dimmer or none`() {
        val half = mapOf(ColourPath.STRAIGHT to listOf(127, 64, 127), ColourPath.SHORT to listOf(255, 0, 191), ColourPath.LONG to listOf(0, 255, 64))
        for ((path, middle) in half) for (head in listOf(HEX, STRIP)) for (group in listOf(null, 9)) {
            val go = crossing(head, "#0000ff", "#ff8000", path, group)
            val what = "$path on $head, group $group"
            assertEquals(listOf(0, 0, 255), go.colour(500, head), what)
            for ((expected, got) in middle.zip(go.colour(1_500, head))) assertTrue(expected - got in -1..1, "$what: ${go.colour(1_500, head)}")
            assertEquals(listOf(255, 128, 0), go.colour(2_500, head), what)
        }
    }

    @Test
    fun `a colour going round the wheel does not jump where the cue coming in takes over`() {
        for (path in listOf(ColourPath.SHORT, ColourPath.LONG)) for (group in listOf(null, 9)) {
            val go = crossing(HEX, "#ff0000", "#00ffff", path, group)
            var last = go.colour(500, HEX)
            for (ms in 510L..2_500 step 10) {
                val now = go.colour(ms, HEX)
                assertTrue(now.zip(last).all { (a, b) -> a - b in -9..9 }, "$path, group $group: $last to $now at $ms ms")
                last = now
            }
        }
    }

    @Test
    fun `a head with no dimmer comes out of black in the colour it is going to`() {
        val lane = TransitionLaneDto(UP, timeMs = 2_000, colourPath = ColourPath.SHORT)
        val go = go(STRIP, mapOf("rgbColour" to "#000000"), mapOf("rgbColour" to "#0000c8"), lane)
        assertEquals(listOf(0, 0, 100), go.colour(1_000, STRIP))
        assertEquals(listOf(0, 0, 100), go(STRIP, emptyMap(), mapOf("rgbColour" to "#0000c8"), lane).colour(1_000, STRIP))
    }

    @Test
    fun `white goes straight beside a colour going round, and a colour wheel's slot steps`() {
        val lane = TransitionLaneDto(COLOUR, timeMs = 2_000, colourPath = ColourPath.LONG)
        val white = go(HEX, mapOf("rgbColour" to "#0000ff", "white" to "0"), mapOf("rgbColour" to "#ff8000", "white" to "200"), lane)
        assertEquals(listOf(50, 100, 150), white.levels(HEX, "white", 500, 1_000, 1_500))
        val wheel = go(SPOT, mapOf("colourWheel" to "0"), mapOf("colourWheel" to "20"), lane)
        assertEquals(1_000, changesAt(wheel, SPOT, "colourWheel", 20))
    }

    // ─── What steps (D6) ─────────────────────────────────────────────────────────────────────

    /** The first moment of [go], to the 10 ms, at which [attribute] is [level]. */
    private fun changesAt(go: Go, head: String, attribute: String, level: Int): Long {
        val seen = (0L..go.plan.lengthMs step 10).map { it to go.level(it, head, attribute) }
        val change = seen.first { it.second == level }.first
        assertTrue(seen.all { (ms, value) -> (value == level) == (ms >= change) }, "it changes to $level once, ${go.plan.slotOf(head, AttributeFamily.BEAM)}: ${seen.zipWithNext().filter { (a, b) -> a.second != b.second }}")
        return change
    }

    @Test
    fun `an iris that steps changes at its lane's start, half or end`() {
        for ((from, to) in listOf(200 to 0, 0 to 200, 100 to 220)) for (group in listOf(null, 9)) for (curve in listOf(EasingCurve.LINEAR, EasingCurve.STEP, EasingCurve.STEP_HALF)) {
            fun at(settingsAt: SettingsAt?) = changesAt(
                Go(
                    rows(1, ROBE, mapOf("iris" to "$from")).map { it.copy(replaceGroup = group) },
                    rows(2, ROBE, mapOf("iris" to "$to")).map { it.copy(replaceGroup = group) },
                    emptyList(), TransitionLaneDto(BEAM, startMs = 1_000, timeMs = 2_000, curve = curve, settingsAt = settingsAt),
                ),
                ROBE, "iris", to,
            )
            val what = "$from to $to, group $group on $curve"
            assertEquals(1_000, at(SettingsAt.START), what)
            assertEquals(3_000, at(SettingsAt.END), what)
            if (curve != EasingCurve.STEP) assertEquals(2_000, at(null), what)
        }
    }

    @Test
    fun `an iris inside its range fades along its lane whatever the lane says of settings`() {
        for (settingsAt in SettingsAt.entries) {
            val go = go(ROBE, mapOf("iris" to "100"), mapOf("iris" to "20"), TransitionLaneDto(BEAM, timeMs = 2_000, settingsAt = settingsAt))
            assertEquals(listOf(100, 80, 60, 20), go.levels(ROBE, "iris", 0, 500, 1_000, 2_000), "$settingsAt")
        }
    }

    @Test
    fun `a setting only the outgoing cue sets gives way to one beneath it when its lane says`() {
        val beneath = rows(3, ROBE, mapOf("iris" to "240"), rank = -1)
        val out = Go(rows(1, ROBE, mapOf("iris" to "200")), emptyList(), beneath, TransitionLaneDto(BEAM, timeMs = 2_000, settingsAt = SettingsAt.START))
        assertEquals(0, changesAt(out, ROBE, "iris", 240))
        val end = Go(emptyList(), rows(2, ROBE, mapOf("iris" to "200")), beneath, TransitionLaneDto(BEAM, timeMs = 2_000, settingsAt = SettingsAt.END))
        assertEquals(2_000, changesAt(end, ROBE, "iris", 200))
    }

    // ─── A strobe (P4, stepped-channels plan D2) ─────────────────────────────────────────────

    @Test
    fun `a head coming up late from dark has the lit side's strobe the whole way`() {
        val go = go(ORBIT, mapOf("dimmer" to "0", "strobe" to "255"), mapOf("dimmer" to "200", "strobe" to "110"), TransitionLaneDto(UP, startMs = 1_000, timeMs = 2_000))
        for (ms in 1_020L..3_000 step 20) assertEquals(110, go.level(ms, ORBIT, "strobe"), "at $ms ms")
        assertEquals(100, go.level(2_000, ORBIT, "dimmer"))
    }

    @Test
    fun `a head going down to dark late keeps its strobe until it is out`() {
        val go = go(ORBIT, mapOf("dimmer" to "200", "strobe" to "60"), mapOf("dimmer" to "0", "strobe" to "255"), TransitionLaneDto(DOWN, startMs = 1_000, timeMs = 2_000))
        for (ms in 0L..2_980 step 20) assertEquals(60, go.level(ms, ORBIT, "strobe"), "at $ms ms")
        assertEquals(255, go.level(3_000, ORBIT, "strobe"))
    }

    @Test
    fun `with both sides lit a strobe changes half way along its lane, and two speeds fade`() {
        val lane = TransitionLaneDto(UP, startMs = 1_000, timeMs = 2_000)
        val steps = go(ORBIT, mapOf("dimmer" to "100", "strobe" to "255"), mapOf("dimmer" to "200", "strobe" to "110"), lane)
        assertEquals(2_000, changesAt(steps, ORBIT, "strobe", 110))
        val speeds = go(ORBIT, mapOf("dimmer" to "100", "strobe" to "20"), mapOf("dimmer" to "200", "strobe" to "120"), lane)
        assertEquals(listOf(20, 20, 45, 70, 120), speeds.levels(ORBIT, "strobe", 0, 1_000, 1_500, 2_000, 3_000))
    }

    @Test
    fun `a strobe the incoming cue drops gives way to what is beneath as the light does`() {
        val go = go(ORBIT, mapOf("dimmer" to "200", "strobe" to "60"), mapOf("dimmer" to "100"), TransitionLaneDto(DOWN, timeMs = 2_000), beside = rows(3, ORBIT, mapOf("strobe" to "110"), rank = -1))
        assertEquals(listOf(60, 110), listOf(0L, 2_000).map { go.level(it, ORBIT, "strobe") })
    }

    // ─── Lanes that say what the cue says ────────────────────────────────────────────────────

    @Test
    fun `lanes at the cue's own fade look as no lanes do`() {
        val from = mapOf("dimmer" to "200", "rgbColour" to "#ff0000", "white" to "10")
        val to = mapOf("dimmer" to "40", "rgbColour" to "#0000ff", "white" to "250")
        val go = Go(rows(1, HEX, from), rows(2, HEX, to), emptyList(), *arrayOf(UP, DOWN, COLOUR).map { TransitionLaneDto(it, timeMs = FADE_MS) }.toTypedArray(), curve = EasingCurve.SINE_IN_OUT)
        val cook = resolver.cook(rows(1, HEX, from) + rows(2, HEX, to))
        val plain = CueFades().apply { put(2, 0.0) }
        for (ms in 0L until FADE_MS step 16) {
            val eased = EasingCurve.SINE_IN_OUT.apply(ms / FADE_MS.toDouble())
            plain.advance(listOf(CueFades.Move(1, leaves = true, 1 - eased), CueFades.Move(2, leaves = false, eased)))
            assertEquals(resolver.compose(cook, plain.weights(null)), go.at(ms), "at $ms ms")
        }
    }

    // ─── The fields themselves ───────────────────────────────────────────────────────────────

    @Test
    fun `dividing the rig for a GO moves nothing another fade is moving`() {
        val beside = rows(5, HEX, mapOf("dimmer" to "240", "rgbColour" to "#404040"), rank = 1)
        val from = rows(1, HEX, mapOf("dimmer" to "200", "rgbColour" to "#ff0000"))
        val to = rows(2, HEX, mapOf("dimmer" to "40", "rgbColour" to "#0000ff"))
        val cook = resolver.cook(from + to + beside)
        val fades = CueFades().apply { put(5, 0.0); put(2, 0.0) }
        fun other(weight: Double) = CueFades.Move(5, leaves = false, weight)
        fades.advance(listOf(other(0.3), CueFades.Move(1, leaves = true, 1.0), CueFades.Move(2, leaves = false, 0.0)))
        val before = resolver.compose(cook, fades.weights(null))
        val plan = assertNotNull(
            TransitionPlan.compile(listOf(TransitionLaneDto(COLOUR, startMs = 1_000)), FADE_MS, EasingCurve.LINEAR, TransitionPlan.Change(from, to, beside), TransitionPlan.Rig.of(fixtures)),
        )
        fades.install(plan)
        assertEquals(before, resolver.compose(cook, fades.weights(null)))

        fun moves(ms: Long) = plan.at(ms).let { listOf(CueFades.Move(1, true, 0.0, frame = it), CueFades.Move(2, false, 0.0, frame = it)) }
        fades.advance(moves(500) + other(0.6))
        assertEquals(0.0, fades.weightOf(2), "its colour has yet to start")
        fades.advance(moves(2_000) + other(0.8))
        fades.forget(1)
        fades.drop(plan)
        fades.advance(listOf(other(1.0)))
        assertEquals(1.0, fades.weightOf(2))
        assertTrue(fades.isEmpty)
        val settled = resolver.compose(resolver.cook(to + beside), fades.weights(null)).getValue(HEX)
        assertEquals(AttributeValue.Slider(240u), settled.getValue("dimmer"))
    }

    private companion object {
        const val ORBIT = "orbit"
        const val ROBE = "robe"
        const val STRIP = "strip"
        const val SPOT = "spot"
        const val HEX = "hex"
        const val FADE_MS = 1_000L
    }
}
