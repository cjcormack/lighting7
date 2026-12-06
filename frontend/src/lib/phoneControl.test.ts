import { describe, expect, it } from 'vitest'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import { groupSummary } from '@/test/fixtureFactories'
import { controlSections, groupMatches, patchMatches } from './phoneControl'

const bar = (uuid: string, extra: Partial<RiggingDto> = {}): RiggingDto =>
  ({ id: 1, uuid, name: uuid.toUpperCase(), sortOrder: 1, positionX: 0, positionY: 0, positionZ: 6, yawDeg: null, pitchDeg: null, rollDeg: null, ...extra }) as RiggingDto
const patch = (key: string, over: Partial<FixturePatch> = {}): FixturePatch =>
  ({ key, displayName: key, riggingUuid: null, stageX: null, sortOrder: 0, universe: 1, startChannel: 1, channelCount: 1, ...over }) as FixturePatch
const keys = (sections: ReturnType<typeof controlSections>) => sections.map((s) => [s.id, s.patches.map((p) => p.key)])

describe('controlSections', () => {
  it('reads each bar from the end Check starts from, then the fixtures on no bar in patch order', () => {
    const patches = [
      patch('loose-2', { sortOrder: 9 }),
      patch('a', { riggingUuid: 'lx1', stageX: -2 }),
      patch('b', { riggingUuid: 'lx1', stageX: 2 }),
      patch('unplaced', { riggingUuid: 'lx1', sortOrder: 1 }),
      patch('c', { riggingUuid: 'turned', stageX: -2 }),
      patch('d', { riggingUuid: 'turned', stageX: 2 }),
      patch('loose-1', { sortOrder: 3 }),
    ]
    const sections = controlSections(patches, [bar('turned', { sortOrder: 2, yawDeg: 180 }), bar('lx1')])
    // LX1's +x is stage left, so its greater offset leads; turned round, its lesser does. A fixture
    // with no offset follows the rest.
    expect(keys(sections)).toEqual([
      ['bar:lx1', ['b', 'a', 'unplaced']],
      ['bar:turned', ['c', 'd']],
      ['no-bar', ['loose-1', 'loose-2']],
    ])
    expect(sections.map((s) => s.title)).toEqual(['LX1', 'TURNED', 'On no bar'])
  })

  it('orders bars of one sort order by id, and leaves out a bar the filter empties', () => {
    const patches = [patch('x', { riggingUuid: 'second', stageX: 0 }), patch('y', { riggingUuid: 'first', stageX: 0 })]
    const riggings = [bar('second', { id: 2 }), bar('first', { id: 1 })]
    expect(keys(controlSections(patches, riggings))).toEqual([
      ['bar:first', ['y']],
      ['bar:second', ['x']],
    ])
    expect(keys(controlSections(patches, riggings, (p) => p.key === 'x'))).toEqual([['bar:second', ['x']]])
  })
})

describe('patchMatches', () => {
  const orbit = patch('orbit-sr', { displayName: 'LX2 Orbit 70 SR', universe: 2, startChannel: 10, channelCount: 16 })

  it('keeps everything for an empty filter, and matches the name or key, case ignored', () => {
    expect(patchMatches(orbit, '  ')).toBe(true)
    expect(patchMatches(orbit, 'ORBIT 70')).toBe(true)
    expect(patchMatches(orbit, 'orbit-s')).toBe(true)
    expect(patchMatches(orbit, 'fresnel')).toBe(false)
  })

  it('matches an address inside the fixture’s channels, and a universe alone', () => {
    expect(patchMatches(orbit, '2/10')).toBe(true)
    expect(patchMatches(orbit, '2/25')).toBe(true)
    expect(patchMatches(orbit, '2/26')).toBe(false)
    expect(patchMatches(orbit, '2/9')).toBe(false)
    expect(patchMatches(orbit, '3/14')).toBe(false)
    expect(patchMatches(orbit, '2-14')).toBe(true)
    expect(patchMatches(orbit, '2.14')).toBe(true)
    expect(patchMatches(orbit, '2/')).toBe(true)
    expect(patchMatches(orbit, '1/')).toBe(false)
  })

  it('takes a fixture of unknown width as one channel', () => {
    const can = patch('can', { universe: 1, startChannel: 40, channelCount: null })
    expect(patchMatches(can, '1/40')).toBe(true)
    expect(patchMatches(can, '1/41')).toBe(false)
  })

  it('matches a universe in every subnet, as the desk prints an address without one', () => {
    const subnet1 = patch('subnet-1', { universe: 2, subnet: 1, startChannel: 14 })
    expect(patchMatches(subnet1, '2/14')).toBe(true)
    expect(patchMatches(patch('subnet-0', { universe: 2, subnet: 0, startChannel: 14 }), '2/14')).toBe(true)
  })
})

describe('groupMatches', () => {
  it('matches the name, case ignored', () => {
    expect(groupMatches(groupSummary('Front wash'), 'FRONT')).toBe(true)
    expect(groupMatches(groupSummary('Front wash'), 'orbit')).toBe(false)
  })
})
