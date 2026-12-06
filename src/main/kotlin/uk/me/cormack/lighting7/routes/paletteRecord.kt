package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.post
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.AttributeChannelWriter
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.PaletteIntent
import uk.me.cormack.lighting7.fx.PaletteAttribute
import uk.me.cormack.lighting7.fx.PaletteResolver
import uk.me.cormack.lighting7.fx.PositionFine
import uk.me.cormack.lighting7.fx.WhitePolicy
import uk.me.cormack.lighting7.fx.genericColourRows
import uk.me.cormack.lighting7.fx.parseFamilies
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPaletteRow
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.PaletteRowDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.state.State
import java.time.Duration
import java.util.UUID
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.models.asDuration

/**
 * **New from selection**: record what the operator has selected as a template.
 *
 * The chip at the end of the programmer's template strip, and the reason the library fills up without
 * anyone visiting it.
 *
 * Server-side rather than composed in the client, and the reasons are the same three that make the
 * apply route server-side: the server holds the true programmer state, it already owns the
 * mask-and-scope vocabulary Record uses, and converting a *literal* back to an **intent** is
 * per-head arithmetic that must agree with [uk.me.cormack.lighting7.fx.PaletteResolver] — a client
 * doing it would be a second opinion about what the rig is showing.
 *
 * ## Generic or per fixture, decided by the data
 *
 * One row per property when every selected head agrees on the value (a *generic* template), one row
 * per head when they do not (a *per fixture* one, which is what a focus position is). Decided here
 * rather than by a toggle in the sheet: the operator already expressed which they meant by putting
 * the heads where they are.
 *
 * A cell of a multi-head fixture (a Shehds zone) is a head here: a per-fixture row names its element
 * key, which the cook and the press resolve as they do a fixture's.
 *
 * ## Converting a literal back to an intent is a heuristic, and it is stated once
 *
 * A recorded colour is per-head channel bytes; a template holds a hex plus a policy. The inverse is
 * not unique — several (rgb, white) pairs mix to the same light — so this picks the reading that
 * round-trips through `EXTRACT`: fold the white/amber back into RGB and mark the policy `extract`
 * when either emitter was driven, `rgbonly` when neither was. It is the reading that reproduces what
 * the operator was looking at on the head they recorded from, which is the property that matters.
 */
@Resource("/{projectId}/palettes/from-programmer")
internal data class PaletteFromProgrammerResource(val projectId: String)

@Serializable
internal data class PaletteFromProgrammerRequest(
    val name: String,
    val notes: String? = null,
    val fadeDurationMs: Long? = null,
    /**
     * [AttributeFamily] names to record — in practice exactly one, since a template holds one
     * family. A wider mask is refused rather than silently narrowed: the caller believed something
     * about what it was recording, and that belief is wrong.
     */
    val mask: List<String>? = null,
    /** The operator's selection. Groups are expanded server-side. */
    val targets: List<CueTargetDto> = emptyList(),
    /** [RecordSource] name. Defaults to TOUCHED — what the operator actually set. */
    val source: String = "TOUCHED",
    /**
     * *Use it on these heads* (palette-references plan D15): once the palette is written, the values
     * it was recorded from become references to it, in place, so nothing moves.
     */
    val asReference: Boolean = false,
)

@Serializable
internal data class PaletteFromProgrammerResponse(
    val palette: PaletteDto,
    /** True when every head agreed and the template came out generic. */
    val isGeneric: Boolean,
    /** Properties that could not be expressed as an intent, with the reason. */
    val skipped: List<PaletteSkipDto> = emptyList(),
    /** How many programmer values `asReference` made references to the new palette. */
    val referenced: Int = 0,
)

internal fun Route.routeApiRestPaletteRecord(state: State) {
    post<PaletteFromProgrammerResource> { resource ->
        handlePaletteFromProgrammer(state, resource.projectId)
    }
    post<PaletteUpdateFromProgrammerResource> { resource ->
        handlePaletteUpdateFromProgrammer(state, resource.projectId, resource.paletteId)
    }
}

private suspend fun RoutingContext.handlePaletteFromProgrammer(state: State, projectId: String) {
    if (refusedRecordInVenue(state)) return
    val request = call.receive<PaletteFromProgrammerRequest>()
    val name = request.name.trim()
    if (name.isEmpty()) {
        return call.respond(HttpStatusCode.BadRequest, ErrorResponse("Palette name must not be blank"))
    }
    val source = parseEnumOrNull<RecordSource>(request.source) ?: return call.respond(
        HttpStatusCode.BadRequest, ErrorResponse("Unknown record source '${request.source}'"),
    )
    val mask = try {
        parseFamilies(request.mask)
    } catch (e: IllegalArgumentException) {
        return call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Bad mask"))
    }
    if (mask == null || mask.size != 1) {
        return call.respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("A palette holds exactly one attribute family, so mask must name exactly one"),
        )
    }
    if (request.targets.isEmpty()) {
        return call.respond(HttpStatusCode.BadRequest, ErrorResponse(NO_SELECTION))
    }

    withCurrentProject(state, projectId, { p ->
        "Cannot record into project '${p.name}' — only the current project can be modified"
    }) { project ->
        val read = when (val outcome = readSelection(state, source, mask.single(), request.targets)) {
            is SelectionRead.Refused -> {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(outcome.message))
                return@withCurrentProject
            }
            is SelectionRead.Ok -> outcome
        }

        val rows = ArrayList<PaletteRowDto>()
        var allGeneric = true
        for ((attribute, byFixture) in read.byAttribute) {
            val distinct = byFixture.values.map { it.serialize() }.distinct()
            if (distinct.size == 1) {
                rows += PaletteRowDto(DEFERRED_TARGET_TYPE, "", attribute, distinct.single(), rows.size)
            } else {
                allGeneric = false
                for ((fixtureKey, intent) in byFixture) {
                    rows += PaletteRowDto("fixture", fixtureKey, attribute, intent.serialize(), rows.size)
                }
            }
        }

        // Through the same write boundary as a hand-authored template. It cannot legitimately fail
        // here — the vocabulary check above is the same one — but going round it would make this the
        // one path that can seed an invalid template.
        // Rows only: *New from selection* records what the heads are doing, which is values by
        // definition — an effect template's twin gesture is *Save as template…* on a running
        // effect, and it posts to the create route rather than here.
        validatePaletteContents(rows, effect = null, registry = state.show.fxRegistry)?.let { problem ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse(problem))
            return@withCurrentProject
        }

        val created = transaction(state.database) {
            val clash = DaoPalette.find {
                (DaoPalettes.project eq project.id) and (DaoPalettes.name eq name)
            }.firstOrNull()
            if (clash != null) return@transaction null
            val template = DaoPalette.new {
                this.project = project
                this.name = name
                this.notes = request.notes?.trim()?.takeIf { it.isNotEmpty() }
                this.fadeDuration = request.fadeDurationMs.asDuration()
            }
            for (row in rows) {
                DaoPaletteRow.new {
                    this.palette = template
                    targetType = row.targetType
                    targetKey = row.targetKey
                    attribute = row.attribute
                    value = row.value
                    sortOrder = row.sortOrder
                }
            }
            template.toDto(state.show.fxRegistry)
        }
        if (created == null) {
            call.respond(
                HttpStatusCode.Conflict,
                ErrorResponse("A palette named '$name' already exists in this project"),
            )
            return@withCurrentProject
        }
        state.show.fixtures.paletteListChanged()
        val referenced = if (request.asReference) referenceRecordedValues(state, UUID.fromString(created.uuid), read.recordedKeys) else 0
        call.respond(PaletteFromProgrammerResponse(created, allGeneric, read.skipped, referenced))
    }
}

private const val NO_SELECTION = "Select the fixtures whose values you want to keep"

/**
 * A selection's programmer values read back as palette intents: property → (head → intent), plus what
 * could not be read and the programmer keys that were.
 */
private sealed interface SelectionRead {
    data class Refused(val message: String) : SelectionRead
    class Ok(
        val byAttribute: LinkedHashMap<String, LinkedHashMap<String, PaletteIntent>>,
        val skipped: List<PaletteSkipDto>,
        /** The programmer keys a row came from, which `asReference` points at the palette. */
        val recordedKeys: Set<Pair<String, String>>,
        /** (head, palette property) whose programmer value is a reference to the palette being updated. */
        val selfReferenced: Set<Pair<String, String>>,
    ) : SelectionRead
}

private fun readSelection(
    state: State,
    source: RecordSource,
    family: AttributeFamily,
    targets: List<CueTargetDto>,
    /** The palette being updated. */
    selfUuid: UUID? = null,
    /** Keep a colour's zero UV even when no head is lit in UV, because the palette already holds UV. */
    keepZeroUv: Boolean = false,
): SelectionRead {
    val scope = expandTargetsToFixtureKeys(state, targets)
    if (scope.isEmpty()) return SelectionRead.Refused("None of the requested targets resolve to a fixture")

    // The same collect step Record uses, so "what the operator set" means one thing on both
    // paths. Group collapsing is deliberately *not* applied: a template names no groups.
    val (entries, collectSkips) = collectProgrammerEntries(state, source, setOf(family), targets = scope)
    if (entries.isEmpty()) {
        return SelectionRead.Refused("Nothing to record — those fixtures hold no ${family.name.lowercase()} values")
    }

    val skipped = ArrayList<PaletteSkipDto>()
    collectSkips.forEach { skip ->
        skipped += PaletteSkipDto(skip.targetKey ?: "", skip.attribute ?: "", skip.reason.name)
    }

    // property → (fixtureKey → intent). Grouped by property first because the generic/per-fixture
    // decision is per property: a selection may agree on colour and differ on position.
    val byAttribute = LinkedHashMap<String, LinkedHashMap<String, PaletteIntent>>()

    // Which heads busked an emitter *as its own property* — a MIDI fader, or the programmer's
    // white slider — rather than only through a colour. Needed before the loop because it
    // changes how that head's colour reads back: the explicit row carries the neutral, so the
    // colour must not also fold it into the hex under an EXTRACT policy (the write boundary
    // refuses that combination, and it would double the emitter besides).
    val emittersRecordedSeparately: Map<String, Set<PaletteAttribute>> = entries
        .mapNotNull { entry ->
            PaletteAttribute.ofOrNull(entry.attribute)
                ?.takeIf { it.isEmitter }
                ?.let { entry.fixtureKey to it }
        }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, attributes) -> attributes.toSet() }

    // A UV component busked through a colour, per head. Held aside rather than written straight
    // into [byAttribute]: an explicit `uv` entry for the same head is the better answer and may
    // arrive after this one, so these are merged in at the end and only where none exists.
    val derivedUv = LinkedHashMap<String, PaletteIntent>()
    val derivedUvSelf = HashSet<String>()

    val recordedKeys = LinkedHashSet<Pair<String, String>>()
    val selfReferenced = HashSet<Pair<String, String>>()

    val fines = positionFineEntries(entries) { fixtureKey, attribute ->
        val head = runCatching { state.show.fixtures.untypedGroupableFixture(fixtureKey) }.getOrNull()
        head != null && PositionFine.isFine(head, attribute)
    }

    for (entry in entries) {
        val vocabulary = PaletteAttribute.ofOrNull(entry.attribute)
        if (vocabulary == null && (entry.fixtureKey to entry.attribute) in fines) continue
        if (vocabulary == null) {
            // A slotted role, or a property no template can hold. Reported rather than dropped:
            // an operator who selected a gobo cell and pressed this needs to know why it is not
            // in the result.
            skipped += PaletteSkipDto(
                entry.fixtureKey, entry.attribute,
                "palettes hold no ${entry.attribute} — it lives in a recorded look",
            )
            continue
        }
        val fixture = runCatching {
            state.show.fixtures.untypedGroupableFixture(entry.fixtureKey)
        }.getOrNull()
        val recordedSeparately = emittersRecordedSeparately[entry.fixtureKey].orEmpty()
        val sliders = fixture?.let { PositionFine.of(it) }
        val intent = intentFor(
            vocabulary,
            entry.value,
            fixture,
            whiteRecordedSeparately = PaletteAttribute.WHITE in recordedSeparately,
            amberRecordedSeparately = PaletteAttribute.AMBER in recordedSeparately,
            panFine = sliders?.panAttribute?.let { fines[entry.fixtureKey to it.name] },
            tiltFine = sliders?.tiltAttribute?.let { fines[entry.fixtureKey to it.name] },
        )
        if (intent == null) {
            skipped += PaletteSkipDto(
                entry.fixtureKey, entry.attribute,
                "could not be expressed as a palette value",
            )
            continue
        }
        byAttribute.getOrPut(vocabulary.attribute) { LinkedHashMap() }[entry.fixtureKey] = intent
        // A value its bundle partner rewrote is the literal on stage, not the palette's.
        val isSelf = selfUuid != null && entry.reference == selfUuid && entry.reconciledFrom == null
        if (isSelf) selfReferenced += entry.fixtureKey to vocabulary.attribute
        recordedKeys += entry.fixtureKey to entry.attribute
        if (vocabulary == PaletteAttribute.POSITION) recordedKeys += fines.keys.filter { it.first == entry.fixtureKey }

        // The colour inverse folds white and amber back into the hex, but **no policy has ever
        // driven UV** — so a UV busked through the colour picker had nowhere to go and was
        // silently lost. It gets a row of its own instead, which is also the one case where
        // recording concretely costs no portability: a `uv` row demands only a UV emitter, and a
        // head with UV busked on it certainly has one.
        if (vocabulary == PaletteAttribute.COLOUR) {
            // **Every head with a colour entry, zeroes included.** Recording only the non-zero
            // ones let the generic/per-fixture collapse below read "the two heads that had UV
            // agree" as "all the recorded heads agree", and emit one deferred row that then
            // turned UV on for the head that never had any. The whole set is added only if some
            // head actually had UV — see the merge below.
            val uv = ((entry.value as? CueAssignmentResolver.AttributeValue.Colour)?.value?.uv ?: 0u).toInt()
            derivedUv[entry.fixtureKey] = PaletteIntent.Level(uv)
            if (isSelf) derivedUvSelf += entry.fixtureKey
        }
    }

    // Only worth a row at all if some head was actually lit in UV. Every head at zero means the
    // operator never touched UV, and a template demanding a UV emitter to assert nothing would
    // narrow where it can be applied for no gain.
    if (keepZeroUv || derivedUv.values.any { (it as? PaletteIntent.Level)?.value?.let { v -> v > 0 } == true }) {
        if (derivedUv.isNotEmpty()) {
            val explicit = byAttribute.getOrPut(PaletteAttribute.UV.attribute) { LinkedHashMap() }
            derivedUv.forEach { (fixtureKey, intent) ->
                if (explicit.putIfAbsent(fixtureKey, intent) == null && fixtureKey in derivedUvSelf) {
                    selfReferenced += fixtureKey to PaletteAttribute.UV.attribute
                }
            }
        }
    }

    if (byAttribute.isEmpty()) return SelectionRead.Refused("None of those values can be held by a palette")
    return SelectionRead.Ok(byAttribute, skipped, recordedKeys, selfReferenced)
}

// ─── Update from selection ──────────────────────────────────────────────

/**
 * **Record into an existing palette**: the selection's programmer values written into a value palette,
 * the way a position is fixed — nudge the heads, then record over it.
 *
 * Merged, never replaced: the palette keeps every row the selection does not speak for. See
 * [mergeIntoPaletteRows] for which row each recorded head lands in.
 */
@Resource("/{projectId}/palettes/{paletteId}/from-programmer")
internal data class PaletteUpdateFromProgrammerResource(val projectId: String, val paletteId: Int)

@Serializable
internal data class PaletteUpdateFromProgrammerRequest(
    /** The operator's selection. Groups are expanded server-side. */
    val targets: List<CueTargetDto> = emptyList(),
    /** [RecordSource] name. Defaults to TOUCHED — what the operator actually set. */
    val source: String = "TOUCHED",
    /** As [PaletteFromProgrammerRequest.asReference]: the recorded values become references to the palette. */
    val asReference: Boolean = false,
)

@Serializable
internal data class PaletteUpdateFromProgrammerResponse(
    val palette: PaletteDto,
    /** False when the palette already said what the selection holds, and nothing was written. */
    val changed: Boolean,
    /** Heads whose values were recorded, leaving out those whose every value already references the palette. */
    val heads: Int,
    val skipped: List<PaletteSkipDto> = emptyList(),
    /** How many programmer values `asReference` made references to the palette. */
    val referenced: Int = 0,
)

internal sealed interface PaletteUpdateFromProgrammerResult {
    data object NotFound : PaletteUpdateFromProgrammerResult
    data class Invalid(val message: String) : PaletteUpdateFromProgrammerResult
    data class Ok(val response: PaletteUpdateFromProgrammerResponse) : PaletteUpdateFromProgrammerResult
}

private suspend fun RoutingContext.handlePaletteUpdateFromProgrammer(state: State, projectId: String, paletteId: Int) {
    if (refusedRecordInVenue(state)) return
    val request = call.receive<PaletteUpdateFromProgrammerRequest>()
    withCurrentProject(state, projectId, { p ->
        "Cannot record into project '${p.name}' — only the current project can be modified"
    }) { project ->
        when (val result = performPaletteUpdateFromProgrammer(state, project, paletteId, request)) {
            is PaletteUpdateFromProgrammerResult.NotFound ->
                call.respond(HttpStatusCode.NotFound, ErrorResponse(PALETTE_NOT_FOUND))
            is PaletteUpdateFromProgrammerResult.Invalid ->
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(result.message))
            is PaletteUpdateFromProgrammerResult.Ok -> call.respond(result.response)
        }
    }
}

/**
 * The route's body, shared with the AI surface's `update_from_programmer` `paletteId`. [project] must
 * be the current project, since the selection is read from its programmer.
 */
internal fun performPaletteUpdateFromProgrammer(
    state: State,
    project: DaoProject,
    paletteId: Int,
    request: PaletteUpdateFromProgrammerRequest,
): PaletteUpdateFromProgrammerResult {
    val source = parseEnumOrNull<RecordSource>(request.source)
        ?: return PaletteUpdateFromProgrammerResult.Invalid("Unknown record source '${request.source}'")
    if (request.targets.isEmpty()) return PaletteUpdateFromProgrammerResult.Invalid(NO_SELECTION)

    class Stored(val name: String, val uuid: UUID, val family: AttributeFamily, val holdsUv: Boolean)
    val stored = transaction(state.database) {
        val template = DaoPalette.findById(paletteId)?.takeIf { it.project.id == project.id }
            ?: return@transaction PaletteUpdateFromProgrammerResult.NotFound
        if (template.effect != null) {
            return@transaction PaletteUpdateFromProgrammerResult.Invalid(
                "'${template.name}' holds an FX, not values — retune it in the FX editor instead",
            )
        }
        val family = template.familyOf()
            ?: return@transaction PaletteUpdateFromProgrammerResult.Invalid("'${template.name}' holds nothing to update")
        Stored(template.name, template.uuid, family, template.rows.any { it.attribute == PaletteAttribute.UV.attribute })
    }
    if (stored !is Stored) return stored as PaletteUpdateFromProgrammerResult

    val read = when (val outcome = readSelection(state, source, stored.family, request.targets, stored.uuid, keepZeroUv = stored.holdsUv)) {
        is SelectionRead.Refused -> return PaletteUpdateFromProgrammerResult.Invalid(outcome.message)
        is SelectionRead.Ok -> outcome
    }

    val written = transaction(state.database) {
        val template = DaoPalette.findById(paletteId)?.takeIf { it.project.id == project.id }
            ?: return@transaction PaletteUpdateFromProgrammerResult.NotFound
        val existing = template.rows.sortedBy { it.sortOrder }.map {
            PaletteRowDto(it.targetType, it.targetKey, it.attribute, it.value, it.sortOrder)
        }
        val merged = mergeIntoPaletteRows(existing, read.byAttribute, read.selfReferenced)
        val changed = merged.map { it.contentKey() } != existing.map { it.contentKey() }
        if (changed) {
            validatePaletteContents(merged, null, state.show.fxRegistry, template.uuid, state.show.paletteRegistry)
                ?.let { return@transaction PaletteUpdateFromProgrammerResult.Invalid(it) }
            losesFxColour(template.name, template.uuid, existing, merged)
                ?.let { return@transaction PaletteUpdateFromProgrammerResult.Invalid(it) }
            template.rows.forEach { it.delete() }
            createPaletteRows(template, merged)
        }
        PaletteUpdateFromProgrammerResult.Ok(
            PaletteUpdateFromProgrammerResponse(
                palette = template.toDto(state.show.fxRegistry, paletteUsage(template.id.value)),
                changed = changed,
                heads = read.byAttribute
                    .flatMap { (attribute, byHead) -> byHead.keys.filter { (it to attribute) !in read.selfReferenced } }
                    .toSet().size,
                // Heads outside the selection and values outside the palette's family were never asked for.
                skipped = read.skipped.filter { it.reason !in NOT_ASKED_FOR },
            ),
        )
    }
    if (written !is PaletteUpdateFromProgrammerResult.Ok) return written

    // As the palette PUT does for a contents edit: every cue, Look and programmer reference to it moves.
    if (written.response.changed) republishForPaletteEdit(state, stored.uuid)
    val referenced = if (request.asReference) referenceRecordedValues(state, stored.uuid, read.recordedKeys) else 0
    return PaletteUpdateFromProgrammerResult.Ok(written.response.copy(referenced = referenced))
}

private fun PaletteRowDto.contentKey() = listOf(targetType, targetKey, attribute, value)

private val NOT_ASKED_FOR = setOf(RecordSkipReason.OUT_OF_SCOPE.name, RecordSkipReason.MASKED_OUT.name)

/**
 * The refusal when [merged] would stop [name] being the one colour an FX parameter takes, or null: a
 * `pal:` colour reference needs every colour row generic, and resolves to white otherwise.
 *
 * Must be called inside a transaction.
 */
private fun losesFxColour(name: String, uuid: UUID, existing: List<PaletteRowDto>, merged: List<PaletteRowDto>): String? {
    fun isGenericColour(rows: List<PaletteRowDto>) =
        genericColourRows(rows, { it.attribute }, { it.targetType == DEFERRED_TARGET_TYPE }) != null
    if (!isGenericColour(existing) || isGenericColour(merged)) return null
    val users = paletteFxReferenceCount(uuid).takeIf { it > 0 } ?: return null
    val parameters = if (users == 1) "1 FX parameter" else "$users FX parameters"
    return "Those heads hold different colours, and '$name' is one colour to $parameters — " +
        "record heads that agree, or give these heads a palette of their own"
}

/**
 * The palette's rows with a selection's intents recorded into them, per property:
 *
 * - **A generic property stays generic** when the recorded heads agree: its one row takes the new
 *   value, so fixing *Centre* on one head fixes it for every head it is applied to. A property the
 *   palette does not hold yet is added this way when the palette names no fixture at all.
 * - **Otherwise each recorded head gets its own row**, replacing the one it had: the rest of a focus
 *   palette's heads keep theirs, and a generic row stays as what every other head takes.
 *
 * A head whose value is already a reference to this palette ([selfReferenced]) says only what the
 * palette says: it writes no row of its own, and counts towards whether the heads agree as the
 * palette's generic value, or not at all when there is none. A property only such heads hold is left
 * alone. A head recorded at the generic value is not pinned with a row of its own either.
 */
internal fun mergeIntoPaletteRows(
    existing: List<PaletteRowDto>,
    byAttribute: Map<String, Map<String, PaletteIntent>>,
    selfReferenced: Set<Pair<String, String>> = emptySet(),
): List<PaletteRowDto> {
    val rows = existing.toMutableList()
    val namesAFixture = existing.any { it.targetType != DEFERRED_TARGET_TYPE }
    for ((attribute, byHead) in byAttribute) {
        val recorded = byHead.filterKeys { (it to attribute) !in selfReferenced }
        if (recorded.isEmpty()) continue
        val generic = rows.indexOfFirst { it.targetType == DEFERRED_TARGET_TYPE && it.attribute == attribute }
        val genericValue = rows.getOrNull(generic)?.value
        val bound = rows.any { it.targetType != DEFERRED_TARGET_TYPE && it.attribute == attribute }
        val values = recorded.values.map { it.serialize() }
        val distinct = (if (recorded.size < byHead.size && genericValue != null) values + genericValue else values).distinct()
        val staysGeneric = distinct.size == 1 && !bound && (generic >= 0 || !namesAFixture)
        if (staysGeneric) {
            val row = PaletteRowDto(DEFERRED_TARGET_TYPE, "", attribute, distinct.single(), 0)
            if (generic >= 0) rows[generic] = row else rows += row
            continue
        }
        for ((head, intent) in recorded) {
            val value = intent.serialize()
            val at = rows.indexOfFirst { it.targetType == TargetRef.Fixture.TYPE && it.targetKey == head && it.attribute == attribute }
            if (at < 0 && value == genericValue) continue
            val row = PaletteRowDto(TargetRef.Fixture.TYPE, head, attribute, value, 0)
            if (at >= 0) rows[at] = row else rows += row
        }
    }
    return rows.mapIndexed { i, row -> row.copy(sortOrder = i) }
}

/**
 * A head's fine pan and tilt bytes, which its position row keeps as a fraction of a step (D8): each
 * fine slider entry on a head that also records a position, keyed by (fixture, property). Collected
 * before the position is read, since the entries come in no particular order.
 */
internal fun positionFineEntries(
    entries: List<RecordEntry>,
    isFine: (fixtureKey: String, attribute: String) -> Boolean,
): Map<Pair<String, String>, UByte> {
    val headsWithPosition = entries.filter { it.attribute == PaletteAttribute.POSITION.attribute }.mapTo(HashSet()) { it.fixtureKey }
    return entries.mapNotNull { entry ->
        val fine = (entry.value as? CueAssignmentResolver.AttributeValue.Slider)?.value
        if (fine == null || entry.fixtureKey !in headsWithPosition || PaletteAttribute.ofOrNull(entry.attribute) != null) return@mapNotNull null
        if (!isFine(entry.fixtureKey, entry.attribute)) return@mapNotNull null
        (entry.fixtureKey to entry.attribute) to fine
    }.toMap()
}

/**
 * Each programmer key in [recorded] (fixture, canonical attribute) made a reference to the palette
 * just recorded from it (D15): the store's own key, which a colour may hold under another spelling.
 */
private fun referenceRecordedValues(state: State, paletteUuid: UUID, recorded: Set<Pair<String, String>>): Int {
    val keys = state.show.programmerStore.entries()
        .filter { (it.fixtureKey to canonicalAttributeName(it.attribute)) in recorded }
        .map { CueAssignmentResolver.Key.fixture(it.fixtureKey, it.attribute) }
    return state.show.fxEngine.programmer.referenceInPlace(keys, paletteUuid)
}

/**
 * A recorded literal, read back as the intent that would reproduce it.
 *
 * [fixture] is needed for everything except colour, because a percentage is only meaningful against
 * the head's own range and a centre-relative position only against its own travel — which is the
 * same asymmetry `PaletteResolver` has in the other direction. Null when the head has gone from the patch since the
 * value was set.
 */
private fun intentFor(
    attribute: PaletteAttribute,
    value: CueAssignmentResolver.AttributeValue,
    fixture: GroupableFixture?,
    /**
     * True when this head has an explicit `white` entry in the same record, which takes that emitter
     * over from the policy — see the [PaletteAttribute.COLOUR] arm.
     */
    whiteRecordedSeparately: Boolean = false,
    /** As [whiteRecordedSeparately], for amber. Tracked apart because `extra` folds only one byte. */
    amberRecordedSeparately: Boolean = false,
    /** The head's fine pan byte in the same record, which a position keeps as a fraction of a step. */
    panFine: UByte? = null,
    /** As [panFine], for tilt. */
    tiltFine: UByte? = null,
): PaletteIntent? = when (attribute) {
    PaletteAttribute.COLOUR -> {
        val colour = (value as? CueAssignmentResolver.AttributeValue.Colour)?.value ?: return null
        // Fold the extra emitters back into RGB, and let the policy say they were driven. See the
        // file's class doc: the inverse is not unique, and this is the reading that round-trips.
        //
        // **Kept as the default deliberately, now that an explicit emitter row exists.** Recording
        // concrete white and amber bytes would be more faithful to this one rig and less use as a
        // template: the whole-template rule means such a template could then only ever be applied to
        // heads with both emitters, where the extract reading travels to an RGB-only PAR intact.
        // The exception is a head whose white or amber was busked *as its own property* — then the
        // explicit row already carries it, and folding it in again would double it and trip the
        // policy conflict at the write boundary.
        //
        // **Per emitter, not one flag for both.** `extra` is a single byte standing for whichever of
        // the two was driven, so zeroing it because *amber* had its own fader would also throw away
        // a white that only ever existed inside the colour — the operator would watch that component
        // vanish from a template recorded off a rig they could see it on.
        val extra = maxOf(
            if (whiteRecordedSeparately) 0 else colour.white.toInt(),
            if (amberRecordedSeparately) 0 else colour.amber.toInt(),
        )
        val hex = String.format(
            "#%02X%02X%02X",
            (colour.color.red + extra).coerceAtMost(255),
            (colour.color.green + extra).coerceAtMost(255),
            (colour.color.blue + extra).coerceAtMost(255),
        )
        PaletteIntent.Colour(hex, if (extra > 0) WhitePolicy.EXTRACT else WhitePolicy.RGB_ONLY)
    }

    // A byte straight back out — no range scaling, unlike the percent family below. The emitter's
    // slider is what the value came off and what it will be written to, and `PaletteResolver`
    // clamps it into that slider's own range on the way out.
    PaletteAttribute.WHITE, PaletteAttribute.AMBER, PaletteAttribute.UV -> {
        val level = when (value) {
            is CueAssignmentResolver.AttributeValue.Slider -> value.value.toInt()
            is CueAssignmentResolver.AttributeValue.Setting -> value.channelValue.toInt()
            else -> return null
        }
        PaletteIntent.Level(level)
    }

    // Centre-relative, the unit every new position write takes (venue-visit plan P3): the exact
    // inverse of the resolver's own centre arm, so a recorded palette lands back on these bytes —
    // and, unlike the degrees it replaced, on a head whose travel carries no degree annotation.
    PaletteAttribute.POSITION -> {
        val position = (value as? CueAssignmentResolver.AttributeValue.Position) ?: return null
        PaletteResolver.centreIntentOf(fixture ?: return null, position, panFine, tiltFine) ?: return null
    }

    PaletteAttribute.PRISM -> {
        val level = when (value) {
            is CueAssignmentResolver.AttributeValue.Setting -> value.channelValue.toInt()
            is CueAssignmentResolver.AttributeValue.Slider -> value.value.toInt()
            else -> return null
        }
        PaletteIntent.Switch(level > 0)
    }

    PaletteAttribute.DIMMER, PaletteAttribute.STROBE, PaletteAttribute.ZOOM,
    PaletteAttribute.FOCUS, PaletteAttribute.IRIS, PaletteAttribute.FROST -> {
        val level = when (value) {
            is CueAssignmentResolver.AttributeValue.Slider -> value.value.toInt()
            is CueAssignmentResolver.AttributeValue.Setting -> value.channelValue.toInt()
            else -> return null
        }
        val resolved = fixture?.let {
            AttributeChannelWriter.resolveAttribute(it, attribute.attribute)?.value
        }
        val slider = resolved as? uk.me.cormack.lighting7.fixture.dmx.DmxSlider
        val min = slider?.min?.toInt() ?: 0
        val max = slider?.max?.toInt() ?: 255
        val span = (max - min).takeIf { it > 0 } ?: return null
        PaletteIntent.Percent((((level - min).toDouble() / span) * 100.0).coerceIn(0.0, 100.0))
    }
}
