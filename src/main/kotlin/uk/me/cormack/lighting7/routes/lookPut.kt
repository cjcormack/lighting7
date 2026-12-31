package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.post
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.dao.entityCache
import org.jetbrains.exposed.v1.dao.flushCache
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fx.BlendMode
import uk.me.cormack.lighting7.fx.CookLayer
import uk.me.cormack.lighting7.fx.CueApplyData
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.CueComposer
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.FxSuppression
import uk.me.cormack.lighting7.fx.LayerStompSuppression
import uk.me.cormack.lighting7.fx.LocateValueResolver
import uk.me.cormack.lighting7.fx.LookSnapshot
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.ProgrammerStore
import uk.me.cormack.lighting7.fx.ProgrammerTopSeq
import uk.me.cormack.lighting7.fx.ProgrammerValue
import uk.me.cormack.lighting7.fx.ProgrammerWriter
import uk.me.cormack.lighting7.fx.buildCombinedCueLayerCook
import uk.me.cormack.lighting7.fx.buildCueApplyData
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.fx.contributing
import uk.me.cormack.lighting7.fx.familyForAttribute
import uk.me.cormack.lighting7.fx.maskAllows
import uk.me.cormack.lighting7.fx.parseFamiliesLenient
import uk.me.cormack.lighting7.fx.readSnapshot
import uk.me.cormack.lighting7.fx.toMaskNames
import uk.me.cormack.lighting7.history.historyLabel
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.plugins.ProgrammerHandler
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.state.State
import java.security.MessageDigest
import java.util.UUID

/**
 * *Put into the Look*: an own value goes into the Look beneath it, for every cue using that Look.
 *
 * One door, two calls. The first plans: which Look takes which values, which other cues change and
 * which keep their own, or why it is refused, with a token. The second carries the token back; the
 * desk plans again, and writes only when the plan is the same one. "Nothing moves here" is worked
 * out rather than assumed: the Look is written in a transaction that is rolled back, the cue is
 * cooked from it with the own values gone, and any difference from what it shows now refuses the lot.
 */

/** One own value: a fixture, a cell by its element key, or a group's members. */
@Serializable
internal data class PutValueDto(
    val targetType: String = TargetRef.Fixture.TYPE,
    val targetKey: String,
    val attribute: String,
)

@Serializable
internal data class PutIntoLookRequest(
    val values: List<PutValueDto>,
    /** The Look in the cue that takes the values no Look there sets. */
    val addToLookId: Int? = null,
    /** The plan's token, to do it; absent asks for the plan. */
    val token: String? = null,
)

@Serializable
internal data class ProgrammerPutIntoLookRequest(
    val projectId: String,
    val values: List<PutValueDto>,
    val addToLookId: Int? = null,
    val token: String? = null,
)

/** A Look the values go into, with how many and what that does to the other cues. */
@Serializable
internal data class PutLookDto(
    val lookId: Int,
    val lookName: String,
    val values: Int,
    val changed: List<LookImpactCueDto>,
    val kept: List<LookImpactCueDto>,
)

@Serializable
internal data class PutLookChoiceDto(val lookId: Int, val lookName: String)

/** Values no Look in the cue sets, and the Looks one can be added to, top first. */
@Serializable
internal data class PutUnsetDto(val values: Int, val candidates: List<PutLookChoiceDto>, val chosenLookId: Int? = null)

@Serializable
internal data class PutRefusalDto(val code: String, val message: String)

@Serializable
internal data class PutIntoLookResponse(
    /** The Looks were written and the own values taken off. */
    val applied: Boolean,
    /** Present on a plan that can go ahead: send it back to do it. */
    val token: String? = null,
    /** A token was sent but the Look, the cue or its values have moved since: this is the plan afresh. */
    val stale: Boolean = false,
    val looks: List<PutLookDto> = emptyList(),
    val unset: PutUnsetDto? = null,
    /** Why nothing can be written. Any one refuses every value. */
    val refusals: List<PutRefusalDto> = emptyList(),
)

internal const val PUT_NOTHING_OWN = "NOTHING_OWN"
internal const val PUT_NO_LOOK = "NO_LOOK"
internal const val PUT_LOOK_NOT_HERE = "LOOK_NOT_HERE"
internal const val PUT_UNDER_LAYER = "UNDER_LAYER"
internal const val PUT_LAYER_MASK = "LAYER_MASK"
internal const val PUT_LAYER_BLEND = "LAYER_BLEND"
internal const val PUT_LAYER_AMOUNT = "LAYER_AMOUNT"
internal const val PUT_LAYER_TIMED = "LAYER_TIMED"
internal const val PUT_FX_SHOWS = "FX_SHOWS"
internal const val PUT_STAYS_OWN = "STAYS_OWN"
internal const val PUT_WOULD_MOVE = "WOULD_MOVE"

private typealias HeadKey = Pair<String, String>

private val RecordEntry.headKey: HeadKey get() = fixtureKey to attribute
private fun HeadKey.included() = ProgrammerStore.IncludedKey(first, second)

private val CueAssignmentResolver.Assignment.isOwn: Boolean get() = layerWinner == null && sourceTarget != null

/** What the heads show, the cooked row behind each key where there is one, and what [PutSide.fxMoved] compares. */
private class Shown<F>(val values: Map<HeadKey, String>, val rows: Map<HeadKey, CueAssignmentResolver.Assignment> = emptyMap(), val fx: F)

/** Where the own values are held: a stored cue, or the programmer. */
private interface PutSide<F> {
    /** Every layer that can contribute, bottom first, a timed one included. */
    val layers: List<CookLayer>
    val own: List<RecordEntry>
    /** The cue the values are in, which is not one of the others counted. */
    val cueId: Int?
    val noun: String
    /** What a write of these values has to find unchanged. Must be called inside a transaction. */
    fun fingerprint(): String
    /** Take [keys] off what is stored. Must be called inside a transaction. */
    fun takeOff(keys: List<HeadKey>) {}
    /** Read the stored side as [takeOff] leaves it, in the trial's transaction. */
    fun readAfter() {}
    fun shownNow(): List<Shown<F>>
    /** What shows with [keys] taken off and the Looks as [resolveLook] answers them, in [shownNow]'s order. */
    fun shownAfter(keys: Set<HeadKey>, resolveLook: (UUID) -> LookSnapshot?): List<Shown<F>>
    /** An FX that would start or stop showing, in words. */
    fun fxMoved(before: F, after: F): String?
}

private class PlannedLook(
    val layer: CookLayer,
    val entries: List<RecordEntry>,
    /** Fine halves the Look sets that the own position overrides, and so must leave the Look. */
    val dropped: List<HeadKey>,
    /** The Look's stored contents when planned. */
    val stored: LookSnapshot,
    val impact: LookImpactDto,
)

private class PutPlan(val looks: List<PlannedLook>, val fingerprint: String, val answer: PutIntoLookResponse)

/**
 * Plan, and with the plan's token do it. [release] runs once the Looks are written and republished,
 * with the own values that went in.
 */
private fun putIntoLook(
    state: State,
    project: DaoProject,
    side: () -> PutSide<*>,
    addToLookId: Int?,
    token: String?,
    release: (List<RecordEntry>) -> Unit,
): PutIntoLookResponse {
    val from = side()
    val plan = planPut(state, project, from, addToLookId)
    if (token == null || plan.answer.token == null) return plan.answer.copy(stale = token != null)
    if (plan.answer.token != token) return plan.answer.copy(stale = true)

    historyLabel(plan.looks.singleOrNull()?.let { "Put into “${it.layer.source.name}”" } ?: "Put into ${plan.looks.size} Looks")
    val wrote = transaction(state.database) {
        val looks = plan.looks.map { planned ->
            val look = DaoLook.findById(planned.layer.source.id)?.takeIf { it.project.id == project.id }
            planned to (look?.takeIf { it.readSnapshot() == planned.stored } ?: return@transaction false)
        }
        if (from.fingerprint() != plan.fingerprint) return@transaction false
        for ((planned, look) in looks) writeEntriesIntoLook(state, look, planned.entries, planned.dropped)
        from.takeOff(plan.looks.flatMap { it.entries }.map { it.headKey })
        true
    }
    if (!wrote) return planPut(state, project, side(), addToLookId).answer.copy(stale = true)

    // Every Look before any republish, so no cue is rebuilt from one new Look and one old.
    plan.looks.forEach { state.show.lookRegistry.invalidate(it.layer.source.uuid) }
    plan.looks.forEach { republishForLookEdit(state, it.layer.source.uuid) }
    release(plan.looks.flatMap { it.entries })
    return plan.answer.copy(applied = true, token = null)
}

private fun planPut(state: State, project: DaoProject, from: PutSide<*>, addToLookId: Int?): PutPlan {
    fun refused(code: String, message: String) =
        PutPlan(emptyList(), "", PutIntoLookResponse(applied = false, refusals = listOf(PutRefusalDto(code, message))))

    if (from.own.isEmpty()) return refused(PUT_NOTHING_OWN, "Nothing selected is an own value")
    val lookLayers = from.layers.filter { !it.source.isPalette }.asReversed()
    val choices = lookLayers.distinctBy { it.source.uuid }
    if (choices.isEmpty()) return refused(PUT_NO_LOOK, "No Look is layered in ${from.noun}")

    val fixtures = state.show.fixtures
    val byLayer = LinkedHashMap<CookLayer, MutableList<RecordEntry>>()
    val unset = ArrayList<RecordEntry>()
    for (entry in from.own) {
        val setter = lookLayers.firstOrNull { layer ->
            state.show.lookRegistry.literalFor(layer.source.uuid, entry.fixtureKey, entry.attribute) != null &&
                maskAllows(layer.families(), entry.family)
        }
        if (setter == null) unset += entry else byLayer.getOrPut(choices.first { it.source.uuid == setter.source.uuid }) { ArrayList() } += entry
    }
    // A fine half no Look sets goes where its position goes: no screen shows one to ask about.
    unset.removeAll { entry ->
        val home = byLayer.entries.firstOrNull { (_, entries) ->
            entries.any { it.fixtureKey == entry.fixtureKey && entry.attribute in fineHalves(fixtures, it.headKey) }
        }
        home?.value?.add(entry) ?: false
    }
    if (unset.isNotEmpty() && addToLookId != null) {
        val chosen = choices.firstOrNull { it.source.id == addToLookId }
            ?: return refused(PUT_LOOK_NOT_HERE, "That Look is not layered in ${from.noun}")
        byLayer.getOrPut(chosen) { ArrayList() } += unset
    }
    val unsetDto = unset.takeIf { it.isNotEmpty() }?.let { values ->
        PutUnsetDto(
            values.count { !it.isFineHalf(fixtures) }.coerceAtLeast(1),
            choices.map { PutLookChoiceDto(it.source.id, it.source.name) },
            addToLookId,
        )
    }

    val ordered = byLayer.entries.sortedByDescending { (layer, _) -> from.layers.indexOf(layer) }
    val dropped = ordered.associate { (layer, entries) ->
        val held = entries.mapTo(HashSet()) { it.headKey }
        layer to entries.flatMap { entry -> fineHalves(fixtures, entry.headKey).map { entry.fixtureKey to it } }
            .filter { it !in held && state.show.lookRegistry.literalFor(layer.source.uuid, it.first, it.second) != null }
    }
    val probes = ordered.associate { (layer, _) -> layer to LookImpactProbe(state, layer.source.uuid, from.cueId) }
    val taken = ordered.flatMap { it.value }.mapTo(LinkedHashSet()) { it.headKey }

    val before = HashMap<UUID, LookSnapshot>()
    val after = HashMap<UUID, LookContents>()
    val fingerprint = transaction(state.database) {
        val fingerprint = from.fingerprint()
        for ((layer, entries) in ordered) {
            val look = DaoLook.findById(layer.source.id)?.takeIf { it.project.id == project.id } ?: return@transaction null
            before[layer.source.uuid] = look.readSnapshot()
            writeEntriesIntoLook(state, look, entries, dropped.getValue(layer))
            after[layer.source.uuid] = look.readContents(state)
        }
        from.takeOff(taken.toList())
        TransactionManager.current().flushCache()
        TransactionManager.current().entityCache.clearReferrersCache()
        from.readAfter()
        TransactionManager.current().rollback()
        fingerprint
    } ?: return refused(PUT_NO_LOOK, "That Look no longer exists")

    val planned = ordered.map { (layer, entries) ->
        val uuid = layer.source.uuid
        PlannedLook(layer, entries, dropped.getValue(layer), before.getValue(uuid), probes.getValue(layer).against(after.getValue(uuid)))
    }
    val refusals = if (unset.isNotEmpty() && addToLookId == null) {
        emptyList()
    } else {
        refusalsOf(state, from, planned, taken) { uuid -> after[uuid]?.expanded?.snapshot ?: state.show.lookRegistry.snapshot(uuid) }
    }
    val answer = PutIntoLookResponse(
        applied = false,
        looks = planned.map { p ->
            PutLookDto(
                p.layer.source.id, p.layer.source.name,
                p.entries.count { !it.isFineHalf(fixtures) }.coerceAtLeast(1),
                p.impact.changed, p.impact.kept,
            )
        },
        unset = unsetDto,
        refusals = refusals,
    )
    val ready = refusals.isEmpty() && (unset.isEmpty() || addToLookId != null)
    val token = if (ready) tokenOf(planned, fingerprint, answer) else null
    return PutPlan(planned, fingerprint, answer.copy(token = token))
}

private fun tokenOf(planned: List<PlannedLook>, fingerprint: String, answer: PutIntoLookResponse): String {
    val text = buildString {
        append(fingerprint).append('\n')
        for (p in planned) {
            append(p.stored).append('\n')
            append(p.entries.sortedWith(compareBy({ it.fixtureKey }, { it.attribute })).map { Triple(it.fixtureKey, it.attribute, it.storedValue()) }).append('\n')
        }
        append(answer)
    }
    return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
}

/** Every reason the heads would not show what they show now, each said once. */
private fun <F> refusalsOf(
    state: State,
    from: PutSide<F>,
    planned: List<PlannedLook>,
    taken: Set<HeadKey>,
    resolveLook: (UUID) -> LookSnapshot?,
): List<PutRefusalDto> {
    val out = LinkedHashSet<PutRefusalDto>()
    val homeOf = planned.flatMap { p -> p.entries.map { it.headKey to p.layer } }.toMap()
    val dropped = planned.flatMapTo(HashSet()) { it.dropped }
    val rank = from.layers.withIndex().associate { it.value.layerId to it.index }
    val now = from.shownNow()
    val then = from.shownAfter(taken, resolveLook)
    for ((was, will) in now.zip(then)) {
        for (key in was.values.keys + will.values.keys) {
            // A dropped fine half sat under the own position, which plays it at 0.
            val expected = if (key in dropped) "0" else was.values[key]
            val shows = will.values[key] ?: "0".takeIf { key in dropped }
            if (expected == shows) continue
            val home = homeOf[key]
            out += if (home == null) movesAnother(state, key) else refusalFor(state, from, home, key, will.rows[key], rank)
        }
        for (key in taken) {
            if (will.rows[key]?.isOwn == true) out += PutRefusalDto(PUT_STAYS_OWN, "${nameOf(state, key.first)}'s ${key.second} would stay an own value of ${from.noun}")
        }
        if (out.isEmpty()) from.fxMoved(was.fx, will.fx)?.let { out += PutRefusalDto(PUT_FX_SHOWS, it) }
    }
    return out.toList()
}

private fun movesAnother(state: State, key: HeadKey) =
    PutRefusalDto(PUT_WOULD_MOVE, "${nameOf(state, key.first)}'s ${key.second} would move")

private fun refusalFor(
    state: State,
    from: PutSide<*>,
    home: CookLayer,
    key: HeadKey,
    after: CueAssignmentResolver.Assignment?,
    rank: Map<Int, Int>,
): PutRefusalDto {
    val look = home.source.name
    val head = runCatching { state.show.fixtures.untypedGroupableFixture(key.first) }.getOrNull()
    val winner = after?.layerWinner
    val families = home.families()
    return when {
        winner != null && rank.getValue(winner.layerId) > rank.getValue(home.layerId) ->
            PutRefusalDto(PUT_UNDER_LAYER, "“${winner.source.name}” is above “$look” in ${from.noun}, and would show instead")
        families != null && head != null && !maskAllows(families, familyForAttribute(head, key.second)) ->
            PutRefusalDto(PUT_LAYER_MASK, "“$look” goes on in ${from.noun} with ${families.toMaskNames().joinToString { it.lowercase() }} only")
        home.isTimed -> PutRefusalDto(PUT_LAYER_TIMED, "“$look” comes on later in ${from.noun}, so the value would not show until then")
        home.blendMode != BlendMode.OVERRIDE.name ->
            PutRefusalDto(PUT_LAYER_BLEND, "“$look” is mixed in with ${home.blendMode.lowercase()} in ${from.noun}, so its value is not the one shown")
        home.amount < 1.0 ->
            PutRefusalDto(PUT_LAYER_AMOUNT, "“$look” is at ${Math.round(home.amount * 100)}% in ${from.noun}, so its value is not the one shown")
        else -> movesAnother(state, key)
    }
}

private fun nameOf(state: State, key: String): String =
    runCatching { state.show.fixtures.untypedFixture(key).fixtureName }.getOrDefault(key)

private fun CookLayer.families() =
    parseFamiliesLenient(attributeMask?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() })

private fun fineHalves(fixtures: Fixtures, key: HeadKey): List<String> =
    runCatching { fixtures.untypedGroupableFixture(key.first) }.getOrNull()
        ?.let { ProgrammerHandler.fineHalvesOf(it, key.second) }.orEmpty()

private fun RecordEntry.isFineHalf(fixtures: Fixtures): Boolean =
    attribute != "position" && attribute in fineHalves(fixtures, fixtureKey to "position")

/**
 * Set [entries] in [look], leaving its shape as it is: a head's own row takes the value, a group row
 * whose every member takes one value takes it, and what is left is written as Record merges it.
 * [dropped] leave the Look. Must be called inside a transaction.
 */
private fun writeEntriesIntoLook(state: State, look: DaoLook, entries: List<RecordEntry>, dropped: List<HeadKey>) {
    val fixtures = state.show.fixtures
    val references = state.show.paletteReferences
    val rows = look.rowsInOrder()
    fun DaoLookRow.landsAt(head: String) =
        canonicalAttributeName(referenceLanding(fixtures, references, attribute, value)(head) ?: attribute)

    val direct = HashMap<HeadKey, DaoLookRow>()
    // The last group row to land on a head is the one it plays, as `LookRegistry.expand` lands them.
    val grouped = HashMap<HeadKey, DaoLookRow>()
    val membersOf = groupMembersIn(fixtures)
    for (row in rows) {
        when {
            row.targetType == TargetRef.Fixture.TYPE -> (row.elementKey ?: row.targetKey).let { direct[it to row.landsAt(it)] = row }
            row.targetType == TargetRef.Group.TYPE -> membersOf(row.targetKey).orEmpty()
                .filter(rowTakes(fixtures, row.attribute, row.value))
                .forEach { grouped[it to row.landsAt(it)] = row }
        }
    }
    val rest = LinkedHashMap(entries.associateBy { it.headKey })
    fun DaoLookRow.take(entry: RecordEntry) {
        value = entry.storedValue()
        attribute = entry.attribute
    }
    for ((key, entry) in entries.map { it.headKey to it }) {
        val row = direct[key] ?: continue
        row.take(entry)
        rest -= key
    }
    for ((row, keys) in grouped.keys.filter { it !in direct }.groupBy { grouped.getValue(it) }) {
        val taking = keys.map { rest[it] }
        val first = taking.first() ?: continue
        if (keys.any { it.second != first.attribute } || taking.any { it?.storedValue() != first.storedValue() }) continue
        row.take(first)
        rest -= keys.toSet()
    }
    if (rest.isNotEmpty()) {
        val collapsed = collapseRecordingToAssignments(rest.values.toList(), fixtures)
        writeRecordingIntoLook(look, collapsed, RecordMode.MERGE, fixtures, { false }, elementParentsOf(fixtures, collapsed))
    }
    if (dropped.isNotEmpty()) {
        TransactionManager.current().flushCache()
        TransactionManager.current().entityCache.clearReferrersCache()
        removeClearedFromLook(look, dropped.map { it.included() }, fixtures, references)
    }
}

// ─── A stored cue ───────────────────────────────────────────────────────

private class CueSide(private val state: State, private val id: Int, name: String, private val data: CueApplyData, values: List<PutValueDto>) : PutSide<LayerStompSuppression> {
    private val timed = data.layers.filter { it.isTimed }.mapTo(HashSet()) { it.layerId }
    private lateinit var dataAfter: CueApplyData

    override val layers = CueComposer.contributingLayers(data.layers, timed)
    override val cueId = id
    override val noun = "“$name”"

    private fun cooks(data: CueApplyData, resolveLook: (UUID) -> LookSnapshot?) =
        // Before its timed layers come on, and after: the value has to stand still in both.
        listOf(emptySet(), timed).distinct().map { fired ->
            buildCombinedCueLayerCook(state, id, data, firedTimedLayerIds = fired, withFx = false, resolveLook = resolveLook).values
        }

    private val now = cooks(data, state.show.lookRegistry::snapshot)

    override val own: List<RecordEntry> = run {
        val fixtures = state.show.fixtures
        val ownRows = now.last().rows.filter { it.isOwn }
        val asked = values.map { Triple(it.targetType, it.targetKey, canonicalAttributeName(it.attribute)) }.toSet()
        val picked = ownRows.filter { row ->
            Triple(TargetRef.Fixture.TYPE, row.targetKey, row.attribute) in asked ||
                row.sourceTarget?.let { Triple(it.discriminator, it.key, row.attribute) in asked } == true
        }
        val fines = picked.flatMapTo(HashSet()) { row -> fineHalves(fixtures, row.targetKey to row.attribute).map { row.targetKey to it } }
        (picked + ownRows.filter { (it.targetKey to it.attribute) in fines }).distinct().map { row ->
            RecordEntry(
                row.targetKey, row.attribute, row.value,
                sourceGroup = (row.sourceTarget as? TargetRef.Group)?.key,
                family = runCatching { familyForAttribute(fixtures.untypedGroupableFixture(row.targetKey), row.attribute) }.getOrNull(),
                reference = row.reference,
            )
        }
    }

    override fun fingerprint(): String {
        val cue = DaoCue.findById(id) ?: return "gone"
        val rows = cue.attributeAssignmentsInOrder().map { listOf(it.targetType, it.targetKey, it.attribute, it.value, it.fadeDuration) }
        return "$rows ${buildCueApplyData(cue, null).layers}"
    }

    override fun takeOff(keys: List<HeadKey>) {
        val cue = DaoCue.findById(id) ?: return
        removeClearedFromCue(cue, keys.map { it.included() }, state.show.fixtures, state.show.paletteReferences)
    }

    override fun readAfter() {
        dataAfter = buildCueApplyData(DaoCue.findById(id)!!, null)
    }

    override fun shownNow() = now.map(::shown)
    override fun shownAfter(keys: Set<HeadKey>, resolveLook: (UUID) -> LookSnapshot?) = cooks(dataAfter, resolveLook).map(::shown)

    override fun fxMoved(before: LayerStompSuppression, after: LayerStompSuppression) =
        if (before != after) "An FX of a layer below would stop showing" else null

    private fun shown(cook: uk.me.cormack.lighting7.fx.CookResult): Shown<LayerStompSuppression> {
        val rows = cook.rows.associateBy { it.targetKey to it.attribute }
        return Shown(rows.mapValues { it.value.value.serialize() }, rows, cook.stompSuppression)
    }
}

/** The plan for own values of stored cue [cueId], done when [token] is the plan's; null when there is no such cue. */
internal fun putCueValuesIntoLook(
    state: State,
    project: DaoProject,
    cueId: Int,
    values: List<PutValueDto>,
    addToLookId: Int?,
    token: String?,
): PutIntoLookResponse? {
    fun side(): PutSide<*>? {
        val (name, data) = transaction(state.database) {
            DaoCue.findById(cueId)?.takeIf { it.project.id == project.id }?.let { it.name to buildCueApplyData(it, null) }
        } ?: return null
        return CueSide(state, cueId, name, data, values)
    }
    val first = side() ?: return null
    var read: PutSide<*>? = first
    return putIntoLook(state, project, { read?.also { read = null } ?: side() ?: first }, addToLookId, token, release = {})
}

// ─── The programmer ─────────────────────────────────────────────────────

/** A running FX kept off [head]. */
private data class HeldFx(val effect: FxInstance, val head: String)

private class ProgrammerSide(private val state: State, values: List<PutValueDto>) : PutSide<Set<HeldFx>> {
    private val store = state.show.programmerStore
    private val stack = store.layers
    private val snapshot = ProgrammerSnapshot.of(state)
    private val running = state.show.fxEngine.getActiveFx().filter { !it.leaving && !it.dynamics.bypassed }

    override val layers = stack.contributing().map { it.toCookLayer() }
    override val cueId = store.lastIncludedTarget?.cueId
    override val noun = if (cueId != null) "this cue" else "the programmer"

    override val own: List<RecordEntry> = run {
        val fixtures = state.show.fixtures
        val asked = values.flatMapTo(HashSet()) { value ->
            val heads = when (value.targetType) {
                TargetRef.Group.TYPE -> expandTargetsToFixtureKeys(state, listOf(CueTargetDto(TargetRef.Group.TYPE, value.targetKey)))
                else -> listOf(value.targetKey)
            }
            heads.map { it to canonicalAttributeName(value.attribute) }
        }
        val withFines = asked + asked.flatMap { key -> fineHalves(fixtures, key).map { key.first to it } }
        collectProgrammerEntries(state, RecordSource.TOUCHED, mask = null, snapshot = snapshot).first.filter { it.headKey in withFines }
    }

    override fun fingerprint(): String =
        "$layers ${own.sortedWith(compareBy({ it.fixtureKey }, { it.attribute })).map { Triple(it.fixtureKey, it.attribute, it.storedValue()) }}"

    override fun shownNow() =
        listOf(shown(snapshot, stomps = state.show.programmerLayerStack.previewCook(stack, state.show.lookRegistry::snapshot).stompSuppression))

    override fun shownAfter(keys: Set<HeadKey>, resolveLook: (UUID) -> LookSnapshot?): List<Shown<Set<HeldFx>>> {
        val cooked = state.show.programmerLayerStack.previewCook(stack, resolveLook)
        val fixtures = state.show.fixtures
        val released = keys + keys.flatMap { key -> fineHalves(fixtures, key).map { key.first to it } }
        val rows = cooked.rows.associateBy { it.targetKey to it.attribute }
        val held = snapshot.entries.associate { entry ->
            val key = entry.fixtureKey to entry.attribute
            key to entry.slots.filter { it.owner != ProgrammerOwner.LAYERS && (it.owner in ProgrammerWriter.CLEAR_EXEMPT || key !in released) }
        }
        val entries = (held.keys + rows.keys).mapNotNull { key ->
            val layer = rows[key]?.let { row ->
                val winner = row.layerWinner
                ProgrammerStore.Slot(
                    ProgrammerOwner.LAYERS, ProgrammerValue.Hard(row.value), touched = false, sourceGroup = null,
                    seq = ProgrammerStore.LAYER_SEQ_BASE + (winner?.index ?: 0),
                    dateSeq = winner?.let { store.layerDates(it.layerId).at(key.first).press } ?: 0L,
                )
            }
            val slots = held[key].orEmpty() + listOfNotNull(layer)
            if (slots.isEmpty()) null else ProgrammerStore.EntryView(key.first, key.second, slots)
        }
        val channels = snapshot.channels.filter { channel ->
            channel.coveringKey?.let { (it.targetKey to canonicalAttributeName(it.attribute)) in released } != true
        }
        return listOf(shown(snapshot.replacedBy(entries, channels), rows, cooked.stompSuppression))
    }

    private fun shown(
        of: ProgrammerSnapshot,
        rows: Map<HeadKey, CueAssignmentResolver.Assignment> = emptyMap(),
        stomps: LayerStompSuppression,
    ): Shown<Set<HeldFx>> {
        val values = collectProgrammerEntries(state, RecordSource.ALL, mask = null, snapshot = of).first
            .associate { it.headKey to it.value.serialize() }
        return Shown(values + aims(of), rows, heldFx(of, stomps))
    }

    /**
     * Where each head's pan and tilt channels end up when it holds a position beside an axis of its
     * own: the newer of the two is on the wire, which the entries alone do not say.
     */
    private fun aims(of: ProgrammerSnapshot): Map<HeadKey, String> {
        val out = HashMap<HeadKey, String>()
        for ((head, entries) in of.entries.groupBy { it.fixtureKey }) {
            val byName = entries.associateBy { canonicalAttributeName(it.attribute) }
            val position = byName["position"]?.slots?.first() ?: continue
            val aim = position.value.resolved as? CueAssignmentResolver.AttributeValue.Position ?: continue
            for ((axis, whole) in listOf("pan" to aim.pan, "tilt" to aim.tilt)) {
                val single = byName[axis]?.slots?.first() ?: continue
                val level = (single.value.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value ?: continue
                out[head to "$axis position"] = when {
                    level == whole || single.seq < position.seq -> whole.toString()
                    single.seq > position.seq -> level.toString()
                    else -> "$level or $whole"
                }
            }
        }
        return out
    }

    /** Every running FX the values [of] holds, or a stomping layer, keep off a head it covers. */
    private fun heldFx(of: ProgrammerSnapshot, stomps: LayerStompSuppression): Set<HeldFx> {
        val engine = state.show.fxEngine
        val held = of.entries.groupBy { it.fixtureKey }.mapValues { (_, entries) -> entries.mapTo(HashSet()) { it.attribute } }
        val dates = of.entries.associate { (it.fixtureKey to it.attribute) to it.slots.first().dateSeq }
        val topSeq = ProgrammerTopSeq { head, attribute -> dates[head to attribute] }
        return running.flatMapTo(HashSet()) { effect ->
            val stomped = effect.programmerLayerId?.let(stomps::get).orEmpty()
            engine.fixtureKeysCoveredBy(effect).mapNotNull { head ->
                val attribute = engine.attributeAt(effect, head)
                HeldFx(effect, head).takeIf {
                    stomped[head]?.contains(attribute) == true || FxSuppression.heldBackByProgrammer(held, topSeq, head, attribute, effect)
                }
            }
        }
    }

    override fun fxMoved(before: Set<HeldFx>, after: Set<HeldFx>): String? {
        (before - after).firstOrNull()?.let {
            return "“${it.effect.effect.name}” is held back on ${nameOf(state, it.head)}, and would start to show"
        }
        return (after - before).firstOrNull()?.let {
            "“${it.effect.effect.name}” shows on ${nameOf(state, it.head)}, and would be held back"
        }
    }

    /** Let go of each of [entries] the programmer still holds as it went into the Look. */
    fun release(entries: List<RecordEntry>) {
        val heads = entries.mapNotNull { entry ->
            val head = runCatching { state.show.fixtures.untypedGroupableFixture(entry.fixtureKey) }.getOrNull() ?: return@mapNotNull null
            val top = store.slotsFor(entry.fixtureKey, entry.attribute).firstOrNull { it.owner !in ProgrammerWriter.CLEAR_EXEMPT }
            (head to entry.attribute).takeIf { top == null || entry.sameAs(top.value) }
        }
        releaseToLayer(state, heads)
    }
}

/** The plan for own values of the programmer, done when [token] is the plan's. */
internal fun putProgrammerValuesIntoLook(
    state: State,
    project: DaoProject,
    values: List<PutValueDto>,
    addToLookId: Int?,
    token: String?,
): PutIntoLookResponse {
    var latest: ProgrammerSide? = null
    return putIntoLook(state, project, { ProgrammerSide(state, values).also { latest = it } }, addToLookId, token) { latest!!.release(it) }
}

// ─── Routes ─────────────────────────────────────────────────────────────

@Resource("/put-into-look")
internal class ProgrammerPutIntoLookResource

@Resource("/{projectId}/cues/{cueId}/put-into-look")
internal class CuePutIntoLookResource(val projectId: String, val cueId: Int)

private fun problemWith(values: List<PutValueDto>): String? = when {
    values.isEmpty() -> "values was empty"
    else -> values.firstOrNull { TargetRef.ofOrNull(it.targetType, it.targetKey) == null }
        ?.let { "A target must be a fixture or a group: ${it.targetType}:${it.targetKey}" }
}

internal suspend fun RoutingContext.handleProgrammerPutIntoLook(state: State) {
    if (refusedRecordInVenue(state)) return
    val request = call.receive<ProgrammerPutIntoLookRequest>()
    problemWith(request.values)?.let { return call.respond(HttpStatusCode.BadRequest, ErrorResponse(it)) }
    withCurrentProject(state, request.projectId) { project ->
        call.respond(putProgrammerValuesIntoLook(state, project, request.values, request.addToLookId, request.token))
    }
}

internal fun Route.routeApiRestCuePutIntoLook(state: State) {
    post<CuePutIntoLookResource> { resource ->
        withCurrentProject(state, resource.projectId) { project ->
            val request = call.receive<PutIntoLookRequest>()
            problemWith(request.values)?.let { return@withCurrentProject call.respond(HttpStatusCode.BadRequest, ErrorResponse(it)) }
            val answer = putCueValuesIntoLook(state, project, resource.cueId, request.values, request.addToLookId, request.token)
            if (answer == null) call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue not found")) else call.respond(answer)
        }
    }
}
