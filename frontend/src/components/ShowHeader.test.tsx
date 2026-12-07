// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'

vi.mock('./SaveStatusIndicator', () => ({ SaveStatusIndicator: () => null }))
vi.mock('./effects/ArmedChip', () => ({ ArmedChip: () => <div data-testid="armed" /> }))
vi.mock('./check/CheckChip', () => ({ CheckChip: () => null }))
vi.mock('./GrandMasterOverviewPanel', () => ({ GrandMasterImmersiveChip: () => <div data-testid="grand-master" /> }))
vi.mock('./venue/VenueHeldChip', () => ({ VenueHeldChip: () => null }))
vi.mock('./rigSafety/RigSafetyBanner', () => ({ RigSafetyImmersiveChip: () => null }))
vi.mock('./ShowTimeChip', () => ({
  ShowTimeChip: ({ className }: { className?: string }) => <div data-testid="show-time" className={className} />,
}))
const desk = { connected: true }
vi.mock('@/store/status', () => ({ useIsDeskConnected: () => desk.connected }))
const venue = { isVenue: false }
vi.mock('@/store/venues', () => ({ useVenueMode: () => ({ isVenue: venue.isVenue, canEdit: venue.isVenue }) }))
vi.mock('@/store/projects', () => ({
  useProjectListQuery: () => ({ data: [{ id: 1, name: 'Hamlet', isCurrent: true, kind: venue.isVenue ? 'VENUE' : 'SHOW' }] }),
}))
const media = { desktop: true }
vi.mock('@/hooks/useMediaQuery', () => ({
  useMediaQuery: () => media.desktop,
  MD_BREAKPOINT: '(min-width: 768px)',
  SM_BREAKPOINT: '(min-width: 640px)',
}))

import { ShowHeader } from './ShowHeader'
import { MobileDrawerContext } from './mobileDrawerContext'
import { PhoneChromeContext } from './phone/phoneChromeContext'
import { isImmersive, resetImmersiveStore, setImmersive } from '@/lib/immersive'
import type { ShowView } from './ViewSwitcher'

/**
 * The amber wash is the lock's loudest signal, and it moved here from the Prompt Book's own toolbar
 * in session 2b so both lock-bearing views give it in the same place.
 */
function draw(over: Partial<React.ComponentProps<typeof ShowHeader>> = {}) {
  return render(
    <MemoryRouter>
      <ShowHeader
        view="show"
        projectId={1}
        projectName="Hamlet"
        isShowActive
        canStart={false}
        onStart={vi.fn()}
        onStop={vi.fn()}
        {...over}
      />
    </MemoryRouter>,
  )
}

const root = (c: HTMLElement) => c.firstElementChild!.className
const VIEWS: ShowView[] = ['programmer', 'show', 'prompt-book', 'busk']

beforeEach(() => {
  desk.connected = true
  media.desktop = true
  venue.isVenue = false
})

afterEach(() => {
  cleanup()
  resetImmersiveStore()
  window.sessionStorage.clear()
})

describe('ShowHeader', () => {
  it('drops the view switcher in a venue, whose one live view is the Programmer', () => {
    // Venue plan §4: Show, Prompt Book and Busk are a show's, so a switcher would offer nothing.
    draw({ view: 'programmer' })
    expect(screen.getByRole('link', { name: /Busk/ })).toBeTruthy()
    cleanup()
    venue.isVenue = true
    draw({ view: 'programmer' })
    expect(screen.queryByRole('link', { name: /Busk/ })).toBeNull()
    expect(screen.queryByRole('link', { name: /Prompt Book/ })).toBeNull()
  })

  it('washes amber when a running show is unlocked', () => {
    const { container } = draw({ unlockedWarning: true })
    expect(root(container)).toContain('bg-amber-400/15')
    expect(root(container)).toContain('border-amber-500/50')
  })

  it('stays quiet otherwise', () => {
    const { container } = draw({ unlockedWarning: false })
    expect(root(container)).not.toContain('amber')
  })

  it('reserves the border in both states so the layout cannot shift', () => {
    // Colouring a border that isn't there would move the whole page down a pixel as the lock flips.
    const quiet = draw()
    expect(root(quiet.container)).toContain('border-b')
    expect(root(quiet.container)).toContain('border-transparent')
    quiet.unmount()

    const warned = draw({ unlockedWarning: true })
    expect(root(warned.container)).toContain('border-b')
  })

  // No test for "the breadcrumb names only the view": there is no `extra` prop to pass any more, so
  // that is a compile-time guarantee. A DOM assertion would only be brittle — "Show" appears in the
  // switcher pill as well as the trail.

  it('draws the show time chip after the actions and before the expand glyph, so the chips that come and go are to its left (show-time D1)', () => {
    for (const view of VIEWS) {
      const { unmount } = draw({ view, actions: <button>lock</button> })
      const chip = screen.getByTestId('show-time')
      const glyph = screen.getByRole('button', { name: 'Expand over the app' })
      expect(screen.getByText('lock').compareDocumentPosition(chip) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      expect(chip.compareDocumentPosition(glyph) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      unmount()
    }
  })

  it('keeps Start/Stop in the row with the chip present: the chip grows into leftover room and nothing to Start/Stop’s right can shrink', () => {
    // jsdom lays nothing out, so this pins the structure that keeps Start/Stop on screen in a browser.
    for (const isShowActive of [true, false]) {
      const { unmount } = draw({ isShowActive, actions: <button>lock</button> })
      const chip = screen.getByTestId('show-time')
      const go = screen.getByRole('button', { name: isShowActive ? 'Stop show' : 'Start show' })
      expect(chip.compareDocumentPosition(go) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      expect(chip.className).toMatch(/(^|\s)flex-\[[\d.]+_1_0%\]/)
      expect(chip.className).toContain('max-w-80')
      const fixed = go.closest('div')!
      expect(fixed.className).toContain('shrink-0')
      expect(fixed.contains(chip)).toBe(false)
      expect(fixed.parentElement).toBe(chip.parentElement)
      unmount()
    }
  })

  it('draws no show time chip on a venue, whose runs these are not', () => {
    venue.isVenue = true
    draw({ view: 'programmer' })
    expect(screen.queryByTestId('show-time')).toBeNull()
  })

  it('renders the actions slot, where the lock control lives', () => {
    draw({ actions: <button>lock</button> })
    expect(screen.getByText('lock')).toBeTruthy()
  })

  it('is the shell\u2019s 40px chrome row on the 12px gutter at every height (D12)', () => {
    // `CHROME_ROW_CLASS`: `h-10 px-3`, 40 on the box with its border, holding 32px controls like
    // every other chrome row on these views. It was `py-2` (48) after `p-4`; the header is the row
    // every other programmer row's left edge is read against, and it is shared, so all four live
    // views take it. A `py-*`, a `p-4` or a height media arm coming back here would put it out of
    // step with the rows under it again — the plan's own `py-1` measured 41 with the border.
    const { container } = draw()
    expect(root(container)).toContain('h-10')
    expect(root(container)).toContain('px-3')
    expect(root(container)).toContain('border-b')
    expect(root(container)).not.toMatch(/(^|\s)py-\d(\s|$)/)
    expect(root(container)).not.toMatch(/(^|\s)p-4(\s|$)/)
    expect(root(container)).not.toContain('max-height')
  })

  describe('immersive (busk-chrome plan D7, D10, D11)', () => {
    it('draws the expand glyph on all four hosts, after the actions and before the switcher, with no per-host wiring', () => {
      for (const view of VIEWS) {
        const { unmount } = draw({ view, actions: <button>lock</button> })
        const glyph = screen.getByRole('button', { name: 'Expand over the app' })
        expect(glyph).toHaveAttribute('aria-pressed', 'false')
        // Order: the host's actions, then the glyph, then the switcher's nav (the last nav in the
        // row — the breadcrumbs are one too).
        const lock = screen.getByText('lock')
        const switcher = screen.getAllByRole('navigation').at(-1)!
        expect(lock.compareDocumentPosition(glyph) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
        expect(glyph.compareDocumentPosition(switcher) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
        unmount()
      }
    })

    it('inverts with the state, and the same control brings the app back', () => {
      draw()
      fireEvent.click(screen.getByRole('button', { name: 'Expand over the app' }))
      expect(isImmersive()).toBe(true)
      const back = screen.getByRole('button', { name: 'Show the app' })
      expect(back).toHaveAttribute('aria-pressed', 'true')
      expect(back).toHaveAttribute('data-immersive', 'on')
      fireEvent.click(back)
      expect(isImmersive()).toBe(false)
      expect(screen.getByRole('button', { name: 'Expand over the app' })).toHaveAttribute('data-immersive', 'off')
    })

    it('draws the grand master readout only while immersive, the app header badge saying it otherwise', () => {
      const a = draw()
      expect(screen.queryByTestId('grand-master')).toBeNull()
      a.unmount()
      setImmersive(true)
      draw()
      expect(screen.getByTestId('grand-master')).toBeInTheDocument()
    })

    it('draws the Offline chip only while immersive and the socket is down', () => {
      // Connected, app drawn: nothing.
      const a = draw()
      expect(screen.queryByText('Offline')).toBeNull()
      a.unmount()
      // Offline, app drawn: the app header's own pill says it.
      desk.connected = false
      const b = draw()
      expect(screen.queryByText('Offline')).toBeNull()
      b.unmount()
      // Offline and immersive: the one state that matters, back where it is read.
      setImmersive(true)
      const c = draw()
      expect(screen.getByText('Offline')).toBeInTheDocument()
      c.unmount()
      // Connected and immersive: a chip reading Connected all night is what immersive removes.
      desk.connected = true
      draw()
      expect(screen.queryByText('Offline')).toBeNull()
    })

    it('never clips ARMED or Offline: neither sits in a box that can shrink and clip, so a crowded row cannot hide them', () => {
      setImmersive(true)
      desk.connected = false
      draw({ actions: <button>lock</button> })
      for (const chip of [screen.getByTestId('armed'), screen.getByText('Offline')]) {
        for (let el = chip.parentElement; el != null && el !== document.body; el = el.parentElement) {
          expect(el.className).not.toMatch(/(^|\s)overflow-(x-|y-)?(clip|hidden)(\s|$)/)
        }
        expect(chip.parentElement!.className).toContain('shrink-0')
      }
    })

    it('draws the mobile drawer’s button at its left edge below md while immersive, and only then', () => {
      const open = vi.fn()
      const withDrawer = (over: Partial<React.ComponentProps<typeof ShowHeader>> = {}) =>
        render(
          <MobileDrawerContext.Provider value={open}>
            <MemoryRouter>
              <ShowHeader view="busk" projectId={1} projectName="Hamlet" isShowActive canStart={false} onStart={vi.fn()} onStop={vi.fn()} {...over} />
            </MemoryRouter>
          </MobileDrawerContext.Provider>,
        )

      // Desk width, immersive: the sidebar is a click on the glyph away, so no hamburger.
      setImmersive(true)
      const a = withDrawer()
      expect(screen.queryByRole('button', { name: 'Open navigation' })).toBeNull()
      a.unmount()

      // Below md, immersive: the app header that held the hamburger is gone, so it is here…
      media.desktop = false
      const b = withDrawer()
      const button = screen.getByRole('button', { name: 'Open navigation' })
      // …first in the row, before the breadcrumbs.
      expect(b.container.firstElementChild!.firstElementChild).toBe(button)
      fireEvent.click(button)
      expect(open).toHaveBeenCalledTimes(1)
      b.unmount()

      // Below md with the app drawn: the app header has the hamburger.
      setImmersive(false)
      const c = withDrawer()
      expect(screen.queryByRole('button', { name: 'Open navigation' })).toBeNull()
      c.unmount()

      // And never where no drawer is lent — a header outside Layout has nothing to open.
      setImmersive(true)
      draw({ view: 'busk' })
      expect(screen.queryByRole('button', { name: 'Open navigation' })).toBeNull()
    })
  })
})

describe('ShowHeader on a phone', () => {
  function onPhone(view: ShowView) {
    return render(
      <MobileDrawerContext.Provider value={vi.fn()}>
        <PhoneChromeContext.Provider value="/projects/1/phone">
          <MemoryRouter>
            <ShowHeader view={view} projectId={1} projectName="Hamlet" isShowActive canStart={false} onStart={vi.fn()} onStop={vi.fn()} />
          </MemoryRouter>
        </PhoneChromeContext.Provider>
      </MobileDrawerContext.Provider>,
    )
  }

  it('leads with Home in the drawer button’s place, and draws no expand glyph', () => {
    media.desktop = false
    const { container } = onPhone('busk')
    const home = screen.getByRole('link', { name: 'Home' })
    expect(home).toHaveAttribute('href', '/projects/1/phone')
    expect(container.querySelector('[data-phone-home-link]')).toBe(home)
    expect(screen.queryByRole('button', { name: 'Open navigation' })).toBeNull()
    expect(screen.queryByRole('button', { name: /Expand over the app|Show the app/ })).toBeNull()
  })

  it('keeps the show time chip on the phone runner, where the same component stacks itself', () => {
    media.desktop = false
    onPhone('show')
    expect(screen.getByTestId('show-time')).toBeInTheDocument()
  })

  it('carries what the hidden app header said, as while immersive, with the fact off', () => {
    desk.connected = false
    onPhone('show')
    expect(isImmersive()).toBe(false)
    expect(screen.getByTestId('grand-master')).toBeInTheDocument()
    expect(screen.getByText('Offline')).toBeInTheDocument()
  })
})
