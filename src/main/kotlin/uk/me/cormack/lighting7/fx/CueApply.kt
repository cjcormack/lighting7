package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fixture.SliderStep
import uk.me.cormack.lighting7.state.EffectsService

import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.dao.Entity
import org.jetbrains.exposed.v1.dao.load
import org.jetbrains.exposed.v1.dao.with
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fixture.CompositionRule
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.takesAttribute
import uk.me.cormack.lighting7.state.State
import kotlin.reflect.KProperty1
import java.util.UUID

private val logger = LoggerFactory.getLogger("cueApply")

/**
 * The cue-apply domain: the snapshot a cue is applied from, the priority it composes at, the
 * Layer 4 rows it contributes, and the stomp surface it claims.
 *
 * This lived in `routes/projectCuesHelpers.kt` until sweep item E2, which meant `CueStackManager`,
 * `CueTriggerManager` and `CueComposer` all imported `routes/` to fire a cue — the engine depending
 * on the transport that happened to call it first. What stayed behind in `projectCuesHelpers.kt` is
 * the part that really is transport: state capture for Record, the `CueDetails` response builder,
 * and cue-child persistence. Bringing a cue on and taking it off is the hold registry's
 * (`fx/CueHolds.kt`).
 *
 * `fx/` no longer *imports* `routes/` after this, but it is not yet free of it: the descriptor
 * family `detectCapabilities` inspects (`GroupSliderAttributeDescriptor` and friends) is declared in
 * terms of `routes.ChannelRef`, so the dependency survives transitively through
 * `fixture/group/GroupAttributes.kt`. Relocating `AttributeDescriptor`/`ChannelRef` out of `routes/`
 * is its own job and E2 does not do it.
 */
internal data class CueApplyData(
    val cueId: Int,
    val cueName: String,
    val adHocFx: List<CueAdHocFxDto>,
    /**
     * The cue's ordered Look composition, resolved far enough for [CueComposer.cook] — the Look's
     * uuid is carried so the uuid-keyed [LookRegistry] needs no second DB hit at apply time.
     */
    val layers: List<CookLayer> = emptyList(),
    val attributeAssignments: List<CueAttributeAssignmentDto> = emptyList(),
    val triggers: List<CueTriggerDto> = emptyList(),
    val autoAdvance: Boolean = false,
    val autoAdvanceDelayMs: Long? = null,
    val fadeDurationMs: Long? = null,
    val fadeCurve: EasingCurve = EasingCurve.LINEAR,
    /** The cue's transition lanes ([TransitionPlan]), which a stack's GO onto it plays and nothing else does. */
    val transition: List<TransitionLaneDto> = emptyList(),
    /** What a lane's *Random* order is drawn from: the cue's own, on every desk. */
    val transitionSeed: Int = 0,
    val stomp: Boolean = false,
    val cueStackId: Int? = null,
    val sortOrder: Int = 0,
    /** Whether [cueStackId] is in the running order: the band an unstamped build composes in (busk-stack plan D5). */
    val stackInRunningOrder: Boolean = true,
    /**
     * The cue's events (stage-view plan session 9), for the GO paths only — [buildCueGoData] fills
     * them, every other builder leaves them empty, so a republish or a preview can never fire one.
     */
    val goEvents: List<EffectsService.CueEventFire> = emptyList(),
    /** How a skipped event announces the cue: `Q5`, or its name when unnumbered. */
    val cueLabel: String = cueName,
    /** The masters the cue sets on GO (venue-visit plan S16), filled by [buildCueGoData] alone, as [goEvents] are. */
    val goSpeedMasters: List<CueSpeedMasterDto> = emptyList(),
    /**
     * The priority the cue composes at while it is live — its highest hold's ([CueHolds]). Null for
     * a build no hold has stamped yet, which composes at its placement's ([cueDerivedPriority]).
     */
    val livePriority: Int? = null,
)

/**
 * Every reference [toCueApplyData] dereferences, eager-loaded in one query per relation.
 *
 * Without this a build costs a query *per layer* (each layer's Look or template, for its uuid and
 * name — see [DaoCueLayer.source]) and *per trigger* (its script, for an id). A cue with a dozen
 * layers therefore cost a dozen round-trips against a size-1 pool, on the GO path and on every
 * Look-edit republish.
 */
private val CUE_APPLY_RELATIONS: Array<KProperty1<out Entity<*>, Any?>> = arrayOf(
    DaoCue::layers,
    DaoCueLayer::look,
    DaoCueLayer::palette,
    DaoCue::adHocFx,
    DaoCue::attributeAssignments,
    DaoCue::triggers,
    DaoCueTrigger::script,
)

/**
 * Build a [CueApplyData] snapshot from a [DaoCue] entity. Must be called inside an Exposed
 * transaction — dereferences the cue's child collections eagerly.
 *
 * **This is the only builder.** The stack GO path and the AI's apply-cue each once
 * hand-rolled a near-identical one, and each in turn shipped with a field the author forgot:
 * `layers`, added later, was inert on the stack GO path — the primary firing path — while the
 * standalone apply-cue route worked. Two independent authors reproducing one omission is why a
 * field-by-field rebuild is not allowed to exist here; see `FU-CUE-APPLYDATA-ONE-BUILDER`.
 *
 * That collapse is why [CueApplyData.fadeDurationMs], [CueApplyData.fadeCurve],
 * [CueApplyData.autoAdvance] and [CueApplyData.autoAdvanceDelayMs] are populated even though only
 * `CueStackManager` reads them: leaving them at their defaults here is precisely what forced the
 * second builder into existence.
 */
internal fun buildCueApplyData(cue: DaoCue, entry: DaoCueStackEntry?): CueApplyData =
    cue.load(*CUE_APPLY_RELATIONS).toCueApplyData(entry?.let(::entryPlacement))

/**
 * [buildCueApplyData] plus the cue's events — what a hold that may bring the cue **on** builds, and
 * nothing else: a stack GO (`CueStackManager.activateEntry`) and a loose press (`takeLooseCue`, with
 * no entry, so it is labelled by name). Events fire as the cue comes on, on its first hold (cue model
 * plan D15), so the republish, preview and cook builders never carry them.
 * Must be called inside a transaction.
 */
internal fun buildCueGoData(cue: DaoCue, entry: DaoCueStackEntry?): CueApplyData = buildCueApplyData(cue, entry).copy(
    goEvents = EffectsService.CueEventFire.ofCue(cueEventsOf(cue.id).map { EffectsService.CueEventFire(it.patch?.key, it.trigger, it.offset.toMillis()) }),
    cueLabel = cueGoLabel(entry, cue),
    goSpeedMasters = cue.speedMasters,
)

/** How a GO labels its cue: the entry's number, `Q12`, else the cue's name. */
internal fun cueGoLabel(entry: DaoCueStackEntry?, cue: DaoCue): String =
    entry?.cueNumber?.takeIf { it.isNotBlank() }?.let { "Q$it" } ?: cue.name

/**
 * Where an entry puts its cue, as [CueApplyData] carries it: the stack, the entry's position in it
 * (which the cue's priority is derived from — [cueDerivedPriority]) and its follow.
 */
internal data class EntryPlacement(
    val stackId: Int,
    val position: Int,
    val autoAdvance: Boolean,
    val autoAdvanceDelayMs: Long?,
    val inRunningOrder: Boolean = true,
)

/**
 * [entry]'s placement. Its position is its index in the stack's list, markers counted — the slot a
 * cue's `sort_order` used to be — so [stackEntryPositions] and a GO derive one position.
 */
internal fun entryPlacement(entry: DaoCueStackEntry): EntryPlacement =
    entryPlacement(entry, entriesOfStack(entry.stack.id).indexOfFirst { it.id == entry.id }.coerceAtLeast(0))

private fun entryPlacement(entry: DaoCueStackEntry, position: Int) = EntryPlacement(
    stackId = entry.stackId,
    position = position,
    autoAdvance = entry.autoAdvance,
    autoAdvanceDelayMs = entry.autoAdvanceDelay?.toMillis(),
    inRunningOrder = entry.stack.inRunningOrder,
)

/**
 * The batched form: one query per relation for the whole set, rather than one transaction and a
 * fresh relation load per cue. A Look edit republishing every live cue that layers it is the
 * caller that needs this — see `republishForSourceEdit`.
 *
 * Ids with no surviving cue are simply absent from the result; the caller decides what that means.
 */
internal fun buildCueApplyDataForCues(cueIds: Collection<Int>): Map<Int, CueApplyData> {
    if (cueIds.isEmpty()) return emptyMap()
    // No placement: a republish keeps a live cue at the priority its holds give it, which
    // [buildCombinedCueLayerRows] asks the registry for — not at any one entry's.
    return DaoCue.find { DaoCues.id inList cueIds.toList() }
        .with(*CUE_APPLY_RELATIONS)
        .associate { it.id.value to it.toCueApplyData(null) }
}

/** See [CueApplyData.transitionSeed]. */
internal val DaoCue.transitionSeed: Int get() = uuid.hashCode()

/** The shared body. Assumes [CUE_APPLY_RELATIONS] are already loaded. */
private fun DaoCue.toCueApplyData(placement: EntryPlacement?): CueApplyData = CueApplyData(
    cueId = id.value,
    cueName = name,
    // In stored order, rows tied on it in id order: the order the cue spawns them, so the order they apply.
    adHocFx = adHocFx.sortedWith(compareBy({ it.sortOrder }, { it.id.value })).map { it.toDto() },
    layers = layers.sortedBy { it.sortOrder }.mapNotNull { it.toCookLayer() },
    attributeAssignments = attributeAssignments.sortedBy { it.sortOrder }.map { it.toDto() },
    triggers = triggers.sortedBy { it.sortOrder }.map { trigger ->
        CueTriggerDto(
            triggerType = trigger.triggerType.name,
            delayMs = trigger.delay?.toMillis(),
            intervalMs = trigger.interval?.toMillis(),
            randomWindowMs = trigger.randomWindow?.toMillis(),
            scriptId = trigger.script.id.value,
            sortOrder = trigger.sortOrder,
        )
    },
    autoAdvance = placement?.autoAdvance ?: false,
    autoAdvanceDelayMs = placement?.autoAdvanceDelayMs,
    fadeDurationMs = fadeDuration?.toMillis(),
    fadeCurve = EasingCurve.ofStored(fadeCurve),
    transition = transition,
    transitionSeed = transitionSeed,
    stomp = stomp,
    cueStackId = placement?.stackId,
    sortOrder = placement?.position ?: 0,
    stackInRunningOrder = placement?.inRunningOrder ?: true,
)

/**
 * Resolve a stored cue layer into the composer's input shape, or null when the row names neither
 * record or both — see [DaoCueLayer.source]. A malformed row is dropped from the cue with a warn
 * rather than taking the GO down, which is what the read-time `check {}` here used to do.
 *
 * Must run inside a transaction — it dereferences the layer's Look or template for its uuid and
 * name.
 */
internal fun DaoCueLayer.toCookLayer(): CookLayer? = CookLayer(
    layerId = id.value,
    source = source ?: return null,
    sortOrder = sortOrder,
    enabled = enabled,
    targets = targets,
    attributeMask = attributeMask,
    blendMode = blendMode,
    amount = amount,
    stomp = stomp,
    speedMasterUuid = speedMasterUuid,
    rateSpeedMasterUuid = rateSpeedMasterUuid,
    delayMs = delay?.toMillis(),
    intervalMs = interval?.toMillis(),
    randomWindowMs = randomWindow?.toMillis(),
)


/**
 * The priority [cueData] composes at: the one its holds give it ([CueApplyData.livePriority]) when a
 * hold has stamped it, else the one its GO would take ([goPriority]). `+1` keeps manual effects
 * (priority 0) strictly below; the magnitude gaps leave room for per-effect fine-tuning without
 * renumbering.
 */
internal fun cueDerivedPriority(cueData: CueApplyData, ranks: StackRanks?): Int =
    cueData.livePriority ?: goPriority(ranks, cueData.cueStackId, cueData.stackInRunningOrder, cueData.sortOrder)

/**
 * The priority a GO onto [position] of [stackId] would take (busk-stack plan §3 "Priority"): its band
 * from [inRunningOrder], at the stack's current rank while it runs there, else the top of the band. A
 * cue with no stack composes at its position alone, below every stack.
 */
internal fun goPriority(ranks: StackRanks?, stackId: Int?, inRunningOrder: Boolean, position: Int): Int {
    if (stackId == null) return stackPriority(null, position)
    val band = StackRanks.bandOf(inRunningOrder)
    val place = ranks?.placeOf(stackId)?.takeIf { it.band == band } ?: ranks?.nextPlace(band) ?: StackRanks.Place(band, 1)
    return stackPriority(place, position)
}

/**
 * Each stack's cue entries by position, markers counted — what [CueHolds.restampEntries] stamps a
 * held entry's priority from after the stack's order changes: `stackId → entryId → position`. Hand
 * the result over after changing the order, so a cue a stack holds on stage composes in the new order
 * without being re-applied — at its highest hold's priority, which a loose hold may keep above it.
 */
internal typealias StackEntryPositions = Map<Int, Map<Int, Int>>

/** [stack]'s [StackEntryPositions]. */
internal fun stackEntryPositions(stack: DaoCueStack): StackEntryPositions =
    mapOf(
        stack.id.value to entriesOf(stack).withIndex()
            .filter { (_, entry) -> entry.cueId != null }
            .associate { (position, entry) -> entry.id.value to position },
    )

/**
 * The **cue-level** (cross-cue) stomp overlap: every `(target, property)` this cue holds, from both
 * halves of its composition.
 *
 * [buildStompOverlapFromAssignments] alone reads the cue's *local* rows, which was the whole of a
 * cue's surface before the layer model and is no longer — a cue whose colour comes entirely from a
 * layer asserted plenty and stomped nothing. [CookResult.assertedKeys] supplies the layers' half,
 * group aliases included, and the two are unioned rather than one replacing the other: cook emits
 * per-fixture rows for a group-targeted *local* row, so dropping the assignment pass would lose the
 * group keys an effect aimed at the group itself is matched on.
 */
internal fun buildStompOverlap(
    fixtures: Fixtures,
    cueData: CueApplyData,
    cooked: CookResult,
    references: PaletteReferences? = null,
): Set<FxEngine.TargetAttribute> {
    val fromAssignments = buildStompOverlapFromAssignments(fixtures, cueData, references)
    if (cooked.assertedKeys.isEmpty()) return fromAssignments
    if (fromAssignments.isEmpty()) return cooked.assertedKeys
    return fromAssignments + cooked.assertedKeys
}

/**
 * Build the stomp overlap set from a cue's property assignments. Group targets are expanded
 * to member keys so the resolver can filter ad-hoc effects owned by other cues that target
 * individual fixtures within the same group.
 *
 * The cue's **layers** are not visible here — see [buildStompOverlap], which is what callers want.
 */
internal fun buildStompOverlapFromAssignments(
    fixtures: Fixtures,
    cueData: CueApplyData,
    /** A reference row overlaps the property it lands on per head too (a colour wheel, say). */
    references: PaletteReferences? = null,
): Set<FxEngine.TargetAttribute> {
    if (cueData.attributeAssignments.isEmpty()) return emptySet()
    val out = HashSet<FxEngine.TargetAttribute>()
    for (assignment in cueData.attributeAssignments) {
        val canonical = canonicalAttributeName(assignment.attribute)
        val paletteUuid = references?.let { PaletteReferences.uuidOf(assignment.value) }
        fun landed(head: GroupableFixture) {
            if (paletteUuid == null) return
            references.resolve(head, canonical, paletteUuid).takeIf { it.value != null }
                ?.let { out.add(FxEngine.TargetAttribute(head.targetKey, it.attribute)) }
        }
        when (val target = assignment.target) {
            is TargetRef.Group -> {
                out.add(FxEngine.TargetAttribute(target.key, canonical))
                val members = try {
                    fixtures.untypedGroup(target.key).fixtures
                } catch (_: IllegalStateException) { emptyList() }
                for (member in members) {
                    if (member is Fixture) {
                        out.add(FxEngine.TargetAttribute(member.key, canonical))
                        landed(member)
                    }
                }
            }
            is TargetRef.Fixture -> {
                out.add(FxEngine.TargetAttribute(target.key, canonical))
                runCatching { fixtures.untypedGroupableFixture(target.key) }.getOrNull()?.let(::landed)
            }
        }
    }
    return out
}

// Canonical form for property names is defined in [uk.me.cormack.lighting7.fx.canonicalAttributeName]
// — shared with [PersistedFixtureReferenceValidator] so route handlers and validation
// don't drift apart on the aliasing rule.

/**
 * Fixture property lookup used when building Layer 4 assignments. Returns the resolved
 * category / composition override for [attribute] on [fixture], or null if the name is
 * not a known annotated property.
 *
 * Handles the synthetic aliases the target-resolution code already understands:
 * `"position"` (paired PAN+TILT), `"colour"` / `"color"` / `"rgbColour"` (RGB+W/A/UV bundle).
 * For these names [fixture] is consulted only to verify the capability exists.
 *
 * The name is canonicalised unconditionally, which is sound because no property may be named an
 * alias (`FixtureAttributeNameAliasTest`): a colour wheel is `colourWheel`, never `colour`.
 */
internal fun fixtureCategoryFor(
    fixture: GroupableFixture,
    attribute: String,
): Pair<AttributeCategory, CompositionRule>? {
    // The class catalogue rather than `Fixture.fixtureAttribute`, so an element (a cell) answers
    // from its own `@FixtureAttribute` members — the cook composes a Look's element rows onto it.
    val byName = FixtureAttributeCatalogue.of(fixture::class).byName
    val canonical = canonicalAttributeName(attribute)
    if (canonical.equals("position", ignoreCase = true)) {
        // Synthetic compound of PAN + TILT. Composition defaults to the PAN category's rule;
        // any override on the pan property is honoured.
        val panProp = byName["pan"]
        return panProp?.let { it.category to it.composition } ?: (AttributeCategory.PAN to CompositionRule.UNSET)
    }
    val prop = byName[canonical] ?: return null
    return prop.category to prop.composition
}

/**
 * Whether [attribute] on [fixture] is a slot channel ([Fixture.Property.settingBacked]), looked
 * up by its canonical name as [fixtureCategoryFor] does; null when [fixture] has no such property. What a COLOUR property's stored value means
 * depends on it: a colour wheel's or gel scroller's row is a level.
 */
internal fun isSettingBacked(fixture: GroupableFixture, attribute: String): Boolean? =
    FixtureAttributeCatalogue.of(fixture::class).byName[canonicalAttributeName(attribute)]?.settingBacked

/**
 * [attribute]'s part in [fixture]'s `bundleWithColour` bundle — the role
 * [CueAssignmentResolver.Assignment.bundleRole] carries into composition. From the class catalogue,
 * so an element (a head) answers from its own `@FixtureAttribute` members. A class with no bundled
 * emitter has no bundle, so its colour is not [CueAssignmentResolver.BundleRole.COLOUR] either.
 */
internal fun bundleRoleOf(fixture: GroupableFixture, attribute: String): CueAssignmentResolver.BundleRole? {
    val catalogue = FixtureAttributeCatalogue.of(fixture::class)
    if (catalogue.bundledByCategory.isEmpty()) return null
    return when {
        catalogue.byName[attribute]?.bundleWithColour == true -> CueAssignmentResolver.BundleRole.EMITTER
        attribute == catalogue.colour?.name -> CueAssignmentResolver.BundleRole.COLOUR
        else -> null
    }
}

/**
 * Build the flat [CueAssignmentResolver.Assignment] list for a single cue's [attributeAssignments],
 * expanding group targets to per-member rows. Member rows produced by a group expansion carry
 * `targetIsGroup = true` so the resolver's specificity rule can drop them when the same cue
 * also asserts a direct fixture-level row on the same (fixtureKey, property).
 *
 * Assignments whose fixture, group, or property cannot be resolved are logged at warn and
 * skipped — missing data must not break cue apply.
 *
 * A literal row takes its category from the reference fixture: a group's first member with the
 * attribute. A literal group row lands on the members that have it and skips the rest. A
 * palette reference (`pal:{uuid}`) resolves **per head**, each on the property it lands on there, so
 * a mixed group's members can land on different properties ([PaletteReferences]).
 */
internal fun buildCueAssignmentsForCue(
    fixtures: Fixtures,
    cueData: CueApplyData,
    /** How a `pal:` row resolves per head (palette-references plan D2); null skips reference rows. */
    references: PaletteReferences? = null,
    /** What an unstamped stack build ranks against ([cueDerivedPriority]). */
    ranks: StackRanks? = null,
): List<CueAssignmentResolver.Assignment> {
    if (cueData.attributeAssignments.isEmpty()) return emptyList()
    val priority = cueDerivedPriority(cueData, ranks)
    val out = ArrayList<CueAssignmentResolver.Assignment>(cueData.attributeAssignments.size * 2)
    val referenced = cueData.attributeAssignments.mapNotNull { a ->
        PaletteReferences.uuidOf(a.value)?.let { (a.target.key to canonicalAttributeName(a.attribute)) to it }
    }.toMap()

    for (assignment in cueData.attributeAssignments) {
        val canonical = canonicalAttributeName(assignment.attribute)
        val target = assignment.target

        // Resolve a reference fixture for category lookup and, for groups, the members.
        // members is empty iff the target is a Fixture — used below as the fanout discriminator.
        val members: List<Fixture>
        val referenceFixture: GroupableFixture
        when (target) {
            is TargetRef.Group -> {
                val group = try {
                    fixtures.untypedGroup(target.key)
                } catch (_: IllegalStateException) {
                    logger.warn("cue {}: group '{}' missing — skipping assignment for {}", cueData.cueId, target.key, assignment.attribute)
                    continue
                }
                members = group.fixtures.filterIsInstance<Fixture>()
                if (members.isEmpty()) {
                    logger.warn("cue {}: group '{}' has no Fixture members — skipping assignment", cueData.cueId, target.key)
                    continue
                }
                referenceFixture = members.firstOrNull { it.takesAttribute(canonical) } ?: members.first()
            }
            is TargetRef.Fixture -> {
                // `untypedGroupableFixture`: a fixture-typed row whose key is an element key is a
                // **cell-target row** — a head of a multi-head fixture, which Record writes when the
                // programmer holds one. It resolves and composes like any other head.
                referenceFixture = try {
                    fixtures.untypedGroupableFixture(target.key)
                } catch (_: IllegalStateException) {
                    logger.warn("cue {}: fixture '{}' missing — skipping assignment for {}", cueData.cueId, target.key, assignment.attribute)
                    continue
                }
                members = emptyList()
            }
        }

        // Assignment.fadeWeight always 1.0 here — crossfade progress is applied per-cue by
        // [CueAssignmentLayer.updateFadeWeights] at publish time, not baked into individual rows.
        fun row(
            key: String,
            fixture: GroupableFixture,
            isGroup: Boolean,
            category: AttributeCategory,
            override: CompositionRule,
            value: CueAssignmentResolver.AttributeValue,
            attribute: String = canonical,
        ) = CueAssignmentResolver.Assignment(
            cueId = cueData.cueId,
            priority = priority,
            fadeWeight = 1.0,
            targetKey = key,
            targetIsGroup = isGroup,
            attribute = attribute,
            category = category,
            compositionOverride = override,
            value = value,
            // The stored row's own fade. Dropped here until sweep item B1: the column, the DTO, the
            // exporter and the cue routes all carried it, and the one hop into the composition
            // layer did not — so a cue's local row snapped while a template applied as values faded.
            fadeDurationMs = assignment.fadeDurationMs,
            // Per member, not off the reference fixture: whether a slider shares its channel with the
            // colour is a fact about each member's class, and a mixed group may disagree.
            bundleRole = bundleRoleOf(fixture, attribute),
            colourIsIntensity = HeadIntensity.colourIsIntensity(fixture, attribute),
            strobe = StrobeHead.of(fixture, attribute),
            step = SliderStep.of(fixture, attribute),
            // The stored row's own target, group or fixture, whichever member this copy landed on.
            sourceTarget = target,
        )

        // A palette reference resolves per head, each on the property it lands on there.
        if (PaletteReferences.isReference(assignment.value)) {
            val paletteUuid = PaletteReferences.uuidOf(assignment.value)
            if (paletteUuid == null || references == null) {
                logger.warn("cue {}: reference '{}' for {}.{} cannot resolve — skipping", cueData.cueId, assignment.value, target.key, assignment.attribute)
                continue
            }
            val heads = members.ifEmpty { listOf(referenceFixture) }
            for ((head, resolved) in heads.flatMap { references.resolveFanned(it, canonical, paletteUuid) }) {
                val value = resolved.landed(PaletteReferences.fineReferenced(head, paletteUuid) { referenced[target.key to it] }) ?: continue
                val (headCategory, headOverride) = fixtureCategoryFor(head, resolved.attribute) ?: continue
                out.add(row(head.targetKey, head, isGroup = members.isNotEmpty(), headCategory, headOverride, value, resolved.attribute).copy(reference = paletteUuid))
            }
            continue
        }

        // A literal: the reference fixture, a group's first member with the attribute, gives the
        // category, and a member without it takes nothing. Each head parses against its own
        // backing, since a mixed group may hold a slider on one head and a setting on another.
        val playable = members.isEmpty() || referenceFixture.takesAttribute(canonical)
        val (category, override) = fixtureCategoryFor(referenceFixture, canonical)?.takeIf { playable } ?: run {
            logger.warn("cue {}: property '{}' not found on '{}' — skipping", cueData.cueId, assignment.attribute, target.key)
            continue
        }

        fun parseFor(head: GroupableFixture) = CueAssignmentResolver.parseAssignmentValue(
            category, canonical, assignment.value, settingBacked = isSettingBacked(head, canonical),
        )

        val parsed = parseFor(referenceFixture) ?: run {
            logger.warn("cue {}: invalid value '{}' for {}.{} — skipping", cueData.cueId, assignment.value, target.key, assignment.attribute)
            continue
        }

        if (members.isEmpty()) {
            out.add(row(target.key, referenceFixture, isGroup = false, category, override, parsed))
        } else {
            // Emit only per-member rows; the group-level key isn't a resolvable fixture at
            // publish time. Mark these as targetIsGroup=true so a direct fixture-level row
            // for the same member overrides via [CueAssignmentResolver.applySpecificity].
            for (member in members) {
                if (!member.takesAttribute(canonical)) continue
                val value = parseFor(member) ?: continue
                out.add(row(member.key, member, isGroup = true, category, override, value))
            }
        }
    }
    return out
}

/**
 * Republish Layer 4 for [cueId] from pre-built [applyData], combining the cue's own property
 * assignments with those of each immediate preset application (timed presets don't contribute
 * — matching a GO's first publish). Effects are left alone: this is the Layer 4 half of an apply.
 *
 * Used by Record/Update and the programmer surface after they rewrite a cue that is currently
 * live. Without it the DB rows and the published layer disagree, and the next Clear would
 * snap the rig back to the cue's pre-edit values.
 */
internal fun republishCueLayer(state: State, cueId: Int, applyData: CueApplyData) {
    val engine = state.show.fxEngine
    val combined = buildCombinedCueLayerRows(state, cueId, applyData)
    if (combined.rows.isNotEmpty()) {
        engine.cueLayer.setAssignments(
            cueId, combined.rows,
            stompSuppression = combined.stompSuppression,
        )
    } else {
        engine.cueLayer.removeAssignments(cueId)
    }
}

/**
 * The cook [republishCueLayer] would publish: the cue's layer stack flattened with its own local
 * rows on top (timed layers don't contribute unless named in [firedTimedLayerIds] — matching a
 * GO's first publish).
 *
 * Returns the whole [CookResult], not just its rows. A caller that only wants values takes `.rows`;
 * one that *publishes* must carry `.stompSuppression` with them, or a stomping layer's effect
 * suppression outlives the cook that justified it.
 *
 * Split out from [republishCueLayer] so a caller that needs to rebuild several cues can publish
 * them in one pass — see `republishForLookEdit`, where publishing per cue would take the engine
 * lock and transmit once per cue for what is a single operator edit.
 *
 * [firedTimedLayerIds] names the timed layers that have already fired, so a rebuild triggered while
 * a timed layer is live reproduces its contribution instead of dropping it. See
 * [uk.me.cormack.lighting7.fx.CueTriggerManager] for why firing re-cooks rather than appending.
 * Defaulting to null — "ask the trigger manager" — rather than to the empty set is deliberate: an
 * explicit-empty default made every caller silently retract a live timed layer's rows.
 */
internal fun buildCombinedCueLayerRows(
    state: State,
    cueId: Int,
    applyData: CueApplyData,
    firedTimedLayerIds: Set<Int>? = null,
    /**
     * The priority to cook at; null is the cue's live one (its holds'), else the one its fading rows
     * publish at, else [applyData]'s own.
     */
    priority: Int? = null,
): CookResult = buildCombinedCueLayerCook(state, cueId, applyData, firedTimedLayerIds, priority, withFx = false).values

/**
 * [buildCombinedCueLayerRows] with its layers' effects from the same cook ([CueComposer.cookAll]),
 * for a caller that compares or spawns them beside the rows. Fired timed layers' effects are in it.
 */
internal fun buildCombinedCueLayerCook(
    state: State,
    cueId: Int,
    applyData: CueApplyData,
    firedTimedLayerIds: Set<Int>? = null,
    priority: Int? = null,
    withFx: Boolean = true,
    /** The Looks the layers cook from: the registry's, or a caller's working out an edit not yet written. */
    resolveLook: (UUID) -> LookSnapshot? = state.show.lookRegistry::snapshot,
): CueComposer.FullCook {
    // A live cue composes at its holds' priority, whichever entry (or none) [applyData] was built from.
    // A cue whose last hold has gone while its rows still fade out keeps the priority they publish at.
    val live = priority
        ?: state.show.cueStackManager.holds.priorityOf(cueId)
        ?: state.show.fxEngine.cueLayer.publishedPriorityOf(cueId)
    val data = live?.let { applyData.copy(livePriority = it) } ?: applyData
    val ranks = state.show.cueStackManager.holds.ranks
    val cueOwn = buildCueAssignmentsForCue(state.show.fixtures, data, state.show.paletteReferences, ranks)
    return CueComposer.cookAll(
        fixtures = state.show.fixtures,
        cueId = cueId,
        priority = cueDerivedPriority(data, ranks),
        layers = data.layers,
        localRows = cueOwn,
        resolveLook = resolveLook,
        resolvePalette = state.show.paletteRegistry::snapshot,
        includeTimed = firedTimedLayerIds ?: state.cueTriggerManager.firedTimedLayerIds(cueId),
        withFx = withFx,
    )
}
