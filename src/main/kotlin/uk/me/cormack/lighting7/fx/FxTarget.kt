package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.ParkManager
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.SliderStep
import uk.me.cormack.lighting7.fixture.dmx.DmxColour
import uk.me.cormack.lighting7.fixture.dmx.DmxWhiteMixColour
import uk.me.cormack.lighting7.fixture.dmx.ColourSplits
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.attribute.Colour
import uk.me.cormack.lighting7.fixture.attribute.Slider
import uk.me.cormack.lighting7.fixture.media.FittedMedia
import uk.me.cormack.lighting7.fixture.trait.WithAmber
import uk.me.cormack.lighting7.fixture.trait.WithColour
import uk.me.cormack.lighting7.fixture.trait.WithDimmer
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.fixture.trait.WithUv
import uk.me.cormack.lighting7.fixture.trait.WithWhite
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import java.awt.Color
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlin.reflect.KProperty1

/**
 * Reference to a fixture or group target.
 *
 * This sealed class enables FxTarget to reference either a single fixture
 * or an entire group, allowing effects to be applied uniformly to both.
 */
sealed class FxTargetRef {
    /** Key identifying the target (fixture key or group name) */
    abstract val targetKey: String

    /** Whether this references a group */
    abstract val isGroup: Boolean

    /** Reference to a single fixture by its key */
    data class FixtureRef(override val targetKey: String) : FxTargetRef() {
        override val isGroup: Boolean = false
    }

    /** Reference to a fixture group by its name */
    data class GroupRef(override val targetKey: String) : FxTargetRef() {
        override val isGroup: Boolean = true
    }

    /**
     * An ordered list of fixtures and groups (effects plan D3), expanded in that order as one
     * group's members are. [targetKey] is the selection's canonical key, never a fixture's or a
     * group's, so a lookup by fixture or group key never matches one.
     */
    data class SelectionRef(val selection: FxTargetsRef.Selection) : FxTargetRef() {
        override val targetKey: String get() = selection.key
        override val isGroup: Boolean = false
        val items: List<TargetRef> get() = selection.items
    }

    /** Whether this references a [SelectionRef]. */
    val isSelection: Boolean get() = this is SelectionRef

    /** The `(targetType, targetKey)` discriminator this reference is stored and sent under. */
    val discriminator: String
        get() = when (this) {
            is FixtureRef -> TargetRef.Fixture.TYPE
            is GroupRef -> TargetRef.Group.TYPE
            is SelectionRef -> FxTargetsRef.Selection.TYPE
        }

    companion object {
        /** Create a reference to a fixture */
        fun fixture(key: String) = FixtureRef(key)

        /** Create a reference to a group */
        fun group(name: String) = GroupRef(name)
    }
}

/**
 * Represents a property on a fixture or group that can be targeted by an effect.
 *
 * FxTarget abstracts how effect outputs are applied to fixture properties,
 * handling type conversion and blend mode application. Targets can reference
 * either a single fixture or a fixture group.
 */
sealed class FxTarget {
    /** Reference to the fixture or group this target applies to */
    abstract val targetRef: FxTargetRef

    /** Name of the property being targeted */
    abstract val attribute: String

    /**
     * The one [FxOutputType] this target can apply.
     *
     * Every [applyValueToFixture] opens with a type guard and **returns silently** on anything
     * else, so an effect whose `outputType` differs from its target's produces no light, no error
     * and no log. That is the whole of sweep items A4 and A11: `LightningStrike` advertising
     * `rgbColour`, and the seven position effects advertising `pan`/`tilt`.
     *
     * Consequences, in the two places that matter:
     * - An `FxRegistration.compatibleAttributes` entry must name a property that
     *   [FxTargetFactory] maps to a target with this same accepted type. `FxRegistrationTargetCompatibilityTest`
     *   holds every built-in to it.
     * - [FxInstance] warns when its effect and target disagree, and the FX-add routes reject it
     *   outright — the mismatch is no longer allowed to be quiet.
     */
    abstract val acceptedOutputType: FxOutputType

    /**
     * Whether this target applies an effect of [type]: its own [acceptedOutputType], or
     * [FxOutputType.STEPS], which every target resolves per head (effects plan §3.6) — a step is a
     * value of whatever property the target drives.
     */
    fun accepts(type: FxOutputType): Boolean = type == acceptedOutputType || type == FxOutputType.STEPS

    /** Target key (fixture key or group name) */
    val targetKey: String get() = targetRef.targetKey

    /** Whether this target references a group */
    val isGroupTarget: Boolean get() = targetRef.isGroup

    /** Whether this target references a selection ([FxTargetRef.SelectionRef]) */
    val isSelectionTarget: Boolean get() = targetRef.isSelection

    /**
     * Apply an effect output value to a single fixture or element.
     *
     * @param fixture The fixture or element to apply to
     * @param output The effect output value to apply
     * @param blendMode How to blend with existing value
     * @param weight The effect's weight this pass (effects plan P3, [FxInstance.weight]), 0.0–1.0:
     *   each channel lands at `before + (blended − before) × weight`, applied **after** the blend, so
     *   a Replace at 0.5 sits halfway between what is underneath and the effect — never at half the
     *   effect's raw value — and an Around position at 0.5 has half its offset about the position
     *   underneath. A discrete channel (a setting, a slider that steps) has no halfway: it takes the effect's value from
     *   0.5 up and holds what is underneath below ([weighDiscrete]).
     */
    abstract fun applyValueToFixture(
        fixture: GroupableFixture,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double = 1.0,
    )

    /**
     * [applyValueToFixture] with the unit's fitted [media], which only a colour-wheel landing reads:
     * the slot a colour snaps to is the unit's, not the type's stock.
     */
    open fun applyValueToFixture(
        fixture: GroupableFixture,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double,
        media: FittedMedia?,
    ) = applyValueToFixture(fixture, output, blendMode, weight)

    /** Whether [on] can answer another target for some head; readers ask [on] only when it can. */
    open val landsPerHead: Boolean get() = false

    /**
     * The target that paints [fixture]: this one, or a colour chase's wheel on a wheel head
     * ([ColourTarget.on]).
     */
    open fun on(fixture: GroupableFixture): FxTarget = this

    /**
     * Check whether a fixture or element has the property this target controls.
     *
     * Used by FxEngine to determine whether an effect needs to be expanded
     * to multi-element fixture elements.
     *
     * @param fixture The fixture or element to check
     * @return true if the fixture supports this target's property
     */
    abstract fun fixtureHasAttribute(fixture: GroupableFixture): Boolean

    /**
     * Apply an effect output value to this target using the fixture registry.
     * For fixture targets, applies to the single fixture.
     * For group targets, this method should be called per-member by the engine.
     *
     * @param fixtures The fixture registry with transaction
     * @param fixtureKey The specific fixture key to apply to
     * @param output The effect output value to apply
     * @param blendMode How to blend with existing value
     * @param weight See [applyValueToFixture]; at 0 nothing is written and the value underneath stands
     */
    fun applyValue(
        fixtures: Fixtures.FixturesWithTransaction,
        fixtureKey: String,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double = 1.0,
    ) {
        if (weight <= 0.0) return
        val fixture = fixtures.untypedGroupableFixture(fixtureKey)
        if (landsPerHead) {
            val media = PaletteFanOut.mediaOf(fixture, fixtures::fittedMediaFor)
            applyValueToFixture(fixture, output, blendMode, weight, media)
        } else applyValueToFixture(fixture, output, blendMode, weight)
    }

    /**
     * Reset the targeted property on a fixture to a pre-resolved fallback value.
     *
     * Called each tick before effect output is applied so accumulative blend modes compose
     * over the correct baseline, and also when an effect is removed and no other active
     * effect still covers the same property. The [fallback] is computed by the caller via
     * [LayerResolver.fallbackFor] and represents the programmer → cue layer → baseline
     * cascade result — it replaces the previous hardcoded zero that clobbered manual writes.
     *
     * @param fixture The fixture or element to reset
     * @param fallback The value to reset to (usually from [LayerResolver])
     * @param fadeMs Optional ramp duration for the write. 0 (the default) snaps — the tick
     *   loop always snaps; only explicit clear/blind/set publishes pass a fade, and only
     *   for keys no running effect covers (a covered key's ramp would be killed by the
     *   next tick's snap write through the conflated channel changer). A slider goes at once where the
     *   ramp would cross levels that mean something else ([SliderStep]), or at the end where it shuts the light off.
     * @param curve The ramp's shape, when [fadeMs] is above 0.
     */
    abstract fun resetToFallback(fixture: GroupableFixture, fallback: FxOutput, fadeMs: Long = 0, curve: EasingCurve = EasingCurve.LINEAR)

    /**
     * Compose the programmer layer's contribution for this target + fixture over [below]
     * (the already-resolved cue-layer-or-baseline value). Returns [below] unchanged when
     * the programmer holds nothing here.
     *
     * Within the programmer, recency ([ProgrammerStore.Slot.seq]) arbitrates across the
     * granularities that can cover a component: the property-level entry, related property
     * entries (a Colour entry supplies its bundled W/A/UV sliders and vice versa), and the
     * raw-channel sideband. Components the programmer does not cover come from [below] —
     * so a raw write on one colour channel overlays a cue's colour rather than blacking
     * out the rest. Each target subclass knows how to map its property to channel
     * address(es) via the fixture's patch, so channel-level lookups are localized here
     * rather than in [LayerResolver].
     */
    abstract fun composeProgrammerOver(
        fixture: GroupableFixture,
        store: ProgrammerReads,
        below: FxOutput,
    ): FxOutput

    /**
     * The fixture baseline (Layer 5) value for this target: 0 for sliders and settings,
     * black for colour, 128/128 centred for pan/tilt. The bottom of the cascade — returned
     * when no layer above contributes.
     */
    abstract fun baselineFallback(fixture: GroupableFixture): FxOutput

    /** What [fixture] holds for this target's property now, read through its transaction; null if it has none. */
    internal abstract fun currentValue(fixture: GroupableFixture): FxOutput?

    /**
     * True when every DMX channel backing this target on [fixture] is parked. Used by
     * [FxEngine]'s Layer 1 short-circuit. Returns false for non-DMX-backed properties so the
     * normal reset path runs. Must not allocate on the hot path.
     */
    abstract fun isAttributeFullyParked(fixture: GroupableFixture, parkManager: ParkManager): Boolean

    /**
     * Resolve and write the fallback for this target to the specified fixture.
     *
     * @param fixtures The fixture registry with transaction
     * @param fixtureKey The specific fixture key to reset
     * @param fallback The value to reset to
     */
    fun resetToFallback(
        fixtures: Fixtures.FixturesWithTransaction,
        fixtureKey: String,
        fallback: FxOutput,
        fadeMs: Long = 0,
    ) {
        val fixture = try {
            fixtures.untypedGroupableFixture(fixtureKey)
        } catch (_: Exception) { return }
        resetToFallback(fixture, fallback, fadeMs)
    }
}

/**
 * Target a slider property (dimmer, UV, etc.)
 */
data class SliderTarget(
    override val targetRef: FxTargetRef,
    override val attribute: String
) : FxTarget() {

    /** Convenience constructor for targeting a single fixture */
    constructor(fixtureKey: String, attribute: String) :
        this(FxTargetRef.fixture(fixtureKey), attribute)

    override val acceptedOutputType: FxOutputType = FxOutputType.SLIDER

    override fun applyValueToFixture(
        fixture: GroupableFixture,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double,
    ) {
        val slider = getSlider(fixture) ?: return

        val baseValue = slider.value ?: 0u
        val fxValue = outputByte(fixture, output) { baseValue } ?: return
        slider.value = FxBlend.slider(baseValue, fxValue, blendMode, weight, SliderStep.of(fixture, attribute))
    }

    /**
     * [output] as this head's byte, a step resolved on [fixture], or null where the head shows only a
     * step it cannot take, so what is underneath stands; [base] is what is underneath.
     */
    internal inline fun outputByte(fixture: GroupableFixture, output: FxOutput, base: () -> UByte): UByte? = when (output) {
        is FxOutput.Slider -> output.value
        is FxOutput.Steps -> output.blendOn(base, { stepByte(output.steps.valueFor(it, fixture, attribute)) }, ::lerpByte)
        else -> null
    }

    override fun fixtureHasAttribute(fixture: GroupableFixture): Boolean {
        return getSlider(fixture) != null
    }

    override fun resetToFallback(fixture: GroupableFixture, fallback: FxOutput, fadeMs: Long, curve: EasingCurve) {
        if (fallback !is FxOutput.Slider) return
        val slider = getSlider(fixture) ?: return
        val step = if (fadeMs > 0 && slider is DmxSlider) channelStep(fixture) else null
        if (step != null && slider is DmxSlider) {
            val to = fallback.value.coerceIn(slider.min, slider.max).toInt()
            if (step.crosses(slider.standing.toInt(), to)) {
                if (step.closedAt(to)) slider.fadeToValue(fallback.value, fadeMs, EasingCurve.STEP) else slider.value = fallback.value
                return
            }
        }
        if (fadeMs > 0) slider.fadeToValue(fallback.value, fadeMs, curve) else slider.value = fallback.value
    }

    /** Where a ramp of this slider's channel steps: its own, or on a dimmer those of the strobe it shares the channel with. */
    private fun channelStep(fixture: GroupableFixture): SliderStep? =
        SliderStep.of(fixture, attribute)
            ?: SharedStrobe.of(fixture)?.takeIf { it.dimmer == attribute }?.let { SliderStep.of(fixture, it.strobe) }

    override fun composeProgrammerOver(
        fixture: GroupableFixture,
        store: ProgrammerReads,
        below: FxOutput,
    ): FxOutput {
        // Up to three programmer sources can cover a slider: its own property entry, a
        // Colour entry on the fixture's colour property (for bundled W/A/UV sliders), and
        // the raw-channel sideband. Recency ([ProgrammerStore.Slot.seq]) arbitrates.
        var bestSeq = Long.MIN_VALUE
        var best: UByte? = null

        store.get(fixture.targetKey, attribute)?.let { slot ->
            when (val v = slot.value.resolved) {
                is CueAssignmentResolver.AttributeValue.Slider -> { best = v.value; bestSeq = slot.seq }
                is CueAssignmentResolver.AttributeValue.Setting -> { best = v.channelValue; bestSeq = slot.seq }
                else -> {}
            }
        }
        bundledComponentFromColourEntry(fixture, store)?.let { (seq, component) ->
            if (seq > bestSeq) { best = component; bestSeq = seq }
        }
        // Sideband lookup is only meaningful for DMX sliders (Hue-backed etc. have no channel).
        (getSlider(fixture) as? DmxSlider)?.let { dmx ->
            store.getChannelSlot(dmx.universe.universe, dmx.channelNo)?.let { slot ->
                val v = (slot.value.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
                if (v != null && slot.seq > bestSeq) { best = v; bestSeq = slot.seq }
            }
        }
        return best?.let { FxOutput.Slider(it) } ?: below
    }

    override fun baselineFallback(fixture: GroupableFixture): FxOutput =
        FxOutput.Slider((getSlider(fixture) as? DmxSlider)?.rest ?: 0u)

    override fun currentValue(fixture: GroupableFixture): FxOutput? = getSlider(fixture)?.value?.let { FxOutput.Slider(it) }

    /**
     * When this target is a `bundleWithColour` W/A/UV slider and the programmer holds a
     * Colour entry on the fixture's colour property, extract the matching component with
     * the entry's write sequence — the property-level twin of the channel-level
     * composition ColourTarget performs in the other direction.
     *
     * From the class catalogue, so a **head** of a multi-head fixture answers too. It used to
     * return null for anything not a [Fixture] — the half of `FU-FX-ELEMENT-BUNDLED-COLOUR` that
     * `ColourTarget` closed and this reader didn't — so a head's white ignored a newer colour
     * entry: its colour key put the colour's W on the channel and its white key put the older
     * slider's back, and the channel took whichever was published last.
     */
    private fun bundledComponentFromColourEntry(
        fixture: GroupableFixture,
        store: ProgrammerReads,
    ): Pair<Long, UByte>? {
        val catalogue = FixtureAttributeCatalogue.of(fixture::class)
        val prop = catalogue.byName[attribute] ?: return null
        if (!prop.bundleWithColour) return null
        val colourProp = catalogue.colour ?: return null
        val slot = store.get(fixture.targetKey, colourProp.name) ?: return null
        val colour = (slot.value.resolved as? CueAssignmentResolver.AttributeValue.Colour)?.value ?: return null
        val component = when (prop.category) {
            AttributeCategory.WHITE -> colour.white
            AttributeCategory.AMBER -> colour.amber
            AttributeCategory.UV -> colour.uv
            else -> return null
        }
        return slot.seq to component
    }

    override fun isAttributeFullyParked(fixture: GroupableFixture, parkManager: ParkManager): Boolean {
        val dmx = getSlider(fixture) as? DmxSlider ?: return false
        return parkManager.isParked(dmx.universe.universe, dmx.channelNo)
    }

    private fun getSlider(fixture: GroupableFixture): Slider? {
        return when (attribute) {
            "dimmer" -> (fixture as? WithDimmer)?.dimmer
            "uv" -> (fixture as? WithUv)?.uv
            "white" -> (fixture as? WithWhite)?.white
            "amber" -> (fixture as? WithAmber)?.amber
            else -> {
                // Look up arbitrary slider properties by name — fixtures and elements alike
                AttributeChannelWriter.resolveAttribute(fixture, attribute)?.value as? Slider
            }
        }
    }

    companion object {
        /** Create a slider target for a group */
        fun forGroup(groupName: String, attribute: String) =
            SliderTarget(FxTargetRef.group(groupName), attribute)
    }
}

/**
 * How a colour target's FX lands on one head ([ColourTarget.landingOn]): its mixed colour, or — for
 * a colour chase — its colour wheel.
 */
sealed interface ColourLanding {
    data class Mix(val colour: Colour) : ColourLanding
    data class Wheel(val setting: DmxFixtureSetting<*>, val attribute: String) : ColourLanding
}

/**
 * Target RGB colour property, with support for extended channels (W/A/UV).
 *
 * When the effect outputs an [ExtendedColour] with non-zero W/A/UV values,
 * those are applied to the fixture's bundled slider properties (if present).
 *
 * With [wheels] a head whose colour is a colour wheel is a member too (wheel-colour-chase plan D1):
 * [on] answers that wheel's [SettingTarget], which lands each step on its nearest slot, and every
 * method here hands such a head to it. A head with a mixed colour stays on its mix.
 */
data class ColourTarget(
    override val targetRef: FxTargetRef,
    override val attribute: String = "rgbColour",
    /**
     * Whether colour-wheel heads are members: set by [FxInstance] for an FX that steps
     * ([Fx.stepCount]), whose steps a wheel can land on. A colour FX that does not step leaves a
     * wheel alone.
     */
    val wheels: Boolean = false,
) : FxTarget() {

    /** Convenience constructor for targeting a single fixture */
    constructor(fixtureKey: String) : this(FxTargetRef.fixture(fixtureKey))

    override val acceptedOutputType: FxOutputType = FxOutputType.COLOUR

    override val landsPerHead: Boolean get() = wheels

    /** Each wheel's target, by its attribute — built once rather than per head per tick. */
    private val wheelTargets = ConcurrentHashMap<String, SettingTarget>()

    /**
     * Where this target's FX lands on [fixture], or null where it cannot ([fixtureHasAttribute]). A
     * wheel head's is the class's first colour wheel, the one [on] paints, as a colour palette snaps to.
     */
    fun landingOn(fixture: GroupableFixture): ColourLanding? {
        (fixture as? WithColour)?.let { return ColourLanding.Mix(it.rgbColour) }
        if (!wheels) return null
        val wheel = FixtureAttributeCatalogue.of(fixture::class).colourWheels.firstOrNull() ?: return null
        val setting = AttributeChannelWriter.resolveAttribute(fixture, wheel.name)?.value as? DmxFixtureSetting<*>
            ?: return null
        return ColourLanding.Wheel(setting, wheel.name)
    }

    /**
     * The first colour wheel's [SettingTarget] on a wheel head of a colour chase, else this. Read off
     * the class, not the instance, since the tick asks every head every frame.
     */
    override fun on(fixture: GroupableFixture): FxTarget {
        if (!wheels || fixture is WithColour) return this
        val wheel = FixtureAttributeCatalogue.of(fixture::class).colourWheels.firstOrNull() ?: return this
        return wheelTargets.getOrPut(wheel.name) { SettingTarget(targetRef, wheel.name, colourWheel = true) }
    }

    /** [on]'s wheel target for [fixture], or null where this target paints it itself. */
    private fun wheelOn(fixture: GroupableFixture): FxTarget? =
        if (wheels) on(fixture).takeIf { it !== this } else null

    override fun applyValueToFixture(
        fixture: GroupableFixture,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double,
    ) = applyValueToFixture(fixture, output, blendMode, weight, null)

    override fun applyValueToFixture(
        fixture: GroupableFixture,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double,
        media: FittedMedia?,
    ) {
        wheelOn(fixture)?.let { return it.applyValueToFixture(fixture, output, blendMode, weight, media) }
        // Apply RGB channels — each weighted on its own (P3's "per channel")
        val colour = (fixture as? WithColour)?.rgbColour ?: return
        val baseColour = colour.value ?: Color.BLACK
        val fxColour = outputColour(fixture, output) { currentExtended(fixture, baseColour) } ?: return
        colour.value = FxBlend.rgb(baseColour, fxColour.color, blendMode, weight)

        // Apply extended channels (W/A/UV) to bundled slider properties — on a fixture *or* an
        // element: the bundle comes from the class catalogue, which both carry
        // (`FU-FX-ELEMENT-BUNDLED-COLOUR`).
        val ext = fxColour
        applyExtendedChannel(fixture, AttributeCategory.WHITE, ext.white, blendMode, weight)
        applyExtendedChannel(fixture, AttributeCategory.AMBER, ext.amber, blendMode, weight)
        applyExtendedChannel(fixture, AttributeCategory.UV, ext.uv, blendMode, weight)
    }

    /**
     * [output] as this head's colour, or null where the head shows only a step it cannot take, so
     * what is underneath stands. A step is this head's own mix of its palette (effects plan §3.6),
     * crossed from the colour underneath, [under] — RGB and the bundled emitters both — where a step
     * names none, and over it where a step names only part (an emitter-only palette moves that
     * emitter). [under] is read at most once, and only when a step needs it.
     */
    internal inline fun outputColour(
        fixture: GroupableFixture,
        output: FxOutput,
        crossinline under: () -> ExtendedColour,
    ): ExtendedColour? =
        when (output) {
            is FxOutput.Colour -> output.color
            is FxOutput.Steps -> {
                var held: ExtendedColour? = null
                val memo = { held ?: under().also { held = it } }
                output.blendOn(memo, { output.steps.colourFor(it, fixture)?.over(memo) }, ::blendExtendedColours)
            }
            else -> null
        }

    /** Whether [fixture] carries a bundled emitter of [category] (W, A or UV) that this target writes. */
    internal fun hasBundled(fixture: GroupableFixture, category: AttributeCategory): Boolean =
        bundledAttribute(fixture, category)?.let { bundledSlider(fixture, it) } != null

    /** The colour this head holds now, its bundled emitters included — what a step crosses from. */
    private fun currentExtended(fixture: GroupableFixture, rgb: Color): ExtendedColour {
        fun emitter(category: AttributeCategory): UByte =
            bundledAttribute(fixture, category)?.let { bundledSlider(fixture, it)?.value } ?: 0u
        return ExtendedColour(
            rgb,
            white = emitter(AttributeCategory.WHITE),
            amber = emitter(AttributeCategory.AMBER),
            uv = emitter(AttributeCategory.UV),
        )
    }

    override fun resetToFallback(fixture: GroupableFixture, fallback: FxOutput, fadeMs: Long, curve: EasingCurve) {
        wheelOn(fixture)?.let { return it.resetToFallback(fixture, fallback, fadeMs, curve) }
        if (fallback !is FxOutput.Colour) return
        val colour = (fixture as? WithColour)?.rgbColour ?: return
        val ext = fallback.color
        if (fadeMs > 0) colour.fadeToColour(ext.color, fadeMs, curve) else colour.value = ext.color

        // Apply extended channels (W/A/UV) to bundled slider properties using the fallback values.
        setExtendedChannel(fixture, AttributeCategory.WHITE, ext.white, fadeMs, curve)
        setExtendedChannel(fixture, AttributeCategory.AMBER, ext.amber, fadeMs, curve)
        setExtendedChannel(fixture, AttributeCategory.UV, ext.uv, fadeMs, curve)
    }

    override fun composeProgrammerOver(
        fixture: GroupableFixture,
        store: ProgrammerReads,
        below: FxOutput,
    ): FxOutput {
        wheelOn(fixture)?.let { return it.composeProgrammerOver(fixture, store, below) }
        // Compose per component, arbitrating each by write recency across the granularities
        // that can cover it: the Colour property entry, the bundled W/A/UV sliders' own
        // property entries, and the raw-channel sideband. This is the same channel set the
        // old channel-level store composed; components the programmer does not cover come
        // from [below] (e.g. a raw write on just the red channel overlays a cue's colour).
        val colourSlot = store.get(fixture.targetKey, attribute)
        val colourValue = (colourSlot?.value?.resolved as? CueAssignmentResolver.AttributeValue.Colour)?.value
        val colourSeq = if (colourValue != null) colourSlot.seq else Long.MIN_VALUE

        val dmxColour = (fixture as? WithColour)?.rgbColour as? DmxColour
        if (colourValue == null && dmxColour == null) return below

        fun component(entryComponent: UByte?, channelNo: Int?): UByte? {
            val side = if (dmxColour != null && channelNo != null) {
                store.getChannelSlot(dmxColour.universe.universe, channelNo)
            } else null
            val sideValue = (side?.value?.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
            return when {
                sideValue != null && side.seq > colourSeq -> sideValue
                entryComponent != null -> entryComponent
                else -> sideValue
            }
        }

        val r = component(colourValue?.color?.red?.toUByte(), dmxColour?.redSlider?.channelNo)
        val g = component(colourValue?.color?.green?.toUByte(), dmxColour?.greenSlider?.channelNo)
        val b = component(colourValue?.color?.blue?.toUByte(), dmxColour?.blueSlider?.channelNo)

        val white = extendedComponent(fixture, AttributeCategory.WHITE, colourValue?.white, colourSeq, store)
        val amber = extendedComponent(fixture, AttributeCategory.AMBER, colourValue?.amber, colourSeq, store)
        val uv = extendedComponent(fixture, AttributeCategory.UV, colourValue?.uv, colourSeq, store)

        if (r == null && g == null && b == null && white == null && amber == null && uv == null) {
            return below
        }
        val belowColour = (below as? FxOutput.Colour)?.color ?: ExtendedColour.BLACK
        return FxOutput.Colour(
            ExtendedColour(
                Color(
                    (r ?: belowColour.color.red.toUByte()).toInt(),
                    (g ?: belowColour.color.green.toUByte()).toInt(),
                    (b ?: belowColour.color.blue.toUByte()).toInt(),
                ),
                white ?: belowColour.white,
                amber ?: belowColour.amber,
                uv ?: belowColour.uv,
            )
        )
    }

    override fun baselineFallback(fixture: GroupableFixture): FxOutput =
        wheelOn(fixture)?.baselineFallback(fixture) ?: FxOutput.Colour(ExtendedColour.BLACK)

    override fun currentValue(fixture: GroupableFixture): FxOutput? {
        wheelOn(fixture)?.let { return it.currentValue(fixture) }
        val rgb = (fixture as? WithColour)?.rgbColour?.value ?: return null
        return FxOutput.Colour(currentExtended(fixture, rgb))
    }

    /**
     * Resolve one bundled W/A/UV component by recency across: the Colour entry's component
     * ([entryComponent] at [colourSeq]), the bundled slider's own property entry, and the
     * slider's sideband channel. Null when nothing in the programmer covers it.
     *
     * **A tie goes to the slider's own entry**, as it does in [SliderTarget.composeProgrammerOver]
     * (which reads its own entry first and takes the colour's copy only when strictly newer). Ties
     * are real: a programmer layer stamps every slot it holds `LAYER_SEQ_BASE + index`, so a Look
     * carrying both a colour row and a white row puts them at one seq — and with the two readers
     * breaking it opposite ways, the W channel took whichever key was published last. The slider
     * winning is the same rule Layer 4 applies (`CueAssignmentResolver.reconcileBundledEmitters`).
     */
    private fun extendedComponent(
        fixture: GroupableFixture,
        category: AttributeCategory,
        entryComponent: UByte?,
        colourSeq: Long,
        store: ProgrammerReads,
    ): UByte? {
        val prop = bundledAttribute(fixture, category) ?: return entryComponent
        var bestSeq = if (entryComponent != null) colourSeq else Long.MIN_VALUE
        var best = entryComponent

        store.get(fixture.targetKey, prop.name)?.let { slot ->
            val v = (slot.value.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
            if (v != null && slot.seq >= bestSeq) { best = v; bestSeq = slot.seq }
        }
        ((bundledSlider(fixture, prop)) as? DmxSlider)?.let { dmx ->
            store.getChannelSlot(dmx.universe.universe, dmx.channelNo)?.let { slot ->
                val v = (slot.value.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
                if (v != null && slot.seq > bestSeq) { best = v; bestSeq = slot.seq }
            }
        }
        return best
    }

    override fun fixtureHasAttribute(fixture: GroupableFixture): Boolean = landingOn(fixture) != null

    override fun isAttributeFullyParked(fixture: GroupableFixture, parkManager: ParkManager): Boolean {
        wheelOn(fixture)?.let { return it.isAttributeFullyParked(fixture, parkManager) }
        val colour = (fixture as? WithColour)?.rgbColour
        if (colour is DmxWhiteMixColour) {
            return parkManager.isParked(colour.warm.universe.universe, colour.warm.channelNo) &&
                parkManager.isParked(colour.cold.universe.universe, colour.cold.channelNo)
        }
        val dmxColour = colour as? DmxColour ?: return false
        val u = dmxColour.universe.universe
        if (!parkManager.isParked(u, dmxColour.redSlider.channelNo)) return false
        if (!parkManager.isParked(u, dmxColour.greenSlider.channelNo)) return false
        if (!parkManager.isParked(u, dmxColour.blueSlider.channelNo)) return false
        if (!bundledChannelParked(fixture, AttributeCategory.WHITE, parkManager)) return false
        if (!bundledChannelParked(fixture, AttributeCategory.AMBER, parkManager)) return false
        if (!bundledChannelParked(fixture, AttributeCategory.UV, parkManager)) return false
        return true
    }

    /** True if the fixture has no bundled channel in this category, or the backing DMX channel is parked. */
    private fun bundledChannelParked(
        fixture: GroupableFixture,
        category: AttributeCategory,
        parkManager: ParkManager,
    ): Boolean {
        val prop = bundledAttribute(fixture, category) ?: return true
        val dmx = bundledSlider(fixture, prop) as? DmxSlider ?: return true
        return parkManager.isParked(dmx.universe.universe, dmx.channelNo)
    }

    private fun applyExtendedChannel(
        fixture: GroupableFixture,
        category: AttributeCategory,
        value: UByte,
        blendMode: BlendMode,
        weight: Double,
    ) {
        val prop = bundledAttribute(fixture, category) ?: return
        val slider = bundledSlider(fixture, prop) ?: return
        val base = slider.value ?: 0u
        slider.value = FxBlend.slider(base, value, blendMode, weight)
    }

    private fun setExtendedChannel(
        fixture: GroupableFixture,
        category: AttributeCategory,
        value: UByte,
        fadeMs: Long = 0,
        curve: EasingCurve = EasingCurve.LINEAR,
    ) {
        val prop = bundledAttribute(fixture, category) ?: return
        val slider = bundledSlider(fixture, prop) ?: return
        if (fadeMs > 0) slider.fadeToValue(value, fadeMs, curve) else slider.value = value
    }

    /**
     * The `bundleWithColour` slider for [category] on a fixture **or an element** — the class
     * catalogue carries the bundle for both, which is what closed `FU-FX-ELEMENT-BUNDLED-COLOUR`:
     * the four helpers above used to reach for `Fixture.bundledAttribute` behind a `fixture is
     * Fixture` gate, so a pixel's white was computed and then silently dropped.
     */
    private fun bundledAttribute(fixture: GroupableFixture, category: AttributeCategory): Fixture.Attribute? =
        FixtureAttributeCatalogue.of(fixture::class).bundledByCategory[category]

    /** [prop] read off [fixture] as a [Slider], or null. The receiver bound is advisory — see the catalogue. */
    private fun bundledSlider(fixture: GroupableFixture, prop: Fixture.Attribute): Slider? {
        @Suppress("UNCHECKED_CAST")
        return runCatching { (prop.classProperty as KProperty1<Any, *>).call(fixture) }.getOrNull() as? Slider
    }

    companion object {
        /** Create a colour target for a group */
        fun forGroup(groupName: String) = ColourTarget(FxTargetRef.group(groupName))
    }
}

/**
 * Target pan/tilt position properties.
 */
data class PositionTarget(
    override val targetRef: FxTargetRef,
    override val attribute: String = "position"
) : FxTarget() {

    /** Convenience constructor for targeting a single fixture */
    constructor(fixtureKey: String) : this(FxTargetRef.fixture(fixtureKey))

    override val acceptedOutputType: FxOutputType = FxOutputType.POSITION

    override fun applyValueToFixture(
        fixture: GroupableFixture,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double,
    ) {
        val positionFixture = fixture as? WithPosition ?: return
        val fine = PositionFine.of(fixture)
        val basePan = FxOutput.Position.axisOf(positionFixture.pan.value ?: 128u, fine.pan?.value)
        val baseTilt = FxOutput.Position.axisOf(positionFixture.tilt.value ?: 128u, fine.tilt?.value)
        val fxPosition = outputPosition(fixture, output, basePan, baseTilt) ?: return
        val pan = FxBlend.positionAxis(basePan, fxPosition.panExact, blendMode, weight, fine.pan != null)
        val tilt = FxBlend.positionAxis(baseTilt, fxPosition.tiltExact, blendMode, weight, fine.tilt != null)
        write(positionFixture, fine, FxOutput.Position(pan, tilt))
    }

    /** [position] on the head: coarse pan and tilt, and the fine bytes where it has fine channels. */
    private fun write(head: WithPosition, fine: PositionFine.Sliders, position: FxOutput.Position) {
        head.pan.value = position.pan
        head.tilt.value = position.tilt
        fine.pan?.value = position.panFine
        fine.tilt?.value = position.tiltFine
    }

    /**
     * [output] as this head's pan and tilt — a step is its own pan and tilt for its palette (effects
     * plan §3.6) — or null where the head shows only a step it cannot take, so what is underneath,
     * [basePan] and [baseTilt], stands.
     */
    internal fun outputPosition(fixture: GroupableFixture, output: FxOutput, basePan: Double, baseTilt: Double): FxOutput.Position? =
        when (output) {
            is FxOutput.Position -> output
            is FxOutput.Steps -> output.blendOn(
                { FxOutput.Position(basePan, baseTilt) },
                {
                    (output.steps.valueFor(it, fixture, attribute) as? CueAssignmentResolver.AttributeValue.Position)
                        ?.let { p -> FxOutput.Position(p.pan, p.tilt) }
                },
                { a, b, t ->
                    val fine = finePlanes(fixture)
                    FxOutput.Position(
                        crossAxis(a.panExact, b.panExact, t, AttributeCategory.PAN_FINE in fine),
                        crossAxis(a.tiltExact, b.tiltExact, t, AttributeCategory.TILT_FINE in fine),
                    )
                },
            )
            else -> null
        }

    /** One axis crossing between two steps: exact where the axis has a [fine] channel, else the coarse byte rounded. */
    private fun crossAxis(a: Double, b: Double, t: Double, fine: Boolean): Double =
        if (fine) a + (b - a) * t
        else lerpByte(FxOutput.Position.coarseOf(a), FxOutput.Position.coarseOf(b), t).toDouble()

    /** One axis faded as one 16-bit value where its coarse and fine channels are both DMX. */
    private fun fadeAxis(coarse: Slider, value: UByte, fine: Slider?, fineValue: UByte, fadeMs: Long, curve: EasingCurve) {
        if (coarse is DmxSlider && fine is DmxSlider) {
            coarse.fadeToValue(value, fine, fineValue, fadeMs, curve)
        } else {
            coarse.fadeToValue(value, fadeMs, curve)
            fine?.fadeToValue(fineValue, fadeMs, curve)
        }
    }

    override fun resetToFallback(fixture: GroupableFixture, fallback: FxOutput, fadeMs: Long, curve: EasingCurve) {
        if (fallback !is FxOutput.Position) return
        val positionFixture = fixture as? WithPosition ?: return
        val fine = PositionFine.of(fixture)
        if (fadeMs > 0) {
            fadeAxis(positionFixture.pan, fallback.pan, fine.pan, fallback.panFine, fadeMs, curve)
            fadeAxis(positionFixture.tilt, fallback.tilt, fine.tilt, fallback.tiltFine, fadeMs, curve)
        } else {
            write(positionFixture, fine, fallback)
        }
    }

    override fun composeProgrammerOver(
        fixture: GroupableFixture,
        store: ProgrammerReads,
        below: FxOutput,
    ): FxOutput {
        // Per-axis recency arbitration between a Position property entry and the axis's
        // sideband channel slot (raw pan/tilt writes stay channel-shaped in the sideband).
        val posSlot = store.get(fixture.targetKey, attribute)
        val posValue = posSlot?.value?.resolved as? CueAssignmentResolver.AttributeValue.Position
        val posSeq = if (posValue != null) posSlot.seq else Long.MIN_VALUE

        val positionFixture = fixture as? WithPosition
        if (posValue == null && positionFixture == null) return below

        fun axis(entryValue: UByte?, entrySeq: Long, slider: Slider?): UByte? {
            val dmx = slider as? DmxSlider
            val side = dmx?.let { store.getChannelSlot(it.universe.universe, it.channelNo) }
            val sideValue = (side?.value?.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
            return when {
                sideValue != null && side.seq > entrySeq -> sideValue
                entryValue != null -> entryValue
                else -> sideValue
            }
        }

        // A fine channel is its own property entry (`panFine`, as aim records it) or sideband slot.
        fun fineAxis(fineAttribute: Fixture.Attribute?, slider: Slider?): UByte? {
            val slot = fineAttribute?.let { store.get(fixture.targetKey, it.name) }
            val value = (slot?.value?.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
            return axis(value, if (value != null) slot.seq else Long.MIN_VALUE, slider)
        }

        val pan = axis(posValue?.pan, posSeq, positionFixture?.pan)
        val tilt = axis(posValue?.tilt, posSeq, positionFixture?.tilt)
        val fine = PositionFine.of(fixture)
        val panFine = fineAxis(fine.panAttribute, fine.pan)
        val tiltFine = fineAxis(fine.tiltAttribute, fine.tilt)
        if (pan == null && tilt == null && panFine == null && tiltFine == null) return below
        // Channels the programmer does not cover come from the layer below.
        val belowPos = below as? FxOutput.Position
        return FxOutput.Position(
            FxOutput.Position.axisOf(pan ?: belowPos?.pan ?: 128u, panFine ?: belowPos?.panFine),
            FxOutput.Position.axisOf(tilt ?: belowPos?.tilt ?: 128u, tiltFine ?: belowPos?.tiltFine),
        )
    }

    override fun baselineFallback(fixture: GroupableFixture): FxOutput = FxOutput.Position(128u, 128u)

    override fun currentValue(fixture: GroupableFixture): FxOutput? {
        val positionFixture = fixture as? WithPosition ?: return null
        val fine = PositionFine.of(fixture)
        return FxOutput.Position(
            FxOutput.Position.axisOf(positionFixture.pan.value ?: 128u, fine.pan?.value),
            FxOutput.Position.axisOf(positionFixture.tilt.value ?: 128u, fine.tilt?.value),
        )
    }

    override fun fixtureHasAttribute(fixture: GroupableFixture): Boolean {
        return fixture is WithPosition
    }

    override fun isAttributeFullyParked(fixture: GroupableFixture, parkManager: ParkManager): Boolean {
        val positionFixture = fixture as? WithPosition ?: return false
        val pan = positionFixture.pan as? DmxSlider ?: return false
        val tilt = positionFixture.tilt as? DmxSlider ?: return false
        fun parked(slider: Slider?) = (slider as? DmxSlider)?.let { parkManager.isParked(it.universe.universe, it.channelNo) } ?: true
        val fine = PositionFine.of(fixture)
        return parked(pan) && parked(tilt) && parked(fine.pan) && parked(fine.tilt)
    }

    companion object {
        /** Create a position target for a group */
        fun forGroup(groupName: String) = PositionTarget(FxTargetRef.group(groupName))

        /** [AttributeCategory.PAN_FINE] and [AttributeCategory.TILT_FINE], each where [fixture] has that channel. */
        internal fun finePlanes(fixture: GroupableFixture): Set<AttributeCategory> {
            val entry = FixtureAttributeCatalogue.of(fixture::class)
            return buildSet {
                if (entry.panFine != null) add(AttributeCategory.PAN_FINE)
                if (entry.tiltFine != null) add(AttributeCategory.TILT_FINE)
            }
        }

        /**
         * [position] as a head holds it once written: each axis to the fine step where [fine] names
         * its fine channel ([finePlanes]), else to the coarse byte.
         */
        internal fun held(position: FxOutput.Position, fine: Set<AttributeCategory>): FxOutput.Position = FxOutput.Position(
            FxOutput.Position.axisOf(position.pan, if (AttributeCategory.PAN_FINE in fine) position.panFine else null),
            FxOutput.Position.axisOf(position.tilt, if (AttributeCategory.TILT_FINE in fine) position.tiltFine else null),
        )
    }
}

/**
 * Target a fixture setting property (e.g. operating mode, colour preset).
 *
 * Settings map to a single DMX channel with named options. This target
 * finds the DmxFixtureSetting by property name and sets its DMX channel
 * directly. Only OVERRIDE blend mode is meaningful for settings.
 */
data class SettingTarget(
    override val targetRef: FxTargetRef,
    override val attribute: String,
    /**
     * A colour wheel a colour chase lands on (wheel-colour-chase plan D1, [ColourTarget.on]): a step,
     * or a colour, is the slot nearest it on this unit.
     */
    val colourWheel: Boolean = false,
) : FxTarget() {

    /** Convenience constructor for targeting a single fixture */
    constructor(fixtureKey: String, attribute: String) :
        this(FxTargetRef.fixture(fixtureKey), attribute)

    /** A setting is one DMX channel, so it takes a slider byte like any other channel. */
    override val acceptedOutputType: FxOutputType = FxOutputType.SLIDER

    override fun applyValueToFixture(
        fixture: GroupableFixture,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double,
    ) = applyValueToFixture(fixture, output, blendMode, weight, null)

    override fun applyValueToFixture(
        fixture: GroupableFixture,
        output: FxOutput,
        blendMode: BlendMode,
        weight: Double,
        media: FittedMedia?,
    ) {
        // A slot has no halfway: below half weight the setting underneath stands.
        if (!weighDiscrete(weight)) return

        val setting = getSetting(fixture) ?: return
        val transaction = setting.transaction ?: return

        val level = outputLevel(fixture, output, setting, media) ?: return

        // Settings are discrete — always override regardless of blend mode
        transaction.setValue(setting.universe, setting.channelNo, level)
    }

    /**
     * [output] as [setting]'s level on this head. A step snaps (effects plan §3.6): the step it is
     * nearer, this head's own level for it; null for a head without that slot, which holds what is
     * underneath. On a [colourWheel] a step is the slot nearest its colour on a unit fitted with
     * [media], and so is a colour. In a split ([FxOutput.Steps.split]) a wheel whose two slots split
     * ([ColourSplits]) holds their split; any other changes at the split's middle.
     */
    internal fun outputLevel(
        fixture: GroupableFixture,
        output: FxOutput,
        setting: DmxFixtureSetting<*>,
        media: FittedMedia? = null,
    ): UByte? =
        when (output) {
            is FxOutput.Slider -> output.value
            is FxOutput.Steps -> {
                val steps = output.steps
                fun levelAt(index: Int): UByte? = when {
                    colourWheel -> steps.wheelSlotFor(index, fixture, setting, attribute, media)?.level
                    // Slot Steps reads this head's own setting, which is in hand here: no second walk.
                    steps is SlotStepList -> steps.levelFor(index, setting)
                    else -> stepByte(steps.valueFor(index, fixture, attribute))
                }
                // In a split the wheel holds its two slots' split where it has one (D4), else snaps.
                val split = if (output.split != null) {
                    val from = levelAt(output.from)
                    val to = levelAt(output.to)
                    if (from != null && to != null) ColourSplits.levelBetween(setting, from, to) else null
                } else null
                split ?: levelAt(output.snapped)
            }
            is FxOutput.Colour ->
                if (colourWheel) PaletteResolver.nearestWheelOption(setting, attribute, media, output.color.color)?.first?.level
                else null
            else -> null
        }

    override fun resetToFallback(fixture: GroupableFixture, fallback: FxOutput, fadeMs: Long, curve: EasingCurve) {
        // Settings are discrete — snap regardless of fadeMs (a wheel mid-ramp is garbage). A shutter closes at the end.
        if (fallback !is FxOutput.Slider) return
        val setting = getSetting(fixture) ?: return
        val transaction = setting.transaction ?: return
        val closes = fadeMs > 0 && StrobeHead.of(fixture, attribute)?.closedAt(fallback.value.toInt()) == true
        transaction.setValue(setting.universe, setting.channelNo, fallback.value, if (closes) fadeMs else 0, EasingCurve.STEP)
    }

    override fun composeProgrammerOver(
        fixture: GroupableFixture,
        store: ProgrammerReads,
        below: FxOutput,
    ): FxOutput {
        var bestSeq = Long.MIN_VALUE
        var best: UByte? = null
        store.get(fixture.targetKey, attribute)?.let { slot ->
            when (val v = slot.value.resolved) {
                is CueAssignmentResolver.AttributeValue.Setting -> { best = v.channelValue; bestSeq = slot.seq }
                is CueAssignmentResolver.AttributeValue.Slider -> { best = v.value; bestSeq = slot.seq }
                else -> {}
            }
        }
        getSetting(fixture)?.let { setting ->
            store.getChannelSlot(setting.universe.universe, setting.channelNo)?.let { slot ->
                val v = (slot.value.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
                if (v != null && slot.seq > bestSeq) { best = v; bestSeq = slot.seq }
            }
        }
        return best?.let { FxOutput.Slider(it) } ?: below
    }

    override fun baselineFallback(fixture: GroupableFixture): FxOutput = FxOutput.Slider(0u)

    override fun currentValue(fixture: GroupableFixture): FxOutput? {
        val setting = getSetting(fixture) ?: return null
        return setting.transaction?.getValue(setting.universe, setting.channelNo)?.let { FxOutput.Slider(it) }
    }

    override fun fixtureHasAttribute(fixture: GroupableFixture): Boolean {
        return getSetting(fixture) != null
    }

    override fun isAttributeFullyParked(fixture: GroupableFixture, parkManager: ParkManager): Boolean {
        val setting = getSetting(fixture) ?: return false
        return parkManager.isParked(setting.universe.universe, setting.channelNo)
    }

    internal fun getSetting(fixture: GroupableFixture): DmxFixtureSetting<*>? =
        AttributeChannelWriter.resolveAttribute(fixture, attribute)?.value as? DmxFixtureSetting<*>

    companion object {
        /** Create a setting target for a group */
        fun forGroup(groupName: String, attribute: String) =
            SettingTarget(FxTargetRef.group(groupName), attribute)
    }
}

/**
 * This step pair, blended by [lerp] — [at] answering each step on the head in hand — or null where
 * the head shows only a step it cannot take, so the caller writes nothing and what is underneath
 * stands. Part-way between a step it can take and one it cannot, the head crosses between that step
 * and [base], what is underneath — read only then, since reading it can cost a reflective walk the
 * tick need not pay.
 */
internal inline fun <T : Any> FxOutput.Steps.blendOn(
    base: () -> T,
    at: (Int) -> T?,
    lerp: (T, T, Double) -> T,
): T? {
    if (steps.size == 0) return null
    val a = if (blend < 1.0) at(from) else null
    val b = if (blend > 0.0) at(to) else null
    return when {
        blend <= 0.0 -> a
        blend >= 1.0 -> b
        a == null && b == null -> null
        else -> lerp(a ?: base(), b ?: base(), blend)
    }
}

/**
 * The step a discrete property shows: the nearer of the two — a slot has no halfway. In a split, the
 * one it is nearer through the split, so a wheel that cannot show the split changes at its middle.
 */
internal val FxOutput.Steps.snapped: Int
    get() = split?.let { if (it < 0.5) from else to } ?: if (blend < 0.5) from else to

/** A resolved step as one channel's byte: a level, or a setting's slot level. */
internal fun stepByte(value: CueAssignmentResolver.AttributeValue?): UByte? = when (value) {
    is CueAssignmentResolver.AttributeValue.Slider -> value.value
    is CueAssignmentResolver.AttributeValue.Setting -> value.channelValue
    else -> null
}

/** [a] to [b] by [t], rounded. */
internal fun lerpByte(a: UByte, b: UByte, t: Double): UByte =
    (a.toInt() + (b.toInt() - a.toInt()) * t).roundToInt().coerceIn(0, 255).toUByte()
