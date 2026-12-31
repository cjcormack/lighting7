package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.models.CueMoveInDarkSettings
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.MoveInDarkSettings
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionSpanDto
import uk.me.cormack.lighting7.state.State

/** How long an entry takes to go to, and when each kind it moves starts and ends, in the kinds' order. */
internal class StackTransition(val lengthMs: Long, val spans: List<TransitionSpanDto>)

/**
 * How each entry of a stack is gone to from the one above it, as its list is stored: by entry id, for
 * the entries whose cue has transition lanes. Any other takes its cue's own fade. [ordered] is the stack's cue
 * entries in play order; the first is reached from the last where the stack [loop]s, else from nothing. [moveInDark] is
 * the stack's.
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
    moveInDark: MoveInDarkSettings,
): Map<Int, StackTransition> {
    val laned = ordered.indices.filter { i -> cues[ordered[i].cueId]?.let { TransitionPlan.plays(it.transition) } == true }
    if (laned.isEmpty()) return emptyMap()
    fun above(index: Int): Int? = entryAbove(ordered, index, loop)?.cueId

    val cooked = CookedCues(state, laned.flatMapTo(HashSet()) { listOfNotNull(ordered[it].cueId, above(it)) }, moveInDark)
    val rig = TransitionPlan.Rig.of(state.show.fixtures)
    val transitions = HashMap<Int, StackTransition>()
    for (index in laned) {
        val entry = ordered[index]
        val cue = cooked.data[entry.cueId] ?: continue
        val from = above(index)
        val fadeMs = cue.fadeDurationMs ?: 0L
        val fx = cooked.fxChange(from, entry.cueId)
        val reading = TransitionPlan.read(cue.transition, fadeMs, cue.fadeCurve, cooked.change(from, entry.cueId, fx), rig, cue.transitionSeed)
        val spans = reading.changed.filter { it.moves }.groupBy({ it.kind }, { it.times.slot }).mapNotNull { (kind, slots) -> spanOf(kind, slots) } + listOfNotNull(
            spanOf(TransitionKind.FX_IN, fx.arriving.map { reading.fx.arriving(it.target.targetRef) }),
            spanOf(TransitionKind.FX_OUT, fx.leaving.map { reading.fx.leaving(it.target.targetRef) }),
        )
        transitions[entry.entryId] = StackTransition(reading.lengthMs, spans.sortedBy { it.kind })
    }
    return transitions
}

private fun spanOf(kind: TransitionKind, slots: List<TransitionPlan.Slot>): TransitionSpanDto? =
    if (slots.isEmpty()) null else TransitionSpanDto(kind, slots.minOf { it.startMs }, slots.maxOf { it.endMs })

/**
 * How long going from [from], or from nothing, to [to] takes, as both cues are stored: when its last lane that
 * moves something ends, on a stack with [moveInDark]. Reads the running rig, so only for the current project. Must run inside a transaction.
 */
internal fun transitionLength(state: State, from: Int?, to: Int, moveInDark: MoveInDarkSettings): Long {
    val cooked = CookedCues(state, setOfNotNull(from, to), moveInDark)
    val cue = cooked.data.getValue(to)
    val change = cooked.change(from, to, cooked.fxChange(from, to))
    return TransitionPlan.read(cue.transition, cue.fadeDurationMs ?: 0L, cue.fadeCurve, change, TransitionPlan.Rig.of(state.show.fixtures), cue.transitionSeed).lengthMs
}

/** The entry a GO down the list reaches the one at [index] from: the last where the stack [loop]s, null from nothing, as a cue alone in its stack is. */
internal fun entryAbove(ordered: List<CueEntryRef>, index: Int, loop: Boolean): CueEntryRef? = when {
    index > 0 -> ordered[index - 1]
    loop && ordered.size > 1 -> ordered.last()
    else -> null
}

/** [cueIds] as each lands alone on the running rig, on a stack with [moveInDark], timed layers left out, each cooked when first asked for. */
internal class CookedCues(private val state: State, cueIds: Set<Int>, private val moveInDark: MoveInDarkSettings) {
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

    val intensity: Map<String, HeadIntensity> by lazy { HeadIntensity.classify(state.show.fixtures) }
    private val darkSettings by lazy { cueMoveInDarkSettingsOf(cueIds) }
    private val contents = HashMap<Int, MoveInDarkPlanner.CueContent>()

    /** [cueId] as Move in dark reads it. */
    fun contentOf(cueId: Int): MoveInDarkPlanner.CueContent = contents.getOrPut(cueId) {
        val cue = data[cueId] ?: return@getOrPut MoveInDarkPlanner.CueContent(emptyList())
        cueContent(state, cueId, cue, intensity, darkSettings[cueId] ?: CueMoveInDarkSettings.DEFAULT, cook(cueId)!!)
    }

    /** The heads out in [cueId], or with nothing up. */
    fun darkIn(cueId: Int?): Set<String> =
        MoveInDarkPlanner.darkHeads(cueId?.let(::contentOf) ?: MoveInDarkPlanner.CueContent(emptyList()), intensity)

    /**
     * The attributes, by head, that going from [from], or from nothing, to [to] does not move over its fade: Move in dark
     * has them in place, or its catch-up lands them as the GO comes.
     */
    fun landed(from: Int?, to: Int): Map<String, Set<String>> {
        val setting = darkSettings[to] ?: CueMoveInDarkSettings.DEFAULT
        val settings = setting.effective(moveInDark) ?: return emptyMap()
        val content = contentOf(to)
        val rows = MoveInDarkPlanner.effectiveRows(content.rows)
        val lit = MoveInDarkPlanner.litHeads(MoveInDarkPlanner.CueContent(rows, content.intensityFxHeads), intensity)
        val dark = darkIn(from)
        return rows.filter { it.targetKey in lit && it.targetKey in dark }.groupBy { it.targetKey }.mapValues { (head, its) ->
            MoveInDarkPlanner.catchUpRows(intensity.getValue(head), its, settings, setting).mapTo(HashSet()) { it.attribute }
        }
    }

    /** What going from [from], or from nothing, to [to] changes, [fx] being its [fxChange]. */
    fun change(from: Int?, to: Int, fx: FxChange): TransitionPlan.Change = TransitionPlan.Change(
        outgoing = from?.let(::cook)?.values?.rows.orEmpty(),
        incoming = cook(to)?.values?.rows.orEmpty(),
        arrivingFx = fx.arriving.map { it.target.targetRef },
        leavingFx = fx.leaving.map { it.target.targetRef },
        landed = landed(from, to).flatMapTo(HashSet()) { (head, attributes) -> attributes.map { head to it } },
    )
}

/**
 * The heads these effects light going from the cue [from] to [to], for a strobe's step, none of them running. Each
 * cue's are at its own priority.
 */
internal fun FxChange.lights(engine: FxEngine, from: Int?, to: Int, fromPriority: Int = 0, toPriority: Int = 0): LevelFx {
    fun on(effects: List<FxInstance>, cueId: Int?, priority: Int, before: Boolean, after: Boolean, head: String, attribute: String) =
        effects.filter { engine.covers(it, head, attribute) }.map { LevelFx.Light(cueId!!, priority, before, after) }
    return LevelFx { head, attribute ->
        on(leaving, from, fromPriority, before = true, after = false, head, attribute) +
            on(arriving, to, toPriority, before = false, after = true, head, attribute) +
            on(shared, to, toPriority, before = true, after = true, head, attribute)
    }
}
