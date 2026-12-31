package uk.me.cormack.lighting7.routes

import org.jetbrains.exposed.v1.core.JoinType

import io.ktor.http.*
import io.ktor.resources.*
import io.ktor.server.request.*
import io.ktor.server.resources.get
import io.ktor.server.resources.post
import io.ktor.server.resources.put
import io.ktor.server.response.*
import io.ktor.server.routing.Route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.innerJoin
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.show.SceneryResolver
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.state.toSceneryElement

/**
 * Scenery on cues, stacks and Looks over REST (stage-view plan session 8, §3.3): a whole-list `PUT`
 * per owner — `cues/{id}/scenery`, `cue-stacks/{id}/scenery`, `looks/{id}/scenery` — body
 * `{scenery: [{elementUuid, state: {visible?, open?, trimM?}, transitionMs?}]}`, answered with the
 * list as stored. The owner's own read DTO carries the list (`CueDetails.scenery`,
 * `CueStackDetails.scenery`, `LookDto.scenery`), so there is no `GET` per owner. The one `GET` is the
 * other way round: `stage-elements/{id}/scenery`, every owner that moves one element (the
 * scenery-programmer plan's D11) — the Stage popover's and the element form's *Moves with*.
 *
 * Stored data, so ungated by the current project, like the scene document's own routes. Every
 * state is checked against its element's kind and every problem comes back at once
 * ([parseSceneryList]); a refused write touches nothing. A write fires its owner's list-changed
 * event, which is also what moves the live stage (`SceneryService` listens).
 */
internal fun Route.routeApiRestProjectScenery(state: State) {
    get<StageElementSceneryResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val dto = transaction(state.database) {
                RigScope.of(project).stageElements(DaoStageElements.id eq resource.elementId).firstOrNull()?.let { elementSceneryOf(it) }
            }
            if (dto == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse(STAGE_ELEMENT_NOT_FOUND))
            } else {
                call.respond(dto)
            }
        }
    }

    put<CueSceneryResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val items = sceneryItems(call.receive<JsonObject>()) ?: return@withProject call.respondBadScenery()
            val outcome = transaction(state.database) {
                val cue = DaoCue.findById(resource.cueId)?.takeIf { it.project.id == project.id }
                    ?: return@transaction SceneryOutcome.NotFound("Cue not found")
                // A marker is an entry, not a cue (cue model plan D12), so no cue id names one.
                writeScenery(project, items, SceneryOwnerKind.CUE) { writes ->
                    replaceCueScenery(cue, writes)
                    cueSceneryOf(cue.id).map { it.toDto() }
                }
            }
            respondScenery(outcome) {
                state.show.fixtures.cueListChanged()
                // The stack list carries every cue's own changes (`CueStackCueEntry.scenery`).
                state.show.fixtures.cueStackListChanged()
            }
        }
    }

    put<CueStackSceneryResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val items = sceneryItems(call.receive<JsonObject>()) ?: return@withProject call.respondBadScenery()
            val outcome = transaction(state.database) {
                val stack = DaoCueStack.findById(resource.stackId)?.takeIf { it.project.id == project.id }
                    ?: return@transaction SceneryOutcome.NotFound("Cue stack not found")
                if (stack.type == CueStackType.SEPARATOR.name) {
                    return@transaction SceneryOutcome.Invalid(listOf("a separator is never live, so it has no set"))
                }
                writeScenery(project, items, SceneryOwnerKind.STACK) { writes ->
                    replaceStackScenery(stack, writes)
                    stackSceneryOf(stack.id).map { it.toDto() }
                }
            }
            respondScenery(outcome) { state.show.fixtures.cueStackListChanged() }
        }
    }

    put<LookSceneryResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val items = sceneryItems(call.receive<JsonObject>()) ?: return@withProject call.respondBadScenery()
            val outcome = transaction(state.database) {
                val look = DaoLook.findById(resource.lookId)?.takeIf { it.project.id == project.id }
                    ?: return@transaction SceneryOutcome.NotFound("Look not found")
                writeScenery(project, items, SceneryOwnerKind.LOOK) { writes ->
                    replaceLookScenery(look, writes)
                    lookSceneryOf(look.id).map { it.toDto() }
                }
            }
            respondScenery(outcome) { state.show.fixtures.lookListChanged() }
        }
    }

    // The `PUT looks/{id}/scenery` body, answered with what saving it would do; nothing is written.
    post<LookSceneryImpactResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val items = sceneryItems(call.receive<JsonObject>()) ?: return@withProject call.respondBadScenery()
            val problems = mutableListOf<String>()
            val writes = transaction(state.database) {
                parseSceneryList(items, sceneryElementsOf(project), SceneryOwnerKind.LOOK, "scenery", problems)
            }
            if (problems.isNotEmpty()) {
                return@withProject call.respond(HttpStatusCode.BadRequest, ErrorResponse(problems.joinToString("; ")))
            }
            val impact = previewLookImpact(state, project, resource.lookId, resource.exceptCueId) { replaceLookScenery(it, writes) }
            if (impact == null) call.respond(HttpStatusCode.NotFound, ErrorResponse(LOOK_NOT_FOUND)) else call.respond(impact)
        }
    }
}

internal sealed interface SceneryOutcome {
    data class Written(val scenery: List<SceneryChangeDto>) : SceneryOutcome
    data class Invalid(val problems: List<String>) : SceneryOutcome
    data class NotFound(val message: String) : SceneryOutcome
}

/** The body's `scenery` array, or null when the body has none or it is not an array. */
private fun sceneryItems(body: JsonObject): JsonArray? {
    val raw = body["scenery"]
    return when {
        raw == null || raw is JsonNull -> null
        else -> raw as? JsonArray
    }
}

private suspend fun io.ktor.server.application.ApplicationCall.respondBadScenery() =
    respond(HttpStatusCode.BadRequest, ErrorResponse("scenery is required: an array of {elementUuid, state, transitionMs?}"))

/**
 * Check [items] against the project's elements and, only when every one passes, [store] them.
 * Must run inside a transaction.
 */
internal fun writeScenery(
    project: DaoProject,
    items: List<kotlinx.serialization.json.JsonElement>,
    owner: SceneryOwnerKind,
    store: (List<SceneryWrite>) -> List<SceneryChangeDto>,
): SceneryOutcome {
    val problems = mutableListOf<String>()
    val writes = parseSceneryList(items, sceneryElementsOf(project), owner, "scenery", problems)
    if (problems.isNotEmpty()) return SceneryOutcome.Invalid(problems)
    return SceneryOutcome.Written(store(writes))
}

private suspend fun io.ktor.server.routing.RoutingContext.respondScenery(outcome: SceneryOutcome, changed: () -> Unit) {
    when (outcome) {
        is SceneryOutcome.Written -> {
            changed()
            call.respond(outcome.scenery)
        }
        is SceneryOutcome.Invalid -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(outcome.problems.joinToString("; ")))
        is SceneryOutcome.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse(outcome.message))
    }
}

@Resource("/{elementId}/scenery")
internal data class StageElementSceneryResource(val parent: ProjectStageElementsResource, val elementId: Int)

@Resource("/{cueId}/scenery")
internal data class CueSceneryResource(val parent: ProjectCuesResource, val cueId: Int)

@Resource("/{stackId}/scenery")
internal data class CueStackSceneryResource(val parent: ProjectCueStacksResource, val stackId: Int)

@Resource("/{lookId}/scenery")
internal data class LookSceneryResource(val parent: ProjectLooksResource, val lookId: Int)

@Resource("/{lookId}/scenery/impact")
internal data class LookSceneryImpactResource(val parent: ProjectLooksResource, val lookId: Int, val exceptCueId: Int? = null)

/**
 * What [entry]'s card shows hatched under its own changes: every state the cue does not set itself
 * but shows anyway at that place — tracked from the last earlier cue of its stack that set it, or held
 * by the stack's set ([SceneryResolver.trackedAt]). One entry per element, named by where its newest
 * tracked state came from. Must run inside a transaction.
 */
internal fun trackedSceneryAt(entry: DaoCueStackEntry): List<TrackedSceneryDto> =
    if (entry.cue == null) emptyList() else trackedSceneryOfStack(entry.stack, only = entry.id.value)[entry.id.value].orEmpty()

/**
 * [trackedSceneryAt] for every cue entry of [stack] at once, by entry id, from one read of its
 * scenery — the timeline's tracking lines — or for the one entry [only] names. An entry that tracks
 * nothing is absent. Must run inside a transaction.
 */
internal fun trackedSceneryOfStack(stack: DaoCueStack, only: Int? = null): Map<Int, List<TrackedSceneryDto>> {
    // A stack with no scenery at all costs two small queries and nothing more: its set, and its
    // entries' cues' changes through one join. Tracking walks the stack down its entries (cue model
    // plan §3.4), so a cue placed twice tracks at each of its places.
    val set = stackSceneryOf(stack.id)
    val stackRows = DaoCueSceneryRow.wrapRows(
        DaoCueScenery.join(DaoCueStackEntries, JoinType.INNER, DaoCueScenery.cue, DaoCueStackEntries.cue)
            .select(DaoCueScenery.columns)
            .where { DaoCueStackEntries.stack eq stack.id },
    ).toList().distinctBy { it.id.value }
    if (set.isEmpty() && stackRows.isEmpty()) return emptyMap()
    val cueEntries = entriesOf(stack).filter { !it.isMarker && it.cue != null }
    val rows = stackRows
        .sortedWith(compareBy({ it.sortOrder }, { it.id.value }))
        .groupBy { it.cue.id.value }
    val elements = (set.map { it.element } + rows.values.flatten().map { it.element })
        .distinctBy { it.id.value }
        .map { it.toSceneryElement() }
    val setChanges = set.map { SceneryResolver.Change(it.element.id.value, decodeSceneryState(it.stateJson)) }
    val cues = cueEntries.map { e ->
        val cueId = e.cueId!!
        SceneryResolver.Cue(
            cueId,
            e.cueNumber?.takeIf { n -> n.isNotBlank() } ?: e.cue!!.name,
            rows[cueId].orEmpty().map { SceneryResolver.CueChange(it.element.id.value, decodeSceneryState(it.stateJson), 0) },
        )
    }
    // Each cue's latest place up to the position being read: what names a tracked state's source.
    val order = HashMap<Int, Int>()
    val out = HashMap<Int, List<TrackedSceneryDto>>()
    for ((position, e) in cueEntries.withIndex()) {
        order[cues[position].cueId] = position
        if (only != null && e.id.value != only) continue
        val tracked = SceneryResolver.trackedAtPosition(elements, setChanges, cues, position)
        if (tracked.isEmpty()) continue
        out[e.id.value] = tracked.map { (r, sources) ->
            // The newest source among the tracked states names the entry: the latest cue, else the set.
            val newest = sources.values.filterIsInstance<SceneryResolver.Source.CueRow>().maxByOrNull { order[it.cueId] ?: -1 }
            TrackedSceneryDto(
                elementUuid = r.element.uuid.toString(),
                elementName = r.element.name,
                state = sceneryStateObject(SceneryResolver.only(r.state, sources.keys)),
                fromCueId = newest?.cueId,
                fromCueLabel = newest?.cueLabel,
                fromSet = newest == null,
            )
        }
        if (only != null) break
    }
    return out
}

/**
 * A sweep took scenery rows off their owners — an element delete (`deleteSceneryForElements`): announce
 * every list that carries them, the cue list, the stack list (its `cues[].scenery` and each stack's
 * set, scenery-programmer plan D13/D14) and the Look list, so no window keeps editing a row for an
 * element that is gone (the desk refuses a whole-list `PUT` naming one).
 */
internal fun sceneryOwnersChanged(state: State) {
    state.show.fixtures.cueListChanged()
    state.show.fixtures.cueStackListChanged()
    state.show.fixtures.lookListChanged()
}

/**
 * Every owner that moves one element (scenery-programmer plan D11): the cues that change it, the
 * stacks whose set holds it, and the Looks that show it while live — `GET
 * stage-elements/{id}/scenery`, the Stage popover's and the element form's *Moves with*. Each entry
 * is the owner's own stored row, never what it tracks: a cue that only inherits the piece from an
 * earlier one is not listed. Cues in show order (their stack's place, then theirs), a loose cue's
 * after them by name, sets in stack order, Looks by name. Must run inside a transaction.
 */
internal fun elementSceneryOf(element: DaoStageElement): ElementSceneryDto {
    // A cue row is listed at each of its cue's entries, in show order — the stack's place, then the
    // entry's (cue model plan P7: the entry names the stack, never the cue).
    val rows = DaoCueSceneryRow.find { DaoCueScenery.element eq element.id }.toList().map { row -> row to entriesOfCue(row.cue) }
    val cueRows = rows
        .flatMap { (row, entries) -> entries.map { entry -> row to entry } }
        .sortedWith(compareBy({ it.second.stack.sortOrder }, { it.second.stackId }, { it.second.ordinal }, { it.second.uuid.toString() }))
    // A loose cue moves it too, when pressed: listed under no stack, by name.
    val looseRows = rows.filter { it.second.isEmpty() }.map { it.first }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.cue.name })
    val setRows = DaoCueStackSceneryRow.find { DaoCueStackScenery.element eq element.id }.toList()
        .sortedWith(compareBy({ it.stack.sortOrder }, { it.stack.id.value }))
    val lookRows = DaoLookSceneryRow.find { DaoLookScenery.element eq element.id }.toList()
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.look.name })
    return ElementSceneryDto(
        cues = cueRows.map { (row, entry) ->
            ElementCueSceneryDto(
                stackId = entry.stackId,
                cueId = row.cue.id.value,
                // The entry's number where it has one, else the cue's name — `trackedSceneryAt`'s label.
                label = entry.cueNumber?.takeIf { it.isNotBlank() } ?: row.cue.name,
                state = storedParamsObject(row.stateJson),
                transitionMs = row.transition?.toMillis(),
            )
        } + looseRows.map { row ->
            ElementCueSceneryDto(
                stackId = null,
                cueId = row.cue.id.value,
                label = row.cue.name,
                state = storedParamsObject(row.stateJson),
                transitionMs = row.transition?.toMillis(),
            )
        },
        sets = setRows.map { row ->
            ElementSetSceneryDto(stackId = row.stack.id.value, name = row.stack.name, state = storedParamsObject(row.stateJson))
        },
        looks = lookRows.map { row ->
            ElementLookSceneryDto(lookId = row.look.id.value, name = row.look.name, state = storedParamsObject(row.stateJson))
        },
    )
}

/** `GET stage-elements/{id}/scenery`: what moves one element, by owner (D11). */
@Serializable
data class ElementSceneryDto(
    val cues: List<ElementCueSceneryDto>,
    val sets: List<ElementSetSceneryDto>,
    val looks: List<ElementLookSceneryDto>,
)

/**
 * A cue that moves the element on GO, on its own clock ([transitionMs]; null moves with the cue's
 * fade) — once per entry, at that [stackId]; a loose cue once, with no stack.
 */
@Serializable
data class ElementCueSceneryDto(
    val stackId: Int?,
    val cueId: Int,
    val label: String,
    val state: JsonObject,
    val transitionMs: Long?,
)

/** A stack whose set holds the element while it is live. */
@Serializable
data class ElementSetSceneryDto(val stackId: Int, val name: String, val state: JsonObject)

/** A Look that shows the element while live. */
@Serializable
data class ElementLookSceneryDto(val lookId: Int, val name: String, val state: JsonObject)
