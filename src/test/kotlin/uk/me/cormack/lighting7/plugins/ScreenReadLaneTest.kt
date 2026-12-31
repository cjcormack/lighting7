package uk.me.cormack.lighting7.plugins

import io.ktor.http.HttpMethod
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenReadLaneTest {
    @Test
    fun `a listed GET reads on the lane`() {
        assertTrue(isScreenRead(HttpMethod.Get, "/api/rest/projects/3/show-time"))
        assertTrue(isScreenRead(HttpMethod.Get, "/api/rest/projects/3/cue-stacks/12/timeline/rig"))
        assertTrue(isScreenRead(HttpMethod.Get, "/api/rest/projects/3/cue-stacks/12/timeline/cues"))
        assertTrue(isScreenRead(HttpMethod.Get, "/api/rest/projects/3/cue-stacks/12/transition"))
        assertTrue(isScreenRead(HttpMethod.Head, "/api/rest/groups"))
    }

    @Test
    fun `a write, or a GET not on the list, stays on the writer`() {
        assertFalse(isScreenRead(HttpMethod.Post, "/api/rest/projects/3/cue-stacks/12/timeline/edit"))
        assertFalse(isScreenRead(HttpMethod.Patch, "/api/rest/projects/3/cues/7"))
        assertFalse(isScreenRead(HttpMethod.Get, "/api/rest/projects/3/sync/restore"))
        assertFalse(isScreenRead(HttpMethod.Get, "/api/rest/projects/3/cue-stacks/12/advance"))
    }
}
