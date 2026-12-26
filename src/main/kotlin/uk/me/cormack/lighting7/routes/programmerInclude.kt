package uk.me.cormack.lighting7.routes

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fx.FxSpawner
import uk.me.cormack.lighting7.fx.ExtendedColour
import uk.me.cormack.lighting7.fx.FxEngine
import uk.me.cormack.lighting7.fx.ProgrammerWriter
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.IncludedTarget
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.ProgrammerFxOrigin
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.ProgrammerStore
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.fx.lookFxSettings
import uk.me.cormack.lighting7.fx.maskAllows
import uk.me.cormack.lighting7.fx.familyForAttribute
import uk.me.cormack.lighting7.fx.familyForFxAttribute
import uk.me.cormack.lighting7.fx.CueApplyData
import uk.me.cormack.lighting7.fx.buildCueAssignmentsForCue
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.LookFxSpec
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.layerTargets
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.show.referenceFixtureFor

private val logger = LoggerFactory.getLogger("uk.me.cormack.lighting7.routes.programmerInclude")

/** What an Include actually did, for the response and for "Select Heads on Include". */
data class IncludeOutcome(
    val entriesWritten: Int,
    val fixtureKeys: List<String>,
    val groupKeys: List<String>,
    val fxSpawned: Int,
    val fxAlreadyRunning: Int,
    val fxTimedSkipped: Int,
    /**
     * Layers installed into the programmer's stack.
     *
     * Reported because it is the **only** evidence that a cue made entirely of layers included
     * anything at all: such a cue writes no INCLUDE slots and may spawn no effects, so a caller
     * gating on `entriesWritten > 0 || fxSpawned > 0` would conclude nothing happened — and
     * therefore never set the include target, leaving Update unable to write the stack back.
     */
    val layersInstalled: Int,
    val skipped: List<RecordSkip>,
    val warnings: List<String>,
    /** The keys staged as `INCLUDE` slots, for [ProgrammerStore.includedKeys]. */
    val staged: Set<ProgrammerStore.IncludedKey> = emptySet(),
)

/**
 * The keys of [this] batch that landed as `INCLUDE` slots in [store]. The writer skips a write that
 * resolves to no channel (a `position` row on a fixed head), and a key Include never held must not
 * read as cleared.
 */
internal fun List<ProgrammerWriter.AttributeWrite>.stagedIn(store: ProgrammerStore): Set<ProgrammerStore.IncludedKey> =
    filter { store.valueFor(ProgrammerOwner.INCLUDE, it.fixture.targetKey, it.attribute) != null }
        .mapTo(LinkedHashSet()) { ProgrammerStore.IncludedKey(it.fixture.targetKey, it.attribute) }

/**
 * Pull a cue's contents into the programmer as `INCLUDE`-owned entries and programmer-band FX,
 * so the operator can edit the cue on stage and write it back with Update.
 *
 * The INCLUDE slot is load-bearing beyond just holding a value: because the store keeps a
 * per-owner slot stack, it survives underneath any later `WEB` write. Update reads it back to
 * tell "the operator changed this" from "this is just what I included" — see
 * `changedSinceInclude` in `programmerUpdate.kt`.
 */
internal fun includeCueIntoProgrammer(
    state: State,
    cueData: CueApplyData,
    mask: Set<AttributeFamily>?,
    fadeMs: Long,
    /**
     * Scenery rows the caller has already loaded into the programmer's scenery for this cue
     * (scenery-programmer plan D8) — a cue that only moves scenery has something to include.
     */
    sceneryIncluded: Int = 0,
): IncludeOutcome {
    val engine = state.show.fxEngine
    val fixtures = state.show.fixtures
    val skipped = ArrayList<RecordSkip>()
    val warnings = ArrayList<String>()

    // **Only the cue's own rows become INCLUDE slots.** Its layers become *programmer layers*
    // (below), which is the whole point of this rewrite: Include used to flatten a cue's
    // composition into literals, so the operator got the right output with none of the structure —
    // and Update then had nothing to write back but literals. Now the stack arrives intact,
    // reorderable, and Update can diff it.
    val cueOwnRows = buildCueAssignmentsForCue(fixtures, cueData, state.show.paletteReferences, state.show.cueStackManager.holds.ranks)

    // Still needed for the local rows: `buildCueAssignmentsForCue` deliberately emits both a
    // group-expanded member row and any direct fixture row for the same member, leaving the
    // resolver to drop the former at compose time. The programmer has no such pass. The layer half
    // needs nothing here — `cook` resolves its own specificity.
    val resolved = applySpecificityForInclude(cueOwnRows)

    // The builder fans group targets out to member rows and drops the group identity; recover
    // it so the entries can be recorded back as a group row rather than N fixture rows.
    val groupHints = includeGroupHints(state, cueData)

    val writes = ArrayList<ProgrammerWriter.AttributeWrite>(resolved.size)
    val fixtureKeys = LinkedHashSet<String>()
    for (row in resolved) {
        val fixture: GroupableFixture = try {
            fixtures.untypedGroupableFixture(row.targetKey)
        } catch (_: Exception) {
            skipped += RecordSkip(row.targetKey, row.attribute, reason = RecordSkipReason.MISSING_FIXTURE)
            continue
        }
        val group = familyForAttribute(fixture, row.attribute)
        if (!maskAllows(mask, group)) continue
        writes += ProgrammerWriter.AttributeWrite(
            fixture, row.attribute, row.value,
            sourceGroup = groupHints[row.targetKey to canonicalAttributeName(row.attribute)],
            // A reference row comes back as one (palette-references plan D16).
            reference = row.reference,
        )
        fixtureKeys += row.targetKey
    }

    // The live cue's effects are adopted before its values are written and stay on top of them
    // until dated after them below (D1), so no pass in between paints a value over its own effect.
    val fx = planIncludedFx(state, cueData, mask)
    val adopted = engine.adoptCueFxAsLocal(fx.adopting)

    val (timedLayersSkipped, layerOutcome) = try {
        // One batched write: one lock acquisition, one controller transaction, one provenance
        // emit. A large cue is hundreds of properties, and per-property publishing would make
        // Include visibly stutter the rig.
        if (writes.isNotEmpty()) {
            engine.programmer.writeAttributes(
                ProgrammerOwner.INCLUDE,
                writes,
                // Included content is recordable: Record TOUCHED and the Update checklist must
                // both see it. Whether the operator subsequently *changed* it is a separate
                // question, answered by the surviving INCLUDE slot rather than by this flag.
                touched = true,
                // A sticky editing owner, like WEB — absorb the sideband so a stale raw channel
                // value can't resurface when the include is later released.
                absorbSideband = true,
                fadeMs = fadeMs,
            )
        }

        // The cue's layers, as programmer layers. This spawns their effects too — the stack owns that
        // — so `planIncludedFx` above was left with only the cue's *ad-hoc* children.
        state.show.programmerLayerStack.installFromCue(cueData.layers, fadeMs)
            .also { engine.addFxBatch(fx.spawning) }
    } finally {
        engine.dateAdopted(adopted)
    }
    val layerGroupKeys = cueData.layers
        .flatMap { layerTargets(it.source, it.targets) }
        .mapNotNull { (it.target as? TargetRef.Group)?.key }
        .toSet()
    val fxSpawned = fx.spawning.size + adopted.size
    if (fxSpawned > 0) {
        logger.debug("include: brought {} programmer-band effect(s) in from cue {}", fxSpawned, cueData.cueId)
    }
    fixtureKeys += fx.coveredFixtureKeys

    val nothingIncluded = writes.isEmpty() &&
        fxSpawned == 0 && fx.alreadyRunning == 0 &&
        state.show.programmerStore.layers.isEmpty() && sceneryIncluded == 0
    if (nothingIncluded) {
        warnings += "Cue '${cueData.cueName}' has nothing to include" +
            if (mask != null) " under this mask" else ""
    }

    return IncludeOutcome(
        entriesWritten = writes.size,
        fixtureKeys = fixtureKeys.toList().sorted(),
        // A palette layer's group targets are *real* information rather than inferred, unlike the
        // member rows' recovered hints — the layer names the group directly.
        groupKeys = (groupHints.values.toSet() + fx.groupKeys + layerGroupKeys).toList().sorted(),
        fxSpawned = fxSpawned + layerOutcome.fxSpawned,
        fxAlreadyRunning = fx.alreadyRunning,
        fxTimedSkipped = fx.timedSkipped + timedLayersSkipped,
        layersInstalled = state.show.programmerStore.layers.size,
        skipped = skipped,
        warnings = warnings,
        staged = writes.stagedIn(state.show.programmerStore),
    )
}

/**
 * Collapse the builders' output the way the resolver would at compose time.
 *
 * `buildCueAssignmentsForCue` deliberately emits *both* a group-expanded member row and any
 * direct fixture row for the same member, leaving `CueAssignmentResolver.applySpecificity` to drop the
 * former when composing. The programmer has no such pass — writing the raw list would let list
 * order decide the winner — so Include applies the same rule up front: a direct fixture row
 * beats a group-expanded one, and among equals the last wins.
 */
private fun applySpecificityForInclude(
    rows: List<CueAssignmentResolver.Assignment>,
): List<CueAssignmentResolver.Assignment> {
    val winners = LinkedHashMap<Pair<String, String>, CueAssignmentResolver.Assignment>()
    for (row in rows) {
        val key = row.targetKey to canonicalAttributeName(row.attribute)
        val current = winners[key]
        if (current == null || current.targetIsGroup || !row.targetIsGroup) {
            winners[key] = row
        }
    }
    return winners.values.toList()
}

/** `(memberKey, canonicalAttribute) → groupKey` for the cue's group-shaped content. */
private fun includeGroupHints(
    state: State,
    cueData: CueApplyData,
): Map<Pair<String, String>, String> {
    val fixtures = state.show.fixtures
    val out = HashMap<Pair<String, String>, String>()

    for (row in cueData.attributeAssignments) {
        val target = row.target
        if (target !is TargetRef.Group) continue
        val members = try {
            fixtures.untypedGroup(target.key).fixtures
        } catch (_: Exception) {
            continue
        }
        val attribute = canonicalAttributeName(row.attribute)
        for (member in members) out.putIfAbsent(member.targetKey to attribute, target.key)
    }

    // The preset half of this function is gone. A preset applied to a group was group-shaped too,
    // and this had to *infer* which (member, property) pairs it covered by cross-producting the
    // preset's property names with the application's targets — an approximation that over-claimed
    // whenever a preset row didn't apply to every member. A layer carries its own target list, so
    // the group shape travels with it and `ProgrammerLayerStack` needs no hint at all.
    return out
}

private data class IncludedFxPlan(
    val spawning: List<FxInstance>,
    val adopting: List<FxEngine.CueFxAdoption>,
    val alreadyRunning: Int,
    val timedSkipped: Int,
    val coveredFixtureKeys: Set<String>,
    val groupKeys: Set<String>,
)

/**
 * Which of the cue's immediate FX children come into the programmer band, and how: spawned, or
 * adopted from the live cue. The caller adds and adopts them, around its write of the cue's values.
 *
 * Two rules earn their keep here:
 *
 * 1. **A live cue's own instances are adopted, not doubled** (hall-notes D15). Its instance is
 *    already producing exactly that output, so it becomes a Local FX in place, phase kept, and the
 *    cue gets it back on Clear ([uk.me.cormack.lighting7.fx.CueHolds.handBackAdopted]). A twin
 *    spawned beside it would compose on top and double the effect under any non-`OVERRIDE` blend.
 *    A child the programmer already runs by its origin — an earlier Include's, or the Record or
 *    Update that wrote it — is skipped.
 * 2. **`cueId`/`cueStackId` stay null** on spawned and adopted instances. Tagging them would let
 *    `removeCueFx` sweep the operator's programmer contents out from under them when
 *    the cue stops. `programmerOrigin` carries the provenance Update needs instead, and it is
 *    not something any cue-teardown path looks at.
 */
private fun planIncludedFx(
    state: State,
    cueData: CueApplyData,
    mask: Set<AttributeFamily>?,
): IncludedFxPlan {
    val engine = state.show.fxEngine
    // Instances are collected here and added in one `addFxBatch` by the caller: adding them one at
    // a time rebuilt the engine's sorted snapshots and re-broadcast the whole active-effect list
    // per effect (sweep item C7). The live-instance match reads the pre-loop `running` snapshot and
    // never the instances this loop makes, so deferring the adds changes nothing it decides.
    val spawning = mutableListOf<FxInstance>()
    // The live cue's own instances, which the programmer takes over in place (hall-notes D15).
    val adopting = mutableListOf<FxEngine.CueFxAdoption>()
    var alreadyRunning = 0
    val covered = LinkedHashSet<String>()
    val groupKeys = LinkedHashSet<String>()

    // Layers are counted by the caller, which knows which of them were timed.
    val timedSkipped = cueData.adHocFx.count { it.delayMs != null || it.intervalMs != null }

    val running = engine.getActiveFx().filter { it.cueId == cueData.cueId && !it.leaving }
    // The children an earlier Include already runs in the programmer, which a second one must not double.
    val included = engine.getActiveFx().filter { !it.leaving }.mapNotNullTo(HashSet()) { it.programmerOrigin }

    fun spawn(
        fxSpec: LookFxSpec,
        target: FxTargetsRef,
        origin: ProgrammerFxOrigin,
    ) {
        if (mask != null) {
            val attribute = fxSpec.attribute
            val reference = attribute?.let { state.show.fixtures.referenceFixtureFor(target, it) }
            val group = if (reference != null) {
                familyForFxAttribute(reference, attribute)
            } else null
            if (!maskAllows(mask, group)) return
        }

        // Matched on target + property + **effect registration**, and only against the cue's own
        // ad-hoc children — the only thing this function spawns.
        //
        // Never on `it.effect.name.replace(" ", "")`: that is a registration id only for
        // built-ins, whose display name is their id with spaces in it. A user-defined FX
        // definition sets `id` independently of `name`, so the comparison never matches and
        // Include spawns a second copy on top of the live one. [FxInstance.registrationId] is the
        // id itself, so the test holds for both.
        //
        // The two null clauses are what stop a *layer's* effect from standing in for a child it
        // merely resembles. The child's own live instance still matches it exactly — same target,
        // property and registration, and no layer provenance either — so it is the one adopted.
        //
        // `source == null` rather than `lookId == null`: a **template** layer owns effects since
        // fx-templates D5, and `lookId` is null for those, so the old test read a template layer's
        // effect as a loose child and let Include mask a genuine one behind it.
        val registrationId = state.show.fxRegistry.getRegistration(fxSpec.fxType)?.id
        if (origin.childUuid != null && origin in included) {
            alreadyRunning++
            return
        }
        val free = running.filter { it.source == null && it.cueLayerId == null && adopting.none { a -> a.instance === it } }
        // The child's own instance by its row's uuid first, so two children on one key each find theirs.
        val live = origin.childUuid?.let { uuid -> free.firstOrNull { it.layerFxUuid?.toString() == uuid } }
            ?: free.firstOrNull {
                it.target.targetKey == target.key &&
                    it.target.attribute == fxSpec.attribute &&
                    it.registrationId == registrationId
            }

        val fxTarget = try {
            FxSpawner.resolveTargetForCue(state, target, fxSpec)
        } catch (e: Exception) {
            logger.warn(
                "cue {}: included fx on '{}' — target unresolvable — skipping: {}",
                cueData.cueId, target.key, e.message,
            )
            null
        }
        // Built from the stored child either way: a live one is read for its settings only, so a
        // child edited since the GO shows as an edit on the adopted card rather than moving the stage.
        val instance = fxTarget?.let {
            FxSpawner.createFxInstanceOrNull(fxSpec, it, state, "cue ${cueData.cueId}: included fx on '${target.key}'")
        }

        if (live != null) {
            adopting += FxEngine.CueFxAdoption(live, origin, instance?.lookFxSettings() ?: live.lookFxSettings())
            target.items.filterIsInstance<TargetRef.Group>().mapTo(groupKeys) { it.key }
            covered += engine.fixtureKeysCoveredBy(live)
            return
        }
        instance ?: return
        uk.me.cormack.lighting7.routes.markProgrammerOwned(instance, true)
        instance.programmerOrigin = origin
        instance.originBaseline = instance.lookFxSettings()
        spawning += instance

        target.items.filterIsInstance<TargetRef.Group>().mapTo(groupKeys) { it.key }
        covered += engine.fixtureKeysCoveredBy(instance)
    }

    // A cue's *layer* effects are spawned by `ProgrammerLayerStack`, which owns their lifecycle —
    // retraction on remove, re-ranking on reorder. Only the cue's own ad-hoc children are left here.
    for (adHoc in cueData.adHocFx.filter { it.delayMs == null && it.intervalMs == null }) {
        spawn(
            adHoc.toFxSpec(), adHoc.target,
            ProgrammerFxOrigin(cueData.cueId, ProgrammerFxOrigin.Kind.AD_HOC, adHoc.uuid),
        )
    }

    return IncludedFxPlan(spawning, adopting, alreadyRunning, timedSkipped, covered, groupKeys)
}

/** Ad-hoc children and look effects share a shape; this is the adapter the hold registry's bring-on also uses. */
internal fun CueAdHocFxDto.toFxSpec() = LookFxSpec(
    fxType = fxType,
    family = family,
    attribute = attribute,
    cycle = cycle,
    blendMode = blendMode,
    order = order,
    phaseOffset = phaseOffset,
    elementMode = elementMode,
    elementFilter = elementFilter,
    timing = timing,
    parameters = parameters,
    // The timing travels with the child: Include runs it as the cue does, and Update writes back
    // what the operator changed (venue-visit plan S15 — the masters were dropped here before it).
    speedMasterUuid = speedMasterUuid,
    rateSpeedMasterUuid = rateSpeedMasterUuid,
    ownBpm = ownBpm,
    amount = amount,
    direction = direction,
    runs = runs,
    spread = spread,
    wings = wings,
    segments = segments,
    parts = parts,
    spreadUnit = spreadUnit,
    cycleUnit = cycleUnit,
    start = start,
)

/** The include target for [cueData], included from [entryId], for [uk.me.cormack.lighting7.fx.ProgrammerStore]. */
internal fun includedTargetFor(cueData: CueApplyData, entryId: Int?) =
    IncludedTarget.cue(cueData.cueId, entryId)
