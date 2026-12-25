// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { Provider } from 'react-redux'
import type { ReactElement } from 'react'
import type { CueStack } from '@/api/cueStacksApi'
import type { TimelineEditOp, TimelineEntry } from '@/api/stackTimelineApi'
import { cueRow } from '@/test/cueEntries'
import { installFakeDesk } from '@/test/fakeDesk'
import { applyShowEdit, type ShowEdit } from '@/lib/showEdits/showEdits'

/**
 * What one edit and one GO make this window ask the desk for, over the real store and WebSocket
 * bridges and the frames the desk sends for each. The lists are exact so an extra read fails here;
 * a change that needs fewer lowers them.
 */

vi.mock('@tanstack/react-virtual', () => ({
  useVirtualizer: ({ count, estimateSize }: { count: number; estimateSize: () => number }) => ({
    getTotalSize: () => count * estimateSize(),
    getVirtualItems: () => Array.from({ length: count }, (_, index) => ({ index, key: index, start: index * estimateSize(), size: estimateSize() })),
    scrollToIndex: () => {},
  }),
}))
const recordEditDrawn = vi.hoisted(() => vi.fn())
vi.mock('@/lib/sentryMetrics', async (original) => ({ ...(await original<typeof import('@/lib/sentryMetrics')>()), recordEditDrawn }))
vi.mock('../hooks/useContainerBand', () => ({ useNarrowContainer: () => [() => {}, false], useContainerBand: () => [() => {}, 0], UNMEASURED: -1 }))
vi.mock('../lib/promptBook/useScriptDocument', () => ({ useScriptDocument: () => ({ loadState: 'loading' }) }))

globalThis.ResizeObserver ??= class {
  observe() {}
  unobserve() {}
  disconnect() {}
} as unknown as typeof ResizeObserver
globalThis.IntersectionObserver ??= globalThis.ResizeObserver as unknown as typeof IntersectionObserver
globalThis.matchMedia ??= (() => ({ matches: false, addEventListener() {}, removeEventListener() {} })) as unknown as typeof matchMedia

const LAVENDER = { type: 'fixture', key: 'hex-1' }
let stacks: CueStack[] = []
let layered: Set<number> = new Set()
let activeStackId: number | null = null
let names: Record<number, string> = {}
/** The edits of the stack list on their way, for the desk to make as the window drew them. */
let edits: ShowEdit[] = []
/** The desk's count of its saves, and this window's row in its list. */
let revision = 100
const WINDOW = 'w-1'

function stack(id: number, name: string, cueIds: number[]): CueStack {
  return {
    id,
    name,
    loop: false,
    sortOrder: id,
    type: 'STACK',
    label: null,
    inRunningOrder: true,
    cues: cueIds.map((cueId, i) => cueRow(cueId, { sortOrder: i })),
    activeCueId: null,
    nextCueId: null,
    activeEntryId: null,
    nextEntryId: null,
    standbyEntryId: null,
    canEdit: true,
    canDelete: true,
  }
}

function timelineEntry(cueId: number): TimelineEntry {
  const layers = layered.has(cueId)
    ? [
        {
          id: cueId * 10,
          source: { kind: 'PALETTE' as const, id: 7, uuid: 'p7', name: 'Lavender', families: ['COLOUR'] },
          targets: [LAVENDER],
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
        },
      ]
    : []
  return { entryId: cueId + 100, kind: 'CUE', cueId, layers, fx: [], scenery: [], trackedScenery: [] } as unknown as TimelineEntry
}

const rigEntry = (cueId: number) => ({
  entryId: cueId + 100,
  cueId,
  cells: layered.has(cueId) ? [{ columnId: 'rig-hex', colour: '#b57edc' }] : [],
})
const dark = () => ({ stackId: 10, rigLoaded: true, entries: [], summary: { heads: 0, cues: 0, live: layered.size, off: 0 } })
const cueRead = (cueId: number) => ({ id: cueId, name: names[cueId] ?? `Cue ${cueId}`, layers: timelineEntry(cueId).layers, adHocFx: [], attributeAssignments: [], triggers: [] })
const listed = () => stacks.map((s) => ({ ...s, cues: s.cues.map((c) => ({ ...c, name: names[c.id!] ?? c.name, layerCount: layered.has(c.id!) ? 1 : 0 })) }))

/** What `GET …/timeline/cues` and a Timeline edit's answer both say of [cueIds]. */
const stackCues = (cueIds: number[], open: number[], stackId = 10) => ({
  rows: listed().find((s) => s.id === stackId)!.cues.filter((c) => cueIds.includes(c.id!)),
  entries: cueIds.map(timelineEntry),
  rigEntries: cueIds.map(rigEntry),
  moveInDark: dark(),
  cues: open.map((id) => ({ cue: cueRead(id), cooked: { rows: [] } })),
})

/** Tells every window of a change to [records], and sends the older frames the desk still sends for what listens on it. */
function changed(records: object[], from: Headers | null = null) {
  revision++
  desk.frame({ type: 'cueListChanged' })
  desk.frame({ type: 'cueStackListChanged' })
  desk.frame({ type: 'records.changed', projectId: 1, records, window: from == null ? 'w-2' : WINDOW, changeId: from?.get('X-Change-Id') ?? undefined })
}
const layerAdded = (cueId: number) => ({ folder: 'cueLayers', id: cueId * 10, uuid: `l${cueId}`, change: 'added', cueId })
const renamed = (cueId: number) => ({ folder: 'cues', id: cueId, uuid: `c${cueId}`, change: 'changed', fields: ['name'] })

/** Moves [stackId]'s playhead to [cueId], with the frame the desk sends for it. */
function runState(stackId: number, cueId: number | null) {
  const of = stacks.find((s) => s.id === stackId)!
  const next = of.cues[of.cues.findIndex((c) => c.id === cueId) + 1] ?? null
  const cursors = {
    activeCueId: cueId,
    activeEntryId: cueId == null ? null : cueId + 100,
    nextCueId: next?.id ?? null,
    nextEntryId: next?.entryId ?? null,
    standbyEntryId: null,
  }
  stacks = stacks.map((s) => (s === of ? { ...s, ...cursors } : s))
  desk.frame({
    type: 'cueRunStateChanged',
    projectId: 1,
    stackId,
    ...cursors,
    nextIsArmed: false,
    transition: cueId != null,
    fadeDurationMs: null,
    fadeElapsedMs: null,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
  })
}

const desk = installFakeDesk((method, path, body, { query, headers }) => {
  if (method === 'POST' && path === '/projects/1/cue-stacks/10/timeline/edit') {
    const { ops, open = [], dryRun } = body as { ops: TimelineEditOp[]; open?: number[]; dryRun?: boolean }
    const cueIds = ops.map((op) => (op as { cueId: number }).cueId)
    if (!dryRun) {
      for (const op of ops) if (op.op === 'layerOn') layered.add(op.cueId)
      changed(cueIds.map(layerAdded), headers)
    }
    return { changed: cueIds, released: [], before: [], edited: [], ...(dryRun ? {} : { after: stackCues(cueIds, open) }) }
  }
  if (method === 'PATCH' && path.startsWith('/projects/1/cues/')) {
    const cueId = Number(path.split('/').pop())
    names[cueId] = (body as { name: string }).name
    changed([renamed(cueId)], headers)
    const open = (query.get('open') ?? '').split(',').filter(Boolean).map(Number)
    return { answer: cueRead(cueId), cues: stackCues([cueId], open, Number(query.get('stack'))) }
  }
  if (query.get('after') === 'stacks') {
    const edit = edits.shift()!
    const before = stacks
    stacks = [...applyShowEdit(stacks, edit, { stack: 30, entry: 900, cue: 90 })]
    changed([{ folder: 'cueStackEntries', id: 900, uuid: 'e900', change: 'changed', fields: ['sortOrder'], cueId: null }], headers)
    return {
      answer: edit.op === 'duplicateCue' ? { cueId: 90, entryId: 900, name: 'copy', stackId: 10 } : edit.op === 'addMarker' ? { entryId: 900 } : edit.op === 'createStack' ? { id: 30 } : null,
      stacks: {
        changed: listed().filter((s) => stacks.some((now) => now.id === s.id && !before.includes(now))),
        order: stacks.map(({ id, sortOrder }) => ({ id, sortOrder })),
        moveInDark: (query.get('dark') ?? '').split(',').filter(Boolean).map(() => dark()),
      },
    }
  }
  if (method === 'POST' && path === '/projects/1/cue-stacks/10/advance') {
    runState(10, 2)
    return { stackId: 10, cueId: 2 }
  }
  if (method === 'POST' && path === '/projects/1/show/advance') {
    activeStackId = 20
    runState(20, 4)
    desk.frame({ type: 'showChanged', projectId: 1, activeStackId: 20, activeStackName: 'Act 2' })
    runState(10, null)
    return { activeStackId: 20, activeStackName: 'Act 2' }
  }
  if (method !== 'GET') return undefined
  switch (path) {
    case '/projects/1':
    case '/projects/current':
      return { id: 1, name: 'Hamlet', description: null, isCurrent: true, kind: 'SHOW', cueCount: 5, cueStackCount: 2, inProduction: false }
    case '/projects':
      return [{ id: 1, name: 'Hamlet', description: null, isCurrent: true, kind: 'SHOW' }]
    case '/projects/1/show':
      return { activeStackId, activeStackName: null, canEdit: true }
    case '/projects/1/cue-stacks':
      return listed()
    case '/projects/1/cue-stacks/10/timeline/cues':
    case '/projects/1/cue-stacks/20/timeline/cues': {
      const ids = (key: string) => (query.get(key) ?? '').split(',').filter(Boolean).map(Number)
      return stackCues(ids('ids'), ids('open'), Number(path.split('/')[4]))
    }
    case '/projects/1/cue-stacks/10/timeline':
      return { stackId: 10, entries: [1, 2, 3].map(timelineEntry) }
    case '/projects/1/cue-stacks/10/timeline/rig':
      return { stackId: 10, rigLoaded: true, columns: [], entries: [1, 2, 3].map(rigEntry) }
    case '/projects/1/cue-stacks/10/timeline/rig-columns':
      return { stackId: 10, columns: [] }
    case '/projects/1/cue-stacks/10/move-in-dark':
      return dark()
    case '/projects/1/prompt-book':
      return { id: 1, scriptHash: 'h', scriptName: 'Script', pageCount: 8, coverPages: 0, anchors: [], annotations: [], bookmarks: [], canEdit: true }
    case '/projects/1/cue-locations':
    case '/projects/1/stage-elements':
      return []
  }
  return undefined
}, () => ({ 'X-Saved-Revision': String(revision) }))

const { store } = await import('@/store')
const { restApi } = await import('@/store/restApi')
const { cueStacksApi } = await import('@/store/cueStacks')
const { startRecordsBridge } = await import('@/store/records')
startRecordsBridge()
const { sendShowEdit } = await import('@/components/runner/sendShowEdit')
const { ShowPage } = await import('./ShowPage')
const { PromptBookViewerPage } = await import('./PromptBookPage')
// Loaded on demand by the page, so its import would otherwise land in a test's waiting time.
await import('@/components/runner/StackTimeline')

async function open(element: ReactElement) {
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={['/projects/1/show/stacks/10']}>
        <Routes>
          <Route path="/projects/:projectId/show/stacks/:stackId" element={element} />
          <Route path="*" element={<div data-elsewhere="" />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  )
  await desk.settled()
}

beforeEach(() => {
  stacks = [stack(10, 'Act 1', [1, 2, 3]), stack(20, 'Act 2', [4, 5])]
  layered = new Set([1])
  activeStackId = null
  names = {}
  edits = []
  // The Show view goes back to the view of a stack last used.
  localStorage.clear()
  sessionStorage.clear()
  recordEditDrawn.mockClear()
  desk.clear()
})

afterEach(() => {
  cleanup()
  act(() => void store.dispatch(restApi.util.resetApiState()))
})

/** Makes [stackId] live on [cueId] before the view opens. */
function running(stackId: number, cueId: number) {
  activeStackId = stackId
  runState(stackId, cueId)
}

/** The entries drawn as live, in the live colour the cards, the table and the rail share. */
function live(attribute: string): string[] {
  return [...document.querySelectorAll(`[${attribute}]`)].filter((row) => /green-/.test(row.outerHTML)).map((row) => row.getAttribute(attribute)!)
}

const go = () => screen.getByRole('button', { name: 'GO' })

const requested = () => desk.requests().sort()

const cell = (cueId: number) => document.querySelector(`[data-row-id="entry:${cueId + 100}"] [data-cell="palette:7:fixture:hex-1"]`)!
const isOn = (cueId: number) => cell(cueId).querySelector('[data-timeline-cell="empty"]') == null
const args = { projectId: 1, stackId: 10 }
const cachedRig = () => cueStacksApi.endpoints.cueStackTimelineRig.select(args)(store.getState()).data
const cachedDark = () => cueStacksApi.endpoints.cueStackMoveInDark.select(args)(store.getState()).data
const cachedRow = (cueId: number) =>
  cueStacksApi.endpoints.projectCueStackList.select(1)(store.getState()).data?.[0].cues.find((c) => c.id === cueId)

describe('what the desk is asked for', () => {
  it('one Timeline toggle: the edit alone, with the rig cells and Move in dark right after it', async () => {
    await open(<ShowPage stackView="timeline" />)
    fireEvent.click(cell(2).firstElementChild!)
    await desk.settled()
    expect(isOn(2)).toBe(false)
    desk.clear()
    fireEvent.click(cell(2).firstElementChild!)
    await desk.settled()
    expect(isOn(2)).toBe(true)
    await vi.waitFor(() => expect(recordEditDrawn.mock.calls).toEqual([['timeline', expect.any(Number)]]))
    expect(requested()).toEqual(['POST /projects/1/cue-stacks/10/timeline/edit'])
    expect(cachedRig()?.entries.find((e) => e.cueId === 2)).toEqual(rigEntry(2))
    expect(cachedDark()?.summary.live).toBe(2)
    expect(cachedRow(2)?.layerCount).toBe(1)
  })

  it('one Timeline toggle of a cue in two stacks: the edit, and the cue in the other', async () => {
    stacks = [stack(10, 'Act 1', [1, 2, 3]), stack(20, 'Act 2', [2, 4])]
    await open(<ShowPage stackView="timeline" />)
    fireEvent.click(cell(2).firstElementChild!)
    await desk.settled()
    desk.clear()
    fireEvent.click(cell(2).firstElementChild!)
    await desk.settled()
    expect(requested()).toEqual(['GET /projects/1/cue-stacks/20/timeline/cues?ids=2', 'POST /projects/1/cue-stacks/10/timeline/edit'])
    expect(cueStacksApi.endpoints.projectCueStackList.select(1)(store.getState()).data?.[1].cues[0].layerCount).toBe(1)
  })

  it('one cue-table edit: the edit alone, with the cue open beside it', async () => {
    await open(<ShowPage stackView="list" />)
    const cell = () => document.querySelector('[data-row-id="entry:102"] [data-cell="name"]')!
    fireEvent.click(cell().querySelector('button')!)
    await desk.settled()
    fireEvent.keyDown(window, { key: 'Enter' })
    const field = await screen.findByLabelText('Name')
    fireEvent.change(field, { target: { value: 'Storm' } })
    desk.clear()
    fireEvent.keyDown(field, { key: 'Enter' })
    await desk.settled()
    expect(cell().textContent).toContain('Storm')
    await vi.waitFor(() => expect(recordEditDrawn.mock.calls).toEqual([['cue_fields', expect.any(Number)]]))
    expect(requested()).toEqual(['PATCH /projects/1/cues/2?after=cues&stack=10&open=2'])
  })

  const ROWS = '/projects/1/cue-stacks/10'
  it.each<[string, ShowEdit, string, string[]]>([
    ['a reorder', { op: 'orderEntries', stackId: 10, entryIds: [103, 101, 102] }, `POST ${ROWS}/reorder`, ['103', '101', '102']],
    ['a new separator', { op: 'addMarker', stackId: 10, label: 'Interval' }, `POST ${ROWS}/markers`, ['101', '102', '103', 'new']],
    ['a new cue', { op: 'duplicateCue', stackId: 10, entryId: 102, cueId: 2 }, 'POST /projects/1/cues/2/duplicate', ['101', '102', '103', 'new']],
    ['a cue taken out', { op: 'removeEntry', stackId: 10, entryId: 102, cueId: 2 }, `DELETE ${ROWS}/entries/102`, ['101', '103']],
    ['a deleted cue', { op: 'deleteCues', cueIds: [2] }, 'POST /projects/1/cues/delete', ['101', '103']],
    ['a renumber', { op: 'renumber', stackId: 10, entryIds: [102, 103], start: 20, step: 5 }, `POST ${ROWS}/renumber`, ['101', '102', '103']],
    ['a stack’s settings', { op: 'saveStack', stackId: 10, input: { name: 'Act one', loop: false } }, `PUT ${ROWS}`, ['101', '102', '103']],
  ])('%s: the edit and what follows from the script, drawn in the cue table before it is answered', async (_name, edit, request, rows) => {
    await open(<ShowPage stackView="list" />)
    const drawn = () => {
      const ids = [...document.querySelectorAll('[data-row-id^="entry:"]')].map((row) => row.getAttribute('data-row-id')!.slice('entry:'.length))
      return [...new Set(ids)].map((id) => (Number(id) < 0 ? 'new' : id))
    }
    desk.clear()
    edits.push(edit)
    act(() => void sendShowEdit(1, edit))
    expect(drawn()).toEqual(rows)
    await desk.settled()
    expect(drawn()).toEqual(rows)
    expect(requested()).toEqual(['GET /projects/1/cue-locations', 'GET /projects/1/show-time', `${request}?after=stacks&dark=10`].sort())
  })

  it('one GO: the GO alone', async () => {
    running(10, 1)
    await open(<ShowPage stackView="list" />)
    desk.clear()
    fireEvent.click(go())
    await desk.settled()
    expect(requested()).toEqual(['POST /projects/1/cue-stacks/10/advance'])
  })

  it('a GO into the next stack: the GO, the playhead and that stack’s plan', async () => {
    running(10, 3)
    await open(<ShowPage stackView="list" />)
    desk.clear()
    fireEvent.click(go())
    await desk.settled()
    expect(requested()).toEqual(['GET /projects/1/cue-stacks/20/move-in-dark', 'GET /projects/1/show', 'POST /projects/1/show/advance'])
  })

  it('never the full cue list, in any of the Show view’s three views', async () => {
    for (const view of ['cards', 'list', 'timeline'] as const) {
      await open(<ShowPage stackView={view} />)
      cleanup()
    }
    expect(desk.requests()).toContain('GET /projects/1/cue-stacks')
    expect(desk.requests()).not.toContain('GET /projects/1/cues')
  })
})

describe('a change made elsewhere', () => {
  it.each([
    ['the Timeline', 'timeline'],
    ['the cue table', 'list'],
    ['the cards', 'cards'],
  ] as const)('to one cue makes %s read that cue alone', async (_name, view) => {
    await open(<ShowPage stackView={view} />)
    desk.clear()
    layered.add(3)
    act(() => changed([layerAdded(3)]))
    await desk.settled()
    expect(requested()).toEqual(['GET /projects/1/cue-stacks/10/timeline/cues?ids=3'])
    expect(cachedRow(3)?.layerCount).toBe(1)
    if (view === 'timeline') {
      expect(isOn(3)).toBe(true)
      expect(cachedDark()?.summary.live).toBe(2)
    }
  })

  it('to a cue this window has just changed is drawn over its own', async () => {
    await open(<ShowPage stackView="timeline" />)
    fireEvent.click(cell(2).firstElementChild!)
    await desk.settled()
    fireEvent.click(cell(2).firstElementChild!)
    await desk.settled()
    expect(isOn(2)).toBe(true)
    layered.delete(2)
    act(() => changed([{ ...layerAdded(2), change: 'removed' }]))
    await desk.settled()
    expect(isOn(2)).toBe(false)
  })

  it('and too large to name makes it read everything it draws', async () => {
    await open(<ShowPage stackView="timeline" />)
    desk.clear()
    act(() => desk.frame({ type: 'records.changed', projectId: 1, everything: true }))
    await desk.settled()
    expect(desk.requests()).toEqual(
      expect.arrayContaining(['', '/10/timeline', '/10/timeline/rig', '/10/move-in-dark'].map((read) => `GET /projects/1/cue-stacks${read}`)),
    )
  })

  it('to the patch still makes the Timeline read the rig its heads come from', async () => {
    await open(<ShowPage stackView="timeline" />)
    desk.clear()
    act(() => desk.frame({ type: 'patchListChanged' }))
    await desk.settled()
    expect(desk.requests()).toContain('GET /projects/1/cue-stacks/10/timeline')
  })
})

describe('a GO made elsewhere', () => {
  it.each([
    ['the Show view', <ShowPage key="cards" />, 'data-entry-row'],
    ['the cue table', <ShowPage key="list" stackView="list" />, 'data-row-id'],
    ['the Prompt Book', <PromptBookViewerPage key="book" />, 'data-rail-entry'],
  ])('moves %s from its frame, with no read of the stacks', async (_name, view, attribute) => {
    running(10, 1)
    await open(view)
    expect(live(attribute).map((id) => id.replace('entry:', ''))).toEqual(['101'])
    desk.clear()
    act(() => runState(10, 2))
    await desk.settled()
    expect(live(attribute).map((id) => id.replace('entry:', ''))).toEqual(['102'])
    expect(desk.requests()).not.toContain('GET /projects/1/cue-stacks')
  })
})
