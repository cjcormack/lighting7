package uk.me.cormack.lighting7.routes

import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.LayerStompSuppression
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.ProgrammerValue
import uk.me.cormack.lighting7.fx.buildCueApplyDataForCues
import uk.me.cormack.lighting7.fx.buildCombinedCueLayerCook
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoCueLayers
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.state.State
import java.util.UUID

private val logger = LoggerFactory.getLogger("lookRepublish")

/**
 * Upper bound on the stable-set re-scan in [republishForSourceEdit]. Two passes settle every
 * benign case (pass 1 does the work, pass 2 sees no new active cues and stops); the slack
 * exists only for cues registering mid-republish, and a bound keeps a pathological GO storm
 * from pinning the request.
 */
private const val MAX_ACTIVE_CUE_SCANS = 3

/** What a Look edit moved. Reported back so a route can tell the operator. */
internal data class LookRepublishOutcome(
    /** Programmer keys whose resolved value changed and were re-transmitted. */
    val programmerKeysRefreshed: Int,
    /** The cues whose Layer 4 rows were actually replaced — not merely attempted. */
    val cuesRepublished: List<Int>,
)

/**
 * Re-resolve and republish every live consumer of [lookUuid] after its contents changed.
 *
 * This is the touring feature: edit a Look once and every cue layering it moves, without re-firing
 * a single cue.
 *
 * **Order of operations matters and is not interchangeable:**
 *
 * 1. Invalidate the registry, before anything reads through it.
 * 2. Re-cook the programmer's layer stack — *without publishing yet*.
 * 3. Rebuild and replace the affected cues' rows via [uk.me.cormack.lighting7.fx.CueAssignmentLayer.replaceAssignments],
 *    one call per scan pass — normally exactly one.
 * 4. Publish the programmer keys, then emit provenance.
 *
 * Step 2 has to precede step 3 because [uk.me.cormack.lighting7.fx.FxEngine.publishCueLayerToControllers]
 * composes the programmer *over* the cue layer via `LayerResolver.fallbackFor`. With stale layer
 * slots still in the store, every key covered by both layers would transmit the old value and be
 * corrected a frame later — a visible flicker on exactly the fixtures the operator is editing.
 *
 * Before session 4 step 2 also re-resolved per-slot `ref:` values, and had to decide what to do
 * about a reference the edited Look no longer covered. The layer stack has no such case: a key the
 * cooked stack stops naming simply loses its layer slot and whatever is underneath shows through.
 */
internal fun republishForLookEdit(state: State, lookUuid: UUID): LookRepublishOutcome =
    republishForSourceEdit(
        state,
        lookUuid,
        kind = "look",
        invalidate = { state.show.lookRegistry.invalidate(lookUuid) },
        referencing = { activeCueIds -> cuesReferencingLook(state, lookUuid, activeCueIds) },
        allReferencing = { cuesReferencingLook(state, lookUuid, restrictTo = null) },
    )

/**
 * The *Delete anyway* counterpart: [lookUuid] is gone, and with it the cue layers that named it, so
 * every cue in [layeringCueIds] — the cues those layers belonged to, collected in the delete's own
 * transaction — composes differently now. Without this a live cue keeps transmitting the deleted
 * Look's values until it is re-fired. Its *rows* only, as for an edit: effects the cue spawned from
 * the Look at GO run on, and the cue is marked edited since GO, as an edit to a Look's effects
 * marks it.
 *
 * The same body as an edit, because it is the same event as far as a cue is concerned: its layer
 * stack changed under it. Only the referencing query differs — the FK it searches no longer exists,
 * so the delete hands over the set it already found. Call it *after* the programmer has released
 * its layers naming the Look, so step 2 finds nothing to recook and the programmer is already right
 * when the cue rows republish under it.
 */
internal fun republishForLookDelete(state: State, lookUuid: UUID, layeringCueIds: Set<Int>): LookRepublishOutcome =
    republishForSourceEdit(
        state,
        lookUuid,
        kind = "look",
        verb = "deleted",
        invalidate = { state.show.lookRegistry.invalidate(lookUuid) },
        referencing = { activeCueIds -> layeringCueIds intersect activeCueIds },
        allReferencing = { layeringCueIds },
    )

/**
 * The template counterpart, and the reason this body is shared rather than copied: retuning a
 * template has to move every cue layering it *and* the programmer's own stack, by exactly the same
 * four-step order, or the flicker step 2 exists to prevent comes back on one of the two paths.
 *
 * A palette is also a **value** (palette-references plan D5), so its edit moves three more things
 * in the same pass: the programmer's references to it, re-resolved in place; the live cues whose
 * own rows reference it; and every Look whose rows do, invalidated and recooked wherever it is
 * layered. `cuesRecomposed` names every cue any of these reaches.
 */
internal fun republishForPaletteEdit(state: State, paletteUuid: UUID): LookRepublishOutcome {
    val referencingLooks = transaction(state.database) {
        val project = state.projectManager.currentProject
        lookRowsReferencing(project.id, paletteUuid).map { it.look.uuid }.toSet()
    }
    fun referencing(restrictTo: Set<Int>?): Set<Int> =
        cuesReferencingPalette(state, paletteUuid, restrictTo) +
            cuesWithRowsReferencing(state, paletteUuid, restrictTo) +
            referencingLooks.flatMap { cuesReferencingLook(state, it, restrictTo) }
    return republishForSourceEdit(
        state,
        paletteUuid,
        kind = "palette",
        // One call, not the old invalidate-then-re-warm pair: `refresh` reads the new snapshot on
        // this thread and publishes it *with* the version bump. That bump is what a running effect
        // naming this palette watches (`TypedParams`, keyed on `PaletteRegistry.versionFor`), so
        // any gap between the two lets the first re-resolve of a `pal:` parameter happen on the
        // 50 Hz tick loop and open a transaction there — the one thing `prewarmPaletteColours`
        // exists to keep off that thread.
        invalidate = {
            state.show.paletteRegistry.refresh(paletteUuid)
            referencingLooks.forEach(state.show.lookRegistry::invalidate)
        },
        alsoRecook = referencingLooks,
        programmerReferences = { reresolveProgrammerReferences(state, paletteUuid) },
        referencing = { activeCueIds -> referencing(activeCueIds) },
        allReferencing = { referencing(null) },
    )
}

/**
 * Re-resolve the programmer's references to [paletteUuid] on their heads (D5), keeping each owner's
 * slot and its place; answers the keys whose value moved.
 */
internal fun reresolveProgrammerReferences(state: State, paletteUuid: UUID): Set<CueAssignmentResolver.Key> {
    val fixtures = state.show.fixtures
    val references = state.show.paletteReferences
    return state.show.programmerStore.reresolveReferences(paletteUuid) { fixtureKey, attribute, current ->
        val head = runCatching { fixtures.untypedGroupableFixture(fixtureKey) }.getOrNull()
            ?: return@reresolveReferences current
        val resolved = references.resolve(head, attribute, paletteUuid)
        val fineReferenced = PaletteReferences.fineReferenced(head, paletteUuid) {
            (state.show.programmerStore.get(fixtureKey, it)?.value as? ProgrammerValue.Reference)?.paletteUuid
        }
        current.copy(resolved = resolved.landed(fineReferenced) ?: current.resolved, unresolved = resolved.unresolved)
    }
}

private fun republishForSourceEdit(
    state: State,
    sourceUuid: UUID,
    kind: String,
    /** What happened to the record, for the log line: an edit, or a forced delete. */
    verb: String = "edited",
    invalidate: () -> Unit,
    referencing: (Set<Int>) -> Set<Int>,
    allReferencing: () -> Set<Int>,
    /** Other sources whose programmer layers recook with this one: the Looks referencing a palette. */
    alsoRecook: Set<UUID> = emptySet(),
    /** Re-resolve the programmer's references to the record, answering the keys that moved. */
    programmerReferences: () -> Set<CueAssignmentResolver.Key> = { emptySet() },
): LookRepublishOutcome {
    val engine = state.show.fxEngine

    // 1. Drop the cached snapshot first, so every read below sees the new contents.
    invalidate()

    // 2. Re-cook the programmer's layer stack, if any of its layers name this record. Before
    //    step 3, and that order is load-bearing: `publishCueLayerToControllers` composes the
    //    programmer *over* the cue layer, so stale layer slots would transmit the old value and be
    //    corrected a frame later — a visible flicker on the very fixtures being edited.
    val layerKeys = (listOf(sourceUuid) + alsoRecook).flatMapTo(HashSet()) {
        state.show.programmerLayerStack.recookIfReferences(it)
    } + programmerReferences()
    // The pads holding it come on again from the record as it now stands, each in its place.
    state.show.padHolds.recookIfReferences(setOf(sourceUuid) + alsoRecook)

    // 3. Rebuild the live cues that depend on this record, then one republish per scan pass.
    //    The scan loops until the active set is stable: a cue fired concurrently with this edit
    //    can cook pre-edit content *before* step 1's invalidate yet register its assignments
    //    *after* a single scan — neither republished here nor cooked fresh, leaving the pre-edit
    //    Look on stage until re-fired. Re-scanning catches such a cue once it registers. (A fire
    //    that outlives every pass can still slip through; closing that fully needs fire-vs-
    //    republish serialisation, which no path has today.)
    val republished = LinkedHashSet<Int>()
    val scanned = HashSet<Int>()
    var pass = 0
    while (pass++ < MAX_ACTIVE_CUE_SCANS) {
        val newlyActive = engine.cueLayer.activeCueIds() - scanned
        if (newlyActive.isEmpty()) break
        scanned += newlyActive
        val referencingCues = referencing(newlyActive)
        if (referencingCues.isEmpty()) continue
        val rebuilt = LinkedHashMap<Int, List<CueAssignmentResolver.Assignment>>()
        val rebuiltStomp = LinkedHashMap<Int, LayerStompSuppression>()
        // One transaction and one query per relation for the whole set. Per cue it was a
        // transaction each, plus a Look/template lookup per layer inside it — an edit touching a
        // dozen live cues took dozens of round-trips against a size-1 pool while the operator
        // waited on the save.
        val applyDataByCue = transaction(state.database) { buildCueApplyDataForCues(referencingCues) }
        for (cueId in referencingCues) {
            val applyData = applyDataByCue[cueId]
            if (applyData == null) {
                // The cue's row vanished between the referencing query and the rebuild. Nothing
                // to republish for it, but never silently: its live Layer 4 rows (if any) are
                // the delete path's to tear down, and this log is the only trace if they leak.
                logger.warn(
                    "{} {} republish: cue {} disappeared before its rows could be rebuilt; skipped",
                    kind, sourceUuid, cueId,
                )
                continue
            }
            val cooked = buildCombinedCueLayerCook(state, cueId, applyData)
            rebuilt[cueId] = cooked.values.rows
            // Carried per cue, and *always* — including when it is empty. An edit that deleted the
            // rows a stomping layer used to assert must shrink its suppression set too, and
            // `replaceAssignments` reads an absent entry as "this cook found no stomper".
            rebuiltStomp[cueId] = cooked.values.stompSuppression
            // Its effects are not republished: an edit that moved them leaves it edited since GO.
            state.show.cueStackManager.holds.markIfLayerFxMoved(cueId, cooked.effects)
        }
        if (rebuilt.isNotEmpty()) republished += engine.cueLayer.replaceAssignments(rebuilt, rebuiltStomp)
    }

    // 4. Now the programmer's own keys, then tell the clients to re-read. republishKeys
    //    emits provenance itself, but only when it has keys — so cover the empty case here rather
    //    than emitting twice when it doesn't. (the provenance emit coalesces, so a double call is
    //    harmless in a running engine; being exact keeps the intent readable.)
    val programmerKeys = layerKeys
    if (programmerKeys.isEmpty()) {
        engine.provenance.emitUpdate()
    } else {
        engine.programmer.republishKeys(programmerKeys)
    }

    // 5. Tell every *other* client which cues now compose differently, so an expanded cue grid
    //    re-reads. Deliberately broader than `republished`, and named apart from it for that
    //    reason: `republished` (the outcome field, and the REST responses' `cuesRepublished`) is
    //    what moved on stage — the live cues whose Layer 4 rows were replaced — while
    //    `GET /cues/{id}/cooked` composes on read, so a dark cue layering this record went stale
    //    from the same edit and needs the same re-read. One indexed-FK query at save cadence, and
    //    the frame is keyed, so a client refreshes those cues rather than dropping every cue cache
    //    — which is exactly why `lookListChanged` refuses to be fired here.
    val affected = allReferencing()
    if (affected.isNotEmpty()) state.show.fixtures.cuesRecomposed(affected.toList())

    // A held cue with no Layer 4 rows — one layering only an effect palette, say — is in no scan
    // above, and its effects are as stale as any other's.
    markRowlessCues(state, affected - scanned)

    logger.info(
        "{} {} {}: {} programmer layer key(s) refreshed, {} of {} active cue(s) republished, " +
            "{} cue(s) announced stale",
        kind, sourceUuid, verb, programmerKeys.size, republished.size, scanned.size, affected.size,
    )
    return LookRepublishOutcome(
        programmerKeysRefreshed = programmerKeys.size,
        cuesRepublished = republished.toList(),
    )
}

/** Mark each of [cueIds] a hold has whose layer effects the edit moved ([uk.me.cormack.lighting7.fx.CueHolds.markIfLayerFxMoved]). */
private fun markRowlessCues(state: State, cueIds: Set<Int>) {
    val holds = state.show.cueStackManager.holds
    val held = cueIds.filter(holds::isHeld)
    if (held.isEmpty()) return
    val applyDataByCue = transaction(state.database) { buildCueApplyDataForCues(held) }
    for ((cueId, applyData) in applyDataByCue) {
        holds.markIfLayerFxMoved(cueId, buildCombinedCueLayerCook(state, cueId, applyData).effects)
    }
}

/**
 * Which cues depend on [lookUuid] — now only ever through a layer.
 *
 * A plain **indexed FK query**, which is the structural win of the merge: a layer references its
 * Look through a real column, where the palette era could only scan opaque `value` text for an
 * exact string match. That second scan retired with the `ref:` grammar in session 4.
 *
 * [restrictTo] narrows the answer to a candidate set — the republish loop passes the live cue ids,
 * because rebuilding rows is only meaningful for a cue that has some. Pass `null` for every cue
 * layering the Look, live or dark, which is what the staleness broadcast needs.
 */
internal fun cuesReferencingLook(
    state: State,
    lookUuid: UUID,
    restrictTo: Set<Int>?,
): Set<Int> = cuesLayering(state, restrictTo) {
    DaoLook.find { DaoLooks.uuid eq lookUuid }.firstOrNull()?.let { DaoCueLayers.look eq it.id }
}

/**
 * Which cues depend on [paletteUuid]. The same indexed-FK query as [cuesReferencingLook], on the
 * other column, and [restrictTo] means the same thing there.
 */
internal fun cuesReferencingPalette(
    state: State,
    paletteUuid: UUID,
    restrictTo: Set<Int>?,
): Set<Int> = cuesLayering(state, restrictTo) {
    DaoPalette.find { DaoPalettes.uuid eq paletteUuid }.firstOrNull()
        ?.let { DaoCueLayers.palette eq it.id }
}

/** Which cues hold an own row referencing [paletteUuid] (D4's indexed column), [restrictTo] as above. */
internal fun cuesWithRowsReferencing(state: State, paletteUuid: UUID, restrictTo: Set<Int>?): Set<Int> {
    if (restrictTo != null && restrictTo.isEmpty()) return emptySet()
    return transaction(state.database) {
        cueRowsReferencing(state.projectManager.currentProject.id, paletteUuid)
            .map { it.cue.id.value }
            .filterTo(HashSet()) { restrictTo == null || it in restrictTo }
    }
}

/**
 * The shared body of the two queries above: the same scan with the same [restrictTo] semantics,
 * differing only in which FK column names the edited record. Shared for the reason
 * [republishForPaletteEdit] gives for sharing its own body — the restriction logic has two callers
 * on two paths, and a change that lands on one and misses the other makes Look and template
 * republish disagree silently.
 *
 * [fkMatch] runs inside the transaction and returns null when the record has gone, which is the one
 * case that short-circuits to nothing.
 */
private fun cuesLayering(
    state: State,
    restrictTo: Set<Int>?,
    fkMatch: () -> Op<Boolean>?,
): Set<Int> {
    // Distinct from `restrictTo == null`: an empty candidate set means "nothing to look for" and
    // would generate an `IN ()`, where null means "no restriction at all".
    if (restrictTo != null && restrictTo.isEmpty()) return emptySet()
    return transaction(state.database) {
        val match = fkMatch() ?: return@transaction emptySet()
        DaoCueLayer.find {
            if (restrictTo == null) match else (DaoCueLayers.cue inList restrictTo.toList()) and match
        }.map { it.cue.id.value }.toSet()
    }
}
