import { describe, expect, it } from 'vitest'
import type { StackTimeline, TimelineEntry, TimelineFx, TimelineLayer, TimelineRigCell } from '@/api/stackTimelineApi'
import {
  cells,
  columns,
  dragOps,
  dragPlan,
  extraIsDerived,
  pickerCell,
  placeColumn,
  placeRigColumn,
  unchangedCells,
  withExtraColumns,
  type TimelineNames,
  type TimelineRigCells,
} from '.'
import { parseTimelineFilters, type StoredExtraColumn } from './columnOrder'

/**
 * A run's top dragged, the cell *On* opens a picker on, a column placed by drag, the cells *Changes
 * only* dims, and the filters' hide, density and *Changes only* fields.
 */

const NAMES: TimelineNames = { target: (t) => t.key, element: () => ({ name: 'Tabs', kind: 'drape' }) }

function layer(id: number, over: Partial<TimelineLayer> = {}): TimelineLayer {
  return {
    id,
    source: { kind: 'PALETTE', id: 7, uuid: 'p7', name: 'Lavender', families: ['COLOUR'] },
    targets: [{ type: 'fixture', key: 'hex-1' }],
    heads: ['hex-1'],
    sortOrder: 0,
    enabled: true,
    amount: 1,
    blendMode: 'OVERRIDE',
    attributeMask: null,
    stomp: false,
    timed: false,
    speedMasterUuid: null,
    rateSpeedMasterUuid: null,
    ...over,
  }
}

function fx(uuid: string, runUuid: string | null, settings: Record<string, unknown> = { cycle: 1 }): TimelineFx {
  return { id: 1, uuid, runUuid, fxType: 'Pulse', attribute: 'dimmer', targetType: 'fixture', targetKey: 'hex-1', family: 'INTENSITY', heads: ['hex-1'], settings }
}

function entry(entryId: number, over: Partial<TimelineEntry> = {}): TimelineEntry {
  return { entryId, kind: 'CUE', cueId: entryId - 100, layers: [], fx: [], scenery: [], trackedScenery: [], ...over }
}

const TIMELINE: StackTimeline = {
  stackId: 1,
  entries: [
    entry(101),
    entry(102, { layers: [layer(12)], fx: [fx('u2', 'r')] }),
    entry(103, { layers: [layer(13)], fx: [fx('u3', 'r')], scenery: [{ elementUuid: 'tabs', state: { open: 0 }, transitionMs: null }] }),
    entry(104, { layers: [layer(14, { amount: 0.5 })], fx: [fx('u4', 'r', { cycle: 2 })] }),
    entry(105, { trackedScenery: [{ elementUuid: 'tabs', state: { open: 0 }, fromCueId: 3 }] }),
  ],
}
const ORDER = TIMELINE.entries.map((e) => ({ entryId: e.entryId, cueId: e.cueId! }))
const COLUMNS = columns(TIMELINE, NAMES)
const BY_ID = new Map(COLUMNS.map((c) => [c.id, c]))
const GRID = cells(TIMELINE, COLUMNS)
const PALETTE = 'palette:7:fixture:hex-1'
const FX = 'fx:Pulse:dimmer:fixture:hex-1'
const SCENERY = 'scenery:tabs'

describe('a run’s top dragged (D18)', () => {
  it('up fills the empty cells it crosses with the dragged cell’s settings', () => {
    expect([...dragPlan(ORDER, GRID, BY_ID.get(PALETTE)!, 102, 101, 'top')]).toEqual([[101, 'fill']])
    expect(dragOps(ORDER, GRID, BY_ID.get(PALETTE)!, 102, 101, 'top')).toEqual([
      { op: 'layerOn', cueId: 1, source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' }, settingsFrom: 12 },
    ])
  })

  it('down, inward, empties the cells from the top to the one under the pointer, which is kept', () => {
    expect([...dragPlan(ORDER, GRID, BY_ID.get(PALETTE)!, 102, 104, 'top')].sort()).toEqual([
      [102, 'empty'],
      [103, 'empty'],
    ])
  })

  it('leaves the foot’s drag as it was: down fills, up empties to the pointer', () => {
    expect([...dragPlan(ORDER, GRID, BY_ID.get(PALETTE)!, 104, 105)]).toEqual([[105, 'fill']])
    expect([...dragPlan(ORDER, GRID, BY_ID.get(PALETTE)!, 104, 102)].sort()).toEqual([
      [103, 'empty'],
      [104, 'empty'],
    ])
  })
})

describe('pickerCell (D19)', () => {
  it('names an empty cell of an FX or scenery column with nothing to copy', () => {
    const scenery = { ...TIMELINE, entries: TIMELINE.entries.map((e) => ({ ...e, scenery: [] })) }
    const cols = columns(scenery, NAMES)
    const byId = new Map(cols.map((c) => [c.id, c]))
    expect(pickerCell(ORDER, cells(scenery, cols), byId, [{ entryId: 101, columnId: SCENERY }])).toEqual({ entryId: 101, columnId: SCENERY })
  })

  it('names none where a neighbour lends the cell its effect or state, or the column is a palette', () => {
    expect(pickerCell(ORDER, GRID, BY_ID, [{ entryId: 101, columnId: FX }, { entryId: 101, columnId: SCENERY }, { entryId: 101, columnId: PALETTE }])).toBeNull()
  })

  it('names an added FX column’s cell, which nothing fills yet', () => {
    const extra: StoredExtraColumn = { kind: 'fx', sourceId: 0, name: 'Wave', fxType: 'Wave', target: { type: 'fixture', key: 'hex-1' }, families: ['INTENSITY'] }
    const cols = withExtraColumns(COLUMNS, [extra], NAMES)
    const wave = cols.find((c) => c.id === 'fx-extra:Wave:fixture:hex-1')!
    expect(wave).toMatchObject({ kind: 'fx', extra: true, effect: { fxType: 'Wave', attribute: null, targetType: 'fixture', targetKey: 'hex-1' } })
    expect(pickerCell(ORDER, GRID, new Map(cols.map((c) => [c.id, c])), [{ entryId: 102, columnId: wave.id }])).toEqual({ entryId: 102, columnId: wave.id })
  })

  it('lets an added FX column go once the stack fills that FX on its target, on any attribute', () => {
    const extra: StoredExtraColumn = { kind: 'fx', sourceId: 0, name: 'Pulse', fxType: 'Pulse', target: { type: 'fixture', key: 'hex-1' }, families: [] }
    expect(extraIsDerived(extra, COLUMNS)).toBe(true)
    expect(withExtraColumns(COLUMNS, [extra], NAMES).some((c) => c.extra)).toBe(false)
    expect(extraIsDerived({ ...extra, target: { type: 'fixture', key: 'hex-2' } }, COLUMNS)).toBe(false)
  })
})

describe('placing a column (D20)', () => {
  it('drops a column onto another of its kind, after it from the left and before it from the right', () => {
    const two = columns(
      { ...TIMELINE, entries: [entry(101, { layers: [layer(1), layer(2, { source: { kind: 'PALETTE', id: 8, uuid: 'p8', name: 'Amber', families: [] } })] })] },
      NAMES,
    )
    const ids = two.map((c) => c.id)
    expect(placeColumn(two, ids[0], ids[1])).toEqual([ids[1], ids[0]])
    expect(placeColumn(two, ids[1], ids[0])).toEqual([ids[1], ids[0]])
  })

  it('never across kinds', () => {
    expect(placeColumn(COLUMNS, PALETTE, SCENERY)).toEqual(COLUMNS.map((c) => c.id))
  })

  it('writes the whole stored rig list with the dragged column in its new place', () => {
    const stored = ['a', 'b', 'c'].map((id) => ({ id, targetType: 'fixture' as const, targetKey: id, name: id, showHeads: false, hidden: false }))
    expect(placeRigColumn(stored, 'a', 'c').map((c) => c.id)).toEqual(['b', 'c', 'a'])
    expect(placeRigColumn(stored, 'c', 'a').map((c) => c.id)).toEqual(['c', 'a', 'b'])
  })
})

describe('unchangedCells (D22)', () => {
  const rig: TimelineRigCells = new Map([
    [101, new Map([['rig:c1', rigCell('A')]])],
    [102, new Map([['rig:c1', rigCell('A')]])],
    [103, new Map([['rig:c1', rigCell('B')]])],
  ])
  const rigColumn = { id: 'rig:c1', kind: 'rig' as const, name: 'Hex 1', sub: 'Hex', families: [], heads: [], sourceId: null, target: null }
  const same = unchangedCells(
    ORDER.map((c) => c.entryId),
    [...COLUMNS, rigColumn],
    GRID,
    rig,
    null,
  )
  const at = (entryId: number, col: string) => same.has(`${entryId}|${col}`)

  it('a Look or palette cell equal in rank and settings to the one above, or empty under empty', () => {
    expect([101, 102, 103, 104, 105].map((e) => at(e, PALETTE))).toEqual([true, false, true, false, false])
  })

  it('an FX cell in the run above with its settings', () => {
    expect([101, 102, 103, 104, 105].map((e) => at(e, FX))).toEqual([true, false, true, false, false])
  })

  it('a scenery cell with no change of its own', () => {
    expect([101, 102, 103, 104, 105].map((e) => at(e, SCENERY))).toEqual([true, true, false, true, true])
  })

  it('a rig cell with the desk’s signature of the one above', () => {
    expect([101, 102, 103, 104, 105].map((e) => at(e, 'rig:c1'))).toEqual([false, true, false, false, true])
  })
})

describe('the filters’ hide, density and Changes only fields', () => {
  it('read defensively, a window’s older filters taking the defaults', () => {
    expect(parseTimelineFilters({ version: 2, kinds: ['look'] })).toMatchObject({ hiddenColumns: {}, density: 'compact', changesOnly: false })
    expect(parseTimelineFilters({ hiddenColumns: ['a', 1], density: 'wide', changesOnly: true })).toMatchObject({
      hiddenColumns: {},
      density: 'wide',
      changesOnly: true,
    })
    expect(parseTimelineFilters({ hiddenColumns: { 7: ['look:4:'], 8: ['a', 1] } }).hiddenColumns).toEqual({ 7: ['look:4:'] })
  })
})

function rigCell(signature: string): TimelineRigCell {
  return {
    columnId: 'c1',
    own: true,
    uniform: true,
    dark: false,
    signature,
    families: [{ family: 'INTENSITY', signature, uniform: true, own: true, source: { kind: 'OWN' }, level: 100, colours: [], attributes: ['dimmer'] }],
    fx: [],
    heads: [],
  }
}
