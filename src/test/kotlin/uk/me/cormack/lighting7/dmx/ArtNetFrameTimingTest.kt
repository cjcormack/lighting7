package uk.me.cormack.lighting7.dmx

import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.perf.LatencyHistogram
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A slow part of a frame shows in its own histogram (`DeskMetrics.artNetFrame`), so a late frame on
 * a desk can be put down to the send, the listeners or neither.
 */
class ArtNetFrameTimingTest {
    private class SlowTransport : ArtNetTransport {
        @Volatile
        var delayMs = 0L

        override fun start() {}
        override fun stop() {}

        override fun broadcastDmx(subnet: Int, universe: Int, dmxData: ByteArray) {
            if (delayMs > 0) Thread.sleep(delayMs)
        }

        override fun unicastDmx(address: String, subnet: Int, universe: Int, dmxData: ByteArray) =
            broadcastDmx(subnet, universe, dmxData)
    }

    private fun awaitMax(histogram: LatencyHistogram, atLeastMs: Long, what: String) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (histogram.maxNanos < atLeastMs * 1_000_000 && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue(histogram.maxNanos >= atLeastMs * 1_000_000, "$what: longest ${histogram.maxNanos / 1e6} ms")
    }

    @Test
    fun `a slow listener is timed as notify and a slow send as send`() {
        val metrics = DeskMetrics()
        val transport = SlowTransport()
        val controller = ArtNetController(Universe(0, 0), transport = transport, metrics = metrics)
        try {
            controller.registerListener(object : ChannelChangeListener {
                override fun channelsChanged(changes: Map<Int, UByte>) = Thread.sleep(60)
            })
            // A new value on every frame, so most frames carry the listener's 60 ms. Medians rather
            // than maxima, so one GC pause in a send or a compose doesn't fail the test.
            val parts = metrics.artNetFrame
            var n = 0
            val deadline = System.nanoTime() + 5_000_000_000L
            while (parts.notify.count < 10 && System.nanoTime() < deadline) {
                controller.setValue(1, (n++ % 255 + 1).toUByte())
                Thread.sleep(10)
            }
            assertTrue(parts.notify.percentileNanos(50.0) >= 50_000_000, "notify: median ${parts.notify.percentileNanos(50.0) / 1e6} ms")
            assertTrue(parts.send.percentileNanos(50.0) < 50_000_000, "the listener's time is not the send's")
            assertTrue(parts.compose.percentileNanos(50.0) < 50_000_000, "the listener's time is not compose's")

            transport.delayMs = 60
            awaitMax(metrics.artNetFrame.send, 50, "send")

            assertTrue(metrics.artNetFrame.compose.count > 0, "compose is timed on every frame")
        } finally {
            controller.close()
        }
    }
}
