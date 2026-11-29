package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.optionsKey
import uk.me.cormack.lighting7.fixture.media.FittedMedia
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor

/** Palette Steps' registry id (effects plan D8, §3.6). */
const val PALETTE_STEPS_ID = "PaletteSteps"

/** Slot Steps' registry id (effects plan D8, §3.6). */
const val SLOT_STEPS_ID = "SlotSteps"

/**
 * The category the Steps FX, Palette Steps and Slot Steps, register under: the library's Steps
 * family (terminology plan D23). It names no attribute family on purpose, since each sits in the
 * family of what it steps, and a stored one carries that family's category ([stepsFxFamily]).
 */
const val STEPS_CATEGORY = "steps"

/**
 * The family a Steps FX is stored and stamped under, or null for any other FX, whose own family
 * stands: Slot Steps steps a setting, so Beam; Palette Steps the family of its palettes, which only
 * the caller can name ([paletteFxFamily], null when it cannot).
 */
fun stepsFxFamily(fxId: String, paletteFxFamily: String?): String? = when {
    fxId.equals(SLOT_STEPS_ID, ignoreCase = true) -> "beam"
    fxId.equals(PALETTE_STEPS_ID, ignoreCase = true) -> paletteFxFamily
    else -> null
}

/**
 * The property sentinels an effect registration may declare and the client offers an effect
 * through (`fxTargetAttributes.ts`): `slider` and `setting` name a kind of property, never one.
 */
val FX_ATTRIBUTE_SENTINELS: Set<String> = setOf("slider", "setting")

/**
 * What a step effect steps through (effects plan §3.6), resolved **per head** by the target that
 * applies an [FxOutput.Steps]: no single value of a step is right for every head — a position
 * palette lands on each head's own pan and tilt, a slot name on each head's own wheel level.
 */
interface StepList {
    /** How many steps there are. An empty list steps through nothing and every head holds. */
    val size: Int

    /**
     * Step [index]'s value for [attribute] on [fixture], or null where this head cannot take it —
     * a head without that slot, a palette that names no value for the property — which then holds
     * what is underneath for that step. Called from the tick loop: never opens a transaction.
     */
    fun valueFor(index: Int, fixture: GroupableFixture, attribute: String): CueAssignmentResolver.AttributeValue?

    /**
     * Step [index] as a colour on [fixture], or null where the head holds: what the colour target
     * reads. A step may name only part of a colour — an emitter-only palette — and [StepColour.over]
     * fills the rest from what is underneath.
     */
    fun colourFor(index: Int, fixture: GroupableFixture): StepColour? =
        (valueFor(index, fixture, PaletteAttribute.COLOUR.attribute) as? CueAssignmentResolver.AttributeValue.Colour)
            ?.value?.let(StepColour::whole)

    /**
     * Step [index] as a slot of [setting], [fixture]'s colour wheel named [attribute], or null where
     * the head holds: what a colour chase lands on a wheel head (wheel-colour-chase plan D1). [media]
     * is the unit's fitted media, so a step snaps to the slot the unit actually holds nearest. Only a
     * list whose steps are colours answers; any other holds.
     */
    fun wheelSlotFor(
        index: Int,
        fixture: GroupableFixture,
        setting: DmxFixtureSetting<*>,
        attribute: String,
        media: FittedMedia?,
    ): WheelSlot? = null

    companion object {
        /** Steps through nothing. */
        val EMPTY: StepList = object : StepList {
            override val size = 0
            override fun valueFor(index: Int, fixture: GroupableFixture, attribute: String) = null
        }
    }
}

/**
 * A colour step as far as it goes: the RGB a colour row mixed for this head (its emitters with it,
 * as the row resolved them), and any emitter an explicit row names. What it leaves null is the
 * head's own underneath — a UV-only palette moves the UV and nothing else, as a layer of it does.
 */
data class StepColour(
    val rgb: ExtendedColour?,
    val white: UByte? = null,
    val amber: UByte? = null,
    val uv: UByte? = null,
) {
    /** This step on a head that holds [base]: what the step does not name stays as it is. */
    inline fun over(base: () -> ExtendedColour): ExtendedColour {
        val under = rgb ?: base()
        return ExtendedColour(
            under.color,
            white = white ?: under.white,
            amber = amber ?: under.amber,
            uv = uv ?: under.uv,
        )
    }

    companion object {
        /** A colour named whole. */
        fun whole(colour: ExtendedColour) = StepColour(colour)
    }
}

/** One slot of a colour wheel a step lands on: the option's name and its level. */
data class WheelSlot(val name: String, val level: UByte)

/**
 * Colour Cycle's list (wheel-colour-chase plan D2): its literal colours. A head with a mixed colour
 * takes each whole; a colour-wheel head lands each on its nearest slot ([wheelSlotFor]), against the
 * unit's fitted media.
 */
class ColourStepList(val colours: List<ExtendedColour>) : StepList {
    override val size: Int get() = colours.size

    override fun valueFor(index: Int, fixture: GroupableFixture, attribute: String): CueAssignmentResolver.AttributeValue? =
        colours.getOrNull(index)?.let(CueAssignmentResolver.AttributeValue::Colour)

    override fun colourFor(index: Int, fixture: GroupableFixture): StepColour? =
        colours.getOrNull(index)?.let(StepColour::whole)

    private data class WheelKey(val options: Class<*>, val attribute: String, val media: FittedMedia?)

    /**
     * Each wheel's slot per step, keyed by the class of its options, its name and the unit's media —
     * stable across the tick's fresh fixture objects, so the map holds one entry per wheel model and
     * fitting the chase has met.
     */
    private val slotsByWheel = ConcurrentHashMap<WheelKey, List<WheelSlot?>>()

    override fun wheelSlotFor(
        index: Int,
        fixture: GroupableFixture,
        setting: DmxFixtureSetting<*>,
        attribute: String,
        media: FittedMedia?,
    ): WheelSlot? {
        if (index !in colours.indices) return null
        val slots = slotsByWheel.getOrPut(WheelKey(setting.optionsKey(), attribute, media)) {
            colours.map { colour ->
                PaletteResolver.nearestWheelOption(setting, attribute, media, colour.color)
                    ?.first?.let { WheelSlot(it.name, it.level) }
            }
        }
        return slots[index]
    }

    /** How many wheels are cached: one per wheel model and fitting met. */
    internal val cachedWheels: Int get() = slotsByWheel.size

    override fun equals(other: Any?): Boolean = other is ColourStepList && other.colours == colours
    override fun hashCode(): Int = colours.hashCode()
    override fun toString(): String = "ColourStepList(${colours.size})"

    companion object {
        /** What a Colour Cycle with no colours steps through: black. */
        val BLACK = ColourStepList(listOf(ExtendedColour.BLACK))
    }
}

/**
 * Slot Steps' list: option names of a setting (a gobo wheel's *Gobo 3*, a colour wheel's *Red*),
 * looked up in **each head's own** setting options, so two models with *Gobo 3* at different levels
 * each land on their own. A name matches an option's name or its display form, ignoring case,
 * spaces and underscores — `GOBO_3`, `Gobo 3` and `gobo3` are one name. A head with no such option
 * holds what is underneath for that step.
 */
class SlotStepList(val names: List<String>) : StepList {
    override val size: Int get() = names.size

    private val wanted = names.map(::normaliseSlotName)

    /**
     * Each option set's level per step, keyed by the class of its options — a setting's options are
     * its model's enum, so the key is stable across the tick's fresh fixture objects and the map
     * holds one entry per wheel model the effect has met.
     */
    private val levelsByOptions = ConcurrentHashMap<Class<*>, List<UByte?>>()

    override fun valueFor(index: Int, fixture: GroupableFixture, attribute: String): CueAssignmentResolver.AttributeValue? {
        if (index !in names.indices) return null
        val setting = AttributeChannelWriter.resolveAttribute(fixture, attribute)?.value as? DmxFixtureSetting<*>
            ?: return null
        return levelFor(index, setting)?.let(CueAssignmentResolver.AttributeValue::Setting)
    }

    /** Step [index]'s level on [setting], a head's own — what the setting target asks, setting in hand. */
    fun levelFor(index: Int, setting: DmxFixtureSetting<*>): UByte? {
        if (index !in names.indices) return null
        return levelsFor(setting)[index]
    }

    private fun levelsFor(setting: DmxFixtureSetting<*>): List<UByte?> =
        levelsByOptions.getOrPut(setting.optionsKey()) {
            val byName = HashMap<String, UByte>()
            for (option in setting.sortedValues) byName.putIfAbsent(normaliseSlotName(option.name), option.level)
            wanted.map { byName[it] }
        }

    /** How many option sets are cached — one per wheel model met; a test reads it. */
    internal val cachedOptionSets: Int get() = levelsByOptions.size

    override fun equals(other: Any?): Boolean = other is SlotStepList && other.names == names
    override fun hashCode(): Int = names.hashCode()
    override fun toString(): String = "SlotStepList($names)"
}

/** A slot name as [SlotStepList] compares it: lower case, no spaces, underscores or dashes. */
internal fun normaliseSlotName(name: String): String =
    name.lowercase().filterNot { it == ' ' || it == '_' || it == '-' }

/**
 * One step of Palette Steps: a value palette's rows, as intents, read once off the palette when the
 * effect resolved its parameters (`TypedParams.paletteSteps`). [rows] are its deferred rows, which
 * land on any head; [bound] its fixture- and group-bound rows, each for the heads it reaches.
 */
data class PaletteStep(
    val paletteUuid: java.util.UUID,
    val name: String,
    val rows: List<Pair<String, PaletteIntent>>,
    val bound: List<BoundRow> = emptyList(),
) {
    data class BoundRow(val target: TargetRef, val attribute: String, val intent: PaletteIntent)

    /** Every row's property, deferred and bound: what [paletteStepsShape] reads. */
    internal val attributes: List<String> get() = rows.map { it.first } + bound.map { it.attribute }
}

/**
 * Palette Steps' list: value palettes, each resolved **for the head in hand** through
 * [PaletteResolver] — the one answer to what a palette does on a head, which the cook, *Apply as
 * values* and the editor's panel also ask. A position palette lands on each head's own pan and tilt
 * whether it is centre-relative (`pos:`) or in degrees (`deg:`); a beam role on its own range; a
 * colour mixed for that head's emitters, so an RGBW head and an RGB one each get their own.
 *
 * The target's property picks the row: the colour target reads the palette's colour family (the hex
 * and any explicit emitter), the position target its position row, any other target the row naming
 * its property. A head takes its own bound row where one reaches it, else the palette's deferred row,
 * chosen as a press of the palette chooses ([HeadRows]); a head with neither holds what is underneath
 * for that step, and stays a member for Order and Spread.
 *
 * Resolved per head once and kept: a resolution walks the head's properties by reflection, and the
 * tick asks every head every frame. The tick builds fresh fixture objects each frame, so a head is
 * kept by its key and property and re-resolved only when the class under that key changes (a
 * repatch to another model); what a palette resolves to on a head is its model's, not its object's.
 * Which bound rows reach a head is the patch's and its parent's fitted media's, so a list with bound
 * rows also re-resolves when [fixtures]' structure version or that media moves. The list is rebuilt
 * whenever a palette it names is edited (the parameters' version moves).
 *
 * [fixtures] answers which heads a bound row reaches; without it no bound row reaches any head.
 */
class PaletteStepList(
    val steps: List<PaletteStep>,
    private val fixtures: (() -> Fixtures)? = null,
) : StepList {
    override val size: Int get() = steps.size

    private val anyBound = steps.any { it.bound.isNotEmpty() }

    private data class Reach(val structure: Long, val media: FittedMedia?)

    private class Cached(val model: Class<*>, val reach: Reach?, val values: Array<Any?>)

    private val cache = ConcurrentHashMap<String, Cached>()

    /** What a bound row's reach onto [fixture] was read against; null where no step has one. */
    private fun reach(fixture: GroupableFixture): Reach? {
        if (!anyBound) return null
        val rig = fixtures?.invoke() ?: return null
        return Reach(rig.structureVersion, PaletteFanOut.mediaOf(fixture, rig::fittedMediaFor))
    }

    /** [step]'s rows on [fixture]: the bound rows that reach it, and the deferred rows. */
    private fun rowsOn(step: PaletteStep, fixture: GroupableFixture): HeadRows {
        if (step.bound.isEmpty()) return HeadRows(emptyList(), step.rows)
        val rig = fixtures?.invoke() ?: return HeadRows(emptyList(), step.rows)
        val own = step.bound
            .filter { PaletteReferences.reaches(rig, it.target, it.attribute, fixture) }
            .map { it.attribute to it.intent }
        return HeadRows(own, step.rows)
    }

    override fun valueFor(index: Int, fixture: GroupableFixture, attribute: String): CueAssignmentResolver.AttributeValue? {
        if (index !in steps.indices) return null
        if (isColourAttribute(attribute)) {
            return colourFor(index, fixture)?.let { CueAssignmentResolver.AttributeValue.Colour(it.over { ExtendedColour.BLACK }) }
        }
        return resolved(fixture, attribute) { resolveStep(rowsOn(it, fixture), fixture, attribute) }[index]
            as CueAssignmentResolver.AttributeValue?
    }

    override fun colourFor(index: Int, fixture: GroupableFixture): StepColour? {
        if (index !in steps.indices) return null
        return resolved(fixture, COLOUR_KEY) { resolveColour(rowsOn(it, fixture), fixture) }[index] as StepColour?
    }

    private inline fun resolved(fixture: GroupableFixture, attribute: String, resolve: (PaletteStep) -> Any?): Array<Any?> {
        val key = "${fixture.targetKey}|$attribute"
        val model = fixture.javaClass
        val reach = reach(fixture)
        cache[key]?.takeIf { it.model == model && it.reach == reach }?.let { return it.values }
        val values = Array(steps.size) { resolve(steps[it]) }
        cache[key] = Cached(model, reach, values)
        return values
    }

    /**
     * The palette's colour on a wheel head: its colour row snapped through [PaletteResolver] with the
     * unit's [media], as a press of it lands, and kept per head with the media it was snapped against.
     */
    override fun wheelSlotFor(
        index: Int,
        fixture: GroupableFixture,
        setting: DmxFixtureSetting<*>,
        attribute: String,
        media: FittedMedia?,
    ): WheelSlot? {
        if (index !in steps.indices) return null
        val key = "${fixture.targetKey}|$attribute"
        val model = fixture.javaClass
        val reach = reach(fixture)
        val slots = wheelCache[key]?.takeIf { it.model == model && it.media == media && it.reach == reach }?.slots
            ?: Array(steps.size) { resolveWheelSlot(rowsOn(steps[it], fixture), fixture, setting, attribute, media) }
                .also { wheelCache[key] = CachedWheel(model, media, reach, it) }
        return slots[index]
    }

    private class CachedWheel(val model: Class<*>, val media: FittedMedia?, val reach: Reach?, val slots: Array<WheelSlot?>)

    private val wheelCache = ConcurrentHashMap<String, CachedWheel>()

    /** How many heads (by key and property) are cached; a test reads it. */
    internal val cachedHeads: Int get() = cache.size + wheelCache.size

    override fun equals(other: Any?): Boolean = other is PaletteStepList && other.steps == steps
    override fun hashCode(): Int = steps.hashCode()
    override fun toString(): String = "PaletteStepList(${steps.map { it.name }})"

    /**
     * One step's rows on one head: [own], the bound rows reaching it, and [deferred], chosen between
     * as a press chooses ([PaletteReferences.firstFor]). A property comes from [own] where a row
     * there names it, else from [deferred]; within either, the first that resolves on the head wins
     * over the first by name.
     *
     * The colour family is one set, picked as a press of the colour picks: [own]'s colour rows where
     * they hold the hex (or [deferred] holds none), else [deferred]'s. The mix and the wheel both
     * read [colourRows], so a head's own white never joins the palette's deferred hex.
     */
    internal class HeadRows(
        val own: List<Pair<String, PaletteIntent>>,
        val deferred: List<Pair<String, PaletteIntent>>,
    ) {
        fun choose(
            named: (Pair<String, PaletteIntent>) -> Boolean,
            lands: (Pair<String, PaletteIntent>) -> Boolean,
        ): Pair<String, PaletteIntent>? {
            fun from(rows: List<Pair<String, PaletteIntent>>) =
                PaletteReferences.firstFor(rows, lands = { named(it) && lands(it) }, named = named)
            return from(own) ?: from(deferred)
        }

        fun colourRows(): List<Pair<String, PaletteIntent>> {
            val own = own.filter(::isColourRow)
            val deferred = deferred.filter(::isColourRow)
            return if (own.any(::isHexRow) || deferred.none(::isHexRow)) own.ifEmpty { deferred } else deferred
        }

        private fun isColourRow(row: Pair<String, PaletteIntent>): Boolean =
            PaletteAttribute.ofOrNull(row.first)?.family == AttributeFamily.COLOUR

        private fun isHexRow(row: Pair<String, PaletteIntent>): Boolean =
            PaletteAttribute.ofOrNull(row.first) == PaletteAttribute.COLOUR
    }

    companion object {
        private const val COLOUR_KEY = "#colour"

        private fun isColourAttribute(attribute: String): Boolean {
            val lower = attribute.lowercase()
            return lower == "colour" || lower == "color" || lower == "rgbcolour"
        }

        /**
         * One palette on one head, for the property a target applies. Fitted media is not consulted:
         * it decides only which **wheel** slot a colour snaps to, which [wheelSlotFor] answers.
         */
        internal fun resolveStep(
            step: HeadRows,
            fixture: GroupableFixture,
            attribute: String,
        ): CueAssignmentResolver.AttributeValue? {
            if (isColourAttribute(attribute)) {
                return resolveColour(step, fixture)?.let { CueAssignmentResolver.AttributeValue.Colour(it.over { ExtendedColour.BLACK }) }
            }
            val known = if (attribute.equals("position", ignoreCase = true)) {
                PaletteAttribute.POSITION
            } else {
                PaletteAttribute.ofOrNull(attribute)
            }
            val row = step.choose(
                named = { (name, _) ->
                    if (known != null) PaletteAttribute.ofOrNull(name) == known else name.equals(attribute, ignoreCase = true)
                },
                lands = { (_, intent) -> PaletteResolver.resolve(fixture, attribute, intent, null).isSupported },
            ) ?: return null
            return PaletteResolver.resolve(fixture, attribute, row.second, null).value
        }

        /**
         * The palette's hex row on a wheel head, from the colour set [HeadRows.colourRows] picks,
         * snapped as a press of it is; null where it has none.
         */
        internal fun resolveWheelSlot(
            step: HeadRows,
            fixture: GroupableFixture,
            setting: DmxFixtureSetting<*>,
            attribute: String,
            media: FittedMedia?,
        ): WheelSlot? {
            fun snapped(intent: PaletteIntent): UByte? =
                (PaletteResolver.resolve(fixture, attribute, intent, media).value as? CueAssignmentResolver.AttributeValue.Setting)
                    ?.channelValue
            val hexRows = step.colourRows().filter { PaletteAttribute.ofOrNull(it.first) == PaletteAttribute.COLOUR }
            val intent = PaletteReferences.firstFor(hexRows, lands = { snapped(it.second) != null }, named = { true })?.second
                ?: return null
            val level = snapped(intent) ?: return null
            val option = setting.sortedValues.firstOrNull { it.level == level } ?: return null
            return WheelSlot(option.name, option.level)
        }

        /**
         * The palette's colour family on this head, as a layer of it would put it there: refused
         * whole where the head lacks an emitter the palette names ([PaletteResolver.unmetColourRequirement],
         * the cook's own rule — half a colour is a wrong colour), else the hex mixed for its
         * emitters and each explicit emitter row over the emitter it names. What the palette does
         * not name is left to the head underneath ([StepColour.over]).
         */
        internal fun resolveColour(step: HeadRows, fixture: GroupableFixture): StepColour? {
            val colourRows = step.colourRows()
            if (colourRows.isEmpty()) return null
            if (PaletteResolver.unmetColourRequirement(fixture, colourRows, null) != PaletteResolver.ColourRequirement.Met) {
                return null
            }
            var rgb: ExtendedColour? = null
            var white: UByte? = null
            var amber: UByte? = null
            var uv: UByte? = null
            for ((name, intent) in colourRows) {
                val attribute = PaletteAttribute.ofOrNull(name) ?: continue
                val value = PaletteResolver.resolve(fixture, attribute.attribute, intent, null).value
                when (attribute) {
                    PaletteAttribute.COLOUR -> rgb = (value as? CueAssignmentResolver.AttributeValue.Colour)?.value ?: rgb
                    PaletteAttribute.WHITE -> white = stepByte(value) ?: white
                    PaletteAttribute.AMBER -> amber = stepByte(value) ?: amber
                    PaletteAttribute.UV -> uv = stepByte(value) ?: uv
                    else -> Unit
                }
            }
            if (rgb == null && white == null && amber == null && uv == null) return null
            return StepColour(rgb, white, amber, uv)
        }
    }
}

/**
 * How far short of a boundary — a step's, an edge's or a whole cycle's — a phase may fall and still
 * be on it: a member's phase is the clock's less its offset, wrapped into the cycle, and that
 * arithmetic can land a rounding error (~1e-15) under a boundary — a third of a cycle comes back as
 * 0.33333333333333326. In steps for [stepIndex], in cycles elsewhere.
 */
const val PHASE_EPSILON = 1e-9

/** [phase] in `[0, 1)`, a phase a rounding error short of a whole cycle read as the next one's start. */
fun cyclePhase(phase: Double): Double {
    val within = phase - floor(phase)
    return if (within + PHASE_EPSILON >= 1.0) 0.0 else within
}

/**
 * Which of [n] equal steps of a cycle [phase] is on, 0 until n − 1: the one place an FX turns a phase
 * into a step, so every member of a chase steps on the same sample. A phase a rounding error short of
 * a boundary is on the step it reaches.
 */
fun stepIndex(phase: Double, n: Int): Int {
    require(n > 0) { "a cycle of no steps" }
    return floor(cyclePhase(phase) * n + PHASE_EPSILON).toInt().coerceAtMost(n - 1)
}

/** How far through its step [stepIndex] finds [phase], from 0 at the boundary to short of 1. */
fun stepWithin(phase: Double, n: Int): Double =
    (cyclePhase(phase) * n - stepIndex(phase, n)).coerceAtLeast(0.0)

/**
 * [phase] is short of [edge], a fraction of the cycle where an FX's output changes (a strobe's on
 * ratio, a pulse's attack), with [stepIndex]'s tolerance.
 */
fun phaseBefore(phase: Double, edge: Double): Boolean = cyclePhase(phase) + PHASE_EPSILON < edge

/** How a crossing between two steps runs: evenly, or eased in and out on a half cosine (Colour Cycle's Smooth). */
enum class StepEase { LINEAR, COSINE }

/**
 * The step a phase is on (effects plan §3.6): [steps] in equal segments of the cycle, each held for
 * `1 − fadeRatio` of its segment and crossing to the next over the rest, by [ease]. The last step
 * crosses back to the first. A list of one is that step throughout; an empty one is [FxOutput.Steps]
 * over nothing, which every head holds through.
 *
 * [fadeRatio] is clamped to 0–1 unless [clampFade] is false: then a ratio above 1 never holds, each
 * crossing starting `(fade − 1) / fade` of the way through, as Colour Cycle's Fade reads one.
 *
 * With [split] the rest of the segment is the two steps' split instead of a crossing
 * (wheel-colour-chase plan D4): `blend` held at a half, and [FxOutput.Steps.split] how far through
 * the split the phase is.
 *
 * Direction needs nothing here: a Backward or Bounce phase runs the segments back, and the blend
 * with them, so a reversed cycle crosses from each step into the one before it.
 */
fun stepsAt(
    phase: Double,
    steps: StepList,
    fadeRatio: Double = 0.0,
    ease: StepEase = StepEase.LINEAR,
    split: Boolean = false,
    clampFade: Boolean = true,
): FxOutput.Steps {
    val n = steps.size
    if (n <= 1) return FxOutput.Steps(0, 0, 0.0, steps)
    val from = stepIndex(phase, n)
    val to = (from + 1) % n
    val within = stepWithin(phase, n)
    val fade = if (clampFade) fadeRatio.coerceIn(0.0, 1.0) else fadeRatio.coerceAtLeast(0.0)
    val hold = 1.0 - fade
    if (fade <= 0.0 || within < hold) return FxOutput.Steps(from, to, 0.0, steps)
    val t = ((within - hold) / fade).coerceIn(0.0, 1.0)
    if (split) return FxOutput.Steps(from, to, 0.5, steps, split = t)
    val blend = when (ease) {
        StepEase.LINEAR -> t
        StepEase.COSINE -> (1.0 - cos(t * PI)) / 2.0
    }
    return FxOutput.Steps(from, to, blend, steps)
}

/**
 * What a Palette Steps list is as one effect (effects plan §3.6, §4.4): the one family of its
 * palettes, the category it is stored and offered under, and the property it drives when the row
 * that holds it names none — an effect palette's, or any other stored without one.
 */
data class PaletteStepsShape(val family: AttributeFamily, val fxFamily: String, val attribute: String)

/** The FX family an attribute family is offered under — [attributeFamilyForFxFamily] read backwards. */
fun fxFamilyForAttributeFamily(family: AttributeFamily): String = when (family) {
    AttributeFamily.INTENSITY -> "intensity"
    AttributeFamily.COLOUR -> "colour"
    AttributeFamily.POSITION -> "position"
    AttributeFamily.BEAM -> "beam"
}

/**
 * [steps] as one effect, or the reason they cannot be: every palette in one family, and — but for
 * colour, whose palettes are one colour whatever rows they spell it with — a property every one of
 * them names, the first in the palette vocabulary's order where they share several (a Level and a
 * Strobe in every Intensity palette step the level).
 */
fun paletteStepsShape(steps: List<PaletteStep>): Result<PaletteStepsShape> {
    if (steps.isEmpty()) return Result.failure(IllegalArgumentException("Palette Steps needs at least one palette"))
    val families = steps.map { step ->
        step.attributes.mapNotNull { PaletteAttribute.ofOrNull(it)?.family }.distinct().singleOrNull()
            ?: return Result.failure(IllegalArgumentException("Palette '${step.name}' is in no one family"))
    }
    val family = families.distinct().singleOrNull()
        ?: return Result.failure(
            IllegalArgumentException(
                "Palette Steps steps through palettes of one family — these are " +
                    families.distinct().joinToString(" and ") { it.name.lowercase() },
            ),
        )
    if (family == AttributeFamily.COLOUR) {
        return Result.success(PaletteStepsShape(family, fxFamilyForAttributeFamily(family), "colour"))
    }
    val attribute = PaletteAttribute.forFamily(family).firstOrNull { attribute ->
        steps.all { step -> step.attributes.any { PaletteAttribute.ofOrNull(it) == attribute } }
    } ?: return Result.failure(
        IllegalArgumentException("These palettes name no ${family.name.lowercase()} attribute in common, so the steps have nothing to step"),
    )
    return Result.success(PaletteStepsShape(family, fxFamilyForAttributeFamily(family), attribute.attribute))
}

/** Every entry of a Palette Steps `palettes` parameter through [source], an entry that cannot be a step dropped. */
fun PaletteSource.paletteStepsOf(parameter: String?): List<PaletteStep> =
    parameter.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull(::paletteStep)
