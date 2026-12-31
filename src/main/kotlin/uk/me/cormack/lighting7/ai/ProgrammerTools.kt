package uk.me.cormack.lighting7.ai

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fixture.CommandIndex
import uk.me.cormack.lighting7.fixture.TriggerIndex
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.ProgrammerWriter
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.groupHintsForTargets
import uk.me.cormack.lighting7.fx.maskAllows
import uk.me.cormack.lighting7.fx.parseFamilies
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LookFxSpec
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.ProgrammerClearTargetInMessage
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.routes.ApplyPaletteOutcome
import uk.me.cormack.lighting7.routes.BareFxOutcome
import uk.me.cormack.lighting7.routes.ProgrammerFxRequest
import uk.me.cormack.lighting7.routes.pressBareFx
import uk.me.cormack.lighting7.routes.CODE_PALETTE_NEEDS_SELECTION
import uk.me.cormack.lighting7.routes.CODE_PALETTE_OUTSIDE_MASK
import uk.me.cormack.lighting7.routes.PutIntoLookResponse
import uk.me.cormack.lighting7.routes.PutValueDto
import uk.me.cormack.lighting7.routes.putCueValuesIntoLook
import uk.me.cormack.lighting7.routes.putProgrammerValuesIntoLook
import uk.me.cormack.lighting7.routes.RecordLookCoreResult
import uk.me.cormack.lighting7.routes.RecordMode
import uk.me.cormack.lighting7.routes.setProgrammerBlind
import uk.me.cormack.lighting7.routes.MAX_PROGRAMMER_FADE_SECONDS
import uk.me.cormack.lighting7.routes.RecordSource
import uk.me.cormack.lighting7.routes.PalettePressLog
import uk.me.cormack.lighting7.routes.applyPaletteToProgrammer
import uk.me.cormack.lighting7.routes.clearProgrammerCompletely
import uk.me.cormack.lighting7.routes.familyOf
import uk.me.cormack.lighting7.routes.isGenericPalette
import uk.me.cormack.lighting7.routes.parseEnumOrNull
import uk.me.cormack.lighting7.routes.performProgrammerRecordLook
import uk.me.cormack.lighting7.routes.pressWouldRelease
import uk.me.cormack.lighting7.routes.paletteOutsideMaskMessage
import uk.me.cormack.lighting7.state.State

/**
 * The programmer tools that write it: `set_programmer`, `clear_programmer`, `set_blind`,
 * `apply_palette`, `record_look` and `put_into_look`. Each is a door onto the code a desk gesture already goes
 * through — the picker's WEB write, Clear and Release, the Blind switch, the palette chip's ⌥click
 * and tap, Record to Look — so a model and the operator cannot get two different answers.
 * All act on the current project.
 */
internal class ProgrammerTools(private val state: State) {

    fun setProgrammer(input: JsonObject): ToolExecutionResult = guarded { setProgrammerUnguarded(input) }

    private fun setProgrammerUnguarded(input: JsonObject): ToolExecutionResult {
        val targets = parseTargets(input, required = true).getOrElse { return errorResult(it.message ?: "Bad arguments") }!!
        val values = input.present("values") as? JsonArray ?: return errorResult("Missing 'values': [{attribute, value}]")
        val fadeMs = fadeMs(input).getOrElse { return errorResult(it.message ?: "Bad arguments") }
        val fixtures = state.show.fixtures

        val refusals = targets.flatMap { target ->
            values.mapNotNull { (it as? JsonObject)?.text("attribute") }.mapNotNull { attribute ->
                TriggerIndex.refusalLive(fixtures, target.discriminator, target.key, attribute, "programmer")
                    ?: CommandIndex.refusalLive(fixtures, target.discriminator, target.key, attribute, "programmer")
            }
        }
        if (refusals.isNotEmpty()) return errorResult(refusals.distinct().joinToString("; "))

        val resolved = resolveProgrammerValues(fixtures, targets, values) { uuid -> ProgrammerHandler.currentProjectPalette(state, uuid) }
        if (resolved.problems.isNotEmpty()) return errorResult(resolved.problems.joinToString("; "))

        // The group each head arrived through, so Record collapses it back to a group row.
        val groupHints = groupHintsForTargets(fixtures, targets)
        val writes = resolved.writes.map {
            ProgrammerWriter.AttributeWrite(it.head, it.attribute, it.value, sourceGroup = groupHints[it.head.targetKey], reference = it.reference)
        }
        val landed = state.show.fxEngine.programmer.writeAttributes(ProgrammerOwner.WEB, writes, fadeMs = fadeMs)

        val written = ArrayList<ProgrammerValueWrite>()
        val skipped = resolved.skipped.toMutableList()
        resolved.writes.forEachIndexed { index, write ->
            if (landed[index].isEmpty()) {
                skipped += LookValueSkip(write.head.targetKey, write.requestedName, "${write.attribute} resolves to no DMX channels")
            } else {
                written += write
            }
        }
        return ToolExecutionResult(
            success = true,
            description = "Set ${written.size} value(s) in the programmer" +
                (if (skipped.isNotEmpty()) ", ${skipped.size} skipped" else ""),
            result = buildJsonObject {
                put("written", buildJsonArray {
                    for (write in written) {
                        addJsonObject {
                            put("targetKey", write.head.targetKey)
                            put("attribute", write.attribute)
                            put("value", write.value.serialize())
                            write.reference?.let { put("reference", PaletteReferences.valueOf(it)) }
                            groupHints[write.head.targetKey]?.let { put("group", it) }
                        }
                    }
                })
                putValueSkips(skipped)
            }.toString(),
        )
    }

    fun applyFx(input: JsonObject): ToolExecutionResult = guarded { applyFxUnguarded(input) }

    /** `apply_fx`: the bare FX press (`POST /programmer/fx`), its body read from the tool's arguments. */
    private fun applyFxUnguarded(input: JsonObject): ToolExecutionResult {
        val families = maskOf(input)
        val body = fxBodyAsToday(buildJsonObject {
            for ((key, value) in input) {
                when (key) {
                    "mask" -> Unit
                    // Parameters are strings on the wire; a model sends `"low": 40` as often as `"40"`.
                    "parameters" -> put(key, (value as? JsonObject)?.let { params ->
                        JsonObject(params.mapValues { (name, v) ->
                            (v as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { JsonPrimitive(it.content) }
                                ?: throw IllegalArgumentException("parameters.$name must be a string")
                        })
                    } ?: throw IllegalArgumentException("'parameters' must be an object of strings"))
                    else -> if (value !is JsonNull) put(key, value)
                }
            }
        })
        val request = try {
            FX_REQUEST_JSON.decodeFromJsonElement(ProgrammerFxRequest.serializer(), body)
        } catch (e: SerializationException) {
            return errorResult(e.message ?: "Bad arguments")
        }
        parseTargets(input, required = true).getOrElse { return errorResult(it.message ?: "Bad arguments") }
        val registration = state.show.fxRegistry.getRegistration(request.fxType)
            ?: return errorResult("No FX type '${request.fxType}' in the library; describe_rig lists them")
        val fxSkips = ArrayList<FxSkipAt>()
        if (request.targets.isNotEmpty()) {
            val spec = LookFxSpec(
                fxType = request.fxType,
                family = registration.family,
                attribute = request.attribute,
                cycle = request.cycle ?: 1.0,
                blendMode = request.blendMode ?: "OVERRIDE",
                order = request.order ?: "UNIFIED",
                parameters = request.parameters,
            )
            landedFxAttribute(state, "apply_fx", FxTargetsRef.of(request.targets.map { it.target }), spec, fxSkips)
        }
        return when (val outcome = pressBareFx(state, request, families)) {
            is BareFxOutcome.Invalid -> errorResult(outcome.message, outcome.code)
            is BareFxOutcome.Done -> ToolExecutionResult(
                success = true,
                description = "Started ${request.fxType} on ${request.attribute} as Local FX ${outcome.response.fxId}" +
                    (if (outcome.response.stopped.isNotEmpty()) ", stopped ${outcome.response.stopped.size}" else "") +
                    (if (outcome.response.narrowed.isNotEmpty()) ", narrowed ${outcome.response.narrowed.size}" else ""),
                result = buildJsonObject {
                    put("fxId", outcome.response.fxId)
                    put("stopped", buildJsonArray { outcome.response.stopped.forEach { add(JsonPrimitive(it)) } })
                    put("narrowed", buildJsonArray {
                        outcome.response.narrowed.forEach { n ->
                            addJsonObject {
                                put("fxId", n.fxId)
                                put("into", buildJsonArray { n.into.forEach { add(JsonPrimitive(it)) } })
                            }
                        }
                    })
                    putFxSkips(fxSkips)
                }.toString(),
            )
        }
    }

    fun clearProgrammer(input: JsonObject): ToolExecutionResult = guarded { clearProgrammerUnguarded(input) }

    private fun clearProgrammerUnguarded(input: JsonObject): ToolExecutionResult {
        val targets = parseTargets(input, required = false).getOrElse { return errorResult(it.message ?: "Bad arguments") }
        val fadeMs = fadeMs(input).getOrElse { return errorResult(it.message ?: "Bad arguments") }

        if (targets != null && targets.isEmpty()) return errorResult("'targets' is empty: omit it to clear everything")
        if (targets == null) {
            val cleared = clearProgrammerCompletely(state, fadeMs)
            return ToolExecutionResult(
                success = true,
                description = "Cleared the programmer — ${cleared.entryCount} value(s), ${cleared.fxCleared} FX",
                result = buildJsonObject {
                    put("valuesCleared", cleared.entryCount)
                    put("fxCleared", cleared.fxCleared)
                }.toString(),
            )
        }

        // Every target checked before any is cleared, so a typo leaves the programmer as it was.
        val fixtures = state.show.fixtures
        val unknown = targets.mapNotNull { target ->
            val found = runCatching {
                when (target) {
                    is TargetRef.Fixture -> fixtures.untypedGroupableFixture(target.key)
                    is TargetRef.Group -> fixtures.untypedGroup(target.key)
                }
            }.isSuccess
            if (found) null else "no ${target.discriminator} '${target.key}' is patched"
        }
        if (unknown.isNotEmpty()) return errorResult(unknown.joinToString("; "))

        val answers = targets.map { target ->
            ProgrammerHandler.clearTarget(state, ProgrammerClearTargetInMessage(target.discriminator, target.key, fadeMs))
        }
        val failed = answers.mapNotNull { it.error }
        return ToolExecutionResult(
            success = failed.isEmpty(),
            description = if (failed.isEmpty()) {
                "Cleared ${answers.sumOf { it.values }} value(s) and ${answers.sumOf { it.fx }} FX " +
                    "on ${targets.joinToString { it.key }}"
            } else {
                failed.joinToString("; ")
            },
            result = buildJsonObject {
                put("cleared", buildJsonArray {
                    for (answer in answers) {
                        addJsonObject {
                            put("type", answer.targetType)
                            put("key", answer.targetKey)
                            put("values", answer.values)
                            put("fx", answer.fx)
                            answer.error?.let { put("error", it) }
                            if (answer.partial.isNotEmpty()) {
                                put("partial", buildJsonArray {
                                    for (p in answer.partial) {
                                        addJsonObject {
                                            put("fxId", p.fxId)
                                            put("fxType", p.fxType)
                                            put("targetKey", p.targetKey)
                                            put("attribute", p.attribute)
                                        }
                                    }
                                })
                            }
                        }
                    }
                })
            }.toString(),
        )
    }

    /** The WS `programmer.setBlind` branch, call for call. */
    fun setBlind(input: JsonObject): ToolExecutionResult = guarded { setBlindUnguarded(input) }

    private fun setBlindUnguarded(input: JsonObject): ToolExecutionResult {
        val blind = input.flag("blind") ?: return errorResult("Missing 'blind': true or false")
        val fadeMs = fadeMs(input).getOrElse { return errorResult(it.message ?: "Bad arguments") }
        setProgrammerBlind(state, blind, fadeMs)
        val now = state.show.programmerStore.blind
        return ToolExecutionResult(
            success = true,
            description = if (now) "Blind on: the programmer is off stage" else "Blind off: the programmer is on stage",
            result = buildJsonObject { put("blind", now) }.toString(),
        )
    }

    fun applyPalette(input: JsonObject): ToolExecutionResult = guarded { applyPaletteUnguarded(input) }

    private fun applyPaletteUnguarded(input: JsonObject): ToolExecutionResult {
        val project = state.projectManager.currentProject
        // A layer that tracks the palette by default, as the desk's press is (apply-model D9).
        val layer = input.flag("asValues") != true
        val requested = parseTargets(input, required = false).getOrElse { return errorResult(it.message ?: "Bad arguments") }.orEmpty()
        val families = maskOf(input)
        val fadeMs = if (input.present("fadeSeconds") == null) null else fadeMs(input).getOrElse { return errorResult(it.message ?: "Bad arguments") }

        val paletteId = PaletteRef.parse(input.present("paletteId"), "paletteId").getOrElse { return errorResult(it.message!!) }
        val paletteName = input.text("paletteName")?.trim()?.takeIf { it.isNotEmpty() }
        if ((paletteId == null) == (paletteName == null)) return errorResult("Give exactly one of paletteId or paletteName")

        val found = transaction(state.database) {
            val template = if (paletteId != null) {
                paletteId.find(project)
            } else {
                DaoPalette.find { (DaoPalettes.project eq project.id) and (DaoPalettes.name eq paletteName!!) }.firstOrNull()
            }
            template?.let {
                Found(
                    source = LayerSource.palette(it.id.value, it.uuid, it.name),
                    family = it.familyOf(),
                    isGeneric = it.isGenericPalette(),
                )
            }
        } ?: return errorResult(
            if (paletteId != null) "Palette not found: ${paletteId.spelt}" else "No palette named '$paletteName' in this project",
        )

        if (found.isGeneric && requested.isEmpty()) {
            return errorResult("'${found.source.name}' is generic, so it needs targets to land on", CODE_PALETTE_NEEDS_SELECTION)
        }
        val targets = requested.map { CueTargetDto(it.discriminator, it.key) }
        return if (layer) togglePalette(project.id.value, found, targets, families)
        else applyPaletteLiterals(project.id.value, found, targets, families, fadeMs)
    }

    private class Found(val source: LayerSource, val family: AttributeFamily?, val isGeneric: Boolean)

    /** The press: the toggle route's path, with no solo siblings. */
    private fun togglePalette(
        projectId: Int,
        found: Found,
        targets: List<CueTargetDto>,
        families: Set<AttributeFamily>?,
    ): ToolExecutionResult {
        if (families != null && !maskAllows(families, found.family) && !pressWouldRelease(state, found.source.uuid, targets)) {
            return errorResult(paletteOutsideMaskMessage(found.source.name, found.family, families), CODE_PALETTE_OUTSIDE_MASK)
        }
        val outcome = try {
            state.show.programmerLayerStack.toggle(source = found.source, targets = targets, attributeMask = found.family?.name)
        } catch (e: IllegalStateException) {
            return errorResult(e.message ?: "Target not found")
        }
        if (outcome.action == "applied") PalettePressLog.record(state, projectId, found.source.id)
        return ToolExecutionResult(
            success = true,
            description = "${outcome.action} palette '${found.source.name}'" +
                if (state.show.paletteRegistry.snapshot(found.source.uuid)?.effect != null) " as a layer" else " as references",
            result = buildJsonObject {
                put("asValues", false)
                put("action", outcome.action)
                put("fxCount", outcome.fxCount)
                if (outcome.released > 0) put("released", outcome.released)
                if (outcome.omitted.isNotEmpty()) put("omitted", JsonArray(outcome.omitted.map(::JsonPrimitive)))
                if (outcome.notCovered.isNotEmpty()) put("notCovered", JsonArray(outcome.notCovered.map(::JsonPrimitive)))
                found.family?.let { put("attributeMask", it.name) }
            }.toString(),
        )
    }

    /** `asValues`: literals (or a detached effect copy) through [applyPaletteToProgrammer]. */
    private fun applyPaletteLiterals(
        projectId: Int,
        found: Found,
        requested: List<CueTargetDto>,
        families: Set<AttributeFamily>?,
        fadeMs: Long?,
    ): ToolExecutionResult {
        val snapshot = state.show.paletteRegistry.snapshot(found.source.uuid)
            ?: return errorResult("Palette '${found.source.name}' is not loaded yet; try again")
        // A per-fixture template with no targets lands on its own heads, as its pad press does.
        val targets = requested.ifEmpty {
            snapshot.rows.mapNotNull { it.target as? TargetRef.Fixture }.distinct()
                .map { CueTargetDto(TargetRef.Fixture.TYPE, it.key) }
        }
        if (targets.isEmpty() || (requested.isEmpty() && snapshot.rows.any { it.isDeferred })) {
            return errorResult("'${found.source.name}' has generic rows, so it needs targets to land on", CODE_PALETTE_NEEDS_SELECTION)
        }
        return when (
            val outcome = applyPaletteToProgrammer(
                state, projectId, snapshot, targets, fadeMs ?: snapshot.fadeDurationMs ?: 0, families,
            )
        ) {
            is ApplyPaletteOutcome.Refused -> errorResult(outcome.message, outcome.code)
            is ApplyPaletteOutcome.Applied -> {
                val response = outcome.response
                ToolExecutionResult(
                    success = true,
                    description = if (response.fxIds.isNotEmpty()) {
                        "Started ${response.fxIds.size} copy(ies) of '${found.source.name}''s FX"
                    } else {
                        "Applied '${found.source.name}': ${response.written} value(s)" +
                            (if (response.skipped.isNotEmpty()) ", ${response.skipped.size} skipped" else "")
                    },
                    result = buildJsonObject {
                        put("asValues", true)
                        put("written", response.written)
                        if (response.fxIds.isNotEmpty()) {
                            put("fxIds", buildJsonArray { response.fxIds.forEach { add(JsonPrimitive(it)) } })
                        }
                        putValueSkips(response.skipped.map { LookValueSkip(it.fixtureKey, it.attribute, it.reason) })
                    }.toString(),
                )
            }
        }
    }

    fun recordLook(input: JsonObject): ToolExecutionResult = guarded { recordLookUnguarded(input) }

    private fun recordLookUnguarded(input: JsonObject): ToolExecutionResult {
        val modeName = input.text("mode") ?: "CREATE"
        val mode = parseEnumOrNull<RecordMode>(modeName) ?: return errorResult("Unknown record mode '$modeName'")
        val sourceName = input.text("source") ?: "TOUCHED"
        val source = parseEnumOrNull<RecordSource>(sourceName) ?: return errorResult("Unknown record source '$sourceName'")
        val mask = maskOf(input)
        val targets = parseTargets(input, required = false).getOrElse { return errorResult(it.message ?: "Bad arguments") }
        val fxIds = input.present("fxIds")?.let { ids ->
            (ids as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.longOrNull ?: return errorResult("fxIds must be integers") }
                ?: return errorResult("fxIds must be an array of integers")
        }.orEmpty()

        val result = performProgrammerRecordLook(
            state,
            state.projectManager.currentProject,
            mode = mode,
            source = source,
            lookId = input.integer("lookId"),
            name = input.text("name"),
            notes = input.text("notes"),
            mask = mask,
            targets = targets?.map { CueTargetDto(it.discriminator, it.key) },
            fxIds = fxIds,
            scenery = input.flag("scenery") ?: true,
        )
        return when (result) {
            is RecordLookCoreResult.Failure -> errorResult(result.message)
            is RecordLookCoreResult.Ok -> {
                val r = result.response
                ToolExecutionResult(
                    success = true,
                    description = (if (r.created) "Recorded new look" else "Recorded into look") +
                        " '${r.look.name}' (id=${r.look.id}) — ${r.rowsWritten} row(s) written, ${r.rowsRemoved} removed" +
                        r.impact?.let { "; ${impactSentence(it.changed, it.kept)}" }.orEmpty(),
                    result = buildJsonObject {
                        put("lookId", r.look.id)
                        put("name", r.look.name)
                        put("created", r.created)
                        put("rowsWritten", r.rowsWritten)
                        put("rowsRemoved", r.rowsRemoved)
                        put("fxWritten", r.fxWritten)
                        put("sceneryWritten", r.sceneryWritten)
                        put("sceneryRemoved", r.sceneryRemoved)
                        putImpact(r.impact)
                        put("rows", buildJsonArray {
                            for (row in r.look.rows) {
                                addJsonObject {
                                    put("targetType", row.targetType)
                                    put("targetKey", row.targetKey)
                                    row.elementKey?.let { put("elementKey", it) }
                                    put("attribute", row.attribute)
                                    put("value", row.value)
                                }
                            }
                        })
                        if (r.skipped.isNotEmpty()) {
                            put("skipped", buildJsonArray {
                                for (skip in r.skipped) {
                                    addJsonObject {
                                        skip.targetKey?.let { put("targetKey", it) }
                                        skip.attribute?.let { put("attribute", it) }
                                        put("reason", skip.reason)
                                    }
                                }
                            })
                        }
                    }.toString(),
                )
            }
        }
    }

    fun putIntoLook(input: JsonObject): ToolExecutionResult = guarded { putIntoLookUnguarded(input) }

    private fun putIntoLookUnguarded(input: JsonObject): ToolExecutionResult {
        val targets = parseTargets(input, required = true).getOrElse { return errorResult(it.message ?: "Bad arguments") }!!
        val attributes = (input.present("attributes") as? JsonArray)
            ?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return errorResult("'attributes' must be strings") }
            ?.takeIf { it.isNotEmpty() }
            ?: return errorResult("Missing 'attributes': the attributes of those targets to put into the look")
        if (targets.isEmpty()) return errorResult("'targets' was empty")
        val values = targets.flatMap { target -> attributes.map { PutValueDto(target.discriminator, target.key, it) } }
        val project = state.projectManager.currentProject
        val lookId = input.integer("lookId")
        val token = input.text("token")
        val cueId = input.integer("cueId")
        val answer = if (cueId != null) {
            putCueValuesIntoLook(state, project, cueId, values, lookId, token) ?: return errorResult("Cue not found: $cueId")
        } else {
            putProgrammerValuesIntoLook(state, project, values, lookId, token)
        }
        val plan = impactJson.encodeToJsonElement(PutIntoLookResponse.serializer(), answer).jsonObject
        val body = plan.toString()
        val into = answer.looks.joinToString("; ") { "${it.values} value(s) into '${it.lookName}': ${impactSentence(it.changed, it.kept)}" }
        return when {
            answer.applied -> ToolExecutionResult(true, "Put $into", body)
            answer.refusals.isNotEmpty() -> "Nothing written. ${answer.refusals.joinToString("; ") { it.message }}".let { problem ->
                ToolExecutionResult(false, problem, JsonObject(plan + ("error" to JsonPrimitive(problem))).toString())
            }
            answer.token == null -> ToolExecutionResult(
                true,
                "Nothing written yet. No look in the cue sets ${answer.unset?.values} of these: call again with lookId, one of the candidates",
                body,
            )
            answer.stale -> ToolExecutionResult(true, "Nothing written: something moved since that token, so this is the plan afresh. Would put $into", body)
            else -> ToolExecutionResult(true, "Nothing written yet. Would put $into. Send the token back to do it", body)
        }
    }

    /**
     * The `targets` argument as [TargetRef]s: null when absent and not [required], a failure naming
     * the entry when one is malformed.
     */
    private fun parseTargets(input: JsonObject, required: Boolean): Result<List<TargetRef>?> = runCatching {
        val array = when (val raw = input.present("targets")) {
            null -> if (required) throw IllegalArgumentException("Missing 'targets': [{type: 'fixture' | 'group', key}]") else return@runCatching null
            is JsonArray -> raw
            else -> throw IllegalArgumentException("'targets' must be an array of {type: 'fixture' | 'group', key}")
        }
        array.mapIndexed { index, element ->
            val obj = element as? JsonObject
            val type = (obj?.get("type") as? JsonPrimitive)?.takeIf { it.isString }?.content
            val key = (obj?.get("key") as? JsonPrimitive)?.takeIf { it.isString }?.content
            (if (type != null && key != null) TargetRef.ofOrNull(type, key) else null)
                ?: throw IllegalArgumentException("targets[$index] must be {type: 'fixture' | 'group', key}")
        }
    }

    private fun fadeMs(input: JsonObject): Result<Long> = runCatching {
        val raw = input.present("fadeSeconds") ?: return@runCatching 0L
        val seconds = (raw as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            ?: throw IllegalArgumentException("fadeSeconds must be a number")
        require(seconds in 0.0..MAX_PROGRAMMER_FADE_SECONDS) {
            "fadeSeconds must be between 0 and ${MAX_PROGRAMMER_FADE_SECONDS.toInt()}, got $seconds"
        }
        (seconds * 1000).toLong()
    }

    private fun JsonObjectBuilder.putValueSkips(skips: List<LookValueSkip>) {
        if (skips.isEmpty()) return
        put("skipped", buildJsonArray {
            for (skip in skips) {
                addJsonObject {
                    put("targetKey", skip.target)
                    put("attribute", skip.attribute)
                    put("reason", skip.reason)
                }
            }
        })
    }

    /** A wrongly typed argument is thrown by the readers below and answered here, by name. */
    private inline fun guarded(block: () -> ToolExecutionResult): ToolExecutionResult = try {
        block()
    } catch (e: IllegalArgumentException) {
        errorResult(e.message ?: "Bad arguments")
    }

    /** [key]'s value, with an explicit JSON null read as absent. */
    private fun JsonObject.present(key: String): JsonElement? = this[key]?.takeIf { it !is JsonNull }

    private fun JsonObject.text(key: String): String? = present(key)?.let {
        (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw IllegalArgumentException("'$key' must be a string")
    }

    private fun JsonObject.integer(key: String): Int? = present(key)?.let {
        (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.intOrNull ?: throw IllegalArgumentException("'$key' must be an integer")
    }

    private fun JsonObject.flag(key: String): Boolean? = present(key)?.let {
        (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.booleanOrNull ?: throw IllegalArgumentException("'$key' must be true or false")
    }

    private fun maskOf(input: JsonObject): Set<AttributeFamily>? {
        val names = input.present("mask")?.let { mask ->
            (mask as? JsonArray)?.map {
                (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw IllegalArgumentException("'mask' entries must be family names")
            } ?: throw IllegalArgumentException("'mask' must be an array of family names")
        }
        return parseFamilies(names)
    }

    private fun errorResult(message: String, code: String? = null) = ToolExecutionResult(
        success = false,
        description = message,
        result = buildJsonObject {
            put("error", message)
            code?.let { put("code", it) }
        }.toString(),
    )
}

/** `apply_fx`'s body read strictly, so a misspelled field is named rather than dropped. */
private val FX_REQUEST_JSON = Json {
    ignoreUnknownKeys = false
    explicitNulls = false
}
