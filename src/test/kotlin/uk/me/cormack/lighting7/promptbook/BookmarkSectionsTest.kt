package uk.me.cormack.lighting7.promptbook

import uk.me.cormack.lighting7.models.PromptBookBookmarkKind.ACT
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind.NUMBER
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind.OTHER
import uk.me.cormack.lighting7.models.PromptBookBookmarkKind.SCENE
import uk.me.cormack.lighting7.promptbook.BookmarkSections.Mark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookmarkSectionsTest {

    private val act1 = Mark(1, ACT, 0, 0.1)
    private val scene1 = Mark(2, SCENE, 0, 0.1)
    private val number = Mark(3, NUMBER, 1, 0.5)
    private val scene2 = Mark(4, SCENE, 2, 0.2)
    private val other = Mark(5, OTHER, 2, 0.6)
    private val act2 = Mark(6, ACT, 4, 0.0)
    private val all = listOf(act2, other, scene2, number, scene1, act1)

    private fun under(page: Int, y: Double) = BookmarkSections.under(all, page, y).map { it.id }

    @Test
    fun `a place is under the act, then its other sections in script order`() {
        assertEquals(emptyList(), under(0, 0.05), "before the first bookmark")
        assertEquals(listOf(1, 2), under(0, 0.1), "a bookmark's own place is inside it")
        assertEquals(listOf(1, 2, 3), under(1, 0.9))
        assertEquals(listOf(1, 3, 4), under(2, 0.3), "a number runs on into the next scene")
        assertEquals(listOf(1, 3, 4, 5), under(3, 0.0))
        assertEquals(listOf(6), under(4, 0.0), "an act closes every section")
    }

    @Test
    fun `an act and a scene at one place order the act first`() {
        val scene = Mark(1, SCENE, 0, 0.0)
        val act = Mark(2, ACT, 0, 0.0)
        assertEquals(listOf(2, 1), BookmarkSections.ordered(listOf(scene, act)).map { it.id })
        assertEquals(listOf(2, 1), BookmarkSections.under(listOf(scene, act), 0, 0.0).map { it.id })
    }

    @Test
    fun `a run ends at the next bookmark of its kind or an act`() {
        val ends = BookmarkSections.ends(all)
        assertEquals(4 to 0.0, ends[1])
        assertEquals(2 to 0.2, ends[2])
        assertEquals(4 to 0.0, ends[3], "a scene does not end a number")
        assertEquals(null, ends[6], "the last act runs to the script's end")
        assertTrue(BookmarkSections.inside(scene1, ends[2], 0, 0.1))
        assertTrue(BookmarkSections.inside(scene1, ends[2], 2, 0.19))
        assertFalse(BookmarkSections.inside(scene1, ends[2], 2, 0.2), "the next scene's own place is the next scene's")
    }
}
