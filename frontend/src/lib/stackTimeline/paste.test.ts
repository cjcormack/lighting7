import { describe, expect, it } from 'vitest'
import type { TimelineFx, TimelineLayer } from '@/api/stackTimelineApi'
import type { TimelineCell, TimelineColumn } from './model'
import type { TimelineCells } from './cells'
import { clipHolds, timelineCopy, timelinePasteOps, type TimelinePasteGrid } from './paste'
import { rigColumns } from './rig'
import { parseTimelineClip } from './clipboard'

/**
 * Copy, cut and paste for every kind of Timeline cell (lighting7 timeline-rig plan §3.5): each row of
 * the paste table as the ops it sends, a block across a marker, a cut as one batch that turns its
 * source off, and the clipboard reading the new kinds back.
 */

function layer(id: number, kind: 'LOOK' | 'PALETTE', sourceId: number, extra: Partial<TimelineLayer> = {}): TimelineLayer {
  return {
    id,
    source: { kind, id: sourceId, uuid: `u${sourceId}`, name: `R${sourceId}`, families: [] },
    targets: [],
    heads: [],
    sortOrder: 0,
    enabled: true,
    amount: 1,
    blendMode: 'OVERRIDE',
    attributeMask: null,
    stomp: false,
    timed: false,
    speedMasterUuid: null,
    rateSpeedMasterUuid: null,
    ...extra,
  }
}

function fx(uuid: string, targetKey: string): TimelineFx {
  return { id: 1, uuid, runUuid: null, fxType: 'Wave', attribute: 'dimmer', targetType: 'fixture', targetKey, family: 'INTENSITY', heads: [], settings: {} }
}

const spot1 = { type: 'fixture' as const, key: 'spot-1' }
const spot2 = { type: 'fixture' as const, key: 'spot-2' }
const WARM: TimelineColumn = { id: 'look:1:*', kind: 'look', name: 'Warm', sub: 'Look', families: [], heads: [], sourceId: 1, target: null }
const COOL: TimelineColumn = { id: 'look:2:*', kind: 'look', name: 'Cool', sub: 'Look', families: [], heads: [], sourceId: 2, target: null }
const GLOW: TimelineColumn = { id: 'palette:3:fixture:spot-1', kind: 'palette', name: 'Glow', sub: 'Spot 1', families: [], heads: [], sourceId: 3, target: spot1 }
const AMBER: TimelineColumn = { id: 'palette:4:fixture:spot-1', kind: 'palette', name: 'Amber', sub: 'Spot 1', families: [], heads: [], sourceId: 4, target: spot1 }
const effect = (key: string): TimelineColumn => ({
  id: `fx:Wave:dimmer:fixture:${key}`,
  kind: 'fx',
  name: 'Wave',
  sub: key,
  families: [],
  heads: [],
  sourceId: null,
  target: null,
  effect: { fxType: 'Wave', attribute: 'dimmer', targetType: 'fixture', targetKey: key },
})
const WAVE1 = effect('spot-1')
const WAVE2 = effect('spot-2')
const TABS: TimelineColumn = { id: 'scenery:t', kind: 'scenery', name: 'Tabs', sub: 'drape', families: [], heads: [], sourceId: null, target: null, elementUuid: 't' }
const LEGS: TimelineColumn = { id: 'scenery:l', kind: 'scenery', name: 'Legs', sub: 'drape', families: [], heads: [], sourceId: null, target: null, elementUuid: 'l' }
const RIG = rigColumns(undefined, [
  { id: 'a', targetType: 'fixture', targetKey: 'spot-1', name: 'Spot 1', showHeads: false, hidden: false },
  { id: 'b', targetType: 'fixture', targetKey: 'spot-2', name: 'Spot 2', showHeads: false, hidden: false },
])
const SHOWN = [WARM, COOL, GLOW, AMBER, WAVE1, WAVE2, TABS, LEGS, ...RIG]
// Q1..Q4 at entries 101..104; a marker between Q2 and Q3 is no cue row, so the order skips it.
const ORDER = [101, 102, 103, 104].map((entryId, i) => ({ entryId, cueId: i + 1 }))

const filled = (cell: TimelineCell['filled']): TimelineCell => ({ filled: cell, tracked: null })
const CELLS: TimelineCells = new Map([
  [
    101,
    new Map<string, TimelineCell>([
      [WARM.id, filled({ kind: 'layer', layer: layer(11, 'LOOK', 1, { amount: 0.5 }), rank: 1, glyphs: [] })],
      [GLOW.id, filled({ kind: 'layer', layer: layer(13, 'PALETTE', 3, { targets: [spot1] }), rank: 2, glyphs: [] })],
      [AMBER.id, filled({ kind: 'layer', layer: layer(14, 'PALETTE', 4, { targets: [spot1], reference: true }), rank: 3, glyphs: [] })],
      [WAVE1.id, filled({ kind: 'fx', effect: fx('f1', 'spot-1') })],
      [TABS.id, filled({ kind: 'scenery', state: { open: 0.5 }, transitionMs: null })],
    ]),
  ],
  [102, new Map<string, TimelineCell>([[COOL.id, filled({ kind: 'layer', layer: layer(22, 'LOOK', 2), rank: 1, glyphs: [] })]])],
])
const GRID: TimelinePasteGrid = { projectId: 1, stackId: 10, order: ORDER, shown: SHOWN, cells: CELLS }

const one = (columnId: string, entryId = 101) => timelineCopy(GRID, [{ entryId, columnId }], null)
const into = (clip: ReturnType<typeof one>, ...cells: [number, string][]) =>
  timelinePasteOps(clip, GRID, cells.map(([entryId, columnId]) => ({ entryId, columnId })))

describe('the paste table', () => {
  it('a Look cell into its own column turns it on with the copied layer’s settings', () => {
    expect(into(one(WARM.id), [103, WARM.id]).ops).toEqual([{ op: 'layerOn', cueId: 3, source: { kind: 'LOOK', id: 1 }, target: null, settingsFrom: 11 }])
  })

  it('a Look cell into another Look’s column pastes its settings, turning that one on first where it is off', () => {
    expect(into(one(WARM.id), [102, COOL.id], [103, COOL.id]).ops).toEqual([
      { op: 'layerSettings', cueId: 2, cell: { source: { kind: 'LOOK', id: 2 }, target: null }, settingsFrom: 11 },
      { op: 'layerOn', cueId: 3, source: { kind: 'LOOK', id: 2 }, target: null },
      { op: 'layerSettings', cueId: 3, cell: { source: { kind: 'LOOK', id: 2 }, target: null }, settingsFrom: 11 },
    ])
  })

  it('a palette cell pastes on its target; a value palette’s rows lend and take no settings', () => {
    expect(into(one(GLOW.id), [102, GLOW.id], [102, AMBER.id], [101, AMBER.id]).ops).toEqual([
      { op: 'layerOn', cueId: 2, source: { kind: 'PALETTE', id: 3 }, target: spot1, settingsFrom: 13 },
      { op: 'layerOn', cueId: 2, source: { kind: 'PALETTE', id: 4 }, target: spot1 },
    ])
    expect(into(one(AMBER.id), [102, AMBER.id], [102, GLOW.id]).ops).toEqual([
      { op: 'layerOn', cueId: 2, source: { kind: 'PALETTE', id: 4 }, target: spot1, settingsFrom: null },
    ])
  })

  it('an FX cell joins the run in the cue below, takes a fresh one further away, and a fresh key onto another target', () => {
    expect(into(one(WAVE1.id), [102, WAVE1.id], [104, WAVE1.id], [103, WAVE2.id]).ops).toEqual([
      { op: 'fxOn', cueId: 2, fromFxUuid: 'f1' },
      { op: 'fxOn', cueId: 3, fromFxUuid: 'f1', target: { type: 'fixture', key: 'spot-2' } },
      { op: 'fxOn', cueId: 4, fromFxUuid: 'f1', newRun: true },
    ])
  })

  it('a copy from another stack never joins a run', () => {
    const clip = { ...one(WAVE1.id)!, stackId: 11 }
    expect(into(clip, [102, WAVE1.id]).ops).toEqual([{ op: 'fxOn', cueId: 2, fromFxUuid: 'f1', newRun: true }])
  })

  it('a scenery cell pastes by reference onto its element or another; the desk checks the kind', () => {
    expect(into(one(TABS.id), [103, TABS.id], [103, LEGS.id]).ops).toEqual([
      { op: 'scenerySet', cueId: 3, elementUuid: 't', from: { cueId: 1, elementUuid: 't' } },
      { op: 'scenerySet', cueId: 3, elementUuid: 'l', from: { cueId: 1, elementUuid: 't' } },
    ])
  })

  it('a cell onto a cue that already fills its own column pastes its settings over that cell', () => {
    const cells: TimelineCells = new Map(CELLS)
    cells.set(103, new Map<string, TimelineCell>([
      [WARM.id, filled({ kind: 'layer', layer: layer(31, 'LOOK', 1), rank: 1, glyphs: [] })],
      [GLOW.id, filled({ kind: 'layer', layer: layer(33, 'PALETTE', 3, { targets: [spot1] }), rank: 2, glyphs: [] })],
      [AMBER.id, filled({ kind: 'layer', layer: layer(34, 'PALETTE', 4, { targets: [spot1], reference: true }), rank: 3, glyphs: [] })],
      [WAVE1.id, filled({ kind: 'fx', effect: fx('f3', 'spot-1') })],
    ]))
    const grid = { ...GRID, cells }
    const at = (columnId: string) => timelinePasteOps(timelineCopy(grid, [{ entryId: 101, columnId }], null), grid, [{ entryId: 103, columnId }]).ops
    expect(at(WARM.id)).toEqual([{ op: 'layerSettings', cueId: 3, cell: { source: { kind: 'LOOK', id: 1 }, target: null }, settingsFrom: 11 }])
    expect(at(GLOW.id)).toEqual([{ op: 'layerSettings', cueId: 3, cell: { source: { kind: 'PALETTE', id: 3 }, target: spot1 }, settingsFrom: 13 }])
    expect(at(AMBER.id)).toEqual([])
    expect(at(WAVE1.id)).toEqual([{ op: 'fxOn', cueId: 3, fromFxUuid: 'f1', newRun: true }])
    const block = timelineCopy(grid, [{ entryId: 101, columnId: WARM.id }, { entryId: 102, columnId: COOL.id }], null)
    expect(timelinePasteOps(block, grid, [{ entryId: 103, columnId: WARM.id }]).ops).toEqual([
      { op: 'layerSettings', cueId: 3, cell: { source: { kind: 'LOOK', id: 1 }, target: null }, settingsFrom: 11 },
      { op: 'layerOn', cueId: 4, source: { kind: 'LOOK', id: 2 }, target: null, settingsFrom: 22 },
    ])
  })

  it('a cell pastes nothing into a column of another kind, and an empty cell is not copied', () => {
    expect(into(one(WARM.id), [103, WAVE1.id], [103, TABS.id], [103, GLOW.id]).ops).toEqual([])
    expect(one(WARM.id, 103)).toBeNull()
  })
})

describe('a block', () => {
  it('pastes each column’s cells the same number of cue rows down, past a marker, falling off the grid', () => {
    const clip = timelineCopy(GRID, [
      { entryId: 101, columnId: WARM.id },
      { entryId: 102, columnId: COOL.id },
      { entryId: 101, columnId: 'rig:a' },
    ], 'COLOUR')
    expect(clip?.cells.map((c) => [c.cueId, c.row, c.col, c.columnId])).toEqual([
      [1, 0, 0, WARM.id],
      [1, 0, 0, 'rig:a'],
      [2, 1, 0, COOL.id],
    ])
    // At Q3 the block's second row is Q4 — the marker between Q2 and Q3 is no row — and from Q4 it falls off.
    expect(into(clip, [103, 'rig:b']).ops).toEqual([
      { op: 'layerOn', cueId: 3, source: { kind: 'LOOK', id: 1 }, target: null, settingsFrom: 11 },
      { op: 'stateCopy', from: { cueId: 1, target: spot1 }, to: { cueId: 3, target: spot2 }, families: ['COLOUR'] },
      { op: 'layerOn', cueId: 4, source: { kind: 'LOOK', id: 2 }, target: null, settingsFrom: 22 },
    ])
    expect(into(clip, [104, WARM.id]).ops).toEqual([
      { op: 'layerOn', cueId: 4, source: { kind: 'LOOK', id: 1 }, target: null, settingsFrom: 11 },
      { op: 'stateCopy', from: { cueId: 1, target: spot1 }, to: { cueId: 4, target: spot1 }, families: ['COLOUR'] },
    ])
  })
})

describe('a cut', () => {
  it('is a move: one batch that pastes and then turns each source cell off', () => {
    const clip = timelineCopy(GRID, [{ entryId: 101, columnId: WAVE1.id }, { entryId: 101, columnId: 'rig:a' }], null, true)
    expect(clip?.cut).toBe(true)
    expect(into(clip, [103, WAVE1.id]).ops).toEqual([
      { op: 'fxOn', cueId: 3, fromFxUuid: 'f1', newRun: true },
      { op: 'stateCopy', from: { cueId: 1, target: spot1 }, to: { cueId: 3, target: spot1 } },
      { op: 'fxOff', cueId: 1, fxUuid: 'f1' },
      { op: 'stateClear', cueId: 1, target: spot1 },
    ])
  })

  it('turns off only the cells it pasted: a row or a rig column that falls off the grid is left', () => {
    const rows = timelineCopy(GRID, [{ entryId: 101, columnId: WARM.id }, { entryId: 102, columnId: COOL.id }], null, true)
    expect(into(rows, [104, WARM.id]).ops).toEqual([
      { op: 'layerOn', cueId: 4, source: { kind: 'LOOK', id: 1 }, target: null, settingsFrom: 11 },
      { op: 'layerOff', cueId: 1, source: { kind: 'LOOK', id: 1 }, target: null },
    ])
    const rig = timelineCopy(GRID, [{ entryId: 101, columnId: 'rig:a' }, { entryId: 101, columnId: 'rig:b' }], null, true)
    expect(into(rig, [103, 'rig:b']).ops).toEqual([
      { op: 'stateCopy', from: { cueId: 1, target: spot1 }, to: { cueId: 3, target: spot2 } },
      { op: 'stateClear', cueId: 1, target: spot1 },
    ])
  })

  it('leaves on an FX source it pastes onto', () => {
    const clip = timelineCopy(GRID, [{ entryId: 101, columnId: WAVE1.id }], null, true)
    expect(into(clip, [101, WAVE1.id], [102, WAVE1.id]).ops).toEqual([
      { op: 'fxOn', cueId: 1, fromFxUuid: 'f1', newRun: true },
      { op: 'fxOn', cueId: 2, fromFxUuid: 'f1' },
    ])
    expect(into(clip, [102, WAVE1.id]).ops).toEqual([
      { op: 'fxOn', cueId: 2, fromFxUuid: 'f1' },
      { op: 'fxOff', cueId: 1, fxUuid: 'f1' },
    ])
  })

  it('leaves on a source it pastes onto, and pastes within its own stack only', () => {
    const clip = timelineCopy(GRID, [{ entryId: 101, columnId: TABS.id }], null, true)
    expect(into(clip, [101, TABS.id], [102, TABS.id]).ops).toEqual([
      { op: 'scenerySet', cueId: 1, elementUuid: 't', from: { cueId: 1, elementUuid: 't' } },
      { op: 'scenerySet', cueId: 2, elementUuid: 't', from: { cueId: 1, elementUuid: 't' } },
    ])
    const elsewhere = into({ ...clip!, stackId: 11 }, [102, TABS.id])
    expect(elsewhere.ops).toEqual([])
    expect(elsewhere.refusal).toMatch(/own stack/)
  })

  it('marks its cells, which the clipboard reads back', () => {
    const clip = timelineCopy(GRID, [{ entryId: 101, columnId: GLOW.id }, { entryId: 102, columnId: 'rig:b' }], null, true)
    expect(parseTimelineClip(JSON.stringify(clip))).toEqual(clip)
    expect(clipHolds(clip, GRID, 1, GLOW.id)).toBe(true)
    expect(clipHolds(clip, GRID, 2, 'rig:b', spot2)).toBe(true)
    expect(clipHolds(clip, GRID, 2, GLOW.id)).toBe(false)
    expect(clipHolds(clip, { projectId: 1, stackId: 11 }, 1, GLOW.id)).toBe(false)
    expect(parseTimelineClip(JSON.stringify({ ...clip, cut: 'yes' }))).toBeNull()
  })
})
