package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.DmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.DmxFixture
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.MediaSlot
import uk.me.cormack.lighting7.fixture.dmx.DmxColour
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureColourSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureGoboSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.dmx.DmxWhiteMixColour
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.reflect.KClass

/**
 * Which channels light one head (move-in-dark plan D4, P3) — a fixture, or one of a
 * [MultiElementFixture]'s elements — and whether they read dark.
 *
 * [classify] is the one reading of "what lights a head": the grand master scales exactly
 * [ownLevels] of every head (`midi/GlobalScalerState`), and Move in dark reads a head dark only when
 * [levels] — its own and its parent's — all read 0. Own levels are every DIMMER and UV channel, and on
 * a **dimmerless** head (neither it nor its parent has a dimmer) its colour mix: a `DmxColour`'s red,
 * green and blue, a `DmxWhiteMixColour`'s two whites, and its WHITE and AMBER sliders. On such a head
 * the colour *is* its intensity, so [colourIsIntensity] keeps Colour out of its moves (D5).
 *
 * STROBE and RING are [cuts]: the grand master cuts them at 0 rather than scaling them. A strobe
 * lights nothing on its own (one open on a lit dimmer is lit because the dimmer is), so it takes no
 * part in dark; an LED ring's effect channel lights the ring, so it is one of [levels].
 */
data class HeadIntensity(
    val headKey: String,
    /** The parent fixture's key for an element, else null. */
    val parentKey: String?,
    val dmxUniverse: Universe,
    /** This head's own scaled channels — exactly what the grand master scales on it. */
    val ownLevels: List<Int>,
    /**
     * Every channel that lights it: [ownLevels], its LED ring's effect channel, and for an element its
     * parent's DIMMER channels; for a parent with no level of its own, its elements' ([elementKeys]).
     */
    val levels: List<Int>,
    /** STROBE and RING channels: cut by the grand master at 0, never a level. */
    val cuts: List<Int>,
    val colourIsIntensity: Boolean,
    /** The head's own DIMMER and STROBE attribute names, which an Intensity FX would drive. */
    val intensityAttributes: Set<String>,
    /** Its parent's DIMMER and STROBE attribute names, for an element. */
    val parentIntensityAttributes: Set<String>,
    /**
     * For a parent with no level of its own, its elements' keys: it is lit by whatever lights one of
     * them, and [levels] are theirs. Empty for every other head.
     */
    val elementKeys: List<String> = emptyList(),
    /**
     * The head's settings something travels to make: a wheel or a media slot, whatever its category
     * — one whose options declare a colour preview or a gobo, or that is loadable (`media`).
     */
    val wheels: Set<String> = emptySet(),
    /** Whether the head has anything that travels: a wheel, or a position, beam or movement attribute. */
    val travels: Boolean = false,
    /** The attributes whose channels are [levels], each on the head that carries it. */
    val levelAttributes: List<LevelAttribute> = emptyList(),
) {
    /** An attribute that is a level, by the key of the fixture or element carrying it. */
    data class LevelAttribute(val targetKey: String, val attribute: String)

    val universe: Int get() = dmxUniverse.universe

    /**
     * Whether every channel in [levels] reads 0 as composed — cues, FX, the programmer and park, which
     * [DmxController.getValue] overlays — before the grand master, a blackout and the venue hold, which
     * it does not. A head with no level channel at all is never dark: nothing says it is out.
     */
    fun isDark(controller: DmxController?): Boolean {
        if (levels.isEmpty() || controller == null) return false
        for (channel in levels) if (controller.getValue(channel).toInt() != 0) return false
        return true
    }

    /** Whether an Intensity FX in [covered] (`fixtureKey to attribute`, running FX) drives this head. */
    fun hasIntensityFx(covered: Set<Pair<String, String>>, heads: Map<String, HeadIntensity> = emptyMap()): Boolean {
        if (covered.isEmpty()) return false
        if (intensityAttributes.any { (headKey to it) in covered }) return true
        if (elementKeys.any { key -> heads[key]?.hasIntensityFx(covered) == true }) return true
        val parent = parentKey ?: return false
        return parentIntensityAttributes.any { (parent to it) in covered }
    }

    companion object {
        /** Every head of [fixtures], fixtures and elements, by key. DMX fixtures only. */
        fun classify(fixtures: Fixtures): Map<String, HeadIntensity> = classify(fixtures.fixtures)

        fun classify(rig: List<Fixture>): Map<String, HeadIntensity> {
            val heads = LinkedHashMap<String, HeadIntensity>()
            for (fixture in rig) {
                if (fixture !is DmxFixture) continue
                val universe = fixture.universe
                val own = fixture.fixtureAttributes.map { attribute ->
                    Read(attribute.name, attribute.category, attribute.media, runCatching { attribute.classProperty.call(fixture) }.getOrNull())
                }
                val parent = head(fixture.key, null, universe, own, dimmerless = dimmerless(fixture), parentDimmers = emptyList(), parentAttributes = emptySet(), parentLevels = emptyList())
                heads[fixture.key] = parent
                if (fixture is MultiElementFixture<*>) {
                    val dimmers = own.filter { it.category == AttributeCategory.DIMMER && channelsOf(it.value).isNotEmpty() }
                    val parentDimmers = dimmers.flatMap { channelsOf(it.value) }
                    val elements = fixture.elements.map { element ->
                        head(
                            element.elementKey, fixture.key, universe, elementAttributes(element),
                            dimmerless = dimmerless(element),
                            parentDimmers = parentDimmers,
                            parentAttributes = parent.intensityAttributes,
                            parentLevels = dimmers.map { levelAttribute(fixture.key, it.name) },
                        ).also { heads[element.elementKey] = it }
                    }
                    // A parent lit only through its elements (a bar whose cells carry every level) is
                    // dark when they all are, so what it carries itself — a tilt — can move too.
                    if (parent.levels.isEmpty() && elements.isNotEmpty()) {
                        heads[fixture.key] = parent.copy(
                            levels = elements.flatMap { it.levels }.distinct(),
                            elementKeys = elements.map { it.headKey },
                            levelAttributes = elements.flatMap { it.levelAttributes }.distinct(),
                        )
                    }
                }
            }
            return heads
        }

        /**
         * Whether [attribute] on [head] is one of the head's levels by way of its colour mix, as [classify]
         * reads them: the head is dimmerless and the attribute is its `DmxColour` or `DmxWhiteMixColour`
         * colour, or a WHITE or AMBER `DmxSlider`. A colour select or wheel is not.
         */
        fun colourIsIntensity(head: GroupableFixture, attribute: String): Boolean {
            val read = FixtureAttributeCatalogue.of(head::class).byName[attribute] ?: return false
            if (read.category !in COLOUR_MIX_CATEGORIES || !dimmerless(head)) return false
            @Suppress("UNCHECKED_CAST")
            val property = read.classProperty as kotlin.reflect.KProperty1<Any, *>
            return isColourMix(read.category, runCatching { property.call(head) }.getOrNull())
        }

        /** Neither [head] nor, for an element, its parent has a dimmer, so its colour is its intensity. */
        private fun dimmerless(head: GroupableFixture): Boolean {
            if (hasDimmer(head::class)) return false
            return head !is FixtureElement<*> || !hasDimmer(head.parentFixture::class)
        }

        private fun hasDimmer(klass: KClass<*>): Boolean =
            FixtureAttributeCatalogue.of(klass).all.any { it.category == AttributeCategory.DIMMER }

        private val COLOUR_MIX_CATEGORIES = setOf(AttributeCategory.COLOUR, AttributeCategory.WHITE, AttributeCategory.AMBER)

        private fun isColourMix(category: AttributeCategory, value: Any?): Boolean = when (category) {
            AttributeCategory.COLOUR -> value is DmxColour || value is DmxWhiteMixColour
            AttributeCategory.WHITE, AttributeCategory.AMBER -> value is DmxSlider
            else -> false
        }

        private class Read(val name: String, val category: AttributeCategory, val media: MediaSlot?, val value: Any?)

        private fun elementAttributes(element: FixtureElement<*>): List<Read> =
            FixtureAttributeCatalogue.of(element::class).all.map { attribute ->
                @Suppress("UNCHECKED_CAST")
                val read = attribute.classProperty as kotlin.reflect.KProperty1<Any, *>
                Read(attribute.name, attribute.category, attribute.media, runCatching { read.call(element) }.getOrNull())
            }

        private fun head(
            key: String,
            parentKey: String?,
            universe: Universe,
            attributes: List<Read>,
            dimmerless: Boolean,
            parentDimmers: List<Int>,
            parentAttributes: Set<String>,
            parentLevels: List<LevelAttribute>,
        ): HeadIntensity {
            val levels = LinkedHashSet<Int>()
            val levelNames = LinkedHashSet<String>()
            val cuts = LinkedHashSet<Int>()
            val intensity = HashSet<String>()
            for (attribute in attributes) {
                val value = attribute.value ?: continue
                val channels = channelsOf(value)
                fun level() {
                    levels += channels
                    if (channels.isNotEmpty()) levelNames += attribute.name
                }
                when (attribute.category) {
                    AttributeCategory.DIMMER, AttributeCategory.UV -> level()
                    AttributeCategory.STROBE -> cuts += channels
                    AttributeCategory.RING -> {
                        cuts += channels
                        if (channels.isNotEmpty()) levelNames += attribute.name
                    }
                    AttributeCategory.COLOUR, AttributeCategory.WHITE, AttributeCategory.AMBER ->
                        if (dimmerless && isColourMix(attribute.category, value)) level()
                    else -> Unit
                }
                if (attribute.category == AttributeCategory.DIMMER || attribute.category == AttributeCategory.STROBE) {
                    intensity += attribute.name
                }
            }
            val own = levels.toList()
            val wheels = attributes.filter { isWheel(it) }.mapTo(LinkedHashSet()) { it.name }
            val travels = wheels.isNotEmpty() || attributes.any { it.value != null && it.category in TRAVELLING_CATEGORIES }
            // An LED ring's effect channel lights the ring, 0 being off: lit, though never scaled.
            val rings = attributes.filter { it.category == AttributeCategory.RING }.flatMap { channelsOf(it.value) }
            return HeadIntensity(
                headKey = key,
                parentKey = parentKey,
                dmxUniverse = universe,
                ownLevels = own,
                levels = (levels + rings + parentDimmers).toList(),
                cuts = cuts.toList(),
                colourIsIntensity = dimmerless,
                intensityAttributes = intensity,
                parentIntensityAttributes = parentAttributes,
                wheels = wheels,
                travels = travels,
                levelAttributes = levelNames.map { levelAttribute(key, it) } + parentLevels,
            )
        }

        private fun levelAttribute(key: String, name: String) = LevelAttribute(key, canonicalAttributeName(name))

        private fun isWheel(attribute: Read): Boolean {
            val setting = attribute.value as? DmxFixtureSetting<*> ?: return false
            return attribute.media != null ||
                setting.sortedValues.any { it is DmxFixtureColourSettingValue || it is DmxFixtureGoboSettingValue }
        }

        /** What travels in a head to make its value, whatever the value (venue-rig-fixes plan D22). */
        private val TRAVELLING_CATEGORIES = setOf(
            AttributeCategory.PAN, AttributeCategory.TILT, AttributeCategory.PAN_FINE, AttributeCategory.TILT_FINE,
            AttributeCategory.GOBO, AttributeCategory.GOBO_ROTATION, AttributeCategory.GOBO_ROTATION_MODE,
            AttributeCategory.PRISM, AttributeCategory.PRISM_ROTATION,
            AttributeCategory.FOCUS, AttributeCategory.ZOOM, AttributeCategory.IRIS, AttributeCategory.FROST,
            AttributeCategory.SHUTTER, AttributeCategory.SHUTTER_ROTATION, AttributeCategory.MOVEMENT_MACRO,
        )

        private fun channelsOf(value: Any?): List<Int> = when (value) {
            is DmxSlider -> listOf(value.channelNo)
            is DmxFixtureSetting<*> -> listOf(value.channelNo)
            is DmxColour -> listOf(value.redSlider.channelNo, value.greenSlider.channelNo, value.blueSlider.channelNo)
            is DmxWhiteMixColour -> listOf(value.warm.channelNo, value.cold.channelNo)
            else -> emptyList()
        }
    }
}
