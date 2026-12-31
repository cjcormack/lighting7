package uk.me.cormack.lighting7.routes

import io.ktor.http.*
import io.ktor.resources.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.resources.*
import io.ktor.server.resources.post
import io.ktor.server.resources.put
import io.ktor.server.resources.patch
import io.ktor.server.resources.delete
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IdTable
import org.jetbrains.exposed.v1.dao.with
import uk.me.cormack.lighting7.fx.CueStackManager
import uk.me.cormack.lighting7.fx.CueEntryRef
import uk.me.cormack.lighting7.fx.TransitionPlan
import uk.me.cormack.lighting7.fx.entryAbove
import uk.me.cormack.lighting7.fx.stackEntryPositions
import uk.me.cormack.lighting7.fx.stackTransitions
import uk.me.cormack.lighting7.fx.StackEntryPositions
import uk.me.cormack.lighting7.fx.CueStackLimitException
import uk.me.cormack.lighting7.fx.CODE_CUE_STACK_LIMIT
import uk.me.cormack.lighting7.fx.CODE_GO_TOO_SOON
import uk.me.cormack.lighting7.fx.GoTooSoonException
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.state.State

internal fun Route.routeApiRestProjectCueStacks(state: State) {
    routeApiRestCueStackTimeline(state)
    routeApiRestCueStackTimelineCues(state)
    routeApiRestCueStackTimelineEdit(state)
    routeApiRestCueStackTimelineRig(state)
    routeApiRestCueStackMoveInDark(state)
    routeApiRestCueStackTransition(state)
    routeApiRestCueTransitionFrames(state)
    routeApiRestCueTransitionPlay(state)

    // GET /{projectId}/cue-stacks - List stacks + separators in show order, with cues + active cue info
    get<ProjectCueStacksResource> { resource ->
        withProject(state, resource.projectId) { project ->
            val isCurrentProject = state.isCurrentProject(project)
            val stacks = transaction(state.database) {
                val listed = DaoCueStack.find { DaoCueStacks.project eq project.id }
                    .orderBy(DaoCueStacks.sortOrder to SortOrder.ASC, DaoCueStacks.name to SortOrder.ASC)
                    .toList()
                cueStackDetailsOf(listed, isCurrentProject, state)
            }
            call.respond(stacks)
        }
    }

    // POST /{projectId}/cue-stacks - Create a stack or a separator (type=SEPARATOR), appended to order
    post<ProjectCueStacksResource> { resource ->
        withCurrentProject(
            state,
            resource.projectId,
            { p -> "Cannot create cue stacks in project '${p.name}' - only the current project can be modified" },
        ) { project ->
            val input = call.receive<NewCueStack>()
            val moveInDark = input.moveInDark?.resolve(MoveInDarkSettings.NEW_STACK)?.getOrElse {
                return@withCurrentProject call.respondMoveInDarkInvalid(it)
            } ?: MoveInDarkSettings.NEW_STACK
            val runSettings = if (input.type == CueStackType.SEPARATOR.name) {
                CueStackRunSettings()
            } else {
                CueStackRunSettings.resolve(null, input.loop, input.inRunningOrder, input.releaseAtEnd, input.releaseTimeMs, input.overShow, input.continueAtEnd)
                    .getOrElse { return@withCurrentProject call.respondCueStackInvalid(it) }
            }
            val details = transaction(state.database) {
                val stackType = input.type ?: CueStackType.STACK.name
                val resolvedName = if (stackType == CueStackType.SEPARATOR.name) {
                    (input.label ?: input.name).ifBlank { "Separator" }
                } else {
                    input.name
                }
                val nextSort = input.sortOrder ?: ((project.cueStacks.maxOfOrNull { it.sortOrder } ?: -1) + 1)
                val stack = DaoCueStack.new {
                    name = resolvedName
                    this.project = project
                    type = stackType
                    label = input.label
                    sortOrder = nextSort
                    if (stackType != CueStackType.SEPARATOR.name) {
                        moveInDarkSettings = moveInDark
                        this.runSettings = runSettings
                    } else {
                        loop = input.loop
                    }
                }
                stack.toCueStackDetails(isCurrentProject = true, state)
            }
            state.show.fixtures.cueStackListChanged()
            call.respondShowEdit(state, project, details, listOf(details.id), status = HttpStatusCode.Created)
        }
    }

    // POST /{projectId}/cue-stacks/reorder - Reorder the project's stacks + separators (show order)
    post<ProjectStacksReorderResource> { resource ->
        withCurrentProject(state, resource.parent.projectId) { project ->
            val request = call.receive<ReorderStacksRequest>()
            transaction(state.database) {
                for ((index, stackId) in request.stackIds.withIndex()) {
                    val stack = DaoCueStack.findById(stackId) ?: continue
                    if (stack.project.id == project.id) {
                        stack.sortOrder = index
                    }
                }
            }
            state.show.fixtures.cueStackListChanged()
            call.respondShowEdit<Unit>(state, project, null, emptyList())
        }
    }

    // GET /{projectId}/cue-stacks/{stackId} - Get stack details
    get<ProjectCueStackResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val isCurrentProject = state.isCurrentProject(project)
            val details = transaction(state.database) {
                val stack = DaoCueStack.findById(resource.stackId) ?: return@transaction null
                if (stack.project.id != project.id) return@transaction null
                stack.toCueStackDetails(isCurrentProject, state)
            }

            if (details != null) {
                call.respond(details)
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
            }
        }
    }

    // PUT /{projectId}/cue-stacks/{stackId} - Update stack settings
    put<ProjectCueStackResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.projectId,
            { p -> "Cannot modify cue stacks in project '${p.name}' - only the current project can be modified" },
        ) { project ->
            val input = call.receive<NewCueStack>()
            val manager = state.show.cueStackManager
            // Set when the write moves the stack between the show's band and the busk band (D5).
            var bandNow: Boolean? = null
            // Pages whose stack pads the write renamed or took off, announced once it commits.
            var padPages: Set<Int> = emptySet()
            val details = transaction(state.database) {
                val stack = DaoCueStack.findById(resource.stackId) ?: return@transaction null
                if (stack.project.id != project.id) return@transaction null

                if (stack.type == CueStackType.SEPARATOR.name) {
                    // A separator only carries a display label; keep `name` in sync so the NOT NULL
                    // column stays populated and list ordering by name is stable.
                    val newLabel = (input.label ?: input.name)
                    stack.label = newLabel
                    if (newLabel.isNotBlank()) stack.name = newLabel
                } else {
                    val moveInDark = input.moveInDark?.resolve(stack.moveInDarkSettings)?.getOrElse {
                        return@transaction Result.failure<CueStackDetails>(MoveInDarkInvalid(it))
                    }
                    val stored = stack.runSettings
                    val runSettings = CueStackRunSettings.resolve(stored, input.loop, input.inRunningOrder, input.releaseAtEnd, input.releaseTimeMs, input.overShow, input.continueAtEnd)
                        .getOrElse { return@transaction Result.failure(it) }
                    if (stored.inRunningOrder && !runSettings.inRunningOrder && project.activeStackId == stack.id.value) {
                        return@transaction Result.failure(StackIsPlayhead(stack.name))
                    }
                    // Back into the running order with pads (D11): asked first, `?force=true` takes them off.
                    if (!stored.inRunningOrder && runSettings.inRunningOrder) {
                        val onPages = buskPageNamesHoldingStack(stack.id.value)
                        if (onPages.isNotEmpty()) {
                            if (!resource.force) return@transaction Result.failure(StackOnPads(stack.name, onPages))
                            padPages = deleteBuskPadsReferencing(cueStackId = stack.id.value)
                        }
                    }
                    if (stack.name != input.name) padPages = padPages + buskPageIdsHoldingStack(stack.id.value)
                    stack.name = input.name
                    stack.runSettings = runSettings
                    if (stored.inRunningOrder != runSettings.inRunningOrder) bandNow = runSettings.inRunningOrder
                    if (moveInDark != null) stack.moveInDarkSettings = moveInDark
                }

                Result.success(stack.toCueStackDetails(isCurrentProject = true, state))
            }?.getOrElse {
                return@withCurrentProject when (it) {
                    is MoveInDarkInvalid -> call.respondMoveInDarkInvalid(it.cause ?: it)
                    is StackIsPlayhead -> call.respond(HttpStatusCode.Conflict, ErrorResponse(it.message!!, CODE_CUE_STACK_IS_PLAYHEAD))
                    is StackOnPads -> call.respond(HttpStatusCode.Conflict, CueStackOnPadsResponse(it.message!!, pages = it.pages))
                    else -> call.respondCueStackInvalid(it)
                }
            }

            if (details != null) {
                bandNow?.let { manager.onBandChanged(resource.stackId, it) }
                // Looping and Release decide what follows the last entry.
                if (manager.isStackActive(resource.stackId)) manager.runState.publishRunState(state, resource.stackId)
                state.show.moveInDark.onStackSettingsChanged(resource.stackId)
                state.show.fixtures.cueStackListChanged()
                if (padPages.isNotEmpty()) state.show.fixtures.buskLayoutChanged(padPages.toList())
                call.respondShowEdit(state, project, details, listOf(resource.stackId))
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
            }
        }
    }

    // DELETE /{projectId}/cue-stacks/{stackId} - Delete a stack or separator. Its cues stay, loose if
    // it was their last stack; ?deleteLooseCues=true deletes those with everything that names them
    // (cue model plan D17).
    delete<ProjectCueStackResource> { resource ->
        withCurrentProject(
            state,
            resource.parent.projectId,
            { p -> "Cannot delete cue stacks in project '${p.name}' - only the current project can be modified" },
        ) { project ->
            val result = transaction(state.database) {
                val stack = DaoCueStack.findById(resource.stackId) ?: return@transaction null
                if (stack.project.id != project.id) return@transaction null
                deleteCueStackRows(state, project, stack, deleteLooseCues = resource.deleteLooseCues)
            }

            if (result != null) {
                announceCueStacksDeleted(state, result)
                call.respondShowEdit(state, project, DeleteCueStackResponse(result.looseCueIds, result.deletion.cueIds.sorted()), emptyList())
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/reorder - Reorder the stack's entries
    post<CueStackReorderResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId) { project ->
            val request = call.receive<ReorderCuesRequest>()
            val priorities = transaction(state.database) {
                val stack = DaoCueStack.findById(resource.parent.stackId)
                    ?.takeIf { it.project.id == project.id }
                    ?: return@transaction null
                val current = entriesOf(stack)
                val byId = current.associateBy { it.id.value }
                // The named entries in the order given, then any the request left out where they
                // were — an entry of another stack, or an unknown id, is ignored.
                val named = request.entryIds.distinct().mapNotNull { byId[it] }
                val namedIds = named.mapTo(HashSet()) { it.id.value }
                writeEntryOrder(named + current.filter { it.id.value !in namedIds })
                // Auto numbers are derived from position, so the moved entries take new ones.
                renumberAutoEntries(stack)
                stackEntryPositions(stack)
            }
            if (priorities != null) announceEntriesPlaced(state, resource.parent.stackId, priorities)
            call.respondShowEdit<Unit>(state, project, null, listOf(resource.parent.stackId))
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/add-cue - Add a cue to this stack: a new entry, so a cue
    // already in another stack (or this one) is shared, never moved (cue model plan D1, D7)
    post<CueStackAddCueResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId) { project ->
            val request = call.receive<AddCueToStackRequest>()
            val manager = state.show.cueStackManager
            var refusal: EntryNumberRefusal? = null
            val result = transaction(state.database) {
                val stack = DaoCueStack.findById(resource.parent.stackId)
                    ?.takeIf { it.project.id == project.id }
                    ?: return@transaction Triple("Stack not found", null, null)
                if (stack.type == CueStackType.SEPARATOR.name) return@transaction Triple("Cannot add cues to a separator", null, null)
                val cue = DaoCue.findById(request.cueId) ?: return@transaction Triple("Cue not found", null, null)
                if (cue.project.id != project.id) return@transaction Triple("Cue does not belong to project", null, null)
                // `sortOrder` is a position in the stack's list, as it always read in practice.
                val placement = request.placement
                    ?: if (request.insertByNumber) CueNumberPlacement.BY_NUMBER else CueNumberPlacement.HERE
                if (placement == CueNumberPlacement.BY_NUMBER && request.cueNumber.isNullOrBlank()) {
                    return@transaction Triple("Placing a cue by its number needs a cueNumber", null, null)
                }
                val (number, insertAt) = when (val plan = planNewEntryNumber(stack, request.cueNumber, request.sortOrder, placement)) {
                    is NewEntryNumberPlan.Refused -> { refusal = plan.refusal; return@transaction Triple(plan.refusal.message, null, null) }
                    is NewEntryNumberPlan.Place -> plan.number to plan.position
                }

                placeCueInStack(stack, cue, cueNumber = number, position = insertAt)
                Triple(
                    null,
                    stack.toCueStackDetails(isCurrentProject = true, state),
                    stackEntryPositions(stack),
                )
            }

            val (error, details, priorities) = result
            if (refusal != null) {
                call.respondNumberRefusal(refusal)
            } else if (error != null) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(error))
            } else {
                announceEntriesPlaced(state, resource.parent.stackId, priorities ?: emptyMap())
                call.respondShowEdit(state, project, details!!, listOf(resource.parent.stackId))
            }
        }
    }

    // DELETE /{projectId}/cue-stacks/{stackId}/entries/{entryId} - Remove an entry from the stack.
    // Never deletes its cue, which is loose once its last entry goes; removing the live entry leaves
    // the stage alone until the stack's next GO (cue model plan §3.6, D16).
    delete<CueStackEntryResource> { resource ->
        withCurrentProject(state, resource.parent.parent.parent.projectId) { project ->
            val removal = transaction(state.database) {
                val entry = stackEntry(project, resource.parent.parent.stackId, resource.entryId) ?: return@transaction null
                removeEntries(state, project, listOf(entry))
            }
            if (removal == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Entry not found"))
            } else {
                announceEntriesRemoved(state, removal, resource.parent.parent.stackId)
                call.respondShowEdit<Unit>(state, project, null, listOf(resource.parent.parent.stackId), status = HttpStatusCode.NoContent)
            }
        }
    }

    // PATCH /{projectId}/cue-stacks/{stackId}/entries/{entryId} - An entry's number and follow (cue
    // model plan D2): its place, not its cue's content, so a shared cue numbers itself per stack.
    // Only the fields present are written.
    patch<CueStackEntryResource> { resource ->
        withCurrentProject(state, resource.parent.parent.parent.projectId) { project ->
            val body = call.receive<JsonObject>()
            val stackId = resource.parent.parent.stackId
            var refusal: EntryNumberRefusal? = null
            // The new priorities when the number moved the entry, read in the write's own transaction.
            var movedPriorities: StackEntryPositions? = null
            val result = transaction(state.database) {
                val entry = stackEntry(project, stackId, resource.entryId)
                    ?.takeIf { !it.isMarker }
                    ?: return@transaction null to "Entry not found"
                // Every field is read before any is written: a refusal is a normal return, which commits.
                val autoAdvance = if ("autoAdvance" in body) {
                    (body["autoAdvance"] as? JsonPrimitive)?.booleanOrNull
                        ?: return@transaction null to "autoAdvance must be true or false"
                } else {
                    null
                }
                val placement = body["placement"]?.takeIf { it !is JsonNull }?.let { raw ->
                    raw.nullableString()?.let { name -> CueNumberPlacement.entries.firstOrNull { it.name == name } }
                        ?: return@transaction null to "placement must be ASK, HERE or BY_NUMBER"
                } ?: CueNumberPlacement.HERE
                // A typed number is explicit and wins any auto number a sibling was given; clearing
                // it hands the entry back to the auto scheme, which fills it in again from position.
                // An auto entry given the number it shows becomes typed at that number.
                val numberPlan = if ("cueNumber" in body) planEntryNumberEdit(entry, body["cueNumber"].nullableString(), placement) else null
                if (numberPlan is EntryNumberEditPlan.Refused) {
                    refusal = numberPlan.refusal
                    return@transaction null to numberPlan.refusal.message
                }
                if (numberPlan is EntryNumberEditPlan.Write && setEntryNumber(entry, numberPlan.number, numberPlan.byNumber)) {
                    movedPriorities = stackEntryPositions(entry.stack)
                }
                autoAdvance?.let { entry.autoAdvance = it }
                if ("autoAdvanceDelayMs" in body) entry.autoAdvanceDelay = body["autoAdvanceDelayMs"].nullableLong().asDuration()
                entry.toCueStackCueEntry(cueSceneryByCue(listOfNotNull(entry.cue?.id))) to null
            }
            val renumbered = if ("cueNumber" in body) result.first?.id else null
            val (row, error) = result
            when {
                row != null -> {
                    val priorities = movedPriorities
                    if (priorities != null) {
                        announceEntriesPlaced(state, stackId, priorities)
                    } else {
                        state.show.fixtures.cueStackListChanged()
                        state.show.fixtures.cueListChanged()
                        // A renumber moves the auto numbers after it too, which other cues' pads show.
                        if (renumbered != null) announceCuePadsChanged(state, cueIdsOfStack(state, stackId))
                    }
                    call.respondShowEdit(state, project, row, listOf(stackId), cueId = row.id)
                }
                refusal != null -> call.respondNumberRefusal(refusal)
                error == "Entry not found" -> call.respond(HttpStatusCode.NotFound, ErrorResponse(error))
                else -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(error ?: "Failed to update entry"))
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/entries/{entryId}/move - Move an entry to the end of
    // another stack whole: the same row, so its uuid, number, follow and prompt-book anchor go with
    // it. A live entry leaves the stage alone, as a removal does (cue model plan D16).
    post<CueStackEntryMoveResource> { resource ->
        val entryResource = resource.parent
        val stackId = entryResource.parent.parent.stackId
        withCurrentProject(state, entryResource.parent.parent.parent.projectId) { project ->
            val request = call.receive<MoveEntryRequest>()
            val outcome = transaction(state.database) {
                moveEntryChecked(state, project, stackEntry(project, stackId, entryResource.entryId), request.toStackId)
            }
            when (outcome) {
                is EntryMoveOutcome.Refused -> call.respond(outcome.status, ErrorResponse(outcome.message))
                is EntryMoveOutcome.Moved -> {
                    announceEntryMoved(state, outcome.move)
                    val moved = MoveEntryResponse(stackId = outcome.move.toStackId, entryId = outcome.move.entryId)
                    call.respondShowEdit(state, project, moved, listOf(outcome.move.fromStackId, outcome.move.toStackId))
                }
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/markers - Add a marker entry
    post<CueStackMarkersResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId) { project ->
            val request = call.receive<MarkerEntryRequest>()
            val result = transaction(state.database) {
                val stack = DaoCueStack.findById(resource.parent.stackId)
                    ?.takeIf { it.project.id == project.id }
                    ?: return@transaction Triple(null, "Cue stack not found", null)
                if (stack.type == CueStackType.SEPARATOR.name) return@transaction Triple(null, "Cannot add a marker to a separator", null)
                val existing = entriesOf(stack)
                val at = request.sortOrder?.coerceIn(0, existing.size) ?: existing.size
                val marker = DaoCueStackEntry.new {
                    this.stack = stack
                    kind = CueStackEntryKind.MARKER.name
                    label = request.label.ifBlank { "Separator" }.take(255)
                    ordinal = 0.0
                }
                writeEntryOrder(existing.take(at) + marker + existing.drop(at), fresh = listOf(marker))
                // A marker counts in the positions a live cue's priority is derived from.
                Triple(marker.toCueStackCueEntry(emptyMap()), null, stackEntryPositions(stack))
            }
            val (entry, error, priorities) = result
            if (entry == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse(error ?: "Cue stack not found"))
            } else {
                state.show.cueStackManager.holds.restampEntries(priorities ?: emptyMap())
                state.show.fixtures.cueStackListChanged()
                call.respondShowEdit(state, project, entry, listOf(resource.parent.stackId), status = HttpStatusCode.Created)
            }
        }
    }

    // PUT /{projectId}/cue-stacks/{stackId}/markers/{entryId} - Rename a marker entry
    put<CueStackMarkerResource> { resource ->
        withCurrentProject(state, resource.parent.parent.parent.projectId) { project ->
            val request = call.receive<MarkerEntryRequest>()
            val entry = transaction(state.database) {
                val marker = markerEntry(project, resource.parent.parent.stackId, resource.entryId) ?: return@transaction null
                marker.label = request.label.ifBlank { "Separator" }.take(255)
                marker.toCueStackCueEntry(emptyMap())
            }
            if (entry == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Marker not found"))
            } else {
                state.show.fixtures.cueStackListChanged()
                call.respondShowEdit(state, project, entry, listOf(resource.parent.parent.stackId))
            }
        }
    }

    // DELETE /{projectId}/cue-stacks/{stackId}/markers/{entryId} - Remove a marker entry
    delete<CueStackMarkerResource> { resource ->
        withCurrentProject(state, resource.parent.parent.parent.projectId) { project ->
            val removed = transaction(state.database) {
                val marker = markerEntry(project, resource.parent.parent.stackId, resource.entryId) ?: return@transaction null
                val stack = marker.stack
                val anchors = DaoPromptBookAnchors.deleteWhere { DaoPromptBookAnchors.entry eq marker.id }
                marker.delete()
                // The entries after it move up a place, and a live cue's priority is its place.
                anchors to stackEntryPositions(stack)
            }
            if (removed == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Marker not found"))
            } else {
                val (removedAnchors, priorities) = removed
                state.show.cueStackManager.holds.restampEntries(priorities)
                state.show.fixtures.cueStackListChanged()
                if (removedAnchors > 0) state.show.fixtures.promptBookChanged()
                call.respondShowEdit<Unit>(state, project, null, listOf(resource.parent.parent.stackId), status = HttpStatusCode.NoContent)
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/activate - Activate stack
    post<CueStackActivateResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId, "Cannot activate - not current project") { _ ->
            val request = try { call.receive<ActivateCueStackRequest>() } catch (_: Exception) { ActivateCueStackRequest() }
            val manager = state.show.cueStackManager

            try {
                // A bare /activate on an already-active stack short-circuits, like /show/activate:
                // it routes to activateAtFirstCue, so honouring the repeat would throw the playhead
                // back to cue 1 on a live rig. Only a request naming an entry is a deliberate re-fire.
                val activeEntryId = if (request.entryId == null) manager.getActiveEntryId(resource.parent.stackId) else null
                val activeCueId = manager.getActiveCueId(resource.parent.stackId)
                if (activeEntryId != null && activeCueId != null) {
                    val cueName = transaction(state.database) { DaoCue.findById(activeCueId)?.name } ?: ""
                    call.respond(CueStackActivateResponse(
                        stackId = resource.parent.stackId,
                        entryId = activeEntryId,
                        cueId = activeCueId,
                        cueName = cueName,
                        fxCount = 0,
                    ))
                    return@withCurrentProject
                }

                val stackId = resource.parent.stackId
                val result = if (request.entryId != null) {
                    manager.activateEntry(state, stackId, request.entryId)
                } else {
                    manager.goCooldown.press(stackId, { it.stackId }) { manager.activateAtFirstCue(state, stackId) }
                }
                call.respond(result.toResponse())
            } catch (e: CueStackLimitException) {
                call.respond(HttpStatusCode.Conflict, ErrorResponse(e.message!!, CODE_CUE_STACK_LIMIT))
            } catch (e: GoTooSoonException) {
                call.respond(HttpStatusCode.Conflict, ErrorResponse(e.message!!, CODE_GO_TOO_SOON))
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Failed to activate stack"))
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/deactivate - Stop the stack, fading over its release time
    // (busk-stack plan D6); `snap: true` lets go at once.
    post<CueStackDeactivateResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId, "Cannot deactivate - not current project") { _ ->
            val request = try { call.receive<DeactivateCueStackRequest>() } catch (_: Exception) { DeactivateCueStackRequest() }
            val manager = state.show.cueStackManager
            val removedCount = if (request.snap) {
                manager.deactivateStack(resource.parent.stackId, state)
            } else {
                manager.stopStack(state, resource.parent.stackId)
            }
            call.respond(CueStackDeactivateResponse(stackId = resource.parent.stackId, removedCount = removedCount))
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/advance - Advance forward/backward
    post<CueStackAdvanceResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId, "Cannot advance - not current project") { _ ->
            val request = call.receive<AdvanceCueStackRequest>()
            val direction = try {
                CueStackManager.AdvanceDirection.valueOf(request.direction.uppercase())
            } catch (_: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid direction: ${request.direction}"))
                return@withCurrentProject
            }

            try {
                val manager = state.show.cueStackManager
                val stackId = resource.parent.stackId
                val result = if (direction == CueStackManager.AdvanceDirection.FORWARD) {
                    manager.goCooldown.press(stackId, { it?.stackId }) { manager.advanceStack(state, stackId, direction) }
                } else {
                    manager.advanceStack(state, stackId, direction)
                }
                // A Release at the end answers the stack as stopped, as the deactivate does.
                if (result != null && !result.released) {
                    call.respond(result.toResponse())
                } else {
                    call.respond(CueStackDeactivateResponse(stackId = resource.parent.stackId, removedCount = 0, released = result?.released == true))
                }
            } catch (e: CueStackLimitException) {
                call.respond(HttpStatusCode.Conflict, ErrorResponse(e.message!!, CODE_CUE_STACK_LIMIT))
            } catch (e: GoTooSoonException) {
                call.respond(HttpStatusCode.Conflict, ErrorResponse(e.message!!, CODE_GO_TOO_SOON))
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Failed to advance stack"))
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/go-to - Go to specific cue
    post<CueStackGoToResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId, "Cannot go-to - not current project") { _ ->
            val request = call.receive<GoToCueRequest>()

            try {
                val result = state.show.cueStackManager.goToEntry(state, resource.parent.stackId, request.entryId)
                call.respond(result.toResponse())
            } catch (e: CueStackLimitException) {
                call.respond(HttpStatusCode.Conflict, ErrorResponse(e.message!!, CODE_CUE_STACK_LIMIT))
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Failed to go to cue"))
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/standby - Arm (or disarm) the next GO
    post<CueStackStandbyResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId, "Cannot arm - not current project") { _ ->
            val request = try { call.receive<SetStandbyRequest>() } catch (_: Exception) { SetStandbyRequest() }
            val manager = state.show.cueStackManager
            val stackId = resource.parent.stackId

            try {
                if (request.entryId != null) {
                    manager.runState.setStandby(state, stackId, request.entryId)
                } else {
                    manager.runState.clearStandby(state, stackId)
                }
                // No `cueStackListChanged` — the manager already broadcast the run state, and
                // this changes nothing about the stack collection.
                val next = manager.runState.effectiveNext(state, stackId)
                call.respond(
                    CueStackRunStateResponse(
                        stackId = stackId,
                        activeCueId = manager.getActiveCueId(stackId),
                        standbyCueId = manager.runState.getStandbyCueId(stackId),
                        nextCueId = next?.cueId,
                        activeEntryId = manager.getActiveEntryId(stackId),
                        standbyEntryId = manager.runState.getStandbyEntryId(stackId),
                        nextEntryId = next?.entryId,
                    )
                )
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Failed to arm cue"))
            }
        }
    }

    // GET /{projectId}/cue-stacks/{stackId}/preview - Compose a cue without firing it
    get<CueStackPreviewResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId, "Cannot preview - not current project") { _ ->
            try {
                when (val result = previewCueLook(state, resource.parent.stackId, resource.entryId)) {
                    null -> call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorResponse("Nothing to preview - the stack has no next cue"),
                    )
                    else -> call.respond(result)
                }
            } catch (e: IllegalArgumentException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Failed to preview cue"))
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/renumber - Number the named cue entries start, start +
    // step, … in their stack order, as explicit whole numbers; nothing moves.
    post<CueStackRenumberResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId) { project ->
            val request = call.receive<RenumberEntriesRequest>()
            val stackId = resource.parent.stackId
            var refusal: EntryNumberRefusal? = null
            val details = transaction(state.database) {
                val stack = DaoCueStack.findById(stackId)?.takeIf { it.project.id == project.id }
                    ?: return@transaction null
                refusal = renumberProblem(stack, request.entryIds, request.start, request.step)
                if (refusal != null) return@transaction null
                renumberEntries(stack, request.entryIds, request.start, request.step)
                stack.toCueStackDetails(isCurrentProject = true, state)
            }
            when {
                refusal != null -> call.respondNumberRefusal(refusal!!)
                details == null -> call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
                else -> {
                    state.show.fixtures.cueStackListChanged()
                    state.show.fixtures.cueListChanged()
                    announceCuePadsChanged(state, cueIdsOfStack(state, stackId))
                    call.respondShowEdit(state, project, details, listOf(stackId))
                }
            }
        }
    }

    // POST /{projectId}/cue-stacks/{stackId}/sort-by-cue-number - Sort the numbered cues by number
    post<CueStackSortByNumberResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId) { project ->
            val manager = state.show.cueStackManager
            val result = transaction(state.database) {
                val stack = DaoCueStack.findById(resource.parent.stackId) ?: return@transaction null
                if (stack.project.id != project.id) return@transaction null

                val all = entriesOf(stack)
                val cueEntries = all.filter { !it.isMarker }

                // The numbered cues are sorted within the places they already occupy; markers and
                // blanks never move.
                val sorted = numericCueOrder(cueEntries) { it.cueNumber }.iterator()
                writeEntryOrder(all.map { if (it.isMarker) it else sorted.next() })

                // Counted before renumbering: that call is what fills blanks in, so reading these
                // afterwards would report zero unnumbered cues no matter what came in.
                val unparseable = cueEntries.count {
                    val number = it.cueNumber
                    !number.isNullOrEmpty() && cueNumberValue(number) == null
                }
                val unnumbered = cueEntries.count { it.cueNumber.isNullOrEmpty() }

                renumberAutoEntries(stack)

                val details = stack.toCueStackDetails(isCurrentProject = true, state)
                SortByNumberResponse(
                    updatedCues = details.cues,
                    pinnedCount = unparseable,
                    nullNumberCount = unnumbered,
                ) to stackEntryPositions(stack)
            }

            if (result == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
            } else {
                val (response, priorities) = result
                announceEntriesPlaced(state, resource.parent.stackId, priorities)
                call.respondShowEdit(state, project, response, listOf(resource.parent.stackId))
            }
        }
    }
}

// ─── Resource classes ──────────────────────────────────────────────────

@Resource("/{projectId}/cue-stacks")
data class ProjectCueStacksResource(val projectId: String)

// Project-level stack reorder. The literal `/reorder` segment is preferred by Ktor over the
// sibling `/{stackId}` (which only matches an Int), so there is no routing collision.
@Resource("/reorder")
data class ProjectStacksReorderResource(val parent: ProjectCueStacksResource)

@Resource("/{stackId}")
data class ProjectCueStackResource(
    val parent: ProjectCueStacksResource,
    val stackId: Int,
    /** DELETE: also delete the cues the stack leaves in no stack (cue model plan D17). */
    val deleteLooseCues: Boolean = false,
    /** PUT: put a busk stack back into the running order though pads name it, taking them off (D11). */
    val force: Boolean = false,
)

@Resource("/reorder")
data class CueStackReorderResource(val parent: ProjectCueStackResource)

@Resource("/add-cue")
data class CueStackAddCueResource(val parent: ProjectCueStackResource)

@Resource("/markers")
data class CueStackMarkersResource(val parent: ProjectCueStackResource)

@Resource("/{entryId}")
data class CueStackMarkerResource(val parent: CueStackMarkersResource, val entryId: Int)

@Resource("/entries")
data class CueStackEntriesResource(val parent: ProjectCueStackResource)

@Resource("/{entryId}")
data class CueStackEntryResource(val parent: CueStackEntriesResource, val entryId: Int)

@Resource("/move")
data class CueStackEntryMoveResource(val parent: CueStackEntryResource)

@Resource("/activate")
data class CueStackActivateResource(val parent: ProjectCueStackResource)

@Resource("/deactivate")
data class CueStackDeactivateResource(val parent: ProjectCueStackResource)

@Resource("/advance")
data class CueStackAdvanceResource(val parent: ProjectCueStackResource)

@Resource("/go-to")
data class CueStackGoToResource(val parent: ProjectCueStackResource)

@Resource("/standby")
data class CueStackStandbyResource(val parent: ProjectCueStackResource)

@Resource("/preview")
data class CueStackPreviewResource(
    val parent: ProjectCueStackResource,
    /** The entry to preview (cue model plan P2); absent previews the stack's effective next (what GO would fire). */
    val entryId: Int? = null,
)

@Resource("/sort-by-cue-number")
data class CueStackSortByNumberResource(val parent: ProjectCueStackResource)

@Resource("/renumber")
data class CueStackRenumberResource(val parent: ProjectCueStackResource)

// ─── DTOs ──────────────────────────────────────────────────────────────

@Serializable
data class NewCueStack(
    val name: String = "",
    val loop: Boolean = false,
    /** "STACK" (default) or "SEPARATOR". */
    val type: String? = null,
    /** Display text for a separator; ignored for a real stack. */
    val label: String? = null,
    /** Explicit position; when null the row is appended to the end of the project's order. */
    val sortOrder: Int? = null,
    /**
     * *Move in dark* (move-in-dark plan D2). Absent on a create is on at the defaults; absent on a
     * `PUT` keeps what is stored, and a field left out of it keeps that field. Ignored for a separator.
     */
    val moveInDark: MoveInDarkDto? = null,
    /**
     * The run settings (busk-stack plan §3): absent on a create takes the default, absent on a `PUT`
     * keeps what is stored. A write that turns [inRunningOrder] off and names no [releaseAtEnd] sets
     * it unless the stack loops. Ignored for a separator.
     */
    val inRunningOrder: Boolean? = null,
    val releaseAtEnd: Boolean? = null,
    val releaseTimeMs: Long? = null,
    /**
     * *Over the show* (D7), `ADDS | REPLACES`, a busk stack's only: absent keeps what is stored, and a
     * `PUT` that puts the stack back into the running order and names none sets `ADDS`.
     */
    val overShow: String? = null,
    /**
     * *After the last cue: Continue*, a stack in the running order's only: absent keeps what is stored,
     * unless the write makes a busk stack.
     */
    val continueAtEnd: Boolean? = null,
)

@Serializable
data class CueStackDetails(
    val id: Int,
    /** What a binding names the stack by, since an id does not survive a clone. */
    val uuid: String? = null,
    val name: String,
    val loop: Boolean,
    val sortOrder: Int,
    val type: String,
    val label: String?,
    val cues: List<CueStackCueEntry>,
    val activeCueId: Int?,
    /** The cue an operator has explicitly armed, if any. */
    val standbyCueId: Int?,
    /**
     * The cue the next GO fires — [standbyCueId] when set, else the positional next. Server-side
     * so a page load agrees with every other session; see `CueRunStateTracker.effectiveNext`.
     */
    val nextCueId: Int?,
    /**
     * The entries behind the three cue ids above (cue model plan P2): the live entry, the armed one
     * and the one the next GO fires. A cue twice in one stack (D7) is told apart only by these.
     */
    val activeEntryId: Int?,
    val standbyEntryId: Int?,
    val nextEntryId: Int?,
    val canEdit: Boolean,
    val canDelete: Boolean,
    /** The stack's *set* (stage-view plan session 8): held while it is live, under its cues. */
    val scenery: List<SceneryChangeDto> = emptyList(),
    /** *Move in dark* (move-in-dark plan D2), every field present — sent for a stack that is off too. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val moveInDark: MoveInDarkDto = MoveInDarkSettings.OFF.toDto(),
    /** Off for a *busk stack*, which the show's playhead never reaches (busk-stack plan D1). */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val inRunningOrder: Boolean = true,
    /** *After the last cue: Release* (D3). */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val releaseAtEnd: Boolean = false,
    /** How long a deliberate stop fades (D6). */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val releaseTimeMs: Long = CueStackRelease.DEFAULT_TIME.toMillis(),
    /** *Over the show* (D7), `ADDS | REPLACES`. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val overShow: String = CueStackOverShow.ADDS.name,
    /** *After the last cue: Continue*: past the last cue, the playhead crosses into the next stack. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val continueAtEnd: Boolean = false,
)

/**
 * One row of a stack's list — an **entry** (cue model plan §3.1). A cue entry carries its cue's
 * content summary beside the entry's own place (position, number, follow); a marker entry
 * (`cueType: "MARKER"`) carries only its label, as [name], and no cue.
 */
@Serializable
data class CueStackCueEntry(
    /** The cue this entry places; null for a marker, which is an entry and not a cue (D12). */
    val id: Int?,
    /** The entry's own id: what reorder, standby and go-to name (P2). */
    val entryId: Int,
    /** The entry's uuid, which a GO TO or standby binding names (OSC plan D4). */
    val uuid: String? = null,
    /** The cue's uuid; null for a marker. */
    val cueUuid: String? = null,
    val name: String,
    /** The entry's position in its stack's list, from 0, markers counted. */
    val sortOrder: Int,
    /**
     * How many Look layers the cue carries.
     *
     * Was `presetCount`, counting `cue_preset_applications` — which retired in session 4. Renamed
     * rather than deleted because it is the count a collapsed cue row wants: a cue built entirely
     * from layers otherwise reads as empty in the Run list. **No client reads it yet** (the
     * frontend's `CueStackCueEntry` declares it and nothing consumes it, along with
     * `adHocFxCount`), so treat it as available rather than as load-bearing.
     */
    val layerCount: Int,
    val adHocFxCount: Int,
    val autoAdvance: Boolean = false,
    val autoAdvanceDelayMs: Long? = null,
    val fadeDurationMs: Long? = null,
    /**
     * How long going to this entry from the one above it takes, where the cue's transition lanes give it a time of
     * its own; absent otherwise, and for a project that is not current. A GO's own is `cueRunStateChanged`'s.
     */
    val transitionDurationMs: Long? = null,
    /** With it, when each kind it moves starts and ends, in the kinds' order: the Fade cell's picture. */
    val transitionSpans: List<TransitionSpanDto> = emptyList(),
    val fadeCurve: String = "LINEAR",
    val cueNumber: String? = null,
    /** True when [cueNumber] was derived from position rather than typed by the operator. */
    val cueNumberAuto: Boolean = false,
    val notes: String? = null,
    /** `STANDARD` for a cue entry, `MARKER` for a marker entry — the entry's kind, as the wire says it. */
    val cueType: String = "STANDARD",
    /**
     * The cue's own scenery changes — what it moves on GO, each on its clock (scenery-programmer
     * plan D13, D14): the cue table's Scenery column, the Prompt Book's margin glyph and its rail
     * cards read every cue's at once from here, rather than fetching each cue. Never what the cue
     * only tracks (`CueDetails.trackedScenery`). Batched in one query per stack
     * ([cueSceneryByCue]). `@EncodeDefault(ALWAYS)` so a cue with none arrives as "no scenery"
     * rather than as a field an older desk never sent; the client treats it as optional all the
     * same.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val scenery: List<SceneryChangeDto> = emptyList(),
)

@Serializable
data class ReorderCuesRequest(
    /** The stack's entries in their new order (cue model plan P2) — markers included. */
    val entryIds: List<Int>,
)

/** A marker entry's label, and where a new one goes (a position in the list; absent appends). */
@Serializable
data class MarkerEntryRequest(
    val label: String = "",
    val sortOrder: Int? = null,
)

@Serializable
data class ReorderStacksRequest(
    val stackIds: List<Int>,
)

@Serializable
data class AddCueToStackRequest(
    val cueId: Int,
    /** Where the new entry goes: a position in the list; absent appends. */
    val sortOrder: Int? = null,
    /** Place the entry at its [cueNumber]'s place instead of at [sortOrder]: `placement` `BY_NUMBER`. */
    val insertByNumber: Boolean = false,
    /** The new entry's explicit number; absent numbers it from where it lands. */
    val cueNumber: String? = null,
    /** Where a [cueNumber] reading out of order at [sortOrder] puts the entry; absent is `HERE` (or [insertByNumber]'s). */
    val placement: CueNumberPlacement? = null,
)

@Serializable
data class MoveEntryRequest(val toStackId: Int)

/** `POST …/renumber`: the cue entries to number, in any order (they are numbered in stack order). */
@Serializable
data class RenumberEntriesRequest(val entryIds: List<Int>, val start: Long, val step: Long = 1)

/** Where the entry now is: the same entry, in [stackId]. */
@Serializable
data class MoveEntryResponse(val stackId: Int, val entryId: Int)

@Serializable
data class ActivateCueStackRequest(
    /** The entry to start at (cue model plan P2); absent starts at the armed standby, else the first cue entry. */
    val entryId: Int? = null,
)

@Serializable
data class DeactivateCueStackRequest(
    /** Let go at once rather than fading over the release time — *Make this stack live*'s. */
    val snap: Boolean = false,
)

@Serializable
data class AdvanceCueStackRequest(
    val direction: String,
)

@Serializable
data class GoToCueRequest(
    /** The entry to go to (cue model plan P2). */
    val entryId: Int,
)

@Serializable
data class SetStandbyRequest(
    /** The entry to arm (cue model plan P2); null disarms and leaves the positional next on deck. */
    val entryId: Int? = null,
)

@Serializable
data class CueStackRunStateResponse(
    val stackId: Int,
    val activeCueId: Int?,
    val standbyCueId: Int?,
    val nextCueId: Int?,
    val activeEntryId: Int?,
    val standbyEntryId: Int?,
    val nextEntryId: Int?,
)

@Serializable
data class CueStackActivateResponse(
    val stackId: Int,
    val entryId: Int,
    val cueId: Int,
    val cueName: String,
    val fxCount: Int,
)

private fun CueStackManager.ActivateResult.toResponse(): CueStackActivateResponse =
    CueStackActivateResponse(stackId = stackId, entryId = entryId, cueId = cueId, cueName = cueName, fxCount = fxCount)

@Serializable
data class CueStackDeactivateResponse(
    val stackId: Int,
    val removedCount: Int,
    /** An advance that went past the last cue entry and released the stack (busk-stack plan D3). */
    val released: Boolean = false,
)

@Serializable
data class SortByNumberResponse(
    val updatedCues: List<CueStackCueEntry>,
    val pinnedCount: Int,
    val nullNumberCount: Int,
)

// ─── Entity helpers ────────────────────────────────────────────────────

/**
 * What the details of [stacks] are drawn from, read for all of them in a fixed number of queries. Must
 * be made, and read, inside one transaction.
 */
private class StackListContent(stacks: List<DaoCueStack>, private val state: State, private val isCurrentProject: Boolean) {
    private val entriesByStack = if (stacks.isEmpty()) emptyMap() else {
        DaoCueStackEntry.find { DaoCueStackEntries.stack inList stacks.map { it.id } }.groupBy { it.stackId }
    }
    private val cueIds = entriesByStack.values.flatten().mapNotNullTo(LinkedHashSet()) { it.cueId }.map { EntityID(it, DaoCues) }

    val cuesById = if (cueIds.isEmpty()) emptyMap() else DaoCue.find { DaoCues.id inList cueIds }.associateBy { it.id.value }
    val sceneryByCue = cueSceneryByCue(cueIds).also { it.values.flatten().with(DaoCueSceneryRow::element) }
    private val sceneryByStack = if (stacks.isEmpty()) emptyMap() else {
        DaoCueStackSceneryRow.find { DaoCueStackScenery.stack inList stacks.map { it.id } }
            .with(DaoCueStackSceneryRow::element)
            .sortedWith(compareBy({ it.sortOrder }, { it.id.value }))
            .groupBy { it.readValues[DaoCueStackScenery.stack].value }
    }
    val layerCounts = countByCue(DaoCueLayers, DaoCueLayers.cue)
    val fxCounts = countByCue(DaoCueAdHocFx, DaoCueAdHocFx.cue)

    fun entriesOf(stack: DaoCueStack): List<DaoCueStackEntry> = entriesByStack[stack.id.value].orEmpty().sortedWith(ENTRY_ORDER)

    fun sceneryOf(stack: DaoCueStack): List<DaoCueStackSceneryRow> = sceneryByStack[stack.id.value].orEmpty()

    fun rowsOf(stack: DaoCueStack): List<CueStackCueEntry> {
        val entries = entriesOf(stack)
        val transitions = if (!isCurrentProject) emptyMap() else {
            stackTransitions(state, entries.mapNotNull { e -> e.cueId?.let { CueEntryRef(e.id.value, it) } }, stack.loop, cuesById, stack.moveInDarkSettings)
        }
        return entries.mapIndexed { position, entry ->
            val cueId = entry.cueId
            entry.toCueStackCueEntry(
                sceneryByCue, position, cueId?.let(cuesById::get),
                layerCount = layerCounts[cueId] ?: 0, adHocFxCount = fxCounts[cueId] ?: 0,
            ).let { row -> transitions[entry.id.value]?.let { row.copy(transitionDurationMs = it.lengthMs, transitionSpans = it.spans) } ?: row }
        }
    }

    private fun countByCue(table: IdTable<Int>, cue: Column<EntityID<Int>>): Map<Int, Int> {
        if (cueIds.isEmpty()) return emptyMap()
        val count = table.id.count()
        return table.select(cue, count).where { cue inList cueIds }.groupBy(cue).associate { it[cue].value to it[count].toInt() }
    }
}

/** [stacks] as their list answers them, their entries and cues read at once. Inside a transaction. */
internal fun cueStackDetailsOf(stacks: List<DaoCueStack>, isCurrentProject: Boolean, state: State): List<CueStackDetails> {
    val content = StackListContent(stacks, state, isCurrentProject)
    return stacks.map { it.toCueStackDetails(isCurrentProject, state, content) }
}

/** A stack's rows [of] some cues, and those [below] one of them that its values time too. */
internal class StackRows(val of: List<CueStackCueEntry>, val below: List<CueStackCueEntry>)

/** [stack]'s rows of [cues], as its details list them. Inside a transaction. */
internal fun stackRowsOf(state: State, stack: DaoCueStack, cues: Set<Int>, isCurrentProject: Boolean): StackRows {
    val content = StackListContent(listOf(stack), state, isCurrentProject)
    val rows = content.rowsOf(stack).filter { it.id != null }
    val ordered = rows.map { CueEntryRef(it.entryId, it.id!!) }
    return StackRows(
        of = rows.filter { it.id in cues },
        below = if (!isCurrentProject) emptyList() else rows.filterIndexed { index, row ->
            row.id !in cues && entryAbove(ordered, index, stack.loop)?.cueId in cues &&
                content.cuesById[row.id]?.let { TransitionPlan.plays(it.transition) } == true
        },
    )
}

private fun DaoCueStack.toCueStackDetails(
    isCurrentProject: Boolean,
    state: State,
    content: StackListContent = StackListContent(listOf(this), state, isCurrentProject),
): CueStackDetails {
    val manager = state.show.cueStackManager
    val orderedCues = content.rowsOf(this)
    val ordered = orderedCues.mapNotNull { row -> row.id?.let { CueEntryRef(row.entryId, it) } }
    // The list overload: the entries are already loaded here, and the rules stay in the tracker
    // rather than being re-derived from `orderedCues` by the client.
    val next = manager.runState.effectiveNext(id.value, ordered, loop)
    return CueStackDetails(
        id = id.value,
        uuid = uuid.toString(),
        name = name,
        loop = loop,
        sortOrder = sortOrder,
        type = type,
        label = label,
        cues = orderedCues,
        activeCueId = manager.getActiveCueId(id.value),
        standbyCueId = manager.runState.getStandbyCueId(id.value),
        nextCueId = next?.cueId,
        activeEntryId = manager.getActiveEntryId(id.value),
        standbyEntryId = manager.runState.getStandbyEntryId(id.value),
        nextEntryId = next?.entryId,
        canEdit = isCurrentProject,
        canDelete = isCurrentProject,
        scenery = content.sceneryOf(this).map { it.toDto() },
        moveInDark = moveInDarkSettings.toDto(),
        inRunningOrder = inRunningOrder,
        releaseAtEnd = releaseAtEnd,
        releaseTimeMs = releaseTime.toMillis(),
        overShow = overShow.name,
        continueAtEnd = continueAtEnd,
    )
}

/** 400 `CUE_STACK_INVALID`, naming every problem. */
private suspend fun io.ktor.server.application.ApplicationCall.respondCueStackInvalid(error: Throwable) =
    respond(HttpStatusCode.BadRequest, ErrorResponse(error.message ?: "Invalid cue stack", CODE_CUE_STACK_INVALID))

private class MoveInDarkInvalid(cause: Throwable) : Exception(cause.message, cause)

private class StackIsPlayhead(name: String) :
    Exception("'$name' is the show's live stack: stop the show or move the playhead before taking it out of the running order")

private class StackOnPads(name: String, val pages: List<String>) :
    Exception("'$name' is on busk ${if (pages.size == 1) "page" else "pages"} ${pages.joinToString { "'$it'" }}: putting it back into the running order takes its pads off")

/** 409 `CUE_STACK_ON_PADS` (busk-stack plan D11): the pages holding a pad for the stack, by name, in page order. */
@Serializable
internal data class CueStackOnPadsResponse(
    val error: String,
    val code: String = CODE_CUE_STACK_ON_PADS,
    val pages: List<String>,
)

/** The pages holding a pad for [stackId]. Inside the caller's transaction. */
private fun buskPageIdsHoldingStack(stackId: Int): Set<Int> =
    DaoBuskPad.find { DaoBuskPads.cueStack eq stackId }.mapTo(HashSet()) { it.bank.column.page.id.value }

private fun buskPageNamesHoldingStack(stackId: Int): List<String> {
    val ids = buskPageIdsHoldingStack(stackId)
    return DaoBuskPage.find { DaoBuskPages.id inList ids }.sortedWith(compareBy({ it.sortOrder }, { it.name })).map { it.name }
}

/** 400 `MOVE_IN_DARK_INVALID`, naming every problem. */
private suspend fun io.ktor.server.application.ApplicationCall.respondMoveInDarkInvalid(error: Throwable) =
    respond(HttpStatusCode.BadRequest, ErrorResponse(error.message ?: "Invalid moveInDark", CODE_MOVE_IN_DARK_INVALID))

/**
 * One entry as a row of its stack's list. [position] is its index in the list, read once by the
 * caller rather than per row; [cue] and its counts likewise, when the caller has loaded the stack's
 * cues at once.
 */
internal fun DaoCueStackEntry.toCueStackCueEntry(
    sceneryByCue: Map<Int, List<DaoCueSceneryRow>>,
    position: Int = entriesOfStack(stack.id).indexOfFirst { it.id == id }.coerceAtLeast(0),
    cue: DaoCue? = this.cue,
    layerCount: Int = cue?.layers?.count()?.toInt() ?: 0,
    adHocFxCount: Int = cue?.adHocFx?.count()?.toInt() ?: 0,
): CueStackCueEntry {
    if (isMarker || cue == null) {
        return CueStackCueEntry(
            id = null,
            entryId = id.value,
            uuid = uuid.toString(),
            name = displayName,
            sortOrder = position,
            layerCount = 0,
            adHocFxCount = 0,
            cueType = CueType.MARKER.name,
        )
    }
    return CueStackCueEntry(
        id = cue.id.value,
        entryId = id.value,
        uuid = uuid.toString(),
        cueUuid = cue.uuid.toString(),
        name = cue.name,
        sortOrder = position,
        layerCount = layerCount,
        adHocFxCount = adHocFxCount,
        autoAdvance = autoAdvance,
        autoAdvanceDelayMs = autoAdvanceDelay?.toMillis(),
        fadeDurationMs = cue.fadeDuration?.toMillis(),
        fadeCurve = cue.fadeCurve,
        cueNumber = cueNumber,
        cueNumberAuto = cueNumberAuto,
        notes = cue.notes,
        cueType = CueType.STANDARD.name,
        scenery = sceneryByCue[cue.id.value].orEmpty().map { it.toDto() },
    )
}

/** The cues [stackId]'s entries place, in their own transaction. */
internal fun cueIdsOfStack(state: State, stackId: Int): List<Int> = transaction(state.database) {
    entriesOfStack(EntityID(stackId, DaoCueStacks)).mapNotNull { it.cueId }.distinct()
}

/** Entry [entryId] of stack [stackId] in [project], a cue's or a marker, or null. Inside a transaction. */
private fun stackEntry(project: DaoProject, stackId: Int, entryId: Int): DaoCueStackEntry? {
    val stack = DaoCueStack.findById(stackId)?.takeIf { it.project.id == project.id } ?: return null
    return DaoCueStackEntry.findById(entryId)?.takeIf { it.stackId == stack.id.value }
}

/** What [moveEntry] did, for the runtime and the broadcasts once the transaction has committed. */
internal data class EntryMove(
    val entryId: Int,
    val fromStackId: Int,
    val toStackId: Int,
    /** A prompt-book anchor stands on the entry: the book shows its new place. */
    val anchored: Boolean,
    /** Both stacks' entries' positions; a hold is restamped only by its own stack's. */
    val priorities: StackEntryPositions,
)

/**
 * Move cue [entry] to the end of [target], keeping the row: its uuid, explicit number, follow and
 * prompt-book anchor stay with it, and both stacks' auto numbers follow the change. A live stack
 * whose live entry it was keeps holding the cue and plays on from where the entry stood, as a
 * removal does (D16), its hold at that stack's priority until its next GO (`restampEntries` restamps
 * a hold only by its own stack's positions). The caller has
 * checked that an explicit number is free in [target]. Inside the caller's transaction.
 */
internal fun moveEntry(state: State, project: DaoProject, entry: DaoCueStackEntry, target: DaoCueStack): EntryMove {
    val source = entry.stack
    val manager = state.show.cueStackManager
    val current = project.id == state.projectManager.currentProject.id
    if (current) {
        val list = entriesOf(source)
        val survivors = list.mapNotNullTo(HashSet()) { e -> e.id.value.takeIf { it != entry.id.value } }
        manager.detachEntry(source.id.value, entry.id.value, EntryPlace.of(entry, list, survivors))
    }
    // An explicit number goes with it, taken from any auto entry there that holds it; an auto number
    // is source's, so the entry is labelled again where it lands.
    if (!entry.cueNumberAuto && !entry.cueNumber.isNullOrEmpty()) {
        releaseAutoNumber(target, entry.cueNumber, exceptEntryId = entry.id.value)
    } else {
        entry.cueNumber = null
        flushPendingEntryWrites()
    }
    val existing = entriesOf(target)
    entry.stack = target
    writeEntryOrder(existing + entry, fresh = listOf(entry))
    renumberAutoEntries(source)
    renumberAutoEntries(target)
    val priorities = if (current) stackEntryPositions(source) + stackEntryPositions(target) else emptyMap()
    return EntryMove(
        entryId = entry.id.value,
        fromStackId = source.id.value,
        toStackId = target.id.value,
        anchored = !DaoPromptBookAnchor.find { DaoPromptBookAnchors.entry eq entry.id }.empty(),
        priorities = priorities,
    )
}

/**
 * What placing, reordering or sorting cue entries of [stackId] owes once its transaction has committed:
 * the holds restamped from [priorities] (a live cue's priority is its place), the stack's run state
 * when it is active (its next entry may have moved), the lists, and the pads of the stack's cues,
 * whose auto-numbered entries may have taken new numbers. Every handler that places a cue entry in a
 * stack of the current project ends here.
 */
internal fun announceEntriesPlaced(state: State, stackId: Int, priorities: StackEntryPositions) {
    val manager = state.show.cueStackManager
    manager.holds.restampEntries(priorities)
    if (manager.isStackActive(stackId)) manager.runState.publishRunState(state, stackId)
    state.show.fixtures.cueStackListChanged()
    state.show.fixtures.cueListChanged()
    announceCuePadsChanged(state, cueIdsOfStack(state, stackId))
}

/** What [moveEntryChecked] decided. */
internal sealed interface EntryMoveOutcome {
    data class Moved(val move: EntryMove) : EntryMoveOutcome
    data class Refused(val status: HttpStatusCode, val message: String) : EntryMoveOutcome
}

/**
 * *Move to stack…* for [entry] — a cue entry of [project], or null when the caller found none —
 * into stack [toStackId], refused before anything moves: a marker or a missing entry, the same
 * stack, a separator, or an explicit number [toStackId] already holds. The REST route and
 * `move_cue_to_stack` both come here. Inside the caller's transaction; [announceEntryMoved] once it
 * commits.
 */
internal fun moveEntryChecked(state: State, project: DaoProject, entry: DaoCueStackEntry?, toStackId: Int): EntryMoveOutcome {
    fun refused(status: HttpStatusCode, message: String) = EntryMoveOutcome.Refused(status, message)
    val moving = entry?.takeIf { !it.isMarker } ?: return refused(HttpStatusCode.NotFound, "Entry not found")
    if (toStackId == moving.stackId) return refused(HttpStatusCode.BadRequest, "The entry is already in that stack")
    val target = DaoCueStack.findById(toStackId)?.takeIf { it.project.id == project.id }
        ?: return refused(HttpStatusCode.BadRequest, "Stack not found")
    if (target.type == CueStackType.SEPARATOR.name) return refused(HttpStatusCode.BadRequest, "Cannot add cues to a separator")
    val number = moving.cueNumber?.takeIf { !moving.cueNumberAuto && it.isNotEmpty() }
    number?.let { explicitNumberClash(target, it) }?.let { return refused(HttpStatusCode.Conflict, it) }
    return EntryMoveOutcome.Moved(moveEntry(state, project, moving, target))
}

/** The runtime half of [moveEntry] and its broadcasts, once its transaction has committed. */
internal fun announceEntryMoved(state: State, move: EntryMove) {
    val manager = state.show.cueStackManager
    manager.holds.restampEntries(move.priorities)
    manager.runState.clearStandbyForEntries(state, setOf(move.entryId))
    for (id in listOf(move.fromStackId, move.toStackId)) {
        if (manager.isStackActive(id)) manager.runState.publishRunState(state, id)
    }
    state.show.fixtures.cueStackListChanged()
    state.show.fixtures.cueListChanged()
    if (move.anchored) state.show.fixtures.promptBookChanged()
    announceCuePadsChanged(state, cueIdsOfStack(state, move.fromStackId) + cueIdsOfStack(state, move.toStackId))
}

/** Marker entry [entryId] of stack [stackId] in [project], or null. Inside a transaction. */
private fun markerEntry(project: DaoProject, stackId: Int, entryId: Int): DaoCueStackEntry? {
    val stack = DaoCueStack.findById(stackId)?.takeIf { it.project.id == project.id } ?: return null
    return DaoCueStackEntry.findById(entryId)?.takeIf { it.stackId == stack.id.value && it.isMarker }
}

/**
 * What deleting a cue stack did beyond the stack: the cues it left in no stack, and — when asked —
 * the deletion of those ([deletion]).
 */
internal data class DeletedCueStackRows(
    /** Every cue the stack placed: their pads' faces lose a place. */
    val cueIds: List<Int>,
    val removedAnchors: Int,
    /** The busk pages that lost a stack pad naming it. */
    val buskPageIds: Set<Int>,
    val entryIds: Set<Int>,
    val looseCueIds: List<Int>,
    val deletion: CueDeletion,
)

/**
 * Delete [stack] of [project]: its entries (with their anchors) and its set, never its cues (cue
 * model plan D1). A cue whose last entry was here is left loose, or with [deleteLooseCues] deleted
 * as a forced cue delete would (D17). In the current project the stack is deactivated first; another
 * project's never ran, and deactivating it would still disarm the desk and recompute the live
 * scenery. The project's playhead is cleared if it pointed here. Inside the caller's transaction;
 * [announceCueStacksDeleted] after it commits.
 */
internal fun deleteCueStackRows(
    state: State,
    project: DaoProject,
    stack: DaoCueStack,
    deleteLooseCues: Boolean = false,
): DeletedCueStackRows {
    val current = project.id == state.projectManager.currentProject.id
    if (current) {
        state.show.cueStackManager.deactivateStack(stack.id.value, state)
        state.show.cueStackManager.forgetStack(stack.id.value)
    }
    if (project.activeStackId == stack.id.value) {
        project.activeStackId = null
        if (current) state.show.cueStackManager.stopHeldUntilPlayheadGo(state)
    }

    val entries = entriesOf(stack)
    val cueIds = entries.mapNotNull { it.cueId }.distinct()
    var removedAnchors = 0
    entries.forEach { entry ->
        removedAnchors += DaoPromptBookAnchors.deleteWhere { DaoPromptBookAnchors.entry eq entry.id }
        entry.delete()
    }
    deleteStackScenery(stack.id)
    deleteStackRigColumns(stack.id)
    val buskPageIds = deleteBuskPadsReferencing(cueStackId = stack.id.value)
    stack.delete()

    val stillPlaced = if (cueIds.isEmpty()) emptySet() else
        DaoCueStackEntries.select(DaoCueStackEntries.cue)
            .where { DaoCueStackEntries.cue inList cueIds }
            .mapNotNullTo(HashSet()) { it[DaoCueStackEntries.cue]?.value }
    val loose = cueIds.filter { it !in stillPlaced }
    val deletion = if (deleteLooseCues) deleteCues(state, project, loose.mapNotNull { DaoCue.findById(it) }) else CueDeletion.NONE
    return DeletedCueStackRows(
        cueIds = cueIds,
        removedAnchors = removedAnchors,
        buskPageIds = buskPageIds,
        entryIds = entries.mapTo(HashSet()) { it.id.value },
        looseCueIds = if (deleteLooseCues) emptyList() else loose,
        deletion = deletion,
    )
}

/** The runtime half and the broadcasts a stack delete owes, once its transaction has committed. */
internal fun announceCueStacksDeleted(state: State, deleted: DeletedCueStackRows) {
    state.show.programmerStore.forgetIncludedEntries(deleted.entryIds)
    afterCuesDeleted(state, deleted.deletion)
    announceCuePadsChanged(state, deleted.cueIds - deleted.deletion.cueIds)
    if (deleted.buskPageIds.isNotEmpty()) state.show.fixtures.buskLayoutChanged(deleted.buskPageIds.toList())
    state.show.fixtures.cueStackListChanged()
    state.show.fixtures.cueListChanged()
    if (deleted.removedAnchors > 0) state.show.fixtures.promptBookChanged()
}
