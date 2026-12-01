package uk.me.cormack.lighting7.midi

import org.junit.Test
import uk.me.cormack.lighting7.midi.SurfaceIncludeArm.Mode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Include key's arming (hall-notes D9): one-shot, a double press latches, per device. */
class SurfaceIncludeArmTest {
    private var now = 1_000L
    private val arm = SurfaceIncludeArm { now }

    @Test
    fun `one press arms it until an accepted pad spends it`() {
        assertEquals(Mode.ARMED, arm.press("a"))
        assertTrue(arm.isArmed("a"))
        assertTrue(arm.isArmed("a"), "reading the arm does not spend it: a refused press leaves it armed")
        arm.spend("a")
        assertEquals(Mode.OFF, arm.mode("a"))
        assertFalse(arm.isArmed("a"), "the next pad is a plain press")
    }

    @Test
    fun `a double press latches it until pressed again`() {
        arm.press("a")
        now += SurfaceIncludeArm.DOUBLE_PRESS_MS
        assertEquals(Mode.LATCHED, arm.press("a"))
        arm.spend("a")
        assertTrue(arm.isArmed("a"), "a latch is not spent by a pad")
        assertEquals(Mode.OFF, arm.press("a"))
        assertFalse(arm.isArmed("a"))
    }

    @Test
    fun `a second press after the window disarms`() {
        arm.press("a")
        now += SurfaceIncludeArm.DOUBLE_PRESS_MS + 1
        assertEquals(Mode.OFF, arm.press("a"))
    }

    @Test
    fun `each device keeps its own key`() {
        arm.press("a")
        assertFalse(arm.isArmed("b"))
        arm.spend("b")
        assertEquals(Mode.ARMED, arm.mode("a"))
    }

    @Test
    fun `a detach drops its device's arm and a project switch drops every arm`() {
        arm.press("a")
        arm.press("b")
        now += SurfaceIncludeArm.DOUBLE_PRESS_MS
        arm.press("b")
        arm.clear("a")
        assertEquals(Mode.OFF, arm.mode("a"))
        assertEquals(Mode.LATCHED, arm.mode("b"))
        arm.clearAll()
        assertEquals(Mode.OFF, arm.mode("b"))
    }
}
