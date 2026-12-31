import type { CueStackCueEntry, StackMoveInDarkPlan } from './cueStacksApi'
import type { Cue, CueAdHocFx, CueCookedResponse, CueTarget, TransitionKind, TransitionLane } from './cuesApi'
import type { SceneryState } from './sceneryApi'

/**
 * `GET /projects/{id}/cue-stacks/{sid}/timeline` (lighting7 stack-timeline plan §3.5): every entry
 * of a stack in list order, markers included, with each cue's stored layers, ad-hoc effects,
 * scenery and tracked scenery. The grid is derived from it on the client (`lib/stackTimeline/`);
 * names, fade, follow, numbers and live state are the stack list's and the run frames'.
 */
export interface StackTimeline {
  stackId: number
  /** The desk's saved revision the read holds at least (`X-Saved-Revision`); absent from an older desk. */
  revision?: number
  entries: TimelineEntry[]
}

export interface TimelineEntry {
  entryId: number
  kind: 'CUE' | 'MARKER'
  /** A marker's label. */
  label?: string | null
  cueId?: number | null
  /** In layer order, bottom first; each layer carries its rank, which counts a layer whose source is gone. */
  layers: TimelineLayer[]
  fx: TimelineFx[]
  scenery: TimelineScenery[]
  trackedScenery: TimelineTrackedScenery[]
}

export interface TimelineLayer {
  id: number
  source: { kind: 'LOOK' | 'PALETTE'; id: number; uuid: string; name: string; families: string[] }
  targets: CueTarget[]
  /** The fixture keys the layer reaches: its targets with groups expanded, else its source's own. */
  heads: string[]
  sortOrder: number
  /** Its place in the cue's layer order, from 1 at the bottom; absent from an older desk, which ranks by place in `layers`. */
  rank?: number
  enabled: boolean
  amount: number
  blendMode: string
  attributeMask: string | null
  stomp: boolean
  /** Fires on a delay, an interval or a random window rather than at the GO. */
  timed: boolean
  delayMs?: number | null
  intervalMs?: number | null
  randomWindowMs?: number | null
  speedMasterUuid: string | null
  rateSpeedMasterUuid: string | null
  /**
   * A value palette's reference rows in the cue, drawn as one row per palette (lighting7
   * palette-references plan D13), not a stored layer: it has no settings to write. Absent from an
   * older desk.
   */
  reference?: boolean
}

export interface TimelineFx {
  id: number
  uuid: string
  /** The run key: rows of neighbouring cues that share one draw as one run (D7). */
  runUuid: string | null
  fxType: string
  attribute: string | null
  targetType: string
  targetKey: string
  family: string | null
  heads: string[]
  /** What a GO compares to hand a run on unchanged; a change inside a run is an edit in place (◆). */
  settings: Record<string, unknown>
}

export interface TimelineScenery {
  elementUuid: string
  state: SceneryState
  transitionMs: number | null
}

/** A state the cue shows without setting it; `fromCueId` null tracks from the stack's set. */
export interface TimelineTrackedScenery {
  elementUuid: string
  state: SceneryState
  fromCueId: number | null
}

/** A Look or a palette, as a timeline edit names one. */
export interface TimelineSourceRef {
  kind: 'LOOK' | 'PALETTE'
  id: number
}

/** A Look or palette column's cell: its record, on one target, or on none for its own heads. */
export interface TimelineCellRef {
  source: TimelineSourceRef
  target?: CueTarget | null
}

/** A layer's fields as the cue editor's Looks tab writes them; a field left out is kept. */
export interface TimelineLayerFields {
  enabled?: boolean
  amount?: number
  blendMode?: string
  /** `AttributeFamily` names joined by commas, or null for every attribute. */
  attributeMask?: string | null
  stomp?: boolean
  delayMs?: number | null
  intervalMs?: number | null
  randomWindowMs?: number | null
  speedMasterUuid?: string | null
  rateSpeedMasterUuid?: string | null
}

/** A cue's layers, effects, scenery, own rows and transition as the desk answered them, sent back verbatim to undo. */
export interface TimelineCueSnapshot {
  cueId: number
  layers: Record<string, unknown>[]
  adHocFx: Record<string, unknown>[]
  scenery: Record<string, unknown>[]
  /** The cue's own rows, which a value palette's press writes; absent from an older desk. */
  attributeAssignments?: Record<string, unknown>[]
  /** The cue's transition lanes; absent from an older desk. */
  transition?: Record<string, unknown>[]
  /** The cue's fade, null for a snap; absent from an older desk. */
  fadeDurationMs?: number | null
  /** Absent from an older desk. */
  fadeCurve?: string
}

/** A rig cell as a state copy names it: a cue, and the fixture, head or group (lighting7 timeline-rig plan §3.3). */
export interface TimelineStateRef {
  cueId: number
  target: CueTarget
}

/**
 * One op of `POST …/cue-stacks/{sid}/timeline/edit` (lighting7 stack-timeline plan §3.6). A batch
 * runs in one transaction, each op over the state the one before left; nothing reaches the stage.
 */
export type TimelineEditOp =
  | { op: 'layerOn'; cueId: number; source: TimelineSourceRef; target?: CueTarget | null; settingsFrom?: number | null }
  | { op: 'layerOff'; cueId: number; source: TimelineSourceRef; target?: CueTarget | null }
  /**
   * The cue editor's press (`POST …/cues/{id}/layers/press`) as an op: a toggle onto [targets], its
   * mask judged against [families]; a Look's are not read. Its arm comes back in `presses`.
   */
  | { op: 'layerPress'; cueId: number; source: TimelineSourceRef; targets?: CueTarget[]; families?: string[] }
  /**
   * One layer's fields: by [layerId], or the top layer filling [cell] as the batch has the cue then.
   * [settingsFrom] — a layer of any cue of the project — lends its amount, blend, mask, stomp and
   * timing (*Paste settings*, timeline-rig plan §3.5); [fields] go over them.
   */
  | { op: 'layerSettings'; cueId: number; layerId?: number; cell?: TimelineCellRef; fields?: TimelineLayerFields; settingsFrom?: number }
  | { op: 'replace'; cueIds: number[]; from: TimelineCellRef; to: TimelineCellRef; keepSettings: boolean }
  /**
   * An effect row of any cue of the project copied into a cue, joining its run; [target] puts it on
   * another fixture, group or selection, and [newRun] keeps it on its own, each with a fresh run key.
   * [effect] in place of [fromFxUuid] is a fresh effect, as the FX picker stores one: on top in no
   * run, or over the one already in its column.
   */
  | {
      op: 'fxOn'
      cueId: number
      fromFxUuid?: string
      effect?: CueAdHocFx
      target?: { type: string; key: string } | null
      newRun?: boolean
    }
  | { op: 'fxOff'; cueId: number; fxUuid: string }
  | { op: 'breakRun'; cueId: number; fxUuid: string; entryId?: number | null }
  | { op: 'joinRun'; cueId: number; fxUuid: string; entryId?: number | null }
  /** A scenery change: [state], or the stored change [from] names in any cue of the project, onto an element of its kind. */
  | {
      op: 'scenerySet'
      cueId: number
      elementUuid: string
      state?: SceneryState
      transitionMs?: number | null
      from?: { cueId: number; elementUuid: string }
    }
  | { op: 'sceneryClear'; cueId: number; elementUuid: string }
  | ({ op: 'restore' } & TimelineCueSnapshot)
  /**
   * The state [from] lands made [to]'s with the fewest own rows, onto the same fixture type, and the
   * FX on exactly the target with it (timeline-rig plan §3.3). [from]'s cue may be any cue of the
   * project; [families] narrows it, all by default.
   */
  | { op: 'stateCopy'; from: TimelineStateRef; to: TimelineStateRef; families?: string[] | null }
  /** A fixture's or group's own row in a cue written, replaced, or — `value: null` — taken away (§3.4). */
  | { op: 'stateSet'; cueId: number; target: CueTarget; attribute: string; value: string | null }
  /** The target's own rows in a cue taken away for [families], all by default (*Clear own rows*). */
  | { op: 'stateClear'; cueId: number; target: CueTarget; families?: string[] | null }

/** A lane and the fields of it to write, null to clear one. */
export type TransitionLaneEdit = Pick<TransitionLane, 'startMs' | 'timeMs' | 'curve' | 'settingsAt' | 'perHeadMs' | 'order' | 'colourPath'> & { kind: TransitionKind; target?: CueTarget }

/** A ready-made set of lanes, which the desk works out over the cue's fade. */
export type TransitionShape = 'LEAD_WITH_POSITION' | 'OUT_THEN_IN' | 'COLOUR_LAST' | 'ROLL_ACROSS_HEADS'

/**
 * An edit of cues' transitions, which no cell of the Timeline makes. A lane of `transitionSet` is
 * written field by field, null clearing one. `transitionStretch` scales every lane and the fade so that going from
 * [fromEntryId], else the entry above, takes [toMs]. `transitionShape` puts a shape's lanes in place of the cue's, and
 * `transitionCopy` gives any cues of the project one's lanes, fade and curve.
 */
export type TransitionEditOp =
  | { op: 'transitionSet'; cueId: number; lanes: TransitionLaneEdit[]; entryId?: number; fromEntryId?: number | null }
  | { op: 'transitionClear'; cueId: number; kind?: TransitionKind; target?: CueTarget; entryId?: number; fromEntryId?: number | null }
  | { op: 'transitionStretch'; cueId: number; toMs: number; entryId?: number; fromEntryId?: number | null }
  | { op: 'transitionShape'; cueId: number; shape: TransitionShape; entryId?: number; fromEntryId?: number | null }
  | { op: 'transitionCopy'; fromCueId: number; cueIds: number[] }

/** What one `stateCopy` did, for its toast. */
export interface TimelineStateOutcome {
  /** The op's index in the batch. */
  op: number
  /** Own rows and FX written, and removed. */
  written: number
  removed: number
  /** A family the source sets nothing for that still arrives here, and from where. */
  kept: { family: TimelineRigFamilyName; source: { kind: string; name?: string | null } }[]
  /** An FX reaching the source through a group, a selection or a Look: not copied (D12). */
  notCopied: { fxType: string; attribute?: string | null; over: string; via?: string | null }[]
}

/** A refused batch: every problem, by its op's index. */
export interface TimelineEditRefusal {
  error: string
  code: string
  problems: { op: number; message: string }[]
}

export interface TimelineEditResponse {
  /** The cues the batch changed. */
  changed: number[]
  /** Each press's knock-on: another record taken off the pressed targets in that cue (D5). */
  released: { cueId: number; source: { kind: string; id: number; uuid: string; name: string }; targets: CueTarget[] }[]
  /** Each changed cue as the batch found it, which a `restore` op puts back. */
  before: TimelineCueSnapshot[]
  /** The live cues marked edited since GO. */
  edited: number[]
  /** Each `stateCopy`'s outcome, by its op's index. */
  states?: TimelineStateOutcome[]
  /** Each `layerPress`'s arm, and a value palette's heads left out (palette-references plan D14). */
  presses?: { op: number; action: 'applied' | 'removed'; omitted?: string[]; notCovered?: string[] }[]
  /** On a dry run, how long each transition its ops name would take. */
  transitions?: { cueId: number; entryId: number; fromEntryId?: number | null; lengthMs: number }[]
  /** What the changed cues hold now; absent for a dry run, a batch that changed nothing, and where the desk could not read it back. */
  after?: StackCues | null
}

/**
 * What the reads a stack is drawn from would answer now for some of its cues, as `timeline/edit` and
 * `GET …/timeline/cues` both send it. [entries] is every entry where scenery moved, which tracks down
 * the stack.
 */
export interface StackCues {
  /** The stack list's rows of the cues. */
  rows: CueStackCueEntry[]
  /** Those of other cues whose transition starts from one of them; absent from an older desk. */
  rowsBelow?: CueStackCueEntry[]
  entries: TimelineEntry[]
  /** Their rig cells. */
  rigEntries: TimelineRigEntry[]
  /** The whole Move in dark plan. */
  moveInDark: StackMoveInDarkPlan
  /** Those of the cues asked for whole, by no one place of theirs. */
  cues?: { cue: Cue; cooked?: CueCookedResponse | null }[]
}

/**
 * A stack's stored Timeline rig column (lighting7 timeline-rig plan §3.1), as
 * `GET/PUT …/cue-stacks/{sid}/timeline/rig-columns` answers it: a fixture or a group, in the
 * operator's order.
 */
export interface TimelineRigColumnRef {
  id: string
  targetType: 'fixture' | 'group'
  /** A fixture's key or a group's name. */
  targetKey: string
  name: string
  showHeads: boolean
  /** The show hides the venue record it names: kept, drawing no cells. */
  hidden: boolean
}

export interface TimelineRigColumns {
  stackId: number
  columns: TimelineRigColumnRef[]
}

/** One column of a write: `id` for a stored column, none for a new one. */
export interface TimelineRigColumnWrite {
  id?: string
  targetType: 'fixture' | 'group'
  targetKey: string
  showHeads: boolean
}

/**
 * `GET …/cue-stacks/{sid}/timeline/rig` (§3.2): each stored column's target and heads, and per cue
 * entry the state each cue lands each target in, cooked by the desk for that cue alone (P3).
 */
export interface TimelineRig {
  stackId: number
  /** False off the current project: the columns draw as headers, and no cue has a cell. */
  rigLoaded: boolean
  columns: TimelineRigColumn[]
  /** Every cue entry in list order, markers left out. */
  entries: TimelineRigEntry[]
  /** As [StackTimeline]'s. */
  revision?: number
}

export interface TimelineRigColumn extends TimelineRigColumnRef {
  typeKey?: string | null
  typeName?: string | null
  /** A multi-head fixture's cells, a single-head fixture itself, a group's members in the show's order. */
  heads: { key: string; name: string; typeKey?: string | null; typeName?: string | null }[]
}

export interface TimelineRigEntry {
  entryId: number
  cueId: number
  /** A column the cue lands nothing on and no FX reaches is absent. */
  cells: TimelineRigCell[]
}

export type TimelineRigFamilyName = 'INTENSITY' | 'COLOUR' | 'POSITION' | 'BEAM'

export interface TimelineRigCell {
  columnId: string
  /** The cue holds a row for exactly this target: a solid cell (D7). */
  own: boolean
  uniform: boolean
  /** A level is set and every head's is 0. */
  dark: boolean
  /** Equal to the cell above's exactly when the two land the same state (D8). */
  signature: string
  families: TimelineRigFamily[]
  /** Each FX reaching a head; `settings` as an FX column's, which the signature folds in, so a speed change is a ◆. */
  fx: { fxType: string; attribute: string | null; exact: boolean; via?: string | null; settings: Record<string, unknown> }[]
  /** With `showHeads`, one per head, in the column's head order. */
  heads: { key: string; level: number | null; colour: string | null; dark: boolean; signature: string }[]
}

export interface TimelineRigFamily {
  family: TimelineRigFamilyName
  signature: string
  uniform: boolean
  own: boolean
  /** `OWN`, `GROUP` (another group's row), `MEMBER` (a member's own row), `LOOK` or `PALETTE`, named. */
  source: { kind: 'OWN' | 'GROUP' | 'MEMBER' | 'LOOK' | 'PALETTE'; name?: string | null }
  /** The palette every value of it is a `pal:` reference to. */
  reference?: string | null
  /** Intensity: the lowest head's level, 0–255, and the highest where they differ. */
  level?: number | null
  levelMax?: number | null
  /** Colour: each distinct head colour, `#rrggbb`. */
  colours: string[]
  /** A wheel slot's name, a position's palette name or `set`, the beam attributes set, by name. */
  label?: string | null
  attributes: string[]
  /** Beam: each control the cue sets with its value in words (*Fog*, *100%*), a fog machine's output first. */
  controls?: { attribute: string; name: string; value: string }[]
}
