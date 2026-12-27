package uk.me.cormack.lighting7.fixture

/**
 * Where a fade of a slider steps instead of running through the levels between: a channel that is a
 * list, one with a normal range and other things outside it, or a strobe's bands. A slider with none
 * ([Fixture.Attribute.step] null) fades from any level to any other.
 */
sealed interface SliderStep {
    /** Whether a fade from [from] to [to] would run through levels that mean something else. */
    fun crosses(from: Int, to: Int): Boolean

    /**
     * Whether an FX over [beneath] never mixes with it, taking the channel over from half weight as on a
     * setting. Null is a level the caller does not know.
     */
    fun takesOverFrom(beneath: Int?): Boolean

    /** Whether [level] shuts the light off. */
    fun closedAt(level: Int): Boolean = false

    /** Every level is a choice of its own: a control mode, a pattern, a macro. */
    data object Choices : SliderStep {
        override fun crosses(from: Int, to: Int): Boolean = from != to
        override fun takesOverFrom(beneath: Int?): Boolean = true
    }

    /** Smooth inside [range], and something else outside it. */
    data class InRange(val range: IntRange) : SliderStep {
        override fun crosses(from: Int, to: Int): Boolean = from != to && (from !in range || to !in range)
        override fun takesOverFrom(beneath: Int?): Boolean = beneath != null && beneath !in range
    }

    /** A strobe's [bands], each its own setting. */
    data class Bands(val bands: List<StrobeBandSpec>) : SliderStep {
        override fun crosses(from: Int, to: Int): Boolean = bandOf(from) != bandOf(to)
        override fun takesOverFrom(beneath: Int?): Boolean = true
        override fun closedAt(level: Int): Boolean = bands.getOrNull(bandOf(level))?.kind == StrobeKind.CLOSED

        private fun bandOf(level: Int): Int = bands.indexOfFirst { level in it }
    }

    companion object {
        /** What [attribute] declares, or null for one that fades throughout, and for a setting. */
        fun of(attribute: Fixture.Attribute): SliderStep? = when {
            attribute.settingBacked -> null
            attribute.strobeBands.isNotEmpty() -> Bands(attribute.strobeBands)
            attribute.choices -> Choices
            else -> rangeOf(attribute)?.let(::InRange)
        }

        /** The normal range; one that starts at 1 takes in 0, which is the function's own off or open. */
        private fun rangeOf(attribute: Fixture.Attribute): IntRange? {
            val ends = listOfNotNull(attribute.speedFastest, attribute.speedSlowest)
            val from = attribute.activeMin ?: ends.minOrNull() ?: 0
            val to = attribute.activeMax ?: ends.maxOrNull() ?: attribute.timingFastFrom?.minus(1) ?: 255
            return ((if (from == 1) 0 else from)..to).takeIf { it != 0..255 }
        }

        /** [attribute]'s on [head]: null where it fades throughout, or [head] has no such slider. */
        fun of(head: GroupableFixture, attribute: String): SliderStep? =
            FixtureAttributeCatalogue.of(head::class).byName[attribute]?.step
    }
}
