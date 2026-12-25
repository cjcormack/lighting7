// @vitest-environment jsdom
import { cueRow, markerRow } from '@/test/cueEntries'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import type { CueStack, CueStackCueEntry, CueStackCueRow, CueStackMarkerRow } from '@/api/cueStacksApi'
import type { ShowTimeActBoundary } from '@/api/showTimeApi'

/**
 * Characterisation suite written before session 2b (`desk-simplification-plan.md` §Session 2b,
 * phase 0). Nothing under `components/runner/` had a test. The two scroll effects are
 * pinned because 2b changes what feeds *both*: the active-cue effect gains a sibling fade cursor,
 * and the expansion effect stops being driven by a single scalar.
 */

const scrollIntoView = vi.fn()

// Rows must carry `data-entry-row` — that attribute is the selector both scroll effects query, so
// a probe without it would make them silently no-ops and every assertion here vacuous. Rows are
// entries, so the probe is keyed by entry id.
const rowProps = new Map<
  number,
  { isStandby?: boolean; isActive?: boolean; expanded?: boolean; locked?: boolean; onSetStandby?: () => void; onDuplicated?: (ids: number[]) => void }
>()
// The header's Move in dark chip reads the store; its words are `StackMovingChip.test.tsx`'s.
vi.mock('@/components/cues/StackMovingChip', () => ({
  StackMovingChip: ({ stackId }: { stackId: number }) => <span data-testid="moving-chip" data-stack={stackId} />,
}))
vi.mock('./CueCardEditor', () => ({
  CueCardEditor: (p: {
    cue: CueStackCueRow
    isStandby?: boolean
    isActive?: boolean
    expanded?: boolean
    locked?: boolean
    onSetStandby?: () => void
    onDuplicated?: (ids: number[]) => void
  }) => {
    rowProps.set(p.cue.entryId, {
      isStandby: p.isStandby,
      isActive: p.isActive,
      expanded: p.expanded,
      locked: p.locked,
      onSetStandby: p.onSetStandby,
      onDuplicated: p.onDuplicated,
    })
    return <div data-entry-row={p.cue.entryId} data-testid={`cue-${p.cue.id}`} />
  },
}))
vi.mock('./ShowMarkerRow', () => ({
  ShowMarkerRow: (p: { id: number; actStart?: boolean }) => (
    <div data-entry-row={p.id} data-testid={`marker-${p.id}`} data-act-start={p.actStart ? 'yes' : 'no'} />
  ),
}))
// The desk's timing map: each act's first entry per stack (show-time plan §4).
const showActs: { acts: ShowTimeActBoundary[] } = { acts: [] }
vi.mock('@/store/showTime', () => ({ useShowActs: () => showActs.acts }))

const timelineProps: { unsavedEntries?: ReadonlySet<number> } = {}
vi.mock('./StackTimeline', () => ({
  StackTimeline: (p: { unsavedEntries?: ReadonlySet<number> }) => {
    timelineProps.unsavedEntries = p.unsavedEntries
    return <div data-testid="timeline" />
  },
}))
vi.mock('./CueSheet', () => ({ CueSheet: () => <div data-testid="table" /> }))

import { StackDetail } from './StackDetail'
import { cuePaneOpenStore } from './CueEditorPane'
import { resetWindowIdentity } from '@/lib/windowIdentity'

/** A cue row of the stack, or — with `cueType: 'MARKER'` — a marker entry, its entry id `id + 100`. */
function cue(id: number, over?: Partial<CueStackCueRow>): CueStackCueRow
function cue(id: number, over: { cueType: 'MARKER'; name?: string }): CueStackMarkerRow
function cue(
  id: number,
  over: Partial<CueStackCueRow> | { cueType: 'MARKER'; name?: string } = {},
): CueStackCueEntry {
  if (over.cueType === 'MARKER') return markerRow(id + 100, over.name ?? `Q${id}`, { sortOrder: id })
  return cueRow(id, { name: `Q${id}`, sortOrder: id, fadeDurationMs: 1000, cueNumber: String(id), ...(over as Partial<CueStackCueRow>) })
}

const mkStack = (over: Partial<CueStack> = {}): CueStack => ({
  id: 10,
  name: 'Act 1',
  loop: false,
  sortOrder: 0,
  type: 'STACK',
  label: null,
  cues: [cue(1), cue(2), cue(3)],
  activeCueId: null,
  nextCueId: null,
  activeEntryId: null,
  nextEntryId: null,
  standbyEntryId: null,
  canEdit: true,
  canDelete: true,
  ...over,
})

/** Cursors are entries: a cue's entry in these fixtures is its id + 100. */
interface Props {
  stack?: CueStack
  activeEntryId?: number | null
  standbyEntryId?: number | null
  expandedEntryId?: number | null
  onSetStandby?: (cueId: number, entryId: number) => void
  locked?: boolean
  unlockedWarning?: boolean
  view?: 'cards' | 'list' | 'timeline'
  unsavedEntries?: ReadonlySet<number>
}

function view(p: Props = {}) {
  return (
    <MemoryRouter>
    <StackDetail
      stack={p.stack ?? mkStack()}
      projectId={1}
      activeEntryId={p.activeEntryId ?? null}
      standbyEntryId={p.standbyEntryId}
      isExpanded={(id) => id === (p.expandedEntryId ?? null)}
      onToggleExpanded={vi.fn()}
      openedEntryId={p.expandedEntryId ?? null}
      onSetStandby={p.onSetStandby}
      locked={p.locked}
      unlockedWarning={p.unlockedWarning}
      onRecordIntoStack={vi.fn()}
      onBack={vi.fn()}
      onAddMarker={vi.fn()}
      onMarkerRename={vi.fn()}
      onMarkerDelete={vi.fn()}
      view={p.view}
      unsavedEntries={p.unsavedEntries}
    />
    </MemoryRouter>
  )
}

beforeEach(() => {
  Element.prototype.scrollIntoView = scrollIntoView
  rowProps.clear()
  showActs.acts = []
})

afterEach(() => {
  cleanup()
  vi.clearAllMocks()
  vi.restoreAllMocks()
})

describe('StackDetail', () => {
  it('hands the Timeline the entries not saved yet, as it does the Table and the cards', () => {
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({ width: 1400 } as DOMRect)
    const unsavedEntries = new Set([102])
    render(view({ view: 'timeline', unsavedEntries }))
    expect(timelineProps.unsavedEntries).toBe(unsavedEntries)
  })

  it('renders standard cues as rows and markers as dividers', () => {
    render(view({ stack: mkStack({ cues: [cue(1), cue(2, { cueType: 'MARKER' })] }) }))
    expect(screen.getByTestId('cue-1')).toBeTruthy()
    // A marker row is keyed by its entry id — `2 + 100` in these fixtures.
    expect(screen.getByTestId('marker-102')).toBeTruthy()
  })

  describe('act dividers (show-time plan §4)', () => {
    const act2 = { stackId: 10, firstActEntryId: 102, title: 'Act 2', label: null }

    it('draws a divider before the act’s first entry, naming the act and what its next GO does', () => {
      showActs.acts = [act2, { stackId: 11, firstActEntryId: 101, title: 'Elsewhere' }]
      render(view())
      const divider = document.querySelector('[data-act-divider="Act 2"]')!
      expect(divider).toHaveTextContent('act starts — show time counts up from the next GO')
      expect(divider.compareDocumentPosition(screen.getByTestId('cue-2')) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      expect(screen.getByTestId('cue-1').compareDocumentPosition(divider) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      // Another stack's act draws nothing here.
      expect(document.querySelector('[data-act-divider="Elsewhere"]')).toBeNull()
    })

    it('folds into a stack marker of the same name just before it, so the stack draws one divider', () => {
      showActs.acts = [{ ...act2, firstActEntryId: 103 }]
      render(view({ stack: mkStack({ cues: [cue(1), cue(2, { cueType: 'MARKER', name: ' act  2 ' }), cue(3)] }) }))
      expect(document.querySelector('[data-act-divider]')).toBeNull()
      expect(screen.getByTestId('marker-102')).toHaveAttribute('data-act-start', 'yes')
    })

    it('keeps its own divider when the marker before the act says something else', () => {
      showActs.acts = [{ ...act2, firstActEntryId: 103 }]
      render(view({ stack: mkStack({ cues: [cue(1), cue(2, { cueType: 'MARKER', name: 'Beginners' }), cue(3)] }) }))
      expect(document.querySelector('[data-act-divider="Act 2"]')).not.toBeNull()
      expect(screen.getByTestId('marker-102')).toHaveAttribute('data-act-start', 'no')
    })
  })

  /** The list 0..100 and every card 36 high, each at [cardTop]; a centred card's top lands at 32. */
  function stubList(cardTop: (entryId: number) => number) {
    vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (this: Element) {
      const entry = this.getAttribute('data-entry-row')
      const top = entry == null ? 0 : cardTop(Number(entry))
      const height = entry == null ? 100 : 36
      return { top, bottom: top + height, left: 0, right: 100, width: 100, height, x: 0, y: top, toJSON: () => ({}) } as DOMRect
    })
    vi.spyOn(Element.prototype, 'clientHeight', 'get').mockImplementation(function (this: Element) {
      return this.hasAttribute('data-entry-row') ? 36 : 100
    })
  }
  const list = () => screen.getByTestId('cue-1').closest('.overflow-y-auto') as HTMLElement

  it('centres the live card on entering a running stack, within the list alone (venue-rig-fixes plan D10)', () => {
    stubList((entry) => (entry - 101) * 36)
    render(view({ activeEntryId: 102 }))
    expect(list().scrollTop).toBe(36 - 32)
    expect(scrollIntoView).not.toHaveBeenCalled()
  })

  it('a GO centres the live card only when it is outside the list', () => {
    // Q3's card below the list, every other card inside.
    stubList((entry) => (entry === 103 ? 400 : 0))
    const { rerender } = render(view({ activeEntryId: 101 }))
    list().scrollTop = 0
    rerender(view({ activeEntryId: 102 }))
    expect(list().scrollTop).toBe(0)
    rerender(view({ activeEntryId: 103 }))
    expect(list().scrollTop).toBe(400 - 32)
  })

  it('brings Duplicate’s first copy into view once the refetch draws it, and opens nothing (D12)', () => {
    stubList((entry) => (entry === 104 ? 500 : 0))
    const { rerender } = render(view())
    act(() => rowProps.get(101)!.onDuplicated!([104, 105]))
    expect(list().scrollTop).toBe(0)
    rerender(view({ stack: mkStack({ cues: [cue(1), cue(2), cue(3), cue(4), cue(5)] }) }))
    expect(list().scrollTop).toBe(500 - 32)
    expect(rowProps.get(104)?.expanded).toBe(false)
  })

  it('does not scroll when no cue is active', () => {
    render(view())
    expect(scrollIntoView).not.toHaveBeenCalled()
  })

  it('scrolls an expanded card into view, smoothly', () => {
    // Two effects with deliberately different behaviour: the marker jumps (`nearest`), an operator
    // opening a card gets a smooth scroll. 2b must not collapse them into one.
    render(view({ expandedEntryId: 103 }))
    expect(scrollIntoView).toHaveBeenCalledWith({ block: 'nearest', behavior: 'smooth' })
  })

  it('re-scrolls when a different card is expanded', () => {
    const { rerender } = render(view({ expandedEntryId: 101 }))
    scrollIntoView.mockClear()
    rerender(view({ expandedEntryId: 103 }))
    expect(scrollIntoView).toHaveBeenCalledWith({ block: 'nearest', behavior: 'smooth' })
  })

  it('does not scroll when a card is collapsed', () => {
    const { rerender } = render(view({ expandedEntryId: 101 }))
    scrollIntoView.mockClear()
    rerender(view({ expandedEntryId: null }))
    expect(scrollIntoView).not.toHaveBeenCalled()
  })

  it('marks the active and expanded cue on the row', () => {
    render(view({ activeEntryId: 102, expandedEntryId: 103 }))
    expect(rowProps.get(102)?.isActive).toBe(true)
    expect(rowProps.get(103)?.expanded).toBe(true)
    expect(rowProps.get(101)?.isActive).toBe(false)
  })

  it('offers the edit affordances while unlocked', () => {
    render(view())
    expect(screen.getByLabelText(/Record the programmer into/)).toBeTruthy()
    expect(screen.getByLabelText('Add separator')).toBeTruthy()
    // The stack's settings — its set — from inside the stack, as the stack list's menu offers them.
    expect(screen.getByLabelText('Stack settings…')).toBeTruthy()
  })

  it('withholds them while locked', () => {
    // Hidden rather than disabled: a row of greyed-out buttons reads as breakage, absence reads as
    // "not now". Recording a cue and adding a separator both change the show.
    render(view({ locked: true }))
    expect(screen.queryByLabelText(/Record the programmer into/)).toBeNull()
    expect(screen.queryByLabelText('Add separator')).toBeNull()
    expect(screen.queryByLabelText('Stack settings…')).toBeNull()
  })

  it('draws what the stack moves in the dark in its header, locked or not — a read-out', () => {
    render(view({ locked: true }))
    expect(screen.getByTestId('moving-chip')).toHaveAttribute('data-stack', '10')
  })

  it('passes the lock down to every row', () => {
    // The rows are where dragging is actually disabled — via dnd-kit's own `disabled`, so a drag is
    // impossible rather than merely discouraged.
    render(view({ locked: true }))
    expect(rowProps.get(101)?.locked).toBe(true)
  })

  it('withholds the out-of-order fix while locked', () => {
    // "Fix Order" re-sorts a whole stack in one press — the single most show-changing thing on this
    // surface, and it used to sit in a banner that appears on its own.
    const jumbled = mkStack({
      cues: [cue(1, { cueNumber: '3' }), cue(2, { cueNumber: '2' }), cue(3, { cueNumber: '1' })],
    })
    render(view({ stack: jumbled }))
    expect(screen.getByText('Cue numbers are out of order.')).toBeTruthy()

    cleanup()
    render(view({ stack: jumbled, locked: true }))
    expect(screen.queryByText('Cue numbers are out of order.')).toBeNull()
  })

  it('washes its navigation row with the rest of the chrome band', () => {
    const { container } = render(view({ unlockedWarning: true }))
    expect(container.querySelector('.bg-amber-400\\/15')).toBeTruthy()
  })

  it('leaves the navigation row plain by default', () => {
    const { container } = render(view())
    expect(container.querySelector('.bg-amber-400\\/15')).toBeNull()
  })

  it('forwards a standby cue to the row when it is given one', () => {
    // The prop works; nothing currently passes it. See the companion assertion in
    // ShowView.test.tsx — 2b is what finally wires it through.
    render(view({ standbyEntryId: 103 }))
    expect(rowProps.get(103)?.isStandby).toBe(true)
    expect(rowProps.get(101)?.isStandby).toBe(false)
  })

  it('keys a cue twice in one stack by entry: live, expanded and armed per place', () => {
    // Cue 5 sits at entries 105 and 205 of one stack (cue model plan D7).
    const twice = mkStack({ cues: [cue(5), cue(6), cue(5, { entryId: 205, cueNumber: '9' })] })
    const onSetStandby = vi.fn()
    render(view({ stack: twice, activeEntryId: 205, expandedEntryId: 105, onSetStandby }))
    expect(rowProps.get(205)?.isActive).toBe(true)
    expect(rowProps.get(105)?.isActive).toBe(false)
    expect(rowProps.get(105)?.expanded).toBe(true)
    expect(rowProps.get(205)?.expanded).toBe(false)
    // Arming the first place names its entry, though the cue is live at the other.
    rowProps.get(105)?.onSetStandby?.()
    expect(onSetStandby).toHaveBeenCalledWith(5, 105)
  })
})

describe('the Timeline from 1100 px (C6)', () => {
  /** The stack's content box, as the width hook measures it on mount. */
  function atWidth(width: number) {
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({ width, height: 600 } as DOMRect)
  }

  afterEach(() => vi.restoreAllMocks())

  it('offers three views, and draws the Timeline, where the stack is 1100 px wide', () => {
    atWidth(1100)
    render(view({ view: 'timeline' }))
    expect(screen.getByRole('link', { name: 'Cards' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Table' })).toBeTruthy()
    expect(screen.getByLabelText('Timeline').getAttribute('aria-current')).toBe('page')
    expect(screen.getByTestId('timeline')).toBeTruthy()
  })

  it('hides the Timeline below 1100 px, and a linked or remembered one draws as the Table', () => {
    atWidth(1099)
    render(view({ view: 'timeline' }))
    expect(screen.queryByLabelText('Timeline')).toBeNull()
    expect(screen.getByLabelText('Table').getAttribute('aria-current')).toBe('page')
    expect(screen.getByTestId('table')).toBeTruthy()
    expect(screen.queryByTestId('timeline')).toBeNull()
  })

  it('keeps the Table and the cards as they were at any width', () => {
    atWidth(800)
    render(view({ view: 'list' }))
    expect(screen.getByTestId('table')).toBeTruthy()
    expect(screen.queryByLabelText('Timeline')).toBeNull()
  })
})

describe('the Editor toggle (show-view-fixes plan D3)', () => {
  beforeEach(() => {
    sessionStorage.clear()
    cuePaneOpenStore.reset()
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({ width: 1100, height: 600 } as DOMRect)
  })
  afterEach(() => vi.restoreAllMocks())

  it('is drawn on the Table and the Timeline, pressed in a window that never chose, and not on Cards', () => {
    const { unmount } = render(view({ view: 'list' }))
    expect(screen.getByRole('button', { name: 'Editor' }).getAttribute('aria-pressed')).toBe('true')
    unmount()
    const timeline = render(view({ view: 'timeline' }))
    expect(screen.getByRole('button', { name: 'Editor' })).toBeTruthy()
    timeline.unmount()
    render(view({ view: 'cards' }))
    expect(screen.queryByRole('button', { name: 'Editor' })).toBeNull()
  })

  it('switches this window’s pane, locked or not, and keeps the choice in the window', () => {
    render(view({ view: 'list', locked: true }))
    const toggle = screen.getByRole('button', { name: 'Editor' })
    fireEvent.click(toggle)
    expect(toggle.getAttribute('aria-pressed')).toBe('false')
    expect(sessionStorage.getItem('cueSheet.paneOpen')).toBe('false')
    fireEvent.click(toggle)
    expect(cuePaneOpenStore.getSnapshot()).toBe(true)
  })

  it('keeps a named window’s choice across a relaunch under that name (hall-notes D13)', () => {
    /** A fresh tab launched from the tray: no session storage, no cached identity or store. */
    const launch = (url: string) => {
      sessionStorage.clear()
      resetWindowIdentity()
      cuePaneOpenStore.reset()
      window.history.replaceState(null, '', url)
    }
    try {
      launch('/?window=Screen%202')
      const first = render(view({ view: 'list' }))
      fireEvent.click(screen.getByRole('button', { name: 'Editor' }))
      first.unmount()

      launch('/?window=Screen%202')
      const again = render(view({ view: 'list' }))
      expect(screen.getByRole('button', { name: 'Editor' }).getAttribute('aria-pressed')).toBe('false')
      again.unmount()

      // Another screen has its own.
      launch('/?window=Screen%201')
      render(view({ view: 'list' }))
      expect(screen.getByRole('button', { name: 'Editor' }).getAttribute('aria-pressed')).toBe('true')
    } finally {
      localStorage.clear()
      launch('/')
    }
  })
})
