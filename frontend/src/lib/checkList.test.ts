import { describe, expect, it } from 'vitest'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import { NO_CHECK, parseCheckState } from '@/api/checkWsApi'
import { checkTally, checkTallyLine } from './check'
import { checkListSections } from './checkList'

const patch = (key: string, riggingUuid: string | null, universe = 1, subnet = 0) =>
  ({ key, displayName: key.toUpperCase(), universe, subnet, startChannel: 1, riggingUuid }) as FixturePatch
const PATCHES = [patch('a', 'r1'), patch('b', 'r2', 2), patch('c', 'r1'), patch('d', null, 2)]
const RIGGINGS = [
  { uuid: 'r1', name: 'LX1' },
  { uuid: 'r2', name: 'LX2' },
] as RiggingDto[]

describe('checkTally', () => {
  it('counts the place and the OKs of the list, not a mark left from another order', () => {
    const tally = checkTally({ list: ['a', 'b', 'c'], current: 'b', marks: { a: 'OK', d: 'OK' } })
    expect(tally).toEqual({ total: 3, seen: 2, ok: 1 })
    expect(checkTallyLine(tally)).toBe('2 of 3 · 1 OK')
    expect(checkTallyLine(checkTally({ list: ['a'], current: null, marks: {} }))).toBe('1 fixture · 0 OK')
  })
})

describe('checkListSections', () => {
  it('heads each run of the list by its bar, so a list crossing bars reads in step order', () => {
    const { sections } = checkListSections(
      { ...NO_CHECK, order: 'GROUP', list: ['a', 'b', 'c', 'd'], current: 'b' },
      PATCHES,
      RIGGINGS,
    )
    expect(sections.map((s) => [s.title, s.rows.map((r) => r.key)])).toEqual([
      ['LX1', ['a']],
      ['LX2', ['b']],
      ['LX1', ['c']],
      ['On no bar', ['d']],
    ])
    expect(sections[1].rows[0].up).toBe(true)
  })

  it('heads by universe By address, and returns the apart fixtures as rows', () => {
    const { sections, apart } = checkListSections(
      { ...NO_CHECK, order: 'ADDRESS', list: ['a', 'c', 'b'], apart: ['d'], marks: { c: 'OK' } },
      PATCHES,
      RIGGINGS,
    )
    expect(sections.map((s) => s.title)).toEqual(['Universe 1', 'Universe 2'])
    expect(sections[0].rows[1].ok).toBe(true)
    expect(apart.map((r) => r.name)).toEqual(['D'])
  })

  it('names the subnet By address when it is not 0, so two subnets never share a heading', () => {
    const { sections } = checkListSections(
      { ...NO_CHECK, order: 'ADDRESS', list: ['a', 'e'] },
      [...PATCHES, patch('e', null, 1, 1)],
      RIGGINGS,
    )
    expect(sections.map((s) => s.title)).toEqual(['Universe 1', 'Subnet 1 · Universe 1'])
  })
})

describe('parseCheckState', () => {
  it('reads the order, group, apart and marks, dropping what it does not know', () => {
    const state = parseCheckState({
      order: 'SELECTION',
      group: 'g',
      apart: ['x', 3],
      marks: { a: 'OK', b: 'MAYBE' },
    })
    expect(state.order).toBe('SELECTION')
    expect(state.group).toBe('g')
    expect(state.apart).toEqual(['x'])
    expect(state.marks).toEqual({ a: 'OK' })
    expect(parseCheckState({ order: 'SIDEWAYS', marks: [] }).order).toBe('BAR')
  })
})
