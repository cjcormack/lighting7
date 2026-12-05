package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.models.Timing
import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Behavioural coverage for the built-in effects **as the desk actually runs them** — compiled
 * from the `.fx.kts` resources into the [FxRegistry].
 *
 * This replaces the five `fx.effects` test classes retired with sweep item D7. Those tested
 * a parallel set of Kotlin effect classes that duplicated these resources and had drifted behind
 * them (27 classes against 28 files), and which nothing outside the test suite constructed. The
 * assertions are ported rather than rewritten, so a divergence between the two implementations
 * shows up here as a failure rather than as silence.
 *
 * Cost: one registry load, shared across every test in the class. The compiled-script cache in
 * [FxScriptCompiler] is process-wide, so this is a cache hit whenever `FxRegistryTest` or a
 * `Show` has already built the built-ins in the same JVM.
 */
class BuiltInFxBehaviourTest {

    private companion object {
        /** Loaded once per JVM; [FxScriptCompiler]'s cache makes a second load nearly free. */
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
    }

    private fun fx(id: String, vararg params: Pair<String, String>): Fx =
        registry.createFx(id, params.toMap())

    private fun FxOutput.slider(): UByte = (this as FxOutput.Slider).value
    private fun FxOutput.colour(): Color = landedColour().color
    private fun FxOutput.extColour(): ExtendedColour = landedColour()
    private fun FxOutput.position(): Pair<UByte, UByte> =
        (this as FxOutput.Position).let { it.pan to it.tilt }

    /**
     * Every declared parameter must reach the registry with its type, default and description
     * intact, and an effect created without explicit parameters must then honour those defaults.
     *
     * This is the regression guard for the frontmatter parser bug the ported assertions found:
     * `parseSimpleYaml`'s continuation branch tested indentation on the already-trimmed line, so
     * it never matched and every built-in parameter arrived as type `string` with an empty
     * default. Two things hid it. The script bodies ask for a type explicitly
     * (`params.ubyte("min")`) rather than dispatching on the declared one, so the wrong type was
     * inert; and every authoring surface sends a full parameter map, so the empty defaults were
     * never consulted. The retired `fx.effects` classes had real Kotlin defaults, which is why
     * the tests that used to cover this passed while the shipped implementation was broken.
     */
    @Test
    fun `declared parameter metadata survives frontmatter parsing`() {
        val wave = registry.getRegistration("Wave")!!
        assertEquals(
            listOf(
                "shape" to "SINE", "low" to "0", "high" to "255", "width" to "0.5", "widthUnit" to "RATIO",
                "attack" to "0.1", "hold" to "0.3", "curve" to "LINEAR",
            ),
            wave.parameters.map { it.name to it.defaultValue },
            "Wave's declared defaults should reach the registry",
        )
        assertEquals(
            listOf("choice", "ubyte", "ubyte", "double", "choice", "double", "double", "easingCurve"),
            wave.parameters.map { it.type },
            "declared types should survive",
        )
        assertTrue(
            wave.parameters.all { it.description.isNotBlank() },
            "declared descriptions should survive — the library API is the UI's only source for them",
        )

        // No parameter is blank for *any* built-in: a blank default is what the bug looked like.
        // A step list is the exception, and only its default: its entries name this project's
        // palettes or this rig's slots (effects plan §3.6), so it has none worth declaring and the
        // editor fills it. Its type is still declared.
        val stepLists = setOf("paletteList", "slotList")
        val blank = registry.allRegistrations
            .flatMap { reg -> reg.parameters.map { reg.id to it } }
            .filter { (_, p) -> p.type.isBlank() || (p.defaultValue.isBlank() && p.type !in stepLists) }
            .map { (id, p) -> "$id.${p.name}" }
        assertEquals(emptyList(), blank, "every built-in parameter should declare a type and default")

        // And the defaults are load-bearing: with no parameters at all, Wave is a sine spanning 0-255.
        assertEquals(255.toUByte(), fx("Wave").calculate(0.25).slider())
        assertEquals(0.toUByte(), fx("Wave").calculate(0.75).slider())
    }

    /**
     * A stored parameter that is present but **blank** must read as "not set" and take the schema
     * default, not override it with zero.
     *
     * This is not hypothetical. While the parser was dropping defaults, `GET /fx/library` served
     * `defaultValue: ""`, the Add FX sheet seeded its form from that, and the empty map was
     * persisted. The desk's `cue_ad_hoc_effects` table holds exactly this today —
     * `SineWave {"min":"","max":""}` and `Circle {"panCentre":"", …}` — so without this rule the
     * parser fix would heal newly-added effects and leave those rows dead.
     */
    @Test
    fun `a blank stored parameter falls back to the declared default`() {
        val stored = registry.createFx("Wave", mapOf("shape" to "", "low" to "", "high" to ""))
        val fresh = fx("Wave")
        for (i in 0..20) {
            val phase = i / 20.0
            assertEquals(
                fresh.calculate(phase).slider(), stored.calculate(phase).slider(),
                "blank params should behave as absent at phase $phase",
            )
        }
        // And it is not merely equal-but-dead: the effect actually moves.
        assertTrue(
            (0..20).map { stored.calculate(it / 20.0).slider() }.distinct().size > 1,
            "a Wave rehydrated from blank params should still move",
        )

        val circle = registry.createFx(
            "Path",
            mapOf("shape" to "", "panCentre" to "", "tiltCentre" to "", "panSize" to "", "tiltSize" to ""),
        )
        assertEquals(
            fx("Path").calculate(0.0).position(), circle.calculate(0.0).position(),
            "a Path rehydrated from blank params should use its declared shape, centre and size",
        )
    }

    /**
     * The frontmatter parser's parameter-continuation branch must only claim the keys a parameter
     * has. It absorbs indented lines while a parameter entry is open, so without that restriction
     * an indented top-level key written *after* the parameter list is swallowed — and an effect
     * that silently loses `compatibleAttributes` registers fine and then targets nothing.
     */
    @Test
    fun `an indented top-level key after the parameter list still parses`() {
        val (metadata, body) = FxFileLoader.parseFxFile(
            """
            /*---
            id: Probe
            name: Probe
            category: dimmer
            outputType: SLIDER
            parameters:
              - name: min
                type: ubyte
                default: "7"
                description: Minimum
              compatibleAttributes: [dimmer, uv]
            ---*/
            FxOutput.Slider(0u)
            """.trimIndent(),
        )

        assertEquals(listOf("dimmer", "uv"), metadata.compatibleAttributes)
        assertEquals(1, metadata.parameters.size, "the stray key must not become a parameter")
        assertEquals("7", metadata.parameters.single().default)
        assertEquals("ubyte", metadata.parameters.single().type)
        assertTrue(body.isNotBlank())
    }

    // --- Dimmer ---

    @Test
    fun `Wave's sine oscillates between low and high`() {
        val effect = fx("Wave", "shape" to "SINE", "low" to "0", "high" to "255")

        // sin(0) = 0, normalised to 0.5 — starts at the midpoint rising
        assertEquals(127.toUByte(), effect.calculate(0.0).slider())
        // sin(pi/2) = 1
        assertEquals(255.toUByte(), effect.calculate(0.25).slider())
        // sin(pi) = 0
        assertEquals(127.toUByte(), effect.calculate(0.5).slider())
        // sin(3pi/2) = -1
        assertEquals(0.toUByte(), effect.calculate(0.75).slider())
    }

    @Test
    fun `Wave's sine respects low and high bounds`() {
        val effect = fx("Wave", "shape" to "SINE", "low" to "50", "high" to "200")
        for (i in 0..100) {
            val phase = i / 100.0
            val value = effect.calculate(phase).slider()
            assertTrue(value >= 50u, "Value $value at phase $phase should be >= 50")
            assertTrue(value <= 200u, "Value $value at phase $phase should be <= 200")
        }
    }

    @Test
    fun `Wave's ramp up goes from low to high`() {
        val effect = fx("Wave", "shape" to "RAMP_UP", "low" to "0", "high" to "255", "curve" to "LINEAR")
        assertEquals(0.toUByte(), effect.calculate(0.0).slider())
        assertEquals(127.toUByte(), effect.calculate(0.5).slider())
        assertEquals(255.toUByte(), effect.calculate(1.0).slider())
    }

    @Test
    fun `Wave's ramp down goes from high to low`() {
        val effect = fx("Wave", "shape" to "RAMP_DOWN", "low" to "0", "high" to "255", "curve" to "LINEAR")
        assertEquals(255.toUByte(), effect.calculate(0.0).slider())
        assertEquals(127.toUByte(), effect.calculate(0.5).slider())
        assertEquals(0.toUByte(), effect.calculate(1.0).slider())
    }

    @Test
    fun `a built-in a script makes reports its registry id, not its display name`() {
        // A script's `effect(id)` builds through the registry but never sets the instance's own
        // registrationId, so what a Record stores comes from the effect itself.
        for (id in listOf("Wave", "Flicker", "ColourWave", "Path")) {
            val effect = registry.createFx(id)
            assertEquals(id, effect.registrationId, "$id's effect should carry its registry id")
            val instance = FxInstance(effect, SliderTarget("hex-a", "dimmer"), FxTiming(cycle = 1.0))
            assertEquals(id, instance.fxTypeId, "$id (named '${effect.name}') should be stored by its id")
        }
    }

    @Test
    fun `Wave's triangle rises then falls`() {
        val effect = fx("Wave", "shape" to "TRIANGLE", "low" to "0", "high" to "255", "curve" to "LINEAR")
        assertEquals(0.toUByte(), effect.calculate(0.0).slider())
        assertEquals(255.toUByte(), effect.calculate(0.5).slider())
        assertEquals(0.toUByte(), effect.calculate(1.0).slider())
    }

    @Test
    fun `Wave's pulse follows attack-hold-release envelope`() {
        // attack 0-0.25, hold 0.25-0.75, release 0.75-1.0
        val effect = fx(
            "Wave",
            "shape" to "PULSE", "low" to "0", "high" to "255",
            "attack" to "0.25", "hold" to "0.5", "curve" to "LINEAR",
        )
        assertEquals(0.toUByte(), effect.calculate(0.0).slider())

        val duringAttack = effect.calculate(0.125).slider()
        assertTrue(duringAttack > 0u && duringAttack < 255u, "During attack should be rising, was $duringAttack")

        assertEquals(255.toUByte(), effect.calculate(0.5).slider())
        assertEquals(0.toUByte(), effect.calculate(1.0).slider())
    }

    @Test
    fun `Wave's square alternates between low and high`() {
        val effect = fx("Wave", "shape" to "SQUARE", "low" to "0", "high" to "255", "width" to "0.5")
        assertEquals(255.toUByte(), effect.calculate(0.0).slider())
        assertEquals(255.toUByte(), effect.calculate(0.25).slider())
        assertEquals(255.toUByte(), effect.calculate(0.49).slider())
        assertEquals(0.toUByte(), effect.calculate(0.5).slider())
        assertEquals(0.toUByte(), effect.calculate(0.75).slider())
    }

    @Test
    fun `Wave's narrow square flashes on briefly`() {
        val effect = fx("Wave", "shape" to "SQUARE", "low" to "0", "high" to "255", "width" to "0.1")
        assertEquals(255.toUByte(), effect.calculate(0.0).slider())
        assertEquals(255.toUByte(), effect.calculate(0.05).slider())
        assertEquals(0.toUByte(), effect.calculate(0.1).slider())
        assertEquals(0.toUByte(), effect.calculate(0.5).slider())
        assertEquals(0.toUByte(), effect.calculate(0.99).slider())
    }

    @Test
    fun `the retired ids are gone from the library`() {
        for (id in listOf(
            "Triangle", "Strobe", "ColourPulse", "ZoomBreathe", "Breathe",
            "SineWave", "RampUp", "RampDown", "Ramp", "SquareWave", "Pulse", "DimmerStrobe",
            "ZoomWave", "IrisPulse", "FrostPulse", "FocusPull",
        )) {
            assertEquals(null, registry.getRegistration(id), "$id should no longer be registered")
        }
    }

    /** Breathe's stored rows become Wave a quarter-cycle on: `sin²(πφ)` is a Wave sine at `φ + ¾`. */
    @Test
    fun `Wave's sine a quarter-cycle on is the curve Breathe drew`() {
        val effect = fx("Wave", "shape" to "SINE", "low" to "10", "high" to "250")
        for (i in 0..100) {
            val phase = i / 100.0
            val s = kotlin.math.sin(phase * kotlin.math.PI)
            val breathe = (10 + 240 * s * s).toInt()
            val sine = effect.calculate((phase + 0.75) % 1.0).slider().toInt()
            assertTrue(kotlin.math.abs(breathe - sine) <= 1, "phase $phase: Breathe $breathe, Sine Wave $sine")
        }
    }

    @Test
    fun `Flicker produces varying values within range`() {
        val effect = fx("Flicker", "low" to "50", "high" to "200")
        val values = mutableSetOf<UByte>()
        for (i in 0..100) {
            val phase = i / 100.0
            val value = effect.calculate(phase).slider()
            assertTrue(value >= 50u, "Flicker value $value at phase $phase should be >= 50")
            assertTrue(value <= 200u, "Flicker value $value at phase $phase should be <= 200")
            values.add(value)
        }
        assertTrue(values.size > 1, "Flicker should produce varying values")
    }

    @Test
    fun `every built-in is continuous, so none steps by default`() {
        // The step-chase built-ins were the static effects, removed because a fixed value is the
        // fixture's own property. A new built-in that steps should say so here deliberately.
        val stepping = registry.allRegistrations.filter { registry.createFx(it.id, emptyMap()).defaultTiming == Timing.HEAD }
        assertEquals(emptyList(), stepping.map { it.id })
    }

    // --- Colour ---

    @Test
    fun `RainbowCycle produces full hue rotation`() {
        val effect = fx("RainbowCycle", "saturation" to "1.0", "brightness" to "1.0")

        val atZero = effect.calculate(0.0).colour()
        assertEquals(255, atZero.red)
        assertEquals(0, atZero.blue)

        val atThird = effect.calculate(0.333).colour()
        assertTrue(atThird.green > atThird.red, "At 1/3, green should dominate red")
        assertTrue(atThird.green > atThird.blue, "At 1/3, green should dominate blue")

        val atTwoThirds = effect.calculate(0.666).colour()
        assertTrue(atTwoThirds.blue > atTwoThirds.red, "At 2/3, blue should dominate red")
        assertTrue(atTwoThirds.blue > atTwoThirds.green, "At 2/3, blue should dominate green")
    }

    @Test
    fun `ColourCycle steps through colours`() {
        val effect = fx("ColourCycle", "colours" to "#ff0000,#00ff00,#0000ff", "between" to "CUT")
        assertEquals(Color.RED, effect.calculate(0.0).colour())
        assertEquals(Color.GREEN, effect.calculate(0.4).colour())
        assertEquals(Color.BLUE, effect.calculate(0.7).colour())
    }

    @Test
    fun `ColourCycle with fade produces intermediate colours`() {
        val effect = fx("ColourCycle", "colours" to "#ff0000,#0000ff", "between" to "FADE", "fade" to "1.0")
        val midFade = effect.calculate(0.25).colour()
        assertTrue(midFade.red > 0, "Should have some red, was $midFade")
        assertTrue(midFade.blue > 0, "Should have some blue, was $midFade")
    }

    @Test
    fun `ColourStrobe alternates between on and off colours`() {
        val effect = fx(
            "ColourStrobe",
            "onColour" to "#ffffff", "offColour" to "#000000", "width" to "0.5",
        )
        assertEquals(Color.WHITE, effect.calculate(0.0).colour())
        assertEquals(Color.WHITE, effect.calculate(0.25).colour())
        assertEquals(Color.BLACK, effect.calculate(0.5).colour())
        assertEquals(Color.BLACK, effect.calculate(0.75).colour())
    }

    @Test
    fun `ColourWave oscillates using a sine wave`() {
        val effect = fx("ColourWave", "colourA" to "#ff0000", "colourB" to "#0000ff")

        // sin(0) = 0 → ratio 0.5, so phase 0 is midway between the two colours
        val atStart = effect.calculate(0.0).colour()
        assertTrue(atStart.red in 1..254, "Phase 0 should be between colours, was $atStart")
        assertTrue(atStart.blue in 1..254, "Phase 0 should be between colours, was $atStart")

        val atQuarter = effect.calculate(0.25).colour()
        assertEquals(0, atQuarter.red)
        assertEquals(255, atQuarter.blue)

        val atThreeQuarters = effect.calculate(0.75).colour()
        assertEquals(255, atThreeQuarters.red)
        assertEquals(0, atThreeQuarters.blue)
    }

    @Test
    fun `ColourFade produces linear transition`() {
        val effect = fx(
            "ColourFade",
            "fromColour" to "#000000", "toColour" to "#ffffff",
        )

        val atStart = effect.calculate(0.0).colour()
        assertEquals(0, atStart.red)
        assertEquals(0, atStart.green)
        assertEquals(0, atStart.blue)

        val atEnd = effect.calculate(1.0).colour()
        assertEquals(255, atEnd.red)
        assertEquals(255, atEnd.green)
        assertEquals(255, atEnd.blue)

        val atMid = effect.calculate(0.5).colour()
        assertTrue(atMid.red in 120..135, "Mid should be around 128, was ${atMid.red}")
    }

    @Test
    fun `the FX that bounced by pingPong bounce by Direction at half the cycle`() {
        val fade = registry.getRegistration("ColourFade")!!
        assertTrue(fade.parameters.none { it.name == "pingPong" }, "ColourFade should take no pingPong")
        assertEquals(FxDirection.BOUNCE, fade.defaultDirection)
        assertEquals(CycleLength.TWO_BEATS, fade.defaultCycle)
        assertEquals(FxDirection.BOUNCE, registry.createFx("ColourFade").defaultDirection)
        // The sweeps are Path's presets now, each bouncing at half a bar as the sweep it names did.
        val path = registry.getRegistration("Path")!!
        assertTrue(path.parameters.none { it.name == "pingPong" })
        val sweeps = path.presets.filter { it.name.endsWith("Sweep") }
        assertEquals(listOf("Sweep", "Pan Sweep", "Tilt Sweep"), sweeps.map { it.name })
        for (preset in sweeps) {
            assertEquals(FxDirection.BOUNCE.name to CycleLength.TWO_BEATS, preset.direction to preset.cycle, preset.name)
        }
        val forward = registry.getRegistration("Wave")!!
        assertEquals(FxDirection.FORWARD, forward.defaultDirection)
        assertEquals(CycleLength.FOUR_BEATS, forward.defaultCycle)
    }

    @Test
    fun `ColourFade blends white amber and UV channels`() {
        val effect = fx(
            "ColourFade",
            "fromColour" to "red;w0;a100;uv200",
            "toColour" to "blue;w255;a0;uv0",
        )
        val mid = effect.calculate(0.5).extColour()
        assertTrue(mid.white.toInt() in 120..135, "White should be ~128, was ${mid.white}")
        assertTrue(mid.amber.toInt() in 45..55, "Amber should be ~50, was ${mid.amber}")
        assertTrue(mid.uv.toInt() in 95..105, "UV should be ~100, was ${mid.uv}")
    }

    @Test
    fun `ColourFlicker produces variation around the base colour`() {
        val effect = fx("ColourFlicker", "baseColour" to "#808080", "variation" to "50")
        val colours = mutableSetOf<Color>()
        for (i in 0..100) {
            val colour = effect.calculate(i / 100.0).colour()
            assertTrue(colour.red in 78..178, "Red ${colour.red} should be within 50 of 128")
            assertTrue(colour.green in 78..178, "Green ${colour.green} should be within 50 of 128")
            assertTrue(colour.blue in 78..178, "Blue ${colour.blue} should be within 50 of 128")
            colours.add(colour)
        }
        assertTrue(colours.size > 1, "ColourFlicker should produce varying colours")
    }

    // --- Position ---

    @Test
    fun `Path on Circle produces circular movement`() {
        val effect = fx(
            "Path",
            "shape" to "CIRCLE", "panCentre" to "128", "tiltCentre" to "128", "panSize" to "50", "tiltSize" to "50",
        )
        // cos(0) = 1, sin(0) = 0
        assertEquals(178.toUByte() to 128.toUByte(), effect.calculate(0.0).position())
        // cos(pi/2) = 0, sin(pi/2) = 1
        assertEquals(128.toUByte() to 178.toUByte(), effect.calculate(0.25).position())
        // cos(pi) = -1, sin(pi) = 0
        assertEquals(78.toUByte() to 128.toUByte(), effect.calculate(0.5).position())
    }

    @Test
    fun `Path on Circle stays within valid DMX range`() {
        // Centre plus radius overruns 255 — the effect must clamp, not wrap.
        val effect = fx(
            "Path",
            "shape" to "CIRCLE", "panCentre" to "250", "tiltCentre" to "250", "panSize" to "50", "tiltSize" to "50",
        )
        for (i in 0..100) {
            val (pan, tilt) = effect.calculate(i / 100.0).position()
            assertTrue(pan <= 255u, "Pan should not exceed 255")
            assertTrue(tilt <= 255u, "Tilt should not exceed 255")
        }
    }

    @Test
    fun `Path on Figure 8 sweeps both axes`() {
        val effect = fx(
            "Path",
            "shape" to "FIGURE_8", "panCentre" to "128", "tiltCentre" to "128", "panSize" to "50", "tiltSize" to "30",
        )
        val positions = (0..20).map { effect.calculate(it / 20.0).position() }
        val pans = positions.map { it.first.toInt() }
        val tilts = positions.map { it.second.toInt() }
        assertTrue(pans.max() - pans.min() > 50, "Pan should have significant range")
        assertTrue(tilts.max() - tilts.min() > 30, "Tilt should have significant range")
    }

    @Test
    fun `Path on a Line moves from start to end over one cycle`() {
        val effect = fx(
            "Path",
            "shape" to "LINE", "startPan" to "0", "startTilt" to "0", "endPan" to "255", "endTilt" to "255",
            "curve" to EasingCurve.LINEAR.name,
        )
        assertEquals(0.toUByte() to 0.toUByte(), effect.calculate(0.0).position())
        assertEquals(127.toUByte() to 127.toUByte(), effect.calculate(0.5).position())
        assertEquals(255.toUByte() to 255.toUByte(), effect.calculate(1.0).position())
    }

    @Test
    fun `Path on a level Line only changes pan`() {
        val effect = fx(
            "Path",
            "shape" to "LINE", "startPan" to "50", "endPan" to "200", "startTilt" to "100", "endTilt" to "100",
            "curve" to EasingCurve.LINEAR.name,
        )
        assertEquals(50.toUByte() to 100.toUByte(), effect.calculate(0.0).position())
        assertEquals(200.toUByte() to 100.toUByte(), effect.calculate(1.0).position())
    }

    @Test
    fun `Path on an upright Line only changes tilt`() {
        val effect = fx(
            "Path",
            "shape" to "LINE", "startTilt" to "50", "endTilt" to "200", "startPan" to "100", "endPan" to "100",
            "curve" to EasingCurve.LINEAR.name,
        )
        assertEquals(100.toUByte() to 50.toUByte(), effect.calculate(0.0).position())
        assertEquals(100.toUByte() to 200.toUByte(), effect.calculate(1.0).position())
    }

    @Test
    fun `Path on Random stays within range`() {
        val effect = fx(
            "Path",
            "shape" to "RANDOM", "panCentre" to "128", "tiltCentre" to "128", "panSize" to "50", "tiltSize" to "50",
        )
        for (i in 0..100) {
            val (pan, tilt) = effect.calculate(i / 100.0).position()
            assertTrue(pan >= 78u && pan <= 178u, "Pan $pan should be within [78, 178]")
            assertTrue(tilt >= 78u && tilt <= 178u, "Tilt $tilt should be within [78, 178]")
        }
    }

    // --- Beam ---

    @Test
    fun `Wave's sine drives a zoom between its two levels`() {
        val effect = fx("Wave", "shape" to "SINE", "low" to "40", "high" to "200")
        assertEquals(120.toUByte(), effect.calculate(0.0).slider())
        assertEquals(200.toUByte(), effect.calculate(0.25).slider())
        assertEquals(40.toUByte(), effect.calculate(0.75).slider())
    }

    @Test
    fun `Wave's pulse with a QUAD_OUT curve peaks at high`() {
        val effect = fx(
            "Wave",
            "shape" to "PULSE", "low" to "10", "high" to "150",
            "attack" to "0.25", "hold" to "0.5", "curve" to "QUAD_OUT",
        )
        assertEquals(10.toUByte(), effect.calculate(0.0).slider())
        assertEquals(150.toUByte(), effect.calculate(0.5).slider())
        val rising = (0..5).map { effect.calculate(it * 0.05).slider() }
        assertEquals(rising.sorted(), rising, "the attack should rise")
    }

    @Test
    fun `Wave's ramp up pulls a focus from low to high`() {
        val effect = fx("Wave", "shape" to "RAMP_UP", "low" to "20", "high" to "220", "curve" to "LINEAR")
        assertEquals(20.toUByte(), effect.calculate(0.0).slider())
        assertEquals(120.toUByte(), effect.calculate(0.5).slider())
        assertEquals(220.toUByte(), effect.calculate(1.0).slider())
    }

    @Test
    fun `Wave drives the beam attributes, with their own defaults and presets`() {
        val wave = registry.getRegistration("Wave")!!
        assertEquals("intensity", wave.family)
        assertEquals(listOf("dimmer", "uv", "zoom", "iris", "frost", "focus"), wave.compatibleAttributes)
        assertEquals(FxOutputType.SLIDER, wave.outputType)
        assertEquals(
            mapOf(
                "zoom" to mapOf("low" to "64", "high" to "192"),
                "iris" to mapOf("low" to "0", "high" to "160"),
                "frost" to mapOf("low" to "0", "high" to "160"),
                "focus" to mapOf("low" to "64", "high" to "192"),
            ),
            wave.attributeDefaults,
        )
        val focusPull = wave.presets.single { it.name == "Focus Pull" }
        assertEquals("focus", focusPull.attribute)
        assertEquals(2.0, focusPull.cycle)
        assertEquals(FxDirection.BOUNCE.name, focusPull.direction)
        // A new Chase counts one beat a head, so a head added keeps a head a beat (beats-everywhere plan D6).
        val chase = wave.presets.single { it.name == "Chase" }
        assertEquals(1.0, chase.cycle)
        assertEquals(Timing.HEAD.name, chase.timing)
        assertEquals(
            listOf("Strobe", "Chase", "Zoom Wave", "Iris Pulse", "Frost Pulse", "Focus Pull"),
            wave.presets.map { it.name },
        )
    }

    @Test
    fun `no built-in is filed under beam but Slot Steps drives it`() {
        // Slot Steps drives Beam too (effects plan §3.6), but is filed in the Steps family and steps
        // a setting its row names — it declares only the `setting` sentinel, and emits steps.
        assertEquals(emptyList(), registry.allRegistrations.filter { it.family == "beam" }.map { it.id })
        val slotSteps = registry.getRegistration(SLOT_STEPS_ID)!!
        assertEquals(STEPS_CATEGORY, slotSteps.family)
        assertEquals(STEPS_CATEGORY, registry.getRegistration(PALETTE_STEPS_ID)!!.family)
        assertEquals("beam", stepsFxFamily(SLOT_STEPS_ID, null))
        assertEquals(listOf("setting"), slotSteps.compatibleAttributes)
        assertEquals(FxOutputType.STEPS, slotSteps.outputType)
    }

    // --- Lightning Strike, an Intensity FX since the composite mode went ---

    @Test
    fun `LightningStrike is a standard intensity FX`() {
        val registration = registry.getRegistration("LightningStrike")!!
        assertEquals(FxMode.STANDARD, registration.fxMode)
        assertEquals("intensity", registration.family)
        assertEquals(listOf("dimmer"), registration.compatibleAttributes)
    }

    @Test
    fun `LightningStrike flashes then decays then goes dark`() {
        val effect = fx("LightningStrike", "high" to "255", "low" to "10")

        val flash = effect.calculate(0.02).slider()
        val decay = effect.calculate(0.15).slider()
        val dark = effect.calculate(0.5).slider()

        assertEquals(255.toUByte(), flash, "Flash phase should reach maxBrightness")
        assertTrue(decay < flash, "Decay brightness $decay should be below flash $flash")
        assertEquals(10.toUByte(), dark, "Dark phase should sit at minBrightness")
    }

    /** The decay curve the composite computed, `min + range × (1 − t)²` over 0.05–0.3, unchanged. */
    @Test
    fun `LightningStrike decays on the curve it always had`() {
        val effect = fx("LightningStrike", "high" to "200", "low" to "20")
        for (phase in listOf(0.05, 0.1, 0.175, 0.25, 0.299)) {
            val t = (phase - 0.05) / 0.25
            val expected = (20 + 180 * (1.0 - t) * (1.0 - t)).toInt().toUByte()
            assertEquals(expected, effect.calculate(phase).slider(), "phase $phase")
        }
    }

    // --- Stateful ---

    private fun tick(tickNumber: Long, timestampMs: Long = tickNumber * 20L) =
        MasterClock.ClockTick(
            tickNumber = tickNumber,
            beatNumber = tickNumber / MasterClock.TICKS_PER_BEAT,
            tickInBeat = (tickNumber % MasterClock.TICKS_PER_BEAT).toInt(),
            phase = (tickNumber % MasterClock.TICKS_PER_BEAT).toDouble() / MasterClock.TICKS_PER_BEAT,
            timestampMs = timestampMs,
        )

    @Test
    fun `CandleFlicker stays within bounds over many ticks`() {
        val effect = fx(
            "CandleFlicker",
            "base" to "180", "low" to "100", "high" to "230",
        ) as StatefulFx
        effect.initialize()

        for (i in 0L..500L) {
            val value = effect.calculateStateful(tick(i), deltaMs = 20, FxContext.SINGLE).slider()
            assertTrue(value >= 100u, "Tick $i: value $value below min 100")
            assertTrue(value <= 230u, "Tick $i: value $value above max 230")
        }
    }

    @Test
    fun `CandleFlicker respects custom bounds`() {
        val effect = fx(
            "CandleFlicker",
            "base" to "50", "low" to "20", "high" to "80",
        ) as StatefulFx
        effect.initialize()

        for (i in 0L..200L) {
            val value = effect.calculateStateful(tick(i), deltaMs = 20, FxContext.SINGLE).slider()
            assertTrue(value >= 20u, "Tick $i: value $value below min 20")
            assertTrue(value <= 80u, "Tick $i: value $value above max 80")
        }
    }

    @Test
    fun `CandleFlicker initialize resets towards the base level`() {
        val effect = fx(
            "CandleFlicker",
            "base" to "180", "low" to "100", "high" to "230",
        ) as StatefulFx
        effect.initialize()
        for (i in 0L..100L) {
            effect.calculateStateful(tick(i), deltaMs = 20, FxContext.SINGLE)
        }

        effect.initialize()
        val value = effect.calculateStateful(tick(0), deltaMs = 0, FxContext.SINGLE).slider()
        assertTrue(
            value >= 150u && value <= 210u,
            "After initialize, first value $value should be near baseLevel 180",
        )
    }

    @Test
    fun `CandleFlicker produces varying output over time`() {
        val effect = fx(
            "CandleFlicker",
            "base" to "180", "low" to "100", "high" to "230", "settle" to "0.5",
        ) as StatefulFx
        effect.initialize()

        val values = mutableSetOf<UByte>()
        for (i in 0L..200L) {
            values.add(effect.calculateStateful(tick(i), deltaMs = 20, FxContext.SINGLE).slider())
        }
        assertTrue(values.size > 3, "Expected variation, got only ${values.size} distinct values: $values")
    }

    @Test
    fun `stateful fallback calculate returns a neutral value`() {
        // Nothing calls this in the engine — it exists so a caller without tick context gets a
        // defined answer rather than the effect's uninitialised state.
        assertEquals(0.toUByte(), fx("CandleFlicker").calculate(0.5).slider())
    }
}
