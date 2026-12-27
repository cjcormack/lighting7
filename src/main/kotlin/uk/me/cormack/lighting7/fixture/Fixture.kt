package uk.me.cormack.lighting7.fixture

import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.trait.WithColour
import uk.me.cormack.lighting7.fixture.trait.WithDimmer
import java.awt.Color
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.isSubclassOf

sealed class Fixture(val key: String, val fixtureName: String) : GroupableFixture {

    // FixtureTarget implementation
    override val targetKey: String get() = key
    override val displayName: String get() = fixtureName
    override val isGroup: Boolean get() = false
    override val memberCount: Int get() = 1
    abstract override fun withTransaction(transaction: ControllerTransaction): Fixture

    data class Attribute(
        val classProperty: KProperty1<out Fixture, *>,
        val name: String,
        val description: String,
        val category: AttributeCategory,
        val composition: CompositionRule,
        val bundleWithColour: Boolean,
        val compactDisplay: CompactDisplayRole = CompactDisplayRole.NONE,
        val axis: PanTiltAxis = PanTiltAxis.NONE,
        val degMin: Double? = null,
        val degMax: Double? = null,
        /** A PAN slider's front ([FixtureAttribute.forwardDeg]); null for the middle of its range. */
        val forwardDeg: Double? = null,
        val inverted: Boolean = false,
        val focusNearM: Double? = null,
        val focusFarM: Double? = null,
        val fineOf: String? = null,
        val rpmMax: Double? = null,
        val indexDegMax: Double? = null,
        val blade: Blade? = null,
        val depthMax: Double? = null,
        /** What the setting's options can be loaded with; null when it is not loadable. */
        val media: MediaSlot? = null,
        /** The proportional band's first DMX value ([FixtureAttribute.activeMin]); null for the slider's min. */
        val activeMin: Int? = null,
        /** The proportional band's last DMX value ([FixtureAttribute.activeMax]); null for the slider's max. */
        val activeMax: Int? = null,
        /** A STROBE slider's bands ([FixtureAttribute.strobe]), in DMX order; empty on every other property. */
        val strobeBands: List<StrobeBandSpec> = emptyList(),
        /** The families this timing channel stretches ([FixtureAttribute.timing]); null when it is not one. */
        val timing: TimingRole? = null,
        /** A timing channel's seconds per DMX step ([FixtureAttribute.timingSecondsPerStep]). */
        val timingSecondsPerStep: Double? = null,
        /** The DMX from which a timing channel means "fastest" ([FixtureAttribute.timingFastFrom]). */
        val timingFastFrom: Int? = null,
        /** A speed channel's fastest DMX end ([FixtureAttribute.speedFastest]); null when undeclared. */
        val speedFastest: Int? = null,
        /** A speed channel's slowest DMX end ([FixtureAttribute.speedSlowest]); null when undeclared. */
        val speedSlowest: Int? = null,
        /**
         * Backed by a [DmxFixtureSetting] — a slot channel, whatever its category. A COLOUR
         * property that is a colour wheel or a gel scroller is one: its stored and programmer
         * values are slot levels, not colours, and
         * [CueAssignmentResolver.parseAssignmentValue][uk.me.cormack.lighting7.fx.CueAssignmentResolver.Companion.parseAssignmentValue]
         * must read them so.
         */
        val settingBacked: Boolean = false,
        /** The slider is a list of choices ([FixtureAttribute.choices]). */
        val choices: Boolean = false,
    ) {
        /** Where a fade of this slider steps; null for one that fades throughout, and for a setting. */
        val step: SliderStep? = SliderStep.of(this)

        /** What an operator reads: the declared description, else the property's name in words. */
        val displayName: String get() = description.ifEmpty {
            name.replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { it.uppercase() }
        }

        companion object {
            /**
             * Build a [Attribute] from a [@FixtureAttribute] annotation. The single caller is
             * [FixtureAttributeCatalogue], which is the one place that scans a class — fixture
             * or element — for annotated members. NaN sentinels for the optional Double-valued
             * annotation fields, the empty-string sentinel for [fineOf], [Blade.NONE] for
             * [blade], [MediaSlot.NONE] for [media], [TimingRole.NONE] for [timing] and `-1` for
             * [activeMin] / [activeMax] / [timingFastFrom] / [speedFastest] / [speedSlowest], are
             * converted to null here in one place.
             */
            fun fromAnnotation(
                classProperty: KProperty1<out Fixture, *>,
                ann: FixtureAttribute,
            ): Attribute = Attribute(
                classProperty,
                classProperty.name,
                ann.description,
                ann.category,
                ann.resolveComposition(),
                ann.bundleWithColour,
                ann.compactDisplay,
                ann.axis,
                ann.degMin.takeUnless { it.isNaN() },
                ann.degMax.takeUnless { it.isNaN() },
                ann.forwardDeg.takeUnless { it.isNaN() },
                ann.inverted,
                ann.focusNearM.takeUnless { it.isNaN() },
                ann.focusFarM.takeUnless { it.isNaN() },
                ann.fineOf.ifEmpty { null },
                ann.rpmMax.takeUnless { it.isNaN() },
                ann.indexDegMax.takeUnless { it.isNaN() },
                ann.blade.takeUnless { it == Blade.NONE },
                ann.depthMax.takeUnless { it.isNaN() },
                ann.media.takeUnless { it == MediaSlot.NONE },
                ann.activeMin.takeUnless { it < 0 },
                ann.activeMax.takeUnless { it < 0 },
                ann.strobe.map { it.toSpec() },
                ann.timing.takeUnless { it == TimingRole.NONE },
                ann.timingSecondsPerStep.takeUnless { it.isNaN() },
                ann.timingFastFrom.takeUnless { it < 0 },
                ann.speedFastest.takeUnless { it < 0 },
                ann.speedSlowest.takeUnless { it < 0 },
                (classProperty.returnType.classifier as? KClass<*>)?.isSubclassOf(DmxFixtureSetting::class) == true,
                ann.choices,
            )
        }
    }

    /**
     * This class's `@FixtureAttribute` / `@FixtureType` metadata, shared by every instance of it.
     *
     * Resolved through [FixtureAttributeCatalogue] rather than scanned here, because the FX tick
     * rebuilds a fixture per transaction and this initializer therefore runs 50×/s per patched
     * fixture — see that object's KDoc.
     */
    private val catalogue = FixtureAttributeCatalogue.of(this::class)

    private val fixtureTypeAnnotation: FixtureType = checkNotNull(catalogue.fixtureType) {
        "Fixture class ${this::class.qualifiedName} has no @FixtureType annotation"
    }
    val typeKey: String = fixtureTypeAnnotation.typeKey
    val manufacturer: String = fixtureTypeAnnotation.manufacturer
    val model: String = fixtureTypeAnnotation.model
    val fixtureAttributes: List<Attribute> get() = catalogue.all

    /** Look up a declared property by its reflection name; null if no such annotated property. */
    fun fixtureAttribute(name: String): Attribute? = catalogue.byName[name]

    /**
     * The `bundleWithColour` slider for [category] (WHITE / AMBER / UV), or null if this fixture
     * has none. Indexed rather than scanned: [ColourTarget][uk.me.cormack.lighting7.fx.ColourTarget]
     * asks for all three on every colour write, reset and park check.
     */
    internal fun bundledAttribute(category: AttributeCategory): Attribute? =
        catalogue.bundledByCategory[category]

    /** This fixture's [AttributeCategory.COLOUR] property, if it declares one. */
    internal val colourAttribute: Attribute? get() = catalogue.colour

    open fun blackout() {
        if (this is WithDimmer) {
            this.dimmer.value = 0u
        }

        if (this is WithColour) {
            this.rgbColour.value = Color.BLACK
        }
    }
}
