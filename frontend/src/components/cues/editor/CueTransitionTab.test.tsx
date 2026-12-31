// @vitest-environment jsdom
import { configureStore } from '@reduxjs/toolkit'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { Children, createRef, isValidElement } from 'react'
import { Provider } from 'react-redux'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { TransitionEditOp } from '@/api/stackTimelineApi'
import type { CueTransition, TransitionFrames } from '@/api/transitionApi'
import type { Cue } from '@/api/cuesApi'
import type { CueStack } from '@/api/cueStacksApi'
import { cueRow, markerRow, stackRow } from '@/test/cueEntries'
import { TRANSITION_FX_LANES, TRANSITION_LANES, transitionFrames, transitionRead, transitionReadWithFx } from '@/test/transition'

let READ: CueTransition | undefined
let STACK: CueStack
const asked = vi.fn()
let FRAMES: TransitionFrames
const framesAsked = vi.fn()
const played = vi.fn()
let playAnswer: () => Promise<unknown>
const toastError = vi.hoisted(() => vi.fn())
vi.mock('sonner', () => ({ toast: { error: toastError } }))
vi.mock('@/store/cueStacks', () => ({
  useCueTransitionQuery: (arg: unknown) => {
    asked(arg)
    return { currentData: READ, isError: false }
  },
  useCueTransitionFramesQuery: (_: unknown, { skip }: { skip: boolean }) => {
    framesAsked(!skip)
    return { currentData: skip ? undefined : FRAMES }
  },
  usePlayCueTransitionMutation: () => [
    (args: unknown) => {
      played(args)
      return { unwrap: () => playAnswer() }
    },
  ],
  useProjectCueStackListQuery: () => ({ data: [STACK] }),
  useEditCueStackTimelineMutation: () => [
    (args: { ops: TransitionEditOp[]; gesture?: string }) => {
      sent.push(args)
      return { unwrap: () => answer() }
    },
  ],
}))
const sent: { ops: TransitionEditOp[]; gesture?: string }[] = []
let answer: () => Promise<unknown>
vi.mock('@/store/stackCues', () => ({ landStackCues: vi.fn(), openCuesOf: () => [2] }))
vi.mock('@/store/cues', () => ({ fetchLatestCue: async () => undefined }))
vi.mock('./editorIsolation', () => ({ useRefusedEditKeys: () => null }))
vi.mock('@/store/restApi', () => ({ trackHistoryWrites: () => ({ stop: () => [] }) }))
vi.mock('@/store/errorToastMiddleware', () => ({ SILENT_CODES: new Set(), ignoreReportedError: () => {} }))
vi.mock('@/components/history/historyActions', () => ({ onHistoryMoved: () => () => {}, sayNoEntry: () => {}, undoSavedRequests: async () => {} }))
const notSaved = vi.hoisted(() => vi.fn())
vi.mock('@/components/saves/notSaved', () => ({ sayNotSaved: notSaved, sayNotSentAgain: () => {} }))
const openUnlock = vi.hoisted(() => vi.fn())
const openCopyTiming = vi.hoisted(() => vi.fn())
vi.mock('@/components/runner/cueActionDialogs', () => ({ useCueActionDialogs: () => ({ openUnlock, openCopyTiming, local: null }) }))
let PHONE = false
vi.mock('@/hooks/usePhone', () => ({ usePhone: () => PHONE }))
vi.mock('@/store/stageElements', () => ({ useStageElementListQuery: () => ({ data: [] }) }))
const labelIn = (children: React.ReactNode): string | undefined =>
  Children.toArray(children)
    .map((child) => (isValidElement<{ 'aria-label'?: string }>(child) ? child.props['aria-label'] : undefined))
    .find((label) => label != null)
// Radix's Select opens on pointer capture, which jsdom lacks: a native select stands for the menu.
vi.mock('@/components/ui/select', () => ({
  Select: ({ value, onValueChange, children }: { value: string; onValueChange: (v: string) => void; children: React.ReactNode }) => (
    <select aria-label={labelIn(children)} value={value} onChange={(e) => onValueChange(e.target.value)}>
      {children}
    </select>
  ),
  SelectTrigger: () => null,
  SelectValue: () => null,
  SelectContent: ({ children }: { children: React.ReactNode }) => <>{children}</>,
  SelectItem: ({ value, children }: { value: string; children: React.ReactNode }) => <option value={value}>{children}</option>,
}))

import { applyServerRunState, runnerSlice } from '@/store/runnerSlice'
import { saveQueue } from '@/lib/saveQueue'
import { sentValues } from '@/lib/saveQueue/sentValues'
import { stagePlayheadOver } from '@/lib/transition/stagePlayhead'
import { resetVisSourceStore, showCueOnStage } from '@/hooks/useVisSource'
import { CueTransitionTab } from './CueTransitionTab'

const makeCue = (over: Partial<Cue> = {}): Cue =>
  ({ id: 2, name: 'Ballroom', cueStackId: 7, entryId: 102, fadeDurationMs: 5_000, fadeCurve: 'LINEAR', layers: [], adHocFx: [], transition: TRANSITION_LANES, ...over }) as unknown as Cue

interface Gate {
  readOnlyReason?: string | null
  onRequestUnlock?: () => void
}
const region = createRef<HTMLElement>()

function draw(cue = makeCue(), gate: Gate = {}) {
  const store = configureStore({ reducer: { runner: runnerSlice.reducer } })
  const tab = ({ readOnlyReason = null, onRequestUnlock }: Gate) => (
    <Provider store={store}>
      <CueTransitionTab cue={cue} projectId={1} readOnlyReason={readOnlyReason} region={region} onRequestUnlock={onRequestUnlock} />
    </Provider>
  )
  const view = render(tab(gate))
  return { ...view, store, again: (now = gate) => view.rerender(tab(now)) }
}

const lane = (id: string) => document.querySelector<HTMLElement>(`[data-lane="${id}"]`)!
const valueOf = (id: string) => lane(id).querySelector('[data-lane-value]')!.textContent
const playhead = () => document.querySelector('[data-playhead]')!
const slider = () => screen.getByRole('slider', { name: 'Playhead' })
const FRONT = 'UP|group|front'

beforeEach(() => {
  asked.mockReset()
  framesAsked.mockReset()
  played.mockReset()
  toastError.mockReset()
  playAnswer = async () => ({ stackId: 7, entryId: 102, fromEntryId: 101 })
  FRAMES = transitionFrames()
  resetVisSourceStore()
  saveQueue.reset()
  notSaved.mockReset()
  openUnlock.mockReset()
  openCopyTiming.mockReset()
  sent.length = 0
  answer = async () => ({ changed: [2], released: [], before: [], edited: [] })
  sentValues.reset()
  PHONE = false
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

  it('draws the effects that come and go on their lanes, and one in both cues across the whole transition', () => {
    READ = transitionReadWithFx()
    draw(makeCue({ transition: TRANSITION_FX_LANES }))
    expect(lane('FX_IN|group|wash')).toHaveTextContent('Wave, Strobe')
    expect(lane('FX_IN|group|wash').querySelector('[data-lane-bar]')).toHaveAttribute('data-lane-bar', 'own')
    expect(lane('runs|0')).toHaveTextContent('PulseHex 1 · runs through')
    fireEvent.click(lane('runs|0').querySelector('button')!)
    expect(document.querySelector('[data-lane-readout]')).toHaveTextContent('Time · the whole transition8s')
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
    const readOut = document.querySelector('[data-lane-fields]')!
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

  it('says a cue alone in a looping stack goes from nothing', () => {
    STACK = { ...STACK, loop: true, cues: STACK.cues.filter((c) => c.entryId === 102) }
    READ = transitionRead({ fromEntryId: null })
    draw()
    expect(screen.getByRole('option', { name: 'Nothing, as the first cue' })).toBeInTheDocument()
  })

  describe('the Stage view', () => {
    it('is left alone until Show on stage is lit for this cue, then follows the playhead until the tab goes', () => {
      const { unmount } = draw()
      expect(framesAsked).not.toHaveBeenCalledWith(true)
      act(() => showCueOnStage({ kind: 'entry', entryId: 103 }))
      expect(stagePlayheadOver(102)).toBeNull()
      act(() => showCueOnStage({ kind: 'entry', entryId: 102 }))
      expect(stagePlayheadOver(102)).toEqual({ entryId: 102, frames: FRAMES, atMs: 0 })
      expect(document.querySelector('[data-stage-note]')).toHaveTextContent('Running FX aren’t drawn there.')
      fireEvent.keyDown(slider(), { key: 'ArrowRight', shiftKey: true })
      expect(stagePlayheadOver(102)?.atMs).toBe(1_000)
      unmount()
      expect(stagePlayheadOver(102)).toBeNull()
    })
  })

  describe('Play', () => {
    let step: ((now: number) => void) | undefined
    let clock: { mockRestore: () => void }[]
    beforeEach(() => {
      clock = [
        vi.spyOn(performance, 'now').mockReturnValue(10_000),
        vi.spyOn(window, 'requestAnimationFrame').mockImplementation((fn) => {
          step = fn
          return 1
        }),
        vi.spyOn(window, 'cancelAnimationFrame').mockImplementation(() => {
          step = undefined
        }),
      ]
    })
    afterEach(() => clock.forEach((spy) => spy.mockRestore()))
    const tick = (now: number) => act(() => step?.(now))
    const at = () => playhead().getAttribute('data-playhead')
    const press = (name: string) => fireEvent.click(screen.getByRole('button', { name }))

    it('moves the playhead from where it is to the end, and from the GO again after, sending nothing', () => {
      draw(makeCue(), { readOnlyReason: 'The show is locked' })
      fireEvent.keyDown(slider(), { key: 'ArrowRight', shiftKey: true })
      press('Play')
      tick(12_000)
      expect(at()).toBe('3000')
      tick(20_000)
      expect(at()).toBe('7000')
      expect(screen.getByRole('button', { name: 'Play' })).toBeEnabled()
      press('Play')
      tick(10_500)
      expect(at()).toBe('500')
      expect(played).not.toHaveBeenCalled()
    })

    it('goes to the end of the frames while the Stage view draws them, where another stack makes the GO longer', () => {
      FRAMES = transitionFrames({ lengthMs: 12_000 })
      draw()
      act(() => showCueOnStage({ kind: 'entry', entryId: 102 }))
      press('Play')
      tick(21_000)
      expect(at()).toBe('11000')
      tick(30_000)
      expect(at()).toBe('12000')
      expect(stagePlayheadOver(102)?.atMs).toBe(12_000)
    })

    it('gives way to a GO of this transition, and does not go on after it', () => {
      const { store } = draw()
      const run = (over: object) => act(() => void store.dispatch(applyServerRunState({
        stackId: 7, activeCueId: 2, activeEntryId: 102, nextCueId: 3, transition: true, fadeDurationMs: 5_000, transitionDurationMs: 7_000,
        fadeElapsedMs: 3_500, autoAdvance: false, autoAdvanceDelayMs: null, ...over,
      } as unknown as Parameters<typeof applyServerRunState>[0])))
      press('Play')
      tick(11_000)
      run({})
      expect(at()).toBe('3500')
      expect(screen.getByRole('button', { name: 'Play' })).toBeDisabled()
      run({ activeCueId: 3, activeEntryId: 103, fadeElapsedMs: 0 })
      tick(12_000)
      expect(at()).toBe('3500')
      expect(screen.getByRole('button', { name: 'Play' })).toBeEnabled()
    })

    it('stops where it is on Stop, and where it is put on a scrub', () => {
      draw()
      press('Play')
      tick(12_000)
      press('Stop')
      expect(step).toBeUndefined()
      expect(at()).toBe('2000')
      press('Play')
      fireEvent.keyDown(slider(), { key: 'Home' })
      expect(step).toBeUndefined()
      expect(at()).toBe('0')
    })
  })

  describe('Play on the rig', () => {
    const press = (name = 'Play on the rig') => fireEvent.click(screen.getByRole('button', { name }))

    it('plays from the cue chosen, once the edits before it are saved', async () => {
      let save = (_: unknown) => {}
      answer = () => new Promise((resolve) => (save = resolve))
      draw()
      fireEvent.change(screen.getByLabelText('From cue'), { target: { value: '103' } })
      const bar = lane(FRONT).querySelector('button')!
      fireEvent.click(bar)
      fireEvent.keyDown(bar, { key: 'ArrowRight' })
      press()
      await waitFor(() => expect(sent).toHaveLength(1))
      expect(played).not.toHaveBeenCalled()
      await act(async () => save({ changed: [2], released: [], before: [], edited: [] }))
      await waitFor(() => expect(played).toHaveBeenCalledWith({ projectId: 1, stackId: 7, entryId: 102, fromEntryId: 103, confirm: false }))
      expect(toastError).not.toHaveBeenCalled()
    })

    it('asks before it takes another cue off, and plays once told to', async () => {
      playAnswer = () => Promise.reject({ status: 409, data: { error: 'Q9 is on stage from this stack.', code: 'WOULD_TAKE_OFF' } })
      draw()
      press()
      const confirm = await screen.findByRole('alertdialog')
      expect(confirm).toHaveTextContent('Q9 is on stage from this stack.')
      expect(toastError).not.toHaveBeenCalled()
      playAnswer = async () => ({})
      press()
      await waitFor(() => expect(played).toHaveBeenLastCalledWith(expect.objectContaining({ confirm: true })))
    })

    it('says why the desk refused it', async () => {
      playAnswer = () => Promise.reject({ status: 409, data: { error: 'The show is running.', code: 'RUN_UNDER_WAY' } })
      draw()
      press()
      await waitFor(() => expect(toastError).toHaveBeenCalledWith('The transition was not played', expect.objectContaining({ description: 'The show is running.' })))
      expect(screen.queryByRole('alertdialog')).toBeNull()
    })

    it('asks to unlock while the show is locked', () => {
      const onRequestUnlock = vi.fn()
      draw(makeCue(), { readOnlyReason: 'The show is locked', onRequestUnlock })
      press()
      expect(openUnlock).toHaveBeenCalledWith(onRequestUnlock)
      expect(played).not.toHaveBeenCalled()
    })

    it('is not offered off the running show', () => {
      READ = transitionRead({ rigLoaded: false, lengthMs: null })
      draw()
      expect(screen.queryByRole('button', { name: /Play/ })).toBeNull()
    })
  })

  describe('a rolled lane', () => {
    const COLOUR = 'COLOUR|fixture|hex-1'
    /** Both lanes start each head 1s after the last. */
    const rolled = (steps: number[]): CueTransition => {
      const read = transitionRead({ lengthMs: 9_000 })
      const roll = { perHeadMs: 1_000, perHeadFrom: { target: null }, order: 'CENTRE_OUT', orderFrom: { target: null } }
      return { ...read, kinds: read.kinds.map((k) => ({ ...k, rows: k.rows?.map((row) => ({ ...row, steps, times: { ...row.times, ...roll } })) })) }
    }
    const lanes = [...TRANSITION_LANES, { kind: 'UP', perHeadMs: 1_000, order: 'CENTRE_OUT' }, { kind: 'COLOUR', perHeadMs: 1_000, order: 'CENTRE_OUT' }] as const
    const lines = (id: string) => lane(id).querySelectorAll('[data-head-line]').length

    it('draws a line for each head, under one bar to the last one’s end', () => {
      READ = rolled([1, 0, 1])
      draw(makeCue({ transition: [...lanes] }))
      expect(lines(COLOUR)).toBe(3)
      expect(lines(FRONT)).toBe(2)
      const bar = lane(COLOUR).querySelector<HTMLElement>('[data-lane-bar]')!
      expect((parseFloat(bar.style.width) / 100) * Number(slider().getAttribute('aria-valuemax'))).toBeCloseTo(6_000)
    })

    it('draws one line where every head starts together', () => {
      draw()
      expect([lines(COLOUR), lines(FRONT)]).toEqual([1, 1])
    })

    it('reads the time between heads, the order and the path of a lane not to be edited', () => {
      READ = rolled([0, 1])
      draw(makeCue({ transition: [...lanes] }), { readOnlyReason: 'Locked' })
      fireEvent.click(lane(COLOUR).querySelector('button')!)
      const read = document.querySelector('[data-lane-readout]')!
      expect(read).toHaveTextContent('Each head later by · Colour1s')
      expect(read).toHaveTextContent('Order · ColourCentre out')
      expect(read).toHaveTextContent('Colour path · the cueStraight')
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

  describe('editing', () => {
    const WIDTH = 1_000
    const COLOUR = 'COLOUR|fixture|hex-1'
    const front = { type: 'group', key: 'front' }
    beforeEach(() => {
      vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({ left: 0, width: WIDTH } as DOMRect)
    })
    afterEach(() => vi.restoreAllMocks())

    const span = () => Number(slider().getAttribute('aria-valuemax'))
    const bar = (id: string) => lane(id).querySelector<HTMLElement>('[data-lane-bar]')!
    const name = (id: string) => lane(id).querySelector('button')!
    const startOf = (id: string) => Math.round((parseFloat(bar(id).style.left) / 100) * span())
    const lengthOf = (id: string) => Math.round((parseFloat(bar(id).style.width) / 100) * span())
    const press = (el: Element, over: object = {}) => fireEvent.pointerDown(el, { button: 0, pointerId: 1, clientX: 100, ...over })
    const move = (el: Element, ms: number, over: object = {}) => fireEvent.pointerMove(el, { pointerId: 1, clientX: 100 + (ms / span()) * WIDTH, ...over })
    const release = (el: Element) => fireEvent.pointerUp(el, { pointerId: 1 })
    const ops = () => sent.flatMap((s) => s.ops)
    const type = (field: RegExp, text: string) => {
      fireEvent.click(screen.getByRole('button', { name: field }))
      const input = screen.getByRole('textbox')
      fireEvent.change(input, { target: { value: text } })
      fireEvent.keyDown(input, { key: 'Enter' })
    }
    const isSent = (n: number) => waitFor(() => expect(sent).toHaveLength(n))

    it('a drag draws as it goes and writes once, on release', async () => {
      draw()
      press(bar(COLOUR))
      move(bar(COLOUR), 700)
      move(bar(COLOUR), 1_530)
      expect(startOf(COLOUR)).toBe(1_500)
      expect(sent).toHaveLength(0)
      release(bar(COLOUR))
      await isSent(1)
      expect(ops()).toEqual([{ op: 'transitionSet', cueId: 2, lanes: [{ kind: 'COLOUR', target: { type: 'fixture', key: 'hex-1' }, startMs: 1_500 }] }])
      expect(startOf(COLOUR)).toBe(1_500)
      expect(bar(COLOUR)).toHaveAttribute('data-lane-bar', 'own')
    })

    it('an end sets the time alone, and a start both', async () => {
      draw()
      const edge = (which: string) => bar(FRONT).querySelector(`[data-bar-edge="${which}"]`)!
      press(edge('end'))
      move(edge('end'), -1_000)
      release(edge('end'))
      await isSent(1)
      press(edge('start'))
      move(edge('start'), 1_500)
      release(edge('start'))
      await isSent(2)
      expect(ops().map((op) => (op as { lanes: unknown[] }).lanes[0])).toEqual([
        { kind: 'UP', target: front, timeMs: 4_000 },
        { kind: 'UP', target: front, startMs: 3_500, timeMs: 2_500 },
      ])
    })

    it('a press that goes nowhere selects, and writes nothing', () => {
      draw()
      press(bar(FRONT))
      move(bar(FRONT), 10)
      release(bar(FRONT))
      expect(name(FRONT)).toHaveAttribute('aria-pressed', 'true')
      expect(sent).toHaveLength(0)
    })

    it('a drag the browser takes away writes nothing and goes back', () => {
      draw()
      press(bar(COLOUR))
      move(bar(COLOUR), 1_000)
      fireEvent.pointerCancel(bar(COLOUR), { pointerId: 1 })
      expect(startOf(COLOUR)).toBe(0)
      release(bar(COLOUR))
      expect(sent).toHaveLength(0)
    })

    it('snaps to another bar within reach, and to nothing under ⌥', async () => {
      draw()
      press(bar(COLOUR))
      move(bar(COLOUR), 1_960)
      expect(startOf(COLOUR)).toBe(2_000)
      move(bar(COLOUR), 1_963, { altKey: true })
      expect(startOf(COLOUR)).toBe(1_960)
      release(bar(COLOUR))
      await isSent(1)
    })

    it('grows the scale while a bar goes past its end, and keeps it from shrinking', () => {
      draw()
      const before = span()
      press(bar(COLOUR))
      fireEvent.pointerMove(bar(COLOUR), { pointerId: 1, clientX: 100 + WIDTH })
      expect(span()).toBeGreaterThan(before)
      fireEvent.pointerMove(bar(COLOUR), { pointerId: 1, clientX: 110 })
      expect(span()).toBe(before)
      fireEvent.pointerCancel(bar(COLOUR))
    })

    it('another window’s edit does not move a bar under the pointer', () => {
      const { again } = draw()
      press(bar(COLOUR))
      move(bar(COLOUR), 1_000)
      READ = transitionRead({ fadeMs: 9_000, lengthMs: 20_000 })
      again()
      expect(startOf(COLOUR)).toBe(1_000)
      expect(lengthOf(COLOUR)).toBe(5_000)
      fireEvent.pointerCancel(bar(COLOUR))
    })

    it('several lanes move together, in one write', async () => {
      draw()
      fireEvent.click(name(FRONT))
      fireEvent.click(name('POSITION'), { shiftKey: true })
      press(bar(FRONT))
      move(bar(FRONT), 500)
      release(bar(FRONT))
      await isSent(1)
      expect(ops()).toEqual([
        {
          op: 'transitionSet',
          cueId: 2,
          lanes: [
            { kind: 'UP', target: front, startMs: 2_500 },
            { kind: 'POSITION', startMs: 1_500 },
          ],
        },
      ])
    })

    it('the arrows move the selected lane, ⇧ by a second and ⌥ its end, a held key in one write', async () => {
      draw()
      const button = name(FRONT)
      const key = (key: string, over: object = {}) => fireEvent.keyDown(button, { key, ...over })
      key('ArrowRight')
      key('ArrowRight')
      key('ArrowRight', { shiftKey: true })
      expect(startOf(FRONT)).toBe(3_200)
      expect(sent).toHaveLength(0)
      fireEvent.keyUp(button, { key: 'ArrowRight' })
      await isSent(1)
      key('ArrowLeft', { altKey: true })
      fireEvent.keyUp(button, { key: 'ArrowLeft' })
      await isSent(2)
      expect(ops().map((op) => (op as { lanes: unknown[] }).lanes[0])).toEqual([
        { kind: 'UP', target: front, startMs: 3_200 },
        { kind: 'UP', target: front, timeMs: 4_900 },
      ])
    })

    it('taps close together are one gesture', async () => {
      draw()
      for (let i = 0; i < 2; i++) {
        fireEvent.keyDown(name(FRONT), { key: 'ArrowRight' })
        fireEvent.keyUp(name(FRONT), { key: 'ArrowRight' })
      }
      await isSent(2)
      expect(sent[0].gesture).toBeTruthy()
      expect(sent[1].gesture).toBe(sent[0].gesture)
    })

    it('Delete gives the lane back to the cue, and Space is the GO’s', async () => {
      draw()
      expect(fireEvent.keyDown(name(FRONT), { key: ' ' })).toBe(true)
      expect(fireEvent.keyDown(name(FRONT), { key: 'Backspace' })).toBe(false)
      await isSent(1)
      expect(ops()).toEqual([{ op: 'transitionClear', cueId: 2, kind: 'UP', target: front }])
      expect(startOf(FRONT)).toBe(0)
      expect(bar(FRONT)).toHaveAttribute('data-lane-bar', 'inherits')
      expect(screen.getByRole('button', { name: 'Use the cue’s' })).toBeDisabled()
    })

    it('Delete, or Use the cue’s, drops a key or bar still held', async () => {
      draw()
      fireEvent.keyDown(name(FRONT), { key: 'ArrowRight' })
      fireEvent.keyDown(name(FRONT), { key: 'Delete' })
      fireEvent.keyUp(name(FRONT), { key: 'ArrowRight' })
      expect(startOf(FRONT)).toBe(0)

      fireEvent.click(name('POSITION'))
      press(bar('POSITION'))
      move(bar('POSITION'), 500)
      fireEvent.click(screen.getByRole('button', { name: 'Use the cue’s' }))
      move(bar(FRONT), 900)
      release(bar(FRONT))
      await isSent(2)
      await act(async () => {})
      expect(ops()).toEqual([
        { op: 'transitionClear', cueId: 2, kind: 'UP', target: front },
        { op: 'transitionClear', cueId: 2, kind: 'POSITION' },
      ])
    })

    it('a field or a stretch comes after the key still held', async () => {
      draw()
      fireEvent.keyDown(name(FRONT), { key: 'ArrowRight' })
      fireEvent.change(screen.getByLabelText('Lane curve'), { target: { value: 'SINE_IN' } })
      fireEvent.keyUp(name(FRONT), { key: 'ArrowRight' })
      await isSent(2)
      fireEvent.keyDown(name(FRONT), { key: 'ArrowRight' })
      fireEvent.click(screen.getByRole('button', { name: /^Stretch all to/ }))
      const input = screen.getByRole('textbox')
      fireEvent.change(input, { target: { value: '1200' } })
      fireEvent.keyDown(input, { key: 'Enter' })
      fireEvent.keyUp(name(FRONT), { key: 'ArrowRight' })
      await isSent(4)
      expect(ops().map((op) => op.op)).toEqual(['transitionSet', 'transitionSet', 'transitionSet', 'transitionStretch'])
      expect(ops()[1]).toMatchObject({ lanes: [{ kind: 'UP', target: front, curve: 'SINE_IN' }] })
    })

    it('writes a lane that a drag holds still beside one it moves, as it was drawn', async () => {
      const lanes = [{ kind: 'UP' as const, target: { type: 'group' as const, key: 'front' }, timeMs: 100 }, { kind: 'UP' as const, startMs: 0 }]
      draw(makeCue({ transition: lanes }))
      fireEvent.click(name('UP'))
      fireEvent.click(name(FRONT), { shiftKey: true })
      const edge = bar('UP').querySelector('[data-bar-edge="start"]')!
      press(edge)
      move(edge, 3_000)
      expect([startOf('UP'), startOf(FRONT)]).toEqual([3_000, 0])
      release(edge)
      await isSent(1)
      expect([startOf('UP'), startOf(FRONT)]).toEqual([3_000, 0])
    })

    it('an emptied time is the wider lane’s at once, also where it is the same', async () => {
      draw(makeCue({ transition: [{ kind: 'UP', target: { type: 'group', key: 'front' }, startMs: 2_000, timeMs: 5_000 }] }))
      fireEvent.click(name(FRONT))
      fireEvent.click(screen.getByRole('button', { name: /^Lane time/ }))
      fireEvent.change(screen.getByRole('textbox'), { target: { value: '' } })
      fireEvent.keyDown(screen.getByRole('textbox'), { key: 'Enter' })
      const field = screen.getByRole('button', { name: /^Lane time/ })
      expect(field).toHaveTextContent('5s')
      fireEvent.click(field)
      expect(screen.getByRole('textbox')).toHaveValue('5s')
      await isSent(1)
      expect(ops()).toEqual([{ op: 'transitionSet', cueId: 2, lanes: [{ kind: 'UP', target: front, timeMs: null }] }])
    })

    it('a dash gives several lanes that differ back to the wider ones', async () => {
      draw()
      fireEvent.click(name(FRONT))
      fireEvent.click(name('POSITION'), { shiftKey: true })
      const field = screen.getByRole('button', { name: /^Lane start/ })
      expect(field).toHaveTextContent('Mixed')
      expect(field).toHaveAttribute('title', 'Seconds. A dash takes the wider lanes’.')
      fireEvent.click(field)
      fireEvent.change(screen.getByRole('textbox'), { target: { value: '-' } })
      fireEvent.keyDown(screen.getByRole('textbox'), { key: 'Enter' })
      await isSent(1)
      expect(ops()).toEqual([
        {
          op: 'transitionSet',
          cueId: 2,
          lanes: [
            { kind: 'UP', target: front, startMs: null },
            { kind: 'POSITION', startMs: null },
          ],
        },
      ])
    })

    it('types each field, and picks a curve', async () => {
      draw()
      fireEvent.click(name(COLOUR))
      type(/^Lane start/, '1.5')
      type(/^Lane time/, '250ms')
      fireEvent.change(screen.getByLabelText('Lane curve'), { target: { value: 'SINE_IN' } })
      fireEvent.change(screen.getByLabelText('Lane settings change'), { target: { value: 'END' } })
      await isSent(4)
      const lane = { kind: 'COLOUR', target: { type: 'fixture', key: 'hex-1' } }
      expect(ops().map((op) => (op as { lanes: unknown[] }).lanes[0])).toEqual([
        { ...lane, startMs: 1_500 },
        { ...lane, timeMs: 250 },
        { ...lane, curve: 'SINE_IN' },
        { ...lane, settingsAt: 'END' },
      ])
      expect(document.querySelector('[data-lane-fields]')).toHaveTextContent('Start · set here')
    })

    it('a refused edit goes back, and says so', async () => {
      answer = () => Promise.reject({ status: 400, data: { problems: [{ op: 0, message: 'No' }] } })
      draw()
      fireEvent.keyDown(name(FRONT), { key: 'Delete' })
      await waitFor(() => expect(notSaved).toHaveBeenCalledWith('Ballroom · Intensity up · Front', 'No'))
      expect(startOf(FRONT)).toBe(2_000)
    })

    it('Stretch all waits for the desk, from the cue chosen', async () => {
      let done = (_: unknown) => {}
      answer = () => new Promise((resolve) => (done = resolve))
      draw()
      fireEvent.click(screen.getByRole('button', { name: /^Stretch all to/ }))
      const input = screen.getByRole('textbox')
      fireEvent.change(input, { target: { value: '14' } })
      fireEvent.keyDown(input, { key: 'Enter' })
      await isSent(1)
      expect(ops()).toEqual([{ op: 'transitionStretch', cueId: 2, toMs: 14_000, entryId: 102, fromEntryId: 101 }])
      expect(screen.getByLabelText('Stretching')).toBeInTheDocument()
      await act(async () => done({ changed: [2], released: [], before: [], edited: [] }))
      await waitFor(() => expect(screen.queryByLabelText('Stretching')).toBeNull())
    })

    it('a shape goes at once to a cue with no lanes, and waits for the desk to work them out', async () => {
      let done = (_: unknown) => {}
      answer = () => new Promise((resolve) => (done = resolve))
      draw(makeCue({ transition: [] }))
      expect(screen.getByRole('button', { name: 'No timing of its own' })).toBeDisabled()
      fireEvent.click(screen.getByRole('button', { name: 'Colour last' }))
      await isSent(1)
      expect(ops()).toEqual([{ op: 'transitionShape', cueId: 2, shape: 'COLOUR_LAST' }])
      expect(screen.getByRole('button', { name: 'Out then in' })).toBeDisabled()
      await act(async () => done({ changed: [2], released: [], before: [], edited: [] }))
      await waitFor(() => expect(screen.getByRole('button', { name: 'Out then in' })).toBeEnabled())
    })

    it('a shape over lanes of the cue’s own asks first, as does taking them all away', async () => {
      draw()
      fireEvent.click(screen.getByRole('button', { name: 'Lead with position' }))
      expect(screen.getByRole('alertdialog')).toHaveTextContent(/lanes of its own, which this replaces/)
      fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))
      expect(sent).toHaveLength(0)
      fireEvent.click(screen.getByRole('button', { name: 'Lead with position' }))
      fireEvent.click(screen.getByRole('button', { name: 'Replace the lanes' }))
      await isSent(1)
      await waitFor(() => expect(screen.getByRole('button', { name: 'No timing of its own' })).toBeEnabled())
      fireEvent.click(screen.getByRole('button', { name: 'No timing of its own' }))
      fireEvent.click(screen.getByRole('button', { name: 'Clear the lanes' }))
      await isSent(2)
      expect(ops()).toEqual([
        { op: 'transitionShape', cueId: 2, shape: 'LEAD_WITH_POSITION' },
        { op: 'transitionClear', cueId: 2 },
      ])
      expect(bar(FRONT)).toHaveAttribute('data-lane-bar', 'inherits')
    })

    it.each([
      ['Lead with position', 'Replace the lanes'],
      ['No timing of its own', 'Clear the lanes'],
    ])('%s writes nothing where the show locks while it asks', (shape, confirm) => {
      const { again } = draw()
      fireEvent.click(screen.getByRole('button', { name: shape }))
      again({ readOnlyReason: 'The show is locked', onRequestUnlock: vi.fn() })
      fireEvent.click(screen.getByRole('button', { name: confirm }))
      expect(openUnlock).toHaveBeenCalledTimes(1)
      expect(sent).toHaveLength(0)
      expect(bar(FRONT)).toHaveAttribute('data-lane-bar', 'own')
    })

    it('Copy timing to… opens from this cue, and locked asks to unlock as a shape does', () => {
      const { unmount } = draw()
      fireEvent.click(screen.getByRole('button', { name: 'Copy timing to…' }))
      expect(openCopyTiming).toHaveBeenCalledWith({ projectId: 1, cues: [{ cueId: 2, name: 'Ballroom', cueNumber: null, stackId: 7 }] })
      unmount()
      draw(makeCue(), { readOnlyReason: 'The show is locked', onRequestUnlock: vi.fn() })
      fireEvent.click(screen.getByRole('button', { name: 'Copy timing to…' }))
      fireEvent.click(screen.getByRole('button', { name: 'Colour last' }))
      expect(openUnlock).toHaveBeenCalledTimes(2)
      expect(openCopyTiming).toHaveBeenCalledTimes(1)
    })

    it('locked, a drag, a key or a field asks to unlock and writes nothing', () => {
      const unlock = vi.fn()
      draw(makeCue(), { readOnlyReason: 'The show is locked', onRequestUnlock: unlock })
      press(bar(FRONT))
      move(bar(FRONT), 1_000)
      release(bar(FRONT))
      expect(openUnlock).toHaveBeenCalledTimes(1)
      expect(fireEvent.keyDown(name(FRONT), { key: 'ArrowRight' })).toBe(false)
      expect(openUnlock).toHaveBeenCalledTimes(2)
      fireEvent.click(document.querySelector('[data-lane-readout] button')!)
      expect(openUnlock).toHaveBeenLastCalledWith(unlock)
      expect(startOf(FRONT)).toBe(2_000)
      expect(screen.queryByRole('button', { name: /^Stretch all to/ })).toBeNull()
      expect(sent).toHaveLength(0)
    })

    it('on a phone a bar does not drag, and its fields are under it', () => {
      PHONE = true
      draw()
      press(bar(FRONT))
      move(bar(FRONT), 1_000)
      release(bar(FRONT))
      expect(startOf(FRONT)).toBe(2_000)
      expect(screen.getByRole('button', { name: /^Lane start/ })).toBeInTheDocument()
      expect(sent).toHaveLength(0)
    })

    it('warns of a follow before the last lane ends, and of too little dark to move in', () => {
      const read = transitionRead({ followMs: 6_000 })
      READ = { ...read, dark: [{ ...read.dark[0], tooQuick: true }] }
      draw()
      expect(screen.getAllByRole('status').map((w) => w.textContent)).toEqual([
        'The follow at 6s fires before the last lane ends.',
        'Spot 1 has too little time to move in the dark: the follow reaches Q3 first.',
      ])
      fireEvent.keyDown(name(FRONT), { key: 'ArrowLeft', shiftKey: true })
      expect(screen.getByText('Everything lands before the follow at 6s.')).toBeInTheDocument()
    })

    it('writes the time between heads, the order and the colour path', async () => {
      draw()
      fireEvent.click(name(COLOUR))
      type(/^Each head later by/, '0.4')
      await isSent(1)
      fireEvent.change(screen.getByLabelText('Lane order'), { target: { value: 'CENTRE_OUT' } })
      await isSent(2)
      fireEvent.change(screen.getByLabelText('Lane colour path'), { target: { value: 'SHORT' } })
      await isSent(3)
      const target = { type: 'fixture', key: 'hex-1' }
      expect(ops().map((op) => (op as { lanes: unknown[] }).lanes[0])).toEqual([
        { kind: 'COLOUR', target, perHeadMs: 400 },
        { kind: 'COLOUR', target, order: 'CENTRE_OUT' },
        { kind: 'COLOUR', target, colourPath: 'SHORT' },
      ])
    })

    it('offers an effect a start, a time and a curve, and nothing for its heads', async () => {
      READ = transitionReadWithFx()
      draw(makeCue({ transition: TRANSITION_FX_LANES }))
      fireEvent.click(lane('FX_IN|group|wash').querySelector('button')!)
      const fields = document.querySelector<HTMLElement>('[data-lane-fields]')!
      expect(fields).toHaveTextContent('FX in · Wave, Strobe')
      expect(fields).toHaveTextContent('Start · set here')
      expect(fields).toHaveTextContent('Curve · the cue')
      for (const refused of ['Each head later by', 'Order', 'Settings change', 'Colour path']) expect(fields).not.toHaveTextContent(refused)
    })

    it('offers a colour path on colours alone, and only orders a transition can take', () => {
      draw()
      fireEvent.click(name(FRONT))
      expect(screen.queryByLabelText('Lane colour path')).toBeNull()
      const orders = [...screen.getByLabelText<HTMLSelectElement>('Lane order').options].map((o) => o.value)
      expect(orders).toEqual(['NORMAL', 'REVERSE', 'CENTRE_OUT', 'CENTRE_IN', 'RANDOM', 'POSITIONAL'])
    })
  })
})
