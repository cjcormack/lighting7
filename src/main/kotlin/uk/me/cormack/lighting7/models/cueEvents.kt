package uk.me.cormack.lighting7.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.dao.IntEntity
import org.jetbrains.exposed.v1.dao.IntEntityClass
import org.jetbrains.exposed.v1.javatime.duration
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import uk.me.cormack.lighting7.fixture.FixtureTriggers
import uk.me.cormack.lighting7.fixture.TriggerSpec
import java.time.Duration
import java.util.UUID

// ─── Cue events (stage-view plan session 9, D15, D16) ───────────────────────────────────────────
//
// A **cue event** fires one one-shot trigger — a cannon's tube — a fixed time after GO into its cue.
// It is the cannons' door into a show, and it is deliberately unlike everything else a cue carries:
//
// - it fires on GO **into this cue only** — never tracked, so GO TO a later cue fires nothing, and
//   never previewed, so Next GO fires nothing;
// - it fires only while the desk is **armed** — unarmed, the GO goes and the event is skipped,
//   logged and announced, never queued for later;
// - it is not a channel value: nothing composes, crossfades or records it.
//
// Firing is `state/EffectsService.kt`'s; this file is the record. One row per (cue, patch, trigger):
// a tube fires once per cue. A row naming no patch and no trigger is **all loaded tubes** (pyro plan
// D8), resolved when it fires; a cue holds at most one, which the write doors enforce, since the
// unique index takes nulls as distinct. The patch is a foreign key here and a uuid in sync; deleting a
// patch or a cue sweeps its events ([deleteCueEventsForPatches], [deleteCueEvents]).

object DaoCueEvents : IntIdTable("cue_events") {
    val cue = reference("cue_id", DaoCues)
    /** Null, with [trigger], for all loaded tubes. */
    val patch = optReference("patch_id", DaoFixturePatches)
    /** The trigger's name on its fixture type (`output1`), as `@FixtureTrigger` declares it. */
    val trigger = varchar("trigger", 64).nullable()
    /** How long after GO it fires. Nanoseconds on disk. */
    val offset = duration("offset")
    val sortOrder = integer("sort_order").default(0)
    val uuid = javaUUID("uuid").autoGenerate()

    init {
        uniqueIndex(cue, patch, trigger)
        check(TUBE_OR_ALL_CHECK) { (patch.isNull() and trigger.isNull()) or (patch.isNotNull() and trigger.isNotNull()) }
    }

    const val TUBE_OR_ALL_CHECK = "cue_event_tube_or_all"
}

class DaoCueEvent(id: EntityID<Int>) : IntEntity(id) {
    companion object : IntEntityClass<DaoCueEvent>(DaoCueEvents)

    var cue by DaoCue referencedOn DaoCueEvents.cue
    var patch by DaoFixturePatch optionalReferencedOn DaoCueEvents.patch
    var trigger by DaoCueEvents.trigger
    val allLoaded: Boolean get() = patch == null
    var offset by DaoCueEvents.offset
    var sortOrder by DaoCueEvents.sortOrder
    var uuid by DaoCueEvents.uuid
}

/** The longest an event may wait after GO: ten minutes, far past any curtain call. */
val MAX_CUE_EVENT_OFFSET: Duration = Duration.ofMinutes(10)

/** One patch as an event write checks it. */
class CueEventPatchInfo(
    val id: Int,
    val uuid: UUID,
    val key: String,
    val name: String,
    val triggers: List<TriggerSpec>,
)

/** An event that has passed [parseCueEventList]: one tube, or with [patch] and [trigger] null, all loaded tubes. */
data class CueEventWrite(
    val patch: CueEventPatchInfo?,
    val trigger: TriggerSpec?,
    val offset: Duration,
) {
    val allLoaded: Boolean get() = patch == null
}

/** The project's patches as an event write checks them, by id. Must run inside a transaction. */
fun cueEventPatchesOf(project: DaoProject): Map<Int, CueEventPatchInfo> {
    val rig = RigScope.of(project)
    return rig.patches().associate { p ->
        p.id.value to CueEventPatchInfo(p.id.value, p.uuid, p.key, rig.nameOf(p), FixtureTriggers.specsForTypeKey(p.fixtureTypeKey))
    }
}

/**
 * A whole event list in the REST shape — `[{patchId, trigger, offsetMs}]` — checked against the
 * project's [patches], every problem at once. A patch must carry triggers and [trigger] must be one
 * of them, by name (`output1`) or by label (`A`); a tube named twice is a problem, since it fires
 * once. `patchId: null` (or `all: true`) with no trigger is all loaded tubes, at most once a cue,
 * and refused on a rig with no trigger unless [storedAll]: the cue already holds one, which a re-save
 * keeps. [where] prefixes every message.
 */
fun parseCueEventList(
    items: List<JsonElement>,
    patches: Map<Int, CueEventPatchInfo>,
    where: String,
    problems: MutableList<String>,
    storedAll: Boolean = false,
): List<CueEventWrite> = parseEvents(items, patches, where, problems, REST_KEYS, storedAll, targetOf = { obj, at ->
    val all = allFlag(obj, at, problems)
    val raw = obj["patchId"]
    when {
        raw is JsonNull || (raw == null && all == true) ->
            if (all == false) { problems += "$at: a null patchId is all loaded tubes, but all is false"; null } else EventTarget.All
        raw == null -> { problems += "$at.patchId is required: a patch id, or null for all loaded tubes"; null }
        all == true -> { problems += "$at names a patch, so it is not all loaded tubes"; null }
        else -> {
            val id = (raw as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            when {
                id == null -> { problems += "$at.patchId must be a patch id"; null }
                else -> patches[id]?.let { EventTarget.Tube(it) } ?: run { problems += "$at.patchId names no patch in this project"; null }
            }
        }
    }
}) offset@{ obj, label ->
    val raw = obj["offsetMs"]?.takeIf { it !is JsonNull } ?: return@offset Duration.ZERO
    val ms = (raw as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    when {
        ms == null -> { problems += "$label.offsetMs must be a whole number of milliseconds"; null }
        ms < 0 || ms > MAX_CUE_EVENT_OFFSET.toMillis() ->
            { problems += "$label.offsetMs must be between 0 and ${MAX_CUE_EVENT_OFFSET.toMillis()}"; null }
        else -> Duration.ofMillis(ms)
    }
}

/**
 * An event list in the MCP tools' shape — `[{fixture, trigger, offsetSeconds?}]`, the fixture by
 * **key** or display name, or `{all: true, offsetSeconds?}` for all loaded tubes — checked exactly
 * as [parseCueEventList] checks the REST shape.
 */
fun parseToolCueEventList(
    items: List<JsonElement>,
    patches: Map<Int, CueEventPatchInfo>,
    where: String,
    problems: MutableList<String>,
    storedAll: Boolean = false,
): List<CueEventWrite> {
    val byKey = patches.values.associateBy { it.key.lowercase() }
    val byName = patches.values.associateBy { it.name.lowercase() }
    return parseEvents(items, patches, where, problems, TOOL_KEYS, storedAll, targetOf = { obj, at ->
        val ref = (obj["fixture"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
        val all = allFlag(obj, at, problems)
        val allInvalid = all == null && obj["all"].let { it != null && it !is JsonNull }
        when {
            all == true ->
                if (obj["fixture"].let { it != null && it !is JsonNull }) { problems += "$at: all loaded tubes names no fixture"; null } else EventTarget.All
            ref.isNullOrEmpty() && allInvalid -> null
            ref.isNullOrEmpty() -> { problems += "$at.fixture is required: a patched fixture's key, or all: true for all loaded tubes"; null }
            else -> (byKey[ref.lowercase()] ?: byName[ref.lowercase()])?.let { EventTarget.Tube(it) } ?: run {
                val cannons = patches.values.filter { it.triggers.isNotEmpty() }.map { it.key }.sorted()
                problems += "$at: no patched fixture '$ref' (fixtures with triggers: ${cannons.joinToString().ifEmpty { "none" }})"
                null
            }
        }
    }) offset@{ obj, label ->
        val raw = obj["offsetSeconds"]?.takeIf { it !is JsonNull } ?: return@offset Duration.ZERO
        val seconds = (raw as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
        when {
            seconds == null -> { problems += "$label.offsetSeconds must be a number"; null }
            seconds < 0 || seconds * 1000 > MAX_CUE_EVENT_OFFSET.toMillis() ->
                { problems += "$label.offsetSeconds must be between 0 and ${MAX_CUE_EVENT_OFFSET.seconds}"; null }
            else -> Duration.ofMillis(Math.round(seconds * 1000))
        }
    }
}

private val REST_KEYS = setOf("patchId", "trigger", "offsetMs", "all", "uuid", "sortOrder", "patchUuid", "fixtureKey", "fixtureName", "triggerLabel")
private val TOOL_KEYS = setOf("fixture", "trigger", "offsetSeconds", "all")

/** What one event names: a tube's patch, or all loaded tubes. */
private sealed interface EventTarget {
    data object All : EventTarget
    data class Tube(val patch: CueEventPatchInfo) : EventTarget
}

/** An item's `all`: true, false, or null when absent; anything else is a problem and reads as null. */
private fun allFlag(obj: JsonObject, at: String, problems: MutableList<String>): Boolean? {
    val raw = obj["all"]?.takeIf { it !is JsonNull } ?: return null
    return (raw as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        ?: run { problems += "$at.all must be true or false"; null }
}

private fun parseEvents(
    items: List<JsonElement>,
    patches: Map<Int, CueEventPatchInfo>,
    where: String,
    problems: MutableList<String>,
    known: Set<String>,
    storedAll: Boolean,
    targetOf: (JsonObject, String) -> EventTarget?,
    offsetOf: (JsonObject, String) -> Duration?,
): List<CueEventWrite> {
    val out = mutableListOf<CueEventWrite>()
    val seen = mutableSetOf<Pair<Int, String>>()
    var allAt: String? = null
    items.forEachIndexed { i, raw ->
        val at = "$where[$i]"
        val obj = raw as? JsonObject ?: run { problems += "$at must be an object"; return@forEachIndexed }
        for (key in obj.keys) {
            if (key !in known) problems += "$at: unknown field '$key' (known: ${known.sorted().joinToString()})"
        }
        val before = problems.size
        val triggerRef = (obj["trigger"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
        when (val target = targetOf(obj, at)) {
            null -> offsetOf(obj, at)
            EventTarget.All -> {
                val label = "$at (all loaded tubes)"
                if (obj["trigger"].let { it != null && it !is JsonNull }) problems += "$label names no trigger: it fires every tube holding a cartridge"
                if (!storedAll && patches.values.none { it.triggers.isNotEmpty() }) problems += "$label: no fixture in this rig has a one-shot trigger"
                allAt?.let { problems += "$label repeats $it: a cue fires all loaded tubes once" } ?: run { allAt = at }
                val offset = offsetOf(obj, label)
                if (problems.size == before && offset != null) out += CueEventWrite(null, null, offset)
            }
            is EventTarget.Tube -> {
                val patch = target.patch
                val label = "$at ('${patch.name}')"
                val trigger = when {
                    patch.triggers.isEmpty() -> { problems += "$label has no one-shot trigger to fire"; null }
                    triggerRef.isNullOrEmpty() -> {
                        problems += "$label.trigger is required: one of ${patch.triggers.joinToString { "'${it.name}' (${it.label})" }}"
                        null
                    }
                    else -> patch.triggers.firstOrNull { it.name.equals(triggerRef, ignoreCase = true) || it.label.equals(triggerRef, ignoreCase = true) }
                        ?: run {
                            problems += "$label.trigger '$triggerRef' is not one of its triggers (${patch.triggers.joinToString { "'${it.name}' (${it.label})" }})"
                            null
                        }
                }
                if (trigger != null && !seen.add(patch.id to trigger.name)) {
                    problems += "$label fires ${trigger.label} twice: a tube fires once per cue"
                }
                val offset = offsetOf(obj, label)
                if (problems.size == before && trigger != null && offset != null) out += CueEventWrite(patch, trigger, offset)
            }
        }
    }
    return out
}

// ─── The wire ────────────────────────────────────────────────────────────────────────────────

/**
 * One cue event on the wire, as `CueDetails.events` carries it and `PUT cues/{id}/events` answers it.
 * All loaded tubes ([all]) names no patch and no trigger, so every field about the tube is null.
 */
@Serializable
data class CueEventDto(
    val uuid: String,
    val all: Boolean,
    val patchId: Int?,
    val patchUuid: String?,
    val fixtureKey: String?,
    val fixtureName: String?,
    val trigger: String?,
    /** The trigger's short name (`A`), or the stored name again when the type no longer declares it. */
    val triggerLabel: String?,
    val offsetMs: Long,
    val sortOrder: Int,
)

@Serializable
data class CueEventListRequest(val events: List<JsonElement>? = null)

/** [rig] is the cue's project's: a venue fixture's name there is the show's (`RigScope.nameOf`). */
internal fun DaoCueEvent.toDto(rig: RigScope): CueEventDto {
    val p = patch
    val trigger = trigger
    val spec = p?.let { FixtureTriggers.specsForTypeKey(it.fixtureTypeKey).firstOrNull { s -> s.name == trigger } }
    return CueEventDto(
        uuid = uuid.toString(),
        all = p == null,
        patchId = p?.id?.value,
        patchUuid = p?.uuid?.toString(),
        fixtureKey = p?.key,
        fixtureName = p?.let { rig.nameOf(it) },
        trigger = trigger,
        triggerLabel = spec?.label ?: trigger,
        offsetMs = offset.toMillis(),
        sortOrder = sortOrder,
    )
}

fun cueEventsOf(cueId: EntityID<Int>): List<DaoCueEvent> =
    DaoCueEvent.find { DaoCueEvents.cue eq cueId }.sortedWith(compareBy({ it.sortOrder }, { it.id.value }))

/** Whether [cueId] holds an all loaded tubes event. */
fun cueHoldsAllLoaded(cueId: EntityID<Int>): Boolean =
    !DaoCueEvent.find { (DaoCueEvents.cue eq cueId) and DaoCueEvents.patch.isNull() }.empty()

/**
 * Replace [cue]'s whole event list, keeping the row — and so the uuid — of a tube the list names
 * again, and of all loaded tubes when the list keeps it, so re-saving an unchanged list exports
 * byte-for-byte as before. Must run inside a transaction.
 */
fun replaceCueEvents(cue: DaoCue, writes: List<CueEventWrite>) {
    val existing = DaoCueEvent.find { DaoCueEvents.cue eq cue.id }.associateBy { it.patch?.id?.value to it.trigger }
    val kept = writes.map { it.patch?.id to it.trigger?.name }.toSet()
    existing.filterKeys { it !in kept }.values.forEach { it.delete() }
    writes.forEachIndexed { i, w ->
        val row = existing[w.patch?.id to w.trigger?.name] ?: DaoCueEvent.new {
            this.cue = cue
            this.patch = w.patch?.let { DaoFixturePatch[it.id] }
            this.trigger = w.trigger?.name
            this.offset = w.offset
        }
        row.offset = w.offset
        row.sortOrder = i
    }
}

/** A cue's events, swept with the cue. Not part of `deleteCueChildren` or `writeCueChildren`: a contents edit never touches them. */
fun deleteCueEvents(cueId: EntityID<Int>): Int = DaoCueEvents.deleteWhere { DaoCueEvents.cue eq cueId }

/** Every event naming [patchIds], swept with the patch — a plain FK with no cascade. */
fun deleteCueEventsForPatches(patchIds: Collection<EntityID<Int>>): Int {
    if (patchIds.isEmpty()) return 0
    return DaoCueEvents.deleteWhere { DaoCueEvents.patch inList patchIds }
}
