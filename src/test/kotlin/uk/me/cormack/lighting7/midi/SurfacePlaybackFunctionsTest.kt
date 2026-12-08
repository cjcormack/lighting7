package uk.me.cormack.lighting7.midi

import io.ktor.server.testing.testApplication
import java.awt.Color
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.ExtendedColour
import uk.me.cormack.lighting7.fx.PlaybackLevels
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.entriesOf
import uk.me.cormack.lighting7.routes.clearProgrammerCompletely
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.mountTestApp
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The busk surface's playback and encoder functions (busk-surface-mcp plan D14–D18) against a real
 * show, through [DefaultSurfaceActions]: a playback level composes as playback, which Clear leaves and
 * Record does not read; Highlight; tempo nudge; cue scroll; and the fade in a surface Record gives.
 */
class SurfacePlaybackFunctionsTest : RouteIntegrationTest() {

    private val actions by lazy { DefaultSurfaceActions(state) }
    private val dispatch by lazy { SurfaceDispatch(actions, state.activeBankState, state.encoderBankState, state.surfaceHolds) }
    private val origin = SurfaceDispatch.Origin("x-touch-compact-standard", HistorySource.surface("x-touch"))

    private fun at(controlId: String) = origin.copy(hold = SurfaceDispatch.HoldKey("x-touch", controlId, ControlPart.MAIN))

    private fun seedHexes() {
        LocateTestSupport.seedHex(state, projectId, "hex-1", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-2", 13)
        LocateTestSupport.seedGroup(state, projectId, "house", "hex-1", "hex-2")
    }

    private fun staged(key: String): Int? =
        (state.show.fxEngine.layerResolver.currentCueLayerState[CueAssignmentResolver.Key.fixture(key, "dimmer")]
            as? CueAssignmentResolver.AttributeValue.Slider)?.value?.toInt()

    private fun fader(binding: Binding, value: Int, controlId: String = "fader-1") =
        dispatch.dispatch(binding, SurfaceDispatch.Input.Move(value.toUByte()), at(controlId))

    private fun awaitLane(done: () -> Boolean) = runBlocking { withTimeout(5_000) { while (!done()) delay(10) } }

    @Test
    fun `a playback level holds the group at the fader's share of its range, past a Clear, and goes at 0`() {
        seedHexes()
        val house = Binding(Does.PlaybackLevel("dimmer"), Subject.Group("house"))
        assertEquals(ActionOutcome.DONE, fader(house, 127))
        assertEquals(255, staged("hex-1"))
        assertEquals(255, staged("hex-2"))

        fader(house, 64)
        val half = staged("hex-1")!!
        assertTrue(half in 120..135, "half the range at half the fader: $half")
        assertEquals(64.0 / 127.0, state.show.playbackLevels.levelOf(PlaybackLevels.Key(CueTargetDto("group", "house"), "dimmer")), 1e-9)

        clearProgrammerCompletely(state)
        assertEquals(half, staged("hex-1"), "Clear does not take a playback level")
        assertNull(state.show.programmerStore.valueFor(ProgrammerOwner.SURFACE, "hex-1", "dimmer"), "nothing in the programmer")

        fader(house, 0)
        assertNull(staged("hex-1"), "at 0 it holds nothing")
    }

    @Test
    fun `a playback level on an LTP attribute puts out the fader's share, not its full value`() {
        LocateTestSupport.seedFixture(state, projectId, "hazer", "hazer", 30)
        fun fan() = (state.show.fxEngine.layerResolver.currentCueLayerState[CueAssignmentResolver.Key.fixture("hazer", "fanSpeed")]
            as? CueAssignmentResolver.AttributeValue.Slider)?.value?.toInt()
        val fanSpeed = Binding(Does.PlaybackLevel("fanSpeed"), Subject.Fixture("hazer"))

        fader(fanSpeed, 32)
        assertEquals(64, fan(), "a quarter of the fader is a quarter of the range")
        fader(fanSpeed, 64)
        assertEquals(129, fan())
        fader(fanSpeed, 127)
        assertEquals(255, fan())
        fader(fanSpeed, 0)
        assertNull(fan())
    }

    @Test
    fun `a dimmerless head's colour holds its full value weighted by the fader, so it fades up from black`() {
        LocateTestSupport.seedFixture(state, projectId, "lightstrip-rgb", "strip", 40)
        fader(Binding(Does.PlaybackLevel("rgbColour"), Subject.Fixture("strip")), 64)

        val row = state.show.fxEngine.cueLayer.assignmentsExcludingCues(emptySet()).single { it.targetKey == "strip" }
        assertTrue(row.colourIsIntensity)
        assertEquals(64.0 / 127.0, row.fadeWeight, 1e-9)
        assertEquals(CueAssignmentResolver.AttributeValue.Colour(ExtendedColour(Color(255, 255, 255))), row.value)
        val staged = state.show.fxEngine.layerResolver.currentCueLayerState[CueAssignmentResolver.Key.fixture("strip", "rgbColour")]
            as CueAssignmentResolver.AttributeValue.Colour
        assertTrue(staged.value.color.red in 127..129, "half way up from black: ${staged.value.color.red}")
    }

    @Test
    fun `a playback level on a target with no such head is refused, and a percent button sets it`() {
        seedHexes()
        val refused = assertIs<ActionOutcome.Refused>(fader(Binding(Does.PlaybackLevel("zoom"), Subject.Fixture("hex-1")), 100))
        assertEquals(ActionOutcome.NO_HEADS, refused.code)

        fader(Binding(Does.PlaybackLevel("dimmer"), Subject.Fixture("hex-2")), 127)
        dispatch.dispatch(Binding(Does.PlaybackLevel("dimmer", 0), Subject.Fixture("hex-2")), SurfaceDispatch.Input.Press, at("btn-8"))
        assertNull(staged("hex-2"), "to zero")
    }

    @Test
    fun `a surface Record does not read a playback level, and gives the cue the surface's fade in`() {
        seedHexes()
        val act1 = transaction(state.database) {
            DaoCueStack.new {
                project = DaoProject.findById(projectId)!!
                name = "Act 1"; loop = false; type = CueStackType.STACK.name; sortOrder = 0
            }.uuid
        }
        fader(Binding(Does.PlaybackLevel("dimmer"), Subject.Fixture("hex-1")), 127)
        actions.writeLevel(Subject.Fixture("hex-2"), "dimmer", 100u)
        fader(Binding(Does.FadeTime(FadeKind.IN)), 127, "enc-9")
        assertEquals(FADE_SCALE.max, state.surfaceFadeTimes.of(FadeKind.IN))
        state.surfaceFadeTimes.set(FadeKind.IN, 2.5)

        dispatch.dispatch(Binding(Does.Record, Subject.Record(RecordKind.STACK, act1)), SurfaceDispatch.Input.Press, at("rec"))
        awaitLane {
            transaction(state.database) {
                entriesOf(DaoCueStack.all().first { it.uuid == act1 }).firstOrNull()?.cueId?.let { DaoCue.findById(it)?.fadeDuration } != null
            }
        }
        val (fade, targets) = transaction(state.database) {
            val cue = DaoCue.findById(entriesOf(DaoCueStack.all().first { it.uuid == act1 }).first().cueId!!)!!
            cue.fadeDuration to uk.me.cormack.lighting7.models.DaoCueAttributeAssignment.all()
                .filter { it.cue.id == cue.id }.map { it.targetKey }.toSet()
        }
        assertEquals(java.time.Duration.ofMillis(2500), fade)
        assertEquals(setOf("hex-2"), targets, "the playback level on hex-1 is not recorded")
    }

    @Test
    fun `Highlight puts the selection's dimmers at full in the momentary owner and takes them back`() {
        seedHexes()
        state.deskSelection.set(listOf(CueTargetDto("fixture", "hex-1")))
        val highlight = Binding(Does.Highlight, Subject.Selection)
        dispatch.dispatch(highlight, SurfaceDispatch.Input.Press, at("btn-20"))
        assertEquals(
            CueAssignmentResolver.AttributeValue.Slider(255u),
            state.show.programmerStore.valueFor(ProgrammerOwner.FLASH, "hex-1", "dimmer")?.resolved,
        )
        assertNull(state.show.programmerStore.valueFor(ProgrammerOwner.FLASH, "hex-2", "dimmer"))
        dispatch.dispatch(highlight, SurfaceDispatch.Input.Release, at("btn-20"))
        assertNull(state.show.programmerStore.valueFor(ProgrammerOwner.FLASH, "hex-1", "dimmer"))

        state.deskSelection.clear()
        val refused = assertIs<ActionOutcome.Refused>(dispatch.dispatch(highlight, SurfaceDispatch.Input.Press, at("btn-20")))
        assertEquals(ActionOutcome.NOTHING_SELECTED, refused.code)
    }

    @Test
    fun `a tempo nudge moves master 1 by its step a detent`() {
        val bank = state.show.speedMasterBank
        fun bpm() = bank.masterStates().first { it.index == 1 }.bpm
        bank.setBpm(null, 120.0, uk.me.cormack.lighting7.models.SpeedMasterSource.MANUAL)
        val nudge = Binding(Does.TempoNudge(0.5))
        fader(nudge, 64, "enc-7")
        assertEquals(120.0, bpm(), 1e-9, "the first move only counts")
        fader(nudge, 68, "enc-7")
        assertEquals(122.0, bpm(), 1e-9)
        fader(nudge, 66, "enc-7")
        assertEquals(121.0, bpm(), 1e-9)
    }

    @Test
    fun `cue scroll steps the playhead stack's standby, over the live cue and no further than its ends`() = testApplication {
        mountTestApp(state)
        val (stackId, entries) = transaction(state.database) {
            val project = DaoProject.findById(projectId)!!
            val stack = DaoCueStack.new {
                this.project = project
                name = "Act 1"; loop = false; type = CueStackType.STACK.name; sortOrder = 0; inRunningOrder = true
            }
            val ids = (1..4).map { n ->
                val cue = DaoCue.new { this.project = project; name = "Cue $n" }
                DaoCueStackEntry.new { this.stack = stack; this.cue = cue; ordinal = n.toDouble(); cueNumber = "$n" }.id.value
            }
            stack.id.value to ids
        }
        val runState = state.show.cueStackManager.runState
        assertIs<ActionOutcome.Refused>(actions.cueScroll(null, 1), "no show running")
        assertEquals(ActionOutcome.DONE, actions.showGo())
        assertEquals(entries[0], state.show.cueStackManager.getActiveEntryId(stackId))

        assertEquals(ActionOutcome.DONE, actions.cueScroll(null, 2))
        assertEquals(entries[3], runState.getStandbyEntryId(stackId), "two on from cue 2, which was on deck")
        actions.cueScroll(null, 5)
        assertEquals(entries[3], runState.getStandbyEntryId(stackId), "held at the end")
        assertEquals(1.0, onDeck(state, stackId)?.place, "the ring at its end")
        actions.cueScroll(null, -2)
        assertEquals(entries[1], runState.getStandbyEntryId(stackId))
        assertEquals(1.0 / 3, onDeck(state, stackId)?.place!!, 1e-9)
        assertEquals(ActionOutcome.Done("end of the stack"), actions.cueScroll(null, -1), "the live cue cannot stand by")
        assertEquals(entries[1], runState.getStandbyEntryId(stackId))
        val stackUuid = transaction(state.database) { DaoCueStack.findById(stackId)!!.uuid }
        actions.cueScroll(stackUuid, 1)
        assertEquals(entries[2], runState.getStandbyEntryId(stackId), "a stack named by its uuid")
    }
}
