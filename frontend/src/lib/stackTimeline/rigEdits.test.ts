// @vitest-environment jsdom
import { afterEach, describe, expect, it } from 'vitest'
import type { TimelineEditOp, TimelineEditResponse, TimelineRigColumnRef } from '@/api/stackTimelineApi'
import {
  describeStateCopies,
  parseTimelineClip,
  rigColumns,
  rigDragCrossed,
  rigDragOps,
  rigFillDownOps,
  rigGhosts,
  timelineClipboard,
  timelineCopy,
  timelinePasteOps,
  type TimelineClip,
  type TimelineColumn,
} from '.'

/**
 * A rig cell's copy, paste, drag and fill as `stateCopy` ops (lighting7 timeline-rig plan §3.3,
 * D13–D16), and the clipboard they share across the desk's windows: cells by reference, read
 * defensively.
 */
const REFS: TimelineRigColumnRef[] = [
  { id: 'a', targetType: 'fixture', targetKey: 'spot-1', name: 'Spot 1', showHeads: false, hidden: false },
  { id: 'b', targetType: 'fixture', targetKey: 'spot-2', name: 'Spot 2', showHeads: false, hidden: false },
  { id: 'c', targetType: 'group', targetKey: 'wash', name: 'Wash', showHeads: false, hidden: false },
]
const LOOK: TimelineColumn = { id: 'look:1', kind: 'look', name: 'Warm', sub: 'Look', families: [], heads: [], sourceId: 1, target: null }
const SHOWN: TimelineColumn[] = [LOOK, ...rigColumns(undefined, REFS)]
const ORDER = [
  { entryId: 101, cueId: 1 },
  { entryId: 102, cueId: 2 },
  { entryId: 103, cueId: 3 },
  { entryId: 104, cueId: 4 },
]

function copy(fromCue: number, from: string, toCue: number, to: string, type: 'fixture' | 'group' = 'fixture', families?: string[]): TimelineEditOp {
  return {
    op: 'stateCopy',
    from: { cueId: fromCue, target: { type, key: from } },
    to: { cueId: toCue, target: { type, key: to } },
    ...(families ? { families } : {}),
  }
}

const at = (order: typeof ORDER, projectId = 1) => ({ projectId, stackId: 10, order, shown: SHOWN, cells: new Map() })
const pasted = (clip: TimelineClip | null, grid: ReturnType<typeof at>, selected: { entryId: number; columnId: string }[]) =>
  timelinePasteOps(clip, grid, selected).ops

afterEach(() => localStorage.clear())

describe('copy and paste', () => {
  it('copies rig cells, and no empty cell of another kind, each with its place in the block and the family segment as the mask', () => {
    const clip = timelineCopy(at(ORDER), [
      { entryId: 103, columnId: 'rig:b' },
      { entryId: 102, columnId: 'rig:a' },
      { entryId: 102, columnId: 'look:1' },
    ], 'COLOUR')
    expect(clip).toEqual({
      projectId: 1,
      stackId: 10,
      family: 'COLOUR',
      cells: [
        { cueId: 2, row: 0, col: 0, columnId: 'rig:a', column: { kind: 'rig', target: { type: 'fixture', key: 'spot-1' } } },
        { cueId: 3, row: 1, col: 1, columnId: 'rig:b', column: { kind: 'rig', target: { type: 'fixture', key: 'spot-2' } } },
      ],
    })
    expect(timelineCopy(at(ORDER), [{ entryId: 102, columnId: 'look:1' }], null)).toBeNull()
  })

  it('one copied cell pastes into every selected rig cell, carrying its mask', () => {
    const clip = timelineCopy(at(ORDER), [{ entryId: 101, columnId: 'rig:a' }], 'INTENSITY')
    const ops = pasted(clip, at(ORDER), [
      { entryId: 102, columnId: 'rig:a' },
      { entryId: 104, columnId: 'rig:b' },
      { entryId: 104, columnId: 'look:1' },
    ])
    expect(ops).toEqual([copy(1, 'spot-1', 2, 'spot-1', 'fixture', ['INTENSITY']), copy(1, 'spot-1', 4, 'spot-2', 'fixture', ['INTENSITY'])])
  })

  it('a block pastes from the first selected cell down and right, leaving what falls off the grid', () => {
    const clip = timelineCopy(at(ORDER), [
      { entryId: 101, columnId: 'rig:a' },
      { entryId: 102, columnId: 'rig:b' },
    ], null)
    expect(pasted(clip, at(ORDER), [{ entryId: 103, columnId: 'rig:b' }])).toEqual([
      copy(1, 'spot-1', 3, 'spot-2'),
      { op: 'stateCopy', from: { cueId: 2, target: { type: 'fixture', key: 'spot-2' } }, to: { cueId: 4, target: { type: 'group', key: 'wash' } } },
    ])
    // Its corner lands on Q4's Wash, which the desk will refuse for a fixture's state; the rest falls off.
    expect(pasted(clip, at(ORDER), [{ entryId: 104, columnId: 'rig:c' }])).toEqual([
      { op: 'stateCopy', from: { cueId: 1, target: { type: 'fixture', key: 'spot-1' } }, to: { cueId: 4, target: { type: 'group', key: 'wash' } } },
    ])
  })

  it('a block keeps its gaps: Q1 and Q4 pasted at Q10 land on Q10 and Q13', () => {
    const order = Array.from({ length: 13 }, (_, i) => ({ entryId: 201 + i, cueId: i + 1 }))
    const clip = timelineCopy(at(order), [
      { entryId: 201, columnId: 'rig:a' },
      { entryId: 204, columnId: 'rig:c' },
    ], null)
    expect(clip?.cells.map(({ row, col }) => ({ row, col }))).toEqual([{ row: 0, col: 0 }, { row: 3, col: 2 }])
    expect(pasted(clip, at(order), [{ entryId: 210, columnId: 'rig:a' }])).toEqual([
      copy(1, 'spot-1', 10, 'spot-1'),
      copy(4, 'wash', 13, 'wash', 'group'),
    ])
  })

  it('pastes nothing from another project, or into no rig cell', () => {
    const clip = timelineCopy(at(ORDER), [{ entryId: 101, columnId: 'rig:a' }], null)
    expect(pasted(clip, at(ORDER, 2), [{ entryId: 102, columnId: 'rig:a' }])).toEqual([])
    expect(pasted(clip, at(ORDER), [{ entryId: 102, columnId: 'look:1' }])).toEqual([])
    expect(pasted(null, at(ORDER), [{ entryId: 102, columnId: 'rig:a' }])).toEqual([])
  })
})

describe('drag and fill', () => {
  const column = SHOWN[1]

  it('a drag down pastes into each cue crossed, a drag up into each earlier cue, nearest first', () => {
    expect(rigDragCrossed(ORDER, 102, 104).map((c) => c.cueId)).toEqual([3, 4])
    expect(rigDragCrossed(ORDER, 103, 101).map((c) => c.cueId)).toEqual([2, 1])
    expect(rigDragOps(ORDER, column, 103, 101, null)).toEqual([copy(3, 'spot-1', 2, 'spot-1'), copy(3, 'spot-1', 1, 'spot-1')])
    expect(rigDragOps(ORDER, column, 103, 103, null)).toEqual([])
  })

  it('a cue placed twice is pasted once, and never into itself', () => {
    const twice = [...ORDER, { entryId: 105, cueId: 2 }]
    expect(rigDragOps(twice, column, 102, 105, null)).toEqual([copy(2, 'spot-1', 3, 'spot-1'), copy(2, 'spot-1', 4, 'spot-1')])
  })

  it('Fill ↓ pastes each rig column’s top selected cell into the rest of it', () => {
    expect(
      rigFillDownOps(ORDER, SHOWN, [
        { entryId: 101, columnId: 'rig:a' },
        { entryId: 103, columnId: 'rig:a' },
        { entryId: 102, columnId: 'rig:b' },
        { entryId: 101, columnId: 'look:1' },
        { entryId: 104, columnId: 'look:1' },
      ], 'BEAM'),
    ).toEqual([copy(1, 'spot-1', 3, 'spot-1', 'fixture', ['BEAM'])])
  })

  it('the ghosts are the crossed cues the dry run says would change', () => {
    const ops = rigDragOps(ORDER, column, 101, 103, null)
    const answer = {
      states: [
        { op: 0, written: 0, removed: 0, kept: [], notCopied: [] },
        { op: 1, written: 0, removed: 2, kept: [], notCopied: [] },
      ],
    } as unknown as TimelineEditResponse
    expect([...rigGhosts(ops, answer)]).toEqual([3])
    expect([...rigGhosts(ops, null)]).toEqual([])
  })
})

describe('the toast', () => {
  const words = (ops: TimelineEditOp[], answer: Partial<TimelineEditResponse>) =>
    describeStateCopies(ops, { changed: [], released: [], before: [], edited: [], ...answer }, (t) => t.key.toUpperCase(), (ids) => ids.map((i) => `Q${i}`).join(', '))

  it('names what each target got, what still arrives and what was not copied', () => {
    expect(
      words([copy(1, 'spot-1', 2, 'spot-1'), copy(1, 'spot-1', 3, 'spot-1')], {
        states: [
          { op: 0, written: 2, removed: 0, kept: [{ family: 'COLOUR', source: { kind: 'LOOK', name: 'Tint' } }], notCopied: [] },
          { op: 1, written: 1, removed: 1, kept: [], notCopied: [{ fxType: 'Wave', over: 'wash' }, { fxType: 'Chase', over: 'x', via: 'Warm' }] },
        ],
      }),
    ).toBe('SPOT-1 in Q2, Q3: 3 rows written, 1 removed. Still arriving: Colour from Tint. Not copied: Wave over wash, Chase from Warm.')
  })

  it('names what a copy the desk has not answered was of, and claims nothing of it', () => {
    expect(words([copy(1, 'spot-1', 2, 'spot-2'), copy(1, 'spot-1', 3, 'spot-2')], {})).toBe('SPOT-2 in Q2, Q3.')
  })

  it('says a paste that changed nothing did, and has nothing to say without a copy', () => {
    expect(words([copy(1, 'spot-1', 2, 'spot-1')], { states: [{ op: 0, written: 0, removed: 0, kept: [], notCopied: [] }] })).toBe('Nothing changed.')
    expect(words([{ op: 'fxOff', cueId: 1, fxUuid: 'x' }], {})).toBeNull()
  })
})

describe('the clipboard', () => {
  const clip: TimelineClip = {
    projectId: 1,
    stackId: 10,
    family: null,
    cells: [{ cueId: 1, row: 0, col: 0, column: { kind: 'rig', target: { type: 'fixture', key: 'spot-1' } } }],
  }

  it('reads back what it holds, and anything else as empty', () => {
    expect(parseTimelineClip(JSON.stringify(clip))).toEqual(clip)
    for (const raw of [null, '', 'nope', '{}', '[]', JSON.stringify({ ...clip, cells: [] }), JSON.stringify({ ...clip, cells: [{ cueId: 'x' }] })]) {
      expect(parseTimelineClip(raw)).toBeNull()
    }
  })

  it('is shared through localStorage, and hears another window’s copy', () => {
    let heard = 0
    const off = timelineClipboard.subscribe(() => heard++)
    timelineClipboard.set(clip)
    expect(timelineClipboard.getSnapshot()).toEqual(clip)
    localStorage.setItem('timeline.clipboard', JSON.stringify({ ...clip, stackId: 11 }))
    window.dispatchEvent(new StorageEvent('storage', { key: 'timeline.clipboard' }))
    expect(heard).toBe(2)
    expect(timelineClipboard.getSnapshot()?.stackId).toBe(11)
    off()
    timelineClipboard.set(null)
    expect(timelineClipboard.getSnapshot()).toBeNull()
  })
})
