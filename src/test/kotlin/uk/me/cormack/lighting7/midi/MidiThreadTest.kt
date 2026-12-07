package uk.me.cormack.lighting7.midi

import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A device's transmission loop runs and is timed on its own thread, which [KtMidiController.close] releases. */
class MidiThreadTest {

    private val handle = MidiDeviceHandle(
        displayKey = "test-dev",
        displayName = "Test Device",
        inputPort = null,
        outputPort = MidiDevicePort("out-0", "Test Out", "Test", PortDirection.OUTPUT),
    )

    @OptIn(DelicateCoroutinesApi::class)
    private fun controller(target: MidiSendTarget, intervalMs: Long) = KtMidiController(
        handle = handle,
        sendTarget = target,
        inputSource = null,
        transmitIntervalMs = intervalMs,
        parentScope = GlobalScope,
    )

    @Test
    fun `the transmission loop sends from the device's own timed thread`() {
        val sentOn = CompletableFuture<String>()
        val controller = controller(object : MidiSendTarget {
            override fun send(bytes: ByteArray) { sentOn.complete(Thread.currentThread().name.substringBefore(" @")) }
        }, intervalMs = 10)
        try {
            assertTrue(controller.threadContext.executor is ScheduledExecutorService)
            controller.sendFeedback(MidiFeedbackMessage.ControlChangeFeedback(0, 7, 64u))
            assertEquals("MidiThread-test-dev", sentOn.get(5, TimeUnit.SECONDS))
        } finally {
            controller.close()
        }
    }

    @Test
    fun `close releases the thread even with a tick far in the future`() {
        val controller = controller(RecordingSendTarget(), intervalMs = 3_600_000L)
        // Two hops through the thread: the loop starts on the first, its ticker on the second.
        repeat(2) { runBlocking { withContext(controller.threadContext) {} } }
        controller.close()
        val executor = controller.threadContext.executor as ExecutorService
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "the MIDI thread outlived close()")
    }
}
