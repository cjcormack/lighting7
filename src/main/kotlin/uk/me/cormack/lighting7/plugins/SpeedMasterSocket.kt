package uk.me.cormack.lighting7.plugins

import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.fx.SpeedMasterBank
import uk.me.cormack.lighting7.fx.speedMasterUuidOrNull
import uk.me.cormack.lighting7.models.CODE_SPEED_MASTER_FOLLOWER
import uk.me.cormack.lighting7.models.CODE_SPEED_MASTER_INVALID
import uk.me.cormack.lighting7.models.CODE_SPEED_MASTER_RANGE
import uk.me.cormack.lighting7.models.CODE_SPEED_MASTER_UNKNOWN
import uk.me.cormack.lighting7.models.SpeedMasterSource
import java.util.UUID

/**
 * The `speedMasters.*` WS family — live tempo control and streaming for the speed-master
 * bank, and the desk's only WS tempo surface. CRUD (create/rename/delete) is REST
 * (`/projects/{id}/speed-masters`) with a `speedMasters.listChanged` invalidation broadcast;
 * this family carries only what changes at performance rate: per-master BPM.
 *
 * A master is addressed by uuid throughout, with `null` meaning master 1 on every *inbound*
 * message — for a client that has no uuid to hand yet. Note the asymmetry on the way out:
 * `speedMasters.state` and `.beat` report master 1 by its real uuid once the bank has loaded,
 * and `null` only for the synthetic pre-load master 1. So a client can *ask* about master 1
 * with a null uuid, but must not expect to *recognise* its frames by one.
 */

// ─── Inbound ────────────────────────────────────────────────────────────

@Serializable
sealed class SpeedMasterInMessage : InMessage()

@Serializable
@SerialName("speedMasters.state")
data object SpeedMastersStateInMessage : SpeedMasterInMessage()

/** [masterUuid] null/omitted → master 1. */
@Serializable
@SerialName("speedMasters.setBpm")
data class SpeedMastersSetBpmInMessage(
    val bpm: Double,
    val masterUuid: String? = null,
) : SpeedMasterInMessage()

/** [masterUuid] null/omitted → master 1. */
@Serializable
@SerialName("speedMasters.tap")
data class SpeedMastersTapInMessage(
    val masterUuid: String? = null,
) : SpeedMasterInMessage()

/**
 * Restart every beat FX on a master from the top of its cycle (beat-timing D6) — the rail's, the
 * sheet's and the phone runner's *Resync*. A follower is refused (`SPEED_MASTER_FOLLOWER`): it is
 * resynced with its leader. [masterUuid] null/omitted → master 1.
 */
@Serializable
@SerialName("speedMasters.resync")
data class SpeedMastersResyncInMessage(
    val masterUuid: String? = null,
) : SpeedMasterInMessage()

/**
 * Halve or double a master's tempo (fx-speed plan D12) — the rail's and the detail sheet's ×½ and
 * ×2. [factor] is `0.5` or `2`; anything else is dropped with `SPEED_MASTER_INVALID`. [masterUuid]
 * null/omitted → master 1.
 */
@Serializable
@SerialName("speedMasters.scale")
data class SpeedMastersScaleInMessage(
    val factor: Double,
    val masterUuid: String? = null,
) : SpeedMasterInMessage()

/**
 * Ask for one immediate beat frame for [masterUuid] (null/omitted → master 1, resolved to its
 * live uuid by the handler), so an indicator that has just mounted — or just come back from a
 * backgrounded tab with a drifted local timer — doesn't wait out the throttle to lock phase.
 */
@Serializable
@SerialName("speedMasters.requestBeat")
data class SpeedMastersRequestBeatInMessage(
    val masterUuid: String? = null,
) : SpeedMasterInMessage()

// ─── Outbound ───────────────────────────────────────────────────────────

@Serializable
sealed class SpeedMasterOutMessage : OutMessage()

@Serializable
data class SpeedMasterStateJson(
    /** Null only for the synthetic pre-load master 1 (mid-boot). */
    val uuid: String?,
    val index: Int,
    val name: String,
    val bpm: Double,
    val isRunning: Boolean,
    /** `MANUAL` / `TAP` — how the tempo was last set. */
    val source: String,
    /** Effect-library category this master is the apply-time default for; null routes nothing. */
    val family: String? = null,
    /** Follow ratio over [followTargetUuid] (`bpm = leader × num/den`); both null = manual. */
    val followNum: Int? = null,
    val followDen: Int? = null,
    /**
     * The master being followed; null means master 1. This is the *resolved* leader, so a
     * stored target the bank had to degrade (dangling, looped) never reaches a client as a
     * link that isn't running.
     */
    val followTargetUuid: String? = null,
)

/** Full bank snapshot — sent on connect, on request, and as the reply to every write. */
@Serializable
@SerialName("speedMasters.state")
data class SpeedMastersStateOutMessage(
    val masters: List<SpeedMasterStateJson>,
) : SpeedMasterOutMessage()

/** One master's tempo moved — the live-BPM push, at tap rate. */
@Serializable
@SerialName("speedMasters.changed")
data class SpeedMasterChangedOutMessage(
    val masterUuid: String?,
    val index: Int,
    val bpm: Double,
    val source: String,
    val timestampMs: Long,
) : SpeedMasterOutMessage()

/**
 * A tempo write was refused — the narrow failure ack (docs/websocket-engineering.md §"Reply
 * shape", option 2, the `fxError` precedent). Unicast to the writer, followed by the
 * usual full-state reply so a stale client snaps back to the truth it disagreed with.
 * [code] is `SPEED_MASTER_FOLLOWER` (the master follows master 1 — unlink it in the sheet),
 * `SPEED_MASTER_UNKNOWN` (well-formed uuid naming no master — the write was dropped, not
 * redirected to master 1), `SPEED_MASTER_RANGE` (a ×½ or ×2 that would leave 20–300) or
 * `SPEED_MASTER_INVALID` (a scale by any other factor).
 */
@Serializable
@SerialName("speedMasters.error")
data class SpeedMasterErrorOutMessage(
    val masterUuid: String?,
    val code: String,
    val message: String,
) : SpeedMasterOutMessage()

/**
 * One master crossed a beat boundary.
 *
 * Throttled to one frame per [BEAT_FRAME_INTERVAL] beats, plus one on `speedMasters.requestBeat`
 * and one on the beat after any tempo move: the client runs a local timer off [bpm] between
 * frames and only needs the server to correct its drift — but a retune makes that timer wrong
 * about the *rate*, not merely drifted, so it cannot wait out the throttle.
 *
 * Every master rides this stream, master 1 included — under its real uuid once the bank has
 * loaded, so a client keys beats exactly as it keys `speedMasters.state`.
 */
@Serializable
@SerialName("speedMasters.beat")
data class SpeedMasterBeatOutMessage(
    val masterUuid: String?,
    val index: Int,
    val beatNumber: Long,
    val bpm: Double,
    val timestampMs: Long,
) : SpeedMasterOutMessage()

/** Beats between unsolicited beat frames — ~8s at 120 BPM. */
private const val BEAT_FRAME_INTERVAL = 16L

// ─── Handler ────────────────────────────────────────────────────────────

suspend fun handleSpeedMasters(scope: SocketScope, message: SpeedMasterInMessage) {
    val bank = scope.state.show.speedMasterBank
    when (message) {
        is SpeedMastersStateInMessage -> scope.send(buildSpeedMastersState(bank))
        is SpeedMastersSetBpmInMessage -> {
            val outcome = withWriteTarget(message.masterUuid) { bank.setBpm(it, message.bpm, SpeedMasterSource.MANUAL) }
            reportTempoWrite(scope, message.masterUuid, outcome)
            scope.send(buildSpeedMastersState(bank))
        }
        is SpeedMastersTapInMessage -> {
            val outcome = withWriteTarget(message.masterUuid) { bank.tap(it) }
            reportTempoWrite(scope, message.masterUuid, outcome)
            scope.send(buildSpeedMastersState(bank))
        }
        is SpeedMastersResyncInMessage -> {
            when (val outcome = withWriteTarget(message.masterUuid) { bank.resync(it) }) {
                is SpeedMasterBank.TempoWriteOutcome.RefusedFollower -> scope.send(
                    SpeedMasterErrorOutMessage(message.masterUuid, CODE_SPEED_MASTER_FOLLOWER, outcome.describeResync)
                )
                else -> reportTempoWrite(scope, message.masterUuid, outcome)
            }
            scope.send(buildSpeedMastersState(bank))
        }
        is SpeedMastersScaleInMessage -> {
            if (message.factor in SpeedMasterBank.SCALE_FACTORS) {
                val outcome = withWriteTarget(message.masterUuid) { bank.scale(it, message.factor) }
                reportTempoWrite(scope, message.masterUuid, outcome)
            } else {
                scope.send(
                    SpeedMasterErrorOutMessage(
                        masterUuid = message.masterUuid,
                        code = CODE_SPEED_MASTER_INVALID,
                        message = "A tempo scale is ×½ or ×2 — the write was dropped",
                    )
                )
            }
            scope.send(buildSpeedMastersState(bank))
        }
        is SpeedMastersRequestBeatInMessage -> {
            // An omitted uuid resolves to master 1's *live* uuid rather than parking `null`.
            // Requests are matched against `SpeedMasterBank.Beat.uuid`, which is tagged from
            // the bank entry, so a loaded master 1 emits its real uuid — a parked `null`
            // could never match, leaving the request silently unsatisfiable and the entry in
            // the set for the life of the connection. Pre-load, `master1Uuid()` is itself
            // null, which is exactly what the synthetic master's beats carry.
            //
            // Unlike a tempo write, a garbled uuid here is harmless — it just parks a
            // request nothing will ever match — but drop it anyway rather than letting it
            // resolve to master 1 and pulse the wrong indicator.
            if (message.masterUuid == null) {
                scope.pendingBeatRequests.add(bank.master1Uuid())
            } else {
                speedMasterUuidOrNull(message.masterUuid)?.let { scope.pendingBeatRequests.add(it) }
            }
        }
    }
}

/**
 * Resolve a tempo-write target. Null/omitted means master 1 (the strip's M1 tile, and any
 * caller with no uuid yet); a present-but-garbled uuid DROPS the write — degrading it to master 1
 * would let a corrupt frame retune the global tempo — and reports [UnknownMaster], the same
 * outcome the bank's own write resolution answers for an unknown-but-well-formed uuid. The
 * state reply still goes out either way, so a stale client re-syncs.
 */
private inline fun withWriteTarget(
    raw: String?,
    write: (UUID?) -> SpeedMasterBank.TempoWriteOutcome,
): SpeedMasterBank.TempoWriteOutcome {
    if (raw == null) return write(null)
    val uuid = speedMasterUuidOrNull(raw) ?: return SpeedMasterBank.TempoWriteOutcome.UnknownMaster
    return write(uuid)
}

/** Send the failure ack for a refused/dropped tempo write; [TempoWriteOutcome.Applied] is silent. */
private suspend fun reportTempoWrite(
    scope: SocketScope,
    requestedUuid: String?,
    outcome: SpeedMasterBank.TempoWriteOutcome,
) {
    when (outcome) {
        SpeedMasterBank.TempoWriteOutcome.Applied -> {}

        SpeedMasterBank.TempoWriteOutcome.UnknownMaster -> scope.send(
            SpeedMasterErrorOutMessage(
                masterUuid = requestedUuid,
                code = CODE_SPEED_MASTER_UNKNOWN,
                message = "No speed master with that uuid — the write was dropped",
            )
        )

        is SpeedMasterBank.TempoWriteOutcome.RefusedFollower -> scope.send(
            SpeedMasterErrorOutMessage(
                masterUuid = requestedUuid,
                code = CODE_SPEED_MASTER_FOLLOWER,
                message = outcome.describe,
            )
        )

        is SpeedMasterBank.TempoWriteOutcome.OutOfRange -> scope.send(
            SpeedMasterErrorOutMessage(
                masterUuid = requestedUuid,
                code = CODE_SPEED_MASTER_RANGE,
                message = outcome.describe,
            )
        )
    }
}

// ─── Subscriptions ──────────────────────────────────────────────────────

fun setupSpeedMasterSubscriptions(scope: SocketScope) {
    // Exactly one state frame on connect (the one-snapshot rule in
    // docs/websocket-engineering.md), and one more for each show a switch brings in, whose bank is
    // its own; anything per-tick here would be a storm.
    scope.subscribeShow({ show -> flow { emit(buildSpeedMastersState(show.speedMasterBank)) } }) { scope.send(it) }

    scope.subscribeShow({ show ->
        val bank = show.speedMasterBank
        bank.changes.map { change ->
            // A tempo move invalidates the client's local beat timer: it is still free-running at
            // the old rate, and the throttle below would leave it there for up to
            // BEAT_FRAME_INTERVAL beats (~8s at 120 BPM, ~48s at the 20 BPM floor) — the numbers
            // snap to the new tempo while the dot visibly does not. Arm this master's next beat
            // frame, the same one-shot the client asks for by hand on `speedMasters.requestBeat`,
            // so phase re-locks within one beat. A TAP burst re-arms an already-armed master,
            // which the set collapses; the cost is at most one extra frame per beat while tapping.
            //
            // A null uuid is resolved the same way `speedMasters.requestBeat` resolves one, and for
            // the same reason: null tags only the synthetic pre-load master 1, so a write that lands
            // in the boot window would otherwise park a `null` that no post-load beat can ever match
            // — the request stays armed for the life of the connection and the retune it was meant
            // to answer waits out the throttle anyway.
            scope.pendingBeatRequests.add(change.uuid ?: bank.master1Uuid())
            SpeedMasterChangedOutMessage(
                masterUuid = change.uuid?.toString(),
                index = change.index,
                bpm = change.bpm,
                source = change.source.name,
                timestampMs = change.timestampMs,
            )
        }
    }) { scope.send(it) }

    // One subscription for each show's bank, not one per master: `bank.beats` is already
    // tagged at emit time, so a master added to or removed from the bank needs no re-binding
    // here. `remove` is the consume half of the one-shot request — it returns whether the
    // request was pending AND clears it, so the throttle resumes on the next beat. It runs
    // FIRST and unconditionally for exactly that reason: behind the interval test it would be
    // short-circuited by the one beat in sixteen that is *also* a throttle beat, leaving the
    // request armed by the very frame that satisfied it and releasing a redundant second frame
    // on the next beat — a one-in-sixteen event now that every tempo move arms a request.
    //
    // A beat whose alignment count moved since this master's last was re-timed by a tap and always
    // passes; the clock stamps the count itself, so no race with the changes collector can drop it.
    scope.subscribeShow({ show ->
        val seenAlignment = HashMap<UUID?, Long>()
        show.speedMasterBank.beats.filter { beat ->
            val requested = scope.pendingBeatRequests.remove(beat.uuid)
            val realigned = (seenAlignment.put(beat.uuid, beat.alignment) ?: 0L) != beat.alignment
            requested || realigned || beat.beatNumber % BEAT_FRAME_INTERVAL == 0L
        }
    }) { beat ->
        scope.send(
            SpeedMasterBeatOutMessage(
                masterUuid = beat.uuid?.toString(),
                index = beat.index,
                beatNumber = beat.beatNumber,
                bpm = beat.bpm,
                timestampMs = beat.timestampMs,
            )
        )
    }
}

// ─── Helpers ────────────────────────────────────────────────────────────

private fun buildSpeedMastersState(bank: SpeedMasterBank): SpeedMastersStateOutMessage =
    SpeedMastersStateOutMessage(
        masters = bank.masterStates().map {
            SpeedMasterStateJson(
                uuid = it.uuid?.toString(),
                index = it.index,
                name = it.name,
                bpm = it.bpm,
                isRunning = it.isRunning,
                source = it.source.name,
                family = it.family,
                followNum = it.followNum,
                followDen = it.followDen,
                followTargetUuid = it.followTargetUuid?.toString(),
            )
        },
    )
