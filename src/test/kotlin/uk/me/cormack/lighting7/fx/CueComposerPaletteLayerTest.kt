package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.fixture.dmx.MartinMac250Fixture
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LayerSourceKind

/**
 * A **template** layer through [CueComposer.cook] — the same cook a GO runs.
 *
 * The point of testing it here rather than only through the resolver: a template layer has to behave
 * like a layer in every respect that is not about resolution (targets, mask, blend, order, stomp,
 * and losing to the cue's own rows), and the only way to know that is to cook one beside a Look.
 */
class CueComposerPaletteLayerTest {

    private val universe = Universe(0, 0)
    private val cueId = 7
    private val priority = 3_002_001

    /** A hex (RGBWA emitters) and a MAC 250 (a colour *wheel*) — two ways to be "amber". */
    private fun mixedRig(): Fixtures {
        val fixtures = Fixtures()
        fixtures.register {
            addFixture(HexFixture(universe, "hex-1", "Hex 1", firstChannel = 1))
            addFixture(MartinMac250Fixture.Mode4Ch(universe, "mac-1", "MAC 1", firstChannel = 40))
        }
        return fixtures
    }

    private fun template(name: String, vararg rows: PaletteRowEntry) = PaletteSnapshot(
        paletteId = name.hashCode(),
        paletteUuid = UUID.nameUUIDFromBytes(name.toByteArray()),
        name = name,
        fadeDurationMs = null,
        rows = rows.toList(),
    )

    /** An **effect** template: no rows, one target-less effect (D1/D3). */
    private fun fxPalette(
        name: String,
        fxType: String = "Wave",
        category: String = "dimmer",
        attribute: String? = "dimmer",
    ) = PaletteSnapshot(
        paletteId = name.hashCode(),
        paletteUuid = UUID.nameUUIDFromBytes(name.toByteArray()),
        name = name,
        fadeDurationMs = null,
        rows = emptyList(),
        effect = StoredFx(
            fxType = fxType,
            family = category,
            attribute = attribute,
            cycle = 0.5,
            blendMode = "OVERRIDE",
            order = "NORMAL",
            phaseOffset = 0.0,
            elementMode = null,
            elementFilter = null,
            timing = null,
            parameters = emptyMap(),
            speedMasterUuid = null,
            rateSpeedMasterUuid = null,
        ),
    )

    private fun genericRow(attribute: String, value: String) =
        PaletteRowEntry(target = null, attribute = attribute, value = value)

    private fun layerFor(
        snapshot: PaletteSnapshot,
        sortOrder: Int = 0,
        targets: List<CueTargetDto> = emptyList(),
        attributeMask: String? = null,
        layerId: Int = 1,
    ) = CookLayer(
        source = LayerSource.palette(snapshot.paletteId, snapshot.paletteUuid, snapshot.name),
        sortOrder = sortOrder,
        targets = targets,
        attributeMask = attributeMask,
        layerId = layerId,
    )

    private fun cook(
        fixtures: Fixtures,
        templates: List<PaletteSnapshot>,
        layers: List<CookLayer>,
        localRows: List<CueAssignmentResolver.Assignment> = emptyList(),
    ): CookResult {
        val byUuid = templates.associateBy { it.paletteUuid }
        return CueComposer.cook(
            fixtures = fixtures,
            cueId = cueId,
            priority = priority,
            layers = layers,
            localRows = localRows,
            // No Look layer in this file — every layer here names a template.
            resolveLook = { null },
            resolvePalette = { byUuid[it] },
        )
    }

    @Test
    fun `one colour template resolves differently on each head and both are amber`() {
        // The session's whole promise, at the level the rig sees it: one row, two heads, two
        // completely different channel shapes — RGBW emitters and a wheel slot.
        val amber = template("Amber Key", genericRow("rgbColour", "#FF9D4A;policy=extract"))
        val rows = cook(
            mixedRig(),
            listOf(amber),
            listOf(layerFor(amber, targets = listOf(CueTargetDto("fixture", "hex-1"), CueTargetDto("fixture", "mac-1")))),
        ).rows

        val onHex = rows.single { it.targetKey == "hex-1" }
        val hexColour = assertIs<CueAssignmentResolver.AttributeValue.Colour>(onHex.value)
        assertEquals(74u.toUByte(), hexColour.value.white, "the neutral part went to the white emitter")

        val onMac = rows.single { it.targetKey == "mac-1" }
        assertIs<CueAssignmentResolver.AttributeValue.Setting>(onMac.value)
        assertEquals("colourWheel", onMac.attribute, "the wheel carries it, not `rgbColour`")
    }

    @Test
    fun `a position template's fraction of a step lands on a head's fine channels`() {
        val focus = template("Focus", genericRow("position", "pos:12.25,-3.5"))
        val rows = cook(
            mixedRig(),
            listOf(focus),
            listOf(layerFor(focus, targets = listOf(CueTargetDto("fixture", "mac-1")))),
        ).rows.filter { it.targetKey == "mac-1" }.associate { it.attribute to it.value }
        assertEquals(CueAssignmentResolver.AttributeValue.Position(140u, 124u), rows["position"])
        assertEquals(CueAssignmentResolver.AttributeValue.Slider(64u), rows["panFine"])
        assertEquals(CueAssignmentResolver.AttributeValue.Slider(128u), rows["tiltFine"])
    }

    private fun macAim(rows: List<CueAssignmentResolver.Assignment>) =
        rows.filter { it.targetKey == "mac-1" }.associate { it.attribute to it.value }

    @Test
    fun `a later position layer takes the fine with it, whatever its blend and amount`() {
        val focus = template("Focus", genericRow("position", "pos:12.25,-3.5"))
        val over = template("Over", genericRow("position", "pos:13,0"))
        val mac = listOf(CueTargetDto("fixture", "mac-1"))
        fun layers(blendMode: String, amount: Double) = listOf(
            layerFor(focus, sortOrder = 0, targets = mac, layerId = 1),
            layerFor(over, sortOrder = 1, targets = mac, layerId = 2).copy(blendMode = blendMode, amount = amount),
        )
        // MAX of two positions is the later one: 141/128 whole, not the earlier fine kept beside it.
        assertEquals(
            mapOf(
                "position" to CueAssignmentResolver.AttributeValue.Position(141u, 128u),
                "panFine" to CueAssignmentResolver.AttributeValue.Slider(0u),
                "tiltFine" to CueAssignmentResolver.AttributeValue.Slider(0u),
            ),
            macAim(cook(mixedRig(), listOf(focus, over), layers("MAX", 1.0)).rows),
        )
        // Half way is half way in 16 bits: pan 140.25 → 141 is 140.625, tilt 124.5 → 128 is 126.25.
        assertEquals(
            mapOf(
                "position" to CueAssignmentResolver.AttributeValue.Position(140u, 126u),
                "panFine" to CueAssignmentResolver.AttributeValue.Slider(160u),
                "tiltFine" to CueAssignmentResolver.AttributeValue.Slider(64u),
            ),
            macAim(cook(mixedRig(), listOf(focus, over), layers("OVERRIDE", 0.5)).rows),
        )
    }

    @Test
    fun `a local position row takes no layer's fine with it`() {
        val focus = template("Focus", genericRow("position", "pos:12.25,-3.5"))
        val local = CueAssignmentResolver.Assignment(
            cueId = cueId,
            priority = priority,
            fadeWeight = 1.0,
            targetKey = "mac-1",
            targetIsGroup = false,
            attribute = "position",
            category = uk.me.cormack.lighting7.fixture.AttributeCategory.PAN,
            compositionOverride = uk.me.cormack.lighting7.fixture.CompositionRule.UNSET,
            value = CueAssignmentResolver.AttributeValue.Position(140u, 128u),
        )
        val rows = cook(mixedRig(), listOf(focus), listOf(layerFor(focus, targets = listOf(CueTargetDto("fixture", "mac-1")))), listOf(local)).rows
        assertEquals(
            mapOf(
                "position" to CueAssignmentResolver.AttributeValue.Position(140u, 128u),
                "panFine" to CueAssignmentResolver.AttributeValue.Slider(0u),
                "tiltFine" to CueAssignmentResolver.AttributeValue.Slider(0u),
            ),
            macAim(rows),
        )
    }

    @Test
    fun `a template layer names its winner like any other layer`() {
        val amber = template("Amber Key", genericRow("rgbColour", "#FF9D4A;policy=extract"))
        val rows = cook(
            mixedRig(),
            listOf(amber),
            listOf(layerFor(amber, targets = listOf(CueTargetDto("fixture", "hex-1")))),
        ).rows

        val winner = rows.single { it.targetKey == "hex-1" }.layerWinner
        assertEquals("Amber Key", winner?.source?.name)
        assertEquals(LayerSourceKind.PALETTE, winner?.source?.kind, "provenance says which kind, so the desk can label it")
    }

    /** Two hexes in a group — for the one test that is about fanning out, not about resolution. */
    private fun groupedRig(): Fixtures {
        val fixtures = Fixtures()
        fixtures.register {
            val hex1 = addFixture(HexFixture(universe, "hex-1", "Hex 1", firstChannel = 1))
            val hex2 = addFixture(HexFixture(universe, "hex-2", "Hex 2", firstChannel = 13))
            createGroup<HexFixture>("front-wash") { addSpread(listOf(hex1, hex2)) }
        }
        return fixtures
    }

    @Test
    fun `a generic row fans over a group layer target, and the rows say so`() {
        // Inherited from `CueComposerTest` when sweep item B6 made a Look row always bound: the
        // targets-supply-the-row arm is a template's now, and this is the half of it that expands.
        val amber = template("Amber Key", genericRow("rgbColour", "#FF9D4A;policy=extract"))
        val rows = cook(
            groupedRig(),
            listOf(amber),
            listOf(layerFor(amber, targets = listOf(CueTargetDto("group", "front-wash")))),
        ).rows

        assertEquals(setOf("hex-1", "hex-2"), rows.map { it.targetKey }.toSet())
        assertTrue(rows.all { it.targetIsGroup }, "rows fanned from a group target are group-derived")
    }

    @Test
    fun `a layer with no targets asserts nothing, because a generic row has nowhere to land`() {
        val amber = template("Amber Key", genericRow("rgbColour", "#FF9D4A;policy=extract"))
        val rows = cook(mixedRig(), listOf(amber), listOf(layerFor(amber, targets = emptyList()))).rows
        assertTrue(rows.isEmpty())
    }

    @Test
    fun `a head that cannot take the intent drops out without disturbing the others`() {
        // A position template pointed at a rig that is half fixed heads. The hex contributes nothing
        // and says nothing; the MAC still moves. This is the normal case for a template, which is why
        // the cook logs it at debug rather than warn.
        val focus = template("Downstage", genericRow("position", "deg:270,128"))
        val rows = cook(
            mixedRig(),
            listOf(focus),
            listOf(layerFor(focus, targets = listOf(CueTargetDto("fixture", "hex-1"), CueTargetDto("fixture", "mac-1")))),
        ).rows

        assertEquals(listOf("mac-1"), rows.map { it.targetKey })
        assertIs<CueAssignmentResolver.AttributeValue.Position>(rows.single().value)
    }

    @Test
    fun `a per-fixture template row only reaches the head it names`() {
        val focus = template(
            "Downstage",
            PaletteRowEntry(TargetRef.Fixture("mac-1"), "position", "deg:270,128"),
        )
        val rows = cook(
            mixedRig(),
            listOf(focus),
            listOf(layerFor(focus, targets = listOf(CueTargetDto("fixture", "hex-1"), CueTargetDto("fixture", "mac-1")))),
        ).rows
        assertEquals(listOf("mac-1"), rows.map { it.targetKey })
    }

    @Test
    fun `a mask still filters a template layer`() {
        val amber = template("Amber Key", genericRow("rgbColour", "#FF9D4A;policy=extract"))
        val rows = cook(
            mixedRig(),
            listOf(amber),
            listOf(
                layerFor(
                    amber,
                    targets = listOf(CueTargetDto("fixture", "hex-1")),
                    attributeMask = "INTENSITY",
                )
            ),
        ).rows
        assertTrue(rows.isEmpty(), "a colour row masked to intensity asserts nothing")
    }

    @Test
    fun `a template layer loses to the cue's own local row, like every layer does`() {
        val amber = template("Amber Key", genericRow("dimmer", "pct:50"))
        val local = CueAssignmentResolver.Assignment(
            cueId = cueId,
            priority = priority,
            fadeWeight = 1.0,
            targetKey = "hex-1",
            targetIsGroup = false,
            attribute = "dimmer",
            category = uk.me.cormack.lighting7.fixture.AttributeCategory.DIMMER,
            compositionOverride = uk.me.cormack.lighting7.fixture.CompositionRule.UNSET,
            value = CueAssignmentResolver.AttributeValue.Slider(255u),
        )
        val rows = cook(
            mixedRig(),
            listOf(amber),
            listOf(layerFor(amber, targets = listOf(CueTargetDto("fixture", "hex-1")))),
            localRows = listOf(local),
        ).rows

        val row = rows.single { it.targetKey == "hex-1" && it.attribute == "dimmer" }
        assertEquals(255u.toUByte(), assertIs<CueAssignmentResolver.AttributeValue.Slider>(row.value).value)
        assertEquals(null, row.layerWinner, "a local row belongs to no layer")
    }

    @Test
    fun `a later template layer beats an earlier one on the same key`() {
        val half = template("Half Up", genericRow("dimmer", "pct:50"))
        val full = template("Full", genericRow("dimmer", "pct:100"))
        val rows = cook(
            mixedRig(),
            listOf(half, full),
            listOf(
                layerFor(half, sortOrder = 0, targets = listOf(CueTargetDto("fixture", "hex-1")), layerId = 1),
                layerFor(full, sortOrder = 1, targets = listOf(CueTargetDto("fixture", "hex-1")), layerId = 2),
            ),
        ).rows
        val row = rows.single { it.attribute == "dimmer" }
        assertEquals(255u.toUByte(), assertIs<CueAssignmentResolver.AttributeValue.Slider>(row.value).value)
        assertEquals("Full", row.layerWinner?.source?.name)
    }

    @Test
    fun `an unreadable template drops its layer without disturbing the rest`() {
        val known = template("Half Up", genericRow("dimmer", "pct:50"))
        val missing = template("Gone", genericRow("dimmer", "pct:100"))
        val rows = cook(
            mixedRig(),
            // `missing` is deliberately absent from the resolver's map.
            listOf(known),
            listOf(
                layerFor(missing, sortOrder = 0, targets = listOf(CueTargetDto("fixture", "hex-1")), layerId = 1),
                layerFor(known, sortOrder = 1, targets = listOf(CueTargetDto("fixture", "hex-1")), layerId = 2),
            ),
        ).rows
        val row = rows.single { it.attribute == "dimmer" }
        assertEquals(128u.toUByte(), assertIs<CueAssignmentResolver.AttributeValue.Slider>(row.value).value)
    }

    /**
     * The value arm still contributes nothing to the effect half — but for a different reason than
     * it used to. Before the fx-templates plan, `cookFx` skipped every template layer by name;
     * now it resolves the template and finds a value template holds no effect. The observable
     * answer is identical, which is why this test is worth keeping rather than replacing.
     */
    @Test
    fun `a value template layer contributes no effects, because it holds none`() {
        val amber = template("Amber Key", genericRow("rgbColour", "#FF9D4A;policy=extract"))
        val effects = CueComposer.cookFx(
            fixtures = mixedRig(),
            cueId = cueId,
            layers = listOf(layerFor(amber, targets = listOf(CueTargetDto("fixture", "hex-1")))),
            resolveLook = { null },
            resolvePalette = { amber },
        )
        assertTrue(effects.isEmpty())
    }

    // ─── Effect templates ───────────────────────────────────────────────

    @Test
    fun `an effect template layer fans its one effect over the layer's targets`() {
        val breathe = fxPalette("Amber Breathe")
        val effects = CueComposer.cookFx(
            fixtures = mixedRig(),
            cueId = cueId,
            layers = listOf(
                layerFor(
                    breathe,
                    targets = listOf(CueTargetDto("fixture", "hex-1"), CueTargetDto("fixture", "hex-2")),
                ),
            ),
            resolveLook = { null },
            resolvePalette = { breathe },
        )
        // One instance per head: the layer names the targets, the template names the effect.
        assertEquals(listOf("hex-1", "hex-2"), effects.map { it.third.key })
        assertTrue(effects.all { it.second.fxType == "Wave" })
    }

    /** An effect palette's targets are its layer's, so a layer naming none spawns nothing rather than the whole rig. */
    @Test
    fun `an effect template layer naming no targets spawns nothing`() {
        val breathe = fxPalette("Amber Breathe")
        val effects = CueComposer.cookFx(
            fixtures = mixedRig(),
            cueId = cueId,
            layers = listOf(layerFor(breathe, targets = emptyList())),
            resolveLook = { null },
            resolvePalette = { breathe },
        )
        assertTrue(effects.isEmpty())
    }

    /**
     * `cookAll` and `cookFx` must agree — the combined cook exists so the programmer does not
     * ask twice, and a template arm that only one of them knew about would be a new way for the
     * two answers to drift.
     */
    @Test
    fun `cookAll spawns an effect template's effect and still ranks the layers above it`() {
        val breathe = fxPalette("Amber Breathe")
        val amber = template("Amber Key", genericRow("rgbColour", "#FF9D4A;policy=extract"))
        val target = listOf(CueTargetDto("fixture", "hex-1"))
        val fxLayer = layerFor(breathe, sortOrder = 0, targets = target, layerId = 1)
        val valueLayer = layerFor(amber, sortOrder = 1, targets = target, layerId = 2)

        val cooked = CueComposer.cookAll(
            fixtures = mixedRig(),
            cueId = cueId,
            priority = 0,
            layers = listOf(fxLayer, valueLayer),
            localRows = emptyList(),
            resolveLook = { null },
            resolvePalette = { uuid ->
                listOf(breathe, amber).firstOrNull { it.paletteUuid == uuid }
            },
            withFx = true,
        )

        assertEquals(1, cooked.effects.size)
        assertEquals("hex-1", cooked.effects.single().third.key)
        // The effect layer contributes no *values*, but it still took rank 0 — so the value layer
        // above it is 1, not 0. This is the invariant every deleted "skip after numbering" comment
        // was protecting, and removing the skip has to keep it.
        assertEquals(0, cooked.ranks[fxLayer.layerId])
        assertEquals(1, cooked.ranks[valueLayer.layerId])
    }
}
