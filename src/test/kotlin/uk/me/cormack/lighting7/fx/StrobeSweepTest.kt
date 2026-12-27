package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * No fade of an Orbit 70 is ever brighter than both what it starts from and what it ends at, a head behind a closed
 * shutter being dark: every mix of dimmer and strobe on cues A and B of one stack, C of another and Z standing in a
 * third, below or between, through each way their fades meet.
 */
class StrobeSweepTest {

    private class Look(val dimmer: Int?, val strobe: Int?) {
        override fun toString() = "$dimmer/$strobe"
    }

    /** [out] go and [into] comes, over [ms] from [at]. */
    private class Fade(val at: Int, val ms: Int, val out: List<Int> = emptyList(), val into: Int? = null)

    private class Case(val name: String, val standing: List<Int>, vararg val fades: Fade)

    private val cases = listOf(
        Case("GO", listOf(A), Fade(0, 50, listOf(A), B)),
        Case("stop", listOf(A), Fade(0, 50, listOf(A))),
        Case("GO in a release", listOf(A), Fade(0, 120, listOf(A)), Fade(30, 50, into = B)),
        Case("snap GO in a release", listOf(A), Fade(0, 120, listOf(A)), Fade(30, 0, into = B)),
        Case("handover", listOf(A), Fade(0, 50, listOf(A), C)),
        Case("handover, the release a frame behind", listOf(A), Fade(0, 50, into = C), Fade(10, 40, listOf(A))),
        Case("GO on another stack in a release", listOf(A), Fade(0, 120, listOf(A)), Fade(30, 50, into = C)),
        Case("both stop, one slower", listOf(A, C), Fade(0, 50, listOf(A)), Fade(0, 120, listOf(C))),
        Case("one stops, then the other", listOf(A, C), Fade(0, 100, listOf(A)), Fade(30, 100, listOf(C))),
        Case("GO as another stack goes", listOf(A, C), Fade(0, 50, listOf(A), B), Fade(10, 40, listOf(C))),
        Case("GO in another stack's release", listOf(A, C), Fade(0, 120, listOf(C)), Fade(30, 50, listOf(A), B)),
        Case("GO, then another stack stops", listOf(A, C), Fade(0, 50, listOf(A), B), Fade(30, 80, listOf(C))),
    )

    private val looks = listOf(null, 50, 255).flatMap { dimmer -> listOf(null, 0, 60).map { Look(dimmer, it) } }

    @Test
    fun `no fade is brighter than both its ends`() {
        val over = ArrayList<String>()
        for (case in cases) for (ranks in listOf(mapOf(A to 1, B to 1, C to 3), mapOf(A to 3, B to 3, C to 1))) for (standing in listOf(null, 0, 2)) {
            val cues = (case.standing + case.fades.flatMap { it.out + listOfNotNull(it.into) } + listOfNotNull(standing?.let { Z })).distinct()
            if (C !in cues && ranks.getValue(A) == 3) continue
            val rankOf = if (standing == null) ranks else ranks + (Z to standing)
            fun mix(at: Int, set: Map<Int, Look>) {
                if (at < cues.size) for (look in looks) mix(at + 1, set + (cues[at] to look))
                else brighter(case, set.mapValues { (cueId, look) -> rowsOf(cueId, rankOf.getValue(cueId), look) })
                    ?.let { over += "${case.name}, ranks $rankOf, $set: $it" }
            }
            mix(0, emptyMap())
        }
        assertTrue(over.isEmpty(), "${over.size} fades, among them:\n${over.take(5).joinToString("\n")}")
    }

    /** Runs [case], answering the first frame brighter than what its latest fade began from and all they end at. */
    private fun brighter(case: Case, rows: Map<Int, List<Assignment>>): String? {
        val stage = Stage()
        for (cueId in rows.keys) if (cueId in case.standing || cueId == Z) stage.publish(cueId, rows.getValue(cueId), 1.0)
        // Where the stage stands with each fade over and none after it begun.
        val ends = case.fades.indices.maxOf { last ->
            val run = case.fades.take(last + 1)
            val stays = case.standing + run.mapNotNull { it.into } + Z - run.flatMap { it.out }.toSet()
            Stage().run {
                for (cueId in stays) rows[cueId]?.let { publish(cueId, it, 1.0) }
                light()
            }
        }
        var from = 0
        for (ms in 0..case.fades.maxOf { it.at + it.ms } step 10) {
            for (fade in case.fades) if (fade.at == ms) {
                from = stage.light()
                fade.into?.let { stage.publish(it, rows.getValue(it), if (fade.ms == 0) 1.0 else 0.0) }
            }
            for (fade in case.fades) if (ms in fade.at..fade.at + fade.ms && fade.ms > 0) {
                val into = (ms - fade.at) / fade.ms.toDouble()
                stage.fade(fade.out.associateWith { 1 - into } + listOfNotNull(fade.into).associateWith { into }, fade.out.toSet())
            }
            val light = stage.light()
            if (light > maxOf(from, ends) + 1) return "$light at $ms ms, from $from to $ends"
            for (fade in case.fades) if (ms == fade.at + fade.ms) fade.out.forEach(stage::remove)
        }
        return null
    }

    /** The cue layer's rows and weights, moved as [CueAssignmentLayer] moves them. */
    private inner class Stage {
        private val rows = LinkedHashMap<Int, List<Assignment>>()
        private val weights = HashMap<Int, Double>()
        private val crossings = CueCrossings(weights)

        fun publish(cueId: Int, published: List<Assignment>, weight: Double) {
            if (published.isEmpty()) return
            rows[cueId] = published
            if (weight >= 1.0) arrive(cueId) else weights[cueId] = weight
        }

        fun fade(to: Map<Int, Double>, out: Set<Int>) {
            val fading = to.keys.filter { it in rows }
            crossings.turn(fading, out)
            for (cueId in fading) {
                val weight = to.getValue(cueId)
                if (weight == (weights[cueId] ?: 1.0)) continue
                if (weight >= 1.0) arrive(cueId) else weights[cueId] = weight
            }
            crossings.follow(fading)
        }

        private fun arrive(cueId: Int) {
            weights.remove(cueId)
            crossings.arrive(cueId)
        }

        fun remove(cueId: Int) {
            rows.remove(cueId)
            weights.remove(cueId)
            crossings.forget(cueId)
        }

        fun light(): Int {
            val sent = resolver.compose(resolver.cook(rows.values.flatten()), CueAssignmentResolver.FadeWeights(weights, crossings))[HEAD].orEmpty()
            fun level(attribute: String) = (sent[attribute] as? AttributeValue.Slider)?.value?.toInt()
            return if ((level("strobe") ?: OPEN) <= CLOSED_TO) 0 else level("dimmer") ?: 0
        }
    }

    private val resolver = CueAssignmentResolver()

    private val fixtures = Fixtures().apply {
        register { addFixture(FixtureTypeRegistry.instantiateByTypeKey("gear4music-orbit-70-13ch", Universe(0, 0), HEAD, HEAD, 1)) }
    }

    private val built = HashMap<Triple<Int, Int, Look>, List<Assignment>>()

    private fun rowsOf(cueId: Int, rank: Int, look: Look): List<Assignment> = built.getOrPut(Triple(cueId, rank, look)) {
        val values = listOfNotNull(look.dimmer?.let { "dimmer" to it }, look.strobe?.let { "strobe" to it })
        if (values.isEmpty()) return@getOrPut emptyList()
        buildCueAssignmentsForCue(
            fixtures,
            CueApplyData(
                cueId = cueId, cueName = "cue $cueId", adHocFx = emptyList(), cueStackId = rank + 1, sortOrder = cueId,
                attributeAssignments = values.map { (attribute, value) ->
                    CueAttributeAssignmentDto(targetType = "fixture", targetKey = HEAD, attribute = attribute, value = "$value")
                },
            ),
        ).map { it.copy(priority = rank * STACK_PRIORITY_BAND + cueId * 1000) }
    }

    private companion object {
        const val A = 1
        const val B = 2
        const val C = 3
        const val Z = 4
        const val HEAD = "orbit"
        const val OPEN = 248
        const val CLOSED_TO = 7
    }
}
