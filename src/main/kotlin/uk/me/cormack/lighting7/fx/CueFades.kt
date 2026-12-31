package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fx.CueAssignmentResolver.FadeWeights
import uk.me.cormack.lighting7.models.ColourPath

/**
 * Where each fading cue stands on every part of the rig.
 *
 * With no lanes running the rig is one [Field]: a cue has one weight, and any two cues one pair of shares
 * ([CueCrossings]). While a GO plays a [TransitionPlan] it is divided into fields, each holding the
 * (target, family) keys that every running plan times alike, so what arrives early arrives, crosses and
 * steps on its own. Once no plan runs and nothing fades the fields are one again.
 *
 * Not thread-safe: [CueAssignmentLayer] reads and writes it under the publish lock.
 */
internal class CueFades {
    /** Part of the rig that fades as one. */
    private class Field(val weights: HashMap<Int, Double>, val crossings: CueCrossings) {
        /** The lanes each running plan puts this field on. */
        val lanes = HashMap<TransitionPlan, TransitionPlan.Lanes>()

        /** The weight a cue's fade here started from, where that is not its move's own ([mark]). */
        val from = HashMap<Int, Double>()

        /** Whether a cue shows its stepped settings, where its lane says when they change. */
        val shows = HashMap<Int, Boolean>()

        /** The way a cue's colour crosses, where its lane has it go round the wheel. */
        val paths = HashMap<Int, ColourPath>()

        /** The cues whose fade here was cut short part way, which keep the way their colour was going. */
        val keeps = HashSet<Int>()

        fun copy(): Field {
            val copied = HashMap(weights)
            return Field(copied, crossings.copyOnto(copied)).also {
                it.lanes.putAll(lanes)
                it.from.putAll(from)
                it.shows.putAll(shows)
                it.paths.putAll(paths)
                it.keeps.addAll(keeps)
            }
        }

        fun arrive(cueId: Int) {
            weights.remove(cueId)
            from.remove(cueId)
            shows.remove(cueId)
            paths.remove(cueId)
            keeps.remove(cueId)
            crossings.arrive(cueId)
        }

        fun forget(cueId: Int) {
            weights.remove(cueId)
            from.remove(cueId)
            shows.remove(cueId)
            paths.remove(cueId)
            keeps.remove(cueId)
            crossings.forget(cueId)
        }

        /** Where [move] puts its cue here. */
        fun weightIn(move: Move): Double {
            val from = from[move.cueId]
            if (from == null && move.frame == null) return move.weight
            val progress = move.frame?.progress(laneOf(move)) ?: move.progress ?: return move.weight
            return if (move.leaves) (from ?: move.from) * (1.0 - progress) else (from ?: move.from).let { it + (1.0 - it) * progress }
        }

        fun showsIn(move: Move): Boolean? = move.frame?.changed(laneOf(move))?.let { it != move.leaves }

        /** Give [move]'s cue its lane's colour path, none once it is fully in, and answer whether that is another. One that [keeps] its own is left. */
        fun takePath(move: Move): Boolean {
            if (move.cueId in keeps) return false
            val arrived = !move.leaves && move.cueId !in weights
            val path = if (arrived) null else move.frame?.colourPath(laneOf(move))?.takeIf { it != ColourPath.STRAIGHT }
            return (if (path == null) paths.remove(move.cueId) else paths.put(move.cueId, path)) != path
        }

        private fun laneOf(move: Move): Int = lanes.getValue(move.frame!!.plan).let { if (move.released) it.released else it.own }
    }

    /**
     * One cue's place in its fade at one tick. [weight] is where the whole rig stands, or, with a [frame] of the
     * plan the fade plays, what [progress] comes to on each field from [from]. A [released] cue is one a stack the
     * GO let go of is taking down.
     */
    class Move(
        val cueId: Int,
        val leaves: Boolean,
        val weight: Double,
        val from: Double = if (leaves) 1.0 else 0.0,
        val progress: Double? = null,
        val frame: TransitionPlan.Frame? = null,
        val released: Boolean = false,
    )

    private var fields: List<Field> = listOf(HashMap<Int, Double>().let { Field(it, CueCrossings(it)) })

    /** The field of a key none of [byKey] is for, by [AttributeFamily.ordinal]. */
    private var byFamily: Array<Field> = Array(AttributeFamily.entries.size) { fields.single() }

    /** Target → its field by [AttributeFamily.ordinal], null where [byFamily] has it. */
    private var byKey: Map<String, Array<Field?>> = emptyMap()

    private val plans = HashSet<TransitionPlan>()

    private val split: Boolean get() = fields.size > 1

    /** [weights] of divided fields, which read their maps live, until the fields change. */
    private var divided: FadeWeights? = null

    val isEmpty: Boolean get() = fields.all { it.weights.isEmpty() }

    /** Every cue's weights as they stand. */
    fun weights(levelFx: LevelFx?): FadeWeights {
        if (!split) return of(fields.single(), levelFx)
        divided?.let { if (it.levelFx === levelFx) return it }
        val byField = fields.associateWith { of(it, levelFx) }
        val parts = object : FadeWeights.Parts {
            private val families = Array(byFamily.size) { byField.getValue(byFamily[it]) }
            private val keys = byKey.mapValues { (_, row) -> Array(row.size) { i -> row[i]?.let(byField::getValue) } }

            override val all: Collection<FadeWeights> = byField.values

            override fun at(targetKey: String, family: AttributeFamily): FadeWeights =
                keys[targetKey]?.get(family.ordinal) ?: families[family.ordinal]
        }
        return FadeWeights(emptyMap(), crossings = null, levelFx = levelFx, parts = parts).also { divided = it }
    }

    private fun of(field: Field, levelFx: LevelFx?) =
        FadeWeights(field.weights, field.crossings, levelFx = levelFx, shows = field.shows, paths = field.paths)

    /** [cueId]'s weight where it is furthest from full, 1.0 once its fade is over everywhere. */
    fun weightOf(cueId: Int): Double = fields.minOf { it.weights[cueId] ?: 1.0 }

    /** [cueId]'s rows are at [weight] everywhere. */
    fun put(cueId: Int, weight: Double) {
        if (weight >= 1.0) return arrive(cueId)
        for (field in fields) {
            field.from.remove(cueId)
            field.shows.remove(cueId)
            field.paths.remove(cueId)
            field.keeps.remove(cueId)
            field.weights[cueId] = weight
            field.crossings.follow(listOf(cueId))
        }
    }

    /** [move]'s cue has its first rows part way through its fade: they stand where it has them. */
    fun put(move: Move) {
        for (field in fields) {
            field.from.remove(move.cueId)
            field.keeps.remove(move.cueId)
            field.weightIn(move).let { if (it < 1.0) field.weights[move.cueId] = it else field.arrive(move.cueId) }
            field.takePath(move)
        }
    }

    /** [cueId] is at full, just published or at the end of its fade. */
    fun arrive(cueId: Int) {
        for (field in fields) field.arrive(cueId)
        join()
    }

    /** [cueId]'s rows have gone. */
    fun forget(cueId: Int) {
        for (field in fields) field.forget(cueId)
        join()
    }

    fun clear() {
        for (field in fields) {
            field.weights.clear()
            field.from.clear()
            field.shows.clear()
            field.paths.clear()
            field.keeps.clear()
            field.crossings.clear()
        }
        join()
    }

    /** What [advance] did: whether any weight moved, and whether any cue reached full. */
    class Advanced(val changed: Boolean, val arrived: Boolean)

    /** Take every cue of [moves] to where it now stands. */
    fun advance(moves: List<Move>): Advanced {
        val leaving = moves.filter { it.leaves }.mapTo(HashSet()) { it.cueId }
        var changed = false
        var arrived = false
        for (field in fields) {
            val weights = DoubleArray(moves.size) { field.weightIn(moves[it]).coerceIn(0.0, 1.0) }
            val fading = ArrayList<Int>(moves.size)
            for ((i, move) in moves.withIndex()) if (move.leaves || weights[i] < 1.0) fading += move.cueId
            field.crossings.turn(fading, leaving)
            for ((i, move) in moves.withIndex()) {
                val weight = weights[i]
                if ((field.weights[move.cueId] ?: 1.0) != weight) {
                    if (weight >= 1.0) {
                        field.arrive(move.cueId)
                        arrived = true
                    } else {
                        field.weights[move.cueId] = weight
                    }
                    changed = true
                } else if (weight >= 1.0 && !move.leaves && field.crossings.leaves(move.cueId)) {
                    // Back on before it had begun to go here. [Field.from] stays: it is what holds the cue at full.
                    field.shows.remove(move.cueId)
                    field.crossings.arrive(move.cueId)
                    arrived = true
                    changed = true
                }
                if (field.takePath(move)) changed = true
                val shows = field.showsIn(move)
                if (shows != null) {
                    if (field.shows.put(move.cueId, shows) != shows) changed = true
                } else if (move.cueId !in field.from) {
                    // One cut short part way along its lane keeps showing what it showed.
                    field.shows.remove(move.cueId)
                }
            }
            field.crossings.follow(fading)
        }
        if (arrived) join()
        return Advanced(changed, arrived)
    }

    /**
     * [cueIds] start a fade from where each stands, which differs from field to field. With [frame] they join a
     * plan part way: what is left of each lane takes them the rest of the way out.
     */
    fun mark(cueIds: Collection<Int>, frame: TransitionPlan.Frame? = null) {
        if (byKey.isEmpty() && frame == null) return
        for (field in fields) for (cueId in cueIds) {
            val done = frame?.progress(field.lanes.getValue(frame.plan).released) ?: 0.0
            val stands = field.weights[cueId] ?: 1.0
            field.from[cueId] = if (done >= 1.0) 0.0 else stands / (1.0 - done)
            if (stands > 0.0 && stands < 1.0) field.keeps += cueId else field.keeps -= cueId
        }
    }

    /** Divide the fields so that every key moves on its own lane of [plan]. Moves nothing. */
    fun install(plan: TransitionPlan) {
        if (!plans.add(plan)) return
        val parts = HashMap<Pair<Field, TransitionPlan.Lanes>, Field>()
        fun part(field: Field, lanes: TransitionPlan.Lanes) =
            parts.getOrPut(field to lanes) { field.copy().also { it.lanes[plan] = lanes } }

        val families = AttributeFamily.entries
        val keys = HashMap<String, Array<Field?>>()
        for (target in byKey.keys + plan.targets) {
            val held = byKey[target]
            keys[target] = Array(families.size) { i ->
                if (held?.get(i) == null && !plan.times(target, families[i])) null
                else part(held?.get(i) ?: byFamily[i], plan.lanesOf(target, families[i]))
            }
        }
        byFamily = Array(families.size) { part(byFamily[it], plan.lanesOf(families[it])) }
        byKey = keys
        fields = parts.values.toList()
        divided = null
    }

    /** [plan] has run its course, or was cut short. */
    fun drop(plan: TransitionPlan) {
        if (!plans.remove(plan)) return
        for (field in fields) field.lanes.remove(plan)
        join()
    }

    /** One field again, once nothing tells them apart. */
    private fun join() {
        if (plans.isNotEmpty() || (!split && byKey.isEmpty())) return
        if (fields.any { it.weights.isNotEmpty() || !it.crossings.still }) return
        val one = byFamily[AttributeFamily.INTENSITY.ordinal].apply { from.clear(); shows.clear(); paths.clear(); keeps.clear() }
        fields = listOf(one)
        byFamily = Array(byFamily.size) { one }
        byKey = emptyMap()
        divided = null
    }
}
