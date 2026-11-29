import type { CueTarget } from '@/api/cuesApi'

/**
 * The Timeline's clipboard (lighting7 timeline-rig plan D16, P4): which cells were copied, never their
 * values — a paste asks the desk to copy from those cues as they stand when it lands. Kept in
 * `localStorage`, so every window of the desk on this machine shares one, across stacks; another
 * window's copy reaches this one through the `storage` event. Read defensively: a value another build
 * wrote, or none at all, reads as an empty clipboard.
 */

/** One copied rig cell: its cue, its offset from the copied block's corner, and its target. */
export interface TimelineClipCell {
  cueId: number
  /** Cue rows below the block's first: a block pastes the same number of cue rows down. */
  row: number
  /** Rig columns right of the block's leftmost. */
  col: number
  column: { kind: 'rig'; target: CueTarget }
}

export interface TimelineClip {
  projectId: number
  stackId: number
  /** The family segment when it was copied, the mask its paste carries (D10); null for every family. */
  family: string | null
  cells: TimelineClipCell[]
}

const KEY = 'timeline.clipboard'

function isTarget(t: unknown): t is CueTarget {
  const target = t as Partial<CueTarget> | null
  return typeof target === 'object' && target != null && (target.type === 'fixture' || target.type === 'group') && typeof target.key === 'string'
}

function isCell(c: unknown): c is TimelineClipCell {
  const cell = c as Partial<TimelineClipCell> | null
  return (
    typeof cell === 'object' &&
    cell != null &&
    Number.isInteger(cell.cueId) &&
    Number.isInteger(cell.row) &&
    Number.isInteger(cell.col) &&
    cell.column?.kind === 'rig' &&
    isTarget(cell.column.target)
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
    return { projectId: clip.projectId!, stackId: clip.stackId!, family: clip.family ?? null, cells: clip.cells }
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
