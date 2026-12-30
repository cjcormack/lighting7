package uk.me.cormack.lighting7.fx

/**
 * How much of a head each fading cue has against each other one, for the HTP crossfade
 * ([CueAssignmentResolver.composeHtpScalar]).
 *
 * Two cues cross once one comes in while the other goes out. From then on each holds a *share* against
 * the other, never more than 1 between them, and their levels count together at those shares. A cue coming in takes its share
 * up to 1 as its weight gets there. A cue going out lets its share go with its weight, or as fast as the
 * one coming in arrives if that is sooner. Two cues that have only gone the same way do not cross.
 *
 * Whenever either cue turns, its shares carry on from where they stand, so a GO or a stop moves nothing
 * at the moment it lands. A cue already part way up when another begins to go starts with no share
 * against it, for the same reason: until then the higher of the two stood.
 *
 * It also keeps the order the cues came and went in, for a strobe's step to tell which of them stood on a
 * head together ([StrobeStep]).
 *
 * Reads the cues' weights from [weights], which its owner writes; not thread-safe.
 */
internal class CueCrossings(private val weights: Map<Int, Double>) {
    /** One cue's side of a pair: its [share] now, and the share and weight it had when the pair last turned. */
    private class Side(var baseShare: Double, var baseWeight: Double) {
        var share: Double = baseShare
    }

    /** By cue, then by the cue it crosses with; both sides of a pair are present or neither is. */
    private val sides = HashMap<Int, HashMap<Int, Side>>()

    /** Every cue in a fade, and whether it is going out. */
    private val leaving = HashMap<Int, Boolean>()

    /** When each cue last began a fade, and when it last reached full: the count of such moments, not a time. */
    private val turns = HashMap<Int, Int>()
    private val stands = HashMap<Int, Int>()
    private var moment = 0

    /** When [cueId] last began to come in or go out, 0 for one that has done neither. */
    fun turnedAt(cueId: Int): Int = turns[cueId] ?: 0

    /** When [cueId] reached full, or turned to go before it had. Never, for one still coming in. */
    fun stoodAt(cueId: Int): Int = if (leaving[cueId] == false) Int.MAX_VALUE else stands[cueId] ?: 0

    /** The levels each cue going out has been left out of ([StrobeStep.shut]), where it stays out until it has gone. */
    private val dark = HashMap<Int, HashSet<HeadIntensity.LevelAttribute>>()

    /** [dark], by cue. */
    val darkened: Map<Int, Set<HeadIntensity.LevelAttribute>> get() = dark

    /** [cueId], going out, gives [level] no light from now on. */
    fun darken(cueId: Int, level: HeadIntensity.LevelAttribute) {
        dark.getOrPut(cueId) { HashSet(1) } += level
    }

    /** Whether [cueId] is in a fade that takes it off. */
    fun leaves(cueId: Int): Boolean = leaving[cueId] == true

    /** Whether [cueId] crosses with any other cue. */
    fun crosses(cueId: Int): Boolean = sides.isNotEmpty() && cueId in sides

    /** [cueId]'s share against [other], null when the two do not cross. */
    fun share(cueId: Int, other: Int): Double? = sides[cueId]?.get(other)?.share

    /** [cueIds] are in a fade, those of [out] going out: call before their new weights are written. */
    fun turn(cueIds: Collection<Int>, out: Set<Int>) {
        val turned = cueIds.filter { leaving[it] != (it in out) }
        if (turned.isEmpty()) return
        for (cueId in turned) rebase(cueId)
        moment++
        for (cueId in turned) {
            if (leaving[cueId] == false) stands[cueId] = moment
            turns[cueId] = moment
            dark.remove(cueId)
            leaving[cueId] = cueId in out
        }
        for (cueId in turned) {
            for ((other, otherLeaving) in leaving) {
                if (otherLeaving == (cueId in out) || share(cueId, other) != null) continue
                val (incoming, outgoing) = if (otherLeaving) cueId to other else other to cueId
                sides.getOrPut(incoming) { HashMap() }[outgoing] = Side(0.0, weightOf(incoming))
                sides.getOrPut(outgoing) { HashMap() }[incoming] = Side(weightOf(outgoing), weightOf(outgoing))
            }
        }
    }

    /** [cueIds]' weights have been written: move their shares with them. */
    fun follow(cueIds: Collection<Int>) {
        for (cueId in cueIds) sides[cueId]?.forEach { (other, side) -> update(cueId, side, other, sides.getValue(other).getValue(cueId)) }
    }

    /** [cueId] is at full, its fade over: call once its weight says so. */
    fun arrive(cueId: Int) {
        if (leaving[cueId] == true) rebase(cueId)
        if (leaving.remove(cueId) != null || cueId !in stands) {
            stands[cueId] = ++moment
            if (cueId !in turns) turns[cueId] = moment
            dark.remove(cueId)
        }
        follow(listOf(cueId))
        sides[cueId]?.keys?.filter { it !in leaving }?.forEach { part(cueId, it) }
    }

    /** [cueId] has left the stage. */
    fun forget(cueId: Int) {
        leaving.remove(cueId)
        turns.remove(cueId)
        stands.remove(cueId)
        dark.remove(cueId)
        sides[cueId]?.keys?.toList()?.forEach { part(cueId, it) }
    }

    /** Whether no cue is in a fade. */
    val still: Boolean get() = leaving.isEmpty()

    /** These crossings as they stand, following [weights] from now on. */
    fun copyOnto(weights: Map<Int, Double>): CueCrossings = CueCrossings(weights).also { copy ->
        for ((cueId, others) in sides) {
            copy.sides[cueId] = others.mapValuesTo(HashMap()) { (_, side) ->
                Side(side.baseShare, side.baseWeight).apply { share = side.share }
            }
        }
        copy.leaving.putAll(leaving)
        copy.turns.putAll(turns)
        copy.stands.putAll(stands)
        copy.moment = moment
        for ((cueId, levels) in dark) copy.dark[cueId] = HashSet(levels)
    }

    fun clear() {
        sides.clear()
        leaving.clear()
        turns.clear()
        stands.clear()
        dark.clear()
    }

    private fun part(a: Int, b: Int) {
        for ((cueId, other) in listOf(a to b, b to a)) {
            val of = sides[cueId] ?: continue
            of.remove(other)
            if (of.isEmpty()) sides.remove(cueId)
        }
    }

    private fun rebase(cueId: Int) {
        sides[cueId]?.forEach { (other, side) ->
            rebase(side, cueId)
            rebase(sides.getValue(other).getValue(cueId), other)
        }
    }

    private fun rebase(side: Side, cueId: Int) {
        side.baseShare = side.share
        side.baseWeight = weightOf(cueId)
    }

    private fun update(a: Int, sideA: Side, b: Int, sideB: Side) {
        val aLeaves = leaving[a] == true
        val bLeaves = leaving[b] == true
        when {
            aLeaves && bLeaves -> {
                sideA.share = sideA.baseShare * kept(sideA, a)
                sideB.share = sideB.baseShare * kept(sideB, b)
            }
            bLeaves -> cross(sideA, a, sideB, b)
            aLeaves -> cross(sideB, b, sideA, a)
            // Both coming in: neither takes from the other, so what they made together stands until one passes it.
        }
    }

    private fun cross(incoming: Side, incomingCue: Int, outgoing: Side, outgoingCue: Int) {
        val toCome = if (incoming.baseWeight >= 1.0) 1.0 else (1.0 - weightOf(incomingCue)) / (1.0 - incoming.baseWeight)
        incoming.share = 1.0 - (1.0 - incoming.baseShare) * toCome
        outgoing.share = outgoing.baseShare * minOf(kept(outgoing, outgoingCue), toCome)
    }

    /** How much of the weight it had when the pair last turned [cueId], going out, still has. */
    private fun kept(side: Side, cueId: Int): Double = if (side.baseWeight <= 0.0) 0.0 else weightOf(cueId) / side.baseWeight

    private fun weightOf(cueId: Int): Double = weights[cueId] ?: 1.0
}
