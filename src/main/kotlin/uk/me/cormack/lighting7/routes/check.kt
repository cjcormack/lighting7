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
import uk.me.cormack.lighting7.show.CheckAxis
import uk.me.cormack.lighting7.show.CheckDirection
import uk.me.cormack.lighting7.show.CheckManager
import uk.me.cormack.lighting7.show.CheckMark
import uk.me.cormack.lighting7.show.CheckOrder
import uk.me.cormack.lighting7.show.CheckState
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.show.checkListing
import uk.me.cormack.lighting7.state.State

/**
 * Check's REST doors (phone-views plan §3, `docs/check-engineering.md`): the commands, as Locate's
 * toggle and GO are. The state is also broadcast as `check.state` (`plugins/CheckSocket.kt`), and the
 * level strip's drag is the inbound `check.level`. Current project only, and both roles (D26): a check
 * is a runtime gesture that stores nothing.
 *
 * - `GET /projects/{id}/check` — the state.
 * - `POST …/check/start {order?, group?, at?}` — start, or resume at `at` or where it left off; an
 *   `order` rebuilds the list. 409 `CHECK_BLIND` under Blind. A list rebuilt in a group's order whose
 *   group has gone is built by bar.
 * - `POST …/check/step {direction, mark?}` — `NEXT` or `LAST`, marking the fixture left with `mark`;
 *   409 `CHECK_NOT_STARTED` with no check running.
 * - `POST …/check/go-to {key}` — bring `key` up; 404 `CHECK_NOT_IN_LIST` for one not in the list.
 * - `PUT …/check {alone?, order?, group?}` — the settings, in one publish; an `order` rebuilds the list,
 *   keeping the fixture up where the new list has it. A group's order needs `group`: 400
 *   `CHECK_GROUP_REQUIRED`, 404 `CHECK_GROUP_UNKNOWN`. A `group` with any other order, or none, is 400
 *   `CHECK_GROUP_WITHOUT_ORDER`, here and on start.
 * - `POST …/check/mark {key, mark}` — mark `OK`, or clear with `null`, without stepping.
 * - `POST …/check/end` — release everything it holds; the list, the place in it and the marks are kept.
 * - `POST …/check/reset` — *New check*: end, and clear the list, the place and the marks.
 */
internal fun Route.routeApiRestCheck(state: State) {
    get<CheckResource> { resource ->
        withCurrentProject(state, resource.projectId) { call.respond(checkStateDto(state.show)) }
    }
    post<CheckStartResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val request = call.receive<CheckStartRequest>()
            val show = state.show
            val startedBy = call.authenticatedUserOrNull?.displayName ?: DESK
            respondCheck(show) {
                show.checkManager.start(show.checkRig, startedBy, request.at, request.order, request.group) { order, group ->
                    checkListing(show, order, group)
                }
            }
        }
    }
    post<CheckStepResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val request = call.receive<CheckStepRequest>()
            val show = state.show
            respondCheck(show) { show.checkManager.step(show.checkRig, request.direction, request.mark) }
        }
    }
    post<CheckGoToResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val request = call.receive<CheckGoToRequest>()
            val show = state.show
            respondCheck(show) { show.checkManager.goTo(show.checkRig, request.key) }
        }
    }
    post<CheckMarkResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val request = call.receive<CheckMarkRequest>()
            val show = state.show
            respondCheck(show) { show.checkManager.mark(request.key, request.mark) }
        }
    }
    put<CheckResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val request = call.receive<CheckSettingsRequest>()
            val show = state.show
            respondCheck(show) {
                show.checkManager.settings(show.checkRig, request.order, request.group, request.alone) { order, group ->
                    checkListing(show, order, group)
                }
            }
        }
    }
    post<CheckEndResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val show = state.show
            respondCheck(show) { show.checkManager.end(show.checkRig) }
        }
    }
    post<CheckResetResource> { resource ->
        withCurrentProject(state, resource.projectId) {
            val show = state.show
            respondCheck(show) { show.checkManager.reset(show.checkRig) }
        }
    }
}

private const val DESK = "Desk"

private suspend fun RoutingContext.respondCheck(show: Show, change: () -> CheckState) {
    val next = try {
        change()
    } catch (refused: CheckManager.Refused) {
        val status = when (refused.code) {
            CheckManager.CODE_NOT_IN_LIST, CheckManager.CODE_GROUP_UNKNOWN -> HttpStatusCode.NotFound
            CheckManager.CODE_GROUP_REQUIRED, CheckManager.CODE_GROUP_WITHOUT_ORDER -> HttpStatusCode.BadRequest
            else -> HttpStatusCode.Conflict
        }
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
        group = check.group,
        list = check.list,
        apart = check.apart,
        current = check.current,
        level = check.level,
        alone = check.alone,
        startedBy = check.startedBy,
        marks = check.marks.mapValues { it.value.name },
        reasons = show.checkRig.reasons(check).map { it.name },
        nudge = check.nudge?.let { CheckNudgeDto(it.pan, it.tilt) },
        pad = check.pad?.let { CheckPadDto(it.pan.toDto(), it.tilt.toDto()) },
    )

private fun CheckAxis.toDto() = CheckAxisDto(locate, min, max, centre)

@Serializable
data class CheckStateDto(
    val projectId: Int,
    val active: Boolean,
    /** How the list is ordered: `BAR`, `ADDRESS`, `GROUP` or `SELECTION`. */
    val order: String,
    /** The group whose member order the list is in, for `GROUP`. */
    val group: String?,
    /** The patches' keys in step order, kept across an *End*. */
    val list: List<String>,
    /** The fixtures the order named that Locate can bring nothing up on: listed, never stepped to. */
    val apart: List<String>,
    /** The key that is up; null for a check started and not yet stepped. */
    val current: String?,
    /** The dimmer level of the fixture up, 0–255. */
    val level: Int,
    val alone: Boolean,
    /** The display name of whoever started it. */
    val startedBy: String?,
    /** The fixtures marked, by key: `OK`. Kept across an *End* until *New check*. */
    val marks: Map<String, String>,
    /**
     * Why the fixture up does not show (`VENUE_HOLD`, `RIG_SAFE`, `BLACKOUT`, `GRAND_MASTER`, `BLIND`, `PARKED`),
     * widest first; the card names the first.
     */
    val reasons: List<String>,
    /** The pad's nudge of the fixture up, in coarse DMX steps off its locate; null when it has none. */
    val nudge: CheckNudgeDto? = null,
    /**
     * The unit the pad aims on the fixture up; null when nothing is up, or it has no pan and tilt it can
     * move (none, or parked).
     */
    val pad: CheckPadDto? = null,
)

@Serializable
data class CheckNudgeDto(val pan: Double, val tilt: Double)

/** The pad's unit, each axis in coarse DMX steps, a fine step being 1/256 of one. */
@Serializable
data class CheckPadDto(val pan: CheckAxisDto, val tilt: CheckAxisDto)

/** Where Locate puts an axis, its range, and the centre *Centre* lands it at. */
@Serializable
data class CheckAxisDto(val locate: Double, val min: Double, val max: Double, val centre: Double)

@Serializable
internal data class CheckStartRequest(val at: String? = null, val order: CheckOrder? = null, val group: String? = null)

@Serializable
internal data class CheckStepRequest(val direction: CheckDirection, val mark: CheckMark? = null)

@Serializable
internal data class CheckGoToRequest(val key: String)

@Serializable
internal data class CheckMarkRequest(val key: String, val mark: CheckMark? = null)

@Serializable
internal data class CheckSettingsRequest(val alone: Boolean? = null, val order: CheckOrder? = null, val group: String? = null)

@Resource("/{projectId}/check")
internal data class CheckResource(val projectId: String)

@Resource("/{projectId}/check/start")
internal data class CheckStartResource(val projectId: String)

@Resource("/{projectId}/check/step")
internal data class CheckStepResource(val projectId: String)

@Resource("/{projectId}/check/go-to")
internal data class CheckGoToResource(val projectId: String)

@Resource("/{projectId}/check/mark")
internal data class CheckMarkResource(val projectId: String)

@Resource("/{projectId}/check/end")
internal data class CheckEndResource(val projectId: String)

@Resource("/{projectId}/check/reset")
internal data class CheckResetResource(val projectId: String)
