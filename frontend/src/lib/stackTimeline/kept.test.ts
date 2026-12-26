import { expect, it, vi } from 'vitest'
import type { StackTimeline, TimelineEntry } from '@/api/stackTimelineApi'
import { cells, columns, runs, type TimelineNames } from './index'
import { kept } from './kept'

it('makes one answer per key, again only when what it was made from is another one', () => {
  const answer = kept<object, object>()
  const make = vi.fn(() => ({}))
  const [key, other, from] = [{}, {}, {}]
  const first = answer(key, [from, 1], make)
  expect(answer(key, [from, 1], make)).toBe(first)
  expect(answer(other, [from, 1], make)).not.toBe(first)
  expect(answer(key, [from, 2], make)).not.toBe(first)
  expect(make).toHaveBeenCalledTimes(3)
})

it('one cue’s change leaves the cells and run marks of the cues away from it as they were', () => {
  const names: TimelineNames = { target: (t) => t.key, element: () => undefined }
  const cue = (entryId: number, amount: number): TimelineEntry =>
    ({
      entryId,
      kind: 'CUE',
      cueId: entryId,
      layers: [
        {
          id: entryId,
          source: { kind: 'PALETTE', id: 7, uuid: 'p7', name: 'Lavender', families: ['COLOUR'] },
          targets: [{ type: 'fixture', key: 'hex-1' }],
          heads: ['hex-1'],
          sortOrder: 0,
          enabled: true,
          amount,
          blendMode: 'OVERRIDE',
          attributeMask: null,
          stomp: false,
          timed: false,
          speedMasterUuid: null,
          rateSpeedMasterUuid: null,
        },
      ],
      fx: [],
      scenery: [],
      trackedScenery: [],
    }) as TimelineEntry
  const before: StackTimeline = { stackId: 1, entries: [1, 2, 3, 4, 5].map((id) => cue(id, 1)) }
  const shown = columns(before, names)
  const [column] = shown
  const was = cells(before, shown)
  const marksWere = runs(before, shown, was)
  expect(marksWere.cue.get(3)?.get(column.id)).toMatchObject({ start: false, end: false })

  const now: StackTimeline = { ...before, entries: before.entries.map((e) => (e.entryId === 4 ? { ...e, layers: [] } : e)) }
  const is = cells(now, shown)
  expect([1, 2, 3, 4, 5].filter((id) => is.get(id) !== was.get(id))).toEqual([4])

  // Q4 emptied, so the run through it ends at Q3 and starts again at Q5.
  const marks = runs(now, shown, is)
  expect([1, 2, 3, 4, 5].filter((id) => marks.cue.get(id) !== marksWere.cue.get(id))).toEqual([3, 4, 5])
  expect(marks.cue.get(3)?.get(column.id)).toMatchObject({ start: false, end: true })
  expect(marks.cue.get(5)?.get(column.id)).toMatchObject({ start: true, end: true })
  const fresh: StackTimeline = structuredClone(now)
  expect(marks).toEqual(runs(fresh, shown, cells(fresh, shown)))

  expect(runs(now, [], is).cue.get(1)?.size).toBe(0)
})
