package uk.me.cormack.lighting7.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.telemetry.LiveSentryContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Loads the current project's undo history and rehearses its cues, so the first GO finds both done.
 *
 * A start waits for it, for at most [budget]. A switch or a reload does not: it runs behind the show
 * once that has resumed. A history lost later, to a clear point or a failed load, is loaded again here,
 * since no press or GO loads it. Every failure is logged and passed over.
 */
class ShowWarmUp internal constructor(
    private val state: State,
    private val budget: Duration = START_BUDGET,
    /** How long a cleared history waits before it is loaded: long enough for the reload that often follows to go first. */
    private val settle: Duration = SETTLE,
    private val loadHistory: (projectId: Int) -> Unit = { state.history.ensure(it, retry = true) },
    private val rehearseCue: (Show, CueToRehearse) -> Unit = { show, cue -> rehearse(state, show, cue) },
) {
    /** One entry of a stack that a GO could land on. */
    internal data class CueToRehearse(val stackId: Int, val entryId: Int, val cueId: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + LiveSentryContext())
    private val reloadLock = Any()
    private var reload: Job? = null

    /** Warm [show] before the desk says it is ready. Returns once done, or once [budget] is spent. */
    fun beforeReady(show: Show) {
        val deadline = TimeSource.Monotonic.markNow() + budget
        val warming = scope.launch {
            state.bootProgress.update(BootPhase.CUE_PREWARM, "Loading undo history…", 80)
            loadHistoryOf(show.project.id.value)
            if (deadline.hasPassedNow()) return@launch
            state.bootProgress.update(BootPhase.CUE_PREWARM, "Rehearsing cues…", 90)
            rehearseAll(show, deadline)
        }
        val finished = runBlocking { withTimeoutOrNull(budget) { warming.join() } } != null
        if (!finished) logger.warn("The warm-up took longer than {}; the desk is ready without the rest of it", budget)
    }

    /** Warm [projectId] and its [show], if it has one, once the switch or reload under way has let go. */
    fun afterSwitch(projectId: Int, show: Show?): Job = scope.launch {
        loadHistoryOf(projectId)
        if (show != null) rehearseAll(show, deadline = null)
    }

    /** Load [projectId]'s history again after [wait], if it is still the current project's by then. */
    fun historyLost(projectId: Int, wait: Duration) {
        if (!isCurrent(projectId)) return
        synchronized(reloadLock) {
            reload?.cancel()
            reload = scope.launch {
                delay(wait + settle)
                loadHistoryOf(projectId)
            }
        }
    }

    fun close() = scope.cancel()

    private suspend fun loadHistoryOf(projectId: Int) = state.projectManager.betweenSwitches {
        if (!isCurrent(projectId)) return@betweenSwitches
        val hadHistory = state.history.isJournaled(projectId)
        val started = TimeSource.Monotonic.markNow()
        loadHistory(projectId)
        if (!hadHistory && state.history.isJournaled(projectId)) logger.info("Read the undo history in {}", started.elapsedNow())
    }

    private fun CoroutineScope.rehearseAll(show: Show, deadline: TimeSource.Monotonic.ValueTimeMark?) {
        val started = TimeSource.Monotonic.markNow()
        val cues = try {
            DbLane.showRead { cuesInOrder(show) }
        } catch (e: Exception) {
            logger.warn("Could not read the cues to rehearse", e)
            return
        }
        var rehearsed = 0
        for (cue in cues) {
            if (!isActive || !isLive(show) || deadline?.hasPassedNow() == true) break
            try {
                DbLane.showRead { rehearseCue(show, cue) }
                rehearsed++
            } catch (e: Exception) {
                if (!isActive) break
                logger.warn("Could not rehearse cue {} of stack {}", cue.cueId, cue.stackId, e)
            }
        }
        logger.info("Rehearsed {} of {} cues in {}", rehearsed, cues.size, started.elapsedNow())
    }

    /** Every cue a GO could land on: the running order's first, then the other stacks'. */
    private fun cuesInOrder(show: Show): List<CueToRehearse> = transaction(state.database) {
        val stacks = DaoProject[show.project.id].cueStacks.filter { it.type != CueStackType.SEPARATOR.name }
        val runState = show.cueStackManager.runState
        stacks.sortedWith(compareBy({ !it.inRunningOrder }, { it.sortOrder })).flatMap { stack ->
            val stackId = stack.id.value
            runState.orderedCueEntries(stackId).map { CueToRehearse(stackId, it.entryId, it.cueId) }
        }
    }

    private fun isCurrent(projectId: Int) = state.projectManager.currentProjectOrNull?.id?.value == projectId

    private fun isLive(show: Show) = !show.isClosing && state.projectManager.showOrNull === show

    internal companion object {
        private val logger = LoggerFactory.getLogger(ShowWarmUp::class.java)

        /** The most a start waits for the warm-up. */
        val START_BUDGET = 2.seconds

        private val SETTLE = 500.milliseconds

        /** Everything a GO onto [cue] reads, with nothing applied, announced or recorded. */
        fun rehearse(state: State, show: Show, cue: CueToRehearse) {
            show.cueStackManager.rehearseGo(state, cue.stackId, cue.entryId)
            state.sceneryService.preview(cue.stackId, cue.entryId, cue.cueId)
        }
    }
}
