import { describe, expect, it } from 'vitest'
import type { TimelineRig, TimelineRigCell, TimelineRigColumnRef } from '@/api/stackTimelineApi'
import {
  addRigColumns,
  filter,
  moveRigColumn,
  removeRigColumn,
  rigCells,
  rigColumns,
  rigFace,
  rigControls,
  rigLevelWords,
  rigSetsBeam,
  rigRuns,
  rigTargetsOf,
  setRigShowHeads,
  TIMELINE_KINDS,
} from '.'
import { parseTimelineFilters, TIMELINE_FILTERS_VERSION } from './columnOrder'

/**
 * The rig columns' derivation (lighting7 timeline-rig plan D4–D10): the desk's read in, columns in the
 * stored order, faces under the family segment and joins between equal neighbours out, and each header
 * change as the whole list a write sends.
 */
const REFS: TimelineRigColumnRef[] = [
  { id: 'a', targetType: 'fixture', targetKey: 'spot-1', name: 'Spot 1', showHeads: false, hidden: false },
  { id: 'b', targetType: 'group', targetKey: 'wash', name: 'Wash', showHeads: false, hidden: true },
]

function cell(columnId: string, signature: string, families: { family: 'INTENSITY' | 'COLOUR'; signature: string }[] = []): TimelineRigCell {
  return {
    columnId,
    own: true,
    uniform: true,
    dark: false,
    signature,
    families: families.map((f) => ({ ...f, uniform: true, own: true, source: { kind: 'OWN' as const }, colours: [], attributes: [] })),
    fx: [{ fxType: 'Wave', attribute: 'dimmer', exact: false, settings: { cycle: 1 } }],
    heads: [],
  }
}

const READ: TimelineRig = {
  stackId: 1,
  rigLoaded: true,
  columns: [
    { ...REFS[0], typeName: 'MAC 250', heads: [{ key: 'spot-1', name: 'Spot 1' }] },
    { ...REFS[1], heads: [{ key: 'hex-1', name: 'Hex 1' }, { key: 'hex-2', name: 'Hex 2' }] },
  ],
  entries: [
    { entryId: 1, cueId: 11, cells: [cell('a', 'x', [{ family: 'INTENSITY', signature: 'i1' }, { family: 'COLOUR', signature: 'c1' }])] },
    { entryId: 2, cueId: 12, cells: [cell('a', 'x', [{ family: 'INTENSITY', signature: 'i1' }, { family: 'COLOUR', signature: 'c1' }])] },
    { entryId: 3, cueId: 13, cells: [cell('a', 'y', [{ family: 'INTENSITY', signature: 'i1' }, { family: 'COLOUR', signature: 'c2' }])] },
    { entryId: 4, cueId: 14, cells: [] },
    { entryId: 5, cueId: 15, cells: [cell('a', 'y', [{ family: 'COLOUR', signature: 'c2' }])] },
  ],
}

describe('rig columns', () => {
  it('are the stored list in its order, each reaching its target and heads and every family', () => {
    const columns = rigColumns(READ, REFS)
    expect(columns.map((c) => c.id)).toEqual(['rig:a', 'rig:b'])
    expect(columns[0]).toMatchObject({ kind: 'rig', name: 'Spot 1', sub: 'MAC 250', heads: ['spot-1'], families: ['INTENSITY', 'COLOUR', 'POSITION', 'BEAM'] })
    expect(columns[1].heads).toEqual(['wash', 'hex-1', 'hex-2'])
    expect(columns[1].sub).toBe('hidden in this show')
    expect(TIMELINE_KINDS.at(-1)).toBe('rig')
    // Before the read arrives, the stored list alone; off the running show, a line saying why.
    expect(rigColumns(undefined, REFS).map((c) => c.sub)).toEqual(['fixture', 'hidden in this show'])
    expect(rigColumns({ ...READ, rigLoaded: false }, REFS)[0].sub).toBe('not the running show')
  })

  it('pass the family segment and Selection only by their target', () => {
    const columns = rigColumns(READ, REFS)
    const base = { kinds: new Set(TIMELINE_KINDS), family: 'BEAM', selectionHeads: null }
    expect(filter(columns, base).map((c) => c.id)).toEqual(['rig:a', 'rig:b'])
    expect(filter(columns, { ...base, family: null, selectionHeads: new Set(['hex-2']) }).map((c) => c.id)).toEqual(['rig:b'])
  })

  it('face every family under All, and one under a family, empty where the cell sets none of it', () => {
    const cells = rigCells(READ)
    const first = cells.get(1)!.get('rig:a')
    expect(rigFace(first, null)).toMatchObject({ signature: 'x', fx: [{ fxType: 'Wave' }] })
    expect(rigFace(first, 'COLOUR')).toEqual({ families: [first!.families[1]], fx: [], signature: 'c1' })
    expect(rigFace(cells.get(5)!.get('rig:a'), 'INTENSITY')).toBeNull()
    expect(rigFace(undefined, null)).toBeNull()
  })

  it('join a cell to an equal one above, mark a change, and start again after an empty cue', () => {
    const cells = rigCells(READ)
    const all = rigRuns([1, 2, 3, 4, 5], cells, 'rig:a', null)
    expect(all.get(1)).toEqual({ start: true, end: false, changed: false })
    expect(all.get(2)).toEqual({ start: false, end: true, changed: false })
    expect(all.get(3)).toEqual({ start: true, end: true, changed: true })
    expect(all.has(4)).toBe(false)
    expect(all.get(5)).toEqual({ start: true, end: true, changed: false })
    // Under Intensity, Q3 lands the level Q1 and Q2 do: one bar of three.
    const intensity = rigRuns([1, 2, 3, 4, 5], cells, 'rig:a', 'INTENSITY')
    expect([intensity.get(2)?.end, intensity.get(3)?.start, intensity.get(3)?.changed]).toEqual([false, false, false])
  })

  it('word a level as a percentage, and a range where heads differ', () => {
    const family = { family: 'INTENSITY' as const, signature: '', uniform: false, own: true, source: { kind: 'OWN' as const }, colours: [], attributes: [] }
    expect(rigLevelWords({ ...family, level: 204 })).toBe('80%')
    expect(rigLevelWords({ ...family, level: 51, levelMax: 255 })).toBe('20–100%')
    expect(rigLevelWords(undefined)).toBeNull()
  })

  it('write the whole list for an add, a remove, a move and an opened head', () => {
    expect(addRigColumns(REFS, [{ type: 'fixture', key: 'spot-1' }, { type: 'fixture', key: 'spot-2' }, { type: 'fixture', key: 'spot-2' }])).toEqual([
      { id: 'a', targetType: 'fixture', targetKey: 'spot-1', showHeads: false },
      { id: 'b', targetType: 'group', targetKey: 'wash', showHeads: false },
      { targetType: 'fixture', targetKey: 'spot-2', showHeads: false },
    ])
    expect(removeRigColumn(REFS, 'a').map((c) => c.id)).toEqual(['b'])
    expect(moveRigColumn(REFS, 'a', 1).map((c) => c.id)).toEqual(['b', 'a'])
    expect(moveRigColumn(REFS, 'a', -1).map((c) => c.id)).toEqual(['a', 'b'])
    // Past the next shown column, a hidden one between them staying put.
    const three = [...REFS, { ...REFS[0], id: 'c', targetKey: 'spot-2' }]
    expect(moveRigColumn(three, 'a', 1, ['a', 'c']).map((c) => c.id)).toEqual(['c', 'b', 'a'])
    expect(moveRigColumn(three, 'c', -1, ['a', 'c']).map((c) => c.id)).toEqual(['c', 'b', 'a'])
    expect(moveRigColumn(three, 'c', 1, ['a', 'c']).map((c) => c.id)).toEqual(['a', 'b', 'c'])
    expect(setRigShowHeads(REFS, 'b', true)[1].showHeads).toBe(true)
  })

  it('list each control a cell sets, and mark only the beam attributes left unnamed', () => {
    const beam = (attributes: string[], controls: { attribute: string; name: string; value: string }[]) => ({
      families: [{ family: 'BEAM' as const, signature: '', uniform: true, own: true, source: { kind: 'OWN' as const }, colours: [], attributes, controls }],
      fx: [],
      signature: '',
    })
    const fog = { attribute: 'fog', name: 'Fog', value: '100%' }
    const mode = { attribute: 'mode', name: 'Mode', value: 'Auto Run' }
    expect(rigControls(beam(['fog', 'mode'], [fog, mode]))).toEqual([fog, mode])
    expect(rigControls(beam(['gobo'], []))).toEqual([])
    expect(rigSetsBeam(beam(['fog'], [fog]))).toBe(false)
    expect(rigSetsBeam(beam(['fog', 'gobo'], [fog]))).toBe(true)
  })

  it('turn on in a window whose kinds filter was stored before the Rig kind, and stay off once turned off', () => {
    const before = { kinds: ['look', 'fx'], family: null, selectionOnly: false, hiddenScenery: [] }
    expect(parseTimelineFilters(before).kinds).toEqual(['look', 'fx', 'rig'])
    expect(parseTimelineFilters({ ...before, version: TIMELINE_FILTERS_VERSION }).kinds).toEqual(['look', 'fx'])
    expect(parseTimelineFilters(null).kinds).toEqual(TIMELINE_KINDS)
  })

  it('take the desk selection as fixtures and groups, a cell as its fixture, once each', () => {
    const parentOf = (key: string) => (key.startsWith('bar.') ? 'bar' : undefined)
    expect(
      rigTargetsOf(
        [
          { type: 'fixture', key: 'bar.1' },
          { type: 'fixture', key: 'bar.2' },
          { type: 'group', key: 'wash' },
        ],
        parentOf,
      ),
    ).toEqual([
      { type: 'fixture', key: 'bar' },
      { type: 'group', key: 'wash' },
    ])
  })
})
