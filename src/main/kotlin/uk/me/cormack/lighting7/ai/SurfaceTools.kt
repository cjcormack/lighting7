package uk.me.cormack.lighting7.ai

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.midi.BankButtonDescriptor
import uk.me.cormack.lighting7.midi.Binding
import uk.me.cormack.lighting7.midi.BindingJson
import uk.me.cormack.lighting7.midi.ControlPart
import uk.me.cormack.lighting7.midi.ControlSurfaceBindingService
import uk.me.cormack.lighting7.midi.ControlSurfaceRegistry
import uk.me.cormack.lighting7.midi.Does
import uk.me.cormack.lighting7.midi.How
import uk.me.cormack.lighting7.midi.PartSource
import uk.me.cormack.lighting7.midi.RecordKind
import uk.me.cormack.lighting7.midi.ResolvedPart
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.midi.SurfaceCatalogue
import uk.me.cormack.lighting7.midi.SurfaceLabels
import uk.me.cormack.lighting7.midi.SurfaceMapFrame
import uk.me.cormack.lighting7.midi.SurfaceMaps
import uk.me.cormack.lighting7.midi.SurfaceNames
import uk.me.cormack.lighting7.midi.SurfacePosition
import uk.me.cormack.lighting7.midi.inputFor
import uk.me.cormack.lighting7.midi.recordUuid
import uk.me.cormack.lighting7.models.BindingTakeoverPolicy
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoBuskBank
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPage
import uk.me.cormack.lighting7.models.DaoBuskPages
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoCueStacks
import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLooks
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoSpeedMaster
import uk.me.cormack.lighting7.models.DaoSpeedMasters
import uk.me.cormack.lighting7.models.describeAssignmentHealth
import uk.me.cormack.lighting7.models.AssignmentHealth
import uk.me.cormack.lighting7.state.State
import java.util.UUID

/**
 * The control surfaces over MCP (busk-surface-mcp plan D9): `list_surfaces` reads what the desk sees,
 * `get_surface_mapping` a device type's bindings by panel position, and `set_surface_mapping` writes
 * a batch of them.
 *
 * A write names a control by its profile's position (`fader 1`, `row 4 strip 2`, `encoder 3 push`)
 * and records by id or name, which this tool turns into the uuids a stored [Binding] names. Every
 * row is checked by the binding service's own refusals before any is written, and the batch is
 * written as one [ControlSurfaceBindingService.replace]: one transaction, one History entry.
 */
internal class SurfaceTools(private val state: State) {

    fun listSurfaces(): ToolExecutionResult {
        val attached = state.deviceMatcher.attached.value
        val layers = state.activeBankState.active.value
        val devices = state.midiRegistry.devices.value
        val result = buildJsonObject {
            putJsonArray("devices") {
                devices.forEach { handle ->
                    val match = attached[handle.displayKey]
                    val profile = match?.typeKey?.let(ControlSurfaceRegistry::typeFor)
                    addJsonObject {
                        put("name", handle.displayName)
                        put("displayKey", handle.displayKey)
                        match?.let { put("deviceTypeKey", it.typeKey) }
                        put("matched", match != null)
                        put("input", handle.inputPort != null)
                        put("output", handle.outputPort != null)
                        layers[handle.displayKey]?.let { put("layer", profile?.let { p -> SurfaceLabels.layerName(p, it) } ?: it) }
                    }
                }
            }
            putJsonArray("profiles") {
                ControlSurfaceRegistry.allTypes.forEach { profile ->
                    addJsonObject {
                        put("deviceTypeKey", profile.typeKey)
                        put("product", "${profile.vendor} ${profile.product}")
                        putJsonArray("layers") { profile.banks.forEach { add(it.name) } }
                        putJsonArray("controls") { profile.positions.forEach { add(it.name) } }
                    }
                }
            }
        }
        return ToolExecutionResult(
            success = true,
            description = "${devices.size} MIDI device(s), ${attached.size} matched to a profile",
            result = result.toString(),
        )
    }

    fun getSurfaceMapping(input: JsonObject): ToolExecutionResult {
        val target = try { state.toolProject(input) } catch (e: ToolProjectException) { return refused(e.message!!) }
        val profile = profileFor(input).getOrElse { return refused(it.message!!) }
        val layerFilter = input["layer"]?.takeIf { it !is JsonNull }?.let {
            val name = (it as? JsonPrimitive)?.contentOrNull ?: return refused("layer must be a layer name")
            profile.banks.firstOrNull { bank -> bank.name.equals(name, true) || bank.id.equals(name, true) }
                ?: return refused("layer '$name' is not one of ${profile.banks.joinToString { b -> b.name }}")
        }
        val projectId = target.project.id.value
        val frame = state.surfaceMapService.frameFor(projectId, profile.typeKey) ?: return refused("no profile ${profile.typeKey}")
        var bound = 0
        val result = buildJsonObject {
            put("projectId", projectId)
            put("deviceTypeKey", profile.typeKey)
            putJsonArray("layers") {
                profile.banks.filter { layerFilter == null || it == layerFilter }.forEach { bank ->
                    val parts = frame.layers[bank.id].orEmpty()
                    addJsonObject {
                        put("layer", bank.name)
                        putJsonArray("controls") {
                            positionsOf(profile).forEach { position ->
                                val part = parts[SurfaceMaps.partKey(position.controlId, position.part)] ?: return@forEach
                                if (part.from == PartSource.NONE) return@forEach
                                bound++
                                add(partJson(position.name, part, profile))
                            }
                        }
                    }
                }
            }
        }
        return ToolExecutionResult(
            success = true,
            description = "$bound bound control part(s) on ${profile.product}",
            result = result.toString(),
        )
    }

    private fun partJson(name: String, part: ResolvedPart, profile: ControlSurfaceRegistry.DeviceTypeInfo): JsonObject = buildJsonObject {
        put("control", name)
        part.label?.let { put("label", it) }
        part.does?.let { put("does", BindingJson.encodeToJsonElement(Does.serializer(), it)) }
        part.on?.takeIf { it != Subject.None }?.let { put("on", subjectJson(it, part.subjectLabel)) }
        part.how?.let { put("how", it.name) }
        if (part.holdToFire) put("holdToFire", true)
        put("storedOn", part.bank?.let { bank -> SurfaceLabels.layerName(profile, bank) } ?: "both")
        if (part.from == PartSource.JOB) put("fromJob", part.jobLabel ?: part.jobRegion ?: "a job")
        if (part.health !is AssignmentHealth.Ok) put("health", part.healthText ?: describeAssignmentHealth(part.health))
    }

    private fun subjectJson(on: Subject, name: String?): JsonElement = when (on) {
        Subject.None -> JsonPrimitive("none")
        Subject.Selection -> JsonPrimitive("selection")
        Subject.Slot -> JsonPrimitive("slot")
        is Subject.Group -> buildJsonObject { put("group", on.key); name?.let { put("name", it) } }
        is Subject.Fixture -> buildJsonObject { put("fixture", on.key); name?.let { put("name", it) } }
        is Subject.Record -> buildJsonObject {
            put(on.kind.name.lowercase(), name ?: on.uuid.toString())
            put("uuid", on.uuid.toString())
        }
    }

    fun setSurfaceMapping(input: JsonObject): ToolExecutionResult {
        val unknown = input.keys - SET_ARGUMENTS
        if (unknown.isNotEmpty()) return refused("unknown argument ${unknown.sorted().joinToString()}; set_surface_mapping takes ${SET_ARGUMENTS.joinToString()}")
        val target = try { state.toolProject(input) } catch (e: ToolProjectException) { return refused(e.message!!) }
        val profile = profileFor(input).getOrElse { return refused(it.message!!) }
        val mappings = input["mappings"] as? JsonArray ?: return refused("mappings must be an array of {control, layer, binding | clear}")
        if (mappings.isEmpty()) return refused("mappings names nothing to do")
        val dryRun = flag(input, "dryRun").getOrElse { return refused(it.message!!) }
        val allowRecord = flag(input, "allowRecordAndUpdate").getOrElse { return refused(it.message!!) }
        val projectId = target.project.id.value
        val service = state.controlSurfaceBindingService

        val problems = mutableListOf<String>()
        val names = transaction(state.database) { SurfaceNames.read(projectId) }
        // A head's key (`fixture.n`) is in the live rig, which only the current project has.
        val fixtureKnown: (String) -> Boolean = { key ->
            key in names.fixtures || ('.' in key && key.substringBefore('.') in names.fixtures &&
                (!target.isCurrent || runCatching { state.show.fixtures.untypedGroupableFixture(key) }.isSuccess))
        }
        val planned = transaction(state.database) {
            val project = DaoProject[projectId]
            mappings.mapIndexedNotNull { index, raw -> plan(raw, "mappings[$index]", profile, project, names, fixtureKnown, allowRecord, problems) }
        }
        planned.groupBy { it.position.controlId to it.position.part }.forEach { (_, writes) ->
            val layers = writes.map { it.bank }
            if (layers.size != layers.distinct().size || (null in layers && layers.size > 1)) {
                problems += "${writes.first().position.name} is named more than once on the same layer (a 'both' covers A and B)"
            }
        }
        val creates = planned.mapNotNull { write ->
            write.binding?.let {
                ControlSurfaceBindingService.NewBinding(profile.typeKey, write.position.controlId, write.bank, it, write.takeover, part = write.position.part)
            }
        }
        val withBinding = planned.filter { it.binding != null }
        service.refusals(projectId, creates).forEachIndexed { index, refusal ->
            refusal?.let { problems += "${withBinding[index].at} (${withBinding[index].position.name}): ${it.message}" }
        }
        if (problems.isNotEmpty()) return refused(problems.joinToString("; "))

        val frame = state.surfaceMapService.frameFor(projectId, profile.typeKey)
        val rowsOf = planned.associateWith { write ->
            val banks = if (write.bank == null) SurfaceMaps.layersOf(profile) else listOf(write.bank)
            banks.mapNotNull { bank -> service.rowAt(projectId, profile.typeKey, write.position.controlId, write.position.part, bank)?.id }
        }
        val deleteIds = rowsOf.values.flatten().distinct()
        if (!dryRun) {
            try {
                service.replace(projectId, deleteIds, creates)
            } catch (e: IllegalArgumentException) {
                return refused(e.message ?: "the mapping could not be written")
            } catch (e: IllegalStateException) {
                return refused(e.message ?: "the mapping could not be written")
            }
        }
        val result = buildJsonObject {
            if (dryRun) put("dryRun", true)
            put("projectId", projectId)
            put("deviceTypeKey", profile.typeKey)
            putJsonArray("mappings") {
                planned.forEach { write ->
                    addJsonObject {
                        put("control", write.position.name)
                        put("layer", write.bank?.let { SurfaceLabels.layerName(profile, it) } ?: "both")
                        if (write.binding != null) {
                            put("label", SurfaceLabels.label(write.binding, names, profile))
                        } else {
                            put("cleared", rowsOf.getValue(write).isNotEmpty())
                            jobFilling(frame, profile, write)?.let { put("stillFromJob", "$it: clearing leaves what the job gives it; change the job to change it") }
                        }
                    }
                }
            }
            put("replacedRows", deleteIds.size)
        }
        return ToolExecutionResult(
            success = true,
            description = (if (dryRun) "Would write " else "Wrote ") + "${creates.size} binding(s) and clear ${planned.size - creates.size} on ${profile.product}",
            result = result.toString(),
        )
    }

    /** The job that fills [write]'s control once its own rows are gone, in the desk's words, or null. */
    private fun jobFilling(frame: SurfaceMapFrame?, profile: ControlSurfaceRegistry.DeviceTypeInfo, write: Write): String? {
        val banks = if (write.bank == null) SurfaceMaps.layersOf(profile) else listOf(write.bank)
        return banks.firstNotNullOfOrNull { bank ->
            val part = frame?.layers?.get(bank)?.get(SurfaceMaps.partKey(write.position.controlId, write.position.part))
            when (part?.from) {
                PartSource.JOB -> part.jobLabel ?: part.jobRegion ?: "a job"
                PartSource.DIRECT -> part.beats
                else -> null
            }
        }
    }

    private class Write(
        val at: String,
        val position: SurfacePosition,
        /** The layer's id, null for both. */
        val bank: String?,
        /** Null clears. */
        val binding: Binding?,
        val takeover: BindingTakeoverPolicy?,
    )

    /** One mapping checked, or null with [problems] grown. Must be called inside a transaction. */
    private fun plan(
        raw: JsonElement,
        at: String,
        profile: ControlSurfaceRegistry.DeviceTypeInfo,
        project: DaoProject,
        names: SurfaceNames,
        fixtureKnown: (String) -> Boolean,
        allowRecord: Boolean,
        problems: MutableList<String>,
    ): Write? {
        val obj = raw as? JsonObject ?: run { problems += "$at must be an object"; return null }
        val before = problems.size
        fun problem(message: String) { problems += "$at: $message" }
        val unknown = obj.keys - MAPPING_FIELDS
        if (unknown.isNotEmpty()) problem("${unknown.sorted().joinToString()} not a field of a mapping (it takes ${MAPPING_FIELDS.joinToString()})")
        val controlName = (obj["control"] as? JsonPrimitive)?.contentOrNull
        val position = when {
            controlName == null -> { problem("control is required: a position, as list_surfaces lists them"); null }
            else -> positionNamed(profile, controlName) ?: run { problem("no control '$controlName' on ${profile.product} (list_surfaces lists them)"); null }
        }
        val layerName = obj["layer"]?.takeIf { it !is JsonNull }?.let { (it as? JsonPrimitive)?.contentOrNull } ?: "both"
        val bank: String? = if (layerName.equals("both", true)) null else {
            profile.banks.firstOrNull { it.name.equals(layerName, true) || it.id.equals(layerName, true) }?.id
                ?: run { problem("layer '$layerName' is not one of ${(profile.banks.map { it.name } + "both").joinToString()}"); null }
        }
        val clear = obj["clear"]?.takeIf { it !is JsonNull }?.let { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.booleanOrNull ?: run { problem("clear must be a boolean"); false } } ?: false
        val takeover = obj["takeoverPolicy"]?.takeIf { it !is JsonNull }?.let { element ->
            val text = (element as? JsonPrimitive)?.contentOrNull?.uppercase()
            BindingTakeoverPolicy.entries.firstOrNull { it.name == text }
                ?: run { problem("takeoverPolicy must be one of ${BindingTakeoverPolicy.entries.joinToString { it.name }}"); null }
        }
        val bindingJson = obj["binding"]?.takeIf { it !is JsonNull }
        val binding = when {
            clear && bindingJson != null -> { problem("a mapping either clears or gives a binding, not both"); null }
            clear -> null
            bindingJson == null -> { problem("give a binding, or clear: true"); null }
            else -> parseBinding(bindingJson, at, project, names, fixtureKnown, problems)
        }
        if (binding?.does == Does.ShowSelect) {
            val stack = binding.on.recordUuid(RecordKind.STACK)?.let { uuid -> DaoCueStack.find { DaoCueStacks.uuid eq uuid }.firstOrNull() }
            if (stack != null && !stack.inRunningOrder) problem("showSelect: ${stack.name} is not in the running order, so the show cannot stand by on it")
        }
        if (binding != null && (binding.does == Does.Record || binding.does == Does.Update) && !allowRecord) {
            problem("${binding.functionId} writes the show; bind it only where the operator asked, and say so with allowRecordAndUpdate")
        }
        if (problems.size > before || position == null) return null
        return Write(at, position, bank, binding, takeover)
    }

    private fun parseBinding(
        element: JsonElement,
        at: String,
        project: DaoProject,
        names: SurfaceNames,
        fixtureKnown: (String) -> Boolean,
        problems: MutableList<String>,
    ): Binding? {
        val obj = element as? JsonObject ?: run { problems += "$at.binding must be {does, on?, how?, holdToFire?}"; return null }
        val before = problems.size
        val unknown = obj.keys - BINDING_FIELDS
        if (unknown.isNotEmpty()) problems += "$at.binding: ${unknown.sorted().joinToString()} not a field (it takes ${BINDING_FIELDS.joinToString()})"
        val does = obj["does"]?.let { parseDoes(it, "$at.binding.does", project, problems) } ?: run {
            if (obj["does"] == null) problems += "$at.binding.does is required: a function, as {type, …} or its name"
            null
        }
        val on = obj["on"]?.takeIf { it !is JsonNull }?.let { parseSubject(it, "$at.binding.on", project, names, fixtureKnown, problems) } ?: Subject.None
        val how = obj["how"]?.takeIf { it !is JsonNull }?.let { raw ->
            val text = (raw as? JsonPrimitive)?.contentOrNull?.uppercase()
            How.entries.firstOrNull { it.name == text } ?: run { problems += "$at.binding.how must be one of ${How.entries.joinToString { it.name }}"; null }
        }
        val holdToFire = obj["holdToFire"]?.takeIf { it !is JsonNull }?.let {
            (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.booleanOrNull ?: run { problems += "$at.binding.holdToFire must be a boolean"; false }
        } ?: false
        if (problems.size > before || does == null) return null
        return Binding(does, on, how, holdToFire)
    }

    /** A function from its name or `{type, …params}`, a palette parameter by id, `pal:{uuid}` or name. */
    private fun parseDoes(element: JsonElement, at: String, project: DaoProject, problems: MutableList<String>): Does? {
        val obj = when (element) {
            is JsonPrimitive -> if (element.isString) buildJsonObject { put("type", element.content) } else null
            is JsonObject -> element
            else -> null
        } ?: run { problems += "$at must be a function's name or {type, …}"; return null }
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: run { problems += "$at.type is required"; return null }
        val known = SurfaceCatalogue.entries.map { it.does }.distinct()
        if (type !in known) {
            problems += "$at: no function '$type' (the functions are ${known.joinToString()})"
            return null
        }
        val resolved = if (type == "palette" && obj["palette"] != null) {
            val uuid = paletteUuid(obj.getValue("palette"), project) ?: run { problems += "$at.palette names no palette in this project"; return null }
            JsonObject(obj + ("palette" to JsonPrimitive(uuid.toString())))
        } else {
            obj
        }
        return try {
            BindingJson.decodeFromJsonElement(Does.serializer(), resolved).takeIf { it !is Does.Unknown }
                ?: run { problems += "$at: '$type' cannot be bound"; null }
        } catch (e: SerializationException) {
            problems += "$at: ${e.message?.lineSequence()?.firstOrNull() ?: "not a $type"}"
            null
        } catch (e: IllegalArgumentException) {
            problems += "$at: ${e.message}"
            null
        }
    }

    /** A subject from `"selection"`, `"none"` or `{kind: id | name}`. Must be called inside a transaction. */
    private fun parseSubject(
        element: JsonElement,
        at: String,
        project: DaoProject,
        names: SurfaceNames,
        fixtureKnown: (String) -> Boolean,
        problems: MutableList<String>,
    ): Subject? {
        if (element is JsonPrimitive && element.isString) {
            return when (element.content.lowercase()) {
                "selection" -> Subject.Selection
                "none" -> Subject.None
                else -> { problems += "$at must be \"selection\", \"none\" or {${SUBJECT_KINDS.joinToString(" | ")}: …}"; null }
            }
        }
        val obj = element as? JsonObject
        val kind = obj?.keys?.singleOrNull()
        if (obj == null || kind == null || kind !in SUBJECT_KINDS) {
            problems += "$at must be \"selection\", \"none\" or an object with one of ${SUBJECT_KINDS.joinToString()}"
            return null
        }
        val value = obj.getValue(kind) as? JsonPrimitive ?: run { problems += "$at.$kind must be an id or a name"; return null }
        val id = value.takeIf { !it.isString }?.intOrNull ?: value.content.toIntOrNull()
        val text = value.content
        fun missing(): Subject? { problems += "$at: no $kind '$text' in this project"; return null }
        fun record(kind: RecordKind, uuid: UUID?) = uuid?.let { Subject.Record(kind, it) } ?: missing()
        val projectId = project.id
        return when (kind) {
            "group" -> if (text in names.groups) Subject.Group(text) else missing()
            "fixture" -> if (fixtureKnown(text)) Subject.Fixture(text) else missing()
            "stack" -> record(RecordKind.STACK, (id?.let { DaoCueStack.findById(it) } ?: DaoCueStack.find { (DaoCueStacks.project eq projectId) and (DaoCueStacks.name eq text) }.firstOrNull())
                ?.takeIf { it.project.id == projectId && it.type == CueStackType.STACK.name }?.uuid)
            "entry" -> record(RecordKind.ENTRY, id?.let { DaoCueStackEntry.findById(it) }?.takeIf { it.stack.project.id == projectId && it.cue != null }?.uuid)
            "cue" -> record(RecordKind.CUE, (id?.let { DaoCue.findById(it) } ?: DaoCue.find { (DaoCues.project eq projectId) and (DaoCues.name eq text) }.singleOrNull())
                ?.takeIf { it.project.id == projectId }?.uuid)
            "look" -> record(RecordKind.LOOK, (id?.let { DaoLook.findById(it) } ?: DaoLook.find { (DaoLooks.project eq projectId) and (DaoLooks.name eq text) }.firstOrNull())
                ?.takeIf { it.project.id == projectId }?.uuid)
            "palette" -> record(RecordKind.PALETTE, paletteUuid(value, project))
            "pad" -> record(RecordKind.PAD, id?.let { DaoBuskPad.findById(it) }?.takeIf { it.bank.column.page.project.id == projectId }?.uuid)
            "bank" -> record(RecordKind.BANK, id?.let { DaoBuskBank.findById(it) }?.takeIf { it.column.page.project.id == projectId }?.uuid)
            "page" -> record(RecordKind.PAGE, (id?.let { DaoBuskPage.findById(it) } ?: DaoBuskPage.find { (DaoBuskPages.project eq projectId) and (DaoBuskPages.name eq text) }.firstOrNull())
                ?.takeIf { it.project.id == projectId }?.uuid)
            else -> {
                val master = if (id != null) {
                    DaoSpeedMaster.find { (DaoSpeedMasters.project eq projectId) and (DaoSpeedMasters.masterIndex eq id) }.firstOrNull()
                } else {
                    DaoSpeedMaster.find { (DaoSpeedMasters.project eq projectId) and (DaoSpeedMasters.name eq text) }.firstOrNull()
                }
                // Master 1 is the tempo functions' own default, which needs no row.
                master?.let { Subject.Record(RecordKind.MASTER, it.uuid) } ?: if (id == 1) Subject.None else missing()
            }
        }
    }

    /** A palette by id, `pal:{uuid}` or name. Must be called inside a transaction. */
    private fun paletteUuid(element: JsonElement, project: DaoProject): UUID? {
        PaletteRef.parse(element, "palette").getOrNull()?.let { return it.find(project)?.uuid }
        val name = (element as? JsonPrimitive)?.contentOrNull ?: return null
        return DaoPalette.find { (DaoPalettes.project eq project.id) and (DaoPalettes.name eq name) }.firstOrNull()?.uuid
    }

    /** The profile [input]'s `deviceTypeKey` names, else the one attached, else the only one the build knows. */
    private fun profileFor(input: JsonObject): Result<ControlSurfaceRegistry.DeviceTypeInfo> {
        val named = (input["deviceTypeKey"] as? JsonPrimitive)?.contentOrNull
        if (named != null) {
            return ControlSurfaceRegistry.typeFor(named)?.let { Result.success(it) }
                ?: Result.failure(IllegalArgumentException("no profile '$named' (list_surfaces lists them)"))
        }
        val attached = state.deviceMatcher.attached.value.values.map { it.typeKey }.distinct()
        val candidates = attached.ifEmpty { ControlSurfaceRegistry.allTypes.map { it.typeKey } }
        return candidates.singleOrNull()?.let(ControlSurfaceRegistry::typeFor)?.let { Result.success(it) }
            ?: Result.failure(IllegalArgumentException("name the profile with deviceTypeKey: one of ${candidates.joinToString()}"))
    }

    /** Positions in profile order, then every bindable part the profile leaves unnamed, by its control id. */
    private fun positionsOf(profile: ControlSurfaceRegistry.DeviceTypeInfo): List<SurfacePosition> =
        profile.positions + profile.controls.filterNot { it is BankButtonDescriptor }.flatMap { control ->
            ControlPart.entries.filter { control.inputFor(it) != null && profile.positionOf(control.controlId, it) == null }
                .map { SurfacePosition(if (it == ControlPart.PUSH) "${control.controlId} push" else control.controlId, control.controlId, it) }
        }

    private fun positionNamed(profile: ControlSurfaceRegistry.DeviceTypeInfo, name: String): SurfacePosition? =
        profile.position(name) ?: positionsOf(profile).firstOrNull { SurfacePosition.normalise(it.name) == SurfacePosition.normalise(name) }

    private fun flag(input: JsonObject, field: String): Result<Boolean> {
        val element = input[field]?.takeIf { it !is JsonNull } ?: return Result.success(false)
        return (element as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull?.let { Result.success(it) }
            ?: Result.failure(IllegalArgumentException("$field must be a boolean"))
    }

    private fun refused(message: String) = ToolExecutionResult(
        success = false,
        description = message,
        result = buildJsonObject { put("error", message) }.toString(),
    )

    private companion object {
        val SET_ARGUMENTS = listOf("projectId", "deviceTypeKey", "mappings", "dryRun", "allowRecordAndUpdate")
        val MAPPING_FIELDS = listOf("control", "layer", "binding", "clear", "takeoverPolicy")
        val BINDING_FIELDS = listOf("does", "on", "how", "holdToFire")
        val SUBJECT_KINDS = listOf("group", "fixture", "stack", "entry", "cue", "look", "palette", "pad", "bank", "page", "master")
    }
}

internal val listSurfacesTool = ToolDef(
    name = "list_surfaces",
    description = "List the MIDI control surfaces the desk sees — each device's name, the profile it matched (deviceTypeKey) " +
        "and its current layer — and the profiles this build knows, each with its layers and its controls named by where they " +
        "sit on the panel ('fader 1', 'main fader', 'encoder 3', 'encoder 3 push', 'row 1 strip 1' … 'row 4 strip 8' where " +
        "row 4 is the select row beneath the faders, 'main button', 'transport play'). Those names are what " +
        "get_surface_mapping answers and set_surface_mapping takes.",
    inputSchema = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {})
    },
)

internal val getSurfaceMappingTool = ToolDef(
    name = "get_surface_mapping",
    description = "Read a surface profile's bindings in a project, per layer, by control position: each bound control part with " +
        "its label, its function (does), what it acts on, how a button drives it, whether it is hold to fire, the layer the " +
        "binding is stored on ('both' covers every layer), the job it comes from when a job derives it, and its health when " +
        "it no longer resolves. Unbound parts are left out. Mappings are the show's own: each project has its own.",
    inputSchema = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("projectId", buildJsonObject { put("type", "integer"); put("description", PROJECT_ID_DESCRIPTION) })
            put("deviceTypeKey", buildJsonObject { put("type", "string"); put("description", "The profile; omit when one surface is attached.") })
            put("layer", buildJsonObject { put("type", "string"); put("description", "One layer by name (A, B); omit for every layer.") })
        })
    },
)

internal val setSurfaceMappingTool = ToolDef(
    name = "set_surface_mapping",
    description = "Bind or clear a surface's controls in a project, in one batch. Each mapping names a control by position " +
        "(list_surfaces), a layer — A, B or 'both' (the default; it also clears the part's own A and B bindings, and a " +
        "binding on A or B beats a 'both' one there) — and either clear: true or a binding {does, on?, how?, holdToFire?}. " +
        "does is a function, by name or as {type, …params}: playback showGo / showBack / showStop (the Show view's GO, BACK " +
        "and Stop on the show's playhead) and showSelect on a stack (make it the playhead, without firing); go / back / stop / " +
        "pause on a stack; goTo / standby on an entry; pad on a busk pad; look, cue, palette {palette}; fxAmount on a stack; " +
        "cueScroll (an encoder stepping the standby; the playhead's stack with no on); playbackLevel {attribute, percent?} " +
        "on a group or fixture (held as playback at the fader's level, above the stacks: Clear does not take it and Record " +
        "does not read it; with percent, a button that sets it there); tempo {minBpm?, maxBpm?} / tap / resync / " +
        "tempoScale {factor} / tempoNudge {bpmPerStep?} on a master; level {attribute, axis?} and levelTo " +
        "{attribute, percent} and flash {attribute, percent?} on heads (the selection, a group or a fixture; levels are " +
        "the programmer's); grandMaster; blackout; select (how REPLACE or TOGGLE_HOLD_REPLACES) and locate on a group or " +
        "fixture; fxSpeed, fxSize and fan {axis}; highlight on the selection; selection {step: CLEAR | NEXT | PREV | ALL | …}; " +
        "clear {fade?}, release {fade?}, blind; fadeTime {which: IN | OUT}; fine on an encoder's push; undo {kind}; " +
        "buskPage; layer {layer}; encoderPage {attribute}. on is \"selection\" or {group | fixture: key} " +
        "or {stack | cue | look | page: id or name} or {palette: id, 'pal:{uuid}' or name} or {entry | pad | bank: id} or " +
        "{master: number or name}. how is TOGGLE, WHILE_HELD, ON, OFF, REPLACE or TOGGLE_HOLD_REPLACES as the function takes " +
        "them. holdToFire makes a button act only once held 0.6 s. record and update write the show, so they are refused " +
        "unless allowRecordAndUpdate is set, which only the operator's own ask justifies. Every mapping is checked as the " +
        "desk's own editor checks it, every problem is answered at once, and one bad mapping writes nothing; dryRun answers " +
        "the labels the controls would get and keeps nothing.",
    inputSchema = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("projectId", buildJsonObject { put("type", "integer"); put("description", PROJECT_ID_DESCRIPTION) })
            put("deviceTypeKey", buildJsonObject { put("type", "string"); put("description", "The profile; omit when one surface is attached.") })
            put("mappings", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("control", buildJsonObject { put("type", "string"); put("description", "A position, as list_surfaces lists them.") })
                        put("layer", buildJsonObject { put("type", "string"); put("description", "A, B or both (default).") })
                        put("clear", buildJsonObject { put("type", "boolean") })
                        put("takeoverPolicy", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { add("IMMEDIATE"); add("PICKUP") }) })
                        put("binding", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("does", buildJsonObject { put("type", buildJsonArray { add("string"); add("object") }) })
                                put("on", buildJsonObject { put("type", buildJsonArray { add("string"); add("object") }) })
                                put("how", buildJsonObject { put("type", "string") })
                                put("holdToFire", buildJsonObject { put("type", "boolean") })
                            })
                        })
                    })
                    put("required", buildJsonArray { add("control") })
                })
            })
            put("dryRun", buildJsonObject { put("type", "boolean") })
            put("allowRecordAndUpdate", buildJsonObject { put("type", "boolean"); put("description", "Only when the operator asked for Record or Update on the surface.") })
        })
        put("required", buildJsonArray { add("mappings") })
    },
)
