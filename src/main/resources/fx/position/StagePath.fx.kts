/*---
id: StagePath
name: Stage Path
family: position
outputType: POSITION
fxMode: STANDARD
compatibleAttributes: [position]
parameters:
  - name: points
    type: string
    default: "-1 3 2; 1 3 2"
    description: The points every head's beam passes through, in stage metres, "x y z" each and ";" between (+x audience right, +y upstage, +z up)
    label: Points
  - name: shape
    type: choice
    default: "LINE"
    description: Straight lines between the points, or a smooth curve through them
    label: Shape
    options: [LINE: Straight, SPLINE: Smooth]
  - name: closed
    type: boolean
    default: "false"
    description: Join the last point back to the first
    label: Closed
  - name: curve
    type: easingCurve
    default: "LINEAR"
    description: Easing along the path's length
    label: Curve
    role: detail
presets:
  - name: Stage Line
    attribute: position
    parameters: {shape: LINE, points: "-2 2 0; 2 2 0"}
    cycle: 4.0
    direction: BOUNCE
  - name: Stage S
    attribute: position
    parameters: {shape: SPLINE, points: "1 3 3; -1 3 2.5; 1 3 1.5; -1 3 1", curve: SINE_IN_OUT}
    cycle: 4.0
    direction: BOUNCE
  - name: Stage Circle
    attribute: position
    parameters: {shape: SPLINE, closed: true, points: "0 2 0; 1.5 3.5 0; 0 5 0; -1.5 3.5 0"}
    cycle: 4.0
---*/

val raw = params.string("points")
val points = raw.split(';').mapNotNull { point ->
    val axes = point.trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.map { it.toDoubleOrNull() }
    if (axes.size == 3 && axes.all { it != null }) DoubleArray(3) { axes[it]!! } else null
}
val closed = params.boolean("closed") && points.size > 2

fun lerp(a: DoubleArray, b: DoubleArray, t: Double) = DoubleArray(3) { a[it] + (b[it] - a[it]) * t }

fun distance(a: DoubleArray, b: DoubleArray) = sqrt((0 until 3).sumOf { (b[it] - a[it]) * (b[it] - a[it]) })

// Catmull-Rom through p1 and p2, with p0 and p3 their neighbours.
fun catmullRom(p0: DoubleArray, p1: DoubleArray, p2: DoubleArray, p3: DoubleArray, t: Double): DoubleArray {
    val t2 = t * t
    val t3 = t2 * t
    return DoubleArray(3) {
        0.5 * (2 * p1[it] + (p2[it] - p0[it]) * t + (2 * p0[it] - 5 * p1[it] + 4 * p2[it] - p3[it]) * t2 +
            (3 * p1[it] - p0[it] - 3 * p2[it] + p3[it]) * t3)
    }
}

// The path as a polyline fine enough to measure, a curve sampled sixteen times a span.
val route: List<DoubleArray> = when {
    points.size < 2 -> points
    params.choice("shape") == "SPLINE" -> {
        val n = points.size
        fun at(i: Int) = if (closed) points[((i % n) + n) % n] else points[i.coerceIn(0, n - 1)]
        val spans = if (closed) n else n - 1
        buildList {
            for (span in 0 until spans) {
                for (k in 0 until 16) add(catmullRom(at(span - 1), at(span), at(span + 1), at(span + 2), k / 16.0))
            }
            add(at(spans))
        }
    }
    closed -> points + listOf(points.first())
    else -> points
}

val target: DoubleArray? = when (route.size) {
    0 -> null
    1 -> route[0]
    else -> {
        val lengths = DoubleArray(route.size)
        for (i in 1 until route.size) lengths[i] = lengths[i - 1] + distance(route[i - 1], route[i])
        val total = lengths.last()
        if (total <= 0.0) {
            route[0]
        } else {
            val along = params.easingCurve("curve").apply(phase).coerceIn(0.0, 1.0) * total
            var i = 1
            while (i < route.size - 1 && lengths[i] < along) i++
            val span = lengths[i] - lengths[i - 1]
            lerp(route[i - 1], route[i], if (span > 0.0) (along - lengths[i - 1]) / span else 0.0)
        }
    }
}

target?.let { context.head?.aimAt(it[0], it[1], it[2]) }?.toPosition() ?: FxOutput.Hold
