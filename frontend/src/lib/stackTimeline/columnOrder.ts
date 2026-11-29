import type { CueTarget } from '@/api/cuesApi'
import { createSyncStore, sessionStorageArea, type SyncStore } from '@/lib/syncStore'
import { TIMELINE_KINDS, type TimelineKind } from './model'

function parseIds(parsed: unknown): string[] | null {
  return Array.isArray(parsed) && parsed.every((id) => typeof id === 'string') ? parsed : null
}

const orderStores = new Map<number, SyncStore<string[] | null>>()

/**
 * This window's column order for one stack (C7): `sessionStorage timeline.columns.<stackId>`, every
 * column id in the order last arranged. Per window and never stored on the desk — the desk derives
 * the columns, and a window only rearranges them.
 */
export function timelineColumnOrderStore(stackId: number): SyncStore<string[] | null> {
  let store = orderStores.get(stackId)
  if (store == null) {
    store = createSyncStore<string[] | null>({
      key: `timeline.columns.${stackId}`,
      fallback: null,
      parse: parseIds,
      storage: sessionStorageArea,
    })
    orderStores.set(stackId, store)
  }
  return store
}

export interface StoredTimelineFilters {
  /** The shape's version; see [TIMELINE_FILTERS_VERSION]. */
  version: number
  kinds: TimelineKind[]
  family: string | null
  selectionOnly: boolean
  /** The scenery elements' uuids hidden, so an element the stack starts to move shows. */
  hiddenScenery: string[]
  /** The other columns a header's *Hide* took away, by stack id then column id (timeline-rig plan D20). */
  hiddenColumns: Record<string, string[]>
  /** *Compact*, today's widths, or *Wide* (D21). */
  density: TimelineDensity
  /** *Changes only*: every cell equal to the cue above's dimmed (D22). */
  changesOnly: boolean
}

export type TimelineDensity = 'compact' | 'wide'

/** 2 from when the Rig kind joined: a window's kinds stored before then gain it, as it would have been on. */
export const TIMELINE_FILTERS_VERSION = 2

const ALL_KINDS: StoredTimelineFilters = {
  version: TIMELINE_FILTERS_VERSION,
  kinds: [...TIMELINE_KINDS],
  family: null,
  selectionOnly: false,
  hiddenScenery: [],
  hiddenColumns: {},
  density: 'compact',
  changesOnly: false,
}

function parseHiddenColumns(parsed: unknown): Record<string, string[]> {
  if (typeof parsed !== 'object' || parsed == null || Array.isArray(parsed)) return {}
  const byStack: Record<string, string[]> = {}
  for (const [stackId, ids] of Object.entries(parsed)) {
    const parsedIds = parseIds(ids)
    if (parsedIds != null && parsedIds.length > 0) byStack[stackId] = parsedIds
  }
  return byStack
}

export function parseTimelineFilters(parsed: unknown): StoredTimelineFilters {
  if (typeof parsed !== 'object' || parsed == null) return ALL_KINDS
  const p = parsed as Partial<StoredTimelineFilters>
  const kinds = Array.isArray(p.kinds) ? p.kinds.filter((k): k is TimelineKind => TIMELINE_KINDS.includes(k as TimelineKind)) : ALL_KINDS.kinds
  const beforeRig = typeof p.version !== 'number' || p.version < 2
  return {
    version: TIMELINE_FILTERS_VERSION,
    kinds: beforeRig && !kinds.includes('rig') ? [...kinds, 'rig'] : kinds,
    family: typeof p.family === 'string' ? p.family : null,
    selectionOnly: p.selectionOnly === true,
    hiddenScenery: parseIds(p.hiddenScenery) ?? [],
    hiddenColumns: parseHiddenColumns(p.hiddenColumns),
    density: p.density === 'wide' ? 'wide' : 'compact',
    changesOnly: p.changesOnly === true,
  }
}

/** Row B's filters, per window (§4.3): `sessionStorage timeline.filters`. */
export const timelineFiltersStore = createSyncStore<StoredTimelineFilters>({
  key: 'timeline.filters',
  fallback: ALL_KINDS,
  parse: parseTimelineFilters,
  storage: sessionStorageArea,
})

/**
 * A Look, palette or FX column a window added with *+ Column*: empty until a cell is filled (§4.4).
 * An FX's [sourceId] is unused and its [fxType] names it (timeline-rig plan D19).
 */
export interface StoredExtraColumn {
  kind: 'look' | 'palette' | 'fx'
  sourceId: number
  name: string
  target: CueTarget | null
  families: string[]
  fxType?: string
}

function parseExtras(parsed: unknown): StoredExtraColumn[] {
  if (!Array.isArray(parsed)) return []
  return parsed.filter(
    (c): c is StoredExtraColumn =>
      typeof c === 'object' &&
      c != null &&
      (c.kind === 'look' || c.kind === 'palette' || (c.kind === 'fx' && typeof c.fxType === 'string')) &&
      typeof c.sourceId === 'number' &&
      typeof c.name === 'string' &&
      Array.isArray(c.families) &&
      (c.target === null || (typeof c.target === 'object' && typeof c.target.key === 'string' && typeof c.target.type === 'string')),
  )
}

const extraStores = new Map<number, SyncStore<StoredExtraColumn[]>>()

/** This window's added columns for one stack: `sessionStorage timeline.extra.<stackId>`. */
export function timelineExtraColumnsStore(stackId: number): SyncStore<StoredExtraColumn[]> {
  let store = extraStores.get(stackId)
  if (store == null) {
    store = createSyncStore<StoredExtraColumn[]>({
      key: `timeline.extra.${stackId}`,
      fallback: [],
      parse: parseExtras,
      storage: sessionStorageArea,
    })
    extraStores.set(stackId, store)
  }
  return store
}
