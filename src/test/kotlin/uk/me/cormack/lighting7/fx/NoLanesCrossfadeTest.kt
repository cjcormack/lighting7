package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A GO onto a cue with no lanes composes, at every frame, exactly what it did before lanes existed.
 *
 * `fx/no-lanes-crossfade.txt` was written by this test against the desk as it was then, and is never
 * regenerated: a difference here is a change to every fade in every show.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoLanesCrossfadeTest {

    private val fixtures = Fixtures().apply {
        register {
            fun add(typeKey: String, key: String, channel: Int) =
                addFixture(FixtureTypeRegistry.instantiateByTypeKey(typeKey, Universe(0, 0), key, key, channel))
            addFixture(HexFixture(Universe(0, 0), "hex", "hex", 1))
            add("gear4music-orbit-70-13ch", "orbit", 21)
            add("robe-color-spot-575-mode-2", "robe", 41)
            add("lightstrip-rgb", "strip", 81)
            add("fusion-100-spot-mkii-15ch", "spot", 101)
        }
    }

    private fun rows(cueId: Int, stack: Int, group: Int?, vararg values: Triple<String, String, String>) = buildCueAssignmentsForCue(
        fixtures,
        CueApplyData(
            cueId = cueId,
            cueName = "cue $cueId",
            adHocFx = emptyList(),
            attributeAssignments = values.map { (head, attribute, value) ->
                CueAttributeAssignmentDto(targetType = "fixture", targetKey = head, attribute = attribute, value = value)
            },
            cueStackId = stack,
            sortOrder = cueId,
        ),
    ).map { it.copy(priority = stack * STACK_PRIORITY_BAND + cueId, replaceGroup = group) }

    /** Three cues of one stack over another: what each sets, and leaves to the others. */
    private fun play(scope: TestScope, group: Int?, curve: EasingCurve): List<String> {
        val store = ProgrammerStore()
        val engine = FxEngine(fixtures, SpeedMasterBank(), store, layerResolver = LayerResolver(CueAssignmentResolver(), store))
        val driver = CueCrossfadeDriver(engine) { scope.currentTime }
        fun put(rows: List<CueAssignmentResolver.Assignment>, weight: Double) = rows.first().let { first ->
            engine.cueLayer.setReplaceGroup(first.cueId, first.replaceGroup)
            engine.cueLayer.setAssignments(first.cueId, rows, weight)
        }
        put(
            rows(9, 1, null, Triple("hex", "dimmer", "120"), Triple("robe", "iris", "240"), Triple("orbit", "strobe", "120"), Triple("strip", "rgbColour", "#203040")),
            1.0,
        )
        put(
            rows(
                1, 2, group,
                Triple("hex", "dimmer", "200"), Triple("hex", "rgbColour", "#ff8000"), Triple("hex", "white", "40"), Triple("hex", "uv", "90"),
                Triple("orbit", "dimmer", "0"), Triple("orbit", "strobe", "40"), Triple("robe", "iris", "200"),
                Triple("spot", "dimmer", "255"), Triple("spot", "position", "10,200"), Triple("spot", "panFine", "17"),
            ),
            1.0,
        )
        val frames = ArrayList<String>()
        fun run(ms: Int) = repeat(ms / 16) {
            scope.testScheduler.advanceTimeBy(16)
            scope.runCurrent()
            frames += engine.layerResolver.currentCueLayerState.entries
                .map { (key, value) -> "${key.targetKey}.${key.attribute}=${value.serialize()}" }.sorted().joinToString(" ")
        }

        put(
            rows(
                2, 2, group,
                Triple("hex", "dimmer", "200"), Triple("hex", "rgbColour", "#0040ff"), Triple("hex", "white", "240"),
                Triple("orbit", "dimmer", "180"), Triple("orbit", "strobe", "255"), Triple("robe", "iris", "20"), Triple("robe", "dimmer", "90"),
                Triple("strip", "rgbColour", "#ff0000"), Triple("spot", "position", "240,20"), Triple("spot", "tiltFine", "90"),
            ),
            0.0,
        )
        driver.start(STACK, 1, 2, 800, curve, scope.backgroundScope)
        run(400)
        val cut = driver.interrupt(STACK, 2, liveIsShared = false, liveReturns = false, isHeld = { false })
        put(rows(3, 2, group, Triple("hex", "dimmer", "30"), Triple("orbit", "dimmer", "250"), Triple("strip", "rgbColour", "#00ff00"), Triple("spot", "position", "0,0")), 0.0)
        driver.start(STACK, assertNotNull(cut.holdId), 3, 800, curve, scope.backgroundScope)
        driver.startRelease(BENEATH, mapOf(9 to 1.0), 800, curve, scope.backgroundScope, pacedBy = STACK)
        run(480)
        driver.detach(STACK)
        driver.startRelease(STACK, listOf(3, cut.holdId).associateWith { engine.cueLayer.fadeWeightOf(it) }, 320, EasingCurve.LINEAR, scope.backgroundScope)
        run(640)
        return frames
    }

    @Test
    fun `a GO with no lanes composes as it always has, frame by frame`() = runTest {
        val seen = buildList {
            for (curve in listOf(EasingCurve.LINEAR, EasingCurve.SINE_IN_OUT)) for (group in listOf(null, STACK)) {
                add("# $curve group $group")
                addAll(play(this@runTest, group, curve))
            }
        }
        val expected = javaClass.getResource("/fx/no-lanes-crossfade.txt")!!.readText().lines()
        assertEquals(expected.size, seen.size)
        for ((i, frame) in expected.withIndex()) assertEquals(frame, seen[i], "frame $i")
    }

    private companion object {
        const val STACK = 2
        const val BENEATH = 1
    }
}
