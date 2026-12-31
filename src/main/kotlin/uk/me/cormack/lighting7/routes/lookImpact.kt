package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.post
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fx.CueApplyData
import uk.me.cormack.lighting7.fx.CueComposer
import uk.me.cormack.lighting7.fx.ExpandedLook
import uk.me.cormack.lighting7.fx.LookSnapshot
import uk.me.cormack.lighting7.fx.StoredFx
import uk.me.cormack.lighting7.fx.buildCombinedCueLayerCook
import uk.me.cormack.lighting7.fx.buildCueApplyDataForCues
import uk.me.cormack.lighting7.fx.readSnapshot
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.ElementStates
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.cueSceneryByCue
import uk.me.cormack.lighting7.models.decodeSceneryState
import uk.me.cormack.lighting7.models.entrySlotsOf
import uk.me.cormack.lighting7.models.lookSceneryOf
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.state.lookSceneryOf
import java.util.UUID

/**
 * What a write to a Look does to the cues layering it: which change and which keep their own.
 *
 * Every referencing cue is cooked twice, with the Look as it stands and as the write leaves it, by
 * the builder a GO runs, so the answer cannot disagree with the stage. A timed layer counts as fired.
 */

/** One cue a Look write reaches. */
@Serializable
internal data class LookImpactCueDto(
    val cueId: Int,
    val cueName: String,
    /** Its first entry's number in show order; null for a loose or unnumbered cue. */
    val cueNumber: String? = null,
    /** On stage now, so it changes as the Look is written. */
    val running: Boolean = false,
    /** How many of its values this counts: 0 for a cue only an FX or a scenery change reaches. */
    val values: Int = 0,
    /** On a kept cue: its own values hide the change. */
    val keptByOwn: Boolean = false,
    /** On a kept cue: the higher layers that hide the change, by name. */
    val keptByLayers: List<String> = emptyList(),
)

/** What a write to one Look does. A cue that changes in part and keeps the rest is in both lists. */
@Serializable
internal data class LookImpactDto(
    val lookId: Int,
    val lookName: String,
    val changed: List<LookImpactCueDto> = emptyList(),
    val kept: List<LookImpactCueDto> = emptyList(),
)

/** A Look as a write leaves it. */
internal class LookContents(val expanded: ExpandedLook, val scenery: Map<UUID, ElementStates>)

/**
 * The cues layering [lookUuid], less [exceptCueId], as they compose before a write. Build it before
 * the write and outside a transaction; [against] then compares.
 */
internal class LookImpactProbe(private val state: State, private val lookUuid: UUID, exceptCueId: Int? = null) {
    private class Cue(
        val id: Int,
        val name: String,
        val number: String?,
        val data: CueApplyData,
        val scenery: Set<UUID>,
        val before: CueComposer.FullCook,
    )

    private val registry = state.show.lookRegistry
    private val before: LookContents? = currentContents(state, lookUuid)
    private val cues: List<Cue> = run {
        val ids = cuesReferencingLook(state, lookUuid, restrictTo = null) - setOfNotNull(exceptCueId)
        if (ids.isEmpty()) return@run emptyList()
        class Stored(val name: String, val number: String?, val data: CueApplyData, val scenery: Set<UUID>)
        val stored = transaction(state.database) {
            val slots = entrySlotsOf(ids)
            val data = buildCueApplyDataForCues(ids)
            val daos = ids.mapNotNull { DaoCue.findById(it) }
            val scenery = cueSceneryByCue(daos.map { it.id })
            daos.filter { it.id.value in data }.associate { cue ->
                val id = cue.id.value
                id to Stored(
                    cue.name,
                    slots[id]?.firstNotNullOfOrNull { it.entry.cueNumber?.takeIf(String::isNotBlank) },
                    data.getValue(id),
                    scenery[id].orEmpty().mapTo(HashSet()) { it.element.uuid },
                )
            }
        }
        val listed = stored.keys.sorted()
        listed.map { id ->
            val cue = stored.getValue(id)
            Cue(id, cue.name, cue.number, cue.data, cue.scenery, cook(id, cue.data, registry::snapshot))
        }
    }

    private fun cook(cueId: Int, data: CueApplyData, resolveLook: (UUID) -> LookSnapshot?): CueComposer.FullCook =
        buildCombinedCueLayerCook(
            state, cueId, data,
            firedTimedLayerIds = data.layers.filter { it.isTimed }.mapTo(HashSet()) { it.layerId },
            resolveLook = resolveLook,
        )

    /** What moving the Look to [after] does to each cue. */
    fun against(after: LookContents): LookImpactDto {
        val stored = after.expanded.snapshot
        val changedKeys = changedKeys(before?.expanded, after.expanded)
        val sceneryBefore = before?.scenery.orEmpty()
        val movedScenery = (sceneryBefore.keys + after.scenery.keys).filterTo(HashSet()) { sceneryBefore[it] != after.scenery[it] }
        val changed = ArrayList<LookImpactCueDto>()
        val kept = ArrayList<LookImpactCueDto>()
        for (cue in cues) {
            val now = cook(cue.id, cue.data) { if (it == lookUuid) stored else registry.snapshot(it) }
            val rowsBefore = cue.before.values.rows.associateBy { it.targetKey to it.attribute }
            val rowsNow = now.values.rows.associateBy { it.targetKey to it.attribute }
            val moved = (rowsBefore.keys + rowsNow.keys).filterTo(HashSet()) { rowsBefore[it]?.value != rowsNow[it]?.value }
            val contributing = CueComposer.contributingLayers(cue.data.layers, cue.data.layers.mapTo(HashSet()) { it.layerId })
            val ranks = contributing.withIndex().filter { it.value.source.uuid == lookUuid }.map { it.index }
            val top = ranks.maxOrNull()

            var own = 0
            val byLayer = LinkedHashSet<String>()
            var underLayer = 0
            if (top != null) {
                for (key in changedKeys - moved) {
                    val row = rowsNow[key] ?: rowsBefore[key] ?: continue
                    val winner = row.layerWinner
                    when {
                        winner == null -> {
                            val covered = rowsNow[key]?.covers ?: rowsBefore[key]?.covers
                            if (covered != null && covered.winner.index >= top) own++
                        }
                        winner.index > top -> {
                            underLayer++
                            byLayer += winner.source.name
                        }
                    }
                }
            }
            val fxMoved = top != null && fxOf(cue.before) != fxOf(now)

            var sceneryMoved = false
            var sceneryOwn = false
            if (top != null && movedScenery.isNotEmpty()) {
                val above = contributing.drop(top + 1).filter { !it.source.isPalette }
                    .associate { it.source.name to sceneryKeys(it.source.id) }
                for (element in movedScenery) {
                    val hiding = above.entries.firstOrNull { element in it.value }
                    when {
                        element in cue.scenery -> sceneryOwn = true
                        hiding != null -> byLayer += hiding.key
                        else -> sceneryMoved = true
                    }
                }
            }

            val base = LookImpactCueDto(cue.id, cue.name, cue.number, running = state.show.cueStackManager.holds.isHeld(cue.id))
            if (moved.isNotEmpty() || fxMoved || sceneryMoved) changed += base.copy(values = moved.size)
            if (own > 0 || sceneryOwn || byLayer.isNotEmpty()) {
                kept += base.copy(values = own + underLayer, keptByOwn = own > 0 || sceneryOwn, keptByLayers = byLayer.toList())
            }
        }
        return LookImpactDto(stored.lookId, stored.name, changed, kept)
    }

    private val sceneryByLook = HashMap<Int, Set<UUID>>()
    private fun sceneryKeys(lookId: Int): Set<UUID> = sceneryByLook.getOrPut(lookId) {
        lookSceneryOf(state.database, listOf(lookId))[lookId].orEmpty().keys
    }

    private fun fxOf(cook: CueComposer.FullCook): List<Triple<Int, StoredFx, FxTargetsRef>> =
        cook.effects.filter { it.first.source.uuid == lookUuid }
            .map { (layer, effect, target) -> Triple(layer.layerId, effect.copy(uuid = null), target) }
}

/** The `(target, attribute)` keys whose value differs between two states of a Look. */
private fun changedKeys(before: ExpandedLook?, after: ExpandedLook): Set<Pair<String, String>> {
    val out = HashSet<Pair<String, String>>()
    val was = before?.byFixture.orEmpty()
    for (key in was.keys + after.byFixture.keys) {
        val a = was[key].orEmpty()
        val b = after.byFixture[key].orEmpty()
        for (attribute in a.keys + b.keys) if (a[attribute] != b[attribute]) out += key to attribute
    }
    return out
}

/** The Look [lookUuid] as stored now, or null when it is gone. */
internal fun currentContents(state: State, lookUuid: UUID): LookContents? {
    val expanded = state.show.lookRegistry.expanded(lookUuid) ?: return null
    val id = expanded.snapshot.lookId
    return LookContents(expanded, lookSceneryOf(state.database, listOf(id))[id].orEmpty())
}

/** This Look as this transaction leaves it. Must be called inside a transaction. */
internal fun DaoLook.readContents(state: State): LookContents = LookContents(
    state.show.lookRegistry.expandedOf(readSnapshot()),
    lookSceneryOf(id).associate { it.element.uuid to decodeSceneryState(it.stateJson) },
)

/**
 * What [write] would do to the cues layering Look [lookId], less [exceptCueId]: the write runs in a
 * transaction that is rolled back. Null when the project has no such Look.
 */
internal fun previewLookImpact(
    state: State,
    project: DaoProject,
    lookId: Int,
    exceptCueId: Int? = null,
    write: (DaoLook) -> Unit,
): LookImpactDto? {
    fun find() = DaoLook.findById(lookId)?.takeIf { it.project.id == project.id }
    val uuid = transaction(state.database) { find()?.uuid } ?: return null
    val probe = LookImpactProbe(state, uuid, exceptCueId)
    val after = transaction(state.database) {
        val look = find() ?: return@transaction null
        write(look)
        look.readContents(state).also { TransactionManager.current().rollback() }
    } ?: return null
    return probe.against(after)
}

// ─── POST /projects/{id}/looks/{lookId}/impact ──────────────────────────

/** [exceptCueId] is the cue the edit is made from, which is not one of the others counted. */
@Resource("/{projectId}/looks/{lookId}/impact")
internal class LookImpactResource(val projectId: String, val lookId: Int, val exceptCueId: Int? = null)

/** The `PUT looks/{lookId}` body, answered with what saving it would do; nothing is written. */
internal fun Route.routeApiRestLookImpact(state: State) {
    post<LookImpactResource> { resource ->
        withCurrentProject(state, resource.projectId) { project ->
            val body = call.receive<JsonObject>()
            val contents = when (val parsed = parseLookContents(state, body)) {
                is LookContentsBody.Bad -> return@withCurrentProject call.respond(HttpStatusCode.BadRequest, ErrorResponse(parsed.problem))
                is LookContentsBody.Ok -> parsed
            }
            val impact = previewLookImpact(state, project, resource.lookId, resource.exceptCueId) { look ->
                contents.writeTo(look)
            }
            if (impact == null) call.respond(HttpStatusCode.NotFound, ErrorResponse(LOOK_NOT_FOUND))
            else call.respond(impact)
        }
    }
}
