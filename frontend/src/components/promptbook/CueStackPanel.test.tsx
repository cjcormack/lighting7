// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { FOLLOW_PAUSE_MS } from '@/components/runner/useFollowShow'
import type { ComponentProps } from 'react'

vi.mock('@/components/SpeedMasters', () => ({ SpeedMastersChip: () => null }))
vi.mock('@/hooks/useCueFade', () => ({ useCueFade: () => ({ fadeProgress: null, fadeRemainMs: null }) }))

import { CueStackPanel } from './CueStackPanel'

afterEach(cleanup)

const noop = () => {}
const base: ComponentProps<typeof CueStackPanel> = {
  rows: [],
  anchorByEntry: new Map(),
  anchorHintByEntry: new Map(),
  followByEntry: new Map(),
  entryRowByEntry: new Map(),
  statusOf: () => 'standby',
  warningsByEntry: new Map(),
  warnings: [],
  showWarnings: false,
  locked: true,
  placingEntryId: null,
  isExpanded: () => false,
  onToggleExpanded: noop,
  modeOf: () => null,
  onCueModeChange: noop,
  activeStackId: null,
  liveEntryId: null,
  nextEntryId: null,
  onCueClick: noop,
  onRemoveAnchor: noop,
  onWarningClick: noop,
  onSetStandby: noop,
  onEditCue: noop,
  onRenameCue: noop,
  onRenumberCue: noop,
  onRenoteCue: noop,
  goDisabled: false,
  showActive: true,
  stackName: 'Act 1',
  projectId: 1,
  coverPages: 0,
}

/** The rail carries the show's cues and nothing else (prompt-book navigation plan D11). */
describe('CueStackPanel · no scenery', () => {
  it('draws no On GO line and no scenery on a card, even for a cue that moves scenery', () => {
    const row = {
      type: 'cue' as const,
      cue: { entryId: 1, cueId: 1, label: 'Q1', name: 'Moon rise', fadeMs: null, fadeCurve: 'LINEAR', stackId: 1, stackName: 'Act 1' },
    }
    render(<CueStackPanel {...base} rows={[row]} />)
    expect(document.querySelector('[data-on-go]')).toBeNull()
    expect(document.querySelector('[data-card-scenery]')).toBeNull()
    expect(screen.queryByText(/On GO/)).toBeNull()
  })
})

describe('CueStackPanel · follow sequences', () => {
  const cue = (entryId: number, label: string) => ({
    type: 'cue' as const,
    cue: { entryId, cueId: entryId, label, name: label, fadeMs: null, fadeCurve: 'LINEAR', stackId: 1, stackName: 'Act 1' },
  })

  it('hangs a follower off the rail, in order, and leaves its head on the rail edge', () => {
    render(
      <CueStackPanel
        {...base}
        rows={[cue(1, 'Q1'), cue(2, 'Q2')]}
        followByEntry={new Map([[2, { headEntryId: 1, afterLabel: 'Q1', delayMs: 2000 }]])}
      />,
    )
    const entries = [...document.querySelectorAll('[data-rail-entry]')].map((e) => e.getAttribute('data-rail-entry'))
    expect(entries).toEqual(['1', '2'])
    const tail = document.querySelector('[data-follow-tail]')!
    expect(tail.querySelector('[data-rail-entry="2"]')).not.toBeNull()
    expect(tail.querySelector('[data-rail-entry="1"]')).toBeNull()
  })
})

describe('CueStackPanel · bookmark headings (D4)', () => {
  it('draws a sticky heading per bookmark row with its cue count, and a click goes to the bookmark', () => {
    const kitchen = { id: 7, kind: 'SCENE' as const, title: 'The Kitchen', label: 'I.2', page: 3, y: 0.2 }
    const onBookmarkClick = vi.fn()
    render(
      <CueStackPanel
        {...base}
        rows={[
          { type: 'bookmark', bookmark: kitchen, cueCount: 1 },
          { type: 'bookmark', bookmark: { ...kitchen, id: 8, title: 'Garden', label: null }, cueCount: 0 },
        ]}
        onBookmarkClick={onBookmarkClick}
      />,
    )
    const heading = document.querySelector<HTMLElement>('[data-rail-bookmark="7"]')!
    expect(heading.textContent).toBe('I.2 The Kitchen1 cue')
    expect(heading.className).toContain('sticky')
    expect(document.querySelector('[data-rail-bookmark="8"]')!.textContent).toBe('Gardenno cues')
    fireEvent.click(heading)
    expect(onBookmarkClick).toHaveBeenCalledWith(kitchen)
  })
})

/** The rail follows the show as the Show view's Table does (show-run-fixes plan D5). */
describe('CueStackPanel · follows the show', () => {
  const cue = (entryId: number, stackId = 1) => ({
    type: 'cue' as const,
    cue: {
      entryId,
      cueId: entryId,
      label: `Q${entryId}`,
      name: `Cue ${entryId}`,
      fadeMs: null,
      fadeCurve: 'LINEAR',
      stackId,
      stackName: `Act ${stackId}`,
    },
  })
  const heading = { type: 'bookmark' as const, bookmark: { id: 7, kind: 'SCENE' as const, title: 'Kitchen', label: null, page: 1, y: 0 }, cueCount: 2 }
  const rows = [heading, cue(1), cue(2), cue(3, 2)]

  interface Box {
    top: number
    height: number
  }
  /** The list 0..100; each card 36 high at [cardTop] unless [cardBox] says otherwise; the heading where [headingTop] puts it. */
  function stubRail(cardBox: (entryId: number) => Box, headingTop: number | null = null) {
    vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (this: Element) {
      const entry = this.getAttribute('data-rail-entry')
      let box: Box = { top: 0, height: 100 }
      if (entry != null) box = cardBox(Number(entry))
      else if (this.hasAttribute('data-rail-bookmark')) box = { top: headingTop ?? 500, height: 20 }
      const { top, height } = box
      return { top, bottom: top + height, left: 0, right: 100, width: 100, height, x: 0, y: top, toJSON: () => ({}) } as DOMRect
    })
    vi.spyOn(Element.prototype, 'clientHeight', 'get').mockReturnValue(100)
  }
  const at = (top: number): Box => ({ top, height: 36 })
  const list = () => document.querySelector('[data-rail-entry="1"]')!.closest('.overflow-y-auto') as HTMLElement

  beforeEach(() => {
    vi.spyOn(window, 'requestAnimationFrame').mockImplementation((cb) => {
      cb(0)
      return 0
    })
  })
  afterEach(() => {
    vi.restoreAllMocks()
    vi.useRealTimers()
  })

  it('centres the live card on mounting', () => {
    stubRail((entry) => at(entry === 2 ? 300 : 0))
    render(<CueStackPanel {...base} rows={rows} liveEntryId={2} />)
    expect(list().scrollTop).toBe(300 - 32)
  })

  it('a GO centres the live card when it has left the rail, and not while it is in view', () => {
    stubRail((entry) => at(entry === 3 ? 400 : entry * 20))
    const { rerender } = render(<CueStackPanel {...base} rows={rows} liveEntryId={1} />)
    list().scrollTop = 0
    rerender(<CueStackPanel {...base} rows={rows} liveEntryId={2} />)
    expect(list().scrollTop).toBe(0)
    rerender(<CueStackPanel {...base} rows={rows} liveEntryId={3} />)
    expect(list().scrollTop).toBe(400 - 32)
  })

  it('moving next out of view centres it', () => {
    stubRail((entry) => at(entry === 3 ? 400 : 0))
    const { rerender } = render(<CueStackPanel {...base} rows={rows} liveEntryId={1} nextEntryId={2} />)
    list().scrollTop = 0
    rerender(<CueStackPanel {...base} rows={rows} liveEntryId={1} nextEntryId={3} />)
    expect(list().scrollTop).toBe(400 - 32)
  })

  it('a wheel over the rail holds following off for the pause', () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    stubRail((entry) => at(entry === 1 ? 0 : 400))
    const { rerender } = render(<CueStackPanel {...base} rows={rows} liveEntryId={1} />)
    list().scrollTop = 0
    fireEvent.wheel(document.querySelector('[data-rail-entry="1"]')!)
    rerender(<CueStackPanel {...base} rows={rows} liveEntryId={2} />)
    expect(list().scrollTop).toBe(0)
    vi.setSystemTime(Date.now() + FOLLOW_PAUSE_MS + 1)
    rerender(<CueStackPanel {...base} rows={rows} liveEntryId={3} />)
    expect(list().scrollTop).toBe(400 - 32)
  })

  it('a card under the stuck heading is out of view, and is centred below it', () => {
    // The heading stuck over 0..20; Q2 at 10, half hidden beneath it.
    stubRail((entry) => at(entry === 2 ? 10 : 50), 0)
    const { rerender } = render(<CueStackPanel {...base} rows={rows} liveEntryId={1} />)
    list().scrollTop = 500
    rerender(<CueStackPanel {...base} rows={rows} liveEntryId={2} />)
    // The band is 20..100: Q2's top lands at 20 + (80 - 36) / 2.
    expect(list().scrollTop).toBe(500 + 10 - 20 - 22)
  })

  it('a heading lower in the rail hides nothing', () => {
    stubRail((entry) => at(entry === 2 ? 10 : 50), 60)
    const { rerender } = render(<CueStackPanel {...base} rows={rows} liveEntryId={1} />)
    list().scrollTop = 0
    rerender(<CueStackPanel {...base} rows={rows} liveEntryId={2} />)
    expect(list().scrollTop).toBe(0)
  })

  it('a card taller than the rail is brought to its top', () => {
    stubRail((entry) => (entry === 2 ? { top: 300, height: 150 } : at(0)))
    const { rerender } = render(<CueStackPanel {...base} rows={rows} liveEntryId={1} />)
    list().scrollTop = 0
    rerender(<CueStackPanel {...base} rows={rows} liveEntryId={2} />)
    expect(list().scrollTop).toBe(300)
  })

  it('a GO into another stack is a GO, not a new view: in view, nothing moves', () => {
    stubRail((entry) => at(entry * 20))
    const { rerender } = render(<CueStackPanel {...base} rows={rows} activeStackId={1} liveEntryId={2} />)
    list().scrollTop = 0
    rerender(<CueStackPanel {...base} rows={rows} activeStackId={2} liveEntryId={3} />)
    expect(list().scrollTop).toBe(0)
  })

  const stubScrollIntoView = () => vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(() => {})

  it('brings the card the margin glyph opened into view, again on a second tap', () => {
    const scrollIntoView = stubScrollIntoView()
    const { rerender } = render(<CueStackPanel {...base} rows={rows} />)
    rerender(<CueStackPanel {...base} rows={rows} openedCard={{ entryId: 2 }} />)
    expect(scrollIntoView).toHaveBeenCalledTimes(1)
    expect(scrollIntoView.mock.contexts[0]).toBe(document.querySelector('[data-rail-entry="2"]'))
    expect(scrollIntoView).toHaveBeenCalledWith({ block: 'nearest', behavior: 'smooth' })
    rerender(<CueStackPanel {...base} rows={rows} openedCard={{ entryId: 2 }} />)
    expect(scrollIntoView).toHaveBeenCalledTimes(2)
  })

  it('a rail mounted across the breakpoint centres the live card, not the last tap', () => {
    const scrollIntoView = stubScrollIntoView()
    stubRail((entry) => at(entry === 2 ? 300 : 0))
    render(<CueStackPanel {...base} rows={rows} liveEntryId={2} openedCard={{ entryId: 1 }} />)
    expect(scrollIntoView).not.toHaveBeenCalled()
    expect(list().scrollTop).toBe(300 - 32)
  })
})
