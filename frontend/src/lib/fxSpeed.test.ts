import { describe, expect, it } from 'vitest'
import vector from '../../../src/test/resources/fx/fxSpeed.fixture.json'
import {
  CYCLE_CHIPS,
  beatsLabel,
  cycleChip,
  cycleInCount,
  cycleInUnit,
  cycleOf,
  cycleSeconds,
  cycleSecondsWords,
  cycleTicks,
  faderCycle,
  faderSpeed,
  fxSpeedLabel,
  isPowerOfTwo,
  lengthNumber,
  parseLength,
  perHeadChip,
  perHeadReadout,
  perStepChip,
  perStepReadout,
  perStepWords,
  resolvedCycle,
  runningSpeed,
  speedAtPosition,
  speedAtSurfacePosition,
  speedCountOf,
  speedOf,
  speedReadout,
  stepCycle,
  stepCycleOf,
  stepSpeed,
  stepWord,
  stickSpeed,
  surfacePosition,
  surfaceSpeedWords,
  sliderTicks,
  trackPosition,
  wholeCycleOf,
} from './fxSpeed'
import type { SpeedCount } from './fxSpeed'
import { createTapCounter } from './tapTempo'

/**
 * The shared vector, `src/test/resources/fx/fxSpeed.fixture.json`, is read here and by lighting7's
 * `FxSpeedPhaseTest` (fx-speed plan P2): the snaps the desk glides at, the whole ticks a beat cycle
 * runs as, and the taps this window counts for a tempo no desk clock holds.
 */
describe('the shared vector', () => {
  it('says the same powers of two as the desk', () => {
    for (const { cycle, snapped } of vector.snaps) expect(isPowerOfTwo(cycle), `cycle ${cycle}`).toBe(snapped)
  })

  it('writes whole ticks, and reads the Speed that runs', () => {
    for (const { speed, cycle, ticks, runsAt, chip } of vector.speeds) {
      expect(cycleOf(speed, false), `×${speed}`).toBe(cycle)
      expect(cycleTicks(cycle), `×${speed}`).toBe(ticks)
      expect(runningSpeed(cycle, false)).toBeCloseTo(runsAt, 9)
      expect(cycleChip(cycle, false), `×${speed}`).toBe(chip)
    }
  })

  it('runs a step-timed cycle of whole ticks as those ticks, as the desk does', () => {
    for (let n = 1; n <= 1200; n += 7) for (let steps = 2; steps <= 16; steps++) expect(cycleTicks((n / 24) * steps)).toBe(n * steps)
    expect(cycleTicks(0.333)).toBe(7)
  })

  it("steps a detent as the desk's encoder does, stopping on a power of two it would pass", () => {
    for (const { speed, quarters, to } of vector.detents) {
      expect(stepSpeed(speed, quarters), `×${speed} ${quarters}`).toBeCloseTo(to, 12)
    }
  })

  it('reads a fader as the desk does, ×¼ to ×4 stuck at each power of two', () => {
    for (const { value, speed } of vector.faders) expect(faderSpeed(value), `at ${value}`).toBeCloseTo(speed, 12)
  })

  it('shows a Speed on a ring and a fader where the desk does', () => {
    for (const { speed, ring, fader } of vector.positions) {
      expect(surfacePosition(speed, true), `ring ×${speed}`).toBe(ring)
      expect(surfacePosition(speed, false), `fader ×${speed}`).toBe(fader)
    }
    // A ring reads back to the quarter octave it shows; a fader to within half a step.
    expect(speedAtSurfacePosition(68, true)).toBe(2)
    expect(speedAtSurfacePosition(84, true)).toBe(32)
    expect(speedAtSurfacePosition(84, true, 'STEP')).toBe(8)
    expect(speedAtSurfacePosition(64, false)).toBeCloseTo(1, 1)
  })

  it("works a surface in each FX's own count as the desk does", () => {
    for (const { value, count, wallClock, cycle } of vector.faderCycles) {
      expect(faderCycle(value, wallClock, count as SpeedCount), `fader at ${value} on ${count}`).toBeCloseTo(cycle, 12)
    }
    for (const { cycle, count, wallClock, ring, fader } of vector.countPositions) {
      const speed = runningSpeed(cycle, wallClock, count as SpeedCount)
      expect(surfacePosition(speed, true), `ring at ${cycle} on ${count}`).toBe(ring)
      expect(surfacePosition(speed, false), `fader at ${cycle} on ${count}`).toBe(fader)
    }
    for (const { cycle, count, wallClock, quarters, to } of vector.countDetents) {
      const unit = count as SpeedCount
      expect(stepCycle(cycle, quarters, wallClock, unit), `${cycle} on ${count}, ${quarters} detents`).toBeCloseTo(to, 12)
    }
  })

  it('says what a control shows of the lead in beats, never more exactly than it can', () => {
    expect(surfaceSpeedWords(64, false, false)).toBe('4 beats')
    expect(surfaceSpeedWords(64, false, false, 'STEP')).toBe('1 beat a step')
    expect(surfaceSpeedWords(96, false, false, 'HEAD')).toBe('½ beat a head')
    expect(surfaceSpeedWords(68, true, false)).toBe('2 beats')
    expect(surfaceSpeedWords(65, true, false)).toBe('about 3.4 beats')
    expect(surfaceSpeedWords(66, false, false)).toBe('4 beats')
    expect(surfaceSpeedWords(80, false, false)).toBe('about 2.8 beats')
    expect(surfaceSpeedWords(127, false, false)).toBe('1 beat or faster')
    expect(surfaceSpeedWords(0, false, false)).toBe('16 beats or slower')
    expect(surfaceSpeedWords(127, false, false, 'STEP')).toBe('¼ beat a step or faster')
    expect(surfaceSpeedWords(0, false, true)).toBe('8 s or slower')
    expect(surfaceSpeedWords(64, false, true, 'STEP')).toBe('1 s a step')
  })

  it('counts taps as the desk does', () => {
    for (const { times, bpm } of vector.taps) {
      const counter = createTapCounter()
      let last: number | null = null
      for (const t of times) last = counter.tap(t)
      if (bpm == null) expect(last, `taps ${times}`).toBeNull()
      else expect(last, `taps ${times}`).toBeCloseTo(bpm, 9)
    }
  })
})

describe('Speed per step (beat-timing plan D8)', () => {
  it("comes to the shared vector's cycle, ticks and words", () => {
    expect(vector.perSteps.length).toBeGreaterThan(0)
    for (const { perStep, steps, wallClock, cycle, chip, words, ...rest } of vector.perSteps) {
      const resolved = resolvedCycle(perStep, 'STEP', steps)
      expect(resolved, `${perStep} × ${steps}`).toBeCloseTo(cycle, 9)
      if ('ticks' in rest) expect(cycleTicks(resolved), `${perStep} × ${steps}`).toBe(rest.ticks)
      expect(perStepChip(perStep, wallClock)).toBe(chip)
      expect(perStepWords(perStep, wallClock, 'colour')).toBe(words)
      expect(resolvedCycle(perStep, 'CYCLE', steps)).toBe(perStep)
    }
  })

  it('writes a typed step as whole ticks, so any count of them is whole ticks', () => {
    expect(stepCycleOf(0.3, false)).toBe(7 / 24)
    expect(stepCycleOf(1, false)).toBe(1)
    expect(stepCycleOf(0.0001, false)).toBe(1 / 24)
    expect(stepCycleOf(0.3333, true)).toBe(0.333)
  })

  it('moves the unit keeping the cycle that runs', () => {
    expect(cycleInUnit(4, 'CYCLE', 'STEP', 5)).toBeCloseTo(0.8, 12)
    expect(cycleInUnit(0.8, 'STEP', 'CYCLE', 5)).toBeCloseTo(4, 12)
    expect(cycleInUnit(4, null, 'STEP', 3)).toBeCloseTo(4 / 3, 12)
    expect(cycleInUnit(4, null, 'CYCLE', 3)).toBe(4)
    expect(cycleInUnit(4, 'CYCLE', 'STEP', null)).toBe(4)
  })

  it("reads out the step, the count and the cycle, in the FX's own word", () => {
    expect(perStepReadout(1, 3, false, 120, 'colour')).toBe('1 beat a colour · 3 colours, 3 beats a cycle · 0.5 s a colour at 120 BPM')
    expect(perStepReadout(0.5, 1, false, 120, 'slot')).toBe('½ beat a slot · 1 slot, ½ beat a cycle · 0.25 s a slot at 120 BPM')
    expect(perStepReadout(2, null, false, 60, 'palette')).toBe('2 beats a palette · 2 s a palette at 60 BPM')
    expect(stepWord('colours')).toBe('colour')
    expect(stepWord(null)).toBe('step')
  })

  it('labels a chip per step (§4)', () => {
    expect(fxSpeedLabel(1, 'BEAT', null, 'STEP')).toBe('1 beat/step')
    expect(fxSpeedLabel(0.5, 'BEAT', 96, 'STEP')).toBe('½ beat/step · Own 96')
    expect(fxSpeedLabel(4, 'BEAT', null, 'CYCLE')).toBe('4 beats/cycle')
  })
})

describe('Count by: Head (beats-everywhere plan D4, D5)', () => {
  it('reads two stored fields as one count, a step winning over a head as the desk has it', () => {
    expect(speedCountOf(null, null)).toBe('CYCLE')
    expect(speedCountOf('CYCLE', 'HEAD')).toBe('HEAD')
    expect(speedCountOf(null, 'HEAD')).toBe('HEAD')
    expect(speedCountOf('STEP', 'HEAD')).toBe('STEP')
    expect(speedCountOf('STEP', 'CYCLE')).toBe('STEP')
  })

  it('moves between counts keeping the cycle that runs, a count it cannot know taken as one', () => {
    expect(cycleInCount(4, 'CYCLE', 'HEAD', null, 6)).toBeCloseTo(2 / 3, 12)
    expect(cycleInCount(1, 'HEAD', 'CYCLE', null, 6)).toBe(6)
    expect(cycleInCount(1, 'HEAD', 'STEP', 3, 6)).toBe(2)
    expect(cycleInCount(4, 'CYCLE', 'STEP', 3, null)).toBeCloseTo(4 / 3, 12)
    expect(cycleInCount(4, 'CYCLE', 'HEAD', null, null)).toBe(4)
    expect(cycleInCount(4, 'HEAD', 'STEP', 3, null)).toBeCloseTo(4 / 3, 12)
    expect(cycleInCount(4, 'HEAD', 'HEAD', null, 6)).toBe(4)
  })

  it('labels a chip per head, but for a cycle counted per step', () => {
    expect(perHeadChip(1, false)).toBe('1 beat/head')
    expect(perHeadChip(0.5, true)).toBe('0.5 s/head at 120 BPM')
    expect(fxSpeedLabel(1, 'BEAT', null, null, 'HEAD')).toBe('1 beat/head')
    expect(fxSpeedLabel(2, 'BEAT', 96, null, 'HEAD')).toBe('2 beats/head · Own 96')
    expect(fxSpeedLabel(1, 'BEAT', null, 'STEP', 'HEAD')).toBe('1 beat/step')
    expect(fxSpeedLabel(4, 'BEAT', null, null, 'CYCLE')).toBe('4 beats/cycle')
    expect(perStepReadout(1, 6, false, 120, 'head')).toBe('1 beat a head · 6 heads, 6 beats a cycle · 0.5 s a head at 120 BPM')
  })

  it('reads out the heads, and the places they share where the shape pairs them', () => {
    expect(perHeadReadout(1, 6, 6, false, 120)).toBe('1 beat a head · 6 heads, 6 beats a cycle · 0.5 s a head at 120 BPM')
    expect(perHeadReadout(1, 8, 4, false, 120)).toBe('1 beat a head · 8 heads in 4 places, 4 beats a cycle · 0.5 s a head at 120 BPM')
    expect(perHeadReadout(1, 6, 1, false, 120)).toBe('1 beat a head · 6 heads in 1 place, 1 beat a cycle · 0.5 s a head at 120 BPM')
    expect(perHeadReadout(1, null, null, false, 120)).toBe('1 beat a head · 0.5 s a head at 120 BPM')
  })

  it("says a hover's seconds a head under HEAD, a step under STEP, else a cycle", () => {
    expect(cycleSecondsWords(1, false, 120, null, 'HEAD')).toBe('0.5 s a head at 120 BPM')
    expect(cycleSecondsWords(1, false, 120, 'STEP', 'HEAD')).toBe('0.5 s a step at 120 BPM')
    expect(cycleSecondsWords(4, false, 120, null, null)).toBe('2 s a cycle at 120 BPM')
  })
})

describe('Speed is a view of the cycle (D1, D4)', () => {
  it('is four beats a cycle at ×1 on a beat FX, and two seconds on the wall clock', () => {
    expect(speedOf(4, false)).toBe(1)
    expect(speedOf(2, false)).toBe(2)
    expect(speedOf(2, true)).toBe(1)
    // Today's default for a new wall-clock FX, four seconds, reads ×½.
    expect(speedOf(4, true)).toBe(0.5)
    expect(cycleOf(1, true)).toBe(2)
  })

  it('clamps a Speed to ×1/512–×32', () => {
    expect(cycleOf(1000, false)).toBe(0.125)
    expect(cycleOf(1 / 10_000, false)).toBe(2048)
  })
})

describe('the slider', () => {
  it('sticks at a power of two, unless ⌥ is held', () => {
    expect(stickSpeed(1.05)).toBe(1)
    expect(stickSpeed(0.48)).toBe(0.5)
    expect(stickSpeed(1.05, true)).toBe(1.05)
    expect(stickSpeed(1.5)).toBe(1.5)
  })

  it('steps a quarter of an octave, stopping on a power of two it would pass', () => {
    expect(stepSpeed(1, 1)).toBeCloseTo(2 ** 0.25, 12)
    expect(stepSpeed(1, 4)).toBe(2)
    expect(stepSpeed(1, -4)).toBe(0.5)
    expect(stepSpeed(1.5, 4)).toBe(2)
    expect(stepSpeed(1.5, -4)).toBe(1)
  })

  it('runs ×1/16 to ×16 on a log scale, a Speed off it at the end it passed', () => {
    expect(trackPosition(1).position).toBeCloseTo(0.5, 12)
    expect(speedAtPosition(0.5)).toBeCloseTo(1, 12)
    expect(speedAtPosition(0)).toBeCloseTo(1 / 16, 12)
    expect(trackPosition(32)).toEqual({ position: 1, off: 'high' })
    expect(trackPosition(1 / 64)).toEqual({ position: 0, off: 'low' })
  })

  it('ticks the powers of two its labels leave, 64 beats to ¼ beat, or 32 s to ⅛ s', () => {
    expect(sliderTicks(false)).toEqual([0.25, 0.5, 32, 64])
    expect(sliderTicks(true)).toEqual([0.125, 0.25, 0.5, 32])
  })
})

describe('the whole cycle in beats (beats-everywhere plan D1, D2)', () => {
  it('offers ¼ to 16 beats', () => {
    expect(CYCLE_CHIPS).toEqual([0.25, 0.5, 1, 2, 4, 8, 16])
  })

  it('writes a typed length as whole ticks, within ⅛ to 2048 beats', () => {
    expect(wholeCycleOf(2, false)).toBe(2)
    expect(wholeCycleOf(16, false)).toBe(16)
    expect(wholeCycleOf(1 / 3, false)).toBe(8 / 24)
    expect(wholeCycleOf(0.79, false)).toBe(19 / 24)
    expect(wholeCycleOf(0.01, false)).toBe(0.125)
    expect(wholeCycleOf(5000, false)).toBe(2048)
  })

  it('writes seconds to the millisecond on the wall clock', () => {
    expect(wholeCycleOf(2, true)).toBe(2)
    expect(wholeCycleOf(1 / 3, true)).toBe(0.333)
  })
})

describe('the words', () => {
  it('writes a length’s number as the chips and the typed value do', () => {
    expect([0.25, 0.5, 1, 2, 16, 1 / 16, 2 / 3, 4 / 3, 0.8].map(lengthNumber)).toEqual(['¼', '½', '1', '2', '16', '1/16', '⅔', '1.33', '0.8'])
    expect([0.063, 0.0006, 0.8].map(lengthNumber)).toEqual(['0.063', '0.001', '0.8'])
  })

  it('reads a typed length in beats, or seconds on a wall-clock FX (beats-everywhere plan D1, D2)', () => {
    expect(parseLength('2', false)).toBe(2)
    expect(parseLength('½', false)).toBe(0.5)
    expect(parseLength('1 ½', false)).toBe(1.5)
    expect(parseLength('1/3', false)).toBeCloseTo(1 / 3, 12)
    expect(parseLength('0,5', false)).toBe(0.5)
    expect(parseLength('2 beats', false)).toBe(2)
    expect(parseLength('1 beat', false)).toBe(1)
    expect(parseLength('2 s', true)).toBe(2)
    expect(parseLength('2 seconds', true)).toBe(2)
    expect(parseLength('2 s', false)).toBeNull()
    expect(parseLength('2 beats', true)).toBeNull()
    expect(parseLength('×2', false)).toBeNull()
    expect(parseLength('fast', false)).toBeNull()
    expect(parseLength('0', false)).toBeNull()
    expect(parseLength('5000', false)).toBe(5000)
  })

  it('reads out the beats a cycle and its seconds at the tempo, never bars (beat-timing plan D14)', () => {
    expect(speedReadout(4, false, 132)).toBe('4 beats a cycle · 1.82 s at 132 BPM')
    expect(speedReadout(2, false, 128)).toBe('2 beats a cycle · 0.94 s at 128 BPM')
    expect(speedReadout(6, false, 120)).toBe('6 beats a cycle · 3 s at 120 BPM')
    expect(speedReadout(16, false, 120)).toBe('16 beats a cycle · 8 s at 120 BPM')
    // ×5 runs as 19 ticks.
    expect(speedReadout(cycleOf(5, false), false, 120)).toBe('0.79 beat a cycle · 0.4 s at 120 BPM')
    // A wall-clock FX has no beat.
    expect(speedReadout(2, true, 120)).toBe('2 s a cycle at 120 BPM')
    expect(cycleSeconds(4, true, 60)).toBe(8)
    expect([0.125, 1 / 16, 0.8, 1, 2, 4, 8, 16, 4 / 3].map(beatsLabel)).toEqual([
      '⅛ beat',
      '1/16 beat',
      '0.8 beat',
      '1 beat',
      '2 beats',
      '4 beats',
      '8 beats',
      '16 beats',
      '1.33 beats',
    ])
  })

  it('labels a chip in beats a cycle, with its Own tempo (D2, beat-timing plan D14)', () => {
    expect(fxSpeedLabel(4, 'BEAT')).toBe('4 beats/cycle')
    expect(fxSpeedLabel(8, 'BEAT', 96)).toBe('8 beats/cycle · Own 96')
    // A running FX on Own tempo reports the wall-clock loop it runs on; its cycle is still beats.
    expect(fxSpeedLabel(2, 'WALL_CLOCK', 120)).toBe('2 beats/cycle · Own 120')
    expect(fxSpeedLabel(4, 'WALL_CLOCK')).toBe('4 s/cycle at 120 BPM')
    expect(fxSpeedLabel(4, null)).toBeNull()
    expect(fxSpeedLabel(4, 'SOMETHING_NEW')).toBe('4 beats/cycle')
  })
})
