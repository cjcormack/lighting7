// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { IncludedTarget } from '@/api/programmerWsApi'

// Radix positions its tooltip content with `useSize`, which needs a `ResizeObserver` jsdom has no
// implementation of. Only the *content* needs one — every other assertion here reads the trigger —
// so a no-op stub is enough to let the one hover assertion below open the card.
class NoopResizeObserver {
  observe() {}
  unobserve() {}
  disconnect() {}
}
vi.stubGlobal('ResizeObserver', NoopResizeObserver)

let summary = { blind: false, entryCount: 0, lastIncluded: null as IncludedTarget | null }
let effects: { programmerOwned: boolean }[] = []

let heldScenery = 0
vi.mock('./ProgrammerSceneryList', () => ({ useHeldSceneryCount: () => heldScenery }))
let heldTempo = 0
vi.mock('./ProgrammerTempoList', () => ({ useHeldTempoCount: () => heldTempo }))
let layers: unknown[] = []

const programmerClearAll = vi.fn()
const programmerSetBlind = vi.fn()
// A query hook as RTK Query answers it, `selectFromResult` included: `useProgrammerContent` narrows.
type QueryOptions = { selectFromResult?: (result: { data: unknown }) => unknown }
const queryOf = vi.hoisted(
  () => (data: () => unknown) => (_arg?: unknown, options?: QueryOptions) =>
    options?.selectFromResult ? options.selectFromResult({ data: data() }) : { data: data() },
)
vi.mock('@/store/programmer', () => ({
  useProgrammerSummaryQuery: queryOf(() => summary),
  useProgrammerLayersQuery: queryOf(() => layers),
  programmerClearAll: (...a: unknown[]) => programmerClearAll(...a),
  programmerSetBlind: (...a: unknown[]) => programmerSetBlind(...a),
}))
vi.mock('@/store/fixtureFx', () => ({ useActiveFxQuery: queryOf(() => effects) }))
const desk = { connected: true }
vi.mock('@/store/status', () => ({ useIsDeskConnected: () => desk.connected }))
const ACT_1 = vi.hoisted(() => [{ id: 2, name: 'Act 1', cues: [] as unknown[] }])
const stackList = vi.hoisted(() => ({ value: ACT_1 as unknown[] }))
vi.mock('@/store/cueStacks', () => ({
  useProjectCueStackListQuery: () => ({ data: stackList.value }),
}))

const venue = { isVenue: false }
vi.mock('@/store/venues', () => ({ useVenueMode: () => ({ isVenue: venue.isVenue, canEdit: venue.isVenue }) }))

const sheets = {
  openRecord: vi.fn(),
  openRecordLook: vi.fn(),
  openRecordInto: vi.fn(),
  openInclude: vi.fn(),
  openUpdate: vi.fn(),
}
vi.mock('./ProgrammerSheets', () => ({ useProgrammerSheets: () => sheets }))
// The programmer's undo: its control is `ProgrammerUndoRedo.test.tsx`'s; here, only what Clear's toast undoes.
const undo = vi.fn()
vi.mock('./ProgrammerUndoRedo', () => ({
  ProgrammerUndoRedo: () => null,
  useProgrammerUndo: () => ({ revision: 4, steps: [], redoSteps: [], undo, redo: vi.fn() }),
}))
const awaitHistoryStep = vi.fn((_revision: number, _label: string) => Promise.resolve('p-9' as string | null))
vi.mock('@/store/history', () => ({ awaitHistoryStep: (r: number, l: string) => awaitHistoryStep(r, l) }))
const toastSpy = vi.hoisted(() => vi.fn())
vi.mock('sonner', () => ({ toast: toastSpy }))
// *A new palette*'s sheet: what it is opened with is the assertion, not what it records.
const newPalette = vi.hoisted(() => ({ last: null as null | { open: boolean; families: unknown; targets: unknown } }))
vi.mock('./NewPaletteFromSelectionSheet', () => ({
  NewPaletteFromSelectionSheet: (props: { open: boolean; families: unknown; targets: unknown }) => {
    newPalette.last = { open: props.open, families: props.families, targets: props.targets }
    return null
  },
}))
const updatePalette = vi.hoisted(() => ({ last: null as null | { open: boolean; families: unknown; targets: unknown } }))
vi.mock('./UpdatePaletteFromSelectionSheet', () => ({
  UpdatePaletteFromSelectionSheet: (props: { open: boolean; families: unknown; targets: unknown }) => {
    updatePalette.last = { open: props.open, families: props.families, targets: props.targets }
    return null
  },
}))

import { resetProgrammerFadeStore, setProgrammerFade } from '@/lib/programmerFade'
import { ProgrammerActionBar, clearSentence, recordMenuLabel } from './ProgrammerActionBar'
import { createMarqueeStore, MarqueeStoreContext, type MarqueeSnapshot } from '@/components/fixtures-list/marqueeContext'
import { readProgrammerCommands } from './commandDoors'

/**
 * Radix's DropdownMenuTrigger opens on `pointerdown`, not `click` — so `fireEvent.click` alone
 * leaves the menu shut and every assertion below it fails for the wrong reason.
 */
function openRecordMenu() {
  fireEvent.pointerDown(
    screen.getByRole('button', { name: 'Record destination' }),
    { button: 0, ctrlKey: false, pointerType: 'mouse' },
  )
}

afterEach(() => {
  cleanup()
  vi.clearAllMocks()
  window.localStorage.clear()
  summary = { blind: false, entryCount: 0, lastIncluded: null }
  effects = []
  desk.connected = true
  heldScenery = 0
  heldTempo = 0
  layers = []
  venue.isVenue = false
  stackList.value = ACT_1
  resetProgrammerFadeStore()
})

const CUE: IncludedTarget = {
  kind: 'CUE',
  cueId: 5,
  cueStackId: 2,
  cueNumber: 'Q4',
  cueName: 'Warm Wash',
}

describe('ProgrammerActionBar', () => {
  it('turns Record off in a venue, where the programmer is for testing and focus', () => {
    // Venue plan D11: the Programmer works in a venue, but nothing records into one.
    summary = { blind: false, entryCount: 3, lastIncluded: null }
    venue.isVenue = true
    render(<ProgrammerActionBar projectId={1} />)
    const record = screen.getByRole('button', { name: 'Record' })
    expect(record).toBeDisabled()
    expect(record).toHaveAttribute('title', 'Record is off in a venue')
    expect(screen.getByRole('button', { name: 'Record destination' })).toBeDisabled()
    // Include and Clear are not records, so they stay.
    expect(screen.getByRole('button', { name: 'Clear' })).toBeEnabled()
  })

  it('carries the three zone labels on the controls they introduced', async () => {
    // The zones were the fix for seven identical outline buttons in one row. Session 1 of the space
    // plan deletes the *labels* — a 9px word above every control is 20px of a 900px screen, on a
    // page whose whole point is the grid below — but not what they said: each one now rides the
    // control it named, as that control's hover text. That is the promise, so this is the test.
    render(<ProgrammerActionBar projectId={1} />)
    expect(screen.getByTitle('Load')).toHaveAccessibleName('Include…')
    expect(screen.getByTitle('Save')).toHaveAccessibleName('Record')

    // Stage leads Clear's *Radix* tooltip instead, because Clear is the one control here already
    // inside a `TooltipTrigger` — a native `title` beside it would mean the browser's balloon and
    // Radix's card both answering one hover.
    const clear = screen.getByRole('button', { name: 'Clear' })
    expect(clear.closest('[title]')).toBeNull()
    fireEvent.focus(screen.getByRole('button', { name: 'Clear' }).parentElement!)
    expect((await screen.findAllByText(/Stage —/))[0]).toBeTruthy()
  })

  it('keeps every control reachable by name when its word is hidden', () => {
    // Below their rungs Clear, Blind, Include, Look and Record become icons. An `aria-label`
    // on each is what makes that a *visual* shrink rather than an information one — and it is what
    // these tests address the buttons by, since jsdom applies no container query at all.
    render(<ProgrammerActionBar projectId={1} />)
    expect(screen.getByRole('button', { name: 'Clear' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Include…' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Record' })).toBeTruthy()
  })

  it('puts + Look between Blind and Include, and words the row in two steps (programmer-toolbar plan D12)', () => {
    render(<ProgrammerActionBar projectId={1} />)
    const order = ['Blind', 'Add a Look', 'Include…', 'Include, or add a Look', 'Record'].map((name) =>
      screen.getByRole('button', { name }),
    )
    for (let i = 1; i < order.length; i++) {
      expect(order[i - 1].compareDocumentPosition(order[i]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    }
    // Clear, Blind and Include give their words up below 1100; Look and Record keep theirs to 800.
    const word = (name: string, text: string) =>
      [...screen.getByRole('button', { name }).querySelectorAll('span')].find((s) => s.textContent === text)!.className
    expect(word('Clear', 'Clear')).toBe('hidden @[1100px]:inline')
    expect(word('Blind', 'Blind')).toBe('hidden @[1100px]:inline')
    expect(word('Include…', 'Include…')).toBe('hidden @[1100px]:inline')
    expect(word('Add a Look', 'Look')).toBe('hidden @[800px]:inline')
    expect(word('Record', 'Record')).toBe('hidden @[800px]:inline')
  })

  it('keeps every control on the surface — no overflow kebab', () => {
    // The old bar hid Record / Record look / Include / Update behind a `MoreHorizontal` below `sm`,
    // which put the whole point of the programmer one tap further away on the surface most likely
    // to be used standing up.
    render(<ProgrammerActionBar projectId={1} />)
    expect(screen.queryByRole('button', { name: /more/i })).toBeNull()
  })

  it('hosts no grid tools — Groups and Columns are row B\'s', () => {
    // Groups and Columns describe what the *grid* shows, so they render in the grid's own toolbar,
    // beside the filter and the scope.
    render(<ProgrammerActionBar projectId={1} />)
    expect(screen.queryByTitle('Show group rows with their members')).toBeNull()
    expect(screen.queryByTitle('Choose visible columns')).toBeNull()
  })

  it('has no Update — that moved to the source strip, beside what it writes to', () => {
    summary = { ...summary, entryCount: 4, lastIncluded: CUE }
    render(<ProgrammerActionBar projectId={1} />)
    expect(screen.queryByRole('button', { name: /^Update/ })).toBeNull()
  })

  it('enables Clear for a busked EFFECT with no value behind it', () => {
    // A busking pad creates a band FX with no entry. Gating on the entry count alone would disable
    // the escape hatch in exactly the case an operator most needs it.
    effects = [{ programmerOwned: true }]
    render(<ProgrammerActionBar projectId={1} />)
    const clear = screen.getByRole('button', { name: 'Clear' })
    expect(clear).not.toBeDisabled()
    fireEvent.click(clear)
    expect(programmerClearAll).toHaveBeenCalled()
  })

  it("toasts Clear with an Undo that undoes the Clear's own step", async () => {
    summary = { ...summary, entryCount: 2 }
    render(<ProgrammerActionBar projectId={1} />)
    fireEvent.click(screen.getByRole('button', { name: 'Clear' }))
    expect(awaitHistoryStep).toHaveBeenCalledWith(4, 'Clear')
    await vi.waitFor(() => expect(toastSpy).toHaveBeenCalled())
    const [message, options] = toastSpy.mock.calls[0] as [string, { action: { label: string; onClick: () => void } }]
    expect(message).toBe('Programmer cleared')
    expect(options.action.label).toBe('Undo')
    options.action.onClick()
    expect(undo).toHaveBeenCalledWith('p-9')
  })

  it('disables Clear only when there is neither a value nor an effect', () => {
    render(<ProgrammerActionBar projectId={1} />)
    expect(screen.getByRole('button', { name: 'Clear' })).toBeDisabled()
  })

  it('leaves Include enabled on an empty programmer — it is how you fill it', () => {
    render(<ProgrammerActionBar projectId={1} />)
    const include = screen.getByRole('button', { name: 'Include…' })
    expect(include).not.toBeDisabled()
    fireEvent.click(include)
    expect(sheets.openInclude).toHaveBeenCalled()
  })

  it('offers Record four destinations, with the included cue among them', () => {
    // "Record look" stops being a sibling button and becomes one destination of one act.
    summary = { ...summary, entryCount: 12, lastIncluded: CUE }
    render(<ProgrammerActionBar projectId={1} />)

    openRecordMenu()
    expect(screen.getByText('Write 12 values into')).toBeTruthy()
    expect(screen.getByText('Q4 Warm Wash')).toBeTruthy()
    expect(screen.getByText('A new cue after Q4')).toBeTruthy()
    expect(screen.getByText('A new Look')).toBeTruthy()
    expect(screen.getByText('An existing cue…')).toBeTruthy()
    // NOT a predicted "becomes Q4.5" — the server assigns the number.
    expect(screen.queryByText(/Q4\.5/)).toBeNull()
  })

  it('places A new cue after 4 directly after the entry it was included from (D17)', () => {
    summary = { ...summary, entryCount: 12, lastIncluded: { ...CUE, cueStackId: 2, entryId: 21 } }
    stackList.value = [
      { id: 2, name: 'Act 1', cues: [{ entryId: 21, id: CUE.kind === 'CUE' ? CUE.cueId : 0, name: 'Warm Wash', cueNumber: '4', cueType: 'STANDARD' }] },
    ]
    render(<ProgrammerActionBar projectId={1} />)
    openRecordMenu()
    // The number is the entry's, bare, as the source strip shows it.
    expect(screen.getByText('Act 1 · directly after 4')).toBeTruthy()
    fireEvent.click(screen.getByText('A new cue after 4'))
    expect(sheets.openRecord).toHaveBeenCalledWith({ defaultCueStackId: 2, afterEntryId: 21 })
  })

  it('appends A new cue after a cue whose entry the stack list does not hold', () => {
    summary = { ...summary, entryCount: 12, lastIncluded: { ...CUE, cueStackId: 2 } }
    render(<ProgrammerActionBar projectId={1} />)
    openRecordMenu()
    expect(screen.getByText('Act 1 · appended')).toBeTruthy()
    fireEvent.click(screen.getByText('A new cue after Q4'))
    expect(sheets.openRecord).toHaveBeenCalledWith({ defaultCueStackId: 2, afterEntryId: undefined })
  })

  it.each([
    ['named no entry', undefined],
    ['named an entry the list does not hold', 99],
  ])('appends rather than guess a place when the include %s', (_, entryId) => {
    summary = { ...summary, entryCount: 12, lastIncluded: { ...CUE, cueStackId: 2, entryId } }
    stackList.value = [
      { id: 2, name: 'Act 1', cues: [{ entryId: 21, id: CUE.kind === 'CUE' ? CUE.cueId : 0, name: 'Warm Wash', cueNumber: '4', cueType: 'STANDARD' }] },
    ]
    render(<ProgrammerActionBar projectId={1} />)
    openRecordMenu()
    expect(screen.getByText('Act 1 · appended')).toBeTruthy()
    fireEvent.click(screen.getByText('A new cue after 4'))
    expect(sheets.openRecord).toHaveBeenCalledWith({ defaultCueStackId: 2, afterEntryId: undefined })
  })

  it('offers the included Look as a destination, opening Record look on it', () => {
    const look = { kind: 'LOOK', lookId: 12, lookName: 'Warm Amber' } as const
    summary = { ...summary, entryCount: 3, lastIncluded: look }
    render(<ProgrammerActionBar projectId={1} />)
    openRecordMenu()
    expect(screen.getByText('Update the Look you are editing')).toBeTruthy()
    fireEvent.click(screen.getByText('Warm Amber'))
    expect(sheets.openRecordInto).toHaveBeenCalledWith(look)
  })

  it('omits the update-this-cue destination when nothing is included', () => {
    summary = { ...summary, entryCount: 3 }
    render(<ProgrammerActionBar projectId={1} />)
    openRecordMenu()
    expect(screen.queryByText('Update the cue you are editing')).toBeNull()
    expect(screen.getByText('A new Look')).toBeTruthy()
  })

  it('toggles Blind by the fade the picker holds', () => {
    // Blind is a programmer fact and this is its one control (`PD-BLIND-ON-PROGRAMMER`). It sat
    // here, moved to the `ShowBar` in session 2b, and vanished from the programmer when session 5
    // took the bar off this page — which a desk pass found unliveable. The fade is the load-bearing
    // half: Blind used to snap the moment it left this bar, because the picker's value stopped
    // reaching it, so the assertion is on the *argument*, not just the call — and the picker is
    // moved AFTER mount, through the store the picker writes, so a mount-time snapshot would fail.
    render(<ProgrammerActionBar projectId={1} />)
    act(() => setProgrammerFade('2000'))

    const blind = screen.getByRole('button', { name: 'Blind' })
    expect(blind.getAttribute('aria-pressed')).toBe('false')
    fireEvent.click(blind)
    expect(programmerSetBlind).toHaveBeenCalledWith(true, 2000)
  })

  it('reports blind on, and presses it off', () => {
    summary = { ...summary, blind: true }
    render(<ProgrammerActionBar projectId={1} />)

    const blind = screen.getByRole('button', { name: 'Blind' })
    expect(blind.getAttribute('aria-pressed')).toBe('true')
    fireEvent.click(blind)
    expect(programmerSetBlind).toHaveBeenCalledWith(false, 0)
  })

  it('keeps Blind visible but inert while the desk is offline', () => {
    // A WS write on a server-owned flag: a press with the socket down neither reaches the rig nor
    // moves the button. It stays on screen — blind is state the operator must keep reading — and
    // only stops taking the press, saying why.
    desk.connected = false
    summary = { ...summary, blind: true }
    render(<ProgrammerActionBar projectId={1} />)

    const blind = screen.getByRole('button', { name: 'Blind' })
    expect((blind as HTMLButtonElement).disabled).toBe(true)
    expect(blind.getAttribute('title')).toContain('Not connected')
    fireEvent.click(blind)
    expect(programmerSetBlind).not.toHaveBeenCalled()
  })

  it('keeps the fade value on the phone and drops only its chevron', () => {
    // Below `@[600px]` the trigger is 48px, centred, with no chevron — the fade must still be
    // *read* before Clear is pressed, so the value cannot go, and 86 → 48 is what pays for the
    // source box's `Q4 · Update · Revert` on a portrait phone. The width stays 86 above it.
    render(<ProgrammerActionBar projectId={1} />)
    const trigger = screen.getByRole('combobox', { name: 'Fade time' })
    expect(trigger.className).toContain('w-[86px]')
    expect(trigger.className).toContain('@max-[600px]:w-12')
    expect(trigger.className).toContain('@max-[600px]:px-0')
    expect(trigger.className).toContain('@max-[600px]:justify-center')
    expect(trigger.className).toContain('@max-[600px]:[&_svg]:hidden')
    expect(trigger.textContent).toContain('Snap')
  })

  describe("Clear counts held scenery (scenery-programmer plan D1)", () => {
    it('enables Clear for a programmer holding only scenery, and says so on its tooltip', async () => {
      heldScenery = 2
      setProgrammerFade('2000')
      render(<ProgrammerActionBar projectId={1} />)
      const clear = screen.getByRole('button', { name: 'Clear' })
      expect(clear).not.toBeDisabled()
      fireEvent.focus(clear.parentElement!)
      expect((await screen.findAllByText('Stage — Release 2 pieces of held scenery over 2s'))[0]).toBeTruthy()
      fireEvent.click(clear)
      expect(programmerClearAll).toHaveBeenCalledWith(2000)
    })

    it('enables Record for a programmer holding only scenery (session 3, D7) — a look of only the moon is a pad', () => {
      heldScenery = 1
      render(<ProgrammerActionBar projectId={1} />)
      expect(screen.getByRole('button', { name: 'Record' })).not.toBeDisabled()
      expect(screen.getByRole('button', { name: 'Record destination' })).not.toBeDisabled()
    })

    it('enables Record and Clear for a programmer holding only a tempo (fx-speed plan D10)', () => {
      heldTempo = 1
      render(<ProgrammerActionBar projectId={1} />)
      expect(screen.getByRole('button', { name: 'Record' })).not.toBeDisabled()
      openRecordMenu()
      // A Look records no tempo, so there is nothing to make one of.
      expect(screen.getByText('A new Look').closest('[role="menuitem"]')?.getAttribute('aria-disabled')).toBe('true')
      expect(screen.getByText('An existing cue…').closest('[role="menuitem"]')?.getAttribute('aria-disabled')).not.toBe('true')
      expect(recordMenuLabel(0, 0, 0, 2)).toBe('Write 2 tempos into')
      expect(clearSentence(1, 0, 0, 0, 0, 1)).toBe('Release 1 programmer value and 1 held tempo')
    })

    it("heads Record's menu with what it would write, scenery included", () => {
      expect(recordMenuLabel(3, 0)).toBe('Write 3 values into')
      expect(recordMenuLabel(0, 0)).toBe('Write 0 values into')
      expect(recordMenuLabel(0, 1)).toBe('Write 1 piece of scenery into')
      expect(recordMenuLabel(2, 2)).toBe('Write 2 values and 2 pieces of scenery into')
    })

    it('keeps Record disabled with nothing at all held', () => {
      render(<ProgrammerActionBar projectId={1} />)
      expect(screen.getByRole('button', { name: 'Record' })).toBeDisabled()
    })

    it('lists what a Clear releases as a sentence', () => {
      expect(clearSentence(3, 0, 0, 0, 0)).toBe('Release 3 programmer values')
      expect(clearSentence(1, 2, 0, 0, 500)).toBe('Release 1 programmer value and 2 programmer FX over 0.5s')
      expect(clearSentence(3, 1, 1, 0, 0)).toBe('Release 3 programmer values, 1 programmer FX and 1 piece of held scenery')
      expect(clearSentence(0, 0, 0, 1, 0)).toBe('Release 1 layer')
    })
  })

  describe('Clear and Record count layers', () => {
    it('enables both for a programmer holding only a layer — a Look of only scenery puts no value on it', () => {
      layers = [{ layerId: 1 }]
      render(<ProgrammerActionBar projectId={1} />)
      expect(screen.getByRole('button', { name: 'Clear' })).not.toBeDisabled()
      expect(screen.getByRole('button', { name: 'Record' })).not.toBeDisabled()
      expect(screen.getByRole('button', { name: 'Record destination' })).not.toBeDisabled()
    })

    it("heads Record's menu with the layers it would write", () => {
      expect(recordMenuLabel(0, 0, 1)).toBe('Write 1 layer into')
      expect(recordMenuLabel(2, 1, 2)).toBe('Write 2 values, 2 layers and 1 piece of scenery into')
    })
  })

  /**
   * *A new palette* (programmer-toolbar plan D2), from the selection the grid publishes through the
   * marquee store — this row sits outside the grid.
   */
  describe('A new palette', () => {
    function withSelection(press: MarqueeSnapshot['press'] | null) {
      const store = createMarqueeStore()
      if (press != null) store.set({ press })
      render(
        <MarqueeStoreContext.Provider value={store}>
          <ProgrammerActionBar projectId={1} />
        </MarqueeStoreContext.Provider>,
      )
    }
    const press = (targets: { type: 'fixture'; key: string }[], askedFamilies: ('COLOUR' | 'INTENSITY')[] | null) => ({
      targets,
      askedFamilies,
      targetFamilies: [],
      targetEmitters: [],
    })

    it('opens the sheet on the selection’s heads and the families its marquee named', () => {
      withSelection(press([{ type: 'fixture', key: 'a' }, { type: 'fixture', key: 'b' }], ['COLOUR']))
      // The programmer is empty: Record has nothing to write, but the menu still opens for this.
      expect(screen.getByRole('button', { name: 'Record' })).toBeDisabled()
      openRecordMenu()
      expect(screen.getByText('From the selection’s 2 heads')).toBeTruthy()
      fireEvent.click(screen.getByText('A new palette'))
      expect(newPalette.last).toEqual({
        open: true,
        families: ['COLOUR'],
        targets: [{ type: 'fixture', key: 'a' }, { type: 'fixture', key: 'b' }],
      })
    })

    it('opens An existing palette on the same heads and families', () => {
      withSelection(press([{ type: 'fixture', key: 'a' }], ['COLOUR']))
      openRecordMenu()
      expect(screen.getByText('Record the selection into it')).toBeTruthy()
      fireEvent.click(screen.getByText('An existing palette…'))
      expect(updatePalette.last).toEqual({ open: true, families: ['COLOUR'], targets: [{ type: 'fixture', key: 'a' }] })
    })

    it('is disabled with the reason when nothing is selected', () => {
      withSelection(null)
      openRecordMenu()
      expect(screen.getAllByText('Select heads first')).toHaveLength(2)
      expect(screen.getByText('A new palette').closest('[role="menuitem"]')).toHaveAttribute('data-disabled')
      expect(screen.getByText('An existing palette…').closest('[role="menuitem"]')).toHaveAttribute('data-disabled')
    })
  })

  describe('⌘K’s Programmer group (programmer-toolbar plan D13)', () => {
    const command = (id: string) => readProgrammerCommands().find((c) => c.id === id)

    it('offers Record, Clear, Blind and the fade, each saying what it acts on, and runs them as the row does', () => {
      summary = { blind: false, entryCount: 3, lastIncluded: CUE }
      layers = [{}]
      act(() => setProgrammerFade('1000'))
      render(<ProgrammerActionBar projectId={1} />)
      expect(command('programmer.record')).toMatchObject({ label: 'Record…', hint: '3 values and 1 layer', canAct: true })
      expect(command('programmer.recordIncluded')).toMatchObject({ label: 'Record into Q4 Warm Wash', canAct: true })
      expect(command('programmer.recordLook')?.canAct).toBe(true)
      expect(command('programmer.clear')).toMatchObject({ hint: '3 values and 1 layer · over 1s', canAct: true })
      expect(command('programmer.blind')).toMatchObject({ label: 'Blind on', hint: 'over 1s', canAct: true })
      expect(
        readProgrammerCommands()
          .filter((c) => c.id.startsWith('programmer.fade.'))
          .map((c) => [c.label, c.canAct]),
      ).toEqual([
        ['Programmer fade: Snap', true],
        ['Programmer fade: 0.5s', true],
        ['Programmer fade: 1s', false],
        ['Programmer fade: 2s', true],
        ['Programmer fade: 3s', true],
      ])

      command('programmer.recordIncluded')!.run!()
      expect(sheets.openRecordInto).toHaveBeenLastCalledWith(CUE)
      command('programmer.clear')!.run!()
      expect(programmerClearAll).toHaveBeenCalledWith(1000)
      command('programmer.blind')!.run!()
      expect(programmerSetBlind).toHaveBeenCalledWith(true, 1000)
      act(() => command('programmer.fade.2000')!.run!())
      expect(screen.getByRole('combobox', { name: 'Fade time' })).toHaveTextContent('2s')
    })

    it('counts the programmer’s FX in what Clear and Record act on', () => {
      effects = [{ programmerOwned: true }, { programmerOwned: true }, { programmerOwned: false }]
      render(<ProgrammerActionBar projectId={1} />)
      expect(command('programmer.clear')).toMatchObject({ hint: '2 FX · snap', canAct: true })
      expect(command('programmer.record')?.hint).toBe('2 FX')
    })

    it('says Blind off while blind, and cannot act while the desk is offline', () => {
      summary = { blind: true, entryCount: 0, lastIncluded: null }
      desk.connected = false
      render(<ProgrammerActionBar projectId={1} />)
      expect(command('programmer.blind')).toMatchObject({ label: 'Blind off', canAct: false })
    })

    it('cannot Record, Clear or Record into a cue on an empty programmer', () => {
      render(<ProgrammerActionBar projectId={1} />)
      for (const id of ['programmer.record', 'programmer.recordIncluded', 'programmer.recordLook', 'programmer.clear', 'programmer.newPalette', 'programmer.updatePalette']) {
        expect(command(id)?.canAct, id).toBe(false)
      }
      expect(command('programmer.include')).toMatchObject({ canAct: true })
      command('programmer.include')!.run!()
      expect(sheets.openInclude).toHaveBeenCalledTimes(1)
    })

    it('opens A new palette from the selection’s heads', () => {
      const store = createMarqueeStore()
      store.set({ press: { targets: [{ type: 'fixture', key: 'a' }], askedFamilies: null, targetFamilies: [], targetEmitters: [] } })
      render(
        <MarqueeStoreContext.Provider value={store}>
          <ProgrammerActionBar projectId={1} />
        </MarqueeStoreContext.Provider>,
      )
      expect(command('programmer.newPalette')).toMatchObject({ hint: '1 head', canAct: true })
      act(() => command('programmer.newPalette')!.run!())
      expect(newPalette.last?.open).toBe(true)
      expect(command('programmer.updatePalette')).toMatchObject({ hint: '1 head', canAct: true })
      act(() => command('programmer.updatePalette')!.run!())
      expect(updatePalette.last?.open).toBe(true)
    })
  })
})
