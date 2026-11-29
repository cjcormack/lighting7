import type { CueTarget } from '@/api/cuesApi'
import type { TimelineEditOp } from '@/api/stackTimelineApi'
import type { TimelineClip, TimelineClipCell, TimelineClipColumn } from './clipboard'
import { filledOf, sourceOf, type TimelineCellAddress, type TimelineCueRef } from './edits'
import type { TimelineCells } from './cells'
import type { TimelineColumn } from './model'

/**
 * Copy, cut and paste for every Timeline cell (lighting7 timeline-rig plan §3.5, D16, P4) as op
 * lists: pure, one list per gesture. A copy names cells, never values: each op names its source
 * cue and the desk resolves it when it lands. A cut is a move — its paste then turns each source
 * cell off in the same batch.
 */

/** The grid the gestures read: the cue rows, the shown columns and the stored cells. */
export interface TimelinePasteGrid {
  projectId: number
  stackId: number
  order: readonly TimelineCueRef[]
  shown: readonly TimelineColumn[]
  cells: TimelineCells
}

/** A paste's ops, or why there are none to send. */
export interface TimelinePaste {
  ops: TimelineEditOp[]
  /** Set where a paste cannot be made at all: the bar's Paste says it. */
  refusal: string | null
}

const NO_PASTE: TimelinePaste = { ops: [], refusal: null }

function familiesOf(family: string | null): { families?: string[] } {
  return family == null ? {} : { families: [family] }
}

/** [selected] in the stack's row order, then the shown columns' order. */
function ordered(grid: TimelinePasteGrid, selected: readonly TimelineCellAddress[]): TimelineCellAddress[] {
  const row = new Map(grid.order.map((c, i) => [c.entryId, i]))
  const col = new Map(grid.shown.map((c, i) => [c.id, i]))
  return selected
    .filter((a) => row.has(a.entryId) && col.has(a.columnId))
    .sort((a, b) => row.get(a.entryId)! - row.get(b.entryId)! || col.get(a.columnId)! - col.get(b.columnId)!)
}

/** What a copy keeps of [column]'s cell at [entryId]: a rig cell always, another kind's only where it is filled. */
function clipColumnOf(grid: TimelinePasteGrid, column: TimelineColumn, entryId: number): TimelineClipColumn | null {
  if (column.kind === 'rig') return column.rig ? { kind: 'rig', target: column.rig.target } : null
  const filled = filledOf(grid.cells, entryId, column)
  if (filled == null) return null
  if (filled.kind === 'layer') {
    if (column.sourceId == null) return null
    // A value palette's reference rows are no stored layer: they lend no settings (palette-references plan D13).
    const layerId = filled.layer.reference === true ? null : filled.layer.id
    return column.kind === 'look'
      ? { kind: 'look', sourceId: column.sourceId, layerId }
      : { kind: 'palette', sourceId: column.sourceId, target: column.target, layerId }
  }
  if (filled.kind === 'fx') {
    const e = filled.effect
    return { kind: 'fx', fxUuid: e.uuid, fxType: e.fxType, attribute: e.attribute, targetType: e.targetType, targetKey: e.targetKey }
  }
  return column.elementUuid ? { kind: 'scenery', elementUuid: column.elementUuid } : null
}

/**
 * ⌘C and ⌘X (D16): the selected cells by cue and what each was, with its offset in cue rows from the
 * block's top and, for a rig cell, in rig columns from its leftmost; the family segment as the mask.
 * An empty Look, palette, FX or scenery cell is not copied. Null where nothing is.
 */
export function timelineCopy(
  grid: TimelinePasteGrid,
  selected: readonly TimelineCellAddress[],
  family: string | null,
  cut = false,
): TimelineClip | null {
  const rigShown = grid.shown.filter((c) => c.kind === 'rig')
  const cells: TimelineClipCell[] = ordered(grid, selected).flatMap((a) => {
    const column = grid.shown.find((c) => c.id === a.columnId)!
    const clip = clipColumnOf(grid, column, a.entryId)
    if (clip == null) return []
    return [{
      cueId: grid.order.find((c) => c.entryId === a.entryId)!.cueId,
      row: grid.order.findIndex((c) => c.entryId === a.entryId),
      col: column.kind === 'rig' ? rigShown.findIndex((c) => c.id === a.columnId) : 0,
      columnId: column.id,
      column: clip,
    }]
  })
  if (cells.length === 0) return null
  const row0 = Math.min(...cells.map((c) => c.row))
  const rigCols = cells.filter((c) => c.column.kind === 'rig').map((c) => c.col)
  const col0 = rigCols.length > 0 ? Math.min(...rigCols) : 0
  for (const cell of cells) {
    cell.row -= row0
    if (cell.column.kind === 'rig') cell.col -= col0
  }
  return { projectId: grid.projectId, stackId: grid.stackId, family, ...(cut ? { cut: true } : {}), cells }
}

function sameTarget(a: CueTarget | null, b: CueTarget | null): boolean {
  return (a?.type ?? null) === (b?.type ?? null) && (a?.key ?? null) === (b?.key ?? null)
}

/** Whether [cueId] sits directly above or below [sourceCueId] in this stack: where a pasted FX joins its run. */
function neighbours(grid: TimelinePasteGrid, clip: TimelineClip, sourceCueId: number, cueId: number): boolean {
  if (clip.stackId !== grid.stackId) return false
  return grid.order.some((c, i) => {
    const next = grid.order[i + 1]
    return next != null && ((c.cueId === sourceCueId && next.cueId === cueId) || (c.cueId === cueId && next.cueId === sourceCueId))
  })
}

/** Whether [column] is a value palette's: its filled cells are reference rows, not layers. */
function isValuePalette(grid: TimelinePasteGrid, column: TimelineColumn): boolean {
  if (column.kind !== 'palette') return false
  return grid.order.some((c) => {
    const filled = filledOf(grid.cells, c.entryId, column)
    return filled?.kind === 'layer' && filled.layer.reference === true
  })
}

/**
 * The ops that paste [cell] into [cueId]'s cell of [into], or none where the kinds do not meet:
 * the page's paste table (§3.5). [into] null pastes into the cell's own column, for a block.
 */
function pasteOne(grid: TimelinePasteGrid, clip: TimelineClip, cell: TimelineClipCell, cueId: number, into: TimelineColumn | null): TimelineEditOp[] {
  const from = cell.column
  if (from.kind === 'rig') {
    const to = into == null ? from.target : into.kind === 'rig' ? (into.rig?.target ?? null) : null
    if (to == null) return []
    return [{ op: 'stateCopy', from: { cueId: cell.cueId, target: from.target }, to: { cueId, target: to }, ...familiesOf(clip.family) }]
  }
  if (from.kind === 'look' || from.kind === 'palette') {
    const kind = from.kind === 'look' ? 'LOOK' : 'PALETTE'
    const fromTarget = from.kind === 'palette' ? from.target : null
    if (into != null && into.kind !== from.kind) return []
    const toSource = into == null ? { kind, id: from.sourceId } as const : sourceOf(into)
    if (toSource == null) return []
    const toTarget = into == null ? fromTarget : into.kind === 'look' ? null : into.target
    const column = into ?? grid.shown.find((c) => c.id === cell.columnId) ?? null
    const entry = grid.order.find((c) => c.cueId === cueId)
    const filled = entry == null || column == null ? null : filledOf(grid.cells, entry.entryId, column)
    if (toSource.id === from.sourceId && filled == null) {
      return [{ op: 'layerOn', cueId, source: toSource, target: toTarget, settingsFrom: from.layerId }]
    }
    // Paste settings: onto a filled cell of its own column, or onto another record's layer, turned on
    // first where the cell is empty. A value palette's cell is rows with no settings to take, so an
    // empty one is only turned on.
    if (from.layerId == null) return []
    const settings: TimelineEditOp = { op: 'layerSettings', cueId, cell: { source: toSource, target: toTarget }, settingsFrom: from.layerId }
    if (toSource.id === from.sourceId) return [settings]
    if (into == null) return []
    const on: TimelineEditOp = { op: 'layerOn', cueId, source: toSource, target: toTarget }
    if (isValuePalette(grid, into)) return filled == null ? [on] : []
    return filled == null ? [on, settings] : [settings]
  }
  if (from.kind === 'fx') {
    if (into != null && (into.kind !== 'fx' || into.effect == null)) return []
    const effect = into?.effect
    if (effect != null && (effect.fxType !== from.fxType || (effect.attribute ?? null) !== (from.attribute ?? null))) return []
    const elsewhere = effect != null && (effect.targetType !== from.targetType || effect.targetKey !== from.targetKey)
    if (elsewhere) return [{ op: 'fxOn', cueId, fromFxUuid: from.fxUuid, target: { type: effect.targetType, key: effect.targetKey } }]
    return [{ op: 'fxOn', cueId, fromFxUuid: from.fxUuid, ...(neighbours(grid, clip, cell.cueId, cueId) ? {} : { newRun: true }) }]
  }
  if (into != null && (into.kind !== 'scenery' || into.elementUuid == null)) return []
  return [{ op: 'scenerySet', cueId, elementUuid: into?.elementUuid ?? from.elementUuid, from: { cueId: cell.cueId, elementUuid: from.elementUuid } }]
}

/** A cut cell turned off where it was copied from. */
function offOf(clip: TimelineClip, cell: TimelineClipCell): TimelineEditOp {
  const from = cell.column
  switch (from.kind) {
    case 'rig':
      return { op: 'stateClear', cueId: cell.cueId, target: from.target, ...familiesOf(clip.family) }
    case 'look':
      return { op: 'layerOff', cueId: cell.cueId, source: { kind: 'LOOK', id: from.sourceId }, target: null }
    case 'palette':
      return { op: 'layerOff', cueId: cell.cueId, source: { kind: 'PALETTE', id: from.sourceId }, target: from.target }
    case 'fx':
      return { op: 'fxOff', cueId: cell.cueId, fxUuid: from.fxUuid }
    case 'scenery':
      return { op: 'sceneryClear', cueId: cell.cueId, elementUuid: from.elementUuid }
  }
}

function layerPlace(cueId: number, source: { kind: 'LOOK' | 'PALETTE'; id: number }, target: CueTarget | null | undefined): string {
  return `${cueId}|${source.kind}:${source.id}:${source.kind === 'LOOK' || target == null ? '*' : `${target.type}:${target.key}`}`
}

type FxColumn = { fxType: string; attribute: string | null; targetType: string; targetKey: string }

function fxPlace(cueId: number, fx: FxColumn): string {
  return `${cueId}|fx:${fx.fxType}:${fx.attribute ?? '*'}:${fx.targetType}:${fx.targetKey}`
}

/**
 * The cell an op writes, `cue|column`, so one place is written once and a cut's source that is also a
 * destination is left on. An FX op names its row, not its column, so its place comes from [fx].
 */
function placeOf(op: TimelineEditOp, fx?: FxColumn): string | null {
  if ((op.op === 'fxOn' || op.op === 'fxOff') && fx != null) return fxPlace(op.cueId, fx)
  switch (op.op) {
    case 'stateCopy':
      return `${op.to.cueId}|rig:${op.to.target.type}:${op.to.target.key}`
    case 'stateClear':
      return `${op.cueId}|rig:${op.target.type}:${op.target.key}`
    case 'layerOn':
    case 'layerOff':
      return layerPlace(op.cueId, op.source, op.target)
    case 'layerSettings':
      return op.cell ? layerPlace(op.cueId, op.cell.source, op.cell.target) : null
    case 'scenerySet':
    case 'sceneryClear':
      return `${op.cueId}|scenery:${op.elementUuid}`
    default:
      return null
  }
}

/**
 * ⌘V into [selected] (D16, §3.5). One copied cell pastes into every selected cell it meets: the same
 * column of another cue, or another column of its kind. A block pastes once, from the first selected
 * cell's cue down, each cell the same number of cue rows below it as it was below the block's top —
 * markers skipped, since only cue rows count — into its own column, a rig cell the same number of rig
 * columns right of the first selected rig cell. What falls off the grid is left. A cut adds each
 * source cell's off after the paste, in the same batch; it pastes only within its own stack, since
 * turning its source off writes a cue there, and turns off only the cells it pasted somewhere. Another
 * project's clipboard pastes nothing.
 */
export function timelinePasteOps(clip: TimelineClip | null, grid: TimelinePasteGrid, selected: readonly TimelineCellAddress[]): TimelinePaste {
  if (clip == null || clip.projectId !== grid.projectId || clip.cells.length === 0) return NO_PASTE
  const into = ordered(grid, selected)
  if (into.length === 0) return NO_PASTE
  if (clip.cut && clip.stackId !== grid.stackId) return { ops: [], refusal: 'A cut pastes within its own stack: copy it instead' }
  const columnOf = (id: string) => grid.shown.find((c) => c.id === id)!
  const cueOf = (entryId: number) => grid.order.find((c) => c.entryId === entryId)!
  const seen = new Set<string>()
  const ops: TimelineEditOp[] = []
  const pasted = new Set<TimelineClipCell>()
  const push = (list: TimelineEditOp[], cell: TimelineClipCell, column: TimelineColumn | null) => {
    if (list.length === 0) return
    const fx = cell.column.kind === 'fx' ? (column?.effect ?? cell.column) : undefined
    const place = placeOf(list[list.length - 1], fx)
    if (place != null && seen.has(place)) return
    if (place != null) seen.add(place)
    ops.push(...list)
    pasted.add(cell)
  }
  if (clip.cells.length === 1) {
    for (const address of into) {
      const column = columnOf(address.columnId)
      push(pasteOne(grid, clip, clip.cells[0], cueOf(address.entryId).cueId, column), clip.cells[0], column)
    }
  } else {
    const rigShown = grid.shown.filter((c) => c.kind === 'rig')
    const row0 = grid.order.findIndex((c) => c.entryId === into[0].entryId)
    const firstRig = into.find((a) => columnOf(a.columnId).kind === 'rig')
    const col0 = firstRig == null ? 0 : rigShown.findIndex((c) => c.id === firstRig.columnId)
    for (const cell of clip.cells) {
      const cue = grid.order[row0 + cell.row]
      if (cue == null) continue
      if (cell.column.kind === 'rig') {
        const column = rigShown[col0 + cell.col]
        if (column != null) push(pasteOne(grid, clip, cell, cue.cueId, column), cell, column)
      } else {
        push(pasteOne(grid, clip, cell, cue.cueId, null), cell, null)
      }
    }
  }
  if (ops.length === 0 || !clip.cut) return { ops, refusal: null }
  for (const cell of clip.cells) {
    if (!pasted.has(cell)) continue
    const off = offOf(clip, cell)
    const place = placeOf(off, cell.column.kind === 'fx' ? cell.column : undefined)
    if (place == null || !seen.has(place)) ops.push(off)
  }
  return { ops, refusal: null }
}

/** Whether [clip] names this cell: drawn dashed, as a copied cell is. */
export function clipHolds(clip: TimelineClip | null, grid: Pick<TimelinePasteGrid, 'projectId' | 'stackId'>, cueId: number, columnId: string, rigTarget?: CueTarget | null): boolean {
  if (clip == null || clip.projectId !== grid.projectId || clip.stackId !== grid.stackId) return false
  return clip.cells.some(
    (c) => c.cueId === cueId && (c.column.kind === 'rig' ? rigTarget != null && sameTarget(c.column.target, rigTarget) : c.columnId === columnId),
  )
}
