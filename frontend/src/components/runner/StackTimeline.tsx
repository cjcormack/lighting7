import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'
import { ChevronDown, ChevronRight, Crosshair, MoreHorizontal, Plus, X } from 'lucide-react'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuCheckboxItem,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { cn } from '@/lib/utils'
import { useReused, useReusedById } from '@/hooks/useReused'
import { useStableCallback } from '@/hooks/useStableCallback'
import type { CueStack, CueStackCueRow } from '@/api/cueStacksApi'
import { isCueRow } from '@/api/cueStacksApi'
import type { CueTarget } from '@/api/cuesApi'
import type { SceneryState } from '@/api/sceneryApi'
import {
  useCueStackMoveInDarkQuery,
  useCueStackRigColumnsQuery,
  useCueStackTimelineQuery,
  useCueStackTimelineRigQuery,
  useSetCueStackRigColumnsMutation,
} from '@/store/cueStacks'
import type { MoveInDarkPlanEntry } from '@/api/cueStacksApi'
import { darkCellOf, darkCellSentence, darkCellShows } from '@/lib/moveInDark'
import { DarkCellFace } from '@/components/cues/moveInDarkMarks'
import { useCueEdited } from '@/store/cueHolds'
import type { TimelineEditOp, TimelineRigCell, TimelineRigColumnRef, TimelineRigColumnWrite, TimelineRigFamily } from '@/api/stackTimelineApi'
import { useVisibleFixtureListQuery } from '@/store/fixtures'
import { useGroupListQuery } from '@/store/groups'
import { usePaletteListQuery } from '@/store/palettes'
import { paletteRowsSwatch } from '@/lib/paletteIntent'
import { useStageElementListQuery } from '@/store/stageElements'
import { useDeskSelection } from '@/store/selection'
import { useCueAutoProgress, useCueFade, type FadeSource } from '@/hooks/useCueFade'
import { clockWords, shortSceneryWords } from '@/lib/scenery'
import { FAMILY_LABELS, type AttributeFamily } from '@/lib/attributeFamily'
import type { CuePlace } from '@/lib/cuePlaces'
import {
  breakRunVerb,
  cellAt,
  cellDrawAt,
  cells as deriveCells,
  columns as deriveColumns,
  cueRangeWords,
  cueRowDraws,
  darkColumn,
  darkRowDraw,
  darkSpanStartWords,
  dragOps,
  dragPlan,
  editsColumn,
  extraIsDerived,
  pickerCell,
  placeColumn,
  placeRigColumn,
  unchangedCells,
  type RunEdge,
  fillDownOps,
  filter as filterColumns,
  fxColumnId,
  fxRunAt,
  joinRunVerb,
  kindCounts,
  markerRowMarks,
  moveColumn,
  offOps,
  onOps,
  recordColumnId,
  extraColumnId,
  runs as deriveRuns,
  sceneryColumnId,
  selectedLayers,
  settingsChangeLabel,
  TIMELINE_KINDS,
  toggleOps,
  withExtraColumns,
  addRigColumns,
  moveRigColumn,
  removeRigColumn,
  rigCells as deriveRigCells,
  rigColumns as deriveRigColumns,
  rigFace,
  rigControls,
  rigLevelWords,
  rigRuns,
  rigSourceWords,
  rigSetsBeam,
  rigValueWords,
  rigTargetsOf,
  setRigShowHeads,
  describeStateCopies,
  rigAddresses,
  rigClearOps,
  rigDragCrossed,
  rigDragOps,
  rigFillDownOps,
  rigGhosts,
  timelineClipboard,
  timelineCopy,
  timelinePasteOps,
  type TimelinePasteGrid,
  type RigRunMark,
  type TimelineRigCells,
  type DarkSpanMark,
  type TimelineCellAddress,
  type TimelineCueRef,
  type TimelineCell,
  type TimelineCells,
  type TimelineColumn,
  type TimelineDarkDraw,
  type TimelineKind,
  type TimelineMarkerMark,
  type TimelineNames,
  type TimelineRowDraws,
  type TimelineRunMark,
  type TimelineRuns,
} from '@/lib/stackTimeline'
import { timelineColumnOrderStore, timelineExtraColumnsStore, timelineFiltersStore } from '@/lib/stackTimeline/columnOrder'
import type { CueEditorTab } from '@/components/cues/editor/cueEditorTab'
import { CueStatePip } from '@/components/cues/CueRowParts'
import { useCueArmLabel } from './cueGoTo'
import { SheetTable } from '@/components/sheet/SheetTable'
import { useSheet } from '@/components/sheet/useSheet'
import { cellClickIntent } from '@/components/sheet/listSelectionModel'
import { SelectionBar } from '@/components/sheet/SelectionBar'
import { LegendSwatch, SheetPage } from '@/components/sheet/SheetPage'
import { CHROME_ROW_CLASS } from '@/components/sheet/sheetFrame'
import { dragGroupOf, type SheetColumn } from '@/components/sheet/sheetModel'
import { activeKeyRegion } from '@/components/sheet/keyRegion'
import { keyTargetIsGuarded } from '@/components/sheet/cellEntry'
import { editorIsOpen } from '@/components/editor/EditorSurface'
import type { SheetKeyRefusal } from '@/components/sheet/useSheetKeyboard'
import { CueEditorPane, cuePaneOpenStore, useCuePaneOpen } from './CueEditorPane'
import { paneContentOf, useHeldPaneContent } from './cuePaneContent'
import { SaveBanner } from '@/components/saves/SaveBanner'
import { useSaveState } from '@/hooks/useSaveState'
import { UNSAVED_EDGE_CLASS } from '@/hooks/useShowStacks'
import { saveWords } from '@/lib/saveQueue'
import { cachedLook } from '@/store/looks'
import type { PredictContext } from '@/lib/stackTimeline/predict'
import { UnlockShowDialog } from './UnlockShowDialog'
import { TimelineRigPopover } from './TimelineRigPopover'
import { TimelineFxPickPopover } from './TimelineFxPickPopover'
import { useTimelineEditInProgrammer, type TimelineEditCue } from './useTimelineEditInProgrammer'
import { dispatchSyntheticContextMenu, useLongPress } from '@/hooks/useLongPress'
import type { TimelineDensity } from '@/lib/stackTimeline/columnOrder'
import { CueActions, type CueActionRow } from './CueActions'
import { useSharedCueActionDialogs } from './cueActionDialogsContext'
import {
  describeEdit,
  TimelineAddColumn,
  TimelineFxRunPopover,
  TimelineReplacePopover,
  TimelineSceneryPopover,
  TimelineSettingsPopover,
  TimelineVerbs,
  timelineVerbItems,
  type TimelineVerbHandlers,
  useTimelineCheck,
  useTimelineCommandKeys,
  useTimelineEdits,
  type TimelineVerbState,
} from './TimelineEditing'
import { cueRowState, trackFloor, useCueFieldColumns, type CueEntrySheetRow, type CueFieldKey } from './cueFieldColumns'
import { RenumberCuesButton } from './RenumberCuesButton'
import { CellSelectionActions } from '@/components/sheet/CellSelectionActions'
import { SpreadPanel } from '@/components/editor/SpreadPanel'
import { entryOfRow, entryRowId, useSheetFollow } from './useSheetFollow'

/** The live and next rows' edges, as the Table draws them. */
const LIVE_ROW_CLASS = 'bg-green-500/[0.07] shadow-[inset_3px_0_0_rgb(34,197,94)]'
const NEXT_ROW_CLASS = 'bg-blue-500/[0.05] shadow-[inset_3px_0_0_rgb(59,130,246)]'

/** Each kind's bar and its left strip, one constant each so the legend wears the same classes. */
const RUN_CLASS: Record<TimelineKind, string> = {
  look: 'bg-teal-400/20 before:bg-teal-300',
  palette: 'bg-zinc-400/20 before:bg-zinc-300',
  fx: 'bg-violet-400/25 before:bg-violet-300',
  scenery: 'bg-amber-300/25',
  rig: 'bg-sky-400/20 before:bg-sky-300',
}
const KIND_SWATCH: Record<TimelineKind, string> = {
  look: 'bg-teal-300',
  palette: 'bg-zinc-300',
  fx: 'bg-violet-300',
  scenery: 'bg-amber-300',
  rig: 'bg-sky-300',
}
const KIND_LABEL: Record<TimelineKind, string> = { look: 'Looks', palette: 'Palettes', fx: 'FX', scenery: 'Scenery', rig: 'Rig' }
/** The tracked state's line down a scenery column. */
const TRACK_LINE_CLASS = 'pointer-events-none absolute inset-y-[-1px] left-1/2 -ml-px w-0.5 bg-amber-300/40'

/** The column's tab in the cue editor (C2). */
const PANE_TAB: Record<TimelineKind, CueEditorTab> = { look: 'looks', palette: 'looks', fx: 'fx', scenery: 'scenery', rig: 'values' }

/**
 * A column's width (timeline-rig plan D21): *Compact*'s, today's, or *Wide*'s; a rig column opened to
 * a narrow cell per head (D9) at least that.
 */
const RIG_HEAD_PX = 14
const WIDE_PX = 132
function columnPx(column: TimelineColumn, density: TimelineDensity = 'compact'): number {
  const base = density === 'wide' ? WIDE_PX : column.kind === 'fx' || column.kind === 'scenery' ? 92 : 84
  if (column.kind === 'rig' && column.rig?.showHeads && column.rig.heads.length > 1) return Math.max(base, 16 + column.rig.heads.length * RIG_HEAD_PX)
  return base
}

/** A cell equal to the cue above's, under *Changes only* (D22). */
const UNCHANGED_CLASS = 'opacity-30'

const FAMILY_ORDER: readonly AttributeFamily[] = ['INTENSITY', 'COLOUR', 'POSITION', 'BEAM']

/** The *Dark* column (move-in-dark plan D11): after the kinds, read-only. */
const DARK_COLUMN = '__dark'
const DARK_COLUMN_PX = 128
/** A move's span: Move in dark's indigo, hatched, in the run-bar idiom. */
const DARK_SPAN_CLASS =
  'border border-dashed border-indigo-400/60 bg-[repeating-linear-gradient(135deg,rgb(129_140_248/0.3)_0_3px,transparent_3px_7px)]'

/** A row with what its cells draw on it, so it redraws for its own cells' changes only (`rowDraws.ts`). */
export interface TimelineRow extends CueEntrySheetRow {
  /** A cue's cells, by column id. */
  draws?: TimelineRowDraws
  /** The columns a run or a tracked line passes a marker through, by column id. */
  through?: ReadonlyMap<string, TimelineMarkerMark>
  dark?: TimelineDarkDraw
}

function cueOf(row: TimelineRow): CueStackCueRow {
  if (!isCueRow(row.entry)) throw new Error(`marker row ${row.id} reached a cue column`)
  return row.entry
}

export interface StackTimelineProps {
  stack: CueStack
  projectId: number
  activeEntryId: number | null
  standbyEntryId?: number | null
  /** The running stack, or null when this one is not running: the live row reads its fade from it. */
  fadeStackId?: number | null
  /** Who times that fade: the playhead's animator, or the server for any other stack. */
  fadeSource?: FadeSource
  onSetStandby?: (cueId: number, entryId: number) => void
  locked?: boolean
  openedEntryId?: number | null
  onRequestUnlock?: () => void
  onReorder?: (entryIds: number[]) => void
  placesByCue?: ReadonlyMap<number, readonly CuePlace[]>
  /** The entries an edit of the show not saved yet is on; the cells' own marks are the Timeline's edits. */
  unsavedEntries?: ReadonlySet<number>
}

/**
 * A stack's **Timeline** (stack-timeline plan D1–D11, §4.2, §4.4): the Table's rows — cues, markers
 * as divider rows, row drag, the lock and the bottom pane — against a column per Look, palette,
 * effect and scenery element the stack applies, derived from the desk's read
 * (`GET …/cue-stacks/{id}/timeline`) by `lib/stackTimeline/`. A filled cell is that cue's own
 * layer, row or change; neighbouring cells draw as one bar, an effect's only on a shared run key.
 *
 * **Editing** (§4.4): a click selects a cell and a second click — or ⏎ over it alone — toggles it
 * (a scenery cell opens its popover, as a filled FX cell opens its run's and a rig cell its state);
 * ⏎ over several toggles them, ⌫ turns the selection off and hands its rig cells back, a run's top or foot drags to fill or empty the cells it crosses — an FX cell filled
 * from a neighbour joins its run — and the bar's *On · Off · Fill ↓ · Replace with… · Settings…* act
 * on a range, as does a cell's context menu (timeline-rig plan D17). A rig cell's state copies (⌘C),
 * pastes (⌘V), drags from either edge and fills down as `stateCopy` ops the desk resolves (§3.3).
 * **Every gesture is one request** to `timeline/edit` (`useTimelineEdits`), drawn as it is made and
 * marked only where the desk is behind or alone can say (`docs/ui-saving.md`); nothing is sent to
 * the stage, and the desk makes it a History entry of its own, which the toast's *Undo* and the
 * desk's ⌘Z take back (D23). Locked, the cells read and every write asks to unlock.
 *
 * **Cue #, Name, Fade and Follow are the Table's cells** (`useCueFieldColumns`), edited as the
 * Table edits them; the kit owns their keys, and the Timeline's ⏎ and ⌫ reach only its own columns
 * (`surfaceColumn`), and only while the selection holds no field. Locked, a click on one selects its row.
 *
 * Headers carry a menu and drag within their kind (D20); Row B has *Changes only* and the density
 * (D21, D22), per window.
 *
 * While this window's *Editor* toggle is on, `CueEditorPane` is drawn under the grid: one selected
 * cell shows its cue at its column's tab, and a range over several cues a blank state at the same
 * height (C2). The bar carries the cue action set over the selected cues, as the Table's does.
 */
export function StackTimeline({
  stack,
  projectId,
  activeEntryId,
  standbyEntryId,
  fadeStackId,
  fadeSource,
  onSetStandby,
  locked = false,
  openedEntryId,
  onRequestUnlock,
  onReorder,
  placesByCue,
  unsavedEntries,
}: StackTimelineProps) {
  const navigate = useNavigate()
  const { data: timelineReadData, fulfilledTimeStamp: timelineRead } = useCueStackTimelineQuery({ projectId, stackId: stack.id })
  /** The stack's rig columns (timeline-rig plan §3.1) and each cue's cell in them (§3.2). */
  const { data: rigReadData, fulfilledTimeStamp: rigReadAt } = useCueStackTimelineRigQuery({ projectId, stackId: stack.id })
  const { data: storedRig } = useCueStackRigColumnsQuery({ projectId, stackId: stack.id })
  const [setRigColumns] = useSetCueStackRigColumnsMutation()
  /** The stack's Move in dark plan — the *Dark* column's spans and each target's read-out. */
  const { data: darkReadData } = useCueStackMoveInDarkQuery({ projectId, stackId: stack.id })
  const { data: fixtures } = useVisibleFixtureListQuery()
  const { data: groups } = useGroupListQuery()
  const { data: elements } = useStageElementListQuery(projectId)
  const deskSelection = useDeskSelection()
  const { data: palettes } = usePaletteListQuery({ projectId })
  /** A generic colour palette's colour, as its busk pad draws it; a per-fixture one has none. */
  const swatches = useMemo(
    () => new Map((palettes ?? []).flatMap((p) => (p.isGeneric ? [[p.id, paletteRowsSwatch(p.rows)] as const] : []))),
    [palettes],
  )

  const orderStore = timelineColumnOrderStore(stack.id)
  const order = useSyncExternalStore(orderStore.subscribe, orderStore.getSnapshot, orderStore.getServerSnapshot)
  const filters = useSyncExternalStore(timelineFiltersStore.subscribe, timelineFiltersStore.getSnapshot, timelineFiltersStore.getServerSnapshot)
  const extraStore = timelineExtraColumnsStore(stack.id)
  const extras = useSyncExternalStore(extraStore.subscribe, extraStore.getSnapshot, extraStore.getServerSnapshot)

  /** The rig as the timeline reads it: each cell's parent, each fixture's cells, each group's members. */
  const rig = useMemo(() => {
    const parentByCell = new Map<string, string>()
    const cellsOf = new Map<string, string[]>()
    for (const fixture of fixtures ?? []) {
      const cells = (fixture.elements ?? []).map((e) => e.key)
      cellsOf.set(fixture.key, cells)
      for (const cell of cells) parentByCell.set(cell, fixture.key)
    }
    const members = new Map((groups ?? []).map((g) => [g.name, g.memberKeys ?? []]))
    return { parentByCell, cellsOf, members }
  }, [fixtures, groups])

  /** What a gesture's result is worked out from in this window, besides the stack. */
  const predictFrom = useMemo<PredictContext>(() => {
    const byId = new Map((palettes ?? []).map((p) => [p.id, { ...p, rows: p.rows ?? [] }]))
    return {
      rig: {
        members: (group) => rig.members.get(group),
        cellsOf: (fixture) => rig.cellsOf.get(fixture),
        parentOf: (key) => rig.parentByCell.get(key),
      },
      palette: (id) => byId.get(id),
      look: (id) =>
        timelineReadData?.entries.flatMap((e) => e.layers).find((l) => l.source.kind === 'LOOK' && l.source.id === id)?.source ??
        cachedLook(projectId, id),
      fxNamed: (uuid) => {
        const copied = timelineClipboard.getSnapshot()?.cells.find((c) => c.column.kind === 'fx' && c.column.fxUuid === uuid)?.column
        return copied?.kind === 'fx' ? copied : undefined
      },
    }
  }, [palettes, projectId, rig, timelineReadData])
  const reads = useMemo(() => ({ timeline: timelineReadData, rig: rigReadData, dark: darkReadData }), [darkReadData, rigReadData, timelineReadData])
  const edits = useTimelineEdits(projectId, stack.id, reads, predictFrom)
  const { timeline, rig: rigRead, dark: darkPlan, waiting } = edits.view
  /** When the stack's cues were last read or answered: a dry run over older ones is asked again. */
  const readVersion = `${timelineRead ?? 0}|${rigReadAt ?? 0}|${edits.version}`
  /** The cells to mark as not saved: none while saves keep up. */
  const saves = useSaveState()
  const { phase, paused } = saves
  const readOnlyReason = locked ? LOCKED_REASON : paused ? saveWords(saves) : null
  const unsaved = phase === 'idle' || phase === 'saving' ? null : edits.view.unsaved

  const names = useMemo<TimelineNames>(() => {
    const fixtureNames = new Map((fixtures ?? []).map((f) => [f.key, f.name]))
    const byUuid = new Map((elements ?? []).map((e) => [e.uuid, e]))
    return {
      target: (t: CueTarget) => (t.type === 'fixture' ? (fixtureNames.get(t.key) ?? t.key) : t.key),
      element: (uuid) => {
        const element = byUuid.get(uuid)
        return element == null ? undefined : { name: element.name, kind: element.kind.toLowerCase() }
      },
      members: (group) => rig.members.get(group),
      parentOf: (key) => rig.parentByCell.get(key),
    }
  }, [elements, fixtures, rig])

  /**
   * The desk selection's heads, groups expanded through the cached group list, as the desk's
   * parent↔cell rule meets a layer's: a selected fixture reaches its cells, and a selected cell is
   * reached by a layer on its parent.
   */
  const selectionHeads = useMemo(() => {
    const heads = new Set<string>()
    const add = (key: string) => {
      heads.add(key)
      for (const cell of rig.cellsOf.get(key) ?? []) heads.add(cell)
      const parent = rig.parentByCell.get(key)
      if (parent != null) heads.add(parent)
    }
    for (const target of deskSelection) {
      if (target.type === 'group') for (const key of rig.members.get(target.key) ?? [target.key]) add(key)
      else add(target.key)
    }
    return heads
  }, [deskSelection, rig])
  const selectionOn = filters.selectionOnly && selectionHeads.size > 0

  const derivedColumns = useMemo(() => (timeline == null ? [] : deriveColumns(timeline, names, order)), [names, order, timeline])
  /**
   * The stored list says which rig columns there are and in what order; the read, when it agrees,
   * adds each one's heads. A write lands in the list first, so until the read catches up the list
   * is drawn alone.
   */
  const storedRigColumns = useMemo(() => (storedRig?.stackId === stack.id ? storedRig.columns : undefined), [stack.id, storedRig])
  const rigShown = useMemo(() => {
    const read = rigRead?.stackId === stack.id ? rigRead : undefined
    if (storedRigColumns == null || read == null) return read
    const same = read.columns.length === storedRigColumns.length && read.columns.every((c, i) => c.id === storedRigColumns[i].id)
    return same ? read : undefined
  }, [rigRead, stack.id, storedRigColumns])
  const rigColumnList = useMemo(() => deriveRigColumns(rigShown, storedRigColumns), [rigShown, storedRigColumns])
  const allColumns = useMemo(
    () => [...withExtraColumns(derivedColumns, extras, names, order), ...rigColumnList],
    [derivedColumns, extras, names, order, rigColumnList],
  )
  // An added column the stack now fills is derived like any other: the window lets go of it.
  useEffect(() => {
    if (extras.length === 0 || timeline == null || timeline.stackId !== stack.id) return
    const kept = extras.filter((e) => !extraIsDerived(e, derivedColumns))
    if (kept.length !== extras.length) extraStore.set(kept)
  }, [derivedColumns, extraStore, extras, stack.id, timeline])
  const hiddenScenery = useMemo(() => new Set(filters.hiddenScenery), [filters.hiddenScenery])
  const facet = useMemo(
    () => ({ family: filters.family, selectionHeads: selectionOn ? selectionHeads : null, hiddenScenery }),
    [filters.family, hiddenScenery, selectionHeads, selectionOn],
  )
  const sceneryColumns = useMemo(() => allColumns.filter((c) => c.kind === 'scenery'), [allColumns])
  const kinds = useMemo(() => new Set(filters.kinds), [filters.kinds])
  /** The columns a header's *Hide* took away in this window (D20); scenery hides through its chip's pick. */
  const hiddenHere = useMemo(() => {
    const hidden = new Set(filters.hiddenColumns[stack.id] ?? [])
    return allColumns.filter((c) => hidden.has(c.id)).map((c) => c.id)
  }, [allColumns, filters.hiddenColumns, stack.id])
  const visibleColumns = useMemo(() => {
    const hidden = new Set(hiddenHere)
    return hidden.size === 0 ? allColumns : allColumns.filter((c) => !hidden.has(c.id))
  }, [allColumns, hiddenHere])
  const filtered = useMemo(() => filterColumns(visibleColumns, { kinds, ...facet }), [visibleColumns, facet, kinds])
  const shown = useReusedById(filtered)
  const counts = useMemo(() => kindCounts(visibleColumns, facet), [visibleColumns, facet])
  const grid = useMemo<TimelineCells>(() => (timeline == null ? new Map() : deriveCells(timeline, shown)), [shown, timeline])
  /** Each cue entry's cue entry above it, markers skipped: what an effect cell's ◆ names the change against. */
  const previousEntry = useMemo(() => {
    const out = new Map<number, number>()
    const cues = stack.cues.filter(isCueRow)
    cues.forEach((c, i) => i > 0 && out.set(c.entryId, cues[i - 1].entryId))
    return out
  }, [stack.cues])
  const marks = useMemo<TimelineRuns>(
    () => (timeline == null ? { cue: new Map(), marker: new Map() } : deriveRuns(timeline, shown, grid)),
    [grid, shown, timeline],
  )
  const rigGrid = useMemo<TimelineRigCells>(() => deriveRigCells(rigShown), [rigShown])
  /** Each shown rig column's joins down the cue entries (D8), and the markers a joined bar passes. */
  const rigMarks = useMemo(() => {
    const order = stack.cues.filter(isCueRow).map((c) => c.entryId)
    const byColumn = new Map<string, Map<number, RigRunMark>>()
    const through = new Map<string, Set<number>>()
    for (const column of shown) {
      if (column.kind !== 'rig') continue
      const runs = rigRuns(order, rigGrid, column.id, filters.family)
      byColumn.set(column.id, runs)
      const passed = new Set<number>()
      let seenCue = false
      stack.cues.forEach((entry, i) => {
        if (isCueRow(entry)) {
          seenCue = true
          return
        }
        const next = stack.cues.slice(i + 1).find(isCueRow)
        const mark = next == null ? undefined : runs.get(next.entryId)
        if (seenCue && mark != null && !mark.start) passed.add(entry.entryId)
      })
      through.set(column.id, passed)
    }
    return { byColumn, through }
  }, [filters.family, rigGrid, shown, stack.cues])

  /** *Changes only* (D22): the cells equal to the cue above's, dimmed. */
  const unchanged = useMemo(
    () =>
      filters.changesOnly
        ? unchangedCells(stack.cues.filter(isCueRow).map((c) => c.entryId), shown, grid, rigGrid, filters.family)
        : null,
    [filters.changesOnly, filters.family, grid, rigGrid, shown, stack.cues],
  )

  const dark = useMemo(() => darkColumn(darkPlan, stack.cues.map((e) => e.entryId)), [darkPlan, stack.cues])
  const darkByEntry = useMemo(
    () => new Map<number, MoveInDarkPlanEntry>((darkPlan?.rigLoaded ? darkPlan.entries : []).map((e) => [e.entryId, e])),
    [darkPlan],
  )
  /** Drawn while the plan has a span or a read-out to show. */
  const darkShown = dark.spans.length > 0 || [...darkByEntry.values()].some((e) => darkCellShows(darkCellOf(e)))

  // ── Editing (§4.4) ────────────────────────────────────────────────────────────────────────────
  const cueOrder = useMemo<TimelineCueRef[]>(() => stack.cues.filter(isCueRow).map((c) => ({ entryId: c.entryId, cueId: c.id })), [stack.cues])
  const byId = useMemo(() => new Map(allColumns.map((c) => [c.id, c])), [allColumns])
  const cueLabel = useCallback(
    (cueId: number) => {
      const cue = stack.cues.find((c): c is CueStackCueRow => isCueRow(c) && c.id === cueId)
      return cue == null ? `cue ${cueId}` : cue.cueNumber ? `Q${cue.cueNumber}` : cue.name
    },
    [stack.cues],
  )
  /** One place's label — a cue placed twice in the stack is two places. */
  const entryLabel = useCallback(
    (entryId: number) => {
      const cue = stack.cues.find((c): c is CueStackCueRow => isCueRow(c) && c.entryId === entryId)
      return cue == null ? `entry ${entryId}` : cue.cueNumber ? `Q${cue.cueNumber}` : cue.name
    },
    [stack.cues],
  )
  const cuesWords = useCallback((ids: readonly number[]) => cueRangeWords(cueOrder, ids, cueLabel), [cueLabel, cueOrder])
  /** A rig target as its column names it, else as the rig does. */
  const rigTargetName = useCallback(
    (target: CueTarget) =>
      rigColumnList.find((c) => c.rig?.target.type === target.type && c.rig.target.key === target.key)?.name ?? names.target(target),
    [names, rigColumnList],
  )
  const [unlockAsked, setUnlockAsked] = useState(false)
  const askToUnlock = useCallback(() => setUnlockAsked(true), [])
  /** Locked, a write asks to unlock — where the lock is the operator's to lift. */
  const refuseVerb = locked && onRequestUnlock ? askToUnlock : undefined
  /** The Timeline's clipboard, shared by the desk's windows on this machine (D16). */
  const clip = useSyncExternalStore(timelineClipboard.subscribe, timelineClipboard.getSnapshot, timelineClipboard.getServerSnapshot)
  /** Each FX row by its uuid, what an FX op names: this stack's, and a copied one from another stack by the clipboard. */
  const fxByUuid = useMemo(() => {
    const byUuid = new Map<string, Parameters<typeof fxColumnId>[0]>((timeline?.entries ?? []).flatMap((e) => e.fx.map((fx) => [fx.uuid, fx] as const)))
    for (const cell of clip?.cells ?? []) if (cell.column.kind === 'fx' && !byUuid.has(cell.column.fxUuid)) byUuid.set(cell.column.fxUuid, cell.column)
    return byUuid
  }, [clip, timeline])
  const columnOfOp = useCallback(
    (op: TimelineEditOp) => {
      if (op.op === 'layerOn' || op.op === 'layerOff') {
        return byId.get(recordColumnId(op.source.kind === 'LOOK' ? 'look' : 'palette', op.source.id, op.target ?? null))
      }
      if (op.op === 'scenerySet' || op.op === 'sceneryClear') return byId.get(sceneryColumnId(op.elementUuid))
      if (op.op === 'fxOn') {
        const fx = op.effect ?? (op.fromFxUuid == null ? undefined : fxByUuid.get(op.fromFxUuid))
        if (fx == null) return undefined
        const to = op.target == null ? fx : { ...fx, targetType: op.target.type, targetKey: op.target.key }
        const id = fxColumnId(to)
        // A copy onto a target with no such column yet names the column it makes.
        const sub = names.target({ type: to.targetType, key: to.targetKey } as CueTarget)
        const made: TimelineColumn = { id, kind: 'fx', name: fx.fxType, sub, families: [], heads: [], sourceId: null, target: null }
        return byId.get(id) ?? made
      }
      if (op.op === 'fxOff' || op.op === 'breakRun' || op.op === 'joinRun') {
        const fx = fxByUuid.get(op.fxUuid)
        return fx == null ? undefined : byId.get(fxColumnId(fx))
      }
      return undefined
    },
    [byId, fxByUuid, names],
  )
  const { send, settled, resolve, copy: putOnClipboard } = edits
  /** One gesture as one request, its toast naming what it did; answers the desk's reply, or null when it refused. */
  const sendGesture = useCallback(
    (ops: TimelineEditOp[], label?: string, options?: { held?: boolean }) =>
      send(
        ops,
        (answer) => {
          const copies = describeStateCopies(ops, answer, rigTargetName, cuesWords)
          const rest = ops.filter((op) => op.op !== 'stateCopy')
          if (copies == null) return describeEdit(ops, answer, columnOfOp, cuesWords, label)
          return rest.length === 0 ? copies : `${describeEdit(rest, answer, columnOfOp, cuesWords, label)} ${copies}`
        },
        options,
      ),
    [columnOfOp, cuesWords, rigTargetName, send],
  )
  const gesture = useCallback((ops: TimelineEditOp[], label?: string) => void sendGesture(ops, label), [sendGesture])

  const [sceneryEdit, setSceneryEdit] = useState<{ entryId: number; columnId: string } | null>(null)
  const [fxEdit, setFxEdit] = useState<{ entryId: number; columnId: string } | null>(null)
  const [rigEdit, setRigEdit] = useState<{ entryId: number; columnId: string } | null>(null)
  const [fxPick, setFxPick] = useState<{ entryId: number; columnId: string } | null>(null)
  const [drag, setDrag] = useState<{ columnId: string; fromEntryId: number; toEntryId: number; edge: RunEdge; x: number; y: number } | null>(null)
  const dragColumn = drag == null ? null : (byId.get(drag.columnId) ?? null)
  // Keyed on the rows the drag spans, not the pointer, so a move within one row rebuilds no cells.
  const dragFrom = drag?.fromEntryId ?? null
  const dragTo = drag?.toEntryId ?? null
  const dragEdge = drag?.edge ?? 'bottom'
  const dragColumnId = drag?.columnId ?? null
  const dragGhosts = useMemo(
    () =>
      dragFrom == null || dragTo == null || dragColumn == null || dragColumn.kind === 'rig'
        ? null
        : dragPlan(cueOrder, grid, dragColumn, dragFrom, dragTo, dragEdge),
    [cueOrder, dragColumn, dragEdge, dragFrom, dragTo, grid],
  )
  /**
   * A rig cell's drag (timeline-rig plan D14): its state pasted into each cue crossed, the ghosts the
   * desk's dry run of exactly that paste, drawn on the cells it would change.
   */
  const rigDrag = useMemo(
    () =>
      dragFrom == null || dragTo == null || dragColumn?.kind !== 'rig'
        ? []
        : rigDragOps(cueOrder, dragColumn, dragFrom, dragTo, filters.family),
    [cueOrder, dragColumn, dragFrom, dragTo, filters.family],
  )
  // A change not saved is not on the desk, so a dry run waits for it.
  const checkable = (ops: TimelineEditOp[]) => (settled ? (resolve(ops) ?? []) : [])
  const rigDragCheck = useTimelineCheck(projectId, stack.id, checkable(rigDrag), readVersion)
  const rigDragGhosts = useMemo(() => {
    if (dragFrom == null || dragTo == null || rigDrag.length === 0) return null
    const changed = rigGhosts(rigDrag, rigDragCheck?.answer ?? null)
    return new Set(rigDragCrossed(cueOrder, dragFrom, dragTo).filter((c) => changed.has(c.cueId)).map((c) => c.entryId))
  }, [cueOrder, dragFrom, dragTo, rigDrag, rigDragCheck])

  const clipHere = useMemo(() => ({ projectId, stackId: stack.id }), [projectId, stack.id])

  const rows = useMemo<TimelineRow[]>(() => {
    const rigGhostCells = rigDragGhosts == null ? null : new Map([...rigDragGhosts].map((id) => [id, 'fill' as const]))
    const ghostCells = dragGhosts ?? rigGhostCells
    const sources = {
      shown,
      grid,
      marks,
      rigGrid,
      rigMarks: rigMarks.byColumn,
      waiting,
      unsaved,
      unchanged,
      clip,
      here: clipHere,
      ghosts: dragColumnId == null || ghostCells == null ? null : { columnId: dragColumnId, cells: ghostCells },
    }
    return stack.cues.map((entry): TimelineRow => {
      const { entryId } = entry
      const base = { id: entryRowId(entryId), entry, dark: darkRowDraw(entryId, dark, darkByEntry.get(entryId), entryLabel) }
      if (!isCueRow(entry)) return { ...base, divider: entry.name, through: markerRowMarks(entryId, marks, rigMarks.through) }
      return {
        ...base,
        ...cueRowState(entry, activeEntryId, standbyEntryId, placesByCue),
        draws: cueRowDraws(entryId, entry.id, previousEntry.get(entryId) ?? null, sources),
      }
    })
  }, [
    activeEntryId,
    clip,
    clipHere,
    dark,
    darkByEntry,
    dragColumnId,
    dragGhosts,
    entryLabel,
    grid,
    marks,
    placesByCue,
    previousEntry,
    rigDragGhosts,
    rigGrid,
    rigMarks,
    shown,
    stack.cues,
    standbyEntryId,
    unchanged,
    unsaved,
    waiting,
  ])

  /** Cue #, Name, Fade and Follow: the Table's cells, edited as the Table edits them. */
  const { columns: fields, dialog: numberDialog } = useCueFieldColumns<TimelineRow>({
    stack,
    projectId,
    nameWidth: `${NAME_COLUMN_PX}px`,
  })
  const fixedPx = [fields.cueNumber, fields.name, fields.fade, fields.follow].reduce((n, c) => n + trackFloor(c.width), 0)

  /**
   * A cell's click. ⌘, ⇧ and ⌘⇧ (or a tap under the Add latch) select by `CellSelection.click`; a
   * plain click selects the cell, or — when it is already the one selected cell — toggles it.
   */
  const clickCellRef = useRef<
    (row: TimelineRow, column: TimelineColumn, select: (e: React.MouseEvent) => void, e: React.MouseEvent) => void
  >(() => {})
  const startDragRef = useRef<(column: TimelineColumn, entryId: number, e: React.PointerEvent, edge: RunEdge) => void>(() => {})
  /** A click on a locked cue field: its row's selection, set below where the sheet is. */
  const selectRowRef = useRef<(id: string, e: React.MouseEvent) => void>(() => {})
  /** A tap on the *Dark* column: the cue its move is for, opened at its Cue tab's Move in dark. */
  const openDarkRef = useRef<(entryId: number) => void>(() => {})

  const move = useCallback(
    (id: string, direction: -1 | 1) => orderStore.set(moveColumn(allColumns, id, direction, shown)),
    [allColumns, orderStore, shown],
  )
  /**
   * A write replaces the whole stored list (§3.1), so none is sent until that list is in: the
   * headers may be drawn from the read alone, and a write built from nothing would clear the rest.
   */
  const rigWritable = storedRigColumns != null
  /** One write of the whole rig column list, built from the stored one; locked, it asks to unlock as every write does. */
  const writeRigRef = useRef<(build: (stored: readonly TimelineRigColumnRef[]) => TimelineRigColumnWrite[]) => void>(() => {})
  writeRigRef.current = (build) => {
    if (locked) {
      refuseVerb?.()
      return
    }
    if (storedRigColumns == null) return
    setRigColumns({ projectId, stackId: stack.id, columns: build(storedRigColumns) })
      .unwrap()
      .catch((e: { data?: { error?: string } }) => toast.error(e?.data?.error ?? 'The rig columns could not be saved'))
  }
  const shownRigIds = useMemo(() => shown.flatMap((c) => (c.rig ? [c.rig.columnId] : [])), [shown])
  const rigHeader = useMemo(
    () => ({
      move: (column: TimelineColumn, direction: -1 | 1) => {
        const id = column.rig?.columnId
        if (id != null) writeRigRef.current((stored) => moveRigColumn(stored, id, direction, shownRigIds))
      },
      remove: (column: TimelineColumn) => {
        const id = column.rig?.columnId
        if (id != null) writeRigRef.current((stored) => removeRigColumn(stored, id))
      },
      toggleHeads: (column: TimelineColumn) => {
        const rig = column.rig
        if (rig != null) writeRigRef.current((stored) => setRigShowHeads(stored, rig.columnId, !rig.showHeads))
      },
    }),
    [shownRigIds],
  )

  /** The header menu's verbs and its drag (D20), set below where the filters and the selection are. */
  const headerActionsRef = useRef<TimelineHeaderActions>({
    move: () => {},
    hide: () => {},
    selectColumn: () => {},
    openSource: () => {},
    remove: () => {},
    drop: () => {},
  })
  /** The header being dragged, so a header of another kind refuses the drop. */
  const headerDragRef = useRef<TimelineColumn | null>(null)

  const rigLoaded = rigShown?.rigLoaded !== false
  const columns = useMemo<SheetColumn<TimelineRow, string>[]>(() => {
    const groupCounts = new Map<TimelineKind, number>()
    for (const c of shown) groupCounts.set(c.kind, (groupCounts.get(c.kind) ?? 0) + 1)
    const fixed = [
      { ...fields.cueNumber, pinned: true },
      { ...fields.name, pinned: true },
      fields.fade,
      fields.follow,
    ].map(
      (field): SheetColumn<TimelineRow, string> =>
        locked && field.cell != null
          ? {
              ...field,
              // Disabled, the cell takes no pointer; this lets a click select its row, as the row head's does.
              cell: (row, props) => (
                <>
                  {field.cell!(row, props)}
                  <span
                    aria-hidden
                    data-locked-field
                    className="pointer-events-auto absolute inset-0 cursor-pointer"
                    onClick={(e) => selectRowRef.current(row.id, e)}
                  />
                </>
              ),
            }
          : field,
    )
    return [
      ...fixed,
      ...shown.map((column, index): SheetColumn<TimelineRow, string> => {
        const swatch = column.kind === 'palette' && column.sourceId != null ? (swatches.get(column.sourceId) ?? null) : null
        return {
        key: column.id,
        label: `${column.name} · ${column.sub}`,
        width: `${columnPx(column, filters.density)}px`,
        gutter: false,
        windowed: true,
        group: {
          key: column.kind,
          label: (
            <>
              <i aria-hidden className={cn('size-2 shrink-0 rounded-[2px]', KIND_SWATCH[column.kind])} />
              {KIND_LABEL[column.kind]} · {groupCounts.get(column.kind)}
            </>
          ),
        },
        header: (
          <TimelineHeader
            column={column}
            swatch={swatch}
            canLeft={(column.kind !== 'rig' || rigWritable) && index > 0 && shown[index - 1].kind === column.kind}
            canRight={(column.kind !== 'rig' || rigWritable) && index < shown.length - 1 && shown[index + 1].kind === column.kind}
            canRemove={(column.kind === 'rig' && rigWritable) || column.extra === true}
            canDrag={column.kind !== 'rig' || rigWritable}
            actions={headerActionsRef}
            dragging={headerDragRef}
            onToggleHeads={
              column.kind === 'rig' && rigWritable && (column.rig?.heads.length ?? 0) > 1 ? () => rigHeader.toggleHeads(column) : undefined
            }
          />
        ),
        // Every cue row has the cell, filled or not: an empty one selects too, and opens its cue.
        value: (row) => (isCueRow(row.entry) ? row.entry.entryId : undefined),
        cell: (row, props) => {
          const draw = cellDrawAt(row.draws, column.id)
          const { waiting, unsaved, unchanged, copied } = draw
          const own = {
            column,
            waiting,
            unsaved,
            unchanged,
            copied,
            onClick: (e: React.MouseEvent) => clickCellRef.current(row, column, props.onBeginEdit, e),
          }
          return column.kind === 'rig' ? (
            <TimelineRigCellView
              {...own}
              width={columnPx(column, filters.density)}
              cell={draw.rigCell}
              family={filters.family}
              mark={draw.rigMark}
              ghost={draw.ghost != null}
              onHandle={!locked && column.rig?.hidden !== true ? (e) => startDragRef.current(column, row.entry.entryId, e, 'bottom') : undefined}
            />
          ) : (
            <TimelineCellView
              {...own}
              swatch={swatch}
              cell={draw.cell}
              mark={draw.mark}
              previous={draw.previous}
              ghost={draw.ghost}
              onHandle={
                !locked && column.kind !== 'scenery' ? (e, edge) => startDragRef.current(column, row.entry.entryId, e, edge) : undefined
              }
            />
          )
        },
        dividerCell: (row) => <TimelineMarkerCell column={column} mark={row.through?.get(column.id)} />,
        cellTitle: (row) => {
          const { cell, rigCell } = cellDrawAt(row.draws, column.id)
          return column.kind === 'rig'
            ? rigCellTitle(column, rigCell, cueOf(row), filters.family, rigLoaded)
            : cellTitle(column, cell, cueOf(row))
        },
        }
      }),
      ...(darkShown
        ? [
            {
              key: DARK_COLUMN,
              label: 'Dark',
              width: `${DARK_COLUMN_PX}px`,
              group: { key: DARK_COLUMN, label: 'Move in dark' },
              bleed: true,
              value: () => undefined,
              display: (row: TimelineRow) => (
                <TimelineDarkCell entryId={row.entry.entryId} dark={row.dark} onOpen={(entryId) => openDarkRef.current(entryId)} />
              ),
              dividerCell: (row: TimelineRow) => <TimelineDarkSegments marks={row.dark?.marks} lanes={row.dark?.lanes ?? 0} />,
            } satisfies SheetColumn<TimelineRow, string>,
          ]
        : []),
    ]
  }, [darkShown, fields, filters.density, filters.family, locked, rigHeader, rigLoaded, rigWritable, shown, swatches])

  const permission = useMemo(() => ({ entry: !locked, clear: !locked }), [locked])
  const copy = useCallback(
    (cellCount: number) => {
      if (locked) return { setTitle: LOCKED_REASON, clearTitle: LOCKED_REASON }
      const cells = `${cellCount} selected cell${cellCount === 1 ? '' : 's'}`
      return { setTitle: `Set the ${cells} (Enter)`, clearTitle: `Clear the ${cells} (Backspace)` }
    },
    [locked],
  )
  const fieldDisabled = useCallback((_row: TimelineRow, col: string) => readOnlyReason != null && isFieldKey(col), [readOnlyReason])
  const surfaceColumn = useCallback((col: string) => !isFieldKey(col), [])
  /**
   * Locked, ⏎ asks to unlock — Enter alone, as on the Table: while a show is locked
   * `useTransportKeys` owns Backspace (BACK) and a typed `l` (the lock toggle).
   */
  const refuseKey = useMemo(() => {
    if (!locked || !onRequestUnlock) return undefined
    return ({ key }: SheetKeyRefusal) => {
      if (key !== 'Enter') return false
      setUnlockAsked(true)
      return true
    }
  }, [locked, onRequestUnlock])

  const activateRef = useRef<() => void>(() => {})
  const clearRef = useRef<() => void>(() => {})
  const onActivate = useCallback(() => activateRef.current(), [])
  const onClearCells = useCallback(() => clearRef.current(), [])
  const sheet = useSheet<TimelineRow, string>({
    rows,
    columns,
    permission,
    copy,
    onRefused: refuseKey,
    onActivate,
    onClearCells,
    surfaceColumn,
    cellDisabled: fieldDisabled,
    noun: 'cue',
    rowName: (row) => (cueOf(row).cueNumber ? `Q${cueOf(row).cueNumber}` : cueOf(row).name),
  })
  const { selectedRows, cellCount, setRows, scrollTo, cellSelection } = sheet
  selectRowRef.current = sheet.tableProps.onRowClick

  // A filter that hides a column lets go of its selected cells, which would otherwise read as empty.
  const shownIds = useMemo(() => new Set(shown.map((c) => c.id)), [shown])
  useEffect(() => {
    const kept = cellSelection.cells.filter((cell) => !byId.has(cell.col) || shownIds.has(cell.col))
    if (kept.length === cellSelection.cells.length) return
    if (kept.length === 0) cellSelection.clear()
    else cellSelection.place(kept, { anchor: kept[0], head: kept[kept.length - 1] })
  }, [byId, cellSelection, shownIds])

  /** The selected cells of cue rows, any column. */
  const selectedCells = useMemo<TimelineCellAddress[]>(
    () =>
      cellSelection.cells.flatMap((cell) => {
        const entryId = entryOfRow(String(cell.rowId))
        return entryId != null && byId.has(cell.col) ? [{ entryId, columnId: cell.col }] : []
      }),
    [byId, cellSelection.cells],
  )
  /** The selected cells the verbs edit — Look, palette, FX and scenery cells of cue rows. */
  const addresses = useMemo(() => selectedCells.filter((a) => editsColumn(byId.get(a.columnId)!)), [byId, selectedCells])
  /** The selected rig cells: what Copy, Paste and a rig Fill ↓ act on. */
  const rigSelected = useMemo(() => rigAddresses(cueOrder, shown, selectedCells), [cueOrder, selectedCells, shown])
  const pasteGrid = useMemo<TimelinePasteGrid>(
    () => ({ projectId, stackId: stack.id, order: cueOrder, shown, cells: grid }),
    [cueOrder, grid, projectId, shown, stack.id],
  )
  const paste = useMemo(() => timelinePasteOps(clip, pasteGrid, selectedCells), [clip, pasteGrid, selectedCells])
  const pasteOps = paste.ops
  const pasteCheck = useTimelineCheck(projectId, stack.id, locked ? [] : checkable(pasteOps), readVersion)
  const copyable = useMemo(() => timelineCopy(pasteGrid, selectedCells, filters.family) != null, [filters.family, pasteGrid, selectedCells])
  const verbState = useMemo<TimelineVerbState>(() => {
    const layerColumns = new Set(addresses.map((a) => a.columnId).filter((id) => {
      const kind = byId.get(id)?.kind
      return kind === 'look' || kind === 'palette'
    }))
    let replace: TimelineVerbState['replace'] = null
    if (layerColumns.size === 1 && addresses.every((a) => layerColumns.has(a.columnId))) {
      const column = byId.get([...layerColumns][0])!
      const cueIds = addresses.flatMap((a) =>
        cellAt(grid, a.entryId, a.columnId).filled != null ? cueOrder.filter((c) => c.entryId === a.entryId).map((c) => c.cueId) : [],
      )
      if (cueIds.length > 0 && column.sourceId != null) replace = { column, cueIds }
    }
    return {
      copy: copyable,
      paste: pasteOps,
      pasteRefusal: paste.refusal,
      pasteCut: clip?.cut === true,
      pasteCheck,
      clearOwn: rigClearOps(cueOrder, shown, rigGrid, rigSelected, filters.family),
      on: onOps(cueOrder, grid, byId, addresses),
      off: offOps(cueOrder, grid, byId, addresses),
      fillDown: [...fillDownOps(cueOrder, grid, byId, addresses), ...rigFillDownOps(cueOrder, shown, rigSelected, filters.family)],
      replace,
      layers: selectedLayers(cueOrder, grid, byId, addresses),
      picker: pickerCell(cueOrder, grid, byId, addresses),
    }
  }, [addresses, byId, clip?.cut, copyable, cueOrder, filters.family, grid, paste.refusal, pasteCheck, pasteOps, rigGrid, rigSelected, shown])

  /**
   * ⌘C and ⌘X: the selected cells onto the clipboard, the family segment as its mask. A copy works
   * locked; a cut, a move, asks to unlock. Either replaces the clipboard, and so ends a cut waiting.
   */
  const copyCells = (cut = false) => {
    const copied = timelineCopy(pasteGrid, selectedCells, filters.family, cut)
    if (copied == null) return false
    if (cut && locked) {
      refuseVerb?.()
      return true
    }
    putOnClipboard(copied)
    const count = `${copied.cells.length} cell${copied.cells.length === 1 ? '' : 's'}`
    toast(cut ? `Cut ${count}: paste to move ${copied.cells.length === 1 ? 'it' : 'them'}, Esc to cancel` : `Copied ${count}`, {
      id: `timeline-copy-${stack.id}`,
    })
    return true
  }
  /** ⌘V: the clipboard into the selected cells, one request; a cut's paste turns its sources off in it too. */
  const pasteCells = () => {
    if (pasteOps.length === 0) return false
    if (locked) {
      refuseVerb?.()
      return true
    }
    const cut = clip?.cut === true ? clip : null
    if (cut != null) timelineClipboard.set(null)
    void sendGesture(pasteOps, cut ? 'Moved' : 'Pasted').then((answer) => {
      // Not moved after all, so the cut still waits.
      if (answer == null && cut != null && timelineClipboard.getSnapshot() == null) putOnClipboard(cut)
    })
    return true
  }

  /** *On* with nothing to copy (D19): an FX column's picker, or a scenery element's states. */
  const openPicker = (address: TimelineCellAddress) => {
    const column = byId.get(address.columnId)
    if (column?.kind === 'scenery') setSceneryEdit(address)
    else if (column?.kind === 'fx') setFxPick(address)
  }
  /** A cell's own edit — its popover, else its toggle: what a second click on it and ⏎ over it alone do. */
  const editCell = (entryId: number, column: TimelineColumn) => {
    if (column.kind === 'rig') {
      if (column.rig != null && !column.rig.hidden && rigLoaded) setRigEdit({ entryId, columnId: column.id })
      return
    }
    if (!editsColumn(column)) return
    if (locked) {
      refuseVerb?.()
      return
    }
    if (column.kind === 'scenery') {
      setSceneryEdit({ entryId, columnId: column.id })
      return
    }
    if (column.kind === 'fx' && cellAt(grid, entryId, column.id).filled != null) {
      setFxEdit({ entryId, columnId: column.id })
      return
    }
    const toggle = toggleOps(cueOrder, grid, column, entryId)
    if (toggle.length === 0 && column.kind === 'fx') setFxPick({ entryId, columnId: column.id })
    else gesture(toggle)
  }
  activateRef.current = () => {
    if (selectedCells.length === 1) {
      const column = byId.get(selectedCells[0].columnId)
      if (column != null) editCell(selectedCells[0].entryId, column)
      return
    }
    if (addresses.length === 0) return
    const allFilled = addresses.every((a) => cellAt(grid, a.entryId, a.columnId).filled != null)
    if (!allFilled && verbState.on.length === 0 && verbState.picker != null) {
      if (locked) refuseVerb?.()
      else openPicker(verbState.picker)
      return
    }
    gesture(allFilled ? verbState.off : verbState.on)
  }
  clearRef.current = () => gesture([...verbState.off, ...verbState.clearOwn], 'Clear own rows')

  const soleCell = cellCount === 1 ? `${cellSelection.cells[0].rowId}|${cellSelection.cells[0].col}` : null
  clickCellRef.current = (row, column, select, e) => {
    // A modified click is the Timeline's own, never forwarded to `select` (which would apply it a
    // second time), and never the sole cell's toggle: a ⌘-click there deselects, writing nothing.
    const { intent, detail } = cellClickIntent(e, sheet.addLatch.on)
    if (intent !== 'replace') {
      sheet.clickCell({ rowId: row.id, col: column.id }, intent, detail)
      return
    }
    if (soleCell !== `${row.id}|${column.id}`) {
      select(e)
      return
    }
    editCell(row.entry.entryId, column)
  }

  startDragRef.current = (column, entryId, e, edge) => {
    e.preventDefault()
    e.stopPropagation()
    setDrag({ columnId: column.id, fromEntryId: entryId, toEntryId: entryId, edge, x: e.clientX, y: e.clientY })
  }
  // The drag follows the pointer over the rows; its release is one request.
  const dragRef = useRef(drag)
  dragRef.current = drag
  const finishDragRef = useRef<() => void>(() => {})
  finishDragRef.current = () => {
    const current = dragRef.current
    setDrag(null)
    if (current == null) return
    const column = byId.get(current.columnId)
    if (column?.kind === 'rig') gesture(rigDragOps(cueOrder, column, current.fromEntryId, current.toEntryId, filters.family))
    else if (column != null) gesture(dragOps(cueOrder, grid, column, current.fromEntryId, current.toEntryId, current.edge))
  }
  const dragging = drag != null
  useEffect(() => {
    if (!dragging) return
    const onMove = (e: PointerEvent) => {
      const row = document.elementFromPoint(e.clientX, e.clientY)?.closest('[data-row-id]')?.getAttribute('data-row-id') ?? null
      const entryId = row == null ? null : entryOfRow(row)
      setDrag((d) =>
        d == null ? d : { ...d, x: e.clientX, y: e.clientY, toEntryId: entryId != null && cueOrder.some((c) => c.entryId === entryId) ? entryId : d.toEntryId },
      )
    }
    const onUp = () => finishDragRef.current()
    const onCancel = () => setDrag(null)
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setDrag(null)
    window.addEventListener('pointermove', onMove)
    window.addEventListener('pointerup', onUp)
    window.addEventListener('pointercancel', onCancel)
    window.addEventListener('keydown', onKey)
    return () => {
      window.removeEventListener('pointermove', onMove)
      window.removeEventListener('pointerup', onUp)
      window.removeEventListener('pointercancel', onCancel)
      window.removeEventListener('keydown', onKey)
    }
  }, [cueOrder, dragging])

  useTimelineCommandKeys({
    guarded: (e) => activeKeyRegion() != null || keyTargetIsGuarded(e.target) || editorIsOpen(),
    onFillDown: () => {
      if (addresses.length === 0 && rigSelected.length === 0) return false
      if (locked) refuseVerb?.()
      else gesture(verbState.fillDown)
      return true
    },
    onCopy: () => copyCells(),
    onCut: () => copyCells(true),
    onPaste: pasteCells,
    onEscape: () => {
      if (clip?.cut !== true || clip.projectId !== projectId || clip.stackId !== stack.id) return false
      timelineClipboard.set(null)
      return true
    },
  })

  // ── The pane (C2): one selected cue shows in it, at the selected cell's column's tab. ──
  const sheetRef = useRef<HTMLDivElement>(null)
  const paneOpen = useCuePaneOpen()
  const paneContent = useReused(useHeldPaneContent(paneContentOf(selectedRows), sheet.marqueeDragging))
  const singleCell = cellCount === 1 ? cellSelection.cells[0] : null
  const cellKind = singleCell == null ? null : (shown.find((c) => c.id === singleCell.col)?.kind ?? null)
  const [tabRequest, setTabRequest] = useState<{ key: string; tab: CueEditorTab; section?: 'moveInDark'; seq: number } | null>(null)
  const cellKey = singleCell == null || cellKind == null ? null : `${singleCell.rowId}|${singleCell.col}`
  /** One selected rig cell narrows the pane's Values tab to its fixture or group (D15). */
  const valuesFocus = singleCell == null || cellKind !== 'rig' ? null : (byId.get(singleCell.col)?.rig?.target ?? null)
  useEffect(() => {
    if (cellKey == null || cellKind == null) return
    setTabRequest((prev) => (prev?.key === cellKey ? prev : { key: cellKey, tab: PANE_TAB[cellKind], seq: (prev?.seq ?? 0) + 1 }))
  }, [cellKey, cellKind])

  openDarkRef.current = (entryId) => {
    const rowId = entryRowId(entryId)
    cuePaneOpenStore.set(true)
    setRows([rowId])
    scrollTo(rowId)
    setTabRequest((prev) => ({ key: `${rowId}|${DARK_COLUMN}`, tab: 'cue', section: 'moveInDark', seq: (prev?.seq ?? 0) + 1 }))
  }

  const paneRowId = paneOpen && paneContent.kind === 'cue' ? paneContent.rowId : null
  // A Dark tap's tab request is for the row it opened; once the pane leaves that row it lapses.
  useEffect(() => {
    setTabRequest((request) =>
      request != null && request.key.endsWith(`|${DARK_COLUMN}`) && request.key !== `${paneRowId}|${DARK_COLUMN}` ? null : request,
    )
  }, [paneRowId])
  const keepPaneRowInView = useCallback(() => {
    if (paneRowId == null) return
    sheetRef.current?.querySelector(`[data-row-id="${paneRowId}"]`)?.scrollIntoView?.({ block: 'nearest' })
  }, [paneRowId])
  useEffect(keepPaneRowInView, [keepPaneRowInView])

  // The deep link, once per id — the Table's rule.
  const consumedRef = useRef<number | null>(null)
  useEffect(() => {
    if (openedEntryId == null) {
      consumedRef.current = null
      return
    }
    if (consumedRef.current === openedEntryId) return
    const row = rows.find((r) => r.divider == null && r.entry.entryId === openedEntryId)
    if (row == null) return
    consumedRef.current = openedEntryId
    cuePaneOpenStore.set(true)
    setRows([row.id])
    scrollTo(row.id)
  }, [openedEntryId, rows, scrollTo, setRows])

  const onDuplicated = useSheetFollow({
    stack,
    rows,
    activeEntryId,
    standbyEntryId,
    linkedEntryId: openedEntryId,
    sheetRef,
    setRows,
    scrollTo,
  })

  /** Arming is what a click on the cue column means while locked, as on the Table. */
  const onRowClick = useCallback(
    (id: string, e: React.MouseEvent) => {
      if (locked && onSetStandby) {
        const row = rows.find((r) => r.id === id && r.divider == null)
        if (row && row.entry.entryId !== activeEntryId) onSetStandby(cueOf(row).id, row.entry.entryId)
        return
      }
      sheet.tableProps.onRowClick(id, e)
    },
    [activeEntryId, locked, onSetStandby, rows, sheet.tableProps],
  )

  // The live row selected and edited since GO: the bar offers *Update stage…* (show-cue-editing D4).
  const dialogs = useSharedCueActionDialogs()
  const liveRow = activeEntryId == null ? null : (selectedRows.find((r) => isCueRow(r.entry) && r.entry.entryId === activeEntryId) ?? null)
  const liveCue = liveRow == null ? null : cueOf(liveRow)
  const liveEdited = useCueEdited(projectId, liveCue?.id ?? -1)
  /** The selected cue rows, in row order — what the cue action set acts on; a marker is no cue. */
  const actionRows = useMemo<CueActionRow[]>(
    () =>
      selectedRows.filter((row) => isCueRow(row.entry)).map((row) => ({
        cueId: cueOf(row).id,
        name: cueOf(row).name,
        cueNumber: cueOf(row).cueNumber ?? null,
        entryId: row.entry.entryId,
        stackId: stack.id,
      })),
    [selectedRows, stack.id],
  )

  const setFilters = (patch: Partial<typeof filters>) => timelineFiltersStore.set({ ...filters, ...patch })
  const toggleKind = (kind: TimelineKind) =>
    setFilters({ kinds: filters.kinds.includes(kind) ? filters.kinds.filter((k) => k !== kind) : [...filters.kinds, kind] })

  headerActionsRef.current = {
    move: (column, direction) => (column.kind === 'rig' ? rigHeader.move(column, direction) : move(column.id, direction)),
    hide: (column) =>
      column.kind === 'scenery' && column.elementUuid != null
        ? setFilters({ hiddenScenery: [...filters.hiddenScenery, column.elementUuid] })
        : setFilters({ hiddenColumns: { ...filters.hiddenColumns, [stack.id]: [...(filters.hiddenColumns[stack.id] ?? []), column.id] } }),
    selectColumn: (column) => {
      const cells = rows.filter((r) => r.divider == null).map((r) => ({ rowId: r.id, col: column.id }))
      if (cells.length > 0) cellSelection.place(cells, { anchor: cells[0], head: cells[cells.length - 1] })
    },
    openSource: (column) => {
      if (column.sourceId != null) navigate(`/projects/${projectId}/${column.kind === 'look' ? 'looks' : 'palettes'}?edit=${column.sourceId}`)
    },
    remove: (column) => {
      if (column.kind === 'rig') rigHeader.remove(column)
      else if (column.extra) extraStore.set(extras.filter((e) => extraColumnId(e) !== column.id))
    },
    drop: (dragged, over) => {
      if (dragged.id === over.id || dragged.kind !== over.kind) return
      if (dragged.kind === 'rig') {
        const id = dragged.rig?.columnId
        const overId = over.rig?.columnId
        if (id != null && overId != null) writeRigRef.current((stored) => placeRigColumn(stored, id, overId))
      } else {
        orderStore.set(placeColumn(allColumns, dragged.id, over.id))
      }
    },
  }

  // ── The context menu (D17): a right-click or a long press on a cell, carrying the bar's verbs. ──
  const [menu, setMenu] = useState<{ x: number; y: number; address: TimelineCellAddress } | null>(null)
  const [verbPopover, setVerbPopover] = useState<'replace' | 'settings' | null>(null)
  const verbsShown = selectedRows.length > 0 && (addresses.length > 0 || rigSelected.length > 0)
  const verbPopoverHasSubject =
    verbPopover == null ||
    (verbsShown && (verbPopover === 'replace' ? verbState.replace != null && timeline != null : verbState.layers.length > 0))
  useEffect(() => {
    if (!verbPopoverHasSubject) setVerbPopover(null)
  }, [verbPopoverHasSubject])
  const onBodyContextMenu = (e: React.MouseEvent) => {
    const target = e.target instanceof Element ? e.target : null
    const cellEl = target?.closest('[data-cell]')
    const rowId = cellEl?.closest('[data-row-id]')?.getAttribute('data-row-id')
    const col = cellEl?.getAttribute('data-cell')
    if (cellEl == null || rowId == null || col == null || !byId.has(col)) return
    const entryId = entryOfRow(rowId)
    if (entryId == null) return
    if (!cueOrder.some((c) => c.entryId === entryId)) return
    e.preventDefault()
    if (!cellSelection.cells.some((c) => c.rowId === rowId && c.col === col)) {
      const at = { rowId, col }
      cellSelection.place([at], { anchor: at, head: at })
    }
    setMenu({ x: e.clientX, y: e.clientY, address: { entryId, columnId: col } })
  }
  const { handlers: holdHandlers, consumeLongPress } = useLongPress({
    onLongPress: (origin) => {
      const at = document.elementFromPoint(origin.x, origin.y)
      dispatchSyntheticContextMenu(at instanceof HTMLElement ? at : null, origin)
    },
  })
  const bodyPress = {
    ...holdHandlers,
    // A mouse has its right button; a touch or a pen holds.
    onPointerDown: (e: React.PointerEvent) => e.pointerType !== 'mouse' && holdHandlers.onPointerDown(e),
    onClickCapture: (e: React.MouseEvent) => {
      if (!consumeLongPress()) return
      e.preventDefault()
      e.stopPropagation()
    },
  }

  /** What *+ Column* offers as rig columns, and the targets already one. */
  const rigTargets = useMemo<CueTarget[]>(
    () => [
      ...(fixtures ?? []).map((f): CueTarget => ({ type: 'fixture', key: f.key })),
      ...(groups ?? []).map((g): CueTarget => ({ type: 'group', key: g.name })),
    ],
    [fixtures, groups],
  )
  const rigTaken = useMemo(() => new Set((storedRigColumns ?? []).map((c) => `${c.targetType}:${c.targetKey}`)), [storedRigColumns])
  const selectionTargets = useMemo(
    () => rigTargetsOf(deskSelection, (key) => rig.parentByCell.get(key)).filter((t) => !rigTaken.has(`${t.type}:${t.key}`)),
    [deskSelection, rig, rigTaken],
  )

  /** Adds rig columns, turning the Rig chip on so they show. */
  const addRig = (targets: CueTarget[]) => {
    if (!rigWritable) return
    if (!locked && !filters.kinds.includes('rig')) setFilters({ kinds: [...filters.kinds, 'rig'] })
    writeRigRef.current((stored) => addRigColumns(stored, targets))
  }

  const canArm = onSetStandby != null
  const arm = useStableCallback(onSetStandby)
  const firstColumn = useMemo(
    () => ({
      label: '',
      width: `${LEAD_COLUMN_PX}px`,
      render: (row: TimelineRow) => (
        <TimelineCueLead
          cue={cueOf(row)}
          stackId={stack.id}
          active={row.state === 'live'}
          standby={row.state === 'next'}
          fadeStackId={fadeStackId}
          fadeSource={fadeSource}
          onArm={canArm ? () => arm(cueOf(row).id, row.entry.entryId) : undefined}
        />
      ),
    }),
    [arm, canArm, fadeSource, fadeStackId, stack.id],
  )

  /** The cell a popover is open on: brought into view as it opens, and kept mounted while it is open. */
  const popoverCell = sceneryEdit ?? fxEdit ?? rigEdit ?? fxPick
  const { revealCell } = sheet
  useEffect(() => {
    if (popoverCell != null) revealCell({ rowId: entryRowId(popoverCell.entryId), col: popoverCell.columnId })
  }, [popoverCell, revealCell])
  const keepColumns = useMemo(
    () => new Set([popoverCell?.columnId, dragColumnId].filter((id) => id != null)),
    [dragColumnId, popoverCell?.columnId],
  )

  const standardCount = rows.filter((row) => row.divider == null).length
  const markerCount = rows.length - standardCount
  const rowNoun = selectedRows.length === 1 ? 'cue' : 'cues'
  const fieldCellsSelected = cellSelection.cells.some((cell) => isFieldKey(cell.col))
  const renumberRows = useMemo(
    () => actionRows.flatMap((r) => (r.entryId != null ? [{ entryId: r.entryId, cueNumber: r.cueNumber }] : [])),
    [actionRows],
  )
  /** ⏎ over one cell with a popover opens it; over anything else it toggles. */
  const soleColumn = selectedCells.length === 1 ? byId.get(selectedCells[0].columnId) : undefined
  const soleOpens =
    soleColumn != null &&
    ((soleColumn.kind === 'rig' && soleColumn.rig != null && !soleColumn.rig.hidden && rigLoaded) ||
      soleColumn.kind === 'scenery' ||
      (soleColumn.kind === 'fx' && cellAt(grid, selectedCells[0].entryId, soleColumn.id).filled != null))
  const keysAct = fieldCellsSelected || addresses.length > 0 || rigSelected.length > 0

  const elementsByUuid = useMemo(() => new Map((elements ?? []).map((e) => [e.uuid, e])), [elements])
  const sceneryColumn = sceneryEdit == null ? null : (byId.get(sceneryEdit.columnId) ?? null)
  const sceneryElement = sceneryColumn?.elementUuid ? elementsByUuid.get(sceneryColumn.elementUuid) : undefined
  const sceneryCue = sceneryEdit == null ? undefined : cueOrder.find((c) => c.entryId === sceneryEdit.entryId)
  const sceneryCell = sceneryEdit == null ? null : cellAt(grid, sceneryEdit.entryId, sceneryEdit.columnId)
  const sceneryChange = sceneryCell?.filled?.kind === 'scenery' ? sceneryCell.filled : null
  const sceneryGone = sceneryEdit != null && !shown.some((c) => c.id === sceneryEdit.columnId)
  useEffect(() => {
    if (sceneryGone) setSceneryEdit(null)
  }, [sceneryGone])

  const fxColumn = fxEdit == null ? null : (byId.get(fxEdit.columnId) ?? null)
  const fxRun = fxEdit == null || fxColumn == null ? [] : fxRunAt(cueOrder, grid, marks, fxColumn, fxEdit.entryId)
  // A cell emptied or a column filtered away under the popover closes it, so a later fill cannot reopen it.
  const fxRunGone = fxEdit != null && (fxRun.length === 0 || !shown.some((c) => c.id === fxEdit.columnId))
  useEffect(() => {
    if (fxRunGone) setFxEdit(null)
  }, [fxRunGone])

  const rigEditColumn = rigEdit == null ? null : (byId.get(rigEdit.columnId) ?? null)
  const rigEditCue = rigEdit == null ? null : (stack.cues.find((c): c is CueStackCueRow => isCueRow(c) && c.entryId === rigEdit.entryId) ?? null)
  const rigEditGone = rigEdit != null && (rigEditCue == null || rigEditColumn?.rig == null || !shown.some((c) => c.id === rigEdit.columnId))
  useEffect(() => {
    if (rigEditGone) setRigEdit(null)
  }, [rigEditGone])

  const dragScope = (() => {
    if (drag == null || dragColumn == null) return null
    if (dragColumn.kind === 'rig') {
      if (rigDrag.length === 0) return null
      return `${dragColumn.name} pasted into ${cuesWords(rigDrag.flatMap((op) => (op.op === 'stateCopy' ? [op.to.cueId] : [])))}`
    }
    if (dragGhosts == null || dragGhosts.size === 0) return null
    const verb = [...dragGhosts.values()][0] === 'fill' ? 'on' : 'off'
    const cueIds = [...dragGhosts.keys()].flatMap((entryId) => cueOrder.filter((c) => c.entryId === entryId).map((c) => c.cueId))
    return `${dragColumn.name} · ${dragColumn.sub} ${verb} in ${cuesWords(cueIds)}`
  })()

  const verbHandlers: TimelineVerbHandlers = {
    locked,
    lockedReason: LOCKED_REASON,
    onRefused: refuseVerb,
    onSend: gesture,
    onCopy: () => void copyCells(),
    onPaste: () => void pasteCells(),
    onPicker: openPicker,
  }
  /** The menu's cell: its column, its cue, and what the cell's own second click and popover offer. */
  const menuColumn = menu == null ? null : (byId.get(menu.address.columnId) ?? null)
  const menuCue =
    menu == null ? null : (stack.cues.find((c): c is CueStackCueRow => isCueRow(c) && c.entryId === menu.address.entryId) ?? null)
  const menuFilled = menu == null || menuColumn == null ? null : cellAt(grid, menu.address.entryId, menuColumn.id).filled
  const menuItems = (() => {
    if (menu == null || menuColumn == null || menuCue == null) return null
    const { entryId } = menu.address
    const guarded = (run: () => void) => () => (locked ? refuseVerb?.() : run())
    const lockedOut = locked && refuseVerb == null
    const cell: { key: string; label: string; disabled: boolean; title?: string; run: () => void }[] = []
    if (menuColumn.kind === 'rig') {
      const open = menuColumn.rig != null && !menuColumn.rig.hidden && rigShown?.rigLoaded !== false
      cell.push({ key: 'Edit', label: 'Edit…', disabled: !open, run: () => setRigEdit({ entryId, columnId: menuColumn.id }) })
    } else if (menuColumn.kind === 'scenery') {
      cell.push({ key: 'Edit', label: 'Edit…', disabled: lockedOut, run: guarded(() => setSceneryEdit({ entryId, columnId: menuColumn.id })) })
    } else if (menuColumn.kind === 'fx' && menuFilled?.kind === 'fx') {
      cell.push({ key: 'Edit', label: 'Run…', disabled: lockedOut, run: guarded(() => setFxEdit({ entryId, columnId: menuColumn.id })) })
      const at = entryLabel(entryId)
      for (const [key, label, verb] of [
        ['Break', `Break run at ${at}`, breakRunVerb(cueOrder, grid, marks, menuColumn, entryId)],
        ['Join', 'Join run above', joinRunVerb(cueOrder, grid, marks, menuColumn, entryId)],
      ] as const) {
        const op = verb.op
        cell.push({ key, label, disabled: lockedOut || op == null, title: verb.reason ?? undefined, run: guarded(() => op != null && gesture([op])) })
      }
    }
    const programmer = {
      cue: { stackId: stack.id, cueId: menuCue.id, entryId, name: menuCue.name, cueNumber: menuCue.cueNumber ?? null },
      cueLabel: entryLabel(entryId),
      target: menuColumn.kind === 'rig' ? (menuColumn.rig?.target ?? null) : null,
      targetName: menuColumn.name,
      disabled: lockedOut,
      locked,
    }
    return { verbs: timelineVerbItems(verbState, verbHandlers), cell, programmer }
  })()

  return (
    <div className="flex min-h-0 flex-1 flex-col" data-stack-timeline>
      <SaveBanner />
      {numberDialog}
      {/* Row B: the filters (§4.3), per window, and + Column. */}
      <div className={cn(CHROME_ROW_CLASS, 'overflow-x-auto')} data-timeline-filters>
        <span className="shrink-0 text-[11px] uppercase tracking-wider text-muted-foreground">Show</span>
        {TIMELINE_KINDS.map((kind) => {
          const chip = (
            <Button
              key={kind}
              variant="outline"
              size="sm"
              aria-pressed={filters.kinds.includes(kind)}
              className={cn(
                'h-7 shrink-0 gap-1.5 px-2 text-xs',
                !filters.kinds.includes(kind) && 'text-muted-foreground opacity-60',
                kind === 'scenery' && 'rounded-r-none',
              )}
              onClick={() => toggleKind(kind)}
            >
              <i aria-hidden className={cn('size-2 rounded-[2px]', KIND_SWATCH[kind])} />
              {KIND_LABEL[kind]}
              <span className="font-mono tabular-nums text-muted-foreground">
                {kind === 'scenery' && counts.scenery < sceneryColumns.length ? `${counts.scenery}/${sceneryColumns.length}` : counts[kind]}
              </span>
            </Button>
          )
          if (kind !== 'scenery') return chip
          return (
            <div key={kind} className="inline-flex shrink-0" data-timeline-scenery-filter>
              {chip}
              <TimelineSceneryPick
                columns={sceneryColumns}
                hidden={hiddenScenery}
                onChange={(next) => setFilters({ hiddenScenery: next })}
              />
            </div>
          )
        })}
        {hiddenHere.length > 0 && (
          <Button
            variant="ghost"
            size="sm"
            className="h-7 shrink-0 px-2 text-xs text-muted-foreground"
            title={`Show the ${hiddenHere.length} column${hiddenHere.length === 1 ? '' : 's'} hidden from their header`}
            onClick={() =>
              setFilters({ hiddenColumns: Object.fromEntries(Object.entries(filters.hiddenColumns).filter(([id]) => id !== String(stack.id))) })
            }
            data-timeline-unhide
          >
            {hiddenHere.length} hidden · Show
          </Button>
        )}
        <span aria-hidden className="mx-1 h-5 w-px shrink-0 bg-border" />
        <div role="group" aria-label="Family" className="inline-flex shrink-0 items-center gap-0.5 rounded-md border bg-card p-0.5">
          {[null, ...FAMILY_ORDER].map((family) => (
            <button
              key={family ?? 'all'}
              type="button"
              aria-pressed={filters.family === family}
              onClick={() => setFilters({ family })}
              className={cn(
                'rounded px-2 py-0.5 text-xs',
                filters.family === family ? 'bg-muted font-semibold text-foreground' : 'text-muted-foreground hover:text-foreground',
              )}
            >
              {family == null ? 'All' : FAMILY_LABELS[family].singular}
            </button>
          ))}
        </div>
        <span aria-hidden className="mx-1 h-5 w-px shrink-0 bg-border" />
        <Button
          variant="outline"
          size="sm"
          aria-pressed={filters.selectionOnly}
          disabled={selectionHeads.size === 0 && !filters.selectionOnly}
          className={cn('h-7 shrink-0 gap-1.5 px-2 text-xs', filters.selectionOnly && 'border-primary text-foreground')}
          onClick={() => setFilters({ selectionOnly: !filters.selectionOnly })}
          title={selectionHeads.size === 0 ? 'Nothing is selected on the desk' : 'Only the columns that reach the desk selection'}
        >
          <Crosshair className="size-3.5" />
          Selection only
        </Button>
        <span className="shrink-0 truncate text-[11px] text-muted-foreground">
          {selectionHeads.size === 0 ? 'no desk selection' : `desk selection: ${selectionHeads.size} head${selectionHeads.size === 1 ? '' : 's'}`}
        </span>
        <span aria-hidden className="mx-1 h-5 w-px shrink-0 bg-border" />
        <Button
          variant="outline"
          size="sm"
          aria-pressed={filters.changesOnly}
          className={cn('h-7 shrink-0 px-2 text-xs', filters.changesOnly && 'border-primary text-foreground')}
          onClick={() => setFilters({ changesOnly: !filters.changesOnly })}
          title="Dim every cell that is the same as the cue above, so each row reads as what its GO changes"
          data-timeline-changes-only
        >
          Changes only
        </Button>
        <div role="group" aria-label="Density" className="inline-flex shrink-0 items-center gap-0.5 rounded-md border bg-card p-0.5">
          {(['compact', 'wide'] as const).map((density) => (
            <button
              key={density}
              type="button"
              aria-pressed={filters.density === density}
              onClick={() => setFilters({ density })}
              className={cn(
                'rounded px-2 py-0.5 text-xs',
                filters.density === density ? 'bg-muted font-semibold text-foreground' : 'text-muted-foreground hover:text-foreground',
              )}
            >
              {density === 'compact' ? 'Compact' : 'Wide'}
            </button>
          ))}
        </div>
        <span aria-hidden className="mx-1 h-5 w-px shrink-0 bg-border" />
        <TimelineAddColumn
          projectId={projectId}
          deskTargets={deskSelection}
          targetName={names.target}
          onAdd={(column) => extraStore.set([...extras.filter((e) => extraColumnId(e) !== extraColumnId(column)), column])}
          rigTargets={rigTargets}
          rigTaken={rigTaken}
          onAddRig={rigWritable ? (target) => addRig([target]) : undefined}
        />
        <Button
          variant="outline"
          size="sm"
          className="h-7 shrink-0 gap-1.5 px-2 text-xs"
          disabled={selectionTargets.length === 0 || !rigWritable}
          title={
            selectionTargets.length === 0
              ? 'Every fixture and group on the desk selection is a column already'
              : `Add ${selectionTargets.map(names.target).join(', ')} as rig columns`
          }
          onClick={() => addRig(selectionTargets)}
          data-timeline-add-selection
        >
          <Plus className="size-3.5" />
          Selection
        </Button>
      </div>
      <div className="@container">
        <SelectionBar
          rowLabel={selectedRows.length > 0 ? `${selectedRows.length} ${rowNoun}` : null}
          cellLabel={cellCount > 0 ? `${cellCount} cell${cellCount === 1 ? '' : 's'}` : null}
          cellTitle={`${cellCount} cell${cellCount === 1 ? '' : 's'}`}
          family={null}
          hints={{
            entry: (fieldCellsSelected || addresses.length > 0 || soleOpens) && sheet.permission.entry,
            clear: keysAct && sheet.permission.clear,
          }}
          hintWords={
            fieldCellsSelected
              ? undefined
              : { entry: soleOpens ? 'edit' : 'toggle', clear: addresses.length > 0 ? 'off' : 'clear' }
          }
          verbs={
            selectedRows.length > 0 ? (
              <>
                {fieldCellsSelected && (
                  <CellSelectionActions
                    copy={sheet.copy}
                    permission={sheet.permission}
                    setRef={sheet.setButtonRef}
                    onSet={sheet.toggleCellEditor}
                    onClear={sheet.clearSelectedCells}
                    onRefused={refuseVerb}
                    spread={
                      <SpreadPanel
                        host="popover"
                        plans={sheet.spreadPlans}
                        disabledReason={readOnlyReason}
                        onRefused={refuseVerb}
                        drivableHint="fade"
                      />
                    }
                  />
                )}
                {verbsShown && (
                  <TimelineVerbs
                    state={verbState}
                    handlers={verbHandlers}
                    replacePopover={(trigger) =>
                      verbState.replace == null || timeline == null ? (
                        trigger
                      ) : (
                        <TimelineReplacePopover
                          trigger={trigger}
                          projectId={projectId}
                          column={verbState.replace.column}
                          cueIds={verbState.replace.cueIds}
                          timeline={timeline}
                          deskTargets={deskSelection}
                          targetName={names.target}
                          cues={cuesWords}
                          onReplace={(op, label) => gesture([op], label)}
                          open={verbPopover === 'replace'}
                          onOpenChange={(open) => setVerbPopover(open ? 'replace' : null)}
                        />
                      )
                    }
                    settingsPopover={(trigger) =>
                      verbState.layers.length === 0 ? (
                        trigger
                      ) : (
                        <TimelineSettingsPopover
                          trigger={trigger}
                          projectId={projectId}
                          layers={verbState.layers}
                          cues={cuesWords}
                          onWrite={gesture}
                          open={verbPopover === 'settings'}
                          onOpenChange={(open) => setVerbPopover(open ? 'settings' : null)}
                        />
                      )
                    }
                  />
                )}
                {liveCue != null && liveEdited && dialogs != null && (
                  <Button
                    variant="outline"
                    size="sm"
                    className="border-amber-500/60 text-amber-300"
                    disabled={locked && onRequestUnlock == null}
                    title={`${cueLabel(liveCue.id)} is live and edited since GO`}
                    onClick={() =>
                      locked ? refuseVerb?.() : dialogs.openUpdateStage({ projectId, cueId: liveCue.id, name: liveCue.name })
                    }
                  >
                    Update stage…
                  </Button>
                )}
                {renumberRows.length > 0 && (
                  <RenumberCuesButton
                    projectId={projectId}
                    stackId={stack.id}
                    rows={renumberRows}
                    disabledReason={readOnlyReason}
                  />
                )}
                {actionRows.length > 0 && (
                  <CueActions
                    projectId={projectId}
                    host="timeline"
                    rows={actionRows}
                    locked={locked}
                    onRequestUnlock={onRequestUnlock}
                    lockedReason={LOCKED_REASON}
                    fromShowView
                    onDuplicated={onDuplicated}
                  />
                )}
                <Button variant="ghost" size="sm" onClick={sheet.clearByLadder} title="Deselect all">
                  <X className="size-3.5" />
                  <span className="hidden sm:inline">Deselect</span>
                </Button>
              </>
            ) : null
          }
          marqueeDragging={sheet.marqueeDragging}
          addLatch={sheet.addLatch}
        />
      </div>
      <div ref={sheetRef} className="flex min-h-0 flex-1 flex-col" data-timeline-body onContextMenu={onBodyContextMenu} {...bodyPress}>
        <SheetTable<TimelineRow, string>
          {...sheet.tableProps}
          onRowClick={onRowClick}
          rowDrag={
            onReorder
              ? {
                  enabled: readOnlyReason == null,
                  onReorder: (ids) => onReorder(ids.flatMap((id) => entryOfRow(id) ?? [])),
                  group: (id) => dragGroupOf(selectedRows, id),
                }
              : undefined
          }
          minWidth={`${LEAD_COLUMN_PX + fixedPx + shown.reduce((n, c) => n + columnPx(c, filters.density), 0) + (darkShown ? DARK_COLUMN_PX : 0)}px`}
          rowClass={(row) =>
            cn(row.state === 'live' ? LIVE_ROW_CLASS : row.state === 'next' ? NEXT_ROW_CLASS : undefined, unsavedEntries?.has(row.entry.entryId) && UNSAVED_EDGE_CLASS)
          }
          firstColumn={firstColumn}
          keepColumns={keepColumns}
        />
      </div>
      {paneOpen && (
        <CueEditorPane
          projectId={projectId}
          content={paneContent}
          locked={locked}
          onRequestUnlock={onRequestUnlock}
          tabRequest={
            tabRequest != null &&
            paneContent.kind === 'cue' &&
            (singleCell?.rowId === paneContent.rowId || tabRequest.key === `${paneContent.rowId}|${DARK_COLUMN}`)
              ? tabRequest
              : null
          }
          valuesFocus={valuesFocus}
          sheetRef={sheetRef}
          onResized={keepPaneRowInView}
        />
      )}
      <TimelineLegend cues={standardCount} markers={markerCount} columns={shown.length} dark={darkShown} />
      {sceneryEdit != null && sceneryElement != null && sceneryCue != null && sceneryColumn?.elementUuid != null && (
        <TimelineSceneryPopover
          key={`${sceneryEdit.entryId}|${sceneryEdit.columnId}`}
          anchor={() =>
            sheetRef.current?.querySelector(`[data-row-id="${entryRowId(sceneryEdit.entryId)}"] [data-cell="${CSS.escape(sceneryEdit.columnId)}"]`) ?? null
          }
          element={sceneryElement}
          cueLabel={cueLabel(sceneryCue.cueId)}
          state={sceneryChange?.state ?? null}
          tracked={sceneryCell?.tracked ?? null}
          transitionMs={sceneryChange?.transitionMs ?? null}
          onClose={() => setSceneryEdit(null)}
          onSet={(state, transitionMs) =>
            gesture([{ op: 'scenerySet', cueId: sceneryCue.cueId, elementUuid: sceneryColumn.elementUuid!, state, transitionMs }])
          }
          onClear={() => {
            gesture([{ op: 'sceneryClear', cueId: sceneryCue.cueId, elementUuid: sceneryColumn.elementUuid! }])
            setSceneryEdit(null)
          }}
        />
      )}
      {fxEdit != null && fxColumn != null && fxRun.length > 0 && (
        <TimelineFxRunPopover
          key={`${fxEdit.entryId}|${fxEdit.columnId}`}
          anchor={() =>
            sheetRef.current?.querySelector(`[data-row-id="${entryRowId(fxEdit.entryId)}"] [data-cell="${CSS.escape(fxEdit.columnId)}"]`) ?? null
          }
          column={fxColumn}
          run={fxRun}
          entryId={fxEdit.entryId}
          cueLabel={cueLabel}
          cues={cuesWords}
          breakRun={breakRunVerb(cueOrder, grid, marks, fxColumn, fxEdit.entryId)}
          joinRun={joinRunVerb(cueOrder, grid, marks, fxColumn, fxEdit.entryId)}
          locked={locked}
          onRefused={refuseVerb}
          onClose={() => setFxEdit(null)}
          onSend={(op) => gesture([op])}
          onEdit={() =>
            setTabRequest((prev) => ({ key: `${entryRowId(fxEdit.entryId)}|${fxEdit.columnId}`, tab: 'fx', seq: (prev?.seq ?? 0) + 1 }))
          }
        />
      )}
      {rigEdit != null && rigEditCue != null && rigEditColumn?.rig != null && (
        <TimelineRigPopover
          key={`${rigEdit.entryId}|${rigEdit.columnId}`}
          anchor={() =>
            sheetRef.current?.querySelector(`[data-row-id="${entryRowId(rigEdit.entryId)}"] [data-cell="${CSS.escape(rigEdit.columnId)}"]`) ?? null
          }
          projectId={projectId}
          stackId={stack.id}
          cueId={rigEditCue.id}
          entryId={rigEdit.entryId}
          cueName={rigEditCue.name}
          cueNumber={rigEditCue.cueNumber ?? null}
          cueLabel={entryLabel(rigEdit.entryId)}
          column={rigEditColumn}
          target={rigEditColumn.rig.target}
          cell={rigGrid.get(rigEdit.entryId)?.get(rigEdit.columnId)}
          locked={locked}
          onRefused={refuseVerb}
          onClose={() => setRigEdit(null)}
          onSend={sendGesture}
          onOpenPane={() => {
            cuePaneOpenStore.set(true)
            setTabRequest((prev) => ({ key: `${entryRowId(rigEdit.entryId)}|${rigEdit.columnId}`, tab: 'values', seq: (prev?.seq ?? 0) + 1 }))
          }}
        />
      )}
      {fxPick != null && byId.get(fxPick.columnId) != null && (
        <TimelineFxPickPopover
          key={`${fxPick.entryId}|${fxPick.columnId}`}
          anchor={() =>
            sheetRef.current?.querySelector(`[data-row-id="${entryRowId(fxPick.entryId)}"] [data-cell="${CSS.escape(fxPick.columnId)}"]`) ?? null
          }
          column={byId.get(fxPick.columnId)!}
          cueLabel={entryLabel(fxPick.entryId)}
          onClose={() => setFxPick(null)}
          onPick={(effect) => {
            const cue = cueOrder.find((c) => c.entryId === fxPick.entryId)
            if (cue == null) return
            const columnId = fxPick.columnId
            const added = byId.get(columnId)?.extra === true
            void sendGesture([{ op: 'fxOn', cueId: cue.cueId, effect }]).then((answer) => {
              // The FX lands in a column of its own, so the empty added one goes.
              if (answer != null && added) extraStore.set(extraStore.getSnapshot().filter((e) => extraColumnId(e) !== columnId))
            })
          }}
        />
      )}
      <DropdownMenu open={menuItems != null} onOpenChange={(open) => !open && setMenu(null)} modal={false}>
        <DropdownMenuTrigger asChild>
          <span aria-hidden className="pointer-events-none fixed size-0" style={{ left: menu?.x ?? 0, top: menu?.y ?? 0 }} />
        </DropdownMenuTrigger>
        {menuItems != null && (
          <DropdownMenuContent align="start" className="min-w-48" onCloseAutoFocus={(e) => e.preventDefault()} data-timeline-menu>
            {menuItems.verbs.map((item) => (
              <DropdownMenuItem
                key={item.key}
                disabled={item.disabled}
                title={item.title}
                data-timeline-menu-verb={item.key}
                onSelect={() => {
                  if (item.run) item.run()
                  else if (locked) refuseVerb?.()
                  else if (item.popover) setVerbPopover(item.popover)
                }}
              >
                {item.icon}
                {item.label}
              </DropdownMenuItem>
            ))}
            <DropdownMenuSeparator />
            {menuItems.cell.map((item) => (
              <DropdownMenuItem key={item.key} disabled={item.disabled} title={item.title} data-timeline-menu-cell={item.key} onSelect={item.run}>
                {item.label}
              </DropdownMenuItem>
            ))}
            <TimelineMenuProgrammerItem projectId={projectId} {...menuItems.programmer} onRefused={refuseVerb} />
          </DropdownMenuContent>
        )}
      </DropdownMenu>
      {dragScope != null && drag != null && (
        <div
          className="pointer-events-none fixed z-50 rounded-md border bg-popover px-2 py-1 text-xs shadow-md"
          style={{ left: drag.x + 14, top: drag.y + 14 }}
          data-timeline-drag-scope
        >
          {dragScope}
        </div>
      )}
      <UnlockShowDialog open={unlockAsked} onOpenChange={setUnlockAsked} onUnlock={() => onRequestUnlock?.()} />
    </div>
  )
}

/** Why a cell is read-only while the show is locked. */
const LOCKED_REASON = 'The show is locked — unlock to edit'

/** The row head: the grip, the pip and the live row's fade bar. */
const LEAD_COLUMN_PX = 64
/** A px width, so Name can be pinned (`SheetColumn.pinned`). */
const NAME_COLUMN_PX = 180

const FIELD_KEYS: ReadonlySet<string> = new Set<CueFieldKey>(['cueNumber', 'name', 'fade', 'follow'])
/** A column of the cue's own fields, which the sheet kit edits, rather than one of the Timeline's. */
function isFieldKey(col: string): boolean {
  return FIELD_KEYS.has(col)
}

function TimelineCueLead({
  cue,
  stackId,
  active,
  standby,
  fadeStackId,
  fadeSource,
  onArm,
}: {
  cue: CueStackCueRow
  stackId: number
  active: boolean
  standby: boolean
  fadeStackId?: number | null
  fadeSource?: FadeSource
  /** Arm this cue as the next GO — the pip's press. */
  onArm?: () => void
}) {
  const { fadeProgress } = useCueFade(fadeStackId, cue.id, cue.fadeDurationMs, cue.entryId, fadeSource)
  const autoProgress = useCueAutoProgress(fadeStackId, cue.id, fadeSource, cue.entryId)
  const counting = autoProgress != null && autoProgress < 1
  const armLabel = useCueArmLabel(stackId)
  return (
    <span className="flex min-w-0 flex-1 items-center gap-2" data-cue-row={cue.id} data-entry-row={cue.entryId}>
      <CueStatePip
        isActive={active}
        isStandby={standby}
        onArm={onArm}
        label={armLabel(cue)}
      />
      {fadeProgress != null && (
        <i
          aria-hidden
          data-testid="timeline-fade"
          className="pointer-events-none absolute bottom-0 left-0 h-0.5 bg-green-500"
          style={{ width: `${Math.round(fadeProgress * 100)}%` }}
        />
      )}
      {fadeProgress == null && counting && (
        <i
          aria-hidden
          data-testid="timeline-auto"
          className="pointer-events-none absolute bottom-0 left-0 h-0.5 bg-blue-500"
          style={{ width: `${Math.round(autoProgress * 100)}%` }}
        />
      )}
    </span>
  )
}

/**
 * The context menu's *Edit in programmer* (D17): the cell's cue Included, a rig cell's target
 * selected, under D1's rule. Mounted with the menu, so the grid needs no programmer state of its own.
 */
function TimelineMenuProgrammerItem({
  projectId,
  cue,
  cueLabel,
  target,
  targetName,
  disabled,
  locked,
  onRefused,
}: {
  projectId: number
  cue: TimelineEditCue
  cueLabel: string
  target: CueTarget | null
  targetName: string
  disabled: boolean
  locked: boolean
  onRefused?: () => void
}) {
  const { edit, elsewhere } = useTimelineEditInProgrammer(projectId)
  const where = elsewhere ? ` — the programmer on ${elsewhere.name} shows it` : ''
  return (
    <DropdownMenuItem
      disabled={disabled}
      title={target != null ? `Include ${cueLabel} with ${targetName} selected${where}` : `Include ${cueLabel} in the programmer${where}`}
      data-timeline-menu-cell="Programmer"
      onSelect={() => (locked ? onRefused?.() : void edit(cue, target, targetName))}
    >
      Edit in programmer
    </DropdownMenuItem>
  )
}

/** What a header's menu and its drag do (D20); the grid sets them, so the header memo need not rebuild. */
interface TimelineHeaderActions {
  move: (column: TimelineColumn, direction: -1 | 1) => void
  hide: (column: TimelineColumn) => void
  selectColumn: (column: TimelineColumn) => void
  openSource: (column: TimelineColumn) => void
  remove: (column: TimelineColumn) => void
  drop: (dragged: TimelineColumn, over: TimelineColumn) => void
}

/**
 * A column's header (D20, D21): its name, wrapping to two lines, and what it is; a menu of *Move left ·
 * Move right · Hide · Select column · Open its Look or palette · Remove* (a rig column, or an empty
 * added one); and a drag that reorders it within its kind. A multi-head rig column's ▸ opens its heads.
 */
function TimelineHeader({
  column,
  swatch,
  canLeft,
  canRight,
  canRemove,
  canDrag,
  actions,
  dragging,
  onToggleHeads,
}: {
  column: TimelineColumn
  swatch: string | null
  canLeft: boolean
  canRight: boolean
  canRemove: boolean
  canDrag: boolean
  actions: React.RefObject<TimelineHeaderActions>
  dragging: React.RefObject<TimelineColumn | null>
  /** A multi-head rig column's: open it to a cell per head, or close it. */
  onToggleHeads?: () => void
}) {
  const open = column.rig?.showHeads === true
  const [over, setOver] = useState(false)
  const accepts = () => dragging.current != null && dragging.current.kind === column.kind && dragging.current.id !== column.id
  const source = (column.kind === 'look' || column.kind === 'palette') && column.sourceId != null ? (column.kind === 'look' ? 'Look' : 'palette') : null
  return (
    <span
      className={cn('group/head relative flex min-w-0 flex-col leading-tight', over && 'rounded outline outline-1 outline-primary')}
      title={`${column.name} · ${column.sub}`}
      draggable={canDrag}
      onDragStart={(e) => {
        dragging.current = column
        e.dataTransfer.effectAllowed = 'move'
        e.dataTransfer.setData('text/plain', column.id)
      }}
      onDragEnd={() => {
        dragging.current = null
        setOver(false)
      }}
      onDragOver={(e) => {
        if (!accepts()) return
        e.preventDefault()
        setOver(true)
      }}
      onDragLeave={() => setOver(false)}
      onDrop={(e) => {
        setOver(false)
        const dragged = dragging.current
        if (dragged == null || !accepts()) return
        e.preventDefault()
        dragging.current = null
        actions.current.drop(dragged, column)
      }}
      data-timeline-header={column.id}
    >
      <b className="flex min-w-0 items-start gap-1 pr-4 text-[11.5px] font-semibold text-foreground">
        {onToggleHeads && (
          <button
            type="button"
            aria-label={`${open ? 'Close' : 'Open'} ${column.name}'s heads`}
            aria-expanded={open}
            onClick={onToggleHeads}
            className="mt-px shrink-0 text-muted-foreground hover:text-foreground"
            data-timeline-heads-toggle
          >
            {open ? <ChevronDown className="size-3" /> : <ChevronRight className="size-3" />}
          </button>
        )}
        {swatch != null && <PaletteSwatch colour={swatch} />}
        <span className="line-clamp-2 break-words">{column.name}</span>
      </b>
      <span className={cn('truncate text-[10px] text-muted-foreground', column.rig?.hidden && 'italic')}>{column.sub}</span>
      <DropdownMenu modal={false}>
        <DropdownMenuTrigger asChild>
          <button
            type="button"
            aria-label={`${column.name}'s column`}
            className="absolute -top-0.5 right-0 rounded bg-background/80 text-muted-foreground opacity-0 hover:text-foreground focus-visible:opacity-100 group-hover/head:opacity-100 data-[state=open]:opacity-100"
            data-timeline-header-menu
          >
            <MoreHorizontal className="size-3.5" />
          </button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" className="min-w-40">
          <DropdownMenuItem disabled={!canLeft} onSelect={() => actions.current.move(column, -1)}>
            Move left
          </DropdownMenuItem>
          <DropdownMenuItem disabled={!canRight} onSelect={() => actions.current.move(column, 1)}>
            Move right
          </DropdownMenuItem>
          <DropdownMenuItem onSelect={() => actions.current.hide(column)}>Hide</DropdownMenuItem>
          <DropdownMenuItem onSelect={() => actions.current.selectColumn(column)}>Select column</DropdownMenuItem>
          {source != null && <DropdownMenuItem onSelect={() => actions.current.openSource(column)}>Open {source}</DropdownMenuItem>}
          {canRemove && (
            <>
              <DropdownMenuSeparator />
              <DropdownMenuItem className="text-destructive focus:text-destructive" onSelect={() => actions.current.remove(column)}>
                Remove
              </DropdownMenuItem>
            </>
          )}
        </DropdownMenuContent>
      </DropdownMenu>
    </span>
  )
}

function runSegmentClass(kind: TimelineKind, mark: Pick<TimelineRunMark, 'start' | 'end'>, extra?: string): string {
  return cn(
    'absolute inset-x-2 z-[1] flex items-center gap-1 overflow-hidden whitespace-nowrap pl-2 pr-1.5 text-[10px]',
    'before:absolute before:inset-y-0 before:left-0 before:w-[3px]',
    RUN_CLASS[kind],
    mark.start ? 'top-1 rounded-t-md' : '-top-px',
    mark.end ? 'bottom-1 rounded-b-md' : '-bottom-px',
    extra,
  )
}

interface CellSaveMarksProps {
  /** Only the desk can say what it holds now, and it has not yet. */
  waiting: boolean
  /** A change to it is not saved, and the desk is behind or has stopped. */
  unsaved: boolean
}

function CellSaveMarks({ waiting, unsaved }: CellSaveMarksProps) {
  return (
    <>
      {unsaved && (
        <span aria-hidden data-timeline-unsaved className="pointer-events-none absolute inset-x-1 inset-y-0.5 z-[3] rounded-md border border-dashed border-amber-400" />
      )}
      {waiting && (
        <span aria-hidden data-timeline-waiting className="pointer-events-none absolute right-1 top-1 z-[3] size-1.5 animate-pulse rounded-full bg-amber-300" />
      )}
    </>
  )
}

/**
 * One cell, drawn from its run mark. A click selects it — the kit's cells select through
 * `onBeginEdit` — or, on the one selected cell, toggles it ([onClick] decides). A run's first and
 * last cells carry a drag handle on their outer edge ([onHandle], D18), and a cell a drag would change
 * draws its ghost; *Changes only* dims a cell equal to the cue above's ([unchanged]).
 */
function TimelineCellView({
  column,
  cell,
  mark,
  previous,
  swatch,
  ghost,
  copied,
  waiting,
  unsaved,
  unchanged,
  onClick,
  onHandle,
}: CellSaveMarksProps & {
  column: TimelineColumn
  cell: TimelineCell
  mark: TimelineRunMark
  previous: TimelineCell | null
  swatch: string | null
  ghost: 'fill' | 'empty' | null
  /** On the clipboard: drawn dashed, as a copied rig cell is. */
  copied: boolean
  unchanged: boolean
  onClick: (e: React.MouseEvent) => void
  onHandle?: (e: React.PointerEvent, edge: RunEdge) => void
}) {
  const runCell = onHandle != null && (cell.filled?.kind === 'layer' || cell.filled?.kind === 'fx')
  const handle = (edge: RunEdge) => (
    <button
      type="button"
      aria-label={`Drag ${column.name}'s run ${edge === 'top' ? 'up' : 'down'}`}
      data-timeline-handle={edge}
      className={cn(
        'absolute left-1/2 z-[4] h-2 w-6 -translate-x-1/2 cursor-ns-resize rounded-full border border-background bg-foreground/60 opacity-0 transition-opacity group-hover/cell:opacity-100 focus-visible:opacity-100',
        edge === 'top' ? 'top-0' : 'bottom-0',
      )}
      onPointerDown={(e) => onHandle?.(e, edge)}
      onClick={(e) => e.stopPropagation()}
    />
  )
  return (
    // The whole cell, over the kit's 2px padding, so a run's segments meet across the row line.
    <div className="group/cell absolute inset-0" onClick={onClick} data-timeline-unchanged={unchanged || undefined}>
      <span className={cn('absolute inset-0', unchanged && UNCHANGED_CLASS)}>
        <TimelineCellFace column={column} cell={cell} mark={mark} previous={previous} swatch={swatch} />
      </span>
      {ghost === 'fill' && (
        <span aria-hidden data-timeline-ghost="fill" className={cn('absolute inset-x-2 inset-y-1 z-[2] rounded-md border border-dashed', RUN_CLASS[column.kind], 'opacity-60')} />
      )}
      {ghost === 'empty' && (
        <span aria-hidden data-timeline-ghost="empty" className="absolute inset-x-2 inset-y-1 z-[2] rounded-md border border-dashed border-destructive/70 bg-background/60" />
      )}
      {copied && <span aria-hidden data-timeline-copied className="pointer-events-none absolute inset-x-1 inset-y-0.5 z-[3] rounded-md border border-dashed border-foreground/60" />}
      <CellSaveMarks waiting={waiting} unsaved={unsaved} />
      {runCell && mark.start && handle('top')}
      {runCell && mark.end && handle('bottom')}
    </div>
  )
}

function TimelineCellFace({
  column,
  cell,
  mark,
  previous,
  swatch,
}: {
  column: TimelineColumn
  cell: TimelineCell
  mark: TimelineRunMark
  previous: TimelineCell | null
  swatch: string | null
}) {
  const filled = cell.filled
  if (column.kind === 'scenery') {
    return (
      <span className="relative block h-full" data-timeline-cell={filled ? 'change' : mark.trackedLine ? 'tracked' : 'empty'}>
        {mark.trackedLine && <i aria-hidden className={TRACK_LINE_CLASS} />}
        {filled?.kind === 'scenery' && (
          <span className={cn('absolute inset-x-2 inset-y-1.5 z-[1] flex items-center overflow-hidden whitespace-nowrap rounded-md px-1.5 text-[10.5px] text-foreground', RUN_CLASS.scenery)}>
            {sceneryWords(filled.state, filled.transitionMs)}
          </span>
        )}
      </span>
    )
  }
  if (filled == null) return <span className="block h-full" data-timeline-cell="empty" />
  let body: ReactNode = null
  let off = false
  if (filled.kind === 'layer') {
    off = !filled.layer.enabled
    body = (
      <>
        {swatch != null && <PaletteSwatch colour={swatch} />}
        <i className="font-mono text-[10px] not-italic text-foreground/75" data-rank>
          {filled.rank}
        </i>
        {filled.glyphs.map((glyph, i) => (
          <i key={glyph} className={cn('text-[9.5px] not-italic text-muted-foreground', i === 0 && 'ml-auto', glyph === 'S' && 'font-bold text-amber-400')}>
            {glyph}
          </i>
        ))}
      </>
    )
  } else if (filled.kind === 'fx') {
    const before = previous?.filled?.kind === 'fx' ? previous.filled.effect.settings : null
    const change = mark.changed && before ? settingsChangeLabel(before, filled.effect.settings) : null
    body = (
      <>
        {mark.restart && <i className="not-italic text-violet-300" data-restart>↺</i>}
        {mark.start && <i className="font-mono not-italic text-foreground/75">∿</i>}
        {mark.changed && <i className="ml-auto not-italic text-violet-300" data-changed>◆ {change}</i>}
      </>
    )
  }
  return (
    <span className="relative block h-full" data-timeline-cell="filled">
      <span className={runSegmentClass(column.kind, mark, off ? 'border border-teal-300/60 bg-transparent text-muted-foreground before:hidden' : undefined)}>
        {body}
      </span>
      {column.kind === 'fx' && mark.restart && (
        <i aria-hidden className="absolute inset-x-3.5 -top-px z-[3] border-t-2 border-dotted border-violet-300" />
      )}
      {column.kind === 'fx' && mark.changed && (
        <i aria-hidden className="absolute left-1/2 -top-[5px] z-[3] -ml-1 size-[9px] rotate-45 border border-background bg-violet-300" />
      )}
    </span>
  )
}

/**
 * One rig cell (D7–D9): the colour with the level as its fill, the level, and marks for position, any
 * beam attribute that is no control and FX; under them, on a dark cell too, the controls it sets
 * ([RigControls]). Solid where the cue holds rows for exactly this target, outlined where its state arrives
 * from a Look, a palette or its group, a dash where it is dark. Equal neighbours join and ◆ marks a
 * change; an opened column draws a narrow cell per head; *Changes only* dims one equal to the cue above's. A click selects it. A cell on the clipboard
 * is drawn dashed; one a drag would change draws its ghost; a cell with a state carries a handle on
 * its top and bottom edge ([onHandle]), dragging it into the cues above or below (D14).
 */
function TimelineRigCellView({
  column,
  width,
  cell,
  family,
  mark,
  copied,
  ghost,
  waiting,
  unsaved,
  unchanged,
  onClick,
  onHandle,
}: CellSaveMarksProps & {
  column: TimelineColumn
  /** The column's, in px: a *Wide* one has room for a second control. */
  width: number
  cell: TimelineRigCell | undefined
  family: string | null
  mark: RigRunMark
  copied: boolean
  ghost: boolean
  unchanged: boolean
  onClick: (e: React.MouseEvent) => void
  onHandle?: (e: React.PointerEvent) => void
}) {
  const face = rigFace(cell, family)
  const overlays = (
    <>
      {copied && <span aria-hidden data-timeline-copied className="pointer-events-none absolute inset-x-1 inset-y-0.5 z-[3] rounded-md border border-dashed border-foreground/60" />}
      {ghost && (
        <span aria-hidden data-timeline-ghost="fill" className={cn('pointer-events-none absolute inset-x-2 inset-y-1 z-[2] rounded-md border border-dashed', RUN_CLASS.rig, 'opacity-60')} />
      )}
      <CellSaveMarks waiting={waiting} unsaved={unsaved} />
    </>
  )
  if (face == null || cell == null) {
    return (
      <div className="absolute inset-0" onClick={onClick} data-timeline-cell="empty">
        {overlays}
      </div>
    )
  }
  const handle = (edge: 'top' | 'bottom') =>
    onHandle == null ? null : (
      <button
        type="button"
        aria-label={`Drag ${column.name}'s state ${edge === 'top' ? 'up' : 'down'}`}
        data-timeline-handle={edge}
        className={cn(
          'absolute left-1/2 z-[4] h-2 w-6 -translate-x-1/2 cursor-ns-resize rounded-full border border-background bg-foreground/60 opacity-0 transition-opacity group-hover/cell:opacity-100 focus-visible:opacity-100',
          edge === 'top' ? 'top-0' : 'bottom-0',
        )}
        onPointerDown={onHandle}
        onClick={(e) => e.stopPropagation()}
      />
    )
  const intensity = face.families.find((f) => f.family === 'INTENSITY')
  const colour = face.families.find((f) => f.family === 'COLOUR')
  const own = family == null ? cell.own : face.families.every((f) => f.own)
  const dark = cell.dark && (family == null || family === 'INTENSITY')
  const heads = family == null && column.rig?.showHeads && cell.heads.length > 1 ? cell.heads : null
  const level = rigLevelWords(intensity)
  const controls = rigControls(face)
  const position = face.families.some((f) => f.family === 'POSITION')
  const beam = rigSetsBeam(face)
  const stateLine = dark || heads != null || colour != null || intensity != null || position || beam || face.fx.length > 0
  return (
    <div className="group/cell absolute inset-0" onClick={onClick} data-timeline-unchanged={unchanged || undefined}>
      <span
        className={cn('relative block h-full', unchanged && UNCHANGED_CLASS)}
        data-timeline-cell={own ? 'own' : 'arrives'}
        data-timeline-rig-dark={dark || undefined}
      >
        <span
          className={runSegmentClass('rig', mark, own ? undefined : 'border border-sky-300/60 bg-transparent before:hidden')}
        >
          <span className="flex min-w-0 flex-1 flex-col justify-center">
            {stateLine && (
              <span className="flex min-h-[12px] min-w-0 items-center gap-1 leading-[12px]" data-rig-state>
              {dark ? (
                <i className="not-italic text-muted-foreground" data-rig-dark>
                  —
                </i>
              ) : heads != null ? (
                <span className="flex min-w-0 flex-1 items-center gap-px" data-rig-heads>
                  {heads.map((head) => (
                    <RigSwatch key={head.key} colours={head.colour ? [head.colour] : []} level={head.level} dark={head.dark} />
                  ))}
                </span>
              ) : (
                <>
                  {(colour != null || intensity != null) && (
                    <RigSwatch colours={colour?.colours ?? []} level={intensity?.levelMax ?? intensity?.level ?? null} dark={false} />
                  )}
                  {level != null && <i className="font-mono text-[10px] not-italic tabular-nums text-foreground/80">{level}</i>}
                  {colour?.label && intensity == null && <i className="truncate text-[9.5px] not-italic text-foreground/80">{colour.label}</i>}
                </>
              )}
              <span className="ml-auto flex shrink-0 items-center gap-0.5 text-[9.5px] text-muted-foreground">
                {position && <i className="not-italic" data-rig-mark="position">P</i>}
                {beam && <i className="not-italic" data-rig-mark="beam">B</i>}
                {face.fx.length > 0 && <i className="not-italic text-violet-300" data-rig-mark="fx">∿</i>}
              </span>
              </span>
            )}
            {controls.length > 0 && <RigControls controls={controls} shown={width >= WIDE_PX ? 2 : 1} alone={!stateLine} />}
          </span>
        </span>
        {mark.changed && (
          <i aria-hidden data-changed className="absolute left-1/2 -top-[5px] z-[3] -ml-1 size-[9px] rotate-45 border border-background bg-sky-300" />
        )}
      </span>
      {overlays}
      {handle('top')}
      {handle('bottom')}
    </div>
  )
}

/**
 * A rig cell's controls, on a line of their own so a level reads down a *Compact* column: the first
 * [shown] by name and value (*Fog 100%*), then how many more. A name gives way before a level does.
 * With no state line above ([alone]), one option in words takes that line for its name.
 */
function RigControls({
  controls,
  shown,
  alone,
}: {
  controls: NonNullable<TimelineRigFamily['controls']>
  shown: number
  alone: boolean
}) {
  const more = controls.length - shown
  const isLevel = (value: string) => value.endsWith('%')
  const stacked = alone && controls.length === 1 && !isLevel(controls[0].value)
  return (
    <span className="-mr-1 flex min-w-0 items-center gap-1 text-[9.5px] leading-[12px] tracking-tighter text-foreground/80" data-rig-controls>
      {controls.slice(0, shown).map((control) => (
        <span key={control.attribute} className={cn('flex min-w-0', stacked ? 'flex-col' : 'gap-[2px]')}>
          <span className="min-w-[1.5em] truncate">{control.name}</span>{' '}
          <span className={cn('text-foreground', isLevel(control.value) ? 'shrink-0' : 'truncate')}>{control.value}</span>
        </span>
      ))}
      {more > 0 && <span className="shrink-0 text-muted-foreground">+{more}</span>}
    </span>
  )
}

/** A rig cell's swatch: its colour, striped where heads differ, filled to its level from the foot. */
function RigSwatch({ colours, level, dark }: { colours: readonly string[]; level: number | null; dark: boolean }) {
  const background =
    colours.length === 0
      ? 'rgb(255 255 255 / 0.55)'
      : colours.length === 1
        ? colours[0]
        : `repeating-linear-gradient(135deg, ${colours.map((c, i) => `${c} ${i * 3}px ${(i + 1) * 3}px`).join(', ')})`
  const fill = dark ? 0 : level == null ? 100 : Math.max(8, Math.round((level / 255) * 100))
  return (
    <i aria-hidden data-rig-swatch className="relative size-[10px] shrink-0 overflow-hidden rounded-[2px] border border-foreground/20 bg-background/40">
      <i className="absolute inset-x-0 bottom-0" style={{ height: `${fill}%`, background }} />
    </i>
  )
}

const FAMILY_WORD: Record<string, string> = { INTENSITY: 'Intensity', COLOUR: 'Colour', POSITION: 'Position', BEAM: 'Beam' }

function rigCellTitle(column: TimelineColumn, cell: TimelineRigCell | undefined, cue: CueStackCueRow, family: string | null, loaded: boolean): string {
  const at = cue.cueNumber ? `Q${cue.cueNumber}` : cue.name
  if (column.rig?.hidden) return `${column.name} is hidden in this show`
  if (!loaded) return `${column.name} — its states are read off the running show`
  const face = rigFace(cell, family)
  if (face == null || cell == null) return `${column.name} — nothing in ${at}`
  const parts = face.families.map((f) => `${FAMILY_WORD[f.family] ?? f.family} ${rigValueWords(f)}, ${rigSourceWords(f)}`)
  const fx = face.fx.map((x) => `${x.fxType}${x.attribute ? ` · ${x.attribute}` : ''}${x.exact ? '' : x.via ? ` from ${x.via}` : ' over more than it'}`)
  return [`${column.name} in ${at}${cell.dark ? ' — dark' : ''}`, ...parts, ...(fx.length > 0 ? [`FX: ${fx.join(', ')}`] : [])].join('\n')
}

function PaletteSwatch({ colour }: { colour: string }) {
  return <i aria-hidden data-swatch className="size-[9px] shrink-0 rounded-[2px]" style={{ background: colour }} />
}

function TimelineMarkerCell({ column, mark }: { column: TimelineColumn; mark: TimelineMarkerMark | undefined }) {
  if (mark == null) return null
  if (column.kind === 'scenery') return mark.trackedLine ? <i aria-hidden className={TRACK_LINE_CLASS} data-timeline-through /> : null
  if (!mark.through) return null
  return <span aria-hidden data-timeline-through className={runSegmentClass(column.kind, { start: false, end: false })} />
}

/**
 * One row of the *Dark* column (design §5.6): each move crossing it as a hatched segment in its
 * lane, the cue's own read-out where moves land (`☾ 6 · ▲ 1`, *Off · 4 live*), else `☾ 4 → Q12`
 * where a move starts. Read-only: a tap opens the cue the move is for at its Move in dark.
 */
function TimelineDarkCell({
  entryId,
  dark,
  onOpen,
}: {
  entryId: number
  dark: TimelineDarkDraw | undefined
  onOpen: (entryId: number) => void
}) {
  if (dark == null) return null
  const { marks } = dark
  const entryLabel = (id: number) => dark.labels.get(id) ?? `entry ${id}`
  const cell = darkCellOf(dark.entry)
  const face = darkCellShows(cell)
  const starts = marks.filter((m) => m.start)
  if (!face && marks.length === 0) return null
  // Where moves land here, this cue; else the move starting here, else the one passing through.
  const opens = face ? entryId : (starts[0] ?? marks[0]).span.toEntryId
  const words = [
    face ? darkCellSentence(cell) : null,
    ...starts.map((m) => `${m.span.heads} head${m.span.heads === 1 ? '' : 's'} moved in the dark here for ${entryLabel(m.span.toEntryId)}`),
  ].filter((w) => w != null)
  const said = words.length > 0 ? words.join('; ') : `Moving in the dark for ${entryLabel(opens)}`
  return (
    <span className="relative block h-full w-full" data-timeline-dark={entryId}>
      <TimelineDarkSegments marks={marks} lanes={dark.lanes} />
      <button
        type="button"
        className="absolute inset-0 z-[2] flex items-center gap-1 overflow-hidden whitespace-nowrap px-2 text-[10px] text-indigo-700 dark:text-indigo-200"
        onClick={() => onOpen(opens)}
        title={`${said} — open ${entryLabel(opens)}'s Move in dark`}
        aria-label={`Move in dark at ${entryLabel(entryId)}: ${said}`}
      >
        {face ? (
          <DarkCellFace cell={cell} />
        ) : starts.length > 0 ? (
          <span className="rounded bg-background/85 px-1 font-mono">{darkSpanStartWords(starts[0].span, entryLabel(starts[0].span.toEntryId))}</span>
        ) : null}
      </button>
    </span>
  )
}

/** The hatched segments of the moves crossing one row, a marker's included, each in its lane. */
function TimelineDarkSegments({ marks, lanes }: { marks: readonly DarkSpanMark[] | undefined; lanes: number }) {
  if (marks == null || marks.length === 0 || lanes === 0) return null
  return (
    <>
      {marks.map((m) => (
        <i
          key={`${m.span.fromEntryId}-${m.span.toEntryId}`}
          aria-hidden
          data-dark-span={`${m.span.fromEntryId}-${m.span.toEntryId}`}
          data-dark-start={m.start || undefined}
          data-dark-end={m.end || undefined}
          className={cn(
            'pointer-events-none absolute z-[1]',
            DARK_SPAN_CLASS,
            m.start ? 'top-1 rounded-t-md' : '-top-px border-t-0',
            m.end ? 'bottom-1 rounded-b-md' : '-bottom-px border-b-0',
          )}
          style={{
            left: `calc(6px + ${m.span.lane} * (100% - 12px) / ${lanes})`,
            width: `calc((100% - 12px) / ${lanes} - 2px)`,
          }}
        />
      ))}
    </>
  )
}

function sceneryWords(state: SceneryState, transitionMs: number | null): string {
  const words = shortSceneryWords(undefined, state) || 'no state'
  const clock = clockWords(transitionMs)
  return clock == null ? words : `${words} · ${clock}`
}

function cellTitle(column: TimelineColumn, cell: TimelineCell, cue: CueStackCueRow): string {
  const at = cue.cueNumber ? `Q${cue.cueNumber}` : cue.name
  const filled = cell.filled
  if (filled == null) {
    if (cell.tracked != null) return `${column.name} — ${shortSceneryWords(undefined, cell.tracked)}, tracked into ${at}`
    return `${column.name} · ${column.sub} — not in ${at}`
  }
  if (filled.kind === 'layer') {
    return `${column.name} · ${column.sub} in ${at} — rank ${filled.rank}${filled.glyphs.length ? ` · ${filled.glyphs.join(' ')}` : ''}`
  }
  if (filled.kind === 'fx') return `${column.name} · ${column.sub} in ${at}${filled.effect.runUuid ? '' : ' — in no run'}`
  return `${column.name} in ${at} — ${sceneryWords(filled.state, filled.transitionMs)}`
}

/**
 * The Scenery chip's menu: which of the stack's scenery elements this window shows. It writes the
 * hidden uuids, keeping those of elements this stack does not move, so another stack's pick stands.
 */
function TimelineSceneryPick({
  columns,
  hidden,
  onChange,
}: {
  columns: readonly TimelineColumn[]
  hidden: ReadonlySet<string>
  onChange: (hidden: string[]) => void
}) {
  const uuids = columns.flatMap((c) => (c.elementUuid == null ? [] : [c.elementUuid]))
  const hiddenHere = uuids.filter((u) => hidden.has(u)).length
  const set = (uuid: string, shown: boolean) =>
    onChange(shown ? [...hidden].filter((u) => u !== uuid) : [...hidden, uuid])
  const others = [...hidden].filter((u) => !uuids.includes(u))
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button
          variant="outline"
          size="sm"
          className="h-7 w-6 shrink-0 rounded-l-none border-l-0 px-0"
          aria-label="Choose the scenery shown"
          disabled={uuids.length === 0}
          title={
            uuids.length === 0
              ? 'This stack moves no scenery'
              : hiddenHere === 0
                ? 'Choose the scenery shown'
                : `${hiddenHere} of ${uuids.length} scenery hidden`
          }
        >
          <ChevronDown className="size-3.5" />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="start" className="max-h-80 overflow-y-auto">
        <DropdownMenuLabel className="text-xs">Scenery shown</DropdownMenuLabel>
        {columns.map((column) =>
          column.elementUuid == null ? null : (
            <DropdownMenuCheckboxItem
              key={column.id}
              checked={!hidden.has(column.elementUuid)}
              onCheckedChange={(checked) => set(column.elementUuid!, checked === true)}
              onSelect={(e) => e.preventDefault()}
            >
              <span className="truncate">{column.name}</span>
              <span className="ml-auto pl-3 text-xs text-muted-foreground">{column.sub}</span>
            </DropdownMenuCheckboxItem>
          ),
        )}
        <DropdownMenuSeparator />
        <DropdownMenuItem disabled={hiddenHere === 0} onSelect={(e) => (e.preventDefault(), onChange(others))}>
          Show all
        </DropdownMenuItem>
        <DropdownMenuItem
          disabled={hiddenHere === uuids.length}
          onSelect={(e) => (e.preventDefault(), onChange([...others, ...uuids]))}
        >
          Hide all
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

function TimelineLegend({ cues, markers, columns, dark }: { cues: number; markers: number; columns: number; dark: boolean }) {
  return (
    <SheetPage.Footer>
      <span>
        {cues} cue{cues === 1 ? '' : 's'}
        {markers > 0 ? ` · ${markers} marker${markers === 1 ? '' : 's'}` : ''} · {columns} column{columns === 1 ? '' : 's'}
      </span>
      {(['look', 'palette', 'fx'] as const).map((kind) => (
        <span key={kind} className="inline-flex items-center gap-1.5">
          <LegendSwatch className={cn('relative overflow-hidden before:absolute before:inset-y-0 before:left-0 before:w-0.5', RUN_CLASS[kind])} />
          {kind === 'fx' ? 'FX run' : kind === 'look' ? 'Look' : 'Palette'}
        </span>
      ))}
      <span className="inline-flex items-center gap-1.5">
        <LegendSwatch className={RUN_CLASS.scenery} />
        Scenery change, <i aria-hidden className="inline-block h-2.5 w-0.5 bg-amber-300/60" /> tracked
      </span>
      <span className="inline-flex items-center gap-1.5">
        <LegendSwatch className={cn('relative overflow-hidden before:absolute before:inset-y-0 before:left-0 before:w-0.5', RUN_CLASS.rig)} />
        Rig, its own rows · <LegendSwatch className="border border-sky-300/60" /> from a Look, palette or group
      </span>
      <span>
        <span className="font-mono">2</span> rank, 1 at the bottom
      </span>
      <span>
        <span className="text-violet-300">◆</span> changed in place · <span className="text-violet-300">↺</span> restarts
      </span>
      <span>
        <b className="text-amber-400">S</b> stomp · 60% amount · C mask · ⏱ timed · M master
      </span>
      {dark && (
        <span className="inline-flex items-center gap-1.5">
          <LegendSwatch className={DARK_SPAN_CLASS} />
          Moved in dark, from the cue it moves in to the cue it is for
        </span>
      )}
    </SheetPage.Footer>
  )
}
