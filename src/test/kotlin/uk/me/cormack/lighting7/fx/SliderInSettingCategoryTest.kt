package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.AdjFogFuryJettFixture
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.Fusion100SpotMkIIFixture
import uk.me.cormack.lighting7.fixture.dmx.MartinMac250Fixture
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A plain slider that is a control (the Fog Fury Jett's `fog`), or filed under a wheel-like category, reaches DMX from a cue. */
class SliderInSettingCategoryTest {

    private val universe = Universe(0, 0)

    @Test
    fun `a cue's fog row drives the Fog Fury Jett's fog channel`() {
        val controller = MockDmxController(universe)
        val fixtures = Fixtures()
        fixtures.register {
            addController(controller)
            addFixture(AdjFogFuryJettFixture.Mode7Ch(universe, "fog", "Fog", firstChannel = 240))
        }
        val programmerStore = ProgrammerStore()
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = SpeedMasterBank(),
            programmerStore = programmerStore,
            layerResolver = LayerResolver(CueAssignmentResolver(), programmerStore),
        )
        val rows = buildCueAssignmentsForCue(
            fixtures,
            CueApplyData(
                cueId = 7, cueName = "smoke", adHocFx = emptyList(), cueStackId = 3, sortOrder = 2,
                attributeAssignments = listOf(
                    CueAttributeAssignmentDto(targetType = "fixture", targetKey = "fog", attribute = "fog", value = "255"),
                ),
            ),
        )
        assertIs<CueAssignmentResolver.AttributeValue.Slider>(rows.single().value)

        engine.cueLayer.setAssignments(7, rows, honourRowFades = true)
        assertEquals(255u.toUByte(), controller.currentValues[240])

        engine.cueLayer.removeAssignments(7)
        assertEquals(0u.toUByte(), controller.currentValues[240])
    }

    @Test
    fun `a group row reaches a slider-backed and a setting-backed head under one category`() {
        val controller = MockDmxController(universe)
        val fixtures = Fixtures()
        fixtures.register {
            addController(controller)
            val mac = addFixture(MartinMac250Fixture.Mode4Ch(universe, "mac", "MAC 250", firstChannel = 1))
            val fusion = addFixture(Fusion100SpotMkIIFixture.Mode8Ch(universe, "fusion", "Fusion", firstChannel = 20))
            createGroup<GroupableFixture>("spots") { addSpread(listOf(mac, fusion)) }
        }
        val programmerStore = ProgrammerStore()
        val engine = FxEngine(
            fixtures = fixtures,
            speedMasters = SpeedMasterBank(),
            programmerStore = programmerStore,
            layerResolver = LayerResolver(CueAssignmentResolver(), programmerStore),
        )
        val rows = buildCueAssignmentsForCue(
            fixtures,
            CueApplyData(
                cueId = 8, cueName = "spin", adHocFx = emptyList(), cueStackId = 3, sortOrder = 3,
                attributeAssignments = listOf(
                    CueAttributeAssignmentDto(targetType = "group", targetKey = "spots", attribute = "goboRotation", value = "129"),
                ),
            ),
        )
        val byKey = rows.associate { it.targetKey to it.value }
        assertIs<CueAssignmentResolver.AttributeValue.Slider>(byKey["mac"])
        assertIs<CueAssignmentResolver.AttributeValue.Setting>(byKey["fusion"])

        engine.cueLayer.setAssignments(8, rows, honourRowFades = true)
        assertEquals(129u.toUByte(), controller.currentValues[5])
        assertEquals(129u.toUByte(), controller.currentValues[25])
    }

    @Test
    fun `every property's catalogued settingBacked matches what backs it`() {
        val mismatches = FixtureTypeRegistry.allTypes.flatMap { info ->
            val fixture = FixtureTypeRegistry.instantiateByTypeKey(info.typeKey, universe, "x", "x", 1)
            val heads: List<GroupableFixture> = listOf(fixture) + ((fixture as? MultiElementFixture<*>)?.elements ?: emptyList())
            heads.flatMap { head ->
                FixtureAttributeCatalogue.of(head::class).byName.mapNotNull { (name, property) ->
                    val raw = AttributeChannelWriter.resolveAttribute(head, name)?.value ?: return@mapNotNull null
                    "${info.typeKey} ${head::class.simpleName}.$name".takeIf { (raw is DmxFixtureSetting<*>) != property.settingBacked }
                }
            }
        }
        assertTrue(mismatches.isEmpty(), "settingBacked disagrees with the backing value: $mismatches")
    }
}
