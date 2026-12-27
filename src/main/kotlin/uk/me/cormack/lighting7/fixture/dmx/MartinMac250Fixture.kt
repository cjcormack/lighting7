package uk.me.cormack.lighting7.fixture.dmx

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.*
import uk.me.cormack.lighting7.fixture.attribute.Slider
import uk.me.cormack.lighting7.fixture.trait.WithDimmer
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.fixture.trait.WithStrobe

/**
 * Martin MAC 250 — discharge moving-head spot (original variant).
 *
 * Not the Krypton, Entour, Wash, Beam, or 250+. Identifiable by a single
 * colour wheel + single gobo wheel, no CMY mixing. The MAC 250+ has a
 * byte-identical Mode 4 layout (only Mode 3 diverged in the lamp-ballast
 * refresh), so a MAC 250+ user manual is a valid human-readable reference.
 *
 * Four DMX personalities (Mode 1–4). Only Mode 4 (13-channel, extended) is
 * implemented for the TCH 2026 patch; the other modes remain as `// TODO`
 * enum entries.
 *
 * Authoritative channel map: the ChamSys MagicQ personality
 * `Martin_Mac250_Mode 4.hed`, read from MagicQ's `EDIT HEAD` screens (the on-disk
 * `.hed` files are obfuscated). Martin's manual `UM_MAC250_EN_D` is the **wrong
 * manual** (it's the Krypton variant).
 *
 * Discharge-lamp safety: lamp-on/off and reset bands live on the shutter
 * channel and must not be addressable from FX targeting. The shutter is
 * exposed as [WithStrobe] clamped to the safe band (closed/open/strobe,
 * 0–72); lamp and reset are fixture commands on [Mode4Ch] (fixture optics
 * plan session 7), held by the desk and refused at every write boundary.
 */
sealed class MartinMac250Fixture(
    universe: Universe,
    firstChannel: Int,
    channelCount: Int,
    key: String,
    fixtureName: String,
    protected val transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, channelCount, key, fixtureName),
    MultiModeFixtureFamily<MartinMac250Fixture.Mode> {

    enum class Mode(
        override val channelCount: Int,
        override val modeName: String,
    ) : DmxChannelMode {
        // TODO: MODE_1 (9, "Mode 1 (9-channel)")
        // TODO: MODE_2 (11, "Mode 2 (11-channel)")
        // TODO: MODE_3 (13, "Mode 3 (13-channel)")
        MODE_4(13, "Mode 4 (13-channel, extended)"),
    }

    /**
     * Channel 3 — colour wheel.
     *
     * Indexed colour positions (000 open, 156–207 indexed, 208–245 scroll).
     * Split positions (001–144) put half of each of two adjacent colours in
     * the beam (wheel-colour-chase plan D5): each slot's `continuousLevel` is
     * where it is full in that band. The manual gives the band, not a table,
     * so the levels are an estimate spread evenly over 1–144 in wheel order,
     * checked on the rig by FU-MANUAL-WHEEL-SPLITS.
     *
     * `colourPreview` hex values are best-effort approximations for the UI;
     * exact gel hues depend on the physical filters fitted to the wheel.
     */
    enum class Colour(
        override val level: UByte,
        override val colourPreview: String? = null,
        override val noColour: Boolean = false,
        override val continuousLevel: UByte? = null,
    ) : DmxFixtureColourSettingValue {
        OPEN(0u, "#FFFFFF", continuousLevel = 1u),
        PURPLE(156u, "#800080", continuousLevel = 12u),
        GREEN_202(160u, "#00CC55", continuousLevel = 23u),
        ORANGE(164u, "#FFA500", continuousLevel = 34u),
        BLUE_101(168u, "#1E5BFF", continuousLevel = 45u),
        MAGENTA(172u, "#FF00FF", continuousLevel = 56u),
        RED(176u, "#FF0000", continuousLevel = 67u),
        BLUE_108(180u, "#3370E0", continuousLevel = 78u),
        GREEN(184u, "#00FF00", continuousLevel = 89u),
        PINK(188u, "#FFC0CB", continuousLevel = 100u),
        BLUE(192u, "#0000FF", continuousLevel = 111u),
        YELLOW(196u, "#FFFF00", continuousLevel = 122u),
        CTC(200u, "#FFE0C0", continuousLevel = 133u),
        WHITE(204u, "#FFFFFF", continuousLevel = 144u),
        SCROLL_CW(208u, noColour = true),
        SCROLL_CCW(227u, noColour = true),
        RANDOM_FAST(246u, noColour = true),
        RANDOM_MEDIUM(249u, noColour = true),
        RANDOM_SLOW(252u, noColour = true),
    }

    /**
     * Channel 4 — gobo wheel.
     *
     * Eight static gobos (000 open + 7 indexed), eight matching shake variants,
     * and forward/reverse scroll. Indices below match the personality's
     * `VIEW RANGES` capture.
     */
    enum class Gobo(
        override val level: UByte,
        // Patterns follow the manual's slot names; each shake variant shares
        // its base slot's artwork. Scroll positions stay null — the wheel is
        // physically moving, so open is the honest approximation.
        override val gobo: GoboPattern? = null,
    ) : DmxFixtureGoboSettingValue {
        OPEN(0u),
        CONE(10u, GoboPattern.CONE),
        BAR(20u, GoboPattern.BARS),
        FAN_HAT(30u, GoboPattern.FAN),
        TRIPLE(40u, GoboPattern.TRIPLE),
        DEC_BEAM(50u, GoboPattern.BEAM_SPLIT),
        FIBROID(60u, GoboPattern.FIBROID),
        RND_HOLES_BLUE(70u, GoboPattern.HOLES),
        PYS_CIR_MAG(80u, GoboPattern.CIRCLES),
        PYS_CIR_SHAKE(90u, GoboPattern.CIRCLES),
        RND_HOLES_SHAKE(105u, GoboPattern.HOLES),
        FIBROID_SHAKE(120u, GoboPattern.FIBROID),
        DEC_BEAM_SHAKE(135u, GoboPattern.BEAM_SPLIT),
        TRIPLE_SHAKE(150u, GoboPattern.TRIPLE),
        FAN_HAT_SHAKE(165u, GoboPattern.FAN),
        BAR_SHAKE(180u, GoboPattern.BARS),
        CONE_SHAKE(195u, GoboPattern.CONE),
        SCROLL_CW(210u),
        SCROLL_CCW(233u),
    }

    /**
     * Channel 7 — prism / macros.
     *
     * 000–019 prism off, 020–149 rotation bands (CCW / no rot / CW),
     * 150–215 prism off again, 216–255 eight indexed macros.
     */
    enum class Prism(
        override val level: UByte,
        // The MAC's prism is a 3-facet; the macros are prism+gobo combination
        // programs with the prism in the beam.
        override val prismFacets: Int? = null,
    ) : DmxFixturePrismSettingValue {
        PRISM_OFF(0u),
        ROT_CCW(20u, 3),
        NO_ROT(80u, 3),
        ROT_CW(90u, 3),
        PRISM_OFF_2(150u),
        MACRO_1(216u, 3),
        MACRO_2(221u, 3),
        MACRO_3(226u, 3),
        MACRO_4(231u, 3),
        MACRO_5(236u, 3),
        MACRO_6(241u, 3),
        MACRO_7(246u, 3),
        MACRO_8(251u, 3),
    }

    /**
     * Mode 4 (13-channel, extended) — the patched personality.
     *
     * - Ch 1: Shutter / strobe (lamp on/off and reset live on this channel
     *         too — the [lampOn] / [lampOff] / [reset] commands, NOT the
     *         [strobe] property).
     * - Ch 2: Master dimmer (HTP).
     * - Ch 3: Colour wheel.
     * - Ch 4: Gobo wheel.
     * - Ch 5: Gobo rotation (continuous; CCW/stop/CW band layout, exact split
     *         not captured — plain slider).
     * - Ch 6: Focus.
     * - Ch 7: Prism / macros.
     * - Ch 8: Pan (16-bit hi).
     * - Ch 9: Pan (16-bit lo).
     * - Ch 10: Tilt (16-bit hi).
     * - Ch 11: Tilt (16-bit lo).
     * - Ch 12: Pan/tilt speed.
     * - Ch 13: Effect speed.
     */
    @FixtureType(
        "martin-mac-250-mode-4", manufacturer = "Martin", model = "MAC 250", kind = FixtureKind.MOVING_HEAD, body = FixtureBody(BodyArchetype.MOVER, MoverHead.SPOT),
        // Estimate: the manual gives the 540°/257° travel but no speed. Pan and tilt are its class's typical; focus and the gobo wheel cross their range in 0.5 s, the colour wheel in 0.7 s.
        travel = Travel(panDegPerS = 180.0, tiltDegPerS = 150.0, beamMs = 500, colourMs = 700),
    )
    class Mode4Ch(
        universe: Universe,
        key: String,
        fixtureName: String,
        firstChannel: Int,
        transaction: ControllerTransaction? = null,
    ) : MartinMac250Fixture(
        universe, firstChannel, 13, key, fixtureName, transaction,
    ), WithDimmer, WithPosition, WithStrobe {
        override val mode = Mode.MODE_4

        private constructor(fixture: Mode4Ch, transaction: ControllerTransaction) : this(
            fixture.universe, fixture.key, fixture.fixtureName,
            fixture.firstChannel, transaction,
        )

        override fun withTransaction(transaction: ControllerTransaction): Mode4Ch =
            Mode4Ch(this, transaction)

        /**
         * Channel 1 — shutter / strobe / lamp / reset.
         *
         * Full personality bands: 000–019 Closed, 020–049 Open, 050–072
         * Strobe F→S, 080–099 Pulse Open, 100–119 Pulse Close, 128–207
         * Random strobe variants, 208–217 Reset, 228–237 Lamp On,
         * 248–255 Lamp Off.
         *
         * Only the safe band (0–[STROBE_BAND_MAX]) is reachable through the
         * [WithStrobe] property — the underlying slider's `max` clamp keeps
         * raw `value` writes from straying into Reset/Lamp territory. Pulse
         * and random-strobe bands are reachable only via raw transaction
         * writes. Lamp on/off and reset are the commands below; outside their
         * hold the output sends a value in their bands as 0 (closed).
         *
         * The bands are the user manual's (UM_MAC250_EN_D, DMX protocol), past the clamp too, so the
         * Stage view draws a raw write as the fixture would; reset and the lamp bands are left
         * undeclared — they are the [reset], [lampOn] and [lampOff] commands, and the view draws them
         * open. Martin states no rates.
         * Estimate: the strobe at 1–10 Hz (the Robe ColorSpot's stated range, the same kind of
         * mechanical dimmer/shutter); the pulses at 0.5–2 Hz; random fast, medium and slow at 8, 4
         * and 2 Hz, its pulses at 2 and 1 Hz. Checked on the rig by FU-MANUAL-S6-STROBE.
         */
        @FixtureAttribute(
            category = AttributeCategory.STROBE,
            strobe = [
                StrobeBand(0, 19, StrobeKind.CLOSED),
                StrobeBand(20, 49, StrobeKind.OPEN),
                StrobeBand(50, 72, StrobeKind.STROBE, hzMin = 1.0, hzMax = 10.0, inverted = true),
                StrobeBand(73, 79, StrobeKind.OPEN),
                StrobeBand(80, 99, StrobeKind.PULSE, hzMin = 0.5, hzMax = 2.0, inverted = true),
                StrobeBand(100, 119, StrobeKind.PULSE, hzMin = 0.5, hzMax = 2.0, inverted = true),
                StrobeBand(120, 127, StrobeKind.OPEN),
                StrobeBand(128, 147, StrobeKind.RANDOM, hzMin = 8.0, hzMax = 8.0),
                StrobeBand(148, 167, StrobeKind.RANDOM, hzMin = 4.0, hzMax = 4.0),
                StrobeBand(168, 187, StrobeKind.RANDOM, hzMin = 2.0, hzMax = 2.0),
                StrobeBand(188, 190, StrobeKind.OPEN),
                StrobeBand(191, 193, StrobeKind.RANDOM, hzMin = 2.0, hzMax = 2.0),
                StrobeBand(194, 196, StrobeKind.RANDOM, hzMin = 1.0, hzMax = 1.0),
                StrobeBand(197, 199, StrobeKind.RANDOM, hzMin = 2.0, hzMax = 2.0),
                StrobeBand(200, 202, StrobeKind.RANDOM, hzMin = 1.0, hzMax = 1.0),
                StrobeBand(203, 207, StrobeKind.OPEN),
                StrobeBand(218, 227, StrobeKind.OPEN),
                StrobeBand(238, 247, StrobeKind.OPEN),
            ],
        )
        override val strobe = BandedStrobeChannel(
            transaction, universe, firstChannel,
            strobeMin = STROBE_BAND_MIN,
            strobeMax = STROBE_BAND_MAX,
            fullOnValue = OPEN_DEFAULT,
            max = STROBE_BAND_MAX,
            // The manual's band runs "strobe, fast → slow": a higher intensity is a lower value.
            fastToSlow = true,
            rest = OPEN_DEFAULT,
        )

        @FixtureAttribute(category = AttributeCategory.DIMMER)
        override val dimmer: Slider = DmxSlider(transaction, universe, firstChannel + 1)

        @FixtureAttribute("Colour wheel", category = AttributeCategory.COLOUR)
        val colourWheel = DmxFixtureSetting(
            transaction, universe, firstChannel + 2, Colour.entries.toTypedArray(),
        )

        @FixtureAttribute("Gobo wheel", category = AttributeCategory.GOBO)
        val gobo = DmxFixtureSetting(
            transaction, universe, firstChannel + 3, Gobo.entries.toTypedArray(),
        )

        @FixtureAttribute(
            "Gobo rotation (CCW / stop / CW)",
            category = AttributeCategory.GOBO_ROTATION,
        )
        val goboRotation: Slider = DmxSlider(transaction, universe, firstChannel + 4)

        // "MAC 250 / MAC 250+ user manual" (Martin): "approximately 2 meters (6.5 feet) to
        // infinity", DMX 0–255 = "Infinity → 2 meters". Infinity is the Stage view's 40 m longest throw.
        @FixtureAttribute(
            "Focus",
            category = AttributeCategory.FOCUS,
            focusNearM = 2.0,
            focusFarM = 40.0,
            inverted = true,
        )
        val focus: Slider = DmxSlider(transaction, universe, firstChannel + 5)

        @FixtureAttribute("Prism", category = AttributeCategory.PRISM)
        val prism = DmxFixtureSetting(
            transaction, universe, firstChannel + 6, Prism.entries.toTypedArray(),
        )

        @FixtureAttribute("Pan (coarse)", category = AttributeCategory.PAN,
            axis = PanTiltAxis.PAN, degMin = 0.0, degMax = 540.0)
        override val pan: Slider = DmxSlider(transaction, universe, firstChannel + 7)

        @FixtureAttribute("Pan (fine)", category = AttributeCategory.PAN_FINE)
        val panFine: Slider = DmxSlider(transaction, universe, firstChannel + 8)

        @FixtureAttribute("Tilt (coarse)", category = AttributeCategory.TILT,
            axis = PanTiltAxis.TILT, degMin = 0.0, degMax = 257.0)
        override val tilt: Slider = DmxSlider(transaction, universe, firstChannel + 9)

        @FixtureAttribute("Tilt (fine)", category = AttributeCategory.TILT_FINE)
        val tiltFine: Slider = DmxSlider(transaction, universe, firstChannel + 10)

        // Neither speed channel is a timing channel (fixture optics plan D14): the manual's vector bands
        // run "fast → slow" (3–245) with no time or rate, beside tracking and blackout-while-moving
        // bands. Drawing the vector band would be a guessed curve, so the view moves the head and the
        // effects at the type's travel (its fastest) whatever these hold: early, never late.
        // FU-MANUAL-S8-TRAVEL measures them.
        @FixtureAttribute("Pan/tilt speed", category = AttributeCategory.SPEED, speedFastest = 3, speedSlowest = 245)
        val panTiltSpeed: Slider = DmxSlider(transaction, universe, firstChannel + 11)

        @FixtureAttribute("Effect speed", category = AttributeCategory.SPEED, speedFastest = 3, speedSlowest = 245)
        val effectSpeed: Slider = DmxSlider(transaction, universe, firstChannel + 12)

        /**
         * What the manual asks of a reset or a lamp off when the fixture's own menu has disabled the DMX
         * versions (PERS → dRES / dLOF, both off from the factory): "can only be executed if the CTC
         * filter is selected, the prism is on (not rotating) and the open gobo is selected" (DMX protocol,
         * notes 1 and 2). The desk sets all three for the hold, so the command works whatever the menu says.
         */
        private val menuSafeCombination = listOf(
            DmxChannelHold(firstChannel + 2, Colour.CTC.level, "CTC filter in"),
            DmxChannelHold(firstChannel + 3, Gobo.OPEN.level, "Open gobo"),
            DmxChannelHold(firstChannel + 6, Prism.NO_ROT.level, "Prism in, not rotating"),
        )

        // Estimate: 5 s. The manual gives no hold for a reset; the lamp-off band's "time > 5 seconds"
        // is the one time it states, and holding a reset that long does no harm. Checked on the rig by
        // FU-MANUAL-S7-COMMANDS.
        @FixtureCommand(
            label = "Reset",
            description = "Re-homes pan, tilt and every effect. The head swings through its travel and the " +
                "beam moves while it runs; the colour wheel, gobo and prism are set to what the fixture needs " +
                "to accept a reset from the desk.",
            holdMs = 5_000,
            role = CommandRole.RESET,
        )
        val reset = DmxCommand(
            universe, firstChannel, RESET_LEVEL, bandMin = 208u, bandMax = 217u, alongside = menuSafeCombination,
        )

        // Estimate: 5 s, as for the reset — the manual states no hold for a strike. Checked on the rig by
        // FU-MANUAL-S7-COMMANDS. The restrike (8 minutes) and the 5 s between strikes are the manual's.
        @FixtureCommand(
            label = "Lamp on",
            description = "Strikes the discharge lamp. A strike draws many times the running current for an " +
                "instant, so strike several heads one at a time, 5 seconds apart (the manual's advice).",
            holdMs = 5_000,
            role = CommandRole.LAMP_ON,
            restrikeMs = 480_000,
            strikeSpacingMs = 5_000,
        )
        val lampOn = DmxCommand(universe, firstChannel, LAMP_ON_LEVEL, bandMin = 228u, bandMax = 237u)

        // The manual: 248–255 "Lamp off: time > 5 seconds". Held a second past it.
        // Estimate: a 5-minute cool-down before the mains is cut — checked on the rig by
        // FU-MANUAL-VENUE-VISIT-S6.
        @FixtureCommand(
            label = "Lamp off",
            description = "Douses the discharge lamp. It cannot be struck again for 8 minutes, so this head " +
                "is dark until then.",
            holdMs = 6_000,
            role = CommandRole.LAMP_OFF,
            coolDownMs = 300_000,
        )
        val lampOff = DmxCommand(
            universe, firstChannel, LAMP_OFF_LEVEL, bandMin = 248u, bandMax = 255u, alongside = menuSafeCombination,
        )

        companion object {
            /** Default open value (mid of 020–049 Open band). */
            const val OPEN_DEFAULT: UByte = 35u

            /** Lower bound of the strobe band (050–072). */
            const val STROBE_BAND_MIN: UByte = 50u

            /**
             * Upper bound of the strobe band; also the slider clamp, so
             * neither [WithStrobe] writes nor raw `value` writes can
             * wander into Reset/Lamp bands (the commands' output guard
             * catches every other path).
             */
            const val STROBE_BAND_MAX: UByte = 72u

            const val RESET_LEVEL: UByte = 208u
            const val LAMP_ON_LEVEL: UByte = 228u
            const val LAMP_OFF_LEVEL: UByte = 248u
        }
    }
}
