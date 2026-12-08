import { useSyncExternalStore } from 'react'
import type { ActiveFx } from '@/store/fixtureFx'
import type { ProgrammerLayer } from '@/api/programmerWsApi'
import { createSyncStore, sessionStorageArea } from './syncStore'

/**
 * **The programmer's tables** (tables-colours plan D1): the programmer is one page whose row B
 * starts with a tab per table — **Values · Stack · FX · Scenery** — at `/programmer?table=`. This
 * is the model, with no React beyond the store's hook: which table a window shows, the view each
 * table keeps (sort, filter, partition chip) and how both ride the query string, and the row rules
 * the tables share.
 *
 * **Which table is a per-window fact** (`programmer.table`, `sessionStorage`), as the busk view's
 * focus is: the Screens sheet sets it on another window through `windows.viewOptions {table}`, the
 * announce carries it, and the page mirrors it into `?table=` with `replace`. A `?table=` arriving
 * (a ⌘K deep link, a copied link) wins and is remembered.
 *
 * **A table's view rides the query string and is remembered per window** — `?sort=`, `?dir=`, `?q=`
 * and the table's chip (`?kind=` on Stack, `?home=` on FX). A change is remembered and mirrored with
 * `replace`; arriving with any of them is the view, and arriving with none takes the remembered one.
 * Scroll is remembered beside it and kept out of the URL, so a copied link does not land half way
 * down someone else's list. Values keeps no view here: its filter and columns are the grid's own.
 */

export type ProgrammerTable = 'values' | 'stack' | 'fx' | 'scenery'
export const PROGRAMMER_TABLES: readonly ProgrammerTable[] = ['values', 'stack', 'fx', 'scenery']

export const PROGRAMMER_TABLE_LABELS: Readonly<Record<ProgrammerTable, string>> = {
  values: 'Values',
  stack: 'Stack',
  fx: 'FX',
  scenery: 'Scenery',
}

/** The `viewOptions` key the announce carries and `windows.viewOptions` sets. */
export const VIEW_OPTION_PROGRAMMER_TABLE = 'table'

export function parseProgrammerTable(raw: unknown): ProgrammerTable | null {
  return raw === 'values' || raw === 'stack' || raw === 'fx' || raw === 'scenery' ? raw : null
}

const tableStore = createSyncStore<ProgrammerTable>({
  key: 'programmer.table',
  fallback: 'values',
  parse: (parsed) => parseProgrammerTable(parsed) ?? 'values',
  storage: sessionStorageArea,
})

export function useProgrammerTable(): ProgrammerTable {
  return useSyncExternalStore(tableStore.subscribe, tableStore.getSnapshot, tableStore.getServerSnapshot)
}

/**
 * Whether this window shows the Values table, asked only while [asking]: a boolean subscription,
 * so a move between the other three wakes nobody, and none at all while the caller does not care.
 */
export function useValuesTableShown(asking: boolean): boolean {
  return useSyncExternalStore(
    tableStore.subscribe,
    () => !asking || tableStore.getSnapshot() === 'values',
    () => !asking || tableStore.getServerSnapshot() === 'values',
  )
}

export function getProgrammerTable(): ProgrammerTable {
  return tableStore.getSnapshot()
}

export function setProgrammerTable(table: ProgrammerTable): void {
  tableStore.set(table)
}

/** A `windows.viewOptions` frame aimed at this window's programmer: `{table}`, ignored when unknown. */
export function applyProgrammerViewOptions(options: Readonly<Record<string, string>>): void {
  const table = parseProgrammerTable(options[VIEW_OPTION_PROGRAMMER_TABLE])
  if (table != null) setProgrammerTable(table)
}

/** Test seam. */
export function resetProgrammerTableStore(): void {
  tableStore.reset()
}

// ── The view ────────────────────────────────────────────────────────────────────────────────

export type SortDir = 'asc' | 'desc'

export interface TableView {
  /** A column key, or null for the desk's own order. */
  sort: string | null
  dir: SortDir
  /** The filter field. */
  q: string
  /** The partition chip — a layer kind, an FX home — or null for *All*. */
  chip: string | null
}

export const DEFAULT_TABLE_VIEW: TableView = { sort: null, dir: 'asc', q: '', chip: null }

/** The query-string name of each table's chip, or null for a table that has none. */
export const CHIP_PARAM: Readonly<Record<ProgrammerTable, string | null>> = {
  values: null,
  stack: 'kind',
  fx: 'home',
  scenery: null,
}

/**
 * The view a query string states for [table], or null when it states none — no `sort`, `q` or chip —
 * which is what tells an arrival that should take the remembered view from one that brings its own.
 * Values states none: its filter and columns are the grid's.
 */
export function viewFromSearch(params: URLSearchParams, table: ProgrammerTable): TableView | null {
  if (table === 'values') return null
  const chipParam = CHIP_PARAM[table]
  const states =
    params.has('sort') || params.has('dir') || params.has('q') || (chipParam != null && params.has(chipParam))
  if (!states) return null
  const sort = params.get('sort')
  return {
    sort: sort != null && sort !== '' ? sort : null,
    dir: params.get('dir') === 'desc' ? 'desc' : 'asc',
    q: params.get('q') ?? '',
    chip: chipParam != null ? (params.get(chipParam) || null) : null,
  }
}

/** The query string for [table] showing [view]: `table`, then only what differs from the default. */
export function programmerSearch(table: ProgrammerTable, view: TableView): string {
  const params = new URLSearchParams()
  params.set('table', table)
  if (table === 'values') return `?${params.toString()}`
  if (view.sort != null) {
    params.set('sort', view.sort)
    if (view.dir === 'desc') params.set('dir', 'desc')
  }
  if (view.q !== '') params.set('q', view.q)
  const chipParam = CHIP_PARAM[table]
  if (chipParam != null && view.chip != null) params.set(chipParam, view.chip)
  return `?${params.toString()}`
}

/** A header press: ascending, then descending, then back to the desk's order. */
export function nextSort<V extends { sort: string | null; dir: SortDir }>(view: V, key: string): V {
  if (view.sort !== key) return { ...view, sort: key, dir: 'asc' }
  if (view.dir === 'asc') return { ...view, dir: 'desc' }
  return { ...view, sort: null, dir: 'asc' }
}

function readSession(key: string): unknown {
  try {
    const raw = window.sessionStorage.getItem(key)
    return raw == null ? null : JSON.parse(raw)
  } catch {
    return null
  }
}

function writeSession(key: string, value: unknown): void {
  try {
    window.sessionStorage.setItem(key, JSON.stringify(value))
  } catch {
    // Storage unavailable — the view still works, it just is not remembered.
  }
}

/** The view this window last left [table] on, or the default. */
export function rememberedView(table: ProgrammerTable): TableView {
  const stored = table === 'values' ? null : readSession(`programmer.view.${table}`)
  if (stored == null || typeof stored !== 'object') return DEFAULT_TABLE_VIEW
  const v = stored as Partial<TableView>
  return {
    sort: typeof v.sort === 'string' && v.sort !== '' ? v.sort : null,
    dir: v.dir === 'desc' ? 'desc' : 'asc',
    q: typeof v.q === 'string' ? v.q : '',
    chip: typeof v.chip === 'string' && v.chip !== '' && CHIP_PARAM[table] != null ? v.chip : null,
  }
}

export function rememberView(table: ProgrammerTable, view: TableView): void {
  writeSession(`programmer.view.${table}`, view)
}

export function rememberedScroll(table: ProgrammerTable): number {
  const stored = readSession(`programmer.scroll.${table}`)
  return typeof stored === 'number' && Number.isFinite(stored) && stored > 0 ? stored : 0
}

export function rememberScroll(table: ProgrammerTable, top: number): void {
  writeSession(`programmer.scroll.${table}`, Math.max(0, Math.round(top)))
}

/** The address of [table] on [projectId] with this window's remembered view for it. */
export function programmerTablePath(projectId: number, table: ProgrammerTable, view: TableView = rememberedView(table)): string {
  return `/projects/${projectId}/programmer${programmerSearch(table, view)}`
}

// ── Sorting and filtering ───────────────────────────────────────────────────────────────────

export type SortValue = string | number | null

/**
 * [rows] sorted by [valueOf] in [dir], stable, nulls last whichever way; the rows as given when
 * [sort] is null. Strings compare without case, numbers as numbers.
 */
export function sortRows<T>(rows: readonly T[], sort: string | null, dir: SortDir, valueOf: (row: T, key: string) => SortValue): T[] {
  if (sort == null) return [...rows]
  const sign = dir === 'desc' ? -1 : 1
  return rows
    .map((row, index) => ({ row, index, value: valueOf(row, sort) }))
    .sort((a, b) => {
      if (a.value == null && b.value == null) return a.index - b.index
      if (a.value == null) return 1
      if (b.value == null) return -1
      const cmp =
        typeof a.value === 'number' && typeof b.value === 'number'
          ? a.value - b.value
          : String(a.value).localeCompare(String(b.value), undefined, { sensitivity: 'base', numeric: true })
      return cmp === 0 ? a.index - b.index : cmp * sign
    })
    .map((entry) => entry.row)
}

/** Whether any of [fields] holds the filter's text, without case. */
export function matchesFilter(q: string, fields: readonly (string | null | undefined)[]): boolean {
  const needle = q.trim().toLowerCase()
  if (needle === '') return true
  return fields.some((field) => field != null && field.toLowerCase().includes(needle))
}

// ── Applied FX ──────────────────────────────────────────────────────────────────────────────

/** Where a running effect lives — the FX table's `?home=` chips. */
export type FxHome = 'yours' | 'layer' | 'cue' | 'base'
export const FX_HOMES: readonly FxHome[] = ['yours', 'layer', 'cue', 'base']
export const FX_HOME_LABELS: Readonly<Record<FxHome, string>> = {
  yours: 'Yours',
  layer: 'Layers',
  cue: 'Cue',
  base: 'Base',
}

/** `fxRows`' `homeOf`, as a partition: a layer's, the cue's, the programmer band's, or the show's. */
export function fxHomeOf(effect: Pick<ActiveFx, 'programmerLayerId' | 'cueId' | 'programmerOwned'>): FxHome {
  if (effect.programmerLayerId != null) return 'layer'
  if (effect.cueId != null) return 'cue'
  if (effect.programmerOwned) return 'yours'
  return 'base'
}

export function parseFxHome(raw: string | null): FxHome | null {
  return raw === 'yours' || raw === 'layer' || raw === 'cue' || raw === 'base' ? raw : null
}

/**
 * What an effect is doing, as the desk reports it — the State column and its sort. Bypass is not
 * one of them: it rides beside any state (`bypassed`), so a paused or held FX still says so.
 */
export type FxState = 'running' | 'paused' | 'held' | 'spent' | 'leaving'

export function fxStateOf(effect: Pick<ActiveFx, 'isRunning' | 'spent' | 'leaving'>, heldByBlind: boolean): FxState {
  if (effect.spent === true) return 'spent'
  if (effect.leaving === true) return 'leaving'
  if (heldByBlind) return 'held'
  return effect.isRunning ? 'running' : 'paused'
}

export const FX_STATE_LABELS: Readonly<Record<FxState, string>> = {
  running: 'Running',
  paused: 'Paused',
  held: 'Held · Blind',
  spent: 'Spent',
  leaving: 'Leaving',
}

// ── Stack ───────────────────────────────────────────────────────────────────────────────────

/** One layer of the programmer's stack, with its place in it — the Stack table's position badge. */
export interface AppliedLayer {
  layer: ProgrammerLayer
  /** 1-based, `sortOrder` ascending — the number the badge draws. */
  position: number
}

/** The Stack table's kind chips. */
export type StackKind = 'looks' | 'palettes'
export const STACK_KINDS: readonly StackKind[] = ['looks', 'palettes']

export function parseStackKind(raw: string | null): StackKind | null {
  return raw === 'looks' || raw === 'palettes' ? raw : null
}

/**
 * Every layer **top wins** — the order the Stack table draws them in — each with the position it
 * numbers it by.
 */
export function stackLayers(layers: readonly ProgrammerLayer[]): AppliedLayer[] {
  return layers.map((layer, index) => ({ layer, position: index + 1 })).reverse()
}

/**
 * The one layer a drag moved, read off the table's row ids in their new order ([ids], top first,
 * other rows among them ignored), and the index in the desk's bottom-first array it goes to — what
 * `programmerMoveLayer` takes. Null when the order is the stack's as it stands, or not one move.
 */
export function layerMoveOf(
  layers: readonly ProgrammerLayer[],
  ids: readonly string[],
  idOf: (layer: ProgrammerLayer) => string,
): { layerId: number; toIndex: number } | null {
  const byId = new Map(layers.map((layer) => [idOf(layer), layer]))
  const before = [...layers].reverse().map(idOf)
  const after = ids.filter((id) => byId.has(id))
  if (after.length !== before.length) return null
  const without = (list: readonly string[], id: string) => list.filter((other) => other !== id).join('\u0000')
  for (const id of before) {
    const to = after.indexOf(id)
    if (to === before.indexOf(id) || without(before, id) !== without(after, id)) continue
    return { layerId: byId.get(id)!.layerId, toIndex: before.length - 1 - to }
  }
  return null
}

/**
 * What the effects a layer spawned are doing: `spent` once every one of them has run its count (the
 * desk keeps a spent N-shot on its layer, painting nothing), `running` while any still runs, null for
 * a layer that spawned none.
 */
export function layerFxState(
  layerId: number,
  effects: readonly Pick<ActiveFx, 'programmerLayerId' | 'spent'>[],
): 'running' | 'spent' | null {
  const own = effects.filter((effect) => effect.programmerLayerId === layerId)
  if (own.length === 0) return null
  return own.every((effect) => effect.spent === true) ? 'spent' : 'running'
}
