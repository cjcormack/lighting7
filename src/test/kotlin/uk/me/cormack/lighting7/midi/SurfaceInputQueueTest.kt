package uk.me.cormack.lighting7.midi

import org.junit.Test
import uk.me.cormack.lighting7.midi.ControlInputIndex.Input
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.testsupport.captureLogs
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What waits for a device's collector, and which of a fader's moves are merged. */
class SurfaceInputQueueTest {
    private val metrics = DeskMetrics()
    private var now = 0L
    private val queue = SurfaceInputQueue("x-touch", metrics) { now }

    private val motor1 = FaderDescriptor("fader-1", "Fader 1", cc = 1, hasMotor = true, motorCc = 1, touchCc = 101)
    private val motor2 = FaderDescriptor("fader-2", "Fader 2", cc = 2, hasMotor = true, motorCc = 2, touchCc = 102)
    private val plain = FaderDescriptor("slider-1", "Slider 1", cc = 3)
    private val encoder = EncoderDescriptor("enc-1", "Encoder 1", cc = 10, ringCc = 10)
    private val button = ButtonDescriptor("btn-1", "Button 1", note = 16)

    private fun move(control: ControlDescriptor, value: Int) = Input.Move(control, value.toUByte())
    private val press = Input.Press(button, ControlPart.MAIN)
    private val release = Input.Release(button, ControlPart.MAIN)

    private fun offer(vararg inputs: Input) = inputs.forEach { queue.offer(it, now) }

    private fun taken(): List<Input> = generateSequence { queue.take() }.map { it.input }.toList()

    @Test
    fun `a touched fader's waiting moves merge into the latest, past other controls' moves`() {
        offer(Input.Touch(motor1, true), Input.Touch(motor2, true))
        taken()
        for (v in 1..20) offer(move(motor1, v), move(encoder, v), move(motor2, 100 - v))
        val left = taken()
        assertEquals(listOf(move(motor1, 20)), left.filter { (it as Input.Move).control == motor1 })
        assertEquals(listOf(move(motor2, 80)), left.filter { (it as Input.Move).control == motor2 })
        assertEquals((1..20).map { move(encoder, it) }, left.filter { (it as Input.Move).control == encoder })
        assertEquals(listOf(move(motor1, 20), move(encoder, 20), move(motor2, 80)), left.takeLast(3), "each where its last move was")
    }

    @Test
    fun `no move merges across a press, a release, a touch or a layer change`() {
        offer(Input.Touch(motor1, true))
        taken()
        for (barrier in listOf(press, release, Input.Touch(motor2, true), Input.Touch(motor2, false), Input.Layer("layer-b"))) {
            offer(move(motor1, 10), move(motor1, 20), barrier, move(motor1, 30), move(motor1, 40))
            assertEquals(listOf(move(motor1, 20), barrier, move(motor1, 40)), taken())
        }
    }

    @Test
    fun `a motor fader with no finger on it, and an encoder, keep every move`() {
        val moves = listOf(5, 60, 120).flatMap { listOf(move(motor1, it), move(encoder, it)) }
        offer(*moves.toTypedArray())
        assertEquals(moves, taken())

        offer(Input.Touch(motor1, true), move(motor1, 1), move(motor1, 2), Input.Touch(motor1, false), move(motor1, 3), move(motor1, 4))
        assertEquals(
            listOf(Input.Touch(motor1, true), move(motor1, 2), Input.Touch(motor1, false), move(motor1, 3), move(motor1, 4)),
            taken(),
        )
    }

    @Test
    fun `a motorless fader merges one way and keeps where it turned back`() {
        offer(move(plain, 10), move(plain, 20), move(plain, 60), move(plain, 90), move(plain, 70), move(plain, 30))
        assertEquals(listOf(10, 90, 30).map { move(plain, it) }, taken(), "a value crossed on the way is still crossed")
    }

    @Test
    fun `a merged move waited since the first of them`() {
        offer(Input.Touch(motor1, true))
        taken()
        now = 1_000_000
        offer(move(motor1, 1))
        now = 5_000_000
        offer(move(motor1, 2))
        now = 9_000_000
        val merged = queue.take()!!
        assertEquals(move(motor1, 2), merged.input)
        assertEquals(1_000_000, merged.receivedAtNanos)
        assertNull(queue.take())
        assertEquals(8_000_000, metrics.midiQueueWait.snapshot().maxNanos)
    }

    @Test
    fun `unmerged, what waits is singly again in the order made, with its own times, and nothing merges across it`() {
        offer(Input.Touch(motor1, true))
        now = 1
        offer(move(motor1, 10))
        now = 2
        offer(move(motor1, 20), press, move(plain, 40), move(plain, 60), move(plain, 70))
        queue.unmerge()
        now = 3
        offer(move(motor1, 30), move(motor1, 40), move(plain, 80), move(plain, 90))
        val left = generateSequence { queue.take() }.map { it.input to it.receivedAtNanos }.toList()
        assertEquals(
            listOf(
                Input.Touch(motor1, true) to 0L, move(motor1, 10) to 1L, move(motor1, 20) to 2L, press to 2L,
                move(plain, 40) to 2L, move(plain, 60) to 2L, move(plain, 70) to 2L,
                move(motor1, 30) to 3L, move(motor1, 40) to 3L, move(plain, 80) to 3L, move(plain, 90) to 3L,
            ),
            left,
        )
        offer(Input.Touch(motor1, true), move(motor1, 50), move(motor1, 60))
        assertEquals(listOf(Input.Touch(motor1, true), move(motor1, 60)), taken(), "a touch since then merges again")
    }

    @Test
    fun `past the usual 256 nothing is lost, and each input over is counted and the episode logged once`() {
        val moves = List(400) { move(encoder, it % 128) }
        val (left, logged) = captureLogs(SurfaceInputQueue::class.java.name) {
            offer(press, *moves.toTypedArray(), release)
            taken()
        }
        assertEquals(listOf<Input>(press) + moves + release, left)
        assertEquals(402L - SurfaceInputQueue.BACKLOG, metrics.midiBacklog.get())
        assertEquals(2, logged.size, logged.toString())
        assertTrue("402" in logged.last(), logged.last())
    }
}
