package uk.me.cormack.lighting7.fx

/**
 * Common cycle lengths (terminology plan D1): the length of one FX cycle, in beats of its speed
 * master. [ONE_BEAT] (1.0) completes a cycle every beat; [FOUR_BEATS] (4.0) every four. A master has
 * no time signature, so the names count beats; [ONE_BAR] and [TWO_BARS] are aliases.
 */
object CycleLength {
    /** Eight beats. */
    const val EIGHT_BEATS = 8.0

    /** Four beats: a new FX's cycle where it names none. */
    const val FOUR_BEATS = 4.0

    /** Two beats. */
    const val TWO_BEATS = 2.0

    /** One beat. */
    const val ONE_BEAT = 1.0

    /** Half a beat. */
    const val HALF_BEAT = 0.5

    /** A third of a beat: a triplet. */
    const val THIRD_BEAT = 1.0 / 3.0

    /** A quarter of a beat. */
    const val QUARTER_BEAT = 0.25

    /** An eighth of a beat. */
    const val EIGHTH_BEAT = 0.125

    /** [EIGHT_BEATS], by its old name. */
    const val TWO_BARS = EIGHT_BEATS

    /** [FOUR_BEATS], by its old name. */
    const val ONE_BAR = FOUR_BEATS
}
