package uk.me.cormack.lighting7.plugins

import kotlinx.coroutines.flow.combine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.routes.CheckStateDto
import uk.me.cormack.lighting7.routes.checkStateDto

/**
 * The `check.*` family (phone-views plan §3): one inbound frame, the level strip's drag, which moves at
 * frame rate as `programmer.setPosition` does, and one outbound, the state with its reasons, to every
 * socket on every change and on connect. The commands are REST (`routes/check.kt`).
 */

// ─── Inbound ────────────────────────────────────────────────────────────

@Serializable
sealed class CheckInMessage : InMessage()

/** Set the check's level, 0–255, clamped. Held for the next start when no check runs. */
@Serializable
@SerialName("check.level")
data class CheckLevelInMessage(val level: Int) : CheckInMessage()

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
    }
}

/**
 * Follows the live show: a project switch brings a new check (a reload carries the old one). A park
 * changes the reasons without changing the state, so it re-sends too.
 */
fun setupCheckSubscriptions(scope: SocketScope) {
    scope.subscribeShow({ show ->
        combine(show.checkManager.state, show.parkManager.parkStateFlow) { check, _ ->
            CheckStateOutMessage(checkStateDto(show, check))
        }
    }) { scope.send(it) }
}
