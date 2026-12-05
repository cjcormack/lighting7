package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.get
import io.ktor.server.resources.post
import io.ktor.server.resources.put
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.auth.authenticatedUserOrNull
import uk.me.cormack.lighting7.show.CheckDirection
import uk.me.cormack.lighting7.show.CheckManager
import uk.me.cormack.lighting7.show.CheckState
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.show.checkListByBar
import uk.me.cormack.lighting7.state.State

/**
 * Check's REST doors (phone-views plan §3, `docs/check-engineering.md`): the commands, as Locate's
 * toggle and GO are. The state is also broadcast as `check.state` (`plugins/CheckSocket.kt`), and the
 * level strip's drag is the inbound `check.level`. Current project only, and both roles (D26): a check
 * is a runtime gesture that stores nothing.
 *
 * - `GET /projects/{id}/check` — the state.
 * - `POST …/check/start {at?}` — start, or resume at `at` or where it left off; 409 `CHECK_BLIND`
 *   under Blind.
 * - `POST …/check/step {direction}` — `NEXT` or `LAST`; 409 `CHECK_NOT_STARTED` with no check running.
 * - `PUT …/check {alone?}` — the settings.
 * - `POST …/check/end` — release everything it holds; the list and the place in it are kept.
 */
internal fun Route.routeApiRestCheck(state: State) {
    get<CheckResource> { resource ->
        withCurrentProject(state, resource.projectId) { call.respond(checkStateDto(state.show)) }
    }
    post<CheckStartResource> { resource ->
        withCurrentProject(state, resource.projectId) { project ->
            val request = call.receive<CheckStartRequest>()
            val show = state.show
            val startedBy = call.authenticatedUserOrNull?.displayName ?: DESK
            respondCheck(show) {
                val rig = show.checkRig
                show.checkManager.start(rig, startedBy, request.at) {
                    checkListByBar(state.database, project.id.value, rig::steppable)
                }
            }
        }
    }
    post<CheckStepResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val request = call.receive<CheckStepRequest>()
            val show = state.show
            respondCheck(show) { show.checkManager.step(show.checkRig, request.direction) }
        }
    }
    put<CheckResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val request = call.receive<CheckSettingsRequest>()
            val show = state.show
            respondCheck(show) {
                request.alone?.let { show.checkManager.setAlone(show.checkRig, it) } ?: show.checkManager.state.value
            }
        }
    }
    post<CheckEndResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val show = state.show
            respondCheck(show) { show.checkManager.end(show.checkRig) }
        }
    }
}

private const val DESK = "Desk"

private suspend fun RoutingContext.respondCheck(show: Show, change: () -> CheckState) {
    val next = try {
        change()
    } catch (refused: CheckManager.Refused) {
        val status = if (refused.code == CheckManager.CODE_NOT_IN_LIST) HttpStatusCode.NotFound else HttpStatusCode.Conflict
        call.respond(status, ErrorResponse(refused.message ?: refused.code, refused.code))
        return
    }
    call.respond(checkStateDto(show, next))
}

/** The check on [show] as the REST doors and `check.state` send it, its reasons read now. */
internal fun checkStateDto(show: Show, check: CheckState = show.checkManager.state.value): CheckStateDto =
    CheckStateDto(
        projectId = show.project.id.value,
        active = check.active,
        order = check.order.name,
        list = check.list,
        current = check.current,
        level = check.level,
        alone = check.alone,
        startedBy = check.startedBy,
        reasons = show.checkRig.reasons(check).map { it.name },
    )

@Serializable
data class CheckStateDto(
    val projectId: Int,
    val active: Boolean,
    /** How the list is ordered: `BAR`. */
    val order: String,
    /** The patches' keys in step order, kept across an *End*. */
    val list: List<String>,
    /** The key that is up; null for a check started and not yet stepped. */
    val current: String?,
    /** The dimmer level of the fixture up, 0–255. */
    val level: Int,
    val alone: Boolean,
    /** The display name of whoever started it. */
    val startedBy: String?,
    /** Why the fixture up does not show (`PARKED`, `BLIND`), in the order the card names them. */
    val reasons: List<String>,
)

@Serializable
internal data class CheckStartRequest(val at: String? = null)

@Serializable
internal data class CheckStepRequest(val direction: CheckDirection)

@Serializable
internal data class CheckSettingsRequest(val alone: Boolean? = null)

@Resource("/{projectId}/check")
internal data class CheckResource(val projectId: String)

@Resource("/{projectId}/check/start")
internal data class CheckStartResource(val projectId: String)

@Resource("/{projectId}/check/step")
internal data class CheckStepResource(val projectId: String)

@Resource("/{projectId}/check/end")
internal data class CheckEndResource(val projectId: String)
