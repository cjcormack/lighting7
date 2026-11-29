package uk.me.cormack.lighting7.dmx

/**
 * Represents a change to a DMX channel value with optional fade and easing.
 *
 * @param newValue The target DMX value (0-255)
 * @param fadeMs Duration of the fade in milliseconds (0 for instant)
 * @param curve The easing curve to use for the fade (defaults to LINEAR)
 * @param fine The fine byte of a 16-bit value whose coarse byte is [newValue]: one ramp moves both as
 *   one value, so a fade across a coarse step never steps back.
 */
data class ChannelChange(
    val newValue: UByte,
    val fadeMs: Long,
    val curve: EasingCurve = EasingCurve.LINEAR,
    val fine: Fine? = null,
) {
    /** A 16-bit value's fine channel, on the coarse channel's universe, and its target. */
    data class Fine(val channelNo: Int, val newValue: UByte)
}
