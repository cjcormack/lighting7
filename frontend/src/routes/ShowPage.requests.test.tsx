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

function stack(id: number, name: string, cueIds: number[]): CueStack {
  return {
    id,
    name,
    loop: false,
    sortOrder: id,
    type: 'STACK',
    label: null,
    inRunningOrder: true,
    cues: cueIds.map((cueId, i) => cueRow(cueId, { name: `Cue ${cueId}`, sortOrder: i })),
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

const desk = installFakeDesk((method, path, body) => {
  if (method === 'POST' && path === '/projects/1/cue-stacks/10/timeline/edit') {
    const { ops, dryRun } = body as { ops: TimelineEditOp[]; dryRun?: boolean }
    const changed = ops.map((op) => (op as { cueId: number }).cueId)
    if (!dryRun) {
      for (const op of ops) if (op.op === 'layerOn') layered.add(op.cueId)
      desk.frame({ type: 'cueListChanged' })
      desk.frame({ type: 'cueStackListChanged' })
    }
    return { changed, released: [], before: [], edited: [] }
  }
  if (method === 'PATCH' && path.startsWith('/projects/1/cues/')) {
    const cueId = Number(path.split('/').pop())
    stacks = stacks.map((s) => ({ ...s, cues: s.cues.map((c) => (c.id === cueId ? { ...c, ...(body as object) } : c)) }))
    desk.frame({ type: 'cueListChanged' })
    desk.frame({ type: 'cueStackListChanged' })
    return { id: cueId, ...(body as object) }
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
      return stacks
    case '/projects/1/cue-stacks/10/timeline':
      return { stackId: 10, entries: [1, 2, 3].map(timelineEntry) }
    case '/projects/1/cue-stacks/10/timeline/rig':
      return { stackId: 10, rigLoaded: true, columns: [], entries: [1, 2, 3].map((cueId) => ({ entryId: cueId + 100, cueId, cells: [] })) }
    case '/projects/1/cue-stacks/10/timeline/rig-columns':
      return { stackId: 10, columns: [] }
    case '/projects/1/cue-stacks/10/move-in-dark':
      return { stackId: 10, entries: [] }
    case '/projects/1/prompt-book':
      return { id: 1, scriptHash: 'h', scriptName: 'Script', pageCount: 8, coverPages: 0, anchors: [], annotations: [], bookmarks: [], canEdit: true }
    case '/projects/1/cue-locations':
    case '/projects/1/stage-elements':
      return []
  }
  return undefined
})

const { store } = await import('@/store')
const { restApi } = await import('@/store/restApi')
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

/** What the frames for a changed cue list and stack list make a Show view read again. */
const LIST_READS = [
  'GET /projects/1/cue-locations',
  'GET /projects/1/cue-stacks',
  'GET /projects/1/cue-stacks/10/move-in-dark',
  'GET /projects/1/show-time',
]

describe('what the desk is asked for', () => {
  it('one Timeline toggle: the edit, and nine reads after it', async () => {
    await open(<ShowPage stackView="timeline" />)
    const cell = () => document.querySelector('[data-row-id="entry:102"] [data-cell="palette:7:fixture:hex-1"]')!
    fireEvent.click(cell().firstElementChild!)
    await desk.settled()
    expect(cell().querySelector('[data-timeline-cell="empty"]')).not.toBeNull()
    desk.clear()
    fireEvent.click(cell().firstElementChild!)
    await desk.settled()
    expect(cell().querySelector('[data-timeline-cell="empty"]')).toBeNull()
    await vi.waitFor(() => expect(recordEditDrawn.mock.calls).toEqual([['timeline', expect.any(Number)]]))
    expect(requested()).toEqual(
      [
        'POST /projects/1/cue-stacks/10/timeline/edit',
        'GET /projects/1/cue-stacks/10/timeline',
        'GET /projects/1/cue-stacks/10/timeline/rig',
        'GET /projects/1/cue-stacks/10/timeline/rig-columns',
        // The selected cue, open in the editor pane.
        'GET /projects/1/cues/2?entryId=102',
        'GET /projects/1/cues/2/cooked',
        ...LIST_READS,
      ].sort(),
    )
  })

  it('one cue-table edit: the edit, and six reads after it', async () => {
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
    expect(requested()).toEqual(
      ['PATCH /projects/1/cues/2', 'GET /projects/1/cues/2?entryId=102', 'GET /projects/1/cues/2/cooked', ...LIST_READS].sort(),
    )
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
