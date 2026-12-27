package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fixture.CompositionRule
import uk.me.cormack.lighting7.fixture.SliderStep
import uk.me.cormack.lighting7.midi.AttributeChannelResolver
import uk.me.cormack.lighting7.midi.Heads
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.show.Fixtures

/**
 * **Playback levels** (busk-surface-mcp plan D14): a group's or a fixture's attribute — its intensity,
 * as a rule — held as playback at a level a fader sets, the surface's playback fader.
 *
 * Each level is a Layer 4 contributor of its own, held the way a pad hold is: rows holding each head's
 * value at the level's share of its range, at a loose priority taken when the level rises from 0 — above
 * every stack, among the loose presses by press order, below the programmer. So a fader at half puts half
 * of each head's range on stage. An LTP key ignores a lone contributor's weight, so its rows carry the
 * share in their value; an intensity's rows, and a dimmerless head's colour mix ([HeadIntensity]), carry
 * the full value at the level as each row's own weight instead, so an intensity composes HTP with the
 * stacks under it and a dimmerless colour fades up from black, or from a colour a stack holds beneath
 * (`CueAssignmentResolver.composeLtp`). Its ids sit in the pad holds' band ([PadHolds.isPadCueId]), so no
 * reader keyed by cue id takes one for a stored cue or a Move in dark contributor, but unlike a pad it
 * keeps each key's own rule. Clear, Record and Update read the programmer, so none of them sees a playback
 * level. At 0 its rows go.
 *
 * Runtime only; a same-project reload carries the levels ([uk.me.cormack.lighting7.show.ShowCarry]).
 */
class PlaybackLevels internal constructor(
    private val cueLayer: CueAssignmentLayer,
    private val fixtures: () -> Fixtures,
    /** A fresh loose seq ([CueHolds.mintLooseSeq]): where a level composes among the loose presses. */
    private val mintSeq: () -> Long,
) {
    /** One level: a group or fixture and the attribute it holds. */
    data class Key(val target: CueTargetDto, val attribute: String)

    private data class Level(val cueId: Int, val seq: Long, val weight: Double)

    private val lock = Any()
    private val levels = HashMap<Key, Level>()
    private var ordinal = 0
    private val revision = MutableStateFlow(0L)

    /** Moves on every change to a level: the surfaces' playback faders re-read [levelOf]. */
    val changes: StateFlow<Long> get() = revision

    /** [key]'s level, 0–1; 0 when it holds nothing. */
    fun levelOf(key: Key): Double = synchronized(lock) { levels[key]?.weight ?: 0.0 }

    /** Every level above 0: what a reload carries. */
    fun snapshot(): Map<Key, Double> = synchronized(lock) { levels.mapValues { it.value.weight } }

    /**
     * Set [key] to [weight], 0–1. Answers false when the target reaches no head with the attribute,
     * which holds nothing; a level of 0 always answers true.
     */
    fun set(key: Key, weight: Double): Boolean {
        val level = weight.coerceIn(0.0, 1.0)
        synchronized(lock) {
            val held = levels[key]
            if (level <= 0.0) {
                if (held != null) {
                    levels.remove(key)
                    cueLayer.setAssignments(held.cueId, emptyList())
                    revision.update { it + 1 }
                }
                return true
            }
            if (held != null && held.weight == level && cueLayer.hasAssignments(held.cueId)) return true
            val next = held?.copy(weight = level) ?: Level(PLAYBACK_CUE_BASE - ++ordinal, mintSeq(), level)
            val rows = rowsFor(key, next)
            if (rows.isEmpty()) {
                if (held != null) {
                    levels.remove(key)
                    cueLayer.setAssignments(held.cueId, emptyList())
                    revision.update { it + 1 }
                }
                return false
            }
            levels[key] = next
            cueLayer.setAssignments(next.cueId, rows)
            revision.update { it + 1 }
            return true
        }
    }

    /** Put [carried] back, each at its level: a reload's carry. */
    internal fun restore(carried: Map<Key, Double>) {
        for ((key, weight) in carried) set(key, weight)
    }

    private fun rowsFor(key: Key, level: Level): List<CueAssignmentResolver.Assignment> {
        val subject = when (TargetRef.ofOrNull(key.target.type, key.target.key)) {
            is TargetRef.Group -> Subject.Group(key.target.key)
            is TargetRef.Fixture -> Subject.Fixture(key.target.key)
            null -> return emptyList()
        }
        val priority = CueHolds.loosePriority(level.seq)
        return Heads.of(fixtures(), subject, key.attribute).mapNotNull { head ->
            val (category, rule) = fixtureCategoryFor(head.fixture, key.attribute) ?: return@mapNotNull null
            val colourIsIntensity = HeadIntensity.colourIsIntensity(head.fixture, canonicalAttributeName(key.attribute))
            val byWeight = colourIsIntensity ||
                (rule.takeUnless { it == CompositionRule.UNSET } ?: category.defaultComposition) == CompositionRule.HTP
            val share = if (byWeight) 1.0 else level.weight
            val value = AttributeChannelResolver.levelAttributeValue(
                head.fixture, key.attribute, share, roundDown = category == AttributeCategory.STROBE,
            ) ?: return@mapNotNull null
            CueAssignmentResolver.Assignment(
                cueId = level.cueId,
                priority = priority,
                fadeWeight = if (byWeight) level.weight else 1.0,
                targetKey = head.fixture.targetKey,
                targetIsGroup = head.sourceGroup != null,
                attribute = canonicalAttributeName(key.attribute),
                category = category,
                compositionOverride = rule,
                value = value,
                bundleRole = bundleRoleOf(head.fixture, key.attribute),
                colourIsIntensity = colourIsIntensity,
                strobe = StrobeHead.of(head.fixture, canonicalAttributeName(key.attribute)),
                step = SliderStep.of(head.fixture, canonicalAttributeName(key.attribute)),
            )
        }
    }

    companion object {
        /** The top of the playback levels' ids: deep in the pad holds' band, below every pad a show run mints. */
        const val PLAYBACK_CUE_BASE = -1_500_000_000

        /** Whether [cueId] is a playback level's contributor. */
        fun isPlaybackLevelCueId(cueId: Int?): Boolean = cueId != null && cueId <= PLAYBACK_CUE_BASE
    }
}
