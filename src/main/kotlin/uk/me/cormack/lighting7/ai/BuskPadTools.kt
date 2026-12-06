package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.BuskBankKind
import uk.me.cormack.lighting7.models.BuskDeskFunction
import uk.me.cormack.lighting7.models.BuskPadKind
import uk.me.cormack.lighting7.models.DaoBuskBank
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPads
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.LayerSourceKind
import uk.me.cormack.lighting7.models.buskDeskFunction
import uk.me.cormack.lighting7.routes.AddPadOutcome
import uk.me.cormack.lighting7.routes.BuskPageDto
import uk.me.cormack.lighting7.routes.BuskPadDto
import uk.me.cormack.lighting7.routes.BuskRecordCache
import uk.me.cormack.lighting7.routes.PadRecord
import uk.me.cormack.lighting7.routes.PadTarget
import uk.me.cormack.lighting7.routes.appendBuskPad
import uk.me.cormack.lighting7.routes.bankIn
import uk.me.cormack.lighting7.routes.inRunningOrderMessage
import uk.me.cormack.lighting7.routes.pageDtos
import uk.me.cormack.lighting7.routes.pagesOf
import uk.me.cormack.lighting7.routes.resolvePadRecord
import uk.me.cormack.lighting7.routes.runningBankMessage
import uk.me.cormack.lighting7.state.State

/**
 * The busk pads over MCP (moving-head-fx plan D17): `get_busk_pads` reads the current project's
 * pages to the pad, and `set_busk_pads` adds, moves, repoints and removes pads in one batch
 * (busk-surface-mcp plan D3). The pages, columns and banks themselves are `set_busk_layout`'s.
 *
 * An add is the REST route's append ([appendBuskPad]), then placed. The batch is checked before any
 * row is written and runs in one transaction, rolled back on any problem found while placing or on a
 * dry run, so it is one History entry or none; it fires `buskLayoutChanged` for the pages it touched
 * as the routes do.
 */
internal class BuskPadTools(private val state: State) {

    fun getBuskPads(): ToolExecutionResult {
        val pages = transaction(state.database) {
            BuskRecordCache(state).pageDtos(pagesOf(state.projectManager.currentProject))
        }
        val padCount = pages.sumOf { page -> page.rows.sumOf { row -> row.columns.sumOf { c -> c.banks.sumOf { it.pads.size } } } }
        return ToolExecutionResult(
            success = true,
            description = "${pages.size} busk pages, $padCount pads",
            result = buildJsonObject { put("pages", pagesJson(pages, heldNow())) }.toString(),
        )
    }

    /** What each pad holds now (hall-notes D6): its pad hold, its cue's loose hold or its stack running. */
    fun heldNow(): (BuskPadDto) -> Boolean {
        val show = state.show
        val held = show.padHolds.layers().mapTo(HashSet()) { it.source.kind to it.source.id }
        val manager = show.cueStackManager
        return { pad ->
            when {
                pad.palette != null -> (LayerSourceKind.PALETTE to pad.palette.id) in held
                pad.look != null -> (LayerSourceKind.LOOK to pad.look.id) in held
                pad.cue != null -> manager.holds.looseHeld(pad.cue.id)
                pad.cueStack != null -> manager.isStackActive(pad.cueStack.id)
                pad.deskFunction == BuskDeskFunction.EFFECTS_ARM.name -> state.effectsService.armed.value.armed
                else -> false
            }
        }
    }

    fun setBuskPads(input: JsonObject): ToolExecutionResult {
        val changes = input["changes"] as? JsonArray ?: return refused("changes must be an array of {action, …}")
        if (changes.isEmpty()) return refused("changes names nothing to do")
        val dryRun = (input["dryRun"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        if (input["dryRun"] != null && input["dryRun"] !is JsonNull && dryRun == null) return refused("dryRun must be a boolean")
        val project = state.projectManager.currentProject
        val outcome = transaction(state.database) {
            val records = BuskRecordCache(state)
            val problems = mutableListOf<String>()
            val planned = changes.mapIndexedNotNull { index, raw -> plan(project, raw, "changes[$index]", records, problems) }
            planned.filterIsInstance<Change.OnPad>().groupBy { it.pad.id.value }.filterValues { it.size > 1 }.keys.sorted().forEach {
                problems += "pad $it is named by more than one change"
            }
            if (problems.isNotEmpty()) return@transaction Outcome.Refused(problems)
            check(planned.size == changes.size) { "a change was dropped without a problem" }

            val pageIds = LinkedHashSet<Int>()
            for (change in planned) {
                when (change) {
                    is Change.Add -> when (val added = appendBuskPad(state, project, change.bank, change.target, buildPage = false, records = records)) {
                        is AddPadOutcome.Added -> {
                            pageIds += added.pageId
                            if (change.position != null) {
                                val pads = padsOf(change.bank.id.value)
                                placeAt(pads.dropLast(1), pads.last(), change.position, change.at, problems)
                            }
                        }
                        // Checked above with the same resolve; anything else here is a race, and rolls back.
                        else -> error("${change.at}: the pad could not be added ($added)")
                    }
                    is Change.Replace -> {
                        change.pad.palette = change.record.palette
                        change.pad.look = change.record.look
                        change.pad.cue = change.record.cue
                        change.pad.cueStack = change.record.cueStack
                        change.pad.deskFunction = change.record.deskFunction?.name
                        pageIds += change.pad.bank.column.page.id.value
                    }
                    is Change.Move -> {
                        val from = change.pad.bank
                        val to = change.bank ?: from
                        pageIds += from.column.page.id.value
                        pageIds += to.column.page.id.value
                        change.pad.bank = to
                        val others = padsOf(to.id.value).filter { it.id != change.pad.id }
                        placeAt(others, change.pad, change.position, change.at, problems)
                        if (from.id != to.id) renumber(padsOf(from.id.value).filter { it.id != change.pad.id })
                    }
                    is Change.Remove -> {
                        val bank = change.pad.bank
                        pageIds += bank.column.page.id.value
                        val removed = change.pad.id
                        change.pad.delete()
                        renumber(padsOf(bank.id.value).filter { it.id != removed })
                    }
                }
            }
            if (problems.isNotEmpty()) {
                TransactionManager.current().rollback()
                return@transaction Outcome.Refused(problems)
            }
            val pages = BuskRecordCache(state).pageDtos(pagesOf(project).filter { it.id.value in pageIds })
            val held = heldNow()
            val json = pagesJson(pages, held)
            if (dryRun == true) TransactionManager.current().rollback()
            Outcome.Written(pageIds.toList(), json)
        }
        return when (outcome) {
            is Outcome.Refused -> refused(outcome.problems.joinToString("; "))
            is Outcome.Written -> {
                if (dryRun != true) state.show.fixtures.buskLayoutChanged(outcome.pageIds)
                ToolExecutionResult(
                    success = true,
                    description = (if (dryRun == true) "Would make " else "") +
                        "${changes.size} busk pad change(s) on ${outcome.pageIds.size} page(s)",
                    result = buildJsonObject {
                        if (dryRun == true) put("dryRun", true)
                        put("pages", outcome.pages)
                    }.toString(),
                )
            }
        }
    }

    private sealed interface Change {
        val at: String

        data class Add(override val at: String, val bank: DaoBuskBank, val target: PadTarget, val position: Int?) : Change

        sealed interface OnPad : Change { val pad: DaoBuskPad }

        data class Replace(override val at: String, override val pad: DaoBuskPad, val record: PadRecord.Found) : OnPad

        data class Move(override val at: String, override val pad: DaoBuskPad, val bank: DaoBuskBank?, val position: Int?) : OnPad

        data class Remove(override val at: String, override val pad: DaoBuskPad) : OnPad
    }

    private sealed interface Outcome {
        data class Refused(val problems: List<String>) : Outcome

        data class Written(val pageIds: List<Int>, val pages: JsonArray) : Outcome
    }

    /** One change checked, or null with [problems] grown. Writes nothing. */
    private fun plan(project: DaoProject, raw: JsonElement, at: String, records: BuskRecordCache, problems: MutableList<String>): Change? {
        val obj = raw as? JsonObject ?: run { problems += "$at must be an object"; return null }
        val unknown = obj.keys - CHANGE_KEYS
        if (unknown.isNotEmpty()) problems += "$at: unknown field ${unknown.sorted().joinToString()} (known: ${CHANGE_KEYS.sorted().joinToString()})"
        val action = (obj["action"] as? JsonPrimitive)?.contentOrNull?.uppercase()
        // A null field is an absent one, so a required id sent as null is reported missing.
        fun given(field: String): Boolean = obj[field].let { it != null && it !is JsonNull }
        fun id(field: String): Int? {
            val element = obj[field]?.takeIf { it !is JsonNull } ?: return null
            return (element as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                ?: run { problems += "$at.$field must be an integer id"; null }
        }
        val named = RECORD_FIELDS.filter(::given)
        fun record(): PadTarget? = padRecordOf(project, obj, at, problems)
        fun refusal(outcome: AddPadOutcome): String = when (outcome) {
            is AddPadOutcome.Ref -> "$at names a ${outcome.what} (${outcome.id}) that is not in this project"
            is AddPadOutcome.InRunningOrder -> "$at: ${inRunningOrderMessage(listOf(outcome.name))}"
            is AddPadOutcome.RunningBank -> "$at: ${runningBankMessage(outcome.name)}"
            else -> "$at: $outcome"
        }
        fun pad(): DaoBuskPad? {
            val padId = id("padId") ?: run { if (!given("padId")) problems += "$at.padId is required: a pad's id (get_busk_pads lists them)"; return null }
            return DaoBuskPad.findById(padId)?.takeIf { it.bank.column.page.project.id == project.id }
                ?: run { problems += "$at: no busk pad $padId in this project (get_busk_pads lists them)"; null }
        }
        fun bank(required: Boolean): DaoBuskBank? {
            val bankId = id("bankId")
            if (bankId == null && required && !given("bankId")) problems += "$at.bankId is required: the bank to add to (get_busk_pads lists them)"
            val bank = bankId?.let { bankIn(project, it) ?: run { problems += "$at: no busk bank $it in this project (get_busk_pads lists them)"; null } }
            if (bank != null && bank.kind == BuskBankKind.RUNNING.name) {
                problems += refusal(AddPadOutcome.RunningBank(bank.name))
                return null
            }
            return bank
        }
        fun position(): Int? {
            val position = id("position") ?: return null
            if (position < 0) problems += "$at.position must be 0 or more"
            return position
        }
        return when (action) {
            "ADD" -> {
                if (given("padId")) problems += "$at: an ADD makes a new pad, so it names a bankId, not a padId"
                val bank = bank(required = true)
                val position = position()
                val target = record() ?: return null
                val found = resolvePadRecord(project, target, records)
                if (found is PadRecord.Refused) problems += refusal(found.outcome)
                if (bank == null || found !is PadRecord.Found) null else Change.Add(at, bank, target, position)
            }
            "REPLACE" -> {
                if (given("bankId") || given("position")) problems += "$at: a REPLACE keeps the pad where it is, so it names no bankId or position"
                val pad = pad()
                val target = record() ?: return null
                // A pad re-sent naming the stack it already names passes, as the layout write lets it (D9).
                val keeps = pad != null && target is PadTarget.Record && target.kind == BuskPadKind.CUE_STACK &&
                    pad.readValues[DaoBuskPads.cueStack]?.value == target.id
                when (val found = resolvePadRecord(project, target, records)) {
                    is PadRecord.Found -> pad?.let { Change.Replace(at, it, found) }
                    is PadRecord.Refused -> if (pad != null && keeps && found.outcome is AddPadOutcome.InRunningOrder) {
                        Change.Replace(at, pad, PadRecord.Found(cueStack = pad.cueStack))
                    } else {
                        problems += refusal(found.outcome)
                        null
                    }
                }
            }
            "MOVE" -> {
                if (named.isNotEmpty()) problems += "$at: a MOVE keeps what the pad presses, so it names only padId, bankId and position"
                if (!given("bankId") && !given("position")) problems += "$at: a MOVE names a bankId, a position or both"
                val pad = pad()
                val bank = bank(required = false)
                val position = position()
                pad?.let { Change.Move(at, it, bank, position) }
            }
            "REMOVE" -> {
                if (named.isNotEmpty() || given("bankId") || given("position")) problems += "$at: a REMOVE names only the padId"
                pad()?.let { Change.Remove(at, it) }
            }
            else -> { problems += "$at.action must be ADD, MOVE, REPLACE or REMOVE"; null }
        }
    }

    /** [bankId]'s pads in order, read fresh. Must be called inside a transaction. */
    private fun padsOf(bankId: Int): List<DaoBuskPad> =
        DaoBuskPad.find { DaoBuskPads.bank eq bankId }.sortedWith(compareBy({ it.sortOrder }, { it.uuid }))

    /** [pad] put at [position] among [others] (the end when null), the bank renumbered dense from zero. */
    private fun placeAt(others: List<DaoBuskPad>, pad: DaoBuskPad, position: Int?, at: String, problems: MutableList<String>) {
        val index = position ?: others.size
        if (index > others.size) {
            problems += "$at.position $index is past the end of the bank, which then holds ${others.size} other pad(s)"
            return
        }
        renumber(others.toMutableList().apply { add(index, pad) })
    }

    private fun renumber(pads: List<DaoBuskPad>) = pads.forEachIndexed { index, pad -> pad.sortOrder = index }

    fun pagesJson(pages: List<BuskPageDto>, held: (BuskPadDto) -> Boolean): JsonArray = buildJsonArray {
        pages.forEach { page ->
            addJsonObject {
                put("pageId", page.id)
                put("name", page.name)
                putJsonArray("rows") {
                    page.rows.forEach { row ->
                        addJsonObject {
                            putJsonArray("columns") {
                                row.columns.forEach { column ->
                                    addJsonObject {
                                        put("columnId", column.id)
                                        put("width", column.width)
                                        putJsonArray("banks") {
                                            column.banks.forEach { bank ->
                                                addJsonObject {
                                                    put("bankId", bank.id)
                                                    put("name", bank.name)
                                                    put("solo", bank.solo)
                                                    put("flow", bank.flow)
                                                    put("kind", bank.kind)
                                                    if (bank.kind == BuskBankKind.RUNNING.name) put("offPageOnly", bank.offPageOnly)
                                                    putJsonArray("pads") { bank.pads.forEach { add(padJson(it, held(it))) } }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun padJson(pad: BuskPadDto, held: Boolean): JsonObject = buildJsonObject {
        put("padId", pad.id)
        put("kind", pad.kind)
        put("held", held)
        pad.palette?.let { put("paletteId", it.id); put("paletteRef", "pal:${it.uuid}"); put("name", it.name) }
        pad.look?.let { put("lookId", it.id); put("name", it.name) }
        pad.cue?.let { cue ->
            put("cueId", cue.id)
            put("name", cue.name)
            if (cue.entries.isNotEmpty()) {
                putJsonArray("entries") {
                    cue.entries.forEach { e -> addJsonObject { put("stackId", e.stackId); put("stackName", e.stackName); e.cueNumber?.let { put("number", it) } } }
                }
            }
        }
        pad.cueStack?.let { put("cueStackId", it.id); put("name", it.name) }
        buskDeskFunction(pad.deskFunction)?.let { put("function", it.mcpName); put("name", it.label) }
    }

    private fun refused(message: String) = ToolExecutionResult(
        success = false,
        description = message,
        result = buildJsonObject { put("error", message) }.toString(),
    )

    private companion object {
        val CHANGE_KEYS = setOf("action", "bankId", "padId", "position") + RECORD_FIELDS
    }
}

/** The fields a pad names exactly one of: a record's id, or a desk `function`. */
internal val RECORD_FIELDS = listOf("paletteId", "lookId", "cueId", "cueStackId", "function")

/** How MCP spells a desk function (pyro plan D10): `effectsArm`. */
internal val BuskDeskFunction.mcpName: String
    get() = name.lowercase().split('_').let { parts -> parts.first() + parts.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercase) } }

private const val PAD_NAMES_ONE_MCP = "A pad must name exactly one of paletteId, lookId, cueId, cueStackId or function"

/**
 * What a change or a layout pad names in [obj] — exactly one of [RECORD_FIELDS], a palette by its id
 * or `pal:{uuid}` (busk-surface-mcp plan D1), a desk function by its [mcpName] — or null with
 * [problems] grown. A palette uuid is resolved here, in [project]; an id's existence is the caller's
 * resolve. Must be called inside a transaction.
 */
internal fun padRecordOf(project: DaoProject, obj: JsonObject, at: String, problems: MutableList<String>): PadTarget? {
    fun given(field: String): Boolean = obj[field].let { it != null && it !is JsonNull }
    val named = RECORD_FIELDS.filter(::given)
    if (named.size != 1) {
        problems += "$at: $PAD_NAMES_ONE_MCP"
        return null
    }
    val field = named.single()
    val element = obj.getValue(field)
    if (field == "function") {
        val spelt = (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val function = BuskDeskFunction.entries.firstOrNull { it.mcpName == spelt }
            ?: run { problems += "$at.function must be one of ${BuskDeskFunction.entries.joinToString { it.mcpName }}"; return null }
        return PadTarget.Function(function)
    }
    val id = if (field == "paletteId") {
        val ref = PaletteRef.parse(element, "$at.paletteId").getOrElse { problems += it.message!!; return null }!!
        when (ref) {
            is PaletteRef.ById -> ref.id
            is PaletteRef.ByUuid -> ref.find(project)?.id?.value
                ?: run { problems += "$at names a palette (${ref.spelt}) that is not in this project"; return null }
        }
    } else {
        (element as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: run { problems += "$at.$field must be an integer id"; return null }
    }
    val kind = when (field) {
        "paletteId" -> BuskPadKind.PALETTE
        "lookId" -> BuskPadKind.LOOK
        "cueId" -> BuskPadKind.CUE
        else -> BuskPadKind.CUE_STACK
    }
    return PadTarget.Record(kind, id)
}

internal val getBuskPadsTool = ToolDef(
    name = "get_busk_pads",
    description = "List the current project's busk pages as the busk view lays them out: rows of columns of banks of pads, " +
        "each pad with what it presses — a palette, a Look, a cue (with the stacks and numbers it sits at) or a busk stack — " +
        "by id and name, or the desk function it works (function: effectsArm, the arm pad), and whether it is held now: a " +
        "palette or Look pad's hold, a cue pad's cue, a stack pad's stack running, the arm pad's desk armed. " +
        "A held palette or Look pad is playback above the cue stacks and below the programmer, so clear_programmer leaves it " +
        "and record_cue does not read it. A bank's kind is PADS, or RUNNING for a Running bank, which holds no pads and shows " +
        "the live stacks (offPageOnly: leaving out stacks with a pad on its page). " +
        "The page, column, bank and pad ids are what set_busk_layout and set_busk_pads name.",
    inputSchema = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {})
    },
)

internal val setBuskPadsTool = ToolDef(
    name = "set_busk_pads",
    description = "Change the current project's busk pads in one batch: ADD a pad to a bank (at position, else at its end), " +
        "MOVE a pad to a position in its bank or into another bank on any page (it keeps its id and what it presses), " +
        "REPLACE what a pad presses, or REMOVE a pad (the bank's later pads close up). Positions count from 0 among the " +
        "bank's pads after the change. A pad presses exactly one of a palette (paletteId: its id or 'pal:{uuid}'), a Look, " +
        "a cue or a busk stack (one out of the running order), or is the arm pad (function: effectsArm), which the operator " +
        "presses to arm and disarm the desk's pyro; nothing here arms or fires. A Running bank (kind RUNNING) holds no pads, so an ADD or " +
        "MOVE into one is refused. Changes apply in order. Pages, columns and banks are " +
        "set_busk_layout's; get_busk_pads lists their ids, and an undo gives the pads it puts back new ones, so read them " +
        "again after one. Every change is checked, every problem is answered at once, and one bad change writes nothing; " +
        "dryRun answers the pages as they would be and keeps nothing. Answers the pages it touched, with the new pads' ids.",
    inputSchema = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("changes", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("action", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { add("ADD"); add("MOVE"); add("REPLACE"); add("REMOVE") })
                        })
                        put("bankId", buildJsonObject { put("type", "integer"); put("description", "ADD: the bank the pad joins. MOVE: the bank it moves to; omit to stay in its own.") })
                        put("padId", buildJsonObject { put("type", "integer"); put("description", "MOVE, REPLACE and REMOVE: the pad.") })
                        put("position", buildJsonObject { put("type", "integer"); put("description", "ADD and MOVE: where in the bank, from 0. Omit for the end.") })
                        put("paletteId", paletteRefSchema("ADD and REPLACE: give exactly one of paletteId, lookId, cueId, cueStackId, function. A palette's id or 'pal:{uuid}'."))
                        put("lookId", buildJsonObject { put("type", "integer") })
                        put("cueId", buildJsonObject { put("type", "integer") })
                        put("cueStackId", buildJsonObject { put("type", "integer"); put("description", "A busk stack: one in the running order is refused.") })
                        put("function", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { BuskDeskFunction.entries.forEach { add(it.mcpName) } })
                            put("description", "A desk-function pad: effectsArm is the arm pad, *Arm pyro*.")
                        })
                    })
                    put("required", buildJsonArray { add("action") })
                })
            })
            put("dryRun", buildJsonObject { put("type", "boolean"); put("description", "Answer what the pages would be and keep nothing. Default false.") })
        })
        put("required", buildJsonArray { add("changes") })
    },
)
