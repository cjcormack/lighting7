// @vitest-environment jsdom
import { act, fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { saveQueue, type QueuedSave } from '@/lib/saveQueue'
import { SaveBanner, WindowSaveBanner } from './SaveBanner'

/** A change the desk never answers. */
const change = (more: Partial<QueuedSave<unknown>> = {}): QueuedSave<unknown> => ({
  send: () => new Promise(() => {}),
  onSaved: vi.fn(),
  onRefused: vi.fn(),
  onDropped: vi.fn(),
  undoSaved: vi.fn(),
  stateOf: async () => 'UNSAVED',
  ...more,
})
const words = () => document.querySelector('[data-save-state]')?.textContent ?? null
const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms))

beforeEach(() => {
  vi.useFakeTimers()
  return () => vi.useRealTimers()
})

describe('what a view says of changes not saved', () => {
  it('says nothing for a second, then counts them, then says the desk has stopped', async () => {
    render(<SaveBanner />)
    act(() => void [saveQueue.add(change()), saveQueue.add(change()), saveQueue.add(change())])
    expect(words()).toBeNull()
    await pass(1_000)
    expect(words()).toBe('Saving 3 changes')
    await pass(4_000)
    expect(screen.getByRole('alert')).toHaveTextContent('3 changes not saved. The desk is not answering.')
  })

  it('asks after a gap of more than ten seconds, and discards what it is told to', async () => {
    render(<SaveBanner />)
    act(() => saveQueue.setOnline(false))
    const held = change()
    act(() => void saveQueue.add(held, true))
    await pass(10_100)
    act(() => saveQueue.setOnline(true))
    await pass(10)
    expect(screen.getByRole('alert')).toHaveTextContent('1 change not saved')
    expect(screen.getByRole('button', { name: 'Save now' })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Discard' }))
    expect(held.onDropped).toHaveBeenCalledWith('discarded')
    expect(words()).toBeNull()
  })

  it('says only that one may not be saved, where the desk may have it', async () => {
    render(<SaveBanner />)
    act(() => void saveQueue.add(change({ stateOf: async () => 'UNKNOWN' })))
    await pass(6_000)
    expect(screen.getByRole('alert')).toHaveTextContent('1 change may not be saved')
    expect(screen.getByRole('button', { name: 'Save now' })).toBeInTheDocument()
  })

  it('goes with the operator to another view, and is said once where the view says it itself', async () => {
    const view = render(<><WindowSaveBanner /><SaveBanner /></>)
    act(() => void saveQueue.add(change()))
    await pass(1_000)
    expect(document.querySelectorAll('[data-save-state]')).toHaveLength(1)
    view.rerender(<WindowSaveBanner />)
    expect(words()).toBe('Saving 1 change')
  })
})
