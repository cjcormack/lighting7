package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.DmxFixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.StrobeKind
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureStrobeSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import java.util.Collections
import java.util.Optional
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1

/**
 * What a head's strobe channel is, for the fade that steps it ([StrobeStep]): the bands it declares,
 * what it rests at, and the attributes that light the head. Carried on every strobe row
 * ([CueAssignmentResolver.Assignment.strobe]), since the resolver never sees a fixture.
 *
 * @property rest What the channel sits at when nothing holds it.
 * @property setting Whether the channel is a setting, whose options are its bands and never blend.
 * @property levels What lights the head, as [HeadIntensity] reads it; empty for one with no level channel.
 * @property sharedDimmer The dimmer on the strobe's own channel ([SharedStrobe]), else null.
 */
data class StrobeHead(
    val rest: Int,
    val setting: Boolean,
    val bands: List<Band>,
    val levels: List<HeadIntensity.LevelAttribute>,
    val sharedDimmer: SharedStrobe? = null,
    private val min: Int = 0,
    private val max: Int = 255,
) {
    data class Band(val from: Int, val to: Int, val kind: StrobeKind)

    /** The band [level] is in once clamped to what the channel can be sent, -1 for none declared. */
    fun bandOf(level: Int): Int {
        val sent = level.coerceIn(min, max)
        return bands.indexOfFirst { sent in it.from..it.to }
    }

    /** Whether the light is shut off at [level]. */
    fun closedAt(level: Int): Boolean = bands.getOrNull(bandOf(level))?.kind == StrobeKind.CLOSED

    companion object {
        private val cache: MutableMap<GroupableFixture, Map<String, StrobeHead>> =
            Collections.synchronizedMap(WeakHashMap())

        /** [attribute] on [head] when it is a strobe, else null. */
        fun of(head: GroupableFixture, attribute: String): StrobeHead? {
            if (FixtureAttributeCatalogue.of(head::class).byName[attribute]?.category != AttributeCategory.STROBE) return null
            return cache.getOrPut(head) { read(head) }[attribute]
        }

        private fun read(head: GroupableFixture): Map<String, StrobeHead> {
            val fixture = (if (head is FixtureElement<*>) head.parentFixture else head) as? DmxFixture ?: return emptyMap()
            val levels = HeadIntensity.classify(listOf(fixture))[head.targetKey]?.levelAttributes.orEmpty()
            val shared = SharedStrobe.of(head)
            return buildMap {
                for (attribute in FixtureAttributeCatalogue.of(head::class).all) {
                    if (attribute.category != AttributeCategory.STROBE) continue
                    when (val value = valueOf(head, attribute.classProperty)) {
                        is DmxSlider -> put(
                            attribute.name,
                            StrobeHead(
                                rest = value.rest.toInt(),
                                setting = false,
                                bands = attribute.strobeBands.map { Band(it.from, it.to, it.kind) },
                                levels = levels,
                                sharedDimmer = shared?.takeIf { it.strobe == attribute.name },
                                min = value.min.toInt(),
                                max = value.max.toInt(),
                            ),
                        )
                        is DmxFixtureSetting<*> -> {
                            val options = value.sortedValues
                            put(
                                attribute.name,
                                StrobeHead(
                                    rest = 0,
                                    setting = true,
                                    bands = options.mapIndexed { i, option ->
                                        Band(
                                            option.level.toInt(),
                                            options.getOrNull(i + 1)?.level?.toInt()?.minus(1) ?: 255,
                                            (option as? DmxFixtureStrobeSettingValue)?.strobeKind ?: StrobeKind.OPEN,
                                        )
                                    },
                                    levels = levels,
                                ),
                            )
                        }
                        else -> Unit
                    }
                }
            }
        }

        @Suppress("UNCHECKED_CAST")
        internal fun valueOf(head: GroupableFixture, property: KProperty1<*, *>): Any? =
            runCatching { (property as KProperty1<Any, *>).get(head) }.getOrNull()
    }
}

/**
 * A strobe and a dimmer on one channel (the Wash 42): the channel is [dimmer]'s, 0 to [dimmerMax], until
 * [strobe] is set above that.
 */
data class SharedStrobe(val strobe: String, val dimmer: String, val dimmerMax: Int) {
    companion object {
        private val byClass = ConcurrentHashMap<KClass<*>, Optional<SharedStrobe>>()

        /** [head]'s, or null: a fact of its class, read once. */
        fun of(head: GroupableFixture): SharedStrobe? =
            (byClass[head::class] ?: byClass.computeIfAbsent(head::class) { Optional.ofNullable(read(head)) }).orElse(null)

        private fun read(head: GroupableFixture): SharedStrobe? {
            val sliders = FixtureAttributeCatalogue.of(head::class).all.mapNotNull { attribute ->
                (StrobeHead.valueOf(head, attribute.classProperty) as? DmxSlider)?.let { attribute to it }
            }
            for ((strobe, channel) in sliders) {
                if (strobe.category != AttributeCategory.STROBE) continue
                val (dimmer, slider) = sliders.firstOrNull { (attribute, slider) ->
                    attribute.category == AttributeCategory.DIMMER && slider.universe == channel.universe && slider.channelNo == channel.channelNo
                } ?: continue
                return SharedStrobe(strobe.name, dimmer.name, slider.max.toInt())
            }
            return null
        }
    }
}
