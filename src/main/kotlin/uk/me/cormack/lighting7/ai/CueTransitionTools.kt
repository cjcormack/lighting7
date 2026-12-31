package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fx.CueEntryRef
import uk.me.cormack.lighting7.fx.cueGoLabel
import uk.me.cormack.lighting7.fx.entryAbove
import uk.me.cormack.lighting7.fx.transitionLength
import uk.me.cormack.lighting7.history.historyLabel
import uk.me.cormack.lighting7.history.historyOwnEntry
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.CueTiming
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.MoveInDarkSettings
import uk.me.cormack.lighting7.models.STRETCH_TO_MS
import uk.me.cormack.lighting7.models.TransitionInvalid
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionShape
import uk.me.cormack.lighting7.models.cleared
import uk.me.cormack.lighting7.models.entriesOf
import uk.me.cormack.lighting7.models.entrySlotsOf
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.models.parseLaneTarget
import uk.me.cormack.lighting7.models.shaped
import uk.me.cormack.lighting7.models.stretched
import uk.me.cormack.lighting7.models.timing
import uk.me.cormack.lighting7.routes.CueTransitionDto
import uk.me.cormack.lighting7.routes.TransitionRowDto
import uk.me.cormack.lighting7.routes.TransitionTimesDto
import uk.me.cormack.lighting7.routes.cueTransitionOf
import uk.me.cormack.lighting7.routes.hasTarget
import uk.me.cormack.lighting7.state.State
import kotlin.math.roundToLong

/** `get_cue_transition` and `set_cue_transition`: how a GO into a cue crosses, in the current project. */
internal class CueTransitionTools(private val state: State) {

    fun getCueTransition(input: JsonObject): ToolExecutionResult {
        val cueId = input.integer("cueId") ?: return refused("cueId must be a cue's id (describe_rig lists them)")
        val entryId = input.integer("entryId")
        val fromEntryId = input.integer("fromEntryId")
        for (field in listOf("entryId", "fromEntryId")) {
            if (field in input && input[field] !is JsonNull && input.integer(field) == null) return refused("$field must be an integer")
        }
        val project = state.projectManager.currentProject
        return transaction(state.database) {
            val cue = cueOf(project, cueId) ?: return@transaction refused("No cue $cueId in this project (describe_rig lists them)")
            val places = entrySlotsOf(listOf(cueId))[cueId].orEmpty().map { it.entry }
            val entry = if (entryId == null) places.firstOrNull() else {
                places.firstOrNull { it.id.value == entryId } ?: return@transaction refused("entry $entryId is not a place of cue $cueId")
            }
            if (entry == null && fromEntryId != null) return@transaction refused("Cue $cueId is in no stack, so it is gone to from no entry")
            val read = entry?.let {
                cueTransitionOf(state, project, it.stackId, it.id.value, fromEntryId)
                    ?: return@transaction refused("fromEntryId $fromEntryId is no cue's entry in that stack")
            }
            val timing = cue.timing
            ToolExecutionResult(
                success = true,
                description = "The transition into cue '${cue.name}' (id=$cueId, ${timing.lanes.size} lane(s))",
                result = buildJsonObject {
                    putTiming(cue, timing)
                    if (read != null) putGo(read) else putJsonObject("go") {
                        put("lengthSeconds", transitionLength(state, null, cueId, MoveInDarkSettings.OFF) / 1000.0)
                    }
                }.toString(),
            )
        }
    }

    /**
     * Each cue's timing edited in order — a copy or a shape, then lanes cleared, lanes written, and a stretch — in
     * one transaction, or none where anything is wrong.
     */
    fun setCueTransition(input: JsonObject): ToolExecutionResult {
        val problems = mutableListOf<String>()
        fun given(field: String) = input[field]?.takeIf { it !is JsonNull }

        val cueIds = (given("cueIds") as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { id -> !id.isString }?.intOrNull }
        if (cueIds.isNullOrEmpty() || null in cueIds) problems += "cueIds must be a list of at least one cue's id"
        val copyFrom = given("copyFromCueId")?.let { input.integer("copyFromCueId") ?: null.also { problems += "copyFromCueId must be a cue's id" } }
        val shape = given("shape")?.let { raw ->
            (raw as? JsonPrimitive)?.contentOrNull?.let(TransitionShape::ofOrNull)
                ?: null.also { problems += "shape must be one of ${TransitionShape.entries.joinToString()}, not $raw" }
        }
        if (given("copyFromCueId") != null && given("shape") != null) problems += "give copyFromCueId or shape, not both: each replaces every lane"
        val clear = given("clear")?.let { clearsOf(it, problems) }.orEmpty()
        val lanes = given("lanes")
        // Read once against no lanes, so what is wrong with the lanes is named once and not for every cue.
        if (lanes != null) problems += problemsOf(editToolTransition(lanes, emptyList()))
        val toMs = given("stretchToSeconds")?.let { raw ->
            (raw as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }?.let { (it * 1000).roundToLong() }?.takeIf { it in STRETCH_TO_MS }
                ?: null.also { problems += "stretchToSeconds must be a number of seconds from ${STRETCH_TO_MS.first / 1000.0} to ${STRETCH_TO_MS.last / 1000}, not $raw" }
        }
        if (listOf("copyFromCueId", "shape", "clear", "lanes", "stretchToSeconds").all { given(it) == null }) {
            problems += "give at least one of copyFromCueId, shape, clear, lanes or stretchToSeconds"
        }

        historyOwnEntry()
        val project = state.projectManager.currentProject
        val written = transaction(state.database) {
            val source = copyFrom?.let { cueOf(project, it) ?: null.also { _ -> problems += "copyFromCueId: no cue $it in this project" } }
            val cues = cueIds.orEmpty().filterNotNull().distinct().mapNotNull { id ->
                cueOf(project, id) ?: null.also { problems += "cueIds: no cue $id in this project" }
            }
            if (problems.isNotEmpty()) return@transaction emptyList()
            val copied = source?.timing
            val written = cues.map { cue ->
                fun <T> named(result: Result<T>): T? = result.getOrElse { problems += problemsOf(result).map { "cue ${cue.id.value} ('${cue.name}'): $it" }; null }
                val before = cue.timing
                var timing: CueTiming = copied ?: before
                if (shape != null) timing = named(timing.shaped(shape)) ?: timing
                for ((kind, target) in clear) timing = timing.cleared(kind, target)
                if (lanes != null) timing = named(editToolTransition(lanes, timing.lanes))?.let { timing.copy(lanes = it) } ?: timing
                cue.timing = timing
                if (toMs != null) {
                    timing = named(timing.stretched(lengthOf(cue), toMs)) ?: timing
                    cue.timing = timing
                }
                Written(cue.id.value, cue.name, timing != before, buildJsonObject { putTiming(cue, timing) })
            }
            if (problems.isNotEmpty()) TransactionManager.current().rollback()
            else if (written.any { it.changed }) entryLabel(shape, source, clear.isEmpty() && lanes == null && toMs == null, written)?.let(::historyLabel)
            written
        }
        if (problems.isNotEmpty()) return refused(problems.joinToString("; "))
        val changed = written.count { it.changed }
        if (changed > 0) {
            state.show.fixtures.cueListChanged()
            state.show.fixtures.cueStackListChanged()
        }
        return ToolExecutionResult(
            success = true,
            description = "Set the transition of $changed cue(s)" + if (changed < written.size) " (${written.size - changed} already so)" else "",
            result = buildJsonObject {
                put("changed", changed)
                putJsonArray("cues") { written.forEach { add(it.answer) } }
            }.toString(),
        )
    }

    private class Written(val cueId: Int, val name: String, val changed: Boolean, val answer: JsonObject)

    /** What the history calls a call that only shaped or only copied; null leaves it to name the records. */
    private fun entryLabel(shape: TransitionShape?, source: DaoCue?, alone: Boolean, written: List<Written>): String? {
        if (!alone) return null
        val changed = written.filter { it.changed }
        fun labelOf(cue: DaoCue) = cueGoLabel(entrySlotsOf(listOf(cue.id.value))[cue.id.value]?.firstOrNull()?.entry, cue)
        val one = changed.singleOrNull()?.let { labelOf(DaoCue[it.cueId]) }
        return when {
            shape != null -> if (one != null) "$one: ${shape.label}" else "${shape.label} on ${changed.size} cues"
            source != null -> "Copied timing from ${labelOf(source)} to ${one ?: "${changed.size} cues"}"
            else -> null
        }
    }

    private fun clearsOf(raw: JsonElement, problems: MutableList<String>): List<Pair<TransitionKind?, CueTargetDto?>> {
        val items = raw as? JsonArray ?: return emptyList<Pair<TransitionKind?, CueTargetDto?>>().also { problems += "clear must be a list of {kind, target}: [{}] clears every lane" }
        return items.mapIndexed { index, item ->
            val at = "clear[$index]"
            if (item !is JsonObject) problems += "$at must be an object"
            val body = item as? JsonObject ?: JsonObject(emptyMap())
            val kind = body["kind"]?.takeIf { it !is JsonNull }?.let { value ->
                TransitionKind.entries.firstOrNull { it.name == (value as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase() }
                    ?: null.also { problems += "$at.kind must be one of ${TransitionKind.entries.joinToString()}, not $value" }
            }
            val target = body["target"]?.takeIf { it !is JsonNull }?.let { parseLaneTarget(it, "$at.target", problems) }
            kind to target
        }
    }

    /** How long a GO to [cue] takes at its first place, from the entry above; from nothing where it has no place. */
    private fun lengthOf(cue: DaoCue): Long {
        val entry: DaoCueStackEntry = entrySlotsOf(listOf(cue.id.value))[cue.id.value]?.firstOrNull()?.entry
            ?: return transitionLength(state, null, cue.id.value, MoveInDarkSettings.OFF)
        val ordered = entriesOf(entry.stack).mapNotNull { e -> e.cueId?.let { CueEntryRef(e.id.value, it) } }
        val from = entryAbove(ordered, ordered.indexOfFirst { it.entryId == entry.id.value }, entry.stack.loop)
        return transitionLength(state, from?.cueId, cue.id.value, entry.stack.moveInDarkSettings)
    }

    private fun JsonObjectBuilder.putTiming(cue: DaoCue, timing: CueTiming) {
        put("cueId", cue.id.value)
        put("name", cue.name)
        put("fadeSeconds", (timing.fadeMs ?: 0L) / 1000.0)
        put("fadeCurve", timing.curve)
        put("transition", toolTransition(timing.lanes))
        val missing = timing.lanes.mapNotNull { it.target }.distinct().filterNot { state.show.fixtures.hasTarget(it) }
        if (missing.isNotEmpty()) putJsonArray("unknownTargets") { missing.forEach { add(targetOf(it)) } }
    }

    private fun JsonObjectBuilder.putGo(read: CueTransitionDto) = putJsonObject("go") {
        put("stackId", read.stackId)
        put("entryId", read.entryId)
        read.fromEntryId?.let { put("fromEntryId", it) }
        read.lengthMs?.let { put("lengthSeconds", it / 1000.0) }
        read.followMs?.let { put("followSeconds", it / 1000.0) }
        putJsonArray("kinds") {
            read.kinds.filter { it.own || it.rows.isNotEmpty() }.forEach { kind ->
                addJsonObject {
                    put("kind", kind.kind.name)
                    putTimes(kind.times)
                    if (kind.rows.isNotEmpty()) put("moves", rowsOf(kind.rows))
                }
            }
        }
        if (read.runsOn.isNotEmpty()) putJsonArray("effectsRunningOn") { read.runsOn.forEach { add("${it.name} on ${it.on}") } }
        if (read.scenery.isNotEmpty()) putJsonArray("scenery") {
            read.scenery.forEach { addJsonObject { put("name", it.name); put("timeSeconds", it.timeMs / 1000.0) } }
        }
        if (read.dark.isNotEmpty()) putJsonArray("movesInDark") {
            read.dark.forEach { move ->
                addJsonObject {
                    putJsonArray("heads") { move.heads.forEach { add(it) } }
                    put("startSeconds", move.startMs / 1000.0)
                    put("timeSeconds", move.timeMs / 1000.0)
                    put("for", move.forLabel)
                }
            }
        }
    }

    private fun rowsOf(rows: List<TransitionRowDto>): JsonArray = buildJsonArray {
        rows.forEach { row ->
            addJsonObject {
                put("target", targetOf(row.target))
                if (row.name != row.target.key) put("name", row.name)
                if (row.own) put("ownLane", true)
                if (row.missing) put("missing", true)
                putTimes(row.times)
                if (row.changes.isNotEmpty()) putJsonArray("changes") {
                    row.changes.forEach { change ->
                        addJsonObject {
                            put("attribute", change.attribute)
                            change.from?.let { put("from", it.text) }
                            change.to?.let { put("to", it.text) }
                            put("how", change.how.name)
                            change.atMs?.let { put("atSeconds", it / 1000.0) }
                        }
                    }
                }
                if (row.fx.isNotEmpty()) putJsonArray("effects") { row.fx.forEach { add("${it.name} on ${it.on}") } }
                if (row.rows.isNotEmpty()) put("except", rowsOf(row.rows))
            }
        }
    }

    private fun JsonObjectBuilder.putTimes(times: TransitionTimesDto) {
        put("startSeconds", times.startMs / 1000.0)
        put("timeSeconds", times.timeMs / 1000.0)
        put("curve", times.curve.name)
        if (times.perHeadMs != 0L) {
            put("perHeadSeconds", times.perHeadMs / 1000.0)
            put("order", times.order)
        }
    }

    private fun targetOf(target: CueTargetDto): JsonObject = buildJsonObject { put("type", target.type); put("key", target.key) }

    private fun cueOf(project: DaoProject, cueId: Int): DaoCue? = DaoCue.findById(cueId)?.takeIf { it.project.id == project.id }

    private fun problemsOf(result: Result<*>): List<String> = result.exceptionOrNull()?.let { (it as? TransitionInvalid)?.problems ?: listOf(it.message ?: "refused") }.orEmpty()

    private fun JsonObject.integer(field: String): Int? = (this[field] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun refused(message: String) = ToolExecutionResult(
        success = false,
        description = message,
        result = buildJsonObject { put("error", message) }.toString(),
    )
}

private fun JsonObjectBuilder.integerProp(name: String, description: String) = putJsonObject(name) { put("type", "integer"); put("description", description) }

internal val getCueTransitionTool = ToolDef(
    name = "get_cue_transition",
    description = "Read how a GO into one cue crosses from what was on stage: 'transition' is the cue's own lanes in " +
        "set_cue_transition's shape, beside its fade and curve, and 'go' what the GO does from the entry above — how long it takes in all, and for each " +
        "kind of change when it runs and what it moves, from and to, by group and fixture. Read-only.",
    inputSchema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            integerProp("cueId", "The cue gone to.")
            integerProp("entryId", "Which of its places in a stack. Default its first.")
            integerProp("fromEntryId", "The entry of the same stack to go from. Default the one above.")
        }
        putJsonArray("required") { add("cueId") }
    },
)

internal val setCueTransitionTool = ToolDef(
    name = "set_cue_transition",
    description = "Time the parts of one or more cues' transitions — intensity up and down, colour, position, beam, the effects that come and go — " +
        "apart from the cue's one fade ('change the colour last', 'roll the wash across the heads'). $TRANSITION_NOTE Give any of these, applied to every cue in cueIds in this order: " +
        "copyFromCueId or shape, then clear, lanes and stretchToSeconds. Name every cue in one call: it is one step to undo. " +
        "Nothing is written if any cue would be refused. A stored write: nothing on stage changes until a GO into the cue. Answers each cue's lanes as stored, with unknownTargets for a group or fixture the rig lacks.",
    inputSchema = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("cueIds") {
                put("type", "array")
                putJsonObject("items") { put("type", "integer") }
                put("description", "The cues to time, in any stack or none.")
            }
            integerProp("copyFromCueId", "Give the cues this one's lanes, fade and curve.")
            putJsonObject("shape") {
                put("type", "string")
                putJsonArray("enum") { TransitionShape.entries.forEach { add(it.name) } }
                put(
                    "description",
                    "Replace the cue's lanes with a ready-made set worked out over its own fade (over ${TransitionShape.SNAP_FADE_MS / 1000} s on a cue that snaps): " +
                        "LEAD_WITH_POSITION moves heads first, then colour and intensity; OUT_THEN_IN takes the old look out before the new one comes up; " +
                        "COLOUR_LAST changes colour as the rest finishes; ROLL_ACROSS_HEADS starts the heads one after another.",
                )
            }
            putJsonObject("clear") {
                put("type", "array")
                put("items", transitionClearSchema)
                put("description", "Lanes to take away, so they use the cue's fade: {kind} for a kind's own lane, {kind, target} for one group's or fixture's, {target} for all of its lanes, {} for every lane.")
            }
            putJsonObject("lanes") {
                put("type", "array")
                put("items", transitionLaneSchema)
                put("description", "Lanes to write over the cue's: a field given is set, null clears it, and one left out keeps what is stored. Other lanes stay.")
            }
            putJsonObject("stretchToSeconds") {
                put("type", "number")
                put("description", "Scale every lane and the fade so that going to the cue from the entry above, at its first place, takes this long in all.")
            }
        }
        putJsonArray("required") { add("cueIds") }
    },
)
