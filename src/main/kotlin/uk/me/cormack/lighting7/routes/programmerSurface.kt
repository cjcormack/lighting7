package uk.me.cormack.lighting7.routes

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fx.lookFxSettings
import uk.me.cormack.lighting7.fx.settingsSnapshot
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.IncludedTarget
import uk.me.cormack.lighting7.fx.ProgrammerFxOrigin
import uk.me.cormack.lighting7.fx.ProgrammerStore
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.buildCueApplyData
import uk.me.cormack.lighting7.fx.CueApplyData
import uk.me.cormack.lighting7.fx.stackEntryPositions
import uk.me.cormack.lighting7.fx.StackEntryPositions
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.CueType
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.models.entryInStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoCues
import org.jetbrains.exposed.v1.core.eq
import uk.me.cormack.lighting7.models.entriesOf

/**
 * Record / Include / Update, with no HTTP in them.
 *
 * The three gestures have two callers now — the REST routes an operator's tablet drives, and the
 * AI tool surface — and they are the gestures where "nearly the same" is a data-loss bug: Record's
 * mode/source/mask/scope validation, Include's `lastIncludedTarget` bookkeeping and the Mode A/B
 * split in Update all decide *which rows get overwritten*. So the orchestration lives here once
 * and each surface only renders the result: `programmerRoutes.kt` into HTTP status codes and DTOs,
 * `AiTools` into a tool result. The pieces they compose ([collectProgrammerRecording],
 * [writeRecordingIntoCue], [includeCueIntoProgrammer], …) were already shared; only the sequencing
 * was not.
 */

// ── Record ──────────────────────────────────────────────────────────────────

internal sealed interface RecordCoreResult {
    data class Ok(
        val outcome: CueWriteOutcome,
        val details: CueDetails,
        val stackId: Int?,
        val republishedLive: Boolean,
        val skipped: List<RecordSkip>,
    ) : RecordCoreResult

    /** [notFound] separates "you asked for a cue that isn't there" (404) from a bad request (400). */
    data class Failure(val message: String, val notFound: Boolean = false) : RecordCoreResult

    /** The new cue's number was refused, or reads out of order under [CueNumberPlacement.ASK]. */
    data class NumberRefused(val refusal: EntryNumberRefusal) : RecordCoreResult
}

/**
 * What is wrong with a Record request's *shape*, before anything is read or written.
 *
 * Separate from [performProgrammerRecord] only so the REST route can run it at the precedence it
 * always had — ahead of `withCurrentProject`, so a malformed request reports itself rather than
 * the project mismatch. The core calls it too, which is what the AI surface relies on.
 */
internal fun recordShapeProblem(
    mode: RecordMode,
    cueStackId: Int?,
    cueId: Int?,
    sortOrder: Int? = null,
    afterEntryId: Int? = null,
): String? = when {
    mode != RecordMode.CREATE && cueId == null -> "${mode.name} requires cueId"
    mode != RecordMode.CREATE && afterEntryId != null -> "afterEntryId places a new cue; only CREATE takes it"
    sortOrder != null && afterEntryId != null -> "Name sortOrder or afterEntryId, not both"
    else -> null
}

/**
 * Record the programmer into a cue — creating one ([RecordMode.CREATE]) or writing into an
 * existing one.
 *
 * The programmer read and the target expansion happen before the transaction on purpose: both
 * touch the engine and the fixture patch, neither of which should be held under a DB lock.
 */
internal fun performProgrammerRecord(
    state: State,
    project: DaoProject,
    mode: RecordMode,
    source: RecordSource,
    cueType: CueType,
    cueStackId: Int?,
    cueId: Int?,
    mask: Set<AttributeFamily>?,
    includeFx: Boolean,
    name: String?,
    cueNumber: String?,
    sortOrder: Int?,
    /** A CREATE's place as the entry of [cueStackId] it goes directly after; never beside [sortOrder]. */
    afterEntryId: Int? = null,
    targets: List<CueTargetDto>?,
    /**
     * Record the programmer's held scenery too (scenery-programmer plan D7) — whatever the [mask],
     * [source] and [targets] say, since scenery is addressed by element and never by the selection.
     */
    scenery: Boolean = true,
    /** Record the programmer's held tempos into the cue's *Tempo on GO* too (fx-speed plan D10), likewise unmasked. */
    tempo: Boolean = true,
    /** Where a new cue's [cueNumber] reading out of order at [sortOrder] puts it. */
    placement: CueNumberPlacement = CueNumberPlacement.HERE,
): RecordCoreResult {
    recordShapeProblem(mode, cueStackId, cueId, sortOrder, afterEntryId)?.let { return RecordCoreResult.Failure(it) }
    // A marker is a labelled entry, not a cue (cue model plan D12): nothing can be recorded into
    // one, so a request for one is refused rather than making a cue of it.
    if (cueType == CueType.MARKER) {
        return RecordCoreResult.Failure("A marker is not a cue and records nothing — add one to the stack as a marker")
    }

    val scope = targets?.let { expandTargetsToFixtureKeys(state, it) }
    if (targets != null && scope!!.isEmpty()) {
        return RecordCoreResult.Failure("None of the requested targets resolve to a fixture")
    }

    // The stack as the recording reads it, just after: a layer pressed later is not in this Record.
    val recordedLayerIds = state.show.programmerStore.layers.mapTo(HashSet()) { it.layerId }
    val snapshot = ProgrammerSnapshot.of(state)
    val baseline = recordedBaseline(state, snapshot)
    val recording = collectProgrammerRecording(state, source, mask, includeFx, scope, snapshot)
    val held = if (scenery) heldSceneryOf(state, project.id.value) else emptyMap()
    val heldTempos = if (tempo) heldTemposOf(state, project.id.value) else emptyMap()

    data class Written(val outcome: CueWriteOutcome, val details: CueDetails, val entry: DaoCueStackEntry?)

    // A CREATE at a position shifts the entries after it, and a live cue's priority is its position.
    var priorities: StackEntryPositions = emptyMap()
    // A write into a cue keeps the entry it was included from, when it was (the indicator's number).
    val includedEntryId = state.show.programmerStore.lastIncludedTarget?.takeIf { it.cueId == cueId }?.entryId
    var refusal: EntryNumberRefusal? = null
    var badPlace: String? = null
    val (written, error) = transaction(state.database) {
        if (mode == RecordMode.CREATE) {
            // No stack makes a loose cue (cue model plan §3.5).
            val stack = cueStackId?.let { id ->
                val stack = DaoCueStack.findById(id) ?: return@transaction null to "Cue stack not found"
                if (stack.project.id != project.id) {
                    return@transaction null to "Cue stack belongs to a different project"
                }
                if (stack.type == CueStackType.SEPARATOR.name) {
                    return@transaction null to "Cannot record into a separator row"
                }
                stack
            }
            val position = if (afterEntryId == null) sortOrder else {
                val at = stack?.let { entriesOf(it).indexOfFirst { e -> e.id.value == afterEntryId } } ?: -1
                if (at < 0) {
                    badPlace = "Cue stack entry not found"
                    return@transaction null to badPlace
                }
                at + 1
            }
            // Before anything is written: a refusal is a normal return, which commits.
            val placed = stack?.let {
                when (val plan = planNewEntryNumber(it, cueNumber, position, placement)) {
                    is NewEntryNumberPlan.Refused -> { refusal = plan.refusal; return@transaction null to plan.refusal.message }
                    is NewEntryNumberPlan.Place -> plan
                }
            }
            val outcome = createCueFromRecording(
                project, stack, recording,
                name = name?.takeIf { it.isNotBlank() } ?: defaultRecordedCueName(project, stack),
                cueNumber = placed?.number,
                sortOrder = placed?.position ?: position,
                cueType = cueType,
                registry = state.show.fxRegistry,
            )
            if (stack != null) priorities = stackEntryPositions(stack)
            val cue = DaoCue.findById(outcome.cueId)!!
            // After the cue exists, so what it would track is read at its own place in the list.
            val withScenery = outcome.withScenery(writeHeldSceneryIntoCue(cue, held, mode))
                .copy(tempo = writeHeldTemposIntoCue(cue, heldTempos, mode))
            val entry = stack?.let { entryInStack(it.id.value, cue.id.value) }
            Written(withScenery, cue.toCueDetails(true, state.show.fixtures, references = state.show.paletteReferences), entry) to null
        } else {
            val cue = DaoCue.findById(cueId!!)
                ?: return@transaction null to "Cue not found"
            if (cue.project.id != project.id) {
                return@transaction null to "Cue belongs to a different project"
            }
            val outcome = writeRecordingIntoCue(state, cue, recording, mode, mask, scope)
                .withScenery(writeHeldSceneryIntoCue(cue, held, mode))
                .copy(tempo = writeHeldTemposIntoCue(cue, heldTempos, mode))
            val entry = includedEntryId?.let { DaoCueStackEntry.findById(it) }?.takeIf { it.cueId == cue.id.value }
            Written(outcome, cue.toCueDetails(true, state.show.fixtures, contextEntryId = entry?.id?.value, references = state.show.paletteReferences), entry) to null
        }
    }

    refusal?.let { return RecordCoreResult.NumberRefused(it) }
    badPlace?.let { return RecordCoreResult.Failure(it) }
    if (written == null) return RecordCoreResult.Failure(error ?: "Cue not found", notFound = true)

    val republished = republishCueIfLive(state, written.outcome.cueId)

    // Record-then-tweak-then-Update is the obvious next gesture, so point the include target at
    // what we just wrote — its layers first: each keyed to the cue row that now stands for it, one
    // row to one layer, so an Update after the Record retunes those rows rather than adding the
    // stack to the cue a second time.
    val rowOfLayer = transaction(state.database) {
        val rows = DaoCue.findById(written.outcome.cueId)?.layers?.filterNot { it.isTimed }.orEmpty()
        val taken = HashSet<Int>()
        state.show.programmerStore.layers.associate { layer ->
            val dto = layer.toCueLayerDto()
            val fits = rows.filter { it.id.value !in taken && it.isSameLayerAs(dto) }
            val row = fits.firstOrNull { it.id.value == layer.sourceCueLayerId } ?: fits.firstOrNull()
            row?.let { taken += it.id.value }
            layer.layerId to row?.id?.value
        }
    }
    state.show.programmerStore.rebaseLayers(recordedLayerIds) { rowOfLayer[it.layerId] }
    stampWrittenFxOrigins(state, written.outcome, recording)
    val bypassWarnings = if (mode == RecordMode.REMOVE) emptyList() else bypassedFxWarnings(
        writtenAdHocInstances(state, recording, written.outcome) +
            state.show.fxEngine.getActiveFx().filter { effect -> effect.programmerLayerId?.let { rowOfLayer[it] } != null },
    )
    val recordedInto = IncludedTarget.cue(written.outcome.cueId, written.entry?.id?.value)
    refreshSourceKeys(state, recordedInto)
    state.show.programmerStore.recordedValues = baseline
    state.show.programmerStore.lastIncludedTarget = recordedInto
    // And the scenery half of that pointer: what the cue now says is the baseline Update's dirty
    // count reads — all of the held scenery, unless this Record left it out or took it away.
    state.programmerScenery.rebaseline(
        project.id.value,
        written = scenery && mode != RecordMode.REMOVE && written.outcome.scenery.warnings.isEmpty(),
    )
    state.programmerTempo.rebaseline(project.id.value, written = tempo && mode != RecordMode.REMOVE)

    // A scenery row changes the stack list's `CueStackCueEntry.scenery`.
    val sceneryMoved = written.outcome.scenery.written + written.outcome.scenery.removed > 0
    if (mode == RecordMode.CREATE && cueStackId != null) {
        announceEntriesPlaced(state, cueStackId, priorities)
    } else {
        state.show.fixtures.cueListChanged()
        if (written.outcome.created || sceneryMoved) state.show.fixtures.cueStackListChanged()
    }

    return RecordCoreResult.Ok(
        outcome = written.outcome.copy(warnings = written.outcome.warnings + bypassWarnings),
        details = written.details,
        stackId = written.entry?.stackId,
        republishedLive = republished,
        skipped = recording.skipped,
    )
}

/**
 * Point each live FX [outcome] wrote at the child it became, as Include would have, so a later
 * Include sees it already runs and Update writes it back onto that child. An origin naming another
 * cue is replaced: the write made [outcome]'s cue the one the programmer edits.
 */
private fun stampWrittenFxOrigins(
    state: State,
    outcome: CueWriteOutcome,
    recording: ProgrammerRecording,
    stamps: (FxInstance) -> Boolean = { true },
) {
    var stamped = false
    for ((effectId, childUuid) in recording.adHocSourceIds.zip(outcome.fxChildren)) {
        if (effectId == null || childUuid == null) continue
        val effect = state.show.fxEngine.getFx(effectId)?.takeIf(stamps) ?: continue
        effect.programmerOrigin = ProgrammerFxOrigin(outcome.cueId, ProgrammerFxOrigin.Kind.AD_HOC, childUuid)
        // What was written is what a later edit is measured from, so the FX list's
        // `editedSinceInclude` moves and the source strip stops offering an Update for it.
        effect.originBaseline = effect.lookFxSettings()
        // And what Clear hands back to a cue that lent it: the child as now written.
        effect.adoptedFrom?.takeIf { it.cueId == outcome.cueId }?.let { from ->
            val uuid = runCatching { java.util.UUID.fromString(childUuid) }.getOrNull() ?: from.key.uuid
            effect.layerFxUuid = uuid
            effect.adoptedFrom = from.copy(
                key = from.key.copy(uuid = uuid),
                settings = effect.settingsSnapshot(state.show.fxEngine.speedMasters.master1Uuid()),
            )
        }
        stamped = true
    }
    if (stamped) state.show.fxEngine.republishFxStates()
}

/** The live instances [outcome] wrote as cue children, each the one [recording] captured it from. */
private fun writtenAdHocInstances(state: State, recording: ProgrammerRecording, outcome: CueWriteOutcome): List<FxInstance> =
    recording.adHocSourceIds.zip(outcome.fxChildren).mapNotNull { (effectId, childUuid) ->
        if (effectId == null || childUuid == null) null else state.show.fxEngine.getFx(effectId)
    }

/**
 * A warning for each bypassed FX among [written]: Bypass is the programmer's alone and never
 * stored, so the write recorded the FX running.
 */
internal fun bypassedFxWarnings(written: Collection<FxInstance>): List<String> =
    written.distinct().filter { it.dynamics.bypassed }.map {
        "${it.effect.name} on ${it.target.targetKey} recorded running: it was bypassed in the programmer"
    }

/** [this] with [scenery]'s write folded in, its warnings beside the lighting ones. */
private fun CueWriteOutcome.withScenery(scenery: SceneryRecordOutcome) =
    copy(scenery = scenery, warnings = warnings + scenery.warnings)

/** [this] with the cleared values' deletions, split rows and warnings folded in. */
private fun CueWriteOutcome.withRemoved(removal: ClearedOutcome) = copy(
    assignmentsWritten = assignmentsWritten + removal.written,
    assignmentsRemoved = assignmentsRemoved + removal.removed,
    warnings = warnings + removal.warnings,
)

internal fun defaultRecordedCueName(project: DaoProject, stack: DaoCueStack?): String =
    "Cue ${(stack?.let { entriesOf(it).size } ?: DaoCue.count(DaoCues.project eq project.id).toInt()) + 1}"

// ── Include ─────────────────────────────────────────────────────────────────

internal sealed interface IncludeCoreResult {
    /** [sceneryIncluded]: how many of the source's own scenery rows the overlay now holds (D8). */
    data class Cue(
        val cueData: CueApplyData,
        val outcome: IncludeOutcome,
        val sceneryIncluded: Int = 0,
        /** How many of the cue's *Tempo on GO* the programmer now holds (fx-speed plan D10). */
        val tempoIncluded: Int = 0,
    ) : IncludeCoreResult
    data class Look(
        val lookId: Int,
        val lookName: String,
        val outcome: LookIncludeOutcome,
        val sceneryIncluded: Int = 0,
    ) : IncludeCoreResult

    data class Failure(val message: String, val notFound: Boolean = false) : IncludeCoreResult
}

/** See [recordShapeProblem] — the same precedence-preserving split. */
internal fun includeShapeProblem(cueId: Int?, lookId: Int?): String? =
    "Include needs exactly one of cueId or lookId".takeIf { listOfNotNull(cueId, lookId).size != 1 }

/**
 * Stage a cue or a Look into the programmer as the edit buffer. Exactly one id may be given.
 *
 * The source's own scenery rows go into the programmer's scenery overlay beside its values, each
 * replacing what the overlay held on that element, with a cue row's clock kept for Update
 * (scenery-programmer plan D8). Never its tracked state, and never masked: the mask is an attribute
 * filter, and scenery is no attribute.
 */
internal fun performProgrammerInclude(
    state: State,
    project: DaoProject,
    cueId: Int?,
    lookId: Int?,
    mask: Set<AttributeFamily>?,
    fadeMs: Long,
    /** Run a Look's effects in the programmer band too, so Update can write them back. */
    includeFx: Boolean = true,
    /** The stack entry a cue is included from, for the indicator's number; must place [cueId]. */
    entryId: Int? = null,
): IncludeCoreResult {
    includeShapeProblem(cueId, lookId)?.let { return IncludeCoreResult.Failure(it) }

    if (lookId != null) {
        val look = transaction(state.database) {
            DaoLook.findById(lookId)
                ?.takeIf { it.project.id == project.id }
                ?.let { it.name to it.uuid }
        } ?: return IncludeCoreResult.Failure("Look not found in current project", notFound = true)
        val (lookName, lookUuid) = look
        val outcome = includeLookIntoProgrammer(state, lookId, lookUuid, mask, fadeMs, includeFx = includeFx)
        val rows = transaction(state.database) { DaoLook.findById(lookId)?.let(::lookSceneryForInclude).orEmpty() }
        val sceneryIncluded = state.programmerScenery.include(project.id.value, rows, fadeMs)
        // A Look Include always moves the include target, so the baseline moves with it.
        state.programmerScenery.includedBaseline(project.id.value, rows)
        state.programmerTempo.forgetBaseline(project.id.value)
        return IncludeCoreResult.Look(lookId, lookName, outcome, sceneryIncluded)
    }

    var refused: IncludeCoreResult.Failure? = null
    val (cueData, rows) = transaction(state.database) {
        val cue = DaoCue.findById(cueId!!)?.takeIf { it.project.id == project.id }
            ?: return@transaction null
        // The caller names the entry, if any (cue model plan P7); nothing picks one for a shared cue.
        val entry = entryId?.let { id ->
            DaoCueStackEntry.findById(id)?.takeIf { it.cueId == cue.id.value }
                ?: run {
                    refused = IncludeCoreResult.Failure("Entry $id does not place cue ${cue.id.value}")
                    return@transaction null
                }
        }
        buildCueApplyData(cue, entry) to (cueSceneryForInclude(cue) to cueTemposForInclude(cue))
    } ?: return refused ?: IncludeCoreResult.Failure("Cue not found in current project", notFound = true)
    val (sceneryRows, tempoRows) = rows

    val sceneryIncluded = state.programmerScenery.include(project.id.value, sceneryRows, fadeMs)
    // The cue's *Tempo on GO*, held (fx-speed plan D10): Update writes them back.
    val tempoIncluded = state.programmerTempo.include(project.id.value, tempoRows)
    val outcome = includeCueIntoProgrammer(state, cueData, mask, fadeMs, sceneryIncluded)

    // `layersInstalled` is load-bearing here, not decorative: a cue built entirely from layers
    // writes no INCLUDE slots and may spawn no effects, so without it the include target would
    // never be set and Update would silently fall through to the Mode B checklist — unable to
    // write the stack back to the cue the operator had just included. A cue that only moves scenery
    // is the same case again.
    // The diff baseline, taken *after* the install so it records what actually landed — timed
    // layers were dropped, so diffing against the cue's own list would report every one of them
    // as deleted on the next Update. Before the target moves, so no layer frame counts the new
    // target against the old source's stack.
    state.show.programmerStore.includedLayerSnapshot = state.show.programmerStore.layers
    if (outcome.entriesWritten > 0 || outcome.fxSpawned > 0 || outcome.layersInstalled > 0 || sceneryIncluded > 0 || tempoIncluded > 0) {
        val target = includedTargetFor(cueData, entryId)
        state.show.programmerStore.recordedValues = null
        refreshSourceKeys(state, target)
        state.show.programmerStore.lastIncludedTarget = target
        state.show.programmerStore.includedKeys = ProgrammerStore.IncludedKeys(target, outcome.staged)
        // The scenery baseline follows the target: an Include that staged nothing leaves both on
        // the source before it, or every held piece would read as changed against an empty one.
        state.programmerScenery.includedBaseline(project.id.value, sceneryRows)
        state.programmerTempo.includedBaseline(project.id.value, tempoRows)
    }

    return IncludeCoreResult.Cue(cueData, outcome, sceneryIncluded, tempoIncluded)
}

// ── Update ──────────────────────────────────────────────────────────────────

internal sealed interface UpdateCoreResult {
    data class Checklist(val checklist: ProgrammerUpdateChecklistDto) : UpdateCoreResult
    data class LookUpdated(
        val result: ProgrammerLookUpdateResult,
        val skipped: List<RecordSkip>,
        val warnings: List<String> = emptyList(),
    ) : UpdateCoreResult

    data class CuesUpdated(
        /** `A` (include target) or `B` (explicit targets). */
        val mode: String,
        val results: List<ProgrammerUpdateResult>,
        val skipped: List<RecordSkip>,
        val warnings: List<String>,
    ) : UpdateCoreResult

    /** Mode A's include target was deleted since Include; it has been cleared. */
    data class IncludeTargetGone(val message: String, val id: Int) : UpdateCoreResult

    data class Failure(val message: String) : UpdateCoreResult
}

/** See [recordShapeProblem] — the same precedence-preserving split. */
internal fun updateShapeProblem(targets: List<Int>?): String? =
    "targets was empty — omit it for the checklist, or name at least one cue"
        .takeIf { targets != null && targets.isEmpty() }

/**
 * Write the programmer back into what it came from.
 *
 * Mode A (no [targets]) writes only what changed since Include, into the include target — which
 * may be a Look. Mode B writes each named cue exactly the keys it was under. Anything else — an
 * explicit [preview], or nothing included and no targets — returns the checklist instead.
 */
internal fun performProgrammerUpdate(
    state: State,
    project: DaoProject,
    targets: List<Int>?,
    mask: Set<AttributeFamily>?,
    preview: Boolean,
    includeFx: Boolean,
): UpdateCoreResult {
    updateShapeProblem(targets)?.let { return UpdateCoreResult.Failure(it) }

    val includeTarget = state.show.programmerStore.lastIncludedTarget

    // Checklist: asked for explicitly, or the fallback when nothing was included.
    if (preview || (targets == null && includeTarget == null)) {
        return UpdateCoreResult.Checklist(buildUpdateChecklist(state, mask))
    }

    val modeLabel = if (targets != null) "B" else "A"

    // Mode A into a Look. Handled before the `cueId!!` below, which is null for a Look target.
    //
    // Mode B stays cue-only on purpose: its premise is "which cue am I sitting on top of",
    // answered from the Layer 4 winner map, and there is no equivalent to derive for a Look.
    if (modeLabel == "A" && includeTarget!!.kind == IncludedTarget.Kind.LOOK) {
        return updateIncludedLook(state, project, includeTarget, mask, includeFx)
    }

    val cueIds = targets ?: listOf(includeTarget!!.cueId!!)
    val includedEntryId = includeTarget?.entryId
    // Mode A writes the programmer's held scenery back into the cue it came from (D8). Mode B does
    // not, for the reason it leaves the layer stack alone below: scenery held over a cue the operator
    // never included says nothing about which of the named cues it belongs to.
    val held = if (modeLabel == "A") heldSceneryOf(state, project.id.value) else emptyMap()
    // And its held tempos into the cue's *Tempo on GO* (fx-speed plan D10), for the same reason Mode A only.
    val heldTempos = if (modeLabel == "A") heldTemposOf(state, project.id.value) else emptyMap()

    // Mode A writes only what changed since Include (which is what preserves references the
    // operator didn't touch); Mode B writes each cue exactly the keys it was under.
    //
    // **Mode A also diffs the layer stack; Mode B deliberately does not.** Mode B's premise is
    // "which cue am I sitting on top of", derived from the Layer 4 winner map — and that map
    // cannot attribute a key to a *layer of another cue*, only to the cue as a whole. Writing the
    // programmer's stack into a cue the operator never included would replace that cue's
    // composition with one built for a different cue.
    val allSkips = ArrayList<RecordSkip>()
    val plans = cueIds.associateWith { cueId ->
        if (modeLabel == "A") {
            val (changed, skips) = changedSinceInclude(state, mask)
            allSkips += skips
            changed
        } else {
            entriesUnderlyingCue(state, cueId, mask)
        }
    }

    // Mode A also deletes the rows whose values Include staged and the operator has since cleared.
    // Mode B names no source, so there is nothing a clear can be measured against.
    val cleared = if (modeLabel == "A") clearedSinceInclude(state, includeTarget!!, mask) else emptyList()

    val results = ArrayList<ProgrammerUpdateResult>(cueIds.size)
    val warnings = ArrayList<String>()

    // The cue rows the layers Update added were written as, so the stack can be keyed to them after.
    var addedLayerRows = emptyMap<Int, Int>()
    var writtenLayerIds = emptySet<Int>()
    val bypassedWritten = LinkedHashSet<FxInstance>()
    for (cueId in cueIds) {
        val entries = plans[cueId].orEmpty()
        val recording = recordingForUpdate(state, entries, includeFx)
        val retired = if (includeFx) splitIncludedChildren(state, cueId) else emptySet()

        val outcome = transaction(state.database) {
            val cue = DaoCue.findById(cueId)?.takeIf { it.project.id == project.id }
                ?: return@transaction null
            // The stack it reports is the included entry's, in Mode A; a checklist names no entry.
            val entry = includedEntryId?.takeIf { modeLabel == "A" }?.let { DaoCueStackEntry.findById(it) }
                ?.takeIf { it.cueId == cue.id.value }
            cue.adHocFx.filter { it.uuid.toString() in retired }.forEach { it.delete() }
            val written = writeRecordingIntoCue(state, cue, recording, RecordMode.MERGE, mask)
                .withScenery(writeHeldSceneryIntoCue(cue, held, RecordMode.MERGE))
                .copy(tempo = writeHeldTemposIntoCue(cue, heldTempos, RecordMode.MERGE))
                .withRemoved(removeClearedFromCue(cue, cleared, state.show.fixtures, state.show.paletteReferences))
            if (modeLabel == "A") {
                val stack = state.show.programmerStore.layers
                writtenLayerIds = stack.mapTo(HashSet()) { it.layerId }
                addedLayerRows = writeLayerStackIntoCue(cue, stack, state.show.programmerStore.includedLayerSnapshot).addedRows
            }
            Triple(written, cue.name, entry?.stackId)
        }

        if (outcome == null) {
            if (modeLabel == "A") {
                // The include target is stale — the cue was deleted or moved out of the project
                // since Include. Clear it so the indicator stops offering it.
                state.show.programmerStore.clearIncludeTargetForCue(cueId)
                return UpdateCoreResult.IncludeTargetGone(
                    "The cue that was included no longer exists in this project.",
                    cueId,
                )
            }
            warnings += "Cue $cueId not found in this project — skipped"
            continue
        }

        val (written, cueName, stackId) = outcome
        // Their child is gone, and each copy now matches the child it was written as.
        for (effect in state.show.fxEngine.getActiveFx()) {
            val origin = effect.programmerOrigin ?: continue
            if (origin.cueId == cueId && origin.childUuid in retired) effect.programmerOrigin = null
        }
        // Mode B makes no cue the one the programmer edits: into one cue it fills only an origin
        // naming no other cue, and into several it gives none, since an FX has one origin to give.
        if (modeLabel == "A") {
            stampWrittenFxOrigins(state, written, recording)
        } else if (cueIds.size == 1) {
            stampWrittenFxOrigins(state, written, recording) { effect ->
                effect.programmerOrigin.let { it == null || it.cueId == cueId }
            }
        }
        bypassedWritten += writtenAdHocInstances(state, recording, written)
        results += ProgrammerUpdateResult(
            cueId = cueId,
            cueStackId = stackId,
            cueName = cueName,
            assignmentsWritten = written.assignmentsWritten,
            fxWritten = written.fxWritten,
            layersWritten = written.layersWritten,
            republishedLive = republishCueIfLive(state, cueId),
            sceneryWritten = written.scenery.written,
            assignmentsRemoved = written.assignmentsRemoved,
            tempoWritten = written.tempo.written,
        )
        warnings += written.warnings
        if (modeLabel == "A" && written.scenery.warnings.isEmpty()) state.programmerScenery.rebaseline(project.id.value, written = true)
        if (modeLabel == "A") state.programmerTempo.rebaseline(project.id.value, written = true)
    }

    if (results.isNotEmpty() && modeLabel == "A") {
        bypassedWritten += state.show.fxEngine.getActiveFx().filter { it.programmerLayerId in writtenLayerIds }
    }
    warnings += bypassedFxWarnings(bypassedWritten)

    if (results.isNotEmpty()) {
        state.show.programmerStore.lastIncludedTarget?.takeIf { it.cueId in cueIds }?.let { refreshSourceKeys(state, it) }
    }
    if (results.isNotEmpty() && modeLabel == "A") {
        foldUpdateIntoRecorded(state, plans.values.flatten(), cleared)
        state.show.programmerStore.forgetIncludedKeys(cleared)
        state.show.programmerStore.rebaseIncludeTarget()
        // The cue now holds the stack, so a second Update must not add the same layer again.
        state.show.programmerStore.rebaseLayers(writtenLayerIds) { addedLayerRows[it.layerId] ?: it.sourceCueLayerId }
    }
    if (results.isNotEmpty()) state.show.fixtures.cueListChanged()
    // Scenery written back changes the stack list's `CueStackCueEntry.scenery`.
    if (results.any { it.sceneryWritten > 0 }) state.show.fixtures.cueStackListChanged()

    return UpdateCoreResult.CuesUpdated(modeLabel, results, allSkips, warnings)
}
