package uk.me.cormack.lighting7.testsupport

import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import uk.me.cormack.lighting7.testsupport.FadeTiming.assertLike
import uk.me.cormack.lighting7.testsupport.FadeTiming.fade
import uk.me.cormack.lighting7.testsupport.FadeTiming.summarise
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * [FadeTiming] takes out of a fade the time the whole process stood still, and only that: a stall
 * the output alone sees still fails the comparison.
 */
class FadeTimingTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val ms = 1_000_000L

    @Test
    fun `a stall the process saw is taken out of the gap it fell in, and credited the frames it cost`() {
        // Frames every 25 ms, with ten missing after the one at 1000 ms.
        val sentAt = (0..40).map { it * 25 * ms } + (51..120).map { it * 25 * ms }
        val raw = summarise(0, sentAt, emptyList(), monotonic = true)
        assertEquals(111, raw.frames)
        assertEquals(275.0, raw.maxGapMs)
        assertEquals(3000.0, raw.endMs)

        val stalled = summarise(0, sentAt, listOf(1003 * ms..1253 * ms), monotonic = true)
        assertEquals(111, stalled.sent)
        assertEquals(121, stalled.frames)
        assertEquals(25.0, stalled.maxGapMs)
        assertEquals(250.0, stalled.stalledMs)
        // The fade is placed by the wall clock, so a stall before its last gap does not delay full.
        assertEquals(3000.0, stalled.endMs)
    }

    @Test
    fun `only a stall in the last gap delays the end`() {
        val sentAt = (0..116).map { it * 25 * ms } + 3100 * ms
        val late = summarise(0, sentAt, listOf(2903 * ms..3078 * ms), monotonic = true)
        assertEquals(2925.0, late.endMs)
    }

    @Test
    fun `a stall the controller caught up on is credited nothing`() {
        // A 40 ms stall delays the frame due at 1025 ms to 1045, and the next goes on time: none was lost.
        // The ten frames dropped after 2000 ms, with no stall, are the output's own.
        val sentAt = (0..40).map { it * 25 * ms } + 1045 * ms + (42..80).map { it * 25 * ms } + (91..120).map { it * 25 * ms }
        val caughtUp = summarise(0, sentAt, listOf(1003 * ms..1043 * ms), monotonic = true)
        assertEquals(111, caughtUp.sent)
        assertEquals(111, caughtUp.frames)
    }

    @Test
    fun `a stall outside a gap leaves it as it is`() {
        val sentAt = (0..40).map { it * 25 * ms } + (51..120).map { it * 25 * ms }
        val elsewhere = summarise(0, sentAt, listOf(2003 * ms..2020 * ms), monotonic = true)
        assertEquals(111, elsewhere.frames)
        assertEquals(275.0, elsewhere.maxGapMs)
    }

    @Test
    fun `a run may be excused only so much more than its baseline`() {
        val every = (0..120).map { it * 25 * ms }
        val baseline = summarise(0, every, emptyList(), monotonic = true)
        val within = summarise(0, every.filter { it !in 1025 * ms..1250 * ms }, listOf(1003 * ms..1253 * ms), monotonic = true)
        assertLike(baseline, within, "a 250 ms stall")
        val beyond = summarise(0, every.filter { it !in 1025 * ms..1400 * ms }, listOf(1003 * ms..1403 * ms), monotonic = true)
        assertEquals(121, beyond.frames)
        assertFailsWith<AssertionError> { assertLike(baseline, beyond, "a 400 ms stall") }
    }

    @Test
    fun `a probe late on a busy machine, with no frame dropped, uses none of the budget`() {
        val every = (0..120).map { it * 25 * ms }
        val baseline = summarise(0, every, emptyList(), monotonic = true)
        val busy = summarise(0, every, (0 until 40).map { (it * 75 + 3) * ms..(it * 75 + 13) * ms }, monotonic = true)
        assertEquals(400.0, busy.stalledMs)
        assertEquals(0.0, busy.excusedMs)
        assertLike(baseline, busy, "a busy machine")
    }

    @Test
    fun `a stall only the output sees fails the comparison`() {
        val baseline = fade()
        val stall = AtomicBoolean(false)
        val run = fade(midway = { stall.set(true) }, onSend = { if (stall.getAndSet(false)) Thread.sleep(300) })
        assertFailsWith<AssertionError> { assertLike(baseline, run, "the output held for 300 ms") }
    }

    @Test
    fun `a stall the whole process sees is taken out of the run`() {
        val baseline = fade()
        val pid = ProcessHandle.current().pid()
        val run = fade {
            val stop = ProcessBuilder("sh", "-c", "trap 'kill -CONT $pid' EXIT INT TERM HUP; kill -STOP $pid; sleep 0.2").start()
            assertTrue(stop.waitFor(10, TimeUnit.SECONDS), "the stop never ended")
        }
        assertTrue(run.frames - run.sent >= 6, "the stop cost frames: $run")
        assertTrue(run.stalledMs >= 180, "the probe saw the stop: $run")
        assertLike(baseline, run, "the process stopped for 200 ms")
    }
}
