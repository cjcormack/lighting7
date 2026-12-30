package uk.me.cormack.lighting7.fx

/**
 * The ids a **stage hold** publishes its rows under in [CueAssignmentLayer].
 *
 * A GO during its own stack's GO fade starts from what the stage shows: what the stack's cues compose
 * to at that instant is kept as one set of rows, which is the new fade's outgoing side
 * ([CueCrossfadeDriver.interrupt]). A stack has at most one hold, since a new one takes the last one in,
 * and the two ids of a stack alternate so a tick of the fade cut short never finds the new hold's rows.
 *
 * The ids sit between Move in dark's places and the pad holds, and are no cue's.
 */
internal object StageHold {
    private const val BASE = 750_000_000

    /** [stackId]'s two ids. */
    fun idsFor(stackId: Int): IntArray = intArrayOf(-BASE - 2 * stackId, -BASE - 2 * stackId - 1)

    fun isHold(cueId: Int): Boolean = cueId < -BASE && !PadHolds.isPadCueId(cueId)

    /** The stack whose hold [cueId] is, or null when it is none. */
    fun stackOf(cueId: Int): Int? = if (isHold(cueId)) (-cueId - BASE) / 2 else null
}
