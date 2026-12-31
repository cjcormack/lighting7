package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.resources.get
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.LayerSourceDto
import uk.me.cormack.lighting7.models.LayerValueDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.fx.CueApplyData
import uk.me.cormack.lighting7.fx.buildCueApplyData
import uk.me.cormack.lighting7.fx.buildCombinedCueLayerRows

/**
 * "What does this cue actually assert, and which part of it said so?"
 *
 * The read behind the desk's cue surface. Since session 2a a cue is drawn as the *same* value grid
 * the programmer uses — same cells, same ownership colours, drawn read-only — so it needs the cue's
 * composed values per `(target, property)` plus the layer that won each one. That is precisely what
 * [buildCombinedCueLayerRows] already produces on the way to firing a cue, so this is a DTO mapping
 * over the real cook rather than a second implementation of it.
 *
 * **Distinct from `POST /cues/preview`**, which was not usable here and is worth saying why: preview
 * answers "what DMX would this send", returning channel values merged against what is already live.
 * A grid is keyed by property, not channel, and needs to know that `rgbColour` on SL Wash 1 came
 * from *Warm Wash* — neither of which survives the trip through the patch. The two are different
 * questions about the same cue.
 *
 * Composing this client-side was the alternative and is the thing to keep not doing: it would mean
 * reimplementing layer order, masks, per-layer amount and blend, group expansion and specificity in
 * the browser, and every one of those is a place for the desk and the display to disagree.
 *
 * **Effects are not here.** An effect in the cue band has no static value to report — it is a
 * function of time — so a cue whose look is carried by a chase reads as whatever its values say,
 * which may be nothing. The client lists the cue's effects separately for that reason. Same limit
 * `cuePreview` documents, and the same reason.
 */
@Resource("/{projectId}/cues/{cueId}/cooked")
internal class CueCookedResource(val projectId: String, val cueId: Int)

/** One composed value, in the canonical assignment grammar the client already parses. */
@Serializable
data class CookedRowDto(
    val targetType: String,
    val targetKey: String,
    val attribute: String,
    /** `"0".."255"`, `"#rrggbb;w128"`, or `"pan,tilt"` — `AttributeValue.serialize()`. */
    val value: String,
    /**
     * The layer that won this key, when one did. Null for the cue's **own** rows, which belong to no
     * layer — the same convention `CueAssignmentResolver.Assignment.layerWinner` uses, and the
     * distinction the grid draws as "the cue set this" versus "Warm Wash set this".
     */
    val layerId: Int? = null,
    /** What that layer applies — a Look or a template, named. */
    val layerSource: LayerSourceDto? = null,
    /**
     * The own row's or layer row's **own** target, before group expansion (show-cue-editing plan
     * §3.8): `group` + its name for a row a group held, which every member's composed row then
     * carries, else the fixture or cell the row named. [targetType] says only that the value
     * arrived through a group and [targetKey] is always the head; these two say which row wrote it,
     * so the cue editor can draw a group's own row on the group's row. Null on a row the cook did
     * not attribute (none today).
     */
    val sourceTargetType: String? = null,
    val sourceTargetKey: String? = null,
    /** The palette's uuid, where this row is one of the cue's own `pal:` rows resolved here (palette-references plan D18). */
    val reference: String? = null,
    /** On one of the cue's own rows, the top layer that sets this key too and what the layers give it. */
    val covers: LayerValueDto? = null,
    /**
     * On one of the cue's own rows, the own row directly beneath it: a group's under a head's. The head
     * goes back to this one, and not to [covers], when the row is taken off.
     */
    val coversRow: CoveredRowDto? = null,
)

/** One of the cue's own rows under another, by the target it is stored on, and its value on this head. */
@Serializable
data class CoveredRowDto(
    val targetType: String,
    val targetKey: String,
    val value: String,
)

@Serializable
data class CueCookedResponse(
    val cueId: Int,
    val rows: List<CookedRowDto>,
)

internal fun Route.routeApiRestCueCooked(state: State) {
    get<CueCookedResource> { resource ->
        withCurrentProject(state, resource.projectId) { project ->
            val cooked = cookedCue(state, project, resource.cueId)
            if (cooked == null) call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue not found"))
            else call.respond(cooked)
        }
    }
}

/** What cue [cueId] composes to, or null where the running [project] has no such cue. */
internal fun cookedCue(state: State, project: DaoProject, cueId: Int): CueCookedResponse? {
    val applyData = transaction(state.database) {
        DaoCue.findById(cueId)
            ?.takeIf { it.project.id == project.id }
            // Content only: what the cue composes to, wherever it plays.
            ?.let { buildCueApplyData(it, null) }
    } ?: return null

    // The same builder the GO path runs, so a cue cannot look one way here and compose
    // another way on stage.
    val cooked = buildCombinedCueLayerRows(state, cueId, applyData)
    return CueCookedResponse(
        cueId = cueId,
        rows = cooked.rows.map { row ->
            CookedRowDto(
                targetType = if (row.targetIsGroup) TargetRef.Group.TYPE else TargetRef.Fixture.TYPE,
                targetKey = row.targetKey,
                attribute = row.attribute,
                value = row.value.serialize(),
                layerId = row.layerWinner?.layerId,
                layerSource = row.layerWinner?.source?.toDto(),
                sourceTargetType = row.sourceTarget?.discriminator,
                sourceTargetKey = row.sourceTarget?.key,
                reference = row.reference?.toString(),
                covers = row.covers?.let { LayerValueDto(it.winner.layerId, it.winner.source.toDto(), it.value.serialize()) },
                coversRow = row.coversRow?.let { CoveredRowDto(it.target.discriminator, it.target.key, it.value.serialize()) },
            )
        },
    )
}
