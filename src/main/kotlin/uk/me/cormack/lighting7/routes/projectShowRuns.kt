package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.delete
import io.ktor.server.resources.get
import io.ktor.server.resources.patch
import io.ktor.server.resources.put
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.dao.with
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.auth.requireAdmin
import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.INTERVAL_LENGTH_MAX
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.models.SHOW_REPORT_MAX
import uk.me.cormack.lighting7.models.ShowPhase
import uk.me.cormack.lighting7.models.ShowRunEnd
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.ShowRunMarkKind
import uk.me.cormack.lighting7.models.deleteWithMarks
import uk.me.cormack.lighting7.models.isCurtainTime
import uk.me.cormack.lighting7.models.isIntervalLength
import uk.me.cormack.lighting7.models.toIsoUtc
import uk.me.cormack.lighting7.state.State
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * A show's runs and its show settings (show-time plan §3, D10, D16); `docs/api-reference.md` lists
 * each endpoint and its refusals. Runs are a log (D13): no write here makes a show-history entry.
 */
internal fun Route.routeApiRestProjectShowRuns(state: State) {
    get<ShowRunsResource> { resource ->
        withProject(state, resource.projectId) { project ->
            call.respond(transaction(state.database) { showRunsOf(project) })
        }
    }

    get<ShowRunResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val run = transaction(state.database) { findRun(project, resource.uuid)?.toDto() }
                ?: return@get runNotFound()
            call.respond(run)
        }
    }

    patch<ShowRunResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val request = receiveOrNull<UpdateShowRunRequest>() ?: return@patch refuse(
                SHOW_RUN_INVALID, "The body is not a run change; kind is one of ${ShowRunKind.entries.joinToString()}",
            )
            val report = request.showReport?.let { raw ->
                raw.takeIf { it.length <= SHOW_REPORT_MAX }
                    ?: return@patch refuse(SHOW_RUN_INVALID, "A show report is at most $SHOW_REPORT_MAX characters")
            }
            val curtain = request.curtainAt?.let { raw ->
                if (raw.isEmpty()) Cleared else runCatching { CurtainAt(Instant.parse(raw)) }.getOrNull()
                    ?: return@patch refuse(SHOW_RUN_INVALID, "curtainAt is not an ISO-8601 instant")
            }
            val run = changeShowRun(state, project, resource.uuid, request.kind, report, curtain) ?: return@patch runNotFound()
            call.respond(run)
        }
    }

    delete<ShowRunResource> { resource ->
        call.requireAdmin()
        withProject(state, resource.parent.projectId) { project ->
            // The live show's recorder deletes its own project's runs, so no write of its can bring one back.
            val uuid = runCatching { UUID.fromString(resource.uuid) }.getOrNull() ?: return@delete runNotFound()
            val byRecorder = if (state.isCurrentProject(project)) state.show.showRunRecorder.deleteRun(uuid) else null
            val deleted = byRecorder ?: transaction(state.database) {
                findRun(project, resource.uuid)?.deleteWithMarks() != null
            }
            if (!deleted) return@delete runNotFound()
            if (byRecorder == null) state.show.fixtures.showRunsChanged(project.id.value)
            call.respond(HttpStatusCode.NoContent)
        }
    }

    get<ShowSettingsResource> { resource ->
        withProject(state, resource.projectId) { project ->
            call.respond(transaction(state.database) { DaoProject[project.id].showSettings() })
        }
    }

    put<ShowSettingsResource> { resource ->
        withProject(state, resource.projectId) { project ->
            val request = receiveOrNull<ShowSettingsDto>()
                ?: return@put refuse(SHOW_SETTINGS_INVALID, "The body is not show settings")
            if (request.curtainTime != null && !isCurtainTime(request.curtainTime)) {
                return@put refuse(SHOW_SETTINGS_INVALID, "curtainTime is a 24-hour HH:mm")
            }
            val interval = request.intervalLengthMs?.let { Duration.ofMillis(it) }
            if (interval != null && !isIntervalLength(interval)) {
                return@put refuse(SHOW_SETTINGS_INVALID, "intervalLengthMs is more than 0 and at most ${INTERVAL_LENGTH_MAX.toMillis()}")
            }
            // Untracked: the panel's edits stay out of the show history (D13). An untracked change to a
            // field no entry changes is patched into the entries, never a clear.
            val settings = withContext(WriteOrigin.untracked()) {
                transaction(state.database) {
                    val current = DaoProject[project.id]
                    if (current.kind != ProjectKind.SHOW) return@transaction null
                    current.curtainTime = request.curtainTime
                    current.intervalLength = interval
                    current.showSettings()
                }
            } ?: return@put call.respond(
                HttpStatusCode.Conflict,
                ErrorResponse("Only a show has show settings", SHOW_SETTINGS_NOT_A_SHOW),
            )
            state.show.fixtures.projectDetailsChanged(project.id.value)
            call.respond(settings)
        }
    }
}

internal sealed interface CurtainChange
internal data object Cleared : CurtainChange
internal class CurtainAt(val at: Instant) : CurtainChange

/**
 * Changes [project]'s run [uuidText]: its type, its show report (`""` clears it) and its curtain, each
 * left alone when null. Tells the live recorder, announces it, and answers the run, or null when the
 * project has no such run. The PATCH route's and `set_show_run`'s one write.
 */
internal fun changeShowRun(
    state: State,
    project: DaoProject,
    uuidText: String,
    kind: ShowRunKind?,
    report: String?,
    curtain: CurtainChange? = null,
): ShowRunDto? {
    val run = transaction(state.database) {
        val run = findRun(project, uuidText) ?: return@transaction null
        kind?.let { run.kind = it }
        if (report != null) run.showReport = report.ifEmpty { null }
        when (curtain) {
            Cleared -> run.curtainAt = null
            is CurtainAt -> run.curtainAt = curtain.at.truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
            null -> Unit
        }
        run.toDto()
    } ?: return null
    if (state.isCurrentProject(project)) state.show.showRunRecorder.runEdited(UUID.fromString(run.uuid))
    state.show.fixtures.showRunsChanged(project.id.value)
    return run
}

/** [project]'s runs, newest first, with their marks. Inside a transaction. */
internal fun showRunsOf(project: DaoProject): List<ShowRunDto> =
    DaoShowRun.find { DaoShowRuns.project eq project.id }
        .with(DaoShowRun::marks)
        .sortedWith(compareByDescending<DaoShowRun> { it.startedAt }.thenBy { it.uuid })
        .map { it.toDto() }

/** [project]'s run [uuidText], or null. Inside a transaction. */
internal fun findRun(project: DaoProject, uuidText: String): DaoShowRun? {
    val uuid = runCatching { UUID.fromString(uuidText) }.getOrNull() ?: return null
    return DaoShowRun.find { (DaoShowRuns.uuid eq uuid) and (DaoShowRuns.project eq project.id) }.firstOrNull()
}

private fun DaoProject.showSettings() = ShowSettingsDto(curtainTime = curtainTime, intervalLengthMs = intervalLength?.toMillis())

/** The body, or null when it does not decode, so the refusal carries this route's own code. */
private suspend inline fun <reified T : Any> RoutingContext.receiveOrNull(): T? =
    runCatching { call.receive<T>() }.getOrElse { e ->
        if (e is CancellationException) throw e
        null
    }

private suspend fun RoutingContext.refuse(code: String, message: String) {
    call.respond(HttpStatusCode.BadRequest, ErrorResponse(message, code))
}

private suspend fun RoutingContext.runNotFound() {
    call.respond(HttpStatusCode.NotFound, ErrorResponse("No such run", SHOW_RUN_NOT_FOUND))
}

internal fun DaoShowRun.toDto() = ShowRunDto(
    uuid = uuid.toString(),
    kind = kind,
    startedAt = startedAt.toIsoUtc(),
    endedAt = endedAt?.toIsoUtc(),
    endedBy = endedBy,
    curtainAt = curtainAt?.toIsoUtc(),
    intervalLengthMs = intervalLength?.toMillis(),
    showReport = showReport,
    marks = orderedMarks().map { m ->
        ShowRunMarkDto(
            uuid = m.uuid.toString(),
            kind = m.kind,
            phase = m.phase,
            bookmarkUuid = m.bookmarkUuid?.toString(),
            label = m.label,
            title = m.title,
            cueNumber = m.cueNumber,
            startedAt = m.startedAt.toIsoUtc(),
            endedAt = m.endedAt?.toIsoUtc(),
        )
    },
)

@Resource("/{projectId}/show-runs")
data class ShowRunsResource(val projectId: String)

@Resource("/{uuid}")
data class ShowRunResource(val parent: ShowRunsResource, val uuid: String)

@Resource("/{projectId}/show-settings")
data class ShowSettingsResource(val projectId: String)

@Serializable
data class ShowRunDto(
    val uuid: String,
    val kind: ShowRunKind,
    val startedAt: String,
    /** Null while the run is open. */
    val endedAt: String? = null,
    val endedBy: ShowRunEnd? = null,
    val curtainAt: String? = null,
    val intervalLengthMs: Long? = null,
    val showReport: String? = null,
    val marks: List<ShowRunMarkDto> = emptyList(),
)

@Serializable
data class ShowRunMarkDto(
    val uuid: String,
    val kind: ShowRunMarkKind,
    val phase: ShowPhase? = null,
    val bookmarkUuid: String? = null,
    val label: String? = null,
    val title: String? = null,
    val cueNumber: String? = null,
    val startedAt: String,
    val endedAt: String? = null,
)

@Serializable
data class UpdateShowRunRequest(
    val kind: ShowRunKind? = null,
    /** The new show report; `""` clears it, and absent leaves it. */
    val showReport: String? = null,
    /** The run's booked curtain, an ISO-8601 instant; `""` clears it, and absent leaves it. */
    val curtainAt: String? = null,
)

@Serializable
data class ShowSettingsDto(
    /** Curtain up, a local 24-hour `HH:mm`; null when unset. */
    val curtainTime: String? = null,
    /** The interval's booked length; null when unset. */
    val intervalLengthMs: Long? = null,
)

internal const val SHOW_RUN_INVALID = "SHOW_RUN_INVALID"
internal const val SHOW_RUN_NOT_FOUND = "SHOW_RUN_NOT_FOUND"
internal const val SHOW_SETTINGS_INVALID = "SHOW_SETTINGS_INVALID"
internal const val SHOW_SETTINGS_NOT_A_SHOW = "SHOW_SETTINGS_NOT_A_SHOW"
