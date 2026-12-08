package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.SHOW_REPORT_MAX
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.plugins.toMessage
import uk.me.cormack.lighting7.routes.ShowRunDto
import uk.me.cormack.lighting7.routes.changeShowRun
import uk.me.cormack.lighting7.routes.findRun
import uk.me.cormack.lighting7.routes.showRunsOf
import uk.me.cormack.lighting7.routes.toDto
import uk.me.cormack.lighting7.state.State
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Show time over MCP: the clock for `get_current_state`'s `showTime`, and
 * the current show's runs through `get_show_runs` and `set_show_run`. Each reads and writes what the
 * REST routes do (`routes/projectShowRuns.kt`, `routes/projectShowTime.kt`); a run is a log, so no
 * write here makes a show-history entry (D13).
 */
internal class ShowTimeTools(private val state: State) {

    /**
     * The live show's clock as `showTime.state` says it now, without the frame's own type; null while the
     * clock is another project's, as it is for a moment while the desk changes show.
     */
    suspend fun clock(): JsonObject? {
        val recorder = state.show.showRunRecorder
        recorder.flush()
        val snapshot = recorder.state.value
        if (snapshot.projectId != state.projectManager.currentProject.id.value) return null
        val frame = snapshot.toMessage(recorder.clock.instant())
        return buildJsonObject {
            put("running", frame.running)
            frame.phase?.let { put("phase", it.name) }
            put("recorded", frame.recorded)
            if (frame.nextRecorded != frame.recorded) put("nextRecorded", frame.nextRecorded)
            frame.runId?.let { put("runId", it) }
            frame.kind?.let { put("kind", it.name) }
            frame.actLabel?.let { put("act", it) }
            frame.sceneLabel?.let { put("scene", it) }
            frame.targetLabel?.let { put("nextAct", it) }
            frame.elapsedMs?.let { put("elapsedMs", it) }
            frame.remainingMs?.let { put("remainingMs", it) }
            frame.totalMs?.let { put("totalMs", it) }
            frame.curtainAt?.let { put("curtainAt", it) }
            frame.intervalLengthMs?.let { put("intervalLengthMs", it) }
            if (frame.cameDown) put("cameDown", true)
        }
    }

    suspend fun getShowRuns(input: JsonObject): ToolExecutionResult {
        val runId = input.stringOrNull("runId") { return refused(it) }
        val limit = when (val raw = input["limit"]) {
            null -> SHOW_RUNS_LIST_DEFAULT
            else -> (raw as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in 1..SHOW_RUNS_LIST_MAX }
                ?: return refused("limit is a whole number from 1 to $SHOW_RUNS_LIST_MAX")
        }
        val current = currentRunId()
        val project = state.projectManager.currentProject
        if (runId != null) {
            val run = transaction(state.database) { findRun(DaoProject[project.id], runId)?.toDto() }
                ?: return refused("No run $runId in this show (get_show_runs lists them)")
            return ToolExecutionResult(
                success = true,
                description = "Run ${run.uuid} (${run.kind}, ${run.marks.size} marks)",
                result = buildJsonObject {
                    putRun(run, current)
                    putJsonArray("marks") {
                        run.marks.forEach { mark ->
                            addJsonObject {
                                put("kind", mark.kind.name)
                                mark.phase?.let { put("phase", it.name) }
                                mark.title?.let { put("title", it) }
                                mark.label?.let { put("label", it) }
                                mark.bookmarkUuid?.let { put("bookmarkUuid", it) }
                                mark.cueNumber?.let { put("cueNumber", it) }
                                put("startedAt", mark.startedAt)
                                mark.endedAt?.let { put("endedAt", it) }
                                lengthMs(mark.startedAt, mark.endedAt)?.let { put("lengthMs", it) }
                            }
                        }
                    }
                }.toString(),
            )
        }
        val runs = transaction(state.database) { showRunsOf(DaoProject[project.id]) }
        return ToolExecutionResult(
            success = true,
            description = "${runs.size} run(s)",
            result = buildJsonObject {
                putJsonArray("runs") {
                    runs.take(limit).forEach { run -> addJsonObject { putRun(run, current) } }
                }
                if (runs.size > limit) put("more", runs.size - limit)
            }.toString(),
        )
    }

    suspend fun setShowRun(input: JsonObject): ToolExecutionResult {
        val kindText = input.stringOrNull("kind") { return refused(it) }
        val runIdText = input.stringOrNull("runId") { return refused(it) }
        val kind = kindText?.let { text ->
            ShowRunKind.entries.firstOrNull { it.name == text }
                ?: return refused("kind is one of ${ShowRunKind.entries.joinToString()}")
        }
        val report = input["showReport"]?.let { raw ->
            (raw as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return refused("showReport is a string")
        }
        if (kind == null && report == null) return refused("Give kind, showReport, or both")
        if (report != null && report.length > SHOW_REPORT_MAX) {
            return refused("A show report is at most $SHOW_REPORT_MAX characters")
        }
        val project = transaction(state.database) { DaoProject[state.projectManager.currentProject.id] }
        val runId = runIdText ?: tonightsRunId(project).getOrElse { return refused(it.message!!) }
        val run = changeShowRun(state, project, runId, kind, report)
            ?: return refused("No run $runId in this show (get_show_runs lists them)")
        return ToolExecutionResult(
            success = true,
            description = "Run ${run.uuid} is a ${run.kind}" + (if (report != null) ", show report ${if (report.isEmpty()) "cleared" else "set"}" else ""),
            result = buildJsonObject { putRun(run, currentRunId()) }.toString(),
        )
    }

    /**
     * The run `set_show_run` changes without a runId: the one the clock holds, while it has not come down
     * and started on today's show day. Otherwise a desk left up overnight would retag last night's run.
     */
    private suspend fun tonightsRunId(project: DaoProject): Result<String> {
        val recorder = state.show.showRunRecorder
        recorder.flush()
        val snapshot = recorder.state.value
        val held = snapshot.runUuid ?: return Result.failure(
            IllegalStateException(
                if (snapshot.recorded) "No run tonight: give runId (get_show_runs lists them)"
                else "Tonight's run is not recorded, so there is nothing to change: the operator turns recording on from the show clock's panel",
            ),
        )
        val startedAt = transaction(state.database) { findRun(project, held.toString())?.startedAt }
        val refusal = when {
            snapshot.cameDown -> "The run the clock holds has come down"
            startedAt == null || recorder.showDay(startedAt) != recorder.showDay(recorder.clock.instant()) ->
                "The run the clock holds is from another show day"
            else -> return Result.success(held.toString())
        }
        return Result.failure(IllegalStateException("$refusal: give runId (get_show_runs lists them), or set the type after Start"))
    }

    /** The run the live show's clock holds, once every event before this call has landed; null when it holds no stored run. */
    private suspend fun currentRunId(): UUID? {
        val recorder = state.show.showRunRecorder
        recorder.flush()
        return recorder.state.value.runUuid
    }

    private fun JsonObjectBuilder.putRun(run: ShowRunDto, current: UUID?) {
        put("runId", run.uuid)
        if (run.uuid == current?.toString()) put("current", true)
        put("kind", run.kind.name)
        put("startedAt", run.startedAt)
        run.endedAt?.let { put("endedAt", it) }
        run.endedBy?.let { put("endedBy", it.name) }
        run.curtainAt?.let { put("curtainAt", it) }
        run.intervalLengthMs?.let { put("intervalLengthMs", it) }
        run.showReport?.let { put("showReport", it) }
    }

    /** The string at [key], or null when absent; [refuse] with a reason when it is present but not a string. */
    private inline fun JsonObject.stringOrNull(key: String, refuse: (String) -> Nothing): String? {
        val raw = get(key) ?: return null
        return (raw as? JsonPrimitive)?.takeIf { it.isString }?.content ?: refuse("$key is a string")
    }

    private fun lengthMs(startedAt: String, endedAt: String?): Long? =
        endedAt?.let { Duration.between(Instant.parse(startedAt), Instant.parse(it)).toMillis() }

    private fun refused(message: String) = ToolExecutionResult(
        success = false,
        description = message,
        result = buildJsonObject { put("error", message) }.toString(),
    )
}
