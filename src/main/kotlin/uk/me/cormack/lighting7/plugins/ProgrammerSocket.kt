package uk.me.cormack.lighting7.plugins

import uk.me.cormack.lighting7.fixture.TriggerIndex
import uk.me.cormack.lighting7.fixture.CommandIndex

import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.AttributeCategory
import uk.me.cormack.lighting7.fx.FxSpecCoercion
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.ExtendedColour
import uk.me.cormack.lighting7.models.LayerSourceDto
import uk.me.cormack.lighting7.models.LayerSourceKind
import uk.me.cormack.lighting7.models.LayerValueDto
import uk.me.cormack.lighting7.models.LookLayerTargetedException
import uk.me.cormack.lighting7.models.lookLayerTargetedMessage
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.ProgrammerWriter
import uk.me.cormack.lighting7.fx.PaletteReferenceInvalidException
import uk.me.cormack.lighting7.fx.PaletteReferences
import uk.me.cormack.lighting7.fx.PaletteSnapshot
import uk.me.cormack.lighting7.ai.resolveProgrammerValues
import uk.me.cormack.lighting7.routes.paletteInProject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import uk.me.cormack.lighting7.fx.ProvenanceEntry
import uk.me.cormack.lighting7.fx.LocateValueResolver
import uk.me.cormack.lighting7.fx.AttributeChannelWriter
import uk.me.cormack.lighting7.fx.canonicalAttributeName
import uk.me.cormack.lighting7.fx.AppliedSource
import uk.me.cormack.lighting7.fx.ProgrammerLayer
import uk.me.cormack.lighting7.fx.contributing
import uk.me.cormack.lighting7.fx.speedMasterUuidOrNull
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.perf.DeskMetrics
import uk.me.cormack.lighting7.routes.clearProgrammerCompletely
import uk.me.cormack.lighting7.routes.setProgrammerBlind
import uk.me.cormack.lighting7.routes.heldOutsideSource
import uk.me.cormack.lighting7.routes.resolveLayerSource
import uk.me.cormack.lighting7.models.sceneryStateObject
import kotlinx.coroutines.flow.transform
import uk.me.cormack.lighting7.show.referenceFixtureFor
import uk.me.cormack.lighting7.state.ProgrammerTempo
import uk.me.cormack.lighting7.state.ProgrammerScenery
import uk.me.cormack.lighting7.state.State
import java.awt.Color
import uk.me.cormack.lighting7.models.DaoCueStackEntry

// ── Inbound messages ────────────────────────────────────────────────────────

@Serializable
sealed class ProgrammerInMessage : InMessage()

/** A programmer write that can join a many-cell gesture's one step. */
interface SteppedProgrammerWrite {
    val stepKey: String?
    val stepLabel: String?
}

/**
 * Set a programmer value on a fixture or group property. [value] uses the same canonical
 * string form as cue assignments ([CueAssignmentResolver.parseAssignmentValue] /
 * [CueAssignmentResolver.AttributeValue.serialize]): `"0".."255"` for sliders and settings,
 * `"#rrggbb"` (+ optional `w`/`a`/`uv` tags) for colours, `"pan,tilt"` for `position` — or a
 * `pal:{uuid}` palette reference, resolved per head and held as a reference
 * ([ProgrammerHandler.setReference]).
 *
 * [sourceGroup] is for clients that fan a group-scoped gesture out to member fixtures rather
 * than sending `targetType: "group"` — a group virtual dimmer over heterogeneous members, a
 * Highlight release restoring per-fixture values. It only ever widens the shape Record can
 * emit, and it is validated (see [ProgrammerHandler.validateSourceGroup]), so a client cannot
 * assert a hint it hasn't earned.
 */
@Serializable
@SerialName("programmer.set")
data class ProgrammerSetInMessage(
    val targetType: String,
    val targetKey: String,
    val attribute: String,
    val value: String,
    val fadeMs: Long? = null,
    val sourceGroup: String? = null,
    /**
     * A gesture that writes many cells names one programmer step for all its frames: frames sharing
     * [stepKey] fold into one step, called [stepLabel] ([historyStepOf]).
     */
    override val stepKey: String? = null,
    override val stepLabel: String? = null,
) : ProgrammerInMessage(), SteppedProgrammerWrite

/** Typed colour write — avoids string round-trips for colour pickers. */
@Serializable
@SerialName("programmer.setColour")
data class ProgrammerSetColourInMessage(
    val targetType: String,
    val targetKey: String,
    val attribute: String = "rgbColour",
    val r: UByte,
    val g: UByte,
    val b: UByte,
    val w: UByte? = null,
    val a: UByte? = null,
    val uv: UByte? = null,
    val fadeMs: Long? = null,
    /** See [ProgrammerSetInMessage.sourceGroup]. */
    val sourceGroup: String? = null,
    /** See [ProgrammerSetInMessage.stepKey]. */
    override val stepKey: String? = null,
    /** See [ProgrammerSetInMessage.stepKey]. */
    override val stepLabel: String? = null,
) : ProgrammerInMessage(), SteppedProgrammerWrite

/** Typed position write. */
@Serializable
@SerialName("programmer.setPosition")
data class ProgrammerSetPositionInMessage(
    val targetType: String,
    val targetKey: String,
    val pan: UByte,
    val tilt: UByte,
    val fadeMs: Long? = null,
    /** See [ProgrammerSetInMessage.sourceGroup]. */
    val sourceGroup: String? = null,
    /** See [ProgrammerSetInMessage.stepKey]. */
    override val stepKey: String? = null,
    /** See [ProgrammerSetInMessage.stepKey]. */
    override val stepLabel: String? = null,
) : ProgrammerInMessage(), SteppedProgrammerWrite

/** Clear one programmer entry (all owners) on a fixture or group property. */
@Serializable
@SerialName("programmer.clearEntry")
data class ProgrammerClearEntryInMessage(
    val targetType: String,
    val targetKey: String,
    val attribute: String,
    val fadeMs: Long? = null,
    /** See [ProgrammerSetInMessage.stepKey]. */
    override val stepKey: String? = null,
    /** See [ProgrammerSetInMessage.stepKey]. */
    override val stepLabel: String? = null,
) : ProgrammerInMessage(), SteppedProgrammerWrite

/** Release the entire programmer — every owner, property entries and channel sideband. */
@Serializable
@SerialName("programmer.clearAll")
data class ProgrammerClearAllInMessage(
    val fadeMs: Long? = null,
) : ProgrammerInMessage()

/** Gate the programmer's stage contribution without touching the stored state. */
@Serializable
@SerialName("programmer.setBlind")
data class ProgrammerSetBlindInMessage(
    val blind: Boolean,
    val fadeMs: Long? = null,
) : ProgrammerInMessage()

/** Request the full programmer state snapshot. */
@Serializable
@SerialName("programmer.state")
data object ProgrammerStateInMessage : ProgrammerInMessage()

/**
 * Hold [state] on one scene element in the programmer (scenery-programmer plan D1) — merged over
 * what the element already holds, moved on [fadeMs] when above 0, else on the piece's own travel.
 * Checked against the element's kind; a refusal answers `programmer.error` naming every problem.
 * An operator gesture of `programmer.set`'s tier, so `FU-AUTH-WS-PER-MESSAGE` does not fire.
 */
@Serializable
@SerialName("programmer.setScenery")
data class ProgrammerSetSceneryInMessage(
    val elementUuid: String,
    val state: JsonObject,
    val fadeMs: Long? = null,
) : ProgrammerInMessage()

/**
 * Let one element go, or — with no [elementUuid] — everything the programmer holds, so the piece
 * returns to what the show below holds. [fadeMs] above 0 is the clock it flies home on; otherwise
 * its own travel.
 */
@Serializable
@SerialName("programmer.clearScenery")
data class ProgrammerClearSceneryInMessage(
    val elementUuid: String? = null,
    val fadeMs: Long? = null,
) : ProgrammerInMessage()

/**
 * Hold one speed master at [bpm] in the programmer, or move its hold (fx-speed plan D8): the master
 * runs it at once, over its live tempo, and Record writes it into a cue's *Tempo on GO*. Blind
 * stages it. A follower or an unknown master answers `programmer.error`. An operator gesture of
 * `programmer.set`'s tier, so `FU-AUTH-WS-PER-MESSAGE` does not fire.
 */
@Serializable
@SerialName("programmer.setTempo")
data class ProgrammerSetTempoInMessage(
    val speedMasterUuid: String,
    val bpm: Double,
) : ProgrammerInMessage()

/** One tap on a master, counted by the desk; the first on an unheld master holds it where it runs. */
@Serializable
@SerialName("programmer.tapTempo")
data class ProgrammerTapTempoInMessage(val speedMasterUuid: String) : ProgrammerInMessage()

/** *Capture*: hold a master at the tempo it is running at now. Nothing if already held. */
@Serializable
@SerialName("programmer.holdTempo")
data class ProgrammerHoldTempoInMessage(val speedMasterUuid: String) : ProgrammerInMessage()

/** Let one master's hold go, or every hold with no [speedMasterUuid]: it lands its live tempo. */
@Serializable
@SerialName("programmer.clearTempo")
data class ProgrammerClearTempoInMessage(val speedMasterUuid: String? = null) : ProgrammerInMessage()

/**
 * Ask what sits under one property, top first — park, the programmer's own effects, each owner's
 * slot, the other effects with whether each is held back, the cue's value, the base
 * (fixture-fx-sheets plan W1). Answered to **this socket only**, with `programmer.keyStack`; never
 * broadcast, since only the asker has the stack open. A group target answers one stack per member.
 *
 * [requestId] is the client's, echoed so a promise can be matched to its answer however many are in
 * flight. A read, so `FU-AUTH-WS-PER-MESSAGE` does not fire.
 */
@Serializable
@SerialName("programmer.keyStack")
data class ProgrammerKeyStackInMessage(
    val targetType: String,
    val targetKey: String,
    val attribute: String,
    val requestId: String? = null,
) : ProgrammerInMessage()

/**
 * Release a whole fixture (its heads included) or group — the fixture sheet's *Release* (W2, D6):
 * every owner's slot on every property but a layer's, the raw-channel sideband on its channels, and
 * the local effects on it, in one pass with one republish at [fadeMs]. Answered to this socket with
 * `programmer.targetCleared`. An operator gesture of `programmer.clearEntry`'s tier, so
 * `FU-AUTH-WS-PER-MESSAGE` does not fire.
 */
@Serializable
@SerialName("programmer.clearTarget")
data class ProgrammerClearTargetInMessage(
    val targetType: String,
    val targetKey: String,
    val fadeMs: Long? = null,
    val requestId: String? = null,
) : ProgrammerInMessage()

// ── Outbound messages ───────────────────────────────────────────────────────

@Serializable
sealed class ProgrammerOutMessage : OutMessage()

@Serializable
@SerialName("programmer.entryChanged")
data class ProgrammerEntryChangedOutMessage(
    val targetType: String,
    val targetKey: String,
    val attribute: String,
    val value: String,
) : ProgrammerOutMessage()

@Serializable
@SerialName("programmer.entryCleared")
data class ProgrammerEntryClearedOutMessage(
    val targetType: String,
    val targetKey: String,
    val attribute: String,
) : ProgrammerOutMessage()

@Serializable
@SerialName("programmer.cleared")
data class ProgrammerClearedOutMessage(
    /** Property entries swept. Named to match the REST `programmer/clear-all` convention this
     * message is now the sole survivor of (that route is gone; see D5 of the backend sweep). */
    val cleared: Int,
    /** Programmer-band FX instances swept alongside the values. */
    val fxCleared: Int = 0,
) : ProgrammerOutMessage()

@Serializable
@SerialName("programmer.blindState")
data class ProgrammerBlindStateOutMessage(
    val blind: Boolean,
) : ProgrammerOutMessage()

/** One property entry in the state snapshot; [value]/[owner]/[touched] are the winning slot's. */
@Serializable
data class ProgrammerEntryDto(
    val targetKey: String,
    val attribute: String,
    /**
     * The canonical literal — the same grammar a stored cue assignment uses, so one client-side
     * parser covers both.
     *
     * Until session 4 this could instead be `ref:{paletteUuid}`, with five sibling fields
     * (`resolvedValue`, `paletteUuid`, `paletteId`, `paletteName`, `paletteResolved`) describing
     * what it pointed at and whether that still covered this target. The `ref:` value grammar
     * retired with them; a layer with an `attributeMask` is what expresses "this property comes from
     * that Look" now, and the programmer reports its layer stack separately.
     */
    val value: String,
    val owner: String,
    val touched: Boolean,
    val sourceGroup: String? = null,
    /** Every owner holding this property, most recent first. */
    val owners: List<String>,
    /** The palette [value] is resolved from, when the top slot holds a reference (palette-references plan D6). */
    val reference: uk.me.cormack.lighting7.models.PaletteReferenceDto? = null,
    /**
     * What the layer stack gives this property, where it gives anything: the winning value itself while
     * [owner] is `layers`, else the value the winning slot covers.
     */
    val layer: LayerValueDto? = null,
    /** The operator's value a check holds the head over, which Record takes. Present only while [owner] is `check`. */
    val underCheck: ProgrammerUnderCheckDto? = null,
)

/** An operator's slot under a check's, its fields as [ProgrammerEntryDto]'s. */
@Serializable
data class ProgrammerUnderCheckDto(
    val value: String,
    val owner: String,
    val touched: Boolean,
    val sourceGroup: String? = null,
    val reference: uk.me.cormack.lighting7.models.PaletteReferenceDto? = null,
)

/** One channel-sideband entry in the state snapshot. */
@Serializable
data class ProgrammerChannelDto(
    val universe: Int,
    val channel: Int,
    val value: UByte,
    val owner: String,
    val touched: Boolean,
)

/**
 * What Include last loaded, and therefore what a bare Update writes back to. Null means
 * nothing is staged from a cue.
 */
@Serializable
data class IncludedTargetDto(
    /** `CUE` or `LOOK`, and which of the id/name sets below is populated. */
    val kind: String,
    /** Null unless [kind] is `CUE`. */
    val cueId: Int? = null,
    /** The entry the cue was included from, and its stack and number; null for a cue included from no stack. */
    val entryId: Int? = null,
    val cueStackId: Int? = null,
    val cueName: String? = null,
    val cueNumber: String? = null,
    /**
     * Null unless [kind] is `LOOK`.
     *
     * There were three `palette*` fields beside these, for a `PALETTE` kind that retired with the
     * palette tables in session 4. The KDoc here used to say a Look include was one-way "until the
     * record rewrite lands" — it landed in session 3a, so Update writes a Look back through
     * `updateIncludedLook`.
     */
    val lookId: Int? = null,
    val lookName: String? = null,
    /** Moves whenever the programmer and the source are made to agree; see [IncludedTarget.baseline]. */
    val baseline: Long = 0,
)

/**
 * Apply a Look or a palette to the programmer as a **layer**, on top of the stack. A Look's layer
 * carries the whole Look: every row lands on the fixture it names. The desk's own windows make one
 * through a press or `record-look`'s `asLayer`, not this frame.
 */
@Serializable
@SerialName("programmer.addLayer")
data class ProgrammerAddLayerInMessage(
    /** Exactly one of [lookId] / [paletteId]. */
    val lookId: Int? = null,
    val paletteId: Int? = null,
    /** A palette layer's targets; a Look's layer names none, so any given for one are refused (`LOOK_LAYER_TARGETED`). */
    val targets: List<CueTargetDto> = emptyList(),
    val attributeMask: String? = null,
    val blendMode: String? = null,
    val amount: Double? = null,
    val speedMasterUuid: String? = null,
    val rateSpeedMasterUuid: String? = null,
    val fadeMs: Long? = null,
) : ProgrammerInMessage()

@Serializable
@SerialName("programmer.removeLayer")
data class ProgrammerRemoveLayerInMessage(
    val layerId: Int,
    val fadeMs: Long? = null,
) : ProgrammerInMessage()

/**
 * *Detach* a layer: its values on stage become Local `web` values and its effects Local effects,
 * and the layer comes off with nothing on stage moving (apply-model plan §3.5). Answers
 * `programmer.layerState`; an unknown id changes nothing.
 */
@Serializable
@SerialName("programmer.detachLayer")
data class ProgrammerDetachLayerInMessage(
    val layerId: Int,
) : ProgrammerInMessage()

/** Move a layer to [toIndex] among the non-preview layers. The whole list is renumbered. */
@Serializable
@SerialName("programmer.moveLayer")
data class ProgrammerMoveLayerInMessage(
    val layerId: Int,
    val toIndex: Int,
) : ProgrammerInMessage()

/** Change one layer's fields. A null field means "leave alone", not "clear". */
@Serializable
@SerialName("programmer.patchLayer")
data class ProgrammerPatchLayerInMessage(
    val layerId: Int,
    val enabled: Boolean? = null,
    val amount: Double? = null,
    val attributeMask: String? = null,
    val blendMode: String? = null,
    /** A palette layer's targets; a Look's layer names none, so any given for one are refused (`LOOK_LAYER_TARGETED`). */
    val targets: List<CueTargetDto>? = null,
    val stomp: Boolean? = null,
    val fadeMs: Long? = null,
) : ProgrammerInMessage()

/** One programmer layer as the desk sees it. */
@Serializable
data class ProgrammerLayerDto(
    val layerId: Int,
    /** What this layer applies — a Look or a template. */
    val source: LayerSourceDto,
    val sortOrder: Int,
    val enabled: Boolean,
    val targets: List<CueTargetDto>,
    val attributeMask: String? = null,
    val blendMode: String,
    val amount: Double,
    val stomp: Boolean,
    val speedMasterUuid: String? = null,
    val rateSpeedMasterUuid: String? = null,
    /** Set when Include minted this from a cue's layer — Update's diff key. */
    val sourceCueLayerId: Int? = null,
)

/**
 * One target a Look or template is applied to, and how much of it: `all` or `some`.
 *
 * `some` only ever describes a **group** — a fixture is covered or it is not — and means the record
 * holds part of that group's heads.
 */
@Serializable
data class ProgrammerAppliedTargetDto(
    val type: String,
    val key: String,
    /** `all` or `some`. */
    val state: String,
)

/**
 * One Look or template and every target it is currently applied to — see
 * [uk.me.cormack.lighting7.fx.ProgrammerLayerStack.appliedState].
 *
 * The **resolved** view of [ProgrammerLayerStateOutMessage.layers]: groups are expanded to their
 * heads and folded back up, so a client asking "is this pad on for what I have selected?" looks its
 * selection up here rather than re-deriving coverage from layer targets it would also have to
 * expand. The layer list stays alongside it because the Layers pane edits layers — this answers a
 * different question about the same stack.
 */
@Serializable
data class ProgrammerAppliedSourceDto(
    val source: LayerSourceDto,
    val targets: List<ProgrammerAppliedTargetDto>,
)

/**
 * The programmer's layer stack.
 *
 * **Broadcast, not unicast**, for the same reason `programmer.includeTarget` is: the programmer is
 * shared, so a second tab reordering the stack must not leave the first showing a stale order.
 */
@Serializable
@SerialName("programmer.layerState")
data class ProgrammerLayerStateOutMessage(
    val layers: List<ProgrammerLayerDto>,
    /**
     * The same stack resolved to per-target applied state. Additive and defaulted, and
     * `@EncodeDefault(ALWAYS)` for the same reason the connect frame's twin carries it: an empty
     * stack is a real state, and it must reach the client as "nothing is applied" rather than as
     * a field an older server did not send.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val applied: List<ProgrammerAppliedSourceDto> = emptyList(),
    /**
     * How many layers Update would write into the included cue — [ProgrammerStore.layerChangesSinceInclude],
     * the source strip's count of what the values cannot show. Always encoded: 0 is the common answer.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val changedSinceInclude: Int = 0,
) : ProgrammerOutMessage()

@Serializable
@SerialName("programmer.state")
data class ProgrammerStateOutMessage(
    val blind: Boolean,
    val entries: List<ProgrammerEntryDto>,
    val channels: List<ProgrammerChannelDto>,
    val lastIncluded: IncludedTargetDto? = null,
    /**
     * The Look-layer stack, most significant last. Additive and defaulted, so a client that knows
     * nothing about layers decodes this frame exactly as before — the layers' *values* already
     * reach it through [entries], attributed to the `layers` owner.
     */
    val layers: List<ProgrammerLayerDto> = emptyList(),
    /**
     * The same stack resolved to per-target applied state, so a fresh connection can light its
     * pads without a second round trip — the connect-frame twin of
     * [ProgrammerLayerStateOutMessage.applied].
     *
     * `@EncodeDefault(ALWAYS)`, for the reason [ProvenanceStateOutMessage.programmerRevision]
     * spells out: the WS `Json` has `encodeDefaults = false`, so an **empty** list would vanish
     * from the wire and arrive as "field absent" — which a client can only read as an older
     * server. Empty is a real and common state here (a desk that has just started holds no
     * layers), and this frame is the *resync* path: a client that kept its last `applied`
     * because the field was missing would leave every busk pad ringed against an empty
     * programmer, and the press meant to clear one would add a layer instead.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val applied: List<ProgrammerAppliedSourceDto> = emptyList(),
    /** As [ProgrammerLayerStateOutMessage.changedSinceInclude]. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val layersChangedSinceInclude: Int = 0,
    /**
     * The programmer's touched values the include target's source does not store
     * ([uk.me.cormack.lighting7.routes.heldOutsideSource]) — what Update writes though unchanged, as
     * after a masked Record.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val heldOutsideSource: Int = 0,
) : ProgrammerOutMessage()

/**
 * Pushed when the include target changes — set by Include or Record, cleared by Clear.
 * Broadcast (not unicast) because the programmer is shared: a second tab's Update button
 * must offer the same target.
 */
@Serializable
@SerialName("programmer.includeTarget")
data class ProgrammerIncludeTargetOutMessage(
    val target: IncludedTargetDto? = null,
) : ProgrammerOutMessage()

/** One element the programmer holds: the states it sets (only those), as `scenery.state` writes them. */
@Serializable
data class ProgrammerSceneryEntryDto(
    val elementUuid: String,
    val state: JsonObject,
)

/**
 * The programmer's scenery (scenery-programmer plan D1): every element it holds, in the order first
 * held. `StateFlow`-backed ([uk.me.cormack.lighting7.state.ProgrammerScenery.flow]), so the
 * subscription is the connect snapshot and every change is broadcast to every tab — the programmer
 * is shared. [elements] is `@EncodeDefault(ALWAYS)`: an empty overlay is a real state (Clear just
 * ran), and must arrive as "nothing held", not as a field an older desk did not send.
 *
 * [changedSinceInclude] (scenery-programmer plan session 3) is how many held elements Update would
 * write that the included cue or Look does not already say — the scenery half of the source strip's
 * dirty count, which a client cannot diff for itself: the include target and this frame travel on
 * two flows, so nothing orders them. Absent until an Include, a Record or an Update set a baseline.
 */
@Serializable
@SerialName("programmer.sceneryState")
data class ProgrammerSceneryStateOutMessage(
    val projectId: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val elements: List<ProgrammerSceneryEntryDto> = emptyList(),
    val changedSinceInclude: Int? = null,
) : ProgrammerOutMessage()

internal fun ProgrammerScenery.Snapshot.toMessage() = ProgrammerSceneryStateOutMessage(
    projectId = projectId,
    elements = elements.map { (uuid, held) -> ProgrammerSceneryEntryDto(uuid.toString(), sceneryStateObject(held.state)) },
    changedSinceInclude = changedSinceInclude,
)

/**
 * One master the programmer holds in [ProgrammerTempoStateOutMessage]. [staged] while the programmer
 * is blind and [bpm] is not what runs yet; [released] for a hold let go in Blind that still runs,
 * [bpm] the tempo it runs at — no longer held, so Record leaves it out.
 */
@Serializable
data class ProgrammerTempoEntryDto(
    val speedMasterUuid: String,
    val bpm: Double,
    val staged: Boolean? = null,
    val released: Boolean? = null,
)

/**
 * The programmer's tempos (fx-speed plan D8): every master it holds, in the order first held.
 * `StateFlow`-backed ([uk.me.cormack.lighting7.state.ProgrammerTempo.flow]), so the subscription is
 * the connect snapshot. [masters] is always encoded, as scenery's [ProgrammerSceneryStateOutMessage.elements].
 * [changedSinceInclude] counts the held tempos the included cue does not say; absent until an
 * Include, a Record or an Update set a baseline.
 */
@Serializable
@SerialName("programmer.tempoState")
data class ProgrammerTempoStateOutMessage(
    val projectId: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val masters: List<ProgrammerTempoEntryDto> = emptyList(),
    val changedSinceInclude: Int? = null,
) : ProgrammerOutMessage()

internal fun ProgrammerTempo.Snapshot.toMessage() = ProgrammerTempoStateOutMessage(
    projectId = projectId,
    masters = holds.map { (uuid, bpm) ->
        ProgrammerTempoEntryDto(uuid.toString(), bpm, staged = true.takeIf { landed[uuid] != bpm })
    } + landed.filterKeys { it !in holds }.map { (uuid, bpm) ->
        ProgrammerTempoEntryDto(uuid.toString(), bpm, staged = true, released = true)
    },
    changedSinceInclude = changedSinceInclude,
)

/** One parked channel on a `PARK` layer of [KeyStackLayerDto]. */
@Serializable
data class KeyStackParkedChannelDto(val universe: Int, val channel: Int, val value: Int)

/**
 * One layer of a property's stack — see `ProvenanceService.keyStack`. [kind] is `PARK`,
 * `PROGRAMMER_FX`, `PROGRAMMER`, `FX`, `MOVE_IN_DARK`, `CUE` or `BASE`, and decides which of the optional
 * fields are present; every layer carries [onStage]. Absent fields are null (the socket's Json
 * encodes no default), so a client reads absent as "not this kind's".
 */
@Serializable
data class KeyStackLayerDto(
    val kind: String,
    /** Whether this layer contributes to what the rig shows on the property now. */
    val onStage: Boolean,
    /** The literal it holds, in the cue-assignment grammar — a programmer slot, the cue's value, the base. */
    val value: String? = null,
    /** `PARK`: the parked channels. */
    val parkedChannels: List<KeyStackParkedChannelDto>? = null,
    /** `PROGRAMMER`: the owner (`web`, `surface`, `layers`…) and how long ago its slot was written. */
    val owner: String? = null,
    val ageMs: Long? = null,
    /** `PROGRAMMER`: present on a raw-channel sideband slot, naming the channel it holds. */
    val universe: Int? = null,
    val channel: Int? = null,
    /** The two effect kinds: the instance, its type and display name, its timing and its masters. */
    val fxId: Long? = null,
    val fxType: String? = null,
    val fxName: String? = null,
    val cycle: Double? = null,
    /** What [cycle] counts on a step FX (beat-timing plan D8): `STEP` or `CYCLE`, as [uk.me.cormack.lighting7.fx.FxDto.cycleUnit]. */
    val cycleUnit: String? = null,
    /** `HEAD` where [cycle] is a head's (beats-everywhere plan D4), as [uk.me.cormack.lighting7.fx.FxDto.timing]. */
    val timing: String? = null,
    val blendMode: String? = null,
    val running: Boolean? = null,
    val speedMasterUuid: String? = null,
    val rateSpeedMasterUuid: String? = null,
    /**
     * The loop the effect runs on (`BEAT` | `WALL_CLOCK`), and its own clock: a beat effect's Own
     * tempo (fx-speed plan D3), or a wall-clock effect's *Natural* (D4) — so [cycle] reads as beats at
     * that tempo, or as seconds.
     */
    val timingSource: String? = null,
    val ownBpm: Double? = null,
    val natural: Boolean? = null,
    /**
     * The two effect kinds: Size (effects plan D2, 0–1) and Direction (D5) — what [onStage] already
     * weighs, so the sheet can say *why* a 0 % effect is not on stage.
     */
    val amount: Double? = null,
    val direction: String? = null,
    /** The two effect kinds: running, but not painting this key — `FxEngine`'s own suppression answer. */
    val heldBack: Boolean? = null,
    /**
     * Present exactly when [heldBack] is true: `STOMP` (a layer above stomps it), `PROGRAMMER` (the
     * programmer's value on the key) or `BLIND` (Blind holds the programmer's effects — show-cue-editing
     * plan D7). Absent from a desk that predates it, where a held-back effect was held by one of the
     * first two.
     */
    val heldBackReason: String? = null,
    val cueId: Int? = null,
    val cueStackId: Int? = null,
    /** A programmer layer's id or a cue layer's — whichever produced this layer. */
    val layerId: Int? = null,
    val layerSource: LayerSourceDto? = null,
    /**
     * `MOVE_IN_DARK` (move-in-dark plan D11): the entry and cue the head is moved for, and the label
     * a GO gives that cue (`Q12`, else its name); [cueStackId] is the stack moving it.
     */
    val targetEntryId: Int? = null,
    val targetCueId: Int? = null,
    val label: String? = null,
)

/** One member's (or the one fixture's) stack in a `programmer.keyStack` answer. */
@Serializable
data class KeyStackDto(
    val targetKey: String,
    val layers: List<KeyStackLayerDto>,
)

/**
 * The answer to `programmer.keyStack`, to the asking socket only. [stacks] holds one entry for a
 * fixture and one per member for a group (a member the property does not resolve on is absent).
 * [error] is set, and [stacks] empty, when the target does not resolve — carried here rather than
 * as `programmer.error` so the asker's promise is answered rather than left to time out.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@SerialName("programmer.keyStack")
data class ProgrammerKeyStackOutMessage(
    val requestId: String?,
    val targetType: String,
    val targetKey: String,
    val attribute: String,
    /** The programmer is blind: its slots are listed, none is on stage, and it holds nothing back. */
    val blind: Boolean,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val stacks: List<KeyStackDto> = emptyList(),
    val error: String? = null,
) : ProgrammerOutMessage()

/** A local effect `programmer.clearTarget` left running because it drives heads outside the target. */
@Serializable
data class TargetClearedPartialDto(
    val fxId: Long,
    val fxType: String,
    /** The effect's own target — a group, or a fixture the released target only part-covers. */
    val targetKey: String,
    val isGroupTarget: Boolean,
    val attribute: String,
)

/**
 * The answer to `programmer.clearTarget`, to the asking socket only: [values] property entries and
 * sideband channels released, [fx] local effects stopped, and [partial] the local effects that
 * overlap the target but drive heads outside it, left running and named so the operator can be told.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@SerialName("programmer.targetCleared")
data class ProgrammerTargetClearedOutMessage(
    val requestId: String?,
    val targetType: String,
    val targetKey: String,
    val values: Int,
    val fx: Int,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val partial: List<TargetClearedPartialDto> = emptyList(),
    val error: String? = null,
) : ProgrammerOutMessage()

@Serializable
@SerialName("programmer.error")
data class ProgrammerErrorOutMessage(
    val message: String,
    /** A refusal a client may branch on, by name — `LOOK_LAYER_TARGETED`; null for the rest. */
    val code: String? = null,
) : ProgrammerOutMessage()

/**
 * One provenance entry: which layer produced the current winning value for
 * (targetKey, attribute). Keys nothing covers are omitted (baseline).
 */
@Serializable
data class ProvenanceEntryDto(
    val targetKey: String,
    val attribute: String,
    /** `PARKED` | `PROGRAMMER` | `FX` | `CUE`. */
    val source: String,
    val cueId: Int? = null,
    val cueStackId: Int? = null,
    val fxId: Long? = null,
    /**
     * The Look layer that won this key, when one did — so the desk can answer "why is this fixture
     * this colour?" by naming *Warm Wash* rather than *a cue*.
     *
     * Additive and defaulted, and not a new `source` value: a client that doesn't know about layers
     * keeps reading `source` exactly as before. See `ProvenanceEntry`.
     */
    val layerId: Int? = null,
    /**
     * What that layer applies. One nested value rather than the `lookId`/`lookName` pair it
     * replaces, because a layer can now apply a template and a field called `lookName` holding a
     * template's name is a lie no compiler can catch.
     */
    val layerSource: LayerSourceDto? = null,
    /**
     * For a cue-won colour whose W / A / UV an emitter's own row supplied, that emitter's winner,
     * one per emitter — so the colour is not credited with bytes another cue or layer asserted.
     * Omitted when empty (the content converter does not encode defaults). See
     * `ProvenanceEntry.bundled`.
     */
    val bundled: List<BundledProvenanceDto> = emptyList(),
    /** A `CUE` key a stack's Move in dark holds: the cue the head is moved for. Omitted otherwise. */
    val moveInDark: MoveInDarkProvenanceDto? = null,
    /** The palette's uuid, when the winning value is a palette reference (palette-references plan D6). */
    val reference: String? = null,
)

/** [ProvenanceEntryDto.moveInDark]: the stack, and the entry and cue it moves the head for (`Q12`). */
@Serializable
data class MoveInDarkProvenanceDto(
    val stackId: Int,
    val targetEntryId: Int,
    val targetCueId: Int,
    val label: String,
)

/** One entry of [ProvenanceEntryDto.bundled]. */
@Serializable
data class BundledProvenanceDto(
    val attribute: String,
    val cueId: Int? = null,
    val cueStackId: Int? = null,
    val layerId: Int? = null,
    val layerSource: LayerSourceDto? = null,
)

/**
 * Full provenance snapshot — pushed on every layer event (programmer mutation, cue
 * republish, effect lifecycle change, park change), coalesced to at most one per 50 ms.
 * A crossfade's weight ticks are layer events too, so a running fade republishes this at
 * up to ~20 Hz — which is why [programmerRevision] exists.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@SerialName("provenanceState")
data class ProvenanceStateOutMessage(
    val entries: List<ProvenanceEntryDto>,
    /**
     * Monotonic counter of triggers that could have moved the programmer's value set. A
     * crossfade weight tick does not bump it, so the client refetches `programmer.state`
     * only when the revision moved — instead of ~10×/s for the whole fade. Carried on every
     * frame (not a per-frame flag) so the broadcast flow's DROP_OLDEST behaviour under a
     * slow collector cannot lose the signal. Additive and defaulted: a server that omits it
     * (or a client that ignores it) degrades to refetch-on-every-frame, the old behaviour.
     *
     * `@EncodeDefault(ALWAYS)` is load-bearing, not decoration: the WS content converter's
     * `Json` has `encodeDefaults = false`, so without it this field vanishes from the wire
     * on every frame while the counter is still at its 0 default — server startup, and any
     * frame before the first non-fade trigger — and the client's "field missing" branch
     * (written for an *older* server) reads that as unsupported and refetches every frame,
     * silently reproducing the storm this field exists to stop.
     * See [uk.me.cormack.lighting7.fx.ProvenanceUpdate].
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val programmerRevision: Long = 0,
) : ProgrammerOutMessage()

// ── Subscriptions ────────────────────────────────────────────────────────────

/**
 * Resolve the store's include target into its wire form, naming the cue.
 *
 * The cue name/number lookup lives here rather than on [ProgrammerStore] deliberately: the
 * store is DB-free and on the 50 Hz read path, and this runs once per include-target change.
 */
internal fun includedTargetDto(state: State, target: uk.me.cormack.lighting7.fx.IncludedTarget?): IncludedTargetDto? {
    if (target == null) return null
    val cue = target.cueId?.let { cueId ->
        try {
            transaction(state.database) {
                // The number and stack are the entry's the cue was included from (cue model plan P7).
                DaoCue.findById(cueId)?.let { cue ->
                    val entry = target.entryId?.let { DaoCueStackEntry.findById(it) }?.takeIf { it.cueId == cueId }
                    Triple(cue.name, entry?.cueNumber, entry?.stackId)
                }
            }
        } catch (_: Exception) {
            null
        }
    }
    val lookName = target.lookId?.let { lookId ->
        try {
            transaction(state.database) {
                uk.me.cormack.lighting7.models.DaoLook.findById(lookId)?.name
            }
        } catch (_: Exception) {
            null
        }
    }
    return IncludedTargetDto(
        kind = target.kind.name,
        cueId = target.cueId,
        cueStackId = cue?.third,
        entryId = target.entryId,
        cueName = cue?.first,
        cueNumber = cue?.second,
        lookId = target.lookId,
        lookName = lookName,
        baseline = target.baseline,
    )
}

/**
 * Stream provenance, include-target and layer-stack snapshots to the connection. Replay(1) on all
 * three delivers the latest on connect.
 */
fun setupProgrammerSubscriptions(scope: SocketScope) {
    // Connect snapshots. Only `lastIncludedTargetFlow` below is a StateFlow; `layersFlow` and
    // `provenance.flow` are replay-1 `SharedFlow`s, which have nothing to replay on a desk where
    // neither has emitted yet — so neither can be the connect
    // frame for its family. `programmer.state` covers two of the three: it carries `lastIncluded`
    // and `layers` alongside the entries and the channel sideband, which had no connect frame at
    // all and are why the client asked on open. Provenance has no such carrier, so it gets its
    // own explicit push.
    //
    // On a warm desk the replayed frames then arrive too, so `programmer.includeTarget`,
    // `programmer.layerState` and `provenanceState` can each be seen twice at connect. Harmless:
    // all three are idempotent, and the client already coalesces repeated provenance frames into
    // one debounced refetch.
    //
    // The four programmer families below are the live show's and follow it
    // ([SocketScope.subscribeShow]), the snapshot included: the incoming show's revision count
    // starts again, so the client may already hold the number it arrives with. The revision is
    // read before the state, so any write the state misses publishes a higher one.
    scope.subscribeShow({ show ->
        flow<OutMessage> {
            val revision = show.fxEngine.provenance.currentProgrammerRevision
            emit(ProgrammerHandler.stateSnapshot(scope.state))
            emit(buildProvenanceStateMessage(show.fxEngine.provenance.compute(), programmerRevision = revision))
        }
    }) { scope.send(it) }

    // StateFlow replays its current value, so a tab opened mid-show sees the live include
    // target immediately rather than only after the next Include.
    scope.subscribeShow({ it.programmerStore.lastIncludedTargetFlow }) { target ->
        scope.send(ProgrammerIncludeTargetOutMessage(includedTargetDto(scope.state, target)))
    }
    // The layer stack is shared state, so every tab gets every change — not only the tab that made
    // it, which is all the unicast reply from `handleProgrammer` covers. Without this, a mutation
    // that moved no value (a layer whose targets don't match its bound Look's rows asserts nothing)
    // pushed no `provenanceState` either, and other tabs kept a stale layer list indefinitely.
    scope.subscribeShow({ show ->
        val skippedLayers = SkippedFrames("programmer.layerState")
        show.programmerStore.layersFlow.map { change ->
            skippedLayers.saw(change.seq)
            // Resolved from the emitted list rather than from the store, so the frame's `applied`
            // describes the very stack its `layers` carry even if another mutation has landed since.
            ProgrammerLayerStateOutMessage(
                change.layers.map { it.toDto() },
                show.programmerLayerStack.appliedState(change.layers).map { it.toDto() },
                show.programmerStore.layerChangesSinceInclude(change.layers),
            )
        }
    }) { scope.send(it) }
    // A value palette's press writes references, not layers (palette-references plan D12), so the
    // rings the layer frame carries move without a layer moving: say the frame again.
    scope.subscribeShow({ show ->
        show.programmerStore.referencesRevision.drop(1).map {
            val layers = show.programmerStore.layers
            ProgrammerLayerStateOutMessage(
                layers.map { it.toDto() },
                show.programmerLayerStack.appliedState(layers).map { it.toDto() },
                show.programmerStore.layerChangesSinceInclude(layers),
            )
        }
    }) { scope.send(it) }
    scope.subscribeShow({ show ->
        val skippedProvenance = SkippedFrames("provenanceState")
        show.fxEngine.provenance.flow.map { update ->
            skippedProvenance.saw(update.seq)
            buildProvenanceStateMessage(update.entries, programmerRevision = update.programmerRevision)
        }
    }) { scope.send(it) }
    // The programmer's scenery: a StateFlow, so this is its connect snapshot as well as its broadcast.
    scope.subscribe(scope.state.programmerScenery.flow) { scope.send(it.toMessage()) }
    // A rail drag on a held master moves the hold ~20 times a second; the list needs no more than ten.
    scope.subscribe(scope.state.programmerTempo.flow.transform { emit(it); kotlinx.coroutines.delay(100) }) { scope.send(it.toMessage()) }
}

/**
 * One socket's view of a DROP_OLDEST flow whose emissions are numbered: a gap is frames the flow
 * dropped while this socket was still sending an earlier one, counted as `ws.outbound.dropped`.
 */
private class SkippedFrames(private val type: String) {
    private var last = 0L

    fun saw(seq: Long) {
        if (last > 0 && seq > last + 1) DeskMetrics.global.wsDropped(type, DeskMetrics.WsDrop.CONFLATED, seq - last - 1)
        if (seq > last) last = seq
    }
}

/**
 * Shared by the connect snapshot and the live `provenance.flow` subscription. A fresh tab
 * has never seen a revision, so whatever value its first frame carries re-arms the refetch —
 * the connect snapshot just passes the current one.
 */
private fun buildProvenanceStateMessage(entries: List<ProvenanceEntry>, programmerRevision: Long) =
    ProvenanceStateOutMessage(
        programmerRevision = programmerRevision,
        entries = entries.map {
            ProvenanceEntryDto(
                targetKey = it.targetKey,
                attribute = it.attribute,
                source = it.source.name,
                cueId = it.cueId,
                cueStackId = it.cueStackId,
                fxId = it.fxId,
                layerId = it.layerId,
                layerSource = it.layerSource?.toDto(),
                bundled = it.bundled.map { b ->
                    BundledProvenanceDto(
                        attribute = b.attribute,
                        cueId = b.cueId,
                        cueStackId = b.cueStackId,
                        layerId = b.layerId,
                        layerSource = b.layerSource?.toDto(),
                    )
                },
                moveInDark = it.moveInDark?.let { m ->
                    MoveInDarkProvenanceDto(m.stackId, m.targetEntryId, m.targetCueId, m.label)
                },
                reference = it.reference?.toString(),
            )
        },
    )

private fun ProgrammerLayer.toDto() = ProgrammerLayerDto(
    layerId = layerId,
    source = source.toDto(),
    sortOrder = sortOrder,
    enabled = enabled,
    targets = targets,
    attributeMask = attributeMask,
    blendMode = blendMode,
    amount = amount,
    stomp = stomp,
    speedMasterUuid = speedMasterUuid?.toString(),
    rateSpeedMasterUuid = rateSpeedMasterUuid?.toString(),
    sourceCueLayerId = sourceCueLayerId,
)

internal fun AppliedSource.toDto() = ProgrammerAppliedSourceDto(
    source = source.toDto(),
    // Lower-cased: `all`/`some` is the vocabulary the pads already speak, and it matches the
    // `fixture`/`group` discriminators sitting beside it in the same object.
    targets = targets.map { ProgrammerAppliedTargetDto(it.target.type, it.target.key, it.extent.name.lowercase()) },
)

// ── Domain dispatcher ───────────────────────────────────────────────────────

suspend fun handleProgrammer(scope: SocketScope, message: ProgrammerInMessage) {
    val state = scope.state
    val reply: OutMessage = when (message) {
        is ProgrammerSetInMessage -> withTarget(message.targetType, message.targetKey) { target ->
            ProgrammerHandler.set(
                state, target, message.attribute, message.value, message.fadeMs ?: 0,
                message.sourceGroup,
            )
        }
        is ProgrammerSetColourInMessage -> withTarget(message.targetType, message.targetKey) { target ->
            val colour = ExtendedColour(
                Color(message.r.toInt(), message.g.toInt(), message.b.toInt()),
                message.w ?: 0u,
                message.a ?: 0u,
                message.uv ?: 0u,
            )
            ProgrammerHandler.setTyped(
                state, target, message.attribute,
                CueAssignmentResolver.AttributeValue.Colour(colour), message.fadeMs ?: 0,
                message.sourceGroup,
            )
        }
        is ProgrammerSetPositionInMessage -> withTarget(message.targetType, message.targetKey) { target ->
            ProgrammerHandler.setTyped(
                state, target, "position",
                CueAssignmentResolver.AttributeValue.Position(message.pan, message.tilt), message.fadeMs ?: 0,
                message.sourceGroup,
            )
        }
        is ProgrammerClearEntryInMessage -> withTarget(message.targetType, message.targetKey) { target ->
            ProgrammerHandler.clearEntry(state, target, message.attribute, message.fadeMs ?: 0)
        }
        is ProgrammerKeyStackInMessage -> ProgrammerHandler.keyStack(state, message)
        is ProgrammerClearTargetInMessage -> ProgrammerHandler.clearTarget(state, message)
        is ProgrammerClearAllInMessage -> {
            val cleared = clearProgrammerCompletely(state, message.fadeMs ?: 0)
            ProgrammerClearedOutMessage(cleared.entryCount, cleared.fxCleared)
        }
        is ProgrammerSetBlindInMessage -> {
            setProgrammerBlind(state, message.blind, message.fadeMs ?: 0)
            ProgrammerBlindStateOutMessage(state.show.programmerStore.blind)
        }
        is ProgrammerStateInMessage -> ProgrammerHandler.stateSnapshot(state)
        is ProgrammerSetSceneryInMessage -> {
            val uuid = runCatching { java.util.UUID.fromString(message.elementUuid.trim()) }.getOrNull()
            val problems = if (uuid == null) listOf("elementUuid must be a uuid") else
                state.programmerScenery.set(uuid, message.state, message.fadeMs)
            if (problems.isEmpty()) state.programmerScenery.flow.value.toMessage()
            else ProgrammerErrorOutMessage("Scenery refused: ${problems.joinToString("; ")}")
        }
        is ProgrammerClearSceneryInMessage -> {
            val raw = message.elementUuid?.trim()
            val uuid = raw?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }
            if (raw != null && uuid == null) {
                ProgrammerErrorOutMessage("Scenery refused: elementUuid must be a uuid")
            } else {
                state.programmerScenery.release(uuid, message.fadeMs)
                state.programmerScenery.flow.value.toMessage()
            }
        }

        is ProgrammerSetTempoInMessage -> tempoWrite(state, message.speedMasterUuid) { state.programmerTempo.set(it, message.bpm) }
        is ProgrammerTapTempoInMessage -> tempoWrite(state, message.speedMasterUuid) { state.programmerTempo.tap(it) }
        is ProgrammerHoldTempoInMessage -> tempoWrite(state, message.speedMasterUuid) { state.programmerTempo.capture(it) }
        is ProgrammerClearTempoInMessage -> {
            val raw = message.speedMasterUuid?.trim()
            val uuid = raw?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }
            if (raw != null && uuid == null) {
                ProgrammerErrorOutMessage("Tempo refused: speedMasterUuid must be a uuid")
            } else {
                state.programmerTempo.release(uuid)
                state.programmerTempo.flow.value.toMessage()
            }
        }

        is ProgrammerAddLayerInMessage -> ProgrammerHandler.addLayer(state, message)
        is ProgrammerRemoveLayerInMessage -> {
            state.show.programmerLayerStack.remove(message.layerId, message.fadeMs ?: 0)
            ProgrammerHandler.layerState(state)
        }
        is ProgrammerDetachLayerInMessage -> {
            state.show.programmerLayerStack.detach(message.layerId)
            ProgrammerHandler.layerState(state)
        }
        is ProgrammerMoveLayerInMessage -> {
            state.show.programmerLayerStack.move(message.layerId, message.toIndex)
            ProgrammerHandler.layerState(state)
        }
        is ProgrammerPatchLayerInMessage -> {
            // Same rejection as `programmer.addLayer`: a patched blend reaches `cue_layers` through
            // Record just as an added one does, so it is checked where it enters.
            val problem = FxSpecCoercion.Strict.problem(blendMode = message.blendMode)
            val look = message.targets.orEmpty().isNotEmpty() &&
                state.show.programmerStore.layers.any { it.layerId == message.layerId && it.source.kind == LayerSourceKind.LOOK }
            if (problem != null) {
                ProgrammerErrorOutMessage(problem)
            } else if (look) {
                ProgrammerHandler.lookLayerTargeted("programmer.patchLayer")
            } else {
                state.show.programmerLayerStack.patch(
                    layerId = message.layerId,
                    enabled = message.enabled,
                    amount = message.amount,
                    attributeMask = message.attributeMask,
                    blendMode = message.blendMode,
                    targets = message.targets,
                    stomp = message.stomp,
                    fadeMs = message.fadeMs ?: 0,
                )
                ProgrammerHandler.layerState(state)
            }
        }
    }
    scope.send(reply)
}

private inline fun withTarget(
    targetType: String,
    targetKey: String,
    block: (TargetRef) -> OutMessage,
): OutMessage {
    val target = TargetRef.ofOrNull(targetType, targetKey)
        ?: return ProgrammerErrorOutMessage("Unknown targetType '$targetType'")
    return block(target)
}

// ── Handler ─────────────────────────────────────────────────────────────────

object ProgrammerHandler {
    private val logger = LoggerFactory.getLogger(ProgrammerHandler::class.java)

    /**
     * The programmer never holds a one-shot trigger (stage-view plan session 9, D15). It could not
     * anyway — a trigger is not a property, so the write would resolve no channels — but this names
     * the reason rather than reporting "resolves to no DMX channels".
     */
    private fun triggerRefusal(state: State, target: TargetRef, attribute: String): String? =
        TriggerIndex.refusalLive(state.show.fixtures, target.discriminator, target.key, attribute, "programmer")
            // Nor a fixture command (fixture optics plan session 7).
            ?: CommandIndex.refusalLive(state.show.fixtures, target.discriminator, target.key, attribute, "programmer")

    /** Parse [value] against the property's category, then delegate to [setTyped]. */
    fun set(
        state: State,
        target: TargetRef,
        attribute: String,
        value: String,
        fadeMs: Long,
        sourceGroup: String? = null,
    ): OutMessage {
        triggerRefusal(state, target, attribute)?.let { return ProgrammerErrorOutMessage(it) }
        if (PaletteReferences.isReference(value)) return setReference(state, target, attribute, value, fadeMs, sourceGroup)
        val typed = parseValue(state, target, attribute, value)
            ?: return ProgrammerErrorOutMessage(
                "Value '$value' doesn't parse for ${target.discriminator} '${target.key}' attribute '$attribute'"
            )
        return setTyped(state, target, attribute, typed, fadeMs, sourceGroup)
    }

    /**
     * The current project's palette [uuid] names, or null when it names none here — the programmer's
     * check for a `pal:` value, which the stored writers make at their own boundary.
     */
    fun currentProjectPalette(state: State, uuid: java.util.UUID): PaletteSnapshot? {
        val project = state.projectManager.currentProject
        val here = transaction(state.database) { paletteInProject(project.id, uuid) != null }
        return if (here) state.show.paletteRegistry.snapshot(uuid) else null
    }

    /**
     * A `pal:` value as a WEB reference on each head of [target] (palette-references plan D1, D2):
     * resolved per head as `set_programmer` resolves it, a head the palette cannot reach skipped, and
     * the whole write refused when it reaches none. Answers the programmer's whole state.
     */
    private fun setReference(
        state: State,
        target: TargetRef,
        attribute: String,
        value: String,
        fadeMs: Long,
        sourceGroup: String?,
    ): OutMessage {
        val items = buildJsonArray { addJsonObject { put("attribute", attribute); put("value", value) } }
        val resolved = resolveProgrammerValues(state.show.fixtures, listOf(target), items) { currentProjectPalette(state, it) }
        if (resolved.problems.isNotEmpty()) {
            return ProgrammerErrorOutMessage(resolved.problems.joinToString("; "), PaletteReferenceInvalidException.CODE)
        }
        val group = when (target) {
            is TargetRef.Group -> target.key
            is TargetRef.Fixture -> validateSourceGroup(state, sourceGroup, target.key)
        }
        val writes = resolved.writes.map {
            uk.me.cormack.lighting7.fx.ProgrammerWriter.AttributeWrite(it.head, it.attribute, it.value, sourceGroup = group, reference = it.reference)
        }
        val landed = state.show.fxEngine.programmer.writeAttributes(ProgrammerOwner.WEB, writes, fadeMs = fadeMs)
        if (landed.all { it.isEmpty() }) {
            return ProgrammerErrorOutMessage(
                "Attribute '$attribute' on ${target.discriminator} '${target.key}' resolves to no DMX channels"
            )
        }
        // The whole state, not an entry echo: the write may land on other keys than the one asked for
        // (a colour wheel, the palette's white), and each must arrive resolved, with its reference (D6).
        return stateSnapshot(state)
    }

    /** Write a typed value as a WEB programmer entry and report the stored form. */
    fun setTyped(
        state: State,
        target: TargetRef,
        attribute: String,
        value: CueAssignmentResolver.AttributeValue,
        fadeMs: Long,
        sourceGroup: String? = null,
    ): OutMessage {
        triggerRefusal(state, target, attribute)?.let { return ProgrammerErrorOutMessage(it) }
        val engine = state.show.fxEngine
        val landed = when (target) {
            is TargetRef.Fixture -> {
                val fixture = try {
                    state.show.fixtures.untypedGroupableFixture(target.key)
                } catch (_: Exception) {
                    return ProgrammerErrorOutMessage("Unknown fixture '${target.key}'")
                }
                engine.programmer.writeAttribute(
                    ProgrammerOwner.WEB, fixture, attribute, value,
                    sourceGroup = validateSourceGroup(state, sourceGroup, target.key),
                    fadeMs = fadeMs,
                ).isNotEmpty()
            }
            is TargetRef.Group -> {
                val group = try {
                    state.show.fixtures.untypedGroup(target.key)
                } catch (_: Exception) {
                    return ProgrammerErrorOutMessage("Unknown group '${target.key}'")
                }
                engine.programmer.writeGroupAttribute(
                    ProgrammerOwner.WEB, group, attribute, value, fadeMs = fadeMs,
                ).isNotEmpty()
            }
        }
        if (!landed) {
            return ProgrammerErrorOutMessage(
                "Attribute '$attribute' on ${target.discriminator} '${target.key}' resolves to no DMX channels"
            )
        }
        return ProgrammerEntryChangedOutMessage(
            target.discriminator, target.key, attribute, value.serialize(),
        )
    }

    /**
     * Clear every owner's slot for one property in a single release: one store sweep, one
     * cascade publish (so [fadeMs] produces one clean ramp to the below-value rather than
     * a restarted ramp per owner), and the subsystem toggle bookkeeping pruned to match
     * the LOCATE / preset slots this takes out from under their managers.
     */
    fun clearEntry(
        state: State,
        target: TargetRef,
        attribute: String,
        fadeMs: Long,
    ): OutMessage {
        val fixtures: List<GroupableFixture> = when (target) {
            is TargetRef.Fixture -> {
                val fixture = try {
                    state.show.fixtures.untypedGroupableFixture(target.key)
                } catch (_: Exception) {
                    return ProgrammerErrorOutMessage("Unknown fixture '${target.key}'")
                }
                listOf(fixture)
            }
            is TargetRef.Group -> {
                val group = try {
                    state.show.fixtures.untypedGroup(target.key)
                } catch (_: Exception) {
                    return ProgrammerErrorOutMessage("Unknown group '${target.key}'")
                }
                group.fixtures.filterIsInstance<Fixture>()
            }
        }

        releaseLocal(state, fixtures.map { it to attribute }, fadeMs)
        return ProgrammerEntryClearedOutMessage(target.discriminator, target.key, attribute)
    }

    /**
     * Release every local owner's slot on each (fixture, attribute) pair, its fine halves with it,
     * in one sweep and one publish — [clearEntry] for many keys at once. [withSideband] takes the raw
     * channel slots under them too ([uk.me.cormack.lighting7.fx.ProgrammerWriter.clearEntries]).
     */
    fun releaseLocal(
        state: State,
        pairs: List<Pair<GroupableFixture, String>>,
        fadeMs: Long = 0,
        withSideband: Boolean = false,
    ) {
        val store = state.show.programmerStore
        // Snapshot the owners being released before the sweep — the toggle subsystems'
        // bookkeeping must be pruned for the LOCATE / preset slots this clear removes,
        // or their state would keep claiming writes that are gone (a "located" fixture
        // that is no longer located).
        val keys = pairs.flatMap { (f, attribute) -> (listOf(attribute) + fineHalvesOf(f, attribute)).map { f to it } }.distinct()
        val released = keys.flatMap { (f, key) ->
            store.slotsFor(f.targetKey, key).map { Triple(f.targetKey, key, it.owner) }
        }

        state.show.fxEngine.programmer.clearEntries(keys, fadeMs, withSideband)

        // Locate is the only owner left with bookkeeping to prune. The `preset:{id}` owners went
        // with the toggle machinery: a Look now reaches the programmer as a layer, and
        // `clearProgrammerEntries` deliberately leaves LAYERS slots alone — its contribution is
        // derived state that the next recook rebuilds, so there is nothing here to keep in step.
        for ((fixtureKey, key, owner) in released) {
            if (owner == ProgrammerOwner.LOCATE) {
                state.show.locateManager.pruneWrite(fixtureKey, key)
            }
        }
    }

    /**
     * The fine channels that are part of [attribute]'s value on [fixture] — both for a position,
     * an axis's own for a pan or a tilt — so clearing the value takes them too. No surface shows a
     * fine half on its own, so one left held would keep the position's family in a Look or a cue
     * after Update.
     */
    internal fun fineHalvesOf(fixture: GroupableFixture, attribute: String): List<String> {
        val axes = LocateValueResolver.axesOf(fixture) ?: return emptyList()
        val category = if (canonicalAttributeName(attribute) == "position") {
            null
        } else {
            AttributeChannelWriter.resolveAttribute(fixture, attribute)?.category ?: return emptyList()
        }
        return listOfNotNull(
            axes.panFine?.first?.takeIf { category == null || category == AttributeCategory.PAN },
            axes.tiltFine?.first?.takeIf { category == null || category == AttributeCategory.TILT },
        )
    }

    /**
     * `programmer.keyStack`: the property's stack from `ProvenanceService.keyStacks`, one for a
     * fixture and one per member for a group, all against one snapshot of the desk.
     */
    fun keyStack(state: State, message: ProgrammerKeyStackInMessage): ProgrammerKeyStackOutMessage {
        val provenance = state.show.fxEngine.provenance
        fun answer(stacks: List<KeyStackDto>, error: String? = null) = ProgrammerKeyStackOutMessage(
            requestId = message.requestId,
            targetType = message.targetType,
            targetKey = message.targetKey,
            attribute = message.attribute,
            blind = state.show.programmerStore.blind,
            stacks = stacks,
            error = error,
        )
        val target = TargetRef.ofOrNull(message.targetType, message.targetKey)
            ?: return answer(emptyList(), "Unknown targetType '${message.targetType}'")
        val keys: List<String> = when (target) {
            is TargetRef.Fixture -> {
                try {
                    state.show.fixtures.untypedGroupableFixture(target.key)
                } catch (_: Exception) {
                    return answer(emptyList(), "Unknown fixture '${target.key}'")
                }
                listOf(target.key)
            }
            is TargetRef.Group -> try {
                state.show.fixtures.untypedGroup(target.key).fixtures.map { it.targetKey }
            } catch (_: Exception) {
                return answer(emptyList(), "Unknown group '${target.key}'")
            }
        }
        val attribute = canonicalAttributeName(message.attribute)
        val engine = state.show.fxEngine
        return answer(provenance.keyStacks(keys, attribute).map { it.toDto(engine) })
    }

    /**
     * `programmer.clearTarget`: release everything the programmer holds on a fixture (and its
     * heads) or a group (every member, and theirs), plus the local effects on it, in one pass.
     *
     * The effect half is the grid ⌫'s rule moved to the desk ([FxInstance.isLocalFx], and
     * `cellFx.fxToStop`'s *every head, or none*): a local effect is stopped when it
     * targets exactly what is being released or every head it paints is among the released heads,
     * and is **left running and named** in `partial` when it paints some of them and some others —
     * a group effect on one member's release. There is no "stop it on these heads only".
     *
     * Locate's bookkeeping is pruned for the LOCATE slots this takes, as [clearEntry] prunes it.
     * The local effects are stopped *before* the values are released, so the values' one publish
     * fades every key at `fadeMs` — see the order note in the body.
     */
    fun clearTarget(state: State, message: ProgrammerClearTargetInMessage): ProgrammerTargetClearedOutMessage {
        fun answer(values: Int, effects: Int, partial: List<TargetClearedPartialDto>, error: String? = null) =
            ProgrammerTargetClearedOutMessage(
                requestId = message.requestId,
                targetType = message.targetType,
                targetKey = message.targetKey,
                values = values,
                fx = effects,
                partial = partial,
                error = error,
            )
        val target = TargetRef.ofOrNull(message.targetType, message.targetKey)
            ?: return answer(0, 0, emptyList(), "Unknown targetType '${message.targetType}'")
        val roots = releaseRoots(state, target)
            ?: return answer(0, 0, emptyList(), "Unknown ${if (target is TargetRef.Group) "group" else "fixture"} '${target.key}'")
        val heads = releaseHeads(roots)
        val headKeys = heads.mapTo(HashSet()) { it.targetKey }
        // The channels the roots are patched on — what finds a raw write on a channel no property backs.
        val footprint = buildSet {
            for (root in roots) {
                val dmx = root as? uk.me.cormack.lighting7.fixture.DmxFixture ?: continue
                for (offset in 0 until dmx.channelCount) {
                    add(uk.me.cormack.lighting7.dmx.packChannelKey(dmx.universe.universe, dmx.firstChannel + offset))
                }
            }
        }

        val engine = state.show.fxEngine
        val stop = ArrayList<FxInstance>()
        val partial = ArrayList<TargetClearedPartialDto>()
        for (effect in engine.getActiveFx()) {
            if (!effect.isLocalFx) continue
            val exact = effect.target.targetKey == target.key &&
                effect.isGroupFx == (target is TargetRef.Group)
            val painted = engine.fixtureKeysCoveredBy(effect)
            val overlap = painted.count { it in headKeys }
            when {
                exact || (painted.isNotEmpty() && overlap == painted.size) -> stop += effect
                overlap > 0 -> partial += TargetClearedPartialDto(
                    fxId = effect.id,
                    fxType = effect.fxTypeId,
                    targetKey = effect.target.targetKey,
                    isGroupTarget = effect.isGroupFx,
                    attribute = effect.target.attribute,
                )
            }
        }
        // Effects first, then the values — `clearProgrammerCompletely`'s order, for its reason. A
        // running effect covers its keys, so a values publish made under it skips them; removing
        // the effect afterwards would then put the layer below back with no fade, half the Release
        // fading and the other half snapping. So one over a value this Release takes is stopped
        // first and that value ramps; the rest shrink over the fade (effects plan D13).
        val fadeMs = message.fadeMs ?: 0
        val store = state.show.programmerStore
        val handedBack = handBackAdopted(state, stop)
        val stopped = handedBack.size + engine.releaseFx(stop.filter { it.id !in handedBack }, fadeMs) { key, attribute ->
            store.slotsFor(key, attribute).any { it.owner !in ProgrammerWriter.CLEAR_EXEMPT }
        }
        val release = engine.programmer.releaseFixtures(heads, footprint, fadeMs)
        for ((fixtureKey, attribute, owner) in release.releasedSlots) {
            if (owner == ProgrammerOwner.LOCATE) state.show.locateManager.pruneWrite(fixtureKey, attribute)
        }
        return answer(release.values, stopped, partial)
    }

    /** The fixtures [target] names — the fixture, or the group's members — or null when it names none. */
    private fun releaseRoots(state: State, target: TargetRef): List<GroupableFixture>? = try {
        when (target) {
            is TargetRef.Fixture -> listOf(state.show.fixtures.untypedGroupableFixture(target.key))
            is TargetRef.Group -> state.show.fixtures.untypedGroup(target.key).fixtures
        }
    } catch (_: Exception) {
        null
    }

    /** Each root and its heads: a fixture's Release takes its cells with it. */
    private fun releaseHeads(roots: List<GroupableFixture>): List<GroupableFixture> = roots.flatMap { root ->
        listOf(root) + ((root as? uk.me.cormack.lighting7.fixture.group.MultiElementFixture<*>)?.elements ?: emptyList())
    }.distinctBy { it.targetKey }

    /**
     * Stop each Local FX all of whose heads lie among [targets]' heads together, over [fadeMs], as
     * [clearTarget] stops one inside its own target: the FX a Release over several targets takes,
     * which each target's [clearTarget] alone answers as partial. Call it before those, so the
     * values under it ramp. Answers how many it let go.
     */
    fun releaseLocalFxWithin(state: State, targets: List<TargetRef>, fadeMs: Long): Int {
        val headKeys = targets.flatMapTo(HashSet()) { target ->
            releaseRoots(state, target)?.let(::releaseHeads).orEmpty().map { it.targetKey }
        }
        val engine = state.show.fxEngine
        val stop = engine.getActiveFx().filter { effect ->
            effect.isLocalFx && engine.fixtureKeysCoveredBy(effect).let { painted -> painted.isNotEmpty() && painted.all { it in headKeys } }
        }
        val store = state.show.programmerStore
        val handedBack = handBackAdopted(state, stop)
        return handedBack.size + engine.releaseFx(stop.filter { it.id !in handedBack }, fadeMs) { key, attribute ->
            store.slotsFor(key, attribute).any { it.owner !in ProgrammerWriter.CLEAR_EXEMPT }
        }
    }

    /**
     * Hand each of [effects] a still-held cue lent the programmer back to it, as Clear does
     * (`CueHolds.handBackAdopted`), rather than stopping it. Answers the ids handed back.
     */
    private fun handBackAdopted(state: State, effects: List<FxInstance>): Set<Long> =
        if (effects.none { it.adoptedFrom != null }) {
            emptySet()
        } else {
            state.show.cueStackManager.holds.handBackAdopted(state, effects).mapTo(HashSet()) { it.id }
        }

    /** The layer stack as the desk sees it, with the resolved applied state beside it. */
    fun layerState(state: State): ProgrammerLayerStateOutMessage {
        val layers = state.show.programmerStore.layers
        return ProgrammerLayerStateOutMessage(
            layers.map { it.toDto() },
            state.show.programmerLayerStack.appliedState(layers).map { it.toDto() },
            state.show.programmerStore.layerChangesSinceInclude(layers),
        )
    }

    /**
     * Add a layer for a stored Look or template.
     *
     * The uuid is looked up here rather than accepted from the client: a layer resolves its source by
     * uuid (int primary keys are re-minted on sync import), but the desk addresses both by id
     * everywhere else, and letting a client supply both invites the two disagreeing.
     */
    fun addLayer(state: State, message: ProgrammerAddLayerInMessage): OutMessage {
        val source = resolveLayerSource(state, message.lookId, message.paletteId)
            ?: return ProgrammerErrorOutMessage(
                "programmer.addLayer needs exactly one of lookId / paletteId, naming a record that exists",
            )
        // A frame has no 400 to be given, so the strict policy's message becomes the error frame.
        // Left unchecked, a bad blend survives Record into `cue_layers` and the operator then sees
        // a blend the desk does not play — the whole point of rejecting it where it enters.
        FxSpecCoercion.Strict.problem(blendMode = message.blendMode)?.let {
            return ProgrammerErrorOutMessage(it)
        }
        if (source.kind == LayerSourceKind.LOOK && message.targets.isNotEmpty()) return lookLayerTargeted("programmer.addLayer")
        // A value palette is pressed as references (palette-references plan D11), never a new layer.
        if (source.isPalette && state.show.paletteRegistry.snapshot(source.uuid)?.effect == null) {
            return ProgrammerErrorOutMessage("'${source.name}' is a value palette: press it to put references to it on the selection")
        }

        state.show.programmerLayerStack.add(
            source = source,
            targets = message.targets,
            attributeMask = message.attributeMask,
            blendMode = message.blendMode ?: "OVERRIDE",
            amount = message.amount ?: 1.0,
            speedMasterUuid = speedMasterUuidOrNull(message.speedMasterUuid),
            rateSpeedMasterUuid = speedMasterUuidOrNull(message.rateSpeedMasterUuid),
            fadeMs = message.fadeMs ?: 0,
        )
        return layerState(state)
    }

    /** A Look's layer given targets, refused by name (absolute-looks plan P2). */
    fun lookLayerTargeted(where: String) =
        ProgrammerErrorOutMessage(lookLayerTargetedMessage(where), LookLayerTargetedException.CODE)

    private fun referenceDto(
        state: State,
        value: uk.me.cormack.lighting7.fx.ProgrammerValue,
    ): uk.me.cormack.lighting7.models.PaletteReferenceDto? {
        val reference = value as? uk.me.cormack.lighting7.fx.ProgrammerValue.Reference ?: return null
        val palette = state.show.paletteRegistry.snapshot(reference.paletteUuid)
        return uk.me.cormack.lighting7.models.PaletteReferenceDto(
            paletteId = palette?.paletteId ?: 0,
            paletteUuid = reference.paletteUuid.toString(),
            name = palette?.name ?: reference.paletteUuid.toString(),
            unresolved = reference.unresolved ?: if (palette == null) "names no palette" else null,
        )
    }

    fun stateSnapshot(state: State): ProgrammerStateOutMessage {
        val store = state.show.programmerStore
        val contributing = store.layers.contributing()
        val entries = store.entries().map { entry ->
            val top = entry.slots.first()
            val underCheck = entry.slots.takeIf { top.owner == ProgrammerOwner.CHECK }
                ?.firstOrNull { it.owner != ProgrammerOwner.CHECK }
                ?.takeIf { it.owner != ProgrammerOwner.LAYERS }
            ProgrammerEntryDto(
                targetKey = entry.fixtureKey,
                attribute = entry.attribute,
                value = top.value.resolved.serialize(),
                owner = top.owner.id,
                touched = top.touched,
                sourceGroup = top.sourceGroup,
                owners = entry.slots.map { it.owner.id },
                reference = referenceDto(state, top.value),
                layer = store.layerValueOf(entry, contributing)?.let { (layer, value) ->
                    LayerValueDto(layer.layerId, layer.source.toDto(), value.serialize())
                },
                underCheck = underCheck?.let {
                    ProgrammerUnderCheckDto(
                        value = it.value.resolved.serialize(),
                        owner = it.owner.id,
                        touched = it.touched,
                        sourceGroup = it.sourceGroup,
                        reference = referenceDto(state, it.value),
                    )
                },
            )
        }.sortedWith(compareBy({ it.targetKey }, { it.attribute }))
        val channels = store.channelEntries().map { entry ->
            val top = entry.slots.first()
            ProgrammerChannelDto(
                universe = entry.universe,
                channel = entry.channel,
                value = (top.value.resolved as? CueAssignmentResolver.AttributeValue.Slider)?.value ?: 0u,
                owner = top.owner.id,
                touched = top.touched,
            )
        }.sortedWith(compareBy({ it.universe }, { it.channel }))
        val layers = store.layers
        return ProgrammerStateOutMessage(
            store.blind, entries, channels, includedTargetDto(state, store.lastIncludedTarget),
            layers = layers.map { it.toDto() },
            applied = state.show.programmerLayerStack.appliedState(layers).map { it.toDto() },
            layersChangedSinceInclude = store.layerChangesSinceInclude(layers),
            heldOutsideSource = heldOutsideSource(state),
        )
    }

    /**
     * Accept a client-supplied `sourceGroup` hint only when the named group exists and
     * actually contains [fixtureKey].
     *
     * The hint widens what Record may emit — an unearned one would let a client conjure a
     * group-shaped cue row out of a write that never came from a group control — so it is
     * checked against the patch rather than trusted. A rejected hint is dropped, not an
     * error: the write itself is still valid and the only cost is a more verbose recording.
     */
    private fun validateSourceGroup(state: State, sourceGroup: String?, fixtureKey: String): String? {
        if (sourceGroup == null) return null
        val group = try {
            state.show.fixtures.untypedGroup(sourceGroup)
        } catch (_: Exception) {
            logger.warn("programmer.set: unknown sourceGroup '{}' — hint dropped", sourceGroup)
            return null
        }
        if (group.fixtures.none { it.targetKey == fixtureKey }) {
            logger.warn(
                "programmer.set: sourceGroup '{}' does not contain '{}' — hint dropped",
                sourceGroup, fixtureKey,
            )
            return null
        }
        return sourceGroup
    }

    /**
     * Parse a canonical value string for (target, property): `position` is the synthetic
     * pan/tilt pair; everything else resolves its category from the fixture's property
     * catalogue (via the first member for groups). A literal only: [set] hands a `pal:` palette
     * reference to [setReference] before this is reached.
     */
    private fun parseValue(
        state: State,
        target: TargetRef,
        attribute: String,
        value: String,
    ): CueAssignmentResolver.AttributeValue? {
        if (attribute.equals("position", ignoreCase = true)) {
            return CueAssignmentResolver.parseAssignmentValue(
                uk.me.cormack.lighting7.fixture.AttributeCategory.OTHER, attribute, value,
            )
        }
        val fixture = when (target) {
            is TargetRef.Fixture -> try {
                state.show.fixtures.untypedGroupableFixture(target.key)
            } catch (_: Exception) {
                return null
            }
            is TargetRef.Group -> state.show.fixtures.referenceFixtureFor(target, attribute) ?: return null
        }
        val resolved = AttributeChannelWriter.resolveAttribute(fixture, attribute) ?: return null
        return CueAssignmentResolver.parseAssignmentValue(
            resolved.category, attribute, value,
            settingBacked = resolved.value is uk.me.cormack.lighting7.fixture.dmx.DmxFixtureSetting<*>,
        )
    }
}

private fun uk.me.cormack.lighting7.fx.KeyStack.toDto(engine: uk.me.cormack.lighting7.fx.FxEngine) = KeyStackDto(
    targetKey = targetKey,
    layers = layers.map { layer ->
        val effect = layer.effect
        val dto = effect?.let { engine.fxDto(it) }
        KeyStackLayerDto(
            kind = layer.kind.name,
            onStage = layer.onStage,
            value = layer.value?.serialize(),
            parkedChannels = layer.parkedChannels.takeIf { it.isNotEmpty() }
                ?.map { KeyStackParkedChannelDto(it.universe, it.channel, it.value.toInt()) },
            owner = layer.owner?.id,
            ageMs = layer.ageMs,
            universe = layer.channel?.first,
            channel = layer.channel?.second,
            fxId = effect?.id,
            fxType = dto?.fxType,
            fxName = effect?.effect?.name,
            cycle = dto?.cycle,
            cycleUnit = dto?.cycleUnit,
            timing = dto?.timing?.name,
            blendMode = dto?.blendMode,
            running = dto?.isRunning,
            speedMasterUuid = dto?.speedMasterUuid,
            rateSpeedMasterUuid = dto?.rateSpeedMasterUuid,
            timingSource = dto?.timingSource,
            ownBpm = dto?.ownBpm,
            natural = dto?.natural,
            amount = dto?.amount,
            direction = dto?.direction,
            heldBack = if (effect != null) layer.heldBack else null,
            heldBackReason = layer.heldBackReason?.name,
            cueId = layer.cueId,
            cueStackId = layer.cueStackId,
            layerId = layer.layerId,
            layerSource = layer.layerSource?.toDto(),
            targetEntryId = layer.targetEntryId,
            targetCueId = layer.targetCueId,
            label = layer.label,
        )
    },
)

/** A tempo frame's write, answered with the state or the refusal. */
private inline fun tempoWrite(state: State, raw: String, write: (java.util.UUID) -> ProgrammerTempo.Outcome): ProgrammerOutMessage {
    val uuid = runCatching { java.util.UUID.fromString(raw.trim()) }.getOrNull()
        ?: return ProgrammerErrorOutMessage("Tempo refused: speedMasterUuid must be a uuid")
    return when (val outcome = write(uuid)) {
        ProgrammerTempo.Outcome.Applied -> state.programmerTempo.flow.value.toMessage()
        is ProgrammerTempo.Outcome.Refused -> ProgrammerErrorOutMessage("Tempo refused: ${outcome.message}")
    }
}
