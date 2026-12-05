package uk.me.cormack.lighting7.fx

import org.junit.Test
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [ProgrammerWriter.assertOwner], Check's one publish per change (phone-views plan §3): an owner's slots
 * made exactly a new set, what moved published together, and an unchanged slot left where it is.
 */
class ProgrammerAssertOwnerTest : RouteIntegrationTest() {
    private val store get() = state.show.programmerStore

    private fun writer(publishes: IntArray) =
        ProgrammerWriter(state.show.fixtures, store, state.show.fxEngine.cascade) { publishes[0]++ }

    private fun dimmer(key: String, value: Int) = ProgrammerWriter.AttributeWrite(
        state.show.fixtures.untypedGroupableFixture(key), "dimmer", CueAssignmentResolver.AttributeValue.Slider(value.toUByte()),
    )

    @Test
    fun `a new set replaces the old in one publish`() {
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-b", 20)
        val publishes = intArrayOf(0)
        val writer = writer(publishes)

        writer.assertOwner(ProgrammerOwner.CHECK, listOf(dimmer("hex-a", 255), dimmer("hex-b", 0)), touched = false)
        assertEquals(1, publishes[0])

        writer.assertOwner(ProgrammerOwner.CHECK, listOf(dimmer("hex-b", 255)), touched = false)
        assertEquals(2, publishes[0], "the put on B and the clear on A are one publish")
        assertNull(store.valueFor(ProgrammerOwner.CHECK, "hex-a", "dimmer"))
        assertEquals(false, store.get("hex-b", "dimmer")?.touched)

        writer.assertOwner(ProgrammerOwner.CHECK, listOf(dimmer("hex-b", 255)), touched = false)
        assertEquals(2, publishes[0], "nothing moved, nothing published")
    }

    @Test
    fun `a slot already holding its value stays under a later write`() {
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        val writer = writer(intArrayOf(0))
        writer.assertOwner(ProgrammerOwner.CHECK, listOf(dimmer("hex-a", 0)), touched = false)
        state.show.fxEngine.programmer.writeAttributes(ProgrammerOwner.WEB, listOf(dimmer("hex-a", 90)))

        writer.assertOwner(ProgrammerOwner.CHECK, listOf(dimmer("hex-a", 0)), touched = false)
        assertEquals(ProgrammerOwner.WEB, store.get("hex-a", "dimmer")?.owner)
    }

    @Test
    fun `a slot already holding its value goes back over a later sideband slot of an owner it is over`() {
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        val writer = writer(intArrayOf(0))
        writer.assertOwner(ProgrammerOwner.CHECK, listOf(dimmer("hex-a", 0)), touched = false)
        store.putChannel(ProgrammerOwner.UNPARK, 0, 1, 90u, touched = false)
        val before = store.get("hex-a", "dimmer")!!.seq

        writer.assertOwner(ProgrammerOwner.CHECK, listOf(dimmer("hex-a", 0)), touched = false, over = setOf(ProgrammerOwner.UNPARK))
        assertTrue(store.get("hex-a", "dimmer")!!.seq > store.getChannelSlot(0, 1)!!.seq)
        assertTrue(store.get("hex-a", "dimmer")!!.seq > before)
    }
}
