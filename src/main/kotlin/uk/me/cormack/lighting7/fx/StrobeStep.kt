package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.FadeWeights

/** The running cue effects that light a head: which cue runs each, and on which sides of a fade it is on. */
internal fun interface LevelFx {
    /** Every running cue effect on [targetKey]'s [attribute]. */
    fun on(targetKey: String, attribute: String): List<Light>

    /** [priority]: the effect's, in its stack's rank. [before]: on before the fade in flight began. [after]: on once it ends. */
    class Light(val cueId: Int, val priority: Int, val before: Boolean, val after: Boolean)
}

/**
 * One head's strobe across every fade on it (stepped-channels plan D2 to D4): a strobe channel is a list of
 * bands, so a fade steps from one to another instead of running through those between.
 *
 * Contributors compose stack by stack, the lowest first, the latest GO on top. Within a stack each cue
 * touching the head, and what composes beneath where the cues' weights leave room for it, is a [Side]:
 * the strobe it gives the head and whether it lights it. The head takes the heaviest lit side's strobe,
 * or with none lit the heaviest side's. So one lit side keeps its strobe for the whole fade, and two
 * change half way. Sides whose strobes share the chosen one's band blend by weight. With none lit a closed
 * side is taken first.
 *
 * A fade has two ends, the stage before it and after it, and at each one shutter is on the head: the strobe of
 * the topmost stack there that sets one ([openAt]). A cue lights the head only at an end where that is open, so
 * the levels of one it closes on are left out of the fade ([shut]).
 *
 * Built from the rows alone ([CueAssignmentResolver.cook]); [at] reads a frame's weights.
 */
internal class StrobeStep private constructor(
    val targetKey: String,
    val attribute: String,
    private val head: StrobeHead,
    /** Lowest first. */
    private val stacks: List<Stack>,
) {
    /** What the head is sent with no strobe set: null leaves a shared channel to the dimmer. */
    private val rest: Int? = if (head.sharedDimmer != null) null else head.rest

    /** Whether any cue here can be [shut]. */
    val canShut: Boolean = !isOpen(rest) || stacks.any { stack -> stack.cues.any { it.sets && !isOpen(it.strobe) } }

    /** What lights the head. */
    val levels: List<HeadIntensity.LevelAttribute> get() = head.levels

    /** One stack's cues on the head, or one loose press's. [rank] is [stackOf] their priorities. */
    private class Stack(val rank: Int, val cues: List<Cue>) {
        val setsStrobe: Boolean = cues.any { it.sets }

        fun holds(cueId: Int): Boolean = cues.any { it.cueId == cueId }
    }

    private class Cue(
        val cueId: Int,
        val priority: Int,
        val rowWeight: Double,
        /** Whether it has a strobe row. */
        val sets: Boolean,
        /** Its strobe; null with no row, and for one that leaves a shared channel to the dimmer. */
        val strobe: Int?,
        /** Whether its own level rows light the head; null when it has none. */
        val lit: Boolean?,
    ) {
        fun weight(weights: FadeWeights): Double = rowWeight * weights.ofCue(cueId)
    }

    /** [strobe] null is a shared channel left to its dimmer. Of equal weights the higher [order] is taken. */
    private class Side(val strobe: Int?, val lit: Boolean, val weight: Double, val order: Int)

    /**
     * The strobe at this frame, or null where the head's shared channel is its dimmer's. [composed] is
     * what the head's other attributes compose to.
     */
    fun at(weights: FadeWeights, composed: Map<String, AttributeValue>): AttributeValue? {
        val strobe = stepped(weights)
        val level = strobe?.coerceIn(0, 255)?.toUByte() ?: return null
        if (head.sharedDimmer != null && strobe <= head.sharedDimmer.dimmerMax && head.sharedDimmer.dimmer in composed) return null
        return if (head.setting) AttributeValue.Setting(level) else AttributeValue.Slider(level)
    }

    private fun stepped(weights: FadeWeights): Int? {
        var strobe = rest
        for ((index, stack) in stacks.withIndex()) {
            if (stack.setsStrobe) strobe = stepped(index, stack, strobe, weights)
        }
        return strobe
    }

    private fun stepped(index: Int, stack: Stack, beneath: Int?, weights: FadeWeights): Int? {
        val settled = settledOf(stack, weights)
        if (settled != null && stack.cues.none { it.sets && it !== settled && shows(it, settled, weights) }) return settled.strobe

        val leaving = stack.cues.any { it.sets && weights.leaves(it.cueId) && it.weight(weights) > 0.0 }
        val sides = ArrayList<Side>(3)
        var total = 0.0
        var anyLeaves = false
        for (cue in stack.cues) {
            val weight = cue.weight(weights)
            if (weight <= 0.0) continue
            val leaves = weights.leaves(cue.cueId)
            val counts = when {
                cue === settled -> true
                settled != null -> cue.sets && shows(cue, settled, weights)
                cue.sets -> true
                else -> weight < 1.0 || leaves || leaving
            }
            if (!counts) continue
            anyLeaves = anyLeaves || leaves
            total += weight
            val strobe = if (cue.sets) cue.strobe else beneath
            sides += Side(strobe, isOpen(strobe) && lights(index, stack, cue, leaves, weights), weight, if (leaves) 0 else 2)
        }
        if (sides.isEmpty()) return beneath
        val room = 1.0 - total
        if (settled == null && room > WEIGHT_EPSILON) {
            val since = stack.cues.maxOf { weights.turnedAt(it.cueId) }
            // Where a stack above is bringing a strobe in, that is what this one gives way to, not what is beneath.
            val covered = anyLeaves && setsAbove(index, weights)
            sides += Side(beneath, !covered && isOpen(beneath) && litElsewhere(index, stack, before = !anyLeaves, since, weights), room, 1)
        }
        return pick(sides)
    }

    /** The one settled cue that sets [stack]'s strobe: it covers every other but one going out, or one coming in over it. */
    private fun settledOf(stack: Stack, weights: FadeWeights): Cue? {
        var settled: Cue? = null
        for (cue in stack.cues) {
            if (cue.sets && cue.weight(weights) >= 1.0 && !weights.leaves(cue.cueId) &&
                (settled == null || cue.priority >= settled.priority)
            ) settled = cue
        }
        return settled
    }

    /**
     * The cues whose levels the head's shutter leaves out of this frame; null for none. A cue going out is at the
     * fade's first end, one coming in at its last, and one standing at both. One standing behind a head that is
     * closed sends its level as stored.
     */
    fun shut(weights: FadeWeights): Set<Int>? {
        var out: HashSet<Int>? = null
        val open by lazy(LazyThreadSafetyMode.NONE) { isOpen(stepped(weights)) }
        for (stack in stacks) for (cue in stack.cues) {
            val closed = when {
                weights.leaves(cue.cueId) -> closedOn(stack, cue, before = true, weights)
                weights.fades(cue.cueId) -> closedOn(stack, cue, before = false, weights)
                else -> open && closedOn(stack, cue, before = false, weights) && closedOn(stack, cue, before = true, weights)
            }
            if (closed) (out ?: HashSet<Int>().also { out = it }) += cue.cueId
        }
        return out
    }

    /** Whether the head's shutter is closed on [cueId] [before] the fade in flight, or after it. */
    fun closedOn(cueId: Int, before: Boolean, weights: FadeWeights): Boolean =
        stacks.any { stack -> stack.cues.any { it.cueId == cueId && closedOn(stack, it, before, weights) } }

    private fun closedOn(stack: Stack, cue: Cue, before: Boolean, weights: FadeWeights): Boolean {
        if (!before || weights.leaves(cue.cueId)) return !openAt(stack.rank, cue, cue.cueId, before, NEVER, weights)
        // For a standing cue the fade is the one that closes it, which began as that shutter turned.
        val closer = shutterAt(stack.rank, cue, cue.cueId, before = false, NEVER, weights)
        return !openAt(stack.rank, cue, cue.cueId, before = true, closer?.let { weights.turnedAt(it.cueId) } ?: NEVER, weights)
    }

    private fun openAt(rank: Int, own: Cue?, cueId: Int, before: Boolean, since: Int, weights: FadeWeights): Boolean =
        opens(shutterAt(rank, own, cueId, before, since, weights))

    private fun opens(setter: Cue?): Boolean = isOpen(if (setter == null) rest else setter.strobe)

    /**
     * Whose strobe is on the head for cue [cueId], in the stack at [rank], at one end of a fade; null for the resting
     * one. [own] is that cue where it has rows here. [before] is the end the fade began [since] from, else its last.
     */
    private fun shutterAt(rank: Int, own: Cue?, cueId: Int, before: Boolean, since: Int, weights: FadeWeights): Cue? {
        for (stack in stacks.asReversed()) {
            if (stack.rank <= rank && own?.sets == true) return own
            val setter = if (before) setterBefore(stack, cueId, since, weights) else setterAfter(stack, weights)
            if (setter != null) return setter
        }
        return null
    }

    private fun setterAfter(stack: Stack, weights: FadeWeights): Cue? =
        stack.cues.lastOrNull { it.sets && !weights.leaves(it.cueId) }

    /** The cue that gave [stack]'s strobe while it stood on the head with [cueId], one going out before one that stays. */
    private fun setterBefore(stack: Stack, cueId: Int, since: Int, weights: FadeWeights): Cue? {
        var setter: Cue? = null
        val left = leftAt(cueId, weights)
        for (cue in stack.cues) {
            if (!cue.sets || cue.cueId == cueId || cue.weight(weights) <= 0.0) continue
            val leaves = weights.leaves(cue.cueId)
            if (!leaves && weights.fades(cue.cueId)) continue
            val cueLeft = leftAt(cue.cueId, weights)
            if (weights.stoodAt(cue.cueId) > left || weights.stoodAt(cueId) > cueLeft) continue
            if (leaves && !hadHead(stack, cue, cueLeft, began = minOf(left, since), weights)) continue
            if (leaves || setter == null || !weights.leaves(setter.cueId)) setter = cue
        }
        return setter
    }

    /**
     * Whether [going]'s strobe still had the head when a fade [began], [going] having begun to go at [left]. An open
     * one does unless it is dark, or was closed on as it went. A closed one does if it had come fully in, until it
     * goes: from then on only another closed one coming in for it keeps the head shut.
     */
    private fun hadHead(stack: Stack, going: Cue, left: Int, began: Int, weights: FadeWeights): Boolean {
        if (isOpen(going.strobe)) {
            val dark = weights.darkened[going.cueId]?.let { dark -> head.levels.any { it in dark } } == true
            return !dark && (left >= began || going.lit != false)
        }
        if (weights.stoodAt(going.cueId) == left) return false
        return left >= began || stack.cues.any {
            it.sets && !isOpen(it.strobe) && !weights.leaves(it.cueId) && weights.turnedAt(it.cueId) in left until began
        }
    }

    /** When [cueId] began to go, never for one that stays. */
    private fun leftAt(cueId: Int, weights: FadeWeights): Int = if (weights.leaves(cueId)) weights.turnedAt(cueId) else NEVER

    /** Whether [cue] shows beside [settled], the stack's settled strobe. */
    private fun shows(cue: Cue, settled: Cue, weights: FadeWeights): Boolean {
        val weight = cue.weight(weights)
        return weight > 0.0 && (weights.leaves(cue.cueId) || (weight < 1.0 && cue.priority > settled.priority))
    }

    private fun pick(sides: List<Side>): Int? {
        var chosen = sides.first()
        for (side in sides) {
            val better = when {
                side.lit != chosen.lit -> side.lit
                !side.lit && isOpen(side.strobe) != isOpen(chosen.strobe) -> !isOpen(side.strobe)
                side.weight != chosen.weight -> side.weight > chosen.weight
                else -> side.order > chosen.order
            }
            if (better) chosen = side
        }
        val strobe = chosen.strobe ?: return null
        if (head.setting) return strobe
        val band = head.bandOf(strobe)
        var moved = 0.0
        var shares = 0.0
        for (side in sides) {
            val other = side.strobe ?: continue
            if (head.bandOf(other) != band) continue
            moved += side.weight * (other - strobe)
            shares += side.weight
        }
        return (strobe + moved / shares + 1e-6).toInt()
    }

    private fun isOpen(strobe: Int?): Boolean = strobe == null || !head.closedAt(strobe)

    /** Whether [cue]'s side of a fade lights the head: by its own rows or effects, else by what else is running. */
    private fun lights(index: Int, stack: Stack, cue: Cue, leaves: Boolean, weights: FadeWeights): Boolean {
        if (head.levels.isEmpty() || cue.lit == true) return true
        // An effect the outgoing cue handed to the incoming one lit both.
        val byFx = anyFx(weights) { fx ->
            fx.cueId == cue.cueId || (leaves && adoptedIn(stack, fx, weights))
        }
        return byFx || (cue.lit == null && litElsewhere(index, stack, before = leaves, since = weights.turnedAt(cue.cueId), weights))
    }

    /** Whether another stack lights the head [before] the fade that began [since], or after it. */
    private fun litElsewhere(index: Int, stack: Stack, before: Boolean, since: Int, weights: FadeWeights): Boolean {
        if (head.levels.isEmpty()) return true
        for ((other, candidate) in stacks.withIndex()) {
            if (other == index) continue
            for (cue in candidate.cues) {
                if (cue.lit != true) continue
                val leaves = weights.leaves(cue.cueId)
                val there = if (before) leaves || weights.ofCue(cue.cueId) >= 1.0 else !leaves
                if (there && openAt(candidate.rank, cue, cue.cueId, before, since, weights)) return true
            }
        }
        return anyFx(weights) { fx ->
            (before && adoptedIn(stack, fx, weights)) || ((if (before) fx.before else fx.after) && !stack.holds(fx.cueId) && lightsAt(fx, before, since, weights))
        }
    }

    /** Whether the head's shutter is open on [fx] at one end of a fade ([openAt]). */
    private fun lightsAt(fx: LevelFx.Light, before: Boolean, since: Int, weights: FadeWeights): Boolean {
        val own = stacks.firstNotNullOfOrNull { stack -> stack.cues.firstOrNull { it.cueId == fx.cueId } }
        return openAt(stackOf(fx.priority), own, fx.cueId, before, since, weights)
    }

    /**
     * Whether [fx] ran before the fade and is now a staying cue's of [stack], which took it over. Told by the
     * stack's rank: that cue need not have a row on the head, or be in the fade.
     */
    private fun adoptedIn(stack: Stack, fx: LevelFx.Light, weights: FadeWeights): Boolean =
        fx.before && !weights.leaves(fx.cueId) &&
            (stack.holds(fx.cueId) || stackOf(fx.priority) == stack.rank)

    private fun setsAbove(index: Int, weights: FadeWeights): Boolean =
        (index + 1 until stacks.size).any { above -> stacks[above].cues.any { it.sets && !weights.leaves(it.cueId) && it.weight(weights) > 0.0 } }

    private inline fun anyFx(weights: FadeWeights, match: (LevelFx.Light) -> Boolean): Boolean {
        val fx = weights.levelFx ?: return false
        for (level in head.levels) for (light in fx.on(level.targetKey, level.attribute)) if (match(light)) return true
        return false
    }

    companion object {
        private const val NEVER = Int.MAX_VALUE

        /** What two eased weights may miss one by. */
        private const val WEIGHT_EPSILON = 1e-9

        /**
         * The step for [rows], one head's contributors to a strobe [attribute]. [rowsOn] answers the rows
         * composing on a (target, attribute). Null where the rows carry no [StrobeHead], a hand-built set.
         */
        fun of(attribute: String, rows: List<Assignment>, rowsOn: (String, String) -> List<Assignment>): StrobeStep? {
            val head = rows.firstNotNullOfOrNull { it.strobe } ?: return null
            val levels = LinkedHashMap<Int, MutableList<Assignment>>()
            var dimmed: HashSet<Int>? = null
            for (level in head.levels) {
                for (row in rowsOn(level.targetKey, level.attribute)) {
                    levels.getOrPut(row.cueId) { ArrayList(1) } += row
                    if (level.attribute == head.sharedDimmer?.dimmer) (dimmed ?: HashSet<Int>().also { dimmed = it }) += row.cueId
                }
            }
            val strobes = LinkedHashMap<Int, Assignment>()
            for (row in rows) strobes.merge(row.cueId, row) { held, new -> if (new.priority > held.priority) new else held }

            val cues = (strobes.keys + levels.keys).map { cueId ->
                val row = strobes[cueId]
                val own = levels[cueId]
                val value = row?.let { levelOf(it.value) }
                val leftToDimmer = value != null && head.sharedDimmer != null && value <= head.sharedDimmer.dimmerMax && dimmed?.contains(cueId) == true
                val lit = own?.any { isLit(it.value) }
                val source = row ?: own!!.first()
                Cue(
                    cueId = cueId,
                    priority = source.priority,
                    rowWeight = source.fadeWeight,
                    sets = row != null,
                    strobe = value.takeUnless { leftToDimmer },
                    // On a shared channel the strobe is the level.
                    lit = if (value != null && head.sharedDimmer != null && !leftToDimmer) value > 0 else lit,
                )
            }
            val stacks = cues.groupBy { stackOf(it.priority) }.toSortedMap()
                .map { (rank, held) -> Stack(rank, held.sortedWith(compareBy({ cue -> cue.priority }, { cue -> cue.cueId }))) }
            return StrobeStep(rows.first().targetKey, attribute, head, stacks)
        }

        /** A stack's whole rank ([stackPriority]) as one, and each loose press alone. */
        private fun stackOf(priority: Int): Int =
            if (priority >= CueHolds.LOOSE_BAND) priority else priority / STACK_PRIORITY_BAND

        private fun levelOf(value: AttributeValue): Int? = when (value) {
            is AttributeValue.Slider -> value.value.toInt()
            is AttributeValue.Setting -> value.channelValue.toInt()
            else -> null
        }

        private fun isLit(value: AttributeValue): Boolean = when (value) {
            is AttributeValue.Slider -> value.value > 0u
            is AttributeValue.Setting -> value.channelValue > 0u
            is AttributeValue.Colour -> value.value.run {
                color.red > 0 || color.green > 0 || color.blue > 0 || white > 0u || amber > 0u || uv > 0u
            }
            is AttributeValue.Position -> false
        }
    }
}
