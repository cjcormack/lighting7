// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, render, screen } from '@testing-library/react'
import { runningTickers, useSecondTick } from './secondTicker'

function Reader({ id }: { id: string }) {
  return <span data-testid={id}>{useSecondTick()}</span>
}

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe('useSecondTick', () => {
  it('runs one timer however many read it, and stops it when the last goes', () => {
    vi.useFakeTimers()
    vi.setSystemTime(10_000)
    const { unmount } = render(
      <>
        <Reader id="a" />
        <Reader id="b" />
        <Reader id="c" />
      </>,
    )
    expect(runningTickers()).toBe(1)
    act(() => vi.advanceTimersByTime(2_000))
    expect(screen.getByTestId('a')).toHaveTextContent('12000')
    expect(screen.getByTestId('c')).toHaveTextContent('12000')
    unmount()
    expect(runningTickers()).toBe(0)
  })
})
