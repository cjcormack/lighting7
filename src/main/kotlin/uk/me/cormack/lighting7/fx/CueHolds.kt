@file:OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.LookFxSpec
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.telemetry.Tracing

private val logger = LoggerFactory.getLogger("CueHolds")

/**
 * What keeps a cue live (cue model plan §3.1, D3). A **stack hold** is a running stack whose live
 * entry names the cue; a **loose hold** is a press from outside any stack — a busk pad, a cue slot, a
 * MIDI `FireCue`, the hand, REST `/cues/{id}/apply` or MCP `apply_cue` (D6).
 */
sealed interface CueHold {
    data class Stack(val stackId: Int, val entryId: Int) : CueHold

    /** [seq] orders loose presses: the newest composes on top (D10). */
    data class Loose(val seq: Long) : CueHold
}

/**
 * **The hold registry** (cue model plan P3, §3.4): the only place that says what holds a cue live.
 *
 * The engine layers below it stay keyed by cue — `CueAssignmentLayer`'s rows and fade weights,
 * `CueTriggerManager`'s jobs, the effects' `cueId` — and D3 is what makes that correct: a cue live in
 * two places is **one** contribution, held until the last. So every path that makes a cue live or
 * lets it go comes here, and this decides when the cue's contribution goes up, comes down, and at
 * what priority it composes:
 *
 * - [acquire] on a cue's **first** hold brings it on — its effects (growing from nothing over the
 *   GO's fade, effects plan D1), its Layer 4 rows (at weight 0 when a crossfade will bring them in),
 *   its stomp, its timed effects and triggers, and its events (D15). Any other acquire only
 *   restamps its priority: nothing on stage moves.
 * - [release] of its **last** hold takes it off — triggers stopped, effects shrinking to nothing
 *   over the GO's fade (or removed, on a snap), and its rows either dropped or left at full weight
 *   for the caller's crossfade to take down. Any other release only restamps.
 * - A GO from a cue coming off to one coming on keeps every effect the two have in common running,
 *   phase intact (effects plan P4): the incoming cue adopts the outgoing cue's instance of the same
 *   stored effect on the same target ([acquire]'s `adoptFrom`), and of an ad-hoc effect with the same
 *   run key on the same target, edited in place to the incoming row's settings when they differ
 *   (stack-timeline plan D7, D8).
 * - A cue brought on again while its fade-out is still running keeps its fading instances and takes
 *   them back up from where they stand rather than respawning them.
 * - A cue's priority is its **highest** hold's. A stack hold is its stack's band and rank, then
 *   its entry's position ([stackPriority], [ranks], busk-stack plan D5); a loose hold is [LOOSE_BAND]
 *   `+ seq`, above every stack, newest on top (D10).
 * - A cue **replaces** while any of its holds is a stack on *Replaces* (busk-stack plan D7), whatever
 *   its top hold: its rows carry a replace group ([LiveCue.replaceGroup]) the resolver folds them by.
 *
 * - A held cue is **edited since GO** ([markEdited], show-cue-editing plan §3.5) when a write
 *   changes what *Update stage* sends of it, or a Look or palette it layers moves its effects
 *   ([markIfLayerFxMoved]): the stage still shows what it was when it came on. Its first hold,
 *   *Update stage* ([clearEdited]) and its last release clear the mark; a Record or Update republish
 *   does not, since it moves the rows alone.
 *
 * The [lock] guards the bookkeeping and nothing else: the engine work runs outside it. A stack delete
 * stops its stack from inside its own transaction, and the pool is one SQLite connection — a lock
 * held across a cook (which can read the Look cache from the database) would let that delete and a
 * GO on another thread wait on each other until Hikari timed out. Reads ([isHeld], [priorityOf],
 * [stackOf]) take the volatile [view], so the engine can ask them under its own publish lock.
 *
 * Runtime only: never persisted, never synced. A same-project reload carries the holds across
 * (`ShowCarry`), and a project switch starts empty.
 */
class CueHolds internal constructor(
    private val fxEngine: FxEngine,
    private val crossfades: CueCrossfadeDriver,
    private val projectId: Int?,
    /** Where [Frame]s go — `State.cueHoldsFrame`, which outlives this show; the socket's `cueHolds.state`. */
    private val sink: MutableStateFlow<Frame>,
    /** Called after every change, outside [lock]: the surfaces' cue-pad LEDs re-read [looseHeld]. */
    private val onChanged: () -> Unit,
    /** How a run handed on with new settings is edited in place, and edited back when it is given back. */
    private val aligner: FxAligner,
) {
    /** The bank a press sets the cue's speed masters on ([takeLooseCue]). */
    internal val speedMasters: SpeedMasterBank get() = fxEngine.speedMasters

    /**
     * How an acquire's contribution arrives: at full now, or from nothing over the GO's fade — its
     * rows at weight 0 for the caller's crossfade to raise, its effects' envelopes on a ramp of
     * their own ([FxEnvelope]) over the same time and curve, or on the GO's FX in lanes.
     */
    enum class Arrival { SNAP, FADE_IN }

    /**
     * How a release's contribution leaves: dropped now, or over the GO's fade — its rows left at full
     * weight for the caller's crossfade to take down, its effects shrinking to nothing on their own
     * ramp and removed at 0 ([FxEngine.fadeOutFx]). [RELEASE] is a stop's (busk-stack plan D6): as
     * [FADE_OUT], but its rows are left at the weight they stand at, for the release to take down.
     */
    enum class Departure { SNAP, FADE_OUT, RELEASE }

    /**
     * [first] when this hold brought the cue on; [hasRows] when it published Layer 4 rows;
     * [fadingFx] how many of its effects are growing from below full — spawned at nothing, or
     * taken back from a fade-out — which a crossfade must be started for, as for rows; [adopted] what
     * it took over from the cue its GO takes off.
     */
    data class Acquired(
        val first: Boolean,
        val fxCount: Int,
        val hasRows: Boolean,
        val fadingFx: Int = 0,
        /** What this hold took over from the acquire's `adoptFrom` (P4), for [giveBack]. */
        val adopted: List<Adoption> = emptyList(),
        /** The weight a crossfade's arrival put the rows in at, for the crossfade to raise from. */
        val incomingFrom: Double = 0.0,
        /** When its effects started to come in, which the GO's crossfade starts from too. */
        val start: FadeStart,
        /** What each effect it brings on or back runs on, one that lands at once included. */
        val arrivingFx: List<FxTargetRef> = emptyList(),
        /** Those of them that come from nothing. */
        val fromNothing: List<FxInstance> = emptyList(),
        /** What each effect seen until now that the cue no longer has runs on. */
        val leavingFx: List<FxTargetRef> = emptyList(),
    )

    /**
     * [last] when this release took the cue off; [fadingRows] when its rows are left for a crossfade;
     * [fadingFx] how many of its effects are shrinking to nothing rather than removed; [leavingFx] what
     * each one seen until now ran on, one a lane takes off at once included.
     */
    data class Released(
        val last: Boolean,
        val fxRemoved: Int,
        val fadingRows: Boolean,
        val fadingFx: Int = 0,
        val leavingFx: List<FxTargetRef> = emptyList(),
    ) {
        companion object {
            val NOT_HELD = Released(last = false, fxRemoved = 0, fadingRows = false)
        }
    }

    /**
     * One live cue as the wire carries it: its [holds] in the order taken, the [priority] it composes
     * at, [stackId] — the stack of its highest hold, null when that is loose (provenance's "which
     * stack") — and whether it is [edited] since it came on.
     */
    data class LiveCue(
        val cueId: Int,
        val priority: Int,
        val holds: List<CueHold>,
        val stackId: Int?,
        val edited: Boolean = false,
        /** The group its rows replace in ([replaceGroupOf]), null while none of its holds replaces. */
        val replaceGroup: Int? = null,
    ) {
        val looseHeld: Boolean get() = holds.any { it is CueHold.Loose }
    }

    /** Every live cue, by id — `cueHolds.state`. [projectId] is the show's. */
    data class Frame(val projectId: Int?, val cues: List<LiveCue>) {
        companion object {
            val EMPTY = Frame(null, emptyList())
        }
    }

    /** What one hold asks for: its priority, and whether its stack replaces the show (D7). */
    private data class Stamp(val priority: Int, val replaces: Boolean = false)

    private class Live {
        /** Each hold and what it asks for, in the order taken. */
        val holds = LinkedHashMap<CueHold, Stamp>()
    }

    /**
     * Where each running stack composes (busk-stack plan D5, P3): its band and its rank by latest GO,
     * kept while its release fades. [CueStackManager] moves them; a stack hold's priority is read off
     * them ([stackPriority]), and a leaving effect's stack ([weighingStackOf]).
     */
    val ranks = StackRanks()

    private val lock = Any()
    private val live = HashMap<Int, Live>()

    /** The held cues edited since they came on — a subset of [live]'s keys. */
    private val editedSinceGo = HashSet<Int>()

    /**
     * What each held cue's untimed effects were when it came on or was last brought in line, by
     * [CueFxKey]: *Update stage* starts only an effect that is not here, so one that ran out its
     * N-shot or that a stomp took off stays off.
     */
    private val spawnedFx = HashMap<Int, Set<CueFxKey>>()

    /**
     * What each held cue's untimed layer effects cooked to at the same moments, as their Looks and
     * palettes held them — so an edit to one of those that moves its effects marks the cue.
     */
    private val cookedLayerFx = HashMap<Int, Set<LayerFxKey>>()
    private var looseSeq = 0L

    @Volatile private var view: Map<Int, LiveCue> = emptyMap()

    /** Set by [close]: a torn-down show's registry no longer writes the shared [sink]. */
    private var closed = false

    /** The frame this registry last wrote, so [close] empties the sink only while it is still ours. */
    private var lastFrame: Frame? = null

    init {
        // Provenance and `underlyingSources` ask the assignment layer which stack a cue's rows belong
        // to; since D3 that is the registry's question (§3.4), answered off the volatile view.
        fxEngine.cueLayer.holdStackOf = { cueId -> view[cueId]?.stackId }
        synchronized(lock) { publishLocked() }
    }

    // ─── Reads ───────────────────────────────────────────────────────────────────────────────

    fun isHeld(cueId: Int): Boolean = cueId in view

    /** Every cue something holds. */
    fun heldCueIds(): Set<Int> = view.keys

    fun looseHeld(cueId: Int): Boolean = view[cueId]?.looseHeld == true

    /** The priority [cueId] composes at, or null when nothing holds it. */
    fun priorityOf(cueId: Int): Int? = view[cueId]?.priority

    /** The priority the next loose press would compose at, on top of every press so far — what a loose preview asks. */
    fun nextLoosePriority(): Int = synchronized(lock) { loosePriority(looseSeq + 1) }

    /** The stack of [cueId]'s highest hold; null when that is loose or nothing holds it. */
    fun stackOf(cueId: Int): Int? = view[cueId]?.stackId

    fun holdsOf(cueId: Int): List<CueHold> = view[cueId]?.holds.orEmpty()

    fun isEdited(cueId: Int): Boolean = view[cueId]?.edited == true

    /** [cueId]'s [spawnedFx], empty when nothing holds it. */
    internal fun spawnedFxOf(cueId: Int): Set<CueFxKey> = synchronized(lock) { spawnedFx[cueId].orEmpty() }

    /**
     * Record what held [cueId]'s effects are now — [keys] spawned, its [layerFx] cooked to —
     * after *Update stage* brought them in line.
     */
    internal fun setSpawnedFx(cueId: Int, keys: Set<CueFxKey>, layerFx: List<CookedLayerFx>) {
        synchronized(lock) {
            if (cueId !in live) return
            spawnedFx[cueId] = keys
            cookedLayerFx[cueId] = layerFx.keys()
        }
    }

    /**
     * Mark held [cueId] edited since GO when its untimed layer effects now cook to [layerFx]
     * rather than what they cooked to as it came on or was last brought in line: a Look or palette
     * it layers changed its effects, which its rows' republish does not move. Answers whether the
     * mark is new.
     */
    internal fun markIfLayerFxMoved(cueId: Int, layerFx: List<CookedLayerFx>): Boolean {
        val moved = synchronized(lock) { cookedLayerFx[cueId]?.let { it != layerFx.keys() } == true }
        return moved && markEdited(cueId)
    }

    fun snapshot(): List<LiveCue> = view.values.sortedBy { it.cueId }

    /**
     * The cues only [stackId] holds — what a GO on that stack would let go of. Preview leaves these
     * out of what it composes against, and keeps a cue another hold still holds (§3.4).
     */
    fun cuesHeldOnlyBy(stackId: Int): Set<Int> = view.values
        .filter { cue -> cue.holds.all { it is CueHold.Stack && it.stackId == stackId } }
        .mapTo(HashSet()) { it.cueId }

    /**
     * The loosely held cues, oldest press first: what a reload takes again, in the order it was
     * pressed. Pad holds' cues ([PadHolds.isPadCueId]) are among them, in their place.
     */
    fun looseCueIdsInPressOrder(): List<Int> = view.values
        .mapNotNull { cue -> cue.holds.filterIsInstance<CueHold.Loose>().maxOfOrNull { it.seq }?.let { cue.cueId to it } }
        .sortedBy { it.second }
        .map { it.first }

    // ─── Acquire and release ─────────────────────────────────────────────────────────────────

    /**
     * Take [hold] on the cue [data] describes, asking for [holdPriority]. On the cue's first hold this
     * brings it on (see the class KDoc); otherwise it only restamps. [data] is a GO's build
     * (`buildCueGoData`), so its events and its label are there to fire with; [fireEvents] false (a GO
     * BACK, a reload) fires none. [stackTag] is the stack an effect is tagged with, null for a loose
     * hold.
     *
     * [fadeMs] and [curve] are the GO's fade, which an [Arrival.FADE_IN]'s effects grow over, or each on its own of
     * [fxTimes] where the GO's cue has lanes.
     * [adoptFrom] is the cue the same GO is about to take off (its last hold is the one the caller
     * releases next): an effect of this cue that matches one of that cue's live instances — the same
     * stored Look or palette effect, on the same target, with the same settings; or an ad-hoc effect
     * with the same run key on the same target — takes that instance over rather than spawning, so it
     * runs on with its phase (effects plan P4, stack-timeline plan D7). [adoptLeavingFrom] are cues a
     * stopped stack's release is still taking down: an effect matching one of their leaving instances
     * on the same terms takes it back from where it stands, as the cue's own would be. When the cue
     * itself is one of them, an [Arrival.FADE_IN] fades its rows up from the weight they stand at.
     */
    internal fun acquire(
        state: State,
        data: CueApplyData,
        hold: CueHold,
        holdPriority: Int,
        arrival: Arrival,
        scope: CoroutineScope,
        fireEvents: Boolean,
        stackTag: Int?,
        fadeMs: Long = 0,
        curve: EasingCurve = EasingCurve.LINEAR,
        adoptFrom: Int? = null,
        /** Whether [hold]'s stack is a busk stack on *Replaces* (busk-stack plan D7). */
        replaces: Boolean = false,
        adoptLeavingFrom: Set<Int> = emptySet(),
        fxTimes: TransitionPlan.FxTimes? = null,
    ): Acquired {
        val (first, stamp) = synchronized(lock) { registerLocked(data.cueId, hold, Stamp(holdPriority, replaces)) }
        val fade = if (arrival == Arrival.FADE_IN) Fade(fadeMs, curve, crossfade = true, fromWhereItStands = data.cueId in adoptLeavingFrom, lanes = fxTimes) else Fade.SNAP
        return afterRegister(state, data, hold, first, stamp, fade, scope, fireEvents, stackTag, adoptFrom, adoptLeavingFrom)
    }

    /**
     * How one acquire or release moves the cue: [crossfade] when the caller's crossfade takes its rows
     * ([Arrival.FADE_IN], [Departure.FADE_OUT]), and the time and curve its effects' envelopes ramp
     * over. [SNAP] for neither.
     */
    private data class Fade(
        val durationMs: Long,
        val curve: EasingCurve,
        val crossfade: Boolean,
        /**
         * A release's: the rows keep the weight they stand at rather than fading out from full. A
         * crossfade's arrival: a cue still releasing fades up from the weight it stands at, not from 0.
         */
        val fromWhereItStands: Boolean = false,
        /** The weight a crossfade's arrival puts the rows in at, read once the release lets the cue go. */
        val fromWeight: Double = 0.0,
        /** A crossfade's arrival that leaves the rows' weights as they are, part way out. */
        val standing: Boolean = false,
        /** When each effect comes or goes, where the GO's cue has lanes. */
        val lanes: TransitionPlan.FxTimes? = null,
        /** The effects are a stack's that the GO lets go of. */
        val released: Boolean = false,
    ) {
        /** Whether effects ramp; a crossfade of 0 ms with no lanes moves them as a snap does. */
        val fades: Boolean get() = crossfade && (durationMs > 0 || lanes != null)

        private val whole = TransitionPlan.Slot(0, durationMs, curve)

        fun arriving(effect: FxInstance): TransitionPlan.Slot = lanes?.arriving(effect.target.targetRef) ?: whole

        fun leaving(effect: FxInstance): TransitionPlan.Slot = when {
            lanes == null -> whole
            released -> lanes.released(effect.target.targetRef)
            else -> lanes.leaving(effect.target.targetRef)
        }

        companion object {
            val SNAP = Fade(0, EasingCurve.LINEAR, crossfade = false)
        }
    }

    /** Add [hold] to [cueId]'s holds under [lock]: whether it is the first, and the cue's stamp now. */
    private fun registerLocked(cueId: Int, hold: CueHold, stamp: Stamp): Pair<Boolean, CueStamp> {
        val cue = live.getOrPut(cueId) { Live() }
        val first = cue.holds.isEmpty()
        // Coming on lands the cue as stored, so whatever was edited is on stage now.
        if (first) editedSinceGo.remove(cueId)
        cue.holds[hold] = stamp
        publishLocked()
        return first to stampOf(cueId, cue)
    }

    /**
     * What [cueId]'s rows and effects compose at: its highest hold's priority, and its replace group —
     * the stack of that hold when it replaces, else the cue's own group while any other hold does.
     */
    private fun stampOf(cueId: Int, cue: Live): CueStamp {
        val top = cue.holds.maxBy { it.value.priority }
        val group = when {
            cue.holds.values.none { it.replaces } -> null
            top.value.replaces && top.key is CueHold.Stack -> (top.key as CueHold.Stack).stackId
            else -> ownReplaceGroup(cueId)
        }
        return CueStamp(top.value.priority, group)
    }

    /** [cueId]'s stamp now, or null when nothing holds it. */
    private fun currentStamp(cueId: Int): CueStamp? = synchronized(lock) { live[cueId]?.let { stampOf(cueId, it) } }

    /** [acquire]'s engine half, once [hold] is registered — outside [lock], per the class KDoc. */
    private fun afterRegister(
        state: State,
        data: CueApplyData,
        hold: CueHold,
        first: Boolean,
        stamp: CueStamp,
        fade: Fade,
        scope: CoroutineScope,
        fireEvents: Boolean,
        stackTag: Int?,
        adoptFrom: Int?,
        adoptLeavingFrom: Set<Int> = emptySet(),
    ): Acquired {
        val cueId = data.cueId
        val priority = stamp.priority
        try {
            if (!first) {
                fxEngine.restampCues(mapOf(cueId to stamp))
                return Acquired(first = false, fxCount = 0, hasRows = fxEngine.cueLayer.hasAssignments(cueId), start = crossfades.startNow())
            }
            // Before its rows are published, so they arrive in their group.
            fxEngine.cueLayer.setReplaceGroup(cueId, stamp.replaceGroup)
            // A cue a crossfade elsewhere is still taking down is on again: that fade must stop
            // touching it, or it would pin it back to 0 and drop its rows at its end, and cut its
            // effects off if it were cancelled. [bringOn] takes those effects back.
            crossfades.forgetOutgoing(cueId)
            val arrival = if (fade.crossfade && fade.fromWhereItStands && fxEngine.cueLayer.hasAssignments(cueId)) {
                fxEngine.cueLayer.fadeWeightOf(cueId).let { fade.copy(fromWeight = it, standing = it < 1.0) }
            } else {
                fade
            }
            val adopted = mutableListOf<Adoption>()
            val brought = try {
                bringOn(state, data.copy(livePriority = priority), arrival, scope, stackTag, adoptFrom, adopted, adoptLeavingFrom)
            } catch (e: Exception) {
                // Take down whatever part of it came on, and let the hold go: a hold left behind
                // would make the next acquire a restamp of a cue that is not on stage. What it took
                // over goes back first, so the outgoing cue the GO now keeps still runs it.
                runCatching { giveBack(state, adopted) }
                runCatching { takeOff(state, cueId, Fade.SNAP, crossfades.startNow()) }
                synchronized(lock) {
                    live[cueId]?.let { cue -> cue.holds.remove(hold); if (cue.holds.isEmpty()) forgetLocked(cueId) }
                    publishLocked()
                }
                throw e
            }
            // A hold taken while this one was spawning may have raised the priority it asked for.
            currentStamp(cueId)?.takeIf { it != stamp }?.let { fxEngine.restampCues(mapOf(cueId to it)) }
            // Its events fire as it comes on (D15): on the first hold, whatever path took it, and only
            // then — a GO into a cue another hold already keeps live fires nothing.
            if (fireEvents) Tracing.span("cue.events") { state.effectsService.onCueGo(cueId, data.cueLabel, data.goEvents) }
            return brought
        } finally {
            onChanged()
        }
    }

    /**
     * Let [hold] on [cueId] go. On its last hold this takes the cue off (see the class KDoc): on
     * [Departure.SNAP] its rows are dropped and its effects removed; on [Departure.FADE_OUT] its rows
     * are left at full weight for the caller's crossfade and its effects shrink to nothing over
     * [fadeMs] on [curve] from [start], or each on its own of [fxTimes] where the GO's cue has lanes. Otherwise it only
     * restamps. A hold the cue does not have answers [Released.NOT_HELD].
     */
    internal fun release(
        state: State,
        cueId: Int,
        hold: CueHold,
        departure: Departure,
        fadeMs: Long = 0,
        curve: EasingCurve = EasingCurve.LINEAR,
        start: FadeStart = crossfades.startNow(),
        fxTimes: TransitionPlan.FxTimes? = null,
    ): Released {
        val remaining = synchronized(lock) {
            val cue = live[cueId] ?: return Released.NOT_HELD
            if (cue.holds.remove(hold) == null) return Released.NOT_HELD
            if (cue.holds.isEmpty()) forgetLocked(cueId)
            publishLocked()
            if (cue.holds.isEmpty()) null else stampOf(cueId, cue)
        }
        try {
            if (remaining != null) {
                fxEngine.restampCues(mapOf(cueId to remaining))
                return Released(last = false, fxRemoved = 0, fadingRows = false)
            }
            return takeOff(
                state, cueId,
                when (departure) {
                    Departure.SNAP -> Fade.SNAP
                    Departure.FADE_OUT -> Fade(fadeMs, curve, crossfade = true, lanes = fxTimes)
                    Departure.RELEASE -> Fade(fadeMs, curve, crossfade = true, fromWhereItStands = true, lanes = fxTimes, released = true)
                },
                start,
            )
        } finally {
            onChanged()
        }
    }

    /**
     * Take a loose hold on the cue [data] describes (D6): above every stack and on top of every earlier
     * loose press (D10), with no follow and no tracking. A cue already held loose is moved to the top
     * rather than held twice — one loose hold per cue, which is what a press toggles (D11). [data] is
     * `buildCueGoData(cue, null)`, so a loose cue starts its timed effects and triggers as a GO does,
     * and its events fire under its name.
     */
    internal fun takeLoose(state: State, data: CueApplyData, scope: CoroutineScope, fireEvents: Boolean = true): Acquired {
        val cueId = data.cueId
        // The check for an earlier press and the new hold are one step under [lock]: two presses
        // racing in from different threads would otherwise each see none and hold the cue twice,
        // and a stop would then let only one of them go.
        val hold: CueHold.Loose
        val registered = synchronized(lock) {
            val seq = ++looseSeq
            hold = CueHold.Loose(seq)
            val cue = live[cueId]
            val previous = cue?.holds?.keys?.filterIsInstance<CueHold.Loose>()?.firstOrNull()
            if (cue != null && previous != null) {
                cue.holds.remove(previous)
                cue.holds[hold] = Stamp(loosePriority(seq))
                publishLocked()
                null
            } else {
                registerLocked(cueId, hold, Stamp(loosePriority(seq)))
            }
        }
        val acquired = if (registered == null) {
            currentStamp(cueId)?.let { fxEngine.restampCues(mapOf(cueId to it)) }
            onChanged()
            Acquired(first = false, fxCount = 0, hasRows = fxEngine.cueLayer.hasAssignments(cueId), start = crossfades.startNow())
        } else {
            val (first, stamp) = registered
            afterRegister(state, data, hold, first, stamp, Fade.SNAP, scope, fireEvents, stackTag = null, adoptFrom = null)
        }
        state.followOn.submit("scenery of cue $cueId held") { state.sceneryService.onLooseHeld(cueId) }
        return acquired
    }

    /** A fresh loose seq, above every press so far: where a pad hold ([PadHolds]) composes. */
    internal fun mintLooseSeq(): Long = synchronized(lock) { ++looseSeq }

    /** Let [cueId]'s loose hold go, if it has one — `/stop`, `stop_cue`, a second press, a solo sibling. */
    internal fun dropLoose(state: State, cueId: Int): Released {
        val hold = view[cueId]?.holds?.filterIsInstance<CueHold.Loose>()?.firstOrNull() ?: return Released.NOT_HELD
        val released = release(state, cueId, hold, Departure.SNAP)
        releaseLooseScenery(state, cueId)
        return released
    }

    /**
     * Every loose hold but [exceptCueId]'s — `replaceAll`. A stack's holds are never touched (§3.4), nor
     * are pad holds, which their pads own ([PadHolds]).
     */
    internal fun dropAllLoose(state: State, exceptCueId: Int? = null): Int =
        view.values.filter { it.looseHeld && it.cueId != exceptCueId && !PadHolds.isPadCueId(it.cueId) }
            .sumOf { dropLoose(state, it.cueId).fxRemoved }

    /**
     * Let every hold on [cueId] go, at once — a deleted cue (a forced delete releases every hold
     * first, §3.6). A stack that held it keeps its live entry until its next GO, which then has nothing
     * to release.
     */
    internal fun dropAll(state: State, cueId: Int): Int {
        val holds = view[cueId]?.holds.orEmpty()
        var removed = 0
        for (hold in holds) removed += release(state, cueId, hold, Departure.SNAP).fxRemoved
        if (holds.any { it is CueHold.Loose }) releaseLooseScenery(state, cueId)
        return removed
    }

    private fun releaseLooseScenery(state: State, cueId: Int) {
        state.followOn.submit("scenery of cue $cueId let go") { state.sceneryService.onLooseReleased(cueId) }
    }

    /**
     * Mark held [cueId] edited since GO: a write changed what *Update stage* sends of it, which
     * reaches the stage on its next first hold or *Update stage*. A cue nothing holds is not marked.
     * Answers whether the mark is new.
     */
    fun markEdited(cueId: Int): Boolean = synchronized(lock) {
        if (cueId !in live || !editedSinceGo.add(cueId)) return false
        publishLocked()
        true
    }

    /** Clear [cueId]'s mark: *Update stage* has put what it holds on stage. */
    fun clearEdited(cueId: Int) {
        synchronized(lock) {
            if (editedSinceGo.remove(cueId)) publishLocked()
        }
    }

    /** Told of every [restampEntries] first, `stackId → entryId → priority`: Move in dark's contributor follows its stack's live entry. */
    @Volatile internal var onEntriesRestamped: (entryPriorities: Map<Int, Map<Int, Int>>) -> Unit = {}

    /**
     * Restamp the stack holds on the entries in [positions] (`stackId → entryId → position`), after a
     * write shifted positions — a reorder, an add, a sort, a delete or insert mid-list, a marker — at
     * each stack's rank. A live cue's priority is still its highest hold's, so a loose hold above keeps
     * it there.
     *
     * A hold is restamped only by its own stack's positions: an entry moved to another stack keeps its
     * id, and the stack it left goes on holding it at that stack's priority until its next GO, whatever
     * the stack it joined does meanwhile. A stack with no place runs nothing, so has nothing to restamp.
     */
    fun restampEntries(positions: StackEntryPositions) {
        if (positions.isEmpty()) return
        val priorities = positions.mapNotNull { (stackId, entries) ->
            ranks.placeOf(stackId)?.let { place -> stackId to entries.mapValues { stackPriority(place, it.value) } }
        }.toMap()
        if (priorities.isEmpty()) return
        onEntriesRestamped(priorities)
        restampHolds { hold, stamp -> priorities[hold.stackId]?.get(hold.entryId)?.let { stamp.copy(priority = it) } }
    }

    /**
     * Restamp every hold of the stacks in [moved] at their new place (busk-stack plan P3): the same
     * entry position in the new rank. What a moved stack still has fading, which no hold keeps, is
     * the caller's ([CueStackManager]).
     */
    internal fun restampStacks(moved: Map<Int, StackRanks.Place>) {
        if (moved.isEmpty()) return
        restampHolds { hold, stamp -> moved[hold.stackId]?.let { stamp.copy(priority = rebasedPriority(stamp.priority, it)) } }
    }

    /** Bring held [cueId]'s rows and effects to its stamp now, after its rows were published from an earlier one. */
    internal fun restamp(cueId: Int) {
        currentStamp(cueId)?.let { fxEngine.restampCues(mapOf(cueId to it)) }
    }

    /** Give each stack hold [restamp]'s new stamp where it answers one, then the engine every cue that moved. */
    private fun restampHolds(restamp: (CueHold.Stack, Stamp) -> Stamp?) {
        val changed = synchronized(lock) {
            val out = HashMap<Int, CueStamp>()
            for ((cueId, cue) in live) {
                val before = stampOf(cueId, cue)
                var touched = false
                for ((hold, stamp) in cue.holds.entries.toList()) {
                    if (hold !is CueHold.Stack) continue
                    val next = restamp(hold, stamp) ?: continue
                    if (cue.holds.put(hold, next) != next) touched = true
                }
                if (touched) stampOf(cueId, cue).takeIf { it != before }?.let { out[cueId] = it }
            }
            if (out.isNotEmpty()) publishLocked()
            out
        }
        if (changed.isNotEmpty()) {
            fxEngine.restampCues(changed)
            onChanged()
        }
    }

    /**
     * Forget every hold without touching the engine — the show is being torn down with its engine
     * (`Show.close`). The shared [sink] outlives the show, so this empties it — but only while it
     * still holds this registry's own last frame: the next show may already have written its own,
     * and a late hold or restamp from this one must not overwrite it, which [closed] stops.
     */
    internal fun close() {
        synchronized(lock) {
            live.clear()
            editedSinceGo.clear()
            spawnedFx.clear()
            cookedLayerFx.clear()
            publishLocked()
            closed = true
            if (sink.value === lastFrame) sink.value = Frame.EMPTY
        }
    }

    // ─── Bringing a cue on and taking it off ─────────────────────────────────────────────────

    /**
     * The cue's contribution, up: its layers' effects and ad-hoc effects spawned at its priority, its
     * Layer 4 rows published (at weight 0 on a fade), its stomp, its timed effects and its triggers.
     * One cook for both halves (sweep item C8) — see [CueComposer.cookAll].
     *
     * Each effect it cooks to arrives one of four ways, by [continues] or, for an ad-hoc effect across
     * a GO, [handsRunTo]:
     * - **taken back** — the cue was still fading out (its last hold went on a GO with a fade, and
     *   the fade has not ended): an instance of its own that is the same effect is kept, phase intact,
     *   and grows back from where it stands over [fade] (at once on a snap). One the cue no longer
     *   cooks to — it was edited meanwhile — finishes going. So is a leaving instance of one of
     *   [adoptLeavingFrom] that is the same effect, or runs the same ad-hoc run with the same settings.
     * - **adopted** — an effect matching one of [adoptFrom]'s live instances (the same stored effect,
     *   target and settings, effects plan P4) takes that instance over and runs on untouched, unless
     *   that instance is paused or an N-shot: those arrive afresh, as the cue would start them.
     * - **handed on** — an ad-hoc effect with a run key, taking over [adoptFrom]'s instance with the
     *   same key, target and property on the same terms ([handsRunTo], stack-timeline plan D7). When
     *   the settings differ it is edited in place to the incoming row's at once, not over [fade] (D8);
     *   an edit refused leaves the instance to its cue, and the effect is spawned.
     * - **spawned** — everything else, growing from nothing over [fade] (full at once on a snap).
     *
     * Every adoption is recorded in [adopted] as it is made, so a caller can hand them back if the
     * GO fails or the outgoing cue turns out to be held elsewhere ([giveBack]).
     */
    private fun bringOn(
        state: State,
        data: CueApplyData,
        fade: Fade,
        scope: CoroutineScope,
        stackTag: Int?,
        adoptFrom: Int?,
        adopted: MutableList<Adoption>,
        adoptLeavingFrom: Set<Int>,
    ): Acquired {
        val cueId = data.cueId
        val priority = cueDerivedPriority(data, ranks)
        warnDeadAssignments(state, data)
        val (immediateAdHoc, timedAdHoc) = data.adHocFx.partition { !it.isTimed }
        val cooked = Tracing.span("cue.compose") {
            CueComposer.cookAll(
                fixtures = state.show.fixtures,
                cueId = cueId,
                priority = priority,
                layers = data.layers,
                localRows = buildCueAssignmentsForCue(state.show.fixtures, data, state.show.paletteReferences, ranks),
                resolveLook = state.show.lookRegistry::snapshot,
                resolvePalette = state.show.paletteRegistry::snapshot,
            )
        }

        val start = crossfades.startNow()
        val nowMs = start.wallMs
        val keptPool = takeBack(cueId).toMutableList()
        // In compose order, so which of two instances sharing a key is handed on never depends on
        // the engine's map order.
        val adoptable = adoptFrom?.let { from ->
            fxEngine.cueFx(from).filter { it.mayBeTakenOver() }
                .sortedWith(compareBy({ it.composeOrder }, { it.id })).toMutableList()
        } ?: mutableListOf()
        val releasing = adoptLeavingFrom.flatMapTo(mutableListOf()) { from ->
            fxEngine.leavingCueFx(from).filter { it.mayContinue() }
                .sortedWith(compareBy({ it.composeOrder }, { it.id }))
        }
        val master1 = fxEngine.speedMasters.master1Uuid()
        val kept = mutableListOf<FxInstance>()
        val spawning = mutableListOf<FxInstance>()
        // Every instance the cue runs, in cook order — layer order, then the ad-hoc ones — which is
        // its composition order for same-priority effects (sweep item C7).
        val ordered = mutableListOf<FxInstance>()
        // Its effects the programmer adopted on Include (hall-notes D15): the programmer's until it lets them go.
        val adoptedByProgrammer = fxEngine.adoptedKeysOf(cueId)
        Tracing.span("cue.spawn") { span ->
            fun arrive(fresh: FxInstance, layer: CookLayer?) {
                if (fresh.cueFxKey() in adoptedByProgrammer) return
                val own = keptPool.firstOrNull { it.continues(fresh) }
                if (own != null) {
                    keptPool.remove(own)
                    kept += own.also { it.tagged(cueId, stackTag, priority) }
                    ordered += own
                    return
                }
                val released = releasing.firstOrNull {
                    if (layer != null) {
                        it.continues(fresh)
                    } else {
                        it.handsRunTo(fresh) && it.comparableFxSettings(master1) == fresh.comparableFxSettings(master1)
                    }
                }
                if (released != null) {
                    releasing.remove(released)
                    val reclaimed = fxEngine.reclaimFx(listOf(released)).singleOrNull()
                    if (reclaimed != null) {
                        kept += reclaimed.also {
                            it.source = layer?.source
                            it.cueLayerId = layer?.layerId
                            it.tagged(cueId, stackTag, priority)
                        }
                        ordered += reclaimed
                        return
                    }
                }
                val continuing = adoptable.firstOrNull { it.isTakenOverBy(fresh, layer) }
                if (continuing != null) {
                    adoptable.remove(continuing)
                    val was = continuing.settingsSnapshot(master1)
                    val wanted = fresh.settingsSnapshot(master1)
                    // A run handed on with new settings takes them now; a refusal leaves it to its cue.
                    val running = if (was.settings == wanted.settings) continuing else aligner.align(state, continuing.id, was, wanted)
                    if (running != null) {
                        adopted += Adoption(
                            running, fresh.tagged(cueId, stackTag, priority), continuing.cueId, continuing.cueStackId,
                            continuing.priority, continuing.source, continuing.cueLayerId, continuing.layerFxUuid, was,
                        )
                        fxEngine.retagFx(listOf(running)) {
                            it.source = layer?.source
                            it.cueLayerId = layer?.layerId
                            it.layerFxUuid = fresh.layerFxUuid
                            it.tagged(cueId, stackTag, priority)
                        }
                        ordered += running
                        return
                    }
                }
                spawning += fresh.tagged(cueId, stackTag, priority)
                ordered += fresh
            }
            val fresh = cueFxInstances(state, cueId, cooked.effects, immediateAdHoc)
            synchronized(lock) {
                if (cueId in live) {
                    spawnedFx[cueId] = fresh.mapTo(HashSet()) { it.first.cueFxKey() }
                    cookedLayerFx[cueId] = cooked.effects.keys()
                }
            }
            for ((instance, layer) in fresh) arrive(instance, layer)

            // On a fade they arrive from nothing, set before the add so no pass paints them at full.
            if (fade.fades) {
                for (instance in spawning) instance.carryEnvelope(FxEnvelope.ramp(0.0, 1.0, fade.arriving(instance), nowMs))
            }
            fxEngine.addFxBatch(spawning)
            span?.setData("cue.effects", spawning.size)
            span?.setData("cue.effects_continuing", adopted.size + kept.size)
        }
        val fromNothing = spawning + kept.filterNot { it.isSeen(nowMs) }
        val arrivingFx = (spawning + kept.filter { it.envelope.at(nowMs) < 1.0 }).map { it.target.targetRef }
        val leavingFx = keptPool.filter { it.isSeen(nowMs) }.map { it.target.targetRef }
        // Its own instances under the hold that took it back, from where they stand; and what it no
        // longer cooks to finishes going.
        if (kept.isNotEmpty()) {
            fxEngine.retagFx(kept) {}
            if (fade.fades) fxEngine.fadeInFx(kept, nowMs, fade::arriving) else fxEngine.settleFx(kept)
        }
        if (fade.fades) fxEngine.fadeOutFx(keptPool, nowMs, fade::leaving) else fxEngine.fadeOutFx(keptPool, 0)
        // An instance carried over keeps its old compose order; the cue's layer order decides.
        if (kept.isNotEmpty() || adopted.isNotEmpty()) fxEngine.restampComposeOrder(ordered)
        val fadingFx = if (fade.fades) (spawning + kept).count { fade.arriving(it).endMs > 0 } else 0
        val fxCount = ordered.size

        // Its rows. On a crossfade the cue arrives at weight 0 atomically with the insert and the
        // driver raises it; a crossfade is already the transition, so its rows' own fades are not
        // honoured — the two never compound on one key.
        val hasRows = cooked.values.rows.isNotEmpty()
        if (hasRows) {
            fxEngine.cueLayer.setAssignments(
                cueId, cooked.values.rows,
                weight = if (fade.crossfade) fade.fromWeight else 1.0,
                keepWeight = fade.standing,
                stompSuppression = cooked.values.stompSuppression,
                honourRowFades = !fade.crossfade,
            )
        } else {
            fxEngine.cueLayer.removeAssignments(cueId)
        }
        if (data.stomp) fxEngine.stompForCue(cueId, buildStompOverlap(state.show.fixtures, data, cooked.values, state.show.paletteReferences))

        // Its timed effects and its triggers, on every hold's first — a loose cue's included (§3.4).
        if (data.layers.any { it.enabled && it.isTimed } || timedAdHoc.isNotEmpty()) {
            state.cueTriggerManager.activateTimedFxForCue(
                cueId = cueId,
                cueStackId = stackTag,
                priority = { priorityOf(cueId) ?: priority },
                cueData = data,
                timedAdHocFx = timedAdHoc,
                scope = scope,
            )
        }
        if (data.triggers.isNotEmpty()) {
            state.cueTriggerManager.activateTriggersForCue(cueId = cueId, cueStackId = stackTag, triggers = data.triggers, scope = scope)
        }
        return Acquired(
            first = true, fxCount = fxCount, hasRows = hasRows, fadingFx = fadingFx, adopted = adopted.toList(),
            incomingFrom = if (hasRows && fade.crossfade) fade.fromWeight else 0.0, start = start,
            arrivingFx = arrivingFx, fromNothing = fromNothing, leavingFx = leavingFx,
        )
    }

    /**
     * The instances a cue's untimed effects spawn — each cooked layer effect, then each ad-hoc one,
     * in that order, with the layer it came from (null for an ad-hoc one) — built and not added.
     * Each carries its stored effect's uuid in [FxInstance.layerFxUuid]: a Look or palette
     * effect's for a layer's, the cue's own row's for an ad-hoc one. What [bringOn] arrives and
     * *Update stage* reconciles the running instances against. An unresolvable target is skipped.
     */
    internal fun cueFxInstances(
        state: State,
        cueId: Int,
        layerFx: List<Triple<CookLayer, StoredFx, FxTargetsRef>>,
        adHocFx: List<CueAdHocFxDto>,
    ): List<Pair<FxInstance, CookLayer?>> = buildList {
        for ((layer, storedFx, target) in layerFx) {
            val spec = storedFx.toFxSpec()
            val fxTarget = try {
                FxSpawner.resolveTargetForCue(state, target, spec)
            } catch (e: Exception) {
                logger.warn("cue {}: layer on '{}' — target '{}' unresolvable — skipping effect: {}", cueId, layer.source.name, target.key, e.message)
                null
            } ?: continue
            val instance = FxSpawner.createFxInstanceOrNull(
                spec, fxTarget, state = state,
                context = "cue $cueId: layer on '${layer.source.name}'",
                overrideSpeedMasterUuid = layer.speedMasterUuid,
                overrideRateSpeedMasterUuid = layer.rateSpeedMasterUuid,
            ) ?: continue
            // The whole source, kind included: a template layer owns effects (D5), and
            // `FxInstance.lookId` derives the Look-only id from it.
            instance.source = layer.source
            instance.cueLayerId = layer.layerId
            instance.layerFxUuid = storedFx.uuid
            add(instance to layer)
        }
        for (adHoc in adHocFx) {
            val spec = adHoc.toLookFxSpec()
            val fxTarget = try {
                FxSpawner.resolveTargetForCue(state, adHoc.target, spec)
            } catch (e: Exception) {
                logger.warn("cue {}: ad-hoc effect on '{}' — target unresolvable — skipping: {}", cueId, adHoc.targetKey, e.message)
                null
            } ?: continue
            val instance = FxSpawner.createFxInstanceOrNull(spec, fxTarget, state, "cue $cueId: ad-hoc effect on '${adHoc.targetKey}'")
                ?: continue
            // Its own row's uuid: what a cue taken back matches its own instance on, and *Update
            // stage* reconciles by. Across a GO it is the run key that hands it on.
            instance.layerFxUuid = adHoc.uuid?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }
            instance.runUuid = adHoc.runUuid?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }
            add(instance to null)
        }
    }

    /**
     * What a GO does with the effects two cues start ([cueFxInstances]), by the rule [bringOn] adopts on:
     * each of [to] takes over the first of [from] it can, and that one runs on.
     */
    internal fun fxChange(from: List<FxInstance>, to: List<Pair<FxInstance, CookLayer?>>): FxChange {
        val leaving = from.toMutableList()
        val (shared, arriving) = to.partition { (fresh, layer) ->
            leaving.firstOrNull { it.mayBeTakenOver() && it.isTakenOverBy(fresh, layer) }?.also(leaving::remove) != null
        }
        return FxChange(arriving.map { it.first }, leaving, shared.map { it.first })
    }

    /**
     * [cueId]'s own instances still fading out from its last release, taken back rather than
     * respawned and held where they stand. One the engine retired in the instant its fade
     * reached 0 is gone, and the cook spawns that effect afresh.
     */
    private fun takeBack(cueId: Int): List<FxInstance> {
        val leaving = fxEngine.leavingCueFx(cueId)
        return if (leaving.isEmpty()) emptyList() else fxEngine.reclaimFx(leaving)
    }

    /**
     * Whether this live instance is the same effect [fresh] would start (effects plan P4): the same
     * stored effect row, on the same target and property, with the same settings — its type, timing,
     * masters, size, spread and the rest. An effect two cues layer at different speed masters, say,
     * is two effects: one leaves and one arrives.
     */
    private fun FxInstance.continues(fresh: FxInstance): Boolean =
        layerFxUuid != null && layerFxUuid == fresh.layerFxUuid &&
            target.targetRef == fresh.target.targetRef &&
            target.attribute == fresh.target.attribute &&
            fxEngine.speedMasters.master1Uuid().let { comparableFxSettings(it) == fresh.comparableFxSettings(it) }

    /**
     * Whether another cue may take this instance over (P4): not a paused or bypassed one — the
     * incoming cue's effect starts running — and not an N-shot, which is an accent each GO fires.
     */
    private fun FxInstance.mayContinue(): Boolean = dynamics.let { it.isRunning && !it.bypassed && it.runs == null }

    /** Whether a GO may hand this instance to the incoming cue: a stored effect's that [mayContinue]. */
    private fun FxInstance.mayBeTakenOver(): Boolean = layerFxUuid != null && mayContinue()

    /** Whether the incoming cue's [fresh] effect, from [layer] or ad-hoc with none, takes this instance over. */
    private fun FxInstance.isTakenOverBy(fresh: FxInstance, layer: CookLayer?): Boolean =
        if (layer != null) continues(fresh) else handsRunTo(fresh)

    /**
     * Whether this live instance runs the effect run [fresh] continues (stack-timeline plan D7): an
     * ad-hoc effect with the same run key, on the same target and property. Its settings may differ —
     * a change inside a run is an edit in place (D8) — but [fresh] is not an N-shot, an accent its
     * GO fires afresh, as [mayContinue] keeps one from being handed on.
     */
    private fun FxInstance.handsRunTo(fresh: FxInstance): Boolean =
        fresh.dynamics.runs == null &&
            cueLayerId == null && runUuid != null && runUuid == fresh.runUuid &&
            target.targetRef == fresh.target.targetRef &&
            target.attribute == fresh.target.attribute

    /**
     * One instance a cue took over from [fromCueId] (P4), with what it was before — its stored effect's
     * uuid and its settings among it — and the [fresh] instance the taking cue would otherwise have
     * spawned, so [giveBack] can undo it.
     */
    data class Adoption(
        val instance: FxInstance,
        val fresh: FxInstance,
        val fromCueId: Int?,
        val fromStackId: Int?,
        val fromPriority: Int,
        val fromSource: uk.me.cormack.lighting7.models.LayerSource?,
        val fromLayerId: Int?,
        val fromLayerFxUuid: java.util.UUID?,
        val fromSettings: FxSettingsSnapshot,
    )

    /**
     * Undo [adoptions]: each instance goes back to the cue it came from, as it was — a run handed on
     * with new settings edited back to its own — at that cue's priority now. With [respawnFor], the cue
     * that took them gets its own fresh instances instead, at full — a GO whose outgoing cue turned out
     * to be held elsewhere, so it never came off.
     */
    internal fun giveBack(state: State, adoptions: List<Adoption>, respawnFor: Int? = null) {
        if (adoptions.isEmpty()) return
        val master1 = fxEngine.speedMasters.master1Uuid()
        // An edit can swap the instance, so each is read back by id; one gone meanwhile has nothing to give back.
        val returning = adoptions.mapNotNull { a ->
            val current = fxEngine.getFx(a.instance.id) ?: return@mapNotNull null
            val now = current.settingsSnapshot(master1)
            val restored = if (now.settings == a.fromSettings.settings) current else aligner.align(state, current.id, now, a.fromSettings)
            // Left as the taking cue had it: its own cue is then not what the stage shows.
            if (restored == null) {
                logger.warn("effect {} kept its handed-on settings: the edit back was refused", current.id)
                a.fromCueId?.let { markEdited(it) }
            }
            (restored ?: current) to a
        }
        fxEngine.retagFx(returning.map { it.first }) { instance ->
            val a = returning.first { it.first === instance }.second
            instance.cueId = a.fromCueId
            instance.cueStackId = a.fromStackId
            instance.priority = a.fromCueId?.let { priorityOf(it) } ?: a.fromPriority
            instance.source = a.fromSource
            instance.cueLayerId = a.fromLayerId
            instance.layerFxUuid = a.fromLayerFxUuid
        }
        if (respawnFor != null) {
            val priority = priorityOf(respawnFor) ?: adoptions.first().instance.priority
            fxEngine.addFxBatch(adoptions.map { a -> a.fresh.also { it.priority = priority } })
        }
    }

    /**
     * Give each of [instances] the programmer adopted from a cue (hall-notes D15) back to that cue
     * where something still holds it, phase kept: its settings edited back to the cue's, then its
     * cue's tags at the cue's hold now. One whose cue nothing holds, or whose cue already runs that
     * effect again, is left to the caller, which stops it. Answers the instances handed back.
     */
    internal fun handBackAdopted(state: State, instances: Collection<FxInstance>): List<FxInstance> {
        val master1 = fxEngine.speedMasters.master1Uuid()
        val taken = HashSet<Pair<Int, CueFxKey>>()
        val returning = instances.mapNotNull { instance ->
            val from = instance.adoptedFrom ?: return@mapNotNull null
            if (instance.leaving || !isHeld(from.cueId)) return@mapNotNull null
            val runsIt = fxEngine.cueFx(from.cueId).any { it !== instance && it.cueFxKey() == from.key }
            if (runsIt || !taken.add(from.cueId to from.key)) return@mapNotNull null
            val current = fxEngine.getFx(instance.id) ?: return@mapNotNull null
            val now = current.settingsSnapshot(master1)
            val restored = if (now.settings == from.settings.settings) current else aligner.align(state, current.id, now, from.settings)
            if (restored == null) {
                logger.warn("effect {} went back to cue {} with the programmer's settings: the edit back was refused", current.id, from.cueId)
                markEdited(from.cueId)
            }
            (restored ?: current) to from.copy(
                cueStackId = from.cueStackId?.takeIf { stackId -> holdsOf(from.cueId).any { it is CueHold.Stack && it.stackId == stackId } }
                    ?: stackOf(from.cueId)
                    ?: holdsOf(from.cueId).firstNotNullOfOrNull { (it as? CueHold.Stack)?.stackId },
                priority = priorityOf(from.cueId) ?: from.priority,
            )
        }
        fxEngine.returnAdoptedToCue(returning)
        return returning.map { it.first }
    }

    /** [handBackAdopted] for every instance the programmer holds by adoption — the programmer's Clear. */
    internal fun handBackAllAdopted(state: State): List<FxInstance> =
        handBackAdopted(state, fxEngine.getActiveFx().filter { it.adoptedFrom != null })

    /**
     * The cue's contribution, down: its triggers and timed effects stopped, its effects removed — by
     * cue, never by stack, since another stack's effects are not its — or shrinking to nothing over
     * [fade] from [start], and its rows dropped, or left at full weight for a crossfade.
     *
     * Timed effects and triggers stop at once even on a fade: they are fired, not held, and the
     * trigger manager's own sweep takes them.
     */
    private fun takeOff(state: State, cueId: Int, fade: Fade, start: FadeStart): Released {
        state.cueTriggerManager.deactivateTriggersForCue(cueId)
        val running = fxEngine.cueFx(cueId)
        val leavingFx = running.filter { it.isSeen(start.wallMs) }.map { it.target.targetRef }
        val (removed, fadingFx) = if (fade.fades) {
            val left = fxEngine.fadeOutFx(running, start.wallMs, fade::leaving)
            running.size - left to left
        } else {
            fxEngine.removeCueFx(cueId) to 0
        }
        val fading = fade.crossfade && fxEngine.cueLayer.hasAssignments(cueId)
        if (fading) {
            // A prior mid-flight crossfade may have left it partial; it fades out from full.
            if (!fade.fromWhereItStands) fxEngine.cueLayer.updateFadeWeights(mapOf(cueId to 1.0))
        } else {
            fxEngine.cueLayer.removeAssignments(cueId)
        }
        return Released(last = true, fxRemoved = removed, fadingRows = fading, fadingFx = fadingFx, leavingFx = leavingFx)
    }

    /**
     * One rate-limited warn per cue coming on whose rows name a removed or renamed fixture, group or
     * property. The per-row warns inside the build helpers stay — they are the detailed trail; this
     * is the operator-facing summary, throttled so a stack GO'ing the same dead cue on every beat
     * doesn't flood the logs.
     */
    private fun warnDeadAssignments(state: State, data: CueApplyData) {
        val dead = data.attributeAssignments.filter {
            PersistedFixtureReferenceValidator.validateTargetedReference(
                state.show.fixtures, it.target, it.attribute, allowElements = true,
            ) != uk.me.cormack.lighting7.models.AssignmentHealth.Ok &&
                !state.show.paletteReferences.landsOn(state.show.fixtures, it.target, it.attribute, it.value)
        }
        if (dead.isEmpty()) return
        val signature = dead.joinToString(";") { "${it.targetType}:${it.targetKey}.${it.attribute}" }
        val now = System.currentTimeMillis()
        val previous = deadWarnState[data.cueId]
        if (previous != null && previous.second == signature && (now - previous.first) < DEAD_WARN_THROTTLE_MS) return
        deadWarnState[data.cueId] = now to signature
        logger.warn("cue '{}' ({}): {} dead assignment(s): {}", data.cueName, data.cueId, dead.size, signature)
    }

    /**
     * *Update stage*'s rows: [cueId]'s Layer 4 taken to [rows] over [fade] while a hold still has it
     * — asked under the publish lock a release's row drop takes too — at the weight a crossfade is
     * bringing it in at when it had none. Answers whether it was held.
     */
    internal fun restage(
        cueId: Int,
        rows: List<CueAssignmentResolver.Assignment>,
        stompSuppression: LayerStompSuppression,
        fade: TransmitFade,
    ): Boolean = fxEngine.cueLayer.restageAssignments(
        cueId, rows, stompSuppression, fade,
        held = { isHeld(cueId) },
        seed = { crossfades.incomingMove(cueId) },
    )

    internal fun FxInstance.tagged(cueId: Int, stackTag: Int?, priority: Int): FxInstance = apply {
        this.cueId = cueId
        this.cueStackId = stackTag
        this.priority = priority
    }

    // ─── The frame ───────────────────────────────────────────────────────────────────────────

    /** Drop [cueId], its last hold gone, under [lock]. */
    private fun forgetLocked(cueId: Int) {
        live.remove(cueId)
        editedSinceGo.remove(cueId)
        spawnedFx.remove(cueId)
        cookedLayerFx.remove(cueId)
    }

    /** Rebuild [view] and the frame from [live]. Under [lock]. */
    private fun publishLocked() {
        view = live.mapValues { (cueId, cue) ->
            val top = cue.holds.maxByOrNull { it.value.priority }
            LiveCue(
                cueId = cueId,
                priority = top?.value?.priority ?: 0,
                holds = cue.holds.keys.toList(),
                stackId = (top?.key as? CueHold.Stack)?.stackId,
                edited = cueId in editedSinceGo,
                replaceGroup = if (cue.holds.isEmpty()) null else stampOf(cueId, cue).replaceGroup,
            )
        }
        if (closed) return
        // A pad hold's cue is no stored cue: the wire's frame names stored cues only.
        val frame = Frame(projectId, view.values.filterNot { PadHolds.isPadCueId(it.cueId) }.sortedBy { it.cueId })
        lastFrame = frame
        sink.value = frame
    }

    companion object {
        /**
         * The loose band (D10): above both stack bands' ranks ([StackRanks]), and [LOOSE_SPAN] below
         * the programmer's effect band ([FxEngine.PROGRAMMER_FX_PRIORITY_BASE]), which stays above
         * everything a cue asserts.
         */
        const val LOOSE_BAND = 2_000_000_000

        /** How many loose presses one show run can stack before the newest stops rising. */
        const val LOOSE_SPAN = 100_000_000

        fun loosePriority(seq: Long): Int = LOOSE_BAND + seq.coerceIn(0, LOOSE_SPAN.toLong()).toInt()

        /** Whether [priority] is in the loose band: a loose hold's, a cue pad's or a pad hold's. */
        fun isLoosePriority(priority: Int): Boolean = priority in LOOSE_BAND..LOOSE_BAND + LOOSE_SPAN

        /**
         * The dead-assignment warn's throttle: a log-rate gate, not a cache of correctness, capped at
         * [DEAD_WARN_STATE_MAX] cues with the oldest evicted so a long run can't grow it per cue.
         */
        private const val DEAD_WARN_THROTTLE_MS = 30_000L
        private const val DEAD_WARN_STATE_MAX = 1024
        private val deadWarnState = java.util.Collections.synchronizedMap(
            object : java.util.LinkedHashMap<Int, Pair<Long, String>>(16, 0.75f, /* accessOrder = */ true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Pair<Long, String>>?): Boolean =
                    size > DEAD_WARN_STATE_MAX
            },
        )
    }
}

/**
 * What a held cue's rows and effects compose at ([CueHolds]): its [priority], and the [replaceGroup]
 * its rows replace in — null while none of its holds is a stack on *Replaces* (busk-stack plan D7).
 */
data class CueStamp(val priority: Int, val replaceGroup: Int? = null)

/**
 * A cue's own replace group: one replacing hold under a higher hold that does not replace (a loose
 * press on a replacing stack's cue) keeps the cue replacing on its own, at its own priority. Negative,
 * so it never names a stack.
 */
internal fun ownReplaceGroup(cueId: Int): Int = -cueId

/** An ad-hoc cue effect as the spawner takes it. */
internal fun CueAdHocFxDto.toLookFxSpec() = LookFxSpec(
    fxType = fxType,
    family = family,
    attribute = attribute,
    cycle = cycle,
    blendMode = blendMode,
    order = order,
    phaseOffset = phaseOffset,
    elementMode = elementMode,
    elementFilter = elementFilter,
    timing = timing,
    parameters = parameters,
    speedMasterUuid = speedMasterUuid,
    rateSpeedMasterUuid = rateSpeedMasterUuid,
    ownBpm = ownBpm,
    amount = amount,
    direction = direction,
    runs = runs,
    spread = spread,
    wings = wings,
    segments = segments,
    parts = parts,
    spreadUnit = spreadUnit,
    cycleUnit = cycleUnit,
    start = start,
)

/**
 * Edits running effect `fxId` in place from `from`'s settings to `to`'s, phase kept, answering the
 * instance running now (an edit can swap it), or null when the edit was refused or the effect is gone
 * — `routes.alignFx`, handed in so `fx/` does not import `routes/`.
 */
fun interface FxAligner {
    fun align(state: State, fxId: Long, from: FxSettingsSnapshot, to: FxSettingsSnapshot): FxInstance?
}

/** What a loose press did: the cue's name, and whether it brought the cue on. */
internal data class LoosePress(val cueName: String, val acquired: CueHolds.Acquired)

/**
 * Take a loose hold on cue [cueId] — every loose door's one path (`/cues/{id}/apply`, `apply_cue`, a
 * busk cue pad, `FireCue`, a reload's carry). Built as a GO builds it, with no entry: its events fire
 * under its name, its timers start (cue model plan §3.4) and it sets its speed masters. Null when the
 * cue does not exist; the caller has already checked it is the current project's.
 */
internal fun CueHolds.takeLooseCue(
    state: State,
    cueId: Int,
    fireEvents: Boolean = true,
    scope: CoroutineScope = kotlinx.coroutines.GlobalScope,
    setTempo: Boolean = true,
): LoosePress? {
    val data = org.jetbrains.exposed.v1.jdbc.transactions.transaction(state.database) {
        uk.me.cormack.lighting7.models.DaoCue.findById(cueId)?.let { buildCueGoData(it, null) }
    } ?: return null
    val press = LoosePress(data.cueName, takeLoose(state, data, scope, fireEvents))
    // A press brings the cue on as a GO does, so it sets its masters as a GO does (S16); a reload does not.
    if (setTempo) speedMasters.setCueTempos(data.cueLabel, data.goSpeedMasters)
    return press
}

/**
 * A loose press's toggle (D11): let [cueId]'s loose hold go when it has one, else take one. Answers
 * whether the press put it on, or null when the cue does not exist.
 */
internal fun CueHolds.toggleLooseCue(state: State, cueId: Int, scope: CoroutineScope = kotlinx.coroutines.GlobalScope): Pair<Boolean, Int>? =
    if (looseHeld(cueId)) {
        false to dropLoose(state, cueId).fxRemoved
    } else {
        takeLooseCue(state, cueId, scope = scope)?.let { true to it.acquired.fxCount }
    }

/** Whether a fade has this effect above nothing at [nowMs]. */
internal fun FxInstance.isSeen(nowMs: Long): Boolean = envelope.at(nowMs) > 0.0

/** A GO's effects: those that grow over its fade, those that shrink over it, and those that run on as they are, by the incoming cue's. */
internal class FxChange(val arriving: List<FxInstance>, val leaving: List<FxInstance>, val shared: List<FxInstance>)

/** Whether a cue fires this effect later, on a delay or an interval, at full and never handed on by a GO. */
internal val CueAdHocFxDto.isTimed: Boolean get() = delayMs != null || intervalMs != null

/** One effect a cue runs: its stored effect's uuid, the layer it came through (none for an ad-hoc one), its target and property. */
internal data class CueFxKey(val uuid: java.util.UUID?, val layerId: Int?, val target: FxTargetRef, val attribute: String)

internal fun FxInstance.cueFxKey() = CueFxKey(layerFxUuid, cueLayerId, target.targetRef, target.attribute)

/** One layer effect a cue's cook names: its layer, its stored effect and its target. */
internal typealias CookedLayerFx = Triple<CookLayer, StoredFx, FxTargetsRef>

/** A [CookedLayerFx] by its layer's row id, so a change to the cue's own layer is not one to its Look. */
internal data class LayerFxKey(val layerId: Int, val effect: StoredFx, val target: FxTargetsRef)

/** The untimed ones of these, as keys: timed layers' effects are fired, never spawned on GO. */
private fun List<CookedLayerFx>.keys(): Set<LayerFxKey> =
    filter { (layer, _, _) -> !layer.isTimed }.mapTo(HashSet()) { (layer, effect, target) -> LayerFxKey(layer.layerId, effect, target) }
