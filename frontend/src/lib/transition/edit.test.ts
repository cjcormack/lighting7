import { describe, expect, it } from 'vitest'
import type { TransitionLane } from '@/api/cuesApi'
import type { CueTransition } from '@/api/transitionApi'
import { times, TRANSITION_FX_LANES, TRANSITION_LANES, transitionRead, transitionReadWithFx } from '@/test/transition'
import { drawnWith, editsOf, linesOf, movedBy, parseLaneTime, parsePerHead, parseStretch, snapped, withEdits, withoutLanes } from './edit'
import { laneRowsOf } from './rows'

const FRONT = { type: 'group', key: 'front' } as const
const CUE = { fadeMs: 5_000, curve: 'LINEAR' } as const
const rowsOf = (read: CueTransition) => laneRowsOf(read, new Map())
const rowOf = (read: CueTransition, id: string) => rowsOf(read).find((r) => r.id === id)!
const drawn = (lanes: readonly TransitionLane[], cue: { fadeMs: number; curve: 'LINEAR' } = CUE) => drawnWith(transitionRead(), lanes, cue)
const starts = (read: CueTransition, ids: string[]) => ids.map((id) => rowOf(read, id).times.startMs)

describe('withEdits', () => {
  it('writes the fields given, clears a null, and drops a lane left empty', () => {
    const lanes = withEdits(TRANSITION_LANES, [{ kind: 'UP', target: FRONT, timeMs: 3_000 }, { kind: 'POSITION', startMs: null }, { kind: 'BEAM', settingsAt: 'END' }])
    expect(lanes).toEqual([
      { kind: 'UP', target: FRONT, startMs: 2_000, timeMs: 3_000 },
      { kind: 'BEAM', settingsAt: 'END' },
    ])
  })

  it('takes away the lane of a kind and target, and no other of the kind', () => {
    expect(withoutLanes(TRANSITION_LANES, [{ kind: 'UP' }])).toEqual(TRANSITION_LANES)
    expect(withoutLanes(TRANSITION_LANES, [{ kind: 'UP', target: FRONT }])).toEqual([{ kind: 'POSITION', startMs: 1_000 }])
  })
})

describe('drawnWith', () => {
  it('is the desk’s own read where the lanes are the ones it read', () => {
    const read = transitionRead()
    expect(drawnWith(read, TRANSITION_LANES, CUE)).toBe(read)
  })

  it('carries a group’s new start to the head that inherits it, and not to one with its own', () => {
    const moved = withEdits(TRANSITION_LANES, [{ kind: 'UP', target: FRONT, startMs: 3_000 }])
    expect(starts(drawn(moved), ['UP', 'UP|group|front', 'UP|fixture|hex-4'])).toEqual([0, 3_000, 3_000])
    const own = withEdits(moved, [{ kind: 'UP', target: { type: 'fixture', key: 'hex-4' }, startMs: 500 }])
    expect(starts(drawn(own), ['UP|group|front', 'UP|fixture|hex-4'])).toEqual([3_000, 500])
    expect(rowOf(drawn(own), 'UP|fixture|hex-4').own).toBe(true)
  })

  it('goes back to the kind’s, then the cue’s, where a lane is taken away', () => {
    const kind = withEdits(withoutLanes(TRANSITION_LANES, [{ kind: 'UP', target: FRONT }]), [{ kind: 'UP', startMs: 700 }])
    const row = rowOf(drawn(kind), 'UP|group|front')
    expect(row.times).toMatchObject({ startMs: 700, timeMs: 5_000, startFrom: { target: null }, timeFrom: null })
    expect(row.own).toBe(false)
    expect(starts(drawn([]), ['UP|group|front'])).toEqual([0])
    expect(rowsOf(drawn([])).some((r) => r.id === 'POSITION')).toBe(false)
  })

  it('works out the whole length again, from what moves', () => {
    expect(drawn(withEdits(TRANSITION_LANES, [{ kind: 'UP', target: FRONT, timeMs: 8_000 }])).lengthMs).toBe(10_000)
    expect(drawn(withEdits(TRANSITION_LANES, [{ kind: 'POSITION', startMs: 60_000 }])).lengthMs).toBe(7_000)
    expect(drawn([], { fadeMs: 3_000, curve: 'LINEAR' }).lengthMs).toBe(3_000)
  })

  it('moves a setting’s change with its lane', () => {
    const read = transitionRead()
    const beam = { type: 'fixture', key: 'spot' } as const
    const stepped: CueTransition = {
      ...read,
      kinds: read.kinds.map((k) =>
        k.kind === 'BEAM' ? { ...k, rows: [{ target: beam, name: 'Spot', times: k.times, changes: [{ attribute: 'gobo', name: 'Gobo', how: 'STEP', atMs: 2_500 }] }] } : k,
      ),
    }
    const at = (lanes: TransitionLane[]) => rowOf(drawnWith(stepped, lanes, CUE), 'BEAM|fixture|spot').changes[0].atMs
    expect(at([{ kind: 'BEAM', startMs: 1_000 }])).toBe(3_500)
    expect(at([{ kind: 'BEAM', startMs: 1_000, settingsAt: 'END' }])).toBe(6_000)
  })
})

describe('effects', () => {
  const read = transitionReadWithFx()
  const WASH = { type: 'group', key: 'wash' } as const

  it('come and go on their own lanes, which count in the length', () => {
    expect(drawnWith(read, TRANSITION_FX_LANES, CUE)).toBe(read)
    const late = drawnWith(read, withEdits(TRANSITION_FX_LANES, [{ kind: 'FX_IN', target: WASH, startMs: 9_000 }, { kind: 'FX_OUT', timeMs: 500 }]), CUE)
    expect(starts(late, ['FX_IN|group|wash', 'FX_IN|fixture|spot'])).toEqual([9_000, 0])
    expect(rowOf(late, 'FX_OUT|fixture|spot').times).toMatchObject({ timeMs: 500, timeFrom: { target: null } })
    expect(late.lengthMs).toBe(14_000)
    expect(rowOf(late, 'runs|0').times.timeMs).toBe(14_000)
  })

  it('are edited as any lane, but for one that runs on, which snaps nothing', () => {
    const rows = rowsOf({ ...read, lengthMs: 9_300 })
    expect(editsOf(rows, new Set(['FX_IN|fixture|spot', 'runs|0']), () => ({ startMs: 700 }))).toEqual([{ kind: 'FX_IN', target: { type: 'fixture', key: 'spot' }, startMs: 700 }])
    expect(linesOf(rows, new Set(['FX_IN']), { fadeMs: 5_000, followMs: null })).not.toContain(9_300)
  })
})

describe('editsOf', () => {
  const rows = rowsOf(transitionRead())
  const later = (selected: string[]) => editsOf(rows, new Set(selected), (row) => movedBy(row, 'move', 1_000))

  it('moves several lanes by as much each', () => {
    expect(later(['UP|group|front', 'POSITION'])).toEqual([
      { kind: 'UP', target: FRONT, startMs: 3_000 },
      { kind: 'POSITION', startMs: 2_000 },
    ])
  })

  it('leaves a head to follow its group where both are selected, and gives it its own where it is not', () => {
    expect(later(['UP|group|front', 'UP|fixture|hex-4'])).toHaveLength(1)
    expect(later(['UP|fixture|hex-4'])).toEqual([{ kind: 'UP', target: { type: 'fixture', key: 'hex-4' }, startMs: 3_000 }])
  })

  it('does not take a head to follow a wider lane that it does not follow', () => {
    expect(later(['UP', 'UP|fixture|hex-4'])).toHaveLength(2)
  })

  describe('of a start dragged with a wider lane that it inherits from', () => {
    const dragged = (head: Partial<TransitionLane>, byMs: number) => {
      const lanes: TransitionLane[] = [{ kind: 'UP', startMs: 0, timeMs: 5_000 }, { kind: 'UP', target: FRONT, ...head }]
      const read = drawn(lanes)
      const edits = editsOf(rowsOf(read), new Set(['UP', 'UP|group|front', 'UP|fixture|hex-4']), (row) => movedBy(row, 'start', byMs))
      const after = drawn(withEdits(lanes, edits))
      return { edits, times: ['UP', 'UP|group|front', 'UP|fixture|hex-4'].map((id) => [rowOf(after, id).times.startMs, rowOf(after, id).times.timeMs]) }
    }

    it('keeps the end of a shorter lane, giving it a start of its own', () => {
      const { edits, times } = dragged({ timeMs: 1_000 }, 3_000)
      expect(edits).toEqual([
        { kind: 'UP', startMs: 3_000, timeMs: 2_000 },
        { kind: 'UP', target: FRONT, startMs: 900, timeMs: 100 },
      ])
      expect(times).toEqual([[3_000, 2_000], [900, 100], [900, 100]])
    })

    it('leaves the start to follow where both go as far', () => {
      const { edits, times } = dragged({ timeMs: 8_000 }, 3_000)
      expect(edits[1]).toEqual({ kind: 'UP', target: FRONT, timeMs: 5_000 })
      expect(times.slice(0, 2)).toEqual([[3_000, 2_000], [3_000, 5_000]])
    })
  })

  it('writes nothing on scenery or Move in dark', () => {
    expect(later(['scenery|tabs', 'dark|0'])).toEqual([])
  })
})

describe('a drag', () => {
  const bar = (startMs: number, timeMs: number) => ({ times: times(startMs, timeMs) })

  it('moves a bar, its start or its end, and never past the GO or its other end', () => {
    expect(movedBy(bar(1_000, 3_000), 'move', -5_000)).toEqual({ startMs: 0 })
    expect(movedBy(bar(1_000, 3_000), 'start', 500)).toEqual({ startMs: 1_500, timeMs: 2_500 })
    expect(movedBy(bar(1_000, 3_000), 'start', 9_000)).toEqual({ startMs: 3_900, timeMs: 100 })
    expect(movedBy(bar(1_000, 3_000), 'end', -9_000)).toEqual({ timeMs: 100 })
    expect(movedBy(bar(1_000, 0), 'end', -100)).toEqual({ timeMs: 0 })
  })

  it('takes a start no later than the desk does', () => {
    expect(movedBy(bar(590_000, 60_000), 'start', 30_000)).toEqual({ startMs: 600_000, timeMs: 50_000 })
  })

  it('snaps to a tenth of a second, and to a line within reach first', () => {
    expect(snapped(bar(1_000, 3_000), 'move', 433, [], 50, false)).toBe(400)
    expect(snapped(bar(1_000, 3_000), 'move', 433, [1_450], 50, false)).toBe(450)
    expect(snapped(bar(1_000, 3_000), 'move', 433, [4_470], 50, false)).toBe(470)
    expect(snapped(bar(1_000, 3_000), 'end', 433, [1_450], 50, false)).toBe(400)
    expect(snapped(bar(1_050, 3_000), 'move', 433, [], 50, false)).toBe(450)
  })

  it('snaps to nothing when free', () => {
    expect(snapped(bar(1_000, 3_000), 'move', 433, [1_430, 1_440], 50, true)).toBe(430)
  })

  it('snaps to the other bars, the follow and the fade, and not to what moves with it', () => {
    const lines = linesOf(rowsOf(transitionRead()), new Set(['UP|group|front']), { fadeMs: 5_000, followMs: 8_250 })
    expect(lines).toEqual(expect.arrayContaining([0, 5_000, 8_250, 1_000, 6_000, 4_000]))
    expect(lines).not.toContain(2_000)
    expect(lines).not.toContain(7_000)
  })
})

it('reads a typed time, empty as the wider lane’s, and refuses one the desk would', () => {
  expect(['1.5', '250ms', '0', '', '601', 'soon'].map(parseLaneTime)).toEqual([1_500, 250, 0, null, undefined, undefined])
})

it('reads a length to stretch to, as long as the longest start and time together', () => {
  expect(['8', '1200', '10ms', '1201', '5ms', '0', '', 'soon'].map(parseStretch)).toEqual([8_000, 1_200_000, 10, undefined, undefined, undefined, undefined, undefined])
})

describe('heads that start one after another', () => {
  const rolled = (steps: number[], perHeadMs = 500) => {
    const read = transitionRead()
    const [up, ...kinds] = read.kinds
    const [front] = up.rows!
    return { ...read, kinds: [{ ...up, rows: [{ ...front, steps, times: { ...front.times, perHeadMs, perHeadFrom: { target: FRONT } } }] }, ...kinds] }
  }
  const lanes = withEdits(TRANSITION_LANES, [{ kind: 'UP', target: FRONT, perHeadMs: 500 }])

  it('counts the last head in the length, and draws a new time between heads at once', () => {
    expect(drawnWith(rolled([0, 1, 2]), lanes, CUE)).toMatchObject({ lengthMs: 8_000 })
    const wider = drawnWith(rolled([0, 1, 2]), withEdits(lanes, [{ kind: 'UP', target: FRONT, perHeadMs: 1_000 }]), CUE)
    expect(wider.lengthMs).toBe(9_000)
    expect(rowOf(wider, 'UP|group|front').times).toMatchObject({ startMs: 2_000, perHeadMs: 1_000 })
  })

  it('counts no head that is in place already or lands at the GO', () => {
    for (const how of ['IN_PLACE', 'AT_GO'] as const) {
      const read = rolled([])
      const still = { ...read, kinds: read.kinds.map((k) => (k.kind !== 'UP' ? k : { ...k, rows: k.rows?.map((row) => ({ ...row, rows: [], changes: row.changes?.map((change) => ({ ...change, how })) })) })) }
      expect(drawnWith(still, withEdits(lanes, [{ kind: 'UP', target: FRONT, timeMs: 60_000 }]), CUE).lengthMs).toBe(5_000)
    }
  })

  it('snaps by the bar as drawn, and offers its last head’s end as a line', () => {
    const row = rowOf(rolled([1, 2]), 'UP|group|front')
    expect(snapped(row, 'start', 380, [2_900], 50, false)).toBe(400)
    expect(snapped(row, 'end', 480, [8_500], 50, false)).toBe(500)
    expect(linesOf(rowsOf(rolled([1, 2])), new Set(['COLOUR|fixture|hex-1']), { fadeMs: 5_000, followMs: null })).toEqual(expect.arrayContaining([2_500, 8_000]))
  })

  it('takes a time between heads no longer than the desk does', () => {
    expect([parsePerHead('0.4'), parsePerHead('60'), parsePerHead('61'), parsePerHead('')]).toEqual([400, 60_000, undefined, null])
  })
})
