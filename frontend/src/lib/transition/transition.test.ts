import { describe, expect, it } from 'vitest'
import type { TransitionChange, TransitionTimes } from '@/api/transitionApi'
import { barOf, endsOf, fadeWords, percentOf, pictureOf, progressAt, rampPoints, scaleOf, storedTimes, ticksOf, valueAt } from './transition'
import { laneRowsOf, sourceWords } from './rows'
import { transitionRead } from '@/test/transition'

const times = (startMs: number, timeMs: number, over: Partial<TransitionTimes> = {}): TransitionTimes => ({ startMs, timeMs, curve: 'LINEAR', settingsAt: 'HALF', ...over })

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
      startFrom: { target: null },
      timeFrom: { target: lane.target },
      curveFrom: { target: null },
      settingsFrom: null,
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
