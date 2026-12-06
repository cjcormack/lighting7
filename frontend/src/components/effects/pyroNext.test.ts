import { describe, expect, it } from 'vitest'
import type { CueStack } from '@/api/cueStacksApi'
import type { Cue } from '@/api/cuesApi'
import { nextPyroCue, pyroNextFires } from './pyroNext'

const row = (id: number, number: string | null = String(id)) =>
  ({ id, entryId: id + 100, name: `Cue ${id}`, cueNumber: number, cueType: 'STANDARD' })

function stack(id: number, cueIds: number[], live: number | null, extra: Partial<CueStack> = {}): CueStack {
  return {
    id, name: `S${id}`, type: 'STACK', sortOrder: id, loop: false,
    activeCueId: live, activeEntryId: live == null ? null : live + 100,
    cues: cueIds.map((c) => row(c)),
    ...extra,
  } as unknown as CueStack
}

const cues = (withEvents: Record<number, number>): Cue[] =>
  Object.entries(withEvents).map(([id, n]) => ({ id: Number(id), events: Array(n).fill({ all: false }) }) as unknown as Cue)

describe('nextPyroCue', () => {
  it('is the first cue after the live one with an event, never the live one itself', () => {
    expect(nextPyroCue([stack(1, [1, 2, 3, 4], 1)], cues({ 1: 1, 3: 2, 4: 1 }))).toEqual({
      cueId: 3, label: 'Q3 Cue 3', stackName: 'S1', events: 2, allLoaded: false,
    })
  })

  it('counts all loaded tubes apart from single tubes, and says so', () => {
    const withAll = [{ id: 2, events: [{ all: true }, { all: false }] } as unknown as Cue]
    const next = nextPyroCue([stack(1, [1, 2], 1)], withAll)
    expect(next).toMatchObject({ cueId: 2, events: 1, allLoaded: true })
    expect(pyroNextFires(next!)).toBe('all loaded tubes and 1 tube')
    expect(pyroNextFires({ ...next!, events: 0 })).toBe('all loaded tubes')
    expect(pyroNextFires({ ...next!, events: 2, allLoaded: false })).toBe('2 tubes')
  })

  it('reads nothing from a stopped stack, past the end of one that does not loop, or before the lists answer', () => {
    expect(nextPyroCue([stack(1, [1, 2], null)], cues({ 2: 1 }))).toBeNull()
    expect(nextPyroCue([stack(1, [1, 2], 2)], cues({ 1: 1 }))).toBeNull()
    expect(nextPyroCue(undefined, cues({ 2: 1 }))).toBeNull()
    expect(nextPyroCue([stack(1, [1, 2], 1)], undefined)).toBeNull()
  })

  it('wraps round a looping stack', () => {
    expect(nextPyroCue([stack(1, [1, 2, 3], 3, { loop: true })], cues({ 1: 1 }))?.cueId).toBe(1)
  })

  it('takes the nearer of two running stacks, and the earlier in the show order on a tie', () => {
    const far = stack(1, [1, 2, 3], 1)
    const near = stack(2, [10, 11], 10)
    expect(nextPyroCue([far, near], cues({ 3: 1, 11: 1 }))?.cueId).toBe(11)
    expect(nextPyroCue([near, stack(0, [20, 21], 20)], cues({ 11: 1, 21: 1 }))?.cueId).toBe(21)
  })

  it('names an unnumbered cue by its name', () => {
    const s = { ...stack(1, [], 1), cues: [row(1), row(2, null)] } as unknown as CueStack
    expect(nextPyroCue([s], cues({ 2: 1 }))?.label).toBe('Cue 2')
  })
})
