package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.CompositionRule
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture

/**
 * Resolves the "layer below" [FxOutput] for a given target at effect-reset time.
 *
 * Cascade (see `docs/lighting-composition-model.md` §"Overview"):
 *
 * 1. **PROGRAMMER** — sticky manual property entries (and the raw-channel sideband) held
 *    in [ProgrammerStore], unless the blind gate is engaged. Sits above cue assignments —
 *    a manual value wins over the playback state, console-style.
 * 2. **Cue property assignments** — composed by [CueAssignmentResolver] from active cues.
 * 3. **Baseline** — fixture defaults (0 for sliders, black for colour, 128 centered for
 *    pan/tilt, 0 for settings).
 *
 * (Effects sit *between* the programmer and cue assignments: the tick loop resets to this
 * cascade, applies effects on top, and [FxEngine]'s suppression pass skips any non-
 * programmer-band effect on a property with an active programmer entry — so the programmer
 * wins over effects too.)
 *
 * This object is the single read site for the cascade during a tick's effect-reset pass. Its
 * reads are allocation-free and lock-free: the cue layer is a volatile [Map] reference
 * swapped on cue apply, and the programmer layer is a pair of concurrent maps whose winning
 * slot is read without allocating (see [ProgrammerStore]).
 *
 * Layer 1 (parking) is handled separately — the caller should consult [ParkManager.isParked]
 * *before* calling [fallbackFor] and skip the property entirely for parked channels.
 */
class LayerResolver(
    private val cueAssignmentResolver: CueAssignmentResolver,
    private val programmer: ProgrammerStore,
) {
    /**
     * The Layer 4 maps, published as ONE volatile reference. They must never be
     * separate fields: readers are lock-free and consume them as a tuple — the tick loops,
     * provenance ([ProvenanceService.compute]), and the Update checklist
     * ([ProvenanceService.underlyingSources]) — and a read straddling an [applyAssignments] swap of
     * separate fields could find a key in the new [state] with no entry in the old
     * [winners]: "a cue owns this" naming no cue, or a checklist pairing one cue's value
     * with another's attribution.
     */
    class CueLayerSnapshot internal constructor(
        /**
         * Layer 4 composition output, keyed fixtureKey → attribute → value — the shape
         * [CueAssignmentResolver.resolveIndexed] builds. The hot-path index: it lets the
         * per-tick reset path look up a Layer 4 contribution without allocating a compound
         * `CueAssignmentResolver.Key` per call, and is the map the publish-time diff walks.
         */
        val index: Map<String, Map<String, CueAssignmentResolver.AttributeValue>>,
        /**
         * Winning contributor per composed key — provenance only, never on the hot path.
         * Approximation: the highest-(priority, fadeWeight) contributor, which matches the
         * LTP winner exactly and names the dominant contributor under HTP/crossfade blends.
         */
        val winners: Map<CueAssignmentResolver.Key, Int>,
        /**
         * The winning *layer* per composed key, for the keys a Look layer produced. Same
         * selection as [winners] — it is the same winning assignment, read for a different
         * field — so the two can never disagree about which contributor won. Keys whose
         * winner was a cue's local row are absent rather than null-valued: absence already
         * means "no layer", and a null value would make "not attributable" and "attributable
         * to nothing" two spellings of one thing.
         */
        val layerWinners: Map<CueAssignmentResolver.Key, CookWinner>,
        /**
         * The winning contributor's [CueAssignmentResolver.Assignment.fadeDurationMs] per composed
         * key — a transmit-time ramp, not a composition input.
         *
         * Built by [CueAssignmentResolver.fadeDurationsFor] from the *cook* rather than from
         * [winners] alone, and the difference is load-bearing: the winner map is an LTP-shaped
         * attribution, and a blended HTP bucket has no single source row to take a ramp from. See
         * there.
         *
         * Keys asking for no fade are **absent**, not zero-valued: the publish paths treat absence
         * as "snap", and a zero entry would mean the same thing twice.
         */
        val fadeDurations: Map<CueAssignmentResolver.Key, Long>,
        /**
         * The palette the winning row references per composed key, for the keys a cue's own
         * reference row won (palette-references plan D6) — the same winner as [winners]. Provenance
         * only.
         */
        val referenceWinners: Map<CueAssignmentResolver.Key, java.util.UUID> = emptyMap(),
        /**
         * Every key a replacing stack sets (busk-stack plan D7, D8), fixtureKey → attribute → its
         * groups low to high at this frame's weights: what the effects under them are weighed by
         * ([replacedWeight]). Empty while no stack replaces, which the hot path reads first.
         */
        val replaced: Map<String, Map<String, List<CueAssignmentResolver.ReplacingGroup>>> = emptyMap(),
        /**
         * The winning row's priority per key, fixtureKey → attribute, for the keys a loose-band row wins
         * ([CueHolds.isLoosePriority]): what holds back an earlier pad's Override effect
         * ([FxSuppression.heldBackByLaterPad]). Empty while no loose row wins a key, which the hot path
         * reads first.
         */
        val looseTop: Map<String, Map<String, Int>> = emptyMap(),
    ) {
        /** The priority of the loose-band row winning (`fixtureKey`, `attribute`), or null. */
        fun looseTopPriority(fixtureKey: String, attribute: String): Int? =
            if (looseTop.isEmpty()) null else looseTop[fixtureKey]?.get(attribute)

        /**
         * What the replacing stacks on (`fixtureKey`, `attribute`) leave an effect at [priority] of
         * [cueId]: 1 under none. [stackOf] is [LayerResolver.stackAt]; [LayerResolver.replacedWeight]
         * passes it.
         */
        fun replacedWeight(fixtureKey: String, attribute: String, priority: Int, cueId: Int?, stackOf: (Int) -> Int?): Double {
            if (replaced.isEmpty()) return 1.0
            return CueAssignmentResolver.replacedWeight(replaced[fixtureKey]?.get(attribute), priority, cueId, stackOf)
        }

        /**
         * [index] flattened to (targetKey, attribute) keys, derived on first read.
         * Deliberately lazy: crossfade frames rebuild this snapshot at ~62 fps and nothing on
         * that path reads the flat form — only provenance (coalesced), the Update checklist
         * and preview/diagnostic sites do — so building it eagerly per publish duplicated the
         * whole map for nobody (sweep item C3).
         */
        val state: Map<CueAssignmentResolver.Key, CueAssignmentResolver.AttributeValue> by lazy {
            CueAssignmentResolver.flattenIndexed(index)
        }

        internal companion object {
            val EMPTY = CueLayerSnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap())
        }
    }

    @Volatile
    private var cueLayer: CueLayerSnapshot = CueLayerSnapshot.EMPTY

    /**
     * The stack whose rank a priority is in (`StackRanks.stackAt`), which the show's
     * [CueStackManager] installs: how a replacing stack tells its own effects from the ones it holds
     * back (busk-stack plan D8).
     */
    @Volatile var stackAt: (Int) -> Int? = { null }

    /** [layer]'s [CueLayerSnapshot.replacedWeight], against this show's [stackAt]. */
    fun replacedWeight(layer: CueLayerSnapshot, fixtureKey: String, attribute: String, priority: Int, cueId: Int?): Double =
        layer.replacedWeight(fixtureKey, attribute, priority, cueId, stackAt)

    /**
     * The [CueAssignmentResolver.Cook] of the last [applyAssignments] — the weight-independent
     * grouping [reweightAssignments] recomposes. Null means "no rows", the same state
     * [CueLayerSnapshot.EMPTY] describes.
     *
     * Not volatile, unlike [cueLayer]: nothing outside this class reads it, and every writer
     * and reader is one of the three mutators below, which `FxEngine` only ever reaches from
     * inside `cueAssignmentsLock`. That is the same lock the "row set unchanged since the last
     * full publish" invariant rests on, so if it were ever not held the reuse would already be
     * unsound for reasons a `@Volatile` would not fix.
     */
    private var cook: CueAssignmentResolver.Cook? = null

    /** Replace the Layer 4 state from the current set of assignments. Called on cue apply. */
    fun applyAssignments(
        assignments: List<CueAssignmentResolver.Assignment>,
        weights: CueAssignmentResolver.FadeWeights = CueAssignmentResolver.FadeWeights.NONE,
    ) {
        if (assignments.isEmpty()) {
            cook = null
            cueLayer = CueLayerSnapshot.EMPTY
            return
        }
        val cooked = cueAssignmentResolver.cook(assignments)
        cook = cooked
        val winners = selectWinners(assignments, weights)
        publish(
            cooked,
            weights,
            winners = winners.mapValues { (_, a) -> a.cueId },
            layerWinners = winners.mapNotNull { (key, a) -> a.layerWinner?.let { key to it } }.toMap(),
            fadeDurations = cueAssignmentResolver.fadeDurationsFor(cooked, winners),
            referenceWinners = referenceWinnersOf(winners),
            looseTop = looseTopOf(cooked, winners),
        )
    }

    /**
     * Recompose the Layer 4 values at new per-cue [weights], reusing the previous
     * [applyAssignments]' cook *and* winner maps — the crossfade weight-tick path (~62 fps),
     * where the assignment *set* is unchanged and only per-cue weights moved.
     *
     * Only valid under that invariant, which [FxEngine] guarantees by holding its
     * `cueAssignmentsLock` across every mutation + republish pair: any change to the row set
     * republishes through [applyAssignments] first. Reuse is exact for the cook (it derives
     * from the rows alone, not their weights); the winner *attribution* stays pinned at the
     * weights of the last full publish rather than flipping mid-fade on a
     * (priority, fadeWeight) tie — within the "dominant contributor" approximation
     * [CueLayerSnapshot.winners] already documents, and recomputed at end-of-fade when the
     * outgoing cue's removal republishes fully.
     */
    fun reweightAssignments(weights: CueAssignmentResolver.FadeWeights) {
        // No cook means no rows — the same state the empty-list arm of [applyAssignments]
        // publishes. The one way to reach it with rows still live is [clearAssignments]; see
        // there.
        val cooked = cook
        if (cooked == null) {
            cueLayer = CueLayerSnapshot.EMPTY
            return
        }
        val previous = cueLayer
        publish(cooked, weights, previous.winners, previous.layerWinners, previous.fadeDurations, previous.referenceWinners, previous.looseTop)
    }

    /**
     * The one place a non-empty snapshot is composed and swapped in, so a future
     * [CueLayerSnapshot] field can't be threaded through [applyAssignments] and silently
     * missed on the ~62 fps [reweightAssignments] path.
     */
    private fun publish(
        cooked: CueAssignmentResolver.Cook,
        weights: CueAssignmentResolver.FadeWeights,
        winners: Map<CueAssignmentResolver.Key, Int>,
        layerWinners: Map<CueAssignmentResolver.Key, CookWinner>,
        fadeDurations: Map<CueAssignmentResolver.Key, Long>,
        referenceWinners: Map<CueAssignmentResolver.Key, java.util.UUID>,
        looseTop: Map<String, Map<String, Int>>,
    ) {
        val composed = cueAssignmentResolver.composeFull(cooked, weights)
        cueLayer = CueLayerSnapshot(
            index = composed.index,
            winners = winners,
            layerWinners = layerWinners,
            fadeDurations = fadeDurations,
            referenceWinners = referenceWinners,
            replaced = composed.replaced,
            looseTop = looseTop,
        )
    }

    /**
     * [winners]' loose-band priorities, by key. A blended HTP bucket is left out: its winner is only an
     * attribution, and the value shown is every contributor's, so no one of them holds an effect back.
     */
    private fun looseTopOf(
        cook: CueAssignmentResolver.Cook,
        winners: Map<CueAssignmentResolver.Key, CueAssignmentResolver.Assignment>,
    ): Map<String, Map<String, Int>> {
        if (winners.values.none { CueHolds.isLoosePriority(it.priority) }) return emptyMap()
        val top = HashMap<String, HashMap<String, Int>>()
        for (target in cook.targets) {
            for (bucket in target.attributes) {
                if (bucket.rule == CompositionRule.HTP && bucket.contributors.size > 1) continue
                val a = winners[CueAssignmentResolver.Key.fixture(target.targetKey, bucket.attribute)] ?: continue
                if (CueHolds.isLoosePriority(a.priority)) top.getOrPut(target.targetKey) { HashMap() }[bucket.attribute] = a.priority
            }
        }
        return top
    }

    private fun referenceWinnersOf(
        winners: Map<CueAssignmentResolver.Key, CueAssignmentResolver.Assignment>,
    ): Map<CueAssignmentResolver.Key, java.util.UUID> =
        if (winners.values.none { it.reference != null }) emptyMap()
        else winners.mapNotNull { (key, a) -> a.reference?.let { key to it } }.toMap()

    /**
     * What [assignments] compose to at [weights], as a snapshot that is never published: Layer 4
     * read without some of its rows ([CueAssignmentLayer.cuesOnly]). Same cook, composition and
     * winner rules as [applyAssignments].
     */
    internal fun snapshotOf(
        assignments: List<CueAssignmentResolver.Assignment>,
        weights: CueAssignmentResolver.FadeWeights,
    ): CueLayerSnapshot {
        if (assignments.isEmpty()) return CueLayerSnapshot.EMPTY
        val cooked = cueAssignmentResolver.cook(assignments)
        val winners = selectWinners(assignments, weights)
        val composed = cueAssignmentResolver.composeFull(cooked, weights)
        return CueLayerSnapshot(
            index = composed.index,
            winners = winners.mapValues { (_, a) -> a.cueId },
            layerWinners = winners.mapNotNull { (key, a) -> a.layerWinner?.let { key to it } }.toMap(),
            fadeDurations = cueAssignmentResolver.fadeDurationsFor(cooked, winners),
            referenceWinners = referenceWinnersOf(winners),
            replaced = composed.replaced,
            looseTop = looseTopOf(cooked, winners),
        )
    }

    /** [CueAssignmentResolver.standing]. */
    internal fun standing(
        rows: List<CueAssignmentResolver.Assignment>,
        own: Set<Int>,
        weights: CueAssignmentResolver.FadeWeights,
        holdId: Int,
        priority: Int,
        replaceGroup: Int?,
    ): List<CueAssignmentResolver.Assignment> = cueAssignmentResolver.standing(rows, own, weights, holdId, priority, replaceGroup)

    private fun selectWinners(
        assignments: List<CueAssignmentResolver.Assignment>,
        weights: CueAssignmentResolver.FadeWeights,
    ): Map<CueAssignmentResolver.Key, CueAssignmentResolver.Assignment> {
        if (assignments.isEmpty()) return emptyMap()
        val winners = HashMap<CueAssignmentResolver.Key, CueAssignmentResolver.Assignment>()
        for (a in assignments) {
            val key = CueAssignmentResolver.Key.fixture(a.targetKey, a.attribute)
            val current = winners[key]
            val here = weights.at(a)
            // Final tiebreak on cueId keeps the attribution deterministic on an exact
            // (priority, fadeWeight) tie — the flat assignment list comes from HashMap
            // iteration, whose order can shift across republishes.
            if (current == null ||
                a.priority > current.priority ||
                (a.priority == current.priority && (
                    here.of(a) > here.of(current) ||
                    (here.of(a) == here.of(current) && a.cueId > current.cueId)
                ))
            ) {
                winners[key] = a
            }
        }
        return winners
    }

    /**
     * Clear the Layer 4 state — equivalent to "no cue contributing".
     *
     * **Currently unused, and only safe from a caller that also drops `FxEngine.cueAssignments`.**
     * Dropping [cook] here is what makes it a real clear rather than a snapshot that the next
     * full republish would recompute anyway — but it also means a later crossfade tick, whose
     * `weightsOnly` branch fires because the engine still holds rows, finds no cook and blanks
     * Layer 4 for the rest of the fade instead of recomposing. `FxEngine` clears by publishing
     * an empty row list through [applyAssignments], which keeps the two sides in step.
     */
    fun clearAssignments() {
        cook = null
        cueLayer = CueLayerSnapshot.EMPTY
    }

    /**
     * The current snapshot, as one reference. A caller reading more than one of the maps —
     * or pairing them with [FxEngine.underlyingSources] — must take this once rather than
     * using the single-map accessors below, or its reads can straddle a swap.
     */
    val current: CueLayerSnapshot
        get() = cueLayer

    /** Current composition output; exposed for tests and diagnostics. */
    val currentCueLayerState: Map<CueAssignmentResolver.Key, CueAssignmentResolver.AttributeValue>
        get() = cueLayer.state

    /** Winning contributor cueId per composed key — provenance / diagnostics. */
    val currentCueLayerWinners: Map<CueAssignmentResolver.Key, Int>
        get() = cueLayer.winners

    /**
     * Winning **layer** per composed key, for keys a Look layer produced — provenance.
     *
     * A key is absent when a cue's local row won it. See [CookWinner].
     */
    val currentCueLayerLayerWinners: Map<CueAssignmentResolver.Key, CookWinner>
        get() = cueLayer.layerWinners

    /**
     * Per-key fade of the winning contributor — the transmit-time instruction the Layer 4
     * publish reads. Absent means snap. See [CueLayerSnapshot.fadeDurations].
     */
    val currentCueLayerFadeDurations: Map<CueAssignmentResolver.Key, Long>
        get() = cueLayer.fadeDurations

    /**
     * Resolve the fallback [FxOutput] for the given target + fixture. Returned value is what
     * the effect's reset-to-neutral should write before the effect's own contribution blends
     * over the top: [localOver] as output reads it — the programmer left out while Blind, a held
     * flash included.
     */
    fun fallbackFor(target: FxTarget, fixture: GroupableFixture, fixtureKey: String): FxOutput {
        // A colour chase on a wheel head falls back to what the wheel holds ([FxTarget.on]).
        val landed = target.on(fixture)
        dimmerSharing(landed, fixture, fixtureKey)?.let { return fallbackFor(it, fixture, fixtureKey) }
        return if (programmer.blind) cueLayerFor(landed, fixture, fixtureKey)
        else composeOver(landed, fixture, fixtureKey, programmer)
    }

    /**
     * The dimmer on [target]'s own channel ([SharedStrobe]) when [target] is a strobe neither a cue nor
     * the programmer sets: the channel is then the dimmer's, so releasing the strobe returns it.
     */
    private fun dimmerSharing(target: FxTarget, fixture: GroupableFixture, fixtureKey: String): FxTarget? {
        if (target !is SliderTarget) return null
        val shared = SharedStrobe.of(fixture)?.takeIf { it.strobe == target.attribute } ?: return null
        if (cueLayer.index[fixtureKey]?.containsKey(target.attribute) == true) return null
        if (programmerSets(fixtureKey, target.attribute)) return null
        return SliderTarget(fixtureKey, shared.dimmer)
    }

    /**
     * The strobe that has the channel [dimmer] shares with it ([SharedStrobe]), so must follow a write of the
     * dimmer: one a cue sets, or one the programmer sets above the dimmer's range. Null where the
     * programmer sets the dimmer, which then has it.
     */
    internal fun strobeOver(dimmer: String, fixture: GroupableFixture, fixtureKey: String): FxTarget? {
        val shared = SharedStrobe.of(fixture)?.takeIf { it.dimmer == dimmer } ?: return null
        if (programmerSets(fixtureKey, dimmer)) return null
        val strobe = SliderTarget(fixtureKey, shared.strobe)
        if (cueLayer.index[fixtureKey]?.containsKey(shared.strobe) == true) return strobe
        if (!programmerSets(fixtureKey, shared.strobe)) return null
        val level = (fallbackFor(strobe, fixture, fixtureKey) as? FxOutput.Slider)?.value ?: return null
        return strobe.takeIf { level.toInt() > shared.dimmerMax }
    }

    private fun programmerSets(fixtureKey: String, attribute: String): Boolean =
        !programmer.blind && programmer.get(fixtureKey, attribute) != null

    /**
     * What Local holds for [target] on [fixture] over the cue layer, without FX: a surface's readback
     * (surface-setup plan D6). Read **beneath a held flash** and **whether or not Blind is on** — so in
     * Blind it is the staged value a fader edits — and blind to park, which a fader does not move.
     */
    fun localOver(target: FxTarget, fixture: GroupableFixture, fixtureKey: String): FxOutput {
        val landed = target.on(fixture)
        return composeOver(landed, fixture, fixtureKey, beneathFlash, withCueEmitters(landed, fixture, fixtureKey))
    }

    /**
     * What [target] holds on [fixture] over the cue layer, without FX, with [owner]'s programmer slots
     * taken out: what Record reads on a key a check holds (phone-views plan D16).
     */
    fun beneath(owner: ProgrammerOwner, target: FxTarget, fixture: GroupableFixture, fixtureKey: String): FxOutput =
        composeOver(target, fixture, fixtureKey, programmer.beneath(owner))

    /**
     * A colour's cue-layer value with the cue's own white, amber and UV rows laid over it. Output keeps
     * those on their own keys, so the colour key does not carry them when the cue has no colour row; a
     * readback that left them out would build a hue turn on a white of 0 and write it over the cue's.
     */
    private fun withCueEmitters(target: FxTarget, fixture: GroupableFixture, fixtureKey: String): FxOutput {
        val below = cueLayerFor(target, fixture, fixtureKey)
        if (target !is ColourTarget) return below
        val rows = cueLayer.index[fixtureKey] ?: return below
        val bundled = FixtureAttributeCatalogue.of(fixture::class).bundledByCategory
        fun emitter(category: AttributeCategory): UByte? =
            (bundled[category]?.let { rows[it.name] } as? CueAssignmentResolver.AttributeValue.Slider)?.value
        val white = emitter(AttributeCategory.WHITE)
        val amber = emitter(AttributeCategory.AMBER)
        val uv = emitter(AttributeCategory.UV)
        if (white == null && amber == null && uv == null) return below
        val colour = (below as? FxOutput.Colour)?.color ?: ExtendedColour.BLACK
        return FxOutput.Colour(colour.copy(white = white ?: colour.white, amber = amber ?: colour.amber, uv = uv ?: colour.uv))
    }

    private val beneathFlash: ProgrammerReads = programmer.beneath(ProgrammerOwner.FLASH)

    /** The cue layer's value for [target] on [fixture], else its baseline. */
    private fun cueLayerFor(target: FxTarget, fixture: GroupableFixture, fixtureKey: String): FxOutput {
        val idx = cueLayer.index
        val rows = if (idx.isNotEmpty()) idx[fixtureKey] else null
        val value = rows?.get(target.attribute)?.asFxOutputFor(target) ?: baselineFor(target, fixture)
        return if (target is PositionTarget && rows != null) withCueFine(value, fixture, rows) else value
    }

    /**
     * A position with the cue's own fine rows (`panFine`, `tiltFine`, as aim records them) under its
     * coarse bytes: a position FX writes the fine channels, so what it reads as underneath must carry
     * them.
     */
    private fun withCueFine(
        value: FxOutput,
        fixture: GroupableFixture,
        rows: Map<String, CueAssignmentResolver.AttributeValue>,
    ): FxOutput {
        val position = value as? FxOutput.Position ?: return value
        val entry = FixtureAttributeCatalogue.of(fixture::class)
        fun fine(attribute: Fixture.Attribute?): UByte? =
            (attribute?.let { rows[it.name] } as? CueAssignmentResolver.AttributeValue.Slider)?.value
        val panFine = fine(entry.panFine)
        val tiltFine = fine(entry.tiltFine)
        if (panFine == null && tiltFine == null) return value
        return FxOutput.Position(
            FxOutput.Position.axisOf(position.pan, panFine ?: position.panFine),
            FxOutput.Position.axisOf(position.tilt, tiltFine ?: position.tiltFine),
        )
    }

    // The cue layer (or baseline) is [below]: the programmer overlays it, and a partially-covering
    // programmer contribution (one sideband channel of a colour) needs the below value for the
    // components it doesn't own.
    private fun composeOver(
        target: FxTarget,
        fixture: GroupableFixture,
        fixtureKey: String,
        reads: ProgrammerReads,
        below: FxOutput = cueLayerFor(target, fixture, fixtureKey),
    ): FxOutput {
        // Per-fixture O(1) gate: composeProgrammerOver's colour path does reflective
        // bundled-slider scans, so a busk on one fixture must not tax every other fixture
        // under a running effect each tick. Any sideband slot disables the gate — sideband
        // coverage is channel-shaped and can't be attributed to a fixture without
        // resolving the patch.
        if (!programmer.coversFixture(fixtureKey) && !programmer.hasSidebandEntries) return below
        return target.composeProgrammerOver(fixture, reads, below)
    }

    /**
     * The bottom of [fallbackFor]'s cascade: what [target] reads on [fixture] when neither the
     * programmer nor a cue says anything. Its own function so the property-stack read
     * (`ProvenanceService.keyStack`, the fixture sheet's *Base* row) and the tick's reset ask one
     * place rather than two.
     */
    fun baselineFor(target: FxTarget, fixture: GroupableFixture): FxOutput = target.baselineFallback(fixture)

    private fun CueAssignmentResolver.AttributeValue.asFxOutputFor(target: FxTarget): FxOutput? = when (this) {
        is CueAssignmentResolver.AttributeValue.Slider ->
            if (target is SliderTarget) FxOutput.Slider(value) else null
        is CueAssignmentResolver.AttributeValue.Colour ->
            if (target is ColourTarget) FxOutput.Colour(value) else null
        is CueAssignmentResolver.AttributeValue.Position ->
            if (target is PositionTarget) FxOutput.Position(pan, tilt) else null
        is CueAssignmentResolver.AttributeValue.Setting ->
            if (target is SettingTarget) FxOutput.Slider(channelValue) else null
    }
}
