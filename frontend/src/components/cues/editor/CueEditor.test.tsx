// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { toast } from 'sonner'
import { resetNotSaved } from '@/components/saves/notSaved'
import { EASING_CURVES } from '@/lib/easing'
import { saveQueue } from '@/lib/saveQueue'
import type { Cue } from '@/api/cuesApi'
import type { CueStackCueRow } from '@/api/cueStacksApi'

/**
 * The cue editor (show-cue-editing plan §4.1): the header's two halves — the entry's number and
 * follow written to the entry by its id, the name, fade and curve to the cue (P5) — the tab the
 * window remembers, the locked read-only rule, and the two hosts mounting this one editor.
 */

const landed = () => ({ unwrap: () => Promise.resolve() })
const patchCue = vi.fn(landed)
const patchEntry = vi.fn(landed)
let current: Cue
let edited = false

vi.mock('@/store/cues', () => ({
  usePatchProjectCueMutation: () => [patchCue],
  useProjectCueCookedQuery: () => ({ data: { cueId: 1, rows: [{}, {}, {}] } }),
}))
vi.mock('@/store/cueStacks', () => ({ usePatchCueStackEntryMutation: () => [patchEntry] }))
// The Cue tab's Move in dark section is `CueMoveInDarkSection.test.tsx`'s.
vi.mock('./CueMoveInDarkSection', () => ({ CueMoveInDarkSection: () => <div data-testid="move-in-dark-section" /> }))
vi.mock('@/components/cues/CueDarkGlyph', () => ({ CueDarkGlyph: () => null }))
vi.mock('@/store/cueHolds', () => ({ useCueEdited: () => edited }))
vi.mock('@/store/effects', () => ({ useSetCueEventsMutation: () => [vi.fn()] }))
const masters: Array<Record<string, unknown>> = [
  { id: 1, uuid: 'm1', masterIndex: 1, name: 'House', bpm: 120, source: 'MANUAL', referenceCount: 0 },
  { id: 2, uuid: 'm2', masterIndex: 2, name: 'Chase', bpm: 96, source: 'MANUAL', referenceCount: 0 },
  { id: 3, uuid: 'm3', masterIndex: 3, name: 'Half', bpm: 48, source: 'MANUAL', referenceCount: 0, followNum: 1, followDen: 2, followTargetUuid: 'm2' },
]
vi.mock('@/store/speedMasters', () => ({ useSpeedMasterListQuery: () => ({ data: masters }) }))
vi.mock('@/components/cues/CueRowParts', () => ({
  CueStatePip: () => <div data-testid="pip" />,
  cueArmLabel: () => '',
  CueTargetChip: () => <div />,
  useExpandedCue: () => ({ cueData: current, targets: [], isFetching: false }),
}))
vi.mock('./CueValuesGrid', () => ({ CueValuesGrid: () => <div data-testid="values" /> }))
// The Values grid's store is pinned in `CueValuesGrid.test.tsx`; here it is the provider alone.
vi.mock('./CueRowStore', () => ({
  CueRowStoreProvider: ({ children }: { children: React.ReactNode }) => <>{children}</>,
  useCueRowSaveState: () => 'clean',
}))
// The Looks and FX tables are pinned in `CueLooksFxTabs.test.tsx`.
vi.mock('./CueLooksTab', () => ({ CueLooksTab: () => <div data-testid="looks" /> }))
vi.mock('./CueTransitionTab', () => ({ CueTransitionTab: () => <div data-testid="transition" /> }))
vi.mock('./CueFxTab', () => ({ CueFxTab: () => <div data-testid="fx" /> }))
vi.mock('./CueValuesView', () => ({ CueValuesViewProvider: ({ children }: { children: React.ReactNode }) => <>{children}</> }))
vi.mock('@/components/scenery/CueSceneryEditor', () => ({
  CueSceneryEditorBody: (props: { disabled?: boolean }) => <div data-testid="scenery-editor" data-disabled={props.disabled} />,
}))
vi.mock('@/components/scenery/SceneryReadout', () => ({ CueSceneryReadout: () => <div data-testid="scenery-readout" /> }))
vi.mock('@/components/effects/CueEventsEditor', () => ({
  CueEventsEditor: (props: { disabled?: boolean }) => <div data-testid="events-editor" data-disabled={props.disabled} />,
  CueEventsReadout: () => <div data-testid="events-readout" />,
}))
vi.mock('@/components/hand/HandLayerTargets', () => ({ HandCueLayerStrip: () => null }))
vi.mock('@/components/busking/AddToBuskPageMenu', () => ({ AddToBuskPageMenu: () => <div data-testid="busk-append" /> }))
vi.mock('@/components/cues/CueTriggerEditor', () => ({ CueTriggerEditor: () => null }))
vi.mock('@/components/SaveStatusIndicator', () => ({ SaveStatusIndicator: () => <span data-testid="save-state" /> }))
// The card's own row and strip, for the two-hosts test.
vi.mock('@dnd-kit/sortable', () => ({
  useSortable: () => ({ attributes: {}, listeners: {}, setNodeRef: vi.fn(), transform: null, transition: undefined, isDragging: false }),
}))
vi.mock('@dnd-kit/utilities', () => ({ CSS: { Transform: { toString: () => undefined } } }))
vi.mock('@/components/runner/CueActions', () => ({ CueActions: () => <div data-testid="cue-actions" /> }))
vi.mock('@/hooks/useCueFade', () => ({
  useCueFade: () => ({ fadeProgress: null, fadeRemainMs: null }),
  useCueAutoProgress: () => null,
  useCueAutoSpan: () => null,
}))

import { CueEditor } from './CueEditor'
import { cueEditorTabStore } from './cueEditorTab'
import { CueCardEditor } from '@/components/runner/CueCardEditor'
import { CueEditorPane } from '@/components/runner/CueEditorPane'
import { CueActionDialogsContext, type CueActionDialogOpeners } from '@/components/runner/cueActionDialogsContext'

function makeCue(over: Partial<Cue> = {}): Cue {
  return {
    id: 1,
    name: 'Tabs out',
    layers: [],
    adHocFx: [],
    attributeAssignments: [],
    triggers: [],
    cueStackId: 7,
    cueStackName: 'Act 1',
    entryId: 101,
    sortOrder: 0,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
    fadeDurationMs: 2000,
    fadeCurve: 'LINEAR',
    cueNumber: '1',
    cueNumberAuto: false,
    entries: [
      { entryId: 101, stackId: 7, stackName: 'Act 1', sortOrder: 0, cueNumber: '1', cueNumberAuto: false, autoAdvance: false, autoAdvanceDelayMs: null },
      { entryId: 205, stackId: 8, stackName: 'Act 2', sortOrder: 3, cueNumber: '0', cueNumberAuto: false, autoAdvance: false, autoAdvanceDelayMs: null },
    ],
    notes: null,
    cueType: 'STANDARD',
    canEdit: true,
    canDelete: true,
    ...over,
  }
}

function draw(over: Partial<React.ComponentProps<typeof CueEditor>> = {}) {
  return render(<CueEditor projectId={1} cueId={1} entryId={101} locked={false} host="card" {...over} />)
}

/** Open an inline field by its visible face, type, and press Enter. */
function edit(label: string, value: string) {
  fireEvent.click(screen.getByRole('button', { name: new RegExp(`^${label}:`) }))
  const input = screen.getByRole('textbox', { name: label })
  fireEvent.change(input, { target: { value } })
  fireEvent.keyDown(input, { key: 'Enter' })
}

beforeEach(() => {
  edited = false
  current = makeCue()
  sessionStorage.clear()
  cueEditorTabStore.reset()
})
afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

/** Holds every save made after it in the queue, unsent, until the answer it returns. */
function blockSaves(): () => void {
  let answer!: () => void
  act(
    () =>
      void saveQueue.add<null>({
        send: () => new Promise((resolve) => (answer = () => resolve({ kind: 'saved', answer: null }))),
        onSaved: () => {},
        onRefused: () => {},
        onDropped: () => {},
        undoSaved: async () => {},
        stateOf: async () => 'UNSAVED',
      }),
  )
  return () => answer()
}

/** Each save goes out under an id of its own (`docs/ui-saving.md`). */
const SENT = expect.any(String)

describe('CueEditor', () => {
  describe('Edited since GO (show-cue-editing plan D4)', () => {
    const openers = (): CueActionDialogOpeners => ({
      openRecord: vi.fn(),
      openDelete: vi.fn(),
      openUpdateStage: vi.fn(),
      openUnlock: vi.fn(),
      openCopyTiming: vi.fn(),
    })
    const drawUnder = (dialogs: CueActionDialogOpeners, over: Partial<React.ComponentProps<typeof CueEditor>> = {}) =>
      render(
        <CueActionDialogsContext.Provider value={dialogs}>
          <CueEditor projectId={1} cueId={1} entryId={101} locked={false} host="card" {...over} />
        </CueActionDialogsContext.Provider>,
      )

    it('draws the chip and Update stage… only while the desk marks the cue edited', () => {
      drawUnder(openers())
      expect(document.querySelector('[data-edited-since-go]')).toBeNull()
      expect(screen.queryByRole('button', { name: /Update stage/ })).toBeNull()
      cleanup()
      edited = true
      drawUnder(openers())
      expect(document.querySelector('[data-cue-editor-header] [data-edited-since-go="1"]')?.textContent).toBe('Edited since GO')
      expect(screen.getByRole('button', { name: /Update stage/ })).toBeTruthy()
    })

    it('Update stage… opens the one confirm, naming the cue', () => {
      edited = true
      const dialogs = openers()
      drawUnder(dialogs)
      fireEvent.click(screen.getByRole('button', { name: /Update stage/ }))
      expect(dialogs.openUpdateStage).toHaveBeenCalledWith({ projectId: 1, cueId: 1, name: 'Q1 Tabs out' })
    })

    it('locked, asks to unlock rather than opening the confirm (§4.6)', () => {
      edited = true
      const dialogs = openers()
      const unlock = vi.fn()
      drawUnder(dialogs, { locked: true, onRequestUnlock: unlock })
      fireEvent.click(screen.getByRole('button', { name: /Update stage/ }))
      expect(dialogs.openUnlock).toHaveBeenCalledWith(unlock)
      expect(dialogs.openUpdateStage).not.toHaveBeenCalled()
    })
  })

  it('writes the number and the follow to the entry, by its id, and nothing to the cue', async () => {
    draw()
    edit('entry cue number', '14.5')
    await waitFor(() =>
      expect(patchEntry).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, stackId: 7, entryId: 101, cueId: 1, cueNumber: '14.5', placement: 'ASK' }),
    )
    edit('entry follow', '3s')
    await waitFor(() =>
      expect(patchEntry).toHaveBeenLastCalledWith({
        changeId: SENT,
        projectId: 1,
        stackId: 7,
        entryId: 101,
        cueId: 1,
        autoAdvance: true,
        autoAdvanceDelayMs: 3000,
      }),
    )
    expect(patchCue).not.toHaveBeenCalled()
  })

  it('writes the name and the fade to the cue, and nothing to the entry', async () => {
    draw()
    edit('cue name', 'Tabs in')
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 1, name: 'Tabs in' }),
    )
    edit('cue fade duration', '4s')
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 1, fadeDurationMs: 4000 }),
    )
    expect(patchEntry).not.toHaveBeenCalled()
  })

  it('a follow of 0 fires at once — it writes a 0 delay, not "no follow"', async () => {
    draw()
    edit('entry follow', '0')
    await waitFor(() =>
      expect(patchEntry).toHaveBeenLastCalledWith({
        changeId: SENT,
        projectId: 1,
        stackId: 7,
        entryId: 101,
        cueId: 1,
        autoAdvance: true,
        autoAdvanceDelayMs: 0,
      }),
    )
    current = makeCue({ autoAdvance: true, autoAdvanceDelayMs: 0 })
    cleanup()
    draw()
    edit('entry follow', '')
    await waitFor(() =>
      expect(patchEntry).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, stackId: 7, entryId: 101, cueId: 1, autoAdvance: false }),
    )
  })

  it('commits a header field half-typed when its host goes — a GO collapsing a live card', () => {
    const view = draw()
    fireEvent.click(screen.getByRole('button', { name: /^cue name:/ }))
    fireEvent.change(screen.getByRole('textbox', { name: 'cue name' }), { target: { value: 'Tabs in' } })
    expect(patchCue).not.toHaveBeenCalled()
    view.unmount()
    expect(patchCue).toHaveBeenCalledWith({ changeId: SENT, projectId: 1, cueId: 1, name: 'Tabs in' })
  })

  it('takes no edit while the desk is not answering, and says so where a field would', () => {
    draw()
    act(() => saveQueue.setOnline(false))
    const name = () => document.querySelector('[data-cue-editor-header] [title="The desk is not answering."]')
    expect(name()).not.toBeNull()
    expect(screen.queryByRole('button', { name: /cue name/ })).toBeNull()
    act(() => saveQueue.setOnline(true))
    expect(name()).toBeNull()
    expect(screen.getByRole('button', { name: /cue name/ })).toBeEnabled()
  })

  it('paused, closes the Scenery and Events tabs in place, so what they hold unsaved stays', () => {
    cueEditorTabStore.set('scenery')
    draw()
    const scenery = screen.getByTestId('scenery-editor')
    act(() => saveQueue.setOnline(false))
    expect(screen.getByTestId('scenery-editor')).toBe(scenery)
    expect(scenery.dataset.disabled).toBe('true')
    expect(scenery.closest('[title="The desk is not answering."]')).not.toBeNull()
    fireEvent.mouseDown(screen.getByRole('tab', { name: /Events/ }))
    expect(screen.getByTestId('events-editor').dataset.disabled).toBe('true')
    act(() => saveQueue.setOnline(true))
    expect(screen.getByTestId('events-editor').dataset.disabled).toBe('false')
  })

  it('paused, the Cue tab takes no new edit, and saves the note and the tempo typed before', () => {
    vi.useFakeTimers()
    try {
      cueEditorTabStore.set('cue')
      current = makeCue({
        speedMasters: [{ speedMasterUuid: 'm2', bpm: 128 }],
        triggers: [{ triggerType: 'ACTIVATION', scriptId: 3, scriptName: 'Reset', sortOrder: 0 } as Cue['triggers'][number]],
      })
      draw()
      const notes = screen.getByLabelText<HTMLTextAreaElement>('Notes')
      const bpm = screen.getByRole<HTMLInputElement>('spinbutton', { name: 'M2 · Chase tempo' })
      fireEvent.change(notes, { target: { value: 'Stand by LX' } })
      fireEvent.change(bpm, { target: { value: '140' } })
      act(() => saveQueue.setOnline(false))
      expect(notes).toHaveAttribute('readonly')
      expect(bpm).toHaveAttribute('readonly')
      expect(screen.getByRole('button', { name: /Master/ })).toBeDisabled()
      expect(screen.getByRole('button', { name: 'Remove M2 · Chase' })).toBeDisabled()
      expect(screen.getByRole('button', { name: /Hook/ })).toBeDisabled()
      expect(screen.getByText(/run "Reset"/).parentElement!.querySelector('button')).toBeNull()
      act(() => void vi.advanceTimersByTime(1_000))
      expect(saveQueue.getSnapshot().count).toBe(2)
      fireEvent.blur(notes)
      expect(saveQueue.getSnapshot().count).toBe(2)
    } finally {
      vi.useRealTimers()
    }
  })

  it('says why another project’s cue reads, rather than offering an unlock', () => {
    current = makeCue({ canEdit: false })
    draw()
    expect(screen.queryByRole('button', { name: /^cue name:/ })).toBeNull()
    expect(document.querySelector('[data-cue-editor-entry]')?.getAttribute('title')).toMatch(/another project/)
  })

  it('gives each editor of one cue its own field ids', () => {
    cueEditorTabStore.set('cue')
    render(
      <>
        <CueEditor projectId={1} cueId={1} entryId={101} locked={false} host="card" />
        <CueEditor projectId={1} cueId={1} entryId={205} locked={false} host="card" />
      </>,
    )
    const notes = screen.getAllByLabelText('Notes')
    expect(notes).toHaveLength(2)
    expect(notes[0].id).not.toBe(notes[1].id)
  })

  it('is a key region: the cue sheet beside it does not hear its keys', () => {
    draw()
    expect(document.querySelector('[data-cue-editor]')).toHaveAttribute('data-key-region')
  })

  it('names the stack beside the number, draws the shared chip, and the save state', () => {
    draw()
    const header = document.querySelector('[data-cue-editor-header]') as HTMLElement
    const entry = header.querySelector('[data-cue-editor-entry]') as HTMLElement
    expect(within(entry).getByText('Act 1')).toBeTruthy()
    expect(within(entry).getAllByText('Q1').length).toBeGreaterThan(0)
    expect(within(header).getByRole('button', { name: /in 2 stacks/ }).getAttribute('title')).toBe('Also Act 2 · Q0')
    expect(within(header).getByTestId('save-state')).toBeTruthy()
  })

  it('has no number or follow to write for a cue read with no context entry, and says why', () => {
    current = makeCue({ cueStackId: null, entryId: null })
    draw({ entryId: null })
    // Plain text, not a field — and the entry half says why.
    expect(screen.queryByRole('button', { name: /^entry cue number:/ })).toBeNull()
    expect(screen.queryByRole('button', { name: /^entry follow:/ })).toBeNull()
    expect(document.querySelector('[data-cue-editor-entry]')?.getAttribute('title')).toMatch(/several places/)
    // The cue's own half still edits.
    expect(screen.getByRole('button', { name: /^cue name:/ })).toBeTruthy()
  })

  it('draws the seven tabs with their counts, Values counting what GO lands', () => {
    current = makeCue({ layers: [{} as never, {} as never], scenery: [{} as never] })
    draw()
    const tabs = screen.getAllByRole('tab').map((t) => t.textContent)
    expect(tabs).toEqual(['Values3', 'Looks2', 'FX0', 'Transition', 'Scenery1', 'Events0', 'Cue'])
  })

  it('remembers the tab per window, and a new editor opens on it; an open one keeps its own', () => {
    const first = draw()
    expect(screen.getByTestId('values')).toBeTruthy()
    fireEvent.mouseDown(screen.getByRole('tab', { name: /Scenery/ }))
    expect(screen.getByTestId('scenery-editor')).toBeTruthy()
    expect(sessionStorage.getItem('cueEditor.tab')).toBe('"scenery"')
    // A second editor beside it opens on Scenery; moving it to Cue leaves the first where it is.
    const second = render(<CueEditor projectId={1} cueId={1} entryId={101} locked={false} host="pane" />)
    const secondEditor = second.container.querySelector('[data-cue-editor-host="pane"]') as HTMLElement
    expect(within(secondEditor).getByTestId('scenery-editor')).toBeTruthy()
    fireEvent.mouseDown(within(secondEditor).getByRole('tab', { name: /^Cue$/ }))
    const firstEditor = first.container.querySelector('[data-cue-editor-host="card"]') as HTMLElement
    expect(within(firstEditor).getByTestId('scenery-editor')).toBeTruthy()
  })

  it('opens on the tab a host asks for', () => {
    const view = draw({ tabRequest: { tab: 'fx', seq: 1 } })
    expect(screen.getByTestId('fx')).toBeTruthy()
    view.rerender(<CueEditor projectId={1} cueId={1} entryId={101} locked={false} host="card" tabRequest={{ tab: 'looks', seq: 2 }} />)
    expect(screen.getByTestId('looks')).toBeTruthy()
  })

  it('offers every curve the desk knows, each with its shape, and writes the one picked', async () => {
    current = makeCue()
    draw()
    fireEvent.keyDown(screen.getByRole('combobox', { name: 'cue fade curve' }), { key: 'ArrowDown' })
    const options = await screen.findAllByRole('option')
    expect(options.map((o) => o.querySelector('[data-curve]')?.getAttribute('data-curve'))).toEqual(EASING_CURVES)
    fireEvent.keyDown(screen.getByRole('option', { name: 'Cubic Out' }), { key: 'Enter' })
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 1, fadeCurve: 'CUBIC_OUT' }),
    )
  })

  it('locked, reads and writes nothing: the header is inert and the editing tabs are read-outs', () => {
    current = makeCue({ notes: 'Called on the bow' })
    draw({ locked: true })
    // Plain text where unlocked there are fields.
    expect(screen.queryByRole('button', { name: /^cue name:/ })).toBeNull()
    expect(screen.queryByRole('button', { name: /^entry cue number:/ })).toBeNull()
    expect(screen.getByText('Tabs out')).toBeTruthy()
    expect(screen.getByRole('combobox', { name: 'cue fade curve' })).toBeDisabled()
    fireEvent.mouseDown(screen.getByRole('tab', { name: /Scenery/ }))
    expect(screen.queryByTestId('scenery-editor')).toBeNull()
    fireEvent.mouseDown(screen.getByRole('tab', { name: /Events/ }))
    expect(screen.queryByTestId('events-editor')).toBeNull()
    fireEvent.mouseDown(screen.getByRole('tab', { name: /^Cue$/ }))
    expect(screen.getByText('Called on the bow')).toBeTruthy()
    expect(screen.queryByRole('textbox')).toBeNull()
    expect(screen.queryByTestId('busk-append')).toBeNull()
  })

  it.each(['card', 'pane', 'sheet'] as const)('the Cue tab adds a master, sets its BPM and removes a row in the %s host', async (host) => {
    cueEditorTabStore.set('cue')
    current = makeCue({ speedMasters: [{ speedMasterUuid: 'm2', bpm: 128 }] })
    draw({ host })
    const section = document.querySelector('[data-cue-speed-masters="edit"]') as HTMLElement
    expect(section).not.toBeNull()

    // + Master adds the first master the cue does not set, at its stored tempo, and saves the whole list.
    fireEvent.click(within(section).getByRole('button', { name: /Master/ }))
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({
        changeId: SENT,
        projectId: 1,
        cueId: 1,
        speedMasters: [
          { speedMasterUuid: 'm2', bpm: 128 },
          { speedMasterUuid: 'm1', bpm: 120 },
        ],
      }),
    )

    // A BPM commits on Enter; one outside 20–300 is never sent.
    const bpm = within(section).getByRole('spinbutton', { name: 'M2 · Chase tempo' })
    fireEvent.focus(bpm)
    fireEvent.change(bpm, { target: { value: '500' } })
    fireEvent.keyDown(bpm, { key: 'Enter' })
    expect(patchCue).toHaveBeenCalledTimes(1)
    fireEvent.change(bpm, { target: { value: '140' } })
    fireEvent.keyDown(bpm, { key: 'Enter' })
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({
        changeId: SENT,
        gesture: SENT,
        projectId: 1,
        cueId: 1,
        speedMasters: [
          { speedMasterUuid: 'm2', bpm: 140 },
          { speedMasterUuid: 'm1', bpm: 120 },
        ],
      }),
    )

    // One edit saved once it is finished, not once more for the blur and again for the pause.
    fireEvent.blur(bpm)

    fireEvent.click(within(section).getByRole('button', { name: 'Remove M1 · House' }))
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 1, speedMasters: [{ speedMasterUuid: 'm2', bpm: 140 }] }),
    )
  })

  describe('Notes typed while the desk is slow', () => {
    const field = () => screen.getByLabelText<HTMLTextAreaElement>('Notes')
    const type = (value: string) => {
      fireEvent.change(field(), { target: { value } })
      act(() => void vi.advanceTimersByTime(1_600))
    }
    let answers: (() => void)[]
    beforeEach(() => {
      vi.useFakeTimers()
      answers = []
      patchCue.mockImplementation(() => ({ unwrap: () => new Promise<void>((resolve) => answers.push(resolve)) }))
      cueEditorTabStore.set('cue')
      current = makeCue({ notes: 'Stand by' })
    })
    afterEach(() => {
      patchCue.mockImplementation(landed)
      vi.useRealTimers()
    })

    it('are saved once however often the field commits them', async () => {
      draw()
      type('Stand by LX')
      fireEvent.blur(field())
      cleanup()
      expect(saveQueue.getSnapshot().count).toBe(1)
      expect(patchCue).toHaveBeenCalledTimes(1)
    })

    it('go back to what was sent before them when undone, and send nothing again', async () => {
      const props = { projectId: 1, cueId: 1, entryId: 101, locked: false, host: 'card' } as const
      const view = render(<CueEditor {...props} />)
      type('Stand by LX')
      type('Stand by LX 4')
      expect(saveQueue.getSnapshot().count).toBe(2)
      await act(async () => void saveQueue.undoNewest())
      expect(field().value).toBe('Stand by LX')
      act(() => void vi.advanceTimersByTime(1_000))
      expect(saveQueue.getSnapshot().count).toBe(1)
      answers[0]()
      await act(() => vi.advanceTimersByTimeAsync(0))
      current = makeCue({ notes: 'Stand by LX' })
      view.rerender(<CueEditor {...props} />)
      fireEvent.blur(field())
      expect(saveQueue.getSnapshot().count).toBe(0)
    })

    it('go back to the cue’s own once every one is taken back, a trailing space and all', async () => {
      draw()
      blockSaves()
      type('Stand by LX ')
      type('Stand by LX 4 ')
      await act(async () => {
        saveQueue.undoNewest()
        saveQueue.undoNewest()
      })
      expect(field().value).toBe('Stand by')
      act(() => void vi.advanceTimersByTime(1_000))
      expect(saveQueue.getSnapshot().count).toBe(1)
    })

    it('are drawn again, and not overwritten, by a tab opened while they are on their way', () => {
      draw()
      type('Stand by LX')
      fireEvent.mouseDown(screen.getByRole('tab', { name: /Looks/ }))
      fireEvent.mouseDown(screen.getByRole('tab', { name: /^Cue$/ }))
      expect(field().value).toBe('Stand by LX')
      fireEvent.blur(field())
      expect(saveQueue.getSnapshot().count).toBe(1)
    })

    it('stay in the field when the desk refuses them', async () => {
      let refuse!: (error: unknown) => void
      patchCue.mockImplementation(() => ({ unwrap: () => new Promise<void>((_, reject) => (refuse = reject)) }))
      draw()
      type('Stand by LX')
      await act(async () => refuse({ status: 400, data: { error: 'too long' } }))
      expect(field().value).toBe('Stand by LX')
    })

    it.each([
      ['notes', 'Notes', 'Stand by LX'],
      ['tempo', 'M2 · Chase tempo', '140'],
    ])('are sent once, %s, where the desk refuses them and the editor then closes', async (_, label, value) => {
      current = makeCue({ notes: 'Stand by', speedMasters: [{ speedMasterUuid: 'm2', bpm: 128 }] } as Partial<Cue>)
      patchCue.mockImplementation(() => ({ unwrap: () => Promise.reject({ status: 404, data: { error: 'Cue not found' } }) }) as never)
      draw()
      const input = screen.getByLabelText(label)
      input.focus()
      fireEvent.change(input, { target: { value } })
      await act(() => vi.advanceTimersByTimeAsync(1_600))
      fireEvent.blur(input)
      cleanup()
      await act(() => vi.advanceTimersByTimeAsync(1_600))
      expect(patchCue).toHaveBeenCalledTimes(1)
    })

    it('are sent again once typed again after a refusal', async () => {
      patchCue.mockImplementationOnce(() => ({ unwrap: () => Promise.reject({ status: 400, data: { error: 'too long' } }) }) as never)
      draw()
      type('Stand by LX')
      await act(() => vi.advanceTimersByTimeAsync(0))
      fireEvent.change(field(), { target: { value: 'Stand by LX 4' } })
      type('Stand by LX')
      expect(patchCue).toHaveBeenCalledTimes(2)
    })
  })

  it('names each edit refused where the cue has been deleted', async () => {
    const gone = () => ({ unwrap: () => Promise.reject({ status: 404, data: { error: 'Cue not found' } }) }) as never
    patchCue.mockImplementation(gone)
    patchEntry.mockImplementation(gone)
    const said = vi.spyOn(toast, 'error')
    resetNotSaved()
    try {
      draw()
      const answer = blockSaves()
      edit('cue name', 'Tabs in')
      edit('entry follow', '3s')
      cleanup()
      await act(async () => answer())
      await waitFor(() => expect(saveQueue.getSnapshot().count).toBe(0))
      expect(said.mock.calls.map(([title, options]) => [title, options?.description])).toEqual([
        ['Not saved: Q1 · name. Cue not found.', undefined],
        ['2 changes not saved', 'Q1 · name. Cue not found.\nQ1 · follow. Cue not found.'],
      ])
    } finally {
      said.mockRestore()
      patchCue.mockImplementation(landed)
      patchEntry.mockImplementation(landed)
    }
  })

  describe('an edit taken back while the one before it is on its way', () => {
    let answers: ((cue?: Cue) => void)[]
    const editor = <CueEditor projectId={1} cueId={1} entryId={101} locked={false} host="card" />
    const newest = () => act(async () => void saveQueue.undoNewest())
    beforeEach(() => {
      answers = []
      patchCue.mockImplementation((() => ({ unwrap: () => new Promise((resolve) => answers.push(resolve)) })) as never)
      patchEntry.mockImplementation((() => ({ unwrap: () => new Promise((resolve) => answers.push(resolve as never)) })) as never)
    })
    afterEach(() => {
      patchCue.mockImplementation(landed)
      patchEntry.mockImplementation(landed)
    })

    it.each([
      ['cue name', 'Tabs in', 'Tabs half'],
      ['cue fade duration', '4.5s', '5.5s'],
      ['entry cue number', '14', '15'],
      ['entry follow', '3.5s', '4.5s'],
    ])('the %s goes back to that one', async (label, first, second) => {
      draw()
      const face = () => screen.getByRole('button', { name: new RegExp(`^${label}:`) }).getAttribute('aria-label')
      edit(label, first)
      edit(label, second)
      expect(face()).toContain(second)
      await newest()
      expect(face()).toContain(`: ${first}.`)
      // Opened and left alone, it has nothing to commit.
      fireEvent.click(screen.getByRole('button', { name: new RegExp(`^${label}:`) }))
      fireEvent.blur(screen.getByRole('textbox', { name: label }))
      expect(saveQueue.getSnapshot().count).toBe(1)
    })

    it('a name open as it was is not sent again when its save is taken back', async () => {
      draw()
      edit('cue fade duration', '4s')
      edit('cue name', 'Tabs in')
      fireEvent.click(screen.getByRole('button', { name: /^cue name:/ }))
      await newest()
      fireEvent.blur(screen.getByRole('textbox', { name: 'cue name' }))
      expect(saveQueue.getSnapshot().count).toBe(1)
      expect(screen.getByRole('button', { name: /^cue name: Tabs out/ })).toBeTruthy()
    })

    it('a name typed back to the stored one is sent, since another is on its way', async () => {
      draw()
      edit('cue name', 'Tabs in')
      edit('cue name', 'Tabs out')
      await act(async () => answers[0]())
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 1, name: 'Tabs out' })
    })

    it('Tempo on GO goes back to the list the desk has saved, and the next edit builds on that', async () => {
      cueEditorTabStore.set('cue')
      current = makeCue({ speedMasters: [] })
      const view = render(editor)
      const rows = () => [...document.querySelectorAll('[data-cue-speed-master-row]')].map((r) => r.getAttribute('data-cue-speed-master-row'))
      const add = () => fireEvent.click(screen.getByRole('button', { name: /Master/ }))
      add()
      const unblock = blockSaves()
      add()
      expect(rows()).toEqual(['m1', 'm2'])
      current = makeCue({ speedMasters: [{ speedMasterUuid: 'm1', bpm: 120 }] })
      await act(async () => answers[0](current))
      view.rerender(editor)
      await newest()
      expect(rows()).toEqual(['m1'])
      add()
      await act(async () => unblock())
      expect(patchCue).toHaveBeenLastCalledWith(
        expect.objectContaining({ speedMasters: [{ speedMasterUuid: 'm1', bpm: 120 }, { speedMasterUuid: 'm2', bpm: 96 }] }),
      )
    })

    it('a tempo goes back in its field, still being in it, and is not sent again as it is left', async () => {
      cueEditorTabStore.set('cue')
      current = makeCue({ speedMasters: [{ speedMasterUuid: 'm2', bpm: 128 }] })
      draw()
      blockSaves()
      const bpm = screen.getByRole<HTMLInputElement>('spinbutton', { name: 'M2 · Chase tempo' })
      act(() => bpm.focus())
      fireEvent.change(bpm, { target: { value: '140' } })
      fireEvent.keyDown(bpm, { key: 'Enter' })
      await newest()
      expect(bpm.value).toBe('128')
      act(() => bpm.blur())
      expect(saveQueue.getSnapshot().count).toBe(1)
    })

    it('a script hook goes back to the hooks sent before it, and the next builds on those', async () => {
      cueEditorTabStore.set('cue')
      const hook = (scriptName: string, scriptId: number) =>
        ({ triggerType: 'ACTIVATION', scriptId, scriptName, sortOrder: 0 }) as Cue['triggers'][number]
      current = makeCue({ triggers: [hook('Reset', 3), hook('Haze', 4), hook('Bell', 5)] })
      draw()
      const remove = (name: string) =>
        fireEvent.click(screen.getByText(new RegExp(`run "${name}"`)).parentElement!.querySelector('button')!)
      remove('Haze')
      remove('Bell')
      expect(screen.queryByText(/run "Haze"|run "Bell"/)).toBeNull()
      await newest()
      expect(screen.queryByText(/run "Haze"/)).toBeNull()
      expect(screen.getByText(/run "Bell"/)).toBeTruthy()
      remove('Reset')
      await act(async () => answers[0]())
      expect(patchCue).toHaveBeenLastCalledWith(
        expect.objectContaining({ triggers: [{ triggerType: 'ACTIVATION', scriptId: 5, sortOrder: 0 }] }),
      )
    })
  })

  it('+ Master passes over a follower while another master is free', () => {
    cueEditorTabStore.set('cue')
    masters.push({ id: 4, uuid: 'm4', masterIndex: 4, name: 'Wash', bpm: 110, source: 'MANUAL', referenceCount: 0 })
    try {
      current = makeCue({ speedMasters: [{ speedMasterUuid: 'm1', bpm: 120 }, { speedMasterUuid: 'm2', bpm: 96 }] })
      draw()
      const section = document.querySelector('[data-cue-speed-masters="edit"]') as HTMLElement
      fireEvent.click(within(section).getByRole('button', { name: /Master/ }))
      expect(patchCue).toHaveBeenLastCalledWith(
        expect.objectContaining({ speedMasters: expect.arrayContaining([{ speedMasterUuid: 'm4', bpm: 110 }]) }),
      )
    } finally {
      masters.pop()
    }
  })

  it('holds its rows over a refetch while a save is in flight, then settles on what the desk saved', async () => {
    cueEditorTabStore.set('cue')
    let resolve!: (cue: Cue) => void
    patchCue.mockImplementationOnce(() => ({ unwrap: () => new Promise<Cue>((r) => (resolve = r)) }) as never)
    current = makeCue({ speedMasters: [{ speedMasterUuid: 'm2', bpm: 128 }] })
    const view = draw()
    const section = () => document.querySelector('[data-cue-speed-masters="edit"]') as HTMLElement
    fireEvent.click(within(section()).getByRole('button', { name: /Master/ }))
    expect(section().querySelectorAll('[data-cue-speed-master-row]')).toHaveLength(2)

    // A refetch of the list as it stood lands mid-save: the draft stays.
    current = makeCue({ speedMasters: [{ speedMasterUuid: 'm2', bpm: 128 }] })
    view.rerender(<CueEditor projectId={1} cueId={1} entryId={101} locked={false} host="card" />)
    expect(section().querySelectorAll('[data-cue-speed-master-row]')).toHaveLength(2)

    await act(async () => {
      resolve(makeCue({ speedMasters: [{ speedMasterUuid: 'm2', bpm: 128 }, { speedMasterUuid: 'm1', bpm: 121 }] }))
    })
    expect(within(section()).getByRole('spinbutton', { name: 'M1 · House tempo' })).toHaveProperty('value', '121')
  })

  it('says a GO skips a follower or a deleted master', () => {
    cueEditorTabStore.set('cue')
    current = makeCue({ speedMasters: [{ speedMasterUuid: 'm3', bpm: 100 }, { speedMasterUuid: 'gone', bpm: 90 }] })
    draw()
    expect(screen.getByText('Follows M2 — skipped on GO')).toBeTruthy()
    expect(screen.getByText('The master was deleted — skipped on GO')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Remove Deleted master' })).toBeTruthy()
  })

  it('locked, the Cue tab reads the masters and edits none', () => {
    cueEditorTabStore.set('cue')
    current = makeCue({ speedMasters: [{ speedMasterUuid: 'm2', bpm: 128 }, { speedMasterUuid: 'm1', bpm: 92.5 }] })
    draw({ locked: true })
    const section = document.querySelector('[data-cue-speed-masters="read"]') as HTMLElement
    expect(within(section).getByText('M2 · Chase')).toBeTruthy()
    expect(within(section).getByText('128 bpm')).toBeTruthy()
    expect(within(section).getByText('92.5 bpm')).toBeTruthy()
    expect(within(section).queryByRole('button')).toBeNull()
    expect(within(section).queryByRole('spinbutton')).toBeNull()
  })

  it('the card and the table pane mount this one editor', () => {
    const row: CueStackCueRow = {
      id: 1,
      entryId: 101,
      name: 'Tabs out',
      sortOrder: 0,
      layerCount: 0,
      adHocFxCount: 0,
      autoAdvance: false,
      autoAdvanceDelayMs: null,
      fadeDurationMs: 2000,
      fadeCurve: 'LINEAR',
      cueNumber: '1',
      cueNumberAuto: false,
      notes: null,
      cueType: 'STANDARD',
    }
    const sheet = { current: document.createElement('div') }
    render(
      <>
        <CueCardEditor cue={row} stackId={7} projectId={1} expanded onToggleExpanded={() => {}} />
        <CueEditorPane projectId={1} content={{ kind: 'cue', rowId: 'entry:101', cueId: 1, entryId: 101 }} locked={false} sheetRef={sheet} />
      </>,
    )
    const editors = [...document.querySelectorAll('[data-cue-editor]')]
    expect(editors.map((e) => e.getAttribute('data-cue-editor-host'))).toEqual(['card', 'pane'])
    for (const editor of editors) {
      expect(editor.getAttribute('data-cue-editor')).toBe('1')
      expect(editor.querySelector('[data-cue-editor-header]')).not.toBeNull()
      expect(within(editor as HTMLElement).getAllByRole('tab')).toHaveLength(7)
    }
    // Both hosts' Cue tab carries the speed masters.
    for (const editor of editors) {
      fireEvent.mouseDown(within(editor as HTMLElement).getByRole('tab', { name: /^Cue$/ }))
      expect(editor.querySelector('[data-cue-speed-masters="edit"]')).not.toBeNull()
    }
  })
})
