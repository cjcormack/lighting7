package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.models.Timing
import uk.me.cormack.lighting7.sync.LegacyNames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * fx-settings plan P3: no old FX is mapped onto its new form until the old script and the new give
 * the same output for every phase, parameter, Direction and spread. Each old script is compiled from
 * `src/test/resources/fx/legacy/`, exactly as it shipped, and run beside its new form on the
 * parameters [LegacyNames.consolidatedParameters] (session 2's level waves) or [LegacyNames.absorbFx]
 * (session 3's movements, renamed parameters and Colour Cycle's `fadeRatio`) writes for it — what
 * database steps 7 and 8, the importer, MCP and a script's `effect()` all store or run.
 *
 * The phases are each head's as the engine hands them over: the clock at 1/96 of a cycle, less the
 * head's offset for a spread over four heads, read in each Direction on an even and an odd cycle
 * ([FxDirection.apply]). Both FX are pure functions of that phase, so this is every phase a rig
 * would ask either for; a few contexts stand in for the element modes, which reach an FX only
 * through its context.
 */
class LegacyEquivalenceTest {

    private companion object {
        val registry: FxRegistry by lazy {
            FxRegistry().also { FxFileLoader(FxScriptCompiler()).loadBuiltInFx(it) }
        }
        val compiler = FxScriptCompiler()

        /** The old ids, each with its file under `fx/legacy/`. */
        val LEGACY = listOf(
            "SineWave", "RampUp", "RampDown", "Ramp", "SquareWave", "Pulse",
            "DimmerStrobe", "ZoomWave", "IrisPulse", "FrostPulse", "FocusPull",
        )

        val PHASES: List<Double> = (0..96).map { it / 96.0 } + listOf(1e-12, 0.1 - 1e-12, 0.5 - 1e-12, 1.0 - 1e-12)
        val SPREADS = listOf(0.0, 0.5, 1.0, 4.0 / 3.0, 2.0)
        const val HEADS = 4
        val CONTEXTS = listOf(
            FxContext.SINGLE,
            FxContext(groupSize = 4, memberIndex = 2, distributionOffset = 0.5, hasDistributionSpread = true),
            FxContext(groupSize = 12, memberIndex = 7, numDistinctSlots = 3),
        )
    }

    /** One old script compiled as it shipped, as the factory its registration had. */
    private fun legacyFactory(id: String): FxFactory {
        val text = checkNotNull(javaClass.classLoader.getResource("fx/legacy/$id.fx.kts")) { "fx/legacy/$id.fx.kts is missing" }.readText()
        val (metadata, body) = FxFileLoader.parseFxFile(text)
        assertEquals(id, metadata.id)
        val mode = FxMode.valueOf(metadata.fxMode)
        val compiled = compiler.compile(body, mode)
        assertTrue(compiled.isSuccess, "fx/legacy/$id compiles: ${compiled.diagnostics}")
        return ScriptFxAdapter.createFactory(
            compiled, metadata.parameters.map(FxFileParameter::toParameterInfo), metadata.name, FxOutputType.valueOf(metadata.outputType),
        )
    }

    private fun legacy(id: String): Fx = legacyFactory(id)(emptyMap(), null, null)

    /** The parameter maps each row is checked over: the defaults, then a grid of its own parameters. */
    private fun grids(id: String): List<Map<String, String>> {
        val (low, high) = when (id) {
            "DimmerStrobe" -> "offValue" to "onValue"
            "FocusPull" -> "start" to "end"
            else -> "min" to "max"
        }
        val levels = listOf("0" to "255", "40" to "200", "200" to "40", "255" to "0", "17" to "17", "300" to "-4", "" to "", "x" to "y")
        val ratios = listOf("0", "0.05", "0.25", "0.5", "0.9", "1", "1.5", "", "abc")
        val curves = EasingCurve.entries.map { it.name } + listOf("", "not-a-curve", "quad_out")
        val out = ArrayList<Map<String, String>>()
        out += emptyMap()
        for ((l, h) in levels) out += mapOf(low to l, high to h)
        when (id) {
            "SquareWave" -> ratios.forEach { out += mapOf(low to "30", high to "220", "dutyCycle" to it) }
            "DimmerStrobe" -> ratios.forEach { out += mapOf(low to "30", high to "220", "onRatio" to it) }
            "Pulse", "IrisPulse", "FrostPulse" -> {
                for (a in ratios) for (h in listOf("0", "0.3", "0.6", "")) {
                    out += mapOf(low to "10", high to "240", "attackRatio" to a, "holdRatio" to h)
                }
                curves.forEach { out += mapOf(low to "10", high to "240", "curve" to it) }
            }
            "RampUp", "RampDown", "Ramp", "FocusPull" -> curves.forEach { out += mapOf(low to "10", high to "240", "curve" to it) }
        }
        // A parameter the old FX never read changes nothing on either.
        out += mapOf(low to "5", "width" to "0.9", "shape" to "SQUARE")
        return out
    }

    @Test
    fun `every level wave runs as Wave, to the DMX step`() {
        val failures = ArrayList<String>()
        for (id in LEGACY) {
            val oldFactory = legacyFactory(id)
            for (params in grids(id)) {
                val waveParams = checkNotNull(LegacyNames.consolidatedParameters(id, params)) { "$id has no Wave row" }
                val old = oldFactory(params, null, null)
                val wave = registry.createFx(LegacyNames.WAVE, waveParams)
                for (direction in FxDirection.entries) for (cycle in 0L..1L) for (spread in SPREADS) {
                    for (head in 0 until HEADS) for (phase in PHASES) for (context in CONTEXTS) {
                        val member = direction.apply(cyclePhase(phase - spread * head / HEADS), cycle)
                        val expected = old.calculate(member, context)
                        val actual = wave.calculate(member, context)
                        if (expected != actual && failures.size < 20) {
                            failures += "$id $params → $waveParams at $direction cycle $cycle spread $spread head $head " +
                                "phase $phase: old $expected, Wave $actual"
                        }
                    }
                }
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun `Wave's presets start each beam wave as its old FX did`() {
        val wave = checkNotNull(registry.getRegistration(LegacyNames.WAVE))
        for ((preset, old) in listOf("Zoom Wave" to "ZoomWave", "Iris Pulse" to "IrisPulse", "Frost Pulse" to "FrostPulse", "Focus Pull" to "FocusPull")) {
            val p = wave.presets.single { it.name == preset }
            val started = registry.withAttributeDefaults(LegacyNames.WAVE, p.parameters, p.attribute)
            val oldFx = legacy(old)
            val waveFx = registry.createFx(LegacyNames.WAVE, started)
            for (phase in PHASES) assertEquals(oldFx.calculate(phase), waveFx.calculate(phase), "$preset at $phase")
        }
        val focus = wave.presets.single { it.name == "Focus Pull" }
        assertEquals(2.0, focus.cycle)
        assertEquals(FxDirection.BOUNCE.name, focus.direction)
        assertEquals(LegacyNames.consolidatedTiming("FocusPull"), 2.0 to FxDirection.BOUNCE.name)
    }

    @Test
    fun `a Wave on a beam attribute with no levels starts where its old FX did`() {
        for ((attribute, old) in listOf("zoom" to "ZoomWave", "iris" to "IrisPulse", "frost" to "FrostPulse")) {
            val shape = if (old == "ZoomWave") "SINE" else "PULSE"
            val curve = if (old == "ZoomWave") emptyMap() else mapOf("curve" to "QUAD_OUT")
            val started = registry.withAttributeDefaults(LegacyNames.WAVE, mapOf("shape" to shape) + curve, attribute)
            val oldFx = legacy(old)
            val waveFx = registry.createFx(LegacyNames.WAVE, started)
            for (phase in PHASES) assertEquals(oldFx.calculate(phase), waveFx.calculate(phase), "Wave on $attribute at $phase")
        }
    }

    // ─── Session 3: the movements, the renamed parameters and Colour Cycle ──────────────────────────

    /** What step 8 and the importer store for an old FX: [LegacyNames.absorbFx] over a bare row. */
    private fun absorbed(fxType: String, parameters: Map<String, String>): Pair<String, Map<String, String>> {
        val stored = LegacyNames.StoredFx(
            fxType = fxType, family = "", cycle = 4.0, order = "NORMAL", phaseOffset = 0.0,
            parameters = parameters, direction = "FORWARD", runs = null, spread = 1.0,
        )
        val fx = LegacyNames.absorbFx(stored) { null }?.fx ?: stored
        // What a script or MCP runs is what is stored.
        assertEquals(fx.fxType to fx.parameters, LegacyNames.runnableFx(fxType, parameters))
        return fx.fxType to fx.parameters
    }

    /** Every phase a head is asked for, old against new, the first failures in words. */
    private fun compare(oldId: String, grids: List<Map<String, String>>, failures: MutableList<String>) {
        val oldFactory = legacyFactory(oldId)
        for (params in grids) {
            val (newId, newParams) = absorbed(oldId, params)
            val old = oldFactory(params, null, null)
            val new = registry.createFx(newId, newParams)
            for (direction in FxDirection.entries) for (cycle in 0L..1L) for (spread in SPREADS) {
                for (head in 0 until HEADS) for (phase in PHASES) for (context in CONTEXTS) {
                    val member = direction.apply(cyclePhase(phase - spread * head / HEADS), cycle)
                    val expected = old.calculate(member, context).landed()
                    val actual = new.calculate(member, context).landed()
                    if (expected != actual && failures.size < 20) {
                        failures += "$oldId $params → $newId $newParams at $direction cycle $cycle spread $spread head $head " +
                            "phase $phase: old $expected, new $actual"
                    }
                }
            }
        }
    }

    private val BYTES = listOf("0", "17", "128", "200", "255", "300", "-4", "", "x")
    private val CURVES = EasingCurve.entries.map { it.name } + listOf("", "not-a-curve", "sine_in_out")

    /** One parameter at a time over [values], the rest at their defaults, and every parameter at once. */
    private fun oneAtATime(names: List<String>, values: List<String>): List<Map<String, String>> =
        listOf(emptyMap<String, String>()) +
            names.flatMap { name -> values.map { mapOf(name to it) } } +
            values.map { v -> names.associateWith { v } } +
            listOf(names.mapIndexed { i, name -> name to BYTES[i % BYTES.size] }.toMap() + ("stale" to "1"))

    @Test
    fun `every movement runs as Path, to the DMX step`() {
        val failures = ArrayList<String>()
        compare("Circle", oneAtATime(listOf("panCentre", "tiltCentre", "panRadius", "tiltRadius"), BYTES), failures)
        compare("Figure8", oneAtATime(listOf("panCentre", "tiltCentre", "panRadius", "tiltRadius"), BYTES), failures)
        compare("RandomPosition", oneAtATime(listOf("panCentre", "tiltCentre", "panRange", "tiltRange"), BYTES), failures)
        val sweep = oneAtATime(listOf("startPan", "startTilt", "endPan", "endTilt"), BYTES)
        compare("Sweep", sweep + CURVES.map { mapOf("startPan" to "10", "endPan" to "240", "endTilt" to "30", "curve" to it) }, failures)
        compare("PanSweep", oneAtATime(listOf("startPan", "endPan", "tilt"), BYTES) + CURVES.map { mapOf("startPan" to "10", "curve" to it) }, failures)
        compare("TiltSweep", oneAtATime(listOf("startTilt", "endTilt", "pan"), BYTES) + CURVES.map { mapOf("endTilt" to "250", "curve" to it) }, failures)
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun `the renamed parameters run as they did, to the DMX step`() {
        val failures = ArrayList<String>()
        compare("Flicker", oneAtATime(listOf("min", "max"), BYTES), failures)
        compare("LightningStrike", oneAtATime(listOf("minBrightness", "maxBrightness"), BYTES), failures)
        val ratios = listOf("0", "0.05", "0.5", "1", "1.5", "-0.2", "", "abc")
        compare(
            "ColourStrobe",
            ratios.map { mapOf("onRatio" to it, "onColour" to "#ff8000;w40", "offColour" to "#000010") } + emptyMap(),
            failures,
        )
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun `Colour Cycle's fadeRatio runs as between and fade, to the DMX step`() {
        val failures = ArrayList<String>()
        val lists = listOf("#ff0000,#00ff00,#0000ff", "#102030,#f0e0d0", "#ffffff", "", "#ff0000;w128,#00ff00;a40,#0000ff;uv9", "red,blue")
        val ratios = listOf("0", "0.0", "0.25", "0.5", "0.9", "1", "1.5", "-0.5", "", "abc", "NaN")
        compare("ColourCycle", lists.flatMap { colours -> ratios.map { mapOf("colours" to colours, "fadeRatio" to it) } + mapOf("colours" to colours) }, failures)
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
        assertEquals(mapOf("colours" to "#f00,#00f", "between" to "CUT"), absorbed("ColourCycle", mapOf("colours" to "#f00,#00f", "fadeRatio" to "0")).second)
        assertEquals(mapOf("between" to "FADE", "fade" to "0.5"), absorbed("ColourCycle", mapOf("fadeRatio" to "")).second)
        assertEquals(mapOf("between" to "FADE", "fade" to "0.25"), absorbed("ColourCycle", mapOf("fadeRatio" to "0.25")).second)
    }

    /** Colour Cycle's steps as the colour an RGB head lands (wheel-colour-chase plan D2); any other output as it is. */
    /** What a head shows of an output: a colour step as its colour, a position to the coarse byte. */
    private fun FxOutput.landed(): FxOutput = when {
        this is FxOutput.Steps && steps is ColourStepList -> FxOutput.Colour(landedColour())
        this is FxOutput.Position -> FxOutput.Position(pan, tilt)
        else -> this
    }

    private fun outcome(block: () -> FxOutput): String =
        runCatching(block).fold({ it.toString() }, { "throws ${it::class.simpleName}: ${it.message}" })

    @Test
    fun `the stateful flickers run as they did, tick for tick`() {
        val failures = ArrayList<String>()
        val levels = BYTES
        val cases = listOf(
            "CandleFlicker" to oneAtATime(listOf("baseLevel", "min", "max"), levels) +
                listOf("0", "0.5", "0.99", "1.5", "", "abc").map { mapOf("smoothing" to it) },
            "FluorescentFlicker" to oneAtATime(listOf("offLevel", "onLevel"), levels) +
                listOf("0", "100", "800", "5000", "", "abc").map { mapOf("flickerDurationMs" to it) } +
                listOf("0", "0.05", "0.3", "0.95", "2", "", "abc").map { mapOf("flickerSpeed" to it) },
        )
        for ((id, grids) in cases) {
            val oldFactory = legacyFactory(id)
            for (params in grids) {
                val (newId, newParams) = absorbed(id, params)
                assertEquals(id, newId, "$id keeps its id")
                for (context in CONTEXTS) {
                    val old = oldFactory(params, null, null) as StatefulFx
                    val new = registry.createFx(newId, newParams) as StatefulFx
                    old.initialize()
                    new.initialize()
                    for (tick in 0L until 400L) {
                        val clock = MasterClock.ClockTick(tick, tick / 24, (tick % 24).toInt(), (tick % 24) / 24.0, tick * 21)
                        val delta = if (tick == 0L) 0L else 21L
                        // A low above a high throws in Candle Flicker's clamp, old and new alike.
                        val expected = outcome { old.calculateStateful(clock, delta, context) }
                        val actual = outcome { new.calculateStateful(clock, delta, context) }
                        if (expected != actual && failures.size < 20) failures += "$id $params → $newParams at tick $tick: old $expected, new $actual"
                    }
                }
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun `Path's presets start each sweep as its old FX did`() {
        val path = checkNotNull(registry.getRegistration(LegacyNames.PATH))
        for ((preset, old) in listOf("Sweep" to "Sweep", "Pan Sweep" to "PanSweep", "Tilt Sweep" to "TiltSweep")) {
            val p = path.presets.single { it.name == preset }
            val oldFx = legacy(old)
            val pathFx = registry.createFx(LegacyNames.PATH, p.parameters)
            for (phase in PHASES) assertEquals(oldFx.calculate(phase).landed(), pathFx.calculate(phase).landed(), "$preset at $phase")
            assertEquals(2.0 to FxDirection.BOUNCE.name, p.cycle to p.direction, "$preset bounces at half a bar")
            assertEquals(2.0 to FxDirection.BOUNCE.name, LegacyNames.consolidatedTiming(old))
        }
        // Circle and Figure 8 start where they did, Path's defaults being Circle's.
        for ((shape, old) in listOf("CIRCLE" to "Circle", "FIGURE_8" to "Figure8", "RANDOM" to "RandomPosition")) {
            val (_, parameters) = absorbed(old, emptyMap())
            assertEquals(shape, parameters["shape"])
            for (phase in PHASES) assertEquals(legacy(old).calculate(phase).landed(), registry.createFx(LegacyNames.PATH, parameters).calculate(phase).landed())
        }
        assertEquals(null, LegacyNames.consolidatedTiming("Circle"))
    }

    // ─── Beats everywhere session 4: Colour Fade and Colour Wave onto Colour Cycle ───────────────────

    /** Colours with every channel the old FX blended: red, green and blue, and white, amber and UV. */
    private val FROM = "#ff8000;w40;a20;uv200"
    private val TO = "#102030;w250;uv5"

    /** A stored legacy colour row, at the fields [LegacyNames.legacyColourMove] reads. */
    private fun legacyRow(
        fxType: String,
        direction: FxDirection,
        order: String = "NORMAL",
        timing: Timing = Timing.CYCLE,
        runs: Int? = null,
        spread: Double = 1.0,
        phaseOffset: Double = 0.0,
        cycle: Double = 1.0,
        parameters: Map<String, String> = if (fxType == "ColourFade") mapOf("fromColour" to FROM, "toColour" to TO) else mapOf("colourA" to FROM, "colourB" to TO),
    ) = LegacyNames.LegacyColourFx(
        fxType = fxType, parameters = parameters, cycle = cycle, timing = timing.name.takeIf { timing == Timing.HEAD }, cycleUnit = null,
        order = order, phaseOffset = phaseOffset, direction = direction.name, runs = runs, spread = spread, spreadUnit = null,
    )

    /** One run of a stored row: the FX it plays, its instance, its dynamics and its spread's plan over [heads]. */
    private inner class Played(row: LegacyNames.LegacyColourFx, val heads: Int, shape: SpreadShape) {
        val fx: Fx = registry.createFx(row.fxType, row.parameters)
        val dynamics = FxDynamics(
            timing = if (row.timing == Timing.HEAD.name) Timing.HEAD else Timing.CYCLE,
            phaseOffset = row.phaseOffset,
            order = checkNotNull(uk.me.cormack.lighting7.fx.group.SpreadOrder.byName(row.order)),
            direction = checkNotNull(FxDirection.byName(row.direction)),
            runs = row.runs,
            spread = row.spread,
            wings = shape.wings,
            segments = shape.segments,
            parts = shape.parts,
        )
        val instance = FxInstance(fx, ColourTarget("hex"), FxTiming(row.cycle, cycleUnit = CycleUnit.stored(row.cycleUnit)))
        val plan = DistributionPlan.forElements(dynamics.order, heads, dynamics.spreadShape, fx.stepCount)

        val division = FxPhase.memberDivision(instance.runCycle, dynamics, heads, instance.runsPerStep)

        /** Head [i]'s colour at master tick [tick], null where it holds. */
        fun at(tick: Long, i: Int): ExtendedColour? {
            val clock = MasterClock.ClockTick(tick, tick / 24, (tick % 24).toInt(), (tick % 24) / 24.0, tick * 21)
            return colour(instance.calculatePhaseForMember(clock, heads, dynamics, plan.offsets[i]), i)
        }

        /**
         * Head [i]'s colour at [tick] read a hair either side of it — its offset moved by [by] of a cycle — where
         * the FX starts counting at the first tick, as [instance] does.
         */
        fun nudged(tick: Long, i: Int, by: Double): ExtendedColour? =
            colour(FxPhase.beatPhaseAt(tick, FxPhase.ORIGIN_TICK, division, heads, dynamics, plan.offsets[i] + by), i)

        private fun colour(phase: Double, i: Int): ExtendedColour? =
            if (phase.isNaN()) null else fx.calculate(phase, plan.contexts[i]).landedColour()
    }

    /** Whether two heads' readings agree: both holding, or within one DMX step on every channel. */
    private fun agree(a: ExtendedColour?, b: ExtendedColour?): Boolean =
        if (a == null || b == null) a == b else drift(a, b) <= 1

    /** The largest difference on any channel between two colours, in DMX steps. */
    private fun drift(a: ExtendedColour, b: ExtendedColour): Int = listOf(
        a.color.red - b.color.red, a.color.green - b.color.green, a.color.blue - b.color.blue,
        a.white.toInt() - b.white.toInt(), a.amber.toInt() - b.amber.toInt(), a.uv.toInt() - b.uv.toInt(),
    ).maxOf { kotlin.math.abs(it) }

    /**
     * The first place [old] and [new] differ by more than one DMX step on any channel, or hold in one only,
     * over every tick of the old row's cycles past its runs and stagger, on each head; null where none does.
     *
     * A tick that lands exactly on a turn or a run's end is read by each FX a rounding either side of it, and
     * the old Bounce reads its phase and its cycle count apart, so there it can land the far end for a tick.
     * There the two agree if either matches the other read a billionth of a cycle either side.
     */
    private fun firstMiss(old: LegacyNames.LegacyColourFx, new: LegacyNames.LegacyColourFx, heads: Int, shape: SpreadShape = SpreadShape()): String? {
        val before = Played(old, heads, shape.copy(spread = old.spread))
        val after = Played(new, heads, shape.copy(spread = new.spread))
        val cycleTicks = FxPhase.beatCycleTicks(FxPhase.memberDivision(before.instance.runCycle, before.dynamics, heads))
        val cycles = (old.runs ?: 2) + 4
        for (tick in FxPhase.ORIGIN_TICK..FxPhase.ORIGIN_TICK + cycles * cycleTicks) for (i in 0 until heads) {
            val a = before.at(tick, i)
            val b = after.at(tick, i)
            if (agree(a, b)) continue
            val either = listOf(-NUDGE, NUDGE)
            if (either.any { agree(before.nudged(tick, i, it), b) || agree(a, after.nudged(tick, i, it)) }) continue
            return "tick $tick head $i of $heads: old $a, new $b"
        }
        return null
    }

    private fun moved(row: LegacyNames.LegacyColourFx): LegacyNames.LegacyColourFx =
        (LegacyNames.legacyColourMove(row) as? LegacyNames.LegacyColourMove.Moves)?.fx ?: fail("$row stays: ${LegacyNames.legacyColourMove(row)}")

    private val NUDGE = 1e-9

    private val ORDERS = listOf("NORMAL", "UNIFIED", "CENTRE_OUT", "CENTRE_IN", "RANDOM", "PING_PONG", "REVERSE", "POSITIONAL")

    /** Spread, phase offset and runs, each a row of its own beside every Order, Direction, timing and head count. */
    private val SETTINGS: List<Triple<Double, Double, Int?>> = listOf(
        Triple(1.0, 0.0, null), Triple(0.5, 0.3, null), Triple(2.0, 1.25, 2), Triple(1.5, 0.8, 4), Triple(0.0, 0.6, 3), Triple(4.0 / 3, 1.9, 1),
    )

    /**
     * Beats-everywhere plan P2: every row [LegacyNames.legacyColourMove] moves plays within one DMX step
     * of its old FX on every channel (white, amber and UV among them) at every tick, on 1, 3 and 8 heads,
     * under every Order, Direction, timing, spread, phase offset and run count here; every row it keeps
     * is one of the shapes D12 names, each named.
     */
    @Test
    fun `every legacy colour row that moves plays within a DMX step as Colour Cycle, and the rest stay`() {
        val failures = ArrayList<String>()
        val stays = sortedSetOf<String>()
        var compared = 0
        for (fxType in listOf("ColourFade", "ColourWave")) for (direction in FxDirection.entries) for (order in ORDERS) {
            for (timing in Timing.entries) for ((index, settings) in SETTINGS.withIndex()) {
                val (spread, offset, runs) = settings
                val cycle = if (index % 2 == 0) 1.0 else 2.0
                val row = legacyRow(fxType, direction, order, timing, runs, spread, offset, cycle)
                when (val move = LegacyNames.legacyColourMove(row)) {
                    is LegacyNames.LegacyColourMove.Stays -> stays += "$fxType: ${move.why}"
                    is LegacyNames.LegacyColourMove.Moves -> for (heads in listOf(1, 3, 8)) {
                        firstMiss(row, move.fx, heads)?.let { if (failures.size < 20) failures += "$row → ${move.fx}: $it" }
                        compared++
                    }
                    null -> fail("$fxType is a legacy colour FX")
                }
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
        assertTrue(compared > 700, "compared $compared rows")
        assertEquals(
            sortedSetOf(
                "ColourFade: its 1 runs end halfway through a Colour Cycle",
                "ColourFade: its 3 runs end halfway through a Colour Cycle",
                "ColourFade: on Backward it ramps and snaps back, which Colour Cycle cannot draw",
                "ColourFade: on Forward it ramps and snaps back, which Colour Cycle cannot draw",
                "ColourFade: the Ping-pong Order sweeps each cycle, not the doubled one",
                "ColourWave: on Bounce it mirrors the sine every other cycle, which no phase of Colour Cycle's matches",
            ),
            stays,
        )
    }

    @Test
    fun `a moved row plays within a DMX step under Segments, Wings and Parts`() {
        val failures = ArrayList<String>()
        val shapes = listOf(SpreadShape(segments = 2), SpreadShape(wings = 2), SpreadShape(parts = 3), SpreadShape(segments = 2, wings = 2, parts = 2))
        val rows = listOf("ColourFade" to FxDirection.BOUNCE, "ColourWave" to FxDirection.FORWARD, "ColourWave" to FxDirection.BACKWARD)
        for ((fxType, direction) in rows) {
            for (timing in Timing.entries) for (shape in shapes) {
                val row = legacyRow(fxType, direction, timing = timing, spread = 0.75, phaseOffset = 0.4, runs = 2)
                firstMiss(row, moved(row), 8, shape)?.let { failures += "$row under $shape: $it" }
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun `each shape that stays would play otherwise as Colour Cycle`() {
        // Colour Wave on Bounce: neither Bounce nor Forward a quarter on draws its mirrored sine.
        val bounce = legacyRow("ColourWave", FxDirection.BOUNCE)
        val forward = moved(bounce.copy(direction = FxDirection.FORWARD.name))
        assertNotNull(firstMiss(bounce, forward, 3), "Smooth Forward is not Colour Wave on Bounce")
        assertNotNull(firstMiss(bounce, forward.copy(direction = FxDirection.BOUNCE.name), 3), "Smooth on Bounce is not it either")
        // Colour Fade under Ping-pong: the Order sweeps the doubled cycle.
        val pingPong = legacyRow("ColourFade", FxDirection.BOUNCE, order = "PING_PONG")
        assertNotNull(firstMiss(pingPong, moved(pingPong.copy(order = "NORMAL")).copy(order = "PING_PONG"), 8))
        // Colour Fade on Forward: the bounce's Colour Cycle is no ramp.
        val ramp = legacyRow("ColourFade", FxDirection.FORWARD)
        assertNotNull(firstMiss(ramp, moved(ramp.copy(direction = FxDirection.BOUNCE.name)), 3))
        // Odd runs: one run fewer or more of the halved count.
        val odd = legacyRow("ColourFade", FxDirection.BOUNCE, runs = 3)
        val even = moved(odd.copy(runs = 2))
        assertNotNull(firstMiss(odd, even.copy(runs = 1), 3))
        assertNotNull(firstMiss(odd, even.copy(runs = 2), 3))
        // On Head, a cycle of fractional ticks: three heads' 72.72 floor to 72, twice which is not the doubled 145.
        val fractional = legacyRow("ColourFade", FxDirection.BOUNCE, timing = Timing.HEAD, cycle = 1.01)
        assertTrue(LegacyNames.legacyColourMove(fractional) is LegacyNames.LegacyColourMove.Stays)
        assertNotNull(firstMiss(fractional, moved(fractional.copy(cycle = 1.0)).copy(cycle = 2.02), 3))
    }

    @Test
    fun `a Colour Fade on Head of whole ticks moves, whatever its heads`() {
        for (cycle in listOf(1.0 / 3, 1.0 / 24, 1.5, 25.0 / 24)) {
            val row = legacyRow("ColourFade", FxDirection.BOUNCE, timing = Timing.HEAD, cycle = cycle, spread = 0.5, phaseOffset = 0.3)
            for (heads in listOf(1, 3, 7, 8)) assertEquals(null, firstMiss(row, moved(row), heads), "cycle $cycle on $heads heads")
        }
    }

    @Test
    fun `the move reads each colour as the old FX did, and refuses what it cannot carry`() {
        assertEquals(
            mapOf("colours" to "#ff0000,#0000ff", "between" to "FADE", "fade" to "1"),
            moved(legacyRow("ColourFade", FxDirection.BOUNCE, parameters = mapOf("toColour" to " ", "stale" to "1"))).parameters,
            "blank or absent, each colour is its old default; a stale key goes",
        )
        assertEquals(
            mapOf("colours" to "#000000,#ffff00", "between" to "SMOOTH"),
            moved(legacyRow("ColourWave", FxDirection.FORWARD, parameters = mapOf("colourB" to "yellow"))).parameters,
        )
        assertEquals("#ffffff", moved(legacyRow("ColourWave", FxDirection.FORWARD, parameters = mapOf("colourA" to "nonsense"))).parameters["colours"]?.substringBefore(","))
        val palette = legacyRow("ColourFade", FxDirection.BOUNCE, parameters = mapOf("fromColour" to "pal:11111111-1111-4111-8111-111111111111"))
        assertEquals(
            LegacyNames.LegacyColourMove.Stays("'fromColour' names a palette, and Colour Cycle's colours are literal"),
            LegacyNames.legacyColourMove(palette),
        )
        assertTrue(LegacyNames.legacyColourMove(legacyRow("ColourFade", FxDirection.BOUNCE).copy(spreadUnit = "STEP")) is LegacyNames.LegacyColourMove.Stays)
        assertTrue(LegacyNames.legacyColourMove(legacyRow("ColourFade", FxDirection.BOUNCE, cycle = 1.03)) is LegacyNames.LegacyColourMove.Stays, "24.72 ticks, whose double is 49")
        assertTrue(LegacyNames.legacyColourMove(legacyRow("ColourFade", FxDirection.BOUNCE, cycle = 1.0 / 3)) is LegacyNames.LegacyColourMove.Moves, "eight ticks")
        assertEquals(null, LegacyNames.legacyColourMove(legacyRow("ColourCycle", FxDirection.BOUNCE)))

        val fade = moved(legacyRow("ColourFade", FxDirection.BOUNCE, runs = 4, spread = 1.5, phaseOffset = 2.5, cycle = 2.0))
        assertEquals(listOf("ColourCycle", "STEP", "FORWARD", "2.0", "2", "0.75", "0.25"), listOf(fade.fxType, fade.cycleUnit, fade.direction, "${fade.cycle}", "${fade.runs}", "${fade.spread}", "${fade.phaseOffset}"))
        val head = moved(legacyRow("ColourFade", FxDirection.BOUNCE, timing = Timing.HEAD, cycle = 2.0))
        assertEquals(listOf("CYCLE", "HEAD", "4.0"), listOf(head.cycleUnit, head.timing, "${head.cycle}"))
        val wave = moved(legacyRow("ColourWave", FxDirection.BACKWARD, phaseOffset = 0.1, cycle = 4.0))
        assertEquals(listOf("STEP", "BACKWARD", "2.0", "0.85"), listOf(wave.cycleUnit, wave.direction, "${wave.cycle}", "%.2f".format(wave.phaseOffset)))
    }

    /** Colour Wave and Colour Fade stay registered for the rows that stay, kept from every listing; each preset starts Colour Cycle. */
    @Test
    fun `Colour Wave and Colour Fade stay registered and legacy`() {
        for (id in listOf("ColourWave", "ColourFade")) {
            val registration = assertNotNull(registry.getRegistration(id), "$id still runs what is stored")
            assertTrue(registration.legacy, "$id is legacy")
            assertTrue(registry.getLibrary().single { it.name == id }.legacy)
            assertEquals(null, LegacyNames.absorbFx(LegacyNames.StoredFx(id, "colour", 4.0, "NORMAL", 0.0, emptyMap(), "FORWARD", null, 1.0)) { null })
            assertTrue(!LegacyNames.isRetiredFxId(id))
        }
        val presets = checkNotNull(registry.getRegistration("ColourCycle")).presets.associateBy { it.name }
        assertEquals(mapOf("colours" to "#ff0000,#0000ff", "between" to "FADE", "fade" to "1"), presets.getValue("Colour Fade").parameters)
        assertEquals(2.0, presets.getValue("Colour Fade").cycle, "the old fade's two-beat bounce: two beats a colour")
        assertEquals(CycleUnit.STEP.name, presets.getValue("Colour Fade").cycleUnit)
        assertEquals(mapOf("colours" to "#000000,#ffffff", "between" to "SMOOTH"), presets.getValue("Colour Wave").parameters)
        assertEquals(mapOf("between" to "SPLIT", "fade" to "0.5"), presets.getValue("Split Chase").parameters, "Split Chase splits halfway")
    }
}
