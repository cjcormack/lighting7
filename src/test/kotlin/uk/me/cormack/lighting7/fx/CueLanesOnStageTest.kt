package uk.me.cormack.lighting7.fx

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.putJsonArray
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Test
import uk.me.cormack.lighting7.ai.AiTools
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.midi.Binding
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.midi.Does
import uk.me.cormack.lighting7.midi.RecordKind
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.midi.SurfaceDispatch
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.MoveInDarkSettings
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.osc.OscHandler
import uk.me.cormack.lighting7.osc.OscInbound
import uk.me.cormack.lighting7.osc.OscMessage
import uk.me.cormack.lighting7.osc.OscOutcome
import uk.me.cormack.lighting7.osc.OscPacket
import uk.me.cormack.lighting7.osc.OscSender
import uk.me.cormack.lighting7.routes.CueStackDetails
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.jsonClient
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A cue's transition lanes on the desk ([TransitionPlan]): every kind of GO plays them, a loose press and
 * *Update stage* do not, and what the desk says of the running fade is their length.
 *
 * The fades run on [now], which only [step] moves.
 */
class CueLanesOnStageTest : RouteIntegrationTest() {

    /** A fade's loop ends only when its clock reaches the fade's end, and closing the show does not stop it. */
    @After
    fun endEveryFade() = step(600_000)

    private val manager get() = state.show.cueStackManager
    private val engine get() = state.show.fxEngine
    private val base get() = "/api/rest/projects/$projectId"

    private val now = AtomicLong(1_000_000)

    private fun step(ms: Long) {
        now.addAndGet(ms)
    }

    private class Q(val fadeMs: Long?, vararg val rows: Pair<Pair<String, String>, String>, val lanes: List<TransitionLaneDto> = emptyList(), val followMs: Long? = null)

    private class Rig(val stack: Int, val uuid: UUID, val name: String, val cues: List<Int>, val entries: List<Int>)

    private fun patch() {
        manager.crossfadeClock = now::get
        LocateTestSupport.seedHex(state, projectId, "front", 1)
        LocateTestSupport.seedHex(state, projectId, "back", 21)
    }

    private fun stack(vararg cues: Q): Rig = transaction(state.database) {
        val project = DaoProject.findById(projectId)!!
        val at = DaoCueStack.count().toInt()
        val stack = DaoCueStack.new {
            this.project = project
            name = "song-$at"; loop = false; type = CueStackType.STACK.name; sortOrder = at
            releaseTime = Duration.ofMillis(1_000)
        }
        val made = cues.mapIndexed { i, q ->
            DaoCue.new {
                this.project = project
                name = "S$at Q${i + 1}"
                fadeDuration = q.fadeMs?.let { Duration.ofMillis(it) }
                fadeCurve = EasingCurve.LINEAR.name
                transition = q.lanes
            }.also { cue ->
                q.rows.forEachIndexed { order, (key, level) ->
                    DaoCueAttributeAssignment.new {
                        this.cue = cue
                        targetType = "fixture"; targetKey = key.first; attribute = key.second; value = level; sortOrder = order
                    }
                }
            }
        }
        Rig(
            stack.id.value, stack.uuid, stack.name, made.map { it.id.value },
            made.mapIndexed { i, cue ->
                DaoCueStackEntry.new {
                    this.stack = stack; this.cue = cue; ordinal = i + 1.0; cueNumber = "${i + 1}"
                    cues[i].followMs?.let { autoAdvance = true; autoAdvanceDelay = Duration.ofMillis(it) }
                }.id.value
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

    private fun level(key: Pair<String, String>) = composed(key)?.single() ?: 0

    private fun stage() = engine.layerResolver.currentCueLayerState.keys.associateWith { composed(it.targetKey to it.attribute)!! }

    private fun await(what: String, condition: () -> Boolean) = runBlocking {
        val met = withTimeoutOrNull(10_000) {
            while (!condition()) delay(5)
            true
        }
        assertTrue(met == true, "$what: ${stage()}")
    }

    private fun awaitLevels(what: String, front: Int, back: Int) =
        await("$what, front at $front and back at $back") { abs(level(FRONT) - front) <= 1 && abs(level(BACK) - back) <= 1 }

    private fun continuous(what: String, act: () -> Unit) {
        val before = stage()
        act()
        val after = stage()
        for ((key, value) in before) {
            val then = after[key]
            assertTrue(then != null && value.zip(then).all { (a, b) -> abs(a - b) <= 2 }, "$what: $key was $value, is $then")
        }
    }

    private fun waveOnFront(cueId: Int) = transaction(state.database) {
        DaoCueAdHocFxEntity.new {
            cue = DaoCue[cueId]
            targetType = "fixture"; targetKey = "front"
            fxType = "Wave"; family = "intensity"; attribute = "dimmer"
            cycle = 1.0; blendMode = "OVERRIDE"; order = "NORMAL"
            parameters = emptyMap()
        }
    }

    private fun next(rig: Rig) = manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.FORWARD)

    private companion object {
        val FRONT = "front" to "dimmer"
        val BACK = "back" to "dimmer"
        val SPOT = "spot" to "dimmer"
        val SPOT_POSITION = "spot" to "position"
        val FRONT_COLOUR = "front" to "rgbColour"

        fun lane(kind: TransitionKind, timeMs: Long? = null, startMs: Long? = null, on: String? = null) =
            TransitionLaneDto(kind, on?.let { CueTargetDto("fixture", it) }, startMs = startMs, timeMs = timeMs)

        val OUT_IN_2_UP_IN_6 = listOf(lane(TransitionKind.DOWN, 2_000), lane(TransitionKind.UP, 6_000))
    }

    /** Q1 has the front light, Q2 the back; Q2's own fade is 3 s, its lanes 2 s down and 6 s up. */
    private fun frontToBack(followMs: Long? = null) = stack(
        Q(null, FRONT to "200", BACK to "0", followMs = followMs),
        Q(3_000, FRONT to "0", BACK to "240", lanes = OUT_IN_2_UP_IN_6),
    )

    /** From just after Q2's GO: the front is out at 2 s, when the back is a third of the way up. */
    private fun assertLanesPlay(what: String) {
        step(1_000)
        awaitLevels("$what, 1 s in", 100, 40)
        step(1_000)
        awaitLevels("$what, 2 s in", 0, 80)
        step(4_000)
        awaitLevels("$what, 6 s in", 0, 240)
    }

    @Test
    fun `the front goes out in 2 s while the back comes up over 6, and the bar runs 6`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = frontToBack()
        manager.activateEntry(state, rig.stack, rig.entries[0])
        assertNull(manager.runState.runStateFor(state, rig.stack).transitionDurationMs, "a snap cue with no lanes")

        next(rig)
        step(4_000)

        val running = manager.runState.runStateFor(state, rig.stack)
        assertEquals(3_000, running.fadeDurationMs, "the cue's own fade")
        assertEquals(6_000, running.transitionDurationMs)
        awaitLevels("4 s in", 0, 160)
        step(2_000)
        awaitLevels("at the end", 0, 240)
        await("Q1 is gone") { engine.cueLayer.activeCueIds() == setOf(rig.cues[1]) }
    }

    @Test
    fun `a GO, a GO BACK and a stop part way along the lanes move nothing as they land`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(
            Q(2_000, FRONT to "200", BACK to "0", FRONT_COLOUR to "#ff0000"),
            Q(3_000, FRONT to "0", BACK to "240", FRONT_COLOUR to "#0000ff", lanes = OUT_IN_2_UP_IN_6 + lane(TransitionKind.COLOUR, 1_000, startMs = 500)),
            Q(1_000, FRONT to "90", BACK to "20", FRONT_COLOUR to "#00ff00", lanes = listOf(lane(TransitionKind.UP, 4_000, on = "front"))),
        )
        manager.activateEntry(state, rig.stack, rig.entries[0])
        step(2_000)
        awaitLevels("Q1", 200, 0)

        next(rig)
        step(1_000)
        awaitLevels("Q2, 1 s in", 100, 40)
        continuous("GO to Q3") { next(rig) }
        step(500)
        awaitLevels("Q3, from there", 95, 30)
        continuous("GO BACK to Q2") { manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.BACKWARD) }
        step(1_000)
        awaitLevels("Q2 again, on its lanes", 47, 65)
        continuous("the stop") { manager.stopStack(state, rig.stack) }
        step(1_000)
        await("nothing is left") { stage().isEmpty() }
    }

    @Test
    fun `a snap cue with a lane fades what the lane is for and lands the rest`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(
            Q(null, FRONT to "200", BACK to "0"),
            Q(null, FRONT to "0", BACK to "240", lanes = listOf(lane(TransitionKind.UP, 4_000))),
        )
        manager.activateEntry(state, rig.stack, rig.entries[0])

        next(rig)

        awaitLevels("as it lands", 0, 0)
        assertEquals(4_000, manager.runState.runStateFor(state, rig.stack).transitionDurationMs)
        step(2_000)
        awaitLevels("half way", 0, 120)
    }

    @Test
    fun `get_current_state gives the length its elapsed counts towards`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = frontToBack()
        manager.activateEntry(state, rig.stack, rig.entries[0])
        next(rig)

        val read = AiTools(state).executeTool("get_current_state", buildJsonObject { putJsonArray("include") { add("cue_run") } })
        assertTrue(read.success, read.result)
        val run = Json.parseToJsonElement(read.result).jsonObject["cueRun"]!!.jsonArray.map { it.jsonObject }
            .single { it["stackId"]!!.jsonPrimitive.int == rig.stack }
        assertEquals(3_000, run["fadeDurationMs"]?.jsonPrimitive?.long, "the cue's own fade")
        assertEquals(6_000, run["transitionDurationMs"]?.jsonPrimitive?.long)
        assertTrue("fadeElapsedMs" in run, "the fade is running")
    }

    @Test
    fun `a GO from OSC, from a surface and from a follow all play the lanes`() = testApplication {
        mountTestApp(state)
        patch()
        val dispatch = SurfaceDispatch(DefaultSurfaceActions(state), state.activeBankState, state.encoderBankState, state.surfaceHolds)

        val osc = frontToBack()
        manager.activateEntry(state, osc.stack, osc.entries[0])
        val sent = OscHandler(state.database, { projectId }, dispatch)
            .handle(OscInbound(Instant.now(), OscSender(1, "QLab", "127.0.0.1"), OscPacket.Item.Message(OscMessage("/lighting7/stack/${osc.name}/go", emptyList()))))
        assertEquals(OscOutcome.DONE, sent.outcome, "${sent.detail}")
        assertLanesPlay("OSC")
        manager.deactivateStack(osc.stack, state)

        val surface = frontToBack()
        manager.activateEntry(state, surface.stack, surface.entries[0])
        val pressed = dispatch.dispatch(
            Binding(Does.Go, Subject.Record(RecordKind.STACK, surface.uuid)), SurfaceDispatch.Input.Press,
            SurfaceDispatch.Origin("x-touch-compact", HistorySource.surface("x-touch-compact")),
        )
        assertEquals(ActionOutcome.DONE, pressed)
        assertLanesPlay("a surface")
        manager.deactivateStack(surface.stack, state)

        val follow = frontToBack(followMs = 50)
        val announced = AtomicInteger()
        val listener = object : FixturesChangeListener {
            override fun cueRunStateChanged(runState: CueRunState) {
                if (runState.activeEntryId == follow.entries[1]) announced.incrementAndGet()
            }
        }
        state.show.fixtures.registerListener(listener)
        try {
            manager.activateEntry(state, follow.stack, follow.entries[0])
            // Announced only once its fade is running, so the clock is not stepped before that.
            await("the follow") { announced.get() > 0 }
            assertLanesPlay("a follow")
        } finally {
            state.show.fixtures.unregisterListener(listener)
        }
    }

    /** A stack with Move in dark on its second cue, which has the spot out; the third lights it elsewhere. Its Move in dark is ticked by hand. */
    private fun spotOut(): Pair<MoveInDarkService, Rig> {
        patch()
        LocateTestSupport.seedFixture(state, projectId, "fusion-100-spot-mkii-15ch", "spot", 41)
        val dimmer = 46
        // On the stepped clock and ticked by hand, in place of the show's own.
        val moveInDark = MoveInDarkService(
            fixtures = state.show.fixtures,
            cueLayer = engine.cueLayer,
            runningFx = engine::runningFxCoverage,
            stayingFx = engine::stayingFxCoverage,
            planFor = { stackId, heads -> planMoveInDark(state, manager, stackId, heads) },
            clock = now::get,
        )
        manager.moveInDark = moveInDark
        val rig = stack(
            Q(null, SPOT to "255", SPOT_POSITION to "10,10"),
            Q(null, SPOT to "0"),
            Q(200, SPOT to "255", SPOT_POSITION to "200,100", lanes = listOf(lane(TransitionKind.UP, 10_000), lane(TransitionKind.POSITION, 20_000))),
        )
        transaction(state.database) {
            DaoCueStack[rig.stack].moveInDarkSettings =
                MoveInDarkSettings.NEW_STACK.copy(delay = Duration.ofMillis(200), time = Duration.ofMillis(300))
        }
        fun output() = state.show.fixtures.controllers.first().getValue(dimmer).toInt()
        manager.activateEntry(state, rig.stack, rig.entries[0])
        await("Q1 lights the spot") { output() == 255 }
        next(rig)
        await("Q2 takes it out") { output() == 0 }
        return moveInDark to rig
    }

    @Test
    fun `a head moved in the dark is held to the lanes' end, not the cue's fade`() = testApplication {
        mountTestApp(state)
        val (moveInDark, rig) = spotOut()
        moveInDark.tick()
        step(200)
        moveInDark.tick()
        step(300)
        moveInDark.tick()
        assertEquals(MoveInDarkService.HeadState.SET, moveInDark.statusOf(rig.stack)["spot"]?.state)

        next(rig)
        assertEquals(10_000, manager.runState.runStateFor(state, rig.stack).transitionDurationMs, "its Position lane has nothing to move")
        step(9_000)
        moveInDark.tick()

        assertEquals(setOf("spot"), moveInDark.handingOver(rig.stack), "a second before the lanes end")
        step(1_000)
        await("let go at their end") {
            moveInDark.tick()
            moveInDark.handingOver(rig.stack).isEmpty()
        }
    }

    @Test
    fun `a head Move in dark has yet to set lands at the GO, and its Position lane adds no length`() = testApplication {
        mountTestApp(state)
        val (_, rig) = spotOut()
        next(rig)
        assertEquals(listOf(200, 100), composed(SPOT_POSITION))
        assertEquals(10_000, manager.runState.runStateFor(state, rig.stack).transitionDurationMs)
    }

    @Test
    fun `a loose press ignores the lanes`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = frontToBack()

        assertEquals(true, manager.holds.toggleLooseCue(state, rig.cues[1])?.first)

        assertEquals(240, level(BACK))
        assertEquals(1.0, engine.cueLayer.fadeWeightOf(rig.cues[1]))
    }

    @Test
    fun `update stage fades over the cue's own fade, not its lanes`() = testApplication {
        mountTestApp(state)
        patch()
        val client = jsonClient()
        val rig = frontToBack()
        manager.activateEntry(state, rig.stack, rig.entries[1])
        step(6_000)
        awaitLevels("Q2 is in", 0, 240)
        transaction(state.database) {
            DaoCue[rig.cues[1]].attributeAssignments.single { it.targetKey == "back" }.value = "100"
        }

        val sent = client.post("$base/cues/${rig.cues[1]}/update-stage") {
            contentType(ContentType.Application.Json)
            setBody("{}")
        }

        assertEquals(HttpStatusCode.OK, sent.status, sent.bodyAsText())
        val change = (state.show.fixtures.controllers.first() as MockDmxController).changesTo(21).last()
        assertEquals(100, change.newValue.toInt())
        assertEquals(3_000L, change.fadeMs)
    }

    @Test
    fun `the act the playhead leaves goes out on the lanes of the cue it goes to, its effects on Down`() = testApplication {
        mountTestApp(state)
        patch()
        val client = jsonClient()
        val act1 = stack(Q(null, FRONT to "200", BACK to "0"))
        waveOnFront(act1.cues[0])
        val act2 = stack(Q(3_000, BACK to "240", lanes = listOf(lane(TransitionKind.DOWN, 2_000, startMs = 1_000), lane(TransitionKind.UP, 6_000))))
        assertEquals(HttpStatusCode.OK, client.post("$base/show/activate") { contentType(ContentType.Application.Json); setBody("{}") }.status)
        assertEquals(act1.cues[0], manager.getActiveCueId(act1.stack))

        val advanced = client.post("$base/show/advance") { contentType(ContentType.Application.Json); setBody("""{"direction":"FORWARD"}""") }

        assertEquals(HttpStatusCode.OK, advanced.status, advanced.bodyAsText())
        assertEquals(act2.cues[0], manager.getActiveCueId(act2.stack))
        assertEquals(6_000, manager.runState.runStateFor(state, act2.stack).transitionDurationMs)
        val envelope = engine.leavingCueFx(act1.cues[0]).single().envelope
        assertEquals(2_000, envelope.durationMs)
        assertTrue(envelope.startMs - System.currentTimeMillis() in -9_000..1_000, "its Down starts a second after the GO")
        step(1_000)
        awaitLevels("1 s in, Down yet to start", 200, 40)
        step(1_000)
        awaitLevels("2 s in", 100, 80)
        step(1_000)
        awaitLevels("3 s in", 0, 120)
        step(3_000)
        await("Act 1 is gone") { !manager.isReleasing(act1.stack) && engine.cueLayer.activeCueIds() == setOf(act2.cues[0]) }
        awaitLevels("Act 2 is in", 0, 240)
    }

    @Test
    fun `the act the playhead leaves goes out on Down though the cue it goes to is up already`() = testApplication {
        mountTestApp(state)
        patch()
        val client = jsonClient()
        val act1 = stack(Q(null, FRONT to "200"))
        val act2 = stack(Q(null, BACK to "240", lanes = listOf(lane(TransitionKind.DOWN, 5_000), lane(TransitionKind.UP, 9_000))))
        assertEquals(HttpStatusCode.OK, client.post("$base/show/activate") { contentType(ContentType.Application.Json); setBody("{}") }.status)
        assertEquals(true, manager.holds.toggleLooseCue(state, act2.cues[0])?.first)

        val advanced = client.post("$base/show/advance") { contentType(ContentType.Application.Json); setBody("""{"direction":"FORWARD"}""") }

        assertEquals(HttpStatusCode.OK, advanced.status, advanced.bodyAsText())
        assertEquals(act2.cues[0], manager.getActiveCueId(act2.stack))
        assertTrue(manager.isReleasing(act1.stack))
        awaitLevels("as it lands", 200, 240)
        step(2_500)
        awaitLevels("half way down", 100, 240)
        step(2_500)
        await("Act 1 is gone") { !manager.isReleasing(act1.stack) && engine.cueLayer.activeCueIds() == setOf(act2.cues[0]) }
    }

    @Test
    fun `effects a cut fade had still to bring up count the new GO's fade in its length`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = stack(Q(60_000, BACK to "240", lanes = listOf(lane(TransitionKind.UP, 1_000))))
        waveOnFront(rig.cues[0])
        val again = transaction(state.database) {
            DaoCueStackEntry.new {
                stack = DaoCueStack[rig.stack]; cue = DaoCue[rig.cues[0]]; ordinal = 2.0; cueNumber = "2"
            }.id.value
        }
        manager.activateEntry(state, rig.stack, rig.entries[0])
        step(500)

        manager.activateEntry(state, rig.stack, again)

        assertEquals(60_000, engine.cueFx(rig.cues[0]).single().envelope.durationMs)
        assertEquals(60_000, manager.runState.runStateFor(state, rig.stack).transitionDurationMs)
    }

    @Test
    fun `the stack read gives a cue with lanes its length`() = testApplication {
        mountTestApp(state)
        patch()
        val rig = frontToBack()

        val read = jsonClient().get("$base/cue-stacks/${rig.stack}").body<CueStackDetails>()

        assertEquals(listOf(null, 6_000L), read.cues.map { it.transitionDurationMs })
        assertEquals(listOf(null, 3_000L), read.cues.map { it.fadeDurationMs })
    }
}
