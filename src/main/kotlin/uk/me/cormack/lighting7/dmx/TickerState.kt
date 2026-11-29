package uk.me.cormack.lighting7.dmx

import kotlinx.coroutines.ObsoleteCoroutinesApi
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.ticker
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt

/**
 * One channel's fade, or with [ChannelChange.fine] a 16-bit value's: the coarse and fine bytes split
 * from one interpolated value each step. It writes a channel only while [ArtNetController.writeEpochs]
 * holds the count it started on ([epoch], [fineEpoch]), so a later write to either channel wins.
 */
@OptIn(ObsoleteCoroutinesApi::class)
internal class TickerState(
    private val controller: ArtNetController,
    coroutineContext: CoroutineContext,
    private val channelNo: Int,
    numberOfSteps: Int,
    channelUpdatePayload: ChannelUpdatePayload,
    private val epoch: Long,
    private val fineEpoch: Long?,
) {
    val ticker: ReceiveChannel<Unit>

    private val targetValue: UByte
    private val startValue: UByte
    private val curve: EasingCurve

    private val fine: ChannelChange.Fine?
    private val startSixteen: Int
    private val targetSixteen: Int

    private val startMs: Long
    private val fadeMs: Long

    private var lastSetValue: UByte

    init {
        val currentValue = controller.currentValues[channelNo] ?: 0u
        val stepMs = channelUpdatePayload.change.fadeMs / numberOfSteps

        startValue = currentValue
        lastSetValue = currentValue

        targetValue = channelUpdatePayload.change.newValue
        curve = channelUpdatePayload.change.curve
        fine = channelUpdatePayload.change.fine?.takeIf { fineEpoch != null }
        startSixteen = currentValue.toInt() * 256 + (fine?.let { controller.currentValues[it.channelNo]?.toInt() } ?: 0)
        targetSixteen = targetValue.toInt() * 256 + (fine?.newValue?.toInt() ?: 0)
        ticker = ticker(stepMs, context = coroutineContext)
        startMs = System.currentTimeMillis()
        fadeMs = channelUpdatePayload.change.fadeMs
    }

    suspend fun setValue(currentTickTimeMs: Long = System.currentTimeMillis() - startMs): Boolean {
        if (controller.writeEpochs.get(channelNo) != epoch) {
            ticker.cancel()
            return true
        }
        val hasFinished = currentTickTimeMs >= fadeMs
        if (hasFinished) ticker.cancel()
        // Progress as a ratio of elapsed time to total fade time, eased by the curve.
        val progress = if (hasFinished) 1.0 else currentTickTimeMs.toDouble() / fadeMs.toDouble()

        val newValue: UByte
        if (fine != null) {
            val sixteen = if (hasFinished) targetSixteen
            else curve.interpolate(startSixteen.toDouble(), targetSixteen.toDouble(), progress).roundToInt().coerceIn(0, 0xFFFF)
            newValue = (sixteen shr 8).toUByte()
            if (controller.writeEpochs.get(fine.channelNo) == fineEpoch) {
                controller.currentValues[fine.channelNo] = (sixteen and 0xFF).toUByte()
            }
        } else {
            newValue = if (hasFinished) targetValue else curve.interpolate(startValue, targetValue, progress)
        }

        // Fade steps only update the buffer. They used to nudge the controller's transmit
        // channel per interpolation step; under continuous streaming the loop samples this
        // buffer every frame regardless, so each fade step is picked up by the next tick.
        // At `fadeTickMs` = 10 ms the fade computes finer than the wire rate either way.
        if (newValue != lastSetValue) {
            controller.currentValues[channelNo] = newValue
            lastSetValue = newValue
        }

        return hasFinished
    }
}
