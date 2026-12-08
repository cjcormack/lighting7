package uk.me.cormack.lighting7.fx

import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.models.Timing
import uk.me.cormack.lighting7.models.CueTargetDto

/** A programmer effect's cue child ([ProgrammerFxOrigin]): the cue, and the child's uuid. */
@Serializable
data class FxOriginDto(
    val cueId: Int,
    val childUuid: String? = null,
)

/**
 * One running effect, as every transport reports it.
 *
 * There is deliberately **one** of these and **one** builder ([toFxDto]). Before sweep item
 * F8 the same concept existed three times over — the REST `FxDto`, the WebSocket
 * `ActiveFxState`, and `FxEngine.FxInstanceState` feeding it — with three field sets, two
 * spellings of the phase field, two meanings of `targetKey`, and two different answers for
 * `fxType`. They had already diverged in ways nobody intended: the WS frame reported
 * `effect.name` where [FxInstance.fxTypeId] is the value a client can hand back, and dropped
 * `timingSource` on the live-push path while the reconnect answer set it.
 *
 * It lives in `fx` rather than in `routes`/`plugins` because both transports depend on this
 * package and neither depends on the other; the engine's state flow carries this type directly.
 */
@Serializable
data class FxDto(
    val id: Long,
    /**
     * The registry id ([FxInstance.fxTypeId]), not the effect's display name — this is the
     * string a client hands back on Update, and only the registry id resolves for a
     * user-defined FX definition.
     */
    val fxType: String,
    /**
     * The fixture or group key, *without* the property suffix — [attribute] carries that. A
     * selection's is its canonical key; [targets] lists it.
     */
    val targetKey: String,
    /** `fixture`, `group` or `selection` (effects plan D3). */
    val targetType: String,
    /** A selection's fixtures and groups, in order; null for a fixture or a group. */
    val targets: List<CueTargetDto>? = null,
    val attribute: String,
    val cycle: Double,
    val blendMode: String,
    val isRunning: Boolean,
    val phaseOffset: Double,
    val currentPhase: Double,
    val parameters: Map<String, String>,
    val isGroupTarget: Boolean,
    val order: String? = null,
    val elementMode: String? = null,
    val elementFilter: String? = null,
    val timing: Timing = Timing.CYCLE,
    /**
     * The Look this effect came from, when it came from one. The field the busking pads' active
     * ring matches on.
     *
     * Stays Look-only now that a **template** can own an effect too (fx-templates D7), rather than
     * becoming a polymorphic id: a client matching a pad on a bare int would otherwise ring Look 3
     * for template 3. [paletteId] is the other half, and [sourceName] the label.
     */
    val lookId: Int? = null,
    /** The template this effect came from, when it came from one. Never set beside [lookId]. */
    val paletteId: Int? = null,
    /** That record's name — what `FX running` renders as *in Amber Wave*, with no second lookup. */
    val sourceName: String? = null,
    /** The programmer layer that spawned this effect, when one did. */
    val programmerLayerId: Int? = null,
    val cueId: Int? = null,
    /** The cue stack the [cueId] belongs to, when the effect was spawned by a cue. */
    val cueStackId: Int? = null,
    val timingSource: String = "BEAT",
    /** True when this effect sits in the programmer's reserved priority band. */
    val programmerOwned: Boolean = false,
    /**
     * The envelope in `[0, 1]` ([FxInstance.intensityMultiplier]): the runtime factor of the effect's
     * weight a fade moves, beside [amount] (effects plan P3), read at the moment this was built.
     */
    val intensityMultiplier: Double = 1.0,
    /**
     * Let go on a fade and shrinking to nothing ([FxInstance.leaving]): nobody's — not the
     * operator's to Release or Record — and removed at 0.
     */
    val leaving: Boolean = false,
    /** Amount (effects plan D2), 0–1: how much of the effect reaches the stage over what is underneath. */
    val amount: Double = 1.0,
    /** Direction (D5): `FORWARD`, `BACKWARD` or `BOUNCE`. */
    val direction: String = "FORWARD",
    /** Runs (D9): the cycles an N-shot runs before it stops; null runs forever. */
    val runs: Int? = null,
    /**
     * The spread's shape (effects plan D4): Spread 0–2 (1 the Order's own offsets), Wings, Segments, and
     * Parts (0 off). Reported for every effect, as the Order is; only a spread effect is shaped by it.
     */
    val spread: Double = 1.0,
    val wings: Int = 1,
    val segments: Int = 1,
    val parts: Int = 0,
    /** What [spread] counts (fx-settings plan D6): `CYCLE`, or `STEP` — the FX's own steps. */
    val spreadUnit: String = SpreadUnit.CYCLE.name,
    /**
     * What [cycle] counts (beat-timing plan D8): `STEP`, beats (or seconds) a step of the FX's own,
     * or `CYCLE`. Null on an FX with no steps, and on a step FX written before the unit, whose
     * [cycle] is the whole cycle.
     */
    val cycleUnit: String? = null,
    /** Where the FX started (moving-head-fx plan D13): `FREE`, `RESTART`, `NEXT_BEAT` or `NEXT_BAR`. */
    val start: String = FxStart.FREE.name,
    /**
     * An N-shot that has run its count and is kept, painting nothing, until its programmer layer
     * goes ([FxInstance.spent]). Any other spent N-shot has already left the list.
     */
    val spent: Boolean = false,
    /** Speed master this effect subscribes to (null → master 1). */
    val speedMasterUuid: String? = null,
    /** 1-based display index of that master — what the FX-sheet chip renders. */
    val speedMasterIndex: Int = 1,
    /** Wall-clock rate master (null → unscaled). Only meaningful for WALL_CLOCK effects. */
    val rateSpeedMasterUuid: String? = null,
    /** 1-based display index of that rate master. */
    val rateSpeedMasterIndex: Int = 1,
    /**
     * A beat effect's Own tempo ([FxInstance.ownBpm], fx-speed plan D3): it follows no master, its
     * cycle of beats at this tempo (then [timingSource] reads `WALL_CLOCK`, the loop it runs on).
     * Null on a master, and always on a wall-clock effect.
     */
    val ownBpm: Double? = null,
    /** A wall-clock effect on *Natural* ([FxInstance.onNatural], D4): no rate master, a fixed 120 BPM. */
    val natural: Boolean = false,
    /**
     * The Look whose effect Include ran here as this programmer-band effect — never [lookId], which
     * a busk pad lights from, and an included effect is the programmer's to edit, not the Look's.
     */
    val includedLookId: Int? = null,
    /**
     * The cue child this programmer-band effect is — the one Include ran or adopted it from, or a
     * Record or Update wrote it as (hall-notes D16): the card's *from Q12*. Null otherwise.
     */
    val programmerOrigin: FxOriginDto? = null,
    /**
     * Whether an included Look effect, or a programmer effect standing for a cue child, has been
     * changed since Include or the write that stamped it — what Update would write.
     */
    val editedSinceInclude: Boolean = false,
    /** Running on its clock but painting nothing ([FxDynamics.bypassed]). Never part of [editedSinceInclude]. */
    val bypassed: Boolean = false,
    /**
     * Where a later programmer value holds this programmer FX back (hall-notes D5): each head with
     * the attribute the FX lands on there, the engine's own answer from its last pass
     * ([FxInstance.heldBackHeads]), so a client draws it and never works it out. Empty below the
     * programmer band.
     */
    val heldBackHeads: List<HeldBackHead> = emptyList(),
)

/**
 * One head a programmer FX is held back on, and the [attribute] it lands on there: the target's, or
 * a colour-wheel head's wheel attribute ([FxEngine.attributeAt]).
 */
@Serializable
data class HeldBackHead(val head: String, val attribute: String)

/**
 * The speed master to *report* for this effect, as opposed to the one it stores.
 *
 * A BEAT effect reads only [FxInstance.speedMasterUuid] and a WALL_CLOCK one only
 * [FxInstance.rateSpeedMasterUuid], so reporting both would put a live chip on the FX sheet for a
 * field the effect cannot read — sweep item B4. Every effect report has to gate identically, or
 * the direct and indirect views of the same effect disagree, which is why this lives here rather
 * than being written out at each builder.
 *
 * The paired `*Index* fields stay unconditional, matching the null-uuid → index-1 "master 1"
 * convention used everywhere else, rather than adding a second gate that could disagree.
 */
internal val FxInstance.reportedSpeedMasterUuid: String?
    get() = if (timingSource == TimingSource.BEAT) speedMasterUuid?.toString() else null

/** The wall-clock rate master to report; see [reportedSpeedMasterUuid]. */
internal val FxInstance.reportedRateSpeedMasterUuid: String?
    get() = if (timingSource == TimingSource.WALL_CLOCK) rateSpeedMasterUuid?.toString() else null

/**
 * Build the report for one live effect. The only producer of [FxDto].
 *
 * Prefer [FxEngine.fxDto] / [FxEngine.fxDtos], which supply both arguments from the
 * engine; this overload exists for the engine's own emit, which already holds them.
 *
 * @param masterStates one [SpeedMasterBank.masterStates] snapshot for the whole batch — it maps
 *   every slot into a fresh list, so calling it per effect makes the caller O(effects x masters).
 * @param isMultiElementExpanded [FxEngine.isMultiElementExpanded] for this instance; it gates the
 *   element fields, and only the engine can answer it. Deliberately has no default: defaulting it
 *   to `false` silently suppresses the element fields for any caller that forgets it.
 */
internal fun FxInstance.toFxDto(
    masterStates: List<SpeedMasterBank.MasterState>,
    isMultiElementExpanded: Boolean,
): FxDto {
    val showOrder = spreadsOverMembers || isMultiElementExpanded
    val dyn = dynamics
    return FxDto(
        id = id,
        fxType = fxTypeId,
        targetKey = target.targetKey,
        targetType = target.targetRef.discriminator,
        targets = (target.targetRef as? FxTargetRef.SelectionRef)?.items?.map { CueTargetDto(it) },
        attribute = target.attribute,
        cycle = timing.cycle,
        blendMode = blendMode.name,
        isRunning = isRunning,
        phaseOffset = phaseOffset,
        currentPhase = lastPhase,
        parameters = effect.parameters,
        isGroupTarget = isGroupFx,
        order = if (showOrder) order.javaClass.simpleName else null,
        elementMode = if (isMultiElementExpanded) elementMode.name else null,
        elementFilter = if (showOrder && elementFilter != ElementFilter.ALL) elementFilter.name else null,
        timing = dynamics.timing,
        lookId = lookId,
        paletteId = paletteId,
        sourceName = source?.name,
        programmerLayerId = programmerLayerId,
        cueId = cueId,
        cueStackId = cueStackId,
        timingSource = timingSource.name,
        programmerOwned = FxEngine.isProgrammerFxPriority(priority),
        intensityMultiplier = intensityMultiplier,
        amount = dyn.amount,
        direction = dyn.direction.name,
        runs = dyn.runs,
        spread = dyn.spread,
        wings = dyn.wings,
        segments = dyn.segments,
        parts = dyn.parts,
        spreadUnit = dyn.spreadUnit.name,
        cycleUnit = storedCycleUnit,
        start = dyn.start.name,
        spent = spent,
        leaving = leaving,
        speedMasterUuid = reportedSpeedMasterUuid,
        speedMasterIndex = masterStates.getOrNull(speedMasterSlot)?.index ?: 1,
        rateSpeedMasterUuid = reportedRateSpeedMasterUuid,
        rateSpeedMasterIndex = masterStates.getOrNull(rateMasterSlot)?.index ?: 1,
        ownBpm = ownBpm,
        natural = onNatural,
        includedLookId = includedLookFx?.lookId,
        programmerOrigin = programmerOrigin?.let { FxOriginDto(it.cueId, it.childUuid) },
        editedSinceInclude = includedLookFx?.let { lookFxSettings() != it.baseline }
            ?: originBaseline?.takeIf { programmerOrigin != null }?.let { lookFxSettings() != it }
            ?: false,
        bypassed = dyn.bypassed,
        // A paused or bypassed FX paints nothing, so nothing holds it back; the pass may not run to say so.
        heldBackHeads = if (FxEngine.isProgrammerFxPriority(priority) && isRunning && !dyn.bypassed) heldBackHeads else emptyList(),
    )
}
