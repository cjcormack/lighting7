// @vitest-environment jsdom
import { cueRow, markerRow } from '@/test/cueEntries'
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { memo, type ComponentProps } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { CueStack } from '@/api/cueStacksApi'
import type {
  StackTimeline as StackTimelineData,
  TimelineEditOp,
  TimelineEditResponse,
  TimelineEntry,
  TimelineFx,
  TimelineLayer,
  TimelineRig,
  TimelineRigCell,
  TimelineRigColumns,
} from '@/api/stackTimelineApi'
import type { ShowEdit } from '@/lib/showEdits/showEdits'

/**
 * Editing the Timeline (stack-timeline plan §4.4): every gesture — a second click, ⏎, ⌫, a drag of
 * a run's end, the bar's On · Off · Fill ↓, Replace and Settings, a scenery cell's popover —
 * is **exactly one** request to `timeline/edit`; locked, each asks to unlock and sends nothing.
 */
let TIMELINE: StackTimelineData | undefined
let ANSWER: TimelineEditResponse & { requestId?: string | null }
const requests: { ops: TimelineEditOp[] }[] = []
const edit = vi.fn((arg: { ops: TimelineEditOp[] }) => {
  requests.push(arg)
  return { unwrap: () => Promise.resolve(ANSWER) }
})
/** What a dry run answers: [CHECK], unless a test sets it to a refusal. */
let CHECK: TimelineEditResponse | { refused: string[] } | undefined
const checks: { ops: TimelineEditOp[] }[] = []
const check = vi.fn((arg: { ops: TimelineEditOp[] }) => {
  checks.push(arg)
  const answer = CHECK
  return {
    unwrap: () =>
      answer == null
        ? new Promise<never>(() => {})
        : 'refused' in answer
          ? Promise.reject({ data: { problems: answer.refused.map((message, op) => ({ op, message })) } })
          : Promise.resolve(answer),
  }
})
let RIG: TimelineRig | undefined
/** When the rig read was last fetched, as RTK Query stamps it. */
let RIG_READ_AT = 1
let RIG_COLUMNS: TimelineRigColumns | undefined
const sendEdit = vi.fn((_edit: ShowEdit) => Promise.resolve<{ answer: unknown; requestIds: string[] }>({ answer: null, requestIds: [] }))
vi.mock('./sendShowEdit', () => ({
  sendShowEdit: (_projectId: number, edit: ShowEdit) => sendEdit(edit),
  sendShowEdits: (_projectId: number, edits: ShowEdit[]) => Promise.all(edits.map((edit) => sendEdit(edit))),
}))
/** The list as the desk has it; null draws the stack as it is. */
let DESK_STACKS: CueStack[] | null = null
vi.mock('@/store/cueStacks', () => ({
  useProjectCueStackListQuery: () => ({ data: DESK_STACKS ?? [STACK] }),
  useCueStackTimelineQuery: () => ({ data: TIMELINE }),
  useCueStackMoveInDarkQuery: () => ({ data: undefined }),
  useEditCueStackTimelineMutation: () => [edit, { isLoading: false }],
  useCheckCueStackTimelineEditMutation: () => [check],
  useCueStackTimelineRigQuery: () => ({ data: RIG, fulfilledTimeStamp: RIG_READ_AT }),
  useCueStackRigColumnsQuery: () => ({ data: RIG_COLUMNS }),
  useSetCueStackRigColumnsMutation: () => [vi.fn()],
}))
/** One array each, as the store hands the same list out until it is read again. */
const FIXTURES = [{ key: 'hex-1', name: 'Hex 1' }]
const NONE: never[] = []
vi.mock('@/store/fixtures', () => ({ useVisibleFixtureListQuery: () => ({ data: FIXTURES }) }))
vi.mock('@/store/groups', () => ({ useGroupListQuery: () => ({ data: NONE }) }))
const PALETTES = [
  { id: 7, name: 'Lavender', isGeneric: true, family: 'COLOUR', rows: [] },
  { id: 8, name: 'Amber', isGeneric: true, family: 'COLOUR', rows: [] },
]
vi.mock('@/store/palettes', () => ({
  usePaletteListQuery: () => ({ data: PALETTES }),
}))
vi.mock('@/store/fixtureFx', () => ({ useFxLibraryQuery: () => ({ data: [{ name: 'Wave', family: 'intensity' }] }) }))
vi.mock('@/store/looks', () => ({ useLookListQuery: () => ({ data: [{ id: 4, name: 'Warm', families: ['INTENSITY'] }] }) }))
vi.mock('@/store/speedMasters', () => ({
  useSpeedMasterListQuery: () => ({ data: [] }),
  useSpeedMasterLiveQuery: (_arg?: unknown, options?: { selectFromResult?: (r: { data: unknown[] }) => unknown }) =>
    options?.selectFromResult ? options.selectFromResult({ data: [] }) : { data: [] },
}))
const ELEMENTS = [{ uuid: 'tabs', name: 'House tabs', kind: 'DRAPE', positionZ: 0, params: { operation: 'DRAW', states: { open: 1 } } }]
vi.mock('@/store/stageElements', () => ({ useStageElementListQuery: () => ({ data: ELEMENTS }) }))
const replaceDeskSelectionTargets = vi.fn()
vi.mock('@/store/selection', () => ({ useDeskSelection: () => NONE, replaceDeskSelectionTargets: (...a: unknown[]) => replaceDeskSelectionTargets(...a) }))
let ELSEWHERE: { id: string; name: string; view: string } | null = null
vi.mock('@/store/windows', async (original) => ({ ...(await original<typeof import('@/store/windows')>()), useProgrammerElsewhere: () => ELSEWHERE }))
const publishIncludeSelection = vi.fn()
vi.mock('@/store/includeSelection', async (original) => ({
  ...(await original<typeof import('@/store/includeSelection')>()),
  publishIncludeSelection: (...a: unknown[]) => publishIncludeSelection(...a),
}))
const includeCue = vi.fn(() => Promise.resolve({ fixtureKeys: ['hex-1', 'hex-2'], groupKeys: [], warnings: [] }))
vi.mock('@/components/programmer/useInclude', () => ({ useInclude: () => ({ includeCue }) }))
/** The rig popover's rows are the cue editor's Values grid, stood in for by the three writes its store sends its host. */
const HOST_WRITES: Record<'values' | 'press' | 'fx', TimelineEditOp[]> = {
  values: [
    { op: 'stateSet', cueId: 1, target: { type: 'fixture', key: 'hex-1' }, attribute: 'dimmer', value: '128' },
    { op: 'stateSet', cueId: 1, target: { type: 'fixture', key: 'hex-1' }, attribute: 'rgbColour', value: null },
  ],
  press: [{ op: 'layerPress', cueId: 1, source: { kind: 'PALETTE', id: 1 }, targets: [{ type: 'fixture', key: 'hex-1' }], families: ['COLOUR'] }],
  fx: [{ op: 'fxOn', cueId: 1, effect: { targetType: 'fixture', targetKey: 'hex-1', fxType: 'Wave', family: 'intensity', attribute: 'dimmer', cycle: 1, blendMode: 'OVERRIDE', order: 'NORMAL' } as never }],
}
vi.mock('@/components/cues/editor/CueRowStore', async (original) => ({
  ...(await original<typeof import('@/components/cues/editor/CueRowStore')>()),
  CueRowStoreProvider: (props: {
    timeline?: (ops: TimelineEditOp[], gesture: 'values' | 'press' | 'fx') => Promise<TimelineEditResponse | null>
    readOnly: boolean
    children: React.ReactNode
  }) => (
    <div data-row-store data-read-only={props.readOnly ? '' : undefined}>
      {(['values', 'press', 'fx'] as const).map((gesture) => (
        <button key={gesture} type="button" onClick={() => void props.timeline?.(HOST_WRITES[gesture], gesture)}>
          Send {gesture}
        </button>
      ))}
      {props.children}
    </div>
  ),
}))
vi.mock('@/components/cues/editor/CueValuesView', async (original) => ({
  ...(await original<typeof import('@/components/cues/editor/CueValuesView')>()),
  CueValuesViewProvider: (props: { focus?: { key: string } | null; children: React.ReactNode }) => <div data-values-focus={props.focus?.key}>{props.children}</div>,
}))
vi.mock('@/components/cues/editor/CueValuesGrid', () => ({ CueValuesGrid: (props: { readOnlyReason: string | null }) => <div data-values-grid={props.readOnlyReason ?? ''} /> }))
let EDITED = false
vi.mock('@/store/cueHolds', () => ({ useCueEdited: () => EDITED }))
/** The cue of each row drawn: the row head reads its fade as it draws. */
const rowDraws = vi.hoisted(() => ({ cueIds: [] as number[] }))
vi.mock('@/hooks/useCueFade', () => ({
  useCueFade: (_stackId: unknown, cueId: number) => {
    rowDraws.cueIds.push(cueId)
    return { fadeProgress: null, fadeRemainMs: null }
  },
  useCueAutoProgress: () => null,
  useCueAutoSpan: () => null,
}))
vi.mock('@/hooks/useMediaQuery', () => ({ useMediaQuery: () => false }))
vi.mock('@/components/cues/editor/CueEditor', () => ({
  CueEditor: (props: { valuesFocus?: { key: string } | null; tabRequest?: { tab: string } | null }) => (
    <div data-cue-editor data-focus={props.valuesFocus?.key ?? ''} data-tab={props.tabRequest?.tab ?? ''} />
  ),
}))
vi.mock('@/components/scenery/SceneryControl', () => ({
  SceneryControl: (props: { onWrite: (patch: Record<string, unknown>) => void }) => (
    <button type="button" onClick={() => props.onWrite({ open: 0.5 })}>
      Half
    </button>
  ),
}))
/** The History's undo by request (timeline-rig plan D23), which the toast's Undo goes through. */
const undoRequests = vi.fn()
vi.mock('@/components/history/historyActions', () => ({
  entryUndoAction: (projectId: number, requestIds: readonly string[]) => ({ label: 'Undo', onClick: () => undoRequests(projectId, requestIds) }),
}))
vi.mock('./TimelineFxPickPopover', () => ({
  TimelineFxPickPopover: (props: { onPick: (effect: unknown) => void; onClose: () => void }) => (
    <div data-timeline-fx-pick>
      <button type="button" onClick={() => (props.onPick({ fxType: 'Wave', targetType: 'fixture', targetKey: 'hex-1' }), props.onClose())}>
        Pick Wave
      </button>
    </div>
  ),
}))
const toast = vi.fn()
const notSaved = vi.hoisted(() => vi.fn())
vi.mock('sonner', () => ({ toast: Object.assign((...args: unknown[]) => toast(...args), { error: notSaved, dismiss: () => {} }) }))
const navigate = vi.fn()
vi.mock('react-router', async (original) => ({ ...(await original<typeof import('react-router')>()), useNavigate: () => navigate }))
const openUpdateStage = vi.fn()
vi.mock('./cueActionDialogsContext', () => ({ useSharedCueActionDialogs: () => ({ openUpdateStage }) }))
/** Draws of the parts around the sheet, each behind the memo it has, and of the sheet's cells. */
const partDraws = vi.hoisted(() => ({ filters: 0, actions: 0, cells: 0 }))
vi.mock('./TimelineFilterBar', async (original) => {
  const { TimelineFilterBar } = await original<typeof import('./TimelineFilterBar')>()
  return {
    TimelineFilterBar: memo(function CountedFilterBar(props: ComponentProps<typeof TimelineFilterBar>) {
      partDraws.filters++
      return <TimelineFilterBar {...props} />
    }),
  }
})
vi.mock('@/components/sheet/cellSelection', async (original) => {
  const actual = await original<typeof import('@/components/sheet/cellSelection')>()
  return {
    ...actual,
    cellSelectionClass: (...args: Parameters<typeof actual.cellSelectionClass>) => {
      partDraws.cells++
      return actual.cellSelectionClass(...args)
    },
  }
})
vi.mock('./CueActions', () => ({
  CueActions: memo(function CountedCueActions() {
    partDraws.actions++
    return <div data-testid="cue-actions" />
  }),
  PROGRAMMER_ELSEWHERE_TOAST_ID: 'programmer-elsewhere',
}))
vi.mock('@tanstack/react-virtual', () => ({
  useVirtualizer: ({ count, estimateSize }: { count: number; estimateSize: () => number }) => ({
    getTotalSize: () => count * estimateSize(),
    getVirtualItems: () => Array.from({ length: count }, (_, index) => ({ index, key: index, start: index * estimateSize(), size: estimateSize() })),
    scrollToIndex: () => {},
  }),
}))

import { StackTimeline } from './StackTimeline'
import { ShowLedger } from '@/lib/showEdits/ledger'
import { saveQueue } from '@/lib/saveQueue'
import { resetNotSaved } from '@/components/saves/notSaved'
import { timelineColumnOrderStore, timelineExtraColumnsStore, timelineFiltersStore } from '@/lib/stackTimeline/columnOrder'
import { cuePaneOpenStore } from './CueEditorPane'

const STACK: CueStack = {
  id: 10,
  name: 'Act 1',
  loop: false,
  sortOrder: 0,
  type: 'STACK',
  label: null,
  cues: [cueRow(1, { name: 'One' }), cueRow(2, { name: 'Two' }), markerRow(150, 'Scene 2'), cueRow(3, { name: 'Three' }), cueRow(4, { name: 'Four' })],
  activeCueId: null,
  nextCueId: null,
  activeEntryId: null,
  nextEntryId: null,
  standbyEntryId: null,
  canEdit: true,
  canDelete: true,
}

function lavender(id: number, over: Partial<TimelineLayer> = {}): TimelineLayer {
  return {
    id,
    source: { kind: 'PALETTE', id: 7, uuid: 'p7', name: 'Lavender', families: ['COLOUR'] },
    targets: [{ type: 'fixture', key: 'hex-1' }],
    heads: ['hex-1'],
    sortOrder: 0,
    enabled: true,
    amount: 1,
    blendMode: 'OVERRIDE',
    attributeMask: null,
    stomp: false,
    timed: false,
    speedMasterUuid: null,
    rateSpeedMasterUuid: null,
    ...over,
  }
}

function entry(entryId: number, over: Partial<TimelineEntry> = {}): TimelineEntry {
  return { entryId, kind: 'CUE', cueId: entryId - 100, layers: [], fx: [], scenery: [], trackedScenery: [], ...over }
}

const PALETTE = 'palette:7:fixture:hex-1'
const SCENERY = 'scenery:tabs'

function cell(entryId: number, col: string): HTMLElement {
  return document.querySelector(`[data-row-id="entry:${entryId}"] [data-cell="${col}"]`)!.firstElementChild as HTMLElement
}

/**
 * One press sent and its answer settled: the press's toast is called once it has.
 */
async function pressAnswered() {
  await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
  await waitFor(() => expect(toast).toHaveBeenCalledTimes(1))
}

beforeEach(() => {
  requests.length = 0
  checks.length = 0
  CHECK = undefined
  RIG = undefined
  RIG_READ_AT = 1
  RIG_COLUMNS = undefined
  localStorage.clear()
  check.mockClear()
  edit.mockClear()
  toast.mockClear()
  notSaved.mockClear()
  resetNotSaved()
  openUpdateStage.mockClear()
  undoRequests.mockClear()
  timelineFiltersStore.reset()
  timelineColumnOrderStore(10).reset()
  sessionStorage.clear()
  EDITED = false
  ELSEWHERE = null
  replaceDeskSelectionTargets.mockClear()
  publishIncludeSelection.mockClear()
  includeCue.mockClear()
  DESK_STACKS = null
  navigate.mockClear()
  cuePaneOpenStore.reset()
  ANSWER = { changed: [2], released: [], before: [{ cueId: 2, layers: [], adHocFx: [], scenery: [] }], edited: [], requestId: 'h-1' }
  TIMELINE = {
    stackId: 10,
    entries: [
      entry(101, { layers: [lavender(11, { amount: 0.6 })], scenery: [{ elementUuid: 'tabs', state: { open: 0 }, transitionMs: 4000 }] }),
      entry(102),
      { entryId: 150, kind: 'MARKER', label: 'Scene 2', layers: [], fx: [], scenery: [], trackedScenery: [] },
      entry(103, { layers: [lavender(13)] }),
      entry(104),
    ],
  }
})

afterEach(() => {
  sessionStorage.clear()
  vi.restoreAllMocks()
})

function mount(props: Partial<React.ComponentProps<typeof StackTimeline>> = {}) {
  return render(<StackTimeline stack={STACK} projectId={1} activeEntryId={null} {...props} />)
}

describe('what is drawn again', () => {
  const drawnBy = (gesture: () => void) => {
    rowDraws.cueIds = []
    gesture()
    return [...new Set(rowDraws.cueIds)].sort()
  }

  it('a selection redraws the rows it reaches and leaves', () => {
    mount()
    expect(drawnBy(() => fireEvent.click(cell(102, PALETTE)))).toEqual([2])
    expect(drawnBy(() => fireEvent.click(cell(104, PALETTE), { detail: 1 }))).toEqual([2, 4])
  })

  it('a toggle redraws its row and the rows its run joins', () => {
    mount()
    fireEvent.click(cell(104, PALETTE))
    expect(drawnBy(() => fireEvent.click(cell(104, PALETTE)))).toEqual([3, 4])
    expect(cell(104, PALETTE).querySelector('[data-timeline-cell]')?.getAttribute('data-timeline-cell')).toBe('filled')
  })

  it('a toggle draws the cells it changes, not their rows, nor the filters or the cue’s verbs', () => {
    mount()
    fireEvent.click(cell(104, PALETTE))
    Object.assign(partDraws, { filters: 0, actions: 0, cells: 0 })
    fireEvent.click(cell(104, PALETTE))
    expect(partDraws).toEqual({ filters: 0, actions: 0, cells: 2 })
  })

  it('a read that says the same redraws nothing', () => {
    const { rerender } = mount()
    TIMELINE = structuredClone(TIMELINE)
    expect(drawnBy(() => rerender(<StackTimeline stack={STACK} projectId={1} activeEntryId={null} />))).toEqual([])
  })

  it('a GO redraws the rows it moves between', () => {
    const { rerender } = mount({ activeEntryId: 101 })
    expect(drawnBy(() => rerender(<StackTimeline stack={STACK} projectId={1} activeEntryId={102} />))).toEqual([1, 2])
  })
})

describe('one cell', () => {
  it('a click selects, and a second click toggles: one request', async () => {
    mount()
    fireEvent.click(cell(102, PALETTE))
    expect(edit).not.toHaveBeenCalled()
    fireEvent.click(cell(102, PALETTE))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      { op: 'layerOn', cueId: 2, source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' }, settingsFrom: 11 },
    ])
  })

  // programmer-fixes plan D4a: a ⌘-click is a selection, never the sole cell's toggle.
  it('a ⌘-click adds a cell, once, writing nothing', async () => {
    mount()
    fireEvent.click(cell(102, PALETTE), { detail: 1 })
    fireEvent.click(cell(104, PALETTE), { metaKey: true, detail: 1 })
    expect(edit).not.toHaveBeenCalled()
    // Toggled once, not again through the sheet's own cell door: both cells are On's.
    fireEvent.click(document.querySelector('[data-timeline-verb="On"]')!)
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops.map((op) => ('cueId' in op ? `${op.op}:${op.cueId}` : op.op))).toEqual(['layerOn:2', 'layerOn:4'])
  })

  it('a ⌘-click on the one selected cell deselects it and sends no edit', () => {
    mount()
    fireEvent.click(cell(102, PALETTE), { detail: 1 })
    fireEvent.click(cell(102, PALETTE), { metaKey: true, detail: 1 })
    expect(edit).not.toHaveBeenCalled()
    expect(document.querySelector('[data-timeline-verb="On"]')).toBeNull()
    // Nothing is selected, so the next plain click selects rather than toggling.
    fireEvent.click(cell(102, PALETTE), { detail: 1 })
    expect(edit).not.toHaveBeenCalled()
  })

  it('⏎ toggles the selected cell, ⌫ turns it off: one request each', async () => {
    mount()
    fireEvent.click(cell(103, PALETTE))
    fireEvent.keyDown(window, { key: 'Enter' })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops.map((op) => op.op)).toEqual(['layerOff'])
    fireEvent.keyDown(window, { key: 'Backspace' })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(2))
    expect(requests[1].ops.map((op) => op.op)).toEqual(['layerOff'])
  })

  it('names what a press released, and its toast’s Undo is the History’s undo of that request', async () => {
    ANSWER = {
      changed: [3],
      released: [{ cueId: 3, source: { kind: 'PALETTE', id: 7, uuid: 'p7', name: 'Lavender' }, targets: [{ type: 'fixture', key: 'hex-1' }] }],
      before: [{ cueId: 3, layers: [{ paletteId: 7 }], adHocFx: [], scenery: [] }],
      edited: [],
      requestId: 'h-7',
    }
    TIMELINE!.entries.push(entry(105, { layers: [lavender(15, { source: { kind: 'PALETTE', id: 8, uuid: 'p8', name: 'Amber', families: ['COLOUR'] } })] }))
    mount({ stack: { ...STACK, cues: [...STACK.cues, cueRow(5, { name: 'Five' })] } })
    const amber = 'palette:8:fixture:hex-1'
    fireEvent.click(cell(103, amber))
    fireEvent.click(cell(103, amber))
    await waitFor(() => expect(toast).toHaveBeenCalled())
    const [message, options] = toast.mock.calls[0] as [string, { action: { onClick: () => void } }]
    expect(message).toBe('Amber on Hex 1 in Q3. Lavender released there.')
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    await act(async () => {})
    act(() => options.action.onClick())
    expect(undoRequests).toHaveBeenCalledWith(1, ['h-7'])
    expect(edit).toHaveBeenCalledTimes(1)
  })

  it('leaves ⌘Z to the desk’s History: no request, the key unclaimed', async () => {
    mount()
    fireEvent.click(cell(102, PALETTE))
    fireEvent.click(cell(102, PALETTE))
    await pressAnswered()
    const event = new KeyboardEvent('keydown', { key: 'z', metaKey: true, bubbles: true, cancelable: true })
    window.dispatchEvent(event)
    await act(async () => {})
    expect(event.defaultPrevented).toBe(false)
    expect(edit).toHaveBeenCalledTimes(1)
  })

  it('a gesture that changed nothing, or answered no request id, carries no Undo', async () => {
    ANSWER = { changed: [], released: [], before: [], edited: [], requestId: 'h-2' }
    mount()
    fireEvent.click(cell(102, PALETTE))
    fireEvent.click(cell(102, PALETTE))
    await waitFor(() => expect(toast).toHaveBeenLastCalledWith('Nothing changed', { id: 'timeline-edit-10', action: undefined }))
    ANSWER = { changed: [2], released: [], before: [], edited: [], requestId: null }
    fireEvent.click(cell(104, PALETTE))
    fireEvent.click(cell(104, PALETTE))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(2))
    await waitFor(() => expect((toast.mock.lastCall as unknown as [string, { action?: unknown }])[1].action).toBeUndefined())
  })
})

describe('an edit of the show not saved yet', () => {
  const dashed = () =>
    [...document.querySelectorAll('[data-row-id]')].filter((row) => row.classList.contains('outline-dashed')).map((row) => row.getAttribute('data-row-id'))
  const drawnWith = (edit: ShowEdit) => {
    const ledger = new ShowLedger()
    const { ids } = ledger.add(edit)
    const { stacks, unsavedEntries } = ledger.view([{ ...STACK, cues: STACK.cues.map((e, sortOrder) => ({ ...e, sortOrder })) }, OTHER])
    return { made: `entry:${ids.entry}`, element: <StackTimeline stack={stacks[0]} projectId={1} activeEntryId={null} unsavedEntries={unsavedEntries} /> }
  }
  const OTHER: CueStack = { ...STACK, id: 11, name: 'Act 2', cues: [cueRow(9, { name: 'Nine' })] }
  const at = { stackId: 10, entryId: 102, cueId: 2 }

  it.each<[string, ShowEdit, string[]]>([
    ['a name or a fade', { op: 'cue', stackId: 10, cueId: 2, patch: { name: 'Second' } }, ['entry:102']],
    ['a number', { op: 'entry', ...at, patch: { cueNumber: '2.5', placement: 'HERE' } }, ['entry:102']],
    ['a follow', { op: 'entry', ...at, patch: { autoAdvance: true, autoAdvanceDelayMs: 0 } }, ['entry:102']],
    ['a row drag', { op: 'orderEntries', stackId: 10, entryIds: [102, 101, 150, 103, 104] }, ['entry:102', 'entry:101']],
    ['Renumber', { op: 'renumber', stackId: 10, entryIds: [103, 104], start: 20, step: 1 }, ['entry:103', 'entry:104']],
    ['a separator renamed', { op: 'renameMarker', stackId: 10, entryId: 150, label: 'Scene 3' }, ['entry:150']],
    ['a separator added', { op: 'addMarker', stackId: 10, label: 'Scene 3' }, ['made']],
    ['a duplicate', { op: 'duplicateCue', ...at }, ['made']],
    ['a cue added', { op: 'addCue', stackId: 10, cueId: 9 }, ['made']],
    ['a cue moved in', { op: 'moveEntry', stackId: 11, entryId: 109, cueId: 9, toStackId: 10 }, ['entry:109']],
  ])('dashes the rows of %s', (_name, edit, rows) => {
    const { made, element } = drawnWith(edit)
    render(element)
    expect(dashed()).toEqual(rows.map((row) => (row === 'made' ? made : row)))
  })

  it('redraws only its own row', () => {
    const at102 = <StackTimeline stack={STACK} projectId={1} activeEntryId={null} unsavedEntries={new Set([102])} />
    const { rerender } = mount()
    rowDraws.cueIds = []
    rerender(at102)
    expect([...new Set(rowDraws.cueIds)]).toEqual([2])
    expect(dashed()).toEqual(['entry:102'])
    rowDraws.cueIds = []
    rerender(<StackTimeline stack={STACK} projectId={1} activeEntryId={null} unsavedEntries={new Set([102])} />)
    expect(rowDraws.cueIds).toEqual([])
  })
})

describe('a desk that has not answered yet', () => {
  it('draws the gesture at once, marks the rig cell only the desk can work out, and dashes it once the desk is behind', async () => {
    RIG = rigRead()
    edit.mockReturnValueOnce({ unwrap: () => new Promise(() => {}) } as never)
    mount()
    const filled = () => cell(102, PALETTE).closest('[data-cell]')!.querySelector('[data-timeline-run]') ?? cell(102, PALETTE)
    const before = filled().outerHTML
    fireEvent.click(cell(102, PALETTE))
    fireEvent.click(cell(102, PALETTE))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(filled().outerHTML).not.toBe(before)
    expect(toast).toHaveBeenLastCalledWith('Lavender on Hex 1 in Q2.', expect.objectContaining({ action: expect.objectContaining({ label: 'Undo' }) }))
    expect(document.querySelectorAll('[data-timeline-waiting]').length).toBeGreaterThan(0)
    expect(document.querySelector('[data-timeline-unsaved]')).toBeNull()
    expect(document.querySelector('[data-save-state]')).toBeNull()

    await waitFor(() => expect(document.querySelector('[data-save-state="behind"]')).toHaveTextContent('Saving 1 change'), { timeout: 2000 })
    expect(document.querySelectorAll('[data-row-id="entry:102"] [data-timeline-unsaved]')).toHaveLength(1)
  })
})

describe('a range', () => {
  function selectColumn() {
    fireEvent.click(cell(101, PALETTE))
    fireEvent.keyDown(window, { key: 'ArrowDown', shiftKey: true })
    fireEvent.keyDown(window, { key: 'ArrowDown', shiftKey: true })
    fireEvent.keyDown(window, { key: 'ArrowDown', shiftKey: true })
  }

  it('On fills every empty cell in one request', async () => {
    mount()
    selectColumn()
    fireEvent.click(document.querySelector('[data-timeline-verb="On"]')!)
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops.map((op) => ('cueId' in op ? `${op.op}:${op.cueId}` : op.op))).toEqual(['layerOn:2', 'layerOn:4'])
  })

  it('Off empties every filled cell in one request, and ⌘D fills down in one', async () => {
    mount()
    selectColumn()
    fireEvent.click(document.querySelector('[data-timeline-verb="Off"]')!)
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops.map((op) => op.op)).toEqual(['layerOff', 'layerOff'])
    fireEvent.keyDown(window, { key: 'd', metaKey: true })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(2))
    expect(requests[1].ops.map((op) => ('cueId' in op ? `${op.op}:${op.cueId}` : op.op))).toEqual(['layerOn:2', 'layerOn:4'])
  })

  it('a shift-click extends the selection to a range, writing nothing', async () => {
    mount()
    fireEvent.click(cell(101, PALETTE))
    fireEvent.click(cell(104, PALETTE), { shiftKey: true, detail: 1 })
    expect(edit).not.toHaveBeenCalled()
    fireEvent.click(document.querySelector('[data-timeline-verb="On"]')!)
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops.map((op) => ('cueId' in op ? `${op.op}:${op.cueId}` : op.op))).toEqual(['layerOn:2', 'layerOn:4'])
  })

  it('disables a verb that would change nothing', () => {
    mount()
    fireEvent.click(cell(101, PALETTE))
    // Named by their words, which fold to glyphs on a narrow bar.
    expect(['On', 'Off', 'Fill ↓', 'Replace with…', 'Settings…'].every((name) => screen.queryByRole('button', { name }))).toBe(true)
    expect(document.querySelector<HTMLButtonElement>('[data-timeline-verb="On"]')!.disabled).toBe(true)
    expect(document.querySelector<HTMLButtonElement>('[data-timeline-verb="Off"]')!.disabled).toBe(false)
  })

  it('Replace with… sends one replace op over the selected cues', async () => {
    mount()
    selectColumn()
    fireEvent.click(document.querySelector('[data-timeline-verb="Replace"]')!)
    fireEvent.change(screen.getByLabelText('Replacement'), { target: { value: 'PALETTE:8' } })
    expect(document.querySelector('[data-replace-readout]')?.textContent).toContain('Q1 and Q3 swap Lavender for Amber')
    fireEvent.click(screen.getByRole('button', { name: /^Replace 2/ }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      {
        op: 'replace',
        cueIds: [1, 3],
        from: { source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' } },
        to: { source: { kind: 'PALETTE', id: 8 }, target: { type: 'fixture', key: 'hex-1' } },
        keepSettings: true,
      },
    ])
  })

  it('Replace with… opens afresh each time, on the column it is opened for', async () => {
    TIMELINE!.entries[4] = entry(104, {
      layers: [lavender(14, { source: { kind: 'PALETTE', id: 8, uuid: 'p8', name: 'Amber', families: ['COLOUR'] }, targets: [{ type: 'fixture', key: 'hex-2' }], heads: ['hex-2'] })],
    })
    const openReplace = () => fireEvent.click(document.querySelector('[data-timeline-verb="Replace"]')!)
    const keep = () => screen.getByRole('checkbox', { name: /Keep each layer/ }) as HTMLInputElement
    mount()
    // Q3 keeps its Lavender, so the column and the bar stay.
    fireEvent.click(cell(101, PALETTE))
    openReplace()
    fireEvent.change(screen.getByLabelText('Replacement'), { target: { value: 'PALETTE:8' } })
    fireEvent.change(screen.getByLabelText('Target'), { target: { value: 'fixture:hex-1' } })
    fireEvent.click(keep())
    fireEvent.click(screen.getByRole('button', { name: /^Replace 1/ }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))

    fireEvent.click(cell(104, 'palette:8:fixture:hex-2'))
    openReplace()
    expect((screen.getByLabelText('Replacement') as HTMLSelectElement).value).toBe('')
    expect((screen.getByLabelText('Target') as HTMLSelectElement).value).toBe('fixture:hex-2')
    expect(keep().checked).toBe(true)
    fireEvent.change(screen.getByLabelText('Replacement'), { target: { value: 'PALETTE:7' } })
    fireEvent.click(screen.getByRole('button', { name: /^Replace 1/ }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(2))
    expect(requests[1].ops).toEqual([
      {
        op: 'replace',
        cueIds: [4],
        from: { source: { kind: 'PALETTE', id: 8 }, target: { type: 'fixture', key: 'hex-2' } },
        to: { source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-2' } },
        keepSettings: true,
      },
    ])
  })

  it('Settings… writes every selected layer in one request, reading mixed where they disagree', async () => {
    mount()
    selectColumn()
    fireEvent.click(document.querySelector('[data-timeline-verb="Settings"]')!)
    const amount = screen.getByLabelText('Amount') as HTMLInputElement
    expect(amount.placeholder).toBe('mixed')
    fireEvent.change(amount, { target: { value: '40' } })
    fireEvent.keyDown(amount, { key: 'Enter' })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      { op: 'layerSettings', cueId: 1, layerId: 11, fields: { amount: 0.4 } },
      { op: 'layerSettings', cueId: 3, layerId: 13, fields: { amount: 0.4 } },
    ])
  })

  it('Settings… over differing masks says so, and the first mask chosen is written to every layer', async () => {
    TIMELINE!.entries[3] = entry(103, { layers: [lavender(13, { attributeMask: 'COLOUR' })] })
    mount()
    selectColumn()
    fireEvent.click(document.querySelector('[data-timeline-verb="Settings"]')!)
    expect(screen.getByText(/masks differ/)).toBeTruthy()
    fireEvent.click(screen.getByRole('switch', { name: 'All attributes' }))
    expect(edit).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('checkbox', { name: 'Beam' }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      { op: 'layerSettings', cueId: 1, layerId: 11, fields: { attributeMask: 'INTENSITY,POSITION,COLOUR' } },
      { op: 'layerSettings', cueId: 3, layerId: 13, fields: { attributeMask: 'INTENSITY,POSITION,COLOUR' } },
    ])
  })
})

it('dragging a run’s end down fills the cells it crosses in one request', async () => {
  mount()
  const handle = cell(103, PALETTE).querySelector('[data-timeline-handle="bottom"]')!
  const target = document.querySelector('[data-row-id="entry:104"]')!
  document.elementFromPoint = vi.fn(() => target)
  fireEvent.pointerDown(handle, { clientX: 400, clientY: 120 })
  act(() => {
    window.dispatchEvent(new MouseEvent('pointermove', { clientX: 400, clientY: 150 }))
  })
  expect(document.querySelector('[data-timeline-drag-scope]')?.textContent).toBe('Lavender · Hex 1 on in Q4')
  expect(document.querySelector('[data-row-id="entry:104"] [data-timeline-ghost="fill"]')).toBeTruthy()
  act(() => {
    window.dispatchEvent(new MouseEvent('pointerup', { clientX: 400, clientY: 150 }))
  })
  await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
  expect(requests[0].ops).toEqual([
    { op: 'layerOn', cueId: 4, source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' }, settingsFrom: 13 },
  ])
})

describe('FX cells', () => {
  const FX = 'fx:Pulse:dimmer:fixture:hex-1'
  function pulse(uuid: string, runUuid: string | null, settings: Record<string, unknown> = { cycle: 1, speedMasterUuid: 'm1' }): TimelineFx {
    return {
      id: Number(uuid.slice(1)),
      uuid,
      runUuid,
      fxType: 'Pulse',
      attribute: 'dimmer',
      targetType: 'fixture',
      targetKey: 'hex-1',
      family: 'INTENSITY',
      heads: ['hex-1'],
      settings,
    }
  }
  beforeEach(() => {
    TIMELINE!.entries[0].fx = [pulse('u1', 'run-a')]
    TIMELINE!.entries[1].fx = [pulse('u2', 'run-a', { cycle: 2, speedMasterUuid: 'm1' })]
    TIMELINE!.entries[3].fx = [pulse('u3', null)]
  })

  it('an empty cell’s second click copies the nearest filled row into it: one request', async () => {
    mount()
    fireEvent.click(cell(104, FX))
    fireEvent.click(cell(104, FX))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'fxOn', cueId: 4, fromFxUuid: 'u3' }])
  })

  it('⌫ deletes a filled cell’s row: one request', async () => {
    mount()
    fireEvent.click(cell(103, FX))
    fireEvent.keyDown(window, { key: 'Backspace' })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'fxOff', cueId: 3, fxUuid: 'u3' }])
  })

  it('⏎ over one filled cell opens its run, as its second click does, and writes nothing', () => {
    mount()
    fireEvent.click(cell(102, FX))
    fireEvent.keyDown(window, { key: 'Enter' })
    expect(document.querySelector('[data-timeline-run-list]')).toBeTruthy()
    expect(edit).not.toHaveBeenCalled()
  })

  it('a filled cell’s second click opens its run, cue by cue, and Break run is one request', async () => {
    mount()
    fireEvent.click(cell(102, FX))
    fireEvent.click(cell(102, FX))
    expect(edit).not.toHaveBeenCalled()
    const list = document.querySelector('[data-timeline-run-list]')!
    expect([...list.querySelectorAll('li')].map((li) => li.textContent)).toEqual(['Q11 beat/cyclestarts', 'Q2◆ 2 beats/cycleedited in place'])
    expect(edit).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: 'Join run above' })).toHaveProperty('disabled', true)
    fireEvent.click(screen.getByRole('button', { name: 'Break run at Q2' }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'breakRun', cueId: 2, fxUuid: 'u2', entryId: 102 }])
    expect(document.querySelector('[data-timeline-fx-run]')).toBeNull()
  })

  it('Join run above on a cell in no run is one request', async () => {
    mount()
    fireEvent.click(cell(103, FX))
    fireEvent.click(cell(103, FX))
    expect(screen.getByRole('button', { name: 'Break run at Q3' })).toHaveProperty('disabled', true)
    fireEvent.click(screen.getByRole('button', { name: 'Join run above' }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'joinRun', cueId: 3, fxUuid: 'u3', entryId: 103 }])
  })

  it('dragging a run’s end down copies its row into the cells it crosses: one request', async () => {
    mount()
    const handle = cell(103, FX).querySelector('[data-timeline-handle="bottom"]')!
    document.elementFromPoint = vi.fn(() => document.querySelector('[data-row-id="entry:104"]')!)
    fireEvent.pointerDown(handle, { clientX: 400, clientY: 120 })
    act(() => {
      window.dispatchEvent(new MouseEvent('pointermove', { clientX: 400, clientY: 150 }))
    })
    act(() => {
      window.dispatchEvent(new MouseEvent('pointerup', { clientX: 400, clientY: 150 }))
    })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'fxOn', cueId: 4, fromFxUuid: 'u3' }])
  })

  it('closes the run popover when its cell empties, so a later fill does not reopen it', () => {
    const { rerender } = mount()
    fireEvent.click(cell(103, FX))
    fireEvent.click(cell(103, FX))
    expect(document.querySelector('[data-timeline-fx-run]')).toBeTruthy()
    const filled = TIMELINE!.entries[3].fx
    TIMELINE = { ...TIMELINE!, entries: TIMELINE!.entries.map((e) => (e.entryId === 103 ? { ...e, fx: [] } : e)) }
    rerender(<StackTimeline stack={STACK} projectId={1} activeEntryId={null} />)
    expect(document.querySelector('[data-timeline-fx-run]')).toBeNull()
    TIMELINE = { ...TIMELINE!, entries: TIMELINE!.entries.map((e) => (e.entryId === 103 ? { ...e, fx: filled } : e)) }
    rerender(<StackTimeline stack={STACK} projectId={1} activeEntryId={null} />)
    expect(document.querySelector('[data-timeline-fx-run]')).toBeNull()
  })

  it('locked, a filled cell’s second click asks to unlock', () => {
    mount({ locked: true, onRequestUnlock: vi.fn() })
    fireEvent.click(cell(102, FX))
    fireEvent.click(cell(102, FX))
    expect(screen.getByRole('alertdialog')).toBeTruthy()
    expect(document.querySelector('[data-timeline-fx-run]')).toBeNull()
    expect(edit).not.toHaveBeenCalled()
  })
})

it('a scenery cell’s second click opens its popover, whose Clear change is one request', async () => {
  mount()
  fireEvent.click(cell(101, SCENERY))
  fireEvent.click(cell(101, SCENERY))
  expect(document.querySelector('[data-timeline-scenery]')).toBeTruthy()
  fireEvent.click(screen.getByRole('button', { name: 'Half' }))
  await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
  expect(requests[0].ops).toEqual([{ op: 'scenerySet', cueId: 1, elementUuid: 'tabs', state: { open: 0.5 }, transitionMs: 4000 }])
  fireEvent.click(screen.getByRole('button', { name: /Clear change/ }))
  await waitFor(() => expect(edit).toHaveBeenCalledTimes(2))
  expect(requests[1].ops).toEqual([{ op: 'sceneryClear', cueId: 1, elementUuid: 'tabs' }])
})

it('⏎ over one scenery cell opens its popover rather than clearing its change', () => {
  mount()
  fireEvent.click(cell(101, SCENERY))
  fireEvent.keyDown(window, { key: 'Enter' })
  expect(document.querySelector('[data-timeline-scenery]')).toBeTruthy()
  expect(edit).not.toHaveBeenCalled()
})

it('+ Column adds an empty column for this window', () => {
  mount()
  fireEvent.click(document.querySelector('[data-timeline-add-column]')!)
  fireEvent.click(screen.getByText('Warm'))
  expect(document.querySelector('[data-row-id="entry:101"] [data-cell="look:4:*"]')).toBeTruthy()
  expect(edit).not.toHaveBeenCalled()
})

it('+ Column will not add a generic palette on no target', () => {
  mount()
  fireEvent.click(document.querySelector('[data-timeline-add-column]')!)
  expect(screen.getByText('Amber').closest('button')!.disabled).toBe(true)
})

describe('locked', () => {
  it('a second click, ⏎ and every verb ask to unlock and send nothing', () => {
    const onRequestUnlock = vi.fn()
    mount({ locked: true, onRequestUnlock })
    fireEvent.click(cell(102, PALETTE))
    fireEvent.click(cell(102, PALETTE))
    expect(screen.getByRole('alertdialog')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Stay locked' }))
    fireEvent.keyDown(window, { key: 'Enter' })
    expect(screen.getByRole('alertdialog')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Stay locked' }))
    fireEvent.click(document.querySelector('[data-timeline-verb="On"]')!)
    expect(screen.getByRole('alertdialog')).toBeTruthy()
    expect(cell(103, PALETTE).querySelector('[data-timeline-handle]')).toBeNull()
    expect(edit).not.toHaveBeenCalled()
  })
})

it('offers Update stage… with the live row selected while it is edited since GO', () => {
  EDITED = true
  mount({ activeEntryId: 101 })
  fireEvent.click(cell(101, PALETTE))
  fireEvent.click(screen.getByRole('button', { name: 'Update stage…' }))
  expect(openUpdateStage).toHaveBeenCalledWith({ projectId: 1, cueId: 1, name: 'One' })
})

// ── Rig cells: copying a state (lighting7 timeline-rig plan §3.3, D13–D16) ──────────────────────────

function rigCell(columnId: string, signature: string, level: number): TimelineRigCell {
  return {
    columnId,
    own: true,
    uniform: true,
    dark: level === 0,
    signature,
    families: [
      { family: 'INTENSITY', signature, uniform: true, own: true, source: { kind: 'OWN' }, level, colours: [], attributes: ['dimmer'] },
    ],
    fx: [],
    heads: [],
  }
}

const RIG_REFS: TimelineRigColumns = {
  stackId: 10,
  columns: [
    { id: 'c1', targetType: 'fixture', targetKey: 'hex-1', name: 'Hex 1', showHeads: false, hidden: false },
    { id: 'c2', targetType: 'fixture', targetKey: 'hex-2', name: 'Hex 2', showHeads: false, hidden: false },
  ],
}

function rigRead(): TimelineRig {
  return {
    stackId: 10,
    rigLoaded: true,
    columns: RIG_REFS.columns.map((c) => ({ ...c, typeName: 'Hex', heads: [{ key: c.targetKey, name: c.name }] })),
    entries: [
      { entryId: 101, cueId: 1, cells: [rigCell('c1', 'A', 204)] },
      { entryId: 102, cueId: 2, cells: [rigCell('c1', 'B', 0)] },
      { entryId: 103, cueId: 3, cells: [] },
      { entryId: 104, cueId: 4, cells: [rigCell('c2', 'C', 10)] },
    ],
  }
}

const HEX_1 = 'rig:c1'
const HEX_2 = 'rig:c2'

function copyOp(fromCue: number, from: string, toCue: number, to: string, families?: string[]): TimelineEditOp {
  return {
    op: 'stateCopy',
    from: { cueId: fromCue, target: { type: 'fixture', key: from } },
    to: { cueId: toCue, target: { type: 'fixture', key: to } },
    ...(families ? { families } : {}),
  }
}

describe('rig cells', () => {
  beforeEach(() => {
    RIG = rigRead()
    RIG_COLUMNS = RIG_REFS
    ANSWER = {
      changed: [4],
      released: [],
      before: [{ cueId: 4, layers: [], adHocFx: [], scenery: [] }],
      edited: [],
      states: [{ op: 0, written: 2, removed: 1, kept: [], notCopied: [{ fxType: 'Wave', attribute: 'dimmer', over: 'wash' }] }],
    }
  })

  it('⌘C copies the selected cell, and ⌘V pastes it into another: one request, named in the toast', async () => {
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.keyDown(window, { key: 'c', metaKey: true })
    expect(JSON.parse(localStorage.getItem('timeline.clipboard')!)).toMatchObject({
      projectId: 1,
      stackId: 10,
      cells: [{ cueId: 1, column: { kind: 'rig', target: { type: 'fixture', key: 'hex-1' } } }],
    })
    expect(cell(101, HEX_1).querySelector('[data-timeline-copied]')).toBeTruthy()
    expect(edit).not.toHaveBeenCalled()

    fireEvent.click(cell(104, HEX_2))
    fireEvent.keyDown(window, { key: 'v', metaKey: true })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([copyOp(1, 'hex-1', 4, 'hex-2')])
    await waitFor(() => expect(toast).toHaveBeenCalledWith('Hex 2 in Q4: 2 rows written, 1 removed. Not copied: Wave over wash.', expect.anything()))
  })

  it('a refusal names the edit and its cue: a cell, a paste and own rows cleared, listed together', async () => {
    const refused = () => ({ unwrap: () => Promise.reject({ status: 404, data: { error: 'Cue stack not found' } }) }) as never
    edit.mockImplementationOnce(refused).mockImplementationOnce(refused).mockImplementationOnce(refused)
    mount()
    fireEvent.click(cell(102, PALETTE))
    fireEvent.click(cell(102, PALETTE))
    await waitFor(() => expect(notSaved).toHaveBeenLastCalledWith('Not saved: Lavender on Hex 1 in Q2. Cue stack not found.', expect.anything()))

    fireEvent.click(cell(101, HEX_1))
    fireEvent.keyDown(window, { key: 'c', metaKey: true })
    fireEvent.click(cell(104, HEX_2))
    fireEvent.keyDown(window, { key: 'v', metaKey: true })
    await waitFor(() => expect(notSaved).toHaveBeenCalledTimes(2))
    fireEvent.click(cell(101, HEX_1))
    fireEvent.keyDown(window, { key: 'Backspace' })
    await waitFor(() => expect(notSaved).toHaveBeenCalledTimes(3))
    expect(notSaved).toHaveBeenLastCalledWith(
      '3 changes not saved',
      expect.objectContaining({
        description: ['Lavender on Hex 1 in Q2.', 'Hex 2 in Q4.', 'Clear own rows in Q1.'].map((what) => `${what} Cue stack not found.`).join('\n'),
      }),
    )
  })

  it('a copy made in another window pastes here, and Paste waits on the desk’s dry run', async () => {
    mount()
    const clip = { projectId: 1, stackId: 99, family: 'COLOUR', cells: [{ cueId: 42, row: 0, col: 0, column: { kind: 'rig', target: { type: 'fixture', key: 'hex-1' } } }] }
    act(() => {
      localStorage.setItem('timeline.clipboard', JSON.stringify(clip))
      window.dispatchEvent(new StorageEvent('storage', { key: 'timeline.clipboard' }))
    })
    CHECK = { changed: [], released: [], before: [], edited: [], states: [{ op: 0, written: 0, removed: 0, kept: [], notCopied: [] }] }
    fireEvent.click(cell(103, HEX_1))
    await waitFor(() => expect(checks).toHaveLength(1))
    expect(checks[0].ops).toEqual([copyOp(42, 'hex-1', 3, 'hex-1', ['COLOUR'])])
    const paste = () => document.querySelector<HTMLButtonElement>('[data-timeline-verb="Paste"]')!
    await waitFor(() => expect(paste().title).toBe('Paste would change nothing'))
    expect(paste().disabled).toBe(true)
  })

  it('Paste asks the desk again when the stack is read again, though its ops are the same', async () => {
    const view = mount()
    localStorage.setItem('timeline.clipboard', JSON.stringify({ projectId: 1, stackId: 10, family: null, cells: [{ cueId: 1, row: 0, col: 0, column: { kind: 'rig', target: { type: 'fixture', key: 'hex-1' } } }] }))
    CHECK = { changed: [], released: [], before: [], edited: [], states: [{ op: 0, written: 0, removed: 0, kept: [], notCopied: [] }] }
    fireEvent.click(cell(103, HEX_1))
    const paste = () => document.querySelector<HTMLButtonElement>('[data-timeline-verb="Paste"]')!
    await waitFor(() => expect(paste().title).toBe('Paste would change nothing'))

    CHECK = { ...ANSWER, changed: [3] }
    RIG_READ_AT = 2
    view.rerender(<StackTimeline stack={STACK} projectId={1} activeEntryId={null} />)
    await waitFor(() => expect(checks).toHaveLength(2))
    expect(checks[1].ops).toEqual(checks[0].ops)
    await waitFor(() => expect(paste().disabled).toBe(false))
  })

  it('⌘C over selected text copies the text, not the cells', () => {
    mount()
    fireEvent.click(cell(101, HEX_1))
    const text = document.createElement('p')
    text.textContent = 'Some words'
    document.body.appendChild(text)
    window.getSelection()!.selectAllChildren(text)
    fireEvent.keyDown(window, { key: 'c', metaKey: true })
    expect(localStorage.getItem('timeline.clipboard')).toBeNull()
    window.getSelection()!.removeAllRanges()
    text.remove()
  })

  it('a paste the desk would refuse names why and is disabled', async () => {
    mount()
    localStorage.setItem('timeline.clipboard', JSON.stringify({ projectId: 1, stackId: 10, family: null, cells: [{ cueId: 1, row: 0, col: 0, column: { kind: 'rig', target: { type: 'group', key: 'wash' } } }] }))
    CHECK = { refused: ['wash and Hex 1: a fixture’s state pastes onto a fixture, a group’s onto a group'] }
    fireEvent.click(cell(103, HEX_1))
    const paste = () => document.querySelector<HTMLButtonElement>('[data-timeline-verb="Paste"]')!
    await waitFor(() => expect(paste().title).toContain('a group’s onto a group'))
    expect(paste().disabled).toBe(true)
  })

  it('dragging a cell’s bottom edge down pastes into each cue crossed, the dry run’s ghosts first: one request', async () => {
    CHECK = {
      changed: [2],
      released: [],
      before: [],
      edited: [],
      states: [
        { op: 0, written: 1, removed: 0, kept: [], notCopied: [] },
        { op: 1, written: 0, removed: 0, kept: [], notCopied: [] },
      ],
    }
    mount()
    const handle = cell(101, HEX_1).querySelector('[data-timeline-handle="bottom"]')!
    document.elementFromPoint = vi.fn(() => document.querySelector('[data-row-id="entry:103"]')!)
    fireEvent.pointerDown(handle, { clientX: 400, clientY: 120 })
    act(() => {
      window.dispatchEvent(new MouseEvent('pointermove', { clientX: 400, clientY: 170 }))
    })
    await waitFor(() => expect(document.querySelector('[data-row-id="entry:102"] [data-timeline-ghost="fill"]')).toBeTruthy())
    expect(document.querySelector('[data-row-id="entry:103"] [data-timeline-ghost="fill"]')).toBeNull()
    expect(cell(102, HEX_2).querySelector('[data-timeline-ghost]')).toBeNull()
    expect(document.querySelector('[data-timeline-drag-scope]')?.textContent).toBe('Hex 1 pasted into Q2 to Q3')
    act(() => {
      window.dispatchEvent(new MouseEvent('pointerup', { clientX: 400, clientY: 170 }))
    })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([copyOp(1, 'hex-1', 2, 'hex-1'), copyOp(1, 'hex-1', 3, 'hex-1')])
  })

  it('dragging a cell’s top edge up pastes into the cues above it', async () => {
    mount()
    const handle = cell(102, HEX_1).querySelector('[data-timeline-handle="top"]')!
    document.elementFromPoint = vi.fn(() => document.querySelector('[data-row-id="entry:101"]')!)
    fireEvent.pointerDown(handle, { clientX: 400, clientY: 120 })
    act(() => {
      window.dispatchEvent(new MouseEvent('pointermove', { clientX: 400, clientY: 90 }))
    })
    act(() => {
      window.dispatchEvent(new MouseEvent('pointerup', { clientX: 400, clientY: 90 }))
    })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([copyOp(2, 'hex-1', 1, 'hex-1')])
  })

  it('Fill ↓ over rig cells pastes the top one down, with the family segment as its mask: one request', async () => {
    timelineFiltersStore.set({ ...timelineFiltersStore.getSnapshot(), family: 'INTENSITY' })
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(104, HEX_1), { shiftKey: true, detail: 1 })
    fireEvent.keyDown(window, { key: 'd', metaKey: true })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      copyOp(1, 'hex-1', 2, 'hex-1', ['INTENSITY']),
      copyOp(1, 'hex-1', 3, 'hex-1', ['INTENSITY']),
      copyOp(1, 'hex-1', 4, 'hex-1', ['INTENSITY']),
    ])
  })

  it('locked, a copy still copies, a paste asks to unlock, and no cell has a handle', () => {
    const onRequestUnlock = vi.fn()
    mount({ locked: true, onRequestUnlock })
    fireEvent.click(cell(101, HEX_1))
    fireEvent.keyDown(window, { key: 'c', metaKey: true })
    expect(localStorage.getItem('timeline.clipboard')).not.toBeNull()
    fireEvent.click(cell(104, HEX_2))
    fireEvent.keyDown(window, { key: 'v', metaKey: true })
    expect(screen.getByRole('alertdialog')).toBeTruthy()
    expect(cell(101, HEX_1).querySelector('[data-timeline-handle]')).toBeNull()
    expect(edit).not.toHaveBeenCalled()
    expect(check).not.toHaveBeenCalled()
  })
})

// ── Editing a state, and copy for every cell (lighting7 timeline-rig plan §3.4, §3.5, D15, D16) ─────

describe('a rig cell’s popover', () => {
  beforeEach(() => {
    RIG = rigRead()
    RIG.entries[0].cells[0].families.push({
      family: 'COLOUR', signature: 'W', uniform: true, own: false, source: { kind: 'LOOK', name: 'Warm' }, colours: ['#ff8800'], label: null, attributes: ['rgbColour'],
    })
    RIG_COLUMNS = RIG_REFS
  })

  const popover = () => document.querySelector<HTMLElement>('[data-timeline-rig-popover]')

  it('opens on a second click, naming where each family comes from, its rows the cue’s narrowed to the target', () => {
    mount()
    fireEvent.click(cell(101, HEX_1))
    expect(popover()).toBeNull()
    fireEvent.click(cell(101, HEX_1))
    expect(popover()).toBeTruthy()
    const sources = [...popover()!.querySelectorAll('[data-timeline-rig-source]')].map((row) => row.textContent)
    expect(sources).toEqual(['Intensity80%own', 'Colour#ff8800from Look Warm'])
    expect(popover()!.querySelector('[data-values-focus]')?.getAttribute('data-values-focus')).toBe('hex-1')
  })

  it('its values, a band’s press and an FX pick are each one timeline/edit request, named in the Timeline’s toast', async () => {
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(101, HEX_1))
    for (const [n, gesture] of (['values', 'press', 'fx'] as const).entries()) {
      fireEvent.click(screen.getByRole('button', { name: `Send ${gesture}` }))
      await waitFor(() => expect(edit).toHaveBeenCalledTimes(n + 1))
      expect(requests[n].ops).toEqual(HOST_WRITES[gesture])
    }
    expect(toast).toHaveBeenCalledWith(expect.stringContaining('Hex 1 pressed'), expect.objectContaining({ action: expect.objectContaining({ label: 'Undo' }) }))
    expect(toast).toHaveBeenCalledWith(expect.stringContaining('Wave on'), expect.objectContaining({ action: expect.objectContaining({ label: 'Undo' }) }))
  })

  it('⏎ over one rig cell opens it, and ⌫ hands the target back: one stateClear', async () => {
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.keyDown(window, { key: 'Enter' })
    expect(popover()).toBeTruthy()
    fireEvent.keyDown(document.body, { key: 'Escape' })
    expect(popover()).toBeNull()
    fireEvent.keyDown(window, { key: 'Backspace' })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'stateClear', cueId: 1, target: { type: 'fixture', key: 'hex-1' } }])
  })

  it('the bar’s ⏎ hint says edit over one rig cell only while ⏎ opens it', () => {
    const hints = () => [...document.querySelectorAll('kbd')].find((k) => k.textContent === '⏎')?.parentElement?.textContent ?? ''
    const { unmount } = mount()
    fireEvent.click(cell(101, HEX_1))
    expect(hints()).toContain('⏎ edit')
    unmount()
    RIG = { ...rigRead(), rigLoaded: false }
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.keyDown(window, { key: 'Enter' })
    expect(popover()).toBeNull()
    expect(hints()).toBe('')
  })

  it('the bar shows no ⏎ hint over rig cells ⏎ cannot open, and keeps ⌫', () => {
    const entryHint = () => [...document.querySelectorAll('kbd')].some((k) => k.textContent === '⏎')
    const clearHint = () => [...document.querySelectorAll('kbd')].some((k) => k.textContent === '⌫')
    const { unmount } = mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(104, HEX_2), { metaKey: true, detail: 1 })
    expect(entryHint()).toBe(false)
    expect(clearHint()).toBe(true)
    unmount()
    RIG = { ...rigRead(), columns: rigRead().columns.map((c) => (c.id === 'c1' ? { ...c, hidden: true } : c)) }
    mount()
    fireEvent.click(cell(101, HEX_1))
    expect(entryHint()).toBe(false)
    expect(clearHint()).toBe(true)
  })

  it('Clear own rows hands the target back, one stateClear', async () => {
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(popover()!.querySelector('[data-timeline-rig-clear]')!)
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'stateClear', cueId: 1, target: { type: 'fixture', key: 'hex-1' } }])
    expect(popover()).toBeNull()
  })

  it('Edit in programmer stays put where another window shows the programmer, selecting the target there', async () => {
    ELSEWHERE = { id: 'w2', name: 'Left screen', view: '/projects/1/programmer' }
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(popover()!.querySelector('[data-timeline-rig-programmer]')!)
    await waitFor(() => expect(replaceDeskSelectionTargets).toHaveBeenCalledWith([{ type: 'fixture', key: 'hex-1' }]))
    expect(includeCue).toHaveBeenCalledWith(1, 101)
    expect(navigate).not.toHaveBeenCalled()
    expect(toast).toHaveBeenCalledWith('Q1 One loaded into the programmer on Left screen, Hex 1 selected', expect.objectContaining({ id: 'programmer-elsewhere' }))
  })

  it('Edit in programmer navigates where no other window shows it, with the target the heads it selects', async () => {
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(popover()!.querySelector('[data-timeline-rig-programmer]')!)
    await waitFor(() => expect(navigate).toHaveBeenCalledWith('/projects/1/programmer'))
    expect(publishIncludeSelection).toHaveBeenCalledWith(['hex-1'], [])
    expect(replaceDeskSelectionTargets).not.toHaveBeenCalled()
  })

  it('locked, it opens read-only and Clear own rows asks to unlock', () => {
    mount({ locked: true, onRequestUnlock: vi.fn() })
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(101, HEX_1))
    expect(popover()!.querySelector('[data-row-store]')?.hasAttribute('data-read-only')).toBe(true)
    fireEvent.click(popover()!.querySelector('[data-timeline-rig-clear]')!)
    expect(screen.getByRole('alertdialog')).toBeTruthy()
    expect(edit).not.toHaveBeenCalled()
  })

  it('paused, its rows take no new edit and say why, and a value typed before still saves', async () => {
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(101, HEX_1))
    const grid = () => popover()!.querySelector('[data-values-grid]')!.getAttribute('data-values-grid')
    expect(grid()).toBe('')
    act(() => saveQueue.setOnline(false))
    expect(grid()).toBe('The desk is not answering.')
    expect(popover()!.querySelector('[data-row-store]')?.hasAttribute('data-read-only')).toBe(false)
    fireEvent.click(screen.getByRole('button', { name: 'Send values' }))
    expect(saveQueue.getSnapshot().count).toBe(1)
    act(() => saveQueue.reset())
    expect(grid()).toBe('')
  })

  it('one selected rig cell turns the pane to its cue’s Values, narrowed to the target', () => {
    mount()
    fireEvent.click(cell(102, HEX_1))
    const editor = document.querySelector('[data-cue-editor]')
    expect(editor?.getAttribute('data-tab')).toBe('values')
    expect(editor?.getAttribute('data-focus')).toBe('hex-1')
  })

  it('the bar’s Clear own rows clears each selected cell holding own rows, with the family segment', async () => {
    timelineFiltersStore.set({ ...timelineFiltersStore.getSnapshot(), family: 'INTENSITY' })
    mount()
    fireEvent.click(cell(101, HEX_1))
    fireEvent.click(cell(103, HEX_1), { shiftKey: true, detail: 1 })
    fireEvent.click(document.querySelector('[data-timeline-verb="Clear own rows"]')!)
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      { op: 'stateClear', cueId: 1, target: { type: 'fixture', key: 'hex-1' }, families: ['INTENSITY'] },
      { op: 'stateClear', cueId: 2, target: { type: 'fixture', key: 'hex-1' }, families: ['INTENSITY'] },
    ])
  })
})

describe('copy and paste for every cell', () => {
  const clipboard = () => JSON.parse(localStorage.getItem('timeline.clipboard') ?? 'null')

  it('a palette cell copies by reference and pastes into another cue with its layer’s settings', async () => {
    mount()
    fireEvent.click(cell(101, PALETTE))
    fireEvent.keyDown(window, { key: 'c', metaKey: true })
    expect(clipboard().cells).toEqual([
      { cueId: 1, row: 0, col: 0, columnId: PALETTE, column: { kind: 'palette', sourceId: 7, target: { type: 'fixture', key: 'hex-1' }, layerId: 11 } },
    ])
    expect(cell(101, PALETTE).querySelector('[data-timeline-copied]')).toBeTruthy()
    fireEvent.click(cell(104, PALETTE))
    fireEvent.keyDown(window, { key: 'v', metaKey: true })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      { op: 'layerOn', cueId: 4, source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' }, settingsFrom: 11 },
    ])
  })

  it('⌘X then ⌘V is a move: one request that pastes and then turns the source off, and the clipboard empties', async () => {
    mount()
    fireEvent.click(cell(101, SCENERY))
    fireEvent.keyDown(window, { key: 'x', metaKey: true })
    expect(clipboard().cut).toBe(true)
    expect(edit).not.toHaveBeenCalled()
    fireEvent.click(cell(104, SCENERY))
    fireEvent.keyDown(window, { key: 'v', metaKey: true })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      { op: 'scenerySet', cueId: 4, elementUuid: 'tabs', from: { cueId: 1, elementUuid: 'tabs' } },
      { op: 'sceneryClear', cueId: 1, elementUuid: 'tabs' },
    ])
    await waitFor(() => expect(localStorage.getItem('timeline.clipboard')).toBeNull())
  })

  it('Esc cancels a cut, and so does a new copy', () => {
    mount()
    fireEvent.click(cell(101, PALETTE))
    fireEvent.keyDown(window, { key: 'x', metaKey: true })
    expect(clipboard().cut).toBe(true)
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(clipboard()).toBeNull()

    fireEvent.click(cell(101, PALETTE))
    fireEvent.keyDown(window, { key: 'x', metaKey: true })
    fireEvent.keyDown(window, { key: 'c', metaKey: true })
    expect(clipboard().cut).toBeUndefined()
  })

  it('a block pastes each column the same number of cue rows down, past the marker', async () => {
    mount()
    fireEvent.click(cell(101, PALETTE))
    fireEvent.click(cell(101, SCENERY), { metaKey: true, detail: 1 })
    fireEvent.click(cell(103, PALETTE), { metaKey: true, detail: 1 })
    fireEvent.keyDown(window, { key: 'c', metaKey: true })
    fireEvent.click(cell(102, PALETTE))
    fireEvent.keyDown(window, { key: 'v', metaKey: true })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    // Q1's row lands on Q2, Q3's — two cue rows down, the marker no row — on Q4.
    expect(requests[0].ops).toEqual([
      { op: 'layerOn', cueId: 2, source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' }, settingsFrom: 11 },
      { op: 'scenerySet', cueId: 2, elementUuid: 'tabs', from: { cueId: 1, elementUuid: 'tabs' } },
      { op: 'layerOn', cueId: 4, source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' }, settingsFrom: 13 },
    ])
  })

  it('a refused paste names every cell the desk refused', async () => {
    mount()
    localStorage.setItem('timeline.clipboard', JSON.stringify({
      projectId: 1, stackId: 10, family: null,
      cells: [{ cueId: 1, row: 0, col: 0, columnId: SCENERY, column: { kind: 'scenery', elementUuid: 'tabs' } }],
    }))
    CHECK = { refused: ['Q2: House tabs has no change to copy', 'Q4: House tabs has no change to copy'] }
    fireEvent.click(cell(102, SCENERY))
    fireEvent.click(cell(104, SCENERY), { metaKey: true, detail: 1 })
    const paste = () => document.querySelector<HTMLButtonElement>('[data-timeline-verb="Paste"]')!
    await waitFor(() => expect(paste().title).toBe('Q2: House tabs has no change to copy\nQ4: House tabs has no change to copy'))
    expect(paste().disabled).toBe(true)
  })
})

// ── The review items (lighting7 timeline-rig plan D17–D22) ───────────────────────────────────────────

/** The bar's verbs and the context menu's, by key, in order. */
function barVerbs(): string[] {
  return [...document.querySelectorAll('[data-timeline-verb]')].map((b) => b.getAttribute('data-timeline-verb')!)
}
function menuVerbs(): string[] {
  return [...document.querySelectorAll('[data-timeline-menu-verb]')].map((b) => b.getAttribute('data-timeline-menu-verb')!)
}
function barEnabled(): boolean[] {
  return [...document.querySelectorAll<HTMLButtonElement>('[data-timeline-verb]')].map((b) => !b.disabled)
}
function menuEnabled(): boolean[] {
  return [...document.querySelectorAll('[data-timeline-menu-verb]')].map((b) => b.getAttribute('data-disabled') == null)
}

describe('the context menu', () => {
  const FX = 'fx:Pulse:dimmer:fixture:hex-1'
  beforeEach(() => {
    TIMELINE!.entries[3].fx = [
      { id: 3, uuid: 'u3', runUuid: null, fxType: 'Pulse', attribute: 'dimmer', targetType: 'fixture', targetKey: 'hex-1', family: 'INTENSITY', heads: ['hex-1'], settings: {} },
    ]
    RIG = rigRead()
    RIG_COLUMNS = RIG_REFS
  })

  it.each([
    ['a palette cell', 103, PALETTE],
    ['an empty palette cell', 102, PALETTE],
    ['a scenery cell', 101, SCENERY],
    ['an FX cell', 103, FX],
    ['a rig cell', 101, HEX_1],
  ])('on %s carries the bar’s verbs, each on or off as the bar has it', (_name, entryId, col) => {
    mount()
    fireEvent.contextMenu(cell(entryId, col))
    expect(screen.getByRole('menu')).toBeTruthy()
    expect(menuVerbs()).toEqual(barVerbs())
    expect(menuEnabled()).toEqual(barEnabled())
  })

  it('selects the cell it opens on, and a verb from it is the bar’s one request', async () => {
    mount()
    fireEvent.click(cell(101, PALETTE))
    fireEvent.contextMenu(cell(102, PALETTE))
    fireEvent.click(screen.getByRole('menuitem', { name: 'On' }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([
      { op: 'layerOn', cueId: 2, source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' }, settingsFrom: 11 },
    ])
  })

  it('puts nothing in the programmer from a stack the desk has not moved the cue to', () => {
    DESK_STACKS = [{ ...STACK, cues: STACK.cues.filter((c) => c.entryId !== 101) }]
    mount()
    fireEvent.contextMenu(cell(101, HEX_1))
    fireEvent.click(screen.getByRole('menuitem', { name: 'Edit in programmer' }))
    expect(toast).toHaveBeenCalledWith('Not saved yet', { id: 'not-saved-yet' })
    expect(includeCue).not.toHaveBeenCalled()
  })

  it('carries an FX cell’s Break and Join, and Edit in programmer for the cell’s cue', async () => {
    TIMELINE!.entries[1].fx = [{ ...TIMELINE!.entries[3].fx[0], id: 2, uuid: 'u2', runUuid: 'run-a' }]
    mount()
    fireEvent.contextMenu(cell(103, FX))
    expect(screen.getByRole('menuitem', { name: 'Break run at Q3' }).getAttribute('data-disabled')).not.toBeNull()
    fireEvent.click(screen.getByRole('menuitem', { name: 'Join run above' }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'joinRun', cueId: 3, fxUuid: 'u3', entryId: 103 }])
    fireEvent.contextMenu(cell(101, HEX_1))
    fireEvent.click(screen.getByRole('menuitem', { name: 'Edit in programmer' }))
    await waitFor(() => expect(includeCue).toHaveBeenCalledWith(1, 101))
    await waitFor(() => expect(navigate).toHaveBeenCalledWith('/projects/1/programmer'))
    expect(publishIncludeSelection).toHaveBeenCalledWith(['hex-1'], [])
  })

  it('locked, a verb from it asks to unlock and sends nothing', () => {
    mount({ locked: true, onRequestUnlock: vi.fn() })
    fireEvent.contextMenu(cell(102, PALETTE))
    fireEvent.click(screen.getByRole('menuitem', { name: 'On' }))
    expect(screen.getByRole('alertdialog')).toBeTruthy()
    expect(edit).not.toHaveBeenCalled()
  })

  it('opens on a touch’s long press at the finger, and the release toggles nothing', () => {
    vi.useFakeTimers()
    try {
      mount()
      const target = cell(102, PALETTE)
      // Selected first, so a click the hold did not swallow would toggle it.
      fireEvent.click(target)
      document.elementFromPoint = vi.fn(() => target)
      fireEvent.pointerDown(target, { pointerType: 'touch', button: 0, clientX: 300, clientY: 80 })
      act(() => vi.advanceTimersByTime(600))
      fireEvent.pointerUp(target, { pointerType: 'touch' })
      fireEvent.click(target)
      expect(screen.getByRole('menu')).toBeTruthy()
      expect(edit).not.toHaveBeenCalled()
    } finally {
      vi.useRealTimers()
    }
  })

  it('leaves a right-click off the cells to the browser', () => {
    mount()
    const event = new MouseEvent('contextmenu', { bubbles: true, cancelable: true })
    document.querySelector('[data-timeline-filters]')!.dispatchEvent(event)
    expect(event.defaultPrevented).toBe(false)
    expect(screen.queryByRole('menu')).toBeNull()
  })
})

it('dragging a run’s top up fills the earlier cues it crosses: one request', async () => {
  mount()
  const handle = cell(103, PALETTE).querySelector('[data-timeline-handle="top"]')!
  document.elementFromPoint = vi.fn(() => document.querySelector('[data-row-id="entry:102"]')!)
  fireEvent.pointerDown(handle, { clientX: 400, clientY: 120 })
  act(() => {
    window.dispatchEvent(new MouseEvent('pointermove', { clientX: 400, clientY: 90 }))
  })
  expect(document.querySelector('[data-row-id="entry:102"] [data-timeline-ghost="fill"]')).toBeTruthy()
  act(() => {
    window.dispatchEvent(new MouseEvent('pointerup', { clientX: 400, clientY: 90 }))
  })
  await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
  expect(requests[0].ops).toEqual([
    { op: 'layerOn', cueId: 2, source: { kind: 'PALETTE', id: 7 }, target: { type: 'fixture', key: 'hex-1' }, settingsFrom: 13 },
  ])
})

describe('the pickers', () => {
  const WAVE = 'fx-extra:Wave:fixture:hex-1'
  beforeEach(() => {
    timelineExtraColumnsStore(10).set([{ kind: 'fx', sourceId: 0, name: 'Wave', fxType: 'Wave', target: { type: 'fixture', key: 'hex-1' }, families: ['INTENSITY'] }])
  })

  it('On in an empty FX column opens the FX picker, whose pick is one fxOn with the effect', async () => {
    mount()
    fireEvent.click(cell(102, WAVE))
    fireEvent.click(document.querySelector('[data-timeline-verb="On"]')!)
    expect(edit).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Pick Wave' }))
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops).toEqual([{ op: 'fxOn', cueId: 2, effect: { fxType: 'Wave', targetType: 'fixture', targetKey: 'hex-1' } }])
    expect(document.querySelector('[data-timeline-fx-pick]')).toBeNull()
  })

  it('another FX picked in an added column lands in its own column, and the added one goes', async () => {
    timelineExtraColumnsStore(10).set([{ kind: 'fx', sourceId: 0, name: 'Chase', fxType: 'Chase', target: { type: 'fixture', key: 'hex-1' }, families: ['INTENSITY'] }])
    mount()
    fireEvent.click(cell(102, 'fx-extra:Chase:fixture:hex-1'))
    fireEvent.click(document.querySelector('[data-timeline-verb="On"]')!)
    fireEvent.click(screen.getByRole('button', { name: 'Pick Wave' }))
    await waitFor(() => expect(timelineExtraColumnsStore(10).getSnapshot()).toEqual([]))
    expect(requests[0].ops).toEqual([{ op: 'fxOn', cueId: 2, effect: { fxType: 'Wave', targetType: 'fixture', targetKey: 'hex-1' } }])
  })

  it('a second click on an empty FX column’s cell opens it too', () => {
    mount()
    fireEvent.click(cell(103, WAVE))
    fireEvent.click(cell(103, WAVE))
    expect(document.querySelector('[data-timeline-fx-pick]')).toBeTruthy()
    expect(edit).not.toHaveBeenCalled()
  })

  it('On in a scenery column with no change to copy opens the element’s states', () => {
    TIMELINE = {
      ...TIMELINE!,
      entries: TIMELINE!.entries.map((e) =>
        e.kind === 'CUE' ? { ...e, scenery: [], trackedScenery: [{ elementUuid: 'tabs', state: { open: 1 }, fromCueId: null }] } : e,
      ),
    }
    mount()
    fireEvent.click(cell(102, SCENERY))
    fireEvent.click(document.querySelector('[data-timeline-verb="On"]')!)
    expect(document.querySelector('[data-timeline-scenery]')).toBeTruthy()
    expect(edit).not.toHaveBeenCalled()
  })

  it('+ Column lists the FX on the desk selection’s target', () => {
    timelineExtraColumnsStore(10).set([])
    mount()
    fireEvent.click(document.querySelector('[data-timeline-add-column]')!)
    expect(screen.getByRole('button', { name: /Wave/ }).hasAttribute('disabled')).toBe(true)
  })
})

describe('the header', () => {
  function headerMenu(name: string) {
    fireEvent.pointerDown(screen.getByRole('button', { name: `${name}'s column` }), { button: 0, ctrlKey: false })
    return screen.getByRole('menu')
  }

  it('hides a column for this window and stack, and the hidden count shows it again', () => {
    mount()
    fireEvent.click(within(headerMenu('Lavender')).getByRole('menuitem', { name: 'Hide' }))
    expect(document.querySelector(`[data-column-header="${PALETTE}"]`)).toBeNull()
    expect(timelineFiltersStore.getSnapshot().hiddenColumns).toEqual({ 10: [PALETTE] })
    fireEvent.click(document.querySelector('[data-timeline-unhide]')!)
    expect(document.querySelector(`[data-column-header="${PALETTE}"]`)).not.toBeNull()
  })

  it('selects every cue cell of its column', () => {
    mount()
    fireEvent.click(within(headerMenu('Lavender')).getByRole('menuitem', { name: 'Select column' }))
    expect(screen.getByText('4 cells')).toBeTruthy()
  })

  it('opens its palette', () => {
    mount()
    fireEvent.click(within(headerMenu('Lavender')).getByRole('menuitem', { name: 'Open palette' }))
    expect(navigate).toHaveBeenCalledWith('/projects/1/palettes?edit=7')
  })

  it('drags onto another header of its kind to reorder this window’s columns, never across kinds', () => {
    TIMELINE!.entries[3].layers.push(lavender(16, { source: { kind: 'PALETTE', id: 8, uuid: 'p8', name: 'Amber', families: ['COLOUR'] } }))
    mount()
    const amber = 'palette:8:fixture:hex-1'
    const header = (id: string) => document.querySelector(`[data-timeline-header="${CSS.escape(id)}"]`)!
    const data = { setData: () => {}, effectAllowed: '' }
    fireEvent.dragStart(header(amber), { dataTransfer: data })
    fireEvent.dragOver(header(SCENERY), { dataTransfer: data })
    fireEvent.drop(header(SCENERY), { dataTransfer: data })
    expect(timelineColumnOrderStore(10).getSnapshot()).toBeNull()
    fireEvent.dragStart(header(amber), { dataTransfer: data })
    fireEvent.dragOver(header(PALETTE), { dataTransfer: data })
    fireEvent.drop(header(PALETTE), { dataTransfer: data })
    const order = timelineColumnOrderStore(10).getSnapshot()!
    expect(order.indexOf(amber)).toBeLessThan(order.indexOf(PALETTE))
  })

  it('moves a Look or palette column within its kind from its menu, in this window’s order', () => {
    TIMELINE!.entries[3].layers.push(lavender(16, { source: { kind: 'PALETTE', id: 8, uuid: 'p8', name: 'Amber', families: ['COLOUR'] } }))
    mount()
    const amber = 'palette:8:fixture:hex-1'
    fireEvent.click(within(headerMenu('Amber')).getByRole('menuitem', { name: 'Move left' }))
    const order = timelineColumnOrderStore(10).getSnapshot()!
    expect(order.indexOf(amber)).toBeLessThan(order.indexOf(PALETTE))
  })
})

describe('Changes only and the densities', () => {
  it('dims every cell equal to the cue above’s, in every kind', () => {
    TIMELINE!.entries[1].layers = [lavender(12, { amount: 0.6 })]
    RIG = rigRead()
    RIG_COLUMNS = RIG_REFS
    mount()
    const dim = (entryId: number, col: string) => cell(entryId, col).hasAttribute('data-timeline-unchanged')
    expect(dim(102, PALETTE)).toBe(false)
    fireEvent.click(screen.getByRole('button', { name: 'Changes only' }))
    expect(dim(101, PALETTE)).toBe(false)
    expect(dim(102, PALETTE)).toBe(true)
    expect(dim(103, PALETTE)).toBe(false)
    expect(dim(101, SCENERY)).toBe(false)
    expect(dim(102, SCENERY)).toBe(true)
    expect(dim(102, HEX_1)).toBe(false)
  })

  it('dims a Look cell holding the same Look with the same settings as the cue above’s', () => {
    const warm = (id: number, over: Partial<TimelineLayer> = {}) =>
      lavender(id, { source: { kind: 'LOOK', id: 4, uuid: 'l4', name: 'Warm', families: ['COLOUR'] }, targets: [], ...over })
    TIMELINE!.entries[0].layers = [warm(21)]
    TIMELINE!.entries[1].layers = [warm(22)]
    TIMELINE!.entries[3].layers = [warm(23, { amount: 0.5 })]
    mount()
    const LOOK = 'look:4:*'
    fireEvent.click(screen.getByRole('button', { name: 'Changes only' }))
    const dim = (entryId: number) => cell(entryId, LOOK).hasAttribute('data-timeline-unchanged')
    expect([101, 102, 103, 104].map(dim)).toEqual([false, true, false, false])
  })

  it('dims an FX cell in the same run with the same settings as the cue above’s', () => {
    const pulse = (uuid: string, runUuid: string | null, settings: Record<string, unknown> = { cycle: 1 }): TimelineFx => ({
      id: Number(uuid.slice(1)),
      uuid,
      runUuid,
      fxType: 'Pulse',
      attribute: 'dimmer',
      targetType: 'fixture',
      targetKey: 'hex-1',
      family: 'INTENSITY',
      heads: ['hex-1'],
      settings,
    })
    TIMELINE!.entries[0].fx = [pulse('u1', 'run-a')]
    TIMELINE!.entries[1].fx = [pulse('u2', 'run-a')]
    TIMELINE!.entries[3].fx = [pulse('u3', 'run-a', { cycle: 2 })]
    TIMELINE!.entries[4].fx = [pulse('u4', null)]
    mount()
    const FX = 'fx:Pulse:dimmer:fixture:hex-1'
    fireEvent.click(screen.getByRole('button', { name: 'Changes only' }))
    const dim = (entryId: number) => cell(entryId, FX).hasAttribute('data-timeline-unchanged')
    expect([101, 102, 103, 104].map(dim)).toEqual([false, true, false, false])
  })

  it('Wide widens every column, per window', () => {
    mount()
    fireEvent.click(screen.getByRole('button', { name: 'Wide' }))
    expect(timelineFiltersStore.getSnapshot().density).toBe('wide')
    expect(document.querySelector('[style*="min-width"]')?.getAttribute('style')).toContain(`${64 + 76 + 180 + 88 + 96 + 132 * 2}px`)
  })
})

describe('the cue fields', () => {
  beforeEach(() => {
    sendEdit.mockClear()
  })

  const field = (entryId: number, col: string) =>
    document.querySelector<HTMLElement>(`[data-row-id="entry:${entryId}"] [data-cell="${col}"] button`)!

  it('draws Cue #, Name, Fade and Follow as cells after the row head', () => {
    mount()
    expect(field(101, 'cueNumber').textContent).toContain('Q1')
    expect(field(101, 'name').textContent).toContain('One')
    expect(field(101, 'fade').textContent).toBe('1.0s')
    expect(field(101, 'follow').textContent).toBe('—')
  })

  it('⏎ over a Fade cell opens its field, and its Enter writes the cue', async () => {
    mount()
    fireEvent.click(field(102, 'fade'))
    fireEvent.keyDown(window, { key: 'Enter' })
    const input = await screen.findByLabelText('Fade')
    fireEvent.change(input, { target: { value: '2.5s' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(sendEdit).toHaveBeenCalledWith({ op: 'cue', stackId: 10, cueId: 2, patch: { fadeDurationMs: 2500 } })
    expect(edit).not.toHaveBeenCalled()
  })

  it('a character typed over a Name cell opens its field seeded with it', async () => {
    mount()
    fireEvent.click(field(101, 'name'))
    await act(async () => {
      fireEvent.keyDown(window, { key: 'n' })
    })
    const input = (await screen.findByLabelText('Name')) as HTMLInputElement
    expect(input.value).toBe('n')
    fireEvent.change(input, { target: { value: 'Opening' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(sendEdit).toHaveBeenCalledWith({ op: 'cue', stackId: 10, cueId: 1, patch: { name: 'Opening' } })
  })

  it('one Cue # cell writes the number on the entry, asking where it goes', () => {
    mount()
    fireEvent.click(field(101, 'cueNumber'))
    fireEvent.keyDown(window, { key: 'Enter' })
    const input = screen.getByLabelText('Cue #') as HTMLInputElement
    fireEvent.change(input, { target: { value: '12.5' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(sendEdit).toHaveBeenCalledWith({ op: 'entry', stackId: 10, entryId: 101, cueId: 1, patch: { cueNumber: '12.5', placement: 'ASK' } })
  })

  it('several Cue # cells renumber those cues in stack order: one request', async () => {
    mount()
    fireEvent.click(field(101, 'cueNumber'))
    fireEvent.click(field(104, 'cueNumber'), { shiftKey: true, detail: 1 })
    expect(screen.getByText('4 cells')).toBeInTheDocument()
    await act(async () => {
      fireEvent.keyDown(window, { key: '2' })
    })
    fireEvent.change(screen.getByLabelText('First'), { target: { value: '20' } })
    await act(async () => {
      fireEvent.click(screen.getByRole('button', { name: 'Renumber' }))
    })
    expect(sendEdit).toHaveBeenCalledWith({ op: 'renumber', stackId: 10, entryIds: [101, 102, 103, 104], start: 20, step: 1 })
  })

  it('offers no Renumber while saves are paused, and says why', () => {
    mount()
    fireEvent.click(field(101, 'cueNumber'))
    fireEvent.click(field(104, 'cueNumber'), { shiftKey: true, detail: 1 })
    const renumber = () => screen.getByRole('button', { name: /^Renumber/ })
    expect(renumber()).toBeEnabled()
    act(() => saveQueue.setOnline(false))
    expect(renumber()).toBeDisabled()
    expect(renumber()).toHaveAttribute('title', 'The desk is not answering.')
    act(() => saveQueue.reset())
    expect(renumber()).toBeEnabled()
  })

  it('⌫ over Follow and a palette cell clears the follow alone, leaving the layer: no timeline request for its Undo to miss', async () => {
    mount({ stack: { ...STACK, cues: STACK.cues.map((c) => (c.id === 1 ? { ...c, autoAdvance: true, autoAdvanceDelayMs: 2000 } : c)) } })
    fireEvent.click(field(101, 'follow'))
    fireEvent.click(cell(101, PALETTE), { metaKey: true, detail: 1 })
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(sendEdit).toHaveBeenCalledWith({ op: 'entry', stackId: 10, entryId: 101, cueId: 1, patch: { autoAdvance: false } })
    await act(async () => {})
    expect(edit).not.toHaveBeenCalled()
    fireEvent.click(cell(101, PALETTE))
    fireEvent.keyDown(window, { key: 'Backspace' })
    await waitFor(() => expect(edit).toHaveBeenCalledTimes(1))
    expect(requests[0].ops.map((op) => op.op)).toEqual(['layerOff'])
  })

  it('Cue # and Name stay pinned beside the row head, so a row is named once the grid scrolls', () => {
    mount()
    const row = document.querySelector('[data-row-id="entry:101"]')!
    const number = row.querySelector<HTMLElement>('[data-cell="cueNumber"]')!
    const name = row.querySelector<HTMLElement>('[data-cell="name"]')!
    expect(number.className).toContain('sticky')
    expect(number.style.left).toBe('64px')
    expect(name.className).toContain('sticky')
    expect(name.style.left).toBe(`${64 + 76}px`)
    expect(row.querySelector<HTMLElement>('[data-cell="fade"]')!.className).not.toContain('sticky')
    expect(document.querySelector<HTMLElement>('[data-column-header="name"]')!.style.left).toBe(`${64 + 76}px`)
    expect(row.querySelector('[data-first-column]')!.textContent).not.toContain('Q1')
  })

  it("a marker's label spans the pinned Cue # and Name, so its name stays readable", () => {
    mount()
    const divider = document.querySelector('[data-row-id="entry:150"]')!
    const label = [...divider.children].find((el) => el.textContent?.includes('Scene 2')) as HTMLElement
    expect(label.style.gridColumn).toBe('span 3')
    expect(divider.querySelector('[data-divider-cell="cueNumber"]')).toBeNull()
    expect(divider.querySelector('[data-divider-cell="name"]')).toBeNull()
    expect(divider.querySelector('[data-divider-cell="fade"]')).not.toBeNull()
  })

  it('the live and next rows keep their tint over the pinned cells', () => {
    mount({ activeEntryId: 101, standbyEntryId: 102 })
    const tint = (entryId: number, col: string) =>
      document.querySelector(`[data-row-id="entry:${entryId}"] [data-cell="${col}"] [data-pinned-tint]`)?.className ?? ''
    expect(tint(101, 'cueNumber')).toContain('bg-green-500/[0.07]')
    expect(tint(101, 'name')).toContain('bg-green-500/[0.07]')
    expect(tint(101, 'name')).not.toContain('inset_3px')
    expect(tint(102, 'name')).toContain('bg-blue-500/[0.05]')
    expect(tint(103, 'name')).toBe('')
    expect(document.querySelector('[data-row-id="entry:101"] [data-cell="fade"] [data-pinned-tint]')).toBeNull()
  })

  it('⌘D over field cells alone is not claimed', () => {
    mount()
    fireEvent.click(field(101, 'fade'))
    fireEvent.click(field(102, 'fade'), { shiftKey: true, detail: 1 })
    expect(screen.getByText('2 cells')).toBeInTheDocument()
    const fill = new KeyboardEvent('keydown', { key: 'd', metaKey: true, cancelable: true })
    act(() => {
      window.dispatchEvent(fill)
    })
    expect(fill.defaultPrevented).toBe(false)
    expect(edit).not.toHaveBeenCalled()
  })

  it('locked, a click on a field selects its row and edits nothing', () => {
    mount({ locked: true, onRequestUnlock: vi.fn() })
    fireEvent.click(document.querySelector('[data-row-id="entry:102"] [data-cell="name"] [data-locked-field]')!)
    expect(document.querySelector('[data-row-id="entry:102"]')!.getAttribute('data-state')).toBe('selected')
    expect(screen.queryByLabelText('Name')).toBeNull()
    expect(screen.queryByRole('alertdialog')).toBeNull()
    expect(sendEdit).not.toHaveBeenCalled()
  })

  it('⌫ over a Name cell is refused: a cue has a name', () => {
    mount()
    fireEvent.click(field(101, 'name'))
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(sendEdit).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: 'Clear cells' })).toHaveAttribute('title', 'A cue has a name — it cannot be blank')
  })

  it('locked, a field is inert and ⏎ asks to unlock', () => {
    mount({ locked: true, onRequestUnlock: vi.fn() })
    expect(field(101, 'fade').closest('[data-cell]')!.className).toContain('pointer-events-none')
    fireEvent.click(cell(101, PALETTE))
    fireEvent.click(field(101, 'fade'), { metaKey: true, detail: 1 })
    fireEvent.keyDown(window, { key: 'Enter' })
    expect(screen.getByRole('alertdialog')).toBeTruthy()
    expect(screen.queryByLabelText('Fade')).toBeNull()
  })
})
