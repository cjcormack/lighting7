// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router'
import type { CueUses } from '@/api/cuesApi'
import type { ShowEdit } from '@/lib/showEdits/showEdits'
import { cueRow } from '@/test/cueEntries'

/**
 * The cue action set on its own (show-cue-editing plan §5): what each action sends, the rule over
 * several rows, the D8 delete confirm and the lock without a way out. The card, the sheet and the
 * phone hosts are pinned where they mount it.
 */

const landed = (value: unknown = undefined) => ({ unwrap: () => Promise.resolve(value) })
const sendEdit = vi.fn((_edit: ShowEdit) => Promise.resolve<{ answer: unknown; requestIds: string[] }>({ answer: null, requestIds: [] }))
vi.mock('./sendShowEdit', () => ({
  sendShowEdit: (_projectId: number, edit: ShowEdit) => sendEdit(edit),
  sendShowEdits: (_projectId: number, edits: ShowEdit[]) => Promise.all(edits.map((edit) => sendEdit(edit))),
}))
const include = vi.fn()
const blindOn = vi.fn()
let preview: { uses: CueUses[] } | undefined
let running = false
let edited = false
let noStacks = false
const updateStage = vi.fn()

vi.mock('@/store/cues', () => ({
  useCueDeletePreviewQuery: (_arg: unknown, opts?: { skip?: boolean }) => ({
    data: opts?.skip ? undefined : preview,
    isFetching: false,
    isError: false,
  }),
  useUpdateCueStageMutation: () => [updateStage, { isLoading: false }],
  useProjectCueNameQuery: () => ({ currentData: { id: 1, uuid: 'cue-1', name: 'Opener' } }),
}))
vi.mock('@/store/cueHolds', () => ({ useCueEdited: () => edited }))
vi.mock('@/store/cueStacks', () => ({
  useProjectProgramStateQuery: () => ({ data: { activeStackId: running ? 7 : null, canEdit: true } }),
  useProjectCueStackListQuery: () => ({
    data: noStacks ? [] : [
      { id: 7, name: 'Act 1', type: 'STACK', cues: [cueRow(1), cueRow(2)] },
      { id: 8, name: 'Act 2', type: 'STACK', cues: [] },
      { id: 9, name: '—', type: 'SEPARATOR', cues: [] },
    ],
  }),
}))
vi.mock('@/store/programmer', () => ({
  programmerBlindOn: (fadeMs?: number) => blindOn(fadeMs),
  useProgrammerSummaryQuery: () => ({ data: { blind: false } }),
}))
vi.mock('@/components/programmer/useInclude', () => ({
  useInclude: () => ({ includeCue: include, isLoading: false }),
}))
vi.mock('@/components/programmer/RecordSheet', () => ({
  RecordSheet: (p: { targetCueId: number }) => <div data-testid="record-sheet">{p.targetCueId}</div>,
}))
vi.mock('@/components/cues/CopyTimingSheet', () => ({
  CopyTimingSheet: (p: { target: { cues: { cueId: number }[] } }) => <div data-testid="copy-timing">{p.target.cues.map((c) => c.cueId).join()}</div>,
}))
const toastError = vi.fn()
const toastSuccess = vi.fn()
const toastPlain = vi.fn()
vi.mock('sonner', () => ({
  toast: Object.assign((m: string, o?: unknown) => toastPlain(m, o), {
    success: (m: string) => toastSuccess(m),
    error: (m: string) => toastError(m),
  }),
}))
/** The other window on this project's programmer, as `store/windows` would answer it; null for none. */
let elsewhere: { id: string; name: string; view: string } | null = null
vi.mock('@/store/windows', () => ({
  programmerElsewhereNow: () => elsewhere,
  useProgrammerElsewhere: () => elsewhere,
}))
const replaceTargets = vi.fn()
vi.mock('@/store/selection', () => ({ replaceDeskSelectionTargets: (t: unknown) => replaceTargets(t) }))

import { CueActions, ONE_CUE_REASON, type CueActionRow } from './CueActions'
import { CueGoToContext, type CueGoTo } from './cueGoTo'
import { CueActionDialogsProvider } from './cueActionDialogs'
import { cuePaneOpenStore } from './CueEditorPane'
import { resetShowIncludeForTests } from '@/lib/showInclude'
import { setRemoteLinkForTests, type RemoteLink } from '@/lib/remoteMode'
import { assignTargetNow, closeAssignToSurface } from '@/components/surfaces/AssignToSurface'

const ROWS: CueActionRow[] = [
  { cueId: 1, name: 'Opener', cueNumber: '1', entryId: 101, stackId: 7 },
  { cueId: 2, name: 'Storm', cueNumber: '2', entryId: 102, stackId: 7 },
]

function draw(over: Partial<React.ComponentProps<typeof CueActions>> = {}) {
  return render(
    <MemoryRouter>
      <CueActions projectId={1} host="strip" rows={[ROWS[0]]} locked={false} {...over} />
    </MemoryRouter>,
  )
}

/** Open a Radix dropdown from its trigger — jsdom has no pointer for it. */
function openMenu(trigger: HTMLElement) {
  fireEvent.keyDown(trigger, { key: 'Enter' })
}

beforeEach(() => {
  running = false
  elsewhere = null
  edited = false
  noStacks = false
  updateStage.mockReturnValue(landed({ rows: 3, fx: { edited: 1, stopped: 1, started: 0 }, fadeMs: 2000, curve: 'LINEAR' }))
  preview = undefined
  sendEdit.mockImplementation((edit) =>
    Promise.resolve({
      answer: edit.op === 'duplicateCue' ? { cueId: edit.cueId + 50, name: 'copy', stackId: edit.stackId, entryId: edit.cueId + 150 } : null,
      requestIds: [],
    }),
  )
  include.mockResolvedValue({ fixtureKeys: [], groupKeys: [], warnings: [] })
  blindOn.mockResolvedValue(true)
})

afterEach(() => {
  cleanup()
  vi.clearAllMocks()
  resetShowIncludeForTests()
})

describe('CueActions', () => {
  it('over several rows disables the one-cue actions with the reason, and keeps the rest', () => {
    draw({ host: 'bar', rows: ROWS })
    for (const name of ['Edit in programmer', 'Load into programmer', 'Record…']) {
      const button = screen.getByRole('button', { name })
      expect(button).toHaveProperty('disabled', true)
      expect(button.getAttribute('title')).toBe(ONE_CUE_REASON)
    }
    for (const name of ['Duplicate', 'Remove from stack', 'Delete…']) {
      expect(screen.getByRole('button', { name })).toHaveProperty('disabled', false)
    }
  })

  it('duplicates each row in row order, to the end of its stack, naming the entry it came from', async () => {
    draw({ host: 'bar', rows: ROWS })
    fireEvent.click(screen.getByRole('button', { name: 'Duplicate' }))
    await waitFor(() => expect(sendEdit).toHaveBeenCalledTimes(2))
    expect(sendEdit.mock.calls.map(([arg]) => arg)).toEqual([
      { op: 'duplicateCue', cueId: 1, stackId: 7, entryId: 101 },
      { op: 'duplicateCue', cueId: 2, stackId: 7, entryId: 102 },
    ])
  })

  it('duplicates a cue with no single place with no entry', async () => {
    draw({ host: 'table', rows: [{ cueId: 3, name: 'Shared', cueNumber: null, entryId: null, stackId: null, placeCount: 2 }] })
    fireEvent.click(screen.getByRole('button', { name: 'Duplicate' }))
    await waitFor(() => expect(sendEdit).toHaveBeenCalledTimes(1))
    expect(sendEdit.mock.calls[0][0]).toEqual({ op: 'duplicateCue', cueId: 3, stackId: null, entryId: null })
  })

  it('opens one copy on the stack’s sticky view from outside the Show view', async () => {
    const Where = () => <span data-testid="where">{useLocation().pathname + useLocation().search}</span>
    render(
      <MemoryRouter>
        <CueActions projectId={1} host="menu" rows={[ROWS[0]]} locked={false} />
        <Where />
      </MemoryRouter>,
    )
    openMenu(screen.getByRole('button', { name: 'Cue actions' }))
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Duplicate' }))
    await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/projects/1/show/stacks/7?cue=51&entry=151'))
  })

  it('stays put in the Show view, hands the copies to the host and leaves the pane alone (venue-rig-fixes plan D12)', async () => {
    const Where = () => <span data-testid="where">{useLocation().pathname + useLocation().search}</span>
    for (const host of ['bar', 'timeline', 'strip'] as const) {
      const onDuplicated = vi.fn()
      cuePaneOpenStore.set(false)
      render(
        <MemoryRouter initialEntries={['/projects/1/show/stacks/7/table']}>
          <CueActions projectId={1} host={host} rows={ROWS} locked={false} fromShowView onDuplicated={onDuplicated} />
          <Where />
        </MemoryRouter>,
      )
      fireEvent.click(screen.getByRole('button', { name: 'Duplicate' }))
      await waitFor(() => expect(onDuplicated).toHaveBeenCalledExactlyOnceWith([151, 152]))
      expect(screen.getByTestId('where').textContent).toBe('/projects/1/show/stacks/7/table')
      expect(toastSuccess).toHaveBeenLastCalledWith('Duplicated 2 cues')
      expect(cuePaneOpenStore.getSnapshot()).toBe(false)
      cleanup()
    }
  })

  it('says a loose copy in the Show view landed in no stack, and hands the host nothing', async () => {
    sendEdit.mockResolvedValue({ answer: { cueId: 51, name: 'copy', stackId: null, entryId: null }, requestIds: [] })
    const onDuplicated = vi.fn()
    render(
      <MemoryRouter>
        <CueActions projectId={1} host="strip" rows={[ROWS[0]]} locked={false} fromShowView onDuplicated={onDuplicated} />
      </MemoryRouter>,
    )
    fireEvent.click(screen.getByRole('button', { name: 'Duplicate' }))
    await waitFor(() => expect(toastSuccess).toHaveBeenLastCalledWith('Duplicated as “copy”, in no stack'))
    expect(onDuplicated).not.toHaveBeenCalled()
  })

  it('removes each entry from its stack — never the cue — and asks nothing', () => {
    draw({ host: 'bar', rows: ROWS })
    fireEvent.click(screen.getByRole('button', { name: 'Remove from stack' }))
    expect(sendEdit.mock.calls.map(([arg]) => arg)).toEqual([
      { op: 'removeEntry', stackId: 7, entryId: 101, cueId: 1 },
      { op: 'removeEntry', stackId: 7, entryId: 102, cueId: 2 },
    ])
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('Delete… lists every use from the dry run in one confirm, then deletes them all with force', async () => {
    preview = {
      uses: [
        {
          cueId: 1,
          name: 'Opener',
          entries: [
            { stackId: 7, stackName: 'Act 1', entryId: 101, cueNumber: '1' },
            { stackId: 8, stackName: 'Act 2', entryId: 205, cueNumber: '14' },
          ],
          pads: [{ padId: 3, pageId: 1, pageName: 'Colours' }],
          slots: [{ slotId: 4, label: 'Page 1, slot 2' }],
          anchors: [{ entryId: 101, label: 'LX 1' }],
          bindings: [{ bindingId: 9, label: 'xtouch · fader-1 · bank 2' }],
        },
      ],
    }
    draw({ host: 'bar', rows: ROWS })
    fireEvent.click(screen.getByRole('button', { name: 'Delete…' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('Delete 2 cues?')).toBeTruthy()
    const lines = [...dialog.querySelectorAll('[data-cue-use]')].map((el) => el.textContent)
    expect(lines).toEqual([
      'In Act 1 as Q1 · Act 2 as Q14',
      'A busk pad on Colours',
      'Cue slot Page 1, slot 2',
      '1 prompt-book anchor (LX 1)',
      'Surface binding xtouch · fader-1 · bank 2 — stays, naming no cue',
    ])
    // The cue nothing names says so; and the binding's fate is said once, out loud.
    expect(within(dialog).getByText('Nothing else names it.')).toBeTruthy()
    expect(dialog.querySelector('[data-binding-note]')?.textContent).toMatch(/report a missing cue/)
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete' }))
    expect(sendEdit).toHaveBeenCalledWith({ op: 'deleteCues', cueIds: [1, 2] })
  })

  it('moves an entry whole through the move route — not add then remove', async () => {
    draw()
    openMenu(screen.getByRole('button', { name: 'More cue actions' }))
    const sub = await screen.findByRole('menuitem', { name: /Move to stack/ })
    fireEvent.keyDown(sub, { key: 'ArrowRight' })
    // Its own stack is not a destination.
    expect(screen.queryByRole('menuitem', { name: 'Act 1' })).toBeNull()
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Act 2' }))
    await waitFor(() =>
      expect(sendEdit).toHaveBeenCalledWith({ op: 'moveEntry', stackId: 7, entryId: 101, cueId: 1, toStackId: 8 }),
    )
    expect(sendEdit).toHaveBeenCalledTimes(1)
  })

  it('offers Go to this cue now for a cue off the playhead, locked or not', async () => {
    const goTo: CueGoTo = { reaches: (id) => id === 7, nextLabel: () => '', next: vi.fn(), goNow: vi.fn() }
    render(
      <MemoryRouter>
        <CueGoToContext.Provider value={goTo}>
          <CueActions projectId={1} host="strip" rows={[ROWS[0]]} locked />
        </CueGoToContext.Provider>
      </MemoryRouter>,
    )
    openMenu(screen.getByRole('button', { name: 'More cue actions' }))
    fireEvent.click(await screen.findByRole('menuitem', { name: /Go to this cue now/ }))
    expect(goTo.goNow).toHaveBeenCalledWith(7, 101)
  })

  it.each([
    ['drawn in a stack the desk has not moved it to', { ...ROWS[0], stackId: 8 }],
    ['made here', { ...ROWS[0], cueId: -2, entryId: -3 }],
  ])('plays nothing of a cue %s, and says why', async (_what, row) => {
    const goTo: CueGoTo = { reaches: () => true, nextLabel: () => '', next: vi.fn(), goNow: vi.fn() }
    render(
      <MemoryRouter>
        <CueGoToContext.Provider value={goTo}>
          <CueActions projectId={1} host="strip" rows={[row]} locked={false} />
        </CueGoToContext.Provider>
      </MemoryRouter>,
    )
    for (const name of ['Edit in programmer', 'More ways to edit', 'Load into programmer']) {
      expect(screen.getByRole('button', { name })).toBeDisabled()
      expect(screen.getByRole('button', { name })).toHaveAttribute('title', 'Not saved yet')
    }
    openMenu(screen.getByRole('button', { name: 'More cue actions' }))
    const goNow = await screen.findByRole('menuitem', { name: /Go to this cue now/ })
    expect(goNow).toHaveAttribute('title', 'Not saved yet')
    fireEvent.click(goNow)
    expect(goTo.goNow).not.toHaveBeenCalled()
  })

  it('still edits a cue the desk has not moved yet', () => {
    draw({ rows: [{ ...ROWS[0], stackId: 8 }] })
    for (const name of ['Duplicate', 'Remove from stack', 'Delete…']) expect(screen.getByRole('button', { name })).toBeEnabled()
  })

  it('offers no Go to this cue now on the playhead’s stack', async () => {
    draw()
    openMenu(screen.getByRole('button', { name: 'More cue actions' }))
    await screen.findByRole('menuitem', { name: /Move to stack/ })
    expect(screen.queryByRole('menuitem', { name: /Go to this cue now/ })).toBeNull()
  })

  it('locked with no way to unlock here: every action but Blind edit is disabled with the reason', () => {
    running = true
    draw({ locked: true, lockedReason: 'Locked — unlock the show on the Show view to edit' })
    expect(screen.getByRole('button', { name: 'Blind edit in programmer' })).toHaveProperty('disabled', false)
    for (const name of ['Load into programmer', 'Record…', 'Duplicate', 'Remove from stack', 'Delete…']) {
      const button = screen.getByRole('button', { name })
      expect(button).toHaveProperty('disabled', true)
      expect(button.getAttribute('title')).toBe('Locked — unlock the show on the Show view to edit')
    }
  })

  it('Blind edit loads nothing when the desk does not say Blind is on', async () => {
    running = true
    blindOn.mockResolvedValueOnce(false)
    draw({ locked: true, onRequestUnlock: vi.fn() })
    fireEvent.click(screen.getByRole('button', { name: 'Blind edit in programmer' }))
    await waitFor(() => expect(toastError).toHaveBeenCalled())
    expect(include).not.toHaveBeenCalled()
  })

  it('records the way back for ← Show only from the Show view (D16)', async () => {
    draw()
    fireEvent.click(screen.getByRole('button', { name: 'Load into programmer' }))
    await waitFor(() => expect(include).toHaveBeenCalledTimes(1))
    expect(sessionStorage.getItem('show.include')).toBeNull()
    cleanup()
    draw({ fromShowView: true })
    fireEvent.click(screen.getByRole('button', { name: 'Load into programmer' }))
    await waitFor(() =>
      expect(JSON.parse(sessionStorage.getItem('show.include') ?? 'null')).toEqual({
        projectId: 1,
        cueId: 1,
        entryId: 101,
      }),
    )
  })

  it('a click inside its dialogs does not reach the host the menu sits in', async () => {
    const hostClick = vi.fn()
    render(
      <MemoryRouter>
        <div onClick={hostClick}>
          <CueActions projectId={1} host="menu" rows={[ROWS[0]]} locked={false} />
        </div>
      </MemoryRouter>,
    )
    openMenu(screen.getByRole('button', { name: 'Cue actions' }))
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Delete…' }))
    hostClick.mockClear()
    fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Cancel' }))
    expect(hostClick).not.toHaveBeenCalled()
  })

  describe('the dialogs outlive their host', () => {
    /** A live card: its strip is drawn only while it is open, as the cards view's is. */
    function LiveCard({ open }: { open: boolean }) {
      return open ? <CueActions projectId={1} host="strip" rows={[ROWS[0]]} locked={false} /> : null
    }
    function drawCard(open: boolean) {
      return (
        <MemoryRouter>
          <CueActionDialogsProvider>
            <LiveCard open={open} />
          </CueActionDialogsProvider>
        </MemoryRouter>
      )
    }

    it('a GO from elsewhere collapsing the live card does not close its Record sheet', () => {
      const view = render(drawCard(true))
      fireEvent.click(screen.getByRole('button', { name: 'Record…' }))
      expect(screen.getByTestId('record-sheet').textContent).toBe('1')
      // The GO: the card was open only because it was live, and it closes.
      view.rerender(drawCard(false))
      expect(screen.queryByRole('button', { name: 'Record…' })).toBeNull()
      expect(screen.getByTestId('record-sheet').textContent).toBe('1')
    })

    it('nor its delete confirm', async () => {
      preview = { uses: [] }
      const view = render(drawCard(true))
      fireEvent.click(screen.getByRole('button', { name: 'Delete…' }))
      await screen.findByRole('dialog')
      view.rerender(drawCard(false))
      const dialog = screen.getByRole('dialog')
      fireEvent.click(within(dialog).getByRole('button', { name: 'Delete' }))
      expect(sendEdit).toHaveBeenCalledWith({ op: 'deleteCues', cueIds: [1] })
    })
  })

  it('Record… opens the Record sheet on the cue', () => {
    draw()
    fireEvent.click(screen.getByRole('button', { name: 'Record…' }))
    expect(screen.getByTestId('record-sheet').textContent).toBe('1')
  })

  it('draws the phone card’s ⋯ menu in §5’s order, the face first', async () => {
    running = true
    draw({ host: 'menu' })
    openMenu(screen.getByRole('button', { name: 'Cue actions' }))
    const items = (await screen.findAllByRole('menuitem')).map((el) => el.textContent)
    expect(items).toEqual([
      'Blind edit in programmer',
      'Edit in programmer',
      'Load into programmer',
      'Record…',
      'Duplicate',
      'Remove from stack',
      'Delete…',
      'Add to stack…',
      'Move to stack…',
      'Copy timing to…',
      'Copy OSC address',
      'Assign to surface…',
      'Copy link',
    ])
  })

  it('opens Assign to surface… on the cue, named by its number', async () => {
    draw({ host: 'menu' })
    openMenu(screen.getByRole('button', { name: 'Cue actions' }))
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Assign to surface…' }))
    expect(assignTargetNow()).toEqual({ name: 'Q1 · Opener', subjects: [{ type: 'record', kind: 'CUE', uuid: 'cue-1' }], projectId: 1 })
    closeAssignToSurface()
  })

  it('Copy timing to… opens on every row, and locked asks to unlock', async () => {
    const { unmount } = draw({ host: 'timeline', rows: ROWS })
    openMenu(screen.getByRole('button', { name: 'More cue actions' }))
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Copy timing to…' }))
    expect(screen.getByTestId('copy-timing')).toHaveTextContent('1,2')
    unmount()
    draw({ host: 'bar', rows: ROWS, locked: true, onRequestUnlock: vi.fn() })
    openMenu(screen.getByRole('button', { name: 'More cue actions' }))
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Copy timing to…' }))
    expect(await screen.findByRole('alertdialog')).toHaveTextContent('Unlock the show to edit?')
    expect(screen.queryByTestId('copy-timing')).toBeNull()
  })

  it('Copy timing to… is off, saying why, in a show with no stack', async () => {
    noStacks = true
    draw({ host: 'table', rows: [{ ...ROWS[0], cueNumber: null, entryId: null, stackId: null }] })
    openMenu(screen.getByRole('button', { name: 'More cue actions' }))
    const item = await screen.findByRole('menuitem', { name: 'Copy timing to…' })
    expect(item).toHaveAttribute('aria-disabled', 'true')
    expect(item).toHaveAttribute('title', 'No stack in this show to copy it through')
  })

  it('draws no Copy link in remote mode, whose origin only the cloud’s shell can open', async () => {
    setRemoteLinkForTests({} as RemoteLink)
    try {
      draw({ host: 'menu' })
      openMenu(screen.getByRole('button', { name: 'Cue actions' }))
      const items = (await screen.findAllByRole('menuitem')).map((el) => el.textContent)
      expect(items).toContain('Move to stack…')
      expect(items).not.toContain('Copy link')
    } finally {
      setRemoteLinkForTests(null)
    }
  })

  describe('Update stage… (show-cue-editing plan §4.4)', () => {
    it('follows Record… in the menu while the cue is edited since GO, and not otherwise', async () => {
      draw({ host: 'menu' })
      openMenu(screen.getByRole('button', { name: 'Cue actions' }))
      expect((await screen.findAllByRole('menuitem')).map((el) => el.textContent)).not.toContain('Update stage…')
      cleanup()

      edited = true
      draw({ host: 'menu' })
      openMenu(screen.getByRole('button', { name: 'Cue actions' }))
      const items = (await screen.findAllByRole('menuitem')).map((el) => el.textContent)
      expect(items.slice(items.indexOf('Record…'), items.indexOf('Record…') + 2)).toEqual(['Record…', 'Update stage…'])
    })

    it('opens one confirm naming the cue and the dry run’s counts, which sends one update-stage', async () => {
      edited = true
      draw({ host: 'menu' })
      openMenu(screen.getByRole('button', { name: 'Cue actions' }))
      fireEvent.click(await screen.findByRole('menuitem', { name: 'Update stage…' }))
      const dialog = await screen.findByRole('dialog')
      expect(within(dialog).getByText('Update stage to Q1 Opener?')).toBeTruthy()
      await waitFor(() => expect(dialog.querySelector('[data-update-stage-counts]')?.textContent).toContain('3 values change, over its 2.0s fade'))
      expect(dialog.querySelector('[data-update-stage-counts]')?.textContent).toContain('1 FX edited in place · 1 stopped')
      expect(updateStage.mock.calls.map(([arg]) => arg)).toEqual([{ projectId: 1, cueId: 1, dryRun: true }])

      fireEvent.click(within(dialog).getByRole('button', { name: 'Update stage' }))
      await waitFor(() => expect(updateStage).toHaveBeenCalledTimes(2))
      expect(updateStage.mock.calls[1][0]).toEqual({ projectId: 1, cueId: 1, dryRun: false })
    })

    it('locked, asks to unlock and sends nothing', async () => {
      edited = true
      const unlock = vi.fn()
      draw({ host: 'menu', locked: true, onRequestUnlock: unlock })
      openMenu(screen.getByRole('button', { name: 'Cue actions' }))
      fireEvent.click(await screen.findByRole('menuitem', { name: 'Update stage…' }))
      expect(await screen.findByText('Unlock the show to edit?')).toBeTruthy()
      expect(updateStage).not.toHaveBeenCalled()
    })
  })
})

describe('Edit in programmer with the programmer open elsewhere (timeline-rig plan D1–D3)', () => {
  const Where = () => <span data-testid="where">{useLocation().pathname}</span>
  const HOSTS = ['strip', 'bar', 'menu', 'table', 'timeline'] as const
  const SCREEN_2 = { id: 'row-2', name: 'Screen 2', view: '/projects/1/programmer' }

  function drawAt(host: (typeof HOSTS)[number]) {
    return render(
      <MemoryRouter initialEntries={['/projects/1/show']}>
        <CueActions projectId={1} host={host} rows={[ROWS[0]]} locked={false} />
        <Where />
      </MemoryRouter>,
    )
  }

  async function press(host: (typeof HOSTS)[number], label: string) {
    if (host === 'menu') {
      openMenu(screen.getByRole('button', { name: 'Cue actions' }))
      fireEvent.click(await screen.findByRole('menuitem', { name: label }))
    } else if (label === 'Edit in programmer') {
      fireEvent.click(screen.getByRole('button', { name: label }))
    } else {
      openMenu(screen.getByRole('button', { name: 'More ways to edit' }))
      fireEvent.click(await screen.findByRole('menuitem', { name: label }))
    }
  }

  beforeEach(() => {
    include.mockResolvedValue({ fixtureKeys: ['spot-1', 'spot-2'], groupKeys: ['Wash'], warnings: [] })
  })

  it.each(HOSTS)('from the %s, navigates with no programmer open elsewhere, and writes no selection', async (host) => {
    drawAt(host)
    await press(host, 'Edit in programmer')
    await waitFor(() => expect(screen.getByTestId('where').textContent).toBe('/projects/1/programmer'))
    expect(replaceTargets).not.toHaveBeenCalled()
    expect(toastPlain).not.toHaveBeenCalled()
  })

  it.each(HOSTS)('from the %s, stays with one, selects the Included heads and names the window', async (host) => {
    elsewhere = SCREEN_2
    drawAt(host)
    await press(host, 'Edit in programmer')
    await waitFor(() => expect(toastPlain).toHaveBeenCalledTimes(1))
    expect(screen.getByTestId('where').textContent).toBe('/projects/1/show')
    expect(include).toHaveBeenCalledWith(1, 101)
    expect(replaceTargets).toHaveBeenCalledWith([
      { type: 'fixture', key: 'spot-1' },
      { type: 'fixture', key: 'spot-2' },
      { type: 'group', key: 'Wash' },
    ])
    expect(toastPlain.mock.calls[0][0]).toBe('Q1 Opener loaded into the programmer on Screen 2')
  })

  it('says in the face’s title where the cue will go', () => {
    elsewhere = SCREEN_2
    drawAt('strip')
    expect(screen.getByRole('button', { name: 'Edit in programmer' }).getAttribute('title')).toBe(
      'Load this cue into the programmer on Screen 2 and stay here — it goes live on stage',
    )
  })

  it('the toast’s Open here navigates this window', async () => {
    elsewhere = SCREEN_2
    drawAt('strip')
    await press('strip', 'Edit in programmer')
    await waitFor(() => expect(toastPlain).toHaveBeenCalledTimes(1))
    const options = toastPlain.mock.calls[0][1] as { action: { label: string; onClick: () => void } }
    expect(options.action.label).toBe('Open here')
    act(() => options.action.onClick())
    expect(screen.getByTestId('where').textContent).toBe('/projects/1/programmer')
  })

  it('Blind edit still waits for Blind, then stays', async () => {
    elsewhere = SCREEN_2
    let blindCameOn: (on: boolean) => void = () => {}
    blindOn.mockReturnValueOnce(new Promise<boolean>((resolve) => (blindCameOn = resolve)))
    drawAt('strip')
    await press('strip', 'Blind edit in programmer')
    await waitFor(() => expect(blindOn).toHaveBeenCalledTimes(1))
    expect(include).not.toHaveBeenCalled()
    await act(async () => blindCameOn(true))
    await waitFor(() => expect(toastPlain).toHaveBeenCalledTimes(1))
    expect(toastPlain.mock.calls[0][0]).toBe('Q1 Opener loaded blind into the programmer on Screen 2')
    expect(screen.getByTestId('where').textContent).toBe('/projects/1/show')
    expect(replaceTargets).toHaveBeenCalledTimes(1)
  })

  it('Load stays here, and writes no selection or toast', async () => {
    elsewhere = SCREEN_2
    drawAt('strip')
    fireEvent.click(screen.getByRole('button', { name: 'Load into programmer' }))
    await waitFor(() => expect(include).toHaveBeenCalledTimes(1))
    expect(replaceTargets).not.toHaveBeenCalled()
    expect(toastPlain).not.toHaveBeenCalled()
  })
})

