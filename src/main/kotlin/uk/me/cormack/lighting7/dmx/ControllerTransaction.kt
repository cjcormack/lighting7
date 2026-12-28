package uk.me.cormack.lighting7.dmx

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import uk.me.cormack.lighting7.perf.DeskMetrics

class ControllerTransaction(controllers: List<DmxController>) {
    // Per-universe staging. Reads fall through to the controller's own `currentValues` for any
    // channel not yet staged, so we don't pay an O(channels-per-universe) `toMutableMap()` copy
    // per transaction — a hot-path win since the FX engine opens one transaction per tick.
    private class UniverseState(
        val controller: DmxController,
        val valuesToSet: MutableMap<Int, ChannelChange>,
    ) {
        /** A staged 16-bit change's fine channel → its coarse channel. */
        val fineOwners = HashMap<Int, Int>(0)
    }

    private val universeState = controllers.associate {
        it.universe to UniverseState(it, mutableMapOf())
    }

    fun setValues(universe: Universe, valuesToSet: List<Pair<Int, ChannelChange>>) {
        valuesToSet.forEach {
            setValue(universe, it.first, it.second)
        }
    }

    /** Stages [channelChange]; between a 16-bit change and a write to its fine channel, the later one sets the fine. */
    fun setValue(universe: Universe, channelNo: Int, channelChange: ChannelChange) {
        val state = checkNotNull(universeState[universe])
        if (state.fineOwners.isNotEmpty()) {
            state.fineOwners.remove(channelNo)?.let { coarse ->
                state.valuesToSet[coarse]?.let { state.valuesToSet[coarse] = it.copy(fine = null) }
            }
            state.valuesToSet[channelNo]?.let { old ->
                old.fine?.let { oldFine ->
                    state.fineOwners.remove(oldFine.channelNo)
                    if (channelChange.fine?.channelNo != oldFine.channelNo) {
                        state.valuesToSet[oldFine.channelNo] = ChannelChange(oldFine.newValue, old.fadeMs, old.curve)
                    }
                }
            }
        }
        channelChange.fine?.let { fine ->
            state.valuesToSet.remove(fine.channelNo)
            state.fineOwners[fine.channelNo] = channelNo
        }
        state.valuesToSet[channelNo] = channelChange
    }

    fun setValue(universe: Universe, channelNo: Int, channelValue: UByte, fadeMs: Long = 0L, curve: EasingCurve = EasingCurve.LINEAR) {
        setValue(universe, channelNo, ChannelChange(channelValue, fadeMs, curve))
    }

    fun getValue(universe: Universe, channelNo: Int): UByte {
        val state = checkNotNull(universeState[universe])
        state.valuesToSet[channelNo]?.let { return it.newValue }
        state.fineOwners[channelNo]?.let { coarse -> state.valuesToSet[coarse]?.fine?.let { return it.newValue } }
        return state.controller.getValue(channelNo)
    }

    /** The controller's own value, mid-ramp included, ignoring anything staged. */
    fun standingValue(universe: Universe, channelNo: Int): UByte =
        checkNotNull(universeState[universe]).controller.getValue(channelNo)

    /**
     * Blocking commit. Delegates to [applySuspend] via `runBlocking`. Retained for
     * callers that aren't in a coroutine context (e.g. tests, legacy script code).
     * Hot writer paths should prefer [applySuspend] directly.
     */
    fun apply(): Map<Universe, Map<Int, UByte>> = runBlocking { applySuspend() }

    /**
     * Suspend commit — runs each universe's `setValuesSuspend` concurrently and
     * returns once all have acknowledged. Callers in a coroutine context pay no
     * `runBlocking` cost and can compose this with other suspend work.
     */
    suspend fun applySuspend(): Map<Universe, Map<Int, UByte>> {
        if (universeState.values.any { it.valuesToSet.isNotEmpty() }) {
            val started = System.nanoTime()
            coroutineScope {
                for (state in universeState.values) {
                    if (state.valuesToSet.isEmpty()) continue
                    launch { state.controller.setValuesSuspend(state.valuesToSet.toList()) }
                }
            }
            DeskMetrics.global.dmxApplyWait.record(System.nanoTime() - started)
        }

        return universeState.mapValues { entry ->
            val staged = entry.value.valuesToSet
            if (staged.isEmpty()) {
                emptyMap()
            } else {
                buildMap {
                    for ((channel, change) in staged) {
                        put(channel, change.newValue)
                        change.fine?.let { put(it.channelNo, it.newValue) }
                    }
                }
            }
        }
    }

    fun <T: Any> use(block: (it: ControllerTransaction) -> T) {
        block(this)
        apply()
    }
}
