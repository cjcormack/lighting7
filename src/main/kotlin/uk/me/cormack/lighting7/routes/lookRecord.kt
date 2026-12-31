package uk.me.cormack.lighting7.routes

import uk.me.cormack.lighting7.models.storedTiming
import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fx.FxEngine
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.ProgrammerStore
import uk.me.cormack.lighting7.fx.IncludedTarget
import uk.me.cormack.lighting7.fx.LookFxSettings
import uk.me.cormack.lighting7.fx.lookFxSettings
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.TargetCoverage
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.fx.maskAllows
import uk.me.cormack.lighting7.fx.familyForAttribute
import uk.me.cormack.lighting7.fx.parseFamilies
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookFxEntity
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.membersTaking
import uk.me.cormack.lighting7.show.referenceFixtureFor
import uk.me.cormack.lighting7.state.ProgrammerScenery
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.state.lookSceneryOf
import java.util.UUID

private val logger = LoggerFactory.getLogger("lookRecord")

/**
 * Recording the programmer into a **Look**, and Update writing back into one.
 *
 * This replaces the palette pair (`handleProgrammerRecordPalette` / `updateIncludedPalette`), whose
 * destination — `DaoPalette` / `DaoPaletteEntry` — no consumer resolves through any more. The
 * mode/source machinery is unchanged and deliberately so: CREATE / MERGE / REMOVE /
 * UPDATE_EXISTING × TOUCHED / ALL / STAGE_SNAPSHOT is a good vocabulary that cost real thought.
 * Only where the rows land changed.
 *
 * ## The mask stops being implicit
 *
 * A palette's *type was* its mask — `PaletteType` is a `typealias` of [AttributeFamily], so a
 * COLOUR palette recorded colour and nothing else with no argument to get wrong. **A Look has no
 * type**: its families are derived from whatever rows it holds, so one Look can legitimately span
 * colour and position. The mask therefore becomes an explicit request field, and null means "record
 * every family" rather than being impossible to express.
 *
 * ## Which rows a destructive mode may delete
 *
 * The palette and cue write paths disagreed about `CREATE` / `UPDATE_EXISTING`, and the difference
 * was never a decision: `writeRecordingIntoPalette` replaced a palette's contents **outright**,
 * while `writeRecordingIntoCue` deletes only rows inside the recording's mask and target scope.
 *
 * A Look takes the **cue** rule, because the palette rule is unsafe once the mask is explicit. Under
 * replace-outright, "re-record this Look's colour for the front bar" — a mask of COLOUR and a scope
 * of one group — would delete every position row in the Look and every colour row for heads outside
 * the selection, none of which the operator named. [rowInScope]'s "wholly inside" reading is the
 * same predicate Record already uses in the other direction, so a partly-selected group row is
 * preserved rather than half-overwritten.
 */
internal data class LookRecordOutcome(
    val lookId: Int,
    val lookUuid: UUID,
    val written: Int,
    val removed: Int,
    /** How many of the rows written came out group-shaped. */
    val groupRows: Int = 0,
)

/**
 * Apply a collapsed recording to a Look's rows.
 *
 * - CREATE / UPDATE_EXISTING replace the rows **within the recording's remit** ([inRemit]), then
 *   insert the recorded ones. See the class doc for why that is not replace-outright.
 * - MERGE upserts the recorded rows and leaves everything else alone — the console re-record.
 * - REMOVE deletes the rows the recording names, values ignored.
 *
 * A palette reference the programmer holds is recorded as the reference (palette-references plan
 * D16, `RecordEntry.storedValue`). `validateLookRows` still rejects a `ref:`-shaped value at the write boundary as
 * an inlined shape check, because that rejection *is* the non-recursion guarantee `FU-LOOK-NESTED`
 * depends on.
 *
 * A collapsed row keyed by a **cell** — its `targetKey` is an element key, which is how the
 * programmer holds one — is written as an element row: `targetKey` the parent, `elementKey` the
 * cell (`DaoLookRows.elementKey`, the shape the sync export and the editor already carry).
 * [elementParents] is that resolution, `elementKey → parentKey`, computed by the caller against
 * the patch **before** the transaction so this stays a pure write; a key absent from it is a
 * whole-fixture row. Rows are matched on all of `(targetType, targetKey, elementKey, property)`,
 * so a cell's row and its parent's are two rows, as they are two targets.
 *
 * Must be called inside a transaction.
 */
internal fun writeRecordingIntoLook(
    look: DaoLook,
    collapsed: CollapsedAssignments,
    mode: RecordMode,
    fixtures: Fixtures,
    inRemit: (DaoLookRow) -> Boolean,
    elementParents: Map<String, String> = emptyMap(),
): LookRecordOutcome {
    var written = 0
    var removed = 0

    /** The stored shape of a collapsed row: its parent and cell when it names a cell. */
    fun shape(row: CueAttributeAssignmentDto): Pair<String, String?> {
        // Fixture rows only, the same guard [elementParentsOf] applies: a group whose name happened
        // to equal an element key elsewhere in the recording must not be rewritten as a cell.
        if (row.targetType != TargetRef.Fixture.TYPE) return row.targetKey to null
        val parent = elementParents[row.targetKey] ?: return row.targetKey to null
        return parent to row.targetKey
    }

    val existing = look.rowsInOrder()
    val existingByKey = existing.associateBy { it.rowKey }

    /** The recorded rows as they sit beside [beside], the stored rows this write does not replace. */
    fun fitted(beside: List<DaoLookRow>): List<CueAttributeAssignmentDto> = fitMixedGroupRows(
        collapsed.rows,
        beside.filter { it.elementKey == null }
            .mapNotNull { stored -> stored.target?.let { (it to canonicalAttributeName(stored.attribute)) to stored.value } }
            .toMap(),
        fixtures,
    )

    /** Everything a recorded row sets but its key, whether written over a stored row or inserted. */
    fun DaoLookRow.take(row: CueAttributeAssignmentDto, sortOrder: Int) {
        attribute = canonicalAttributeName(row.attribute)
        value = row.value
        fadeDuration = null
        this.sortOrder = sortOrder
    }

    fun insert(row: CueAttributeAssignmentDto, sortOrder: Int) {
        val (parentKey, cellKey) = shape(row)
        DaoLookRow.new {
            this.look = look
            targetType = row.targetType
            targetKey = parentKey
            elementKey = cellKey
            take(row, sortOrder)
        }
    }

    fun keyOf(row: CueAttributeAssignmentDto): LookRowKey {
        val (parentKey, cellKey) = shape(row)
        return lookRowKey(row.targetType, parentKey, cellKey, row.attribute)
    }

    val rows: List<CueAttributeAssignmentDto>
    when (mode) {
        RecordMode.CREATE, RecordMode.UPDATE_EXISTING -> {
            // An in-remit row recorded again is written over, keeping its uuid.
            val (remit, kept) = existing.partition(inRemit)
            rows = fitted(kept)
            val pairing = pairByKey(remit, rows, { it.rowKey }, ::keyOf)
            pairing.unmatched.forEach { it.delete() }
            removed = remit.size
            var nextSort = kept.maxOfOrNull { it.sortOrder }?.plus(1) ?: 0
            for ((row, stored) in pairing.pairs) {
                if (stored == null) insert(row, nextSort++) else stored.take(row, nextSort++)
                written++
            }
        }

        RecordMode.MERGE -> {
            rows = fitted(existing)
            var nextSort = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1
            for (row in rows) {
                val hit = existingByKey[keyOf(row)]
                if (hit != null) {
                    hit.value = row.value
                } else {
                    insert(row, nextSort++)
                }
                written++
            }
        }

        RecordMode.REMOVE -> {
            rows = fitted(existing)
            for (row in rows) {
                existingByKey[keyOf(row)]?.let {
                    it.delete()
                    removed++
                }
            }
        }
    }

    return LookRecordOutcome(
        look.id.value, look.uuid, written, removed,
        groupRows = rows.count { it.targetType == TargetRef.Group.TYPE },
    )
}

/**
 * `elementKey → parentKey` for every collapsed row whose target key resolves to a **cell**, against
 * the live patch. Read by [writeRecordingIntoLook], which must not touch the patch itself.
 */
internal fun elementParentsOf(fixtures: Fixtures, collapsed: CollapsedAssignments): Map<String, String> {
    val out = HashMap<String, String>()
    for (row in collapsed.rows) {
        if (row.targetType != TargetRef.Fixture.TYPE || row.targetKey in out) continue
        val element = runCatching { fixtures.untypedGroupableFixture(row.targetKey) }.getOrNull()
            as? FixtureElement<*> ?: continue
        out[row.targetKey] = element.parentFixture.key
    }
    return out
}

/**
 * Delete [cleared] from [look]'s rows, splitting a group row as [planClearedRemoval] says. A cell
 * row is named by its cell's key. Must run inside a transaction.
 */
internal fun removeClearedFromLook(
    look: DaoLook,
    cleared: Collection<uk.me.cormack.lighting7.fx.ProgrammerStore.IncludedKey>,
    fixtures: Fixtures,
    references: uk.me.cormack.lighting7.fx.PaletteReferences? = null,
): ClearedOutcome {
    if (cleared.isEmpty()) return ClearedOutcome()
    val rows = look.rowsInOrder()
    val plan = planClearedRemoval(
        rows.map {
            StoredValueRow(
                it, it.targetType, it.elementKey ?: it.targetKey, it.attribute,
                referenceLanding(fixtures, references, it.attribute, it.value),
                rowTakes(fixtures, it.attribute, it.value),
            )
        },
        cleared,
        groupMembersIn(fixtures),
    )
    var nextSort = (rows.maxOfOrNull { it.sortOrder } ?: -1) + 1
    for ((group, member) in plan.split) {
        DaoLookRow.new {
            this.look = look
            targetType = TargetRef.Fixture.TYPE
            targetKey = member
            elementKey = null
            attribute = group.attribute
            value = group.value
            fadeDuration = group.fadeDuration
            sortOrder = nextSort++
        }
    }
    plan.delete.forEach { it.delete() }
    return ClearedOutcome(plan.delete.size, plan.split.size, plan.unmatched.map(::unmatchedClearWarning))
}

/**
 * Is a stored Look row inside the remit of a recording made with [mask] and [scope]?
 *
 * Null on either axis means unrestricted. A row whose target or property no longer resolves answers
 * **false** — "leave alone" — matching [familyForRow]'s documented reading for the destructive
 * `UPDATE_EXISTING` pass: a row we cannot classify is a row we must not delete.
 *
 * An **element row** is in scope when the scope covers its cell — the cell itself, or its parent,
 * by [TargetCoverage.covers] — and its mask group is read off the element's own properties.
 *
 * A row with **no target** is never in remit. Session 3 made a Look row always bound — the deferred
 * half became [uk.me.cormack.lighting7.models.DaoPalettes] — so this arm only ever sees a row left
 * behind by an older database, and "leave alone" is the one safe thing to do with a row this code
 * can no longer classify. It used to be classifiable, against the Look's `editorFixtureType`, and
 * that column is gone.
 */
internal fun lookRowInRemit(
    fixtures: Fixtures,
    mask: Set<AttributeFamily>?,
    scope: Set<String>?,
): (DaoLookRow) -> Boolean {
    val coverage = TargetCoverage { fixtures }
    val scopeTargets = scope?.mapTo(HashSet()) { CueTargetDto(TargetRef.Fixture.TYPE, it) }
    return { row ->
        val target = row.target
        val elementKey = row.elementKey
        if (target == null) {
            false
        } else if (elementKey != null) {
            val inScope = scopeTargets == null ||
                coverage.covers(scopeTargets, CueTargetDto(TargetRef.Fixture.TYPE, elementKey))
            val element = runCatching { fixtures.untypedGroupableFixture(elementKey) }.getOrNull()
            inScope && element != null && maskAllows(mask, familyForAttribute(element, row.attribute))
        } else if (!rowInScope(fixtures, target, row.attribute, row.value, scope)) {
            false
        } else {
            val fixture = fixtures.referenceFixtureFor(target, row.attribute)
            fixture != null && maskAllows(mask, familyForAttribute(fixture, row.attribute))
        }
    }
}

// ─── POST /programmer/record-look ───────────────────────────────────────

@Resource("/record-look")
internal class ProgrammerRecordLookResource

@Serializable
internal data class ProgrammerRecordLookRequest(
    val projectId: String,
    /** [RecordMode] name. CREATE makes a new Look; the rest need [lookId]. */
    val mode: String = "CREATE",
    val lookId: Int? = null,
    val name: String? = null,
    val notes: String? = null,
    /** [RecordSource] name. Defaults to TOUCHED — what the operator actually edited. */
    val source: String = "TOUCHED",
    /**
     * [AttributeFamily] names to record. Null or empty records every family.
     *
     * Explicit because a Look has no type to imply it — see the file's class doc.
     */
    val mask: List<String>? = null,
    /**
     * The operator's selection. Groups are expanded server-side.
     *
     * Strongly recommended: a Look recorded from the whole programmer captures every head the
     * programmer happens to hold, which is almost never what "Warm Amber" is meant to mean.
     */
    val targets: List<CueTargetDto>? = null,
    /**
     * Running programmer-band effects to fold into the Look, by [FxInstance.id].
     *
     * **Explicit ids rather than an `includeFx` flag**, unlike `POST /programmer/record`. An
     * effect is a thing an operator ticks: "the colour chase belongs in this look, the tilt sine
     * was just me looking at it" is a per-effect judgement, and a boolean cannot express it.
     *
     * A ticked effect is **moved**, not copied — it leaves the programmer band, because a layer
     * applying this Look runs it and two copies would beat against each other. Under [asLayer] the
     * new layer takes the instance over, phase kept; without it, the effect stops here and runs
     * wherever the Look is next pressed or GO'd. An effect left out keeps running exactly as it was: leaving one out
     * of a Look is not the same as stopping it.
     *
     * Timing does not travel. `DaoLookFx` has no delay/interval columns by design — timing
     * belongs to the layer applying the Look, so it is per-use rather than baked in.
     */
    val fxIds: List<Long> = emptyList(),
    /**
     * Record the programmer's held scenery too (scenery-programmer plan D7, D10): every held state,
     * since a Look asserts rather than tracks — so a Look recorded with only the moon held is a
     * scenery Look, a busk pad that flies it. Not governed by [mask] or [targets].
     */
    val scenery: Boolean = true,
    /**
     * Point the include target at the Look written, as a Record into a cue does. [asLayer] implies
     * false: the new Look is then a layer of whatever is loaded, and Update must still write that
     * layer into the loaded cue.
     */
    val retarget: Boolean = true,
    /**
     * Use the new Look here as a layer, in this one call: it goes on top of the programmer's layer
     * stack, the values it took leave Local (every owner's slot on each key its rows name, a group
     * row's members, a cell row's cell), the ticked [fxIds] run on as the layer's with their phase
     * kept, and the held scenery it took passes to it. Nothing on stage moves — except that a
     * taken-over effect now applies under every Local FX, which [ProgrammerRecordLookResponse.warnings]
     * names where it was over one on the same attribute — and nothing in the programmer changes when
     * the write fails. CREATE only; implies [retarget] false. Include's bookkeeping follows the keys:
     * an included cue's own rows for them are what Update replaces with the layer, and an included
     * Look's are left alone, since a Look cannot hold a layer.
     */
    val asLayer: Boolean = false,
)

@Serializable
internal data class ProgrammerRecordLookResponse(
    val look: LookDetails,
    val created: Boolean,
    val rowsWritten: Int,
    val rowsRemoved: Int,
    val groupRowsEmitted: Int,
    val skipped: List<ProgrammerSkipDto>,
    /** Programmer-band effects folded into the Look, and so removed from the band. */
    val fxWritten: Int = 0,
    /** Set when the Look was already live: what the re-resolve moved. */
    val programmerKeysRefreshed: Int = 0,
    val cuesRepublished: List<Int> = emptyList(),
    /** Scenery rows written into the Look. */
    val sceneryWritten: Int = 0,
    /** Scenery rows deleted from the Look (REMOVE). */
    val sceneryRemoved: Int = 0,
    /** The programmer layer the Look went on as, under `asLayer`. */
    val layerId: Int? = null,
    /** Programmer keys released from Local to that layer. */
    val keysReleased: Int = 0,
    /** Taken-over effects that now apply under a Local FX they were over. */
    val warnings: List<String> = emptyList(),
    /** Which cues the write changed and which kept their own; null for a new Look. */
    val impact: LookImpactDto? = null,
)

/**
 * Record the programmer into a Look — the gesture that creates a **bound** Look, which nothing
 * could do while the only record destination was the retired palette tables.
 *
 * Writing contents ends with [republishForLookEdit], so re-recording a Look that cues already layer
 * moves them immediately. That is the same path a Look edit takes, and it is what makes re-record
 * the natural editing gesture rather than a separate concept.
 */
internal suspend fun RoutingContext.handleProgrammerRecordLook(state: State) {
    if (refusedRecordInVenue(state)) return
    val request = call.receive<ProgrammerRecordLookRequest>()
    val mode = parseEnumOrNull<RecordMode>(request.mode) ?: return call.respond(
        HttpStatusCode.BadRequest, ErrorResponse("Unknown record mode '${request.mode}'"),
    )
    val source = parseEnumOrNull<RecordSource>(request.source) ?: return call.respond(
        HttpStatusCode.BadRequest, ErrorResponse("Unknown record source '${request.source}'"),
    )
    val mask = try {
        parseFamilies(request.mask)
    } catch (e: IllegalArgumentException) {
        return call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Bad mask"))
    }
    recordLookShapeProblem(mode, request.name, request.lookId, request.asLayer)?.let {
        return call.respond(HttpStatusCode.BadRequest, ErrorResponse(it))
    }

    withCurrentProject(state, request.projectId, { p ->
        "Cannot record into project '${p.name}' — only the current project can be modified"
    }) { project ->
        val result = performProgrammerRecordLook(
            state, project,
            mode = mode,
            source = source,
            lookId = request.lookId,
            name = request.name,
            notes = request.notes,
            mask = mask,
            targets = request.targets,
            fxIds = request.fxIds,
            scenery = request.scenery,
            retarget = request.retarget,
            asLayer = request.asLayer,
        )
        when (result) {
            is RecordLookCoreResult.Failure -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(result.message))
            is RecordLookCoreResult.Ok -> call.respond(result.response)
        }
    }
}

internal sealed interface RecordLookCoreResult {
    data class Ok(val response: ProgrammerRecordLookResponse) : RecordLookCoreResult
    data class Failure(val message: String) : RecordLookCoreResult
}

/** What is wrong with a record-look request's shape, before anything is read or written. */
internal fun recordLookShapeProblem(mode: RecordMode, name: String?, lookId: Int?, asLayer: Boolean = false): String? = when {
    mode == RecordMode.CREATE && name.isNullOrBlank() -> "CREATE requires a name"
    mode != RecordMode.CREATE && asLayer -> "asLayer makes a new Look a layer, so it needs mode CREATE, not ${mode.name}"
    mode != RecordMode.CREATE && lookId == null -> "${mode.name} requires lookId"
    else -> null
}

/**
 * Record the programmer into a Look — creating one ([RecordMode.CREATE]) or writing into
 * [lookId]. The REST route and the `record_look` tool both come through here, as Record into a cue
 * comes through [performProgrammerRecord].
 */
internal fun performProgrammerRecordLook(
    state: State,
    project: DaoProject,
    mode: RecordMode,
    source: RecordSource,
    lookId: Int?,
    name: String?,
    notes: String?,
    mask: Set<AttributeFamily>?,
    targets: List<CueTargetDto>?,
    fxIds: List<Long>,
    scenery: Boolean,
    retarget: Boolean = true,
    asLayer: Boolean = false,
): RecordLookCoreResult {
    recordLookShapeProblem(mode, name, lookId, asLayer)?.let { return RecordLookCoreResult.Failure(it) }

    val resolved = transaction(state.database) { resolveLookTarget(project, mode, name, lookId) }
    resolved.second?.let { return RecordLookCoreResult.Failure(it) }
    val existing = resolved.first

    val recording = lookRecording(state, project, mode, source, mask, targets, fxIds, scenery)
        ?: return RecordLookCoreResult.Failure(NO_RECORD_TARGETS)
    val baseline = if (retarget && !asLayer) recordedBaseline(state, recording.snapshot) else null
    val collapsed = recording.collapsed
    val bandFx = recording.bandFx
    val probe = existing?.let { LookImpactProbe(state, it.uuid) }

    val (outcome, sceneryOutcome, fxRows) = transaction(state.database) {
        val look = existing ?: DaoLook.new {
            this.project = project
            this.name = name!!.trim()
            this.notes = notes?.trim()?.takeIf { it.isNotEmpty() }
        }
        recording.writeTo(look)
    }

    val bypassWarnings = if (mode == RecordMode.REMOVE) emptyList() else bypassedFxWarnings(bandFx)

    // Only once the rows are committed: removing them after a failed write would stop an effect
    // the operator still has. A layer applying this Look runs them from now on — the one `asLayer`
    // adds takes these very instances over; without it, only a layer already applying the Look does.
    val layered = if (asLayer) {
        takeAsLayer(state, project.id.value, outcome, collapsed, bandFx.associateBy { fxRows.getValue(it.id) }, name!!.trim())
    } else {
        for (effect in bandFx) state.show.fxEngine.removeFx(effect.id)
        null
    }

    // Re-resolve and republish: a re-record of a layered Look must move its consumers, exactly
    // as an edit does. A new Look has none but the layer `asLayer` just cooked.
    val republish = if (existing == null) LookRepublishOutcome(0, emptyList()) else republishForLookEdit(state, outcome.lookUuid)
    state.show.fixtures.lookListChanged()
    val impact = probe?.let { p -> currentContents(state, outcome.lookUuid)?.let(p::against) }

    // As a Record into a cue does: what was just written is what Update writes back to.
    if (baseline != null) {
        val recordedInto = IncludedTarget.look(outcome.lookId, outcome.lookUuid)
        refreshSourceKeys(state, recordedInto)
        state.show.programmerStore.recordedValues = baseline
        state.show.programmerStore.lastIncludedTarget = recordedInto
        state.programmerScenery.rebaseline(
            project.id.value,
            written = scenery && mode != RecordMode.REMOVE && sceneryOutcome.warnings.isEmpty(),
        )
        state.programmerTempo.forgetBaseline(project.id.value)
    }

    val details = transaction(state.database) {
        DaoLook.findById(outcome.lookId)!!.toDetailsDto(state)
    }
    logger.info(
        "record-look {} '{}': {} written, {} removed, {} group row(s), {} effect(s)",
        mode, details.name, outcome.written, outcome.removed, outcome.groupRows,
        bandFx.size,
    )
    return RecordLookCoreResult.Ok(
        ProgrammerRecordLookResponse(
            look = details,
            created = existing == null,
            rowsWritten = outcome.written,
            rowsRemoved = outcome.removed,
            groupRowsEmitted = outcome.groupRows,
            skipped = recording.skips.map { it.toDto() },
            fxWritten = bandFx.size,
            programmerKeysRefreshed = republish.programmerKeysRefreshed,
            cuesRepublished = republish.cuesRepublished,
            sceneryWritten = sceneryOutcome.written,
            sceneryRemoved = sceneryOutcome.removed,
            layerId = layered?.layerId,
            keysReleased = layered?.keysReleased ?: 0,
            warnings = bypassWarnings + layered?.warnings.orEmpty(),
            impact = impact,
        )
    )
}

private const val NO_RECORD_TARGETS = "None of the requested targets resolve to a fixture"

/** One Record's reading of the programmer, ready to write into a Look. */
private class LookRecording(
    private val state: State,
    private val mode: RecordMode,
    val snapshot: ProgrammerSnapshot,
    val collapsed: CollapsedAssignments,
    val skips: List<RecordSkip>,
    val bandFx: List<FxInstance>,
    private val held: Map<UUID, ProgrammerScenery.Held>,
    private val inRemit: (DaoLookRow) -> Boolean,
) {
    private val elementParents = elementParentsOf(state.show.fixtures, collapsed)

    /** Must be called inside a transaction. */
    fun writeTo(look: DaoLook): Triple<LookRecordOutcome, SceneryRecordOutcome, Map<Long, UUID>> {
        val written = writeRecordingIntoLook(look, collapsed, mode, state.show.fixtures, inRemit, elementParents)
        val fxRows = writeLookFx(look, bandFx, mode)
        return Triple(written, writeHeldSceneryIntoLook(look, held, mode), fxRows)
    }
}

/** Read the programmer for a Record into a Look, or null when none of [targets] is a fixture. */
private fun lookRecording(
    state: State,
    project: DaoProject,
    mode: RecordMode,
    source: RecordSource,
    mask: Set<AttributeFamily>?,
    targets: List<CueTargetDto>?,
    fxIds: List<Long>,
    scenery: Boolean,
): LookRecording? {
    val scope = targets?.let { expandTargetsToFixtureKeys(state, it) }
    if (scope != null && scope.isEmpty()) return null
    val snapshot = ProgrammerSnapshot.of(state)
    val (entries, skips) = collectProgrammerEntries(state, source, mask, targets = scope, snapshot = snapshot)
    return LookRecording(
        state, mode, snapshot,
        collapsed = collapseRecordingToAssignments(entries, state.show.fixtures),
        skips = skips,
        // By id rather than re-derived, so a chase that started between the operator ticking the
        // others and pressing Record cannot be swept in.
        bandFx = programmerBandFxById(state, fxIds),
        held = if (scenery) heldSceneryOf(state, project.id.value) else emptyMap(),
        inRemit = lookRowInRemit(state.show.fixtures, mask, scope),
    )
}

// ─── POST /programmer/record-look/impact ────────────────────────────────

@Resource("/record-look/impact")
internal class ProgrammerRecordLookImpactResource

/** The `record-look` body for a stored Look, answered with what recording it would do to its cues. */
internal suspend fun RoutingContext.handleProgrammerRecordLookImpact(state: State) {
    val request = call.receive<ProgrammerRecordLookRequest>()
    val mode = parseEnumOrNull<RecordMode>(request.mode)
        ?: return call.respond(HttpStatusCode.BadRequest, ErrorResponse("Unknown record mode '${request.mode}'"))
    val source = parseEnumOrNull<RecordSource>(request.source)
        ?: return call.respond(HttpStatusCode.BadRequest, ErrorResponse("Unknown record source '${request.source}'"))
    val lookId = request.lookId
    if (mode == RecordMode.CREATE || lookId == null) {
        return call.respond(HttpStatusCode.BadRequest, ErrorResponse("Only a Record into a stored look has cues to count"))
    }
    val mask = try {
        parseFamilies(request.mask)
    } catch (e: IllegalArgumentException) {
        return call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Bad mask"))
    }
    withCurrentProject(state, request.projectId) { project ->
        val recording = lookRecording(state, project, mode, source, mask, request.targets, request.fxIds, request.scenery)
            ?: return@withCurrentProject call.respond(HttpStatusCode.BadRequest, ErrorResponse(NO_RECORD_TARGETS))
        val impact = previewLookImpact(state, project, lookId) { recording.writeTo(it) }
        if (impact == null) call.respond(HttpStatusCode.NotFound, ErrorResponse(LOOK_NOT_FOUND)) else call.respond(impact)
    }
}

/** What [takeAsLayer] did. */
private data class TakenAsLayer(val layerId: Int, val keysReleased: Int, val warnings: List<String>)

/**
 * `asLayer`'s half after the write: the new Look on top of the programmer's layer stack, taking over
 * [adopt]'s running effects, then every key its rows name released from Local and the held scenery
 * it took handed over — in that order, so each key shows the layer's value, which is the one it was
 * showing, the moment Local lets it go. A group row names the members it lands on, as the cook expands it.
 */
private fun takeAsLayer(
    state: State,
    projectId: Int,
    outcome: LookRecordOutcome,
    collapsed: CollapsedAssignments,
    adopt: Map<UUID, FxInstance>,
    name: String,
): TakenAsLayer {
    val warnings = fxOverLocalFx(state, adopt.values)
    val (layer, _) = state.show.programmerLayerStack.add(
        LayerSource.look(outcome.lookId, outcome.lookUuid, name),
        adopt = adopt,
    )
    val fixtures = state.show.fixtures
    val keys = collapsed.rows.flatMap { row ->
        val heads = when (row.targetType) {
            TargetRef.Group.TYPE ->
                if (!PaletteReferences.isReference(row.value)) fixtures.membersTaking(row.targetKey, row.attribute)
                else runCatching { fixtures.untypedGroup(row.targetKey).fixtures.filterIsInstance<Fixture>() }.getOrDefault(emptyList())
            else -> listOfNotNull(runCatching { fixtures.untypedGroupableFixture(row.targetKey) }.getOrNull())
        }
        heads.map { it to canonicalAttributeName(row.attribute) }
    }.distinct()
    releaseToLayer(state, keys)
    val scenery = lookSceneryOf(state.database, listOf(outcome.lookId))[outcome.lookId].orEmpty()
    if (scenery.isNotEmpty()) state.programmerScenery.handToLayer(projectId, scenery)
    return TakenAsLayer(layer.layerId, keys.size, warnings)
}

/**
 * Release [keys] from Local to the layer now holding the same values, and move Include's baseline as
 * the include target needs: an included Look keeps its rows for them, since Update would otherwise
 * read them as cleared, and an included cue's rows for them — staged or not — are Update's to delete.
 */
internal fun releaseToLayer(state: State, keys: List<Pair<GroupableFixture, String>>) {
    ProgrammerHandler.releaseLocal(state, keys, withSideband = true)
    val store = state.show.programmerStore
    val target = store.lastIncludedTarget ?: return
    val taken = keys.map { (head, attribute) -> ProgrammerStore.IncludedKey(head.targetKey, attribute) }
    if (target.lookId != null) {
        store.forgetIncludedKeys(taken)
    } else {
        val current = store.includedKeys?.takeIf { it.target.sameSource(target) }
        store.includedKeys = ProgrammerStore.IncludedKeys(
            current?.target ?: target,
            current?.keys.orEmpty() + taken.filter(store::sourceHolds),
        )
    }
}

/**
 * Each of [taking] that applies over a Local FX it is not taking, on the same attribute of a shared
 * head, said in words: as a layer's it will apply under that one. Read before the layer takes them.
 */
private fun fxOverLocalFx(state: State, taking: Collection<FxInstance>): List<String> {
    val engine = state.show.fxEngine
    val taken = taking.mapTo(HashSet()) { it.id }
    val staying = engine.getActiveFx().filter { it.isLocalFx && it.id !in taken }
    return taking.mapNotNull { effect ->
        val heads = engine.fixtureKeysCoveredBy(effect).toSet()
        val attribute = canonicalAttributeName(effect.target.attribute)
        val under = staying.firstOrNull { other ->
            canonicalAttributeName(other.target.attribute) == attribute &&
                compareValuesBy(effect, other, { it.priority }, { it.composeOrder }, { it.id }) > 0 &&
                engine.fixtureKeysCoveredBy(other).any { it in heads }
        } ?: return@mapNotNull null
        "${effect.effect.name} on $attribute now applies under ${under.effect.name}, which stays in your FX: a layer's FX applies under every one of yours"
    }
}

/**
 * The programmer-band effects the operator ticked, in [FxEngine.inStoredApplyOrder] whatever order
 * they were asked for in.
 *
 * Filtered to the **programmer band** rather than trusting the ids outright: a client holding a
 * stale effect list could otherwise name a cue's effect and quietly tear it out of a running cue.
 * An id that no longer resolves is dropped silently — the effect has already stopped, which is the
 * outcome the operator was heading for anyway.
 *
 * Effects owned by a Look *layer* are skipped too. They belong to that Look already; recording
 * them into a second one would duplicate a running instance rather than move it, and the operator
 * never authored them here.
 */
internal fun programmerBandFxById(state: State, ids: List<Long>): List<FxInstance> {
    if (ids.isEmpty()) return emptyList()
    val byId = state.show.fxEngine.getActiveFx().associateBy { it.id }
    return state.show.fxEngine.inStoredApplyOrder(
        ids.mapNotNull { id ->
            val effect = byId[id] ?: return@mapNotNull null
            if (!FxEngine.isProgrammerFxPriority(effect.priority)) return@mapNotNull null
            if (effect.programmerLayerId != null || effect.leaving) return@mapNotNull null
            effect
        },
    )
}

/**
 * Write running effects into a Look as [DaoLookFxEntity] rows.
 *
 * Mirrors `fxInstancesToCueChildren`, which does the same job for a cue's ad-hoc children — the
 * field-by-field shape is the same because [LookFxDto] was unified with `CueAdHocFxDto`
 * for exactly this reason. Two differences, both deliberate:
 *
 * - **the tempo travels**: `speedMasterUuid` / `rateSpeedMasterUuid` are carried, so a look
 *   recorded off master 2 still follows master 2 wherever it is applied;
 * - **the timing does not**: there is nowhere to put it. Delay, interval and random window live on
 *   the layer, so a busked "fire after 3s" becomes the layer's delay rather than the Look's.
 *
 * A group-targeted instance stays group-targeted, and one over a selection keeps its selection.
 * That keeps the Look reusable in the way the operator built it: a chase over "SL Wash" is about
 * the group, not about four heads that happened to be in it.
 *
 * The effects are written bottom first in the order given, which [programmerBandFxById] makes
 * their stored apply order, so a press spawns them in the order they applied (FX editor plan §3.5).
 *
 * Answers each effect's row uuid by [FxInstance.id], which is how a layer applying the Look takes
 * over the running instances (`adopt` on [uk.me.cormack.lighting7.fx.ProgrammerLayerStack.add]).
 */
internal fun writeLookFx(look: DaoLook, effects: List<FxInstance>, mode: RecordMode): Map<Long, UUID> {
    fun targetTypeOf(effect: FxInstance) = effect.target.targetRef.discriminator

    fun DaoLookFxEntity.take(effect: FxInstance, sortOrder: Int) {
        family = recordedFxFamily(effect)
        attribute = effect.target.attribute
        takeSettings(effect.lookFxSettings())
        this.sortOrder = sortOrder
    }

    // CREATE and UPDATE_EXISTING replace the Look's contents, so their effects go with the rows —
    // otherwise a re-record would accumulate a second copy of every chase. MERGE adds. A stored
    // effect recorded again is written over, keeping its uuid.
    val replace = mode == RecordMode.CREATE || mode == RecordMode.UPDATE_EXISTING
    val pairing = pairByKey(
        if (replace) look.fxInOrder() else emptyList(), effects,
        { it.fxKey },
        { lookFxKey(targetTypeOf(it), it.target.targetKey, it.target.attribute, it.lookFxSettings().fxType) },
    )
    pairing.unmatched.forEach { it.delete() }
    if (effects.isEmpty()) return emptyMap()
    var nextSort = if (replace) 0 else (look.effects.maxOfOrNull { it.sortOrder } ?: -1) + 1
    val rows = HashMap<Long, UUID>()
    for ((effect, stored) in pairing.pairs) {
        val sortOrder = nextSort++
        val row = if (stored != null) {
            stored.apply { take(effect, sortOrder) }
        } else {
            DaoLookFxEntity.new {
                this.look = look
                targetType = targetTypeOf(effect)
                targetKey = effect.target.targetKey
                take(effect, sortOrder)
            }
        }
        rows[effect.id] = row.uuid
    }
    return rows
}

/** [settings] onto this row — everything but where the effect runs and its place in the Look. */
private fun DaoLookFxEntity.takeSettings(settings: LookFxSettings) {
    fxType = settings.fxType
    cycle = settings.cycle
    blendMode = settings.blendMode
    order = settings.order
    phaseOffset = settings.phaseOffset
    elementMode = settings.elementMode
    elementFilter = settings.elementFilter
    timing = storedTiming(settings.timing)
    parameters = settings.parameters
    speedMasterUuid = settings.speedMasterUuid
    rateSpeedMasterUuid = settings.rateSpeedMasterUuid
    ownBpm = settings.ownBpm
    amount = settings.amount
    direction = settings.direction
    runs = settings.runs
    this.spread = settings.spread
    this.wings = settings.wings
    this.segments = settings.segments
    this.parts = settings.parts
    this.spreadUnit = settings.spreadUnit
    this.cycleUnit = settings.cycleUnit
    this.start = settings.start
}

/**
 * [edited]'s changes from [baseline] onto this row, and nothing else: a field the operator did not
 * move keeps what the row says. That matters beyond tidiness — an included instance reports some
 * fields by where it runs (element mode only on a group effect, an element filter or step timing
 * only where it differs from the default), so an effect stored on a fixture with an element mode
 * reads `elementMode = null` on both sides; copying the whole settings would null the stored mode on
 * a parameter-only edit. Parameters merge the same way, key by key — unless the effect's type
 * changed, when they are the new type's.
 */
private fun DaoLookFxEntity.takeChanges(baseline: LookFxSettings, edited: LookFxSettings) {
    if (edited.fxType != baseline.fxType) {
        fxType = edited.fxType
        parameters = edited.parameters
    } else if (edited.parameters != baseline.parameters) {
        parameters = parameters + edited.parameters.filter { (key, value) -> baseline.parameters[key] != value }
    }
    // A cycle is read in its unit (beat-timing plan D8), so the two are written together.
    if (edited.cycle != baseline.cycle || edited.cycleUnit != baseline.cycleUnit) {
        cycle = edited.cycle
        cycleUnit = edited.cycleUnit
    }
    if (edited.blendMode != baseline.blendMode) blendMode = edited.blendMode
    if (edited.order != baseline.order) order = edited.order
    if (edited.phaseOffset != baseline.phaseOffset) phaseOffset = edited.phaseOffset
    if (edited.elementMode != baseline.elementMode) elementMode = edited.elementMode
    if (edited.elementFilter != baseline.elementFilter) elementFilter = edited.elementFilter
    if (edited.timing != baseline.timing) timing = storedTiming(edited.timing)
    if (edited.amount != baseline.amount) amount = edited.amount
    if (edited.direction != baseline.direction) direction = edited.direction
    if (edited.runs != baseline.runs) runs = edited.runs
    if (edited.spread != baseline.spread) spread = edited.spread
    if (edited.wings != baseline.wings) wings = edited.wings
    if (edited.segments != baseline.segments) segments = edited.segments
    if (edited.parts != baseline.parts) parts = edited.parts
    if (edited.spreadUnit != baseline.spreadUnit) spreadUnit = edited.spreadUnit
    if (edited.start != baseline.start) start = edited.start
    // The clock is one choice (fx-speed plan D3) — Own tempo or a master — so it is written whole when
    // any part of it moved: an edit onto Own tempo nulls the masters beside it, and one onto a master
    // clears the Own tempo. A cycle is read on its clock, so a new one writes the running clock with it:
    // a row whose Own tempo the instance does not run (a wall-clock one, spawned on Natural) is then
    // stored as it runs.
    val timingMoved = edited.ownBpm != baseline.ownBpm || (edited.cycle != baseline.cycle && ownBpm != edited.ownBpm) ||
        edited.speedMasterUuid != baseline.speedMasterUuid ||
        edited.rateSpeedMasterUuid != baseline.rateSpeedMasterUuid
    if (timingMoved) {
        speedMasterUuid = edited.speedMasterUuid
        rateSpeedMasterUuid = edited.rateSpeedMasterUuid
        ownBpm = edited.ownBpm
    }
}

/**
 * Write back the Look effects Include ran in the programmer that the operator has changed since —
 * Update's effect half, the same "only what changed" rule its value half keeps, against the
 * settings each instance was spawned with ([uk.me.cormack.lighting7.fx.IncludedLookFx.baseline]),
 * and field by field ([takeChanges]).
 *
 * The edit lands **on the effect it came from**, which keeps its target: what was edited is how it
 * runs, not where. One effect can have several instances — Include again after changing an included
 * effect's type spawns a second — so where more than one was changed the first is taken. An effect
 * the operator stopped is left in the Look (Update deletes no effect — that is Record's Replace or
 * REMOVE), and so is one whose row went since the Include.
 *
 * Must be called inside a transaction.
 */
internal fun writeIncludedFxBack(look: DaoLook, instances: List<FxInstance>): Int {
    if (instances.isEmpty()) return 0
    val inOrder = look.fxInOrder()
    val stored = inOrder.associateBy { it.id.value }
    val changedRows = HashSet<DaoLookFxEntity>()
    for ((lookFxId, realising) in instances.groupBy { it.includedLookFx!!.lookFxId }) {
        val row = stored[lookFxId] ?: continue
        val changed = realising.firstNotNullOfOrNull { instance ->
            val baseline = instance.includedLookFx!!.baseline
            instance.lookFxSettings().takeIf { it != baseline }?.let { baseline to it }
        } ?: continue
        row.takeChanges(changed.first, changed.second)
        changedRows += row
    }
    // The included effects keep the order they run in now (`instances` is in stored apply order),
    // among the places they hold.
    val realised = instances.mapNotNull { stored[it.includedLookFx!!.lookFxId] }
    val moved = renumberInApplyOrder(inOrder, realised, DaoLookFxEntity::sortOrder)
    return changedRows.size + moved.count { it !in changedRows && it in realised }
}

/**
 * Which Look a record targets: (existing, error). CREATE resolves to (null, null) after checking the
 * name is free — `DaoLooks` carries a `uniqueIndex(project, name)`, so a clash is a 400 rather than
 * a constraint violation surfacing as a 500.
 *
 * Must be called inside a transaction.
 */
private fun resolveLookTarget(
    project: DaoProject,
    mode: RecordMode,
    requestedName: String?,
    lookId: Int?,
): Pair<DaoLook?, String?> {
    if (mode == RecordMode.CREATE) {
        val name = requestedName!!.trim()
        val clash = DaoLook.find {
            (DaoLooks.project eq project.id) and (DaoLooks.name eq name)
        }.firstOrNull()
        return if (clash != null) null to "A look called '$name' already exists" else null to null
    }
    val look = DaoLook.findById(lookId!!)?.takeIf { it.project.id == project.id }
        ?: return null to "Look not found"
    return look to null
}

/**
 * The running programmer-band effects Include spawned from [lookId]'s effects, under [mask] — the
 * family of the property each drives, as Include masked it.
 */
private fun includedLookFxOf(state: State, lookId: Int, mask: Set<AttributeFamily>?): List<FxInstance> =
    state.show.fxEngine.inStoredApplyOrder(
        state.show.fxEngine.getActiveFx().filter { effect ->
            if (effect.includedLookFx?.lookId != lookId || !FxEngine.isProgrammerFxPriority(effect.priority) || effect.leaving) {
                return@filter false
            }
            if (mask == null) return@filter true
            val reference = state.show.fxEngine.fixtureKeysCoveredBy(effect).firstOrNull()
                ?.let { runCatching { state.show.fixtures.untypedGroupableFixture(it) }.getOrNull() }
            maskAllows(mask, reference?.let { familyForAttribute(it, effect.target.on(it).attribute) })
        },
    )

// ─── Mode A Update, where the include target is a Look ──────────────────

/** What [updateIncludedLook] wrote, inside its one transaction. */
private data class LookUpdateWrites(
    val values: LookRecordOutcome,
    val cleared: ClearedOutcome,
    val scenery: SceneryRecordOutcome,
    val fxWritten: Int,
)

/** What Update would write back into an included Look, read from the programmer once. */
private class LookUpdatePlan(
    private val state: State,
    val changed: List<RecordEntry>,
    val skips: List<RecordSkip>,
    val cleared: List<ProgrammerStore.IncludedKey>,
    private val held: Map<UUID, ProgrammerScenery.Held>,
    /** The Look's own effects as Include ran them, under the same mask as the values. */
    val includedFx: List<FxInstance>,
) {
    private val collapsed = collapseRecordingToAssignments(changed, state.show.fixtures)
    private val elementParents = elementParentsOf(state.show.fixtures, collapsed)

    /** Read before the write rebaselines them: the effects it writes back are the ones edited since Include. */
    val bypassWarnings = bypassedFxWarnings(includedFx.filter { it.lookFxSettings() != it.includedLookFx?.baseline })

    /** Must be called inside a transaction. */
    fun writeTo(look: DaoLook) = LookUpdateWrites(
        // MERGE never consults the remit predicate; passing "nothing is in remit" states that
        // rather than leaving a live predicate a later edit could start reading.
        writeRecordingIntoLook(look, collapsed, RecordMode.MERGE, state.show.fixtures, { false }, elementParents),
        removeClearedFromLook(look, cleared, state.show.fixtures, state.show.paletteReferences),
        writeHeldSceneryIntoLook(look, held, RecordMode.MERGE),
        writeIncludedFxBack(look, includedFx),
    )
}

/**
 * [LookUpdatePlan] as the programmer stands. Cells are in it: Include stages a Look's element rows, so
 * a nudged cell comes back as the element row it was. The held scenery goes back too (scenery-programmer
 * plan D8), merged over the Look's own rows so a piece the operator never held keeps its row.
 */
private fun lookUpdatePlan(state: State, project: DaoProject, target: IncludedTarget, mask: Set<AttributeFamily>?, includeFx: Boolean): LookUpdatePlan {
    val (changed, skips) = changedSinceInclude(state, mask)
    return LookUpdatePlan(
        state, changed, skips,
        cleared = clearedSinceInclude(state, target, mask),
        held = heldSceneryOf(state, project.id.value),
        includedFx = if (includeFx) includedLookFxOf(state, target.lookId!!, mask) else emptyList(),
    )
}

/** Which cues Update into the included Look would change, or null when no Look is included. */
internal fun includedLookUpdateImpact(state: State, project: DaoProject, mask: Set<AttributeFamily>?, includeFx: Boolean): LookImpactDto? {
    val target = state.show.programmerStore.lastIncludedTarget?.takeIf { it.kind == IncludedTarget.Kind.LOOK } ?: return null
    val plan = lookUpdatePlan(state, project, target, mask, includeFx)
    return previewLookImpact(state, project, target.lookId!!) { plan.writeTo(it) }
}

/**
 * Mode A Update where the include target is a Look: write back what changed since Include.
 *
 * This is what makes **Include-a-Look a round trip**. It used to be deliberately one-way — the desk
 * disabled Update for a `LOOK` target and `handleProgrammerUpdate` refused one with
 * `INCLUDE_TARGET_READ_ONLY` — not out of caution but because the only write-back path led into
 * `DaoPalette`, so a success would have reported rows no consumer reads. Both halves of that guard
 * are deleted now that the rows land somewhere real.
 *
 * The "only what changed" rule is what keeps a Look's untouched rows untouched, exactly as it does
 * for a cue: Include stakes an INCLUDE slot per row, and anything still matching it was not edited.
 * MERGE rather than replace, so rows outside the current selection or mask survive. The one row it
 * deletes is one Include staged that the operator has since cleared ([clearedSinceInclude]).
 */
internal fun updateIncludedLook(
    state: State,
    project: DaoProject,
    includeTarget: IncludedTarget,
    mask: Set<AttributeFamily>?,
    /** Write back the Look's included effects the operator changed, as a cue Update writes its FX. */
    includeFx: Boolean = true,
): UpdateCoreResult {
    val lookId = includeTarget.lookId!!
    val located = transaction(state.database) {
        DaoLook.findById(lookId)?.takeIf { it.project.id == project.id }?.name
    }
    if (located == null) {
        // Stale target: the Look was deleted since Include. Clear it so the indicator stops
        // offering it, and say so rather than silently writing nothing.
        state.show.programmerStore.clearIncludeTargetForLook(lookId)
        return UpdateCoreResult.IncludeTargetGone(
            "The look that was included no longer exists in this project.",
            lookId,
        )
    }

    val plan = lookUpdatePlan(state, project, includeTarget, mask, includeFx)
    val probe = transaction(state.database) { DaoLook.findById(lookId)?.uuid }?.let { LookImpactProbe(state, it) }
    val (outcome, removal, scenery, fxWritten) = transaction(state.database) { plan.writeTo(DaoLook.findById(lookId)!!) }
    foldUpdateIntoRecorded(state, plan.changed, plan.cleared)
    // Before the read: the registry still caches the rows from before this write.
    state.show.lookRegistry.invalidate(outcome.lookUuid)
    refreshSourceKeys(state, includeTarget)
    state.show.programmerStore.forgetIncludedKeys(plan.cleared)
    state.show.programmerStore.rebaseIncludeTarget()
    // What was written is the new baseline: a second Update writes nothing it already wrote.
    for (instance in plan.includedFx) {
        val origin = instance.includedLookFx ?: continue
        instance.includedLookFx = origin.copy(baseline = instance.lookFxSettings())
    }
    // The rebaseline moved what each reports as `editedSinceInclude`; say so, or the source strip
    // keeps offering an Update that has nothing left to write.
    if (plan.includedFx.isNotEmpty()) state.show.fxEngine.republishFxStates()
    state.programmerScenery.rebaseline(project.id.value, written = true)
    val republish = republishForLookEdit(state, outcome.lookUuid)
    state.show.fixtures.lookListChanged()

    logger.info(
        "update-look '{}': {} row{} written, {} removed and {} effect(s) written, {} programmer key(s) refreshed, {} cue(s) republished",
        located, outcome.written + removal.written, if (outcome.written + removal.written == 1) "" else "s",
        removal.removed, fxWritten,
        republish.programmerKeysRefreshed, republish.cuesRepublished.size,
    )
    return UpdateCoreResult.LookUpdated(
        ProgrammerLookUpdateResult(
            lookId = lookId,
            lookName = located,
            rowsWritten = outcome.written + removal.written,
            rowsRemoved = removal.removed,
            fxWritten = fxWritten,
            sceneryWritten = scenery.written,
            programmerKeysRefreshed = republish.programmerKeysRefreshed,
            cuesRepublished = republish.cuesRepublished,
            impact = probe?.let { p -> currentContents(state, outcome.lookUuid)?.let(p::against) },
        ),
        skipped = plan.skips,
        warnings = removal.warnings + plan.bypassWarnings,
    )
}
