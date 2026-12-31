package uk.me.cormack.lighting7.fx

import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fixture.CompositionRule
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.SliderStep
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import java.awt.Color
import kotlin.math.floor
import java.util.UUID
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LayerSourceKind
import uk.me.cormack.lighting7.show.takesAttribute

private val logger = LoggerFactory.getLogger("CueComposer")

/**
 * One line of a cue's layer composition, resolved far enough to compose: what the layer applies plus
 * the layer's own operating parameters.
 *
 * [source] carries the uuid alongside the int id so [LookRegistry] and [PaletteRegistry] — both
 * uuid-keyed — need no second DB hit at apply time, and carries the *kind* because a layer can apply
 * either a Look or a template and the two resolve differently.
 */
internal data class CookLayer(
    val source: LayerSource,
    val sortOrder: Int = 0,
    val enabled: Boolean = true,
    val targets: List<CueTargetDto> = emptyList(),
    val attributeMask: String? = null,
    val blendMode: String = "OVERRIDE",
    val amount: Double = 1.0,
    val stomp: Boolean = false,
    val speedMasterUuid: UUID? = null,
    val rateSpeedMasterUuid: UUID? = null,
    val delayMs: Long? = null,
    val intervalMs: Long? = null,
    val randomWindowMs: Long? = null,
    /**
     * This *layer's* row id, which is what the fired-timed-layer set is keyed on.
     *
     * Distinct from `source.id` because one cue may legitimately layer the same Look twice — a
     * chase built from one Look at two delays is the obvious case. Keying the fired set on the
     * source id would make firing either of them include both, so the second layer's contribution
     * would appear at the first layer's delay.
     *
     * Defaults to `source.id` purely so a hand-built [CookLayer] in a test stays a one-liner; every
     * real layer comes from `DaoCueLayer.toCookLayer`, which passes the row id.
     */
    val layerId: Int = source.id,
) {
    /** True when this layer fires on a timer rather than at cue apply. */
    val isTimed: Boolean get() = delayMs != null || intervalMs != null
}

/**
 * Which layer produced a cooked row, for the consumers that need to name it rather than just use
 * its value.
 *
 * [index] is the position in the **sortOrder-sorted, enabled** layer list — not the position in the
 * caller's array, and not [layerId]. Two consumers depend on that specific number:
 *
 * - `ProgrammerLayerStack` stamps `ProgrammerStore.Slot.seq` as `LAYER_SEQ_BASE + index`, which is
 *   what makes layer order behave like write order in `FxTarget.composeProgrammerOver`'s
 *   cross-granularity recency comparison.
 * - provenance reports it so the operator can be told *which* layer won a key, rather than only
 *   that "a cue" or "the programmer" did.
 *
 * Public, unlike [CookLayer] beside it, only because it rides on the public
 * [CueAssignmentResolver.Assignment]. Nothing outside this module is expected to construct one.
 */
data class CookWinner(
    val index: Int,
    val layerId: Int,
    /** What the winning layer applies — a Look or a template, named. */
    val source: LayerSource,
)

/** What a cue's own rows cover: the value its layers cook to there, and the layer that won it. */
data class CoveredLayerValue(
    val winner: CookWinner,
    val value: CueAssignmentResolver.AttributeValue,
)

/** One of the cue's own rows under another: a group's under a head's, by the target it was stored on. */
data class CoveredOwnRow(
    val target: TargetRef,
    val value: CueAssignmentResolver.AttributeValue,
)

/**
 * Which of a layer's *own* effects a higher stomping layer has switched off:
 * `layerId → targetKey → property names`.
 *
 * Read per tick by `FxSuppression.isSuppressed` (through the engine's tick) against an instance's `cueLayerId` /
 * `programmerLayerId`. The key space is the layer's, not the cue's — and the two id spaces
 * (`DaoCueLayer` row ids and `ProgrammerStore.mintLayerId`'s counter) are held in **separate** maps
 * on the engine rather than risking a collision in one.
 *
 * Public only because it appears in [FxEngine]'s signatures; it is a plain `Map` alias.
 */
typealias LayerStompSuppression = Map<Int, Map<String, Set<String>>>

/**
 * Everything one [CueComposer.cook] produced: the Layer 4 rows, plus the two derived signals that
 * **cannot be recovered from the rows afterwards**.
 *
 * Both come from the same fact — which `(target, property)` pairs each layer *asserted* — and the
 * rows keep only the winner per key. A layer that asserted a key and then lost it to a higher layer
 * still asserted it, and both signals depend on that:
 *
 * - [stompSuppression], because a stomping layer suppresses lower layers' effects on every property
 *   it asserts, won or not.
 * - [assertedKeys], because the *cue-level* (cross-cue) stomp overlap has to cover the whole
 *   surface the cue holds. Before the layer model that surface simply was the cue's local rows,
 *   which is why `buildStompOverlapFromAssignments` on its own stomped nothing on a cue whose
 *   colour came entirely from a layer.
 *
 * Returning them together rather than leaving `cook` to yield rows and offering the rest through a
 * second entry point is deliberate: a caller that publishes rows without the suppression map
 * silently reinstates the bug this type exists to fix, and there would be nothing to notice it.
 */
internal data class CookResult(
    val rows: List<CueAssignmentResolver.Assignment>,
    /** Empty unless some contributing layer has [CookLayer.stomp] set. */
    val stompSuppression: LayerStompSuppression,
    /**
     * Every `(targetKey, attribute)` any contributing layer asserted — fixture keys, plus the
     * key of the group a row arrived *through*, because a group-targeted effect is matched on the
     * group's own name by [FxEngine.stompForCue] and would otherwise never overlap.
     */
    val assertedKeys: Set<FxEngine.TargetAttribute>,
)

/**
 * Flattens a cue's ordered layer stack plus its local rows to **exactly one contributor per
 * (fixture, property)**, before [CueAssignmentResolver] ever sees it.
 *
 * ```
 * layers in sortOrder → local rows → cook → ONE contributor per (fixture,property) → resolver
 * ```
 *
 * ### Why cook rather than per-layer priorities
 *
 * The obvious alternative is to give each layer a distinct [CueAssignmentResolver.Assignment.priority]
 * — and there is even room, since `cueDerivedPriority` leaves 999 slots between cues. It does not
 * work, and the reason is decisive: **`composeHtp` ignores `priority` except on exact value ties.**
 * Per-layer priority would give ordered override for colour and position and leave dimmer on
 * `max()` — the exact category-dependent split this design exists to remove. Cooking is the only
 * way to get one rule for every category.
 *
 * What it buys:
 * - **Within-cue** = strict ordered override (plus blend / amount), independent of
 *   [AttributeCategory], explainable in one sentence.
 * - **Cross-cue** = untouched. All existing HTP/LTP and crossfade weighting keeps working, because the resolver still sees one contributor per cue per key — which is what
 *   it was written for.
 *
 * ### The constraint that cannot be layered away
 *
 * Effects are Layer 3 and values are Layer 4, so an effect sits above a static value regardless of
 * layer order. "Layer 2 sets colour statically, Layer 1 runs a colour effect" resolves to the
 * effect winning even though Layer 2 is later. Layer order governs values-vs-values and
 * effects-vs-effects, not the value/effect boundary.
 *
 * The escape hatch is per-layer [CookLayer.stomp], and it works by **suppression, not removal**:
 * [CookResult.stompSuppression] names the lower layers' `(target, property)` pairs the engine must
 * skip painting, and the reset pass has already put the cooked value there. Removal would be
 * unrecoverable — disabling the stomping layer, or pulling its amount to zero, only triggers a
 * recook, and a recook has no instance left to bring back.
 *
 * See `docs/plans/completed/looks-and-layers-plan.md` §3.3 and `docs/lighting-composition-model.md`.
 */

internal object CueComposer {

    /**
     * The accumulator entry — everything an [CueAssignmentResolver.Assignment] needs except the
     * cue id and priority, which are uniform across a cook.
     */
    private data class Contribution(
        val targetKey: String,
        val attribute: String,
        val targetIsGroup: Boolean,
        val category: AttributeCategory,
        val compositionOverride: CompositionRule,
        val value: CueAssignmentResolver.AttributeValue,
        /** Which layer last wrote this key. Null once a local row has overlaid it. */
        val winner: CookWinner? = null,
        /** See [CueAssignmentResolver.Assignment.covers]. */
        val covers: CoveredLayerValue? = null,
        /** See [CueAssignmentResolver.Assignment.coversRow]. */
        val coversRow: CoveredOwnRow? = null,
        /**
         * The winning row's fade, or null to snap. Belongs to the *winner*, not the key: a MAX
         * blend that kept the value beneath still had the later layer decide the outcome, and
         * [winner] already records that reading.
         */
        val fadeDurationMs: Long? = null,
        /** See [CueAssignmentResolver.Assignment.bundleRole]. */
        val bundleRole: CueAssignmentResolver.BundleRole? = null,
        /** See [CueAssignmentResolver.Assignment.sourceTarget]: the winning row's own target. */
        val sourceTarget: TargetRef? = null,
        /** See [CueAssignmentResolver.Assignment.reference]: a local reference row's palette. */
        val reference: java.util.UUID? = null,
        /** See [CueAssignmentResolver.Assignment.colourIsIntensity]. */
        val colourIsIntensity: Boolean = false,
        /** See [CueAssignmentResolver.Assignment.strobe]. */
        val strobe: StrobeHead? = null,
        /** See [CueAssignmentResolver.Assignment.step]. */
        val step: SliderStep? = null,
    )

    private data class Key(val targetKey: String, val attribute: String)

    /**
     * The layers of a cue that actually contribute, in rank order.
     *
     * The one definition of "contributing", and deliberately so: it is asked three times —
     * [cook] (which numbers [CookWinner.index] off it), [cookFx], and
     * `ProgrammerLayerStack.syncFx` (which turns the same rank into an effect priority via
     * `priorityFor`). Those ranks have to agree, and while the predicate was written out three times
     * they only agreed by inspection: the programmer's copy omitted the timed clause. Harmless
     * there *only* because `ProgrammerLayer` carries no timing columns at all, so every layer it
     * cooks is immediate — which is exactly the kind of agreement that survives until someone gives
     * the programmer a timed layer.
     *
     * Three exclusions, each meaning "asserts nothing at all":
     * - **disabled** — the operator switched the layer off;
     * - **amount 0** — muted by pulling Amount to zero, which must silence its effects too, not
     *   just scale its values to nothing;
     * - **timed and unfired** — a timed layer asserts nothing until [CueTriggerManager] fires it,
     *   at which point its `layerId` arrives in [includeTimed] and the cue is re-cooked whole.
     *
     * A template layer is *not* excluded, and since the fx-templates plan it needs no special case
     * anywhere else either: it contributes values *or* one effect, and both halves are cooked from
     * the same [LayerContent] the Look arm uses.
     */
    fun contributingLayers(layers: List<CookLayer>, includeTimed: Set<Int> = emptySet()): List<CookLayer> =
        layers
            .filter { it.enabled && it.amount > 0.0 && (!it.isTimed || it.layerId in includeTimed) }
            .sortedBy { it.sortOrder }

    /**
     * Cook [layers] and [localRows] into one contributor per (fixture, property).
     *
     * [localRows] are the cue's own Layer 4 rows, already built by `buildCueAssignmentsForCue` —
     * so they arrive with group expansion already applied. They are overlaid **last and unconditionally**: the local layer
     * always wins.
     *
     * Timed layers ([CookLayer.isTimed]) are excluded here and contribute at fire time, matching
     * how timed preset applications behaved. `CueTriggerManager` re-cooks the whole cue with the
     * fired layers included rather than appending their rows, because appending would put two
     * contributors on one key and reopen exactly the ambiguity this function removes.
     *
     * **Invariant:** the returned list never holds two entries with the same
     * `(targetKey, attribute)`. Enforced by construction (one map slot per key) and asserted by
     * `CueComposerTest`.
     *
     * Each returned row carries the layer that produced it in
     * [CueAssignmentResolver.Assignment.layerWinner]. **That cannot be recovered from the output
     * order**, which is why it rides on the row: the accumulator is keyed by (target, property) and
     * a key keeps the *insertion* position of whichever layer wrote it first, so a key introduced by
     * layer 1 and overwritten by layer 2 still sits where layer 1 put it.
     *
     * Output order is insertion order, not hash order. That matters: [CueAssignmentResolver.composeLtp]
     * breaks an exact `(priority, fadeWeight)` tie by taking the first maximal element in list
     * order, so a `HashMap` here would make cross-cue ties vary between republishes.
     */
    fun cook(
        fixtures: Fixtures,
        cueId: Int,
        priority: Int,
        layers: List<CookLayer>,
        localRows: List<CueAssignmentResolver.Assignment>,
        /**
         * How a LOOK layer's `source.uuid` becomes a [LookSnapshot] — in production
         * `LookRegistry::snapshot`. A resolver rather than the registry itself because that is the
         * only thing cooking ever asks of it, so a test can pass a plain map lookup.
         *
         * Required, with no `{ null }` default, because failing to resolve is not an error here —
         * an unloadable layer is dropped with a warning — so an omitted resolver would cook a cue
         * to darkness and say only that each of its layers could not be loaded.
         */
        resolveLook: (UUID) -> LookSnapshot?,
        /** How a palette layer's `source.uuid` becomes a [PaletteSnapshot]; see [resolveLook]. */
        resolvePalette: (UUID) -> PaletteSnapshot?,
        includeTimed: Set<Int> = emptySet(),
    ): CookResult = cookInternal(
        fixtures, cueId, priority, layers, localRows, resolveLook, resolvePalette, includeTimed,
        collectFx = null,
    ).values

    /**
     * Everything one [cookAll] produced: the value half, the effect half, and the layer ranks the
     * two agree on.
     */
    internal data class FullCook(
        val values: CookResult,
        /** As [cookFx] returns them; empty when the cook was asked for values only. */
        val effects: List<Triple<CookLayer, StoredFx, FxTargetsRef>>,
        /**
         * `layerId → rank` among the contributing layers — the same number [CookWinner.index]
         * carries, so a caller turning a rank into an effect priority cannot disagree with the rows.
         */
        val ranks: Map<Int, Int>,
    )

    /**
     * [cook] and [cookFx] in **one pass over the layer stack** — sweep item C8.
     *
     * The programmer re-cooks on every stack mutation and needs both halves each time. Asking for
     * them separately walked the stack twice, sorted [contributingLayers] three times (once in each
     * cook plus once more to rank the effects) and read every layer's [LookSnapshot] out of the
     * registry twice — the second read being a genuine hazard, not just waste, since a Look edited
     * between the two would put rows and effects from different versions of it on stage together.
     *
     * [withFx] false yields the values and the ranks with [FullCook.effects] empty, for a
     * caller that republishes values and deliberately leaves the running effects alone.
     */
    fun cookAll(
        fixtures: Fixtures,
        cueId: Int,
        priority: Int,
        layers: List<CookLayer>,
        localRows: List<CueAssignmentResolver.Assignment>,
        resolveLook: (UUID) -> LookSnapshot?,
        resolvePalette: (UUID) -> PaletteSnapshot?,
        includeTimed: Set<Int> = emptySet(),
        withFx: Boolean = true,
    ): FullCook = cookInternal(
        fixtures, cueId, priority, layers, localRows, resolveLook, resolvePalette, includeTimed,
        collectFx = if (withFx) ArrayList() else null,
    )

    /**
     * The one cook. [collectFx] non-null asks for the effect triples alongside the rows, out of
     * the same resolved [LayerContent] the rows came from.
     */
    private fun cookInternal(
        fixtures: Fixtures,
        cueId: Int,
        priority: Int,
        layers: List<CookLayer>,
        localRows: List<CueAssignmentResolver.Assignment>,
        resolveLook: (UUID) -> LookSnapshot?,
        resolvePalette: (UUID) -> PaletteSnapshot?,
        includeTimed: Set<Int>,
        collectFx: MutableList<Triple<CookLayer, StoredFx, FxTargetsRef>>?,
    ): FullCook {
        val acc = LinkedHashMap<Key, Contribution>()

        // A CookWinner.index is a rank within the layers that actually contribute — which is what
        // the seq band and provenance both mean by it. A look that fails to load is dropped *after*
        // numbering, so one unreadable Look does not renumber the rest.
        val contributing = contributingLayers(layers, includeTimed)

        // What each contributing layer actually asserted, in rank order. Rank order rather than a
        // map keyed by layerId because "stomp" is a statement about *position*: a stomping layer
        // switches off the layers below it, and only the ordering knows which those are. A layer
        // whose Look failed to load is absent here, which is correct on both counts — it asserts
        // nothing, so it neither stomps nor needs suppressing.
        val asserted = ArrayList<LayerAssertions>(contributing.size)

        // Accumulated in the loop below rather than by a second pass over `contributing`: the ranks
        // are exactly the `(index, layer)` pairs it already walks. Stamped **before** the
        // unresolvable-layer skip, because a layer that failed to load still holds its rank — the
        // whole point of numbering ahead of the skip.
        val ranks = HashMap<Int, Int>(contributing.size)

        for ((index, layer) in contributing.withIndex()) {
            ranks[layer.layerId] = index
            val content = resolveContent(layer.source, resolveLook, resolvePalette)
            if (content == null) {
                logger.warn(
                    "cue {}: {} '{}' ({}) could not be loaded — skipping layer",
                    cueId, layer.source.kind, layer.source.name, layer.source.uuid,
                )
                continue
            }
            // Expanded once and handed to both halves — see [LayerTargets].
            val layerTargets = LayerTargets(fixtures, cueId, layer)
            val keys = HashMap<String, MutableSet<String>>()
            applyLayer(fixtures, cueId, layer, index, content, acc, keys, layerTargets)
            asserted.add(LayerAssertions(layer.layerId, layer.stomp, keys))
            // Off the content already resolved above, so the effects and the rows come from one
            // version of it.
            if (collectFx != null) {
                fxForLayer(cueId, layer, content, layerTargets, collectFx)
            }
        }

        // The local layer always wins. Fixture-level rows beat group-derived ones for the same key,
        // the same specificity rule [CueAssignmentResolver.applySpecificity] applies — resolved here
        // because after cooking there is only one contributor left to carry the flag.
        for (row in localRows.sortedBy { if (it.targetIsGroup) 0 else 1 }) {
            val key = Key(row.targetKey, row.attribute)
            val beneath = acc[key]
            acc[key] = Contribution(
                targetKey = row.targetKey,
                attribute = row.attribute,
                targetIsGroup = row.targetIsGroup,
                category = row.category,
                compositionOverride = row.compositionOverride,
                value = row.value,
                // Explicitly null: a local row belongs to no layer, and leaving a layer's winner
                // in place here would report the overwritten layer as the reason for the value.
                winner = null,
                covers = beneath?.let { below -> below.winner?.let { CoveredLayerValue(it, below.value) } ?: below.covers },
                coversRow = beneath?.takeIf { it.winner == null }?.let { below ->
                    CoveredOwnRow(below.sourceTarget ?: TargetRef.Fixture(below.targetKey), below.value)
                },
                // Pass-through, not null: the overlay must not silently discard a fade the caller
                // put on its own row, the way it deliberately discards the layer attribution.
                fadeDurationMs = row.fadeDurationMs,
                bundleRole = row.bundleRole,
                sourceTarget = row.sourceTarget,
                reference = row.reference,
                colourIsIntensity = row.colourIsIntensity,
                strobe = row.strobe,
                step = row.step,
            )
        }
        clearLayerFineUnder(localRows, acc)

        val rows = acc.values.map { c ->
            CueAssignmentResolver.Assignment(
                cueId = cueId,
                priority = priority,
                // Always 1.0: crossfade progress is applied per-cue by
                // [CueAssignmentLayer.updateFadeWeights] at publish time, never baked into a row.
                fadeWeight = 1.0,
                targetKey = c.targetKey,
                targetIsGroup = c.targetIsGroup,
                attribute = c.attribute,
                category = c.category,
                compositionOverride = c.compositionOverride,
                value = c.value,
                layerWinner = c.winner,
                covers = c.covers,
                coversRow = c.coversRow,
                fadeDurationMs = c.fadeDurationMs,
                bundleRole = c.bundleRole,
                sourceTarget = c.sourceTarget,
                reference = c.reference,
                colourIsIntensity = c.colourIsIntensity,
                strobe = c.strobe,
                step = c.step,
            )
        }
        return FullCook(
            values = CookResult(
                rows = rows,
                stompSuppression = buildStompSuppression(asserted),
                assertedKeys = asserted.flatMapTo(HashSet()) { layer ->
                    layer.keys.entries.flatMap { (targetKey, attributes) ->
                        attributes.map { FxEngine.TargetAttribute(targetKey, it) }
                    }
                },
            ),
            effects = collectFx ?: emptyList(),
            ranks = ranks,
        )
    }

    /** One contributing layer's identity, stomp flag and asserted `targetKey → properties`. */
    private class LayerAssertions(
        val layerId: Int,
        val stomp: Boolean,
        val keys: Map<String, Set<String>>,
    )

    /**
     * Turn rank-ordered assertions into per-layer suppression: for every stomping layer, every
     * layer **below** it loses its effects on every property the stomper asserts.
     *
     * Three boundaries, each deliberate:
     *
     * - **Strictly below.** A stomping layer does not suppress its own effects. Within one layer the
     *   Layer 3/4 order still holds — a Look holding both a colour row and a colour effect runs the
     *   effect — and a layer that switched off its own effect would have no way to express itself.
     * - **Layers only.** The cue's local rows and its ad-hoc effects belong to no layer, so a layer
     *   never stomps them. Local rows already beat every layer on values, and an ad-hoc effect sits
     *   alongside them rather than under the stack.
     * - **Coarse.** Every property the stomper asserts, not only the ones a lower layer's effect
     *   happens to be fighting over. `FU-LOOK-STOMP-GRANULAR` is the finer version, deliberately
     *   left until this one has been used on a rig.
     */
    private fun buildStompSuppression(asserted: List<LayerAssertions>): LayerStompSuppression {
        if (asserted.none { it.stomp }) return emptyMap()
        val out = HashMap<Int, MutableMap<String, MutableSet<String>>>()
        for ((rank, stomper) in asserted.withIndex()) {
            if (!stomper.stomp) continue
            if (stomper.keys.isEmpty()) continue
            for (below in asserted.subList(0, rank)) {
                val into = out.getOrPut(below.layerId) { HashMap() }
                for ((targetKey, attributes) in stomper.keys) {
                    into.getOrPut(targetKey) { HashSet() }.addAll(attributes)
                }
            }
        }
        return out
    }

    /**
     * The ordered (layer, effect, target) triples a cue's layers spawn, in layer order.
     *
     * **Spawning in this order is sufficient** — no priority arithmetic needed.
     * [FxEngine.sortedFxComparator] is `compareBy(priority, composeOrder, id)` with
     * `composeOrder` the creation counter, and per-tick composition is a genuine sequential fold through
     * [FxTarget.applyValue]. So same-priority effects already resolve last-created-wins, and layer
     * order becomes effect order for free.
     *
     * A palette's effect runs on each of the layer's targets; a Look's every effect runs on its own
     * target, as its rows land whole.
     */
    fun cookFx(
        fixtures: Fixtures,
        cueId: Int,
        layers: List<CookLayer>,
        /** How a LOOK layer's `source.uuid` becomes a [LookSnapshot]; see [cook]'s own parameter. */
        resolveLook: (UUID) -> LookSnapshot?,
        /**
         * How a palette layer's `source.uuid` becomes a [PaletteSnapshot].
         *
         * Required rather than defaulted, and that is the point. This is the only cook the
         * timed-fire path uses ([CueTriggerManager]), so a default of `{ null }` would leave a
         * template effect firing on GO and silently *not* on a delayed or recurring layer — an
         * asymmetry that reads as a timing bug rather than a missing argument.
         */
        resolvePalette: (UUID) -> PaletteSnapshot?,
        includeTimed: Set<Int> = emptySet(),
    ): List<Triple<CookLayer, StoredFx, FxTargetsRef>> {
        val out = ArrayList<Triple<CookLayer, StoredFx, FxTargetsRef>>()
        for (layer in contributingLayers(layers, includeTimed)) {
            val content = resolveContent(layer.source, resolveLook, resolvePalette) ?: continue
            fxForLayer(cueId, layer, content, LayerTargets(fixtures, cueId, layer), out)
        }
        return out
    }

    /**
     * One layer's effect triples, appended to [out].
     *
     * Shared by [cookFx] and [cookAll] so the two cannot disagree about which effects a layer
     * spawns — the combined cook exists precisely to stop the programmer asking twice, and a second
     * copy of this fan-out would be a new way for the two answers to drift.
     */
    private fun fxForLayer(
        cueId: Int,
        layer: CookLayer,
        content: LayerContent,
        /** The layer's own target set, expanded once — see [LayerTargets]. */
        layerTargets: LayerTargets,
        out: MutableList<Triple<CookLayer, StoredFx, FxTargetsRef>>,
    ) {
        when (content) {
            // A Look lands whole (absolute-looks plan D1): every effect on its own target.
            is LayerContent.OfLook -> for (entry in content.look.effects) out.add(Triple(layer, entry.effect, entry.target))
            is LayerContent.OfPalette -> {
                val refs = layerTargets.refs
                val effect = content.palette.effect ?: return
                if (refs.isEmpty()) {
                    logger.warn(
                        "cue {}: palette '{}' holds an effect but its layer names no targets — skipping",
                        cueId, layer.source.name,
                    )
                    return
                }
                for (target in refs) out.add(Triple(layer, effect, FxTargetsRef.Single(target)))
            }
        }
    }

    // ─── One layer ──────────────────────────────────────────────────────

    /**
     * What a layer actually applies, once resolved.
     *
     * The two arms' rows differ in one place only — how a row's stored string becomes a value — which
     * is why they share [applyLayer] rather than getting a composer each. Everything else about a
     * layer's rows (targets supplying a template's generic rows and filtering bound ones, mask, blend,
     * amount, stomp, specificity, assertion recording) is identical, and duplicating it is how the two
     * would drift. Their effects differ in kind — a Look's are bound, a palette's is generic — which
     * [fxForLayer] reads off the arm.
     */
    private sealed interface LayerContent {
        /** Rows in `sortOrder`, in the shape [applyLayer] consumes. */
        val rows: List<SourceRow>

        /** A Look: literal values and its own effects. */
        class OfLook(val look: LookSnapshot) : LayerContent {
            override val rows: List<SourceRow> = look.rows.map {
                // A Look carries its fade **per row**, so two rows of one Look can move at
                // different speeds — the reason [SourceRow] holds the field rather than
                // [LayerContent] doing.
                SourceRow(it.target, it.attribute, it.value, it.elementKey, it.fadeDurationMs, it.byHead)
            }
        }

        /** A palette: [PaletteIntent]s, resolved per head by [PaletteResolver]. */
        class OfPalette(val palette: PaletteSnapshot) : LayerContent {
            // A palette has no element rows by construction — the column does not exist — so the
            // element skip in `applyLayer` simply never fires for this arm.
            override val rows: List<SourceRow> = palette.rows.map {
                // A palette's fade sits on the palette, not the row (see
                // `DaoPalettes.fadeDurationMs`): it is one gesture, so every row it writes moves
                // together. Copying it onto each row is what lets `applyLayer` treat both arms alike.
                SourceRow(it.target, it.attribute, it.value, elementKey = null, palette.fadeDurationMs)
            }
        }
    }

    /** One stored row, whichever kind of source it came from. */
    private class SourceRow(
        /**
         * Null only for a **generic template row** — a Look row is always bound (sweep item B6),
         * so [LayerContent.OfLook] never produces one.
         */
        val target: TargetRef?,
        val attribute: String,
        val value: String,
        val elementKey: String?,
        /**
         * How long this row's value should take to arrive, or null to snap.
         *
         * Carried through the cook because a *tracked* source has to fade like an *applied* one:
         * *Apply as values* writes literals into the programmer with the template's fade
         * (`applyPaletteToProgrammer`), and a tap on the same chip adds a layer that tracks it —
         * which used to snap, because the field stopped here (sweep item B1).
         */
        val fadeDurationMs: Long?,
        /** A Look group row's palette reference resolved per member — [LookRowEntry.byHead]. */
        val byHead: Map<String, Pair<String, String>>? = null,
    )

    private fun resolveContent(
        source: LayerSource,
        resolveLook: (UUID) -> LookSnapshot?,
        resolvePalette: (UUID) -> PaletteSnapshot?,
    ): LayerContent? = when (source.kind) {
        LayerSourceKind.LOOK -> resolveLook(source.uuid)?.let { LayerContent.OfLook(it) }
        LayerSourceKind.PALETTE -> resolvePalette(source.uuid)?.let { LayerContent.OfPalette(it) }
    }

    /** A single (fixture, property) contribution a layer wants to make, before blending. */
    private class Pending(
        val fixture: GroupableFixture,
        val attribute: String,
        val rawValue: String,
        /** The group this contribution arrived through, or null when the row named the fixture. */
        val groupKey: String?,
        /** The originating row's [SourceRow.fadeDurationMs]. */
        val fadeDurationMs: Long?,
        /**
         * The originating row's parsed [PaletteIntent], for a template layer; null for a Look.
         *
         * Parsed once **per row** rather than once per head (sweep item C8): the string belongs to
         * the row, so a template row fanned over a 24-head group used to parse the same value 24
         * times. Non-null exactly when the layer is a template — a row whose value is not an
         * intent is dropped whole, before it fans out.
         */
        val intent: PaletteIntent?,
        /** The row's own target before expansion — see [CueAssignmentResolver.Assignment.sourceTarget]. */
        val sourceTarget: TargetRef,
    ) {
        val isGroupOrigin: Boolean get() = groupKey != null
    }

    private fun applyLayer(
        fixtures: Fixtures,
        cueId: Int,
        layer: CookLayer,
        /** Rank among the contributing layers — see [CookWinner.index]. */
        layerIndex: Int,
        content: LayerContent,
        acc: LinkedHashMap<Key, Contribution>,
        /**
         * Collects `targetKey → properties` for everything this layer actually asserted — after the
         * mask, the property lookup and the value parse, so a masked-out or unparsable row is not
         * recorded as an assertion. See [CookResult] for the two things that read it.
         */
        asserted: MutableMap<String, MutableSet<String>>,
        /** The layer's own target set, expanded once by the caller — see [LayerTargets]. */
        layerTargets: LayerTargets,
    ) {
        val mask = try {
            parseFamilies(layer.attributeMask?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() })
        } catch (e: IllegalArgumentException) {
            logger.warn("cue {}: layer on '{}' has an unparsable mask — treating as unmasked: {}", cueId, layer.source.name, e.message)
            null
        }
        val blendMode = parseLayerBlendMode(layer.blendMode, layer.source.name, cueId)
        val amount = layer.amount.coerceIn(0.0, 1.0)

        // A palette layer's targets both *supply* targets to its generic rows and *filter* its bound
        // ones. A Look layer's are none ([LayerTargets]), so its rows land whole.
        val layerFixtures: List<Expanded>? = layerTargets.expanded

        // Memoised out of the row loop (sweep item C8): the rows of one source overwhelmingly name
        // the same handful of targets, so a 60-row Look re-expanded the same group 60 times — and
        // this also collapses the "group missing" warning to one line per target rather than one
        // per row. The allowed-set moved further out still, onto [LayerTargets].
        val rowExpansions = HashMap<TargetRef, List<Expanded>>()

        val pending = ArrayList<Pending>()
        for (row in content.rows) {
            // A template row's intent is the row's, not the head's — parse it here and drop the
            // whole row if it is not one, rather than repeating the parse and the warning per head.
            val intent = if (content is LayerContent.OfPalette) {
                parsePaletteIntent(row.value) ?: run {
                    logger.warn(
                        "cue {}: template '{}' — '{}' is not an intent for '{}' — skipping row",
                        cueId, layer.source.name, row.value, row.attribute,
                    )
                    continue
                }
            } else {
                null
            }
            val elementKey = row.elementKey
            if (elementKey != null) {
                // An **element row** — a Look's value for one cell of a multi-head fixture — composes
                // onto that cell, keyed by its element key beside its parent's (`FU-LOOK-ELEMENT-ROWS`,
                // closed by the busk-further plan's session 1). Only a Look has one, and it lands whole.
                val element = try {
                    fixtures.untypedGroupableFixture(elementKey)
                } catch (_: IllegalStateException) {
                    logger.warn("cue {}: layer on '{}' — element '{}' missing — skipping", cueId, layer.source.name, elementKey)
                    continue
                }
                pending.add(Pending(element, row.attribute, row.value, null, row.fadeDurationMs, intent, TargetRef.Fixture(elementKey)))
                continue
            }
            val rowTarget = row.target
            if (rowTarget == null) {
                // A **generic template row** — the only kind that reaches this arm now that a Look
                // row is always bound (sweep item B6). The message still names `source.kind` rather
                // than hard-coding "template": the arm is reached through a nullable field, and a
                // warning that lies about which entity it came from is worse than one word of
                // generality.
                if (layerFixtures == null) {
                    logger.warn(
                        "cue {}: {} '{}' has a row for '{}' that takes its targets from the layer, " +
                            "but the layer names none — skipping",
                        cueId, layer.source.kind, layer.source.name, row.attribute,
                    )
                    continue
                }
                val fanned = HashSet<Pair<String, String?>>()
                for (e in layerFixtures) {
                    for (head in headsForRow(fixtures, e.fixture, row.attribute, intent)) {
                        if (!fanned.add(head.targetKey to e.groupKey)) continue
                        pending.add(Pending(head, row.attribute, row.value, e.groupKey, row.fadeDurationMs, intent, e.sourceTarget))
                    }
                }
            } else {
                val rowFixtures = rowExpansions.getOrPut(rowTarget) {
                    expandTargets(fixtures, cueId, layer, listOf(rowTarget))
                }
                // A literal group row lands on the members with its attribute, as a cue's own does.
                val literalGroup = rowTarget is TargetRef.Group && intent == null && row.byHead == null
                val landing = if (!literalGroup) rowFixtures
                    else rowFixtures.filter { it.fixture.takesAttribute(row.attribute) }.ifEmpty { rowFixtures }
                for (e in landing) {
                    // `covers`, not key membership: a bound row spelled as a cell target lands under a
                    // layer on its parent exactly as an `elementKey` row does.
                    if (layerFixtures != null && !layerTargets.covers(e.fixture.targetKey)) continue
                    val byHead = row.byHead
                    for (head in headsForRow(fixtures, e.fixture, row.attribute, intent)) {
                        val (attribute, value) = if (byHead == null) row.attribute to row.value else byHead[head.targetKey] ?: continue
                        pending.add(Pending(head, attribute, value, e.groupKey, row.fadeDurationMs, intent, rowTarget))
                    }
                }
            }
        }

        // The whole-template colour rule, per head, before anything is accumulated. A template's
        // colour rows are facets of one output — an explicit amber row is there because the hex
        // alone did not get where the operator wanted — so a head missing one of them must take
        // none of them rather than a *different* colour under this template's name. Computed over
        // `pending` because that is where a row and the head it landed on have already been paired.
        // Empty for a Look layer, whose rows carry no intent.
        val hasColourRow = content is LayerContent.OfPalette && pending.any {
            PaletteAttribute.ofOrNull(it.attribute)?.family == AttributeFamily.COLOUR
        }
        val unmetColour: Map<String, String> = if (hasColourRow) {
            pending.groupBy { it.fixture.targetKey }.mapNotNull { (key, forFixture) ->
                val applicable = forFixture.mapNotNull { p -> p.intent?.let { p.attribute to it } }
                val requirement =
                    PaletteResolver.unmetColourRequirement(
                        forFixture.first().fixture, applicable, PaletteFanOut.mediaOf(forFixture.first().fixture, fixtures::fittedMediaFor),
                    )
                // Both arms drop the head's colour rows; the cook has no panel to stay quiet for, so
                // "no colour at all" and "no amber" are the same answer to it.
                when (requirement) {
                    is PaletteResolver.ColourRequirement.NotACandidate -> key to requirement.reason
                    is PaletteResolver.ColourRequirement.Unmet -> key to requirement.reason
                    PaletteResolver.ColourRequirement.Met -> null
                }
            }.toMap()
        } else {
            // Guarded rather than left to `unmetColourRequirement`'s own cheap early-out: the
            // grouping and the two allocations around it would otherwise run on every cook of every
            // beam, position and intensity template, for a check that can never fire.
            emptyMap()
        }

        fun contribute(p: Pending, attribute: String, category: AttributeCategory, override: CompositionRule, value: CueAssignmentResolver.AttributeValue) {
            // Recorded here, past every skip above, so an assertion means "this layer really put a
            // value on that key". The group alias goes in alongside the fixture key rather than
            // instead of it: within-cue suppression is checked per member (see
            // `FxEngine.processGroupFx`), the cross-cue overlap on the effect's own target.
            asserted.getOrPut(p.fixture.targetKey) { HashSet() }.add(attribute)
            p.groupKey?.let { asserted.getOrPut(it) { HashSet() }.add(attribute) }
            acc[Key(p.fixture.targetKey, attribute)] = Contribution(
                targetKey = p.fixture.targetKey,
                attribute = attribute,
                targetIsGroup = p.isGroupOrigin,
                category = category,
                compositionOverride = override,
                value = value,
                // The *last* layer to write a key owns it, blend mode notwithstanding: a MAX layer
                // that kept the value beneath still decided the outcome, so it is the honest answer
                // to "why is this fixture like this?".
                winner = CookWinner(layerIndex, layer.layerId, layer.source),
                fadeDurationMs = p.fadeDurationMs,
                bundleRole = bundleRoleOf(p.fixture, attribute),
                sourceTarget = p.sourceTarget,
                colourIsIntensity = HeadIntensity.colourIsIntensity(p.fixture, attribute),
                strobe = StrobeHead.of(p.fixture, attribute),
                step = SliderStep.of(p.fixture, attribute),
            )
        }
        val aims = LinkedHashMap<String, AimStage>()

        // Group-origin contributions first, then fixture-origin, so a source holding both a group
        // row and a fixture row for one member resolves fixture-wins — the same rule
        // [LookRegistry.expand] applies. `sortedBy` is stable, so row order survives within each
        // bucket.
        for (p in pending.sortedBy { if (it.isGroupOrigin) 0 else 1 }) {
            val unmet = unmetColour[p.fixture.targetKey]
            if (unmet != null &&
                PaletteAttribute.ofOrNull(p.attribute)?.family == AttributeFamily.COLOUR
            ) {
                // **Debug, not warn**, for the reason the per-row skip below gives: a template
                // pointed at a mixed rig meets this on every cook, and it is the editor's
                // resolves-to panel that tells an operator, once, before saving.
                logger.debug(
                    "cue {}: template '{}' — {} cannot serve its colour rows as a set ({})",
                    cueId, layer.source.name, p.fixture.targetKey, unmet,
                )
                continue
            }
            // A template row resolves per head **first**, because resolution is what decides which
            // property carries the value on this head — the MAC 250's colour is its `colourWheel`,
            // not an `rgbColour` it does not have. So the resolved name is what the mask, the
            // category lookup and the accumulator key use.
            val pendingIntent = p.intent
            val resolved: PaletteResolver.Resolution? =
                if (pendingIntent == null) {
                    null
                } else {
                    val resolution = PaletteResolver.resolve(
                        p.fixture, p.attribute, pendingIntent, PaletteFanOut.mediaOf(p.fixture, fixtures::fittedMediaFor),
                    )
                    if (!resolution.isSupported) {
                        // **Debug, not warn.** A head that cannot take the intent is the normal
                        // case for a template pointed at a mixed rig — a PAR with no pan is not a
                        // fault, and warning per head per cook would bury the real problems. The
                        // editor's "resolves to" panel is where an operator is told, before saving.
                        logger.debug(
                            "cue {}: template '{}' — {} cannot take {} ({})",
                            cueId, layer.source.name, p.fixture.targetKey, p.attribute, resolution.note,
                        )
                        continue
                    }
                    resolution
                }
            // A template's resolved name is already the head's own property; a stored Look row is
            // canonicalised, because it may spell the RGB colour any of the alias's three ways.
            val canonical = resolved?.attribute ?: canonicalAttributeName(p.attribute)
            if (mask != null && !maskAllows(mask, familyForAttribute(p.fixture, canonical))) continue
            val categoryInfo = fixtureCategoryFor(p.fixture, canonical)
            if (categoryInfo == null) {
                logger.warn(
                    "cue {}: {} '{}' — property '{}' not on '{}' — skipping",
                    cueId, layer.source.kind, layer.source.name, p.attribute, p.fixture.targetKey,
                )
                continue
            }
            val (category, override) = categoryInfo
            val incoming = resolved?.value
                ?: CueAssignmentResolver.parseAssignmentValue(
                    category, canonical, p.rawValue, settingBacked = isSettingBacked(p.fixture, canonical),
                )
            if (incoming == null) {
                logger.warn(
                    "cue {}: {} '{}' — invalid value '{}' for {}.{} — skipping",
                    cueId, layer.source.kind, layer.source.name, p.rawValue, p.fixture.targetKey, p.attribute,
                )
                continue
            }

            // A head's position and its fine pan and tilt compose together, after the rows (D8).
            if (incoming is CueAssignmentResolver.AttributeValue.Position && PositionFine.namesOf(p.fixture).isNotEmpty()) {
                val stage = aims.getOrPut(p.fixture.targetKey) { AimStage(p.fixture) }
                stage.position(Staged(p, canonical, category, override, resolved?.fine?.position ?: incoming))
                for ((fineName, fineValue) in resolved?.fine?.fines.orEmpty()) {
                    val (fineCategory, fineOverride) = fixtureCategoryFor(p.fixture, fineName) ?: continue
                    stage.fines[fineName] = Staged(p, fineName, fineCategory, fineOverride, fineValue)
                }
                continue
            }
            if (incoming is CueAssignmentResolver.AttributeValue.Slider && PositionFine.isFine(p.fixture, canonical)) {
                aims.getOrPut(p.fixture.targetKey) { AimStage(p.fixture) }.fines[canonical] = Staged(p, canonical, category, override, incoming)
                continue
            }
            contribute(p, canonical, category, override, blend(acc[Key(p.fixture.targetKey, canonical)]?.value, incoming, blendMode, amount))
        }
        for (stage in aims.values) composeAim(stage, amount, blendMode, acc, ::contribute)
    }

    /**
     * A local position row written without its fine takes none of a layer's fine with it: the fine
     * beneath goes to 0, so the head stands at the row's whole step (D8).
     */
    private fun clearLayerFineUnder(localRows: List<CueAssignmentResolver.Assignment>, acc: LinkedHashMap<Key, Contribution>) {
        val positioned = localRows.filter { it.value is CueAssignmentResolver.AttributeValue.Position }
        if (positioned.isEmpty()) return
        val local = localRows.mapTo(HashSet()) { Key(it.targetKey, it.attribute) }
        val byHead = positioned.associateBy { it.targetKey }
        for ((key, c) in acc) {
            if (c.winner == null || key in local) continue
            if (c.category != AttributeCategory.PAN_FINE && c.category != AttributeCategory.TILT_FINE) continue
            val row = byHead[key.targetKey] ?: continue
            acc[key] = c.copy(value = CueAssignmentResolver.AttributeValue.Slider(0u), winner = null, fadeDurationMs = row.fadeDurationMs, reference = null)
        }
    }

    /** One position or fine row a layer puts on a head, held until the layer's rows are all in. */
    private class Staged<T : CueAssignmentResolver.AttributeValue>(
        val pending: Pending,
        val attribute: String,
        val category: AttributeCategory,
        val override: CompositionRule,
        val value: T,
    )

    /** What one layer puts on one head's position and its fine pan and tilt. */
    private class AimStage(val fixture: GroupableFixture) {
        var position: Staged<CueAssignmentResolver.AttributeValue.Position>? = null
            private set
        val fines = LinkedHashMap<String, Staged<CueAssignmentResolver.AttributeValue.Slider>>()

        fun position(staged: Staged<CueAssignmentResolver.AttributeValue.Position>) {
            // A fixture's own position takes none of its group row's fine with it.
            if (!staged.pending.isGroupOrigin) fines.values.removeIf { it.pending.isGroupOrigin }
            position = staged
        }
    }

    /**
     * One layer's [stage] over what [acc] holds beneath it, **as one 16-bit value per axis** where the
     * head has a fine channel: a position written without its fine is whole steps, and a partial
     * amount crosses coarse and fine together. A position has no arithmetic, so every blend mode is an
     * ordered override, as [combine] says.
     */
    private fun composeAim(
        stage: AimStage,
        amount: Double,
        blendMode: BlendMode,
        acc: LinkedHashMap<Key, Contribution>,
        contribute: (Pending, String, AttributeCategory, CompositionRule, CueAssignmentResolver.AttributeValue) -> Unit,
    ) {
        val head = stage.fixture.targetKey
        val staged = stage.position
        val below = acc[Key(head, staged?.attribute ?: PaletteAttribute.POSITION.attribute)]?.value as? CueAssignmentResolver.AttributeValue.Position
        val incoming = staged?.value ?: below
        if (incoming == null) {
            // Fine rows with no position beneath them are each a channel of their own.
            for ((name, f) in stage.fines) {
                contribute(f.pending, name, f.category, f.override, blend(acc[Key(head, name)]?.value, f.value, blendMode, amount))
            }
            return
        }
        val sliders = PositionFine.of(stage.fixture)
        val written = HashMap<String, UByte>(2)
        fun axis(coarse: (CueAssignmentResolver.AttributeValue.Position) -> UByte, fineName: String?): UByte {
            val belowFine = fineName?.let { (acc[Key(head, it)]?.value as? CueAssignmentResolver.AttributeValue.Slider)?.value?.toInt() }
            val incomingFine = fineName?.let { stage.fines[it]?.value?.value?.toInt() }
            if (fineName == null || (incomingFine == null && (staged == null || belowFine == null))) {
                val to = coarse(incoming).toInt()
                val from = below?.let(coarse)?.toInt() ?: return to.toUByte()
                return (from + (to - from) * amount).toInt().coerceIn(0, 255).toUByte()
            }
            val to = coarse(incoming).toInt() * 256 + (incomingFine ?: 0)
            val from = below?.let { coarse(it).toInt() * 256 + (belowFine ?: 0) }
            val sixteen = if (from == null || amount >= 1.0) to else floor(from + (to - from) * amount).toInt().coerceIn(0, 0xFFFF)
            written[fineName] = (sixteen and 0xFF).toUByte()
            return (sixteen shr 8).toUByte()
        }
        val pan = axis({ it.pan }, sliders.panAttribute?.name)
        val tilt = axis({ it.tilt }, sliders.tiltAttribute?.name)
        if (staged != null) {
            contribute(staged.pending, staged.attribute, staged.category, staged.override, CueAssignmentResolver.AttributeValue.Position(pan, tilt))
        }
        for ((name, fine) in written) {
            val own = stage.fines[name]
            val (category, override) = own?.let { it.category to it.override } ?: fixtureCategoryFor(stage.fixture, name) ?: continue
            val pending = own?.pending ?: staged?.pending ?: continue
            contribute(pending, name, category, override, CueAssignmentResolver.AttributeValue.Slider(fine))
        }
    }

    /**
     * Where a row lands on one expanded head. A **template** row fans through [PaletteFanOut]: a
     * multi-head fixture whose property lives only on its cells — the Shehds' colour, on its three
     * zones — lands on those cells, where the parent alone would resolve nothing and be skipped
     * (venue-visit plan S1). A **Look** row (no intent) names the property it holds and lands where
     * it says, so it never fans.
     *
     * The generic arm dedupes by (cell, group), so a layer naming a bar *and* one of its cells
     * contributes that cell once — two contributions would blend twice under an amount below 1. The
     * group half of the key keeps the group-origin/fixture-origin pair the sort below relies on.
     */
    private fun headsForRow(
        fixtures: Fixtures,
        head: GroupableFixture,
        attribute: String,
        intent: PaletteIntent?,
    ): List<GroupableFixture> =
        if (intent == null) listOf(head) else PaletteFanOut.headsFor(head, attribute, fixtures::fittedMediaFor)

    /**
     * One expanded target: the fixture, and the group it came through if it came through one.
     *
     * Carries the group's *key* rather than the old boolean because the stomp overlap needs to name
     * it — an effect whose target is a group is matched on the group's own name.
     */
    private class Expanded(val fixture: GroupableFixture, val groupKey: String?) {
        /** The layer target this head came through, for a generic row: its group, else itself. */
        val sourceTarget: TargetRef get() = groupKey?.let { TargetRef.Group(it) } ?: TargetRef.Fixture(fixture.targetKey)
    }

    /**
     * A **palette** layer's own target set, expanded **once per layer** and shared by both halves of
     * the cook.
     *
     * The layer's targets supply targets to a palette's generic rows, filter its bound ones and name
     * where its effect runs. A Look layer names none (absolute-looks plan D1): its rows and effects
     * land whole, so [refs] is empty for one — whatever an older write left on it — and nothing it
     * holds is filtered.
     *
     * Both derived forms are computed **on first ask and only then**. A palette's effect runs on
     * [refs] as named and never expands them, which is what keeps a bare [cookFx] from paying
     * for an effect palette's layer — and, since [expandTargets] warns about a missing group, keeps
     * it from warning about one it had no reason to look up.
     *
     * Plain nullable fields rather than `by lazy`: this object is already the once-per-layer
     * allocation, and two `Lazy` delegates would add two more per layer for nothing.
     */
    private class LayerTargets(
        private val fixtures: Fixtures,
        private val cueId: Int,
        private val layer: CookLayer,
    ) {
        val refs: List<TargetRef> =
            if (layer.source.kind == LayerSourceKind.LOOK) emptyList() else layer.targets.map { it.target }

        private var expandedCache: List<Expanded>? = null

        /**
         * The layer's targets as fixtures, or null when the layer names none.
         *
         * Null is "unrestricted" — a different statement from naming targets that all resolved to
         * nothing, which yields an empty list and restricts everything away.
         */
        val expanded: List<Expanded>?
            get() {
                if (refs.isEmpty()) return null
                return expandedCache
                    ?: expandTargets(fixtures, cueId, layer, refs).also { expandedCache = it }
            }

        private var keysCache: Set<String>? = null

        /** [expanded] as a target-key set — the allowed-set for bound rows. */
        val keys: Set<String>
            get() = keysCache
                ?: (expanded?.mapTo(HashSet()) { it.fixture.targetKey } ?: emptySet<String>())
                    .also { keysCache = it }

        private var coverageCache: TargetCoverage? = null

        /**
         * Does this layer's target set cover [key]? [keys] membership, or — for a cell — its parent's
         * membership: the parent↔cell rule, read from [TargetCoverage.covers] rather than restated.
         */
        fun covers(key: String): Boolean {
            if (key in keys) return true
            val coverage = coverageCache ?: TargetCoverage { fixtures }.also { coverageCache = it }
            val held = keys.mapTo(HashSet()) { CueTargetDto(TargetRef.Fixture.TYPE, it) }
            return coverage.covers(held, CueTargetDto(TargetRef.Fixture.TYPE, key))
        }
    }

    /**
     * Expand targets to fixtures, remembering the originating group. Missing groups and fixtures are
     * logged at warn and skipped — stale data must not break cue apply.
     */
    private fun expandTargets(
        fixtures: Fixtures,
        cueId: Int,
        layer: CookLayer,
        targets: List<TargetRef>,
    ): List<Expanded> {
        val out = ArrayList<Expanded>()
        for (target in targets) {
            when (target) {
                is TargetRef.Group -> {
                    val group = try {
                        fixtures.untypedGroup(target.key)
                    } catch (_: IllegalStateException) {
                        logger.warn("cue {}: layer on '{}' — group '{}' missing — skipping", cueId, layer.source.name, target.key)
                        continue
                    }
                    // Every member, a cell as much as a whole fixture: a patch-loaded group holds only
                    // fixtures, but a member that is one head of a bar is still a head, and dropping it
                    // here would leave that head out of every layer on the group.
                    val members = group.fixtures
                    if (members.isEmpty()) {
                        logger.warn("cue {}: layer on '{}' — group '{}' has no members — skipping", cueId, layer.source.name, target.key)
                        continue
                    }
                    for (member in members) out.add(Expanded(member, target.key))
                }
                is TargetRef.Fixture -> {
                    // `untypedGroupableFixture`: a fixture-typed target whose key is an element key
                    // is a cell, and a template's generic rows fan over it like any other head.
                    val fixture = try {
                        fixtures.untypedGroupableFixture(target.key)
                    } catch (_: IllegalStateException) {
                        logger.warn("cue {}: layer on '{}' — fixture '{}' missing — skipping", cueId, layer.source.name, target.key)
                        continue
                    }
                    out.add(Expanded(fixture, null))
                }
            }
        }
        return out
    }

    // ─── Blending ───────────────────────────────────────────────────────

    /**
     * Parse a layer's stored blend mode, reusing the effect vocabulary ([BlendMode]) rather than
     * declaring a near-identical second enum. `ADDITIVE` therefore comes along for free; the
     * plan's four modes are the subset the UI offers.
     */
    private fun parseLayerBlendMode(raw: String, sourceName: String, cueId: Int): BlendMode =
        FxSpecCoercion.Lenient.blendMode(raw) { "cue $cueId layer on '$sourceName'" }

    /**
     * Combine [incoming] over [below] under [mode], then mix that result back over [below] by
     * [amount] — the grandMA3 Amount shape.
     *
     * When nothing is beneath, [below] stands in as the mode's **identity**: zero for
     * OVERRIDE / MAX / ADDITIVE, full-scale for MIN / MULTIPLY. That is what makes a lone dimmer
     * layer at amount 0.5 read as half intensity (mix from 0) while a lone MULTIPLY layer at
     * amount 1.0 reads as its own value (mix from 255), both of which are what an operator expects.
     *
     * Positions have no meaningful identity — halving a pan/tilt aims at a corner rather than
     * halfway — so a lone position layer stands at its own value whatever the amount, and only
     * interpolates once there is a real value beneath it.
     */
    private fun blend(
        below: CueAssignmentResolver.AttributeValue?,
        incoming: CueAssignmentResolver.AttributeValue,
        mode: BlendMode,
        amount: Double,
    ): CueAssignmentResolver.AttributeValue {
        val base = below?.takeIf { it::class == incoming::class } ?: identityFor(incoming, mode)
        val combined = combine(base, incoming, mode)
        return mix(base, combined, amount)
    }

    private fun identityFor(
        like: CueAssignmentResolver.AttributeValue,
        mode: BlendMode,
    ): CueAssignmentResolver.AttributeValue {
        val full = mode == BlendMode.MIN || mode == BlendMode.MULTIPLY
        return when (like) {
            is CueAssignmentResolver.AttributeValue.Slider ->
                CueAssignmentResolver.AttributeValue.Slider(if (full) 255u else 0u)
            is CueAssignmentResolver.AttributeValue.Setting ->
                CueAssignmentResolver.AttributeValue.Setting(if (full) 255u else 0u)
            is CueAssignmentResolver.AttributeValue.Colour ->
                CueAssignmentResolver.AttributeValue.Colour(
                    if (full) ExtendedColour(Color(255, 255, 255), 255u, 255u, 255u)
                    else ExtendedColour(Color(0, 0, 0), 0u, 0u, 0u)
                )
            // No identity — see [blend].
            is CueAssignmentResolver.AttributeValue.Position -> like
        }
    }

    private fun combine(
        base: CueAssignmentResolver.AttributeValue,
        incoming: CueAssignmentResolver.AttributeValue,
        mode: BlendMode,
    ): CueAssignmentResolver.AttributeValue {
        if (mode == BlendMode.OVERRIDE) return incoming
        fun scalar(a: Int, b: Int): Int = when (mode) {
            BlendMode.MAX -> maxOf(a, b)
            BlendMode.MIN -> minOf(a, b)
            BlendMode.MULTIPLY -> a * b / 255
            BlendMode.ADDITIVE -> a + b
            BlendMode.OVERRIDE -> b
        }.coerceIn(0, 255)

        return when (incoming) {
            is CueAssignmentResolver.AttributeValue.Slider -> {
                val a = (base as CueAssignmentResolver.AttributeValue.Slider).value.toInt()
                CueAssignmentResolver.AttributeValue.Slider(scalar(a, incoming.value.toInt()).toUByte())
            }
            // Discrete channels have no arithmetic meaning, but they are single-byte channel
            // values, so they combine numerically rather than being a special case.
            is CueAssignmentResolver.AttributeValue.Setting -> {
                val a = (base as CueAssignmentResolver.AttributeValue.Setting).channelValue.toInt()
                CueAssignmentResolver.AttributeValue.Setting(scalar(a, incoming.channelValue.toInt()).toUByte())
            }
            is CueAssignmentResolver.AttributeValue.Colour -> {
                val a = (base as CueAssignmentResolver.AttributeValue.Colour).value
                val b = incoming.value
                CueAssignmentResolver.AttributeValue.Colour(
                    ExtendedColour(
                        Color(
                            scalar(a.color.red, b.color.red),
                            scalar(a.color.green, b.color.green),
                            scalar(a.color.blue, b.color.blue),
                        ),
                        scalar(a.white.toInt(), b.white.toInt()).toUByte(),
                        scalar(a.amber.toInt(), b.amber.toInt()).toUByte(),
                        scalar(a.uv.toInt(), b.uv.toInt()).toUByte(),
                    )
                )
            }
            // Axis values don't combine — MAX of two positions is a third position nobody asked
            // for. Ordered override is the only sane rule, and it is what LTP does anyway.
            is CueAssignmentResolver.AttributeValue.Position -> incoming
        }
    }

    private fun mix(
        base: CueAssignmentResolver.AttributeValue,
        combined: CueAssignmentResolver.AttributeValue,
        amount: Double,
    ): CueAssignmentResolver.AttributeValue {
        if (amount >= 1.0) return combined
        fun lerp(a: Int, b: Int): Int = (a + (b - a) * amount).toInt().coerceIn(0, 255)
        return when (combined) {
            is CueAssignmentResolver.AttributeValue.Slider -> {
                val a = (base as CueAssignmentResolver.AttributeValue.Slider).value.toInt()
                CueAssignmentResolver.AttributeValue.Slider(lerp(a, combined.value.toInt()).toUByte())
            }
            // Discrete — snap at the halfway point, the same rule [CueAssignmentResolver.composeLtp]
            // uses for a Setting mid-crossfade. Interpolating an enum index is meaningless.
            is CueAssignmentResolver.AttributeValue.Setting -> if (amount < 0.5) base else combined
            is CueAssignmentResolver.AttributeValue.Colour -> {
                val a = (base as CueAssignmentResolver.AttributeValue.Colour).value
                CueAssignmentResolver.AttributeValue.Colour(blendExtendedColours(a, combined.value, amount))
            }
            is CueAssignmentResolver.AttributeValue.Position -> {
                val a = base as CueAssignmentResolver.AttributeValue.Position
                CueAssignmentResolver.AttributeValue.Position(
                    lerp(a.pan.toInt(), combined.pan.toInt()).toUByte(),
                    lerp(a.tilt.toInt(), combined.tilt.toInt()).toUByte(),
                )
            }
        }
    }
}
