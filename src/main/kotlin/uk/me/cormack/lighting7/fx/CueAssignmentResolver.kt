package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.CompositionRule
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.SliderStep
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.TargetRef
import java.awt.Color
import kotlin.math.floor

/**
 * Cue-layer composition resolver — merges [CueAttributeAssignment] rows from active cues
 * into a per-(target, property) value stream that [LayerResolver] consumes.
 *
 * See `docs/lighting-composition-model.md` §"Tier 4 — Cue attribute assignments".
 */
class CueAssignmentResolver {

    /**
     * A single contributor to Layer 4 from an active cue.
     *
     * @property cueId id of the contributing cue — used for logging / stomp overlap, and scopes
     *   [applySpecificity] (a direct row only drops group rows of the same cue).
     * @property priority cue-stack position or activation-order tie-break. Higher priority wins
     *   LTP, and — for HTP — priority matters only if values happen to tie.
     * @property fadeWeight crossfade progress in `[0, 1]`. 1 = fully in, 0 = fully out.
     * @property targetKey the fixture key. The caller pre-expands group assignments into
     *   per-member rows; the resolver never sees a group-level [targetKey].
     * @property targetIsGroup true when this row came from a group-scoped assignment (member
     *   row produced by group expansion). Lets [applySpecificity] drop the group-derived row
     *   when the same cue also asserts a direct fixture-level row on the same (fixture,
     *   property).
     * @property attribute property on the (resolved) fixture.
     * @property category property category — drives composition default when [compositionOverride]
     *   is [CompositionRule.UNSET].
     * @property compositionOverride per-property override from `@FixtureAttribute(composition = …)`.
     *   Use [CompositionRule.UNSET] to inherit from [category].
     * @property value the asserted value, type tagged.
     */
    data class Assignment(
        val cueId: Int,
        val priority: Int,
        val fadeWeight: Double,
        val targetKey: String,
        val targetIsGroup: Boolean,
        val attribute: String,
        val category: AttributeCategory,
        val compositionOverride: CompositionRule = CompositionRule.UNSET,
        val value: AttributeValue,
        /**
         * Which Look layer produced [value], when a layer did — see [CookWinner].
         *
         * Composition ignores it completely: this is an attribution, not an input. Two consumers read it, and both need the *winning* layer
         * rather than the set of layers that touched the key:
         *
         * - provenance, so "why is this fixture this colour?" can answer *Warm Wash* instead of
         *   *a cue* ([LayerResolver.currentCueLayerLayerWinners]);
         * - the programmer's layer stack, which stamps `ProgrammerStore.Slot.seq` from
         *   [CookWinner.index] so layer order behaves like write order.
         *
         * Null for a cue's **local** rows and for anything built outside [CueComposer.cook] —
         * local rows belong to no layer, which is the same thing as "not attributable to one".
         */
        val layerWinner: CookWinner? = null,
        /**
         * On a cue's own row, the layers' value under every own row on this key, or null where no layer
         * sets it. Composition ignores it; `GET /cues/{id}/cooked` says it.
         */
        val covers: CoveredLayerValue? = null,
        /** On a cue's own row, the own row directly beneath it, which shows first when this one goes. */
        val coversRow: CoveredOwnRow? = null,
        /**
         * How long this row's value should take to arrive on the rig, or null to snap.
         *
         * Composition ignores it, like [layerWinner] — it is a transmit-time instruction, not an
         * input. Read only by the publish paths, and only for the *winning* contributor per key:
         * a fade is a property of the row that decided the value, so a losing row's fade has
         * nothing to apply to. See [LayerResolver.CueLayerSnapshot.fadeDurations].
         *
         * Distinct from the per-cue `fadeDurationMs` a crossfade uses, which weights whole cues
         * against each other rather than ramping one channel; the two never run on one key at
         * once (see `FxEngine.publishCueLayerToControllers`).
         */
        val fadeDurationMs: Long? = null,
        /**
         * This row's part in a `bundleWithColour` bundle on [targetKey], or null for none:
         * [BundleRole.COLOUR] for the fixture's RGB colour, whose [ExtendedColour] carries the
         * emitters' W/A/UV, and [BundleRole.EMITTER] for a W/A/UV slider that shares its channel
         * with that component. [compose] reads it to let an emitter's composed value replace the
         * colour's copy (see [reconcileBundledEmitters]); nothing else does.
         *
         * Resolved from the class catalogue where the row is built (`buildCueAssignmentsForCue`,
         * [CueComposer]), because the resolver never sees a fixture. A hand-built row leaves it
         * null and so takes no part in the rule.
         */
        val bundleRole: BundleRole? = null,
        /**
         * The row this value came from, **before group expansion**: the cue's own assignment's
         * target, or the layer row's — a group own row's members all carry the group here, a cell
         * row its cell. Null for a row built outside the cue's cook.
         *
         * Composition ignores it, like [layerWinner]. One consumer reads it, `GET /cues/{id}/cooked`,
         * so the cue editor's Values grid can draw a group's own row on the group's row and write
         * it back there (show-cue-editing plan §3.8) — [targetKey] names a member by then.
         */
        val sourceTarget: TargetRef? = null,
        /**
         * The palette this row's value is a reference to (palette-references plan D6), or null for a
         * literal. Composition ignores it; provenance reads the winning row's.
         */
        val reference: java.util.UUID? = null,
        /**
         * The replacing stack this row folds in, or null for a row that composes by the key's rule
         * (busk-stack plan D7) — [CueHolds]' [CueStamp.replaceGroup], stamped by [CueAssignmentLayer].
         * A positive group is a stack's id; a negative one a single cue's ([ownReplaceGroup]).
         */
        val replaceGroup: Int? = null,
        /**
         * Whether this row is the colour mix (COLOUR, WHITE, AMBER) of a head with no dimmer, its own
         * or its parent's ([HeadIntensity.colourIsIntensity]): its colour is its level, so with nothing
         * to cross to [composeLtp] fades it from and to black with its cue's weight, as an HTP level
         * fades. Resolved where the row is built, as [bundleRole] is; a hand-built row leaves it false.
         */
        val colourIsIntensity: Boolean = false,
        /**
         * On a strobe's row, what its head's strobe channel is, for [StrobeStep] to step it by. Resolved
         * where the row is built, as [bundleRole] is; a hand-built row leaves it null and composes LTP.
         */
        val strobe: StrobeHead? = null,
        /**
         * Where a crossfade of this row's slider steps, or null for one that fades throughout. Resolved
         * where the row is built, as [bundleRole] is.
         */
        val step: SliderStep? = null,
        /**
         * On the place Move in dark keeps a dark head in, the one cue it may lie under: the cue that
         * flies the head in from it. Null for a place no cue flies from, and for every other row.
         * Read by [CueAssignmentLayer] alone.
         */
        val flyInCueId: Int? = null,
    )

    /** See [Assignment.bundleRole]. */
    enum class BundleRole { COLOUR, EMITTER }

    /**
     * Typed property value carrying enough information for the composition rule to merge
     * contributors. Stored at property level, not channel level — conversion to channel values
     * happens in [LayerResolver] via the fixture patch.
     */
    sealed class AttributeValue {
        data class Slider(val value: UByte) : AttributeValue()
        data class Colour(val value: ExtendedColour) : AttributeValue()
        data class Position(val pan: UByte, val tilt: UByte) : AttributeValue()
        data class Setting(val channelValue: UByte) : AttributeValue()

        /**
         * Inverse of [parseAssignmentValue] — emits the canonical string form that round-trips
         * back through the parser. Used by `snapshot-from-live` to serialise live Layer 4
         * state into [uk.me.cormack.lighting7.models.CueAttributeAssignmentDto] rows.
         *
         * Format:
         * - [Slider] / [Setting]: unsigned decimal `"0".."255"`.
         * - [Colour]: [ExtendedColour.toSerializedString] (`"#rrggbb"` + optional `w` / `a` / `uv` tags).
         * - [Position]: `"pan,tilt"` (each `"0".."255"`).
         *
         * Round-trip invariant: `parseAssignmentValue(category, name, v.serialize()) == v` for
         * every [AttributeValue] instance, provided (category, name) matches what produced it.
         * See `CueAssignmentResolverTest`.
         */
        fun serialize(): String = when (this) {
            is Slider -> value.toInt().toString()
            is Setting -> channelValue.toInt().toString()
            is Colour -> value.toSerializedString()
            is Position -> "${pan.toInt()},${tilt.toInt()}"
        }
    }

    companion object {
        /** No rows — composes to nothing at any weights. */
        val EMPTY_COOK = Cook(emptyList())

        private val EMPTY_COMPOSED = Composed(emptyMap(), emptyMap())

        /** The cue id a replacing fold's floor composes under: no cue's, and no fade weight's. */
        private const val FLOOR_CUE_ID = Int.MIN_VALUE

        /** Weight enough to be crossed from, too little to cover anything ([standing]). */
        private const val BARELY_IN = 1e-6

        /**
         * The weight a replacing stack leaves [effect] on a key with [groups] (busk-stack plan D8): the
         * product of (1 − *W*) over the groups that hold it back — 1 where none does, 0 under a group
         * fully in. A programmer-band effect is never held back.
         */
        fun replacedWeight(groups: List<ReplacingGroup>?, priority: Int, cueId: Int?, stackOf: (Int) -> Int?): Double {
            if (groups.isNullOrEmpty() || FxEngine.isProgrammerFxPriority(priority)) return 1.0
            var weight = 1.0
            for (group in groups) if (group.holdsBack(priority, cueId, stackOf)) weight *= (1.0 - group.weight)
            return weight
        }

        /**
         * Flatten a [resolveIndexed]-shaped map to per-[Key] entries. The one place the
         * nested→flat key construction lives — [resolve] and
         * [LayerResolver.CueLayerSnapshot.state] must agree on key identity, and two copies
         * of this loop would let them silently diverge.
         */
        fun flattenIndexed(
            indexed: Map<String, Map<String, AttributeValue>>,
        ): Map<Key, AttributeValue> {
            if (indexed.isEmpty()) return emptyMap()
            val out = HashMap<Key, AttributeValue>()
            for ((targetKey, attributes) in indexed) {
                for ((attribute, value) in attributes) {
                    out[Key.fixture(targetKey, attribute)] = value
                }
            }
            return out
        }

        /**
         * Parse the canonical string form of a [CueAttributeAssignment][uk.me.cormack.lighting7.models.CueAttributeAssignmentDto]
         * value into a typed [AttributeValue].
         *
         * Dispatch uses [attribute] first (to pick up the synthetic "position" property,
         * which has no dedicated [AttributeCategory] entry) and falls back to [category]:
         *
         * - `attribute == "position"` (case-insensitive): `"pan,tilt"` (each `0..255`) →
         *   [AttributeValue.Position]. This matches the `createFixtureTargetForCue` special case.
         * - [AttributeCategory.COLOUR]: hex / named / extended string consumed by
         *   [parseExtendedColour] → [AttributeValue.Colour]. A **palette reference**
         *   (`pal:{uuid}`) returns null: every reader resolves one per head before parsing
         *   ([PaletteReferences]), and letting one through would hand [parseExtendedColour] an
         *   unparseable string, which answers white.
         *   **Unless [settingBacked]**: a COLOUR property backed by a slot channel (a colour wheel,
         *   a gel scroller) stores and is written slot levels, so a plain `"0".."255"` is a
         *   [AttributeValue.Setting] there. A level is read first because the colour parse would
         *   take `"128"` for the hex shorthand `#112288`, which a slot channel cannot take — the
         *   writer drops a colour on anything but an RGB property. Anything else still parses as
         *   a colour, as before.
         * - [AttributeCategory.SETTING] / [AttributeCategory.OTHER] and the other wheel-like roles:
         *   `"0".."255"` → [AttributeValue.Setting] — **unless [settingBacked] is false**: a plain
         *   slider filed under one of them (a MAC 250's gobo rotation) is an [AttributeValue.Slider],
         *   because the cue layer's output target follows the value's type. Null keeps the
         *   category's reading.
         * - Every other category (intensity-like and axis sliders): `"0".."255"` →
         *   [AttributeValue.Slider] — **unless [settingBacked]**: a slider-category property backed
         *   by a slot channel (the Robe ColorSpot 575's stepped zoom, fixture-optics plan D2) is a
         *   [AttributeValue.Setting], because the cue layer picks its output target from the value's
         *   type and a slider target finds no slider on a setting, silently writing nothing.
         *
         * Returns `null` if the string doesn't parse for the given category — the caller should
         * log at warn and skip the assignment, never throw.
         */
        fun parseAssignmentValue(
            category: AttributeCategory,
            attribute: String,
            value: String,
            settingBacked: Boolean? = null,
        ): AttributeValue? {
            val trimmed = value.trim()
            if (attribute.equals("position", ignoreCase = true)) {
                val parts = trimmed.split(",")
                if (parts.size != 2) return null
                val pan = parts[0].trim().toUByteParam() ?: return null
                val tilt = parts[1].trim().toUByteParam() ?: return null
                return AttributeValue.Position(pan, tilt)
            }
            return when (category) {
                AttributeCategory.COLOUR -> {
                    val level = if (settingBacked == true) trimmed.toUByteParam() else null
                    if (level != null) AttributeValue.Setting(level)
                    else if (isPaletteColourRef(trimmed)) null
                    else runCatching { AttributeValue.Colour(parseExtendedColour(trimmed)) }.getOrNull()
                }
                AttributeCategory.SETTING, AttributeCategory.OTHER,
                AttributeCategory.GOBO, AttributeCategory.GOBO_ROTATION,
                AttributeCategory.GOBO_ROTATION_MODE,
                AttributeCategory.PRISM, AttributeCategory.PRISM_ROTATION,
                AttributeCategory.LED_MACRO, AttributeCategory.MOVEMENT_MACRO ->
                    trimmed.toUByteParam()?.let { level ->
                        if (settingBacked == false) AttributeValue.Slider(level) else AttributeValue.Setting(level)
                    }
                // Continuous positions: FOCUS, ZOOM, IRIS, FROST, PAN/TILT, DIMMER… — a slot level
                // where the property is backed by a setting (a stepped zoom).
                else ->
                    trimmed.toUByteParam()?.let { if (settingBacked == true) AttributeValue.Setting(it) else AttributeValue.Slider(it) }
            }
        }
    }

    /**
     * Per-cue crossfade weights layered on top of each row's own [Assignment.fadeWeight].
     *
     * The engine used to fold these in by `copy`-ing every fading row before composing, which
     * on a crossfade frame meant one new [Assignment] per live row at ~62 fps *and* a fresh
     * [Cook] each time, because the copies were new objects. Passing the lookup down instead
     * leaves the row set — and therefore the cook — untouched for the whole fade.
     *
     * Only cues mid-fade have an entry; a missing one means 1.0, and an empty map is the
     * steady state, which short-circuits to the row's own weight.
     */
    class FadeWeights internal constructor(
        private val byCue: Map<Int, Double>,
        /** Which cues cross, for HTP ([composeHtpScalar]). Null, or a cue not in it, composes on its own. */
        private val crossings: CueCrossings?,
        private val crossingScale: Double = 1.0,
        /** The cue effects that light heads, for a strobe's step ([StrobeStep]); null knows of none. */
        internal val levelFx: LevelFx? = null,
        /** Composing at these weights leaves no trace in the crossings ([darken]). */
        private val readOnly: Boolean = false,
        /** By cue, whether it shows its stepped settings, where its lane rather than its weight says so. */
        private val shows: Map<Int, Boolean> = emptyMap(),
        /** The weights of each part of the rig, while lanes tell them apart ([CueFades]); these are then none's. */
        private val parts: Parts? = null,
        /** Whether [shows] stands in for the weights. */
        private val stepping: Boolean = false,
        /** By cue, the way its colour crosses, for one whose lane has it go round the wheel. */
        private val paths: Map<Int, ColourPath> = emptyMap(),
    ) {
        constructor(byCue: Map<Int, Double>) : this(byCue, crossings = null)

        /** Each part of the rig's own weights ([CueFades]). */
        internal interface Parts {
            val all: Collection<FadeWeights>

            fun at(targetKey: String, family: AttributeFamily): FadeWeights
        }

        /** The weights [family] on [targetKey] fades by. */
        internal fun at(targetKey: String, family: AttributeFamily): FadeWeights = parts?.at(targetKey, family) ?: this

        /** The weights [row] fades by. */
        internal fun at(row: Assignment): FadeWeights = parts?.at(row.targetKey, MoveInDarkPlanner.familyOf(row)) ?: this

        /** Whether [cueId] shows its stepped settings, null where its weight says. */
        internal fun shows(cueId: Int): Boolean? = if (shows.isEmpty()) null else shows[cueId]

        /** Whether any cue's lane says when its settings change. */
        internal val steps: Boolean get() = shows.isNotEmpty()

        /** The way [cueId]'s colour crosses. */
        internal fun colourPath(cueId: Int): ColourPath = (if (paths.isEmpty()) null else paths[cueId]) ?: ColourPath.STRAIGHT

        /** These weights for a stepped setting: a cue whose lane says is on or off, with nothing between. */
        internal val stepped: FadeWeights by lazy(LazyThreadSafetyMode.NONE) {
            FadeWeights(byCue, crossings, crossingScale, levelFx, readOnly, shows, stepping = true, paths = paths)
        }

        /** [assignment]'s effective weight for this frame. */
        fun of(assignment: Assignment): Double =
            if (byCue.isEmpty() && !stepping) assignment.fadeWeight
            else assignment.fadeWeight * ofCue(assignment.cueId)

        /** [cueId]'s crossfade weight alone, 1.0 when it is not fading. */
        fun ofCue(cueId: Int): Double {
            if (stepping) shows[cueId]?.let { return if (it) 1.0 else 0.0 }
            return byCue[cueId] ?: 1.0
        }

        /** Whether [cueId] is in a fade, either way. */
        internal fun fades(cueId: Int): Boolean = leaves(cueId) || ofCue(cueId) < 1.0

        /** [CueCrossings.turnedAt]. */
        internal fun turnedAt(cueId: Int): Int = crossings?.turnedAt(cueId) ?: 0

        /** [CueCrossings.stoodAt]. */
        internal fun stoodAt(cueId: Int): Int = crossings?.stoodAt(cueId) ?: 0

        /** [CueCrossings.darkened]. */
        internal val darkened: Map<Int, Set<HeadIntensity.LevelAttribute>>
            get() = when {
                parts == null -> crossings?.darkened.orEmpty()
                parts.all.all { it.darkened.isEmpty() } -> emptyMap()
                else -> HashMap<Int, Set<HeadIntensity.LevelAttribute>>().also { out ->
                    for (part in parts.all) for ((cueId, dark) in part.darkened) out.merge(cueId, dark, Set<HeadIntensity.LevelAttribute>::plus)
                }
            }

        /** [CueCrossings.darken]. */
        internal fun darken(cueId: Int, level: HeadIntensity.LevelAttribute) {
            if (!readOnly) crossings?.darken(cueId, level)
        }

        /** Whether no cue is in a fade. */
        internal val steady: Boolean get() = parts?.all?.all { it.steady } ?: byCue.isEmpty()

        /** Whether [cueId] is in a fade that takes it off. */
        fun leaves(cueId: Int): Boolean = crossings != null && crossings.leaves(cueId)

        /** Whether [cueId] crosses with another cue. */
        fun crosses(cueId: Int): Boolean = crossings != null && crossings.crosses(cueId)

        /** [cueId]'s share against [other], null when the two do not cross ([CueCrossings]). */
        fun share(cueId: Int, other: Int): Double? = crossings?.share(cueId, other)?.let { it * crossingScale }

        /** [cueIds] alone, each at its weight × [scale]. */
        fun scaled(cueIds: Iterable<Int>, scale: Double) =
            FadeWeights(cueIds.associateWith { ofCue(it) * scale }, crossings, crossingScale * scale, levelFx, readOnly, paths = paths)

        /** These weights, for a composition that is not the stage's. */
        internal fun forReading(): FadeWeights = FadeWeights(
            byCue, crossings, crossingScale, levelFx, readOnly = true, shows,
            parts?.let { live ->
                object : Parts {
                    override val all = live.all.map { it.forReading() }
                    override fun at(targetKey: String, family: AttributeFamily) = live.at(targetKey, family).forReading()
                }
            },
            paths = paths,
        )

        companion object {
            /** No crossfade in flight — every row composes at its own weight. */
            val NONE = FadeWeights(emptyMap())
        }
    }

    /**
     * The weight-independent half of [resolveIndexed]: the specificity-filtered, per-target,
     * per-property contributor buckets with their composition rule already chosen.
     *
     * Every input to both is the row set alone — `targetIsGroup`, `category`,
     * `compositionOverride`, `bundleRole`, and the asserted values — so a crossfade can cook
     * once when the rows change and recompose per frame at new [FadeWeights]. See
     * [LayerResolver.reweightAssignments], which owns the cached instance and the invariant
     * that keeps it valid.
     */
    class Cook internal constructor(
        internal val targets: List<CookedTarget>,
    ) {
        /** The strobes that can be closed here, whose levels a fade leaves out ([StrobeStep.shut]). */
        internal val shutters: List<StrobeStep> = targets.flatMap { it.strobes }.filter { it.canShut }
    }

    /** One target's buckets — the outer level of [resolveIndexed]'s output. */
    internal class CookedTarget(
        val targetKey: String,
        val attributes: List<Bucket>,
        /**
         * This target's colour-and-emitters bundle, **only when it composes both halves** — null
         * otherwise, which is every target but the few that hold both, so [compose]'s per-frame
         * pass costs a null check. See [reconcileBundledEmitters].
         */
        val bundle: BundleBuckets? = null,
        /** This target's position and its fine rows, only when it composes both. See [reconcilePositionFine]. */
        val positionFine: PositionFineBuckets? = null,
    ) {
        /** Its strobes, which [composeFull] steps rather than composing by rule. */
        var strobes: List<StrobeStep> = emptyList()
            internal set
    }

    /** A target's `position` bucket and its fine pan and tilt buckets, each null where the target has none. */
    internal class PositionFineBuckets(val position: Bucket, val panFine: Bucket?, val tiltFine: Bucket?)

    /** The target's [BundleRole.COLOUR] property and its [BundleRole.EMITTER] buckets. */
    internal class BundleBuckets(val colourAttribute: String, val emitters: List<Bucket>)

    /** One (target, property)'s contributors and the rule that combines them. */
    internal class Bucket(
        val attribute: String,
        val contributors: List<Assignment>,
        val rule: CompositionRule,
    ) {
        /** Whether a replacing stack's row is among [contributors] (busk-stack plan D7): [compose] folds it. */
        val replacing: Boolean = contributors.any { it.replaceGroup != null }

        val family: AttributeFamily = MoveInDarkPlanner.familyOf(contributors.first())
    }

    /**
     * One replacing stack on one key at one frame (busk-stack plan D7): its [group], the lowest
     * priority its rows on the key hold ([position]) — below which what composes is blended out — the
     * combined fade [weight] of those rows, and the cues they are, whose own effects it never holds back.
     */
    class ReplacingGroup(val group: Int, val position: Int, val weight: Double, val cueIds: Set<Int>) {
        /** The stack, for a group a stack's hold gives; null for a single cue's own ([ownReplaceGroup]). */
        val stackId: Int? get() = group.takeIf { it > 0 }

        /**
         * Whether this group holds back an effect at [priority] owned by [cueId]: it sits below the
         * group, and is neither one of its cues' nor its stack's — [stackOf] reads a priority back to
         * the stack whose rank it is in (`StackRanks.stackAt`; P3, a live or releasing stack's rank is
         * its own), so a cue the stack is fading out keeps its effects too.
         */
        fun holdsBack(priority: Int, cueId: Int?, stackOf: (Int) -> Int?): Boolean =
            priority < position && (cueId == null || cueId !in cueIds) &&
                !(stackId != null && stackOf(priority) == stackId)
    }

    /** [compose]'s values, and every key a replacing stack sets with the groups on it, low to high. */
    class Composed(
        val index: Map<String, Map<String, AttributeValue>>,
        val replaced: Map<String, Map<String, List<ReplacingGroup>>>,
    )

    /**
     * Group [assignments] by target then property, apply specificity, and pick each bucket's
     * composition rule — everything [compose] can do before it knows the frame's weights.
     *
     * Specificity rule: when a cue asserts both a group assignment (expanded to member rows
     * with `targetIsGroup = true`) and a direct fixture-level row for the same member, that
     * cue's fixture-level row wins. See [applySpecificity].
     */
    fun cook(assignments: List<Assignment>): Cook {
        if (assignments.isEmpty()) return EMPTY_COOK

        val grouped = HashMap<String, HashMap<String, MutableList<Assignment>>>()
        for (a in assignments) {
            grouped.getOrPut(a.targetKey) { HashMap() }
                .getOrPut(a.attribute) { mutableListOf() }
                .add(a)
        }

        val targets = ArrayList<CookedTarget>(grouped.size)
        for ((targetKey, attributes) in grouped) {
            val buckets = ArrayList<Bucket>(attributes.size)
            for ((attribute, contributors) in attributes) {
                val effective = applySpecificity(contributors)
                if (effective.isEmpty()) continue
                // One property shares one override, so the first contributor's is every one's — but a
                // pad hold's rows are LTP whatever the property's rule, and any of them makes it LTP.
                val rule = if (effective.any { it.compositionOverride == CompositionRule.LTP }) {
                    CompositionRule.LTP
                } else {
                    effective.first().let {
                        it.compositionOverride.takeUnless { r -> r == CompositionRule.UNSET } ?: it.category.defaultComposition
                    }
                }
                buckets.add(Bucket(attribute, effective, rule))
            }
            if (buckets.isNotEmpty()) targets.add(CookedTarget(targetKey, buckets, bundleOf(buckets), positionFineOf(buckets)))
        }
        attachStrobes(targets)
        return Cook(targets)
    }

    /** Give each target its [StrobeStep]s, which read the level rows of the head's parent and elements too. */
    private fun attachStrobes(targets: List<CookedTarget>) {
        var byKey: Map<String, CookedTarget>? = null
        for (target in targets) {
            for (bucket in target.attributes) {
                if (bucket.contributors.none { it.strobe != null }) continue
                val index = byKey ?: targets.associateBy { it.targetKey }.also { byKey = it }
                val step = StrobeStep.of(bucket.attribute, bucket.contributors) { key, attribute ->
                    index[key]?.attributes?.firstOrNull { it.attribute == attribute }?.contributors.orEmpty()
                } ?: continue
                target.strobes += step
            }
        }
    }

    /**
     * The position and fine buckets [reconcilePositionFine] reads for one target, or null when there is
     * nothing to reconcile: no LTP position, or no fine row beside it. A replacing stack's bucket folds
     * by its own rule and is left as it composes.
     */
    private fun positionFineOf(buckets: List<Bucket>): PositionFineBuckets? {
        var position: Bucket? = null
        var panFine: Bucket? = null
        var tiltFine: Bucket? = null
        for (bucket in buckets) {
            if (bucket.replacing || bucket.rule == CompositionRule.HTP) continue
            val first = bucket.contributors.first()
            when {
                first.value is AttributeValue.Position -> position = bucket
                first.value !is AttributeValue.Slider -> {}
                first.category == AttributeCategory.PAN_FINE -> panFine = bucket
                first.category == AttributeCategory.TILT_FINE -> tiltFine = bucket
            }
        }
        if (position == null || (panFine == null && tiltFine == null)) return null
        return PositionFineBuckets(position, panFine, tiltFine)
    }

    /**
     * The bundle [reconcileBundledEmitters] must apply for one target, or null when there is
     * nothing to reconcile — no colour bucket, or no emitter bucket beside it.
     */
    private fun bundleOf(buckets: List<Bucket>): BundleBuckets? {
        var emitters: ArrayList<Bucket>? = null
        var colour: String? = null
        for (bucket in buckets) {
            val first = bucket.contributors.first()
            when (first.bundleRole) {
                BundleRole.COLOUR -> if (first.value is AttributeValue.Colour) colour = bucket.attribute
                BundleRole.EMITTER -> if (first.value is AttributeValue.Slider) {
                    val list = emitters ?: ArrayList<Bucket>(3)
                    list.add(bucket)
                    emitters = list
                }
                null -> {}
            }
        }
        val found = emitters
        return if (colour != null && found != null) BundleBuckets(colour, found) else null
    }

    /**
     * Compose a [Cook] at one frame's [weights], indexed `targetKey → attribute → value` —
     * the shape [LayerResolver]'s hot-path index wants, built directly so a publish doesn't
     * also materialise a flat [Key]-keyed duplicate of the same data (or a compound [Key] per
     * row).
     *
     * Complexity: O(n) over contributors, into O(distinct (key, property)) output entries.
     * This runs on cue apply *and once per crossfade frame (~62 fps)* — the nested maps it
     * allocates land on a hot path; keep it lean.
     */
    fun compose(cook: Cook, weights: FadeWeights): Map<String, Map<String, AttributeValue>> = composeFull(cook, weights).index

    /** [compose], with the keys a replacing stack sets ([Composed.replaced]) — what the engine publishes. */
    fun composeFull(cook: Cook, weights: FadeWeights): Composed {
        if (cook.targets.isEmpty()) return EMPTY_COMPOSED
        val out = HashMap<String, Map<String, AttributeValue>>(cook.targets.size)
        var replaced: HashMap<String, Map<String, List<ReplacingGroup>>>? = null
        val shut = shutLevels(cook, weights)
        for (target in cook.targets) {
            val shutHere = shut?.get(target.targetKey)
            val composed = HashMap<String, AttributeValue>(target.attributes.size)
            var targetReplaced: HashMap<String, List<ReplacingGroup>>? = null
            for (bucket in target.attributes) {
                val here = weightsOf(target, bucket, weights)
                if (bucket.replacing) {
                    val groups = ArrayList<ReplacingGroup>(2)
                    composed[bucket.attribute] = composeReplaced(bucket, here, groups, shutHere?.get(bucket.attribute))
                    if (groups.isNotEmpty()) {
                        val map = targetReplaced ?: HashMap<String, List<ReplacingGroup>>().also { targetReplaced = it }
                        map[bucket.attribute] = groups
                    }
                } else {
                    val rows = shutHere?.get(bucket.attribute)?.let { leaveOut(bucket.contributors, it.cueIds) } ?: bucket.contributors
                    composed[bucket.attribute] = composeByRule(bucket.rule, rows, here)
                }
            }
            for (strobe in target.strobes) {
                val value = strobe.at(weights.at(target.targetKey, AttributeFamily.INTENSITY), composed)
                if (value != null) composed[strobe.attribute] = value else composed.remove(strobe.attribute)
            }
            target.bundle?.let { reconcileBundledEmitters(composed, it) }
            target.positionFine?.let { reconcilePositionFine(composed, it, weights.at(target.targetKey, AttributeFamily.POSITION)) }
            out[target.targetKey] = composed
            targetReplaced?.let { (replaced ?: HashMap<String, Map<String, List<ReplacingGroup>>>().also { m -> replaced = m })[target.targetKey] = it }
        }
        return Composed(out, replaced ?: emptyMap())
    }

    /** The weights [bucket] fades by: its lane's, taken as on or off where it steps when the lane says. */
    private fun weightsOf(target: CookedTarget, bucket: Bucket, weights: FadeWeights): FadeWeights {
        val here = weights.at(target.targetKey, bucket.family)
        return if (here.steps && bucket.rule != CompositionRule.HTP && stepsByLane(bucket.contributors, here)) here.stepped else here
    }

    /** Whether [rows]' value steps from one side of a fade whose lane says when to the other, or to what lies beneath. */
    private fun stepsByLane(rows: List<Assignment>, weights: FadeWeights): Boolean = when (rows.first().value) {
        is AttributeValue.Setting -> true
        is AttributeValue.Slider -> {
            val step = rows.firstNotNullOfOrNull { it.step }
            val (timed, others) = rows.partition { weights.shows(it.cueId) != null }
            val sides = if (timed.size > 1) timed else timed + listOfNotNull(others.maxByOrNull { it.priority })
            step != null && sides.any { a -> sides.any { b -> step.crosses(scalarOf(a), scalarOf(b)) } }
        }
        else -> false
    }

    /**
     * The levels a closed shutter leaves out of this frame's fade, target → attribute → whose; null for none. A cue
     * going out stays out of one once it is, though the cue that closed on it goes first.
     */
    private fun shutLevels(cook: Cook, weights: FadeWeights): Map<String, Map<String, ShutLevel>>? {
        if (weights.steady || (cook.shutters.isEmpty() && weights.darkened.isEmpty())) return null
        val levels = HashMap<String, HashMap<String, ShutLevel>>()
        fun at(level: HeadIntensity.LevelAttribute) = levels.getOrPut(level.targetKey) { HashMap() }.getOrPut(level.attribute) { ShutLevel() }
        for (strobe in cook.shutters) {
            val lane = weights.at(strobe.targetKey, AttributeFamily.INTENSITY)
            val shut = strobe.shut(lane)
            for (level in strobe.levels) {
                val here = at(level)
                here.closer = { cueId, before -> strobe.closedOn(cueId, before, lane) }
                for (cueId in shut ?: continue) {
                    here.cueIds += cueId
                    if (lane.leaves(cueId)) lane.darken(cueId, level)
                }
            }
        }
        for ((cueId, dark) in weights.darkened) for (level in dark) at(level).cueIds += cueId
        return levels
    }

    /**
     * The cues left out of one level attribute, and whether the shutter over it is closed on a cue at one end of the
     * fade ([StrobeStep.closedOn]), null where only cues that have gone closed it.
     */
    private class ShutLevel(val cueIds: MutableSet<Int> = HashSet(2), var closer: ((cueId: Int, before: Boolean) -> Boolean)? = null)

    /** [rows] with those of [cueIds] at no level. */
    private fun leaveOut(rows: List<Assignment>, cueIds: Set<Int>): List<Assignment> {
        if (rows.none { it.cueId in cueIds }) return rows
        return rows.map { row ->
            if (row.cueId !in cueIds) return@map row
            row.copy(
                value = when (row.value) {
                    is AttributeValue.Slider -> AttributeValue.Slider(0u)
                    is AttributeValue.Setting -> AttributeValue.Setting(0u)
                    is AttributeValue.Colour -> AttributeValue.Colour(ExtendedColour.BLACK)
                    is AttributeValue.Position -> row.value
                },
            )
        }
    }

    private fun composeByRule(rule: CompositionRule, contributors: List<Assignment>, weights: FadeWeights): AttributeValue =
        when (rule) {
            CompositionRule.HTP -> composeHtp(contributors, weights)
            CompositionRule.LTP -> composeLtp(contributors, weights)
            CompositionRule.UNSET -> composeLtp(contributors, weights) // defensive
        }

    /**
     * **Replaces** (busk-stack plan D7): a replacing stack's rows are the floor of the key they set. The
     * key folds upward in priority order, one replacing group at a time: the contributors below the
     * lowest group compose by the key's rule into the floor; each group's own rows — a crossfade's or a
     * release's two among them — compose among themselves into its value *R* at their weights scaled to
     * sum to one, and the floor is blended toward *R* by the group's combined weight *W* = min(1, Σw);
     * the floor, at weight 1 since it already holds that fade, then composes by the key's rule with the
     * contributors above the group and below the next. What is above the highest group composes over
     * the last floor the same way. A group with nothing under it composes as its rows would alone.
     *
     * Each group on the key is recorded in [groups], low to high, for the effects it holds back.
     *
     * [shut] is the key's closed cues. A group part way in fades what it covers too, so what it covers is left out
     * where it was closed before the group came, or will be once the group has gone.
     */
    private fun composeReplaced(bucket: Bucket, weights: FadeWeights, groups: MutableList<ReplacingGroup>, shut: ShutLevel?): AttributeValue {
        val rule = bucket.rule
        val contributors = if (shut == null) bucket.contributors else leaveOutUnder(bucket.contributors, weights, shut)
        val byGroup = LinkedHashMap<Int, MutableList<Assignment>>()
        val others = ArrayList<Assignment>()
        for (a in contributors) {
            val group = a.replaceGroup
            if (group == null) others += a else byGroup.getOrPut(group) { ArrayList(2) } += a
        }
        val ordered = byGroup.entries
            .map { (group, rows) -> Triple(group, rows.minOf { it.priority }, rows) }
            .sortedWith(compareBy({ it.second }, { it.first }))

        val template = contributors.first()
        var floor: AttributeValue? = null
        var floorPosition = Int.MIN_VALUE
        fun withFloor(rows: List<Assignment>): List<Assignment> {
            val value = floor ?: return rows
            return rows + template.copy(cueId = FLOOR_CUE_ID, priority = floorPosition, fadeWeight = 1.0, value = value, replaceGroup = null)
        }

        for ((group, position, rows) in ordered) {
            val segment = others.filter { it.priority in floorPosition until position }
            val below = withFloor(segment).takeIf { it.isNotEmpty() }?.let { composeByRule(rule, it, weights) }
            var sum = 0.0
            for (row in rows) sum += weights.of(row)
            val weight = sum.coerceAtMost(1.0)
            groups += ReplacingGroup(group, position, weight, rows.mapTo(HashSet()) { it.cueId })
            floor = when {
                weight <= 0.0 -> below
                below == null -> composeByRule(rule, rows, weights)
                else -> {
                    // Its rows' own blend, at weights scaled to one: the fade is [weight]'s alone.
                    val scale = if (sum < 1.0) 1.0 / sum else 1.0
                    val own = composeByRule(rule, rows, weights.scaled(rows.map { it.cueId }, scale))
                    val path = rows.firstNotNullOfOrNull { row -> weights.colourPath(row.cueId).takeIf { it != ColourPath.STRAIGHT } }
                    blendTowards(below, own, weight, template.step, path ?: ColourPath.STRAIGHT)
                }
            }
            floorPosition = position
        }
        val above = others.filter { it.priority >= floorPosition }
        val top = withFloor(above)
        return if (top.isEmpty()) composeByRule(rule, contributors, weights) else composeByRule(rule, top, weights)
    }

    /** [rows] less the levels [shut] leaves out, and those of closed cues under a replacing group part way in. */
    private fun leaveOutUnder(rows: List<Assignment>, weights: FadeWeights, shut: ShutLevel): List<Assignment> {
        val covering = rows.filter { it.replaceGroup != null }.groupBy { it.replaceGroup }.values
            .filter { group -> group.sumOf { weights.of(it) }.let { it > 0.0 && it < 1.0 } }
            .maxByOrNull { group -> group.minOf { it.priority } }
            ?: return leaveOut(rows, shut.cueIds)
        val closedOn = shut.closer ?: return leaveOut(rows, shut.cueIds)
        val position = covering.minOf { it.priority }
        val before = covering.any { !weights.leaves(it.cueId) }
        val covered = rows.filter { it.priority < position && closedOn(it.cueId, before) }.map { it.cueId }
        return leaveOut(rows, shut.cueIds + covered)
    }

    /** [from] blended toward [to] by [progress], as an LTP crossfade blends ([interpolate]), exact at either end. */
    private fun blendTowards(from: AttributeValue, to: AttributeValue, progress: Double, step: SliderStep?, path: ColourPath): AttributeValue = when {
        progress >= 1.0 -> to
        progress <= 0.0 -> from
        else -> interpolate(from, to, progress, step, path)
    }

    /**
     * The crossfade's per-type blend from [from] to [to] at [progress] — an LTP crossfade's
     * ([composeLtp]) and a replacing stack's fold ([composeReplaced]) alike:
     * - Sliders: linear interpolation, from 0 when [from] is no slider; or, where [step] has nothing between
     *   the two, as settings.
     * - Colour: by [path] ([crossColours]), from black when [from] is no colour.
     * - Settings: snap at 50% fade progress.
     * - Position: linear pan/tilt; [to] at once when [from] is no position.
     */
    private fun interpolate(from: AttributeValue, to: AttributeValue, progress: Double, step: SliderStep? = null, path: ColourPath = ColourPath.STRAIGHT): AttributeValue = when (to) {
        is AttributeValue.Slider -> {
            val o = (from as? AttributeValue.Slider)?.value?.toInt() ?: 0
            when {
                step == null || !step.crosses(o, to.value.toInt()) ->
                    AttributeValue.Slider((o + (to.value.toInt() - o) * progress).toInt().coerceIn(0, 255).toUByte())
                progress < 0.5 -> from
                else -> to
            }
        }
        is AttributeValue.Colour -> {
            val o = (from as? AttributeValue.Colour)?.value ?: ExtendedColour.BLACK
            AttributeValue.Colour(crossColours(o, to.value, progress, path))
        }
        is AttributeValue.Setting -> if (progress < 0.5) from else to
        is AttributeValue.Position -> {
            val o = from as? AttributeValue.Position
            if (o == null) {
                to
            } else {
                val pan = (o.pan.toInt() + (to.pan.toInt() - o.pan.toInt()) * progress).toInt().coerceIn(0, 255)
                val tilt = (o.tilt.toInt() + (to.tilt.toInt() - o.tilt.toInt()) * progress).toInt().coerceIn(0, 255)
                AttributeValue.Position(pan.toUByte(), tilt.toUByte())
            }
        }
    }

    /**
     * **A bundled emitter's own slider beats the colour's copy of it.** A Hex's white channel is
     * driven by two keys — `white`, and the W component of `rgbColour` — and the publish paths
     * write both (`ColourTarget.resetToFallback` writes the bundled channels unconditionally), so
     * without this the channel took whichever key happened to be published last. Here, where the
     * target's keys are composed, the fixture's RGB colour has each bundled component replaced by
     * its emitter's composed value, so the two keys carry one value and publish order cannot matter.
     *
     * The emitter wins **outright**: whichever cue, stack or layer each key came from, and however
     * each composed (UV is HTP, colour LTP, so "whose contributor ranks higher" has no single
     * answer for a blended bucket). It is the precedence `AttributeChannelWriter.coveringKeysByChannel`
     * already uses — the single-channel property over the aggregate — so provenance, Record and
     * the channel sheet all name the key whose value is on the channel.
     *
     * Done after composition, on the composed values, rather than in [cook]: a crossfading
     * emitter must hand the colour its *blended* value frame by frame.
     */
    private fun reconcileBundledEmitters(
        composed: HashMap<String, AttributeValue>,
        bundle: BundleBuckets,
    ) {
        val value = composed[bundle.colourAttribute] as? AttributeValue.Colour ?: return
        var colour = value.value
        for (bucket in bundle.emitters) {
            val level = (composed[bucket.attribute] as? AttributeValue.Slider)?.value ?: continue
            colour = when (bucket.contributors.first().category) {
                AttributeCategory.WHITE -> colour.copy(white = level)
                AttributeCategory.AMBER -> colour.copy(amber = level)
                AttributeCategory.UV -> colour.copy(uv = level)
                else -> colour
            }
        }
        if (colour != value.value) composed[bundle.colourAttribute] = AttributeValue.Colour(colour)
    }

    /**
     * The per-key transmit ramps for one [cook]: each key's winning row's
     * [Assignment.fadeDurationMs], **except** where no single row is the source of the composed
     * value.
     *
     * That exception is the whole point of routing this through the cook rather than reading
     * [Assignment.fadeDurationMs] straight off the winner map. [winners] is LTP-shaped — highest
     * (priority, fadeWeight), which [composeLtp] follows exactly — and under
     * [CompositionRule.HTP] with more than one contributor [composeHtp] ignores priority
     * altogether and takes the highest, a crossfade's cues blended. The winner is then an *attribution*
     * approximation, which is fine for provenance and not fine for timing: cue A's 3 s fade
     * would time a value cue B supplied. So a genuinely blended HTP bucket snaps.
     *
     * A **single-contributor** HTP bucket does not snap, and must not: `composeHtp` returns that
     * one row's value, so it is the source. That case is the common one — `DIMMER` is HTP, so
     * treating every HTP bucket as sourceless would mean a Look's 2 s fade-up never faded.
     *
     * Keys asking for no ramp are absent rather than zero-valued; the publish paths read absence
     * as "snap".
     */
    fun fadeDurationsFor(cook: Cook, winners: Map<Key, Assignment>): Map<Key, Long> {
        if (winners.values.none { (it.fadeDurationMs ?: 0L) > 0L }) return emptyMap()
        val out = HashMap<Key, Long>()
        for (target in cook.targets) {
            for (bucket in target.attributes) {
                if (bucket.contributors.size > 1 && bucket.rule == CompositionRule.HTP) continue
                val key = Key.fixture(target.targetKey, bucket.attribute)
                val fade = winners[key]?.fadeDurationMs ?: continue
                if (fade > 0L) out[key] = fade
            }
        }
        return out
    }

    /**
     * What [own], the cues of one stack, show of each key they set among [rows] at [weights]: one steady row a
     * key under [holdId], at [priority] and in [replaceGroup], that composes to the same stage in their place
     * ([StageHold]).
     *
     * An LTP value is taken over what lies beneath the stack and an HTP level with the cues it crosses with, since
     * the hold is fully in where they were not. In a replace group the rows keep the group's combined weight
     * instead, for what it holds back ([composeReplaced]), but a strobe, and a level its shutter can close
     * on, is fully in: what of the cues beneath each shows is settled now, and the hold does not know what came before it.
     * A group at no weight still shows a key nothing else sets, so there the hold is [BARELY_IN].
     */
    internal fun standing(
        rows: List<Assignment>,
        own: Set<Int>,
        weights: FadeWeights,
        holdId: Int,
        priority: Int,
        replaceGroup: Int?,
    ): List<Assignment> {
        val reading = weights.forReading()
        val stage = cook(rows)
        val stageBuckets = stage.targets.associate { target -> target.targetKey to target.attributes.associateBy { it.attribute } }
        val onStage by lazy(LazyThreadSafetyMode.NONE) { compose(stage, reading) }
        val shut = shutLevels(stage, reading)
        val rank = priority - priority.mod(STACK_PRIORITY_BAND)
        val upToOwn = cook(rows.filter { it.cueId in own || it.priority < rank })
        val composed = compose(upToOwn, reading)
        val out = ArrayList<Assignment>()
        for (target in upToOwn.targets) for (bucket in target.attributes) {
            val here = weightsOf(target, bucket, reading)
            val ownRows = bucket.contributors.filter { it.cueId in own }
                .ifEmpty { if (target.finesOf(own, bucket)) listOf(ltpWinner(bucket.contributors, here)) else continue }
            val stageBucket = stageBuckets.getValue(target.targetKey).getValue(bucket.attribute)
            val shutHere = shut?.get(target.targetKey)?.get(bucket.attribute)
            val litRows = if (shutHere == null) ownRows else leaveOut(ownRows, shutHere.cueIds)
            val sum = ownRows.sumOf { here.of(it) }
            if (replaceGroup != null && sum <= 0.0 && stageBucket.contributors.any { it.cueId !in own }) continue

            val steps = target.strobes.any { it.attribute == bucket.attribute }
            val value = when {
                steps -> {
                    val covered = stageBucket.contributors.any { it.cueId !in own && it.priority >= rank }
                    val stepped = (if (covered) composed else onStage)[target.targetKey]?.get(bucket.attribute)
                    stepped ?: leftToDimmer(ownRows)
                }
                replaceGroup != null && shutHere != null -> composed[target.targetKey]?.get(bucket.attribute)
                replaceGroup != null -> {
                    // With nothing to fold over, a value that is no level is shown by its own weight, not the group's.
                    val folds = bucket.contributors.size > ownRows.size || bucket.rule == CompositionRule.HTP || ownRows.any { it.colourIsIntensity }
                    composeByRule(bucket.rule, litRows, if (folds && sum > 0.0 && sum < 1.0) here.scaled(own, 1.0 / sum) else here)
                }
                bucket.rule != CompositionRule.HTP -> composed[target.targetKey]?.get(bucket.attribute)
                else -> when (ownRows.first().value) {
                    is AttributeValue.Slider -> AttributeValue.Slider(levelAmong(stageBucket, own, here, shutHere))
                    is AttributeValue.Setting -> AttributeValue.Setting(levelAmong(stageBucket, own, here, shutHere))
                    else -> composeHtp(litRows, here)
                }
            } ?: continue
            out += ltpWinner(ownRows, here).copy(
                cueId = holdId,
                priority = priority,
                fadeWeight = if (replaceGroup != null && !steps && shutHere == null) sum.coerceIn(BARELY_IN, 1.0) else 1.0,
                targetIsGroup = false,
                value = value,
                layerWinner = null,
                fadeDurationMs = null,
                sourceTarget = null,
                reference = null,
                replaceGroup = replaceGroup,
                flyInCueId = null,
            )
        }
        return out
    }

    /** Whether [bucket] is the fine half of a position [own] set, which crosses with it whoever's row it is ([reconcilePositionFine]). */
    private fun CookedTarget.finesOf(own: Set<Int>, bucket: Bucket): Boolean =
        positionFine?.let { (bucket === it.panFine || bucket === it.tiltFine) && it.position.contributors.any { row -> row.cueId in own } } == true

    /** The strobe of [rows] that leaves a shared channel to its dimmer, null when none does. */
    private fun leftToDimmer(rows: List<Assignment>): AttributeValue? {
        val dimmerMax = rows.firstNotNullOfOrNull { it.strobe }?.sharedDimmer?.dimmerMax ?: return null
        return rows.firstOrNull { scalarOf(it) <= dimmerMax }?.value
    }

    /** The highest HTP level [own] make in [bucket], alone or crossing with the cues that compose beside them. */
    private fun levelAmong(bucket: Bucket, own: Set<Int>, weights: FadeWeights, shut: ShutLevel?): UByte {
        val rows = when {
            shut == null -> bucket.contributors
            bucket.replacing -> leaveOutUnder(bucket.contributors, weights, shut)
            else -> leaveOut(bucket.contributors, shut.cueIds)
        }
        val floors = rows.filter { it.replaceGroup != null }.groupBy { it.replaceGroup }.values.map { group -> group.minOf { it.priority } }
        fun segmentOf(row: Assignment) = floors.count { it <= row.priority }
        val segment = segmentOf(rows.first { it.cueId in own })
        val beside = rows.filter {
            it.cueId in own || (it.replaceGroup == null && it.compositionOverride != CompositionRule.LTP && segmentOf(it) == segment)
        }
        var top = beside.filter { it.cueId in own }.maxOf { scalarOf(it) * weights.of(it) }
        top = maxOf(top, crossedLevel(beside, weights, IntArray(beside.size), 0, among = own))
        return (top + 1e-6).toInt().coerceIn(0, 255).toUByte()
    }

    /** One-shot [cook] + [compose] at the rows' own weights. */
    fun resolveIndexed(assignments: List<Assignment>): Map<String, Map<String, AttributeValue>> =
        compose(cook(assignments), FadeWeights.NONE)

    /**
     * [resolveIndexed] flattened to a per-[Key] map — for one-shot composition sites (cue
     * preview) and tests. The engine's publish path uses [compose] directly.
     */
    fun resolve(assignments: List<Assignment>): Map<Key, AttributeValue> =
        flattenIndexed(resolveIndexed(assignments))

    /**
     * Key for a ([target], [attribute]) pair. Resolver output is always
     * [TargetRef.Fixture] (group assignments are expanded upstream); pre-expansion callers
     * may use [TargetRef.Group].
     */
    data class Key(val target: TargetRef, val attribute: String) {
        val targetKey: String get() = target.key

        companion object {
            fun fixture(fixtureKey: String, attribute: String): Key =
                Key(TargetRef.Fixture(fixtureKey), attribute)

            fun group(groupKey: String, attribute: String): Key =
                Key(TargetRef.Group(groupKey), attribute)
        }
    }

    /**
     * Within a (targetKey, attribute) bucket, drop a cue's group-expanded rows when **the same cue**
     * has a direct fixture-level row there — the direct row wins. Another cue's fixture row never
     * drops a group row: the two compose by the key's rule.
     *
     * The no-group-rows fast path is load-bearing: this runs per composed key per crossfade
     * frame, and all-direct buckets (the common case) must not pay a list copy each time.
     */
    private fun applySpecificity(contributors: List<Assignment>): List<Assignment> {
        if (contributors.none { it.targetIsGroup }) return contributors
        val directCues = contributors.mapNotNullTo(HashSet()) { a -> a.cueId.takeUnless { a.targetIsGroup } }
        if (directCues.isEmpty()) return contributors
        return contributors.filter { !it.targetIsGroup || it.cueId !in directCues }
    }

    /**
     * HTP: the highest contributor wins, each at value × weight. For [AttributeValue.Slider] and
     * [AttributeValue.Setting] cues that cross count together ([crossedLevel]), so a level both sides
     * of a crossfade hold stays steady.
     *
     * [AttributeValue.Colour] maxes each R/G/B/W/A/UV independently. [AttributeValue.Position]
     * falls through to LTP — HTP isn't meaningful on axis values.
     */
    private fun composeHtp(contributors: List<Assignment>, weights: FadeWeights): AttributeValue {
        val first = contributors.first().value
        return when (first) {
            is AttributeValue.Slider -> AttributeValue.Slider(composeHtpScalar(contributors, weights))
            is AttributeValue.Setting -> AttributeValue.Setting(composeHtpScalar(contributors, weights))
            is AttributeValue.Colour -> {
                var r = 0; var g = 0; var b = 0
                var w = 0; var amber = 0; var uv = 0
                for (a in contributors) {
                    val c = (a.value as AttributeValue.Colour).value
                    val wf = weights.of(a)
                    r = maxOf(r, (c.color.red * wf).toInt().coerceIn(0, 255))
                    g = maxOf(g, (c.color.green * wf).toInt().coerceIn(0, 255))
                    b = maxOf(b, (c.color.blue * wf).toInt().coerceIn(0, 255))
                    w = maxOf(w, (c.white.toInt() * wf).toInt().coerceIn(0, 255))
                    amber = maxOf(amber, (c.amber.toInt() * wf).toInt().coerceIn(0, 255))
                    uv = maxOf(uv, (c.uv.toInt() * wf).toInt().coerceIn(0, 255))
                }
                AttributeValue.Colour(ExtendedColour(Color(r, g, b), w.toUByte(), amber.toUByte(), uv.toUByte()))
            }
            is AttributeValue.Position -> composeLtp(contributors, weights) // positions don't combine
        }
    }

    /** HTP scalar composition shared by Slider and Setting — see [composeHtp]. */
    private fun composeHtpScalar(contributors: List<Assignment>, weights: FadeWeights): UByte {
        var top = 0.0
        var crossing = 0
        for (a in contributors) {
            top = maxOf(top, scalarOf(a) * weights.of(a))
            if (weights.crosses(a.cueId)) crossing++
        }
        if (crossing > 1) top = maxOf(top, crossedLevel(contributors, weights, IntArray(contributors.size), 0))
        // A crossfade between two cues at one level sums to a hair under it (102 × 0.7 + 102 × 0.3 = 101.99…).
        return (top + 1e-6).toInt().coerceIn(0, 255).toUByte()
    }

    private fun scalarOf(a: Assignment): Int = when (val value = a.value) {
        is AttributeValue.Slider -> value.value.toInt()
        is AttributeValue.Setting -> value.channelValue.toInt()
        else -> error("${a.attribute} on ${a.targetKey} mixes a level with $value")
    }

    /**
     * The highest level any set of [contributors] makes that all cross with one another. [chosen]'s first
     * [count] are the set so far, in ascending order. With [among], only sets that hold one of those cues.
     */
    private fun crossedLevel(contributors: List<Assignment>, weights: FadeWeights, chosen: IntArray, count: Int, among: Set<Int>? = null): Double {
        val counts = count > 1 && (among == null || (0 until count).any { contributors[chosen[it]].cueId in among })
        var top = if (counts) blendOf(contributors, weights, chosen, count) else 0.0
        for (i in (if (count == 0) 0 else chosen[count - 1] + 1) until contributors.size) {
            val cueId = contributors[i].cueId
            if ((0 until count).any { weights.share(cueId, contributors[chosen[it]].cueId) == null }) continue
            chosen[count] = i
            top = maxOf(top, crossedLevel(contributors, weights, chosen, count + 1, among))
        }
        return top
    }

    /** [chosen]'s levels, each at its least share against the others: averaged, should those come to more than 1. */
    private fun blendOf(contributors: List<Assignment>, weights: FadeWeights, chosen: IntArray, count: Int): Double {
        var level = 0.0
        var shares = 0.0
        for (i in 0 until count) {
            val a = contributors[chosen[i]]
            // Scaled up, a row that starts below full has room for more than 1.
            var share = 1.0 / a.fadeWeight.coerceIn(1e-9, 1.0)
            for (j in 0 until count) if (j != i) share = minOf(share, weights.share(a.cueId, contributors[chosen[j]].cueId) ?: 0.0)
            level += scalarOf(a) * a.fadeWeight * share
            shares += share * a.fadeWeight
        }
        return level / maxOf(1.0, shares)
    }

    /**
     * LTP: the highest-priority contributor wins. Ties break on fade weight (higher = more
     * recently faded in). Fade interpolation is applied *between* the winning contributor and
     * any lower-priority contributor that is still fading: this implements the cue-crossfade
     * behaviour from `docs/lighting-composition-model.md` §"Crossfade behaviour":
     * - Sliders: linear interpolation.
     * - Colour: RGB-linear, or round the wheel where the winner's lane says ([crossColours]).
     * - Settings: snap at 50% fade progress.
     * - Position: linear pan/tilt. A head moved in the dark is already where the incoming cue
     *   puts it, held there by its stack's Move in dark contributor (`MoveInDarkService`).
     *
     * With nothing to cross from, the winner's value stands whatever its weight, so an LTP key with
     * one contributor lands at the start of its cue's fade and leaves at the end — except a
     * dimmerless head's colour mix ([Assignment.colourIsIntensity]), which is the head's level and
     * so fades from and to black by the weight. Crossing, such a key reads winner × its weight plus
     * outgoing × the lesser of its own weight and the rest: a crossfade (outgoing at 1 − winner) is
     * the plain blend, and an outgoing fading out too goes to black with it rather than snapping.
     */
    private fun composeLtp(
        contributors: List<Assignment>,
        weights: FadeWeights,
    ): AttributeValue {
        val winner = ltpWinner(contributors, weights)
        val winnerWeight = weights.of(winner)
        // No crossfade in flight — winner's value stands.
        if (winnerWeight >= 1.0) return winner.value
        val progress = winnerWeight.coerceIn(0.0, 1.0)
        val outgoing = ltpOutgoing(contributors, weights, winner)
            ?: return if (winner.colourIsIntensity) fromDark(winner.value, progress) else winner.value
        val from = if (outgoing.colourIsIntensity) {
            fromDark(outgoing.value, (weights.of(outgoing) / (1.0 - progress)).coerceIn(0.0, 1.0))
        } else {
            outgoing.value
        }
        return interpolate(from, winner.value, progress, winner.step, weights.colourPath(winner.cueId))
    }

    /** A colour or level [value] at [progress] of the way up from dark; any other value as it is. */
    private fun fromDark(value: AttributeValue, progress: Double): AttributeValue = when (value) {
        is AttributeValue.Colour -> interpolate(AttributeValue.Colour(ExtendedColour.BLACK), value, progress)
        is AttributeValue.Slider -> interpolate(AttributeValue.Slider(0u), value, progress)
        else -> value
    }

    /** [composeLtp]'s winner: the highest priority, ties to the highest fade weight (more recent). */
    private fun ltpWinner(contributors: List<Assignment>, weights: FadeWeights): Assignment {
        // Hand-rolled rather than `maxWithOrNull(compareBy(…))`: this runs per composed key per
        // crossfade frame, and the comparator would be a fresh capture of [weights] each time.
        var winner = contributors.first()
        var winnerWeight = weights.of(winner)
        for (i in 1 until contributors.size) {
            val a = contributors[i]
            val w = weights.of(a)
            if (a.priority > winner.priority || (a.priority == winner.priority && w > winnerWeight)) {
                winner = a
                winnerWeight = w
            }
        }
        return winner
    }

    /**
     * The contributor [winner] crosses from: any still-contributing one (fadeWeight > 0) other than the
     * winner, the highest priority first — including steady-state weight 1.0, since a crossfade starts
     * with the outgoing at exactly 1.0 and the incoming winner at 0.0.
     */
    private fun ltpOutgoing(contributors: List<Assignment>, weights: FadeWeights, winner: Assignment): Assignment? {
        var outgoing: Assignment? = null
        for (a in contributors) {
            if (a === winner || weights.of(a) <= 0.0) continue
            if (outgoing == null || a.priority > outgoing.priority) outgoing = a
        }
        return outgoing
    }

    /**
     * **A head's position and its fine rows cross as one 16-bit value per axis.** [interpolate] blends
     * each key alone, so mid-fade the coarse byte truncates while the fine sweeps its own 0–255, and
     * the beam steps back once per coarse step. Here each axis blends each side's coarse × 256 plus its
     * fine, a side with no fine row reading fine 0, split again into the two keys. Ends are unchanged:
     * at no crossfade both keys keep their own composition.
     */
    private fun reconcilePositionFine(composed: HashMap<String, AttributeValue>, buckets: PositionFineBuckets, weights: FadeWeights) {
        val contributors = buckets.position.contributors
        val winner = ltpWinner(contributors, weights)
        val t = weights.of(winner)
        if (t >= 1.0) return
        val outgoing = ltpOutgoing(contributors, weights, winner) ?: return
        val from = outgoing.value as? AttributeValue.Position ?: return
        val to = winner.value as? AttributeValue.Position ?: return
        val progress = t.coerceIn(0.0, 1.0)

        fun fineOf(side: Assignment, fine: Bucket): Double? = fine.contributors
            .firstOrNull { it.cueId == side.cueId && it.priority == side.priority }
            ?.let { (it.value as? AttributeValue.Slider)?.value?.toDouble() }

        // The fine bucket's own blend, unrounded: its two rows at its own winner's weight, or its one row.
        fun fineExact(fine: Bucket): Double? {
            val fineWinner = ltpWinner(fine.contributors, weights)
            val w = (fineWinner.value as? AttributeValue.Slider)?.value?.toDouble() ?: return null
            val fineT = weights.of(fineWinner)
            val fineOutgoing = if (fineT >= 1.0) null else ltpOutgoing(fine.contributors, weights, fineWinner)
            fineOutgoing ?: return w
            val o = (fineOutgoing.value as? AttributeValue.Slider)?.value?.toDouble() ?: 0.0
            return o + (w - o) * fineT.coerceIn(0.0, 1.0)
        }

        fun axis(fromCoarse: UByte, toCoarse: UByte, fine: Bucket?): UByte? {
            fine ?: return null
            val fromFine = fineOf(outgoing, fine)
            val toFine = fineOf(winner, fine)
            val exact = if (fromFine == null && toFine == null) {
                // Fine rows from neither side's cue: the fine bucket crosses on its own.
                val fineValue = fineExact(fine) ?: return null
                (fromCoarse.toDouble() + (toCoarse.toDouble() - fromCoarse.toDouble()) * progress) * 256.0 + fineValue
            } else {
                val from16 = fromCoarse.toDouble() * 256.0 + (fromFine ?: 0.0)
                val to16 = toCoarse.toDouble() * 256.0 + (toFine ?: 0.0)
                from16 + (to16 - from16) * progress
            }
            val sixteen = floor(exact).toInt().coerceIn(0, 0xFFFF)
            composed[fine.attribute] = AttributeValue.Slider((sixteen and 0xFF).toUByte())
            return (sixteen shr 8).toUByte()
        }

        val blended = composed[buckets.position.attribute] as? AttributeValue.Position ?: return
        val pan = axis(from.pan, to.pan, buckets.panFine) ?: blended.pan
        val tilt = axis(from.tilt, to.tilt, buckets.tiltFine) ?: blended.tilt
        composed[buckets.position.attribute] = AttributeValue.Position(pan, tilt)
    }
}
