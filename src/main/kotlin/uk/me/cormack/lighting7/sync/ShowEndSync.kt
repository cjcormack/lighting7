package uk.me.cormack.lighting7.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.DaoInstall
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.ProjectKind
import uk.me.cormack.lighting7.plugins.CloudSyncDoneOutMessage
import uk.me.cormack.lighting7.plugins.CloudSyncFailedOutMessage
import uk.me.cormack.lighting7.plugins.CloudSyncStartedOutMessage
import uk.me.cormack.lighting7.state.State
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Takes what waited once the show ends: an ordinary run of each project that had changes waiting, whether auto-sync
 * is on or off, venues first so that a show's new pin finds its version. A project whose run fails is still owed, and
 * is tried again every [retryAfter], or at once when the show ends again, until a run succeeds or nothing waits for
 * it any more. A show that starts again puts the rest off until it ends; they are still waiting then.
 */
class ShowEndSync(private val state: State) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val owed: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private val lock = Any()

    /** One project's run; a test points it at an engine of its own. */
    internal var run: suspend (projectId: Int) -> Unit = { projectId ->
        val uuid = transaction(state.database) { DaoProject.findById(projectId)?.uuid }
        if (uuid != null) runSyncAndAnnounce(state, projectId, uuid, trigger = SyncTrigger.SHOW_ENDED)
    }

    /** Whether a show is on; a test steps in after the read. */
    internal var showIsOn: () -> Boolean = { state.showOn.isOn() }

    /** How long a project whose run failed waits before it is tried again. */
    @Volatile internal var retryAfter: Duration = 2.minutes

    @Volatile private var taking: Job? = null

    /** How many times the show has ended, under [lock]. */
    private var ends = 0

    /** Holds a signal while an end the running job has not yet seen is waiting; sent and drained under [lock]. */
    private val ended = Channel<Unit>(Channel.CONFLATED)

    /** Whether the show's end has yet to take what waits for [projectId]. */
    fun owes(projectId: Int): Boolean = projectId in owed

    /** The show has ended: take what waits, off the caller's thread. */
    fun showEnded() {
        synchronized(lock) {
            owed += state.waitingChanges.projectsWaiting()
            ends++
            ended.trySend(Unit)
            if (taking == null) taking = scope.launch { takeOwed() }
        }
    }

    /** Each end the job sees counts every project again and tries each owed one at once, a failed one included. */
    private suspend fun takeOwed() {
        var endsSeen = -1
        while (true) {
            val endsNow = synchronized(lock) {
                ended.tryReceive()
                ends
            }
            if (endsNow != endsSeen) {
                endsSeen = endsNow
                state.waitingChanges.recountAll()
            }
            owed.removeAll { state.waitingChanges.of(it).count == 0 }
            val projects = owed.toSet()
            val venues = transaction(state.database) { projects.filter { DaoProject.findById(it)?.kind == ProjectKind.VENUE } }
            for (projectId in venues + (projects - venues.toSet())) {
                if (showIsOn()) break
                take(projectId)
            }
            val on = showIsOn()
            synchronized(lock) {
                if (ends == endsSeen && (owed.isEmpty() || on)) {
                    if (on && owed.isNotEmpty()) logger.info("A show started before the changes waiting for {} came in; they wait for its end", owed)
                    taking = null
                    return
                }
            }
            withTimeoutOrNull(retryAfter) { ended.receive() }
        }
    }

    private suspend fun take(projectId: Int) {
        try {
            val endsBefore = synchronized(lock) { ends }
            run(projectId)
            // A show that started and ended during the run may have left changes waiting.
            synchronized(lock) { if (ends == endsBefore) owed -= projectId }
            state.waitingChanges.recount(projectId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("The changes waiting for project {} did not come in at the show's end; trying again in {}: {}", projectId, retryAfter, e.message)
        }
    }

    /** Wait for the runs [showEnded] started, retries included. */
    internal suspend fun awaitTaken() {
        taking?.join()
    }

    fun close() = scope.cancel()

    private companion object {
        private val logger = LoggerFactory.getLogger(ShowEndSync::class.java)
    }
}

/**
 * Run [projectId]'s sync and announce it on the cloud-sync stream: started, then done or failed. A
 * `CONFLICTS_PENDING` run announces itself from the engine. A refusal is rethrown once announced.
 */
internal suspend fun runSyncAndAnnounce(
    state: State,
    projectId: Int,
    projectUuid: UUID,
    take: Boolean = false,
    expect: String? = null,
    trigger: SyncTrigger = SyncTrigger.MANUAL,
): SyncRunResult {
    val install = transaction(state.database) {
        DaoInstall.all().firstOrNull()?.let { it.uuid to it.friendlyName }
            ?: error("Install row missing — `ensureInstallRow` should have created it on startup.")
    }
    state.emitCloudSyncEvent(CloudSyncStartedOutMessage(projectId))
    val result = try {
        state.remoteSyncEngine.runSync(
            projectId = projectId,
            projectUuid = projectUuid,
            installUuid = install.first,
            installFriendlyName = install.second,
            trigger = trigger,
            take = take,
            expect = expect,
        )
    } catch (e: SyncException) {
        state.emitCloudSyncEvent(CloudSyncFailedOutMessage(projectId, e.code.name, e.message ?: e.code.name))
        throw e
    }
    if (result.outcome != SyncOutcome.CONFLICTS_PENDING) {
        state.emitCloudSyncEvent(
            CloudSyncDoneOutMessage(
                projectId = projectId,
                outcome = result.outcome.name,
                headSha = result.headSha,
                pushed = result.pushed,
                pulled = result.pulled,
                replaced = result.replaced,
                message = result.message,
            ),
        )
    }
    return result
}
