// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { act, renderHook } from '@testing-library/react'
import { chan, makeActiveFx as effect, makeFixture, sliderProp } from '@/test/fixtureFactories'
import { buildCellFxIndex, createCellFxStore, useCellFx } from './cellFx'
import { lensDivision, lensHeldReason, type LensDesk } from './CellFxLens'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

function desk(over: Partial<LensDesk> = {}): LensDesk {
  return { blind: false, holds: () => false, source: () => 'FX', stackFxAmount: () => 1, ...over }
}

/**
 * Why the lens strikes a chip through (tables-colours plan D3): the desk's three reasons. Blind and
 * *your value* are `lib/heldBack.ts`'s rules; a stomp is read off provenance, which names no effect
 * on a key whose every painter the desk skipped — and only for an effect that could be painting.
 */
describe('lensHeldReason', () => {
  const cue = effect({ id: 1, programmerOwned: false, cueId: 4, cueStackId: 2 })
  const busk = effect({ id: 2, programmerOwned: true })

  it('is Blind for the programmer’s own effects while blind, and nothing else is held by your value then', () => {
    const d = desk({ blind: true, holds: () => true })
    expect(lensHeldReason(busk, ['a', 'b'], d)).toEqual({ reason: 'BLIND', on: 2 })
    expect(lensHeldReason(cue, ['a'], { ...d, source: () => 'FX' })).toBeNull()
  })

  it('is your value where the programmer holds an entry on the effect’s own key, counting the heads', () => {
    const d = desk({ holds: (head) => head === 'b' })
    expect(lensHeldReason(cue, ['a', 'b'], d)).toEqual({ reason: 'PROGRAMMER', on: 1 })
    // The programmer's own band modulates on top of its values: never held back by them.
    expect(lensHeldReason(busk, ['a', 'b'], d)).toBeNull()
  })

  it('is a stomp where provenance gives the key to a cue under a running, weighted effect', () => {
    expect(lensHeldReason(cue, ['a'], desk({ source: () => 'CUE' }))).toEqual({ reason: 'STOMP', on: 1 })
    expect(lensHeldReason(cue, ['a'], desk({ source: () => 'FX' }))).toBeNull()
  })

  it('never calls an effect stomped that could not be painting anyway', () => {
    const d = desk({ source: () => 'CUE' })
    expect(lensHeldReason({ ...cue, isRunning: false }, ['a'], d)).toBeNull()
    expect(lensHeldReason({ ...cue, spent: true }, ['a'], d)).toBeNull()
    expect(lensHeldReason({ ...cue, leaving: true }, ['a'], d)).toBeNull()
    expect(lensHeldReason({ ...cue, amount: 0 }, ['a'], d)).toBeNull()
    expect(lensHeldReason({ ...cue, intensityMultiplier: 0 }, ['a'], d)).toBeNull()
    // Its stack at FX size 0 weighs it to nothing: the desk skips it for that, not for a stomp.
    expect(lensHeldReason(cue, ['a'], { ...d, stackFxAmount: () => 0 })).toBeNull()
  })
})

describe('lensDivision', () => {
  it('says the Speed, a beat FX’s in beats and a wall-clock one’s in seconds', () => {
    expect(lensDivision(effect({ cycle: 0.5 }))).toBe('½ beat/cycle')
    expect(lensDivision(effect({ cycle: 4 }))).toBe('4 beats/cycle')
    expect(lensDivision(effect({ cycle: 8 }))).toBe('8 beats/cycle')
    expect(lensDivision(effect({ cycle: 4, timingSource: 'WALL_CLOCK' }))).toBe('4 s/cycle at 120 BPM')
    expect(lensDivision(effect({ cycle: 1, timing: 'HEAD' }))).toBe('1 beat/head')
    // On Own tempo it reports the wall clock it runs on; its cycle is still beats.
    expect(lensDivision(effect({ cycle: 0.5, ownBpm: 96, timingSource: 'WALL_CLOCK' }))).toBe('½ beat/cycle')
  })
})

/**
 * A cell keeps the array it read while nothing the chip draws has changed, so a refetch that moves
 * every instance's phase re-renders no lensed cell.
 */
describe('useCellFx', () => {
  const keys = [{ targetKey: 'a', attribute: 'dimmer' }]
  const fixtures = [makeFixture('a', [sliderProp('dimmer', 'dimmer', chan(1))])]

  it('keeps a cell’s array across a refetch that moves only the phase, and drops it when the chip would change', () => {
    const store = createCellFxStore()
    store.set(buildCellFxIndex([effect({ id: 1, targetKey: 'a', currentPhase: 0.1 })], fixtures))
    const { result } = renderHook(() => useCellFx(store, keys))
    const first = result.current
    act(() => store.set(buildCellFxIndex([effect({ id: 1, targetKey: 'a', currentPhase: 0.6 })], fixtures)))
    expect(result.current).toBe(first)
    act(() => store.set(buildCellFxIndex([effect({ id: 1, targetKey: 'a', isRunning: false })], fixtures)))
    expect(result.current).not.toBe(first)
  })
})
