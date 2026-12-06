// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, render, renderHook, waitFor } from '@testing-library/react'

vi.mock('@/store/projects', () => ({ useCurrentProjectQuery: () => ({ data: { id: 1 } }) }))
vi.mock('./busking/RunningStrip', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./busking/RunningStrip')>()),
  RunningStrip: () => (
    <div data-running-strip>
      <div data-running-stack="7" />
    </div>
  ),
}))

import {
  requestRunningReveal,
  resetRunningPanel,
  RUNNING_REVEAL_MS,
  useRunningRevealRequest,
} from '@/lib/runningPanel'
import { RunningOverviewPanel } from './RunningOverviewPanel'

afterEach(() => {
  cleanup()
  resetRunningPanel()
})

describe('the Running overview panel', () => {
  it('scrolls to the card a cue pad’s line asked for, and spends the request', () => {
    const scroll = vi.fn()
    Element.prototype.scrollIntoView = scroll
    const request = renderHook(() => useRunningRevealRequest())
    const { container } = render(<RunningOverviewPanel isVisible />)
    act(() => {
      requestRunningReveal(7)
    })
    expect(scroll).toHaveBeenCalledTimes(1)
    expect(scroll.mock.contexts[0]).toBe(container.querySelector('[data-running-stack="7"]'))
    expect(request.result.current).toBeNull()
  })

  it('waits for a card that is not drawn yet, and spends the request only once it is', async () => {
    const scroll = vi.fn()
    Element.prototype.scrollIntoView = scroll
    const request = renderHook(() => useRunningRevealRequest())
    const { container } = render(<RunningOverviewPanel isVisible />)
    act(() => {
      requestRunningReveal(9)
    })
    expect(scroll).not.toHaveBeenCalled()
    expect(request.result.current?.stackId).toBe(9)
    const card = document.createElement('div')
    card.setAttribute('data-running-stack', '9')
    container.querySelector('[data-running-strip]')!.appendChild(card)
    await waitFor(() => expect(request.result.current).toBeNull())
    expect(scroll.mock.contexts).toEqual([card])
  })

  it('lets a request lapse when its card never appears', () => {
    vi.useFakeTimers()
    try {
      Element.prototype.scrollIntoView = vi.fn()
      const request = renderHook(() => useRunningRevealRequest())
      render(<RunningOverviewPanel isVisible />)
      act(() => {
        requestRunningReveal(9)
      })
      act(() => {
        vi.advanceTimersByTime(RUNNING_REVEAL_MS)
      })
      expect(request.result.current).toBeNull()
    } finally {
      vi.useRealTimers()
    }
  })
})
