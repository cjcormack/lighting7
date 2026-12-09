package uk.me.cormack.lighting7.fx

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class GoCooldownTest {
    private var nowNs = 1_000_000_000L
    private val cooldown = GoCooldown(400.milliseconds) { nowNs }

    private fun advance(ms: Long) { nowNs += ms * 1_000_000 }

    private fun go(stackId: Int, landedOn: Int? = null): Int = cooldown.press(stackId, { landedOn }) { stackId }

    @Test
    fun `a second GO on the same stack inside the window is refused, and one after it is not`() {
        go(1)
        advance(399)
        assertFailsWith<GoTooSoonException> { go(1) }
        advance(1)
        go(1)
    }

    @Test
    fun `stacks keep their own windows`() {
        go(1)
        go(2)
    }

    @Test
    fun `a refused GO does not restart the window`() {
        go(1)
        advance(300)
        assertFailsWith<GoTooSoonException> { go(1) }
        advance(100)
        go(1)
    }

    @Test
    fun `a GO that fails for another reason leaves the last GO as it was`() {
        assertFailsWith<IllegalArgumentException> { cooldown.press<Unit>(1) { throw IllegalArgumentException("no cues") } }
        go(1)

        advance(500)
        assertFailsWith<IllegalArgumentException> { cooldown.press<Unit>(1) { throw IllegalArgumentException("no cues") } }
        advance(100)
        go(1)
    }

    @Test
    fun `a GO that fired nothing leaves the last GO as it was`() {
        assertNull(cooldown.press<Int?>(1) { null })
        go(1)
    }

    @Test
    fun `a GO that lands on another stack starts that stack's window too`() {
        go(1, landedOn = 2)
        assertFailsWith<GoTooSoonException> { go(2) }
    }

    @Test
    fun `landed starts a stack's window without asking`() {
        cooldown.landed(3)
        assertFailsWith<GoTooSoonException> { go(3) }
    }

    @Test
    fun `a zero window lets every GO through`() {
        cooldown.window = Duration.ZERO
        go(1)
        go(1)
        cooldown.landed(1)
        go(1)
    }

    @Test
    fun `parse reads a duration or a bare number of milliseconds`() {
        assertEquals(400.milliseconds, GoCooldown.parse("400ms"))
        assertEquals(0.5.seconds, GoCooldown.parse("0.5s"))
        assertEquals(250.milliseconds, GoCooldown.parse(" 250 "))
        assertEquals(Duration.ZERO, GoCooldown.parse("0"))
        assertNull(GoCooldown.parse("soon"))
        assertNull(GoCooldown.parse("-5"))
        assertNull(GoCooldown.parse("Infinity"))
        assertEquals(GoCooldown.MAX, GoCooldown.parse("1h"))
    }
}
