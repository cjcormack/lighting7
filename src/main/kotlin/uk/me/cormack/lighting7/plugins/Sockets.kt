package uk.me.cormack.lighting7.plugins

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import io.ktor.serialization.*
import io.ktor.serialization.kotlinx.*
import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import kotlinx.serialization.json.Json
import io.ktor.server.plugins.origin
import kotlinx.coroutines.flow.flow
import uk.me.cormack.lighting7.auth.Caller
import uk.me.cormack.lighting7.auth.resolveCaller
import uk.me.cormack.lighting7.cloud.protocol.ErrorCode
import uk.me.cormack.lighting7.mcp.isRemote
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.state.BootPhase
import uk.me.cormack.lighting7.state.State
import java.util.Collections
import java.util.LinkedHashSet
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

class SocketConnection(val session: WebSocketServerSession) {
    companion object {
        val lastId = AtomicInteger(0)
    }
    val name = "conn${lastId.getAndIncrement()}"
}

/**
 * Configures the WebSocket plugin and the single `/api` connection endpoint.
 *
 * Lifecycle: per connection we open a [SocketScope], let each domain register its flow
 * subscriptions via `setupXxxSubscriptions(scope)`, then dispatch incoming frames into the
 * matching `handleXxx(scope, message)`. Cleanup is automatic via [SocketScope.cancelAll]
 * — domains add jobs by calling [SocketScope.subscribe], not by tracking jobs locally.
 *
 * Adding a new domain is a one-file change plus its wiring: define a sealed
 * `XxxInMessage : InMessage()` with leaf cases, add a `handleXxx(scope, message)` and
 * (optionally) a `setupXxxSubscriptions(scope)` in that file, list the intermediate in its
 * root's `@SealedIntermediates` in `SocketMessages.kt`, then add one arm to [dispatch] + one call
 * to setup, and classify each new frame in `TraceSampling.WS_MESSAGES`. The Kotlin sealed-class
 * exhaustiveness check enforces that every leaf gets a handler arm, `SealedSerializerScopeTest`
 * that every intermediate is listed, and `TraceSamplingTest` that every frame has a sampling row.
 *
 * That recipe describes the **show-scoped** band of subscriptions, which is registered after
 * the warm-up gate because it touches `state.show`. There is a second, **machine-scoped** band
 * — session revocation, `setupMachineSubscriptions` and `setupWindowsSubscriptions` — registered
 * *before* that gate, because it needs nothing from the show and a change during warm-up would
 * otherwise be lost rather than delayed. A new domain belongs in the second band only if it reads
 * nothing off `state.show`; the comments at each site spell out why.
 */
fun Application.configureSockets(state: State) {
    // Before anything listens: a stale sealed serializer would otherwise surface as sockets
    // closing when the unknown frame is first sent, not as a startup error.
    SocketMessageScope.verify()

    install(WebSockets) {
        pingPeriod = 15.seconds
        timeout = 15.seconds
        maxFrameSize = Long.MAX_VALUE
        masking = false
        contentConverter = KotlinxWebsocketSerializationConverter(Json)
    }

    routing {
        val connections = Collections.synchronizedSet<SocketConnection?>(LinkedHashSet())

        webSocket("/api") {
            try {
                serveApi(state, connections)
            } catch (e: CancellationException) {
                // A send cut short by this socket's own close (a 4401 while it warms up, say): Ktor completes
                // closeReason before it cancels the outgoing channel. Returning lets Ktor finish writing the close
                // frame; throwing drops the connection first, and the client reads 1006.
                if (currentCoroutineContext().isActive && closeReason.isCompleted) return@webSocket
                throw e
            }
        }
    }
}

/** One `/api` connection, from its auth check to its teardown. */
private suspend fun DefaultWebSocketServerSession.serveApi(state: State, connections: MutableSet<SocketConnection?>) {
    // Auth check first: a browser cannot read a 401 on the upgrade response, but it
    // can read a close code — so accept the upgrade, then close 4401 immediately.
    // Bootstrap-open (zero users) admits everyone, mirroring the REST gate.
    val caller = call.resolveCaller(state)
    val wsUser = (caller as? Caller.SignedIn)?.user
    if (state.authService.hasAnyUser && wsUser == null) {
        val reason = when (caller) {
            is Caller.Unlinked -> ErrorCode.CLOUD_ACCOUNT_NOT_LINKED
            is Caller.Refused -> caller.code
            else -> "unauthenticated"
        }
        close(CloseReason(4401, reason))
        return
    }

    // Where the socket came from, for `render_view`: a render is only ever asked of a socket
    // on this listener (never the public one — decided by port, `isRemote`), and a window on
    // the desk machine itself is asked first.
    val peer = runCatching { java.net.InetAddress.getByName(call.request.origin.remoteAddress) }.getOrNull()
    val scope = SocketScope(
        this,
        state,
        wsUser,
        remote = call.isRemote,
        loopbackPeer = peer?.isLoopbackAddress == true,
        remoteChannelStateHz = state.cloud.config.remoteChannelStateHz,
    )

    var thisConnection: SocketConnection? = null
    var unregisterBroadcastListener: (() -> Unit)? = null
    var counted = false
    try {
        // Live revocation (plan 3.5): the check above only runs at upgrade time, so
        // without this, "disable that operator" or a QR password reset would leave
        // their already-open socket streaming until they happened to make a REST
        // call. Registered before the warm-up wait so a session revoked mid-boot
        // closes too.
        wsUser?.let { identity ->
            scope.subscribe(state.authService.revocations) { revokedTokenHash ->
                if (revokedTokenHash == identity.sessionTokenHash) {
                    close(CloseReason(4401, "session revoked"))
                }
            }
        }
        // A remote session through the cloud ends on its own terms (revoked, lapsed, switched off,
        // its user's credentials moved): its socket closes the moment it does.
        (caller as? Caller.SignedIn)?.bearer?.session?.let { remote ->
            scope.subscribe(flow { emit(remote.ended.await()) }) { close(CloseReason(4401, "session ended")) }
        }

        // Machine-scoped change broadcasts (accounts, install row). Registered here, in the
        // same pre-warm-up band as the revocation stream above and for the same reason: none
        // of it touches `state.show` — `state.authService` is constructed before any show
        // exists and is never replaced on project switch. Registering it with the
        // show-dependent subscriptions below would lose events instead of delaying them,
        // because the client's `open` catch-up has already fired by the time this handler
        // parks in the boot-progress collect, and a FAILED boot returns before that cluster
        // is ever reached — leaving a desk whose show didn't start with no live account
        // administration, which is when you want it most.
        //
        // A client can therefore receive these frames while it is still showing the boot
        // overlay. Harmless: the invalidations are idempotent and the tags have no
        // subscribers yet.
        setupMachineSubscriptions(scope)

        // The windows registry, in the same pre-warm-up band and for the same reason: it
        // reads nothing off `state.show`, and a window is a fact about the machine — it
        // outlives a project switch, so it is not cleared in State's project collector
        // either (multi-screen plan §3.4). A client therefore has `windows.state` while it
        // is still showing the boot overlay, and the Screens sheet can list a window whose
        // desk is mid-warm-up rather than an empty registry that fills in later.
        //
        // Note what this does *not* buy: inbound frames are only read in the message loop
        // below, which is behind the warm-up gate, so a client's own `windows.announce` is
        // still handled only once the show is ready. The registration's job is the snapshot
        // and the broadcast, not the announce.
        setupWindowsSubscriptions(scope)

        // Server-first warm-up: the subscription setup below touches `state.show` and its
        // fixtures/FX engine, which aren't usable until `show.start()` completes. Stream boot
        // progress and hold setup until the show is ready (gating on `isShowReady`, mirroring
        // the REST gate — so we wait for start(), not just the Show constructor). Done *before*
        // registering into `connections`. Terminate on FAILED too, so a boot failure doesn't hang the
        // socket; if boot failed we send the terminal frame and close without wiring show
        // subscriptions (they would throw / serve an unusable show).
        scope.send(BootProgressStateOutMessage(state.bootProgress.current))
        if (!state.isShowReady) {
            state.bootProgress.flow
                .takeWhile { !state.isShowReady && it.phase != BootPhase.FAILED }
                .collect { scope.send(BootProgressStateOutMessage(it)) }
            scope.send(BootProgressStateOutMessage(state.bootProgress.current))
            if (!state.isShowReady) return
        }

        thisConnection = SocketConnection(this).also { connections += it }

        unregisterBroadcastListener = setupBroadcastSubscriptions(scope)
        setupParkSubscriptions(scope)
        setupFxSubscriptions(scope)
        setupProjectSubscriptions(scope)
        setupSurfaceSubscriptions(scope)
        setupGrandMasterSubscriptions(scope)
        setupRecentValuesSubscriptions(scope)
        setupLocateSubscriptions(scope)
        setupCheckSubscriptions(scope)
        setupStackFxAmountSubscriptions(scope)
        setupMoveInDarkSubscriptions(scope)
        setupShowTimeSubscriptions(scope)
        setupSelectionSubscriptions(scope)
        setupBuskSubscriptions(scope)
        setupCloudSyncSubscriptions(scope)
        setupProgrammerSubscriptions(scope)
        setupHistorySubscriptions(scope)
        setupSpeedMasterSubscriptions(scope)
        setupHandSubscriptions(scope)
        setupScenerySubscriptions(scope)
        setupEffectsSubscriptions(scope)
        setupRigSafetySubscriptions(scope)
        setupVenueSubscriptions(scope)
        setupStageRenderSubscriptions(scope)

        DeskMetrics.global.wsClients.incrementAndGet()
        counted = true
        for (frame in incoming) {
            // Per-message guard: one bad frame (unknown universe, stale fixture key,
            // malformed payload) must not tear down the operator's whole socket.
            try {
                when (val message = converter?.deserialize<InMessage>(frame)) {
                    null -> System.err.println("WS /api: undeserializable frame ignored")
                    else -> scope.traceMessage(message) {
                        val origin = scope.writeOrigin(message)
                        state.history.announcements.whileOpen(origin) { withContext(origin) { dispatch(scope, message) } }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("WS /api: error handling frame: ${e.message}")
            }
        }
    } finally {
        thisConnection?.let { connections -= it }
        if (counted) DeskMetrics.global.wsClients.decrementAndGet()
        scope.cancelAll()
        scope.ownedIdentifySessions.toList().forEach { state.surfaceIdentify.cancel(it) }
        scope.ownedIdentifySessions.clear()
        // A window's registry row lives exactly as long as its socket — that is what
        // makes a closed window disappear from the Screens sheet without a heartbeat.
        // A no-op for a connection that never announced.
        state.windowRegistry.remove(scope.id)
        // And a render it was asked for ends now rather than at its timeout.
        state.stageRender.detach(scope.id)
        unregisterBroadcastListener?.invoke()
    }
}

private suspend fun dispatch(scope: SocketScope, message: InMessage) {
    when (message) {
        is ChannelInMessage -> handleChannel(scope, message)
        is ParkInMessage -> handlePark(scope, message)
        is FxInMessage -> handleFx(scope, message)
        is ProjectInMessage -> handleProject(scope, message)
        is SurfaceInMessage -> handleSurface(scope, message)
        is ProgrammerInMessage -> handleProgrammer(scope, message)
        is SpeedMasterInMessage -> handleSpeedMasters(scope, message)
        is SelectionInMessage -> handleSelection(scope, message)
        is HandInMessage -> handleHand(scope, message)
        is WindowsInMessage -> handleWindows(scope, message)
        is BuskInMessage -> handleBusk(scope, message)
        is GrandMasterInMessage -> handleGrandMaster(scope, message)
        is CheckInMessage -> handleCheck(scope, message)
        is RecentValuesInMessage -> handleRecentValues(scope, message)
        is StackFxAmountInMessage -> handleStackFxAmount(scope, message)
    }
}
