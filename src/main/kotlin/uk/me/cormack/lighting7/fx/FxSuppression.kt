package uk.me.cormack.lighting7.fx

/**
 * The one rule for "does this effect paint `(fixtureKey, attribute)` this tick?" — read by the
 * tick loops ([FxEngine]), by provenance ([ProvenanceService.compute]) and by the property-stack
 * read behind `programmer.keyStack` ([ProvenanceService.keyStack]).
 *
 * It exists as a pure function rather than as the engine's private helper it was because three
 * readers ask it, and the second rule a reader wrote for itself would drift from the engine's: the
 * fixture sheet's *held back* mark is only honest if it is computed by the code that holds the
 * effect back (fixture-fx-sheets plan W1, W4).
 *
 * Every input is passed in, so the answer depends on nothing but its arguments: [held] is one
 * programmer-suppression snapshot ([FxEngine.programmerSuppression] — empty while blind),
 * [topSeq] the date of the programmer's top value on a key ([FxEngine.programmerTopSeq]) and
 * [isLayerStomped] is [CueAssignmentLayer.isLayerStomped]. A caller wanting several answers to agree
 * takes the snapshot **once** and asks every question against it. [topSeq] is read live, since a
 * busk rewrites it on every write; a pass that straddles a write sees the new date one pass late.
 */
object FxSuppression {
    /**
     * Two independent reasons, and the order matters:
     *
     * 1. **Within-cue / within-stack stomp** — a higher layer with `stomp` set asserts this
     *    property, so this layer's effect is switched off on it. Checked *first*, and deliberately
     *    outside the programmer-band exemption below: a programmer layer's effects live in that band
     *    by construction, so exempting the band would make programmer stomp a no-op.
     * 2. **Programmer suppression** — [heldBackByProgrammer].
     * 3. **A later pad's value** — [heldBackByLaterPad].
     *
     * The reset pass has already put the layer below on the property, so a skipped apply *shows the
     * cooked value* rather than freezing the effect's last frame. That is what makes suppression
     * recoverable where removal would not be: the instance keeps running, and clearing the stomp or
     * the programmer entry brings it back with its phase intact.
     */
    fun isSuppressed(
        held: Map<String, Set<String>>,
        fixtureKey: String,
        attribute: String,
        effect: FxInstance,
        isLayerStomped: (FxInstance, String, String) -> Boolean,
        topSeq: ProgrammerTopSeq,
        looseTop: LooseTopPriority = LooseTopPriority.NONE,
    ): Boolean {
        if (isLayerStomped(effect, fixtureKey, attribute)) return true
        return heldBackByProgrammer(held, topSeq, fixtureKey, attribute, effect) ||
            heldBackByLaterPad(looseTop, fixtureKey, attribute, effect)
    }

    /**
     * Why [effect] does not paint `(fixtureKey, attribute)`, or null when it does: [isSuppressed]'s
     * two reasons and [BlindHold], asked in [KeyStackLayer.HeldBackReason]'s order, so the reason never
     * disagrees with the answer the compose pass acts on. Read by the property-stack read and the sampler.
     *
     * Last, [KeyStackLayer.HeldBackReason.REPLACED] while a replacing stack above leaves it less than
     * full ([replacedWeight], busk-stack plan D8) — unlike the others a weight, not a switch: the effect
     * paints at that share, and none at 0.
     */
    fun heldBackReason(
        held: Map<String, Set<String>>,
        blind: Boolean,
        fixtureKey: String,
        attribute: String,
        effect: FxInstance,
        isLayerStomped: (FxInstance, String, String) -> Boolean,
        topSeq: ProgrammerTopSeq,
        replacedWeight: Double = 1.0,
        looseTop: LooseTopPriority = LooseTopPriority.NONE,
    ): KeyStackLayer.HeldBackReason? = when {
        isLayerStomped(effect, fixtureKey, attribute) -> KeyStackLayer.HeldBackReason.STOMP
        heldBackByProgrammer(held, topSeq, fixtureKey, attribute, effect) -> KeyStackLayer.HeldBackReason.PROGRAMMER
        heldBackByLaterPad(looseTop, fixtureKey, attribute, effect) -> KeyStackLayer.HeldBackReason.LATER_PAD
        BlindHold.holds(blind, effect) -> KeyStackLayer.HeldBackReason.BLIND
        replacedWeight < 1.0 -> KeyStackLayer.HeldBackReason.REPLACED
        else -> null
    }

    /**
     * The programmer half alone: does the programmer's value on `(fixtureKey, attribute)` keep
     * [effect] from painting it? Values and FX are latest-takes-it (hall-notes D1–D4):
     *
     * - An effect below the programmer band is held back by any programmer entry on the key.
     * - A programmer-band effect blending `OVERRIDE` is held back where the top value's date
     *   ([ProgrammerStore.topSeq]) is later than its own [FxInstance.latestSeq]. Held back, not
     *   stopped: clearing the value, or *Bring to front*, lets it through with its phase.
     * - A programmer-band effect under any other blend rides on the value and is never held back.
     *
     * [held] is [ProgrammerStore.activeAttributesByFixture]'s answer, which names **property**
     * entries only, each holding back effects on its own key alone: a raw-channel sideband slot
     * holds a value but suppresses nothing, and a `pan` entry does not hold back a Circle keyed
     * `position`. Provenance reads this same predicate, of the key an effect paints, to decide
     * whether a programmer value or an effect is what is on stage (W4).
     */
    fun heldBackByProgrammer(
        held: Map<String, Set<String>>,
        topSeq: ProgrammerTopSeq,
        fixtureKey: String,
        attribute: String,
        effect: FxInstance,
    ): Boolean {
        if (held.isEmpty()) return false
        if (held[fixtureKey]?.contains(attribute) != true) return false
        if (!FxEngine.isProgrammerFxPriority(effect.priority)) return true
        if (effect.blendMode != BlendMode.OVERRIDE) return false
        val top = topSeq.of(fixtureKey, attribute) ?: return false
        return top > effect.latestSeq
    }

    /**
     * D2 inside the pad tier (hall-notes D6): an effect of a loose hold — a pad hold's or a cue pad's —
     * blending `OVERRIDE` is held back on `(fixtureKey, attribute)` while a later loose press's row wins
     * it, the press order being the loose priority ([CueHolds.loosePriority]). A loose row at the
     * effect's own priority is its own hold's, under it as a layer's value is under its effect; an
     * Add, Multiply, Max or Min effect rides on a later value, as in the programmer. Held back, not
     * stopped: letting the later pad go lets it through.
     */
    fun heldBackByLaterPad(looseTop: LooseTopPriority, fixtureKey: String, attribute: String, effect: FxInstance): Boolean {
        if (effect.blendMode != BlendMode.OVERRIDE || !CueHolds.isLoosePriority(effect.priority)) return false
        val top = looseTop.of(fixtureKey, attribute) ?: return false
        return top > effect.priority
    }
}

/** The priority of the loose-band row winning a key, or null: [LayerResolver.CueLayerSnapshot.looseTopPriority]. */
fun interface LooseTopPriority {
    fun of(fixtureKey: String, attribute: String): Int?

    companion object {
        /** No loose rows: no pad effect is held back. */
        val NONE = LooseTopPriority { _, _ -> null }
    }
}

/** The date of the programmer's top value on a key, or null: [ProgrammerStore.topSeq] as the engine reads it. */
fun interface ProgrammerTopSeq {
    fun of(fixtureKey: String, attribute: String): Long?

    companion object {
        /** No dates: no programmer-band effect is held back. For readers with no programmer. */
        val NONE = ProgrammerTopSeq { _, _ -> null }
    }
}
