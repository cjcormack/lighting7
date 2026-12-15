package uk.me.cormack.lighting7.midi

import uk.me.cormack.lighting7.perf.DeskMetrics

/**
 * One device collector's view of its input queue: how long each event waited for the collector
 * (`midi.queue_wait`), and how many the device's full buffer dropped (`midi.dropped`), read off the
 * gaps in [ReceivedMidi.seq]. The first event only sets the baseline: what a device sent while nothing
 * collected was never buffered, so it was not dropped. Used from one collector coroutine at a time.
 */
internal class InputQueueMeter(private val metrics: DeskMetrics, private val clock: () -> Long = System::nanoTime) {
    private var lastSeq = -1L

    fun taken(input: ReceivedMidi) {
        metrics.midiQueueWait.record(clock() - input.receivedAtNanos)
        if (lastSeq >= 0 && input.seq > lastSeq + 1) metrics.midiDropped.addAndGet(input.seq - lastSeq - 1)
        lastSeq = input.seq
    }
}
