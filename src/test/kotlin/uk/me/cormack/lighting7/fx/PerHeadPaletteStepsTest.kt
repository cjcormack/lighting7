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
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.fixture.dmx.SlenderBeamBarQuadFixture
import uk.me.cormack.lighting7.fixture.dmx.VarytecEasymoveXl60SpotFixture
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Palette Steps through palettes bound to fixtures and groups: each head takes its own row, else the
 * palette's deferred one, else holds what is underneath for that step — the row a press would land.
 *
 * The rig: four Varytec spots, `s1`–`s4`, pan and tilt on channels 20n+1 and 20n+2, and the group
 * `left` of `s1` and `s2`; [mixedRig] adds a hex (RGB, amber, white) and a four-head beam bar.
 */
class PerHeadPaletteStepsTest {

    private val universe = Universe(0, 0)

    private class Rig(val fixtures: Fixtures) {
        val tx = ControllerTransaction(fixtures.controllers)
        fun head(key: String): GroupableFixture = fixtures.withTransaction(tx).untypedGroupableFixture(key)
        fun at(channel: Int): Int = tx.getValue(Universe(0, 0), channel).toInt()
        fun position(n: Int): Pair<Int, Int> = at(20 * (n - 1) + 1) to at(20 * (n - 1) + 2)
    }

    private fun rig(): Rig {
        val fixtures = Fixtures()
        fixtures.register {
            addController(MockDmxController(universe))
            val heads = (1..4).map { n ->
                addFixture(VarytecEasymoveXl60SpotFixture.Mode11Ch(universe, "s$n", "Spot $n", 20 * (n - 1) + 1))
            }
            createGroup<GroupableFixture>("left") {
                add(heads[0])
                add(heads[1])
            }
        }
        return Rig(fixtures)
    }

    private fun intent(raw: String): PaletteIntent = assertNotNull(parsePaletteIntent(raw), raw)

    private fun palette(name: String, vararg rows: PaletteRowEntry) = PaletteSnapshot(
        paletteId = 1,
        paletteUuid = UUID.nameUUIDFromBytes(name.toByteArray()),
        name = name,
        fadeDurationMs = null,
        rows = rows.toList(),
    )

    private fun fixtureRow(key: String, value: String) = PaletteRowEntry(TargetRef.Fixture(key), "position", value)

    private fun stepsOf(rig: Rig, vararg palettes: PaletteSnapshot): PaletteStepList {
        val byUuid = palettes.associateBy { it.paletteUuid }
        val source = PaletteSource(PaletteRegistry { byUuid[it] }, rig.fixtures)
        val steps = palettes.map { assertNotNull(source.paletteStep(serializePaletteColourRef(it.paletteUuid)), it.name) }
        return PaletteStepList(steps, rig.fixtures)
    }

    private fun Rig.apply(n: Int, steps: StepList, index: Int) =
        PositionTarget(FxTargetRef.fixture("s$n")).applyValueToFixture(head("s$n"), FxOutput.Steps(index, index, 0.0, steps), BlendMode.OVERRIDE)

    @Test
    fun `four heads step through three per-head position palettes, each on its own row`() {
        val rig = rig()
        val aims = (1..3).map { p ->
            palette("Letter $p", *(1..4).map { n -> fixtureRow("s$n", "pos:${10 * p + n},${-10 * p - n}") }.toTypedArray())
        }
        val steps = stepsOf(rig, *aims.toTypedArray())
        for (index in 0..2) {
            for (n in 1..4) rig.apply(n, steps, index)
            val p = index + 1
            assertEquals(
                (1..4).map { n -> 128 + 10 * p + n to 128 - 10 * p - n },
                (1..4).map(rig::position),
                "step $p lands each head on its own row",
            )
        }
    }

    @Test
    fun `a head the bound rows miss takes the palette's deferred row`() {
        val rig = rig()
        val split = palette(
            "Split",
            PaletteRowEntry(TargetRef.Group("left"), "position", "pos:-40,20"),
            PaletteRowEntry(null, "position", "pos:40,-20"),
        )
        val other = palette("Centre", PaletteRowEntry(null, "position", "pos:0,0"))
        val steps = stepsOf(rig, split, other)
        for (n in 1..4) rig.apply(n, steps, 0)
        assertEquals(listOf(88 to 148, 88 to 148, 168 to 108, 168 to 108), (1..4).map(rig::position))
    }

    @Test
    fun `a head with neither its own row nor a deferred one holds what is underneath`() {
        val rig = rig()
        val aimed = palette("Aimed", fixtureRow("s1", "pos:-40,20"))
        val centre = palette("Centre", PaletteRowEntry(null, "position", "pos:0,0"))
        val steps = stepsOf(rig, aimed, centre)

        rig.apply(2, steps, 1)
        assertEquals(128 to 128, rig.position(2))
        rig.apply(2, steps, 0)
        assertEquals(128 to 128, rig.position(2), "the first step names no row for s2, so the second's stands")
        assertNull(steps.valueFor(0, rig.head("s2"), "position"))
        rig.apply(1, steps, 0)
        assertEquals(88 to 148, rig.position(1))
    }

    @Test
    fun `a group's members are read again when the rig changes`() {
        val rig = rig()
        val left = palette("Left", PaletteRowEntry(TargetRef.Group("left"), "position", "pos:-40,20"))
        val centre = palette("Centre", PaletteRowEntry(null, "position", "pos:0,0"))
        val steps = stepsOf(rig, left, centre)
        assertNull(steps.valueFor(0, rig.head("s3"), "position"), "s3 is not in left")

        rig.fixtures.register(removeUnused = false) {
            createGroup<GroupableFixture>("left") { add(rig.fixtures.untypedGroupableFixture("s3")) }
        }
        assertNotNull(steps.valueFor(0, rig.head("s3"), "position"), "left now holds s3")
    }

    @Test
    fun `a palette with bound rows is one family with the property they name`() {
        val rig = rig()
        val aimed = palette("Aimed", fixtureRow("s1", "pos:-40,20"))
        val centre = palette("Centre", PaletteRowEntry(null, "position", "pos:0,0"))
        val shape = paletteStepsShape(stepsOf(rig, aimed, centre).steps).getOrThrow()
        assertEquals(PaletteStepsShape(AttributeFamily.POSITION, "position", "position"), shape)
    }

    private fun mixedRig(): Rig {
        val fixtures = Fixtures()
        fixtures.register {
            addController(MockDmxController(universe))
            addFixture(HexFixture(universe, "hex", "Hex", 1))
            addFixture(SlenderBeamBarQuadFixture.Mode12Ch(universe, "bar", "Bar", 20))
        }
        return Rig(fixtures)
    }

    @Test
    fun `a bound emitter row leaves the generic hex to a step, as it does to a press`() {
        val rig = mixedRig()
        val warm = palette(
            "Warm",
            PaletteRowEntry(null, "rgbColour", "#FF0000;policy=rgbonly"),
            PaletteRowEntry(TargetRef.Fixture("hex"), "amber", "dmx:180"),
        )
        val steps = stepsOf(rig, warm, palette("Blue", PaletteRowEntry(null, "rgbColour", "#0000FF;policy=rgbonly")))
        val hex = rig.head("hex")
        val colour = assertNotNull(steps.colourFor(0, hex))

        val press = { attribute: String -> PaletteReferences.resolveOn(rig.fixtures, hex, attribute, warm).value }
        assertEquals(press("rgbColour"), CueAssignmentResolver.AttributeValue.Colour(assertNotNull(colour.rgb)))
        assertEquals(press("amber"), CueAssignmentResolver.AttributeValue.Slider(assertNotNull(colour.amber)))
    }

    @Test
    fun `of two bound rows reaching a head, a step takes the one the head supports, as a press does`() {
        val rig = mixedRig()
        val cell = (rig.fixtures.untypedFixture("bar") as MultiElementFixture<*>).elements[0].targetKey
        val aim = palette(
            "Aim",
            PaletteRowEntry(TargetRef.Fixture("bar"), "position", "deg:270,128"),
            PaletteRowEntry(TargetRef.Fixture(cell), "position", "pos:-40,20"),
        )
        val steps = stepsOf(rig, aim, palette("Centre", PaletteRowEntry(null, "position", "pos:0,0")))
        val head = rig.head(cell)
        val pressed = assertNotNull(PaletteReferences.resolveOn(rig.fixtures, head, "position", aim).value, "a cell has no degree range")
        assertEquals(pressed, steps.valueFor(0, head, "position"))
    }

    @Test
    fun `a group's row reaches the cells of a member it fans onto, as it does a press`() {
        val rig = mixedRig()
        rig.fixtures.register(removeUnused = false) {
            createGroup<GroupableFixture>("bars") { add(rig.fixtures.untypedGroupableFixture("bar")) }
        }
        val cell = rig.head((rig.fixtures.untypedFixture("bar") as MultiElementFixture<*>).elements[0].targetKey)
        val aim = palette("Aim", PaletteRowEntry(TargetRef.Group("bars"), "position", "pos:-40,20"))
        val steps = stepsOf(rig, aim, palette("Centre", PaletteRowEntry(null, "position", "pos:0,0")))

        val pressed = assertNotNull(PaletteReferences.resolveOn(rig.fixtures, cell, "position", aim).value, "the bar has no pan")
        assertEquals(pressed, steps.valueFor(0, cell, "position"))
    }

    @Test
    fun `a media edit moves which heads a bound row reaches`() {
        val fixtures = Fixtures()
        fixtures.register {
            addController(MockDmxController(universe))
            addFixture(ScrollBar(universe, "scroll", 1))
        }
        val rig = Rig(fixtures)
        val blue = palette(
            "Blue",
            PaletteRowEntry(TargetRef.Fixture("scroll"), "rgbColour", "#0000FF;policy=rgbonly"),
            PaletteRowEntry(null, "rgbColour", "#00FF00;policy=rgbonly"),
        )
        val steps = stepsOf(rig, blue, palette("Red", PaletteRowEntry(null, "rgbColour", "#FF0000;policy=rgbonly")))
        val cellKey = (fixtures.untypedFixture("scroll") as MultiElementFixture<*>).elements[0].targetKey
        fun stepped() = steps.colourFor(0, rig.head(cellKey))?.rgb?.let(CueAssignmentResolver.AttributeValue::Colour)
        fun pressed() = PaletteReferences.resolveOn(fixtures, rig.head(cellKey), "rgbColour", blue).value

        val before = assertNotNull(stepped(), "the scroller has colour, so the cell takes the deferred row")
        assertEquals(pressed(), before)

        val gobos = FittedSlot(gobo = "dots")
        fixtures.setPatchMetadata(
            "scroll",
            Fixtures.FixturePatchMetadata(gelCode = null, media = FittedMedia(mapOf("scroller" to mapOf("OPEN" to gobos, "RED" to gobos)))),
        )
        val after = assertNotNull(stepped(), "with no colour left in the scroller the row fans to its cells")
        assertEquals(pressed(), after)
        assertNotEquals(before, after)
    }

    @Test
    fun `an FX palette or an empty one is still no step`() {
        val rig = rig()
        val empty = palette("Emptied")
        val orbit = palette("Orbit").copy(
            effect = StoredFx(
                fxType = "Circle", family = "position", attribute = null,
                cycle = 4.0, blendMode = "OVERRIDE", order = "NORMAL", phaseOffset = 0.0,
                elementMode = null, elementFilter = null, timing = null, parameters = emptyMap(),
                speedMasterUuid = null, rateSpeedMasterUuid = null,
            ),
        )
        val source = PaletteSource(PaletteRegistry { listOf(empty, orbit).associateBy { p -> p.paletteUuid }[it] }, rig.fixtures)
        assertNull(source.paletteStep(serializePaletteColourRef(empty.paletteUuid)))
        assertNull(source.paletteStep(serializePaletteColourRef(orbit.paletteUuid)))
    }

    /** [PaletteSource.paletteStep] as an older desk applies it, frozen: generic value palettes only. */
    private fun olderDeskStep(snapshot: PaletteSnapshot): PaletteStep? {
        if (snapshot.effect != null || snapshot.rows.isEmpty() || snapshot.rows.any { !it.isDeferred }) return null
        return PaletteStep(snapshot.paletteUuid, snapshot.name, snapshot.rows.map { it.attribute to intent(it.value) })
    }

    @Test
    fun `an older desk drops a bound palette from the steps and keeps a generic one`() {
        val aimed = palette("Aimed", fixtureRow("s1", "pos:-40,20"), PaletteRowEntry(null, "position", "pos:0,0"))
        val centre = palette("Centre", PaletteRowEntry(null, "position", "pos:0,0"))
        assertNull(olderDeskStep(aimed))
        assertEquals(PaletteStep(centre.paletteUuid, "Centre", listOf("position" to intent("pos:0,0"))), olderDeskStep(centre))
    }

    /** A scroller on the parent and two RGB cells after it. Test-only, so no patch names it. */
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
}
