import type { MoveInDarkPlanEntry } from '@/api/cueStacksApi'
import type { TimelineRigCell } from '@/api/stackTimelineApi'
import { cellAt, type TimelineCells } from './cells'
import type { TimelineClip } from './clipboard'
import { kept } from './kept'
import type { DarkColumn, DarkSpanMark } from './darkSpans'
import type { TimelineCell, TimelineColumn, TimelineMarkerMark, TimelineRunMark } from './model'
import { clipHolds } from './paste'
import { timelineCellKey } from './pendingEdits'
import { rigRunMarkAt, type RigRunMark, type TimelineRigCells } from './rig'
import { runMarkAt, type TimelineRuns } from './runs'

/**
 * What each row of the Timeline draws, gathered from the stack's derived maps onto the row itself, so
 * a row whose own cells have not changed is the same data as before and is not drawn again. Pure.
 */

/** Everything one cell draws. */
export interface TimelineCellDraw {
  cell: TimelineCell
  mark: TimelineRunMark
  /** The cue above's cell, where this one names what changed from it. */
  previous: TimelineCell | null
  rigCell: TimelineRigCell | undefined
  rigMark: RigRunMark
  waiting: boolean
  unsaved: boolean
  /** Equal to the cue above's, under *Changes only*. */
  unchanged: boolean
  copied: boolean
  ghost: 'fill' | 'empty' | null
}

/** What a row draws in the *Dark* column. */
export interface TimelineDarkDraw {
  marks: readonly DarkSpanMark[]
  lanes: number
  entry: MoveInDarkPlanEntry | undefined
  /** The label of this entry and of each its spans end at, by entry id. */
  labels: ReadonlyMap<number, string>
}

/** The marks of an empty cell with nothing to say. */
const EMPTY_DRAW: TimelineCellDraw = {
  cell: { filled: null, tracked: null },
  mark: { start: false, end: false, restart: false, changed: false, trackedLine: false },
  previous: null,
  rigCell: undefined,
  rigMark: rigRunMarkAt(undefined, 0),
  waiting: false,
  unsaved: false,
  unchanged: false,
  copied: false,
  ghost: null,
}

/** The cells of one cue row, by column id. One that draws nothing is absent. */
export type TimelineRowDraws = ReadonlyMap<string, TimelineCellDraw>

export function cellDrawAt(draws: TimelineRowDraws | undefined, columnId: string): TimelineCellDraw {
  return draws?.get(columnId) ?? EMPTY_DRAW
}

/** The cues with a cell in [sets], each a set of [timelineCellKey]s. */
export function cuesOfCells(...sets: (ReadonlySet<string> | null)[]): ReadonlySet<number> {
  const out = new Set<number>()
  for (const set of sets) for (const key of set ?? []) out.add(Number.parseInt(key, 10))
  return out
}

export interface TimelineDrawSources {
  shown: readonly TimelineColumn[]
  grid: TimelineCells
  marks: TimelineRuns
  rigGrid: TimelineRigCells
  rigMarks: ReadonlyMap<string, ReadonlyMap<number, RigRunMark>>
  waiting: ReadonlySet<string>
  unsaved: ReadonlySet<string> | null
  /** The cues with a cell in either (`cuesOfCells`). */
  flagged: ReadonlySet<number>
  /** `entryId|columnId` (`unchangedCells`). */
  unchanged: ReadonlySet<string> | null
  clip: TimelineClip | null
  here: { projectId: number; stackId: number }
  /** The cells a drag in one column would change, by entry id. */
  ghosts: { columnId: string; cells: ReadonlyMap<number, 'fill' | 'empty'> } | null
}

const drawsOfRow = kept<ReadonlyMap<string, TimelineCell>, TimelineRowDraws>()

/** The cells one cue draws, the same object while nothing they are drawn from has changed; [previousEntryId] is the cue entry above it, or null for the first. */
export function cueRowDraws(entryId: number, cueId: number, previousEntryId: number | null, from: TimelineDrawSources): TimelineRowDraws {
  const make = () => makeRowDraws(entryId, cueId, previousEntryId, from)
  const cells = from.grid.get(entryId)
  if (cells == null || from.flagged.has(cueId) || from.ghosts?.cells.has(entryId)) return make()
  const above = previousEntryId == null ? undefined : from.grid.get(previousEntryId)
  const { shown, rigMarks, unchanged, clip, here } = from
  return drawsOfRow(cells, [above, from.marks.cue.get(entryId), from.rigGrid.get(entryId), shown, rigMarks, unchanged, clip, here], make)
}

function makeRowDraws(entryId: number, cueId: number, previousEntryId: number | null, from: TimelineDrawSources): TimelineRowDraws {
  const out = new Map<string, TimelineCellDraw>()
  const filled = from.grid.get(entryId)
  const marked = from.marks.cue.get(entryId)
  const rig = from.rigGrid.get(entryId)
  const ghost = from.ghosts?.cells.get(entryId) ?? null
  const flagged = from.flagged.has(cueId)
  for (const column of from.shown) {
    const { id } = column
    const key = flagged ? timelineCellKey(cueId, id) : ''
    const waiting = flagged && from.waiting.has(key)
    const unsaved = flagged && (from.unsaved?.has(key) ?? false)
    const unchanged = from.unchanged?.has(`${entryId}|${id}`) ?? false
    const copied = from.clip != null && clipHolds(from.clip, from.here, cueId, id, column.rig?.target)
    const ghostHere = ghost != null && from.ghosts?.columnId === id ? ghost : null
    const cell = filled?.get(id)
    const mark = marked?.get(id)
    const rigCell = column.kind === 'rig' ? rig?.get(id) : undefined
    if (cell == null && mark == null && rigCell == null && !waiting && !unsaved && !unchanged && !copied && ghostHere == null) continue
    out.set(id, {
      cell: cell ?? EMPTY_DRAW.cell,
      mark: mark ?? runMarkAt(from.marks, entryId, id),
      previous: mark?.changed === true && previousEntryId != null ? cellAt(from.grid, previousEntryId, id) : null,
      rigCell,
      rigMark: rigCell == null ? EMPTY_DRAW.rigMark : rigRunMarkAt(from.rigMarks.get(id), entryId),
      waiting,
      unsaved,
      unchanged,
      copied,
      ghost: ghostHere,
    })
  }
  return out
}

/** The columns a marker's row draws a run, a tracked line or a joined rig state through, by column id. */
export function markerRowMarks(
  entryId: number,
  marks: TimelineRuns,
  rigThrough: ReadonlyMap<string, ReadonlySet<number>>,
): ReadonlyMap<string, TimelineMarkerMark> {
  const out = new Map(marks.marker.get(entryId))
  for (const [columnId, entries] of rigThrough) if (entries.has(entryId)) out.set(columnId, { through: true, trackedLine: false })
  return out
}

/** What a row draws in the *Dark* column, or undefined where no move and no read-out is on it. */
export function darkRowDraw(
  entryId: number,
  dark: DarkColumn,
  entry: MoveInDarkPlanEntry | undefined,
  labelOf: (entryId: number) => string,
): TimelineDarkDraw | undefined {
  const marks = dark.byEntry.get(entryId) ?? []
  if (marks.length === 0 && entry == null) return undefined
  const labels = new Map([entryId, ...marks.map((m) => m.span.toEntryId)].map((id) => [id, labelOf(id)]))
  return { marks, lanes: dark.lanes, entry, labels }
}
