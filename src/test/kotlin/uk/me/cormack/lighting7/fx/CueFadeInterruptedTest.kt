package uk.me.cormack.lighting7.fx

import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Test
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.models.CueStackOverShow
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.MoveInDarkSettings
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A GO during a running fade starts from what the stage shows ([StageHold]).
 *
 * The fades run on [now], which only [step] moves, so a level is exact once the fade's loop has read it.
 */
class CueFadeInterruptedTest : RouteIntegrationTest() {

    /** A fade's loop ends only when its clock reaches the fade's end, and closing the show does not stop it. */
    @After
    fun endEveryFade() = step(600_000)

    private val manager get() = state.show.cueStackManager
    private val engine get() = state.show.fxEngine
    private val cueLayer get() = engine.cueLayer

    private val now = AtomicLong(1_000_000)

    private fun step(ms: Long) {
        now.addAndGet(ms)
    }

    /** One cue as a test writes it: its (fixture, attribute) values. */
    private class Q(val fadeMs: Long?, vararg val rows: Pair<Pair<String, String>, String>, val curve: EasingCurve = EasingCurve.LINEAR)

    private class Rig(val stack: Int, val cues: List<Int>, val entries: List<Int>)

    private fun patch() {
        manager.crossfadeClock = now::get
        LocateTestSupport.seedHex(state, projectId, "hex", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 21)
        LocateTestSupport.seedFixture(state, projectId, "lightstrip-rgb", "strip", 41)
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "head", 61)
    }

    private fun stack(vararg cues: Q, replaces: Boolean = false, releaseMs: Long = 1_000, movesInDark: Boolean = false): Rig = transaction(state.database) {
        val project = DaoProject.findById(projectId)!!
        val stack = DaoCueStack.new {
            this.project = project
            name = "S${DaoCueStack.count()}"; loop = false; type = CueStackType.STACK.name; sortOrder = 0
            releaseTime = Duration.ofMillis(releaseMs)
            moveInDarkSettings = MoveInDarkSettings.NEW_STACK.copy(on = movesInDark, delay = Duration.ZERO, time = Duration.ZERO)
            if (replaces) {
                inRunningOrder = false
                overShow = CueStackOverShow.REPLACES
            }
        }
        val ids = cues.mapIndexed { i, q ->
            DaoCue.new {
                this.project = project
                name = "Q${i + 1}"
                fadeDuration = q.fadeMs?.let { Duration.ofMillis(it) }
                fadeCurve = q.curve.name
            }.also { cue ->
                q.rows.forEachIndexed { at, (key, level) ->
                    DaoCueAttributeAssignment.new {
                        this.cue = cue
                        targetType = "fixture"; targetKey = key.first; attribute = key.second; value = level; sortOrder = at
                    }
                }
            }
        }
        Rig(
            stack.id.value, ids.map { it.id.value },
            ids.mapIndexed { i, cue ->
                DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = i + 1.0; cueNumber = "${i + 1}" }.id.value
            },
        )
    }

    private fun composed(key: Pair<String, String>): List<Int>? =
        when (val value = engine.layerResolver.currentCueLayerState[CueAssignmentResolver.Key.fixture(key.first, key.second)]) {
            is CueAssignmentResolver.AttributeValue.Slider -> listOf(value.value.toInt())
            is CueAssignmentResolver.AttributeValue.Setting -> listOf(value.channelValue.toInt())
            is CueAssignmentResolver.AttributeValue.Position -> listOf(value.pan.toInt(), value.tilt.toInt())
            is CueAssignmentResolver.AttributeValue.Colour -> value.value.color.let { listOf(it.red, it.green, it.blue) }
            null -> null
        }

    private fun dimmer(fixture: String = "hex") = composed(fixture to "dimmer")?.single() ?: 0

    private fun stage(): Map<CueAssignmentResolver.Key, List<Int>> =
        engine.layerResolver.currentCueLayerState.keys.associateWith { composed(it.targetKey to it.attribute)!! }

    private fun await(what: String, condition: () -> Boolean) = runBlocking {
        val met = withTimeoutOrNull(10_000) {
            while (!condition()) delay(5)
            true
        }
        assertTrue(met == true, "$what: ${stage()}")
    }

    /** Step on [ms] and wait for the fade's loop to bring hex's dimmer to [expected]. */
    private fun stepTo(ms: Long, expected: Int, what: String = "after $ms ms") {
        step(ms)
        await("$what, hex at $expected") { abs(dimmer() - expected) <= 1 }
    }

    /** Whatever [go] does, everything on stage stands where it was, to the 2 a blend taken twice may round off. */
    private fun continuous(what: String, go: () -> Unit) {
        val before = stage()
        go()
        val after = stage()
        for ((key, value) in before) {
            val then = after[key]
            assertTrue(then != null && value.zip(then).all { (a, b) -> abs(a - b) <= 2 }, "$what: $key was $value, is $then")
        }
    }

    private fun assertNoHoldLeft(rig: Rig) = await("no hold is left") {
        cueLayer.stageHoldRows(rig.stack).isEmpty()
    }

    private fun next(rig: Rig) = manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.FORWARD)

    private fun back(rig: Rig) = manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.BACKWARD)

    private companion object {
        val HEX = "hex" to "dimmer"
        val HEX_2 = "hex-2" to "dimmer"
        val HEX_COLOUR = "hex" to "rgbColour"
        val STRIP = "strip" to "rgbColour"
        val HEAD = "head" to "dimmer"
        val PLACE = "head" to "position"
        val PAN_FINE = "head" to "panFine"
    }

    @Test
    fun `a GO half way through a fade goes on from the level on stage`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(null, HEX to "0"), Q(4_000, HEX to "255"), Q(4_000, HEX to "0"))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 127)

        next(rig)

        assertEquals(127, dimmer(), "on the frame after the GO")
        stepTo(1_000, 95)
        stepTo(3_000, 0)
    }

    /** Four cues that move a level, a mixed colour, a head and a head whose colour is its level. */
    private fun everything() = stack(
        Q(null, HEX to "40", HEX_COLOUR to "#ff0000", STRIP to "#ff8000", HEAD to "255", PLACE to "10,200"),
        Q(4_000, HEX to "240", HEX_COLOUR to "#0000ff", STRIP to "#0040ff", HEAD to "200", PLACE to "200,40"),
        Q(4_000, HEX to "100", HEX_COLOUR to "#00ff00", HEAD to "255", PLACE to "90,90"),
        Q(4_000, HEX to "20", HEX_COLOUR to "#ffffff", STRIP to "#202020", HEAD to "80", PLACE to "0,255"),
    )

    @Test
    fun `nothing jumps through two GOs and a GO BACK during fades`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = everything()
        manager.activateEntry(state, rig.stack, rig.entries[0])

        next(rig)
        stepTo(1_000, 90)
        continuous("GO to Q3") { next(rig) }
        stepTo(2_000, 95)
        continuous("GO to Q4") { next(rig) }
        stepTo(1_000, 76)
        continuous("GO BACK to Q3") { back(rig) }
        assertEquals(1, cueLayer.stageHoldRows(rig.stack).map { it.cueId }.toSet().size, "one hold at a time")

        stepTo(4_000, 100)
        assertNoHoldLeft(rig)
        assertEquals(setOf(rig.cues[2]), cueLayer.activeCueIds())
    }

    @Test
    fun `a GO during a fade lands where a GO from rest does`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = everything()
        manager.activateEntry(state, rig.stack, rig.entries[3])
        step(4_000)
        await("Q4 is in") { cueLayer.fadeWeightOf(rig.cues[3]) >= 1.0 }
        val rested = stage()
        manager.activateEntry(state, rig.stack, rig.entries[0])
        await("Q1 snaps in") { dimmer() == 40 }

        next(rig)
        stepTo(2_000, 140)
        next(rig)
        stepTo(1_000, 130)
        next(rig)
        step(4_000)
        assertNoHoldLeft(rig)

        await("Q4 at rest") { stage() == rested }
    }

    @Test
    fun `a GO BACK half way up goes back down from there`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(4_000, HEX to "0"), Q(4_000, HEX to "200"))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        step(4_000)
        await("Q1 is in") { cueLayer.fadeWeightOf(rig.cues[0]) >= 1.0 }
        next(rig)
        stepTo(2_000, 100)

        continuous("GO BACK") { back(rig) }

        stepTo(2_000, 50)
        stepTo(2_000, 0)
        assertNoHoldLeft(rig)
    }

    @Test
    fun `a GO onto the same cue during its fade carries it on up`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(null, HEX to "0"), Q(4_000, HEX to "200"))
        val again = transaction(state.database) {
            DaoCueStackEntry.new {
                stack = DaoCueStack[rig.stack]; cue = DaoCue[rig.cues[1]]; ordinal = 9.0; cueNumber = "9"
            }.id.value
        }
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 100)

        continuous("GO onto Q2 again") { manager.activateEntry(state, rig.stack, again) }

        stepTo(2_000, 150)
        stepTo(2_000, 200)
        assertNoHoldLeft(rig)
    }

    @Test
    fun `a stop during a fade that started from a hold takes the hold out with it`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(null, HEX to "0"), Q(4_000, HEX to "200"), Q(4_000, HEX to "0"))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 100)
        next(rig)
        stepTo(2_000, 50)

        continuous("the stop") { manager.stopStack(state, rig.stack) }

        stepTo(500, 25)
        step(500)
        assertNoHoldLeft(rig)
        await("nothing is left") { stage().isEmpty() }
    }

    @Test
    fun `a GO that fails during a fade leaves the live cue at full`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(null, HEX to "0"), Q(4_000, HEX to "200"), Q(4_000, HEX to "0"))
        transaction(state.database) {
            DaoCueAdHocFxEntity.new {
                cue = DaoCue[rig.cues[2]]
                targetType = "fixture"; targetKey = "hex-2"
                fxType = "Wave"; family = "intensity"; attribute = "dimmer"
                cycle = 1.0; blendMode = "OVERRIDE"; order = "NORMAL"; delay = Duration.ofSeconds(1)
                parameters = emptyMap()
            }
        }
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 100)
        // Q3's timed effect cannot be launched on it, as Q3 comes on.
        val refusing = object : CoroutineScope {
            override val coroutineContext get() = error("no scope")
        }

        val controller = state.show.fixtures.controllers.first() as MockDmxController
        val written = controller.writesTo(1).size

        assertFailsWith<IllegalStateException> { manager.goToEntry(state, rig.stack, rig.entries[2], refusing) }

        assertEquals(200, dimmer())
        val levels = controller.writesTo(1).drop(written).map { it.toInt() }
        assertTrue(levels.all { it >= 99 }, "hex never drops on the way: $levels")
        assertEquals(rig.entries[1], manager.getActiveEntryId(rig.stack))
        assertEquals(setOf(rig.cues[1]), cueLayer.activeCueIds())
        assertTrue(cueLayer.stageHoldRows(rig.stack).isEmpty())
    }

    @Test
    fun `a stop at once during such a fade leaves no hold`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = everything()
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 140)
        next(rig)
        assertTrue(cueLayer.stageHoldRows(rig.stack).isNotEmpty())

        manager.deactivateStack(rig.stack, state)

        assertTrue(stage().isEmpty())
        assertTrue(cueLayer.stageHoldRows(rig.stack).isEmpty())
    }

    @Test
    fun `a snap GO during a fade lands at once`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(null, HEX to "0"), Q(4_000, HEX to "200"), Q(null, HEX to "30"))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 100)

        next(rig)

        assertEquals(30, dimmer())
        assertTrue(cueLayer.stageHoldRows(rig.stack).isEmpty())
        assertEquals(setOf(rig.cues[2]), cueLayer.activeCueIds())
    }

    @Test
    fun `an incoming cue a press also holds goes to full`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(null, HEX to "0"), Q(4_000, HEX to "200"), Q(4_000, HEX_2 to "80"))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 100)
        manager.holds.takeLooseCue(state, rig.cues[1])

        next(rig)

        assertEquals(200, dimmer())
        step(4_000)
        assertNoHoldLeft(rig)
        assertEquals(200, dimmer(), "the press keeps it")
    }

    @Test
    fun `the first cue of a stack fading in over another is held at the blend`() = testApplication {
        mountTestApp(state)
        patch()
        val under = stack(Q(null, HEX to "100", HEX_COLOUR to "#ff0000", PLACE to "0,0"))
        val over = stack(
            Q(4_000, HEX_COLOUR to "#0000ff", PLACE to "200,100"),
            Q(4_000, HEX_COLOUR to "#00ff00", PLACE to "100,200"),
        )
        manager.activateEntry(state, under.stack, under.entries[0])
        manager.activateEntry(state, over.stack, over.entries[0])
        step(2_000)
        await("half way over") { composed(PLACE)!!.first() in 99..100 }

        continuous("GO to the next") { next(over) }

        step(4_000)
        await("landed") { composed(PLACE) == listOf(100, 200) && composed(HEX_COLOUR) == listOf(0, 255, 0) }
        assertNoHoldLeft(over)
    }

    @Test
    fun `a replacing stack's fade is held at the weight it covers the show by`() = testApplication {
        mountTestApp(state)
        patch()
        val show = stack(Q(null, HEX to "200", HEX_COLOUR to "#ff0000"))
        val busk = stack(Q(4_000, HEX to "0", HEX_COLOUR to "#0000ff"), Q(4_000, HEX to "50", HEX_COLOUR to "#00ff00"), replaces = true)
        manager.activateEntry(state, show.stack, show.entries[0])
        manager.activateEntry(state, busk.stack, busk.entries[0])
        stepTo(2_000, 100)

        continuous("GO to the next") { next(busk) }

        assertEquals(0.5, cueLayer.stageHoldRows(busk.stack).first().fadeWeight, 0.01)
        stepTo(4_000, 50)
        assertNoHoldLeft(busk)
    }

    @Test
    fun `a replacing stack's step fade that shows its first cue at no weight keeps it through a GO`() = testApplication {
        mountTestApp(state)
        patch()
        val busk = stack(
            Q(4_000, HEX_COLOUR to "#0000ff", PLACE to "200,100", curve = EasingCurve.STEP),
            Q(4_000, HEX_COLOUR to "#00ff00"),
            replaces = true,
        )
        manager.activateEntry(state, busk.stack, busk.entries[0])
        assertEquals(listOf(200, 100), composed(PLACE))

        continuous("GO to the next") { next(busk) }

        step(2_000)
        await("the colour half way over") { composed(HEX_COLOUR)!![1] in 126..128 }
        assertEquals(listOf(200, 100), composed(PLACE), "stands until the fade ends")
        step(2_000)
        assertNoHoldLeft(busk)
    }

    @Test
    fun `a GO after a fade that has ended starts from the cue, whatever the curve`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(null, HEX to "0"), Q(4_000, HEX to "200", curve = EasingCurve.SINE_IN), Q(4_000, HEX to "0"))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        step(4_000)
        await("Q2 at rest") { cueLayer.activeCueIds() == setOf(rig.cues[1]) && cueLayer.fadeWeightOf(rig.cues[1]) == 1.0 }

        next(rig)

        assertTrue(cueLayer.stageHoldRows(rig.stack).isEmpty())
        assertEquals(setOf(rig.cues[1], rig.cues[2]), cueLayer.activeCueIds())
    }

    @Test
    fun `a head that moved in the dark for the cue coming up stays there through a GO`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(
            Q(null, HEAD to "0", PLACE to "10,10"),
            Q(4_000, HEAD to "255", PLACE to "200,100"),
            Q(4_000, HEAD to "255", PLACE to "100,200"),
            movesInDark = true,
        )
        manager.activateEntry(state, rig.stack, rig.entries[0])
        await("the head moves for Q2") { composed(PLACE) == listOf(200, 100) }
        next(rig)
        step(2_000)
        await("half way up") { dimmer("head") in 126..128 }

        continuous("GO to Q3") { next(rig) }

        step(2_000)
        await("half way across") { composed(PLACE)!!.let { (pan, tilt) -> pan in 149..150 && tilt in 149..150 } }
        step(2_000)
        await("in Q3's place") { composed(PLACE) == listOf(100, 200) }
        assertNoHoldLeft(rig)
    }

    @Test
    fun `a hold keeps where the cues put a head that waits in the dark, not the move`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(
            Q(null, HEAD to "0", PLACE to "10,10"),
            Q(4_000, HEX to "255"),
            Q(4_000, HEX to "0"),
            Q(4_000, HEAD to "255", PLACE to "200,100"),
            movesInDark = true,
        )
        manager.activateEntry(state, rig.stack, rig.entries[0])
        await("the head moves for Q4") { composed(PLACE) == listOf(200, 100) }
        next(rig)
        stepTo(2_000, 127)

        continuous("GO to Q3") { next(rig) }

        val held = cueLayer.stageHoldRows(rig.stack).single { it.attribute == "position" }.value
        assertEquals(CueAssignmentResolver.AttributeValue.Position(10u, 10u), held)
    }

    @Test
    fun `a hold is no cue to anything that reads the stage`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = everything()
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 140)
        next(rig)

        val holdId = cueLayer.stageHoldRows(rig.stack).first().cueId
        assertEquals(setOf(rig.cues[2]), cueLayer.activeCueIds())
        assertTrue(cueLayer.assignmentsExcludingCues(rig.cues.toSet()).isEmpty())
        assertNull(CueAssignmentLayer.cueIdOf(holdId))
        assertNull(MoveInDarkService.stackOfContributor(holdId))
        assertEquals(rig.stack, cueLayer.cueStackIdFor(holdId))
        assertEquals(setOf(rig.cues[2]), manager.holds.heldCueIds())
        assertTrue(engine.provenance.compute().all { it.cueId == null || it.cueId in rig.cues })
    }

    @Test
    fun `a hold stands among the stacks where its cues did`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = everything()
        val other = stack(Q(null, HEX_COLOUR to "#ffff00"))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)
        stepTo(2_000, 140)
        next(rig)
        manager.activateEntry(state, other.stack, other.entries[0])
        assertEquals(listOf(255, 255, 0), composed(HEX_COLOUR), "the later stack is on top")

        next(rig)

        val rank = manager.holds.ranks.placeOf(rig.stack)!!
        val hold = cueLayer.stageHoldRows(rig.stack)
        assertTrue(hold.all { it.priority / STACK_PRIORITY_BAND == stackPriority(rank, 0) / STACK_PRIORITY_BAND }, "at its stack's rank")
    }

    /** What weight each of [rig]'s contributors should stand at, so a test can tell its loops have caught up with [now]. */
    private inner class Fades(private val rig: Rig) {
        private val weights = HashMap<Int, (Long) -> Double>()
        private val releasing = HashSet<Int>()

        private fun published() = (rig.cues + StageHold.idsFor(rig.stack).toList()).filter(cueLayer::hasAssignments)

        private fun moves(id: Int, to: Double, ms: Long) {
            val from = cueLayer.fadeWeightOf(id)
            val began = now.get()
            weights[id] = { at -> from + (to - from) * ((at - began).toDouble() / ms).coerceAtMost(1.0) }
        }

        /** A 4 s GO has landed, off [leaving] or the hold that stands for it. */
        fun went(leaving: Int?) {
            val live = manager.getActiveCueId(rig.stack)!!
            for (id in published()) {
                if (id == live) moves(id, 1.0, 4_000) else if (id == leaving || id !in weights) moves(id, 0.0, 4_000)
            }
            weights.keys.retainAll(published().toSet())
            releasing.retainAll(published().toSet() - live)
        }

        /** A stop: all but what an earlier one is still releasing goes out over [ms]. */
        fun stopped(ms: Long) {
            for (id in published()) if (releasing.add(id)) moves(id, 0.0, ms)
        }

        fun await() {
            await("the fades catch up") {
                weights.all { (id, at) ->
                    val weight = at(now.get())
                    if (cueLayer.hasAssignments(id)) weight > 0.0 && abs(cueLayer.fadeWeightOf(id) - weight) < 1e-6 else weight <= 0.0
                }
            }
            weights.values.removeIf { it(now.get()) <= 0.0 }
            releasing.retainAll(weights.keys)
        }
    }

    @Test
    fun `no run of GOs and stops moves the stage at the moment one lands`() = testApplication {
        mountTestApp(state)
        patch()
        val levels = listOf(HEX, HEAD, HEX_COLOUR, STRIP, PLACE, "hex" to "strobe", "head" to "strobe", PAN_FINE, "hex" to "uv")
        val random = Random(20)
        fun value(attribute: String) = when (attribute) {
            "rgbColour" -> "#%06x".format(random.nextInt(0x1000000))
            "position" -> "${random.nextInt(256)},${random.nextInt(256)}"
            "strobe" -> listOf(0, 0, 60, 130, 200).random(random).toString()
            else -> random.nextInt(256).toString()
        }
        fun cue(fadeMs: Long?): Q {
            val picked = levels.filter { random.nextInt(3) > 0 }
            // A fine row without its position is no aim to keep.
            val set = if (PLACE in picked) picked else picked - PAN_FINE
            return Q(fadeMs, *set.map { it to value(it.second) }.toTypedArray())
        }
        for (replaces in listOf(false, true)) {
            val under = stack(cue(null))
            val over = stack(*Array(5) { cue(4_000) }, replaces = replaces, releaseMs = 3_000)
            manager.activateEntry(state, under.stack, under.entries[0])
            manager.activateEntry(state, over.stack, over.entries[0])
            val fades = Fades(over)
            fades.went(null)
            val steps = ArrayList<String>()
            repeat(40) {
                val ms = random.nextLong(1, 3_000)
                step(ms)
                fades.await()
                val live = manager.getActiveEntryId(over.stack)
                if (live != null && random.nextInt(6) == 0) {
                    steps += "+$ms stop"
                    continuous("replaces=$replaces $steps") { manager.stopStack(state, over.stack) }
                    fades.stopped(3_000)
                } else {
                    val to = over.entries.filter { it != live }.random(random)
                    val from = manager.getActiveCueId(over.stack)
                    steps += "+$ms GO ${over.entries.indexOf(to)}"
                    // A first GO beside a release of two cues crosses from the higher alone, so is not held to this.
                    if (live == null) manager.activateEntry(state, over.stack, to)
                    else continuous("replaces=$replaces $steps") { manager.activateEntry(state, over.stack, to) }
                    fades.went(from)
                }
            }
            manager.deactivateStack(over.stack, state)
            manager.deactivateStack(under.stack, state)
            assertTrue(stage().isEmpty(), "nothing is left")
        }
    }
}
