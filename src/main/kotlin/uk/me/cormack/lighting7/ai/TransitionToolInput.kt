package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TransitionInvalid
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.TransitionLimits
import uk.me.cormack.lighting7.models.editTransition
import uk.me.cormack.lighting7.models.parseTransition
import kotlin.math.roundToLong

// A cue's transition lanes as the tools take and answer them: the desk's own shape, times in seconds.

/** A lane's times by the tools' name, with the desk's name and longest. */
private val SECONDS_FIELDS: Map<String, Pair<String, Long>> = linkedMapOf(
    "startSeconds" to ("startMs" to TransitionLimits.MAX_START_MS),
    "timeSeconds" to ("timeMs" to TransitionLimits.MAX_TIME_MS),
    "perHeadSeconds" to ("perHeadMs" to TransitionLimits.MAX_PER_HEAD_MS),
)

private val MS_FIELDS: Set<String> = SECONDS_FIELDS.values.mapTo(HashSet()) { it.first }

internal const val TRANSITION_NOTE =
    "A lane times one kind of change apart from the cue's fade, for everything of that kind, or for one group or fixture (target). " +
        "A field left out is the wider lane's, else the cue's own. perHeadSeconds starts each head that much later than the one before it, in order. " +
        "The transition lasts until its last lane ends."

/** A group or a fixture; without one, everything of the kind. */
private val laneTargetSchema: JsonObject = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") {
        putJsonObject("type") { put("type", "string"); putJsonArray("enum") { add("group"); add("fixture") } }
        putJsonObject("key") { put("type", "string") }
    }
    putJsonArray("required") { add("type"); add("key") }
    put("description", "The group or fixture it is for. Leave it out for everything of the kind.")
}

private val laneKindSchema: JsonObject = buildJsonObject {
    put("type", "string")
    putJsonArray("enum") { TransitionKind.entries.forEach { add(it.name) } }
    put("description", "UP and DOWN are intensity rising and falling; FX_IN and FX_OUT the effects that come and go.")
}

/** Which lanes `set_cue_transition` takes away, as `TransitionClearOp` names them. */
internal val transitionClearSchema: JsonObject = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") { put("kind", laneKindSchema); put("target", laneTargetSchema) }
}

internal val transitionLaneSchema: JsonObject = buildJsonObject {
    fun nullable(type: String) = JsonArray(listOf(JsonPrimitive(type), JsonPrimitive("null")))
    put("type", "object")
    putJsonObject("properties") {
        put("kind", laneKindSchema)
        put("target", laneTargetSchema)
        putJsonObject("startSeconds") { put("type", nullable("number")); put("description", "Seconds after the GO it starts, 0–600.") }
        putJsonObject("timeSeconds") { put("type", nullable("number")); put("description", "Seconds it takes, 0–600; 0 lands at its start.") }
        putJsonObject("curve") { put("type", nullable("string")); put("description", "An EasingCurve name: LINEAR, SINE_IN_OUT, QUAD_IN, …") }
        putJsonObject("perHeadSeconds") { put("type", nullable("number")); put("description", "Seconds between one head and the next, 0–60. Not for FX_IN or FX_OUT.") }
        putJsonObject("order") {
            put("type", nullable("string"))
            put("description", "The order heads start in, with perHeadSeconds: ${TransitionLimits.ORDERS.joinToString()}.")
        }
        putJsonObject("colourPath") {
            put("type", nullable("string"))
            put("description", "COLOUR only: ${ColourPath.entries.joinToString()} — straight across, or round the colour wheel by the shorter or longer way.")
        }
        putJsonObject("settingsAt") {
            put("type", nullable("string"))
            put("description", "COLOUR and BEAM only: when stepped settings such as a gobo or a colour wheel change: ${SettingsAt.entries.joinToString()}.")
        }
    }
    putJsonArray("required") { add("kind") }
}

/** A tool's whole `transition`, or every problem at once. Absent and null are no lanes. */
internal fun parseToolTransition(raw: JsonElement?): Result<List<TransitionLaneDto>> =
    if (raw == null || raw is JsonNull) Result.success(emptyList())
    else inMs(raw, "transition") { parseTransition(it, emptyList()) }

/** [stored] with a tool's `lanes` written over them, or every problem at once. */
internal fun editToolTransition(raw: JsonElement, stored: List<TransitionLaneDto>): Result<List<TransitionLaneDto>> =
    inMs(raw, "lanes") { editTransition(it, stored) }

/** [read] given [raw] in the desk's shape, its problems named as the tools name the fields. */
private fun inMs(raw: JsonElement, at: String, read: (JsonElement) -> Result<List<TransitionLaneDto>>): Result<List<TransitionLaneDto>> {
    val items = raw as? JsonArray ?: return Result.failure(TransitionInvalid(listOf("$at must be an array of lanes")))
    val problems = mutableListOf<String>()
    val lanes = JsonArray(
        items.mapIndexed { index, item ->
            val lane = item as? JsonObject ?: return@mapIndexed item
            JsonObject(
                lane.entries.mapNotNull { (field, value) ->
                    if (field in MS_FIELDS) {
                        problems += "$at[$index] has no field $field: times are in seconds"
                        return@mapNotNull null
                    }
                    val (name, max) = SECONDS_FIELDS[field] ?: return@mapNotNull field to value
                    if (value is JsonNull) return@mapNotNull name to value
                    val seconds = (value as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 && it * 1000 <= max }
                    if (seconds == null) problems += "$at[$index].$field must be a number of seconds from 0 to ${max / 1000}, not $value"
                    name to JsonPrimitive(seconds?.let { (it * 1000).roundToLong() } ?: 0L)
                }.toMap(),
            )
        },
    )
    val result = read(lanes)
    val found = (result.exceptionOrNull() as? TransitionInvalid)?.problems.orEmpty()
        .map { problem -> SECONDS_FIELDS.entries.fold(problem) { text, (seconds, ms) -> text.replace(".${ms.first} ", ".$seconds ") } }
    return if (problems.isEmpty() && found.isEmpty()) result else Result.failure(TransitionInvalid(problems + found))
}

/** [lanes] as the tools take them. */
internal fun toolTransition(lanes: List<TransitionLaneDto>): JsonArray = buildJsonArray {
    lanes.forEach { lane ->
        addJsonObject {
            put("kind", lane.kind.name)
            lane.target?.let { putJsonObject("target") { put("type", it.type); put("key", it.key) } }
            lane.startMs?.let { put("startSeconds", it / 1000.0) }
            lane.timeMs?.let { put("timeSeconds", it / 1000.0) }
            lane.curve?.let { put("curve", it.name) }
            lane.perHeadMs?.let { put("perHeadSeconds", it / 1000.0) }
            lane.order?.let { put("order", it) }
            lane.colourPath?.let { put("colourPath", it.name) }
            lane.settingsAt?.let { put("settingsAt", it.name) }
        }
    }
}
