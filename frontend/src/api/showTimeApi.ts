import { InternalApiConnection, InternalEventType } from './internalApi'
import { Subscription } from './subscription'
import { createWsSubscribable } from './wsSubscriptionFactory'

/**
 * **Show time** as the desk keeps it (lighting7 show-time plan D15; `plugins/ShowTimeSocket.kt` is
 * the wire contract). The desk owns the clock and this side draws it.
 *
 * - `showTime.state` `{projectId, running, runId?, recorded, nextRecorded, kind?, phase?, actLabel?,
 *   sceneLabel?, targetLabel?, elapsedMs?, remainingMs?, totalMs?, curtainAt?, intervalLengthMs?, cameDown?}` — a `StateFlow`: the connect
 *   snapshot and a whole frame on every change of phase, never for time alone. `elapsedMs` and
 *   `remainingMs` are true at send, so they are anchored to this browser's clock on receipt, as
 *   `moveInDark.state`'s `remainingMs` is, and a browser with a wrong clock still counts right.
 * - `showRuns.changed` `{projectId}` — a run was written, changed or deleted; refetch the runs.
 *
 * There is no inbound frame: the panel's writes are REST.
 */
export type ShowPhase = 'PRE_SHOW' | 'ACT' | 'INTERVAL' | 'DOWN'

export type ShowRunKind = 'TECH' | 'DRESS' | 'PREVIEW' | 'PERFORMANCE' | 'OTHER'

export type ShowRunEnd = 'DOWN' | 'STOPPED'

export type ShowRunMarkKind = 'PHASE' | 'SCENE' | 'STOP'

export interface ShowTimeState {
  projectId: number | null
  /** Whether the show is running, with a phase open or between phases. */
  running: boolean
  /** The held run's uuid while it has a stored row. */
  runId: string | null
  /** Whether the held run is recorded; with none held, as [nextRecorded]. */
  recorded: boolean
  /** Whether the next run this show day opens is recorded. */
  nextRecorded: boolean
  /** Null while the desk holds no run. */
  kind: ShowRunKind | null
  /** Null while the show is stopped, and while it runs between phases. */
  phase: ShowPhase | null
  actLabel: string | null
  sceneLabel: string | null
  /** The act a countdown counts to, or, running between phases, the act *Start act now* opens. */
  targetLabel: string | null
  /** When the phase began, on this browser's clock. */
  phaseStartedAtMs: number | null
  /** When a countdown reaches zero, on this browser's clock. */
  endsAtMs: number | null
  /** The running time at Down. */
  totalMs: number | null
  curtainAt: string | null
  intervalLengthMs: number | null
  /** Whether the held run ended at Down: *Not recorded* is then the next Start's, its type PATCH's. */
  cameDown: boolean
}

export const SHOW_STOPPED: ShowTimeState = {
  projectId: null,
  running: false,
  runId: null,
  recorded: true,
  nextRecorded: true,
  kind: null,
  phase: null,
  actLabel: null,
  sceneLabel: null,
  targetLabel: null,
  phaseStartedAtMs: null,
  endsAtMs: null,
  totalMs: null,
  curtainAt: null,
  intervalLengthMs: null,
  cameDown: false,
}

const PHASES: readonly ShowPhase[] = ['PRE_SHOW', 'ACT', 'INTERVAL', 'DOWN']
const KINDS: readonly ShowRunKind[] = ['TECH', 'DRESS', 'PREVIEW', 'PERFORMANCE', 'OTHER']

const str = (v: unknown): string | null => (typeof v === 'string' ? v : null)
const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)

/** A `showTime.state` frame (or `GET show-time`'s `clock`), received at [receivedAtMs]. */
export function parseShowTimeFrame(raw: unknown, receivedAtMs: number = Date.now()): ShowTimeState {
  if (raw == null || typeof raw !== 'object') return SHOW_STOPPED
  const r = raw as Record<string, unknown>
  const elapsed = num(r.elapsedMs)
  const remaining = num(r.remainingMs)
  return {
    projectId: num(r.projectId),
    running: r.running === true,
    runId: str(r.runId),
    recorded: r.recorded !== false,
    nextRecorded: r.nextRecorded !== false,
    kind: KINDS.includes(r.kind as ShowRunKind) ? (r.kind as ShowRunKind) : null,
    phase: PHASES.includes(r.phase as ShowPhase) ? (r.phase as ShowPhase) : null,
    actLabel: str(r.actLabel),
    sceneLabel: str(r.sceneLabel),
    targetLabel: str(r.targetLabel),
    phaseStartedAtMs: elapsed == null ? null : receivedAtMs - elapsed,
    endsAtMs: remaining == null ? null : receivedAtMs + remaining,
    totalMs: num(r.totalMs),
    curtainAt: str(r.curtainAt),
    intervalLengthMs: num(r.intervalLengthMs),
    cameDown: r.cameDown === true,
  }
}

/** A run's timed stretch: a phase, a scene inside an act, or a stop (a gap). */
export interface ShowRunMark {
  uuid: string
  kind: ShowRunMarkKind
  phase?: ShowPhase | null
  bookmarkUuid?: string | null
  label?: string | null
  title?: string | null
  cueNumber?: string | null
  startedAt: string
  endedAt?: string | null
}

/** `GET …/show-runs/{uuid}`. */
export interface ShowRun {
  uuid: string
  kind: ShowRunKind
  startedAt: string
  endedAt?: string | null
  endedBy?: ShowRunEnd | null
  curtainAt?: string | null
  intervalLengthMs?: number | null
  showReport?: string | null
  marks: ShowRunMark[]
}

/** `GET/PUT …/show-settings`: a local 24-hour `HH:mm` and a length, each null when unset. */
export interface ShowSettings {
  curtainTime: string | null
  intervalLengthMs: number | null
}

/** An act's first entry in one stack: where the stack draws its divider. */
export interface ShowTimeActBoundary {
  stackId: number
  firstActEntryId: number
  title: string
  label?: string | null
  bookmarkUuid?: string | null
}

/** `GET …/show-time`, less its clock, which the socket keeps. */
export interface ShowTimeMap {
  acts: ShowTimeActBoundary[]
  down: { stackId: number; entryId: number } | null
}

export interface ShowTimeWsApi {
  /** Every change; a late subscriber gets the last frame at once. */
  subscribe(fn: (state: ShowTimeState) => void): Subscription
  /** The last frame, or [SHOW_STOPPED] before the first. */
  get(): ShowTimeState
  /** `showRuns.changed`, with the show it was for. */
  subscribeRunsChanged(fn: (projectId: number) => void): Subscription
}

export function createShowTimeWsApi(conn: InternalApiConnection): ShowTimeWsApi {
  const state = createWsSubscribable<ShowTimeState>()
  const runs = createWsSubscribable<number>()
  let last: ShowTimeState = SHOW_STOPPED
  let seen = false

  conn.subscribe((evType, _ev, frame) => {
    if (evType !== InternalEventType.message) return
    const message = frame as { type?: string; projectId?: unknown } | null
    if (message?.type === 'showTime.state') {
      last = parseShowTimeFrame(message)
      seen = true
      state.notify(last)
    } else if (message?.type === 'showRuns.changed' && typeof message.projectId === 'number') {
      runs.notify(message.projectId)
    }
  })

  return {
    subscribe: (fn) => {
      const sub = state.api.subscribe(fn)
      if (seen) fn(last)
      return sub
    },
    get: () => last,
    subscribeRunsChanged: (fn) => runs.api.subscribe(fn),
  }
}
