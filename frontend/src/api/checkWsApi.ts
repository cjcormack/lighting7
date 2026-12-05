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
 * - `check.nudge` `{projectId, key, pan, tilt, locatePan, locateTilt}` — the pad's drag: the fixture up's
 *   whole offset off the locate the drag was drawn from, at frame rate. The desk ignores one whose
 *   project or fixture is no longer up, or whose locate has since moved.
 *
 * The commands (start, step, jump, mark, order, *Alone*, end, *New check*) are REST: `store/check.ts`.
 */

/** Why the fixture up does not show, widest first: the card names the first. */
export type CheckReason = 'VENUE_HOLD' | 'RIG_SAFE' | 'BLACKOUT' | 'GRAND_MASTER' | 'BLIND' | 'PARKED'

/** How the list is ordered: along the bars, by address, a group's member order, or the selection. */
export type CheckOrder = 'BAR' | 'ADDRESS' | 'GROUP' | 'SELECTION'

export type CheckMark = 'OK'

/** The pad's nudge of the fixture up, in coarse DMX steps off its locate (a fine step is 1/256). */
export interface CheckNudge {
  pan: number
  tilt: number
}

/** One axis of the pad's unit, in coarse DMX steps: where Locate puts it, its range and its centre. */
export interface CheckAxis {
  locate: number
  min: number
  max: number
  centre: number
}

/** The unit the pad aims on the fixture up: its own pan and tilt, else its first head's. */
export interface CheckPad {
  pan: CheckAxis
  tilt: CheckAxis
}

export interface CheckState {
  projectId: number | null
  active: boolean
  order: CheckOrder
  /** The group whose member order the list is in, for `GROUP`. */
  group: string | null
  /** The patches' keys in step order, kept across an *End*. */
  list: string[]
  /** The fixtures the order named that Locate can bring nothing up on: listed, never stepped to. */
  apart: string[]
  /** The key that is up; null for a check started and not yet stepped. */
  current: string | null
  /** The dimmer level of the fixture up, 0–255. */
  level: number
  alone: boolean
  startedBy: string | null
  /** The fixtures marked, by key; kept across an *End* until *New check*. */
  marks: Record<string, CheckMark>
  reasons: CheckReason[]
  /** The pad's nudge of the fixture up; null when it has none. */
  nudge: CheckNudge | null
  /** The pad's unit on the fixture up; null when nothing is up or it does not pan and tilt. */
  pad: CheckPad | null
}

export const CHECK_FULL = 255

export const NO_CHECK: CheckState = {
  projectId: null,
  active: false,
  order: 'BAR',
  group: null,
  list: [],
  apart: [],
  current: null,
  level: CHECK_FULL,
  alone: true,
  startedBy: null,
  marks: {},
  reasons: [],
  nudge: null,
  pad: null,
}

const REASONS: readonly CheckReason[] = ['VENUE_HOLD', 'RIG_SAFE', 'BLACKOUT', 'GRAND_MASTER', 'BLIND', 'PARKED']
const ORDERS: readonly CheckOrder[] = ['BAR', 'ADDRESS', 'GROUP', 'SELECTION']

const keysOf = (raw: unknown): string[] => (Array.isArray(raw) ? raw.filter((k): k is string => typeof k === 'string') : [])

function marksOf(raw: unknown): Record<string, CheckMark> {
  if (raw == null || typeof raw !== 'object' || Array.isArray(raw)) return {}
  return Object.fromEntries(Object.entries(raw).filter(([, mark]) => mark === 'OK')) as Record<string, CheckMark>
}

const finite = (raw: unknown): raw is number => typeof raw === 'number' && Number.isFinite(raw)

function nudgeOf(raw: unknown): CheckNudge | null {
  if (raw == null || typeof raw !== 'object') return null
  const r = raw as Record<string, unknown>
  return finite(r.pan) && finite(r.tilt) ? { pan: r.pan, tilt: r.tilt } : null
}

function axisOf(raw: unknown): CheckAxis | null {
  if (raw == null || typeof raw !== 'object') return null
  const r = raw as Record<string, unknown>
  if (!finite(r.locate) || !finite(r.min) || !finite(r.max) || !finite(r.centre) || r.max < r.min) return null
  return { locate: r.locate, min: r.min, max: r.max, centre: r.centre }
}

function padOf(raw: unknown): CheckPad | null {
  if (raw == null || typeof raw !== 'object') return null
  const r = raw as Record<string, unknown>
  const pan = axisOf(r.pan)
  const tilt = axisOf(r.tilt)
  return pan != null && tilt != null ? { pan, tilt } : null
}

/** A check as `check.state` or a REST door sends it, a field that is not what it should be read as the field's default. */
export function parseCheckState(raw: unknown): CheckState {
  if (raw == null || typeof raw !== 'object') return NO_CHECK
  const r = raw as Record<string, unknown>
  return {
    projectId: typeof r.projectId === 'number' ? r.projectId : null,
    active: r.active === true,
    order: ORDERS.includes(r.order as CheckOrder) ? (r.order as CheckOrder) : 'BAR',
    group: typeof r.group === 'string' ? r.group : null,
    list: keysOf(r.list),
    apart: keysOf(r.apart),
    current: typeof r.current === 'string' ? r.current : null,
    level: typeof r.level === 'number' ? r.level : CHECK_FULL,
    alone: typeof r.alone === 'boolean' ? r.alone : true,
    startedBy: typeof r.startedBy === 'string' ? r.startedBy : null,
    marks: marksOf(r.marks),
    reasons: Array.isArray(r.reasons)
      ? r.reasons.filter((x): x is CheckReason => REASONS.includes(x as CheckReason))
      : [],
    nudge: nudgeOf(r.nudge),
    pad: padOf(r.pad),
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
  /**
   * Nudge [key], the fixture up, by the drag's whole offset off [locate], the pad's locate the drag was
   * drawn from. Toasts when the desk is unreachable.
   */
  setNudge(projectId: number, key: string, nudge: CheckNudge, locate: CheckNudge): void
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
    setNudge: (projectId, key, nudge, locate) => {
      sendGesture(conn, {
        type: 'check.nudge',
        projectId,
        key,
        pan: nudge.pan,
        tilt: nudge.tilt,
        locatePan: locate.pan,
        locateTilt: locate.tilt,
      })
    },
  }
}
