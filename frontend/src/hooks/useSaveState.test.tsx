// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react'
import { beforeEach, expect, it, vi } from 'vitest'
import type { SaveState } from '@/lib/saveQueue'

const queue = vi.hoisted(() => ({ state: null as unknown, listeners: new Set<() => void>() }))
vi.mock('@/lib/saveQueue', async (original) => ({
  ...(await original<typeof import('@/lib/saveQueue')>()),
  saveQueue: {
    subscribe: (fn: () => void) => {
      queue.listeners.add(fn)
      return () => queue.listeners.delete(fn)
    },
    getSnapshot: () => queue.state,
  },
}))

import { useAnyUnsaved, useSavesKeepUp, useSavesPaused } from './useSaveState'

const IDLE: SaveState = { phase: 'idle', count: 0, paused: false }
const now = (state: Partial<SaveState>) =>
  act(() => {
    queue.state = { ...IDLE, ...state }
    for (const fn of queue.listeners) fn()
  })

beforeEach(() => {
  queue.state = IDLE
  queue.listeners.clear()
})

it('a view hears its own answer change, and not each edit saving', () => {
  let draws = 0
  const { result } = renderHook(() => {
    draws++
    return { paused: useSavesPaused(), keepUp: useSavesKeepUp() }
  })
  now({ phase: 'saving', count: 1 })
  now({ phase: 'saving', count: 2 })
  now({})
  expect(draws).toBe(1)

  now({ phase: 'behind', count: 2 })
  expect(result.current).toEqual({ paused: null, keepUp: false })
  now({ phase: 'full', count: 20, paused: true })
  expect(result.current.paused).toMatch(/20/)
  expect(draws).toBe(3)
})

it('Undo hears the first unsaved change and the last one saved', () => {
  let draws = 0
  const { result } = renderHook(() => {
    draws++
    return useAnyUnsaved()
  })
  now({ phase: 'saving', count: 1 })
  now({ phase: 'saving', count: 2 })
  expect(result.current).toBe(true)
  now({})
  expect(result.current).toBe(false)
  expect(draws).toBe(3)
})
