package uk.me.cormack.lighting7.fixture.dmx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.*
import uk.me.cormack.lighting7.fixture.attribute.Slider
import uk.me.cormack.lighting7.fixture.trait.WithDimmer
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.fixture.trait.WithStrobe

/**
 * Equinox Fusion 100 Spot MKII - A compact moving head spot fixture.
 *
 * Features a 80W white LED, colour wheel (7 colours + open), rotating gobo wheel
 * (5 gobos + open), 3-facet prism, motorised focus, and pan/tilt (540°/210°).
 *
 * DMX Modes:
 * - 5CH: Pan, Tilt, LED Macros, Pan/Tilt Macros, Motor Mode
 * - 8CH: Pan, Tilt, Dimmer, Colour, Gobo, Gobo Rotation, Focus, Prism
 * - 15CH: Full control with fine pan/tilt, speed, strobe, and macros
 *
 * Order codes: EQLED069 (Black), EQLED069A (White)
 */
sealed class Fusion100SpotMkIIFixture(
    universe: Universe,
    firstChannel: Int,
    channelCount: Int,
    key: String,
    fixtureName: String,
    protected val transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, channelCount, key, fixtureName),
    MultiModeFixtureFamily<Fusion100SpotMkIIFixture.Mode> {

    companion object {
        /** The fixed lens's beam angle, every mode (the user manual's "10° lens"; fixture-optics plan D3). */
        const val FIELD_DEG = 10.0
    }

    // ============================================
    // Channel Mode Enum
    // ============================================

    enum class Mode(
        override val channelCount: Int,
        override val modeName: String
    ) : DmxChannelMode {
        MODE_5CH(5, "5-Channel (Basic)"),
        MODE_8CH(8, "8-Channel (Standard)"),
        MODE_15CH(15, "15-Channel (Full Control)")
    }

    // ============================================
    // Setting Value Enums
    // ============================================

    /**
     * Colour wheel positions.
     * 8CH mode CH4 / 15CH mode CH8.
     * The wheel has no continuous band, so it does not split.
     */
    enum class Colour(
        override val level: UByte,
        override val colourPreview: String? = null,
        override val noColour: Boolean = false,
    ) : DmxFixtureColourSettingValue {
        OPEN_WHITE(0u, "#FFFFFF"),
        RED(14u, "#FF0000"),
        YELLOW(32u, "#FFFF00"),
        CYAN(50u, "#00FFFF"),
        GREEN(68u, "#00FF00"),
        ORANGE(86u, "#FF8000"),
        MAGENTA(104u, "#FF00FF"),
        BLUE(122u, "#0000FF"),
        OPEN_WHITE_2(131u, "#FFFFFF"),
        RAINBOW_EFFECT(140u, noColour = true),
        // The wheel stops wherever the rainbow left it: no colour the desk can know.
        ROTATION_STOP(196u, noColour = true),
        REVERSE_RAINBOW_EFFECT(200u, noColour = true);
    }

    /**
     * Gobo wheel positions.
     * 8CH mode CH5 / 15CH mode CH9.
     */
    enum class Gobo(
        override val level: UByte,
        // The manual names the slots only GOBO_1..5, so these are a plausible
        // spread for the stage view, not the fixture's actual artwork. The
        // rainbow positions keep the wheel moving and stay null (open).
        override val gobo: GoboPattern? = null,
    ) : DmxFixtureGoboSettingValue {
        OPEN_WHITE(0u),
        GOBO_1(9u, GoboPattern.DOTS),
        GOBO_2(34u, GoboPattern.BREAKUP),
        GOBO_3(59u, GoboPattern.TRIPLE),
        GOBO_4(84u, GoboPattern.RINGS),
        GOBO_5(109u, GoboPattern.STARBURST),
        RAINBOW_EFFECT(134u),
        REVERSE_RAINBOW_EFFECT(195u);
    }

    /**
     * Gobo rotation control.
     * 8CH mode CH6 / 15CH mode CH10.
     */
    enum class GoboRotation(override val level: UByte) : DmxFixtureSettingValue {
        ROTATION_STOP(0u),
        FORWARD_ROTATION_FAST(10u),
        FORWARD_ROTATION_SLOW(129u),
        ROTATION_STOP_2(130u),
        REVERSE_ROTATION_SLOW(135u),
        REVERSE_ROTATION_FAST(255u);
    }

    /**
     * Prism mode.
     * 8CH mode CH8 / 15CH mode CH12.
     */
    enum class PrismMode(
        override val level: UByte,
        override val prismFacets: Int? = null,
    ) : DmxFixturePrismSettingValue {
        OPEN(0u),
        PRISM(8u, 3);
    }

    /**
     * LED macro programs.
     * 5CH mode CH3 / 15CH mode CH13.
     */
    enum class LedMacro(override val level: UByte) : DmxFixtureSettingValue {
        NO_FUNCTION(0u),
        LED_MACRO_1(8u),
        LED_MACRO_2(48u),
        LED_MACRO_3(88u),
        LED_MACRO_4(128u),
        LED_MACRO_5(168u),
        LED_MACRO_6(208u),
        SOUND_ACTIVE(248u);
    }

    /**
     * Pan/tilt macro programs.
     * 5CH mode CH4 / 15CH mode CH14.
     */
    enum class PanTiltMacro(override val level: UByte) : DmxFixtureSettingValue {
        NO_FUNCTION(0u),
        PAN_TILT_MACRO_1(8u),
        PAN_TILT_MACRO_2(59u),
        PAN_TILT_MACRO_3(111u),
        PAN_TILT_MACRO_4(163u),
        SOUND_ACTIVE(241u);
    }

    /**
     * Motor mode. 5CH mode CH5 / 15CH mode CH15.
     *
     * The channel's top band, 251–255, is the fixture's reset: the [Mode5Ch.reset] / [Mode15Ch.reset]
     * command (fixture optics plan session 7), never an option a Look can hold.
     */
    enum class MotorMode(override val level: UByte) : DmxFixtureSettingValue {
        NO_FUNCTION(0u),
        HIGH_SPEED_MOTOR_MOVEMENT(51u),
        LOW_SPEED_MOTOR_MOVEMENT(151u);
    }

    // ============================================
    // Mode-Specific Subclasses
    // ============================================

    /**
     * 5-Channel Mode: Basic pan/tilt with macros.
     *
     * DMX Layout (5 channels):
     * - Ch 1: Pan adjustment 0-540°
     * - Ch 2: Tilt adjustment 0-210°
     * - Ch 3: LED Macros / Sound active
     * - Ch 4: Pan/Tilt Macros / Sound active
     * - Ch 5: Motor mode / Reset
     */
    @FixtureType(
        "fusion-100-spot-mkii-5ch", manufacturer = "Equinox", model = "Fusion 100 Spot MKII", kind = FixtureKind.MOVING_HEAD, body = FixtureBody(BodyArchetype.MOVER, MoverHead.SPOT), fieldDeg = FIELD_DEG,
        // Estimate: the manual states no speed. A small spot's typical pan and tilt; the focus and gobo wheel across their range in 0.5 s, the colour wheel in 0.6 s.
        travel = Travel(panDegPerS = 180.0, tiltDegPerS = 150.0, beamMs = 500, colourMs = 600),
    )
    class Mode5Ch(
        universe: Universe,
        key: String,
        fixtureName: String,
        firstChannel: Int,
        transaction: ControllerTransaction? = null,
    ) : Fusion100SpotMkIIFixture(
        universe, firstChannel, 5, key, fixtureName, transaction
    ), WithPosition {
        override val mode = Mode.MODE_5CH

        private constructor(fixture: Mode5Ch, transaction: ControllerTransaction) : this(
            fixture.universe, fixture.key, fixture.fixtureName,
            fixture.firstChannel, transaction
        )

        override fun withTransaction(transaction: ControllerTransaction): Mode5Ch =
            Mode5Ch(this, transaction)

        @FixtureAttribute("Pan adjustment 0-540°", category = AttributeCategory.PAN,
            axis = PanTiltAxis.PAN, degMin = 0.0, degMax = 540.0)
        override val pan: Slider = DmxSlider(transaction, universe, firstChannel)

        @FixtureAttribute("Tilt adjustment 0-210°", category = AttributeCategory.TILT,
            axis = PanTiltAxis.TILT, degMin = 0.0, degMax = 210.0)
        override val tilt: Slider = DmxSlider(transaction, universe, firstChannel + 1)

        @FixtureAttribute("LED macro", category = AttributeCategory.LED_MACRO)
        val ledMacro = DmxFixtureSetting(transaction, universe, firstChannel + 2, LedMacro.entries.toTypedArray())

        @FixtureAttribute("Pan/tilt macro", category = AttributeCategory.MOVEMENT_MACRO)
        val panTiltMacro = DmxFixtureSetting(transaction, universe, firstChannel + 3, PanTiltMacro.entries.toTypedArray())

        @FixtureAttribute("Motor mode", category = AttributeCategory.SETTING)
        val motorMode = DmxFixtureSetting(transaction, universe, firstChannel + 4, MotorMode.entries.toTypedArray())

        // The motor-mode channel's 251–255 band (it was the setting's RESET option until fixture optics
        // session 7). Estimate: a 5 s hold — the manual gives none.
        // Checked on the rig by FU-MANUAL-S7-COMMANDS.
        @FixtureCommand(
            label = "Reset",
            description = "Re-homes pan, tilt and the wheels. The head swings through its travel while it runs.",
            holdMs = 5_000,
            role = CommandRole.RESET,
        )
        val reset = DmxCommand(universe, firstChannel + 4, 251u, bandMin = 251u, bandMax = 255u)
    }

    /**
     * 8-Channel Mode: Standard control with colour, gobo, focus and prism.
     *
     * DMX Layout (8 channels):
     * - Ch 1: Pan adjustment 0-540°
     * - Ch 2: Tilt adjustment 0-210°
     * - Ch 3: Master dimmer (0-100%)
     * - Ch 4: Colour wheel
     * - Ch 5: Gobo wheel
     * - Ch 6: Gobo rotation
     * - Ch 7: Focus
     * - Ch 8: Prism (open/3-facet)
     */
    @FixtureType(
        "fusion-100-spot-mkii-8ch", manufacturer = "Equinox", model = "Fusion 100 Spot MKII", kind = FixtureKind.MOVING_HEAD, body = FixtureBody(BodyArchetype.MOVER, MoverHead.SPOT), fieldDeg = FIELD_DEG,
        // Estimate: the manual states no speed. A small spot's typical pan and tilt; the focus and gobo wheel across their range in 0.5 s, the colour wheel in 0.6 s.
        travel = Travel(panDegPerS = 180.0, tiltDegPerS = 150.0, beamMs = 500, colourMs = 600),
    )
    class Mode8Ch(
        universe: Universe,
        key: String,
        fixtureName: String,
        firstChannel: Int,
        transaction: ControllerTransaction? = null,
    ) : Fusion100SpotMkIIFixture(
        universe, firstChannel, 8, key, fixtureName, transaction
    ), WithDimmer, WithPosition {
        override val mode = Mode.MODE_8CH

        private constructor(fixture: Mode8Ch, transaction: ControllerTransaction) : this(
            fixture.universe, fixture.key, fixture.fixtureName,
            fixture.firstChannel, transaction
        )

        override fun withTransaction(transaction: ControllerTransaction): Mode8Ch =
            Mode8Ch(this, transaction)

        @FixtureAttribute("Pan adjustment 0-540°", category = AttributeCategory.PAN,
            axis = PanTiltAxis.PAN, degMin = 0.0, degMax = 540.0)
        override val pan: Slider = DmxSlider(transaction, universe, firstChannel)

        @FixtureAttribute("Tilt adjustment 0-210°", category = AttributeCategory.TILT,
            axis = PanTiltAxis.TILT, degMin = 0.0, degMax = 210.0)
        override val tilt: Slider = DmxSlider(transaction, universe, firstChannel + 1)

        @FixtureAttribute("Dimmer", category = AttributeCategory.DIMMER)
        override val dimmer = DmxSlider(transaction, universe, firstChannel + 2)

        @FixtureAttribute("Colour", category = AttributeCategory.COLOUR)
        val colourWheel = DmxFixtureSetting(transaction, universe, firstChannel + 3, Colour.entries.toTypedArray())

        @FixtureAttribute("Gobo", category = AttributeCategory.GOBO)
        val gobo = DmxFixtureSetting(transaction, universe, firstChannel + 4, Gobo.entries.toTypedArray())

        @FixtureAttribute("Gobo rotation", category = AttributeCategory.GOBO_ROTATION)
        val goboRotation = DmxFixtureSetting(transaction, universe, firstChannel + 5, GoboRotation.entries.toTypedArray())

        // Estimate: the Fusion 100 Spot MKII User Manual (Prolight, EQLED069A) gives no range or
        // direction, only focus "sharp at any distance" behind a 10° lens; 2 m to infinity (the
        // Stage view's 40 m longest throw), as the published MAC 250's.
        @FixtureAttribute("Focus", category = AttributeCategory.FOCUS, focusNearM = 2.0, focusFarM = 40.0)
        val focus = DmxSlider(transaction, universe, firstChannel + 6)

        @FixtureAttribute("Prism", category = AttributeCategory.PRISM)
        val prism = DmxFixtureSetting(transaction, universe, firstChannel + 7, PrismMode.entries.toTypedArray())
    }

    /**
     * 15-Channel Mode: Full control with fine pan/tilt, speed, strobe, and all features.
     *
     * DMX Layout (15 channels):
     * - Ch 1: Pan adjustment 0-540°
     * - Ch 2: Pan fine adjustment
     * - Ch 3: Tilt adjustment 0-210°
     * - Ch 4: Tilt fine adjustment
     * - Ch 5: Pan/tilt speed
     * - Ch 6: Master dimmer (0-100%)
     * - Ch 7: Strobe (blackout / slow-fast / LED on)
     * - Ch 8: Colour wheel
     * - Ch 9: Gobo wheel
     * - Ch 10: Gobo rotation
     * - Ch 11: Focus
     * - Ch 12: Prism (open/3-facet)
     * - Ch 13: LED Macros / Sound active
     * - Ch 14: Pan/Tilt Macros / Sound active
     * - Ch 15: Motor mode / Reset
     */
    @FixtureType(
        "fusion-100-spot-mkii-15ch", manufacturer = "Equinox", model = "Fusion 100 Spot MKII", kind = FixtureKind.MOVING_HEAD, body = FixtureBody(BodyArchetype.MOVER, MoverHead.SPOT), fieldDeg = FIELD_DEG,
        // Estimate: the manual states no speed. A small spot's typical pan and tilt; the focus and gobo wheel across their range in 0.5 s, the colour wheel in 0.6 s.
        travel = Travel(panDegPerS = 180.0, tiltDegPerS = 150.0, beamMs = 500, colourMs = 600),
    )
    class Mode15Ch(
        universe: Universe,
        key: String,
        fixtureName: String,
        firstChannel: Int,
        transaction: ControllerTransaction? = null,
    ) : Fusion100SpotMkIIFixture(
        universe, firstChannel, 15, key, fixtureName, transaction
    ), WithDimmer, WithStrobe, WithPosition {
        override val mode = Mode.MODE_15CH

        private constructor(fixture: Mode15Ch, transaction: ControllerTransaction) : this(
            fixture.universe, fixture.key, fixture.fixtureName,
            fixture.firstChannel, transaction
        )

        override fun withTransaction(transaction: ControllerTransaction): Mode15Ch =
            Mode15Ch(this, transaction)

        @FixtureAttribute("Pan adjustment 0-540°", category = AttributeCategory.PAN,
            axis = PanTiltAxis.PAN, degMin = 0.0, degMax = 540.0)
        override val pan: Slider = DmxSlider(transaction, universe, firstChannel)

        @FixtureAttribute("Pan fine adjustment", category = AttributeCategory.PAN_FINE)
        val panFine = DmxSlider(transaction, universe, firstChannel + 1)

        @FixtureAttribute("Tilt adjustment 0-210°", category = AttributeCategory.TILT,
            axis = PanTiltAxis.TILT, degMin = 0.0, degMax = 210.0)
        override val tilt: Slider = DmxSlider(transaction, universe, firstChannel + 2)

        @FixtureAttribute("Tilt fine adjustment", category = AttributeCategory.TILT_FINE)
        val tiltFine = DmxSlider(transaction, universe, firstChannel + 3)

        @FixtureAttribute("Pan/tilt speed", category = AttributeCategory.SPEED, speedFastest = 0, speedSlowest = 255)
        val panTiltSpeed = DmxSlider(transaction, universe, firstChannel + 4)

        @FixtureAttribute("Dimmer", category = AttributeCategory.DIMMER)
        override val dimmer = DmxSlider(transaction, universe, firstChannel + 5)

        /**
         * 15CH mode CH7 strobe. 0–9 = blackout/off, 10–245 = strobe slow →
         * fast, 246–255 = LED on. `strobe(0)` short-circuits to `fullOn()`
         * to preserve "intensity 0 = no strobe, keep LED open."
         *
         * Estimate: the strobe's rate, 1–20 Hz — Equinox states none. Checked on the rig by
         * FU-MANUAL-S6-STROBE.
         */
        @FixtureAttribute(
            "Strobe",
            category = AttributeCategory.STROBE,
            strobe = [
                StrobeBand(0, 9, StrobeKind.CLOSED),
                StrobeBand(10, 245, StrobeKind.STROBE, hzMin = 1.0, hzMax = 20.0),
                StrobeBand(246, 255, StrobeKind.OPEN),
            ],
        )
        override val strobe = BandedStrobeChannel(
            transaction, universe, firstChannel + 6,
            strobeMin = 10u, strobeMax = 245u, fullOnValue = 246u,
            zeroIntensityIsFullOn = true,
            rest = 246u,
        )

        @FixtureAttribute("Colour", category = AttributeCategory.COLOUR)
        val colourWheel = DmxFixtureSetting(transaction, universe, firstChannel + 7, Colour.entries.toTypedArray())

        @FixtureAttribute("Gobo", category = AttributeCategory.GOBO)
        val gobo = DmxFixtureSetting(transaction, universe, firstChannel + 8, Gobo.entries.toTypedArray())

        @FixtureAttribute("Gobo rotation", category = AttributeCategory.GOBO_ROTATION)
        val goboRotation = DmxFixtureSetting(transaction, universe, firstChannel + 9, GoboRotation.entries.toTypedArray())

        // Estimate, as the 8-channel mode's.
        @FixtureAttribute("Focus", category = AttributeCategory.FOCUS, focusNearM = 2.0, focusFarM = 40.0)
        val focus = DmxSlider(transaction, universe, firstChannel + 10)

        @FixtureAttribute("Prism", category = AttributeCategory.PRISM)
        val prism = DmxFixtureSetting(transaction, universe, firstChannel + 11, PrismMode.entries.toTypedArray())

        @FixtureAttribute("LED macro", category = AttributeCategory.LED_MACRO)
        val ledMacro = DmxFixtureSetting(transaction, universe, firstChannel + 12, LedMacro.entries.toTypedArray())

        @FixtureAttribute("Pan/tilt macro", category = AttributeCategory.MOVEMENT_MACRO)
        val panTiltMacro = DmxFixtureSetting(transaction, universe, firstChannel + 13, PanTiltMacro.entries.toTypedArray())

        @FixtureAttribute("Motor mode", category = AttributeCategory.SETTING)
        val motorMode = DmxFixtureSetting(transaction, universe, firstChannel + 14, MotorMode.entries.toTypedArray())

        // The motor-mode channel's 251–255 band (it was the setting's RESET option until fixture optics
        // session 7). Estimate: a 5 s hold — the manual gives none.
        // Checked on the rig by FU-MANUAL-S7-COMMANDS.
        @FixtureCommand(
            label = "Reset",
            description = "Re-homes pan, tilt and the wheels. The head swings through its travel while it runs.",
            holdMs = 5_000,
            role = CommandRole.RESET,
        )
        val reset = DmxCommand(universe, firstChannel + 14, 251u, bandMin = 251u, bandMax = 255u)
    }
}
