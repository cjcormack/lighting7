package uk.me.cormack.lighting7.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fx.group.SpreadOrder
import uk.me.cormack.lighting7.fx.toEasingCurveParam
import kotlin.math.roundToLong

// A cue's transition: its lanes, each an exception to the cue's own fade and curve for one kind of
// change and, optionally, one group or fixture within it. Stored whole on the cue as
// `cues.transition`. They are the lanes of the cue being gone to.

/** What a [TransitionLaneDto] times. */
@Serializable
enum class TransitionKind { UP, DOWN, COLOUR, POSITION, BEAM, FX_IN, FX_OUT }

/** The way a Colour lane crosses: straight, or round the colour wheel by the shorter or the longer way. */
@Serializable
enum class ColourPath { STRAIGHT, SHORT, LONG }

/** When a lane's stepped settings, such as a gobo or a colour wheel, change. */
@Serializable
enum class SettingsAt { START, HALF, END }

/** One lane. An absent field is inherited from a wider lane, else from the cue. */
@Serializable
data class TransitionLaneDto(
    val kind: TransitionKind,
    /** The group or fixture the lane is for; absent is everything of its [kind]. */
    val target: CueTargetDto? = null,
    /** How long after the GO the lane starts. */
    val startMs: Long? = null,
    /** How long the lane takes; 0 lands at its start. */
    val timeMs: Long? = null,
    val curve: EasingCurve? = null,
    /** How much later each head starts than the one before it in [order]. */
    val perHeadMs: Long? = null,
    /** A [SpreadOrder] name, one of [TransitionLimits.ORDERS]. */
    val order: String? = null,
    val colourPath: ColourPath? = null,
    val settingsAt: SettingsAt? = null,
) {
    /** Whether no field is set, so that the lane says nothing. */
    val isBlank: Boolean get() = this == TransitionLaneDto(kind, target)
}

/** When a kind's changes run in a cue's transition from the one above it, for the Fade cell's picture. */
@Serializable
data class TransitionSpanDto(val kind: TransitionKind, val startMs: Long, val endMs: Long)

object TransitionLimits {
    const val MAX_LANES = 64
    const val MAX_START_MS = 600_000L
    const val MAX_TIME_MS = 600_000L
    const val MAX_PER_HEAD_MS = 60_000L

    /** What a stretch rounds each time to. */
    const val STRETCH_STEP_MS = 10L

    /** Every Order that starts its heads one after another. */
    val ORDERS: List<String> = SpreadOrder.availableOrders - setOf("PING_PONG", "UNIFIED")
}

/** How long a transition may be stretched to take. */
val STRETCH_TO_MS: LongRange = TransitionLimits.STRETCH_STEP_MS..TransitionLimits.MAX_START_MS + TransitionLimits.MAX_TIME_MS

const val CODE_TRANSITION_INVALID = "TRANSITION_INVALID"

/** A refused `transition`, naming every problem. */
class TransitionInvalid(val problems: List<String>) : IllegalArgumentException(problems.joinToString("; "))

private val LANE_FIELDS =
    setOf("kind", "target", "startMs", "timeMs", "curve", "perHeadMs", "order", "colourPath", "settingsAt")
private val TARGET_FIELDS = setOf("type", "key")
private val FX_KINDS = setOf(TransitionKind.FX_IN, TransitionKind.FX_OUT)
private val SETTINGS_KINDS = setOf(TransitionKind.COLOUR, TransitionKind.BEAM)

/**
 * A cue write's `transition`, the whole list, or every problem at once (400 `TRANSITION_INVALID`).
 * Absent keeps [stored]; `null` clears it. A lane with no field set is left out, and a target the
 * rig lacks is kept.
 */
fun parseTransition(raw: JsonElement?, stored: List<TransitionLaneDto>): Result<List<TransitionLaneDto>> {
    if (raw == null) return Result.success(stored)
    if (raw is JsonNull) return Result.success(emptyList())
    val items = raw as? JsonArray
        ?: return Result.failure(TransitionInvalid(listOf("transition must be an array of lanes: send [] to clear it")))
    val problems = mutableListOf<String>()
    val lanes = mutableListOf<TransitionLaneDto>()
    items.forEachIndexed { index, item ->
        val at = "transition[$index]"
        val lane = parseTransitionLane(item, at, problems) ?: return@forEachIndexed
        if (lane.isBlank) return@forEachIndexed
        if (lanes.any { it.sameLane(lane) }) problems += "$at is a second ${lane.label()} lane: a cue has one for each kind and target"
        lanes += lane
    }
    if (lanes.size > TransitionLimits.MAX_LANES) problems += "a cue may have at most ${TransitionLimits.MAX_LANES} lanes, not ${lanes.size}"
    return if (problems.isEmpty()) Result.success(lanes) else Result.failure(TransitionInvalid(problems))
}

/**
 * [stored] with each lane of a `transitionSet` op's [raw] list written over the one of its kind and target:
 * a field given is set, `null` clears it, and one absent stays. A lane left with nothing set goes. Every
 * problem at once.
 */
fun editTransition(raw: JsonElement, stored: List<TransitionLaneDto>): Result<List<TransitionLaneDto>> {
    val items = (raw as? JsonArray)?.takeIf { it.isNotEmpty() }
        ?: return Result.failure(TransitionInvalid(listOf("lanes must be an array of at least one lane")))
    val problems = mutableListOf<String>()
    val named = mutableListOf<TransitionLaneDto>()
    val lanes = stored.toMutableList()
    items.forEachIndexed { index, item ->
        val lane = parseTransitionLane(item, "lanes[$index]", problems) ?: return@forEachIndexed
        if (named.any { it.sameLane(lane) }) problems += "lanes[$index] is a second ${lane.label()} lane: name each once"
        named += lane
        val at = lanes.indexOfFirst { it.sameLane(lane) }
        val merged = (if (at >= 0) lanes[at] else TransitionLaneDto(lane.kind, lane.target)).withFields(lane, (item as JsonObject).keys)
        if (at >= 0) lanes[at] = merged else lanes += merged
    }
    lanes.removeAll { it.isBlank }
    if (lanes.size > TransitionLimits.MAX_LANES) problems += "a cue may have at most ${TransitionLimits.MAX_LANES} lanes, not ${lanes.size}"
    return if (problems.isEmpty()) Result.success(lanes) else Result.failure(TransitionInvalid(problems))
}

private fun TransitionLaneDto.withFields(from: TransitionLaneDto, fields: Set<String>) = TransitionLaneDto(
    kind = kind,
    target = target,
    startMs = if ("startMs" in fields) from.startMs else startMs,
    timeMs = if ("timeMs" in fields) from.timeMs else timeMs,
    curve = if ("curve" in fields) from.curve else curve,
    perHeadMs = if ("perHeadMs" in fields) from.perHeadMs else perHeadMs,
    order = if ("order" in fields) from.order else order,
    colourPath = if ("colourPath" in fields) from.colourPath else colourPath,
    settingsAt = if ("settingsAt" in fields) from.settingsAt else settingsAt,
)

/** This lane with every time scaled by [ratio], each to the nearest [TransitionLimits.STRETCH_STEP_MS]. */
fun TransitionLaneDto.stretched(ratio: Double): TransitionLaneDto = copy(
    startMs = startMs?.stretchedBy(ratio),
    timeMs = timeMs?.stretchedBy(ratio),
    perHeadMs = perHeadMs?.stretchedBy(ratio),
)

fun Long.stretchedBy(ratio: Double): Long =
    (this * ratio / TransitionLimits.STRETCH_STEP_MS).roundToLong() * TransitionLimits.STRETCH_STEP_MS

/** Whether every time is one a lane may have. */
val TransitionLaneDto.isInLimits: Boolean
    get() = (startMs ?: 0) <= TransitionLimits.MAX_START_MS &&
        (timeMs ?: 0) <= TransitionLimits.MAX_TIME_MS &&
        (perHeadMs ?: 0) <= TransitionLimits.MAX_PER_HEAD_MS

/** An archived cue's lanes, each one that breaks a rule left out and named to [dropped]. */
fun readTransition(raw: List<JsonElement>, dropped: (String) -> Unit): List<TransitionLaneDto> {
    val lanes = mutableListOf<TransitionLaneDto>()
    raw.forEachIndexed { index, item ->
        val at = "transition[$index]"
        val problems = mutableListOf<String>()
        val lane = parseTransitionLane(item, at, problems)
        when {
            lane == null -> dropped(problems.joinToString("; "))
            lane.isBlank -> dropped("$at sets nothing")
            lanes.any { it.sameLane(lane) } -> dropped("$at is a second ${lane.label()} lane")
            lanes.size == TransitionLimits.MAX_LANES -> dropped("$at is past the ${TransitionLimits.MAX_LANES} lanes a cue may have")
            else -> lanes += lane
        }
    }
    return lanes
}

/** Whether [other] has the same kind and target, which a cue may have only once. */
fun TransitionLaneDto.sameLane(other: TransitionLaneDto): Boolean = kind == other.kind && target == other.target

private fun TransitionLaneDto.label(): String = kind.name + (target?.let { " ${it.type} '${it.key}'" } ?: "")

/** One lane, or null with every problem added to [problems], each prefixed by [at]. */
private fun parseTransitionLane(raw: JsonElement, at: String, problems: MutableList<String>): TransitionLaneDto? {
    val body = raw as? JsonObject ?: run { problems += "$at must be an object"; return null }
    val before = problems.size
    val unknown = body.keys - LANE_FIELDS
    if (unknown.isNotEmpty()) problems += "$at has no field ${unknown.sorted().joinToString()}"

    fun present(field: String): JsonElement? = body[field]?.takeIf { it !is JsonNull }

    fun <T> choice(field: String, names: List<String>, read: (String) -> T?): T? {
        val value = present(field) ?: return null
        val name = (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        return name?.let { read(it.trim().uppercase()) }
            ?: run { problems += "$at.$field must be one of ${names.joinToString()}, not $value"; null }
    }

    fun ms(field: String, max: Long): Long? {
        val value = present(field) ?: return null
        return (value as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it in 0..max }
            ?: run { problems += "$at.$field must be a whole number of ms from 0 to $max, not $value"; null }
    }

    val kind = choice("kind", TransitionKind.entries.map { it.name }) { name -> TransitionKind.entries.firstOrNull { it.name == name } }
    if (present("kind") == null) problems += "$at.kind is required: one of ${TransitionKind.entries.joinToString()}"
    val lane = TransitionLaneDto(
        kind = kind ?: TransitionKind.UP,
        target = present("target")?.let { parseLaneTarget(it, "$at.target", problems) },
        startMs = ms("startMs", TransitionLimits.MAX_START_MS),
        timeMs = ms("timeMs", TransitionLimits.MAX_TIME_MS),
        curve = choice("curve", EasingCurve.entries.map { it.name }) { it.toEasingCurveParam() },
        perHeadMs = ms("perHeadMs", TransitionLimits.MAX_PER_HEAD_MS),
        order = choice("order", TransitionLimits.ORDERS) { name -> name.takeIf { it in TransitionLimits.ORDERS } },
        colourPath = choice("colourPath", ColourPath.entries.map { it.name }) { name -> ColourPath.entries.firstOrNull { it.name == name } },
        settingsAt = choice("settingsAt", SettingsAt.entries.map { it.name }) { name -> SettingsAt.entries.firstOrNull { it.name == name } },
    )
    if (kind != null) {
        if (kind in FX_KINDS) {
            for (field in listOf("perHeadMs", "order")) if (present(field) != null) problems += "$at.$field is not for a $kind lane"
        }
        if (kind != TransitionKind.COLOUR && present("colourPath") != null) problems += "$at.colourPath is for a COLOUR lane only"
        if (kind !in SETTINGS_KINDS && present("settingsAt") != null) problems += "$at.settingsAt is for a COLOUR or BEAM lane only"
    }
    return lane.takeIf { problems.size == before }
}

/** The group or fixture [raw] names, trimmed as it is stored, or null after a problem. */
internal fun parseLaneTarget(raw: JsonElement, at: String, problems: MutableList<String>): CueTargetDto? {
    val body = raw as? JsonObject
    fun text(field: String) = (body?.get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
    val type = text("type")
    val key = text("key")
    val unknown = body?.keys.orEmpty() - TARGET_FIELDS
    if (unknown.isNotEmpty()) problems += "$at has no field ${unknown.sorted().joinToString()}"
    if (key.isEmpty() || TargetRef.ofOrNull(type, key) == null) {
        problems += "$at must name a group or a fixture as {type, key}, not $raw"
        return null
    }
    return CueTargetDto(type, key)
}
