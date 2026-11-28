package uk.me.cormack.lighting7.promptbook

import uk.me.cormack.lighting7.models.PromptBookBookmarkKind

/**
 * How a book's bookmarks divide its script: a section runs from its bookmark to the next of its kind
 * or an `ACT`. `ACT` is above `SCENE` and `NUMBER`, and `OTHER` is beside them, so a number may start
 * in one scene and end in the next.
 * `frontend/src/lib/promptBook/bookmarks.ts` is the view's copy.
 */
object BookmarkSections {

    /** A bookmark as the sections read it: where it is and what kind. */
    data class Mark(val id: Int, val kind: PromptBookBookmarkKind, val page: Int, val y: Double)

    /** [marks] in script order; at one place an act first, then id order. */
    fun ordered(marks: Collection<Mark>): List<Mark> =
        marks.sortedWith(compareBy({ it.page }, { it.y }, { it.kind != PromptBookBookmarkKind.ACT }, { it.id }))

    /** Whether a bookmark of [next] ends a section begun by one of [kind]. */
    fun closes(next: PromptBookBookmarkKind, kind: PromptBookBookmarkKind): Boolean =
        next == PromptBookBookmarkKind.ACT || next == kind

    /**
     * The sections open at ([page], [y]): the act, then the others in script order. A bookmark at
     * exactly that place is open there.
     */
    fun under(marks: Collection<Mark>, page: Int, y: Double): List<Mark> {
        val open = LinkedHashMap<PromptBookBookmarkKind, Mark>()
        for (mark in ordered(marks)) {
            if (mark.page > page || (mark.page == page && mark.y > y)) break
            if (mark.kind == PromptBookBookmarkKind.ACT) open.clear()
            open.remove(mark.kind)
            open[mark.kind] = mark
        }
        val act = open.remove(PromptBookBookmarkKind.ACT)
        return listOfNotNull(act) + open.values
    }

    /** Each bookmark's run's end: the place of the next bookmark that closes it, or null for the script's end. */
    fun ends(marks: Collection<Mark>): Map<Int, Pair<Int, Double>?> {
        val sorted = ordered(marks)
        return sorted.withIndex().associate { (i, mark) ->
            mark.id to sorted.drop(i + 1).firstOrNull { closes(it.kind, mark.kind) }?.let { it.page to it.y }
        }
    }

    /** Whether ([page], [y]) falls in [mark]'s run, which ends at [end]. */
    fun inside(mark: Mark, end: Pair<Int, Double>?, page: Int, y: Double): Boolean {
        val afterStart = page > mark.page || (page == mark.page && y >= mark.y)
        val beforeEnd = end == null || page < end.first || (page == end.first && y < end.second)
        return afterStart && beforeEnd
    }
}
