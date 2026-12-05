package uk.me.cormack.lighting7.plugins

import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.routes.CheckStateDto
import uk.me.cormack.lighting7.routes.checkStateDto
import uk.me.cormack.lighting7.show.CheckNudge

/**
 * The `check.*` family (phone-views plan §3): two inbound frames, the level strip's drag and the pad's,
 * which move at frame rate as `programmer.setPosition` does, and one outbound, the state with its
 * reasons, to every socket on every change and on connect. The commands are REST (`routes/check.kt`).
 */

// ─── Inbound ────────────────────────────────────────────────────────────

@Serializable
sealed class CheckInMessage : InMessage()

/** Set the check's level, 0–255, clamped. Held for the next start when no check runs. */
@Serializable
@SerialName("check.level")
data class CheckLevelInMessage(val level: Int) : CheckInMessage()

/**
 * Nudge the fixture up [pan] and [tilt] coarse DMX steps off its locate, the whole offset of the drag
 * rather than a step of it, so a lost frame is made up by the next. [locatePan] and [locateTilt] are the
 * pad's locate the phone drew the drag from. Ignored unless [projectId] is on the rig, [key] is the
 * fixture up and its pad's locate is still that one, so a frame from a phone that has not yet seen a
 * step, a project switch or a store of the locate moves nothing.
 */
@Serializable
@SerialName("check.nudge")
data class CheckNudgeInMessage(
    val projectId: Int,
    val key: String,
    val pan: Double,
    val tilt: Double,
    val locatePan: Double,
    val locateTilt: Double,
) : CheckInMessage()

// ─── Outbound ───────────────────────────────────────────────────────────

@Serializable
sealed class CheckOutMessage : OutMessage()

/** The live show's check, as `GET /projects/{id}/check` answers it. The subscription is the connect snapshot. */
@Serializable
@SerialName("check.state")
data class CheckStateOutMessage(val check: CheckStateDto) : CheckOutMessage()

// ─── Handlers ───────────────────────────────────────────────────────────

internal fun handleCheck(scope: SocketScope, message: CheckInMessage) {
    when (message) {
        is CheckLevelInMessage -> scope.state.show.let { show -> show.checkManager.setLevel(show.checkRig, message.level) }
        is CheckNudgeInMessage -> scope.state.show.let { show ->
            if (show.project.id.value == message.projectId) {
                show.checkManager.nudge(
                    show.checkRig,
                    message.key,
                    CheckNudge(message.pan, message.tilt),
                    message.locatePan,
                    message.locateTilt,
                )
            }
        }
    }
}

/**
 * Follows the live show: a project switch brings a new check (a reload carries the old one). A park,
 * the venue's hold, *Make rig safe*, the Blackout and the grand master reaching or leaving 0 change
 * the reasons without changing the state, so each re-sends too.
 */
fun setupCheckSubscriptions(scope: SocketScope) {
    val state = scope.state
    scope.subscribeShow({ show ->
        combine(
            show.checkManager.state,
            show.parkManager.parkStateFlow,
            state.venueHold.status,
            combine(state.scalerHolderFor(show.project.id.value).safeBlackout, show.globalScalerState.blackoutEnabled, ::Pair),
            show.globalScalerState.grandMasterLevel.map { it <= 0.0 }.distinctUntilChanged(),
        ) { check, _, _, _, _ ->
            CheckStateOutMessage(checkStateDto(show, check))
        }
    }) { scope.send(it) }
}
