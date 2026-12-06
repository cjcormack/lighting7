// @vitest-environment jsdom
import { Provider } from 'react-redux'
import { DndContext } from '@dnd-kit/core'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, renderHook, screen, within } from '@testing-library/react'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

import { store } from '@/store'
import type { BuskBank } from '@/api/buskApi'
import type { CueStack } from '@/api/cueStacksApi'
import {
  highlightRunningCards,
  resetStackPadHighlight,
  useRunningCardsHighlight,
  useStackPadHighlight,
} from '@/lib/buskHighlight'
import {
  resetRunningPanel,
  setBuskShowsRunningBank,
  setRunningPanelDrawable,
  useRunningRevealRequest,
} from '@/lib/runningPanel'
import { BuskEditContext } from './BuskEditProvider'
import { RunningBank, revealStackOnPage } from './RunningBank'
import type { RunningControls } from './RunningStrip'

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

const live = (s: CueStack): CueStack => ({ ...s, activeCueId: s.id * 100 + 2, activeEntryId: s.id * 10 + 2 })

const act2 = live(stack(1, 'Act 2'))
const act1 = live(stack(2, 'Act 1'))
const chase = live(stack(7, 'Chase A', { inRunningOrder: false }))
const storm = live(stack(8, 'Storm', { inRunningOrder: false }))
const idle = stack(9, 'Idle', { inRunningOrder: false })

function runningBank(offPageOnly: boolean): BuskBank {
  return { id: 5, uuid: 'b5', name: 'Running', solo: false, flow: 'WRAP', kind: 'RUNNING', offPageOnly, pads: [] }
}

function draw({
  stacks = [act2, act1, chase, storm, idle],
  offPageOnly = true,
  onPage = [] as number[],
  editing = false,
}: { stacks?: CueStack[]; offPageOnly?: boolean; onPage?: number[]; editing?: boolean } = {}) {
  const running: RunningControls = {
    stacks,
    playheadStackId: 1,
    onGo: vi.fn(),
    onBack: vi.fn(),
    onRelease: vi.fn(),
    onShowView: vi.fn(),
  }
  const view = render(
    <Provider store={store}>
      <DndContext>
        <BuskEditContext.Provider value={{ editing, source: null, target: null, foreign: false, commit: () => {} }}>
          <RunningBank
            bank={runningBank(offPageOnly)}
            at={{ row: 0, column: 0, bank: 0 }}
            onPageStackIds={new Set(onPage)}
            running={running}
          />
        </BuskEditContext.Provider>
      </DndContext>
    </Provider>,
  )
  return { ...view, running }
}

const cardIds = (container: HTMLElement) =>
  [...container.querySelectorAll('[data-running-stack]')].map((el) => Number(el.getAttribute('data-running-stack')))

afterEach(() => {
  cleanup()
  resetStackPadHighlight()
  resetRunningPanel()
})

describe('a Running bank', () => {
  it('shows the live stacks in the strip’s order: busk stacks, a show stack off the playhead, the playhead', () => {
    const { container } = draw({ offPageOnly: false })
    expect(cardIds(container)).toEqual([7, 8, 2, 1])
  })

  it('leaves out the stacks with a pad on the page and counts them in its header', () => {
    const { container } = draw({ onPage: [7, 9] })
    expect(cardIds(container)).toEqual([8, 2, 1])
    // The idle stack has a pad but is not running, so it is not counted.
    expect(screen.getByRole('button', { name: '1 on this page' })).toBeTruthy()
  })

  it('shows every live stack and counts nothing with the filter off', () => {
    const { container } = draw({ offPageOnly: false, onPage: [7, 9] })
    expect(cardIds(container)).toEqual([7, 8, 2, 1])
    expect(screen.queryByText(/on this page/)).toBeNull()
  })

  it('highlights the counted stacks’ pads when the count is tapped', () => {
    draw({ onPage: [7, 8] })
    const seven = renderHook(() => useStackPadHighlight(7))
    const eight = renderHook(() => useStackPadHighlight(8))
    const one = renderHook(() => useStackPadHighlight(1))
    act(() => fireEvent.click(screen.getByRole('button', { name: '2 on this page' })))
    expect([seven.result.current != null, eight.result.current != null, one.result.current]).toEqual([
      true,
      true,
      null,
    ])
  })

  it('says Nothing running at the card’s height when nothing runs', () => {
    const { container } = draw({ stacks: [idle] })
    const placeholder = container.querySelector('[data-running-placeholder]')!
    expect(placeholder.textContent).toContain('Nothing running')
    expect(placeholder.className).toContain('h-[148px]')
    expect(cardIds(container)).toEqual([])
  })

  it('says Nothing else running and the count when everything running has a pad here', () => {
    const { container } = draw({ stacks: [chase, idle], onPage: [7] })
    const placeholder = container.querySelector<HTMLElement>('[data-running-placeholder]')!
    expect(placeholder.textContent).toContain('Nothing else running')
    expect(within(placeholder).getByRole('button', { name: '1 on this page' })).toBeTruthy()
  })

  it('keeps one body height with cards, with none and while editing', () => {
    const heights: string[] = []
    for (const opts of [{}, { stacks: [idle] }, { editing: true }]) {
      const { container } = draw(opts)
      heights.push(container.querySelector('[data-running-body]')!.className)
      cleanup()
    }
    expect(new Set(heights)).toEqual(new Set(['h-[160px]']))
  })

  it('scrolls its one row sideways, never wrapping', () => {
    const { container } = draw()
    const scroller = container.querySelector('[data-running-stack]')!.parentElement!
    expect(scroller.className).toContain('overflow-x-auto')
    expect(scroller.className).not.toContain('flex-wrap')
  })

  it('sends a card’s buttons for its own stack', () => {
    const { container, running } = draw()
    const card = container.querySelector<HTMLElement>('[data-running-stack="8"]')!
    fireEvent.click(within(card).getByRole('button', { name: /Release/ }))
    expect(running.onRelease).toHaveBeenCalledWith(8)
  })

  it('rings itself when the held-by line finds no card in it, afresh on each tap', () => {
    const { container } = draw()
    expect(container.querySelector('[data-busk-highlight]')).toBeNull()
    act(() => highlightRunningCards())
    const first = container.querySelector('[data-running-bank] [data-busk-highlight]')
    expect(first).toBeTruthy()
    act(() => highlightRunningCards())
    expect(container.querySelector('[data-busk-highlight]')).not.toBe(first)
  })

  it('draws no live cards while editing, and offers the off-page switch in Solo’s place', () => {
    const { container } = draw({ editing: true })
    expect(cardIds(container)).toEqual([])
    expect(container.querySelector('[data-running-placeholder]')!.textContent).toContain(
      'Live stacks appear here when you finish editing.',
    )
    const toggle = screen.getByRole('switch', { name: /Only stacks off this page/ })
    expect(toggle.getAttribute('aria-checked')).toBe('true')
    expect(screen.queryByRole('switch', { name: /Solo/ })).toBeNull()
    expect(screen.getByLabelText('Bank name')).toBeTruthy()
    expect(screen.getByLabelText('Reorder Running')).toBeTruthy()
  })
})

describe('a cue pad’s held-by line', () => {
  function page(html: string): HTMLElement {
    const root = document.createElement('div')
    root.innerHTML = html
    document.body.appendChild(root)
    for (const el of root.querySelectorAll<HTMLElement>('*')) el.scrollIntoView = vi.fn()
    return root
  }

  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('goes to the stack’s card in a Running bank on the page first', () => {
    const root = page(
      '<div data-running-bank><div data-running-stack="7"></div></div><div data-busk-stack-pad="7"></div>',
    )
    expect(revealStackOnPage(root, 7)).toBe('card')
    expect(root.querySelector<HTMLElement>('[data-running-stack="7"]')!.scrollIntoView).toHaveBeenCalled()
  })

  it('else goes to the stack’s own pad, and highlights it', () => {
    const root = page('<div data-running-bank></div><div data-busk-stack-pad="7"></div>')
    const highlighted = renderHook(() => useStackPadHighlight(7))
    act(() => {
      expect(revealStackOnPage(root, 7)).toBe('pad')
    })
    expect(root.querySelector<HTMLElement>('[data-busk-stack-pad="7"]')!.scrollIntoView).toHaveBeenCalled()
    expect(highlighted.result.current).not.toBeNull()
  })

  it('else asks for the Running overview panel at the card', () => {
    const root = page('<div data-busk-stack-pad="8"></div>')
    const request = renderHook(() => useRunningRevealRequest())
    act(() => {
      expect(revealStackOnPage(root, 7)).toBe('panel')
    })
    expect(request.result.current?.stackId).toBe(7)
  })

  it('finds the card in the strip a chromeless busk view draws in the panel’s place', () => {
    setRunningPanelDrawable(false)
    const root = page('<div data-running-cards><div data-running-stack="7"></div></div>')
    expect(revealStackOnPage(root, 7)).toBe('card')
  })

  it('rings the page’s running cards, asking nothing of a panel that cannot answer, when no card or pad is there', () => {
    const request = renderHook(() => useRunningRevealRequest())
    const ring = renderHook(() => useRunningCardsHighlight())
    for (const shut of [() => setBuskShowsRunningBank(true), () => setRunningPanelDrawable(false)]) {
      resetRunningPanel()
      shut()
      const root = page('<div data-running-bank data-running-cards></div><div data-busk-stack-pad="8"></div>')
      act(() => {
        expect(revealStackOnPage(root, 7)).toBe('cards')
      })
      expect(root.querySelector<HTMLElement>('[data-running-cards]')!.scrollIntoView).toHaveBeenCalled()
      expect(ring.result.current).not.toBeNull()
      expect(request.result.current).toBeNull()
    }
  })
})
