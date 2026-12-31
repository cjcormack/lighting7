package uk.me.cormack.lighting7.fx

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import uk.me.cormack.lighting7.dmx.packChannelKey
import uk.me.cormack.lighting7.dmx.unpackChannelNumber
import uk.me.cormack.lighting7.dmx.unpackChannelUniverse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * What composing the programmer over a layer reads: a key's winning slot and a channel's winning
 * sideband slot. The store is one; [ProgrammerStore.beneath] is another, the same store with one
 * owner's slots taken out.
 */
interface ProgrammerReads {
    fun get(fixtureKey: String, attribute: String): ProgrammerStore.Slot?
    fun getChannelSlot(universe: Int, channel: Int): ProgrammerStore.Slot?
}

/**
 * Identifies which subsystem asserted a programmer entry, so releasing one subsystem's
 * entries cannot destroy another's (see `docs/lighting-composition-model.md`
 * §"Programmer ownership").
 *
 * Owners with a release path (flash, presets, locate) must clear with the same owner they
 * put with — that is the whole contract. Two writers that share an owner overwrite each
 * other's slot (last write wins), which is why locate-vs-locate overlap is handled by
 * [uk.me.cormack.lighting7.show.LocateManager]'s re-assert loop rather than here.
 */
@JvmInline
value class ProgrammerOwner(val id: String) {
    companion object {
        /** Manual busking from the web UI: `programmer.*` ops and the `updateChannel` shim. */
        val WEB = ProgrammerOwner("web")

        /** MIDI control-surface faders ([uk.me.cormack.lighting7.midi.SurfaceActions]). */
        val SURFACE = ProgrammerOwner("surface")

        /**
         * Surface flash buttons — press asserts, release clears. Separate from [SURFACE] so
         * a flash release restores the fader/busk level underneath instead of wiping it.
         */
        val FLASH = ProgrammerOwner("flash")

        /**
         * Locate toggles (`routes/lightLocate.kt`). One shared owner for every locate
         * target: overlapping locates (group + member) are re-asserted by
         * [uk.me.cormack.lighting7.show.LocateManager] on release, which also re-resolves
         * stale targets — semantics a per-target owner fallback could not replicate.
         */
        val LOCATE = ProgrammerOwner("locate")

        /**
         * Park-release value hand-down ([uk.me.cormack.lighting7.show.Show]'s
         * `unparkValueSink`). Slots are created with `touched = false`: an unpark is not an
         * operator edit, so it is excluded from Record and the Update checklist (Session 3)
         * while remaining releasable/clearable like any manual write.
         */
        val UNPARK = ProgrammerOwner("unpark")

        /**
         * Cue contents loaded into the programmer by Include (`routes/programmerInclude.kt`).
         * Its own slot survives underneath a later operator write, which is what lets Update
         * tell "the operator changed this" from "this is just what I included" — see
         * [ProgrammerStore.valueFor].
         */
        val INCLUDE = ProgrammerOwner("include")

        /**
         * The cooked contribution of the programmer's **Look-layer stack**
         * ([uk.me.cormack.lighting7.fx.ProgrammerLayerStack]).
         *
         * One owner for the whole stack, not one per layer, because the stack is cooked to a
         * single value per key *before* it reaches the store — which is the point of cooking. Per
         * layer owners would put the ordering decision back into the slot stack, whose order is
         * write-recency and therefore the wrong invariant (see [ProgrammerStore]).
         *
         * **Slots owned by this sit at the bottom of a key's stack and carry a `seq` in the
         * reserved [LAYER_SEQ_BASE] band.** Both are needed, for different readers, and together
         * they are what makes "a local write always wins" true regardless of write order —
         * see [ProgrammerStore.putLayerSlots].
         */
        val LAYERS = ProgrammerOwner("layers")

        /**
         * Check's one light at a time ([uk.me.cormack.lighting7.show.CheckManager]): the fixture up and,
         * with *Alone*, every other fixture out. Written `touched = false` and untracked, and left out of
         * every programmer read that records, updates or references (`ProgrammerSnapshot.of`): the check
         * holds the stage for a focus call and never reaches the show (phone-views plan D16, P1).
         */
        val CHECK = ProgrammerOwner("check")

    }

    override fun toString(): String = id
}

/**
 * A value held by the programmer.
 *
 * Carries a concrete [resolved] value, so every read path — including
 * [FxTarget.composeProgrammerOver], called from `LayerResolver.fallbackFor` on the 50 Hz
 * tick — reads `.resolved`.
 */
sealed interface ProgrammerValue {
    /** The concrete value the entry contributes to the cascade. */
    val resolved: CueAssignmentResolver.AttributeValue

    /** A literal value. */
    data class Hard(override val resolved: CueAssignmentResolver.AttributeValue) : ProgrammerValue

    /**
     * A palette reference (palette-references plan D1), with what it resolves to on this key's head.
     * A palette edit re-resolves it in place ([ProgrammerStore.reresolveReferences]); one that no
     * longer resolves keeps its last value with [unresolved] saying why (D3).
     */
    data class Reference(
        val paletteUuid: UUID,
        override val resolved: CueAssignmentResolver.AttributeValue,
        val unresolved: String? = null,
    ) : ProgrammerValue
}

/**
 * What Include last pulled into the programmer, and therefore what Update writes back to
 * when no explicit targets are given (Mode A).
 *
 * [targetId] is a cue id or a Look id depending on [kind]; [cueId] / [lookId] narrow it.
 * [entryId] is the stack entry a cue was included from (cue model plan §3.5), so the indicator
 * names that place's number; Update writes the cue, whichever entry. [sourceUuid] is carried so a
 * re-import can't leave the indicator pointing at a stranger.
 */
data class IncludedTarget(
    val kind: Kind,
    val targetId: Int,
    val entryId: Int? = null,
    val sourceUuid: UUID? = null,
    /**
     * Moves each time the programmer and the source are made to agree — an Include, a Record or an
     * Update into it — so a client re-takes the baseline it counts unwritten changes against.
     * Stamped by [ProgrammerStore]; forgetting the entry a cue was included from keeps it.
     */
    val baseline: Long = 0,
) {
    enum class Kind {
        CUE,
        LOOK,
    }

    /** The cue id, or null when something else is included. */
    val cueId: Int? get() = targetId.takeIf { kind == Kind.CUE }

    /** The Look id, or null when something else is included. */
    val lookId: Int? get() = targetId.takeIf { kind == Kind.LOOK }

    /** Whether [other] names the same cue or Look, whatever entry or baseline it carries. */
    fun sameSource(other: IncludedTarget): Boolean = kind == other.kind && targetId == other.targetId

    companion object {
        fun cue(cueId: Int, entryId: Int?) = IncludedTarget(Kind.CUE, cueId, entryId)

        fun look(lookId: Int, lookUuid: UUID) =
            IncludedTarget(Kind.LOOK, lookId, sourceUuid = lookUuid)
    }
}

/**
 * The PROGRAMMER layer — a sparse per-(fixture, property) overlay of manual values, sitting
 * above cues and effects in the composition stack (see `docs/lighting-composition-model.md`).
 * It is simultaneously the live override for busking and the staging buffer that Record
 * (Session 3) serialises.
 *
 * Each (fixture, property) holds a small stack of per-owner [Slot]s ordered by write recency
 * — the old channel-level direct-write store's multi-owner model lifted to property level:
 * - [put] installs or refreshes the owner's slot and moves it to the top — the most recent
 *   write wins regardless of who made it.
 * - [clear] removes only that owner's slot. If another owner still holds the property, its
 *   most recent value becomes visible again — releasing a Locate no longer wipes a busked
 *   level or an active preset's assertion on the same property; releasing a flash restores
 *   the fader value underneath.
 * - [get] returns the top of the stack, or null when no owner holds the property.
 *
 * **Touched flag**: sticky per slot, never value-diffed. `true` marks an operator edit
 * (drives Record and the Update checklist in Session 3); `false` marks a mechanical
 * hand-down ([ProgrammerOwner.UNPARK]).
 *
 * **Channel sideband**: raw channels with no backing property (and every unpark hand-down,
 * which is inherently channel-shaped) live in a parallel per-channel map with the same
 * owner-slot semantics. Across granularities, *recency* arbitrates: a property entry and a
 * sideband slot covering the same channel compare their [Slot.seq] and the newer write
 * wins — the old channel-level store's rule, generalised. A deliberate operator property
 * write additionally *absorbs* the sideband underneath it ([clearChannelsAbsorbedBy] is
 * called by the engine with the property's resolved channels) so a stale raw value cannot
 * resurface when the property entry clears.
 *
 * **Blind**: when [blind] is true the programmer's contribution is excluded from the merge
 * ([LayerResolver] and the effect-suppression pass consult it); the stored state itself is
 * unaffected, so exiting blind restores exactly what was staged.
 *
 * Thread-safety: reads are lock-free via [ConcurrentHashMap]; mutations go through
 * `compute`, so put/clear for the same key cannot interleave. The store is read on the FX
 * engine tick thread and written on the caller threads that handle WebSocket / REST / MIDI
 * events. Publishing (writing the composed cascade to controllers) is the engine's job and
 * serialises on its own lock — the store itself never touches DMX.
 *
 * Performance: [get] and [getChannel] are on the 50 Hz effect-reset hot path
 * ([FxTarget.composeProgrammerOver], via `LayerResolver.fallbackFor`) — both are O(1) map lookups returning the stored
 * objects without allocation. [epoch] increments on every mutation so per-tick consumers
 * (the effect-suppression snapshot) can cache derived state until the store actually
 * changes. Mutations (human/MIDI rate) copy-on-write the slot stacks.
 */
class ProgrammerStore : ProgrammerReads {
    /** One owner's entry for a property (or, in the sideband, a channel). */
    class Slot(
        val owner: ProgrammerOwner,
        val value: ProgrammerValue,
        /** Sticky operator-edit marker — see class doc. */
        val touched: Boolean,
        /** Group name when the write came through a group control, else null (§7.1). */
        val sourceGroup: String?,
        /**
         * Store-wide monotonic write sequence. Lets consumers arbitrate *across
         * granularities* by recency: when a property entry and a sideband channel slot
         * both cover a channel, the newer write wins — the same rule the old channel-level
         * store applied within one channel (an unpark hand-down must beat an older locate
         * entry on the channel it covers, and a fresh property write must beat a stale
         * sideband value).
         */
        val seq: Long,
        /**
         * Wall-clock time of the write that installed this slot — what `programmer.keyStack`
         * reports as an owner's age. Runtime only, like everything else here. A layer slot is
         * re-installed by every recook of the stack, so its age is "since the stack last moved
         * it", not since the layer arrived.
         */
        val writtenAtMs: Long = System.currentTimeMillis(),
        /**
         * The seq this slot is read at against a programmer FX ([topSeq], hall-notes D2): [seq] for
         * every slot but a layer's, whose [seq] is its rank band and whose date is the press that made
         * the layer winning this key (D4).
         */
        val dateSeq: Long = seq,
    )

    /** Two or more owners on one key, most recent write first. Always size >= 2. */
    private class Stack(val slots: List<Slot>) : Holder {
        override val top: Slot get() = slots[0]
        override fun all(): List<Slot> = slots
    }

    private class Single(val slot: Slot) : Holder {
        override val top: Slot get() = slot
        override fun all(): List<Slot> = listOf(slot)
    }

    private sealed interface Holder {
        val top: Slot
        fun all(): List<Slot>
    }

    /** fixtureKey → attribute → owner stack. Two-level to keep hot-path reads flat. */
    private val attributes = ConcurrentHashMap<String, ConcurrentHashMap<String, Holder>>()

    /**
     * Channel sideband: packed `(universe << 20 | channel)` → owner stack. Values are
     * [CueAssignmentResolver.AttributeValue.Slider]-wrapped raw bytes.
     */
    private val channels = ConcurrentHashMap<Long, Holder>()

    /**
     * Blind gate — true excludes the programmer's contribution from the merge without
     * touching the stored state. Consulted by [LayerResolver.fallbackFor] and the effect
     * suppression pass. Setting it does not republish; [ProgrammerWriter.setBlind] owns
     * the publish.
     */
    @Volatile
    var blind: Boolean = false

    /**
     * What Include last loaded, and therefore what a bare Update writes back to (Mode A).
     * Null means nothing is staged from a cue, so Update falls through to the
     * provenance-derived checklist (Mode B).
     *
     * A [StateFlow] rather than a plain field so the WebSocket layer can push changes with
     * replay-on-connect (a freshly-opened tab gets the current target without polling) and
     * without adding a method to `FixturesChangeListener` for something no other subsystem
     * cares about.
     */
    private val _lastIncludedTarget = MutableStateFlow<IncludedTarget?>(null)

    val lastIncludedTargetFlow: StateFlow<IncludedTarget?> = _lastIncludedTarget.asStateFlow()

    private val baselineCounter = AtomicLong(0)

    /** Setting it stamps a fresh [IncludedTarget.baseline], so even the same source included again moves it. */
    var lastIncludedTarget: IncludedTarget?
        get() = _lastIncludedTarget.value
        set(value) {
            if (value != null || _lastIncludedTarget.value != null) mutating()
            _lastIncludedTarget.value = value?.copy(baseline = baselineCounter.incrementAndGet())
            // The layer count is measured against the target, so the layer frame says it again.
            announceLayers()
        }

    /** The programmer and the include target agree again — an Update wrote into it. */
    fun rebaseIncludeTarget() {
        _lastIncludedTarget.value = _lastIncludedTarget.value?.copy(baseline = baselineCounter.incrementAndGet())
    }

    /**
     * Drop the include target if it points at [cueId]. Called when a cue is deleted, so a
     * later Update can't write into a row that no longer exists. (Update re-validates the
     * target against the DB anyway — this just keeps the operator's indicator honest.)
     */
    fun clearIncludeTargetForCue(cueId: Int) {
        _lastIncludedTarget.value = _lastIncludedTarget.value?.takeIf { it.cueId != cueId }
    }

    /** Forget the entry of a cue target included from one of [entryIds], which were removed; the cue stays the target. */
    fun forgetIncludedEntries(entryIds: Set<Int>) {
        _lastIncludedTarget.value = _lastIncludedTarget.value?.let { if (it.entryId in entryIds) it.copy(entryId = null) else it }
    }

    /** As [clearIncludeTargetForCue], for a deleted Look. */
    fun clearIncludeTargetForLook(lookId: Int) {
        _lastIncludedTarget.value = _lastIncludedTarget.value?.takeIf { it.lookId != lookId }
    }

    // ── The Look-layer stack ────────────────────────────────────────────────

    /**
     * The programmer's ordered Look layers, most-significant last (see [ProgrammerLayer]).
     *
     * **Held here rather than in [ProgrammerLayerStack] on purpose.** [clearAll] already drops
     * [lastIncludedTarget] because surviving bookkeeping offers an operation that silently does
     * nothing; a layer list living outside the store would be a second thing Clear could forget,
     * and forgetting it is worse than forgetting an include target — Clear would wipe the
     * materialised slots while the layers survived to resurrect them on the next recook, so the
     * stage would light up again by itself.
     *
     * The store keeps no opinion about what the list *means*: cooking it, materialising it and
     * spawning its effects all belong to [ProgrammerLayerStack], which is where the dependencies
     * on `Fixtures`, `LookRegistry` and `FxEngine` live. This is storage.
     *
     * Not on any hot path — the tick reads the materialised slots, never this — so a volatile
     * reference plus a mutation lock is enough.
     */
    @Volatile
    var layers: List<ProgrammerLayer> = emptyList()
        private set

    /**
     * The layer list as it stood at the last Include — Update's structural diff baseline.
     *
     * The layer-stack counterpart to the `INCLUDE` slot's role for local rows: a slot survives
     * underneath a later write so Update can ask "did the operator change this?", and this answers
     * the same question for the stack's *shape*. Both are needed, because reordering a layer changes
     * no slot's value and editing a row changes no layer.
     *
     * Cleared by [clearAll] along with [lastIncludedTarget] and [layers], for the same reason: a
     * baseline outliving the thing it describes would make the next Update diff against a stack that
     * no longer exists.
     */
    @Volatile
    var includedLayerSnapshot: List<ProgrammerLayer> = emptyList()
        set(value) {
            field = value
            announceLayers()
        }

    /**
     * How many layers Update would add, remove, move or retune in the included cue: the structural
     * half of the source strip's change count, which the value half cannot see (a Look of scenery
     * alone adds a layer and no value). The same classification as `writeLayerStackIntoCue`, keyed
     * the same way, on [ProgrammerLayer.sourceCueLayerId]. Zero unless a cue is the include target:
     * a Look holds no layers, so Update into one writes none.
     */
    fun layerChangesSinceInclude(current: List<ProgrammerLayer> = layers): Int {
        if (lastIncludedTarget?.kind != IncludedTarget.Kind.CUE) return 0
        val baseline = includedLayerSnapshot.filter { it.sourceCueLayerId != null }
            .associateBy { it.sourceCueLayerId!! }
        val position = baseline.keys.withIndex().associate { (index, id) -> id to index }
        // A row two layers claim is one row: the second is new to the cue.
        val seen = HashSet<Int>()
        val surviving = current.filter { val id = it.sourceCueLayerId; id != null && id in baseline && seen.add(id) }
        val left = unwrittenLayerIds()
        val added = current.size - surviving.size - current.count { it.sourceCueLayerId == null && it.layerId in left }
        val removed = baseline.size - surviving.size
        // A move is a layer outside the longest run still in its old order, so one layer moved is one change.
        val inOrder = longestIncreasing(surviving.map { position.getValue(it.sourceCueLayerId!!) })
        val changed = surviving.withIndex().count { (index, layer) ->
            index !in inOrder || baseline.getValue(layer.sourceCueLayerId!!).cueFields() != layer.cueFields()
        }
        return added + removed + changed
    }

    /**
     * Layers the baseline holds with no cue row: a Record that flattened them into rows (`ALL`, a stage
     * snapshot) left them out on purpose, so they are neither changes nor something Update adds.
     */
    fun unwrittenLayerIds(): Set<Int> =
        includedLayerSnapshot.filter { it.sourceCueLayerId == null }.mapTo(HashSet()) { it.layerId }

    /** The indices of one longest strictly increasing subsequence of [values]. */
    private fun longestIncreasing(values: List<Int>): Set<Int> {
        if (values.isEmpty()) return emptySet()
        val length = IntArray(values.size) { 1 }
        val previous = IntArray(values.size) { -1 }
        for (i in values.indices) for (j in 0 until i) {
            if (values[j] < values[i] && length[j] + 1 > length[i]) { length[i] = length[j] + 1; previous[i] = j }
        }
        val out = HashSet<Int>()
        var at = length.indices.maxBy { length[it] }
        while (at >= 0) { out += at; at = previous[at] }
        return out
    }

    /**
     * The included cue now holds the stack as it stands — an Update or a Record wrote it there — so
     * the stack becomes the baseline, each layer keyed to the cue row [rowOf] names for it. A layer
     * with no row joins the baseline only if the writer [seen] it (a Record that flattened it into
     * rows); one pressed since the writer read the stack stays out, so the next Update adds it.
     */
    fun rebaseLayers(seen: Set<Int>, rowOf: (ProgrammerLayer) -> Int?) {
        val rebased = synchronized(layersLock) {
            layers = layers.map { layer ->
                val row = rowOf(layer)
                if (row == layer.sourceCueLayerId) layer else layer.copy(sourceCueLayerId = row)
            }
            layers
        }
        includedLayerSnapshot = rebased.filter { it.sourceCueLayerId != null || it.layerId in seen }
    }

    /** Say the stack again, so the layer frame's change count follows a baseline or target that moved. */
    private fun announceLayers() {
        synchronized(layersEmitLock) { _layersFlow.tryEmit(LayersChange(layers, layersEmitted.incrementAndGet())) }
    }

    /** One property Include staged as an `INCLUDE` slot. */
    data class IncludedKey(val fixtureKey: String, val attribute: String)

    /**
     * Every touched value as it stood when a Record last made the include target say what the
     * programmer holds — Update's value baseline from then on, in place of the `INCLUDE` slots, which
     * still describe whatever was included before. A value a masked or scoped Record left out matches
     * it too, so Update writes it as one the source lacks ([sourceHolds]), not as a change. Null after
     * an Include, and cleared with the target.
     */
    @Volatile
    var recordedValues: Map<IncludedKey, ProgrammerValue>? = null

    /** The keys one Include staged, and the source it staged them from. */
    data class IncludedKeys(val target: IncludedTarget, val keys: Set<IncludedKey>)

    /**
     * What the last Include staged — Update's baseline for a value the operator has since cleared.
     *
     * The `INCLUDE` slot answers "changed since Include?" by surviving under the operator's write, but
     * a clear takes it with every other owner, leaving nothing to compare. This remembers the keys so
     * Update can delete the rows they came from. Read through [includedKeysFor], which ignores it once
     * the include target names another source; Update drops the keys it has dealt with, and [clearAll]
     * drops the lot.
     */
    @Volatile
    var includedKeys: IncludedKeys? = null

    /** [includedKeys] when they were staged from [target]'s source (the entry it was placed from aside). */
    fun includedKeysFor(target: IncludedTarget): Set<IncludedKey> =
        includedKeys
            ?.takeIf { it.target.sameSource(target) }
            ?.keys
            .orEmpty()

    /**
     * The keys the include target's source stores, attributes canonical — read from its rows after
     * each Include, Record and Update into it, and again as Update runs (`refreshSourceKeys`).
     */
    @Volatile
    var sourceKeys: IncludedKeys? = null

    /** Whether the include target's source stores [key], as [sourceKeys] last read it. */
    fun sourceHolds(key: IncludedKey): Boolean {
        val target = lastIncludedTarget ?: return false
        val keys = sourceKeys?.takeIf { it.target.sameSource(target) } ?: return false
        return IncludedKey(key.fixtureKey, canonicalAttributeName(key.attribute)) in keys.keys
    }

    /** Forget [keys]: their rows have been dealt with, so a later Update must not delete them again. */
    fun forgetIncludedKeys(keys: Collection<IncludedKey>) {
        val current = includedKeys ?: return
        if (keys.isEmpty()) return
        includedKeys = current.copy(keys = current.keys - keys.toSet())
    }

    private val layersLock = Any()
    private val layerIdCounter = AtomicInteger(1)

    /**
     * A fresh in-memory layer id. Monotonic for the life of the process and deliberately unrelated
     * to any `DaoCueLayer` id: a programmer layer has no row, and two layers over the same Look
     * must be distinguishable.
     */
    fun mintLayerId(): Int = layerIdCounter.getAndIncrement()

    /**
     * Mutate the layer list atomically, returning the new list and whatever [transform] computed.
     *
     * Serialised so that decide-and-install cannot interleave — the same guarantee
     * `swapPresetPreviewSlot` got from `ConcurrentHashMap.compute`, which this replaces. The caller
     * recooks from the returned list rather than re-reading [layers], so a concurrent mutation
     * can't make it cook a list nobody asked for.
     *
     * **Lock order is `layersLock` → `FxEngine.cueAssignmentsLock`, never the reverse**, and
     * nothing inside `FxEngine` calls back into the stack. Cooking must happen *outside* this lock
     * anyway, because `loadLookSnapshot` opens its own transaction.
     */
    fun <T> mutateLayers(transform: (List<ProgrammerLayer>) -> Pair<List<ProgrammerLayer>, T>): Pair<List<ProgrammerLayer>, T> {
        var changed = false
        val result = synchronized(layersLock) {
            val previous = layers
            val (next, extra) = transform(previous)
            // The step is taken only for a list that moves, and before it does: [snapshot] reads
            // [layers] without this lock, and nothing that holds Locate's lock waits for this one.
            if (next !== previous) mutating()
            layers = next
            changed = next !== previous
            if (changed && layerDates.isNotEmpty()) layerDates.keys.retainAll(next.mapTo(HashSet()) { it.layerId })
            next to extra
        }
        // Emitted outside the lock: a subscriber must never run while `layersLock` is held, or the
        // documented lock order (layersLock -> cueAssignmentsLock) stops being the only one.
        if (changed) synchronized(layersEmitLock) { _layersFlow.tryEmit(LayersChange(result.first, layersEmitted.incrementAndGet())) }
        return result
    }

    /**
     * Flow of full layer-stack snapshots, for broadcasting to every connected client.
     *
     * Emitted from [mutateLayers] rather than from `ProgrammerLayerStack.recook`, because
     * `mutateLayers` is the *only* place the list changes: `reset()` deliberately bypasses the
     * recook path, so a hook there would silently miss a full programmer clear — one tab clearing
     * would leave every other tab still drawing the stack.
     *
     * Why this exists at all, given that a layer mutation usually also moves values and so pushes
     * `provenanceState` (which the client answers with a `programmer.state` refetch): *usually* is
     * not always. A layer whose `targets` don't match its bound Look's rows asserts nothing, so
     * adding, reordering or disabling it changes no value, emits no provenance, and left every other
     * tab showing a stale layer list until something unrelated moved. Verified on a desk before this
     * flow existed. Layer-list changes and value changes are different events and need different
     * signals.
     *
     * `replay = 1` so a tab opening mid-show is sent the current stack on connect rather than only
     * after the next mutation — the same reason `lastIncludedTargetFlow` replays.
     *
     * Reference inequality is the emit guard, which exactly skips the no-op mutations that return
     * their input list unchanged (`move` to the index a layer already occupies). Identical *content*
     * still emits; the client compares its own signature before waking the pads.
     */
    private val _layersFlow = MutableSharedFlow<LayersChange>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Flow of full layer-stack snapshots for WebSocket broadcasting. */
    val layersFlow: SharedFlow<LayersChange> = _layersFlow.asSharedFlow()

    private val layersEmitted = AtomicLong(0)

    // Numbering and emitting as one step, so emissions arrive in seq order and a gap means a drop.
    private val layersEmitLock = Any()

    /** One [layersFlow] emission: [seq] is one more than the previous, so a subscriber can see what DROP_OLDEST skipped. */
    data class LayersChange(val layers: List<ProgrammerLayer>, val seq: Long)

    /**
     * A programmer layer's dates (hall-notes D4): [press], the press that made it, which its values
     * are read at against an FX ([Slot.dateSeq]), and [fx], one later, its own FX's
     * [FxInstance.latestSeq], so within a layer the FX is over the value. [widened] dates the heads
     * and targets a widening press added, by key; every other key keeps the layer's own dates.
     */
    data class LayerDates(val press: Long, val fx: Long, val widened: Map<String, LayerDates> = emptyMap()) {
        /** The dates on [key]: a head's for a value, a target's for an FX. */
        fun at(key: String): LayerDates = widened[key] ?: this
    }

    /**
     * Each layer's [LayerDates], by layer id. Kept here rather than on [ProgrammerLayer], whose
     * equality Update and the layer frame read, and kept by the store so a same-project reload, which
     * hands the store on, keeps them. Pruned to the layers on the stack by [mutateLayers].
     */
    private val layerDates = ConcurrentHashMap<Int, LayerDates>()

    /** Date layer [layerId] now — a press, or a press again that widened it. */
    fun pressLayer(layerId: Int): LayerDates {
        val press = nextSeq()
        return LayerDates(press, nextSeq()).also { layerDates[layerId] = it }
    }

    /**
     * Date only [keys] of layer [layerId] now: a press that widened the layer onto them. The keys it
     * already held keep their dates, so a value or FX set on them since is not overtaken.
     */
    fun widenLayer(layerId: Int, keys: Set<String>) {
        if (keys.isEmpty()) return
        val press = nextSeq()
        val dates = LayerDates(press, nextSeq())
        layerDates.compute(layerId) { _, current ->
            current?.copy(widened = current.widened + keys.associateWith { dates }) ?: dates
        }
    }

    /** Layer [layerId]'s dates, dated now when it has none yet: one Include or an undo installed. */
    fun layerDates(layerId: Int): LayerDates =
        layerDates[layerId] ?: layerDates.computeIfAbsent(layerId) {
            val press = nextSeq()
            LayerDates(press, nextSeq())
        }

    private val epochCounter = AtomicLong(0)

    private val _referencesRevision = MutableStateFlow(0L)

    /**
     * Moves whenever a key's winning slot becomes or stops being a palette reference, or a referenced
     * palette is edited — what a pad's ring reads (palette-references plan D12) — so the layer frame,
     * which carries the rings, can be said again when no layer moved. Conflated: a burst is one change.
     */
    val referencesRevision: StateFlow<Long> = _referencesRevision.asStateFlow()

    private fun referencesMoved() {
        _referencesRevision.update { it + 1 }
    }

    /**
     * Monotonic mutation counter. Incremented on every put/clear (property or sideband) and
     * used to stamp [Slot.seq] on writes. Because a put claims its seq *before* installing
     * the slot, a reader can observe a new epoch ahead of the write it numbers — so this is
     * a change signal, not a happens-before edge. A consumer that derives a snapshot from
     * the map contents must key it on [coverageEpoch] (bumped after the mutation) or
     * tolerate a stale read.
     */
    val epoch: Long get() = epochCounter.get()

    private fun bumpEpoch(): Long = epochCounter.incrementAndGet()

    /**
     * A seq for a date kept outside the store — a programmer FX's [FxInstance.latestSeq], a layer's
     * press — so it orders against every slot's [Slot.seq] (hall-notes D1, D4).
     */
    fun nextSeq(): Long = bumpEpoch()

    /**
     * The date of the top value on (fixtureKey, attribute) — its [Slot.dateSeq] — or null when the
     * programmer holds nothing there. What [FxSuppression.heldBackByProgrammer] compares an `OVERRIDE`
     * programmer FX's [FxInstance.latestSeq] against. O(1), allocation-free: read on the tick.
     */
    fun topSeq(fixtureKey: String, attribute: String): Long? =
        attributes[fixtureKey]?.get(attribute)?.top?.dateSeq

    private val installCounter = AtomicLong(0)

    /**
     * A change signal a reader can trust: [epoch] plus a count bumped **after** each slot a put numbers
     * is installed. A put moves it twice — once when it numbers the slot, again once the slot is in — so
     * a reader that saw the first move and read the old value sees it move again. The surface's
     * readback polls it.
     */
    val revision: Long get() = epochCounter.get() + installCounter.get()

    private val coverageCounter = AtomicLong(0)

    /**
     * Monotonic counter of **coverage** changes — a (fixtureKey, attribute) entry gaining
     * its first slot or losing its last. The per-tick effect-suppression snapshot
     * (`FxEngine.programmerSuppression`) caches [activeAttributesByFixture] on this rather
     * than on [epoch]: coverage is all that map reports, and keying on [epoch] made every
     * busk-time fader write rebuild it on every compose pass for a byte-identical result.
     *
     * Always bumped **after** the map mutation it reports, never before. The bump is a
     * volatile write, so a reader that observes the new count also observes the mutation.
     * Bumping before installing would let a tick pair a pre-write map with the post-write
     * count and serve stale suppression until the next coverage change.
     */
    val coverageEpoch: Long get() = coverageCounter.get()

    private fun bumpCoverage() {
        coverageCounter.incrementAndGet()
    }

    // ── Property entries ────────────────────────────────────────────────────

    /**
     * Record [owner]'s value for (fixtureKey, attribute), replacing any previous slot the
     * same owner held there and moving the owner to the top of the stack.
     */
    fun put(
        owner: ProgrammerOwner,
        fixtureKey: String,
        attribute: String,
        value: CueAssignmentResolver.AttributeValue,
        touched: Boolean = true,
        sourceGroup: String? = null,
    ) = putValue(owner, fixtureKey, attribute, ProgrammerValue.Hard(value), touched, sourceGroup)

    /**
     * As [put], but for a caller that already has a [ProgrammerValue] — i.e. one writing a
     * a non-default [ProgrammerValue] arm. [put] stays the common door so the many literal call sites don't
     * have to name the wrapper. [dateSeq], when given, is the slot's date against an FX
     * ([Slot.dateSeq]) in place of its own seq: a Detach keeps its layer's press date.
     */
    fun putValue(
        owner: ProgrammerOwner,
        fixtureKey: String,
        attribute: String,
        value: ProgrammerValue,
        touched: Boolean = true,
        sourceGroup: String? = null,
        dateSeq: Long? = null,
    ) {
        mutating(owner)
        val seq = bumpEpoch()
        val slot = Slot(owner, value, touched, sourceGroup, seq = seq, dateSeq = dateSeq ?: seq)
        val byAttribute = attributes.computeIfAbsent(fixtureKey) { ConcurrentHashMap() }
        var covered = false
        var reference = value is ProgrammerValue.Reference
        byAttribute.compute(attribute) { _, holder ->
            covered = holder != null
            if (holder?.top?.value is ProgrammerValue.Reference) reference = true
            withSlot(holder, slot)
        }
        installCounter.incrementAndGet()
        if (!covered) bumpCoverage()
        if (reference) referencesMoved()
    }

    /**
     * As [put], but the slot goes **under** whatever owner holds the key now rather than on top, so
     * the value on stage does not change; with no owner there, or [owner] the only one, it is the
     * top. A layer's Detach under a Locate or a flash, which must keep the layer's value for when
     * that owner lets go. [dateSeq] as [putValue] takes it.
     */
    fun putBeneathTop(
        owner: ProgrammerOwner,
        fixtureKey: String,
        attribute: String,
        value: CueAssignmentResolver.AttributeValue,
        touched: Boolean = true,
        sourceGroup: String? = null,
        dateSeq: Long? = null,
    ) {
        mutating(owner)
        val seq = bumpEpoch()
        val slot = Slot(owner, ProgrammerValue.Hard(value), touched, sourceGroup, seq = seq, dateSeq = dateSeq ?: seq)
        val byAttribute = attributes.computeIfAbsent(fixtureKey) { ConcurrentHashMap() }
        var covered = false
        byAttribute.compute(attribute) { _, holder ->
            covered = holder != null
            val others = holder?.all().orEmpty().filter { it.owner != owner }
            if (others.isEmpty()) Single(slot) else Stack(listOf(others[0], slot) + others.drop(1))
        }
        installCounter.incrementAndGet()
        if (!covered) bumpCoverage()
    }

    /** One key's share of a cooked layer stack, ready for [putLayerSlots]. */
    data class LayerSlotWrite(
        val fixtureKey: String,
        val attribute: String,
        val value: CueAssignmentResolver.AttributeValue,
        /**
         * Rank of the layer that won this key, within the contributing layers
         * ([uk.me.cormack.lighting7.fx.CookWinner.index]). Stamped into the reserved
         * [LAYER_SEQ_BASE] band, never used as a raw `seq`.
         */
        val layerIndex: Int,
        /** The seq of the press that made that layer: the slot's [Slot.dateSeq] (hall-notes D4). */
        val pressSeq: Long,
        val sourceGroup: String? = null,
    )

    /**
     * Replace the [ProgrammerOwner.LAYERS] contribution wholesale with [writes].
     *
     * The layer stack is cooked outside the store and materialised here, so this is a **set**
     * operation rather than a series of puts: any key the new set doesn't name loses its layer slot.
     * Returns the keys whose *winning* value moved, for the caller to republish.
     *
     * Three properties of the implementation are deliberate.
     *
     * **Puts before clears.** Installing the new slots first and only then releasing the keys that
     * dropped out means no key is ever momentarily uncovered. The other order would let the cue or
     * baseline underneath show through for one publish on every key that survives, which on an
     * effect-covered key is a visible flash on each Look edit.
     *
     * **One epoch bump for the whole swap** (and at most one [coverageEpoch] bump, after every
     * mutation). [coverageEpoch] gates the per-tick effect-suppression snapshot
     * (`FxEngine.programmerSuppression`); bumping per key would make it rebuild once per key in the
     * middle of a half-applied stack.
     *
     * **`touched = false`.** These are not operator edits, so `RecordSource.TOUCHED` skips them —
     * which is exactly right, because Record saves the layer *stack* as layers and only the
     * operator's own rows as rows. The [ProgrammerOwner.UNPARK] slots use the same flag for the
     * same reason. `RecordSource.ALL` still sees them, which is what makes "flatten what's on
     * stage" mean something.
     *
     * The sideband is untouched: a layer never absorbs a raw channel write, or the operator's
     * channel-level drags would be destroyed on every recook.
     */
    fun putLayerSlots(writes: List<LayerSlotWrite>): Set<CueAssignmentResolver.Key> {
        val moved = HashSet<CueAssignmentResolver.Key>()
        val named = HashSet<Pair<String, String>>(writes.size)
        var coverageChanged = false

        for (write in writes) {
            named.add(write.fixtureKey to write.attribute)
            val slot = Slot(
                owner = ProgrammerOwner.LAYERS,
                value = ProgrammerValue.Hard(write.value),
                touched = false,
                sourceGroup = write.sourceGroup,
                seq = LAYER_SEQ_BASE + write.layerIndex,
                dateSeq = write.pressSeq,
            )
            val byAttribute = attributes.computeIfAbsent(write.fixtureKey) { ConcurrentHashMap() }
            var before: ProgrammerValue? = null
            byAttribute.compute(write.attribute) { _, holder ->
                if (holder == null) coverageChanged = true
                before = holder?.top?.value
                withSlot(holder, slot)
            }
            val after = byAttribute[write.attribute]?.top?.value
            if (before?.resolved != after?.resolved) {
                moved.add(CueAssignmentResolver.Key.fixture(write.fixtureKey, write.attribute))
            }
        }

        for ((fixtureKey, byAttribute) in attributes) {
            for (attribute in byAttribute.keys) {
                if (fixtureKey to attribute in named) continue
                var before: ProgrammerValue? = null
                byAttribute.computeIfPresent(attribute) { _, holder ->
                    before = holder.top.value
                    val next = withoutOwner(holder, ProgrammerOwner.LAYERS)
                    if (next == null) coverageChanged = true
                    next
                }
                val after = byAttribute[attribute]?.top?.value
                if (before != null && before.resolved != after?.resolved) {
                    moved.add(CueAssignmentResolver.Key.fixture(fixtureKey, attribute))
                }
            }
        }

        bumpEpoch()
        if (coverageChanged) bumpCoverage()
        return moved
    }

    /** The winning (most recent) slot for a property, or null when no owner holds it. */
    override fun get(fixtureKey: String, attribute: String): Slot? =
        attributes[fixtureKey]?.get(attribute)?.top

    /**
     * The store as it reads with [owner]'s slots taken out: each key's newest slot of any other owner.
     * A surface reads beneath [ProgrammerOwner.FLASH] this way, so a held flash does not move its
     * key's faders. Allocates nothing per read; the view is one object.
     */
    fun beneath(owner: ProgrammerOwner): ProgrammerReads = object : ProgrammerReads {
        override fun get(fixtureKey: String, attribute: String): Slot? =
            attributes[fixtureKey]?.get(attribute)?.let { topBeneath(it, owner) }

        override fun getChannelSlot(universe: Int, channel: Int): Slot? =
            channels[packChannelKey(universe, channel)]?.let { topBeneath(it, owner) }
    }

    private fun topBeneath(holder: Holder, owner: ProgrammerOwner): Slot? =
        if (holder.top.owner != owner) holder.top else holder.all().firstOrNull { it.owner != owner }

    /** All slots for a property, most recent first. Cold path — Record/state/tests. */
    fun slotsFor(fixtureKey: String, attribute: String): List<Slot> =
        attributes[fixtureKey]?.get(attribute)?.all() ?: emptyList()

    /**
     * Remove [owner]'s slot at (fixtureKey, attribute). No-op if that owner holds no
     * entry there; other owners' slots are untouched and the most recent of them becomes
     * the value [get] reports.
     *
     * Emptied per-fixture inner maps are deliberately NOT removed from [attributes]: an
     * empty-check-then-remove would race a concurrent [put] on another property of the
     * same fixture — [put]'s `computeIfAbsent` can return the same inner map instance an
     * instant before the reference-equality `remove(key, value)` deletes it, silently
     * losing the fresh write. Empty inner maps are bounded by the fixture count and cost
     * nothing ([coversFixture]/[entries]/[size] all tolerate them).
     */
    fun clear(owner: ProgrammerOwner, fixtureKey: String, attribute: String) {
        val byAttribute = attributes[fixtureKey] ?: return
        if (byAttribute[attribute]?.all()?.any { it.owner == owner } == true) mutating(owner)
        var changed = false
        var removedLast = false
        var reference = false
        byAttribute.computeIfPresent(attribute) { _, holder ->
            val next = withoutOwner(holder, owner)
            if (next !== holder) {
                changed = true
                reference = holder.top.value is ProgrammerValue.Reference || next?.top?.value is ProgrammerValue.Reference
            }
            if (next == null) removedLast = true
            next
        }
        if (changed) bumpEpoch()
        if (removedLast) bumpCoverage()
        if (reference) referencesMoved()
    }

    /**
     * Hand [from]'s slot at (fixtureKey, attribute) to [to] where it stands — same value, `seq`, age
     * and place in the stack, now touched — so nothing on stage moves and the sideband's recency
     * arbitration answers as before. A slot [to] already held there is dropped, unless it is the newer
     * of the two, in which case [from]'s is dropped instead. Returns whether [from] held one.
     */
    fun reown(from: ProgrammerOwner, to: ProgrammerOwner, fixtureKey: String, attribute: String): Boolean {
        val byAttribute = attributes[fixtureKey] ?: return false
        if (byAttribute[attribute]?.all()?.any { it.owner == from } == true) mutating()
        var moved = false
        byAttribute.computeIfPresent(attribute) { _, holder ->
            val slots = holder.all()
            val fromIndex = slots.indexOfFirst { it.owner == from }
            if (fromIndex < 0) return@computeIfPresent holder
            moved = true
            val toIndex = slots.indexOfFirst { it.owner == to }
            val next = if (toIndex in 0 until fromIndex) {
                slots.filterIndexed { i, _ -> i != fromIndex }
            } else {
                slots.mapIndexedNotNull { i, s ->
                    when (i) {
                        fromIndex -> Slot(to, s.value, touched = true, s.sourceGroup, s.seq, s.writtenAtMs, s.dateSeq)
                        toIndex -> null
                        else -> s
                    }
                }
            }
            if (next.size == 1) Single(next[0]) else Stack(next)
        }
        if (moved) bumpEpoch()
        return moved
    }

    /** [owner]'s own slot at (fixtureKey, attribute), whether or not it is on top. */
    fun valueFor(owner: ProgrammerOwner, fixtureKey: String, attribute: String): ProgrammerValue? =
        attributes[fixtureKey]?.get(attribute)?.all()?.firstOrNull { it.owner == owner }?.value

    // ── Channel sideband ────────────────────────────────────────────────────

    /**
     * Record [owner]'s raw channel value in the sideband. Used for channels with no backing
     * property (`updateChannel` on an unmapped channel) and for unpark hand-downs, which are
     * channel-shaped by nature — lifting a single unparked channel to a property entry would
     * freeze its sibling channels into the programmer.
     */
    fun putChannel(
        owner: ProgrammerOwner,
        universe: Int,
        channel: Int,
        value: UByte,
        touched: Boolean = true,
    ) {
        mutating(owner)
        val slot = Slot(
            owner,
            ProgrammerValue.Hard(CueAssignmentResolver.AttributeValue.Slider(value)),
            touched,
            sourceGroup = null,
            seq = bumpEpoch(),
        )
        channels.compute(packChannelKey(universe, channel)) { _, holder -> withSlot(holder, slot) }
        installCounter.incrementAndGet()
    }

    /** The winning sideband slot at (universe, channel), or null. Hot path. */
    override fun getChannelSlot(universe: Int, channel: Int): Slot? =
        channels[packChannelKey(universe, channel)]?.top

    /** The winning sideband value at (universe, channel), or null. Hot path. */
    fun getChannel(universe: Int, channel: Int): UByte? {
        val top = getChannelSlot(universe, channel) ?: return null
        return (top.value.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
    }

    /** Remove [owner]'s sideband slot at (universe, channel). */
    fun clearChannel(owner: ProgrammerOwner, universe: Int, channel: Int) {
        if (channels[packChannelKey(universe, channel)]?.all()?.any { it.owner == owner } == true) mutating(owner)
        var changed = false
        channels.computeIfPresent(packChannelKey(universe, channel)) { _, holder ->
            val next = withoutOwner(holder, owner)
            if (next !== holder) changed = true
            next
        }
        if (changed) bumpEpoch()
    }

    /** [owner]'s own sideband value at (universe, channel), whether or not it is on top. */
    fun channelValueFor(owner: ProgrammerOwner, universe: Int, channel: Int): UByte? {
        val slot = channels[packChannelKey(universe, channel)]?.all()?.firstOrNull { it.owner == owner }
            ?: return null
        return (slot.value.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value
    }

    /**
     * Drop every sideband slot (all owners) on the given channels. Called by the engine
     * when a deliberate property write lands, so a stale unpark or raw-channel value under
     * the property cannot resurface when the property entry is later cleared — property
     * entries absorb the sideband beneath them rather than stacking across granularities.
     */
    fun clearChannelsAbsorbedBy(channelKeys: Iterable<Long>) {
        if (channelKeys.any { channels.containsKey(it) }) mutating()
        var removed = false
        for (key in channelKeys) {
            if (channels.remove(key) != null) removed = true
        }
        if (removed) bumpEpoch()
    }

    // ── Sweeps ──────────────────────────────────────────────────────────────

    /**
     * Remove every slot [owner] holds anywhere in the store (property entries and sideband),
     * returning the number of keys swept. Cold-path stale-record recovery: when a release
     * can no longer resolve the fixture an entry was recorded against (rekeyed fixture,
     * rebuilt group), the targeted clear is unreachable and the stranded slot would
     * otherwise survive forever — resurfacing later as a ghost value once an owner stacked
     * above it clears. Sweeping is safe whenever all of an owner's entries are released
     * together, which holds for every current owner with a release path.
     */
    fun clearOwner(owner: ProgrammerOwner): Int {
        if (holds(owner)) mutating(owner)
        var swept = 0
        var coverageChanged = false
        var referenceSwept = false
        // Emptied inner maps are left in place — see [clear] for the race a
        // check-then-remove would open against a concurrent [put] on the same fixture.
        for (byAttribute in attributes.values) {
            for (attribute in byAttribute.keys) {
                byAttribute.computeIfPresent(attribute) { _, holder ->
                    val next = withoutOwner(holder, owner)
                    if (next !== holder) {
                        swept++
                        if (holder.top.value is ProgrammerValue.Reference || next?.top?.value is ProgrammerValue.Reference) referenceSwept = true
                    }
                    if (next == null) coverageChanged = true
                    next
                }
            }
        }
        for (key in channels.keys) {
            channels.computeIfPresent(key) { _, holder ->
                val next = withoutOwner(holder, owner)
                if (next !== holder) swept++
                next
            }
        }
        if (swept > 0) bumpEpoch()
        if (coverageChanged) bumpCoverage()
        if (referenceSwept) referencesMoved()
        return swept
    }

    /**
     * Remove every entry for every owner — property entries and sideband.
     *
     * Also drops [lastIncludedTarget]: Clear releases everything Include staged, so there is
     * nothing left to write back and a surviving target would offer an Update that silently
     * did nothing.
     */
    fun clearAll() {
        if (holdsTrackedContent()) mutating()
        val reference = referencedPalettes().isNotEmpty()
        attributes.clear()
        channels.clear()
        _lastIncludedTarget.value = null
        // The stack goes with the slots it produced. Leaving it would let the next recook — any
        // Look edit, anywhere — put the whole look back on stage after the operator cleared it.
        synchronized(layersLock) {
            layers = emptyList()
            layerDates.clear()
        }
        includedLayerSnapshot = emptyList()
        includedKeys = null
        sourceKeys = null
        recordedValues = null
        bumpEpoch()
        bumpCoverage()
        if (reference) referencesMoved()
    }

    // ── History (undo plan §3.6) ───────────────────────────────────────────

    /**
     * Called at the head of every mutation an operator's gesture can make — the slot writes and
     * clears, the layer list, the include target — before anything moves, so the programmer's history
     * can take its step from the store as it stood. Not called for [putLayerSlots], which only
     * re-derives the layers' values (a Look edit's recook), nor for the [UNTRACKED_OWNERS].
     */
    @Volatile
    var beforeMutation: () -> Unit = {}

    private fun mutating(owner: ProgrammerOwner? = null) {
        if (owner == null || owner !in UNTRACKED_OWNERS) beforeMutation()
    }

    /** Whether [owner] holds any slot, a property's or the sideband's. */
    private fun holds(owner: ProgrammerOwner): Boolean =
        attributes.values.any { byAttribute -> byAttribute.values.any { holder -> holder.all().any { it.owner == owner } } } ||
            channels.values.any { holder -> holder.all().any { it.owner == owner } }

    /** Whether Clear would change anything a programmer step keeps. */
    private fun holdsTrackedContent(): Boolean =
        layers.isNotEmpty() || _lastIncludedTarget.value != null || includedLayerSnapshot.isNotEmpty() || includedKeys != null ||
            attributes.values.any { byAttribute -> byAttribute.values.any { holder -> holder.all().any { it.owner !in UNTRACKED_OWNERS } } } ||
            channels.values.any { holder -> holder.all().any { it.owner !in UNTRACKED_OWNERS } }

    /**
     * What a programmer step keeps of the store: each key's slots but the [UNTRACKED_OWNERS]' (immutable,
     * so shared rather than copied), the layer list, and the Include bookkeeping §3.6 names. Not Blind
     * or the epochs, and not [sourceKeys] or [recordedValues], which describe the stored source as the
     * last Include, Record or Update read it, and so stay as they are on a restore.
     */
    data class StoreSnapshot(
        val attributes: Map<String, Map<String, List<Slot>>>,
        val channels: Map<Long, List<Slot>>,
        val layers: List<ProgrammerLayer>,
        val includedLayerSnapshot: List<ProgrammerLayer>,
        val lastIncludedTarget: IncludedTarget?,
        val includedKeys: IncludedKeys?,
        /** Each of [layers]' [LayerDates], so a restored layer is as late as it was. */
        val layerDates: Map<Int, LayerDates> = emptyMap(),
    ) {
        /** The (fixture, property) keys this snapshot holds a slot on. */
        fun activeKeys(): Set<CueAssignmentResolver.Key> = buildSet {
            for ((fixtureKey, byAttribute) in attributes) {
                for (attribute in byAttribute.keys) add(CueAssignmentResolver.Key.fixture(fixtureKey, attribute))
            }
        }

        /** The winning value on [key], or null. */
        fun topValue(key: CueAssignmentResolver.Key): CueAssignmentResolver.AttributeValue? =
            attributes[key.targetKey]?.get(key.attribute)?.firstOrNull()?.value?.resolved
    }

    fun snapshot(): StoreSnapshot = StoreSnapshot(
        attributes = buildMap {
            for ((fixtureKey, byAttribute) in attributes) {
                val held = buildMap {
                    for ((attribute, holder) in byAttribute) tracked(holder.all())?.let { put(attribute, it) }
                }
                if (held.isNotEmpty()) put(fixtureKey, held)
            }
        },
        channels = buildMap { for ((key, holder) in channels) tracked(holder.all())?.let { put(key, it) } },
        layers = layers,
        includedLayerSnapshot = includedLayerSnapshot,
        lastIncludedTarget = _lastIncludedTarget.value,
        includedKeys = includedKeys,
        layerDates = HashMap(layerDates),
    )

    private fun tracked(slots: List<Slot>): List<Slot>? =
        slots.filter { it.owner !in UNTRACKED_OWNERS }.ifEmpty { null }

    /**
     * Put the store back as [snapshot] holds it, publishing nothing — `ProgrammerWriter.restore` does
     * that. Each key takes its slots before any key the snapshot lacks is dropped, so no key held in
     * both is uncovered for a pass. What the [UNTRACKED_OWNERS] hold now stays, in recency order among
     * the restored slots: a held flash, an unpark's hand-down. A layer still in the stack keeps the cue
     * row an Update since tied it to. Blind is left as it is.
     */
    fun restore(snapshot: StoreSnapshot) {
        fun holderOf(slots: List<Slot>): Holder? = when (slots.size) {
            0 -> null
            1 -> Single(slots[0])
            else -> Stack(slots)
        }
        fun withUntracked(restored: List<Slot>, current: Holder?): Holder? {
            val untracked = current?.all().orEmpty().filter { it.owner in UNTRACKED_OWNERS }
            return holderOf(if (untracked.isEmpty()) restored else (restored + untracked).sortedByDescending { it.seq })
        }
        for ((fixtureKey, held) in snapshot.attributes) {
            val byAttribute = attributes.computeIfAbsent(fixtureKey) { ConcurrentHashMap() }
            for ((attribute, slots) in held) byAttribute.compute(attribute) { _, current -> withUntracked(slots, current) }
        }
        for ((fixtureKey, byAttribute) in attributes) {
            val held = snapshot.attributes[fixtureKey]
            for (attribute in byAttribute.keys) {
                if (held?.containsKey(attribute) != true) byAttribute.computeIfPresent(attribute) { _, current -> withUntracked(emptyList(), current) }
            }
        }
        for ((key, slots) in snapshot.channels) channels.compute(key) { _, current -> withUntracked(slots, current) }
        for (key in channels.keys) {
            if (!snapshot.channels.containsKey(key)) channels.computeIfPresent(key) { _, current -> withUntracked(emptyList(), current) }
        }
        synchronized(layersLock) {
            val now = layers.associateBy { it.layerId }
            layers = snapshot.layers.map { layer ->
                val row = now[layer.layerId]?.sourceCueLayerId ?: return@map layer
                if (row == layer.sourceCueLayerId) layer else layer.copy(sourceCueLayerId = row)
            }
            layerDates.keys.retainAll(layers.mapTo(HashSet()) { it.layerId })
            for (layer in layers) snapshot.layerDates[layer.layerId]?.let { layerDates[layer.layerId] = it }
        }
        _lastIncludedTarget.value = snapshot.lastIncludedTarget
        includedKeys = snapshot.includedKeys
        bumpEpoch()
        bumpCoverage()
        referencesMoved()
        // Its setter says the stack again, which every tab redraws the layer list from.
        includedLayerSnapshot = snapshot.includedLayerSnapshot
    }

    /** A step's head for a gesture whose first write is bookkeeping the hooks do not see — Look Include. */
    fun beforeGesture() = mutating()

    // ── Enumeration (cold path: Record, blind republish, state broadcast) ───

    /** One property entry as seen from outside: winning slot first. */
    data class EntryView(
        val fixtureKey: String,
        val attribute: String,
        /** Most recent first; `slots[0]` is the winning contribution. */
        val slots: List<Slot>,
    )

    /** One sideband entry as seen from outside. */
    data class ChannelEntryView(
        val universe: Int,
        val channel: Int,
        val slots: List<Slot>,
    )

    /** Snapshot of every property entry. Cold path. */
    fun entries(): List<EntryView> = buildList {
        for ((fixtureKey, byAttribute) in attributes) {
            for ((attribute, holder) in byAttribute) {
                add(EntryView(fixtureKey, attribute, holder.all()))
            }
        }
    }

    /**
     * For every property key whose **winning** slot is a [ProgrammerOwner.LAYERS] contribution, the
     * rank of the layer that wrote it.
     *
     * The rank is recovered from the slot's reserved `seq` band rather than stored a second time:
     * [putLayerSlots] stamps `LAYER_SEQ_BASE + layerIndex` precisely so layer slots stay *mutually*
     * ordered by rank, which makes the rank readable back. The decode belongs here rather than in
     * the caller because [LAYER_SEQ_BASE] is this class's invariant, and a second site
     * reconstructing ranks from raw `seq` values is a second site to get the band arithmetic wrong.
     *
     * Only *winning* slots are reported, and that restriction is the whole contract. A layer slot
     * sits at the tail of its stack, so any local busk over the same key outranks it; naming the
     * layer for such a key would tell the operator their colour came from a Look when it came from
     * their own hand. Keys won by `web`, `surface`, `flash`, `locate`, `unpark` or park are absent.
     *
     * Cold path — provenance recomputes on layer events, never per frame.
     */
    fun layerWinnerRankByKey(): Map<CueAssignmentResolver.Key, Int> = buildMap {
        for ((fixtureKey, byAttribute) in attributes) {
            for ((attribute, holder) in byAttribute) {
                val top = holder.top
                if (top.owner != ProgrammerOwner.LAYERS) continue
                put(
                    CueAssignmentResolver.Key.fixture(fixtureKey, attribute),
                    (top.seq - LAYER_SEQ_BASE).toInt(),
                )
            }
        }
    }

    /**
     * The rank of the layer that wrote [slot], when it is a [ProgrammerOwner.LAYERS] slot — the
     * same decode [layerWinnerRankByKey] makes, for a slot that need not be winning. Null for any
     * other owner. Cold path: `programmer.keyStack` names every slot on a key, the layer's among
     * them, with the layer it came from.
     */
    fun layerRankOf(slot: Slot): Int? =
        if (slot.owner == ProgrammerOwner.LAYERS) (slot.seq - LAYER_SEQ_BASE).toInt() else null

    /**
     * The layer that wrote [entry]'s layer slot and its value, winning or not. [contributing] is
     * [layers]' [contributing][List.contributing] list. Null where no layer sets the key.
     */
    fun layerValueOf(
        entry: EntryView,
        contributing: List<ProgrammerLayer>,
    ): Pair<ProgrammerLayer, CueAssignmentResolver.AttributeValue>? = entry.slots.firstNotNullOfOrNull { slot ->
        layerRankOf(slot)?.let(contributing::getOrNull)?.let { it to slot.value.resolved }
    }

    /** Snapshot of every sideband entry. Cold path. */
    fun channelEntries(): List<ChannelEntryView> = buildList {
        for ((packed, holder) in channels) {
            add(ChannelEntryView(unpackChannelUniverse(packed), unpackChannelNumber(packed), holder.all()))
        }
    }

    /** The (fixture, property) keys currently holding at least one slot. Cold path. */
    fun activeKeys(): Set<CueAssignmentResolver.Key> = buildSet {
        for ((fixtureKey, byAttribute) in attributes) {
            for (attribute in byAttribute.keys) {
                add(CueAssignmentResolver.Key.fixture(fixtureKey, attribute))
            }
        }
    }

    /**
     * fixtureKey → property names with at least one slot. Feeds the per-tick effect
     * suppression snapshot; cache the result keyed on [coverageEpoch] — [epoch] moves on
     * every value rewrite and is stamped before the write lands, so it can neither pace
     * this scan nor guarantee the scan sees the mutation that bumped it.
     *
     * **This is the programmer's one "holds and suppresses" predicate** (fixture-fx-sheets plan
     * W4). A key here is one the programmer holds *and* one on which it holds every non-band
     * effect back ([FxSuppression.heldBackByProgrammer]) — on **that key**, and no other: a
     * `pan` entry holds back an effect on `pan`, not a Circle on `position` painting the same
     * channel. The raw-channel sideband is absent altogether: a sideband slot holds a value —
     * provenance attributes it to the property covering its channel — but the engine suppresses
     * nothing for it. So provenance asks the same predicate, over the engine's same snapshot, of
     * the key an effect paints before it names the programmer as a key's winner. Two readers, one
     * map.
     */
    fun activeAttributesByFixture(): Map<String, Set<String>> {
        if (attributes.isEmpty()) return emptyMap()
        val out = HashMap<String, Set<String>>(attributes.size)
        for ((fixtureKey, byAttribute) in attributes) {
            if (byAttribute.isEmpty()) continue
            out[fixtureKey] = HashSet(byAttribute.keys)
        }
        return out.ifEmpty { emptyMap() }
    }

    /** Number of properties holding at least one slot. Tests / diagnostics. */
    val size: Int get() = attributes.values.sumOf { it.size }

    /** Number of sideband channels holding at least one slot. Tests / diagnostics. */
    val channelCount: Int get() = channels.size

    /** True when no property entry or sideband slot exists. Cold path (walks fixtures). */
    val isEmpty: Boolean get() = channels.isEmpty() && attributes.values.all { it.isEmpty() }

    /**
     * O(1) hot-path gate: does the programmer hold any property entry for [fixtureKey]?
     * (The sideband is checked separately via [hasSidebandEntries] — per-channel coverage
     * can't be answered per fixture without resolving the patch.)
     */
    fun coversFixture(fixtureKey: String): Boolean =
        attributes[fixtureKey]?.isNotEmpty() == true

    /** Every palette some slot references. */
    fun referencedPalettes(): Set<UUID> = buildSet {
        for (byAttribute in attributes.values) for (holder in byAttribute.values) for (slot in holder.all()) {
            (slot.value as? ProgrammerValue.Reference)?.let { add(it.paletteUuid) }
        }
    }

    /**
     * Every key holding a slot that references [paletteUuid], whichever owner's (D4's in-memory
     * index, read off the slots themselves).
     */
    fun referenceKeys(paletteUuid: UUID): Set<CueAssignmentResolver.Key> = buildSet {
        for ((fixtureKey, byAttribute) in attributes) {
            for ((attribute, holder) in byAttribute) {
                if (holder.all().any { (it.value as? ProgrammerValue.Reference)?.paletteUuid == paletteUuid }) {
                    add(CueAssignmentResolver.Key.fixture(fixtureKey, attribute))
                }
            }
        }
    }

    /**
     * Re-resolve every slot referencing [paletteUuid] through [resolve], in place: owner, touched
     * flag and write seq kept, so a palette edit moves the value without being anyone's write
     * (palette-references plan D5). Answers the keys whose value changed.
     */
    fun reresolveReferences(
        paletteUuid: UUID,
        resolve: (fixtureKey: String, attribute: String, current: ProgrammerValue.Reference) -> ProgrammerValue.Reference,
    ): Set<CueAssignmentResolver.Key> {
        val changed = HashSet<CueAssignmentResolver.Key>()
        val keys = referenceKeys(paletteUuid)
        for (key in keys) {
            var moved = false
            attributes[key.targetKey]?.computeIfPresent(key.attribute) { _, holder ->
                val slots = holder.all().map { slot ->
                    val reference = slot.value as? ProgrammerValue.Reference
                    if (reference == null || reference.paletteUuid != paletteUuid) return@map slot
                    val next = resolve(key.targetKey, key.attribute, reference)
                    if (next == reference) return@map slot
                    moved = true
                    Slot(slot.owner, next, slot.touched, slot.sourceGroup, slot.seq, slot.writtenAtMs, slot.dateSeq)
                }
                if (!moved) holder else if (slots.size == 1) Single(slots[0]) else Stack(slots)
            }
            if (moved) changed += key
        }
        if (changed.isNotEmpty()) bumpEpoch()
        // The palette moved under its references, which changes what it covers on each head, whatever the values did.
        if (keys.isNotEmpty()) referencesMoved()
        return changed
    }

    /**
     * The winning slot on [fixtureKey]/[attribute] made a reference to [paletteUuid] at the value it
     * holds now, in place — owner, touched flag and write seq kept — so nothing on stage moves
     * (palette-references plan D15); an Include slot keeps its place under a `WEB` reference at the
     * same value. A check's slot is passed over for the slot under it, and a layer's is left as it
     * is. Answers whether it changed.
     */
    fun referenceInPlace(fixtureKey: String, attribute: String, paletteUuid: UUID): Boolean {
        val slot = attributes[fixtureKey]?.get(attribute)?.all()?.firstOrNull { it.owner != ProgrammerOwner.CHECK } ?: return false
        if (slot.owner == ProgrammerOwner.LAYERS || (slot.value as? ProgrammerValue.Reference)?.paletteUuid == paletteUuid) return false
        val reference = ProgrammerValue.Reference(paletteUuid, slot.value.resolved)
        // An Include slot is Update's baseline, so the reference goes over it as the operator's own
        // value, the bytes the same, and Update writes it back.
        val include = slot.owner == ProgrammerOwner.INCLUDE
        mutating(if (include) ProgrammerOwner.WEB else slot.owner)
        val web = if (include) bumpEpoch().let { seq -> Slot(ProgrammerOwner.WEB, reference, true, slot.sourceGroup, seq) } else null
        var moved = false
        attributes[fixtureKey]?.computeIfPresent(attribute) { _, holder ->
            val slots = holder.all()
            val at = slots.indexOfFirst { it === slot }
            if (at < 0) return@computeIfPresent holder
            moved = true
            val next = if (web != null) {
                slots.take(at).filter { it.owner != ProgrammerOwner.WEB } + web + slots.drop(at).filter { it.owner != ProgrammerOwner.WEB }
            } else {
                slots.take(at) + Slot(slot.owner, reference, slot.touched, slot.sourceGroup, slot.seq, slot.writtenAtMs, slot.dateSeq) + slots.drop(at + 1)
            }
            if (next.size == 1) Single(next[0]) else Stack(next)
        }
        if (moved) {
            if (web != null) installCounter.incrementAndGet() else bumpEpoch()
            referencesMoved()
        }
        return moved
    }

    /**
     * Every slot referencing [paletteUuid] made literal at the value it resolves to now, in place,
     * as a forced palette delete leaves them (palette-references plan D8). Answers the keys changed.
     */
    fun hardenReferences(paletteUuid: UUID): Set<CueAssignmentResolver.Key> {
        val changed = HashSet<CueAssignmentResolver.Key>()
        for (key in referenceKeys(paletteUuid)) {
            attributes[key.targetKey]?.computeIfPresent(key.attribute) { _, holder ->
                val slots = holder.all().map { slot ->
                    val reference = slot.value as? ProgrammerValue.Reference
                    if (reference?.paletteUuid != paletteUuid) slot
                    else Slot(slot.owner, ProgrammerValue.Hard(reference.resolved), slot.touched, slot.sourceGroup, slot.seq, slot.writtenAtMs, slot.dateSeq)
                }
                if (slots.size == 1) Single(slots[0]) else Stack(slots)
            }
            changed += key
        }
        if (changed.isNotEmpty()) {
            bumpEpoch()
            referencesMoved()
        }
        return changed
    }

    /** O(1) hot-path gate: does the sideband hold any slot at all? */
    val hasSidebandEntries: Boolean get() = channels.isNotEmpty()

    // ── Slot-stack mechanics (shared by properties and sideband) ────────────

    private fun withSlot(holder: Holder?, slot: Slot): Holder {
        // The layer stack's cooked contribution goes to the **bottom** of the key's stack, not the
        // top. Its rank is author-declared — later layers win, and the local layer wins over all of
        // them — whereas this stack's order is write-recency, re-derived on every put. Head-inserting
        // it would hide the operator's own WEB/SURFACE slot underneath it, because [get] returns
        // `top` and both SliderTarget and SettingTarget take the property entry's value
        // unconditionally, without consulting `seq`.
        if (slot.owner == ProgrammerOwner.LAYERS) return withLayerSlot(holder, slot)
        return when (holder) {
            null -> Single(slot)
            is Single ->
                if (holder.slot.owner == slot.owner) Single(slot)
                else Stack(listOf(slot, holder.slot))
            is Stack -> Stack(buildList(holder.slots.size + 1) {
                add(slot)
                for (s in holder.slots) if (s.owner != slot.owner) add(s)
            })
        }
    }

    private fun withLayerSlot(holder: Holder?, slot: Slot): Holder = when (holder) {
        null -> Single(slot)
        is Single ->
            if (holder.slot.owner == slot.owner) Single(slot)
            else Stack(listOf(holder.slot, slot))
        is Stack -> {
            val rest = holder.slots.filter { it.owner != slot.owner }
            if (rest.isEmpty()) Single(slot) else Stack(rest + slot)
        }
    }

    /** [holder] with [owner]'s slot removed: null when empty, same instance when absent. */
    private fun withoutOwner(holder: Holder, owner: ProgrammerOwner): Holder? = when (holder) {
        is Single -> if (holder.slot.owner == owner) null else holder
        is Stack -> {
            val rest = holder.slots.filter { it.owner != owner }
            when (rest.size) {
                holder.slots.size -> holder
                1 -> Single(rest[0])
                else -> Stack(rest)
            }
        }
    }


    companion object {
        /**
         * Base of the reserved [Slot.seq] band for layer-materialised slots.
         *
         * Every real write gets `seq >= 1` ([bumpEpoch] is `incrementAndGet` from 0), so this band
         * sits strictly below all of them: any operator write beats a layer in
         * [uk.me.cormack.lighting7.fx.FxTarget.composeProgrammerOver]'s cross-granularity recency
         * comparison, whichever happened first in wall-clock time.
         *
         * **Two things about this constant are load-bearing.**
         *
         * It is not `0`, and it is not a single value shared by every layer slot. Layer slots are
         * stamped `LAYER_SEQ_BASE + layerIndex`, so they stay *mutually* ordered by layer rank.
         * A flat value would make two layer slots tie on `seq` — which cannot happen anywhere else
         * in this store, and which the four `composeProgrammerOver` overrides resolve
         * **inconsistently**: `SliderTarget` lets an explicit `white` row beat a Colour entry's
         * bundled white on a tie, while `ColourTarget.extendedComponent` lets the Colour entry win.
         * Both write the same DMX channel, so a tie makes the output depend on which `FxTarget` was
         * inferred last for the key.
         *
         * And it is not `Long.MIN_VALUE`, which those same overrides use as the "nothing here"
         * sentinel. A slot stamped with it would be read as absent and lose to any sideband value.
         */
        const val LAYER_SEQ_BASE: Long = Long.MIN_VALUE / 2

        /**
         * Owners whose writes are no operator's gesture and so take no programmer step: an unpark's
         * hand-down (the park belongs to the show's history, D4), a flash, which lets go on release, and a
         * check, which holds the stage for a focus call and puts it back when it ends.
         */
        val UNTRACKED_OWNERS = setOf(ProgrammerOwner.UNPARK, ProgrammerOwner.FLASH, ProgrammerOwner.CHECK)
    }
}
