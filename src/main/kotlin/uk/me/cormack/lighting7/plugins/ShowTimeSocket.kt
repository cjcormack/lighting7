package uk.me.cormack.lighting7.plugins

import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.models.ShowPhase
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.toIsoUtc
import uk.me.cormack.lighting7.show.ShowRunRecorder
import java.time.Duration
import java.time.Instant

/**
 * The `showTime.*` family: one outbound frame and **no inbound**. The desk owns
 * the clock; the frame carries the times at send, and a client anchors them to its own clock on
 * receipt and ticks locally, as it does `moveInDark.state`. Writes are REST (`routes/projectShowTime.kt`).
 */
@Serializable
sealed class ShowTimeOutMessage : OutMessage()

/**
 * The live show's show time. [running] says whether the show runs; [phase] is null while it is
 * stopped, and while it runs between phases (a fresh run before its first GO). [elapsedMs] is the
 * time since the phase began; [remainingMs] a countdown's time left (pre-show to [curtainAt], an
 * interval to its booked length), negative once over; [totalMs] the running time at Down. [runId] is
 * the held run's uuid while it has a stored row, [recorded] whether it is recorded, and
 * [nextRecorded] whether the next run this show day opens is. [cameDown] says the held run ended at
 * Down, so *Not recorded* is the next Start's choice and its type `PATCH show-runs`'; a stopped run
 * is still the open run's case. Sent on connect and on every change of phase, never for time alone.
 */
@Serializable
@SerialName("showTime.state")
data class ShowTimeStateOutMessage(
    val projectId: Int,
    val running: Boolean,
    val runId: String? = null,
    val recorded: Boolean,
    val nextRecorded: Boolean,
    val kind: ShowRunKind? = null,
    val phase: ShowPhase? = null,
    val actLabel: String? = null,
    val sceneLabel: String? = null,
    val targetLabel: String? = null,
    val elapsedMs: Long? = null,
    val remainingMs: Long? = null,
    val totalMs: Long? = null,
    val curtainAt: String? = null,
    val intervalLengthMs: Long? = null,
    val cameDown: Boolean = false,
) : ShowTimeOutMessage()

/** [this] as the frame says it at [now]. */
internal fun ShowRunRecorder.Snapshot.toMessage(now: Instant): ShowTimeStateOutMessage {
    val elapsed = phaseStartedAt?.takeIf { phase != ShowPhase.DOWN }?.let { Duration.between(it, now) }
    val remaining = when (phase) {
        ShowPhase.PRE_SHOW -> curtainAt?.let { Duration.between(now, it) }
        ShowPhase.INTERVAL -> intervalLength?.let { length -> elapsed?.let { length - it } }
        else -> null
    }
    return ShowTimeStateOutMessage(
        projectId = projectId,
        running = running,
        runId = runUuid?.toString(),
        recorded = recorded,
        nextRecorded = nextRecorded,
        kind = kind,
        phase = phase,
        actLabel = actLabel,
        sceneLabel = sceneLabel,
        targetLabel = targetLabel,
        elapsedMs = elapsed?.toMillis(),
        remainingMs = remaining?.toMillis(),
        totalMs = total?.toMillis(),
        curtainAt = curtainAt?.toIsoUtc(),
        intervalLengthMs = intervalLength?.toMillis(),
        cameDown = cameDown,
    )
}

/** Follows the live show: the recorder is the show's, which a project switch or a reload replaces. */
fun setupShowTimeSubscriptions(scope: SocketScope) {
    scope.subscribeShow({ show ->
        val recorder = show.showRunRecorder
        recorder.state.map { it.toMessage(recorder.clock.instant()) }
    }) { scope.send(it) }
}
