// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { StackTimeline, TimelineEditOp, TimelineEntry, TimelineLayer, TimelineRig } from '@/api/stackTimelineApi'
import type { StackMoveInDarkPlan } from '@/api/cueStacksApi'
import type { Cue } from '@/api/cuesApi'
import type { ChangeState } from '@/lib/saveQueue'
import type { PredictContext } from '@/lib/stackTimeline/predict'

/**
 * The Timeline's write door against a desk that is slow, silent, restarted or refuses (lighting7
 * ui-latency plan §3, session 2): what is drawn, what is sent and in what order, and what is said.
 */
type Reads = { timeline: StackTimeline; rig: TimelineRig; dark: StackMoveInDarkPlan }

const desk = vi.hoisted(() => ({
  /** `hang` never answers and saves nothing; `lose` saves and never answers. */
  mode: 'answer' as 'answer' | 'hang' | 'lose',
  /** How long it takes. */
  delay: 0,
  /** The cues it refuses to put the palette in. */
  refuse: new Set<number>(),
  /** The cues that have left the stack. */
  gone: new Set<number>(),
  /** The cues it holds the palette in. */
  held: new Set<number>(),
  revision: 100,
  remembered: new Map<string, unknown>(),
  /** Everything it saved, in order. */
  log: [] as string[],
  reads: null as unknown as () => unknown,
}))

/** One request: saved, refused or lost as the desk stands, and stopped when the queue gives up on it. */
function ask<A>(id: string, save: () => A | { problems: string[] }) {
  let stop = () => {}
  const answered = new Promise<A>((resolve, reject) => {
    stop = () => reject({ name: 'AbortError' })
    if (desk.mode === 'hang') return
    const { mode } = desk
    setTimeout(() => {
      const known = desk.remembered.get(id) as A | undefined
      const answer = known ?? save()
      if (answer != null && typeof answer === 'object' && 'problems' in answer) {
        return reject({ status: 400, data: { problems: answer.problems.map((message, op) => ({ op, message })) } })
      }
      desk.remembered.set(id, answer)
      if (mode === 'answer') resolve(answer as A)
    }, desk.delay)
  })
  return { unwrap: () => answered, abort: () => stop() }
}

const undone = vi.hoisted(() => ({ saved: [] as string[], entries: [] as string[], none: 0 }))
const notRun = vi.hoisted(() => vi.fn())
vi.mock('@/components/history/historyActions', () => ({
  undoSavedRequests: async (_projectId: number, ids: string[]) => {
    undone.saved.push(...ids)
    return true
  },
  sayNoEntry: () => {
    undone.none++
    return false
  },
  sayNotRun: notRun,
  entryUndoAction: (_projectId: number, ids: string[]) => ({ label: 'Undo', onClick: () => undone.entries.push(...ids) }),
}))
// What an answer does to the store's reads is `store/records.test.ts`'s.
const landStackCues = vi.hoisted(() => vi.fn())
vi.mock('@/store/stackCues', () => ({ landStackCues, openCuesOf: () => [] }))
vi.mock('@/store/cueStacks', () => ({
  useCheckCueStackTimelineEditMutation: () => [vi.fn()],
  readCueStackTimeline: async () => desk.reads(),
  useEditCueStackTimelineMutation: () => [editTimeline],
}))
vi.mock('@/store/cues', () => ({ fetchLatestCue: async () => ({ id: 2 }) as Cue }))
const toast = vi.hoisted(() => Object.assign(vi.fn(), { error: vi.fn(), dismiss: vi.fn() }))
vi.mock('sonner', () => ({ toast }))

import { saveQueue, setChangeStateSource, sendOutcome } from '@/lib/saveQueue'
import { timelineClipboard } from '@/lib/stackTimeline'
import { resetNotSaved } from '@/components/saves/notSaved'
import { queueCueSave } from '@/components/cues/editor/queuedCueSave'
import { useTimelineEdits } from './TimelineEditing'

const HEX = { type: 'fixture' as const, key: 'hex-1' }
const LAVENDER = { kind: 'PALETTE' as const, id: 7 }
const CTX: PredictContext = {
  rig: { members: () => undefined, cellsOf: () => undefined, parentOf: () => undefined },
  palette: (id) => (id === 7 ? { id: 7, uuid: 'p7', name: 'Lavender', family: 'COLOUR', isGeneric: true, kind: 'fx', rows: [] } : undefined),
  look: () => undefined,
}
const CUES = Array.from({ length: 30 }, (_, i) => i + 1)

function entry(cueId: number): TimelineEntry {
  const layer = {
    id: 1000 + cueId,
    source: { ...LAVENDER, uuid: 'p7', name: 'Lavender', families: ['COLOUR'] },
    targets: [HEX],
    heads: ['hex-1'],
    sortOrder: 0,
    rank: 1,
    enabled: true,
    amount: 1,
    blendMode: 'OVERRIDE',
    attributeMask: 'COLOUR',
    stomp: false,
    timed: false,
    speedMasterUuid: null,
    rateSpeedMasterUuid: null,
  } satisfies TimelineLayer
  return { entryId: 100 + cueId, kind: 'CUE', cueId, layers: desk.held.has(cueId) ? [layer] : [], fx: [], scenery: [], trackedScenery: [] }
}
const plan = (): StackMoveInDarkPlan => ({ stackId: 1, rigLoaded: true, entries: [], summary: { heads: 0, cues: 0, live: 0, off: 0 }, revision: desk.revision })
const reads = (): Reads => ({
  timeline: { stackId: 1, entries: CUES.filter((id) => !desk.gone.has(id)).map(entry), revision: desk.revision },
  rig: { stackId: 1, rigLoaded: true, columns: [], entries: CUES.map((cueId) => ({ entryId: 100 + cueId, cueId, cells: [] })), revision: desk.revision },
  dark: plan(),
})

function editTimeline({ ops, changeId }: { ops: TimelineEditOp[]; changeId: string }) {
  return ask(changeId, () => {
    const cueIds = ops.flatMap((op) => ('cueId' in op ? [op.cueId] : []))
    if (cueIds.some((id) => desk.refuse.has(id))) return { problems: ['Lavender has been deleted'] }
    for (const op of ops) {
      if (op.op === 'layerOn') desk.held.add(op.cueId)
      if (op.op === 'layerOff') desk.held.delete(op.cueId)
      desk.log.push(`${op.op} ${'cueId' in op ? op.cueId : op.op === 'stateCopy' ? op.to.cueId : ''}`)
    }
    const after = { rows: [], entries: cueIds.map(entry), rigEntries: [], moveInDark: plan() }
    return { changed: cueIds, released: [], before: [], edited: [], after, requestId: `h-${changeId}`, revision: ++desk.revision }
  })
}
setChangeStateSource((_projectId, id): Promise<ChangeState> =>
  desk.mode === 'hang' ? new Promise(() => {}) : Promise.resolve(desk.remembered.has(id) ? 'SAVED' : 'UNSAVED'),
)

const on = (cueId: number): TimelineEditOp[] => [{ op: 'layerOn', cueId, source: LAVENDER, target: HEX }]
const off = (cueId: number): TimelineEditOp[] => [{ op: 'layerOff', cueId, source: LAVENDER, target: HEX }]

function mount() {
  const view = renderHook(({ from }: { from: Reads }) => useTimelineEdits(1, 1, from, CTX), { initialProps: { from: reads() } })
  const click = (ops: TimelineEditOp[]) => act(() => void view.result.current.send(ops, () => `edited ${ops.map((op) => ('cueId' in op ? op.cueId : '')).join()}`))
  const drawn = () => view.result.current.view.timeline!.entries.filter((e) => e.layers.length > 0).map((e) => e.cueId)
  /** A read as the desk stood when it was asked, landing now. */
  const readLands = (from: Reads) => view.rerender({ from })
  // A recovery's read lands in the cache the view draws from, as the store's does.
  desk.reads = () => {
    const now = reads()
    readLands(now)
    return now
  }
  return { ...view, click, drawn, readLands }
}
const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms))
const said = () => toast.mock.lastCall as unknown as [string, { action?: { onClick: () => void } }]

beforeEach(() => {
  vi.useFakeTimers()
  Object.assign(desk, { mode: 'answer', delay: 0, revision: desk.revision + 100, log: [] })
  desk.refuse.clear()
  desk.gone.clear()
  desk.held.clear()
  desk.remembered.clear()
  undone.saved = []
  undone.entries = []
  undone.none = 0
  localStorage.clear()
  toast.mockClear()
  toast.error.mockClear()
  resetNotSaved()
})
afterEach(() => vi.useRealTimers())

describe('a desk that keeps up', () => {
  it('draws five quick clicks as they are made, sends them one at a time, and reads nothing again', async () => {
    desk.delay = 100
    const { click, drawn } = mount()
    for (const id of [2, 3, 4]) click(on(id))
    click(off(3))
    click(on(5))
    expect(drawn()).toEqual([2, 4, 5])
    expect(desk.log).toEqual([])
    await pass(150)
    expect(desk.log).toEqual(['layerOn 2'])
    await pass(500)
    expect(desk.log).toEqual(['layerOn 2', 'layerOn 3', 'layerOn 4', 'layerOff 3', 'layerOn 5'])
    expect(drawn()).toEqual([2, 4, 5])
    expect(saveQueue.getSnapshot()).toEqual({ phase: 'idle', count: 0, paused: false })
  })

  it('asks the desk only once the edit has been painted, and in a hidden window all the same', async () => {
    const frames: FrameRequestCallback[] = []
    vi.stubGlobal('requestAnimationFrame', (frame: FrameRequestCallback) => frames.push(frame))
    const { click, drawn } = mount()
    click(on(2))
    await pass(50)
    expect(drawn()).toEqual([2])
    expect(desk.log).toEqual([])
    frames.shift()!(0)
    await pass(1)
    expect(desk.log).toEqual(['layerOn 2'])
    click(on(3))
    await pass(150)
    expect(desk.log).toEqual(['layerOn 2', 'layerOn 3'])
    vi.unstubAllGlobals()
  })

  it('says of each answer which cues it changed, and whether their scenery', async () => {
    const { click } = mount()
    landStackCues.mockClear()
    click(on(2))
    click([{ op: 'sceneryClear', cueId: 3, elementUuid: 'e1' }])
    await pass(50)
    expect(landStackCues.mock.calls.map((call) => call[3])).toEqual([
      { changed: [2], scenery: false },
      { changed: [3], scenery: true },
    ])
  })

  it('takes back a refused change in the middle of a run, with the one built on it, and says why', async () => {
    desk.refuse.add(3)
    const { click, drawn } = mount()
    click(on(2))
    click(on(3))
    click(off(3))
    click(on(4))
    await pass(50)
    expect(drawn()).toEqual([2, 4])
    expect(desk.log).toEqual(['layerOn 2', 'layerOn 4'])
    expect(toast.error).toHaveBeenCalledExactlyOnceWith(
      'Not saved: edited 3. Lavender has been deleted. 1 later change went with it.',
      expect.objectContaining({ description: undefined }),
    )
  })

  it('keeps what an answer said over a read asked for before the save', async () => {
    const { click, drawn, readLands } = mount()
    const early = reads()
    click(on(2))
    await pass(50)
    readLands(early)
    expect(drawn()).toEqual([2])
    // Another window has taken it off since.
    desk.held.delete(2)
    desk.revision++
    readLands(reads())
    expect(drawn()).toEqual([])
  })

  it('sends a cue editor’s save where it was made, between two Timeline edits', async () => {
    desk.delay = 50
    const { click } = mount()
    click(on(2))
    const saved = queueCueSave<string>({ projectId: 1, cueId: 2, label: 'Q2' }, {
      what: 'fade',
      send: (id, signal) =>
        sendOutcome(
          ask(id, () => {
            desk.log.push('fade 2')
            return 'ok'
          }),
          signal,
        ),
    })
    click(on(3))
    await pass(200)
    expect(desk.log).toEqual(['layerOn 2', 'fade 2', 'layerOn 3'])
    expect((await saved).answer).toBe('ok')
  })
})

describe('a desk that does not', () => {
  it('takes twenty changes while it still answers, then says so and takes no more until the list shrinks', async () => {
    desk.delay = 2_000
    const { click, drawn } = mount()
    for (const id of CUES.slice(0, 20)) click(on(id))
    expect(saveQueue.getSnapshot()).toEqual({ phase: 'full', count: 20, paused: true })
    click(on(25))
    expect(toast.error).toHaveBeenCalledExactlyOnceWith('Saving is behind: 20 changes waiting.', { id: 'saves-paused' })
    expect(drawn()).toHaveLength(20)
    await pass(2_100)
    expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'behind', count: 19, paused: false })
    click(on(25))
    expect(drawn()).toHaveLength(21)
  })

  it('stops after five seconds with no answer, and applies each change once when it is back', async () => {
    desk.mode = 'hang'
    const { click, drawn } = mount()
    click(on(2))
    await pass(1_000)
    click(on(3))
    expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'behind', count: 2 })
    await pass(4_100)
    expect(saveQueue.getSnapshot()).toEqual({ phase: 'stopped', count: 2, paused: true })
    click(on(4))
    expect(drawn()).toEqual([2, 3])
    desk.mode = 'answer'
    await pass(2_000)
    expect(desk.log).toEqual(['layerOn 2', 'layerOn 3'])
    expect(drawn()).toEqual([2, 3])
    expect(saveQueue.getSnapshot().count).toBe(0)
  })

  it('saves a change once when only its answer was lost', async () => {
    desk.mode = 'lose'
    const { click, drawn } = mount()
    click(on(2))
    await pass(5_100)
    desk.mode = 'answer'
    await pass(2_000)
    expect(desk.log).toEqual(['layerOn 2'])
    expect(drawn()).toEqual([2])
    expect(saveQueue.getSnapshot().count).toBe(0)
  })

  it('knows a change the desk saved and then forgot by the state it left', async () => {
    desk.mode = 'lose'
    setChangeStateSource(() => (desk.mode === 'answer' ? Promise.resolve('UNKNOWN') : new Promise(() => {})))
    const { click, drawn, result } = mount()
    let answer: unknown
    act(() => void result.current.send(on(2), () => 'edited 2').then((a) => (answer = a)))
    await pass(5_100)
    // Restarted, or its history cleared: no change id is known any more.
    desk.remembered.clear()
    desk.revision += 100
    desk.mode = 'answer'
    await pass(2_000)
    expect(desk.log).toEqual(['layerOn 2'])
    expect(drawn()).toEqual([2])
    expect(saveQueue.getSnapshot().count).toBe(0)
    // Saved, though the desk has no entry of it to undo.
    expect(answer).toMatchObject({ changed: [2], requestId: null })
    expect(said()[1].action).toBeUndefined()

    desk.mode = 'lose'
    click(on(3))
    await pass(5_100)
    act(() => void saveQueue.undoNewest())
    desk.remembered.clear()
    desk.revision += 100
    desk.mode = 'answer'
    await pass(2_000)
    expect(undone).toEqual({ saved: [], entries: [], none: 1 })
  })

  describe('and may have saved a change it no longer knows of', () => {
    const cleared = (cueId: number): TimelineEditOp => ({ op: 'stateClear', cueId, target: HEX })
    const copied = (from: number, to: number): TimelineEditOp => ({ op: 'stateCopy', from: { cueId: from, target: HEX }, to: { cueId: to, target: HEX } })
    /** [ops] saved, its answer lost, and the desk restarted. */
    const restarted = async (ops: TimelineEditOp[]) => {
      desk.mode = 'lose'
      setChangeStateSource(() => (desk.mode === 'answer' ? Promise.resolve('UNKNOWN') : new Promise(() => {})))
      const view = mount()
      view.click(ops)
      await pass(5_100)
      desk.remembered.clear()
      desk.revision += 100
      desk.mode = 'answer'
      await pass(2_000)
      expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'ask', count: 1, unsure: true })
      return view
    }

    it('sends again one that comes to the same made twice', async () => {
      await restarted([cleared(2)])
      act(() => saveQueue.saveNow())
      await pass(10)
      expect(desk.log).toEqual(['stateClear 2', 'stateClear 2'])
      expect(saveQueue.getSnapshot().count).toBe(0)
      expect(toast.error).not.toHaveBeenCalled()
    })

    it('does not send again one that would not, and says so', async () => {
      await restarted([copied(2, 3), copied(3, 4)])
      act(() => saveQueue.saveNow())
      await pass(10)
      expect(desk.log).toEqual(['stateCopy 3', 'stateCopy 4'])
      expect(saveQueue.getSnapshot().count).toBe(0)
      expect(toast.error).toHaveBeenCalledExactlyOnceWith(
        'Not sent again: edited ,. The desk may have it already, so look before you make it again.',
        expect.anything(),
      )
      expect(toast).not.toHaveBeenCalledWith(expect.stringContaining('Undone'), expect.anything())
    })

    it('says on its toast’s Undo that the question comes first', async () => {
      notRun.mockClear()
      // Its layer shows, and another window has changed that since.
      desk.mode = 'lose'
      setChangeStateSource(() => (desk.mode === 'answer' ? Promise.resolve('UNKNOWN') : new Promise(() => {})))
      const { click } = mount()
      click([...on(2), ...on(3)])
      await pass(5_100)
      desk.held.delete(3)
      desk.mode = 'answer'
      desk.revision++
      await pass(2_000)
      expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'ask', unsure: true })
      act(() => said()[1].action!.onClick())
      expect(notRun).toHaveBeenCalledExactlyOnceWith('undo')
      expect(saveQueue.getSnapshot().count).toBe(1)
    })
  })

  it.each([
    ['one', [3], ['Not saved: edited 3. Its cue is no longer in this stack.', undefined]],
    [
      'each of several',
      [3, 4],
      ['2 changes not saved', 'edited 3. Its cue is no longer in this stack.\nedited 4. Its cue is no longer in this stack.'],
    ],
  ])('names %s of the held changes that no longer fit, and saves the rest', async (_, gone, [title, description]) => {
    desk.mode = 'hang'
    const { click, drawn } = mount()
    for (const id of [2, 3, 4]) click(on(id))
    await pass(5_100)
    for (const id of gone) desk.gone.add(id)
    desk.revision++
    desk.mode = 'answer'
    await pass(2_000)
    expect(toast.error).toHaveBeenLastCalledWith(title, expect.objectContaining({ description }))
    expect(desk.log).toEqual([2, 3, 4].filter((id) => !gone.includes(id)).map((id) => `layerOn ${id}`))
    expect(drawn()).toEqual([2, 3, 4].filter((id) => !gone.includes(id)))
    expect(saveQueue.getSnapshot().count).toBe(0)
  })

  it('undoes by its entry a change whose answer the desk could not keep to send again', async () => {
    setChangeStateSource((_projectId, id) => Promise.resolve(desk.remembered.has(id) ? 'SAVED' : 'UNSAVED'))
    desk.mode = 'lose'
    const { click, drawn } = mount()
    click(on(2))
    await pass(5_100)
    for (const [id, saved] of desk.remembered) {
      const { changed, requestId, revision } = saved as { changed: number[]; requestId: string; revision: number }
      desk.remembered.set(id, { changed, released: [], before: [], edited: [], lost: true, requestId, revision })
    }
    desk.mode = 'answer'
    await pass(2_000)
    expect(drawn()).toEqual([2])
    expect(said()[0]).toBe('edited 2')
    act(() => said()[1].action!.onClick())
    expect(undone.entries).toEqual([expect.stringMatching(/^h-/)])
  })
})

describe('the clipboard', () => {
  it('holds a row made here under the desk’s id, for another stack or window to paste', async () => {
    desk.delay = 100
    const { click, result } = mount()
    click(on(2))
    const made = result.current.view.timeline!.entries.find((e) => e.cueId === 2)!.layers[0].id
    const clip = (layerId: number) => ({
      projectId: 1,
      stackId: 1,
      family: null,
      cells: [{ cueId: 2, row: 0, col: 0, column: { kind: 'palette' as const, sourceId: 7, target: HEX, layerId } }],
    })
    act(() => result.current.copy(clip(made)))
    expect(timelineClipboard.getSnapshot()).toEqual(clip(made))
    await pass(150)
    expect(timelineClipboard.getSnapshot()).toEqual(clip(1002))

    // Another copy since is left alone.
    click(on(3))
    act(() => result.current.copy(clip(result.current.view.timeline!.entries.find((e) => e.cueId === 3)!.layers[0].id)))
    act(() => result.current.copy(clip(1002)))
    await pass(150)
    expect(timelineClipboard.getSnapshot()).toEqual(clip(1002))
  })
})

describe('Undo', () => {
  beforeEach(() => {
    setChangeStateSource((_projectId, id) => (desk.mode === 'hang' ? new Promise(() => {}) : Promise.resolve(desk.remembered.has(id) ? 'SAVED' : 'UNSAVED')))
  })

  it('on a toast takes a waiting change back before it is sent', async () => {
    desk.delay = 100
    const { click, drawn } = mount()
    click(on(2))
    click(on(3))
    const [words, options] = said()
    expect(words).toBe('edited 3')
    act(() => options.action!.onClick())
    expect(drawn()).toEqual([2])
    await pass(500)
    expect(desk.log).toEqual(['layerOn 2'])
    expect(undone).toEqual({ saved: [], entries: [], none: 0 })
  })

  it('waits for a change on its way, then undoes its entry before the next is sent', async () => {
    desk.delay = 100
    const { click } = mount()
    click(on(2))
    act(() => expect(saveQueue.undoNewest()).toBe(true))
    await pass(150)
    expect(desk.log).toEqual(['layerOn 2'])
    expect(undone.saved).toHaveLength(1)
    expect(undone.entries).toEqual([])
  })

  it('takes back the newest change first, then leaves the rest to the history', async () => {
    desk.delay = 100
    const { click, drawn } = mount()
    click(on(2))
    click(on(3))
    click(on(4))
    act(() => void saveQueue.undoNewest())
    expect(drawn()).toEqual([2, 3])
    act(() => void saveQueue.undoNewest())
    expect(drawn()).toEqual([2])
    await pass(500)
    expect(saveQueue.undoNewest()).toBe(false)
  })

  it('on a saved change’s toast undoes its entry in the history', async () => {
    const { click } = mount()
    click(on(2))
    await pass(50)
    act(() => said()[1].action!.onClick())
    expect(undone.entries).toHaveLength(1)
    expect(undone.saved).toEqual([])
  })
})
