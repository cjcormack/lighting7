package uk.me.cormack.lighting7.promptbook

import uk.me.cormack.lighting7.fx.StackEntryPositions
import uk.me.cormack.lighting7.fx.stackEntryPositions
import uk.me.cormack.lighting7.models.CueStackEntryKind
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoPromptBook
import uk.me.cormack.lighting7.models.DaoPromptBookBookmark
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind
import uk.me.cormack.lighting7.models.entriesOf
import uk.me.cormack.lighting7.models.followHeads
import uk.me.cormack.lighting7.models.writeEntryOrder

/**
 * *Add as stack marker* (prompt-book navigation plan D4): a bookmark's title copied once into a stack,
 * as a marker directly before the first cue anchored at or after the bookmark. With a stack named, the
 * first such cue in that stack; else the first in the running order's stacks, in its own stack. A
 * follower's anchor is inactive, so a follower is never the cue. Adding is idempotent: a marker of the
 * title, ignoring case and surrounding whitespace, already among the markers directly before that cue
 * is answered instead.
 */
internal object BookmarkMarkers {

    sealed interface Outcome {
        val bookmarkId: Int
        val title: String
    }

    /** The marker before [beforeEntryId] in [stackId]: written now when [added], else found there. */
    data class Placed(
        override val bookmarkId: Int,
        override val title: String,
        val stackId: Int,
        val stackName: String,
        val markerEntryId: Int,
        val beforeEntryId: Int,
        val added: Boolean,
    ) : Outcome

    /** No cue is anchored at or after the bookmark (in the stack named, when one was). */
    data class NoCueAfter(override val bookmarkId: Int, override val title: String, val stackName: String?) : Outcome

    /** Refused before any bookmark is looked at: the stack named is not one of the project's, or not a stack. */
    class StackRefused(override val message: String) : Exception(message)

    /** What [place] wrote, and each stack's positions for the holds a marker moves. */
    data class Result(val outcomes: List<Outcome>, val positions: StackEntryPositions)

    /** Whether two marker names are the same one. */
    fun sameName(a: String, b: String): Boolean = a.trim().equals(b.trim(), ignoreCase = true)

    /**
     * Each of [bookmarks]' markers in [book]'s project, taken in script order so two bookmarks before
     * one cue land in that order. Inside a transaction.
     */
    fun place(book: DaoPromptBook, bookmarks: List<DaoPromptBookBookmark>, stackId: Int?): Result {
        val project = book.project
        val stacks = project.cueStacks.toList().filter { it.type == CueStackType.STACK.name }
        val named = stackId?.let { id ->
            project.cueStacks.firstOrNull { it.id.value == id } ?: throw StackRefused("Cue stack not found")
        }
        if (named != null && named.type != CueStackType.STACK.name) throw StackRefused("Cannot add a marker to a separator")
        val lists = stacks.associate { it.id.value to entriesOf(it) }
        val heads = followHeads(lists.values.toList())
        val showOrder = stacks.sortedWith(compareBy({ it.sortOrder }, { it.id.value }))
        val searched = if (named != null) listOf(named) else showOrder.filter { it.inRunningOrder }
        val rank = showOrder.withIndex().associate { (i, s) -> s.id.value to i }

        // Every cue entry the search may land on, with its anchor's place: the earliest rect, as the book orders them.
        val placeByEntry = book.anchors.toList().mapNotNull { anchor ->
            anchor.region.minWithOrNull(compareBy({ it.page }, { it.y }))?.let { anchor.entryId to (it.page to it.y) }
        }.toMap()
        data class Candidate(val stack: DaoCueStack, val entry: DaoCueStackEntry, val index: Int, val page: Int, val y: Double)
        val candidates = searched.flatMap { stack ->
            lists.getValue(stack.id.value).withIndex().mapNotNull { (index, entry) ->
                if (entry.isMarker || entry.cueId == null || entry.id.value in heads) return@mapNotNull null
                placeByEntry[entry.id.value]?.let { (page, y) -> Candidate(stack, entry, index, page, y) }
            }
        }.sortedWith(compareBy({ it.page }, { it.y }, { rank[it.stack.id.value] }, { it.index }))

        val changed = LinkedHashMap<Int, DaoCueStack>()
        val byId = bookmarks.associateBy { it.id.value }
        val ordered = BookmarkSections.ordered(bookmarks.map { it.mark() }).map { byId.getValue(it.id) }
        val outcomes = ordered.map { bookmark ->
            val first = candidates.firstOrNull { it.page > bookmark.page || (it.page == bookmark.page && it.y >= bookmark.y) }
                ?: return@map NoCueAfter(bookmark.id.value, bookmark.title, named?.name)
            val entries = entriesOf(first.stack)
            val at = entries.indexOfFirst { it.id == first.entry.id }
            val existing = entries.take(at).takeLastWhile { it.isMarker }.firstOrNull { sameName(it.label.orEmpty(), bookmark.title) }
            if (existing != null) {
                return@map Placed(bookmark.id.value, bookmark.title, first.stack.id.value, first.stack.name, existing.id.value, first.entry.id.value, added = false)
            }
            val marker = DaoCueStackEntry.new {
                this.stack = first.stack
                kind = CueStackEntryKind.MARKER.name
                label = bookmark.title.take(255)
                ordinal = 0.0
            }
            writeEntryOrder(entries.take(at) + marker + entries.drop(at), fresh = listOf(marker))
            changed[first.stack.id.value] = first.stack
            Placed(bookmark.id.value, bookmark.title, first.stack.id.value, first.stack.name, marker.id.value, first.entry.id.value, added = true)
        }
        return Result(outcomes, changed.values.fold(emptyMap()) { acc, stack -> acc + stackEntryPositions(stack) })
    }

    private fun DaoPromptBookBookmark.mark() = BookmarkSections.Mark(id.value, PromptBookBookmarkKind.valueOf(kind), page, y)

    /** The show-history label for [outcomes], or null when nothing was added. */
    fun label(outcomes: List<Outcome>): String? {
        val added = outcomes.filterIsInstance<Placed>().filter { it.added }
        return when (added.size) {
            0 -> null
            1 -> "Stack marker “${added.single().title}” added"
            else -> "Stack markers added (${added.size})"
        }
    }
}
