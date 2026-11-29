package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind
import uk.me.cormack.lighting7.models.checkPromptBookBookmark

/**
 * `mark_up_prompt_book`'s bookmarks read into what to write.
 * A row names a bookmark by its `id`, else by its kind and title, compared ignoring case and the
 * whitespace around the title, so a second run moves rather than doubles and a corrected label
 * doubles nothing. Two bookmarks sharing a kind and title (a reprise) are named by id or not at all.
 * With `replaceBookmarks` the rows are the whole outline and every bookmark they do not name goes.
 */
internal object BookmarkMarkup {

    /** A bookmark as the book holds it. */
    data class Existing(val id: Int, val kind: String, val title: String, val label: String?, val page: Int, val y: Double)

    /** A bookmark as it will be: [id] null for a new one. */
    data class Write(val id: Int?, val kind: String, val title: String, val label: String?, val page: Int, val y: Double)

    data class Plan(val writes: List<Write>, val removals: List<Existing>)

    fun keyOf(kind: String, title: String): String = kind.trim().uppercase() + "\u0000" + title.trim().lowercase()

    /**
     * The plan for [input]'s `bookmarks`, `removeBookmarks` and `replaceBookmarks` against [existing],
     * each `at` read by [place] into a 0-based page and a y. Every problem is added to [problems].
     */
    fun plan(
        input: JsonObject,
        existing: List<Existing>,
        pageCount: Int,
        problems: MutableList<String>,
        place: (JsonElement?, String) -> Pair<Int, Double>?,
    ): Plan {
        val replace = (input["replaceBookmarks"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
        val rows = rowsOf(input["bookmarks"], "bookmarks", problems)
        val removeRows = rowsOf(input["removeBookmarks"], "removeBookmarks", problems)
        if (replace && input["bookmarks"] !is JsonArray) {
            problems += "replaceBookmarks: give the whole outline as a bookmarks list ([] removes every bookmark)"
        }
        if (replace && removeRows.isNotEmpty()) {
            problems += "removeBookmarks: not with replaceBookmarks, which already removes every bookmark the list leaves out"
        }
        val byId = existing.associateBy { it.id }
        val byKey = existing.groupBy { keyOf(it.kind, it.title) }

        /** The one existing bookmark [row] names, or null for none; a reprise without an id is a problem. */
        fun named(row: JsonObject, where: String, kind: String?, title: String?): Existing? {
            if (row.hasId()) {
                val id = row.int("id")
                val found = id?.let(byId::get)
                if (found == null) problems += "$where: no bookmark ${id ?: row["id"]} in this prompt book"
                return found
            }
            if (kind == null || title == null) return null
            val matches = byKey[keyOf(kind, title)].orEmpty()
            if (matches.size > 1) {
                problems += "$where: ${matches.size} $kind bookmarks are titled '${title.trim()}' — " +
                    matches.joinToString("; ") { "id ${it.id} on pdfPage ${it.page + 1}" } + " — name the one meant by its id"
            }
            return matches.singleOrNull()
        }

        val removals = removeRows.mapNotNull { (where, row) ->
            val kind = row.stringField("kind")?.uppercase()
            val title = row.stringField("title")
            if (!row.hasId() && (kind == null || title == null)) {
                problems += "$where: give the bookmark's id, or its kind and title"
                return@mapNotNull null
            }
            named(row, where, kind, title) ?: run {
                if (!row.hasId()) problems += "$where: no $kind bookmark is titled '${title!!.trim()}'"
                null
            }
        }

        val claimed = HashMap<Int, String>()
        // Rows of one key with no id: in a replace, a key two rows share names no existing bookmark.
        val unnamedKeys = rows.filter { !it.second.hasId() }.mapNotNull { (_, row) ->
            val kind = row.stringField("kind")?.uppercase() ?: return@mapNotNull null
            val title = row.stringField("title") ?: return@mapNotNull null
            keyOf(kind, title)
        }.groupingBy { it }.eachCount()
        val idNamed = rows.mapNotNull { it.second.int("id") }.toSet()

        val writes = rows.mapNotNull { (where, row) ->
            val before = problems.size
            val kindGiven = row.stringField("kind")?.uppercase()
            val titleGiven = row.stringField("title")?.trim()
            val hasId = row.hasId()
            if (!hasId && (kindGiven == null || titleGiven.isNullOrEmpty())) {
                problems += "$where: give kind and title (or the id of the bookmark to change)"
                return@mapNotNull null
            }
            val target = when {
                hasId -> named(row, where, kindGiven, titleGiven)
                replace && (unnamedKeys[keyOf(kindGiven!!, titleGiven!!)] ?: 0) > 1 -> null
                replace -> byKey[keyOf(kindGiven!!, titleGiven!!)]?.singleOrNull()?.takeIf { it.id !in idNamed }
                else -> named(row, where, kindGiven, titleGiven)
            }
            if (problems.size > before) return@mapNotNull null
            if (target != null) {
                claimed[target.id]?.let { other ->
                    problems += "$where: names the same bookmark as $other (id ${target.id})"
                    return@mapNotNull null
                }
                claimed[target.id] = where
            }
            val kind = kindGiven ?: target!!.kind
            val title = titleGiven ?: target!!.title
            val label = if (row.containsKey("label")) row.stringField("label")?.trim()?.takeIf { it.isNotEmpty() } else target?.label
            val at = row["at"]?.takeUnless { it is JsonNull }
            val point = when {
                at != null -> place(at, where) ?: return@mapNotNull null
                target != null -> target.page to target.y
                else -> {
                    problems += "$where: a new bookmark needs 'at'"
                    return@mapNotNull null
                }
            }
            checkPromptBookBookmark(kind, title, label, point.first, point.second, pageCount)?.let {
                problems += "$where: $it"
                return@mapNotNull null
            }
            Write(target?.id, kind, title, label, point.first, point.second)
        }

        if (!replace) {
            // Two new rows of one key would be a reprise the second run could never name.
            writes.filter { it.id == null }.groupBy { keyOf(it.kind, it.title) }.values.filter { it.size > 1 }.forEach {
                problems += "bookmarks: ${it.size} new ${it.first().kind} bookmarks are titled '${it.first().title}' — " +
                    "a reprise is written with replaceBookmarks, or one at a time naming the other by its id"
            }
            removals.filter { it.id in claimed }.forEach { problems += "removeBookmarks: bookmark ${it.id} is also in bookmarks" }
        }
        val gone = if (replace) existing.filter { it.id !in claimed } else removals.distinctBy { it.id }
        return Plan(writes, gone)
    }

    /** Whether [input] asks anything of the bookmarks. */
    fun asked(input: JsonObject): Boolean =
        input["bookmarks"] != null || input["removeBookmarks"] != null || (input["replaceBookmarks"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true

    private fun rowsOf(element: JsonElement?, name: String, problems: MutableList<String>): List<Pair<String, JsonObject>> {
        if (element == null || element is JsonNull) return emptyList()
        val array = element as? JsonArray ?: run { problems += "$name must be a list"; return emptyList() }
        return array.mapIndexedNotNull { index, item ->
            val row = item as? JsonObject
            if (row == null) problems += "$name[$index]: not an object"
            row?.let { "$name[$index]" to it }
        }
    }

    private fun JsonObject.hasId(): Boolean = this["id"].let { it != null && it !is JsonNull }

    private fun JsonObject.stringField(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** The kinds a row may name, for the tool's schema. */
    val KINDS: List<String> = PromptBookBookmarkKind.entries.map { it.name }
}
