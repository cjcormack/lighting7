package uk.me.cormack.lighting7.plugins

import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.isSuccess
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.ApplicationSendPipeline
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import uk.me.cormack.lighting7.auth.AuthenticatedUser
import uk.me.cormack.lighting7.auth.authenticatedUserOrNull
import uk.me.cormack.lighting7.cloud.McpRelay
import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.history.HistoryService
import uk.me.cormack.lighting7.history.ProgrammerHistory
import uk.me.cormack.lighting7.history.SavedAnswer
import uk.me.cormack.lighting7.history.SavedChanges
import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.routes.ErrorResponse
import uk.me.cormack.lighting7.state.State

/**
 * The write origin's doors (undo plan §3.2): REST here, the socket in `Sockets.kt`, MCP in
 * `McpProtocol.callTool`, surfaces in `SurfaceInputRouter`. Each runs the request, frame, tool call or
 * input under one [WriteOrigin], so every write it makes is one step of the programmer's history.
 */

/**
 * The source a signed-in caller writes as: their account, Claude's grant through the cloud (named by
 * the client its call names), or the desk with no accounts.
 */
internal fun historySourceOf(user: AuthenticatedUser?): HistorySource = when {
    user == null -> HistorySource.DESK
    user.sessionTokenHash.startsWith(McpRelay.CLOUD_GRANT_PREFIX) -> HistorySource.mcp(user.sessionTokenHash, user.clientName)
    else -> HistorySource.account(user.uuid, user.displayName)
}

/** The request header naming the desk window a REST call comes from: its `windows.state` row id. */
const val DESK_WINDOW_HEADER = "X-Desk-Window"

/**
 * The response header carrying a REST write's request id. The show entry that holds its writes lists it
 * in `requestIds` (`GET /projects/{id}/history`); a write that changed no record is in none.
 */
const val HISTORY_ENTRY_HEADER = "X-History-Entry"

/**
 * The request header that puts a REST write in a many-cell gesture's programmer step, `key;label` with
 * the label URI-encoded: the same step its WS frames' `stepKey` and `stepLabel` name.
 */
const val HISTORY_STEP_HEADER = "X-History-Step"

/**
 * The request header naming a change a window makes, unique to it, on any REST write under
 * `/projects/{id}`. The write is a show entry of its own, or its gesture's ([CHANGE_GESTURE_HEADER]), and
 * the same id again is answered as the first time and applied no second time ([uk.me.cormack.lighting7.history.SavedChanges]).
 */
const val CHANGE_ID_HEADER = "X-Change-Id"

/** A change that arrived after its window asked about it and was told it was not saved: the window has moved on. */
internal const val CODE_CHANGE_DROPPED = "CHANGE_DROPPED"

/**
 * The request header naming the gesture a change is part of, where a window saves one more than once: a
 * drag or a typed note, saved as it goes. Changes naming one gesture are one show entry.
 */
const val CHANGE_GESTURE_HEADER = "X-Change-Gesture"

/**
 * The response header ordering reads against saves: on a read under `/projects/{id}`, every save up to
 * this count is in it; on a write carrying a [CHANGE_ID_HEADER], the count its save made.
 */
const val SAVED_REVISION_HEADER = "X-Saved-Revision"

private val CHANGE_ID = Regex("[A-Za-z0-9_-]{8,64}")

private val PROJECT_PATH = Regex("^/api/rest/projects/(\\d+)(/|$)")

/**
 * A GO, a stop, a standby or a transition tried out, whose call never waits for the undo history to load: the show's, a
 * stack's, a cue's alone, or a busk pad's, which may be any of them, and *Release all pads*.
 */
private val PLAYBACK_PATH = Regex(
    "/projects/[^/]+/(show/(activate|deactivate|advance|go-to)" +
        "|cue-stacks/[^/]+/(activate|deactivate|advance|go-to|standby|transition/play)" +
        "|cues/[^/]+/(apply|stop)" +
        "|busk/pads/([^/]+/press|release-all))/?$",
)

internal fun isPlaybackPath(path: String): Boolean = PLAYBACK_PATH.containsMatchIn(path)

/** The project a REST path names, if it is under `/projects/{id}`. */
internal fun projectIdOfPath(path: String): Int? = PROJECT_PATH.find(path)?.groupValues?.get(1)?.toIntOrNull()

/**
 * Run every REST call that is not a read under an origin of its caller's and the window its
 * [DESK_WINDOW_HEADER] names, labelled from its path for the programmer's history; a route that knows
 * better names its show entry with [historyLabel]. The answer carries the request's id as
 * [HISTORY_ENTRY_HEADER] whether or not it writes anything, and the project the path names — else the
 * current one — has a record cache before the handler runs, so its writes are journaled (§3.2); a GO
 * does not wait for one ([isPlaybackPath]). A write
 * naming a change ([CHANGE_ID_HEADER]) is applied once however often it is sent, and never once its
 * window has been told it was not saved.
 */
// Route.intercept is deprecated in favour of route-scoped plugins, whose `onCall` cannot wrap the rest
// of the pipeline in a coroutine context — the same trade-off as `installProjectWriteGuard`.
@Suppress("DEPRECATION")
internal fun Route.installHistoryOrigin(state: State) {
    intercept(ApplicationCallPipeline.Plugins) {
        val method = call.request.httpMethod
        val path = call.request.path()
        val projectId = projectIdOfPath(path)
        if (method == HttpMethod.Get || method == HttpMethod.Head || method == HttpMethod.Options) {
            // Before the handler reads: a save after this may or may not be in what it reads.
            if (projectId != null) call.response.header(SAVED_REVISION_HEADER, state.history.currentSavedRevision())
            return@intercept
        }
        val window = call.request.headers[DESK_WINDOW_HEADER]?.takeIf { it.isNotBlank() && it.length <= MAX_WINDOW_ID }
        val origin = WriteOrigin(historySourceOf(call.authenticatedUserOrNull), window = window)
        origin.label = restHistoryLabel(path, method)
        historyStepOfHeader(call.request.headers[HISTORY_STEP_HEADER])?.let { (key, label) ->
            origin.coalesceKey = key
            origin.label = label
        }
        if (!isPlaybackPath(path)) {
            state.ensureHistory()
            projectId?.let { state.ensureHistory(it) }
        }
        val changeId = call.request.headers[CHANGE_ID_HEADER]?.takeIf { CHANGE_ID.matches(it) }
        if (changeId == null || projectId == null) {
            call.response.header(HISTORY_ENTRY_HEADER, origin.requestId)
            call.announceOnAnswer(origin, state.history)
            state.history.announcements.whileOpen(origin) { withContext(origin) { proceed() } }
            return@intercept
        }
        origin.ownEntry = true
        origin.changeId = changeId
        origin.gesture = call.request.headers[CHANGE_GESTURE_HEADER]?.takeIf { CHANGE_ID.matches(it) }
        while (true) {
            when (val claim = state.history.savedChanges.claim(projectId, changeId)) {
                is SavedChanges.Claim.Repeat -> {
                    val answer = claim.answer.await() ?: continue
                    call.respondAgain(answer)
                    finish()
                    return@intercept
                }
                SavedChanges.Claim.Dropped -> {
                    call.respond(HttpStatusCode.Conflict, ErrorResponse("This change came too late and was not saved", CODE_CHANGE_DROPPED))
                    finish()
                    return@intercept
                }
                is SavedChanges.Claim.Run -> {
                    call.response.header(HISTORY_ENTRY_HEADER, origin.requestId)
                    val answer = call.captureAnswer(origin, state.history)
                    call.announceOnAnswer(origin, state.history)
                    try {
                        // A window that stops waiting must not stop the save half way, before it is remembered.
                        state.history.announcements.whileOpen(origin) { withContext(origin + NonCancellable) { proceed() } }
                    } finally {
                        // Written, though the answer failed: a repeat is still told it is saved.
                        claim.ticket.finish(
                            answer() ?: origin.savedRevision?.let { SavedAnswer(HttpStatusCode.NoContent.value, null, null, origin.requestId, it) },
                        )
                    }
                    return@intercept
                }
            }
        }
    }
}

/** Tells the windows what the call changed as its answer goes out, when a handler has done all it does. */
private fun PipelineCall.announceOnAnswer(origin: WriteOrigin, history: HistoryService) {
    response.pipeline.intercept(ApplicationSendPipeline.Before) { history.announcements.answering(origin) }
}

/**
 * Stamps the call's answer with the save's count as it is sent, and keeps it: what the result returns is
 * the answer to give again, null for a refusal.
 */
private fun PipelineCall.captureAnswer(origin: WriteOrigin, history: HistoryService): () -> SavedAnswer? {
    var captured: SavedAnswer? = null
    response.pipeline.intercept(ApplicationSendPipeline.Render) { subject ->
        val content = subject as? OutgoingContent ?: return@intercept
        val status = content.status ?: context.response.status() ?: HttpStatusCode.OK
        if (!status.isSuccess()) return@intercept
        val revision = origin.savedRevision ?: history.currentSavedRevision()
        context.response.header(SAVED_REVISION_HEADER, revision)
        captured = SavedAnswer(
            status = status.value,
            contentType = content.contentType?.toString(),
            body = (content as? OutgoingContent.ByteArrayContent)?.bytes(),
            requestId = origin.requestId,
            revision = revision,
        )
    }
    return { captured }
}

private suspend fun ApplicationCall.respondAgain(answer: SavedAnswer) {
    response.header(HISTORY_ENTRY_HEADER, answer.requestId)
    response.header(SAVED_REVISION_HEADER, answer.revision)
    respondBytes(answer.body ?: ByteArray(0), answer.contentType?.let(ContentType::parse), HttpStatusCode.fromValue(answer.status))
}

private const val MAX_WINDOW_ID = 64

/**
 * Name the show-history entry this request makes, in place of one read from the records it changed.
 * Before the write commits: the entry takes its name then.
 */
fun ApplicationCall.historyLabel(label: String) = uk.me.cormack.lighting7.history.historyLabel(label)

/** A REST write's step name, from its method and the last words of its path. */
internal fun restHistoryLabel(path: String, method: HttpMethod = HttpMethod.Post): String {
    val words = path.split('/').filter { it.isNotEmpty() && it.toIntOrNull() == null && it != "api" && it != "rest" }
    if (method == HttpMethod.Delete) {
        return when (words.lastOrNull()) {
            "fx" -> "Stop FX"
            "bypass" -> "End FX bypass"
            null -> "Delete"
            else -> "Delete " + words.last().removeSuffix("s").replace('-', ' ')
        }
    }
    return when (words.lastOrNull()) {
        "fan" -> "Fan"
        "aim" -> "Aim"
        "bypass" -> "Bypass FX"
        "focus" -> "Focus here"
        "fx" -> if (words.getOrNull(words.size - 2) == "programmer") "Add FX" else "Change FX"
        "toggle" -> when {
            "palettes" in words -> "Press palette"
            "looks" in words -> "Press Look"
            "locate" in words -> "Locate"
            else -> "Press"
        }
        "apply" -> when {
            "palettes" in words -> "Apply palette as values"
            "looks" in words -> "Apply Look as values"
            else -> "Apply"
        }
        "press" -> "Press pad"
        "include" -> "Include"
        "update" -> "Update"
        "record" -> "Record"
        "record-look" -> "Record Look"
        "put-into-look" -> "Put into the Look"
        else -> words.lastOrNull()?.replace('-', ' ')?.replaceFirstChar { it.uppercase() } ?: "Change"
    }
}

/**
 * A socket frame's origin: the socket's account and announced window, its label and, for a drag, its
 * gesture. The current project has a record cache before the frame writes, so its writes are journaled.
 */
internal fun SocketScope.writeOrigin(message: InMessage): WriteOrigin {
    state.ensureHistory()
    return WriteOrigin(historySourceOf(user), window = window?.id).apply {
        label = socketHistoryLabel(message)
        coalesceKey = socketCoalesceKey(message)
        if (message is SteppedProgrammerWrite) historyStepOf(message.stepKey, message.stepLabel)?.let { (key, stepLabel) ->
            coalesceKey = key
            label = stepLabel
        }
    }
}

private const val MAX_STEP_KEY = 64
private const val MAX_STEP_LABEL = 80

/** A many-cell gesture's step as a client names it: its coalesce key and its label, bounded. */
internal fun historyStepOf(key: String?, label: String?): Pair<String, String>? {
    val k = key?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_STEP_KEY } ?: return null
    val l = label?.trim()?.takeIf { it.isNotEmpty() }?.let(::boundLabel) ?: return null
    return "${ProgrammerHistory.CLIENT_STEP_PREFIX}$k" to l
}

private fun boundLabel(label: String): String {
    if (label.length <= MAX_STEP_LABEL) return label
    val cut = label.take(MAX_STEP_LABEL)
    return if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
}

/** [HISTORY_STEP_HEADER]'s `key;label`, the label URI-encoded (`encodeURIComponent`, so a `+` is a `+`). */
internal fun historyStepOfHeader(header: String?): Pair<String, String>? {
    val (key, label) = header?.split(';', limit = 2)?.takeIf { it.size == 2 } ?: return null
    val decoded = runCatching { java.net.URLDecoder.decode(label.replace("+", "%2B"), Charsets.UTF_8) }.getOrNull()
    return historyStepOf(key, decoded)
}

private fun target(type: String, key: String) = if (type == "group") "group $key" else key

internal fun socketHistoryLabel(message: InMessage): String = when (message) {
    is ProgrammerSetInMessage -> "${target(message.targetType, message.targetKey)} ${message.attribute}"
    is ProgrammerSetColourInMessage -> "${target(message.targetType, message.targetKey)} colour"
    is ProgrammerSetPositionInMessage -> "${target(message.targetType, message.targetKey)} position"
    is ProgrammerClearEntryInMessage -> "Release ${target(message.targetType, message.targetKey)} ${message.attribute}"
    is ProgrammerClearAllInMessage -> "Clear"
    is ProgrammerClearTargetInMessage -> "Release ${message.targetKey}"
    is ProgrammerAddLayerInMessage -> "Add layer"
    is ProgrammerRemoveLayerInMessage -> "Remove layer"
    is ProgrammerDetachLayerInMessage -> "Detach layer"
    is ProgrammerMoveLayerInMessage -> "Move layer"
    is ProgrammerPatchLayerInMessage -> "Change layer"
    is ProgrammerSetSceneryInMessage -> "Move scenery"
    is ProgrammerClearSceneryInMessage -> "Release scenery"
    is ProgrammerSetTempoInMessage -> "Hold tempo"
    is ProgrammerTapTempoInMessage -> "Tap tempo"
    is ProgrammerHoldTempoInMessage -> "Capture tempo"
    is ProgrammerClearTempoInMessage -> "Release tempo"
    is UpdateChannelInMessage -> "Channel ${message.universe}/${message.id}"
    is UpdateFxInMessage -> "Change FX"
    is RemoveFxInMessage -> "Stop FX"
    is PauseFxInMessage -> "Pause FX"
    is ResumeFxInMessage -> "Resume FX"
    is BypassFxInMessage -> "Bypass FX"
    is EndBypassFxInMessage -> "End FX bypass"
    is ClearFxInMessage -> "Stop all FX"
    is ProgrammerFxToFrontInMessage -> "Bring FX to front"
    else -> message::class.java.getAnnotation(kotlinx.serialization.SerialName::class.java)?.value
        ?: message::class.java.simpleName
}

/** The identity of a gesture that repeats as it is dragged, or null for one that does not. */
internal fun socketCoalesceKey(message: InMessage): String? = when (message) {
    is ProgrammerSetInMessage -> "set|${message.targetType}:${message.targetKey}|${message.attribute}"
    is ProgrammerSetColourInMessage -> "setColour|${message.targetType}:${message.targetKey}|${message.attribute}"
    is ProgrammerSetPositionInMessage -> "setPosition|${message.targetType}:${message.targetKey}"
    is UpdateChannelInMessage -> "updateChannel|${message.universe}:${message.id}"
    is ProgrammerPatchLayerInMessage -> "patchLayer|${message.layerId}"
    is ProgrammerSetSceneryInMessage -> "setScenery|${message.elementUuid}"
    is ProgrammerSetTempoInMessage -> "setTempo|${message.speedMasterUuid}"
    is ProgrammerTapTempoInMessage -> "tapTempo|${message.speedMasterUuid}"
    // The REST door says the same for `PUT /fx/{id}`, so a slider's frames fold whichever door they take.
    is UpdateFxInMessage -> "updateFx|${message.fxId}"
    else -> null
}
