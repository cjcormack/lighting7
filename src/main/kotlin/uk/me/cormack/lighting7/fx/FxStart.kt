package uk.me.cormack.lighting7.fx

/**
 * Where an FX is in its cycle when it is pressed (moving-head-fx plan D13): on its master's grid
 * ([FREE]), at its first step now ([RESTART]), or at its first step on the master's next beat or bar,
 * holding that step until then. Only a spawn anchors: an instance standing in for a running one keeps
 * its anchor ([FxInstance.anchorTick]). A wall-clock FX has no beat, so the two `NEXT_` forms run as
 * [RESTART] there.
 */
enum class FxStart {
    FREE,
    RESTART,
    NEXT_BEAT,
    NEXT_BAR,
    ;

    /** Whether the FX counts from its own anchor rather than its master's origin ([FxPhase.ORIGIN_TICK]). */
    val anchored: Boolean get() = this != FREE

    /** The beat grid a `NEXT_` form waits for, in master ticks; 0 for one that starts at once. */
    val gridTicks: Long
        get() = when (this) {
            FREE, RESTART -> 0L
            NEXT_BEAT -> MasterClock.TICKS_PER_BEAT.toLong()
            NEXT_BAR -> (MasterClock.TICKS_PER_BEAT * CycleLength.ONE_BAR).toLong()
        }

    /**
     * The master tick a beat FX first passed at [tick] counts from: [tick], or the next boundary at or
     * after it, counted from [FxPhase.ORIGIN_TICK] so it is a tick its master's beat event fires on.
     */
    fun anchorAt(tick: Long): Long {
        val grid = gridTicks
        if (grid <= 0L) return tick
        return FxPhase.ORIGIN_TICK + Math.floorDiv(tick - FxPhase.ORIGIN_TICK + grid - 1, grid) * grid
    }

    companion object {
        /** What a stored FX naming no start means: every row written before the start existed. */
        val STORED_DEFAULT = FREE

        /** The start [name] spells (any case), or null. */
        fun byName(name: String): FxStart? = entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

        /** A stored column's value: [STORED_DEFAULT] when null or unknown. */
        fun stored(name: String?): FxStart = name?.let(::byName) ?: STORED_DEFAULT

        /** What a home stores for [start]: null for [STORED_DEFAULT], so an unchanged row stays as it was. */
        fun toStored(start: FxStart): String? = start.takeIf { it != STORED_DEFAULT }?.name

        /** [raw], a write boundary has checked, as a row stores it: `restart` as `RESTART`, `FREE` as null. */
        fun canonical(raw: String?): String? = toStored(stored(raw))
    }
}
