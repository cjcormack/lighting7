// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, renderHook, screen } from '@testing-library/react'
import { RouterProvider } from 'react-router/dom'
import { createMemoryRouter } from 'react-router'

/**
 * `Layout`'s one immersive boolean (busk-chrome plan D7, D10): the window's fact *and* a live
 * view. Everything the shell mounts around the routed page is mocked to a marker — this is a test
 * of what `Layout` draws and skips, not of the forty things it hosts. The sidebar's one state
 * (venue-visit plan D4) is driven here too, through its own toggle and the router, because the
 * defect it removes only showed on a navigation; `useSidebarOpen.test.tsx` pins the storage half.
 */

const media = { desktop: true, phone: false }
const toggled: string[] = []
const shown: string[] = []
vi.mock('@/hooks/usePhone', () => ({ usePhone: () => media.phone }))
vi.mock('@/hooks/useMediaQuery', () => ({
  useMediaQuery: () => media.desktop,
  MD_BREAKPOINT: '(min-width: 768px)',
  SM_BREAKPOINT: '(min-width: 640px)',
}))

// Each marker is written out inside its factory: `vi.mock` is hoisted above every declaration in
// this file, so a shared helper would be read before it exists.
vi.mock('./connection', () => ({ ConnectionStatus: () => <div data-testid="connection" /> }))
vi.mock('./components/ProgrammerIndicator', () => ({ ProgrammerIndicator: () => null }))
vi.mock('./ProjectSwitcher', () => ({ default: () => <div data-testid="project-switcher" />, useViewedProject: () => undefined }))
vi.mock('./components/venue/VenueBand', () => ({ VenueBand: () => <div data-testid="venue-band" /> }))
vi.mock('./components/venue/VenueBehindBanner', () => ({ VenueBehindBanner: () => <div data-testid="venue-behind" /> }))
vi.mock('./components/rigSafety/RigSafetyBanner', () => ({ RigSafetyBanner: () => <div data-testid="rig-safety" /> }))
vi.mock('./components/auth/UserMenu', () => ({ UserMenu: () => null }))
vi.mock('./components/history/HeaderUndoRedo', () => ({ HeaderUndoRedo: () => null }))
vi.mock('./components/history/HistoryMove', () => ({ HistoryDialogs: () => null, HistoryHost: () => null }))
vi.mock('./components/FixtureOverviewPanel', () => ({ FixtureOverviewPanel: () => <div data-testid="panel-fixtures" /> }))
vi.mock('./components/positions/PositionsPanel', () => ({ PositionsPanel: () => <div data-testid="panel-stage" /> }))
vi.mock('./components/SpeedMasterOverviewPanel', () => ({ SpeedMasterOverviewPanel: () => <div data-testid="panel-speed" /> }))
vi.mock('./components/CueSlotOverviewPanel', () => ({ CueSlotOverviewPanel: () => <div data-testid="panel-slots" /> }))
vi.mock('./components/groups/FixtureDetailModal', () => ({ FixtureDetailModal: () => null }))
vi.mock('./components/overviewPanels', () => {
  // Open where the test stored `true` under the panel's id.
  const panel = (id: string) => ({
    id,
    label: id,
    noun: id,
    icon: () => null,
    storageKey: id,
    isVisible: window.localStorage.getItem(id) === 'true',
    toggle: () => toggled.push(id),
    show: showOf[id],
    available: true,
  })
  const ids = ['stage', 'fixtures', 'speedMasters', 'grandMaster', 'running', 'pyro', 'cueSlots']
  // Stable, as `usePersistentToggle`'s are, so an effect that depends on one does not re-run.
  const showOf: Record<string, () => void> = Object.fromEntries(ids.map((id) => [id, () => shown.push(id)]))
  return {
    useOverviewPanels: () => {
      const panels = ids.map(panel)
      return { panels, byId: Object.fromEntries(panels.map((p) => [p.id, p])) }
    },
    OverviewToggle: ({ panel }: { panel: { id: string; heldShut?: string; toggle: () => void } }) => (
      <button data-testid={`toggle-${panel.id}`} disabled={panel.heldShut != null} title={panel.heldShut} onClick={panel.toggle} />
    ),
  }
})
vi.mock('./components/dnd/DeskDndProvider', () => ({ DeskDndProvider: ({ children }: { children: React.ReactNode }) => <>{children}</> }))
// The palette's toggles are recorded so the View group can be asserted without rendering cmdk.
vi.mock('./components/CommandPalette', () => ({
  default: (props: { toggles?: { label: string }[] }) => (
    <div data-testid="palette-toggles">{(props.toggles ?? []).map((t) => t.label).join('|')}</div>
  ),
}))
vi.mock('./components/press/ApplyPicker', () => ({ ApplyPicker: () => null }))
vi.mock('./components/ChannelValueDialog', () => ({ ChannelValueDialog: () => null }))
vi.mock('./components/cloudSync/SyncNotifications', () => ({ SyncNotifications: () => null }))
vi.mock('./components/cloudSync/CloudSyncRefusalBanner', () => ({ CloudSyncRefusalBanner: () => <div data-testid="banner-refusal" /> }))
vi.mock('./components/screens/ReturnToFullscreenBanner', () => ({ ReturnToFullscreenBanner: () => null }))
vi.mock('./components/hand/HandChip', () => ({ HandChip: () => <div data-testid="hand-chip" /> }))
vi.mock('./components/effects/ArmedChip', () => ({ ArmedChip: () => null }))
vi.mock('./components/check/CheckChip', () => ({ CheckChip: () => null }))
vi.mock('./components/GrandMasterOverviewPanel', () => ({ GrandMasterOverviewPanel: () => <div data-testid="panel-grand-master" /> }))
vi.mock('./components/effects/PyroPanel', () => ({
  PyroOverviewPanel: (p: { isVisible: boolean }) => <div data-testid="panel-pyro" data-visible={String(p.isVisible)} />,
}))
vi.mock('./components/RunningOverviewPanel', () => ({
  RunningOverviewPanel: (p: { isVisible: boolean }) => <div data-testid="panel-running" data-visible={String(p.isVisible)} />,
}))
vi.mock('./components/effects/EffectsAnnouncer', () => ({ EffectsAnnouncer: () => null }))
vi.mock('./components/screens/ScreensSheet', () => ({ ScreensSheet: () => null }))
vi.mock('./components/stageRender/StageRenderHost', () => ({ StageRenderHost: () => null }))
vi.mock('./components/screens/useWindowsBridge', () => ({ useWindowsBridge: () => {} }))
// The cue action set's dialogs, held by `Layout` — here they say only which cue they are open on.
vi.mock('./components/programmer/RecordSheet', () => ({
  RecordSheet: (p: { targetCueId: number }) => <div data-testid="record-sheet">{p.targetCueId}</div>,
}))
vi.mock('./components/cues/CueDeleteDialog', () => ({ CueDeleteDialog: () => null }))
vi.mock('./components/appBar/AppBarSwitcher', () => ({ AppBarSwitcher: () => <div data-testid="app-switcher" /> }))
vi.mock('./components/appBar/DeskName', () => ({ DeskName: () => null, useDocumentTitle: () => {} }))

import Layout from './Layout'
import { resetImmersiveStore, setImmersive } from './lib/immersive'
import {
  requestRunningReveal,
  resetRunningPanel,
  setBuskShowsRunningBank,
  useRunningPanelDrawable,
  useRunningRevealRequest,
} from './lib/runningPanel'
import { useOpenMobileDrawer } from './components/mobileDrawerContext'
import { useCueActionDialogs } from './components/runner/cueActionDialogs'
import { usePhoneHomeLink } from './components/phone/phoneChromeContext'
import appSource from './App.tsx?raw'

/** The routed page: what the `ShowHeader` does below `md` while immersive, reduced to its opener. */
function Page() {
  const openDrawer = useOpenMobileDrawer()
  const dialogs = useCueActionDialogs()
  const phoneHome = usePhoneHomeLink()
  return (
    <div data-testid="page" data-phone-home={phoneHome ?? undefined}>
      <button onClick={() => openDrawer?.()}>open drawer</button>
      <button onClick={() => dialogs.openRecord(1, 12, 'Storm')}>record</button>
      {dialogs.local}
    </div>
  )
}

function draw(path: string) {
  const router = createMemoryRouter([{ path: '/', element: <Layout />, children: [{ path: '*', element: <Page /> }] }], {
    initialEntries: [path],
  })
  const view = render(<RouterProvider router={router} />)
  return { ...view, router }
}

const LIVE = ['/projects/1/programmer', '/projects/1/show', '/projects/1/prompt-book', '/projects/1/busk']

/** The desktop sidebar is the one `<aside>` on a desk; below `md` the mobile drawer is one too. */
const sidebar = (c: HTMLElement) => c.querySelector('aside')
const appHeader = (c: HTMLElement) => c.querySelector('header')
const content = (c: HTMLElement) => c.querySelector('main')!.parentElement as HTMLElement

beforeEach(() => {
  media.desktop = true
  media.phone = false
})

afterEach(() => {
  cleanup()
  resetImmersiveStore()
  resetRunningPanel()
  toggled.length = 0
  shown.length = 0
  window.sessionStorage.clear()
  window.localStorage.clear()
})

describe('the app around a live view', () => {
  it('is drawn on every live view while the fact is off', async () => {
    for (const path of LIVE) {
      const { container, unmount } = draw(path)
      expect(await screen.findByTestId('page')).toBeInTheDocument()
      expect(sidebar(container)).not.toBeNull()
      expect(appHeader(container)).not.toBeNull()
      // The grand master, summoned from the header like the others (venue-visit plan S5).
      expect(screen.getByTestId('panel-grand-master')).toBeInTheDocument()
      expect(screen.getByTestId('panel-stage')).toBeInTheDocument()
      expect(screen.getByTestId('panel-slots')).toBeInTheDocument()
      expect(screen.getByTestId('panel-running')).toBeInTheDocument()
      // Open, as everywhere else: there is one sidebar state, not a live-view rail (D4).
      expect(content(container).style.marginLeft).toBe('240px')
      unmount()
    }
  })

  it('is hidden on each of the four live paths with the fact on — sidebar, header, panels, margin', async () => {
    setImmersive(true)
    for (const path of LIVE) {
      const { container, unmount } = draw(path)
      expect(await screen.findByTestId('page')).toBeInTheDocument()
      expect(sidebar(container)).toBeNull()
      expect(appHeader(container)).toBeNull()
      for (const id of ['panel-stage', 'panel-fixtures', 'panel-speed', 'panel-running', 'panel-pyro', 'panel-slots']) {
        expect(screen.queryByTestId(id)).toBeNull()
      }
      expect(content(container).style.marginLeft).toBe('0px')
      // What is untouched (D7): the banners and the hand.
      expect(screen.getByTestId('banner-refusal')).toBeInTheDocument()
      expect(screen.getByTestId('hand-chip')).toBeInTheDocument()
      unmount()
    }
  })

  it('keeps the Running panel shut while the busk view draws a Running bank, and open on a busk page without one', async () => {
    window.localStorage.setItem('running', 'true')
    draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(screen.getByTestId('panel-running')).toHaveAttribute('data-visible', 'true')
    act(() => setBuskShowsRunningBank(true))
    expect(screen.getByTestId('panel-running')).toHaveAttribute('data-visible', 'false')
    act(() => setBuskShowsRunningBank(false))
    expect(screen.getByTestId('panel-running')).toHaveAttribute('data-visible', 'true')
  })

  it('disables the Running toggle and drops its palette row while the busk view draws a Running bank', async () => {
    draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(screen.getByTestId('toggle-running')).toBeEnabled()
    expect(screen.getByTestId('palette-toggles').textContent).toContain('running')
    act(() => setBuskShowsRunningBank(true))
    const toggle = screen.getByTestId('toggle-running')
    expect(toggle).toBeDisabled()
    expect(toggle).toHaveAttribute('title', 'This page shows a Running bank')
    expect(screen.getByTestId('palette-toggles').textContent).not.toContain('running')
    fireEvent.click(toggle)
    expect(toggled).not.toContain('running')
  })

  it('reads the busk view’s Running bank only on the busk view', async () => {
    window.localStorage.setItem('running', 'true')
    setBuskShowsRunningBank(true)
    draw('/projects/1/show')
    await screen.findByTestId('page')
    expect(screen.getByTestId('panel-running')).toHaveAttribute('data-visible', 'true')
  })

  it('opens the Running panel when a cue pad’s line asks it to show a card, and never toggles it', async () => {
    draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(shown).toEqual([])
    act(() => {
      requestRunningReveal(7)
    })
    expect(shown).toEqual(['running'])
    expect(toggled).toEqual([])
  })

  it('says the Running panel cannot be drawn while chromeless, so the line asks nothing of it', async () => {
    const drawable = renderHook(() => useRunningPanelDrawable())
    draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(drawable.result.current).toBe(true)
    act(() => setImmersive(true))
    expect(drawable.result.current).toBe(false)
    let asked = true
    act(() => {
      asked = requestRunningReveal(7)
    })
    expect(asked).toBe(false)
    expect(shown).toEqual([])
    act(() => setImmersive(false))
    expect(drawable.result.current).toBe(true)
    expect(shown).toEqual([])
  })

  it('drops a pending request once the panel cannot be drawn', async () => {
    const request = renderHook(() => useRunningRevealRequest())
    draw('/projects/1/busk')
    await screen.findByTestId('page')
    act(() => {
      requestRunningReveal(7)
    })
    expect(request.result.current?.stackId).toBe(7)
    act(() => setImmersive(true))
    expect(request.result.current).toBeNull()
  })

  it('says the Running panel cannot be drawn on a phone’s busk view', async () => {
    media.phone = true
    const drawable = renderHook(() => useRunningPanelDrawable())
    draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(drawable.result.current).toBe(false)
  })

  it('withholds the panel toggles from the palette while immersive', async () => {
    const { unmount } = draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(screen.getByTestId('palette-toggles')).toHaveTextContent(/^stage\|fixtures\|speedMasters\|grandMaster\|running\|pyro\|cueSlots$/)
    act(() => setImmersive(true))
    // A row reading "On" for a panel that is not mounted would be a control reporting a state
    // it is not in.
    expect(screen.getByTestId('palette-toggles')).toBeEmptyDOMElement()
    unmount()
  })

  it('is drawn on /fixtures with the fact on — the list is navigated from the sidebar', async () => {
    setImmersive(true)
    const { container } = draw('/projects/1/fixtures')
    expect(await screen.findByTestId('page')).toBeInTheDocument()
    expect(sidebar(container)).not.toBeNull()
    expect(appHeader(container)).not.toBeNull()
    expect(screen.getByTestId('panel-stage')).toBeInTheDocument()
    // Open there by default, so the full width; the fact does not touch the margin either.
    expect(content(container).style.marginLeft).toBe('240px')
  })

  it('never lets a prefix answer: /program is not the programmer, /fx-library is not busk', async () => {
    setImmersive(true)
    for (const path of ['/projects/1/program', '/projects/1/fx-library']) {
      const { container, unmount } = draw(path)
      expect(await screen.findByTestId('page')).toBeInTheDocument()
      expect(appHeader(container)).not.toBeNull()
      unmount()
    }
  })

  it('comes and goes with the fact, live, without a remount of the page', async () => {
    const { container } = draw('/projects/1/busk')
    const page = await screen.findByTestId('page')
    act(() => setImmersive(true))
    expect(appHeader(container)).toBeNull()
    act(() => setImmersive(false))
    expect(appHeader(container)).not.toBeNull()
    expect(screen.getByTestId('page')).toBe(page)
  })

  it('returns when the window leaves a live view for the app and is waiting when it comes back', async () => {
    setImmersive(true)
    const { container, router } = draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(appHeader(container)).toBeNull()
    await act(async () => {
      await router.navigate('/projects/1/fixtures')
    })
    expect(appHeader(container)).not.toBeNull()
    await act(async () => {
      await router.navigate('/projects/1/show')
    })
    expect(appHeader(container)).toBeNull()
  })
})

/**
 * Venue-visit plan D4: one sidebar state across every view. Driven through the gesture — the
 * sidebar's own toggle button, then the router moving between a live view and the lists — because
 * the defect it removes only showed on a navigation: the sidebar changed shape as the route did.
 */
describe('the sidebar’s one state', () => {
  const toggleButton = (c: HTMLElement) => sidebar(c)!.querySelector('button')!
  const margin = (c: HTMLElement) => content(c).style.marginLeft

  it('keeps the shape it was given when the window moves between a live view and the lists', async () => {
    const { container, router } = draw('/projects/1/programmer')
    await screen.findByTestId('page')
    expect(margin(container)).toBe('240px')

    fireEvent.click(toggleButton(container))
    expect(margin(container)).toBe('64px')
    for (const path of ['/projects/1/fixtures', '/projects/1/show', '/install/diagnostics', '/projects/1/busk']) {
      await act(async () => {
        await router.navigate(path)
      })
      expect(margin(container)).toBe('64px')
    }

    // …and a toggle on the lists reaches the live views too.
    await act(async () => {
      await router.navigate('/projects/1/fixtures')
    })
    fireEvent.click(toggleButton(container))
    expect(margin(container)).toBe('240px')
    await act(async () => {
      await router.navigate('/projects/1/prompt-book')
    })
    expect(margin(container)).toBe('240px')
  })

  it('is hidden by immersive, not collapsed, and comes back as it was', async () => {
    const { container, router } = draw('/projects/1/fixtures')
    await screen.findByTestId('page')
    fireEvent.click(toggleButton(container))
    expect(margin(container)).toBe('64px')

    await act(async () => {
      await router.navigate('/projects/1/busk')
    })
    act(() => setImmersive(true))
    expect(sidebar(container)).toBeNull()
    expect(margin(container)).toBe('0px')
    // The preference is not written while immersive holds.
    expect(window.localStorage.getItem('layout.sidebarOpen')).toBe('false')

    act(() => setImmersive(false))
    expect(sidebar(container)).not.toBeNull()
    expect(margin(container)).toBe('64px')
  })

  it('comes back as it was on the lists too, with immersive still waiting on the live view', async () => {
    const { container, router } = draw('/projects/1/busk')
    await screen.findByTestId('page')
    act(() => setImmersive(true))
    expect(sidebar(container)).toBeNull()

    await act(async () => {
      await router.navigate('/projects/1/groups')
    })
    // Open by default, and immersive left it alone.
    expect(margin(container)).toBe('240px')
  })

  it('starts from a desk’s pre-D4 answer for the lists, on a live view too', async () => {
    window.localStorage.setItem('layout.sidebarOpen.other', 'false')
    window.localStorage.setItem('layout.sidebarOpen.live', 'true')
    const { container } = draw('/projects/1/show')
    await screen.findByTestId('page')
    expect(margin(container)).toBe('64px')
  })
})

describe('below md', () => {
  beforeEach(() => {
    media.desktop = false
  })

  it('keeps the drawer and opens it from the header’s lent button while immersive', async () => {
    setImmersive(true)
    const { container } = draw('/projects/1/busk')
    await screen.findByTestId('page')
    // The app header with its hamburger is gone…
    expect(appHeader(container)).toBeNull()
    // …the drawer is still here, shut…
    const drawer = container.querySelector('aside')!
    expect(drawer.style.transform).toBe('translateX(-100%)')
    // …and the opener the ShowHeader draws below `md` opens it.
    fireEvent.click(screen.getByRole('button', { name: 'open drawer' }))
    expect(drawer.style.transform).toBe('translateX(0px)')
  })

  it('still draws the app header with its hamburger while the fact is off', async () => {
    const { container } = draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(appHeader(container)).not.toBeNull()
  })
})

describe('a phone view', () => {
  const page = () => screen.getByTestId('page')

  it('draws a phone route without the app on any screen, with Home for its views', async () => {
    for (const path of ['/projects/1/phone', '/projects/1/phone/check', '/projects/1/phone/notes', '/projects/1/phone/control']) {
      const { container, unmount } = draw(path)
      await screen.findByTestId('page')
      expect(appHeader(container)).toBeNull()
      expect(screen.queryByTestId('panel-grand-master')).toBeNull()
      expect(screen.queryByTestId('venue-band')).toBeNull()
      expect(content(container).style.marginLeft).toBe('0px')
      expect(page().dataset.phoneHome).toBe('/projects/1/phone')
      // A column, so the shell fills what the banners above it leave rather than overflowing.
      expect(container.querySelector('main')!.className.split(/\s+/)).toEqual(expect.arrayContaining(['flex', 'flex-col']))
      // The drawer stays for Phone home's button, at a desk's width too; the sidebar does not.
      const drawer = container.querySelector('aside')!
      expect(drawer.style.transform).toBe('translateX(-100%)')
      fireEvent.click(screen.getByRole('button', { name: 'open drawer' }))
      expect(drawer.style.transform).toBe('translateX(0px)')
      unmount()
    }
  })

  it('draws Show and Busk without the app on a phone, whatever the immersive fact', async () => {
    media.phone = true
    for (const path of ['/projects/1/show', '/projects/1/show/stacks/2', '/projects/1/busk']) {
      const { container, unmount } = draw(path)
      await screen.findByTestId('page')
      expect(appHeader(container)).toBeNull()
      expect(page().dataset.phoneHome).toBe('/projects/1/phone')
      expect(container.querySelector('main')!.className.split(/\s+/)).not.toContain('flex-col')
      unmount()
    }
    // The fact is left as stored.
    expect(window.sessionStorage.getItem('desk.immersive')).toBeNull()
  })

  it('leaves the Programmer and the Prompt Book drawn as before on a phone', async () => {
    media.phone = true
    for (const path of ['/projects/1/programmer', '/projects/1/prompt-book']) {
      const { container, unmount } = draw(path)
      await screen.findByTestId('page')
      expect(appHeader(container)).not.toBeNull()
      expect(page().dataset.phoneHome).toBeUndefined()
      unmount()
    }
  })

  it('leaves Show and Busk as they were on a screen that is not a phone', async () => {
    const { container } = draw('/projects/1/busk')
    await screen.findByTestId('page')
    expect(appHeader(container)).not.toBeNull()
    expect(page().dataset.phoneHome).toBeUndefined()
  })

  /**
   * A phone changes `/`, Show and Busk and nothing else. Every route `App.tsx` declares under
   * `Layout`, read from the file itself so a new route is covered by being added, draws the app on
   * a phone as on a desk. `/` is a redirect whose landing `PhoneHome.test.tsx` pins.
   */
  it('draws every other route on a phone as on a desk', async () => {
    const layoutRoutes = appSource.slice(appSource.indexOf('element: <Layout />'), appSource.indexOf('// Siblings of Layout'))
    const paths = [...layoutRoutes.matchAll(/path: "([^"]+)"/g)].map((m) => m[1])
    expect(paths.length).toBeGreaterThan(50)
    const changed = (path: string) => path === '/' || /(^|\/)(phone|show|busk)(\/|$)/.test(path)
    const concrete = (path: string) =>
      '/' + path.replace(/:projectId/g, '1').replace(/:universe/g, '1').replace(/:stackId/g, '2').replace(/:tab/g, 'general').replace(/\/:scriptId\?/g, '')
    const checked = paths.filter((path) => !changed(path)).map(concrete)
    expect(checked).toContain('/projects/1/programmer')
    for (const phone of [false, true]) {
      media.phone = phone
      for (const path of checked) {
        const { container, unmount } = draw(path)
        await screen.findByTestId('page')
        expect({ path, phone, header: appHeader(container) != null, home: page().dataset.phoneHome }).toEqual({
          path,
          phone,
          header: true,
          home: undefined,
        })
        unmount()
      }
    }
  })
})

describe('the cue action set’s dialogs', () => {
  it('outlive a GO that carries the Show view into the next stack — a new path', async () => {
    const { router } = draw('/projects/1/show/stacks/1')
    await screen.findByTestId('page')
    fireEvent.click(screen.getByRole('button', { name: 'record' }))
    expect(screen.getByTestId('record-sheet').textContent).toBe('12')
    // The Show view follows the playhead with a `replace` navigation to the new stack's path,
    // which remounts everything under the path-keyed error boundary.
    await act(() => router.navigate('/projects/1/show/stacks/2', { replace: true }))
    expect(screen.getByTestId('record-sheet').textContent).toBe('12')
  })
})

describe('the desk’s shell is one fixed screen (venue-rig-fixes plan D13)', () => {
  const shell = () => document.documentElement.classList.contains('desk-shell')

  it('holds the shell class on html while it is mounted, and drops it after', async () => {
    const view = draw('/projects/1/show')
    await screen.findByTestId('page')
    expect(shell()).toBe(true)
    view.unmount()
    expect(shell()).toBe(false)
  })

  it('leaves the pages outside it — a reset link — scrolling the document', async () => {
    const router = createMemoryRouter(
      [
        { path: '/', element: <Layout />, children: [{ path: '*', element: <Page /> }] },
        { path: '/reset/:token', element: <div data-testid="reset">Reset</div> },
      ],
      { initialEntries: ['/reset/abc'] },
    )
    render(<RouterProvider router={router} />)
    await screen.findByTestId('reset')
    expect(shell()).toBe(false)
    await act(() => router.navigate('/projects/1/show'))
    await screen.findByTestId('page')
    expect(shell()).toBe(true)
    await act(() => router.navigate('/reset/abc'))
    await screen.findByTestId('reset')
    expect(shell()).toBe(false)
  })
})
