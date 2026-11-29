package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.runBlocking
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.ParkManager
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.dmx.ShowSoundLedBeamRingFixture
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals

/**
 * A programmer or cue `position` write reaches pan and tilt only, so with both parked it is
 * park-masked whatever the fine channels are, and provenance says so too. A Beam Ring at channel 1: pan 1, pan fine 2, tilt 3, tilt fine 4.
 * Extends the route base only for the database-backed [ParkManager].
 */
class PositionPublishabilityTest : RouteIntegrationTest() {

    private fun engine(parked: List<Int>): Pair<FxEngine, Fixtures> {
        val universe = Universe(0, 0)
        val fixtures = Fixtures()
        fixtures.register {
            addController(MockDmxController(universe))
            addFixture(ShowSoundLedBeamRingFixture.Mode14Ch(universe, "beam", "Beam", 1))
        }
        val parkManager = ParkManager(state.database, projectId)
        runBlocking { parked.forEach { parkManager.park(universe = 0, channel = it, value = 0u) } }
        val store = ProgrammerStore()
        val engine = FxEngine(
            fixtures = fixtures,
            programmerStore = store,
            layerResolver = LayerResolver(CueAssignmentResolver(), store),
            parkManager = parkManager,
        )
        return engine to fixtures
    }

    private fun writer(parked: List<Int>): Pair<ProgrammerWriter, Fixtures> =
        engine(parked).let { (engine, fixtures) -> engine.programmer to fixtures }

    @Test
    fun `position with pan and tilt parked is park-masked though its fine channels are not`() {
        val (programmer, fixtures) = writer(listOf(1, 3))
        assertEquals(
            ProgrammerWriter.Publishability.PARK_MASKED,
            programmer.publishability(fixtures.untypedGroupableFixture("beam"), "position"),
        )
    }

    @Test
    fun `position with tilt unparked is publishable`() {
        val (programmer, fixtures) = writer(listOf(1, 2, 4))
        assertEquals(
            ProgrammerWriter.Publishability.PUBLISHABLE,
            programmer.publishability(fixtures.untypedGroupableFixture("beam"), "position"),
        )
    }

    @Test
    fun `a cue position with pan and tilt parked and fine unparked is PARKED to provenance and park-masked to the programmer`() {
        val (engine, fixtures) = engine(listOf(1, 3))
        engine.layerResolver.applyAssignments(listOf(
            CueAssignmentResolver.Assignment(
                cueId = 1, priority = 1, fadeWeight = 1.0, targetKey = "beam", targetIsGroup = false,
                attribute = "position", category = AttributeCategory.PAN, value = CueAssignmentResolver.AttributeValue.Position(90u, 40u),
            ),
        ))
        assertEquals(
            ProvenanceSource.PARKED,
            engine.provenance.compute().single { it.targetKey == "beam" && it.attribute == "position" }.source,
        )
        assertEquals(
            ProgrammerWriter.Publishability.PARK_MASKED,
            engine.programmer.publishability(fixtures.untypedGroupableFixture("beam"), "position"),
        )
        val stack = engine.provenance.keyStack("beam", "position")!!
        assertEquals(false, stack.layers.single { it.kind == KeyStackLayer.Kind.CUE }.onStage)
    }

    @Test
    fun `a cue position with tilt unparked is the cue's to provenance and publishable`() {
        val (engine, fixtures) = engine(listOf(1, 2, 4))
        engine.layerResolver.applyAssignments(listOf(
            CueAssignmentResolver.Assignment(
                cueId = 1, priority = 1, fadeWeight = 1.0, targetKey = "beam", targetIsGroup = false,
                attribute = "position", category = AttributeCategory.PAN, value = CueAssignmentResolver.AttributeValue.Position(90u, 40u),
            ),
        ))
        assertEquals(
            ProvenanceSource.CUE,
            engine.provenance.compute().single { it.targetKey == "beam" && it.attribute == "position" }.source,
        )
        assertEquals(
            ProgrammerWriter.Publishability.PUBLISHABLE,
            engine.programmer.publishability(fixtures.untypedGroupableFixture("beam"), "position"),
        )
    }
}
