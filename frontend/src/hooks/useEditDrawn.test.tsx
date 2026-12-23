// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, renderHook } from '@testing-library/react'

const recordEditDrawn = vi.hoisted(() => vi.fn())
vi.mock('../lib/sentryMetrics', () => ({ recordEditDrawn }))

import { EDIT_DRAWN_LIMIT_MS, useEditDrawn } from './useEditDrawn'

interface Shown {
  a: number
  b: number
}

const paint = () => act(() => vi.advanceTimersByTimeAsync(20))

function mount(initial: Shown = { a: 1, b: 1 }) {
  return renderHook(({ shown }) => useEditDrawn<Shown>('timeline', shown), { initialProps: { shown: initial } })
}

/** Runs [work] inside an input event that happened [ago] ms before it was handled. */
function gesture(ago: number, work: () => void) {
  const event = new Event('click')
  Object.defineProperty(event, 'timeStamp', { value: performance.now() - ago })
  const target = new EventTarget()
  target.addEventListener('click', () => {
    vi.stubGlobal('event', event)
    work()
    vi.stubGlobal('event', undefined)
  })
  target.dispatchEvent(event)
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.advanceTimersByTime(1000)
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
  recordEditDrawn.mockClear()
})

describe('useEditDrawn', () => {
  it('times a gesture from its input event to the paint that shows its result, once', async () => {
    const { result, rerender } = mount()
    gesture(40, () => result.current((now, was) => now.a !== was.a))
    await act(() => vi.advanceTimersByTimeAsync(300))
    rerender({ shown: { a: 1, b: 2 } })
    await paint()
    expect(recordEditDrawn).not.toHaveBeenCalled()

    rerender({ shown: { a: 2, b: 2 } })
    await paint()
    expect(recordEditDrawn).toHaveBeenCalledTimes(1)
    const [view, ms] = recordEditDrawn.mock.calls[0] as [string, number]
    expect(view).toBe('timeline')
    expect(ms).toBeGreaterThanOrEqual(360)
    expect(ms).toBeLessThan(420)

    rerender({ shown: { a: 3, b: 2 } })
    await paint()
    expect(recordEditDrawn).toHaveBeenCalledTimes(1)
  })

  it('counts a gesture that edits several records once, when the last of them is drawn', async () => {
    const { result, rerender } = mount()
    gesture(0, () => {
      result.current((now, was) => now.a !== was.a)
      result.current((now, was) => now.b !== was.b)
    })
    rerender({ shown: { a: 2, b: 1 } })
    await paint()
    expect(recordEditDrawn).not.toHaveBeenCalled()
    rerender({ shown: { a: 2, b: 2 } })
    await paint()
    expect(recordEditDrawn).toHaveBeenCalledTimes(1)
  })

  it('forgets a refused edit, and one the page never drew in time', async () => {
    const { result, rerender } = mount()
    let forget = () => {}
    gesture(0, () => (forget = result.current((now, was) => now.a !== was.a)))
    forget()
    rerender({ shown: { a: 2, b: 1 } })
    await paint()

    gesture(0, () => result.current((now, was) => now.a !== was.a))
    await act(() => vi.advanceTimersByTimeAsync(EDIT_DRAWN_LIMIT_MS + 1))
    rerender({ shown: { a: 3, b: 1 } })
    await paint()
    expect(recordEditDrawn).not.toHaveBeenCalled()
  })

  it('sends nothing while the page is hidden', async () => {
    const { result, rerender } = mount()
    const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden')
    gesture(0, () => result.current((now, was) => now.a !== was.a))
    rerender({ shown: { a: 2, b: 1 } })
    await paint()
    expect(recordEditDrawn).not.toHaveBeenCalled()
    visibility.mockRestore()
  })
})
