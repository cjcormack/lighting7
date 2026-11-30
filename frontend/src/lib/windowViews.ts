import { pathHasSegment } from './navMatch'
import { BUSK_FOCUSES, LIVE_SHEET_TABS, VIEW_OPTION_PAGE_FOLLOWS } from './buskWindow'
import { IMMERSIVE_VALUES, VIEW_OPTION_IMMERSIVE, type Immersive } from './immersive'
import { VIEW_OPTION_SOURCE, VIEW_OPTION_VIEWPOINT } from './stageViewpoint'
import { VIEW_OPTION_WORK_LIGHTS, WORK_LIGHTS } from '../components/stage3d/scene/workLights'
import { BODY_COLOURS, BODY_COLOURS_LABELS, VIEW_OPTION_BODIES } from '../components/stage3d/scene/bodyColours'
import { PROGRAMMER_TABLES, PROGRAMMER_TABLE_LABELS, VIEW_OPTION_PROGRAMMER_TABLE } from './programmerTables'
import { VIEW_OPTION_PROMPT_BOOK_ZOOM } from './promptBook/zoom'

/**
 * The views one window can put on another (multi-screen plan §4, `Screens.dc.html` §2): the four
 * live views, the Stage view and the three libraries. A `windows.show` carries a **route path**, so
 * this is the vocabulary that turns a picker's choice into one and a row's `view` back into a label.
 *
 * Eight literals rather than a read of `navigation.ts`, for `lib/liveViews.ts`'s reason: a nav
 * entry's `pathMatch` answers "which sidebar row is lit" and has already diverged from "what is
 * this view called" once (`/palettes` carries four ⌘K entries on one `pathMatch`). The order is
 * `ViewSwitcher`'s for the four, then Stage (stage-view plan session 1, a hall screen on a
 * viewpoint), then the three libraries — Looks, Cues (cue model plan §3.7) and Palettes, in the
 * sidebar's order. Stage is not a live view — it has no `ShowHeader` and no immersive — so it
 * carries its viewpoint, its source and its work lights, and nothing else. The Programmer carries
 * its table beside immersive (tables-colours plan D1).
 *
 * Matching is [pathHasSegment], never `startsWith`: `/programmer` must not answer for `/program`
 * (the legacy redirect) and `/fx-library` must not answer for `/busk`'s old `/fx`.
 */
export interface WindowView {
  id: string
  label: string
  /** The trailing route segment, `/busk`. */
  segment: string
  /**
   * The per-view options a window on this view announces and the Screens sheet can set
   * (busk-further plan D13). Absent for a view that contributes none — the three libraries — so the
   * sheet renders whatever a row's *current* view contributes and never learns the word busk. The
   * write is one generic command, `windows.viewOptions {targetId, view, options}`, and the values
   * ride the announce as a free string map. Every live view carries [IMMERSIVE_OPTION]
   * (busk-chrome plan D9): immersive is a window's fact, but it rides *here* because a top-level
   * announce key would drop the frame, and it is drawn on the row as the view's Chrome segment.
   * Stage carries [STAGE_VIEWPOINT_OPTION], [STAGE_SOURCE_OPTION], [STAGE_WORK_LIGHTS_OPTION] and
   * [STAGE_BODIES_OPTION].
   */
  options?: readonly WindowViewOption[]
  /**
   * The view needs its project on the rig (navigation plan D4; its nav row's `needsRig`, which
   * `navigation.test.ts` pins against): a command that puts a window on it names the project on
   * the rig, since the window's own project may be one a switch has left behind.
   */
  needsRig?: boolean
}

/**
 * One row control. An `enum` draws a segmented control over `values` — labelled by `valueLabels`
 * where a value is not its own label — and a `page` draws a picker over the target project's busk
 * pages, resolved against the fetched list. A `picker` draws a control the *view* supplies
 * (stage-view plan session 2, the Stage row's viewpoint over saved views and seats): the sheet is
 * handed one per option key by the app shell (`ScreensSheet`'s `controls`), so it never imports —
 * or learns the name of — the view whose vocabulary the picker offers. All three are things a
 * remote set cannot lose anything by (D13's test): what the operator at that window *built* is
 * never on the row, only how the window shows it.
 */
export type WindowViewOption =
  | {
      key: string
      label: string
      kind: 'enum'
      values: readonly string[]
      /**
       * Values offered only while the row already holds one — the Stage source's *Cue in edit*,
       * which needs a cue the row cannot name (show-cue-editing plan §11, 19).
       */
      whileShown?: readonly string[]
      /** A label per value, for an enum whose wire spelling is not what the row should say. */
      valueLabels?: Readonly<Record<string, string>>
      /**
       * A shorter label per value, drawn instead of [valueLabels] on a narrow row (the Screens
       * sheet's rung). The accessible name stays the long one at every width.
       */
      shortValueLabels?: Readonly<Record<string, string>>
      /** The segment's accessible name where [label] would collide with another control's. */
      name?: string
    }
  | { key: string; label: string; kind: 'page' }
  | { key: string; label: string; kind: 'picker' }

/**
 * What a `picker` control is given: the row's value for its key, the write, and enough to name
 * itself and resolve its choices — the row's project, since a window may be on another project's
 * view.
 */
export interface WindowViewPickerProps {
  value: string
  onSet: (value: string) => void
  label: string
  rowName: string
  projectId: number | null
}

/**
 * *Page · Paged with the desk | Own page* (desk-follow plan D6, D9): whether that window pages with
 * the desk's paging group — the MIDI Next · Prev · Set and every window in the group — or shows a
 * page of its own. The wire is the announce's own `'true'` | `'false'`, which the target applies
 * (`applyBuskViewOptions`); the row says what the window does, *With desk* · *Own* where it is
 * narrow. It sits immediately before the page picker, whose own label it stands in for on the row,
 * so its accessible name is *Paging* — two controls called *Page on Screen 2* would be one too many.
 */
export const PAGE_FOLLOWS_OPTION: WindowViewOption = {
  key: VIEW_OPTION_PAGE_FOLLOWS,
  label: 'Page',
  name: 'Paging',
  kind: 'enum',
  values: ['true', 'false'],
  valueLabels: { true: 'Paged with the desk', false: 'Own page' },
  shortValueLabels: { true: 'With desk', false: 'Own' },
}

/** Sheet as one enum with `none` (D7), offering only the tabs that have landed. */
const BUSK_SHEET_VALUES: readonly string[] = ['none', ...LIVE_SHEET_TABS]

/**
 * The Chrome segment, *App · Immersive*, on every live view (busk-chrome plan D9): the wire says
 * `off` | `on`, the row says what the window looks like. One object, shared by the four entries,
 * so the segment cannot read differently on a Show row and a Busk row.
 */
export const IMMERSIVE_OPTION: WindowViewOption = {
  key: VIEW_OPTION_IMMERSIVE,
  label: 'Chrome',
  kind: 'enum',
  values: IMMERSIVE_VALUES,
  valueLabels: { off: 'App', on: 'Immersive' },
}

/**
 * The Stage view's viewpoint, *Viewpoint · Row F centre ▾* on the row (stage-view plan session 2;
 * `Screens.dc.html` §1): a picker over the five cameras, the project's saved views and its seats.
 * It was a segmented control over the five while there were no rows (session 1). The control is
 * the Stage view's (`StageViewpointRowPicker`); the target applies the value through
 * `lib/stageViewpoint.ts`.
 */
export const STAGE_VIEWPOINT_OPTION: WindowViewOption = {
  key: VIEW_OPTION_VIEWPOINT,
  label: 'Viewpoint',
  kind: 'picker',
}

/**
 * The Stage view's source, *Source · Output | Next GO* on the row (stage-view plan session 3;
 * `Screens.dc.html` §1: "its Source can be Output or Next GO — a screen that shows what the next GO
 * will look like from row F"). Two of the four on purpose: the board draws the two a hall screen is
 * set to, and the View menu on the window itself still offers all four — a row whose window is on
 * Output + Programmer or Programmer only shows neither pressed, which is the truth: it is on neither.
 * *Cue in edit* is offered only while the row's window already shows one (show-cue-editing plan §11,
 * 19): the row cannot name a cue, so it can only leave it; a cue editor's *Show on stage* points the
 * window. The target applies the value through `lib/stageViewpoint.ts`'s `applyStageViewOptions`.
 */
export const STAGE_SOURCE_OPTION: WindowViewOption = {
  key: VIEW_OPTION_SOURCE,
  label: 'Source',
  kind: 'enum',
  values: ['output', 'nextGo'],
  whileShown: ['edit'],
  valueLabels: { output: 'Output', nextGo: 'Next GO', edit: 'Cue in edit' },
}

/**
 * The Stage view's work lights, *Work lights · Off | On* on the row (stage-view menu plan D8,
 * `WorkLights.dc.html`'s Screens row): the desk screen plots with them on while the hall screen
 * shows the room as lit, so another window is what sets them. Both values, unlike the source's two
 * of four. The target applies the value through `lib/stageViewpoint.ts`'s `applyStageViewOptions`.
 */
export const STAGE_WORK_LIGHTS_OPTION: WindowViewOption = {
  key: VIEW_OPTION_WORK_LIGHTS,
  label: 'Work lights',
  kind: 'enum',
  values: WORK_LIGHTS,
  valueLabels: { off: 'Off', on: 'On' },
}

/**
 * The Stage view's *Bodies · Plain | By colour* on the row (tables-colours plan D12): a second
 * screen can tint its housings by colour while the hall screen keeps them plain. Applied through
 * `lib/stageViewpoint.ts`'s `applyStageViewOptions`.
 */
export const STAGE_BODIES_OPTION: WindowViewOption = {
  key: VIEW_OPTION_BODIES,
  label: 'Bodies',
  kind: 'enum',
  values: BODY_COLOURS,
  valueLabels: BODY_COLOURS_LABELS,
}

/**
 * The Programmer's *Table · Values | Stack | FX | Scenery* (tables-colours plan D1): which of its
 * four tables a window on it shows. The target applies it through `lib/programmerTables.ts`'s
 * `applyProgrammerViewOptions` and the page mirrors it into `?table=`.
 */
export const PROGRAMMER_TABLE_OPTION: WindowViewOption = {
  key: VIEW_OPTION_PROGRAMMER_TABLE,
  label: 'Table',
  kind: 'enum',
  values: PROGRAMMER_TABLES,
  valueLabels: PROGRAMMER_TABLE_LABELS,
}

/**
 * The Prompt Book's *Zoom · Fit ▾* (hall-notes plan D14): a picker over Fit and the steps, so the
 * other screen can set it. The control is `PromptBookZoomRowPicker`; the target applies it through
 * `lib/promptBook/zoom.ts`'s `applyPromptBookViewOptions`.
 */
export const PROMPT_BOOK_ZOOM_OPTION: WindowViewOption = {
  key: VIEW_OPTION_PROMPT_BOOK_ZOOM,
  label: 'Zoom',
  kind: 'picker',
}

export const WINDOW_VIEWS: readonly WindowView[] = [
  {
    id: 'programmer',
    label: 'Programmer',
    segment: '/programmer',
    options: [PROGRAMMER_TABLE_OPTION, IMMERSIVE_OPTION],
    needsRig: true,
  },
  { id: 'show', label: 'Show', segment: '/show', options: [IMMERSIVE_OPTION], needsRig: true },
  {
    id: 'prompt-book',
    label: 'Prompt Book',
    segment: '/prompt-book',
    options: [PROMPT_BOOK_ZOOM_OPTION, IMMERSIVE_OPTION],
    needsRig: true,
  },
  {
    id: 'busk',
    label: 'Busk',
    segment: '/busk',
    needsRig: true,
    options: [
      { key: 'focus', label: 'Focus', kind: 'enum', values: BUSK_FOCUSES },
      { key: 'sheet', label: 'Sheet', kind: 'enum', values: BUSK_SHEET_VALUES },
      PAGE_FOLLOWS_OPTION,
      { key: 'page', label: 'Page', kind: 'page' },
      IMMERSIVE_OPTION,
    ],
  },
  {
    id: 'stage',
    label: 'Stage',
    segment: '/stage',
    needsRig: true,
    options: [STAGE_VIEWPOINT_OPTION, STAGE_SOURCE_OPTION, STAGE_WORK_LIGHTS_OPTION, STAGE_BODIES_OPTION],
  },
  { id: 'looks', label: 'Looks', segment: '/looks' },
  { id: 'cues', label: 'Cues', segment: '/cues' },
  { id: 'palettes', label: 'Palettes', segment: '/palettes' },
]

/**
 * What this window announces as `viewOptions` for [view] (busk-chrome plan §3.2): the busk facts
 * on the busk view, the viewpoint, the source, the work lights and the bodies on the Stage view, the table on
 * the Programmer, the zoom on the Prompt Book, and
 * `immersive` under every live view; nothing at all — the key absent, not an empty map — for a view
 * that contributes none, so a window on a library still sends the five-key frame it always did. Pure, so `windowsApi.test.ts` can pin which
 * views carry the key without a router.
 */
export function announcedViewOptions(
  view: WindowView | null,
  buskOptions: Readonly<Record<string, string>>,
  immersive: Immersive,
  stageOptions: Readonly<Record<string, string>> = {},
  programmerOptions: Readonly<Record<string, string>> = {},
  promptBookOptions: Readonly<Record<string, string>> = {},
): Record<string, string> | undefined {
  if (view?.options == null) return undefined
  const options: Record<string, string> =
    view.id === 'busk'
      ? { ...buskOptions }
      : view.id === 'stage'
        ? { ...stageOptions }
        : view.id === 'programmer'
          ? { ...programmerOptions }
          : view.id === 'prompt-book'
            ? { ...promptBookOptions }
            : {}
  if (view.options.some((option) => option.key === VIEW_OPTION_IMMERSIVE)) options[VIEW_OPTION_IMMERSIVE] = immersive
  return options
}

/** The route for [view] in [projectId]. */
export function windowViewPath(view: WindowView, projectId: number): string {
  return `/projects/${projectId}${view.segment}`
}

/**
 * The project a command puts a window on [view] in: the project on the rig for a view that needs
 * it, else [projectId] — the window's own, or the sender's.
 */
export function windowViewProject(view: WindowView, projectId: number, currentProjectId: number | null): number {
  return view.needsRig && currentProjectId != null ? currentProjectId : projectId
}

/**
 * Which of the eight a route path is showing, or null for any other page. Longest segment wins so
 * a future `/show/…` sibling still reads as Show, not as whatever shorter segment it also ends in.
 */
export function windowViewOf(pathname: string): WindowView | null {
  let best: WindowView | null = null
  for (const view of WINDOW_VIEWS) {
    if (!pathHasSegment(pathname, view.segment)) continue
    if (best == null || view.segment.length > best.segment.length) best = view
  }
  return best
}

/** A label for any route: one of the eight by name, else the path itself. */
export function windowViewLabel(pathname: string): string {
  return windowViewOf(pathname)?.label ?? pathname
}

/** The project a route path names, or null for an install-scope page. */
export function projectIdOfPath(pathname: string): number | null {
  const match = /^\/projects\/(\d+)(?:\/|$)/.exec(pathname)
  if (match == null) return null
  const id = Number(match[1])
  return Number.isSafeInteger(id) ? id : null
}
