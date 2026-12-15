package uk.me.cormack.lighting7.midi

import org.junit.Test
import uk.me.cormack.lighting7.perf.DeskMetrics
import kotlin.test.assertEquals

class InputQueueMeterTest {
    private val event = MidiInputEvent.NoteOn(0, 1, 127u)

    @Test
    fun `each event's wait is recorded, and a gap in its numbers counts as drops`() {
        val metrics = DeskMetrics()
        var now = 0L
        val meter = InputQueueMeter(metrics) { now }

        now = 5_000_000
        meter.taken(ReceivedMidi(event, seq = 40, receivedAtNanos = 1_000_000))
        assertEquals(0, metrics.midiDropped.get(), "the first event only sets the baseline")
        meter.taken(ReceivedMidi(event, seq = 41, receivedAtNanos = 2_000_000))
        meter.taken(ReceivedMidi(event, seq = 45, receivedAtNanos = 3_000_000))

        assertEquals(3, metrics.midiDropped.get(), "42, 43 and 44 never arrived")
        assertEquals(3, metrics.midiQueueWait.count)
        assertEquals(4_000_000, metrics.midiQueueWait.maxNanos)
    }
}
