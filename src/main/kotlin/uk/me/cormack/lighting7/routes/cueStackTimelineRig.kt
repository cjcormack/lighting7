package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.get
import io.ktor.server.resources.put
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureColourSettingValue
import uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.fx.AttributeChannelWriter
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.CueApplyData
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.fx.HeadIntensity
import uk.me.cormack.lighting7.fx.buildCombinedCueLayerCook
import uk.me.cormack.lighting7.fx.buildCueApplyDataForCues
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.fx.family
import uk.me.cormack.lighting7.fx.isControl
import uk.me.cormack.lighting7.fx.toHexString
import uk.me.cormack.lighting7.models.*
import uk.me.cormack.lighting7.fx.toFxSpec
import uk.me.cormack.lighting7.fx.toLookFxSpec
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.state.State
import java.util.UUID
import kotlin.math.roundToInt

/**
 * A stack's Timeline **rig columns** (timeline-rig plan §3.1, §3.2, D4–D10): the fixtures and groups
 * stored on the stack, and the state each cue lands each of them in.
 *
 * - `GET/PUT …/cue-stacks/{sid}/timeline/rig-columns` — the stored list in order, the whole list on
 *   every write. A new column's id is minted and answered. A target twice, or a target the project's
 *   rig lacks, refuses the write as a whole (`TIMELINE_RIG_INVALID`, every problem at once), but a
 *   stored column on a record the show has since hidden is kept. A stored show write either role may
 *   make, on any project; it fires `cueStackListChanged`.
 * - `GET …/cue-stacks/{sid}/timeline/rig` — per column, its target, type and heads; per cue entry and
 *   column, a cell cooked by the same cook a GO runs ([buildCombinedCueLayerCook]) for that cue alone:
 *   no other cue, no programmer, no park, timed layers left out, as the cue preview does. The browser
 *   draws the answer and works none of it out (P3). Off the current project it answers
 *   `rigLoaded: false` and no cells, since only the running rig can be cooked.
 */
internal fun Route.routeApiRestCueStackTimelineRig(state: State) {
    get<CueStackRigColumnsResource> { resource ->
        withProject(state, resource.parent.parent.parent.projectId) { project ->
            val columns = transaction(state.database) {
                val stack = stackOf(project, resource.parent.parent.stackId) ?: return@transaction null
                rigColumnsDto(stack, RigScope.of(project))
            }
            if (columns == null) call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
            else call.respond(columns)
        }
    }

    put<CueStackRigColumnsResource> { resource ->
        withProject(state, resource.parent.parent.parent.projectId) { project ->
            val request = try {
                call.receive<TimelineRigColumnsRequest>()
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Bad request"))
                return@withProject
            }
            val outcome = transaction(state.database) {
                val stack = stackOf(project, resource.parent.parent.stackId) ?: return@transaction null
                writeRigColumns(stack, RigScope.of(project), request)
            }
            when (outcome) {
                null -> call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
                is RigColumnsOutcome.Invalid -> call.respond(
                    HttpStatusCode.BadRequest,
                    TimelineRigRefusal(outcome.problems.joinToString("; "), CODE_TIMELINE_RIG_INVALID, outcome.problems),
                )
                is RigColumnsOutcome.Written -> {
                    if (outcome.changed) state.show.fixtures.cueStackListChanged()
                    call.respond(outcome.columns)
                }
            }
        }
    }

    get<CueStackTimelineRigResource> { resource ->
        withProject(state, resource.parent.parent.parent.projectId) { project ->
            val show = state.show
            val read = transaction(state.database) {
                val stack = stackOf(project, resource.parent.parent.stackId) ?: return@transaction null
                stackRigRead(state, stack, RigScope.of(project), show.takeIf { it.project.id == project.id })
            }
            if (read == null) call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack not found"))
            else call.respond(read)
        }
    }
}

/** 400 code: the column list named a problem; every one is in `problems`. */
internal const val CODE_TIMELINE_RIG_INVALID = "TIMELINE_RIG_INVALID"

private fun stackOf(project: DaoProject, stackId: Int): DaoCueStack? =
    DaoCueStack.findById(stackId)?.takeIf { it.project.id == project.id }

// ─── The stored columns ─────────────────────────────────────────────────────────────────────────

/** A stored column resolved against the rig: its target as the wire names it, and whether the show hides it. */
private class StoredRigColumn(
    val row: DaoCueStackRigColumn,
    val patch: DaoFixturePatch?,
    val group: DaoFixtureGroup?,
    val hidden: Boolean,
) {
    val target: TargetRef get() = if (patch != null) TargetRef.Fixture(patch.key) else TargetRef.Group(group!!.name)
}

private fun storedColumns(stack: DaoCueStack, rig: RigScope): List<StoredRigColumn> =
    rigColumnsOf(stack.id).map { row ->
        val patch = row.patchRow
        val group = row.groupRow
        val hidden = when {
            patch != null -> rig.isHidden(HideKind.PATCH, patch.uuid)
            else -> rig.isHidden(HideKind.GROUP, group!!.uuid)
        }
        StoredRigColumn(row, patch, group, hidden)
    }

private fun StoredRigColumn.toRefDto(rig: RigScope) = TimelineRigColumnRefDto(
    id = row.uuid.toString(),
    targetType = target.discriminator,
    targetKey = target.key,
    name = patch?.let(rig::nameOf) ?: group!!.name,
    showHeads = row.showHeads,
    hidden = hidden,
)

private fun rigColumnsDto(stack: DaoCueStack, rig: RigScope) =
    TimelineRigColumnsDto(stack.id.value, storedColumns(stack, rig).map { it.toRefDto(rig) })

internal sealed interface RigColumnsOutcome {
    data class Invalid(val problems: List<String>) : RigColumnsOutcome
    data class Written(val columns: TimelineRigColumnsDto, val changed: Boolean) : RigColumnsOutcome
}

/**
 * [stack]'s columns made [request]'s, in its order: a column named by an `id` it holds is kept and
 * updated in place, one without is new, and one the request leaves out goes. Nothing is written for
 * an [RigColumnsOutcome.Invalid]. Inside the caller's transaction.
 */
internal fun writeRigColumns(stack: DaoCueStack, rig: RigScope, request: TimelineRigColumnsRequest): RigColumnsOutcome {
    val stored = storedColumns(stack, rig)
    val byId = stored.associateBy { it.row.uuid.toString() }
    val problems = mutableListOf<String>()
    val seen = HashSet<TargetRef>()
    val seenIds = HashSet<String>()
    class Resolved(val existing: StoredRigColumn?, val patch: DaoFixturePatch?, val group: DaoFixtureGroup?, val showHeads: Boolean)
    val resolved = request.columns.mapIndexedNotNull { index, c ->
        val target = TargetRef.ofOrNull(c.targetType, c.targetKey)
        if (target == null) {
            problems += "columns[$index]: '${c.targetType}' is not a fixture or a group"
            return@mapIndexedNotNull null
        }
        if (!seen.add(target)) {
            problems += "columns[$index]: ${target.discriminator} '${target.key}' is already a column"
            return@mapIndexedNotNull null
        }
        val existing = c.id?.let(byId::get)
        if (c.id != null && !seenIds.add(c.id)) {
            problems += "columns[$index]: column ${c.id} is named twice"
            return@mapIndexedNotNull null
        }
        // A stored column on a record the show has since hidden is kept as it is (P7).
        if (existing != null && existing.target == target && existing.hidden) {
            return@mapIndexedNotNull Resolved(existing, existing.patch, existing.group, c.showHeads)
        }
        when (target) {
            is TargetRef.Fixture -> rig.patches(DaoFixturePatches.key eq target.key).firstOrNull()
                ?.let { Resolved(existing?.takeIf { e -> e.patch?.id == it.id }, it, null, c.showHeads) }
            is TargetRef.Group -> rig.groups(DaoFixtureGroups.name eq target.key).firstOrNull()
                ?.let { Resolved(existing?.takeIf { e -> e.group?.id == it.id }, null, it, c.showHeads) }
        } ?: run {
            problems += "columns[$index]: this rig has no ${target.discriminator} '${target.key}'"
            null
        }
    }
    if (problems.isNotEmpty()) return RigColumnsOutcome.Invalid(problems)

    val before = stored.map { Triple(it.row.uuid, it.target, it.row.showHeads) }
    val kept = resolved.mapNotNullTo(HashSet()) { it.existing?.row?.id }
    for (column in stored) if (column.row.id !in kept) column.row.delete()
    resolved.forEachIndexed { index, r ->
        val row = r.existing?.row ?: DaoCueStackRigColumn.new {
            this.stack = stack
            patch = r.patch
            group = r.group
        }
        if (row.sortOrder != index) row.sortOrder = index
        if (row.showHeads != r.showHeads) row.showHeads = r.showHeads
    }
    val after = rigColumnsDto(stack, rig)
    val changed = before != storedColumns(stack, rig).map { Triple(it.row.uuid, it.target, it.row.showHeads) }
    return RigColumnsOutcome.Written(after, changed)
}

// ─── The read ───────────────────────────────────────────────────────────────────────────────────

/**
 * One display head of a column: a fixture's cell, a single-head fixture itself, or a group's member.
 * [rowKeys] are the cooked keys whose rows are this head's — a cell's own and its parent's, a member's
 * and its cells' — and [base] the key a row's place is read relative to.
 */
private class RigHead(val key: String, val name: String, val typeKey: String?, val base: String, val rowKeys: List<String>)

/** Where one cooked (head, attribute) came from, for a column: its own row, a group's or a member's, or a layer. */
private data class RigSource(val kind: String, val name: String? = null) {
    val own: Boolean get() = kind == SOURCE_OWN
}

private const val SOURCE_OWN = "OWN"
private const val SOURCE_GROUP = "GROUP"
private const val SOURCE_MEMBER = "MEMBER"

/** What one cue lands, by cooked key, and the FX that reach any head (fixture keys, groups expanded). */
internal class RigCueCook(
    val rows: Map<String, List<CueAssignmentResolver.Assignment>>,
    val fx: List<RigFxReach>,
)

internal data class RigFxReach(
    val fxType: String,
    val attribute: String?,
    val targets: FxTargetsRef,
    val heads: Set<String>,
    val via: String?,
    /** What two runs of it compare on: the FX column's equality, so a cell's ◆ sees a speed change. */
    val settings: TimelineFxSettingsDto,
)

/**
 * [cueId]'s state on the running rig composed alone (D6): the GO's cook at no live priority, timed
 * layers left out, with its Looks' and its own FX. Nothing else live, parked or programmed enters it,
 * so it is what the cue preview composes for a cue with nothing else on stage.
 */
internal fun rigCueCook(state: State, cueId: Int, data: CueApplyData, show: Show = state.show, master1Uuid: UUID? = null): RigCueCook {
    val cook = buildCombinedCueLayerCook(state, cueId, data, firedTimedLayerIds = emptySet(), priority = 0)
    val fixtures = show.fixtures
    fun settingsOf(spec: LookFxSpec, targets: FxTargetsRef) =
        comparableFxSettingsOf(spec, targets, show.fxRegistry.getRegistration(spec.fxType), master1Uuid)
    val reaches = cook.effects.map { (layer, fx, targets) ->
        RigFxReach(fx.fxType, fx.attribute, targets, headKeys(fixtures, targets), layer.source.name, settingsOf(fx.toFxSpec(), targets))
    } + data.adHocFx.mapNotNull { fx ->
        val targets = FxTargetsRef.ofOrNull(fx.targetType, fx.targetKey) ?: return@mapNotNull null
        RigFxReach(fx.fxType, fx.attribute, targets, headKeys(fixtures, targets), null, settingsOf(fx.toLookFxSpec(), targets))
    }
    return RigCueCook(cook.values.rows.groupBy { it.targetKey }, reaches)
}

/** The fixture keys [targets] names, groups expanded to their members, and their cells. */
private fun headKeys(fixtures: Fixtures, targets: FxTargetsRef): Set<String> = targets.items.flatMapTo(HashSet()) { item ->
    val keys = when (item) {
        is TargetRef.Fixture -> listOf(item.key)
        is TargetRef.Group -> runCatching { fixtures.untypedGroup(item.key).fixtures.map { it.targetKey } }.getOrDefault(emptyList())
    }
    keys + keys.flatMap { cellsOf(fixtures, it) }
}

private fun cellsOf(fixtures: Fixtures, key: String): List<String> =
    (runCatching { fixtures.untypedFixture(key) }.getOrNull() as? MultiElementFixture<*>)?.elements?.map { it.elementKey }.orEmpty()

/**
 * [stack]'s rig read (§3.2). [show] is the running show when it runs [rig]'s project; without it every
 * column answers its stored target alone and no cue answers a cell. [only] narrows the entries, and so
 * the cooks, to those cues'. Inside a transaction.
 */
internal fun stackRigRead(state: State, stack: DaoCueStack, rig: RigScope, show: Show?, only: Set<Int>? = null): TimelineRigDto {
    val rigLoaded = show != null
    val stored = storedColumns(stack, rig)
    val fixtures = show?.fixtures
    val models = stored.map { column -> column to headsOf(column, rig, fixtures) }
    val columns = models.map { (column, heads) ->
        val ref = column.toRefDto(rig)
        val type = column.patch?.fixtureTypeKey
        TimelineRigColumnDto(
            id = ref.id,
            targetType = ref.targetType,
            targetKey = ref.targetKey,
            name = ref.name,
            showHeads = ref.showHeads,
            hidden = ref.hidden,
            typeKey = type,
            typeName = type?.let(::typeNameOf),
            heads = heads.map { TimelineRigHeadDto(it.key, it.name, it.typeKey, it.typeKey?.let(::typeNameOf)) },
        )
    }
    val entries = entriesOf(stack).filter { !it.isMarker && it.cueId != null && (only == null || it.cueId in only) }
    if (show == null || fixtures == null || entries.isEmpty() || models.all { it.first.hidden }) {
        return TimelineRigDto(stack.id.value, rigLoaded, columns, entries.map { TimelineRigEntryDto(it.id.value, it.cueId!!, emptyList()) })
    }
    val cueIds = entries.map { it.cueId!! }.toSet()
    val applyData = buildCueApplyDataForCues(cueIds)
    val intensity = HeadIntensity.classify(fixtures)
    val reader = RigCellReader(fixtures, intensity, rig.projectId)
    val master1Uuid = speedMastersOf(stack.project).firstOrNull()?.uuid
    val cells = HashMap<Int, List<TimelineRigCellDto>>()
    return TimelineRigDto(
        stackId = stack.id.value,
        rigLoaded = true,
        columns = columns,
        entries = entries.map { entry ->
            val cueId = entry.cueId!!
            TimelineRigEntryDto(
                entryId = entry.id.value,
                cueId = cueId,
                cells = cells.getOrPut(cueId) {
                    val data = applyData[cueId] ?: return@getOrPut emptyList()
                    val cook = rigCueCook(state, cueId, data, show, master1Uuid)
                    models.mapNotNull { (column, heads) -> if (column.hidden) null else reader.cell(column, heads, cook) }
                },
            )
        },
    )
}

private fun typeNameOf(typeKey: String): String? =
    uk.me.cormack.lighting7.fixture.FixtureTypeRegistry.typeInfoForKey(typeKey)?.let { "${it.manufacturer} ${it.model}".trim() }

/**
 * A column's display heads: a multi-head fixture's cells (each with its parent's rows), a single-head
 * fixture itself, a group's members in the show's order (each with its cells' rows). Off the running
 * rig a fixture has no cells to read, so it is its own one head.
 */
private fun headsOf(column: StoredRigColumn, rig: RigScope, fixtures: Fixtures?): List<RigHead> {
    val patch = column.patch
    if (patch != null) {
        val live = fixtures?.let { runCatching { it.untypedFixture(patch.key) }.getOrNull() }
        val cells = (live as? MultiElementFixture<*>)?.elements.orEmpty()
        if (cells.isEmpty()) return listOf(RigHead(patch.key, rig.nameOf(patch), patch.fixtureTypeKey, patch.key, listOf(patch.key)))
        return cells.map { RigHead(it.elementKey, it.displayName, null, it.elementKey, listOf(it.elementKey, patch.key)) }
    }
    return rig.members(column.group!!).map { member ->
        val p = member.fixturePatch
        val cells = fixtures?.let { cellsOf(it, p.key) }.orEmpty()
        RigHead(p.key, rig.nameOf(p), p.fixtureTypeKey, p.key, listOf(p.key) + cells)
    }
}

/** One cooked (head, attribute) placed in a head: [rel] says where — the head itself, a cell of it, or its parent. */
private class Placed(val rel: String, val row: CueAssignmentResolver.Assignment, val source: RigSource) {
    val family: AttributeFamily get() = if (row.attribute.equals("position", ignoreCase = true)) AttributeFamily.POSITION else row.category.family()
    val text: String get() = "$rel|${row.attribute}=${row.value.serialize()}"
}

/** Reads the cells: each Look and palette name once, each fixture's attributes once. */
private class RigCellReader(
    private val fixtures: Fixtures,
    private val intensity: Map<String, HeadIntensity>,
    private val projectId: org.jetbrains.exposed.v1.core.dao.id.EntityID<Int>,
) {
    private val paletteNames = HashMap<UUID, String?>()
    private val fixtureNames = HashMap<String, String>()

    private fun paletteName(uuid: UUID): String? = paletteNames.getOrPut(uuid) { paletteInProject(projectId, uuid)?.name }

    private fun fixtureName(key: String): String = fixtureNames.getOrPut(key) {
        runCatching { fixtures.untypedGroupableFixture(key).displayName }.getOrDefault(key)
    }

    private fun sourceOf(column: StoredRigColumn, row: CueAssignmentResolver.Assignment): RigSource {
        row.layerWinner?.let { return RigSource(it.source.kind.name, it.source.name) }
        val from = row.sourceTarget ?: TargetRef.Fixture(row.targetKey)
        val target = column.target
        return when (from) {
            is TargetRef.Group -> if (target == from) RigSource(SOURCE_OWN) else RigSource(SOURCE_GROUP, from.key)
            is TargetRef.Fixture -> when {
                target is TargetRef.Fixture && (from.key == target.key || from.key.startsWith("${target.key}.")) -> RigSource(SOURCE_OWN)
                else -> RigSource(SOURCE_MEMBER, fixtureName(from.key))
            }
        }
    }

    private fun placed(column: StoredRigColumn, head: RigHead, cook: RigCueCook): List<Placed> = head.rowKeys.flatMap { key ->
        val rel = when {
            key == head.base -> ""
            key.startsWith(head.base) -> key.removePrefix(head.base)
            else -> "^"
        }
        cook.rows[key].orEmpty().map { Placed(rel, it, sourceOf(column, it)) }
    }

    fun cell(column: StoredRigColumn, heads: List<RigHead>, cook: RigCueCook): TimelineRigCellDto? {
        val byHead = heads.map { it to placed(column, it, cook) }
        val reachKeys = heads.flatMapTo(HashSet()) { it.rowKeys }
        val target = column.target
        val fx = cook.fx.filter { it.heads.any(reachKeys::contains) }.map {
            TimelineRigFxDto(it.fxType, it.attribute, exact = it.targets == FxTargetsRef.Single(target), via = it.via, settings = it.settings)
        }.distinct().sortedWith(compareBy({ it.fxType }, { it.attribute.orEmpty() }, { !it.exact }, { it.settings.toString() }))
        if (byHead.all { it.second.isEmpty() } && fx.isEmpty()) return null

        val families = FAMILY_ORDER.mapNotNull { family ->
            val per = byHead.map { (head, rows) -> head to rows.filter { it.family == family } }
            if (per.all { it.second.isEmpty() }) null else family(family, per)
        }
        val levels = byHead.mapNotNull { (head, rows) -> levelOf(head, rows) }
        val headCells = if (!column.row.showHeads) emptyList() else byHead.map { (head, rows) ->
            val level = levelOf(head, rows)
            TimelineRigHeadCellDto(
                key = head.key,
                level = level,
                colour = colourOf(head, rows)?.first,
                dark = level == 0,
                signature = signatureOf(rows),
            )
        }
        return TimelineRigCellDto(
            columnId = column.row.uuid.toString(),
            own = byHead.any { (_, rows) -> rows.any { it.source.own } },
            uniform = byHead.map { signatureOf(it.second) }.distinct().size <= 1,
            dark = levels.isNotEmpty() && levels.all { it == 0 },
            signature = (families.map { "${it.family}:${it.signature}" } + fx.map { "fx:${it.fxType}:${it.attribute}:${it.exact}:${it.settings}" }).joinToString("\n"),
            families = families,
            fx = fx,
            heads = headCells,
        )
    }

    private fun family(family: AttributeFamily, per: List<Pair<RigHead, List<Placed>>>): TimelineRigFamilyDto {
        val all = per.flatMap { it.second }
        val signatures = per.map { signatureOf(it.second) }
        val source = all.groupingBy { it.source }.eachCount().maxBy { it.value }.key
        val references = all.map { it.row.reference }.distinct()
        val reference = references.singleOrNull()?.let(::paletteName)
        val levels = if (family == AttributeFamily.INTENSITY) per.mapNotNull { (head, rows) -> levelOf(head, rows) } else emptyList()
        val colours = if (family == AttributeFamily.COLOUR) per.mapNotNull { (head, rows) -> colourOf(head, rows) } else emptyList()
        val attributes = all.map { it.row.attribute }.distinct().sorted()
        val controls = if (family == AttributeFamily.BEAM) controlsOf(all) else emptyList()
        val label = when (family) {
            AttributeFamily.COLOUR -> colours.mapNotNull { it.second }.distinct().singleOrNull()
            AttributeFamily.POSITION -> reference ?: "set"
            AttributeFamily.BEAM -> beamLabel(all, controls)
            AttributeFamily.INTENSITY -> null
        }
        return TimelineRigFamilyDto(
            family = family.name,
            signature = signatures.joinToString(";"),
            uniform = signatures.distinct().size == 1,
            own = all.all { it.source.own },
            source = TimelineRigSourceDto(source.kind, source.name),
            reference = reference,
            level = levels.minOrNull(),
            levelMax = levels.maxOrNull()?.takeIf { it != levels.minOrNull() },
            colours = colours.map { it.first }.distinct().take(MAX_COLOURS),
            label = label,
            attributes = attributes,
            controls = controls,
        )
    }

    /** [placed]'s declared attribute on its own head; null for a name the head no longer has. */
    private fun declaredOf(placed: Placed): Fixture.Attribute? {
        val fixture = runCatching { fixtures.untypedGroupableFixture(placed.row.targetKey) }.getOrNull() ?: return null
        return FixtureAttributeCatalogue.of(fixture::class).byName[canonicalAttributeName(placed.row.attribute)]
    }

    /** The controls [rows] set, each once by name with its value over the heads: fog first, then by name. */
    private fun controlsOf(rows: List<Placed>): List<TimelineRigControlDto> = rows
        .mapNotNull { placed -> declaredOf(placed)?.takeIf { it.isControl() }?.let { it to placed } }
        .groupBy { (declared, _) -> declared.name to declared.displayName }
        .entries
        .sortedWith(compareBy({ it.value.first().first.category != AttributeCategory.ATMOSPHERE }, { it.key.second }))
        .map { (key, set) -> TimelineRigControlDto(key.first, key.second, controlValue(set.map { it.second })) }

    /** A level as a percentage, a range where the heads differ; a step by its option's name, else *Mixed*. */
    private fun controlValue(rows: List<Placed>): String {
        val options = rows.map(::optionOf).distinct()
        if (options.any { it != null }) return options.singleOrNull() ?: "Mixed"
        val percents = rows.mapNotNull { (it.row.value as? AttributeValue.Slider)?.value ?: (it.row.value as? AttributeValue.Setting)?.channelValue }
            .map { (it.toInt() * 100 / 255.0).roundToInt() }
        val low = percents.minOrNull() ?: return "set"
        val high = percents.max()
        return if (low == high) "$low%" else "$low–$high%"
    }

    /** The name of the option whose band, running from its level to the next option's, holds the row's level. */
    private fun optionOf(placed: Placed): String? {
        val level = (placed.row.value as? AttributeValue.Setting)?.channelValue ?: return null
        val fixture = runCatching { fixtures.untypedGroupableFixture(placed.row.targetKey) }.getOrNull() ?: return null
        val setting = AttributeChannelWriter.resolveAttribute(fixture, canonicalAttributeName(placed.row.attribute))?.value as? DmxFixtureSetting<*> ?: return null
        return (setting.sortedValues.lastOrNull { it.level <= level } ?: setting.sortedValues.first()).displayName
    }

    /** What a Beam cell sets: each control by name and value, then the other attributes by name. */
    private fun beamLabel(rows: List<Placed>, controls: List<TimelineRigControlDto>): String {
        val others = rows.mapNotNull { placed ->
            val declared = declaredOf(placed)
            if (declared?.isControl() == true) null else declared?.displayName ?: placed.row.attribute
        }
        return (controls.map { "${it.name} ${it.value}" } + others.distinct().sorted()).joinToString(", ")
    }

    /**
     * [head]'s level as the cue sets it, `0..255`: its own dimmer, else its parent's or its cells'
     * highest; on a dimmerless head its colour mix's highest emitter. Null where the cue sets none.
     */
    private fun levelOf(head: RigHead, rows: List<Placed>): Int? {
        val dimmers = rows.filter { it.row.category == AttributeCategory.DIMMER }
        val own = dimmers.filter { it.rel == "" }.ifEmpty { dimmers }
        own.mapNotNull { (it.row.value as? AttributeValue.Slider)?.value?.toInt() }.maxOrNull()?.let { return it }
        if (intensity[head.key]?.colourIsIntensity != true) return null
        val colour = rows.firstNotNullOfOrNull { it.row.value as? AttributeValue.Colour }?.value ?: return null
        return maxOf(colour.color.red, colour.color.green, colour.color.blue, colour.white.toInt(), colour.amber.toInt())
    }

    /** [head]'s colour as `#rrggbb` and, for a wheel slot, its name: a mixed colour first, else a wheel's preview. */
    private fun colourOf(head: RigHead, rows: List<Placed>): Pair<String, String?>? {
        val colours = rows.filter { it.family == AttributeFamily.COLOUR }.sortedBy { it.rel.isNotEmpty() }
        colours.firstNotNullOfOrNull { it.row.value as? AttributeValue.Colour }?.let { return it.value.color.toHexString() to null }
        for (placed in colours) {
            val level = (placed.row.value as? AttributeValue.Setting)?.channelValue
                ?: (placed.row.value as? AttributeValue.Slider)?.value
                ?: continue
            val fixture = runCatching { fixtures.untypedGroupableFixture(placed.row.targetKey) }.getOrNull() ?: continue
            val slot = wheelSlot(fixture, placed.row.attribute, level) ?: continue
            return (slot.colourPreview ?: continue) to slotName(slot.name)
        }
        return null
    }

    private fun wheelSlot(fixture: GroupableFixture, attribute: String, level: UByte): DmxFixtureColourSettingValue? {
        val setting = AttributeChannelWriter.resolveAttribute(fixture, canonicalAttributeName(attribute))?.value as? DmxFixtureSetting<*> ?: return null
        return setting.valueForLevel(level) as? DmxFixtureColourSettingValue
    }

    private fun slotName(name: String): String =
        name.lowercase().split('_').filter { it.isNotEmpty() }.joinToString(" ").replaceFirstChar { it.uppercase() }

    private fun signatureOf(rows: List<Placed>): String = rows.map { it.text }.sorted().joinToString(",")

    companion object {
        val FAMILY_ORDER = listOf(AttributeFamily.INTENSITY, AttributeFamily.COLOUR, AttributeFamily.POSITION, AttributeFamily.BEAM)
        const val MAX_COLOURS = 4
    }
}

// ─── Resources and DTOs ─────────────────────────────────────────────────────────────────────────

@Resource("/rig-columns")
internal data class CueStackRigColumnsResource(val parent: CueStackTimelineResource)

@Resource("/rig")
internal data class CueStackTimelineRigResource(val parent: CueStackTimelineResource)

@Serializable
internal data class TimelineRigColumnsRequest(val columns: List<TimelineRigColumnWriteDto>)

/** One column of a write: [id] for a stored column, none for a new one. */
@Serializable
internal data class TimelineRigColumnWriteDto(
    val id: String? = null,
    val targetType: String,
    val targetKey: String,
    val showHeads: Boolean = false,
)

@Serializable
internal data class TimelineRigColumnsDto(val stackId: Int, val columns: List<TimelineRigColumnRefDto>)

@Serializable
internal data class TimelineRigColumnRefDto(
    val id: String,
    /** `fixture` or `group`. */
    val targetType: String,
    /** A fixture's key or a group's name. */
    val targetKey: String,
    val name: String,
    val showHeads: Boolean = false,
    /** The show hides the venue record it names: kept, drawing no cells. */
    val hidden: Boolean = false,
)

@Serializable
internal data class TimelineRigRefusal(val error: String, val code: String, val problems: List<String>)

/** `GET …/timeline/rig`. */
@Serializable
internal data class TimelineRigDto(
    val stackId: Int,
    /** False off the current project: columns answer their targets, and no cue a cell. */
    val rigLoaded: Boolean,
    val columns: List<TimelineRigColumnDto>,
    /** Every cue entry in list order, markers left out. */
    val entries: List<TimelineRigEntryDto>,
)

@Serializable
internal data class TimelineRigColumnDto(
    val id: String,
    val targetType: String,
    val targetKey: String,
    val name: String,
    val showHeads: Boolean = false,
    val hidden: Boolean = false,
    /** A fixture column's fixture type; null for a group. */
    val typeKey: String? = null,
    val typeName: String? = null,
    /** A multi-head fixture's cells, a single-head fixture itself, a group's members in the show's order. */
    val heads: List<TimelineRigHeadDto> = emptyList(),
)

@Serializable
internal data class TimelineRigHeadDto(val key: String, val name: String, val typeKey: String? = null, val typeName: String? = null)

/** One cue entry's cells; a column the cue lands nothing on and no FX reaches is absent. */
@Serializable
internal data class TimelineRigEntryDto(val entryId: Int, val cueId: Int, val cells: List<TimelineRigCellDto>)

@Serializable
internal data class TimelineRigCellDto(
    val columnId: String,
    /** The cue holds a row for exactly this target — a group's own row, a fixture's or one of its cells'. */
    val own: Boolean,
    /** Every head lands the same state. */
    val uniform: Boolean,
    /** The cue sets a level and every head's is 0. */
    val dark: Boolean,
    /** Equal to a neighbour's exactly when the two cells land the same state (D8). */
    val signature: String,
    /** Intensity, Colour, Position, Beam, each where the cue sets any of it. */
    val families: List<TimelineRigFamilyDto>,
    /** Every FX reaching a head, marked exact-target or not. */
    val fx: List<TimelineRigFxDto> = emptyList(),
    /** With `showHeads`, a cell per head, in the column's head order. */
    val heads: List<TimelineRigHeadCellDto> = emptyList(),
)

@Serializable
internal data class TimelineRigFamilyDto(
    /** An `AttributeFamily` name. */
    val family: String,
    /** This family's state: equal for two cells exactly when it lands the same. */
    val signature: String,
    val uniform: Boolean,
    /** Every value of it is from the column's own rows. */
    val own: Boolean,
    /** Where most of it comes from. */
    val source: TimelineRigSourceDto,
    /** The palette every value of it is a `pal:` reference to, by name. */
    val reference: String? = null,
    /** Intensity: the lowest head's level, `0..255`, and the highest where they differ. */
    val level: Int? = null,
    val levelMax: Int? = null,
    /** Colour: each distinct head colour as `#rrggbb`, at most four. */
    val colours: List<String> = emptyList(),
    /** A wheel slot's name, a position's palette name or `set`, the beam attributes set, by name. */
    val label: String? = null,
    val attributes: List<String> = emptyList(),
    /** Beam: each control the cue sets, a fog machine's output first. */
    val controls: List<TimelineRigControlDto> = emptyList(),
)

/** One control a cue sets: `fog`, *Fog*, *100%* — a level or its range over the heads, or a step's option. */
@Serializable
internal data class TimelineRigControlDto(val attribute: String, val name: String, val value: String)

/** `OWN`, `GROUP` (another group's row), `MEMBER` (a member's own row, on a group), `LOOK` or `PALETTE` (a layer), named. */
@Serializable
internal data class TimelineRigSourceDto(val kind: String, val name: String? = null)

@Serializable
internal data class TimelineRigFxDto(
    val fxType: String,
    val attribute: String?,
    val exact: Boolean,
    val via: String? = null,
    /** As the FX column compares them: two runs differ in a cell's signature exactly when these do. */
    val settings: TimelineFxSettingsDto,
)

@Serializable
internal data class TimelineRigHeadCellDto(val key: String, val level: Int?, val colour: String?, val dark: Boolean, val signature: String)
