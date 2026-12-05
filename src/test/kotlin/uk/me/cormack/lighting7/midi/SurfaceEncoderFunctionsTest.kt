package uk.me.cormack.lighting7.midi

import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.testsupport.RecordedCall
import uk.me.cormack.lighting7.testsupport.RecordingSurfaceActions
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The busk surface's encoder and playback functions (busk-surface-mcp plan D14–D18) through the
 * dispatch: playback level, fine on an encoder's push, Highlight, tempo nudge, FX size, fade times and
 * cue scroll, against recorded actions.
 */
class SurfaceEncoderFunctionsTest {
    private val actions = RecordingSurfaceActions()
    private val dispatch = SurfaceDispatch(actions, ActiveBankState(), EncoderBankState())
    private val osc = SurfaceDispatch.Origin("osc", HistorySource.osc(1, "QLab"))

    private fun at(controlId: String, part: ControlPart = ControlPart.MAIN) = SurfaceDispatch.Origin(
        "x-touch-compact-standard",
        HistorySource.surface("x-touch"),
        SurfaceDispatch.HoldKey("x-touch", controlId, part),
    )

    private fun move(binding: Binding, value: Int, origin: SurfaceDispatch.Origin = at("enc-1")) =
        dispatch.dispatch(binding, SurfaceDispatch.Input.Move(value.toUByte(), encoder = true), origin)

    private fun press(binding: Binding, origin: SurfaceDispatch.Origin) = dispatch.dispatch(binding, SurfaceDispatch.Input.Press, origin)
    private fun release(binding: Binding, origin: SurfaceDispatch.Origin) = dispatch.dispatch(binding, SurfaceDispatch.Input.Release, origin)

    @Test
    fun `a playback level sets the group's level from the fader, and a percent button sets it there`() {
        val house = Subject.Group("house-lights")
        val target = CueTargetDto("group", "house-lights")
        dispatch.dispatch(Binding(Does.PlaybackLevel("dimmer"), house), SurfaceDispatch.Input.Move(127u), at("fader-1"))
        dispatch.dispatch(Binding(Does.PlaybackLevel("dimmer"), house), SurfaceDispatch.Input.Set(25.0), osc)
        press(Binding(Does.PlaybackLevel("dimmer", 0), Subject.Fixture("hazer")), at("btn-8"))
        assertEquals(
            listOf<RecordedCall>(
                RecordedCall.SetPlaybackLevel(target, "dimmer", 1.0),
                RecordedCall.SetPlaybackLevel(target, "dimmer", 0.25),
                RecordedCall.SetPlaybackLevel(CueTargetDto("fixture", "hazer"), "dimmer", 0.0),
            ),
            actions.calls.toList(),
        )
        assertIs<ActionOutcome.Refused>(press(Binding(Does.PlaybackLevel("dimmer"), house), at("btn-1")), "a fader's level takes no press")
    }

    @Test
    fun `an encoder's push toggles fine on that encoder, which then writes a quarter step a detent from where it stood`() {
        val level = Binding(Does.Level("dimmer"), Subject.Selection)
        val fine = Binding(Does.Fine)
        val push = at("enc-1", ControlPart.PUSH)
        move(level, 60)
        assertEquals(ActionOutcome.Done("fine"), press(fine, push))
        assertTrue(dispatch.modes.isFine(EncoderModes.Key("x-touch", "enc-1")))
        move(level, 62)
        move(level, 61)
        assertEquals(ActionOutcome.Done("coarse"), press(fine, push))
        move(level, 63)
        assertEquals(
            listOf<RecordedCall>(
                RecordedCall.WriteLevel(Subject.Selection, "dimmer", 60u),
                RecordedCall.WriteLevelFine(Subject.Selection, "dimmer", 60.5),
                RecordedCall.WriteLevelFine(Subject.Selection, "dimmer", 60.25),
                RecordedCall.WriteLevel(Subject.Selection, "dimmer", 63u),
            ),
            actions.calls.toList(),
        )
    }

    @Test
    fun `fine while held goes coarse on release, and another encoder is not in fine`() {
        val fine = Binding(Does.Fine, how = How.WHILE_HELD)
        val push = at("enc-2", ControlPart.PUSH)
        press(fine, push)
        assertTrue(dispatch.modes.isFine(EncoderModes.Key("x-touch", "enc-2")))
        assertFalse(dispatch.modes.isFine(EncoderModes.Key("x-touch", "enc-1")))
        release(fine, push)
        assertFalse(dispatch.modes.isFine(EncoderModes.Key("x-touch", "enc-2")))
        val refused = assertIs<ActionOutcome.Refused>(press(Binding(Does.Fine), osc), "OSC has no encoder")
        assertEquals(ActionOutcome.WRONG_KIND, refused.code)
    }

    @Test
    fun `Highlight while held highlights the selection and lets go on release, and toggled stays until pressed again`() {
        val held = Binding(Does.Highlight, Subject.Selection)
        val btn = at("btn-20")
        press(held, btn)
        assertTrue(dispatch.holds.isHeld(btn.hold!!))
        release(held, btn)
        val toggled = Binding(Does.Highlight, Subject.Selection, How.TOGGLE)
        assertEquals(ActionOutcome.Done("on"), press(toggled, btn))
        release(toggled, btn)
        assertTrue(dispatch.holds.isLatched(btn.hold), "a toggle outlives its release")
        assertEquals(ActionOutcome.Done("off"), press(toggled, btn))
        assertFalse(dispatch.holds.isLatched(btn.hold))
        val flash = RecordedCall.FlashPress(Subject.Selection, "dimmer", 100)
        val back = RecordedCall.FlashRelease(Subject.Selection, "dimmer")
        assertEquals(listOf<RecordedCall>(flash, back, flash, back), actions.calls.toList())
    }

    @Test
    fun `a tempo nudge and cue scroll step by the encoder's change, the first move only counting`() {
        val master = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val nudge = Binding(Does.TempoNudge(0.5), Subject.Record(RecordKind.MASTER, master))
        val scroll = Binding(Does.CueScroll)
        assertEquals(ActionOutcome.Done("counting from here"), move(nudge, 64, at("enc-7")))
        move(nudge, 66, at("enc-7"))
        move(nudge, 65, at("enc-7"))
        move(scroll, 10, at("enc-16"))
        move(scroll, 9, at("enc-16"))
        dispatch.dispatch(scroll, SurfaceDispatch.Input.Set(2.0), osc)
        assertEquals(
            listOf<RecordedCall>(
                RecordedCall.NudgeSpeedMaster(master, 1.0),
                RecordedCall.NudgeSpeedMaster(master, -0.5),
                RecordedCall.CueScroll(null, -1),
                RecordedCall.CueScroll(null, 2),
            ),
            actions.calls.toList(),
        )
    }

    @Test
    fun `FX size and the fade times read the encoder's position across their range`() {
        move(Binding(Does.FxSize, Subject.Selection), 127, at("enc-12"))
        move(Binding(Does.FadeTime(FadeKind.IN)), 0, at("enc-9"))
        move(Binding(Does.FadeTime(FadeKind.OUT)), 127, at("enc-10"))
        assertEquals(
            listOf<RecordedCall>(
                RecordedCall.SetFxSize(Subject.Selection, 1.0),
                RecordedCall.SetFadeTime(FadeKind.IN, 0.0),
                RecordedCall.SetFadeTime(FadeKind.OUT, FADE_SCALE.max),
            ),
            actions.calls.toList(),
        )
    }

    @Test
    fun `the surface's fade times round to a tenth and stay in the programmer's range`() {
        val times = SurfaceFadeTimes()
        assertEquals(2.5, times.set(FadeKind.IN, 2.46))
        assertEquals(SurfaceFadeTimes.MAX_SECONDS, times.set(FadeKind.OUT, 1e6))
        assertEquals(2.5, times.of(FadeKind.IN))
    }
}
