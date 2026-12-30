package uk.me.cormack.lighting7.state

import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoCue
import io.ktor.server.config.*
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicBoolean
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.slf4j.LoggerFactory
import kotlinx.coroutines.channels.Channel
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import uk.me.cormack.lighting7.auth.AuthService
import uk.me.cormack.lighting7.auth.DEFAULT_BCRYPT_COST
import uk.me.cormack.lighting7.fx.CueTriggerManager
import uk.me.cormack.lighting7.fx.GoCooldown
import uk.me.cormack.lighting7.midi.ActiveBankState
import uk.me.cormack.lighting7.midi.EncoderBankState
import uk.me.cormack.lighting7.midi.SurfaceIncludeArm
import uk.me.cormack.lighting7.midi.SelectionFan
import uk.me.cormack.lighting7.midi.SelectionFxSpeed
import uk.me.cormack.lighting7.midi.BindingHealthEvaluator
import uk.me.cormack.lighting7.midi.ControlSurfaceBindingService
import uk.me.cormack.lighting7.midi.ControlSurfaceRegistry
import uk.me.cormack.lighting7.midi.DefaultSurfaceActions
import uk.me.cormack.lighting7.midi.DeviceMatcher
import uk.me.cormack.lighting7.midi.SurfaceHolds
import uk.me.cormack.lighting7.midi.SurfaceLane
import uk.me.cormack.lighting7.midi.SurfaceDispatch
import uk.me.cormack.lighting7.midi.GlobalScalerStateHolder
import uk.me.cormack.lighting7.midi.CoreMidiHotPlug
import uk.me.cormack.lighting7.midi.HotPlugFallback
import uk.me.cormack.lighting7.midi.LoopbackMidiAccessSource
import uk.me.cormack.lighting7.midi.MidiAccessSource
import uk.me.cormack.lighting7.midi.createPlatformKtmidiAccessSource
import uk.me.cormack.lighting7.midi.MidiDeviceRegistry
import uk.me.cormack.lighting7.midi.NoOpMidiAccessSource
import uk.me.cormack.lighting7.midi.SurfaceIdentify
import uk.me.cormack.lighting7.midi.SurfaceMapService
import uk.me.cormack.lighting7.midi.SurfaceJobLive
import uk.me.cormack.lighting7.midi.JobSignal
import uk.me.cormack.lighting7.midi.SurfaceNames
import uk.me.cormack.lighting7.midi.BuskRefs
import uk.me.cormack.lighting7.midi.PadRef
import uk.me.cormack.lighting7.midi.SurfaceFeedbackPublisher
import uk.me.cormack.lighting7.midi.SurfaceInputRouter
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.perf.DbConnectionMetrics
import uk.me.cormack.lighting7.perf.MidiLatencyTracker
import uk.me.cormack.lighting7.promptbook.ScriptTextStore
import uk.me.cormack.lighting7.routes.buskPageContents
import uk.me.cormack.lighting7.routes.readBuskRigSpec
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.FixturesChangeListener
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.sync.AutoSyncScheduler
import uk.me.cormack.lighting7.sync.ConflictSession
import uk.me.cormack.lighting7.sync.RemoteSyncEngine
import uk.me.cormack.lighting7.sync.SyncLogger
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.sync.auth.CredentialStore
import uk.me.cormack.lighting7.sync.auth.CredentialStoreFactory
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Dispatchers
import uk.me.cormack.lighting7.fx.TargetCoverage
import uk.me.cormack.lighting7.routes.buskPadsInOrder
import uk.co.xfactorylibrarians.coremidi4j.CoreMidiDeviceProvider
import uk.co.xfactorylibrarians.coremidi4j.CoreMidiNotification
import uk.me.cormack.lighting7.models.toIsoUtc
import uk.me.cormack.lighting7.telemetry.DbTracing

private val logger = LoggerFactory.getLogger("State")

/** The most a quit waits for the database: longer than a GO or a cue edit, shorter than a stuck query. */
private val CLOSE_DATABASE_LIMIT = 5.seconds

/**
 * [localSyncRepos]: a `file:` remote syncs with no credentials, as tests stand bare repos in for remotes, and as the soak
 * harness's desk does with `soak.localSyncRepos`; no other desk sets either.
 */
class State(val config: ApplicationConfig, localSyncRepos: Boolean = false) {
    private val localRepos: Boolean = localSyncRepos || config.optionalBoolean("soak.localSyncRepos", default = false)

    // Exposed's `Database.connect()` doesn't surface the underlying datasource, so the
    // reference is kept here for [closeDatabase] and [shutdown] to close the pools.
    private var dataSource: LanedDataSource? = null

    /** When [initDatabase] opened and reconciled the schema: the boot trace's first span, taken before Sentry starts. */
    var databaseInitWindow: Pair<java.time.Instant, java.time.Instant>? = null
        private set

    /** Set when database step 13 met the tunnel's schema this start: its credential and files go once [credentialStore] exists. */
    private var retiredRemoteAccess = false

    /** Set when database step 18 met GitHub sync's table this start: the repos whose credentials go once [credentialStore] exists. */
    private var retiredGitHub: List<String>? = null

    /**
     * Root directory under which per-project cloud-sync working trees live, one per
     * `{projectUuid}/repo/`. Defaults to `<appDataDir>/sync` and is overridable via
     * `sync.workingTreeRoot` in `local.conf` (handy for tests and for users who want
     * the repo on a different volume). Resolved once per [State] so a misconfigured
     * path fails loudly at startup.
     */
    val syncWorkingTreeRoot: Path = config.optionalString("sync.workingTreeRoot")
        ?.let { Paths.get(it) }
        ?: appDataDir().resolve("sync")

    /**
     * Root directory for prompt-book script PDFs, stored content-addressed as
     * `{projectUuid}/{sha256}.pdf`. Defaults to `<appDataDir>/prompt-scripts` and is
     * overridable via `promptBooks.scriptStoreRoot` in `local.conf` (handy for tests).
     * The store is deliberately outside the DB and outside git sync (JSON-only).
     */
    val promptScriptStoreRoot: Path = config.optionalString("promptBooks.scriptStoreRoot")
        ?.let { Paths.get(it) }
        ?: appDataDir().resolve("prompt-scripts")

    /** Where [sceneImages] keeps its files: `stage.sceneImageStoreRoot`, else `<appDataDir>/scene-images`. */
    private val sceneImageStoreRoot: Path =
        config.optionalString("stage.sceneImageStoreRoot")?.let { Paths.get(it) } ?: appDataDir().resolve("scene-images")

    /** Backups' staging and a restore's (cloud-p3 plan D5, D9): `backups.root`, else `<appDataDir>/backups`. */
    private val backupsRoot: Path = config.optionalString("backups.root")?.let { Paths.get(it) } ?: appDataDir().resolve("backups")

    /**
     * Where a merge is rehearsed in a copy of the database (`ProjectImporter.rehearse`), which holds its password
     * hashes. A copy still here at the next start is one a stopped desk left, and [initializeShow] deletes it.
     */
    val rehearsalRoot: Path = appDataDir().resolve("rehearsal")

    /** A restore the desk confirmed, staged until [initDatabase] applies it at the next start. */
    val restoreStaging = uk.me.cormack.lighting7.backup.RestoreStaging(backupsRoot.resolve("restore"))

    /** The SQLite file: `database.path` in `local.conf`, else `<appDataDir>/lighting7.db`. */
    val databasePath: Path = Paths.get(config.optionalString("database.path") ?: appDataDir().resolve("lighting7.db").toString())
    val database = initDatabase()
    val projectManager = ProjectManager(database) { this }

    /**
     * Desk-local accounts and sessions. Must construct after [database] (property order
     * does that) so `initDatabase` has created its tables before the
     * in-memory caches load. `auth.bcryptCost` exists so tests can run at cost 4;
     * production configs should never set it.
     */
    val authService = AuthService(
        database,
        bcryptCost = config.optionalString("auth.bcryptCost")?.toIntOrNull() ?: DEFAULT_BCRYPT_COST,
    )

    /**
     * This install's telemetry switch (Sentry plan D1). Only the setting: Sentry itself is started by
     * `Application.module()`, never here, so a test's `State` never reports.
     */
    val telemetry = uk.me.cormack.lighting7.telemetry.TelemetrySettings(
        database,
        uk.me.cormack.lighting7.telemetry.SentryConfig.from(config),
        uk.me.cormack.lighting7.update.BuildInfo.current,
    )

    /** The browser's envelope spool behind `POST /api/sentry`; only `Application.module()` forwards it. */
    val browserTunnel = uk.me.cormack.lighting7.telemetry.BrowserTunnel(telemetry, appDataDir().resolve("sentry-browser"))

    /** The `mcp { }` block: the public listener's port and bind address. */
    val mcpConfig = uk.me.cormack.lighting7.mcp.McpConfig.from(config)

    /** What a remote caller may do beyond running the show: the scripts, effects and commands switches. */
    val remotePolicy = uk.me.cormack.lighting7.cloud.RemotePolicy(database)

    /**
     * Lighting7 Cloud: this desk's adoption and its `cloud.state` (cloud-p0 plan). Lazy, like
     * [updateService], and started only by `Application.module()`, so a test's `State` polls nothing.
     */
    private val cloudConfig = uk.me.cormack.lighting7.cloud.CloudConfig.from(config)

    private val cloudDelegate = lazy {
        uk.me.cormack.lighting7.cloud.CloudService(
            database = database,
            config = cloudConfig,
            credentialStore = { credentialStore },
            userChanges = authService.userChanges,
            authService = authService,
            mcpHandler = { request, user -> mcpProtocol.handle(request, user) },
            onSyncChanged = { url ->
                if (uk.me.cormack.lighting7.cloud.CloudRepoUrls.isCloudRepo(url, cloudConfig.baseUrl)) syncNudges.offer(url)
            },
            health = deskHealth::payload,
            backups = object : uk.me.cormack.lighting7.cloud.CloudBackups {
                override val enabled: Boolean get() = backups.enabled

                override fun requested() {
                    backups.request(uk.me.cormack.lighting7.cloud.protocol.BackupKind.REQUESTED)
                }
            },
            onUnadopted = { restores.dropStaged() },
        )
    }

    /**
     * The desk's off-site backups (cloud-p3 plan D5–D8): its settings read once here, its schedule
     * started only by `Application.module()`, so a test's `State` backs nothing up unasked.
     */
    val backups: uk.me.cormack.lighting7.backup.BackupService = uk.me.cormack.lighting7.backup.BackupService(
        database = database,
        staging = uk.me.cormack.lighting7.backup.InstallBackup(backupsRoot.resolve("staging")),
        sources = {
            uk.me.cormack.lighting7.backup.BackupSources(
                databasePath = databasePath,
                promptScripts = promptScriptStoreRoot,
                sceneImages = sceneImages.root,
                syncTrees = syncWorkingTreeRoot,
                localConf = System.getProperty(CONFIG_FILE_PROPERTY)?.let { Paths.get(it) },
            )
        },
        origin = {
            cloud.installSigner()?.let { signer ->
                val install = org.jetbrains.exposed.v1.jdbc.transactions.transaction(database) { DaoInstall.all().first().let { it.uuid.toString() to it.friendlyName } }
                uk.me.cormack.lighting7.backup.BackupOrigin(
                    deskVersion = uk.me.cormack.lighting7.update.BuildInfo.current.version,
                    syncFormatVersion = uk.me.cormack.lighting7.sync.dto.FormatVersionJson().formatVersion,
                    deskInstallUuid = install.first,
                    friendlyName = install.second,
                    installId = signer.installId,
                )
            }
        },
        signer = { cloud.installSigner() },
        api = { cloud.api() },
        busy = {
            showOrNull?.let { show -> show.cueStackManager.getActiveStackIds().isNotEmpty() || !show.programmerStore.isEmpty } ?: false
        },
        switchChanged = { if (cloudDelegate.isInitialized()) cloud.backupSwitchChanged() },
    )

    /**
     * Restoring a backup onto this desk (cloud-p3 plan D9): the confirm's download, check and staging.
     * Started only by `Application.module()`.
     */
    val restores = uk.me.cormack.lighting7.backup.RestoreService(
        cloud = { cloud },
        staging = restoreStaging,
        schemaVersion = SCHEMA_USER_VERSION,
        syncFormatVersion = uk.me.cormack.lighting7.sync.dto.FormatVersionJson().formatVersion,
    )

    /**
     * Sync's outcome across every project, in memory for the heartbeat (cloud-p3 plan D2), read from
     * the activity log once here.
     */
    val syncHealth = uk.me.cormack.lighting7.sync.SyncHealth().also { health ->
        runCatching { health.seed(database) }.onFailure { logger.warn("Couldn't read sync's health from its log", it) }
    }

    /**
     * Whether the live project's Art-Net controllers answer ArtPoll (cloud-p3 plan D4), read on the
     * one 6454 socket the show's universes send through. Started only by `Application.module()`, and
     * never under `dmx.mock`, so a test's `State` reads no socket.
     */
    val artNetPoller = uk.me.cormack.lighting7.dmx.ArtNetPoller(
        socket = uk.me.cormack.lighting7.dmx.ArtNetSocket.shared,
        addresses = {
            projectManager.liveControllers.value
                .filterIsInstance<uk.me.cormack.lighting7.dmx.ArtNetController>()
                .filterNot { it.mockOutput }
                .map { it.address }
        },
    )

    /** Starts [artNetPoller], unless `dmx.mock`, which binds nothing and so could read nothing. */
    fun startArtNetPoller() {
        if (!dmxMock) artNetPoller.start()
    }

    /** The heartbeat's body (cloud-p3 plan D2): only what is already in memory. */
    val deskHealth = uk.me.cormack.lighting7.cloud.DeskHealth(
        project = {
            projectManager.liveProject.value?.let { uk.me.cormack.lighting7.cloud.protocol.HealthProject(it.uuid, it.name) }
        },
        controllers = { projectManager.liveControllers.value },
        reachability = { artNetPoller.state.value },
        sync = { syncHealth.state.value },
        update = {
            updateServiceDelegate.takeIf { it.isInitialized() }?.value
                ?.takeIf { it.channelKind == uk.me.cormack.lighting7.update.UpdateChannelKind.PACKAGED_WINDOWS }
                ?.summary?.value
        },
        backup = { backups.health() },
        dataDir = appDataDir(),
    )

    /** A cloud's `sync.changed`, handed from the channel's thread to [autoSyncScheduler] (cloud-p2 plan D5). */
    val syncNudges = uk.me.cormack.lighting7.sync.SyncNudges()

    /**
     * The developer token an unadopted desk syncs cloud repos with (cloud-p2 plan D3, D9), read from
     * `LIGHTING7_CLOUD_TOKEN` once, when the desk starts, and never stored.
     */
    private val cloudDevToken: String? =
        System.getenv(uk.me.cormack.lighting7.sync.auth.CloudCredentialSource.DEV_TOKEN_ENV)?.trim()?.takeIf { it.isNotEmpty() }

    val cloud: uk.me.cormack.lighting7.cloud.CloudService by cloudDelegate

    /** The MCP server, which the public listener's `/mcp` and the cloud's relay both run. */
    val mcpProtocol: uk.me.cormack.lighting7.mcp.McpProtocol by lazy { uk.me.cormack.lighting7.mcp.McpProtocol(this) }

    /**
     * Kotlin scripting host configuration shared by every scripting host in the app. Installs
     * the on-disk compiled-script cache (see [buildScriptingHostConfiguration]) so scripts are
     * only compiled from source on the first boot after a rebuild.
     */
    val scriptingHostConfiguration = buildScriptingHostConfiguration(config)

    /**
     * Boot progress for the show init sequence. Driven forward by the background init coroutine
     * in `Application.module()`; read by `GET /api/rest/status` and the `bootProgressState` WS
     * message so clients can render a loading bar during the warm-up window.
     */
    val bootProgress = BootProgress()

    init {
        // Must run after initDatabase so the sync_session table exists.
        ConflictSession.recoverFromCrash(this)
    }

    private var projectChangedJob: Job? = null

    /**
     * `sync.push` in `local.conf` (default `true`). `false` makes this install pull-only:
     * a sync still snapshots, fetches, fast-forwards and merges, but never pushes — local
     * commits stay in the working tree. Deliberately not in the UI or `example.local.conf`:
     * it exists for throwaway installs (a cloud dev container importing a real show) that
     * must never write to the show's repo. See `docs/sync-engineering.md` §"Pull-only
     * installs".
     */
    val syncPushEnabled: Boolean = config.optionalBoolean("sync.push", default = true)

    /**
     * `dmx.mock` in `local.conf` (default `false`). `true` gives every Art-Net universe a transport
     * that sends nothing, so a development desk can run in the venue without fighting the live rig's
     * nodes. See `docs/dmx-engineering.md` §"Mock output".
     */
    val dmxMock: Boolean = config.optionalBoolean("dmx.mock", default = false)

    /**
     * The soak harness's pretend X-Touch (`soak.surfacePort`), in place of
     * platform MIDI. Absent on every real desk. See `docs/testing-engineering.md` §"The soak harness".
     */
    private val loopbackSurface: LoopbackMidiAccessSource? by lazy {
        LoopbackMidiAccessSource.forConfig(config)
    }

    /**
     * `show.goCooldown` in `local.conf` (default 400 ms, `0` off): how soon after an operator GO a
     * second GO on the same stack is refused. Outlives a project switch, as the stacks' ids are unique.
     */
    val goCooldown: GoCooldown = GoCooldown(
        config.optionalString("show.goCooldown")?.let { raw ->
            GoCooldown.parse(raw) ?: GoCooldown.DEFAULT.also { logger.warn("show.goCooldown '{}' is not a duration; using {}", raw, it) }
        } ?: GoCooldown.DEFAULT,
    )

    /**
     * Content-addressed on-disk location of a prompt-book script PDF:
     * `{promptScriptStoreRoot}/{projectUuid}/{hash}.pdf`. Shared by the prompt-book
     * routes (upload/serve) and the cloud-sync layer, which copies the byte-accurate
     * file between this store and the git working tree. The bytes never round-trip
     * through the text-oriented sync machinery — see `PromptScriptRepoSync`.
     */
    fun promptScriptPath(projectUuid: String, hash: String): Path =
        promptScriptStoreRoot.resolve(projectUuid).resolve("$hash.pdf")

    /**
     * The scripts' text indexes, `{hash}.text.json` beside each PDF (prompt-book navigation plan D1):
     * built in the background, never synced or backed up. A `var` so a test can hold its builds.
     */
    internal var scriptText: ScriptTextStore = ScriptTextStore(::promptScriptPath)

    /**
     * The images painted on scene cloths (scrim plan §3.3), content-addressed as
     * `{projectUuid}/{sha256}.{png|jpg}` with per-machine derived copies beside them. Defaults to
     * `<appDataDir>/scene-images`, overridable as `stage.sceneImageStoreRoot` (for tests). Outside the
     * DB, and moved through sync as raw bytes by `SceneImageRepoSync`, like the prompt-book PDFs.
     */
    val sceneImages: SceneImageStore = SceneImageStore(sceneImageStoreRoot)

    /** Where a scene image's original lives: `{store}/{projectUuid}/{hash}.{png|jpg}`. */
    fun sceneImagePath(projectUuid: String, hash: String, format: SceneImageFormat): Path =
        sceneImages.path(projectUuid, hash, format)

    /**
     * Cloud-sync lifecycle broadcasts. The REST sync-run handler emits into this flow;
     * each WS handler in `plugins/Sockets.kt` collects per-connection.
     */
    private val _cloudSyncEventsFlow = MutableSharedFlow<uk.me.cormack.lighting7.plugins.OutMessage>(
        replay = 0,
        extraBufferCapacity = 32,
    )
    val cloudSyncEventsFlow: SharedFlow<uk.me.cormack.lighting7.plugins.OutMessage> =
        _cloudSyncEventsFlow.asSharedFlow()

    fun emitCloudSyncEvent(message: uk.me.cormack.lighting7.plugins.OutMessage) {
        _cloudSyncEventsFlow.tryEmit(message)
    }

    /**
     * Machine-scoped change broadcasts — state that belongs to the desk rather than to a
     * project, so it cannot ride `FixturesChangeListener` (per-project, replaced on project
     * switch). Currently the install row; `plugins/MachineSocket.kt` collects it per connection.
     *
     * Carries ready-made messages, unlike `AuthService.userChanges`, which carries a userId
     * because the user case has to be filtered per recipient. Anything whose frame is identical
     * for every client belongs here.
     */
    private val _machineEventsFlow = MutableSharedFlow<uk.me.cormack.lighting7.plugins.OutMessage>(
        replay = 0,
        extraBufferCapacity = 32,
    )
    val machineEventsFlow: SharedFlow<uk.me.cormack.lighting7.plugins.OutMessage> =
        _machineEventsFlow.asSharedFlow()

    fun emitMachineEvent(message: uk.me.cormack.lighting7.plugins.OutMessage) {
        _machineEventsFlow.tryEmit(message)
    }

    /**
     * In-app updates for the Windows distribution.
     *
     * Its constructor reconciles the *previous* apply — reading `apply-result.properties` and
     * deciding whether the install actually took — so something has to touch it on every boot,
     * not just when someone opens the Updates tab. [startUpdateChecks] is that call.
     *
     * Lazy nonetheless, and the laziness is load-bearing in the other direction: the many tests
     * that build a `State` never start the scheduler, and constructing an HTTP client plus
     * walking the updates directory for each of them would be pure cost. [shutdown] therefore
     * checks [updateServiceDelegate] rather than reading the property, or closing would create
     * the very thing it is trying to release.
     *
     * The service gates itself: on a dev build, a non-packaged run, or a non-Windows host it
     * reports why and never touches the network. See [uk.me.cormack.lighting7.update.UpdateService].
     */
    private val updateServiceDelegate = lazy {
        uk.me.cormack.lighting7.update.UpdateService(
            dataDir = appDataDir(),
            buildInfo = uk.me.cormack.lighting7.update.BuildInfo.current,
            installKind = uk.me.cormack.lighting7.update.InstallKind.fromEnv(),
            repo = config.optionalString("update.repo") ?: "cjcormack/lighting7",
            // Overridable so the whole feature is integration-testable against an embedded stub.
            apiBase = config.optionalString("update.apiBase") ?: "https://api.github.com",
            // The hard kill-switch for a locked-down venue install. Distinct from the per-machine
            // `installs.update_check_enabled` preference below, which the UI can toggle.
            enabled = config.optionalString("update.enabled")?.toBooleanStrictOrNull() ?: true,
            autoCheckEnabledProvider = ::updateAutoCheckEnabled,
            onStateChanged = { service ->
                emitMachineEvent(
                    uk.me.cormack.lighting7.plugins.UpdateStateChangedOutMessage(
                        phase = service.currentPhase,
                        availability = service.currentAvailability,
                        latestVersion = service.latestVersion,
                        downloadedBytes = service.downloadedBytes,
                        totalBytes = service.totalBytes,
                    )
                )
            },
            liveHintProvider = ::updateLiveHint,
        )
    }

    val updateService: uk.me.cormack.lighting7.update.UpdateService by updateServiceDelegate

    /**
     * Touch the update service once the show is up: constructing it reconciles the previous
     * apply, and this starts the background check schedule. Called from `Application.module()`
     * after boot rather than from `init`, so a desk still loading its patch isn't also competing
     * for the network.
     */
    fun startUpdateChecks() {
        runCatching { updateService.scheduleAutomaticChecks() }
            .onFailure { logger.warn("Could not start update checks", it) }
    }

    /** Per-machine opt-out, stored on the install row. Defaults to on. */
    fun updateAutoCheckEnabled(): Boolean = runCatching {
        transaction(database) { DaoInstall.all().firstOrNull()?.updateCheckEnabled ?: true }
    }.getOrDefault(true)

    fun setUpdateAutoCheckEnabled(enabled: Boolean) {
        transaction(database) { DaoInstall.all().firstOrNull()?.updateCheckEnabled = enabled }
    }

    /**
     * What the rig is doing right now, so the confirm dialog can say what stopping it costs.
     * Guarded throughout: this is read while the show may still be booting, or absent entirely.
     */
    private fun updateLiveHint(): uk.me.cormack.lighting7.update.LiveHintDto = runCatching {
        val show = projectManager.showOrNull
            ?: return@runCatching uk.me.cormack.lighting7.update.LiveHintDto(showReady = false)
        uk.me.cormack.lighting7.update.LiveHintDto(
            showReady = true,
            activeStackName = activeCueStackName(),
            activeFxCount = show.fxEngine.getActiveFx().size,
        )
    }.getOrElse { uk.me.cormack.lighting7.update.LiveHintDto(showReady = false) }

    /** Name of the cue stack currently running, or null if none is active. */
    private fun activeCueStackName(): String? = runCatching {
        transaction(database) {
            projectManager.currentProject.activeStackId
                ?.let { DaoCueStack.findById(it)?.name }
        }
    }.getOrNull()

    /**
     * The desk's secret store, holding its Lighting7 Cloud install key. Backend selected by
     * `sync.credentialStore` (default `keychain`) — see [CredentialStoreFactory] for the
     * fallback rules. Built lazily after the install row exists so the file fallback can
     * derive its encryption key from the install UUID.
     */
    val credentialStore: CredentialStore by lazy {
        val backend = config.optionalString("sync.credentialStore")
        val fallbackPath = appDataDir().resolve("credentials.enc")
        val installUuid = transaction(database) {
            DaoInstall.all().firstOrNull()?.uuid?.toString()
                ?: error("Install row missing — `ensureInstallRow` should have created it on startup.")
        }
        CredentialStoreFactory.create(backend, fallbackPath, installUuid)
    }

    init {
        if (retiredRemoteAccess) RetiredRemoteAccessMigration.retireLeftovers({ credentialStore }, appDataDir().resolve("ngrok"))
        retiredGitHub?.let { GitHubRetirementMigration.retireCredentials({ credentialStore }, it) }
    }

    /** Single resolver instance shared by the sync engine and route handlers. */
    val authResolver: AuthResolver by lazy {
        AuthResolver(
            uk.me.cormack.lighting7.sync.auth.CloudCredentialSource(
                baseUrl = cloudConfig.baseUrl,
                enabled = cloudConfig.enabled,
                signer = { cloud.installSigner() },
                devToken = cloudDevToken,
                api = { cloud.api() },
            ),
            localRepos = localRepos,
        )
    }

    /** The org's cloud repos: make, list and name them (cloud-p2 plan D6). */
    val cloudRepos: uk.me.cormack.lighting7.sync.CloudRepos by lazy {
        uk.me.cormack.lighting7.sync.CloudRepos(database, authResolver.cloud)
    }

    /**
     * Activity-log writer. Single instance shared across engines, route handlers, and
     * the scheduler so all writes pass through one place (and so test coverage
     * targeting one of those callers also exercises the prune + WS-broadcast paths).
     */
    val syncLogger: SyncLogger by lazy { SyncLogger(this) }

    /** A venue's versions: publish, history, diff and discard (venue plan session 2). */
    val venueVersions: uk.me.cormack.lighting7.venue.VenueVersions by lazy {
        uk.me.cormack.lighting7.venue.VenueVersions(this)
    }

    /**
     * The current show's hold (venue plan P5, session 6): behind its venue on output it sends zero
     * on every unparked channel, unless run against its older pin — `venue.hold`. See [VenueHoldService].
     */
    val venueHold: VenueHoldService by lazy { VenueHoldService(this) }

    /** *Update* a show to a newer version of its venue (venue plan session 6): `venue/VenueUpdate.kt`. */
    val venueUpdate: uk.me.cormack.lighting7.venue.VenueUpdate by lazy {
        uk.me.cormack.lighting7.venue.VenueUpdate(this)
    }

    /** *Extract a venue* (venue plan session 3): `venue/VenueExtract.kt`. */
    val venueExtract: uk.me.cormack.lighting7.venue.VenueExtract by lazy {
        uk.me.cormack.lighting7.venue.VenueExtract(this)
    }

    /** *Detach* a show from its venue (venue plan session 7): `venue/VenueDetach.kt`. */
    val venueDetach: uk.me.cormack.lighting7.venue.VenueDetach by lazy {
        uk.me.cormack.lighting7.venue.VenueDetach(this)
    }

    /** *Attach to venue…* (venue-attach plan session 2): `venue/VenueAttach.kt`. */
    val venueAttach: uk.me.cormack.lighting7.venue.VenueAttach by lazy {
        uk.me.cormack.lighting7.venue.VenueAttach(this)
    }

    /**
     * Cloud-sync engine. Shared by route handlers and [autoSyncScheduler] so a single
     * per-project mutex serialises manual `Sync now` clicks against periodic auto-sync
     * ticks.
     */
    val remoteSyncEngine: RemoteSyncEngine by lazy {
        RemoteSyncEngine(this, authResolver)
    }

    private val showOnDelegate = lazy { ShowOn(this).also { it.onEnded = { showEndSync.showEnded() } } }

    /** Whether a show is on at this desk, so that other desks' changes wait. */
    val showOn: ShowOn by showOnDelegate

    /** Other desks' changes waiting while the show is on, counted per project. */
    val waitingChanges: uk.me.cormack.lighting7.sync.WaitingChanges by lazy { uk.me.cormack.lighting7.sync.WaitingChanges(this) }

    private val showEndSyncDelegate = lazy { uk.me.cormack.lighting7.sync.ShowEndSync(this) }

    /** Takes what waited once the show ends. */
    val showEndSync: uk.me.cormack.lighting7.sync.ShowEndSync by showEndSyncDelegate

    /**
     * Periodic driver for [remoteSyncEngine]. Started in [Application.module] after the
     * show is up; stopped in [shutdown]. The engine's own per-project mutex prevents a
     * scheduler tick racing a manual sync.
     */
    val autoSyncScheduler: AutoSyncScheduler by lazy {
        AutoSyncScheduler(this, remoteSyncEngine, syncNudges, cloudConfig.baseUrl)
    }

    /**
     * Delegate show access through ProjectManager.
     * The show is only available after initializeShow() is called.
     */
    val show: Show get() = projectManager.show

    /**
     * The show if it has been initialised, otherwise null. For callers that run during the
     * server-first warm-up window and must tolerate "not ready yet" instead of throwing.
     */
    val showOrNull: Show? get() = projectManager.showOrNull

    /**
     * True once the show has finished [Show.start] — fixtures loaded, FX engine running — so
     * show-dependent routes/sockets will serve correct data. This is the condition the readiness
     * gate keys on (not merely "Show object constructed", which is true partway through init while
     * fixtures are still empty). Independent of [BootProgress], which drives the loading-bar UI.
     */
    val isShowReady: Boolean get() = projectManager.showOrNull?.isStarted == true

    /** Manages cue trigger lifecycle (lazy init after show is available) */
    val cueTriggerManager: CueTriggerManager by lazy {
        CueTriggerManager(show.fxEngine, this)
    }

    /**
     * Control-surface MIDI device registry (Phase 0 of plans/completed/control-surface-plan.md).
     * Polls connected MIDI ports on a 1 Hz interval, pairs them into device handles, and
     * auto-opens a [uk.me.cormack.lighting7.midi.KtMidiController] for each.
     */
    // Rebuilds of LibreMidiAccess are driven by CoreMIDI4J notifications rather than a timer —
    // periodic recreation leaks observers into libremidi's shared Arena and eventually breaks
    // input on open controllers. See registerCoreMidiChangeListener(). Those notifications only
    // arrive because CoreMidiHotPlug pumps the run loop CoreMIDI delivers on, and only if its
    // thread made the process's first MIDIClientCreate — so it runs before LibreMidiAccess, which
    // makes the second. The fallback lets the poll catch a change the notification missed, at the
    // cost of one rebuild per change rather than one per tick.
    val midiRegistry: MidiDeviceRegistry by lazy {
        loopbackSurface?.let { return@lazy MidiDeviceRegistry(access = it, latencyTracker = midiLatencyTracker) }
        val hotPlug = CoreMidiHotPlug.ensureStarted()
        val access: MidiAccessSource = runCatching { createPlatformKtmidiAccessSource() }
            .getOrElse {
                logger.warn("Native MIDI backend failed to load — control surfaces disabled.", it)
                NoOpMidiAccessSource()
            }
        val fallback = if (hotPlug is CoreMidiHotPlug.Status.PollOnly && !hotPlug.fallbackWanted) {
            null // the platform enumeration is already live on every poll
        } else {
            HotPlugFallback(
                fingerprint = CoreMidiHotPlug::javaxFingerprint,
                rebuildAccess = ::createPlatformKtmidiAccessSource,
            )
        }
        MidiDeviceRegistry(access = access, hotPlugFallback = fallback, latencyTracker = midiLatencyTracker)
    }

    /**
     * Control-surface device matcher (Phase 1). Subscribes to [midiRegistry] events,
     * matches each connected handle against [uk.me.cormack.lighting7.midi.ControlSurfaceRegistry],
     * and exposes attach / detach / unmatched events for Phase 2+ consumers.
     */
    val deviceMatcher: DeviceMatcher by lazy {
        DeviceMatcher(midiRegistry)
    }

    /**
     * Control-surface binding persistence + cache. Owns the in-memory resolver keyed by
     * `(projectId, deviceTypeKey, controlId, bank)`. The health-context provider
     * assembles a [BindingHealthEvaluator.Context] on each cache rebuild so bindings
     * whose target is now stale surface as non-Ok
     * [uk.me.cormack.lighting7.fx.AssignmentHealth] rather than silently dropping at
     * dispatch time.
     */
    val controlSurfaceBindingService: ControlSurfaceBindingService by lazy {
        ControlSurfaceBindingService(
            database = database,
            healthContextProvider = { projectId -> buildBindingHealthContext(projectId) },
            jobLive = { surfaceJobLive.state },
        )
    }

    /**
     * What a live surface job follows (surface-setup plan D11): the selection's heads in rig order and
     * the busk page's pads, read only while the current project holds a job that follows them.
     */
    val surfaceJobLive: SurfaceJobLive by lazy {
        SurfaceJobLive(
            follows = { signal ->
                runCatching { controlSurfaceBindingService.hasLiveJob(projectManager.currentProject.id.value, signal) }.getOrDefault(false)
            },
            heads = {
                val targets = deskSelection.state.value.targets
                if (targets.isEmpty()) emptyList() else {
                    val fixtures = show.fixtures
                    val heads = TargetCoverage { fixtures }.expand(targets).distinct()
                    (buskRigOrder()?.sort(heads) ?: heads).map { it.key }
                }
            },
            pads = {
                val pageId = buskPageState.pageId.value
                if (pageId == null) emptyList() else transaction(database) { buskPadsInOrder(pageId) }
            },
        )
    }

    /**
     * Build a snapshot for [BindingHealthEvaluator]: current [Fixtures], valid cue / stack
     * IDs for [projectId], and the device-type profile list. Returns null if the show
     * isn't initialized yet — callers treat that as "leave existing health unchanged",
     * which keeps newly-loaded bindings marked [AssignmentHealth.Ok] until the show comes
     * up and [ControlSurfaceBindingService.invalidateHealth] is fired.
     */
    private fun buildBindingHealthContext(projectId: Int): BindingHealthEvaluator.Context? {
        val fixtures = try {
            projectManager.show.fixtures
        } catch (_: Exception) {
            return null
        }
        // Speed masters are read from the DB for [projectId] rather than from the live
        // bank, for the same reason the stack / cue ids are: this context is built for an
        // arbitrary project, which may not be the one currently loaded.
        val snapshot = DbLane.showRead { transaction(database) {
            val stackRows = DaoCueStack.find { DaoCueStacks.project eq projectId }.toList()
            val stacks = stackRows.map { it.id.value to it.uuid }
            val stackUuidById = stackRows.associate { it.id.value to it.uuid }
            val entries = DaoCueStackEntry.find { DaoCueStackEntries.stack inList stackUuidById.keys.toList() }
                .filter { it.cueId != null }
                .associate { it.uuid to stackUuidById.getValue(it.stackId) }
            val cues = DaoCue.find { DaoCues.project eq projectId }
                .map { it.id.value to it.uuid }
            val masters = DaoSpeedMaster.find { DaoSpeedMasters.project eq projectId }
                .map { it.uuid }.toSet()
            val looks = DaoLook.find { DaoLooks.project eq projectId }.mapTo(HashSet()) { it.uuid }
            val templates = DaoPalette.find { DaoPalettes.project eq projectId }.mapTo(HashSet()) { it.uuid }
            val pages = DaoBuskPage.find { DaoBuskPages.project eq projectId }.map { it.id.value to it.uuid }
            // A pad has no project column of its own — it is reached through its bank's column's
            // page, which is the one level that has one. `buskPageContents` owns that descent.
            // A malformed (kind == null) pad is excluded, matching `buildBuskRefs` — otherwise a
            // binding pointing at one would report Ok here while its LED never lights and its
            // press resolves to NotFound.
            val contents = buskPageContents(pages.map { it.first })
            val pads = contents.pads.values.filter { it.kind != null }.mapTo(HashSet()) { it.uuid }
            // Every bank on those pages — what a `handPlaceInBank` places onto. Unfiltered, unlike
            // the pads: a bank has nothing to be malformed about, and an empty one is exactly where
            // a place is most useful.
            val banks = contents.banks.values.mapTo(HashSet()) { it.uuid }
            // Named, not positional. Six of these nine are interchangeable `Set<UUID>`s, so a
            // transposition compiles clean and silently judges every binding of one kind against
            // another kind's set — a pad binding that reads `Ok` forever while its LED never lights.
            // `BindingHealthEvaluator.Context` below already names its arguments for the same data.
            BindingRefs(
                stacks = stacks,
                cues = cues,
                speedMasterUuids = masters,
                lookUuids = looks,
                paletteUuids = templates,
                padUuids = pads,
                bankUuids = banks,
                pageUuids = pages.mapTo(HashSet()) { it.second },
                entryUuids = entries,
            )
        } }
        return BindingHealthEvaluator.Context(
            fixtures = fixtures,
            deviceTypes = ControlSurfaceRegistry.allTypes,
            validSpeedMasterUuids = snapshot.speedMasterUuids,
            validStackUuids = snapshot.stacks.mapTo(HashSet()) { it.second },
            validCueUuids = snapshot.cues.mapTo(HashSet()) { it.second },
            selectionAttributes = BindingHealthEvaluator.selectionAttributesOf(fixtures),
            colourAttributes = BindingHealthEvaluator.colourAttributesOf(fixtures),
            validLookUuids = snapshot.lookUuids,
            validPaletteUuids = snapshot.paletteUuids,
            validPadUuids = snapshot.padUuids,
            validBankUuids = snapshot.bankUuids,
            validPageUuids = snapshot.pageUuids,
            // The registry, not the database: a window-addressed binding is judged against who is
            // connected *now*, and the publisher re-runs this on every registry change.
            connectedWindowNames = windowRegistry.windows.value.mapTo(HashSet()) { it.name },
            validEntryUuids = snapshot.entryUuids,
        )
    }

    /** What one transaction reads for [buildBindingHealthContext]. A named holder, not a `Triple`. */
    private data class BindingRefs(
        val stacks: List<Pair<Int, java.util.UUID>>,
        val cues: List<Pair<Int, java.util.UUID>>,
        val speedMasterUuids: Set<java.util.UUID>,
        val lookUuids: Set<java.util.UUID>,
        val paletteUuids: Set<java.util.UUID>,
        val padUuids: Set<java.util.UUID>,
        val bankUuids: Set<java.util.UUID>,
        val pageUuids: Set<java.util.UUID>,
        val entryUuids: Map<java.util.UUID, java.util.UUID>,
    )

    /** Identify mode: a window waiting for a touch on the desk, which the input router captures without dispatching. */
    val surfaceIdentify: SurfaceIdentify by lazy { SurfaceIdentify() }

    /** The served picture: every device type's resolved, labelled map for the current project. */
    val surfaceMapService: SurfaceMapService by lazy {
        SurfaceMapService(
            bindingService = controlSurfaceBindingService,
            projectIdProvider = { runCatching { projectManager.currentProject.id.value }.getOrNull() },
            namesFor = { projectId -> transaction(database) { SurfaceNames.read(projectId) } },
            encoderPageFor = { typeKey ->
                deviceMatcher.attached.value.entries.firstOrNull { it.value.typeKey == typeKey }
                    ?.let { encoderBankState.selectionFor(it.key) } ?: EncoderBankState.DEFAULT
            },
            attachedTypes = { deviceMatcher.attached.value.values.mapTo(HashSet()) { it.typeKey } },
        )
    }

    /**
     * Active bank per device. Ephemeral in-memory map mutated only by the router, on the desk's
     * own bank buttons.
     */
    val activeBankState: ActiveBankState by lazy { ActiveBankState() }

    /**
     * Which attribute each device's strip encoders drive. Session state like [activeBankState],
     * but **reset on project switch**: the property names it holds come from the patch, so
     * carrying one across projects would point the encoders at an attribute the new rig may not
     * have (`docs/plans/completed/midi-surface-plan.md` D5).
     */
    val encoderBankState: EncoderBankState by lazy { EncoderBankState() }

    /** Each device's Include key (hall-notes D9): session state, never stored, cleared on project switch. */
    val surfaceIncludeArm: SurfaceIncludeArm by lazy { SurfaceIncludeArm() }

    /**
     * The desk's one shared selection — what a selection-relative surface control and a busk
     * press act on. State-scoped like [activeBankState] so it outlives a `Show`, cleared on
     * project switch and pruned on fixture reload; never persisted. See
     * [DeskSelection] and `docs/lighting-composition-model.md` §"Tier 2 — Programmer".
     */
    val deskSelection: DeskSelection by lazy {
        // Not a show being torn down: its registry empties as it goes, and a prune against that
        // would drop every target — on a reload, the selection the reload exists to keep.
        DeskSelection(rigOrder = ::buskRigOrder) { runCatching { show.takeUnless { it.isClosing }?.fixtures }.getOrNull() }
    }

    /** The fan encoders' gesture over [deskSelection] (venue-visit plan S12); runtime only, dropped with the show. */
    val selectionFan: SelectionFan by lazy { SelectionFan(this) }

    /** The surface's FX speed over the desk selection's Local FX (fx-speed plan D13). */
    val selectionFxSpeed: SelectionFxSpeed by lazy { SelectionFxSpeed(this) }

    /**
     * The effective rig order for `selection.subselect` and a spread's `NORMAL` order
     * (`state/BuskRigOrder.kt`), read fresh from the current project's rig tables at gesture time —
     * a rig write is rare next to a press, and holding a cached copy would be one more thing to
     * invalidate on `buskRigChanged`. Null before the show is up.
     */
    fun buskRigOrder(): BuskRigOrder? = runCatching {
        val fixtures = show.fixtures
        val spec = transaction(database) { readBuskRigSpec(projectManager.currentProject) }
        BuskRigOrder(fixtures, spec)
    }.getOrNull()

    /**
     * Every browser window signed in to this desk — what *Show Busk on Screen 2* addresses.
     *
     * State-scoped like [deskSelection], but **machine-scoped rather than project-scoped**: a
     * window outlives a project switch (its `view` carries the project id), so it is deliberately
     * absent from the `projectChangedFlow` collector below, and its subscription is registered in
     * the machine band of `plugins/Sockets.kt`. See [WindowRegistry] and the multi-screen plan
     * §3.4. Never persisted; rows live exactly as long as their sockets.
     */
    val windowRegistry: WindowRegistry by lazy { WindowRegistry() }

    /**
     * `render_view`'s jobs (stage-view plan session 4): a render asked of one signed-in desk window
     * and answered once by its upload. Machine-scoped like [windowRegistry], whose rows it chooses
     * from; a job carries its own project id. Never persisted; a job dies with its socket.
     */
    val stageRender: StageRenderService by lazy { StageRenderService(windowRegistry) }

    /**
     * The desk's **hand** — one record held between a pick-up on one window and a place on another
     * (multi-screen plan §3.5). Project-scoped and transient like [deskSelection]: the record ids
     * it carries belong to one project's rows, so the `projectChangedFlow` collector below drops
     * it, and the three list-changed listeners reconcile it so a record deleted while held leaves
     * every window's chip.
     *
     * The expiry job runs on [GlobalScope] for the reason every other poller here does: it outlives
     * any one `Show`, and it is cancelled by [HandState.drop] — which [shutdown] calls — rather than
     * by a scope going away.
     */
    @OptIn(DelicateCoroutinesApi::class)
    internal val handState: HandState by lazy {
        HandState(GlobalScope, resolves = ::handRecordResolves)
    }

    /**
     * Does a held record still exist in the **current** project? [HandState]'s reconcile rule, kept
     * here because it is the database's question, not the hand's.
     *
     * A read that cannot be made — no current project, a show mid-teardown — answers `true`: the
     * listeners that call this fire on every list change, and dropping the operator's hand because
     * a query failed would be a worse answer than keeping it until the next one succeeds.
     */
    private fun handRecordResolves(kind: BuskPadKind, id: Int): Boolean = runCatching {
        val projectId = projectManager.currentProject.id.value
        transaction(database) {
            when (kind) {
                BuskPadKind.PALETTE -> DaoPalette.findById(id)?.project?.id?.value
                BuskPadKind.LOOK -> DaoLook.findById(id)?.project?.id?.value
                BuskPadKind.CUE -> DaoCue.findById(id)?.project?.id?.value
                // The hand never holds a stack pad's stack or a desk function.
                BuskPadKind.CUE_STACK, BuskPadKind.DESK_FUNCTION -> null
            } == projectId
        }
    }.getOrDefault(true)

    /** What follows a GO, a stop or a change of standby, off the thread that made it. */
    val followOn = FollowOnQueue()

    /**
     * The live scenery (stage-view plan session 8): what each element a scenery change names shows,
     * and the move it is making — `scenery.state`. Project-scoped, re-attached to the new show on a
     * switch (which forgets the old show's live cues); see [SceneryService].
     */
    val sceneryService: SceneryService by lazy { SceneryService(this) }

    /**
     * The value pop-ups' recent values, per project (programmer-fixes plan D14): runtime only, kept
     * for every project while the desk runs. See [RecentValuesService].
     */
    val recentValues = RecentValuesService()

    /**
     * What holds each live cue in the current show (`cueHolds.state`, cue model plan §3.4). Here
     * rather than on the show's registry ([uk.me.cormack.lighting7.fx.CueHolds]) so a socket's one
     * subscription outlives a project switch; each show's registry publishes into it, its frames
     * carrying the show's project id.
     */
    val cueHoldsFrame = kotlinx.coroutines.flow.MutableStateFlow(uk.me.cormack.lighting7.fx.CueHolds.Frame.EMPTY)

    /**
     * The programmer's own scenery (scenery-programmer plan D1): what the operator's hands hold,
     * the resolver's top tier — `programmer.sceneryState`. Runtime only and project-scoped: attached
     * to the current project at start and again by the collector below, which drops it; Clear
     * releases it on the Clear fade. See [ProgrammerScenery].
     */
    val programmerScenery: ProgrammerScenery by lazy {
        ProgrammerScenery { projectId ->
            transaction(database) { DaoProject.findById(projectId)?.let(::sceneryElementsOf).orEmpty() }
        }.also { scenery -> scenery.beforeMutation = { showOrNull?.programmerHistory?.beforeMutation() } }
    }

    /**
     * The programmer's tempos (fx-speed plan D8): the speed masters it holds at a tempo of their own —
     * `programmer.tempoState`. Runtime only and project-scoped, attached with [programmerScenery];
     * Clear releases them. See [ProgrammerTempo].
     */
    val programmerTempo: ProgrammerTempo by lazy {
        ProgrammerTempo(
            bankOf = { showOrNull?.speedMasterBank },
            isBlind = { showOrNull?.programmerStore?.blind == true },
        ).also { tempo -> tempo.beforeMutation = { showOrNull?.programmerHistory?.beforeMutation() } }
    }

    /**
     * The live show's programmer history (`history.state`, undo plan §3.7): here rather than on the show
     * so a socket's one subscription outlives a project switch; each show's history publishes into it.
     */
    val programmerHistoryFrame = kotlinx.coroutines.flow.MutableStateFlow(uk.me.cormack.lighting7.history.ProgrammerHistory.Frame.EMPTY)

    /**
     * The show history (undo plan §3.3–§3.4): each project's record cache and its journal of entries,
     * fed by the [uk.me.cormack.lighting7.history.JournalInterceptor] from every commit. Runtime only.
     */
    val history: uk.me.cormack.lighting7.history.HistoryService by lazy {
        uk.me.cormack.lighting7.history.HistoryService(database, uk.me.cormack.lighting7.sync.ProjectExporter(this))
            .also {
                uk.me.cormack.lighting7.history.JournalInterceptor.register(database, it)
                it.onLost = { projectId, wait -> warmUp.historyLost(projectId, wait) }
            }
    }

    private val warmUpDelegate = lazy { ShowWarmUp(this) }

    /** Loads the undo history and rehearses the cues ahead of the first GO. */
    val warmUp: ShowWarmUp by warmUpDelegate

    /** Give [projectId] a record cache, else the current project, so its next writes are journaled (§3.2). */
    fun ensureHistory(projectId: Int? = null) {
        val id = projectId ?: projectManager.currentProjectOrNull?.id?.value ?: return
        history.ensure(id)
    }

    /**
     * The desk's one-shot effects (stage-view plan session 9): the arm, every fire, the cartridges
     * and the cue events a GO schedules — `effects.armed`, `effects.fired`, `effects.skipped`.
     * Re-attached to the new show on a switch, which disarms; see [EffectsService].
     */
    val effectsService: EffectsService by lazy { EffectsService(this) }

    /** Bulk fixture commands, *Make rig safe*, its *Undo* and *Ready to switch off* (venue-visit plan S6). */
    val rigSafety: RigSafetyService by lazy { RigSafetyService(this) }

    /**
     * Which busk page the desk is showing — a surface's *next page* button and a tab click are two
     * ways of making one gesture, so there is one answer. State-scoped and transient like
     * [deskSelection]: cleared on project switch, reconciled when the layout changes, never
     * persisted (`docs/plans/completed/midi-surface-plan.md` D6).
     */
    val buskPageState: BuskPageState by lazy {
        BuskPageState {
            val projectId = runCatching { projectManager.currentProject.id.value }.getOrNull()
                ?: return@BuskPageState emptyList()
            runCatching {
                transaction(database) {
                    DaoBuskPage.find { DaoBuskPages.project eq projectId }
                        .orderBy(DaoBuskPages.sortOrder to SortOrder.ASC, DaoBuskPages.name to SortOrder.ASC)
                        .map { it.id.value to it.uuid }
                }
            }.getOrDefault(emptyList())
        }
    }

    /**
     * What every surface's While held presses hold now, keyed by control part — the flash LEDs read
     * it. One for the router's dispatch and the feedback publisher.
     */
    val surfaceHolds: SurfaceHolds by lazy { SurfaceHolds() }

    /** The serial lane every [DefaultSurfaceActions] on this desk runs its queued presses on. */
    val surfaceLane: SurfaceLane by lazy { SurfaceLane() }

    /** Each surface encoder's last position and fine: the router's dispatch and the publisher share it. */
    val encoderModes: uk.me.cormack.lighting7.midi.EncoderModes by lazy { uk.me.cormack.lighting7.midi.EncoderModes() }

    /** The surfaces' *Fade in* and *Fade out*. */
    val surfaceFadeTimes: uk.me.cormack.lighting7.midi.SurfaceFadeTimes by lazy { uk.me.cormack.lighting7.midi.SurfaceFadeTimes() }

    /**
     * Per-project [GlobalScalerStateHolder] registry (Phase 9). Lives above the [Show]
     * lifecycle so Blackout / Grand Master state survives project switches within a
     * session. On every project activation the [Show] obtains (or creates) its project's
     * holder here, and the show-scoped [uk.me.cormack.lighting7.midi.GlobalScalerState]
     * reads through to it. A previously-toggled project retains its state across an
     * A → B → A switch.
     *
     * Each holder writes through to `project_scaler_states` so state also survives a
     * backend restart — through [scalerWrites], because a grand-master fader moves at frame rate.
     */
    private val scalerHolders = java.util.concurrent.ConcurrentHashMap<Int, GlobalScalerStateHolder>()

    @OptIn(DelicateCoroutinesApi::class)
    private val scalerWritesLazy = lazy {
        LatestWinsWriter<Int, ProjectScalerStateSnapshot>(GlobalScope) { projectId, snapshot ->
            saveProjectScalerState(database, projectId, snapshot)
        }
    }
    private val scalerWrites by scalerWritesLazy

    /** Write every pending scaler change now: before *Quit desk*'s backup, and in tests, which read the row back. */
    internal fun flushScalerWrites() {
        if (scalerWritesLazy.isInitialized()) scalerWritesLazy.value.flush()
    }

    /** How the desk process ends. A test seam: *Quit desk*'s route test must not end the JVM. */
    @Volatile internal var exitDesk: () -> Unit = { kotlin.system.exitProcess(0) }

    private val deskQuit = DeskQuit(
        startBackup = {
            runCatching { flushScalerWrites() }
            backups.startQuitBackup()
        },
        exit = {
            logger.info("Quit desk: exiting")
            exitDesk()
        },
    )

    /**
     * *Quit desk* (venue-visit plan S6, D13): back up first when the desk backs up on quit, waiting at
     * most 15 minutes, then, once the request's answer has had time to leave, exit 0. The JVM's
     * shutdown hooks stop the server, then close the database ([closeDatabase]); the Windows launcher exits
     * with its backend rather than restarting it, and `./gradlew run` ends. Nothing waits or exits until
     * [QuitStart.proceed]. A second call only ends the wait for the backup when [skipBackup]; it starts
     * nothing.
     */
    internal fun quitDesk(skipBackup: Boolean = false): QuitStart = deskQuit.quit(skipBackup)

    /**
     * Whether *Make rig safe*'s blackout holds on [projectId], read without creating its holder: a
     * project not loaded since the desk started has none, and so no blackout.
     */
    fun safeBlackoutHeld(projectId: Int): Boolean = scalerHolders[projectId]?.safeBlackout?.value == true

    /**
     * Return the [GlobalScalerStateHolder] for [projectId], creating one on first access.
     * On creation, loads the persisted state from `project_scaler_states` (or defaults if
     * no row exists) and wires a write-through callback so subsequent toggles upsert the
     * row. Thread-safe; called by [Show] during construction.
     */
    fun scalerHolderFor(projectId: Int): GlobalScalerStateHolder =
        scalerHolders.computeIfAbsent(projectId) {
            GlobalScalerStateHolder(
                initial = loadProjectScalerState(database, projectId),
                persist = { snapshot -> scalerWrites.submit(projectId, snapshot) },
            )
        }

    /**
     * Per-process MIDI surface hot-path histogram registry. Buckets covering ingress (router →
     * dispatch) and egress (feedback publisher → controller) stages — see
     * [SurfaceInputRouter] / [SurfaceFeedbackPublisher] for the recording sites. Read via
     * `GET /api/rest/perf/midi-latency`; reset via `POST /api/rest/perf/midi-latency/reset`.
     */
    val midiLatencyTracker: MidiLatencyTracker by lazy { MidiLatencyTracker() }

    /**
     * Phase 4 feedback driver. Observes the composition model + flash / scaler state and
     * pushes motor / ring / LED feedback back to attached surfaces. Also hosts touch and
     * soft-takeover state consulted by [surfaceInputRouter].
     */
    val surfaceFeedbackPublisher: SurfaceFeedbackPublisher by lazy {
        SurfaceFeedbackPublisher(
            deviceMatcher = deviceMatcher,
            controllerLookup = midiRegistry::controllerFor,
            bindingService = controlSurfaceBindingService,
            bankState = activeBankState,
            encoderBankState = encoderBankState,
            holds = surfaceHolds,
            projectIdProvider = { projectManager.currentProject.id.value },
            fixturesProvider = { show.fixtures },
            globalScalerStateProvider = { show.globalScalerState },
            programmerStoreProvider = { show.programmerStore },
            layerResolverProvider = { show.layerResolver },
            speedMasterBankProvider = { show.speedMasterBank },
            deskSelection = deskSelection,
            locateManagerProvider = { show.locateManager },
            programmerLayerStackProvider = { show.programmerLayerStack },
            padHoldsProvider = { show.padHolds },
            buskPageState = buskPageState,
            includeArm = surfaceIncludeArm,
            jobLive = surfaceJobLive,
            windowRegistry = windowRegistry,
            cueLooseHeldProvider = { cueId ->
                runCatching { show.cueStackManager.holds.looseHeld(cueId) }.getOrDefault(false)
            },
            cueIdResolver = { cue ->
                val projectId = projectManager.currentProject.id.value
                DbLane.showRead {
                    transaction(database) {
                        DaoCue.find { (DaoCues.uuid eq cue) and (DaoCues.project eq projectId) }.firstOrNull()?.id?.value
                    }
                }
            },
            stackRunningProvider = { stackId ->
                runCatching { show.cueStackManager.isStackActive(stackId) }.getOrDefault(false)
            },
            playheadProvider = {
                val projectId = projectManager.currentProject.id.value
                DbLane.showRead { transaction(database) { DaoProject.findById(projectId)?.activeStackId } }
            },
            buskRefsProvider = ::buildBuskRefs,
            stackFxAmountsProvider = { show.cueStackManager.fxAmounts },
            stackIdResolver = { stackUuid -> show.cueStackManager.stackIdForUuid(database, stackUuid) },
            selectionFan = selectionFan,
            fxSpeed = selectionFxSpeed,
            fxStateProvider = { show.fxEngine.fxStateFlow },
            playbackLevelsProvider = { show.playbackLevels },
            standbyPlaceProvider = { stackId ->
                DbLane.showRead {
                    (stackId ?: transaction(database) { DaoProject.findById(projectManager.currentProject.id.value)?.activeStackId })
                        ?.let { uk.me.cormack.lighting7.midi.onDeck(this, it)?.place }
                }
            },
            encoderModes = encoderModes,
            fadeTimes = surfaceFadeTimes,
            effectsArm = effectsService.armed,
            latencyTracker = midiLatencyTracker,
        )
    }

    /**
     * What each busk pad presses and what id each busk page has, for the record LEDs.
     *
     * Read here rather than in the publisher because that class touches no database — everything it
     * needs from the show arrives as a provider. It is invoked at most once per index rebuild, and
     * only when some attached device actually has a `PressPad` or `BuskPageSet` bound.
     */
    private fun buildBuskRefs(projectId: Int): BuskRefs = try {
        DbLane.showRead { transaction(database) {
            val pages = DaoBuskPage.find { DaoBuskPages.project eq projectId }.map { it.id.value to it.uuid }
            val pads = buskPageContents(pages.map { it.first }).pads.values
                .mapNotNull { pad ->
                    when (pad.kind) {
                        BuskPadKind.PALETTE -> pad.uuid to PadRef.Layer(pad.palette!!.uuid, isLook = false)
                        BuskPadKind.LOOK -> pad.uuid to PadRef.Layer(pad.look!!.uuid, isLook = true)
                        // The pad names the cue and nothing else: a press holds it loose (cue model plan D6).
                        BuskPadKind.CUE -> pad.uuid to PadRef.Cue(pad.cue!!.id.value)
                        BuskPadKind.CUE_STACK -> pad.uuid to PadRef.Stack(pad.cueStack!!.id.value)
                        BuskPadKind.DESK_FUNCTION -> pad.uuid to PadRef.Function(pad.function!!)
                        // A malformed pad is absent everywhere it is read, an LED included.
                        null -> null
                    }
                }
                .toMap()
            BuskRefs(pads = pads, pageIds = pages.associate { (id, uuid) -> uuid to id })
        } }
    } catch (e: Exception) {
        logger.debug("Busk refs unavailable for project {}: {}", projectId, e.message)
        BuskRefs.EMPTY
    }

    /**
     * OSC in (OSC plan): the listener, its allowlist and `osc.state`. Lazy, like [remoteAccess], and
     * started only by `Application.module()`, so a test's `State` opens no socket. Its messages go
     * through the same [SurfaceDispatch] a MIDI surface's do (D2).
     */
    private val oscDelegate = lazy {
        uk.me.cormack.lighting7.osc.OscService(
            database = database,
            handler = uk.me.cormack.lighting7.osc.OscHandler(
                database = database,
                currentProjectId = { projectManager.currentProject.id.value },
                dispatch = SurfaceDispatch(DefaultSurfaceActions(this), activeBankState, encoderBankState),
                announcements = history.announcements,
            ),
        )
    }

    val osc: uk.me.cormack.lighting7.osc.OscService by oscDelegate

    /** Point OSC's moved-address warning at [show], where anything started OSC. */
    private fun attachOsc(show: Show) {
        if (oscDelegate.isInitialized()) runCatching { osc.attach(show.fixtures) }
    }

    /** Close the OSC listener if anything started it; reading [osc] here would build one to close. */
    fun closeOsc() {
        if (oscDelegate.isInitialized()) runCatching { osc.close() }
    }

    /**
     * Central dispatch for inbound surface events (Phase 3). Subscribes to
     * [deviceMatcher] attach events and per-controller input flows, resolves bindings
     * via [controlSurfaceBindingService], and calls through to [DefaultSurfaceActions].
     * Phase 4: consults [surfaceFeedbackPublisher] for touch suppression + soft takeover.
     */
    val surfaceInputRouter: SurfaceInputRouter by lazy {
        SurfaceInputRouter(
            deviceMatcher = deviceMatcher,
            controllerLookup = midiRegistry::controllerFor,
            bindingService = controlSurfaceBindingService,
            bankState = activeBankState,
            encoderBankState = encoderBankState,
            holds = surfaceHolds,
            projectIdProvider = { projectManager.currentProject.id.value },
            actions = DefaultSurfaceActions(this),
            feedbackHooks = surfaceFeedbackPublisher,
            latencyTracker = midiLatencyTracker,
            announcements = history.announcements,
            identify = surfaceIdentify,
            modes = encoderModes,
        )
    }

    /**
     * Initialize the show through the project manager.
     * This finds (or migrates) the current project from the database and creates the Show.
     * Must be called explicitly after State construction.
     */
    @OptIn(DelicateCoroutinesApi::class)
    fun initializeShow(): Show {
        val show = projectManager.initialize()
        // Before the show can be on, since only then does a sync rehearse.
        rehearsalRoot.toFile().deleteRecursively()
        showOn.restore()
        GlobalScope.launch {
            try {
                waitingChanges.recountAll()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn("Could not count the changes waiting at start", e)
            }
        }
        // Add the CoreMIDI4J notification listener BEFORE starting the registry's poll loop.
        // The poll loop calls into MidiSystem.getMidiDeviceInfo, which acquires the
        // CoreMidiDeviceProvider class lock via a ServiceLoader → JSSecurityManager path; if a
        // poll tick races registerCoreMidiChangeListener (which also wants that lock), the two
        // can deadlock under JVM-internal lock ordering. See FU-TEST-COREMIDI-INIT-DEADLOCK.
        registerCoreMidiChangeListener()
        midiRegistry.start(GlobalScope)
        deviceMatcher.start(GlobalScope)
        surfaceIdentify.start(GlobalScope)
        surfaceMapService.start(GlobalScope)
        attachSurfaceMapTriggers()
        attachSurfaceJobLiveTriggers()
        surfaceFeedbackPublisher.start(GlobalScope)
        surfaceInputRouter.start(GlobalScope)
        startBindingHealthWorker()
        attachBindingHealthListener()
        programmerScenery.attach(runCatching { projectManager.currentProject.id.value }.getOrNull())
        programmerTempo.attach(runCatching { projectManager.currentProject.id.value }.getOrNull())
        sceneryService.attach(show, GlobalScope)
        effectsService.attach(show)
        rigSafety.attach(show)
        attachOsc(show)
        // Re-attach the feedback publisher to the new show's fixture listener on project
        // switch so motor / LED drive follows the composition model of the active project.
        projectChangedJob = GlobalScope.launch {
            projectManager.projectChangedFlow.collect { event ->
                // The same project reloaded (a sync pull, a venue Update…; `ShowCarry`) keeps the
                // desk as it was — the clears below are about another project's ids, and the reload
                // brought back what the old show was running — less whatever the reload removed: a
                // head the pull unpatched, a page or a held record it deleted.
                val reload = event.reload
                if (reload) {
                    // The page and the hand read the database; a desk shutting down under the
                    // collector must not have that escape it, so each is best-effort.
                    deskSelection.prune()
                    runCatching { buskPageState.reconcile() }
                    HandState.CARRIED.forEach { kind -> runCatching { handState.reconcile(kind) } }
                } else {
                    // Before the publisher rebuilds: a selection naming the old project's heads must
                    // not survive into the new show's index, and an encoder bank pointing at an
                    // attribute the new rig has no fixture for would leave every strip encoder dark.
                    deskSelection.clear()
                    encoderBankState.clearAll()
                    surfaceHolds.clearAll()
                    encoderModes.clearAll()
                    surfaceIncludeArm.clearAll()
                    // A page id belongs to one project's page list, so carrying one across would show
                    // a page that is not there — or, worse, another project's page by id collision.
                    buskPageState.clear()
                    // And the hand, for the same reason: it holds a record id from the project being
                    // left, and the place mutations that id would reach are the new project's. Like the
                    // two clears above this runs in the collector, so there is a window after the switch
                    // where a stale chip is still shown; also like them it is harmless, because every
                    // door scopes its lookup to the *new* project and a stale id simply fails to
                    // resolve rather than landing on another project's row.
                    handState.drop()
                }
                surfaceFeedbackPublisher.onProjectChanged()
                attachBindingHealthListener()
                // A live cue belongs to the show being left; the new one starts with its base. The
                // programmer's scenery names the old project's elements, so it goes first. A reload
                // keeps both: its show GO'd the live cues again and carried the programmer.
                programmerScenery.attach(runCatching { projectManager.currentProject.id.value }.getOrNull(), reload = reload)
                programmerTempo.attach(runCatching { projectManager.currentProject.id.value }.getOrNull(), reload = reload)
                sceneryService.attach(projectManager.show, GlobalScope, reload = reload)
                // The arm drops on a project switch: the new show's cannons start disarmed, its tubes
                // are read afresh, and nothing the old show scheduled fires (stage-view plan session 9).
                effectsService.attach(projectManager.show)
                // A bulk run belongs to the show being left, and another show's output is not the safe
                // rig *Ready to switch off* described; what *Undo* would strike is kept per project.
                rigSafety.attach(projectManager.show)
                attachOsc(projectManager.show)
                // Patch / cue / stack row identities flip on project switch; re-evaluate
                // cached binding health against the new show.
                controlSurfaceBindingService.invalidateHealth(projectManager.currentProject.id.value)
            }
        }
        return show
    }

    /**
     * Tear down everything [initializeShow] started: cancel the project-changed
     * collector, stop the surface stack in reverse-startup order, close the show, and
     * drain the Hikari pool. Idempotent — safe to call multiple times and even when
     * `initializeShow` was never called.
     *
     * Primary caller is `RouteIntegrationTest`; leaking the per-State GlobalScope
     * pollers between tests previously deadlocked the full suite via CoreMIDI4J
     * class-init contention. See `FU-TEST-COREMIDI-INIT-DEADLOCK`.
     */
    fun shutdown() {
        val ds = dataSource ?: return
        // Before the pool closes: a level moved inside the writer's last interval is still pending.
        // Closing also ends the writer's GlobalScope coroutine, which holds the database.
        followOn.close()
        runCatching { if (warmUpDelegate.isInitialized()) warmUp.close() }
        runCatching { if (scalerWritesLazy.isInitialized()) scalerWritesLazy.value.close() }
        runCatching { if (showOnDelegate.isInitialized()) showOn.close() }
        runCatching { if (showEndSyncDelegate.isInitialized()) showEndSync.close() }
        dataSource = null

        runCatching { autoSyncScheduler.stop() }
        uk.me.cormack.lighting7.history.JournalInterceptor.unregister(database)
        runCatching { projectChangedJob?.cancel() }
        projectChangedJob = null
        // The one job this State owns that is not a poller: an armed hand has a five-minute timer
        // on GlobalScope. `close`, not `drop` — a drop cancels the timer this hold armed, and a
        // `hand.pickUp` still in flight through a socket this teardown does not close would arm
        // another, capturing `HandState` and, through `resolves`, the whole State graph. That is
        // the retention `FU-TEST-COREMIDI-INIT-DEADLOCK` was written about, and `RouteIntegrationTest`
        // tears a State down between every test.
        runCatching { handState.close() }
        runCatching { backups.close() }
        runCatching { scriptText.close() }
        runCatching { restores.close() }
        runCatching { sceneryService.close() }
        runCatching { effectsService.close() }
        runCatching { rigSafety.close() }

        // Before the MIDI stack goes down: the listener's callback reaches back into
        // `midiRegistry`, and it is the one teardown step whose absence silently retains the
        // whole State graph.
        unregisterCoreMidiChangeListener()

        runCatching { surfaceInputRouter.stop() }
        runCatching { surfaceFeedbackPublisher.stop() }
        runCatching { surfaceMapService.stop() }
        surfaceMapJob?.cancel()
        surfaceJobLiveJob?.cancel()
        bindingHealthJob?.cancel()
        bindingHealthJob = null
        runCatching { deviceMatcher.stop() }
        runCatching { midiRegistry.close() }

        // Via the delegate, not the property: reading `updateService` here would construct the
        // service purely to close it, on every test that builds a State and shuts it down.
        if (updateServiceDelegate.isInitialized()) runCatching { updateService.close() }
        closeOsc()
        if (cloudDelegate.isInitialized()) runCatching { cloud.close() }

        runCatching { projectManager.show.close() }

        ds.closeNow()
    }

    /**
     * Write what is still pending and close the database as the desk quits, so SQLite folds the WAL into
     * the one file. Only the database: the show keeps its output until the process ends.
     *
     * Waits at most [limit]. Work that runs past it keeps its connection and ends with the process, which
     * leaves the `-wal` beside the database for the next start to replay. Answers whether it closed.
     */
    internal fun closeDatabase(limit: Duration = CLOSE_DATABASE_LIMIT): Boolean {
        val ds = dataSource ?: return true
        // On a thread of its own, because each write can wait 30 s for the connection.
        val closer = thread(isDaemon = true, name = "database-close") {
            followOn.close()
            runCatching { if (warmUpDelegate.isInitialized()) warmUp.close() }
            runCatching { if (scalerWritesLazy.isInitialized()) scalerWritesLazy.value.close() }
            runCatching { if (showOnDelegate.isInitialized()) showOn.close() }
            runCatching { if (showEndSyncDelegate.isInitialized()) showEndSync.close() }
            showOrNull?.let { show -> runCatching { runBlocking { show.finishWrites() } } }
            ds.closeWhenIdle()
        }
        closer.join(limit.inWholeMilliseconds)
        if (closer.isAlive) {
            logger.warn("The database is still in use after {}; quitting without closing it", limit)
            return false
        }
        logger.info("Database closed")
        return true
    }

    /**
     * Refresh binding health on every cached binding for the current project whenever
     * the fixture / patch / cue / cue-stack lists mutate. Re-registered on project
     * switch so the listener follows the active show's [Fixtures] instance.
     */
    private var bindingHealthFixtures: Fixtures? = null
    private val bindingHealthListener = object : FixturesChangeListener {
        override fun fixturesChanged() {
            // A dropped target leaves the selection; the rest stay — the rule a press applies.
            deskSelection.prune()
            refreshActiveProjectBindingHealth()
            refreshSurfaceJobLive(setOf(JobSignal.SELECTION))
        }
        override fun cueListChanged() {
            // The hand's reconcile rides the same three lists the record bindings' health does, and
            // for the same reason: a delete is the case that matters, and nothing else tells the
            // desk that what it is holding has gone. Each passes the kind *it* carries, because
            // these fire on creates and edits too and a cue list moving cannot affect a held
            // template — without the kind every library mutation would cost a database read.
            handState.reconcile(BuskPadKind.CUE)
            refreshActiveProjectBindingHealth()
        }
        override fun cueStackListChanged() = refreshActiveProjectBindingHealth()
        override fun patchListChanged() {
            deskSelection.prune()
            refreshActiveProjectBindingHealth()
        }
        // The record variants (midi-surface plan D6) name Looks, templates, pads and pages, so
        // their health goes stale on the lists that carry those — and a delete is exactly the
        // case that matters. Without these three a button holding a deleted Look keeps reading
        // `Ok`, and keeps being dispatched, until something unrelated moves a fixture.
        override fun lookListChanged() {
            handState.reconcile(BuskPadKind.LOOK)
            refreshActiveProjectBindingHealth()
        }
        override fun paletteListChanged() {
            handState.reconcile(BuskPadKind.PALETTE)
            refreshActiveProjectBindingHealth()
        }
        override fun buskLayoutChanged(pageIds: List<Int>) {
            // A pad or a page may have gone; which ones is the client's question, not health's.
            buskPageState.reconcile()
            refreshActiveProjectBindingHealth()
            refreshSurfaceJobLive(setOf(JobSignal.BUSK_PAGE))
        }
        override fun buskRigChanged() = refreshSurfaceJobLive(setOf(JobSignal.SELECTION))
        override fun speedMasterListChanged() = refreshActiveProjectBindingHealth()
    }

    private fun attachBindingHealthListener() {
        bindingHealthFixtures?.unregisterListener(bindingHealthListener)
        val fixtures = try {
            show.fixtures
        } catch (_: Exception) {
            null
        }
        fixtures?.registerListener(bindingHealthListener)
        bindingHealthFixtures = fixtures
    }

    private val bindingHealthDirty = Channel<Unit>(Channel.CONFLATED)
    private var bindingHealthJob: Job? = null

    /**
     * Binding health is re-judged off the announcing thread: a busk press announces from the surface's
     * input collector. The worker is a throttle, not a debounce: the first announcement of a burst
     * waits [BINDING_HEALTH_THROTTLE_MS] and one refresh then answers every announcement made in the
     * window, so health lags a list change by at least that long and a steady stream still refreshes.
     * Inline until [initializeShow] starts the worker, and again once [shutdown] has stopped it.
     */
    @OptIn(DelicateCoroutinesApi::class)
    private fun startBindingHealthWorker() {
        if (bindingHealthJob != null) return
        bindingHealthJob = GlobalScope.launch(Dispatchers.Default + CoroutineName("BindingHealth")) {
            for (unit in bindingHealthDirty) {
                delay(BINDING_HEALTH_THROTTLE_MS)
                runCatching { refreshBindingHealthNow() }.onFailure { logger.warn("Binding health refresh failed", it) }
            }
        }
    }

    internal fun refreshActiveProjectBindingHealth() {
        if (bindingHealthJob == null) refreshBindingHealthNow() else bindingHealthDirty.trySend(Unit)
    }

    /** How many times binding health has been re-judged; a test reads it to see the worker coalesce. */
    internal val bindingHealthRefreshes = java.util.concurrent.atomic.AtomicLong()

    private fun refreshBindingHealthNow() {
        bindingHealthRefreshes.incrementAndGet()
        val projectId = try {
            projectManager.currentProject.id.value
        } catch (_: Exception) {
            return
        }
        controlSurfaceBindingService.invalidateHealth(projectId)
        // A record renamed moves a label though no binding's health does.
        surfaceMapService.invalidate()
    }

    private var surfaceMapJob: Job? = null
    private var surfaceJobLiveJob: Job? = null

    /** Read what live jobs follow again, off the caller's thread, and rebuild the map when it moved. */
    @OptIn(DelicateCoroutinesApi::class)
    private fun refreshSurfaceJobLive(signals: Set<JobSignal> = JobSignal.entries.toSet()) {
        GlobalScope.launch(Dispatchers.Default) {
            if (surfaceJobLive.refresh(signals).isNotEmpty()) surfaceMapService.invalidate()
        }
    }

    /** What a live job follows: the selection, the busk page showing, and the jobs themselves. */
    @OptIn(DelicateCoroutinesApi::class)
    private fun attachSurfaceJobLiveTriggers() {
        surfaceJobLiveJob?.cancel()
        surfaceJobLiveJob = GlobalScope.launch {
            merge(
                deskSelection.state.map { it.targets }.distinctUntilChanged().map { setOf(JobSignal.SELECTION) },
                buskPageState.pageId.map { setOf(JobSignal.BUSK_PAGE) },
                controlSurfaceBindingService.changes.map { JobSignal.entries.toSet() },
                projectManager.projectChangedFlow.map { JobSignal.entries.toSet() },
            ).collect { signals ->
                if (surfaceJobLive.refresh(signals).isNotEmpty()) surfaceMapService.invalidate()
            }
        }
    }

    /** What else moves the map: any binding change, a device's encoder page, a device attaching, the project. */
    @OptIn(DelicateCoroutinesApi::class)
    private fun attachSurfaceMapTriggers() {
        surfaceMapJob?.cancel()
        surfaceMapJob = GlobalScope.launch {
            merge(
                controlSurfaceBindingService.changes.map { },
                encoderBankState.selections.map { },
                deviceMatcher.attached.map { },
                projectManager.projectChangedFlow.map { },
            ).collect { surfaceMapService.invalidate() }
        }
    }

    // CoreMIDI4J pushes midiSystemUpdated callbacks on macOS plug/unplug — provided CoreMidiHotPlug
    // is pumping the run loop they are delivered on, which is the only reason they ever arrive in
    // a headless JVM. Each burst becomes a single access-source rebuild on GlobalScope (the
    // callback runs on CoreMIDI4J's delivery thread). Where CoreMidiHotPlug resolved to poll-only
    // there is nothing to register, and it has already said so in the log.
    private fun registerCoreMidiChangeListener() {
        if (loopbackSurface != null) return
        if (CoreMidiHotPlug.ensureStarted() !is CoreMidiHotPlug.Status.Notifications) return
        try {
            // Held so [shutdown] can take it back off. CoreMIDI4J's listener list is **static**,
            // and this lambda captures `this` — so without the removal a `State` stays strongly
            // reachable for the life of the JVM, dragging its Show, registries, both scripting
            // hosts and every compiled-script classloader with it. That is invisible in
            // production (one State per process) and fatal in the test suite, which builds one
            // per test: it is why the Test task needed `maxHeapSize = 2g`.
            val listener = CoreMidiNotification { onCoreMidiEnvironmentChanged() }
            CoreMidiDeviceProvider.addNotificationListener(listener)
            coreMidiListener = listener
        } catch (t: Throwable) {
            logger.warn("CoreMIDI4J notification listener could not be registered — hot-plug is down to the poll: {}", t.message)
        }
    }

    /** True while a rescan is scheduled for a CoreMIDI notification; see [onCoreMidiEnvironmentChanged]. */
    private val coreMidiRescanScheduled = AtomicBoolean(false)

    // One plug event is several notifications (setup changed, an object added per endpoint, a
    // property change or two), and every rescan leaks one libremidi observer into its shared
    // Arena. So a burst is coalesced: the first callback schedules one rescan a window later,
    // and the rest of the burst rides on it. The window does not restart on each callback — a
    // restartable one has no upper bound, and a burst that outlasted the poll's one-tick grace
    // would earn a second, needless rebuild from HotPlugFallback and a WARN saying the
    // notification path was dead. A notification landing after the flag is cleared, mid-rescan,
    // schedules the next window, so nothing is lost either way.
    @OptIn(DelicateCoroutinesApi::class)
    private fun onCoreMidiEnvironmentChanged() {
        if (!coreMidiRescanScheduled.compareAndSet(false, true)) return
        GlobalScope.launch {
            delay(COREMIDI_RESCAN_DEBOUNCE_MS)
            coreMidiRescanScheduled.set(false)
            // The debounce is a window in which [shutdown] can run. `rescan` re-ticks, and a tick
            // on a closed registry re-opens every connected device on a scope nothing will close
            // again — `close()` clears the controller map but leaves `_devices` and `scope` set.
            // The listener being gone is the same fact as the State being down, and it is taken
            // off first in [shutdown], before the MIDI stack goes with it.
            if (coreMidiListener == null) return@launch
            logger.info("CoreMIDI reported a MIDI environment change — rescanning")
            runCatching { midiRegistry.rescan(createPlatformKtmidiAccessSource()) }
                .onFailure { logger.warn("MIDI rescan after a CoreMIDI notification failed: ${it.message}", it) }
        }
    }

    /**
     * Registered by [registerCoreMidiChangeListener]; removed in [shutdown]. See there for why.
     * Volatile because [onCoreMidiEnvironmentChanged] reads it from a coroutine to decide whether
     * the State is still up, and [shutdown] writes it from whichever thread is tearing down.
     */
    @Volatile
    private var coreMidiListener: CoreMidiNotification? = null

    private fun unregisterCoreMidiChangeListener() {
        val listener = coreMidiListener ?: return
        coreMidiListener = null
        runCatching { CoreMidiDeviceProvider.removeNotificationListener(listener) }
            .onFailure { logger.debug("Could not remove CoreMIDI4J listener: {}", it.message) }
    }

    /**
     * True when the database holds no user tables at all — a brand-new install (or a fresh
     * per-test SQLite file). Deliberately narrow: it is the one case where the model cannot
     * disagree with the live schema, so the cheap `SchemaUtils.create` path in [initDatabase]
     * is safe. Any table at all — including a partially-created schema from an interrupted
     * first boot — takes the reconcile of the tables `tablesOutOfStep` finds lacking something.
     *
     * Excludes SQLite's own `sqlite_*` internal tables, which appear as soon as an
     * AUTOINCREMENT column or an internal index exists.
     */
    private fun JdbcTransaction.isEmptyDatabase(): Boolean {
        var empty = true
        exec("SELECT count(*) AS n FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'") { rs ->
            if (rs.next()) empty = rs.getInt("n") == 0
        }
        return empty
    }

    /**
     * Open the database, first applying a restore an admin confirmed (cloud-p3 plan D10): the backup's
     * files swapped in, then the migrations over it as over any database, then this machine's own rows
     * written back. A failure anywhere puts the kept files back and opens the database the desk had.
     */
    private fun initDatabase(): Database {
        val restore = uk.me.cormack.lighting7.backup.RestoreApply(
            staging = restoreStaging,
            databasePath = databasePath,
            trees = mapOf(
                uk.me.cormack.lighting7.backup.InstallBackup.PROMPT_SCRIPTS to promptScriptStoreRoot,
                uk.me.cormack.lighting7.backup.InstallBackup.SCENE_IMAGES to sceneImageStoreRoot,
                uk.me.cormack.lighting7.backup.InstallBackup.SYNC to syncWorkingTreeRoot,
            ),
        )
        val applied = runCatching { restore.begin() }.getOrElse {
            logger.error("Couldn't apply the restore; this desk starts as it was", it)
            null
        }
        if (applied == null) {
            if (!restore.undoPending) {
                runCatching { restore.sweepKept() }.onFailure { logger.warn("Couldn't remove the trees an earlier restore kept", it) }
            }
            return openDatabase()
        }
        return try {
            openDatabase().also { database ->
                applied.writeBack(database)
                applied.commit()
            }
        } catch (e: Exception) {
            logger.error("Restoring the backup failed; this desk starts on the database it had", e)
            dataSource?.closeNow()
            dataSource = null
            applied.rollback(e)
            openDatabase()
        }
    }

    private fun openDatabase(): Database {
        val startedAt = java.time.Instant.now()
        val dbPath = databasePath.toString()
        val ds = DbPools.writer(dbPath, DbConnectionMetrics())
        val readers = runCatching { DbPools.readers(dbPath) }.onFailure { ds.close() }.getOrThrow()
        val lanes = LanedDataSource(ds, readers)
        dataSource = lanes
        val database = Database.connect(DbTracing.dataSource(lanes))

        // The cue model plan's startup migration (D5) — before the schema is reconciled, which is
        // the exception its KDoc explains. A no-op on a fresh or already-converted database.
        CueModelMigration.runIfNeeded(ds, database, dbPath)

        // Terminology plan step 5: tables, columns and stored values in the glossary's words —
        // before the reconciliation too, which would otherwise create every renamed column empty
        // beside the old one. A no-op on a fresh or already-renamed database.
        TerminologyMigration.runIfNeeded(ds, database, dbPath)

        transaction(database) {
            // Create tables - order matters for FK constraints
            // DaoProjects now includes all columns (FK columns as plain integers)
            // Note: createMissingTablesAndColumns is deprecated in favor of migration tools,
            // but is acceptable for this development/personal project setup
            // Table list lives in models/Schema.kt so the sync-coverage guard can assert
            // against the same set the schema is built from.
            //
            // An empty database takes `create()` (FreshSchemaEquivalenceTest); any other reconciles
            // only the tables `tablesOutOfStep` finds lacking something (SchemaDriftTest).
            if (isEmptyDatabase()) {
                SchemaUtils.create(*ALL_TABLES.toTypedArray())
            } else {
                val outOfStep = tablesOutOfStep(ALL_TABLES)
                if (outOfStep.isNotEmpty()) {
                    @Suppress("DEPRECATION")
                    SchemaUtils.createMissingTablesAndColumns(*outOfStep.toTypedArray())
                }
                dropLegacyUuidIndexes()
            }

            // The two partial unique indexes below are raw SQL because Exposed cannot declare a
            // `WHERE` clause on an index, so `SchemaUtils` does not create them. They are not
            // legacy cleanup — drop them and the constraints they enforce simply stop existing.

            // Cue stacks gained a SEPARATOR type, and separators may share a name (e.g. two
            // "Interval" dividers), so uniqueness is scoped to real STACK rows.
            exec("""
                CREATE UNIQUE INDEX IF NOT EXISTS uq_cue_stack_name_per_project
                    ON cue_stacks (project_id, name)
                    WHERE type = 'STACK'
            """.trimIndent())

            // Cue *names* are not unique — with a project owning many stacks, two stacks may both
            // hold a "Blackout" — but cue numbers are, per stack, among its cue entries (cue model
            // plan §3.2; it replaced `uq_cue_number_per_stack` on `cues`, which the migration drops).
            exec("""
                CREATE UNIQUE INDEX IF NOT EXISTS uq_entry_number_per_stack
                    ON cue_stack_entries (stack_id, cue_number)
                    WHERE cue_number IS NOT NULL AND kind = 'CUE'
            """.trimIndent())

            // Once per database: a cue's one entry takes its cue's uuid, so every desk names the place
            // alike once entries are archive records (sync formatVersion 32). `CueEntryUuidMigration.kt`.
            keyCueEntriesByCue()

            // Once per database: a Look effect names its own target, so one that names none goes
            // (absolute-looks plan D2). `DeferredLookEffectsMigration.kt`.
            dropDeferredLookEffects()

            // Once per database: a Look lands whole, so its cue layers name no targets
            // (absolute-looks plan D1). `LookLayerTargetsMigration.kt`.
            clearLookLayerTargets()

            // Once per database: every stored FX onto today's library — renamed ids, Breathe as Sine
            // Wave, `pingPong` as Bounce, Colour Cycle on literal colours (terminology plan §5 step 4).
            // `FxLibraryMigration.kt`.
            rewriteFxLibrary()

            // Step 5's version, recorded once the steps above have run over its renamed shape
            // (`TerminologyMigration.kt`).
            markTerminologyRenamed()

            ensureInstallRow()
        }

        // Terminology plan step 6: the surface bindings' attribute targets and the position FX's
        // centres in the glossary's words, backed up first when anything moves. After step 5 is
        // recorded, so it meets the renamed schema. `AttributeNamesMigration.kt`.
        AttributeNamesMigration.runIfNeeded(ds, database, dbPath)

        // fx-settings plan step 7: every stored FX on a level wave onto Wave, backed up first when
        // anything moves. After step 6. `FxConsolidationMigration.kt`.
        FxConsolidationMigration.runIfNeeded(ds, database, dbPath)

        // fx-settings plan step 8: the movements onto Path, Colour Cycle's fadeRatio and the renamed
        // parameters, backed up first when anything moves. After step 7. `FxSiblingsMigration.kt`.
        FxSiblingsMigration.runIfNeeded(ds, database, dbPath)

        // move-in-dark plan step 9: the per-row move-in-dark flag lifted into its cue's setting and
        // dropped, backed up first when a row carries it. After step 8, once the schema has the cue's
        // column. `MoveInDarkRowFlagMigration.kt`.
        MoveInDarkRowFlagMigration.runIfNeeded(ds, database, dbPath)

        // palette-references plan step 10: every plain cue palette layer as reference rows on its cue,
        // backed up first when one converts. After step 9. `PaletteLayerMigration.kt`.
        PaletteLayerMigration.runIfNeeded(ds, database, dbPath)

        // step 11: every cue number a number, in its canonical spelling, backed up first when one
        // changes. After step 10. `CueNumberMigration.kt`.
        CueNumberMigration.runIfNeeded(ds, database, dbPath)

        // fx-speed plan step 12: every stored FX on Seconds onto Own tempo, or Natural, and the column
        // dropped, backed up first when one moves. After step 11. `OwnTempoMigration.kt`.
        OwnTempoMigration.runIfNeeded(ds, database, dbPath)

        // cloud-p1 plan step 13: the tunnel's and the desk's OAuth server's tables and columns dropped,
        // backed up first when a client or grant goes. After step 12. `RetiredRemoteAccessMigration.kt`.
        retiredRemoteAccess = RetiredRemoteAccessMigration.runIfNeeded(ds, database, dbPath)?.legacy == true

        // busk-stack plan step 14: `busk_pads` rebuilt so its CHECK admits a pad naming a cue stack,
        // backed up first when it holds pads. After step 13. `BuskPadStackMigration.kt`.
        BuskPadStackMigration.runIfNeeded(ds, database, dbPath)

        // surface-setup plan step 15: every surface binding in the grammar and its slot's index given
        // the part, backed up first when it holds bindings. After step 14. `SurfaceGrammarMigration.kt`.
        SurfaceGrammarMigration.runIfNeeded(ds, database, dbPath)

        // venue-rig-fixes plan step 16: every stack's auto numbers derived once from position, backed
        // up first when one changes. After step 15. `AutoNumberTidyMigration.kt`.
        AutoNumberTidyMigration.runIfNeeded(ds, database, dbPath)

        // surface-setup plan step 17: every project's channel strips turned into jobs, backed up first
        // when it holds a strip. After step 16. `SurfaceJobsMigration.kt`.
        SurfaceJobsMigration.runIfNeeded(ds, database, dbPath)

        // cloud-p2 plan step 18: GitHub sync's identity table dropped, backed up first when it holds
        // the identity; its credentials go once the store exists. After step 17. `GitHubRetirementMigration.kt`.
        retiredGitHub = GitHubRetirementMigration.runIfNeeded(ds, database, dbPath)?.takeIf { it.legacy }?.repoUrls

        // beat-timing plan step 19: every step FX with no unit given one, backed up first when one
        // moves. After step 18. `CycleUnitMigration.kt`.
        CycleUnitMigration.runIfNeeded(ds, database, dbPath)

        // pyro plan step 20: the spent tubes dropped, since a tube now holds a cartridge or not, backed
        // up first when it holds rows. After step 19. `CartridgesMigration.kt`.
        CartridgesMigration.runIfNeeded(ds, database, dbPath)

        // beats-everywhere plan step 21: legacy colour FX moved onto Colour Cycle. After step 20.
        LegacyColourMigration.runIfNeeded(ds, database, dbPath)

        // pyro plan step 22: cue_events rebuilt so an event may name no tube (all loaded tubes),
        // backed up first when it holds events. After step 21. `CueEventAllMigration.kt`.
        CueEventAllMigration.runIfNeeded(ds, database, dbPath)

        // Step 23: busk_pads rebuilt to admit a desk-function pad. After step 22. `BuskPadFunctionMigration.kt`.
        BuskPadFunctionMigration.runIfNeeded(ds, database, dbPath)

        // Step 24: every cue's fade curve at an EasingCurve name, backed up first when one moves. After
        // step 23. `FadeCurveMigration.kt`.
        FadeCurveMigration.runIfNeeded(ds, database, dbPath)

        databaseInitWindow = startedAt to java.time.Instant.now()
        return database
    }

}

/** The system property `main` sets to the `local.conf` it loaded, which a backup keeps; unset in tests. */
const val CONFIG_FILE_PROPERTY = "lighting7.configFile"

/** How long a CoreMIDI notification burst is allowed to settle before one rescan answers it. */
private const val COREMIDI_RESCAN_DEBOUNCE_MS = 250L

/** How long the first list change of a burst waits before binding health is re-judged once for the whole burst. */
private const val BINDING_HEALTH_THROTTLE_MS = 50L
