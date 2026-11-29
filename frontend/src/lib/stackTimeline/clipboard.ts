import type { CueTarget } from '@/api/cuesApi'

/**
 * The Timeline's clipboard (lighting7 timeline-rig plan D16, P4): which cells were copied and whether
 * they were cut, never their values — a paste asks the desk to copy from those cues as they stand.
 * Kept in `localStorage`, one for every window and stack of the desk on this machine, another
 * window's copy arriving through the `storage` event. Anything unreadable is an empty clipboard.
 */

/**
 * What a copied cell was, enough to paste it: a rig cell by its target; a Look or palette cell by its
 * record, with the layer whose settings it lends (none for a value palette's rows); an FX cell by its
 * row and its column's identity; a scenery cell by its element.
 */
export type TimelineClipColumn =
  | { kind: 'rig'; target: CueTarget }
  | { kind: 'look'; sourceId: number; layerId: number | null }
  | { kind: 'palette'; sourceId: number; target: CueTarget | null; layerId: number | null }
  | { kind: 'fx'; fxUuid: string; fxType: string; attribute: string | null; targetType: string; targetKey: string }
  | { kind: 'scenery'; elementUuid: string }

/** One copied cell: its cue, its offset from the copied block's corner, its grid column and what it was. */
export interface TimelineClipCell {
  cueId: number
  /** Cue rows below the block's first: a block pastes the same number of cue rows down. */
  row: number
  /** Rig columns right of the block's leftmost rig column; 0 for the other kinds, which paste into their own column. */
  col: number
  /** The grid column it was copied from. */
  columnId?: string
  column: TimelineClipColumn
}

export interface TimelineClip {
  projectId: number
  stackId: number
  /** The family segment when it was copied, the mask its paste carries (D10); null for every family. */
  family: string | null
  /** ⌘X: the paste turns these cells off in its own batch, a move (§3.5). */
  cut?: boolean
  cells: TimelineClipCell[]
}

const KEY = 'timeline.clipboard'

function isTarget(t: unknown): t is CueTarget {
  const target = t as Partial<CueTarget> | null
  return typeof target === 'object' && target != null && (target.type === 'fixture' || target.type === 'group') && typeof target.key === 'string'
}

const isId = (n: unknown): boolean => n == null || Number.isInteger(n)

function isColumn(c: unknown): c is TimelineClipColumn {
  const column = c as Record<string, unknown> | null
  if (typeof column !== 'object' || column == null) return false
  switch (column.kind) {
    case 'rig':
      return isTarget(column.target)
    case 'look':
      return Number.isInteger(column.sourceId) && isId(column.layerId)
    case 'palette':
      return Number.isInteger(column.sourceId) && isId(column.layerId) && (column.target == null || isTarget(column.target))
    case 'fx':
      return (
        typeof column.fxUuid === 'string' &&
        typeof column.fxType === 'string' &&
        (column.attribute == null || typeof column.attribute === 'string') &&
        typeof column.targetType === 'string' &&
        typeof column.targetKey === 'string'
      )
    case 'scenery':
      return typeof column.elementUuid === 'string'
    default:
      return false
  }
}

function isCell(c: unknown): c is TimelineClipCell {
  const cell = c as Partial<TimelineClipCell> | null
  return (
    typeof cell === 'object' &&
    cell != null &&
    Number.isInteger(cell.cueId) &&
    Number.isInteger(cell.row) &&
    Number.isInteger(cell.col) &&
    (cell.columnId == null || typeof cell.columnId === 'string') &&
    isColumn(cell.column)
  )
}

/** [raw] as a clip, or null for anything that is not one. */
export function parseTimelineClip(raw: string | null): TimelineClip | null {
  if (raw == null) return null
  try {
    const clip = JSON.parse(raw) as Partial<TimelineClip> | null
    if (typeof clip !== 'object' || clip == null) return null
    if (!Number.isInteger(clip.projectId) || !Number.isInteger(clip.stackId)) return null
    if (clip.family != null && typeof clip.family !== 'string') return null
    if (!Array.isArray(clip.cells) || clip.cells.length === 0 || !clip.cells.every(isCell)) return null
    if (clip.cut != null && typeof clip.cut !== 'boolean') return null
    return { projectId: clip.projectId!, stackId: clip.stackId!, family: clip.family ?? null, ...(clip.cut ? { cut: true } : {}), cells: clip.cells }
  } catch {
    return null
  }
}

function readRaw(): string | null {
  try {
    return window.localStorage.getItem(KEY)
  } catch {
    return null
  }
}

let lastRaw: string | null | undefined
let lastClip: TimelineClip | null = null
const listeners = new Set<() => void>()

function onStorage(e: StorageEvent) {
  if (e.key === KEY || e.key === null) listeners.forEach((fn) => fn())
}

/** The clipboard as `useSyncExternalStore` reads it. */
export const timelineClipboard = {
  subscribe(onChange: () => void): () => void {
    if (listeners.size === 0) window.addEventListener('storage', onStorage)
    listeners.add(onChange)
    return () => {
      listeners.delete(onChange)
      if (listeners.size === 0) window.removeEventListener('storage', onStorage)
    }
  },
  getSnapshot(): TimelineClip | null {
    const raw = readRaw()
    if (raw !== lastRaw) {
      lastRaw = raw
      lastClip = parseTimelineClip(raw)
    }
    return lastClip
  },
  getServerSnapshot: (): TimelineClip | null => null,
  set(clip: TimelineClip | null) {
    try {
      if (clip == null) window.localStorage.removeItem(KEY)
      else window.localStorage.setItem(KEY, JSON.stringify(clip))
    } catch {
      // Storage unavailable: nothing to paste from in another window, and none here either.
    }
    listeners.forEach((fn) => fn())
  },
}
