// @vitest-environment jsdom
import { configureStore } from '@reduxjs/toolkit'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { Provider } from 'react-redux'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { CueTransition } from '@/api/transitionApi'
import type { Cue } from '@/api/cuesApi'
import type { CueStack } from '@/api/cueStacksApi'
import { cueRow, markerRow, stackRow } from '@/test/cueEntries'
import { transitionRead } from '@/test/transition'

let READ: CueTransition | undefined
let STACK: CueStack
const asked = vi.fn()
vi.mock('@/store/cueStacks', () => ({
  useCueTransitionQuery: (arg: unknown) => {
    asked(arg)
    return { currentData: READ, isError: false }
  },
  useProjectCueStackListQuery: () => ({ data: [STACK] }),
}))
vi.mock('@/store/stageElements', () => ({ useStageElementListQuery: () => ({ data: [] }) }))
// Radix's Select opens on pointer capture, which jsdom lacks: a native select stands for the menu.
vi.mock('@/components/ui/select', () => ({
  Select: ({ value, onValueChange, children }: { value: string; onValueChange: (v: string) => void; children: React.ReactNode }) => (
    <select aria-label="From cue" value={value} onChange={(e) => onValueChange(e.target.value)}>
      {children}
    </select>
  ),
  SelectTrigger: () => null,
  SelectValue: () => null,
  SelectContent: ({ children }: { children: React.ReactNode }) => <>{children}</>,
  SelectItem: ({ value, children }: { value: string; children: React.ReactNode }) => <option value={value}>{children}</option>,
}))

import { applyServerRunState, runnerSlice } from '@/store/runnerSlice'
import { CueTransitionTab } from './CueTransitionTab'

const makeCue = (over: Partial<Cue> = {}): Cue =>
  ({ id: 2, name: 'Ballroom', cueStackId: 7, entryId: 102, fadeDurationMs: 5_000, fadeCurve: 'LINEAR', layers: [], adHocFx: [], ...over }) as unknown as Cue

function draw(cue = makeCue()) {
  const store = configureStore({ reducer: { runner: runnerSlice.reducer } })
  const view = render(
    <Provider store={store}>
      <CueTransitionTab cue={cue} projectId={1} />
    </Provider>,
  )
  return { ...view, store }
}

const lane = (id: string) => document.querySelector<HTMLElement>(`[data-lane="${id}"]`)!
const valueOf = (id: string) => lane(id).querySelector('[data-lane-value]')!.textContent
const playhead = () => document.querySelector('[data-playhead]')!
const slider = () => screen.getByRole('slider', { name: 'Playhead' })
const FRONT = 'UP|group|front'

beforeEach(() => {
  asked.mockReset()
  READ = transitionRead()
  STACK = stackRow({ id: 7, cues: [cueRow(1), cueRow(2), markerRow(150), cueRow(3)] })
})

describe('CueTransitionTab', () => {
  it('draws a bar solid where a lane of its own sets it, and dashed where it takes a wider one', () => {
    draw()
    expect(lane(FRONT).querySelector('[data-lane-bar]')).toHaveAttribute('data-lane-bar', 'own')
    expect(lane('UP').querySelector('[data-lane-bar]')).toHaveAttribute('data-lane-bar', 'inherits')
    expect(lane('POSITION').querySelector('[data-lane-bar]')).toHaveAttribute('data-lane-bar', 'own')
    expect(document.querySelector('[data-lane="DOWN"]')).toBeNull()
  })

  it('draws a stored FX lane dashed while it plays on the cue’s own times', () => {
    const read = transitionRead()
    READ = { ...read, kinds: read.kinds.map((k) => (k.kind === 'FX_IN' ? { ...k, own: true } : k)) }
    draw()
    expect(lane('FX_IN').querySelector('[data-lane-bar]')).toHaveAttribute('data-lane-bar', 'inherits')
    fireEvent.click(lane('FX_IN').querySelector('button')!)
    expect(document.querySelector('[data-lane-readout]')).toHaveTextContent('Time · the cue5s')
  })

  it('says the whole length and the fade it is from, and the follow with its line', () => {
    READ = transitionRead({ followMs: 3_000 })
    draw()
    expect(document.querySelector('[data-transition-length]')).toHaveTextContent('7s in all, from a 5.0s fade · follow at 3s')
    expect(document.querySelector('[data-follow-line]')).not.toBeNull()
  })

  it('reads each lane at the playhead', () => {
    draw()
    expect(valueOf(FRONT)).toBe('20%')
    for (let i = 0; i < 2; i++) fireEvent.keyDown(slider(), { key: 'ArrowRight', shiftKey: true })
    fireEvent.keyDown(slider(), { key: 'ArrowRight' })
    expect(playhead()).toHaveAttribute('data-playhead', '2100')
    expect(valueOf('COLOUR|fixture|hex-1')).toBe('#800080')
    fireEvent.keyDown(slider(), { key: 'End' })
    expect(valueOf(FRONT)).toBe('80%')
    expect(valueOf('COLOUR|fixture|hex-1')).toBe('Blue')
  })

  it('centres each time on its tick, but for the first and last', () => {
    draw()
    const label = (ms: number) => document.querySelector(`[data-tick="${ms}"]`)!.className
    expect(label(1_000)).toContain('-translate-x-1/2')
    expect(label(0)).not.toContain('translate')
  })

  it('leaves Space to the GO', () => {
    draw()
    expect(fireEvent.keyDown(slider(), { key: ' ' })).toBe(true)
    expect(playhead()).toHaveAttribute('data-playhead', '0')
  })

  it('a press on a lane says its times and where each comes from', () => {
    draw()
    fireEvent.click(lane(FRONT).querySelector('button')!)
    const readOut = document.querySelector('[data-lane-readout]')!
    expect(readOut).toHaveTextContent('Start · set here2s')
    expect(readOut).toHaveTextContent('Time · the cue5s')
  })

  it('goes from the cue above until another of the stack is chosen', () => {
    draw()
    expect(asked).toHaveBeenLastCalledWith({ projectId: 1, stackId: 7, entryId: 102, fromEntryId: null })
    expect(screen.getAllByRole('option').map((o) => o.textContent)).toEqual(['Q1 Cue 1 · the cue above', 'Q1 Cue 1', 'Q3 Cue 3'])
    fireEvent.change(screen.getByLabelText('From cue'), { target: { value: '103' } })
    expect(asked).toHaveBeenLastCalledWith({ projectId: 1, stackId: 7, entryId: 102, fromEntryId: 103 })
  })

  it('a first cue goes from nothing, or from the last where the stack loops', () => {
    const first = makeCue({ id: 1, entryId: 101 })
    draw(first).unmount()
    STACK = { ...STACK, loop: true }
    draw(first)
    expect(screen.getAllByRole('option')[0]).toHaveTextContent('Q3 Cue 3 · the last cue')
  })

  describe('a GO', () => {
    const go = (transitionDurationMs: number, over: object = {}) =>
      applyServerRunState({
        stackId: 7,
        activeCueId: 2,
        activeEntryId: 102,
        nextCueId: 3,
        transition: true,
        fadeDurationMs: 5_000,
        transitionDurationMs,
        fadeElapsedMs: 3_500,
        autoAdvance: false,
        autoAdvanceDelayMs: null,
        ...over,
      } as unknown as Parameters<typeof applyServerRunState>[0])

    it('moves the playhead while this transition is the one running', () => {
      const { store } = draw()
      act(() => void store.dispatch(go(7_000)))
      expect(playhead()).toHaveAttribute('data-running')
      expect(Number(playhead().getAttribute('data-playhead'))).toBeGreaterThanOrEqual(3_500)
    })

    it('leaves the playhead at the end once it has run', async () => {
      const { store } = draw()
      act(() => void store.dispatch(go(7_000, { fadeElapsedMs: 6_900 })))
      expect(playhead()).toHaveAttribute('data-running')
      await waitFor(() => expect(playhead()).not.toHaveAttribute('data-running'))
      expect(playhead()).toHaveAttribute('data-playhead', '7000')
    })

    it('leaves the playhead where it was when another GO cuts it short', () => {
      const { store } = draw()
      act(() => void store.dispatch(go(7_000)))
      act(() => void store.dispatch(go(7_000, { activeCueId: 3, activeEntryId: 103, fadeElapsedMs: 0 })))
      expect(playhead()).not.toHaveAttribute('data-running')
      const at = Number(playhead().getAttribute('data-playhead'))
      expect(at).toBeGreaterThanOrEqual(3_500)
      expect(at).toBeLessThan(6_500)
    })

    it('leaves it for a GO that takes another time, or to another cue', () => {
      const { store } = draw()
      act(() => void store.dispatch(go(5_000)))
      expect(playhead()).not.toHaveAttribute('data-running')
      act(() => void store.dispatch(go(7_000, { activeCueId: 3, activeEntryId: 103 })))
      expect(playhead()).not.toHaveAttribute('data-running')
    })
  })

  it('off the running show draws the stored lanes and says so', () => {
    READ = transitionRead({ rigLoaded: false, lengthMs: null })
    draw()
    expect(screen.getByText(/not the one running/)).toBeInTheDocument()
    expect(document.querySelector('[data-transition-length]')).toHaveTextContent('from a 5.0s fade')
  })

  it('a cue open from no stack shows its lanes, with nothing to go from', () => {
    draw(makeCue({ cueStackId: null, entryId: null, transition: [{ kind: 'UP', startMs: 1_000 }] } as Partial<Cue>))
    expect(screen.getByText(/play on a GO in a stack/)).toBeInTheDocument()
    expect(screen.getByText('Intensity up')).toBeInTheDocument()
    expect(screen.getByText('1s – 6s')).toBeInTheDocument()
    expect(screen.queryByLabelText('From cue')).toBeNull()
    expect(asked).not.toHaveBeenCalled()
  })
})
