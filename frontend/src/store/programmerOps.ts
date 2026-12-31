import type { CueNumberPlacement } from '../api/cueStacksApi'
import { restApi } from './restApi'
import type { AttributeFamily } from '../lib/attributeFamily'
import type { Cue, CueTarget } from '../api/cuesApi'
import type { LookDetails, LookImpact } from '../api/looksApi'
import type { IncludedTarget } from '../api/programmerWsApi'

/**
 * Record / Include / Update — the programmer's authoring loop.
 *
 * These are REST mutations rather than `programmer.*` WS ops (which is what everything else in
 * `store/programmer.ts` is) for one reason: they all need a *structured reply* — the created
 * cue, the fixtures to select, the Mode B checklist — and the programmer WS channel is
 * fire-and-forget with no request/response correlation. Going through RTK Query also gets us
 * cue-tag invalidation and per-call error state, both of which the dialogs need.
 *
 * All three are silent in `errorToastMiddleware`/`saveStatusSlice`: their sheets render their
 * own errors, so a global toast would double up.
 */

export type RecordMode = 'CREATE' | 'MERGE' | 'REMOVE' | 'UPDATE_EXISTING'

export type RecordSource = 'TOUCHED' | 'ALL' | 'STAGE_SNAPSHOT'

/** An entry that couldn't be written, and why. Rendered so a partial record isn't silent. */
export interface ProgrammerSkip {
  targetKey?: string
  attribute?: string
  universe?: number
  channel?: number
  reason:
    | 'MISSING_FIXTURE'
    | 'MISSING_ATTRIBUTE'
    | 'NO_BACKING_ATTRIBUTE'
    | 'MASKED_OUT'
    /**
     * Outside the request's fixture scope — the `targets` it sent, when it sent any.
     *
     * The **Look** record routes always pass the operator's selection, because a Look recorded
     * from the *whole* programmer would capture every head it happens to hold and "Warm Amber"
     * would mean the rig. A cue Record scoped to targets passes one too, and gets the same
     * reason back for everything it left out.
     */
    | 'OUT_OF_SCOPE'
}

/**
 * What a write deliberately left alone. Every count is optional: the server defaults all five to
 * zero and does not encode defaults, so a wholly uneventful Record omits the lot.
 */
export interface ProgrammerPreservedCounts {
  triggers?: number
  /** Timed layers left untouched. Named `timedPresetApplications` before a preset became a layer. */
  timedLayers?: number
  timedAdHocFx?: number
  outOfMaskAssignments?: number
  /** Rows left alone because they name a fixture outside the request's `targets`. */
  outOfScopeAssignments?: number
}

export interface RecordRequest {
  projectId: number
  mode: RecordMode
  source?: RecordSource
  /** Required for CREATE. */
  cueStackId?: number
  /** Required for MERGE / REMOVE / UPDATE_EXISTING. */
  cueId?: number
  mask?: AttributeFamily[]
  includeFx?: boolean
  name?: string
  cueNumber?: string
  /**
   * A CREATE's place: directly after this entry of `cueStackId`, found by the desk when it records
   * (venue-rig-fixes plan D17). Absent appends.
   */
  afterEntryId?: number
  /** Where a CREATE's `cueNumber` reading out of order puts the cue; absent is `HERE`. */
  placement?: CueNumberPlacement
  /**
   * Restrict the record to these fixtures — "put just these heads into this cue". Groups are
   * expanded server-side.
   *
   * Omitted records the whole programmer, which is the right default for a cue: capturing
   * everything the operator busked is usually what was meant. A Look is the opposite case — see
   * the Look record's own `targets`, and `OUT_OF_SCOPE`.
   */
  targets?: CueTarget[]
  /**
   * Record the scenery the programmer holds too (scenery-programmer plan D7) — a change row for each
   * held piece the cue would not show anyway. The desk defaults it on; neither the mask nor
   * `targets` narrows it, since scenery is addressed by element, never by the selection.
   */
  scenery?: boolean
  /**
   * Record the held tempos into the cue's *Tempo on GO* (fx-speed plan D10). The desk defaults it
   * on; `false` leaves the cue's tempos as they are. Neither the mask nor `targets` narrows it.
   */
  tempo?: boolean
}

export interface RecordResponse {
  cue: Cue
  created: boolean
  assignmentsWritten: number
  assignmentsRemoved: number
  groupRowsEmitted: number
  /** Ad-hoc FX written; the Look and palette layers are `layersWritten`. */
  fxWritten: number
  layersWritten?: number
  preserved: ProgrammerPreservedCounts
  republishedLive: boolean
  skipped: ProgrammerSkip[]
  warnings: string[]
  /** Scenery change rows written into the cue. Absent from a desk before scenery-programmer session 3. */
  sceneryWritten?: number
  /** Scenery change rows deleted (REMOVE). */
  sceneryRemoved?: number
  /** Held pieces left out because the cue already shows them there. */
  sceneryAlreadyTracked?: number
  /** Tempo on GO rows written or replaced. Absent from a desk before fx-speed session 2. */
  tempoWritten?: number
  /** Tempo on GO rows a Remove deleted. */
  tempoRemoved?: number
}

// ── Record into a Look ──────────────────────────────────────────────────────

export interface RecordLookRequest {
  projectId: number
  /** CREATE mints a new Look; the other three need [lookId]. */
  mode: RecordMode
  lookId?: number
  name?: string
  notes?: string
  source?: RecordSource
  /**
   * Which attribute families to record. Explicit because a Look has **no type to imply it**:
   * nothing about the destination says "this is a colour record", so the operator's mask is the
   * only statement of intent there is.
   */
  mask?: AttributeFamily[]
  /**
   * The operator's selection. Groups are expanded server-side.
   *
   * Strongly recommended rather than optional in practice: a Look recorded from the whole
   * programmer captures every head the programmer happens to hold, which is almost never what
   * "Warm Amber" is meant to mean.
   */
  targets?: CueTarget[]
  /**
   * Running programmer-band effects to fold into the Look, by `ActiveFx.id`.
   *
   * **Explicit ids, not an `includeFx` flag** — unlike `RecordRequest`. Which effects belong in a
   * Look is a per-effect judgement ("the colour chase is the look; the tilt sine was me looking at
   * it"), and a boolean cannot say that.
   *
   * A ticked effect is **moved**: the server removes it from the programmer band, because a layer
   * applying this Look runs it and two copies would beat against each other — under `asLayer` the
   * new layer takes the very instance over. An unticked effect **keeps running** — leaving one out of a Look is not the same as
   * stopping it, which is exactly why these are checkboxes.
   *
   * Timing does not travel: `LookFx` has no delay/interval fields, so a busked "fire after 3s"
   * becomes the *layer's* delay rather than something baked into the Look.
   */
  fxIds?: number[]
  /**
   * Record the scenery the programmer holds too (scenery-programmer plan D7, D10): every held state,
   * since a Look asserts rather than tracks. Defaults on at the desk.
   */
  scenery?: boolean
  /**
   * Point the include target at the Look written, as Record into a cue does. Defaults on at the
   * desk; `asLayer` implies false, since the Look is then a layer of whatever is loaded.
   */
  retarget?: boolean
  /**
   * Use the new Look here as a programmer layer, in the same call: on top of the stack, what it
   * recorded out of Local, the ticked FX running on as the layer's, the held scenery it took handed
   * to it. CREATE only (400 otherwise); nothing in the programmer changes when the write fails.
   */
  asLayer?: boolean
}

export interface RecordLookResponse {
  look: LookDetails
  created: boolean
  rowsWritten: number
  rowsRemoved: number
  groupRowsEmitted: number
  /** Programmer-band effects folded in, and so removed from the band. */
  fxWritten?: number
  skipped: ProgrammerSkip[]
  /** Set when the Look was already live: what the re-resolve moved. */
  programmerKeysRefreshed: number
  cuesRepublished: number[]
  /** Scenery rows written into the Look. */
  sceneryWritten?: number
  /** Scenery rows deleted from the Look (REMOVE). */
  sceneryRemoved?: number
  /** The programmer layer it went on as, under `asLayer`. */
  layerId?: number | null
  /** Programmer values released from Local to that layer. */
  keysReleased?: number
  /** What it did to the cues using the Look, where it wrote into one that was there. */
  impact?: LookImpact | null
  /** Taken-over FX that now apply under a Local FX they were over (a layer's FX apply under every one). */
  warnings?: string[]
}

export interface IncludeRequest {
  projectId: number
  /** Exactly one of `cueId` / `lookId`. The backend 400s on both or neither. */
  cueId?: number
  /** The stack entry a cue was included from, when it was included from one. */
  entryId?: number
  lookId?: number
  mask?: AttributeFamily[]
  includeFx?: boolean
  fadeMs?: number
}

export interface IncludeResponse {
  /**
   * A `PALETTE` arm stood here on the grounds that the backend one still existed. It does not:
   * `ProgrammerIncludeResponse` is constructed at exactly two sites, one per kind, and the
   * `IncludedTarget.Kind` enum behind them has only `CUE` and `LOOK`.
   */
  kind: 'CUE' | 'LOOK'
  /** Null unless a cue was included. */
  cueId?: number
  cueStackId?: number
  lookId?: number
  /**
   * The cue's *or* the Look's name — `name` rather than `cueName` because it is now either, and a
   * field called `cueName` holding a Look name is a lie. Named the same on the wire.
   */
  name: string
  entriesWritten: number
  /** MagicQ's "Select Heads on Include" — the sheet selects these. */
  fixtureKeys: string[]
  groupKeys: string[]
  fxSpawned: number
  fxAlreadyRunning: number
  fxTimedSkipped: number
  lastIncluded?: IncludedTarget | null
  skipped: ProgrammerSkip[]
  warnings: string[]
  /** The source's own scenery rows now held in the programmer (scenery-programmer plan D8). */
  sceneryIncluded?: number
  /** The cue's Tempo on GO now held in the programmer (fx-speed plan D10). */
  tempoIncluded?: number
}

/** One (fixture, property) the programmer is currently overriding. */
export interface ChecklistKey {
  targetKey: string
  attribute: string
  currentValue: string
  cueValue?: string
  /** The cue drives this through an effect, so a written assignment would be masked on GO. */
  viaFx: boolean
}

export interface ChecklistCue {
  cueId: number
  cueNumber?: string
  /** True when `cueNumber` was derived from position rather than typed — rendered dimmed. */
  cueNumberAuto: boolean
  cueName: string
  isActive: boolean
  keyCount: number
  viaFxKeyCount: number
  sample: ChecklistKey[]
}

export interface ChecklistStack {
  cueStackId?: number
  cueStackName?: string
  isActive: boolean
  cues: ChecklistCue[]
}

export interface UpdateChecklist {
  stacks: ChecklistStack[]
  /** Keys with no cue underneath — programmer over baseline. Offer "record a new cue". */
  unattributed: ChecklistKey[]
  totalKeys: number
}

export interface UpdateRequest {
  projectId: number
  /** Cue ids to write (Mode B). Omit for Mode A, or for the checklist when nothing is included. */
  targets?: number[]
  mask?: AttributeFamily[]
  /** Fetch the checklist without writing, even when an include target exists. */
  preview?: boolean
  includeFx?: boolean
}

export interface UpdateResult {
  cueId: number
  cueStackId?: number
  cueName: string
  assignmentsWritten: number
  /** Ad-hoc FX written; the Look and palette layers are `layersWritten`. */
  fxWritten: number
  layersWritten?: number
  republishedLive: boolean
  /** Scenery change rows written back (Mode A only). */
  sceneryWritten?: number
  /** Tempo on GO rows written back. */
  tempoWritten?: number
  /** Rows deleted because the value Include staged from them was cleared (Mode A only). Absent from an older desk. */
  assignmentsRemoved?: number
}

/**
 * Mode A written back into a **Look** rather than a cue.
 *
 * A separate field from `results` rather than a nullable `cueId` on `UpdateResult`, matching the
 * backend: everything that already reads `results` for cue counts keeps working untouched.
 */
export interface LookUpdateResult {
  lookId: number
  lookName: string
  rowsWritten: number
  /** Rows deleted because the value Include staged from them was cleared. Absent from an older desk. */
  rowsRemoved?: number
  /** What it did to the cues using the Look. */
  impact?: LookImpact | null
  /** The Look's included effects changed since Include, written back onto them. Absent from an older desk. */
  fxWritten?: number
  /** Scenery rows written back into the Look. */
  sceneryWritten?: number
  /** What the re-resolve moved: the live consumers of the Look. */
  programmerKeysRefreshed: number
  cuesRepublished: number[]
}

export interface UpdateResponse {
  applied: boolean
  mode: 'A' | 'B' | 'CHECKLIST'
  results: UpdateResult[]
  /** Set when Mode A's include target was a Look. Mode B is cue-only, by design. */
  lookResult?: LookUpdateResult
  /** On a preview with a Look included: what writing it would do to the cues using it. */
  lookImpact?: LookImpact | null
  checklist?: UpdateChecklist
  skipped: ProgrammerSkip[]
  warnings: string[]
}

// `POST /programmer/make-hard` and its request/response pair stood here. The route replaced the
// programmer's `ref:` slots with the literals they resolved to; the grammar retired in session 4, so
// there is no longer such a slot to harden. Detaching a *cue* from the library is
// `POST /{projectId}/cues/{cueId}/flatten`.

/**
 * Update's 409 body: the cue or Look Include staged has been deleted since.
 *
 * A one-arm union rather than a bare string, because it is the *narrowed* remains of three. There
 * was `INCLUDE_TARGET_READ_ONLY`, for a Look target Update could not write back to — both halves
 * of that guard went when the write-back path stopped leading into the retired palette tables, and
 * it was never handled here, only declared. And there was `CUE_EDIT_SESSION_OPEN`, the one
 * recoverable arm, which both Record and Update offered a "do it anyway" for: backend sweep item
 * D1 retired the `cueEdit.*` sessions, so nothing can hold one and no request can be refused for
 * it. Record now has no conflict path at all.
 */
export interface ProgrammerConflict {
  error: string
  code: 'INCLUDE_TARGET_GONE'
  cueId?: number
}

// ── Spread ──────────────────────────────────────────────────────────────────

/** Titan's four fan shapes, as `fx/FanPlan.kt` names them. */
export type SpreadCurve = 'LINE' | 'MIRROR' | 'ARROW' | 'MIRROR_OUT'

/**
 * A `SpreadOrder` name the desk resolves through `byName`: `NORMAL` is rig order
 * (`state/BuskRigOrder.kt`) — or, for a spread whose one target is a group, that group's member
 * order (venue-visit plan S7) — `REVERSE` the other way, `CENTRE_OUT` folds the two ends together,
 * `RANDOM` is a permutation seeded from the request. The strategy has more names (`CENTRE_IN`,
 * `PING_PONG`, `POSITIONAL`, `UNIFIED`); the Spread tab offers these four, and
 * `lib/spreadIntent.ts` says which of the design's labels has no desk order yet.
 */
export type SpreadOrder = 'NORMAL' | 'REVERSE' | 'CENTRE_OUT' | 'RANDOM'

/** Whether a multi-head fixture is one step or each of its cells is. */
export type SpreadOver = 'HEADS' | 'CELLS'

/**
 * `POST /projects/{id}/programmer/fan` — a mirror of lighting7's `FanRequest`
 * (`routes/programmerFan.kt`). `from` and `to` are serialised `PaletteIntent`s of the
 * property's shape, or `pal:{uuid}` for a colour; the desk interpolates in the intent's own space
 * and resolves one literal per head, so nothing here is a value (busk-further plan D9).
 */
export interface SpreadRequest {
  projectId: number
  targets: CueTarget[]
  /** The selection's attribute mask; absent is every attribute. */
  families?: AttributeFamily[]
  /** A `PaletteAttribute` name — `rgbColour`, `dimmer`, `position`, `white` … */
  attribute: string
  /** The two endpoint intents; absent on a fan, which has none. */
  from?: string
  to?: string
  curve?: SpreadCurve
  order?: SpreadOrder
  runs?: number
  over?: SpreadOver
  fadeMs?: number
  /** For `order = RANDOM`. */
  seed?: number
  /**
   * `false` resolves and answers without writing — the programmer's focused-Look-layer arm, which
   * lands `written[]` in the layer's draft (editor-kit plan D6). **Present only when false**: the
   * desk's REST Json refuses an unknown key, so a desk mid-upgrade would 400 every Local spread
   * that carried `write: true` (plan §6). `SpreadPanel.spreadRequestOf` is the one builder.
   */
  write?: boolean
  /**
   * `ABOUT` is the Fan's *About each position* (venue-visit plan S12, terminology plan D6), Position
   * only: an amount around each head's own position. Absent is `BETWEEN`, from → to — and absent
   * whenever it is, for `write`'s reason.
   */
  mode?: 'ABOUT'
  /**
   * `ABOUT`: the outer heads' offset per axis — `pan` and `tilt` in centre steps, or `x` (towards SL)
   * and `y` (upstage) in stage metres, a stage fan; never both. An absent axis is not fanned.
   */
  fan?: { pan?: number; tilt?: number; x?: number; y?: number }
  /**
   * `ABOUT`: where each head starts, a `"pan,tilt"` literal — the desk's own `base` answer sent back
   * for the rest of the gesture, or the row being edited. A head absent here is read by the desk.
   */
  base?: SpreadBase[]
  /** A stage fan: the previous answer's `near`, so each head stays on the side it is on. */
  near?: AimNear[]
}

/** One head's starting position for a fan: the head, its `"pan,tilt"` literal and, on a stage fan, its fine bytes. */
export interface SpreadBase {
  target: CueTarget
  value: string
  panFine?: number
  tiltFine?: number
}

/**
 * One head's literal: the head, the property it actually landed on, and the **value it got** in
 * the Look row grammar (`"0".."255"`, `"#rrggbb;w128"`, `"pan,tilt"`) — `parseProgrammerValue`
 * reads it. It carried the interpolated intent until the editor kit's session 3; a desk that still
 * answers one is told apart by parsing, and the Look-layer arm refuses rather than landing it.
 */
export interface SpreadWrite {
  target: CueTarget
  attribute: string
  value: string
}

export interface SpreadSkip {
  target: CueTarget
  reason: string
}

/**
 * The desk's answer: what it wrote, in the order it used (rig order), and what it could not.
 * Every list is optional on this side because the server omits a defaulted empty collection
 * (`encodeDefaults = false`), the `PaletteSummary.rows` rule.
 */
export interface SpreadResponse {
  written?: SpreadWrite[]
  skipped?: SpreadSkip[]
  /** The property's family, when the mask kept it out — then nothing was written. */
  skippedFamilies?: string[]
  /** `ABOUT`: where each head started — the gesture's anchor, sent back with the next request. */
  base?: SpreadBase[]
  /** `ABOUT`: the heads the fan took past the end of their travel, held at it. */
  clamped?: CueTarget[]
  /** A stage fan: each moved head's pan and tilt in travel degrees, sent back as the next request's `near`. */
  near?: AimNear[]
}

/**
 * `POST /projects/{id}/programmer/aim` — a mirror of lighting7's `AimRequest`
 * (`routes/programmerAim.kt`): point moving heads at a spot on the stage. The point is metres in
 * stage coordinates (x audience-right, y upstage, z up); the desk works out each head's pan and
 * tilt from its placement, mount and travel, and writes them (fine channels too) into the
 * programmer as Local entries.
 */
export interface AimRequest {
  projectId: number
  targets: CueTarget[]
  /** The point; absent on a jog, which moves landing points instead. */
  x?: number
  y?: number
  z?: number
  fadeMs?: number
  /**
   * `JOG` is the stage-relative jog: every head's landing point on the working plane moved by
   * [dx], [dy] metres (+x audience-right — stage left — and +y upstage), each head solved on the
   * desk nearest where it is. Absent is a point aim — and absent whenever it is, as `write` below.
   */
  mode?: 'JOG'
  dx?: number
  dy?: number
  /** `JOG`: the working plane's height in metres; absent is head height. */
  planeZ?: number
  /** `JOG`: where each head starts — the desk's own `base` sent back, or the row being edited. */
  base?: AimBase[]
  /**
   * Which of each head's solutions to take. `JOG`: the previous step's answer, so each head's solve
   * stays on the side it is on. A point aim also takes `'zero'` (absent: nearest each axis's centre),
   * `'current'` (nearest where the head points now) or one pan and tilt in travel degrees for every
   * head. The client sends none of the point forms.
   */
  near?: AimNear[] | 'zero' | 'current' | { panDeg: number; tiltDeg: number }
  /** A point aim: the side of its zero each head's tilt may take; absent is either. Unsent. */
  tiltSide?: 'POSITIVE' | 'NEGATIVE' | 'EITHER'
  /** `JOG`: the groups the heads were picked from, so each head writes with its group as its source. */
  groups?: string[]
  /**
   * `false` answers without writing, for a host holding a draft. **Present only when false**, for
   * `SpreadRequest.write`'s reason.
   */
  write?: false
}

/** A jogged head's starting position: its `"pan,tilt"` literal and, where it has them, its fine bytes. */
export interface AimBase {
  target: CueTarget
  value: string
  panFine?: number | null
  tiltFine?: number | null
}

/** A head's pan and tilt in travel degrees — an [AimWrite]'s, sent back as a jog's `near`. */
export interface AimNear {
  target: CueTarget
  panDeg: number
  tiltDeg: number
}

/** One head's aim: its `"pan,tilt"` literal and the travel degrees it came from. */
export interface AimWrite {
  target: CueTarget
  value: string
  panDeg: number
  tiltDeg: number
}

/** One solution a point aim could have taken for a head: travel degrees to a hundredth. */
export interface AimCandidate {
  panDeg: number
  tiltDeg: number
  position: string
  panFine?: number | null
  tiltFine?: number | null
  chosen?: boolean
}

/** What the desk aimed and what it could not, by name. Lists are omitted when empty. */
export interface AimResponse {
  written?: AimWrite[]
  skipped?: SpreadSkip[]
  /** `JOG`: where each head started — the gesture's anchor, sent back with the next request. */
  base?: AimBase[]
  /** A point aim: every solution in reach for each aimed head, the chosen one first. */
  solutions?: { target: CueTarget; solutions: AimCandidate[] }[]
}

/**
 * `POST /projects/{id}/programmer/focus` — *Focus here* (fixture-optics plan D11), a mirror of
 * lighting7's `FocusRequest` (`routes/programmerFocus.kt`): focus heads on a point on the stage. The
 * desk measures each head's distance to it from where it hangs and solves its focus channel's
 * declared range for that distance, writing the level into the programmer as a Local entry.
 * `write: false` answers without writing.
 */
export interface FocusRequest {
  projectId: number
  targets: CueTarget[]
  point: { x: number; y: number; z: number }
  fadeMs?: number
  write?: boolean
}

/** One head's focus: its focus slider's DMX literal and the distance it was solved for, metres. */
export interface FocusWrite {
  target: CueTarget
  value: string
  distanceM: number
}

/** What the desk focused and what it could not, by name. Lists are omitted when empty. */
export interface FocusResponse {
  written?: FocusWrite[]
  skipped?: SpreadSkip[]
}

export const programmerOpsApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    recordProgrammer: build.mutation<RecordResponse, RecordRequest>({
      query: ({ projectId, ...body }) => ({
        url: 'programmer/record',
        method: 'POST',
        body: { ...body, projectId: String(projectId) },
      }),
      // Guarded on the result: nothing was written on a failure, so refetching the whole cue
      // list behind the sheet would be pure churn.
      invalidatesTags: (result, _error, { projectId, cueId }) =>
        result == null
          ? []
          : [
              { type: 'CueList', id: projectId },
              ...(cueId ? [{ type: 'Cue' as const, id: cueId }] : []),
              'CueList',
              // A CREATE changes stack membership, and a scenery row the stack list's
              // `CueStackCueEntry.scenery` (the cue table's column, the Prompt Book's glyph).
              ...(result.created || (result.sceneryWritten ?? 0) + (result.sceneryRemoved ?? 0) > 0
                ? (['CueStackList'] as const)
                : []),
              // A scenery row moves what every later cue in the stack *tracks*, so — as
              // `setCueScenery` does — every cue entry, not just this one (scenery-programmer D7).
              ...((result.sceneryWritten ?? 0) + (result.sceneryRemoved ?? 0) > 0 ? (['Cue'] as const) : []),
            ],
    }),

    /**
     * `POST /programmer/record-look` — the gesture that creates a **bound** Look, which nothing
     * could do while the only record destination was the retired palette tables.
     *
     * Invalidating the cue tags is not defensive: writing a Look's contents ends in a republish, so
     * re-recording one that cues already layer moves them immediately, and their read is stale.
     */
    recordLook: build.mutation<RecordLookResponse, RecordLookRequest>({
      query: ({ projectId, ...body }) => ({
        url: 'programmer/record-look',
        method: 'POST',
        body: { ...body, projectId: String(projectId) },
      }),
      invalidatesTags: (result) =>
        result == null
          ? []
          : [
              'LookList',
              { type: 'Look' as const, id: result.look.id },
              // A Look's rows resolve per fixture, so the fixture and group reads carry them.
              'Fixture',
              'GroupList',
              ...(result.cuesRepublished.length > 0
                ? ([
                    'CueList' as const,
                    ...result.cuesRepublished.map((id) => ({ type: 'Cue' as const, id })),
                  ])
                : []),
            ],
    }),

    /** What [recordLook] with this body would do to the cues using the Look. It writes nothing. */
    recordLookImpact: build.mutation<LookImpact, RecordLookRequest>({
      query: ({ projectId, ...body }) => ({
        url: 'programmer/record-look/impact',
        method: 'POST',
        body: { ...body, projectId: String(projectId) },
      }),
    }),

    /**
     * Named `includeIntoProgrammer`, not `includeCue`: the same route also loads a Look's bound
     * rows, and `ProgrammerStore.lastIncludedTarget` is single-valued so the two could not have
     * been separate endpoints anyway.
     */
    includeIntoProgrammer: build.mutation<IncludeResponse, IncludeRequest>({
      query: ({ projectId, ...body }) => ({
        url: 'programmer/include',
        method: 'POST',
        body: { ...body, projectId: String(projectId) },
      }),
      // Include spawns programmer-band FX, which the FX sheet and the Clear button count.
      invalidatesTags: ['FixtureFx'],
    }),

    updateProgrammer: build.mutation<UpdateResponse, UpdateRequest>({
      query: ({ projectId, ...body }) => ({
        url: 'programmer/update',
        method: 'POST',
        body: { ...body, projectId: String(projectId) },
      }),
      // A checklist fetch writes nothing, so it must not invalidate — the dialog opens with
      // one, and a refetch storm behind an open dialog is pure churn.
      invalidatesTags: (result, _error, { projectId }) =>
        result?.applied
          ? [
              { type: 'CueList', id: projectId },
              'CueList',
              // Scenery written back moves what later cues track: every cue entry, as a Record's —
              // and the stack list's `CueStackCueEntry.scenery`.
              ...(result.results.some((r) => (r.sceneryWritten ?? 0) > 0) ? (['Cue', 'CueStackList'] as const) : []),
            ]
          : [],
    }),

    /**
     * `POST /projects/{id}/programmer/fan` — spread, resolved on the desk (busk-further plan D9).
     *
     * A REST mutation for this file's reason: the tab reads the **structured reply** — the desk's
     * `skippedFamilies`, toasted in the press's vocabulary (a preview strip read `written[]` too,
     * until 2026-09-21) — and the programmer WS channel has no reply to read.
     * It invalidates nothing — a write lands as an ordinary Local entry and rides
     * `programmer.entryChanged`, which is how the rig tiles and the grid already learn of it; and
     * a `write: false` request lands nothing at all — its `written[]` is the programmer's to put
     * in the focused Look layer's draft (editor-kit plan D6).
     *
     * **Not** in `SILENT_ENDPOINTS`: the two 400s (`FAN_INVALID`, `FAN_NEEDS_SELECTION`) are
     * toasted by `errorToastMiddleware` under the endpoint's own id, so a Live gesture that keeps
     * failing replaces one toast rather than stacking twenty. The tab pre-empts the second with its
     * own sentence and never sends under an empty selection.
     */
    spread: build.mutation<SpreadResponse, SpreadRequest>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/programmer/fan`,
        method: 'POST',
        body,
      }),
    }),

    /**
     * `POST /projects/{id}/programmer/aim` — aim at a point, resolved on the desk. A REST mutation
     * for the spread's reason: the Stage view reads the structured reply (what was skipped and
     * why). It invalidates nothing — the writes ride `programmer.entryChanged` like any Local edit.
     * Not silent: `AIM_INVALID` / `AIM_NEEDS_SELECTION` toast under the endpoint's own id.
     */
    aim: build.mutation<AimResponse, AimRequest>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/programmer/aim`,
        method: 'POST',
        body,
      }),
    }),

    /**
     * `POST /projects/{id}/programmer/focus` — *Focus here*, resolved on the desk, as aim is: the
     * writes ride `programmer.entryChanged`, and `FOCUS_INVALID` / `FOCUS_NEEDS_SELECTION` toast
     * under the endpoint's own id.
     */
    focusHere: build.mutation<FocusResponse, FocusRequest>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/programmer/focus`,
        method: 'POST',
        body,
      }),
    }),
  }),
  overrideExisting: false,
})

export const {
  useRecordProgrammerMutation,
  useRecordLookMutation,
  useRecordLookImpactMutation,
  useIncludeIntoProgrammerMutation,
  useUpdateProgrammerMutation,
  useSpreadMutation,
  useAimMutation,
  useFocusHereMutation,
} = programmerOpsApi
