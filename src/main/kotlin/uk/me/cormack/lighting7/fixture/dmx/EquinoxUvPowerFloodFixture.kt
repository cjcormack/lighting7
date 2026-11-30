package uk.me.cormack.lighting7.fixture.dmx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.*
import uk.me.cormack.lighting7.fixture.attribute.Slider
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.fixture.trait.WithDimmer
import uk.me.cormack.lighting7.fixture.trait.WithStrobe
import uk.me.cormack.lighting7.fixture.trait.WithUv

/**
 * Equinox UV Power Flood (EQLED029) — a UV flood with four rows of LEDs, in its one 8-channel mode.
 *
 * - Ch 1: master dimmer — the fixture's `dimmer`, and its `uv`.
 * - Ch 2: strobe, slow → fast.
 * - Ch 3: 0–125 auto, 126–255 sound active.
 * - Ch 4: program speed.
 * - Ch 5–8: rows 1–4, each a dimmer.
 *
 * The rows **rest at full** ([DmxSlider.rest]): with nothing holding them they sit at 255, so the
 * master alone lights the unit, and a chase down the rows is a dip from full. The manual's value
 * column for channels 6–8 (000–009, 010–099, 100–129) belongs to another table; every row is 0–255.
 */
@FixtureType(
    "equinox-uv-power-flood-8ch",
    manufacturer = "Equinox",
    model = "UV Power Flood",
    kind = FixtureKind.WASH,
    lengthM = 0.353,
    widthM = 0.122,
    heightM = 0.230,
    body = FixtureBody(BodyArchetype.FLOOD),
    fieldDeg = 60.0,
)
class EquinoxUvPowerFloodFixture(
    universe: Universe,
    key: String,
    fixtureName: String,
    firstChannel: Int,
    private val transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, 8, key, fixtureName),
    WithDimmer, WithUv, WithStrobe,
    MultiElementFixture<EquinoxUvPowerFloodFixture.Row> {

    private constructor(
        fixture: EquinoxUvPowerFloodFixture,
        transaction: ControllerTransaction,
    ) : this(
        fixture.universe,
        fixture.key,
        fixture.fixtureName,
        fixture.firstChannel,
        transaction,
    )

    override fun withTransaction(transaction: ControllerTransaction): EquinoxUvPowerFloodFixture =
        EquinoxUvPowerFloodFixture(this, transaction)

    /** Channel 3. Whether 0 hands the unit to DMX or runs its auto program is `FU-MANUAL-UVFLOOD-PROGRAM`. */
    enum class Program(override val level: UByte) : DmxFixtureSettingValue {
        AUTO(0u),
        SOUND_ACTIVE(126u),
    }

    /** One of the four rows (ch 5–8): a UV dimmer under the master. */
    inner class Row(
        override val elementIndex: Int,
        rowTransaction: ControllerTransaction?,
        private val channelNo: Int,
    ) : FixtureElement<EquinoxUvPowerFloodFixture>, WithDimmer {

        override val parentFixture: EquinoxUvPowerFloodFixture
            get() = this@EquinoxUvPowerFloodFixture

        override val elementKey: String
            get() = "${this@EquinoxUvPowerFloodFixture.key}.row-${elementIndex + 1}"

        @FixtureAttribute("Row dimmer", category = AttributeCategory.DIMMER)
        override val dimmer: Slider = DmxSlider(rowTransaction, universe, channelNo, rest = 255u)

        override fun withTransaction(transaction: ControllerTransaction): Row = Row(elementIndex, transaction, channelNo)

        override fun toString(): String = "Row($elementKey)"
    }

    // Its master is its UV intensity, so it is the fixture's DIMMER, as on `UVFixture`.
    @FixtureAttribute("Master dimmer", category = AttributeCategory.DIMMER)
    override val dimmer: Slider = DmxSlider(transaction, universe, firstChannel)

    override val uv: Slider
        get() = dimmer

    // Estimate: the manual says only "slow–fast"; 0–9 open and 10–255 strobing at 1–20 Hz are the
    // library's usual LED strobe. Checked on the rig by FU-MANUAL-S6-STROBE.
    @FixtureAttribute(
        category = AttributeCategory.STROBE,
        strobe = [
            StrobeBand(0, 9, StrobeKind.OPEN),
            StrobeBand(10, 255, StrobeKind.STROBE, hzMin = 1.0, hzMax = 20.0),
        ],
    )
    override val strobe = BandedStrobeChannel(
        transaction, universe, firstChannel + 1,
        strobeMin = STROBE_MIN, strobeMax = STROBE_MAX,
    )

    @FixtureAttribute("Program", category = AttributeCategory.SETTING)
    val program = DmxFixtureSetting(transaction, universe, firstChannel + 2, Program.entries.toTypedArray())

    @FixtureAttribute("Program speed", category = AttributeCategory.SPEED)
    val speed: Slider = DmxSlider(transaction, universe, firstChannel + 3)

    override val elements: List<Row> = (0 until ROWS).map { Row(it, transaction, firstChannel + 4 + it) }

    override val elementCount: Int = ROWS

    fun row(index: Int): Row {
        require(index in 0 until ROWS) { "Row index must be 0-${ROWS - 1}, got $index" }
        return elements[index]
    }

    companion object {
        const val ROWS = 4
        const val STROBE_MIN: UByte = 10u
        const val STROBE_MAX: UByte = 255u
    }
}
