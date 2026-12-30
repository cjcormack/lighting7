package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.state.State

/**
 * How long each entry of a stack takes to go to from the one above it, as its list is stored: by entry id, for
 * the entries whose cue has transition lanes. Any other takes its cue's own fade. [ordered] is the stack's cue
 * entries in play order; the first is reached from the last where the stack [loop]s, else from nothing.
 *
 * A GO works its own length out against what is really on stage ([TransitionPlan]), which can differ. Reads the
 * running rig, so only for the current project, and cooks a cue only where a lane needs it. Must run inside a
 * transaction.
 */
internal fun stackTransitionLengths(
    state: State,
    ordered: List<CueEntryRef>,
    loop: Boolean,
    cues: Map<Int, DaoCue>,
): Map<Int, Long> {
    val laned = ordered.indices.filter { i -> cues[ordered[i].cueId]?.let { TransitionPlan.plays(it.transition) } == true }
    if (laned.isEmpty()) return emptyMap()
    fun above(index: Int): Int? = when {
        index > 0 -> ordered[index - 1].cueId
        loop -> ordered.last().cueId
        else -> null
    }

    val data = buildCueApplyDataForCues(laned.flatMapTo(HashSet()) { listOfNotNull(ordered[it].cueId, above(it)) })
    val cooked = HashMap<Int, CueComposer.FullCook>()
    fun cook(cueId: Int): CueComposer.FullCook? = data[cueId]?.let {
        cooked.getOrPut(cueId) { buildCombinedCueLayerCook(state, cueId, it, firedTimedLayerIds = emptySet(), priority = 0) }
    }
    fun runsFx(cueId: Int?): Boolean =
        cueId != null && (data[cueId]?.adHocFx.orEmpty().isNotEmpty() || cook(cueId)?.effects.orEmpty().isNotEmpty())

    val rig = TransitionPlan.Rig.of(state.show.fixtures)
    val lengths = HashMap<Int, Long>()
    for (index in laned) {
        val entry = ordered[index]
        val cue = data[entry.cueId] ?: continue
        val from = above(index)
        val change = TransitionPlan.Change(
            outgoing = from?.let(::cook)?.values?.rows.orEmpty(),
            incoming = cook(entry.cueId)?.values?.rows.orEmpty(),
            movesFx = runsFx(from) || runsFx(entry.cueId),
        )
        TransitionPlan.compile(cue.transition, cue.fadeDurationMs ?: 0L, cue.fadeCurve, change, rig)?.let { lengths[entry.entryId] = it.lengthMs }
    }
    return lengths
}
