package uk.me.cormack.lighting7.plugins

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.models.toIsoUtc
import uk.me.cormack.lighting7.routes.toDto

// ─── Outbound (no inbound) ──────────────────────────────────────────────
//
// Machine-scoped change broadcasts: desk accounts and the install row. Every other list in the
// app self-heals through `FixturesChangeListener` → `BroadcastSocket`, but that interface hangs
// off the per-project `show/Fixtures.kt` and its instance is torn down and re-registered on
// project switch (see `BroadcastSocket.kt`). Accounts and the install row belong to the machine
// and outlive every project, so they get their own collector here rather than a fifteenth method
// on an interface four unrelated subsystems implement.
//
// One file for both because — unlike every other socket domain here — these concerns share a
// *scope* rather than a subject, and they are collected together in the pre-warm-up band of
// `Sockets.kt`. "Machine" is the established word: see `docs/desk-accounts.md` (accounts belong
// to the machine, not to a project) and `MachineLocal` in `SyncCoverageTest`.
//
// Two invariants hold for every message below. **They carry no user data**: these sockets are
// open to operators and `/api/rest/users` is admin-only, so a payload would leak exactly what
// that gate exists to withhold — and the "something changed, refetch" shape is what every
// existing broadcast uses anyway. And **`Auth` is never invalidated by a broadcast**: only the
// affected user's own sockets are told, or a single admin edit would have every connected client
// refetch `auth/status` for nothing.
//
// `updateStateChanged` is a deliberate exception to the *payload-free* half, and only that half.
// For an installer download, the frame **is** the progress: a bare "something changed" at 2 Hz
// would mean an HTTP round-trip per tick for a several-hundred-megabyte transfer, which is
// exactly the traffic this socket exists to avoid. It carries a phase and a byte count and no
// user data at all, so the reason the no-payload convention exists is untouched. Don't read it
// as licence to attach payloads to the account frames.

@Serializable
sealed class MachineOutMessage : OutMessage()

/**
 * A desk account was created, renamed, re-roled, enabled, disabled, deleted or re-passworded.
 * Sent to **every** socket; the frontend bridges it to the `UserList` / `User` tags.
 *
 * Not role-filtered, because it need not be: the frame is a bare discriminator, and the Users
 * tab is the only consumer of that query and skips it for non-admins, so an operator's client
 * has no subscriber and the invalidation is a no-op dispatch there.
 */
@Serializable
@SerialName("userListChanged")
data object UserListChangedOutMessage : MachineOutMessage()

/**
 * *Your* account changed — a rename or a re-role by an admin. Sent only to sockets belonging to
 * the affected user, so it can invalidate `Auth` (display name, role, `setupRequired`) without
 * making every other client refetch its own session.
 *
 * Disabling and deleting are felt through a different mechanism: they revoke sessions, and
 * `AuthService.revocations` closes the socket 4401.
 */
@Serializable
@SerialName("ownAccountChanged")
data object OwnAccountChangedOutMessage : MachineOutMessage()

/** The install row changed — currently only its friendly name. Sent to every socket. */
@Serializable
@SerialName("installChanged")
data object InstallChangedOutMessage : MachineOutMessage()

/**
 * A note against a fixture was written, changed, ticked off or deleted (phone-views plan D23). Sent to
 * every socket, remote ones too, since both roles write notes; the frontend refetches `GET
 * /fixture-notes`.
 */
@Serializable
@SerialName("fixtureNotes.changed")
data object FixtureNotesChangedOutMessage : MachineOutMessage()

/**
 * The update state machine moved, or a download made progress.
 *
 * Payload-carrying by design — see the exception noted in the header. The frontend patches its
 * cached status from these frames and only refetches on a terminal phase, so a 300 MB download
 * costs one HTTP round-trip rather than several hundred.
 *
 * Sent to every socket, including operators': the version and whether the desk is about to
 * restart are things anyone standing at it should be able to see. Acting on any of it is
 * admin-only, and enforced on the routes rather than here.
 */
@Serializable
@SerialName("updateStateChanged")
data class UpdateStateChangedOutMessage(
    val phase: uk.me.cormack.lighting7.update.UpdatePhase,
    val availability: uk.me.cormack.lighting7.update.UpdateAvailability,
    val latestVersion: String? = null,
    val downloadedBytes: Long = 0,
    val totalBytes: Long? = null,
) : MachineOutMessage()

/**
 * Lighting7 Cloud's state (`CloudService.state`, cloud-p0 plan D14): the snapshot on connect, then
 * every change. Admin sockets only (and bootstrap-open ones), without a pending adoption's code on the
 * public listener; outbound only.
 */
@Serializable
@SerialName("cloud.state")
data class CloudStateOutMessage(
    val state: uk.me.cormack.lighting7.cloud.CloudStateDto,
) : MachineOutMessage()

/**
 * The remote sessions waiting for an admin at the desk (cloud-p1 plan D13), oldest first; empty when
 * none waits. `StateFlow`-backed, so the subscription is the snapshot. Admin sockets on the desk's own
 * listener only, since only there may one be allowed; outbound only, the answer being REST.
 */
@Serializable
@SerialName("remoteSession.pending")
data class RemoteSessionPendingOutMessage(
    val sessions: List<uk.me.cormack.lighting7.cloud.PendingRemoteSession>,
) : MachineOutMessage()

/**
 * OSC in (OSC plan §3 "Wire"): whether the desk is listening, the counts, the refused senders and the
 * last 50 messages with what each did. `StateFlow`-backed and republished at most four times a
 * second, so the subscription is the snapshot. Every signed-in socket on the desk's own listener —
 * the operator at the desk is who needs to see that a QLab cue did nothing (D12) — and none on the
 * public listener (D5); outbound only, the settings being REST.
 */
@Serializable
@SerialName("osc.state")
data class OscStateOutMessage(
    val state: uk.me.cormack.lighting7.osc.OscStateDto,
) : MachineOutMessage()

// ─── Subscriptions ──────────────────────────────────────────────────────

/**
 * Whether the live project's Art-Net controllers answer ArtPoll (cloud-p3 plan D4), for the Universes
 * settings. `StateFlow`-backed, so the subscription is the snapshot; every socket, since the
 * addresses are the project's own and the state is the rig's; outbound only. [polling] false means
 * nothing reads replies (`dmx.mock`, or 6454 held by another program), so every controller is unknown.
 */
@Serializable
@SerialName("artNet.reachability")
data class ArtNetReachabilityOutMessage(
    val polling: Boolean,
    val controllers: List<ArtNetControllerReachabilityDto>,
) : MachineOutMessage()

@Serializable
data class ArtNetControllerReachabilityDto(
    val address: String,
    val state: uk.me.cormack.lighting7.dmx.Reachability,
    val lastReplyAt: String? = null,
)

internal fun uk.me.cormack.lighting7.dmx.ArtNetReachability.toMessage() = ArtNetReachabilityOutMessage(
    polling = polling,
    controllers = controllers.map { (address, reach) ->
        ArtNetControllerReachabilityDto(
            address = address,
            state = reach.state,
            lastReplyAt = reach.lastReplyAtMs?.let { java.time.Instant.ofEpochMilli(it).toIsoUtc() },
        )
    },
)

fun setupMachineSubscriptions(scope: SocketScope) {
    scope.subscribe(scope.state.authService.userChanges) { userId ->
        // Own-account frame first. If a demoted admin learns about the list before it learns
        // about itself, it refetches `/users` as an OPERATOR and takes a 403; landing the `Auth`
        // refetch first flips `isAdmin` false, which unsubscribes the list hook so the second
        // frame has nothing left to refetch. Ordering, not a guarantee — but it is free.
        //
        // `scope.user == null` means a bootstrap-open socket, admitted while the desk had zero
        // accounts. Its auth state is exactly what a user change invalidates: `setupRequired`
        // lives in the `Auth` payload, so without this arm a second tab sitting on the setup
        // screen never learns that the first one completed setup, and answers its submit with a
        // 409. Over-firing here is bounded — a desk has anonymous sockets only around first setup.
        //
        // Compare the id, never the role: `scope.user` was resolved once at upgrade time, so its
        // role goes stale the moment somebody is re-roled. The id cannot change.
        if (scope.user == null || userId == scope.user.userId) {
            scope.send(OwnAccountChangedOutMessage)
        }
        scope.send(UserListChangedOutMessage)
    }

    scope.subscribe(scope.state.machineEventsFlow) { message -> scope.send(message) }

    scope.subscribe(scope.state.artNetPoller.state) { reach -> scope.send(reach.toMessage()) }

    // Every socket on the desk's own listener, never a remote one (OSC plan D5, D12).
    if (!scope.remote) {
        scope.subscribe(scope.state.osc.state) { osc -> scope.send(OscStateOutMessage(osc)) }
    }

    // The role is the one resolved at upgrade; a socket re-roled since keeps what it had until it
    // reconnects.
    val user = scope.user
    if (user == null || user.role == uk.me.cormack.lighting7.models.UserRole.ADMIN) {
        scope.subscribe(scope.state.cloud.state) { cloud ->
            scope.send(CloudStateOutMessage(if (scope.remote) cloud.forRemote() else cloud))
        }
        if (!scope.remote) {
            scope.subscribe(scope.state.cloud.pendingSessions) { pending ->
                scope.send(RemoteSessionPendingOutMessage(pending))
            }
        }
    }
}
