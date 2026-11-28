package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.attribute.Slider
import kotlin.reflect.KProperty1

/**
 * A head's fine pan and tilt channels, found by category ([FixtureAttributeCatalogue.Entry.panFine]):
 * the part of `position` a position FX writes below the coarse byte, so every
 * reader keyed by `(head, attribute)` can count them as `position`.
 */
internal object PositionFine {
    /** The fine sliders on one head, and the properties they are; each null where the head has none. */
    class Sliders(
        val panAttribute: Fixture.Attribute?,
        val tiltAttribute: Fixture.Attribute?,
        val pan: Slider?,
        val tilt: Slider?,
    )

    private val NONE = Sliders(null, null, null, null)

    fun of(fixture: GroupableFixture): Sliders {
        val entry = FixtureAttributeCatalogue.of(fixture::class)
        val panAttribute = entry.panFine
        val tiltAttribute = entry.tiltFine
        if (panAttribute == null && tiltAttribute == null) return NONE
        return Sliders(panAttribute, tiltAttribute, sliderOf(fixture, panAttribute), sliderOf(fixture, tiltAttribute))
    }

    /** The head's fine property names, empty where it has none. */
    fun namesOf(fixture: GroupableFixture): List<String> {
        val entry = FixtureAttributeCatalogue.of(fixture::class)
        return listOfNotNull(entry.panFine?.name, entry.tiltFine?.name)
    }

    /** Whether [attribute] is one of [fixture]'s fine pan or tilt properties. */
    fun isFine(fixture: GroupableFixture, attribute: String): Boolean {
        val entry = FixtureAttributeCatalogue.of(fixture::class)
        return attribute == entry.panFine?.name || attribute == entry.tiltFine?.name
    }

    private fun sliderOf(fixture: GroupableFixture, attribute: Fixture.Attribute?): Slider? {
        if (attribute == null) return null
        // The catalogue's property was read off this fixture's own class, so it takes the fixture.
        @Suppress("UNCHECKED_CAST")
        return runCatching { (attribute.classProperty as KProperty1<Any, *>).call(fixture) }.getOrNull() as? Slider
    }
}
