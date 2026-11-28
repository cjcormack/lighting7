package uk.me.cormack.lighting7.fixture

import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.memberProperties

/**
 * Per-class catalogue of `@FixtureAttribute` members, built once per class for the life of
 * the process.
 *
 * The `memberProperties` scan this replaces used to run **per instance**, in [Fixture]'s
 * constructor. That reads as harmless — a fixture is patched once — but the FX tick allocates a
 * fresh `ControllerTransaction` every 20 ms and
 * [Fixtures.FixturesWithTransaction][uk.me.cormack.lighting7.show.Fixtures.FixturesWithTransaction]
 * binds a fixture to it by *constructing a new instance*. Its `wrappedFixtureCache` dedupes
 * within one tick but cannot dedupe across ticks, so every fixture touched by a running effect
 * re-ran a full member scan, an annotation filter per member, and a fresh [Fixture.Property]
 * list, fifty times a second. Keying on the class instead is exact: nothing in a catalogue
 * depends on the instance (see below), so the only thing the per-instance rebuild bought was
 * the cost.
 *
 * **The catalogue is a pure function of the runtime class, but the *values* are not.**
 * [Fixture.Property.classProperty] is an unbound `KProperty1`; the receiver is supplied at call
 * time, and a property may legitimately resolve to null on some instances of the class and not
 * others (`Scantastic4Fixture.ScannerHead.colourPattern` is `if (hasColour) DmxSlider(…) else
 * null`). So: cache descriptors here, never resolved values.
 *
 * Elements are catalogued the same way even though
 * [FixtureElement][uk.me.cormack.lighting7.fixture.group.FixtureElement] does not extend
 * [Fixture]. [Fixture.Property.classProperty]'s `out Fixture` receiver bound is already treated
 * as advisory across the codebase — every read site supplies an explicit receiver and casts as
 * needed — so one entry type serves both rather than a second parallel implementation. That
 * duplication is exactly what this object was created to remove: the same scan was written out
 * six times, of which only one (`AttributeChannelWriter`'s element catalogue, whose rationale
 * this KDoc inherits) was cached.
 *
 * Thread-safe by [ConcurrentHashMap] plus `computeIfAbsent`, so a class is scanned at most once
 * even under concurrent first construction. [Fixture] is a sealed hierarchy and elements are
 * declared alongside their parents, so every key is an application-classloader class and the
 * map is bounded by the number of fixture types.
 */
object FixtureAttributeCatalogue {

    /**
     * One class's `@FixtureAttribute` members, pre-indexed for the lookups the tick path makes.
     *
     * [all] preserves `memberProperties` order. The indexes resolve ties first-wins, matching
     * the `find {}` / `firstOrNull {}` calls they replaced.
     */
    class Entry(
        /** Every annotated property on the class, in declaration-scan order. */
        val all: List<Fixture.Attribute>,
        /** [all] indexed by property name — replaces a linear scan per name lookup. */
        val byName: Map<String, Fixture.Attribute>,
        /** The `bundleWithColour` sliders indexed by category (WHITE / AMBER / UV). */
        val bundledByCategory: Map<AttributeCategory, Fixture.Attribute>,
        /**
         * The class's **RGB colour** — the [AttributeCategory.COLOUR] member whose type is a
         * [Colour][uk.me.cormack.lighting7.fixture.attribute.Colour], i.e. the one whose
         * `ExtendedColour` carries the [bundledByCategory] emitters' W/A/UV. Null if the class
         * declares none.
         *
         * Not merely the first COLOUR-category member: a colour macro or preset wheel is COLOUR
         * too (`ImgStageLineWash42LedFixture.colourMacro`, the Orbit 70's static colour select),
         * and `memberProperties` does not promise declaration order, so "first" could be the
         * wheel — which carries no emitter component and is not what `ColourTarget` writes.
         */
        val colour: Fixture.Attribute?,
        /**
         * The class's **colour wheels**: its [AttributeCategory.COLOUR] members that are settings, in
         * [all]'s order, the first being the wheel a colour palette snaps to (`PaletteResolver`) and a
         * colour chase lands on (`ColourTarget.landingOn`).
         */
        val colourWheels: List<Fixture.Attribute>,
        /** The class's `@FixtureType`. Null for element classes, which carry none. */
        val fixtureType: FixtureType?,
        /** The class's [AttributeCategory.PAN_FINE] member: what a position FX writes its fine pan to. */
        val panFine: Fixture.Attribute?,
        /** The class's [AttributeCategory.TILT_FINE] member. */
        val tiltFine: Fixture.Attribute?,
    )

    private val catalogues = ConcurrentHashMap<KClass<*>, Entry>()

    /**
     * The catalogue for [klass], scanning it on first use.
     *
     * The `get` before the `computeIfAbsent` is not redundant: `computeIfAbsent` only returns
     * lock-free when the key happens to be the *first* node in its bin, and otherwise
     * `synchronized`s on the bin head even for a key that is already present. This is called
     * once per [Fixture] construction — i.e. per touched fixture per tick, 50×/s — so the
     * steady state must not be able to take a lock. `computeIfAbsent` is still the only writer,
     * so a cold class is scanned at most once however many threads race it.
     */
    fun of(klass: KClass<*>): Entry =
        catalogues[klass] ?: catalogues.computeIfAbsent(klass) { build(it) }

    private fun Fixture.Attribute.isColourValued(): Boolean =
        (classProperty.returnType.classifier as? KClass<*>)
            ?.isSubclassOf(uk.me.cormack.lighting7.fixture.attribute.Colour::class) == true

    private fun Fixture.Attribute.isSettingValued(): Boolean =
        (classProperty.returnType.classifier as? KClass<*>)
            ?.isSubclassOf(uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting::class) == true

    private fun build(klass: KClass<*>): Entry {
        val all = klass.memberProperties.flatMap { classProperty ->
            @Suppress("UNCHECKED_CAST")
            val asFixtureAttribute = classProperty as KProperty1<out Fixture, *>
            classProperty.annotations.filterIsInstance<FixtureAttribute>().map { annotation ->
                Fixture.Attribute.fromAnnotation(asFixtureAttribute, annotation)
            }
        }
        return Entry(
            all = all,
            byName = buildMap { for (attribute in all) putIfAbsent(attribute.name, attribute) },
            bundledByCategory = buildMap {
                for (attribute in all) if (attribute.bundleWithColour) putIfAbsent(attribute.category, attribute)
            },
            colour = all.firstOrNull { it.category == AttributeCategory.COLOUR && it.isColourValued() },
            colourWheels = all.filter { it.category == AttributeCategory.COLOUR && it.isSettingValued() },
            fixtureType = klass.annotations.filterIsInstance<FixtureType>().firstOrNull(),
            panFine = all.firstOrNull { it.category == AttributeCategory.PAN_FINE },
            tiltFine = all.firstOrNull { it.category == AttributeCategory.TILT_FINE },
        )
    }
}
