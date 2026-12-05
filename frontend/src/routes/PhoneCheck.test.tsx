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
 * *New check*, the commands it sends, and what the lost strip says.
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

const LX1: RiggingDto = { id: 1, uuid: 'r-lx1', name: 'LX1', kind: 'BAR', positionX: 0, positionY: 2, positionZ: 6, yawDeg: null, pitchDeg: null, rollDeg: null } as RiggingDto
const patch = (key: string, displayName: string, extra: Partial<FixturePatch> = {}) =>
  ({ key, displayName, fixtureTypeKey: 'generic-dimmer', model: 'Dimmer', universe: 2, startChannel: 14, riggingUuid: 'r-lx1', gelCode: 'L201', ...extra }) as FixturePatch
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
  useStartCheckMutation: () => [start, { isLoading: false }],
  useStepCheckMutation: () => [step, { isLoading: false }],
  useSetCheckAloneMutation: () => [setAlone, { isLoading: false }],
  useEndCheckMutation: () => [end, { isLoading: false }],
  useGoToCheckMutation: () => [goTo, { isLoading: false }],
  useMarkCheckMutation: () => [mark, { isLoading: false }],
  useSetCheckOrderMutation: () => [setOrder, { isLoading: false }],
  useResetCheckMutation: () => [reset, { isLoading: false }],
  setCheckLevel: (level: number) => setLevel(level),
}))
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

function draw() {
  return render(
    <TooltipProvider>
      <MemoryRouter initialEntries={['/projects/18/phone/check']}>
        <PhoneChromeContext.Provider value="/projects/18/phone">
          <Routes>
            <Route path="/projects/:projectId/phone/check" element={<PhoneCheck />} />
          </Routes>
        </PhoneChromeContext.Provider>
      </MemoryRouter>
    </TooltipProvider>,
  )
}

const card = () => document.querySelector('[data-check-card]') as HTMLElement | null

beforeEach(() => {
  projects = [SHOW]
  connected = true
  check = NO_CHECK
  for (const fn of [start, step, setAlone, end, setLevel, goTo, mark, setOrder, reset]) fn.mockReset()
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
