package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.DmxFixture
import uk.me.cormack.lighting7.fixture.FixtureAttribute
import uk.me.cormack.lighting7.fixture.FixtureType
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.DmxColour
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureColourSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.Fusion100SpotMkIIFixture
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.fixture.dmx.SlenderBeamBarQuadFixture
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.fixture.media.FittedMedia
import uk.me.cormack.lighting7.fixture.media.FittedSlot
import uk.me.cormack.lighting7.fixture.trait.WithColour
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Palette Steps through per-fixture palettes: each head takes its own bound row, else the palette's
 * deferred row, else holds what is underneath for that step.
 *
 * The rig: four Fusion spots at 1, 11, 21 and 31 (pan, tilt at their first two channels), two hexes
 * at 41 and 51 (RGB at the next three), a Slender Beam bar at 61 in group `bars` (head 0's pan and
 * tilt at 61 and 62) and a [ScrollBar] at 81. `pos:x,y` lands at `128 + x, 128 + y`.
 */
class PaletteStepsPerHeadTest {

    private val universe = Universe(0, 0)
    private val spots = listOf("s1" to 1, "s2" to 11, "s3" to 21, "s4" to 31)

    private class Rig(val fixtures: Fixtures) {
        val tx = ControllerTransaction(fixtures.controllers)
        fun head(key: String): GroupableFixture = fixtures.withTransaction(tx).untypedGroupableFixture(key)
        fun at(channel: Int): Int = tx.getValue(Universe(0, 0), channel).toInt()
    }

    private fun rig(front: List<String> = listOf("s1", "s2")): Rig {
        val fixtures = Fixtures()
        register(fixtures, front)
        return Rig(fixtures)
    }

    private fun register(fixtures: Fixtures, front: List<String>) {
        fixtures.register {
            addController(MockDmxController(universe))
            val heads = spots.associate { (key, at) -> key to addFixture(Fusion100SpotMkIIFixture.Mode8Ch(universe, key, key, at)) }
            addFixture(HexFixture(universe, "h1", "h1", 41))
            addFixture(HexFixture(universe, "h2", "h2", 51))
            val bar = addFixture(SlenderBeamBarQuadFixture.Mode12Ch(universe, "bar", "bar", 61))
            addFixture(ScrollBar(universe, "scroll", 81))
            createGroup<GroupableFixture>("front") { addSpread(front.map { heads.getValue(it) }) }
            createGroup<GroupableFixture>("bars") { addSpread(listOf(bar)) }
        }
    }

    private data class Row(val target: TargetRef?, val attribute: String, val value: String)

    private fun fixtureRow(key: String, attribute: String, value: String) = Row(TargetRef.Fixture(key), attribute, value)
    private fun groupRow(key: String, attribute: String, value: String) = Row(TargetRef.Group(key), attribute, value)
    private fun deferredRow(attribute: String, value: String) = Row(null, attribute, value)

    private fun palette(name: String, vararg rows: Row, effect: StoredFx? = null) = PaletteSnapshot(
        paletteId = 1,
        paletteUuid = UUID.nameUUIDFromBytes(name.toByteArray()),
        name = name,
        fadeDurationMs = null,
        rows = rows.map { PaletteRowEntry(it.target, it.attribute, it.value) },
        effect = effect,
    )

    private fun templates(rig: Rig, vararg palettes: PaletteSnapshot): PaletteRegistry {
        val byUuid = palettes.associateBy { it.paletteUuid }
        return PaletteRegistry(fixtures = { rig.fixtures }) { byUuid[it] }
    }

    private fun refs(vararg palettes: PaletteSnapshot) = palettes.joinToString(",") { serializePaletteColourRef(it.paletteUuid) }

    private fun steps(templates: PaletteRegistry, vararg palettes: PaletteSnapshot): Fx =
        registry.createFxWithPalettes(templates, PALETTE_STEPS_ID, mapOf("palettes" to refs(*palettes), "fadeRatio" to "0"))

    /** The middle of step [index] of [count]. */
    private fun phaseOf(index: Int, count: Int) = (index + 0.5) / count

    private fun Rig.position(key: String, output: FxOutput) =
        PositionTarget(FxTargetRef.fixture(key)).applyValueToFixture(head(key), output, BlendMode.OVERRIDE)

    private fun Rig.spotAt(key: String): Pair<Int, Int> {
        val at = spots.first { it.first == key }.second
        return at(at) to at(at + 1)
    }

    @Test
    fun `four heads step through three per-head position palettes, each on its own row`() {
        val rig = rig()
        val palettes = (0 until 3).map { step ->
            palette(
                "Letter $step",
                *spots.mapIndexed { i, (key, _) -> fixtureRow(key, "position", "pos:${10 * i + step},${-(10 * i + step)}") }.toTypedArray(),
            )
        }.toTypedArray()
        val effect = steps(templates(rig, *palettes), *palettes)

        for (step in 0 until 3) {
            val output = effect.calculate(phaseOf(step, 3))
            spots.forEach { (key, _) -> rig.position(key, output) }
            spots.forEachIndexed { i, (key, _) ->
                val offset = 10 * i + step
                assertEquals(128 + offset to 128 - offset, rig.spotAt(key), "$key on step $step takes its own row")
            }
        }
    }

    @Test
    fun `a head outside the bound rows takes the palette's deferred row`() {
        val rig = rig()
        val aimed = palette("Aimed", groupRow("front", "position", "pos:-64,32"), deferredRow("position", "pos:20,-20"))
        val home = palette("Home", deferredRow("position", "pos:0,0"))
        val output = steps(templates(rig, aimed, home), aimed, home).calculate(phaseOf(0, 2))

        listOf("s1", "s2", "s3").forEach { rig.position(it, output) }

        assertEquals(64 to 160, rig.spotAt("s1"), "the front group's row reaches its members")
        assertEquals(64 to 160, rig.spotAt("s2"))
        assertEquals(148 to 108, rig.spotAt("s3"), "s3 is in no bound row, so it takes the deferred one")
    }

    @Test
    fun `a head with neither a bound nor a deferred row holds what is underneath for that step`() {
        val rig = rig()
        rig.tx.setValue(universe, 31, 7u)
        rig.tx.setValue(universe, 32, 9u)
        val aimed = palette("Aimed", fixtureRow("s1", "position", "pos:-64,32"))
        val home = palette("Home", deferredRow("position", "pos:0,0"))
        val effect = steps(templates(rig, aimed, home), aimed, home)

        rig.position("s4", effect.calculate(phaseOf(0, 2)))
        assertEquals(7 to 9, rig.spotAt("s4"), "s4 has no row in Aimed")

        rig.position("s4", effect.calculate(phaseOf(1, 2)))
        assertEquals(128 to 128, rig.spotAt("s4"), "and is still a member of the steps, taking Home on the next")
    }

    @Test
    fun `a colour step is each head's own colour family`() {
        val rig = rig()
        val split = palette(
            "Split",
            fixtureRow("h1", "rgbColour", "#FF0000;policy=rgbonly"),
            fixtureRow("h2", "rgbColour", "#0000FF;policy=rgbonly"),
        )
        val green = palette("Green", deferredRow("rgbColour", "#00FF00;policy=rgbonly"))
        val output = steps(templates(rig, split, green), split, green).calculate(phaseOf(0, 2))

        for (key in listOf("h1", "h2")) {
            ColourTarget(FxTargetRef.fixture(key)).applyValueToFixture(rig.head(key), output, BlendMode.OVERRIDE)
        }

        assertEquals(listOf(255, 0, 0), listOf(42, 43, 44).map(rig::at))
        assertEquals(listOf(0, 0, 255), listOf(52, 53, 54).map(rig::at))
    }

    @Test
    fun `a colour step takes the deferred hex where a head's own colour rows have none, as a press does`() {
        val rig = rig()
        val warm = palette("Warm", fixtureRow("h1", "white", "dmx:200"), deferredRow("rgbColour", "#FF0000;policy=rgbonly"))
        val green = palette("Green", deferredRow("rgbColour", "#00FF00;policy=rgbonly"))
        val output = steps(templates(rig, warm, green), warm, green).calculate(phaseOf(0, 2))

        ColourTarget(FxTargetRef.fixture("h1")).applyValueToFixture(rig.head("h1"), output, BlendMode.OVERRIDE)

        val pressed = PaletteReferences.resolveOn(rig.fixtures, rig.head("h1"), "rgbColour", warm).value
        assertEquals(CueAssignmentResolver.AttributeValue.Colour(parseExtendedColour("#FF0000")), pressed)
        assertEquals(listOf(255, 0, 0), listOf(42, 43, 44).map(rig::at), "the step lands the hex the press does")
    }

    @Test
    fun `a group's row reaches the cells of a member it fans onto`() {
        val rig = rig()
        val aimed = palette("Aimed", groupRow("bars", "position", "pos:-64,32"), deferredRow("position", "pos:20,-20"))
        val home = palette("Home", deferredRow("position", "pos:0,0"))
        val output = steps(templates(rig, aimed, home), aimed, home).calculate(phaseOf(0, 2))

        PositionTarget(FxTargetRef.fixture("bar.head-0")).applyValueToFixture(rig.head("bar.head-0"), output, BlendMode.OVERRIDE)

        assertEquals(64 to 160, rig.at(61) to rig.at(62), "the bar has no pan, so the group's row lands on its heads")
    }

    @Test
    fun `of two rows reaching a head, the step takes the one that resolves there, as a press does`() {
        val rig = rig()
        val aimed = palette("Aimed", groupRow("bars", "position", "deg:270,105"), fixtureRow("bar", "position", "pos:-64,32"))
        val home = palette("Home", deferredRow("position", "pos:0,0"))
        val output = steps(templates(rig, aimed, home), aimed, home).calculate(phaseOf(0, 2))
        val cell = rig.head("bar.head-0")

        PositionTarget(FxTargetRef.fixture("bar.head-0")).applyValueToFixture(cell, output, BlendMode.OVERRIDE)

        assertNotNull(PaletteReferences.resolveOn(rig.fixtures, cell, "position", aimed).value, "the press lands a row")
        assertEquals(64 to 160, rig.at(61) to rig.at(62), "a cell has no degree range, so it takes the bar's own row")
    }

    @Test
    fun `a media edit moves which heads a bound row reaches`() {
        val rig = rig()
        val blue = palette(
            "Blue",
            fixtureRow("scroll", "rgbColour", "#0000FF;policy=rgbonly"),
            deferredRow("rgbColour", "#00FF00;policy=rgbonly"),
        )
        val red = palette("Red", deferredRow("rgbColour", "#FF0000;policy=rgbonly"))
        val output = steps(templates(rig, blue, red), blue, red).calculate(phaseOf(0, 2))
        fun cell() = rig.head("scroll.element-0")
        fun apply() = ColourTarget(FxTargetRef.fixture("scroll.element-0")).applyValueToFixture(cell(), output, BlendMode.OVERRIDE)

        apply()
        assertEquals(listOf(0, 255, 0), listOf(82, 83, 84).map(rig::at), "the scroller has colour, so the row stays on it")

        val gobos = FittedSlot(gobo = "dots")
        rig.fixtures.setPatchMetadata(
            "scroll",
            Fixtures.FixturePatchMetadata(gelCode = null, media = FittedMedia(mapOf("scroller" to mapOf("OPEN" to gobos, "RED" to gobos)))),
        )
        apply()
        assertEquals(listOf(0, 0, 255), listOf(82, 83, 84).map(rig::at), "with no colour left in the scroller the row fans to its cells")
    }

    @Test
    fun `a group edit moves which heads a bound row reaches`() {
        val rig = rig(front = listOf("s1", "s2"))
        val aimed = palette("Aimed", groupRow("front", "position", "pos:-64,32"), deferredRow("position", "pos:20,-20"))
        val home = palette("Home", deferredRow("position", "pos:0,0"))
        val output = steps(templates(rig, aimed, home), aimed, home).calculate(phaseOf(0, 2))

        rig.position("s3", output)
        assertEquals(148 to 108, rig.spotAt("s3"))

        register(rig.fixtures, front = listOf("s2", "s3"))
        rig.position("s3", output)
        assertEquals(64 to 160, rig.spotAt("s3"), "s3 joined the front group, so its row reaches it now")
    }

    @Test
    fun `a step refuses an FX palette and an empty one, and keeps a bound one`() {
        val rig = rig()
        val aimed = palette("Aimed", fixtureRow("s1", "position", "pos:-64,32"))
        val empty = palette("Empty")
        val orbit = palette("Orbit", effect = StoredFx("Path", "position", "position", 1.0, "OVERRIDE", "NORMAL", 0.0, null, null, null, emptyMap(), null, null))
        val source = PaletteSource(templates(rig, aimed, empty, orbit))

        assertNotNull(source.paletteStep(serializePaletteColourRef(aimed.paletteUuid)))
        assertNull(source.paletteStep(serializePaletteColourRef(empty.paletteUuid)))
        assertNull(source.paletteStep(serializePaletteColourRef(orbit.paletteUuid)))
        val bound = source.paletteStepsOf(refs(aimed, aimed))
        assertEquals(
            PaletteStepsShape(AttributeFamily.POSITION, "position", "position"),
            paletteStepsShape(bound).getOrThrow(),
            "a palette of bound rows alone is in its rows' family",
        )
    }

    /**
     * A frozen copy of the parse before per-fixture steps, as an older desk runs it, drops a bound
     * palette from the steps, so a show stepping one plays there one step short.
     */
    @Test
    fun `an older desk's parse drops a bound palette from the steps`() {
        val aimed = palette("Aimed", fixtureRow("s1", "position", "pos:-64,32"))
        val home = palette("Home", deferredRow("position", "pos:0,0"))
        val centre = palette("Centre", deferredRow("position", "deg:270,105"))
        val byUuid = listOf(aimed, home, centre).associateBy { it.paletteUuid }

        fun olderDeskStep(raw: String): PaletteSnapshot? {
            val snapshot = parsePaletteColourRefUuid(raw)?.let(byUuid::get) ?: return null
            if (snapshot.effect != null || snapshot.rows.isEmpty() || snapshot.rows.any { !it.isDeferred }) return null
            return snapshot
        }

        val olderSteps = refs(home, aimed, centre).split(",").mapNotNull(::olderDeskStep)
        assertEquals(listOf("Home", "Centre"), olderSteps.map { it.name }, "the older desk steps the two generic palettes")
        val steps = PaletteSource(PaletteRegistry { byUuid[it] }).paletteStepsOf(refs(home, aimed, centre))
        assertEquals(listOf("Home", "Aimed", "Centre"), steps.map { it.name }, "this desk steps all three")
    }

    /** A scroller on the parent, and two RGB cells at the next six channels. Test-only, so no patch names it. */
    @FixtureType("test-scroll-bar")
    class ScrollBar(
        universe: Universe,
        key: String,
        firstChannel: Int,
        private val transaction: ControllerTransaction? = null,
    ) : DmxFixture(universe, firstChannel, 7, key, key), MultiElementFixture<ScrollBar.Cell> {
        enum class Frame(override val level: UByte, override val colourPreview: String?) : DmxFixtureColourSettingValue {
            OPEN(0u, "#FFFFFF"),
            RED(128u, "#FF0000"),
        }

        @FixtureAttribute("Scroller", category = AttributeCategory.COLOUR)
        val scroller = DmxFixtureSetting(transaction, universe, firstChannel, Frame.entries.toTypedArray())

        override fun withTransaction(transaction: ControllerTransaction): ScrollBar = ScrollBar(universe, key, firstChannel, transaction)

        override val elements: List<Cell> = (0 until 2).map { Cell(it, transaction, firstChannel + 1 + it * 3) }

        inner class Cell(
            override val elementIndex: Int,
            private val cellTransaction: ControllerTransaction?,
            private val cellFirstChannel: Int,
        ) : FixtureElement<ScrollBar>, WithColour {
            override val parentFixture: ScrollBar get() = this@ScrollBar

            @FixtureAttribute("RGB colour", category = AttributeCategory.COLOUR)
            override val rgbColour = DmxColour(cellTransaction, universe, cellFirstChannel, cellFirstChannel + 1, cellFirstChannel + 2)

            override fun withTransaction(transaction: ControllerTransaction): Cell = Cell(elementIndex, transaction, cellFirstChannel)
        }
    }

    private companion object {
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
    }
}
