package uk.me.cormack.lighting7.routes

import io.ktor.http.*
import io.ktor.resources.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.resources.*
import io.ktor.server.resources.post
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fx.CODE_CUE_STACK_LIMIT
import uk.me.cormack.lighting7.fx.CueStackLimitException
import uk.me.cormack.lighting7.fx.CueStackManager
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.state.State

/**
 * The "show" is now just the project's ordered list of cue stacks (see [DaoCueStacks]); the content
 * and order of that list live under `/{projectId}/cue-stacks`. These endpoints are the thin
 * *playhead* over it: which stack is currently live ([DaoProject.activeStackId]) and how to
 * step/jump between the stacks in the **running order** — `STACK` rows with `inRunningOrder` on;
 * separators and busk stacks are skipped (busk-stack plan D2).
 */
internal fun Route.routeApiRestProjectShow(state: State) {
    // GET /{projectId}/show - Current playhead state.
    get<ProjectShowResource> { resource ->
        withProject(state, resource.projectId) { project ->
            val isCurrentProject = state.isCurrentProject(project)
            val details = transaction(state.database) {
                ShowDetails(
                    projectId = project.id.value,
                    activeStackId = project.activeStackId,
                    canEdit = isCurrentProject,
                )
            }
            call.respond(details)
        }
    }

    // POST /{projectId}/show/activate - Activate the first runnable stack in order.
    post<ShowActivateResource> { resource ->
        withCurrentProject(state, resource.parent.projectId, "Cannot activate - not current project") { project ->
            try {
                val result = transaction(state.database) {
                    // If already active, short-circuit — a repeat /activate must not reset the running
                    // cue stack to its first cue, which would disrupt a live show.
                    val currentStackId = project.activeStackId
                    if (currentStackId != null) {
                        val currentStack = DaoCueStack.findById(currentStackId)
                        return@transaction ActivateShowResult(
                            projectId = project.id.value,
                            activatedStackId = currentStack?.id?.value,
                            activatedStackName = currentStack?.name ?: "",
                            alreadyActive = true,
                        )
                    }

                    val firstStack = project.orderedStacks().firstOrNull()
                        ?: throw IllegalArgumentException("Show has no stacks to activate")

                    project.activeStackId = firstStack.id.value

                    ActivateShowResult(
                        projectId = project.id.value,
                        activatedStackId = firstStack.id.value,
                        activatedStackName = firstStack.name,
                        alreadyActive = false,
                    )
                }

                if (!result.alreadyActive && result.activatedStackId != null) {
                    state.show.cueStackManager.activateAtFirstCue(state, result.activatedStackId)
                    state.show.fixtures.showChanged(
                        result.projectId, result.activatedStackId, result.activatedStackName,
                    )
                }

                call.respond(ShowActivateResponse(
                    projectId = result.projectId,
                    activeStackId = result.activatedStackId,
                    activatedStackName = result.activatedStackName,
                ))
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Failed to activate"))
            }
        }
    }

    // POST /{projectId}/show/deactivate - Deactivate the running stack.
    post<ShowDeactivateResource> { resource ->
        withCurrentProject(state, resource.parent.projectId, "Cannot deactivate - not current project") { project ->
            val playhead = transaction(state.database) {
                project.activeStackId.also { project.activeStackId = null }
            }

            // The stacks the playhead left stop with it, and with no playhead still answer to Stop.
            val manager = state.show.cueStackManager
            if (playhead != null || manager.heldUntilPlayheadGo().isNotEmpty()) {
                val projectId = project.id.value
                playhead?.let { manager.stopStack(state, it) }
                manager.stopHeldUntilPlayheadGo(state)
                state.show.fixtures.showChanged(projectId, null, null)
                // Same shape as /activate, /advance and /go-to: a null `activeStackId` reports
                // the deactivated state instead of leaving the caller to infer it from a bare 200.
                call.respond(ShowActivateResponse(
                    projectId = projectId,
                    activeStackId = null,
                    activatedStackName = null,
                ))
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Show not active"))
            }
        }
    }

    // POST /{projectId}/show/advance - Advance to next/prev runnable stack (skips separators).
    post<ShowAdvanceResource> { resource ->
        withCurrentProject(state, resource.parent.projectId, "Cannot advance - not current project") { project ->
            val request = call.receive<AdvanceShowRequest>()

            try {
                val result = transaction(state.database) {
                    val currentStackId = project.activeStackId
                        ?: throw IllegalStateException("Show has no active stack")

                    val stacks = project.orderedStacks()
                    if (stacks.isEmpty()) throw IllegalArgumentException("Show has no stacks")

                    val currentIndex = stacks.indexOfFirst { it.id.value == currentStackId }
                    if (currentIndex == -1) throw IllegalStateException("Active stack is not in the show")

                    val nextIndex = when (request.direction.uppercase()) {
                        "FORWARD" -> currentIndex + 1
                        "BACKWARD" -> currentIndex - 1
                        else -> throw IllegalArgumentException("Invalid direction: ${request.direction}")
                    }

                    if (nextIndex !in stacks.indices) {
                        throw IllegalArgumentException("Cannot advance ${request.direction} — at boundary")
                    }

                    val nextStack = stacks[nextIndex]
                    val previousCueStackId = if (request.deactivatePrevious != false) currentStackId else null

                    project.activeStackId = nextStack.id.value

                    ShowAdvanceData(
                        projectId = project.id.value,
                        cueStackId = nextStack.id.value,
                        cueStackName = nextStack.name,
                        previousCueStackId = previousCueStackId,
                    )
                }

                // A live stack the playhead leaves is held until the GO below; a stopped one still releasing
                // finishes, and a stopped, settled one goes now.
                val manager = state.show.cueStackManager
                val previous = result.previousCueStackId
                if (previous != null && !manager.isStackActive(previous) && !manager.isReleasing(previous)) {
                    manager.deactivateStack(previous, state)
                }
                val held = manager.holdUntilPlayheadGo(previous, result.cueStackId)
                val failure = try {
                    manager.activateAtFirstCue(state, result.cueStackId)
                    null
                } catch (e: Exception) {
                    held?.let { manager.deactivateHeld(it, state) }
                    e
                }
                // The playhead moved whatever the GO did: every session reads it.
                state.show.fixtures.showChanged(result.projectId, result.cueStackId, result.cueStackName)
                when (failure) {
                    null -> call.respond(ShowActivateResponse(
                        projectId = result.projectId,
                        activeStackId = result.cueStackId,
                        activatedStackName = result.cueStackName,
                    ))
                    is CueStackLimitException ->
                        call.respond(HttpStatusCode.Conflict, ErrorResponse(failure.message!!, CODE_CUE_STACK_LIMIT))
                    else -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(failure.message ?: "Failed to advance"))
                }
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Failed to advance"))
            }
        }
    }

    // POST /{projectId}/show/go-to - Move the playhead to a stack, firing or standing by on a cue.
    post<ShowGoToResource> { resource ->
        withCurrentProject(state, resource.parent.projectId, "Cannot go-to - not current project") { project ->
            val request = call.receive<GoToStackRequest>()
            when (val outcome = performShowGoTo(state, project, request.stackId, request.entryId, request.mode)) {
                is ShowGoToOutcome.Moved -> call.respond(ShowActivateResponse(
                    projectId = outcome.projectId,
                    activeStackId = outcome.stackId,
                    activatedStackName = outcome.stackName,
                ))
                is ShowGoToOutcome.Refused -> call.respond(outcome.status, ErrorResponse(outcome.message, outcome.code))
            }
        }
    }
}

/** What `POST /show/go-to` does, the route's and MCP's `go_cue_stack` alike. */
internal sealed interface ShowGoToOutcome {
    /**
     * The playhead is on [stackId]; under `FIRE` [fired] is the GO it took. [held] is the live stack
     * it left, kept on stage until the playhead's GO (under `FIRE`, already let go).
     */
    data class Moved(
        val projectId: Int,
        val stackId: Int,
        val stackName: String,
        val fired: CueStackManager.ActivateResult? = null,
        val held: Int? = null,
    ) : ShowGoToOutcome

    data class Refused(val status: HttpStatusCode, val message: String, val code: String? = null) : ShowGoToOutcome
}

/**
 * Move the playhead to [stackId]. `FIRE` GOes there at once, on [entryId] when named,
 * else at the armed standby or the first cue. `STANDBY` fires nothing: [entryId], when named, is armed
 * for the next GO. Either way the stack the playhead left keeps its output until an operator's GO
 * on the playhead's stack, which lets it go as the new cue comes in
 * ([CueStackManager.holdUntilPlayheadGo]) — so a `FIRE` never darkens the stage between the two.
 */
internal fun performShowGoTo(
    state: State,
    project: DaoProject,
    stackId: Int,
    entryId: Int?,
    mode: GoToMode,
): ShowGoToOutcome {
    var refusal: ShowGoToOutcome.Refused? = null
    fun refuse(status: HttpStatusCode, message: String, code: String? = null): Nothing? {
        refusal = ShowGoToOutcome.Refused(status, message, code)
        return null
    }
    val (previous, moved) = transaction(state.database) {
        val stack = DaoCueStack.findById(stackId)
            ?: return@transaction refuse(HttpStatusCode.BadRequest, "Stack not found")
        if (stack.project.id != project.id) return@transaction refuse(HttpStatusCode.BadRequest, "Stack not in this project")
        if (stack.type == CueStackType.SEPARATOR.name) return@transaction refuse(HttpStatusCode.BadRequest, "Cannot go-to a separator")
        if (!stack.inRunningOrder) {
            return@transaction refuse(
                HttpStatusCode.Conflict,
                "A busk stack is not in the running order: start it from its own GO",
                CODE_CUE_STACK_NOT_IN_SHOW,
            )
        }
        if (entryId != null) {
            val entry = DaoCueStackEntry.findById(entryId)?.takeIf { it.stackId == stackId }
                ?: return@transaction refuse(HttpStatusCode.NotFound, "Entry $entryId is not in stack $stackId", CODE_CUE_NOT_IN_STACK)
            if (entry.cueId == null) {
                return@transaction refuse(HttpStatusCode.BadRequest, "Entry $entryId is a marker, which cannot be gone to")
            }
        }
        // Read afresh: MCP's project is the project manager's, loaded in an earlier transaction.
        val current = DaoProject.findById(project.id) ?: return@transaction refuse(HttpStatusCode.NotFound, "Project not found")
        val previous = current.activeStackId
        current.activeStackId = stackId
        previous to ShowGoToOutcome.Moved(current.id.value, stackId, stack.name)
    } ?: return refusal!!

    val manager = state.show.cueStackManager
    val landed = moved.copy(held = manager.holdUntilPlayheadGo(previous, stackId))
    val outcome = try {
        when (mode) {
            GoToMode.STANDBY -> {
                if (entryId != null) {
                    manager.runState.setStandby(state, stackId, entryId)
                } else if (!manager.isStackActive(stackId) && manager.runState.isReleasedAtEnd(stackId)) {
                    // A stack that released at its end has nothing on deck; made live, its GO starts it.
                    manager.runState.clearReleasedAtEnd(stackId)
                    manager.runState.publishRunState(state, stackId)
                }
                landed
            }
            GoToMode.FIRE -> landed.copy(
                fired = if (entryId != null) {
                    manager.activateEntry(state, stackId, entryId)
                } else {
                    manager.activateAtFirstCue(state, stackId)
                },
            )
        }
    } catch (e: CueStackLimitException) {
        ShowGoToOutcome.Refused(HttpStatusCode.Conflict, e.message!!, CODE_CUE_STACK_LIMIT)
    } catch (e: Exception) {
        ShowGoToOutcome.Refused(HttpStatusCode.BadRequest, e.message ?: "Failed to go to stack")
    }
    // The playhead moved whatever the GO did: every session reads it.
    state.show.fixtures.showChanged(landed.projectId, stackId, landed.stackName)
    return outcome
}

// ─── Resource classes ──────────────────────────────────────────────────

@Resource("/{projectId}/show")
data class ProjectShowResource(val projectId: String)

@Resource("/activate")
data class ShowActivateResource(val parent: ProjectShowResource)

@Resource("/deactivate")
data class ShowDeactivateResource(val parent: ProjectShowResource)

@Resource("/advance")
data class ShowAdvanceResource(val parent: ProjectShowResource)

@Resource("/go-to")
data class ShowGoToResource(val parent: ProjectShowResource)

// ─── DTOs ──────────────────────────────────────────────────────────────

@Serializable
data class ShowDetails(
    val projectId: Int,
    val activeStackId: Int?,
    val canEdit: Boolean,
)

@Serializable
data class AdvanceShowRequest(
    val direction: String,
    val deactivatePrevious: Boolean? = true,
)

/**
 * Move the playhead to [stackId]: `FIRE` GOes there, on [entryId] when named and
 * otherwise at the armed standby or the first cue; `STANDBY` arms [entryId], when named, and fires
 * nothing. See [performShowGoTo].
 */
@Serializable
data class GoToStackRequest(
    val stackId: Int,
    val entryId: Int? = null,
    val mode: GoToMode = GoToMode.FIRE,
)

@Serializable
enum class GoToMode { FIRE, STANDBY }

@Serializable
data class ShowActivateResponse(
    val projectId: Int,
    val activeStackId: Int?,
    val activatedStackName: String?,
)

// ─── Internal data classes ────────────────────────────────────────────

private data class ShowAdvanceData(
    val projectId: Int,
    val cueStackId: Int,
    val cueStackName: String,
    val previousCueStackId: Int?,
)

private data class ActivateShowResult(
    val projectId: Int,
    // Null only on the already-active short-circuit when the running stack has somehow vanished.
    val activatedStackId: Int?,
    val activatedStackName: String,
    // True when the show was already active — the handler skips side effects to avoid resetting the running stack.
    val alreadyActive: Boolean,
)

// ─── Entity helpers ────────────────────────────────────────────────────

/** This project's running order: its stacks, less separators and busk stacks, in show order. */
private fun DaoProject.orderedStacks(): List<DaoCueStack> =
    cueStacks.filter { it.type == CueStackType.STACK.name && it.inRunningOrder }.sortedBy { it.sortOrder }
