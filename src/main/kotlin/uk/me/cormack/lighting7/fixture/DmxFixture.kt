package uk.me.cormack.lighting7.fixture

import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.DmxColour
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureColourSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureGoboSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixturePrismSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureRingSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureStrobeSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureZoomSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.dmx.DmxWhiteMixColour
import uk.me.cormack.lighting7.fixture.group.*
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.routes.*

abstract class DmxFixture(
    val universe: Universe,
    val firstChannel: Int,
    val channelCount: Int,
    key: String,
    fixtureName: String,
): Fixture(key, fixtureName) {
    fun channelDescriptions(): Map<Int, String> {
        val channelDescriptions = mutableMapOf<Int, String>()

        // Add fixture-level properties
        fixtureAttributes.forEach {
            val name = if (it.description == "") {
                it.name
            } else {
                it.description
            }

            when (val attribute = checkNotNull(it.classProperty.call(this))) {
                is DmxSlider -> channelDescriptions[attribute.channelNo] = name
                is DmxColour -> {
                    channelDescriptions[attribute.redSlider.channelNo] = "$name Red"
                    channelDescriptions[attribute.greenSlider.channelNo] = "$name Green"
                    channelDescriptions[attribute.blueSlider.channelNo] = "$name Blue"
                }
                is DmxFixtureSetting<*> -> channelDescriptions[attribute.channelNo] = name
                // Its channels are its two white sliders, which name them.
                is DmxWhiteMixColour -> {}

                else -> throw Error("Unsupported property type ${attribute::class}")
            }
        }

        // One-shot triggers and their arm (stage-view plan session 9): not properties, so named here
        // by hand, and marked so the DMX sheet says what a raised value on them would do.
        for (trigger in FixtureTriggers.of(this)) {
            channelDescriptions[trigger.channelNo] = "${trigger.spec.description} (trigger)"
            channelDescriptions[trigger.armChannelNo] = "${trigger.spec.armDescription} (arm)"
        }

        // Fixture commands (fixture optics plan session 7) on a channel no property covers: named here,
        // since nothing else names it. A shared channel keeps its property's name.
        for ((channel, commands) in FixtureCommands.of(this).filter { it.dedicated }.groupBy { it.channelNo }) {
            channelDescriptions[channel] =
                if (commands.size == 1) "${commands.single().spec.label} (command)" else "${commands.size} commands"
        }

        // Add element properties for multi-element fixtures
        if (this is MultiElementFixture<*>) {
            for (element in elements) {
                val elementPrefix = "Head ${element.elementIndex + 1}"

                for (prop in FixtureAttributeCatalogue.of(element::class).all) {
                    @Suppress("UNCHECKED_CAST")
                    val propTyped = prop.classProperty as kotlin.reflect.KProperty1<Any, *>
                    val value = propTyped.call(element) ?: continue
                    val propName = if (prop.description.isEmpty()) {
                        prop.name.replaceFirstChar { it.uppercase() }
                    } else {
                        // Strip "Head " prefix to avoid redundant "Head 1 Head ..." descriptions
                        prop.description.removePrefix("Head ")
                    }
                    val name = "$elementPrefix $propName"

                    when (value) {
                        is DmxSlider -> channelDescriptions[value.channelNo] = name
                        is DmxColour -> {
                            channelDescriptions[value.redSlider.channelNo] = "$elementPrefix Red"
                            channelDescriptions[value.greenSlider.channelNo] = "$elementPrefix Green"
                            channelDescriptions[value.blueSlider.channelNo] = "$elementPrefix Blue"
                        }
                        is DmxFixtureSetting<*> -> channelDescriptions[value.channelNo] = name
                    }
                }
            }
        }

        return firstChannel.rangeUntil(firstChannel + channelCount).associateWith {
            channelDescriptions[it].orEmpty()
        }
    }

    fun generateAttributeDescriptors(): List<AttributeDescriptor> {
        // First pass: collect all properties
        val descriptors = mutableListOf<AttributeDescriptor>()
        var colourDescriptor: ColourAttributeDescriptor? = null

        // Track extended colour channels for bundling (marked with bundleWithColour = true)
        var whiteChannel: ChannelRef? = null
        var amberChannel: ChannelRef? = null
        var uvChannel: ChannelRef? = null

        for (prop in fixtureAttributes) {
            val value = prop.classProperty.call(this) ?: continue
            val displayName = prop.description.ifEmpty { prop.name.formatAttributeName() }

            when (value) {
                is DmxColour -> {
                    // Create base colour descriptor, will add extended channels after
                    colourDescriptor = ColourAttributeDescriptor(
                        name = prop.name,
                        displayName = displayName,
                        redChannel = ChannelRef(universe.universe, value.redSlider.channelNo),
                        greenChannel = ChannelRef(universe.universe, value.greenSlider.channelNo),
                        blueChannel = ChannelRef(universe.universe, value.blueSlider.channelNo),
                        compactDisplay = prop.compactDisplay.serialized()
                    )
                }
                is DmxWhiteMixColour -> descriptors.add(whiteMixDescriptor(prop, value, displayName))
                is DmxSlider -> {
                    // Check if this is an extended colour channel to bundle
                    if (prop.bundleWithColour) {
                        when (prop.category) {
                            AttributeCategory.WHITE -> whiteChannel = ChannelRef(universe.universe, value.channelNo)
                            AttributeCategory.AMBER -> amberChannel = ChannelRef(universe.universe, value.channelNo)
                            AttributeCategory.UV -> uvChannel = ChannelRef(universe.universe, value.channelNo)
                            else -> {} // Ignore other bundleWithColour sliders
                        }
                    } else {
                        descriptors.add(buildSliderDescriptor(prop, value, displayName))
                    }
                }
                is DmxFixtureSetting<*> -> {
                    descriptors.add(buildSettingDescriptor(prop, value, displayName))
                }
            }
        }

        // Bundle extended colour channels into the colour descriptor
        colourDescriptor?.let { colour ->
            descriptors.add(0, colour.copy(
                whiteChannel = whiteChannel,
                amberChannel = amberChannel,
                uvChannel = uvChannel
            ))
        }

        // Add position descriptor if fixture has pan and tilt
        if (this is WithPosition) {
            val panSlider = this.pan
            val tiltSlider = this.tilt
            if (panSlider is DmxSlider && tiltSlider is DmxSlider) {
                descriptors.add(
                    PositionAttributeDescriptor(
                        name = "position",
                        displayName = "Position",
                        panChannel = ChannelRef(universe.universe, panSlider.channelNo),
                        tiltChannel = ChannelRef(universe.universe, tiltSlider.channelNo),
                        panMin = panSlider.min.toInt(),
                        panMax = panSlider.max.toInt(),
                        tiltMin = tiltSlider.min.toInt(),
                        tiltMax = tiltSlider.max.toInt()
                    )
                )
            }
        }

        // One-shot triggers, last: a client that draws controls from this list draws none for them
        // (a trigger is fired from the cannon's panel, never set), and one that predates the kind
        // skips a type it does not know.
        for (trigger in FixtureTriggers.of(this)) {
            descriptors.add(
                TriggerAttributeDescriptor(
                    name = trigger.name,
                    displayName = trigger.spec.description,
                    label = trigger.spec.label,
                    channel = ChannelRef(trigger.universe, trigger.channelNo),
                    armChannel = ChannelRef(trigger.universe, trigger.armChannelNo),
                    armName = trigger.spec.armName,
                )
            )
        }

        // Fixture commands, after the triggers and for the same reason: a client that draws controls
        // from this list draws none for them (a command runs from the panel's Commands menu).
        for (command in FixtureCommands.of(this)) {
            descriptors.add(
                CommandAttributeDescriptor(
                    name = command.name,
                    displayName = command.spec.label,
                    description = command.spec.description,
                    holdMs = command.spec.holdMs,
                    confirm = command.spec.confirm,
                    channel = ChannelRef(command.universe, command.channelNo),
                    dedicated = command.dedicated,
                    alongside = command.alongside.map { CommandHoldDto(ChannelRef(command.universe, it.channelNo), it.level.toInt(), it.why) },
                    role = command.spec.role.takeIf { it != CommandRole.OTHER }?.name,
                    restrikeMs = command.spec.restrikeMs.takeIf { it > 0 },
                )
            )
        }

        return descriptors
    }

    fun generateElementDescriptors(): List<ElementDescriptor>? {
        if (this !is MultiElementFixture<*>) return null

        return elements.map { element ->
            val attributes = extractElementAttributes(element)
            ElementDescriptor(
                index = element.elementIndex,
                key = element.elementKey,
                displayName = "Head ${element.elementIndex + 1}",
                attributes = attributes
            )
        }
    }

    /**
     * Generates aggregated group property descriptors across all elements of a multi-element fixture.
     *
     * This allows the frontend to display "all heads" controls that operate on every element
     * simultaneously, using the same group property visualizers used for fixture groups.
     *
     * Only properties common to ALL elements (matched by name and type) are included.
     *
     * @return List of group property descriptors, or null if not a multi-element fixture or has fewer than 2 elements
     */
    fun generateElementGroupAttributeDescriptors(): List<GroupAttributeDescriptor>? {
        val elementDescriptors = generateElementDescriptors() ?: return null
        if (elementDescriptors.size < 2) return null

        val template = elementDescriptors.first()

        return template.attributes.mapNotNull { templateProp ->
            val allMatching = elementDescriptors.map { elem ->
                elem.attributes.find { it.name == templateProp.name && it::class == templateProp::class }
            }
            if (allMatching.any { it == null }) return@mapNotNull null

            @Suppress("UNCHECKED_CAST")
            when (templateProp) {
                is SliderAttributeDescriptor -> GroupSliderAttributeDescriptor(
                    name = templateProp.name,
                    displayName = templateProp.displayName,
                    category = templateProp.category,
                    min = templateProp.min,
                    max = templateProp.max,
                    memberChannels = allMatching.map { (it as SliderAttributeDescriptor).channel }
                )
                is ColourAttributeDescriptor -> GroupColourAttributeDescriptor(
                    name = templateProp.name,
                    displayName = templateProp.displayName,
                    memberColourChannels = elementDescriptors.mapIndexed { idx, elem ->
                        val p = allMatching[idx] as ColourAttributeDescriptor
                        MemberColourChannels(
                            fixtureKey = elem.key,
                            redChannel = p.redChannel,
                            greenChannel = p.greenChannel,
                            blueChannel = p.blueChannel,
                            whiteChannel = p.whiteChannel,
                            amberChannel = p.amberChannel,
                            uvChannel = p.uvChannel
                        )
                    }
                )
                is PositionAttributeDescriptor -> GroupPositionAttributeDescriptor(
                    name = templateProp.name,
                    displayName = templateProp.displayName,
                    memberPositionChannels = elementDescriptors.mapIndexed { idx, elem ->
                        val p = allMatching[idx] as PositionAttributeDescriptor
                        MemberPositionChannels(
                            fixtureKey = elem.key,
                            panChannel = p.panChannel,
                            tiltChannel = p.tiltChannel,
                            panMin = p.panMin,
                            panMax = p.panMax,
                            tiltMin = p.tiltMin,
                            tiltMax = p.tiltMax
                        )
                    }
                )
                is SettingAttributeDescriptor -> GroupSettingAttributeDescriptor(
                    name = templateProp.name,
                    displayName = templateProp.displayName,
                    category = templateProp.category,
                    options = templateProp.options,
                    memberChannels = elementDescriptors.mapIndexed { idx, _ ->
                        val p = allMatching[idx] as SettingAttributeDescriptor
                        MemberSettingChannel(fixtureKey = elementDescriptors[idx].key, channel = p.channel)
                    }
                )
                is WhiteMixAttributeDescriptor -> {
                    val pairs = allMatching.map { it as WhiteMixAttributeDescriptor }
                    if (pairs.any { it.warmKelvin != templateProp.warmKelvin || it.coldKelvin != templateProp.coldKelvin }) {
                        null
                    } else {
                        GroupWhiteMixAttributeDescriptor(
                            name = templateProp.name,
                            displayName = templateProp.displayName,
                            warmKelvin = templateProp.warmKelvin,
                            coldKelvin = templateProp.coldKelvin,
                            memberChannels = elementDescriptors.mapIndexed { idx, elem ->
                                MemberWhiteMixChannels(elem.key, pairs[idx].warmChannel, pairs[idx].coldChannel)
                            },
                        )
                    }
                }
                // A head never carries a trigger or a command (they are fixture-level), and neither has an "all heads" control.
                is TriggerAttributeDescriptor -> null
                is CommandAttributeDescriptor -> null
            }
        }
    }

    private fun extractElementAttributes(element: FixtureElement<*>): List<AttributeDescriptor> {
        val descriptors = mutableListOf<AttributeDescriptor>()
        var whiteChannel: ChannelRef? = null
        var amberChannel: ChannelRef? = null
        var uvChannel: ChannelRef? = null

        for (prop in FixtureAttributeCatalogue.of(element::class).all) {
            @Suppress("UNCHECKED_CAST")
            val propTyped = prop.classProperty as kotlin.reflect.KProperty1<Any, *>
            val value = propTyped.call(element) ?: continue
            val displayName = prop.description.ifEmpty { prop.name.formatAttributeName() }

            when (value) {
                is DmxColour -> {
                    descriptors.add(
                        ColourAttributeDescriptor(
                            name = prop.name,
                            displayName = displayName,
                            redChannel = ChannelRef(universe.universe, value.redSlider.channelNo),
                            greenChannel = ChannelRef(universe.universe, value.greenSlider.channelNo),
                            blueChannel = ChannelRef(universe.universe, value.blueSlider.channelNo),
                            compactDisplay = prop.compactDisplay.serialized()
                        )
                    )
                }
                is DmxWhiteMixColour -> descriptors.add(whiteMixDescriptor(prop, value, displayName))
                is DmxSlider -> {
                    // A bundled emitter is the element's colour's, as on the fixture.
                    if (prop.bundleWithColour) {
                        when (prop.category) {
                            AttributeCategory.WHITE -> whiteChannel = ChannelRef(universe.universe, value.channelNo)
                            AttributeCategory.AMBER -> amberChannel = ChannelRef(universe.universe, value.channelNo)
                            AttributeCategory.UV -> uvChannel = ChannelRef(universe.universe, value.channelNo)
                            else -> {}
                        }
                    } else {
                        descriptors.add(buildSliderDescriptor(prop, value, displayName))
                    }
                }
                is DmxFixtureSetting<*> -> {
                    descriptors.add(buildSettingDescriptor(prop, value, displayName))
                }
            }
        }

        val colourIndex = descriptors.indexOfFirst { it is ColourAttributeDescriptor }
        if (colourIndex >= 0) {
            descriptors[colourIndex] = (descriptors[colourIndex] as ColourAttributeDescriptor)
                .copy(whiteChannel = whiteChannel, amberChannel = amberChannel, uvChannel = uvChannel)
        }

        // Add position descriptor if element has pan and tilt
        if (element is WithPosition) {
            val panSlider = element.pan
            val tiltSlider = element.tilt
            if (panSlider is DmxSlider && tiltSlider is DmxSlider) {
                descriptors.add(
                    PositionAttributeDescriptor(
                        name = "position",
                        displayName = "Position",
                        panChannel = ChannelRef(universe.universe, panSlider.channelNo),
                        tiltChannel = ChannelRef(universe.universe, tiltSlider.channelNo),
                        panMin = panSlider.min.toInt(),
                        panMax = panSlider.max.toInt(),
                        tiltMin = tiltSlider.min.toInt(),
                        tiltMax = tiltSlider.max.toInt()
                    )
                )
            }
        }

        return descriptors
    }

    private fun whiteMixDescriptor(prop: Fixture.Attribute, value: DmxWhiteMixColour, displayName: String) =
        WhiteMixAttributeDescriptor(
            name = prop.name,
            displayName = displayName,
            warmChannel = ChannelRef(value.warm.universe.universe, value.warm.channelNo),
            coldChannel = ChannelRef(value.cold.universe.universe, value.cold.channelNo),
            warmKelvin = value.mix.warmKelvin,
            coldKelvin = value.mix.coldKelvin,
            compactDisplay = prop.compactDisplay.serialized(),
        )

    // One construction site for setting descriptors: fixture-level and
    // element-level properties used to carry two byte-identical copies of this
    // block, so a new per-option field added to one silently missed multi-cell
    // fixtures in the other.
    private fun buildSettingDescriptor(
        prop: Fixture.Attribute,
        setting: DmxFixtureSetting<*>,
        displayName: String,
    ): SettingAttributeDescriptor = SettingAttributeDescriptor(
        name = prop.name,
        displayName = displayName,
        category = prop.category.name.lowercase(),
        channel = ChannelRef(universe.universe, setting.channelNo),
        options = setting.sortedValues.map { settingValue ->
            SettingOption(
                name = settingValue.name,
                level = settingValue.level.toInt(),
                displayName = settingValue.name.formatSettingName(),
                colourPreview = (settingValue as? DmxFixtureColourSettingValue)?.colourPreview,
                gobo = (settingValue as? DmxFixtureGoboSettingValue)?.gobo?.serialized(),
                prismFacets = (settingValue as? DmxFixturePrismSettingValue)?.prismFacets,
                loadable = if (prop.media != null) settingValue.loadable else null,
                zoomDeg = (settingValue as? DmxFixtureZoomSettingValue)?.zoomDeg,
                noColour = (settingValue as? DmxFixtureColourSettingValue)?.noColour?.takeIf { it },
                continuousLevel = (settingValue as? DmxFixtureColourSettingValue)?.continuousLevel?.toInt(),
                strobeKind = (settingValue as? DmxFixtureStrobeSettingValue)?.strobeKind?.name,
                hzMin = (settingValue as? DmxFixtureStrobeSettingValue)?.hzMin,
                hzMax = (settingValue as? DmxFixtureStrobeSettingValue)?.hzMax,
                strobeInverted = (settingValue as? DmxFixtureStrobeSettingValue)?.strobeInverted?.takeIf { it },
                ringColour = (settingValue as? DmxFixtureRingSettingValue)?.ringColour,
                ringChase = (settingValue as? DmxFixtureRingSettingValue)?.ringChase?.takeIf { it },
            )
        },
        compactDisplay = prop.compactDisplay.serialized(),
        media = prop.media?.serialized(),
    )

    private fun buildSliderDescriptor(
        prop: Fixture.Attribute,
        slider: DmxSlider,
        displayName: String,
    ): SliderAttributeDescriptor = SliderAttributeDescriptor(
        name = prop.name,
        displayName = displayName,
        category = prop.category.name.lowercase(),
        channel = ChannelRef(universe.universe, slider.channelNo),
        min = slider.min.toInt(),
        max = slider.max.toInt(),
        compactDisplay = prop.compactDisplay.serialized(),
        axis = prop.axis.serialized(),
        degMin = prop.degMin,
        degMax = prop.degMax,
        forwardDeg = prop.forwardDeg,
        inverted = prop.inverted.takeIf { it },
        focusNearM = prop.focusNearM,
        focusFarM = prop.focusFarM,
        fineOf = prop.fineOf,
        rpmMax = prop.rpmMax,
        indexDegMax = prop.indexDegMax,
        blade = prop.blade?.serialized(),
        depthMax = prop.depthMax,
        activeMin = prop.activeMin,
        activeMax = prop.activeMax,
        strobeBands = prop.strobeBands.takeIf { it.isNotEmpty() }?.map {
            StrobeBandInfo(
                from = it.from,
                to = it.to,
                kind = it.kind.name,
                hzMin = it.hzMin,
                hzMax = it.hzMax,
                inverted = it.inverted.takeIf { inv -> inv },
            )
        },
        timing = prop.timing?.serialized(),
        timingSecondsPerStep = prop.timingSecondsPerStep,
        timingFastFrom = prop.timingFastFrom,
        speedFastest = prop.speedFastest,
        speedSlowest = prop.speedSlowest,
    )

    private fun String.formatAttributeName(): String {
        return this.replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replaceFirstChar { it.uppercase() }
    }

    private fun String.formatSettingName(): String {
        return this.replace("_", " ")
            .lowercase()
            .split(" ")
            .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    }
}
