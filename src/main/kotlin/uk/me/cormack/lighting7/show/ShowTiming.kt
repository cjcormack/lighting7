package uk.me.cormack.lighting7.show

import org.jetbrains.exposed.v1.core.eq
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoPromptBook
import uk.me.cormack.lighting7.models.DaoPromptBooks
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind
import uk.me.cormack.lighting7.models.PromptBookRectDto
import uk.me.cormack.lighting7.models.entriesOf
import uk.me.cormack.lighting7.models.followHeads
import uk.me.cormack.lighting7.promptbook.BookmarkSections
import uk.me.cormack.lighting7.routes.orderedStacks
import java.util.UUID

/**
 * The show's timing map (show-time plan §3, D3–D8): which act, and which scene inside it, each cue
 * entry of the running order belongs to, which entries are house cues, and which entry is Down. One
 * rule, computed here and nowhere else (P2): the recorder reads it on each GO, `GET show-time` sends
 * its act boundaries, and `get_prompt_book`'s cues inside a bookmark come from [placed] and [inside].
 *
 * [compute] is pure; [read] gathers its input from the database.
 */
object ShowTiming {

    /** Where a cue entry sits in the script: its anchor's earliest rect. */
    data class Place(val page: Int, val y: Double)

    /** A cue entry as the map reads it, in its stack's playback order. Markers are left out. */
    data class EntryIn(val id: Int, val cueNumber: String?)

    /**
     * A running-order stack, in show order, with its cue entries and the names of the markers above its
     * first cue entry ([topMarkers]).
     */
    data class StackIn(val id: Int, val name: String, val entries: List<EntryIn>, val topMarkers: List<String> = emptyList())

    data class BookmarkIn(
        val id: Int,
        val uuid: UUID,
        val kind: PromptBookBookmarkKind,
        val title: String,
        val label: String?,
        val page: Int,
        val y: Double,
    )

    data class Input(
        val stacks: List<StackIn>,
        /** Each cue entry's place, followers left out: a follower's anchor is inactive. */
        val places: Map<Int, Place>,
        val bookmarks: List<BookmarkIn>,
    )

    /**
     * An act or a scene: a bookmark, or a running-order stack standing in for an act when the book
     * has no acts (D8). [key] identifies it across rebuilds.
     */
    data class Section(
        val key: String,
        val bookmarkUuid: UUID?,
        val title: String,
        val label: String?,
    )

    sealed interface Class {
        data object House : Class
        data class Act(val act: Section, val scene: Section?) : Class
    }

    data class EntryTiming(val stackId: Int, val entryId: Int, val cueNumber: String?, val cls: Class)

    /** The first entry of an act in the running order: where *Start act now* lands. */
    data class ActStart(val act: Section, val stackId: Int, val entryId: Int)

    class TimingMap internal constructor(
        /** Every cue entry of the running order, in show order. */
        val entries: List<EntryTiming>,
        /** The acts that hold an entry, in show order of their first entry. Down's entry is never an act's start. */
        val actStarts: List<ActStart>,
        /** Down's entry (D6), or null when no stack holds an act entry. */
        val down: EntryTiming?,
    ) {
        private val byEntry = entries.associateBy { it.stackId to it.entryId }

        fun entry(stackId: Int, entryId: Int): EntryTiming? = byEntry[stackId to entryId]

        /** The act after [act] in show order, or the first act when [act] is null. */
        fun actAfter(act: Section?): ActStart? {
            if (act == null) return actStarts.firstOrNull()
            val i = actStarts.indexOfFirst { it.act.key == act.key }
            return if (i < 0) null else actStarts.getOrNull(i + 1)
        }

        companion object {
            val EMPTY = TimingMap(emptyList(), emptyList(), null)
        }
    }

    fun compute(input: Input): TimingMap {
        val acts = input.bookmarks.filter { it.kind == PromptBookBookmarkKind.ACT }
        val entries = if (acts.isEmpty()) byStack(input) else byBook(input)
        val lastActStack = entries.lastOrNull { it.cls is Class.Act }?.stackId
        val down = lastActStack?.let { id -> entries.last { it.stackId == id } }
        val actStarts = entries.filter { it !== down }
            .mapNotNull { e -> (e.cls as? Class.Act)?.let { ActStart(it.act, e.stackId, e.entryId) } }
            .distinctBy { it.act.key }
        return TimingMap(entries, actStarts, down)
    }

    /** D8: each stack is an act named after it, every entry an act entry; scenes still nest by place. */
    private fun byStack(input: Input): List<EntryTiming> {
        val marks = input.bookmarks.map { BookmarkSections.Mark(it.id, it.kind, it.page, it.y) }
        val byId = input.bookmarks.associateBy { it.id }
        return input.stacks.flatMap { stack ->
            val act = Section("stack:${stack.id}", null, stack.name, null)
            var scene: Section? = null
            stack.entries.map { e ->
                input.places[e.id]?.let { p ->
                    scene = BookmarkSections.under(marks, p.page, p.y)
                        .firstOrNull { it.kind == PromptBookBookmarkKind.SCENE }?.let { byId.getValue(it.id).section() }
                }
                EntryTiming(stack.id, e.id, e.cueNumber, Class.Act(act, scene))
            }
        }
    }

    /**
     * D3, D4, D7: an entry is in the act and scene whose sections hold its place. Before the stack's
     * first entry in an act no earlier stack holds, an entry placed in an act an earlier stack holds is a
     * house cue: the interval cue at the top of the next act's stack, placed just above that act. A
     * marker above the stack's first cue that names the act or scene holding the first such entry keeps
     * them in their act: the stack carries on that act.
     */
    private fun byBook(input: Input): List<EntryTiming> {
        val marks = input.bookmarks.map { BookmarkSections.Mark(it.id, it.kind, it.page, it.y) }
        val byId = input.bookmarks.associateBy { it.id }
        val heldActs = mutableSetOf<String>()
        return input.stacks.flatMap { stack ->
            val under = stack.entries.map { e -> input.places[e.id]?.let { p -> BookmarkSections.under(marks, p.page, p.y) }.orEmpty() }
            val placed = under.map { u ->
                val act = u.firstOrNull { it.kind == PromptBookBookmarkKind.ACT }?.let { byId.getValue(it.id).section() }
                val scene = u.firstOrNull { it.kind == PromptBookBookmarkKind.SCENE }?.let { byId.getValue(it.id).section() }
                act?.let { Class.Act(it, scene) }
            }
            val ownStart = placed.indexOfFirst { it != null && it.act.key !in heldActs }
            val firstHeld = placed.indexOfFirst { it != null && it.act.key in heldActs }
            val carriesOn = firstHeld in 0 until ownStart && under[firstHeld].any { mark ->
                stack.topMarkers.any { markerNames(it, byId.getValue(mark.id)) }
            }
            var previous: Class? = null
            val timed = stack.entries.mapIndexed { i, e ->
                val inAct = placed[i]
                // Before the stack's first act entry, an entry is a house cue; after it, one in no act
                // or with no active anchor takes the class of the entry before it.
                val cls = when {
                    inAct != null && !carriesOn && i < ownStart && inAct.act.key in heldActs -> Class.House
                    inAct != null -> inAct
                    previous is Class.Act -> previous
                    else -> Class.House
                }
                previous = cls
                EntryTiming(stack.id, e.id, e.cueNumber, cls)
            }
            timed.mapNotNullTo(heldActs) { (it.cls as? Class.Act)?.act?.key }
            timed
        }
    }

    /**
     * Whether a stack marker named [name] names [bookmark]: its title, or its label and title, ignoring
     * case and spacing, as the Prompt Book's rail matches them. A marker keeps no link to its bookmark.
     */
    private fun markerNames(name: String, bookmark: BookmarkIn): Boolean {
        fun fold(text: String) = text.replace(Regex("\\s+"), " ").trim().lowercase()
        val n = fold(name)
        return n == fold(bookmark.title) || (bookmark.label != null && n == fold("${bookmark.label} ${bookmark.title}"))
    }

    private fun BookmarkIn.section() = Section("bookmark:$uuid", uuid, title, label)

    /**
     * Each anchored cue entry's place, in the book's order: its anchor's earliest rect. A follower's
     * anchor is inactive, so [followers] are left out, as are markers ([cueEntries] lists the rest).
     * Ties keep [anchors]' order.
     */
    fun placed(anchors: List<Pair<Int, List<PromptBookRectDto>>>, followers: Set<Int>, cueEntries: Set<Int>): List<Pair<Int, Place>> =
        anchors.mapNotNull { (entryId, region) ->
            if (entryId in followers || entryId !in cueEntries) return@mapNotNull null
            region.minWithOrNull(compareBy({ it.page }, { it.y }))?.let { entryId to Place(it.page, it.y) }
        }.sortedWith(compareBy({ it.second.page }, { it.second.y }))

    /** The entries of [placed] inside [mark]'s section, which ends at [end]. */
    fun inside(mark: BookmarkSections.Mark, end: Pair<Int, Double>?, placed: List<Pair<Int, Place>>): List<Int> =
        placed.filter { (_, p) -> BookmarkSections.inside(mark, end, p.page, p.y) }.map { it.first }

    /** [project]'s map as the database holds it now. Inside a transaction. */
    fun read(project: DaoProject): TimingMap = compute(input(project))

    /** [project]'s timing input. Inside a transaction. */
    fun input(project: DaoProject): Input {
        val stacks = project.orderedStacks()
        val lists = stacks.map { entriesOf(it) }
        val followers = followHeads(lists).keys
        val book = DaoPromptBook.find { DaoPromptBooks.project eq project.id }.firstOrNull()
        val cueEntries = lists.flatten().filter { !it.isMarker && it.cueId != null }.map { it.id.value }.toSet()
        val places = book?.let { b ->
            placed(b.anchors.map { it.entryId to it.region }, followers, cueEntries).toMap()
        }.orEmpty()
        val bookmarks = book?.bookmarks?.map {
            BookmarkIn(it.id.value, it.uuid, PromptBookBookmarkKind.valueOf(it.kind), it.title, it.label, it.page, it.y)
        }.orEmpty()
        return Input(
            stacks = stacks.zip(lists).map { (stack, entries) ->
                StackIn(
                    stack.id.value,
                    stack.name,
                    entries.filter { !it.isMarker && it.cueId != null }.map { EntryIn(it.id.value, it.cueNumber) },
                    entries.takeWhile { it.isMarker || it.cueId == null }.mapNotNull { e -> e.label?.takeIf { e.isMarker } },
                )
            },
            places = places,
            bookmarks = bookmarks,
        )
    }
}
