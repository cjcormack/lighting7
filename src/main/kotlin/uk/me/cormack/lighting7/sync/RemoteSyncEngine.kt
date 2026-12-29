package uk.me.cormack.lighting7.sync

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.eclipse.jgit.lib.Repository
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.history.RecordRestorer
import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.telemetry.TraceSampling
import uk.me.cormack.lighting7.telemetry.Tracing
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.venue.VenuePins
import uk.me.cormack.lighting7.models.DaoSyncConfig
import uk.me.cormack.lighting7.models.DaoSyncConfigs
import uk.me.cormack.lighting7.models.DaoSyncSession
import uk.me.cormack.lighting7.models.DaoSyncSessionConflict
import uk.me.cormack.lighting7.models.DaoSyncSessionConflicts
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.state.WriterHolds
import uk.me.cormack.lighting7.sync.auth.AuthResolver
import uk.me.cormack.lighting7.sync.dto.FormatVersionJson
import uk.me.cormack.lighting7.sync.dto.InstallsJson
import uk.me.cormack.lighting7.sync.dto.ProjectJson
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.DurationUnit
import uk.me.cormack.lighting7.models.nowUtc
import uk.me.cormack.lighting7.models.toIsoUtc

/**
 * Cloud-sync remote engine. Three-way diffs the local DB and the remote tree at the
 * record level: disjoint edits auto-merge, same-record edits open a `sync_session` in
 * `CONFLICTS_PENDING` for the user to resolve via REST. After every terminal outcome
 * that advances local HEAD, [bootstrapSyncStateAtHead] writes the per-record `sync_state` rows that changed.
 *
 * One [Mutex] per project guards `runSync` / `applySession` / `abortSession` against
 * concurrent invocation; conflict resolution is multi-step and racing it would be a
 * footgun.
 */
class RemoteSyncEngine(
    private val state: State,
    private val authResolver: AuthResolver,
) {

    private val workingTree = SyncWorkingTree(state)
    private val snapshotEngine = SnapshotEngine(state)
    private val importer = ProjectImporter(state)
    private val restorer = RecordRestorer(state)
    private val syncLogger get() = state.syncLogger

    /** A venue's repo of tagged versions (venue plan §3.4): what [runSync] runs for a venue. */
    val venueRepo = VenueRepoSync(state, authResolver)

    private val projectLocks = ConcurrentHashMap<Int, Mutex>()

    private val failures = SyncFailures(authResolver)

    /** Test seams: just before an import's transaction, between an import and git's move, and before a push. */
    internal var beforeImport: (() -> Unit)? = null
    internal var afterImport: (() -> Unit)? = null
    internal var beforePush: (() -> Unit)? = null

    private fun resolveCredentials(repoUrl: String): GitCredentials = failures.credentialsFor(repoUrl)

    private fun authFailed(e: GitAuthException): SyncException = failures.authFailed(e)

    private fun remoteUrlOf(repo: Repository): String? = repo.config.getString("remote", REMOTE_NAME, "url")

    private suspend fun cloudRefusalOf(e: Throwable): SyncException? = failures.cloudRefusalOf(e)

    /**
     * Sync one project with its repo. While a show is on ([uk.me.cormack.lighting7.state.ShowOn]) this desk's
     * changes go out and other desks' wait, unless [take] asks for them by name; with [expect], only while what
     * waits is what was shown, as [WaitingChanges.review]'s token says (`WAITING_CHANGED` otherwise).
     */
    suspend fun runSync(
        projectId: Int,
        projectUuid: UUID,
        installUuid: UUID,
        installFriendlyName: String,
        trigger: SyncTrigger = SyncTrigger.MANUAL,
        take: Boolean = false,
        expect: String? = null,
    ): SyncRunResult = try {
        traceRun(projectId, projectUuid, installUuid, installFriendlyName, trigger, take, expect).also {
            DeskMetrics.global.syncRun(it.outcome, trigger)
            // The one run the log does not record; its `last_synced_at` is the seed's record of it.
            if (it.outcome == SyncOutcome.NO_OP && !trigger.logsIdleRuns) state.syncHealth.ran(projectId)
        }
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: Throwable) {
        DeskMetrics.global.syncRun(null, trigger)
        if (e !is SyncException) {
            runCatching {
                syncLogger.error(projectId, SyncLogEvent.RUN_FAILED, "${SyncHealth.UNKNOWN_CODE}: ${e.message ?: e::class.simpleName}")
            }
        }
        throw e
    }

    private suspend fun traceRun(
        projectId: Int,
        projectUuid: UUID,
        installUuid: UUID,
        installFriendlyName: String,
        trigger: SyncTrigger,
        take: Boolean,
        expect: String?,
    ): SyncRunResult = Tracing.transactionSuspending(TraceSampling.OP_SYNC_RUN, "sync.run") { span ->
        span?.setData("sync.trigger", trigger.name)
        val holds = WriterHolds()
        val startedAt = System.currentTimeMillis()
        val started = System.nanoTime()
        var outcome: SyncOutcome? = null
        val result = try {
            WriterHolds.measure(holds, SyncHoldPhase.OTHER) {
                val kind = transaction(state.database) { DaoProject.findById(projectId)?.kind }
                span?.setData("project.kind", kind?.name ?: "unknown")
                when (kind) {
                    // A venue syncs its published versions, never its draft (venue plan §3.4).
                    ProjectKind.VENUE -> runVenueSync(projectId, trigger, take, expect)
                    ProjectKind.VENUE_VERSION -> throw SyncException(
                        SyncErrorCode.SYNC_DISABLED, "A venue version syncs as a tag of its venue's repo, never on its own.",
                    )
                    else -> withProjectLock(projectId, SyncLogEvent.RUN_FAILED) {
                        doRun(projectId, projectUuid, installUuid, installFriendlyName, trigger, take, expect)
                    }
                }
            }.also { outcome = it.outcome }
        } finally {
            for ((phase, held) in holds.longest) span?.setData(SyncHoldPhase.dataKey(phase), held.toDouble(DurationUnit.MILLISECONDS))
            DeskMetrics.global.syncRunTimed(
                DeskMetrics.SyncRunTiming(
                    projectId = projectId,
                    trigger = trigger,
                    outcome = outcome?.name ?: "FAILED",
                    startedAtEpochMs = startedAt,
                    durationNanos = System.nanoTime() - started,
                    longestHoldNanos = holds.longest.mapValues { it.value.inWholeNanoseconds },
                    totalHoldNanos = holds.total.mapValues { it.value.inWholeNanoseconds },
                ),
            )
        }
        span?.setData("sync.outcome", result.outcome.name)
        result
    }

    /**
     * A venue's sync run: [VenueRepoSync.exchange] under the venue lock — the one publish and discard
     * hold, taken first — and this project's sync lock, logged as a show's run is. A clean draft that a
     * newer version replaced reloads, if the venue is live.
     */
    private suspend fun runVenueSync(venueId: Int, trigger: SyncTrigger, take: Boolean, expect: String?): SyncRunResult {
        val exchange = state.venueVersions.locked {
            withProjectLock(venueId, SyncLogEvent.RUN_FAILED) { venueExchangeLocked(venueId, trigger, take, expect) }
        }
        afterVenueExchange(venueId, exchange.draftReplaced)
        return exchange.result
    }

    /** A venue's exchange and its bookkeeping, under the venue and sync locks the caller holds. */
    private suspend fun venueExchangeLocked(
        venueId: Int,
        trigger: SyncTrigger,
        take: Boolean = false,
        expect: String? = null,
    ): VenueRepoSync.Exchange {
        if (trigger.logsIdleRuns) syncLogger.info(venueId, SyncLogEvent.RUN_STARTED, "Starting sync run")
        val exchange = venueRepo.exchange(venueId, take, expect)
        transaction(state.database) {
            DaoSyncConfig.find { DaoSyncConfigs.project eq venueId }.firstOrNull()?.let { cfg ->
                exchange.result.headSha.takeIf { it.isNotEmpty() }?.let { cfg.lastSyncedSha = it }
                cfg.lastSyncedAt = nowUtc()
            }
        }
        if (trigger.logsIdleRuns || exchange.result.outcome != SyncOutcome.NO_OP) {
            syncLogger.info(venueId, SyncLogEvent.RUN_DONE, "${exchange.result.outcome.name}: ${exchange.result.message}")
        }
        return exchange
    }

    private suspend fun afterVenueExchange(venueId: Int, draftReplaced: Boolean) {
        if (draftReplaced) reloadShowIfActive(venueId)
        // A pulled version may be newer than the live show's pin: judge its hold again (venue plan P5).
        withContext(Dispatchers.IO) { state.venueHold.refreshCurrent() }
    }

    /**
     * Run [block] under the locks a sync of [projectId] takes, a venue's lock too, so no sync, publish
     * or conflict apply runs beside it. [block]'s argument is a manual sync run under those locks,
     * against whatever repo the project is attached to when it runs. Failures are [block]'s to log.
     */
    internal suspend fun <T> withSyncLocks(projectId: Int, block: suspend (sync: suspend () -> SyncRunResult) -> T): T {
        val (kind, uuid) = transaction(state.database) { DaoProject.findById(projectId)?.let { it.kind to it.uuid } }
            ?: throw SyncException(SyncErrorCode.REPO_URL_MISSING, "No such project.")
        if (kind == ProjectKind.VENUE) {
            var replaced = false
            return try {
                state.venueVersions.locked {
                    withProjectLock(projectId, failEvent = null) {
                        block {
                            measured { venueExchangeLocked(projectId, SyncTrigger.MANUAL).also { replaced = replaced || it.draftReplaced }.result }
                        }
                    }
                }
            } finally {
                afterVenueExchange(projectId, replaced)
            }
        }
        val install = transaction(state.database) { DaoInstall.all().first().let { it.uuid to it.friendlyName } }
        return withProjectLock(projectId, failEvent = null) {
            block { measured { doRun(projectId, uuid, install.first, install.second, SyncTrigger.MANUAL) } }
        }
    }

    /** Commit a show's current state to its working tree, as a sync run first does; the caller holds [withSyncLocks]. */
    internal suspend fun snapshotHeld(projectId: Int) {
        val (uuid, install) = transaction(state.database) {
            DaoProject[projectId].uuid to DaoInstall.all().first().let { it.uuid to it.friendlyName }
        }
        snapshotEngine.snapshot(projectId, uuid, install.first, install.second, message = null)
    }

    private suspend fun measured(run: suspend () -> SyncRunResult): SyncRunResult = try {
        run().also { DeskMetrics.global.syncRun(it.outcome, SyncTrigger.MANUAL) }
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: Throwable) {
        DeskMetrics.global.syncRun(null, SyncTrigger.MANUAL)
        throw e
    }

    /**
     * Publish venue [venueId]'s draft through its repo ([VenueRepoSync.publish]) under its sync lock.
     * The caller (`VenueVersions.publish`) holds the venue lock and has checked the note and the draft.
     */
    suspend fun publishVenue(venueId: Int, note: String, publishedBy: String?): uk.me.cormack.lighting7.venue.VenueVersionDto =
        withProjectLock(venueId, SyncLogEvent.RUN_FAILED) {
            venueRepo.publish(venueId, note, publishedBy).also {
                syncLogger.info(venueId, SyncLogEvent.RUN_DONE, "PUSHED: Published v${it.number}: ${it.note}")
            }
        }

    private val snapshotRestore = SnapshotRestore(state)

    /** What restoring [sha] would do (sync-restore plan §3), under the project lock. */
    suspend fun reviewRestore(projectId: Int, sha: String): RestoreReviewDto =
        withProjectLock(projectId, failEvent = null) { snapshotRestore.review(projectId, sha) }

    /**
     * Restore [sha] (sync-restore plan §3), under the project lock for its whole run: its first sync
     * and its push are this engine's own runs, made under the lock it already holds. Both take other desks'
     * changes even while a show is on. The review is then worked out again, so it covers them; when it no longer
     * matches the one the admin accepted, the restore is refused and the changes it took stay in the show.
     */
    suspend fun restore(
        projectId: Int,
        projectUuid: UUID,
        installUuid: UUID,
        installFriendlyName: String,
        sha: String,
        token: String,
        note: String?,
    ): RestoreResultDto = withProjectLock(projectId, SyncLogEvent.RESTORE_FAILED) {
        val engine = object : SnapshotRestore.Engine {
            override suspend fun sync(): SyncRunResult =
                doRun(projectId, projectUuid, installUuid, installFriendlyName, SyncTrigger.MANUAL, take = true)

            override suspend fun reload(projectId: Int) = reloadShowIfActive(projectId)
        }
        snapshotRestore.restore(engine, projectId, projectUuid, installUuid, installFriendlyName, sha, token, note)
    }

    /**
     * Bring records back from [sha] (sync-restore plan session 3), under the project lock so no sync
     * moves the working tree while the snapshot is read.
     */
    internal suspend fun bringBack(
        projectId: Int,
        sha: String,
        records: List<BringBackRecordRef>,
        token: String?,
        dryRun: Boolean,
        origin: WriteOrigin,
        scriptsAllowed: Boolean,
    ): BringBackOutcome = withProjectLock(projectId, failEvent = null) {
        snapshotRestore.bringBack(projectId, sha, records, token, dryRun, origin, scriptsAllowed)
    }

    /**
     * Apply [projectId]'s resolved conflict session. While a show is on that brings other desks' changes into it, so
     * it needs [take] (`WAITING_UNCONFIRMED` otherwise), and with [expect] only while what waits has that token, as
     * [WaitingChanges.review] gave it (`WAITING_CHANGED` otherwise).
     */
    suspend fun applySession(
        projectId: Int,
        projectUuid: UUID,
        installUuid: UUID,
        installFriendlyName: String,
        take: Boolean = false,
        expect: String? = null,
    ): SyncRunResult {
        // Refused before the lock too, so that the screen's first ask is not logged as a failed apply.
        if (!take && state.showOn.isOn()) throw unconfirmed()
        return withProjectLock(projectId, SyncLogEvent.APPLY_FAILED) { applyLocked(projectId, projectUuid, installUuid, installFriendlyName, take, expect) }
    }

    private suspend fun applyLocked(
        projectId: Int,
        projectUuid: UUID,
        installUuid: UUID,
        installFriendlyName: String,
        take: Boolean,
        expect: String?,
    ): SyncRunResult {
        if (state.showOn.isOn()) {
            if (!take) throw unconfirmed()
            if (expect != null && state.waitingChanges.currentToken(projectId) != expect) {
                throw SyncException(SyncErrorCode.WAITING_CHANGED, "The changes waiting have changed since they were shown.")
            }
        }
        val result = doApply(projectId, projectUuid, installUuid, installFriendlyName)
        if (result.outcome == SyncOutcome.CONFLICTS_PENDING) {
            syncLogger.warn(projectId, SyncLogEvent.CONFLICTS_PENDING, result.message)
        } else {
            syncLogger.info(
                projectId, SyncLogEvent.APPLY_DONE,
                "${result.outcome.name}: ${result.message}",
            )
        }
        return result
    }

    private fun unconfirmed() =
        SyncException(SyncErrorCode.WAITING_UNCONFIRMED, "A show is on: applying brings other desks' changes into it, so confirm it first.")

    suspend fun abortSession(projectId: Int, projectUuid: UUID): AbortResult =
        withProjectLock(projectId, failEvent = null) {
            val result = doAbort(projectId, projectUuid)
            syncLogger.info(
                projectId, SyncLogEvent.SESSION_ABORTED,
                "Conflict session #${result.sessionId} aborted; working tree reset.",
            )
            result
        }

    /**
     * Acquire the per-project mutex and run [block]. If [block] throws [SyncException], or a cloud
     * refusal [cloudRefusalOf] reads as one, and [failEvent] is non-null, log it as an error before
     * rethrowing it as that — keeps the `{code}: {message}` formatting in one place. What waits is counted
     * again once the lock is let go, whatever [block] did.
     */
    private suspend fun <T> withProjectLock(
        projectId: Int,
        failEvent: String?,
        block: suspend () -> T,
    ): T {
        val mutex = projectLocks.computeIfAbsent(projectId) { Mutex() }
        return try {
            mutex.withLock {
                try {
                    block()
                } catch (e: Exception) {
                    val failure = e as? SyncException ?: cloudRefusalOf(e) ?: throw e
                    if (failEvent != null) {
                        syncLogger.error(
                            projectId, failEvent,
                            "${failure.code.name}: ${failure.message ?: failure.code.name}",
                        )
                    }
                    throw failure
                }
            }
        } finally {
            withContext(NonCancellable) { state.waitingChanges.recount(projectId) }
        }
    }

    private suspend fun doRun(
        projectId: Int,
        projectUuid: UUID,
        installUuid: UUID,
        installFriendlyName: String,
        trigger: SyncTrigger,
        take: Boolean = false,
        expect: String? = null,
    ): SyncRunResult {
        if (trigger.logsIdleRuns) {
            syncLogger.info(projectId, SyncLogEvent.RUN_STARTED, "Starting sync run")
        }
        val (repoUrl, branch) = transaction(state.database) {
            val cfg = DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.firstOrNull()
                ?: throw SyncException(SyncErrorCode.REPO_URL_MISSING, "Sync config has not been initialised for this project.")
            // "Synced iff a repo is attached" — a missing repoUrl is the single gate.
            val url = cfg.repoUrl?.takeIf { it.isNotBlank() }
                ?: throw SyncException(SyncErrorCode.REPO_URL_MISSING, "No repository is attached to this project — attach one to enable cloud sync.")

            ConflictSession.findActive(projectId)?.let { existing ->
                throw SyncException(
                    SyncErrorCode.SESSION_PENDING,
                    "A conflict-resolution session (#${existing.id.value}) is already open for this project — apply or abort it before starting another sync.",
                )
            }

            url to cfg.branch
        }

        val credentials = resolveCredentials(repoUrl)

        val workingTreePath = workingTree.pathFor(projectUuid)
        val guard = EditGuard(state, projectId, take, expect)
        val outcome = try {
            untilNoEditLands(guard) {
                Tracing.spanSuspending("sync.export", "snapshot") {
                    WriterHolds.phaseSuspending(SyncHoldPhase.SNAPSHOT) {
                        snapshotEngine.snapshot(
                            projectId, projectUuid, installUuid, installFriendlyName,
                            message = null,
                            logNoop = trigger.logsIdleRuns,
                        )
                    }
                }
                withNumberClashes(withContext(Dispatchers.IO) {
                    val repo = JGitClient.open(workingTreePath)
                        ?: throw SyncException(
                            SyncErrorCode.NO_REPO,
                            "Working tree at $workingTreePath has no git repo — take a snapshot first.",
                        )
                    repo.use {
                        configureAndExchange(it, projectId, installUuid, installFriendlyName, repoUrl, branch, credentials, guard)
                    }
                })
            }
        } catch (e: SyncException) {
            // A merge whose push was rejected is in the database already when its retry gives up.
            if (e.code == SyncErrorCode.SHOW_BEING_EDITED && guard.importedWhole) reloadShowIfActive(projectId)
            throw e
        }

        if (outcome.outcome != SyncOutcome.CONFLICTS_PENDING) {
            transaction(state.database) {
                val cfg = DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.firstOrNull()
                    ?: error("sync_config row vanished mid-sync for project $projectId")
                cfg.lastSyncedSha = outcome.agreedSha
                cfg.lastSyncedAt = nowUtc()
            }
        }

        if (guard.importedWhole) reloadShowIfActive(projectId)

        if (outcome.outcome == SyncOutcome.CONFLICTS_PENDING) {
            syncLogger.warn(
                projectId, SyncLogEvent.CONFLICTS_PENDING,
                "${outcome.conflictCount} conflict(s) need resolution (session #${outcome.sessionId}).",
            )
        } else if (trigger.logsIdleRuns || outcome.outcome != SyncOutcome.NO_OP) {
            // A NO_OP auto tick is the steady state, not news: logging it once a minute is
            // what used to evict the project's real history. Anything that actually moved
            // — or any manual run — still writes its row.
            syncLogger.info(
                projectId, SyncLogEvent.RUN_DONE,
                "${outcome.outcome.name}: ${outcome.message}",
            )
        }

        return outcome
    }

    /**
     * Run [block], which starts from a new snapshot, again whenever an edit lands before its import:
     * the edit is then this desk's own change, merged or a conflict like any other. An edit on every try
     * is `SHOW_BEING_EDITED`, with the edits left for the next sync.
     */
    private suspend fun <T> untilNoEditLands(guard: EditGuard, block: suspend () -> T): T {
        while (true) {
            guard.startTry()
            try {
                return block()
            } catch (e: EditLanded) {
                if (!guard.metEdit()) {
                    throw SyncException(
                        SyncErrorCode.SHOW_BEING_EDITED,
                        "The show is being edited, so this sync stopped. Your edits are kept, and the changes wait for the next sync.",
                        e,
                    )
                }
                logger.info("The show was edited or started during a sync; starting again from a new snapshot")
            }
        }
    }

    private suspend fun configureAndExchange(
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        repoUrl: String,
        branch: String,
        credentials: GitCredentials,
        guard: EditGuard,
        attemptsRemaining: Int = MAX_PUSH_RETRIES,
    ): SyncRunResult {
        JGitClient.setRemote(repo, REMOTE_NAME, repoUrl)

        val remoteCommitId = try {
            JGitClient.fetch(repo, REMOTE_NAME, branch, credentials)
        } catch (e: GitAuthException) {
            throw authFailed(e)
        }

        val remoteRef = remoteBranchRef(branch)
        if (remoteCommitId != null) {
            checkRemoteTree(repo, projectId, remoteRef)
        }

        var relation = Tracing.span("sync.diff", "classify") { JGitClient.classify(repo, "HEAD", remoteRef) }
        if (relation is HistoryRelation.Diverged && catchUpSyncState(repo, projectId, remoteRef)) {
            // The snapshot took its deletion markers from the rows as they were.
            snapshotAgain(projectId, installUuid, installFriendlyName)
            relation = JGitClient.classify(repo, "HEAD", remoteRef)
        }
        logger.info("Sync classify for repo={}: {} (attempts remaining {})", repoUrl, relation, attemptsRemaining)
        guard.expect?.let { expected ->
            val head = JGitClient.head(repo)?.sha
            val remote = repo.resolve(remoteRef)?.name
            val waiting = if (head == null || remote == null) emptyList() else WaitingChanges.changes(repo, head, remote)
            if (WaitingChanges.tokenOf(waiting) != expected) {
                throw SyncException(SyncErrorCode.WAITING_CHANGED, "The changes waiting have changed since they were shown.")
            }
        }

        return Tracing.spanSuspending("sync.apply", relation::class.simpleName) {
            applyRelation(relation, repo, projectId, installUuid, installFriendlyName, repoUrl, branch, credentials, guard, attemptsRemaining)
        }
    }

    /** Bring `sync_state` up to what the remote took from a send whose answer was lost; true when it moved. */
    private fun catchUpSyncState(repo: Repository, projectId: Int, remoteRef: String): Boolean {
        if (!state.syncPushEnabled) return false
        val base = JGitClient.mergeBase(repo, "HEAD", remoteRef) ?: return false
        return WriterHolds.phase(SyncHoldPhase.SYNC_STATE) { SyncStateBookkeeping.catchUpTo(state.database, projectId, repo, base) }
    }

    /** Refuse a remote tree this desk cannot pull, before anything moves: a newer format, another project, a venue version it lacks. */
    private fun checkRemoteTree(repo: Repository, projectId: Int, remoteRef: String) {
        JGitClient.readBlob(repo, remoteRef, "formatVersion.json")?.let { json ->
            val remoteFormat = canonicalDecode(FormatVersionJson.serializer(), json)
            if (remoteFormat.formatVersion > SUPPORTED_FORMAT_VERSION) {
                throw SyncException(
                    SyncErrorCode.FORMAT_TOO_NEW,
                    "Repo format v${remoteFormat.formatVersion} is newer than this install supports (v$SUPPORTED_FORMAT_VERSION). Upgrade lighting7 before syncing.",
                )
            }
        }
        // Guard against attaching a foreign, non-empty repo: if the remote already
        // carries a project.json for a *different* project uuid, the three-way diff
        // would treat unrelated history as Diverged and clobber it. Only an empty
        // remote (create-new-repo) or a same-uuid remote (reconnect) is permitted.
        JGitClient.readBlob(repo, remoteRef, "project.json")?.let { json ->
            val remoteProject = runCatching {
                canonicalDecode(ProjectJson.serializer(), json)
            }.getOrNull()
            val remoteUuid = remoteProject?.uuid
            val localUuid = transaction(state.database) {
                DaoProject.findById(projectId)?.uuid?.toString()
            }
            if (remoteUuid != null && localUuid != null && remoteUuid != localUuid) {
                throw SyncException(
                    SyncErrorCode.PROJECT_MISMATCH,
                    "The remote repository belongs to a different project ($remoteUuid). " +
                        "Attach an empty repository, or add it as a new remote project instead.",
                )
            }
            // v24: a show's repo pins a venue version; pull nothing whose rig this desk does not
            // hold, before the working tree moves (the next snapshot would otherwise write the
            // old pin back over the remote's).
            remoteProject?.let { checkRemotePin(projectId, it) }
        }
        RESERVED_FOLDERS.firstOrNull { JGitClient.hasPath(repo, remoteRef, it) }?.let { folder ->
            throw SyncException(
                SyncErrorCode.FORMAT_TOO_NEW,
                "The remote holds $folder/, which a newer lighting7 writes and this install cannot apply. Upgrade lighting7 before syncing.",
            )
        }
    }

    private suspend fun applyRelation(
        relation: HistoryRelation,
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        repoUrl: String,
        branch: String,
        credentials: GitCredentials,
        guard: EditGuard,
        attemptsRemaining: Int,
    ): SyncRunResult {
        val remoteRef = remoteBranchRef(branch)
        return when (relation) {
            HistoryRelation.Equal -> {
                val head = JGitClient.head(repo)?.sha ?: error("Equal classification with null HEAD")
                if (!SyncStateBookkeeping.isRecordedAt(state.database, projectId, head)) bootstrapSyncStateAtHead(projectId, repo, head)
                SyncRunResult(SyncOutcome.NO_OP, pushed = 0, pulled = 0, replaced = 0, headSha = head, message = "Already in sync.", sessionId = null, conflictCount = 0)
            }
            HistoryRelation.RemoteAbsent -> {
                val head = JGitClient.head(repo)?.sha
                    ?: error("Cannot push from an unborn repo (snapshot should have created at least one commit).")
                pushAheadOrRedispatch(
                    repo, projectId, installUuid, installFriendlyName,
                    repoUrl, branch, credentials, guard,
                    headSha = head, ahead = 1, message = "Initial push to remote.",
                    attemptsRemaining = attemptsRemaining,
                )
            }
            is HistoryRelation.LocalAhead -> {
                val head = JGitClient.head(repo)?.sha ?: error("LocalAhead with null HEAD")
                pushAheadOrRedispatch(
                    repo, projectId, installUuid, installFriendlyName,
                    repoUrl, branch, credentials, guard,
                    headSha = head, ahead = relation.ahead,
                    message = "Pushed ${relation.ahead} commit(s).",
                    attemptsRemaining = attemptsRemaining,
                )
            }
            is HistoryRelation.RemoteAhead -> {
                if (guard.waits()) return waitBehind(repo, projectId, remoteRef)
                val clashes = fastForwardTo(repo, projectId, remoteRef, guard)
                val head = JGitClient.head(repo)?.sha ?: error("RemoteAhead fast-forward produced no HEAD")
                bootstrapSyncStateAtHead(projectId, repo, head)
                SyncRunResult(SyncOutcome.FAST_FORWARDED, pushed = 0, pulled = relation.behind, replaced = 0, headSha = head, message = "Pulled ${relation.behind} commit(s) from remote.", sessionId = null, conflictCount = 0, numberClashes = clashes)
            }
            is HistoryRelation.Diverged -> {
                handleDiverged(
                    repo, projectId, installUuid, installFriendlyName, branch, credentials, guard, relation,
                    attemptsRemaining = attemptsRemaining,
                )
            }
        }
    }

    /**
     * The `LocalAhead` / `RemoteAbsent` push path. On rejection, re-fetch and recurse into
     * [configureAndExchange] so the new history relation can be handled the same way as
     * the first attempt — the only difference is the decremented retry budget. This lets a
     * "we lost the push race; peer's commit means we're now Diverged" scenario fall
     * through to the full Diverged-with-retry handling, which the user-facing tests
     * exercise via concurrent runs.
     */
    private suspend fun pushAheadOrRedispatch(
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        repoUrl: String,
        branch: String,
        credentials: GitCredentials,
        guard: EditGuard,
        headSha: String,
        ahead: Int,
        message: String,
        attemptsRemaining: Int,
    ): SyncRunResult {
        if (!state.syncPushEnabled) {
            // Pull-only install: the commits stay local. sync_state is left where it is —
            // it records what this install and the remote last agreed on, and nothing new
            // has been agreed — and lastSyncedSha names the remote tip for the same reason,
            // or nothing while the remote is empty.
            val remoteSha = repo.resolve(remoteBranchRef(branch))?.name
            return SyncRunResult(
                SyncOutcome.NO_OP, pushed = 0, pulled = 0, replaced = 0,
                headSha = remoteSha ?: headSha,
                message = "$PUSH_DISABLED_PREFIX $ahead local commit(s) kept in the working tree.",
                sessionId = null, conflictCount = 0, agreedSha = remoteSha,
            )
        }
        val pushed = push(repo, branch, credentials)
        if (!pushIsRejected(pushed)) {
            ensurePushOk(pushed)
            bootstrapSyncStateAtHead(projectId, repo, headSha)
            return SyncRunResult(
                SyncOutcome.PUSHED, pushed = ahead, pulled = 0, replaced = 0,
                headSha = headSha, message = message, sessionId = null, conflictCount = 0,
            )
        }
        if (attemptsRemaining <= 0) {
            throw SyncException(
                SyncErrorCode.PUSH_REJECTED,
                "Remote rejected the push after $MAX_PUSH_RETRIES attempts: ${pushed.message ?: pushed.status}.",
            )
        }
        logger.info(
            "LocalAhead push rejected ({}); re-classifying with attempts remaining {}",
            pushed.message ?: pushed.status, attemptsRemaining - 1,
        )
        return configureAndExchange(
            repo, projectId, installUuid, installFriendlyName,
            repoUrl, branch, credentials, guard,
            attemptsRemaining = attemptsRemaining - 1,
        )
    }

    /**
     * Merge two parts of `project.json` three-way into the merged tree at [tree], which holds the
     * remote's: each where only this desk's moved since [baseSha] is written over the remote's,
     * and where only the remote's moved, or both did, the remote's stands — as the rest of
     * `project.json` (name, description, stage size) always has. With [keepOurs], this desk's is written
     * wherever it moved: a merge made while a show is on leaves the remote's unseen, so nobody here chose it.
     *
     * - A show's pin (`venueUuid`, `venueVersion`, `venueRepo`, v24) with its origin
     *   (`detachedFromVenueUuid`, `detachedFromVersion`), which Detach writes as it clears the pin, so
     *   the two move as one. Nothing arbitrates two desks re-pinning one show apart (an Update only
     *   moves a pin forward, on one desk).
     * - *In production* (show-view-fixes plan D16), a safety setting: a desk that just turned it on
     *   for a performance must not have the lock taken away by another desk's older commit.
     * - The curtain time and the interval length, each on its own, so the desk running the show keeps
     *   the times it set.
     *
     * No [baseSha] (unrelated histories) reads as a base with no pin, in production, with no times.
     */
    private fun mergeProjectPin(repo: Repository, tree: Path, localSha: String, baseSha: String?, keepOurs: Boolean) {
        fun at(ref: String?): ProjectJson? = ref
            ?.let { JGitClient.readBlob(repo, it, "project.json") }
            ?.let { runCatching { canonicalDecode(ProjectJson.serializer(), it) }.getOrNull() }
        fun ProjectJson.pin() = listOf(venueUuid, venueVersion, venueRepo, detachedFromVenueUuid, detachedFromVersion)
        val local = at(localSha) ?: return
        val path = tree.resolve("project.json")
        if (!Files.exists(path)) return
        val remote = runCatching { canonicalDecode(ProjectJson.serializer(), Files.readString(path)) }.getOrNull() ?: return
        if (local.pin() == remote.pin() && local.inProduction == remote.inProduction &&
            local.curtainTime == remote.curtainTime && local.intervalLengthMs == remote.intervalLengthMs
        ) return
        val base = at(baseSha)
        fun <T> oursStands(of: ProjectJson.() -> T, absent: T): Boolean {
            val was = base?.of() ?: absent
            return local.of() != remote.of() && local.of() != was && (keepOurs || remote.of() == was)
        }

        var merged = remote
        if (oursStands({ pin() }, listOf(null, null, null, null, null))) {
            merged = merged.copy(
                venueUuid = local.venueUuid, venueVersion = local.venueVersion, venueRepo = local.venueRepo,
                detachedFromVenueUuid = local.detachedFromVenueUuid, detachedFromVersion = local.detachedFromVersion,
            )
            logger.info("Auto-merge kept this desk's venue pin ({} v{}) over the remote's", local.venueUuid, local.venueVersion)
        }
        if (oursStands({ inProduction }, true)) {
            merged = merged.copy(inProduction = local.inProduction)
            logger.info("Auto-merge kept this desk's In production ({}) over the remote's", local.inProduction)
        }
        if (oursStands({ curtainTime }, null)) {
            merged = merged.copy(curtainTime = local.curtainTime)
            logger.info("Auto-merge kept this desk's curtain time ({}) over the remote's", local.curtainTime)
        }
        if (oursStands({ intervalLengthMs }, null)) {
            merged = merged.copy(intervalLengthMs = local.intervalLengthMs)
            logger.info("Auto-merge kept this desk's interval length ({} ms) over the remote's", local.intervalLengthMs)
        }
        if (merged != remote) Files.writeString(path, canonicalEncode(ProjectJson.serializer(), merged))
    }

    /**
     * The merged tree starts as the remote's and only records are laid over it, so its
     * `formatVersion.json` would stay the remote's — and a desk that writes a newer format than the
     * remote (the first sync after an upgrade) would push this desk's newer-shaped records under the
     * older number. For v32 that is exactly the hazard the bump exists to stop: a v31 reader would
     * import every overlaid cue file (no `cueStackUuid` any more) with no stack and push every stack
     * empty. So the merge says this desk's writer version whenever it is the newer; a remote newer
     * than this desk supports was refused before any merge ([configureAndExchange]).
     */
    private fun stampFormatVersion(tree: Path) {
        val path = tree.resolve("formatVersion.json")
        val ours = FormatVersionJson()
        val theirs = runCatching { canonicalDecode(FormatVersionJson.serializer(), Files.readString(path)) }.getOrNull()
        if (theirs != null && theirs.formatVersion >= ours.formatVersion) return
        Files.writeString(path, canonicalEncode(FormatVersionJson.serializer(), ours))
    }

    /**
     * A merged tree takes this desk's `formatVersion` ([stampFormatVersion]), which from
     * [LegacyNames.GLOSSARY_FORMAT_VERSION] says the FX library [LegacyNames.FX_LIBRARY], so a merge
     * with a remote written before it would have the import read the remote's bouncing FX that name no
     * `pingPong` as Direction alone. When the remote's archive is one that read them as on
     * ([LegacyNames.absentPingPongIsOn]), every record its tree supplies and this desk did not write
     * first spells that `pingPong` out; and the remote's `ProjectJson.fxLibrary`, which the version now
     * says, goes. Runs before [stampFormatVersion], whose version it reads.
     */
    private fun spellOutRemotePingPong(
        tree: Path,
        outcomes: Map<RecordKey, DiffOutcome>,
        localSnapshots: Map<RecordKey, RecordSnapshot>,
        remoteSnapshots: Map<RecordKey, RecordSnapshot>,
    ) {
        val project = runCatching { canonicalDecode(ProjectJson.serializer(), Files.readString(tree.resolve("project.json"))) }.getOrNull() ?: return
        val format = runCatching { canonicalDecode(FormatVersionJson.serializer(), Files.readString(tree.resolve("formatVersion.json"))) }.getOrNull() ?: return
        if (project.fxLibrary != null) {
            Files.writeString(tree.resolve("project.json"), canonicalEncode(ProjectJson.serializer(), project.copy(fxLibrary = null)))
        }
        if (!LegacyNames.absentPingPongIsOn(format.formatVersion, project.fxLibrary)) return
        val definitions = tree.resolve("fxDefinitions").takeIf { Files.isDirectory(it) }
            ?.let { dir -> Files.list(dir).use { files -> files.toList() } }
            .orEmpty()
            .let { files -> LegacyNames.definitionIds(files.asSequence().map(Files::readString)) }
        for ((key, remote) in remoteSnapshots) {
            if (remote.isDeleted || outcomes[key] is DiffOutcome.TakeLocal || outcomes[key] is DiffOutcome.TakeManual) continue
            val local = localSnapshots[key]
            for ((relPath, content) in remote.files) {
                if (local?.files?.get(relPath) == content) continue
                val file = tree.resolve(relPath)
                if (!Files.exists(file)) continue
                LegacyNames.spellOutAbsentPingPong(Files.readString(file), definitions)?.let { Files.writeString(file, it) }
            }
        }
    }

    /**
     * Refuse to pull [remote] into project [projectId] when it is another kind of project, or a show
     * pinned to a venue version this desk does not hold (`VENUE_MISSING`, naming the venue and the
     * repo it syncs from).
     */
    private fun checkRemotePin(projectId: Int, remote: ProjectJson) = transaction(state.database) {
        val local = DaoProject.findById(projectId) ?: return@transaction
        if (local.kind != remote.kind) {
            throw SyncException(
                SyncErrorCode.PROJECT_MISMATCH,
                "The remote repository holds a ${remote.kind.name.lowercase()}, but this project is a ${local.kind.name.lowercase()}.",
            )
        }
        if (remote.kind != ProjectKind.SHOW) return@transaction
        val venueUuid = remote.venueUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return@transaction
        val number = remote.venueVersion ?: return@transaction
        if (VenuePins.snapshotOf(venueUuid, number) == null) {
            val refusal = VenuePins.missing(venueUuid, number, remote.venueRepo, local.name)
            throw SyncException(SyncErrorCode.VENUE_MISSING, refusal.message ?: refusal.code)
        }
    }

    private suspend fun handleDiverged(
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        branch: String,
        credentials: GitCredentials,
        guard: EditGuard,
        relation: HistoryRelation.Diverged,
        attemptsRemaining: Int,
    ): SyncRunResult {
        val remoteRef = remoteBranchRef(branch)
        val localSha = JGitClient.head(repo)?.sha ?: error("Diverged with null HEAD")
        val remoteSha = repo.resolve(remoteRef)?.name ?: error("Diverged with null remote ref")
        val baseSha = JGitClient.mergeBase(repo, localSha, remoteSha)

        val localSnapshots = RecordHasher.fromRef(repo, localSha)
        val remoteSnapshots = RecordHasher.fromRef(repo, remoteSha)
        val syncStateMeta = readSyncStateMeta(repo, projectId)

        val outcomes = ThreeWayDiff.compute(
            localSnapshots.mapValues { it.value.toMeta() },
            remoteSnapshots.mapValues { it.value.toMeta() },
            syncStateMeta,
        )

        val conflictKeys = outcomes
            .filter { it.value is DiffOutcome.Conflict }
            .map { it.key }

        if (conflictKeys.isNotEmpty()) {
            return openConflictSessionFor(
                repo, projectId,
                outcomes, conflictKeys,
                localSnapshots, remoteSnapshots, baseSha,
                localSha, remoteSha,
            )
        }

        if (guard.waits()) {
            return sendAside(
                repo, projectId, installUuid, installFriendlyName, branch, credentials, guard,
                localSha, remoteSha, localSnapshots, remoteSnapshots, outcomes, relation.ahead, attemptsRemaining,
            )
        }

        return autoMerge(
            repo, projectId, installUuid, installFriendlyName,
            branch, credentials, guard,
            localSha, remoteSha,
            localSnapshots, remoteSnapshots, outcomes,
            relation.ahead, relation.behind,
            isFromConflictSession = false,
            attemptsRemaining = attemptsRemaining,
        )
    }

    /** The three-way diff's base ([SyncStateBookkeeping.readMeta]). One trip to the DB per diff invocation. */
    private fun readSyncStateMeta(repo: Repository, projectId: Int): Map<RecordKey, SnapshotMeta> =
        SyncStateBookkeeping.readMeta(state.database, projectId, repo)

    /**
     * Import the merged tree, commit it as a two-parent merge, and push. Used both for the
     * no-conflict Diverged path and the apply-session path. The caller supplies pre-computed
     * snapshots so we don't walk the trees twice.
     *
     * The import runs first, from a scratch copy, and git moves once it has committed, for
     * [fastForwardTo]'s reason: a desk stopped between the two has a database ahead of git, which the
     * next sync reads as the same content on both sides.
     *
     * On `PUSH_REJECTED` (a peer pushed between our fetch and our push), retry up to
     * [attemptsRemaining] times: re-fetch, re-classify, and either re-merge against the
     * new remote tip or surface new conflicts. A retry imports only what differs from the
     * merge before it.
     */
    private suspend fun autoMerge(
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        branch: String,
        credentials: GitCredentials,
        guard: EditGuard,
        localSha: String,
        remoteSha: String,
        localSnapshots: Map<RecordKey, RecordSnapshot>,
        remoteSnapshots: Map<RecordKey, RecordSnapshot>,
        outcomes: Map<RecordKey, DiffOutcome>,
        ahead: Int,
        behind: Int,
        isFromConflictSession: Boolean,
        attemptsRemaining: Int,
    ): SyncRunResult {
        val workingTreePath = repo.workTree.toPath()
        val baseSha = agreedBase(repo, projectId, localSha, remoteSha)
        val clashes = withScratchTree(repo, remoteSha) { scratch ->
            overlayMerge(repo, scratch, localSha, baseSha, localSnapshots, remoteSnapshots, outcomes)
            importTree(repo, projectId, scratch, CommittedShow.of(repo, localSha, localSnapshots), remoteSha, guard) {
                JGitClient.resetHard(repo, remoteSha)
                overlayMerge(repo, workingTreePath, localSha, baseSha, localSnapshots, remoteSnapshots, outcomes)
                // Ensure the merged tree carries the PDF matching the merged scriptHash (the
                // overlay above only writes record JSON, not the binary), and hydrate the local
                // store so the UI can render whichever side won. Done before stageAll so a
                // PDF add/remove is part of the merge commit.
                reconcileAndHydratePromptScripts(projectId, workingTreePath, reconcile = true)
            }
        }

        // The registry is unioned only into a merge that commits anyway: a merge whose sole
        // difference from the remote would be this install's registration is exactly the
        // registration-only commit SnapshotEngine refuses to make.
        val mergeChanges = JGitClient.stageAll(repo)
        if (mergeChanges && unionInstallRegistry(repo, workingTreePath, localSha, installUuid)) {
            JGitClient.stageAll(repo)
        }
        if (!mergeChanges) {
            // No tree-level diff vs remote — equivalent to a fast-forward.
            val head = JGitClient.head(repo)?.sha ?: error("Auto-merge no-op: null HEAD")
            bootstrapSyncStateAtHead(projectId, repo, head)
            return SyncRunResult(
                outcome = SyncOutcome.MERGED,
                pushed = 0, pulled = behind, replaced = 0,
                headSha = head,
                message = "Merged with remote (no local-only changes).",
                sessionId = null, conflictCount = 0, numberClashes = clashes,
            )
        }
        val (authorEmail, message) = mergeCredit(installUuid, installFriendlyName, if (isFromConflictSession) "Resolve" else "Merge")
        // After resetHard origin, HEAD is at remoteSha — that becomes parent #1
        // automatically. localSha is the extra parent that makes this a merge commit.
        val merged = JGitClient.commitWithParents(
            repo, installFriendlyName, authorEmail, message,
            extraParentSha = localSha,
        )

        if (!state.syncPushEnabled) {
            // Pull-only install: keep the merge commit locally. The DB is at the merged
            // state, but the last point both sides agree on is the remote tip we merged, so
            // that is what sync_state and lastSyncedSha record — the next three-way diff
            // then still sees this install's own edits as local changes.
            bootstrapSyncStateAtHead(projectId, repo, remoteSha)
            return SyncRunResult(
                outcome = SyncOutcome.MERGED,
                pushed = 0, pulled = behind, replaced = 0,
                headSha = remoteSha,
                message = "Merged ${ahead + behind} commit(s). $PUSH_DISABLED_PREFIX the merge is kept in the working tree.",
                sessionId = null, conflictCount = 0, numberClashes = clashes,
            )
        }

        val pushed = push(repo, branch, credentials)
        if (pushIsRejected(pushed)) {
            return retryAfterPushReject(
                repo, projectId, installUuid, installFriendlyName,
                branch, credentials, guard,
                mergedRemoteSha = remoteSha,
                isFromConflictSession = isFromConflictSession,
                rejectionMessage = pushed.message ?: pushed.status.toString(),
                attemptsRemaining = attemptsRemaining,
                clashes = clashes,
            )
        }
        ensurePushOk(pushed)

        bootstrapSyncStateAtHead(projectId, repo, merged.sha)

        return SyncRunResult(
            outcome = SyncOutcome.MERGED,
            pushed = ahead, pulled = behind, replaced = 0,
            headSha = merged.sha,
            message = "Merged ${ahead + behind} commit(s) and pushed.",
            sessionId = null, conflictCount = 0, numberClashes = clashes,
        )
    }

    /** A merge commit's author address and message. */
    private fun mergeCredit(installUuid: UUID, installFriendlyName: String, kind: String): Pair<String, String> {
        val shortInstall = installUuid.toString().take(8)
        return "$shortInstall@${SnapshotEngine.INSTALL_EMAIL_DOMAIN}" to
            "$installFriendlyName: $kind ${nowUtc().toIsoUtc()} [install:$shortInstall]"
    }

    /**
     * [autoMerge] while a show is on: push the merge of this desk's changes with the remote's, and leave the
     * branch, the working tree and the show where they are. The next run finds the branch behind the merge or
     * diverged from it and works out again what waits.
     *
     * The merge is rehearsed in a copy of the database first, so one another desk could not import is never
     * pushed; its prompt-book PDF and scene images are the ones that rehearsal's records name.
     */
    private suspend fun sendAside(
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        branch: String,
        credentials: GitCredentials,
        guard: EditGuard,
        localSha: String,
        remoteSha: String,
        localSnapshots: Map<RecordKey, RecordSnapshot>,
        remoteSnapshots: Map<RecordKey, RecordSnapshot>,
        outcomes: Map<RecordKey, DiffOutcome>,
        ahead: Int,
        attemptsRemaining: Int,
    ): SyncRunResult {
        if (!state.syncPushEnabled) {
            val waiting = waitingCount(repo, localSha, remoteSha, outcomes.filterValues { it is DiffOutcome.TakeRemote }.keys)
            return SyncRunResult(
                SyncOutcome.NO_OP, pushed = 0, pulled = 0, replaced = 0, headSha = remoteSha,
                message = "$PUSH_DISABLED_PREFIX $ahead local commit(s) kept in the working tree. ${waitingSaid(waiting)}".trim(),
                agreedSha = JGitClient.mergeBase(repo, localSha, remoteSha), waiting = waiting,
            )
        }
        val scratch = Files.createTempDirectory("lighting7-merge-")
        val mergedSha = try {
            JGitClient.extractTree(repo, remoteSha, scratch)
            overlayMerge(
                repo, scratch, localSha, agreedBase(repo, projectId, localSha, remoteSha),
                localSnapshots, remoteSnapshots, outcomes, keepOurs = true,
            )
            if (JGitClient.writeTree(repo, scratch) == JGitClient.treeOf(repo, remoteSha)) {
                null
            } else {
                Tracing.span("sync.rehearse", "merge") {
                    importer.rehearse(projectId, scratch) { binariesOf(projectId) }
                }?.let { reconcileBinaries(it, scratch) }
                unionInstallRegistry(repo, scratch, localSha, installUuid)
                val (authorEmail, message) = mergeCredit(installUuid, installFriendlyName, "Merge")
                JGitClient.commitAside(
                    repo, JGitClient.writeTree(repo, scratch), listOf(remoteSha, localSha), installFriendlyName, authorEmail, message,
                )
            }
        } finally {
            scratch.toFile().deleteRecursively()
        }

        if (mergedSha != null) {
            beforePush?.invoke()
            val pushed = JGitClient.pushCommit(repo, REMOTE_NAME, mergedSha, branch, credentials)
            if (pushIsRejected(pushed)) {
                if (attemptsRemaining <= 0) {
                    throw SyncException(
                        SyncErrorCode.PUSH_REJECTED,
                        "Remote rejected the push after $MAX_PUSH_RETRIES attempts: ${pushed.message ?: pushed.status}.",
                    )
                }
                logger.info("Push rejected ({}); merging again with attempts remaining {}", pushed.message ?: pushed.status, attemptsRemaining - 1)
                return configureAndExchange(
                    repo, projectId, installUuid, installFriendlyName, remoteUrlOf(repo) ?: error("The remote has no url"),
                    branch, credentials, guard, attemptsRemaining - 1,
                )
            }
            ensurePushOk(pushed)
        }
        // The remote holds every record as this desk's commit does, but for those that wait, whose rows there
        // are the ones they were last agreed at.
        bootstrapSyncStateAtHead(projectId, repo, localSha)

        val tip = mergedSha ?: remoteSha
        val waiting = waitingCount(repo, localSha, tip)
        val said = if (mergedSha != null) "Pushed $ahead commit(s)." else "Nothing to send."
        return SyncRunResult(
            if (mergedSha != null) SyncOutcome.PUSHED else SyncOutcome.NO_OP,
            pushed = if (mergedSha != null) ahead else 0, pulled = 0, replaced = 0, headSha = tip,
            message = "$said ${waitingSaid(waiting)}".trim(), agreedSha = localSha, waiting = waiting,
        )
    }

    /** The answer of a run that has nothing to send and, because a show is on, takes nothing. */
    private fun waitBehind(repo: Repository, projectId: Int, remoteRef: String): SyncRunResult {
        val head = JGitClient.head(repo)?.sha ?: error("RemoteAhead with null HEAD")
        val remoteSha = repo.resolve(remoteRef)?.name ?: error("RemoteAhead with null remote ref")
        if (!SyncStateBookkeeping.isRecordedAt(state.database, projectId, head)) bootstrapSyncStateAtHead(projectId, repo, head)
        val waiting = waitingCount(repo, head, remoteSha)
        return SyncRunResult(
            SyncOutcome.NO_OP, pushed = 0, pulled = 0, replaced = 0, headSha = remoteSha,
            message = "Nothing to send. ${waitingSaid(waiting)}".trim(), agreedSha = head, waiting = waiting,
        )
    }

    /**
     * How many records taking [theirs] would change in the show at [ours], of [among] alone when given, with
     * `project.json` counted as one. Log records are not counted ([RecordFolders.LOGS]).
     */
    private fun waitingCount(repo: Repository, ours: String, theirs: String, among: Set<RecordKey>? = null): Int {
        val mine = RecordHasher.fromRef(repo, ours)
        val incoming = RecordHasher.fromRef(repo, theirs)
        val records = (among ?: (mine.keys + incoming.keys)).count { key ->
            key.tableName !in RecordFolders.LOGS &&
                ThreeWayDiff.disagreement(mine[key]?.toMeta(), incoming[key]?.toMeta()) != null
        }
        fun projectAt(sha: String) = JGitClient.readBlob(repo, sha, "project.json")
            ?.let { runCatching { canonicalDecode(ProjectJson.serializer(), it).copy(fxLibrary = null) }.getOrNull() }
        return records + if (projectAt(ours) != projectAt(theirs)) 1 else 0
    }

    private fun waitingSaid(waiting: Int): String = when (waiting) {
        0 -> ""
        1 -> "1 change from other desks waits until the show ends."
        else -> "$waiting changes from other desks wait until the show ends."
    }

    /**
     * The commit whose `project.json` the merge of [localSha] and [remoteSha] compares with: their merge base, or
     * the later commit of this desk's that a run agreed on because both sides were alike, which made no merge.
     */
    private fun agreedBase(repo: Repository, projectId: Int, localSha: String, remoteSha: String): String? {
        val base = JGitClient.mergeBase(repo, localSha, remoteSha) ?: return null
        return SyncStateBookkeeping.watermark(state.database, projectId)
            ?.takeIf { JGitClient.isInHistoryOf(repo, base, it) && JGitClient.isInHistoryOf(repo, it, localSha) }
            ?: base
    }

    /**
     * Turn [tree], which holds the remote's, into the merge that [outcomes] decide, with
     * `project.json` merged by [mergeProjectPin].
     */
    private fun overlayMerge(
        repo: Repository,
        tree: Path,
        localSha: String,
        baseSha: String?,
        localSnapshots: Map<RecordKey, RecordSnapshot>,
        remoteSnapshots: Map<RecordKey, RecordSnapshot>,
        outcomes: Map<RecordKey, DiffOutcome>,
        keepOurs: Boolean = false,
    ) {
        // Overlay local-wins and manually-edited records onto the remote tip's
        // tree. For each winning record, delete any path that exists only on the remote
        // side (so a tombstone overlay removes the live record file, and vice-versa) and
        // write the local snapshot's files. For MANUAL we look up the file paths from the
        // local snapshot — the user can only manually edit a record that already existed
        // locally.
        for ((key, outcome) in outcomes) {
            when (outcome) {
                is DiffOutcome.TakeLocal -> {
                    val localSnap = localSnapshots[key] ?: continue
                    overlayLocalOntoRemote(tree, localSnap, remoteSnapshots[key])
                }
                is DiffOutcome.TakeManual -> {
                    val localSnap = localSnapshots[key]
                        ?: error("MANUAL resolution for $key but no local snapshot to anchor it")
                    val paths = localSnap.files.keys
                    if (paths.size != 1) {
                        error(
                            "MANUAL resolution for $key spans ${paths.size} files; " +
                                "MANUAL only supports single-file records",
                        )
                    }
                    removeRemoteOnlyPaths(tree, localSnap, remoteSnapshots[key])
                    writeWorkingTreeFile(tree, paths.single(), outcome.content)
                }
                else -> Unit
            }
        }

        // v24: a show's pin lives in project.json, which is not a record, so the overlay above
        // never touches it and the remote's would win — undoing a pin this desk set (an Extract
        // on a show that already synced) and taking its rig with it. Merge the pin three-way, and
        // In production with it.
        mergeProjectPin(repo, tree, localSha, baseSha, keepOurs)
        spellOutRemotePingPong(tree, outcomes, localSnapshots, remoteSnapshots)
        stampFormatVersion(tree)
    }

    /**
     * The merge tree starts from the remote tip, whose `installs.json` predates any
     * registration made on the local side — and [SnapshotEngine] never commits a registration
     * on its own, so one dropped here would stay off the remote until this install's next
     * non-merge commit, leaving its merged commits uncredited in the history view. Union the
     * local side's registry back in: peers as the remote has them, this install as the local
     * side names it (so a rename carried by the local commits survives the merge too).
     * Returns whether it changed the file.
     */
    private fun unionInstallRegistry(repo: Repository, workingTreePath: Path, localSha: String, installUuid: UUID): Boolean {
        val file = workingTreePath.resolve(SnapshotEngine.INSTALLS_FILE)
        val local = JGitClient.readBlob(repo, localSha, SnapshotEngine.INSTALLS_FILE)
            ?.let { runCatching { canonicalDecode(InstallsJson.serializer(), it).installs }.getOrNull() }
            ?: return false
        val remote = if (Files.exists(file)) {
            runCatching { canonicalDecode(InstallsJson.serializer(), Files.readString(file)).installs }.getOrNull()
                ?: return false
        } else {
            emptyMap()
        }
        val own = installUuid.toString()
        val merged = local + remote + listOfNotNull(local[own]?.let { own to it })
        if (merged == remote) return false
        Files.writeString(file, canonicalEncode(InstallsJson.serializer(), InstallsJson(installs = merged)))
        return true
    }

    private fun push(repo: Repository, branch: String, credentials: GitCredentials): PushResult {
        beforePush?.invoke()
        return JGitClient.push(repo, REMOTE_NAME, branch, credentials, force = false)
    }

    private fun pushIsRejected(result: PushResult): Boolean = when (result.status) {
        PushStatus.REJECTED_NONFASTFORWARD,
        PushStatus.REJECTED_REMOTE_CHANGED,
        PushStatus.REJECTED_OTHER -> true
        else -> false
    }

    /**
     * Push was rejected (a peer raced us between fetch and push). HEAD is at our merge
     * commit and the DB is at the merged state, or was: edits may have landed since its import, so each
     * try snapshots the show again on top of the merge first. Then re-fetch and either re-merge against
     * the new remote tip (if no new conflicts emerge) or surface the new conflicts.
     *
     * [mergedRemoteSha], the remote tip the merge took in, becomes the diff's base: both sides hold it now.
     *
     * [clashes] are the cue number clashes the merge's import resolved: an answer that leaves the
     * DB as that import did carries them, and one that imports again carries its own.
     */
    private suspend fun retryAfterPushReject(
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        branch: String,
        credentials: GitCredentials,
        guard: EditGuard,
        mergedRemoteSha: String,
        isFromConflictSession: Boolean,
        rejectionMessage: String,
        attemptsRemaining: Int,
        clashes: List<CueNumberClash>,
    ): SyncRunResult {
        if (attemptsRemaining <= 0) {
            throw SyncException(
                SyncErrorCode.PUSH_REJECTED,
                "Remote rejected the push after $MAX_PUSH_RETRIES attempts: $rejectionMessage. " +
                    "Try again — the remote keeps moving under us.",
            )
        }

        logger.info(
            "Push rejected ({}); re-fetching and retrying (attempts remaining: {})",
            rejectionMessage, attemptsRemaining,
        )
        bootstrapSyncStateAtHead(projectId, repo, mergedRemoteSha)
        return untilNoEditLands(guard) {
            snapshotAgain(projectId, installUuid, installFriendlyName)
            exchangeAgain(
                repo, projectId, installUuid, installFriendlyName, branch, credentials, guard,
                mergedRemoteSha, isFromConflictSession, attemptsRemaining, clashes,
            )
        }
    }

    /** Commit the show as it stands on top of HEAD, for a run that starts again. */
    private suspend fun snapshotAgain(projectId: Int, installUuid: UUID, installFriendlyName: String) {
        val projectUuid = transaction(state.database) { DaoProject[projectId].uuid }
        WriterHolds.phaseSuspending(SyncHoldPhase.SNAPSHOT) {
            snapshotEngine.snapshot(projectId, projectUuid, installUuid, installFriendlyName, message = null, logNoop = false)
        }
    }

    private suspend fun exchangeAgain(
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        branch: String,
        credentials: GitCredentials,
        guard: EditGuard,
        mergedRemoteSha: String,
        isFromConflictSession: Boolean,
        attemptsRemaining: Int,
        clashes: List<CueNumberClash>,
    ): SyncRunResult {
        try {
            JGitClient.fetch(repo, REMOTE_NAME, branch, credentials)
        } catch (e: GitAuthException) {
            throw authFailed(e)
        }

        // HEAD is our merge commit, or the snapshot of the edits since on top of it. It captures
        // both the user's work and the previous remote state, so it is the diff's "local" side.
        val newLocalSha = JGitClient.head(repo)?.sha ?: error("Null HEAD on retry")
        val remoteRef = remoteBranchRef(branch)
        val newRelation = JGitClient.classify(repo, "HEAD", remoteRef)

        return when (newRelation) {
            // The peer's push made our merge a fast-forward target — done.
            HistoryRelation.Equal -> {
                bootstrapSyncStateAtHead(projectId, repo, newLocalSha)
                SyncRunResult(
                    outcome = SyncOutcome.MERGED, pushed = 0, pulled = 0, replaced = 0,
                    headSha = newLocalSha,
                    message = "Merge already on remote after retry.",
                    sessionId = null, conflictCount = 0, numberClashes = clashes,
                )
            }
            HistoryRelation.RemoteAbsent -> {
                error("Remote vanished between push attempts; this should not happen.")
            }
            // Our merge is now ahead — just push it.
            is HistoryRelation.LocalAhead -> {
                val pushed = push(repo, branch, credentials)
                if (pushIsRejected(pushed)) {
                    return retryAfterPushReject(
                        repo, projectId, installUuid, installFriendlyName,
                        branch, credentials, guard, mergedRemoteSha, isFromConflictSession,
                        pushed.message ?: pushed.status.toString(), attemptsRemaining - 1, clashes,
                    )
                }
                ensurePushOk(pushed)
                bootstrapSyncStateAtHead(projectId, repo, newLocalSha)
                SyncRunResult(
                    outcome = SyncOutcome.MERGED, pushed = newRelation.ahead, pulled = 0, replaced = 0,
                    headSha = newLocalSha,
                    message = "Pushed merge after retry.",
                    sessionId = null, conflictCount = 0, numberClashes = clashes,
                )
            }
            // Remote moved ahead of us in a strict-superset way (peer fast-forwarded our
            // merge commit and then added more) — fast-forward our HEAD and re-import.
            is HistoryRelation.RemoteAhead -> {
                if (guard.waits()) return waitBehind(repo, projectId, remoteRef).copy(numberClashes = clashes)
                val pulledClashes = fastForwardTo(repo, projectId, remoteRef, guard)
                val head = JGitClient.head(repo)?.sha ?: error("Null HEAD after fast-forward retry")
                bootstrapSyncStateAtHead(projectId, repo, head)
                SyncRunResult(
                    outcome = SyncOutcome.FAST_FORWARDED,
                    pushed = 0, pulled = newRelation.behind, replaced = 0,
                    headSha = head,
                    message = "Fast-forwarded to peer's superset after retry.",
                    sessionId = null, conflictCount = 0, numberClashes = pulledClashes,
                )
            }
            // The common case: a peer's commit lands during our push window. Re-do the
            // diff against the new remote tip, merging in any record we hadn't already
            // resolved. New conflicts get surfaced (or, in the apply-from-session path,
            // throw SESSION_STALE so the user re-syncs and re-resolves cleanly).
            is HistoryRelation.Diverged -> {
                val remoteSha = repo.resolve(remoteRef)?.name
                    ?: error("Diverged with null remote ref on retry")
                val baseSha = JGitClient.mergeBase(repo, newLocalSha, remoteSha)
                val localSnapshots = RecordHasher.fromRef(repo, newLocalSha)
                val remoteSnapshots = RecordHasher.fromRef(repo, remoteSha)
                val syncStateMeta = readSyncStateMeta(repo, projectId)
                val outcomes = ThreeWayDiff.compute(
                    localSnapshots.mapValues { it.value.toMeta() },
                    remoteSnapshots.mapValues { it.value.toMeta() },
                    syncStateMeta,
                )
                val newConflictKeys = outcomes
                    .filter { it.value is DiffOutcome.Conflict }
                    .map { it.key }

                if (newConflictKeys.isNotEmpty()) {
                    if (isFromConflictSession) {
                        throw SyncException(
                            SyncErrorCode.SESSION_STALE,
                            "A peer pushed conflicting changes during apply (${newConflictKeys.size} new " +
                                "conflict(s)). Abort the session and re-run sync.",
                        )
                    }
                    return openConflictSessionFor(
                        repo, projectId,
                        outcomes, newConflictKeys,
                        localSnapshots, remoteSnapshots, baseSha,
                        newLocalSha, remoteSha,
                    ).copy(numberClashes = clashes)
                }

                if (guard.waits()) {
                    return sendAside(
                        repo, projectId, installUuid, installFriendlyName, branch, credentials, guard,
                        newLocalSha, remoteSha, localSnapshots, remoteSnapshots, outcomes, newRelation.ahead, attemptsRemaining - 1,
                    ).copy(numberClashes = clashes)
                }

                autoMerge(
                    repo, projectId, installUuid, installFriendlyName,
                    branch, credentials, guard,
                    newLocalSha, remoteSha,
                    localSnapshots, remoteSnapshots, outcomes,
                    newRelation.ahead, newRelation.behind,
                    isFromConflictSession = isFromConflictSession,
                    attemptsRemaining = attemptsRemaining - 1,
                )
            }
        }
    }

    /**
     * Hoist the conflict-session opening from [handleDiverged] so the push-retry path can
     * surface newly-discovered conflicts the same way the first-time-diverged path does.
     */
    private fun openConflictSessionFor(
        repo: Repository,
        projectId: Int,
        outcomes: Map<RecordKey, DiffOutcome>,
        conflictKeys: List<RecordKey>,
        localSnapshots: Map<RecordKey, RecordSnapshot>,
        remoteSnapshots: Map<RecordKey, RecordSnapshot>,
        baseSha: String?,
        localSha: String,
        remoteSha: String,
    ): SyncRunResult {
        val baseSnapshots = baseSha?.let { RecordHasher.fromRef(repo, it) } ?: emptyMap()
        val sessionId = transaction(state.database) {
            val project = DaoProject.findById(projectId)
                ?: error("Project $projectId vanished mid-sync")
            val rows = conflictKeys.map { key ->
                conflictRow(key, (outcomes[key] as DiffOutcome.Conflict).kind, localSnapshots, remoteSnapshots, baseSnapshots)
            }
            ConflictSession.open(project, localSha, remoteSha, baseSha, rows).id.value
        }
        return conflictsPending(
            projectId, sessionId, conflictKeys.size, localSha,
            "Found ${conflictKeys.size} conflict(s); resolve them in the UI to continue.",
        )
    }

    /** Tell the windows that session [sessionId] waits on [count] conflicts, and answer the run that found them. */
    private fun conflictsPending(projectId: Int, sessionId: Int, count: Int, localSha: String, message: String): SyncRunResult {
        state.emitCloudSyncEvent(
            uk.me.cormack.lighting7.plugins.CloudSyncConflictsPendingOutMessage(
                projectId = projectId,
                sessionId = sessionId,
                conflictCount = count,
            ),
        )
        return SyncRunResult(
            outcome = SyncOutcome.CONFLICTS_PENDING,
            pushed = 0, pulled = 0, replaced = 0,
            headSha = localSha,
            message = message,
            sessionId = sessionId,
            conflictCount = count,
        )
    }

    private fun conflictRow(
        key: RecordKey,
        kind: ConflictKind,
        localSnapshots: Map<RecordKey, RecordSnapshot>,
        remoteSnapshots: Map<RecordKey, RecordSnapshot>,
        baseSnapshots: Map<RecordKey, RecordSnapshot>,
    ) = ConflictRow(
        tableName = key.tableName,
        recordUuid = key.uuid,
        conflictKind = kind.name,
        localJson = localSnapshots[key]?.canonicalJsonForDisplay(),
        remoteJson = remoteSnapshots[key]?.canonicalJsonForDisplay(),
        baseJson = baseSnapshots[key]?.canonicalJsonForDisplay(),
    )

    /**
     * Overlay [localSnap]'s files onto the working tree, after deleting any path that
     * exists on the remote side but not in the local snapshot. This is what flips a
     * record-file ↔ tombstone-file pairing during merge — the kind of file changes
     * between sides, so just writing local without removing remote-only paths would
     * leave a stale file behind.
     */
    private fun overlayLocalOntoRemote(
        workingTreePath: Path,
        localSnap: RecordSnapshot,
        remoteSnap: RecordSnapshot?,
    ) {
        removeRemoteOnlyPaths(workingTreePath, localSnap, remoteSnap)
        for ((relPath, content) in localSnap.files) {
            writeWorkingTreeFile(workingTreePath, relPath, content)
        }
    }

    private fun removeRemoteOnlyPaths(
        workingTreePath: Path,
        localSnap: RecordSnapshot,
        remoteSnap: RecordSnapshot?,
    ) {
        val remotePaths = remoteSnap?.files?.keys ?: return
        for (path in remotePaths - localSnap.files.keys) {
            Files.deleteIfExists(workingTreePath.resolve(path))
        }
    }

    private suspend fun doApply(
        projectId: Int,
        projectUuid: UUID,
        installUuid: UUID,
        installFriendlyName: String,
    ): SyncRunResult {
        val view = transaction(state.database) {
            val cfg = DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.firstOrNull()
                ?: throw SyncException(SyncErrorCode.REPO_URL_MISSING, "Sync config has not been initialised for this project.")
            val session = ConflictSession.findActive(projectId)
                ?: throw SyncException(SyncErrorCode.SESSION_NOT_FOUND, "No active conflict session for this project.")
            if (session.state != SessionState.CONFLICTS_PENDING.name) {
                throw SyncException(SyncErrorCode.SESSION_NOT_FOUND, "Session is not in CONFLICTS_PENDING state.")
            }
            if (!ConflictSession.allResolved(session)) {
                throw SyncException(
                    SyncErrorCode.UNRESOLVED_CONFLICTS,
                    "Some conflicts still need a resolution before applying.",
                )
            }
            val resolutions = ConflictSession.listConflicts(session).associate { c ->
                val choice = c.resolution ?: error("allResolved guard violated")
                if (choice == ConflictResolution.MANUAL.name && c.manualValueJson == null) {
                    throw SyncException(
                        SyncErrorCode.UNRESOLVED_CONFLICTS,
                        "Conflict ${c.tableName}/${c.recordUuid} is marked MANUAL but has no replacement content.",
                    )
                }
                RecordKey(c.tableName, c.recordUuid) to ResolutionChoice(choice, c.manualValueJson)
            }
            session.state = SessionState.APPLYING.name
            ApplyView(
                sessionId = session.id.value,
                localSha = session.localSha ?: error("Session ${session.id.value} missing localSha"),
                remoteSha = session.remoteSha ?: error("Session ${session.id.value} missing remoteSha"),
                branch = cfg.branch,
                repoUrl = cfg.repoUrl?.takeIf { it.isNotBlank() }
                    ?: throw SyncException(SyncErrorCode.REPO_URL_MISSING, "Repository URL is not set."),
                resolutions = resolutions,
            )
        }

        fun moveSessionTo(to: SessionState) = transaction(state.database) {
            DaoSyncSession.findById(view.sessionId)?.state = to.name
        }
        val guard = EditGuard(state, projectId, take = true)
        val result = try {
            val credentials = resolveCredentials(view.repoUrl)
            val workingTreePath = workingTree.pathFor(projectUuid)
            withNumberClashes(withContext(Dispatchers.IO) {
                val repo = JGitClient.open(workingTreePath)
                    ?: throw SyncException(SyncErrorCode.NO_REPO, "Working tree at $workingTreePath has no git repo.")
                repo.use {
                    checkSessionStillOnBranch(it, view)
                    untilNoEditLands(guard) {
                        snapshotAgain(projectId, installUuid, installFriendlyName)
                        applyMergeFromSession(it, projectId, installUuid, installFriendlyName, view, credentials, guard)
                    }
                }
            })
        } catch (e: Exception) {
            if (!guard.imported) {
                // Nothing has changed, so the session and its choices stand.
                moveSessionTo(SessionState.CONFLICTS_PENDING)
            } else if (e is SyncException && e.code == SyncErrorCode.SHOW_BEING_EDITED) {
                // The choices are in the show and in this desk's commits: only the push waits.
                moveSessionTo(SessionState.DONE)
                if (guard.importedWhole) reloadShowIfActive(projectId)
            }
            throw e
        }
        if (guard.importedWhole) reloadShowIfActive(projectId)
        if (result.outcome == SyncOutcome.CONFLICTS_PENDING) return result

        transaction(state.database) {
            val session = DaoSyncSession.findById(view.sessionId) ?: return@transaction
            session.state = SessionState.DONE.name
            val cfg = DaoSyncConfig.find { DaoSyncConfigs.project eq projectId }.firstOrNull()
            cfg?.let {
                it.lastSyncedSha = result.headSha
                it.lastSyncedAt = nowUtc()
            }
        }

        return result
    }

    /**
     * HEAD must be the session's `localSha`, or a snapshot of this desk's edits on top of it. Anything
     * else means the branch moved under the session.
     */
    private fun checkSessionStillOnBranch(repo: Repository, view: ApplyView) {
        val relation = JGitClient.classify(repo, "HEAD", view.localSha)
        if (relation == HistoryRelation.Equal || relation is HistoryRelation.LocalAhead) return
        throw SyncException(
            SyncErrorCode.SESSION_STALE,
            "Local HEAD has moved since the session opened — abort the session and run sync again.",
        )
    }

    /**
     * Merge HEAD, this desk's show as it stands, with the remote's current tip under the session's
     * choices. A choice holds while its record is, on both desks, what it was at the session's commits;
     * one whose record has changed since is asked again, and so is any new conflict.
     */
    private suspend fun applyMergeFromSession(
        repo: Repository,
        projectId: Int,
        installUuid: UUID,
        installFriendlyName: String,
        view: ApplyView,
        credentials: GitCredentials,
        guard: EditGuard,
    ): SyncRunResult {
        try {
            JGitClient.fetch(repo, REMOTE_NAME, view.branch, credentials)
        } catch (e: GitAuthException) {
            throw authFailed(e)
        }
        val remoteRef = remoteBranchRef(view.branch)
        val localSha = JGitClient.head(repo)?.sha ?: error("Apply with null HEAD")
        val remoteSha = repo.resolve(remoteRef)?.name ?: error("Apply with null remote ref")
        if (remoteSha != view.remoteSha) checkRemoteTree(repo, projectId, remoteRef)

        val localSnapshots = RecordHasher.fromRef(repo, localSha)
        val remoteSnapshots = RecordHasher.fromRef(repo, remoteSha)
        val localThen = if (localSha == view.localSha) localSnapshots else RecordHasher.fromRef(repo, view.localSha)
        val remoteThen = if (remoteSha == view.remoteSha) remoteSnapshots else RecordHasher.fromRef(repo, view.remoteSha)
        val outcomes = ThreeWayDiff.compute(
            localSnapshots.mapValues { it.value.toMeta() },
            remoteSnapshots.mapValues { it.value.toMeta() },
            readSyncStateMeta(repo, projectId),
        ).toMutableMap()

        val (holding, changed) = view.resolutions.entries.partition { (key, _) ->
            localSnapshots[key]?.toMeta() == localThen[key]?.toMeta() && remoteSnapshots[key]?.toMeta() == remoteThen[key]?.toMeta()
        }
        for ((key, _) in changed) {
            val local = localSnapshots[key]?.toMeta() ?: continue
            val remote = remoteSnapshots[key]?.toMeta() ?: continue
            if (local != remote) outcomes[key] = DiffOutcome.Conflict(ThreeWayDiff.conflictKindFor(local, remote))
        }
        for ((key, choice) in holding) {
            outcomes[key] = when (choice.resolution) {
                ConflictResolution.LOCAL.name -> DiffOutcome.TakeLocal
                ConflictResolution.REMOTE.name -> DiffOutcome.TakeRemote
                ConflictResolution.MANUAL.name -> DiffOutcome.TakeManual(
                    choice.manualValueJson
                        ?: error("MANUAL resolution for $key missing manualValueJson at apply time"),
                )
                else -> error("Unexpected resolution: ${choice.resolution}")
            }
        }

        val asked = outcomes.mapNotNull { (key, outcome) -> (outcome as? DiffOutcome.Conflict)?.let { key to it.kind } }
        if (asked.isNotEmpty()) {
            val baseSha = JGitClient.mergeBase(repo, localSha, remoteSha)
            val baseSnapshots = baseSha?.let { RecordHasher.fromRef(repo, it) } ?: emptyMap()
            val rows = asked.map { (key, kind) -> conflictRow(key, kind, localSnapshots, remoteSnapshots, baseSnapshots) } +
                holding.mapNotNull { (key, choice) ->
                    val kind = ThreeWayDiff.disagreement(localSnapshots[key]?.toMeta(), remoteSnapshots[key]?.toMeta())
                        ?: return@mapNotNull null
                    conflictRow(key, kind, localSnapshots, remoteSnapshots, baseSnapshots)
                        .copy(resolution = choice.resolution, manualValueJson = choice.manualValueJson)
                }
            transaction(state.database) {
                ConflictSession.askAgain(DaoSyncSession[view.sessionId], localSha, remoteSha, baseSha, rows)
            }
            return conflictsPending(
                projectId, view.sessionId, asked.size, localSha,
                "${asked.size} conflict(s) changed since they were found, and need resolving again; nothing was applied.",
            )
        }

        return autoMerge(
            repo, projectId, installUuid, installFriendlyName,
            view.branch, credentials, guard,
            localSha, remoteSha,
            localSnapshots, remoteSnapshots, outcomes,
            ahead = 0, behind = 0,
            isFromConflictSession = true,
            attemptsRemaining = MAX_PUSH_RETRIES,
        )
    }

    private suspend fun doAbort(projectId: Int, projectUuid: UUID): AbortResult {
        val sessionId = transaction(state.database) {
            val session = ConflictSession.findActive(projectId)
                ?: throw SyncException(SyncErrorCode.SESSION_NOT_FOUND, "No active conflict session.")
            DaoSyncSessionConflict.find { DaoSyncSessionConflicts.session eq session.id }
                .forEach { it.delete() }
            session.state = SessionState.ABORTED.name
            session.id.value
        }

        val workingTreePath = workingTree.pathFor(projectUuid)
        withContext(Dispatchers.IO) {
            JGitClient.open(workingTreePath)?.use { repo ->
                JGitClient.head(repo)?.let { JGitClient.resetHard(repo, it.sha) }
            }
        }
        return AbortResult(sessionId = sessionId)
    }

    /**
     * Bring this project's `sync_state` rows to the tree at [sha], writing only those that read otherwise
     * there ([SyncStateBookkeeping.bootstrapAt]). Called after every terminal outcome that advances HEAD
     * (NO_OP, PUSHED, FAST_FORWARDED, MERGED); a project's first sync writes them all.
     */
    private fun bootstrapSyncStateAtHead(projectId: Int, repo: Repository, sha: String) =
        WriterHolds.phase(SyncHoldPhase.SYNC_STATE) { SyncStateBookkeeping.bootstrapAt(state.database, projectId, repo, sha) }

    /**
     * Fast-forward the local DB and git HEAD to the tip of [remoteRef].
     *
     * The DB import runs **first** — against a scratch materialisation of the remote tree
     * read straight from the git object store — and git HEAD / the working tree only
     * advance once that transaction has committed. This ordering is load-bearing.
     *
     * The naive shape (`resetHard(remoteRef)` then `replaceFromWorkingTree`) moves git HEAD
     * before the DB catches up. There is no `sync_session` for a plain fast-forward, so if
     * the import then threw (bad pulled record, FK/constraint failure) or the process died
     * in the window, [ConflictSession.recoverFromCrash] couldn't see it: git would sit
     * ahead of the DB, and the next [SnapshotEngine] run would re-export the *stale* DB over
     * the pulled tree and push it — silently reverting the peer's change across the mesh.
     *
     * Importing first inverts the failure mode: a mid-operation failure leaves the DB ahead
     * of git instead. The next sync then sees local (a fresh snapshot of the merged DB) and
     * remote carrying identical record content, which the three-way diff classifies as all
     * `NoOp` — a content-identical no-op merge with no data loss.
     */
    private suspend fun fastForwardTo(repo: Repository, projectId: Int, remoteRef: String, guard: EditGuard): List<CueNumberClash> {
        val remoteSha = repo.resolve(remoteRef)?.name
            ?: error("Cannot fast-forward: $remoteRef does not resolve")
        val localSha = JGitClient.head(repo)?.sha ?: error("Fast-forward with null HEAD")
        return withScratchTree(repo, remoteSha) { scratch ->
            importTree(repo, projectId, scratch, CommittedShow.at(repo, localSha), remoteSha, guard) {
                JGitClient.resetHard(repo, remoteSha)
                // HEAD (and the working tree) now hold the real remote bytes, including any
                // `promptScripts/{hash}.pdf`. Copy them into the local store so the book renders
                // without a manual re-import. No reconcile: a fast-forward adopts the remote tree
                // wholesale, so it already matches the pulled scriptHash exactly.
                reconcileAndHydratePromptScripts(projectId, repo.workTree.toPath(), reconcile = false)
            }
        }
    }

    /**
     * Apply the pulled or merged tree in [dir] to the DB, then [moveGit], and answer the cue number clashes
     * it resolved, for the run's result. Every path that imports puts them on the [SyncRunResult] it answers;
     * a push-rejected retry that imports again answers its own, since the DB is what that last import left.
     *
     * Only the records that differ from [standing], this desk's snapshot, are written, and the running show
     * takes them up as it does an undo's, once git and the prompt-book and scene files are where the
     * records say ([RecordRestorer.putIn]). Where they cannot go in that way ([PulledChanges.between]), the
     * whole tree replaces the show ([ProjectImporter.replaceFromWorkingTree]) and the run reloads it at its end.
     *
     * Throws [EditLanded], changing nothing, if an edit since [standing] stands in the way ([EditGuard]).
     */
    private suspend fun importTree(
        repo: Repository, projectId: Int, dir: Path, standing: CommittedShow, remoteSha: String, guard: EditGuard, moveGit: () -> Unit,
    ): List<CueNumberClash> {
        val changes = try {
            val format = JGitClient.readBlob(repo, remoteSha, "formatVersion.json")
                ?.let { canonicalDecode(FormatVersionJson.serializer(), it).formatVersion }
            PulledChanges.between(standing, dir, format)
        } catch (e: Exception) {
            logger.info("The pulled tree cannot be compared record by record: {}", e.message)
            null
        }
        beforeImport?.invoke()
        val origin = WriteOrigin.pull()
        // The windows hear what changed once the running show has it too.
        return state.history.announcements.whileOpen(origin) {
            val putIn = changes?.let {
                WriterHolds.phase(SyncHoldPhase.IMPORT) { restorer.putIn(projectId, origin, it) { now -> guard.check(standing, it, now) } }
            }
            val clashes = putIn?.numberClashes ?: WriterHolds.phase(SyncHoldPhase.IMPORT) {
                importer.replaceFromWorkingTree(projectId, dir) { guard.check(standing, dir) }.numberClashes
            }.also { guard.importedWhole = true }
            guard.imported = true
            state.controlSurfaceBindingService.invalidate(projectId)
            try {
                afterImport?.invoke()
                moveGit()
            } finally {
                if (putIn != null && !guard.importedWhole) settle(projectId, putIn)
            }
            clashes
        }
    }

    /** The running show takes up what [putIn] wrote; it is in the database whatever becomes of the run. */
    private suspend fun settle(projectId: Int, putIn: RecordRestorer.PutIn) = withContext(NonCancellable) {
        try {
            if (!WriterHolds.phaseSuspending(SyncHoldPhase.RELOAD) { putIn.settle() }) reloadShowIfActive(projectId)
        } catch (e: Exception) {
            logger.warn("Failed to bring the running show up to a pull for project {}", projectId, e)
        }
    }

    /** Run [block] on a temporary copy of [sha]'s text files, read from git's objects: neither HEAD nor the working tree moves. */
    private inline fun <T> withScratchTree(repo: Repository, sha: String, block: (Path) -> T): T {
        val scratch = Files.createTempDirectory("lighting7-sync-")
        return try {
            for ((relPath, content) in JGitClient.walkTree(repo, sha)) {
                writeWorkingTreeFile(scratch, relPath, content)
            }
            block(scratch)
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    /**
     * [result] with the cue number clashes its run's import resolved (cue model plan §3.9,
     * [SyncRunResult.numberClashes]) said in its message too — which the activity log and the
     * sync-done notification carry.
     */
    private fun withNumberClashes(result: SyncRunResult): SyncRunResult {
        val clashes = result.numberClashes
        if (clashes.isEmpty()) return result
        val said = clashes.joinToString(" ") { clash -> clash.describe().replaceFirstChar { it.uppercase() } + "." }
        return result.copy(message = "${result.message} $said")
    }

    /** Write [content] to `relPath` under [workingTreePath], creating parent dirs. */
    private fun writeWorkingTreeFile(workingTreePath: Path, relPath: String, content: String) {
        val target = workingTreePath.resolve(relPath)
        Files.createDirectories(target.parent)
        Files.writeString(target, content)
    }

    /**
     * After a pull materialises a new tree, keep prompt-book PDFs — and scene images, which
     * follow the same two moves keyed by the elements' paint — in sync with the local store.
     * When [reconcile] is true (the merge path) the tree is first reconciled to the
     * merged `scriptHash` — copying the winning PDF in from the store and dropping orphans
     * — so the merge commit is self-consistent (the record-overlay only writes JSON, never
     * the binary). Then every PDF in the tree's `promptScripts` directory is copied into
     * the store (byte-accurate) so the book renders without a manual re-import. Reads the referenced
     * hash from the DB, which reflects the just-applied merge/fast-forward.
     */
    private fun reconcileAndHydratePromptScripts(projectId: Int, treeDir: Path, reconcile: Boolean) {
        val binaries = transaction(state.database) { binariesOf(projectId) } ?: return
        if (reconcile) reconcileBinaries(binaries, treeDir)
        PromptScriptRepoSync.hydrateStore(state, binaries.projectUuid, treeDir)
        SceneImageRepoSync.hydrateStore(state, binaries.projectUuid, treeDir)
    }

    /** The hashes of the PDF and the scene images a show's records name. */
    private class Binaries(val projectUuid: UUID, val scripts: Set<String>, val images: Set<String>)

    /** Must be called inside a transaction, on whichever database it is to read. */
    private fun binariesOf(projectId: Int): Binaries? = DaoProject.findById(projectId)?.let {
        Binaries(it.uuid, listOfNotNull(it.promptBook?.scriptHash).toSet(), SceneImageRepoSync.referencedHashes(projectId))
    }

    private fun reconcileBinaries(binaries: Binaries, treeDir: Path) {
        PromptScriptRepoSync.reconcileTree(state, binaries.projectUuid, binaries.scripts, treeDir)
        SceneImageRepoSync.reconcileTree(state, binaries.projectUuid, binaries.images, treeDir)
    }

    private fun remoteBranchRef(branch: String): String = "refs/remotes/$REMOTE_NAME/$branch"

    private fun ensurePushOk(result: PushResult) {
        when (result.status) {
            PushStatus.OK, PushStatus.UP_TO_DATE -> Unit
            PushStatus.REJECTED_NONFASTFORWARD,
            PushStatus.REJECTED_REMOTE_CHANGED,
            PushStatus.REJECTED_OTHER ->
                throw SyncException(
                    SyncErrorCode.PUSH_REJECTED,
                    "Remote rejected the push: ${result.message ?: result.status}. " +
                        "This usually means another install pushed a commit between fetch and push — try again.",
                )
        }
    }

    private suspend fun reloadShowIfActive(projectId: Int) {
        val isActive = try {
            state.projectManager.currentProject.id.value == projectId
        } catch (_: Exception) {
            false
        }
        if (!isActive) return
        try {
            WriterHolds.phaseSuspending(SyncHoldPhase.RELOAD) { state.projectManager.switchProject(projectId, reload = true) }
        } catch (e: Exception) {
            logger.warn("Failed to hot-reload show after pull for project {}: {}", projectId, e.message)
        }
    }

    /**
     * Internal struct passed from the DB-read step into the IO-bound apply step. Holds the
     * resolution choice plus, for MANUAL, the user-edited content. Carrying both here means
     * the IO step doesn't need to revisit the DB for manual payloads.
     */
    private data class ApplyView(
        val sessionId: Int,
        val localSha: String,
        val remoteSha: String,
        val branch: String,
        val repoUrl: String,
        val resolutions: Map<RecordKey, ResolutionChoice>,
    )

    private data class ResolutionChoice(val resolution: String, val manualValueJson: String?)

    companion object {
        const val REMOTE_NAME = "origin"
        /** Cap on automatic retries when push is rejected by the remote. */
        const val MAX_PUSH_RETRIES = 3

        /** Leads every result message of a sync whose push `sync.push = false` skipped. */
        const val PUSH_DISABLED_PREFIX = "Push disabled on this install (sync.push = false):"
        private val logger = LoggerFactory.getLogger(RemoteSyncEngine::class.java)
    }
}

/**
 * Canonical-JSON view of a record snapshot for the conflict-resolution UI, suitable for
 * storing as a single TEXT column on `sync_session_conflict`. Returns `null` for
 * tombstones — the UI then renders a "(deleted)" placeholder instead of the marker file
 * body, matching the frontend `localJson: string | null` typing for the deletion conflict
 * kinds. Live-record files are joined in sorted-path order with a literal `\n`, matching
 * the order [RecordHasher] uses for hashing.
 */
private fun RecordSnapshot.canonicalJsonForDisplay(): String? {
    if (isDeleted) return null
    return files.entries.sortedBy { it.key }.joinToString("\n") { it.value }
}

/** The phases a `sync.run` trace gives its longest hold of the writer connection in ([WriterHolds]). */
internal object SyncHoldPhase {
    const val SNAPSHOT = "snapshot"
    const val IMPORT = "import"
    const val SYNC_STATE = "sync_state"
    const val RELOAD = "reload"

    /** The run's own bookkeeping: its config, its log and a conflict session. */
    const val OTHER = "other"

    /** The span data key a [phase]'s longest hold is sent under, in milliseconds. */
    fun dataKey(phase: String) = "sync.writer_hold.${phase}_ms"
}

/** Outcome of a successful sync run. The UI uses this to pick which toast/badge to show. */
enum class SyncOutcome { NO_OP, PUSHED, FAST_FORWARDED, MERGED, CONFLICTS_PENDING }

/**
 * What asked for a sync run. The only thing it changes is how chatty the run is in the
 * *activity log* — a person who pressed "Sync now" wants to see that it started and that
 * it found nothing; a background tick doing the same thing every minute would bury every
 * event worth reading (the log is capped per project, see
 * [SyncLogger.MAX_ENTRIES_PER_PROJECT]).
 *
 * Nothing about the sync itself differs, and failures are never suppressed either way.
 * [MANUAL] is the default so any new call site is loud until it opts out.
 */
enum class SyncTrigger(
    /** When false, rows that say only "a run happened and changed nothing" are skipped. */
    val logsIdleRuns: Boolean,
) {
    MANUAL(logsIdleRuns = true),
    AUTO(logsIdleRuns = false),

    /** The run that takes what waited, once the show is over. */
    SHOW_ENDED(logsIdleRuns = true),
}

@Serializable
data class SyncRunResult(
    val outcome: SyncOutcome,
    val pushed: Int,
    val pulled: Int,
    /** Number of remote commits dropped (always 0 in Phase 5; retained for API stability). */
    val replaced: Int,
    val headSha: String,
    val message: String,
    /** Set when `outcome == CONFLICTS_PENDING`; null otherwise. */
    val sessionId: Int? = null,
    /** Number of conflicts persisted; 0 unless `outcome == CONFLICTS_PENDING`. */
    val conflictCount: Int = 0,
    /**
     * Explicit cue numbers the pulled or merged tree held twice in one stack, each resolved by
     * keeping the lower-uuid entry's and making the other auto (cue model plan §3.9). Also said in
     * [message]. Empty for nearly every run.
     */
    val numberClashes: List<CueNumberClash> = emptyList(),
    /**
     * How many of other desks' changes wait because a show is on: records, or a venue's versions. Also said in
     * [message]. 0 when the run took what there was.
     */
    val waiting: Int = 0,
    /** The commit this install and the remote now agree on, for `sync_configs.lastSyncedSha`; null for none. */
    @Transient val agreedSha: String? = headSha,
)

@Serializable
data class AbortResult(val sessionId: Int)

/**
 * User-visible sync errors, with stable codes the UI can branch on. Mapped to HTTP
 * statuses inside the route layer (see [toHttpStatus]).
 */
enum class SyncErrorCode {
    REPO_URL_MISSING, SYNC_DISABLED,
    AUTH_FAILED,
    FORMAT_TOO_NEW, PUSH_REJECTED, NO_REPO,
    SESSION_PENDING, SESSION_NOT_FOUND, SESSION_STALE, UNRESOLVED_CONFLICTS,
    /** Attempted to change a project's repo to a different URL — repos are immutable; disconnect then reconnect. */
    REPO_URL_IMMUTABLE,
    /** The show was edited during each of a run's tries, so nothing was written over the edits; they wait for the next run. */
    SHOW_BEING_EDITED,
    /** The remote repo belongs to a different project (uuid mismatch) — attach an empty repo or import it as a new project. */
    PROJECT_MISMATCH,
    /** A show's repo pins a venue version this desk does not hold (venue plan §3.4) — sync the venue first. */
    VENUE_MISSING,
    /** A venue version's number is the remote's already, published on another desk (venue plan P7). */
    VENUE_VERSION_TAKEN,
    /** A pull-only install (`sync.push = false`) cannot publish a venue that has a repo. */
    VENUE_PUBLISH_PULL_ONLY,
    /** A venue's draft never syncs — no snapshot of it is taken; publish a version instead. */
    VENUE_DRAFT_NOT_SYNCED,
    /** A venue repo's tag is not a version this desk can read (no `venueVersion.json`, another venue's). */
    VENUE_REPO_INVALID,
    /** The snapshot to restore isn't HEAD or an ancestor of it, or the show has no history (sync-restore plan §3). */
    RESTORE_COMMIT_UNKNOWN,
    /** The restore would now do something other than its review said, or a write landed during it. */
    RESTORE_REVIEW_STALE,
    /** The snapshot to restore is the show as it is. */
    RESTORE_NO_CHANGES,
    /** A restore's note over 200 characters or holding a line break, or a blank sha or token. */
    RESTORE_INVALID,
    /** The snapshot's archive is older than this desk reads. */
    RESTORE_TOO_OLD,
    /** The snapshot's tree could not be imported for any other reason. */
    RESTORE_UNREADABLE,
    /** A cloud repo, and a desk neither adopted nor started with a developer token (cloud-p2 plan D3). */
    CLOUD_NOT_ADOPTED,
    /** The cloud's org does not have cloud sync (D4). */
    SYNC_OFF,
    /** The cloud has no such repo: it was deleted in the portal, or is another org's (D4). */
    REPO_NOT_FOUND,
    /** The push would take the org past its storage (D4). */
    SYNC_QUOTA_EXCEEDED,
    /** The cloud cannot store a push now, whatever the org's storage (D4). */
    SYNC_STORAGE_UNAVAILABLE,
    /** The cloud's repo API did not answer: making or listing repos waits for it (cloud-p2 plan D6). */
    CLOUD_UNREACHABLE,
    /** The cloud's repo API answered with a refusal no other code names; the message is the cloud's. */
    CLOUD_REFUSED,
    /** A pull-only install (`sync.push = false`) cannot make a cloud repo: it could never push to it. */
    CLOUD_SYNC_PULL_ONLY,
    /** A project asked to move to the cloud that does not sync with a GitHub repo. */
    MOVE_NOT_ON_GITHUB,
    /** A moved project's history on the cloud is not the history it moved from. */
    MOVE_HISTORY_MISMATCH,
    /** A show whose venue still syncs with GitHub: the venue moves to the cloud first. */
    VENUE_NOT_MOVED,
    /** A project attached to a GitHub repo, which the desk does not sync with: it moves to the cloud (cloud-p2 plan D8). */
    GITHUB_RETIRED,
    /** A repo neither of this desk's cloud (`cloud.baseUrl`) nor GitHub's, which the desk does not sync with. */
    NOT_A_CLOUD_REPO,
    /** *Take them now*: what waits is no longer what was shown, so nothing was taken. */
    WAITING_CHANGED,
    /** A conflict apply while a show is on, which would bring other desks' changes into it, without `take`. */
    WAITING_UNCONFIRMED,
}

/** Error response carrying a stable [code] so the frontend can branch on cause. */
@Serializable
data class SyncErrorResponse(val error: String, val code: String)

open class SyncException(val code: SyncErrorCode, message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

fun SyncErrorCode.toHttpStatus(): HttpStatusCode = when (this) {
    SyncErrorCode.REPO_URL_MISSING, SyncErrorCode.SYNC_DISABLED, SyncErrorCode.NO_REPO ->
        HttpStatusCode.BadRequest
    SyncErrorCode.AUTH_FAILED -> HttpStatusCode.Unauthorized
    SyncErrorCode.FORMAT_TOO_NEW -> HttpStatusCode.UnprocessableEntity
    SyncErrorCode.UNRESOLVED_CONFLICTS -> HttpStatusCode.UnprocessableEntity
    SyncErrorCode.PUSH_REJECTED, SyncErrorCode.SESSION_PENDING, SyncErrorCode.SESSION_STALE,
    SyncErrorCode.SHOW_BEING_EDITED,
    SyncErrorCode.REPO_URL_IMMUTABLE, SyncErrorCode.PROJECT_MISMATCH,
    SyncErrorCode.VENUE_MISSING, SyncErrorCode.VENUE_VERSION_TAKEN, SyncErrorCode.VENUE_PUBLISH_PULL_ONLY,
    SyncErrorCode.VENUE_DRAFT_NOT_SYNCED, SyncErrorCode.VENUE_REPO_INVALID, SyncErrorCode.WAITING_CHANGED,
    SyncErrorCode.WAITING_UNCONFIRMED ->
        HttpStatusCode.Conflict
    SyncErrorCode.SESSION_NOT_FOUND -> HttpStatusCode.NotFound
    SyncErrorCode.RESTORE_COMMIT_UNKNOWN -> HttpStatusCode.NotFound
    SyncErrorCode.RESTORE_REVIEW_STALE, SyncErrorCode.RESTORE_NO_CHANGES -> HttpStatusCode.Conflict
    SyncErrorCode.RESTORE_INVALID -> HttpStatusCode.BadRequest
    SyncErrorCode.RESTORE_TOO_OLD, SyncErrorCode.RESTORE_UNREADABLE -> HttpStatusCode.UnprocessableEntity
    SyncErrorCode.CLOUD_NOT_ADOPTED, SyncErrorCode.SYNC_OFF, SyncErrorCode.REPO_NOT_FOUND,
    SyncErrorCode.SYNC_QUOTA_EXCEEDED, SyncErrorCode.CLOUD_SYNC_PULL_ONLY,
    SyncErrorCode.MOVE_NOT_ON_GITHUB, SyncErrorCode.MOVE_HISTORY_MISMATCH,
    SyncErrorCode.VENUE_NOT_MOVED, SyncErrorCode.GITHUB_RETIRED, SyncErrorCode.NOT_A_CLOUD_REPO -> HttpStatusCode.Conflict
    SyncErrorCode.SYNC_STORAGE_UNAVAILABLE, SyncErrorCode.CLOUD_UNREACHABLE -> HttpStatusCode.ServiceUnavailable
    SyncErrorCode.CLOUD_REFUSED -> HttpStatusCode.BadGateway
}
