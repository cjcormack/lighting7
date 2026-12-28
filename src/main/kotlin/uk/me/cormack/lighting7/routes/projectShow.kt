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
import uk.me.cormack.lighting7.fx.CODE_GO_TOO_SOON
import uk.me.cormack.lighting7.fx.GoTooSoonException
import uk.me.cormack.lighting7.fx.GoCooldown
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
            when (val outcome = performShowActivate(state, project)) {
                is ShowMoveOutcome.Moved -> call.respond(ShowActivateResponse(
                    projectId = outcome.projectId,
                    activeStackId = outcome.stackId,
                    activatedStackName = outcome.stackName,
                ))
                is ShowMoveOutcome.Refused -> call.respond(outcome.status, ErrorResponse(outcome.message, outcome.code))
            }
        }
    }

    // POST /{projectId}/show/deactivate - Deactivate the running stack.
    post<ShowDeactivateResource> { resource ->
        withCurrentProject(state, resource.parent.projectId, "Cannot deactivate - not current project") { project ->
            if (performShowStop(state, project)) {
                // Same shape as /activate, /advance and /go-to: a null `activeStackId` reports
                // the deactivated state instead of leaving the caller to infer it from a bare 200.
                call.respond(ShowActivateResponse(
                    projectId = project.id.value,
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
            when (val outcome = performShowAdvance(state, project, request.direction, request.deactivatePrevious != false, operatorGo = true)) {
                is ShowMoveOutcome.Moved -> call.respond(ShowActivateResponse(
                    projectId = outcome.projectId,
                    activeStackId = outcome.stackId,
                    activatedStackName = outcome.stackName,
                ))
                is ShowMoveOutcome.Refused -> call.respond(outcome.status, ErrorResponse(outcome.message, outcome.code))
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

/** What `POST /show/activate` and `/show/advance` did, the routes' and a surface's alike. */
internal sealed interface ShowMoveOutcome {
    /**
     * The playhead is on [stackId], or on none when an already-active show's stack has vanished. [fired]
     * is the GO an advance took there.
     */
    data class Moved(
        val projectId: Int,
        val stackId: Int?,
        val stackName: String?,
        val alreadyActive: Boolean = false,
        val fired: CueStackManager.ActivateResult? = null,
    ) : ShowMoveOutcome

    /** [cause] is the GO's own failure, when the move got as far as the GO. */
    data class Refused(
        val status: HttpStatusCode,
        val message: String,
        val code: String? = null,
        val cause: Exception? = null,
    ) : ShowMoveOutcome
}

/**
 * Start the show at the first stack in the running order. A show already running is left as it is:
 * a repeat must not reset the running stack to its first cue.
 */
internal fun performShowActivate(state: State, project: DaoProject): ShowMoveOutcome {
    val result = try {
        transaction(state.database) {
            // Read afresh: a surface's project is the project manager's, loaded in an earlier transaction.
            val current = DaoProject.findById(project.id) ?: throw IllegalArgumentException("Project not found")
            val currentStackId = current.activeStackId
            if (currentStackId != null) {
                val currentStack = DaoCueStack.findById(currentStackId)
                return@transaction ShowMoveOutcome.Moved(current.id.value, currentStack?.id?.value, currentStack?.name ?: "", alreadyActive = true)
            }
            val firstStack = current.orderedStacks().firstOrNull() ?: throw IllegalArgumentException("Show has no stacks to activate")
            current.activeStackId = firstStack.id.value
            ShowMoveOutcome.Moved(current.id.value, firstStack.id.value, firstStack.name)
        }
    } catch (e: Exception) {
        return ShowMoveOutcome.Refused(HttpStatusCode.BadRequest, e.message ?: "Failed to activate")
    }
    if (!result.alreadyActive && result.stackId != null) {
        // Before the GO, so the run is open when the recorder reads it.
        state.show.showRunRecorder.showStarted()
        try {
            state.show.cueStackManager.activateAtFirstCue(state, result.stackId)
        } catch (e: Exception) {
            return ShowMoveOutcome.Refused(HttpStatusCode.BadRequest, e.message ?: "Failed to activate")
        }
        state.show.cueStackManager.goCooldown.landed(result.stackId)
        state.show.fixtures.showChanged(result.projectId, result.stackId, result.stackName)
    }
    return result
}

/** Stop the show: its playhead's stack, and any it left held. False when the show was not running. */
internal fun performShowStop(state: State, project: DaoProject): Boolean {
    state.showOn.stopPressed()
    val playhead = transaction(state.database) {
        val current = DaoProject.findById(project.id) ?: return@transaction null
        current.activeStackId.also { current.activeStackId = null }
    }
    // The stacks the playhead left stop with it, and with no playhead still answer to Stop.
    val manager = state.show.cueStackManager
    if (playhead == null && manager.heldUntilPlayheadGo().isEmpty()) return false
    playhead?.let {
        manager.stopStack(state, it)
        state.show.showRunRecorder.showStopped()
    }
    manager.stopHeldUntilPlayheadGo(state)
    state.show.fixtures.showChanged(project.id.value, null, null)
    return true
}

/**
 * Move the playhead one stack [direction] (`FORWARD` or `BACKWARD`) in the running order and GO
 * its first cue. With [deactivatePrevious], the stack left is held on stage until that GO lands.
 * A refused GO lets the held stack go and leaves the playhead moved, or, with [keepOnRefusal], puts
 * the playhead back and leaves the stack left as it was.
 *
 * An [operatorGo] FORWARD is a press of GO on the playhead's stack, so it is refused, moving
 * nothing, inside [CueStackManager.goCooldown]'s window of that stack's last GO. Once it has moved
 * the playhead the press counts, even if the next stack refuses its GO.
 */
internal fun performShowAdvance(
    state: State,
    project: DaoProject,
    direction: String,
    deactivatePrevious: Boolean,
    keepOnRefusal: Boolean = false,
    operatorGo: Boolean = false,
): ShowMoveOutcome {
    val cooldown = state.show.cueStackManager.goCooldown
    val pressing = operatorGo && direction.equals("FORWARD", ignoreCase = true)
    var admission: GoCooldown.Admission? = null
    var admitted = false
    val result = try {
        transaction(state.database) {
            val current = DaoProject.findById(project.id) ?: throw IllegalStateException("Project not found")
            val currentStackId = current.activeStackId ?: throw IllegalStateException("Show has no active stack")
            val stacks = current.orderedStacks()
            if (stacks.isEmpty()) throw IllegalArgumentException("Show has no stacks")
            val currentIndex = stacks.indexOfFirst { it.id.value == currentStackId }
            if (currentIndex == -1) throw IllegalStateException("Active stack is not in the show")
            val nextIndex = when (direction.uppercase()) {
                "FORWARD" -> currentIndex + 1
                "BACKWARD" -> currentIndex - 1
                else -> throw IllegalArgumentException("Invalid direction: $direction")
            }
            if (nextIndex !in stacks.indices) throw IllegalArgumentException("Cannot advance $direction — at boundary")
            if (pressing && !admitted) {
                admission = cooldown.admit(currentStackId)
                admitted = true
            }
            val nextStack = stacks[nextIndex]
            current.activeStackId = nextStack.id.value
            ShowAdvanceData(current.id.value, nextStack.id.value, nextStack.name, if (deactivatePrevious) currentStackId else null, currentStackId)
        }
    } catch (e: GoTooSoonException) {
        return ShowMoveOutcome.Refused(HttpStatusCode.Conflict, e.message!!, CODE_GO_TOO_SOON)
    } catch (e: Exception) {
        cooldown.rollback(admission)
        return ShowMoveOutcome.Refused(HttpStatusCode.BadRequest, e.message ?: "Failed to advance")
    }

    // A live stack the playhead leaves is held until the GO below; a stopped one still releasing
    // finishes, and a stopped, settled one goes now.
    val manager = state.show.cueStackManager
    val previous = result.previousCueStackId
    if (previous != null && !manager.isStackActive(previous) && !manager.isReleasing(previous)) {
        manager.deactivateStack(previous, state)
    }
    val held = manager.holdUntilPlayheadGo(previous, result.cueStackId)
    var fired: CueStackManager.ActivateResult? = null
    val failure = try {
        fired = manager.activateAtFirstCue(state, result.cueStackId)
        null
    } catch (e: Exception) {
        if (keepOnRefusal) {
            transaction(state.database) {
                DaoProject.findById(result.projectId)?.takeIf { it.activeStackId == result.cueStackId }?.activeStackId = result.fromStackId
            }
            manager.holdUntilPlayheadGo(null, result.fromStackId)
        } else {
            held?.let { manager.deactivateHeld(it, state) }
        }
        e
    }
    if (failure == null) cooldown.landed(result.cueStackId) else if (keepOnRefusal) cooldown.rollback(admission)
    // The playhead moved whatever the GO did: every session reads it.
    if (failure == null || !keepOnRefusal) state.show.fixtures.showChanged(result.projectId, result.cueStackId, result.cueStackName)
    return when (failure) {
        null -> ShowMoveOutcome.Moved(result.projectId, result.cueStackId, result.cueStackName, fired = fired)
        is CueStackLimitException -> ShowMoveOutcome.Refused(HttpStatusCode.Conflict, failure.message!!, CODE_CUE_STACK_LIMIT, failure)
        else -> ShowMoveOutcome.Refused(HttpStatusCode.BadRequest, failure.message ?: "Failed to advance", cause = failure)
    }
}

/**
 * *After the last cue: Continue* ([CueStackManager.continueToNextStack]): the playhead's stack
 * [fromStackId] has gone past its last cue, so the playhead crosses into the next stack in the running
 * order as the boundary GO does, holding [fromStackId] on stage until that stack's first cue lands.
 * Null, moving nothing, when [fromStackId] is no longer the playhead's or is the last in the running order.
 * A GO the next stack refuses moves nothing and is thrown: [CueStackLimitException], or the GO's own.
 */
internal fun performShowContinue(state: State, project: DaoProject, fromStackId: Int): CueStackManager.ActivateResult? {
    val hasNext = transaction(state.database) {
        val current = DaoProject.findById(project.id) ?: return@transaction false
        if (current.activeStackId != fromStackId) return@transaction false
        val stacks = current.orderedStacks()
        val i = stacks.indexOfFirst { it.id.value == fromStackId }
        i >= 0 && i + 1 < stacks.size
    }
    if (!hasNext) return null
    return when (val outcome = performShowAdvance(state, project, "FORWARD", deactivatePrevious = true, keepOnRefusal = true)) {
        is ShowMoveOutcome.Moved -> outcome.fired
        is ShowMoveOutcome.Refused -> throw outcome.cause ?: IllegalStateException(outcome.message)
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
    if (previous == null) state.show.showRunRecorder.showStarted()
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
    val fromStackId: Int,
)

// ─── Entity helpers ────────────────────────────────────────────────────

/** This project's running order: its stacks, less separators and busk stacks, in show order. */
internal fun DaoProject.orderedStacks(): List<DaoCueStack> =
    cueStacks.filter { it.type == CueStackType.STACK.name && it.inRunningOrder }.sortedBy { it.sortOrder }
