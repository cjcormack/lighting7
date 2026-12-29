package uk.me.cormack.lighting7.perf

import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PressClockTest {
    @Test
    fun `a press reads its first cue applied and every writer take on its own thread`() {
        PressClock.begin()
        val before = System.nanoTime()
        PressClock.writerTaken()
        PressClock.cueApplied()
        val first = System.nanoTime()
        PressClock.cueApplied()
        PressClock.writerTaken()
        thread { PressClock.writerTaken() }.join()
        val reading = PressClock.end()!!
        assertEquals(2, reading.writerTakes)
        assertTrue(reading.cueAppliedAt in before..first, "the first cue's stamp")
        assertNull(PressClock.end(), "ending twice reads nothing")
    }

    @Test
    fun `marks with no press open are dropped, and a new press starts clean`() {
        PressClock.writerTaken()
        PressClock.cueApplied()
        PressClock.begin()
        assertEquals(PressClock.Reading(0L, 0), PressClock.end())
    }
}
