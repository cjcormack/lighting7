// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { CueStack } from '@/api/cueStacksApi'
import type { ChangeState } from '@/lib/saveQueue'
import type { ShowEditAnswer, ShowEditRequest } from '@/store/showEdits'

/**
 * The show's edits against a desk that is slow, silent, restarted or refuses: what is drawn, what is
 * sent and in what order, and what is said.
 */
const desk = vi.hoisted(() => ({
  /** `hang` never answers and saves nothing; `lose` saves and never answers. */
  mode: 'answer' as 'answer' | 'hang' | 'lose',
  delay: 0,
  /** What it refuses, by the edit's op. */
  refuse: new Map<string, object>(),
  /** The list as it has saved it, and as the window last read it. */
  stored: [] as unknown[],
  list: [] as unknown[],
  remembered: new Map<string, unknown>(),
  sent: [] as ShowEditRequest[],
  onList: () => {},
}))
const setList = (stacks: readonly CueStack[]) => {
  desk.list = [...stacks]
  desk.onList()
}

vi.mock('@/store/cueStacks', () => ({
  stackListOf: () => desk.list,
  readStackList: async () => setList(desk.stored as CueStack[]),
}))
vi.mock('@/store/showEdits', () => ({
  runMarks: () => new Map(),
  landShowEdit: () => {
    setList(desk.stored as CueStack[])
    return true
  },
  sendShowEditRequest: (request: ShowEditRequest) => {
    desk.sent.push(request)
    let stop = () => {}
    const answered = new Promise<ShowEditAnswer>((resolve, reject) => {
      stop = () => reject({ name: 'AbortError' })
      if (desk.mode === 'hang') return
      const { mode } = desk
      setTimeout(() => {
        const refusal = desk.refuse.get(request.edit.op)
        if (refusal != null) return reject(refusal)
        const answer = (desk.remembered.get(request.changeId) ?? save(request)) as ShowEditAnswer
        desk.remembered.set(request.changeId, answer)
        if (mode === 'answer') resolve(answer)
      }, desk.delay)
    })
    return { unwrap: () => answered, abort: () => stop() }
  },
}))
const undone = vi.hoisted(() => ({ saved: [] as string[] }))
vi.mock('@/components/history/historyActions', () => ({
  onHistoryMoved: () => () => {},
  undoSavedRequests: async (_projectId: number, ids: string[]) => {
    undone.saved.push(...ids)
    return true
  },
  sayNoEntry: () => false,
  sayNotRun: vi.fn(),
}))
const toast = vi.hoisted(() => Object.assign(vi.fn(), { error: vi.fn(), dismiss: vi.fn() }))
vi.mock('sonner', () => ({ toast }))

import { resetNotSaved } from '@/components/saves/notSaved'
import { useSentValue } from '@/hooks/useSentValue'
import { useMarkedUnsaved, useShowStacks } from '@/hooks/useShowStacks'
import { SaveDropped, saveQueue, setChangeStateSource } from '@/lib/saveQueue'
import { entryField } from '@/lib/saveQueue/sentValues'
import { drawnId } from '@/lib/showEdits/ledger'
import { applyShowEdit, isUnsavedId, type ShowEdit } from '@/lib/showEdits/showEdits'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { cueRow, stackRow } from '@/test/cueEntries'
import { sendShowEdit, sendShowEdits } from './sendShowEdit'

let nextId = 500
function save({ edit, changeId }: ShowEditRequest): ShowEditAnswer {
  const ids = { stack: ++nextId, entry: ++nextId, cue: ++nextId }
  desk.stored = [...applyShowEdit(desk.stored as CueStack[], edit, ids)]
  const answer =
    edit.op === 'addMarker' ? { entryId: ids.entry } : edit.op === 'duplicateCue' ? { cueId: ids.cue, entryId: ids.entry } : edit.op === 'createStack' ? { id: ids.stack } : null
  return { answer, requestId: `h-${changeId}` } as ShowEditAnswer
}
setChangeStateSource((_projectId, id): Promise<ChangeState> =>
  desk.mode === 'hang' ? new Promise(() => {}) : Promise.resolve(desk.remembered.has(id) ? 'SAVED' : 'UNSAVED'),
)

const name = (cueId: number, to: string): ShowEdit => ({ op: 'cue', stackId: 10, cueId, patch: { name: to } })
const number = (cueId: number, to: string, placement: 'ASK' | 'HERE'): ShowEdit => ({ op: 'entry', stackId: 10, entryId: cueId + 100, cueId, patch: { cueNumber: to, placement } })
const order = (...cueIds: number[]): ShowEdit => ({ op: 'orderEntries', stackId: 10, entryIds: cueIds.map((id) => id + 100) })

function mount() {
  const view = renderHook(({ list }: { list: CueStack[] }) => ({ ...useShowStacks(1, list), marked: useMarkedUnsaved(1, list) }), {
    initialProps: { list: desk.list as CueStack[] },
  })
  desk.onList = () => act(() => view.rerender({ list: desk.list as CueStack[] }))
  const rows = () => view.result.current.stacks[0].cues
  return { ...view, rows, names: () => rows().map((row) => row.name) }
}
/** One gesture, with what came of it. */
function send(edit: ShowEdit) {
  const came: { saved?: unknown; error?: unknown } = {}
  act(() => {
    sendShowEdit(1, edit).then(
      (saved) => (came.saved = saved),
      (error: unknown) => (came.error = error),
    )
  })
  return came
}
const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms))
const sentOps = () => desk.sent.map((request) => request.edit.op)

beforeEach(() => {
  vi.useFakeTimers()
  const stacks = [stackRow({ cues: [1, 2, 3].map((id, i) => cueRow(id, { sortOrder: i })) })]
  Object.assign(desk, { mode: 'answer', delay: 0, stored: stacks, list: stacks, sent: [], onList: () => {} })
  desk.refuse.clear()
  desk.remembered.clear()
  undone.saved = []
  localStorage.clear()
  toast.mockClear()
  toast.error.mockClear()
  resetNotSaved()
})
afterEach(() => vi.useRealTimers())

describe('a desk that keeps up', () => {
  const EDITS: [string, ShowEdit, string[]][] = [
    ['a name', name(2, 'Storm'), ['Cue 1', 'Storm', 'Cue 3']],
    ['an order', order(3, 1, 2), ['Cue 3', 'Cue 1', 'Cue 2']],
    ['a new separator', { op: 'addMarker', stackId: 10, label: 'Interval' }, ['Cue 1', 'Cue 2', 'Cue 3', 'Interval']],
    ['a new cue', { op: 'duplicateCue', stackId: 10, entryId: 102, cueId: 2 }, ['Cue 1', 'Cue 2', 'Cue 3', 'Cue 2 (copy)']],
    ['a deleted cue', { op: 'deleteCues', cueIds: [2] }, ['Cue 1', 'Cue 3']],
  ]

  it.each(EDITS)('draws %s before its answer, and the same after it', async (_what, edit, drawn) => {
    desk.delay = 100
    const { names } = mount()
    const came = send(edit)
    expect(names()).toEqual(drawn)
    expect(came).toEqual({})
    await pass(150)
    expect(names()).toEqual(drawn)
    expect(came.saved).toMatchObject({ requestIds: [`h-${desk.sent[0].changeId}`] })
    expect(desk.sent).toHaveLength(1)
  })

  it.each(EDITS)('takes %s back where the desk refuses it, with its reason', async (_what, edit) => {
    desk.refuse.set(edit.op, { status: 409, data: { error: 'The show is running' } })
    const { names } = mount()
    const came = send(edit)
    await pass(50)
    expect(names()).toEqual(['Cue 1', 'Cue 2', 'Cue 3'])
    expect(came.error).toBeInstanceOf(Error)
    expect(toast.error).toHaveBeenCalledOnce()
    expect(toast.error.mock.calls[0][0]).toContain('The show is running')
  })

  it('takes an order made over a refused one back with it, and leaves the rename between them', async () => {
    desk.refuse.set('orderEntries', { status: 400, data: { error: 'No' } })
    const { names } = mount()
    send(order(3, 1, 2))
    send(name(1, 'Storm'))
    send(order(3, 2, 1))
    expect(names()).toEqual(['Cue 3', 'Cue 2', 'Storm'])
    await pass(50)
    expect(names()).toEqual(['Storm', 'Cue 2', 'Cue 3'])
    expect(sentOps()).toEqual(['orderEntries', 'cue'])
  })

  it('edits a separator made here before the desk has it, under the desk’s id once it does', async () => {
    desk.delay = 50
    const { rows } = mount()
    send({ op: 'addMarker', stackId: 10, label: 'Interval' })
    const made = rows()[3].entryId
    expect(isUnsavedId(made)).toBe(true)
    send({ op: 'renameMarker', stackId: 10, entryId: made, label: 'Act break' })
    expect(rows()[3].name).toBe('Act break')
    await pass(200)
    const { entryId } = rows()[3]
    expect(isUnsavedId(entryId)).toBe(false)
    expect(desk.sent[1].edit).toMatchObject({ entryId })
    // Its row is the same row on screen.
    expect(drawnId('entry', entryId)).toBe(made)
    expect(rows()[3].name).toBe('Act break')
  })

  it('says nothing for a stack’s pads, which its form asks about', async () => {
    const refusal = { status: 409, data: { error: 'On pads', code: 'CUE_STACK_ON_PADS', pages: ['Colours'] } }
    desk.refuse.set('saveStack', refusal)
    mount()
    const came = send({ op: 'saveStack', stackId: 10, input: { name: 'Act 1', loop: false, inRunningOrder: true } })
    await pass(50)
    expect(came.error).toEqual(refusal)
    expect(toast.error).not.toHaveBeenCalled()
  })

  it('asks where a number out of order goes with no request', async () => {
    const { rows } = mount()
    const came = send(number(3, '1.5', 'ASK'))
    await pass(50)
    expect(came.error).toEqual({ status: 409, data: expect.objectContaining({ code: 'CUE_NUMBER_OUT_OF_ORDER', number: '1.5', previous: '2', next: null }) })
    expect(desk.sent).toEqual([])
    expect(rows()[2].cueNumber).toBe('3')
  })
})

describe('an editor open on a cue whose number an edit moves', () => {
  const clear: ShowEdit = { op: 'entry', stackId: 10, entryId: 102, cueId: 2, patch: { cueNumber: null } }
  const renumber: ShowEdit = { op: 'renumber', stackId: 10, entryIds: [102, 103], start: 10, step: 5 }
  const editorOf = (cueId: number, stored: string) => renderHook(() => useSentValue(entryField(1, cueId + 100, 'number'), stored, undefined)).result

  beforeEach(() => {
    const stacks = [stackRow({ cues: [cueRow(1), cueRow(2, { cueNumber: '7' }), cueRow(3, { cueNumber: '8', cueNumberAuto: true })] })]
    Object.assign(desk, { stored: stacks, list: stacks, delay: 100 })
  })

  it.each([
    ['a cleared number', clear, ['2', '3']],
    ['a Renumber', renumber, ['10', '15']],
  ])('shows %s as its row does at once, an auto number after it too, and once saved', async (_what, edit, numbers) => {
    const { rows } = mount()
    const editors = [editorOf(2, '7'), editorOf(3, '8')]
    send(edit)
    expect(rows().slice(1).map((row) => row.cueNumber)).toEqual(numbers)
    expect(editors.map((e) => e.current.value)).toEqual(numbers)
    await pass(150)
    expect(editors.map((e) => e.current.value)).toEqual(numbers)
  })

  it.each([
    ['a cleared number', clear],
    ['a Renumber', renumber],
  ])('goes back where the desk refuses %s', async (_what, edit) => {
    desk.refuse.set(edit.op, { status: 409, data: { error: 'The show is running' } })
    mount()
    const editors = [editorOf(2, '7'), editorOf(3, '8')]
    send(edit)
    expect(editors[0].current.value).not.toBe('7')
    await pass(150)
    expect(editors.map((e) => e.current.value)).toEqual(['7', '8'])
  })

  it('takes the number the desk gave over the one drawn', async () => {
    mount()
    const editor = editorOf(2, '7')
    send(clear)
    desk.stored = [stackRow({ cues: [cueRow(1), cueRow(4), cueRow(2, { cueNumber: '7' }), cueRow(3)] })]
    expect(editor.current.value).toBe('2')
    await pass(150)
    expect(editor.current.value).toBe('5')
  })
})

describe('a desk that does not', () => {
  it('marks what is unsaved past a second, and only then', async () => {
    desk.delay = 1_500
    const { result } = mount()
    send(name(2, 'Storm'))
    await pass(500)
    expect([...result.current.marked.unsavedEntries]).toEqual([])
    await pass(700)
    expect([...result.current.marked.unsavedEntries]).toEqual([102])
    await pass(500)
    expect([...result.current.marked.unsavedEntries]).toEqual([])
  })

  it('takes no more once twenty wait, but for a value typed before', async () => {
    desk.delay = 2_000
    const { rows } = mount()
    for (let i = 0; i < 20; i++) send(name(1, `Take ${i}`))
    expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'full', count: 20, paused: true })
    const came = send(name(2, 'Storm'))
    await pass(0)
    expect(came.error).toBeInstanceOf(SaveDropped)
    expect(toast.error).toHaveBeenCalledExactlyOnceWith('Saving is behind: 20 changes waiting.', { id: 'saves-paused' })
    expect(rows()[1].name).toBe('Cue 2')
    act(() => void sendShowEdit(1, name(2, 'Storm'), { held: true }).catch(ignoreReportedError))
    expect(rows()[1].name).toBe('Storm')
    await pass(50_000)
  })

  it('stops after five seconds, then sends two edits of one cue each once, for an Undo each', async () => {
    desk.mode = 'hang'
    const { names } = mount()
    send(name(2, 'Storm'))
    send(name(2, 'Gale'))
    await pass(5_100)
    expect(saveQueue.getSnapshot()).toEqual({ phase: 'stopped', count: 2, paused: true })
    expect(names()).toEqual(['Cue 1', 'Gale', 'Cue 3'])
    desk.sent = []
    desk.mode = 'answer'
    await pass(2_000)
    expect(saveQueue.getSnapshot().count).toBe(0)
    expect(names()).toEqual(['Cue 1', 'Gale', 'Cue 3'])
    // Two changes, no gesture shared: the desk makes each a step of its own.
    expect(new Set(desk.sent.map((r) => r.changeId)).size).toBe(2)
    expect(desk.sent.map((r) => r.gesture)).toEqual([undefined, undefined])
  })

  it('sends an edit made on a cue just moved, though the stall came before the move was sent', async () => {
    const stacks = [...(desk.list as CueStack[]), stackRow({ id: 20, name: 'Act 2', sortOrder: 1, cues: [] })]
    Object.assign(desk, { mode: 'hang', stored: stacks, list: stacks })
    const { result } = mount()
    send({ op: 'moveEntry', stackId: 10, entryId: 102, cueId: 2, toStackId: 20 })
    send({ op: 'entry', stackId: 20, entryId: 102, cueId: 2, patch: { cueNumber: '7', placement: 'HERE' } })
    await pass(5_100)
    desk.mode = 'answer'
    await pass(2_000)
    expect(toast.error).not.toHaveBeenCalled()
    expect((desk.stored as CueStack[])[1].cues).toMatchObject([{ entryId: 102, cueNumber: '7' }])
    expect(result.current.stacks[1].cues).toMatchObject([{ entryId: 102, cueNumber: '7' }])
  })

  it('makes one separator when only its answer was lost', async () => {
    desk.mode = 'lose'
    const { names } = mount()
    send({ op: 'addMarker', stackId: 10, label: 'Interval' })
    await pass(5_100)
    desk.mode = 'answer'
    await pass(2_000)
    expect((desk.stored as CueStack[])[0].cues).toHaveLength(4)
    expect(names()).toEqual(['Cue 1', 'Cue 2', 'Cue 3', 'Interval'])
  })

  it('takes a change undone while it waits back, and sends it never', async () => {
    desk.delay = 100
    const { names } = mount()
    send(name(1, 'Rain'))
    const came = send(name(2, 'Storm'))
    act(() => void saveQueue.undoNewest())
    expect(names()).toEqual(['Rain', 'Cue 2', 'Cue 3'])
    await pass(300)
    expect(came.error).toBeInstanceOf(SaveDropped)
    expect(sentOps()).toEqual(['cue'])
    expect(undone.saved).toEqual([])
  })
})

it('takes one gesture over many cues whole, though its own length brings a pause on', async () => {
  desk.delay = 100
  const { names } = mount()
  act(() => void sendShowEdits(1, Array.from({ length: 25 }, (_, i) => name(1, `Take ${i}`))).catch(ignoreReportedError))
  expect(names()[0]).toBe('Take 24')
  await pass(3_000)
  expect(desk.sent).toHaveLength(25)
})
