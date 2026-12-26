// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { afterPaint } from './afterPaint'

let visibility: DocumentVisibilityState
let frames: FrameRequestCallback[]

beforeEach(() => {
  visibility = 'visible'
  frames = []
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
  vi.spyOn(document, 'visibilityState', 'get').mockImplementation(() => visibility)
  vi.stubGlobal('requestAnimationFrame', (run: FrameRequestCallback) => frames.push(run))
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

function waiting() {
  const done = vi.fn()
  void afterPaint().then(done)
  return done
}

it('waits for the frame to be painted', async () => {
  const done = waiting()
  await vi.advanceTimersByTimeAsync(50)
  expect(done).not.toHaveBeenCalled()
  frames.forEach((run) => run(0))
  await vi.advanceTimersByTimeAsync(0)
  expect(done).toHaveBeenCalled()
})

it('waits 100 ms at most where a visible page draws no frame', async () => {
  const done = waiting()
  await vi.advanceTimersByTimeAsync(100)
  expect(done).toHaveBeenCalled()
})

it('waits for no frame or timer on a hidden page', async () => {
  visibility = 'hidden'
  const done = waiting()
  await Promise.resolve()
  expect(done).toHaveBeenCalled()
  expect(vi.getTimerCount()).toBe(0)
})

it('goes on at once when the page is hidden while it waits, and stops listening', async () => {
  const removed = vi.spyOn(document, 'removeEventListener')
  const done = waiting()
  visibility = 'hidden'
  document.dispatchEvent(new Event('visibilitychange'))
  await Promise.resolve()
  expect(done).toHaveBeenCalled()
  expect(vi.getTimerCount()).toBe(0)
  expect(removed).toHaveBeenCalledWith('visibilitychange', expect.any(Function))
})
