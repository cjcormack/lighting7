import type { AttributeFamily } from '@/lib/attributeFamily'
import type { LookSummary } from '@/api/looksApi'
import type { PaletteSummary } from '@/api/palettesApi'

/**
 * The **busk layout**: pages of rows of columns of banks of pads, built by the operator.
 *
 * The busk view used to lay itself out *from the library* — a column per family, a template group
 * drawn as a cluster, a pool of every Look with a deferred effect. `busk-layout-plan.md` moves that
 * decision to the operator (D1–D2): a page is something they build, referencing library records,
 * and the page owns the two facts a template group used to own — where a pad sits, and what else
 * goes off when it is pressed.
 *
 * Backend contract in `lighting7/models/buskLayout.kt` and
 * `lighting7/docs/lighting-composition-model.md` §"The busk layout".
 *
 * **These types are the document the client edits, not only the document the server sends**, which
 * is why `id` and `uuid` are optional on a column, bank and pad. Every node the server answers with
 * has both; a node this client has just minted — the bank you dropped a pad into a second ago — has
 * neither until the layout PUT answers with the ids it created. One type for both states is what
 * lets `lib/buskLayout.ts` be a set of plain functions over the thing on screen; the alternative is
 * a parallel draft tree that has to be zipped back onto the wire tree after every save.
 *
 * A **row has no identity at all** — it is list position, renumbered densely server-side — which is
 * why {@link BuskRow} carries nothing but its columns.
 */

/**
 * How a bank lays its pads out — and, since the rig's rows took the bank's layout, how a rig row
 * lays its tiles out: wrapping to the box's width, one per line, or one line that scrolls
 * sideways. Mirrors `BuskFlow` in `models/buskLayout.kt`; `SCROLL` is what every rig row did
 * before it had a flow, so it is the row's default where a bank's is `WRAP`.
 */
export type BuskFlow = 'WRAP' | 'COLUMN' | 'SCROLL'

export const BUSK_FLOWS: readonly BuskFlow[] = ['WRAP', 'COLUMN', 'SCROLL']

/** The flow menu's words, one rule for banks and rows alike. */
export const BUSK_FLOW_LABELS: Readonly<Record<BuskFlow, string>> = {
  WRAP: 'Wrap',
  COLUMN: 'Column',
  SCROLL: 'Scroll',
}

/**
 * What a bank is: a `PADS` bank holds pads, and a `RUNNING` bank
 * holds none and shows the live stacks. Mirrors `BuskBankKind` in `models/buskLayout.kt`.
 */
export type BuskBankKind = 'PADS' | 'RUNNING'

/**
 * What a pad presses: a palette, a Look, a cue, a busk stack (whose GO it is, lighting7 busk-stack
 * plan D9), or a desk function, which names no record (pyro plan D9).
 */
export type BuskPadKind = 'PALETTE' | 'LOOK' | 'CUE' | 'CUE_STACK' | 'DESK_FUNCTION'

/** What the desk's hand can hold: a record, and never a stack pad or a desk function, which stay where they are placed. */
export type HeldKind = Exclude<BuskPadKind, 'CUE_STACK' | 'DESK_FUNCTION'>

/** A desk-function pad's function. Mirrors `BuskDeskFunction` in `models/buskLayout.kt`. */
export type BuskDeskFunction = 'EFFECTS_ARM'

/** Each desk function's pad label (D12). */
export const BUSK_DESK_FUNCTION_LABELS: Readonly<Record<BuskDeskFunction, string>> = {
  EFFECTS_ARM: 'Arm pyro',
}

/**
 * The width shares a column may take, **in twelfths**: ¼, ⅓, ½, ⅔, ¾ and full.
 *
 * Mirrors `BUSK_WIDTHS` in `models/buskLayout.kt`; the layout route refuses anything else with
 * `BUSK_LAYOUT_INVALID`. Widths in a row need not sum to twelve — the client draws them as `fr`
 * shares, so three quarter-columns simply leave a quarter of the row empty.
 */
export const BUSK_WIDTHS: readonly number[] = [3, 4, 6, 8, 9, 12]

/** Labels for the width menu, in `BUSK_WIDTHS` order. */
export const BUSK_WIDTH_LABELS: Readonly<Record<number, string>> = {
  3: '¼',
  4: '⅓',
  6: '½',
  8: '⅔',
  9: '¾',
  12: 'Full',
}

/** One place a cue sits — a stack entry — as a pad names it. */
export interface BuskCueEntry {
  stackId: number
  stackName: string
  entryId: number
  cueNumber: string | null
}

/**
 * What a cue pad draws: the name, and the numbers and stacks of the entries it sits in.
 *
 * Deliberately not the full cue document — a cue carries every layer and trigger, and a pad needs
 * a few strings. Its **lit** state is not here either: it comes from `cueHolds.state`
 * (`useCueRings`), because a cue can be live without being any stack's playhead.
 */
export interface BuskCue {
  id: number
  /** Absent on a cue the palette has just dropped — the server answers with it. See the note above. */
  uuid?: string
  name: string
  /** Every entry naming the cue, in show order; empty for a cue in no stack. Absent from an older desk. */
  entries?: BuskCueEntry[]
}

/**
 * What a stack pad names: the busk stack, by name. Its run state and cues are the stack list's and
 * the runner slice's, which every window already follows.
 */
export interface BuskCueStack {
  id: number
  uuid?: string
  name: string
}

/**
 * One pad: an ordered reference to exactly one template, Look, cue or busk stack (D3), or a desk
 * function.
 *
 * The record's **own summary DTO** is embedded rather than a flattened name / swatch / detail line,
 * so the view needs no second fetch and an effect template's detail line can read a *live*
 * speed-master label that a server string would have frozen.
 *
 * One record may sit on several pads, on several pages; a pad is an **enrichment**, never a guard,
 * so deleting the record deletes its pads.
 */
export interface BuskPad {
  /** Server id. Absent on a pad this client minted and has not yet saved. */
  id?: number
  uuid?: string
  /** Client-minted React/drag key for an unsaved node. Never sent; see `toLayoutRequest`. */
  localKey?: string
  kind: BuskPadKind
  palette?: PaletteSummary | null
  look?: LookSummary | null
  cue?: BuskCue | null
  cueStack?: BuskCueStack | null
  /** Set on a `DESK_FUNCTION` pad only. */
  deskFunction?: BuskDeskFunction | null
}

export interface BuskBank {
  id?: number
  uuid?: string
  localKey?: string
  /** Shown in the bank header. May repeat across banks — a bank's identity is its place. */
  name: string
  /**
   * Whether pressing one pad turns its siblings off (D6). Off means the bank *stacks* — the
   * behaviour every ungrouped pad had before the layout existed, now a choice per bank.
   */
  solo: boolean
  flow: BuskFlow
  kind: BuskBankKind
  /** A `RUNNING` bank leaves out stacks with a stack pad on its page. Read on no other kind. */
  offPageOnly: boolean
  pads: BuskPad[]
}

export interface BuskColumn {
  id?: number
  uuid?: string
  localKey?: string
  /** A share in twelfths — one of {@link BUSK_WIDTHS}. */
  width: number
  banks: BuskBank[]
}

/** A row is list position and nothing else — it has no id on either side of the wire. */
export interface BuskRow {
  columns: BuskColumn[]
}

export interface BuskPage {
  id: number
  uuid: string
  name: string
  sortOrder: number
  rows: BuskRow[]
}

// ─── Write shapes ───────────────────────────────────────────────────────

export interface CreateBuskPageRequest {
  name: string
}

export interface RenameBuskPageRequest {
  name: string
}

/** Every page of the project, once, in the order wanted. A partial list is a 400. */
export interface ReorderBuskPagesRequest {
  pageIds: number[]
}

/** Exactly one of the five is set; `cueStackId` names a busk stack only (`BUSK_LAYOUT_REF` otherwise). */
export interface BuskLayoutPadInput {
  padId?: number
  paletteId?: number
  lookId?: number
  cueId?: number
  cueStackId?: number
  deskFunction?: BuskDeskFunction
}

export interface BuskLayoutBankInput {
  bankId?: number
  name: string
  solo: boolean
  flow: BuskFlow
  kind: BuskBankKind
  offPageOnly: boolean
  pads: BuskLayoutPadInput[]
}

export interface BuskLayoutColumnInput {
  columnId?: number
  width: number
  banks: BuskLayoutBankInput[]
}

export interface BuskLayoutRowInput {
  columns: BuskLayoutColumnInput[]
}

/**
 * The **whole** page, in one write (D10).
 *
 * Rows and their order are implied by list position; a column, bank or pad carrying an id is moved
 * and rewritten, one without is created, and one on the page but absent here is deleted. `rows: []`
 * is a legal empty page — but an empty **row** or **column** is refused, which is why
 * `normalisePage` prunes both and is called inside every mutator in `lib/buskLayout.ts`.
 *
 * Whole rather than partial for the reason the retired templates reorder route gave: a partial
 * document cannot say "this column is now empty".
 */
export interface BuskLayoutRequest {
  rows: BuskLayoutRowInput[]
}

/**
 * One pad appended to one bank, addressed by **bank id** rather than by a position in a document.
 *
 * The additive exception to the whole-page write: the surfaces that place a pad from outside the
 * busk view (the cue editor's Cue tab, the template editor, the Look sheet, the programmer's create sheets)
 * hold no page document to splice and re-`PUT`, and an id survives any reshuffle of the page that
 * keeps the bank alive. Exactly one of the five is set. The server answers the **whole page**, the
 * same contract `BuskLayoutRequest` has and for the same reason: the ids it minted.
 */
export interface AddBuskPadRequest {
  paletteId?: number
  lookId?: number
  cueId?: number
  cueStackId?: number
  deskFunction?: BuskDeskFunction
}

/**
 * A press. `targets` is the busk view's selection; it may be empty for a per-fixture palette, which
 * names its own heads, and a cue or a Look pad ignores it — a Look lands whole (absolute-looks plan D1).
 *
 * `families` is the selection's attribute mask, riding the press beside the targets it is a mask
 * *of* (multi-screen plan D4): the desk's pair while this tab follows the desk, the tab's own when
 * unlinked. Absent is every attribute. It is tested on the **on** arm only — a press that turns a
 * lit record off answers `removed` under any mask — so a client never pre-refuses a press from
 * the mask it holds: send it, and render the desk's answer. A palette outside it is 400
 * `PALETTE_OUTSIDE_MASK`; a cue and a Look ignore it.
 */
export interface BuskPressRequest {
  targets: { type: 'group' | 'fixture'; key: string }[]
  families?: AttributeFamily[]
  /**
   * An Include press (lighting7 hall-notes D8): a palette or Look pad goes into the programmer as its
   * tile does, a cue pad runs the programmer's Include of its cue, and a stack pad is refused
   * (`INCLUDE_NEEDS_CUE`). Nothing playback moves.
   */
  include?: boolean
}

/** What *Include all pads* did (lighting7 hall-notes D8). */
export interface BuskIncludeAllResponse {
  /** Palette and Look pads loaded into the programmer. */
  included: number
  /** Pad holds let go. */
  released: number
}

/** What *Release all pads* let go (lighting7 hall-notes D7). */
export interface BuskReleaseAllResponse {
  /** Palette and Look pad holds. */
  padHolds: number
  /** Cue pads' loose holds. */
  cues: number
}

export interface BuskPressResponse {
  kind: BuskPadKind
  /**
   * A stack pad's tap is its stack's GO, and answers what that did (lighting7 busk-stack plan D9);
   * the arm pad's answers `armed` or `disarmed`.
   */
  action: 'applied' | 'removed' | 'started' | 'advanced' | 'released' | 'stayed' | 'empty' | 'included' | 'armed' | 'disarmed'
  /** Whether the press was an Include: what it did is in the programmer. Optional: an older desk omits it. */
  include?: boolean
  /** A cue pad Include's warnings, as the Include sheet's answer carries them. Optional: an older desk omits it. */
  warnings?: string[]
  fxCount: number
  /**
   * What an *on* press turned off: the palettes of the pressed palette's family and kind it
   * replaced on the pressed heads (apply-model plan D2, D6), and in a **solo** bank its siblings
   * besides — layer siblings narrowed or dropped, cue siblings stopped. Always 0 for an off press.
   */
  released: number
  /**
   * A per-fixture palette's heads the press did not name, and the pressed heads it lands nothing on
   * (lighting7 palette-references plan D14). Optional: an older desk sends neither.
   */
  omitted?: string[]
  notCovered?: string[]
}

// ─── Error codes the UI branches on ─────────────────────────────────────

/** 409: a page of that name already exists in the project. Rendered beside the field. */
export const BUSK_PAGE_NAME_TAKEN = 'BUSK_PAGE_NAME_TAKEN'

/**
 * 400: the document is malformed — a bad width, flow or kind, an empty row or column, a bad pad
 * ref, or a Running bank holding pads.
 */
export const BUSK_LAYOUT_INVALID = 'BUSK_LAYOUT_INVALID'

/** 400: an append names a Running bank, which holds no pads. */
export const BUSK_BANK_RUNNING = 'BUSK_BANK_RUNNING'

/** 400: the document names a column, bank or pad that is not on this page, or names one twice. */
export const BUSK_LAYOUT_IDENTITY = 'BUSK_LAYOUT_IDENTITY'

/**
 * 400: a pad names a template, Look, cue or stack that is not in this project, or a new pad names a
 * stack in the running order (lighting7 busk-stack plan D9) — see the echo note in `store/busk.ts`.
 */
export const BUSK_LAYOUT_REF = 'BUSK_LAYOUT_REF'
