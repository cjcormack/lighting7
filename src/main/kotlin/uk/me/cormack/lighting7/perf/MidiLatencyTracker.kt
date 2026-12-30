package uk.me.cormack.lighting7.perf

import kotlinx.serialization.Serializable

/**
 * Named stages of the MIDI surface hot path. [wireName] is the camelCase JSON key used in
 * `GET /api/rest/perf/midi-latency` responses; the alphabetic sort there is by [wireName].
 */
enum class MidiLatencyStage(val wireName: String) {
    /** Queueing a light's change for the device. */
    EGRESS_LED("egressLed"),

    /** A light's change, from queued to written to the device. */
    EGRESS_LED_SENT("egressLedSent"),

    /** Queueing a motor's or a ring's change for the device. */
    EGRESS_MOTOR("egressMotor"),

    /** A motor's or a ring's change, from queued to written to the device. */
    EGRESS_MOTOR_SENT("egressMotorSent"),

    /** A press that reached a binding, from its collector taking it to the press handled. Releases are not timed. */
    INGRESS_BUTTON("ingressButton"),

    /** Of a press that made a GO: until its first cue was on stage, its rows and its crossfade in place. */
    INGRESS_BUTTON_TO_CUE("ingressButtonToCue"),

    /**
     * Of a press that made a GO: from its first cue on stage until the follow-on queue has published its
     * run state and handed its scenery on. The playhead, when a GO moves it, is told later and not timed.
     */
    INGRESS_BUTTON_AFTER_CUE("ingressButtonAfterCue"),

    INGRESS_CONTINUOUS("ingressContinuous"),
}

/**
 * Per-process registry of [LatencyHistogram] buckets covering the MIDI surface hot path.
 * There's no per-session boundary to reset on — MIDI traffic is continuous — so the buckets
 * accumulate until [reset] is called explicitly (operator-driven via
 * `POST /api/rest/perf/midi-latency/reset`).
 *
 * Buckets are pre-allocated at construction so the hot path is one array access + one
 * `LatencyHistogram.record` (a single AtomicLong increment chain). [measure] is inline so the
 * caller's lambda doesn't allocate.
 */
class MidiLatencyTracker {
    @PublishedApi
    internal val histograms: Array<LatencyHistogram> =
        Array(MidiLatencyStage.entries.size) { LatencyHistogram() }

    fun bucket(stage: MidiLatencyStage): LatencyHistogram = histograms[stage.ordinal]

    /** Wrap [block] and record its wall-clock duration into [stage]. Records on exception too. */
    inline fun <T> measure(stage: MidiLatencyStage, block: () -> T): T {
        val h = histograms[stage.ordinal]
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            h.record(System.nanoTime() - start)
        }
    }

    fun record(stage: MidiLatencyStage, nanos: Long) {
        histograms[stage.ordinal].record(nanos)
    }

    fun reset() {
        for (h in histograms) h.reset()
    }

    fun snapshot(): MidiLatencySnapshot = MidiLatencySnapshot(
        buckets = MidiLatencyStage.entries
            .sortedBy { it.wireName }
            .associate { it.wireName to histograms[it.ordinal].snapshot() },
    )
}

@Serializable
data class MidiLatencySnapshot(
    val buckets: Map<String, LatencyHistogramSnapshot>,
)
