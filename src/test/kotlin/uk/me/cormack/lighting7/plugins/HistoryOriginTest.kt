package uk.me.cormack.lighting7.plugins

import io.ktor.http.HttpMethod
import org.junit.Test
import kotlinx.serialization.json.JsonObject
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The doors' names for a step and their keys for a drag. */
class HistoryOriginTest {

    @Test
    fun `every frame-rate write has a key per target, and a one-off has none`() {
        assertEquals("set|fixture:hex-1|dimmer", socketCoalesceKey(ProgrammerSetInMessage("fixture", "hex-1", "dimmer", "10")))
        assertEquals("updateChannel|0:12", socketCoalesceKey(UpdateChannelInMessage(0, 12, 5u, fadeTime = 0)))
        assertEquals("patchLayer|4", socketCoalesceKey(ProgrammerPatchLayerInMessage(4, amount = 0.5)))
        assertEquals("setScenery|e-1", socketCoalesceKey(ProgrammerSetSceneryInMessage("e-1", JsonObject(emptyMap()))))
        assertEquals("updateFx|9", socketCoalesceKey(UpdateFxInMessage(9)))
        assertNull(socketCoalesceKey(ProgrammerClearAllInMessage()))
    }

    @Test
    fun `a many-cell gesture's step is bounded, and its header carries an encoded label`() {
        assertEquals("step|set|6|abc" to "Set 6 cells", historyStepOf("set|6|abc", "Set 6 cells"))
        assertNull(historyStepOf("set|6|abc", null), "a key with no label names no step")
        assertNull(historyStepOf("x".repeat(65), "Set"), "an unbounded key is refused")
        assertEquals(80, historyStepOf("k", "y".repeat(200))!!.second.length)
        assertEquals("step|clear|2|q" to "Release 2 cells; all", historyStepOfHeader("clear|2|q;Release%202%20cells%3B%20all"))
        assertNull(historyStepOfHeader("clear|2|q"))
        assertEquals("Set R+G", historyStepOfHeader("k;Set%20R+G")!!.second, "a + is not a space")
        val pair = "\uD83D\uDCA1"
        assertEquals("y".repeat(79), historyStepOf("k", "y".repeat(79) + pair + "z")!!.second, "a surrogate pair is not split")
    }

    @Test
    fun `a REST step is named by its method and path`() {
        assertEquals("Fan", restHistoryLabel("/api/rest/projects/1/programmer/fan"))
        assertEquals("Put into the Look", restHistoryLabel("/api/rest/programmer/put-into-look"))
        assertEquals("Press Look", restHistoryLabel("/api/rest/projects/1/looks/5/toggle"))
        assertEquals("Stop FX", restHistoryLabel("/api/rest/fx/12", HttpMethod.Delete))
        assertEquals("Delete look", restHistoryLabel("/api/rest/projects/1/looks/5", HttpMethod.Delete))
        assertEquals("Change FX", restHistoryLabel("/api/rest/fx/12", HttpMethod.Put))
        assertEquals("Bypass FX", restHistoryLabel("/api/rest/fx/12/bypass"))
        assertEquals("End FX bypass", restHistoryLabel("/api/rest/fx/12/bypass", HttpMethod.Delete))
    }

    @Test
    fun `the bypass frames are named as their REST doors are`() {
        assertEquals("Bypass FX", socketHistoryLabel(BypassFxInMessage(12)))
        assertEquals("End FX bypass", socketHistoryLabel(EndBypassFxInMessage(12)))
    }
}
