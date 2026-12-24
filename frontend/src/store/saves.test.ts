// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { Status } from '@/api/statusApi'
import { saveQueue, type QueuedSave } from '@/lib/saveQueue'

const status = vi.hoisted(() => ({ fn: null as null | ((status: unknown) => void) }))
vi.mock('@/api/lightingApi', async (original) => {
  const actual = await original<typeof import('@/api/lightingApi')>()
  return { lightingApi: { ...actual.lightingApi, status: { ...actual.lightingApi.status, subscribe: (fn: (status: unknown) => void) => ((status.fn = fn), { unsubscribe: () => {} }) } } }
})
await import('./saves')

const change: QueuedSave<unknown> = {
  send: () => new Promise(() => {}),
  onSaved: () => {},
  onRefused: () => {},
  onDropped: () => {},
  undoSaved: async () => {},
  stateOf: async () => 'UNSAVED',
}
const closing = () => {
  const event = new Event('beforeunload', { cancelable: true })
  window.dispatchEvent(event)
  return event.defaultPrevented
}

describe('this window’s queue and the desk', () => {
  it('stops with the connection, but not for the page’s first one still to open', () => {
    status.fn!(Status.CLOSED)
    expect(saveQueue.getSnapshot().phase).toBe('idle')
    status.fn!(Status.OPEN)
    status.fn!(Status.CLOSED)
    expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'stopped', paused: true })
    status.fn!(Status.OPEN)
    expect(saveQueue.getSnapshot().phase).toBe('idle')
  })

  it('asks before the window closes on a change not saved, and not otherwise', () => {
    expect(closing()).toBe(false)
    saveQueue.add(change)
    expect(closing()).toBe(true)
  })
})
