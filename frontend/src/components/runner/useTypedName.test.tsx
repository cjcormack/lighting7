// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { TYPED_NAME_PAUSE_MS, useTypedName } from './useTypedName'

beforeEach(() => void vi.useFakeTimers())
afterEach(() => void vi.useRealTimers())

function mount() {
  const save = vi.fn()
  const view = renderHook(({ stored }) => useTypedName(stored, save), { initialProps: { stored: 'Interval' } })
  return { ...view, save, type: (text: string) => act(() => view.result.current.change(text)) }
}

describe('useTypedName', () => {
  it('saves once the typing pauses, the saves of one bout of typing under one gesture', () => {
    const { save, type } = mount()
    type('Act')
    type('Act br')
    act(() => void vi.advanceTimersByTime(TYPED_NAME_PAUSE_MS))
    type('Act break')
    act(() => void vi.advanceTimersByTime(TYPED_NAME_PAUSE_MS))
    expect(save.mock.calls.map(([name]) => name)).toEqual(['Act br', 'Act break'])
    expect(save.mock.calls[1][1]).toBe(save.mock.calls[0][1])
    act(() => void vi.advanceTimersByTime(5_000))
    type('Act breaks')
    act(() => void vi.advanceTimersByTime(TYPED_NAME_PAUSE_MS))
    expect(save.mock.calls[2][1]).not.toBe(save.mock.calls[0][1])
  })

  it('saves what was typed as the field goes', () => {
    const { save, type, unmount } = mount()
    type('Act break')
    unmount()
    expect(save).toHaveBeenCalledExactlyOnceWith('Act break', expect.any(String))
  })

  it('saves nothing for a blank, or for a name that goes with what it names', () => {
    const { save, type, result, unmount } = mount()
    type(' ')
    act(() => void vi.advanceTimersByTime(TYPED_NAME_PAUSE_MS))
    type('Act break')
    act(() => result.current.forget())
    unmount()
    expect(save).not.toHaveBeenCalled()
  })

  it('shows a name stored elsewhere, but not over what is being typed', () => {
    const { type, result, rerender } = mount()
    rerender({ stored: 'Pause' })
    expect(result.current.text).toBe('Pause')
    type('Act break')
    rerender({ stored: 'Tea' })
    expect(result.current.text).toBe('Act break')
  })
})
