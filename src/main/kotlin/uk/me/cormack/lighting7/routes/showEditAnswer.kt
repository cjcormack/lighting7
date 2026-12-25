package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.DefaultJson
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStacks
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.state.State

/**
 * What a write to a cue, an entry or a stack answers where its window asks with `?after=`, in place of the
 * reads it would make next: [answer] is what the route answers without it.
 *
 * - `after=stacks` is for a write that moves a stack's list: [stacks].
 * - `after=cues` is for one cue's fields, or an entry's follow: [cues], for the stack `stack=` names, with
 *   the cues `open=` names whole.
 *
 * Both are null where they could not be read: the write has saved, so the window reads again itself.
 */
@Serializable
internal data class ShowEditAnswer(
    val answer: JsonElement? = null,
    val stacks: StacksAfterDto? = null,
    val cues: StackCuesDto? = null,
)

/** The stacks a write changed, as `GET …/cue-stacks` lists them, and every stack's place. */
@Serializable
internal data class StacksAfterDto(
    val changed: List<CueStackDetails>,
    /** Every stack in show order: one the window has and this does not has gone. */
    val order: List<StackPlaceDto>,
    /** The Move in dark plans of the changed stacks `dark=` names. */
    val moveInDark: List<StackMoveInDarkPlanDto> = emptyList(),
)

@Serializable
internal data class StackPlaceDto(val id: Int, val sortOrder: Int)

/**
 * Answers [answer] (null for an empty body), with what [stackIds] or the cue [cueId] are now where the
 * request asks ([ShowEditAnswer]).
 */
internal suspend inline fun <reified T : Any> ApplicationCall.respondShowEdit(
    state: State,
    project: DaoProject,
    answer: T?,
    stackIds: Collection<Int>,
    cueId: Int? = null,
    status: HttpStatusCode = HttpStatusCode.OK,
) {
    val after = request.queryParameters["after"]
    if (after == null) {
        if (answer == null) respond(status) else respond(status, answer)
        return
    }
    val body = showEditAnswer(state, project, answer?.let { DefaultJson.encodeToJsonElement(it) }, after, stackIds, cueId)
    respond(if (status == HttpStatusCode.NoContent) HttpStatusCode.OK else status, body)
}

internal suspend fun ApplicationCall.showEditAnswer(
    state: State,
    project: DaoProject,
    answer: JsonElement?,
    after: String,
    stackIds: Collection<Int>,
    cueId: Int?,
): ShowEditAnswer {
    val query = request.queryParameters
    val stackId = query["stack"]?.toIntOrNull()
    return try {
        // The screens' lane, so a GO never waits behind it.
        withContext(DbLane.screenRead()) {
            when {
                after == "stacks" -> ShowEditAnswer(answer, stacks = stacksAfter(state, project, stackIds.toSet(), idsIn(query["dark"]).orEmpty()))
                after == "cues" && cueId != null && stackId != null && holdsStack(state, project, stackId) ->
                    ShowEditAnswer(answer, cues = readStackCues(state, project, stackId, setOf(cueId), idsIn(query["open"]).orEmpty(), tracks = false))
                else -> ShowEditAnswer(answer)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("An edit saved, but what it left could not be read", e)
        ShowEditAnswer(answer)
    }
}

private fun holdsStack(state: State, project: DaoProject, stackId: Int): Boolean =
    transaction(state.database) { DaoCueStack.findById(stackId)?.project?.id == project.id }

private fun stacksAfter(state: State, project: DaoProject, stackIds: Set<Int>, dark: Set<Int>): StacksAfterDto {
    val current = state.isCurrentProject(project)
    val (changed, order) = transaction(state.database) {
        val all = DaoCueStack.find { DaoCueStacks.project eq project.id }
            .orderBy(DaoCueStacks.sortOrder to SortOrder.ASC, DaoCueStacks.name to SortOrder.ASC)
            .toList()
        val changed = all.filter { it.id.value in stackIds }
        cueStackDetailsOf(changed, current, state.show.cueStackManager) to all.map { StackPlaceDto(it.id.value, it.sortOrder) }
    }
    val plans = changed.filter { it.id in dark }.map { stack ->
        transaction(state.database) { stackMoveInDarkPlan(state, DaoCueStack[stack.id], rigLoaded = current) }
    }
    return StacksAfterDto(changed, order, plans)
}

private val log = LoggerFactory.getLogger("uk.me.cormack.lighting7.routes.showEditAnswer")
