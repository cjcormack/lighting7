package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionSpanDto
import uk.me.cormack.lighting7.state.State

/** How long an entry takes to go to, and when each kind it moves starts and ends, in the kinds' order. */
internal class StackTransition(val lengthMs: Long, val spans: List<TransitionSpanDto>)

/**
 * How each entry of a stack is gone to from the one above it, as its list is stored: by entry id, for
 * the entries whose cue has transition lanes. Any other takes its cue's own fade. [ordered] is the stack's cue
 * entries in play order; the first is reached from the last where the stack [loop]s, else from nothing.
 *
 * A GO works its own length out against what is really on stage ([TransitionPlan]), which can differ. Reads the
 * running rig, so only for the current project, and cooks a cue only where a lane needs it. Must run inside a
 * transaction.
 */
internal fun stackTransitions(
    state: State,
    ordered: List<CueEntryRef>,
    loop: Boolean,
    cues: Map<Int, DaoCue>,
): Map<Int, StackTransition> {
    val laned = ordered.indices.filter { i -> cues[ordered[i].cueId]?.let { TransitionPlan.plays(it.transition) } == true }
    if (laned.isEmpty()) return emptyMap()
    fun above(index: Int): Int? = entryAbove(ordered, index, loop)?.cueId

    val cooked = CookedCues(state, laned.flatMapTo(HashSet()) { listOfNotNull(ordered[it].cueId, above(it)) })
    val rig = TransitionPlan.Rig.of(state.show.fixtures)
    val transitions = HashMap<Int, StackTransition>()
    for (index in laned) {
        val entry = ordered[index]
        val cue = cooked.data[entry.cueId] ?: continue
        val from = above(index)
        val fadeMs = cue.fadeDurationMs ?: 0L
        val fx = cooked.fxChange(from, entry.cueId)
        val reading = TransitionPlan.read(cue.transition, fadeMs, cue.fadeCurve, cooked.change(from, entry.cueId, fx), rig)
        val spans = reading.changed.filter { it.moves }.groupBy({ it.kind }, { it.times.slot }).map { (kind, slots) ->
            TransitionSpanDto(kind, slots.minOf { it.startMs }, slots.maxOf { it.endMs })
        } + listOfNotNull(
            TransitionSpanDto(TransitionKind.FX_IN, 0, fadeMs).takeIf { fx.arriving.isNotEmpty() },
            TransitionSpanDto(TransitionKind.FX_OUT, 0, fadeMs).takeIf { fx.leaving.isNotEmpty() },
        )
        transitions[entry.entryId] = StackTransition(reading.lengthMs, spans.sortedBy { it.kind })
    }
    return transitions
}

/**
 * How long going from [from], or from nothing, to [to] takes, as both cues are stored: when its last lane that
 * moves something ends. Reads the running rig, so only for the current project. Must run inside a transaction.
 */
internal fun transitionLength(state: State, from: Int?, to: Int): Long {
    val cooked = CookedCues(state, setOfNotNull(from, to))
    val cue = cooked.data.getValue(to)
    val change = cooked.change(from, to, cooked.fxChange(from, to))
    return TransitionPlan.read(cue.transition, cue.fadeDurationMs ?: 0L, cue.fadeCurve, change, TransitionPlan.Rig.of(state.show.fixtures)).lengthMs
}

/** The entry a GO down the list reaches the one at [index] from: the last where the stack [loop]s, null from nothing. */
internal fun entryAbove(ordered: List<CueEntryRef>, index: Int, loop: Boolean): CueEntryRef? = when {
    index > 0 -> ordered[index - 1]
    loop -> ordered.last()
    else -> null
}

/** [cueIds] as each lands alone on the running rig, timed layers left out, each cooked when first asked for. */
internal class CookedCues(private val state: State, cueIds: Set<Int>) {
    val data: Map<Int, CueApplyData> = buildCueApplyDataForCues(cueIds)
    private val cooked = HashMap<Int, CueComposer.FullCook>()
    private val started = HashMap<Int, List<Pair<FxInstance, CookLayer?>>>()

    fun cook(cueId: Int): CueComposer.FullCook? = data[cueId]?.let {
        cooked.getOrPut(cueId) { buildCombinedCueLayerCook(state, cueId, it, firedTimedLayerIds = emptySet(), priority = 0) }
    }

    /** The effects [cueId] starts at its GO, none of them running. */
    private fun startsOf(cueId: Int): List<Pair<FxInstance, CookLayer?>> = started.getOrPut(cueId) {
        val effects = cook(cueId)?.effects ?: return@getOrPut emptyList()
        state.show.cueStackManager.holds.cueFxInstances(state, cueId, effects, data.getValue(cueId).adHocFx.filter { !it.isTimed })
    }

    /** What going from [from], or from nothing, to [to] does with their effects. One [to] stomps goes at once, so it is in none of them. */
    fun fxChange(from: Int?, to: Int): FxChange {
        val incoming = startsOf(to)
        if (from == to) return FxChange(emptyList(), emptyList(), incoming.map { it.first })
        val change = state.show.cueStackManager.holds.fxChange(from?.let(::startsOf).orEmpty().map { it.first }, incoming)
        val cue = data[to]?.takeIf { it.stomp && change.leaving.isNotEmpty() } ?: return change
        val stomped = buildStompOverlap(state.show.fixtures, cue, cook(to)!!.values, state.show.paletteReferences)
        return FxChange(change.arriving, change.leaving.filterNot { state.show.fxEngine.isStomped(it, stomped) }, change.shared)
    }

    /** What going from [from], or from nothing, to [to] changes, [fx] being its [fxChange]. */
    fun change(from: Int?, to: Int, fx: FxChange): TransitionPlan.Change = TransitionPlan.Change(
        outgoing = from?.let(::cook)?.values?.rows.orEmpty(),
        incoming = cook(to)?.values?.rows.orEmpty(),
        movesFx = fx.arriving.isNotEmpty() || fx.leaving.isNotEmpty(),
    )
}
