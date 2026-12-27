package uk.me.cormack.lighting7.fixture.dmx

import uk.me.cormack.lighting7.dmx.ChannelChange
import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.attribute.Slider

/**
 * DMX implementation of Slider for controlling a single DMX channel.
 *
 * For single fixtures, `value` always returns the actual channel value (never null).
 * The nullable return type in the interface is for group compatibility.
 *
 * @param transaction The controller transaction context (required for read/write)
 * @param universe The DMX universe containing this channel
 * @param channelNo The channel number within the universe
 * @param min Minimum allowed value (clamped on set)
 * @param max Maximum allowed value (clamped on set)
 * @param rest What the channel sits at when nothing holds it: its Tier 5 baseline, and what a newly
 *             patched fixture's buffer starts at. 0 on almost every channel; a UV Power Flood's rows
 *             rest at full so its master alone lights it, and a strobe closed at 0 rests open.
 */
open class DmxSlider(
    val transaction: ControllerTransaction?,
    val universe: Universe,
    val channelNo: Int,
    val min: UByte = 0u,
    val max: UByte = 255u,
    val rest: UByte = 0u,
) : Slider {

    private val nonNullTransaction: ControllerTransaction
        get() = checkNotNull(transaction) {
            "Attempted to use fixture outside of a transaction"
        }

    /**
     * Current channel value.
     *
     * For single fixtures, this always returns the actual value (never null).
     * Setting to null is ignored.
     */
    override var value: UByte?
        get() = nonNullTransaction.getValue(universe, channelNo)
        set(newValue) {
            if (newValue != null) {
                val clamped = maxOf(min, minOf(newValue, max))
                nonNullTransaction.setValue(universe, channelNo, clamped)
            }
        }

    /** What the channel is sending, whatever this transaction has staged for it. */
    val standing: UByte get() = nonNullTransaction.standingValue(universe, channelNo)

    /**
     * Fade to the target value over the specified duration.
     *
     * @param value Target value to fade to (will be clamped to min/max range)
     * @param fadeMs Duration of the fade in milliseconds
     * @param curve The fade's shape
     */
    override fun fadeToValue(value: UByte, fadeMs: Long, curve: EasingCurve) {
        val clamped = maxOf(min, minOf(value, max))
        nonNullTransaction.setValue(universe, channelNo, clamped, fadeMs, curve)
    }

    /**
     * Fade this channel, the coarse byte, and [fine] to [value] and [fineValue] as one 16-bit value,
     * so the pair never steps back across a coarse step. Two byte fades where they are on different
     * universes.
     */
    fun fadeToValue(value: UByte, fine: DmxSlider, fineValue: UByte, fadeMs: Long, curve: EasingCurve) {
        if (fine.universe != universe || fine.channelNo == channelNo) {
            fadeToValue(value, fadeMs, curve)
            fine.fadeToValue(fineValue, fadeMs, curve)
            return
        }
        val clamped = maxOf(min, minOf(value, max))
        val fineChange = ChannelChange.Fine(fine.channelNo, maxOf(fine.min, minOf(fineValue, fine.max)))
        nonNullTransaction.setValue(universe, channelNo, ChannelChange(clamped, fadeMs, curve, fineChange))
    }
}
