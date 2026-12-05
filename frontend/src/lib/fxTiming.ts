/**
 * An effect's timing (fx-speed plan D3, D4): it follows a speed master, or runs on its own clock.
 * The desk owns the rule (lighting7 `fx/FxTimingChoice.kt`); this is the reading the editor and the
 * chips need, and nothing here resolves a tempo the desk would not.
 *
 * - A **beat** effect's `cycle` is beats, of its speed master or of its own tempo, `ownBpm`
 *   (20–300), which it carries in place of a master.
 * - A **wall-clock** effect's `cycle` is seconds. With no rate master it is on *Natural*, a fixed
 *   120 BPM; a master is its rate master, which scales the cycle by `bpm / 120`. It never has an
 *   `ownBpm`.
 */

import type { FxDirection, Timing } from '@/api/fxApi'
import type { CycleUnit } from '@/lib/fxSpeed'

/** The fields a stored or running effect carries its timing in. */
export interface FxTimingFields {
  ownBpm?: number | null
  rateSpeedMasterUuid?: string | null
}

/** The bounds of an Own tempo, the desk's. */
export const OWN_BPM_MIN = 20
export const OWN_BPM_MAX = 300
/** An Own tempo with no master's tempo to start from. */
export const OWN_BPM_DEFAULT = 120

/** A beat effect on its own tempo. */
export function isOnOwnTempo(effect: FxTimingFields): boolean {
  return effect.ownBpm != null
}

/**
 * Is [effect]'s `cycle` seconds? [timingSource] is the effect type's — the library entry's, a
 * palette's resolved one — or a running effect's loop, which reads `WALL_CLOCK` for a beat effect on
 * its own tempo too; its `ownBpm` tells the two apart.
 */
export function isWallClock(effect: FxTimingFields, timingSource: string | null | undefined): boolean {
  return timingSource === 'WALL_CLOCK' && effect.ownBpm == null
}

/** A wall-clock effect with no rate master: *Natural*. */
export function isOnNatural(effect: FxTimingFields, timingSource: string | null | undefined): boolean {
  return isWallClock(effect, timingSource) && effect.rateSpeedMasterUuid == null
}

/** Follows no master: on its own tempo, or on Natural. */
export function followsNoMaster(effect: FxTimingFields, timingSource: string | null | undefined): boolean {
  return isOnOwnTempo(effect) || isOnNatural(effect, timingSource)
}

/** A tempo as the chips say it: whole BPM, a tenth where it has one. */
export function bpmLabel(bpm: number): string {
  return String(Math.round(bpm * 10) / 10)
}

/** A typed Own tempo within the desk's bounds, a tenth of a BPM at most. */
export function clampOwnBpm(bpm: number): number {
  return Math.min(OWN_BPM_MAX, Math.max(OWN_BPM_MIN, Math.round(bpm * 10) / 10))
}

/** A new effect's division (venue-visit plan D16): four beats. A wall-clock effect reads it as four seconds. */
export const NEW_FX_DIVISION = 4

/** What an FX type or preset says a new one of it runs at. */
export interface FxDefaults {
  defaultCycle?: number
  defaultDirection?: string
  /** What [defaultCycle] counts, where a preset names it. */
  defaultCycleUnit?: CycleUnit | null
  /** Whether [defaultCycle] is a head's (beats-everywhere plan D7), where a preset names it. */
  defaultTiming?: Timing | null
}

/**
 * What a picker preset starts at (fx-settings plan D4): its own cycle and Direction, else its FX's —
 * so the *Focus Pull* preset bounces at two beats, as Focus Pull did.
 */
export function presetDefaults(
  entry: FxDefaults | null | undefined,
  preset: { cycle?: number | null; direction?: string | null; cycleUnit?: CycleUnit | null; timing?: Timing | null } | null | undefined,
): FxDefaults {
  return {
    defaultCycle: preset?.cycle ?? entry?.defaultCycle,
    defaultDirection: preset?.direction ?? entry?.defaultDirection,
    defaultCycleUnit: preset?.cycle != null ? preset.cycleUnit : undefined,
    defaultTiming: preset?.cycle != null ? preset.timing : undefined,
  }
}

/**
 * The preset a running FX that counts heads was started from, where the picker no longer remembers
 * it: the first of [presets] on its attribute naming `timing: HEAD` at the cycle it still runs at. A
 * swap reads it as [presetDefaults]' preset, so a Chase picked before the picker was closed counts
 * the whole cycle again on a type that names no head.
 */
export function headPresetOf<P extends { attribute: string; cycle?: number | null; timing?: Timing | null }>(
  presets: readonly P[] | null | undefined,
  fx: { attribute: string; cycle?: number | null; timing?: Timing | null; cycleUnit?: CycleUnit | null } | null | undefined,
): P | undefined {
  if (fx == null || fx.timing !== 'HEAD' || fx.cycleUnit === 'STEP') return undefined
  return presets?.find((p) => p.timing === 'HEAD' && p.cycle != null && p.cycle === fx.cycle && p.attribute === fx.attribute)
}

/**
 * A new FX's division: its type's own default (two beats for the FX that bounce, terminology plan
 * D24), else [NEW_FX_DIVISION].
 */
export function newFxDivision(entry: FxDefaults | null | undefined): number {
  return entry?.defaultCycle ?? NEW_FX_DIVISION
}

/** A new step FX's cycle (beat-timing plan D10): one beat a step, the desk's `CycleUnit.NEW_STEP_CYCLE`. */
export const NEW_STEP_CYCLE = 1

/**
 * A new FX's cycle and what it counts (beat-timing plan D10). On a step FX: [preset]'s cycle in its
 * unit (`CYCLE` where it names none), else one beat a step; the type's `defaultCycle` is not read.
 * On any other: [newFxDivision] of the preset's or the type's, a head's where the preset names
 * `timing: HEAD` (beats-everywhere plan D6, D7).
 */
export function newFxSpeed(
  entry: (FxDefaults & { stepsFrom?: string | null }) | null | undefined,
  preset?: { cycle?: number | null; cycleUnit?: CycleUnit | null; timing?: Timing | null } | null,
): { cycle: number; cycleUnit?: CycleUnit; timing?: Timing } {
  if (entry?.stepsFrom == null) {
    return {
      cycle: newFxDivision({ defaultCycle: preset?.cycle ?? entry?.defaultCycle }),
      ...(preset?.cycle != null && preset.timing === 'HEAD' ? { timing: 'HEAD' as const } : {}),
    }
  }
  return preset?.cycle == null
    ? { cycle: NEW_STEP_CYCLE, cycleUnit: 'STEP' }
    : { cycle: preset.cycle, cycleUnit: preset.cycleUnit ?? 'CYCLE' }
}

/** A new FX's Direction: its type's own default, Bounce for the FX that bounce, else Forward. */
export function newFxDirection(entry: FxDefaults | null | undefined): FxDirection {
  const named = entry?.defaultDirection
  return named === 'BACKWARD' || named === 'BOUNCE' ? named : 'FORWARD'
}

/**
 * The division and Direction an FX swapped for another type keeps: each carries over, unless it
 * still stands at the old type's own default, when it takes the new type's — so a Sine Wave swapped
 * for a Sweep bounces at two beats, as a new Sweep does, and a division or Direction the operator
 * chose stays theirs. [sameUnit] false (a beat FX for a wall-clock one) starts the division afresh.
 * A new type's division taken with the unit [to] names comes with that `cycleUnit`. A division started
 * afresh takes [to]'s `timing` too, unless the operator's differed from [from]'s own (beats-everywhere
 * plan D7), so a Chase swapped for a Sine counts the whole cycle again; `timing` is answered only where
 * it moves.
 */
export function swappedTiming(
  prev: { cycle?: number | null; direction?: FxDirection | null; timing?: Timing | null },
  from: FxDefaults | null | undefined,
  to: FxDefaults | null | undefined,
  sameUnit: boolean,
): { cycle: number; direction: FxDirection; cycleUnit?: CycleUnit; timing?: Timing } {
  const division = prev.cycle
  const direction = prev.direction ?? 'FORWARD'
  const fresh = !sameUnit || division == null || division === newFxDivision(from)
  const timing = prev.timing ?? 'CYCLE'
  const nextTiming = fresh && timing === (from?.defaultTiming ?? 'CYCLE') ? (to?.defaultTiming ?? 'CYCLE') : timing
  return {
    cycle: fresh || division == null ? newFxDivision(to) : division,
    direction: direction === newFxDirection(from) ? newFxDirection(to) : direction,
    ...(fresh && to?.defaultCycleUnit != null ? { cycleUnit: to.defaultCycleUnit } : {}),
    ...(nextTiming !== timing ? { timing: nextTiming } : {}),
  }
}
