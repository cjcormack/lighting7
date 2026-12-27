package uk.me.cormack.lighting7.fixture.dmx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.*
import uk.me.cormack.lighting7.fixture.attribute.Slider
import uk.me.cormack.lighting7.fixture.trait.WithColour
import uk.me.cormack.lighting7.fixture.trait.WithDimmer
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.fixture.trait.WithStrobe
import uk.me.cormack.lighting7.fixture.trait.WithWhite

/**
 * Gear4music Orbit-70 — 7 × 10W RGBW LED mini moving head.
 *
 * Two DMX personalities (9 / 13 channel). Only the 13-channel mode is
 * implemented for the TCH 2026 patch; the 9-channel mode remains as a
 * `// TODO` enum entry.
 *
 * ChamSys lists this as `Gear4Music,Orbit70WLEDHead`; the manual sells it as
 * the "Orbit-70". 4.2kg head, 7×10W RGBW LEDs.
 */
sealed class Gear4MusicOrbit70Fixture(
    universe: Universe,
    firstChannel: Int,
    channelCount: Int,
    key: String,
    fixtureName: String,
    protected val transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, channelCount, key, fixtureName),
    MultiModeFixtureFamily<Gear4MusicOrbit70Fixture.Mode> {

    enum class Mode(
        override val channelCount: Int,
        override val modeName: String,
    ) : DmxChannelMode {
        // TODO: MODE_9CH (9, "9-Channel")
        MODE_13CH(13, "13-Channel"),
    }

    /**
     * Channel 13 — built-in programs. Its 200–255 band is the fixture's reset: the [Mode13Ch.reset]
     * command (fixture optics plan session 7), never an option a Look can hold.
     *
     * Only the bands documented in the 13CH manual table are exposed.
     * The 9CH personality additionally lists 240–255 as sound-active mode;
     * that range is not documented for 13CH and is therefore omitted.
     */
    enum class Program(override val level: UByte) : DmxFixtureSettingValue {
        NO_FUNCTION(0u),
        PROGRAM_1_LEDS_OFF(70u),
        PROGRAM_1_LEDS_ON(80u),
        PROGRAM_2_LEDS_OFF(90u),
        PROGRAM_2_LEDS_ON(100u),
    }

    /**
     * 13-channel mode — full feature set.
     *
     * - Ch 1: Pan (coarse).
     * - Ch 2: Pan (fine — the manual calls this "X axis fine adjustment").
     * - Ch 3: Tilt (coarse).
     * - Ch 4: Tilt (fine — the manual calls this "Y axis fine adjustment").
     * - Ch 5: Pan/tilt rotation speed (fast → slow).
     * - Ch 6: Master dimmer (0–100%).
     * - Ch 7: Strobe / shutter.
     * - Ch 8: Red.
     * - Ch 9: Green.
     * - Ch 10: Blue.
     * - Ch 11: White.
     * - Ch 12: Static LED colour select (raw slider — manual gives no value bands).
     * - Ch 13: Built-in programs / reset.
     */
    @FixtureType(
        "gear4music-orbit-70-13ch", manufacturer = "Gear4music", model = "Orbit-70", kind = FixtureKind.MOVING_HEAD, body = FixtureBody(BodyArchetype.MOVER, MoverHead.WASH),
        // Estimate: the manual states no speed. A small LED wash's typical pan and tilt; its colour is RGBW, so it does not travel.
        travel = Travel(panDegPerS = 180.0, tiltDegPerS = 150.0),
    )
    class Mode13Ch(
        universe: Universe,
        key: String,
        fixtureName: String,
        firstChannel: Int,
        transaction: ControllerTransaction? = null,
    ) : Gear4MusicOrbit70Fixture(
        universe, firstChannel, 13, key, fixtureName, transaction,
    ), WithDimmer, WithColour, WithWhite, WithStrobe, WithPosition {
        override val mode = Mode.MODE_13CH

        private constructor(fixture: Mode13Ch, transaction: ControllerTransaction) : this(
            fixture.universe, fixture.key, fixture.fixtureName,
            fixture.firstChannel, transaction,
        )

        override fun withTransaction(transaction: ControllerTransaction): Mode13Ch =
            Mode13Ch(this, transaction)

        @FixtureAttribute("Pan (coarse)", category = AttributeCategory.PAN,
            axis = PanTiltAxis.PAN, degMin = 0.0, degMax = 540.0)
        override val pan: Slider = DmxSlider(transaction, universe, firstChannel)

        @FixtureAttribute("Pan (fine)", category = AttributeCategory.PAN_FINE)
        val panFine: Slider = DmxSlider(transaction, universe, firstChannel + 1)

        @FixtureAttribute("Tilt (coarse)", category = AttributeCategory.TILT,
            axis = PanTiltAxis.TILT, degMin = 0.0, degMax = 270.0)
        override val tilt: Slider = DmxSlider(transaction, universe, firstChannel + 2)

        @FixtureAttribute("Tilt (fine)", category = AttributeCategory.TILT_FINE)
        val tiltFine: Slider = DmxSlider(transaction, universe, firstChannel + 3)

        @FixtureAttribute("Pan/tilt rotation speed (fast → slow)", category = AttributeCategory.SPEED, speedFastest = 0, speedSlowest = 255)
        val rotationSpeed: Slider = DmxSlider(transaction, universe, firstChannel + 4)

        @FixtureAttribute(category = AttributeCategory.DIMMER)
        override val dimmer: Slider = DmxSlider(transaction, universe, firstChannel + 5)

        /**
         * Channel 7 — strobe / shutter. Personality bands:
         * 000–007 LEDs off, 008–015 quick start, 016–131 strobe slow→fast,
         * 132–139 quick start, 140–181 pulse (slow→quick close), 182–189 quick
         * start, 190–231 pulse (quick→slow close), 232–239 quick start,
         * 240–247 random flash, 248–255 LED open (full on).
         *
         * Only the linear strobe band (016–131) and the LED-open band
         * (248–255) are exposed via [WithStrobe]. Pulse, quick-start and
         * random-flash bands are reachable by writing the raw channel value.
         *
         * The bands are the manual's; "LED quick start" is read as the LEDs on. Estimate: the
         * strobe at 1–20 Hz, the pulses at 0.5–2 Hz and the random flash at 4 Hz — gear4music
         * states none. Checked on the rig by FU-MANUAL-S6-STROBE.
         */
        @FixtureAttribute(
            category = AttributeCategory.STROBE,
            strobe = [
                StrobeBand(0, 7, StrobeKind.CLOSED),
                StrobeBand(8, 15, StrobeKind.OPEN),
                StrobeBand(16, 131, StrobeKind.STROBE, hzMin = 1.0, hzMax = 20.0),
                StrobeBand(132, 139, StrobeKind.OPEN),
                StrobeBand(140, 181, StrobeKind.PULSE, hzMin = 0.5, hzMax = 2.0),
                StrobeBand(182, 189, StrobeKind.OPEN),
                StrobeBand(190, 231, StrobeKind.PULSE, hzMin = 0.5, hzMax = 2.0),
                StrobeBand(232, 239, StrobeKind.OPEN),
                StrobeBand(240, 247, StrobeKind.RANDOM, hzMin = 4.0, hzMax = 4.0),
                StrobeBand(248, 255, StrobeKind.OPEN),
            ],
        )
        override val strobe = BandedStrobeChannel(
            transaction, universe, firstChannel + 6,
            strobeMin = STROBE_MIN, strobeMax = STROBE_MAX, fullOnValue = LED_OPEN,
            rest = LED_OPEN,
        )

        @FixtureAttribute(category = AttributeCategory.COLOUR)
        override val rgbColour = DmxColour(
            transaction, universe,
            firstChannel + 7,
            firstChannel + 8,
            firstChannel + 9,
        )

        @FixtureAttribute(category = AttributeCategory.WHITE, bundleWithColour = true)
        override val white: Slider = DmxSlider(transaction, universe, firstChannel + 10)

        @FixtureAttribute("Static colour select", category = AttributeCategory.COLOUR, choices = true)
        val staticColour: Slider = DmxSlider(transaction, universe, firstChannel + 11)

        @FixtureAttribute("Built-in program", category = AttributeCategory.SETTING)
        val program = DmxFixtureSetting(
            transaction, universe, firstChannel + 12, Program.entries.toTypedArray(),
        )

        // The program channel's 200–255 band (it was the setting's RESET option until fixture optics
        // session 7). Estimate: a 5 s hold — the manual gives none.
        // Checked on the rig by FU-MANUAL-S7-COMMANDS.
        @FixtureCommand(
            label = "Reset",
            description = "Re-homes pan and tilt. The head swings through its travel while it runs.",
            holdMs = 5_000,
            role = CommandRole.RESET,
        )
        val reset = DmxCommand(universe, firstChannel + 12, 200u, bandMin = 200u, bandMax = 255u)

        companion object {
            const val STROBE_MIN: UByte = 16u
            const val STROBE_MAX: UByte = 131u
            const val LED_OPEN: UByte = 248u
        }
    }
}
