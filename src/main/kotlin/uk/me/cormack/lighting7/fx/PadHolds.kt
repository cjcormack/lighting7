package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LayerSourceKind
import uk.me.cormack.lighting7.models.layerTargets
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.state.State
import java.util.UUID

private val logger = LoggerFactory.getLogger("PadHolds")

/** What the busk pads hold, as a reader of the rings sees it: the surfaces' pad LEDs read this. */
interface PadHoldsView {
    /** Which records the pads hold where, in [ProgrammerLayerStack.appliedState]'s shape. */
    fun appliedState(): List<AppliedSource>

    /** Moves on every change to [appliedState]. */
    val changes: StateFlow<Long>
}

/**
 * **Pad holds** (hall-notes D6): a busk palette or Look pad held as playback, in the tier of cue pads'
 * loose holds — above every cue stack, below the programmer.
 *
 * Each held layer is a loose hold ([CueHolds]) on a cue no table holds: a one-layer [CueApplyData]
 * cooked by [CueComposer] like any cue's, under an id in its own band ([isPadCueId]). So its rows
 * resolve in Layer 4 at [CueHolds.loosePriority], its effects run at that priority below the
 * programmer band, Clear, Record and Update never read it, and pads and cue pads are latest-press-on-top
 * among themselves through the one loose seq.
 *
 * The press is [LayerPress] over this tier's own layer list, as [ProgrammerLayerStack.toggle] runs it
 * over the programmer's: the same arms, widening, solo siblings and family replacement. A value
 * palette is a layer here, not references. Every layer whose targets a press changes is taken again,
 * taking over its own running effects ([CueHolds.acquire]'s `adoptFrom`): a layer a press narrows at its
 * own seq, so it keeps its place and the phase of what it still runs; a layer it widens on top.
 *
 * Runtime only, like the holds it rides on. A same-project reload carries the layers (`ShowCarry`).
 */
class PadHolds internal constructor(
    private val holds: CueHolds,
    private val fixtures: () -> Fixtures,
    private val paletteRegistry: () -> PaletteRegistry,
    private val layerStack: () -> ProgrammerLayerStack,
    private val state: () -> State,
) : PadHoldsView {
    /** One held layer: the [cueId] it is held under, and its loose [seq]. */
    data class Pad(val layer: ProgrammerLayer, val cueId: Int, val seq: Long)

    private val targetCoverage = TargetCoverage { fixtures() }
    private val pressRules = LayerPressRules(paletteRegistry, targetCoverage)

    /** Guards [pads] and the counters. Never held across a cook, which can open a transaction. */
    private val lock = Any()
    private var pads: List<Pad> = emptyList()
    private var layerOrdinal = 0
    private var cueOrdinal = 0

    private val revision = MutableStateFlow(0L)

    /** Bumped after every change to what the pads hold: the busk frame and the surfaces' pad LEDs re-read [appliedState]. */
    override val changes: StateFlow<Long> get() = revision

    /** The held layers, oldest press first. */
    fun layers(): List<ProgrammerLayer> = synchronized(lock) { pads.map { it.layer } }

    /** Each held layer by the cue it is held under: what a reload carries. */
    fun heldByCue(): Map<Int, ProgrammerLayer> = synchronized(lock) { pads.associate { it.cueId to it.layer } }

    /** Whether any layer of [sourceUuid] is held. */
    fun isHeld(sourceUuid: UUID): Boolean = synchronized(lock) { pads.any { it.layer.source.uuid == sourceUuid } }

    /** Which records the pads hold where: [ProgrammerLayerStack.appliedState]'s answer for this tier. */
    override fun appliedState(): List<AppliedSource> = layerStack().appliedState(layers(), withReferences = false)

    /**
     * A palette or Look pad's press: on or off, as [ProgrammerLayerStack.toggle]'s rules decide it over
     * this tier's layers. [releaseSiblings] is a solo bank's other records.
     */
    fun toggle(
        source: LayerSource,
        targets: List<CueTargetDto>,
        attributeMask: String? = null,
        releaseSiblings: Set<UUID> = emptySet(),
    ): ToggleOutcome {
        val isLook = source.kind == LayerSourceKind.LOOK
        val pressTargets = if (isLook) emptyList() else pressRules.pressTargets(source.uuid, targets)
        val mask = attributeMask.takeUnless { isLook }
        val arriving = ProgrammerLayer(
            layerId = 0, // minted below, once the press is known to put it on
            source = source,
            sortOrder = 0,
            targets = layerTargets(source, pressTargets),
            attributeMask = mask,
        )
        // Read before the lock: a palette snapshot can open a transaction.
        val replaces = pressRules.familyReplacements(source.isPalette, source.uuid, paletteUuidsOf(layers()))
        val replacesOn = if (replaces.isEmpty()) null else pressRules.paletteHeads(source.uuid, pressTargets)
        val ops = opsFor(layers())
        val (before, after, result) = synchronized(lock) {
            val current = pads
            val result = LayerPress.press(current.map { it.layer }, arriving, ops, targetCoverage, releaseSiblings, replaces, replacesOn)
            val widened = (result as? LayerPress.Result.Applied)?.layers?.lastOrNull()?.layerId?.takeIf { it != 0 }
            val next = place(current, result.layers, widened)
            pads = next
            Triple(current, next, result)
        }
        val moved = reconcile(before, after)
        return when (result) {
            is LayerPress.Result.Removed -> ToggleOutcome("removed", moved.removed)
            is LayerPress.Result.Applied -> {
                val plan = if (source.isPalette) layerStack().valuePalettePlan(source.uuid, pressTargets, mask) else null
                ToggleOutcome(
                    action = "applied",
                    fxCount = moved.acquiredFor(source.uuid),
                    released = result.released,
                    omitted = plan?.omitted ?: if (source.isPalette) pressRules.omittedHeads(source.uuid, pressTargets) else emptyList(),
                    notCovered = plan?.notCovered.orEmpty(),
                )
            }
        }
    }

    /**
     * Whether [toggle] of [sourceUuid] on [targets] would take it off — the arm a mask test asks first
     * (`pressWouldRelease`).
     */
    fun wouldRelease(sourceUuid: UUID, targets: List<CueTargetDto>): Boolean {
        val layers = layers()
        return LayerPress.wouldRelease(layers, sourceUuid, pressRules.pressTargets(sourceUuid, targets), opsFor(layers), targetCoverage)
    }

    /** Let every layer of [sourceUuids] go, whole: a cue or stack press's solo siblings, a deleted record. Answers how many. */
    fun release(sourceUuids: Set<UUID>): Int {
        if (sourceUuids.isEmpty()) return 0
        val (before, after) = synchronized(lock) {
            val current = pads
            val kept = current.filterNot { it.layer.source.uuid in sourceUuids }
            if (kept.size == current.size) return 0
            pads = kept
            current to kept
        }
        reconcile(before, after)
        return before.size - after.size
    }

    /** Let exactly [layers] go, by identity, leaving any other layer of the same record held. Answers how many. */
    fun releaseLayers(layers: Collection<ProgrammerLayer>): Int {
        val ids = layers.mapTo(HashSet()) { it.layerId }
        if (ids.isEmpty()) return 0
        val (before, after) = synchronized(lock) {
            val current = pads
            val kept = current.filterNot { it.layer.layerId in ids }
            if (kept.size == current.size) return 0
            pads = kept
            current to kept
        }
        reconcile(before, after)
        return before.size - after.size
    }

    /** *Release all pads* (hall-notes D7): every pad hold let go. Answers how many layers. */
    fun releaseAll(): Int {
        val before = synchronized(lock) { pads.also { pads = emptyList() } }
        if (before.isEmpty()) return 0
        reconcile(before, emptyList())
        return before.size
    }

    /**
     * Take every held layer of [sourceUuids] again from the record as it now stands, each at its own
     * seq and keeping what it still runs: a Look or palette edit reaching the pads that hold it.
     */
    fun recookIfReferences(sourceUuids: Set<UUID>) {
        val (before, after) = synchronized(lock) {
            val current = pads
            if (current.none { it.layer.source.uuid in sourceUuids }) return
            val next = current.map { pad ->
                if (pad.layer.source.uuid in sourceUuids) pad.copy(cueId = mintCueIdLocked()) else pad
            }
            pads = next
            current to next
        }
        reconcile(before, after)
    }

    /** Take [layers] on afresh, oldest first, on top of every loose hold: a reload's carry. */
    internal fun restore(layers: List<ProgrammerLayer>) {
        if (layers.isEmpty()) return
        val (before, after) = synchronized(lock) {
            val current = pads
            val next = current + layers.map { Pad(it.copy(layerId = mintLayerIdLocked()), mintCueIdLocked(), holds.mintLooseSeq()) }
            pads = next
            current to next
        }
        reconcile(before, after)
    }

    // ─── The holds behind the list ───────────────────────────────────────────────────────────

    /**
     * [layers] as pads: a layer [current] holds unchanged keeps its pad, one a press narrowed keeps its
     * seq under a fresh cue, and a new one, or the [widened] one, is minted on top. One pad is one hold
     * at one seq, so a widened layer's heads all rise with it, over a cue pad pressed since. Under [lock].
     */
    private fun place(current: List<Pad>, layers: List<ProgrammerLayer>, widened: Int?): List<Pad> {
        val byId = current.associateBy { it.layer.layerId }
        return layers.map { layer ->
            val was = byId[layer.layerId]
            when {
                was == null -> Pad(layer.copy(layerId = mintLayerIdLocked()), mintCueIdLocked(), holds.mintLooseSeq())
                was.layer == layer -> was
                layer.layerId == widened -> Pad(layer, mintCueIdLocked(), holds.mintLooseSeq())
                else -> Pad(layer, mintCueIdLocked(), was.seq)
            }
        }
    }

    /** What a reconcile moved: effects taken off, and effects brought on by record. */
    private class Moved(val removed: Int, private val acquired: Map<UUID, Int>) {
        fun acquiredFor(uuid: UUID): Int = acquired[uuid] ?: 0
    }

    /**
     * Move the holds from [before] to [after]: each pad's cue held while [after] has it and let go once
     * it has not, a re-taken layer taking its predecessor's effects over first. A press racing this one
     * can leave a cue held that the list no longer names; it is let go here once it is seen.
     */
    // The scope is never launched in: a pad layer has no timed effects and no triggers.
    @OptIn(DelicateCoroutinesApi::class)
    private fun reconcile(before: List<Pad>, after: List<Pad>): Moved {
        val state = state()
        val kept = after.mapTo(HashSet()) { it.cueId }
        val previous = before.associateBy { it.layer.layerId }
        val acquired = HashMap<UUID, Int>()
        for (pad in after) {
            if (before.any { it.cueId == pad.cueId }) continue
            val outgoing = previous[pad.layer.layerId]?.takeIf { it.cueId != pad.cueId }
            val taken = try {
                holds.acquire(
                    state,
                    dataFor(pad),
                    CueHold.Loose(pad.seq),
                    CueHolds.loosePriority(pad.seq),
                    CueHolds.Arrival.SNAP,
                    GlobalScope,
                    fireEvents = false,
                    stackTag = null,
                    adoptFrom = outgoing?.cueId,
                )
            } catch (e: Exception) {
                logger.warn("pad hold of '{}' could not come on: {}", pad.layer.source.name, e.message)
                null
            }
            if (taken != null) acquired.merge(pad.layer.source.uuid, taken.fxCount, Int::plus)
            if (!stillHeld(pad.cueId)) let(state, pad)
        }
        var removed = 0
        for (pad in before) if (pad.cueId !in kept) removed += let(state, pad)
        revision.update { it + 1 }
        return Moved(removed, acquired)
    }

    private fun stillHeld(cueId: Int): Boolean = synchronized(lock) { pads.any { it.cueId == cueId } }

    /** Let [pad]'s hold go; answers the effects it removed. */
    private fun let(state: State, pad: Pad): Int =
        holds.release(state, pad.cueId, CueHold.Loose(pad.seq), CueHolds.Departure.SNAP).fxRemoved

    private fun dataFor(pad: Pad) = CueApplyData(
        cueId = pad.cueId,
        cueName = pad.layer.source.name,
        adHocFx = emptyList(),
        layers = listOf(pad.layer.toCookLayer()),
        stackInRunningOrder = false,
    )

    private fun mintLayerIdLocked(): Int = PAD_LAYER_BASE - ++layerOrdinal

    private fun mintCueIdLocked(): Int = PAD_CUE_BASE - ++cueOrdinal

    private fun paletteUuidsOf(layers: List<ProgrammerLayer>): Set<UUID> =
        layers.filter { it.source.isPalette }.mapTo(HashSet()) { it.source.uuid }

    private fun opsFor(layers: List<ProgrammerLayer>) =
        PadLayerOps(pressRules.boundHeads(layers.filter { it.source.isPalette && it.targets.isEmpty() }.map { it.source.uuid }))

    /** How [LayerPress] reads a pad layer: as the programmer's stack reads its own, less the settings no pad sets. */
    private class PadLayerOps(private val boundHeads: Map<UUID, List<CueTargetDto>?>) : LayerPress.Ops<ProgrammerLayer> {
        override fun boundHeads(layer: ProgrammerLayer) = boundHeads[layer.source.uuid]
        override fun whole(layer: ProgrammerLayer) = layer.source.kind == LayerSourceKind.LOOK
        override fun sourceUuid(layer: ProgrammerLayer) = layer.source.uuid
        override fun targets(layer: ProgrammerLayer) = layer.targets
        override fun withTargets(layer: ProgrammerLayer, targets: List<CueTargetDto>) = layer.copy(targets = targets)
        override fun sameSettings(layer: ProgrammerLayer, arriving: ProgrammerLayer) = layer.attributeMask == arriving.attributeMask
    }

    companion object {
        /**
         * The top of the pad holds' cue ids: far below every Move in dark contributor (a stack id
         * negated) and every stored cue, so no reader keyed by cue id mistakes one for another.
         */
        const val PAD_CUE_BASE = -1_000_000_000

        /** Pad layers' ids, below every cue layer row's, so a stored layer's stomp never reads as a pad's. */
        private const val PAD_LAYER_BASE = -1_000_000_000

        /** Whether [cueId] is a pad hold's cue rather than a stored cue or a Move in dark contributor. */
        fun isPadCueId(cueId: Int?): Boolean = cueId != null && cueId <= PAD_CUE_BASE
    }
}
