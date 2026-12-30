package uk.me.cormack.lighting7.models

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import org.junit.Test
import uk.me.cormack.lighting7.dmx.EasingCurve
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a cue's `transition` may hold: [parseTransition] for a write, [readTransition] for an archive. */
class CueTransitionTest {
    private val stored = listOf(TransitionLaneDto(TransitionKind.DOWN, timeMs = 900))

    private fun parse(json: String) = parseTransition(Json.parseToJsonElement(json), stored)

    private fun problems(json: String): List<String> = (parse(json).exceptionOrNull() as TransitionInvalid).problems

    @Test
    fun `absent keeps the stored lanes, and null or an empty list clears them`() {
        assertEquals(stored, parseTransition(null, stored).getOrThrow())
        assertEquals(emptyList(), parseTransition(JsonNull, stored).getOrThrow())
        assertEquals(emptyList(), parse("[]").getOrThrow())
    }

    @Test
    fun `every field is read, names in any case, null as absent, and a lane that sets nothing is left out`() {
        assertEquals(
            listOf(
                TransitionLaneDto(
                    TransitionKind.COLOUR, CueTargetDto("fixture", "hex-1"), startMs = 0, timeMs = 600_000, curve = EasingCurve.SINE_IN_OUT,
                    perHeadMs = 60_000, order = "RANDOM", colourPath = ColourPath.LONG, settingsAt = SettingsAt.END,
                ),
                TransitionLaneDto(TransitionKind.FX_IN, timeMs = 0),
            ),
            parse(
                """[{"kind":"colour","target":{"type":"fixture","key":" hex-1 "},"startMs":0,"timeMs":600000,"curve":"sine_in_out",
                    "perHeadMs":60000,"order":"random","colourPath":"long","settingsAt":"end"},
                    {"kind":"FX_IN","target":null,"timeMs":0,"curve":null},{"kind":"UP"}]""",
            ).getOrThrow(),
        )
    }

    @Test
    fun `every problem is named at once`() {
        val problems = problems(
            """[{"kind":"SIDEWAYS","timeMs":1},{"startMs":-1},{"kind":"UP","startMs":600001,"timeMs":"5","perHeadMs":60001,"curve":"EASE_IN"},
                {"kind":"UP","order":"PING_PONG","colourPath":"SHORT","settingsAt":"HALF"},{"kind":"FX_OUT","perHeadMs":5,"order":"NORMAL"},
                {"kind":"DOWN","target":{"type":"selection","key":"x"},"wobble":1},7]""",
        )
        for (expected in listOf(
            "[0].kind", "[1].kind is required", "[1].startMs", "[2].startMs", "[2].timeMs", "[2].perHeadMs", "[2].curve",
            "[3].order", "[3].colourPath", "[3].settingsAt", "[4].perHeadMs", "[4].order", "[5].target", "[5] has no field wobble", "[6] must be an object",
        )) assertEquals(1, problems.count { it.startsWith("transition$expected") }, "$expected in $problems")
        assertEquals(15, problems.size, "$problems")
        assertEquals(1, problems("""{"kind":"UP"}""").size)
    }

    @Test
    fun `UNIFIED and PING_PONG start no head after another, so neither is an order`() {
        assertEquals(setOf("NORMAL", "REVERSE", "CENTRE_OUT", "CENTRE_IN", "RANDOM", "POSITIONAL"), TransitionLimits.ORDERS.toSet())
    }

    @Test
    fun `a cue has one lane for each kind and target, and at most 64`() {
        assertEquals(2, parse("""[{"kind":"UP","timeMs":1},{"kind":"UP","target":{"type":"group","key":"wash"},"timeMs":2}]""").getOrThrow().size)
        assertTrue("second UP group 'wash' lane" in problems(
            """[{"kind":"UP","target":{"type":"group","key":"wash"},"timeMs":1},{"kind":"UP","target":{"type":"group","key":"wash"},"timeMs":2}]""",
        ).single())
        fun lanes(count: Int) = (1..count).joinToString(",", "[", "]") { """{"kind":"UP","target":{"type":"fixture","key":"hex-$it"},"timeMs":1}""" }
        assertEquals(64, parse(lanes(64)).getOrThrow().size)
        assertTrue("at most 64" in problems(lanes(65)).single())
        assertEquals(64, readTransition(Json.parseToJsonElement(lanes(66)).jsonArray) { }.size)
    }

    @Test
    fun `an archive's bad lanes are left out one by one and named`() {
        val dropped = mutableListOf<String>()
        val read = readTransition(
            Json.parseToJsonElement("""[{"kind":"UP","timeMs":1},{"kind":"UP","timeMs":2},{"kind":"DOWN","order":"UNIFIED"},{"kind":"BEAM","startMs":3}]""").jsonArray,
        ) { dropped += it }
        assertEquals(listOf(TransitionLaneDto(TransitionKind.UP, timeMs = 1), TransitionLaneDto(TransitionKind.BEAM, startMs = 3)), read)
        assertEquals(2, dropped.size, "$dropped")
    }
}
