// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { HistoryMoveArg, HistoryPage } from '@/store/history'
import { saveQueue, type QueuedSave } from '@/lib/saveQueue'

/**
 * `useHistoryMove`'s toasts and their way back (undo plan §4.4, D11): a gesture's entries undone
 * newest first and announced as one toast, whose Redo brings them back oldest first, whose Undo takes
 * them back newest first again.
 */
const desk = vi.hoisted(() => ({
  sent: [] as HistoryMoveArg[],
  page: null as HistoryPage | null,
  running: false,
  lockRequested: false,
  inProduction: true,
  /** Lands a move the desk is slow to answer, once set. */
  slow: null as null | ((land: () => void) => void),
}))
const toasts = vi.hoisted(() => ({ last: null as null | { message: string; action?: { label: string; onClick: () => void } } }))

vi.mock('sonner', () => ({
  toast: {
    success: (message: string, options?: { action?: { label: string; onClick: () => void } }) => {
      toasts.last = { message, action: options?.action }
    },
    error: (message: string) => {
      toasts.last = { message }
    },
    dismiss: () => {},
  },
}))
vi.mock('@/store/history', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/history')>()),
  useHistoryState: () => ({ projectId: 1, revision: 0, showRevision: 0, undo: null, redo: null, programmer: { undo: [], redo: [] } }),
  useHistoryMoveMutation: () => [
    (arg: HistoryMoveArg) => {
      desk.sent.push(arg)
      const id = arg.entryId ?? 'e-?'
      const answer = { moved: [{ id, label: `Change ${id}` }] }
      const { slow } = desk
      return { unwrap: () => (slow == null ? Promise.resolve(answer) : new Promise((resolve) => slow(() => resolve(answer)))) }
    },
  ],
  historySlice: { endpoints: { historyPage: { initiate: () => 'page' } } },
}))
vi.mock('react-redux', () => ({
  useDispatch: () => () => ({ unwrap: () => Promise.resolve(desk.page) }),
  useSelector: () => desk.lockRequested,
}))
vi.mock('@/store/cueStacks', () => ({
  useProjectProgramStateQuery: () => ({ data: desk.running ? { activeStackId: 10 } : undefined }),
}))
vi.mock('@/store/projects', () => ({
  useCurrentProjectQuery: () => ({ data: { id: 1, inProduction: desk.inProduction } }),
}))
vi.mock('@/lib/programmerFade', () => ({ useProgrammerFade: () => '0' }))

const { onHistoryMoved } = await import('./historyActions')
const { useHistoryMove } = await import('./HistoryMove')
const { parseHistoryPage } = await import('@/store/history')

afterEach(() => {
  desk.sent = []
  desk.running = false
  desk.lockRequested = false
  desk.inProduction = true
  desk.slow = null
  toasts.last = null
})

const moves = () => desk.sent.map((arg) => `${arg.direction} ${arg.entryId}`)

describe("a toast's Undo, and its way back", () => {
  it('undoes newest first in one toast, redoes oldest first, and undoes newest first again', async () => {
    desk.page = parseHistoryPage({
      projectId: 1,
      rows: [
        { id: 'e-2', kind: 'SHOW', at: '', label: 'Record “Q12”', requestIds: ['h-2'], mine: true },
        { id: 'e-1', kind: 'SHOW', at: '', label: 'Stack “Act 2” added', requestIds: ['h-1'], mine: true },
      ],
    })
    const { result } = renderHook(() => useHistoryMove())

    await act(async () => {
      await result.current.undoRequests(1, ['h-1', 'h-2'])
    })
    expect(moves()).toEqual(['undo e-2', 'undo e-1'])
    expect(toasts.last?.message).toBe('Undone · Change e-2 and 1 more')
    expect(toasts.last?.action?.label).toBe('Redo')

    desk.sent = []
    await act(async () => toasts.last!.action!.onClick())
    await act(async () => {})
    expect(moves()).toEqual(['redo e-1', 'redo e-2'])
    expect(toasts.last?.action?.label).toBe('Undo')

    desk.sent = []
    await act(async () => toasts.last!.action!.onClick())
    await act(async () => {})
    expect(moves()).toEqual(['undo e-2', 'undo e-1'])
  })

  it('says a change already undone is, rather than that it is gone', async () => {
    desk.page = parseHistoryPage({
      projectId: 1,
      rows: [{ id: 'e-1', kind: 'SHOW', at: '', label: 'Delete “Warm”', requestIds: ['h-1'], undone: true }],
    })
    const { result } = renderHook(() => useHistoryMove())
    await act(async () => {
      expect(await result.current.undoRequests(1, ['h-1'])).toBe(false)
    })
    expect(desk.sent).toEqual([])
    expect(toasts.last?.message).toBe('That change is already undone')
  })
})

describe('the show-editing lock', () => {
  it('asks to unlock before undoing a show entry on a running show in production', async () => {
    desk.running = true
    desk.lockRequested = true
    const { result } = renderHook(() => useHistoryMove())
    await act(async () => {
      void result.current.move('undo', { entryId: 'e-1' })
    })
    expect(desk.sent).toEqual([])
  })

  it('undoes at once on a running show that is not in production', async () => {
    desk.running = true
    desk.lockRequested = true
    desk.inProduction = false
    const { result } = renderHook(() => useHistoryMove())
    await act(async () => {
      await result.current.move('undo', { entryId: 'e-1' })
    })
    expect(moves()).toEqual(['undo e-1'])
  })
})

describe('Undo with changes not saved', () => {
  const change = (over: Partial<QueuedSave<unknown>> = {}): QueuedSave<unknown> => ({
    send: () => new Promise(() => {}),
    onSaved: vi.fn(),
    onRefused: vi.fn(),
    onDropped: vi.fn(),
    undoSaved: vi.fn(async () => {}),
    stateOf: async () => 'UNSAVED',
    ...over,
  })

  it('takes the newest of them, and asks the history nothing', async () => {
    const { result } = renderHook(() => useHistoryMove())
    const waiting = change()
    saveQueue.add(change())
    saveQueue.add(waiting)
    await act(async () => void (await result.current.undo()))
    expect(waiting.onDropped).toHaveBeenCalledWith('undone')
    expect(desk.sent).toEqual([])
  })

  it('goes to the history with none, and redoes behind those there are', async () => {
    const { result } = renderHook(() => useHistoryMove())
    await act(async () => void (await result.current.undo()))
    expect(desk.sent.map((arg) => arg.direction)).toEqual(['undo'])

    let answer!: () => void
    saveQueue.add(change({ send: () => new Promise((resolve) => (answer = () => resolve({ kind: 'saved', answer: null }))) }))
    let redone: Promise<unknown> | undefined
    act(() => void (redone = result.current.redo()))
    expect(desk.sent).toHaveLength(1)
    await act(async () => {
      answer()
      await redone
    })
    expect(desk.sent.map((arg) => arg.direction)).toEqual(['undo', 'redo'])
  })

  it('says it did not run while the desk is not answering', async () => {
    const { result } = renderHook(() => useHistoryMove())
    saveQueue.setOnline(false)
    await act(async () => void (await result.current.undo()))
    expect(desk.sent).toEqual([])
    expect(toasts.last?.message).toBe('Not undone: the desk is not answering.')
  })

  it('says why it did not run while the window asks about what it holds, redo as redo', async () => {
    vi.useFakeTimers()
    try {
      const { result } = renderHook(() => useHistoryMove())
      saveQueue.setOnline(false)
      saveQueue.add(change(), true)
      await act(() => vi.advanceTimersByTimeAsync(11_000))
      await act(async () => void (await result.current.redo()))
      expect(toasts.last?.message).toBe('Not redone: the desk is not answering.')
      saveQueue.setOnline(true)
      await act(() => vi.advanceTimersByTimeAsync(0))
      expect(saveQueue.getSnapshot().phase).toBe('ask')
      await act(async () => void (await result.current.redo()))
      expect(toasts.last?.message).toBe('Not redone: choose Save now or Discard first.')
    } finally {
      vi.useRealTimers()
    }
  })

  it('says to answer the window’s question before undoing a change the desk may have', async () => {
    vi.useFakeTimers()
    try {
      const { result } = renderHook(() => useHistoryMove())
      const held = change({ stateOf: async () => 'UNKNOWN' })
      saveQueue.add(held)
      await act(() => vi.advanceTimersByTimeAsync(6_000))
      expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'ask', unsure: true })
      await act(async () => void (await result.current.undo()))
      expect(toasts.last?.message).toBe('Not undone: choose Save now or Discard first.')
      expect(desk.sent).toEqual([])
      expect(held.onDropped).not.toHaveBeenCalled()
      expect(saveQueue.getSnapshot().count).toBe(1)
    } finally {
      vi.useRealTimers()
    }
  })

  it('waits five seconds for the desk to answer one, then lets the saves behind it go on', async () => {
    vi.useFakeTimers()
    const moved = vi.fn()
    const stop = onHistoryMoved(moved)
    try {
      let land = () => {}
      desk.slow = (answer) => (land = answer)
      const { result } = renderHook(() => useHistoryMove())
      act(() => void result.current.move('undo', { entryId: 'e-1' }))
      act(() => void result.current.undo())
      const behind = vi.fn(async () => ({ kind: 'saved' as const, answer: null }))
      saveQueue.add(change({ send: behind }))
      await act(() => vi.advanceTimersByTimeAsync(5_000))
      expect(toasts.last?.message).toContain('has not answered the undo')
      expect(behind).not.toHaveBeenCalled()
      await act(() => vi.advanceTimersByTimeAsync(2_000))
      expect(behind).toHaveBeenCalled()
      expect(moved).not.toHaveBeenCalled()
      await act(async () => land())
      expect(moved).toHaveBeenCalledWith(1)
    } finally {
      stop()
      vi.useRealTimers()
    }
  })
})
