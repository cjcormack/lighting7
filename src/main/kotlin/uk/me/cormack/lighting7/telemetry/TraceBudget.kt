package uk.me.cormack.lighting7.telemetry

/**
 * At most [perSecond] transactions in each second, for a door a sender or a hand can flood (OSC, a
 * surface): past the budget the work runs untraced, so a flood cannot spend the trace quota.
 */
class TraceBudget(private val perSecond: Int, private val nanoTime: () -> Long = System::nanoTime) {
    private var secondStart = Long.MIN_VALUE
    private var taken = 0

    /** Whether one more transaction fits in this second; counts it if so. */
    fun take(): Boolean = synchronized(this) {
        val now = nanoTime()
        if (secondStart == Long.MIN_VALUE || now - secondStart >= 1_000_000_000L) {
            secondStart = now
            taken = 0
        }
        taken++ < perSecond
    }
}
