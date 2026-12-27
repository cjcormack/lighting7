package uk.me.cormack.lighting7.testsupport

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import uk.me.cormack.lighting7.sync.RESTORABLE_FOLDERS
import uk.me.cormack.lighting7.sync.RecordFolders
import uk.me.cormack.lighting7.sync.RecordHasher
import uk.me.cormack.lighting7.sync.RecordImage
import uk.me.cormack.lighting7.sync.RecordKey
import uk.me.cormack.lighting7.sync.canonicalEncode
import uk.me.cormack.lighting7.sync.canonicalJson

/**
 * [key] and every record of the restorable folders that names it, and so on, as a delete takes them:
 * a prompt book's anchors and notes too, which name no book.
 */
internal fun withDependents(all: Map<RecordKey, RecordImage>, key: RecordKey): Set<RecordKey> {
    val taken = linkedSetOf(key)
    do {
        val names = taken.map { it.uuid.toString() }
        val book = taken.any { it.tableName == RecordFolders.PROMPT_BOOKS }
        val grown = all.filter { (k, image) ->
            k !in taken && k.tableName in RESTORABLE_FOLDERS &&
                (names.any { image.json.contains(it) } || (book && k.tableName in RecordFolders.PROMPT_BOOK_CHILDREN))
        }.keys
        taken += grown
    } while (grown.isNotEmpty())
    return taken
}

/** Embedded children a record may lose without becoming one the importer refuses. */
private val EMBEDDED = setOf("rows", "fx", "scenery", "events", "columns", "members", "extraPlacements")

/**
 * [image] of [folder] with one of its own fields moved — a name, a label, an order, or the field a
 * record of its kind is edited by — and its first embedded list emptied.
 */
internal fun edited(folder: String, image: RecordImage): RecordImage {
    val obj = canonicalJson.parseToJsonElement(image.json).jsonObject
    val next = LinkedHashMap<String, JsonElement>(obj)
    val text = listOf("name", "displayName", "title", "label", "notes", "description", "scriptFileName", "text")
        .firstOrNull { obj[it] is JsonPrimitive && (obj[it] as JsonPrimitive).isString }
    fun number(field: String) = (obj[field] as? JsonPrimitive)?.longOrNull ?: 0
    when {
        folder == RecordFolders.UNIVERSE_CONFIGS -> next["subnet"] = JsonPrimitive(number("subnet") + 9)
        folder == RecordFolders.PARKED_CHANNELS -> next["value"] = JsonPrimitive((number("value") + 1) % 256)
        folder == RecordFolders.SHOW_PARK_RELEASES -> next["channel"] = JsonPrimitive(500)
        // *Keep mine*: the venue's value taken as the override's base.
        folder == RecordFolders.SHOW_OVERRIDES -> next["base"] = obj.getValue("value")
        folder == RecordFolders.SHOW_COLOURS -> next["colour"] = JsonPrimitive(if ((obj["colour"] as? JsonPrimitive)?.content == "red") "blue" else "red")
        folder == RecordFolders.PROMPT_BOOK_ANNOTATIONS -> next["text"] = JsonPrimitive(((obj["text"] as? JsonPrimitive)?.content ?: "") + " (edited)")
        folder == RecordFolders.SHOW_GROUP_ORDERS -> next["members"] = JsonArray((obj.getValue("members") as JsonArray).reversed())
        folder == RecordFolders.SURFACE_JOBS -> next["items"] = JsonPrimitive("[null]")
        folder == RecordFolders.SHOW_RUNS -> next["showReport"] = JsonPrimitive("(edited)")
        text != null -> next[text] = JsonPrimitive((obj[text] as JsonPrimitive).content + " (edited)")
        obj["ordinal"] is JsonPrimitive -> next["ordinal"] = JsonPrimitive(((obj["ordinal"] as JsonPrimitive).content.toDouble()) + 0.25)
        // Canonical JSON leaves a default out, so an order of 0 is no field at all.
        else -> (if (obj["slotIndex"] is JsonPrimitive) "slotIndex" else "sortOrder").let { field ->
            next[field] = JsonPrimitive(((obj[field] as? JsonPrimitive)?.longOrNull ?: 0) + 70)
        }
    }
    if (folder != RecordFolders.SHOW_GROUP_ORDERS) {
        obj.entries.firstOrNull { it.key in EMBEDDED && (it.value as? JsonArray)?.isNotEmpty() == true }?.let { next.remove(it.key) }
    }
    val json = canonicalEncode(JsonElement.serializer(), JsonObject(next))
    return RecordImage(json, image.rowId, RecordHasher.sha256Hex(json))
}
