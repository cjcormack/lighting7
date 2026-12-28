package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import uk.me.cormack.lighting7.perf.MidiLatencyStage
import uk.me.cormack.lighting7.perf.MidiLatencyTracker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A light's and a motor's change is timed from queued to written to the device, once per change sent. */
class MidiFeedbackSentTimingTest {
    @OptIn(DelicateCoroutinesApi::class)
    private fun controller(target: MidiSendTarget, tracker: MidiLatencyTracker) = KtMidiController(
        handle = MidiDeviceHandle(
            displayKey = "test-dev",
            displayName = "Test Device",
            inputPort = null,
            outputPort = MidiDevicePort("out-0", "Test Out", "Test", PortDirection.OUTPUT),
        ),
        sendTarget = target,
        inputSource = null,
        transmitIntervalMs = 3_600_000L,
        parentScope = GlobalScope,
        latencyTracker = tracker,
    )

    @Test
    fun `a light and a motor are each timed once from their oldest queued change to the send`() {
        val tracker = MidiLatencyTracker()
        val controller = controller(RecordingSendTarget(), tracker)
        try {
            controller.sendFeedback(MidiFeedbackMessage.NoteOnFeedback(0, 16, 127u))
            repeat(10) { controller.sendFeedback(MidiFeedbackMessage.ControlChangeFeedback(0, 1, it.toUByte())) }
            Thread.sleep(20)
            controller.flushForTest()
            val led = tracker.bucket(MidiLatencyStage.EGRESS_LED_SENT)
            val motor = tracker.bucket(MidiLatencyStage.EGRESS_MOTOR_SENT)
            assertEquals(1, led.count)
            assertEquals(1, motor.count)
            assertTrue(motor.maxNanos >= 20_000_000L, "timed from the first of the conflated changes: ${motor.maxNanos}")
        } finally {
            controller.close()
        }
    }

    @Test
    fun `a change the device already shows is not sent, so not timed, and a drain with nothing waiting times nothing`() {
        val tracker = MidiLatencyTracker()
        val controller = controller(RecordingSendTarget(), tracker)
        try {
            controller.sendFeedback(MidiFeedbackMessage.NoteOnFeedback(0, 16, 127u))
            controller.flushForTest()
            controller.sendFeedback(MidiFeedbackMessage.NoteOnFeedback(0, 16, 127u))
            controller.flushForTest()
            controller.flushForTest()
            assertEquals(1, tracker.bucket(MidiLatencyStage.EGRESS_LED_SENT).count)
        } finally {
            controller.close()
        }
    }
}
