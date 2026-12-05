import { InternalApiConnection, InternalEventType } from './internalApi'
import { Subscription } from './subscription'
import { createWsSubscribable } from './wsSubscriptionFactory'
import { sendGesture } from './wsGesture'

/**
 * The desk's **check**, one light at a time (phone-views plan §3; lighting7
 * `plugins/CheckSocket.kt` is the wire contract). The desk holds one check, so every window and
 * every phone reads the same state.
 *
 * - `check.state` `{check}` — the whole state with its reasons, to every socket on every change and
 *   on connect.
 * - `check.level` `{level}` — the level strip's drag, 0–255, at frame rate.
 *
 * The commands (start, step, *Alone*, end) are REST: `store/check.ts`.
 */
export type CheckReason = 'PARKED' | 'BLIND'

export interface CheckState {
  projectId: number | null
  active: boolean
  order: string
  /** The patches' keys in step order, kept across an *End*. */
  list: string[]
  /** The key that is up; null for a check started and not yet stepped. */
  current: string | null
  /** The dimmer level of the fixture up, 0–255. */
  level: number
  alone: boolean
  startedBy: string | null
  reasons: CheckReason[]
}

export const CHECK_FULL = 255

export const NO_CHECK: CheckState = {
  projectId: null,
  active: false,
  order: 'BAR',
  list: [],
  current: null,
  level: CHECK_FULL,
  alone: true,
  startedBy: null,
  reasons: [],
}

const REASONS: readonly CheckReason[] = ['PARKED', 'BLIND']

/** A check as `check.state` or a REST door sends it, a field that is not what it should be read as the field's default. */
export function parseCheckState(raw: unknown): CheckState {
  if (raw == null || typeof raw !== 'object') return NO_CHECK
  const r = raw as Record<string, unknown>
  return {
    projectId: typeof r.projectId === 'number' ? r.projectId : null,
    active: r.active === true,
    order: typeof r.order === 'string' ? r.order : 'BAR',
    list: Array.isArray(r.list) ? r.list.filter((k): k is string => typeof k === 'string') : [],
    current: typeof r.current === 'string' ? r.current : null,
    level: typeof r.level === 'number' ? r.level : CHECK_FULL,
    alone: typeof r.alone === 'boolean' ? r.alone : true,
    startedBy: typeof r.startedBy === 'string' ? r.startedBy : null,
    reasons: Array.isArray(r.reasons)
      ? r.reasons.filter((x): x is CheckReason => REASONS.includes(x as CheckReason))
      : [],
  }
}

export interface CheckWsApi {
  /** The state on every change; a late subscriber gets the last frame at once. */
  subscribe(fn: (state: CheckState) => void): Subscription
  /** The last frame, or [NO_CHECK] before the first. */
  get(): CheckState
  /** How many frames have arrived, so a REST answer can tell whether a frame overtook it. */
  frames(): number
  /** Take a REST door's answer as the state, until the next frame. */
  offer(state: CheckState): void
  /** Set the check's level, 0–255. Toasts when the desk is unreachable. */
  setLevel(level: number): void
}

export function createCheckWsApi(conn: InternalApiConnection): CheckWsApi {
  const state = createWsSubscribable<CheckState>()
  let last: CheckState = NO_CHECK
  let seen = false
  let frames = 0

  conn.subscribe((evType, _ev, frame) => {
    if (evType !== InternalEventType.message) return
    const message = frame as { type?: string; check?: unknown } | null
    if (message?.type !== 'check.state') return
    last = parseCheckState(message.check)
    seen = true
    frames++
    state.notify(last)
  })

  return {
    subscribe: (fn) => {
      const sub = state.api.subscribe(fn)
      if (seen) fn(last)
      return sub
    },
    get: () => last,
    frames: () => frames,
    offer: (next) => {
      last = next
      seen = true
      state.notify(last)
    },
    setLevel: (level) => {
      sendGesture(conn, { type: 'check.level', level })
    },
  }
}
