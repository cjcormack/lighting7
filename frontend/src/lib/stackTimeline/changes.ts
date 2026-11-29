import { cellAt, type TimelineCells } from './cells'
import type { TimelineCell, TimelineColumn } from './model'
import { rigFace, type TimelineRigCells } from './rig'
import { joins, sameSettings } from './runs'

/**
 * *Changes only* (lighting7 timeline-rig plan D22): the cells that equal the cell of the cue entry
 * above in their column, as `entryId|columnId` — what the grid dims, so each row reads as what its GO
 * changes. [order] is the cue entries in list order, markers passed over as a GO passes them; the
 * first cue is compared with nothing.
 *
 * - A Look or palette cell: both empty, or both filled with the same rank and settings.
 * - An FX cell: both empty, or one run with the same settings.
 * - A scenery cell: one with no change of its own, the tracked state carried on.
 * - A rig cell: the same state under [family], by the desk's signature, or nothing in both.
 */
export function unchangedCells(
  order: readonly number[],
  columns: readonly TimelineColumn[],
  cells: TimelineCells,
  rigCells: TimelineRigCells,
  family: string | null,
): Set<string> {
  const out = new Set<string>()
  for (const column of columns) {
    order.forEach((entryId, i) => {
      const above = i > 0 ? order[i - 1] : null
      if (sameAsAbove(column, entryId, above, cells, rigCells, family)) out.add(`${entryId}|${column.id}`)
    })
  }
  return out
}

function sameAsAbove(
  column: TimelineColumn,
  entryId: number,
  aboveId: number | null,
  cells: TimelineCells,
  rigCells: TimelineRigCells,
  family: string | null,
): boolean {
  if (column.kind === 'rig') {
    const here = rigFace(rigCells.get(entryId)?.get(column.id), family)?.signature ?? null
    const above = aboveId == null ? null : (rigFace(rigCells.get(aboveId)?.get(column.id), family)?.signature ?? null)
    return here === above
  }
  const here = cellAt(cells, entryId, column.id)
  if (column.kind === 'scenery') return here.filled == null
  const above: TimelineCell = aboveId == null ? { filled: null, tracked: null } : cellAt(cells, aboveId, column.id)
  const a = above.filled
  const b = here.filled
  if (a == null || b == null) return a == null && b == null
  if (a.kind === 'fx' && b.kind === 'fx') return joins(column, above, here) && sameSettings(a.effect.settings, b.effect.settings)
  if (a.kind === 'layer' && b.kind === 'layer') return a.rank === b.rank && sameSettings(layerSettings(a.layer), layerSettings(b.layer))
  return false
}

function layerSettings(layer: Extract<TimelineCell['filled'], { kind: 'layer' }>['layer']) {
  return {
    enabled: layer.enabled,
    amount: layer.amount,
    blendMode: layer.blendMode,
    attributeMask: layer.attributeMask,
    stomp: layer.stomp,
    delayMs: layer.delayMs ?? null,
    intervalMs: layer.intervalMs ?? null,
    randomWindowMs: layer.randomWindowMs ?? null,
    speedMasterUuid: layer.speedMasterUuid,
    rateSpeedMasterUuid: layer.rateSpeedMasterUuid,
  }
}
