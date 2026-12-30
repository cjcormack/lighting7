// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { renderHook } from '@testing-library/react'
import { Provider } from 'react-redux'
import { configureStore } from '@reduxjs/toolkit'
import type { CueRunStateEvent, CueStack } from '@/api/cueStacksApi'
import { applyServerRunState, runnerSlice } from '@/store/runnerSlice'
import { nextInLabel, nextShortLabel, remainLabel, useStackRun } from './useStackRun'
import { useCueAutoProgress, useCueFade } from './useCueFade'

const row = (entryId: number, id: number, fadeDurationMs = 4000) =>
  ({ entryId, id, cueType: 'STANDARD', name: `Cue ${id}`, cueNumber: String(id), fadeDurationMs }) as unknown as CueStack['cues'][number]

const stack = (over: Partial<CueStack> = {}): CueStack =>
  ({
    id: 9,
    name: 'Chase A',
    loop: true,
    sortOrder: 0,
    type: 'STACK',
    label: null,
    cues: [row(1, 11), row(2, 12), { entryId: 3, cueType: 'MARKER', name: 'Break' }, row(4, 13), row(5, 14)],
    activeCueId: 12,
    activeEntryId: 2,
    nextCueId: 13,
    nextEntryId: 4,
    standbyEntryId: null,
    canEdit: true,
    canDelete: true,
    inRunningOrder: false,
    releaseAtEnd: false,
    overShow: 'REPLACES',
    ...over,
  }) as CueStack

const frame = (over: Partial<CueRunStateEvent> = {}): CueRunStateEvent => ({
  projectId: 1,
  stackId: 9,
  activeCueId: 12,
  activeEntryId: 2,
  nextCueId: 13,
  nextEntryId: 4,
  standbyEntryId: null,
  nextIsArmed: false,
  transition: true,
  fadeDurationMs: 4000,
  fadeElapsedMs: 0,
  autoAdvance: false,
  autoAdvanceDelayMs: null,
  ...over,
})

let now = 50_000
let store: ReturnType<typeof makeStore>
const makeStore = () => configureStore({ reducer: { runner: runnerSlice.reducer } })

function run(s: CueStack | null) {
  return renderHook(() => useStackRun(s), {
    wrapper: ({ children }) => <Provider store={store}>{children}</Provider>,
  }).result
}

beforeEach(() => {
  now = 50_000
  vi.spyOn(performance, 'now').mockImplementation(() => now)
  store = makeStore()
})
afterEach(() => vi.restoreAllMocks())

describe('useStackRun', () => {
  it('anchors a snapshot heard mid-fade on its elapsed time', () => {
    store.dispatch(applyServerRunState(frame({ transition: false, fadeElapsedMs: 1500 })))
    const r = run(stack()).current!
    expect(r.fade).toEqual({ cueId: 12, entryId: 2, startMs: 48_500, durationMs: 4000 })
  })

  it('times the auto-advance countdown from the GO, as the backend’s follow timer does', () => {
    store.dispatch(applyServerRunState(frame({ fadeElapsedMs: 1000, autoAdvance: true, autoAdvanceDelayMs: 2000 })))
    expect(run(stack()).current!.auto).toEqual({ cueId: 12, entryId: 2, startMs: 49_000, durationMs: 2000 })
  })

  it('draws no fade for a snapped GO, and counts its follow down from the frame’s arrival', () => {
    store.dispatch(
      applyServerRunState(frame({ fadeDurationMs: 3000, fadeElapsedMs: null, autoAdvance: true, autoAdvanceDelayMs: 2000 })),
    )
    const r = run(stack()).current!
    expect(r.fade).toBeNull()
    expect(r.auto).toEqual({ cueId: 12, entryId: 2, startMs: 50_000, durationMs: 2000 })
  })

  it('drops a snapped GO’s countdown when a frame moves the live cue to another of its entries', () => {
    store.dispatch(applyServerRunState(frame({ fadeElapsedMs: null, autoAdvance: true, autoAdvanceDelayMs: 2000 })))
    store.dispatch(
      applyServerRunState(
        frame({ transition: false, fadeElapsedMs: null, activeEntryId: 6, autoAdvance: true, autoAdvanceDelayMs: 2000 }),
      ),
    )
    expect(store.getState().runner.stacks[9].serverAuto).toBeNull()
  })

  it('keeps the anchor across a standby change, and drops the countdown when the server cancels it', () => {
    store.dispatch(applyServerRunState(frame({ autoAdvance: true, autoAdvanceDelayMs: 2000 })))
    const before = store.getState().runner.stacks[9].serverFade
    now += 5000
    store.dispatch(applyServerRunState(frame({ transition: false, fadeElapsedMs: null, nextCueId: 14, nextEntryId: 5, autoAdvance: true, autoAdvanceDelayMs: 2000 })))
    expect(store.getState().runner.stacks[9].serverFade).toBe(before)
    expect(store.getState().runner.stacks[9].serverAuto).not.toBeNull()
    store.dispatch(applyServerRunState(frame({ transition: false, fadeElapsedMs: null, autoAdvance: false })))
    expect(store.getState().runner.stacks[9].serverAuto).toBeNull()
  })

  it('has no fade for a settled snapshot of a cue that went before we connected', () => {
    store.dispatch(applyServerRunState(frame({ transition: false, fadeElapsedMs: null })))
    expect(run(stack()).current!.fade).toBeNull()
  })

  it('has no fade for a snap', () => {
    store.dispatch(applyServerRunState(frame({ fadeDurationMs: 0 })))
    expect(run(stack()).current!.fade).toBeNull()
  })

  it('reads the live entry’s place among the cue entries, and the cues played before it', () => {
    const r = run(stack({ activeCueId: 13, activeEntryId: 4 })).current!
    expect(r.position).toEqual({ index: 2, count: 4 })
    expect(r.completedCueIds).toEqual([11, 12])
    expect(r.loop).toBe(true)
    expect(r.releaseAtEnd).toBe(false)
    expect(r.overShow).toBe('REPLACES')
  })

  it('answers a stopped stack: not running, no place, no fade', () => {
    store.dispatch(applyServerRunState(frame()))
    store.dispatch(applyServerRunState(frame({ activeCueId: null, activeEntryId: null, transition: false, fadeElapsedMs: null })))
    const r = run(stack({ activeCueId: null, activeEntryId: null, nextCueId: 11, nextEntryId: 1 })).current!
    expect(r.running).toBe(false)
    expect(r.position).toBeNull()
    expect(r.fade).toBeNull()
    expect(r.auto).toBeNull()
    expect(r.next?.name).toBe('Cue 11')
  })

  it('finds the live row by its cue when the live entry is not in the list', () => {
    const r = run(stack({ activeCueId: 13, activeEntryId: 99 })).current!
    expect(r.position).toEqual({ index: 2, count: 4 })
  })

  it('ticks no row of a cue that is live again or still to come', () => {
    const repeated = stack({ cues: [row(1, 3), row(2, 5), row(3, 3), row(4, 7), row(5, 5)], activeCueId: 3, activeEntryId: 3 })
    expect(run(repeated).current!.completedCueIds).toEqual([])
    const later = stack({ cues: [row(1, 3), row(2, 5), row(3, 7), row(4, 8)], activeCueId: 7, activeEntryId: 3 })
    expect(run(later).current!.completedCueIds).toEqual([3, 5])
  })

  it('ignores an anchor for another cue than the one the list has live', () => {
    store.dispatch(applyServerRunState(frame({ activeCueId: 11, activeEntryId: 1 })))
    expect(run(stack()).current!.fade).toBeNull()
  })

  it('is null without a stack', () => {
    expect(run(null).current).toBeNull()
  })
})

describe('useCueFade from the server', () => {
  const hook = <T,>(fn: () => T) =>
    renderHook(fn, { wrapper: ({ children }) => <Provider store={store}>{children}</Provider> }).result

  it('draws a stack off the playhead from the server’s anchor, on its live entry only', () => {
    store.dispatch(applyServerRunState(frame({ fadeElapsedMs: 1000 })))
    expect(hook(() => useCueFade(9, 12, 4000, 2, 'server')).current.fadeProgress).toBeCloseTo(0.25)
    expect(hook(() => useCueFade(9, 12, 4000, 7, 'server')).current.fadeProgress).toBeNull()
    expect(hook(() => useCueFade(9, 11, 4000, 1, 'server')).current.fadeProgress).toBeNull()
  })

  it('draws a fade with transition lanes over their length, and counts that down', () => {
    store.dispatch(applyServerRunState(frame({ fadeDurationMs: 4000, transitionDurationMs: 6000, fadeElapsedMs: 4500 })))
    const drawn = hook(() => useCueFade(9, 12, 4000, 2, 'server')).current
    expect(drawn.fadeProgress).toBeCloseTo(0.75)
    expect(drawn.fadeRemainMs).toBeCloseTo(1500)
  })

  it('stops drawing once the fade has run, while the countdown from the GO runs on', () => {
    store.dispatch(applyServerRunState(frame({ autoAdvance: true, autoAdvanceDelayMs: 10_000 })))
    now += 5000
    expect(hook(() => useCueFade(9, 12, 4000, 2, 'server')).current.fadeProgress).toBeNull()
    expect(hook(() => useCueAutoProgress(9, 12, 'server')).current).toBeCloseTo(0.5)
  })

  it('counts a follow shorter than its fade down during the fade', () => {
    store.dispatch(applyServerRunState(frame({ autoAdvance: true, autoAdvanceDelayMs: 1000 })))
    now += 500
    expect(hook(() => useCueFade(9, 12, 4000, 2, 'server')).current.fadeProgress).toBeCloseTo(0.125)
    expect(hook(() => useCueAutoProgress(9, 12, 'server')).current).toBeCloseTo(0.5)
  })

  it('counts down on the live entry only, of a cue twice in the stack', () => {
    store.dispatch(applyServerRunState(frame({ autoAdvance: true, autoAdvanceDelayMs: 2000 })))
    now += 1000
    expect(hook(() => useCueAutoProgress(9, 12, 'server', 2)).current).toBeCloseTo(0.5)
    expect(hook(() => useCueAutoProgress(9, 12, 'server', 7)).current).toBeNull()
  })
})

describe('remainLabel', () => {
  it('reads tenths under ten seconds, whole seconds under a minute and m:ss from there', () => {
    expect(remainLabel(1240)).toBe('1.2 s')
    expect(remainLabel(9940)).toBe('9.9 s')
    expect(remainLabel(9960)).toBe('10 s')
    expect(remainLabel(12_000)).toBe('12 s')
    expect(remainLabel(59_400)).toBe('59 s')
    expect(remainLabel(59_600)).toBe('1:00')
    expect(remainLabel(123_400)).toBe('2:03')
    expect(nextInLabel(123_400)).toBe('next in 2:03')
    expect(nextShortLabel(12_000)).toBe('next 12 s')
  })
})
