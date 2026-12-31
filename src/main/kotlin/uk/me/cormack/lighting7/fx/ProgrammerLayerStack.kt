package uk.me.cormack.lighting7.fx

import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.sameTargets
import uk.me.cormack.lighting7.models.withCycleOverride
import uk.me.cormack.lighting7.show.Fixtures
import uk.me.cormack.lighting7.state.State
import java.util.UUID
import uk.me.cormack.lighting7.models.ElementStates
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.models.LayerSourceKind
import uk.me.cormack.lighting7.models.layerTargets
import uk.me.cormack.lighting7.state.lookSceneryOf

private val logger = LoggerFactory.getLogger("ProgrammerLayerStack")

/**
 * One Look or template applied to the programmer, at a declared position in its stack.
 *
 * The in-memory twin of `DaoCueLayer`, minus the three timing columns: there is no trigger manager
 * for the programmer and a programmer layer is always immediate. Include drops a cue's timed layers
 * rather than pretending to hold them, and Update leaves them untouched.
 */
data class ProgrammerLayer(
    /** In-memory identity from [ProgrammerStore.mintLayerId]. **Not** a `DaoCueLayer` id. */
    val layerId: Int,
    /** What this layer applies — see [LayerSource]. */
    val source: LayerSource,
    val sortOrder: Int,
    val enabled: Boolean = true,
    val targets: List<CueTargetDto> = emptyList(),
    val attributeMask: String? = null,
    val blendMode: String = "OVERRIDE",
    val amount: Double = 1.0,
    val stomp: Boolean = false,
    val speedMasterUuid: UUID? = null,
    val rateSpeedMasterUuid: UUID? = null,
    /**
     * The `DaoCueLayer` row this was minted from, when Include loaded it out of a cue. Update's
     * structural diff keys on this to tell an edited layer from a new one.
     */
    val sourceCueLayerId: Int? = null,
    /**
     * Overrides every effect's own beat division when this layer spawns them.
     *
     * Programmer-only, and deliberately not on `CookLayer`/`DaoCueLayer`: it exists because the
     * busking-pad toggle has always accepted one, and a cue layer has no equivalent gesture. No
     * shipping client sends it today; it is honoured rather than quietly dropped because the route
     * documents it.
     */
    val cycleOverride: Double? = null,
) {
    /** What a cue row holds for this layer beside its source and place: the fields Update retunes. */
    fun cueFields() = CueLayerFields(enabled, targets, attributeMask, blendMode, amount, stomp, speedMasterUuid, rateSpeedMasterUuid)

    internal fun toCookLayer() = CookLayer(
        source = source,
        sortOrder = sortOrder,
        enabled = enabled,
        targets = targets,
        attributeMask = attributeMask,
        blendMode = blendMode,
        amount = amount,
        stomp = stomp,
        speedMasterUuid = speedMasterUuid,
        rateSpeedMasterUuid = rateSpeedMasterUuid,
        layerId = layerId,
    )
}

/**
 * The layers that contribute, in rank order: what [CookWinner.index] and [ProgrammerStore.layerRankOf]
 * count through.
 */
internal fun List<ProgrammerLayer>.contributing(): List<ProgrammerLayer> {
    val byId = associateBy { it.layerId }
    return CueComposer.contributingLayers(map { it.toCookLayer() }).map { byId.getValue(it.layerId) }
}

/**
 * A cue layer's fields beside its source and place — one list, so Update's writer
 * (`writeLayerStackIntoCue`) and the change count ([ProgrammerStore.layerChangesSinceInclude]) cannot
 * disagree about what a retune is.
 */
data class CueLayerFields(
    val enabled: Boolean,
    val targets: List<CueTargetDto>,
    val attributeMask: String?,
    val blendMode: String,
    val amount: Double,
    val stomp: Boolean,
    val speedMasterUuid: UUID?,
    val rateSpeedMasterUuid: UUID?,
)

/** What a recook moved, for the caller to report. */
data class ProgrammerLayerOutcome(
    val keysRepublished: Int,
    val fxSpawned: Int,
    val fxRetracted: Int,
    val fxRepriorised: Int,
)

/**
 * What a pad press did — see [ProgrammerLayerStack.toggle].
 *
 * [action] is `"applied"` or `"removed"`, the two words the pads have always read. [fxCount] is
 * the effects that moved *for this layer* (spawned on apply, retracted on remove). [released] is
 * how many **other** records' layers an apply took the pressed targets off — a solo bank's
 * siblings, and the palettes of a pressed palette's family and kind — counting a layer narrowed to
 * the targets the press did not name as well as one dropped outright, since from the pressed
 * targets' point of view both are gone. Always 0 on a remove. A press rewriting one of its **own**
 * record's layers is not a release: that is the same pad extending or clearing itself.
 */
data class ToggleOutcome(
    val action: String,
    val fxCount: Int,
    val released: Int = 0,
    /** A per-fixture palette's heads the press did not name (palette-references plan D14). */
    val omitted: List<String> = emptyList(),
    /** Pressed heads a value palette lands nothing on (D14). */
    val notCovered: List<String> = emptyList(),
)

/** What [ProgrammerLayerStack.detach] did: values written into Local, and effects that became Local. */
data class DetachOutcome(val written: Int, val effects: Int)

/** What [ProgrammerLayerStack.applyAsValues] did: values written into Local, and the Local effects it started. */
data class ApplyValuesOutcome(val written: Int, val fxIds: List<Long>)

/** What [ProgrammerLayerStack.resetFxToPalette] did. */
sealed interface ResetToPaletteOutcome {
    /** The instance now runs the template's current effect; [instance] is the one now live. */
    data class Reset(val instance: FxInstance) : ResetToPaletteOutcome

    /** No effect with that id is running. */
    data object NotFound : ResetToPaletteOutcome

    /** It is running but cannot be reset: [code] says why. */
    data class Refused(val code: String, val message: String) : ResetToPaletteOutcome

    companion object {
        /** No template layer in the programmer spawned this instance. */
        const val NOT_FROM_PALETTE = "FX_NOT_FROM_PALETTE"

        /** Its template no longer resolves — deleted, or emptied of its effect. */
        const val PALETTE_GONE = "FX_PALETTE_GONE"
    }
}

/** How much of one target a library record is applied to — see [ProgrammerLayerStack.appliedState]. */
enum class AppliedExtent {
    /** Every head the target names is covered. A fixture is only ever this or absent. */
    ALL,

    /** Some of a group's heads are covered and some are not. */
    SOME,
}

/** One target a record is applied to, and how much of it. */
data class AppliedTarget(val target: CueTargetDto, val extent: AppliedExtent)

/** One Look or template, and every target it is currently applied to. */
data class AppliedSource(val source: LayerSource, val targets: List<AppliedTarget>)

/**
 * The programmer's ordered Look-layer stack: the live, editable twin of a cue's layer list.
 *
 * ## Materialise, don't compose at read
 *
 * Every mutation re-cooks the whole stack and **materialises the result into
 * [ProgrammerOwner.LAYERS] slots**, rather than teaching the 50 Hz read path about layers.
 *
 * The reason is not the per-tick cost. `FxTarget.composeProgrammerOver` is only reached for keys a
 * running effect covers; everything *else* about the programmer is answered by cold-path coverage
 * oracles — `coversFixture` (the gate in `LayerResolver.fallbackFor`), `activeAttributesByFixture`
 * (effect suppression), `activeKeys` (provenance, blind republish, Clear), `entries` (Record and
 * the wire snapshot). Composing at read would make **every one of those** layer-aware, and each
 * needs the cooked key set — so it would mean cooking anyway, plus cooking per fixture per tick.
 * Materialising gets all of them unchanged, and keeps one composition implementation
 * ([CueComposer.cook]) rather than two.
 *
 * The cost worth knowing: a rig-wide layer makes `coversFixture` true for every fixture, defeating
 * the O(1) gate that exists to stop the colour path's bundled-slider scan taxing heads the
 * programmer isn't touching. Already reachable today via a rig-wide Locate, and it only bites for
 * keys under a running effect.
 *
 * ## Concurrency
 *
 * Three rules, in order of how expensive they are to get wrong:
 *
 * 1. **Cook outside every engine lock.** [LookRegistry.expanded] can fall through to
 *    `loadLookSnapshot`, which opens its own transaction and must never run under
 *    the Layer 4 publish lock (`CascadePublisher`'s, reached via `locked`). So a recook is always: cook → [ProgrammerStore.putLayerSlots]
 *    (lock-free) → [ProgrammerWriter.republishKeys] (which takes the lock, and is the only step
 *    that does).
 * 2. **Lock order is `layersLock` → the publish lock.** Nothing in `CascadePublisher` or
 *    `FxEngine` calls back into this class, so the reverse never arises today; it is stated so
 *    it stays that way. [coverage] adds one more inner lock — `Fixtures`' register read lock,
 *    taken inside [ProgrammerStore.mutateLayers] when a press expands a sibling's groups — and it
 *    is safe for the same reason: a group lookup is a map read that cannot call back here, and the
 *    one path holding the register's *write* lock (`Fixtures.register`) fires its listeners after
 *    releasing it.
 * 3. **One recook per mutation.** [ProgrammerStore.mutateLayers] serialises the list edit, then the
 *    cook happens outside it — two mutations racing therefore both cook, and the later publish
 *    wins. That is correct rather than merely tolerable: both cooked from a list that really
 *    existed, and the store's own `compute` makes each materialisation atomic per key.
 */
class ProgrammerLayerStack(
    private val fixtures: () -> Fixtures,
    private val lookRegistry: () -> LookRegistry,
    private val paletteRegistry: () -> PaletteRegistry,
    private val engine: () -> FxEngine,
    private val store: ProgrammerStore,
    /**
     * Supplied lazily because `Show` builds this before `State` finishes wiring itself, and only
     * effect *spawning* needs it — `resolveTargetForCue` and `createFxInstance` both take
     * it. Values cook with no `State` at all, which is what lets the value half be tested without
     * a database.
     */
    private val state: () -> State?,
    /**
     * Told the keys a layer has just landed a value on — the keys it wins after an [add], an on press, a
     * [patch] or a [move] — once they are in the store and before anything is published, and answering
     * the keys whose value it let go so the layer shows, which this recook then publishes with the rest.
     * How an edit onto a located fixture ends its Locate (`show/LocateCommit.kt`). It must store only.
     */
    private val onLanded: (Set<CueAssignmentResolver.Key>) -> Set<CueAssignmentResolver.Key> = { emptySet() },
    /** How a reference resolves, and what each last resolved to; the show's own, so D3's memory is one. */
    references: (() -> PaletteReferences)? = null,
) {
    private val targetCoverage = TargetCoverage { fixtures() }
    private val pressRules = LayerPressRules(paletteRegistry, targetCoverage)
    private val ownReferences by lazy { PaletteReferences(fixtures, { paletteRegistry().snapshot(it) }) }
    private val referencePress = PaletteReferencePress(
        fixtures = fixtures,
        paletteRegistry = paletteRegistry,
        references = references ?: { ownReferences },
        store = store,
        writer = { engine().programmer },
        rules = pressRules,
    )

    /**
     * Guards the classify-spawn-retract sequence in [syncFx].
     *
     * The live band state itself lives on the engine — each instance carries its
     * [ProgrammerLayerFxKey], and [FxEngine.programmerLayerFx] is the only record of
     * which layer effects exist (sweep item E6) — so there is no map to corrupt here. The lock
     * remains because the sequence is read-then-write: two recooks racing between the snapshot
     * and the spawns would each decide to spawn the same missing effect. Same-key twins are worse
     * than a glitch — [FxEngine.programmerLayerFx] keeps one instance per key, so the losing
     * twin could never be retracted by a recook and would sit on stage until a band sweep.
     *
     * Separate from `ProgrammerStore`'s layer lock, and taken after it everywhere but [detach],
     * which takes the layer lock inside this one so its removal and its effects' unhooking are one
     * step; nothing takes this one inside the layer lock. The cook stays outside both
     * (`loadLookSnapshot` opens a transaction), so two mutations can legitimately reach here
     * concurrently.
     */
    private val fxLock = Any()

    /**
     * The pseudo cue id a programmer cook runs under.
     *
     * [CueComposer] takes one for its log lines and stamps it on the assignments it returns, but
     * the programmer keeps only the values — the assignments never reach `cueAssignments`, so this
     * cannot collide with a real cue. Negative so it is obvious in a log line.
     */
    private val programmerCookCueId = -1

    // ── Mutations ───────────────────────────────────────────────────────────

    /**
     * Append a layer to the top of the stack. A Look's names no targets ([layerTargets]).
     *
     * [adopt] is for a Look the programmer's own effects were just recorded into (`asLayer` on
     * Record → A new Look): each of the layer's effects realising a Look effect row in it, by the
     * row's uuid, takes over that running instance rather than spawning a twin, so its phase is
     * kept. One the layer does not run — a twin of another, which shares its key — is left as it was.
     */
    fun add(
        source: LayerSource,
        targets: List<CueTargetDto> = emptyList(),
        attributeMask: String? = null,
        blendMode: String = "OVERRIDE",
        amount: Double = 1.0,
        speedMasterUuid: UUID? = null,
        rateSpeedMasterUuid: UUID? = null,
        sourceCueLayerId: Int? = null,
        cycleOverride: Double? = null,
        fadeMs: Long = 0,
        adopt: Map<UUID, FxInstance> = emptyMap(),
    ): Pair<ProgrammerLayer, ProgrammerLayerOutcome> {
        val layer = ProgrammerLayer(
            layerId = store.mintLayerId(),
            source = source,
            sortOrder = 0, // renumbered below
            targets = layerTargets(source, targets),
            attributeMask = attributeMask,
            blendMode = blendMode,
            amount = amount,
            speedMasterUuid = speedMasterUuid,
            rateSpeedMasterUuid = rateSpeedMasterUuid,
            sourceCueLayerId = sourceCueLayerId,
            cycleOverride = cycleOverride,
        )
        val (next, _) = store.mutateLayers { current -> renumber(current + layer) to Unit }
        store.pressLayer(layer.layerId)
        return layer to recook(
            next,
            fadeMs,
            arrival = true,
            adopt = adopt.takeIf { it.isNotEmpty() }?.let { Adopt(layer.layerId, it) },
            landing = Landing(layer.layerId),
        )
    }

    /** The instances one arriving layer takes over: see [add]. */
    private data class Adopt(val layerId: Int, val byRowUuid: Map<UUID, FxInstance>)

    /**
     * The busking pad's gesture: put this Look or template on, or take it off again. The rule itself
     * is [LayerPress], pure over the layer list; this is its programmer caller, which installs the
     * list in one store mutation and recooks it once.
     *
     * **A Look is pressed whole** (absolute-looks plan D1, D3, P1): its layer names no targets and
     * no mask, whatever the door passes in [targets] and [attributeMask]; on puts one layer of it on
     * top, off takes every layer of it off. Everything below about targets and coverage is a
     * palette's.
     *
     * "Already on" is matched on `source.uuid`, which is neither of the two obvious things and
     * deliberately so. Not the int `id`, because a Look and a template can share an int PK and would
     * then cancel each other's pads. Not the whole [LayerSource] either, though that is what this did
     * first: it is a `data class`, so its equality includes `name` — and a name is *mutable*. Rename a
     * record while its pad is lit and the pad stopped being able to turn it off. A uuid is unique
     * across both tables and never changes, the same reason [recookIfReferences] matches on it alone.
     *
     * The comparison is of **coverage**, not of target lists ([coverage]), and it is the union of
     * every layer this record already has: "already on" means the record covers *each* pressed
     * target. That makes the press the exact inverse of the pad's own lit ring ([appliedState]) — a
     * full ring turns off, a partial or dark one fills in. Order-insensitivity comes free with it,
     * and so does the group blindness: `{group: wash}` and the `{fixture: …}` list of its members are
     * the same press. A press naming **no** targets has no coverage to compare, so it falls back to a
     * literal [sameTargets] twin — the one gesture where "the source's own bound rows" is the whole
     * of what a layer says.
     *
     * Returns `"applied"`/`"removed"` and how many effects moved. A rows-only Look reports `0` either
     * way, and so does a **value** template; an *effect* template reports one per target, which is
     * why the pads' ring cannot be driven from the effect list alone.
     *
     * [attributeMask] applies to the *arriving* palette layer only. It is deliberately **not** part of
     * the "already on" comparison: a pad that re-pressed with a different mask should still take its
     * layer off rather than stack a second one.
     *
     * **Both arms are per target**, and this is the whole of what a press means: *these targets are
     * now this record's, or they are now nobody's.* On the off arm the pressed targets come off
     * **every** layer of this record. On the on arm the same subtraction runs over the record's own
     * layers before it goes on, which keeps the invariant that **at most one layer of a record covers
     * any given head**.
     *
     * Three things take the pressed heads off *other* records on the on arm, all counted in
     * [ToggleOutcome.released], and none on the off arm — turning a pad off never lights anything:
     *
     * - [releaseSiblings], a **solo bank's** exclusivity: the records on the pressed pad's sibling
     *   pads, of any kind, resolved by `routes/buskPress.kt`. Empty for every other door. A Look
     *   sibling comes off whole, and a Look press takes every sibling off whole (P3).
     * - **The family replacement** (apply-model plan D2, D6), resolved here so every palette door gets
     *   it: a palette press takes its heads off every other palette on the stack of the **same family
     *   and kind** — a value palette off value palettes, an effect palette off effect palettes, so
     *   Amber Wave runs over Red. A Look replaces nothing and is replaced by nothing (D6).
     * - Neither drops a layer that also holds other heads: it is narrowed to them, so Amber on the
     *   front wash and Blue on the back wash are two layers on two rigs.
     *
     * **Widening** (apply-model P3): when the record's newest layer is then the top of the stack with
     * the press's settings, its targets grow rather than a second layer going on, so Red on Hex 1
     * and then on Hex 2 is one layer — and its effects on Hex 1 keep their phase. With anything
     * pressed on top in between it is two, so a widening never changes what a higher layer shows.
     *
     * A Look's layer, and a palette's naming **no** targets, are what no subtraction reaches — see
     * [LayerPress].
     *
     * [fadeMs] is the programmer fade (effects plan D13): above 0 the press's effects grow from
     * nothing over it and a release's shrink to nothing, and every value it moves goes at it too, as
     * [add] and [remove] take it. 0 is the press as it was: each row's own fade on the way on, a snap
     * off, effects at once.
     */
    fun toggle(
        source: LayerSource,
        targets: List<CueTargetDto>,
        attributeMask: String? = null,
        cycleOverride: Double? = null,
        releaseSiblings: Set<UUID> = emptySet(),
        fadeMs: Long = 0,
    ): ToggleOutcome {
        if (source.isPalette) {
            referencePress.valuePalette(source.uuid)?.let { palette ->
                return pressReferences(palette, targets, attributeMask, releaseSiblings, fadeMs.coerceAtLeast(0))
            }
        }
        val isLook = source.kind == LayerSourceKind.LOOK
        val pressTargets = if (isLook) emptyList() else pressRules.pressTargets(source.uuid, targets)
        val fade = fadeMs.coerceAtLeast(0)
        val arriving = ProgrammerLayer(
            layerId = store.mintLayerId(),
            source = source,
            sortOrder = 0, // renumbered below
            targets = pressTargets,
            attributeMask = attributeMask.takeUnless { isLook },
            cycleOverride = cycleOverride,
        )
        // Resolved before the mutation: a palette snapshot can open a transaction, which must never
        // run under the layer lock. A stale answer is harmless — it names records and their rows.
        val replaces = pressRules.familyReplacements(source.isPalette, source.uuid, paletteUuids(store.layers))
        val replacesOn = if (replaces.isEmpty()) null else pressRules.paletteHeads(source.uuid, pressTargets)
        val ops = layerOps(store.layers)
        val layersBefore = store.layers
        val heldBefore = layersBefore.mapTo(HashSet()) { it.layerId }
        val before = layerValues()
        val (next, result) = store.mutateLayers { current ->
            val result = LayerPress.press(current, arriving, ops, targetCoverage, releaseSiblings, replaces, replacesOn)
            renumber(result.layers) to result
        }
        return when (result) {
            is LayerPress.Result.Removed -> ToggleOutcome("removed", recook(next, fade).fxRetracted)
            is LayerPress.Result.Applied -> {
                // A value palette sibling is references: a Look press takes it off whole, an FX
                // palette's press off the heads it was pressed on.
                val onHeads = if (isLook) null else coverage(pressTargets).flatMapTo(HashSet()) { head ->
                    listOf(head.key) + targetCoverage.cells(head).map { it.key }
                }
                val referencesReleased = referencePress.releaseAll(releaseSiblings, onHeads, fade).size
                // The press's layer is this record's top one: the arrival, or the layer it widened —
                // which lands only where its value moved, not on the heads it already held.
                val pressed = next.lastOrNull { it.source.uuid == source.uuid }
                val widened = pressed?.let { p -> layersBefore.firstOrNull { it.layerId == p.layerId } }
                when {
                    pressed == null -> Unit
                    widened == null -> store.pressLayer(pressed.layerId)
                    else -> store.widenLayer(pressed.layerId, dateKeys(pressed.targets) - dateKeys(widened.targets))
                }
                val landing = pressed?.let { Landing(it.layerId, before.takeIf { _ -> it.layerId in heldBefore }) }
                val outcome = recook(next, fade, arrival = true, landing = landing)
                ToggleOutcome("applied", outcome.fxSpawned, result.released + referencesReleased)
            }
        }
    }

    /**
     * A value palette's press (palette-references plan D10, D11): references written or released by
     * [PaletteReferencePress]. The pressed heads also come off the palette's own layer, which a cue kept
     * (D17), on either arm, and on the on arm off its family's kept layers and a solo bank's Look and
     * palette siblings, as [LayerPress] takes them off.
     */
    private fun pressReferences(
        palette: PaletteSnapshot,
        targets: List<CueTargetDto>,
        attributeMask: String?,
        releaseSiblings: Set<UUID>,
        fadeMs: Long,
    ): ToggleOutcome {
        val uuid = palette.paletteUuid
        val mask = parseFamiliesLenient(attributeMask?.split(","))
        val pressTargets = pressRules.pressTargets(uuid, targets)
        // Resolved before the layer lock, as `toggle`'s are: a palette snapshot can open a transaction.
        val family = pressRules.familyReplacements(true, uuid, paletteUuids(store.layers))
        val outcome = referencePress.press(palette, targets, mask, releaseSiblings, fadeMs, alreadyOn = layerCovers(uuid, pressTargets))
        val pressed = (coverage(pressTargets) + outcome.plan.pressedHeads.map { CueTargetDto(TargetRef.Fixture.TYPE, it) }).toSet()
        val others = if (outcome.applied) family + releaseSiblings - uuid else emptySet()
        val ops = layerOps(store.layers)
        val (next, moved) = store.mutateLayers { current ->
            val (withoutOwn, own) = LayerPress.release(current, setOf(uuid), pressed, ops, targetCoverage)
            val (kept, released) = LayerPress.release(withoutOwn, others, pressed, ops, targetCoverage)
            (if (own + released == 0) current else renumber(kept)) to (own + released to released)
        }
        val dropped = moved.second
        if (moved.first > 0) recook(next, fadeMs)
        val plan = outcome.plan
        return ToggleOutcome(
            action = if (outcome.applied) "applied" else "removed",
            fxCount = 0,
            released = outcome.released + dropped,
            omitted = plan.omitted,
            notCovered = plan.notCovered,
        )
    }

    /**
     * Whether a value palette's own layers already cover every head a press of it names — a layer a
     * cue stored before references kept (D17), brought in by Include: it lights the pad, so its press
     * is the off arm, as the ring says.
     */
    private fun layerCovers(uuid: UUID, pressTargets: List<CueTargetDto>): Boolean {
        val layers = store.layers
        return layers.any { it.source.uuid == uuid } &&
            LayerPress.wouldRelease(layers, uuid, pressTargets, layerOps(layers), targetCoverage)
    }

    /**
     * Whether [toggle] of [sourceUuid] on [targets] would take the record *off* — the arm a door asks
     * before its mask test (`pressWouldRelease`), decided by [LayerPress.wouldRelease] over the
     * stack as it stands, so it is the arm [toggle] takes.
     */
    fun wouldRelease(sourceUuid: UUID, targets: List<CueTargetDto>): Boolean {
        referencePress.valuePalette(sourceUuid)?.let { palette ->
            return layerCovers(sourceUuid, pressRules.pressTargets(sourceUuid, targets)) ||
                referencePress.isOn(sourceUuid, referencePress.plan(palette, targets, null))
        }
        val layers = store.layers
        return LayerPress.wouldRelease(layers, sourceUuid, pressRules.pressTargets(sourceUuid, targets), layerOps(layers), targetCoverage)
    }

    /**
     * What a press of value palette [uuid] on [targets] under [attributeMask] lands on, as a reference
     * press plans it (palette-references plan D14), or null for any other record: the omitted and
     * uncovered heads a pad hold's press reports.
     */
    internal fun valuePalettePlan(uuid: UUID, targets: List<CueTargetDto>, attributeMask: String?): PaletteReferencePress.Plan? =
        referencePress.valuePalette(uuid)?.let { referencePress.plan(it, targets, parseFamiliesLenient(attributeMask?.split(","))) }

    private fun paletteUuids(layers: List<ProgrammerLayer>): Set<UUID> =
        layers.filter { it.source.isPalette }.mapTo(HashSet()) { it.source.uuid }

    private fun layerOps(layers: List<ProgrammerLayer>) = LayerOps(
        pressRules.boundHeads(layers.filter { it.source.isPalette && it.targets.isEmpty() }.map { it.source.uuid }),
    )

    /**
     * How [LayerPress] reads a programmer layer. [boundHeads] is each per-fixture palette's row
     * targets by uuid, for its layers that name none, read before the press takes the layer lock.
     */
    private class LayerOps(private val boundHeads: Map<UUID, List<CueTargetDto>?>) : LayerPress.Ops<ProgrammerLayer> {
        override fun boundHeads(layer: ProgrammerLayer) = boundHeads[layer.source.uuid]
        override fun whole(layer: ProgrammerLayer) = layer.source.kind == LayerSourceKind.LOOK
        override fun sourceUuid(layer: ProgrammerLayer) = layer.source.uuid
        override fun targets(layer: ProgrammerLayer) = layer.targets
        override fun withTargets(layer: ProgrammerLayer, targets: List<CueTargetDto>) = layer.copy(targets = targets)

        // A fresh press carries no speed masters, no stomp and full amount; a layer the operator has
        // since retuned is theirs, and widening it would put the new heads under settings they chose
        // for the old ones.
        override fun sameSettings(layer: ProgrammerLayer, arriving: ProgrammerLayer) =
            layer.enabled == arriving.enabled &&
                layer.attributeMask == arriving.attributeMask &&
                layer.blendMode == arriving.blendMode &&
                layer.amount == arriving.amount &&
                layer.stomp == arriving.stomp &&
                layer.speedMasterUuid == arriving.speedMasterUuid &&
                layer.rateSpeedMasterUuid == arriving.rateSpeedMasterUuid &&
                layer.cycleOverride == arriving.cycleOverride
    }

    /**
     * [targets] with every group replaced by its member fixtures — how this class answers "do these
     * two selections mean the same heads?". The rule itself lives in [TargetCoverage], shared with
     * the desk selection so a select button and a pad press expand a group the same way; every
     * coverage question [appliedState] asks is asked of the expansion rather than of the written target.
     */
    private fun coverage(targets: List<CueTargetDto>): List<CueTargetDto> = targetCoverage.expand(targets)

    /** The keys a layer on [targets] is dated by ([ProgrammerStore.LayerDates.at]): each target, head and cell. */
    private fun dateKeys(targets: List<CueTargetDto>): Set<String> = buildSet {
        for (target in targets) add(target.key)
        for (head in coverage(targets)) {
            add(head.key)
            for (cell in targetCoverage.cells(head)) add(cell.key)
        }
    }

    /**
     * Which library records are applied where — the answer a busk pad's ring is asking for,
     * resolved here rather than in the client.
     *
     * One entry per Look or template with a layer on the stack, listing **every target it covers**:
     * each covered fixture, and each group whose members it covers, marked [AppliedExtent.ALL] or
     * [AppliedExtent.SOME] according to how many of that group's heads it holds. A pad then reads
     * its own state straight off this — for one selected target it is a lookup, and for a
     * multi-selection it is "all of them say ALL" / "none of them appear" / anything else is
     * partial. Nothing about groups, layer targets or coverage has to be re-derived over the wire,
     * which is the point: the desk knows the layers, the groups and the fixtures, and two copies of
     * that rule would drift.
     *
     * Both directions of the group rule fall out of expanding once through [coverage]: a layer on
     * `{group: wash}` reports the wash *and* each of its heads, and a layer on one head reports
     * that head and the wash as partial. Cells follow the parent↔cell rule of [TargetCoverage.covers]
     * the same way: a layer on a bar reports the bar and each of its cells as ALL, a layer on some
     * cells reports those cells and the bar as SOME. Layers are folded by source, so two layers of
     * one template on two selections answer as one record applied to both.
     *
     * A palette layer with **empty** targets contributes the heads its per-fixture palette's rows
     * name, as [toggle] reads it. Enabled-ness is ignored on purpose — a disabled layer is still *on
     * the stack*, and a pad's next press still takes it off, so its ring stays lit.
     *
     * **A Look is on or off** (absolute-looks plan P4): coverage is a palette's question. A Look with
     * a layer on the stack answers an entry naming no targets — its presence is the whole answer.
     *
     * Takes the layer list so the `layerState` broadcast can describe the frame it is sending
     * rather than whatever the store holds by the time it renders. [withReferences] false leaves the
     * programmer's value palette references out: how a pad hold's layers ([PadHolds]) are read.
     */
    fun appliedState(layers: List<ProgrammerLayer> = store.layers, withReferences: Boolean = true): List<AppliedSource> {
        // Each source once, in the order its first layer stands; only a palette's heads are folded.
        val sources = LinkedHashMap<UUID, LayerSource>()
        val heads = HashMap<UUID, MutableSet<CueTargetDto>>()
        for (layer in layers) {
            if (layer.source.kind == LayerSourceKind.LOOK) {
                sources.putIfAbsent(layer.source.uuid, layer.source)
                continue
            }
            val named = layer.targets.ifEmpty { pressRules.perFixtureRowTargets(layer.source.uuid).orEmpty() }
            if (named.isEmpty()) continue
            sources.putIfAbsent(layer.source.uuid, layer.source)
            heads.getOrPut(layer.source.uuid) { LinkedHashSet() } += coverage(named)
        }
        if (withReferences) for ((palette, covered) in referencePress.coveredHeads()) {
            sources.putIfAbsent(palette.paletteUuid, LayerSource.palette(palette.paletteId, palette.paletteUuid, palette.name))
            heads.getOrPut(palette.paletteUuid) { LinkedHashSet() } += covered
        }
        if (sources.isEmpty()) return emptyList()

        // Group membership in the same terms `coverage` produces, so the two can be compared
        // directly. Empty groups are dropped: "every one of no heads" is a claim nothing means.
        val groups = fixtures().groups.map { group ->
            group.name to group.fixtures.filterIsInstance<Fixture>().map { CueTargetDto("fixture", it.key) }
        }.filter { (_, members) -> members.isNotEmpty() }

        return sources.values.map { source ->
            val covered = heads[source.uuid] ?: return@map AppliedSource(source, emptyList())
            val groupTargets = groups.mapNotNull { (name, members) ->
                val hits = members.count { it in covered }
                // A member held only through some of its cells is partly covered: the group reads
                // SOME, as the parent itself does below, never ALL — cells do not add up to the bar.
                val partial = members.count { it !in covered && targetCoverage.cells(it).any { c -> c in covered } }
                when {
                    hits == members.size -> AppliedTarget(CueTargetDto("group", name), AppliedExtent.ALL)
                    hits + partial == 0 -> null
                    else -> AppliedTarget(CueTargetDto("group", name), AppliedExtent.SOME)
                }
            }
            // Cells, by the parent↔cell rule ([TargetCoverage.covers]): every cell of a covered
            // parent reads ALL, so a cell selection under a whole-bar layer lights the pad; a
            // parent not itself covered reads SOME while any of its cells is, and never ALL —
            // however many cells are held, they do not add up to the bar.
            val cellTargets = ArrayList<AppliedTarget>()
            val partialParents = LinkedHashSet<CueTargetDto>()
            for (head in covered) {
                val cells = targetCoverage.cells(head)
                if (cells.isNotEmpty()) {
                    for (cell in cells) if (cell !in covered) cellTargets += AppliedTarget(cell, AppliedExtent.ALL)
                    continue
                }
                // Not a parent: a cell (or a plain fixture). Its parent, if any, is partial.
                val parent = targetCoverage.parentOf(head) ?: continue
                if (parent !in covered) partialParents += parent
            }
            val parentTargets = partialParents.map { AppliedTarget(it, AppliedExtent.SOME) }
            AppliedSource(
                source,
                covered.map { AppliedTarget(it, AppliedExtent.ALL) } + cellTargets + parentTargets + groupTargets,
            )
        }
    }

    /**
     * The stack's change signal, forwarded from [ProgrammerStore.layersFlow].
     *
     * A pass-through because the store is the only place a layer list changes and so the only place
     * that can emit — but a caller wanting "the applied state, and a nudge when it moves" is asking
     * this object for both, and should not have to reach around it for one of them. The surface
     * feedback publisher, whose record LEDs are exactly that pair, is why this exists.
     */
    val layersFlow get() = store.layersFlow

    /** What else moves the rings: a value palette's references ([ProgrammerStore.referencesRevision]). */
    val referencesRevision get() = store.referencesRevision

    /** Remove a layer by id. A no-op when it is already gone. */
    fun remove(layerId: Int, fadeMs: Long = 0): ProgrammerLayerOutcome {
        val (next, _) = store.mutateLayers { current ->
            renumber(current.filterNot { it.layerId == layerId }) to Unit
        }
        return recook(next, fadeMs)
    }

    /**
     * Take every layer of [sourceUuids] off the stack, in one mutation, without pressing anything.
     *
     * The busk press route's sibling sweep for a **cue** press in a solo bank: a cue has no targets,
     * so its layer siblings come off wholesale rather than being narrowed the way [toggle]'s
     * `releaseSiblings` narrows them under a layer press. It is the only way to release without a
     * press. The template delete route reaches the same end with one [remove] per layer, which is
     * one recook and one `layerState` frame each — fine for a delete, wrong for a pad press over a
     * bank of lit pads, which is why this does it as one `mutateLayers` and one recook.
     *
     * A value palette among them is references, not a layer: every reference to it is released too,
     * each counted once.
     *
     * Returns how many layers and value palettes came off. Nothing is recooked — and no `layerState` frame is emitted —
     * when nothing did: the transform hands `current` back by identity, which is what the store's
     * emit guard reads, rather than a renumbered copy of an unchanged list.
     */
    fun release(sourceUuids: Set<UUID>): Int {
        if (sourceUuids.isEmpty()) return 0
        val (next, dropped) = store.mutateLayers { current ->
            val kept = current.filterNot { it.source.uuid in sourceUuids }
            if (kept.size == current.size) current to 0 else renumber(kept) to (current.size - kept.size)
        }
        if (dropped > 0) recook(next)
        return dropped + referencePress.releaseAll(sourceUuids).size
    }

    /**
     * *Detach* (apply-model plan §3.5): turn layer [layerId] into Local without the stage moving.
     *
     * The stack is cooked with the layer and without it, and every key the two disagree on — the
     * keys it wins, and those a higher layer blends over it — is written as a touched `WEB` value at
     * the with-layer value, under the group its row names (else the group the layer names it through).
     * A key some other local owner shows (a Locate, a flash) takes it beneath
     * that owner, for when it lets go; a key the operator's own `WEB` value already holds, or a raw
     * channel slot overrides, is left as it is. A Look's scenery passes to the programmer's own
     * scenery ([ProgrammerScenery.holdUnder]) where no higher Look layer holds it. Its effects lose
     * their layer and keep running, phase kept, as Local effects at the bottom of the Local FX (a
     * spent N-shot is removed), and the layer comes off; the recook moves nothing the `WEB` slots now hold.
     *
     * Two things still move: a stomping layer's suppression of the effects under it ends with it, and
     * a detached effect now applies above every layer's (FX editor plan D5), so one a higher layer's
     * effect beat on a key now wins there. Returns null when no such layer is on the stack.
     */
    fun detach(layerId: Int): DetachOutcome? {
        val layers = store.layers
        val layer = layers.firstOrNull { it.layerId == layerId } ?: return null
        val rest = layers.filterNot { it.layerId == layerId }
        val without = cookStack(rest, withFx = false).values.rows
            .associate { (it.targetKey to it.attribute) to it.value }
        val fixtures = fixtures()
        val hints = groupHintsForTargets(fixtures, layer.targets.mapNotNull { TargetRef.ofOrNull(it.type, it.key) })
        val onTop = ArrayList<ProgrammerWriter.AttributeWrite>()
        val beneath = ArrayList<ProgrammerWriter.AttributeWrite>()
        for (row in cookStack(layers, withFx = false).values.rows) {
            if (without[row.targetKey to row.attribute] == row.value) continue
            val slots = store.slotsFor(row.targetKey, row.attribute)
            if (slots.any { it.owner == ProgrammerOwner.WEB }) continue
            val head = runCatching { fixtures.untypedGroupableFixture(row.targetKey) }.getOrNull() ?: continue
            if (AttributeChannelWriter.channelsFor(head, row.attribute).any { store.getChannelSlot(it.universe.universe, it.channel) != null }) continue
            val parentKey = targetCoverage.parentOf(CueTargetDto(TargetRef.Fixture.TYPE, row.targetKey))?.key
            val write = ProgrammerWriter.AttributeWrite(
                head, row.attribute, row.value, sourceGroup = row.sourceGroup() ?: hints[row.targetKey] ?: parentKey?.let { hints[it] },
                // The layer's date, not the write's, so its effects stay over the values it had.
                dateSeq = row.layerWinner?.let { store.layerDates(it.layerId).at(row.targetKey).press },
            )
            if (slots.firstOrNull()?.owner == ProgrammerOwner.LAYERS) onTop += write else beneath += write
        }
        // Stored, not published: each key already shows the value written.
        val eng = engine()
        eng.programmer.storeUnpublished(ProgrammerOwner.WEB, onTop, beneathTop = false)
        eng.programmer.storeUnpublished(ProgrammerOwner.WEB, beneath, beneathTop = true)
        if (layer.source.kind == LayerSourceKind.LOOK) handLookSceneryOver(layer, rest)
        // One block, so no recook from another press can see the layer gone while its effects are
        // still keyed to it, and retract them. `mutateLayers` takes the layer lock inside this one;
        // nothing takes them the other way round.
        val (next, effects) = synchronized(fxLock) {
            val (next, _) = store.mutateLayers { current ->
                val kept = current.filterNot { it.layerId == layerId }
                if (kept.size == current.size) current to Unit else renumber(kept) to Unit
            }
            next to eng.detachProgrammerLayerFx(layerId)
        }
        recook(next)
        return DetachOutcome(onTop.size + beneath.size, effects)
    }

    /**
     * The scenery a detached Look layer shows, into the programmer's own: each state of its Look's
     * that no higher live Look layer also sets. Nothing when the layer showed none (disabled, at
     * zero) or another live layer of the same Look keeps showing it.
     */
    private fun handLookSceneryOver(layer: ProgrammerLayer, rest: List<ProgrammerLayer>) {
        val st = state() ?: return
        fun live(l: ProgrammerLayer) = l.source.kind == LayerSourceKind.LOOK && l.enabled && l.amount > 0.0
        if (!live(layer) || rest.any { live(it) && it.source.uuid == layer.source.uuid }) return
        val higher = rest.filter { live(it) && it.sortOrder > layer.sortOrder }.map { it.source.id }
        val scenery = lookSceneryOf(st.database, higher + layer.source.id)
        val own = scenery[layer.source.id].orEmpty()
        if (own.isEmpty()) return
        val above = higher.mapNotNull { scenery[it] }
        val rows = own.mapValues { (uuid, state) ->
            ElementStates(
                visible = state.visible.takeIf { above.none { it[uuid]?.visible != null } },
                open = state.open.takeIf { above.none { it[uuid]?.open != null } },
                trimM = state.trimM.takeIf { above.none { it[uuid]?.trimM != null } },
            )
        }
        val projectId = runCatching { st.projectManager.currentProject.id.value }.getOrNull() ?: return
        st.programmerScenery.holdUnder(projectId, rows)
    }

    /**
     * *Apply as values* for a Look (apply-model plan §3.5): the end of a press followed by [detach],
     * with no layer ever on the stack. The Look is cooked on top of the stack as the layer a press
     * would add; the keys it wins are written as `WEB` values (at [fadeMs] when given, else each
     * row's own fade, as a press's arrival is) under the group each row names, its effects start as
     * Local effects on top of their lanes (FX editor plan §3.5), and its scenery passes to the
     * programmer's own. A Look's [targets] are none (D1).
     */
    fun applyAsValues(
        source: LayerSource,
        targets: List<CueTargetDto>,
        attributeMask: String? = null,
        cycleOverride: Double? = null,
        fadeMs: Long? = null,
    ): ApplyValuesOutcome {
        val layer = ProgrammerLayer(
            layerId = store.mintLayerId(),
            source = source,
            sortOrder = Int.MAX_VALUE,
            targets = layerTargets(source, targets),
            attributeMask = attributeMask,
            cycleOverride = cycleOverride,
        )
        val cooked = cookStack(store.layers + layer, withFx = true)
        val fixtures = fixtures()
        val hints = groupHintsForTargets(fixtures, targets.mapNotNull { TargetRef.ofOrNull(it.type, it.key) })
        val byFade = LinkedHashMap<Long, MutableList<ProgrammerWriter.AttributeWrite>>()
        for (row in cooked.values.rows) {
            if (row.layerWinner?.layerId != layer.layerId) continue
            val head = runCatching { fixtures.untypedGroupableFixture(row.targetKey) }.getOrNull() ?: continue
            val parentKey = targetCoverage.parentOf(CueTargetDto(TargetRef.Fixture.TYPE, row.targetKey))?.key
            byFade.getOrPut(fadeMs ?: row.fadeDurationMs ?: 0) { ArrayList() } += ProgrammerWriter.AttributeWrite(
                head, row.attribute, row.value, sourceGroup = row.sourceGroup() ?: hints[row.targetKey] ?: parentKey?.let { hints[it] },
            )
        }
        val eng = engine()
        for ((fade, writes) in byFade) eng.programmer.writeAttributes(ProgrammerOwner.WEB, writes, fadeMs = fade)
        val instances = cooked.effects.mapNotNull { (cookLayer, effect, target) ->
            if (cookLayer.layerId != layer.layerId) return@mapNotNull null
            spawn(cookLayer, effect, target, cycleOverride)?.also {
                it.priority = FxEngine.PROGRAMMER_FX_PRIORITY_BASE
            }
        }
        val fxIds = eng.addFxBatch(instances)
        if (source.kind == LayerSourceKind.LOOK) {
            state()?.let { st ->
                val rows = lookSceneryOf(st.database, listOf(source.id))[source.id].orEmpty()
                val projectId = runCatching { st.projectManager.currentProject.id.value }.getOrNull()
                if (rows.isNotEmpty() && projectId != null) st.programmerScenery.holdUnder(projectId, rows)
            }
        }
        return ApplyValuesOutcome(byFade.values.sumOf { it.size }, fxIds)
    }

    /** Move a layer to [toIndex], renumbering the whole list. */
    fun move(layerId: Int, toIndex: Int): ProgrammerLayerOutcome {
        val (next, _) = store.mutateLayers { current ->
            val from = current.indexOfFirst { it.layerId == layerId }
            if (from < 0) return@mutateLayers current to Unit
            val moving = current[from]
            val rest = current.toMutableList().apply { removeAt(from) }
            rest.add(toIndex.coerceIn(0, rest.size), moving)
            renumber(rest) to Unit
        }
        return recook(next, landing = Landing(layerId, layerValues()))
    }

    /**
     * Change one layer's presentation fields. Null means "leave alone". A Look's layer keeps naming
     * no targets ([layerTargets]); its mask is the operator's to set here (D3).
     */
    fun patch(
        layerId: Int,
        enabled: Boolean? = null,
        amount: Double? = null,
        attributeMask: String? = null,
        blendMode: String? = null,
        targets: List<CueTargetDto>? = null,
        stomp: Boolean? = null,
        fadeMs: Long = 0,
    ): ProgrammerLayerOutcome {
        val before = layerValues()
        val (next, _) = store.mutateLayers { current ->
            current.map {
                if (it.layerId != layerId) it
                else it.copy(
                    enabled = enabled ?: it.enabled,
                    amount = amount?.coerceIn(0.0, 1.0) ?: it.amount,
                    attributeMask = attributeMask ?: it.attributeMask,
                    blendMode = blendMode ?: it.blendMode,
                    targets = layerTargets(it.source, targets ?: it.targets),
                    stomp = stomp ?: it.stomp,
                )
            } to Unit
        }
        return recook(next, fadeMs, landing = Landing(layerId, before))
    }

    /**
     * Replace the stack with a cue's layers — Include.
     *
     * Each becomes a programmer layer carrying `sourceCueLayerId`, which is how Update's structural
     * diff later tells an edited layer from a newly added one.
     *
     * **Timed layers are dropped, not held.** A programmer layer is always immediate — there is no
     * trigger manager for the programmer — so a delayed layer has nothing to fire it here. Include
     * reports how many it skipped rather than silently flattening them to immediate, which would
     * put a chase's whole stack on stage at once; Update then leaves the cue's timed layers
     * untouched, so nothing is lost by not holding them.
     *
     * Returns the number of timed layers skipped, for the response.
     */
    internal fun installFromCue(
        layers: List<CookLayer>,
        fadeMs: Long = 0,
    ): Pair<Int, ProgrammerLayerOutcome> {
        val immediate = layers.filterNot { it.isTimed }
        val skipped = layers.size - immediate.size
        val (next, _) = store.mutateLayers { current ->
            val installed = immediate.sortedBy { it.sortOrder }.map { layer ->
                ProgrammerLayer(
                    layerId = store.mintLayerId(),
                    source = layer.source,
                    sortOrder = 0, // renumbered below
                    enabled = layer.enabled,
                    targets = layerTargets(layer.source, layer.targets),
                    attributeMask = layer.attributeMask,
                    // The one point a *stored* blend becomes programmer state, and so the one
                    // place the lenient policy belongs on this path: a row written by another
                    // build may name a blend this one does not know, and Record writes these
                    // layers straight back out again. Canonicalising here means the stack, the
                    // UI and every subsequent write agree on the blend the desk is actually
                    // playing — and that `writeCueChildren`'s strict check, which Record CREATE
                    // does not catch, can never see an unrecognised value from this direction.
                    blendMode = FxSpecCoercion.Lenient.blendMode(layer.blendMode) {
                        "included cue layer ${layer.layerId} on '${layer.source.name}'"
                    }.name,
                    amount = layer.amount,
                    stomp = layer.stomp,
                    speedMasterUuid = layer.speedMasterUuid,
                    rateSpeedMasterUuid = layer.rateSpeedMasterUuid,
                    sourceCueLayerId = layer.layerId,
                )
            }
            renumber(installed) to Unit
        }
        return skipped to recook(next, fadeMs, arrival = true)
    }

    /**
     * Drop the whole stack without publishing.
     *
     * Called from `clearProgrammerCompletely` in the same position `resetPresetProgrammerBookkeeping`
     * held, and for the same reason: the sweep that follows releases every slot, so running this
     * class's own release path afterwards would double-release, while leaving the bookkeeping would
     * desync the stack from the slots. The band-effect sweep in that sequence takes the layers'
     * effects with it, which is why nothing is retracted here.
     */
    fun reset() {
        store.mutateLayers { emptyList<ProgrammerLayer>() to Unit }
        // No effect bookkeeping to drop: the band lives on the engine's instances, and the
        // band-effect sweep in `clearProgrammerCompletely` is what takes those.
        //
        // The suppression is cleared explicitly rather than left to the next recook, because this
        // is the one mutation that deliberately doesn't recook. It would be inert either way —
        // `mintLayerId` is monotonic for the life of the process, so no future layer can inherit
        // a stale entry — but relying on that makes a local invariant depend on a distant one.
        engine().cueLayer.setProgrammerStompSuppression(emptyMap())
    }

    /**
     * Cook the whole stack onto this show's engine, effects and all — for a stack that arrived
     * already built: a same-project reload hands the outgoing show's [ProgrammerStore] to its
     * successor, whose engine runs none of the layers' effects yet. Every layer's effects spawn
     * afresh (their phase restarts); the values republish with the rest of the programmer through
     * `ProgrammerWriter.republishAll`, which the caller runs after this.
     *
     * Also a programmer undo's (undo plan §3.6), with the restore's [fadeMs]: the store already holds
     * the step's layers, so this spawns the effects of a layer that came back, retracts those of one
     * that went, and moves what a Look edited since then changed.
     */
    fun reinstate(fadeMs: Long = 0): ProgrammerLayerOutcome = recook(store.layers, fadeMs)

    /**
     * Re-cook if any layer names [lookUuid] — the programmer's half of a Look edit.
     *
     * Returns the keys whose value moved, for `republishForLookEdit` to fold into its single
     * publish. It deliberately does **not** publish here: that function composes the programmer
     * over the cue layer, so publishing before it has rebuilt the cues would transmit a
     * half-updated cascade and correct it a frame later.
     *
     * **Values only — the Look's *effects* are not re-spawned.** That matches what a Look edit does
     * to a live cue (`republishCueIfLive` says the same in as many words), and for the same reason:
     * re-spawning would restart the phase of every effect the edit did not touch, so an operator
     * nudging a colour would visibly re-trigger a chase. The consequence to know is that adding or
     * removing an *effect* on a Look does not reach layers already applied — value edits tour, effect
     * edits need the layer re-added.
     */
    fun recookIfReferences(sourceUuid: UUID): Set<CueAssignmentResolver.Key> {
        val layers = store.layers
        // Matched on the uuid alone rather than on (kind, uuid): uuids are random and unique across
        // both tables, so a caller republishing after an edit does not have to say which kind of
        // thing it edited. The template path uses this unchanged.
        if (layers.none { it.source.uuid == sourceUuid }) return emptySet()
        // Keys only. The per-key fades are deliberately dropped: `republishForLookEdit` folds these
        // into one publish across the programmer *and* every live cue, and a Look edit touring to
        // an already-applied layer is not the layer arriving — re-timing it would make every nudge
        // of a colour crossfade on stage.
        return materialise(cookStack(layers, withFx = false).values).moved
    }

    /**
     * Put a template layer's **current** effect back on the instance it spawned — the busk Effects
     * tab's *Reset to template* (fixture-fx-sheets plan W5, D20). The instance is edited in place
     * through [FxEngine.updateFx], so its id and its phase are kept: a running chase snaps back
     * to the template's settings without restarting.
     *
     * Everything the layer would spawn the effect with is restored — the effect and its
     * parameters, division, blend, phase offset, distribution, element mode and filter, step
     * timing, timing source and both masters — with the layer's own overrides (its speed masters,
     * its beat-division override) applied exactly as [build] applies them.
     *
     * **The spawn key moves to the template's current effect.** [syncFx] matches an instance
     * by the [StoredFx] it was spawned from, so an instance spawned before a template edit
     * carries the old entry and the next recook would retract it and spawn afresh. Reset is the
     * moment the instance becomes the template's current effect, so it takes that entry as its key
     * and the next recook keeps it. Done under [fxLock], so no recook can classify the instance
     * between the update and the re-key.
     *
     * Refused with [ResetToPaletteOutcome.NOT_FROM_PALETTE] for an instance no programmer
     * template layer spawned — a Look layer's, a manual one, a cue's (whose template layer is
     * re-spawned by the next GO, not edited in place), Include's.
     */
    fun resetFxToPalette(fxId: Long): ResetToPaletteOutcome = synchronized(fxLock) {
        val eng = engine()
        val instance = eng.getFx(fxId) ?: return ResetToPaletteOutcome.NotFound
        val key = instance.programmerLayerFxKey
        val source = instance.source
        val layer = key?.let { k -> store.layers.firstOrNull { it.layerId == k.layerId } }
        if (key == null || source == null || !source.isPalette || layer == null) {
            return ResetToPaletteOutcome.Refused(
                ResetToPaletteOutcome.NOT_FROM_PALETTE,
                "FX $fxId was not started by a palette layer in the programmer",
            )
        }
        val entry = paletteRegistry().snapshot(source.uuid)?.effect
            ?: return ResetToPaletteOutcome.Refused(
                ResetToPaletteOutcome.PALETTE_GONE,
                "Palette '${source.name}' no longer holds an FX to reset to",
            )
        val st = state() ?: return ResetToPaletteOutcome.NotFound
        val spec = entry.toFxSpec().withCycleOverride(layer.cycleOverride)
        // Built the way [build] builds a fresh spawn, on the instance's own target, and read for its
        // settings only — this instance is never added to the engine.
        val fresh = try {
            FxSpawner.createFxInstance(
                spec, instance.target, state = st,
                overrideSpeedMasterUuid = layer.speedMasterUuid,
                overrideRateSpeedMasterUuid = layer.rateSpeedMasterUuid,
            )
        } catch (e: Exception) {
            return ResetToPaletteOutcome.Refused(
                ResetToPaletteOutcome.PALETTE_GONE,
                "Palette '${source.name}''s FX could not be created: ${e.message}",
            )
        }
        val updated = eng.updateFx(
            fxId = fxId,
            newFx = fresh.effect,
            newTiming = fresh.timing,
            newBlendMode = fresh.blendMode,
            newPhaseOffset = fresh.phaseOffset,
            newOrder = fresh.order,
            newElementMode = fresh.elementMode,
            newElementFilter = fresh.elementFilter,
            newTimingMode = fresh.dynamics.timing,
            newRegistrationId = fresh.registrationId,
            newTimingSource = fresh.registrationTimingSource,
            replaceMasters = FxEngine.MasterAssignment(fresh.speedMasterUuid, fresh.rateSpeedMasterUuid),
            newClock = when {
                fresh.ownBpm != null -> FxClockMove.OntoOwnTempo(fresh.ownBpm!!)
                fresh.onNatural -> FxClockMove.OntoNatural
                else -> FxClockMove.OntoMaster
            },
            // Size, direction and runs are the palette's too (effects plan D2, D5, D9).
            newAmount = fresh.dynamics.amount,
            newDirection = fresh.dynamics.direction,
            newRuns = fresh.dynamics.runs,
            clearRuns = fresh.dynamics.runs == null,
            // And the spread's shape (D4).
            newSpread = fresh.dynamics.spread,
            newWings = fresh.dynamics.wings,
            newSegments = fresh.dynamics.segments,
            newParts = fresh.dynamics.parts,
            newSpreadUnit = fresh.dynamics.spreadUnit,
            newStart = fresh.dynamics.start,
        ) ?: return ResetToPaletteOutcome.NotFound
        updated.programmerLayerFxKey = ProgrammerLayerFxKey.of(key.layerId, entry, key.target)
        ResetToPaletteOutcome.Reset(updated)
    }

    // ── The cook ────────────────────────────────────────────────────────────

    /**
     * @param arrival whether this mutation puts a source *on stage* — [add] (so [toggle]'s applied
     *   arm) and [installFromCue]. Only an arrival lets the cooked rows' own `fadeDurationMs` ramp
     *   the publish; [patch], [move] and [remove] must not, and the reason is the same one
     *   `FxEngine.republishCueAssignments` gates on: `amount` is folded into the cooked value, so
     *   an operator dragging a layer's Amount slider over a Look with a 2 s dimmer row would
     *   restart that ramp on every drag event and the rig would never track the slider.
     */
    private fun recook(
        layers: List<ProgrammerLayer>,
        fadeMs: Long = 0,
        arrival: Boolean = false,
        adopt: Adopt? = null,
        landing: Landing? = null,
    ): ProgrammerLayerOutcome {
        // A layer no press dated (Include's, an undo's) is dated now, bottom first, so a higher one is later.
        for (layer in layers) store.layerDates(layer.layerId)
        // One cook for the whole recook (sweep item C8): the rows and the effect triples come out
        // of a single pass over the stack, so the layers resolve once and both halves see the same
        // Look snapshots.
        val cooked = cookStack(layers, withFx = true)
        val (moved, movedFades) = materialise(cooked.values)
        val released = landing?.let { landed(it, cooked.values) }.orEmpty()
        val publish = if (released.isEmpty()) moved else moved + released
        val rowFades = if (released.isEmpty()) movedFades else movedFades + rowFadesFor(cooked.values, released)
        val fx = syncFx(layers, cooked, fadeMs, moved, adopt)
        if (publish.isNotEmpty()) {
            val eng = engine()
            if (!arrival || rowFades.isEmpty() || fadeMs > 0) {
                // A caller-supplied `fadeMs` covers every key and wins outright: an explicit fade on
                // Include is the operator's instruction, and it overrides the source's stored
                // default exactly as `POST /palettes/{id}/apply` does with `request.fadeMs`.
                eng.programmer.republishKeys(publish, fadeMs)
            } else {
                eng.programmer.republishKeys(publish, rowFades)
            }
        } else {
            // The value or layer beneath an operator's own can move with nothing to publish.
            engine().provenance.emitUpdate()
        }
        return ProgrammerLayerOutcome(moved.size, fx.spawned, fx.retracted, fx.repriorised)
    }

    /**
     * The layer a recook reports to [onLanded]: the keys [layerId] wins, less those whose value is the
     * one [before] held there — null for an arrival, where every key it wins is new.
     */
    private data class Landing(
        val layerId: Int,
        val before: Map<CueAssignmentResolver.Key, CueAssignmentResolver.AttributeValue>? = null,
    )

    private fun landed(landing: Landing, cooked: CookResult): Set<CueAssignmentResolver.Key> {
        val keys = cooked.rows.mapNotNullTo(HashSet()) { row ->
            if (row.layerWinner?.layerId != landing.layerId) return@mapNotNullTo null
            val key = CueAssignmentResolver.Key.fixture(row.targetKey, row.attribute)
            key.takeUnless { landing.before?.get(key) == row.value }
        }
        return if (keys.isEmpty()) keys else onLanded(keys)
    }

    /** The stack's cooked value on every key it holds, for a [Landing] to compare against. */
    private fun layerValues(): Map<CueAssignmentResolver.Key, CueAssignmentResolver.AttributeValue> = buildMap {
        for (entry in store.entries()) {
            val slot = entry.slots.firstOrNull { it.owner == ProgrammerOwner.LAYERS } ?: continue
            put(CueAssignmentResolver.Key.fixture(entry.fixtureKey, entry.attribute), slot.value.resolved)
        }
    }

    /** The fade each of [keys]' winning rows asks for, where it asks for one. */
    private fun rowFadesFor(cooked: CookResult, keys: Set<CueAssignmentResolver.Key>): Map<CueAssignmentResolver.Key, Long> =
        cooked.rows.mapNotNull { row ->
            val fade = row.fadeDurationMs?.takeIf { it > 0 } ?: return@mapNotNull null
            CueAssignmentResolver.Key.fixture(row.targetKey, row.attribute).takeIf { it in keys }?.let { it to fade }
        }.toMap()

    /**
     * What one [materialise] moved: the keys to publish, and the per-key fade the winning row asked
     * for. Keys asking for no fade are absent from [rowFades] — see
     * [LayerResolver.CueLayerSnapshot.fadeDurations] for the same convention on the cue side.
     */
    private data class Materialised(
        val moved: Set<CueAssignmentResolver.Key>,
        val rowFades: Map<CueAssignmentResolver.Key, Long>,
    )

    /**
     * Cook the stack.
     *
     * [withFx] asks for the effect triples alongside the rows, out of the same pass over the
     * layers — which is what [recook] wants. [recookIfReferences] passes false: it republishes
     * values and deliberately leaves the running effects alone, so collecting them would be work
     * thrown away.
     *
     * Called **outside** [fxLock], always. `loadLookSnapshot` opens a transaction, and the
     * class doc's rule that the cook stays outside every lock is why — the effect half used to be
     * cooked from inside that lock, which is the violation this consolidation removes.
     */
    private fun cookStack(
        layers: List<ProgrammerLayer>,
        withFx: Boolean,
        resolveLook: (UUID) -> LookSnapshot? = lookRegistry()::snapshot,
    ): CueComposer.FullCook =
        CueComposer.cookAll(
            fixtures = fixtures(),
            cueId = programmerCookCueId,
            priority = 0,
            layers = layers.map { it.toCookLayer() },
            // The programmer's *local* layer is the store's other owners — WEB, SURFACE, LOCATE and
            // the rest — which already sit above these slots. Passing them here as well would cook
            // them into the layer contribution and lose that distinction: Record could no longer
            // tell the operator's own edits from the stack's output.
            localRows = emptyList(),
            resolveLook = resolveLook,
            resolvePalette = paletteRegistry()::snapshot,
            withFx = withFx,
        )

    /** What [layers] cook to with their Looks read through [resolveLook]; nothing is installed. */
    internal fun previewCook(layers: List<ProgrammerLayer>, resolveLook: (UUID) -> LookSnapshot?): CookResult =
        cookStack(layers, withFx = false, resolveLook).values

    /**
     * Swap a cook's values into the store. No publish.
     *
     * Also republishes the stack's within-cue stomp suppression, which has to happen here rather
     * than in [syncFx] beside the instances it affects: only the cook knows which properties
     * each layer asserted, and `syncFx` deliberately does not rebuild on a mask, amount or
     * order change — all three of which move the suppression set.
     */
    private fun materialise(cooked: CookResult): Materialised {
        engine().cueLayer.setProgrammerStompSuppression(cooked.stompSuppression)
        val moved = store.putLayerSlots(
            cooked.rows.map { row ->
                ProgrammerStore.LayerSlotWrite(
                    fixtureKey = row.targetKey,
                    attribute = row.attribute,
                    value = row.value,
                    // Absent only when a local row won, which cannot happen here — nothing is
                    // passed as a local row. Index 0 is a safe floor either way.
                    layerIndex = row.layerWinner?.index ?: 0,
                    pressSeq = row.layerWinner?.let { store.layerDates(it.layerId).at(row.targetKey).press } ?: 0L,
                )
            }
        )
        // Only the keys that actually moved need a fade: a slot the cook left where it was is not
        // republished, so timing it would be timing nothing.
        val rowFades = if (moved.isEmpty()) emptyMap() else rowFadesFor(cooked, moved)
        return Materialised(moved, rowFades)
    }

    private data class FxSync(val spawned: Int, val retracted: Int, val repriorised: Int)

    /**
     * Bring the live programmer-band effects into line with the stack.
     *
     * Classifies rather than rebuilds: **only a layer that is newly present, or newly gone, moves
     * an instance.** An amount, mask, target or *order* change re-ranks what is already running.
     * Respawning on a reorder would restart every effect's phase, which is exactly the glitch the
     * layer-index priority scheme exists to avoid.
     *
     * At [fadeMs] above 0 an arriving instance grows from nothing and a retracted one shrinks to
     * nothing, removed at 0 (effects plan D13) — except one over a key whose value this recook moves
     * ([moved]), which lands or goes at once so that value can ramp ([FxEngine.releaseFx]). At
     * 0 both snap.
     */
    private fun syncFx(
        layers: List<ProgrammerLayer>,
        cooked: CueComposer.FullCook,
        fadeMs: Long,
        moved: Set<CueAssignmentResolver.Key>,
        adopt: Adopt? = null,
    ): FxSync = synchronized(fxLock) {
        val eng = engine()
        // The engine's record *is* the band: anything removed by another surface (the FX sheet's
        // own remove, a band sweep) is simply absent here, with no bookkeeping to reconcile.
        val live = eng.programmerLayerFx()

        val desired = cooked.effects

        // Ranks come from the same cook as the rows, so an effect's band offset and its layer's
        // cooked `CookWinner.index` are one number rather than two computed apart.
        val rankOf = cooked.ranks

        val byLayerId = layers.associateBy { it.layerId }
        val wanted = HashSet<ProgrammerLayerFxKey>(desired.size)
        val repriorities = HashMap<Long, Int>()
        // Built here, added in one `addFxBatch` below: a per-instance add rebuilt the engine's
        // sorted snapshots and re-broadcast the whole active-effect list once per effect, which
        // is O(N²) over a stack of any size (sweep item C7). Build order is add order, so the
        // layer-rank priorities still decide composition exactly as before.
        val spawning = mutableListOf<FxInstance>()
        val adopting = mutableListOf<FxEngine.LayerFxAdoption>()
        // A layer standing for a cue layer that is live takes that cue's instance over rather than
        // running a twin over it (hall-notes D15): Include of a live cue, and a reload's reinstate.
        val cueLayerFx = if (layers.any { it.sourceCueLayerId != null }) {
            eng.getActiveFx().filter { it.cueId != null && it.cueLayerId != null && !it.leaving }
        } else {
            emptyList()
        }
        val fromCues = LinkedHashMap<Int, MutableList<FxEngine.LayerFxAdoption>>()

        for ((layer, effect, target) in desired) {
            val key = ProgrammerLayerFxKey.of(layer.layerId, effect, target)
            // A Look holding the same effect twice on one target would collide here; the second is
            // dropped rather than spawning a second instance under the same identity — the retract
            // pass matches on the key, so only one of the twins could ever be seen.
            if (!wanted.add(key)) continue
            val priority = priorityFor(rankOf[layer.layerId] ?: 0)
            // A layer's FX are dated one after its press (D4); one brought to front since keeps its later date.
            val dated = store.layerDates(layer.layerId).at(target.key).fx
            val existing = live[key]
            if (existing != null) {
                repriorities[existing.id] = priority
                if (existing.latestSeq < dated) existing.latestSeq = dated
                continue
            }
            val adoptee = adopt?.takeIf { it.layerId == layer.layerId }?.let { a -> effect.uuid?.let { a.byRowUuid[it] } }
                ?.takeIf { eng.getFx(it.id) === it && !it.leaving }
            if (adoptee != null && adopting.none { it.instance === adoptee }) {
                if (adoptee.latestSeq < dated) adoptee.latestSeq = dated
                adopting += FxEngine.LayerFxAdoption(adoptee, key, priority)
                continue
            }
            val fromCue = byLayerId[layer.layerId]?.sourceCueLayerId?.let { cueLayerId ->
                cueLayerFx.firstOrNull { running ->
                    running.cueLayerId == cueLayerId && running.layerFxUuid != null && running.layerFxUuid == effect.uuid &&
                        running.target.targetKey == target.key && fromCues.values.none { taken -> taken.any { it.instance === running } }
                }
            }
            if (fromCue != null) {
                fromCue.latestSeq = dated
                fromCues.getOrPut(layer.layerId) { mutableListOf() } += FxEngine.LayerFxAdoption(fromCue, key, priority)
                continue
            }
            val override = byLayerId[layer.layerId]?.cycleOverride
            spawning += build(layer, effect, target, key, priority, override)?.also { it.latestSeq = dated } ?: continue
        }

        val valueMoves = { key: String, attribute: String -> CueAssignmentResolver.Key.fixture(key, attribute) in moved }
        // Set before the add, so no pass paints an arriving instance at full first.
        if (fadeMs > 0) {
            val nowMs = System.currentTimeMillis()
            for (instance in spawning) {
                if (eng.paintsMovingValue(instance, valueMoves)) continue
                instance.carryEnvelope(FxEnvelope.ramp(0.0, 1.0, fadeMs, EasingCurve.LINEAR, nowMs))
            }
        }
        val adoptedFromCues = fromCues.entries.sumOf { (layerId, list) ->
            byLayerId[layerId]?.let { eng.adoptIntoProgrammerLayer(list, it.source).size } ?: 0
        }
        val spawned = eng.addFxBatch(spawning).size + adoptedFromCues
        adopt?.let { byLayerId[it.layerId] }?.let { eng.adoptIntoProgrammerLayer(adopting, it.source) }

        // One a cue lent the layer goes back to it while the cue is held, rather than stopping.
        val leaving = live.filterKeys { it !in wanted }.values
        val handedBack = if (leaving.any { it.adoptedFrom != null }) {
            state()?.let { st -> st.show.cueStackManager.holds.handBackAdopted(st, leaving).mapTo(HashSet()) { it.id } }.orEmpty()
        } else {
            emptySet()
        }
        val retracted = eng.releaseFx(leaving.filter { it.id !in handedBack }, fadeMs, valueMoves)

        val repriorised = eng.repriorityProgrammerLayerFx(repriorities)
        FxSync(spawned, retracted, repriorised)
    }

    /**
     * The programmer band, offset by layer rank.
     *
     * [rank] is a [CueComposer.contributingLayers] index — the same number [CueComposer.cook] puts
     * in `CookWinner.index` — so an effect's position in the band and its layer's cooked rank are
     * one value, not two that have to be kept equal.
     *
     * `sortedFxComparator` is `compareBy(priority, composeOrder, id)` with `composeOrder` the
     * creation counter, so without the offset relative order would be *spawn* order and a reorder would need
     * a respawn to express itself. Every consumer of the band tests
     * `isProgrammerFxPriority` (`>= BASE`) rather than exact equality, so an offset is invisible to
     * all of them. The band is a million wide; [FxEngine.PROGRAMMER_FX_RANK_CLAMP] is a backstop,
     * not an expected case.
     */
    private fun priorityFor(rank: Int): Int =
        FxEngine.PROGRAMMER_FX_PRIORITY_BASE + rank.coerceIn(0, FxEngine.PROGRAMMER_FX_RANK_CLAMP)

    /**
     * Build the instance a programmer layer's effect wants, or null if it can't be built.
     * The caller adds it — see the batched `addFxBatch` in [syncFx].
     */
    private fun build(
        layer: CookLayer,
        effect: StoredFx,
        target: FxTargetsRef,
        key: ProgrammerLayerFxKey,
        priority: Int,
        cycleOverride: Double?,
    ): FxInstance? {
        val instance = spawn(layer, effect, target, cycleOverride) ?: return null
        // `source` and the band key are the honest fields for where this came from — a template
        // layer reaches here too now (D5), which is why this is the whole source rather than an
        // id that could only ever mean a Look.
        instance.source = layer.source
        // The key is the instance's identity in the band: [syncFx] classifies the engine's
        // live instances by it on the next recook, so an unstamped instance would be retracted
        // as unrecognised and respawned every mutation.
        instance.programmerLayerFxKey = key
        instance.priority = priority
        return instance
    }

    /** A layer's effect on one target as a bare instance — no source, no band key, no priority. */
    private fun spawn(
        layer: CookLayer,
        effect: StoredFx,
        target: FxTargetsRef,
        cycleOverride: Double?,
    ): FxInstance? {
        val st = state() ?: return null
        val spec = effect.toFxSpec().withCycleOverride(cycleOverride)
        val fxTarget = try {
            FxSpawner.resolveTargetForCue(st, target, spec)
        } catch (e: Exception) {
            logger.warn(
                "programmer layer on '{}' — target '{}' unresolvable — skipping effect: {}",
                layer.source.name, target.key, e.message,
            )
            null
        } ?: return null

        // [createFxInstance] gives this a **live** colour source: a `pal:` reference is a live
        // dependency by design, and a programmer layer is no more exempt from that than a cue's.
        return try {
            FxSpawner.createFxInstance(
                spec, fxTarget, state = st,
                overrideSpeedMasterUuid = layer.speedMasterUuid,
                overrideRateSpeedMasterUuid = layer.rateSpeedMasterUuid,
            )
        } catch (e: Exception) {
            logger.warn(
                "programmer layer '{}': effect '{}' could not be created — {}",
                layer.source.name, effect.fxType, e.message,
            )
            null
        }
    }

    private fun renumber(layers: List<ProgrammerLayer>): List<ProgrammerLayer> =
        layers.mapIndexed { index, layer ->
            if (layer.sortOrder == index) layer else layer.copy(sortOrder = index)
        }
}

/** The group a cooked row came through — a group row's own, or a palette layer's group target. */
private fun CueAssignmentResolver.Assignment.sourceGroup(): String? = (sourceTarget as? TargetRef.Group)?.key
