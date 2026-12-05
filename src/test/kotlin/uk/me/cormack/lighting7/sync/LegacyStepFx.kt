package uk.me.cormack.lighting7.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The folders whose records hold FX. */
internal val STEP_FX_FOLDERS = setOf("looks", "palettes", "cueAdHocFx")

/**
 * A frozen archive's record from before v62 as today's import exports it: each Colour Cycle with no
 * unit counts per step over its literal colours (database step 19, beat-timing plan D13). Only the
 * frozen archives' shape, a `colours` list of literals, is read.
 */
internal fun perStepRecord(folder: String, json: String): String {
    if (folder !in STEP_FX_FOLDERS) return json
    val record = canonicalJson.parseToJsonElement(json).jsonObject
    fun fx(element: JsonElement): JsonElement {
        val fx = element as? JsonObject ?: return element
        if (fx["fxType"]?.jsonPrimitive?.content != "ColourCycle" || "cycleUnit" in fx) return fx
        val colours = fx.getValue("parameters").jsonObject.getValue("colours").jsonPrimitive.content
            .split(",").count { it.isNotBlank() }
        val cycle = fx.getValue("cycle").jsonPrimitive.double
        return JsonObject(fx + mapOf("cycle" to JsonPrimitive(cycle / colours), "cycleUnit" to JsonPrimitive("STEP")))
    }
    val out = when (folder) {
        "cueAdHocFx" -> fx(record)
        else -> JsonObject(
            record.mapValues { (key, value) ->
                if (key != "fx") value else if (value is JsonArray) JsonArray(value.map(::fx)) else fx(value)
            },
        )
    }
    return if (out == record) json else canonicalEncode(JsonElement.serializer(), out)
}
