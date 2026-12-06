package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.BUSK_WIDTHS
import uk.me.cormack.lighting7.models.BuskBankKind
import uk.me.cormack.lighting7.models.BuskFlow
import uk.me.cormack.lighting7.models.BuskPadKind
import uk.me.cormack.lighting7.models.DaoBuskBank
import uk.me.cormack.lighting7.models.DaoBuskColumn
import uk.me.cormack.lighting7.models.DaoBuskPage
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.routes.BuskLayoutBank
import uk.me.cormack.lighting7.routes.BuskLayoutColumn
import uk.me.cormack.lighting7.routes.BuskLayoutOutcome
import uk.me.cormack.lighting7.routes.BuskLayoutPad
import uk.me.cormack.lighting7.routes.BuskLayoutRequest
import uk.me.cormack.lighting7.routes.BuskLayoutRow
import uk.me.cormack.lighting7.routes.BuskPageDto
import uk.me.cormack.lighting7.routes.BuskRecordCache
import uk.me.cormack.lighting7.routes.PadTarget
import uk.me.cormack.lighting7.routes.applyBuskLayout
import uk.me.cormack.lighting7.routes.bankIn
import uk.me.cormack.lighting7.routes.nameTaken
import uk.me.cormack.lighting7.routes.pageDto
import uk.me.cormack.lighting7.routes.pageDtos
import uk.me.cormack.lighting7.routes.pageIn
import uk.me.cormack.lighting7.routes.pagesOf
import uk.me.cormack.lighting7.state.State

/**
 * `set_busk_layout` (busk-surface-mcp plan D2): the busk view's pages, rows, columns and banks over
 * MCP, in one batch of operations.
 *
 * A page operation writes the page row; every other operation reads its page as stored into a
 * document, changes the document and hands it to [applyBuskLayout], so the route's validation and
 * renumbering are the one rule. Operations apply in order inside one transaction; one that fails is
 * reported and skipped, and any failure, or a dry run, rolls the whole call back, so a call is one
 * History entry or none.
 */
internal class BuskLayoutTools(private val state: State) {

    fun setBuskLayout(input: JsonObject): ToolExecutionResult {
        val unknown = input.keys - setOf("operations", "dryRun")
        if (unknown.isNotEmpty()) return refused("unknown argument ${unknown.sorted().joinToString()}; set_busk_layout takes operations and dryRun")
        val operations = input["operations"] as? JsonArray ?: return refused("operations must be an array of {op, …}")
        if (operations.isEmpty()) return refused("operations names nothing to do")
        val dryRunElement = input["dryRun"]?.takeIf { it !is JsonNull }
        val dryRun = dryRunElement?.let { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.booleanOrNull ?: return refused("dryRun must be a boolean") } ?: false
        val project = state.projectManager.currentProject
        val pads = BuskPadTools(state)

        val outcome = transaction(state.database) {
            val run = Run(project, BuskRecordCache(state))
            operations.forEachIndexed { index, raw -> run.apply(raw, "operations[$index]") }
            if (run.problems.isNotEmpty()) {
                TransactionManager.current().rollback()
                return@transaction Outcome.Refused(run.problems)
            }
            val touched = pagesOf(project).filter { it.id.value in run.touched }
            val json = pads.pagesJson(BuskRecordCache(state).pageDtos(touched), pads.heldNow())
            val changed = (run.touched + run.deleted + if (run.reordered) pagesOf(project).map { it.id.value } else emptyList()).distinct()
            if (dryRun) TransactionManager.current().rollback()
            Outcome.Written(changed, json, run.deleted.toList(), run.created.toList())
        }
        return when (outcome) {
            is Outcome.Refused -> refused(outcome.problems.joinToString("; "))
            is Outcome.Written -> {
                if (!dryRun) state.show.fixtures.buskLayoutChanged(outcome.changed)
                ToolExecutionResult(
                    success = true,
                    description = (if (dryRun) "Would make " else "") + "${operations.size} busk layout operation(s)",
                    result = buildJsonObject {
                        if (dryRun) put("dryRun", true)
                        put("pages", outcome.pages)
                        if (outcome.created.isNotEmpty()) put("createdPageIds", buildJsonArray { outcome.created.forEach { add(it) } })
                        if (outcome.deleted.isNotEmpty()) put("deletedPageIds", buildJsonArray { outcome.deleted.forEach { add(it) } })
                    }.toString(),
                )
            }
        }
    }

    private sealed interface Outcome {
        data class Refused(val problems: List<String>) : Outcome

        data class Written(val changed: List<Int>, val pages: JsonArray, val deleted: List<Int>, val created: List<Int>) : Outcome
    }

    /** One call's operations, applied in order against [project]. Must be used inside a transaction. */
    private class Run(val project: DaoProject, val records: BuskRecordCache) {
        val problems = mutableListOf<String>()
        val touched = LinkedHashSet<Int>()
        val deleted = LinkedHashSet<Int>()
        val created = LinkedHashSet<Int>()
        var reordered = false

        fun apply(raw: JsonElement, at: String) {
            val obj = raw as? JsonObject ?: run { problems += "$at must be an object"; return }
            val op = (obj["op"] as? JsonPrimitive)?.contentOrNull?.uppercase()
            val fields = OPERATION_FIELDS[op] ?: run { problems += "$at.op must be one of ${OPERATION_FIELDS.keys.joinToString()}"; return }
            val unknown = obj.keys - fields - "op"
            if (unknown.isNotEmpty()) {
                problems += "$at: ${unknown.sorted().joinToString()} ${if (unknown.size == 1) "is" else "are"} not a field of $op (it takes ${fields.joinToString()})"
                return
            }
            val args = Args(obj, at, problems)
            when (op) {
                "CREATE_PAGE" -> createPage(args)
                "RENAME_PAGE" -> renamePage(args)
                "MOVE_PAGE" -> movePage(args)
                "DELETE_PAGE" -> deletePage(args)
                "ADD_ROW" -> onPage(args) { doc -> addRow(args, doc) }
                "MOVE_ROW" -> onPage(args) { doc -> moveRow(args, doc) }
                "DELETE_ROW" -> onPage(args) { doc -> deleteRow(args, doc) }
                "ADD_COLUMN" -> onPage(args) { doc -> addColumn(args, doc) }
                "SET_COLUMN" -> onColumn(args) { doc, column -> setColumn(args, doc, column) }
                "DELETE_COLUMN" -> onColumn(args) { doc, column -> doc.remove(column) }
                "ADD_BANK" -> onColumn(args) { _, column -> addBank(args, column) }
                "SET_BANK" -> onBank(args) { doc, column, bank -> setBank(args, doc, column, bank) }
                "DELETE_BANK" -> onBank(args) { _, column, bank -> column.banks.remove(bank) }
            }
        }

        // ─── Pages ──────────────────────────────────────────────────────

        private fun createPage(args: Args) {
            val name = args.name("name") ?: return
            val position = args.position("position")
            val rows = args.rows("rows", project)
            if (args.failed) return
            if (nameTaken(project, name, excluding = null)) { args.problem("a busk page named '$name' already exists"); return }
            val pages = pagesOf(project)
            if (position != null && position > pages.size) { args.problem("position $position is past the end of the ${pages.size} page(s)"); return }
            val page = DaoBuskPage.new {
                this.project = this@Run.project
                this.name = name
                sortOrder = pages.size
            }
            created += page.id.value
            touched += page.id.value
            reorder(pages.toMutableList().apply { add(position ?: size, page) })
            if (rows != null) write(page, Doc(rows.toMutableList()), args)
        }

        private fun renamePage(args: Args) {
            val page = args.page(project) ?: return
            val name = args.name("name") ?: return
            if (nameTaken(project, name, excluding = page.id.value)) { args.problem("a busk page named '$name' already exists"); return }
            page.name = name
            touched += page.id.value
        }

        private fun movePage(args: Args) {
            val page = args.page(project) ?: return
            val position = args.position("position", required = true) ?: return
            val others = pagesOf(project).filter { it.id != page.id }
            if (position > others.size) { args.problem("position $position is past the end of the ${others.size + 1} page(s)"); return }
            reorder(others.toMutableList().apply { add(position, page) })
            touched += page.id.value
        }

        private fun deletePage(args: Args) {
            val page = args.page(project) ?: return
            if (!write(page, Doc(mutableListOf()), args)) return
            val id = page.id.value
            page.delete()
            touched -= id
            created -= id
            deleted += id
            reorder(pagesOf(project).filter { it.id.value != id })
        }

        private fun reorder(pages: List<DaoBuskPage>) {
            pages.forEachIndexed { index, page -> page.sortOrder = index }
            reordered = true
        }

        // ─── Rows, columns and banks ────────────────────────────────────

        private fun addRow(args: Args, doc: Doc) {
            val position = args.position("position")
            val columns = args.columns("columns", project, required = true) ?: return
            if (position != null && position > doc.rows.size) { args.problem("position $position is past the end of the page's ${doc.rows.size} row(s)"); return }
            doc.rows.add(position ?: doc.rows.size, columns.toMutableList())
        }

        private fun moveRow(args: Args, doc: Doc) {
            val row = args.row(doc) ?: return
            val position = args.position("position", required = true) ?: return
            if (position >= doc.rows.size) { args.problem("position $position is past the page's last row (${doc.rows.size - 1})"); return }
            doc.rows.add(position, doc.rows.removeAt(row))
        }

        private fun deleteRow(args: Args, doc: Doc) {
            val row = args.row(doc) ?: return
            doc.rows.removeAt(row)
        }

        private fun addColumn(args: Args, doc: Doc) {
            val row = args.row(doc) ?: return
            val position = args.position("position")
            val width = args.int("width", required = true) ?: return
            val banks = args.banks("banks", project, required = true) ?: return
            val columns = doc.rows[row]
            if (position != null && position > columns.size) { args.problem("position $position is past the end of row $row's ${columns.size} column(s)"); return }
            columns.add(position ?: columns.size, Col(null, width, banks.toMutableList()))
        }

        private fun setColumn(args: Args, doc: Doc, column: Col) {
            val width = args.int("width")
            val row = args.int("row")
            val newRow = args.boolean("newRow") ?: false
            val position = args.position("position")
            if (args.failed) return
            if (width == null && row == null && position == null) { args.problem("SET_COLUMN names a width, a row, a position or more"); return }
            width?.let { column.width = it }
            if (row == null && position == null) return
            val from = doc.rows.indexOfFirst { column in it }
            val target = row ?: from
            val limit = if (newRow) doc.rows.size else doc.rows.size - 1
            if (target !in 0..limit) { args.problem("row $target is not on the page (rows 0 to $limit${if (newRow) ", counting a new one" else ""})"); return }
            if (newRow) {
                doc.rows.add(target, mutableListOf())
                if (target <= from) doc.rows[from + 1].remove(column) else doc.rows[from].remove(column)
            } else {
                doc.rows[from].remove(column)
            }
            val columns = doc.rows[target]
            val index = position ?: columns.size
            if (index > columns.size) { args.problem("position $index is past the end of row $target, which then holds ${columns.size} other column(s)"); return }
            columns.add(index, column)
        }

        private fun addBank(args: Args, column: Col) {
            val position = args.position("position")
            val bank = args.bank(project) ?: return
            if (position != null && position > column.banks.size) { args.problem("position $position is past the end of the column's ${column.banks.size} bank(s)"); return }
            column.banks.add(position ?: column.banks.size, bank)
        }

        private fun setBank(args: Args, doc: Doc, column: Col, bank: Bank) {
            val name = if (args.given("name")) args.name("name") else null
            val solo = args.boolean("solo")
            val flow = args.flow()
            val kind = args.kind()
            val offPageOnly = args.boolean("offPageOnly")
            val toColumnId = args.int("columnId")
            val position = args.position("position")
            if (args.failed) return
            if (name == null && solo == null && flow == null && kind == null && offPageOnly == null && toColumnId == null && position == null) {
                args.problem("SET_BANK names a name, solo, flow, kind, offPageOnly, columnId, position or more")
                return
            }
            if (kind == BuskBankKind.RUNNING.name && bank.kind != kind && bank.pads.isNotEmpty()) {
                args.problem("Bank '${bank.name}' holds ${bank.pads.size} pad(s); remove them with set_busk_pads before it becomes a Running bank")
                return
            }
            name?.let { bank.name = it }
            solo?.let { bank.solo = it }
            flow?.let { bank.flow = it }
            kind?.let { bank.kind = it }
            offPageOnly?.let { bank.offPageOnly = it }
            if (toColumnId == null && position == null) return
            val to = if (toColumnId == null) column else doc.column(toColumnId) ?: run {
                val elsewhere = DaoBuskColumn.findById(toColumnId)?.takeIf { it.page.project.id == project.id }
                args.problem(
                    if (elsewhere != null) "column $toColumnId is on another page; a bank moves only within its page (move its pads with set_busk_pads)"
                    else "no busk column $toColumnId in this project (get_busk_pads lists them)",
                )
                return
            }
            column.banks.remove(bank)
            val index = position ?: to.banks.size
            if (index > to.banks.size) { args.problem("position $index is past the end of the column, which then holds ${to.banks.size} other bank(s)"); return }
            to.banks.add(index, bank)
        }

        // ─── The document ───────────────────────────────────────────────

        private fun onPage(args: Args, change: (Doc) -> Unit) {
            val page = args.page(project) ?: return
            edit(page, args) { change(it) }
        }

        private fun onColumn(args: Args, change: (Doc, Col) -> Unit) {
            val columnId = args.int("columnId", required = true) ?: return
            val stored = DaoBuskColumn.findById(columnId)?.takeIf { it.page.project.id == project.id }
                ?: run { args.problem("no busk column $columnId in this project (get_busk_pads lists them)"); return }
            edit(stored.page, args) { doc -> change(doc, doc.column(columnId)!!) }
        }

        private fun onBank(args: Args, change: (Doc, Col, Bank) -> Unit) {
            val bankId = args.int("bankId", required = true) ?: return
            val stored = bankIn(project, bankId) ?: run { args.problem("no busk bank $bankId in this project (get_busk_pads lists them)"); return }
            edit(stored.column.page, args) { doc ->
                val column = doc.rows.flatten().first { c -> c.banks.any { it.id == bankId } }
                change(doc, column, column.banks.first { it.id == bankId })
            }
        }

        private fun edit(page: DaoBuskPage, args: Args, change: (Doc) -> Unit) {
            val doc = Doc.of(records.pageDto(page))
            val before = problems.size
            change(doc)
            if (problems.size == before) write(page, doc, args)
        }

        /** [doc] written over [page]; false with a problem when the layout write refuses it. */
        private fun write(page: DaoBuskPage, doc: Doc, args: Args): Boolean {
            val message = when (val outcome = applyBuskLayout(project, page, doc.toRequest(), records)) {
                is BuskLayoutOutcome.Ok -> null
                BuskLayoutOutcome.NotFound -> "the page is gone"
                is BuskLayoutOutcome.Invalid -> outcome.message
                is BuskLayoutOutcome.Identity -> outcome.message
                is BuskLayoutOutcome.Ref -> outcome.message
            }
            if (message != null) { args.problem(message); return false }
            touched += page.id.value
            return true
        }
    }

    /**
     * A page as an editable document. A column left with no banks goes with them, and a row left
     * with no columns, as the busk view's own editor does.
     */
    private class Doc(val rows: MutableList<MutableList<Col>>) {
        fun column(id: Int): Col? = rows.flatten().firstOrNull { it.id == id }

        fun remove(column: Col) = rows.forEach { it.remove(column) }

        fun toRequest() = BuskLayoutRequest(
            rows.map { row -> row.filter { it.banks.isNotEmpty() } }.filter { it.isNotEmpty() }.map { row ->
                BuskLayoutRow(row.map { c -> BuskLayoutColumn(c.id, c.width, c.banks.map { b -> BuskLayoutBank(b.id, b.name, b.solo, b.flow, b.kind, b.offPageOnly, b.pads) }) })
            },
        )

        companion object {
            fun of(page: BuskPageDto) = Doc(
                page.rows.map { row ->
                    row.columns.map { c ->
                        Col(c.id, c.width, c.banks.map { b ->
                            Bank(b.id, b.name, b.solo, b.flow, b.kind, b.offPageOnly, b.pads.map { d ->
                                BuskLayoutPad(
                                    d.id, paletteId = d.palette?.id, lookId = d.look?.id, cueId = d.cue?.id, cueStackId = d.cueStack?.id,
                                    deskFunction = d.deskFunction,
                                )
                            })
                        }.toMutableList())
                    }.toMutableList()
                }.toMutableList(),
            )
        }
    }

    private class Col(val id: Int?, var width: Int, val banks: MutableList<Bank>)

    private class Bank(
        val id: Int?,
        var name: String,
        var solo: Boolean,
        var flow: String,
        var kind: String,
        var offPageOnly: Boolean,
        val pads: List<BuskLayoutPad>,
    )

    /** One operation's fields, read with the problems each makes named at [at]. */
    private class Args(val obj: JsonObject, val at: String, val problems: MutableList<String>) {
        private val start = problems.size
        val failed get() = problems.size > start

        fun problem(message: String) { problems += "$at: $message" }

        fun given(field: String) = obj[field].let { it != null && it !is JsonNull }

        fun int(field: String, required: Boolean = false): Int? {
            if (!given(field)) { if (required) problem("$field is required"); return null }
            return (obj[field] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: run { problem("$field must be an integer"); null }
        }

        fun position(field: String, required: Boolean = false): Int? =
            int(field, required)?.also { if (it < 0) problem("$field must be 0 or more") }?.takeIf { it >= 0 }

        fun boolean(field: String): Boolean? {
            if (!given(field)) return null
            return (obj[field] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: run { problem("$field must be a boolean"); null }
        }

        fun name(field: String): String? {
            val text = (obj[field] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            if (text.isNullOrEmpty()) { problem("$field must be a non-blank name"); return null }
            return text
        }

        fun flow(): String? {
            if (!given("flow")) return null
            val flow = (obj["flow"] as? JsonPrimitive)?.contentOrNull?.uppercase()
            if (BuskFlow.entries.none { it.name == flow }) { problem("flow must be one of ${BuskFlow.entries.joinToString { it.name }}"); return null }
            return flow
        }

        fun kind(): String? {
            if (!given("kind")) return null
            val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull?.uppercase()
            if (BuskBankKind.entries.none { it.name == kind }) { problem("kind must be one of ${BuskBankKind.entries.joinToString { it.name }}"); return null }
            return kind
        }

        fun page(project: DaoProject): DaoBuskPage? {
            val byId = given("pageId")
            val byName = given("pageName")
            if (byId == byName) { problem("name the page by exactly one of pageId and pageName"); return null }
            if (byId) {
                val id = int("pageId") ?: return null
                return pageIn(project, id) ?: run { problem("no busk page $id in this project (get_busk_pads lists them)"); null }
            }
            val name = name("pageName") ?: return null
            return pagesOf(project).firstOrNull { it.name == name } ?: run { problem("no busk page named '$name' in this project"); null }
        }

        fun row(doc: Doc): Int? {
            val row = int("row", required = true) ?: return null
            if (row !in doc.rows.indices) { problem("row $row is not on the page, which has ${doc.rows.size} row(s) counted from 0"); return null }
            return row
        }

        fun rows(field: String, project: DaoProject): List<MutableList<Col>>? {
            if (!given(field)) return null
            val array = obj[field] as? JsonArray ?: run { problem("$field must be an array of rows, each {columns: [...]}"); return null }
            return array.mapIndexedNotNull { index, row ->
                val columns = (row as? JsonObject)?.let { Args(it, "$at.$field[$index]", problems).columns("columns", project, required = true) }
                    ?: run { if (row !is JsonObject) problem("$field[$index] must be {columns: [...]}"); null }
                columns?.toMutableList()
            }
        }

        fun columns(field: String, project: DaoProject, required: Boolean): List<Col>? {
            if (!given(field)) { if (required) problem("$field is required: at least one {width, banks}"); return null }
            val array = obj[field] as? JsonArray ?: run { problem("$field must be an array of {width, banks}"); return null }
            if (array.isEmpty()) { problem("$field must hold at least one column"); return null }
            return array.mapIndexedNotNull { index, raw ->
                val column = raw as? JsonObject ?: run { problem("$field[$index] must be {width, banks}"); return@mapIndexedNotNull null }
                val args = Args(column, "$at.$field[$index]", problems)
                val unknown = column.keys - setOf("width", "banks")
                if (unknown.isNotEmpty()) args.problem("${unknown.sorted().joinToString()}: a new column takes width and banks")
                val width = args.int("width", required = true)
                val banks = args.banks("banks", project, required = true)
                if (width == null || banks == null) null else Col(null, width, banks.toMutableList())
            }
        }

        fun banks(field: String, project: DaoProject, required: Boolean): List<Bank>? {
            if (!given(field)) { if (required) problem("$field is required: at least one {name, solo?, flow?, kind?, offPageOnly?, pads?}"); return null }
            val array = obj[field] as? JsonArray ?: run { problem("$field must be an array of {name, solo?, flow?, kind?, offPageOnly?, pads?}"); return null }
            if (array.isEmpty()) { problem("$field must hold at least one bank"); return null }
            return array.mapIndexedNotNull { index, raw ->
                val bank = raw as? JsonObject ?: run { problem("$field[$index] must be {name, solo?, flow?, kind?, offPageOnly?, pads?}"); return@mapIndexedNotNull null }
                val unknown = bank.keys - BANK_FIELDS
                val args = Args(bank, "$at.$field[$index]", problems)
                if (unknown.isNotEmpty()) args.problem("${unknown.sorted().joinToString()}: a new bank takes ${BANK_FIELDS.joinToString()}")
                args.bank(project)
            }
        }

        /** A new bank from this operation's own name, solo, flow, kind, offPageOnly and pads. */
        fun bank(project: DaoProject): Bank? {
            val name = name("name")
            val solo = boolean("solo") ?: false
            val flow = flow() ?: BuskFlow.WRAP.name
            val kind = kind() ?: BuskBankKind.PADS.name
            val offPageOnly = boolean("offPageOnly") ?: true
            val pads = pads(project)
            if (name == null || pads == null) return null
            return Bank(null, name, solo, flow, kind, offPageOnly, pads)
        }

        private fun pads(project: DaoProject): List<BuskLayoutPad>? {
            if (!given("pads")) return emptyList()
            val array = obj["pads"] as? JsonArray ?: run { problem("pads must be an array of {paletteId | lookId | cueId | cueStackId | function}"); return null }
            val before = problems.size
            val pads = array.mapIndexedNotNull { index, raw ->
                val pad = raw as? JsonObject ?: run { problem("pads[$index] must be an object"); return@mapIndexedNotNull null }
                val unknown = pad.keys - RECORD_FIELDS.toSet()
                if (unknown.isNotEmpty()) problems += "$at.pads[$index]: ${unknown.sorted().joinToString()}: a pad takes one of ${RECORD_FIELDS.joinToString()}"
                when (val target = padRecordOf(project, pad, "$at.pads[$index]", problems) ?: return@mapIndexedNotNull null) {
                    is PadTarget.Function -> BuskLayoutPad(deskFunction = target.function.name)
                    is PadTarget.Record -> when (target.kind) {
                        BuskPadKind.PALETTE -> BuskLayoutPad(paletteId = target.id)
                        BuskPadKind.LOOK -> BuskLayoutPad(lookId = target.id)
                        BuskPadKind.CUE -> BuskLayoutPad(cueId = target.id)
                        BuskPadKind.CUE_STACK -> BuskLayoutPad(cueStackId = target.id)
                        BuskPadKind.DESK_FUNCTION -> error("a desk function is no record")
                    }
                }
            }
            return pads.takeIf { problems.size == before }
        }
    }

    private fun refused(message: String) = ToolExecutionResult(
        success = false,
        description = message,
        result = buildJsonObject { put("error", message) }.toString(),
    )

    private companion object {
        val BANK_FIELDS = listOf("name", "solo", "flow", "kind", "offPageOnly", "pads")
        val PAGE = listOf("pageId", "pageName")

        val OPERATION_FIELDS: Map<String, List<String>> = linkedMapOf(
            "CREATE_PAGE" to listOf("name", "position", "rows"),
            "RENAME_PAGE" to PAGE + "name",
            "MOVE_PAGE" to PAGE + "position",
            "DELETE_PAGE" to PAGE,
            "ADD_ROW" to PAGE + listOf("position", "columns"),
            "MOVE_ROW" to PAGE + listOf("row", "position"),
            "DELETE_ROW" to PAGE + "row",
            "ADD_COLUMN" to PAGE + listOf("row", "position", "width", "banks"),
            "SET_COLUMN" to listOf("columnId", "width", "row", "newRow", "position"),
            "DELETE_COLUMN" to listOf("columnId"),
            "ADD_BANK" to listOf("columnId", "position") + BANK_FIELDS,
            "SET_BANK" to listOf("bankId", "name", "solo", "flow", "kind", "offPageOnly", "columnId", "position"),
            "DELETE_BANK" to listOf("bankId"),
        )
    }
}

private val BUSK_WIDTHS_TEXT = BUSK_WIDTHS.sorted().joinToString()

internal val setBuskLayoutTool = ToolDef(
    name = "set_busk_layout",
    description = "Lay out the current project's busk view in one batch of operations, applied in order. Pages: CREATE_PAGE " +
        "(name, position?, rows? to fill it at once), RENAME_PAGE, MOVE_PAGE (to position), DELETE_PAGE (everything on it). " +
        "A page is named by pageId or pageName, so a later operation can name a page an earlier one created. A page is rows " +
        "of columns; each column has a width in twelfths ($BUSK_WIDTHS_TEXT) and holds banks; a bank has a name, solo (pressing " +
        "one of its pads releases the others), flow (WRAP, COLUMN or SCROLL) and pads. A bank's kind is PADS, or RUNNING for " +
        "a Running bank, which holds no pads and shows the live stacks, leaving out those with a pad on its page unless " +
        "offPageOnly is false. Rows: ADD_ROW (position?, columns), " +
        "MOVE_ROW (row to position), DELETE_ROW. Columns: ADD_COLUMN (row, position?, width, banks), SET_COLUMN (columnId; " +
        "width, and/or a move to row and position, newRow: true to make the row there), DELETE_COLUMN. Banks: ADD_BANK " +
        "(columnId, position?, name, solo?, flow?, kind?, offPageOnly?, pads?), SET_BANK (bankId; name, solo, flow, kind, " +
        "offPageOnly, and/or a move to columnId and " +
        "position on the same page), DELETE_BANK. Rows, positions count from 0. A column left with no banks goes, and a row " +
        "left with no columns. New pads are {paletteId | lookId | cueId | cueStackId | function}, a palette by its id or " +
        "'pal:{uuid}', function: effectsArm the arm pad; " +
        "set_busk_pads adds, moves and removes pads in banks that exist, across pages. Ids come from get_busk_pads. Every " +
        "operation is checked, every problem is answered at once, and one bad operation writes nothing; dryRun answers the " +
        "pages as they would be and keeps nothing. Answers the pages it touched.",
    inputSchema = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("operations", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("op", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray {
                                listOf(
                                    "CREATE_PAGE", "RENAME_PAGE", "MOVE_PAGE", "DELETE_PAGE", "ADD_ROW", "MOVE_ROW", "DELETE_ROW",
                                    "ADD_COLUMN", "SET_COLUMN", "DELETE_COLUMN", "ADD_BANK", "SET_BANK", "DELETE_BANK",
                                ).forEach { add(it) }
                            })
                        })
                        put("pageId", buildJsonObject { put("type", "integer") })
                        put("pageName", buildJsonObject { put("type", "string") })
                        put("columnId", buildJsonObject { put("type", "integer") })
                        put("bankId", buildJsonObject { put("type", "integer") })
                        put("name", buildJsonObject { put("type", "string"); put("description", "A page's or a bank's name.") })
                        put("row", buildJsonObject { put("type", "integer") })
                        put("newRow", buildJsonObject { put("type", "boolean") })
                        put("position", buildJsonObject { put("type", "integer") })
                        put("width", buildJsonObject { put("type", "integer"); put("description", "Twelfths: $BUSK_WIDTHS_TEXT.") })
                        put("solo", buildJsonObject { put("type", "boolean") })
                        put("flow", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { BuskFlow.entries.forEach { add(it.name) } }) })
                        put("kind", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { BuskBankKind.entries.forEach { add(it.name) } }); put("description", "A bank's kind. RUNNING holds no pads. Default PADS.") })
                        put("offPageOnly", buildJsonObject { put("type", "boolean"); put("description", "A Running bank: leave out stacks with a pad on its page. Default true.") })
                        put("rows", buildJsonObject { put("type", "array"); put("description", "CREATE_PAGE: [{columns: [{width, banks: [{name, solo?, flow?, kind?, offPageOnly?, pads?}]}]}].") })
                        put("columns", buildJsonObject { put("type", "array"); put("description", "ADD_ROW: [{width, banks: [{name, solo?, flow?, kind?, offPageOnly?, pads?}]}].") })
                        put("banks", buildJsonObject { put("type", "array"); put("description", "ADD_COLUMN: [{name, solo?, flow?, kind?, offPageOnly?, pads?}].") })
                        put("pads", buildJsonObject { put("type", "array"); put("description", "ADD_BANK: [{paletteId | lookId | cueId | cueStackId | function}].") })
                    })
                    put("required", buildJsonArray { add("op") })
                })
            })
            put("dryRun", buildJsonObject { put("type", "boolean"); put("description", "Answer what the pages would be and keep nothing. Default false.") })
        })
        put("required", buildJsonArray { add("operations") })
    },
)
