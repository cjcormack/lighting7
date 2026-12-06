// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import { NO_CHECK, type CheckState } from '@/api/checkWsApi'
import type { FixtureNote } from '@/store/fixtureNotes'
import { TooltipProvider } from '@/components/ui/tooltip'
import { PhoneChromeContext } from '@/components/phone/phoneChromeContext'

/**
 * The Notes view against a fake desk: Open and Done, grouped by bar through the rig with *Not in this
 * rig* last, every note under its label with nothing on the rig, the tick, the reopen, the delete, and a
 * fixture's name starting Check there.
 */

let notes: FixtureNote[] = []
let current: { id: number } | null = { id: 18 }
let connected = true
let check: CheckState = NO_CHECK
const update = vi.fn()
const remove = vi.fn()
const start = vi.fn()
const goTo = vi.fn()

const LX1 = { uuid: 'r-lx1', name: 'LX1', sortOrder: 1 } as RiggingDto
const PATCHES = [
  { uuid: 'p-a', key: 'lx1-a', displayName: 'LX1 Fresnel A', riggingUuid: 'r-lx1', sortOrder: 1, universe: 0, startChannel: 1 },
  { uuid: 'p-floor', key: 'floor', displayName: 'Floor can', riggingUuid: null, sortOrder: 2, universe: 0, startChannel: 9 },
] as FixturePatch[]
let patches = PATCHES

vi.mock('@/store/fixtureNotes', () => ({
  useFixtureNoteListQuery: () => ({ data: notes, isError: false }),
  useUpdateFixtureNoteMutation: () => [update, { isLoading: false }],
  useDeleteFixtureNoteMutation: () => [remove, { isLoading: false }],
}))
vi.mock('@/store/projects', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/projects')>()),
  useCurrentProjectQuery: () => ({ data: current, isLoading: false }),
  useProjectListQuery: () => ({ data: [{ id: 18, name: 'Sleeping Beauty', description: null, isCurrent: current != null, kind: 'SHOW' }], isError: false }),
}))
vi.mock('@/store/patches', () => ({
  usePatchListQuery: (_id: number, opts?: { skip?: boolean }) => ({ data: opts?.skip ? undefined : patches }),
  useVisiblePatchListQuery: () => ({ data: patches }),
}))
vi.mock('@/store/riggings', () => ({
  useRiggingListQuery: (_id: number, opts?: { skip?: boolean }) => ({ data: opts?.skip ? undefined : [LX1] }),
}))
vi.mock('@/store/status', () => ({
  useIsDeskConnected: () => connected,
  useReconnectMutation: () => [vi.fn()],
}))
vi.mock('@/store/check', () => ({
  useCheck: () => check,
  useStartCheckMutation: () => [start, { isLoading: false }],
  useGoToCheckMutation: () => [goTo, { isLoading: false }],
  useEndCheckMutation: () => [vi.fn(), { isLoading: false }],
}))
vi.mock('@/store/venueHold', () => ({ useVenueHold: () => ({ projectId: null, held: false }) }))
vi.mock('@/components/venue/VenueHeldChip', () => ({ VenueHeldChip: () => null }))
vi.mock('@/components/rigSafety/RigSafetyBanner', () => ({ RigSafetyImmersiveChip: () => null }))

const { PhoneNotes } = await import('./PhoneNotes')

const note = (id: number, patchUuid: string, over: Partial<FixtureNote> = {}): FixtureNote => ({
  id,
  patchUuid,
  fixtureLabel: 'Old name',
  kind: 'LAMP',
  text: null,
  createdAt: `2026-12-0${id}T10:00:00Z`,
  createdBy: 'Sam',
  resolvedAt: null,
  ...over,
})

function draw() {
  return render(
    <TooltipProvider>
      <MemoryRouter initialEntries={['/projects/18/phone/notes']}>
        <PhoneChromeContext.Provider value="/projects/18/phone">
          <Routes>
            <Route path="/projects/:projectId/phone/notes" element={<PhoneNotes />} />
            <Route path="/projects/:projectId/phone/check" element={<p data-testid="check-view" />} />
          </Routes>
        </PhoneChromeContext.Provider>
      </MemoryRouter>
    </TooltipProvider>,
  )
}

const sections = () =>
  [...document.querySelectorAll<HTMLElement>('[data-notes-section]')].map((s) => s.getAttribute('data-notes-section'))
const noteRow = (id: number) => document.querySelector(`[data-note="${id}"]`) as HTMLElement

beforeEach(() => {
  notes = [
    note(1, 'p-a', { text: 'flickers' }),
    note(2, 'p-floor', { kind: 'GEL' }),
    note(3, 'p-gone', { fixtureLabel: 'Struck PAR', kind: 'DATA' }),
    note(4, 'p-a', { kind: 'FOCUS', resolvedAt: '2026-12-05T10:00:00Z', resolvedBy: 'Chris' }),
  ]
  current = { id: 18 }
  connected = true
  check = NO_CHECK
  patches = PATCHES
  for (const fn of [update, remove, start, goTo]) {
    fn.mockReset()
    fn.mockReturnValue({ unwrap: () => Promise.resolve({}) })
  }
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {})
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

describe('Notes on a phone', () => {
  it('groups the open notes by bar through the rig, with Not in this rig last', () => {
    draw()
    expect(screen.getByRole('button', { name: 'Open · 3' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'Done · 1' })).toBeInTheDocument()
    expect(sections()).toEqual(['LX1', 'On no bar', 'Not in this rig'])
    expect(noteRow(1)).toHaveTextContent('Lamp · flickers')
    expect(noteRow(4)).toBeNull()
    expect(within(document.querySelector('[data-notes-section="Not in this rig"]') as HTMLElement).getByText('Struck PAR')).toBeInTheDocument()
  })

  it('lists every note under its own name with nothing on the rig', () => {
    current = null
    draw()
    expect(sections()).toEqual([''])
    expect(screen.getByText('Struck PAR')).toBeInTheDocument()
    expect(screen.getAllByText('Old name')).toHaveLength(2)
    expect(screen.queryByRole('button', { name: 'Old name' })).toBeNull()
  })

  it('ticks an open note done, and a tap on a done one reopens it', () => {
    draw()
    fireEvent.click(within(noteRow(1)).getByRole('button', { name: 'Done' }))
    expect(update).toHaveBeenCalledWith({ id: 1, resolved: true })
    fireEvent.click(screen.getByRole('button', { name: 'Done · 1' }))
    expect(noteRow(4)).toHaveTextContent('Done · Chris')
    fireEvent.click(within(noteRow(4)).getByRole('button', { name: 'Reopen Focus' }))
    expect(update).toHaveBeenLastCalledWith({ id: 4, resolved: false })
  })

  it('deletes a note from its menu', async () => {
    draw()
    const trigger = within(noteRow(2)).getByRole('button', { name: 'Note actions' })
    fireEvent.pointerDown(trigger, { button: 0, ctrlKey: false })
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Delete note' }))
    expect(remove).toHaveBeenCalledWith(2)
  })

  it('starts Check at a fixture from its name, or goes to it in a running check', async () => {
    draw()
    fireEvent.click(screen.getByRole('button', { name: 'LX1 Fresnel A' }))
    expect(start).toHaveBeenCalledWith({ projectId: 18, at: 'lx1-a' })
    await waitFor(() => expect(screen.getByTestId('check-view')).toBeInTheDocument())
    cleanup()

    check = { ...NO_CHECK, projectId: 18, active: true, list: ['lx1-a', 'floor'], current: 'lx1-a' }
    draw()
    fireEvent.click(screen.getByRole('button', { name: 'Floor can' }))
    expect(goTo).toHaveBeenCalledWith({ projectId: 18, key: 'floor' })
    expect(start).toHaveBeenCalledTimes(1)
  })

  it('offers Check only where it can go: a key in the check’s list, else no infrastructure', () => {
    check = { ...NO_CHECK, projectId: 18, active: true, list: ['lx1-a'], apart: ['floor'], current: 'lx1-a' }
    draw()
    expect(screen.getByRole('button', { name: 'LX1 Fresnel A' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Floor can' })).toBeNull()
    cleanup()

    check = { ...NO_CHECK, projectId: 18, list: ['lx1-a'] }
    draw()
    expect(screen.queryByRole('button', { name: 'Floor can' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: 'LX1 Fresnel A' }))
    expect(start).toHaveBeenCalledWith({ projectId: 18, at: 'lx1-a' })
    cleanup()

    patches = PATCHES.map((p) => (p.key === 'floor' ? { ...p, infrastructure: true } : p))
    check = { ...NO_CHECK, order: 'GROUP', group: 'Specials' }
    draw()
    expect(screen.queryByRole('button', { name: 'Floor can' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: 'LX1 Fresnel A' }))
    expect(start).toHaveBeenLastCalledWith({ projectId: 18, at: 'lx1-a', order: 'BAR' })
  })

  it('offers no Check for a fixture out of the rig, and says when there is nothing open', () => {
    draw()
    expect(screen.queryByRole('button', { name: 'Struck PAR' })).toBeNull()
    cleanup()

    notes = [note(4, 'p-a', { resolvedAt: '2026-12-05T10:00:00Z' })]
    draw()
    expect(document.querySelector('[data-notes-empty]')).toHaveTextContent('No open notes')
  })
})
