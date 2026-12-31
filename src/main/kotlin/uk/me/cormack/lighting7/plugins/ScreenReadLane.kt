package uk.me.cormack.lighting7.plugins

import io.ktor.http.HttpMethod
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import kotlinx.coroutines.withContext
import uk.me.cormack.lighting7.state.DbLane

/**
 * The screens' polled reads, put on the screen-read lane ([DbLane]) so they never hold the writer a GO
 * needs. A list rather than every GET, because a read on the lane cannot write and some GETs do: add a
 * path only after checking its handler, and what it first touches, for writes.
 */
internal val SCREEN_READ_PATHS: List<Regex> = listOf(
    "projects/\\d+/show-time",
    "projects/\\d+/cue-stacks",
    "projects/\\d+/cue-stacks/\\d+",
    "projects/\\d+/cue-stacks/\\d+/move-in-dark",
    "projects/\\d+/cue-stacks/\\d+/transition",
    "projects/\\d+/cue-stacks/\\d+/transition/frames",
    "projects/\\d+/cue-stacks/\\d+/timeline",
    "projects/\\d+/cue-stacks/\\d+/timeline/rig",
    "projects/\\d+/cue-stacks/\\d+/timeline/cues",
    "projects/\\d+/cue-stacks/\\d+/timeline/rig-columns",
    "projects/\\d+/cue-locations",
    "projects/\\d+/cues/\\d+",
    "projects/\\d+/cues/\\d+/cooked",
    "projects/\\d+/looks",
    "projects/\\d+/palettes",
    "projects/\\d+/surface-bindings",
    "projects/current",
    "groups",
).map { Regex("^/api/rest/$it/?$") }

internal fun isScreenRead(method: HttpMethod, path: String): Boolean =
    (method == HttpMethod.Get || method == HttpMethod.Head) && SCREEN_READ_PATHS.any { it.matches(path) }

// A route-scoped plugin's `onCall` cannot wrap the rest of the pipeline in a coroutine context.
@Suppress("DEPRECATION")
internal fun Route.installScreenReadLane() {
    intercept(ApplicationCallPipeline.Plugins) {
        if (!isScreenRead(call.request.httpMethod, call.request.path())) return@intercept
        withContext(DbLane.screenRead()) { proceed() }
    }
}
