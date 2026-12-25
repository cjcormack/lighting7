package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.dmx.AdjFogFuryJettFixture
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.show.Fixtures
import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Tests for [buildCueAssignmentsForCue] — the group-expansion + category-lookup helper that
 * sits between the persisted DTO and the resolver's typed input.
 */
class BuildCueAssignmentsForCueTest {

    private val universe = Universe(0, 0)

    private fun fixturesWithTwoHexesInAGroup(): Fixtures {
        val fixtures = Fixtures()
        fixtures.register {
            val hex1 = addFixture(HexFixture(universe, "hex-1", "Hex 1", firstChannel = 1))
            val hex2 = addFixture(HexFixture(universe, "hex-2", "Hex 2", firstChannel = 13))
            createGroup<HexFixture>("front-wash") {
                addSpread(listOf(hex1, hex2))
            }
        }
        return fixtures
    }

    private fun cueData(vararg assignments: CueAttributeAssignmentDto): CueApplyData =
        CueApplyData(
            cueId = 7,
            cueName = "test",
            adHocFx = emptyList(),
            attributeAssignments = assignments.toList(),
            cueStackId = 3,
            sortOrder = 2,
        )

    @Test
    fun `fixture target emits one Assignment with the correct category`() {
        val fixtures = fixturesWithTwoHexesInAGroup()
        val out = buildCueAssignmentsForCue(fixtures, cueData(
            CueAttributeAssignmentDto(
                targetType = "fixture",
                targetKey = "hex-1",
                attribute = "dimmer",
                value = "180",
            ),
        ))
        assertEquals(1, out.size)
        val a = out.single()
        assertEquals("hex-1", a.targetKey)
        assertEquals("dimmer", a.attribute)
        assertEquals(7, a.cueId)
        assertEquals(false, a.targetIsGroup)
        val v = assertIs<CueAssignmentResolver.AttributeValue.Slider>(a.value)
        assertEquals(180u.toUByte(), v.value)
        // No stack running: the top of the show's band, rank 1, then the entry's position.
        assertEquals(1_002_001, a.priority)
    }

    @Test
    fun `group target expands to per-member rows flagged as group-derived`() {
        val fixtures = fixturesWithTwoHexesInAGroup()
        val out = buildCueAssignmentsForCue(fixtures, cueData(
            CueAttributeAssignmentDto(
                targetType = "group",
                targetKey = "front-wash",
                attribute = "dimmer",
                value = "150",
            ),
        ))
        assertEquals(2, out.size, "one row per group member; no orphan group-level row")
        assertTrue(out.all { it.targetIsGroup }, "member rows carry the group-derived flag")
        assertEquals(setOf("hex-1", "hex-2"), out.map { it.targetKey }.toSet())
        out.forEach {
            val v = assertIs<CueAssignmentResolver.AttributeValue.Slider>(it.value)
            assertEquals(150u.toUByte(), v.value)
        }
    }

    @Test
    fun `fixture override wins over group expansion via specificity`() {
        // Cue asserts group dimmer=150 AND fixture hex-1 dimmer=50. Specificity rule: the
        // direct fixture row wins on hex-1 (50); hex-2 keeps the group value (150).
        val fixtures = fixturesWithTwoHexesInAGroup()
        val rows = buildCueAssignmentsForCue(fixtures, cueData(
            CueAttributeAssignmentDto(targetType = "group", targetKey = "front-wash",
                attribute = "dimmer", value = "150"),
            CueAttributeAssignmentDto(targetType = "fixture", targetKey = "hex-1",
                attribute = "dimmer", value = "50"),
        ))
        val resolved = CueAssignmentResolver().resolve(rows)
        assertEquals(
            CueAssignmentResolver.AttributeValue.Slider(50u),
            resolved[CueAssignmentResolver.Key.fixture("hex-1", "dimmer")],
            "fixture-level override wins",
        )
        assertEquals(
            CueAssignmentResolver.AttributeValue.Slider(150u),
            resolved[CueAssignmentResolver.Key.fixture("hex-2", "dimmer")],
            "unaffected member keeps group value",
        )
    }

    @Test
    fun `colour assignment produces a Colour AttributeValue`() {
        val fixtures = fixturesWithTwoHexesInAGroup()
        val out = buildCueAssignmentsForCue(fixtures, cueData(
            CueAttributeAssignmentDto(
                targetType = "fixture",
                targetKey = "hex-1",
                attribute = "colour",
                value = "#00FF00",
            ),
        ))
        val a = out.single()
        assertEquals("rgbColour", a.attribute, "canonicalised to the property name ColourTarget uses")
        assertIs<CueAssignmentResolver.AttributeValue.Colour>(a.value)
    }

    @Test
    fun `missing fixture is logged and skipped, not thrown`() {
        val fixtures = fixturesWithTwoHexesInAGroup()
        val out = buildCueAssignmentsForCue(fixtures, cueData(
            CueAttributeAssignmentDto(
                targetType = "fixture",
                targetKey = "does-not-exist",
                attribute = "dimmer",
                value = "100",
            ),
            CueAttributeAssignmentDto(
                targetType = "fixture",
                targetKey = "hex-1",
                attribute = "dimmer",
                value = "50",
            ),
        ))
        assertEquals(1, out.size, "bad row skipped, good row still emitted")
        assertEquals("hex-1", out.single().targetKey)
    }

    @Test
    fun `unknown attribute name is skipped`() {
        val fixtures = fixturesWithTwoHexesInAGroup()
        val out = buildCueAssignmentsForCue(fixtures, cueData(
            CueAttributeAssignmentDto(
                targetType = "fixture",
                targetKey = "hex-1",
                attribute = "nonsense",
                value = "100",
            ),
        ))
        assertTrue(out.isEmpty())
    }

    @Test
    fun `a palette reference with no resolver is skipped rather than read as a literal`() {
        // A reference resolves per head through `PaletteReferences` (`PaletteReferencesTest`); with
        // none to ask, the row is dropped rather than read as white.
        val fixtures = fixturesWithTwoHexesInAGroup()
        val out = buildCueAssignmentsForCue(fixtures, cueData(
            CueAttributeAssignmentDto(
                targetType = "fixture",
                targetKey = "hex-1",
                attribute = "colour",
                value = "pal:2f1c8a3e-0000-4000-8000-000000000001",
            ),
        ))
        assertTrue(out.isEmpty(), "the row must be dropped with a warn")
    }

    @Test
    fun `empty attributeAssignments produces empty output`() {
        val fixtures = fixturesWithTwoHexesInAGroup()
        assertTrue(buildCueAssignmentsForCue(fixtures, cueData()).isEmpty())
    }

    @Test
    fun `stomp overlap includes group name plus expanded member keys`() {
        val fixtures = fixturesWithTwoHexesInAGroup()
        val overlap = buildStompOverlapFromAssignments(fixtures, cueData(
            CueAttributeAssignmentDto(
                targetType = "group",
                targetKey = "front-wash",
                attribute = "colour",
                value = "#FF0000",
            ),
        ))
        // Canonicalised to rgbColour, and the group's two members are expanded in addition to
        // the group-level key.
        assertEquals(setOf(
            uk.me.cormack.lighting7.fx.FxEngine.TargetAttribute("front-wash", "rgbColour"),
            uk.me.cormack.lighting7.fx.FxEngine.TargetAttribute("hex-1", "rgbColour"),
            uk.me.cormack.lighting7.fx.FxEngine.TargetAttribute("hex-2", "rgbColour"),
        ), overlap)
    }

    /** A hex, then a fog machine: `fog` is on the second alone and `uv` on the first. */
    private fun mixedGroup(): Fixtures = Fixtures().apply {
        register {
            val hex = addFixture(HexFixture(universe, "hex-1", "Hex 1", firstChannel = 1))
            val jett = addFixture(AdjFogFuryJettFixture.Mode7Ch(universe, "jett-1", "Jett 1", firstChannel = 13))
            createGroup<Fixture>("haze") { addSpread(listOf(hex, jett)) }
        }
    }

    @Test
    fun `a group row lands on the members that have its attribute and skips the rest`() {
        fun landed(attribute: String, value: String) = buildCueAssignmentsForCue(
            mixedGroup(),
            cueData(CueAttributeAssignmentDto(targetType = "group", targetKey = "haze", attribute = attribute, value = value)),
        ).map { it.targetKey }
        assertEquals(listOf("jett-1"), landed("fog", "180"), "the first member lacks it")
        assertEquals(listOf("hex-1"), landed("uv", "40"), "the last member lacks it")
        assertEquals(listOf("hex-1", "jett-1"), landed("dimmer", "90"))
        assertEquals(emptyList(), landed("nonsense", "1"))
    }
}
