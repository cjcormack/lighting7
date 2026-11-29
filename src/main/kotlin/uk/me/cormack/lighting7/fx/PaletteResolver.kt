package uk.me.cormack.lighting7.fx

import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.dmx.DmxColour
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureZoomSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.dmx.DmxWhiteMixColour
import uk.me.cormack.lighting7.fixture.media.FittedMedia
import uk.me.cormack.lighting7.fixture.media.colourOf
import uk.me.cormack.lighting7.fixture.trait.WithAmber
import uk.me.cormack.lighting7.fixture.trait.WithPosition
import uk.me.cormack.lighting7.fixture.trait.WithWhite
import uk.me.cormack.lighting7.fixture.attribute.Slider
import java.awt.Color
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns a [PaletteIntent] into a value for **one head**.
 *
 * The single implementation, and that is a requirement rather than tidiness. Three callers ask the
 * same question and must get the same answer:
 *
 *  1. **cook** — [CueComposer.applyLayer], for a layer tracking a template;
 *  2. ***Apply as values*** — `POST /{projectId}/palettes/{id}/apply`, writing literals into the
 *     programmer;
 *  3. **the editor's "resolves to" panel** — `POST /{projectId}/palettes/resolve`.
 *
 * If (3) computed its own ΔE the editor would be promising something the rig does not do, which is
 * exactly the failure the template idea exists to prevent: the panel's whole job is to let an
 * operator read the degradation *before* saving.
 *
 * ## Resolution goes by name, then by category
 *
 * A template names a property (`rgbColour`, `dimmer`, `zoom`, `position`) and the same name resolves
 * on nearly every head in this rig. Colour is the exception and it is not cosmetic: the MAC 250's
 * colour is a wheel, `colourWheel`, and it has no `rgbColour`, so a name-only lookup misses it and
 * the head silently drops out of every colour template. So a colour intent falls back to
 * **whichever property carries the colour**, and [Resolution.attribute] reports the name that was
 * actually resolved — which the cook must then use, because that is the name [AttributeChannelWriter]
 * will be handed downstream.
 */
object PaletteResolver {
    private val logger = LoggerFactory.getLogger(PaletteResolver::class.java)

    /** Below this ΔE a white mix reproduces the colour asked for — a byte's rounding, not a snap. */
    private const val WHITE_MIX_EXACT_DELTA_E = 1.0

    /**
     * What happened to the intent on the way to this head. Reported to the operator, not just
     * logged: "it works" and "it works, roughly" are different answers and the editor shows both.
     */
    sealed interface Note {
        /** Resolved with nothing lost. */
        data object Exact : Note

        /** Outside this head's range, so it was pulled to the edge. [to] is operator-facing. */
        data class Clamped(val to: String) : Note

        /**
         * A continuous intent landed on a discrete wheel, or on the nearest mix of a warm/cold
         * white pair ([slot] then names the mix's temperature). [deltaE] is CIE76 in Lab against
         * the slot's declared preview or the mix's colour — see [nearestColourSlot] for what that
         * number is worth.
         */
        data class Snapped(val slot: String, val deltaE: Double) : Note

        /** Resolved, but through fewer emitters than the intent asked for. */
        data class Degraded(val how: String) : Note

        /** This head cannot take this intent at all, and here is why. */
        data class Unsupported(val reason: String) : Note
    }

    /**
     * One head's answer. [value] is null exactly when [note] is [Note.Unsupported] — a head that
     * cannot take the intent contributes nothing rather than contributing a default.
     */
    data class Resolution(
        val value: CueAssignmentResolver.AttributeValue?,
        val attribute: String,
        val note: Note,
        /**
         * A centre-relative position on a head with fine pan or tilt: the position to the nearest fine
         * step (D8). [value] keeps the coarse bytes rounded, for a writer that writes no fine; a writer
         * that writes [Fine.fines] writes [Fine.position] with them.
         */
        val fine: Fine? = null,
    ) {
        val isSupported: Boolean get() = value != null

        /** [value], with [fine]'s writes where there are any: the `(property, value)` pairs to land. */
        fun writes(): List<Pair<String, CueAssignmentResolver.AttributeValue>> {
            val landed = value ?: return emptyList()
            val f = fine ?: return listOf(attribute to landed)
            return listOf(attribute to f.position) + f.fines
        }
    }

    /**
     * A position as a head with fine channels takes it: [position]'s coarse bytes split from the 16-bit
     * value on each axis that has a fine channel, and that axis's fine byte by property name in [fines].
     */
    data class Fine(
        val position: CueAssignmentResolver.AttributeValue.Position,
        val fines: List<Pair<String, CueAssignmentResolver.AttributeValue.Slider>>,
    ) {
        /** The fine byte for [attribute], or null when it is neither fine property. */
        fun fineFor(attribute: String): CueAssignmentResolver.AttributeValue.Slider? =
            fines.firstOrNull { it.first == attribute }?.second
    }

    /**
     * [media] is the head's fitted media (`Fixtures.fittedMediaFor`) — the colours its wheel's or
     * scroller's slots actually hold. Required, not defaulted, so no caller can snap against the
     * type's stock string by forgetting it; null is a head with nothing fitted.
     */
    fun resolve(
        fixture: GroupableFixture,
        attribute: String,
        intent: PaletteIntent,
        media: FittedMedia?,
    ): Resolution = when (intent) {
        is PaletteIntent.Colour -> resolveColour(fixture, attribute, intent, media)
        is PaletteIntent.Position -> resolvePosition(fixture, attribute, intent)
        is PaletteIntent.Percent -> resolvePercent(fixture, attribute, intent)
        is PaletteIntent.Level -> resolveLevel(fixture, attribute, intent)
        is PaletteIntent.Switch -> resolveSwitch(fixture, attribute, intent)
    }

    /**
     * [unmetColourRequirement]'s answer, and the distinction the editor's panel turns on.
     *
     * A **string was not enough.** `resolvePaletteAgainstPatch` has to tell "this head was never a
     * candidate" (omit it silently — a hazer has no business in a colour template's panel) from
     * "this head could have taken it and cannot" (say so, loudly: *that* is the question the panel
     * exists to answer). It used to make that call by string-matching the reason against a private
     * `NOT_A_CANDIDATE = "no colour"` constant, which broke the moment emitters arrived — a UV-only
     * template answers `"no uv"` for every head in the rig, so a rig-wide resolve listed every
     * dimmer and PAR as a failure instead of omitting them.
     */
    sealed interface ColourRequirement {
        /** Every colour row resolves on this head. */
        data object Met : ColourRequirement

        /** No colour at all — not a candidate for a colour template, and not worth reporting. */
        data class NotACandidate(val reason: String) : ColourRequirement

        /**
         * Has colour, but lacks an emitter this template names outright. Reported.
         *
         * [attribute] is the row that actually failed, and it is carried rather than left to the
         * caller to guess: a skip reported against `rgbColour` for a UV-only template names a
         * property that template does not have, which a client cross-referencing the skip against
         * the row list would drop on the floor.
         */
        data class Unmet(val reason: String, val attribute: String) : ColourRequirement
    }

    /**
     * Can this head serve [rows]' **colour-family** rows as a set?
     *
     * A colour template's rows are facets of one output: an explicit amber row is there precisely
     * because the hex alone does not get where the operator wanted, so a head missing that emitter
     * would take a *different* colour rather than a partial one. Half a colour is a wrong answer
     * delivered confidently, which is worse than no answer — so the head takes none of them and the
     * reason is reported.
     *
     * Deliberately scoped to colour. The other families' rows are independent roles — a head with
     * zoom but no frost should still take the zoom — so they keep the per-row skip they have always
     * had. [rows] may hold rows of any family; the others are ignored here.
     *
     * Lives beside [resolve] rather than in each caller for the reason this whole object is a
     * singleton: cook, *Apply as values* and the editor's panel must give one answer, and the panel's job
     * is to show the operator this refusal *before* they save.
     */
    fun unmetColourRequirement(
        fixture: GroupableFixture,
        rows: List<Pair<String, PaletteIntent>>,
        media: FittedMedia?,
    ): ColourRequirement {
        val colourFamily = rows.filter {
            PaletteAttribute.ofOrNull(it.first)?.family == AttributeFamily.COLOUR
        }
        if (colourFamily.isEmpty()) return ColourRequirement.Met

        if (!hasColour(fixture, media)) return ColourRequirement.NotACandidate("no colour")

        for ((attribute, intent) in colourFamily) {
            val note = resolve(fixture, attribute, intent, media).note
            if (note is Note.Unsupported) return ColourRequirement.Unmet(note.reason, attribute)
        }
        return ColourRequirement.Met
    }

    /**
     * Has this head any colour at all — the question that makes it a candidate for a colour
     * template ([unmetColourRequirement]) and that decides whether a colour row fans from a parent
     * to its cells ([PaletteFanOut]).
     *
     * Asked through [resolveColour] itself rather than by a second property walk, so the panel's
     * omit rule, the fan-out and the cook's resolution cannot drift apart about what having colour
     * means. The hex is irrelevant — only the Unsupported arm is read — and it has to be asked
     * separately rather than inferred from the rows, because an emitter-only template has no colour
     * row to infer it from.
     */
    fun hasColour(fixture: GroupableFixture, media: FittedMedia?): Boolean = resolve(
        fixture,
        PaletteAttribute.COLOUR.attribute,
        PaletteIntent.Colour("#000000", WhitePolicy.RGB_ONLY),
        media,
    ).note !is Note.Unsupported

    /**
     * Does this head **have** the property a template row names — whether or not this particular
     * intent resolves on it? The presence question [PaletteFanOut] decides a parent's fan-out by:
     * a parent with its own pan but no annotated degree range keeps a position row (and reports
     * why it cannot take it) rather than handing it to cells.
     *
     * Colour-family rows ask [hasColour]; a position row asks for pan and tilt; every other row
     * asks the same `AttributeChannelWriter.resolveAttribute` lookup its resolve arm makes first.
     */
    fun hasAttribute(fixture: GroupableFixture, attribute: String, media: FittedMedia?): Boolean =
        when (val known = PaletteAttribute.ofOrNull(attribute)) {
            null -> AttributeChannelWriter.resolveAttribute(fixture, canonicalAttributeName(attribute)) != null
            PaletteAttribute.POSITION -> fixture is WithPosition
            else -> if (known.family == AttributeFamily.COLOUR) {
                hasColour(fixture, media)
            } else {
                AttributeChannelWriter.resolveAttribute(fixture, canonicalAttributeName(attribute)) != null
            }
        }

    // ─── Colour ─────────────────────────────────────────────────────────────

    /**
     * The **fixture-free** reading of a colour intent, for consumers holding no head.
     *
     * An FX colour parameter is one of them and the reason this exists: an effect's output is a
     * single [ExtendedColour] applied to every head it targets, so there is no fixture to ask
     * whether it has a white emitter. This resolves as though the head were RGBW — the common case
     * in this rig — which makes a template referenced from an effect produce **the same channels**
     * as the same template applied as a layer on any RGBW or RGBWA head.
     *
     * **Know what that costs a head with no white emitter**, because it is sharper than "one
     * emitter short". Under [WhitePolicy.EXTRACT] the neutral is taken *out of RGB* here, and
     * `ColourTarget.applyExtendedChannel` then silently drops the white byte on a head that has no
     * white property — so the head receives the reduced RGB with nothing compensating for it, and
     * reads both **dimmer and more saturated** than the hex asked for (`#FF9D4A` lands as
     * `#B55300`). It is not the RGB-only reading; it is worse than the RGB-only reading. An
     * amber-but-no-white head fares the same way, since [mixColour] routes the neutral to amber
     * only when there is no white to route it to, and here there always notionally is.
     *
     * That is the accepted trade for matching the layer exactly on the common head. If a rig is
     * mostly RGB-only, resolving with [WhitePolicy.RGB_ONLY] here instead is a one-line change and
     * inverts which class of head is exact.
     *
     * It goes through the same [mixColour] as [resolve] rather than repeating the arithmetic,
     * because the value an editor previews and the value the rig receives drifting apart is the
     * failure this whole area is built to avoid.
     */
    fun resolveColourGeneric(intent: PaletteIntent.Colour): ExtendedColour? {
        val target = parseHex(intent.hex) ?: return null
        return mixColour(target, intent.policy, hasWhite = true, hasAmber = true).first
    }

    /**
     * [resolveColourGeneric] over a whole colour template — the hex row plus its explicit emitters.
     *
     * An FX colour parameter naming a template gets **one** [ExtendedColour] to apply to every head
     * it targets, so the emitter rows have to be folded in here or they would simply not happen:
     * reading `rows[0]` and stopping was correct only while a colour template could hold exactly one
     * row, and relaxing that without this would make `pal:` silently drop an amber the operator can
     * see in the library.
     *
     * An explicit emitter row **overwrites** whatever the policy put in that emitter rather than
     * adding to it. That cannot actually collide today — the write boundary refuses an explicit
     * white or amber row beside a non-`RGB_ONLY` policy — but the precedence is stated rather than
     * left to argument order, because a row an operator typed should win over one the desk inferred.
     *
     * Null when there is no colour row *and* no emitter row, or when the hex will not parse. A
     * template of emitters alone resolves against black, which is the honest reading: it asserts
     * those emitters and says nothing about RGB, and an effect's single output has no way to say
     * "leave RGB alone" — the layer path, which does, is where that distinction survives.
     */
    fun resolveColourGeneric(rows: List<Pair<String, PaletteIntent>>): ExtendedColour? {
        var base: ExtendedColour? = null
        var white: UByte? = null
        var amber: UByte? = null
        var uv: UByte? = null

        for ((attribute, intent) in rows) {
            when (PaletteAttribute.ofOrNull(attribute)) {
                PaletteAttribute.COLOUR ->
                    if (intent is PaletteIntent.Colour) base = resolveColourGeneric(intent) ?: return null
                PaletteAttribute.WHITE -> if (intent is PaletteIntent.Level) white = intent.value.toUByte()
                PaletteAttribute.AMBER -> if (intent is PaletteIntent.Level) amber = intent.value.toUByte()
                PaletteAttribute.UV -> if (intent is PaletteIntent.Level) uv = intent.value.toUByte()
                else -> Unit
            }
        }

        if (base == null && white == null && amber == null && uv == null) return null
        val resolved = base ?: ExtendedColour(Color.BLACK)
        return resolved.copy(
            white = white ?: resolved.white,
            amber = amber ?: resolved.amber,
            uv = uv ?: resolved.uv,
        )
    }

    private fun resolveColour(
        fixture: GroupableFixture,
        attribute: String,
        intent: PaletteIntent.Colour,
        media: FittedMedia?,
    ): Resolution {
        val target = parseHex(intent.hex)
            ?: return Resolution(null, attribute, Note.Unsupported("'${intent.hex}' is not a colour"))

        // One walk of the head's properties, not one per lookup (sweep item C8):
        // `resolvedAttributes` reflects — a `KProperty1.call` per declared property — and the cook
        // asks this once per head per template row.
        val attributes = AttributeChannelWriter.resolvedAttributes(fixture)

        // Mixed colour first, whatever it is called on this head.
        val mixed = attributes.firstOrNull { it.value is DmxColour }
        if (mixed != null) {
            val hasWhite = (fixture as? WithWhite)?.white is DmxSlider
            val hasAmber = (fixture as? WithAmber)?.amber is DmxSlider
            val (colour, note) = mixColour(target, intent.policy, hasWhite, hasAmber)
            return Resolution(CueAssignmentResolver.AttributeValue.Colour(colour), mixed.name, note)
        }

        // Then a warm/cold white pair: the nearest mix, and the colour it makes.
        val whiteMix = attributes.firstOrNull { it.value is DmxWhiteMixColour }
        if (whiteMix != null) {
            val mix = (whiteMix.value as DmxWhiteMixColour).mix
            val levels = mix.levelsFor(target)
            val made = mix.colourOf(levels.warm, levels.cold)
            val deltaE = labDistance(toLab(target), toLab(made))
            val note = when (val kelvin = mix.kelvinOf(levels)) {
                null -> Note.Exact
                else -> if (deltaE < WHITE_MIX_EXACT_DELTA_E) Note.Exact else Note.Snapped("$kelvin K", deltaE)
            }
            return Resolution(CueAssignmentResolver.AttributeValue.Colour(ExtendedColour(made)), whiteMix.name, note)
        }

        // Then a colour wheel: a discrete set of slots, each with a declared preview.
        val wheel = attributes
            .firstOrNull { it.category == AttributeCategory.COLOUR && it.value is DmxFixtureSetting<*> }
        if (wheel != null) {
            val setting = wheel.value as DmxFixtureSetting<*>
            val snapped = nearestColourSlot(setting, wheel.name, media, target)
                ?: return Resolution(
                    null, wheel.name,
                    Note.Unsupported("colour wheel has no annotated slot previews"),
                )
            return Resolution(
                CueAssignmentResolver.AttributeValue.Setting(snapped.level),
                wheel.name,
                Note.Snapped(snapped.name, snapped.deltaE),
            )
        }

        return Resolution(null, attribute, Note.Unsupported("no colour"))
    }

    /**
     * Distribute one target colour across R/G/B plus whatever extra emitters this head has.
     *
     * [WhitePolicy.EXTRACT] moves `min(r, g, b)` — the neutral part of the colour — out of RGB and
     * into the **white** emitter, which is what makes the result brighter and cleaner at the same
     * hue. It goes to **amber only when there is no white**: amber is not neutral, so extracting
     * into it shifts the result warm, which is a different (and useful) trick that needs a
     * colorimetric fit rather than a subtraction. UV is never part of a colour match and stays at
     * zero under every policy — which is why a head's UV channel is not even asked about here.
     */
    private fun mixColour(
        target: Color,
        policy: WhitePolicy,
        hasWhite: Boolean,
        hasAmber: Boolean,
    ): Pair<ExtendedColour, Note> {
        val extraEmitter = hasWhite || hasAmber
        if (policy == WhitePolicy.RGB_ONLY || !extraEmitter) {
            // Not `Degraded`: on a head with no extra emitters, "RGB only" and every other policy
            // produce identical channels, so there is nothing for the operator to know.
            val note = if (policy != WhitePolicy.RGB_ONLY && !extraEmitter) {
                Note.Degraded("RGB only — no white or amber emitter")
            } else {
                Note.Exact
            }
            return ExtendedColour(target) to note
        }

        val neutral = minOf(target.red, target.green, target.blue)
        val toWhite = if (hasWhite) neutral else 0
        val toAmber = if (!hasWhite && hasAmber) neutral else 0
        val rgb = when (policy) {
            WhitePolicy.EXTRACT -> Color(
                target.red - neutral,
                target.green - neutral,
                target.blue - neutral,
            )
            // Additive drives the emitters *alongside* RGB rather than instead of part of it, so
            // RGB is untouched and the head reads brighter than the hex alone.
            else -> target
        }
        val colour = ExtendedColour(
            color = rgb,
            white = toWhite.toUByte(),
            amber = toAmber.toUByte(),
            uv = 0u,
        )
        val note = when {
            hasWhite -> Note.Exact
            else -> Note.Degraded("no white emitter — neutral driven through amber")
        }
        return colour to note
    }

    /** One wheel slot and how far it is from what was asked for. */
    private data class SnappedSlot(val name: String, val level: UByte, val deltaE: Double)

    /**
     * The wheel slot closest to [target] by CIE76 ΔE in Lab.
     *
     * ΔE is only as good as the annotation: `colourPreview` values are documented as "best-effort
     * approximations for the UI" (see `RobeColorSpot575Fixture`), so this number says "how close
     * the desk *believes* it got", which is exactly what the editor needs to show before a save.
     * Slots with no preview are not candidates — a null preview means a band with no single colour
     * (`noColour`) or an empty fitted slot, never "this slot is black" — and nor is a black preview,
     * which is a blackout band (the Slender bar's), not a colour a template asks for.
     *
     * Each slot's colour is the **unit's**: its fitted gel where it has one, else the type's stock
     * preview ([colourOf]), so a template snaps a scroller to the frame that actually holds the
     * nearest gel on this unit rather than the frame ETC's stock string would have it in.
     */
    private fun nearestColourSlot(
        setting: DmxFixtureSetting<*>,
        attribute: String,
        media: FittedMedia?,
        target: Color,
    ): SnappedSlot? {
        val (slot, deltaE) = nearestWheelOption(setting, attribute, media, target) ?: return null
        // A fitted gel is named beside its frame, so the editor reads "the frame holding R26".
        val fitted = media?.slot(attribute, slot.name)?.gel
        return SnappedSlot(if (fitted != null) "${slot.name} ($fitted)" else slot.name, slot.level, deltaE)
    }

    /**
     * [nearestColourSlot]'s choice as the option itself and its ΔE: what a colour chase lands a step
     * on ([ColourStepList]), which wants the option rather than the editor's words for it.
     */
    internal fun nearestWheelOption(
        setting: DmxFixtureSetting<*>,
        attribute: String,
        media: FittedMedia?,
        target: Color,
    ): Pair<DmxFixtureSettingValue, Double>? {
        val targetLab = toLab(target)
        var best: DmxFixtureSettingValue? = null
        var bestDelta = Double.MAX_VALUE
        for (slot in setting.sortedValues) {
            val preview = media.colourOf(attribute, slot) ?: continue
            val colour = parseHex(preview) ?: continue
            if (colour.red == 0 && colour.green == 0 && colour.blue == 0) continue
            val delta = labDistance(targetLab, toLab(colour))
            if (best == null || delta < bestDelta) {
                best = slot
                bestDelta = delta
            }
        }
        return best?.let { it to bestDelta }
    }

    // ─── Position ───────────────────────────────────────────────────────────

    /**
     * A position intent to this head's coarse pan and tilt, in either unit (venue-visit plan P3).
     *
     * **Centre-relative** (`pos:`, every new write): the same fraction of each axis's own travel on
     * every head — [centreToDmx] — so it needs no degree annotation and lands on any DMX-backed
     * mover. **Degrees** (`deg:`, stored before D3): through this head's own annotated range, as it
     * always resolved. A head with no `degMin`/`degMax` on its pan or tilt reports
     * [Note.Unsupported] for a degree intent rather than guessing a range — a silent mid-range
     * default would aim a light somewhere nobody asked for. A centre-relative value's fraction of a
     * step lands on the head's fine channels where it has them ([Resolution.fine]); a degree intent
     * writes coarse only, as it always did.
     */
    private fun resolvePosition(
        fixture: GroupableFixture,
        attribute: String,
        intent: PaletteIntent.Position,
    ): Resolution {
        if (fixture !is WithPosition) {
            return Resolution(null, attribute, Note.Unsupported("fixed head — no pan or tilt"))
        }
        val panSlider = fixture.pan as? DmxSlider
        val tiltSlider = fixture.tilt as? DmxSlider
        if (panSlider == null || tiltSlider == null) {
            return Resolution(null, attribute, Note.Unsupported("position is not DMX-backed"))
        }
        val (panDmx, tiltDmx) = when (intent.unit) {
            PositionUnit.CENTRE -> centreToDmx(intent.pan, panSlider) to centreToDmx(intent.tilt, tiltSlider)
            PositionUnit.DEGREES -> {
                // The degree range lives on the `@FixtureAttribute` annotation, which only the
                // fixture-level catalogue carries — elements keep name and category alone. A
                // template has no element rows, so this is the whole story rather than a gap.
                val catalogue = (fixture as? Fixture)?.fixtureAttributes
                    ?: return Resolution(null, attribute, Note.Unsupported("no attribute catalogue"))
                val pan = catalogue.firstOrNull { it.category == AttributeCategory.PAN }
                val tilt = catalogue.firstOrNull { it.category == AttributeCategory.TILT }
                if (pan == null || tilt == null) {
                    return Resolution(null, attribute, Note.Unsupported("position is not DMX-backed"))
                }
                val panDegrees = degreesToDmx(intent.pan, pan.degMin, pan.degMax, pan.inverted, panSlider)
                    ?: return Resolution(null, attribute, Note.Unsupported("pan has no degree range annotated"))
                val tiltDegrees = degreesToDmx(intent.tilt, tilt.degMin, tilt.degMax, tilt.inverted, tiltSlider)
                    ?: return Resolution(null, attribute, Note.Unsupported("tilt has no degree range annotated"))
                panDegrees to tiltDegrees
            }
        }

        val clamps = buildList {
            panDmx.clampedTo?.let { add("pan ${formatAxis(it, intent.unit)}") }
            tiltDmx.clampedTo?.let { add("tilt ${formatAxis(it, intent.unit)}") }
        }
        val fine = if (intent.unit == PositionUnit.CENTRE) centreFine(fixture, panDmx, tiltDmx) else null
        return Resolution(
            CueAssignmentResolver.AttributeValue.Position(panDmx.value, tiltDmx.value),
            // "position" is the synthetic pan/tilt pair every other path already special-cases;
            // resolving it to one of the two axis names would break that.
            "position",
            if (clamps.isEmpty()) Note.Exact else Note.Clamped(clamps.joinToString(" · ")),
            fine,
        )
    }

    /** [exact] is the DMX value before rounding, in coarse steps, for [centreFine]. */
    private data class AxisValue(val value: UByte, val clampedTo: Double?, val exact: Double = value.toDouble())

    /**
     * The 16-bit split of a centre-relative position on [fixture]'s fine channels, or null on a head
     * with none. An axis with no fine channel keeps its rounded coarse byte.
     */
    private fun centreFine(fixture: GroupableFixture, pan: AxisValue, tilt: AxisValue): Fine? {
        val sliders = PositionFine.of(fixture)
        if (sliders.pan == null && sliders.tilt == null) return null
        val fines = ArrayList<Pair<String, CueAssignmentResolver.AttributeValue.Slider>>(2)
        fun axis(value: AxisValue, coarse: Slider?, attribute: Fixture.Attribute?, fine: Slider?): UByte {
            if (fine == null || attribute == null) return value.value
            val coarseSlider = coarse as? DmxSlider
            val min = coarseSlider?.min?.toInt() ?: 0
            val max = coarseSlider?.max?.toInt() ?: 255
            val sixteen = (value.exact * 256).roundToInt().coerceIn(min * 256, max * 256 + 255)
            val fineSlider = fine as? DmxSlider
            val fineByte = (sixteen % 256).coerceIn(fineSlider?.min?.toInt() ?: 0, fineSlider?.max?.toInt() ?: 255)
            fines += attribute.name to CueAssignmentResolver.AttributeValue.Slider(fineByte.toUByte())
            return (sixteen / 256).toUByte()
        }
        val positioned = fixture as WithPosition
        val panByte = axis(pan, positioned.pan, sliders.panAttribute, sliders.pan)
        val tiltByte = axis(tilt, positioned.tilt, sliders.tiltAttribute, sliders.tilt)
        return Fine(CueAssignmentResolver.AttributeValue.Position(panByte, tiltByte), fines)
    }

    /**
     * The inverse of a centre-relative resolution: a head's pan/tilt as the `pos:` intent that lands
     * back on exactly those bytes — what Record into a palette and aim's `saveAsPalette` store (every
     * new position write is centre-relative, P3). An axis given its fine byte ([panFine], [tiltFine])
     * keeps it as a fraction of a step, to three places (D8); one without is whole steps. Null on a
     * head whose pan or tilt is not a DMX slider, where a centre has nothing to be relative to.
     */
    fun centreIntentOf(
        fixture: GroupableFixture,
        value: CueAssignmentResolver.AttributeValue.Position,
        panFine: UByte? = null,
        tiltFine: UByte? = null,
    ): PaletteIntent.Position? {
        if (fixture !is WithPosition) return null
        val panSlider = fixture.pan as? DmxSlider ?: return null
        val tiltSlider = fixture.tilt as? DmxSlider ?: return null
        return PaletteIntent.Position(
            dmxToCentre(value.pan.toInt(), panFine, panSlider),
            dmxToCentre(value.tilt.toInt(), tiltFine, tiltSlider),
            PositionUnit.CENTRE,
        )
    }

    /** [centreToDmx]'s inverse on one axis: exactly `dmx - 128` (plus `fine / 256`) on a 0–255 slider. */
    private fun dmxToCentre(dmx: Int, fine: UByte?, slider: DmxSlider): Double {
        val min = slider.min.toInt()
        val max = slider.max.toInt()
        if (max <= min) return 0.0
        val span = (POSITION_CENTRE_MAX - POSITION_CENTRE_MIN).toDouble()
        if (fine == null) {
            val fraction = ((dmx - min).toDouble() / (max - min)).coerceIn(0.0, 1.0)
            return centreStep(POSITION_CENTRE_MIN + fraction * span).toDouble()
        }
        val exact = dmx + fine.toInt() / 256.0
        val fraction = ((exact - min) / (max - min)).coerceAtLeast(0.0)
        return centreExact(POSITION_CENTRE_MIN + fraction * span)
    }

    /**
     * A centre-relative value to this axis's coarse byte: `-128` is the slider's min, `127` its
     * max, and 0 its centre — on a 0–255 slider exactly `128 + value`, one unit a DMX step. Every
     * pan and tilt in this rig is 0–255; a narrower slider takes the same fraction of its own range,
     * which is what makes a generic palette the same fraction of travel on every head (D3). A whole
     * step lands on its rounded byte with fine 0 on every head, as before fine existed (P3).
     */
    private fun centreToDmx(value: Double, slider: DmxSlider): AxisValue {
        val whole = value == floor(value)
        val clamped = value.coerceIn(POSITION_CENTRE_MIN.toDouble(), if (whole) POSITION_CENTRE_MAX.toDouble() else POSITION_CENTRE_TOP)
        val min = slider.min.toInt()
        val max = slider.max.toInt()
        val fraction = (clamped - POSITION_CENTRE_MIN) / (POSITION_CENTRE_MAX - POSITION_CENTRE_MIN)
        val exact = min + fraction * (max - min)
        val dmx = exact.roundToInt().coerceIn(min, max)
        return AxisValue(dmx.toUByte(), clamped.takeIf { abs(it - value) > 0.05 }, if (whole) dmx.toDouble() else exact)
    }

    private fun degreesToDmx(
        degrees: Double,
        degMin: Double?,
        degMax: Double?,
        inverted: Boolean,
        slider: DmxSlider,
    ): AxisValue? {
        if (degMin == null || degMax == null || degMin == degMax) return null
        val low = minOf(degMin, degMax)
        val high = maxOf(degMin, degMax)
        val clamped = degrees.coerceIn(low, high)
        val fraction = (clamped - degMin) / (degMax - degMin)
        val effective = if (inverted) 1.0 - fraction else fraction
        val min = slider.min.toInt()
        val max = slider.max.toInt()
        val dmx = (min + effective * (max - min)).roundToInt().coerceIn(min, max)
        return AxisValue(dmx.toUByte(), clamped.takeIf { abs(it - degrees) > 0.05 })
    }

    // ─── Percent ────────────────────────────────────────────────────────────

    /**
     * A proportion of this head's own range for the named property.
     *
     * A dimmerless head reports [Note.Unsupported]. `BeamColour.dc.html` promises "a head with no
     * dimmer takes it as a virtual dimmer over its colour emitters — the existing virtual-dimmer
     * path", and **there is no such path** on this backend: the only virtual dimmer is a *group*
     * gesture the client fans out to members (see `plugins/ProgrammerSocket`). Saying so is better
     * than inventing one inside a resolver; it is recorded as a follow-up.
     */
    private fun resolvePercent(
        fixture: GroupableFixture,
        attribute: String,
        intent: PaletteIntent.Percent,
    ): Resolution {
        val resolved = AttributeChannelWriter.resolveAttribute(fixture, canonicalAttributeName(attribute))
            ?: return Resolution(null, attribute, Note.Unsupported("no $attribute"))
        val fraction = (intent.value / 100.0).coerceIn(0.0, 1.0)
        return when (val raw = resolved.value) {
            is DmxSlider -> {
                val min = raw.min.toInt()
                val max = raw.max.toInt()
                val dmx = (min + fraction * (max - min)).roundToInt().coerceIn(min, max)
                Resolution(
                    CueAssignmentResolver.AttributeValue.Slider(dmx.toUByte()),
                    attribute,
                    Note.Exact,
                )
            }
            // A continuous intent on a wheel-backed property: pick the slot nearest the requested
            // proportion of the wheel's own level span. Reported as a snap, because it is one.
            is DmxFixtureSetting<*> -> {
                val slots = raw.sortedValues
                if (slots.isEmpty()) {
                    return Resolution(null, attribute, Note.Unsupported("$attribute has no settings"))
                }
                val stepped = steppedZoomSlot(slots, fraction)
                val wanted = fraction * 255.0
                val slot = stepped ?: slots.minBy { abs(it.level.toInt() - wanted) }
                Resolution(
                    CueAssignmentResolver.AttributeValue.Setting(slot.level),
                    attribute,
                    Note.Snapped(slot.name, 0.0),
                )
            }
            else -> {
                logger.debug(
                    "template percent targeted '{}' with no single backing channel on '{}'",
                    attribute, fixture.targetKey,
                )
                Resolution(null, attribute, Note.Unsupported("$attribute is not a single channel"))
            }
        }
    }

    /**
     * A percent on a **stepped zoom** (fixture-optics plan D2): the slot whose angle is nearest the
     * requested proportion of the way from DMX min's angle to the angle farthest from it — the way a
     * slider zoom's percent runs from its DMX-min angle to its DMX-max one. Level order breaks a tie,
     * so the Robe's 50% is ZOOM_18, not its focus-corrected twin far up the channel. Null for a
     * setting whose options carry no angle.
     */
    private fun steppedZoomSlot(slots: List<DmxFixtureSettingValue>, fraction: Double): DmxFixtureSettingValue? {
        val angled = slots.filterIsInstance<DmxFixtureZoomSettingValue>()
        if (angled.isEmpty()) return null
        val from = angled.first().zoomDeg
        val to = angled.maxBy { abs(it.zoomDeg - from) }.zoomDeg
        val wanted = from + fraction * (to - from)
        return angled.minBy { abs(it.zoomDeg - wanted) }
    }

    // ─── Level ──────────────────────────────────────────────────────────────

    /**
     * A DMX byte straight at one of the head's bundled colour emitters.
     *
     * The `Unsupported` answer **is** the capability check for the whole feature: nothing probes a
     * head for a white emitter anywhere else, and [unmetColourRequirement] is only a fold over this.
     * So the reason string is operator-facing — "no uv" is what the resolves-to panel prints and
     * what an apply skip carries.
     *
     * Still clamped into the slider's own `min..max` rather than written raw. No bundled emitter in
     * this rig declares a narrower range, so the clamp is a no-op today; it is here because an
     * annotation *may* declare one, and a byte silently landing outside a declared range is the kind
     * of thing nobody finds until a head behaves oddly on one cue.
     */
    private fun resolveLevel(
        fixture: GroupableFixture,
        attribute: String,
        intent: PaletteIntent.Level,
    ): Resolution {
        val resolved = AttributeChannelWriter.resolveAttribute(fixture, canonicalAttributeName(attribute))
            ?: return Resolution(null, attribute, Note.Unsupported("no $attribute"))
        val slider = resolved.value as? DmxSlider
            ?: return Resolution(null, attribute, Note.Unsupported("$attribute is not a single channel"))
        val min = slider.min.toInt()
        val max = slider.max.toInt()
        val dmx = intent.value.coerceIn(min, max)
        return Resolution(
            CueAssignmentResolver.AttributeValue.Slider(dmx.toUByte()),
            attribute,
            if (dmx == intent.value) Note.Exact else Note.Clamped(dmx.toString()),
        )
    }

    // ─── Switch ─────────────────────────────────────────────────────────────

    /**
     * A two-state beam role — prism in or out.
     *
     * On a wheel this is "the first slot that engages it" (or the lowest level, for off), which is
     * as far as a type-agnostic template can honestly go: a wheel mixing prisms with different
     * facet counts has no single "on".
     */
    private fun resolveSwitch(
        fixture: GroupableFixture,
        attribute: String,
        intent: PaletteIntent.Switch,
    ): Resolution {
        val resolved = AttributeChannelWriter.resolveAttribute(fixture, canonicalAttributeName(attribute))
            ?: return Resolution(null, attribute, Note.Unsupported("no $attribute"))
        return when (val raw = resolved.value) {
            is DmxSlider -> Resolution(
                CueAssignmentResolver.AttributeValue.Slider(if (intent.on) raw.max else raw.min),
                attribute,
                Note.Exact,
            )
            is DmxFixtureSetting<*> -> {
                val slots = raw.sortedValues
                if (slots.isEmpty()) {
                    return Resolution(null, attribute, Note.Unsupported("$attribute has no settings"))
                }
                val slot = if (intent.on) slots.last() else slots.first()
                Resolution(
                    CueAssignmentResolver.AttributeValue.Setting(slot.level),
                    attribute,
                    Note.Snapped(slot.name, 0.0),
                )
            }
            else -> Resolution(null, attribute, Note.Unsupported("$attribute is not a single channel"))
        }
    }

    // ─── Colour maths ───────────────────────────────────────────────────────

    /**
     * The perceptual mix the spread interpolates colour through (busk-further plan §3.5): the point
     * [t] of the way from [from] to [to] in **CIE Lab**, back in sRGB. Lab rather than RGB so the
     * midpoint of two saturated colours is not a muddy grey, and rather than HSV so the hue does not
     * take the long way round the wheel. `internal` for the spread route alone; the per-head emitter
     * split still happens in [resolve], so what the rig receives is what a template of that hex would
     * have given it.
     */
    internal fun mixLab(from: Color, to: Color, t: Double): Color {
        val f = t.coerceIn(0.0, 1.0)
        val a = toLab(from)
        val b = toLab(to)
        return fromLab(Lab(a.l + (b.l - a.l) * f, a.a + (b.a - a.a) * f, a.b + (b.b - a.b) * f))
    }

    /** `#RRGGBB` / `#RGB` → [Color], or null. Internal for the spread route's endpoint parsing. */
    internal fun parseHexColour(raw: String): Color? = parseHex(raw)

    /** A [Color] as the six-digit hex a [PaletteIntent.Colour] carries. */
    internal fun toHex(colour: Color): String = String.format("#%02X%02X%02X", colour.red, colour.green, colour.blue)

    private fun parseHex(raw: String): Color? {
        val hex = raw.trim().removePrefix("#")
        return when (hex.length) {
            6 -> runCatching { Color(hex.toInt(16)) }.getOrNull()
            3 -> runCatching {
                Color(
                    hex.substring(0, 1).toInt(16) * 17,
                    hex.substring(1, 2).toInt(16) * 17,
                    hex.substring(2, 3).toInt(16) * 17,
                )
            }.getOrNull()
            else -> null
        }
    }

    private data class Lab(val l: Double, val a: Double, val b: Double)

    /** sRGB → CIE Lab (D65), for a perceptual distance rather than a channel-space one. */
    private fun toLab(colour: Color): Lab {
        fun linear(channel: Int): Double {
            val c = channel / 255.0
            return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        val r = linear(colour.red)
        val g = linear(colour.green)
        val b = linear(colour.blue)
        // D65 reference white, and the standard sRGB matrix.
        val x = (r * 0.4124 + g * 0.3576 + b * 0.1805) / 0.95047
        val y = (r * 0.2126 + g * 0.7152 + b * 0.0722)
        val z = (r * 0.0193 + g * 0.1192 + b * 0.9505) / 1.08883
        fun f(t: Double): Double = if (t > 0.008856) cbrt(t) else (7.787 * t) + (16.0 / 116.0)
        val fx = f(x)
        val fy = f(y)
        val fz = f(z)
        return Lab(116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))
    }

    /** CIE Lab (D65) → sRGB, the inverse of [toLab]; each channel clamped into `0..255`. */
    private fun fromLab(lab: Lab): Color {
        val fy = (lab.l + 16.0) / 116.0
        val fx = fy + lab.a / 500.0
        val fz = fy - lab.b / 200.0
        fun inverse(t: Double): Double = if (t > 0.206893) t * t * t else (t - 16.0 / 116.0) / 7.787
        val x = inverse(fx) * 0.95047
        val y = inverse(fy)
        val z = inverse(fz) * 1.08883
        val r = x * 3.2406 + y * -1.5372 + z * -0.4986
        val g = x * -0.9689 + y * 1.8758 + z * 0.0415
        val b = x * 0.0557 + y * -0.2040 + z * 1.0570
        fun gamma(c: Double): Int {
            val clamped = c.coerceIn(0.0, 1.0)
            val srgb = if (clamped <= 0.0031308) 12.92 * clamped else 1.055 * Math.pow(clamped, 1.0 / 2.4) - 0.055
            return (srgb * 255.0).roundToInt().coerceIn(0, 255)
        }
        return Color(gamma(r), gamma(g), gamma(b))
    }

    private fun labDistance(a: Lab, b: Lab): Double =
        sqrt((a.l - b.l) * (a.l - b.l) + (a.a - b.a) * (a.a - b.a) + (a.b - b.b) * (a.b - b.b))

    private fun formatAxis(value: Double, unit: PositionUnit): String = when (unit) {
        PositionUnit.CENTRE -> centreStep(value).let { if (it > 0) "+$it" else "$it" }
        PositionUnit.DEGREES ->
            if (value == Math.floor(value)) "${value.toLong()}°" else String.format("%.1f°", value)
    }
}
