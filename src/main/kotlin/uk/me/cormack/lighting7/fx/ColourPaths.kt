package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.models.ColourPath
import java.awt.Color
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * [from] on its way to [to] at [progress] by [path], exact at either end, and the same colour whichever of the
 * two is called [from]. White, amber and UV go straight whatever the path.
 */
internal fun crossColours(from: ExtendedColour, to: ExtendedColour, progress: Double, path: ColourPath): ExtendedColour = when {
    path == ColourPath.STRAIGHT -> blendExtendedColours(from, to, progress)
    progress <= 0.0 -> from
    progress >= 1.0 -> to
    else -> blendExtendedColours(from, to, progress).copy(color = roundTheWheel(from.color, to.color, progress, longWay = path == ColourPath.LONG))
}

/**
 * [from] to [to] by hue, saturation and lightness. A grey, black or white end has no hue and takes the other's, so
 * there is no way round to go; black and white have no saturation either and take that too.
 */
private fun roundTheWheel(from: Color, to: Color, progress: Double, longWay: Boolean): Color {
    val a = Hsl.of(from)
    val b = Hsl.of(to)
    val hueA = a.hue ?: b.hue ?: 0.0
    val hueB = b.hue ?: a.hue ?: 0.0
    val saturationA = a.saturation ?: b.saturation ?: 0.0
    val saturationB = b.saturation ?: a.saturation ?: 0.0

    var turn = hueB - hueA
    if (abs(turn) > 180.0) turn -= sign(turn) * 360.0
    if (longWay) turn -= sign(turn) * 360.0
    fun part(from: Double, to: Double) = from + (to - from) * progress
    return hslColour((hueA + turn * progress).mod(360.0), part(saturationA, saturationB), part(a.lightness, b.lightness))
}

/** A colour's hue in degrees, saturation and lightness, null for one it does not have. */
private class Hsl(val hue: Double?, val saturation: Double?, val lightness: Double) {
    companion object {
        fun of(colour: Color): Hsl {
            val r = colour.red / 255.0
            val g = colour.green / 255.0
            val b = colour.blue / 255.0
            val high = maxOf(r, g, b)
            val low = minOf(r, g, b)
            val range = high - low
            val lightness = (high + low) / 2
            if (range == 0.0) return Hsl(null, if (high == 0.0 || low == 1.0) null else 0.0, lightness)
            val sixth = when (high) {
                r -> ((g - b) / range).mod(6.0)
                g -> (b - r) / range + 2
                else -> (r - g) / range + 4
            }
            return Hsl(sixth * 60, range / (1 - abs(2 * lightness - 1)), lightness)
        }
    }
}

private fun hslColour(hue: Double, saturation: Double, lightness: Double): Color {
    fun part(offset: Int): Int {
        val k = (offset + hue / 30).mod(12.0)
        val value = lightness - saturation * minOf(lightness, 1 - lightness) * minOf(k - 3, 9 - k, 1.0).coerceAtLeast(-1.0)
        return (value * 255).roundToInt().coerceIn(0, 255)
    }
    return Color(part(0), part(8), part(4))
}
