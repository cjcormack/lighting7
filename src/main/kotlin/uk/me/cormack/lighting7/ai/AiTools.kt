package uk.me.cormack.lighting7.ai

import uk.me.cormack.lighting7.fx.stackEntryPositions
import uk.me.cormack.lighting7.fx.StackEntryPositions
import uk.me.cormack.lighting7.routes.LookImpactProbe
import uk.me.cormack.lighting7.routes.currentContents
import uk.me.cormack.lighting7.routes.includedLookUpdateImpact
import uk.me.cormack.lighting7.routes.runFixtureCommand
import uk.me.cormack.lighting7.routes.FixtureCommandResult
import uk.me.cormack.lighting7.dmx.UnparkOutcome
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.models.CueTargetDto

import kotlinx.serialization.json.*
import kotlinx.serialization.json.JsonNull
import uk.me.cormack.lighting7.sync.LegacyNames
import uk.me.cormack.lighting7.fx.toMaskNames
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.and
import uk.me.cormack.lighting7.fixture.group.detectCapabilities
import uk.me.cormack.lighting7.fx.*
import uk.me.cormack.lighting7.fx.group.SpreadOrder
import uk.me.cormack.lighting7.fx.CueStackManager
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.routes.*
import uk.me.cormack.lighting7.history.historyLabel
import uk.me.cormack.lighting7.fx.PaletteAttribute
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.contributing
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.state.State
import org.jetbrains.exposed.v1.core.isNotNull

/**
 * The show-running tools the MCP server offers, and their dispatch.
 *
 * Each tool maps to existing backend functionality. Adding a new tool
 * requires adding a schema to [toolDefs] and a handler branch in [executeTool].
 *
 * No tool here runs a script. The doors to code are [FxScriptTools] and [ProjectScriptTools], held to
 * Remote access's *Allow scripts* (`docs/mcp-engineering.md` §"Script tools").
 */
class AiTools(private val state: State) {

    private val programmer = ProgrammerTools(state)
    private val cueReading = CueReading(state)
    private val transitions = CueTransitionTools(state)
    private val buskPads = BuskPadTools(state)
    private val buskLayout = BuskLayoutTools(state)
    private val surfaces = SurfaceTools(state)
    private val showTime = ShowTimeTools(state)

    val toolDefs: List<ToolDef> = listOf(
        createLookTool,
        updateLookTool,
        deleteLookTool,
        hardenValuesTool,
        applyLookTool,
        setBpmTool,
        createSpeedMasterTool,
        clearFxTool,
        parkChannelTool,
        unparkChannelTool,
        aimFixturesTool,
        getCurrentStateTool,
        getShowRunsTool,
        setShowRunTool,
        createCueTool,
        getCueTool,
        getCueTransitionTool,
        setCueTransitionTool,
        applyCueTool,
        stopCueTool,
        createCueStackTool,
        activateCueStackTool,
        deactivateCueStackTool,
        advanceCueStackTool,
        addCueToStackTool,
        removeCueFromStackTool,
        moveCueToStackTool,
        setStandbyTool,
        goCueStackTool,
        recordCueTool,
        includeIntoProgrammerTool,
        updateFromProgrammerTool,
        setProgrammerTool,
        applyFxTool,
        clearProgrammerTool,
        setBlindTool,
        applyPaletteTool,
        recordLookTool,
        putIntoLookTool,
        createPaletteTool,
        setSceneryTool,
        moveSceneryTool,
        setCueEventsTool,
        runFixtureCommandTool,
        getBuskPadsTool,
        setBuskPadsTool,
        setBuskLayoutTool,
        listSurfacesTool,
        getSurfaceMappingTool,
        setSurfaceMappingTool,
    )

    /**
     * Execute a tool by name and return a JSON result string.
     */
    suspend fun executeTool(name: String, input: JsonObject): ToolExecutionResult {
        toolDefs.firstOrNull { it.name == name }?.let { def -> undeclaredArgumentRefusal(def, input)?.let { return errorResult(it) } }
        return try {
            when (name) {
                "create_look" -> executeCreateLook(input)
                "update_look" -> executeUpdateLook(input)
                "delete_look" -> executeDeleteLook(input)
                "harden_values" -> executeHardenValues(input)
                "apply_look" -> executeApplyLook(input)
                "set_bpm" -> executeSetBpm(input)
                "create_speed_master" -> executeCreateSpeedMaster(input)
                "clear_fx" -> executeClearFx(input)
                "park_channel" -> executeParkChannel(input)
                "unpark_channel" -> executeUnparkChannel(input)
                "aim_fixtures" -> executeAimFixtures(input)
                "get_current_state" -> executeGetCurrentState(input)
                "get_show_runs" -> showTime.getShowRuns(input)
                "set_show_run" -> showTime.setShowRun(input)
                "create_cue" -> executeCreateCue(input)
                "get_cue" -> cueReading.getCue(input)
                "get_cue_transition" -> transitions.getCueTransition(input)
                "set_cue_transition" -> transitions.setCueTransition(input)
                "apply_cue" -> executeApplyCue(input)
                "stop_cue" -> executeStopCue(input)
                "create_cue_stack" -> executeCreateCueStack(input)
                "activate_cue_stack" -> executeActivateCueStack(input)
                "deactivate_cue_stack" -> executeDeactivateCueStack(input)
                "advance_cue_stack" -> executeAdvanceCueStack(input)
                "add_cue_to_stack" -> executeAddCueToStack(input)
                "remove_cue_from_stack" -> executeRemoveCueFromStack(input)
                "move_cue_to_stack" -> executeMoveCueToStack(input)
                "set_standby" -> executeSetStandby(input)
                "go_cue_stack" -> executeGoCueStack(input)
                "record_cue" -> executeRecordCue(input)
                "include_into_programmer" -> executeInclude(input)
                "update_from_programmer" -> executeUpdate(input)
                "set_programmer" -> programmer.setProgrammer(input)
                "apply_fx" -> programmer.applyFx(input)
                "clear_programmer" -> programmer.clearProgrammer(input)
                "set_blind" -> programmer.setBlind(input)
                "apply_palette" -> programmer.applyPalette(input)
                "record_look" -> programmer.recordLook(input)
                "put_into_look" -> programmer.putIntoLook(input)
                "create_palette" -> executeCreatePalette(input)
                "set_scenery" -> executeSetScenery(input)
                "move_scenery" -> executeMoveScenery(input)
                "set_cue_events" -> executeSetCueEvents(input)
                RUN_FIXTURE_COMMAND -> executeRunFixtureCommand(input)
                "get_busk_pads" -> buskPads.getBuskPads()
                "set_busk_pads" -> buskPads.setBuskPads(input)
                "set_busk_layout" -> buskLayout.setBuskLayout(input)
                "list_surfaces" -> surfaces.listSurfaces()
                "get_surface_mapping" -> surfaces.getSurfaceMapping(input)
                "set_surface_mapping" -> surfaces.setSurfaceMapping(input)
                else -> ToolExecutionResult(
                    success = false,
                    description = "Unknown tool: $name",
                    result = """{"error": "Unknown tool: $name"}"""
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult(
                success = false,
                description = "Error executing $name: ${e.message}",
                // Built rather than interpolated: a message holding a backslash or a newline made
                // the hand-escaped string invalid JSON.
                result = buildJsonObject { put("error", e.message ?: "Unknown error") }.toString(),
            )
        }
    }

    // ─── Tool Executors ────────────────────────────────────────────────────

    private fun executeCreateLook(input: JsonObject): ToolExecutionResult {
        val name = input["name"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            ?: return errorResult("Missing 'name'")
        val notes = input["description"]?.jsonPrimitive?.contentOrNull
        val fxArray = input["fx"]?.jsonArray ?: JsonArray(emptyList())
        val valuesArray = input["values"]?.jsonArray ?: JsonArray(emptyList())
        val sceneryArray = input["scenery"]?.jsonArray
        if (fxArray.isEmpty() && valuesArray.isEmpty() && sceneryArray.isNullOrEmpty()) {
            return errorResult("Give 'values', 'fx', 'scenery', or any mix of them")
        }

        val fxSkips = ArrayList<FxSkipAt>()
        val effects = parseLookFxList(fxArray, fxSkips)

        val apply = input["apply"]?.jsonPrimitive?.booleanOrNull ?: false

        val values = resolveLookValues(state.show.fixtures, valuesArray, state.show.paletteRegistry::snapshot)
        if (values.problems.isNotEmpty()) return errorResult(values.problems.joinToString("; "))
        validateLookRows(values.rows)?.let { return errorResult(it) }

        val project = state.projectManager.currentProject
        val scenery = sceneryArray?.let { items ->
            val problems = mutableListOf<String>()
            val writes = transaction(state.database) {
                parseToolSceneryList(items, sceneryElementsOf(project), SceneryOwnerKind.LOOK, "scenery", problems)
            }
            if (problems.isNotEmpty()) return errorResult(problems.joinToString("; "))
            writes
        }.orEmpty()
        val look = transaction(state.database) {
            if (!DaoLook.find { (DaoLooks.project eq project.id) and (DaoLooks.name eq name) }.empty()) {
                return@transaction null
            }
            val created = DaoLook.new {
                this.name = name
                this.notes = notes
                this.project = project
            }
            writeLookChildren(created, values.rows, effects, created = true)
            replaceLookScenery(created, scenery)
            created
        } ?: return errorResult("A look named '$name' already exists in this project")
        state.show.fixtures.lookListChanged()

        val lookId = look.id.value

        val pressed = if (apply) pressLook(lookId, cycle = null) else null

        return ToolExecutionResult(
            success = true,
            description = "Created look '$name' (id=$lookId, ${values.rows.size} values, ${effects.size} FX)" +
                (pressed?.let { ", ${it.action} it" } ?: ""),
            result = buildJsonObject {
                put("lookId", lookId)
                put("name", name)
                put("valueCount", values.rows.size)
                put("fxCount", effects.size)
                putLookValues(values)
                putFxSkips(fxSkips)
                pressed?.let {
                    put("action", it.action)
                    put("appliedFxCount", it.fxCount)
                }
            }.toString()
        )
    }

    /**
     * `update_look`: the REST `PUT /looks/{id}`'s edit from the tool's shape. Each list given
     * replaces that part of the Look and an omitted one is left alone; every part is checked before
     * anything is written.
     */
    private fun executeUpdateLook(input: JsonObject): ToolExecutionResult {
        val lookId = input["lookId"]?.jsonPrimitive?.intOrNull ?: return errorResult("Missing 'lookId'")
        val name = input.present("name")?.let { raw ->
            (raw as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: return errorResult("'name' must not be blank")
        }
        val notesGiven = "description" in input
        val notes = input.present("description")?.jsonPrimitive?.contentOrNull
        val valuesArray = input.present("values")?.let { it as? JsonArray ?: return errorResult("'values' must be an array") }
        val fxArray = input.present("fx")?.let { it as? JsonArray ?: return errorResult("'fx' must be an array") }
        val sceneryArray = input.present("scenery")?.let { it as? JsonArray ?: return errorResult("'scenery' must be an array") }
        if (name == null && !notesGiven && valuesArray == null && fxArray == null && sceneryArray == null) {
            return errorResult("Give 'name', 'description', 'values', 'fx' or 'scenery' to change")
        }

        val values = valuesArray?.let { resolveLookValues(state.show.fixtures, it, state.show.paletteRegistry::snapshot) }
        if (values != null) {
            if (values.problems.isNotEmpty()) return errorResult(values.problems.joinToString("; "))
            validateLookRows(values.rows)?.let { return errorResult(it) }
        }
        val fxSkips = ArrayList<FxSkipAt>()
        val heldUnnamed = fxArray?.let {
            transaction(state.database) {
                DaoLook.findById(lookId)?.effects?.filter { it.attribute == null }?.mapTo(HashSet()) { HeldFx(it.targetType, it.targetKey, it.fxType) }
            }
        }.orEmpty()
        val effects = fxArray?.let { parseLookFxList(it, fxSkips, heldUnnamed) }
        effects?.let { validateLookFx(it, state.show.fxRegistry) }?.let { return errorResult(it) }

        val project = state.projectManager.currentProject
        val scenery = sceneryArray?.let { items ->
            val problems = mutableListOf<String>()
            val writes = transaction(state.database) {
                parseToolSceneryList(items, sceneryElementsOf(project), SceneryOwnerKind.LOOK, "scenery", problems)
            }
            if (problems.isNotEmpty()) return errorResult(problems.joinToString("; "))
            writes
        }

        val probe = if (values != null || effects != null || scenery != null) {
            transaction(state.database) { DaoLook.findById(lookId)?.takeIf { it.project.id == project.id }?.uuid }?.let { LookImpactProbe(state, it) }
        } else {
            null
        }
        var refusal: String? = null
        val written = transaction(state.database) {
            val look = DaoLook.findById(lookId)?.takeIf { it.project.id == project.id }
                ?: run { refusal = "Look not found: $lookId"; return@transaction null }
            if (name != null && name != look.name) {
                if (!DaoLook.find { (DaoLooks.project eq project.id) and (DaoLooks.name eq name) }.empty()) {
                    refusal = "A look named '$name' already exists in this project"
                    return@transaction null
                }
                look.name = name
            }
            if (notesGiven) look.notes = notes
            if (values != null || effects != null) writeLookChildren(look, values?.rows, effects)
            scenery?.let { replaceLookScenery(look, it) }
            look.name to look.uuid
        }
        val (lookName, uuid) = written ?: return errorResult(refusal ?: "Look not found: $lookId")
        val contentsChanged = values != null || effects != null
        // A contents change moves every live cue layering the Look, as the REST edit does. The list
        // signal is what the library, the busk pads and the live scenery read a rename, new notes or
        // new scenery from.
        val republished = if (contentsChanged) republishForLookEdit(state, uuid) else null
        if (name != null || notesGiven || scenery != null) state.show.fixtures.lookListChanged()
        val impact = probe?.let { p -> currentContents(state, uuid)?.let(p::against) }

        val changed = listOfNotNull(
            "name".takeIf { name != null },
            "description".takeIf { notesGiven },
            "values".takeIf { values != null },
            "fx".takeIf { effects != null },
            "scenery".takeIf { scenery != null },
        )
        return ToolExecutionResult(
            success = true,
            description = "Updated look '$lookName' (id=$lookId): ${changed.joinToString(", ")}" +
                (impact?.let { "; ${impactSentence(it.changed, it.kept)}" } ?: ""),
            result = buildJsonObject {
                put("lookId", lookId)
                put("name", lookName)
                putImpact(impact)
                put("changed", buildJsonArray { changed.forEach { add(it) } })
                values?.let { put("valueCount", it.rows.size); putLookValues(it) }
                effects?.let { put("fxCount", it.size); putFxSkips(fxSkips) }
                scenery?.let { put("sceneryCount", it.size) }
                republished?.let { r -> put("cuesRepublished", buildJsonArray { r.cuesRepublished.forEach { add(it) } }) }
            }.toString(),
        )
    }

    /** `delete_look`: the REST delete, refused while a cue layers the Look unless `force`. */
    private fun executeDeleteLook(input: JsonObject): ToolExecutionResult {
        val lookId = input["lookId"]?.jsonPrimitive?.intOrNull ?: return errorResult("Missing 'lookId'")
        val force = input["force"]?.jsonPrimitive?.booleanOrNull ?: false
        return when (val outcome = performLookDelete(state, state.projectManager.currentProject, lookId, force)) {
            LookDeleteOutcome.NotFound -> errorResult("Look not found: $lookId")
            is LookDeleteOutcome.InUse -> {
                val message = "Look $lookId is still used by ${outcome.usage.describe()} — pass force: true to delete it " +
                    "and those layers with it"
                ToolExecutionResult(
                    success = false,
                    description = message,
                    result = buildJsonObject {
                        put("error", message)
                        put("code", CODE_LOOK_IN_USE)
                        put("layerCount", outcome.usage.layerCount)
                        put("cueIds", buildJsonArray { outcome.usage.cueIds.forEach { add(it) } })
                        put("cueNames", buildJsonArray { outcome.usage.cueNames.forEach { add(it) } })
                    }.toString(),
                )
            }
            is LookDeleteOutcome.Deleted -> ToolExecutionResult(
                success = true,
                description = "Deleted look '${outcome.name}' (id=$lookId)",
                result = buildJsonObject {
                    put("lookId", lookId)
                    put("deleted", true)
                }.toString(),
            )
        }
    }

    /** `POST /looks/{id}/harden` and `/cues/{id}/harden` as a tool (palette-references plan D9). */
    private fun executeHardenValues(input: JsonObject): ToolExecutionResult {
        val lookId = input["lookId"]?.jsonPrimitive?.intOrNull
        val cueId = input["cueId"]?.jsonPrimitive?.intOrNull
        if ((lookId == null) == (cueId == null)) return errorResult("Give exactly one of 'lookId' and 'cueId'")
        val rowUuids = input["rowUuids"]?.jsonArray?.map { item ->
            val raw = item.jsonPrimitive.contentOrNull.orEmpty()
            runCatching { java.util.UUID.fromString(raw) }.getOrNull() ?: return errorResult("'$raw' is not a row uuid")
        }?.toSet()
        val project = state.projectManager.currentProject
        historyLabel("Copy the values")
        if (lookId != null) {
            val outcome = transaction(state.database) {
                val look = DaoLook.findById(lookId)?.takeIf { it.project.id == project.id } ?: return@transaction null
                look.uuid to hardenLookRows(state, look, rowUuids)
            } ?: return errorResult("Look not found: $lookId")
            val (hardened, kept) = outcome.second
            if (hardened > 0) republishForLookEdit(state, outcome.first)
            return ToolExecutionResult(
                success = true,
                description = "Copied the values of $hardened reference row(s) in look $lookId" + keptNote(kept),
                result = buildJsonObject { put("lookId", lookId); put("hardened", hardened); put("kept", kept) }.toString(),
            )
        }
        val hardened = transaction(state.database) {
            val cue = DaoCue.findById(cueId!!)?.takeIf { it.project.id == project.id } ?: return@transaction null
            hardenCueRows(state, cue, rowUuids)
        } ?: return errorResult("Cue not found: $cueId")
        if (hardened.hardened > 0) republishCuesAfterHarden(state, setOf(cueId!!))
        return ToolExecutionResult(
            success = true,
            description = "Copied the values of ${hardened.hardened} reference row(s) in cue $cueId" + keptNote(hardened.kept),
            result = buildJsonObject { put("cueId", cueId); put("hardened", hardened.hardened); put("kept", hardened.kept) }.toString(),
        )
    }

    private fun keptNote(kept: Int) =
        if (kept == 0) "" else "; $kept left as references, since a head they reach has no value to keep (not patched, or never resolved since the desk started)"

    /** A Look's stored values and the heads they skipped, as create_look and update_look answer them. */
    private fun JsonObjectBuilder.putLookValues(values: ResolvedLookValues) {
        putJsonArray("values") {
            values.rows.forEach { row ->
                addJsonObject {
                    put("target", buildJsonObject { put("type", row.targetType); put("key", row.targetKey) })
                    row.elementKey?.let { put("elementKey", it) }
                    put("attribute", row.attribute)
                    put("value", row.value)
                }
            }
        }
        putValueSkips(values.skipped)
    }

    private fun executeApplyLook(input: JsonObject): ToolExecutionResult {
        val lookId = input["lookId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'lookId'")
        val cycle = input["cycle"]?.jsonPrimitive?.doubleOrNull
        if (input["asValues"]?.jsonPrimitive?.booleanOrNull == true) return applyLookValues(lookId, cycle)

        val outcome = pressLook(lookId, cycle) ?: return errorResult("Look not found: $lookId")
        return ToolExecutionResult(
            success = true,
            description = "${outcome.action} look $lookId (${outcome.fxCount} FX)",
            result = buildJsonObject {
                put("action", outcome.action)
                put("fxCount", outcome.fxCount)
            }.toString()
        )
    }

    /** `asValues`: the Look's values and effects into the programmer's own, as `POST /looks/{id}/apply`. */
    private fun applyLookValues(lookId: Int, cycle: Double?): ToolExecutionResult {
        val look = lookSource(lookId) ?: return errorResult("Look not found: $lookId")
        val response = applyLookAsValues(state, look, fadeMs = null, cycle)
        return ToolExecutionResult(
            success = true,
            description = "Applied look $lookId as values: ${response.written} value(s), ${response.fxIds.size} FX",
            result = buildJsonObject {
                put("written", response.written)
                put("fxIds", buildJsonArray { response.fxIds.forEach { add(JsonPrimitive(it)) } })
            }.toString(),
        )
    }

    private fun lookSource(lookId: Int): LayerSource? {
        val project = state.projectManager.currentProject
        return transaction(state.database) {
            DaoLook.findById(lookId)?.takeIf { it.project.id == project.id }?.layerSource()
        }
    }

    /**
     * Toggle a Look as a programmer layer — the layer the busking pads add, so the AI and the pads
     * toggle the *same* thing rather than two mechanisms that each think they own the Look. A Look
     * is pressed whole (absolute-looks plan P1): no targets, so a call's `targets` are not read.
     * Null for a Look the current project lacks.
     */
    private fun pressLook(lookId: Int, cycle: Double?): ToggleOutcome? {
        val look = lookSource(lookId) ?: return null
        return state.show.programmerLayerStack.toggle(source = look, targets = emptyList(), cycleOverride = cycle)
    }

    private fun parseTargets(array: JsonArray): List<CueTargetDto> = array.map { t ->
        val obj = t.jsonObject
        CueTargetDto(
            type = obj["type"]!!.jsonPrimitive.content,
            key = obj["key"]!!.jsonPrimitive.content,
        )
    }

    private fun executeSetBpm(input: JsonObject): ToolExecutionResult {
        val bpmInput = input["bpm"]?.takeUnless { it is JsonNull }
        val bpm = bpmInput?.let { (it as? JsonPrimitive)?.doubleOrNull ?: return errorResult("'bpm' must be a number") }
        val resync = input["resync"]?.jsonPrimitive?.booleanOrNull == true
        val hold = input["hold"]?.jsonPrimitive?.booleanOrNull == true
        if (bpm == null && !resync) return errorResult("Give 'bpm', 'resync': true, or both")
        if (bpm == null && hold) return errorResult("'hold' needs a 'bpm' to hold the master at")
        // Omitting the reference still means the global tempo — master 1 — which is what the
        // tool meant before the bank existed. Routed through the bank either way so the change
        // is tracked, pushed, and written through like any other tempo write.
        val requested = input["speedMasterUuid"]?.jsonPrimitive?.contentOrNull
        val master = resolveSpeedMaster(requested)
            ?: return errorResult(unknownSpeedMasterMessage(requested))
        val held = bpm != null && hold
        if (held) {
            val uuid = master.uuid ?: return errorResult("The project is still loading; try again")
            when (val outcome = state.programmerTempo.set(uuid, bpm)) {
                is uk.me.cormack.lighting7.state.ProgrammerTempo.Outcome.Refused -> return errorResult(outcome.message)
                uk.me.cormack.lighting7.state.ProgrammerTempo.Outcome.Applied -> {}
            }
        } else if (bpm != null) {
            // The bank looks the uuid up again, so a master deleted between the two lookups makes
            // this a dropped write — report that rather than the success the resolve implied. A
            // follower is refused distinctly: the fix is to unlink it or retune master 1, not to
            // retry with another uuid.
            tempoRefusal(
                state.show.fxEngine.speedMasters.setBpm(master.uuid, bpm, uk.me.cormack.lighting7.models.SpeedMasterSource.MANUAL),
                requested,
            ) { "${it.describe}. From here, retune Master 1 instead: its followers move with it." }?.let { return it }
        }
        if (resync) {
            tempoRefusal(state.show.fxEngine.speedMasters.resync(master.uuid), requested) { it.describeResync }
                ?.let { return it }
        }
        val description = listOfNotNull(
            bpm?.let { if (held) "Held ${master.name} at $it BPM in the programmer" else "Set ${master.name} to $it BPM" },
            "Resynced ${master.name}'s FX".takeIf { resync },
        ).joinToString("; ")
        return ToolExecutionResult(
            success = true,
            description = description,
            result = buildJsonObject {
                bpm?.let { put("bpm", it) }
                if (held) put("held", true)
                if (resync) put("resynced", true)
                put("speedMasterIndex", master.index)
                put("name", master.name)
                master.uuid?.let { put("speedMasterUuid", it.toString()) }
            }.toString()
        )
    }

    /**
     * The tool's error for a refused or dropped bank write, or null when it applied. A follower's
     * refusal is the shared phrasing ([followerMessage]) plus whatever this surface adds, per
     * RefusedFollower.describe's contract — a wording change lands in one place.
     */
    private inline fun tempoRefusal(
        outcome: uk.me.cormack.lighting7.fx.SpeedMasterBank.TempoWriteOutcome,
        requested: String?,
        followerMessage: (uk.me.cormack.lighting7.fx.SpeedMasterBank.TempoWriteOutcome.RefusedFollower) -> String,
    ): ToolExecutionResult? = when (outcome) {
        is uk.me.cormack.lighting7.fx.SpeedMasterBank.TempoWriteOutcome.Applied -> null
        is uk.me.cormack.lighting7.fx.SpeedMasterBank.TempoWriteOutcome.UnknownMaster ->
            errorResult(unknownSpeedMasterMessage(requested))
        is uk.me.cormack.lighting7.fx.SpeedMasterBank.TempoWriteOutcome.RefusedFollower -> errorResult(followerMessage(outcome))
        is uk.me.cormack.lighting7.fx.SpeedMasterBank.TempoWriteOutcome.OutOfRange -> errorResult(outcome.describe)
    }

    private fun executeCreateSpeedMaster(input: JsonObject): ToolExecutionResult {
        val request = CreateSpeedMasterRequest(
            name = input["name"]?.jsonPrimitive?.contentOrNull,
            bpm = input["bpm"]?.jsonPrimitive?.doubleOrNull,
            notes = input["notes"]?.jsonPrimitive?.contentOrNull,
        )
        // Same helper the REST route uses, so an AI-created master is indistinguishable from a
        // UI-created one — including the bank reload that makes its uuid resolvable straight away
        // by the effect-authoring tools below.
        return when (val outcome = createSpeedMaster(state, state.projectManager.currentProject, request)) {
            is CreateSpeedMasterOutcome.Invalid -> errorResult(outcome.error)
            is CreateSpeedMasterOutcome.Conflict -> errorResult(outcome.error)
            is CreateSpeedMasterOutcome.Created -> ToolExecutionResult(
                success = true,
                description = "Created speed master '${outcome.dto.name}' " +
                        "(index ${outcome.dto.masterIndex}, ${outcome.dto.bpm} BPM)",
                result = buildJsonObject {
                    put("speedMasterId", outcome.dto.id)
                    put("speedMasterUuid", outcome.dto.uuid)
                    put("masterIndex", outcome.dto.masterIndex)
                    put("name", outcome.dto.name)
                    put("bpm", outcome.dto.bpm)
                }.toString()
            )
        }
    }

    private fun executeClearFx(input: JsonObject): ToolExecutionResult {
        val targets = input["targets"]?.jsonArray

        if (targets == null || targets.isEmpty()) {
            state.show.fxEngine.clearAllFx()
            return ToolExecutionResult(
                success = true,
                description = "Cleared all FX",
                result = """{"cleared": "all"}"""
            )
        }

        var totalRemoved = 0
        val refs = targets.mapNotNull { target ->
            val obj = target.jsonObject
            TargetRef.ofOrNull(obj["type"]!!.jsonPrimitive.content, obj["key"]!!.jsonPrimitive.content)
        }
        for (ref in refs) {
            totalRemoved += when (ref) {
                is TargetRef.Group -> state.show.fxEngine.removeFxForGroup(ref.key)
                is TargetRef.Fixture -> state.show.fxEngine.removeFxForFixture(ref.key)
            }
        }
        totalRemoved += state.show.fxEngine.removeSelectionFxWithin(refs)

        return ToolExecutionResult(
            success = true,
            description = "Cleared $totalRemoved FX",
            result = """{"removedCount": $totalRemoved}"""
        )
    }

    private suspend fun executeGetCurrentState(input: JsonObject): ToolExecutionResult {
        val include = input["include"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet()
            ?: CURRENT_STATE_PARTS
        val unknown = include - CURRENT_STATE_PARTS
        if (unknown.isNotEmpty()) {
            return errorResult("Unknown 'include' value(s): ${unknown.joinToString()}. Known: ${CURRENT_STATE_PARTS.joinToString()}")
        }

        val result = buildJsonObject {
            if ("bpm" in include) {
                put("bpm", state.show.fxEngine.masterClock.bpm.value)
                put("clockRunning", state.show.fxEngine.masterClock.isRunning.value)
            }

            if ("speed_masters" in include) {
                // The uuids belong here as well as in `describe_rig`: every effect-authoring
                // tool takes a `speedMasterUuid`, and a master created mid-conversation (by
                // `create_speed_master`, or by the operator at the desk) is unnameable until the
                // model can read its uuid back. A `describe_rig` answer is a snapshot of when it
                // was called.
                put("speedMasters", buildJsonArray {
                    for (master in state.show.fxEngine.speedMasters.masterStates()) {
                        addJsonObject {
                            // Absent before the bank has loaded its rows, and only for master 1.
                            // Omitting the reference is exactly what names master 1 anyway, so
                            // there is nothing the model loses by the key not being there.
                            master.uuid?.let { put("uuid", it.toString()) }
                            put("index", master.index)
                            put("name", master.name)
                            put("bpm", master.bpm)
                            put("isRunning", master.isRunning)
                            // Routing/follow settings, so the model knows a follower's tempo
                            // is derived (set_bpm refuses it) and which master an unassigned
                            // effect of each family will land on.
                            master.family?.let { put("family", it) }
                            master.followNum?.let { put("followNum", it) }
                            master.followDen?.let { put("followDen", it) }
                            master.followTargetUuid?.let { put("followTargetUuid", it.toString()) }
                        }
                    }
                })
            }

            if ("active_fx" in include) {
                put("activeFx", buildJsonArray {
                    for (effect in state.show.fxEngine.getActiveFx()) {
                        addJsonObject {
                            put("id", effect.id)
                            // The registration id, not the display name: the model echoes this
                            // straight back into an FX tool, and a user-defined effect's name
                            // resolves to nothing in the registry.
                            put("fxType", effect.fxTypeId)
                            put("targetKey", effect.target.targetKey)
                            put("attribute", effect.target.attribute)
                            put("isGroupTarget", effect.isGroupFx)
                            put("targetType", effect.target.targetRef.discriminator)
                            (effect.target.targetRef as? FxTargetRef.SelectionRef)?.let { ref ->
                                put("targets", buildJsonArray {
                                    for (item in ref.items) addJsonObject {
                                        put("type", item.discriminator)
                                        put("key", item.key)
                                    }
                                })
                            }
                            put("cycle", effect.timing.cycle)
                            // Beat-timing plan D8: a step FX says what its cycle counts, null or not.
                            if (effect.effect.stepCount != null) put("cycleUnit", effect.timing.cycleUnit?.name ?: CycleUnit.CYCLE.name)
                            // Its own clock, followed by no master: a beat effect's Own tempo, or Natural.
                            effect.ownBpm?.let { put("ownBpm", it) }
                            if (effect.onNatural) put("natural", true)
                            // Effects plan D2, D5, D9 — each said only where it is not the default.
                            val dyn = effect.dynamics
                            if (dyn.amount != 1.0) put("amount", dyn.amount)
                            if (dyn.direction != FxDirection.FORWARD) put("direction", dyn.direction.name)
                            dyn.runs?.let { put("runs", it) }
                            // D4's shape, likewise — but an FX that steps always says its spread and
                            // unit, since one naming neither is written back one step behind (D7).
                            val steps = state.show.fxRegistry.steps(effect.fxTypeId) == true
                            if (steps || dyn.spread != 1.0) put("spread", dyn.spread)
                            if (dyn.wings != 1) put("wings", dyn.wings)
                            if (dyn.segments != 1) put("segments", dyn.segments)
                            if (dyn.parts != 0) put("parts", dyn.parts)
                            if (steps || dyn.spreadUnit != SpreadUnit.CYCLE) put("spreadUnit", dyn.spreadUnit.name)
                            if (dyn.start != FxStart.FREE) put("start", dyn.start.name)
                            put("blendMode", effect.blendMode.name)
                            put("isRunning", effect.isRunning)
                            if (dyn.bypassed) put("bypassed", true)
                            if (effect.leaving) put("leaving", true)
                            effect.cueId?.let { put("cueId", it) }
                            effect.cueStackId?.let { put("cueStackId", it) }
                        }
                    }
                })
            }

            if ("fixtures" in include) {
                put("fixtures", buildJsonArray {
                    val infrastructureKeys = state.show.fixtures.infrastructureKeys()
                    for (fixture in state.show.fixtures.fixtures) {
                        addJsonObject {
                            put("key", fixture.key)
                            put("name", fixture.fixtureName)
                            put("typeKey", fixture.typeKey)
                            put("groups", buildJsonArray {
                                state.show.fixtures.groupsForFixture(fixture.key).forEach { add(it) }
                            })
                            // Listed, so a cue or group that names it still reads, but marked the way
                            // `describe_rig` sets it apart: not lighting, and never a target to offer.
                            if (fixture.key in infrastructureKeys) put("infrastructure", true)
                        }
                    }
                })
            }

            if ("groups" in include) {
                put("groups", buildJsonArray {
                    for (group in state.show.fixtures.groups) {
                        addJsonObject {
                            put("name", group.name)
                            put("memberCount", group.allMembers.size)
                            put("capabilities", buildJsonArray {
                                group.detectCapabilities().forEach { add(it) }
                            })
                        }
                    }
                })
            }

            if ("looks" in include) {
                val project = state.projectManager.currentProject
                val looks = transaction(state.database) {
                    DaoLook.find { DaoLooks.project eq project.id }
                        .map { it.id.value to it.name }
                }
                put("looks", buildJsonArray {
                    for ((id, name) in looks) {
                        addJsonObject {
                            put("id", id)
                            put("name", name)
                        }
                    }
                })
            }

            if ("palettes" in include) {
                // Generic colour templates only: they are the ones a `pal:` colour parameter can
                // name, and the uuid is what it names them by.
                val project = state.projectManager.currentProject
                val templates = transaction(state.database) {
                    DaoPalette.find { DaoPalettes.project eq project.id }.mapNotNull { template ->
                        // [genericColourRows] owns this rule — see its doc for why the row count is
                        // not one of its clauses any more.
                        val rows = genericColourRows(
                            template.rows.toList(), { it.attribute }, { it.isDeferred },
                        ) ?: return@mapNotNull null
                        buildJsonObject {
                            put("name", template.name)
                            put("ref", "pal:${template.uuid}")
                            put("intent", rows.joinToString(" ") { it.value })
                        }
                    }
                }
                put("palettes", buildJsonArray { templates.forEach { add(it) } })
            }

            if ("cues" in include) {
                val project = state.projectManager.currentProject
                val cues = transaction(state.database) {
                    val all = DaoCue.find { DaoCues.project eq project.id }.toList()
                    // Every place each cue has (cue model plan §3.10): a shared cue lists several, a loose one none.
                    val places = entrySlotsOf(all.map { it.id.value })
                    all.map { cue ->
                        buildJsonObject {
                            put("id", cue.id.value)
                            put("name", cue.name)
                            put("layerCount", cue.layers.count())
                            put("adHocFxCount", cue.adHocFx.count())
                            putJsonArray("entries") {
                                places[cue.id.value].orEmpty().forEach { slot ->
                                    addJsonObject {
                                        put("entryId", slot.entry.id.value)
                                        put("stackId", slot.entry.stackId)
                                        put("stackName", slot.entry.stack.name)
                                        slot.entry.cueNumber?.let { put("number", it) }
                                    }
                                }
                            }
                        }
                    }
                }
                put("cues", buildJsonArray { cues.forEach { add(it) } })
            }

            if ("cue_stacks" in include) {
                val project = state.projectManager.currentProject
                val manager = state.show.cueStackManager
                val stacks = transaction(state.database) {
                    DaoCueStack.find { DaoCueStacks.project eq project.id }
                        .orderBy(DaoCueStacks.name to SortOrder.ASC)
                        .map { stack ->
                            val activeCueId = manager.getActiveCueId(stack.id.value)
                            val cueCount = DaoCueStackEntry.find {
                                (DaoCueStackEntries.stack eq stack.id) and (DaoCueStackEntries.cue.isNotNull())
                            }.count()
                            buildJsonObject {
                                put("id", stack.id.value)
                                put("name", stack.name)
                                put("cueCount", cueCount)
                                put("loop", stack.loop)
                                if (stack.type == CueStackType.STACK.name) {
                                    // Off is a busk stack, which the show's playhead never reaches.
                                    put("inRunningOrder", stack.inRunningOrder)
                                    put("releaseAtEnd", stack.releaseAtEnd)
                                    if (stack.continueAtEnd) put("continueAtEnd", true)
                                    put("releaseTimeMs", stack.releaseTime.toMillis())
                                    if (!stack.inRunningOrder) put("overShow", stack.overShow.name)
                                    if (manager.runState.isReleasedAtEnd(stack.id.value)) put("releasedAtEnd", true)
                                }
                                put("isActive", activeCueId != null)
                                manager.getActiveEntryId(stack.id.value)?.let { put("activeEntryId", it) }
                                activeCueId?.let { put("activeCueId", it) }
                                if (stack.type == CueStackType.STACK.name) {
                                    // The setting, and what the stored list does with it (the static plan).
                                    val summary = stackMoveInDarkPlan(state, stack, rigLoaded = true).summary
                                    put("moveInDark", buildJsonObject {
                                        val settings = stack.moveInDarkSettings
                                        put("on", settings.on)
                                        put("when", settings.whenMode.name)
                                        put("delayMs", settings.delay.toMillis())
                                        put("timeMs", settings.time.toMillis())
                                        putJsonArray("families") { settings.families.sortedBy { it.ordinal }.forEach { add(it.name) } }
                                        put("headsMovedInDark", summary.heads)
                                        put("cuesWithMoves", summary.cues)
                                        put("headsMovingLit", summary.live)
                                        put("cuesOff", summary.off)
                                    })
                                }
                            }
                        }
                }
                put("cueStacks", buildJsonArray { stacks.forEach { add(it) } })
                // What each replacing stack holds now (busk-stack plan D7, D8): the values it sets,
                // and the effects under it it holds back, which resume in phase as it fades.
                val replacing = state.show.fxEngine.replacing()
                if (replacing.isNotEmpty()) put("replacing", buildJsonArray {
                    for (group in replacing) addJsonObject {
                        group.stackId?.let { put("stackId", it) }
                        // A cue's own group: a loose press keeps a replacing stack's cue replacing.
                        if (group.stackId == null) {
                            put("cueId", -group.group)
                            put("cueHeldLoose", true)
                        }
                        putJsonArray("holds") {
                            for (key in group.keys) addJsonObject {
                                put("target", key.fixtureKey)
                                put("attribute", key.attribute)
                                key.value?.let { put("value", it.serialize()) }
                                if (key.weight < 1.0) put("weight", key.weight)
                            }
                        }
                        if (group.heldBack.isNotEmpty()) putJsonArray("holdsBackFx") {
                            for (fx in group.heldBack) addJsonObject {
                                put("fxId", fx.fxId)
                                put("target", fx.fixtureKey)
                                put("attribute", fx.attribute)
                                put("paintsAt", fx.leaves)
                            }
                        }
                    }
                })
            }

            if ("cue_run" in include) {
                // What the *next* GO will fire, which `cue_stacks` above cannot say: it reports
                // the live cue, and "next" is server-owned (an armed standby, else the positional
                // successor). A model asked to "hold, then go" has to be able to read the arming
                // it just made. Only stacks that have run state at all appear — the same set the
                // WebSocket connect snapshot walks — and the whole walk shares one transaction,
                // since `runStateFor` would otherwise open one per stack.
                val runState = state.show.cueStackManager.runState
                val frames = transaction(state.database) {
                    runState.stacksWithRunState().sorted().map { runState.runStateFor(state, it) }
                }
                put("cueRun", buildJsonArray {
                    for (frame in frames) {
                        addJsonObject {
                            put("stackId", frame.stackId)
                            frame.activeEntryId?.let { put("activeEntryId", it) }
                            frame.activeCueId?.let { put("activeCueId", it) }
                            frame.nextEntryId?.let { put("nextEntryId", it) }
                            frame.nextCueId?.let { put("nextCueId", it) }
                            frame.standbyEntryId?.let { put("standbyEntryId", it) }
                            put("nextIsArmed", frame.nextIsArmed)
                            frame.fadeDurationMs?.let { put("fadeDurationMs", it) }
                            frame.transitionDurationMs?.let { put("transitionDurationMs", it) }
                            // Only present while a fade is actually running.
                            frame.fadeElapsedMs?.let { put("fadeElapsedMs", it) }
                            put("autoAdvance", frame.autoAdvance)
                            frame.autoAdvanceDelayMs?.let { put("autoAdvanceDelayMs", it) }
                            if (frame.releasedAtEnd) put("releasedAtEnd", true)
                            // The heads Move in dark is watching or holding now, for which entry.
                            val dark = state.show.moveInDark.statusOf(frame.stackId).values
                            if (dark.isNotEmpty()) putJsonArray("movesInDark") {
                                for (head in dark) addJsonObject {
                                    put("target", head.head)
                                    put("entryId", head.targetEntryId)
                                    put("cueId", head.targetCueId)
                                    put("state", head.state.name)
                                    head.remainingMs?.let { put("remainingMs", it) }
                                    putJsonArray("families") { head.families.sortedBy { it.ordinal }.forEach { add(it.name) } }
                                }
                            }
                        }
                    }
                })
            }

            if ("cue_holds" in include) {
                // What holds every live cue (cue model plan P3) — the frame `cueHolds.state` carries. A
                // cue live in two places is one contribution, held until its last hold lets go.
                val frame = state.cueHoldsFrame.value
                put("cueHolds", buildJsonArray {
                    if (frame.projectId == state.projectManager.currentProject.id.value) {
                        for (cue in frame.cues) {
                            addJsonObject {
                                put("cueId", cue.cueId)
                                put("priority", cue.priority)
                                cue.stackId?.let { put("stackId", it) }
                                if (cue.edited) put("editedSinceGo", true)
                                putJsonArray("holds") {
                                    for (hold in cue.holds) {
                                        addJsonObject {
                                            when (hold) {
                                                is CueHold.Stack -> { put("kind", "STACK"); put("stackId", hold.stackId); put("entryId", hold.entryId) }
                                                is CueHold.Loose -> put("kind", "LOOSE")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                })
            }

            if ("programmer" in include) {
                // The AI mutates the programmer itself — and `apply_look` and `apply_palette` (unless
                // `asValues`) and `create_look`'s `apply` go through `programmerLayerStack.toggle`,
                // which *toggles*: without being able to read the stack back, a model asked to "add
                // the wash" a second time takes it off stage instead.
                val store = state.show.programmerStore
                put("programmer", buildJsonObject {
                    put("blind", store.blind)
                    put("layers", buildJsonArray {
                        for (layer in store.layers) {
                            addJsonObject {
                                put("layerId", layer.layerId)
                                put("sourceKind", layer.source.kind.name)
                                put("sourceId", layer.source.id)
                                put("sourceName", layer.source.name)
                                put("sortOrder", layer.sortOrder)
                                put("enabled", layer.enabled)
                                put("blendMode", layer.blendMode)
                                put("amount", layer.amount)
                                put("targets", buildJsonArray {
                                    for (target in layer.targets) {
                                        addJsonObject {
                                            put("type", target.type)
                                            put("key", target.key)
                                        }
                                    }
                                })
                            }
                        }
                    })
                    // The winning slot, and the layer's value an own one covers.
                    put("entries", buildJsonArray {
                        val contributing = store.layers.contributing()
                        val entries = store.entries()
                            .sortedWith(compareBy({ it.fixtureKey }, { it.attribute }))
                        for (entry in entries) {
                            val top = entry.slots.first()
                            addJsonObject {
                                put("targetKey", entry.fixtureKey)
                                put("attribute", entry.attribute)
                                put("value", top.value.resolved.serialize())
                                put("owner", top.owner.id)
                                put("touched", top.touched)
                                if (top.owner != ProgrammerOwner.LAYERS && top.owner != ProgrammerOwner.CHECK) {
                                    store.layerValueOf(entry, contributing)?.let { (layer, value) ->
                                        put("covers", coveredLayerJson(layer.layerId, layer.source.toDto(), value.serialize()))
                                    }
                                }
                            }
                        }
                    })
                    // The raw-channel sideband is deliberately absent: no tool on this surface
                    // writes or clears a channel, so it would be state the model can read and
                    // never act on.
                    store.lastIncludedTarget?.let { target ->
                        put("lastIncluded", buildJsonObject {
                            put("kind", target.kind.name)
                            put("targetId", target.targetId)
                            target.entryId?.let { put("entryId", it) }
                        })
                    }
                    // The scenery the programmer holds (move_scenery, the rail's Scenery band): each element
                    // by name with the states held. Staged rather than shown while `blind`.
                    put("scenery", programmerSceneryJson())
                    // The tempos it holds (set_bpm with hold, the FX editor's Tap, a rail card's
                    // Capture): each master by name; `staged` while `blind` and not yet running.
                    put("tempos", programmerTemposJson())
                })
            }
            if ("selection" in include) {
                // The desk's one shared selection (state.DeskSelection): what the busk view and a
                // selection-relative surface control act on. Read-only here — every tool on this
                // surface passes explicit targets, so the model reads it for context, not to act
                // through it.
                val selection = state.deskSelection
                val snapshot = selection.state.value
                put("selection", buildJsonObject {
                    put("targets", buildJsonArray {
                        for (target in snapshot.targets) {
                            addJsonObject {
                                put("type", target.type)
                                put("key", target.key)
                            }
                        }
                    })
                    // The attribute mask a press on this selection is narrowed to, and who moved
                    // it last (multi-screen plan D2/D7). Both null when unmasked / unmoved, and
                    // written as null rather than omitted so the model sees the two keys exist.
                    put("families", snapshot.families?.let { families ->
                        buildJsonArray { families.toMaskNames().forEach { add(it) } }
                    } ?: JsonNull)
                    put("source", snapshot.source?.let { source ->
                        buildJsonObject {
                            put("kind", source.kind)
                            put("id", source.id)
                            put("name", source.name)
                        }
                    } ?: JsonNull)
                    put("coverage", buildJsonArray {
                        for (target in selection.coverage()) {
                            addJsonObject {
                                put("type", target.type)
                                put("key", target.key)
                            }
                        }
                    })
                })
            }
            if ("windows" in include) {
                // Every browser window signed in to the desk (state.WindowRegistry). Read-only,
                // like `selection`: no tool on this surface moves a window, so the model reads it
                // to say *which screen* something is on — and to read a `selection.source.id`
                // back to a name, which is the one cross-reference between the two objects.
                put("windows", buildJsonArray {
                    for (window in state.windowRegistry.windows.value) {
                        addJsonObject {
                            put("id", window.id)
                            put("name", window.name)
                            put("view", window.view)
                            put("fullscreen", window.fullscreen)
                            put("followsDeskSelection", window.follows)
                            put("user", window.user)
                        }
                    }
                })
            }
            if ("parked" in include) {
                // Park sits above every layer this surface writes, so a model that cannot see it
                // would apply a look, watch nothing change on a parked head, and have no way to
                // say why. Always present (empty when nothing is parked), like `windows`.
                put("parked", buildJsonArray {
                    for (parked in parkedChannelReports(state)) {
                        addJsonObject {
                            putParkedChannel(parked.universe, parked.channel, parked.value, parked.mapping)
                            put("owner", parked.owner.name)
                            parked.venueValue?.let { put("venueValue", it) }
                        }
                    }
                })
                // A show on a venue: the venue parks it has released for its run (unpark_channel on a
                // venue park), so a model can tell a channel the venue parks from one this show freed.
                if (state.show.parkManager.isOnVenue) {
                    put("releasedVenueParks", buildJsonArray {
                        for (released in releasedParkReports(state)) {
                            addJsonObject {
                                put("universe", released.universe)
                                put("channel", released.channel)
                                released.venueValue?.let { put("venueValue", it) }
                                released.mapping?.let { putChannelMapping(it) }
                            }
                        }
                    })
                }
            }

            if ("show_time" in include) showTime.clock()?.let { put("showTime", it) }
        }

        return ToolExecutionResult(
            success = true,
            description = "Retrieved current state",
            result = result.toString()
        )
    }

    /**
     * The same write as the WebSocket's `parkChannel` (`plugins/ParkSocket.kt`): [ParkManager.park]
     * persists and broadcasts `parkState`, and the provenance refresh is what moves the Channels
     * view's "parked" marker. Nothing to nudge on the controllers — they consult the park source
     * at transmit time, so the park lands on the next frame.
     *
     * The universe must be one the show outputs (the Channels view's list): a park on any other
     * address is stored and held but reaches no fixture, which is exactly the silent miss a model
     * counting universes from 1 would make.
     */
    private fun executeAimFixtures(input: JsonObject): ToolExecutionResult {
        val targetsArray = input["targets"] as? JsonArray ?: return errorResult("Missing 'targets'")
        val targets = targetsArray.map { t ->
            val obj = t as? JsonObject ?: return errorResult("Each target is an object with 'type' and 'key'")
            CueTargetDto(
                type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return errorResult("A target is missing 'type'"),
                key = obj["key"]?.jsonPrimitive?.contentOrNull ?: return errorResult("A target is missing 'key'"),
            )
        }
        val x = input["x"]?.jsonPrimitive?.doubleOrNull ?: return errorResult("Missing 'x'")
        val y = input["y"]?.jsonPrimitive?.doubleOrNull ?: return errorResult("Missing 'y'")
        val z = input["z"]?.jsonPrimitive?.doubleOrNull ?: return errorResult("Missing 'z'")
        val fadeMs = input["fadeMs"]?.jsonPrimitive?.longOrNull
        val dryRun = input["dryRun"]?.jsonPrimitive?.booleanOrNull ?: false
        val focus = input["focus"]?.jsonPrimitive?.booleanOrNull ?: false
        val saveAs = when (val raw = input["saveAsPalette"]) {
            null, JsonNull -> null
            else -> (raw as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
                ?: return errorResult("saveAsPalette must be a palette name")
        }
        val near = when (val raw = input["near"]) {
            is JsonArray -> return errorResult("near is \"zero\", \"current\" or {panDeg, tiltDeg}")
            else -> parseAimNear(raw).getOrElse { return errorResult(it.message ?: "Bad near") }
        }
        val tiltSide = when (val raw = input["tiltSide"]) {
            null, JsonNull -> parseTiltSide(null)
            is JsonPrimitive -> parseTiltSide(raw.contentOrNull)
            else -> return errorResult("tiltSide is \"positive\", \"negative\" or \"either\"")
        }.getOrElse { return errorResult(it.message ?: "Bad tiltSide") }

        val project = state.projectManager.currentProject
        // Resolved without writing first, so a template that cannot be made (a name already taken)
        // refuses the whole call before any head moves — the template is the reason it was made.
        // Both passes read a head's current position Local first, so `near: current` chooses alike.
        fun aim(write: Boolean) = aimIntoProgrammer(
            state, project, targets, x, y, z, fadeMs, write = write, near = near, tiltSide = tiltSide, readLocal = true,
        )
        val aimed = when (val outcome = aim(write = false)) {
            is AimOutcome.Invalid -> return errorResult(outcome.message)
            is AimOutcome.Done -> outcome
        }
        val resolved = aimed.response
        // Aims into a position template: one fixture-specific row per aimed head, centre-relative
        // (`pos:`, the unit every new position write takes) — each head's coarse and fine bytes, the
        // fine as a fraction of a step, so it resolves back to the aim's 16-bit value and outlives the
        // programmer.
        val paletteRows = resolved.written.mapNotNull { w ->
            val value = aimed.paletteValues[w.target.key] ?: return@mapNotNull null
            PaletteRowDto(
                targetType = TargetRef.Fixture.TYPE,
                targetKey = w.target.key,
                attribute = PaletteAttribute.POSITION.attribute,
                value = value,
            )
        }
        var savedPalette: PaletteDto? = null
        if (saveAs != null && !dryRun && paletteRows.isNotEmpty()) {
            when (val created = performPaletteCreate(state, project, PaletteInput(name = saveAs, rows = paletteRows))) {
                is PaletteCreateResult.Invalid -> return errorResult(created.message)
                is PaletteCreateResult.Duplicate -> return errorResult(
                    "${created.message} — nothing was aimed. To fix that palette, aim without saveAsPalette and " +
                        "update_from_programmer with its paletteId. Otherwise pick another name, or combine several aims in one " +
                        "palette by running each with dryRun and passing their positions to create_palette.",
                )
                is PaletteCreateResult.Ok -> savedPalette = created.palette
            }
        }
        val response = if (dryRun) resolved else when (val outcome = aim(write = true)) {
            is AimOutcome.Invalid -> return errorResult(outcome.message)
            is AimOutcome.Done -> outcome.response
        }
        // The same solve as the Stage view's Focus here, on the same point — for the heads aim
        // pointed there only: a head aim skipped is not pointing at the point, so focusing it there
        // would be a focus for nowhere. Aim has already refused anything focus would (a point off
        // the stage, a negative fade), and an empty list of aimed heads skips the call.
        val focused = if (!focus) null else {
            val notAimed = response.skipped.map { FanSkipDto(it.target, "not aimed, so not focused — ${it.reason}") }
            val aimed = response.written.map { it.target }
            if (aimed.isEmpty()) FocusResponse(skipped = notAimed) else when (
                val outcome = focusIntoProgrammer(state, project, aimed, FocusPointDto(x, y, z), fadeMs, write = !dryRun)
            ) {
                is FocusOutcome.Invalid -> return errorResult(outcome.message)
                is FocusOutcome.Done -> outcome.response.copy(skipped = outcome.response.skipped + notAimed)
            }
        }

        val verb = if (dryRun) "Would aim" else "Aimed"
        return ToolExecutionResult(
            success = true,
            description = "$verb ${response.written.size} fixture(s) at ($x, $y, $z)" +
                (if (response.skipped.isEmpty()) "" else ", skipped ${response.skipped.size}") +
                (focused?.let { ", ${if (dryRun) "would focus" else "focused"} ${it.written.size}" } ?: "") +
                (savedPalette?.let { " and saved them as palette '${it.name}'" } ?: ""),
            result = buildJsonObject {
                put("dryRun", dryRun)
                focused?.let { f ->
                    put("focused", buildJsonArray {
                        f.written.forEach { w ->
                            addJsonObject {
                                put("fixture", w.target.key)
                                put("focus", w.value)
                                put("distanceM", w.distanceM)
                            }
                        }
                    })
                    put("focusSkipped", buildJsonArray {
                        f.skipped.forEach { s ->
                            addJsonObject {
                                put("target", s.target.key)
                                put("reason", s.reason)
                            }
                        }
                    })
                }
                savedPalette?.let { t ->
                    putJsonObject("palette") {
                        put("paletteId", t.id)
                        put("uuid", t.uuid)
                        put("name", t.name)
                        put("rowCount", t.rows.size)
                    }
                }
                if (saveAs != null && savedPalette == null) {
                    put(
                        "paletteNote",
                        if (dryRun) "dryRun: palette '$saveAs' was not created"
                        else "no head could be aimed, so palette '$saveAs' was not created",
                    )
                }
                val fines = response.solutions.associate { solved ->
                    solved.target.key to solved.solutions.firstOrNull { it.chosen }
                }
                put("aimed", buildJsonArray {
                    response.written.forEach { w ->
                        addJsonObject {
                            put("fixture", w.target.key)
                            put("panDeg", w.panDeg)
                            put("tiltDeg", w.tiltDeg)
                            put("position", w.value)
                            fines[w.target.key]?.let { chosen ->
                                chosen.panFine?.let { put("panFine", it) }
                                chosen.tiltFine?.let { put("tiltFine", it) }
                            }
                        }
                    }
                })
                if (dryRun) {
                    put("solutions", buildJsonArray {
                        response.solutions.forEach { solved ->
                            addJsonObject {
                                put("fixture", solved.target.key)
                                put("solutions", buildJsonArray {
                                    solved.solutions.forEach { c ->
                                        addJsonObject {
                                            put("panDeg", c.panDeg)
                                            put("tiltDeg", c.tiltDeg)
                                            put("position", c.position)
                                            c.panFine?.let { put("panFine", it) }
                                            c.tiltFine?.let { put("tiltFine", it) }
                                            put("chosen", c.chosen)
                                        }
                                    }
                                })
                            }
                        }
                    })
                }
                put("skipped", buildJsonArray {
                    response.skipped.forEach { s ->
                        addJsonObject {
                            put("target", s.target.key)
                            put("reason", s.reason)
                        }
                    }
                })
            }.toString(),
        )
    }

    private suspend fun executeParkChannel(input: JsonObject): ToolExecutionResult {
        val universe = (input["universe"] as? JsonPrimitive)?.intOrNull
            ?: return errorResult("universe must be an integer")
        val channel = (input["channel"] as? JsonPrimitive)?.intOrNull
            ?: return errorResult("channel must be an integer")
        val value = (input["value"] as? JsonPrimitive)?.intOrNull
            ?: return errorResult("value must be an integer")
        if (channel !in 1..512) return errorResult("channel must be between 1 and 512, got $channel")
        if (value !in 0..255) return errorResult("value must be between 0 and 255, got $value")
        val universes = state.show.fixtures.controllers.map { it.universe.universe }.distinct().sorted()
        if (universe !in universes) {
            return errorResult(
                "universe $universe is not output by this show" +
                    if (universes.isEmpty()) " (it has no universes)" else " (its universes: ${universes.joinToString()})",
            )
        }

        state.show.triggerOutput.parkRefusal(universe, channel, value.toUByte())?.let { return errorResult(it) }
        state.show.commandOutput.parkRefusal(universe, channel, value.toUByte())?.let { return errorResult(it) }
        val parkManager = state.show.parkManager
        val previous = parkManager.getParkedValue(universe, channel)?.toInt()
        val previousOwner = parkManager.ownerOf(universe, channel)
        parkManager.park(universe, channel, value.toUByte())
        state.show.fxEngine.provenance.emitUpdate()
        // On a show on a venue, the venue's park on the channel (inherited from its version, or one the
        // show had released) is what unpark_channel brings back.
        val venueValue = parkManager.venueParkOf(universe, channel)?.toInt()

        val mapping = channelMappingAt(state, universe, channel)
        return ToolExecutionResult(
            success = true,
            description = "Parked universe $universe channel $channel at $value" +
                (mapping?.let { " (${it.fixtureName} — ${it.description})" } ?: "") +
                (previous?.let { " (was parked at $it${if (previousOwner == RigOwner.VENUE) " by the venue" else ""})" } ?: "") +
                (venueValue?.let { " — this show's park, over the venue's at $it, which unpark_channel brings back" } ?: ""),
            result = buildJsonObject {
                putParkedChannel(universe, channel, value, mapping)
                put("owner", RigOwner.SHOW.name)
                venueValue?.let { put("venueValue", it) }
                previous?.let { put("previousValue", it) }
                previousOwner?.let { put("previousOwner", it.name) }
            }.toString(),
        )
    }

    /** The WebSocket's `unparkChannel`: [ParkManager.unpark] hands the parked value down first. */
    private suspend fun executeUnparkChannel(input: JsonObject): ToolExecutionResult {
        val universe = (input["universe"] as? JsonPrimitive)?.intOrNull
            ?: return errorResult("universe must be an integer")
        val channel = (input["channel"] as? JsonPrimitive)?.intOrNull
            ?: return errorResult("channel must be an integer")

        val parkManager = state.show.parkManager
        // Not an error: the outcome the caller wanted — the channel not parked — already holds.
        // Said plainly rather than as a silent success, so a model that got the address wrong
        // can tell it unparked nothing.
        val parkedValue = parkManager.getParkedValue(universe, channel)?.toInt()
            ?: return ToolExecutionResult(
                success = true,
                description = "Universe $universe channel $channel was not parked",
                result = buildJsonObject {
                    put("universe", universe)
                    put("channel", channel)
                    put("wasParked", false)
                }.toString(),
            )
        val owner = parkManager.ownerOf(universe, channel)
        val outcome = parkManager.unpark(universe, channel)
        state.show.fxEngine.provenance.emitUpdate()
        val venueValue = parkManager.getParkedValue(universe, channel)?.toInt()?.takeIf { outcome == UnparkOutcome.VENUE_RESTORED }

        val mapping = channelMappingAt(state, universe, channel)
        val what = when (outcome) {
            UnparkOutcome.VENUE_RESTORED -> "Removed this show's park on universe $universe channel $channel (was $parkedValue): the venue's park at $venueValue stands again"
            UnparkOutcome.RELEASED -> "Released the venue's park on universe $universe channel $channel (was $parkedValue) for this show; the venue keeps it"
            else -> "Unparked universe $universe channel $channel (was $parkedValue)"
        }
        return ToolExecutionResult(
            success = true,
            description = what + (mapping?.let { " (${it.fixtureName} — ${it.description})" } ?: ""),
            result = buildJsonObject {
                put("universe", universe)
                put("channel", channel)
                put("wasParked", true)
                put("parkedValue", parkedValue)
                owner?.let { put("owner", it.name) }
                put("outcome", outcome.name)
                venueValue?.let { put("venueValue", it) }
                mapping?.let { putChannelMapping(it) }
            }.toString(),
        )
    }

    private fun JsonObjectBuilder.putParkedChannel(universe: Int, channel: Int, value: Int, mapping: Fixtures.ChannelMapping?) {
        put("universe", universe)
        put("channel", channel)
        put("value", value)
        mapping?.let { putChannelMapping(it) }
    }

    private fun JsonObjectBuilder.putChannelMapping(mapping: Fixtures.ChannelMapping) {
        put("fixtureKey", mapping.fixtureKey)
        put("fixtureName", mapping.fixtureName)
        put("channelDescription", mapping.description)
    }

    private fun executeCreateCue(input: JsonObject): ToolExecutionResult {
        val name = input["name"]?.jsonPrimitive?.content ?: return errorResult("Missing 'name'")
        val notes = input.present("notes")?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return errorResult("notes must be a string") }
        val fade = input.present("fadeSeconds")?.let { raw ->
            val seconds = (raw as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 && it <= MAX_CUE_SECONDS }
                ?: return errorResult("fadeSeconds must be a number of seconds, 0–${MAX_CUE_SECONDS.toInt()}")
            java.time.Duration.ofMillis(Math.round(seconds * 1000))
        }
        val fadeCurve = input.present("fadeCurve")?.let { raw ->
            val curve = (raw as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase()
            curve?.takeIf { c -> EasingCurve.entries.any { it.name == c } }
                ?: return errorResult("fadeCurve must be one of ${EasingCurve.entries.joinToString { it.name }}")
        } ?: EasingCurve.LINEAR.name
        val adHocArray = input["adHocFx"]?.jsonArray
        val stackId = input.present("stackId")?.let { it.jsonPrimitive.intOrNull ?: return errorResult("stackId must be an integer") }
        if (stackId == null && (input.present("number") != null || input.present("after") != null)) {
            return errorResult("number and after place the cue in a stack: give stackId too, or leave them out for a loose cue")
        }

        val project = state.projectManager.currentProject
        val layers = parseCueLayers(input["layers"]?.jsonArray)
        (lookLayerTargetedProblems(layers) + layerSourceProblems(project, layers) + untargetedFxLayerProblems(layers))
            .takeIf { it.isNotEmpty() }?.let { return errorResult(it.joinToString("; ")) }
        val fxSkips = ArrayList<FxSkipAt>()
        val adHocFx = adHocArray?.mapIndexed { index, effect -> landedAdHocFx(parseAdHocFxFromJson(effect.jsonObject, "adHocFx[$index]"), "adHocFx[$index]", fxSkips) }
            ?: emptyList()
        layerFxProblems(layers, fxSkips).takeIf { it.isNotEmpty() }?.let { return errorResult(it.joinToString("; ")) }
        val values = input.present("values")?.let { raw ->
            val items = raw as? JsonArray ?: return errorResult("'values' must be an array")
            resolveLookValues(state.show.fixtures, items, state.show.paletteRegistry::snapshot).also { resolved ->
                if (resolved.problems.isNotEmpty()) return errorResult(resolved.problems.joinToString("; "))
            }
        }
        val assignments = values?.asCueAssignments().orEmpty()

        val scenery = input["scenery"]?.jsonArray?.let { items ->
            val problems = mutableListOf<String>()
            val writes = transaction(state.database) {
                parseToolSceneryList(items, sceneryElementsOf(project), SceneryOwnerKind.CUE, "scenery", problems)
            }
            if (problems.isNotEmpty()) return errorResult(problems.joinToString("; "))
            writes
        }.orEmpty()
        val events = input["events"]?.jsonArray?.let { items ->
            val problems = mutableListOf<String>()
            val writes = transaction(state.database) {
                parseToolCueEventList(items, cueEventPatchesOf(project), "events", problems)
            }
            if (problems.isNotEmpty()) return errorResult(problems.joinToString("; "))
            writes
        }.orEmpty()
        val speedMasters = input["speedMasters"]?.jsonArray?.let { items ->
            val problems = mutableListOf<String>()
            val parsed = transaction(state.database) {
                parseCueSpeedMasters(items, speedMasterRefsOf(project), emptyList(), "speedMasters", problems, byIndex = true)
            }
            if (problems.isNotEmpty()) return errorResult(problems.joinToString("; "))
            parsed
        }.orEmpty()
        val moveInDark = parseToolCueMoveInDark(input["moveInDark"], CueMoveInDarkSettings.DEFAULT)
            .getOrElse { return errorResult(it.message ?: "Invalid moveInDark") }
        val transition = parseToolTransition(input["transition"]).getOrElse { return errorResult(it.message!!) }
        var refusal: String? = null
        var priorities: StackEntryPositions = emptyMap()
        val created = transaction(state.database) {
            // Checked before the cue exists, so a refused placement writes nothing.
            val placement = stackId?.let { id -> placementIn(id, project, input) { refusal = it } ?: return@transaction null }
            // Loose unless placed (cue model plan D1).
            val newCue = DaoCue.new {
                this.name = name
                this.project = project
                this.notes = notes
                fadeDuration = fade
                this.fadeCurve = fadeCurve
                this.speedMasters = speedMasters
                moveInDarkSettings = moveInDark
                this.transition = transition
            }
            writeCueChildren(newCue, adHocFx, assignments, layers = layers, created = true, registry = state.show.fxRegistry)
            replaceCueScenery(newCue, scenery)
            replaceCueEvents(newCue, events)
            val entry = placement?.let { placeCueInStack(it.stack, newCue, cueNumber = it.number, position = it.position) }
            if (placement != null) priorities = stackEntryPositions(placement.stack)
            newCue.id.value to entry?.let { buildJsonObject { putEntry(it) } }
        } ?: return errorResult(refusal ?: "Cue stack $stackId not found")
        val (cueId, entry) = created
        if (stackId != null) {
            announceEntriesPlaced(state, stackId, priorities)
        } else {
            state.show.fixtures.cueListChanged()
            state.show.fixtures.cueStackListChanged()
        }

        return ToolExecutionResult(
            success = true,
            description = "Created cue '$name' (id=$cueId, ${layers.size} layers, ${assignments.size} values, " +
                "${adHocFx.size} ad-hoc FX, ${scenery.size} scenery changes, ${events.size} events, " +
                "${speedMasters.size} speed masters)" +
                (entry?.let { e -> " in stack $stackId" + (e["number"]?.jsonPrimitive?.content?.let { " as Q$it" } ?: "") } ?: ", loose"),
            result = buildJsonObject {
                put("cueId", cueId)
                put("name", name)
                entry?.let { put("entry", it) }
                put("layerCount", layers.size)
                put("valueCount", assignments.size)
                put("adHocFxCount", adHocFx.size)
                if (speedMasters.isNotEmpty()) {
                    putJsonArray("speedMasters") {
                        speedMasters.forEach { addJsonObject { put("speedMasterUuid", it.speedMasterUuid); put("bpm", it.bpm) } }
                    }
                }
                values?.let { putValueSkips(it.skipped) }
                putFxSkips(fxSkips)
            }.toString()
        )
    }

    /**
     * [effect] checked to land on its own target ([landedFxAttribute]), with the attribute it runs on.
     * An FX type the library lacks is left for `writeCueChildren` to refuse by name.
     */
    private fun landedAdHocFx(effect: CueAdHocFxDto, at: String, skips: MutableList<FxSkipAt>): CueAdHocFxDto {
        if (state.show.fxRegistry.getRegistration(effect.fxType) == null) return effect
        val target = FxTargetsRef.ofOrNull(effect.targetType, effect.targetKey) ?: return effect
        return effect.copy(attribute = landedFxAttribute(state, at, target, effect.toLookFxSpec(), skips))
    }

    /**
     * A palette layer whose palette holds an FX, checked to land on the layer's targets (D3). The
     * palette keeps its own attribute: a layer stores no FX of its own.
     */
    private fun layerFxProblems(layers: List<CueLayerDto>, skips: MutableList<FxSkipAt>): List<String> {
        val withTargets = layers.withIndex().filter { (_, layer) -> layer.paletteId != null && layer.targets.isNotEmpty() }
        if (withTargets.isEmpty()) return emptyList()
        val uuids = transaction(state.database) {
            DaoPalette.forIds(withTargets.mapNotNull { it.value.paletteId }).associate { it.id.value to it.uuid }
        }
        return withTargets.mapNotNull { (index, layer) ->
            val effect = uuids[layer.paletteId]?.let(state.show.paletteRegistry::snapshot)?.effect ?: return@mapNotNull null
            val targets = FxTargetsRef.of(layer.targets.map { it.target })
            try {
                landedFxAttribute(state, "layers[$index]", targets, effect.toFxSpec(), skips)
                null
            } catch (e: IllegalArgumentException) {
                e.message
            }
        }
    }

    /**
     * A tool call's cue `layers` array, in the [cueLayerSchema] shape. Shared by `create_cue` and
     * the MCP setup surface's `build_cue_stack` (`SetupTools`), so the two cannot disagree about
     * what a layer says. Throws on a malformed layer or an unknown speed master; the dispatchers
     * turn that into a failed tool result.
     */
    internal fun parseCueLayers(layersArray: JsonArray?): List<CueLayerDto> =
        layersArray?.mapIndexed { index, layer ->
            val obj = layer as? JsonObject ?: throw IllegalArgumentException("layers[$index] must be an object")
            val lookId = obj.present("lookId")?.let { it.jsonPrimitive.intOrNull ?: throw IllegalArgumentException("layers[$index]: lookId must be an integer") }
            val paletteId = obj.present("paletteId")?.let { it.jsonPrimitive.intOrNull ?: throw IllegalArgumentException("layers[$index]: paletteId must be an integer") }
            if ((lookId == null) == (paletteId == null)) {
                throw IllegalArgumentException("layers[$index]: give exactly one of lookId or paletteId")
            }
            CueLayerDto(
                lookId = lookId,
                paletteId = paletteId,
                targets = obj["targets"]?.jsonArray?.let(::parseTargets).orEmpty(),
                // Declaration order is the stack order unless the caller says otherwise, so a tool
                // call that lists layers bottom-to-top composes the way it reads.
                sortOrder = obj["sortOrder"]?.jsonPrimitive?.int ?: index,
                attributeMask = obj["attributeMask"]?.jsonPrimitive?.contentOrNull,
                // Unrecognised blends are rejected by `writeCueChildren` rather than here, so this
                // surface and the cue routes cannot disagree about what a valid blend is.
                blendMode = obj["blendMode"]?.jsonPrimitive?.contentOrNull ?: "OVERRIDE",
                amount = obj["amount"]?.jsonPrimitive?.doubleOrNull ?: 1.0,
                speedMasterUuid = checkedSpeedMasterUuid(obj["speedMasterUuid"]),
                rateSpeedMasterUuid = checkedSpeedMasterUuid(obj["rateSpeedMasterUuid"]),
            )
        } ?: emptyList()

    /**
     * A generic template (an effect, or values for whatever it is pointed at) on a layer naming no
     * targets has nothing to land on — refused here rather than left silent at GO, as the busk pad
     * refuses it with nothing selected. A Look needs no targets: its values and effects name their own.
     */
    internal fun untargetedFxLayerProblems(layers: List<CueLayerDto>): List<String> {
        val paletteIds = layers.filter { it.targets.isEmpty() }.mapNotNull { it.paletteId }.toSet()
        if (paletteIds.isEmpty()) return emptyList()
        val paletteNeeding = transaction(state.database) {
            DaoPalette.forIds(paletteIds.toList()).filter { it.isGenericPalette() }.mapTo(HashSet()) { it.id.value }
        }
        return layers.mapIndexedNotNull { index, layer ->
            if (layer.targets.isEmpty() && layer.paletteId in paletteNeeding) {
                "layers[$index]: palette ${layer.paletteId} is generic — its FX or values land on the layer's targets, so give targets"
            } else {
                null
            }
        }
    }

    /**
     * A layer naming a Look or template [project] does not have. `writeCueChildren` drops such a
     * layer, by design for a record deleted under a stored cue; from a tool it would be a typo
     * answered with success, so it is refused before anything is written.
     */
    internal fun layerSourceProblems(project: DaoProject, layers: List<CueLayerDto>): List<String> {
        val lookIds = layers.mapNotNull { it.lookId }.toSet()
        val paletteIds = layers.mapNotNull { it.paletteId }.toSet()
        if (lookIds.isEmpty() && paletteIds.isEmpty()) return emptyList()
        val (looks, templates) = transaction(state.database) {
            val looks = if (lookIds.isEmpty()) emptySet() else
                DaoLook.find { (DaoLooks.project eq project.id) and (DaoLooks.id inList lookIds) }.mapTo(HashSet()) { it.id.value }
            val templates = if (paletteIds.isEmpty()) emptySet() else
                DaoPalette.find { (DaoPalettes.project eq project.id) and (DaoPalettes.id inList paletteIds) }
                    .mapTo(HashSet()) { it.id.value }
            looks to templates
        }
        return (lookIds - looks).sorted().map { "layers: no look $it in this project (see describe_rig)" } +
            (paletteIds - templates).sorted().map { "layers: no palette $it in this project (see describe_rig)" }
    }

    private fun executeApplyCue(input: JsonObject): ToolExecutionResult {
        val cueId = input["cueId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'cueId'")
        val replaceAll = input["replaceAll"]?.jsonPrimitive?.booleanOrNull ?: false

        val project = state.projectManager.currentProject
        val exists = transaction(state.database) { DaoCue.findById(cueId)?.project?.id == project.id }
        if (!exists) return errorResult("Cue not found: $cueId")

        // A loose hold (cue model plan D6, D10), the same one a pad or `/cues/{id}/apply` takes: built
        // as a GO builds it, so its events fire and its timed effects and triggers start.
        val holds = state.show.cueStackManager.holds
        if (replaceAll) holds.dropAllLoose(state, exceptCueId = cueId)
        val press = holds.takeLooseCue(state, cueId) ?: return errorResult("Cue not found: $cueId")

        return ToolExecutionResult(
            success = true,
            description = "Applied cue '${press.cueName}' (${press.acquired.fxCount} FX)" +
                (if (replaceAll) " [let go of every other applied cue]" else "") +
                (if (press.acquired.first) "" else " — it was already live, and now composes on top"),
            result = buildJsonObject {
                put("cueName", press.cueName)
                put("fxCount", press.acquired.fxCount)
                put("replaceAll", replaceAll)
            }.toString()
        )
    }

    /**
     * `set_scenery`: one owner's whole scenery list, checked against each element's kind before
     * anything is written — the REST `PUT …/scenery` routes' rule, from the tool's shape.
     */
    private fun executeSetScenery(input: JsonObject): ToolExecutionResult {
        val items = input["scenery"] as? JsonArray ?: return errorResult("Missing 'scenery' (send [] to clear)")
        val cueId = input["cueId"]?.jsonPrimitive?.intOrNull
        val stackId = input["stackId"]?.jsonPrimitive?.intOrNull
        val lookId = input["lookId"]?.jsonPrimitive?.intOrNull
        if (listOfNotNull(cueId, stackId, lookId).size != 1) return errorResult("Give exactly one of cueId, stackId, lookId")
        val project = try {
            state.toolProject(input).project
        } catch (e: ToolProjectException) {
            return errorResult(e.message ?: "No such project")
        }
        val problems = mutableListOf<String>()
        val lookUuid = lookId?.let { id -> transaction(state.database) { DaoLook.findById(id)?.takeIf { it.project.id == project.id }?.uuid } }
        val probe = lookUuid?.let { LookImpactProbe(state, it) }
        val written = transaction(state.database) {
            val elements = sceneryElementsOf(project)
            when {
                cueId != null -> {
                    val cue = DaoCue.findById(cueId)?.takeIf { it.project.id == project.id }
                        ?: run { problems += "no cue $cueId in project ${project.id.value}"; return@transaction null }
                    val writes = parseToolSceneryList(items, elements, SceneryOwnerKind.CUE, "scenery", problems)
                    if (problems.isNotEmpty()) null else { replaceCueScenery(cue, writes); "cue '${cue.name}'" to writes.size }
                }
                stackId != null -> {
                    val stack = DaoCueStack.findById(stackId)?.takeIf { it.project.id == project.id && it.type == CueStackType.STACK.name }
                        ?: run { problems += "no cue stack $stackId in project ${project.id.value}"; return@transaction null }
                    val writes = parseToolSceneryList(items, elements, SceneryOwnerKind.STACK, "scenery", problems)
                    if (problems.isNotEmpty()) null else { replaceStackScenery(stack, writes); "stack '${stack.name}'" to writes.size }
                }
                else -> {
                    val look = DaoLook.findById(lookId!!)?.takeIf { it.project.id == project.id }
                        ?: run { problems += "no Look $lookId in project ${project.id.value}"; return@transaction null }
                    val writes = parseToolSceneryList(items, elements, SceneryOwnerKind.LOOK, "scenery", problems)
                    if (problems.isNotEmpty()) null else { replaceLookScenery(look, writes); "Look '${look.name}'" to writes.size }
                }
            }
        }
        if (written == null) return errorResult(problems.joinToString("; "))
        when {
            cueId != null -> {
                state.show.fixtures.cueListChanged()
                // The stack list carries every cue's own changes (`CueStackCueEntry.scenery`).
                state.show.fixtures.cueStackListChanged()
            }
            stackId != null -> state.show.fixtures.cueStackListChanged()
            else -> state.show.fixtures.lookListChanged()
        }
        val impact = probe?.let { p -> currentContents(state, lookUuid)?.let(p::against) }
        return ToolExecutionResult(
            success = true,
            description = "Set the scenery of ${written.first}: ${written.second} change(s)" +
                (impact?.let { "; ${impactSentence(it.changed, it.kept)}" } ?: ""),
            result = buildJsonObject {
                cueId?.let { put("cueId", it) }
                stackId?.let { put("stackId", it) }
                lookId?.let { put("lookId", it) }
                put("changes", written.second)
                putImpact(impact)
            }.toString(),
        )
    }

    /** The programmer's held tempos for `get_current_state`: `[{speedMaster, speedMasterUuid, bpm, staged?}]`. */
    private fun programmerTemposJson(): JsonArray {
        val snapshot = state.programmerTempo.flow.value
        if (snapshot.holds.isEmpty()) return JsonArray(emptyList())
        val names = state.show.fxEngine.speedMasters.masterStates().mapNotNull { m -> m.uuid?.let { it to m.name } }.toMap()
        return buildJsonArray {
            for ((uuid, bpm) in snapshot.holds) {
                addJsonObject {
                    put("speedMaster", names[uuid] ?: uuid.toString())
                    put("speedMasterUuid", uuid.toString())
                    put("bpm", bpm)
                    if (snapshot.landed[uuid] != bpm) put("staged", true)
                }
            }
        }
    }

    /** The programmer's scenery for `get_current_state`: `[{element, elementUuid, visible?, open?, trimM?}]`. */
    private fun programmerSceneryJson(): JsonArray {
        val snapshot = state.programmerScenery.flow.value
        if (snapshot.elements.isEmpty()) return JsonArray(emptyList())
        // Scoped to the overlay's project: element uuids are not unique across projects.
        val names = snapshot.projectId?.let { projectId ->
            transaction(state.database) {
                RigScope.of(projectId).stageElements(DaoStageElements.uuid inList snapshot.elements.keys)
                    .associate { it.uuid to it.name }
            }
        }.orEmpty()
        return buildJsonArray {
            for ((uuid, held) in snapshot.elements) {
                addJsonObject {
                    put("element", names[uuid] ?: uuid.toString())
                    put("elementUuid", uuid.toString())
                    for ((k, v) in sceneryStateObject(held.state)) put(k, v)
                }
            }
        }
    }

    /**
     * `move_scenery` (scenery-programmer plan D15): one element's states held in the programmer, or
     * let go — the same overlay the rail's Scenery band and the Stage view write, checked against the
     * element's kind. Current project only. Scenery is drawn and never output, so unlike arming,
     * firing and fixture commands this needs no remote-access gate.
     */
    private fun executeMoveScenery(input: JsonObject): ToolExecutionResult {
        val ref = (input["element"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
        if (ref.isNullOrEmpty()) return errorResult("Missing 'element': an element's name (get_scene lists them) or uuid")
        val project = state.projectManager.currentProject
        if (state.programmerScenery.flow.value.projectId != project.id.value) return errorResult("The project is still loading; try again")
        val problems = mutableListOf<String>()
        // A misspelt key (`trim` for `trimM`) is refused rather than dropped, or the call would
        // answer success having held nothing — the scenery lists' rule (`TOOL_ITEM_KEYS`).
        for (key in input.keys) {
            if (key !in MOVE_SCENERY_KEYS) problems += "unknown field '$key' (known: ${MOVE_SCENERY_KEYS.sorted().joinToString()})"
        }
        val release = input["release"]?.takeIf { it !is JsonNull }?.let { r ->
            (r as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: run { problems += "release must be true or false"; false }
        } ?: false
        val fadeMs = input["fadeSeconds"]?.takeIf { it !is JsonNull }?.let { f ->
            val seconds = (f as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
            when {
                seconds == null -> { problems += "fadeSeconds must be a number"; null }
                seconds < 0 || seconds * 1000 > MAX_SCENERY_TRANSITION.toMillis() ->
                    { problems += "fadeSeconds must be between 0 and ${MAX_SCENERY_TRANSITION.seconds}"; null }
                else -> Math.round(seconds * 1000)
            }
        }
        val stateObj = JsonObject(input.filterKeys { it in MOVE_SCENERY_STATES && input[it] !is JsonNull })
        if (release && stateObj.isNotEmpty()) problems += "give states or release, not both"
        if (!release && stateObj.isEmpty()) problems += "give visible, open or trimM — or release: true to let the element go"
        val elements = transaction(state.database) { sceneryElementsOf(DaoProject[project.id]) }
        val element = runCatching { java.util.UUID.fromString(ref) }.getOrNull()?.let { elements[it] }
            ?: elements.values.firstOrNull { it.name.equals(ref, ignoreCase = true) }
        if (element == null) {
            problems += "no stage element named '$ref' (elements: ${elements.values.map { it.name }.sorted().joinToString().ifEmpty { "none" }})"
        }
        if (problems.isNotEmpty() || element == null) return errorResult(problems.joinToString("; "))

        val blind = state.show.programmerStore.blind
        if (release) {
            val released = state.programmerScenery.release(element.uuid, fadeMs)
            return ToolExecutionResult(
                success = true,
                description = if (released == 0) "The programmer was not holding '${element.name}'"
                    else "Released '${element.name}': it returns to what the show holds",
                result = buildJsonObject {
                    put("element", element.name)
                    put("released", released > 0)
                }.toString(),
            )
        }
        val refused = state.programmerScenery.set(element.uuid, stateObj, fadeMs)
        if (refused.isNotEmpty()) return errorResult(refused.joinToString("; "))
        val held = state.programmerScenery.flow.value.elements[element.uuid]?.state ?: ElementStates()
        return ToolExecutionResult(
            success = true,
            description = "Holding '${element.name}' in the programmer" +
                (if (blind) " — staged: the programmer is blind, so it moves on stage when Blind is left" else ""),
            result = buildJsonObject {
                put("element", element.name)
                put("held", sceneryStateObject(held))
                fadeMs?.let { put("fadeMs", it) }
                put("blind", blind)
            }.toString(),
        )
    }

    /**
     * `set_cue_events`: one cue's whole event list, every event checked before anything is written —
     * the REST `PUT cues/{id}/events` rule, from the tool's shape. Authoring only: arming and firing
     * are refused to MCP by default, and no tool offers them.
     */
    private fun executeSetCueEvents(input: JsonObject): ToolExecutionResult {
        val cueId = input["cueId"]?.jsonPrimitive?.intOrNull ?: return errorResult("Missing 'cueId'")
        val items = input["events"] as? JsonArray ?: return errorResult("Missing 'events' (send [] to clear)")
        val project = state.projectManager.currentProject
        val problems = mutableListOf<String>()
        val written = transaction(state.database) {
            val cue = DaoCue.findById(cueId)?.takeIf { it.project.id == project.id }
                ?: run { problems += "no cue $cueId in project ${project.id.value}"; return@transaction null }
            val writes = parseToolCueEventList(items, cueEventPatchesOf(project), "events", problems, storedAll = cueHoldsAllLoaded(cue.id))
            if (problems.isNotEmpty()) null else { replaceCueEvents(cue, writes); cue.name to writes.size }
        } ?: return errorResult(problems.joinToString("; "))
        state.show.fixtures.cueListChanged()
        return ToolExecutionResult(
            success = true,
            description = "Set the events of cue '${written.first}': ${written.second} event(s)",
            result = buildJsonObject {
                put("cueId", cueId)
                put("events", written.second)
            }.toString(),
        )
    }

    private fun executeStopCue(input: JsonObject): ToolExecutionResult {
        val cueId = input["cueId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'cueId'")

        // Its loose hold only (§3.4): a running stack that holds it keeps it on stage.
        val removedCount = state.show.cueStackManager.holds.dropLoose(state, cueId).fxRemoved

        return ToolExecutionResult(
            success = true,
            description = "Stopped cue $cueId ($removedCount FX removed)",
            result = buildJsonObject {
                put("cueId", cueId)
                put("removedCount", removedCount)
            }.toString()
        )
    }

    // ─── Cue Stack Executors ────────────────────────────────────────────────

    private fun executeCreateCueStack(input: JsonObject): ToolExecutionResult {
        val name = input["name"]?.jsonPrimitive?.content ?: return errorResult("Missing 'name'")
        val loop = input["loop"]?.jsonPrimitive?.booleanOrNull ?: false
        val moveInDark = parseToolMoveInDark(input["moveInDark"], MoveInDarkSettings.NEW_STACK)
            .getOrElse { return errorResult(it.message!!) }
        val releaseTimeMs = toolReleaseTimeMs(input["releaseTimeMs"]).getOrElse { return errorResult(it.message!!) }
        val run = CueStackRunSettings.resolve(
            null, loop,
            inRunningOrder = input["inRunningOrder"]?.jsonPrimitive?.booleanOrNull,
            releaseAtEnd = input["releaseAtEnd"]?.jsonPrimitive?.booleanOrNull,
            releaseTimeMs = releaseTimeMs,
            overShow = input["overShow"]?.jsonPrimitive?.contentOrNull,
            continueAtEnd = input["continueAtEnd"]?.jsonPrimitive?.booleanOrNull,
        ).getOrElse { return errorResult(it.message!!) }

        val project = state.projectManager.currentProject
        val stack = transaction(state.database) {
            DaoCueStack.new {
                this.name = name
                this.project = project
                runSettings = run
                moveInDarkSettings = moveInDark
            }
        }
        state.show.fixtures.cueStackListChanged()

        val stackId = stack.id.value
        return ToolExecutionResult(
            success = true,
            description = "Created ${if (run.inRunningOrder) "cue stack" else "busk stack"} '$name' (id=$stackId, loop=${run.loop}, releaseAtEnd=${run.releaseAtEnd}, continueAtEnd=${run.continueAtEnd})",
            result = buildJsonObject {
                put("stackId", stackId)
                put("name", name)
                put("loop", run.loop)
                put("inRunningOrder", run.inRunningOrder)
                put("releaseAtEnd", run.releaseAtEnd)
                put("continueAtEnd", run.continueAtEnd)
                put("releaseTimeMs", run.releaseTimeMs)
                put("overShow", run.overShow.name)
            }.toString()
        )
    }

    private fun executeActivateCueStack(input: JsonObject): ToolExecutionResult {
        val stackId = input["stackId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'stackId'")
        val entryId = namedEntryId(input, stackId).getOrElse { return errorResult(it.message!!) }

        val manager = state.show.cueStackManager
        // No entry named: `activateAtFirstCue`, not a hand-rolled "first row" query. It skips
        // markers and fires an armed standby when there is one, so arming cue 5 pre-show and
        // then activating starts at 5 — which the local query silently got wrong.
        val result = if (entryId != null) {
            try {
                manager.activateEntry(state, stackId, entryId)
            } catch (e: IllegalArgumentException) {
                return errorResult(e.message ?: "Failed to activate stack $stackId")
            }
        } else {
            try {
                manager.goCooldown.press(stackId, { it.stackId }) { manager.activateAtFirstCue(state, stackId) }
            } catch (e: GoTooSoonException) {
                return errorResult("Stack $stackId: ${e.message}")
            } catch (e: IllegalArgumentException) {
                return errorResult(e.message ?: "Stack $stackId has no cues")
            }
        }

        return ToolExecutionResult(
            success = true,
            description = "Activated stack $stackId at cue '${result.cueName}' (${result.fxCount} FX)",
            result = buildJsonObject {
                put("stackId", result.stackId)
                put("entryId", result.entryId)
                put("cueId", result.cueId)
                put("cueName", result.cueName)
                put("fxCount", result.fxCount)
            }.toString()
        )
    }

    private fun executeDeactivateCueStack(input: JsonObject): ToolExecutionResult {
        val stackId = input["stackId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'stackId'")

        val manager = state.show.cueStackManager
        val removedCount = manager.stopStack(state, stackId)

        return ToolExecutionResult(
            success = true,
            description = "Stopped stack $stackId, fading over its release time ($removedCount FX removed)",
            result = buildJsonObject {
                put("stackId", stackId)
                put("removedCount", removedCount)
            }.toString()
        )
    }

    private fun executeAdvanceCueStack(input: JsonObject): ToolExecutionResult {
        val stackId = input["stackId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'stackId'")
        val directionStr = input["direction"]?.jsonPrimitive?.contentOrNull ?: "FORWARD"
        val direction = try {
            CueStackManager.AdvanceDirection.valueOf(directionStr)
        } catch (_: Exception) {
            return errorResult("Invalid direction: $directionStr (must be FORWARD or BACKWARD)")
        }

        val manager = state.show.cueStackManager
        val result = try {
            if (direction == CueStackManager.AdvanceDirection.FORWARD) {
                manager.goCooldown.press(stackId, { it?.stackId }) { manager.advanceStack(state, stackId, direction) }
            } else {
                manager.advanceStack(state, stackId, direction)
            }
        } catch (e: GoTooSoonException) {
            return errorResult("Stack $stackId: ${e.message}")
        } catch (e: IllegalArgumentException) {
            return errorResult(e.message ?: "Advance failed on stack $stackId")
        } catch (e: IllegalStateException) {
            return errorResult(e.message ?: "Advance failed on stack $stackId")
        }

        // Not "reached the end": `advanceStack` returns null only for a stack with no STANDARD
        // cues, and it deactivates nothing — at a boundary it stays on the live cue.
        if (result == null) return errorResult("Stack $stackId has no standard cues to fire")

        return ToolExecutionResult(
            success = true,
            description = if (result.released) {
                "Released stack $stackId: it went past its last cue and is stopping over its release time"
            } else if (result.stackId != stackId) {
                "Stack $stackId went past its last cue and crossed into stack ${result.stackId}, the next in the running " +
                    "order, at cue '${result.cueName}' (${result.fxCount} FX)"
            } else {
                "Advanced stack $stackId ${directionStr.lowercase()} to cue '${result.cueName}' (${result.fxCount} FX)"
            },
            result = buildJsonObject {
                put("stackId", result.stackId)
                put("cueId", result.cueId)
                put("cueName", result.cueName)
                put("fxCount", result.fxCount)
                put("released", result.released)
            }.toString()
        )
    }

    /**
     * Arm (or disarm) the cue a stack's next GO fires.
     *
     * The arming is deliberately separate from firing it: "stand by cue 5" is a rehearsal
     * gesture that must not move a light, and the model has to be able to make it before the
     * operator — or [executeGoCueStack] — presses GO.
     */
    private fun executeSetStandby(input: JsonObject): ToolExecutionResult {
        val stackId = input["stackId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'stackId'")
        val entryId = namedEntryId(input, stackId).getOrElse { return errorResult(it.message!!) }

        val manager = state.show.cueStackManager
        val runState = manager.runState
        try {
            if (entryId != null) {
                runState.setStandby(state, stackId, entryId)
            } else {
                runState.clearStandby(state, stackId)
            }
        } catch (e: IllegalArgumentException) {
            return errorResult(e.message ?: "Failed to change the standby on stack $stackId")
        }

        // The effective next, not the arming, is what the model needs back: disarming leaves the
        // positional successor on deck, and that is the cue the next GO actually fires.
        val next = runState.effectiveNext(state, stackId)
        val nextCueId = next?.cueId
        val nextCueName = nextCueId?.let { id -> transaction(state.database) { DaoCue.findById(id)?.name } }
        val activeEntryId = manager.getActiveEntryId(stackId)

        return ToolExecutionResult(
            success = true,
            description = if (entryId != null) {
                // Arming the entry that is already live is not an error, but it does not do what
                // "stand by cue 5" sounds like: `nextFrom` ignores a standby equal to the
                // active entry, so the next GO advances past it. Say so rather than promising a
                // fire the run state then contradicts.
                if (entryId == activeEntryId) {
                    "Entry $entryId is already live on stack $stackId — the next GO advances to " +
                        (nextCueName?.let { "'$it' (id=$nextCueId)" } ?: "nothing")
                } else {
                    "Armed entry $entryId on stack $stackId — the next GO fires it"
                }
            } else {
                "Disarmed stack $stackId — the next GO fires " +
                    (nextCueName?.let { "'$it' (id=$nextCueId)" } ?: "nothing")
            },
            result = buildJsonObject {
                put("stackId", stackId)
                activeEntryId?.let { put("activeEntryId", it) }
                manager.getActiveCueId(stackId)?.let { put("activeCueId", it) }
                entryId?.let { put("standbyEntryId", it) }
                next?.let { put("nextEntryId", it.entryId) }
                nextCueId?.let { put("nextCueId", it) }
                nextCueName?.let { put("nextCueName", it) }
            }.toString()
        )
    }

    /**
     * Press GO: fire whatever is on deck, starting the stack if it is stopped.
     *
     * The branch itself lives in [CueStackManager.go], which `SurfaceActions.cueStackGo` also
     * calls — the model, the tablet and the physical GO button press one button, not three
     * implementations of it.
     */
    private fun executeGoCueStack(input: JsonObject): ToolExecutionResult {
        val stackId = input["stackId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'stackId'")
        val entryId = namedEntryId(input, stackId).getOrElse { return errorResult(it.message!!) }
        val mode = input["mode"]?.jsonPrimitive?.contentOrNull?.let {
            parseEnumOrNull<GoToMode>(it) ?: return errorResult("Unknown mode '$it' (FIRE or STANDBY)")
        }

        // A show stack that is not live and not the playhead's, while the show runs, or a stand-by on
        // any show stack, moves the playhead as the Show view does.
        val project = state.projectManager.currentProject
        val (showStack, playhead) = transaction(state.database) {
            val stack = DaoCueStack.findById(stackId)?.takeIf { it.project.id == project.id }
            (stack != null && stack.type == CueStackType.STACK.name && stack.inRunningOrder) to
                DaoProject.findById(project.id)?.activeStackId
        }
        val offPlayhead = playhead != null && playhead != stackId && !state.show.cueStackManager.isStackActive(stackId)
        if (showStack && (mode == GoToMode.STANDBY || offPlayhead)) {
            return goToInShow(project, stackId, entryId, mode ?: GoToMode.FIRE)
        }
        if (mode == GoToMode.STANDBY) {
            return errorResult("Stack $stackId is not in the running order, so it has no playhead to stand by on: arm its cue with set_standby")
        }

        val manager = state.show.cueStackManager
        val wasActive = manager.isStackActive(stackId)
        val result = try {
            if (entryId != null) manager.activateEntry(state, stackId, entryId) else manager.go(state, stackId)
        } catch (e: CueStackLimitException) {
            return errorResult(e.message ?: "GO failed on stack $stackId")
        } catch (e: IllegalArgumentException) {
            return errorResult(e.message ?: "GO failed on stack $stackId")
        } catch (e: IllegalStateException) {
            return errorResult(e.message ?: "GO failed on stack $stackId")
        }

        // Null means the stack holds no STANDARD cues — see [CueStackManager.go]. It is not
        // "reached the end", and nothing has been deactivated.
        if (result == null) return errorResult("Stack $stackId has no standard cues to fire")

        return ToolExecutionResult(
            success = true,
            description = if (result.released) {
                "GO on stack $stackId — released stack $stackId: it went past its last cue and is stopping over its release time"
            } else if (result.stackId != stackId) {
                "GO on stack $stackId — past its last cue it crossed into stack ${result.stackId}, the next in the " +
                    "running order, at cue '${result.cueName}' (${result.fxCount} FX)"
            } else {
                "GO on stack $stackId — " +
                    (if (wasActive) "fired" else "started at") +
                    " cue '${result.cueName}' (${result.fxCount} FX)"
            },
            result = buildJsonObject {
                put("stackId", result.stackId)
                put("cueId", result.cueId)
                put("cueName", result.cueName)
                put("fxCount", result.fxCount)
                put("started", !wasActive)
                put("released", result.released)
            }.toString()
        )
    }

    /** `go_cue_stack` onto a show stack the playhead is not on: the show's go-to (`performShowGoTo`). */
    private fun goToInShow(project: DaoProject, stackId: Int, entryId: Int?, mode: GoToMode): ToolExecutionResult {
        val outcome = performShowGoTo(state, project, stackId, entryId, mode)
        if (outcome is ShowGoToOutcome.Refused) return errorResult(outcome.message)
        val moved = outcome as ShowGoToOutcome.Moved
        val fired = moved.fired
        val leftName = moved.held?.let { id -> transaction(state.database) { DaoCueStack.findById(id)?.name } }
        val armedName = if (fired == null && entryId != null) {
            transaction(state.database) { DaoCueStackEntry.findById(entryId)?.cue?.name }
        } else {
            null
        }
        return ToolExecutionResult(
            success = true,
            description = when {
                fired != null -> "Moved the playhead to '${moved.stackName}' and fired cue '${fired.cueName}' (${fired.fxCount} FX)" +
                    (leftName?.let { ", letting '$it' go as it landed" } ?: "")
                armedName != null -> "Moved the playhead to '${moved.stackName}' with cue '$armedName' next: nothing on stage changes until GO" +
                    (leftName?.let { ", which lets '$it' go as the cue lands" } ?: "")
                else -> "Moved the playhead to '${moved.stackName}': nothing on stage changes until GO" +
                    (leftName?.let { ", which lets '$it' go as its cue lands" } ?: "")
            },
            result = buildJsonObject {
                put("stackId", stackId)
                put("playheadMoved", true)
                fired?.let {
                    put("cueId", it.cueId)
                    put("cueName", it.cueName)
                    put("fxCount", it.fxCount)
                }
                if (fired == null) entryId?.let { put("standbyEntryId", it) }
                moved.held?.let { put("leftStackId", it) }
            }.toString(),
        )
    }

    private fun executeAddCueToStack(input: JsonObject): ToolExecutionResult {
        val stackId = input["stackId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'stackId'")
        val cueId = input["cueId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'cueId'")

        val project = state.projectManager.currentProject
        var refusal: String? = null
        var priorities: StackEntryPositions = emptyMap()
        val added = transaction(state.database) {
            val cue = DaoCue.findById(cueId)?.takeIf { it.project.id == project.id }
                ?: run { refusal = "Cue $cueId is not in the current project"; return@transaction null }
            val placement = placementIn(stackId, project, input) { refusal = it } ?: return@transaction null
            // A new entry: a cue in another stack is shared, never moved (cue model plan D1).
            val entry = placeCueInStack(placement.stack, cue, cueNumber = placement.number, position = placement.position)
            // The positions after it moved, and a live cue's priority is its position.
            priorities = stackEntryPositions(placement.stack)
            cue.name to buildJsonObject { putEntry(entry) }
        } ?: return errorResult(refusal ?: "Failed to add cue $cueId to stack $stackId")
        announceEntriesPlaced(state, stackId, priorities)

        val (cueName, entry) = added
        return ToolExecutionResult(
            success = true,
            description = "Added cue '$cueName' (id=$cueId) to stack $stackId as entry ${entry["entryId"]}" +
                (entry["number"]?.jsonPrimitive?.content?.let { ", Q$it" } ?: ""),
            result = buildJsonObject {
                put("cueName", cueName)
                entry.forEach { (key, value) -> put(key, value) }
            }.toString()
        )
    }

    private fun executeRemoveCueFromStack(input: JsonObject): ToolExecutionResult {
        val stackId = input["stackId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'stackId'")
        val project = state.projectManager.currentProject
        var refusal: String? = null
        data class Removed(val entry: JsonObject, val removal: EntryRemoval, val placesLeft: Long)
        val removed = transaction(state.database) {
            val entry = currentStackEntry(stackId, input) { refusal = it } ?: return@transaction null
            val described = buildJsonObject { putEntry(entry); put("cueName", entry.displayName) }
            val cueId = entry.cueId!!
            val removal = removeEntries(state, project, listOf(entry))
            Removed(described, removal, DaoCueStackEntry.find { DaoCueStackEntries.cue eq cueId }.count())
        } ?: return errorResult(refusal ?: "Entry not found")
        val (entry, removal, placesLeft) = removed
        announceEntriesRemoved(state, removal, stackId)

        return ToolExecutionResult(
            success = true,
            description = "Removed entry ${entry["entryId"]} ('${entry["cueName"]?.jsonPrimitive?.content}') from stack $stackId — " +
                if (placesLeft > 0) "the cue keeps its $placesLeft other place(s)" else "the cue is now loose",
            result = buildJsonObject {
                put("removed", entry)
                put("cueLeftLoose", placesLeft == 0L)
                put("anchorsRemoved", removal.anchorsRemoved)
            }.toString()
        )
    }

    private fun executeMoveCueToStack(input: JsonObject): ToolExecutionResult {
        val stackId = input["stackId"]?.jsonPrimitive?.int ?: return errorResult("Missing 'stackId'")
        val toStackId = input["toStackId"]?.jsonPrimitive?.intOrNull ?: return errorResult("Missing 'toStackId'")
        val project = state.projectManager.currentProject
        var refusal: String? = null
        val moved = transaction(state.database) {
            val entry = currentStackEntry(stackId, input) { refusal = it } ?: return@transaction null
            when (val outcome = moveEntryChecked(state, project, entry, toStackId)) {
                is EntryMoveOutcome.Refused -> { refusal = outcome.message; null }
                is EntryMoveOutcome.Moved -> outcome.move to buildJsonObject { putEntry(entry); put("cueName", entry.displayName) }
            }
        } ?: return errorResult(refusal ?: "Entry not found")
        val (move, entry) = moved
        announceEntryMoved(state, move)

        return ToolExecutionResult(
            success = true,
            description = "Moved entry ${move.entryId} from stack ${move.fromStackId} to the end of stack ${move.toStackId}" +
                (entry["number"]?.jsonPrimitive?.content?.let { ", as Q$it" } ?: "") +
                (if (move.anchored) ", its prompt-book anchor with it" else ""),
            result = buildJsonObject {
                put("fromStackId", move.fromStackId)
                put("entry", entry)
                put("anchored", move.anchored)
            }.toString()
        )
    }

    /** Where create_cue and add_cue_to_stack put a new entry: [stack], its explicit [number], at [position]. */
    private class Placement(val stack: DaoCueStack, val number: String?, val position: Int?)

    /**
     * Stack [stackId] of [project] and [input]'s `number` and `after` for a new entry in it, checked
     * before anything is written; null after [problem]. Inside a transaction.
     */
    private fun placementIn(stackId: Int, project: DaoProject, input: JsonObject, problem: (String) -> Unit): Placement? {
        val stack = DaoCueStack.findById(stackId)?.takeIf { it.project.id == project.id }
            ?: run { problem("Cue stack $stackId is not in the current project"); return null }
        if (stack.type == CueStackType.SEPARATOR.name) { problem("Stack $stackId is a separator"); return null }
        val number = input.present("number")?.let { raw ->
            cueNumberText(raw) ?: run { problem("number must be the cue number as the stack shows it, e.g. \"14\""); return null }
        }
        val canonical = number?.let { typed ->
            parseTypedCueNumber(typed).getOrElse { problem("number: ${it.message}"); return null }
        }
        canonical?.let { explicitNumberClash(stack, it) }?.let { problem(it); return null }
        val position = input.present("after")?.let { raw ->
            val after = raw as? JsonObject ?: run { problem("after must name an entry: {\"entryId\": …} or {\"number\": …}"); return null }
            val ref = EntryRef.of(after, "after", problem) ?: return null
            if (ref.isEmpty) { problem("after must name an entry: {\"entryId\": …} or {\"number\": …}"); return null }
            val entry = findStackEntry(stack, ref, "after", problem, markers = true) ?: return null
            entriesOf(stack).indexOfFirst { it.id == entry.id } + 1
        }
        return Placement(stack, canonical, position)
    }

    /** The entry of current-project stack [stackId] that [input] names, or null after [problem]. Inside a transaction. */
    private fun currentStackEntry(stackId: Int, input: JsonObject, problem: (String) -> Unit): DaoCueStackEntry? {
        val stack = DaoCueStack.findById(stackId)?.takeIf { it.project.id == state.projectManager.currentProject.id }
            ?: run { problem("Cue stack $stackId is not in the current project"); return null }
        val ref = EntryRef.of(input, "entry", problem) ?: return null
        if (ref.isEmpty) { problem("name the entry by entryId or by number"); return null }
        return findStackEntry(stack, ref, "entry", problem)
    }

    /**
     * The entry [input] names in current-project stack [stackId], by `entryId` or `number`; null when it
     * names none.
     */
    private fun namedEntryId(input: JsonObject, stackId: Int): Result<Int?> {
        if (input.present("entryId") == null && input.present("number") == null) return Result.success(null)
        var refusal: String? = null
        val entryId = transaction(state.database) { currentStackEntry(stackId, input) { refusal = it }?.id?.value }
        return entryId?.let { Result.success(it) } ?: Result.failure(IllegalArgumentException(refusal ?: "Entry not found"))
    }

    // ─── Programmer: Record / Include / Update ─────────────────────────────
    //
    // All four go through the same `perform*` cores the REST routes call — see
    // `routes/programmerSurface.kt`. These executors only translate JSON in and JSON out; the
    // decisions about which rows get overwritten are made once, in one place.

    private fun executeRecordCue(input: JsonObject): ToolExecutionResult {
        val mode = parseEnumOrNull<RecordMode>(input["mode"]?.jsonPrimitive?.content ?: "CREATE")
            ?: return errorResult("Unknown record mode '${input["mode"]?.jsonPrimitive?.content}'")
        val source = parseEnumOrNull<RecordSource>(input["source"]?.jsonPrimitive?.content ?: "TOUCHED")
            ?: return errorResult("Unknown record source '${input["source"]?.jsonPrimitive?.content}'")
        val mask = input.families().getOrElse { return errorResult(it.message ?: "Bad mask") }

        val result = performProgrammerRecord(
            state,
            state.projectManager.currentProject,
            mode = mode,
            source = source,
            cueType = CueType.STANDARD,
            cueStackId = input["cueStackId"]?.jsonPrimitive?.intOrNull,
            cueId = input["cueId"]?.jsonPrimitive?.intOrNull,
            mask = mask,
            includeFx = input["includeFx"]?.jsonPrimitive?.booleanOrNull ?: true,
            name = input["name"]?.jsonPrimitive?.contentOrNull,
            cueNumber = input["cueNumber"]?.jsonPrimitive?.contentOrNull,
            sortOrder = input["sortOrder"]?.jsonPrimitive?.intOrNull,
            targets = input.targetList("targets").getOrElse { return errorResult(it.message ?: "Bad targets") },
            scenery = input["scenery"]?.jsonPrimitive?.booleanOrNull ?: true,
            tempo = input["tempo"]?.jsonPrimitive?.booleanOrNull ?: true,
        )

        return when (result) {
            is RecordCoreResult.Failure -> errorResult(result.message)
            is RecordCoreResult.NumberRefused -> errorResult(result.refusal.message)
            is RecordCoreResult.Ok -> ToolExecutionResult(
                success = true,
                description = (if (result.outcome.created) "Recorded new cue" else "Recorded into cue") +
                    " '${result.details.name}' (id=${result.outcome.cueId}) — " +
                    "${result.outcome.assignmentsWritten} value(s), ${result.outcome.layersWritten} layer(s), ${result.outcome.fxWritten} FX" +
                    (if (result.outcome.scenery.written > 0) ", ${result.outcome.scenery.written} scenery change(s)" else "") +
                    (if (result.outcome.tempo.written > 0) ", ${result.outcome.tempo.written} tempo(s)" else ""),
                result = buildJsonObject {
                    put("cueId", result.outcome.cueId)
                    put("cueName", result.details.name)
                    put("created", result.outcome.created)
                    result.stackId?.let { put("cueStackId", it) }
                    put("assignmentsWritten", result.outcome.assignmentsWritten)
                    put("assignmentsRemoved", result.outcome.assignmentsRemoved)
                    put("layersWritten", result.outcome.layersWritten)
                    put("fxWritten", result.outcome.fxWritten)
                    put("sceneryWritten", result.outcome.scenery.written)
                    put("sceneryRemoved", result.outcome.scenery.removed)
                    put("sceneryAlreadyTracked", result.outcome.scenery.alreadyTracked)
                    put("tempoWritten", result.outcome.tempo.written)
                    put("tempoRemoved", result.outcome.tempo.removed)
                    put("republishedLive", result.republishedLive)
                    putSkips(result.skipped)
                    putStrings("warnings", result.outcome.warnings)
                }.toString()
            )
        }
    }

    private fun executeInclude(input: JsonObject): ToolExecutionResult {
        val mask = input.families().getOrElse { return errorResult(it.message ?: "Bad mask") }
        // The entry a cue is included from, for the indicator (cue model plan §3.5): by id, or by a
        // stack's number; `performProgrammerInclude` checks it places the cue.
        val namesEntry = listOf("entryId", "number", "stackId").any { input.present(it) != null }
        if (namesEntry && input.present("cueId") == null) {
            return errorResult("entryId, stackId and number name the entry a cue is included from: give cueId too")
        }
        var refusal: String? = null
        val entryId = if (!namesEntry) null else {
            transaction(state.database) {
                findProjectEntry(state.projectManager.currentProject, input, "entry") { refusal = it }?.id?.value
            } ?: return errorResult(refusal ?: "Entry not found")
        }

        val result = performProgrammerInclude(
            state,
            state.projectManager.currentProject,
            cueId = input["cueId"]?.jsonPrimitive?.intOrNull,
            lookId = input["lookId"]?.jsonPrimitive?.intOrNull,
            mask = mask,
            fadeMs = input["fadeMs"]?.jsonPrimitive?.longOrNull ?: 0L,
            includeFx = input["includeFx"]?.jsonPrimitive?.booleanOrNull ?: true,
            entryId = entryId,
        )

        return when (result) {
            is IncludeCoreResult.Failure -> errorResult(result.message)
            is IncludeCoreResult.Cue -> ToolExecutionResult(
                success = true,
                description = "Included cue '${result.cueData.cueName}' — ${result.outcome.entriesWritten} " +
                    "value(s), ${result.outcome.fxSpawned} FX and ${result.sceneryIncluded} scenery change(s) staged in the programmer",
                result = buildJsonObject {
                    put("kind", "CUE")
                    put("cueId", result.cueData.cueId)
                    entryId?.let { put("entryId", it) }
                    put("name", result.cueData.cueName)
                    put("entriesWritten", result.outcome.entriesWritten)
                    put("fxSpawned", result.outcome.fxSpawned)
                    put("sceneryIncluded", result.sceneryIncluded)
                    putStrings("fixtureKeys", result.outcome.fixtureKeys)
                    putSkips(result.outcome.skipped)
                    putStrings("warnings", result.outcome.warnings)
                }.toString()
            )
            is IncludeCoreResult.Look -> ToolExecutionResult(
                success = true,
                description = "Included look '${result.lookName}' — ${result.outcome.entriesWritten} " +
                    "value(s), ${result.outcome.fxSpawned} FX and ${result.sceneryIncluded} scenery change(s) staged in the programmer",
                result = buildJsonObject {
                    put("kind", "LOOK")
                    put("lookId", result.lookId)
                    put("name", result.lookName)
                    put("entriesWritten", result.outcome.entriesWritten)
                    put("fxSpawned", result.outcome.fxSpawned)
                    put("sceneryIncluded", result.sceneryIncluded)
                    putStrings("fixtureKeys", result.outcome.fixtureKeys)
                    putSkips(result.outcome.skipped)
                    putStrings("warnings", lookIncludeWarnings(result.lookName, result.outcome, result.sceneryIncluded))
                }.toString()
            )
        }
    }

    private fun executeUpdate(input: JsonObject): ToolExecutionResult {
        input["paletteId"]?.takeUnless { it is JsonNull }?.let { return executeUpdatePalette(input, it) }
        if (listOf("fixtures", "asReference").any { input[it].isPresent() }) {
            return errorResult("fixtures and asReference go with paletteId")
        }
        val mask = input.families().getOrElse { return errorResult(it.message ?: "Bad mask") }
        val targets = input["targets"]?.jsonArray?.map { it.jsonPrimitive.int }

        val result = performProgrammerUpdate(
            state,
            state.projectManager.currentProject,
            targets = targets,
            mask = mask,
            preview = input["preview"]?.jsonPrimitive?.booleanOrNull ?: false,
            includeFx = input["includeFx"]?.jsonPrimitive?.booleanOrNull ?: true,
        )

        return when (result) {
            is UpdateCoreResult.Failure -> errorResult(result.message)
            // Not an error the model can retry its way out of, but not a write either: say what
            // happened and let it re-include rather than reporting a successful update of nothing.
            is UpdateCoreResult.IncludeTargetGone -> errorResult(result.message)
            is UpdateCoreResult.Checklist -> ToolExecutionResult(
                success = true,
                description = "Nothing written — the programmer is sitting on " +
                    "${result.checklist.totalKeys} key(s) across ${result.checklist.stacks.size} stack(s)",
                result = buildJsonObject {
                    put("mode", "CHECKLIST")
                    put("applied", false)
                    put("totalKeys", result.checklist.totalKeys)
                    put("cues", buildJsonArray {
                        for (stack in result.checklist.stacks) {
                            for (cue in stack.cues) {
                                addJsonObject {
                                    put("cueId", cue.cueId)
                                    put("cueName", cue.cueName)
                                    stack.cueStackName?.let { put("stackName", it) }
                                    put("isActive", cue.isActive)
                                    put("keyCount", cue.keyCount)
                                }
                            }
                        }
                    })
                    put("unattributedKeys", result.checklist.unattributed.size)
                    if (targets == null) {
                        putImpact(includedLookUpdateImpact(state, state.projectManager.currentProject, mask, input["includeFx"]?.jsonPrimitive?.booleanOrNull ?: true))
                    }
                }.toString()
            )
            is UpdateCoreResult.LookUpdated -> ToolExecutionResult(
                success = true,
                description = "Updated look '${result.result.lookName}' — ${result.result.rowsWritten} row(s), " +
                    "${result.result.fxWritten} FX and ${result.result.sceneryWritten} scenery change(s) written, " +
                    "${result.result.rowsRemoved} row(s) removed" +
                    result.result.impact?.let { "; ${impactSentence(it.changed, it.kept)}" }.orEmpty(),
                result = buildJsonObject {
                    put("mode", "A")
                    put("applied", result.result.wroteAnything)
                    put("lookId", result.result.lookId)
                    put("lookName", result.result.lookName)
                    put("rowsWritten", result.result.rowsWritten)
                    put("rowsRemoved", result.result.rowsRemoved)
                    put("fxWritten", result.result.fxWritten)
                    put("sceneryWritten", result.result.sceneryWritten)
                    putImpact(result.result.impact)
                    putSkips(result.skipped)
                    putStrings("warnings", result.warnings)
                }.toString()
            )
            is UpdateCoreResult.CuesUpdated -> ToolExecutionResult(
                success = true,
                description = if (result.results.isEmpty()) {
                    "Nothing written"
                } else {
                    "Updated " + result.results.joinToString {
                        "'${it.cueName}' (${it.assignmentsWritten} value(s)" +
                            (if (it.assignmentsRemoved > 0) ", ${it.assignmentsRemoved} removed" else "") +
                            (if (it.sceneryWritten > 0) ", ${it.sceneryWritten} scenery change(s)" else "") + ")"
                    }
                },
                result = buildJsonObject {
                    put("mode", result.mode)
                    put("applied", result.results.isNotEmpty())
                    put("results", buildJsonArray {
                        for (r in result.results) {
                            addJsonObject {
                                put("cueId", r.cueId)
                                put("cueName", r.cueName)
                                put("assignmentsWritten", r.assignmentsWritten)
                                put("assignmentsRemoved", r.assignmentsRemoved)
                                put("layersWritten", r.layersWritten)
                                put("fxWritten", r.fxWritten)
                                put("sceneryWritten", r.sceneryWritten)
                                put("republishedLive", r.republishedLive)
                            }
                        }
                    })
                    putSkips(result.skipped)
                    putStrings("warnings", result.warnings)
                }.toString()
            )
        }
    }

    private fun JsonElement?.isPresent() = this != null && this !is JsonNull

    /** `update_from_programmer` with `paletteId`: the programmer's Record into an existing palette. */
    private fun executeUpdatePalette(input: JsonObject, rawId: JsonElement): ToolExecutionResult {
        val paletteId = (rawId as? JsonPrimitive)?.intOrNull ?: return errorResult("paletteId must be an integer")
        for (field in listOf("targets", "mask", "preview", "includeFx")) {
            if (input[field].isPresent()) return errorResult("$field does not go with paletteId: a palette records its own family from fixtures")
        }
        val fixtures = (input["fixtures"] as? JsonArray)?.takeIf { it.isNotEmpty() }
            ?: return errorResult("paletteId needs fixtures: the heads whose values to record")
        val request = PaletteUpdateFromProgrammerRequest(
            targets = runCatching { parseTargets(fixtures) }.getOrElse { return errorResult("Each fixture is an object with 'type' and 'key'") },
            asReference = input["asReference"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
        return when (val result = performPaletteUpdateFromProgrammer(state, state.projectManager.currentProject, paletteId, request)) {
            is PaletteUpdateFromProgrammerResult.NotFound -> errorResult("No palette $paletteId in this project")
            is PaletteUpdateFromProgrammerResult.Invalid -> errorResult(result.message)
            is PaletteUpdateFromProgrammerResult.Ok -> {
                val answer = result.response
                ToolExecutionResult(
                    success = true,
                    description = if (answer.changed) {
                        "Updated palette '${answer.palette.name}' from ${answer.heads} head(s)"
                    } else {
                        "Palette '${answer.palette.name}' already holds what those ${answer.heads} head(s) hold — nothing written"
                    },
                    result = buildJsonObject {
                        put("paletteId", answer.palette.id)
                        put("paletteName", answer.palette.name)
                        put("applied", answer.changed)
                        put("heads", answer.heads)
                        put("rows", buildJsonArray {
                            answer.palette.rows.forEach { row ->
                                addJsonObject {
                                    if (row.targetType != DEFERRED_TARGET_TYPE) put("targetKey", row.targetKey)
                                    put("attribute", row.attribute)
                                    put("value", row.value)
                                }
                            }
                        })
                        if (answer.referenced > 0) put("referenced", answer.referenced)
                        if (answer.skipped.isNotEmpty()) {
                            put("skipped", buildJsonArray {
                                answer.skipped.forEach { skip ->
                                    addJsonObject {
                                        put("fixtureKey", skip.fixtureKey)
                                        put("attribute", skip.attribute)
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

    private fun executeCreatePalette(input: JsonObject): ToolExecutionResult {
        val rows = input["rows"]?.jsonArray?.map { row ->
            val obj = row.jsonObject
            val targetKey = obj["targetKey"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            PaletteRowDto(
                // A row with no fixture key is *deferred*, which is the generic template an
                // effect can reference by uuid — so the absent key is the meaningful default,
                // not a missing field.
                targetType = if (targetKey == null) DEFERRED_TARGET_TYPE else TargetRef.Fixture.TYPE,
                targetKey = targetKey.orEmpty(),
                attribute = obj["attribute"]?.jsonPrimitive?.contentOrNull
                    ?: return errorResult("A palette row is missing 'attribute'"),
                value = obj["value"]?.jsonPrimitive?.contentOrNull
                    ?: return errorResult("A palette row is missing 'value'"),
            )
        } ?: emptyList()

        // An effect template instead of rows (D1). Reuses `parseLookFx`, which is where the
        // enum checks live, then drops the fields a template effect has no place for — the target
        // (D3) and the sort order (D2).
        val effect = input["fx"]?.jsonObject?.let { obj ->
            val spec = parseLookFx(obj, "fx")
            PaletteFxDto(
                fxType = spec.fxType,
                family = spec.family,
                attribute = when (val landing = fxLandingInPatch(state, spec)) {
                    is FxLanding.Refused -> return errorResult("fx: ${landing.message}")
                    is FxLanding.Lands -> landing.attribute
                },
                cycle = spec.cycle,
                blendMode = spec.blendMode,
                order = spec.order,
                phaseOffset = spec.phaseOffset,
                elementMode = spec.elementMode,
                elementFilter = spec.elementFilter,
                timing = spec.timing,
                parameters = spec.parameters,
                speedMasterUuid = spec.speedMasterUuid,
                rateSpeedMasterUuid = spec.rateSpeedMasterUuid,
                ownBpm = spec.ownBpm,
                amount = spec.amount,
                direction = spec.direction,
                runs = spec.runs,
                spread = spec.spread,
                wings = spec.wings,
                segments = spec.segments,
                parts = spec.parts,
                spreadUnit = spec.spreadUnit,
                cycleUnit = spec.cycleUnit,
                start = spec.start,
            )
        }
        // Said here rather than left to the write boundary only because the model reads this
        // message and retries: "must hold at least one value" would not tell it which field to add.
        if (rows.isEmpty() && effect == null) return errorResult("Missing 'rows' or 'fx'")

        val result = performPaletteCreate(
            state,
            state.projectManager.currentProject,
            PaletteInput(
                name = input["name"]?.jsonPrimitive?.contentOrNull,
                notes = input["notes"]?.jsonPrimitive?.contentOrNull,
                fadeDurationMs = input["fadeDurationMs"]?.jsonPrimitive?.longOrNull,
                rows = rows,
                fx = effect,
            ),
        )

        return when (result) {
            is PaletteCreateResult.Invalid -> errorResult(result.message)
            is PaletteCreateResult.Duplicate -> errorResult(result.message)
            is PaletteCreateResult.Ok -> ToolExecutionResult(
                success = true,
                description = "Created palette '${result.palette.name}' " +
                    (result.palette.fx
                        ?.let { "(FX: ${it.fxType})" }
                        ?: "(${result.palette.rows.size} row(s))") +
                    " — reference it as pal:${result.palette.uuid}",
                result = buildJsonObject {
                    put("paletteId", result.palette.id)
                    put("uuid", result.palette.uuid)
                    put("name", result.palette.name)
                    put("family", result.palette.family)
                    put("kind", result.palette.kind)
                    put("isGeneric", result.palette.isGeneric)
                    put("rowCount", result.palette.rows.size)
                }.toString()
            )
        }
    }

    // ─── Helpers ───────────────────────────────────────────────────────────

    /**
     * One Look effect out of a tool call.
     *
     * The enum-valued fields are checked before the spec is returned: this path writes
     * `look_effects` rows directly, and `executeTool`'s catch is the AI surface's 400 — the model
     * is told the valid set and can retry, rather than the desk storing a blend it will not play.
     */
    private fun parseLookFx(named: JsonObject, at: String): LookFxSpec {
        val obj = fxAsToday(named)
        val timing = parseFxTiming(obj, at)
        val dynamics = parseFxDynamics(obj, at)
        val spec = LookFxSpec(
            fxType = obj.requiredString("fxType", at),
            family = obj.requiredString("family", at),
            attribute = obj["attribute"]?.jsonPrimitive?.contentOrNull,
            cycle = timing.cycle,
            blendMode = obj.requiredString("blendMode", at),
            order = obj["order"]?.jsonPrimitive?.content ?: "UNIFIED",
            phaseOffset = obj["phaseOffset"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            timing = parseTiming(obj, at),
            elementMode = obj["elementMode"]?.jsonPrimitive?.contentOrNull ?: ElementMode.NEW_FX_DEFAULT.name,
            elementFilter = obj["elementFilter"]?.jsonPrimitive?.contentOrNull,
            parameters = obj["parameters"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap(),
            speedMasterUuid = timing.speedMasterUuid,
            rateSpeedMasterUuid = timing.rateSpeedMasterUuid,
            ownBpm = timing.ownBpm,
            amount = dynamics.amount,
            direction = dynamics.direction,
            runs = dynamics.runs,
            spread = dynamics.spread,
            wings = dynamics.wings,
            segments = dynamics.segments,
            parts = dynamics.parts,
            spreadUnit = SpreadUnit.toStored(dynamics.spreadUnit),
            cycleUnit = timing.cycleUnit?.name,
            start = FxStart.toStored(dynamics.start),
        )
        FxSpecCoercion.Strict.problem(
            blendMode = spec.blendMode,
            order = spec.order,
            elementMode = spec.elementMode,
            elementFilter = spec.elementFilter,
            direction = spec.direction,
            amount = spec.amount,
            runs = spec.runs,
            spread = spec.spread,
            wings = spec.wings,
            segments = spec.segments,
            parts = spec.parts,
            spreadUnit = spec.spreadUnit,
            cycleUnit = spec.cycleUnit,
            timing = spec.timing,
            start = spec.start,
        )?.let { throw IllegalArgumentException(it) }
        state.show.fxRegistry.fxWriteProblem(spec.fxType, spec.parameters, spec.family)
            ?.let { throw IllegalArgumentException("$at: $it") }
        return spec
    }

    /**
     * One ad-hoc cue effect out of a tool call.
     *
     * No enum check here, unlike [parseLookFx]: everything this returns goes through
     * `writeCueChildren`, which rejects an unrecognised value itself, and `executeTool`'s catch
     * turns that message into a failed result the same way.
     */
    private fun parseAdHocFxFromJson(named: JsonObject, at: String): CueAdHocFxDto {
        val obj = fxAsToday(named)
        val timing = parseFxTiming(obj, at)
        val dynamics = parseFxDynamics(obj, at)
        val target = parseAdHocFxTarget(obj, at)
        return CueAdHocFxDto(
            targetType = target.discriminator,
            targetKey = target.key,
            fxType = obj.requiredString("fxType", at),
            family = obj.requiredString("family", at),
            attribute = obj["attribute"]?.jsonPrimitive?.contentOrNull,
            cycle = timing.cycle,
            blendMode = obj.requiredString("blendMode", at),
            order = obj["order"]?.jsonPrimitive?.content ?: "UNIFIED",
            phaseOffset = obj["phaseOffset"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            elementMode = obj["elementMode"]?.jsonPrimitive?.contentOrNull ?: ElementMode.NEW_FX_DEFAULT.name,
            elementFilter = obj["elementFilter"]?.jsonPrimitive?.contentOrNull,
            timing = parseTiming(obj, at),
            parameters = obj["parameters"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap(),
            speedMasterUuid = timing.speedMasterUuid,
            rateSpeedMasterUuid = timing.rateSpeedMasterUuid,
            ownBpm = timing.ownBpm,
            amount = dynamics.amount,
            direction = dynamics.direction,
            runs = dynamics.runs,
            spread = dynamics.spread,
            wings = dynamics.wings,
            segments = dynamics.segments,
            parts = dynamics.parts,
            spreadUnit = SpreadUnit.toStored(dynamics.spreadUnit),
            cycleUnit = timing.cycleUnit?.name,
            start = FxStart.toStored(dynamics.start),
        )
    }


    /**
     * Amount, Direction, Runs and the spread's shape as a tool call gives them (effects plan D2, D5, D9,
     * D4), defaults filled in.
     */
    private data class ParsedFxDynamics(
        val amount: Double,
        val direction: String,
        val runs: Int?,
        val spread: Double = 1.0,
        val wings: Int = 1,
        val segments: Int = 1,
        val parts: Int = 0,
        val spreadUnit: SpreadUnit = SpreadUnit.CYCLE,
        val start: FxStart = FxStart.FREE,
    )

    /**
     * Those out of one effect in a tool call, each refused by name when malformed — an amount outside
     * 0–1, an unknown direction or start, a count below one, a spread outside 0–2 (0–16 steps under `STEP`), a
     * count of wings, segments or parts out of range, or `STEP` on an FX with no steps — so the model is
     * told which and can retry. Wings under a mirrored order are refused by the spec's own check
     * ([FxSpecCoercion.Strict.problem]), which has the order. An FX that steps and names neither a
     * spread nor a unit starts one step behind (fx-settings plan D7).
     */
    private fun parseFxDynamics(obj: JsonObject, at: String): ParsedFxDynamics {
        val amount = obj.present("amount")?.let {
            (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.doubleOrNull
                ?: throw IllegalArgumentException("$at: 'amount' must be a number from 0 to 1")
        } ?: 1.0
        FxSpecCoercion.Strict.amountProblem(amount)?.let { throw IllegalArgumentException("$at: $it") }
        val direction = obj.present("direction")?.let {
            val raw = (it as? JsonPrimitive)?.contentOrNull
                ?: throw IllegalArgumentException("$at: 'direction' must be FORWARD, BACKWARD or BOUNCE")
            FxSpecCoercion.Names.direction(raw)?.name
                ?: throw IllegalArgumentException("$at: 'direction' must be FORWARD, BACKWARD or BOUNCE, got '$raw'")
        } ?: (registrationFor(obj)?.defaultDirection ?: FxDirection.FORWARD).name
        val runs = obj.present("runs")?.let {
            (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.intOrNull
                ?: throw IllegalArgumentException("$at: 'runs' must be a whole number of cycles")
        }
        runs?.let { n -> FxSpecCoercion.Strict.runsProblem(n)?.let { throw IllegalArgumentException("$at: $it") } }
        val start = obj.present("start")?.let {
            val names = FxStart.entries.joinToString { s -> s.name }
            val raw = (it as? JsonPrimitive)?.contentOrNull
                ?: throw IllegalArgumentException("$at: 'start' must be one of $names")
            FxSpecCoercion.Names.start(raw) ?: throw IllegalArgumentException("$at: 'start' must be one of $names, got '$raw'")
        } ?: FxStart.FREE
        val spreadUnit = obj.present("spreadUnit")?.let {
            val raw = (it as? JsonPrimitive)?.contentOrNull
                ?: throw IllegalArgumentException("$at: 'spreadUnit' must be CYCLE or STEP")
            FxSpecCoercion.Names.spreadUnit(raw)
                ?: throw IllegalArgumentException("$at: 'spreadUnit' must be CYCLE or STEP, got '$raw'")
        }
        val sentSpread = obj.present("spread")?.let {
            (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.doubleOrNull
                ?: throw IllegalArgumentException("$at: 'spread' must be a number (0 to 2, or steps under STEP)")
        }
        val fxType = obj["fxType"]?.jsonPrimitive?.contentOrNull
        val fxSteps = fxType?.let { state.show.fxRegistry.steps(it) }
        val unit = spreadUnit ?: if (sentSpread == null) SpreadUnit.newFx(fxSteps == true) else SpreadUnit.CYCLE
        val spread = sentSpread ?: 1.0
        fun count(field: String, default: Int): Int = obj.present(field)?.let {
            (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.intOrNull
                ?: throw IllegalArgumentException("$at: '$field' must be a whole number")
        } ?: default
        val wings = count("wings", 1)
        val segments = count("segments", 1)
        val parts = count("parts", 0)
        FxSpecCoercion.Strict.spreadProblem(spread, wings, segments, parts, SpreadOrder.NORMAL, unit, fxType, fxSteps)
            ?.let { throw IllegalArgumentException("$at: $it") }
        return ParsedFxDynamics(amount, direction, runs, spread, wings, segments, parts, unit, start)
    }

    /** An FX's `timing`, `CYCLE` or `HEAD`, as a tool call gives it; absent is the FX type's own. */
    private fun parseTiming(obj: JsonObject, at: String): Timing? = obj.present("timing")?.let {
        val raw = (it as? JsonPrimitive)?.contentOrNull
            ?: throw IllegalArgumentException("$at: 'timing' must be CYCLE or HEAD")
        timingOf(raw.uppercase()) ?: throw IllegalArgumentException("$at: 'timing' must be CYCLE or HEAD, got '$raw'")
    }

    /** An effect's timing as a tool call gives it, with venue-visit plan D16's defaults filled in. */
    private data class ParsedFxTiming(
        val cycle: Double,
        /** What [cycle] counts (beat-timing plan D8), or null on an FX with no steps. */
        val cycleUnit: CycleUnit?,
        val speedMasterUuid: String?,
        val rateSpeedMasterUuid: String?,
        /** A beat effect's Own tempo (fx-speed plan D3), or null. */
        val ownBpm: Double?,
    )

    /**
     * The timing fields of one effect out of a tool call (venue-visit plan D16, fx-speed plan D3–D5).
     *
     * An Own tempo beside a master is refused — two answers to one question — as is one on a
     * wall-clock effect. The old `seconds` is read by D5: a beat effect onto Own tempo 120 at twice a
     * `cycle` sent as seconds, else at the tempo of the master it would have followed with its cycle
     * kept; a wall-clock effect onto Natural. An omitted `cycle` is the FX's own default (four beats but
     * where its frontmatter says otherwise), and a **beat** effect that names no master and is not on
     * Own tempo is stamped with the master whose `family` matches its family — the library's family
     * for its type, else the call's — as the effect editor stamps a new effect. Null keeps meaning
     * master 1 everywhere: the stamp is a uuid written at creation, never a rule resolved later. A
     * wall-clock effect is left on Natural, since four beats mean nothing to an effect timed in seconds.
     *
     * `cycleUnit` (beat-timing plan D8, D10) is `STEP` on an FX that steps and names no `cycle` — one beat
     * a step — and the whole cycle on one that names a cycle alone; `STEP` on an FX with no steps, or
     * beside `timing: HEAD`, is refused.
     */
    private fun parseFxTiming(obj: JsonObject, at: String): ParsedFxTiming {
        val seconds = obj.present("seconds")?.let {
            it.jsonPrimitive.booleanOrNull ?: throw IllegalArgumentException("$at: 'seconds' must be a boolean")
        } ?: false
        val ownBpm = obj.present("ownBpm")?.let {
            (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.doubleOrNull
                ?: throw IllegalArgumentException("$at: 'ownBpm' must be a number")
        }
        val speed = checkedSpeedMasterUuid(obj["speedMasterUuid"])
        val rate = checkedSpeedMasterUuid(obj["rateSpeedMasterUuid"])
        ownTempoTimingConflict(ownBpm, seconds, null, speed, rate)?.let { throw IllegalArgumentException("$at: $it") }
        val kind = registrationFor(obj)?.timingSource ?: TimingSource.BEAT
        val sent = if (obj.present("cycle") == null) null else obj.requiredDouble("cycle", at)
        val familyMaster = familyMasterFor(obj)
        val clock = try {
            resolveRequestedClock(kind, ownBpm, seconds, null, sent) {
                state.show.fxEngine.speedMasters.runningBpmOf(familyMaster?.let(java.util.UUID::fromString))
            }
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("$at: ${e.message}")
        }
        val named = obj.present("cycleUnit")?.let {
            val raw = (it as? JsonPrimitive)?.contentOrNull
                ?: throw IllegalArgumentException("$at: 'cycleUnit' must be CYCLE or STEP")
            FxSpecCoercion.Names.cycleUnit(raw)
                ?: throw IllegalArgumentException("$at: 'cycleUnit' must be CYCLE or STEP, got '$raw'")
        }
        val fxType = obj["fxType"]?.jsonPrimitive?.contentOrNull
        val fxSteps = fxType?.let { state.show.fxRegistry.steps(it) }
        val headTiming = parseTiming(obj, at) == Timing.HEAD
        FxSpecCoercion.Strict.cycleProblem(named, if (headTiming) Timing.HEAD else null, fxType, fxSteps)
            ?.let { throw IllegalArgumentException("$at: $it") }
        val (cycle, cycleUnit) = CycleUnit.forNewFx(clock.cycle, named, fxSteps, headTiming, registrationFor(obj)?.defaultCycle)
        if (cycle <= 0.0) throw IllegalArgumentException("$at: 'cycle' must be greater than 0")
        val stamped = speed ?: if (clock.ownBpm != null) null else familyMaster
        return ParsedFxTiming(cycle, cycleUnit, stamped, rate, clock.ownBpm)
    }

    /** The registration of the effect [obj] names, whose defaults fill what the call leaves out. */
    private fun registrationFor(obj: JsonObject) =
        obj["fxType"]?.jsonPrimitive?.contentOrNull?.let { state.show.fxRegistry.getRegistration(it) }

    /** D16's default master for a beat effect named in [obj]: the one tagged for its family, or null. */
    private fun familyMasterFor(obj: JsonObject): String? {
        val fxType = obj["fxType"]?.jsonPrimitive?.contentOrNull ?: return null
        return familyMasterUuidFor(
            state.show.fxRegistry, state.show.fxEngine.speedMasters, fxType,
            obj["family"]?.jsonPrimitive?.contentOrNull,
            obj["attribute"]?.jsonPrimitive?.contentOrNull,
        )?.toString()
    }

    /** A Look effect's target and type: what pairs a re-sent one with the row it was. */
    private data class HeldFx(val targetType: String, val targetKey: String, val fxType: String)

    /**
     * A Look's `effects` out of a tool call, each on the target it names — as an ad-hoc effect names
     * one ([parseAdHocFxTarget]), and each checked to land there ([landedFxAttribute]), its heads
     * skipped added to `skips`. A one-shot trigger or fixture command one would name is refused
     * by `writeLookChildren`, against the project's patch.
     */
    private fun parseLookFxList(
        items: JsonArray,
        skips: MutableList<FxSkipAt>,
        heldUnnamed: Set<HeldFx> = emptySet(),
    ): List<LookFxDto> =
        items.mapIndexed { index, item ->
            val at = "fx[$index]"
            val obj = item as? JsonObject ?: throw IllegalArgumentException("$at must be an object")
            val spec = parseLookFx(obj, at)
            val target = parseAdHocFxTarget(obj, at)
            val landed = landedFxAttribute(state, at, target, spec, skips)
            // A row the Look holds with no attribute keeps none where that runs as checked, so it pairs.
            val keepsUnnamed = spec.attribute == null && HeldFx(target.discriminator, target.key, spec.fxType) in heldUnnamed &&
                FxSpawner.resolveTargetForCue(state, target, spec)?.attribute == landed
            LookFxDto(
                targetType = target.discriminator,
                targetKey = target.key,
                fxType = spec.fxType,
                family = spec.family,
                attribute = landed.takeUnless { keepsUnnamed },
                cycle = spec.cycle,
                blendMode = spec.blendMode,
                order = spec.order,
                phaseOffset = spec.phaseOffset,
                elementMode = spec.elementMode,
                elementFilter = spec.elementFilter,
                timing = spec.timing,
                parameters = spec.parameters,
                speedMasterUuid = spec.speedMasterUuid,
                rateSpeedMasterUuid = spec.rateSpeedMasterUuid,
                ownBpm = spec.ownBpm,
                amount = spec.amount,
                direction = spec.direction,
                runs = spec.runs,
                spread = spec.spread,
                wings = spec.wings,
                segments = spec.segments,
                parts = spec.parts,
                spreadUnit = spec.spreadUnit,
                cycleUnit = spec.cycleUnit,
                start = spec.start,
                sortOrder = index,
            )
        }

    /** An ad-hoc effect's `targets` list (effects plan D3), else its `targetType` and `targetKey`. */
    private fun parseAdHocFxTarget(obj: JsonObject, at: String): FxTargetsRef {
        val list = obj["targets"] as? JsonArray
            ?: return FxTargetsRef.ofOrNull(obj.requiredString("targetType", at), obj.requiredString("targetKey", at))
                ?: throw IllegalArgumentException("$at: targetType must be 'fixture' or 'group' (or send targets)")
        if (obj["targetType"] != null || obj["targetKey"] != null) {
            throw IllegalArgumentException("$at: send targets, or targetType and targetKey — not both")
        }
        if (list.isEmpty()) throw IllegalArgumentException("$at: targets names no fixture or group")
        val refs = list.mapIndexed { i, element ->
            val item = element as? JsonObject ?: throw IllegalArgumentException("$at.targets[$i] must be an object")
            TargetRef.ofOrNull(item.requiredString("type", "$at.targets[$i]"), item.requiredString("key", "$at.targets[$i]"))
                ?: throw IllegalArgumentException("$at.targets[$i]: type must be 'fixture' or 'group'")
        }
        return FxTargetsRef.of(refs)
    }

    /** [field] of an effect at [at], refused by name when it is absent, null or blank. */
    private fun JsonObject.requiredString(field: String, at: String): String =
        (this[field] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("$at is missing '$field'")

    private fun JsonObject.requiredDouble(field: String, at: String): Double {
        val raw = this[field] as? JsonPrimitive
        if (raw == null || raw is JsonNull) throw IllegalArgumentException("$at is missing '$field'")
        return raw.doubleOrNull ?: throw IllegalArgumentException("$at: '$field' must be a number")
    }

    /** [field], or null when it is absent or JSON null. */
    private fun JsonObject.present(field: String): JsonElement? = this[field]?.takeIf { it !is JsonNull }

    /**
     * Resolve a tool-supplied speed-master reference against the live bank, or null when the
     * uuid names no master. A null [raw] resolves to master 1, the global tempo — that is what
     * every "no master given" surface means.
     */
    private fun resolveSpeedMaster(raw: String?): SpeedMasterBank.MasterState? {
        val masters = state.show.fxEngine.speedMasters.masterStates()
        val wanted = speedMasterUuidOrNull(raw)
        if (raw != null && wanted == null) return null
        return if (wanted == null) masters.first() else masters.firstOrNull { it.uuid == wanted }
    }

    /**
     * A speed-master reference on its way into a stored row, checked against the live bank.
     *
     * Unknown uuids are rejected rather than written: `SpeedMasterBank.slotFor` resolves a
     * dangling reference to master 1, so a mistyped uuid would run at the global tempo forever
     * while looking like it had been accepted. Throwing here reaches the model as a failed tool
     * result it can retry — the same bargain [parseLookFx] strikes over blend modes.
     */
    private fun checkedSpeedMasterUuid(element: JsonElement?): String? {
        val raw = element?.jsonPrimitive?.contentOrNull ?: return null
        resolveSpeedMaster(raw) ?: throw IllegalArgumentException(unknownSpeedMasterMessage(raw))
        return raw
    }

    /** Names what the model got wrong *and* the masters it could have picked, so a retry lands. */
    private fun unknownSpeedMasterMessage(raw: String?): String {
        val known = state.show.fxEngine.speedMasters.masterStates()
            .joinToString(", ") { "${it.name}=${it.uuid ?: "(unsaved)"}" }
        return "Unknown speed master '$raw'. Known masters: $known"
    }

    /**
     * The parsed `mask` argument, or null when it names a family that does not exist.
     *
     * Doubly-wrapped on purpose: the outer null is "reject this call", the inner one is the
     * legitimate "no mask at all" that [parseFamilies] returns for an absent or complete mask.
     */
    private fun JsonObject.families(): Result<Set<AttributeFamily>?> = runCatching {
        parseFamilies(this["mask"]?.jsonArray?.map { it.jsonPrimitive.content })
    }

    /**
     * The target list under [key], or a failure naming the field a model left out — the same
     * "say which field is missing" treatment every other required argument here gets, rather
     * than an NPE surfacing through the dispatcher's generic handler.
     */
    private fun JsonObject.targetList(key: String): Result<List<CueTargetDto>?> = runCatching {
        this[key]?.jsonArray?.map {
            val obj = it.jsonObject
            CueTargetDto(
                type = obj["type"]?.jsonPrimitive?.contentOrNull
                    ?: throw IllegalArgumentException("A '$key' entry is missing 'type'"),
                key = obj["key"]?.jsonPrimitive?.contentOrNull
                    ?: throw IllegalArgumentException("A '$key' entry is missing 'key'"),
            )
        }
    }

    /** Skips and warnings are omitted when empty — an empty array is noise in a tool result. */
    private fun JsonObjectBuilder.putSkips(skips: List<RecordSkip>) {
        if (skips.isEmpty()) return
        put("skipped", buildJsonArray {
            // Through `toDto()`, so a skip reads the same here as in the REST response and picks
            // up any field `ProgrammerSkipDto` gains — `universe` and `channel` included, which a
            // hand-picked mapping was already dropping.
            for (dto in skips.map { it.toDto() }) {
                addJsonObject {
                    dto.targetKey?.let { put("targetKey", it) }
                    dto.attribute?.let { put("attribute", it) }
                    dto.universe?.let { put("universe", it) }
                    dto.channel?.let { put("channel", it) }
                    put("reason", dto.reason)
                }
            }
        })
    }

    /** The heads a value could not land on; omitted when every head took it. */
    internal fun JsonObjectBuilder.putValueSkips(skips: List<LookValueSkip>) {
        if (skips.isEmpty()) return
        putJsonArray("skipped") {
            skips.forEach { skip ->
                addJsonObject {
                    put("fixture", skip.target)
                    put("attribute", skip.attribute)
                    put("reason", skip.reason)
                }
            }
        }
    }

    private fun JsonObjectBuilder.putStrings(key: String, values: List<String>) {
        if (values.isEmpty()) return
        put(key, buildJsonArray { values.forEach { add(it) } })
    }

    /**
     * `run_fixture_command` (fixture optics plan session 7). Whether the caller may is decided before
     * this is reached, by `McpProtocol`, exactly as the REST route's `requireCommandsAccess` decides it.
     */
    private suspend fun executeRunFixtureCommand(input: JsonObject): ToolExecutionResult {
        val fixtureKey = input["fixtureKey"]?.jsonPrimitive?.contentOrNull ?: return errorResult("Missing 'fixtureKey'")
        val command = input["command"]?.jsonPrimitive?.contentOrNull ?: return errorResult("Missing 'command'")
        return when (val outcome = runFixtureCommand(state, fixtureKey, command)) {
            is FixtureCommandResult.Refused -> ToolExecutionResult(
                success = false,
                description = outcome.message,
                result = buildJsonObject { put("error", outcome.message); put("code", outcome.code) }.toString(),
            )
            is FixtureCommandResult.Done -> {
                val r = outcome.response
                ToolExecutionResult(
                    success = r.completed,
                    description = if (r.completed) "Ran '${r.label}' on '${r.fixtureName}' (${r.holdMs} ms)"
                        else "'${r.label}' on '${r.fixtureName}' was interrupted before its hold ended",
                    result = buildJsonObject {
                        put("fixture", r.fixture)
                        put("command", r.command)
                        put("holdMs", r.holdMs)
                        put("completed", r.completed)
                    }.toString(),
                )
            }
        }
    }

    private fun errorResult(message: String) = ToolExecutionResult(
        success = false,
        description = message,
        result = buildJsonObject { put("error", message) }.toString(),
    )

}

data class ToolExecutionResult(
    val success: Boolean,
    val description: String,
    val result: String,
    /** Images to answer beside [result] — MCP's image content (`render_view`'s PNG). */
    val images: List<ToolImage> = emptyList(),
)

/** One image in a tool's answer: its bytes, base64, and their media type. */
class ToolImage(val mimeType: String, val base64: String)

/**
 * [obj], an FX a tool call names, in today's names (fx-settings plan D3): an FX Wave or Path
 * replaced as that type, with its parameters, family and a beam FX's attribute as
 * [LegacyNames.consolidateFx] and [LegacyNames.absorbFx] store them and the old FX's own cycle and
 * Direction where the call names none; a renamed parameter at its new name. [obj] itself otherwise.
 */
internal fun fxAsToday(obj: JsonObject): JsonObject {
    val fxType = obj["fxType"]?.jsonPrimitive?.contentOrNull ?: return obj
    val stored = LegacyNames.StoredFx(
        fxType = fxType,
        family = obj["family"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        cycle = 0.0, order = "", phaseOffset = 0.0, direction = "", runs = null, spread = 0.0,
        parameters = (obj["parameters"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty(),
        attribute = obj["attribute"]?.jsonPrimitive?.contentOrNull,
    )
    // A tool's call is written today: a parameter under a new name is meant, never stripped.
    val today = (LegacyNames.consolidateFx(stored) { null } ?: LegacyNames.absorbFx(stored, writtenBefore = false) { null })?.fx
        ?: return obj
    val timing = LegacyNames.consolidatedTiming(fxType)
    return JsonObject(
        obj + buildMap {
            put("fxType", JsonPrimitive(today.fxType))
            if (today.family != stored.family) put("family", JsonPrimitive(today.family))
            put("parameters", JsonObject(today.parameters.mapValues { JsonPrimitive(it.value) }))
            today.attribute?.let { put("attribute", JsonPrimitive(it)) }
            if (timing != null && obj["cycle"].let { it == null || it is JsonNull }) put("cycle", JsonPrimitive(timing.first))
            if (timing != null && obj["direction"].let { it == null || it is JsonNull }) put("direction", JsonPrimitive(timing.second))
        },
    )
}

/** [fxAsToday] for a body that names no `family` (a press, a preview draft): one it gains is left out. */
internal fun fxBodyAsToday(obj: JsonObject): JsonObject =
    fxAsToday(obj).let { if ("family" in obj) it else JsonObject(it - "family") }
