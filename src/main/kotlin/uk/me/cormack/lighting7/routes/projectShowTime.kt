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
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.plugins.ShowTimeStateOutMessage
import uk.me.cormack.lighting7.plugins.toMessage
import uk.me.cormack.lighting7.show.ShowRunRecorder
import uk.me.cormack.lighting7.show.ShowTiming
import uk.me.cormack.lighting7.state.State

/**
 * Show time over REST (show-time plan §3 "The wire", D9, D15–D17): the clock as `showTime.state`
 * says it, with the timing map's act boundaries, and the panel's three writes. Every write is an
 * operator's (D16) and the live show's: the recorder is the current project's.
 */
internal fun Route.routeApiRestProjectShowTime(state: State) {
    get<ShowTimeResource> { resource ->
        withProject(state, resource.projectId) { project ->
            val map = transaction(state.database) { ShowTiming.read(DaoProject[project.id]) }
            val recorder = state.show.showRunRecorder
            val snapshot = if (state.isCurrentProject(project)) recorder.state.value else ShowRunRecorder.Snapshot(project.id.value)
            val clock = snapshot.toMessage(recorder.clock.instant())
            call.respond(ShowTimeDetails(clock, map.boundaries(), map.down?.let { ShowTimeEntryRef(it.stackId, it.entryId) }))
        }
    }

    post<ShowTimeStartActResource> { resource ->
        withCurrentProject(state, resource.parent.projectId, "Show time is the current project's") {
            val recorder = state.show.showRunRecorder
            when (val outcome = recorder.startActNow()) {
                is ShowRunRecorder.StartActOutcome.Refused ->
                    return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(outcome.reason, SHOW_TIME_NO_ACT))
                is ShowRunRecorder.StartActOutcome.Started -> Unit
            }
            respondClock(recorder)
        }
    }

    post<ShowTimeNewRunResource> { resource ->
        withCurrentProject(state, resource.parent.projectId, "Show time is the current project's") {
            val recorder = state.show.showRunRecorder
            recorder.newRun()
            respondClock(recorder)
        }
    }

    put<ShowTimeRecordingResource> { resource ->
        withCurrentProject(state, resource.parent.projectId, "Show time is the current project's") {
            val request = try {
                call.receive<ShowTimeRecordingRequest>()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@put call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("The body is {recorded, kind?}; kind is one of ${ShowRunKind.entries.joinToString()}", SHOW_TIME_INVALID),
                )
            }
            val recorder = state.show.showRunRecorder
            if (!recorder.setRecording(request.recorded, request.kind)) {
                return@put call.respond(HttpStatusCode.Conflict, ErrorResponse("No run to record: start the show first", SHOW_TIME_NO_RUN))
            }
            respondClock(recorder)
        }
    }
}

/** The clock once every write sent before it has landed. */
private suspend fun RoutingContext.respondClock(recorder: ShowRunRecorder) {
    recorder.flush()
    call.respond(recorder.state.value.toMessage(recorder.clock.instant()))
}

/** Each running-order stack's act starts: the first entry of each act in that stack, in show order. Never Down's entry. */
private fun ShowTiming.TimingMap.boundaries(): List<ShowTimeActBoundary> =
    entries.filter { it !== down }.mapNotNull { e -> (e.cls as? ShowTiming.Class.Act)?.let { e to it.act } }
        .distinctBy { (e, act) -> e.stackId to act.key }
        .map { (e, act) -> ShowTimeActBoundary(e.stackId, e.entryId, act.title, act.label, act.bookmarkUuid?.toString()) }

@Resource("/{projectId}/show-time")
data class ShowTimeResource(val projectId: String)

@Resource("/start-act")
data class ShowTimeStartActResource(val parent: ShowTimeResource)

@Resource("/new-run")
data class ShowTimeNewRunResource(val parent: ShowTimeResource)

@Resource("/recording")
data class ShowTimeRecordingResource(val parent: ShowTimeResource)

/** `GET …/show-time`: the clock as `showTime.state` says it, with the map's act boundaries and Down. */
@Serializable
data class ShowTimeDetails(
    val clock: ShowTimeStateOutMessage,
    val acts: List<ShowTimeActBoundary>,
    val down: ShowTimeEntryRef? = null,
)

/** An act's first entry in one stack: where the stack draws its divider. Null [bookmarkUuid] for an act that is its stack (D8). */
@Serializable
data class ShowTimeActBoundary(
    val stackId: Int,
    val firstActEntryId: Int,
    val title: String,
    val label: String? = null,
    val bookmarkUuid: String? = null,
)

@Serializable
data class ShowTimeEntryRef(val stackId: Int, val entryId: Int)

@Serializable
data class ShowTimeRecordingRequest(
    val recorded: Boolean,
    /** The run's type when recording is turned on; absent keeps the type it would take. */
    val kind: ShowRunKind? = null,
)

internal const val SHOW_TIME_INVALID = "SHOW_TIME_INVALID"
internal const val SHOW_TIME_NO_ACT = "SHOW_TIME_NO_ACT"
internal const val SHOW_TIME_NO_RUN = "SHOW_TIME_NO_RUN"
