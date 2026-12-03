package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.me.cormack.lighting7.dmx.EasingCurve
import java.util.concurrent.ConcurrentHashMap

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
 * effects is the fade's two cues: [cancel] treats their effects as it treats their rows, snapping the
 * outgoing cue's off and pinning the incoming cue's at full.
 *
 * The driver keeps its own per-stack table rather than living in the manager's active-stack
 * entry, because that entry is *replaced wholesale* on every activation while a fade cancelled
 * by that same activation still has assignments to drop — see [cancel].
 *
 * A GO on a stack whose release is running takes the release out of that table ([detachRelease]):
 * it runs on to its end beside the GO's fade, still the stack's for [fadingCuesOf], [isReleasing],
 * [forgetOutgoing] and a [cancel] that does not keep releases.
 *
 * A release can be paced by another stack's GO fade over the same time and curve ([startRelease]'s
 * `pacedBy`): that fade's loop ticks the release's cues in the same update as its own, as one going-out
 * side with its outgoing cue ([CueAssignmentResolver.Handover]), so a level held on both sides of the
 * GO stays steady. Should the GO fade be cancelled or detached first, the release goes on alone from
 * the same clock.
 */
internal class CueCrossfadeDriver(
    private val fxEngine: FxEngine,
) {
    /**
     * A stack's in-flight fade.
     *
     * @property outgoingCueId the cue being faded out, held until the fade ends so a
     *   cancellation can drop its Layer 4 assignments — end-of-fade would have removed them.
     *   Cleared on normal completion so a later activation doesn't double-drop, and by
     *   [forgetOutgoing] when the cue comes back on.
     * @property incomingCueId the cue being faded in, read each tick for the same reason.
     */
    private class Fade(val stackId: Int) {
        @Volatile var job: Job? = null

        @Volatile var outgoingCueId: Int? = null

        @Volatile var incomingCueId: Int? = null

        /** The weight this fade last gave [incomingCueId]. */
        @Volatile var incomingWeight: Double = 0.0

        /** The weight [incomingCueId] rises from: 0, or where a release had taken it to. */
        @Volatile var incomingFrom: Double = 0.0

        /** The clock reading the fade's progress is measured from. */
        @Volatile var startedAtMs: Long = 0L

        var durationMs: Long = 0L

        var easingCurve: EasingCurve = EasingCurve.LINEAR

        /** Releases this GO fade ticks with its own cues ([startRelease]'s `pacedBy`). Guarded by the fade. */
        val riders: MutableSet<Fade> = HashSet()

        /** Set, under the fade's monitor, once it has ended or let its riders go on alone. */
        var ridersGone: Boolean = false

        /** Whether this fade's last tick published a [CueAssignmentResolver.Handover]. Its loop's own. */
        var handingOver: Boolean = false

        /** Where a release launches its own loop, should its pacer let it go. */
        var scope: CoroutineScope? = null

        /**
         * A stop's release ([startRelease]): each cue it takes out, with the weight it fades from. Every
         * one is outgoing — dropped at the end, by [cancel], or taken out by [forgetOutgoing].
         */
        val releasing: MutableMap<Int, Double> = ConcurrentHashMap()
    }

    private val fades = ConcurrentHashMap<Int, Fade>()

    /** Releases a GO took out of [fades] ([detachRelease]), each running on to its end. */
    private val detached: MutableSet<Fade> = ConcurrentHashMap.newKeySet()

    /** Told when a release runs to its end — not when one is cancelled — so its stack gives up its rank. */
    @Volatile var onReleaseEnded: (stackId: Int) -> Unit = {}

    /**
     * Start a fade on [stackId], replacing any in-flight one.
     *
     * The caller is expected to have called [cancel] already — activation has other teardown
     * to interleave — so this only installs the new fade. [incomingFrom] is the weight the incoming
     * cue's rows stand at, which it rises from.
     */
    fun start(
        stackId: Int,
        outgoingCueId: Int?,
        incomingCueId: Int?,
        durationMs: Long,
        easingCurve: EasingCurve,
        scope: CoroutineScope,
        incomingFrom: Double = 0.0,
    ) {
        val fade = Fade(stackId)
        fade.startedAtMs = System.currentTimeMillis()
        fade.durationMs = durationMs
        fade.easingCurve = easingCurve
        // Recorded before the launch: the coroutine clears it on completion, and a fade short
        // enough to finish on another thread first must not have its clear overwritten.
        fade.outgoingCueId = outgoingCueId
        fade.incomingCueId = incomingCueId
        fade.incomingFrom = incomingFrom
        fade.incomingWeight = incomingFrom
        // LAZY so the fade is fully published — entry *and* job — before a tick of it can run.
        // Started eagerly, a concurrent [cancel] could read `job == null`, cancel nothing, and
        // leave an orphaned fade to run to completion and pin a cue the newer transition has
        // already superseded back to weight 1.0.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runFade(fade)
            fade.outgoingCueId = null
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
     * release starts on that fade's clock and is ticked by its loop; otherwise it runs on its own from now.
     */
    fun startRelease(
        stackId: Int,
        fromWeights: Map<Int, Double>,
        durationMs: Long,
        easingCurve: EasingCurve,
        scope: CoroutineScope,
        pacedBy: Int? = null,
    ) {
        val fade = Fade(stackId)
        fade.releasing.putAll(fromWeights)
        fade.durationMs = durationMs
        fade.easingCurve = easingCurve
        fade.scope = scope
        fades[stackId] = fade
        val pacer = pacedBy?.let { fades[it] }
            ?.takeIf { it.releasing.isEmpty() && it.durationMs == durationMs && it.easingCurve == easingCurve }
        val paced = pacer != null && synchronized(pacer) {
            if (pacer.ridersGone) return@synchronized false
            fade.startedAtMs = pacer.startedAtMs
            pacer.riders += fade
            true
        }
        if (!paced) {
            fade.startedAtMs = System.currentTimeMillis()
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
        for (cueId in fade.releasing.keys) fxEngine.cueLayer.removeAssignments(cueId)
        fade.releasing.clear()
        val ended = synchronized(detached) { fades.remove(fade.stackId, fade) || detached.remove(fade) }
        if (ended) releaseEnded(fade.stackId)
    }

    /**
     * [pacer] stops ticking its riders: each goes on alone from the clock it shared, or, when [pacer]
     * has just run to its end, ends with it. Null when the riders have already gone.
     */
    private fun letRidersGo(pacer: Fade): List<Fade>? {
        val riders = synchronized(pacer) {
            if (pacer.ridersGone) return null
            pacer.ridersGone = true
            pacer.riders.toList().also { pacer.riders.clear() }
        }
        if (riders.isNotEmpty()) fxEngine.cueLayer.endHandover(pacer.stackId)
        return riders
    }

    /** A release of [stackId]'s has ended: tell [onReleaseEnded] once none is left running. */
    private fun releaseEnded(stackId: Int) {
        if (!isReleasing(stackId)) onReleaseEnded(stackId)
    }

    private fun detachedOf(stackId: Int): List<Fade> = detached.filter { it.stackId == stackId }

    /** The cues [stackId]'s fades are taking out: a GO fade's outgoing cue, and every cue of its releases. */
    fun fadingCuesOf(stackId: Int): Set<Int> = buildSet {
        fades[stackId]?.let { fade ->
            fade.outgoingCueId?.let(::add)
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
        val fade = fades.remove(stackId) ?: return null
        fade.job?.cancel()
        letRidersGo(fade)?.forEach(::launchRelease)
        return InFlight(outgoingCueId = fade.outgoingCueId)
    }

    /** What a GO fade was taking out, as [detach] took it; its incoming cue is the stack's live one. */
    data class InFlight(val outgoingCueId: Int?)

    /**
     * Cancel [stackId]'s in-flight fade, if any. Its outgoing cue's Layer 4 rows are dropped and its
     * fading effects removed — otherwise they'd linger past the cancellation, the rows frozen at
     * whatever weight the fade had reached and the effects running on to 0 under a stack that has
     * moved on — unless [isHeld] says a hold has it again, when its rows are pinned at full instead
     * (its effects were taken back by that hold). Its incoming cue's rows and effects are pinned at
     * full, so a cue another hold keeps live is not left part-faded by a stack that stopped or moved on.
     *
     * [returning] is the cue the cancelling GO is about to bring on: if that is the outgoing cue — a
     * GO BACK or GO TO mid-fade — its rows go as before but its effects are left for the acquire to
     * take back, phase intact.
     *
     * Releases a GO detached ([detachRelease]) are cut short too, unless [keepReleases].
     */
    fun cancel(stackId: Int, isHeld: (Int) -> Boolean, returning: Int? = null, keepReleases: Boolean = false) {
        val cut = synchronized(detached) {
            val releases = if (keepReleases) emptyList() else detachedOf(stackId).filter { detached.remove(it) }
            releases + listOfNotNull(fades.remove(stackId))
        }
        for (fade in cut) cancelFade(fade, isHeld, returning)
    }

    private fun cancelFade(fade: Fade, isHeld: (Int) -> Boolean, returning: Int?) {
        fade.job?.cancel()
        letRidersGo(fade)?.forEach(::launchRelease)
        // Mutating the removed entry is harmless: the coroutine's own clear writes to the same
        // orphaned object, and nothing reads it again.
        fade.outgoingCueId?.let { cueId ->
            if (isHeld(cueId)) {
                fxEngine.cueLayer.updateFadeWeights(mapOf(cueId to 1.0))
            } else {
                fxEngine.cueLayer.removeAssignments(cueId)
                if (cueId != returning) fxEngine.retireLeaving { it.cueId == cueId }
            }
        }
        fade.outgoingCueId = null
        for (cueId in fade.releasing.keys) {
            if (isHeld(cueId)) {
                fxEngine.cueLayer.updateFadeWeights(mapOf(cueId to 1.0))
            } else {
                fxEngine.cueLayer.removeAssignments(cueId)
                if (cueId != returning) fxEngine.retireLeaving { it.cueId == cueId }
            }
        }
        fade.releasing.clear()
        fade.incomingCueId?.let { cueId ->
            fxEngine.cueLayer.updateFadeWeights(mapOf(cueId to 1.0))
            fxEngine.settleFx(fxEngine.cueFx(cueId))
        }
        fade.incomingCueId = null
    }

    /**
     * Take [cueId] out of every fade that is fading it out — it is on again ([CueHolds.acquire]),
     * and its new holder owns its rows and their weight from here, and takes back the effects that
     * fade was shrinking.
     */
    fun forgetOutgoing(cueId: Int) {
        for (fade in fades.values + detached) {
            if (fade.outgoingCueId == cueId) fade.outgoingCueId = null
            fade.releasing.remove(cueId)
        }
    }

    /** The weight a fade in flight is bringing [cueId] in at, or null when none is. */
    fun incomingWeight(cueId: Int): Double? = fades.values.firstOrNull { it.incomingCueId == cueId }?.incomingWeight

    private suspend fun runFade(fade: Fade) {
        while (true) {
            val progress = progressOf(fade)
            val easedProgress = fade.easingCurve.apply(progress)

            // Single atomic update so the engine only republishes once per tick even when both
            // cues, and any release it paces, contributed Layer 4.
            val outgoingCueId = fade.outgoingCueId
            val incomingCueId = fade.incomingCueId
            val incomingWeight = fade.incomingFrom + (1.0 - fade.incomingFrom) * easedProgress
            val riding = synchronized(fade) { fade.riders.flatMap { it.releasing.entries }.associate { it.key to it.value } }
            val updates = buildMap {
                if (outgoingCueId != null) put(outgoingCueId, 1.0 - easedProgress)
                if (incomingCueId != null) put(incomingCueId, incomingWeight)
                for ((cueId, from) in riding) put(cueId, from * (1.0 - easedProgress))
            }
            fade.incomingWeight = incomingWeight
            if (riding.isEmpty() && !fade.handingOver) {
                fxEngine.cueLayer.updateFadeWeights(updates)
            } else {
                // The cues it takes out go as one side with its own outgoing cue, so their weights
                // need not sum to 1 for a level both sides hold to stay steady. Once a cut or a GO
                // has taken them all out, the handover ends and the fade goes on by its weights.
                val outgoingFrom = if (outgoingCueId != null) riding + (outgoingCueId to 1.0) else riding
                val handover = if (riding.isEmpty()) null
                else CueAssignmentResolver.Handover(easedProgress, incomingCueId, fade.incomingFrom, outgoingFrom)
                fxEngine.cueLayer.updateHandover(fade.stackId, updates, handover)
                fade.handingOver = handover != null
            }

            if (progress >= 1.0) break
            delay(CROSSFADE_TICK_MS)
        }

        // Fade complete — drop outgoing Layer 4 contributions and pin incoming to 1.0, then end the
        // releases it paced, which its last tick took to 0.
        fade.outgoingCueId?.let { fxEngine.cueLayer.removeAssignments(it) }
        fade.incomingCueId?.let { fxEngine.cueLayer.updateFadeWeights(mapOf(it to 1.0)) }
        letRidersGo(fade)?.forEach(::endRelease)
    }

    private suspend fun runRelease(fade: Fade) {
        while (true) {
            val progress = progressOf(fade)
            val remaining = 1.0 - fade.easingCurve.apply(progress)
            val updates = fade.releasing.mapValues { (_, from) -> from * remaining }
            if (updates.isNotEmpty()) fxEngine.cueLayer.updateFadeWeights(updates)
            if (progress >= 1.0) break
            delay(CROSSFADE_TICK_MS)
        }
    }

    private fun progressOf(fade: Fade): Double =
        ((System.currentTimeMillis() - fade.startedAtMs).toDouble() / fade.durationMs).coerceIn(0.0, 1.0)

    companion object {
        /** Tick interval for crossfade envelope updates (≈60fps). */
        const val CROSSFADE_TICK_MS = 16L
    }
}
