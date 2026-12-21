// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { Provider } from 'react-redux'
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from 'react-router'
import { selectionWs, windowsWs } from '@/test/backendMock'

// lightingApi opens a real WebSocket at import time (jsdom has none). The mock's `windows`
// namespace remembers the subscriber and every announce.
vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())
// `useWindowName` is mocked *subscribably*, not as a constant read: the announce effect is keyed
// on the name, so a plain `() => identity.name` would never re-run it and the rename case below
// could only assert that `renameWindow` was called — not the re-announce its title claims.
vi.mock('@/lib/windowIdentity', async () => {
  const { useSyncExternalStore } = await import('react')
  return {
    windowId: () => 'w-1',
    launchImmersive: () => null,
    windowName: () => identity.name,
    givenWindowName: () => null,
    onWindowRename: () => () => {},
    useWindowName: () => useSyncExternalStore(identity.subscribe, () => identity.name),
    renameWindow: (next: string) => {
      identity.renamed.push(next)
      identity.name = next
      for (const fn of [...identity.listeners]) fn()
      return true
    },
  }
})
const identity = {
  name: 'Screen 1',
  renamed: [] as string[],
  listeners: new Set<() => void>(),
  subscribe: (fn: () => void) => {
    identity.listeners.add(fn)
    return () => {
      identity.listeners.delete(fn)
    }
  },
}

const toasts: unknown[] = []
vi.mock('sonner', () => ({
  toast: Object.assign((...args: unknown[]) => toasts.push(args), { error: (...args: unknown[]) => toasts.push(args) }),
}))

import { getLocalSelection, isFollowingDesk, resetDeskFollowStores, unlinkFromDesk } from '@/lib/deskFollow'
import { getFullscreenState, resetFullscreenState } from '@/lib/fullscreen'
import { resetUnsavedSheets, setSheetUnsaved } from '@/lib/unsavedSheets'
import { getBuskFocus, getBuskSheet, resetBuskWindowStores, setBuskFocus, setBuskSheet } from '@/lib/buskWindow'
import { getLocalBuskPage, isFollowingBuskPage, reportShowingBuskPage, resetBuskPageFollowStores, unlinkBuskPage } from '@/lib/buskPageFollow'
import { isImmersive, resetImmersiveStore, setImmersive } from '@/lib/immersive'
import { resetStageViewpointStore, setStageViewpoint, stageViewpoint } from '@/lib/stageViewpoint'
import { resetVisSourceStore, setVisSource, visSource } from '@/hooks/useVisSource'
import { resetWorkLightsStore, setWorkLights } from '@/components/stage3d/scene/workLights'
import { resetBodyColoursStore, setBodyColours } from '@/components/stage3d/scene/bodyColours'
import { resetMovesInDarkStore, setMovesInDark } from '@/components/stage3d/scene/movesInDark'
import { getProgrammerTable, resetProgrammerTableStore, setProgrammerTable } from '@/lib/programmerTables'
import { getPromptBookZoom, resetPromptBookZoomStore, setPromptBookZoom } from '@/lib/promptBook/zoom'
import { getFxTabView, getPickedFx, setFxTabView, setPickedFx } from '@/lib/fxEditorView'
import { store } from './index'
import { restApi } from './restApi'
import {
  coPagedWindowNames,
  programmerElsewhere,
  thisWindowRow,
  useCoPagedWindowNames,
  useDeskWindows,
  useProgrammerElsewhere,
  useThisWindow,
} from './windows'
import { handleWindowCommand, useWindowsBridge } from '@/components/screens/useWindowsBridge'
import { ShowOnStageButton } from '@/components/cues/editor/ShowOnStageButton'
import type { DeskWindow } from '@/api/windowsApi'

/**
 * The windows registry's cache entry and the bridge hook (multi-screen plan §3.4, D9, D11): the
 * announce on every change the router or the tab makes; the commands acted on only by the window
 * whose row id they name, this window's own rebroadcasts included; the guarded decline.
 */
const row = (id: string, windowId: string, name: string, view = '/projects/1/programmer'): DeskWindow => ({
  id,
  windowId,
  name,
  view,
  fullscreen: false,
  follows: true,
  user: null,
  viewOptions: null,
})

function wrapper({ children }: { children: ReactNode }) {
  return <Provider store={store}>{children}</Provider>
}

beforeEach(() => {
  windowsWs.reset()
  selectionWs.last = null
  store.dispatch(restApi.util.resetApiState())
})

afterEach(() => {
  toasts.length = 0
  identity.renamed.length = 0
  identity.name = 'Screen 1'
  identity.listeners.clear()
  window.sessionStorage.clear()
  resetStageViewpointStore()
  resetVisSourceStore()
  resetWorkLightsStore()
  resetBodyColoursStore()
  resetMovesInDarkStore()
  resetDeskFollowStores()
  resetFullscreenState()
  resetUnsavedSheets()
  resetBuskWindowStores()
  vi.unstubAllGlobals()
  resetBuskPageFollowStores()
  resetImmersiveStore()
  resetProgrammerTableStore()
  resetPromptBookZoomStore()
})

describe('the cache entry', () => {
  it('seeds from the connect snapshot and follows every state frame', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1')]
    const { result } = renderHook(() => useDeskWindows(), { wrapper })
    await waitFor(() => expect(result.current).toHaveLength(1))

    act(() => {
      windowsWs.fire([row('s-1', 'w-1', 'Screen 1'), row('s-2', 'w-2', 'Screen 2')])
    })
    await waitFor(() => expect(result.current.map((w) => w.id)).toEqual(['s-1', 's-2']))
  })

  it('finds this window by windowId, first match, and null before the announce landed', async () => {
    expect(thisWindowRow([row('s-2', 'w-2', 'Screen 2')], 'w-1')).toBeNull()
    expect(thisWindowRow([row('s-2', 'w-2', 'Screen 2'), row('s-1', 'w-1', 'Screen 1'), row('s-3', 'w-1', 'Twin')], 'w-1')?.id).toBe('s-1')

    windowsWs.last = [row('s-9', 'w-1', 'Screen 1')]
    const { result } = renderHook(() => useThisWindow(), { wrapper })
    await waitFor(() => expect(result.current?.id).toBe('s-9'))
  })
})

describe('the co-paged windows (desk-follow plan D7)', () => {
  const busk = (id: string, windowId: string, name: string, pageFollows?: string): DeskWindow => ({
    ...row(id, windowId, name, '/projects/1/busk'),
    viewOptions: pageFollows == null ? { focus: 'split' } : { focus: 'split', pageFollows },
  })

  it('names the other busk windows paged with the desk — never this one, an own-page one or another view', () => {
    const windows = [
      busk('s-1', 'w-1', 'Screen 1', 'true'),
      busk('s-2', 'w-2', 'Screen 2', 'true'),
      busk('s-3', 'w-3', 'Screen 3', 'false'),
      row('s-4', 'w-4', 'iPad'),
      // Not announced yet: paged with, as its own tab reads an undecided flag.
      busk('s-5', 'w-5', 'Screen 4'),
      // Rig focus still pages with the group.
      { ...busk('s-6', 'w-6', 'Rig screen', 'true'), viewOptions: { focus: 'rig', pageFollows: 'true' } },
    ]
    expect(coPagedWindowNames(windows, 'w-1')).toEqual(['Screen 2', 'Screen 4', 'Rig screen'])
    // Before this window's own row has landed, every paged-with busk row is someone else's.
    expect(coPagedWindowNames(windows, 'w-9')).toEqual(['Screen 1', 'Screen 2', 'Screen 4', 'Rig screen'])
  })

  it('answers live, and keeps its identity across a frame that changes nothing it names', async () => {
    windowsWs.last = [busk('s-1', 'w-1', 'Screen 1', 'true'), busk('s-2', 'w-2', 'Screen 2', 'true')]
    const { result } = renderHook(() => useCoPagedWindowNames(), { wrapper })
    await waitFor(() => expect(result.current).toContain('Screen 2'))
    const before = result.current
    act(() => {
      windowsWs.fire([{ ...busk('s-1', 'w-1', 'Screen 1', 'true'), fullscreen: true }, busk('s-2', 'w-2', 'Screen 2', 'true')])
    })
    expect(result.current).toBe(before)
    act(() => {
      windowsWs.fire([busk('s-1', 'w-1', 'Screen 1', 'true'), busk('s-2', 'w-2', 'Screen 2', 'false')])
    })
    await waitFor(() => expect(result.current).not.toContain('Screen 2'))
  })
})

describe('programmerElsewhere (timeline-rig plan D1, D2)', () => {
  const as = (user: string | null, w: DeskWindow): DeskWindow => ({ ...w, user })
  const me = as('chris', row('s-1', 'w-1', 'Screen 1', '/projects/1/show'))

  it('names the first other window of this user on this project’s programmer, in the Screens order', () => {
    const windows = [
      me,
      as('chris', row('s-2', 'w-2', 'Screen 2', '/projects/1/busk')),
      as('chris', row('s-3', 'w-3', 'Screen 3')),
      as('chris', row('s-4', 'w-4', 'Screen 4')),
    ]
    expect(programmerElsewhere(windows, 1, 'w-1')?.name).toBe('Screen 3')
  })

  it('does not count another user’s window, nor one on another project’s programmer', () => {
    const windows = [me, as('alex', row('s-2', 'w-2', 'Screen 2')), as('chris', row('s-3', 'w-3', 'Screen 3', '/projects/2/programmer'))]
    expect(programmerElsewhere(windows, 1, 'w-1')).toBeNull()
  })

  it('is nobody while this window has no row, or shows that programmer itself', () => {
    const other = as('chris', row('s-2', 'w-2', 'Screen 2'))
    expect(programmerElsewhere([other], 1, 'w-1')).toBeNull()
    expect(programmerElsewhere([as('chris', row('s-1', 'w-1', 'Screen 1')), other], 1, 'w-1')).toBeNull()
  })

  it('counts no row of a duplicated tab, which shares this window’s id', () => {
    const twin = as('chris', row('s-2', 'w-1', 'Screen 1'))
    expect(programmerElsewhere([me, twin], 1, 'w-1')).toBeNull()
    expect(programmerElsewhere([me, twin, as('chris', row('s-3', 'w-3', 'Screen 3'))], 1, 'w-1')).toBeNull()
    const twinOnShow = as('chris', row('s-2', 'w-1', 'Screen 1', '/projects/1/show'))
    expect(programmerElsewhere([me, twinOnShow, as('chris', row('s-3', 'w-3', 'Screen 3'))], 1, 'w-1')?.id).toBe('s-3')
  })

  it('counts a window on a bootstrap-open desk, where no window has a user', () => {
    expect(programmerElsewhere([row('s-1', 'w-1', 'Screen 1', '/projects/1/show'), row('s-2', 'w-2', 'Screen 2')], 1, 'w-1')?.id).toBe('s-2')
  })

  it('answers live, and keeps its identity across a frame that changes nothing it names', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1', '/projects/1/show'), row('s-2', 'w-2', 'Screen 2')]
    const { result } = renderHook(() => useProgrammerElsewhere(1), { wrapper })
    await waitFor(() => expect(result.current).toEqual({ id: 's-2', name: 'Screen 2', view: '/projects/1/programmer' }))
    const before = result.current
    act(() => {
      windowsWs.fire([row('s-1', 'w-1', 'Screen 1', '/projects/1/show'), { ...row('s-2', 'w-2', 'Screen 2'), fullscreen: true }])
    })
    expect(result.current).toBe(before)
    act(() => {
      windowsWs.fire([row('s-1', 'w-1', 'Screen 1', '/projects/1/show'), row('s-2', 'w-2', 'Screen 2', '/projects/1/show')])
    })
    await waitFor(() => expect(result.current).toBeNull())
  })
})

function Probe() {
  useWindowsBridge()
  const location = useLocation()
  const navigate = useNavigate()
  return (
    <>
      <span data-testid="path">{location.pathname}</span>
      <button onClick={() => navigate('/projects/1/busk')}>go busk</button>
    </>
  )
}

function mountBridge(initialPath = '/projects/1/programmer') {
  return render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[initialPath]}>
        <Routes>
          <Route path="*" element={<Probe />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  )
}

describe('the announce', () => {
  it('goes out on mount with the five keys plus viewOptions on a live view, and again on a route change', async () => {
    const view = mountBridge()
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    // On the programmer the sixth key carries its table and `immersive` (busk-chrome plan D9,
    // tables-colours plan D1).
    expect(windowsWs.announced[0]).toEqual({
      windowId: 'w-1',
      name: 'Screen 1',
      view: '/projects/1/programmer',
      fullscreen: false,
      follows: true,
      viewOptions: { table: 'values', immersive: 'off' },
    })
    expect(Object.keys(windowsWs.announced[0] as object).sort()).toEqual(['follows', 'fullscreen', 'name', 'view', 'viewOptions', 'windowId'])

    act(() => {
      view.getByText('go busk').click()
    })
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect(windowsWs.announced[1]).toMatchObject({ view: '/projects/1/busk' })
    // On the busk view the same key carries the busk facts beside it.
    expect(Object.keys(windowsWs.announced[1] as object).sort()).toEqual(['follows', 'fullscreen', 'name', 'view', 'viewOptions', 'windowId'])
    // jsdom's window is 1024×768, wide enough to dock the sheet, so it defaults to Speed.
    expect((windowsWs.announced[1] as { viewOptions: Record<string, string> }).viewOptions).toEqual({
      focus: 'split',
      sheet: 'speed',
      pageFollows: 'true',
      immersive: 'off',
    })
  })

  it('re-announces when immersive flips, under whichever live view the window is on', async () => {
    mountBridge('/projects/1/prompt-book')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    expect((windowsWs.announced[0] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ zoom: 'fit', immersive: 'off' })
    act(() => setImmersive(true))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect((windowsWs.announced[1] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ zoom: 'fit', immersive: 'on' })
  })

  it('re-announces the Prompt Book’s zoom when it moves (hall-notes D14)', async () => {
    mountBridge('/projects/1/prompt-book')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    act(() => setPromptBookZoom(150))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect((windowsWs.announced[1] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ zoom: '150', immersive: 'off' })
  })

  it('re-announces when a busk fact moves, and not when one moves on another view', async () => {
    mountBridge('/projects/1/busk')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    act(() => setBuskFocus('pads'))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect((windowsWs.announced[1] as { viewOptions: Record<string, string> }).viewOptions).toMatchObject({ focus: 'pads' })
  })

  it('carries the Stage view’s viewpoint, source, work lights and bodies and re-announces when any moves; none rides another view (stage-view plan sessions 1 and 3, menu plan D8)', async () => {
    mountBridge('/projects/1/stage')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    expect((windowsWs.announced[0] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ viewpoint: 'orbit', source: 'output', workLights: 'off', bodies: 'plain', movesInDark: 'off' })
    act(() => setStageViewpoint('side'))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect((windowsWs.announced[1] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ viewpoint: 'side', source: 'output', workLights: 'off', bodies: 'plain', movesInDark: 'off' })
    act(() => setVisSource('nextGo'))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(3))
    expect((windowsWs.announced[2] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ viewpoint: 'side', source: 'nextGo', workLights: 'off', bodies: 'plain', movesInDark: 'off' })
    act(() => setWorkLights('on'))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(4))
    expect((windowsWs.announced[3] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ viewpoint: 'side', source: 'nextGo', workLights: 'on', bodies: 'plain', movesInDark: 'off' })
    // Bodies (tables-colours plan D12): plain until set, then announced like the work lights.
    act(() => setBodyColours('colour'))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(5))
    expect((windowsWs.announced[4] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ viewpoint: 'side', source: 'nextGo', workLights: 'on', bodies: 'colour', movesInDark: 'off' })
    // Moves in dark (move-in-dark plan D11): off until switched, announced the same way.
    act(() => setMovesInDark('on'))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(6))
    expect((windowsWs.announced[5] as { viewOptions: Record<string, string> }).viewOptions).toMatchObject({ movesInDark: 'on' })
    // Six keys, never a seventh: the source, the work lights and the bodies ride inside `viewOptions`.
    expect(Object.keys(windowsWs.announced[5] as object).sort()).toEqual(['follows', 'fullscreen', 'name', 'view', 'viewOptions', 'windowId'])
  })

  it('carries the cue in edit beside its source once a cue editor’s Show on stage points the window (show-cue-editing plan §3.7)', async () => {
    render(
      <Provider store={store}>
        <MemoryRouter initialEntries={['/projects/1/stage']}>
          <Routes>
            <Route path="*" element={<><Probe /><ShowOnStageButton cueId={17} entryId={170} /></>} />
          </Routes>
        </MemoryRouter>
      </Provider>,
    )
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    fireEvent.click(screen.getByRole('button', { name: /show on stage/i }))
    expect(visSource()).toBe('edit')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect((windowsWs.announced[1] as { viewOptions: Record<string, string> }).viewOptions).toEqual({
      viewpoint: 'orbit',
      source: 'edit',
      editEntry: '170',
      workLights: 'off',
      bodies: 'plain',
      movesInDark: 'off',
    })
    // Inside `viewOptions`, never beside it: the announce's six keys hold.
    expect(Object.keys(windowsWs.announced[1] as object).sort()).toEqual(['follows', 'fullscreen', 'name', 'view', 'viewOptions', 'windowId'])
  })

  it('carries the Programmer’s table, and re-announces when it moves (tables-colours plan D1)', async () => {
    mountBridge('/projects/1/programmer')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    expect((windowsWs.announced[0] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ table: 'values', immersive: 'off' })
    act(() => setProgrammerTable('scenery'))
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect((windowsWs.announced[1] as { viewOptions: Record<string, string> }).viewOptions).toEqual({ table: 'scenery', immersive: 'off' })
  })

  it('keeps the five-key frame on a view that contributes no options — a library', async () => {
    mountBridge('/projects/1/looks')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    expect(Object.keys(windowsWs.announced[0] as object)).not.toContain('viewOptions')
    act(() => setBuskFocus('pads'))
    act(() => setImmersive(true))
    // A fact the announce does not carry cannot re-announce it.
    await new Promise((r) => setTimeout(r, 20))
    expect(windowsWs.announced).toHaveLength(1)
  })

  it('does not re-announce a busk fact from another live view', async () => {
    mountBridge('/projects/1/prompt-book')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    act(() => setBuskFocus('pads'))
    await new Promise((r) => setTimeout(r, 20))
    expect(windowsWs.announced).toHaveLength(1)
  })

  it('re-announces when the tab unlinks from the desk, reporting follows: false', async () => {
    mountBridge()
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    act(() => {
      unlinkFromDesk({ targets: [], families: null })
    })
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect(windowsWs.announced[1]).toMatchObject({ follows: false })
  })
})

describe('handleWindowCommand', () => {
  const ctx = (currentView = '/projects/1/programmer') => ({ myRowId: 's-1', currentView, navigate: vi.fn(), unsaved: () => false, rename: vi.fn(), exit: vi.fn(), askToReturn: vi.fn() })

  it('ignores a show aimed at another row — including this window’s own rebroadcast', () => {
    const c = ctx()
    // This window sent `show s-2`; the desk rebroadcasts it to everyone, this window included.
    expect(handleWindowCommand({ type: 'show', targetId: 's-2', view: '/projects/1/busk' }, c)).toBe('ignored')
    expect(c.navigate).not.toHaveBeenCalled()
  })

  it('ignores every command before this window has a row', () => {
    const c = { ...ctx(), myRowId: null }
    expect(handleWindowCommand({ type: 'rename', targetId: 's-1', name: 'X' }, c)).toBe('ignored')
    expect(c.rename).not.toHaveBeenCalled()
  })

  it('navigates on a show aimed at this row', () => {
    const c = ctx()
    expect(handleWindowCommand({ type: 'show', targetId: 's-1', view: '/projects/1/busk' }, c)).toBe('navigated')
    expect(c.navigate).toHaveBeenCalledWith('/projects/1/busk')
  })

  it('declines a show while a sheet holds unsaved work, and toasts with a button that goes', () => {
    const c = { ...ctx(), unsaved: () => true }
    expect(handleWindowCommand({ type: 'show', targetId: 's-1', view: '/projects/1/busk' }, c)).toBe('declined')
    expect(c.navigate).not.toHaveBeenCalled()
    expect(toasts).toHaveLength(1)
    const [message, options] = toasts[0] as [string, { action: { label: string; onClick: () => void }; className: string }]
    expect(message).toBe('Another window asked to show Busk — you have unsaved changes')
    expect(options.action.label).toBe('Go to Busk')
    expect((toasts[0] as [string, { className: string }])[1].className).toBe('pointer-events-auto')
    options.action.onClick()
    expect(c.navigate).toHaveBeenCalledWith('/projects/1/busk')
  })

  it('reads the real dirty-sheet count when no seam is given', () => {
    const c = { myRowId: 's-1', currentView: '/projects/1/programmer', navigate: vi.fn() }
    setSheetUnsaved(Symbol('editor'), true)
    expect(handleWindowCommand({ type: 'show', targetId: 's-1', view: '/projects/1/busk' }, c)).toBe('declined')
    resetUnsavedSheets()
    expect(handleWindowCommand({ type: 'show', targetId: 's-1', view: '/projects/1/busk' }, c)).toBe('navigated')
  })

  it('renames this window locally on a rename aimed at it — the target applies it, not the desk', () => {
    const c = ctx()
    expect(handleWindowCommand({ type: 'rename', targetId: 's-1', name: 'Screen 2' }, c)).toBe('renamed')
    expect(c.rename).toHaveBeenCalledWith('Screen 2')
  })

  it('exits full screen on {on:false} and only raises the banner on {on:true}', () => {
    const c = ctx()
    expect(handleWindowCommand({ type: 'fullscreen', targetId: 's-1', on: false }, c)).toBe('exited')
    expect(c.exit).toHaveBeenCalledTimes(1)
    expect(handleWindowCommand({ type: 'fullscreen', targetId: 's-1', on: true }, c)).toBe('asked')
    expect(c.askToReturn).toHaveBeenCalledTimes(1)
    expect(c.exit).toHaveBeenCalledTimes(1)
  })

  it('applies viewOptions only while showing the view the frame names', () => {
    const busk = { type: 'viewOptions' as const, targetId: 's-1', view: '/projects/1/busk', options: { focus: 'rig' } }
    // On the Prompt Book a busk frame is ignored: the window would otherwise store a fact for a
    // view it is not showing.
    expect(handleWindowCommand(busk, ctx('/projects/1/prompt-book'))).toBe('ignored')
    expect(getBuskFocus()).toBe('split')
    // Another window's busk frame is not this window's.
    expect(handleWindowCommand({ ...busk, targetId: 's-2' }, ctx('/projects/1/busk'))).toBe('ignored')
    expect(handleWindowCommand(busk, ctx('/projects/1/busk'))).toBe('applied')
    expect(getBuskFocus()).toBe('rig')
    // A view that contributes nothing applies nothing, even addressed correctly.
    expect(handleWindowCommand({ ...busk, view: '/projects/1/looks' }, ctx('/projects/1/looks'))).toBe('ignored')
  })

  it('applies pageFollows on the busk view: false keeps the page it shows as its own, true pages with the desk again (desk-follow D6)', () => {
    const frame = (options: Record<string, string>) => ({ type: 'viewOptions' as const, targetId: 's-1', view: '/projects/1/busk', options })
    reportShowingBuskPage(7)
    expect(handleWindowCommand(frame({ pageFollows: 'false' }), ctx('/projects/1/busk'))).toBe('applied')
    expect(isFollowingBuskPage()).toBe(false)
    expect(getLocalBuskPage()).toBe(7)
    expect(handleWindowCommand(frame({ pageFollows: 'true' }), ctx('/projects/1/busk'))).toBe('applied')
    expect(isFollowingBuskPage()).toBe(true)
    // Aimed at the busk view while this window shows another, it is not applied.
    unlinkBuskPage(3)
    expect(handleWindowCommand(frame({ pageFollows: 'true' }), ctx('/projects/1/programmer'))).toBe('ignored')
    expect(isFollowingBuskPage()).toBe(false)
  })

  it('applies immersive on any of the four live views, and a busk key on none but busk (busk-chrome D9)', () => {
    const frame = (view: string, options: Record<string, string>) => ({ type: 'viewOptions' as const, targetId: 's-1', view, options })
    expect(handleWindowCommand(frame('/projects/1/prompt-book', { immersive: 'on' }), ctx('/projects/1/prompt-book'))).toBe('applied')
    expect(isImmersive()).toBe(true)
    expect(handleWindowCommand(frame('/projects/1/show', { immersive: 'off' }), ctx('/projects/1/show'))).toBe('applied')
    expect(isImmersive()).toBe(false)
    // The per-view gate still holds for it: a Show frame arriving on the Prompt Book is ignored.
    expect(handleWindowCommand(frame('/projects/1/show', { immersive: 'on' }), ctx('/projects/1/prompt-book'))).toBe('ignored')
    expect(isImmersive()).toBe(false)
    // A busk key on the Prompt Book: the frame is taken (the view contributes) but the key is not.
    expect(handleWindowCommand(frame('/projects/1/prompt-book', { focus: 'rig' }), ctx('/projects/1/prompt-book'))).toBe('applied')
    expect(getBuskFocus()).toBe('split')
    // The zoom on the Prompt Book, and only there (hall-notes D14).
    expect(handleWindowCommand(frame('/projects/1/prompt-book', { zoom: '200' }), ctx('/projects/1/prompt-book'))).toBe('applied')
    expect(getPromptBookZoom()).toBe(200)
    expect(handleWindowCommand(frame('/projects/1/show', { zoom: '50' }), ctx('/projects/1/show'))).toBe('applied')
    expect(getPromptBookZoom()).toBe(200)
    // Both at once on busk.
    expect(handleWindowCommand(frame('/projects/1/busk', { focus: 'rig', immersive: 'on' }), ctx('/projects/1/busk'))).toBe('applied')
    expect(getBuskFocus()).toBe('rig')
    expect(isImmersive()).toBe(true)
  })
})

describe('handleWindowCommand — the Stage view’s viewpoint (stage-view plan session 1)', () => {
  const ctx = (currentView: string) => ({ myRowId: 's-1', currentView, navigate: vi.fn() })
  const frame = (view: string, options: Record<string, string>) => ({ type: 'viewOptions' as const, targetId: 's-1', view, options })

  it('moves the camera on a Stage window, and only there', () => {
    expect(handleWindowCommand(frame('/projects/1/stage', { viewpoint: 'plan' }), ctx('/projects/1/stage'))).toBe('applied')
    expect(stageViewpoint()).toBe('plan')
    // A Stage frame arriving on the busk view is a statement about a view this window left.
    expect(handleWindowCommand(frame('/projects/1/stage', { viewpoint: 'front' }), ctx('/projects/1/busk'))).toBe('ignored')
    expect(stageViewpoint()).toBe('plan')
  })

  it('ignores a value outside the vocabulary, and takes no immersive — Stage is not a live view', () => {
    setStageViewpoint('side')
    expect(handleWindowCommand(frame('/projects/1/stage', { viewpoint: 'row-f', immersive: 'on' }), ctx('/projects/1/stage'))).toBe('applied')
    expect(stageViewpoint()).toBe('side')
    expect(isImmersive()).toBe(false)
  })

  it("sets the vis source on a Stage window — a Screens row's Source segment — and ignores one outside the four (session 3)", () => {
    expect(handleWindowCommand(frame('/projects/1/stage', { source: 'nextGo' }), ctx('/projects/1/stage'))).toBe('applied')
    expect(visSource()).toBe('nextGo')
    expect(handleWindowCommand(frame('/projects/1/stage', { source: 'preview' }), ctx('/projects/1/stage'))).toBe('applied')
    expect(visSource()).toBe('nextGo')
    expect(handleWindowCommand(frame('/projects/1/stage', { source: 'output' }), ctx('/projects/1/busk'))).toBe('ignored')
    expect(visSource()).toBe('nextGo')
  })
})

describe('handleWindowCommand — the Programmer’s table (tables-colours plan D1)', () => {
  const ctx = (currentView: string) => ({ myRowId: 's-1', currentView, navigate: vi.fn() })
  const frame = (view: string, options: Record<string, string>) => ({ type: 'viewOptions' as const, targetId: 's-1', view, options })

  it('sets the table on a window on the Programmer, and only there', () => {
    expect(handleWindowCommand(frame('/projects/1/programmer', { table: 'stack' }), ctx('/projects/1/programmer'))).toBe('applied')
    expect(getProgrammerTable()).toBe('stack')
    expect(handleWindowCommand(frame('/projects/1/programmer', { table: 'fx' }), ctx('/projects/1/show'))).toBe('ignored')
    expect(getProgrammerTable()).toBe('stack')
    expect(handleWindowCommand(frame('/projects/1/programmer', { table: 'looks' }), ctx('/projects/1/programmer'))).toBe('applied')
    expect(getProgrammerTable()).toBe('stack')
  })

  it('ignores a frame naming another project’s programmer (timeline-rig plan D2)', () => {
    expect(handleWindowCommand(frame('/projects/2/programmer', { table: 'fx' }), ctx('/projects/1/programmer'))).toBe('ignored')
    expect(getProgrammerTable()).toBe('values')
  })

  it('turns the FX tab to Selection with the FX picked, Open in FX editor’s frame (timeline-rig plan D1)', () => {
    setFxTabView('all')
    setPickedFx(null)
    const options = { table: 'fx', fxView: 'selection', fxPicked: '42' }
    expect(handleWindowCommand(frame('/projects/1/programmer', options), ctx('/projects/1/programmer'))).toBe('applied')
    expect(getProgrammerTable()).toBe('fx')
    expect(getPickedFx()).toBe(42)
    expect(getFxTabView()).toBe('selection')
    expect(handleWindowCommand(frame('/projects/1/programmer', { fxView: 'grid', fxPicked: 'x' }), ctx('/projects/1/programmer'))).toBe('applied')
    expect(getPickedFx()).toBe(42)
    expect(getFxTabView()).toBe('selection')
  })
})

describe('handleWindowCommand — windows.follow (desk-follow D4)', () => {
  const ctx = (currentView: string, focus: string, following: boolean) => {
    const state = { following }
    return {
      state,
      myRowId: 's-1',
      currentView,
      navigate: vi.fn(),
      focus: () => focus,
      following: () => state.following,
      setFollow: vi.fn((on: boolean) => {
        state.following = on
      }),
      reannounce: vi.fn(),
    }
  }
  const follow = (on: boolean, targetId = 's-1') => ({ type: 'follow' as const, targetId, on })

  it('unlinks and relinks this window, and leaves the re-announce to the flag that moved', () => {
    const c = ctx('/projects/1/programmer', 'split', true)
    expect(handleWindowCommand(follow(false), c)).toBe('followed')
    expect(c.setFollow).toHaveBeenLastCalledWith(false)
    expect(handleWindowCommand(follow(true), c)).toBe('followed')
    expect(c.setFollow).toHaveBeenLastCalledWith(true)
    // Both moved the flag, so the announce effect carries them; nothing is re-sent here.
    expect(c.reannounce).not.toHaveBeenCalled()
  })

  it('refuses an unlink on the busk view in Rig or Pads focus, and re-announces so the row corrects', () => {
    for (const focus of ['rig', 'pads']) {
      const c = ctx('/projects/1/busk', focus, true)
      expect(handleWindowCommand(follow(false), c), focus).toBe('refused')
      expect(c.setFollow).not.toHaveBeenCalled()
      expect(c.reannounce).toHaveBeenCalledTimes(1)
    }
    // Split is free, and so is Pads' stored focus on another view: the rule is the busk view's.
    expect(handleWindowCommand(follow(false), ctx('/projects/1/busk', 'split', true))).toBe('followed')
    expect(handleWindowCommand(follow(false), ctx('/projects/1/programmer', 'pads', true))).toBe('followed')
  })

  it('does not re-snapshot a window that is already local, and re-announces the unchanged flag', () => {
    const c = ctx('/projects/1/programmer', 'split', false)
    expect(handleWindowCommand(follow(false), c)).toBe('followed')
    expect(c.setFollow).not.toHaveBeenCalled()
    expect(c.reannounce).toHaveBeenCalledTimes(1)
  })

  it('ignores a follow aimed at another row', () => {
    const c = ctx('/projects/1/programmer', 'split', true)
    expect(handleWindowCommand(follow(false, 's-2'), c)).toBe('ignored')
    expect(c.setFollow).not.toHaveBeenCalled()
    expect(c.reannounce).not.toHaveBeenCalled()
  })
})

describe('the mounted bridge', () => {
  it('navigates this window on a rebroadcast show that names its row, and not another’s', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1'), row('s-2', 'w-2', 'Screen 2')]
    const view = mountBridge()
    await waitFor(() => expect(windowsWs.commandCallback).not.toBeNull())

    act(() => {
      windowsWs.command({ type: 'show', targetId: 's-2', view: '/projects/1/busk' })
    })
    expect(view.getByTestId('path')).toHaveTextContent('/projects/1/programmer')

    act(() => {
      windowsWs.command({ type: 'show', targetId: 's-1', view: '/projects/1/busk' })
    })
    await waitFor(() => expect(view.getByTestId('path')).toHaveTextContent('/projects/1/busk'))
  })

  it('applies a rename to itself and re-announces under the new name', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1')]
    mountBridge()
    await waitFor(() => expect(windowsWs.commandCallback).not.toBeNull())
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    act(() => {
      windowsWs.command({ type: 'rename', targetId: 's-1', name: 'Desk left' })
    })
    expect(identity.renamed).toEqual(['Desk left'])
    // The rename is not applied server-side: this tab renames itself and the announce effect —
    // keyed on the name — carries it back. That round trip is what makes the new name survive
    // this tab's reload, so it is the half worth asserting.
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect(windowsWs.announced[1]).toMatchObject({ name: 'Desk left' })
  })

  it('exits full screen on {on:false} and raises the banner on {on:true}', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1')]
    const exit = vi.fn(async () => {})
    Object.defineProperty(document, 'fullscreenElement', { configurable: true, get: () => document.documentElement })
    document.exitFullscreen = exit
    mountBridge()
    await waitFor(() => expect(windowsWs.commandCallback).not.toBeNull())
    act(() => {
      windowsWs.command({ type: 'fullscreen', targetId: 's-1', on: false })
    })
    await waitFor(() => expect(exit).toHaveBeenCalledTimes(1))

    Object.defineProperty(document, 'fullscreenElement', { configurable: true, get: () => null })
    resetFullscreenState()
    act(() => {
      windowsWs.command({ type: 'fullscreen', targetId: 's-1', on: true })
    })
    expect(getFullscreenState().wanted).toBe(true)
    expect(exit).toHaveBeenCalledTimes(1)
  })

  it('flips the sheet on {sheet: toggle} aimed at this row on the busk view, and re-announces', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1', '/projects/1/busk')]
    // A desk window: below `md` the toggle unfolds onto Colour, since the overlay offers no Speed
    // tab. The bridge is what this test is about, so it states the board rather than leaving it to
    // jsdom's viewport.
    vi.stubGlobal('matchMedia', (query: string) => ({
      matches: query.startsWith('(min-width'),
      media: query,
      addEventListener: () => {},
      removeEventListener: () => {},
      addListener: () => {},
      removeListener: () => {},
      onchange: null,
      dispatchEvent: () => false,
    }))
    setBuskSheet('speed')
    mountBridge('/projects/1/busk')
    await waitFor(() => expect(windowsWs.commandCallback).not.toBeNull())
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    act(() => {
      windowsWs.command({ type: 'viewOptions', targetId: 's-1', view: '/projects/1/busk', options: { sheet: 'toggle' } })
    })
    expect(getBuskSheet()).toBe('none')
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect((windowsWs.announced[1] as { viewOptions: Record<string, string> }).viewOptions).toMatchObject({ sheet: 'none' })
    act(() => {
      windowsWs.command({ type: 'viewOptions', targetId: 's-1', view: '/projects/1/busk', options: { sheet: 'toggle' } })
    })
    expect(getBuskSheet()).toBe('speed')
  })

  it('unlinks onto the desk’s selection on a follow off, and relinks on a follow on — re-announcing both', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1')]
    selectionWs.last = { targets: [{ type: 'group', key: 'Front' }], families: ['COLOUR'] }
    mountBridge()
    await waitFor(() => expect(windowsWs.commandCallback).not.toBeNull())
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    act(() => {
      windowsWs.command({ type: 'follow', targetId: 's-1', on: false })
    })
    expect(isFollowingDesk()).toBe(false)
    expect(getLocalSelection()).toEqual({ targets: [{ type: 'group', key: 'Front' }], families: ['COLOUR'] })
    await waitFor(() => expect(windowsWs.announced).toHaveLength(2))
    expect(windowsWs.announced[1]).toMatchObject({ follows: false })
    act(() => {
      windowsWs.command({ type: 'follow', targetId: 's-1', on: true })
    })
    expect(isFollowingDesk()).toBe(true)
    await waitFor(() => expect(windowsWs.announced).toHaveLength(3))
    expect(windowsWs.announced[2]).toMatchObject({ follows: true })
  })

  it('refuses a follow off in Pads focus and re-sends the unchanged announce', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1', '/projects/1/busk')]
    setBuskFocus('pads')
    mountBridge('/projects/1/busk')
    await waitFor(() => expect(windowsWs.commandCallback).not.toBeNull())
    await waitFor(() => expect(windowsWs.announced).toHaveLength(1))
    act(() => {
      windowsWs.command({ type: 'follow', targetId: 's-1', on: false })
    })
    expect(isFollowingDesk()).toBe(true)
    expect(windowsWs.announced).toHaveLength(2)
    expect(windowsWs.announced[1]).toEqual(windowsWs.announced[0])
  })

  it('applies a focus arm after a show that moved it onto the busk view — two frames in a row', async () => {
    windowsWs.last = [row('s-1', 'w-1', 'Screen 1')]
    const view = mountBridge()
    await waitFor(() => expect(windowsWs.commandCallback).not.toBeNull())
    act(() => {
      windowsWs.command({ type: 'show', targetId: 's-1', view: '/projects/1/busk' })
    })
    await waitFor(() => expect(view.getByTestId('path')).toHaveTextContent('/projects/1/busk'))
    act(() => {
      windowsWs.command({ type: 'viewOptions', targetId: 's-1', view: '/projects/1/busk', options: { focus: 'pads' } })
    })
    expect(getBuskFocus()).toBe('pads')
  })
})
