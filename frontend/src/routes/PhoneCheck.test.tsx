// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ProjectSummary } from '@/api/projectApi'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import { NO_CHECK, type CheckState } from '@/api/checkWsApi'
import { TooltipProvider } from '@/components/ui/tooltip'
import { PhoneChromeContext } from '@/components/phone/phoneChromeContext'

/**
 * Check on a phone against a fake desk state: the start state, the card from the patch the state
 * names, the tally, the first reason in place of the level, the list with its orders, marks, jump and
 * *New check*, the pad for a fixture that pans and tilts, *Note…* and the open notes, the commands it
 * sends, and what the lost strip says.
 */

let projects: ProjectSummary[] = []
let connected = true
let check: CheckState = NO_CHECK
const start = vi.fn()
const step = vi.fn()
const setAlone = vi.fn()
const end = vi.fn()
const setLevel = vi.fn()
const goTo = vi.fn()
const mark = vi.fn()
const setOrder = vi.fn()
const reset = vi.fn()
const setNudge = vi.fn()
const storeLocate = vi.fn()
const createNote = vi.fn()
let notes: unknown[] = []

const LX1: RiggingDto = { id: 1, uuid: 'r-lx1', name: 'LX1', kind: 'BAR', positionX: 0, positionY: 2, positionZ: 6, yawDeg: null, pitchDeg: null, rollDeg: null } as RiggingDto
const patch = (key: string, displayName: string, extra: Partial<FixturePatch> = {}) =>
  ({ key, uuid: `p-${key}`, displayName, fixtureTypeKey: 'generic-dimmer', model: 'Dimmer', universe: 2, startChannel: 14, riggingUuid: 'r-lx1', gelCode: 'L201', ...extra }) as FixturePatch
const PATCHES = [patch('lx1-a', 'LX1 Fresnel A'), patch('lx1-c', 'LX1 Fresnel C'), patch('loose', 'Floor can', { riggingUuid: null, gelCode: null })]

vi.mock('@/store/projects', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/projects')>()),
  useProjectListQuery: () => ({ data: projects, isError: false }),
}))
vi.mock('@/store/status', () => ({
  useIsDeskConnected: () => connected,
  useReconnectMutation: () => [vi.fn()],
}))
vi.mock('@/store/check', () => ({
  useCheck: () => check,
  checkNow: () => check,
  useStartCheckMutation: () => [start, { isLoading: false }],
  useStepCheckMutation: () => [step, { isLoading: false }],
  useSetCheckAloneMutation: () => [setAlone, { isLoading: false }],
  useEndCheckMutation: () => [end, { isLoading: false }],
  useGoToCheckMutation: () => [goTo, { isLoading: false }],
  useMarkCheckMutation: () => [mark, { isLoading: false }],
  useSetCheckOrderMutation: () => [setOrder, { isLoading: false }],
  useResetCheckMutation: () => [reset, { isLoading: false }],
  setCheckLevel: (level: number) => setLevel(level),
  setCheckNudge: (projectId: number, key: string, nudge: unknown, locate: unknown) => setNudge(projectId, key, nudge, locate),
}))
vi.mock('@/store/fixtureNotes', () => ({
  useFixtureNotes: () => notes,
  useCreateFixtureNoteMutation: () => [createNote, { isLoading: false }],
}))
vi.mock('@/store/locate', () => ({ useStoreLocateMutation: () => [storeLocate, { isLoading: false }] }))
vi.mock('@/store/groups', () => ({ useGroupListQuery: () => ({ data: [{ name: 'Front wash' }, { name: 'LX1 all' }] }) }))
vi.mock('@/store/patches', () => ({ useVisiblePatchListQuery: () => ({ data: PATCHES }) }))
vi.mock('@/store/riggings', () => ({ useRiggingListQuery: () => ({ data: [LX1] }) }))
vi.mock('@/hooks/useLanternIndex', async () => {
  const { EMPTY_LANTERNS } = await import('@/lib/lanterns')
  return { useLanternIndex: () => EMPTY_LANTERNS }
})
vi.mock('@/store/venueHold', () => ({ useVenueHold: () => ({ projectId: null, held: false }) }))
vi.mock('@/components/venue/VenueHeldChip', () => ({ VenueHeldChip: () => null }))
vi.mock('@/components/rigSafety/RigSafetyBanner', () => ({ RigSafetyImmersiveChip: () => null }))

// The level strip's Radix slider measures itself; jsdom has no ResizeObserver.
globalThis.ResizeObserver ??= class {
  observe() {}
  unobserve() {}
  disconnect() {}
} as unknown as typeof ResizeObserver

const { PhoneCheck } = await import('./PhoneCheck')

const SHOW: ProjectSummary = { id: 18, name: 'Sleeping Beauty', description: null, isCurrent: true, kind: 'SHOW' }
const running = (extra: Partial<CheckState> = {}): CheckState => ({
  ...NO_CHECK,
  projectId: 18,
  active: true,
  list: ['lx1-a', 'lx1-c', 'loose'],
  current: 'lx1-c',
  startedBy: 'Chris',
  ...extra,
})

const tree = () => (
  <TooltipProvider>
    <MemoryRouter initialEntries={['/projects/18/phone/check']}>
      <PhoneChromeContext.Provider value="/projects/18/phone">
        <Routes>
          <Route path="/projects/:projectId/phone/check" element={<PhoneCheck />} />
        </Routes>
      </PhoneChromeContext.Provider>
    </MemoryRouter>
  </TooltipProvider>
)

function draw() {
  return render(tree())
}

const card = () => document.querySelector('[data-check-card]') as HTMLElement | null

beforeEach(() => {
  projects = [SHOW]
  connected = true
  check = NO_CHECK
  notes = []
  for (const fn of [start, step, setAlone, end, setLevel, goTo, mark, setOrder, reset, setNudge, storeLocate, createNote]) fn.mockReset()
  createNote.mockReturnValue({ unwrap: () => Promise.resolve({}) })
  for (const fn of [goTo, setOrder, reset]) fn.mockReturnValue({ unwrap: () => Promise.resolve(check) })
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {})
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

describe('Check on a phone', () => {
  it('offers a start with no check running, and starts one', () => {
    draw()
    expect(document.querySelector('[data-check-start]')).not.toBeNull()
    expect(document.querySelector('[data-check-foot]')).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: 'Start check' }))
    expect(start).toHaveBeenCalledWith({ projectId: 18 })
  })

  it('offers to carry on where an ended check stopped', () => {
    check = running({ active: false })
    draw()
    expect(screen.getByRole('button', { name: 'Carry on from LX1 Fresnel C' })).toBeInTheDocument()
  })

  it('says NEXT brings up the first light before the first step', () => {
    check = running({ current: null })
    draw()
    expect(document.querySelector('[data-check-started]')).not.toBeNull()
    fireEvent.click(screen.getByRole('button', { name: /NEXT/ }))
    expect(step).toHaveBeenCalledWith({ projectId: 18, direction: 'NEXT' })
  })

  it('draws the card from the patch the state names, its place along its bar from stage left', () => {
    check = running()
    draw()
    expect(card()).toHaveTextContent('LX1 · 2 of 2 from SL')
    expect(card()).toHaveTextContent('LX1 Fresnel C')
    expect(card()).toHaveTextContent('Dimmer · 2-014 · L201')
    expect(document.querySelector('[data-check-position]')).toHaveTextContent('2 of 3 · 0 OK')
    expect(document.querySelector('[data-check-order]')).toHaveTextContent('By bar')
  })

  it('counts the OKs in the tally, marks and steps on OK, and takes a mark back', () => {
    check = running({ marks: { 'lx1-a': 'OK', 'lx1-c': 'OK', gone: 'OK' } })
    draw()
    expect(document.querySelector('[data-check-position]')).toHaveTextContent('2 of 3 · 2 OK')
    fireEvent.click(screen.getByRole('button', { name: /OK and next/ }))
    expect(step).toHaveBeenCalledWith({ projectId: 18, direction: 'NEXT', mark: 'OK' })
    fireEvent.click(screen.getByRole('button', { name: 'Clear OK' }))
    expect(mark).toHaveBeenCalledWith({ projectId: 18, key: 'lx1-c', mark: null })
  })

  it('names a group order by its group', () => {
    check = running({ order: 'GROUP', group: 'Front wash' })
    draw()
    expect(document.querySelector('[data-check-order]')).toHaveTextContent('Front wash')
  })

  it('steps both ways, and stops at the ends', () => {
    check = running({ current: 'loose' })
    draw()
    expect(card()).toHaveTextContent('On no bar')
    expect(screen.getByRole('button', { name: /NEXT/ })).toBeDisabled()
    fireEvent.click(screen.getByRole('button', { name: /LAST/ }))
    expect(step).toHaveBeenCalledWith({ projectId: 18, direction: 'LAST' })
  })

  it('toggles Alone, and ends', () => {
    check = running()
    draw()
    fireEvent.click(screen.getByRole('switch', { name: 'Alone' }))
    expect(setAlone).toHaveBeenCalledWith({ projectId: 18, alone: false })
    fireEvent.click(screen.getByRole('button', { name: 'End' }))
    expect(end).toHaveBeenCalledWith({ projectId: 18 })
  })

  it('names why the light does not show, in place of the level', () => {
    check = running()
    draw()
    expect(document.querySelector('[data-check-level]')).not.toBeNull()
    cleanup()

    check = running({ reasons: ['GRAND_MASTER', 'BLIND'] })
    draw()
    expect(document.querySelector('[data-check-level]')).toBeNull()
    const reasons = document.querySelector('[data-check-reasons]')
    expect(reasons).toHaveTextContent('Grand master at 0')
    expect(reasons).not.toHaveTextContent('Blind')
  })

  it('says the light stays up while the desk is lost, and dims what writes', () => {
    check = running()
    connected = false
    draw()
    expect(screen.getByRole('alert')).toHaveTextContent('Lost the desk. LX1 Fresnel C stays up. Retrying…')
    expect(screen.getByRole('button', { name: /NEXT/ })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'End' })).toBeDisabled()
    expect(screen.getByRole('switch', { name: 'Alone' })).toBeDisabled()
  })

  it('draws no Check chip on Check itself', () => {
    check = running()
    draw()
    expect(document.querySelector('[data-check-chip]')).toBeNull()
  })

  it('says a project off the rig is off it', () => {
    projects = [{ ...SHOW, isCurrent: false }]
    draw()
    expect(within(document.querySelector('[data-not-on-rig]') as HTMLElement).getByText(/isn’t on the rig/)).toBeInTheDocument()
  })
})

describe('Check’s list', () => {
  const openList = () => fireEvent.click(document.querySelector('[data-check-name]') as HTMLElement)
  const row = (key: string) => document.querySelector(`[data-check-row="${key}"]`) as HTMLElement

  it('opens from the name, lists the fixtures under their bars with their marks, and jumps on a tap', async () => {
    check = running({ marks: { 'lx1-a': 'OK' } })
    draw()
    openList()
    const list = document.querySelector('[data-check-list]') as HTMLElement
    expect(within(list).getAllByRole('heading').map((h) => h.textContent)).toEqual(['LX1 · 2', 'On no bar · 1'])
    expect(row('lx1-a')).toHaveTextContent('OK')
    expect(row('lx1-c')).toHaveAttribute('aria-current', 'true')
    fireEvent.click(row('loose'))
    expect(goTo).toHaveBeenCalledWith({ projectId: 18, key: 'loose' })
    await waitFor(() => expect(document.querySelector('[data-check-list]')).toBeNull())
  })

  it('stays on the list when a jump is refused', async () => {
    check = running()
    goTo.mockReturnValue({ unwrap: () => Promise.reject(new Error('refused')) })
    draw()
    openList()
    fireEvent.click(row('loose'))
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(document.querySelector('[data-check-list]')).not.toBeNull()
  })

  it('heads the list by universe By address, and lists what Locate cannot bring up apart', () => {
    check = running({ order: 'ADDRESS', apart: ['loose'], list: ['lx1-a', 'lx1-c'] })
    draw()
    fireEvent.click(document.querySelector('[data-check-order]') as HTMLElement)
    expect(screen.getByRole('heading', { name: 'Universe 2 · 2' })).toBeInTheDocument()
    const apart = document.querySelector('[data-check-apart]') as HTMLElement
    expect(apart).toHaveTextContent('Floor can')
    expect(within(apart).queryByRole('button')).toBeNull()
  })

  it('changes the order, picking a group for A group', () => {
    check = running()
    draw()
    openList()
    fireEvent.click(screen.getByRole('button', { name: 'By address' }))
    expect(setOrder).toHaveBeenCalledWith({ projectId: 18, order: 'ADDRESS' })
    fireEvent.click(screen.getByRole('button', { name: 'A group' }))
    expect(setOrder).toHaveBeenCalledTimes(1)
    fireEvent.click(screen.getByRole('button', { name: 'Front wash' }))
    expect(setOrder).toHaveBeenLastCalledWith({ projectId: 18, order: 'GROUP', group: 'Front wash' })
  })

  it('asks before New check, naming the tally it clears', async () => {
    check = running({ marks: { 'lx1-a': 'OK' } })
    draw()
    openList()
    fireEvent.click(screen.getByRole('button', { name: 'New check' }))
    expect(screen.getByRole('alertdialog')).toHaveTextContent('at 2 of 3, 1 OK')
    expect(reset).not.toHaveBeenCalled()
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'New check' }))
    expect(reset).toHaveBeenCalledWith({ projectId: 18 })
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull())
  })

  it('goes back to the card from ‹ Check', () => {
    check = running()
    draw()
    openList()
    fireEvent.click(screen.getByRole('button', { name: /Check/ }))
    expect(card()).not.toBeNull()
  })
})

describe('Check’s notes (phone-views plan D22)', () => {
  const note = (id: number, patchUuid: string, kind: string, text: string | null) => ({
    id,
    patchUuid,
    fixtureLabel: 'x',
    kind,
    text,
    createdAt: `2026-12-01T10:0${id}:00Z`,
    createdBy: 'Sam',
    resolvedAt: null,
  })
  const sheet = () => document.querySelector('[data-note-sheet]') as HTMLElement | null

  it('writes a note against the fixture up, with a reason required and the text optional', async () => {
    check = running()
    draw()
    fireEvent.click(screen.getByRole('button', { name: 'Note…' }))
    expect(within(sheet()!).getByText('Note on LX1 Fresnel C')).toBeInTheDocument()
    expect(within(sheet()!).getByRole('button', { name: 'Save' })).toBeDisabled()
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Lamp' }))
    fireEvent.change(within(sheet()!).getByRole('textbox', { name: 'Note' }), { target: { value: '  flickers ' } })
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Save' }))
    expect(createNote).toHaveBeenCalledWith({ patchUuid: 'p-lx1-c', fixtureLabel: 'LX1 Fresnel C', kind: 'LAMP', text: 'flickers' })
    await waitFor(() => expect(sheet()).toBeNull())
    expect(step).not.toHaveBeenCalled()
  })

  it('Save and next steps on without marking the fixture', async () => {
    check = running()
    draw()
    fireEvent.click(screen.getByRole('button', { name: 'Note…' }))
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Focus' }))
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Save and next' }))
    expect(createNote).toHaveBeenCalledWith({ patchUuid: 'p-lx1-c', fixtureLabel: 'LX1 Fresnel C', kind: 'FOCUS' })
    await waitFor(() => expect(step).toHaveBeenCalledWith({ projectId: 18, direction: 'NEXT' }))
    expect(sheet()).toBeNull()
  })

  it('keeps the fixture Note… was pressed on when the check moves, and then does not step', async () => {
    check = running()
    const view = draw()
    fireEvent.click(screen.getByRole('button', { name: 'Note…' }))
    check = running({ current: 'lx1-a' })
    view.rerender(tree())
    expect(within(sheet()!).getByText('Note on LX1 Fresnel C')).toBeInTheDocument()
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Lamp' }))
    expect(within(sheet()!).getByRole('button', { name: 'Save and next' })).toBeDisabled()
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Save' }))
    expect(createNote).toHaveBeenCalledWith({ patchUuid: 'p-lx1-c', fixtureLabel: 'LX1 Fresnel C', kind: 'LAMP' })
    await waitFor(() => expect(sheet()).toBeNull())
    expect(step).not.toHaveBeenCalled()
  })

  it('Save and next does not step a check that moved while the note was saving', async () => {
    check = running()
    let answer: (value: unknown) => void = () => {}
    createNote.mockReturnValue({ unwrap: () => new Promise((resolve) => (answer = resolve)) })
    draw()
    fireEvent.click(screen.getByRole('button', { name: 'Note…' }))
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Data' }))
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Save and next' }))
    check = running({ current: 'loose' })
    answer({})
    await waitFor(() => expect(sheet()).toBeNull())
    expect(step).not.toHaveBeenCalled()
  })

  it('closes the sheet when the check ends, and does not reopen it at the next start', () => {
    check = running()
    const view = draw()
    fireEvent.click(screen.getByRole('button', { name: 'Note…' }))
    expect(sheet()).not.toBeNull()
    check = { ...running(), active: false }
    view.rerender(tree())
    expect(sheet()).toBeNull()
    check = running({ current: 'lx1-a' })
    view.rerender(tree())
    expect(sheet()).toBeNull()
  })

  it('keeps the sheet open when the desk refuses the note', async () => {
    check = running()
    createNote.mockReturnValue({ unwrap: () => Promise.reject(new Error('refused')) })
    draw()
    fireEvent.click(screen.getByRole('button', { name: 'Note…' }))
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Gel' }))
    fireEvent.click(within(sheet()!).getByRole('button', { name: 'Save and next' }))
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(sheet()).not.toBeNull()
    expect(step).not.toHaveBeenCalled()
  })

  it('draws the fixture’s open notes under its card, and marks noted fixtures in the list', () => {
    check = running()
    notes = [note(1, 'p-lx1-c', 'LAMP', 'flickers'), note(2, 'p-lx1-a', 'GEL', null), { ...note(3, 'p-lx1-c', 'DATA', null), resolvedAt: '2026-12-02T10:00:00Z' }]
    draw()
    const strip = document.querySelector('[data-check-notes]') as HTMLElement
    expect(strip).toHaveTextContent('Lamp · flickers')
    expect(strip).not.toHaveTextContent('Data')
    fireEvent.click(document.querySelector('[data-check-name]') as HTMLElement)
    const marked = (key: string) => document.querySelector(`[data-check-row="${key}"] [data-check-row-note]`)
    expect(marked('lx1-a')).not.toBeNull()
    expect(marked('lx1-c')).not.toBeNull()
    expect(marked('loose')).toBeNull()
  })

  it('moves the open notes to a line under the name where the pad takes the strip’s place', () => {
    check = running({
      pad: { pan: { locate: 100, min: 0, max: 255, centre: 128 }, tilt: { locate: 128, min: 0, max: 255, centre: 128 } },
    })
    notes = [note(1, 'p-lx1-c', 'FOCUS', 'drifts')]
    draw()
    expect(document.querySelector('[data-check-notes]')).toBeNull()
    expect(card()!.querySelector('[data-check-note-line]')).toHaveTextContent('Focus · drifts')
  })

  it('offers no Note… while the desk is lost', () => {
    check = running()
    connected = false
    draw()
    expect(screen.getByRole('button', { name: 'Note…' })).toBeDisabled()
  })
})

describe('Check’s pad', () => {
  const PAD = { pan: { locate: 100, min: 0, max: 255, centre: 128 }, tilt: { locate: 128, min: 0, max: 255, centre: 128 } }
  const LOCATE = { pan: 100, tilt: 128 }
  const dotLeft = () => parseFloat((document.querySelector('[data-check-pad-dot]') as HTMLElement).style.left)
  const padArea = () => {
    const area = document.querySelector('[data-check-pad-area]') as HTMLElement
    vi.spyOn(area, 'getBoundingClientRect').mockReturnValue({ width: 255, height: 255, left: 0, top: 0 } as DOMRect)
    return area
  }

  it('draws no pad for a fixture that does not pan and tilt', () => {
    check = running()
    draw()
    expect(document.querySelector('[data-check-pad]')).toBeNull()
  })

  it('draws the pad for one that does, with the dot where it points', () => {
    check = running({ pad: PAD, nudge: { pan: 28, tilt: 0 } })
    draw()
    expect(dotLeft()).toBeCloseTo((128 / 255) * 100)
  })

  it('Centre nudges the fixture up to the centre, and Set locate from here stores it', () => {
    check = running({ pad: PAD })
    draw()
    fireEvent.click(screen.getByRole('button', { name: /Centre/ }))
    expect(setNudge).toHaveBeenCalledWith(18, 'lx1-c', { pan: 28, tilt: 0 }, LOCATE)
    fireEvent.click(screen.getByRole('button', { name: /Set locate from here/ }))
    expect(storeLocate).toHaveBeenCalledWith({ projectId: 18, targets: [{ type: 'fixture', key: 'lx1-c' }] })
  })

  it('a drag nudges from where the fixture points, and Fine makes it finer', async () => {
    check = running({ pad: PAD, nudge: { pan: 10, tilt: 0 } })
    draw()
    const area = padArea()
    fireEvent.pointerDown(area, { pointerId: 1, button: 0, clientX: 50, clientY: 50 })
    fireEvent.pointerMove(area, { pointerId: 1, clientX: 70, clientY: 50 })
    expect(setNudge).toHaveBeenLastCalledWith(18, 'lx1-c', { pan: 30, tilt: 0 }, LOCATE)
    fireEvent.pointerUp(area, { pointerId: 1 })

    fireEvent.click(screen.getByRole('button', { name: 'Fine' }))
    setNudge.mockReset()
    fireEvent.pointerDown(area, { pointerId: 2, button: 0, clientX: 50, clientY: 50 })
    fireEvent.pointerMove(area, { pointerId: 2, clientX: 66, clientY: 50 })
    await waitFor(() => expect(setNudge).toHaveBeenLastCalledWith(18, 'lx1-c', { pan: 31, tilt: 0 }, LOCATE))
  })

  it('the release sends the last move', () => {
    check = running({ pad: PAD, nudge: { pan: 10, tilt: 0 } })
    draw()
    const area = padArea()
    fireEvent.pointerDown(area, { pointerId: 1, button: 0, clientX: 50, clientY: 50 })
    fireEvent.pointerMove(area, { pointerId: 1, clientX: 70, clientY: 50 })
    fireEvent.pointerMove(area, { pointerId: 1, clientX: 80, clientY: 50 })
    fireEvent.pointerUp(area, { pointerId: 1 })
    expect(setNudge).toHaveBeenLastCalledWith(18, 'lx1-c', { pan: 40, tilt: 0 }, LOCATE)
  })

  it('Fine toggled mid-drag goes on from where the drag is', () => {
    check = running({ pad: PAD, nudge: { pan: 10, tilt: 0 } })
    draw()
    const area = padArea()
    fireEvent.pointerDown(area, { pointerId: 1, button: 0, clientX: 50, clientY: 50 })
    fireEvent.pointerMove(area, { pointerId: 1, clientX: 70, clientY: 50 })
    fireEvent.click(screen.getByRole('button', { name: 'Fine' }))
    fireEvent.pointerMove(area, { pointerId: 1, clientX: 86, clientY: 50 })
    fireEvent.pointerUp(area, { pointerId: 1 })
    expect(setNudge).toHaveBeenLastCalledWith(18, 'lx1-c', { pan: 31, tilt: 0 }, LOCATE)
  })

  it('Set locate from here lets go of a drag still held, and the dot follows the new locate', () => {
    check = running({ pad: PAD, nudge: { pan: 10, tilt: 0 } })
    const { rerender } = draw()
    const area = padArea()
    fireEvent.pointerDown(area, { pointerId: 1, button: 0, clientX: 50, clientY: 50 })
    fireEvent.pointerMove(area, { pointerId: 1, clientX: 70, clientY: 50 })
    fireEvent.pointerUp(area, { pointerId: 1 })
    expect(dotLeft()).toBeCloseTo((130 / 255) * 100)

    fireEvent.click(screen.getByRole('button', { name: /Set locate from here/ }))
    expect(dotLeft()).toBeCloseTo((110 / 255) * 100)
    check = running({ pad: { ...PAD, pan: { ...PAD.pan, locate: 130 } }, nudge: null })
    rerender(tree())
    expect(dotLeft()).toBeCloseTo((130 / 255) * 100)
  })

  it('dims the pad while the desk is lost', () => {
    check = running({ pad: PAD })
    connected = false
    draw()
    expect(screen.getByRole('button', { name: /Centre/ })).toBeDisabled()
    expect(screen.getByRole('button', { name: /Set locate from here/ })).toBeDisabled()
  })
})
