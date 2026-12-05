package uk.me.cormack.lighting7

import io.ktor.server.application.*
import io.ktor.server.netty.*
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.auth.runBreakGlassIfRequested
import uk.me.cormack.lighting7.mcp.startPublicListener
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.perf.ArtNetStallWatchdog
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.perf.MetricsReporter
import uk.me.cormack.lighting7.plugins.InstallChangedOutMessage
import uk.me.cormack.lighting7.plugins.configureErrorHandling
import uk.me.cormack.lighting7.plugins.configureHTTP
import uk.me.cormack.lighting7.plugins.configureSockets
import uk.me.cormack.lighting7.plugins.installSentryTracing
import uk.me.cormack.lighting7.routes.configureRouting
import uk.me.cormack.lighting7.state.BootPhase
import uk.me.cormack.lighting7.state.CONFIG_FILE_PROPERTY
import uk.me.cormack.lighting7.state.InstanceLock
import uk.me.cormack.lighting7.state.MdnsService
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.state.appDataDir
import uk.me.cormack.lighting7.state.optionalBoolean
import uk.me.cormack.lighting7.state.optionalString
import uk.me.cormack.lighting7.telemetry.BootTrace
import uk.me.cormack.lighting7.telemetry.DevCommit
import uk.me.cormack.lighting7.telemetry.InstallTags
import uk.me.cormack.lighting7.telemetry.LiveSentryContext
import uk.me.cormack.lighting7.telemetry.SentryRuntime
import uk.me.cormack.lighting7.telemetry.Tracing
import uk.me.cormack.lighting7.update.InstallKind

fun main(argv: Array<String>) {
    // Resolve the data dir up front — before Ktor/config — since both the single-instance
    // lock and the local.conf fallback below need it. A misconfigured override (e.g. pointing
    // at a file) surfaces here as a clean message rather than a raw stack trace.
    val dataDir = try {
        appDataDir()
    } catch (e: Exception) {
        System.err.println("lighting7: ${e.message}")
        exitProcess(1)
    }

    // Refuse to start if another instance is already using this data directory — a second
    // writer would corrupt the SQLite DB and race the sync working trees. Done before Ktor
    // (and the DB) come up so we fail fast with a clear message. Relocate the data dir with
    // LIGHTING7_DATA_DIR / -Dlighting7.dataDir to run a second instance intentionally.
    InstanceLock.acquireOrExit(dataDir)

    val args = mutableListOf("-config=application.conf")
    args += argv.filter { it != "-config=application.conf" }

    if (args.none { it.startsWith("-config=") && it != "-config=application.conf" }) {
        // Ktor resolves `-config` paths against the process working directory. The packaged
        // launcher runs us with CWD = data dir, but a direct `java -jar` / `./gradlew run`
        // does not — so prefer a local.conf in the CWD (keeps dev working) and otherwise fall
        // back to one in the data dir, so a relocated data dir's local.conf loads standalone.
        val cwdConf = Path.of("local.conf")
        val dataDirConf = dataDir.resolve("local.conf")
        val configPath = when {
            Files.exists(cwdConf) -> "local.conf"
            Files.exists(dataDirConf) -> dataDirConf.toString()
            else -> "local.conf"
        }
        args += "-config=$configPath"
    }
    args.lastOrNull { it.startsWith("-config=") && it != "-config=application.conf" }
        ?.let { Path.of(it.removePrefix("-config=")).toAbsolutePath() }
        ?.takeIf { Files.isRegularFile(it) }
        ?.let { System.setProperty(CONFIG_FILE_PROPERTY, it.toString()) }

    EngineMain.main(args.toTypedArray())
}

fun Application.module() {
    val startedAt = Instant.now()
    val state = State(environment.config)
    val stateBuiltAt = Instant.now()
    // Here and nowhere else, so tests never meet Sentry. After State, which opens the database
    // that holds this install's consent.
    startSentry(state)
    val boot = BootTrace.start(startedAt)
    boot?.recorded(BootTrace.OP_PHASE, "starting", startedAt, stateBuiltAt) { phase ->
        state.databaseInitWindow?.let { (start, end) -> boot.recorded("db.init", "schema", start, end, phase) }
    }

    // Break-glass admin recovery and the zero-users warning live here, not in State's
    // constructor: tests build State dozens of times and must never scan the real data
    // directory or spam the warning. `module()` is the production-only entry point.
    runBreakGlassIfRequested(state.authService, appDataDir())
    if (!state.authService.hasAnyUser) {
        log.warn("no users configured — the API is unauthenticated until an admin is created")
    }

    // The public listener (`mcp.port`): the whole desk, every request on it treated as remote — it
    // is what the sidecar forwards remote sessions into. Its routes answer "still
    // starting" until the show is ready, like the LAN port's, so it can come up before the show.
    val publicListener = startPublicListener(state)
    // On its own scope, off the show's path: a pending adoption resumes polling.
    state.cloud.start()
    // Its own low-priority thread; the nightly backup waits for a quiet show (cloud-p3 plan D6).
    state.backups.start()
    // A restore staged before a restart asks for its restart again (cloud-p3 plan D9).
    state.restores.start()
    // Before the show, like the cloud, so its settings apply on a desk whose show failed to start; a
    // message that arrives before the show is up is a *failed* row. A bind failure is `osc.state`'s
    // error, never a failed startup.
    runCatching { state.osc.start() }.onFailure { log.warn("OSC did not start: {}", it.toString()) }
    state.startArtNetPoller()
    monitor.subscribe(ApplicationStopping) {
        runCatching { state.cloud.close() }
        state.closeOsc()
        state.artNetPoller.close()
        publicListener?.stop(1_000, 2_000)
    }

    val backgroundInit = state.config.optionalBoolean("show.backgroundInit", default = true)

    if (backgroundInit) {
        // Server-first: mount routes + sockets + static UI immediately so the loading page and
        // status endpoint serve right away, then run the slow show init (FX compile, fixtures,
        // cue pre-warm, mDNS) off the connector-accept path. Show-dependent routes return 503
        // until [State.isShowReady]; clients poll `GET /api/rest/status` / the `bootProgressState`
        // WS message to drive a loading bar. Disable with `show.backgroundInit=false`.
        //
        // Dispatchers.IO (not Default): show init calls `runBlocking` around the parallel FX
        // compile, which fans out onto Dispatchers.Default. Parking the orchestrator on an IO
        // thread keeps the whole Default pool free for those compiles — on a 2-core box, parking
        // it on Default instead would starve the very fan-out it is waiting for.
        moduleWithState(state)
        state.autoSyncScheduler.start()
        launch(Dispatchers.IO + (boot?.context ?: LiveSentryContext())) { runShowStartupGuarded(state, startedAt, boot) }
    } else {
        // Legacy blocking order: fully initialise the show before accepting any connections, so
        // the server never serves traffic before the rig is live. Exceptions propagate and abort
        // server startup — the deliberate fail-fast contract of this mode.
        if (boot == null) {
            runShowStartup(state, startedAt)
        } else {
            boot.onThisThread { runCatching { runShowStartup(state, startedAt, boot) }.onFailure(boot::finish).getOrThrow() }
        }
        state.autoSyncScheduler.start()
        moduleWithState(state)
    }
}

/**
 * Bring the show up and advance [State.bootProgress] through its phases. In legacy mode this runs
 * inline on the module thread and any exception propagates (fail-fast). In server-first mode it is
 * wrapped by [runShowStartupGuarded], which captures failures into the boot status instead — the
 * server is already accepting connections, so surfacing the error to the loading UI beats a
 * half-open crash.
 */
private fun Application.runShowStartup(state: State, startedAt: Instant, boot: BootTrace? = null) {
    state.bootProgress.update(BootPhase.SHOW_INIT, "Initializing show…", 5)
    // The Show constructor compiles the built-in FX effects, driving FX_COMPILE progress (10–55%).
    val show = Tracing.span(BootTrace.OP_PHASE, "show_init") { state.initializeShow() }
    // start() loads fixtures then pre-warms cue scripts — the slow tail after FX compilation.
    state.bootProgress.update(BootPhase.FIXTURES, "Loading fixtures & pre-warming cues…", 60)
    if (state.dmxMock) log.warn("dmx.mock is on: no universe will send Art-Net")
    Tracing.span(BootTrace.OP_PHASE, "fixtures") { show.start() }
    Tracing.span(BootTrace.OP_PHASE, "mdns") { registerMdns(state) }
    state.bootProgress.markReady()
    boot?.finish()
    recordBoot(startedAt)
    // After markReady, never before: constructing the service reconciles the previous apply, and
    // the first network check is deliberately delayed further still — a desk mid-boot is
    // compiling FX scripts and loading its patch, and should not also be pulling on the network.
    state.startUpdateChecks()
    log.info("Show startup complete")
}

private fun Application.runShowStartupGuarded(state: State, startedAt: Instant, boot: BootTrace?) {
    try {
        runShowStartup(state, startedAt, boot)
    } catch (e: Throwable) {
        state.bootProgress.markFailed(e)
        log.error("Show startup failed", e)
        boot?.finish(e)
    }
}

/** `boot.duration`, cold when any script compiled since the process started rather than coming from a cache. */
private fun recordBoot(startedAt: Instant) {
    val metrics = DeskMetrics.global
    val cache = if (metrics.compiledTotal > 0) DeskMetrics.BootCache.COLD else DeskMetrics.BootCache.WARM
    metrics.boot(cache).record(java.time.Duration.between(startedAt, Instant.now()).toMillis() / 1000.0)
}

private fun Application.startSentry(state: State) {
    if (InstallKind.fromEnv() == InstallKind.DEV) DevCommit.resolve()?.let(state.telemetry::adoptDevCommit)
    val metrics = MetricsReporter(
        midi = { state.midiLatencyTracker },
        activeFx = { state.showOrNull?.fxEngine?.activeFxCount },
    )
    val sentry = SentryRuntime(state.telemetry, appDataDir().resolve("sentry"), installTags(state) ?: InstallTags("unknown", "unknown", false), metrics, ArtNetStallWatchdog())
    sentry.applyNow(state.telemetry.enabled)
    state.browserTunnel.startForwarding()
    state.telemetry.onChange = { enabled ->
        sentry.apply(enabled)
        state.browserTunnel.onTelemetryChanged(enabled)
    }
    monitor.subscribe(ApplicationStopping) {
        state.browserTunnel.close()
        sentry.close()
    }

    fun tagProject(projectId: Int?) {
        val (uuid, kind) = projectId?.let { projectContext(state, it) } ?: return
        sentry.setProject(uuid, kind)
    }
    // Each body guarded: tagging must never end its collector, let alone the application.
    launch {
        state.bootProgress.flow.collect { status ->
            runCatching {
                sentry.setBootPhase(if (status.ready) null else status.phase.name.lowercase())
                if (status.ready) tagProject(state.projectManager.currentProject.id.value)
            }
        }
    }
    launch {
        state.projectManager.projectChangedFlow.collect { event -> runCatching { tagProject(event.newProjectId) } }
    }
    launch {
        state.machineEventsFlow.collect { message ->
            if (message is InstallChangedOutMessage) runCatching { installTags(state)?.let(sentry::setInstall) }
        }
    }
}

private fun installTags(state: State): InstallTags? = runCatching {
    transaction(state.database) {
        val install = DaoInstall.all().firstOrNull() ?: return@transaction null
        InstallTags(install.uuid.toString(), install.friendlyName, InstallKind.fromEnv() == InstallKind.PACKAGED)
    }
}.getOrNull()

private fun projectContext(state: State, projectId: Int): Pair<String, String>? = runCatching {
    transaction(state.database) { DaoProject.findById(projectId)?.let { it.uuid.toString() to it.kind.name } }
}.getOrNull()

private fun Application.registerMdns(state: State) {
    val enabled = state.config.optionalBoolean("mdns.enabled", default = true)
    if (!enabled) return

    val port = environment.config.property("ktor.deployment.port").getString().toInt()
    val name = state.config.optionalString("mdns.name") ?: MdnsService.deriveServiceName()
    runCatching { MdnsService.register(port, name) }
        .onSuccess { state.attachMdns(it) }
        .onFailure { log.warn("mDNS registration failed: {}", it.message) }
}

/**
 * Wire HTTP + routing + sockets over an externally-provided [State]. Tests use this
 * to mount routes against a throwaway SQLite database without re-entering the heavyweight
 * [State.initializeShow] bootstrap. Prod continues through [module].
 */
fun Application.moduleWithState(state: State) {
    // Before error handling, so StatusPages runs inside the call's Sentry scope.
    installSentryTracing()
    // Installed first so it wraps everything below: an exception escaping any route handler
    // becomes a JSON ErrorResponse with a meaningful status, not Netty's bodyless 500.
    configureErrorHandling()
    configureHTTP()
    configureSockets(state)
    configureRouting(state)
}
