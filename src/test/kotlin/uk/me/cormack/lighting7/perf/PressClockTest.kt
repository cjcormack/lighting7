package uk.me.cormack.lighting7.perf

import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PressClockTest {
    @Test
    fun `a press reads its first cue applied and every writer take on its own thread`() {
        PressClock.begin()
        val before = System.nanoTime()
        PressClock.writerTaken()
        assertNotNull(PressClock.cueApplied())
        val first = System.nanoTime()
        assertNull(PressClock.cueApplied(), "only the first GO's follow-on is timed")
        PressClock.writerTaken()
        thread { PressClock.writerTaken() }.join()
        val reading = PressClock.end()!!
        assertEquals(2, reading.writerTakes)
        assertTrue(reading.cueAppliedAt in before..first, "the first cue's stamp")
        assertNull(PressClock.end(), "ending twice reads nothing")
    }

    @Test
    fun `what followed the cue is told on the thread it ends on, after the press has`() {
        var followed: Long? = null
        PressClock.begin { followed = it }
        val done = PressClock.cueApplied()!!
        PressClock.end()
        assertNull(followed)
        thread { Thread.sleep(20); done() }.join()
        assertTrue(followed!! >= 20_000_000, "$followed ns")
    }

    @Test
    fun `marks with no press open are dropped, and a new press starts clean`() {
        PressClock.writerTaken()
        assertNull(PressClock.cueApplied())
        PressClock.begin()
        assertEquals(PressClock.Reading(0L, 0), PressClock.end())
    }
}
