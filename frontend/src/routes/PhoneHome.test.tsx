// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ProjectSummary } from '@/api/projectApi'
import type { ArtNetReachability } from '@/api/artNetWsApi'
import type { VenueHoldState } from '@/api/venueHoldApi'
import type { CueStack } from '@/api/cueStacksApi'
import { NO_CHECK, type CheckState } from '@/api/checkWsApi'
import type { FixturePatch } from '@/api/patchApi'
import { TooltipProvider } from '@/components/ui/tooltip'
import { MobileDrawerContext } from '@/components/mobileDrawerContext'
import { PhoneChromeContext } from '@/components/phone/phoneChromeContext'
import { resetShowPositionStore, setShowPosition } from '@/lib/showPosition'
import { DEFAULT_PROGRAMMER_FADE, setProgrammerFade } from '@/lib/programmerFade'

/**
 * Phone home: `/` lands a phone on it and a desk on the project's home;
 * its card reads the show on the rig, the output and the programmer, with Clear; its tiles are Check,
 * Notes, Control, Show, Busk and Full desk, muted off the rig and absent for a view the project has not got, Check outlined
 * while a check is up; and the shell's strip says when the desk is lost.
 */

let phone = false
let projects: ProjectSummary[] = []
let currentLoading = false
let connected = true
let hold: VenueHoldState = { projectId: null, held: false, pinned: null, installed: null, runAgainst: false }
let grandMaster = 100
let reachability: ArtNetReachability | null = null
let programmer = { entryCount: 0, blind: false }
let stacks: CueStack[] = []
const stackQueries: { id: number; skip?: boolean }[] = []
const reconnect = vi.fn()
let remote = false
let rigSafety: { blackout: boolean; projectId: number | null; ready?: boolean } = { blackout: false, projectId: null }
let check: CheckState = NO_CHECK
const PATCHES = [{ key: 'lx1-c', displayName: 'LX1 Fresnel C' }] as FixturePatch[]
let notes: { id: number; resolvedAt: string | null }[] | undefined = []
let programmerHasContent = true
const clear = vi.fn()
const groupQueries: { skip?: boolean }[] = []

vi.mock('@/hooks/usePhone', () => ({ usePhone: () => phone }))
vi.mock('@/store/projects', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/projects')>()),
  useProjectListQuery: () => ({ data: projects, isError: false }),
  useCurrentProjectQuery: () => ({ data: projects.find((p) => p.isCurrent), isLoading: currentLoading }),
}))
vi.mock('@/store/auth', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/auth')>()),
  useAuthStatusQuery: () => ({ data: { user: { displayName: 'Chris', role: 'ADMIN' } } }),
}))
vi.mock('@/store/status', () => ({
  useIsDeskConnected: () => connected,
  useReconnectMutation: () => [reconnect],
}))
vi.mock('@/store/venueHold', () => ({ useVenueHold: () => hold }))
vi.mock('@/store/rigSafety', () => ({ useRigSafety: () => rigSafety }))
vi.mock('@/store/grandMaster', () => ({ useGrandMasterLevel: () => grandMaster }))
vi.mock('@/store/artNet', () => ({ useArtNetReachability: () => reachability }))
vi.mock('@/store/programmer', () => ({ useProgrammerSummaryQuery: () => ({ data: programmer }) }))
vi.mock('@/store/cueStacks', () => ({
  useProjectCueStackListQuery: (id: number, opts?: { skip?: boolean }) => {
    stackQueries.push({ id, skip: opts?.skip })
    return { data: opts?.skip ? undefined : stacks }
  },
}))
vi.mock('@/store/cues', () => ({ useProjectCueNameQuery: () => ({ data: null }) }))
vi.mock('@/store/cueHolds', () => ({ useCueHolds: () => ({ projectId: null, cues: [] }) }))
vi.mock('@/store/check', () => ({
  useCheck: () => check,
  useEndCheckMutation: () => [vi.fn(), { isLoading: false }],
}))
vi.mock('@/store/patches', () => ({ useVisiblePatchListQuery: () => ({ data: PATCHES }) }))
vi.mock('@/store/fixtureNotes', () => ({ useFixtureNoteListQuery: () => ({ data: notes }) }))
vi.mock('@/store/groups', () => ({
  useGroupListQuery: (_arg: undefined, opts?: { skip?: boolean }) => {
    groupQueries.push({ skip: opts?.skip })
    return { data: opts?.skip ? undefined : [{ name: 'Front wash' }, { name: 'LX2 Orbits' }] }
  },
}))
vi.mock('@/components/programmer/useProgrammerContent', () => ({
  useProgrammerContent: () => ({ hasContent: programmerHasContent }),
}))
vi.mock('@/components/programmer/useProgrammerClear', () => ({ useProgrammerClear: () => clear }))
vi.mock('@/hooks/useProgrammerBlind', () => ({ useProgrammerBlind: () => false }))
vi.mock('@/components/appBar/DeskName', () => ({ useDeskName: () => 'Hall desk' }))
vi.mock('@/lib/remoteMode', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/remoteMode')>()),
  isRemoteMode: () => remote,
}))

const { PhoneHome, PhoneRedirect } = await import('./PhoneHome')
const { ProjectHomeRedirect } = await import('./ProjectHome')

const show = (id: number, name: string, extra: Partial<ProjectSummary> = {}): ProjectSummary => ({
  id,
  name,
  description: null,
  isCurrent: false,
  kind: 'SHOW',
  ...extra,
})
const SLEEPING_BEAUTY = show(18, 'Sleeping Beauty', { isCurrent: true })
const PANTO = show(22, 'Panto')
const TCH_VENUE = show(16, 'TCH venue', { kind: 'VENUE' })

function Where() {
  return <div data-testid="where">{useLocation().pathname}</div>
}

function draw(path: string) {
  return render(
    <TooltipProvider>
      <MemoryRouter initialEntries={[path]}>
        <MobileDrawerContext.Provider value={() => {}}>
          <PhoneChromeContext.Provider value="/projects/18/phone">
            <Routes>
              <Route path="/" element={<ProjectHomeRedirect />} />
              <Route path="/phone" element={<PhoneRedirect />} />
              <Route path="/projects/:projectId/phone" element={<PhoneHome />} />
              <Route path="*" element={null} />
            </Routes>
          </PhoneChromeContext.Provider>
        </MobileDrawerContext.Provider>
        <Where />
      </MemoryRouter>
    </TooltipProvider>,
  )
}

const tile = (id: string) => document.querySelector<HTMLAnchorElement>(`[data-phone-tile="${id}"]`)
const row = (fact: string) => document.querySelector(`[data-status-row="${fact}"]`)

beforeEach(() => {
  phone = false
  projects = [SLEEPING_BEAUTY, PANTO, TCH_VENUE]
  currentLoading = false
  connected = true
  hold = { projectId: null, held: false, pinned: null, installed: null, runAgainst: false }
  grandMaster = 100
  reachability = { polling: true, controllers: ['a', 'b', 'c', 'd'].map((address) => ({ address, state: 'REACHABLE' as const })) }
  programmer = { entryCount: 3, blind: false }
  stacks = Array.from({ length: 8 }, (_, i) => ({ id: i + 1 }) as CueStack)
  stackQueries.length = 0
  remote = false
  rigSafety = { blackout: false, projectId: null }
  check = NO_CHECK
  notes = []
  programmerHasContent = true
  clear.mockReset()
  groupQueries.length = 0
  setProgrammerFade(DEFAULT_PROGRAMMER_FADE)
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {})
})

afterEach(() => {
  // Unmounted while `pause` is still stubbed: jsdom has no media playback.
  cleanup()
  vi.restoreAllMocks()
})

describe('where / lands', () => {
  it('lands a phone on the current project’s Phone home', () => {
    phone = true
    draw('/')
    expect(screen.getByTestId('where')).toHaveTextContent('/projects/18/phone')
  })

  it('lands a desk on the current project’s home, as before', () => {
    draw('/')
    expect(screen.getByTestId('where')).toHaveTextContent(/^\/projects\/18$/)
  })

  it('lands either on the projects list with nothing on the rig', () => {
    projects = [PANTO]
    phone = true
    draw('/')
    expect(screen.getByTestId('where')).toHaveTextContent(/^\/projects$/)
  })

  it('sends a bare /phone to the current project, or the list', () => {
    draw('/phone')
    expect(screen.getByTestId('where')).toHaveTextContent('/projects/18/phone')
  })
})

describe('Phone home', () => {
  it('leads with the show on the rig: Live, Output and Programmer', () => {
    draw('/projects/18/phone')
    const card = document.querySelector('[data-rig-card]') as HTMLElement
    expect(within(card).getByText('Sleeping Beauty')).toBeInTheDocument()
    expect(within(card).getByText('On the rig')).toBeInTheDocument()
    expect(card.querySelector('[data-rig-dot="sending"]')).not.toBeNull()
    expect(row('live')).toHaveTextContent('No cue live')
    expect(row('output')).toHaveTextContent('Sending · GM 100% · 4 of 4 controllers')
    expect(row('programmer')).toHaveTextContent('3 values')
    expect(screen.getByText('Hall desk')).toBeInTheDocument()
    expect(screen.getByText('Connected')).toBeInTheDocument()
  })

  it('says a held rig is held, and the grand master below full', () => {
    hold = { projectId: 18, held: true, pinned: 7, installed: 8, runAgainst: false }
    grandMaster = 40
    draw('/projects/18/phone')
    expect(row('output')).toHaveTextContent('Held by its venue · GM 40%')
  })

  it('opens Check, Notes, Control, Show, Busk and Full desk, with Show’s stacks on its face', () => {
    draw('/projects/18/phone')
    expect([...document.querySelectorAll('[data-phone-tile]')].map((t) => t.getAttribute('data-phone-tile'))).toEqual([
      'check',
      'notes',
      'control',
      'program',
      'fx',
      'full-desk',
    ])
    expect(tile('program')).toHaveTextContent('8 stacks')
    expect(tile('fx')!.getAttribute('href')).toBe('/projects/18/busk')
    expect(tile('full-desk')!.getAttribute('href')).toBe('/projects/18')
    expect(tile('program')!.hasAttribute('data-off-rig')).toBe(false)
  })

  it('outlines Check while a check is up, naming the fixture and where it is', () => {
    draw('/projects/18/phone')
    expect(tile('check')!.getAttribute('href')).toBe('/projects/18/phone/check')
    expect(tile('check')).toHaveTextContent('One light at a time')
    expect(tile('check')!.hasAttribute('data-outlined')).toBe(false)
    cleanup()

    check = { ...NO_CHECK, projectId: 18, active: true, list: ['lx1-a', 'lx1-c'], current: 'lx1-c', startedBy: 'Chris' }
    draw('/projects/18/phone')
    expect(tile('check')).toHaveTextContent('2 of 2 · LX1 Fresnel C up')
    expect(tile('check')!.hasAttribute('data-outlined')).toBe(true)
  })

  it('counts the rig’s fixtures and groups on the Control tile', () => {
    draw('/projects/18/phone')
    expect(tile('control')!.getAttribute('href')).toBe('/projects/18/phone/control')
    expect(tile('control')).toHaveTextContent('1 fixture · 2 groups')
    expect(tile('control')!.hasAttribute('data-off-rig')).toBe(false)
  })

  it('clears the programmer from its row, at once and at the programmer’s fade', () => {
    act(() => setProgrammerFade('2000'))
    draw('/projects/18/phone')
    const button = within(row('programmer') as HTMLElement).getByRole('button', { name: 'Clear' })
    fireEvent.click(button)
    expect(clear).toHaveBeenCalledWith(2000)
  })

  it('offers Clear only while the programmer holds something, and not while the desk is lost', () => {
    programmerHasContent = false
    draw('/projects/18/phone')
    expect(within(row('programmer') as HTMLElement).queryByRole('button', { name: 'Clear' })).toBeNull()
    cleanup()

    programmerHasContent = true
    connected = false
    draw('/projects/18/phone')
    expect(within(row('programmer') as HTMLElement).getByRole('button', { name: 'Clear' })).toBeDisabled()
  })

  it('counts the desk’s open notes on the Notes tile, which needs no rig', () => {
    notes = [
      { id: 1, resolvedAt: null },
      { id: 2, resolvedAt: null },
      { id: 3, resolvedAt: '2026-12-01T10:00:00Z' },
    ]
    draw('/projects/22/phone')
    expect(tile('notes')!.getAttribute('href')).toBe('/projects/22/phone/notes')
    expect(tile('notes')).toHaveTextContent('2 open')
    expect(tile('notes')!.hasAttribute('data-off-rig')).toBe(false)
    cleanup()

    notes = [{ id: 3, resolvedAt: '2026-12-01T10:00:00Z' }]
    draw('/projects/16/phone')
    expect(tile('notes')).toHaveTextContent('None open')
  })

  it('opens Show at the stack and cue this window last had open, following it as it moves', () => {
    window.sessionStorage.clear()
    resetShowPositionStore()
    draw('/projects/18/phone')
    expect(tile('program')!.getAttribute('href')).toBe('/projects/18/show')
    act(() => setShowPosition(18, { stackId: 3, cueId: 9 }))
    expect(tile('program')!.getAttribute('href')).toBe('/projects/18/show/stacks/3?cue=9')
    act(() => setShowPosition(18, null))
    resetShowPositionStore()
  })

  it('mutes the live views’ tiles off the rig, and reads none of their counts', () => {
    draw('/projects/22/phone')
    expect(screen.getByText('Panto isn’t on the rig.')).toBeInTheDocument()
    // The card still names the show that is on the rig.
    expect(within(document.querySelector('[data-rig-card]') as HTMLElement).getByText('Sleeping Beauty')).toBeInTheDocument()
    for (const id of ['check', 'control', 'program', 'fx']) {
      expect(tile(id)!.hasAttribute('data-off-rig')).toBe(true)
      expect(tile(id)).toHaveTextContent('Needs the project on the rig')
    }
    // Off the rig the tile still goes to the view, whose route draws the *not on the rig* page.
    expect(tile('program')!.getAttribute('href')).toMatch(/^\/projects\/22\/show/)
    expect(tile('full-desk')!.hasAttribute('data-off-rig')).toBe(false)
    expect(stackQueries.filter((q) => q.id === 22).every((q) => q.skip)).toBe(true)
    expect(groupQueries.every((q) => q.skip)).toBe(true)
  })

  it('draws no tile for a view a venue has not got', () => {
    draw('/projects/16/phone')
    expect(tile('program')).toBeNull()
    expect(tile('fx')).toBeNull()
    expect(tile('check')).not.toBeNull()
    expect(tile('control')).not.toBeNull()
    expect(tile('full-desk')).not.toBeNull()
  })

  it('names the user, and does not claim the screen stays awake over http', () => {
    draw('/projects/18/phone')
    const foot = document.querySelector('[data-phone-home-foot]') as HTMLElement
    expect(foot).toHaveTextContent('Chris')
    expect(foot).toHaveTextContent('Set Auto-Lock to Never')
  })

  it('says nothing is on the rig when nothing is', () => {
    projects = [PANTO]
    draw('/projects/22/phone')
    expect(document.querySelector('[data-rig-card]')).toHaveTextContent('Nothing on the rig')
  })
})

describe('the phone shell', () => {
  it('draws the lost-desk strip while the socket is not open, and retries on a tap', () => {
    connected = false
    draw('/projects/18/phone')
    const strip = screen.getByRole('alert')
    expect(strip).toHaveTextContent('Lost the desk. Retrying…')
    fireEvent.click(within(strip).getByRole('button', { name: 'Retry now' }))
    expect(reconnect).toHaveBeenCalled()
    expect(document.querySelector('[data-phone-shell]')!.hasAttribute('data-desk-lost')).toBe(true)
  })

  it('draws no strip while connected', () => {
    draw('/projects/18/phone')
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('says Remote in a remote session', () => {
    remote = true
    draw('/projects/18/phone')
    expect(screen.getByText('Remote')).toBeInTheDocument()
  })

  it('carries Blind · venue and the end-of-night chip in its header, as the banners are not drawn', () => {
    draw('/projects/18/phone')
    const header = document.querySelector('[data-phone-shell] header') as HTMLElement
    expect(header.querySelector('[data-venue-held]')).toBeNull()
    expect(header.querySelector('[data-rig-safety-chip]')).toBeNull()
    cleanup()

    hold = { projectId: 18, held: true, pinned: 7, installed: 8, runAgainst: false }
    rigSafety = { blackout: true, projectId: 18, ready: false }
    draw('/projects/18/phone')
    const held = document.querySelector('[data-phone-shell] header') as HTMLElement
    expect(within(held).getByText('Blind · venue')).toBeInTheDocument()
    expect(within(held).getByText('Blacked out')).toBeInTheDocument()
  })

  it('carries the Check chip while a check is up', () => {
    check = { ...NO_CHECK, projectId: 18, active: true, list: ['lx1-c'], current: 'lx1-c', startedBy: 'Chris' }
    draw('/projects/18/phone')
    const header = document.querySelector('[data-phone-shell] header') as HTMLElement
    expect(header.querySelector('[data-check-chip]')).toHaveTextContent('Check · LX1 Fresnel C · Alone · Chris')
  })

  it('has the drawer’s button on Phone home rather than Home', () => {
    draw('/projects/18/phone')
    expect(screen.getByRole('button', { name: 'Open navigation' })).toBeInTheDocument()
    expect(document.querySelector('[data-phone-home-link]')).toBeNull()
  })
})
