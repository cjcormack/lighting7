package uk.me.cormack.lighting7.routes

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fx.cueGoLabel
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.TransitionShape
import uk.me.cormack.lighting7.models.entriesOf
import uk.me.cormack.lighting7.models.entrySlotsOf
import uk.me.cormack.lighting7.models.sameLane
import uk.me.cormack.lighting7.show.Fixtures
import java.math.BigDecimal

// What the show history calls an edit of a cue's transition: *Q13: Colour starts at 1.5s*.

private val TRANSITION_OPS = setOf("transitionSet", "transitionClear", "transitionStretch", "transitionShape")

private val KIND_WORDS = mapOf(
    TransitionKind.UP to "Intensity up",
    TransitionKind.DOWN to "Intensity down",
    TransitionKind.COLOUR to "Colour",
    TransitionKind.POSITION to "Position",
    TransitionKind.BEAM to "Beam",
    TransitionKind.FX_IN to "FX in",
    TransitionKind.FX_OUT to "FX out",
)

/**
 * The label of a batch of [ops] that changed one cue's transition and nothing else, or copied one cue's timing to
 * others, [before] being the changed cues as it found them; null for any other batch. Must run inside the batch's transaction.
 */
internal fun transitionEditLabel(fixtures: Fixtures, stack: DaoCueStack, ops: List<JsonObject>, before: List<TimelineCueSnapshotDto>): String? {
    val names = ops.map { (it["op"] as? JsonPrimitive)?.contentOrNull }
    ops.singleOrNull()?.takeIf { names.single() == "transitionCopy" }?.let { return copyLabel(stack, it, before) }
    if (names.any { it !in TRANSITION_OPS }) return null
    val found = before.singleOrNull() ?: return null
    val cue = DaoCue.findById(found.cueId) ?: return null
    fun lastOf(op: String, field: String) = (ops.last { (it["op"] as? JsonPrimitive)?.contentOrNull == op }[field] as? JsonPrimitive)?.contentOrNull
    val what = when {
        "transitionStretch" in names -> "Stretched to ${secondsOf(lastOf("transitionStretch", "toMs")?.toLongOrNull() ?: return null)}"
        names.last() == "transitionShape" -> TransitionShape.ofOrNull(lastOf("transitionShape", "shape").orEmpty())?.label ?: return null
        else -> lanesChanged(found.transition, cue.transition) { target ->
            if (target.type == "group") target.key
            else runCatching { fixtures.untypedGroupableFixture(target.key) }.getOrNull()?.displayName ?: target.key
        }
    }
    return "${goLabel(stack, cue)}: $what"
}

private fun copyLabel(stack: DaoCueStack, op: JsonObject, before: List<TimelineCueSnapshotDto>): String? {
    if (before.isEmpty()) return null
    val from = (op["fromCueId"] as? JsonPrimitive)?.intOrNull?.let(DaoCue::findById) ?: return null
    val to = before.singleOrNull()?.let { DaoCue.findById(it.cueId) }?.let { goLabel(stack, it) } ?: "${before.size} cues"
    return "Copied timing from ${goLabel(stack, from)} to $to"
}

/** [cue] by its number in [stack], else at its first place in the show. */
private fun goLabel(stack: DaoCueStack, cue: DaoCue): String {
    val cueId = cue.id.value
    return cueGoLabel(entriesOf(stack).firstOrNull { it.cueId == cueId } ?: entrySlotsOf(listOf(cueId))[cueId]?.firstOrNull()?.entry, cue)
}

private fun lanesChanged(before: List<TransitionLaneDto>, after: List<TransitionLaneDto>, nameOf: (CueTargetDto) -> String): String {
    fun List<TransitionLaneDto>.like(lane: TransitionLaneDto) = firstOrNull { it.sameLane(lane) }
    val changed = (before + after.filter { before.like(it) == null }).filter { before.like(it) != after.like(it) }
    val lane = changed.singleOrNull()
        ?: return if (after.isEmpty()) "Every lane uses the cue's" else "${changed.size} lanes changed"
    val name = KIND_WORDS.getValue(lane.kind) + lane.target?.let { " · ${nameOf(it)}" }.orEmpty()
    val now = after.like(lane) ?: return "$name uses the cue's"
    return "$name ${fieldsChanged(before.like(lane) ?: TransitionLaneDto(lane.kind, lane.target), now)}"
}

private fun fieldsChanged(old: TransitionLaneDto, now: TransitionLaneDto): String {
    val starts = old.startMs != now.startMs
    val takes = old.timeMs != now.timeMs
    if (starts && takes && now.startMs != null && now.timeMs != null) {
        return "runs from ${secondsOf(now.startMs)} to ${secondsOf(now.startMs + now.timeMs)}"
    }
    return listOfNotNull(
        if (!starts) null else now.startMs?.let { "starts at ${secondsOf(it)}" } ?: "uses the cue's start",
        if (!takes) null else now.timeMs?.let { "takes ${secondsOf(it)}" } ?: "uses the cue's time",
        if (old.curve == now.curve) null else now.curve?.let { "is on ${wordsOf(it)}" } ?: "uses the cue's curve",
        if (old.settingsAt == now.settingsAt) null else when (now.settingsAt) {
            SettingsAt.START -> "changes settings at the start"
            SettingsAt.HALF -> "changes settings half way"
            SettingsAt.END -> "changes settings at the end"
            null -> "changes settings with the cue"
        },
        if (old.perHeadMs == now.perHeadMs) null else when (val later = now.perHeadMs) {
            null -> "uses the cue's time between heads"
            0L -> "starts every head together"
            else -> "starts each head ${secondsOf(later)} later"
        },
        if (old.order == now.order) null else now.order?.let { "goes in ${orderWords(it)} order" } ?: "goes in the cue's order",
        if (old.colourPath == now.colourPath) null else when (now.colourPath) {
            ColourPath.STRAIGHT -> "crosses straight"
            ColourPath.SHORT -> "crosses round the wheel"
            ColourPath.LONG -> "crosses the other way round the wheel"
            null -> "crosses colours as the cue does"
        },
    ).joinToString(", ").ifEmpty { "changed" }
}

/** An order as its menu names it: *Centre out*. */
private fun orderWords(order: String): String =
    if (order == "POSITIONAL") "Position" else order.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

/** A curve as its menu names it: *Sine In/Out*. */
private fun wordsOf(curve: EasingCurve): String = when (curve) {
    EasingCurve.STEP -> "Step at End"
    EasingCurve.STEP_HALF -> "Step at Half"
    else -> curve.name.split('_').joinToString(" ") { word -> word.lowercase().replaceFirstChar { it.uppercase() } }.replace("In Out", "In/Out")
}

/** `5s`, `1.5s`, `0.25s`. */
private fun secondsOf(ms: Long): String = BigDecimal.valueOf(ms, 3).stripTrailingZeros().toPlainString() + "s"
