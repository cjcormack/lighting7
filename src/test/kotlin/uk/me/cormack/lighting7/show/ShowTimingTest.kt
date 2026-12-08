package uk.me.cormack.lighting7.show

import org.junit.Test
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind.ACT
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind.SCENE
import uk.me.cormack.lighting7.models.PromptBookRectDto
import uk.me.cormack.lighting7.show.ShowTiming.BookmarkIn
import uk.me.cormack.lighting7.show.ShowTiming.Class
import uk.me.cormack.lighting7.show.ShowTiming.EntryIn
import uk.me.cormack.lighting7.show.ShowTiming.Place
import uk.me.cormack.lighting7.show.ShowTiming.StackIn
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The timing map: house cues, acts and scenes by place, and Down. */
class ShowTimingTest {

    private var nextId = 1
    private fun bookmark(kind: PromptBookBookmarkKind, title: String, page: Int, y: Double) =
        BookmarkIn(nextId++, UUID.randomUUID(), kind, title, null, page, y)

    private val act1 = bookmark(ACT, "Act 1", 1, 0.05)
    private val scene1 = bookmark(SCENE, "Scene 1", 1, 0.2)
    private val scene2 = bookmark(SCENE, "Scene 2", 2, 0.0)
    private val act2 = bookmark(ACT, "Act 2", 5, 0.0)
    private val scene3 = bookmark(SCENE, "Scene 3", 6, 0.0)
    private val book = listOf(scene3, act1, scene2, act2, scene1)

    private fun entries(vararg ids: Int) = ids.map { EntryIn(it, "$it") }

    /** Chris's shape: two stacks, each opening with house cues, the first act with two scenes. */
    private val stacks = listOf(
        StackIn(1, "Act 1", entries(10, 11, 12, 13, 14, 15)),
        StackIn(2, "Act 2", entries(20, 21, 22, 23, 24)),
    )
    private val places = mapOf(
        12 to Place(1, 0.1), // Act 1, before its first scene
        13 to Place(1, 0.3), // Scene 1
        14 to Place(2, 0.5), // Scene 2; 15 is unanchored
        22 to Place(5, 0.2), // Act 2
        23 to Place(6, 0.4), // Scene 3; 24, house lights to full, is unanchored
    )

    private fun ShowTiming.TimingMap.cls(stackId: Int, entryId: Int) = entry(stackId, entryId)!!.cls
    private fun ShowTiming.TimingMap.act(stackId: Int, entryId: Int) = (cls(stackId, entryId) as Class.Act).act.title
    private fun ShowTiming.TimingMap.scene(stackId: Int, entryId: Int) = (cls(stackId, entryId) as Class.Act).scene?.title

    @Test
    fun `house cues open each stack, entries fall in the act and scene holding their place, and Down is the last act stack's last entry`() {
        val map = ShowTiming.compute(ShowTiming.Input(stacks, places, book))

        assertEquals(Class.House, map.cls(1, 10))
        assertEquals(Class.House, map.cls(1, 11))
        assertEquals("Act 1", map.act(1, 12))
        assertNull(map.scene(1, 12), "an act's entries before its first scene are in no scene")
        assertEquals("Scene 1", map.scene(1, 13))
        assertEquals("Scene 2", map.scene(1, 14))
        assertEquals("Act 1", map.act(1, 15), "an unanchored entry takes the place of the entry before it")
        assertEquals("Scene 2", map.scene(1, 15))
        assertEquals(Class.House, map.cls(2, 20))
        assertEquals(Class.House, map.cls(2, 21))
        assertEquals("Act 2", map.act(2, 22))
        assertEquals("Scene 3", map.scene(2, 23))
        assertEquals("Scene 3", map.scene(2, 24))
        assertEquals(2 to 24, map.down!!.let { it.stackId to it.entryId })
        assertEquals(listOf(12, 22), map.actStarts.map { it.entryId })
        assertEquals("Act 1", map.actAfter(null)!!.act.title)
        assertEquals("Act 2", map.actAfter(map.actStarts[0].act)!!.act.title)
        assertNull(map.actAfter(map.actStarts[1].act))
    }

    @Test
    fun `an entry anchored before the first act is a house cue`() {
        val map = ShowTiming.compute(ShowTiming.Input(stacks, places + (10 to Place(0, 0.5)), book))
        assertEquals(Class.House, map.cls(1, 10))
    }

    @Test
    fun `an interval cue placed just above the next act, before its stack's first entry in that act, is a house cue`() {
        val map = ShowTiming.compute(ShowTiming.Input(stacks, places + (20 to Place(4, 0.9)), book))
        assertEquals(Class.House, map.cls(2, 20), "placed in Act 1, which the Act 1 stack already holds")
        assertEquals(Class.House, map.cls(2, 21), "unanchored after a house cue")
        assertEquals("Act 2", map.act(2, 22))
        assertEquals(listOf(12, 22), map.actStarts.map { it.entryId })
    }

    @Test
    fun `a stack that carries on an earlier stack's act keeps its entries in that act`() {
        val split = listOf(
            StackIn(1, "Act 1a", entries(10, 11, 12, 13)),
            StackIn(2, "Act 1b", entries(14, 15)),
        )
        val map = ShowTiming.compute(ShowTiming.Input(split, places, book))
        assertEquals("Act 1", map.act(2, 14), "no entry of its own act follows, so it is no house cue")
        assertEquals("Scene 2", map.scene(2, 15))
        assertEquals(listOf(12), map.actStarts.map { it.entryId })
    }

    private fun midAct(vararg markers: String) = listOf(
        StackIn(1, "Act 1a", entries(10, 11, 12, 13)),
        StackIn(2, "Act 1b and Act 2", entries(14, 15, 22, 23), markers.toList()),
    )

    @Test
    fun `a stack that opens mid-act and goes on into the next act times its opening run as house cues`() {
        val map = ShowTiming.compute(ShowTiming.Input(midAct(), places, book))
        assertEquals(Class.House, map.cls(2, 14))
        assertEquals(Class.House, map.cls(2, 15))
        assertEquals("Act 2", map.act(2, 22))
    }

    @Test
    fun `a marker at the top of the stack naming the held act's scene keeps its opening run in that act`() {
        val map = ShowTiming.compute(ShowTiming.Input(midAct("  scene  2 "), places, book))
        assertEquals("Act 1", map.act(2, 14))
        assertEquals("Scene 2", map.scene(2, 14))
        assertEquals("Scene 2", map.scene(2, 15))
        assertEquals("Act 2", map.act(2, 22))
        assertEquals(listOf(12, 22), map.actStarts.map { it.entryId })
    }

    @Test
    fun `a marker at the top of the stack naming only the new act leaves its opening run as house cues`() {
        val map = ShowTiming.compute(ShowTiming.Input(midAct("Act 2"), places, book))
        assertEquals(Class.House, map.cls(2, 14))
        assertEquals("Act 2", map.act(2, 22))
    }

    @Test
    fun `a follower's anchor is inactive, so it takes the class of the entry before it`() {
        val rect = { page: Int, y: Double -> listOf(PromptBookRectDto(page, 0.1, y, 0.5, 0.02), PromptBookRectDto(page + 1, 0.1, 0.0, 0.5, 0.02)) }
        val placed = ShowTiming.placed(
            anchors = listOf(13 to rect(1, 0.3), 14 to rect(5, 0.5), 12 to rect(1, 0.1)),
            followers = setOf(14),
            cueEntries = setOf(12, 13, 14),
        )
        assertEquals(listOf(12 to Place(1, 0.1), 13 to Place(1, 0.3)), placed, "earliest rect, script order, follower out")

        val map = ShowTiming.compute(ShowTiming.Input(stacks.take(1), placed.toMap(), book))
        assertEquals("Act 1", map.act(1, 14), "its own anchor sits in Act 2, but a follower's anchor counts for nothing")
        assertEquals("Scene 1", map.scene(1, 14))
    }

    @Test
    fun `with no act bookmarks each stack is an act named after it, with no house cues`() {
        val map = ShowTiming.compute(ShowTiming.Input(stacks, emptyMap(), emptyList()))
        assertEquals("Act 1", map.act(1, 10))
        assertEquals("Act 2", map.act(2, 20))
        assertNull(map.entry(2, 20)!!.cls.let { (it as Class.Act).act.bookmarkUuid })
        assertEquals(2 to 24, map.down!!.let { it.stackId to it.entryId })
        assertEquals(listOf(10, 20), map.actStarts.map { it.entryId })
    }

    @Test
    fun `a stack of house cues alone holds no act, so Down stays in the last stack that does`() {
        val curtainCall = StackIn(3, "Exit music", entries(30, 31))
        val map = ShowTiming.compute(ShowTiming.Input(stacks + curtainCall, places, book))
        assertEquals(Class.House, map.cls(3, 30))
        assertEquals(Class.House, map.cls(3, 31))
        assertEquals(2 to 24, map.down!!.let { it.stackId to it.entryId })
    }

    @Test
    fun `Down's entry is never an act's start, so a one-cue final stack with no book starts no act`() {
        val bows = StackIn(3, "Bows", entries(30))
        val map = ShowTiming.compute(ShowTiming.Input(stacks + bows, emptyMap(), emptyList()))
        assertEquals(3 to 30, map.down!!.let { it.stackId to it.entryId })
        assertEquals(listOf(10, 20), map.actStarts.map { it.entryId })
        assertNull(map.actAfter(map.actStarts.last().act), "the last act has no act after it")
    }

    @Test
    fun `a show of house cues alone has no Down`() {
        val map = ShowTiming.compute(ShowTiming.Input(stacks, emptyMap(), book))
        assertEquals(Class.House, map.cls(2, 24))
        assertNull(map.down)
        assertNull(map.actAfter(null))
    }
}
