package uk.me.cormack.lighting7.routes

import org.jetbrains.exposed.v1.core.dao.id.EntityID
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureColourSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fx.AttributeChannelWriter
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.show.Fixtures
import java.util.UUID

/** Puts a cooked row's value in a person's words: its palette's name, its option's, its wheel slot's. */
internal class RowValueReader(private val fixtures: Fixtures, private val projectId: EntityID<Int>) {
    private val paletteNames = HashMap<UUID, String?>()

    fun paletteName(uuid: UUID): String? = paletteNames.getOrPut(uuid) { paletteInProject(projectId, uuid)?.name }

    /** [row]'s declared attribute on its own head; null for a name the head no longer has. */
    fun declaredOf(row: Assignment): Fixture.Attribute? {
        val fixture = runCatching { fixtures.untypedGroupableFixture(row.targetKey) }.getOrNull() ?: return null
        return FixtureAttributeCatalogue.of(fixture::class).byName[canonicalAttributeName(row.attribute)]
    }

    /** The name of the option whose band, running from its level to the next option's, holds [row]'s level. */
    fun optionOf(row: Assignment): String? {
        val level = (row.value as? AttributeValue.Setting)?.channelValue ?: return null
        val setting = settingOf(row) ?: return null
        return (setting.sortedValues.lastOrNull { it.level <= level } ?: setting.sortedValues.first()).displayName
    }

    /** The colour wheel's slot [row]'s level is in. */
    fun wheelSlotOf(row: Assignment): DmxFixtureColourSettingValue? {
        val level = (row.value as? AttributeValue.Setting)?.channelValue ?: (row.value as? AttributeValue.Slider)?.value ?: return null
        return settingOf(row)?.valueForLevel(level) as? DmxFixtureColourSettingValue
    }

    private fun settingOf(row: Assignment): DmxFixtureSetting<*>? {
        val fixture = runCatching { fixtures.untypedGroupableFixture(row.targetKey) }.getOrNull() ?: return null
        return AttributeChannelWriter.resolveAttribute(fixture, canonicalAttributeName(row.attribute))?.value as? DmxFixtureSetting<*>
    }
}

/** `DEEP_BLUE` as *Deep blue*. */
internal fun wheelSlotName(name: String): String =
    name.lowercase().split('_').filter { it.isNotEmpty() }.joinToString(" ").replaceFirstChar { it.uppercase() }
