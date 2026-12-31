import type { CueTarget, TransitionKind, TransitionLane } from '@/api/cuesApi'
import type { TransitionLaneEdit } from '@/api/stackTimelineApi'
import type { CueTransition, TransitionChange, TransitionRow, TransitionSource, TransitionTimes } from '@/api/transitionApi'
import { ease, type EasingCurve } from '@/lib/easing'
import { parseFollowDelay } from '@/lib/cueUtils'
import type { LaneRow } from './rows'
import { endOf, spanOf } from './transition'

/** Editing a cue's transition: what a gesture writes on its lanes, and the desk's read drawn with those lanes until it answers. */

/** What the desk takes for a start or a time. */
export const LONGEST_MS = 600_000
/** What the desk takes for a whole transition to be stretched to. */
const STRETCH_MS = { least: 10, longest: 2 * LONGEST_MS }
/** What the desk takes between one head and the next. */
const LONGEST_PER_HEAD_MS = 60_000
/** The least time a drag leaves a lane. */
export const LEAST_DRAGGED_MS = 100

export type LaneFields = Pick<TransitionLane, 'startMs' | 'timeMs' | 'curve' | 'settingsAt' | 'perHeadMs' | 'order' | 'colourPath'>
type Field = keyof LaneFields
const FIELDS = ['startMs', 'timeMs', 'curve', 'settingsAt', 'perHeadMs', 'order', 'colourPath'] as const
const SOURCE = {
  startMs: 'startFrom',
  timeMs: 'timeFrom',
  curve: 'curveFrom',
  settingsAt: 'settingsFrom',
  perHeadMs: 'perHeadFrom',
  order: 'orderFrom',
  colourPath: 'pathFrom',
} as const satisfies Record<Field, keyof TransitionTimes>

const FX_KINDS: ReadonlySet<TransitionKind> = new Set(['FX_IN', 'FX_OUT'])

/** Whether [row] is a lane to edit: scenery and Move in dark keep clocks of their own, and FX take the cue's fade. */
export const isEditable = (row: LaneRow): row is LaneRow & { kind: TransitionKind } => row.kind != null && !FX_KINDS.has(row.kind)

export const isSameTarget = (a: CueTarget | null | undefined, b: CueTarget | null | undefined): boolean => a?.type === b?.type && a?.key === b?.key

export type LaneName = Pick<TransitionLane, 'kind' | 'target'>
export const isSameLane = (a: LaneName, b: LaneName): boolean => a.kind === b.kind && isSameTarget(a.target, b.target)
const isBlank = ({ kind: _kind, target: _target, ...fields }: TransitionLane): boolean => Object.values(fields).every((v) => v == null)

/** [lanes] with [edits] written over them, as the desk's `transitionSet` does. */
export function withEdits(lanes: readonly TransitionLane[], edits: readonly TransitionLaneEdit[]): TransitionLane[] {
  const next = [...lanes]
  for (const edit of edits) {
    const at = next.findIndex((lane) => isSameLane(lane, edit))
    if (at < 0) next.push(edit)
    else next[at] = { ...next[at], ...edit }
  }
  return next.filter((lane) => !isBlank(lane))
}

export const withoutLanes = (lanes: readonly TransitionLane[], cleared: readonly LaneName[]): TransitionLane[] =>
  lanes.filter((lane) => !cleared.some((c) => isSameLane(c, lane)))

// ─── The read, with lanes of its own ─────────────────────────────────────────

interface CueTimes {
  fadeMs: number
  curve: EasingCurve
}

/** When stepped settings change on a lane of [times], as the desk works it out. */
function changesAt(times: TransitionTimes, settingsAt = times.settingsAt): number {
  if (settingsAt === 'START') return times.startMs
  if (settingsAt === 'END') return endOf(times)
  let before = times.startMs
  let after = endOf(times)
  while (before < after) {
    const middle = Math.floor((before + after) / 2)
    if (ease(times.curve, (middle - times.startMs) / times.timeMs) >= 0.5) after = middle
    else before = middle + 1
  }
  return after
}

function retimed(change: TransitionChange, old: TransitionTimes, now: TransitionTimes): TransitionChange {
  if (change.how !== 'STEP' || change.atMs == null) return change
  const { atMs } = change
  if (atMs === changesAt(old)) return { ...change, atMs: changesAt(now) }
  // A strobe steps by its own rule, whatever the lane's settings do.
  const at = (['HALF', 'START', 'END'] as const).find((settings) => atMs === changesAt(old, settings)) ?? 'HALF'
  return { ...change, atMs: changesAt(now, at) }
}

const isSameTimes = (a: TransitionTimes, b: TransitionTimes): boolean =>
  FIELDS.every((field) => a[field] === b[field] && (a[SOURCE[field]] == null) === (b[SOURCE[field]] == null) && isSameTarget(a[SOURCE[field]]?.target, b[SOURCE[field]]?.target))

/** The times [lanes] give something: each field from the first that has it, else the cue's. */
function timesFrom(closest: readonly TransitionLane[], cue: CueTimes): TransitionTimes {
  const field = <K extends Field>(key: K): { value: NonNullable<TransitionLane[K]> | null; from: TransitionSource | null } => {
    const lane = closest.find((l) => l[key] != null)
    return lane == null ? { value: null, from: null } : { value: lane[key] as NonNullable<TransitionLane[K]>, from: { target: lane.target ?? null } }
  }
  const [start, time, curve, settings] = [field('startMs'), field('timeMs'), field('curve'), field('settingsAt')]
  const [perHead, order, path] = [field('perHeadMs'), field('order'), field('colourPath')]
  return {
    startMs: start.value ?? 0,
    timeMs: time.value ?? cue.fadeMs,
    curve: curve.value ?? cue.curve,
    settingsAt: settings.value ?? 'HALF',
    perHeadMs: perHead.value ?? 0,
    order: order.value ?? 'NORMAL',
    colourPath: path.value ?? 'STRAIGHT',
    startFrom: start.from,
    timeFrom: time.from,
    curveFrom: curve.from,
    settingsFrom: settings.from,
    perHeadFrom: perHead.from,
    orderFrom: order.from,
    pathFrom: path.from,
  }
}

/**
 * [read] as it would be with these [lanes] over [cue]'s fade: the desk's rule, field by field, over the rows it already
 * drew. It answers [read] itself where that changes nothing. A row's groups are those above it and those it takes a field
 * from, so a head of a group that has only just been given a lane waits for the desk to say so, as do each head's place
 * in an order and the colours of a path.
 */
export function drawnWith(read: CueTransition, lanes: readonly TransitionLane[], cue: CueTimes): CueTransition {
  let moved = read.fadeMs !== cue.fadeMs || read.curve !== cue.curve
  const timesOf = (kind: TransitionKind, old: TransitionTimes, chain: readonly CueTarget[]): TransitionTimes => {
    const ours = lanes.filter((lane) => lane.kind === kind)
    const own = chain.length === 0 ? null : chain[chain.length - 1]
    const near = [...chain, ...FIELDS.flatMap((field) => old[SOURCE[field]]?.target ?? [])]
    const has = (target: CueTarget | null | undefined) => near.some((n) => isSameTarget(n, target))
    const fixtures = [own, ...near.filter((n) => !isSameTarget(n, own))].flatMap((n) =>
      n?.type === 'fixture' ? ours.filter((lane) => isSameTarget(lane.target, n)) : [],
    )
    const groups = ours.filter((lane) => lane.target?.type === 'group' && has(lane.target)).reverse()
    const now = timesFrom([...fixtures, ...groups, ...ours.filter((lane) => lane.target == null)], cue)
    if (isSameTimes(old, now)) return old
    moved = true
    return now
  }
  const isOwn = (kind: TransitionKind, target: CueTarget | null, was: boolean | undefined): boolean => {
    const own = lanes.some((lane) => isSameLane(lane, { kind, target }))
    if (own !== (was === true)) moved = true
    return own
  }
  const rowOf = (kind: TransitionKind, row: TransitionRow, above: readonly CueTarget[]): TransitionRow => {
    const chain = [...above, row.target]
    const times = timesOf(kind, row.times, chain)
    return {
      ...row,
      own: isOwn(kind, row.target, row.own),
      times,
      changes: row.changes?.map((change) => retimed(change, row.times, times)),
      rows: row.rows?.map((head) => rowOf(kind, head, chain)),
    }
  }
  const kinds = read.kinds.map((k) => {
    if (FX_KINDS.has(k.kind)) return { ...k, own: isOwn(k.kind, null, k.own), times: { ...k.times, timeMs: cue.fadeMs, curve: cue.curve } }
    return { ...k, own: isOwn(k.kind, null, k.own), times: timesOf(k.kind, k.times, []), rows: k.rows?.map((row) => rowOf(k.kind, row, [])) }
  })
  if (!moved) return read

  const lengthMs = read.lengthMs == null ? read.lengthMs : lengthOf(kinds, lanes, cue.fadeMs)
  const landing = (row: TransitionRow): TransitionRow => ({
    ...row,
    changes: row.changes?.map((c) => (c.how === 'AT_END' ? { ...c, atMs: lengthMs } : c)),
    rows: row.rows?.map(landing),
  })
  return { ...read, fadeMs: cue.fadeMs, curve: cue.curve, lengthMs, kinds: kinds.map((k) => ({ ...k, rows: k.rows?.map(landing) })) }
}

/** When the last lane that moves something ends. */
function lengthOf(kinds: CueTransition['kinds'], lanes: readonly TransitionLane[], fadeMs: number): number {
  if (!lanes.some((lane) => !FX_KINDS.has(lane.kind))) return fadeMs
  // A value that lands at once, is in place already or stands until the end times nothing.
  const isMoving = ({ how }: TransitionChange) => how === 'FADE' || how === 'STEP'
  const endsOf = (row: TransitionRow): number[] => {
    const heads = row.rows ?? []
    // A group whose heads each have a row of their own is only their summary.
    const speaks = row.heads == null || heads.length < row.heads
    return [...(speaks && row.changes?.some(isMoving) ? [endOf(spanOf(row))] : []), ...heads.flatMap(endsOf)]
  }
  const ends = kinds.flatMap((k) => (FX_KINDS.has(k.kind) ? (k.fx?.length ? [fadeMs] : []) : (k.rows ?? []).flatMap(endsOf)))
  return ends.length === 0 ? fadeMs : Math.max(...ends)
}

// ─── What a gesture writes ───────────────────────────────────────────────────

/** Each row of [rows] with those it is drawn under. */
function aboveOf(rows: readonly LaneRow[]): Map<string, LaneRow[]> {
  const above = new Map<string, LaneRow[]>()
  const path: LaneRow[] = []
  for (const row of rows) {
    path.length = Math.min(path.length, row.depth)
    above.set(row.id, [...path])
    path[row.depth] = row
  }
  return above
}

/**
 * The edits [fields] make of the selected lanes. One that already follows another selected lane in a field, and
 * would be given what that lane is, is left to follow it.
 */
export function editsOf(rows: readonly LaneRow[], selected: ReadonlySet<string>, fields: (row: LaneRow) => LaneFields): TransitionLaneEdit[] {
  const above = aboveOf(rows)
  return rows.flatMap((row) => {
    if (!selected.has(row.id) || !isEditable(row)) return []
    const leaders = above.get(row.id)!.filter((r) => selected.has(r.id) && isEditable(r))
    const follows = (field: Field): boolean => {
      const from = row.times[SOURCE[field]] ?? null
      if (from != null && isSameTarget(from.target, row.target)) return false
      const leader = leaders.findLast((leader) => {
        const theirs = leader.times[SOURCE[field]] ?? null
        return (from != null && isSameTarget(from.target, leader.target)) || ((from == null) === (theirs == null) && isSameTarget(from?.target, theirs?.target))
      })
      return leader != null && fields(leader)[field] === wanted[field]
    }
    const wanted = fields(row)
    const written = FIELDS.filter((field) => field in wanted && (wanted[field] == null || !follows(field)))
    if (written.length === 0) return []
    return [{ kind: row.kind, ...(row.target == null ? {} : { target: row.target }), ...Object.fromEntries(written.map((field) => [field, wanted[field]])) }]
  })
}

/** Which part of a bar is held: all of it, its start or its end. */
export type BarPart = 'move' | 'start' | 'end'

const clamp = (ms: number, low: number, high: number): number => Math.min(Math.max(ms, low), high)

/** The times of [row] with [part] moved by [byMs]. */
export function movedBy({ times }: Pick<LaneRow, 'times'>, part: BarPart, byMs: number): LaneFields {
  const end = endOf(times)
  if (part === 'move') return { startMs: clamp(times.startMs + byMs, 0, LONGEST_MS) }
  if (part === 'end') return { timeMs: clamp(times.timeMs + byMs, Math.min(LEAST_DRAGGED_MS, times.timeMs), LONGEST_MS) }
  const startMs = clamp(times.startMs + byMs, Math.max(0, end - LONGEST_MS), Math.min(LONGEST_MS, Math.max(times.startMs, end - LEAST_DRAGGED_MS)))
  return { startMs, timeMs: end - startMs }
}

const GRID_MS = 100
/** A free drag is still to the nearest of these. */
const FINE_MS = 10

/**
 * How far [part] of [row] goes for a drag of [byMs]: onto the nearest of [lines] within [reachMs], else to a tenth of a
 * second. A bar moved whole goes by either of its ends. [free] snaps to nothing.
 */
export function snapped(row: Pick<LaneRow, 'times' | 'steps'>, part: BarPart, byMs: number, lines: readonly number[], reachMs: number, free: boolean): number {
  const span = spanOf(row)
  const { startMs } = span
  const end = endOf(span)
  const edges = part === 'move' ? [startMs, end] : [part === 'start' ? startMs : end]
  const step = free ? FINE_MS : GRID_MS
  const byGrid = Math.round((edges[0] + byMs) / step) * step - edges[0]
  if (free) return byGrid
  let best: { by: number; off: number } | null = null
  for (const edge of edges) {
    for (const line of lines) {
      const by = line - edge
      const off = Math.abs(by - byMs)
      if (off <= reachMs && (best == null || off < best.off)) best = { by, off }
    }
  }
  return best?.by ?? byGrid
}

/** What a drag of the [selected] snaps to: the other bars' ends, the follow, the cue's fade and the GO. */
export function linesOf(rows: readonly LaneRow[], selected: ReadonlySet<string>, { fadeMs, followMs }: Pick<CueTransition, 'fadeMs' | 'followMs'>): number[] {
  const above = aboveOf(rows)
  const still = rows.filter((row) => !selected.has(row.id) && !above.get(row.id)!.some((r) => selected.has(r.id)))
  return [...new Set([0, fadeMs, ...(followMs == null ? [] : [followMs]), ...still.map(spanOf).flatMap((span) => [span.startMs, endOf(span)])])]
}

/** A lane's start or time as typed: null to take the wider lane's, undefined where the desk would refuse it. */
export function parseLaneTime(raw: string): number | null | undefined {
  const ms = parseFollowDelay(raw)
  return ms != null && ms > LONGEST_MS ? undefined : ms
}

/** How much later each head starts, as typed, by the rule of [parseLaneTime]. */
export function parsePerHead(raw: string): number | null | undefined {
  const ms = parseFollowDelay(raw)
  return ms != null && ms > LONGEST_PER_HEAD_MS ? undefined : ms
}

/** A length typed for the whole transition: undefined where the desk would refuse it. */
export function parseStretch(raw: string): number | undefined {
  const ms = parseFollowDelay(raw)
  return ms == null || ms < STRETCH_MS.least || ms > STRETCH_MS.longest ? undefined : ms
}
