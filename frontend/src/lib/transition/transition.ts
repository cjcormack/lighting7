import type { TransitionKind, TransitionLane } from '@/api/cuesApi'
import type { CueTransition, TransitionChange, TransitionRow, TransitionTimes, TransitionValue } from '@/api/transitionApi'
import type { TransitionSpan } from '@/api/cueStacksApi'
import { parseExtendedColour, hexToRgb } from '@/components/fx/colourUtils'
import { computeCombinedCss } from '@/lib/colourMath'
import { ease, type EasingCurve } from '@/lib/easing'
import { formatFadeDuration } from '@/lib/cueUtils'
import { formatMs } from '@/lib/formatMs'

/** A cue's transition as every screen draws it: times to places along a track, and what a lane is doing at a time. */

export const TRANSITION_KINDS: readonly TransitionKind[] = ['UP', 'DOWN', 'COLOUR', 'POSITION', 'BEAM', 'FX_IN', 'FX_OUT']

export const KIND_LABEL: Record<TransitionKind, string> = {
  UP: 'Intensity up',
  DOWN: 'Intensity down',
  COLOUR: 'Colour',
  POSITION: 'Position',
  BEAM: 'Beam',
  FX_IN: 'FX in',
  FX_OUT: 'FX out',
}

export const KIND_COLOUR: Record<TransitionKind, string> = {
  UP: 'var(--transition-up)',
  DOWN: 'var(--transition-down)',
  COLOUR: 'var(--transition-colour)',
  POSITION: 'var(--transition-position)',
  BEAM: 'var(--transition-beam)',
  FX_IN: 'var(--transition-fx)',
  FX_OUT: 'var(--transition-fx)',
}
export const SCENERY_COLOUR = 'var(--transition-scenery)'

// ─── Along the track ─────────────────────────────────────────────────────────

/** What a track's width stands for. */
export interface TimeScale {
  spanMs: number
  tickMs: number
}

const TICKS_MS = [100, 200, 500, 1_000, 2_000, 5_000, 10_000, 15_000, 30_000, 60_000, 120_000, 300_000]
const MOST_TICKS = 12

/** A scale with a little room past the last of [endsMs], from at least a second. */
export function scaleOf(endsMs: readonly number[]): TimeScale {
  const last = Math.max(1_000, ...endsMs)
  const tickMs = TICKS_MS.find((tick) => last / tick < MOST_TICKS) ?? TICKS_MS[TICKS_MS.length - 1]
  return { spanMs: Math.ceil((last * 1.04) / tickMs) * tickMs, tickMs }
}

export function ticksOf({ spanMs, tickMs }: TimeScale): number[] {
  return Array.from({ length: Math.floor(spanMs / tickMs) + 1 }, (_, i) => i * tickMs)
}

/** Where [ms] falls along the track, in percent. */
export const percentOf = (scale: TimeScale, ms: number): number => (Math.min(Math.max(ms, 0), scale.spanMs) / scale.spanMs) * 100

export const endOf = (times: Pick<TransitionTimes, 'startMs' | 'timeMs'>): number => times.startMs + times.timeMs

/** The places to draw a line for: each of [steps], or where there are more than [most], as many of those that differ, evenly from the first to the last. */
export function stepsDrawn(steps: readonly number[], most: number): readonly number[] {
  if (steps.length <= most) return steps
  const places = [...new Set(steps)].sort((a, b) => a - b)
  if (places.length <= most) return places
  return Array.from({ length: most }, (_, i) => places[Math.round((i * (places.length - 1)) / (most - 1))])
}

/** When the lanes of heads that start at [steps] run, from the first head's start to the last one's end. */
export function spanOf({ times, steps }: { times: TransitionTimes; steps?: readonly number[] }): Pick<TransitionTimes, 'startMs' | 'timeMs'> {
  const [first, last] = steps == null || steps.length === 0 ? [0, 0] : [Math.min(...steps), Math.max(...steps)]
  return { startMs: times.startMs + first * times.perHeadMs, timeMs: times.timeMs + (last - first) * times.perHeadMs }
}

/** [times] for the head that starts at [step]. */
export const timesAt = (times: TransitionTimes, step: number): TransitionTimes => ({ ...times, startMs: times.startMs + step * times.perHeadMs })

/** A bar's place along the track, in percent. */
export function barOf(scale: TimeScale, times: Pick<TransitionTimes, 'startMs' | 'timeMs'>): { left: number; width: number } {
  const left = percentOf(scale, times.startMs)
  return { left, width: percentOf(scale, endOf(times)) - left }
}

/** Everything the tab draws ends by the scale of this. */
export function endsOf(read: CueTransition): number[] {
  const rowEnds = (rows: readonly TransitionRow[] = []): number[] => rows.flatMap((row) => [endOf(spanOf(row)), ...rowEnds(row.rows)])
  return [
    read.fadeMs,
    read.lengthMs ?? 0,
    read.followMs ?? 0,
    ...read.kinds.flatMap((k) => [...(k.own ? [endOf(spanOf(k))] : []), ...rowEnds(k.rows)]),
    ...read.scenery.map((move) => move.timeMs),
    ...read.dark.map(endOf),
  ]
}

// ─── What a lane is doing ────────────────────────────────────────────────────

/** How far through [times] is at [ms], 0 to 1 on its curve. */
export function progressAt(times: Pick<TransitionTimes, 'startMs' | 'timeMs' | 'curve'>, ms: number): number {
  if (ms < times.startMs) return 0
  if (ms >= endOf(times)) return 1
  return ease(times.curve, (ms - times.startMs) / times.timeMs)
}

/** An extended colour (`#rrggbb;w128`) as CSS, its white, amber and UV folded in. */
export function cssOf(colour: string): string {
  const { hex, white, amber, uv } = parseExtendedColour(colour)
  const { r, g, b } = hexToRgb(hex)
  return computeCombinedCss(r, g, b, white, amber, uv)
}

/** The sample of a colour's [path] at [progress]. */
export const sampleAt = (path: readonly string[], progress: number): string => path[Math.round(progress * (path.length - 1))]

const between = (from: number, to: number, progress: number): number => Math.trunc(from + (to - from) * progress)
const percent = (level: number): number => Math.round((level * 100) / 255)

/** What [change] reads at [ms] on a lane of [times]; null where nothing sets it. */
export function valueAt(change: TransitionChange, times: TransitionTimes, ms: number): TransitionValue | null {
  const from = change.from ?? null
  const to = change.to ?? null
  if (change.how === 'IN_PLACE') return to
  if (change.how !== 'FADE') return ms >= (change.atMs ?? 0) ? to : from
  const progress = progressAt(times, ms)
  if (progress <= 0) return from
  if (progress >= 1) return to
  if (from?.level != null && to?.level != null) {
    const low = between(from.level, to.level, progress)
    const high = between(from.levelMax ?? from.level, to.levelMax ?? to.level, progress)
    return { text: low === high ? `${percent(low)}%` : `${percent(Math.min(low, high))}–${percent(Math.max(low, high))}%`, level: low, levelMax: high === low ? null : high }
  }
  const path = change.paths?.[0]
  if (path != null) {
    const colour = sampleAt(path, progress)
    return { text: change.paths!.length > 1 ? 'Mixed' : parseExtendedColour(colour).hex.toUpperCase(), colour }
  }
  return { text: `${Math.round(progress * 100)}% there` }
}

/** What [change] reads at [ms] over heads that start at [steps]: their range of levels, or *Mixed*, while they differ. */
export function valueOver(change: TransitionChange, times: TransitionTimes, steps: readonly number[], ms: number): TransitionValue | null {
  if (steps.length === 0 || (change.how !== 'FADE' && change.how !== 'STEP')) return valueAt(change, times, ms)
  const values = [...new Set(steps)].map((step) => valueAt(changeAt(change, times, step), timesAt(times, step), ms))
  const [first] = values
  if (values.every((v) => v?.text === first?.text)) return first
  const levels = values.flatMap((v) => (v?.level == null ? [] : [v.level, v.levelMax ?? v.level]))
  if (values.some((v) => v?.level == null)) return { text: 'Mixed' }
  const [low, high] = [Math.min(...levels), Math.max(...levels)]
  return { text: `${percent(low)}–${percent(high)}%`, level: low, levelMax: high }
}

/** [change] as the head that starts at [step] makes it. */
export const changeAt = (change: TransitionChange, times: TransitionTimes, step: number): TransitionChange =>
  change.how === 'STEP' && change.atMs != null ? { ...change, atMs: change.atMs + step * times.perHeadMs } : change

/** The colours of [path] along the whole track, as a gradient. */
export function gradientOf(scale: TimeScale, times: Pick<TransitionTimes, 'startMs' | 'timeMs' | 'curve'>, path: readonly string[]): string {
  const { left, width } = barOf(scale, times)
  const stops = Array.from({ length: path.length }, (_, i) => {
    const t = i / (path.length - 1)
    return `${cssOf(sampleAt(path, ease(times.curve, t)))} ${(left + width * t).toFixed(2)}%`
  })
  return `linear-gradient(to right, ${stops.join(', ')})`
}

/** The outline of a value going from [from] to [to], 0 to 1 up a box 100 wide and 100 high. */
export function rampPoints(scale: TimeScale, times: TransitionTimes, from: number, to: number): string {
  const { left, width } = barOf(scale, times)
  const y = (v: number) => (100 - v * 100).toFixed(1)
  const steps = Array.from({ length: 25 }, (_, i) => {
    const t = i / 24
    return `${(left + width * t).toFixed(2)},${y(from + (to - from) * ease(times.curve, t))}`
  })
  return [`0,${y(from)}`, ...steps, `100,${y(to)}`].join(' ')
}

// ─── Words ───────────────────────────────────────────────────────────────────

/** `5s`, `1.5s`, `0.25s`. */
export const secondsOf = (ms: number): string => `${Number((ms / 1000).toFixed(2))}s`

/** What the Fade cell says: the fade, and with it the whole length where the lanes make it another. */
export function fadeWords(fadeMs: number | null, lengthMs: number | null | undefined): string {
  const fade = formatFadeDuration(fadeMs) || 'SNAP'
  return lengthMs == null || lengthMs === (fadeMs ?? 0) ? fade : `${fade} · ${formatMs(lengthMs)} in all`
}

/** The Fade cell's picture: a bar for each kind, in percent of the whole length. */
export function pictureOf(spans: readonly TransitionSpan[], lengthMs: number): { kind: TransitionKind; left: number; width: number }[] {
  const whole = Math.max(lengthMs, ...spans.map((s) => s.endMs), 1)
  return spans.map(({ kind, startMs, endMs }) => ({ kind, left: (startMs / whole) * 100, width: ((endMs - startMs) / whole) * 100 }))
}

// ─── A cue with nowhere to go from ───────────────────────────────────────────

/** The times of a cue's stored [lanes] with no rig to read: each field its own, its kind's, then the cue's. */
export function storedTimes(lane: TransitionLane, lanes: readonly TransitionLane[], cue: { fadeMs: number; curve: EasingCurve }): TransitionTimes {
  const wide = lane.target == null ? undefined : lanes.find((l) => l.kind === lane.kind && l.target == null)
  const field = <K extends 'startMs' | 'timeMs' | 'curve' | 'settingsAt' | 'perHeadMs' | 'order' | 'colourPath'>(key: K) => {
    if (lane[key] != null) return { value: lane[key], source: { target: lane.target ?? null } }
    if (wide?.[key] != null) return { value: wide[key], source: { target: null } }
    return { value: null, source: null }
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
    startFrom: start.source,
    timeFrom: time.source,
    curveFrom: curve.source,
    settingsFrom: settings.source,
    perHeadFrom: perHead.source,
    orderFrom: order.source,
    pathFrom: path.source,
  }
}
