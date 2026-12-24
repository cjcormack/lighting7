package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [weights] as a GO's crossfade reaches them, [outgoing] going out from full as [incoming] comes in from nothing. */
internal fun crossfadeWeights(weights: Map<Int, Double>, outgoing: Int, incoming: Int): CueAssignmentResolver.FadeWeights {
    val now = HashMap(mapOf(outgoing to 1.0, incoming to 0.0))
    val crossings = CueCrossings(now)
    crossings.turn(setOf(outgoing, incoming), out = setOf(outgoing))
    now.putAll(weights)
    crossings.follow(now.keys)
    return CueAssignmentResolver.FadeWeights(now, crossings)
}

/**
 * A crossfade's cues blend their dimmer on their own, and whatever else holds the head joins the
 * result by highest-takes-precedence, at every point of the fade: [CueCrossfadeDriver] through to DMX.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CueCrossfadeHtpTest {

    private class Rig(scope: TestScope) {
        val universe = Universe(0, 0)
        val controller = MockDmxController(universe)
        val fixtures = Fixtures()
        val engine: FxEngine
        val driver: CueCrossfadeDriver
        val playback: PlaybackLevels
        private var seq = 0L

        init {
            fixtures.register {
                addController(controller)
                val hex = addFixture(HexFixture(universe, "hex-a", "Hex A", 1))
                createGroup<HexFixture>("hexes") { addSpread(listOf(hex)) }
            }
            val store = ProgrammerStore()
            engine = FxEngine(
                fixtures = fixtures,
                speedMasters = SpeedMasterBank(),
                programmerStore = store,
                layerResolver = LayerResolver(CueAssignmentResolver(), store),
            )
            driver = CueCrossfadeDriver(engine) { scope.currentTime }
            playback = PlaybackLevels(engine.cueLayer, { fixtures }, { ++seq })
        }

        fun cue(cueId: Int, level: Int, priority: Int, weight: Double = 1.0, attribute: String = "dimmer") = engine.cueLayer.setAssignments(
            cueId,
            listOf(
                CueAssignmentResolver.Assignment(
                    cueId = cueId, priority = priority, fadeWeight = 1.0, targetKey = "hex-a", targetIsGroup = false,
                    attribute = attribute, category = AttributeCategory.DIMMER,
                    value = CueAssignmentResolver.AttributeValue.Slider(level.toUByte()),
                ),
            ),
            weight = weight,
        )

        fun playbackLevel(level: Int) = assertTrue(playback.set(HEX_DIMMER, level / 255.0))

        fun cuePair(from: Int?, to: Int?) {
            if (from != null) cue(OUT, from, LOW)
            if (to != null) cue(IN, to, HIGH, weight = 0.0)
        }

        val out: Int get() = controller.currentValues[1]?.toInt() ?: 0
    }

    private enum class Hold(val put: Rig.(Int) -> Unit) {
        PLAYBACK_LEVEL({ playbackLevel(it) }),
        LOOSE_CUE({ cue(30, it, CueHolds.loosePriority(1)) }),
        SECOND_STACK({ cue(40, it, stackPriority(StackRanks.Place(StackRanks.Band.SHOW, 9), 0)) }),
    }

    /** What is on stage each 100 ms of a [FADE_MS] fade [start] has begun, by its progress. */
    private fun TestScope.sampled(rig: Rig): Map<Double, Int> = buildMap {
        for (ms in 0..FADE_MS step 100) {
            put(ms / FADE_MS.toDouble(), rig.out)
            testScheduler.advanceTimeBy(100)
            runCurrent()
        }
    }

    private fun Rig.start(scope: TestScope, stackId: Int, from: Int?, to: Int?, ms: Int = FADE_MS, incomingFrom: Double = 0.0) {
        driver.start(stackId, from, to, ms.toLong(), EasingCurve.LINEAR, scope.backgroundScope, incomingFrom)
    }

    private fun Rig.release(scope: TestScope, stackId: Int, from: Map<Int, Double>, ms: Int = FADE_MS) {
        driver.startRelease(stackId, from, ms.toLong(), EasingCurve.LINEAR, scope.backgroundScope)
    }

    /** Stop [stackId] as the manager does: its GO's two cues go out from where they stand. */
    private fun Rig.stop(scope: TestScope, stackId: Int, vararg cues: Int, ms: Int = FADE_MS) {
        driver.detach(stackId)
        release(scope, stackId, cues.associateWith { engine.cueLayer.fadeWeightOf(it) }, ms)
    }

    /** Nothing on stage may move further in a tick than the steepest fade here does. */
    private fun TestScope.assertNoJump(what: String, rig: Rig, ms: Int = FADE_MS * 2) {
        var last = rig.out
        for (at in 0..ms step 16) {
            val now = rig.out
            assertTrue(abs(now - last) <= 12, "$what jumps from $last to $now at $at ms")
            last = now
            testScheduler.advanceTimeBy(16)
            runCurrent()
        }
    }

    /**
     * One stack's GOs and stops, with [CueStackManager]'s calls on the driver and the cue layer.
     * [cues] is each cue's level, null for one that does not set the head.
     */
    private class StackModel(val scope: TestScope, val rig: Rig, val stackId: Int, val cues: Map<Int, Int?>) {
        var live: Int? = null
        private var goEndsAt = 0L
        val going: Boolean get() = scope.currentTime < goEndsAt + CueCrossfadeDriver.CROSSFADE_TICK_MS

        fun snapTo(cueId: Int) {
            put(cueId, 1.0)
            live = cueId
        }

        fun go(cueId: Int, ms: Int) {
            if (live == null) rig.driver.detachRelease(stackId)
            rig.driver.cancel(stackId, isHeld = { false }, returning = cueId, keepReleases = true)
            rig.driver.forgetOutgoing(cueId)
            val from = if (rig.engine.cueLayer.hasAssignments(cueId)) rig.engine.cueLayer.fadeWeightOf(cueId) else 0.0
            put(cueId, from)
            rig.driver.start(stackId, live, cueId, ms.toLong(), EasingCurve.LINEAR, scope.backgroundScope, incomingFrom = from)
            live = cueId
            goEndsAt = scope.currentTime + ms
        }

        fun stop(ms: Int) {
            val out = listOfNotNull(live, rig.driver.detach(stackId)?.outgoingCueId)
            rig.driver.startRelease(
                stackId, out.associateWith { rig.engine.cueLayer.fadeWeightOf(it) }, ms.toLong(), EasingCurve.LINEAR, scope.backgroundScope,
            )
            live = null
            goEndsAt = 0
        }

        private fun put(cueId: Int, weight: Double) {
            val level = cues.getValue(cueId)
            rig.cue(cueId, level ?: 1, stackPriority(StackRanks.Place(StackRanks.Band.SHOW, stackId), cueId), weight, if (level == null) "white" else "dimmer")
        }
    }

    private fun Rig.startPair(scope: TestScope, from: Int?, to: Int?) {
        cuePair(from, to)
        driver.start(STACK, OUT, IN, FADE_MS.toLong(), EasingCurve.LINEAR, scope.backgroundScope)
        scope.runCurrent()
    }

    private fun blended(from: Int?, to: Int?, p: Double): Double = (from ?: 0) * (1 - p) + (to ?: 0) * p

    private fun assertLevels(what: String, seen: Map<Double, Int>, expected: (Double) -> Double) {
        for ((p, level) in seen) {
            // A fade ticks each 16 ms, so a sample can be a tick behind its progress.
            val slack = 1.0 + abs(expected((p - 0.02).coerceAtLeast(0.0)) - expected(p))
            assertTrue(abs(level - expected(p)) <= slack, "$what at $p: $level, not ${expected(p)} — ${seen.values}")
        }
    }

    @Test
    fun `a hold on the head joins a crossfade at its own level, above or below it`() {
        for (hold in Hold.entries) for ((from, to) in PAIRS) for (held in listOf(76, 125, 230)) runTest {
            val rig = Rig(this)
            hold.put(rig, held)
            rig.startPair(this, from, to)

            assertLevels("$hold at $held under $from to $to", sampled(rig)) { p -> maxOf(blended(from, to, p), held.toDouble()) }
        }
    }

    @Test
    fun `a hold joins one stack taking over from another the same way`() {
        for (hold in Hold.entries) for ((from, to) in PAIRS) for (held in listOf(76, 125, 230)) runTest {
            val rig = Rig(this)
            hold.put(rig, held)
            rig.cuePair(from, to)
            rig.driver.start(STACK, null, IN, FADE_MS.toLong(), EasingCurve.LINEAR, backgroundScope)
            rig.driver.startRelease(OTHER_STACK, mapOf(OUT to 1.0), FADE_MS.toLong(), EasingCurve.LINEAR, backgroundScope, pacedBy = STACK)
            runCurrent()

            assertLevels("$hold at $held, stacks $from to $to", sampled(rig)) { p -> maxOf(blended(from, to, p), held.toDouble()) }
        }
    }

    @Test
    fun `a crossfade with nothing else on the head blends linearly`() {
        for ((from, to) in PAIRS) runTest {
            val rig = Rig(this)
            rig.startPair(this, from, to)

            assertLevels("$from to $to", sampled(rig)) { p -> blended(from, to, p) }
        }
    }

    @Test
    fun `one stack stopped as another starts crosses to it`() = runTest {
        val rig = Rig(this)
        rig.cue(OUT, 204, LOW)
        rig.cue(IN, 204, HIGH, weight = 0.0)
        rig.driver.startRelease(OTHER_STACK, mapOf(OUT to 1.0), FADE_MS.toLong(), EasingCurve.LINEAR, backgroundScope)
        rig.driver.start(STACK, null, IN, FADE_MS.toLong(), EasingCurve.LINEAR, backgroundScope)
        runCurrent()

        assertLevels("two stacks", sampled(rig)) { 204.0 }
    }

    @Test
    fun `another stack's release does not dip a crossfade`() = runTest {
        val rig = Rig(this)
        rig.cue(40, 100, LOW - 1)
        rig.driver.startRelease(OTHER_STACK, mapOf(40 to 1.0), FADE_MS * 2L, EasingCurve.LINEAR, backgroundScope)
        rig.startPair(this, 204, 204)

        assertLevels("the pair", sampled(rig)) { 204.0 }
    }

    @Test
    fun `a stack released beside a GO whose outgoing cue does not set the head crosses to its incoming cue`() {
        for (releaseFirst in listOf(true, false)) runTest {
            val rig = Rig(this)
            rig.cue(40, 204, LOW - 1)
            rig.cuePair(null, 204)
            if (releaseFirst) rig.release(this, OTHER_STACK, mapOf(40 to 1.0))
            rig.start(this, STACK, OUT, IN)
            if (!releaseFirst) rig.release(this, OTHER_STACK, mapOf(40 to 1.0))
            runCurrent()

            assertLevels("the head", sampled(rig)) { 204.0 }
        }
    }

    @Test
    fun `two stacks' GOs over the same time cross one's outgoing cue with the other's incoming`() = runTest {
        val rig = Rig(this)
        rig.cue(OUT, 204, LOW)
        rig.cue(41, 204, HIGH, weight = 0.0)
        rig.start(this, STACK, OUT, IN)
        rig.start(this, OTHER_STACK, 40, 41)
        runCurrent()

        assertLevels("the head", sampled(rig)) { 204.0 }
    }

    @Test
    fun `two stacks released together never add up`() {
        for (held in listOf(null, 50)) runTest {
            val rig = Rig(this)
            held?.let { rig.playbackLevel(it) }
            rig.cue(OUT, 204, LOW)
            rig.cue(40, 204, LOW - 1)
            rig.release(this, STACK, mapOf(OUT to 1.0))
            rig.release(this, OTHER_STACK, mapOf(40 to 1.0))
            runCurrent()

            assertLevels("over $held", sampled(rig)) { p -> maxOf(204 * (1 - p), (held ?: 0).toDouble()) }
        }
    }

    @Test
    fun `two first GOs together never add up`() {
        for (held in listOf(null, 50)) runTest {
            val rig = Rig(this)
            held?.let { rig.playbackLevel(it) }
            rig.cue(IN, 204, LOW, weight = 0.0)
            rig.cue(41, 204, HIGH, weight = 0.0)
            rig.start(this, STACK, null, IN)
            rig.start(this, OTHER_STACK, null, 41)
            runCurrent()

            assertLevels("over $held", sampled(rig)) { p -> maxOf(204 * p, (held ?: 0).toDouble()) }
        }
    }

    @Test
    fun `a stack stopped mid-crossfade goes out from its blend, whatever else is releasing`() {
        for (other in listOf(null, 204)) runTest {
            val rig = Rig(this)
            other?.let { rig.cue(40, it, LOW - 1) }
            rig.startPair(this, 204, 204)
            testScheduler.advanceTimeBy(FADE_MS / 2L)
            runCurrent()
            if (other != null) rig.release(this, OTHER_STACK, mapOf(40 to 1.0))
            rig.stop(this, STACK, OUT, IN)
            runCurrent()

            assertLevels("beside $other", sampled(rig)) { p -> 204 * (1 - p) }
        }
    }

    @Test
    fun `a paced release that joins its GO's fade late crosses from where it stands`() = runTest {
        for ((late, cancelled) in listOf(16 to false, 300 to false, 300 to true)) {
            val rig = Rig(this)
            rig.cue(OUT, 102, LOW)
            rig.cue(IN, 102, HIGH, weight = 0.0)
            rig.start(this, STACK, null, IN)
            advance(late)
            rig.driver.startRelease(OTHER_STACK, mapOf(OUT to 1.0), FADE_MS.toLong(), EasingCurve.LINEAR, backgroundScope, pacedBy = STACK)
            advance(200)
            if (cancelled) {
                val before = rig.engine.cueLayer.fadeWeightOf(OUT)
                rig.driver.detach(STACK)
                advance(16)
                val after = rig.engine.cueLayer.fadeWeightOf(OUT)
                assertTrue(after in before - 0.05..before, "the release goes on alone from $before, not $after")
            } else {
                assertEquals(setOf(102), levels(rig, FADE_MS).toSet(), "joined $late ms in")
            }
        }
    }

    @Test
    fun `a stack stopped as it crosses from another goes out from their blend`() = runTest {
        val rig = Rig(this)
        rig.cuePair(204, 204)
        rig.release(this, OTHER_STACK, mapOf(OUT to 1.0))
        rig.start(this, STACK, null, IN)
        testScheduler.advanceTimeBy(FADE_MS / 2L)
        runCurrent()
        assertEquals(204, rig.out)
        rig.stop(this, STACK, IN)
        runCurrent()

        assertEquals(204, rig.out, "the stop itself moves nothing")
        assertNoJump("the release", rig)
        assertEquals(0, rig.out)
    }

    @Test
    fun `a stack started as one stopped mid-crossfade goes out crosses from its blend`() = runTest {
        val rig = Rig(this)
        rig.startPair(this, 204, 204)
        testScheduler.advanceTimeBy(FADE_MS / 2L)
        runCurrent()
        rig.stop(this, STACK, OUT, IN)
        rig.cue(41, 204, HIGH + 1, weight = 0.0)
        rig.start(this, OTHER_STACK, null, 41)
        runCurrent()

        assertLevels("the head", sampled(rig)) { 204.0 }
    }

    @Test
    fun `a GO back onto a cue part way down in its release rises from there with no dip`() {
        for (from in listOf(100, 204)) runTest {
            val rig = Rig(this)
            rig.cue(OUT, from, LOW)
            rig.cue(IN, 204, HIGH, weight = 0.5)
            val before = rig.out
            rig.start(this, STACK, OUT, IN, incomingFrom = 0.5)
            runCurrent()

            assertEquals(before, rig.out)
            assertLevels("from $from", sampled(rig)) { p -> before * (1 - p) + 204 * p }
        }
    }

    /** Every time a GO or a stop lands, the output must stand where it was. */
    private inline fun TestScope.landing(what: String, rig: Rig, change: () -> Unit) {
        val before = rig.out
        change()
        runCurrent()
        assertTrue(abs(rig.out - before) <= 1, "$what moves the head from $before to ${rig.out}")
    }

    private fun TestScope.advance(ms: Int) {
        testScheduler.advanceTimeBy(ms.toLong())
        runCurrent()
    }

    /** What is on stage each 100 ms of [ms] from now. */
    private fun TestScope.levels(rig: Rig, ms: Int): List<Int> = buildList {
        add(rig.out)
        repeat(ms / 100) {
            advance(100)
            add(rig.out)
        }
    }

    private fun assertRises(what: String, seen: List<Int>) =
        assertTrue(seen.zipWithNext().all { (a, b) -> b >= a }, "$what dips: $seen")

    @Test
    fun `a GO back onto either cue of a stack stopped mid-crossfade rises from where the blend stands`() {
        for (back in listOf(OUT, IN)) for (held in listOf(null, 50)) for (replaces in listOf(false, true)) runTest {
            val rig = Rig(this)
            held?.let { rig.cue(40, it, priority = 0) }
            if (replaces) for (cueId in listOf(OUT, IN)) rig.engine.cueLayer.setReplaceGroup(cueId, STACK)
            val stack = StackModel(this, rig, STACK, mapOf(OUT to 204, IN to 204))
            stack.snapTo(OUT)
            stack.go(IN, FADE_MS)
            advance(500)
            landing("the stop", rig) { stack.stop(2_000) }
            advance(400)
            landing("the GO onto $back over $held, replacing $replaces,", rig) { stack.go(back, FADE_MS) }

            assertRises("onto $back over $held, replacing $replaces,", levels(rig, 2_000))
            assertEquals(204, rig.out)
        }
    }

    /** The stops are long enough that a GO always brings its cue in faster than the others go. */
    @Test
    fun `a level every cue of a stack holds never dips after a GO, however it was stopped before`() {
        for (seed in 0 until SEQUENCES) runTest {
            val random = Random(seed)
            val rig = Rig(this)
            val stack = StackModel(this, rig, STACK, listOf(10, 20, 30).associateWith { 204 })
            stack.snapTo(10)
            val steps = ArrayList<String>()
            repeat(4) {
                val cue = stack.cues.keys.filter { it != stack.live }.random(random)
                val (goFor, stopFor) = List(2) { random.nextInt(1, 10) * 100 }
                steps += "GO $cue +$goFor"
                landing("seed $seed: $steps", rig) { stack.go(cue, FADE_MS) }
                assertRises("seed $seed: $steps", levels(rig, goFor))
                steps += "stop +$stopFor"
                landing("seed $seed: $steps", rig) { stack.stop(10_000) }
                advance(stopFor)
            }
        }
    }

    @Test
    fun `a GO back onto a cue another stack is crossing from keeps the blend`() = runTest {
        val rig = Rig(this)
        val from = StackModel(this, rig, OTHER_STACK, mapOf(OUT to 204))
        val to = StackModel(this, rig, STACK, mapOf(IN to 204))
        from.snapTo(OUT)
        from.stop(FADE_MS)
        to.go(IN, FADE_MS)
        advance(500)
        landing("the GO back", rig) { from.go(OUT, FADE_MS) }

        assertEquals(List(11) { 204 }, levels(rig, FADE_MS))
    }

    @Test
    fun `a cue nearly in does not add to a higher one that turns to go out`() = runTest {
        val rig = Rig(this)
        val low = StackModel(this, rig, STACK, mapOf(IN to 71))
        val high = StackModel(this, rig, OTHER_STACK, mapOf(40 to 211))
        high.go(40, 2_000)
        low.go(IN, 1_050)
        advance(1_000)
        landing("the stop", rig) { high.stop(FADE_MS) }

        val seen = levels(rig, FADE_MS)
        assertEquals(seen.max(), seen.first(), "$seen")
        assertEquals(71, rig.out)
    }

    /** Three stacks' GOs and stops at random, over random levels, each to land without moving the head. */
    @Test
    fun `no sequence of GOs and stops moves the head as one lands`() {
        for (seed in 0 until SEQUENCES) runTest {
            val random = Random(seed)
            val rig = Rig(this)
            if (random.nextBoolean()) rig.playbackLevel(random.nextInt(20, 200))
            val stacks = (1..3).map { id ->
                StackModel(this, rig, id, (0..2).associate { id * 10 + it to random.nextInt(0, 256).takeIf { level -> level > 40 } })
            }
            val steps = ArrayList<String>()
            repeat(14) {
                val stack = stacks.random(random)
                val ms = random.nextInt(4, 25) * 100
                // A GO during its own stack's GO fade is left to jump (cue-transitions plan, D4).
                if (stack.live != null && (stack.going || random.nextInt(3) == 0)) {
                    steps += "stop ${stack.stackId} in $ms"
                    landing("seed $seed: $steps", rig) { stack.stop(ms) }
                } else {
                    val cue = stack.cues.keys.filter { it != stack.live }.random(random)
                    steps += "GO $cue in $ms"
                    landing("seed $seed: $steps", rig) { stack.go(cue, ms) }
                }
                val wait = random.nextInt(0, 90) * 16
                steps += "+$wait"
                var last = rig.out
                repeat(wait / 16) {
                    advance(16)
                    assertTrue(abs(rig.out - last) <= STEEPEST, "seed $seed: $steps steps from $last to ${rig.out}")
                    last = rig.out
                }
            }
        }
    }

    @Test
    fun `fades of different lengths and starts never jump`() {
        for (offset in listOf(0, 300, 700)) for ((releaseMs, goMs) in listOf(400 to 1500, 1500 to 400, 900 to 1000)) for (from in listOf(null, 50, 204)) runTest {
            val rig = Rig(this)
            rig.cue(40, 204, LOW - 1)
            rig.cuePair(from, 204)
            rig.start(this, STACK, OUT, IN, goMs)
            testScheduler.advanceTimeBy(offset.toLong())
            runCurrent()
            rig.release(this, OTHER_STACK, mapOf(40 to 1.0), releaseMs)
            runCurrent()

            assertNoJump("$from to 204 in $goMs, 204 out in $releaseMs from $offset", rig)
            assertEquals(204, rig.out)
        }
    }

    @Test
    fun `a stopping stack fades down to a playback level, not on top of it`() = runTest {
        val rig = Rig(this)
        rig.playbackLevel(76)
        rig.cue(OUT, 204, LOW)
        rig.driver.startRelease(STACK, mapOf(OUT to 1.0), FADE_MS.toLong(), EasingCurve.LINEAR, backgroundScope)
        runCurrent()

        assertLevels("the release", sampled(rig)) { p -> maxOf(204 * (1 - p), 76.0) }
    }

    @Test
    fun `two low playback levels give the higher, not their sum`() = runTest {
        val rig = Rig(this)
        rig.playbackLevel(76)
        rig.playback.set(PlaybackLevels.Key(CueTargetDto("group", "hexes"), "dimmer"), 60 / 255.0)

        assertEquals(76, rig.out)
    }

    /** A palette or Look pad composes by latest-takes-precedence, so it stands whatever the pair does. */
    @Test
    fun `a pad hold stays on top through a crossfade, above or below it`() {
        for (held in listOf(30, 230)) runTest {
            val rig = Rig(this)
            rig.cue(PadHolds.PAD_CUE_BASE - 1, held, CueHolds.loosePriority(1))
            rig.startPair(this, 204, 50)

            assertLevels("the pad at $held", sampled(rig)) { held.toDouble() }
        }
    }

    private companion object {
        const val FADE_MS = 1_000
        const val SEQUENCES = 300
        /** The most a head may move in a tick: near twice what one cue's fastest fade here does. */
        const val STEEPEST = 18
        const val STACK = 1
        const val OTHER_STACK = 2
        const val OUT = 10
        const val IN = 20
        val LOW = stackPriority(StackRanks.Place(StackRanks.Band.SHOW, 1), 0)
        val HIGH = stackPriority(StackRanks.Place(StackRanks.Band.SHOW, 1), 1)
        /** Each side's level, null for a cue that does not set the head. */
        val PAIRS = listOf(204 to 204, 50 to 200, 200 to 50, null to 200, 200 to null)
        val HEX_DIMMER = PlaybackLevels.Key(CueTargetDto("fixture", "hex-a"), "dimmer")
    }
}
