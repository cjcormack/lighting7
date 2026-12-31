@file:OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.perf.PressClock
import uk.me.cormack.lighting7.telemetry.CueDoor
import uk.me.cormack.lighting7.telemetry.TraceSampling
import uk.me.cormack.lighting7.telemetry.Tracing
import io.sentry.ISpan

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.state.State
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

private val logger = LoggerFactory.getLogger("CueStackManager")

/**
 * Manages runtime state for active cue stacks.
 *
 * Tracks which entry is live in each stack and handles auto-advance timers. The entry is the
 * playback key (cue model plan P2): a stack's live entry, its standby, a GO TO, a preview and an
 * activate all name one, so a cue twice in one stack (D7) is never ambiguous.
 *
 * What a cue's contribution does on stage is **not** this class's call: a stack's live entry is a
 * *hold* on its cue, and [holds] — the hold registry, `fx/CueHolds.kt` — decides when a cue comes on,
 * goes off and at what priority it composes (P3, D3). A GO from entry *a* to entry *b* is
 * `acquire(cue(b), Stack(s, b))` then `release(cue(a), Stack(s, a))`, sharing one crossfade; a cue
 * another hold still keeps live stays on stage while this stack moves on.
 *
 * Supports crossfades: when a cue has `fadeDurationMs` configured, its outgoing and incoming Layer 4
 * assignments crossfade using per-cue fade weights and the configured [EasingCurve], and its effects
 * fade by size over the same time and curve (effects plan D1) — the outgoing cue's shrinking to
 * nothing and removed, the incoming cue's growing from nothing, and an effect the two cues share
 * running on untouched (P4). A first GO fades its cue in the same way, from what is on stage, and a GO
 * on a stack still releasing leaves the release running on beside it. A 0 s fade and a re-fire snap,
 * values and effects alike; a stop fades over the stack's release time ([stopStack]). Auto-advance and
 * crossfade are per-cue settings.
 *
 * Two halves of cue-stack running live next door rather than here, because neither needs the
 * firing machinery and both were making this class hard to read:
 * - [CueCrossfadeDriver] ticks the Layer 4 fade envelope (`crossfades`).
 * - [CueRunStateTracker] owns standby arming, the definition of "next", and the [CueRunState]
 *   broadcast ([runState]).
 */
class CueStackManager(
    private val fxEngine: FxEngine,
    private val projectId: Int? = null,
    /** Where the registry's frames go — `State.cueHoldsFrame`, which outlives this show. */
    holdsSink: MutableStateFlow<CueHolds.Frame> = MutableStateFlow(CueHolds.Frame.EMPTY),
    /** After every hold change: the surfaces' cue-pad LEDs. */
    onHoldsChanged: () -> Unit = {},
    /** How [CueHolds] edits an effect run it hands on in place — `routes.alignFx`. */
    fxAligner: FxAligner,
    /** Refuses an operator GO too soon after the last on its stack — `State.goCooldown`. */
    val goCooldown: GoCooldown = GoCooldown(),
) {
    private data class ActiveStackState(
        val stackId: Int,
        val activeEntryId: Int,
        val activeCueId: Int,
        var autoAdvanceJob: Job? = null,
        // The live cue's fade / auto-advance configuration, copied at activation so
        // [CueRunStateTracker.runStateFor] can describe the stack without going back to the DB.
        var fadeDurationMs: Long? = null,
        /** How long the live cue's crossfade runs: its fade, or its lanes' length ([TransitionPlan.lengthMs]). */
        var transitionDurationMs: Long? = null,
        var autoAdvance: Boolean = false,
        var autoAdvanceDelayMs: Long? = null,
        // When the live cue's crossfade started, or null when nothing faded (no outgoing cue, or a
        // GO between two holds of cues that were already on and stay on). Never cleared once set —
        // [CueRunStateTracker.runStateFor] treats an elapsed time past the duration as "settled".
        var fadeStartedAtMs: Long? = null,
        // Where the live entry stood once it has been removed from the list (cue model plan D16): the
        // stack still holds its cue, and its next GO fires the entry that followed it. Set in place,
        // like the fields above, so a timer another thread is attaching lands on the live instance.
        @Volatile var detachedAt: EntryPlace? = null,
        /** The live entry was gone to without its follow, whatever is stored for it. */
        val followWithheld: Boolean = false,
    )

    private val activeStacks = ConcurrentHashMap<Int, ActiveStackState>()

    /**
     * Orders rank changes against each other (busk-stack plan P3): a GO taking its place against a
     * release's end giving one up ([starting] are the stacks a GO is bringing on), and every restamp
     * of what the moved stacks have on stage ([applyRankChanges]), which reads the places as they
     * stand inside it so the last restamp is always of the latest ranks.
     */
    private val rankLock = Any()
    private val starting = HashSet<Int>()

    /** The live-stack table as the run-state half reads it — a snapshot per stack. */
    private val liveStacks = object : LiveStacks {
        override fun liveStack(stackId: Int): LiveStack? = activeStacks[stackId]?.let {
            LiveStack(
                activeEntryId = it.activeEntryId,
                activeCueId = it.activeCueId,
                fadeDurationMs = it.fadeDurationMs,
                transitionDurationMs = it.transitionDurationMs,
                fadeStartedAtMs = it.fadeStartedAtMs,
                autoAdvanceRunning = it.autoAdvanceJob?.isActive == true,
                autoAdvanceDelayMs = it.autoAdvanceDelayMs,
                detachedAt = it.detachedAt,
            )
        }

        override fun liveStackIds(): Set<Int> = activeStacks.keys
    }

    /**
     * Standby arming, the definition of "next", and the [CueRunState] broadcast. Public because
     * the routes, the WS snapshot and the stack DTO all ask it questions directly.
     */
    val runState: CueRunStateTracker = CueRunStateTracker(liveStacks)

    /**
     * The show's Move in dark ([MoveInDarkService]), told of every GO, standby change and stop. Set
     * by `Show` once both exist; null in a manager built without a show.
     */
    @Volatile var moveInDark: MoveInDarkService? = null
        set(value) {
            field = value
            runState.onNextMayHaveMoved = { stackId -> value?.replan(stackId) }
            holds.onEntriesRestamped = { priorities -> value?.onEntriesRestamped(priorities) }
        }

    /** The clock, in ms, that paces the Layer 4 crossfades and releases. A test holds and steps it. */
    @Volatile internal var crossfadeClock: () -> Long = System::currentTimeMillis

    /** Layer 4 crossfade envelopes. Owns its own per-stack table — see [CueCrossfadeDriver]. */
    private val crossfades = CueCrossfadeDriver(fxEngine, clock = { crossfadeClock() }).also { driver ->
        // A stopped stack keeps its rank while its release fades (busk-stack plan §3 "Priority").
        driver.onReleaseEnded = { stackId ->
            // Not while a GO is bringing the stack back: that GO has just taken its place.
            val moved = synchronized(rankLock) {
                if (activeStacks.containsKey(stackId) || stackId in starting) null else holds.ranks.remove(stackId)
            }
            moved?.let(::applyRankChanges)
        }
    }

    /** What holds each cue live — stacks and loose presses alike. See [CueHolds]. */
    val holds: CueHolds = CueHolds(fxEngine, crossfades, projectId, holdsSink, onHoldsChanged, fxAligner)
        .also { fxEngine.layerResolver.stackAt = it.ranks::stackAt }

    /**
     * Each stack's FX amount (effects plan D10): a runtime weight on the effects its cues run,
     * 100 % at load. Per show, so a project switch drops it; a reload carries it (`ShowCarry`).
     */
    val fxAmounts: StackFxAmounts = StackFxAmounts(holds.ranks).also { fxEngine.stackFxAmounts = it }

    /**
     * Set [stackId]'s FX amount, 0–1, and answer it as held. Every change re-sends provenance —
     * coalesced there, and as a cue-fade-only update, since an FX amount moves no programmer value — because
     * any weight can change what is on stage: a setting effect paints from half weight up.
     */
    fun setFxAmount(stackId: Int, amount: Double): Double {
        val (before, after) = fxAmounts.change(stackId, amount)
        if (before != after) fxEngine.provenance.emitUpdate(cueFadeOnly = true)
        return after
    }

    /**
     * Each stack uuid this show has resolved to its id. Kept for the show's life: a stack's id is fixed
     * while the show runs, and anything that re-creates the stacks (a sync pull) reloads, which builds a
     * new manager. A miss is not kept, since the stack may be created or restored later.
     */
    private val stackIdsByUuid = ConcurrentHashMap<String, Int>()

    /**
     * [stackUuid]'s id among this show's stacks, or null — how a stack binding (a MIDI fader, its
     * feedback) finds its stack. A fader moves at control rate, so the lookup is kept.
     */
    fun stackIdForUuid(database: org.jetbrains.exposed.v1.jdbc.Database, stackUuid: String): Int? {
        val projectId = projectId ?: return null
        stackIdsByUuid[stackUuid]?.let { return it }
        val uuid = runCatching { java.util.UUID.fromString(stackUuid) }.getOrNull() ?: return null
        val id = DbLane.showRead {
            transaction(database) {
                DaoCueStack.find { (DaoCueStacks.uuid eq uuid) and (DaoCueStacks.project eq projectId) }.firstOrNull()?.id?.value
            }
        } ?: return null
        stackIdsByUuid[stackUuid] = id
        return id
    }

    /**
     * Stacks the playhead left without firing where it went: each keeps its output until an
     * operator's GO on the playhead's stack, which lets them go as its cue comes in. A held stack's
     * own follow keeps it held; an operator's GO on the held stack itself takes it out of the hold.
     */
    private val heldForPlayheadGo: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    /**
     * The playhead has moved from [left] to [playhead] without a GO: [left], while it is live, stays
     * on stage until the playhead's next GO. A stack already held stays held; [playhead] is not.
     *
     * @return [left] when this put it in the hold.
     */
    fun holdUntilPlayheadGo(left: Int?, playhead: Int): Int? {
        val held = left?.takeIf { it != playhead && isStackActive(it) }
        if (held != null) heldForPlayheadGo += held
        heldForPlayheadGo -= playhead
        heldForPlayheadGo.retainAll { isStackActive(it) }
        return held
    }

    /** A reload brings back what the outgoing show held, the playhead's own stack excepted. */
    fun restoreHeldUntilPlayheadGo(held: Set<Int>, playhead: Int?) {
        if (playhead == null) return
        heldForPlayheadGo += held.filter { it != playhead && isStackActive(it) }
    }

    /** The GO meant to let held stack [stackId] go never came: it goes at once, as the playhead left it. */
    fun deactivateHeld(stackId: Int, state: State) {
        if (heldForPlayheadGo.remove(stackId)) deactivateStack(stackId, state)
    }

    /** The stacks [holdUntilPlayheadGo] is keeping on stage. */
    fun heldUntilPlayheadGo(): Set<Int> = heldForPlayheadGo.filter(::isStackActive).toSet()

    /**
     * The show stops, or loses its playhead: the held stacks stop over their release times, since no
     * playhead GO will come to let them go.
     */
    fun stopHeldUntilPlayheadGo(state: State) {
        val held = heldForPlayheadGo.toList()
        heldForPlayheadGo.clear()
        held.filter(::isStackActive).forEach { stopStack(state, it) }
    }

    /**
     * A GO has landed on the playhead's stack [playhead]: what the playhead left goes out over the
     * GO's [fade], on the GO fade's own clock. With no fade it snaps off.
     */
    private fun releaseHeldForPlayheadGo(state: State, playhead: Int, fade: GoFade? = null, scope: CoroutineScope = GlobalScope) {
        heldForPlayheadGo -= playhead
        val held = heldForPlayheadGo.toList()
        heldForPlayheadGo.removeAll(held.toSet())
        for (stackId in held.filter(::isStackActive)) {
            if (fade == null) {
                deactivateStack(stackId, state)
            } else {
                release(state, stackId, fade, scope, pacedBy = playhead)
            }
        }
    }

    /**
     * The fade a GO brought its cue in over, which the stacks the playhead left go out over, their effects on
     * [fxTimes] where its cue has lanes; or a stop's.
     */
    private class GoFade(
        val durationMs: Long,
        val curve: EasingCurve,
        val start: FadeStart,
        val plan: TransitionPlan? = null,
        val fxTimes: TransitionPlan.FxTimes? = null,
    ) {
        fun leaving(effect: FxInstance): TransitionPlan.Slot = fxTimes?.released(effect.target.targetRef) ?: TransitionPlan.Slot(0, durationMs, curve)
    }

    /** [stackId] is deleted: its FX amount and its uuid's resolution go with it. */
    fun forgetStack(stackId: Int) {
        heldForPlayheadGo -= stackId
        fxAmounts.forget(stackId)
        runState.clearReleasedAtEnd(stackId)
        stackIdsByUuid.values.removeIf { it == stackId }
    }

    enum class AdvanceDirection { FORWARD, BACKWARD }

    /** What a GO past the last cue entry does other than stay. */
    private enum class AtEnd { RELEASE, CONTINUE }

    /**
     * What a GO did. [released] when it went past the last cue entry of a stack set to Release
     * (busk-stack plan D3), stopping it: [entryId] and [cueId] are then where it stood. A GO past the
     * last cue entry of a stack set to Continue answers the next stack's GO: [stackId] is that stack.
     */
    data class ActivateResult(
        val stackId: Int,
        val entryId: Int,
        val cueId: Int,
        val cueName: String,
        val fxCount: Int,
        val released: Boolean = false,
    )

    /**
     * GO to entry [entryId] of stack [stackId] (cue model plan P2).
     *
     * 1. Cancel any in-flight crossfade on the stack and the auto-advance timer
     * 2. Take the incoming entry's hold on its cue — on the cue's first hold that spawns its effects
     *    (growing from nothing if crossfading, the outgoing cue's continuing ones adopted) and Layer 4
     *    (at weight 0 if crossfading), its timers, triggers and events ([CueHolds.acquire])
     * 3. Let the outgoing entry's hold go — on the cue's last hold that removes its effects, or sets
     *    them shrinking to nothing, and either drops its Layer 4 or leaves it for the crossfade
     *    ([CueHolds.release])
     * 4. Start the crossfade over whichever side really moved
     * 5. Start the incoming entry's auto-advance timer if configured
     *
     * When both entries name the same cue (D7) nothing on stage moves, and the follow timer is the
     * incoming entry's. [fireEvents] false (GO BACK, a reload) fires no events (D15). [setTempo]
     * false (a reload) sets none of the cue's speed masters, which every other GO sets (S16, D20).
     *
     * [operator] false — a follow, a reload's re-GO — keeps the stack's rank in its band; every other
     * GO is an operator's, and takes the top of it (busk-stack plan D5). On a stopped stack it also
     * snaps the cue on rather than fading it: that GO is a reload's, which must not move the rig.
     * Refused with [CueStackLimitException] when the band is full.
     */
    fun activateEntry(
        state: State,
        stackId: Int,
        entryId: Int,
        scope: CoroutineScope = GlobalScope,
        fireEvents: Boolean = true,
        setTempo: Boolean = true,
        operator: Boolean = true,
        /** True leaves the entry's follow unarmed. */
        withholdFollow: Boolean = false,
    ): ActivateResult = goSpan(stackId) { span, started ->
        land(state, stackId, entryId, scope, fireEvents, setTempo, operator, span, started) {
            readGo(state, stackId, entryId).let { if (withholdFollow) it.withoutFollow() else it }
        }
    }

    /** The `cue.go` transaction around [block], which is handed its span and when it started, before the GO's read. */
    private fun <T> goSpan(stackId: Int, block: (ISpan?, Long) -> T): T {
        val started = System.nanoTime()
        return Tracing.transaction(TraceSampling.OP_CUE_GO, "cue.go") { span ->
            span?.setData("cue.stack_id", stackId)
            span?.setTag(CueDoor.TAG, CueDoor.of(WriteOrigin.current()))
            block(span, started)
        }
    }

    /** The GO onto [entryId] inside [goSpan], [read] first; records `cue.go.duration` once it lands. */
    private fun land(
        state: State,
        stackId: Int,
        entryId: Int,
        scope: CoroutineScope,
        fireEvents: Boolean,
        setTempo: Boolean,
        operator: Boolean,
        span: ISpan?,
        started: Long,
        read: () -> GoRead,
    ): ActivateResult {
        span?.setData("cue.entry_id", entryId)
        val go = read()
        endPlay(stackId)
        return activate(state, stackId, entryId, scope, fireEvents, setTempo, operator, go)
            .also { DeskMetrics.global.cueGo.record((System.nanoTime() - started) / 1_000_000.0) }
    }

    /**
     * What a GO reads of its stack beside the cue: its band, whether it replaces the show, and
     * whether it is the playhead's stack.
     */
    private data class StackGo(val band: StackRanks.Band, val replaces: Boolean, val isPlayhead: Boolean)

    /** Everything a GO onto one entry reads before its light. */
    private class GoRead(
        val cueData: CueApplyData,
        val moveInDark: MoveInDarkService.Go,
        val stack: StackGo,
        val followWithheld: Boolean = false,
        /** The GO puts its scenery in place at once. */
        val snapsScenery: Boolean = false,
    ) {
        fun withoutFollow() = GoRead(cueData.copy(autoAdvance = false), moveInDark, stack, followWithheld = true)

        fun snapped() = GoRead(cueData.copy(fadeDurationMs = null, transition = emptyList()), moveInDark, stack, followWithheld, snapsScenery = true)
    }

    /**
     * [goRead] in a transaction of its own on the show lane ([DbLane.showRead]), which never waits for a
     * write; inside one already open, that one's.
     */
    private fun readGo(state: State, stackId: Int, entryId: Int): GoRead =
        DbLane.showRead { transaction(state.database) { goRead(stackId, entryId) } }

    /** Read and cook a GO onto [entryId] of [stackId] as [activateEntry] would, and drop it all: nothing moves. Call it on a read lane. */
    internal fun rehearseGo(state: State, stackId: Int, entryId: Int) {
        val cue = readGo(state, stackId, entryId).cueData
        buildCombinedCueLayerCook(state, cue.cueId, cue, firedTimedLayerIds = emptySet(), priority = 0)
        runState.runStateFor(state, stackId)
    }

    /** What a GO onto [entryId] of [stackId] reads: the stack, the entry, its cue and the playhead. Must run inside a transaction. */
    private fun goRead(stackId: Int, entryId: Int): GoRead {
        val stack = DaoCueStack.findById(stackId)
            ?: throw IllegalArgumentException("Cue stack not found: $stackId")
        if (stack.type == CueStackType.SEPARATOR.name) {
            throw IllegalArgumentException("Cannot activate a separator")
        }
        // The caller names the stack and the entry (cue model plan P2, P7): its position, its
        // number and its follow are where the GO lands. A marker names no cue and is never gone to.
        val entry = DaoCueStackEntry.findById(entryId)?.takeIf { it.stackId == stackId }
            ?: throw IllegalArgumentException("Entry $entryId is not in stack $stackId")
        val cue = entry.cue
            ?: throw IllegalArgumentException("Entry $entryId is a marker, which cannot be gone to")
        // The one builder — see `buildCueApplyData`.
        val settings = stack.moveInDarkSettings
        val active = settings.on || anyCueMovesOnItsOwn(runState.orderedCueEntries(stackId).map { it.cueId })
        return GoRead(
            buildCueGoData(cue, entry),
            MoveInDarkService.Go(settings, cue.moveInDarkSettings, active),
            StackGo(StackRanks.bandOf(stack.inRunningOrder), stack.replacesShow, stack.project.activeStackId == stackId),
        )
    }

    /** A GO that landed, as [onGoLanded] hears it. */
    data class LandedGo(val stackId: Int, val entryId: Int, val inRunningOrder: Boolean, val fireEvents: Boolean)

    /**
     * Told of every GO once it has landed: the show-time recorder. It must not block; whatever it
     * throws is logged, and the GO's result stands.
     */
    @Volatile var onGoLanded: ((LandedGo) -> Unit)? = null

    /**
     * *After the last cue: Continue*: crosses the show's playhead from the stack named into the next
     * stack in the running order, firing its first cue, and answers that GO; null when it moved nothing.
     * A GO that stack refuses moves nothing and is thrown. The show sets it.
     */
    @Volatile var continueToNextStack: ((Int) -> ActivateResult?)? = null

    private companion object {
        /** How long a transition tried out holds on the cue it goes from. */
        const val PLAY_HOLD_MS = 500L
    }

    /** One [playTransition] whose GO to its cue is still to come. */
    private class Play {
        @Volatile var job: Job? = null
    }

    private val plays = ConcurrentHashMap<Int, Play>()

    /**
     * Try out going to [entryId] on stage: [stackId] snaps to [fromEntryId], or stops where that is null, holds
     * there for [PLAY_HOLD_MS], then goes to [entryId] on its lanes. Neither GO fires events or starts a follow.
     *
     * Another press on the stack starts it again. Any GO or stop of the stack ends it, as does a show starting or
     * the entry going, and what is on stage then stays.
     */
    fun playTransition(state: State, stackId: Int, entryId: Int, fromEntryId: Int?, scope: CoroutineScope = GlobalScope) {
        val play = Play()
        plays.put(stackId, play)?.job?.cancel()
        try {
            if (fromEntryId != null) {
                playGo(state, stackId, fromEntryId, scope, { plays[stackId] === play }) { it.snapped() }
            } else if (isStackActive(stackId) || crossfades.isReleasing(stackId)) {
                val started = DbLane.showRead { transaction(state.database) { isShowStarted(stackId) } }
                if (!started && plays[stackId] === play) takeOff(stackId, state, snapsScenery = true)
            }
        } catch (e: Exception) {
            plays.remove(stackId, play)
            throw e
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(PLAY_HOLD_MS)
            try {
                playGo(state, stackId, entryId, scope, { plays.remove(stackId, play) }) { it }
            } catch (e: Exception) {
                logger.warn("stack {}: its transition was not played — {}", stackId, e.message)
            } finally {
                plays.remove(stackId, play)
            }
        }
        play.job = job
        if (plays[stackId] === play) job.start() else job.cancel()
    }

    /** One of a play's two GOs, which lands only where [claims] still says so once it is read and no show has started. */
    private fun playGo(state: State, stackId: Int, entryId: Int, scope: CoroutineScope, claims: () -> Boolean, change: (GoRead) -> GoRead) =
        goSpan(stackId) { span, _ ->
            span?.setData("cue.entry_id", entryId)
            val read = DbLane.showRead { transaction(state.database) {
                if (isShowStarted(stackId)) null else goRead(stackId, entryId)
            } }
            if (read == null || !claims()) return@goSpan
            activate(state, stackId, entryId, scope, fireEvents = false, setTempo = true, operator = true, change(read.withoutFollow()))
        }

    /** Whether [stackId]'s show has a playhead. Must run inside a transaction. */
    private fun isShowStarted(stackId: Int): Boolean = DaoCueStack.findById(stackId)?.project?.activeStackId != null

    private fun endPlay(stackId: Int) {
        plays.remove(stackId)?.job?.cancel()
    }

    /** The show is closing: no play goes on to its cue. */
    fun endPlays() = plays.keys.toList().forEach(::endPlay)

    private fun activate(
        state: State,
        stackId: Int,
        entryId: Int,
        scope: CoroutineScope,
        fireEvents: Boolean,
        setTempo: Boolean,
        operator: Boolean,
        read: GoRead,
    ): ActivateResult {
        val stackGo = read.stack

        // Its place first, so a full band refuses the GO before anything moves.
        val moved = synchronized(rankLock) {
            (if (operator) holds.ranks.takeTop(stackId, stackGo.band) else holds.ranks.keep(stackId, stackGo.band))
                .also { starting += stackId }
        }
        val (result, goFade) = try {
            activatePlaced(state, stackId, entryId, scope, fireEvents, setTempo, operator, read, moved)
        } catch (e: Exception) {
            // A GO that failed before the stack was live leaves it nowhere.
            if (!activeStacks.containsKey(stackId) && !crossfades.isReleasing(stackId)) applyRankChanges(holds.ranks.remove(stackId))
            throw e
        } finally {
            synchronized(rankLock) { starting -= stackId }
        }
        // After the incoming cue is on, so a stack the playhead left never goes before it.
        if (operator) {
            if (stackGo.isPlayhead) releaseHeldForPlayheadGo(state, stackId, goFade, scope) else heldForPlayheadGo -= stackId
        }
        if (!result.released) {
            onGoLanded?.let { listener ->
                try {
                    listener(LandedGo(stackId, entryId, stackGo.band == StackRanks.Band.SHOW, fireEvents))
                } catch (e: Exception) {
                    logger.warn("A GO's listener failed; the GO stands", e)
                }
            }
        }
        return result
    }

    private fun activatePlaced(
        state: State,
        stackId: Int,
        entryId: Int,
        scope: CoroutineScope,
        fireEvents: Boolean,
        setTempo: Boolean,
        operator: Boolean,
        read: GoRead,
        moved: Map<Int, StackRanks.Place>,
    ): Pair<ActivateResult, GoFade?> {
        val cueData = read.cueData
        val moveInDarkGo = read.moveInDark
        val stackGo = read.stack
        // A stopped stack's release runs on beside this GO's fade, its cues going on down from where
        // they stand (D2). A live stack's crossfade is what a GO with a fade starts from ([CueCrossfadeDriver.interrupt]);
        // a snap or a re-fire cancels it, the driver dropping the abandoned outgoing cue's Layer 4 rows
        // unless a hold has it again.
        val existingState = activeStacks[stackId]
        if (existingState == null) crossfades.detachRelease(stackId)
        existingState?.autoAdvanceJob?.cancel()

        val fadeDurationMs = cueData.fadeDurationMs ?: 0L
        // A GO onto the entry the stack is already on is a deliberate re-fire (the activate route's
        // word). Its outgoing and incoming holds are the same key, so the order below would restamp
        // the hold and then release it — taking the cue off while the stack reports it live. So the
        // re-fire lets its hold go first and takes it again, snapping: the cue re-fires when this
        // was its only hold, and only restamps while another stack or a press still holds it.
        val refire = existingState?.activeEntryId == entryId
        // Layer 4 rows and effects alike: the effects' envelopes ramp over the same time and curve.
        // A first GO fades too (D1): with nothing going out, the incoming cue fades in from what is on
        // stage. A reload's re-GO, the one GO on a stopped stack that is not an operator's, snaps.
        // A snap cue fades too when a lane gives any of it time.
        val takesTime = fadeDurationMs > 0 || TransitionPlan.takesTime(cueData.transition)
        val useCrossfade = takesTime && !refire && (existingState != null || operator)
        val fxTimes = if (!useCrossfade || !TransitionPlan.plays(cueData.transition)) null else {
            TransitionPlan.FxTimes(cueData.transition, fadeDurationMs, cueData.fadeCurve, TransitionPlan.Rig.of(state.show.fixtures))
        }

        val interrupts = useCrossfade && existingState != null && crossfades.isCrossing(stackId)
        val cancelledInto = if (interrupts) null else crossfades.cancel(stackId, holds::isHeld, returning = cueData.cueId, keepReleases = true)
        // Then every stack the GO moved, this one's live entry among them, composes at its new place.
        applyRankChanges(moved)
        val goesOnto = existingState?.activeCueId == cueData.cueId
        val liveIsShared = existingState?.let { live ->
            holds.holdsOf(live.activeCueId).any { it != CueHold.Stack(stackId, live.activeEntryId) }
        } ?: false
        val movedHeads = if (interrupts) moveInDark?.handingOver(stackId).orEmpty() else emptySet()
        val cut = if (!interrupts) null else synchronized(rankLock) {
            crossfades.interrupt(stackId, existingState.activeCueId, liveIsShared, liveReturns = goesOnto, holds::isHeld, movedHeads)
        }
        // What the stack is still taking down, a live stack's detached releases included: the incoming
        // cue takes its shared FX from them, and fades up from where it stands if it is one of them.
        val releasingCueIds = crossfades.fadingCuesOf(stackId)
        if (refire) {
            holds.release(state, existingState.activeCueId, CueHold.Stack(stackId, entryId), CueHolds.Departure.SNAP)
        }

        // The cue this GO takes off, when it does: its last hold is this stack's live entry. Its
        // continuing effects are the incoming cue's to adopt (effects plan P4) — handed over before
        // it is released, since the incoming hold is taken first.
        val leavingCueId = existingState?.takeIf { !refire && it.activeCueId != cueData.cueId }
            ?.takeIf { holds.holdsOf(it.activeCueId) == listOf(CueHold.Stack(stackId, it.activeEntryId)) }
            ?.activeCueId

        // Move in dark's contributor goes above the incoming cue before it arrives.
        val goPriority = stackPriority(holds.ranks.placeOf(stackId), cueData.sortOrder)
        moveInDark?.beforeGo(stackId, entryId, cueData.cueId, goPriority, moveInDarkGo)
        // The incoming entry's hold first, then the outgoing's: a GO between two entries of one cue
        // then never lets it go, and nothing on stage moves.
        val incoming = try {
            holds.acquire(
                state, cueData, CueHold.Stack(stackId, entryId), goPriority,
                arrival = if (useCrossfade) CueHolds.Arrival.FADE_IN else CueHolds.Arrival.SNAP,
                scope = scope, fireEvents = fireEvents, stackTag = stackId,
                fadeMs = fadeDurationMs, curve = cueData.fadeCurve, adoptFrom = leavingCueId, adoptLeavingFrom = releasingCueIds,
                replaces = stackGo.replaces, fxTimes = fxTimes,
            )
        } catch (e: Exception) {
            if (cut != null) {
                // The hold goes last, so the stack's lights are never without either.
                putBackAtFull(existingState!!.activeCueId, cut)
                crossfades.cancel(stackId, holds::isHeld, keepReleases = true)
            }
            settleIfHeld(cancelledInto)
            throw e
        }
        if (cancelledInto != null) fxEngine.settleFx(incoming.adopted.map { it.instance })
        val start = incoming.start
        // Tempo is state the cue re-asserts on every GO into it, held elsewhere or not (D20).
        if (setTempo) fxEngine.speedMasters.setCueTempos(cueData.cueLabel, cueData.goSpeedMasters)
        val outgoing = existingState?.takeIf { !refire }?.let {
            holds.release(
                state, it.activeCueId, CueHold.Stack(stackId, it.activeEntryId),
                if (useCrossfade) CueHolds.Departure.FADE_OUT else CueHolds.Departure.SNAP,
                fadeMs = fadeDurationMs, curve = cueData.fadeCurve, start = start, fxTimes = fxTimes,
            )
        }
        // A press took the outgoing cue between the two holds, so it stays on: what the incoming cue
        // took over goes back to it, and the incoming cue runs its own.
        if (outgoing != null && !outgoing.last) holds.giveBack(state, incoming.adopted, respawnFor = cueData.cueId)
        settleIfHeld(cancelledInto)
        // What a cut fade was still moving goes on over this GO's time, or its FX lanes', from where it stands.
        val goesOn = cut != null && goesOnto && !liveIsShared
        val leavingFx = HashSet<Int>()
        val arrivingFx = incoming.arrivingFx.toMutableList()
        val leavingRefs = (incoming.leavingFx + outgoing?.leavingFx.orEmpty()).toMutableList()
        val fromNothing = incoming.fromNothing.toMutableList()
        val wholeFade = TransitionPlan.Slot(0, fadeDurationMs, cueData.fadeCurve)
        fun goOn(effects: List<FxInstance>) {
            val (growing, full) = effects.partition { it.envelope.at(start.wallMs) < 1.0 }
            fxEngine.settleFx(full)
            growing.mapTo(arrivingFx) { it.target.targetRef }
            growing.filterNotTo(fromNothing) { it.isSeen(start.wallMs) }
            fxEngine.fadeInFx(growing, start.wallMs) { fxTimes?.arriving(it.target.targetRef) ?: wholeFade }
        }
        if (cut != null && outgoing != null) {
            val liveCueId = existingState.activeCueId
            for (cueId in cut.leavingFx) {
                if (holds.isHeld(cueId)) continue
                val going = fxEngine.leavingCueFx(cueId)
                going.filter { it.isSeen(start.wallMs) }.mapTo(leavingRefs) { it.target.targetRef }
                val left = fxEngine.fadeOutFx(going, start.wallMs) { fxTimes?.leaving(it.target.targetRef) ?: wholeFade }
                if (left > 0) leavingFx += cueId
            }
            when {
                goesOn -> goOn(fxEngine.cueFx(liveCueId))
                goesOnto -> {}
                outgoing.last -> {
                    // Only rows published since the cut are left: the hold has the rest.
                    if (outgoing.fadingRows) fxEngine.cueLayer.removeAssignments(liveCueId)
                    if (outgoing.fadingFx > 0) leavingFx += liveCueId
                    goOn(incoming.adopted.map { it.instance })
                }
                !liveIsShared -> putBackAtFull(liveCueId, cut)
            }
        }
        // Only the side that really moved fades: an incoming cue already held elsewhere is at full,
        // an outgoing cue still held elsewhere stays at full. Either side's rows or effects make it a
        // fade, so an effect-only cue fades too (and a cancel can find what it was fading).
        val incomingFades = goesOn || (useCrossfade && incoming.first && (incoming.hasRows || incoming.fadingFx > 0))
        val outgoingCueId = if (cut != null) {
            cut.holdId
        } else {
            existingState?.activeCueId?.takeIf { useCrossfade && outgoing != null && (outgoing.fadingRows || outgoing.fadingFx > 0) }
        }
        val outgoingFades = outgoingCueId != null || leavingFx.isNotEmpty()
        val releasing = if (useCrossfade && operator && stackGo.isPlayhead) heldUntilPlayheadGo() - stackId else emptySet()
        // An effect a lane lands or takes off at once fades nothing, but it is what the length is of.
        val fxMove = useCrossfade && (arrivingFx.isNotEmpty() || leavingRefs.isNotEmpty())
        val plan = if (!incomingFades && !outgoingFades && releasing.isEmpty() && !fxMove) null else {
            transitionPlan(state, stackId, entryId, cueData, outgoingCueId, arrives = incomingFades, releasing, arrivingFx, leavingRefs)
        }
        val runsForMs = plan?.lengthMs ?: fadeDurationMs
        if (useCrossfade) fxEngine.markArriving(fromNothing, start.wallMs + runsForMs)

        // Update active state. The GO consumed any armed standby — the next one is positional again
        // until an operator arms another.
        activeStacks[stackId] = ActiveStackState(
            stackId = stackId,
            activeEntryId = entryId,
            activeCueId = cueData.cueId,
            fadeDurationMs = cueData.fadeDurationMs,
            transitionDurationMs = plan?.lengthMs ?: cueData.fadeDurationMs,
            autoAdvance = cueData.autoAdvance,
            autoAdvanceDelayMs = cueData.autoAdvanceDelayMs,
            // Only a real fade has elapsed time to report. On the snap path the cue is already at
            // full level, and a non-null start would have every client animate a fade that never happened.
            fadeStartedAtMs = if (incomingFades || outgoingFades) start.wallMs else null,
            followWithheld = read.followWithheld,
        )
        // A reload's re-GO is not a start.
        if (existingState == null && operator) state.showOn.stackStarted()
        runState.consumeStandby(stackId)
        runState.clearReleasedAtEnd(stackId)
        moveInDark?.afterGo(stackId, entryId, cueData.cueId, if (incomingFades || outgoingFades) runsForMs else 0L, cueData.cueLabel)

        if (incomingFades || outgoingFades) {
            crossfades.start(
                stackId = stackId,
                outgoingCueId = outgoingCueId,
                incomingCueId = cueData.cueId.takeIf { incomingFades },
                incomingFrom = incoming.incomingFrom,
                durationMs = runsForMs,
                easingCurve = cueData.fadeCurve,
                scope = scope,
                leavingFx = leavingFx,
                plan = plan,
                startedAtMs = start.crossfadeMs,
            )
        }

        // The incoming entry's follow, even when it names the cue that was already live (D7).
        if (cueData.autoAdvance && cueData.autoAdvanceDelayMs != null) {
            scheduleAutoAdvance(state, stackId, cueData.autoAdvanceDelayMs, scope)
        }

        // The cue is on stage: its rows and its crossfade. What follows tells others of it, from the follow-on queue.
        val followed = PressClock.cueApplied()
        // Every activation path lands here — REST, the MIDI surface and the auto-advance timer —
        // so this is the one place that has to tell the other sessions.
        runState.publishRunState(state, stackId, transition = true)
        // And the scenery: the stack's set and its entries down to this one, tracked from the top
        // of the list, with this cue's own changes moving on their clocks (stage-view plan session 8).
        state.followOn.submit("scenery of a GO on stack $stackId") {
            state.sceneryService.onEntryLive(stackId, entryId, cueData.cueId, read.snapsScenery)
        }
        followed?.let { state.followOn.submit("the end of a GO on stack $stackId", it) }

        return ActivateResult(
            stackId = stackId,
            entryId = entryId,
            cueId = cueData.cueId,
            cueName = cueData.cueName,
            fxCount = incoming.fxCount,
        ) to GoFade(runsForMs, cueData.fadeCurve, start, plan, fxTimes).takeIf { useCrossfade }
    }

    /**
     * The lanes [stackId]'s GO onto [entryId]'s [cue], whose rows are published, plays against [outgoingCueId]'s, null where it has none.
     * [arrives] is false when the cue was already up. [releasing] are the stacks the GO is about to let go of ([releaseHeldForPlayheadGo]).
     */
    private fun transitionPlan(
        state: State,
        stackId: Int,
        entryId: Int,
        cue: CueApplyData,
        outgoingCueId: Int?,
        arrives: Boolean,
        releasing: Set<Int>,
        arrivingFx: List<FxTargetRef>,
        leavingFx: List<FxTargetRef>,
    ): TransitionPlan? {
        if (!TransitionPlan.plays(cue.transition)) return null
        val cueLayer = fxEngine.cueLayer
        val releasedCueIds = releasing.flatMapTo(HashSet()) { stackId ->
            val live = activeStacks[stackId]?.activeCueId?.takeIf { id -> holds.holdsOf(id).all { it is CueHold.Stack && it.stackId == stackId } }
            crossfades.fadingCuesOf(stackId) + listOfNotNull(live)
        }
        return TransitionPlan.compile(
            cue.transition, cue.fadeDurationMs ?: 0L, cue.fadeCurve,
            TransitionPlan.Change(
                outgoing = outgoingCueId?.let(cueLayer::assignmentsOf).orEmpty(),
                incoming = cueLayer.assignmentsOf(cue.cueId),
                beside = cueLayer.rowsBeside(setOfNotNull(cue.cueId, outgoingCueId)),
                released = releasedCueIds.flatMap { id ->
                    val stands = cueLayer.fadeWeightOf(id)
                    cueLayer.assignmentsOf(id).map { it.copy(fadeWeight = it.fadeWeight * stands) }
                },
                arrives = arrives,
                arrivingFx = arrivingFx,
                leavingFx = leavingFx,
                releasedFx = releasedCueIds.flatMap { fxEngine.cueFx(it) + fxEngine.leavingCueFx(it) }.map { it.target.targetRef },
                landed = moveInDark?.landedBy(stackId, entryId, cue.cueId).orEmpty(),
            ),
            TransitionPlan.Rig.of(state.show.fixtures),
            cue.transitionSeed,
        )
    }

    /**
     * Advance to the next or previous entry in a stack.
     *
     * FORWARD fires whatever [CueRunStateTracker.effectiveNext] names — the armed standby when
     * there is one, else the positional next. That's the point of the standby living here: a client
     * no longer has to choose between `advance` and `go-to` depending on what it thinks is armed,
     * and the MIDI surface's GO fires the same entry the tablet has on deck.
     *
     * Only cue entries are candidates — markers are skipped. Respects the stack's loop setting. If
     * at the end and not looping, stays on the current entry, or — FORWARD on a stack set to Release
     * (busk-stack plan D3) — stops it as [stopStack] does, answering [ActivateResult.released], or —
     * FORWARD on the playhead's stack set to Continue — crosses into the next stack in the running order
     * ([continueToNextStack]), answering that stack's GO. BACKWARD fires no events (D15).
     *
     * @return The result of activating the next entry, or null if the stack has no cue entries
     */
    fun advanceStack(
        state: State,
        stackId: Int,
        direction: AdvanceDirection,
        scope: CoroutineScope = GlobalScope,
        /** False for a follow, which keeps the stack's rank ([activateEntry]). */
        operator: Boolean = true,
    ): ActivateResult? {
        val currentState = activeStacks[stackId]
            ?: throw IllegalStateException("Stack $stackId is not active")

        var continuing: Step? = null
        val result = goSpan(stackId) { span, started ->
            val step = readStep(state, stackId, currentState, direction) ?: return@goSpan null
            if (step.end == AtEnd.CONTINUE) {
                continuing = step
                return@goSpan null
            }
            advanceTo(state, stackId, currentState, step, direction, scope, operator, span, started)
        }
        val step = continuing ?: return result
        continueToNextStack?.invoke(stackId)?.let { return it }
        return stay(state, stackId, currentState, step, operator && direction == AdvanceDirection.FORWARD && step.isPlayhead)
    }

    /** What is next on [stackId] after [currentState], and the GO onto it, read in one transaction so they agree; null when it has no cue entries. */
    private fun readStep(state: State, stackId: Int, currentState: ActiveStackState, direction: AdvanceDirection): Step? =
        DbLane.showRead { transaction(state.database) {
            val stack = DaoCueStack.findById(stackId)
                ?: throw IllegalArgumentException("Cue stack not found: $stackId")

            val ordered = runState.orderedCueEntries(stackId)
            if (ordered.isEmpty()) return@transaction null

            // FORWARD is the shared "next" rule — armed standby, else positional — so a GO
            // fires exactly the entry every session has on deck. At a boundary of a non-looping
            // stack, stay on the current entry, or release a stack set to.
            val found = when (direction) {
                AdvanceDirection.FORWARD -> runState.nextFrom(
                    activeEntryId = currentState.activeEntryId,
                    stackId = stackId,
                    ordered = ordered,
                    loop = stack.loop,
                    detachedAt = currentState.detachedAt,
                )
                AdvanceDirection.BACKWARD -> runState.positional(
                    ordered, currentState.activeEntryId, direction, stack.loop,
                    runState.detachedIndex(stackId, currentState.detachedAt),
                )
            }
            val isPlayhead = stack.project.activeStackId == stackId
            val pastEnd = found == null && direction == AdvanceDirection.FORWARD
            val end = when {
                pastEnd && stack.releaseAtEnd -> AtEnd.RELEASE
                pastEnd && stack.continueAtEnd && stack.inRunningOrder && isPlayhead -> AtEnd.CONTINUE
                else -> null
            }
            val next = found ?: CueEntryRef(currentState.activeEntryId, currentState.activeCueId)
            val lands = end == null && next.entryId != currentState.activeEntryId
            Step(
                target = found,
                end = end,
                isPlayhead = isPlayhead,
                go = if (lands) goRead(stackId, next.entryId) else null,
                cueName = if (lands) null else DaoCue.findById(if (end == AtEnd.RELEASE) currentState.activeCueId else next.cueId)?.name,
            )
        } }

    /** [advanceStack] once [step] is read, inside its `cue.go` span: release, stay, or land. */
    private fun advanceTo(
        state: State,
        stackId: Int,
        currentState: ActiveStackState,
        step: Step,
        direction: AdvanceDirection,
        scope: CoroutineScope,
        operator: Boolean,
        span: ISpan?,
        started: Long,
    ): ActivateResult {
        val (target, end, isPlayhead) = step
        endPlay(stackId)
        // A GO that lands no new cue on the playhead's stack is still the playhead's GO.
        val playheadGo = operator && direction == AdvanceDirection.FORWARD && isPlayhead

        if (end == AtEnd.RELEASE) {
            stop(state, stackId, scope, atEnd = true)
            if (playheadGo) releaseHeldForPlayheadGo(state, stackId)
            return ActivateResult(
                stackId = stackId,
                entryId = currentState.activeEntryId,
                cueId = currentState.activeCueId,
                cueName = step.cueName ?: "Unknown",
                fxCount = 0,
                released = true,
            )
        }
        val go = step.go ?: return stay(state, stackId, currentState, step, playheadGo)
        val entryId = checkNotNull(target).entryId
        return land(
            state, stackId, entryId, scope,
            fireEvents = direction == AdvanceDirection.FORWARD, setTempo = true, operator = operator, span, started,
        ) { go }
    }

    /** An advance that stays on the live entry: at the end of a stack, or a Continue no next stack took. */
    private fun stay(state: State, stackId: Int, currentState: ActiveStackState, step: Step, playheadGo: Boolean): ActivateResult {
        val next = step.target ?: CueEntryRef(currentState.activeEntryId, currentState.activeCueId)
        if (playheadGo) releaseHeldForPlayheadGo(state, stackId)
        return ActivateResult(
            stackId = stackId,
            entryId = next.entryId,
            cueId = next.cueId,
            cueName = step.cueName ?: "Unknown",
            fxCount = 0,
        )
    }

    /** What [advanceStack] reads: where it goes, and what a GO there reads ([go]) or the name it answers with ([cueName]). */
    private data class Step(val target: CueEntryRef?, val end: AtEnd?, val isPlayhead: Boolean, val go: GoRead?, val cueName: String?)

    /**
     * Go to a specific entry within a stack (arbitrary jump).
     *
     * Throws IllegalArgumentException (HTTP 400 at the route) when the entry is not in [stackId], or
     * is a marker.
     */
    fun goToEntry(
        state: State,
        stackId: Int,
        entryId: Int,
        scope: CoroutineScope = GlobalScope,
    ): ActivateResult = activateEntry(state, stackId, entryId, scope)

    /**
     * Press GO: fire whatever [stackId] has on deck, starting the stack if it is stopped.
     *
     * The whole of GO's meaning, in one place. Both halves already honour the armed standby, so
     * what this adds is the branch between them — and that branch is the thing every surface has
     * to agree on: a MIDI GO button, a tablet, and the AI's `go_cue_stack` all press the same
     * button, and a second copy of "active ? advance : activate" is a show where they disagree.
     *
     * @return null only when the stack holds no cue entries — at the end of a non-looping stack
     *   [advanceStack] stays on the live entry and returns it, releases a stack set to Release, or, on
     *   the playhead's stack set to Continue, answers the next stack's GO, whose [ActivateResult.stackId]
     *   is that stack.
     * @throws IllegalArgumentException if a stopped stack has no cue entries to start at.
     * @throws GoTooSoonException inside [goCooldown]'s window of the stack's last GO.
     */
    fun go(state: State, stackId: Int, scope: CoroutineScope = GlobalScope): ActivateResult? =
        goCooldown.press(stackId, { it?.stackId }) {
            if (isStackActive(stackId)) {
                advanceStack(state, stackId, AdvanceDirection.FORWARD, scope)
            } else {
                activateAtFirstCue(state, stackId, scope)
            }
        }

    /**
     * Start a stack: fire the armed standby if an operator has one on deck, else the stack's
     * first cue entry.
     *
     * The standby check is what makes the first GO of a show behave like every later one —
     * arming Q5 pre-show and pressing GO fires Q5, not Q1. Callers no longer have to pass the
     * armed entry back in for that to work.
     *
     * Throws [IllegalArgumentException] if the stack has no cue entries.
     */
    fun activateAtFirstCue(state: State, stackId: Int, scope: CoroutineScope = GlobalScope): ActivateResult = goSpan(stackId) { span, started ->
        val (startEntryId, read) = DbLane.showRead { transaction(state.database) {
            val ordered = runState.orderedCueEntries(stackId)
            val armed = runState.getStandbyEntryId(stackId)
            val start = (if (armed != null && ordered.any { it.entryId == armed }) armed else ordered.firstOrNull()?.entryId)
                ?: return@transaction null
            start to goRead(stackId, start)
        } } ?: throw IllegalArgumentException("Cue stack has no standard cues")

        land(state, stackId, startEntryId, scope, fireEvents = true, setTempo = true, operator = true, span, started) { read }
    }

    /**
     * Deactivate a stack at once — let its live entry's hold go and clean up state. The cue comes off
     * only if no other hold keeps it live (D3). A release in flight is cut short. The stop an operator
     * makes is [stopStack]; this is a delete's, an undo's, and a playhead GO's with no fade.
     *
     * @return Number of effects removed
     */
    fun deactivateStack(stackId: Int, appState: State): Int {
        endPlay(stackId)
        return takeOff(stackId, appState)
    }

    private fun takeOff(stackId: Int, appState: State, snapsScenery: Boolean = false): Int {
        val stackState = activeStacks.remove(stackId)
        stackState?.autoAdvanceJob?.cancel()
        // Cancelling also drops the mid-flight crossfade's outgoing assignments, if no hold has them.
        val cancelledInto = crossfades.cancel(stackId, holds::isHeld)

        val removed = stackState?.let {
            holds.release(appState, it.activeCueId, CueHold.Stack(stackId, it.activeEntryId), CueHolds.Departure.SNAP).fxRemoved
        } ?: 0
        settleIfHeld(cancelledInto)
        applyRankChanges(holds.ranks.remove(stackId))
        return removed + afterStop(appState, stackId, snapsScenery)
    }

    /**
     * Stop [stackId] as an operator does (busk-stack plan D6): it reads stopped at once, and the cues
     * it had on stage — its live cue and, mid-crossfade, the cue or [StageHold] that fade was taking out —
     * fade from the weight they stood at to 0 over its release time, their effects with them, or stay at full
     * where another hold keeps them. A stack already stopped and still releasing is left to finish. A release time of 0 is
     * [deactivateStack]'s snap.
     *
     * @return Number of effects removed
     */
    fun stopStack(state: State, stackId: Int, scope: CoroutineScope = GlobalScope): Int = stop(state, stackId, scope, atEnd = false)

    /**
     * [stopStack] where [stackId] is running, else only the end of a [playTransition] still to bring it on. Answers
     * whether it was running.
     */
    fun stopIfRunning(state: State, stackId: Int): Boolean {
        endPlay(stackId)
        return isStackActive(stackId).also { running -> if (running) stopStack(state, stackId) }
    }

    private fun stop(state: State, stackId: Int, scope: CoroutineScope, atEnd: Boolean): Int {
        endPlay(stackId)
        if (!activeStacks.containsKey(stackId)) {
            return if (crossfades.isReleasing(stackId)) 0 else deactivateStack(stackId, state)
        }
        val releaseMs = DbLane.showRead { transaction(state.database) { DaoCueStack.findById(stackId)?.releaseTime?.toMillis() } } ?: 0L
        if (atEnd) runState.markReleasedAtEnd(stackId)
        return release(state, stackId, GoFade(releaseMs, EasingCurve.LINEAR, crossfades.startNow()), scope)
    }

    /**
     * Take live stack [stackId] off over [fade]: [stopStack]'s release, at the stop's
     * time, or at a GO's when the playhead's GO lets the stack go ([releaseHeldForPlayheadGo]), paced by
     * that GO's fade on [pacedBy], on its lanes where the GO has them. A time of 0 is
     * [deactivateStack]'s snap.
     */
    private fun release(state: State, stackId: Int, fade: GoFade, scope: CoroutineScope, pacedBy: Int? = null): Int {
        endPlay(stackId)
        if (fade.durationMs <= 0) return takeOff(stackId, state)
        val stackState = activeStacks.remove(stackId) ?: return 0
        // A follow releasing the stack runs in this job, past its last suspension: cancelling it is harmless.
        stackState.autoAdvanceJob?.cancel()
        val inFlight = crossfades.detach(stackId)
        val cueLayer = fxEngine.cueLayer

        val fromWeights = HashMap<Int, Double>()
        val liveCueId = stackState.activeCueId
        val liveFrom = cueLayer.fadeWeightOf(liveCueId)
        val released = holds.release(
            state, liveCueId, CueHold.Stack(stackId, stackState.activeEntryId), CueHolds.Departure.RELEASE,
            fadeMs = fade.durationMs, curve = fade.curve, start = fade.start, fxTimes = fade.fxTimes,
        )
        // An effects-only cue is held in the release too, though it has no rows to ramp: its effects
        // shrink over the same time, and the stack must keep its rank until they have.
        if (released.last) {
            if (released.fadingRows || released.fadingFx > 0) fromWeights[liveCueId] = liveFrom
        } else {
            pinAtFull(liveCueId)
        }
        // What the GO fade was taking out keeps going out from where it stands, its leaving FX re-ramped
        // to the release time so rows and FX go together; a hold that has it again keeps it at full.
        inFlight?.outgoingCueId?.let { cueId ->
            when {
                holds.isHeld(cueId) -> pinAtFull(cueId)
                cueLayer.hasAssignments(cueId) || fxEngine.leavingCueFx(cueId).isNotEmpty() ->
                    fromWeights[cueId] = cueLayer.fadeWeightOf(cueId)
            }
            if (!holds.isHeld(cueId)) {
                fxEngine.fadeOutFx(fxEngine.leavingCueFx(cueId), fade.start.wallMs, fade::leaving)
            }
        }
        for (cueId in inFlight?.leavingFx.orEmpty()) {
            if (!holds.isHeld(cueId) && fxEngine.fadeOutFx(fxEngine.leavingCueFx(cueId), fade.start.wallMs, fade::leaving) > 0) fromWeights[cueId] = 1.0
        }
        // The stack keeps its rank while its release fades, and gives it up when the release ends.
        // A release a GO detached may still be running: its end gives the rank up ([CueCrossfadeDriver.onReleaseEnded]).
        if (fromWeights.isNotEmpty()) {
            crossfades.startRelease(stackId, fromWeights, fade.durationMs, fade.curve, scope, pacedBy, fade.plan, fade.start.crossfadeMs)
        } else if (!crossfades.isReleasing(stackId)) {
            applyRankChanges(holds.ranks.remove(stackId))
        }
        return released.fxRemoved + afterStop(state, stackId)
    }

    /**
     * [stackId] has joined the running order ([inRunningOrder]) or left it: while it runs or releases
     * it takes the top of its new band (busk-stack plan P3). A full band leaves it where it is, logged.
     */
    fun onBandChanged(stackId: Int, inRunningOrder: Boolean) {
        val place = holds.ranks.placeOf(stackId) ?: return
        val band = StackRanks.bandOf(inRunningOrder)
        if (place.band == band) return
        try {
            applyRankChanges(holds.ranks.takeTop(stackId, band))
        } catch (e: CueStackLimitException) {
            logger.warn("stack {}: {}", stackId, e.message)
        }
    }

    /**
     * The stacks in [moved] compose at their new places (busk-stack plan P3): their holds, then what a
     * crossfade or a release of theirs still has fading — rows and leaving effects alike, at the same
     * entry position in the new rank — so a fading cue never lands in a rank another stack now holds;
     * then Move in dark's contributors.
     */
    internal fun applyRankChanges(changed: Map<Int, StackRanks.Place>) {
        if (changed.isEmpty()) return
        synchronized(rankLock) { restampAtPlaces(changed.keys) }
    }

    /** [applyRankChanges]'s body, at each stack's place now, under [rankLock]. A stack with none has gone. */
    private fun restampAtPlaces(stackIds: Set<Int>) {
        val moved = stackIds.mapNotNull { id -> holds.ranks.placeOf(id)?.let { id to it } }.toMap()
        if (moved.isEmpty()) return
        holds.restampStacks(moved)
        val fading = HashMap<Int, Int>()
        for ((stackId, place) in moved) {
            for (cueId in crossfades.fadingCuesOf(stackId)) {
                if (holds.isHeld(cueId)) continue
                val priority = fxEngine.cueLayer.publishedPriorityOf(cueId)
                    ?: fxEngine.leavingCueFx(cueId).firstOrNull()?.priority
                    ?: continue
                fading[cueId] = rebasedPriority(priority, place)
            }
        }
        fxEngine.repriorityCues(fading)
        moveInDark?.onStacksMoved(moved)
    }

    /** [cueId], whose rows [cut] took into a stage hold, is on after all: they and its effects are at full. */
    private fun putBackAtFull(cueId: Int, cut: CueCrossfadeDriver.Interrupted) {
        if (!holds.isHeld(cueId)) return
        if (cut.liveRows.isNotEmpty()) fxEngine.cueLayer.setAssignments(cueId, cut.liveRows, stompSuppression = cut.liveStomp)
        holds.restamp(cueId)
        fxEngine.settleFx(fxEngine.cueFx(cueId))
    }

    /** Put [cueId]'s effects at full where a hold still has it, once the fade that was bringing it in is cancelled. */
    private fun settleIfHeld(cueId: Int?) {
        if (cueId != null && holds.isHeld(cueId)) fxEngine.settleFx(fxEngine.cueFx(cueId))
    }

    private fun pinAtFull(cueId: Int) {
        fxEngine.cueLayer.updateFadeWeights(mapOf(cueId to 1.0))
        fxEngine.settleFx(fxEngine.cueFx(cueId))
    }

    /** What every stop does once the stack's own cues are let go: its cue-less FX, standby, scenery and the arm. */
    private fun afterStop(appState: State, stackId: Int, snapsScenery: Boolean = false): Int {
        val removed = fxEngine.removeFxForCueStack(stackId)
        moveInDark?.onStackStopped(stackId)
        // A stopped stack has nothing on deck: the standby went with it. Published after the
        // teardown so the frame describes the stack as it now is.
        runState.consumeStandby(stackId)
        runState.publishRunState(appState, stackId)
        // The stack's set and its cues' scenery let go.
        appState.followOn.submit("scenery of stack $stackId stopping") { appState.sceneryService.onStackStopped(stackId, snapsScenery) }
        // And the desk's arm: a stack stopping is a stop (stage-view plan session 9, D16).
        appState.effectsService.onStackStopped(stackId)
        appState.showOn.stackStopped()
        return removed
    }

    /** The live stacks whose live entry was gone to without its follow. */
    fun followsWithheld(): Set<Int> = activeStacks.values.filter { it.followWithheld }.mapTo(HashSet()) { it.stackId }

    /** The entry live in [stackId], or null if the stack is not active. */
    fun getActiveEntryId(stackId: Int): Int? = activeStacks[stackId]?.activeEntryId

    /**
     * Entry [entryId] is being removed from [stackId]'s list at [place] (cue model plan D16). If it is
     * the stack's live entry, the stack keeps holding its cue — nothing on stage moves — and plays on
     * from [place]: the next GO fires the entry that followed it and lets the detached hold go.
     * Harmless before the removal commits: [place] is read only once the entry is gone.
     */
    fun detachEntry(stackId: Int, entryId: Int, place: EntryPlace) {
        activeStacks[stackId]?.takeIf { it.activeEntryId == entryId }?.detachedAt = place
    }

    /** Every live stack whose live entry was removed, and where it stood ([detachEntry]). */
    fun detachedPlaces(): Map<Int, EntryPlace> =
        activeStacks.values.mapNotNull { live -> live.detachedAt?.let { live.stackId to it } }.toMap()

    /**
     * Get the active cue ID for a stack, or null if the stack is not active.
     */
    fun getActiveCueId(stackId: Int): Int? = activeStacks[stackId]?.activeCueId

    /**
     * Cancel the auto-advance timer on the given stack without otherwise disturbing its
     * state. Used by surface `CueStackPause` bindings — a press stops the stack from
     * rolling forward automatically; the operator can then drive it manually with GO / Back.
     *
     * Returns true if the stack had an active auto-advance timer that was cancelled.
     * Calling this on a stack without auto-advance, or on an inactive stack, is a no-op
     * (returns false).
     */
    fun pauseAutoAdvance(appState: State, stackId: Int): Boolean {
        val stackState = activeStacks[stackId] ?: return false
        val job = stackState.autoAdvanceJob ?: return false
        if (!job.isActive) return false
        job.cancel()
        stackState.autoAdvanceJob = null
        // Clients draw the countdown but no longer drive it, so a paused timer they weren't told
        // about is a bar counting down to a step that never comes.
        runState.publishRunState(appState, stackId)
        return true
    }

    /**
     * Reschedule auto-advance on an active stack, re-reading the live entry's follow.
     *
     * The counterpart to [pauseAutoAdvance], which a surface PAUSE binding still calls. Nothing in
     * production resumes a paused stack today; it is kept because a surface RESUME binding is the
     * obvious next caller and deleting half a pause/resume pair is worse than an unused half. No-op if:
     * - the stack isn't active
     * - the live entry has no `autoAdvance` or no `autoAdvanceDelayMs`, or was gone to without its follow
     * - an auto-advance timer is already running (we don't stack timers)
     *
     * The fresh delay starts from *now* — we don't track remaining time from the original
     * schedule. Acceptable because the operator paused it deliberately; re-starting the
     * countdown is more predictable than racing a stale deadline.
     */
    fun resumeAutoAdvance(state: State, stackId: Int, scope: CoroutineScope = GlobalScope): Boolean {
        val stackState = activeStacks[stackId] ?: return false
        if (stackState.followWithheld || stackState.autoAdvanceJob?.isActive == true) return false

        val cueConfig = transaction(state.database) {
            val entry = DaoCueStackEntry.findById(stackState.activeEntryId) ?: return@transaction null
            if (!entry.autoAdvance) return@transaction null
            entry.autoAdvanceDelay?.toMillis()
        } ?: return false

        scheduleAutoAdvance(state, stackId, cueConfig, scope)
        runState.publishRunState(state, stackId)
        return true
    }

    /** Launch and record a fresh auto-advance timer for [stackId]. */
    private fun scheduleAutoAdvance(state: State, stackId: Int, delayMs: Long, scope: CoroutineScope) {
        activeStacks[stackId]?.autoAdvanceJob = scope.launch {
            delay(delayMs)
            try {
                advanceStack(state, stackId, AdvanceDirection.FORWARD, scope, operator = false)
            } catch (e: Exception) {
                // Stack may have been deactivated or cue deleted
                logger.warn("stack {}: auto-advance failed — {}", stackId, e.message)
            }
        }
    }

    /**
     * Get all currently active stack IDs.
     */
    fun getActiveStackIds(): Set<Int> = activeStacks.keys.toSet()

    /**
     * Check if a stack is active.
     */
    fun isStackActive(stackId: Int): Boolean = activeStacks.containsKey(stackId)

    /** Whether [stackId] is stopped with its release still fading ([stopStack]). */
    fun isReleasing(stackId: Int): Boolean = !isStackActive(stackId) && crossfades.isReleasing(stackId)

    // ─── Private helpers ─────────────────────────────────────────────────

    // `createInstanceForStack` stood here. It was `createFxInstance` with a `stackId`
    // parameter, which existed only to resolve `P1` against the stack's positional colour list.
    // With that list gone the two bodies were identical — and this copy had lost the
    // `prewarmPaletteColours` call the shared one makes, so a stack GO left the first `pal:`
    // resolve to the 50 Hz tick loop, where it opens a transaction.
}

