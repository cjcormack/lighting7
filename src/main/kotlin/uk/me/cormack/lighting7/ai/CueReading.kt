package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fx.ElementMode
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.PaletteAttribute
import uk.me.cormack.lighting7.fx.familyMasterUuidFor
import uk.me.cormack.lighting7.models.CueAdHocFxDto
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.CueLayerDto
import uk.me.cormack.lighting7.models.CueMoveInDarkMode
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.LayerSourceDto
import uk.me.cormack.lighting7.models.speedMasterRefsOf
import uk.me.cormack.lighting7.routes.CueDetails
import uk.me.cormack.lighting7.routes.cookedCue
import uk.me.cormack.lighting7.routes.toCueDetails
import uk.me.cormack.lighting7.state.State

/**
 * `get_cue` (moving-head-fx plan D16): one cue of the current project read through the GET route's
 * reading (`toCueDetails`) and answered in `create_cue`'s shapes, so the answer's `cue` is
 * `create_cue`'s arguments for the same cue. Where it sits — its stacks, numbers and follows — is
 * beside it, as `entries`, since a place belongs to the stack rather than the cue.
 *
 * A stored value is a literal DMX reading; `values` gives it back in the tools' grammar as the
 * literal it resolves to on the same head: a level as `dmx:`, a position as `pos:` about DMX 128,
 * a colour as its hex with its emitters, a palette reference as itself.
 */
internal class CueReading(private val state: State) {

    fun getCue(input: JsonObject): ToolExecutionResult {
        val cueId = (input["cueId"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: return refused("cueId must be a cue's id (describe_rig lists them)")
        val project = state.projectManager.currentProject
        val (details, refs) = transaction(state.database) {
            val cue = DaoCue.findById(cueId)?.takeIf { it.project.id == project.id } ?: return@transaction null
            cue.toCueDetails(isCurrentProject = true, state.show.fixtures, references = state.show.paletteReferences) to
                speedMasterRefsOf(cue.project)
        } ?: return refused("No cue $cueId in this project (describe_rig lists them)")
        val masters = refs.mapTo(HashSet()) { it.uuid }
        val masterOne = refs.firstOrNull { it.index == 1 }?.uuid
        val notCarried = mutableListOf<String>()
        val answer = buildJsonObject {
            put("cueId", details.id)
            details.uuid?.let { put("uuid", it) }
            put("cue", cueArguments(details, masters, masterOne, notCarried))
            putJsonArray("entries") {
                details.entries.forEach { entry ->
                    addJsonObject {
                        put("stackId", entry.stackId)
                        put("stackName", entry.stackName)
                        put("entryId", entry.entryId)
                        entry.cueNumber?.let { put("number", it) }
                        if (entry.autoAdvance) entry.autoAdvanceDelayMs?.let { put("followSeconds", it / 1000.0) }
                    }
                }
            }
            putCovered(project, cueId)
            if (notCarried.isNotEmpty()) putJsonArray("notCarried") { notCarried.forEach { add(it) } }
        }
        val places = details.entries.joinToString { e -> e.stackName + (e.cueNumber?.let { " Q$it" } ?: "") }
        return ToolExecutionResult(
            success = true,
            description = "Cue '${details.name}' (id=${details.id}, ${details.layers.size} layers, " +
                "${details.attributeAssignments.size} values, ${details.adHocFx.size} ad-hoc FX)" +
                (if (places.isEmpty()) ", loose" else " at $places"),
            result = answer.toString(),
        )
    }

    /** `covered`: each head's own value that sits over another, and what the head goes back to without it. */
    private fun JsonObjectBuilder.putCovered(project: DaoProject, cueId: Int) {
        val covered = cookedCue(state, project, cueId)?.rows.orEmpty().filter { it.covers != null || it.coversRow != null }
        if (covered.isEmpty()) return
        putJsonArray("covered") {
            for (row in covered) {
                addJsonObject {
                    put("targetKey", row.targetKey)
                    put("attribute", row.attribute)
                    put("value", toolValueOf(row.attribute, row.value))
                    val ownRow = row.coversRow
                    if (ownRow != null) {
                        putJsonObject("covers") {
                            putJsonObject("target") {
                                put("type", ownRow.targetType)
                                put("key", ownRow.targetKey)
                            }
                            put("value", toolValueOf(row.attribute, ownRow.value))
                        }
                    } else {
                        row.covers?.let { put("covers", coveredLayerJson(it.layerId, it.layerSource, toolValueOf(row.attribute, it.value))) }
                    }
                }
            }
        }
    }

    private fun cueArguments(
        cue: CueDetails,
        masters: Set<String>,
        masterOne: String?,
        notCarried: MutableList<String>,
    ): JsonObject = buildJsonObject {
        put("name", cue.name)
        cue.notes?.let { put("notes", it) }
        cue.fadeDurationMs?.let { ms ->
            val seconds = ms / 1000.0
            if (seconds <= MAX_CUE_SECONDS) put("fadeSeconds", seconds)
            else notCarried += "fadeSeconds: a fade of $seconds s, over the ${MAX_CUE_SECONDS.toInt()} s create_cue takes"
        }
        if (cue.fadeCurve != EasingCurve.LINEAR.name) put("fadeCurve", cue.fadeCurve)
        if (cue.transition.isNotEmpty()) put("transition", toolTransition(cue.transition))
        if (cue.layers.isNotEmpty()) putJsonArray("layers") { cue.layers.forEach { add(layerArguments(it, notCarried)) } }
        if (cue.attributeAssignments.isNotEmpty()) {
            putJsonArray("values") { cue.attributeAssignments.forEach { add(valueArguments(it, notCarried)) } }
        }
        if (cue.adHocFx.isNotEmpty()) putJsonArray("adHocFx") { cue.adHocFx.forEach { add(fxArguments(it, masterOne, notCarried)) } }
        if (cue.scenery.isNotEmpty()) {
            putJsonArray("scenery") {
                cue.scenery.forEach { change ->
                    add(JsonObject(buildMap {
                        put("element", JsonPrimitive(change.elementUuid))
                        putAll(change.state)
                        change.transitionMs?.let { put("transitionSeconds", JsonPrimitive(it / 1000.0)) }
                    }))
                }
            }
        }
        if (cue.events.isNotEmpty()) {
            putJsonArray("events") {
                cue.events.forEach { event ->
                    addJsonObject {
                        if (event.all) {
                            put("all", true)
                        } else {
                            put("fixture", event.fixtureKey)
                            put("trigger", event.trigger)
                        }
                        if (event.offsetMs != 0L) put("offsetSeconds", event.offsetMs / 1000.0)
                    }
                }
            }
        }
        val (liveMasters, deadMasters) = cue.speedMasters.partition { it.speedMasterUuid in masters }
        if (liveMasters.isNotEmpty()) {
            putJsonArray("speedMasters") {
                liveMasters.forEach { addJsonObject { put("speedMasterUuid", it.speedMasterUuid); put("bpm", it.bpm) } }
            }
        }
        deadMasters.forEach { notCarried += "speedMasters: ${it.speedMasterUuid} at ${it.bpm} BPM names a master this project no longer has" }
        val moveInDark = cue.moveInDark
        if (moveInDark.mode != CueMoveInDarkMode.STACK.name || moveInDark.delayMs != null || moveInDark.timeMs != null || moveInDark.live.isNotEmpty()) {
            putJsonObject("moveInDark") {
                put("mode", moveInDark.mode)
                moveInDark.delayMs?.let { put("delayMs", it) }
                moveInDark.timeMs?.let { put("timeMs", it) }
                if (moveInDark.live.isNotEmpty()) putJsonArray("live") { moveInDark.live.forEach { add(it) } }
            }
        }
        if (cue.triggers.isNotEmpty()) notCarried += "triggers: ${cue.triggers.size} script trigger(s), which create_cue does not take"
        if (cue.stomp) notCarried += "stomp: the cue stomps, which create_cue does not set"
    }

    private fun layerArguments(layer: CueLayerDto, notCarried: MutableList<String>): JsonObject = buildJsonObject {
        layer.lookId?.let { put("lookId", it) }
        layer.paletteId?.let { put("paletteId", it) }
        if (layer.targets.isNotEmpty()) {
            putJsonArray("targets") { layer.targets.forEach { addJsonObject { put("type", it.type); put("key", it.key) } } }
        }
        put("sortOrder", layer.sortOrder)
        layer.attributeMask?.let { put("attributeMask", it) }
        put("blendMode", layer.blendMode)
        put("amount", layer.amount)
        layer.speedMasterUuid?.let { put("speedMasterUuid", it) }
        layer.rateSpeedMasterUuid?.let { put("rateSpeedMasterUuid", it) }
        val label = "layer ${layer.sortOrder} (${layer.lookId?.let { "look $it" } ?: "palette ${layer.paletteId}"})"
        if (!layer.enabled) notCarried += "$label is disabled, which create_cue does not set"
        if (layer.stomp) notCarried += "$label stomps, which create_cue does not set"
        if (layer.delayMs != null || layer.intervalMs != null || layer.randomWindowMs != null) {
            notCarried += "$label has a delay or interval, which create_cue does not take"
        }
    }

    private fun valueArguments(row: CueAttributeAssignmentDto, notCarried: MutableList<String>): JsonObject = buildJsonObject {
        putJsonObject("target") { put("type", row.targetType); put("key", row.targetKey) }
        put("attribute", row.attribute)
        put("value", toolValueOf(row.attribute, row.value))
        if (row.fadeDurationMs != null) notCarried += "values: ${row.targetKey} ${row.attribute} has a fade of its own, which create_cue does not take"
    }

    /**
     * A beat FX stored on master 1 (a null master) is answered with master 1's uuid where `create_cue`
     * would otherwise stamp the master tagged for its family.
     */
    private fun fxArguments(fx: CueAdHocFxDto, masterOne: String?, notCarried: MutableList<String>): JsonObject = buildJsonObject {
        when (val target = fx.target) {
            is FxTargetsRef.Single -> { put("targetType", target.target.discriminator); put("targetKey", target.target.key) }
            is FxTargetsRef.Selection -> putJsonArray("targets") {
                target.items.forEach { addJsonObject { put("type", it.discriminator); put("key", it.key) } }
            }
        }
        put("fxType", fx.fxType)
        put("family", fx.family)
        fx.attribute?.let { put("attribute", it) }
        put("cycle", fx.cycle)
        put("blendMode", fx.blendMode)
        put("order", fx.order)
        put("phaseOffset", fx.phaseOffset)
        put("elementMode", fx.elementMode ?: ElementMode.STORED_DEFAULT.name)
        fx.elementFilter?.let { put("elementFilter", it) }
        fx.timing?.let { put("timing", it.name) }
        val stamp = if (fx.speedMasterUuid == null && fx.ownBpm == null) familyStampOf(fx) else null
        when {
            fx.speedMasterUuid != null -> put("speedMasterUuid", fx.speedMasterUuid)
            stamp == null || stamp == masterOne -> {}
            masterOne != null -> put("speedMasterUuid", masterOne)
            else -> notCarried += "adHocFx ${fx.fxType} on ${fx.targetKey} follows master 1, which create_cue cannot name here"
        }
        fx.rateSpeedMasterUuid?.let { put("rateSpeedMasterUuid", it) }
        fx.ownBpm?.let { put("ownBpm", it) }
        putFxDynamicsOf(fx)
        putJsonObject("parameters") { fx.parameters.toSortedMap().forEach { (k, v) -> put(k, v) } }
        if (fx.delayMs != null || fx.intervalMs != null || fx.randomWindowMs != null) {
            notCarried += "adHocFx ${fx.fxType} on ${fx.targetKey} has a delay or interval, which create_cue does not take"
        }
    }

    /** The master `create_cue` stamps on a beat FX that names none, or null for master 1 (and any wall-clock FX). */
    private fun familyStampOf(fx: CueAdHocFxDto): String? = familyMasterUuidFor(
        state.show.fxRegistry, state.show.fxEngine.speedMasters, fx.fxType, fx.family, fx.attribute,
    )?.toString()

    /** Every dynamic, defaults included, so a re-create cannot fall to a default that differs from the stored one. */
    private fun JsonObjectBuilder.putFxDynamicsOf(fx: CueAdHocFxDto) {
        put("amount", fx.amount)
        put("direction", fx.direction)
        fx.runs?.let { put("runs", it) }
        put("spread", fx.spread)
        put("spreadUnit", fx.spreadUnit ?: "CYCLE")
        // Null on a step FX is the whole cycle; on an FX with no steps the field is absent.
        if (state.show.fxRegistry.steps(fx.fxType) == true) put("cycleUnit", fx.cycleUnit ?: "CYCLE")
        put("wings", fx.wings)
        put("segments", fx.segments)
        put("parts", fx.parts)
        put("start", fx.start ?: "FREE")
    }

    private fun refused(message: String) = ToolExecutionResult(
        success = false,
        description = message,
        result = buildJsonObject { put("error", message) }.toString(),
    )
}

/** The layer an own value covers and the value under it, as the reading tools say it. */
internal fun coveredLayerJson(layerId: Int, source: LayerSourceDto, value: String): JsonObject = buildJsonObject {
    put("layerId", layerId)
    put("sourceKind", source.kind)
    put("sourceId", source.id)
    put("sourceName", source.name)
    put("value", value)
}

/**
 * A stored cue value ([literal], as [uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue.serialize]
 * writes it) in the tools' value grammar, resolving back to [literal] on the head it is stored for. A
 * literal this cannot read is answered as it is, for the write to refuse by name.
 */
internal fun toolValueOf(attribute: String, literal: String): String {
    if (PaletteReferences.isReference(literal) || literal.startsWith("#")) return literal
    if (PaletteAttribute.ofOrNull(attribute) == PaletteAttribute.POSITION) {
        val axes = literal.split(",").map { it.trim().toIntOrNull() }
        if (axes.size == 2 && axes.all { it != null && it in 0..255 }) return "pos:${axes[0]!! - 128},${axes[1]!! - 128}"
        return literal
    }
    return literal.trim().toIntOrNull()?.takeIf { it in 0..255 }?.let { "dmx:$it" } ?: literal
}

internal val getCueTool = ToolDef(
    name = "get_cue",
    description = "Read one cue by id in create_cue's shapes: its layers (with targets, amount, blend and mask), its own values, " +
        "ad-hoc FX, scenery, events, speed masters, move in dark, notes, fade and transition lanes (get_cue_transition says what they do on a GO). 'cue' is create_cue's arguments for the same " +
        "cue: change what you want and pass it to create_cue under a new name to make a variant. Values come back as the literal each head holds — 'dmx:' for a level or a " +
        "slot, 'pos:' for a position, a hex for a colour, 'pal:{uuid}' for a palette reference. 'entries' lists the stacks it " +
        "sits in, each with its entryId, number and follow; 'covered' lists, head by head, each own value over another: 'covers' " +
        "names what is directly underneath, a Look or palette, or as 'target' another of the cue's own values (a group's under a fixture's), and the value the head goes back to if the own value is left out; 'notCarried' names anything stored on it that create_cue cannot set.",
    inputSchema = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("cueId", buildJsonObject { put("type", "integer"); put("description", "The cue to read.") })
        })
        put("required", buildJsonArray { add("cueId") })
    },
)
