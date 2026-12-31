package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.resources.get
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.state.State

/**
 * What the reads a window draws a stack from answer now for some of its cues, in place of reading them all
 * again: the answer to the window that edited them, and what any other reads once `records.changed` has
 * named them.
 */
@Serializable
internal data class StackCuesDto(
    /** The stack's rows of the cues, as `GET …/cue-stacks` lists them. */
    val rows: List<CueStackCueEntry>,
    /** The rows of other cues whose transition starts from one of them. */
    val rowsBelow: List<CueStackCueEntry> = emptyList(),
    /** The timeline's entries of the cues; every entry where a cue's scenery moved, which tracks down the stack. */
    val entries: List<TimelineEntryDto>,
    /** The cues' rig cells. */
    val rigEntries: List<TimelineRigEntryDto>,
    /** The stack's whole Move in dark plan. */
    val moveInDark: StackMoveInDarkPlanDto,
    /** The cues the window has open, whole. */
    val cues: List<OpenCueDto> = emptyList(),
)

/** One cue as `GET …/cues/{id}` and `…/cooked` answer it, its place fields its only entry's. */
@Serializable
internal data class OpenCueDto(val cue: CueDetails, val cooked: CueCookedResponse? = null)

/** `GET /projects/{id}/cue-stacks/{sid}/timeline/cues?ids=1,2` ([StackCuesDto]); `open` names those wanted whole. */
internal fun Route.routeApiRestCueStackTimelineCues(state: State) {
    get<CueStackTimelineCuesResource> { resource ->
        val stackResource = resource.parent.parent
        withProject(state, stackResource.parent.projectId) { project ->
            val ids = idsIn(resource.ids)
            val open = idsIn(resource.open)
            if (ids == null || open == null || ids.isEmpty()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("ids and open are cue ids, comma-separated"))
                return@withProject
            }
            val exists = transaction(state.database) { DaoCueStack.findById(stackResource.stackId)?.project?.id == project.id }
            if (!exists) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
                return@withProject
            }
            call.respond(readStackCues(state, project, stackResource.stackId, ids, open, tracks = resource.scenery))
        }
    }
}

internal fun idsIn(list: String?): Set<Int>? =
    list.orEmpty().split(',').filter { it.isNotBlank() }.map { it.trim().toIntOrNull() ?: return null }.toSet()

/**
 * [cues] of a stack, [open] of them whole; [tracks] where their scenery may have moved. The reads run side
 * by side, so on the screen-read lane an answer takes about as long as its slowest one.
 */
internal suspend fun readStackCues(
    state: State,
    project: DaoProject,
    stackId: Int,
    cues: Set<Int>,
    open: Set<Int>,
    tracks: Boolean,
): StackCuesDto = coroutineScope {
    val show = state.show.takeIf { state.isCurrentProject(project) }

    // One transaction each, as the reads have: a Look's rows loaded by one cannot be read in order by the next.
    fun <T> read(block: (DaoCueStack) -> T): Deferred<T> =
        async(Dispatchers.IO) { transaction(state.database) { block(DaoCueStack[stackId]) } }
    val moveInDark = read { stackMoveInDarkPlan(state, it, rigLoaded = show != null) }
    val rows = read { stackRowsOf(state, it, cues, isCurrentProject = show != null) }
    val entries = read { cueStackTimeline(it, project, show?.fixtures, state.show.fxRegistry, only = cues.takeUnless { tracks }).entries }
    val rigEntries = read { stackRigRead(state, it, RigScope.of(project), show, only = cues).entries }
    val whole = open.intersect(cues).map { cueId -> async(Dispatchers.IO) { openCue(state, project, cueId, show) } }
    StackCuesDto(rows.await().of, rows.await().below, entries.await(), rigEntries.await(), moveInDark.await(), whole.awaitAll().filterNotNull())
}

private fun openCue(state: State, project: DaoProject, cueId: Int, show: Show?): OpenCueDto? {
    val details = transaction(state.database) {
        DaoCue.findById(cueId)?.takeIf { it.project.id == project.id }
            ?.toCueDetails(show != null, state.show.fixtures, references = state.show.paletteReferences)
    } ?: return null
    return OpenCueDto(details, if (show == null) null else cookedCue(state, project, cueId))
}

@Resource("/cues")
internal data class CueStackTimelineCuesResource(
    val parent: CueStackTimelineResource,
    val ids: String? = null,
    val open: String? = null,
    val scenery: Boolean = false,
)
