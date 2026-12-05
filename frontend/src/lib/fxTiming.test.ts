import { describe, expect, it } from 'vitest'
import {
  clampOwnBpm,
  followsNoMaster,
  headPresetOf,
  isOnNatural,
  isOnOwnTempo,
  isWallClock,
  newFxDirection,
  newFxDivision,
  newFxSpeed,
  presetDefaults,
  swappedTiming,
} from './fxTiming'

/** Fx-speed plan D3, D4: a beat FX follows a master or its own tempo; a wall-clock FX a rate master or Natural. */
describe('an FX’s timing', () => {
  it('reads Own tempo from the tempo alone', () => {
    expect(isOnOwnTempo({ ownBpm: 96 })).toBe(true)
    expect(isOnOwnTempo({ ownBpm: null })).toBe(false)
    expect(isOnOwnTempo({})).toBe(false)
  })

  it('reads a running Own tempo FX’s cycle as beats, though it reports the wall-clock loop', () => {
    expect(isWallClock({ ownBpm: 96 }, 'WALL_CLOCK')).toBe(false)
    expect(isWallClock({}, 'WALL_CLOCK')).toBe(true)
    expect(isWallClock({}, 'BEAT')).toBe(false)
    expect(isOnNatural({ ownBpm: 96 }, 'WALL_CLOCK')).toBe(false)
  })

  it('reads a wall-clock FX with no rate master as Natural', () => {
    expect(isOnNatural({ rateSpeedMasterUuid: null }, 'WALL_CLOCK')).toBe(true)
    expect(isOnNatural({}, 'WALL_CLOCK')).toBe(true)
    expect(isOnNatural({ rateSpeedMasterUuid: 'm2' }, 'WALL_CLOCK')).toBe(false)
  })

  it('says a beat FX with no master is on master 1, not free of one', () => {
    expect(followsNoMaster({ rateSpeedMasterUuid: null }, 'BEAT')).toBe(false)
    expect(followsNoMaster({}, null)).toBe(false)
    expect(followsNoMaster({ ownBpm: 120 }, 'BEAT')).toBe(true)
    expect(followsNoMaster({}, 'WALL_CLOCK')).toBe(true)
  })

  it('holds a typed tempo to the desk’s bounds', () => {
    expect(clampOwnBpm(96.04)).toBe(96)
    expect(clampOwnBpm(5)).toBe(20)
    expect(clampOwnBpm(400)).toBe(300)
  })
})

/** Terminology plan D24: an FX that bounces starts at its own half bar, Bounce; every other one bar, Forward. */
describe('a new FX\'s cycle and Direction', () => {
  const sweep = { defaultCycle: 2, defaultDirection: 'BOUNCE' }
  const sine = { defaultCycle: 4, defaultDirection: 'FORWARD' }

  it('is its type\'s own, else one bar and Forward', () => {
    expect([newFxDivision(sweep), newFxDirection(sweep)]).toEqual([2, 'BOUNCE'])
    expect([newFxDivision({}), newFxDirection({})]).toEqual([4, 'FORWARD'])
    expect([newFxDivision(undefined), newFxDirection({ defaultDirection: 'SIDEWAYS' })]).toEqual([4, 'FORWARD'])
  })

  it('follows a swap where it stood at the old type\'s default, and stays where the operator put it', () => {
    expect(swappedTiming({ cycle: 4, direction: 'FORWARD' }, sine, sweep, true)).toEqual({ cycle: 2, direction: 'BOUNCE' })
    expect(swappedTiming({ cycle: 8, direction: 'BACKWARD' }, sine, sweep, true)).toEqual({ cycle: 8, direction: 'BACKWARD' })
    expect(swappedTiming({ cycle: 8, direction: 'FORWARD' }, sine, sweep, false)).toEqual({ cycle: 2, direction: 'BOUNCE' })
  })

  it('is one beat a step on a step FX, whatever its type\'s default, and a preset\'s cycle counts what it says, the whole cycle where it says nothing (beat-timing plan D10)', () => {
    const chase = { stepsFrom: 'colours', defaultCycle: 4 }
    expect(newFxSpeed(chase)).toEqual({ cycle: 1, cycleUnit: 'STEP' })
    expect(newFxSpeed(chase, { cycle: null })).toEqual({ cycle: 1, cycleUnit: 'STEP' })
    expect(newFxSpeed(chase, { cycle: 4 })).toEqual({ cycle: 4, cycleUnit: 'CYCLE' })
    expect(newFxSpeed(chase, { cycle: 2, cycleUnit: 'STEP' })).toEqual({ cycle: 2, cycleUnit: 'STEP' })
    expect(newFxSpeed(sweep)).toEqual({ cycle: 2 })
    expect(newFxSpeed(sweep, { cycle: 8 })).toEqual({ cycle: 8 })
  })

  it('takes a step preset\'s unit with its cycle on a swap that lands on the preset\'s cycle', () => {
    const colourFade = presetDefaults({ defaultCycle: 4 }, { cycle: 2, cycleUnit: 'STEP' })
    expect(swappedTiming({ cycle: 4, direction: 'FORWARD' }, sine, colourFade, true)).toEqual({
      cycle: 2,
      direction: 'FORWARD',
      cycleUnit: 'STEP',
    })
    expect(swappedTiming({ cycle: 8, direction: 'FORWARD' }, sine, colourFade, true)).toEqual({ cycle: 8, direction: 'FORWARD' })
    expect(swappedTiming({ cycle: 4, direction: 'FORWARD' }, sine, presetDefaults(sine, { cycle: 8 }), true)).toEqual({
      cycle: 8,
      direction: 'FORWARD',
    })
  })

  it('starts a head preset one cycle a head, and its timing comes and goes with its cycle on a swap (beats-everywhere plan D6, D7)', () => {
    const chasePreset = { cycle: 1, timing: 'HEAD' as const }
    expect(newFxSpeed(sine, chasePreset)).toEqual({ cycle: 1, timing: 'HEAD' })
    expect(presetDefaults(sine, chasePreset)).toEqual({ defaultCycle: 1, defaultDirection: 'FORWARD', defaultCycleUnit: undefined, defaultTiming: 'HEAD' })
    // Named without a cycle, a timing is not the preset's: the loader refuses that.
    expect(newFxSpeed(sine, { timing: 'HEAD' })).toEqual({ cycle: 4 })
    const chase = presetDefaults(sine, chasePreset)
    // Onto the Chase from a Sine at its own four beats: one beat a head.
    expect(swappedTiming({ cycle: 4, direction: 'FORWARD', timing: 'CYCLE' }, sine, chase, true)).toEqual({ cycle: 1, direction: 'FORWARD', timing: 'HEAD' })
    // Off it at its own beat: the whole cycle again.
    expect(swappedTiming({ cycle: 1, direction: 'FORWARD', timing: 'HEAD' }, chase, sine, true)).toEqual({ cycle: 4, direction: 'FORWARD', timing: 'CYCLE' })
    // A speed the operator chose stays, and so does what it counts.
    expect(swappedTiming({ cycle: 2, direction: 'FORWARD', timing: 'HEAD' }, chase, sine, true)).toEqual({ cycle: 2, direction: 'FORWARD' })
    // A head count the operator chose on a Sine stays through a fresh start.
    expect(swappedTiming({ cycle: 4, direction: 'FORWARD', timing: 'HEAD' }, sine, sweep, true)).toEqual({ cycle: 2, direction: 'BOUNCE' })
  })

  it('finds the head preset a running FX still runs at, where the picker remembers none', () => {
    const presets = [
      { name: 'Strobe', attribute: 'dimmer' },
      { name: 'Chase', attribute: 'dimmer', cycle: 1, timing: 'HEAD' as const },
    ]
    expect(headPresetOf(presets, { attribute: 'dimmer', cycle: 1, timing: 'HEAD' })?.name).toBe('Chase')
    expect(headPresetOf(presets, { attribute: 'dimmer', cycle: 2, timing: 'HEAD' })).toBeUndefined()
    expect(headPresetOf(presets, { attribute: 'zoom', cycle: 1, timing: 'HEAD' })).toBeUndefined()
    expect(headPresetOf(presets, { attribute: 'dimmer', cycle: 1, timing: 'CYCLE' })).toBeUndefined()
    expect(headPresetOf(presets, { attribute: 'dimmer', cycle: 1, timing: 'HEAD', cycleUnit: 'STEP' })).toBeUndefined()
  })
})
