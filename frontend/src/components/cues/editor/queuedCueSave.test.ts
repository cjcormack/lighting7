import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const history = vi.hoisted(() => ({ undone: [] as string[][], none: 0, writes: [] as string[] }))
const desk = vi.hoisted(() => ({ gone: false }))
vi.mock('@/components/history/historyActions', () => ({
  undoSavedRequests: async (_projectId: number, ids: string[]) => history.undone.push(ids),
  sayNoEntry: () => history.none++,
}))
vi.mock('@/store/cues', () => ({ fetchLatestCue: async () => (desk.gone ? Promise.reject({ status: 404 }) : {}) }))
vi.mock('@/store/restApi', () => ({ trackHistoryWrites: () => ({ stop: () => history.writes }) }))
vi.mock('@/store/errorToastMiddleware', () => ({ SILENT_CODES: new Set() }))
const error = vi.hoisted(() => vi.fn())
vi.mock('sonner', () => ({ toast: Object.assign(vi.fn(), { error }) }))

import { saveQueue, setChangeStateSource, type ChangeState } from '@/lib/saveQueue'
import { gestureOf, queueCueSave } from './queuedCueSave'

const Q1 = { projectId: 1, cueId: 1, label: 'Q1' }

beforeEach(() => {
  vi.useFakeTimers()
  history.undone = []
  history.none = 0
  history.writes = []
  desk.gone = false
})
afterEach(() => vi.useRealTimers())

describe('the gesture a save is part of', () => {
  it('goes on while one field is edited with no pause of 1.5 s, and no longer', () => {
    const first = gestureOf(Q1, 'notes', 0, 1_000)
    expect(gestureOf(Q1, 'notes', 2_400, 3_000)).toBe(first)
    expect(gestureOf(Q1, 'notes', 4_500)).not.toBe(first)
  })

  it('ends with an edit of anything else', () => {
    const first = gestureOf(Q1, 'notes', 10_000)
    expect(gestureOf(Q1, 'bpm m1', 10_100)).not.toBe(first)
    expect(gestureOf(Q1, 'notes', 10_200)).not.toBe(first)
    expect(gestureOf({ projectId: 1, cueId: 2 }, 'notes', 10_300)).not.toBe(gestureOf(Q1, 'notes', 10_300))
  })
})

describe('undoing a save on its way', () => {
  const lost = async (state: ChangeState, writes: string[]) => {
    let answers = false
    setChangeStateSource(async () => state)
    const saved = queueCueSave<string>(Q1, {
      what: 'notes',
      send: () => (answers ? Promise.resolve({ kind: 'saved', answer: null as unknown as string }) : new Promise(() => {})),
      compare: () => 'saved',
    })
    await vi.advanceTimersByTimeAsync(5_000)
    saveQueue.undoNewest()
    answers = true
    history.writes = writes
    await vi.advanceTimersByTimeAsync(1_000)
    expect((await saved).undone).toBe(true)
  }

  it('undoes its entry where the desk could not say its answer again', async () => {
    await lost('SAVED', ['h-1'])
    expect(history).toMatchObject({ undone: [['h-1']], none: 0 })
  })

  it('says there is none where only the cue shows it was saved', async () => {
    await lost('UNKNOWN', [])
    expect(history).toMatchObject({ undone: [], none: 1 })
  })
})

it('asks about a save it never heard back about where the cue has gone, rather than reading it for ever', async () => {
  setChangeStateSource(async () => 'UNKNOWN')
  const saved = queueCueSave<string>(Q1, { what: 'values', send: () => new Promise(() => {}), compare: () => 'saved' })
  const dropped = expect(saved).rejects.toMatchObject({ name: 'SaveDropped' })
  await vi.advanceTimersByTimeAsync(5_000)
  desk.gone = true
  await vi.advanceTimersByTimeAsync(1_000)
  expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'ask', count: 1 })
  saveQueue.discard()
  await dropped
})

it('does not press again a palette the cue may have, and says so', async () => {
  setChangeStateSource(async () => 'UNKNOWN')
  const send = vi.fn(() => new Promise<never>(() => {}))
  const dropped = expect(queueCueSave<string>(Q1, { what: 'palette press', send, repeatable: () => false })).rejects.toMatchObject({ name: 'SaveDropped' })
  await vi.advanceTimersByTimeAsync(6_000)
  expect(saveQueue.getSnapshot().phase).toBe('ask')
  saveQueue.saveNow()
  await dropped
  expect(send).toHaveBeenCalledTimes(1)
  expect(error).toHaveBeenLastCalledWith(
    'Not sent again: Q1 · palette press. The desk may have it already, so look before you make it again.',
    expect.anything(),
  )
})
