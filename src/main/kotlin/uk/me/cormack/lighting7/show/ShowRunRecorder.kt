package uk.me.cormack.lighting7.show

import uk.me.cormack.lighting7.state.DbLane
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fx.CueStackManager
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRunMarks
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.ShowPhase
import uk.me.cormack.lighting7.models.ShowRunEnd
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.ShowRunMarkKind
import uk.me.cormack.lighting7.models.deleteWithMarks
import uk.me.cormack.lighting7.models.isCurtainTime
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext

private val logger = LoggerFactory.getLogger(ShowRunRecorder::class.java)

/**
 * The show's run recorder (show-time plan §3 "The recorder", D5–D9, D17): one per show. It hears
 * Start, Stop and every landed GO, keeps the open run in memory, writes it through to `show_runs`
 * and `show_run_marks` while it is recorded, and publishes [state], the source of `showTime.state`.
 *
 * Never on the GO path (P1): every event goes through a channel that one coroutine drains, so a GO
 * never waits on the recorder, and a recorder fault is logged, never thrown. Its writes are small (a
 * GO writes its new mark, the marks it closed and the run's end) but share the pool's one connection,
 * so a GO's own database work can queue behind one of them. Event times are read from [clock] when
 * the event is sent, not when it is drained. Its running state follows the show's playhead: a
 * playhead cleared without a Stop (its stack deleted or taken out of the
 * running order, by hand, an undo or a sync pull) stops it too.
 *
 * Runs are a log (D13): its writes make no show-history entry, through `RecordFolders.LOGS`.
 */
class ShowRunRecorder(
    private val projectId: Int,
    private val database: Database,
    private val fixtures: Fixtures,
    /** The desk's clock and zone: event times, and the show day that turns at 04:00 (D9). */
    @Volatile var clock: Clock = Clock.systemDefaultZone(),
    carried: Carry? = null,
) : FixturesChangeListener {

    /** A mark of the open run. [section] is the act or scene it times, for matching the next GO's. */
    class Mark(
        val uuid: UUID,
        val kind: ShowRunMarkKind,
        val phase: ShowPhase?,
        val section: String?,
        val bookmarkUuid: UUID?,
        val label: String?,
        val title: String?,
        val cueNumber: String?,
        val startedAt: Instant,
        var endedAt: Instant?,
    ) {
        /** Whether the row is written, and the end it was written with. */
        var stored = false
        var storedEnd: Instant? = null

        fun copy(section: String? = this.section) =
            Mark(uuid, kind, phase, section, bookmarkUuid, label, title, cueNumber, startedAt, endedAt).also {
                it.stored = stored
                it.storedEnd = storedEnd
            }
    }

    /** The run the recorder holds: written through to the tables only while [recorded] (D17). */
    class Run(
        val uuid: UUID,
        var recorded: Boolean,
        var kind: ShowRunKind,
        val startedAt: Instant,
        var curtainAt: Instant?,
        val intervalLength: Duration?,
        var endedAt: Instant? = null,
        var endedBy: ShowRunEnd? = null,
        val marks: MutableList<Mark> = mutableListOf(),
    ) {
        /** Whether the row is written, and the end it was written with. */
        var stored = false
        var storedEnd: Pair<Instant?, ShowRunEnd?> = null to null

        fun copy() = Run(uuid, recorded, kind, startedAt, curtainAt, intervalLength, endedAt, endedBy, marks.mapTo(mutableListOf()) { it.copy() })
            .also {
                it.stored = stored
                it.storedEnd = storedEnd
            }

        fun unstore() {
            stored = false
            marks.forEach { it.stored = false }
        }
    }

    /** What a same-project reload hands the next show's recorder (`ShowCarry`). */
    class Carry internal constructor(
        internal val run: Run?,
        internal val running: Boolean,
        internal val notRecordedDay: LocalDate?,
        internal val freshNextStart: Boolean,
        internal val nextKind: ShowRunKind? = null,
    )

    /** The open run as the clock reads it; the source of `showTime.state`. */
    data class Snapshot(
        val projectId: Int,
        /** Whether the show is running, a phase open or not. */
        val running: Boolean = false,
        /** The held run's uuid while it has a stored row. */
        val runUuid: UUID? = null,
        /** Whether the held run is recorded; with none held, as [nextRecorded]. */
        val recorded: Boolean = true,
        /** Whether the next run opened on this show day is recorded (D17). */
        val nextRecorded: Boolean = true,
        val kind: ShowRunKind? = null,
        /** Null while the show is stopped (P3), and while it runs between phases. */
        val phase: ShowPhase? = null,
        val phaseStartedAt: Instant? = null,
        val actLabel: String? = null,
        val sceneLabel: String? = null,
        /** The act a countdown counts down to, or, running between phases, the act *Start act now* opens. */
        val targetLabel: String? = null,
        val curtainAt: Instant? = null,
        val intervalLength: Duration? = null,
        /** At Down: the running time, from the first act's start less any stops. */
        val total: Duration? = null,
        /** Whether the held run ended at Down, running or not since: *Not recorded* is then the next Start's. */
        val cameDown: Boolean = false,
    )

    /** What *Start act now* did. */
    sealed interface StartActOutcome {
        data class Started(val title: String) : StartActOutcome
        data class Refused(val reason: String) : StartActOutcome
    }

    private sealed interface Event {
        val at: Instant
    }
    private data class Started(override val at: Instant) : Event
    private data class Stopped(override val at: Instant) : Event
    private data class Go(override val at: Instant, val stackId: Int, val entryId: Int) : Event
    private data class StartAct(override val at: Instant, val reply: CompletableDeferred<StartActOutcome>) : Event
    private data class NewRun(override val at: Instant, val reply: CompletableDeferred<Unit>) : Event
    private data class SetRecording(
        override val at: Instant,
        val recorded: Boolean,
        val kind: ShowRunKind?,
        val reply: CompletableDeferred<Boolean>,
    ) : Event
    private data class RunEdited(override val at: Instant, val uuid: UUID) : Event
    private data class DeleteRun(override val at: Instant, val uuid: UUID, val reply: CompletableDeferred<Boolean?>) : Event
    private data class Reconcile(override val at: Instant) : Event
    private data class Flush(override val at: Instant, val reply: CompletableDeferred<Unit>) : Event

    private val events = Channel<Event>(Channel.UNLIMITED)
    private var job: CompletableJob? = null
    @Volatile private var loop: Job? = null

    // Touched only on the loop's coroutine.
    private var run: Run? = carried?.run?.copy()
    private var running: Boolean = carried?.running ?: false
    private var notRecordedDay: LocalDate? = carried?.notRecordedDay
    private var freshNextStart: Boolean = carried?.freshNextStart ?: false
    /** The type chosen for the next run after a run with no row came down; the next opened run takes it. */
    private var nextKind: ShowRunKind? = carried?.nextKind
    private val adopted = carried != null
    /** [load] found the playhead set with no open run, and nothing has happened to the run it chose since. */
    private var loadFoundRunning = false
    @Volatile private var mapDirty = true
    private var map: ShowTiming.TimingMap = ShowTiming.TimingMap.EMPTY

    private val _state = MutableStateFlow(Snapshot(projectId))
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    /** What a reload carries to the next show's recorder: complete once [drain] has returned. */
    @Volatile private var carry: Carry = Carry(null, false, null, false)
    fun carry(): Carry = carry

    /** Start the loop, in a job of its own under [parent]'s when given. */
    fun start(parent: CoroutineScope? = null) {
        if (loop != null) return
        val context = parent?.coroutineContext ?: EmptyCoroutineContext
        val owned = SupervisorJob(context[Job])
        job = owned
        loop = CoroutineScope(context + owned + Dispatchers.IO).launch {
            try {
                guard("load") { load() }
                publish()
                for (event in events) {
                    guard(event::class.simpleName ?: "event") { handle(event) }
                    publish()
                }
            } finally {
                refuseQueued()
            }
        }
    }

    /** Take no more events; the loop handles those already queued, then ends. */
    fun stop() {
        events.close()
        if (loop == null) refuseQueued()
        job?.complete()
    }

    /** [stop], and wait for every queued event to be handled, so [carry] reflects them all. */
    suspend fun drain(timeoutMs: Long = DRAIN_TIMEOUT_MS) {
        stop()
        val l = loop ?: return
        if (withTimeoutOrNull(timeoutMs) { l.join() } == null) {
            logger.warn("Show-time recorder did not drain within {} ms", timeoutMs)
        }
    }

    // ─── Doors ──────────────────────────────────────────────────────────

    /** The show started (`performShowActivate`, or a go-to onto a stopped show). Before its first GO. */
    fun showStarted() { send(Started(now())) }

    /** The show stopped (`performShowStop`). */
    fun showStopped() { send(Stopped(now())) }

    /** [CueStackManager.onGoLanded]: a GO with events on a running-order stack moves the phase (D5). */
    fun goLanded(go: CueStackManager.LandedGo) {
        if (!go.fireEvents || !go.inRunningOrder) return
        send(Go(now(), go.stackId, go.entryId))
    }

    suspend fun startActNow(): StartActOutcome = CompletableDeferred<StartActOutcome>().also { send(StartAct(now(), it)) }.await()

    suspend fun newRun() { CompletableDeferred<Unit>().also { send(NewRun(now(), it)) }.await() }

    /** Record the run, as [kind] when given, or stop recording it (D17). False when there is no run. */
    suspend fun setRecording(recorded: Boolean, kind: ShowRunKind?): Boolean =
        CompletableDeferred<Boolean>().also { send(SetRecording(now(), recorded, kind, it)) }.await()

    /** A run was changed over REST: the open run re-reads its type and curtain. */
    fun runEdited(uuid: UUID) { send(RunEdited(now(), uuid)) }

    /**
     * Delete this project's run [uuid] on the loop, so no write of the recorder's can bring it back; the
     * held run, if it is that one, is no longer recorded. Whether a row was deleted, or null when the
     * recorder is stopped and did nothing.
     */
    suspend fun deleteRun(uuid: UUID): Boolean? =
        CompletableDeferred<Boolean?>().also { send(DeleteRun(now(), uuid, it)) }.await()

    /** Wait until every event sent before this call is handled. */
    suspend fun flush() { CompletableDeferred<Unit>().also { send(Flush(now(), it)) }.await() }

    /** Event times are kept to the millisecond, as the tables and the wire keep them. */
    private fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun send(event: Event) {
        if (events.trySend(event).isFailure) refuse(event)
    }

    private fun refuse(event: Event) {
        logger.debug("Show-time recorder is stopped; {} dropped", event::class.simpleName)
        when (event) {
            is StartAct -> event.reply.complete(StartActOutcome.Refused("The show is reloading"))
            is NewRun -> event.reply.complete(Unit)
            is SetRecording -> event.reply.complete(false)
            is DeleteRun -> event.reply.complete(null)
            is Flush -> event.reply.complete(Unit)
            else -> Unit
        }
    }

    private fun refuseQueued() {
        while (true) refuse(events.tryReceive().getOrNull() ?: return)
    }

    override fun cueListChanged() { mapDirty = true }
    override fun cueStackListChanged() {
        mapDirty = true
        send(Reconcile(now()))
    }
    override fun promptBookChanged() { mapDirty = true }
    override fun showChanged(projectId: Int, activeStackId: Int?, activeStackName: String?) {
        if (projectId == this.projectId && activeStackId == null) send(Reconcile(now()))
    }

    // ─── The loop ───────────────────────────────────────────────────────

    private inline fun guard(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Show-time recorder: {} failed", what, e)
        }
    }

    /** A reply completes after [publish], so whoever awaits it reads the clock its event made. */
    private fun handle(event: Event) {
        if (event !is Started && event !is Reconcile && event !is RunEdited && event !is Flush) loadFoundRunning = false
        try {
            when (event) {
                is Started -> onStart(event.at)
                is Stopped -> onStop(event.at)
                is Go -> onGo(event.at, event.stackId, event.entryId)
                is StartAct -> onStartAct(event.at).let { publish(); event.reply.complete(it) }
                is NewRun -> { onNewRun(event.at); publish(); event.reply.complete(Unit) }
                is SetRecording -> onSetRecording(event.at, event.recorded, event.kind).let { publish(); event.reply.complete(it) }
                is RunEdited -> onRunEdited(event.uuid)
                is DeleteRun -> onDeleteRun(event.uuid).let { publish(); event.reply.complete(it) }
                is Reconcile -> onReconcile(event.at)
                is Flush -> { publish(); event.reply.complete(Unit) }
            }
        } catch (e: Exception) {
            when (event) {
                is StartAct -> event.reply.completeExceptionally(e)
                is NewRun -> event.reply.completeExceptionally(e)
                is SetRecording -> event.reply.completeExceptionally(e)
                is DeleteRun -> event.reply.completeExceptionally(e)
                is Flush -> event.reply.complete(Unit)
                else -> Unit
            }
            throw e
        }
    }

    private fun timing(): ShowTiming.TimingMap {
        if (mapDirty) {
            mapDirty = false
            map = try {
                DbLane.showRead { transaction(database) { DaoProject.findById(projectId)?.let(ShowTiming::read) } } ?: ShowTiming.TimingMap.EMPTY
            } catch (e: Exception) {
                mapDirty = true
                throw e
            }
        }
        return map
    }

    /**
     * What the last desk left. An open run: the show still running takes it up; a stopped show closes it
     * as stopped at the last moment it recorded. A running show with no open run was running one not
     * recorded, which a restart forgets: the show day's run that came down is held as it was, and
     * otherwise a fresh run not recorded times the rest of the evening, which a type then records. A
     * Start queued behind this was the one that set the playhead, and [onStart] undoes the guess.
     */
    private fun load() {
        if (adopted) {
            onReconcile(now())
            return
        }
        val (latest, active) = transaction(database) {
            val project = DaoProject.findById(projectId) ?: return@transaction null to false
            DaoShowRun.find { DaoShowRuns.project eq project.id }.maxByOrNull { it.startedAt }?.toRun() to (project.activeStackId != null)
        }
        val open = latest?.takeIf { it.endedAt == null }
        if (open == null) {
            if (!active) return
            val at = now()
            running = true
            loadFoundRunning = true
            val down = latest?.takeIf { it.endedBy == ShowRunEnd.DOWN && showDay(it.startedAt) == showDay(at) }
            if (down != null) run = down else openRun(at, showDay(at), recorded = false)
            return
        }
        if (active) {
            run = open
            running = true
        } else {
            val last = (open.marks.flatMap { listOfNotNull(it.startedAt, it.endedAt) } + open.startedAt).max()
            closeAll(open, last)
            open.endedAt = last
            open.endedBy = ShowRunEnd.STOPPED
            run = open
            persist(open)
        }
    }

    /** The playhead was cleared without a Stop: the recorder stops with it. */
    private fun onReconcile(at: Instant) {
        if (!running) return
        val playhead = DbLane.showRead { transaction(database) { DaoProject.findById(projectId)?.activeStackId } }
        if (playhead == null) onStop(at)
    }

    private fun onStart(at: Instant) {
        if (loadFoundRunning) {
            // A Start is sent only as the playhead is set, so this one set the playhead load read.
            loadFoundRunning = false
            running = false
            run = null
            notRecordedDay = null
        }
        // A Start while running means a Stop went unheard.
        if (running) onStop(at)
        running = true
        val today = showDay(at)
        // Only a run recorded as this Start would record it resumes (D17).
        val held = run
        val last = if (notRecordedDay != today) {
            held?.takeIf { it.recorded }?.let(::reread) ?: latestRecorded()
        } else {
            held?.takeIf { !it.recorded }
        }
        if (!freshNextStart && last != null && last.endedBy == ShowRunEnd.STOPPED && last.endedAt != null && showDay(last.startedAt) == today) {
            if (last.endedAt!! < at) {
                last.marks += Mark(UUID.randomUUID(), ShowRunMarkKind.STOP, null, null, null, null, null, null, last.endedAt!!, at)
            }
            last.endedAt = null
            last.endedBy = null
            run = last
            persist(last)
            return
        }
        freshNextStart = false
        openRun(at, today)
    }

    private fun openRun(at: Instant, today: LocalDate, recorded: Boolean = notRecordedDay != today) {
        val (kind, curtainTime, interval) = transaction(database) {
            val project = DaoProject.findById(projectId)
            val lastKind = DaoShowRun.find { DaoShowRuns.project eq projectId }.maxByOrNull { it.startedAt }?.kind
            Triple(lastKind ?: DEFAULT_KIND, project?.curtainTime, project?.intervalLength)
        }
        notRecordedDay = if (recorded) null else today
        val fresh = Run(
            uuid = UUID.randomUUID(),
            recorded = recorded,
            kind = nextKind ?: kind,
            startedAt = at,
            curtainAt = curtainTime?.takeIf(::isCurtainTime)?.let { curtainOn(today, it) },
            intervalLength = interval,
        )
        nextKind = null
        run = fresh
        persist(fresh)
    }

    private fun onStop(at: Instant) {
        loadFoundRunning = false
        if (!running) return
        running = false
        val r = run ?: return
        if (r.endedAt == null) {
            closeAll(r, at)
            r.endedAt = at
            r.endedBy = ShowRunEnd.STOPPED
            persist(r)
        }
    }

    private fun onGo(at: Instant, stackId: Int, entryId: Int) {
        val r = run?.takeIf { running && it.endedAt == null } ?: return
        val entry = timing().entry(stackId, entryId) ?: return
        apply(r, entry, at)
    }

    /** The recorder's table (§3): a GO on [entry] at [at]. */
    private fun apply(r: Run, entry: ShowTiming.EntryTiming, at: Instant) {
        val map = timing()
        val phase = r.openPhase()
        if (map.down?.let { it.stackId == entry.stackId && it.entryId == entry.entryId } == true) {
            closeAll(r, at)
            r.marks += Mark(UUID.randomUUID(), ShowRunMarkKind.PHASE, ShowPhase.DOWN, null, null, null, null, entry.cueNumber, at, at)
            r.endedAt = at
            r.endedBy = ShowRunEnd.DOWN
            persist(r)
            return
        }
        when (val cls = entry.cls) {
            ShowTiming.Class.House -> {
                if (phase?.phase == ShowPhase.PRE_SHOW || phase?.phase == ShowPhase.INTERVAL) return
                val next = if (r.marks.any { it.phase == ShowPhase.ACT }) ShowPhase.INTERVAL else ShowPhase.PRE_SHOW
                closeAll(r, at)
                r.marks += Mark(UUID.randomUUID(), ShowRunMarkKind.PHASE, next, null, null, null, null, entry.cueNumber, at, null)
            }
            is ShowTiming.Class.Act -> {
                if (phase?.phase != ShowPhase.ACT || phase.section != cls.act.key) {
                    closeAll(r, at)
                    r.marks += cls.act.mark(ShowRunMarkKind.PHASE, ShowPhase.ACT, entry.cueNumber, at)
                }
                val scene = r.openScene()
                if (scene?.section != cls.scene?.key) {
                    scene?.endedAt = at
                    cls.scene?.let { r.marks += it.mark(ShowRunMarkKind.SCENE, null, entry.cueNumber, at) }
                }
            }
        }
        persist(r)
    }

    /** The next act's first entry, as a GO. Never Down's entry: that ends the run, which this never does. */
    private fun onStartAct(at: Instant): StartActOutcome {
        val r = run?.takeIf { running && it.endedAt == null } ?: return StartActOutcome.Refused("No run is open: start the show first")
        val map = timing()
        val lastAct = r.marks.lastOrNull { it.phase == ShowPhase.ACT }?.section
        val after = lastAct?.let { key -> map.actStarts.firstOrNull { it.act.key == key }?.act }
        val noAct = StartActOutcome.Refused("There is no next act")
        val next = (if (lastAct == null) map.actAfter(null) else after?.let(map::actAfter)) ?: return noAct
        if (map.down?.let { it.stackId == next.stackId && it.entryId == next.entryId } == true) return noAct
        apply(r, map.entry(next.stackId, next.entryId) ?: return noAct, at)
        return StartActOutcome.Started(next.act.title)
    }

    private fun onNewRun(at: Instant) {
        if (!running) {
            freshNextStart = true
            return
        }
        run?.let { r ->
            if (r.endedAt == null) {
                closeAll(r, at)
                r.endedAt = at
                r.endedBy = ShowRunEnd.STOPPED
                persist(r)
            }
        }
        openRun(at, showDay(at))
    }

    /**
     * Record the held run, or stop recording it (D17). A run that came down is left as it is: the choice
     * is the next Start's, as is [kind] when the run has no row to `PATCH`. A stopped run is the open
     * run's case, since the next Start resumes it.
     */
    private fun onSetRecording(at: Instant, recorded: Boolean, kind: ShowRunKind?): Boolean {
        val r = run ?: return false
        if (r.endedBy == ShowRunEnd.DOWN) {
            notRecordedDay = if (recorded) null else showDay(at)
            if (kind != null && !r.stored) {
                nextKind = kind
                r.kind = kind
            }
            return true
        }
        if (recorded) {
            notRecordedDay = null
            val wasRecorded = r.recorded
            kind?.let { r.kind = it }
            r.recorded = true
            persist(r, kindChanged = wasRecorded && kind != null)
        } else {
            notRecordedDay = showDay(at)
            if (r.recorded) {
                r.recorded = false
                if (deleteRow(r.uuid)) fixtures.showRunsChanged(projectId)
                r.unstore()
            }
        }
        return true
    }

    private fun onDeleteRun(uuid: UUID): Boolean {
        run?.takeIf { it.uuid == uuid }?.let {
            it.recorded = false
            it.unstore()
        }
        val deleted = deleteRow(uuid)
        if (deleted) fixtures.showRunsChanged(projectId)
        return deleted
    }

    private fun deleteRow(uuid: UUID): Boolean = transaction(database) {
        DaoShowRun.find { (DaoShowRuns.uuid eq uuid) and (DaoShowRuns.project eq projectId) }.firstOrNull()?.deleteWithMarks() != null
    }

    private fun onRunEdited(uuid: UUID) {
        val r = run?.takeIf { it.uuid == uuid && it.recorded } ?: return
        transaction(database) { DaoShowRun.find { DaoShowRuns.uuid eq uuid }.firstOrNull() }?.let { row ->
            r.kind = row.kind
            r.curtainAt = row.curtainAt
        }
    }

    // ─── The record ─────────────────────────────────────────────────────

    /**
     * Write [r] through while it is recorded: a new row with every field and every mark, or, for one
     * written, only what changed since: its end, new marks and the ends of marks it closed. The type,
     * curtain and report are the panel's once written ([kindChanged] aside). A row deleted under the
     * recorder is never written back: the run is then no longer recorded.
     */
    private fun persist(r: Run, kindChanged: Boolean = false) {
        if (!r.recorded) return
        val written = transaction(database) {
            val rowId = if (!r.stored) {
                DaoProject.findById(projectId) ?: return@transaction false
                DaoShowRuns.insertAndGetId {
                    it[project] = projectId
                    it[uuid] = r.uuid
                    it[kind] = r.kind
                    it[startedAt] = r.startedAt
                    it[curtainAt] = r.curtainAt
                    it[intervalLength] = r.intervalLength
                    it[endedAt] = r.endedAt
                    it[endedBy] = r.endedBy
                }
            } else {
                val id = DaoShowRuns.select(DaoShowRuns.id).where { DaoShowRuns.uuid eq r.uuid }.singleOrNull()?.get(DaoShowRuns.id)
                    ?: return@transaction null
                if (kindChanged || r.storedEnd != (r.endedAt to r.endedBy)) {
                    DaoShowRuns.update({ DaoShowRuns.id eq id }) {
                        if (kindChanged) it[kind] = r.kind
                        it[endedAt] = r.endedAt
                        it[endedBy] = r.endedBy
                    }
                }
                id
            }
            for (m in r.marks) {
                if (!m.stored) {
                    DaoShowRunMarks.insert {
                        it[run] = rowId
                        it[uuid] = m.uuid
                        it[kind] = m.kind
                        it[phase] = m.phase
                        it[bookmarkUuid] = m.bookmarkUuid
                        it[label] = m.label
                        it[title] = m.title
                        it[cueNumber] = m.cueNumber
                        it[startedAt] = m.startedAt
                        it[endedAt] = m.endedAt
                    }
                } else if (m.storedEnd != m.endedAt) {
                    DaoShowRunMarks.update({ DaoShowRunMarks.uuid eq m.uuid }) { it[endedAt] = m.endedAt }
                }
            }
            true
        }
        when (written) {
            true -> {
                r.stored = true
                r.storedEnd = r.endedAt to r.endedBy
                r.marks.forEach { it.stored = true; it.storedEnd = it.endedAt }
                fixtures.showRunsChanged(projectId)
            }
            null -> {
                logger.info("Show-time recorder: run {} was deleted; it is no longer recorded", r.uuid)
                r.recorded = false
                r.unstore()
            }
            false -> Unit
        }
    }

    /** [r] as its row holds it now, its marks keeping the sections [r] knew them by; null once deleted. */
    private fun reread(r: Run): Run? {
        val sections = r.marks.associate { it.uuid to it.section }
        val fresh = transaction(database) { DaoShowRun.find { DaoShowRuns.uuid eq r.uuid }.firstOrNull()?.toRun() } ?: return null
        fresh.marks.replaceAll { m -> if (m.uuid in sections) m.copy(section = sections[m.uuid]) else m }
        return fresh
    }

    private fun latestRecorded(): Run? = transaction(database) {
        DaoShowRun.find { DaoShowRuns.project eq projectId }.maxByOrNull { it.startedAt }?.toRun()
    }

    /**
     * A stored run as the recorder holds it. A mark keeps its act's or scene's bookmark, so its section
     * is that bookmark's. An act that is its stack (D8) stores none: it is the running-order stack of
     * that name, or, when no one stack has it (renamed, or two of a name), the one holding the cue
     * number its mark stored; left unmatched when still ambiguous.
     */
    private fun DaoShowRun.toRun(): Run {
        val stackActs = timingOrNull()?.entries.orEmpty().mapNotNull { e ->
            (e.cls as? ShowTiming.Class.Act)?.act?.takeIf { it.bookmarkUuid == null }?.let { it to e.cueNumber }
        }
        return Run(
            uuid = uuid,
            recorded = true,
            kind = kind,
            startedAt = startedAt,
            curtainAt = curtainAt,
            intervalLength = intervalLength,
            endedAt = endedAt,
            endedBy = endedBy,
            marks = orderedMarks().mapTo(mutableListOf()) { m ->
                val section = m.bookmarkUuid?.let { "bookmark:$it" }
                    ?: if (m.phase == ShowPhase.ACT) stackActKey(stackActs, m.title, m.cueNumber) else null
                Mark(m.uuid, m.kind, m.phase, section, m.bookmarkUuid, m.label, m.title, m.cueNumber, m.startedAt, m.endedAt)
                    .also { it.stored = true; it.storedEnd = m.endedAt }
            },
        ).also {
            it.stored = true
            it.storedEnd = endedAt to endedBy
        }
    }

    private fun stackActKey(acts: List<Pair<ShowTiming.Section, String?>>, title: String?, cueNumber: String?): String? {
        val named = acts.filter { it.first.title == title }
        named.map { it.first.key }.distinct().singleOrNull()?.let { return it }
        return (named.ifEmpty { acts }).filter { it.second == cueNumber }.map { it.first.key }.distinct().singleOrNull()
    }

    // ─── The clock ──────────────────────────────────────────────────────

    private fun publish() {
        val r = run
        carry = Carry(r?.copy(), running, notRecordedDay, freshNextStart, nextKind)
        val phase = r?.takeIf { running }?.let { if (it.endedBy == ShowRunEnd.DOWN) it.marks.lastOrNull { m -> m.phase == ShowPhase.DOWN } else it.openPhase() }
        val between = r != null && running && r.endedAt == null && phase == null
        val counting = phase?.phase == ShowPhase.PRE_SHOW || phase?.phase == ShowPhase.INTERVAL
        val target = if (counting || between) {
            timingOrNull()?.let { m ->
                val last = r.marks.lastOrNull { it.phase == ShowPhase.ACT }?.section
                if (last == null) m.actAfter(null) else m.actStarts.firstOrNull { it.act.key == last }?.act?.let(m::actAfter)
            }
        } else {
            null
        }
        val nextRecorded = notRecordedDay != showDay(now())
        _state.value = Snapshot(
            projectId = projectId,
            running = running,
            runUuid = r?.takeIf { it.recorded && it.stored }?.uuid,
            recorded = r?.recorded ?: nextRecorded,
            nextRecorded = nextRecorded,
            kind = r?.kind,
            phase = phase?.phase,
            phaseStartedAt = phase?.startedAt,
            actLabel = if (phase?.phase == ShowPhase.ACT) phase.title else null,
            sceneLabel = if (phase?.phase == ShowPhase.ACT) r.openScene()?.title else null,
            targetLabel = target?.act?.title,
            curtainAt = r?.curtainAt,
            intervalLength = r?.intervalLength,
            total = if (phase?.phase == ShowPhase.DOWN) r.total() else null,
            cameDown = r?.endedBy == ShowRunEnd.DOWN,
        )
    }

    private fun timingOrNull(): ShowTiming.TimingMap? = try {
        timing()
    } catch (e: Exception) {
        logger.warn("Show-time recorder: the timing map could not be read", e)
        null
    }

    /** The show day [at] falls on, turning at 04:00 desk time (D9). */
    internal fun showDay(at: Instant): LocalDate = LocalDateTime.ofInstant(at, clock.zone).minus(DAY_TURNS).toLocalDate()

    private fun curtainOn(day: LocalDate, curtainTime: String): Instant {
        val time = LocalTime.parse(curtainTime)
        val date = if (time < LocalTime.MIDNIGHT.plus(DAY_TURNS)) day.plusDays(1) else day
        return date.atTime(time).atZone(clock.zone).toInstant()
    }

    private companion object {
        /** The show day turns at 04:00 desk time (D9). */
        val DAY_TURNS: Duration = Duration.ofHours(4)

        /** A show's first run, with no run before it to take a type from. */
        val DEFAULT_KIND = ShowRunKind.TECH

        const val DRAIN_TIMEOUT_MS = 5_000L

        fun Run.openPhase(): Mark? = marks.lastOrNull { it.kind == ShowRunMarkKind.PHASE && it.endedAt == null }
        fun Run.openScene(): Mark? = marks.lastOrNull { it.kind == ShowRunMarkKind.SCENE && it.endedAt == null }

        fun closeAll(r: Run, at: Instant) {
            r.marks.filter { it.endedAt == null }.forEach { it.endedAt = at }
        }

        /** From the first act's start to Down, less the stops between. */
        fun Run.total(): Duration? {
            val down = endedAt ?: return null
            val from = marks.firstOrNull { it.phase == ShowPhase.ACT }?.startedAt ?: startedAt
            val stopped = marks.filter { it.kind == ShowRunMarkKind.STOP && it.startedAt >= from }
                .sumOf { Duration.between(it.startedAt, it.endedAt ?: it.startedAt).toMillis() }
            return Duration.between(from, down).minusMillis(stopped)
        }

        fun ShowTiming.Section.mark(kind: ShowRunMarkKind, phase: ShowPhase?, cueNumber: String?, at: Instant) =
            Mark(UUID.randomUUID(), kind, phase, key, bookmarkUuid, label, title, cueNumber, at, null)
    }
}
