package uk.me.cormack.lighting7.sync

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import uk.me.cormack.lighting7.fx.CycleUnit
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** §4.2's rewrites of one stored FX (terminology plan), as database step 4 and the importer share them. */
class LegacyNamesTest {

    private fun fx(
        fxType: String,
        parameters: Map<String, String> = emptyMap(),
        category: String = "intensity",
        cycle: Double = 4.0,
        distribution: String = "NORMAL",
        phaseOffset: Double = 0.0,
        direction: String = "FORWARD",
        runs: Int? = null,
        spread: Double = 1.0,
    ) = LegacyNames.StoredFx(fxType, category, cycle, distribution, phaseOffset, parameters, direction, runs, spread)

    private val red = UUID.fromString("00000000-0000-0000-0000-00000000000a")
    private val blue = UUID.fromString("00000000-0000-0000-0000-00000000000b")
    private val effectPalette = UUID.fromString("00000000-0000-0000-0000-00000000000c")
    private val palettes = mapOf(
        red to LegacyNames.Palette("Red", listOf(LegacyNames.PaletteRow("rgbColour", "#ff0000;policy=rgbonly", true)), false),
        blue to LegacyNames.Palette("Blue", listOf(LegacyNames.PaletteRow("rgbColour", "#0000ff;policy=rgbonly", true)), false),
        effectPalette to LegacyNames.Palette("Chase", emptyList(), true),
    )

    /** A script FX definition this project holds: a colour output with a colourList of its own. */
    private val definitions = mapOf("MyChase" to LegacyNames.Definition("COLOUR", setOf("steps")))

    private fun rewrite(fx: LegacyNames.StoredFx, absentPingPongIsOn: Boolean = true) =
        LegacyNames.rewriteFx(fx, LegacyNames.Context(palettes::get, definitions::get, absentPingPongIsOn))

    @Test
    fun `the renamed ids take their new names, however a row spelled them`() {
        for ((old, new) in listOf("Triangle" to "Ramp", "Colour Pulse" to "ColourWave", "strobe" to "DimmerStrobe", "ZoomBreathe" to "ZoomWave")) {
            assertEquals(new, rewrite(fx(old))?.fx?.fxType, old)
        }
        assertNull(rewrite(fx("SineWave")), "an FX holding no old name is left alone")
    }

    @Test
    fun `Breathe is Sine Wave a quarter-cycle on, Forward`() {
        val out = assertNotNull(rewrite(fx("Breathe", mapOf("min" to "10", "max" to "200"), phaseOffset = 0.5, direction = "BOUNCE"))).fx
        assertEquals("SineWave", out.fxType)
        assertEquals(mapOf("min" to "10", "max" to "200"), out.parameters)
        assertEquals(0.25, out.phaseOffset, 1e-12)
        assertEquals("FORWARD", out.direction)
    }

    @Test
    fun `pingPong on is Bounce at half the cycle, its phase offset, spread and runs doubled`() {
        val stored = fx("Sweep", mapOf("startPan" to "0", "pingPong" to "true"), category = "position", cycle = 4.0, phaseOffset = 0.75, runs = 2, spread = 0.5)
        val out = assertNotNull(rewrite(stored)).fx
        assertEquals(2.0, out.cycle)
        assertEquals(1.5, out.phaseOffset, 1e-12, "kept modulo 2: Bounce's parity is part of where each head is")
        assertEquals(1.0, out.spread)
        assertEquals(4, out.runs)
        assertEquals("BOUNCE", out.direction)
        assertEquals(mapOf("startPan" to "0"), out.parameters)
    }

    @Test
    fun `a pingPong spread above 1 stops at 2, and says so`() {
        val result = assertNotNull(rewrite(fx("PanSweep", mapOf("pingPong" to "true"), spread = 1.5)))
        assertEquals(2.0, result.fx.spread)
        assertTrue(result.notes.any { "150 %" in it && "200 %" in it }, "${result.notes}")
    }

    @Test
    fun `pingPong off is dropped and nothing else moves`() {
        val result = assertNotNull(rewrite(fx("ColourFade", mapOf("pingPong" to "false", "fromColour" to "#000000"))))
        assertEquals(fx("ColourFade", mapOf("fromColour" to "#000000")), result.fx)
    }

    @Test
    fun `a blank or unreadable pingPong was on, as TypedParams read it`() {
        for (raw in listOf("", "TRUE", "yes")) {
            assertEquals("BOUNCE", rewrite(fx("FocusPull", mapOf("pingPong" to raw)))?.fx?.direction, "'$raw'")
        }
    }

    @Test
    fun `an absent pingPong was on in a database, and is today's in an archive`() {
        assertEquals("BOUNCE", rewrite(fx("TiltSweep"), absentPingPongIsOn = true)?.fx?.direction)
        assertNull(rewrite(fx("TiltSweep", direction = "BOUNCE", cycle = 2.0), absentPingPongIsOn = false))
    }

    @Test
    fun `the Ping-pong Order's sweep moves with the halved cycle, and is noted`() {
        val result = assertNotNull(rewrite(fx("Sweep", mapOf("pingPong" to "true"), distribution = "PING_PONG")))
        assertTrue(result.notes.any { "Ping-pong" in it }, "${result.notes}")
    }

    @Test
    fun `a Colour Cycle over palettes alone is Palette Steps over them, with its fade`() {
        val stored = fx("ColourCycle", mapOf("colours" to "pal:$red, pal:$blue", "fadeRatio" to "0.2"), category = "colour")
        val result = assertNotNull(rewrite(stored))
        assertEquals("PaletteSteps", result.fx.fxType)
        assertEquals("colour", result.fx.family)
        assertEquals(mapOf("palettes" to "pal:$red,pal:$blue", "fadeRatio" to "0.2"), result.fx.parameters)
        assertTrue(result.notes.isNotEmpty(), "D14's change of output is noted")
    }

    @Test
    fun `a mixed Colour Cycle takes each palette's colour now, dropping one that names none`() {
        val stored = fx("ColourCycle", mapOf("colours" to "pal:$red,#00ff00,pal:$effectPalette,pal:not-a-uuid"), category = "colour")
        val result = assertNotNull(rewrite(stored))
        assertEquals("ColourCycle", result.fx.fxType)
        assertEquals("#ff0000,#00ff00", result.fx.parameters["colours"])
        assertEquals(2, result.notes.size, "${result.notes}")
    }

    @Test
    fun `a Colour Cycle over palettes it cannot step reads each as a colour instead`() {
        val missing = UUID.randomUUID()
        val result = assertNotNull(rewrite(fx("ColourCycle", mapOf("colours" to "pal:$red,pal:$missing"), category = "colour")))
        assertEquals("ColourCycle", result.fx.fxType)
        assertEquals("#ff0000", result.fx.parameters["colours"])
    }

    @Test
    fun `a Colour Cycle whose palettes all name no colour is black, as it played`() {
        val result = assertNotNull(rewrite(fx("ColourCycle", mapOf("colours" to "pal:$effectPalette,pal:not-a-uuid"), category = "colour")))
        assertEquals("#000000", result.fx.parameters["colours"], "never blank, which would read as the default cycle")
    }

    @Test
    fun `a Colour Cycle over one palette takes its colour, since Palette Steps steps two or more`() {
        val result = assertNotNull(rewrite(fx("ColourCycle", mapOf("colours" to "pal:$red"), category = "colour")))
        assertEquals("ColourCycle", result.fx.fxType)
        assertEquals("#ff0000", result.fx.parameters["colours"])
    }

    @Test
    fun `a script FX's colourList takes each palette's colour, and its id is never renamed`() {
        val result = assertNotNull(rewrite(fx("MyChase", mapOf("steps" to "pal:$blue,#00ff00", "pingPong" to "true"), category = "composite")))
        assertEquals("MyChase", result.fx.fxType)
        assertEquals("#0000ff,#00ff00", result.fx.parameters["steps"])
        assertEquals("true", result.fx.parameters["pingPong"], "a script FX's own parameter is its own")
        assertEquals("colour", result.fx.family, "a composite is filed under the family of its output")
    }

    @Test
    fun `a write naming an old name is refused, so no row written today is rewritten on import`() {
        assertEquals("'Triangle' is now Wave, shape TRIANGLE", LegacyNames.writeProblem("Triangle", emptyMap()))
        assertEquals("'Ramp' is now Wave, shape TRIANGLE", LegacyNames.writeProblem("Ramp", emptyMap()))
        assertEquals("'Colour Pulse' is now 'ColourWave'", LegacyNames.writeProblem("Colour Pulse", emptyMap()))
        assertNotNull(LegacyNames.writeProblem("Breathe", emptyMap()))
        assertNotNull(LegacyNames.writeProblem("Sweep", mapOf("pingPong" to "false")))
        assertEquals("'Sweep' is now Path, shape LINE", LegacyNames.writeProblem("Sweep", mapOf("startPan" to "0")))
        assertEquals("'Figure 8' is now Path, shape FIGURE_8", LegacyNames.writeProblem("Figure 8", emptyMap()))
        assertNull(LegacyNames.writeProblem("Path", mapOf("shape" to "LINE", "startPan" to "0")))
        assertNull(LegacyNames.writeProblem("Wave", mapOf("shape" to "TRIANGLE")))
        assertEquals("'min' is now 'low'", LegacyNames.writeProblem("Flicker", mapOf("min" to "10")))
        assertEquals("'smoothing' is now 'settle'", LegacyNames.writeProblem("Candle Flicker", mapOf("smoothing" to "0.5")))
        assertEquals("'onRatio' is now 'width'", LegacyNames.writeProblem("ColourStrobe", mapOf("onRatio" to "0.5")))
        assertEquals("'fadeRatio' is now 'between' and 'fade'", LegacyNames.writeProblem("ColourCycle", mapOf("fadeRatio" to "0.5")))
        assertNull(LegacyNames.writeProblem("Flicker", mapOf("low" to "10")))
        assertNull(LegacyNames.writeProblem("PaletteSteps", mapOf("fadeRatio" to "0.5")), "Palette Steps keeps its fadeRatio")
        assertEquals("'panCenter' is now 'panCentre'", LegacyNames.writeProblem("Path", mapOf("panCenter" to "1")))
        assertNull(LegacyNames.writeProblem("MyChase", mapOf("pingPong" to "true")), "a script FX's own parameter")
        assertNotNull(LegacyNames.writeProblem("ColourCycle", mapOf("colours" to "tmpl:u,#ff0000")))
        assertNull(LegacyNames.writeProblem("ColourCycle", mapOf("colours" to "pal:u,#ff0000")))
        assertEquals("family 'dimmer' is now 'intensity'", LegacyNames.writeProblem("Wave", emptyMap(), family = "dimmer"))
        assertNotNull(LegacyNames.familyProblem("palette"))
        assertNull(LegacyNames.familyProblem("intensity"))
    }

    @Test
    fun `a retired id is matched as the registry matches one`() {
        for (id in listOf("Triangle", "strobe", "Zoom Breathe", "breathe", "DimmerStrobe", "sine wave")) {
            assertTrue(LegacyNames.isRetiredFxId(id), id)
        }
        assertTrue(!LegacyNames.isRetiredFxId("Wave"))
        assertTrue(LegacyNames.isRetiredFxId("pan sweep"))
        assertTrue(!LegacyNames.isRetiredFxId("Path"))
        assertTrue(!LegacyNames.isRetiredFxId("ColourFade"), "Colour Fade stays registered, as legacy")
    }

    @Test
    fun `a script's or a tool's old name runs as today's`() {
        assertEquals(
            "Path" to mapOf("shape" to "LINE", "startPan" to "64", "endPan" to "192", "startTilt" to "90", "endTilt" to "90", "curve" to "SINE_IN_OUT"),
            LegacyNames.runnableFx("PanSweep", mapOf("tilt" to "90")),
        )
        assertEquals("Flicker" to mapOf("low" to "40", "high" to "255"), LegacyNames.runnableFx("Flicker", mapOf("min" to "40", "high" to "255")))
        assertEquals("Flicker" to mapOf("low" to "40"), LegacyNames.runnableFx("Flicker", mapOf("low" to "40")))
        assertEquals(
            "ColourCycle" to mapOf("colours" to "red", "between" to "CUT"),
            LegacyNames.runnableFx("ColourCycle", mapOf("colours" to "red", "fadeRatio" to "0")),
        )
        assertEquals("ColourFade" to emptyMap<String, String>(), LegacyNames.runnableFx("ColourFade", emptyMap()))
    }

    @Test
    fun `a renamed parameter beside its new name gives way to the old, which is the one the FX read`() {
        val result = assertNotNull(LegacyNames.absorbFx(fx("Flicker", mapOf("min" to "40", "low" to "90"))) { null })
        assertEquals(mapOf("low" to "40"), result.fx.parameters)
    }

    @Test
    fun `a key under a new name an old FX never read goes from a row written before the renames, and stays in one written since`() {
        // Fluorescent Flicker read `onLevel`, so a stray `high` beside `offLevel` ran at 255; kept, it would run at 50.
        val fluorescent = assertNotNull(LegacyNames.absorbFx(fx("FluorescentFlicker", mapOf("offLevel" to "10", "high" to "50"))) { null })
        assertEquals(mapOf("low" to "10"), fluorescent.fx.parameters)
        assertTrue(fluorescent.changes.any { "'high' named nothing it read" in it }, "${fluorescent.changes}")
        // A Flicker holding only a new name, and a Colour Cycle a `between` and no `fadeRatio`, read neither.
        assertEquals(emptyMap(), assertNotNull(LegacyNames.absorbFx(fx("Flicker", mapOf("low" to "40"))) { null }).fx.parameters)
        assertEquals(
            mapOf("colours" to "red,blue"),
            assertNotNull(LegacyNames.absorbFx(fx("ColourCycle", mapOf("colours" to "red,blue", "between" to "CUT"))) { null }).fx.parameters,
        )
        // Written since, a new name is meant.
        assertNull(LegacyNames.absorbFx(fx("Flicker", mapOf("low" to "40")), writtenBefore = false) { null })
        assertNull(LegacyNames.absorbFx(fx("ColourCycle", mapOf("between" to "CUT")), writtenBefore = false) { null })
        assertEquals(
            mapOf("low" to "10", "high" to "50"),
            assertNotNull(LegacyNames.absorbFx(fx("FluorescentFlicker", mapOf("offLevel" to "10", "high" to "50")), writtenBefore = false) { null }).fx.parameters,
        )
    }

    @Test
    fun `an old movement's centre under its US spelling is read as its centre`() {
        assertEquals("40", LegacyNames.runnableFx("Circle", mapOf("panCenter" to "40")).second["panCentre"])
        assertEquals("40", LegacyNames.consolidatedParameters("Figure 8", mapOf("tiltCenter" to "40"))!!["tiltCentre"])
    }

    @Test
    fun `a script FX definition named as a movement is never rewritten`() {
        assertNull(LegacyNames.absorbFx(fx("Circle", mapOf("panRadius" to "4"))) { LegacyNames.Definition("POSITION", emptySet()) })
        assertNull(LegacyNames.absorbFx(fx("Flicker", mapOf("min" to "4"))) { LegacyNames.Definition("SLIDER", emptySet()) })
    }

    @Test
    fun `Lightning Strike leaves the composite category and the colours it never applied`() {
        val stored = fx(
            "LightningStrike",
            mapOf("maxBrightness" to "255", "flashColour" to "#ffffff", "decayColour" to "#5064ff", "ambientColour" to "#000000"),
            category = "composite",
        )
        val out = assertNotNull(rewrite(stored)).fx
        assertEquals("intensity", out.family)
        assertEquals(mapOf("maxBrightness" to "255"), out.parameters)
    }

    @Test
    fun `SPLIT reads as CENTRE_IN`() {
        assertEquals("CENTRE_IN", rewrite(fx("Pulse", distribution = "SPLIT"))?.fx?.order)
        assertEquals("CENTRE_IN", LegacyNames.order("split"))
    }

    @Test
    fun `a rewritten FX holds no old name, so a second pass leaves it alone`() {
        val stored = listOf(
            fx("Breathe"),
            fx("Triangle", distribution = "SPLIT"),
            fx("Sweep", mapOf("pingPong" to "true")),
            fx("ColourCycle", mapOf("colours" to "pal:$red,pal:$blue")),
            fx("ColourCycle", mapOf("colours" to "pal:$red,#00ff00")),
            fx("LightningStrike", mapOf("flashColour" to "#ffffff"), category = "composite"),
        )
        for (each in stored) {
            val once = assertNotNull(rewrite(each), each.fxType).fx
            assertNull(rewrite(once, absentPingPongIsOn = false), "${each.fxType} rewrote twice")
        }
    }

    @Test
    fun `an older desk's bouncing FX with no pingPong is spelled out as on, never a project's own FX`() {
        val json = """{"effects":[{"beatDivision":4.0,"effectType":"Pan Sweep"},{"beatDivision":1.0,"effectType":"Sweep","parameters":{"pingPong":"false"}},{"beatDivision":1.0,"effectType":"Mine"}]}"""
        val out = canonicalJson.parseToJsonElement(assertNotNull(LegacyNames.spellOutAbsentPingPong(json, emptySet())))
        val parameters = out.jsonObject.getValue("effects").jsonArray.map { effect ->
            effect.jsonObject["parameters"]?.jsonObject?.mapValues { (_, value) -> value.jsonPrimitive.content }
        }
        assertEquals(listOf(mapOf("pingPong" to "true"), mapOf("pingPong" to "false"), null), parameters)
        assertNull(LegacyNames.spellOutAbsentPingPong(json, setOf("PanSweep")))
    }

    @Test
    fun `the composite mode and script type map to the standard ones`() {
        assertEquals("STANDARD", LegacyNames.fxMode("COMPOSITE"))
        assertEquals("STATEFUL", LegacyNames.fxMode("STATEFUL"))
        assertEquals("FX_CALC", LegacyNames.scriptType("FX_CALC_COMPOSITE"))
        assertEquals("GENERAL", LegacyNames.scriptType("GENERAL"))
    }

    // ─── The archive in the glossary's words (formatVersion 38) ─────────────────

    @Test
    fun `an old folder reads as today's, and today's has its old names`() {
        assertEquals("palettes", LegacyNames.folder("templates"))
        assertEquals("cueAdHocFx", LegacyNames.folder("cueAdHocEffects"))
        assertEquals("cueAttributeAssignments", LegacyNames.folder("cuePropertyAssignments"))
        assertEquals("looks", LegacyNames.folder("looks"))
        assertEquals(listOf("templates"), LegacyNames.oldFolders("palettes"))
        assertEquals(emptyList(), LegacyNames.oldFolders("looks"))
    }

    @Test
    fun `a v37 Look's FX and rows take today's fields and values`() {
        val old = """{"effects":[{"beatDivision":2.0,"blendMode":"OVERRIDE","blocks":2,"category":"dimmer","distribution":"CENTER_OUT",""" +
            """"effectType":"Pulse","groups":3,"nShot":4,"parameters":{"colour":"tmpl:$red"},"propertyName":"dimmer","size":0.5,""" +
            """"stepTiming":true,"targetKey":"front","targetType":"group","uuid":"e"}],"name":"L",""" +
            """"rows":[{"propertyName":"rgbColour","targetKey":"hex-1","targetType":"fixture","uuid":"r","value":"tmpl:$blue"}],"uuid":"l"}"""
        val now = canonicalJson.parseToJsonElement(LegacyNames.record("looks", old)).jsonObject
        val fx = now.getValue("fx").jsonArray.single().jsonObject
        assertEquals(
            mapOf(
                "cycle" to "2.0", "blendMode" to "OVERRIDE", "segments" to "2", "family" to "intensity", "order" to "CENTRE_OUT",
                "fxType" to "Pulse", "parts" to "3", "runs" to "4", "attribute" to "dimmer", "amount" to "0.5", "timing" to "HEAD",
                "targetKey" to "front", "targetType" to "group", "uuid" to "e",
            ),
            fx.filterKeys { it != "parameters" }.mapValues { it.value.jsonPrimitive.content },
        )
        assertEquals("pal:$red", fx.getValue("parameters").jsonObject.getValue("colour").jsonPrimitive.content)
        val row = now.getValue("rows").jsonArray.single().jsonObject
        assertEquals("rgbColour", row.getValue("attribute").jsonPrimitive.content)
        assertEquals("pal:$blue", row.getValue("value").jsonPrimitive.content)
        assertTrue("effects" !in now)
    }

    @Test
    fun `a record already in today's words keeps its bytes`() {
        val old = """{"effect":{"beatDivision":1.0,"blendMode":"OVERRIDE","category":"colour","distribution":"LINEAR","effectType":"ColourWave","uuid":"x"},"name":"P","uuid":"p"}"""
        val once = LegacyNames.record("palettes", old)
        assertTrue(once != old && "\"fx\"" in once && "NORMAL" in once, once)
        assertTrue(LegacyNames.record("palettes", once) === once, "nothing old left to move")
    }

    @Test
    fun `layers, pads, speed masters and FX definitions take today's fields`() {
        fun fields(folder: String, json: String) = canonicalJson.parseToJsonElement(LegacyNames.record(folder, json)).jsonObject
        assertEquals(
            setOf("cueUuid", "paletteUuid", "attributeMask", "uuid"),
            fields("cueLayers", """{"cueUuid":"c","propertyMask":"INTENSITY","templateUuid":"t","uuid":"l"}""").keys,
        )
        val page = fields("buskPages", """{"columns":[{"banks":[{"pads":[{"templateUuid":"t","uuid":"p"}],"uuid":"b"}],"uuid":"c"}],"name":"A","uuid":"g"}""")
        assertTrue("\"paletteUuid\":\"t\"" in page.toString() && "templateUuid" !in page.toString(), "$page")
        val master = fields("speedMasters", """{"masterIndex":1,"name":"M","usage":"dimmer","uuid":"m"}""")
        assertEquals("intensity", master.getValue("family").jsonPrimitive.content)
        val definition = fields(
            "fxDefinitions",
            """{"category":"palette","compatibleProperties":["dimmer"],"defaultStepTiming":true,"effectId":"mine","effectMode":"STATEFUL","name":"Mine","outputType":"SLIDER","script":"","uuid":"d"}""",
        )
        assertEquals(
            mapOf("family" to "steps", "defaultTiming" to "HEAD", "fxId" to "mine", "fxMode" to "STATEFUL"),
            definition.filterKeys { it in setOf("family", "defaultTiming", "fxId", "fxMode") }.mapValues { it.value.jsonPrimitive.content },
        )
        assertEquals(listOf("dimmer"), definition.getValue("compatibleAttributes").jsonArray.map { it.jsonPrimitive.content })
        val defaults = fields(
            "fxDefinitions",
            """{"category":"colour","effectId":"c","name":"C","outputType":"COLOUR","parameters":[{"defaultValue":"tmpl:u","name":"colours"}],"script":"","uuid":"e"}""",
        )
        assertEquals("pal:u", defaults.getValue("parameters").jsonArray.single().jsonObject.getValue("defaultValue").jsonPrimitive.content)
    }

    @Test
    fun `a surface binding's names move, its payload's bytes otherwise kept`() {
        assertEquals("""{"type":"pressPalette","paletteUuid":"u"}""", LegacyNames.bindingPayload("""{"type":"pressTemplate","templateUuid":"u"}"""))
        assertEquals("""{"type":"stackFxAmount","stackId":3}""", LegacyNames.bindingPayload("""{"type":"stackEffectSize","stackId":3}"""))
        val untouched = """{"type": "applyLook", "lookUuid": "l"}"""
        assertTrue(LegacyNames.bindingPayload(untouched) === untouched)
        val binding = canonicalJson.parseToJsonElement(
            LegacyNames.record("controlSurfaceBindings", """{"targetPayload":"{\"type\":\"pressTemplate\",\"templateUuid\":\"u\"}","targetType":"pressTemplate","uuid":"b"}"""),
        ).jsonObject
        assertEquals("pressPalette", binding.getValue("targetType").jsonPrimitive.content)
        assertEquals("""{"type":"pressPalette","paletteUuid":"u"}""", binding.getValue("targetPayload").jsonPrimitive.content)
    }

    @Test
    fun `an old palette reference reads as today's, whatever its case, and nothing else does`() {
        assertEquals("pal:$red,pal:$blue", LegacyNames.paletteRefs("tmpl:$red,TMPL:$blue"))
        assertEquals("notmpl:x", LegacyNames.paletteRefs("notmpl:x"))
    }

    @Test
    fun `an archive before v38 that says no FX library read an absent pingPong as on`() {
        assertTrue(LegacyNames.absentPingPongIsOn(37, null))
        assertTrue(LegacyNames.absentPingPongIsOn(37, 1))
        assertTrue(!LegacyNames.absentPingPongIsOn(37, 2))
        assertTrue(!LegacyNames.absentPingPongIsOn(38, null))
    }

    @Test
    fun `a record in an old folder is keyed by today's`() {
        val snapshots = RecordHasher.fromBlobs(mapOf("templates/$red.json" to "{}", "tombstones/cueAdHocEffects/$blue.json" to "{}"))
        assertEquals(setOf(RecordKey("palettes", red), RecordKey("cueAdHocFx", blue)), snapshots.keys)
    }
    @Test
    fun `a surface binding's attribute targets take today's names, a flash's nested one too`() {
        assertEquals("fixtureAttribute", LegacyNames.bindingType("fixtureProperty"))
        assertEquals("groupAttribute", LegacyNames.bindingType("groupProperty"))
        assertEquals("selectionAttribute", LegacyNames.bindingType("selectionProperty"))
        assertEquals(
            """{"type":"fixtureAttribute","fixtureKey":"hex-1","attribute":"dimmer"}""",
            LegacyNames.bindingPayload("""{"type":"fixtureProperty","fixtureKey":"hex-1","propertyName":"dimmer"}"""),
        )
        assertEquals(
            """{"type":"encoderBankSet","attribute":"pan"}""",
            LegacyNames.bindingPayload("""{"type":"encoderBankSet","propertyName":"pan"}"""),
        )
        assertEquals(
            """{"type":"flash","target":{"type":"groupAttribute","groupName":"wash","attribute":"dimmer"},"max":200}""",
            LegacyNames.bindingPayload("""{"type":"flash","target":{"type":"groupProperty","groupName":"wash","propertyName":"dimmer"},"max":200}"""),
        )
        val today = """{"type":"selectionAttribute","attribute":"pan"}"""
        assertTrue(LegacyNames.bindingPayload(today) === today, "a payload in today's words keeps its bytes")
    }

    @Test
    fun `only the position FX's centres take the UK spelling`() {
        assertEquals(
            mapOf("panCentre" to "100", "tiltCentre" to "140", "panRadius" to "30"),
            LegacyNames.centreParameters("Circle", mapOf("panCenter" to "100", "tiltCenter" to "140", "panRadius" to "30")),
        )
        assertEquals(mapOf("panCentre" to "1"), LegacyNames.centreParameters("random_position", mapOf("panCenter" to "1")))
        assertEquals(mapOf("panCenter" to "1"), LegacyNames.centreParameters("MyOrbit", mapOf("panCenter" to "1")))
        assertEquals("'panCenter' is now 'panCentre'", LegacyNames.writeProblem("Path", mapOf("panCenter" to "128")))
        assertNull(LegacyNames.writeProblem("Path", mapOf("panCentre" to "128")))
    }

    @Test
    fun `an archived position FX's centres are read at today's names`() {
        val look = """{"fx":[{"fxType":"Circle","parameters":{"panCenter":"100","tiltCenter":"140"},"uuid":"x"}],"name":"Swirl","uuid":"y"}"""
        val read = canonicalJson.parseToJsonElement(LegacyNames.record("looks", look)).jsonObject
        val parameters = read["fx"]!!.jsonArray.single().jsonObject["parameters"]!!.jsonObject
        assertEquals(setOf("panCentre", "tiltCentre"), parameters.keys)
    }

    @Test
    fun `the retired ids are the shared vector the client mints around`() {
        val vector = kotlinx.serialization.json.Json.parseToJsonElement(
            javaClass.getResource("/fx/retiredFxIds.fixture.json")!!.readText(),
        ).jsonObject.getValue("ids").jsonArray.map { it.jsonPrimitive.content }.toSet()
        assertEquals(vector, LegacyNames.retiredFxIds)
    }

    @Test
    fun `a step FX's whole cycle becomes its step, except on Each head or with no step (beat-timing plan D13)`() {
        assertEquals(4.0 / 3 to CycleUnit.STEP, LegacyNames.perStepCycle(4.0, null, 3))
        assertEquals(2.0 to CycleUnit.STEP, LegacyNames.perStepCycle(4.0, "CYCLE", 2))
        assertEquals(4.0 to CycleUnit.STEP, LegacyNames.perStepCycle(4.0, null, 1))
        assertEquals(1.0 to CycleUnit.CYCLE, LegacyNames.perStepCycle(1.0, "HEAD", 3), "a head's cycle is already its step")
        assertEquals(4.0 to CycleUnit.CYCLE, LegacyNames.perStepCycle(4.0, null, 0), "no step to count")
    }

    @Test
    fun `an archived cue's old fade curve names are read at today's, and any other name is left`() {
        fun read(curve: String) = canonicalJson.parseToJsonElement(
            LegacyNames.record("cues", """{"fadeCurve":"$curve","name":"Q1","uuid":"x"}"""),
        ).jsonObject.getValue("fadeCurve").jsonPrimitive.content
        assertEquals(listOf("SINE_IN", "SINE_OUT", "SINE_IN_OUT"), listOf("EASE_IN", "EASE_OUT", "EASE_IN_OUT").map(::read))
        assertEquals("BOUNCE", read("BOUNCE"))
    }
}
