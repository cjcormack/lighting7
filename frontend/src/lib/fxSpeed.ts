/**
 * **Speed** (fx-speed plan D1, D2, D4): how fast an FX runs against its tempo, a view of its `cycle`.
 * Every word says beats (beats-everywhere plan D1): *One cycle: 4 beats*, its chips ¼ to 16 beats,
 * or on a step FX *Each colour: 1 beat*; a wall-clock FX's say seconds (D2). Underneath, the slider
 * and a step move on a scale of ×, `4 ÷ cycle` on a beat FX (cycle in beats, on a master or its Own
 * tempo) and `2 ÷ cycle` on a wall-clock FX (cycle in seconds, on a rate master or Natural), so an
 * arrow key moves a quarter of an octave (D3); nothing on the screen shows it.
 *
 * The one client module that speaks it: the editor's row, slider, typed value and readout, every
 * chip's label, and a surface's *FX speed*, which measures each FX in its own count (beats-everywhere
 * plan D8). The rules the desk computes too — the snaps, the whole ticks a beat cycle runs as, the
 * surface's positions — are pinned to the desk's by `src/test/resources/fx/fxSpeed.fixture.json` (P2).
 */

import { bpmLabel } from '@/lib/fxTiming'

/** A beat's master ticks, the desk's `MasterClock.TICKS_PER_BEAT`. */
export const TICKS_PER_BEAT = 24

/** How far a Speed may be typed (D1): a 2048-beat cycle to ⅛ beat. */
export const SPEED_MIN = 1 / 512
export const SPEED_MAX = 32

/** How far a step's or a head's Speed may go on a surface: 32 beats to ⅛ beat (seconds on the wall clock). */
export const UNIT_SPEED_MIN = 1 / 32
export const UNIT_SPEED_MAX = 8

/** The slider's track, ×1/16 to ×16 on a log scale: 64 beats to ¼ beat a cycle, 32 s to ⅛ s on the wall clock. */
export const TRACK_MIN = 1 / 16
export const TRACK_MAX = 16

/** The whole-cycle chips (beats-everywhere plan D1, D2): ¼ to 16 beats (seconds on a wall-clock FX). */
export const CYCLE_CHIPS: readonly number[] = [0.25, 0.5, 1, 2, 4, 8, 16]

/** The cycles the slider labels, in beats (seconds on a wall-clock FX). */
export const SLIDER_LABELS: readonly number[] = [16, 8, 4, 2, 1]

/** The cycles the slider only ticks: every other power of two on its track. */
export function sliderTicks(wallClock: boolean): number[] {
  const ticks: number[] = []
  for (let exponent = -4; exponent <= 7; exponent++) {
    const cycle = 2 ** exponent
    const speed = speedOf(cycle, wallClock)
    if (speed >= TRACK_MIN && speed <= TRACK_MAX && !SLIDER_LABELS.includes(cycle)) ticks.push(cycle)
  }
  return ticks
}

/** How close to a power of two, in octaves, a drag sticks to it. */
const STICK_OCTAVES = 0.12

/**
 * The length ×1 stands for in [count] (beats-everywhere plan D8): four beats a whole cycle (two seconds
 * on the wall clock), one beat (one second) a step or a head — the desk's `FxSpeed.referenceLength`.
 */
export function referenceLength(wallClock: boolean, count: SpeedCount = 'CYCLE'): number {
  if (count !== 'CYCLE') return 1
  return wallClock ? 2 : 4
}

/** The Speed of an FX whose `cycle` is beats ([wallClock] false) or seconds, in [count]. */
export function speedOf(cycle: number, wallClock: boolean, count: SpeedCount = 'CYCLE'): number {
  if (!(cycle > 0)) return 1
  return referenceLength(wallClock, count) / cycle
}

/** [speed] within what may be typed, or what a step or a head may reach on a surface. */
export function clampSpeed(speed: number, count: SpeedCount = 'CYCLE'): number {
  if (count !== 'CYCLE') return Math.min(UNIT_SPEED_MAX, Math.max(UNIT_SPEED_MIN, speed))
  return Math.min(SPEED_MAX, Math.max(SPEED_MIN, speed))
}

/**
 * The `cycle` the editor writes for [speed]: a beat cycle rounded to whole ticks, which is what the
 * desk runs (`FxPhase.beatCycleTicks` truncates the rest); a wall-clock one to the millisecond.
 */
export function cycleOf(speed: number, wallClock: boolean, count: SpeedCount = 'CYCLE'): number {
  const length = referenceLength(wallClock, count) / clampSpeed(speed, count)
  if (wallClock) return Math.max(0.001, Math.round(length * 1000) / 1000)
  return Math.max(1, Math.round(length * TICKS_PER_BEAT)) / TICKS_PER_BEAT
}

/**
 * The `cycle` the editor writes for a whole cycle of [length] beats (seconds on a wall-clock FX): whole
 * ticks, within what may be typed.
 */
export function wholeCycleOf(length: number, wallClock: boolean): number {
  return cycleOf(speedOf(length, wallClock), wallClock)
}

/** The ticks a beat cycle of [cycle] beats runs as: the desk's `FxPhase.beatCycleTicks`, whole ticks landing on themselves. */
export function cycleTicks(cycle: number): number {
  return Math.trunc(cycle * TICKS_PER_BEAT + 1e-6)
}

/** The Speed that runs for [cycle] in [count]: a beat cycle's whole ticks, so ×5 reads ×5.05. */
export function runningSpeed(cycle: number, wallClock: boolean, count: SpeedCount = 'CYCLE'): number {
  if (wallClock) return speedOf(cycle, true, count)
  const ticks = cycleTicks(cycle)
  return ticks > 0 ? speedOf(ticks / TICKS_PER_BEAT, false, count) : speedOf(cycle, false, count)
}

/** Whether [n] is a power of two, the desk's `FxPhase.isSnappedCycle` (within a millionth of an octave). */
export function isPowerOfTwo(n: number): boolean {
  if (!(n > 0) || !Number.isFinite(n)) return false
  const exponent = Math.log2(n)
  return Math.abs(exponent - Math.round(exponent)) < 1e-6
}

/** A drag's Speed, stuck to the nearest power of two when it is close and [free] (⌥) is not held. */
export function stickSpeed(speed: number, free = false): number {
  if (free || !(speed > 0)) return speed
  const exponent = Math.log2(speed)
  const nearest = Math.round(exponent)
  return Math.abs(exponent - nearest) <= STICK_OCTAVES ? 2 ** nearest : speed
}

/**
 * [speed] moved [quarters] quarter-octaves (an arrow key; Shift is four), stopping at a power of two
 * it would pass, as the desk's encoder does (D13), so every snap is reachable from either side, and
 * held within [count]'s range. A speed already past an end of it stays put rather than move against
 * the turn.
 */
export function stepSpeed(speed: number, quarters: number, count: SpeedCount = 'CYCLE'): number {
  if (quarters === 0 || !(speed > 0)) return speed
  const from = Math.log2(speed)
  const to = from + quarters / 4
  const between = quarters > 0 ? Math.floor(to - 1e-9) : Math.ceil(to + 1e-9)
  const passes = quarters > 0 ? between > from + 1e-9 && between < to : between < from - 1e-9 && between > to
  const next = clampSpeed(2 ** (passes ? between : to), count)
  return (quarters > 0 ? next < speed : next > speed) ? speed : next
}

/** The cycle [cycle] moves to on [quarters] detents in [count] ([stepSpeed]); itself where the speed stays put. */
export function stepCycle(cycle: number, quarters: number, wallClock: boolean, count: SpeedCount = 'CYCLE'): number {
  const from = runningSpeed(cycle, wallClock, count)
  const to = stepSpeed(from, quarters, count)
  return to === from ? cycle : cycleOf(to, wallClock, count)
}

/** A surface fader's travel for *FX speed* (D13): ×¼ to ×4 of the FX's own count. */
export const FADER_MIN = 0.25
export const FADER_MAX = 4

/** An encoder ring's position at ×1: one 7-bit step a quarter of an octave either side. */
export const RING_CENTRE = 64

/**
 * Where a surface's *FX speed* control shows [speed] — the desk's `FxSpeed.ringPosition` and
 * `faderPosition`: an encoder's ring a step a quarter of an octave about ×1 at 64, a fader on ×¼–×4
 * at the nearer end past either. An FX's Speed is read in its own count ([runningSpeed]).
 */
export function surfacePosition(speed: number, encoder: boolean): number {
  if (!(speed > 0)) return 0
  if (encoder) return Math.min(127, Math.max(0, Math.round(RING_CENTRE + 4 * Math.log2(clampSpeed(speed)))))
  const p = (Math.log2(speed) - Math.log2(FADER_MIN)) / (Math.log2(FADER_MAX) - Math.log2(FADER_MIN))
  return Math.round(Math.min(1, Math.max(0, p)) * 127)
}

/** The Speed in [count] a surface's *FX speed* control at [value7Bit] stands for, [surfacePosition]'s inverse. */
export function speedAtSurfacePosition(value7Bit: number, encoder: boolean, count: SpeedCount = 'CYCLE'): number {
  const v = Math.min(127, Math.max(0, value7Bit))
  if (encoder) return clampSpeed(2 ** ((v - RING_CENTRE) / 4), count)
  return 2 ** (Math.log2(FADER_MIN) + (v / 127) * (Math.log2(FADER_MAX) - Math.log2(FADER_MIN)))
}

/** The Speed a fader at [value7Bit] sets (D13), stuck at each power of two: the desk's `FxSpeed.faderSpeed`. */
export function faderSpeed(value7Bit: number): number {
  return stickSpeed(speedAtSurfacePosition(value7Bit, false))
}

/**
 * The cycle a fader at [value7Bit] writes on an FX counting [count] (beats-everywhere plan D8): 16 to 1
 * beats a cycle, 4 to ¼ beats a step or a head, ½ to 8 s a cycle on the wall clock, mid-travel at the
 * [referenceLength] — the desk's `FxSpeed.faderCycle`.
 */
export function faderCycle(value7Bit: number, wallClock: boolean, count: SpeedCount): number {
  return cycleOf(faderSpeed(value7Bit), wallClock, count)
}

/** A length a surface can only say roughly: one decimal, a whole number from ten up. */
function roughLength(length: number, wallClock: boolean): string {
  const n = length >= 10 ? Math.round(length) : Math.round(length * 10) / 10
  return wallClock ? secondsWords(n) : beatsLabel(n)
}

/**
 * What a surface's *FX speed* control at [value7Bit] says of a lead FX counting [count]: `1 beat a
 * step` on a power of two, `about 1.2 beats` between, `16 beats or slower` at a fader's end.
 */
export function surfaceSpeedWords(value7Bit: number, encoder: boolean, wallClock: boolean, count: SpeedCount = 'CYCLE'): string {
  const per = count === 'STEP' ? ' a step' : count === 'HEAD' ? ' a head' : ''
  const exact = (length: number) => `${wallClock ? secondsWords(length) : beatsLabel(length)}${per}`
  const reference = referenceLength(wallClock, count)
  if (!encoder && value7Bit >= 127) return `${exact(reference / FADER_MAX)} or faster`
  if (!encoder && value7Bit <= 0) return `${exact(reference / FADER_MIN)} or slower`
  const speed = encoder ? speedAtSurfacePosition(value7Bit, true, count) : faderSpeed(value7Bit)
  return isPowerOfTwo(speed) ? exact(reference / speed) : `about ${roughLength(reference / speed, wallClock)}${per}`
}

/** Where [speed] sits on the track, 0–1, clamped to its ends; [off] when it lies past one. */
export function trackPosition(speed: number): { position: number; off: 'low' | 'high' | null } {
  const lo = Math.log2(TRACK_MIN)
  const span = Math.log2(TRACK_MAX) - lo
  const p = (Math.log2(speed) - lo) / span
  if (p < 0) return { position: 0, off: 'low' }
  if (p > 1) return { position: 1, off: 'high' }
  return { position: p, off: null }
}

/** The Speed at [position] on the track, 0–1. */
export function speedAtPosition(position: number): number {
  const lo = Math.log2(TRACK_MIN)
  return 2 ** (lo + Math.min(1, Math.max(0, position)) * (Math.log2(TRACK_MAX) - lo))
}

/** The glyphs a fraction is written with, and read back from. */
const GLYPHS: readonly [string, number][] = [
  ['½', 1 / 2],
  ['⅓', 1 / 3],
  ['⅔', 2 / 3],
  ['¼', 1 / 4],
  ['¾', 3 / 4],
  ['⅛', 1 / 8],
  ['⅜', 3 / 8],
  ['⅝', 5 / 8],
  ['⅞', 7 / 8],
]

/** [n] to at most two decimals, no trailing zeros. */
function trim2(n: number): string {
  return String(Math.round(n * 100) / 100)
}

/** A length's number as the labels write it: `⅛`, `1/16`, `0.8`, `1`, `1.33`, `16`. */
export function lengthNumber(n: number): string {
  if (n < 1) {
    const glyph = GLYPHS.find(([, v]) => Math.abs(v - n) < 1e-6)
    if (glyph) return glyph[0]
    const inverse = 1 / n
    if (Math.abs(inverse - Math.round(inverse)) < 1e-6) return `1/${Math.round(inverse)}`
    return n < 0.1 ? String(Math.max(0.001, Math.round(n * 1000) / 1000)) : trim2(n)
  }
  return trim2(n)
}

/** Beats as the labels say them: `⅛ beat`, `1/16 beat`, `0.8 beat`, `1 beat`, `1.33 beats`, `16 beats`. */
export function beatsLabel(beats: number): string {
  return `${lengthNumber(beats)} ${beats < 1 || Math.abs(beats - 1) < 1e-9 ? 'beat' : 'beats'}`
}

/**
 * A typed length in beats — `2`, `½`, `1 ⅓`, `1/3`, `0.5`, `2 beats` — or seconds on a wall-clock FX
 * (`2`, `2 s`), or null for anything else. Not clamped.
 */
export function parseLength(text: string, wallClock: boolean): number | null {
  const unit = wallClock ? /\s*(?:s|secs?|seconds?)$/i : /\s*(?:b|beats?)$/i
  let s = text.trim().replace(unit, '').replace(/\s+/g, ' ')
  if (s === '') return null
  const glyph = GLYPHS.find(([g]) => s.endsWith(g))
  if (glyph) {
    const head = s.slice(0, -glyph[0].length).trim()
    if (head !== '' && !/^\d+$/.test(head)) return null
    return (head === '' ? 0 : Number(head)) + glyph[1]
  }
  const fraction = /^(\d+(?:\.\d+)?)\s*\/\s*(\d+(?:\.\d+)?)$/.exec(s)
  if (fraction) {
    const value = Number(fraction[1]) / Number(fraction[2])
    return value > 0 && Number.isFinite(value) ? value : null
  }
  s = s.replace(',', '.')
  if (!/^\d*\.?\d+$/.test(s)) return null
  const value = Number(s)
  return value > 0 ? value : null
}

/** The beats a beat FX's whole cycle of [cycle] runs for: its whole ticks. */
export function cycleBeats(cycle: number): number {
  return 4 / runningSpeed(cycle, false)
}

/** The tempo a wall-clock FX on Natural runs against. */
export const NATURAL_BPM = 120

/**
 * A wall-clock chip's seconds, `4 s/cycle at 120 BPM`: the stored cycle, which is seconds only at
 * [NATURAL_BPM] since a rate master scales it by `bpm ÷ 120`, so the chip says that tempo.
 */
function wallClockChip(seconds: number, per: string): string {
  return `${secondsWords(seconds)}/${per} at ${NATURAL_BPM} BPM`
}

/** A whole cycle as a chip says it: `4 beats/cycle`, `1.33 beats/cycle`, `4 s/cycle at 120 BPM` on a wall-clock FX. */
export function cycleChip(cycle: number, wallClock: boolean): string {
  return wallClock ? wallClockChip(cycle, 'cycle') : `${beatsLabel(cycleBeats(cycle))}/cycle`
}

/**
 * How long one cycle takes, in seconds, at [bpm] — the FX's master's or its Own tempo, a rate
 * master's, or [NATURAL_BPM]: `cycle × 60 ÷ bpm` beats, `cycle × 120 ÷ bpm` seconds.
 */
export function cycleSeconds(cycle: number, wallClock: boolean, bpm: number): number {
  if (!(bpm > 0)) return wallClock ? cycle : (cycle * 60) / NATURAL_BPM
  return wallClock ? (cycle * NATURAL_BPM) / bpm : (cycle * 60) / bpm
}

/** Seconds as the readout says them — `1.82 s`, `2 s`. */
export function secondsWords(seconds: number): string {
  return `${seconds >= 100 ? Math.round(seconds) : trim2(seconds)} s`
}

/**
 * The readout (D2; beat-timing plan D14): the beats a cycle and its seconds at the tempo the FX runs
 * at — `4 beats a cycle · 1.82 s at 132 BPM`. A wall-clock FX has no beat: `2 s a cycle at 120 BPM`.
 */
export function speedReadout(cycle: number, wallClock: boolean, bpm: number): string {
  const seconds = secondsWords(cycleSeconds(cycle, wallClock, bpm))
  const at = `at ${bpmLabel(bpm > 0 ? bpm : NATURAL_BPM)} BPM`
  return wallClock ? `${seconds} a cycle ${at}` : `${beatsLabel(cycleBeats(cycle))} a cycle · ${seconds} ${at}`
}

// ─── Speed per step (beat-timing plan D8–D12) ─────────────────────────────────────────────────

/** What a step FX's `cycle` counts (D8): the whole cycle, or one of the FX's own steps. */
export type CycleUnit = 'CYCLE' | 'STEP'

/** The per-step chips (§4): ¼, ½, 1, 2 and 4 beats (or seconds) a step. */
export const STEP_CHIPS: readonly number[] = [0.25, 0.5, 1, 2, 4]

/** The longest step that may be typed: 32 beats (seconds on a wall-clock FX). */
export const STEP_MAX = 32

/**
 * The cycle [cycle] under [unit] runs for an FX of [steps] steps: `cycle × steps` under `STEP` with at
 * least one step, else [cycle] — the desk's `CycleUnit.resolve`, whose ticks are the product's.
 */
export function resolvedCycle(cycle: number, unit: CycleUnit | null | undefined, steps: number | null | undefined): number {
  return steps != null && countsPerStep(unit, steps) ? cycle * steps : cycle
}

/** Whether a `cycle` under [unit] on an FX of [steps] steps is one step: `STEP` with at least one — the desk's `CycleUnit.perStep`. */
export function countsPerStep(unit: CycleUnit | null | undefined, steps: number | null | undefined): boolean {
  return unit === 'STEP' && steps != null && steps >= 1
}

/** A typed step's `cycle`: whole ticks on a beat FX, so any count of them is a whole-tick cycle; a millisecond on the wall clock. */
export function stepCycleOf(perStep: number, wallClock: boolean): number {
  if (wallClock) return Math.max(0.001, Math.round(perStep * 1000) / 1000)
  return Math.max(1, Math.round(perStep * TICKS_PER_BEAT)) / TICKS_PER_BEAT
}

/**
 * [cycle] as [to] counts it on an FX of [steps] steps, from [from]: the same cycle that runs, so
 * *Count by* moves no step. Not rounded, as the desk keeps a cycle sent with its unit.
 */
export function cycleInUnit(cycle: number, from: CycleUnit | null, to: CycleUnit, steps: number | null): number {
  if (steps == null || steps < 1 || (from === 'STEP') === (to === 'STEP')) return cycle
  return to === 'STEP' ? cycle / steps : cycle * steps
}

/**
 * What an FX's speed counts in the editor's *Count by* (beats-everywhere plan D4): one of its steps
 * (`cycleUnit: STEP`), one head (`timing: HEAD`) or the whole cycle — two stored fields, one question.
 */
export type SpeedCount = 'STEP' | 'HEAD' | 'CYCLE'

/** The [SpeedCount] a stored `cycleUnit` and `timing` make: `STEP` wins, as the desk's `memberDivision` has it. */
export function speedCountOf(unit: CycleUnit | null | undefined, timing: string | null | undefined): SpeedCount {
  return unit === 'STEP' ? 'STEP' : timing === 'HEAD' ? 'HEAD' : 'CYCLE'
}

/**
 * [cycle] as [to] counts it, from [from], on an FX of [steps] steps over [slots] heads' slots: the same
 * cycle that runs (D5). A count that is unknown (a palette has no heads) is taken as one, so the cycle
 * moves to or from it unchanged. Not rounded, as [cycleInUnit].
 */
export function cycleInCount(
  cycle: number,
  from: SpeedCount,
  to: SpeedCount,
  steps: number | null | undefined,
  slots: number | null | undefined,
): number {
  const known = (n: number | null | undefined) => (n != null && n >= 1 ? n : 1)
  const countOf = (c: SpeedCount) => (c === 'STEP' ? known(steps) : c === 'HEAD' ? known(slots) : 1)
  return from === to ? cycle : (cycle * countOf(from)) / countOf(to)
}

/** A step's length, beats or seconds, in words. */
function stepLength(cycle: number, wallClock: boolean): string {
  return wallClock ? secondsWords(cycle) : beatsLabel(cycle)
}

/** The word for one of an FX's steps, from its `stepsFrom`: `colours` → `colour`; `step` without one. */
export function stepWord(stepsFrom: string | null | undefined): string {
  if (stepsFrom == null || stepsFrom === '') return 'step'
  return stepsFrom.endsWith('s') ? stepsFrom.slice(0, -1) : stepsFrom
}

/** A per-step speed as a chip says it: `1 beat/step`, `½ beat/step`, `0.5 s/step at 120 BPM`. */
export function perStepChip(cycle: number, wallClock: boolean): string {
  return wallClock ? wallClockChip(cycle, 'step') : `${beatsLabel(cycle)}/step`
}

/** A per-head speed as a chip says it (beats-everywhere plan §4): `1 beat/head`, `0.5 s/head at 120 BPM`. */
export function perHeadChip(cycle: number, wallClock: boolean): string {
  return wallClock ? wallClockChip(cycle, 'head') : `${beatsLabel(cycle)}/head`
}

/**
 * Whether a `cycle` is one head's (beats-everywhere plan D4): `timing: HEAD`, but for a cycle counted
 * per step, which already says how long a step is — the desk's `FxPhase.memberDivision`.
 */
export function countsPerHead(timing: string | null | undefined, unit: CycleUnit | null | undefined): boolean {
  return timing === 'HEAD' && unit !== 'STEP'
}

/**
 * A chip's hover: the time [cycle] takes at [bpm], named by what it counts — `0.5 s a step at 120
 * BPM` under `STEP`, `a head` under `HEAD`, else `a cycle`.
 */
export function cycleSecondsWords(
  cycle: number,
  wallClock: boolean,
  bpm: number,
  unit: CycleUnit | null | undefined,
  timing: string | null | undefined,
): string {
  const per = unit === 'STEP' ? 'step' : countsPerHead(timing, unit) ? 'head' : 'cycle'
  return `${secondsWords(cycleSeconds(cycle, wallClock, bpm))} a ${per} at ${bpmLabel(bpm)} BPM`
}

/** A per-step speed in the editor's words: `1 beat a colour`, `0.5 s a slot`. */
export function perStepWords(cycle: number, wallClock: boolean, word: string): string {
  return `${stepLength(cycle, wallClock)} a ${word}`
}

/**
 * The readout under `STEP` (§4): the step, the count and the cycle it comes to, and a step's seconds
 * at the running tempo — `1 beat a colour · 3 colours, 3 beats a cycle · 0.5 s a colour at 120 BPM`.
 */
export function perStepReadout(cycle: number, steps: number | null, wallClock: boolean, bpm: number, word: string): string {
  const parts = [perStepWords(cycle, wallClock, word)]
  if (steps != null && steps >= 1) {
    const whole = cycle * steps
    parts.push(`${steps} ${steps === 1 ? word : `${word}s`}, ${stepLength(whole, wallClock)} a cycle`)
  }
  parts.push(`${secondsWords(cycleSeconds(cycle, wallClock, bpm))} a ${word} at ${bpmLabel(bpm > 0 ? bpm : NATURAL_BPM)} BPM`)
  return parts.join(' · ')
}

/**
 * The readout under `HEAD` (beats-everywhere plan §4): a head, the count and the cycle it comes to,
 * and a head's seconds. The cycle is [slots] heads long, which names the places too where heads share
 * them — `1 beat a head · 8 heads in 4 places, 4 beats a cycle · 0.5 s a head at 120 BPM` — and
 * leaves the count out where the heads are unknown.
 */
export function perHeadReadout(cycle: number, heads: number | null, slots: number | null, wallClock: boolean, bpm: number): string {
  if (slots == null || slots < 1) return perStepReadout(cycle, null, wallClock, bpm, 'head')
  const count = heads ?? slots
  const places = count !== slots ? ` in ${slots} ${slots === 1 ? 'place' : 'places'}` : ''
  return [
    perStepWords(cycle, wallClock, 'head'),
    `${count} ${count === 1 ? 'head' : 'heads'}${places}, ${stepLength(cycle * slots, wallClock)} a cycle`,
    `${secondsWords(cycleSeconds(cycle, wallClock, bpm))} a head at ${bpmLabel(bpm > 0 ? bpm : NATURAL_BPM)} BPM`,
  ].join(' · ')
}

/**
 * An FX's Speed as a chip says it, with its unit resolved — `4 beats/cycle`, `8 beats/cycle · Own 96`
 * on its own tempo (fx-speed plan D3), the caller naming a master beside it. A running FX on Own tempo reports
 * `WALL_CLOCK`, the loop it runs on, and [ownBpm] is what says its cycle is still beats.
 *
 * **Null when the timing source is unknown** and the FX has no Own tempo, and callers then say
 * nothing about the speed: a palette whose stored `fxType` no longer resolves (an import carrying a
 * script FX this desk lacks) cannot say whether its `cycle` is beats or seconds, and a confident
 * `2 beats/cycle` for one that is `2 s/cycle at 120 BPM` is worse than an absent clause.
 *
 * Under [cycleUnit] `STEP` it says the step instead (beat-timing plan §4): `1 beat/step`; under
 * [timing] `HEAD` the head (beats-everywhere plan §4): `1 beat/head`.
 */
export function fxSpeedLabel(
  cycle: number,
  timingSource: string | null | undefined,
  ownBpm: number | null = null,
  cycleUnit: CycleUnit | null = null,
  timing: string | null = null,
): string | null {
  const chip = (wallClock: boolean) =>
    cycleUnit === 'STEP'
      ? perStepChip(cycle, wallClock)
      : countsPerHead(timing, cycleUnit)
        ? perHeadChip(cycle, wallClock)
        : cycleChip(cycle, wallClock)
  if (ownBpm != null) return `${chip(false)} · ${ownTempoLabel(ownBpm)}`
  if (timingSource == null) return null
  return chip(timingSource === 'WALL_CLOCK')
}

/** An Own tempo as a chip says it — `Own 96`. */
export function ownTempoLabel(bpm: number): string {
  return `Own ${bpmLabel(bpm)}`
}
