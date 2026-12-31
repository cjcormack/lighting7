package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.post
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fx.CODE_CUE_STACK_LIMIT
import uk.me.cormack.lighting7.fx.CueStackLimitException
import uk.me.cormack.lighting7.fx.cueGoLabel
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.state.State

/** A transition cannot be tried out while the show is started. */
const val CODE_RUN_UNDER_WAY = "RUN_UNDER_WAY"

/** Trying a transition out would take another cue of the stack off, and the request has not said `confirm`. */
const val CODE_WOULD_TAKE_OFF = "WOULD_TAKE_OFF"

/** *Play on the rig*: one transition tried out on stage outside the show ([uk.me.cormack.lighting7.fx.CueStackManager.playTransition]). */
internal fun Route.routeApiRestCueTransitionPlay(state: State) {
    post<CueTransitionPlayResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId, "Cannot play - not current project") { project ->
            val request = call.receive<PlayTransitionRequest>()
            val stackId = resource.parent.stackId
            val asked = DbLane.showRead { transaction(state.database) { playOf(state, DaoProject[project.id], stackId, request) } }
            when (asked) {
                is PlayAsked.Refused -> call.respond(asked.status, asked.error)
                is PlayAsked.Plays -> try {
                    state.show.cueStackManager.playTransition(state, stackId, request.entryId, asked.fromEntryId)
                    call.respond(PlayTransitionResponse(stackId, request.entryId, asked.fromEntryId))
                } catch (e: CueStackLimitException) {
                    call.respond(HttpStatusCode.Conflict, ErrorResponse(e.message!!, CODE_CUE_STACK_LIMIT))
                } catch (e: Exception) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Failed to play the transition"))
                }
            }
        }
    }
}

private sealed interface PlayAsked {
    class Plays(val fromEntryId: Int?) : PlayAsked
    class Refused(val status: HttpStatusCode, val error: ErrorResponse) : PlayAsked
}

/** Must run inside a transaction. */
private fun playOf(state: State, project: DaoProject, stackId: Int, request: PlayTransitionRequest): PlayAsked {
    val ends = transitionEndsOf(project, stackId, request.entryId, request.fromEntryId)
        ?: return PlayAsked.Refused(HttpStatusCode.NotFound, ErrorResponse("Cue stack or entry not found"))
    if (request.fromEntryId == request.entryId) {
        return PlayAsked.Refused(HttpStatusCode.BadRequest, ErrorResponse("A transition goes from one entry to another"))
    }
    if (project.activeStackId != null) {
        return PlayAsked.Refused(HttpStatusCode.Conflict, ErrorResponse("The show is running. Stop it to play a transition on the rig.", CODE_RUN_UNDER_WAY))
    }
    val manager = state.show.cueStackManager
    val live = manager.getActiveCueId(stackId)
    if (!request.confirm && live != null && live != ends.to.cueId && live != ends.from?.cueId) {
        val entry = manager.getActiveEntryId(stackId)?.let(DaoCueStackEntry::findById)
        val label = DaoCue.findById(live)?.let { cueGoLabel(entry, it) } ?: "Another cue"
        return PlayAsked.Refused(HttpStatusCode.Conflict, ErrorResponse("$label is on stage from this stack. Playing the transition takes it off.", CODE_WOULD_TAKE_OFF))
    }
    return PlayAsked.Plays(ends.from?.id?.value)
}

@Resource("/transition/play")
internal data class CueTransitionPlayResource(val parent: ProjectCueStackResource)

@Serializable
internal data class PlayTransitionRequest(
    val entryId: Int,
    /** The entry it goes from; null the one above, or none for the first. */
    val fromEntryId: Int? = null,
    /** Go ahead though another cue of the stack comes off. */
    val confirm: Boolean = false,
)

@Serializable
internal data class PlayTransitionResponse(val stackId: Int, val entryId: Int, val fromEntryId: Int?)
