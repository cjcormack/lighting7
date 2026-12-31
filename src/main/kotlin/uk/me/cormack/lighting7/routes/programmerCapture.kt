package uk.me.cormack.lighting7.routes

import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.dmx.DmxColour
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.dmx.DmxWhiteMixColour
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.fx.ExtendedColour
import uk.me.cormack.lighting7.fx.FxEngine
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.FxOutput
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.ProgrammerLayer
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.ProgrammerStore
import uk.me.cormack.lighting7.fx.ProgrammerValue
import uk.me.cormack.lighting7.fx.SettingTarget
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.TargetCoverage
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.fx.maskAllows
import uk.me.cormack.lighting7.fx.familyForAttribute
import uk.me.cormack.lighting7.fx.familyForFxAttribute
import uk.me.cormack.lighting7.fx.storedPhaseOffset
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.state.State
import java.util.UUID
import java.awt.Color
import kotlin.reflect.KProperty1
import uk.me.cormack.lighting7.show.membersTaking
import uk.me.cormack.lighting7.show.referenceFixtureFor

private val logger = LoggerFactory.getLogger("uk.me.cormack.lighting7.routes.programmerCapture")

/**
 * Where a Record reads its content from.
 *
 * The default, [TOUCHED], is the point of the whole redesign: what records is what the
 * operator busked, read straight out of the programmer rather than reverse-engineered from
 * composed stage state.
 */
enum class RecordSource {
    /**
     * Programmer entries whose winning slot is an operator edit, plus touched sideband slots.
     * Excludes unpark hand-downs.
     */
    TOUCHED,

    /**
     * Everything [TOUCHED] takes plus untouched slots but a check's — today that means unpark hand-downs,
     * which are channel-shaped by construction and so only ever appear in the sideband. "Record
     * the rig exactly as the programmer is holding it", for when a park/unpark cycle is part of
     * the look you want.
     */
    ALL,

    /**
     * The old `snapshot-from-live` behaviour: composed stage state (cue layer overlaid with the
     * programmer) plus every running effect. Captures everything on stage, including values no one
     * in this session touched.
     */
    STAGE_SNAPSHOT,
}

/** Why a programmer entry didn't make it into the recording. Surfaced to the operator. */
enum class RecordSkipReason {
    /** The fixture the entry names no longer exists in the patch. */
    MISSING_FIXTURE,

    /** The property no longer resolves on that fixture (renamed or removed). */
    MISSING_ATTRIBUTE,

    /** A sideband channel with no backing property — cue assignments have no channel form. */
    NO_BACKING_ATTRIBUTE,

    /** Filtered out by the request's attribute mask. */
    MASKED_OUT,

    /**
     * Outside the request's fixture scope. Recording a **Look** from the *whole* programmer is
     * almost always wrong — "Warm Amber" would capture every head the programmer happens to hold —
     * so the Look routes pass the operator's selection and everything else reports this.
     */
    OUT_OF_SCOPE,
}

/** One entry that couldn't be recorded, named however it can be. */
data class RecordSkip(
    val targetKey: String? = null,
    val attribute: String? = null,
    val universe: Int? = null,
    val channel: Int? = null,
    val reason: RecordSkipReason,
)

/**
 * One fixture-level value pulled out of the programmer, before group collapse.
 *
 * [sourceGroup] is the hint that lets [collapseRecordingToAssignments] consider emitting a
 * group row; it is only a candidate, never authoritative — see that function.
 */
data class RecordEntry(
    val fixtureKey: String,
    val attribute: String,
    val value: CueAssignmentResolver.AttributeValue,
    val sourceGroup: String?,
    val family: AttributeFamily?,
    /**
     * The programmer's own value for this key when [value] is not it — set only where
     * `reconcileBundledEmitterEntries` rewrote a colour or an emitter to the on-stage value its
     * bundle partner decided. Update reads it: "did the operator change this since Include?" is
     * a question about the slot, not about a value derived from another key.
     */
    val reconciledFrom: CueAssignmentResolver.AttributeValue? = null,
    /**
     * The palette the slot references (palette-references plan D16): recorded into a cue or a Look as
     * the reference, [value] being what it resolves to now. Null for a literal.
     */
    val reference: java.util.UUID? = null,
) {
    /**
     * The value a row records: the reference, else the literal. An entry its bundle partner rewrote
     * ([reconciledFrom]) records the literal on stage, which the reference would not play back.
     */
    fun storedValue(): String = reference?.takeIf { reconciledFrom == null }?.let(PaletteReferences::valueOf) ?: value.serialize()

    /**
     * Whether [other], a slot's value or a baseline, is this entry's own: a reference to the same
     * palette — whatever each resolves to, since a palette edit moves both — else the same literal.
     */
    fun sameAs(other: ProgrammerValue): Boolean {
        val otherReference = (other as? ProgrammerValue.Reference)?.paletteUuid
        if (reference != null || otherReference != null) return otherReference == reference
        return other.resolved == (reconciledFrom ?: value)
    }

    /** This entry as a baseline for [sameAs]. */
    fun baseline(): ProgrammerValue =
        reference?.let { ProgrammerValue.Reference(it, reconciledFrom ?: value) } ?: ProgrammerValue.Hard(reconciledFrom ?: value)
}

/** Everything one Record source produced, ready to be written into a cue. */
data class ProgrammerRecording(
    val rows: List<CueAttributeAssignmentDto>,
    /**
     * The programmer's Look-layer stack, in order — the *structure* Record saves.
     *
     * Taken from [uk.me.cormack.lighting7.fx.ProgrammerStore.layers] rather than reconstructed from
     * the running effects, because the stack is the thing the operator built: it carries the blend
     * mode, amount, mask and target set, none of which survive in an `FxInstance`.
     *
     * **Empty for [RecordSource.ALL], and that is the whole meaning of that source.** See
     * `collectProgrammerRecording`.
     */
    val layers: List<CueLayerDto>,
    val adHocFx: List<CueAdHocFxDto>,
    val groupRowsEmitted: Int,
    val skipped: List<RecordSkip>,
    /**
     * The live instance each of [adHocFx] was captured from, by [FxInstance.id] and index, so
     * a write can point it at the child it became; null for a stage snapshot's FX no Local effect
     * stands for.
     */
    val adHocSourceIds: List<Long?> = emptyList(),
)

/**
 * The programmer as one read: its property entries, its sideband entries, and for each sideband
 * entry the property covering it with that property's value on the wire. Two collections from one
 * snapshot agree on every value, which is what lets a Record's recording and Update's baseline
 * come from one moment.
 */
internal class ProgrammerSnapshot private constructor(
    val entries: List<ProgrammerStore.EntryView>,
    val channels: List<Channel>,
) {
    class Channel(
        val entry: ProgrammerStore.ChannelEntryView,
        val coveringKey: CueAssignmentResolver.Key?,
        /**
         * The sideband holds one channel; the property it backs may span several (a colour
         * bundle, both position axes), so the value is read from the output rather than from
         * the slot — the other channels' current values have to come from somewhere.
         */
        val outputValue: CueAssignmentResolver.AttributeValue?,
    )

    /** This read with [entries] and [channels] in its place: the programmer as a change would leave it. */
    fun replacedBy(entries: List<ProgrammerStore.EntryView>, channels: List<Channel>) = ProgrammerSnapshot(entries, channels)

    companion object {
        /**
         * [entry] without a check's slots, or null when it holds nothing else: what Check holds up is
         * never Record's, Update's or a palette's to read (phone-views plan D16), and an operator's
         * value under it is what they read instead.
         */
        private fun withoutCheck(entry: ProgrammerStore.EntryView): ProgrammerStore.EntryView? {
            if (entry.slots.none { it.owner == ProgrammerOwner.CHECK }) return entry
            val slots = entry.slots.filter { it.owner != ProgrammerOwner.CHECK }
            return if (slots.isEmpty()) null else entry.copy(slots = slots)
        }

        fun of(state: State): ProgrammerSnapshot {
            val store = state.show.programmerStore
            val fixtures = state.show.fixtures
            val channels = store.channelEntries().map { entry ->
                val key = state.show.fxEngine.cascade.resolveChannelCoveringKey(entry.universe, entry.channel)
                val fixture = key?.let { runCatching { fixtures.untypedGroupableFixture(it.targetKey) }.getOrNull() }
                val value = fixture?.let {
                    if (store.valueFor(ProgrammerOwner.CHECK, key.targetKey, key.attribute) != null) {
                        valueBeneathCheck(state, it, key)
                    } else {
                        readOutputAttributeValue(state, it, canonicalAttributeName(key.attribute), entry.universe)
                    }
                }
                Channel(entry, key, value)
            }
            return ProgrammerSnapshot(store.entries().mapNotNull(::withoutCheck), channels)
        }

        /**
         * [key]'s value composed without the check's slot on it: the sideband channel and the
         * operator's own values over the cue layer. The output would carry what the check holds on
         * the property's other channels.
         */
        private fun valueBeneathCheck(state: State, fixture: GroupableFixture, key: CueAssignmentResolver.Key): CueAssignmentResolver.AttributeValue? {
            val target = state.show.fxEngine.cascade.inferTargetForAttribute(fixture, key) ?: return null
            return when (val output = state.show.layerResolver.beneath(ProgrammerOwner.CHECK, target, fixture, key.targetKey)) {
                is FxOutput.Slider ->
                    if (target is SettingTarget) CueAssignmentResolver.AttributeValue.Setting(output.value)
                    else CueAssignmentResolver.AttributeValue.Slider(output.value)
                is FxOutput.Colour -> CueAssignmentResolver.AttributeValue.Colour(output.color)
                is FxOutput.Position -> CueAssignmentResolver.AttributeValue.Position(output.pan, output.tilt)
                is FxOutput.Steps, FxOutput.Hold -> null
            }
        }
    }
}

/**
 * Read the programmer's property entries (and the sideband slots that lift to properties) as
 * fixture-level [RecordEntry] rows.
 *
 * Shared by Record and by Update, which needs the same key set before comparing each entry
 * against what Include put there.
 *
 * **Precedence across granularities is by recency**, using [ProgrammerStore.Slot.seq] — the
 * same rule the render path applies (`FxTarget.composeProgrammerOver` compares a property
 * entry's seq against a covering sideband slot's and takes the newer). Record has to agree
 * with it, or a raw pan drag over an older Locate would show the new angle on stage and
 * record the old one — a fresh instance of exactly the lossiness this redesign removes.
 */
internal fun collectProgrammerEntries(
    state: State,
    source: RecordSource,
    mask: Set<AttributeFamily>?,
    /**
     * Restrict to these target keys (groups already expanded; a cell's element key is its own
     * entry). Null or empty = no restriction. A key is in scope when the scope **covers** it —
     * [uk.me.cormack.lighting7.fx.TargetCoverage.covers] — so a cell is in scope under its parent.
     */
    targets: Set<String>? = null,
    snapshot: ProgrammerSnapshot = ProgrammerSnapshot.of(state),
): Pair<List<RecordEntry>, List<RecordSkip>> {
    val fixtures = state.show.fixtures
    val entries = LinkedHashMap<Pair<String, String>, RecordEntry>()
    val seqs = HashMap<Pair<String, String>, Long>()
    val skips = ArrayList<RecordSkip>()

    val scope = targets?.takeIf { it.isNotEmpty() }
    val scopeTargets = scope?.mapTo(HashSet()) { CueTargetDto(TargetRef.Fixture.TYPE, it) }
    val coverage = TargetCoverage { fixtures }

    fun accept(
        fixtureKey: String,
        rawAttributeName: String,
        value: CueAssignmentResolver.AttributeValue,
        sourceGroup: String?,
        seq: Long,
        reference: java.util.UUID? = null,
    ) {
        val attribute = canonicalAttributeName(rawAttributeName)
        val mapKey = fixtureKey to attribute
        // Older than what already claimed this property — the newer write is what's on stage.
        if (seqs[mapKey]?.let { it >= seq } == true) return
        if (scopeTargets != null && !coverage.covers(scopeTargets, CueTargetDto(TargetRef.Fixture.TYPE, fixtureKey))) {
            skips += RecordSkip(fixtureKey, attribute, reason = RecordSkipReason.OUT_OF_SCOPE)
            return
        }
        val fixture = try {
            fixtures.untypedGroupableFixture(fixtureKey)
        } catch (_: Exception) {
            skips += RecordSkip(fixtureKey, attribute, reason = RecordSkipReason.MISSING_FIXTURE)
            return
        }
        val family = familyForAttribute(fixture, attribute)
        if (family == null) {
            skips += RecordSkip(fixtureKey, attribute, reason = RecordSkipReason.MISSING_ATTRIBUTE)
            return
        }
        if (!maskAllows(mask, family)) {
            skips += RecordSkip(fixtureKey, attribute, reason = RecordSkipReason.MASKED_OUT)
            return
        }
        entries[mapKey] = RecordEntry(fixtureKey, attribute, value, sourceGroup, family, reference = reference)
        seqs[mapKey] = seq
    }

    for (entry in snapshot.entries) {
        val top = entry.slots.firstOrNull() ?: continue
        if (source == RecordSource.TOUCHED && !top.touched) continue
        accept(entry.fixtureKey, entry.attribute, top.value.resolved, top.sourceGroup, top.seq, (top.value as? ProgrammerValue.Reference)?.paletteUuid)
    }

    // Sideband slots that a property covers can still be recorded — a raw pan/tilt drag from
    // the Channels view becomes a `position` row rather than vanishing, which is a capability
    // today's snapshot doesn't have. Slots with no covering property genuinely cannot: there
    // is no (target, property) to name them by, and inventing a channel-shaped cue child would
    // resurrect the channel/property split this redesign removed.
    for (channel in snapshot.channels) {
        val channelEntry = channel.entry
        val top = channelEntry.slots.firstOrNull() ?: continue
        if (source == RecordSource.TOUCHED && !top.touched) continue
        val key = channel.coveringKey
        if (key == null) {
            skips += RecordSkip(
                universe = channelEntry.universe,
                channel = channelEntry.channel,
                reason = RecordSkipReason.NO_BACKING_ATTRIBUTE,
            )
            continue
        }
        val canonical = canonicalAttributeName(key.attribute)
        // Cheap pre-check before the fixture/output reads below, which aren't free.
        if (seqs[key.targetKey to canonical]?.let { it >= top.seq } == true) continue
        try {
            fixtures.untypedGroupableFixture(key.targetKey)
        } catch (_: Exception) {
            skips += RecordSkip(key.targetKey, canonical, reason = RecordSkipReason.MISSING_FIXTURE)
            continue
        }
        val value = channel.outputValue
        if (value == null) {
            skips += RecordSkip(key.targetKey, canonical, reason = RecordSkipReason.MISSING_ATTRIBUTE)
            continue
        }
        accept(key.targetKey, canonical, value, sourceGroup = null, seq = top.seq)
    }

    reconcileBundledEmitterEntries(entries, seqs, fixtures)
    return entries.values.toList() to skips
}

/**
 * Make a fixture's colour entry and its bundled W/A/UV emitter entries agree, on the value that is
 * **on stage** — the newer of the two writes, a tie going to the emitter, which is exactly how
 * `FxTarget.composeProgrammerOver` arbitrates the shared channel.
 *
 * Needed because playback does not arbitrate by recency: Layer 4 lets the emitter's own row win
 * outright (`CueAssignmentResolver.reconcileBundledEmitters`). Record white 200 and then a colour
 * carrying W 0, and the stage shows W 0 while a cue holding both rows as-was would play back 200.
 * Writing the on-stage value into both rows is what makes the recording play back what was seen
 * — and makes the cue read honestly in the editor, where the colour row otherwise shows a W the
 * rig never had.
 *
 * Only the bundle's own colour takes part ([FixtureAttributeCatalogue.Entry.colour]) — a colour
 * macro is COLOUR-category too and carries no emitter. Every reader of [collectProgrammerEntries]
 * gets this: Record, the stage snapshot overlay, and Update, which decides "changed since Include"
 * on the slot's own value ([RecordEntry.reconciledFrom]) so an untouched pair is never rewritten,
 * and writes a reconciled emitter back only when the colour that overrode it changed.
 * Only pairs the recording holds *both* halves of are touched — the two share
 * a mask group and a target, so the one way to hold half is a `TOUCHED` source that the other half
 * was never touched under, and there the untouched half is not being recorded at all.
 */
private fun reconcileBundledEmitterEntries(
    entries: LinkedHashMap<Pair<String, String>, RecordEntry>,
    seqs: Map<Pair<String, String>, Long>,
    fixtures: Fixtures,
) {
    for (fixtureKey in entries.keys.mapTo(LinkedHashSet()) { it.first }) {
        val fixture = runCatching { fixtures.untypedGroupableFixture(fixtureKey) }.getOrNull() ?: continue
        val catalogue = FixtureAttributeCatalogue.of(fixture::class)
        if (catalogue.bundledByCategory.isEmpty()) continue
        // The bundle's own colour only — a colour macro is COLOUR-category too, and is no part of it.
        val colourKey = fixtureKey to (catalogue.colour?.name ?: continue)
        val colourEntry = entries[colourKey] ?: continue
        val original = (colourEntry.value as? CueAssignmentResolver.AttributeValue.Colour)?.value ?: continue
        val colourSeq = seqs[colourKey] ?: continue
        var colour = original
        for ((category, attribute) in catalogue.bundledByCategory) {
            val emitterKey = fixtureKey to attribute.name
            val emitter = entries[emitterKey] ?: continue
            val level = (emitter.value as? CueAssignmentResolver.AttributeValue.Slider)?.value ?: continue
            val emitterSeq = seqs[emitterKey] ?: continue
            val onStage = if (colourSeq > emitterSeq) {
                when (category) {
                    AttributeCategory.WHITE -> colour.white
                    AttributeCategory.AMBER -> colour.amber
                    AttributeCategory.UV -> colour.uv
                    else -> continue
                }
            } else {
                level
            }
            colour = when (category) {
                AttributeCategory.WHITE -> colour.copy(white = onStage)
                AttributeCategory.AMBER -> colour.copy(amber = onStage)
                AttributeCategory.UV -> colour.copy(uv = onStage)
                else -> colour
            }
            if (onStage != level) {
                entries[emitterKey] = emitter.copy(
                    value = CueAssignmentResolver.AttributeValue.Slider(onStage),
                    reconciledFrom = emitter.value,
                )
            }
        }
        if (colour != original) {
            entries[colourKey] = colourEntry.copy(
                value = CueAssignmentResolver.AttributeValue.Colour(colour),
                reconciledFrom = colourEntry.value,
            )
        }
    }
}

/**
 * A programmer layer as the cue row that would recreate it.
 *
 * `sourceCueLayerId` is deliberately not carried across: it names the row this layer was *included
 * from*, which is Update's diff key, and has no meaning in a freshly written cue.
 */
internal fun ProgrammerLayer.toCueLayerDto() = CueLayerDto(
    // Exactly one, from the source's own kind — the DTO's write contract.
    lookId = source.id.takeUnless { source.isPalette },
    paletteId = source.id.takeIf { source.isPalette },
    sortOrder = sortOrder,
    enabled = enabled,
    targets = targets,
    attributeMask = attributeMask,
    blendMode = blendMode,
    amount = amount,
    stomp = stomp,
    speedMasterUuid = speedMasterUuid?.toString(),
    rateSpeedMasterUuid = rateSpeedMasterUuid?.toString(),
)

/**
 * Is [target] wholly inside [scope]? A null scope means "no restriction" and accepts everything.
 *
 * **Wholly** is the load-bearing word, and it is what makes one rule serve both directions. A
 * group target writes to every member, so one whose membership only partly overlaps the
 * selection would put values on heads the operator didn't select. Recording therefore drops
 * such a target, and the destructive `UPDATE_EXISTING` / `REMOVE` passes preserve it — the same
 * predicate, read once as "may I capture this" and once as "may I overwrite this".
 *
 * The TOUCHED/ALL path gets this for free rather than through this function:
 * [collapseRecordingToAssignments] only emits a group row when every member with the attribute has
 * an entry, and a selection leaving one of those out has already lost it. A stored or captured
 * group row is read the same way, by [rowInScope].
 */
internal fun targetInScope(fixtures: Fixtures, target: TargetRef, scope: Set<String>?): Boolean {
    if (scope == null) return true
    return when (target) {
        // Through `covers`: a cell is in scope under its parent, on every record path alike.
        is TargetRef.Fixture -> TargetCoverage { fixtures }.covers(
            scope.mapTo(HashSet()) { CueTargetDto(TargetRef.Fixture.TYPE, it) },
            CueTargetDto(TargetRef.Fixture.TYPE, target.key),
        )
        is TargetRef.Group -> {
            val members = try {
                fixtures.untypedGroup(target.key).fixtures.filterIsInstance<Fixture>()
            } catch (_: Exception) {
                return false
            }
            members.isNotEmpty() && members.all { it.key in scope }
        }
    }
}

/**
 * [targetInScope] for a value row. A literal group row writes only the members that have
 * [attribute], so they alone must be in [scope]; a palette reference can land on any of them.
 */
internal fun rowInScope(
    fixtures: Fixtures,
    target: TargetRef,
    attribute: String,
    value: String,
    scope: Set<String>?,
): Boolean {
    if (scope != null && target is TargetRef.Group && !PaletteReferences.isReference(value)) {
        val takers = fixtures.membersTaking(target.key, attribute)
        if (takers.isNotEmpty()) return takers.all { it.key in scope }
    }
    return targetInScope(fixtures, target, scope)
}

/** [targetInScope] for an effect's target: a selection is in scope when every item it names is. */
internal fun fxTargetInScope(fixtures: Fixtures, target: FxTargetsRef, scope: Set<String>?): Boolean =
    target.items.all { targetInScope(fixtures, it, scope) }

/**
 * Collect a full recording for [source], with the group-shape collapse already applied.
 *
 * [includeFx] controls whether programmer-band effects become cue FX children — an operator
 * recording "just the look" over a busked chase wants the values without the chase.
 *
 * [targets] restricts the capture to a set of fixture keys (groups already expanded by
 * [expandTargetsToFixtureKeys]); null means the whole programmer, which is the historical
 * behaviour and still the default.
 *
 * [snapshot] is the programmer the values are read from; a stage snapshot reads the stage instead.
 */
internal fun collectProgrammerRecording(
    state: State,
    source: RecordSource,
    mask: Set<AttributeFamily>?,
    includeFx: Boolean,
    targets: Set<String>? = null,
    snapshot: ProgrammerSnapshot = ProgrammerSnapshot.of(state),
): ProgrammerRecording {
    val fixtures = state.show.fixtures
    val scope = targets?.takeIf { it.isNotEmpty() }

    if (source == RecordSource.STAGE_SNAPSHOT) {
        // This branch never reaches `collectProgrammerEntries`, so it does not inherit that
        // function's scope filter and has to apply its own — without this, a scoped Record from
        // "Whole stage" would silently capture the entire rig.
        val captured = captureCurrentState(state)
        val rows = ArrayList<CueAttributeAssignmentDto>(captured.attributeAssignments.size)
        val skipped = ArrayList<RecordSkip>()
        for (row in captured.attributeAssignments) {
            // Scope before mask: an operator who narrowed by fixture should see the reason they
            // chose, not an attribute reason that happens to also apply.
            if (!rowInScope(fixtures, row.target, row.attribute, row.value, scope)) {
                skipped += RecordSkip(
                    row.targetKey, row.attribute, reason = RecordSkipReason.OUT_OF_SCOPE,
                )
                continue
            }
            if (!maskAllows(mask, familyForRow(fixtures, row))) {
                skipped += RecordSkip(
                    row.targetKey, row.attribute, reason = RecordSkipReason.MASKED_OUT,
                )
                continue
            }
            rows += row
        }
        val adHoc = if (includeFx) {
            captured.adHocFx.zip(captured.adHocSourceIds).filter { (effect, _) ->
                maskAllows(mask, familyForAdHoc(fixtures, effect)) &&
                    fxTargetInScope(fixtures, effect.target, scope)
            }
        } else emptyList()
        return ProgrammerRecording(
            rows = renumber(rows),
            adHocFx = adHoc.map { it.first },
            adHocSourceIds = adHoc.map { it.second },
            groupRowsEmitted = rows.count { it.targetType == TargetRef.Group.TYPE },
            skipped = skipped,
            // A stage snapshot describes what is *on stage*, which is not the same as what the
            // programmer's stack holds — the output may be coming from a live cue the operator never
            // touched. `captureCurrentState` reconstructs layers from the running effects instead.
            layers = captured.layers,
        )
    }

    val (entries, entrySkips) = collectProgrammerEntries(state, source, mask, scope, snapshot)
    val collapsed = collapseRecordingToAssignments(entries, fixtures)

    val bandFx = if (includeFx) {
        // A leaving instance is a release fading out, not something the programmer holds.
        state.show.fxEngine.getActiveFx()
            .filter { FxEngine.isProgrammerFxPriority(it.priority) && !it.leaving }
    } else emptyList()
    val captured = fxInstancesToCueChildren(state.show.fxEngine.inStoredApplyOrder(bandFx), mask, fixtures, scope)

    // **`ALL` means flatten; `TOUCHED` means save the structure.** The distinction is not a
    // convenience — emitting layers *and* the rows they cook to would put both representations of
    // the same keys into one cue. The composed output would be identical (cook overlays local rows
    // last), but the cue would be permanently detached from the Look: a later Look edit would move
    // the layer and be immediately overridden by the frozen local row. Silently losing the touring
    // behaviour is the worst available outcome, so the two sources are kept explicitly apart.
    //
    // The mechanism underneath is `touched`: layer-materialised slots carry `touched = false`, so
    // `collectProgrammerEntries(TOUCHED)` skips a key nothing local covers, while `ALL` picks it up.
    // So the rows are already right for each source; only `layers` has to differ.
    val layers: List<CueLayerDto> = if (source == RecordSource.ALL) {
        emptyList()
    } else {
        state.show.programmerStore.layers.map { it.toCueLayerDto() }
    }

    return ProgrammerRecording(
        rows = collapsed.rows,
        layers = layers,
        adHocFx = captured.map { it.second },
        groupRowsEmitted = collapsed.groupRows,
        skipped = entrySkips + collapsed.skipped,
        adHocSourceIds = captured.map { it.first.id },
    )
}

internal fun renumber(rows: List<CueAttributeAssignmentDto>): List<CueAttributeAssignmentDto> =
    rows.mapIndexed { index, row -> if (row.sortOrder == index) row else row.copy(sortOrder = index) }

/**
 * The mask group of a stored cue assignment row, resolved against its reference fixture (the
 * first member with the attribute for group rows). Null when nothing resolves — the caller decides what that
 * means, and for the destructive `UPDATE_EXISTING` pass it deliberately means "leave alone".
 */
internal fun familyForRow(fixtures: Fixtures, row: CueAttributeAssignmentDto): AttributeFamily? {
    val fixture = fixtures.referenceFixtureFor(row.target, row.attribute) ?: return null
    return familyForAttribute(fixture, row.attribute)
}

private fun familyForAdHoc(fixtures: Fixtures, effect: CueAdHocFxDto): AttributeFamily? {
    val attribute = effect.attribute ?: return null
    val fixture = fixtures.referenceFixtureFor(effect.target, attribute) ?: return null
    return familyForFxAttribute(fixture, attribute)
}

/**
 * Turn running FX instances into cue FX children, reusing the shape `captureCurrentState`
 * emits so a cue recorded from the programmer and one snapshotted from the stage describe
 * their effects identically.
 *
 * **Effects belonging to a programmer layer are skipped**, not collapsed into anything. The layer
 * itself is recorded (see [ProgrammerRecording.layers]) and re-spawns its own effects when the cue
 * fires, so emitting them here as well would put two contributors on one key — and the ad-hoc copy
 * would be detached from the Look, so a later Look edit would no longer move it. That is the same
 * double-representation trap [RecordSource.ALL] avoids on the value side.
 *
 * Everything else — a manually applied effect, a busked one — becomes an ad-hoc child, its place
 * in [instances] as its `sortOrder`: callers pass them in [FxEngine.inStoredApplyOrder], so the cue
 * spawns them back in the order they applied. Each child is answered beside the instance it came from.
 */
internal fun fxInstancesToCueChildren(
    instances: List<FxInstance>,
    mask: Set<AttributeFamily>?,
    fixtures: Fixtures,
    /**
     * Fixture scope, as [targetInScope] reads it. An effect is captured only when every head it
     * drives is in the selection: "record just these two heads" that quietly wrote a whole-rig
     * chase into the cue would be a worse surprise than dropping the chase and saying so.
     */
    scope: Set<String>? = null,
): List<Pair<FxInstance, CueAdHocFxDto>> {
    if (instances.isEmpty()) return emptyList()
    val adHocFx = ArrayList<Pair<FxInstance, CueAdHocFxDto>>()

    for (effect in instances) {
        // Owned by a layer: recorded as part of that layer, not as a loose child.
        if (effect.programmerLayerId != null) continue

        val targetType = effect.target.targetRef.discriminator
        val targetKey = effect.target.targetKey
        val target = FxTargetsRef.of(targetType, targetKey)

        if (!fxTargetInScope(fixtures, target, scope)) continue

        // An FX is masked by the property it drives, so "record only the colours" doesn't drag
        // a position wave along with them.
        if (mask != null) {
            val fixture = fixtures.referenceFixtureFor(target, effect.target.attribute)
            val group = fixture?.let { familyForAttribute(it, effect.target.on(it).attribute) }
            if (!maskAllows(mask, group)) continue
        }

        // One dynamics snapshot per row: reading a field twice (the != default comparisons)
        // straddling a concurrent edit would record an explicit value equal to the default
        // instead of the track-the-default null.
        val dyn = effect.dynamics
        adHocFx.add(
            effect to CueAdHocFxDto(
                    targetType = targetType,
                    targetKey = targetKey,
                    fxType = effect.fxTypeId,
                    family = recordedFxFamily(effect),
                    attribute = effect.target.attribute,
                    cycle = effect.timing.cycle,
                    blendMode = effect.blendMode.name,
                    order = dyn.order.javaClass.simpleName,
                    phaseOffset = effect.storedPhaseOffset(dyn),
                    elementMode = uk.me.cormack.lighting7.fx.ElementMode.stored(effect.spreadsOverMembers, dyn.elementMode),
                    elementFilter = if (dyn.elementFilter != uk.me.cormack.lighting7.fx.ElementFilter.ALL) {
                        dyn.elementFilter.name
                    } else null,
                    timing = if (dyn.timing != effect.effect.defaultTiming) {
                        dyn.timing
                    } else null,
                    parameters = effect.effect.parameters,
                    sortOrder = adHocFx.size,
                    // The cue child Include brought it back from, which Merge writes it onto.
                    uuid = effect.programmerOrigin?.childUuid,
                    // The effect's timing (venue-visit plan S15) — its master, or its Own tempo. The
                    // masters were left behind here before S15, so a recorded busk fell back to master 1.
                    speedMasterUuid = effect.speedMasterUuid?.toString(),
                    rateSpeedMasterUuid = effect.rateSpeedMasterUuid?.toString(),
                    ownBpm = effect.ownBpm,
                    amount = dyn.amount,
                    direction = dyn.direction.name,
                    runs = dyn.runs,
                    spread = dyn.spread,
                    wings = dyn.wings,
                    segments = dyn.segments,
                    parts = dyn.parts,
                    spreadUnit = uk.me.cormack.lighting7.fx.SpreadUnit.toStored(dyn.spreadUnit),
                    cycleUnit = effect.storedCycleUnit,
                    start = uk.me.cormack.lighting7.fx.FxStart.toStored(dyn.start),
                )
        )
    }

    return adHocFx
}

/**
 * The value a property is currently putting on the wire, read from the controller buffer with
 * the programmer's channel sideband laid over it.
 *
 * Used to lift a sideband channel slot into a whole-property value: the slot names one channel,
 * but a colour bundle or a position pair needs its siblings' current values too.
 *
 * Deliberately does *not* consult programmer property entries — the caller has already
 * preferred those, and re-reading them here would make the precedence rule live in two places.
 */
internal fun readOutputAttributeValue(
    state: State,
    fixture: GroupableFixture,
    attribute: String,
    universe: Int,
): CueAssignmentResolver.AttributeValue? {
    val canonical = canonicalAttributeName(attribute)
    if (canonical.equals("position", ignoreCase = true)) {
        val positioned = fixture as? WithPosition ?: return null
        val pan = positioned.pan as? DmxSlider
        val tilt = positioned.tilt as? DmxSlider
        if (pan == null || tilt == null) return null
        return CueAssignmentResolver.AttributeValue.Position(
            channelOutput(state, universe, pan.channelNo),
            channelOutput(state, universe, tilt.channelNo),
        )
    }
    return when (
        val raw = uk.me.cormack.lighting7.fx.AttributeChannelWriter
            .resolveAttribute(fixture, canonical)?.value
    ) {
        is DmxColour -> CueAssignmentResolver.AttributeValue.Colour(
            readOutputColour(state, fixture, raw, universe),
        )
        is DmxWhiteMixColour -> CueAssignmentResolver.AttributeValue.Colour(
            ExtendedColour(
                raw.mix.colourOf(
                    channelOutput(state, universe, raw.warm.channelNo),
                    channelOutput(state, universe, raw.cold.channelNo),
                ),
            ),
        )
        is DmxFixtureSetting<*> ->
            CueAssignmentResolver.AttributeValue.Setting(channelOutput(state, universe, raw.channelNo))
        is DmxSlider ->
            CueAssignmentResolver.AttributeValue.Slider(channelOutput(state, universe, raw.channelNo))
        else -> null
    }
}

/**
 * The fixture's current output colour (RGB plus bundled W/A/UV), read from the controller
 * buffer with the programmer sideband on top.
 *
 * Shared with `ChannelSocket`'s `updateChannel` shim, which layers its own
 * "prefer an existing programmer colour entry" rule over this so successive component drags
 * compose. Keeping the wire read in one place stops the two from drifting on which channels
 * count as part of the colour.
 */
internal fun readOutputColour(
    state: State,
    fixture: GroupableFixture?,
    dmxColour: DmxColour,
    universe: Int,
): ExtendedColour {
    // The class catalogue rather than `Fixture.bundledAttribute`, so a head of a multi-head
    // fixture reads its own bundled white: a head is no `Fixture`, and a cast that dropped it
    // read that white as 0 — which a single-component colour write then put on the wire.
    val bundledByCategory = fixture?.let { FixtureAttributeCatalogue.of(it::class).bundledByCategory }
    fun bundled(category: AttributeCategory): UByte {
        val prop = bundledByCategory?.get(category) ?: return 0u
        val dmx = try {
            @Suppress("UNCHECKED_CAST")
            (prop.classProperty as KProperty1<Any, *>).call(fixture) as? DmxSlider
        } catch (_: Exception) {
            null
        } ?: return 0u
        return channelOutput(state, universe, dmx.channelNo)
    }
    return ExtendedColour(
        Color(
            channelOutput(state, universe, dmxColour.redSlider.channelNo).toInt(),
            channelOutput(state, universe, dmxColour.greenSlider.channelNo).toInt(),
            channelOutput(state, universe, dmxColour.blueSlider.channelNo).toInt(),
        ),
        bundled(AttributeCategory.WHITE),
        bundled(AttributeCategory.AMBER),
        bundled(AttributeCategory.UV),
    )
}

/**
 * One channel's current output: the programmer's sideband slot if it holds one, else the
 * controller's buffer. Park is deliberately not consulted — a parked channel's *underlying*
 * value is what a cue should record, matching how the Layer 4 snapshot reads.
 */
private fun channelOutput(state: State, universe: Int, channelNo: Int): UByte {
    state.show.programmerStore.getChannel(universe, channelNo)?.let { return it }
    val controller = try {
        state.show.fixtures.controllerOrNull(Universe(0, universe))
    } catch (_: Exception) {
        logger.debug("no controller for universe {} while reading channel {}", universe, channelNo)
        null
    }
    return controller?.currentValues?.get(channelNo) ?: 0u
}
