package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.fixture.dmx.LaserworldCS1000RGBMk3Fixture
import uk.me.cormack.lighting7.fixture.dmx.LightstripFixture
import uk.me.cormack.lighting7.fixture.dmx.LightstripRgbFixture
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import java.awt.Color
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A dimmerless head's colour is its level, so a cue going out with nothing to cross to takes it down
 * over the fade, as an HTP dimmer goes, rather than holding it to the end and snapping. A head with a
 * dimmer keeps LTP's rule: its colour stands, and its dimmer takes it out.
 */
class DimmerlessColourFadeTest {

    private val universe = Universe(0, 0)

    private fun rig(): Fixtures {
        val fixtures = Fixtures()
        fixtures.register {
            addFixture(HexFixture(universe, "hex", "Hex", firstChannel = 1))
            addFixture(LightstripRgbFixture(universe, "strip", "Strip", firstChannel = 21))
        }
        return fixtures
    }

    private fun colourAt(rows: List<CueAssignmentResolver.Assignment>, weight: Double, key: String): Color =
        colourAt(rows, mapOf(rows.first().cueId to weight), key)

    private fun colourAt(rows: List<CueAssignmentResolver.Assignment>, weights: Map<Int, Double>, key: String): Color {
        val resolver = CueAssignmentResolver()
        val composed = resolver.compose(resolver.cook(rows), CueAssignmentResolver.FadeWeights(weights))
        return (composed.getValue(key).getValue("rgbColour") as CueAssignmentResolver.AttributeValue.Colour).value.color
    }

    private fun stripCue(fixtures: Fixtures, cueId: Int, sortOrder: Int, hex: String) = buildCueAssignmentsForCue(fixtures, CueApplyData(
        cueId = cueId,
        cueName = "cue $cueId",
        adHocFx = emptyList(),
        attributeAssignments = listOf(CueAttributeAssignmentDto(targetType = "fixture", targetKey = "strip", attribute = "rgbColour", value = hex)),
        cueStackId = 3,
        sortOrder = sortOrder,
    ))

    @Test
    fun `a cue's own colour row on a dimmerless head fades with its cue`() {
        val fixtures = rig()
        val rows = buildCueAssignmentsForCue(fixtures, CueApplyData(
            cueId = 7,
            cueName = "red",
            adHocFx = emptyList(),
            attributeAssignments = listOf("hex", "strip").map {
                CueAttributeAssignmentDto(targetType = "fixture", targetKey = it, attribute = "rgbColour", value = "#c80000")
            },
            cueStackId = 3,
            sortOrder = 0,
        ))
        assertTrue(rows.single { it.targetKey == "strip" }.colourIsIntensity)
        assertFalse(rows.single { it.targetKey == "hex" }.colourIsIntensity, "a hex has a dimmer")

        assertEquals(Color(100, 0, 0), colourAt(rows, 0.5, "strip"))
        assertEquals(Color(200, 0, 0), colourAt(rows, 0.5, "hex"))
    }

    @Test
    fun `a Look's colour on a dimmerless head fades with its cue`() {
        val fixtures = rig()
        val look = LookSnapshot(
            lookId = 5,
            lookUuid = UUID.nameUUIDFromBytes("Red".toByteArray()),
            name = "Red",
            rows = listOf(LookRowEntry(target = TargetRef.Fixture("strip"), attribute = "rgbColour", value = "#c80000")),
            effects = emptyList(),
        )
        val rows = CueComposer.cook(
            fixtures = fixtures,
            cueId = 9,
            priority = 3_002_001,
            layers = listOf(
                CookLayer(
                    source = LayerSource.look(look.lookId, look.lookUuid, look.name),
                    sortOrder = 0,
                    targets = emptyList(),
                    layerId = 1,
                ),
            ),
            localRows = emptyList(),
            resolveLook = { if (it == look.lookUuid) look else null },
            resolvePalette = { null },
        ).rows
        assertTrue(rows.single().colourIsIntensity)
        assertEquals(Color(50, 0, 0), colourAt(rows, 0.25, "strip"))
    }

    @Test
    fun `a GO from stopped fades a dimmerless head up from black`() {
        val rows = stripCue(rig(), cueId = 7, sortOrder = 0, hex = "#c80000")
        assertEquals(Color(0, 0, 0), colourAt(rows, 0.0, "strip"))
        assertEquals(Color(50, 0, 0), colourAt(rows, 0.25, "strip"))
        assertEquals(Color(200, 0, 0), colourAt(rows, 1.0, "strip"))
    }

    @Test
    fun `a GO from one colour to another crossfades a dimmerless head without a dip`() {
        val fixtures = rig()
        val red = stripCue(fixtures, cueId = 7, sortOrder = 0, hex = "#c80000")
        val blue = stripCue(fixtures, cueId = 8, sortOrder = 1, hex = "#0000c8").map { it.copy(priority = red.single().priority + 1) }
        assertEquals(Color(100, 0, 100), colourAt(red + blue, mapOf(7 to 0.5, 8 to 0.5), "strip"))
    }

    @Test
    fun `only the colour mix of a dimmerless head is its level`() {
        assertTrue(HeadIntensity.colourIsIntensity(LightstripFixture(universe, "ls", "Lightstrip", firstChannel = 1), "white"))
        assertFalse(
            HeadIntensity.colourIsIntensity(HexFixture(universe, "hex", "Hex", firstChannel = 1), "rgbColour"),
            "a hex has a dimmer",
        )
        assertFalse(
            HeadIntensity.colourIsIntensity(LaserworldCS1000RGBMk3Fixture(universe, "laser", "Laser", firstChannel = 1), "colourChange"),
            "a colour select is not a level",
        )
    }
}
