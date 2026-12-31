package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.ColourPath.LONG
import uk.me.cormack.lighting7.models.ColourPath.SHORT
import uk.me.cormack.lighting7.models.ColourPath.STRAIGHT
import java.awt.Color
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The ways one colour crosses to another ([crossColours]). */
class ColourPathsTest {

    private val amber = Color(255, 128, 0)

    private fun cross(from: Color, to: Color, progress: Double, path: ColourPath) =
        crossColours(ExtendedColour(from), ExtendedColour(to), progress, path).color

    @Test
    fun `straight is the plain blend`() {
        for (i in 0..20) assertEquals(blendExtendedColours(ExtendedColour(Color.BLUE), ExtendedColour(amber), i / 20.0).color, cross(Color.BLUE, amber, i / 20.0, STRAIGHT))
    }

    @Test
    fun `blue to amber goes round through red, or the other way through green`() {
        assertEquals(Color(255, 0, 191), cross(Color.BLUE, amber, 0.5, SHORT))
        assertEquals(Color(0, 255, 64), cross(Color.BLUE, amber, 0.5, LONG))
        assertEquals(Color(255, 0, 0), cross(Color.BLUE, amber, 120.0 / 150.0, SHORT))
    }

    @Test
    fun `every path starts and ends exactly on its colours`() {
        val colours = listOf(Color(13, 201, 77), amber, Color(3, 2, 1), Color.GRAY, Color.BLACK, Color.WHITE)
        for (path in ColourPath.entries) for (a in colours) for (b in colours) {
            assertEquals(a, cross(a, b, 0.0, path))
            assertEquals(b, cross(a, b, 1.0, path))
        }
    }

    @Test
    fun `a grey, black or white end takes the other's hue`() {
        for (path in listOf(SHORT, LONG)) {
            assertEquals(Color(0, 0, 128), cross(Color.BLACK, Color.BLUE, 0.5, path))
            assertEquals(Color(128, 128, 255), cross(Color.WHITE, Color.BLUE, 0.5, path))
            val fromGrey = cross(Color.GRAY, Color.BLUE, 0.5, path)
            assertTrue(fromGrey.red == fromGrey.green && fromGrey.blue > fromGrey.red, "$fromGrey is a blue")
            assertEquals(Color(128, 128, 128), cross(Color.BLACK, Color.WHITE, 0.5, path))
        }
    }

    @Test
    fun `a colour to a shade of itself goes nowhere round`() {
        assertEquals(Color(192, 0, 0), cross(Color.RED, Color(128, 0, 0), 0.5, LONG))
    }

    @Test
    fun `white, amber and UV go straight`() {
        val from = ExtendedColour(Color.RED, white = 0u, amber = 100u, uv = 200u)
        val to = ExtendedColour(Color.BLUE, white = 200u, amber = 0u, uv = 100u)
        val half = crossColours(from, to, 0.5, SHORT)
        assertEquals(listOf(100, 50, 150), listOf(half.white, half.amber, half.uv).map { it.toInt() })
    }

    @Test
    fun `it is one colour from either end`() {
        val colours = listOf(Color.RED, Color.CYAN, Color.BLUE, amber, Color.BLACK, Color(90, 90, 90))
        for (path in listOf(SHORT, LONG)) for (a in colours) for (b in colours) for (i in 1..15) {
            val there = cross(a, b, i / 16.0, path)
            val back = cross(b, a, 1 - i / 16.0, path)
            val apart = maxOf(abs(there.red - back.red), abs(there.green - back.green), abs(there.blue - back.blue))
            assertTrue(apart <= 1, "$path $a to $b at $i/16: $there or $back")
        }
    }
}
