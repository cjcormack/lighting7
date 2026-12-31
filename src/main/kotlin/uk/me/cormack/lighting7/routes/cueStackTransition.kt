package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.resources.get
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.CookedCues
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.BundleRole
import uk.me.cormack.lighting7.fx.CueCrossings
import uk.me.cormack.lighting7.fx.CueEntryRef
import uk.me.cormack.lighting7.fx.ExtendedColour
import uk.me.cormack.lighting7.fx.FxChange
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.HeadIntensity
import uk.me.cormack.lighting7.fx.MoveInDarkPlanner
import uk.me.cormack.lighting7.fx.StrobeStep
import uk.me.cormack.lighting7.fx.TransitionPlan
import uk.me.cormack.lighting7.fx.anyCueMovesOnItsOwn
import uk.me.cormack.lighting7.fx.crossColours
import uk.me.cormack.lighting7.fx.cueGoLabel
import uk.me.cormack.lighting7.fx.entryAbove
import uk.me.cormack.lighting7.fx.fadesAlone
import uk.me.cormack.lighting7.fx.lights
import uk.me.cormack.lighting7.fx.stackTransitions
import uk.me.cormack.lighting7.fx.transitionSeed
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.entriesOf
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.models.sceneryStateObject
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.state.State
import kotlin.math.roundToInt

/**
 * `GET …/cue-stacks/{sid}/transition?entryId=&fromEntryId=`: what a GO to one entry of a stack does and when,
 * from the entry above it or another chosen. Both cues are cooked alone on the running rig, as the Timeline's rig
 * read cooks them, and timed by [TransitionPlan], as a GO is. Off the current project it answers
 * `rigLoaded: false` with the stored lanes and nothing they move.
 */
internal fun Route.routeApiRestCueStackTransition(state: State) {
    get<CueStackTransitionResource> { resource ->
        withProject(state, resource.parent.parent.projectId) { project ->
            val read = transaction(state.database) { cueTransitionOf(state, project, resource.parent.stackId, resource.entryId, resource.fromEntryId) }
            if (read == null) call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack or entry not found"))
            else call.respond(read)
        }
    }
}

/** The two entries of [stack] a transition goes between, [from] null where it goes from nothing. [entries] are the stack's cue entries. */
internal class TransitionEnds(val stack: DaoCueStack, val entries: List<DaoCueStackEntry>, val from: DaoCueStackEntry?, val to: DaoCueStackEntry)

/**
 * The ends of a GO to [entryId] of [stackId] from [fromEntryId], else from the entry above it; null where the
 * stack lacks either. Must run inside a transaction.
 */
internal fun transitionEndsOf(project: DaoProject, stackId: Int, entryId: Int, fromEntryId: Int?): TransitionEnds? {
    val stack = stackOf(project, stackId) ?: return null
    val entries = entriesOf(stack).filter { !it.isMarker && it.cueId != null }
    val to = entries.firstOrNull { it.id.value == entryId } ?: return null
    val ordered = entries.map { CueEntryRef(it.id.value, it.cueId!!) }
    val fromId = fromEntryId ?: entryAbove(ordered, entries.indexOf(to), stack.loop)?.entryId
    val from = fromId?.let { id -> entries.firstOrNull { it.id.value == id } ?: return null }
    return TransitionEnds(stack, entries, from, to)
}

/** What a GO between [transitionEndsOf]'s ends does; null where there are none. Must run inside a transaction. */
internal fun cueTransitionOf(state: State, project: DaoProject, stackId: Int, entryId: Int, fromEntryId: Int?): CueTransitionDto? {
    val show = state.show
    val ends = transitionEndsOf(project, stackId, entryId, fromEntryId) ?: return null
    return TransitionReader(state, show.takeIf { it.project.id == project.id }, ends.stack, ends.entries, ends.from, ends.to).read()
}

/** How many steps a colour's path is sampled in, evenly over the fade's progress. */
private const val COLOUR_STEPS = 16
private const val MAX_PATHS = 4

/** [show] is null where the stack's project is not the running one. Must be made, and read, inside one transaction. */
private class TransitionReader(
    private val state: State,
    private val show: Show?,
    private val stack: DaoCueStack,
    private val entries: List<DaoCueStackEntry>,
    private val from: DaoCueStackEntry?,
    private val to: DaoCueStackEntry,
) {
    private val cue = to.cue!!
    private val lanes: List<TransitionLaneDto> = cue.transition
    private val fadeMs = cue.fadeDuration?.toMillis() ?: 0L
    private val curve = EasingCurve.ofStored(cue.fadeCurve)

    fun read(): CueTransitionDto {
        val reading = show?.let(::Rig)
        val times = reading?.reading ?: TransitionPlan.read(lanes, fadeMs, curve, TransitionPlan.Change(emptyList(), emptyList()), NO_RIG, cue.transitionSeed)
        return CueTransitionDto(
            stackId = stack.id.value,
            entryId = to.id.value,
            cueId = cue.id.value,
            fromEntryId = from?.id?.value,
            rigLoaded = show != null,
            fadeMs = fadeMs,
            curve = curve,
            lengthMs = times.lengthMs.takeIf { show != null || !TransitionPlan.plays(lanes) },
            followMs = to.autoAdvanceDelay?.toMillis()?.takeIf { to.autoAdvance },
            kinds = TransitionKind.entries.map { kind ->
                TransitionKindDto(
                    kind = kind,
                    own = lanes.any { it.kind == kind && it.target == null },
                    times = times.times(kind).toDto(),
                    steps = reading?.stepsOf(kind).orEmpty(),
                    rows = when {
                        reading == null -> lanes.filter { it.kind == kind && it.target != null }.map { lane ->
                            TransitionRowDto(lane.target!!, lane.target.key, own = true, times = times.times(kind, lane.target).toDto())
                        }
                        kind == TransitionKind.FX_IN -> reading.fxRowsOf(kind, reading.fx.arriving)
                        kind == TransitionKind.FX_OUT -> reading.fxRowsOf(kind, reading.fx.leaving)
                        else -> reading.rowsOf(kind)
                    },
                )
            },
            runsOn = reading?.run { fxOf(fx.shared) }.orEmpty(),
            scenery = if (show == null) emptyList() else state.sceneryService.movesOf(stack, from?.id?.value, to.id.value).map {
                TransitionSceneryDto(it.element.uuid.toString(), it.element.name, sceneryStateObject(it.from), sceneryStateObject(it.to), it.durationMs)
            },
            dark = reading?.dark.orEmpty(),
        )
    }

    /** What the two cues do on the running [show]'s rig. */
    private inner class Rig(private val show: Show) {
        private val fixtures: Fixtures = show.fixtures
        private val rig = TransitionPlan.Rig.of(fixtures)
        private val values = RowValueReader(fixtures, stack.project.id)
        private val order = fixtures.fixtures.withIndex().associate { (index, fixture) -> fixture.key to index }
        private val ordered = entries.map { CueEntryRef(it.id.value, it.cueId!!) }
        private val movesInDark = stack.moveInDarkSettings.on || anyCueMovesOnItsOwn(ordered.map { it.cueId })
        private val cooked = CookedCues(
            state,
            if (movesInDark) ordered.mapTo(HashSet()) { it.cueId } else setOfNotNull(from?.cueId, to.cueId),
            stack.moveInDarkSettings,
        )

        val fx: FxChange = cooked.fxChange(from?.cueId, to.cueId!!)
        val reading: TransitionPlan.Reading = TransitionPlan.read(lanes, fadeMs, curve, cooked.change(from?.cueId, to.cueId!!, fx), rig, cue.transitionSeed)

        private val intensity: Map<String, HeadIntensity> get() = cooked.intensity

        private val staticPlan: List<MoveInDarkPlanner.StaticEntry> by lazy {
            val byEntry = entries.associateBy { it.id.value }
            val lengths by lazy { stackTransitions(state, ordered, stack.loop, entries.associate { it.cueId!! to it.cue!! }, stack.moveInDarkSettings) }
            MoveInDarkPlanner.staticPlan(
                MoveInDarkPlanner.StaticInput(
                    settings = stack.moveInDarkSettings,
                    ordered = ordered,
                    loop = stack.loop,
                    heads = intensity,
                    content = cooked::contentOf,
                    followMs = { id -> byEntry.getValue(id).let { entry -> entry.autoAdvanceDelay?.toMillis()?.takeIf { entry.autoAdvance } } },
                    fadeMs = { id -> lengths[id]?.lengthMs ?: byEntry.getValue(id).cue!!.fadeDuration?.toMillis() ?: 0L },
                ),
            )
        }

        // ─── Move in dark ────────────────────────────────────────────────────────────────────

        /** Attributes a dark head already has when the GO comes, by head. */
        private val inPlace: Map<String, Set<String>>

        /** Attributes the GO puts on a dark head at once, by head. */
        private val caughtUp: Map<String, Set<String>>
        val dark: List<TransitionDarkDto>

        init {
            var set: Map<String, Set<String>> = emptyMap()
            var landed: Map<String, Set<String>> = emptyMap()
            var spans: List<TransitionDarkDto> = emptyList()
            if (movesInDark) {
                fun planFrom(live: DaoCueStackEntry) = MoveInDarkPlanner.plan(
                    MoveInDarkPlanner.Input(
                        stack.moveInDarkSettings,
                        ordered,
                        live.id.value,
                        next = ordered.getOrNull(entries.indexOf(live) + 1) ?: ordered.first().takeIf { stack.loop },
                        stack.loop,
                        intensity,
                        cooked::contentOf,
                    ),
                )
                val litBefore = from?.let { MoveInDarkPlanner.litHeads(cooked.contentOf(it.cueId!!), intensity) }.orEmpty()
                val litAfter = MoveInDarkPlanner.litHeads(cooked.contentOf(to.cueId!!), intensity)
                val darkBefore = cooked.darkIn(from?.cueId)
                val before = from?.let(::planFrom).orEmpty().filterKeys { it in darkBefore }
                val after = planFrom(to).filterKeys { it !in litAfter }
                    // One already dark has made a move it was to make for the same entry.
                    .filter { (head, move) -> before[head]?.targetEntryId != move.targetEntryId }
                val late = tooQuick()
                set = before.filter { (head, move) -> move.targetEntryId == to.id.value && head !in late }
                    .mapValues { (_, move) -> move.rows.mapTo(HashSet()) { it.attribute } }
                landed = cooked.landed(from?.cueId, to.cueId!!)
                val changed = reading.changed.groupBy { it.target to it.attribute }
                fun darkAt(head: String): Long {
                    if (head !in litBefore) return 0
                    val levels = intensity.getValue(head).levelAttributes.flatMap { changed[it.targetKey to it.attribute].orEmpty() }
                    return levels.maxOfOrNull { it.times.slot.endMs } ?: fadeMs
                }
                spans = after.values.groupBy { move ->
                    DarkSpan(darkAt(move.head) + move.delay.toMillis(), move.time.toMillis(), move.targetEntryId, move.rows.mapTo(sortedSetOf()) { MoveInDarkPlanner.familyOf(it) }, move.head in tooQuick(move.targetEntryId))
                }.map { (span, moves) ->
                    val target = entries.first { it.id.value == span.entryId }
                    TransitionDarkDto(
                        heads = moves.map { nameOf(it.head) },
                        families = span.families.map { it.name },
                        startMs = span.startMs,
                        timeMs = span.timeMs,
                        forEntryId = span.entryId,
                        forLabel = cueGoLabel(target, target.cue!!),
                        tooQuick = span.tooQuick,
                    )
                }.sortedBy { it.startMs }
            }
            inPlace = set
            caughtUp = landed
            dark = spans
        }

        /** The heads a follow out of the entry above gives no time to move in the dark. */
        private fun tooQuick(): Set<String> {
            if (from == null || !from.autoAdvance || from.autoAdvanceDelay == null) return emptySet()
            if (entryAbove(ordered, entries.indexOf(to), stack.loop)?.entryId != from.id.value) return emptySet()
            return tooQuick(to.id.value)
        }

        /** The heads a follow gives no time to move in the dark for [entryId], as the stack's list is stored. */
        private fun tooQuick(entryId: Int): Set<String> = staticPlan.first { it.entryId == entryId }.live
            .filter { it.reason == MoveInDarkPlanner.LiveReason.TOO_QUICK }.mapTo(HashSet()) { it.head }

        // ─── Effects ─────────────────────────────────────────────────────────────────────────

        fun fxOf(effects: List<FxInstance>): List<TransitionFxDto> = effects.map { effect ->
            TransitionFxDto(
                name = show.fxRegistry.getRegistration(effect.fxTypeId)?.name ?: effect.fxTypeId,
                on = effect.target.targetRef.let { FxTargetsRef.ofOrNull(it.discriminator, it.targetKey) }?.items.orEmpty().joinToString(", ") { nameOf(it) },
            )
        }.distinct()

        /** [effects] by the target whose lanes each goes by, with every target that has a lane of its own. */
        fun fxRowsOf(kind: TransitionKind, effects: List<FxInstance>): List<TransitionRowDto> {
            val byTarget = effects.groupBy { reading.effect(it.target.targetRef, kind).target }
            val own = lanes.filter { it.kind == kind }.mapNotNull { it.target }
            return (byTarget.keys + own).map { target ->
                TransitionRowDto(
                    target = target,
                    name = nameOf(target),
                    missing = !fixtures.hasTarget(target),
                    own = target in own,
                    times = reading.times(kind, target).toDto(),
                    fx = fxOf(byTarget[target].orEmpty()),
                )
            }
        }

        private fun nameOf(target: CueTargetDto): String = if (target.type == "group") target.key else nameOf(target.key)

        private fun nameOf(target: TargetRef): String = if (target is TargetRef.Group) target.key else nameOf(target.key)

        private fun nameOf(key: String): String = runCatching { fixtures.untypedGroupableFixture(key) }.getOrNull()?.displayName ?: key

        // ─── Rows ────────────────────────────────────────────────────────────────────────────

        fun rowsOf(kind: TransitionKind): List<TransitionRowDto> {
            val own = lanes.filter { it.kind == kind && it.target != null }
            val left = unitsOf(kind, own).associateByTo(LinkedHashMap()) { it.key }
            val rows = ArrayList<Pair<Int, TransitionRowDto>>()
            fun addGroup(group: String, laned: Boolean, heads: List<Head>) {
                heads.forEach { left.remove(it.key) }
                rows += (heads.minOfOrNull { orderOf(it.key) } ?: Int.MAX_VALUE) to groupRow(kind, group, laned, heads)
            }
            // The later of two groups' lanes has a head in both.
            for (lane in own.asReversed()) {
                val group = lane.target!!.takeIf { it.type == "group" }?.key ?: continue
                addGroup(group, true, left.values.filter { it.isIn(group) })
            }
            for ((group, _) in left.values.groupBy { it.setBy }.entries.filter { it.value.size > 1 }.sortedByDescending { it.value.size }) {
                group ?: continue
                val heads = left.values.filter { it.isIn(group) }
                if (heads.size > 1) addGroup(group, false, heads)
            }
            val groups = fixtures.groups.map { it.name to fixturesOf(it.name) }.filter { it.second.size > 1 }
            for ((group, members) in groups.sortedWith(compareBy({ -it.second.size }, { it.first }))) {
                val heads = members.map { left[it] ?: return@map null }
                val first = heads.first() ?: continue
                if (heads.all { it != null && !it.laned && it.agrees(first) }) addGroup(group, false, heads.filterNotNull())
            }
            for (head in left.values.toList()) rows += orderOf(head.key) to headRow(head)
            fun targetsOf(row: TransitionRowDto): List<CueTargetDto> = row.rows.flatMap(::targetsOf) + row.target
            val drawn = rows.flatMapTo(HashSet()) { (_, row) -> targetsOf(row) }
            for (lane in own) {
                val target = lane.target!!
                if (target in drawn) continue
                rows += orderOf(target.key) to TransitionRowDto(target, nameOf(target.key), !fixtures.hasTarget(target), true, reading.times(kind, target).toDto())
            }
            return rows.sortedBy { it.first }.map { it.second }
        }

        private fun orderOf(key: String): Int = order[fixtureOf(key)] ?: Int.MAX_VALUE

        private fun fixtureOf(key: String): String = rig.parentOf(key) ?: key

        /** [group]'s fixtures, one for all its cells. */
        private fun fixturesOf(group: String): Set<String> = rig.membersOf(group).mapTo(LinkedHashSet(), ::fixtureOf)

        /**
         * A fixture, or a cell its lanes time apart from the rest, and what changes on it. A fixture with a lane of its own
         * holds its cells timed [apart] from that.
         */
        private inner class Head(
            val key: String,
            val laned: Boolean,
            val times: TransitionTimesDto,
            changed: List<TransitionPlan.Changed>,
            val apart: List<Head> = emptyList(),
        ) {
            val changes: List<TransitionChangeDto> =
                if (changed.isEmpty()) mergedOf(apart)
                else changed.groupBy { it.attribute }.values.mapNotNull { same -> merged(same.mapNotNull(::changeOf)) }
            private val all: List<TransitionPlan.Changed> = changed + apart.flatMap { it.all }
            private val keys = all.map { it.target }.distinct()

            /** The group whose row in either cue set it. */
            val setBy: String? = all.map { groupOf(it.to) ?: groupOf(it.from) }.distinct().singleOrNull()

            private fun groupOf(row: Assignment?): String? = (row?.sourceTarget as? TargetRef.Group)?.key

            fun isIn(group: String): Boolean = rig.membersOf(group).let { members -> keys.all { it in members || rig.parentOf(it) in members } }

            /** Its place among the heads that start one after another, or each cell's where they differ. */
            val steps: List<Int> by lazy {
                val moving = changed.filter { it.moves && it.times.perHeadMs > 0L }
                moving.map { it.times.step }.distinct().takeIf { it.size <= 1 }
                    ?: moving.distinctBy { it.target }.sortedBy { rig.elementsOf(key).indexOf(it.target) }.map { it.times.step }
            }

            fun agrees(other: Head): Boolean = times == other.times && changes == other.changes
        }

        private fun unitsOf(kind: TransitionKind, own: List<TransitionLaneDto>): List<Head> {
            val changed = reading.changed.filter { it.kind == kind }
            val attributes = changed.groupBy({ it.target }, { it })
            // A colour already carries its bundled emitters, and a position its fine axes.
            fun isPart(c: TransitionPlan.Changed): Boolean = when {
                c.row.bundleRole == BundleRole.EMITTER -> attributes.getValue(c.target).any { it.row.bundleRole == BundleRole.COLOUR }
                kind == TransitionKind.POSITION && !MoveInDarkPlanner.points(c.row) -> attributes.getValue(c.target).any { MoveInDarkPlanner.points(it.row) }
                else -> false
            }
            fun laned(key: String) = own.any { it.target?.type == "fixture" && it.target.key == key }
            fun headOf(key: String, parts: List<TransitionPlan.Changed>) = Head(key, laned(key), parts.first().times.toDto(), parts)
            fun cellsOf(parts: List<TransitionPlan.Changed>) =
                parts.groupBy { it.target }.map { (key, its) -> headOf(key, its) }.filter { it.changes.isNotEmpty() }
            return changed.filterNot(::isPart).groupBy { fixtureOf(it.target) }.flatMap { (fixture, parts) ->
                val together = parts.map { it.times.toDto() }.distinct().size == 1 && parts.none { it.target != fixture && laned(it.target) }
                if (together) return@flatMap listOf(headOf(fixture, parts))
                if (!laned(fixture)) return@flatMap cellsOf(parts)
                val times = reading.times(kind, CueTargetDto("fixture", fixture)).toDto()
                val (with, apart) = parts.partition { it.target == fixture || (!laned(it.target) && it.times.toDto() == times) }
                listOf(Head(fixture, true, times, with, cellsOf(apart)))
            }.filter { it.changes.isNotEmpty() }
        }

        /** The places in [kind]'s own roll of the heads that run when the kind does, in patch order. */
        fun stepsOf(kind: TransitionKind): List<Int> {
            val its = reading.times(kind)
            if (its.perHeadMs == 0L) return emptyList()
            fun runsWithKind(times: TransitionPlan.Times) = times.roll == its.roll &&
                times.lane.startMs == its.lane.startMs && times.lane.timeMs == its.lane.timeMs
            return reading.changed.filter { it.kind == kind && it.moves && runsWithKind(it.times) }
                .distinctBy { fixtureOf(it.target) }.sortedBy { orderOf(it.target) }.map { it.times.step }
        }

        private fun headRow(head: Head): TransitionRowDto = TransitionRowDto(
            target = CueTargetDto("fixture", head.key),
            name = nameOf(head.key),
            own = head.laned,
            times = head.times,
            steps = head.steps,
            changes = head.changes,
            rows = head.apart.map(::headRow),
        )

        /** [group]'s row, saying what most of its [heads] do, with those that do otherwise under it. */
        private fun groupRow(kind: TransitionKind, group: String, laned: Boolean, heads: List<Head>): TransitionRowDto {
            val target = CueTargetDto("group", group)
            val alike = heads.filter { !it.laned }.groupBy { it.times to it.changes }.values.maxByOrNull { it.size }?.takeIf { it.size * 2 > heads.size }
            val times = alike?.first()?.times ?: reading.times(kind, target).toDto()
            val places = rig.membersOf(group).withIndex().associate { (index, key) -> key to index }
            return TransitionRowDto(
                target = target,
                name = group,
                missing = !fixtures.hasTarget(target),
                own = laned,
                times = times,
                steps = (alike ?: heads).filter { it.times == times }.sortedBy { places[it.key] ?: Int.MAX_VALUE }.flatMap { it.steps },
                heads = heads.map { fixtureOf(it.key) }.distinct().size,
                of = fixturesOf(group).size,
                changes = alike?.first()?.changes ?: mergedOf(heads),
                rows = heads.filter { alike == null || it !in alike }.map(::headRow),
            )
        }

        // ─── Values ──────────────────────────────────────────────────────────────────────────

        private val TransitionPlan.Changed.row: Assignment get() = (to ?: from)!!

        private fun changeOf(c: TransitionPlan.Changed): TransitionChangeDto? {
            val row = c.row
            val alone = c.from == null || c.to == null
            val fades = row.fadesAlone && (row.value is AttributeValue.Slider || row.value is AttributeValue.Colour)
            if (alone && fades && !c.moves) return null
            val slot = c.times.lane
            val strobe = if (row.strobe == null) null else strobeChange(c)
            val how = when {
                c.attribute in inPlace[c.target].orEmpty() -> TransitionHow.IN_PLACE
                c.to != null && c.attribute in caughtUp[c.target].orEmpty() -> TransitionHow.AT_GO
                strobe != null -> strobe.how
                alone && fades -> TransitionHow.FADE
                c.from == null -> TransitionHow.AT_GO
                c.to == null -> TransitionHow.AT_END
                steps(c.from, c.to) -> TransitionHow.STEP
                else -> TransitionHow.FADE
            }
            return TransitionChangeDto(
                attribute = c.attribute,
                name = values.declaredOf(row)?.displayName ?: c.attribute.replaceFirstChar { it.uppercase() },
                how = how,
                atMs = when (how) {
                    TransitionHow.STEP -> strobe?.atMs ?: slot.changesMs
                    TransitionHow.AT_GO -> 0
                    TransitionHow.AT_END -> reading.lengthMs
                    TransitionHow.FADE, TransitionHow.IN_PLACE -> null
                },
                from = c.from?.let(::valueOf) ?: if (fades) darkOf(row) else null,
                to = c.to?.let(::valueOf) ?: if (fades) darkOf(row) else null,
                paths = if (how == TransitionHow.FADE) listOfNotNull(pathOf(c.from, c.to, slot.colourPath)) else emptyList(),
            )
        }

        // ─── Strobes ─────────────────────────────────────────────────────────────────────────

        /** The two cues' strobes as a GO's fade steps them, by head and attribute. */
        private val strobes: Map<Pair<String, String>, StrobeStep> by lazy {
            val rows = listOfNotNull(from?.cueId, to.cueId).distinct().flatMap { cooked.cook(it)?.values?.rows.orEmpty() }
            CueAssignmentResolver().cook(rows).targets.flatMap { it.strobes }.associateBy { it.targetKey to it.attribute }
        }

        /** The effects of either cue that light a head. */
        private val levelFx = fx.lights(show.fxEngine, from?.cueId, to.cueId!!)

        /** What a strobe does: the lit side's stands for the whole lane, two lit sides change half way, and one band's speeds blend. */
        private fun strobeChange(c: TransitionPlan.Changed): StrobeChange {
            val slot = c.times.lane
            val halfWay = StrobeChange(TransitionHow.STEP, slot.copy(settingsAt = SettingsAt.HALF).changesMs)
            val step = strobes[c.target to c.attribute] ?: return halfWay
            fun levelAt(progress: Double): Int? {
                val weights = listOfNotNull(from?.cueId?.let { it to 1 - progress }, to.cueId!! to progress).toMap()
                val leaving = setOfNotNull(from?.cueId)
                val crossings = CueCrossings(weights).apply { turn(weights.keys, leaving) }
                return when (val value = step.at(CueAssignmentResolver.FadeWeights(weights, crossings, levelFx = levelFx), emptyMap())) {
                    is AttributeValue.Slider -> value.value.toInt()
                    is AttributeValue.Setting -> value.channelValue.toInt()
                    else -> null
                }
            }
            val early = levelAt(0.25)
            val late = levelAt(0.75)
            val head = c.row.strobe!!
            return when {
                early == late -> StrobeChange(TransitionHow.STEP, if (early == levelAt(1.0)) slot.startMs else slot.endMs)
                !head.setting && early != null && late != null && head.bandOf(early) == head.bandOf(late) -> StrobeChange(TransitionHow.FADE, null)
                else -> halfWay
            }
        }

        private fun steps(from: Assignment, to: Assignment): Boolean {
            val a = from.value as? AttributeValue.Slider
            val b = to.value as? AttributeValue.Slider
            if (a != null && b != null) return to.step?.crosses(a.value.toInt(), b.value.toInt()) == true
            return to.value is AttributeValue.Setting || from.value::class != to.value::class
        }

        private fun valueOf(row: Assignment): TransitionValueDto {
            val palette = row.reference?.let(values::paletteName)
            return when (val value = row.value) {
                is AttributeValue.Slider -> levelOf(value.value.toInt())
                is AttributeValue.Setting -> {
                    val slot = values.wheelSlotOf(row)
                    TransitionValueDto(palette ?: slot?.let { wheelSlotName(it.name) } ?: values.optionOf(row) ?: value.serialize(), colour = slot?.colourPreview)
                }
                is AttributeValue.Colour -> TransitionValueDto(palette ?: value.value.color.run { "#%02X%02X%02X".format(red, green, blue) }, colour = value.serialize())
                is AttributeValue.Position -> TransitionValueDto(palette ?: "Set")
            }
        }

        private fun darkOf(row: Assignment): TransitionValueDto =
            if (row.value is AttributeValue.Colour) TransitionValueDto("Out", colour = ExtendedColour.BLACK.toSerializedString()) else levelOf(0)

        private fun levelOf(level: Int) = TransitionValueDto("${percent(level)}%", level = level)

        private fun percent(level: Int): Int = (level * 100 / 255.0).roundToInt()

        private fun pathOf(from: Assignment?, to: Assignment?, path: ColourPath): List<String>? {
            if (from?.value !is AttributeValue.Colour && to?.value !is AttributeValue.Colour) return null
            fun colourOf(row: Assignment?) = (row?.value as? AttributeValue.Colour)?.value ?: ExtendedColour.BLACK
            return (0..COLOUR_STEPS).map { crossColours(colourOf(from), colourOf(to), it.toDouble() / COLOUR_STEPS, path).toSerializedString() }
        }

        private fun mergedOf(heads: List<Head>): List<TransitionChangeDto> =
            heads.flatMap { it.changes }.groupBy { it.attribute }.values.mapNotNull(::merged)

        /** One attribute's change over several heads: itself where they agree, else the range or *Mixed*. */
        private fun merged(changes: List<TransitionChangeDto>): TransitionChangeDto? {
            val distinct = changes.distinct()
            if (distinct.size <= 1) return distinct.firstOrNull()
            val how = distinct.map { it.how }.distinct().singleOrNull() ?: TransitionHow.FADE.takeIf { how -> distinct.any { it.how == how } } ?: distinct.first().how
            return distinct.first().copy(
                how = how,
                atMs = distinct.filter { it.how == how }.mapNotNull { it.atMs }.minOrNull(),
                from = mergedValue(distinct.map { it.from }),
                to = mergedValue(distinct.map { it.to }),
                paths = distinct.flatMap { it.paths }.distinct().take(MAX_PATHS),
            )
        }

        private fun mergedValue(all: List<TransitionValueDto?>): TransitionValueDto? {
            val distinct = all.distinct()
            if (distinct.size == 1) return distinct.single()
            val levels = distinct.map { it?.level }
            if (levels.any { it == null }) return TransitionValueDto("Mixed")
            val low = levels.minOf { it!! }
            val high = distinct.maxOf { it!!.levelMax ?: it.level!! }
            return TransitionValueDto("${percent(low)}–${percent(high)}%", level = low, levelMax = high)
        }
    }

    private fun TransitionPlan.Times.toDto() = TransitionTimesDto(
        startMs = lane.startMs,
        timeMs = lane.timeMs,
        curve = lane.curve,
        settingsAt = lane.settingsAt,
        perHeadMs = perHeadMs,
        order = orderName,
        colourPath = lane.colourPath,
        startFrom = start?.let { TransitionSourceDto(it.target) },
        timeFrom = time?.let { TransitionSourceDto(it.target) },
        curveFrom = curve?.let { TransitionSourceDto(it.target) },
        settingsFrom = settings?.let { TransitionSourceDto(it.target) },
        perHeadFrom = perHead?.let { TransitionSourceDto(it.target) },
        orderFrom = order?.let { TransitionSourceDto(it.target) },
        pathFrom = path?.let { TransitionSourceDto(it.target) },
    )

    private companion object {
        val NO_RIG = object : TransitionPlan.Rig {
            override val fixtures: List<String> = emptyList()
            override fun membersOf(group: String): Set<String> = emptySet()
            override fun elementsOf(fixture: String): List<String> = emptyList()
            override fun parentOf(key: String): String? = null
        }
    }
}

private class StrobeChange(val how: TransitionHow, val atMs: Long?)

private data class DarkSpan(val startMs: Long, val timeMs: Long, val entryId: Int, val families: Set<AttributeFamily>, val tooQuick: Boolean)

@Resource("/transition")
internal data class CueStackTransitionResource(val parent: ProjectCueStackResource, val entryId: Int, val fromEntryId: Int? = null)

/** `GET …/cue-stacks/{sid}/transition`. Times are ms after the GO. */
@Serializable
internal data class CueTransitionDto(
    val stackId: Int,
    val entryId: Int,
    val cueId: Int,
    /** The entry it goes from; null from nothing. */
    val fromEntryId: Int?,
    /** False off the current project: the stored lanes, and nothing they move. */
    val rigLoaded: Boolean,
    /** The cue's own fade and curve. */
    val fadeMs: Long,
    val curve: EasingCurve,
    /** When the last lane that moves something ends; null where only the running rig could say. */
    val lengthMs: Long?,
    /** When the entry's follow fires; null for none. */
    val followMs: Long?,
    /** Every kind, in order. */
    val kinds: List<TransitionKindDto>,
    /** Effects both cues have, which run through the GO. */
    val runsOn: List<TransitionFxDto> = emptyList(),
    /** By name. */
    val scenery: List<TransitionSceneryDto>,
    /** Heads that move in the dark after this GO, for a later cue. */
    val dark: List<TransitionDarkDto>,
)

@Serializable
internal data class TransitionKindDto(
    val kind: TransitionKind,
    /** The cue has a lane for the whole kind. */
    val own: Boolean,
    val times: TransitionTimesDto,
    /** Where its heads start one after another, each one's place, in patch order: `perHeadMs` later a step. */
    val steps: List<Int> = emptyList(),
    /** What changes, by group and fixture, and every target with a lane of its own. */
    val rows: List<TransitionRowDto> = emptyList(),
)

/** When a lane's first head runs, and which lane each field came from: absent for the cue's own. */
@Serializable
internal data class TransitionTimesDto(
    val startMs: Long,
    val timeMs: Long,
    val curve: EasingCurve,
    val settingsAt: SettingsAt,
    /** How much later each head starts than the one before it in [order], a `SpreadOrder`. */
    val perHeadMs: Long,
    val order: String,
    val colourPath: ColourPath,
    val startFrom: TransitionSourceDto? = null,
    val timeFrom: TransitionSourceDto? = null,
    val curveFrom: TransitionSourceDto? = null,
    val settingsFrom: TransitionSourceDto? = null,
    val perHeadFrom: TransitionSourceDto? = null,
    val orderFrom: TransitionSourceDto? = null,
    val pathFrom: TransitionSourceDto? = null,
)

/** A lane a field came from: its [target]'s, or the kind's with none. */
@Serializable
internal data class TransitionSourceDto(val target: CueTargetDto? = null)

@Serializable
internal data class TransitionRowDto(
    val target: CueTargetDto,
    val name: String,
    /** The rig has no such target. */
    val missing: Boolean = false,
    /** The cue has a lane for exactly this. */
    val own: Boolean = false,
    val times: TransitionTimesDto,
    /** Where the heads this row speaks for start one after another, each one's place, in the target's order. */
    val steps: List<Int> = emptyList(),
    /** On a group, how many of its fixtures change, of how many it has. */
    val heads: Int? = null,
    val of: Int? = null,
    /** What most of its heads do, attribute by attribute; empty where nothing changes. */
    val changes: List<TransitionChangeDto> = emptyList(),
    /** On a group, the heads that do otherwise; on a fixture with a lane of its own, its cells timed apart from it. */
    val rows: List<TransitionRowDto> = emptyList(),
    /** On `FX_IN` and `FX_OUT`, the effects that come or go by this target's lanes. */
    val fx: List<TransitionFxDto> = emptyList(),
)

@Serializable
internal enum class TransitionHow {
    /** Fades over the lane. */
    FADE,
    /** Steps at `atMs`. */
    STEP,
    /** Lands at the GO: only the cue coming in sets it, or Move in dark puts it on a dark head at once. */
    AT_GO,
    /** Only the cue going out sets it, so it stands until the transition ends. */
    AT_END,
    /** Move in dark has it there before the GO. */
    IN_PLACE,
}

@Serializable
internal data class TransitionChangeDto(
    val attribute: String,
    val name: String,
    val how: TransitionHow,
    /** For the first head, where they start one after another. */
    val atMs: Long? = null,
    /** Absent where that cue sets none. */
    val from: TransitionValueDto? = null,
    val to: TransitionValueDto? = null,
    /** A colour's way across, evenly spaced over the fade's progress, as `#rrggbb[;wN][;aN][;uvN]`: one for each colour change in the row, at most four. */
    val paths: List<List<String>> = emptyList(),
)

@Serializable
internal data class TransitionValueDto(
    /** A palette's name, an option's, a percentage, `Set` or `Mixed`. */
    val text: String,
    /** `0..255`, and the highest head's where they differ. */
    val level: Int? = null,
    val levelMax: Int? = null,
    val colour: String? = null,
)

@Serializable
internal data class TransitionFxDto(val name: String, val on: String)

/** A piece the GO moves, on its own clock. */
@Serializable
internal data class TransitionSceneryDto(val elementUuid: String, val name: String, val from: JsonObject, val to: JsonObject, val timeMs: Long)

@Serializable
internal data class TransitionDarkDto(
    val heads: List<String>,
    /** `AttributeFamily` names. */
    val families: List<String>,
    val startMs: Long,
    val timeMs: Long,
    val forEntryId: Int,
    val forLabel: String,
    /** A follow fires that cue before the heads are there, so its GO lands them. */
    val tooQuick: Boolean = false,
)
