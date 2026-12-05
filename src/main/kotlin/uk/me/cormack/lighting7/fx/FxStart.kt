package uk.me.cormack.lighting7.fx

/**
 * Where an FX is in its cycle when it is pressed (moving-head-fx plan D13): on its master's grid
 * ([FREE]), at its first step now ([RESTART]), or at its first step on the master's next beat or
 * next fourth beat ([NEXT_BAR], *Next 4th beat*: a master has no time signature), holding that step
 * until then. Only a spawn anchors: an instance standing in for a running one keeps its anchor
 * ([FxInstance.anchorTick]). A wall-clock FX has no beat, so the two `NEXT_` forms run as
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
            NEXT_BAR -> (MasterClock.TICKS_PER_BEAT * CycleLength.FOUR_BEATS).toLong()
        }

    /**
     * The master tick a beat FX first passed at [tick] counts from: [tick], or the next boundary at or
     * after it, counted from its master's [originTick] so it is a tick its master's beat event fires on
     * and a fourth beat is counted from the last Resync.
     */
    fun anchorAt(tick: Long, originTick: Long = FxPhase.ORIGIN_TICK): Long {
        val grid = gridTicks
        if (grid <= 0L) return tick
        return originTick + Math.floorDiv(tick - originTick + grid - 1, grid) * grid
    }

    /**
     * Whether [anchorTick] is off the grid counted from [originTick]: an anchor taken before a Resync
     * moved the origin, which a start still waiting for it takes again on the new grid.
     */
    fun offGrid(anchorTick: Long, originTick: Long): Boolean {
        val grid = gridTicks
        return grid > 0L && Math.floorMod(anchorTick - originTick, grid) != 0L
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
