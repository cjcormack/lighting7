package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.post
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fixture.CommandIndex
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.TriggerIndex
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.CueApplyData
import uk.me.cormack.lighting7.fx.CueEntryRef
import uk.me.cormack.lighting7.fx.FxRegistry
import uk.me.cormack.lighting7.fx.FxSpecCoercion
import uk.me.cormack.lighting7.fx.HeadIntensity
import uk.me.cormack.lighting7.fx.LayerPress
import uk.me.cormack.lighting7.fx.LayerPressRules
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.PaletteSnapshot
import uk.me.cormack.lighting7.fx.TargetCoverage
import uk.me.cormack.lighting7.fx.buildCueApplyData
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.fx.entryAbove
import uk.me.cormack.lighting7.fx.maskAllows
import uk.me.cormack.lighting7.fx.parseFamilies
import uk.me.cormack.lighting7.fx.toAttributeMask
import uk.me.cormack.lighting7.fx.transitionLength
import uk.me.cormack.lighting7.history.historyLabel
import uk.me.cormack.lighting7.history.historyOwnEntry
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.takesAttribute
import uk.me.cormack.lighting7.state.DbLane
import uk.me.cormack.lighting7.state.State
import java.util.UUID

/**
 * `POST /projects/{id}/cue-stacks/{sid}/timeline/edit` `{ops, dryRun?}` (stack-timeline plan §3.6,
 * C3, P5): every gesture on the Timeline, as one request. The batch is **one transaction, all or
 * nothing**; its ops run in order, each over the state the one before it left — save that a copy of
 * state or effects reads its source as the batch found it — and every cue they name must have an entry in this
 * stack, save where an op says otherwise. **Nothing is sent to the stage**: a held cue whose
 * `stageContent` changed is marked edited since GO, which *Update stage* or its next GO lands.
 *
 * - A **value** palette's `layerOn` / `layerOff` / `replace` write and remove the cue's reference
 *   rows ([CueReferencePress], palette-references plan D13), as the cue editor's press does; the
 *   read shows them as one row per palette, `reference: true`. What follows is an FX palette's and
 *   a Look's.
 * - `layerOn` / `layerOff` are the cue editor's press ([decideCueLayerPress], shared, not copied):
 *   per target, the family's other palettes taken off the pressed heads (D5), the record's top
 *   layer widened where it carries the arriving layer's settings. `layerOn` takes the settings of
 *   `settingsFrom` (D6) — a layer of the same record in this stack as the batch found it — else a
 *   fresh press's, and a new layer goes on top. A cell already on (or already off) is left alone.
 * - `layerSettings` writes one layer's fields, as the cue editor's Looks tab does.
 * - `replace` swaps one cell's record for another's in each cue that has it: in place, rank and
 *   settings kept, where the cue lacks the replacement; the old one off where it has it.
 * - `fxOn` copies an effect row of this stack into a cue, taking its run key — or a fresh one given
 *   to both when it has none — so the copy joins the source's run (D6, D7); onto a cue that already
 *   fills the column it writes the source's settings over that row. `fxOff` deletes a row.
 * - `breakRun` gives a cell and the cells of its run below it a fresh run key, where the cell above is in
 *   that run: asked for twice it breaks once. `joinRun` gives them
 *   the key of the cell directly above in the column. Neither changes what is on stage, so neither
 *   marks a held cue edited (P4) — but a held cue's running FX take the key they now have, since
 *   that is what its next GO hands a run on by.
 * - `scenerySet` / `sceneryClear` write one element's change, checked as every scenery list is.
 * - `transitionSet` writes the fields it gives of the lanes it names, `null` clearing one, and a lane left
 *   with none goes; `transitionClear` takes lanes away: one, a kind's own, a target's, or every one.
 * - `transitionStretch` scales a cue's every lane and its fade so that going to it from the cue it names
 *   takes `toMs`. `transitionShape` replaces its lanes with a ready-made shape's ([TransitionShape]), worked out over its fade.
 * - `transitionCopy` gives cues, in any stack of the project or in none, another's lanes, fade and curve.
 * - `restore`: a cue's layers, effects, scenery, own rows, transition, fade and curve put back exactly as an answer's
 *   `before` holds them, uuids and run keys included.
 * - `stateCopy` makes what one cue lands a fixture or group in the state of a target of the same type
 *   in a cue of this stack, with the fewest own rows (timeline-rig plan §3.3,
 *   [StateCopyPlanner]), and copies the FX on exactly that target. Its source cue may be any cue of
 *   the project (P5); each answers a `states` entry for its toast.
 * - `stateSet` writes, replaces or (a null value) takes away one own row of a fixture or group in a
 *   cue; `stateClear` takes its own rows away by family (timeline-rig plan §3.4).
 *
 * The answer names the cues that changed, what each press released, each changed cue as the batch
 * found it (`before`, which a `restore` puts back), the held cues it marked edited, and what the stack's
 * reads answer now ([StackCuesDto]). Each request is
 * a show-history entry of its own (timeline-rig plan D23), merged only with others of its `X-Change-Gesture`: the Timeline's
 * Undo is the History's undo of that entry, found by the answer's `X-History-Entry`. `dryRun` runs the
 * batch and rolls it back, answering how long each transition it names would take. Every problem is named at once: 400 `TIMELINE_EDIT_INVALID`. 409 off the
 * current project.
 */
internal fun Route.routeApiRestCueStackTimelineEdit(state: State) {
    post<CueStackTimelineEditResource> { resource ->
        val stackResource = resource.parent.parent
        withCurrentProject(
            state,
            stackResource.parent.projectId,
            { p -> "Cannot modify cues in project '${p.name}' - only the current project can be modified" },
        ) { project ->
            val request = try {
                call.receive<TimelineEditRequest>()
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Bad request"))
                return@withCurrentProject
            }
            historyOwnEntry()
            when (val outcome = editTimeline(state, project, stackResource.stackId, request)) {
                TimelineEditOutcome.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
                is TimelineEditOutcome.Invalid -> call.respond(
                    HttpStatusCode.BadRequest,
                    TimelineEditRefusal(
                        error = outcome.problems.joinToString("; ") { "ops[${it.op}]: ${it.message}" },
                        code = CODE_TIMELINE_EDIT_INVALID,
                        problems = outcome.problems,
                    ),
                )
                is TimelineEditOutcome.Edited -> {
                    val response = outcome.response
                    if (!request.dryRun) {
                        for (cueId in response.edited) state.show.cueStackManager.holds.markEdited(cueId)
                        restampRunKeys(state, response.changed)
                        if (response.changed.isNotEmpty()) {
                            state.show.fixtures.cueListChanged()
                            state.show.fixtures.cueStackListChanged()
                        }
                    }
                    call.respond(if (request.dryRun) response else response.copy(after = timelineAfter(state, project, stackResource.stackId, request, response.changed)))
                }
            }
        }
    }
}

/** The ops whose change can show in the cues below it: a scenery state tracks down the stack. */
private val TRACKING_OPS = setOf("scenerySet", "sceneryClear", "restore")

/**
 * What the window that made the batch would read again, on the screen-read lane so a GO never waits behind
 * it. Null where nothing changed, and where it cannot be read: the batch has saved, so the window reads the
 * stack again instead of hearing a failure.
 */
private suspend fun timelineAfter(
    state: State,
    project: DaoProject,
    stackId: Int,
    request: TimelineEditRequest,
    changed: List<Int>,
): StackCuesDto? {
    if (changed.isEmpty()) return null
    val tracks = request.ops.any { (it["op"] as? JsonPrimitive)?.contentOrNull in TRACKING_OPS }
    return try {
        withContext(DbLane.screenRead()) { readStackCues(state, project, stackId, changed.toSet(), request.open.toSet(), tracks) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("A timeline edit saved, but what it left could not be read", e)
        null
    }
}

private val log = LoggerFactory.getLogger("uk.me.cormack.lighting7.routes.cueStackTimelineEdit")

/**
 * Each held cue among [cueIds] has its running ad-hoc FX take their rows' run keys as stored. A GO
 * hands a run on by the instance's key (stack-timeline plan §3.3), which is stamped at spawn, so a
 * key the batch wrote reaches a live cue only this way. Nothing on stage moves.
 */
private fun restampRunKeys(state: State, cueIds: List<Int>) {
    val holds = state.show.cueStackManager.holds
    val held = cueIds.filterTo(HashSet()) { holds.isHeld(it) }
    if (held.isEmpty()) return
    val keys: Map<UUID, UUID?> = transaction(state.database) {
        held.flatMap { DaoCue.findById(it)?.adHocFxInOrder().orEmpty() }.associate { it.uuid to it.runUuid }
    }
    for (instance in state.show.fxEngine.getActiveFx()) {
        val row = instance.layerFxUuid ?: continue
        if (instance.cueId in held && row in keys) instance.runUuid = keys[row]
    }
}

/** 400 code: the batch named a problem; every one is in `problems`. */
internal const val CODE_TIMELINE_EDIT_INVALID = "TIMELINE_EDIT_INVALID"

internal sealed interface TimelineEditOutcome {
    data object NotFound : TimelineEditOutcome
    data class Invalid(val problems: List<TimelineEditProblem>) : TimelineEditOutcome
    data class Edited(val response: TimelineEditResponse) : TimelineEditOutcome
}

/**
 * The batch, in one transaction rolled back when any op names a problem or [request] is a dry run.
 * The palette snapshots the press reads join this transaction rather than opening their own, so the
 * whole batch — reads, decisions and writes — sees one state.
 */
internal fun editTimeline(state: State, project: DaoProject, stackId: Int, request: TimelineEditRequest): TimelineEditOutcome {
    val fixtures = state.show.fixtures
    val coverage = TargetCoverage { fixtures }
    val rules = LayerPressRules({ state.show.paletteRegistry }, coverage)
    val holds = state.show.cueStackManager.holds
    return transaction(state.database) {
        val stack = DaoCueStack.findById(stackId)?.takeIf { it.project.id == project.id }
            ?: return@transaction TimelineEditOutcome.NotFound
        val batch = TimelineBatch(
            project, stack, rules, coverage, isHeld = holds::isHeld, registry = state.show.fxRegistry,
            references = CueReferencePress.of(state, rules, coverage),
            valuePalette = { uuid -> state.show.paletteRegistry.snapshot(uuid)?.takeIf { it.effect == null } },
            planner = StateCopyPlanner(fixtures, intensity = { HeadIntensity.classify(fixtures) }) { data -> rigCueCook(state, data.cueId, data) },
            fixtures = fixtures,
            lengthOf = { from, to -> transitionLength(state, from, to, stack.moveInDarkSettings) },
            loops = stack.loop,
            copiesState = request.ops.any { (it["op"] as? JsonPrimitive)?.contentOrNull == "stateCopy" },
        )
        request.ops.forEachIndexed { index, raw -> batch.run(index, raw) }
        val outcome = if (batch.problems.isNotEmpty()) TimelineEditOutcome.Invalid(batch.problems) else TimelineEditOutcome.Edited(batch.answer(request.dryRun))
        if (outcome is TimelineEditOutcome.Edited) transitionEditLabel(fixtures, stack, request.ops, outcome.response.before)?.let(::historyLabel)
        if (outcome !is TimelineEditOutcome.Edited || request.dryRun) TransactionManager.current().rollback()
        outcome
    }
}

/** One batch's state: the cues it has touched, as it found them, and what it has said so far. Must be used inside the batch's transaction. */
private class TimelineBatch(
    private val project: DaoProject,
    stack: DaoCueStack,
    private val rules: LayerPressRules,
    private val coverage: TargetCoverage,
    private val isHeld: (Int) -> Boolean,
    private val registry: FxRegistry,
    private val references: CueReferencePress,
    private val valuePalette: (UUID) -> PaletteSnapshot?,
    private val planner: StateCopyPlanner,
    private val fixtures: Fixtures,
    /** How long going from one cue, or from nothing, to another takes as both are stored. */
    private val lengthOf: (from: Int?, to: Int) -> Long,
    private val loops: Boolean,
    private val copiesState: Boolean,
) {
    val problems = mutableListOf<TimelineEditProblem>()
    private val copied = mutableListOf<TimelineStateDto>()
    private val presses = mutableListOf<TimelinePressDto>()

    /** The stack's cue entries in list order, markers left out, as entry id and cue id: the rows a column runs down. */
    private val places: List<Pair<Int, Int>> = entriesOf(stack).mapNotNull { entry -> entry.cueId?.let { entry.id.value to it } }
    private val cueOrder: List<Int> = places.map { it.second }
    private val cueIds: Set<Int> = cueOrder.toSet()

    /**
     * Every layer of the stack's cues as the batch found it, by row id: what `settingsFrom` names
     * (D6). Read before any op runs, so a layer an earlier op took off still lends its settings.
     */
    private val startLayers: Map<Int, CueLayerDto> =
        cueIds.flatMap { id -> DaoCue.findById(id)?.layersInOrder()?.mapNotNull { it.toDto() }.orEmpty() }
            .mapNotNull { layer -> layer.id?.let { it to layer } }
            .toMap()

    /** Every effect of the stack's cues as the batch found it, by uuid: what `fxOn` copies, so an earlier op's write or delete of its source does not reach the copy. */
    private val startFx: Map<UUID, CueAdHocFxDto> =
        cueIds.flatMap { id -> DaoCue.findById(id)?.adHocFxInOrder().orEmpty() }.associate { it.uuid to it.toDto() }
    private val elements by lazy { sceneryElementsOf(project) }
    private val masters by lazy { speedMastersOf(project).mapTo(HashSet()) { it.uuid } }

    /** Each touched cue as the batch found it, and its stage content then when it is held. */
    private val before = LinkedHashMap<Int, TimelineCueSnapshotDto>()

    /** Each touched cue's state as the batch found it, when the batch copies a state: what a later `stateCopy` from it reads. */
    private val applyBefore = HashMap<Int, CueApplyData>()

    /** Each touched cue's run keys that two of its FX already shared as the batch found it — P3 refuses only a new one. */
    private val sharedBefore = HashMap<Int, Set<UUID>>()
    private val stageBefore = HashMap<Int, List<List<Any?>>>()
    private val released = mutableListOf<TimelineReleasedDto>()

    /** The transitions the ops name. */
    private val gone = LinkedHashSet<Going>()

    /** The cues the op running now has written, for P3's check once it is done. */
    private val opTouched = LinkedHashSet<Int>()

    fun run(index: Int, raw: JsonObject) {
        val problem = { message: String -> problems += TimelineEditProblem(index, message) }
        val kind = (raw["op"] as? JsonPrimitive)?.contentOrNull
        val body = JsonObject(raw - "op")
        val problemsBefore = problems.size
        opTouched.clear()
        try {
            when (kind) {
                "layerOn" -> layerOn(OP_JSON.decodeFromJsonElement(LayerOnOp.serializer(), body), problem)
                "layerOff" -> layerOff(OP_JSON.decodeFromJsonElement(LayerOffOp.serializer(), body), problem)
                "layerPress" -> layerPress(index, OP_JSON.decodeFromJsonElement(LayerPressOp.serializer(), body), problem)
                "layerSettings" -> layerSettings(OP_JSON.decodeFromJsonElement(LayerSettingsOp.serializer(), body), problem)
                "replace" -> replace(OP_JSON.decodeFromJsonElement(ReplaceOp.serializer(), body), problem)
                "fxOn" -> fxOn(OP_JSON.decodeFromJsonElement(FxOnOp.serializer(), body), problem)
                "fxOff" -> fxOff(OP_JSON.decodeFromJsonElement(FxCellOp.serializer(), body), problem)
                "breakRun" -> breakRun(OP_JSON.decodeFromJsonElement(FxCellOp.serializer(), body), problem)
                "joinRun" -> joinRun(OP_JSON.decodeFromJsonElement(FxCellOp.serializer(), body), problem)
                "scenerySet" -> scenerySet(index, OP_JSON.decodeFromJsonElement(ScenerySetOp.serializer(), body), problem)
                "sceneryClear" -> sceneryClear(index, OP_JSON.decodeFromJsonElement(SceneryClearOp.serializer(), body), problem)
                "transitionSet" -> transitionSet(OP_JSON.decodeFromJsonElement(TransitionSetOp.serializer(), body), problem)
                "transitionClear" -> transitionClear(OP_JSON.decodeFromJsonElement(TransitionClearOp.serializer(), body), problem)
                "transitionStretch" -> transitionStretch(OP_JSON.decodeFromJsonElement(TransitionStretchOp.serializer(), body), problem)
                "transitionShape" -> transitionShape(OP_JSON.decodeFromJsonElement(TransitionShapeOp.serializer(), body), problem)
                "transitionCopy" -> transitionCopy(OP_JSON.decodeFromJsonElement(TransitionCopyOp.serializer(), body), problem)
                "restore" -> restore(index, OP_JSON.decodeFromJsonElement(RestoreOp.serializer(), body), keepsFade = "fadeDurationMs" !in body, problem)
                "stateCopy" -> stateCopy(index, OP_JSON.decodeFromJsonElement(StateCopyOp.serializer(), body), problem)
                "stateSet" -> stateSet(OP_JSON.decodeFromJsonElement(StateSetOp.serializer(), body), problem)
                "stateClear" -> stateClear(OP_JSON.decodeFromJsonElement(StateClearOp.serializer(), body), problem)
                null -> problem("op is required")
                else -> problem("unknown op '$kind' — expected one of ${OP_KINDS.joinToString()}")
            }
        } catch (e: SerializationException) {
            problem("malformed $kind: ${e.message}")
        } catch (e: IllegalArgumentException) {
            problem(e.message ?: "refused")
        }
        if (problems.size == problemsBefore) opTouched.forEach { cueId -> runKeyCollision(cueId)?.let(problem) }
    }

    fun answer(dryRun: Boolean): TimelineEditResponse {
        val changed = before.filter { (cueId, found) -> DaoCue.findById(cueId)?.let(::snapshotOf) != found }
        val edited = stageBefore.filter { (cueId, found) -> cueId in changed && DaoCue.findById(cueId)?.stageContent() != found }
        return TimelineEditResponse(
            changed = changed.keys.toList(),
            released = released.filter { it.cueId in changed },
            before = changed.values.toList(),
            edited = edited.keys.toList(),
            states = copied.toList(),
            presses = presses.toList(),
            transitions = if (!dryRun) emptyList() else gone.map { TimelineTransitionDto(it.cueId, it.entryId, it.from?.entryId, lengthOf(it.from?.cueId, it.cueId)) },
        )
    }

    // ── The ops ───────────────────────────────────────────────────────────────────────────────────

    private fun layerOn(op: LayerOnOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val record = recordOf(op.source, problem) ?: return
        val target = cellTargetOf(record, op.target, problem) ?: if (op.target != null) return else null
        val settings = op.settingsFrom?.let { id ->
            val from = layerOf(id) ?: return problem("settingsFrom names no layer of this project")
            if (!from.isOf(record)) return problem("settingsFrom is a layer of another record")
            from
        }
        press(cue, record, listOfNotNull(target), on = true, settings, problem)
    }

    private fun layerOff(op: LayerOffOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val record = recordOf(op.source, problem) ?: return
        val target = cellTargetOf(record, op.target, problem) ?: if (op.target != null) return else null
        press(cue, record, listOfNotNull(target), on = false, settings = null, problem)
    }

    /**
     * The cue editor's press (`POST …/cues/{id}/layers/press`) as an op: a toggle onto [LayerPressOp.targets],
     * on or off as the cue stands, a palette's mask judged against [LayerPressOp.families]. A Look lands
     * whole, so its targets and mask are not read. Answers a `presses` entry saying which arm it took.
     */
    private fun layerPress(index: Int, op: LayerPressOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val record = recordOf(op.source, problem) ?: return
        val isLook = record is PressedRecord.Look
        val bad = if (isLook) emptyList() else op.targets.filter { TargetRef.ofOrNull(it.type, it.key) == null }
        if (bad.isNotEmpty()) return problem("A layer's target must be a fixture or a group: ${bad.joinToString { "${it.type}:${it.key}" }}")
        val targets = if (isLook) emptyList() else op.targets
        val families = if (isLook) null else parseFamilies(op.families)
        val palette = paletteOf(record)
        if (palette != null) {
            val result = pressRows(cue, record as PressedRecord.Palette, palette, targets, on = null, problem) { applied ->
                if (applied && !maskAllows(families, record.family)) paletteOutsideMaskMessage(record.source.name, record.family, families!!) else null
            } ?: return
            presses += TimelinePressDto(index, if (result.applied) "applied" else "removed", result.omitted, result.notCovered)
            return
        }
        val layers = layersOf(cue)
        val decided = when (val decision = decideCueLayerPress(record, targets, families, layers, rules, coverage)) {
            is CueLayerPressDecision.Refused -> return problem(decision.message)
            is CueLayerPressDecision.Decided -> decision
        }
        val result = decided.result
        if (result is LayerPress.Result.Applied) noteReleased(cue, layers, result.layers, record.source, decided.arriving.targets)
        write(cue, result.layers)
        presses += TimelinePressDto(index, if (result is LayerPress.Result.Applied) "applied" else "removed")
    }

    /**
     * One layer's fields, as the cue editor's Looks tab writes them. The layer is [LayerSettingsOp.layerId],
     * or the top layer filling [LayerSettingsOp.cell] as the batch has the cue now — so a paste can turn
     * a cell on and set it in one batch. [LayerSettingsOp.settingsFrom] lends a project layer's
     * settings (§3.5's *Paste settings*) — its look on stage, not its masters or whether it is on;
     * `fields` are applied over them.
     */
    private fun layerSettings(op: LayerSettingsOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        if ((op.layerId == null) == (op.cell == null)) return problem("name the layer by layerId or by cell, not both or neither")
        if (op.fields == null && op.settingsFrom == null) return problem("give fields or settingsFrom")
        val layers = layersOf(cue)
        val at = if (op.layerId != null) {
            layers.indexOfFirst { it.id == op.layerId }.also { if (it < 0) return problem("Its cue no longer has that layer") }
        } else {
            val cell = op.cell!!
            val record = recordOf(cell.source, problem) ?: return
            val target = cellTargetOf(record, cell.target, problem) ?: if (cell.target != null) return else null
            if (paletteOf(record) != null) return problem("${record.source.name} is a value palette: its cell is rows, with no settings to write")
            layers.indexOfLast { it.fills(record, target) }.also { if (it < 0) return problem("Its cue has no ${record.source.name} layer there") }
        }
        val found = mutableListOf<String>()
        var layer = layers[at]
        if (op.settingsFrom != null) {
            val from = layerOf(op.settingsFrom) ?: return problem("settingsFrom names no layer of this project")
            layer = layer.copy(
                amount = from.amount,
                blendMode = from.blendMode,
                attributeMask = from.attributeMask,
                stomp = from.stomp,
                delayMs = from.delayMs,
                intervalMs = from.intervalMs,
                randomWindowMs = from.randomWindowMs,
            )
        }
        if (op.fields != null) layer = withFields(layer, op.fields, found)
        if (found.isNotEmpty()) return found.forEach(problem)
        if (layer == layers[at]) return
        write(cue, layers.toMutableList().also { it[at] = layer })
    }

    private fun replace(op: ReplaceOp, problem: (String) -> Unit) {
        if (op.cueIds.isEmpty()) return problem("cueIds is empty")
        val from = recordOf(op.from.source, problem)
        val to = recordOf(op.to.source, problem)
        if (from == null || to == null) return
        val fromTarget = cellTargetOf(from, op.from.target, problem)
        val toTarget = cellTargetOf(to, op.to.target, problem)
        if ((op.from.target != null && fromTarget == null) || (op.to.target != null && toTarget == null)) return
        if (from.source == to.source && fromTarget == toTarget) return problem("from and to are the same cell")
        val cues = op.cueIds.map { cueOf(it, problem) }
        if (cues.any { it == null }) return
        for (cue in cues.filterNotNull()) {
            val layers = layersOf(cue)
            if (!fills(cue, layers, from, fromTarget)) continue
            val fromLayer = layers.lastOrNull { it.fills(from, fromTarget) }
            when {
                fills(cue, layers, to, toTarget) ->
                    press(cue, from, listOfNotNull(fromTarget), on = false, settings = null, problem)
                // A value palette is rows, not a layer, so there is no place and no settings to keep.
                op.keepSettings && fromLayer != null && paletteOf(to) == null ->
                    replaceInPlace(cue, layers, fromLayer, from, fromTarget, to, toTarget, problem)
                else -> {
                    press(cue, from, listOfNotNull(fromTarget), on = false, settings = null, problem)
                    press(cue, to, listOfNotNull(toTarget), on = true, settings = null, problem)
                }
            }
        }
    }

    /**
     * [from] off [fromTarget] and [to] on [toTarget] with [fromLayer]'s settings, the arriving layer
     * put where [fromLayer] was rather than on top: the cell keeps its rank. The press is still the
     * press, so a palette arriving takes its family's others off its heads (D5), and a cue the
     * replacement already reaches through a group only loses [from].
     */
    private fun replaceInPlace(
        cue: DaoCue,
        layers: List<CueLayerDto>,
        fromLayer: CueLayerDto,
        from: PressedRecord.Found,
        fromTarget: CueTargetDto?,
        to: PressedRecord.Found,
        toTarget: CueTargetDto?,
        problem: (String) -> Unit,
    ) {
        val below = layers.takeWhile { it !== fromLayer }.mapNotNullTo(HashSet()) { it.id }
        val off = decide(from, listOfNotNull(fromTarget), layers, settings = null, problem) ?: return
        val afterOff = (off.result as? LayerPress.Result.Removed)?.layers ?: layers
        // A palette's mask is its family; a Look keeps the cell's mask only where the cell was a Look's.
        val mask = when {
            to is PressedRecord.Palette -> to.family?.name
            from.source.isPalette -> null
            else -> fromLayer.attributeMask
        }
        val on = decide(to, listOfNotNull(toTarget), afterOff, fromLayer.copy(attributeMask = mask), problem) ?: return
        val next = when (val result = on.result) {
            is LayerPress.Result.Removed -> afterOff
            is LayerPress.Result.Applied -> {
                noteReleased(cue, afterOff, result.layers, to.source, on.arriving.targets)
                if (result.layers.lastOrNull() === on.arriving) {
                    val rest = result.layers.dropLast(1)
                    val at = rest.count { it.id in below }
                    rest.take(at) + on.arriving + rest.drop(at)
                } else {
                    result.layers
                }
            }
        }
        write(cue, next)
    }

    /**
     * The row [FxOnOp.fromFxUuid] names — an effect of any cue of the project (P5) — copied into the
     * cue at the top of its effects; where the cue already fills that column, its row takes the
     * source's settings and keeps its place, uuid and run key. The copy carries the
     * source's run key; a source in this stack with none is given a fresh one, and the copy shares it,
     * so the two draw — and a GO plays them — as one run. [FxOnOp.newRun] gives the copy a fresh key
     * instead, and so does [FxOnOp.target], a copy onto another target (§3.5), which is refused where
     * no head of it has the effect's attribute.
     *
     * [FxOnOp.effect] in place of a source is a fresh effect, as the cue editor's FX picker stores one:
     * on top of the cue's effects in no run, or over the one already in its column, which keeps its
     * place and run key.
     */
    private fun fxOn(op: FxOnOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        if ((op.fromFxUuid == null) == (op.effect == null)) return problem("give fromFxUuid or effect, not both or neither")
        if (op.effect != null) return fxPut(cue, op.effect, problem)
        val uuid = uuidOf(op.fromFxUuid!!, "fromFxUuid", problem) ?: return
        val found = DaoCueAdHocFxEntity.find { DaoCueAdHocFx.uuid eq uuid }.firstOrNull { it.cue.project.id == project.id }
        val live = found?.takeIf { it.readValues[DaoCueAdHocFx.cue].value in cueIds }
        val source = startFx[uuid] ?: found?.toDto() ?: return problem("fromFxUuid names no effect of this project's cues")
        val retarget = op.target?.let { target ->
            FxTargetsRef.ofOrNull(target.type, target.key)
                ?: return problem("target must be a fixture, a group or a selection, not '${target.type}'")
        }
        val sourceTargets = FxTargetsRef.ofOrNull(source.targetType, source.targetKey)
        val elsewhere = retarget != null && retarget != sourceTargets
        if (elsewhere) lacksAttribute(retarget, source.attribute)?.let { return problem(it) }
        val rows = cue.adHocFxInOrder()
        // Only the copy is checked: the cue's other effects are not written, so a stale one cannot refuse it.
        val placed = op.target?.let { source.copy(targetType = it.type, targetKey = it.key) } ?: source
        val copy = placed.copy(uuid = null, runUuid = null, sortOrder = (rows.maxOfOrNull { it.sortOrder } ?: -1) + 1).canonicalTarget()
        validateCueChildren(listOf(copy), emptyList(), emptyList(), registry)?.let { return problem(it) }
        val ref = listOf(TriggerIndex.RowRef(copy.targetType, copy.targetKey, copy.attribute, "fromFxUuid"))
        if (TriggerIndex.mayRefuse(copy.attribute)) TriggerIndex.of(project).check(ref)
        if (CommandIndex.mayRefuse(copy.attribute)) CommandIndex.of(project).check(ref)
        val stored = rows.firstOrNull { it.fxKey == copy.fxKey }
        if (stored != null) {
            val over = copy.copy(sortOrder = stored.sortOrder)
            if (stored.toDto().copy(uuid = null, runUuid = null) == over) return
            touch(cue)
            stored.take(over)
            return
        }
        val key = when {
            elsewhere || op.newRun -> UUID.randomUUID()
            live == null -> found?.runUuid ?: source.runUuid?.let(UUID::fromString) ?: UUID.randomUUID()
            live.runUuid != null -> live.runUuid!!
            else -> UUID.randomUUID().also { key ->
                touch(live.cue)
                live.runUuid = key
            }
        }
        touch(cue)
        DaoCueAdHocFxEntity.new {
            this.cue = cue
            targetType = copy.targetType
            targetKey = copy.targetKey
            take(copy)
            runUuid = key
        }
    }

    private fun fxPut(cue: DaoCue, effect: CueAdHocFxDto, problem: (String) -> Unit) {
        FxTargetsRef.ofOrNull(effect.targetType, effect.targetKey)
            ?: return problem("effect.targetType must be a fixture, a group or a selection, not '${effect.targetType}'")
        val rows = cue.adHocFxInOrder()
        val fresh = effect.copy(uuid = null, runUuid = null, sortOrder = (rows.maxOfOrNull { it.sortOrder } ?: -1) + 1)
            .canonicalTarget()
            .withStoredClock(registry)
        validateCueChildren(listOf(fresh), emptyList(), emptyList(), registry)?.let { return problem(it) }
        val ref = listOf(TriggerIndex.RowRef(fresh.targetType, fresh.targetKey, fresh.attribute, "effect"))
        if (TriggerIndex.mayRefuse(fresh.attribute)) TriggerIndex.of(project).check(ref)
        if (CommandIndex.mayRefuse(fresh.attribute)) CommandIndex.of(project).check(ref)
        touch(cue)
        val stored = rows.firstOrNull { it.fxKey == fresh.fxKey }
        if (stored != null) {
            stored.take(fresh.copy(sortOrder = stored.sortOrder))
            return
        }
        DaoCueAdHocFxEntity.new {
            this.cue = cue
            targetType = fresh.targetType
            targetKey = fresh.targetKey
            take(fresh)
        }
    }

    private fun fxOff(op: FxCellOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val row = fxRowOf(cue, op.fxUuid, problem) ?: return
        touch(cue)
        row.delete()
    }

    /**
     * A fresh key for the cell and the cells of its run below it. A cell in no run, or already first in
     * its run, is left alone, so a break sent twice breaks once. The cell above is the nearest that is
     * another cue's: a cue cannot part from itself.
     */
    private fun breakRun(op: FxCellOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val row = fxRowOf(cue, op.fxUuid, problem) ?: return
        val at = placeOf(cue, op.entryId, problem) ?: return
        val old = row.runUuid ?: return
        val above = (at - 1 downTo 0).asSequence().map { columnRowOf(cueOrder[it], row.fxKey) }.firstOrNull { it?.id != row.id }
        if (above?.runUuid != old) return
        rekeyRun(cue, row, at, from = old, to = UUID.randomUUID(), keep = above)
    }

    /**
     * The key of the cell directly above in the column — the cue entry above, markers passed over —
     * for the cell and the rest of its run below, a fresh one given to that cell too when it has none
     * (C5: an effect stored before the key joins this way). Refused when that cell is empty: a run
     * joins neighbours only, so a key taken across a gap would join nothing.
     */
    private fun joinRun(op: FxCellOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val row = fxRowOf(cue, op.fxUuid, problem) ?: return
        val at = placeOf(cue, op.entryId, problem) ?: return
        val above = (if (at > 0) columnRowOf(cueOrder[at - 1], row.fxKey) else null)
            ?: return problem("Its cue has no filled cell directly above it in its column to join")
        val key = above.runUuid ?: UUID.randomUUID().also { key ->
            touch(above.cue)
            above.runUuid = key
        }
        val old = row.runUuid
        when (old) {
            key -> return
            null -> {
                touch(cue)
                row.runUuid = key
            }
            else -> rekeyRun(cue, row, at, from = old, to = key)
        }
    }

    /**
     * [row], at place [at], and the cells of its run below it — down the stack, markers passed over,
     * while the column's cell carries [from] — re-keyed to [to]. A later place of the same cue is the
     * same row, already re-keyed, and the walk goes on past it. [keep]'s own row ends it: the cell above a
     * break, whose cue may be placed below it too.
     */
    private fun rekeyRun(cue: DaoCue, row: DaoCueAdHocFxEntity, at: Int, from: UUID, to: UUID, keep: DaoCueAdHocFxEntity? = null) {
        touch(cue)
        row.runUuid = to
        val fxKey = row.fxKey
        for (cueId in cueOrder.drop(at + 1)) {
            val below = columnRowOf(cueId, fxKey) ?: break
            when {
                below.id == row.id -> continue
                below.id == keep?.id -> break
                below.runUuid == from -> {
                    touch(below.cue)
                    below.runUuid = to
                }
                else -> break
            }
        }
    }

    /**
     * The place in the stack an op on [cue] means: the entry [entryId] names, else the cue's first. A
     * cue placed twice has a cell at each place, and the cell above or below differs between them.
     */
    private fun placeOf(cue: DaoCue, entryId: Int?, problem: (String) -> Unit): Int? {
        if (entryId == null) return cueOrder.indexOf(cue.id.value)
        val at = places.indexOfFirst { (entry, cueId) -> entry == entryId && cueId == cue.id.value }
        return at.takeIf { it >= 0 } ?: null.also { problem("entryId is not a place of its cue in this stack") }
    }

    /**
     * One element's change in a cue: [ScenerySetOp.state], or the stored change [ScenerySetOp.from]
     * names in any cue of the project (P4, §3.5) — its state, and its transition unless the op gives
     * one — refused onto an element of another kind.
     */
    private fun scenerySet(index: Int, op: ScenerySetOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val uuid = elementUuidOf(op.elementUuid, problem) ?: return
        if ((op.state == null) == (op.from == null)) return problem("give state or from, not both or neither")
        var state = op.state
        var transitionMs = op.transitionMs
        if (op.from != null) {
            val sourceCue = projectCueOf(op.from.cueId, problem) ?: return
            val sourceUuid = elementUuidOf(op.from.elementUuid, problem) ?: return
            val change = (before[sourceCue.id.value]?.scenery ?: cueSceneryOf(sourceCue.id).map { it.toDto() }).firstOrNull { it.elementUuid == sourceUuid.toString() }
                ?: return problem("The source cue has no change of that element to copy")
            val (from, to) = elements.getValue(sourceUuid) to elements.getValue(uuid)
            if (from.kind != to.kind) return problem("${from.name} and ${to.name} are not the same kind of element: a scenery change pastes onto its own kind")
            state = change.state
            if (transitionMs == null) transitionMs = change.transitionMs
        }
        val current = cueSceneryOf(cue.id).map { it.toDto() }
        val item = JsonObject(
            buildMap {
                put("elementUuid", JsonPrimitive(op.elementUuid))
                put("state", state!!)
                if (transitionMs != null) put("transitionMs", JsonPrimitive(transitionMs))
            },
        )
        val at = current.indexOfFirst { it.elementUuid == uuid.toString() }
        val items = current.map(::sceneryItemOf).toMutableList<JsonElement>().also { if (at >= 0) it[at] = item else it += item }
        writeScenery(cue, index, items, uuids = emptyList(), problem)
    }

    private fun sceneryClear(index: Int, op: SceneryClearOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val uuid = elementUuidOf(op.elementUuid, problem) ?: return
        val current = cueSceneryOf(cue.id).map { it.toDto() }
        if (current.none { it.elementUuid == uuid.toString() }) return
        writeScenery(cue, index, current.filter { it.elementUuid != uuid.toString() }.map(::sceneryItemOf), uuids = emptyList(), problem)
    }

    // ── A cue's transition ────────────────────────────────────────────────────────────────────────

    /** Going to [cueId]'s entry [entryId], [from] another or from nothing. */
    private data class Going(val cueId: Int, val entryId: Int, val from: CueEntryRef?)

    /** The GO an op on [cue] means: to [entryId], else the cue's first place, from [fromEntryId], else the entry above. */
    private fun goingTo(cue: DaoCue, entryId: Int?, fromEntryId: Int?, problem: (String) -> Unit): Going? {
        val at = placeOf(cue, entryId, problem) ?: return null
        val ordered = places.map { (entry, cueId) -> CueEntryRef(entry, cueId) }
        val from = if (fromEntryId == null) entryAbove(ordered, at, loops) else {
            ordered.firstOrNull { it.entryId == fromEntryId } ?: return null.also { problem("fromEntryId is no cue's entry in this stack") }
        }
        return Going(cue.id.value, places[at].first, from).also { gone += it }
    }

    private fun transitionSet(op: TransitionSetOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        goingTo(cue, op.entryId, op.fromEntryId, problem) ?: return
        writeTiming(cue, cue.timing.copy(lanes = editTransition(op.lanes, cue.transition).getOrElse { return refuse(it, problem) }))
    }

    private fun transitionClear(op: TransitionClearOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        goingTo(cue, op.entryId, op.fromEntryId, problem) ?: return
        val target = op.target
        if (target != null && TargetRef.ofOrNull(target.type, target.key) == null) return problem("target must name a group or a fixture")
        writeTiming(cue, cue.timing.cleared(op.kind, target))
    }

    private fun transitionStretch(op: TransitionStretchOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val going = goingTo(cue, op.entryId, op.fromEntryId, problem) ?: return
        if (op.toMs !in STRETCH_TO_MS) return problem("toMs must be from ${STRETCH_TO_MS.first} to ${STRETCH_TO_MS.last} ms, not ${op.toMs}")
        writeTiming(cue, cue.timing.stretched(lengthOf(going.from?.cueId, going.cueId), op.toMs).getOrElse { return refuse(it, problem) })
    }

    private fun transitionShape(op: TransitionShapeOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        goingTo(cue, op.entryId, op.fromEntryId, problem) ?: return
        val shape = TransitionShape.ofOrNull(op.shape) ?: return problem("shape must be one of ${TransitionShape.entries.joinToString()}, not '${op.shape}'")
        writeTiming(cue, cue.timing.shaped(shape).getOrElse { return refuse(it, problem) })
    }

    private fun transitionCopy(op: TransitionCopyOp, problem: (String) -> Unit) {
        val from = projectCueOf(op.fromCueId, problem)
        if (op.cueIds.isEmpty()) problem("cueIds must name at least one cue to copy to")
        val cues = op.cueIds.distinct().map { id ->
            DaoCue.findById(id)?.takeIf { it.project.id == project.id } ?: null.also { problem("Cue $id is not a cue of this project") }
        }
        if (from == null || null in cues) return
        val timing = from.timing
        cues.filterNotNull().forEach { writeTiming(it, timing) }
    }

    private fun writeTiming(cue: DaoCue, timing: CueTiming) {
        if (timing == cue.timing) return
        touch(cue)
        cue.timing = timing
    }

    private fun refuse(error: Throwable, problem: (String) -> Unit) =
        (error as? TransitionInvalid)?.problems?.forEach(problem) ?: problem(error.message ?: "refused")

    /** Any cue of the project, since `transitionCopy` writes to cues of other stacks. */
    private fun restore(index: Int, op: RestoreOp, keepsFade: Boolean, problem: (String) -> Unit) {
        val cue = DaoCue.findById(op.cueId)?.takeIf { it.project.id == project.id } ?: return problem("Its cue has gone")
        val lanes = parseTransition(op.transition, cue.transition).getOrElse { return problem(it.message!!) }
        touch(cue)
        cue.transition = lanes
        if (!keepsFade) cue.fadeDuration = op.fadeDurationMs.asDuration()
        op.fadeCurve?.let { cue.fadeCurve = it.name }
        writeCueChildren(
            cue,
            adHocFx = inListOrder(op.adHocFx, { it.sortOrder }) { effect, i -> effect.copy(sortOrder = i) },
            attributeAssignments = op.attributeAssignments,
            layers = inListOrder(op.layers, { it.sortOrder }) { layer, i -> layer.copy(sortOrder = i) },
            restore = true,
            registry = registry,
        )
        // A `before` change carries its element's name and kind beside it, which a list does not take.
        val items = op.scenery.map { item -> JsonObject(item.filterKeys { it in RESTORED_SCENERY_KEYS }) }
        val uuids = op.scenery.map { (it["uuid"] as? JsonPrimitive)?.contentOrNull?.let { raw -> runCatching { UUID.fromString(raw) }.getOrNull() } }
        writeScenery(cue, index, items, uuids, problem)
    }

    // ── A state copy ──────────────────────────────────────────────────────────────────────────────

    /**
     * §3.3: the destination's own rows for the families named replaced by [StateCopyPlanner]'s, then
     * its FX on exactly the target replaced by the source's. The source is read as the batch found
     * it, so a block pasted over its own cells copies what was copied. Copying a cell onto itself
     * writes nothing.
     */
    private fun stateCopy(index: Int, op: StateCopyOp, problem: (String) -> Unit) {
        val families = try {
            parseFamilies(op.families)
        } catch (e: IllegalArgumentException) {
            return problem("families: ${e.message}")
        }
        val fromTarget = TargetRef.ofOrNull(op.from.target.type, op.from.target.key)
        val toTarget = TargetRef.ofOrNull(op.to.target.type, op.to.target.key)
        if (fromTarget == null) problem("from.target must be a fixture or a group, not '${op.from.target.type}'")
        if (toTarget == null) problem("to.target must be a fixture or a group, not '${op.to.target.type}'")
        val dest = cueOf(op.to.cueId, problem)
        val source = projectCueOf(op.from.cueId, problem)
        if (fromTarget == null || toTarget == null || dest == null || source == null) return
        val map = when (val mapping = copyMapOf(fixtures, fromTarget, toTarget)) {
            is CopyMapping.Refused -> return problem(mapping.message)
            is CopyMapping.Mapped -> mapping.map
        }
        if (source.id == dest.id && fromTarget == toTarget) {
            copied += TimelineStateDto(index, written = 0, removed = 0)
            return
        }
        val sourceData = applyBefore[source.id.value] ?: buildCueApplyData(source, null)
        val plan = planner.plan(map, families, sourceData, buildCueApplyData(dest, null))
        if (plan.rows != rowsOf(dest)) {
            touch(dest)
            writeCueChildren(dest, attributeAssignments = plan.rows, registry = registry)
        }
        val fx = copyFx(source, dest, map, families, problem) ?: return
        copied += TimelineStateDto(
            op = index,
            written = plan.written + fx.first,
            removed = plan.removed + fx.second,
            kept = plan.kept,
            notCopied = plan.notCopied,
        )
    }

    /**
     * D12: [dest]'s FX on exactly [map]'s target made [source]'s on exactly its. A copy onto the same
     * target joins the source's run, as `fxOn` does; onto another it takes a fresh key, since two FX of
     * one cue may not share one, unless an effect with the same settings is already there, whose key it keeps.
     * An effect already there with the same settings and key is left.
     * Answers the effects written and removed, or null after naming a problem.
     */
    private fun copyFx(source: DaoCue, dest: DaoCue, map: CopyMap, families: Set<AttributeFamily>?, problem: (String) -> Unit): Pair<Int, Int>? {
        fun exactlyOn(row: CueAdHocFxDto, target: TargetRef) =
            FxTargetsRef.ofOrNull(row.targetType, row.targetKey) == FxTargetsRef.Single(target) &&
                (families == null || planner.fxFamilyOf(row) in families)
        val from = (before[source.id.value]?.adHocFx ?: source.adHocFxInOrder().map { it.toDto() }).filter { exactlyOn(it, map.from) }
        val stale = dest.adHocFxInOrder().filter { exactlyOn(it.toDto(), map.to) }.toMutableList()
        val sameTarget = map.from == map.to
        var written = 0
        var removed = 0
        var top = (dest.adHocFxInOrder().maxOfOrNull { it.sortOrder } ?: -1) + 1
        for (row in from) {
            val copy = row.copy(uuid = null, runUuid = null, targetType = map.to.discriminator, targetKey = map.to.key).canonicalTarget()
            validateCueChildren(listOf(copy), emptyList(), emptyList(), registry)?.let { message ->
                problem(message)
                return null
            }
            val ref = listOf(TriggerIndex.RowRef(copy.targetType, copy.targetKey, copy.attribute, "from"))
            if (TriggerIndex.mayRefuse(copy.attribute)) TriggerIndex.of(project).check(ref)
            if (CommandIndex.mayRefuse(copy.attribute)) CommandIndex.of(project).check(ref)
            val match = stale.firstOrNull { it.fxKey == copy.fxKey }
            val sameSettings = match != null && match.toDto().copy(uuid = null, runUuid = null, sortOrder = 0) == copy.copy(sortOrder = 0)
            val live = source.adHocFxInOrder().firstOrNull { it.uuid.toString() == row.uuid }
            val key = when {
                !sameTarget && sameSettings && match.runUuid != null -> match.runUuid!!
                !sameTarget -> UUID.randomUUID()
                live?.runUuid != null -> live.runUuid!!
                row.runUuid != null -> UUID.fromString(row.runUuid)
                live == null || source.id.value !in cueIds -> UUID.randomUUID()
                else -> UUID.randomUUID().also { key ->
                    touch(source)
                    live.runUuid = key
                }
            }
            if (match != null) {
                stale.remove(match)
                if (sameSettings && match.runUuid == key) continue
                touch(dest)
                match.take(copy.copy(sortOrder = match.sortOrder))
                match.runUuid = key
            } else {
                touch(dest)
                DaoCueAdHocFxEntity.new {
                    this.cue = dest
                    targetType = copy.targetType
                    targetKey = copy.targetKey
                    take(copy.copy(sortOrder = top++))
                    runUuid = key
                }
            }
            written++
        }
        for (row in stale) {
            touch(dest)
            row.delete()
            removed++
        }
        return written to removed
    }

    // ── Editing a state ───────────────────────────────────────────────────────────────────────────

    /**
     * §3.4: the target's own row for [StateSetOp.attribute] in the cue made [StateSetOp.value], or
     * taken away for a null value. Refused where no head of the target has the attribute. The value is
     * checked as any cue row is ([writeCueChildren]): a `pal:` reference to a palette it cannot name
     * is `PALETTE_REFERENCE_INVALID`'s message.
     */
    private fun stateSet(op: StateSetOp, problem: (String) -> Unit) {
        val cue = cueOf(op.cueId, problem) ?: return
        val target = TargetRef.ofOrNull(op.target.type, op.target.key)
            ?: return problem("target must be a fixture or a group, not '${op.target.type}'")
        val attribute = canonicalAttributeName(op.attribute.trim())
        if (attribute.isEmpty()) return problem("attribute is required")
        val heads = headsOf(target) ?: return problem("this rig has no ${target.discriminator} '${target.key}'")
        if (heads.none { it.takesAttribute(attribute) }) {
            return problem("${target.key} has no '$attribute' to set")
        }
        val value = op.value?.trim()
        if (value != null && value.isEmpty()) return problem("value must not be blank: send null to take the row away")
        val rows = rowsOf(cue)
        val key = cueRowKey(target.discriminator, target.key, attribute)
        val next = when {
            value == null -> rows.filter { it.rowKey != key }
            rows.any { it.rowKey == key } -> rows.map { if (it.rowKey == key) it.copy(value = value) else it }
            else -> rows + CueAttributeAssignmentDto(
                target.discriminator, target.key, attribute, value, sortOrder = (rows.maxOfOrNull { it.sortOrder } ?: -1) + 1,
            )
        }
        if (next == rows) return
        touch(cue)
        writeCueChildren(cue, attributeAssignments = next, registry = registry)
    }

    /**
     * §3.4's *Clear own rows*: the target's own rows in the cue for [StateClearOp.families] (all by
     * default) taken away, handing it back to its group and the cue's Looks. A fixture's own rows are
     * its own and its cells', as the rig read counts them; a group's are the group's alone.
     */
    private fun stateClear(op: StateClearOp, problem: (String) -> Unit) {
        val families = try {
            parseFamilies(op.families)
        } catch (e: IllegalArgumentException) {
            return problem("families: ${e.message}")
        }
        val cue = cueOf(op.cueId, problem) ?: return
        val target = TargetRef.ofOrNull(op.target.type, op.target.key)
            ?: return problem("target must be a fixture or a group, not '${op.target.type}'")
        val rows = rowsOf(cue)
        val next = rows.filterNot { row -> row.isOwnOf(target) && (families == null || planner.rowFamily(row) in families) }
        if (next.size == rows.size) return
        touch(cue)
        writeCueChildren(cue, attributeAssignments = next, registry = registry)
    }

    private fun CueAttributeAssignmentDto.isOwnOf(target: TargetRef): Boolean = when (target) {
        is TargetRef.Group -> targetType == TargetRef.Group.TYPE && targetKey == target.key
        is TargetRef.Fixture -> targetType == TargetRef.Fixture.TYPE && (targetKey == target.key || targetKey.startsWith("${target.key}."))
    }

    /** A target's heads on the running rig: a fixture or a head itself, a group's members; null where the rig has none. */
    private fun headsOf(target: TargetRef): List<GroupableFixture>? = when (target) {
        is TargetRef.Fixture -> runCatching { fixtures.untypedGroupableFixture(target.key) }.getOrNull()?.let(::listOf)
        is TargetRef.Group -> runCatching { fixtures.untypedGroup(target.key).fixtures }.getOrNull()
    }

    /** Why an effect on [attribute] cannot go on [targets], or null where some head of each item has it. */
    private fun lacksAttribute(targets: FxTargetsRef, attribute: String?): String? {
        if (attribute == null) return null
        for (item in targets.items) {
            val heads = headsOf(item) ?: return "this rig has no ${item.discriminator} '${item.key}'"
            if (heads.none { it.takesAttribute(attribute) }) return "${item.key} has no '$attribute' for the effect to run on"
        }
        return null
    }

    /** A layer of any cue of this project, as the batch found it where the stack holds it: what `settingsFrom` names. */
    private fun layerOf(id: Int): CueLayerDto? =
        startLayers[id] ?: DaoCueLayer.findById(id)?.takeIf { it.cue.project.id == project.id }?.toDto()

    /** A cue of this project, in this stack or not: what a copy's source may be (P5). */
    private fun projectCueOf(cueId: Int, problem: (String) -> Unit): DaoCue? {
        val cue = DaoCue.findById(cueId) ?: return null.also { problem("The source cue has gone") }
        return cue.takeIf { it.project.id == project.id } ?: null.also { problem("The source cue is not a cue of this project") }
    }

    // ── The press ─────────────────────────────────────────────────────────────────────────────────

    /**
     * [record] pressed on [targets] in [cue], written only when the press lands on the arm the op
     * asked for: an on press over a cell already on, or an off press over one already off, leaves
     * the cue as it is.
     */
    private fun press(cue: DaoCue, record: PressedRecord.Found, targets: List<CueTargetDto>, on: Boolean, settings: CueLayerDto?, problem: (String) -> Unit) {
        paletteOf(record)?.let { palette ->
            pressRows(cue, record as PressedRecord.Palette, palette, targets, on, problem)
            return
        }
        val layers = layersOf(cue)
        val decided = decide(record, targets, layers, settings, problem) ?: return
        val result = decided.result
        if ((result is LayerPress.Result.Applied) != on) return
        if (result is LayerPress.Result.Applied) noteReleased(cue, layers, result.layers, record.source, decided.arriving.targets)
        write(cue, result.layers)
    }

    /**
     * A value palette's press as the cue's reference rows (palette-references plan D13), written on the
     * arm the op asked for — either, when [on] is null. [refusal] names a problem with the arm it took.
     * Answers what it wrote, or null when it wrote nothing.
     */
    private fun pressRows(
        cue: DaoCue,
        record: PressedRecord.Palette,
        palette: PaletteSnapshot,
        targets: List<CueTargetDto>,
        on: Boolean?,
        problem: (String) -> Unit,
        refusal: (applied: Boolean) -> String? = { null },
    ): CueReferencePress.Result? {
        if (targets.isEmpty() && record.generic) return null.also { problem("This palette needs a selection to press onto") }
        val pressed = pressValuePaletteInCue(palette, targets, rowsOf(cue), layersOf(cue), references, rules, coverage)
        val result = pressed.rows
        if (on != null && result.applied != on) return null
        refusal(result.applied)?.let { message ->
            problem(message)
            return null
        }
        touch(cue)
        writeCueChildren(cue, attributeAssignments = result.rows, layers = pressed.layers, registry = registry)
        for (uuid in result.released) {
            val other = paletteInProject(project.id, uuid) ?: continue
            released += TimelineReleasedDto(cue.id.value, LayerSource.palette(other.id.value, other.uuid, other.name).toDto(), result.targets)
        }
        return result
    }

    /** The value palette [record] is, or null for a Look, an FX palette or one not loaded. */
    private fun paletteOf(record: PressedRecord.Found): PaletteSnapshot? =
        if (record is PressedRecord.Palette) valuePalette(record.source.uuid) else null

    /**
     * Whether [cue] fills [record]'s cell of [target]: a layer of it ([fills]), or — for a value
     * palette — a reference row to it on [target], or on any target for its own heads.
     */
    private fun fills(cue: DaoCue, layers: List<CueLayerDto>, record: PressedRecord.Found, target: CueTargetDto?): Boolean {
        if (layers.any { it.fills(record, target) }) return true
        val palette = paletteOf(record) ?: return false
        val value = PaletteReferences.valueOf(palette.paletteUuid)
        return rowsOf(cue).any { it.value == value && (target == null || (it.targetType == target.type && it.targetKey == target.key)) }
    }

    private fun rowsOf(cue: DaoCue): List<CueAttributeAssignmentDto> = cue.attributeAssignmentsInOrder().map { it.toDto() }

    private fun decide(
        record: PressedRecord.Found,
        targets: List<CueTargetDto>,
        layers: List<CueLayerDto>,
        settings: CueLayerDto?,
        problem: (String) -> Unit,
    ): CueLayerPressDecision.Decided? =
        when (val decision = decideCueLayerPress(record, targets, null, layers, rules, coverage, settings)) {
            is CueLayerPressDecision.Refused -> null.also { problem(decision.message) }
            is CueLayerPressDecision.Decided -> decision
        }

    /** Every other record whose layers the press narrowed or dropped, named on the pressed [targets]. */
    private fun noteReleased(cue: DaoCue, before: List<CueLayerDto>, after: List<CueLayerDto>, pressed: LayerSource, targets: List<CueTargetDto>) {
        val kept = after.mapNotNull { layer -> layer.id?.let { it to layer.targets } }.toMap()
        val sources = before
            .filter { it.source?.uuid != pressed.uuid.toString() && it.id != null && kept[it.id] != it.targets }
            .mapNotNull { it.source }
            .distinctBy { it.uuid }
        for (source in sources) released += TimelineReleasedDto(cue.id.value, source, targets)
    }

    // ── Reads and writes ──────────────────────────────────────────────────────────────────────────

    private fun cueOf(cueId: Int, problem: (String) -> Unit): DaoCue? {
        if (cueId !in cueIds) return null.also { problem("Its cue has no entry in this stack") }
        return DaoCue.findById(cueId) ?: null.also { problem("Its cue has gone") }
    }

    private fun recordOf(source: TimelineSourceRef, problem: (String) -> Unit): PressedRecord.Found? {
        val read = when (source.kind.uppercase()) {
            "LOOK" -> readPressedRecord(project, null, source.id)
            "PALETTE" -> readPressedRecord(project, source.id, null)
            else -> return null.also { problem("source.kind must be LOOK or PALETTE, not '${source.kind}'") }
        }
        return when (read) {
            is PressedRecord.Missing -> null.also { problem(read.message) }
            is PressedRecord.Found -> read
        }
    }

    /**
     * A cell's target: a palette's as named, checked. A Look lands whole (absolute-looks plan D1), so
     * its cell names none, and one naming a target is refused (`LOOK_LAYER_TARGETED`).
     */
    private fun cellTargetOf(record: PressedRecord.Found, target: CueTargetDto?, problem: (String) -> Unit): CueTargetDto? {
        if (target == null) return null
        if (record is PressedRecord.Look) return null.also { problem(lookLayerTargetedMessage("target")) }
        if (TargetRef.ofOrNull(target.type, target.key) == null) {
            return null.also { problem("A layer's target must be a fixture or a group: ${target.type}:${target.key}") }
        }
        return target
    }

    private fun uuidOf(raw: String, field: String, problem: (String) -> Unit): UUID? =
        runCatching { UUID.fromString(raw) }.getOrNull() ?: null.also { problem("$field must be a uuid") }

    /** The effect of [cue] whose uuid is [raw]. */
    private fun fxRowOf(cue: DaoCue, raw: String, problem: (String) -> Unit): DaoCueAdHocFxEntity? {
        val uuid = uuidOf(raw, "fxUuid", problem) ?: return null
        return cue.adHocFxInOrder().firstOrNull { it.uuid == uuid }
            ?: null.also { problem("fxUuid names no effect of its cue") }
    }

    /** The row a cue's cell in an effect column shows: its first effect with that signature. */
    private fun columnRowOf(cueId: Int, fxKey: CueFxKey): DaoCueAdHocFxEntity? =
        DaoCue.findById(cueId)?.adHocFxInOrder()?.firstOrNull { it.fxKey == fxKey }

    /**
     * P3: a run key names one effect in a cue, so a write may not make two of its effects share one.
     * A key two already shared as the batch found the cue — an older archive's — is not this op's.
     */
    private fun runKeyCollision(cueId: Int): String? {
        val shared = sharedKeysOf(cueId).firstOrNull { it !in sharedBefore[cueId].orEmpty() } ?: return null
        return "cue $cueId would hold run key $shared on two effects — a run key names one effect in a cue"
    }

    private fun sharedKeysOf(cueId: Int): Set<UUID> =
        DaoCue.findById(cueId)?.adHocFxInOrder().orEmpty().mapNotNull { it.runUuid }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    private fun elementUuidOf(raw: String, problem: (String) -> Unit): UUID? {
        val uuid = runCatching { UUID.fromString(raw) }.getOrNull()
        if (uuid == null || uuid !in elements) return null.also { problem("elementUuid names no stage element in this project") }
        return uuid
    }

    private fun layersOf(cue: DaoCue): List<CueLayerDto> = cue.layersInOrder().mapNotNull { it.toDto() }

    /** Remember [cue] as the batch found it, the first time an op writes it. */
    private fun touch(cue: DaoCue) {
        val id = cue.id.value
        opTouched += id
        if (id in before) return
        before[id] = snapshotOf(cue)
        if (copiesState) applyBefore[id] = buildCueApplyData(cue, null)
        sharedBefore[id] = sharedKeysOf(id)
        if (isHeld(id)) stageBefore[id] = cue.stageContent()
    }

    private fun write(cue: DaoCue, layers: List<CueLayerDto>) {
        touch(cue)
        writeCueChildren(cue, layers = layers.mapIndexed { index, layer -> layer.copy(sortOrder = index) }, registry = registry)
    }

    private fun writeScenery(cue: DaoCue, index: Int, items: List<JsonElement>, uuids: List<UUID?>, problem: (String) -> Unit) {
        val found = mutableListOf<String>()
        val writes = parseSceneryList(items, elements, SceneryOwnerKind.CUE, "ops[$index].scenery", found)
        if (found.isNotEmpty()) return found.forEach(problem)
        touch(cue)
        replaceCueScenery(cue, writes, uuids)
    }

    // ── A layer's fields ──────────────────────────────────────────────────────────────────────────

    /** [layer] with [fields] applied — the cue editor's Looks-tab fields — every problem in [found]. */
    private fun withFields(layer: CueLayerDto, fields: JsonObject, found: MutableList<String>): CueLayerDto {
        var out = layer
        for ((key, value) in fields) {
            val primitive = value as? JsonPrimitive
            val isNull = value is JsonNull
            when (key) {
                "enabled", "stomp" -> {
                    val flag = primitive?.takeIf { !it.isString }?.booleanOrNull
                    if (flag == null) found += "fields.$key must be true or false"
                    else out = if (key == "enabled") out.copy(enabled = flag) else out.copy(stomp = flag)
                }
                "amount" -> {
                    val amount = primitive?.takeIf { !it.isString }?.doubleOrNull
                    if (amount == null || amount !in 0.0..1.0) found += "fields.amount must be between 0 and 1"
                    else out = out.copy(amount = amount)
                }
                "blendMode" -> {
                    val blend = primitive?.takeIf { it.isString }?.contentOrNull
                    val refusal = blend?.let { FxSpecCoercion.Strict.problem(blendMode = it) }
                    when {
                        blend == null -> found += "fields.blendMode must be a blend mode"
                        refusal != null -> found += "fields.blendMode: $refusal"
                        else -> out = out.copy(blendMode = blend)
                    }
                }
                "attributeMask" -> {
                    val names = primitive?.takeIf { it.isString }?.contentOrNull?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
                    when {
                        isNull -> out = out.copy(attributeMask = null)
                        names == null -> found += "fields.attributeMask must be a mask or null"
                        else -> try {
                            out = out.copy(attributeMask = parseFamilies(names)?.toAttributeMask())
                        } catch (e: IllegalArgumentException) {
                            found += "fields.attributeMask: ${e.message}"
                        }
                    }
                }
                "delayMs", "intervalMs", "randomWindowMs" -> {
                    val ms = primitive?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 }
                    when {
                        !isNull && ms == null -> found += "fields.$key must be a whole number of milliseconds, 0 or more, or null"
                        key == "delayMs" -> out = out.copy(delayMs = ms)
                        key == "intervalMs" -> out = out.copy(intervalMs = ms)
                        else -> out = out.copy(randomWindowMs = ms)
                    }
                }
                "speedMasterUuid", "rateSpeedMasterUuid" -> {
                    val uuid = primitive?.takeIf { it.isString }?.contentOrNull?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    when {
                        !isNull && (uuid == null || uuid !in masters) -> found += "fields.$key names no speed master in this project"
                        key == "speedMasterUuid" -> out = out.copy(speedMasterUuid = uuid?.toString())
                        else -> out = out.copy(rateSpeedMasterUuid = uuid?.toString())
                    }
                }
                else -> found += "fields: unknown field '$key' (known: ${LAYER_FIELDS.joinToString()})"
            }
        }
        return out
    }

    private companion object {
        val RESTORED_SCENERY_KEYS = setOf("elementUuid", "state", "transitionMs")
        val OP_KINDS = listOf(
            "layerOn", "layerOff", "layerPress", "layerSettings", "replace", "fxOn", "fxOff", "breakRun", "joinRun",
            "scenerySet", "sceneryClear", "transitionSet", "transitionClear", "transitionStretch", "transitionShape", "transitionCopy",
            "restore", "stateCopy", "stateSet", "stateClear",
        )
        val LAYER_FIELDS = listOf(
            "enabled", "amount", "blendMode", "attributeMask", "stomp",
            "delayMs", "intervalMs", "randomWindowMs", "speedMasterUuid", "rateSpeedMasterUuid",
        )
    }
}

/** A cue's layers, effects, scenery, own rows, transition, fade and curve as one value — what `before` carries and `restore` puts back. Must run inside a transaction. */
private fun snapshotOf(cue: DaoCue) = TimelineCueSnapshotDto(
    cueId = cue.id.value,
    layers = cue.layersInOrder().mapNotNull { it.toDto() },
    adHocFx = cue.adHocFxInOrder().map { it.toDto() },
    scenery = cueSceneryOf(cue.id).map { it.toDto() },
    attributeAssignments = cue.attributeAssignmentsInOrder().map { it.toDto().copy(uuid = it.uuid.toString()) },
    transition = cue.transition,
    fadeDurationMs = cue.fadeDuration?.toMillis(),
    fadeCurve = EasingCurve.ofStored(cue.fadeCurve),
)

/** A stored change back in a scenery list's item shape, its uuid beside it. */
private fun sceneryItemOf(change: SceneryChangeDto): JsonObject = JsonObject(
    buildMap {
        put("uuid", JsonPrimitive(change.uuid))
        put("elementUuid", JsonPrimitive(change.elementUuid))
        put("state", change.state)
        change.transitionMs?.let { put("transitionMs", JsonPrimitive(it)) }
    },
)

/** Whether this layer applies [record]. */
private fun CueLayerDto.isOf(record: PressedRecord.Found): Boolean =
    source?.kind == record.source.kind.name && source.id == record.source.id

/**
 * Whether this layer fills [record]'s cell of [target]: any layer of a Look, which lands whole; a
 * palette's naming [target], or naming none for its own heads (§3.2).
 */
private fun CueLayerDto.fills(record: PressedRecord.Found, target: CueTargetDto?): Boolean =
    isOf(record) && (record is PressedRecord.Look || if (target == null) targets.isEmpty() else target in targets)

/** The op bodies are decoded strictly, so a misspelled field is named rather than ignored. */
private val OP_JSON = Json {
    ignoreUnknownKeys = false
    explicitNulls = false
}

@Resource("/edit")
internal data class CueStackTimelineEditResource(val parent: CueStackTimelineResource)

@Serializable
internal data class TimelineEditRequest(
    val ops: List<JsonObject>,
    val dryRun: Boolean = false,
    /** The cues the window has open, which the answer holds whole where the batch changed them. */
    val open: List<Int> = emptyList(),
)

/** A Look or a palette, as the Timeline names one: `LOOK` or `PALETTE`, and its id. */
@Serializable
internal data class TimelineSourceRef(val kind: String, val id: Int)

/** A Look or palette column's cell: the record, and the one target it is on — none for its own heads. */
@Serializable
internal data class TimelineCellRef(val source: TimelineSourceRef, val target: CueTargetDto? = null)

@Serializable
internal data class LayerOnOp(val cueId: Int, val source: TimelineSourceRef, val target: CueTargetDto? = null, val settingsFrom: Int? = null)

@Serializable
internal data class LayerOffOp(val cueId: Int, val source: TimelineSourceRef, val target: CueTargetDto? = null)

/** The cue editor's press: [targets] and [families] as `POST …/layers/press` takes them. */
@Serializable
internal data class LayerPressOp(
    val cueId: Int,
    val source: TimelineSourceRef,
    val targets: List<CueTargetDto> = emptyList(),
    val families: List<String>? = null,
)

/** One layer's fields: the layer by [layerId] or by its [cell]; [settingsFrom] a project layer whose settings it takes, [fields] over them. */
@Serializable
internal data class LayerSettingsOp(
    val cueId: Int,
    val layerId: Int? = null,
    val cell: TimelineCellRef? = null,
    val fields: JsonObject? = null,
    val settingsFrom: Int? = null,
)

@Serializable
internal data class ReplaceOp(val cueIds: List<Int>, val from: TimelineCellRef, val to: TimelineCellRef, val keepSettings: Boolean = true)

/**
 * [target] puts the copy on another fixture, group or selection; [newRun] gives it a fresh run key on
 * its own. [effect], in place of [fromFxUuid], is a fresh effect with its own target.
 */
@Serializable
internal data class FxOnOp(
    val cueId: Int,
    val fromFxUuid: String? = null,
    val target: CueTargetDto? = null,
    val newRun: Boolean = false,
    val effect: CueAdHocFxDto? = null,
)

/** An effect cell: the cue, its effect row's uuid, and — for a cue placed twice — the entry whose cell it is. */
@Serializable
internal data class FxCellOp(val cueId: Int, val fxUuid: String, val entryId: Int? = null)

@Serializable
internal data class ScenerySetOp(
    val cueId: Int,
    val elementUuid: String,
    val state: JsonObject? = null,
    val transitionMs: Long? = null,
    /** A stored change to copy: its cue, any of the project's, and its element. */
    val from: SceneryRefDto? = null,
)

@Serializable
internal data class SceneryRefDto(val cueId: Int, val elementUuid: String)

@Serializable
internal data class SceneryClearOp(val cueId: Int, val elementUuid: String)

/**
 * [lanes] as a cue write takes them, each only the fields to write. [entryId] and [fromEntryId] say which GO
 * a dry run's length is for: the cue's first place, from the entry above, unless given.
 */
@Serializable
internal data class TransitionSetOp(val cueId: Int, val lanes: JsonElement, val entryId: Int? = null, val fromEntryId: Int? = null)

/** The lane of [kind] and [target]; with [kind] alone the kind's own, with [target] alone all of its, with neither every one. */
@Serializable
internal data class TransitionClearOp(
    val cueId: Int,
    val kind: TransitionKind? = null,
    val target: CueTargetDto? = null,
    val entryId: Int? = null,
    val fromEntryId: Int? = null,
)

/** Going to [entryId], else the cue's first place, from [fromEntryId], else the entry above, is to take [toMs]. */
@Serializable
internal data class TransitionStretchOp(val cueId: Int, val toMs: Long, val entryId: Int? = null, val fromEntryId: Int? = null)

/** The lanes of [shape], a [TransitionShape], in place of the cue's. */
@Serializable
internal data class TransitionShapeOp(val cueId: Int, val shape: String, val entryId: Int? = null, val fromEntryId: Int? = null)

/** [fromCueId]'s lanes, fade and curve given to each of [cueIds], any cues of the project. */
@Serializable
internal data class TransitionCopyOp(val fromCueId: Int, val cueIds: List<Int>)

@Serializable
internal data class RestoreOp(
    val cueId: Int,
    val layers: List<CueLayerDto>,
    val adHocFx: List<CueAdHocFxDto>,
    val scenery: List<JsonObject>,
    /** The cue's own rows, which a value palette's press writes (palette-references plan D13); absent leaves them. */
    val attributeAssignments: List<CueAttributeAssignmentDto>? = null,
    /** The cue's transition lanes; absent leaves them. */
    val transition: JsonElement? = null,
    /** The cue's fade; absent leaves it, and `null` is a snap. */
    val fadeDurationMs: Long? = null,
    /** Absent leaves the cue's. */
    val fadeCurve: EasingCurve? = null,
)

@Serializable
internal data class TimelineEditProblem(
    /** The op's index in the batch. */
    val op: Int,
    val message: String,
)

@Serializable
internal data class TimelineEditRefusal(val error: String, val code: String, val problems: List<TimelineEditProblem>)

@Serializable
internal data class TimelineEditResponse(
    /** The cues the batch changed, in the order it first wrote them. */
    val changed: List<Int>,
    /** Each press's knock-on: another record taken off the pressed targets in that cue (D5). */
    val released: List<TimelineReleasedDto>,
    /** Each changed cue as the batch found it — what Undo sends back as a `restore`. */
    val before: List<TimelineCueSnapshotDto>,
    /** The held cues whose stage content changed: marked edited since GO. */
    val edited: List<Int>,
    /** Each `stateCopy`'s outcome, in op order. */
    val states: List<TimelineStateDto> = emptyList(),
    /** Each `layerPress`'s arm, in op order. */
    val presses: List<TimelinePressDto> = emptyList(),
    /** On a dry run, how long each transition the ops name would take. */
    val transitions: List<TimelineTransitionDto> = emptyList(),
    /** What the changed cues hold now; null for a dry run and a batch that changed nothing. */
    val after: StackCuesDto? = null,
)

/** Which arm a `layerPress` took — `applied` or `removed` — and, for a value palette, what it left out (palette-references plan D14). */
@Serializable
internal data class TimelinePressDto(
    val op: Int,
    val action: String,
    val omitted: List<String> = emptyList(),
    val notCovered: List<String> = emptyList(),
)

@Serializable
internal data class TimelineReleasedDto(val cueId: Int, val source: LayerSourceDto, val targets: List<CueTargetDto>)

@Serializable
internal data class TimelineCueSnapshotDto(
    val cueId: Int,
    val layers: List<CueLayerDto>,
    val adHocFx: List<CueAdHocFxDto>,
    val scenery: List<SceneryChangeDto>,
    val attributeAssignments: List<CueAttributeAssignmentDto> = emptyList(),
    val transition: List<TransitionLaneDto>,
    val fadeDurationMs: Long?,
    val fadeCurve: EasingCurve,
)

/** On a dry run, how long going to a cue its ops name would take, from [fromEntryId], or from nothing. */
@Serializable
internal data class TimelineTransitionDto(val cueId: Int, val entryId: Int, val fromEntryId: Int?, val lengthMs: Long)
