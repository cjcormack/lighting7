package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.CompositionRule
import uk.me.cormack.lighting7.fixture.DmxFixture
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttribute
import uk.me.cormack.lighting7.fixture.FixtureType
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.PanTiltAxis
import uk.me.cormack.lighting7.fixture.attribute.Slider
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.dmx.MartinMac250Fixture
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P3 for stored positions: a `pos:` or `deg:` stored before fine existed lands the coarse bytes it
 * always did, and a cook moves coarse as it did, within one step where a fine row now crosses with
 * it at a partial amount. The `frozen*` functions are bc27013's resolver and cook, copied.
 */
class StoredPositionEquivalenceTest {

    private val universe = Universe(0, 0)

    private val heads: List<GroupableFixture> = listOf(
        TestCoarseHead(universe, "coarse", 1),
        MartinMac250Fixture.Mode4Ch(universe, "mac", "MAC", firstChannel = 10),
        TestPanFineHead(universe, "pan-fine", 30),
        TestRestrictedHead(universe, "restricted", 40),
    )

    // ─── (a) Resolver ───────────────────────────────────────────────────

    @Test
    fun `a whole pos lands the old coarse bytes with fine 0 on every head`() {
        val steps = (-128..127).map { it.toDouble() } + listOf(-200.0, 200.0)
        for (head in heads) {
            val p = head as WithPosition
            for (v in steps) {
                val pan = v
                val tilt = -v - 1
                val r = PaletteResolver.resolve(head, "position", PaletteIntent.Position(pan, tilt, PositionUnit.CENTRE), media = null)
                val old = CueAssignmentResolver.AttributeValue.Position(
                    frozenCentreToDmx(pan, p.pan as DmxSlider),
                    frozenCentreToDmx(tilt, p.tilt as DmxSlider),
                )
                assertEquals(old, r.value, "${head.targetKey} pos:$pan,$tilt")
                val fine = r.fine
                if (PositionFine.namesOf(head).isEmpty()) {
                    assertNull(fine, head.targetKey)
                } else {
                    assertEquals(old, fine?.position, "${head.targetKey} pos:$pan,$tilt fine.position")
                    for ((name, byte) in fine!!.fines) assertEquals(0u.toUByte(), byte.value, "${head.targetKey} pos:$pan,$tilt $name")
                }
            }
        }
    }

    @Test
    fun `a deg lands the old coarse bytes and writes no fine`() {
        val degrees = generateSequence(-60.0) { it + 3.25 }.takeWhile { it <= 600.0 }.toList()
        for (head in heads) {
            val p = head as WithPosition
            val catalogue = (head as Fixture).fixtureAttributes
            val panAttr = catalogue.first { it.category == AttributeCategory.PAN }
            val tiltAttr = catalogue.first { it.category == AttributeCategory.TILT }
            for (d in degrees) {
                val tilt = 300.0 - d / 2
                val r = PaletteResolver.resolve(head, "position", PaletteIntent.Position(d, tilt, PositionUnit.DEGREES), media = null)
                val old = CueAssignmentResolver.AttributeValue.Position(
                    frozenDegreesToDmx(d, panAttr.degMin!!, panAttr.degMax!!, panAttr.inverted, p.pan as DmxSlider),
                    frozenDegreesToDmx(tilt, tiltAttr.degMin!!, tiltAttr.degMax!!, tiltAttr.inverted, p.tilt as DmxSlider),
                )
                assertEquals(old, r.value, "${head.targetKey} deg:$d,$tilt")
                assertNull(r.fine, "${head.targetKey} deg:$d,$tilt")
            }
        }
    }

    // ─── (c) Read-back ──────────────────────────────────────────────────

    @Test
    fun `reading coarse bytes back without fine gives the old whole steps`() {
        for (head in heads.filter { it.targetKey == "mac" || it.targetKey == "restricted" }) {
            val p = head as WithPosition
            for (dmx in 0..255) {
                val tilt = 255 - dmx
                val intent = PaletteResolver.centreIntentOf(
                    head, CueAssignmentResolver.AttributeValue.Position(dmx.toUByte(), tilt.toUByte()),
                )
                assertEquals(
                    PaletteIntent.Position(
                        frozenDmxToCentre(dmx, p.pan as DmxSlider).toDouble(),
                        frozenDmxToCentre(tilt, p.tilt as DmxSlider).toDouble(),
                        PositionUnit.CENTRE,
                    ),
                    intent,
                    "${head.targetKey} $dmx,$tilt",
                )
            }
        }
    }

    // ─── (b) Cook ───────────────────────────────────────────────────────

    private val coarseGrid = listOf(0, 1, 127, 128, 254, 255)
    private val fineGrid: List<Int?> = listOf(null, 0, 1, 128, 255)
    private val amounts = listOf(0.0, 0.25, 0.5, 0.75, 0.999, 1.0)

    private fun cookRig(): Fixtures = Fixtures().also { f ->
        f.register {
            val mac = addFixture(MartinMac250Fixture.Mode4Ch(universe, "mac", "MAC", firstChannel = 10))
            addFixture(TestPanFineHead(universe, "pan-fine", 30))
            createGroup<MartinMac250Fixture.Mode4Ch>("macs") { addSpread(listOf(mac)) }
        }
    }

    private fun look(name: String, rows: List<LookRowEntry>) = LookSnapshot(
        lookId = name.hashCode(),
        lookUuid = UUID.nameUUIDFromBytes(name.toByteArray()),
        name = name,
        rows = rows,
        effects = emptyList(),
    )

    private fun aimRows(target: TargetRef, head: String, pan: Int, tilt: Int, panFine: Int?, tiltFine: Int?): List<LookRowEntry> =
        listOfNotNull(
            LookRowEntry(target, "position", "$pan,$tilt"),
            panFine?.let { LookRowEntry(target, "panFine", "$it") },
            tiltFine?.takeIf { head == "mac" }?.let { LookRowEntry(target, "tiltFine", "$it") },
        )

    private fun cookPosition(
        fixtures: Fixtures,
        base: LookSnapshot,
        top: LookSnapshot,
        mode: BlendMode,
        amount: Double,
        head: String,
        localRows: List<CueAssignmentResolver.Assignment> = emptyList(),
    ): Map<String, CueAssignmentResolver.AttributeValue> {
        val byUuid = listOf(base, top).associateBy { it.lookUuid }
        return CueComposer.cook(
            fixtures = fixtures,
            cueId = 1,
            priority = 3_002_001,
            layers = listOf(
                CookLayer(source = LayerSource.look(base.lookId, base.lookUuid, base.name), sortOrder = 0, layerId = 1),
                CookLayer(
                    source = LayerSource.look(top.lookId, top.lookUuid, top.name), sortOrder = 1, layerId = 2,
                    blendMode = mode.name, amount = amount,
                ),
            ),
            localRows = localRows,
            resolveLook = { byUuid[it] },
            resolvePalette = { null },
        ).rows.filter { it.targetKey == head }.associate { it.attribute to it.value }
    }

    @Test
    fun `a cook moves coarse as before, within one step where a fine row crosses at a partial amount`() {
        val fixtures = cookRig()
        val origins = listOf("mac" to false, "mac" to true, "pan-fine" to false)
        var checked = 0
        var moved = 0
        for (below in coarseGrid) for (incoming in coarseGrid) for (fb in fineGrid) for (fi in fineGrid) for (amount in amounts)
        for (mode in BlendMode.entries) for ((head, group) in origins) {
            val target = if (group) TargetRef.Group("macs") else TargetRef.Fixture(head)
            val base = look("base", aimRows(TargetRef.Fixture(head), head, below, 255 - below, fb, fb))
            val top = look("top", aimRows(target, head, incoming, 255 - incoming, fi, fi))
            val got = cookPosition(fixtures, base, top, mode, amount, head)["position"] as CueAssignmentResolver.AttributeValue.Position
            val old = frozenBlend(
                CueAssignmentResolver.AttributeValue.Position(below.toUByte(), (255 - below).toUByte()),
                CueAssignmentResolver.AttributeValue.Position(incoming.toUByte(), (255 - incoming).toUByte()),
                mode, amount,
            ) as CueAssignmentResolver.AttributeValue.Position
            val tiltHasFine = head == "mac"
            fun check(axis: String, new: UByte, was: UByte, hasFine: Boolean) {
                val where = "$head $axis below=$below/$fb incoming=$incoming/$fi $mode $amount group=$group"
                if (!hasFine || amount >= 1.0) {
                    assertEquals(was, new, where)
                } else {
                    assertTrue(abs(new.toInt() - was.toInt()) <= 1, "$where: old $was new $new")
                    if (new != was) moved++
                }
                checked++
            }
            val fineEither = fb != null || fi != null
            check("pan", got.pan, old.pan, fineEither)
            check("tilt", got.tilt, old.tilt, fineEither && tiltHasFine)
        }
        assertTrue(checked > 10_000, "checked $checked")
        assertTrue(moved > 0, "the 16-bit lerp moves some coarse bytes by one")
    }

    @Test
    fun `a local coarse-only row over a layer's fine keeps its coarse and zeroes the fine`() {
        val fixtures = cookRig()
        for (local in coarseGrid) for (fine in fineGrid.filterNotNull()) for (group in listOf(true, false)) {
            val target = if (group) TargetRef.Group("macs") else TargetRef.Fixture("mac")
            val base = look("base", aimRows(target, "mac", 40, 200, fine, fine))
            val top = look("top", aimRows(target, "mac", 41, 199, fine, fine))
            val row = CueAssignmentResolver.Assignment(
                cueId = 1,
                priority = 3_002_001,
                fadeWeight = 1.0,
                targetKey = "mac",
                targetIsGroup = false,
                attribute = "position",
                category = AttributeCategory.PAN,
                compositionOverride = CompositionRule.UNSET,
                value = CueAssignmentResolver.AttributeValue.Position(local.toUByte(), (255 - local).toUByte()),
            )
            val got = cookPosition(fixtures, base, top, BlendMode.OVERRIDE, 0.5, "mac", listOf(row))
            val where = "local=$local fine=$fine group=$group"
            assertEquals(row.value, got["position"], where)
            assertEquals(CueAssignmentResolver.AttributeValue.Slider(0u), got["panFine"], where)
            assertEquals(CueAssignmentResolver.AttributeValue.Slider(0u), got["tiltFine"], where)
        }
    }

    // ─── bc27013, frozen ────────────────────────────────────────────────

    private fun frozenCentreToDmx(value: Double, slider: DmxSlider): UByte {
        val clamped = value.coerceIn(-128.0, 127.0)
        val min = slider.min.toInt()
        val max = slider.max.toInt()
        val fraction = (clamped - -128) / (127 - -128)
        return (min + fraction * (max - min)).roundToInt().coerceIn(min, max).toUByte()
    }

    private fun frozenDmxToCentre(dmx: Int, slider: DmxSlider): Int {
        val min = slider.min.toInt()
        val max = slider.max.toInt()
        if (max <= min) return 0
        val fraction = ((dmx - min).toDouble() / (max - min)).coerceIn(0.0, 1.0)
        return (-128 + fraction * (127 - -128)).roundToInt().coerceIn(-128, 127)
    }

    private fun frozenDegreesToDmx(degrees: Double, degMin: Double, degMax: Double, inverted: Boolean, slider: DmxSlider): UByte {
        val clamped = degrees.coerceIn(minOf(degMin, degMax), maxOf(degMin, degMax))
        val fraction = (clamped - degMin) / (degMax - degMin)
        val effective = if (inverted) 1.0 - fraction else fraction
        val min = slider.min.toInt()
        val max = slider.max.toInt()
        return (min + effective * (max - min)).roundToInt().coerceIn(min, max).toUByte()
    }

    /** bc27013's `blend` for a Position over a Position: `combine` is the incoming, `mix` lerps each byte. */
    private fun frozenBlend(
        below: CueAssignmentResolver.AttributeValue.Position,
        incoming: CueAssignmentResolver.AttributeValue.Position,
        mode: BlendMode,
        amount: Double,
    ): CueAssignmentResolver.AttributeValue {
        val combined = frozenCombine(below, incoming, mode)
        return frozenMix(below, combined, amount)
    }

    private fun frozenCombine(
        base: CueAssignmentResolver.AttributeValue,
        incoming: CueAssignmentResolver.AttributeValue,
        mode: BlendMode,
    ): CueAssignmentResolver.AttributeValue {
        if (mode == BlendMode.OVERRIDE) return incoming
        fun scalar(a: Int, b: Int): Int = when (mode) {
            BlendMode.MAX -> maxOf(a, b)
            BlendMode.MIN -> minOf(a, b)
            BlendMode.MULTIPLY -> a * b / 255
            BlendMode.ADDITIVE -> a + b
            BlendMode.OVERRIDE -> b
        }.coerceIn(0, 255)
        return when (incoming) {
            is CueAssignmentResolver.AttributeValue.Slider -> CueAssignmentResolver.AttributeValue.Slider(
                scalar((base as CueAssignmentResolver.AttributeValue.Slider).value.toInt(), incoming.value.toInt()).toUByte(),
            )
            is CueAssignmentResolver.AttributeValue.Position -> incoming
            else -> error("not frozen: $incoming")
        }
    }

    private fun frozenMix(
        base: CueAssignmentResolver.AttributeValue,
        combined: CueAssignmentResolver.AttributeValue,
        amount: Double,
    ): CueAssignmentResolver.AttributeValue {
        if (amount >= 1.0) return combined
        fun lerp(a: Int, b: Int): Int = (a + (b - a) * amount).toInt().coerceIn(0, 255)
        return when (combined) {
            is CueAssignmentResolver.AttributeValue.Slider -> CueAssignmentResolver.AttributeValue.Slider(
                lerp((base as CueAssignmentResolver.AttributeValue.Slider).value.toInt(), combined.value.toInt()).toUByte(),
            )
            is CueAssignmentResolver.AttributeValue.Position -> {
                val a = base as CueAssignmentResolver.AttributeValue.Position
                CueAssignmentResolver.AttributeValue.Position(
                    lerp(a.pan.toInt(), combined.pan.toInt()).toUByte(),
                    lerp(a.tilt.toInt(), combined.tilt.toInt()).toUByte(),
                )
            }
            else -> error("not frozen: $combined")
        }
    }
}

/** A mover with no fine channel. */
@FixtureType("test-coarse-head")
internal class TestCoarseHead(
    universe: Universe,
    key: String,
    firstChannel: Int,
    private val transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, 2, key, key), WithPosition {
    override fun withTransaction(transaction: ControllerTransaction) = TestCoarseHead(universe, key, firstChannel, transaction)

    @FixtureAttribute("Pan", category = AttributeCategory.PAN, axis = PanTiltAxis.PAN, degMin = 0.0, degMax = 540.0)
    override val pan: Slider = DmxSlider(transaction, universe, firstChannel)

    @FixtureAttribute("Tilt", category = AttributeCategory.TILT, axis = PanTiltAxis.TILT, degMin = 0.0, degMax = 270.0, inverted = true)
    override val tilt: Slider = DmxSlider(transaction, universe, firstChannel + 1)
}

/** A mover with fine pan and coarse-only tilt. */
@FixtureType("test-pan-fine-head")
internal class TestPanFineHead(
    universe: Universe,
    key: String,
    firstChannel: Int,
    private val transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, 3, key, key), WithPosition {
    override fun withTransaction(transaction: ControllerTransaction) = TestPanFineHead(universe, key, firstChannel, transaction)

    @FixtureAttribute("Pan", category = AttributeCategory.PAN, axis = PanTiltAxis.PAN, degMin = -270.0, degMax = 270.0)
    override val pan: Slider = DmxSlider(transaction, universe, firstChannel)

    @FixtureAttribute("Pan (fine)", category = AttributeCategory.PAN_FINE)
    val panFine: Slider = DmxSlider(transaction, universe, firstChannel + 1)

    @FixtureAttribute("Tilt", category = AttributeCategory.TILT, axis = PanTiltAxis.TILT, degMin = 0.0, degMax = 180.0)
    override val tilt: Slider = DmxSlider(transaction, universe, firstChannel + 2)
}

/** A mover whose coarse pan and tilt reach only part of 0–255, with fine on both. */
@FixtureType("test-restricted-head")
internal class TestRestrictedHead(
    universe: Universe,
    key: String,
    firstChannel: Int,
    private val transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, 4, key, key), WithPosition {
    override fun withTransaction(transaction: ControllerTransaction) = TestRestrictedHead(universe, key, firstChannel, transaction)

    @FixtureAttribute("Pan", category = AttributeCategory.PAN, axis = PanTiltAxis.PAN, degMin = 0.0, degMax = 360.0)
    override val pan: Slider = DmxSlider(transaction, universe, firstChannel, min = 20u, max = 230u)

    @FixtureAttribute("Pan (fine)", category = AttributeCategory.PAN_FINE)
    val panFine: Slider = DmxSlider(transaction, universe, firstChannel + 1)

    @FixtureAttribute("Tilt", category = AttributeCategory.TILT, axis = PanTiltAxis.TILT, degMin = 0.0, degMax = 200.0)
    override val tilt: Slider = DmxSlider(transaction, universe, firstChannel + 2, min = 7u, max = 249u)

    @FixtureAttribute("Tilt (fine)", category = AttributeCategory.TILT_FINE)
    val tiltFine: Slider = DmxSlider(transaction, universe, firstChannel + 3)
}
