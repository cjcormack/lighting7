package uk.me.cormack.lighting7.fx

import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.After
import org.junit.Test
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.WindowedSlider
import uk.me.cormack.lighting7.testsupport.mountTestApp
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A strobe across a real show's fades, read off the channels ([StrobeStepTest] has the rule itself): the
 * resting shutter, a GO, GO BACK, a stop, an effect lighting a side, the Wash 42's shared channel and a
 * playback fader. The crossfade clock moves only by [step].
 */
class StrobeOnStageTest : RouteIntegrationTest() {

    private val manager get() = state.show.cueStackManager
    private val engine get() = state.show.fxEngine
    private val now = AtomicLong(1_000_000)

    @After
    fun endEveryFade() = step(60_000)

    private fun step(ms: Long) {
        now.addAndGet(ms)
    }

    private class Rig(val stack: Int, val cues: List<Int>, val entries: List<Int>)

    private fun seed(typeKey: String, vararg cues: List<Pair<String, Int>>, followMs: Long? = null, fadeMs: Long = 1_000, releaseMs: Long = 1_000): Rig {
        manager.crossfadeClock = now::get
        LocateTestSupport.seedFixture(state, projectId, typeKey, HEAD, 1)
        return stack("S", 0, *cues, followMs = followMs, fadeMs = fadeMs, releaseMs = releaseMs)
    }

    private fun stack(name: String, order: Int, vararg cues: List<Pair<String, Int>>, followMs: Long? = null, fadeMs: Long = 1_000, releaseMs: Long = 1_000): Rig = transaction(state.database) {
        val project = DaoProject.findById(projectId)!!
        val stack = DaoCueStack.new {
            this.project = project
            this.name = name; loop = false; type = CueStackType.STACK.name; sortOrder = order
            releaseTime = Duration.ofMillis(releaseMs)
        }
        val made = cues.mapIndexed { index, rows ->
            val cue = DaoCue.new {
                this.project = project
                this.name = "$name ${index + 1}"
                fadeDuration = Duration.ofMillis(fadeMs)
            }
            rows.forEachIndexed { i, (attribute, value) ->
                DaoCueAttributeAssignment.new {
                    this.cue = cue
                    targetType = "fixture"; targetKey = HEAD; this.attribute = attribute; this.value = "$value"; sortOrder = i
                }
            }
            val entry = DaoCueStackEntry.new {
                this.stack = stack; this.cue = cue; ordinal = index + 1.0; cueNumber = "${index + 1}"
                if (followMs != null && index == 0) {
                    autoAdvance = true
                    autoAdvanceDelay = Duration.ofMillis(followMs)
                }
            }
            cue.id.value to entry.id.value
        }
        Rig(stack.id.value, made.map { it.first }, made.map { it.second })
    }

    private fun channel(ch: Int): Int = state.show.fixtures.controller(Universe(0, 0)).getValue(ch).toInt()

    private fun await(why: String, stands: () -> Any?, condition: () -> Boolean) = runBlocking {
        val met = withTimeoutOrNull(10_000) {
            while (!condition()) delay(5)
            true
        }
        assertTrue(met == true, "$why: stands at ${stands()}")
    }

    /** Step to [weight] of cue [cueId]'s fade, [ms] on, and wait for the frame. */
    private fun fadeTo(cueId: Int, ms: Long, weight: Double) {
        step(ms)
        await("cue $cueId at $weight", { engine.cueLayer.fadeWeightOf(cueId) }) { abs(engine.cueLayer.fadeWeightOf(cueId) - weight) < 1e-6 }
    }

    private fun awaitChannel(ch: Int, level: Int, why: String) = await("$why, $level", { channel(ch) }) { channel(ch) == level }

    private fun awaitGone(cueId: Int) = await("cue $cueId gone", { "on" }) { !engine.cueLayer.hasAssignments(cueId) }

    private fun settle(rig: Rig, cue: Int) {
        step(1_000)
        await("cue $cue settled", { engine.cueLayer.fadeWeightOf(rig.cues[cue]) }) { engine.cueLayer.fadeWeightOf(rig.cues[cue]) == 1.0 }
    }

    // ─── Resting open (D1) ───────────────────────────────────────────────────────────────────

    @Test
    fun `the four types closed at 0 are patched open`() = testApplication {
        mountTestApp(state)
        val types = listOf(
            "gear4music-orbit-70-13ch" to 248,
            "martin-mac-250-mode-4" to 35,
            "robe-color-spot-575-mode-2" to 35,
            "fusion-100-spot-mkii-15ch" to 246,
        )
        types.forEachIndexed { index, (typeKey, _) ->
            LocateTestSupport.seedFixture(state, projectId, typeKey, "head-$index", 1 + index * 40)
        }
        types.forEachIndexed { index, (typeKey, open) ->
            val head = state.show.fixtures.untypedGroupableFixture("head-$index")
            val strobe = StrobeHead.valueOf(head, FixtureAttributeCatalogue.of(head::class).byName.getValue("strobe").classProperty) as DmxSlider
            assertEquals(open, channel(strobe.channelNo), "$typeKey at rest")
        }
    }

    @Test
    fun `a cue with only a dimmer lights an Orbit through its resting shutter`() = testApplication {
        mountTestApp(state)
        val rig = seed(ORBIT, listOf("dimmer" to 200))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        fadeTo(rig.cues[0], 500, 0.5)
        awaitChannel(DIMMER, 100, "half up")
        assertEquals(248, channel(STROBE))
    }

    // ─── GO, GO BACK, follow and stop ────────────────────────────────────────────────────────

    @Test
    fun `a GO, a GO BACK and a stop step an Orbit's strobe`() = testApplication {
        mountTestApp(state)
        val rig = seed(ORBIT, listOf("dimmer" to 200, "strobe" to 60), listOf("dimmer" to 200, "strobe" to 160))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        fadeTo(rig.cues[0], 100, 0.1)
        awaitChannel(STROBE, 60, "up from nothing")
        settle(rig, 0)

        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.FORWARD)
        fadeTo(rig.cues[1], 400, 0.4)
        awaitChannel(STROBE, 60, "before half way")
        fadeTo(rig.cues[1], 200, 0.6)
        awaitChannel(STROBE, 160, "past half way")
        settle(rig, 1)

        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.BACKWARD)
        fadeTo(rig.cues[0], 400, 0.4)
        assertEquals(160, channel(STROBE), "GO BACK before half way")
        fadeTo(rig.cues[0], 200, 0.6)
        awaitChannel(STROBE, 60, "GO BACK past half way")
        settle(rig, 0)

        manager.stopStack(state, rig.stack)
        fadeTo(rig.cues[0], 900, 0.1)
        awaitChannel(DIMMER, 20, "nearly out")
        assertEquals(60, channel(STROBE), "strobing until the light has gone")
        step(200)
        awaitGone(rig.cues[0])
        awaitChannel(STROBE, 248, "then at rest")
        assertEquals(0, channel(DIMMER))
    }

    @Test
    fun `a follow steps half way too`() = testApplication {
        mountTestApp(state)
        val rig = seed(ORBIT, listOf("dimmer" to 200, "strobe" to 60), listOf("dimmer" to 200, "strobe" to 160), followMs = 50)
        manager.activateEntry(state, rig.stack, rig.entries[0])
        await("the follow", { "not fired" }) { engine.cueLayer.hasAssignments(rig.cues[1]) }
        settle(rig, 1)
        awaitChannel(STROBE, 160, "the follow's cue")
    }

    @Test
    fun `an effect on the dimmer lights the side whose cue runs it`() = testApplication {
        mountTestApp(state)
        val rig = seed(ORBIT, listOf("dimmer" to 0, "strobe" to 60), listOf("dimmer" to 0, "strobe" to 160))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        settle(rig, 0)
        engine.addFx(
            FxInstance(
                effect = WindowedSlider(200u),
                target = SliderTarget(HEAD, "dimmer"),
                timing = FxTiming(cycle = CycleLength.ONE_BEAT),
                blendMode = BlendMode.OVERRIDE,
            ).also { it.cueId = rig.cues[0]; it.cueStackId = rig.stack },
        )
        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.FORWARD)
        fadeTo(rig.cues[1], 700, 0.7)
        awaitChannel(STROBE, 60, "the outgoing cue's effect lights it")
        settle(rig, 1)
        awaitGone(rig.cues[0])
        awaitChannel(STROBE, 160, "at the end")
    }

    @Test
    fun `an effect that has come in before the fade ends does not light the outgoing side`() = testApplication {
        mountTestApp(state)
        val rig = seed(ORBIT, listOf("dimmer" to 0, "strobe" to 60), listOf("dimmer" to 0, "strobe" to 160))
        transaction(state.database) {
            DaoCueAdHocFxEntity.new {
                cue = DaoCue[rig.cues[1]]
                targetType = "fixture"; targetKey = HEAD
                fxType = "Wave"; family = "intensity"; attribute = "dimmer"
                cycle = 1.0; blendMode = "OVERRIDE"; order = "NORMAL"
                parameters = emptyMap()
                sortOrder = 0
            }
        }
        for (timeMs in listOf(0L, 20L)) {
            transaction(state.database) { DaoCue[rig.cues[1]].transition = listOf(TransitionLaneDto(TransitionKind.FX_IN, timeMs = timeMs)) }
            manager.activateEntry(state, rig.stack, rig.entries[0])
            settle(rig, 0)

            manager.activateEntry(state, rig.stack, rig.entries[1])
            runBlocking { delay(60) }
            fadeTo(rig.cues[1], 250, 0.25)
            awaitChannel(STROBE, 160, "the only lit side's, in over $timeMs ms")
            manager.deactivateStack(rig.stack, state)
        }
    }

    @Test
    fun `a closed cue's dimmer stays out of a GO and a stop, and lands as stored`() = testApplication {
        mountTestApp(state)
        val rig = seed(ORBIT, listOf("dimmer" to 255, "strobe" to 0), listOf("dimmer" to 50, "strobe" to 248))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        fadeTo(rig.cues[0], 600, 0.6)
        assertEquals(0 to 0, channel(DIMMER) to channel(STROBE), "dark on the way in")
        settle(rig, 0)
        awaitChannel(DIMMER, 255, "standing")
        assertEquals(0, channel(STROBE))

        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.FORWARD)
        fadeTo(rig.cues[1], 100, 0.1)
        awaitChannel(DIMMER, 5, "up from dark")
        assertEquals(248, channel(STROBE))
        settle(rig, 1)
        awaitGone(rig.cues[0])

        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.BACKWARD)
        fadeTo(rig.cues[0], 900, 0.9)
        awaitChannel(DIMMER, 5, "down to dark")
        assertEquals(248, channel(STROBE))
        settle(rig, 0)
        awaitChannel(DIMMER, 255, "as stored")
        assertEquals(0, channel(STROBE), "behind its shutter")

        manager.stopStack(state, rig.stack)
        fadeTo(rig.cues[0], 100, 0.9)
        awaitChannel(DIMMER, 0, "dark on the way out")
        assertEquals(0, channel(STROBE))
    }

    @Test
    fun `a closed cue landing during its stack's release stays dark until the release ends`() = closedDuringRelease(fadeMs = 1_000)

    @Test
    fun `a closed cue snapped in during its stack's release stays dark until the release ends`() = closedDuringRelease(fadeMs = 0)

    private fun closedDuringRelease(fadeMs: Long) = testApplication {
        mountTestApp(state)
        val rig = seed(ORBIT, listOf("dimmer" to 50, "strobe" to 248), listOf("dimmer" to 255, "strobe" to 0), fadeMs = fadeMs, releaseMs = 10_000)
        manager.activateEntry(state, rig.stack, rig.entries[0])
        step(fadeMs)
        await("cue 1 settled", { channel(DIMMER) }) { channel(DIMMER) == 50 }
        manager.stopStack(state, rig.stack)
        fadeTo(rig.cues[0], 1_000, 0.9)

        manager.activateEntry(state, rig.stack, rig.entries[1])
        fadeTo(rig.cues[0], 1_000, 0.8)
        await("cue 2 landed", { engine.cueLayer.fadeWeightOf(rig.cues[1]) }) { engine.cueLayer.fadeWeightOf(rig.cues[1]) == 1.0 }
        awaitChannel(DIMMER, 40, "the release's level alone")
        assertEquals(248, channel(STROBE), "through its shutter")

        step(8_000)
        awaitGone(rig.cues[0])
        awaitChannel(STROBE, 0, "then shut")
        awaitChannel(DIMMER, 255, "as stored")
    }

    // ─── The Wash 42 (D8) ────────────────────────────────────────────────────────────────────

    @Test
    fun `a Wash 42 steps between its strobe and its dimmer on their one channel`() = testApplication {
        mountTestApp(state)
        val rig = seed(WASH, listOf("strobe" to 200), listOf("dimmer" to 100), listOf("dimmer" to 60, "strobe" to 220))
        assertEquals(0, channel(WASH_LEVEL), "it does not rest open")
        manager.activateEntry(state, rig.stack, rig.entries[0])
        settle(rig, 0)
        awaitChannel(WASH_LEVEL, 200, "strobing")

        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.FORWARD)
        fadeTo(rig.cues[1], 400, 0.4)
        awaitChannel(WASH_LEVEL, 200, "before half way")
        fadeTo(rig.cues[1], 200, 0.6)
        awaitChannel(WASH_LEVEL, 60, "the dimmer's, 0.6 up")
        settle(rig, 1)
        awaitChannel(WASH_LEVEL, 100, "the dimmer")

        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.FORWARD)
        fadeTo(rig.cues[2], 600, 0.6)
        awaitChannel(WASH_LEVEL, 220, "its strobe over the moving dimmer")
        settle(rig, 2)
        awaitGone(rig.cues[1])
        awaitChannel(WASH_LEVEL, 220, "and after it")
    }

    @Test
    fun `a Wash 42's strobe stands once the dimmer over it is released`() = testApplication {
        mountTestApp(state)
        val rig = seed(WASH, listOf("dimmer" to 100), listOf("strobe" to 200))
        manager.activateEntry(state, rig.stack, rig.entries[0])
        settle(rig, 0)
        manager.advanceStack(state, rig.stack, CueStackManager.AdvanceDirection.FORWARD)
        settle(rig, 1)
        awaitGone(rig.cues[0])
        awaitChannel(WASH_LEVEL, 200, "after the dimmer's cue went")

        val head = state.show.fixtures.untypedGroupableFixture(HEAD)
        engine.programmer.writeAttribute(ProgrammerOwner.WEB, head, "dimmer", CueAssignmentResolver.AttributeValue.Slider(80u))
        assertEquals(80, channel(WASH_LEVEL), "the programmer's dimmer")
        engine.programmer.clearAttribute(ProgrammerOwner.WEB, head, "dimmer")
        assertEquals(200, channel(WASH_LEVEL), "and the cue's strobe once it is cleared")
    }

    // ─── A playback fader (D4) ───────────────────────────────────────────────────────────────

    @Test
    fun `a playback fader on a strobe sends its raw value, over a cue's whichever is higher`() = testApplication {
        mountTestApp(state)
        val rig = seed(ORBIT, listOf("dimmer" to 200, "strobe" to 200))
        val key = PlaybackLevels.Key(CueTargetDto("fixture", HEAD), "strobe")
        for (level in listOf(1, 40, 64, 100, 127)) {
            state.show.playbackLevels.set(key, level / 127.0)
            assertEquals((255 * (level / 127.0) + 1e-9).toInt(), channel(STROBE), "alone at $level")
        }
        state.show.playbackLevels.set(key, 0.0)
        assertEquals(248, channel(STROBE), "back at rest")

        manager.activateEntry(state, rig.stack, rig.entries[0])
        settle(rig, 0)
        awaitChannel(STROBE, 200, "the cue's")
        for ((level, sent) in listOf(0.02 to 5, 0.5 to 127, 1.0 to 255)) {
            state.show.playbackLevels.set(key, level)
            assertEquals(sent, channel(STROBE), "over the cue at $level")
        }
        state.show.playbackLevels.set(key, 0.0)
        assertEquals(200, channel(STROBE), "the cue's again")
    }

    private companion object {
        const val HEAD = "head"
        const val ORBIT = "gear4music-orbit-70-13ch"
        const val WASH = "imgstageline-wash-42led-13ch"
        const val DIMMER = 6
        const val STROBE = 7
        const val WASH_LEVEL = 6
    }
}
