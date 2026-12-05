// @vitest-environment jsdom
import { Provider } from 'react-redux'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, within } from '@testing-library/react'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

import { store } from '@/store'
import { applyServerRunState } from '@/store/runnerSlice'
import type { CueStack } from '@/api/cueStacksApi'
import { RunningStripView, revealRunningCard, runningStacks } from './RunningStrip'
import { stackHoldingCue } from './stackPad'

const row = (entryId: number, id: number, cueNumber: string, name: string) =>
  ({ entryId, id, cueType: 'STANDARD', cueNumber, name, fadeDurationMs: 0 }) as unknown as CueStack['cues'][number]

function stack(id: number, name: string, over: Partial<CueStack> = {}): CueStack {
  return {
    id,
    name,
    loop: false,
    sortOrder: id,
    type: 'STACK',
    label: null,
    cues: [row(id * 10 + 1, id * 100 + 1, '1', 'One'), row(id * 10 + 2, id * 100 + 2, '2', 'Two')],
    activeCueId: null,
    activeEntryId: null,
    nextCueId: null,
    nextEntryId: null,
    standbyEntryId: null,
    canEdit: true,
    canDelete: true,
    inRunningOrder: true,
    releaseAtEnd: false,
    ...over,
  } as CueStack
}

const live = (s: CueStack): CueStack => ({
  ...s,
  activeCueId: s.id * 100 + 2,
  activeEntryId: s.id * 10 + 2,
})

const act2 = live(stack(1, 'Act 2'))
const chase = live(stack(7, 'Chase A', { inRunningOrder: false, loop: true, overShow: 'REPLACES' }))
const storm = live(stack(8, 'Storm', { inRunningOrder: false, releaseAtEnd: true }))
const idle = stack(9, 'Idle', { inRunningOrder: false })

function draw(stacks: CueStack[], playheadStackId: number | null = 1) {
  const handlers = { onGo: vi.fn(), onBack: vi.fn(), onRelease: vi.fn(), onShowView: vi.fn() }
  const view = render(
    <Provider store={store}>
      <RunningStripView stacks={stacks} playheadStackId={playheadStackId} {...handlers} />
    </Provider>,
  )
  return { ...view, ...handlers }
}

const card = (container: HTMLElement, stackId: number) =>
  container.querySelector<HTMLElement>(`[data-running-stack="${stackId}"]`)!

afterEach(cleanup)

describe('the Running strip', () => {
  it('lists every live stack, busk stacks before the playhead, and leaves a stopped one out', () => {
    const { container } = draw([act2, chase, idle, storm])
    const ids = [...container.querySelectorAll('[data-running-stack]')].map((el) => el.getAttribute('data-running-stack'))
    expect(ids).toEqual(['7', '8', '1'])
  })

  it('puts a show stack still on off the playhead between the busk stacks and the playhead', () => {
    const act1 = live(stack(2, 'Act 1'))
    expect(runningStacks([act1, act2, chase], 1).map((s) => s.name)).toEqual(['Chase A', 'Act 1', 'Act 2'])
  })

  it('sends a card’s GO, Back and Release for its own stack', () => {
    const { container, onGo, onBack, onRelease } = draw([act2, chase, storm])
    const c = within(card(container, 8))
    fireEvent.click(c.getByRole('button', { name: /GO/ }))
    fireEvent.click(c.getByRole('button', { name: /Back/ }))
    fireEvent.click(c.getByRole('button', { name: /Release/ }))
    expect(onGo).toHaveBeenCalledWith(8)
    expect(onBack).toHaveBeenCalledWith(8)
    expect(onRelease).toHaveBeenCalledWith(8)
  })

  it('gives the playhead’s card no transport, only a link to the Show view', () => {
    const { container, onShowView } = draw([act2, chase])
    const c = within(card(container, 1))
    expect(c.queryByRole('button', { name: /GO/ })).toBeNull()
    expect(c.queryByRole('button', { name: /Release/ })).toBeNull()
    expect(c.getByText('playhead')).toBeTruthy()
    fireEvent.click(c.getByRole('button', { name: 'Show view' }))
    expect(onShowView).toHaveBeenCalled()
  })

  it('reads each card from its stack: live cue and place, what comes next, and its settings', () => {
    const { container } = draw([act2, chase, storm])
    const c = within(card(container, 7))
    expect(c.getByText('Q2 Two')).toBeTruthy()
    expect(c.getByText('· 2 / 2')).toBeTruthy()
    expect(c.getByText('loop')).toBeTruthy()
    expect(c.getByText('replaces')).toBeTruthy()
    const s = within(card(container, 8))
    expect(s.getByText('→ release')).toBeTruthy()
    expect(s.getByText('release at end')).toBeTruthy()
    expect(s.getByText('adds')).toBeTruthy()
    // A show stack's over-the-show setting is a busk stack's alone.
    expect(within(card(container, 1)).queryByText('adds')).toBeNull()
  })

  it('draws nothing while nothing runs', () => {
    const { container } = draw([{ ...act2, activeCueId: null, activeEntryId: null }, idle])
    expect(container.querySelector('[data-running-strip]')).toBeNull()
  })

  it('scrolls a stack’s card into view when asked, and says when it has none', () => {
    const { container } = draw([act2, chase])
    const scroll = vi.fn()
    card(container, 7).scrollIntoView = scroll
    expect(revealRunningCard(container, 7)).toBe(true)
    expect(scroll).toHaveBeenCalled()
    expect(revealRunningCard(container, 9)).toBe(false)
  })
})

/** A card keeps one height, so its rows are the same in every state. */
describe('a Running card’s rows', () => {
  let now = 100_000
  afterEach(() => vi.restoreAllMocks())

  const slow = (s: CueStack, fadeMs = 4000): CueStack => ({
    ...s,
    cues: s.cues.map((c) => ({ ...c, fadeDurationMs: fadeMs }) as CueStack['cues'][number]),
  })
  const frame = (stackId: number, o: { fadeMs: number; auto: boolean; delayMs?: number }) =>
    act(() =>
      void store.dispatch(
        applyServerRunState({
          projectId: 1, stackId, activeCueId: stackId * 100 + 2, activeEntryId: stackId * 10 + 2, nextCueId: null,
          nextEntryId: null, standbyEntryId: null, nextIsArmed: false, transition: true, fadeDurationMs: o.fadeMs,
          fadeElapsedMs: 0, autoAdvance: o.auto, autoAdvanceDelayMs: o.auto ? (o.delayMs ?? 2000) : null,
        }),
      ),
    )
  const rows = (el: HTMLElement) => [...el.children].map((c) => c.tagName)
  const time = (el: HTMLElement) => el.querySelector<HTMLElement>('[data-run-time]')

  it('draws six rows, fading, counting or holding, with the time in its slot on the bar’s row', () => {
    vi.spyOn(performance, 'now').mockImplementation(() => now)
    const fading = live(stack(21, 'Fading'))
    const counting = live(stack(22, 'Counting'))
    const holding = live(stack(23, 'Holding'))
    frame(21, { fadeMs: 4000, auto: false })
    frame(22, { fadeMs: 0, auto: true })
    now += 800
    const { container } = draw([slow(fading), counting, holding], null)

    const cards = [21, 22, 23].map((id) => card(container, id))
    for (const c of cards) {
      expect(c.className).toContain('h-[148px]')
      expect(rows(c)).toEqual(rows(cards[0]))
      expect(c.children).toHaveLength(6)
      expect(time(c)?.parentElement?.hasAttribute('data-run-row')).toBe(true)
      expect(time(c)?.className).toContain('tabular-nums')
    }
    expect(time(cards[0])?.textContent).toBe('3.2 s')
    expect(time(cards[1])?.textContent).toBe('next 1.2 s')
    expect(time(cards[2])?.textContent).toBe('')
  })

  it('shortens a long fade or follow to fit the time slot', () => {
    vi.spyOn(performance, 'now').mockImplementation(() => now)
    const fading = live(stack(24, 'Long fade'))
    const counting = live(stack(25, 'Long follow'))
    const minutes = live(stack(26, 'Minutes'))
    frame(24, { fadeMs: 20_000, auto: false })
    frame(25, { fadeMs: 0, auto: true, delayMs: 12_800 })
    frame(26, { fadeMs: 0, auto: true, delayMs: 124_200 })
    now += 800
    const { container } = draw([slow(fading, 20_000), counting, minutes], null)
    expect(time(card(container, 24))?.textContent).toBe('19 s')
    expect(time(card(container, 25))?.textContent).toBe('next 12 s')
    expect(time(card(container, 26))?.textContent).toBe('next 2:03')
  })

  it('keeps the settings on one line that clips rather than wraps', () => {
    const { container } = draw([chase, storm])
    for (const id of [7, 8]) {
      const settings = card(container, id).querySelector<HTMLElement>('[data-run-settings]')!
      expect(settings.className).not.toContain('flex-wrap')
      expect(settings.className).toContain('overflow-hidden')
    }
  })

  it('gives the playhead’s card the same rows, *playhead* among its settings and *Show view* as its transport', () => {
    const { container } = draw([act2, chase])
    const playhead = card(container, 1)
    expect(rows(playhead)).toEqual(rows(card(container, 7)))
    expect(playhead.className).toContain('h-[148px]')
    expect(within(playhead.querySelector<HTMLElement>('[data-run-settings]')!).getByText('playhead')).toBeTruthy()
    const transport = playhead.lastElementChild as HTMLElement
    expect(within(transport).getByRole('button', { name: 'Show view' })).toBeTruthy()
  })
})

describe('stackHoldingCue', () => {
  it('finds the running stack whose live cue a pad names, with its place', () => {
    const held = stackHoldingCue([idle, act2, chase], 702)
    expect(held?.stack.name).toBe('Chase A')
    expect([held?.index, held?.count]).toEqual([1, 2])
    expect(stackHoldingCue([idle, chase], 701)).toBeNull()
  })

  it('names a busk stack before the playhead when both hold the cue', () => {
    const show = { ...act2, activeCueId: 702 }
    expect(stackHoldingCue([show, chase], 702)?.stack.name).toBe('Chase A')
  })
})
