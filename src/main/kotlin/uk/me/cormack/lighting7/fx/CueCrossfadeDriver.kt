package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.me.cormack.lighting7.dmx.EasingCurve
import java.util.concurrent.ConcurrentHashMap

/**
 * The instant a GO's fades start from, so that its effects and its rows go together: by the wall clock, which
 * [FxEnvelope] reads, and by the crossfades' own, which only a test sets apart.
 */
class FadeStart(val wallMs: Long, val crossfadeMs: Long)

/**
 * Drives a GO's crossfade between an outgoing and an incoming cue, one fade per stack.
 *
 * Each tick, the per-cue fade weight is ticked through [CueAssignmentLayer.updateFadeWeights]
 * — outgoing from 1→0, incoming from 0→1 — so sliders / colours / positions blend
 * symmetrically rather than snap-cutting. When the fade completes, outgoing Layer 4 is
 * dropped via [CueAssignmentLayer.removeAssignments] and incoming weight is pinned at 1.0.
 *
 * Which side of a fade is real is the hold registry's call ([CueHolds], cue model plan §3.4): the
 * manager hands this only an incoming cue its GO brought on and an outgoing cue its GO took off. An
 * incoming cue already held elsewhere starts at 1 and is not handed over; an outgoing cue still held
 * elsewhere stays at 1 and is not handed over either. A cue the registry brings back on while it is
 * still fading out here is taken out of the fade ([forgetOutgoing]), which is why a fade reads its
 * two cues afresh on every tick.
 *
 * Effects fade by size with the cue (effects plan D1), but not by this loop: [CueHolds] gives each
 * instance an envelope that ramps on the clock over the same time and curve ([FxEnvelope]) — the
 * outgoing cue's shrinking to nothing, after which the engine removes them, the incoming cue's growing
 * from nothing — and the envelope is a factor of the effect's weight after the blend (P3), so an
 * `OVERRIDE` effect fades into what is underneath rather than towards 0. What this class keeps for the
 * effects is whose they are, the fade's cues and its [Fade.leavingFx]: [cancel] snaps off what is going
 * out and leaves the incoming cue's to the caller.
 *
 * A GO with a fade of its own during a fade does not cancel it but [interrupt]s it: what the stack shows is
 * kept as its [StageHold], which is then the new fade's outgoing side, while the effects of the cues it stood
 * for go on down from where they are ([Fade.leavingFx]).
 *
 * The driver keeps its own per-stack table rather than living in the manager's active-stack
 * entry, because that entry is *replaced wholesale* on every activation while a fade cancelled
 * by that same activation still has assignments to drop — see [cancel].
 *
 * A GO on a stack whose release is running takes the release out of that table ([detachRelease]):
 * it runs on to its end beside the GO's fade, still the stack's for [fadingCuesOf], [isReleasing],
 * [forgetOutgoing] and a [cancel] that does not keep releases.
 *
 * Each tick also says which cues are going out, so an incoming cue's HTP levels cross with whatever goes
 * out as it comes in, from this stack or another ([CueCrossings]).
 *
 * A release can be paced by another stack's GO fade over the same time and curve ([startRelease]'s
 * `pacedBy`): that fade's loop ticks the release's cues in the same update as its own, so the two ramps
 * never read the clock apart. Should the GO fade be cancelled or detached first, the release goes on
 * alone from the same clock.
 *
 * A GO whose cue has transition lanes plays a [TransitionPlan]: its fade lasts the plan's length on the plan's
 * own curves, and each (target, family) moves on its own slot ([CueFades]). A release it paces rides the same
 * plan, on the slots the plan has for released stacks, and keeps to it if it goes on alone.
 *
 * A tick reads its cues and writes their weights under the publish lock, and so does whatever takes a cue out
 * of a fade ([stop], [forgetOutgoing]): once it has, no tick under way moves that cue.
 */
internal class CueCrossfadeDriver(
    private val fxEngine: FxEngine,
    private val clock: () -> Long,
) {
    /**
     * A stack's in-flight fade.
     *
     * @property outgoingCueId the cue or [StageHold] being faded out, held until the fade ends so a
     *   cancellation can drop its Layer 4 assignments — end-of-fade would have removed them.
     *   Cleared on normal completion so a later activation doesn't double-drop, and by
     *   [forgetOutgoing] when the cue comes back on.
     * @property incomingCueId the cue being faded in, read each tick for the same reason.
     */
    private class Fade(val stackId: Int) {
        @Volatile var job: Job? = null

        @Volatile var outgoingCueId: Int? = null

        @Volatile var incomingCueId: Int? = null

        /** Cues whose rows a stage hold has taken in and whose effects are still going out beside it. */
        val leavingFx: MutableSet<Int> = ConcurrentHashMap.newKeySet()

        /** The weight this fade last gave [incomingCueId]. */
        @Volatile var incomingWeight: Double = 0.0

        /** The weight [incomingCueId] rises from: 0, or where a release had taken it to. */
        @Volatile var incomingFrom: Double = 0.0

        /** The clock reading the fade's progress is measured from. */
        @Volatile var startedAtMs: Long = 0L

        var durationMs: Long = 0L

        var easingCurve: EasingCurve = EasingCurve.LINEAR

        /** The lanes the fade plays, null for one that moves as one. */
        @Volatile var plan: TransitionPlan? = null

        /** Releases this GO fade ticks with its own cues ([startRelease]'s `pacedBy`). Guarded by the fade. */
        val riders: MutableSet<Fade> = HashSet()

        /** Set, under the fade's monitor, once it has ended or let its riders go on alone. */
        var ridersGone: Boolean = false

        /** Where a release launches its own loop, should its pacer let it go. */
        var scope: CoroutineScope? = null

        /**
         * A stop's release ([startRelease]): each cue it takes out, with the weight it fades from. Every
         * one is outgoing — dropped at the end, by [cancel], or taken out by [forgetOutgoing].
         */
        val releasing: MutableMap<Int, Double> = ConcurrentHashMap()

        /** How much of the shared fade was left when this release joined its pacer: its cues go down over that. */
        @Volatile var leftAtJoin: Double = 1.0

        /** Where each releasing cue is with [left] of the fade to go, or at [frame] of its [plan]. */
        fun releaseMoves(left: Double, frame: TransitionPlan.Frame?): List<CueFades.Move> {
            val kept = if (leftAtJoin <= 0.0) 0.0 else (left / leftAtJoin).coerceIn(0.0, 1.0)
            return releasing.map { (cueId, from) ->
                CueFades.Move(cueId, leaves = true, from * kept, from, progress = 1.0 - kept, frame, released = true)
            }
        }
    }

    private val fades = ConcurrentHashMap<Int, Fade>()

    fun startNow(): FadeStart = FadeStart(System.currentTimeMillis(), clock())

    /** Releases a GO took out of [fades] ([detachRelease]), each running on to its end. */
    private val detached: MutableSet<Fade> = ConcurrentHashMap.newKeySet()

    /** Told when a release runs to its end — not when one is cancelled — so its stack gives up its rank. */
    @Volatile var onReleaseEnded: (stackId: Int) -> Unit = {}

    /**
     * Start a fade on [stackId], replacing any in-flight one.
     *
     * The caller is expected to have called [cancel] already — activation has other teardown
     * to interleave — so this only installs the new fade. [incomingFrom] is the weight the incoming
     * cue's rows stand at, which it rises from. [leavingFx] are cues of which only effects are going out.
     * With a [plan] the fade plays its lanes, [durationMs] being its length. [startedAtMs] is by this driver's clock.
     */
    fun start(
        stackId: Int,
        outgoingCueId: Int?,
        incomingCueId: Int?,
        durationMs: Long,
        easingCurve: EasingCurve,
        scope: CoroutineScope,
        incomingFrom: Double = 0.0,
        leavingFx: Set<Int> = emptySet(),
        plan: TransitionPlan? = null,
        startedAtMs: Long = clock(),
    ) {
        val fade = Fade(stackId)
        fade.startedAtMs = startedAtMs
        fade.durationMs = durationMs
        fade.easingCurve = easingCurve
        // Recorded before the launch: the coroutine clears it on completion, and a fade short
        // enough to finish on another thread first must not have its clear overwritten.
        fade.outgoingCueId = outgoingCueId
        fade.incomingCueId = incomingCueId
        fade.incomingFrom = incomingFrom
        fade.incomingWeight = incomingFrom
        fade.leavingFx.addAll(leavingFx)
        fade.plan = plan
        fxEngine.cueLayer.locked {
            if (plan != null) fxEngine.cueLayer.installPlan(plan)
            fxEngine.cueLayer.markFades(listOfNotNull(incomingCueId))
        }
        // LAZY so the fade is fully published — entry *and* job — before a tick of it can run.
        // Started eagerly, a concurrent [cancel] could read `job == null`, cancel nothing, and
        // leave an orphaned fade to run to completion and pin a cue the newer transition has
        // already superseded back to weight 1.0.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runFade(fade)
        }
        fade.job = job
        fades[stackId] = fade
        job.start()
    }

    /**
     * Start [stackId]'s release (busk-stack plan §3 "Release"): every cue of [fromWeights] ramped from
     * its weight to 0 over [durationMs], as w₀ × (1 − eased), and its rows dropped at the end. A cue with
     * no rows (an effects-only one, its effects shrinking on their own ramps) is held all the same, so
     * the stack keeps its rank until they have gone ([onReleaseEnded]). Replaces any fade the stack has,
     * which the caller has already [detach]ed.
     *
     * With [pacedBy], a stack whose GO fade is running over the same [durationMs] and [easingCurve], the
     * release joins that fade's clock and is ticked by its loop, going down from where it stands over what
     * is left of it, as one whose GO fade plays a [TransitionPlan] always does; otherwise it runs on its own from [startedAtMs],
     * on the [plan] of a GO that has lanes and no fade of its own to pace it.
     */
    fun startRelease(
        stackId: Int,
        fromWeights: Map<Int, Double>,
        durationMs: Long,
        easingCurve: EasingCurve,
        scope: CoroutineScope,
        pacedBy: Int? = null,
        plan: TransitionPlan? = null,
        startedAtMs: Long = clock(),
    ) {
        val fade = Fade(stackId)
        fade.startedAtMs = startedAtMs
        fade.releasing.putAll(fromWeights)
        fade.durationMs = durationMs
        fade.easingCurve = easingCurve
        fade.scope = scope
        fades[stackId] = fade
        val pacer = pacedBy?.let { fades[it] }
            ?.takeIf { it.releasing.isEmpty() && (it.plan != null || (it.durationMs == durationMs && it.easingCurve == easingCurve)) }
        val paced = pacer != null && fxEngine.cueLayer.locked {
            synchronized(pacer) {
                if (pacer.ridersGone) return@synchronized false
                fade.startedAtMs = pacer.startedAtMs
                fade.leftAtJoin = 1.0 - easedProgressOf(pacer)
                fade.plan = pacer.plan
                fxEngine.cueLayer.markFades(fromWeights.keys, frameOf(pacer))
                pacer.riders += fade
                true
            }
        }
        if (!paced) {
            fxEngine.cueLayer.locked {
                fade.plan = plan
                if (plan != null) fxEngine.cueLayer.installPlan(plan)
                fxEngine.cueLayer.markFades(fromWeights.keys)
            }
            launchRelease(fade)
        }
    }

    /** Run [fade]'s release on its own clock, from [Fade.startedAtMs]. */
    private fun launchRelease(fade: Fade) {
        val job = fade.scope!!.launch(start = CoroutineStart.LAZY) {
            runRelease(fade)
            endRelease(fade)
        }
        fade.job = job
        job.start()
    }

    /** [fade]'s release has run to its end: its rows go, and its stack hears of it once no release is left. */
    private fun endRelease(fade: Fade) {
        fxEngine.cueLayer.locked {
            for (cueId in fade.releasing.keys) fxEngine.cueLayer.removeAssignments(cueId)
            fade.releasing.clear()
            planPlayed(fade)
        }
        val ended = synchronized(detached) { fades.remove(fade.stackId, fade) || detached.remove(fade) }
        if (ended) releaseEnded(fade.stackId)
    }

    /**
     * [pacer] stops ticking its riders: each goes on alone from the clock it shared, or, when [pacer]
     * has just run to its end, ends with it. Null when the riders have already gone.
     */
    private fun letRidersGo(pacer: Fade): List<Fade>? = synchronized(pacer) {
        if (pacer.ridersGone) return@synchronized null
        pacer.ridersGone = true
        pacer.riders.toList().also { pacer.riders.clear() }
    }

    /** [fade] is over or cut short: its lanes go once no other fade plays them. Under the publish lock. */
    private fun planPlayed(fade: Fade) {
        val plan = fade.plan ?: return
        fade.plan = null
        if ((fades.values + detached).none { it.plan === plan }) fxEngine.cueLayer.dropPlan(plan)
    }

    /** A release of [stackId]'s has ended: tell [onReleaseEnded] once none is left running. */
    private fun releaseEnded(stackId: Int) {
        if (!isReleasing(stackId)) onReleaseEnded(stackId)
    }

    private fun detachedOf(stackId: Int): List<Fade> = detached.filter { it.stackId == stackId }

    /** The cues [stackId]'s fades are taking out: a GO fade's outgoing cue or hold and its leaving effects' cues, and every cue of its releases. */
    fun fadingCuesOf(stackId: Int): Set<Int> = buildSet {
        fades[stackId]?.let { fade ->
            fade.outgoingCueId?.let(::add)
            addAll(fade.leavingFx)
            addAll(fade.releasing.keys)
        }
        for (fade in detachedOf(stackId)) addAll(fade.releasing.keys)
    }

    /** Whether [stackId] has a release running, detached or not. */
    fun isReleasing(stackId: Int): Boolean =
        fades[stackId]?.releasing?.isNotEmpty() == true || detachedOf(stackId).any { it.releasing.isNotEmpty() }

    /**
     * Take [stackId]'s running release out of the stack's slot, for a GO to start its own fade beside
     * it: its cues ramp on to 0 on their own clock and are dropped at its end. A cue the GO brings
     * back on leaves the release through [forgetOutgoing]. Does nothing when the stack has no release
     * in its slot.
     */
    fun detachRelease(stackId: Int) {
        synchronized(detached) {
            val fade = fades[stackId]?.takeIf { it.releasing.isNotEmpty() } ?: return
            if (fades.remove(stackId, fade)) detached += fade
        }
    }

    /**
     * What [stackId]'s in-flight GO fade is moving, taken off the stack with its job stopped and its
     * cues' weights left where they stand, for a stop to release from there. Null when it has none.
     */
    fun detach(stackId: Int): InFlight? {
        val cut = stop(fades.remove(stackId) ?: return null)
        return InFlight(outgoingCueId = cut.outgoingCueId, leavingFx = cut.leavingFx)
    }

    /** The cues a fade was moving as [stop] took them from it. */
    private class Cut(val outgoingCueId: Int?, val incomingCueId: Int?, val releasing: Set<Int>, val leavingFx: Set<Int>)

    /** Stop [fade], already off its stack, and take its cues from it, their weights left where they stand. */
    private fun stop(fade: Fade): Cut {
        fade.job?.cancel()
        letRidersGo(fade)?.forEach(::launchRelease)
        return fxEngine.cueLayer.locked {
            Cut(fade.outgoingCueId, fade.incomingCueId, fade.releasing.keys.toSet(), fade.leavingFx.toSet()).also {
                fade.outgoingCueId = null
                fade.incomingCueId = null
                fade.releasing.clear()
                fade.leavingFx.clear()
                planPlayed(fade)
            }
        }
    }

    /** What a GO fade was taking out, as [detach] took it; its incoming cue is the stack's live one. */
    data class InFlight(val outgoingCueId: Int?, val leavingFx: Set<Int> = emptySet())

    /** Whether [stackId] has a GO fade running, which a GO would [interrupt]. */
    fun isCrossing(stackId: Int): Boolean = fades[stackId]?.let { fade ->
        // The last lane can be an effect's, whose cue's rows are all the way in.
        val comingIn = fade.incomingWeight < 1.0 || (fade.plan != null && progressOf(fade) < 1.0)
        fade.outgoingCueId != null || fade.leavingFx.isNotEmpty() || (fade.incomingCueId != null && comingIn)
    } ?: false

    /**
     * What [interrupt] left of the fade it cut: the stage hold now standing for its rows, null when it had
     * none, and the cues whose effects are still going out. [liveRows] and [liveStomp] are what the stack's
     * live cue had published, for a GO that fails to put back.
     */
    class Interrupted(
        val holdId: Int?,
        val leavingFx: Set<Int>,
        val liveRows: List<CueAssignmentResolver.Assignment>,
        val liveStomp: LayerStompSuppression,
    )

    /**
     * Cut [stackId]'s GO fade for another GO to start from what the stage shows: the rows of every cue the
     * stack has on, [liveCueId] and those its releases are taking down included, become its [StageHold], and
     * their effects stay where they stand. The caller starts the new fade from the answer; until it does the
     * hold is this stack's outgoing side, for a rank change or a [cancel] to find.
     *
     * A cue some other hold keeps ([isHeld], or [liveIsShared] for the live one) goes to full instead. With
     * [liveReturns] the GO is onto the live cue again, whose rows stay at 0 for the new fade to raise.
     * [movedHeads] are the heads Move in dark set for the live cue and still holds.
     */
    fun interrupt(
        stackId: Int,
        liveCueId: Int,
        liveIsShared: Boolean,
        liveReturns: Boolean,
        isHeld: (Int) -> Boolean,
        movedHeads: Set<String> = emptySet(),
    ): Interrupted {
        val cut = synchronized(detached) {
            detachedOf(stackId).filter { detached.remove(it) } + listOfNotNull(fades.remove(stackId))
        }
        val going = LinkedHashSet<Int>()
        for (fade in cut.map(::stop)) {
            fade.outgoingCueId?.let(going::add)
            going += fade.releasing
            going += fade.leavingFx
        }
        going -= liveCueId
        val (kept, leaving) = going.partition(isHeld)
        val held = fxEngine.cueLayer.holdStage(
            stackId, if (liveIsShared) leaving.toSet() else leaving.toSet() + liveCueId, liveCueId,
            keepLive = liveReturns && !liveIsShared, movedHeads,
        )
        for (cueId in if (liveIsShared) kept + liveCueId else kept) {
            fxEngine.cueLayer.updateFadeWeights(mapOf(cueId to 1.0))
            fxEngine.settleFx(fxEngine.cueFx(cueId))
        }
        val leavingFx = leaving.filterTo(HashSet()) { fxEngine.leavingCueFx(it).isNotEmpty() }
        fades[stackId] = Fade(stackId).apply {
            outgoingCueId = held.holdId
            this.leavingFx += leavingFx
        }
        return Interrupted(held.holdId, leavingFx, held.liveRows, held.liveStomp)
    }

    /**
     * Cancel [stackId]'s in-flight fade, if any. Its outgoing cue's Layer 4 rows are dropped and its
     * fading effects removed — otherwise they'd linger past the cancellation, the rows frozen at
     * whatever weight the fade had reached and the effects running on to 0 under a stack that has
     * moved on — unless [isHeld] says a hold has it again, when its rows are pinned at full instead
     * (its effects were taken back by that hold). Its incoming cue's rows are pinned at full, so a cue
     * another hold keeps live is not left part-faded by a stack that stopped or moved on.
     *
     * Answers that incoming cue, whose effects stand where they are: the caller settles those that stay once
     * it has let its hold go, so one still waiting to start is not seen on its way off.
     *
     * [returning] is the cue the cancelling GO is about to bring on: if that is the outgoing cue — a
     * GO BACK or GO TO mid-fade — its rows go as before but its effects are left for the acquire to
     * take back, phase intact.
     *
     * Releases a GO detached ([detachRelease]) are cut short too, unless [keepReleases].
     */
    fun cancel(stackId: Int, isHeld: (Int) -> Boolean, returning: Int? = null, keepReleases: Boolean = false): Int? {
        val cut = synchronized(detached) {
            val releases = if (keepReleases) emptyList() else detachedOf(stackId).filter { detached.remove(it) }
            releases + listOfNotNull(fades.remove(stackId))
        }
        return cut.map(::stop).onEach { cancelled(it, isHeld, returning) }.firstNotNullOfOrNull { it.incomingCueId }
    }

    private fun cancelled(fade: Cut, isHeld: (Int) -> Boolean, returning: Int?) {
        for (cueId in listOfNotNull(fade.outgoingCueId) + fade.releasing) {
            if (isHeld(cueId)) {
                fxEngine.cueLayer.updateFadeWeights(mapOf(cueId to 1.0))
            } else {
                fxEngine.cueLayer.removeAssignments(cueId)
                if (cueId != returning) fxEngine.retireLeaving { it.cueId == cueId }
            }
        }
        for (cueId in fade.leavingFx) if (cueId != returning && !isHeld(cueId)) fxEngine.retireLeaving { it.cueId == cueId }
        fade.incomingCueId?.let { fxEngine.cueLayer.updateFadeWeights(mapOf(it to 1.0)) }
    }

    /**
     * Take [cueId] out of every fade that is fading it out — it is on again ([CueHolds.acquire]),
     * and its new holder owns its rows and their weight from here, and takes back the effects that
     * fade was shrinking.
     */
    fun forgetOutgoing(cueId: Int) = fxEngine.cueLayer.locked {
        for (fade in fades.values + detached) {
            if (fade.outgoingCueId == cueId) fade.outgoingCueId = null
            fade.releasing.remove(cueId)
            fade.leavingFx.remove(cueId)
        }
    }

    /** Where a fade in flight has the cue it is bringing in, [cueId], or null when none is. */
    fun incomingMove(cueId: Int): CueFades.Move? = fades.values.firstOrNull { it.incomingCueId == cueId }?.let { fade ->
        incomingMove(cueId, fade, easedProgressOf(fade), frameOf(fade))
    }

    private fun incomingMove(cueId: Int, fade: Fade, eased: Double, frame: TransitionPlan.Frame?) =
        CueFades.Move(cueId, leaves = false, fade.incomingFrom + (1.0 - fade.incomingFrom) * eased, fade.incomingFrom, eased, frame)

    private suspend fun runFade(fade: Fade) {
        while (!tickFade(fade)) delay(CROSSFADE_TICK_MS)
        // End the releases it paced, which its last tick took to 0.
        letRidersGo(fade)?.forEach(::endRelease)
        fxEngine.cueLayer.locked { planPlayed(fade) }
    }

    /** One tick of [fade]; the one that finds it over drops what was going out and answers true. */
    private fun tickFade(fade: Fade): Boolean = fxEngine.cueLayer.locked {
        val progress = progressOf(fade)
        val easedProgress = easedProgressOf(fade, progress)
        val frame = frameOf(fade, progress)

        // Single atomic update so the engine only republishes once per tick even when both
        // cues, and any release it paces, contributed Layer 4.
        val outgoingCueId = fade.outgoingCueId
        val riders = synchronized(fade) { fade.riders.toList() }
        val moves = buildList {
            if (outgoingCueId != null) add(CueFades.Move(outgoingCueId, leaves = true, 1.0 - easedProgress, frame = frame, progress = easedProgress))
            fade.incomingCueId?.let { add(incomingMove(it, fade, easedProgress, frame)) }
            for (rider in riders) addAll(rider.releaseMoves(1.0 - easedProgress, frame))
        }
        val furthest = frame?.least ?: easedProgress
        fade.incomingWeight = fade.incomingFrom + (1.0 - fade.incomingFrom) * furthest
        fxEngine.cueLayer.advanceFades(moves)
        if (progress < 1.0) return@locked false

        if (outgoingCueId != null) fxEngine.cueLayer.removeAssignments(outgoingCueId)
        fade.outgoingCueId = null
        fade.leavingFx.clear()
        true
    }

    private suspend fun runRelease(fade: Fade) {
        while (!tickRelease(fade)) delay(CROSSFADE_TICK_MS)
    }

    private fun tickRelease(fade: Fade): Boolean = fxEngine.cueLayer.locked {
        val progress = progressOf(fade)
        fxEngine.cueLayer.advanceFades(fade.releaseMoves(1.0 - easedProgressOf(fade, progress), frameOf(fade, progress)))
        progress >= 1.0
    }

    private fun progressOf(fade: Fade): Double =
        if (fade.durationMs <= 0) 1.0 else ((clock() - fade.startedAtMs).toDouble() / fade.durationMs).coerceIn(0.0, 1.0)

    /** The instant of [fade]'s plan its clock is at, null with none; at its end once [progress] is. */
    private fun frameOf(fade: Fade, progress: Double = progressOf(fade)): TransitionPlan.Frame? = fade.plan?.let { plan ->
        plan.at(if (progress >= 1.0) plan.lengthMs else clock() - fade.startedAtMs)
    }

    /** [progress] on [fade]'s curve, exactly 1 at its end: [EasingCurve.SINE_IN] falls a hair short. */
    private fun easedProgressOf(fade: Fade, progress: Double = progressOf(fade)): Double =
        if (progress >= 1.0) 1.0 else fade.easingCurve.apply(progress)

    companion object {
        /** Tick interval for crossfade envelope updates (≈60fps). */
        const val CROSSFADE_TICK_MS = 16L
    }
}
