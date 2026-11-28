package uk.me.cormack.lighting7.dmx

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A [ChannelChange] with a fine channel fades coarse and fine as one 16-bit value. */
class SixteenBitFadeTest {

    private fun ChannelChange.payload() = ChannelUpdatePayload(this)

    private fun ArtNetController.sixteen(): Int = (currentValues[1]?.toInt() ?: 0) * 256 + (currentValues[2]?.toInt() ?: 0)

    @Test
    fun `each step splits one interpolated value, so the pair never steps back`() {
        val controller = ArtNetController(Universe(0, 0), initialValues = mapOf(1 to 100u, 2 to 200u), transport = SilentArtNetTransport)
        try {
            runBlocking {
                val change = ChannelChange(102u, 1000, EasingCurve.LINEAR, ChannelChange.Fine(2, 10u))
                val ticker = TickerState(controller, coroutineContext, 1, 100, change.payload(), 0, 0)
                var last = controller.sixteen()
                for (t in 0L..1000L) {
                    ticker.setValue(t)
                    val now = controller.sixteen()
                    assertTrue(now >= last, "at $t ms: $now after $last")
                    last = now
                }
                assertEquals(102 * 256 + 10, last)
            }
        } finally {
            controller.close()
        }
    }

    @Test
    fun `a later write to the fine channel stops the ramp writing it`() {
        val controller = ArtNetController(Universe(0, 0), initialValues = mapOf(1 to 100u, 2 to 0u), transport = SilentArtNetTransport)
        try {
            runBlocking {
                val change = ChannelChange(102u, 1000, EasingCurve.LINEAR, ChannelChange.Fine(2, 0u))
                val ticker = TickerState(controller, coroutineContext, 1, 100, change.payload(), 0, 0)
                ticker.setValue(100)
                controller.writeEpochs.incrementAndGet(2)
                controller.currentValues[2] = 77u
                ticker.setValue(1000)
                assertEquals(listOf(102, 77), listOf(controller.currentValues[1]!!.toInt(), controller.currentValues[2]!!.toInt()))
            }
        } finally {
            controller.close()
        }
    }

    @Test
    fun `a transaction stages the fine as the later of the 16-bit change and a fine write`() {
        val controller = MockDmxController(Universe(0, 0))
        val tx = ControllerTransaction(listOf(controller))
        tx.setValue(Universe(0, 0), 2, 5u)
        tx.setValue(Universe(0, 0), 1, ChannelChange(101u, 500, fine = ChannelChange.Fine(2, 9u)))
        assertEquals(9, tx.getValue(Universe(0, 0), 2).toInt())
        tx.apply()
        assertEquals(listOf(101, 9), listOf(controller.getValue(1).toInt(), controller.getValue(2).toInt()))

        val again = ControllerTransaction(listOf(controller))
        again.setValue(Universe(0, 0), 1, ChannelChange(102u, 500, fine = ChannelChange.Fine(2, 3u)))
        again.setValue(Universe(0, 0), 2, 40u)
        again.apply()
        assertEquals(listOf(102, 40), listOf(controller.getValue(1).toInt(), controller.getValue(2).toInt()))
    }

    @Test
    fun `a plain write replacing a 16-bit change keeps its fine staged`() {
        val controller = MockDmxController(Universe(0, 0))
        val tx = ControllerTransaction(listOf(controller))
        tx.setValue(Universe(0, 0), 1, ChannelChange(101u, 0, fine = ChannelChange.Fine(2, 9u)))
        tx.setValue(Universe(0, 0), 1, 50u)
        assertEquals(9, tx.getValue(Universe(0, 0), 2).toInt())
        tx.apply()
        assertEquals(listOf(50, 9), listOf(controller.getValue(1).toInt(), controller.getValue(2).toInt()))
    }
}
