package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.CompositionRule
import uk.me.cormack.lighting7.fixture.group.FixtureElement
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.fx.group.SpreadOrder
import uk.me.cormack.lighting7.fx.group.steps
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.show.Fixtures

/**
 * A cue's transition lanes worked out for one GO: when every (target, family) the GO moves starts, how
 * long it takes and on what curve.
 *
 * Pure, from the lanes, the cue's own fade and curve, and the rows of either side ([compile]). A key's times
 * come field by field from the closest lane: its fixture's, then its group's (the later of two), then its
 * kind's, then the cue. Its kind is Colour, Position or Beam, or for a level Up or Down as the head rises or
 * falls between the two cues; a head with no dimmer has its colour for a level when either side is dark.
 *
 * *Each head later by* starts heads one after another, in the Order. The closest lane to set either rolls its own
 * heads, less those a closer one rolls. Only heads the GO moves count, so one that stays as it is, or that Move in
 * dark has in place, leaves no gap. The heads of a kind's lane are fixtures in patch order,
 * of a group's its members in theirs, and of a fixture's its elements.
 *
 * The effects the GO brings on and takes off keep their own time, on their envelopes ([FxTimes]); here they only count
 * towards the length.
 */
internal class TransitionPlan private constructor(
    private val slots: List<Slot>,
    private val byTarget: Map<String, Array<Lanes?>>,
    private val byFamily: Array<Lanes>,
    /** How long the GO's fade runs: until the last lane that moves something ends. */
    val lengthMs: Long,
) {
    /** [startMs] after the GO, for [timeMs]. */
    data class Slot(
        val startMs: Long,
        val timeMs: Long,
        val curve: EasingCurve,
        val settingsAt: SettingsAt = SettingsAt.HALF,
        val colourPath: ColourPath = ColourPath.STRAIGHT,
    ) {
        val endMs: Long get() = startMs + timeMs

        /** How far the slot is through at [elapsedMs]. */
        fun progress(elapsedMs: Long): Double = when {
            elapsedMs < startMs -> 0.0
            elapsedMs >= endMs -> 1.0
            else -> curve.apply((elapsedMs - startMs).toDouble() / timeMs)
        }

        /** Whether stepped settings have changed at [elapsedMs], null where the progress says. */
        fun changed(elapsedMs: Long): Boolean? = when (settingsAt) {
            SettingsAt.START -> elapsedMs >= startMs
            SettingsAt.HALF -> null
            SettingsAt.END -> elapsedMs >= endMs
        }

        /** How long after the GO stepped settings change. */
        val changesMs: Long get() = when (settingsAt) {
            SettingsAt.START -> startMs
            SettingsAt.END -> endMs
            SettingsAt.HALF -> {
                var before = startMs
                var after = endMs
                while (before < after) {
                    val middle = (before + after) / 2
                    if (progress(middle) >= 0.5) after = middle else before = middle + 1
                }
                after
            }
        }
    }

    /** The slots a key moves on: the GO's own cues' and those of a stack it releases. */
    data class Lanes(val own: Int, val released: Int)

    /** Every slot at one instant. */
    class Frame(val plan: TransitionPlan, elapsedMs: Long) {
        private val over = elapsedMs >= plan.lengthMs
        private val progress = DoubleArray(plan.slots.size) { if (over) 1.0 else plan.slots[it].progress(elapsedMs) }
        private val changed = Array(plan.slots.size) { i -> plan.slots[i].changed(elapsedMs)?.let { it || over } }

        fun progress(slot: Int): Double = progress[slot]

        fun changed(slot: Int): Boolean? = changed[slot]

        fun colourPath(slot: Int): ColourPath = plan.slots[slot].colourPath

        /** The progress of the slot with the furthest to go. */
        val least: Double get() = progress.min()
    }

    fun at(elapsedMs: Long): Frame = Frame(this, elapsedMs)

    /** The targets with keys of their own here. */
    val targets: Set<String> get() = byTarget.keys

    /** Whether [family] on [target] has a slot of its own. */
    fun times(target: String, family: AttributeFamily): Boolean = byTarget[target]?.get(family.ordinal) != null

    /** [family] on [target]'s slots; a key no row had when the plan was made takes its kind's. */
    fun lanesOf(target: String, family: AttributeFamily): Lanes = byTarget[target]?.get(family.ordinal) ?: lanesOf(family)

    fun lanesOf(family: AttributeFamily): Lanes = byFamily[family.ordinal]

    /** The slot a GO's own cues have for [family] on [target]. */
    fun slotOf(target: String, family: AttributeFamily): Slot = slots[lanesOf(target, family).own]

    /** The slot a stack the GO releases has for [family] on [target]. */
    fun releasedSlotOf(target: String, family: AttributeFamily): Slot = slots[lanesOf(target, family).released]

    /** What a lane's target covers. */
    interface Rig {
        /** Every fixture, in patch order. */
        val fixtures: List<String>

        /** In the group's order. */
        fun membersOf(group: String): Set<String>

        fun elementsOf(fixture: String): List<String>

        /** The fixture [key] is an element of. */
        fun parentOf(key: String): String?

        companion object {
            fun of(rig: Fixtures): Rig = object : Rig {
                override val fixtures: List<String> by lazy { rig.fixtures.map { it.key } }

                override fun membersOf(group: String): Set<String> =
                    runCatching { rig.untypedGroup(group).allMembers.mapTo(LinkedHashSet()) { it.key } }.getOrDefault(emptySet())

                override fun elementsOf(fixture: String): List<String> =
                    runCatching { (rig.untypedFixture(fixture) as? MultiElementFixture<*>)?.elements?.map { it.elementKey } }.getOrNull().orEmpty()

                override fun parentOf(key: String): String? =
                    runCatching { (rig.untypedGroupableFixture(key) as? FixtureElement<*>)?.parentFixture?.key }.getOrNull()
            }
        }
    }

    /** What a GO changes, each row with the weight it stands at. [beside] is every other row that composes, [released] those of a stack the GO lets go of included. */
    class Change(
        val outgoing: List<Assignment>,
        val incoming: List<Assignment>,
        val beside: List<Assignment> = emptyList(),
        val released: List<Assignment> = emptyList(),
        /** False for an [incoming] cue that is already up, which moves nothing itself. */
        val arrives: Boolean = true,
        /** What each effect the GO brings on runs on, and each it takes off, and each a stack it lets go of has. */
        val arrivingFx: List<FxTargetRef> = emptyList(),
        val leavingFx: List<FxTargetRef> = emptyList(),
        val releasedFx: List<FxTargetRef> = emptyList(),
        /** The (target, attribute)s Move in dark has in place or lands as the GO comes, which the fade does not move. */
        val landed: Set<Pair<String, String>> = emptySet(),
    )

    /**
     * A kind's times for one target, field by field from [closest], the closest lane first, and the lane each came
     * from: null for the [cue]'s own. [step] is its head's place among those that start one after another, 0 first.
     */
    class Times(private val closest: List<TransitionLaneDto>, private val cue: Slot, val step: Int = 0) {
        val start = closest.firstOrNull { it.startMs != null }
        val time = closest.firstOrNull { it.timeMs != null }
        val curve = closest.firstOrNull { it.curve != null }
        val settings = closest.firstOrNull { it.settingsAt != null }
        val perHead = closest.firstOrNull { it.perHeadMs != null }
        val order = closest.firstOrNull { it.order != null }
        val path = closest.firstOrNull { it.colourPath != null }

        /** Whether a lane for a group or a fixture has any say. */
        val hasTarget: Boolean get() = closest.any { it.target != null }

        /** The lane whose heads this one takes its place among. */
        val roll = closest.firstOrNull { it.perHeadMs != null || it.order != null }

        val perHeadMs: Long get() = perHead?.perHeadMs ?: 0L
        val orderName: String get() = order?.order ?: DEFAULT_ORDER

        /** When the first head runs. */
        val lane = Slot(
            startMs = start?.startMs ?: cue.startMs,
            timeMs = time?.timeMs ?: cue.timeMs,
            curve = curve?.curve ?: cue.curve,
            settingsAt = settings?.settingsAt ?: cue.settingsAt,
            colourPath = path?.colourPath ?: cue.colourPath,
        )

        /** When this head runs. */
        val slot: Slot = if (step == 0) lane else lane.copy(startMs = lane.startMs + step * perHeadMs)

        fun at(step: Int): Times = if (step == this.step) this else Times(closest, cue, step)

        /** These, with [wider]'s where no lane sets a field. */
        fun over(wider: Slot): Times = Times(closest, wider, step)
    }

    /** An effect's [times], and the target whose lanes they go by: the first of a selection to have one, else its first. */
    class EffectTimes(val target: CueTargetDto, val times: Times)

    /** When the effects a GO moves come and go, by what each runs on. */
    class FxTimes(private val resolver: Resolver) {
        constructor(lanes: List<TransitionLaneDto>, fadeMs: Long, curve: EasingCurve, rig: Rig) : this(Resolver(lanes, fadeMs, curve, rig))

        fun arriving(on: FxTargetRef): Slot = resolver.effect(on, TransitionKind.FX_IN).times.slot

        fun leaving(on: FxTargetRef): Slot = resolver.effect(on, TransitionKind.FX_OUT).times.slot

        /** An effect of a stack the GO lets go of, which goes with its lights, on its target's Down, where no FX out lane says. */
        fun released(on: FxTargetRef): Slot =
            resolver.effect(on, TransitionKind.FX_OUT).times.over(resolver.effect(on, TransitionKind.DOWN).times.lane).slot
    }

    /** One attribute a GO changes on [target], by the lane of [kind]. [moves] is false where it lands at once or stands until the end. */
    class Changed(
        val target: String,
        val attribute: String,
        val from: Assignment?,
        val to: Assignment?,
        val kind: TransitionKind,
        val times: Times,
        val moves: Boolean,
    )

    /** What a GO does, attribute by attribute, as the plan times it. */
    class Reading(val lengthMs: Long, val changed: List<Changed>, private val resolver: Resolver) {
        /** The times a lane of [kind] has for [target], or with none for everything no closer lane names. */
        fun times(kind: TransitionKind, target: CueTargetDto? = null): Times = resolver.lane(target, kind)

        fun effect(on: FxTargetRef, kind: TransitionKind): EffectTimes = resolver.effect(on, kind)

        val fx = FxTimes(resolver)
    }

    companion object {
        const val DEFAULT_ORDER = "NORMAL"

        /** Whether [lanes] time anything. */
        fun plays(lanes: List<TransitionLaneDto>): Boolean = lanes.any {
            it.startMs != null || it.timeMs != null || it.curve != null || it.settingsAt != null || it.perHeadMs != null || it.colourPath != null
        }

        /** Whether [lanes] give a cue that snaps something to fade. */
        fun takesTime(lanes: List<TransitionLaneDto>): Boolean =
            lanes.any { (it.startMs ?: 0L) > 0L || (it.timeMs ?: 0L) > 0L || (it.perHeadMs ?: 0L) > 0L }

        /**
         * The plan of [lanes] over a cue's own [fadeMs] and [curve] for [change], null where no lane [plays]. [seed] is
         * the cue's, which a *Random* order is drawn from.
         */
        fun compile(lanes: List<TransitionLaneDto>, fadeMs: Long, curve: EasingCurve, change: Change, rig: Rig, seed: Int = 0): TransitionPlan? =
            if (plays(lanes)) Compiler(Resolver(lanes, fadeMs, curve, rig), fadeMs, change, rig, seed).plan() else null

        /** The same plan read out, whether or not a lane [plays]: without one everything takes the cue's own time. */
        fun read(lanes: List<TransitionLaneDto>, fadeMs: Long, curve: EasingCurve, change: Change, rig: Rig, seed: Int = 0): Reading {
            val resolver = Resolver(lanes, fadeMs, curve, rig)
            val compiler = Compiler(resolver, fadeMs, change, rig, seed)
            return Reading(if (plays(lanes)) compiler.plan().lengthMs else fadeMs, compiler.changed(), resolver)
        }
    }

    /** Finds each key's times among the lanes. */
    internal class Resolver(lanes: List<TransitionLaneDto>, fadeMs: Long, curve: EasingCurve, private val rig: Rig) {
        private val byKind = lanes.groupBy { it.kind }
        private val members = lanes.mapNotNull { it.target }.filter { it.type == "group" }.map { it.key }.distinct().associateWith(rig::membersOf)
        private val cue = Slot(0, fadeMs, curve)
        private val found = HashMap<Pair<String?, TransitionKind>, Times>()

        /** The members of [group], which one of the lanes names. */
        fun membersOf(group: String): Set<String> = members.getValue(group)

        /** [kind]'s times for the head [target], or for everything no closer lane names. */
        fun times(target: String?, kind: TransitionKind): Times = found.getOrPut(target to kind) {
            val lanes = byKind[kind].orEmpty()
            val closest = if (target == null) emptyList() else {
                val keys = listOfNotNull(target, rig.parentOf(target))
                keys.mapNotNull { key -> lanes.firstOrNull { it.target?.type == "fixture" && it.target.key == key } } +
                    lanes.filter { lane -> lane.target?.type == "group" && keys.any { it in membersOf(lane.target.key) } }.asReversed()
            } + lanes.filter { it.target == null }
            Times(closest, cue)
        }

        /** [kind]'s times for [target] as a lane names it: a group has its own lane's and its kind's. */
        fun lane(target: CueTargetDto?, kind: TransitionKind): Times =
            if (target?.type != "group") times(target?.key, kind)
            else Times(byKind[kind].orEmpty().let { lanes -> lanes.filter { it.target == target } + lanes.filter { it.target == null } }, cue)

        /** [kind]'s times for an effect that runs on [on]. */
        fun effect(on: FxTargetRef, kind: TransitionKind): EffectTimes {
            val targets = when (on) {
                is FxTargetRef.SelectionRef -> on.items.map { CueTargetDto(it.discriminator, it.key) }
                else -> listOf(CueTargetDto(on.discriminator, on.targetKey))
            }
            val target = targets.firstOrNull { lane(it, kind).hasTarget } ?: targets.first()
            return EffectTimes(target, lane(target, kind))
        }
    }

    private class Compiler(
        private val resolver: Resolver,
        private val fadeMs: Long,
        private val change: Change,
        private val rig: Rig,
        private val seed: Int,
    ) {
        private val outgoing = sideOf(change.outgoing)
        private val incoming = sideOf(change.incoming)
        private val slots = LinkedHashMap<Slot, Int>()

        fun plan(): TransitionPlan {
            val byTarget = HashMap<String, Array<Lanes?>>()
            for (row in change.outgoing + change.incoming + change.released) {
                val family = MoveInDarkPlanner.familyOf(row)
                val here = byTarget.getOrPut(row.targetKey) { arrayOfNulls(AttributeFamily.entries.size) }
                if (here[family.ordinal] == null) here[family.ordinal] = lanesOf(row.targetKey, family)
            }
            val families = AttributeFamily.entries.map { family -> indexOf(resolver.times(null, kindOf(family)).slot).let { Lanes(it, it) } }.toTypedArray()
            return TransitionPlan(slots.keys.toList(), byTarget, families, lengthOf(byTarget))
        }

        private fun indexOf(slot: Slot): Int = slots.getOrPut(slot) { slots.size }

        private fun lanesOf(target: String, family: AttributeFamily): Lanes {
            val own = indexOf(laneOf(target, family).let { (on, kind) -> times(on, kind).slot })
            return Lanes(own, if (change.released.isEmpty() || isReplaced(target, family)) own else indexOf(times(target, TransitionKind.DOWN).slot))
        }

        /** Whether the cue coming in sets [family] on [target], so that what a released stack has there crosses with it. */
        private fun isReplaced(target: String, family: AttributeFamily): Boolean =
            incoming[target].orEmpty().values.any { MoveInDarkPlanner.familyOf(it) == family }

        // ─── Each head later by ──────────────────────────────────────────────────────────────

        private val placed = HashMap<Pair<String, TransitionKind>, Times>()
        private val steps = HashMap<Pair<TransitionLaneDto, String>, Map<String, Int>>()

        /** [kind]'s times for the head [on], in its place among those that start one after another. */
        private fun times(on: String, kind: TransitionKind): Times = placed.getOrPut(on to kind) {
            val times = resolver.times(on, kind)
            val lane = times.roll?.takeIf { times.perHeadMs > 0L } ?: return@getOrPut times
            times.at(steps.getOrPut(lane to times.orderName) { stepsOf(lane, times.orderName) }[headOf(on, lane)] ?: 0)
        }

        /** Each head's place in [order] among those the GO moves that [lane] rolls. */
        private fun stepsOf(lane: TransitionLaneDto, order: String): Map<String, Int> {
            val moving = moved[lane.kind].orEmpty().filter { resolver.times(it, lane.kind).roll == lane }.mapTo(HashSet()) { headOf(it, lane) }
            val heads = when (lane.target?.type) {
                null -> rig.fixtures
                "group" -> resolver.membersOf(lane.target.key)
                else -> rig.elementsOf(lane.target.key)
            }.filter { it in moving }
            val steps = (if (order == "RANDOM") SpreadOrder.RANDOM(seed) else SpreadOrder.fromName(order)).steps(heads.size)
            return heads.withIndex().associate { (i, head) -> head to steps[i] - 1 }
        }

        /** The head of [lane] that [on] is or is part of. */
        private fun headOf(on: String, lane: TransitionLaneDto): String = when (lane.target?.type) {
            null -> rig.parentOf(on) ?: on
            "group" -> if (on in resolver.membersOf(lane.target.key)) on else rig.parentOf(on) ?: on
            else -> on
        }

        /** The heads the GO moves on each kind. */
        private val moved: Map<TransitionKind, Set<String>> by lazy(LazyThreadSafetyMode.NONE) {
            val moved = HashMap<TransitionKind, HashSet<String>>()
            fun add(on: String, kind: TransitionKind) = moved.getOrPut(kind) { HashSet() }.add(on)
            fun addOwn(row: Assignment) = laneOf(row.targetKey, MoveInDarkPlanner.familyOf(row)).let { (on, kind) -> add(on, kind) }
            forEachKey { _, _, from, to, moves -> if (moves) addOwn((from ?: to)!!) }
            for (row in change.released) {
                if (!releasedMoves(row)) continue
                if (isReplaced(row.targetKey, MoveInDarkPlanner.familyOf(row))) addOwn(row) else add(row.targetKey, TransitionKind.DOWN)
            }
            moved
        }

        /** The head and the kind whose lanes time [family] on [target]. */
        private fun laneOf(target: String, family: AttributeFamily): Pair<String, TransitionKind> = when (family) {
            AttributeFamily.INTENSITY -> levelLane(target)
            AttributeFamily.COLOUR -> colourLane(target)
            else -> target to kindOf(family)
        }

        /** Up or Down for [target]'s dimmer, or for a strobe with none beside it, for what lights its head. */
        private fun levelLane(target: String): Pair<String, TransitionKind> {
            val own = dimmerOf(outgoing, target) to dimmerOf(incoming, target)
            if (own.first != null || own.second != null) return target to directionOf(own.first, own.second)
            val levels = strobeOf(outgoing, target)?.levels ?: strobeOf(incoming, target)?.levels ?: return target to TransitionKind.UP
            val set = levels.filter { rowOf(outgoing, it) != null || rowOf(incoming, it) != null }
            val on = set.map { it.targetKey }.distinct().singleOrNull()
            if (on != null) {
                val colour = set.any { (rowOf(outgoing, it) ?: rowOf(incoming, it))?.colourIsIntensity == true }
                return if (colour) colourLane(on) else on to directionOf(highest(outgoing, set), highest(incoming, set))
            }
            return target to directionOf(highest(outgoing, set), highest(incoming, set))
        }

        private fun colourLane(target: String): Pair<String, TransitionKind> {
            val rows = outgoing[target].orEmpty().values + incoming[target].orEmpty().values
            if (rows.none { it.colourIsIntensity }) return target to TransitionKind.COLOUR
            fun mixOf(side: Side): Int = side[target].orEmpty().values.filter { it.colourIsIntensity }.maxOfOrNull { brightness(it.value) } ?: 0
            val from = mixOf(outgoing)
            val to = mixOf(incoming)
            return target to if ((from == 0) == (to == 0)) TransitionKind.COLOUR else directionOf(from, to)
        }

        private fun directionOf(from: Int?, to: Int?): TransitionKind =
            if ((to ?: 0) < (from ?: 0)) TransitionKind.DOWN else TransitionKind.UP

        /** [target]'s highest dimmer on [side]; on a channel it shares with a strobe, the strobe where nothing sets the dimmer. */
        private fun dimmerOf(side: Side, target: String): Int? {
            val rows = side[target]?.values ?: return null
            return rows.filter { it.category == AttributeCategory.DIMMER }.maxOfOrNull { brightness(it.value) }
                ?: rows.filter { it.strobe?.sharedDimmer != null }.maxOfOrNull { brightness(it.value) }
        }

        private fun strobeOf(side: Side, target: String): StrobeHead? = side[target]?.values?.firstNotNullOfOrNull { it.strobe }

        private fun rowOf(side: Side, level: HeadIntensity.LevelAttribute): Assignment? = side[level.targetKey]?.get(level.attribute)

        private fun highest(side: Side, levels: List<HeadIntensity.LevelAttribute>): Int? =
            levels.mapNotNull { rowOf(side, it) }.maxOfOrNull { brightness(it.value) }

        private val beside = change.beside.groupBy { it.targetKey to it.attribute }

        /** Each attribute either of the GO's own cues sets, with its row on either side and whether it is seen to move. */
        private inline fun forEachKey(visit: (target: String, attribute: String, from: Assignment?, to: Assignment?, moves: Boolean) -> Unit) {
            for (target in outgoing.keys + incoming.keys) {
                val from = outgoing[target].orEmpty()
                val to = incoming[target].orEmpty()
                for (attribute in from.keys + to.keys) {
                    val a = from[attribute]
                    val b = to[attribute]
                    val others = beside[target to attribute].orEmpty()
                    val moves = when {
                        (target to attribute) in change.landed -> false
                        a != null && b != null -> crosses(a, b, others)
                        a != null -> comesOrGoes(a, others)
                        else -> change.arrives && comesOrGoes(b!!, others)
                    }
                    visit(target, attribute, a, b, moves)
                }
            }
        }

        /** What the GO's own cues change; an attribute both set the same is left out. */
        fun changed(): List<Changed> {
            val changed = ArrayList<Changed>()
            forEachKey { target, attribute, from, to, moves ->
                if (moves || from?.value != to?.value) {
                    val (on, kind) = laneOf(target, MoveInDarkPlanner.familyOf((from ?: to)!!))
                    changed += Changed(target, attribute, from, to, kind, times(on, kind), moves)
                }
            }
            return changed
        }

        /** When the last slot that moves something ends. */
        private fun lengthOf(byTarget: Map<String, Array<Lanes?>>): Long {
            val all = slots.keys.toList()
            val ends = ArrayList<Long>()
            fun lanes(row: Assignment) = byTarget.getValue(row.targetKey)[MoveInDarkPlanner.familyOf(row).ordinal]!!
            forEachKey { _, _, a, b, moves -> if (moves) ends += all[lanes((a ?: b)!!).own].endMs }
            for (row in change.released) if (releasedMoves(row)) ends += all[lanes(row).released].endMs
            val fx = FxTimes(resolver)
            change.arrivingFx.mapTo(ends) { fx.arriving(it).endMs }
            change.leavingFx.mapTo(ends) { fx.leaving(it).endMs }
            change.releasedFx.mapTo(ends) { fx.released(it).endMs }
            return ends.maxOrNull() ?: fadeMs
        }

        /** Whether [row], of a stack the GO lets go of, is seen to move. */
        private fun releasedMoves(row: Assignment): Boolean {
            if ((row.targetKey to row.attribute) in change.landed) return false
            val to = incoming[row.targetKey]?.get(row.attribute)
            val others = beside[row.targetKey to row.attribute].orEmpty().filter { it.cueId != row.cueId }
            return if (to != null) crosses(row, to, others) else comesOrGoes(row, others + listOfNotNull(outgoing[row.targetKey]?.get(row.attribute)))
        }

        /** Whether [from] giving way to [to], over [others], is seen to move: a value both hold does where [from] is only part way in. */
        private fun crosses(from: Assignment, to: Assignment, others: List<Assignment>): Boolean =
            from.value != to.value || (from.fadeWeight < 1.0 && comesOrGoes(to, others))

        /** Whether [row] coming on or going off alone, over [others], is seen to move ([CueAssignmentResolver.composeLtp]). */
        private fun comesOrGoes(row: Assignment, others: List<Assignment>): Boolean {
            val differs = others.any { it.value != row.value }
            row.strobe?.let { return differs || brightness(row.value) != it.rest }
            if (!row.fadesAlone) return differs
            return brightness(row.value) > 0 || (differs && (!row.isHtp || row.replaceGroup != null))
        }
    }
}

private val Assignment.isHtp: Boolean
    get() = (compositionOverride.takeUnless { it == CompositionRule.UNSET } ?: category.defaultComposition) == CompositionRule.HTP

/** Whether this row, set by one side of a GO only, fades from or to dark. Any other lands at once or stands until the end. */
internal val Assignment.fadesAlone: Boolean get() = isHtp || colourIsIntensity

/** One side of a GO: target → attribute → the row its cue means there. */
private typealias Side = Map<String, Map<String, Assignment>>

private fun sideOf(rows: List<Assignment>): Side {
    val side = HashMap<String, HashMap<String, Assignment>>()
    for (row in rows) {
        side.getOrPut(row.targetKey) { HashMap() }.merge(row.attribute, row) { held, new -> if (held.targetIsGroup && !new.targetIsGroup) new else held }
    }
    return side
}

private fun kindOf(family: AttributeFamily): TransitionKind = when (family) {
    AttributeFamily.INTENSITY -> TransitionKind.UP
    AttributeFamily.POSITION -> TransitionKind.POSITION
    AttributeFamily.COLOUR -> TransitionKind.COLOUR
    AttributeFamily.BEAM -> TransitionKind.BEAM
}

/** A level's value, or a colour's brightest component. */
private fun brightness(value: AttributeValue): Int = when (value) {
    is AttributeValue.Slider -> value.value.toInt()
    is AttributeValue.Setting -> value.channelValue.toInt()
    is AttributeValue.Colour -> value.value.run { maxOf(color.red, color.green, color.blue, maxOf(white.toInt(), amber.toInt(), uv.toInt())) }
    is AttributeValue.Position -> 0
}
