package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * GOs, stops and releases landing on each other part way along their lanes, through [CueCrossfadeDriver]: none
 * moves the stage at the moment it lands, and once every fade is over the rig is where its cues put it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CueLanesContinuityTest {

    private val heads = listOf("hex-a", "hex-b")

    private val fixtures = Fixtures().apply {
        register { heads.forEachIndexed { i, key -> addFixture(HexFixture(Universe(0, 0), key, key, 1 + i * 20)) } }
    }

    private fun rows(cueId: Int, stack: Int, values: Map<Pair<String, String>, String>, group: Int?): List<CueAssignmentResolver.Assignment> =
        buildCueAssignmentsForCue(
            fixtures,
            CueApplyData(
                cueId = cueId,
                cueName = "cue $cueId",
                adHocFx = emptyList(),
                attributeAssignments = values.map { (key, value) ->
                    CueAttributeAssignmentDto(targetType = "fixture", targetKey = key.first, attribute = key.second, value = value)
                },
                cueStackId = stack,
                sortOrder = cueId,
            ),
        ).map { it.copy(priority = stack * STACK_PRIORITY_BAND + cueId, replaceGroup = group) }

    private inner class Desk(private val scope: TestScope) {
        private val store = ProgrammerStore()
        val engine = FxEngine(fixtures, SpeedMasterBank(), store, layerResolver = LayerResolver(CueAssignmentResolver(), store))
        val driver = CueCrossfadeDriver(engine) { scope.currentTime }
        val live = HashMap<Int, Int>()
        private val cueRows = HashMap<Int, List<CueAssignmentResolver.Assignment>>()

        fun stage(): Map<String, Map<String, CueAssignmentResolver.AttributeValue>> = engine.layerResolver.current.index

        fun run(ms: Long) {
            scope.testScheduler.advanceTimeBy(ms)
            scope.runCurrent()
        }

        /** [CueStackManager]'s GO onto [cueId], playing [lanes] and letting [released] go with it. */
        fun go(stack: Int, cueId: Int, rows: List<CueAssignmentResolver.Assignment>, lanes: List<TransitionLaneDto>, fadeMs: Long, released: Int? = null) {
            val layer = engine.cueLayer
            cueRows[cueId] = rows
            val was = live[stack]
            if (was == null) driver.detachRelease(stack)
            val cut = was?.takeIf { driver.isCrossing(stack) }
                ?.let { driver.interrupt(stack, it, liveIsShared = false, liveReturns = false, isHeld = { false }) }
            if (cut == null) driver.cancel(stack, isHeld = { false }, returning = cueId, keepReleases = true)
            driver.forgetOutgoing(cueId)
            val stands = layer.hasAssignments(cueId)
            val from = if (stands) layer.fadeWeightOf(cueId) else 0.0
            layer.setReplaceGroup(cueId, rows.first().replaceGroup)
            layer.setAssignments(cueId, rows, from, keepWeight = stands && from < 1.0)
            val outgoing = if (cut != null) cut.holdId else was
            val releasing = released?.let(live::get)
            val plan = TransitionPlan.compile(
                lanes, fadeMs, EasingCurve.SINE_IN_OUT,
                TransitionPlan.Change(
                    outgoing?.let(layer::assignmentsOf).orEmpty(), rows, layer.rowsBeside(setOfNotNull(cueId, outgoing)),
                    releasing?.let(layer::assignmentsOf).orEmpty(),
                ),
                TransitionPlan.Rig.of(fixtures),
            )
            driver.start(stack, outgoing, cueId, plan?.lengthMs ?: fadeMs, EasingCurve.SINE_IN_OUT, scope.backgroundScope, from, plan = plan)
            live[stack] = cueId
            if (released != null) stop(released, plan?.lengthMs ?: fadeMs, pacedBy = stack)
        }

        fun stop(stack: Int, ms: Long, pacedBy: Int? = null) {
            val out = listOfNotNull(live.remove(stack), driver.detach(stack)?.outgoingCueId)
            driver.startRelease(
                stack, out.associateWith { engine.cueLayer.fadeWeightOf(it) }, ms, EasingCurve.SINE_IN_OUT, scope.backgroundScope, pacedBy,
            )
        }

        fun assertAtRest(what: String) {
            for (cueId in live.values) assertEquals(1.0, engine.cueLayer.fadeWeightOf(cueId), what)
            assertEquals(live.values.toSet(), engine.cueLayer.activeCueIds(), what)
            assertEquals(CueAssignmentResolver().resolveIndexed(live.values.flatMap(cueRows::getValue)), stage(), what)
        }
    }

    private fun distance(a: CueAssignmentResolver.AttributeValue, b: CueAssignmentResolver.AttributeValue?): Int = when (a) {
        is CueAssignmentResolver.AttributeValue.Slider -> abs(a.value.toInt() - (b as CueAssignmentResolver.AttributeValue.Slider).value.toInt())
        is CueAssignmentResolver.AttributeValue.Colour -> {
            val c = a.value.color
            val d = (b as CueAssignmentResolver.AttributeValue.Colour).value.color
            maxOf(abs(c.red - d.red), abs(c.green - d.green), abs(c.blue - d.blue))
        }
        else -> error("$a")
    }

    private fun Desk.still(what: String, act: () -> Unit) {
        val before = stage()
        act()
        val after = stage()
        for ((head, attributes) in before) for ((attribute, value) in attributes) {
            assertTrue(distance(value, after[head]?.get(attribute)) <= 3, "$what: $head $attribute was $value, is ${after[head]?.get(attribute)}")
        }
    }

    private fun Random.lanes(): List<TransitionLaneDto> =
        listOf(TransitionKind.UP, TransitionKind.DOWN, TransitionKind.COLOUR).filter { nextInt(3) > 0 }.flatMap { kind ->
            fun lane(target: CueTargetDto?) = TransitionLaneDto(
                kind, target, startMs = nextLong(4) * 400, timeMs = 400 + nextLong(4) * 800, curve = EasingCurve.entries.filter { it.name !in setOf("STEP", "STEP_HALF") }.random(this),
            )
            listOfNotNull(lane(null), lane(CueTargetDto("fixture", heads.random(this))).takeIf { nextBoolean() })
        }

    /**
     * Every head's level, and on stack 1 its colour, so that nothing lands for want of a side to cross from. One
     * stack has the colours because an LTP value crosses two rows and no more ([CueAssignmentResolver.composeFull]).
     */
    private fun Random.look(stack: Int): Map<Pair<String, String>, String> = heads.flatMap { head ->
        listOfNotNull(
            (head to "dimmer") to "${listOf(0, 60, 120, 255).random(this)}",
            ((head to "rgbColour") to listOf("#ff0000", "#00ff00", "#0000ff", "#808080").random(this)).takeIf { stack == 1 },
        )
    }.toMap()

    @Test
    fun `no run of GOs, stops and handovers moves the stage at the moment one lands`() {
        for (seed in 0 until 150) runTest {
            val random = Random(seed)
            val desk = Desk(this)
            val group = if (seed % 3 == 0) 2 else null
            var next = 10
            for (step in 0 until 14) {
                val stack = random.nextInt(1, 3)
                val other = 3 - stack
                val what = "seed $seed, step $step on stack $stack"
                when (random.nextInt(6)) {
                    0 -> if (stack in desk.live) desk.still("$what: stop") { desk.stop(stack, 800) }
                    1 -> {
                        // A stack coming on where there was nothing lands its colour at once.
                        if (stack in desk.live && other in desk.live) {
                            val cueId = next++
                            val rows = rows(cueId, stack, random.look(stack), group.takeIf { stack == 2 })
                            desk.still("$what: GO letting $other go") { desk.go(stack, cueId, rows, random.lanes(), 1_200, released = other) }
                        }
                    }
                    else -> {
                        val cueId = next++
                        val rows = rows(cueId, stack, random.look(stack), group.takeIf { stack == 2 })
                        val go = { desk.go(stack, cueId, rows, random.lanes(), 1_200) }
                        if (stack in desk.live) desk.still("$what: GO", go) else go()
                    }
                }
                desk.run(random.nextLong(60) * 40)
            }
            desk.run(20_000)
            desk.assertAtRest("seed $seed")
        }
    }

    @Test
    fun `a cue brought back while its stack still releases rises from where each lane left it`() = runTest {
        val desk = Desk(this)
        fun cue(id: Int, level: Int, colour: String) = rows(id, 1, mapOf(("hex-a" to "dimmer") to "$level", ("hex-a" to "rgbColour") to colour), null)
        val under = rows(5, 0, mapOf(("hex-a" to "rgbColour") to "#0000ff"), null)
        desk.go(0, 5, under, emptyList(), 100)
        desk.run(200)
        val lanes = listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 400), TransitionLaneDto(TransitionKind.COLOUR, timeMs = 4_000))
        desk.go(1, 6, cue(6, 200, "#ff0000"), lanes, 1_000)
        desk.run(1_000)
        assertEquals(CueAssignmentResolver.AttributeValue.Slider(200u), desk.stage().getValue("hex-a").getValue("dimmer"))
        desk.still("the stop") { desk.stop(1, 2_000) }
        desk.run(1_000)
        desk.still("the GO back") { desk.go(1, 6, cue(6, 200, "#ff0000"), lanes, 1_000) }
        desk.run(10_000)
        desk.assertAtRest("back on")
    }

    @Test
    fun `a cue brought back before a lane of its release began is fully back on there`() = runTest {
        val desk = Desk(this)
        fun level() = (desk.stage().getValue("hex-a").getValue("dimmer") as CueAssignmentResolver.AttributeValue.Slider).value.toInt()
        val back = rows(6, 1, mapOf(("hex-a" to "dimmer") to "200", ("hex-a" to "rgbColour") to "#ff0000"), null)
        desk.go(1, 6, back, emptyList(), 100)
        desk.go(2, 7, rows(7, 2, mapOf(("hex-b" to "dimmer") to "100"), null), emptyList(), 100)
        desk.run(200)
        val lanes = listOf(TransitionLaneDto(TransitionKind.DOWN, startMs = 2_000, timeMs = 1_000), TransitionLaneDto(TransitionKind.COLOUR, timeMs = 1_000))
        desk.go(2, 8, rows(8, 2, mapOf(("hex-a" to "rgbColour") to "#0000ff"), null), lanes, 1_000, released = 1)
        desk.run(500)
        desk.go(1, 6, back, emptyList(), 1_000)
        desk.run(5_000)
        assertEquals(200, level())

        desk.go(2, 9, rows(9, 2, mapOf(("hex-a" to "dimmer") to "250"), null), emptyList(), 1_000)
        repeat(6) {
            desk.run(100)
            assertEquals(200, level(), "the next cue in adds to nothing of it on the way up")
        }
        desk.run(5_000)
        desk.assertAtRest("the end")
    }
}
