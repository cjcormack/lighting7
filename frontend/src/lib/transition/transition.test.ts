import { describe, expect, it } from 'vitest'
import type { TransitionChange } from '@/api/transitionApi'
import { barOf, endsOf, fadeWords, percentOf, pictureOf, progressAt, rampPoints, scaleOf, spanOf, stepsDrawn, storedTimes, ticksOf, valueAt, valueOver } from './transition'
import { laneRowsOf, sourceWords } from './rows'
import { times, transitionRead, transitionReadWithFx } from '@/test/transition'

describe('along the track', () => {
  it('scales to a little past the last end, on whole ticks', () => {
    expect(scaleOf([5_000, 7_000])).toEqual({ spanMs: 8_000, tickMs: 1_000 })
    expect(ticksOf({ spanMs: 2_000, tickMs: 500 })).toEqual([0, 500, 1_000, 1_500, 2_000])
  })

  it('has at least a second to draw in where everything snaps', () => {
    expect(scaleOf([0]).spanMs).toBeGreaterThanOrEqual(1_000)
  })

  it('puts a bar where its lane starts, as wide as it runs, and a time outside at the edge', () => {
    const scale = { spanMs: 8_000, tickMs: 1_000 }
    expect(barOf(scale, times(2_000, 4_000))).toEqual({ left: 25, width: 50 })
    expect(percentOf(scale, -5)).toBe(0)
    expect(percentOf(scale, 9_000)).toBe(100)
  })

  it('counts the follow, a head apart and a move in the dark among the ends', () => {
    const read = transitionRead({ followMs: 9_000 })
    expect(Math.max(...endsOf(read))).toBe(11_000)
  })
})

describe('what a lane is doing', () => {
  const level = (over: Partial<TransitionChange> = {}): TransitionChange => ({
    attribute: 'dimmer',
    name: 'Intensity',
    how: 'FADE',
    from: { text: '0%', level: 0 },
    to: { text: '100%', level: 255 },
    ...over,
  })

  it('waits for the start, goes on the curve and stays at the end', () => {
    expect(progressAt(times(1_000, 2_000), 999)).toBe(0)
    expect(progressAt(times(1_000, 2_000), 2_000)).toBe(0.5)
    expect(progressAt(times(1_000, 2_000), 3_000)).toBe(1)
    expect(progressAt(times(1_000, 0), 1_000)).toBe(1)
  })

  it('reads a level part way', () => {
    expect(valueAt(level(), times(0, 1_000), 500)?.text).toBe('50%')
    expect(valueAt(level(), times(500, 1_000), 400)?.text).toBe('0%')
  })

  it('reads a range while the heads differ', () => {
    const change = level({ from: { text: '0–50%', level: 0, levelMax: 128 }, to: { text: '100%', level: 255 } })
    expect(valueAt(change, times(0, 1_000), 500)?.text).toBe('50–75%')
  })

  it('reads the colour along its path', () => {
    const change = level({ from: { text: 'Red', colour: '#ff0000' }, to: { text: 'Blue', colour: '#0000ff' }, paths: [['#ff0000', '#800080', '#0000ff']] })
    expect(valueAt(change, times(0, 1_000), 500)).toEqual({ text: '#800080', colour: '#800080' })
    expect(valueAt(change, times(0, 1_000), 1_000)?.text).toBe('Blue')
  })

  it('steps at its moment, and reads nothing where nothing set it', () => {
    const change = level({ how: 'AT_GO', atMs: 0, from: null })
    expect(valueAt(change, times(0, 1_000), 0)?.text).toBe('100%')
    const late = level({ how: 'AT_END', atMs: 800, to: null })
    expect(valueAt(late, times(0, 1_000), 799)?.text).toBe('0%')
    expect(valueAt(late, times(0, 1_000), 800)).toBeNull()
  })

  it('is already there where it was set in the dark', () => {
    expect(valueAt(level({ how: 'IN_PLACE' }), times(0, 1_000), 0)?.text).toBe('100%')
  })

  it('draws a ramp flat before its bar and after it', () => {
    const points = rampPoints({ spanMs: 4_000, tickMs: 1_000 }, times(1_000, 2_000), 0, 1).split(' ')
    expect(points[0]).toBe('0,100.0')
    expect(points[1]).toBe('25.00,100.0')
    expect(points[points.length - 2]).toBe('75.00,0.0')
    expect(points[points.length - 1]).toBe('100,0.0')
  })
})

describe('words and the small picture', () => {
  it('says the whole length only where it is not the fade', () => {
    expect(fadeWords(5_000, 7_000)).toBe('5.0s · 7.0s in all')
    expect(fadeWords(5_000, 5_000)).toBe('5.0s')
    expect(fadeWords(null, 1_500)).toBe('SNAP · 1.5s in all')
  })

  it('draws each kind across the whole length', () => {
    expect(pictureOf([{ kind: 'UP', startMs: 0, endMs: 5_000 }, { kind: 'COLOUR', startMs: 5_000, endMs: 10_000 }], 10_000)).toEqual([
      { kind: 'UP', left: 0, width: 50 },
      { kind: 'COLOUR', left: 50, width: 50 },
    ])
  })
})

describe('stored lanes', () => {
  it('takes each field from the lane, then its kind, then the cue', () => {
    const wide = { kind: 'UP', startMs: 500, curve: 'QUAD_IN' } as const
    const lane = { kind: 'UP', target: { type: 'group', key: 'front' }, timeMs: 3_000 } as const
    expect(storedTimes(lane, [wide, lane], { fadeMs: 2_000, curve: 'LINEAR' })).toEqual({
      startMs: 500,
      timeMs: 3_000,
      curve: 'QUAD_IN',
      settingsAt: 'HALF',
      perHeadMs: 0,
      order: 'NORMAL',
      colourPath: 'STRAIGHT',
      startFrom: { target: null },
      timeFrom: { target: lane.target },
      curveFrom: { target: null },
      settingsFrom: null,
      perHeadFrom: null,
      orderFrom: null,
      pathFrom: null,
    })
  })
})

describe('the rows', () => {
  const rows = laneRowsOf(transitionRead(), new Map())

  it('lists the kinds that change or have a lane, their targets, then scenery and Move in dark', () => {
    expect(rows.map((r) => `${'  '.repeat(r.depth)}${r.label}`)).toEqual([
      'Intensity up',
      '  Front',
      '    Hex 4',
      'Colour',
      '  Hex 1',
      'Position',
      'House tabs',
      'Spot 1',
    ])
  })

  it('says what each goes between, and why a kind with a lane has nothing under it', () => {
    const subs = Object.fromEntries(rows.map((r) => [r.label, r.sub]))
    expect(subs['Front']).toBe('20% → 80% · 3 of 4')
    expect(subs['Position']).toBe('Nothing changes')
    expect(subs['Spot 1']).toBe('Position in the dark for Q3')
  })

  it('names the effects that come and go under their kind, by the lane they share, and those that run on', () => {
    const effects = laneRowsOf(transitionReadWithFx(), new Map()).filter((r) => r.kind?.startsWith('FX') || r.throughout)
    expect(effects.map((r) => [`${'  '.repeat(r.depth)}${r.label}`, r.sub, r.own])).toEqual([
      ['FX in', '', false],
      ['  Wave, Strobe', 'Wash · Spot, Wash', true],
      ['  Wave', 'Spot', false],
      ['FX out', '', false],
      ['  Chase', 'Spot', false],
      ['Pulse', 'Hex 1 · runs through', true],
    ])
    expect(effects.at(-1)).toMatchObject({ kind: null, times: { startMs: 0, timeMs: 8_000 } })
  })

  it('says a target with an effects lane has no effect of either cue', () => {
    const read = transitionRead()
    const kinds = read.kinds.map((k) => (k.kind === 'FX_IN' ? { ...k, rows: [{ target: { type: 'group', key: 'wash' } as const, name: 'wash', own: true, times: times(0, 100) }] } : k))
    expect(laneRowsOf({ ...read, kinds }, new Map()).find((r) => r.id === 'FX_IN|group|wash')).toMatchObject({ label: 'wash', sub: 'Nothing changes' })
  })

  it('nests a fixture’s cells under it, inside its group', () => {
    const read = transitionRead()
    const cell = { target: { type: 'fixture', key: 'hex-4.cell-1' }, name: 'Cell 1', times: times(0, 20_000) } as const
    read.kinds[0].rows![0].rows![0].rows = [cell]
    expect(laneRowsOf(read, new Map()).find((r) => r.label === 'Cell 1')?.depth).toBe(3)
    expect(Math.max(...endsOf(read))).toBe(20_000)
  })

  it('says only what a piece of scenery changes', () => {
    const read = transitionRead({
      scenery: [{ elementUuid: 'tabs', name: 'House tabs', from: { open: 0, visible: true }, to: { open: 1, visible: true }, timeMs: 4_000 }],
    })
    expect(laneRowsOf(read, new Map()).find((r) => r.label === 'House tabs')?.sub).toBe('closed → drawn')
  })

  it('says where a field comes from', () => {
    const row = { kind: 'UP', target: { type: 'group', key: 'front' } } as const
    expect(sourceWords(null, row)).toBe('the cue')
    expect(sourceWords({ target: null }, row)).toBe('Intensity up')
    expect(sourceWords({ target: { type: 'group', key: 'front' } }, row)).toBe('set here')
    expect(sourceWords({ target: { type: 'group', key: 'all' } }, row)).toBe('all')
  })
})

describe('heads that start one after another', () => {
  const later = times(1_000, 2_000, { perHeadMs: 500 })
  const up: TransitionChange = { attribute: 'dimmer', name: 'Intensity', how: 'FADE', from: { text: '0%', level: 0 }, to: { text: '100%', level: 255 } }

  it('runs from the first head’s start to the last one’s end', () => {
    expect(spanOf({ times: later, steps: [2, 1, 0] })).toEqual({ startMs: 1_000, timeMs: 3_000 })
    expect(spanOf({ times: later, steps: [3] })).toEqual({ startMs: 2_500, timeMs: 2_000 })
    expect(spanOf({ times: later })).toEqual({ startMs: 1_000, timeMs: 2_000 })
  })

  it('reads their range of levels while they differ, and one value once they agree', () => {
    expect(valueOver(up, later, [0, 1, 2], 2_000)).toEqual({ text: '0–50%', level: 0, levelMax: 127 })
    expect(valueOver(up, later, [0, 1, 2], 900)?.text).toBe('0%')
    expect(valueOver(up, later, [0, 1, 2], 4_000)?.text).toBe('100%')
  })

  it('reads Mixed while a setting has changed on some, each half way along its own', () => {
    const gobo: TransitionChange = { attribute: 'gobo', name: 'Gobo', how: 'STEP', atMs: 2_000, from: { text: 'Open' }, to: { text: 'Dots' } }
    expect([1_999, 2_000, 2_500].map((ms) => valueOver(gobo, later, [0, 1], ms)?.text)).toEqual(['Open', 'Mixed', 'Dots'])
  })

  it('counts a value only one cue sets as landing on every head together', () => {
    const lands: TransitionChange = { ...up, how: 'AT_GO', atMs: 0 }
    expect(valueOver(lands, later, [0, 1], 0)?.text).toBe('100%')
  })
})

describe('stepsDrawn', () => {
  it('keeps every head up to the most, then the places that differ', () => {
    expect(stepsDrawn([1, 0, 1], 3)).toEqual([1, 0, 1])
    expect(stepsDrawn([2, 1, 0, 1, 2], 3)).toEqual([0, 1, 2])
  })

  it('samples evenly from the first place to the last, wherever those heads stand', () => {
    const steps = [29, ...Array.from({ length: 29 }, (_, i) => i)]
    const drawn = stepsDrawn(steps, 24)
    expect(new Set(drawn).size).toBe(24)
    expect([drawn[0], drawn[23]]).toEqual([0, 29])
  })
})
