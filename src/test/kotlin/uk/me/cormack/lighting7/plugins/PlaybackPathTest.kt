package uk.me.cormack.lighting7.plugins

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which REST writes go ahead without waiting for the undo history ([isPlaybackPath]). */
class PlaybackPathTest {
    private val base = "/api/rest/projects/7"

    @Test
    fun `a GO, a stop and a standby are playback`() {
        listOf(
            "/show/activate", "/show/deactivate", "/show/advance", "/show/go-to",
            "/cue-stacks/3/activate", "/cue-stacks/3/deactivate", "/cue-stacks/3/advance", "/cue-stacks/3/go-to", "/cue-stacks/3/standby", "/cue-stacks/3/transition/play",
            "/cues/12/apply", "/cues/12/stop", "/busk/pads/4/press", "/busk/pads/release-all",
        ).forEach { assertTrue(isPlaybackPath(base + it), it) }
        assertTrue(isPlaybackPath("/api/rest/projects/current/show/advance"))
    }

    @Test
    fun `an edit is not`() {
        listOf(
            "/looks", "/looks/3/press", "/cues", "/cues/12", "/cues/12/layers/press", "/cue-stacks/3", "/cue-stacks/3/entries",
            "/programmer/record", "/history/undo", "/busk/pads/4", "/busk/pads/include-all",
        ).forEach { assertFalse(isPlaybackPath(base + it), it) }
    }
}
