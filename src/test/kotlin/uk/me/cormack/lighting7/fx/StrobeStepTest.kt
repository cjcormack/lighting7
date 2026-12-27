package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fixture.TestStrobeShutterHead
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.show.Fixtures
import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A strobe steps across a fade (stepped-channels plan D2 to D4): the lit side has it, two lit sides change
 * half way, and two speeds in one band blend.
 *
 * The Orbit 70 is closed 0–7, strobes 16–131, pulses 140–181 and is open 248–255, its rest. Cues A (1) and
 * B (2) are one stack's, C (3) another's.
 */
class StrobeStepTest {

    private val fixtures = Fixtures().apply {
        register {
            fun add(typeKey: String, key: String, channel: Int) =
                addFixture(FixtureTypeRegistry.instantiateByTypeKey(typeKey, Universe(0, 0), key, key, channel))
            add("gear4music-orbit-70-13ch", ORBIT, 1)
            add("martin-mac-250-mode-4", "mac", 21)
            add("robe-color-spot-575-mode-2", "robe", 51)
            add("imgstageline-wash-42led-13ch", WASH, 81)
            add("kam-liteobar-252-11ch", BAR, 101)
            add("scantastic-4-8ch", "scan", 121)
            addFixture(TestStrobeShutterHead(Universe(0, 0), "shutter", 141))
        }
    }

    private val resolver = CueAssignmentResolver()

    /** Cue [cueId]'s rows on [head], at the [rank]th stack from the bottom. */
    private fun cue(cueId: Int, head: String, vararg values: Pair<String, Any>, rank: Int = 0): List<Assignment> =
        rows(cueId, rank, values.map { (attribute, value) -> Triple(head, attribute, value) })

    private fun rows(cueId: Int, rank: Int, values: List<Triple<String, String, Any>>): List<Assignment> =
        buildCueAssignmentsForCue(
            fixtures,
            CueApplyData(
                cueId = cueId,
                cueName = "cue $cueId",
                adHocFx = emptyList(),
                attributeAssignments = values.map { (head, attribute, value) ->
                    CueAttributeAssignmentDto(targetType = "fixture", targetKey = head, attribute = attribute, value = "$value")
                },
                cueStackId = rank + 1,
                sortOrder = cueId,
            ),
        ).map { it.copy(priority = rank * STACK_PRIORITY_BAND + cueId * 1000) }

    private fun weights(at: Map<Int, Double>, out: Set<Int>, fx: LevelFx? = null): CueAssignmentResolver.FadeWeights {
        val crossings = CueCrossings(at).apply { turn(at.keys, out) }
        return CueAssignmentResolver.FadeWeights(at, crossings, levelFx = fx)
    }

    private fun strobe(rows: List<Assignment>, weights: CueAssignmentResolver.FadeWeights, head: String, attribute: String = "strobe"): Int? =
        when (val value = resolver.compose(resolver.cook(rows), weights)[head]?.get(attribute)) {
            is AttributeValue.Slider -> value.value.toInt()
            is AttributeValue.Setting -> value.channelValue.toInt()
            else -> null
        }

    /** The strobe through a fade taking [out] off and bringing [into] on, at each tenth of it between its ends. */
    private fun fade(
        rows: List<Assignment>, out: Int? = null, into: Int? = null, head: String = ORBIT, attribute: String = "strobe", fx: LevelFx? = null,
    ): List<Int?> = (1..9).map { step ->
        val e = step / 10.0
        val at = buildMap {
            out?.let { put(it, 1 - e) }
            into?.let { put(it, e) }
        }
        strobe(rows, weights(at, setOfNotNull(out), fx), head, attribute)
    }

    private fun steady(level: Int?) = List(9) { level }

    /** [first] to half way, then [second]. */
    private fun halfWay(first: Int?, second: Int?) = List(4) { first } + List(5) { second }

    // ─── One side lit ────────────────────────────────────────────────────────────────────────

    @Test
    fun `an open shutter stands for the whole of a fade up and down`() {
        for ((head, open) in listOf(ORBIT to 248, "mac" to 35, "robe" to 35)) {
            val on = cue(A, head, "dimmer" to 255, "strobe" to open)
            assertEquals(steady(open), fade(on, into = A, head = head), "$head up from nothing")
            assertEquals(steady(open), fade(on, out = A, head = head), "$head down to nothing")
        }
    }

    @Test
    fun `the lit side's strobe stands from a dark cue and to one`() {
        for (level in listOf(248, 60, 160)) {
            val lit = cue(B, ORBIT, "dimmer" to 200, "strobe" to level)
            val dark = cue(A, ORBIT, "dimmer" to 0, "strobe" to 0)
            assertEquals(steady(level), fade(lit + dark, out = A, into = B), "$level up from a closed cue")
            assertEquals(steady(level), fade(lit + dark, out = B, into = A), "$level down to a closed cue")
        }
    }

    @Test
    fun `a closed shutter is dark whatever its dimmer`() {
        val closed = cue(A, ORBIT, "dimmer" to 255, "strobe" to 0)
        val open = cue(B, ORBIT, "dimmer" to 255, "strobe" to 248)
        assertEquals(steady(248), fade(closed + open, out = A, into = B))
        assertEquals(steady(248), fade(closed + open, out = B, into = A))
    }

    // ─── Both lit, or neither ────────────────────────────────────────────────────────────────

    @Test
    fun `two lit sides change half way and touch no band between`() {
        for ((from, to) in listOf(248 to 60, 60 to 160, 160 to 248)) {
            val rows = cue(A, ORBIT, "dimmer" to 255, "strobe" to from) + cue(B, ORBIT, "dimmer" to 120, "strobe" to to)
            assertEquals(halfWay(from, to), fade(rows, out = A, into = B), "$from to $to")
            assertEquals(halfWay(to, from), fade(rows, out = B, into = A), "$to back to $from")
        }
    }

    @Test
    fun `two speeds in one band fade, whichever side is lit`() {
        for (level in listOf(0, 255)) {
            val rows = cue(A, ORBIT, "dimmer" to 255, "strobe" to 20) + cue(B, ORBIT, "dimmer" to level, "strobe" to 120)
            assertEquals((1..9).map { 20 + 10 * it }, fade(rows, out = A, into = B))
        }
    }

    @Test
    fun `neither lit changes half way`() {
        val rows = cue(A, ORBIT, "dimmer" to 0, "strobe" to 60) + cue(B, ORBIT, "dimmer" to 0, "strobe" to 248)
        assertEquals(halfWay(60, 248), fade(rows, out = A, into = B))
    }

    @Test
    fun `a fade where neither cue changes the strobe holds it`() {
        val rows = cue(A, ORBIT, "dimmer" to 255, "strobe" to 60) + cue(B, ORBIT, "dimmer" to 90, "strobe" to 60)
        assertEquals(steady(60), fade(rows, out = A, into = B))
    }

    // ─── A side with no strobe ───────────────────────────────────────────────────────────────

    @Test
    fun `a side with no strobe takes the resting shutter`() {
        val strobing = cue(A, ORBIT, "dimmer" to 255, "strobe" to 60)
        val plain = cue(B, ORBIT, "dimmer" to 255)
        assertEquals(halfWay(60, 248), fade(strobing + plain, out = A, into = B))
        assertEquals(halfWay(248, 60), fade(strobing + plain, out = B, into = A))

        val dark = cue(B, ORBIT, "dimmer" to 0)
        assertEquals(steady(60), fade(strobing + dark, out = A, into = B), "a dark side leaves it strobing to the end")
        assertNull(strobe(dark, weights(emptyMap(), emptySet()), ORBIT), "and the row's going leaves the channel at rest")
    }

    @Test
    fun `a side with no strobe takes the one running beneath, with no jump as the outgoing row goes`() {
        val beneath = cue(C, ORBIT, "dimmer" to 255, "strobe" to 160)
        val strobing = cue(A, ORBIT, "dimmer" to 255, "strobe" to 60, rank = 1)
        val plain = cue(B, ORBIT, "dimmer" to 255, rank = 1)
        val rows = beneath + strobing + plain
        assertEquals(halfWay(60, 160), fade(rows, out = A, into = B))
        assertEquals(160, strobe(beneath + plain, weights(emptyMap(), emptySet()), ORBIT))
        assertEquals(halfWay(160, 60), fade(rows, out = B, into = A))
    }

    @Test
    fun `a side with no strobe over a dark stack is dark only if nothing lights it`() {
        val beneath = cue(C, ORBIT, "dimmer" to 0, "strobe" to 160)
        val strobing = cue(A, ORBIT, "dimmer" to 255, "strobe" to 60, rank = 1)
        assertEquals(steady(60), fade(beneath + strobing + cue(B, ORBIT, "dimmer" to 0, rank = 1), out = A, into = B))
        assertEquals(halfWay(60, 160), fade(beneath + strobing + cue(B, ORBIT, "dimmer" to 9, rank = 1), out = A, into = B))
    }

    @Test
    fun `a side that sets no level is lit by what runs beneath`() {
        val strobeOnly = cue(A, ORBIT, "strobe" to 60, rank = 1)
        assertEquals(halfWay(248, 60), fade(cue(C, ORBIT, "dimmer" to 255) + strobeOnly, into = A))
        assertEquals(halfWay(60, 248), fade(cue(C, ORBIT, "dimmer" to 255) + strobeOnly, out = A))
        assertEquals(steady(60), fade(cue(C, ORBIT, "dimmer" to 255, "strobe" to 0) + strobeOnly, into = A), "the one beneath is shut")
    }

    // ─── Stops, handovers and stacks ─────────────────────────────────────────────────────────

    @Test
    fun `a stop holds the strobe until the light has gone, or hands half way to the one beneath`() {
        val stopping = cue(A, ORBIT, "dimmer" to 255, "strobe" to 60, rank = 1)
        assertEquals(steady(60), fade(stopping, out = A))
        assertEquals(halfWay(60, 160), fade(cue(C, ORBIT, "dimmer" to 255, "strobe" to 160) + stopping, out = A))
        assertEquals(steady(60), fade(cue(C, ORBIT, "dimmer" to 0, "strobe" to 160) + stopping, out = A))
    }

    @Test
    fun `one stack handing over to another changes half way, whichever is above`() {
        for ((from, to) in listOf(0 to 1, 1 to 0)) {
            val rows = cue(A, ORBIT, "dimmer" to 255, "strobe" to 60, rank = from) + cue(C, ORBIT, "dimmer" to 255, "strobe" to 160, rank = to)
            assertEquals(halfWay(60, 160), fade(rows, out = A, into = C), "from rank $from")
        }
    }

    @Test
    fun `a handover from a dark stack and to one keeps the lit strobe`() {
        for ((from, to) in listOf(0 to 1, 1 to 0)) {
            val lit = cue(C, ORBIT, "dimmer" to 255, "strobe" to 160, rank = to)
            val dark = cue(A, ORBIT, "dimmer" to 0, "strobe" to 0, rank = from)
            assertEquals(steady(160), fade(lit + dark, out = A, into = C), "up, from rank $from")
            assertEquals(steady(160), fade(lit + dark, out = C, into = A), "down, from rank $from")
        }
    }

    @Test
    fun `a replacing stack steps in and out half way`() {
        val rows = cue(C, ORBIT, "dimmer" to 255, "strobe" to 160) +
            cue(A, ORBIT, "dimmer" to 255, "strobe" to 60, rank = 1).map { it.copy(replaceGroup = 9) }
        assertEquals(halfWay(160, 60), fade(rows, into = A))
        assertEquals(halfWay(60, 160), fade(rows, out = A))
    }

    @Test
    fun `of two stacks strobing one head the latest has it, higher or lower`() {
        for ((below, above) in listOf(120 to 20, 20 to 120)) {
            val rows = cue(C, ORBIT, "dimmer" to 255, "strobe" to below) + cue(A, ORBIT, "dimmer" to 255, "strobe" to above, rank = 1)
            assertEquals(above, strobe(rows, weights(emptyMap(), emptySet()), ORBIT))
        }
    }

    @Test
    fun `a fade under a stack that holds the strobe moves nothing`() {
        val rows = cue(A, ORBIT, "dimmer" to 255, "strobe" to 60) + cue(B, ORBIT, "dimmer" to 255, "strobe" to 160) +
            cue(C, ORBIT, "dimmer" to 255, "strobe" to 248, rank = 1)
        assertEquals(steady(248), fade(rows, out = A, into = B))
    }

    // ─── Heads ───────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a head with no level channel counts as lit`() {
        val rows = cue(A, "scan", "strobe" to 60) + cue(B, "scan", "strobe" to 0)
        assertEquals(halfWay(60, 0), fade(rows, out = A, into = B, head = "scan"))
    }

    @Test
    fun `a dimmerless head's cells light the strobe on its body`() {
        fun lit(cueId: Int, strobe: Int, colour: String) =
            rows(cueId, 0, listOf(Triple(BAR, "strobe", strobe), Triple("$BAR.cell-2", "rgbColour", colour)))
        assertEquals(steady(90), fade(lit(A, 90, "#ff0000") + lit(B, 0, "#000000"), out = A, into = B, head = BAR))
        assertEquals(halfWay(90, 0), fade(lit(A, 90, "#ff0000") + lit(B, 0, "#0000ff"), out = A, into = B, head = BAR))
    }

    @Test
    fun `an effect on a level lights the side whose cue runs it`() {
        val rows = cue(A, ORBIT, "dimmer" to 0, "strobe" to 60) + cue(B, ORBIT, "dimmer" to 0, "strobe" to 248)
        fun fx(vararg lights: LevelFx.Light) =
            LevelFx { head, attribute -> if (head == ORBIT && attribute == "dimmer") lights.toList() else emptyList() }

        val outgoing = LevelFx.Light(A, priority = A * 1000, before = true, after = false)
        val incoming = LevelFx.Light(B, priority = B * 1000, before = false, after = true)
        assertEquals(steady(60), fade(rows, out = A, into = B, fx = fx(outgoing)))
        assertEquals(steady(248), fade(rows, out = A, into = B, fx = fx(incoming)))
        assertEquals(halfWay(60, 248), fade(rows, out = A, into = B, fx = fx(outgoing, incoming)))
        val adopted = LevelFx.Light(B, priority = B * 1000, before = true, after = true)
        assertEquals(halfWay(60, 248), fade(rows, out = A, into = B, fx = fx(adopted)), "one B took over from A lit both")

        val a = cue(A, ORBIT, "dimmer" to 0, "strobe" to 60)
        assertEquals(halfWay(60, 248), fade(a, out = A, into = B, fx = fx(adopted)), "though B has no row on the head")
        assertEquals(halfWay(60, 248), fade(a, out = A, fx = fx(adopted)), "or is in no fade of its own")
        val handedBack = LevelFx.Light(A, priority = A * 1000, before = true, after = true)
        assertEquals(halfWay(248, 60), fade(a, out = B, into = A, fx = fx(handedBack)), "and back")
    }

    // ─── A closed side's level ───────────────────────────────────────────────────────────────

    private fun dimmer(rows: List<Assignment>, weights: CueAssignmentResolver.FadeWeights): Int? =
        strobe(rows, weights, ORBIT, "dimmer")

    /** The dimmer through a fade, as [fade] reads the strobe. */
    private fun dimmers(rows: List<Assignment>, out: Int? = null, into: Int? = null): List<Int?> =
        fade(rows, out, into, attribute = "dimmer")

    private fun up(level: Int) = (1..9).map { level * it / 10 }

    private fun down(level: Int) = up(level).reversed()

    @Test
    fun `a closed cue's dimmer is left out of its fade`() {
        val closed = cue(A, ORBIT, "dimmer" to 255, "strobe" to 0)
        val open = cue(B, ORBIT, "dimmer" to 50, "strobe" to 248)
        val rows = closed + open
        assertEquals(steady(248), fade(rows, out = A, into = B))
        assertEquals(up(50), dimmers(rows, out = A, into = B))
        assertEquals(steady(248), fade(rows, out = B, into = A))
        assertEquals(down(50), dimmers(rows, out = B, into = A))

        val landed = weights(mapOf(A to 1.0, B to 0.0), setOf(B))
        assertEquals(255 to 0, dimmer(rows, landed) to strobe(rows, landed, ORBIT), "lands as stored")
        assertEquals(255, dimmer(closed, weights(emptyMap(), emptySet())), "and stands as stored")
    }

    @Test
    fun `a closed cue's dimmer lights nothing where no side is lit`() {
        val closed = cue(A, ORBIT, "dimmer" to 255, "strobe" to 0)
        for ((label, other) in listOf(
            "nothing" to emptyList(),
            "an open cue at 0" to cue(B, ORBIT, "dimmer" to 0, "strobe" to 248),
            "an open cue with no dimmer" to cue(B, ORBIT, "strobe" to 248),
            "a cue with no strobe, at 0" to cue(B, ORBIT, "dimmer" to 0),
        )) {
            val b = B.takeIf { other.isNotEmpty() }
            for ((out, into) in listOf(A to b, b to A)) {
                assertEquals(steady(0), dimmers(closed + other, out, into), "$out to $into, over $label")
                assertEquals(steady(0), fade(closed + other, out, into), "shut, $out to $into, over $label")
            }
        }
    }

    @Test
    fun `a side closed by the strobe beneath is left out as well`() {
        val beneath = cue(C, ORBIT, "strobe" to 0)
        val plain = cue(A, ORBIT, "dimmer" to 255, rank = 1)
        val open = cue(B, ORBIT, "dimmer" to 50, "strobe" to 248, rank = 1)
        assertEquals(steady(248), fade(beneath + plain + open, out = A, into = B))
        assertEquals(up(50), dimmers(beneath + plain + open, out = A, into = B))
    }

    @Test
    fun `what else lights the head keeps its level beside a closed cue`() {
        val closed = cue(A, ORBIT, "dimmer" to 255, "strobe" to 0, rank = 1)
        val beneath = cue(C, ORBIT, "dimmer" to 100)
        assertEquals(steady(100), dimmers(beneath + closed, out = A))
        assertEquals(steady(248), fade(beneath + closed, out = A))
    }

    @Test
    fun `a dimmer whose closed strobe a standing stack covers still fades`() {
        val covered = cue(A, ORBIT, "dimmer" to 200, "strobe" to 0)
        val standing = cue(C, ORBIT, "strobe" to 60, rank = 1)
        assertEquals(steady(60), fade(covered + standing, out = A))
        assertEquals(down(200), dimmers(covered + standing, out = A))
    }

    @Test
    fun `a handover and a replacing stack leave out the closed one's dimmer`() {
        for ((from, to) in listOf(0 to 1, 1 to 0)) {
            val rows = cue(A, ORBIT, "dimmer" to 255, "strobe" to 0, rank = from) + cue(C, ORBIT, "dimmer" to 50, "strobe" to 248, rank = to)
            assertEquals(up(50), dimmers(rows, out = A, into = C), "handed over from rank $from")
            assertEquals(down(50), dimmers(rows, out = C, into = A), "and back to it")
        }
        fun replacing(level: Int, strobe: Int) =
            cue(A, ORBIT, "dimmer" to level, "strobe" to strobe, rank = 1).map { it.copy(replaceGroup = 9) }
        val overClosed = cue(C, ORBIT, "dimmer" to 255, "strobe" to 0) + replacing(50, 248)
        val closing = cue(C, ORBIT, "dimmer" to 50, "strobe" to 248) + replacing(255, 0)
        assertEquals(steady(248), fade(overClosed, into = A))
        for ((expected, sent) in listOf(
            up(50) to dimmers(overClosed, into = A),
            down(50) to dimmers(overClosed, out = A),
            down(50) to dimmers(closing, into = A),
            up(50) to dimmers(closing, out = A),
        )) {
            // The fold truncates as it blends, so it may read one under.
            assertTrue(expected.zip(sent).all { (e, s) -> s!! in e - 1..e }, "$sent for $expected")
        }
    }

    @Test
    fun `a closed cue that lands while the stack's last one still goes out stays dark`() {
        val going = cue(A, ORBIT, "dimmer" to 50, "strobe" to 248)
        val closed = cue(B, ORBIT, "dimmer" to 255, "strobe" to 0)
        val landed = weights(mapOf(A to 0.7), setOf(A))
        assertEquals(35 to 248, dimmer(going + closed, landed) to strobe(going + closed, landed, ORBIT))
        assertEquals(255 to 0, weights(emptyMap(), emptySet()).let { dimmer(closed, it) to strobe(closed, it, ORBIT) }, "then alone, as stored")

        val covered = closed + cue(C, ORBIT, "strobe" to 60, rank = 1)
        assertEquals(255, dimmer(covered, weights(emptyMap(), emptySet())), "a strobe standing above it opens it")
    }

    @Test
    fun `one closed stack handing to another keeps the head shut over a lit one, either way`() {
        val lit = cue(C, ORBIT, "dimmer" to 255, "strobe" to 248)
        for ((from, to) in listOf(1 to 2, 2 to 1)) {
            val rows = lit + cue(A, ORBIT, "dimmer" to 50, "strobe" to 0, rank = from) + cue(B, ORBIT, "strobe" to 0, rank = to)
            assertEquals(steady(0), fade(rows, out = A, into = B), "from rank $from")
        }
    }

    @Test
    fun `an incoming cue with no strobe is closed by what it lands on, not opened by the strobe going out`() {
        val beneath = cue(C, ORBIT, "dimmer" to 50, "strobe" to 0)
        for ((from, to) in listOf(1 to 2, 2 to 1)) {
            val rows = beneath + cue(A, ORBIT, "strobe" to 60, rank = from) + cue(B, ORBIT, "dimmer" to 255, rank = to)
            assertEquals(steady(60), fade(rows, out = A, into = B), "from rank $from")
            assertEquals(steady(50), dimmers(rows, out = A, into = B), "from rank $from")
        }
    }

    @Test
    fun `a closed cue's colour is left out where it is the level`() {
        val head = TestStrobeShutterHead(Universe(0, 0), "level", 1).let { StrobeHead.of(it, "shutter")!! }
            .copy(levels = listOf(HeadIntensity.LevelAttribute(ORBIT, "rgbColour")))
        fun side(cueId: Int, shutter: Int, colour: String): List<Assignment> {
            val template = cue(cueId, ORBIT, "dimmer" to 0).single()
            return listOf(
                template.copy(attribute = "shutter", category = AttributeCategory.STROBE, value = AttributeValue.Setting(shutter.toUByte()), strobe = head),
                template.copy(
                    attribute = "rgbColour", category = AttributeCategory.COLOUR, colourIsIntensity = true,
                    value = AttributeValue.Colour(parseExtendedColour(colour)),
                ),
            )
        }
        val rows = side(A, 0, "#ff0000") + side(B, 64, "#0000c8")
        fun colour(e: Double, out: Int, into: Int) =
            (resolver.compose(resolver.cook(rows), weights(mapOf(out to 1 - e, into to e), setOf(out)))[ORBIT]!!["rgbColour"] as AttributeValue.Colour).value.color
        assertEquals(Color(0, 0, 100), colour(0.5, A, B))
        assertEquals(Color(0, 0, 50), colour(0.75, B, A))
    }

    // ─── A row's own fade ────────────────────────────────────────────────────────────────────

    @Test
    fun `a strobe row's own fade snaps where another cue sets the strobe too`() {
        fun fadesOf(rows: List<Assignment>): Map<CueAssignmentResolver.Key, Long> = rows.map { it.copy(fadeDurationMs = 2000) }.let { all ->
            resolver.fadeDurationsFor(resolver.cook(all), all.groupBy { CueAssignmentResolver.Key.fixture(it.targetKey, it.attribute) }.mapValues { it.value.maxBy(Assignment::priority) })
        }
        val key = CueAssignmentResolver.Key.fixture(ORBIT, "strobe")
        val above = cue(A, ORBIT, "strobe" to 248, rank = 1)
        assertNull(fadesOf(cue(C, ORBIT, "strobe" to 60) + above)[key])
        assertEquals(2000L, fadesOf(above)[key])
    }

    @Test
    fun `a strobe stored as a setting follows the same rule`() {
        val rows = cue(A, "shutter", "shutter" to 0) + cue(B, "shutter", "shutter" to 128)
        assertEquals(steady(128), fade(rows, out = A, into = B, head = "shutter", attribute = "shutter"))
        val open = cue(A, "shutter", "shutter" to 64)
        assertEquals(halfWay(64, 128), fade(open + cue(B, "shutter", "shutter" to 128), out = A, into = B, head = "shutter", attribute = "shutter"))
    }

    // ─── The Wash 42, whose strobe is on its dimmer's channel ────────────────────────────────

    @Test
    fun `a Wash 42 side that sets a strobe is lit by it, and one that does not is its dimmer's`() {
        val strobing = cue(A, WASH, "strobe" to 200)
        assertEquals(halfWay(200, null), fade(strobing + cue(B, WASH, "dimmer" to 100), out = A, into = B, head = WASH))
        assertEquals(steady(200), fade(strobing + cue(B, WASH, "dimmer" to 0), out = A, into = B, head = WASH))
        assertEquals(steady(200), fade(strobing, out = A, head = WASH))
        assertEquals(steady(null), fade(cue(A, WASH, "dimmer" to 100, "strobe" to 0), out = A, head = WASH), "a strobe at 0 leaves the dimmer")
        assertEquals(
            down(100), fade(cue(A, WASH, "dimmer" to 100, "strobe" to 0), out = A, head = WASH, attribute = "dimmer"),
            "which fades: nothing closes the channel",
        )
    }

    @Test
    fun `a hand-built row with no head behind it composes latest on top`() {
        val rows = (cue(A, ORBIT, "strobe" to 200) + cue(B, ORBIT, "strobe" to 60)).map { it.copy(strobe = null) }
        assertEquals(60, strobe(rows, weights(emptyMap(), emptySet()), ORBIT))
        assertTrue(resolver.cook(rows).let { resolver.compose(it, weights(emptyMap(), emptySet())) }.isNotEmpty())
    }

    private companion object {
        const val A = 1
        const val B = 2
        const val C = 3
        const val ORBIT = "orbit"
        const val WASH = "wash"
        const val BAR = "bar"
    }
}
