// Type definitions for cue stacks API
import type { PreviewScenery, SceneryChange } from './sceneryApi'
import type { MoveInDarkFamily } from './moveInDarkApi'
import type { TransitionKind } from './cuesApi'

export type CueType = 'STANDARD' | 'MARKER'

/**
 * A row in the project's ordered stack list. `STACK` is a runnable cue stack; `SEPARATOR` is a
 * label-only divider between stacks (no cues, not activatable) — it replaces the old show-level
 * marker entries now that the show is simply the project's ordered stacks.
 */
export type StackType = 'STACK' | 'SEPARATOR'

/**
 * One row of a stack's list — an **entry** (lighting7 cue model plan §3.1). A cue entry places a
 * cue: `id` is the cue's, and the entry carries the cue's content summary beside its own place in
 * the stack (position, number, follow). A marker entry is a labelled divider and not a cue (D12):
 * `id` is null, `cueType` is `MARKER` and `name` is its label. Key a row on `entryId`, never on
 * `id` — a marker has none, and the two id spaces overlap.
 */
interface CueStackEntryBase {
  /** The entry's own id: what reorder, standby and go-to name. */
  entryId: number
  /** The entry's uuid, which a GO TO or standby binding names; absent from a desk that predates OSC. */
  uuid?: string
  /** The cue's uuid; null for a marker. */
  cueUuid?: string | null
  name: string
  /** The entry's position in its stack's list, from 0, markers counted. */
  sortOrder: number
  /**
   * How many Look layers the cue carries. This was spelled `presetCount` here long after the
   * server renamed it, so the field the wire actually sends was invisible and the declared one was
   * always `undefined`. Still unconsumed, but it is the count a collapsed cue row wants: a cue
   * built entirely from layers otherwise reads as empty in the Run list.
   */
  layerCount: number
  adHocFxCount: number
  autoAdvance: boolean
  autoAdvanceDelayMs: number | null
  fadeDurationMs: number | null
  /**
   * How long going to this entry from the one above it takes, where the cue's transition lanes give it a time of
   * its own ({@link transitionMsOf}).
   */
  transitionDurationMs?: number | null
  /** With it, when each kind it moves starts and ends: the Fade cell's picture. */
  transitionSpans?: TransitionSpan[]
  fadeCurve: string
  cueNumber: string | null
  /**
   * True when `cueNumber` was derived from the entry's position rather than typed by the operator.
   * Auto numbers move with the entry and are rendered dimmed to mark them as provisional.
   */
  cueNumberAuto: boolean
  notes: string | null
  /**
   * The cue's own scenery changes — what it moves on GO, each on its clock (scenery-programmer plan
   * D13, D14): the cue table's Scenery column, the Prompt Book's margin glyph and its rail cards.
   * Never what the cue only tracks (`CueDetails.trackedScenery`). Optional: an older desk does not
   * send it, and a marker's is always empty.
   */
  scenery?: SceneryChange[]
}

/** When one kind of a cue's changes runs, in ms after the GO. */
export interface TransitionSpan {
  kind: TransitionKind
  startMs: number
  endMs: number
}

/** A cue entry: the row places cue `id`. */
export interface CueStackCueRow extends CueStackEntryBase {
  id: number
  cueType: 'STANDARD'
}

/** A marker entry: a labelled divider, no cue. */
export interface CueStackMarkerRow extends CueStackEntryBase {
  id: null
  cueType: 'MARKER'
}

export type CueStackCueEntry = CueStackCueRow | CueStackMarkerRow

/** How long a GO's crossfade takes to finish: its transition lanes' length, else the cue's own fade. */
export const transitionMsOf = (cue: { fadeDurationMs: number | null; transitionDurationMs?: number | null }): number | null =>
  cue.transitionDurationMs ?? cue.fadeDurationMs

/** Whether a row of a stack's list places a cue (rather than being a marker). */
export const isCueRow = (entry: CueStackCueEntry): entry is CueStackCueRow => entry.cueType !== 'MARKER'

/** The row of [cues] that places cue [cueId] — never a marker, whose `id` is null. */
export function cueRowById(cues: readonly CueStackCueEntry[] | undefined, cueId: number | null | undefined): CueStackCueRow | null {
  if (cueId == null || cues == null) return null
  for (const c of cues) if (isCueRow(c) && c.id === cueId) return c
  return null
}

/**
 * The entry of [stack] that places [cueId] — [preferred] when it is one of them, else the first. The
 * runner's cursors are cue ids; this names which place of a shared cue they mean.
 */
export function entryIdOfCue(
  stack: CueStack | null | undefined,
  cueId: number | null | undefined,
  preferred: number | null | undefined,
): number | null {
  if (stack == null || cueId == null) return null
  if (preferred != null && stack.cues.some((c) => c.entryId === preferred && c.id === cueId)) return preferred
  return cueRowById(stack.cues, cueId)?.entryId ?? null
}

export interface CueStack {
  id: number
  /** What a binding names the stack by; absent from a desk that predates OSC. */
  uuid?: string
  name: string
  loop: boolean
  /** Position within the project's ordered stack list (the show order). */
  sortOrder: number
  type: StackType
  /** Display text for a `SEPARATOR`; null for a runnable `STACK`. */
  label: string | null
  cues: CueStackCueEntry[]
  activeCueId: number | null
  /**
   * The cue the next GO fires: an operator-armed standby when one is set, else the positional
   * next. Computed by the backend so every session — desk, tablet, MIDI surface — agrees on what
   * is on deck. The wire also carries the armed-only cursor (`standbyCueId` here,
   * `nextIsArmed` on `CueRunStateEvent`), but no surface renders armed differently from
   * positional, so this type deliberately mirrors only the effective next.
   */
  nextCueId: number | null
  /**
   * The entries behind `activeCueId` and `nextCueId`, and the armed one (lighting7 cue model plan
   * P2): the entry is the playback key, and a cue twice in one stack is told apart only by these.
   */
  activeEntryId: number | null
  nextEntryId: number | null
  standbyEntryId: number | null
  canEdit: boolean
  canDelete: boolean
  /** The stack's *set* (stage-view plan session 8): held while it is live, under its cues. Omitted when empty. */
  scenery?: SceneryChange[]
  /** Move in dark (lighting7 move-in-dark plan D2). Absent from an older desk, which reads as off. */
  moveInDark?: StackMoveInDark
  /**
   * Off for a *busk stack*, which the show's playhead never reaches (lighting7 busk-stack plan D1).
   * Absent from a desk before it, which reads as in the running order.
   */
  inRunningOrder?: boolean
  /** *After the last cue: Release* (D3): one more GO, or a follow off it, releases the stack. */
  releaseAtEnd?: boolean
  /**
   * *After the last cue: Continue*, a running-order stack's: one more GO, or a follow off it, on the
   * show's playhead crosses into the next stack. Absent from an older desk, which reads as off.
   */
  continueAtEnd?: boolean
  /** How long a stop fades the stack's light (D6), in ms; 0 snaps. */
  releaseTimeMs?: number
  /** *Over the show* (D7), a busk stack's: its cues add to the show, or replace it. Absent reads as `ADDS`. */
  overShow?: StackOverShow
}

/**
 * *Over the show* (lighting7 busk-stack plan D7): `ADDS` composes a busk stack's cues with the show's by
 * the usual rules; `REPLACES` makes every attribute they set win outright, dimmers included, the FX
 * under them held back until the stack releases.
 */
export type StackOverShow = 'ADDS' | 'REPLACES'

/**
 * A stack's *Move in dark*: whether dark heads move ahead of the cue that lights them, *Early* (the
 * first cue ahead that lights the head) or *Late* (the next GO's only), after `delayMs` dark, over
 * `timeMs`, in `families`.
 */
export interface StackMoveInDark {
  on: boolean
  when: 'EARLY' | 'LATE'
  delayMs: number
  timeMs: number
  families: MoveInDarkFamily[]
}

/** Why a head moves lit into a cue: lit in every cue before it, a follow too quick, kept live, or its cue set *Off*. */
export type MoveInDarkLiveReason = 'LIT_BEFORE' | 'TOO_QUICK' | 'KEPT_LIVE' | 'CUE_OFF'

/**
 * `GET cue-stacks/{id}/move-in-dark` — the stack's static plan (lighting7 move-in-dark plan §3): per
 * cue entry, in play order, the heads moved in the dark for it (and the entry each move happens in)
 * and the heads that move lit into it. `rigLoaded` false — the project is not current — answers every
 * entry empty.
 */
export interface StackMoveInDarkPlan {
  stackId: number
  rigLoaded: boolean
  entries: MoveInDarkPlanEntry[]
  summary: { heads: number; cues: number; live: number; off: number }
  /** The desk's saved revision the read holds at least; absent from an older desk. */
  revision?: number
}

export interface MoveInDarkPlanEntry {
  entryId: number
  cueId: number
  /** The cue's own setting; absent is `STACK`, and from a desk before it. */
  mode?: 'STACK' | 'EARLY' | 'LATE' | 'OFF'
  heads: { target: string; fromEntryId: number; families: MoveInDarkFamily[] }[]
  /** `families` is absent from a desk before it. */
  live: { target: string; reason: MoveInDarkLiveReason; families?: MoveInDarkFamily[] }[]
}

export interface CueStackInput {
  name: string
  loop: boolean
  /** Absent on a `PUT` keeps what is stored; absent on a create starts it on, at the defaults. */
  moveInDark?: Partial<StackMoveInDark>
  /** `SEPARATOR` to create a divider row; omit/`STACK` for a runnable stack. */
  type?: StackType
  label?: string | null
  /** Explicit position; when omitted the row is appended to the end of the project's order. */
  sortOrder?: number
  /**
   * The run settings (busk-stack plan §3): absent on a `PUT` keeps what is stored. Turning
   * `inRunningOrder` off without naming `releaseAtEnd` sets it unless the stack loops.
   */
  inRunningOrder?: boolean
  releaseAtEnd?: boolean
  /** Not beside `loop` or `releaseAtEnd`, nor on a busk stack; making a busk stack without naming it clears it. */
  continueAtEnd?: boolean
  releaseTimeMs?: number
  /** A busk stack's *Over the show*; putting a stack back into the running order without one sets `ADDS`. */
  overShow?: StackOverShow
}

/** The stack's entries in their new order — markers included. */
export interface ReorderCuesRequest {
  entryIds: number[]
}

/** A marker entry's label, and where a new one goes (a position in the list; absent appends). */
export interface MarkerEntryRequest {
  label: string
  sortOrder?: number
}

/**
 * `PATCH cue-stacks/{sid}/entries/{entryId}` — an entry's number and follow. Only the fields present
 * are written; a null or empty `cueNumber` hands the entry back to auto-numbering.
 */
export interface CueEntryPatch {
  cueNumber?: string | null
  /** Where a `cueNumber` reading out of order puts the entry; absent is `HERE`. */
  placement?: CueNumberPlacement
  autoAdvance?: boolean
  autoAdvanceDelayMs?: number | null
}

/**
 * Where a cue goes when its number reads out of order where it sits: `ASK` writes nothing and answers
 * 409 `CUE_NUMBER_OUT_OF_ORDER` ({@link CueNumberOutOfOrder}), `HERE` keeps its place, `BY_NUMBER`
 * moves it to its number's place.
 */
export type CueNumberPlacement = 'ASK' | 'HERE' | 'BY_NUMBER'

/** The body of a 409 `CUE_NUMBER_OUT_OF_ORDER`: the number, and the neighbours it reads out of order against. */
export interface CueNumberOutOfOrder {
  error: string
  code: 'CUE_NUMBER_OUT_OF_ORDER'
  number: string
  previous?: string | null
  next?: string | null
}

/** `POST cue-stacks/{sid}/renumber`: the entries, numbered `start`, `start + step`, … in stack order. */
export interface RenumberEntriesRequest {
  entryIds: number[]
  start: number
  step?: number
}

/** `DELETE cue-stacks/{sid}`: the cues it left in no stack, or — with `deleteLooseCues` — deleted. */
export interface DeleteCueStackResponse {
  looseCueIds: number[]
  deletedCueIds: number[]
}

/** Result of `POST /cue-stacks/{stackId}/sort-by-cue-number`. */
export interface SortByCueNumberResponse {
  updatedCues: CueStackCueEntry[]
  /** Cue numbers with nothing to order by (e.g. "intro"), left in place. */
  pinnedCount: number
  nullNumberCount: number
}

export interface ReorderCueStacksRequest {
  stackIds: number[]
}

/** The entry to start at (cue model plan P2); absent starts at the armed standby, else the first cue. */
export interface ActivateCueStackRequest {
  entryId?: number
}

export interface AdvanceCueStackRequest {
  direction: 'FORWARD' | 'BACKWARD'
}

export interface CueStackActivateResponse {
  stackId: number
  entryId: number
  cueId: number
  cueName: string
  fxCount: number
}

export interface CueStackDeactivateResponse {
  /** An advance that went past the last cue and released the stack (lighting7 busk-stack plan D3). */
  released?: boolean
  stackId: number
  removedCount: number
}

// ─── Program transport (project-level playhead over the ordered stacks) ──────
// The "show" is just the project's ordered stacks; these types drive which stack is live.

export interface ProgramState {
  projectId: number
  /** The currently-active (live) stack, or null when the show is not running. */
  activeStackId: number | null
  canEdit: boolean
}

export interface AdvanceProgramRequest {
  direction: 'FORWARD' | 'BACKWARD'
  deactivatePrevious?: boolean
}

/** `FIRE` GOes at once; `STANDBY` moves the playhead and arms, firing nothing. */
export type GoToMode = 'FIRE' | 'STANDBY'

/**
 * Move the playhead to a stack (`POST /show/go-to`). [entryId] names the cue to fire or arm; absent,
 * the stack's armed standby or first cue. The server's default [mode] is `FIRE`.
 */
export interface GoToStackRequest {
  stackId: number
  entryId?: number
  mode?: GoToMode
}

export interface ProgramActivateResponse {
  projectId: number
  activeStackId: number | null
  activatedStackName: string | null
}

/** WebSocket `showChanged` payload — the project playhead moved (activate/deactivate/advance/go-to). */
export interface ProgramStateChangedEvent {
  projectId: number
  activeStackId: number | null
  activeStackName: string | null
}

/**
 * WebSocket `cueRunStateChanged` payload — a stack's live cue, armed next, or fade progress
 * moved. One frame per transition, from whichever surface caused it; the fade animates locally
 * from `fadeElapsedMs` and its length ({@link transitionMsOf}) rather than being streamed.
 */
export interface CueRunStateEvent {
  projectId: number
  stackId: number
  activeCueId: number | null
  nextCueId: number | null
  /** The entries behind `activeCueId` and `nextCueId`, and the armed one (cue model plan P2). */
  activeEntryId: number | null
  nextEntryId: number | null
  standbyEntryId: number | null
  /** True when `nextCueId` is an operator-armed standby rather than the positional next. */
  nextIsArmed: boolean
  /**
   * True when this frame *is* a GO — false for a standby change, a stack stopping, and the
   * snapshot sent on connect. Only the server can say: a snapshot of a cue that fired an hour
   * ago is indistinguishable from the cue firing now, so guessing means replaying dead fades.
   */
  transition: boolean
  /** The live cue's own fade. */
  fadeDurationMs: number | null
  /** How long the running fade takes: the cue's own, or its transition lanes'. Absent from an older desk. */
  transitionDurationMs?: number | null
  /**
   * Null when no fade is running — which is also how a standby-only change is told apart from a
   * cue transition, so an armed cue doesn't restart someone else's fade. Otherwise how far into
   * the fade the desk was when the frame was sent: a session joining mid-fade starts there.
   */
  fadeElapsedMs: number | null
  autoAdvance: boolean
  autoAdvanceDelayMs: number | null
  /**
   * The stack stopped by going past its last cue with *Release* set, until its next start
   * (lighting7 busk-stack plan D3). Absent when false, and from a desk before it.
   */
  releasedAtEnd?: boolean
}

/** Response of `POST /cue-stacks/{stackId}/standby`. */
export interface CueStackRunState {
  stackId: number
  activeCueId: number | null
  standbyCueId: number | null
  nextCueId: number | null
  activeEntryId: number | null
  standbyEntryId: number | null
  nextEntryId: number | null
}

/** One channel of a previewed look — `POST /cue-stacks/{stackId}/preview`. */
export interface PreviewChannel {
  universe: number
  channel: number
  value: number
}

/**
 * What a cue *would* look like, composed by the backend's own resolver.
 *
 * Layer 4 only: cue-band effects and timed presets aren't previewed, and channels no cue
 * asserts are absent rather than 0 — fall back to the live output for those. See
 * `lighting7/docs/cue-stacks-engineering.md` §"Preview compose" — the **backend** repo. This one
 * has a `docs/` of its own, so the unqualified path reads as a local file that does not exist.
 */
export interface PreviewCueResponse {
  cueId: number
  channels: PreviewChannel[]
  /** `fixtureKey.attribute` rows that couldn't be resolved to channels. Advisory. */
  skipped: string[]
  /**
   * The scenery the GO would land, whole (an element absent shows its base), each with the move from
   * where it is now and how long the GO would take over it. Omitted when no change names anything.
   */
  scenery?: PreviewScenery[]
}
