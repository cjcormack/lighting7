import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  cueRunStateWs,
  installRecordingFetch,
  installRelativeUrlRequest,
} from '@/test/backendMock'

// lightingApi opens a real WebSocket at import; mock it (also stubs the cues /
// cueStacks WS subscriptions the store registers at module load).
vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

import { store } from './index'
import { restApi } from './restApi'
import { cueStacksApi } from './cueStacks'
import { selectStackRunner } from './runnerSlice'
import { addRigColumns } from '@/lib/stackTimeline'

/**
 * Wiring tests for the program-transport endpoints that replaced the old show API. They prove the
 * URL/method contract with the backend (`/show/activate`, `/show/reorder`→`/cue-stacks/reorder`,
 * GET `/show`) and the optimistic playhead patch.
 */
describe('cueStacks program transport', () => {
  let fetchMock: ReturnType<typeof installRecordingFetch>

  beforeEach(() => {
    installRelativeUrlRequest()
    // Keys are matched by substring, most-specific first.
    fetchMock = installRecordingFetch({
      'projects/1/show/activate': { projectId: 1, activeStackId: 5, activatedStackName: 'Act 1' },
      'projects/1/show': { projectId: 1, activeStackId: null, canEdit: true },
      'projects/1/cue-stacks/reorder': {},
    })
  })

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  function lastRequestTo(fragment: string): Request | undefined {
    for (let i = fetchMock.mock.calls.length - 1; i >= 0; i--) {
      const input = fetchMock.mock.calls[i][0] as Request
      if (input.url.includes(fragment)) return input
    }
    return undefined
  }

  it('GET projectProgramState hits /show', async () => {
    await store.dispatch(cueStacksApi.endpoints.projectProgramState.initiate(1))
    await vi.waitFor(() => {
      const req = lastRequestTo('projects/1/show')
      expect(req).toBeDefined()
      expect(req!.method).toBe('GET')
    })
  })

  it('activateProgram POSTs /show/activate and patches the playhead', async () => {
    await store.dispatch(cueStacksApi.endpoints.projectProgramState.initiate(1))
    await store.dispatch(cueStacksApi.endpoints.activateProgram.initiate({ projectId: 1 }))

    const req = lastRequestTo('projects/1/show/activate')
    expect(req).toBeDefined()
    expect(req!.method).toBe('POST')

    await vi.waitFor(() => {
      const state = cueStacksApi.endpoints.projectProgramState.select(1)(store.getState())
      expect(state.data?.activeStackId).toBe(5)
    })
  })

  it('reorderCueStacks POSTs /cue-stacks/reorder with the stack ids', async () => {
    await store.dispatch(
      cueStacksApi.endpoints.reorderCueStacks.initiate({ projectId: 1, stackIds: [3, 1, 2] }),
    )
    const req = lastRequestTo('cue-stacks/reorder')
    expect(req).toBeDefined()
    expect(req!.method).toBe('POST')
    const body = await req!.clone().text()
    expect(JSON.parse(body)).toEqual({ stackIds: [3, 1, 2] })
  })
})

/**
 * The Program cue table renders `stack.cues` out of `projectCueStackList`, so that is the cache
 * the cue reorder has to patch optimistically — an earlier version patched `projectCueList`,
 * which nothing in Program reads, and the dragged row visibly sprang back until the refetch.
 */
describe('reorderCueStackCues optimistic patch', () => {
  // Entry ids are the cue ids + 100: the reorder names entries.
  const cue = (id: number, sortOrder: number) => ({
    id,
    entryId: id + 100,
    name: `cue-${id}`,
    sortOrder,
    layerCount: 0,
    adHocFxCount: 0,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
    fadeDurationMs: null,
    fadeCurve: 'LINEAR',
    cueNumber: String(id),
    cueNumberAuto: false,
    notes: null,
    cueType: 'STANDARD' as const,
  })

  beforeEach(() => {
    installRelativeUrlRequest()
    installRecordingFetch({
      'projects/1/cue-stacks/7/reorder': {},
      'projects/1/cue-stacks': [
        {
          id: 7,
          name: 'Act 1',
          loop: false,
          sortOrder: 0,
          type: 'STACK',
          label: null,
          activeCueId: null,
          canEdit: true,
          canDelete: true,
          cues: [cue(10, 0), cue(11, 1), cue(12, 2)],
        },
      ],
    })
  })

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  const cueIdsInCache = () =>
    cueStacksApi.endpoints.projectCueStackList
      .select(1)(store.getState())
      .data?.find((s) => s.id === 7)
      ?.cues.map((c) => c.id)

  it('reorders the drilled stack in projectCueStackList', async () => {
    await store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1))
    await vi.waitFor(() => expect(cueIdsInCache()).toEqual([10, 11, 12]))

    const promise = store.dispatch(
      cueStacksApi.endpoints.reorderCueStackCues.initiate({
        projectId: 1,
        stackId: 7,
        entryIds: [112, 110, 111],
      }),
    )

    // Patched synchronously, before the request settles — that's what stops the snap-back.
    expect(cueIdsInCache()).toEqual([12, 10, 11])
    const patched = cueStacksApi.endpoints.projectCueStackList
      .select(1)(store.getState())
      .data?.find((s) => s.id === 7)
    expect(patched?.cues.map((c) => c.sortOrder)).toEqual([0, 1, 2])

    await promise
  })

  it('keeps cues the request did not name at the end', async () => {
    await store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1))
    await vi.waitFor(() => expect(cueIdsInCache()).toEqual([10, 11, 12]))

    await store.dispatch(
      cueStacksApi.endpoints.reorderCueStackCues.initiate({
        projectId: 1,
        stackId: 7,
        entryIds: [112, 110],
      }),
    )

    // The server appends the entries a request leaves out, so 11 lands after them.
    expect(cueIdsInCache()).toEqual([12, 10, 11])
  })

  it('leaves other stacks alone when the id is unknown', async () => {
    await store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1))
    await vi.waitFor(() => expect(cueIdsInCache()).toEqual([10, 11, 12]))

    await store.dispatch(
      cueStacksApi.endpoints.reorderCueStackCues.initiate({
        projectId: 1,
        stackId: 999,
        entryIds: [112, 110, 111],
      }),
    )

    expect(cueIdsInCache()).toEqual([10, 11, 12])
  })
})

describe('advanceCueStack on a Continue stack', () => {
  const cue = (id: number) => ({
    id,
    entryId: id + 100,
    name: `cue-${id}`,
    sortOrder: id,
    layerCount: 0,
    adHocFxCount: 0,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
    fadeDurationMs: null,
    fadeCurve: 'LINEAR',
    cueNumber: String(id),
    cueNumberAuto: false,
    notes: null,
    cueType: 'STANDARD' as const,
  })
  const stack = (id: number, cues: number[], extra: object) => ({
    id,
    name: `Act ${id}`,
    loop: false,
    sortOrder: id,
    type: 'STACK',
    label: null,
    activeCueId: null,
    activeEntryId: null,
    canEdit: true,
    canDelete: true,
    cues: cues.map(cue),
    ...extra,
  })

  beforeEach(() => {
    installRelativeUrlRequest()
    installRecordingFetch({
      'projects/1/cue-stacks/1/advance': { stackId: 2, entryId: 120, cueId: 20, cueName: 'cue-20', fxCount: 0 },
      'projects/1/cue-stacks': [
        stack(1, [10, 11], { continueAtEnd: true, activeCueId: 11, activeEntryId: 111 }),
        stack(2, [20, 21], {}),
      ],
    })
  })

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  const live = (id: number) => {
    const s = cueStacksApi.endpoints.projectCueStackList.select(1)(store.getState()).data?.find((x) => x.id === id)
    return s ? [s.activeCueId, s.activeEntryId] : undefined
  }

  it('leaves the pressed stack on its last cue and puts the answer on the stack it crossed into', async () => {
    await store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1))
    await vi.waitFor(() => expect(live(1)).toEqual([11, 111]))

    const promise = store.dispatch(
      cueStacksApi.endpoints.advanceCueStack.initiate({ projectId: 1, stackId: 1, direction: 'FORWARD' }),
    )
    expect(live(1)).toEqual([11, 111])
    expect(live(2)).toEqual([null, null])

    await promise
    expect(live(2)).toEqual([20, 120])
    expect(live(1)).toEqual([11, 111])
  })
})

/**
 * Run state is server-owned: a `cueRunStateChanged` frame has to move a session that never
 * pressed GO. Before this, standby and the fade animation lived only in the browser that fired
 * the cue, so a prompt book on a tablet showed a different NEXT and no fade at all.
 */
describe('cueRunStateChanged', () => {
  const stackFixture = {
    id: 7,
    name: 'Act 1',
    loop: false,
    sortOrder: 0,
    type: 'STACK',
    label: null,
    activeCueId: 10,
    standbyCueId: null,
    nextCueId: 11,
    canEdit: true,
    canDelete: true,
    cues: [],
  }

  beforeEach(() => {
    installRelativeUrlRequest()
    installRecordingFetch({
      'projects/1/cue-stacks/7/standby': { stackId: 7, activeCueId: 10, standbyCueId: 12, nextCueId: 12 },
      'projects/1/cue-stacks': [stackFixture],
    })
  })

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  const frame = (over: Record<string, unknown> = {}) => ({
    projectId: 1,
    stackId: 7,
    activeCueId: 11,
    nextCueId: 12,
    nextIsArmed: false,
    transition: true,
    fadeDurationMs: 2000,
    fadeElapsedMs: 0,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
    ...over,
  })

  it('moves the runner slice and starts the fade for a session that did not press GO', () => {
    cueRunStateWs.callback!(frame())

    const runner = selectStackRunner(store.getState() as never, 7)
    expect(runner.serverActiveCueId).toBe(11)
    expect(runner.activeCueId).toBe(11)
    expect(runner.standbyCueId).toBe(12)
    expect(runner.serverTransition).toBeGreaterThan(0)
  })

  it('starts a mid-fade join part-way through', () => {
    cueRunStateWs.callback!(frame({ activeCueId: 21, fadeElapsedMs: 750 }))

    expect(selectStackRunner(store.getState() as never, 7).fadeStartElapsedMs).toBe(750)
  })

  it('leaves the animation alone for a standby-only change', () => {
    cueRunStateWs.callback!(frame({ activeCueId: 31, fadeElapsedMs: 400 }))
    const before = selectStackRunner(store.getState() as never, 7).serverTransition

    // Same live cue, no fade running: somebody armed a different cue.
    cueRunStateWs.callback!(
      frame({ activeCueId: 31, nextCueId: 44, nextIsArmed: true, transition: false, fadeElapsedMs: null }),
    )

    const after = selectStackRunner(store.getState() as never, 7)
    expect(after.standbyCueId).toBe(44)
    expect(after.serverTransition).toBe(before)
  })

  it('does not replay a settled fade from the connect-time snapshot', () => {
    const before = selectStackRunner(store.getState() as never, 7).serverTransition

    // Not a transition and no fade running — the cue fired long before we connected.
    cueRunStateWs.callback!(frame({ activeCueId: 51, transition: false, fadeElapsedMs: null }))

    const runner = selectStackRunner(store.getState() as never, 7)
    expect(runner.serverActiveCueId).toBe(51)
    expect(runner.activeCueId).toBeNull()
    expect(runner.serverTransition).toBe(before)
  })

  it('patches the cached stack so a refetch does not flap back', async () => {
    await store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1))
    cueRunStateWs.callback!(frame({ activeCueId: 11, nextCueId: 12, nextIsArmed: true }))

    await vi.waitFor(() => {
      const stacks = cueStacksApi.endpoints.projectCueStackList.select(1)(store.getState()).data
      expect(stacks?.[0].activeCueId).toBe(11)
      expect(stacks?.[0].nextCueId).toBe(12)
    })
  })

  /** Asks for the stack list again, to be answered with the given live and next cues when the test says. */
  async function readInFlight() {
    await store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1))
    let answer!: (response: Response) => void
    vi.stubGlobal('fetch', vi.fn(() => new Promise<Response>((resolve) => (answer = resolve))))
    const read = store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1, { forceRefetch: true }))
    await vi.waitFor(() => expect(answer).toBeDefined())
    return async (activeCueId: number | null, nextCueId: number) => {
      const stacks = [{ ...stackFixture, name: 'Act One', activeCueId, nextCueId }]
      answer(new Response(JSON.stringify(stacks), { headers: { 'Content-Type': 'application/json' } }))
      await read
    }
  }

  const cachedStack = () => cueStacksApi.endpoints.projectCueStackList.select(1)(store.getState()).data?.[0]

  it('holds over a list the desk read before it that lands after it', async () => {
    const answerWith = await readInFlight()
    cueRunStateWs.callback!(frame({ activeCueId: 11, nextCueId: 12 }))
    await answerWith(null, 10)

    expect(cachedStack()).toMatchObject({ name: 'Act One', activeCueId: 11, nextCueId: 12 })
  })

  it('gives way to a list asked for after it', async () => {
    cueRunStateWs.callback!(frame({ activeCueId: 11, nextCueId: 12 }))
    const answerWith = await readInFlight()
    await answerWith(null, 10)

    expect(cachedStack()).toMatchObject({ name: 'Act One', activeCueId: null, nextCueId: 10 })
  })

  it('setCueStackStandby POSTs the armed entry', async () => {
    await store.dispatch(
      cueStacksApi.endpoints.setCueStackStandby.initiate({ projectId: 1, stackId: 7, entryId: 112 }),
    )
    const req = lastStandbyRequest()
    expect(req).toBeDefined()
    expect(req!.method).toBe('POST')
    expect(JSON.parse(await req!.clone().text())).toEqual({ entryId: 112 })
  })

  function lastStandbyRequest(): Request | undefined {
    const calls = (globalThis.fetch as unknown as { mock: { calls: unknown[][] } }).mock.calls
    for (let i = calls.length - 1; i >= 0; i--) {
      const input = calls[i][0] as Request
      if (input.url.includes('cue-stacks/7/standby')) return input
    }
    return undefined
  }
})

/**
 * The entry routes (lighting7 cue model plan session 4): a cue's place — its number, its follow,
 * whether it is in a stack at all — is the entry's, addressed by entry id under its stack.
 */
describe('stack entries', () => {
  let fetchMock: ReturnType<typeof installRecordingFetch>

  beforeEach(() => {
    installRelativeUrlRequest()
    fetchMock = installRecordingFetch({
      'projects/1/cue-stacks/7/entries/110': { entryId: 110 },
      'projects/1/cue-stacks/8/add-cue': { id: 8, cues: [] },
      'projects/1/cue-stacks/7': { looseCueIds: [], deletedCueIds: [10] },
    })
  })

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  const lastRequest = () => fetchMock.mock.calls.at(-1)![0] as Request

  it('PATCHes an entry’s number on the entry, with the cue id kept out of the body', async () => {
    await store.dispatch(
      cueStacksApi.endpoints.patchCueStackEntry.initiate({ projectId: 1, stackId: 7, entryId: 110, cueId: 10, cueNumber: '4.5' }),
    )
    const req = lastRequest()
    expect(req.url).toMatch(/\/projects\/1\/cue-stacks\/7\/entries\/110$/)
    expect(req.method).toBe('PATCH')
    expect(JSON.parse(await req.clone().text())).toEqual({ cueNumber: '4.5' })
  })

  it('removes an entry from its stack with a DELETE on the entry', async () => {
    await store.dispatch(
      cueStacksApi.endpoints.removeCueStackEntry.initiate({ projectId: 1, stackId: 7, entryId: 110, cueId: 10 }),
    )
    const req = lastRequest()
    expect(req.url).toMatch(/\/projects\/1\/cue-stacks\/7\/entries\/110$/)
    expect(req.method).toBe('DELETE')
  })

  it('adds a cue to another stack by naming the cue', async () => {
    await store.dispatch(cueStacksApi.endpoints.addCueToStack.initiate({ projectId: 1, stackId: 8, cueId: 10 }))
    const req = lastRequest()
    expect(req.url).toMatch(/\/projects\/1\/cue-stacks\/8\/add-cue$/)
    expect(req.method).toBe('POST')
    expect(JSON.parse(await req.clone().text())).toEqual({ cueId: 10 })
  })

  it('deletes a stack keeping its cues, unless asked to take the loose ones too', async () => {
    await store.dispatch(cueStacksApi.endpoints.deleteProjectCueStack.initiate({ projectId: 1, stackId: 7 }))
    expect(lastRequest().url).toMatch(/\/projects\/1\/cue-stacks\/7$/)
    const result = await store.dispatch(
      cueStacksApi.endpoints.deleteProjectCueStack.initiate({ projectId: 1, stackId: 7, deleteLooseCues: true }),
    )
    expect(lastRequest().url).toMatch(/\/projects\/1\/cue-stacks\/7\?deleteLooseCues=true$/)
    expect(lastRequest().method).toBe('DELETE')
    expect('data' in result ? result.data : null).toEqual({ looseCueIds: [], deletedCueIds: [10] })
  })
})

describe('cueStacks Timeline rig columns', () => {
  const HEX = { id: 'a', targetType: 'fixture' as const, targetKey: 'hex-1', name: 'Hex 1', showHeads: false, hidden: false }
  let fetchMock: ReturnType<typeof installRecordingFetch>

  beforeEach(() => {
    installRelativeUrlRequest()
    fetchMock = installRecordingFetch({ 'cue-stacks/5/timeline/rig-columns': { stackId: 5, columns: [HEX] } })
  })

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  const stored = () => cueStacksApi.endpoints.cueStackRigColumns.select({ projectId: 1, stackId: 5 })(store.getState()).data!.columns

  it('builds a second quick add on the first, so the second write keeps both', async () => {
    await store.dispatch(cueStacksApi.endpoints.cueStackRigColumns.initiate({ projectId: 1, stackId: 5 }))
    const first = store.dispatch(
      cueStacksApi.endpoints.setCueStackRigColumns.initiate({ projectId: 1, stackId: 5, columns: addRigColumns(stored(), [{ type: 'group', key: 'wash' }]) }),
    )
    expect(stored().map((c) => c.targetKey)).toEqual(['hex-1', 'wash'])
    const second = store.dispatch(
      cueStacksApi.endpoints.setCueStackRigColumns.initiate({ projectId: 1, stackId: 5, columns: addRigColumns(stored(), [{ type: 'fixture', key: 'bar' }]) }),
    )
    await Promise.all([first, second])
    const puts = fetchMock.mock.calls.map((call) => call[0] as Request).filter((r) => r.method === 'PUT')
    expect(JSON.parse(await puts[1].clone().text())).toEqual({
      columns: [
        { id: 'a', targetType: 'fixture', targetKey: 'hex-1', showHeads: false },
        { targetType: 'group', targetKey: 'wash', showHeads: false },
        { targetType: 'fixture', targetKey: 'bar', showHeads: false },
      ],
    })
  })
})

describe('a Timeline edit answered again', () => {
  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  it('without its answer, names the cues it wrote and still says how to undo it', async () => {
    installRelativeUrlRequest()
    vi.stubGlobal('fetch', async () => new Response(null, { status: 204, headers: { 'X-History-Entry': 'h-4', 'X-Saved-Revision': '12' } }))
    const { data } = await store.dispatch(
      cueStacksApi.endpoints.editCueStackTimeline.initiate({
        projectId: 1,
        stackId: 5,
        changeId: 'change-1',
        ops: [{ op: 'layerOff', cueId: 10, source: { kind: 'LOOK', id: 3 }, target: null }],
      }),
    )
    expect(data).toEqual({ changed: [10], released: [], before: [], edited: [], lost: true, requestId: 'h-4', revision: 12, writesHeld: expect.any(Number) })
  })
})
