import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { StackMoveInDarkPlan } from '@/api/cueStacksApi'
import type { StackTimeline, StackCues, TimelineEditOp, TimelineEntry, TimelineFx, TimelineLayer, TimelineRig, TimelineRigCell } from '@/api/stackTimelineApi'
import { NO_ANSWER_AFTER_MS, SaveQueue } from '@/lib/saveQueue'
import { TimelineLedger, timelineCellKey } from './pendingEdits'
import type { PredictContext } from './predict'

/** One palette over two heads, four cues: Q1 has it on hex-1, the rest hold nothing. */
const CTX: PredictContext = {
  rig: { members: () => undefined, cellsOf: () => undefined, parentOf: () => undefined },
  palette: (id) => (id === 7 ? { id: 7, uuid: 'p7', name: 'Lavender', family: 'COLOUR', isGeneric: true, kind: 'fx', rows: [] } : undefined),
  look: () => undefined,
}
const LAVENDER = { kind: 'PALETTE' as const, id: 7 }
const HEX = { type: 'fixture' as const, key: 'hex-1' }
const ON_HEX = 'palette:7:fixture:hex-1'

function layer(id: number, over: Partial<TimelineLayer> = {}): TimelineLayer {
  return {
    id,
    source: { ...LAVENDER, uuid: 'p7', name: 'Lavender', families: ['COLOUR'] },
    targets: [HEX],
    heads: ['hex-1'],
    sortOrder: 0,
    rank: 1,
    enabled: true,
    amount: 1,
    blendMode: 'OVERRIDE',
    attributeMask: 'COLOUR',
    stomp: false,
    timed: false,
    delayMs: null,
    speedMasterUuid: null,
    rateSpeedMasterUuid: null,
    ...over,
  }
}
const entry = (cueId: number, layers: TimelineLayer[] = []): TimelineEntry => ({
  entryId: 100 + cueId,
  kind: 'CUE',
  cueId,
  layers,
  fx: [],
  scenery: [],
  trackedScenery: [],
})
const dark = (revision: number, live = 0): StackMoveInDarkPlan => ({ stackId: 1, rigLoaded: true, entries: [], summary: { heads: 0, cues: 0, live, off: 0 }, revision })
const HEX_COLUMN = { id: 'rig-hex', targetType: 'fixture', targetKey: 'hex-1', name: 'Hex 1', heads: [] } as unknown as TimelineRig['columns'][number]

/** The desk's reads at [revision], its cues holding [layers]. */
function reads(revision: number, layers: Record<number, TimelineLayer[]> = { 1: [layer(11)] }): { timeline: StackTimeline; rig: TimelineRig; dark: StackMoveInDarkPlan } {
  const cues = [1, 2, 3, 4]
  const timeline: StackTimeline = { stackId: 1, entries: cues.map((id) => entry(id, layers[id] ?? [])), revision }
  const rig = { stackId: 1, rigLoaded: true, columns: [HEX_COLUMN], entries: cues.map((id) => ({ entryId: 100 + id, cueId: id, cells: [] })), revision } as TimelineRig
  return { timeline, rig, dark: dark(revision) }
}
const after = (cueId: number, layers: TimelineLayer[]): StackCues => ({
  rows: [],
  entries: [entry(cueId, layers)],
  rigEntries: [{ entryId: 100 + cueId, cueId, cells: [] }],
  moveInDark: dark(0, 9),
})
const on = (cueId: number, settingsFrom?: number): TimelineEditOp[] => [{ op: 'layerOn', cueId, source: LAVENDER, target: HEX, ...(settingsFrom == null ? {} : { settingsFrom }) }]
const off = (cueId: number): TimelineEditOp[] => [{ op: 'layerOff', cueId, source: LAVENDER, target: HEX }]

let ledger: TimelineLedger
const layersOf = (cueId: number) => ledger.view().timeline!.entries.find((e) => e.cueId === cueId)!.layers
const held = () => [1, 2, 3, 4].filter((id) => layersOf(id).length > 0)

beforeEach(() => {
  ledger = new TimelineLedger()
  ledger.saw(reads(1), CTX)
})

describe('drawing changes not saved yet', () => {
  it('draws each edit as it is made, over the ones before it', () => {
    ledger.add(on(2))
    ledger.add(on(3))
    ledger.add(off(2))
    ledger.add(off(1))
    expect(held()).toEqual([3])
    expect(ledger.hasUnsaved).toBe(true)
    expect([...ledger.view().unsaved].sort()).toEqual([1, 2, 3].map((id) => timelineCellKey(id, ON_HEX)))
  })

  it('marks the rig cells an edit reaches as waiting for the desk, and no others', () => {
    ledger.add(on(2))
    expect([...ledger.view().waiting]).toEqual([timelineCellKey(2, 'rig:rig-hex')])
  })

  it('names a row it made by the desk’s id before a later edit on it is sent', () => {
    const first = ledger.add(on(2))
    const made = layersOf(2)[0].id
    const settings: TimelineEditOp[] = [{ op: 'layerSettings', cueId: 2, layerId: made, fields: { amount: 0.5 } }]
    const second = ledger.add(settings)
    expect(layersOf(2)[0].amount).toBe(0.5)
    expect(ledger.resolve(settings)).toBeNull()
    expect(ledger.dependsOn(second, first)).toBe(true)

    ledger.saved(first, { changed: [2], after: after(2, [layer(42)]), revision: 2 })
    expect(ledger.resolve(settings)).toEqual([expect.objectContaining({ layerId: 42 })])
    expect(layersOf(2)[0]).toMatchObject({ id: 42, amount: 0.5 })
  })

  it('takes one edit out of the middle of a run, and draws the others without it', () => {
    ledger.add(on(2))
    const refused = ledger.add(on(3))
    ledger.add(on(4))
    ledger.drop(refused)
    expect(held()).toEqual([1, 2, 4])
  })

  it('keeps the objects of the entries an edit leaves alone, so only its own cells draw again', () => {
    const before = ledger.view()
    expect(ledger.view()).toBe(before)
    ledger.add(on(2))
    const now = ledger.view()
    expect(now.timeline!.entries.filter((e, i) => e !== before.timeline!.entries[i]).map((e) => e.cueId)).toEqual([2])
    expect(now.rig).toBe(before.rig)
  })
})

describe('working an edit out', () => {
  it('is done once, however many edits follow it and however often it is drawn or sent', () => {
    const palette = vi.fn(CTX.palette)
    ledger.saw(reads(1), { ...CTX, palette })
    const first = ledger.add(on(2))
    const once = palette.mock.calls.length
    expect(once).toBeGreaterThan(0)
    ledger.view()
    ledger.sending(first)
    expect(palette).toHaveBeenCalledTimes(once)
    ledger.add(on(3))
    ledger.view()
    expect(palette).toHaveBeenCalledTimes(2 * once)
  })

  it('is done again once an edit under it is gone', () => {
    const first = ledger.add(on(2))
    const made = layersOf(2)[0].id
    ledger.add([{ op: 'layerSettings', cueId: 2, layerId: made, fields: { amount: 0.5 } }])
    ledger.add(on(3))
    ledger.drop(first)
    expect(held()).toEqual([1, 3])
  })
})

describe('an answer, and the reads that come after it', () => {
  it('stands until each read holds it, so a late read never flicks a cell back', () => {
    const edit = ledger.add(on(2))
    ledger.saved(edit, { changed: [2], after: after(2, [layer(42)]), revision: 5 })
    expect(ledger.hasUnsaved).toBe(false)
    expect(ledger.view().waiting.size).toBe(0)
    expect(ledger.view().dark!.summary.live).toBe(9)

    // Read before the save, and landing after its answer.
    ledger.saw(reads(4))
    expect(held()).toEqual([1, 2])

    // The desk's own word since: the answer has nothing left to say.
    ledger.saw(reads(6, {}))
    expect(held()).toEqual([])
    expect(ledger.view().dark!.summary.live).toBe(0)
  })

  it('holds an answer over the one read still behind it', () => {
    const edit = ledger.add(on(2))
    ledger.saved(edit, { changed: [2], after: after(2, [layer(42)]), revision: 5 })
    const now = reads(5, { 1: [layer(11)], 2: [layer(42)] })
    ledger.saw({ ...now, dark: dark(1) })
    expect(ledger.view().dark!.summary.live).toBe(9)
    ledger.saw(now)
    expect(ledger.view().dark!.summary.live).toBe(0)
  })

  it('gives way to what the desk says of a change made elsewhere since, whichever lands first', () => {
    const edit = ledger.add(on(2))
    ledger.saved(edit, { changed: [2], after: after(2, [layer(42)]), revision: 5 })
    ledger.landed(after(2, []), 7)
    expect(held()).toEqual([1])
    ledger.landed(after(2, [layer(41)]), 6)
    expect(held()).toEqual([1])
    ledger.landed(after(3, [layer(43)]), 8)
    expect(held()).toEqual([1, 3])
    ledger.saw(reads(7))
    expect(held()).toEqual([1, 3])
  })

  it('draws a save answered without what it left as predicted, until a read has it', () => {
    const edit = ledger.add(on(2))
    ledger.saved(edit, { changed: [2], after: null, revision: 5 })
    expect(ledger.hasUnsaved).toBe(false)
    ledger.saw(reads(4))
    expect(held()).toEqual([1, 2])
    ledger.saw(reads(5, { 1: [layer(11)], 2: [layer(42)] }))
    expect(layersOf(2).map((l) => l.id)).toEqual([42])
  })
})

describe('what was built on what', () => {
  it('is the same cell, a row the other made, or a copy from a cue it wrote', () => {
    const first = ledger.add(on(2))
    const copy: TimelineEditOp[] = [{ op: 'stateCopy', from: { cueId: 2, target: HEX }, to: { cueId: 4, target: HEX } } as TimelineEditOp]
    expect(ledger.dependsOn(ledger.add(off(2)), first)).toBe(true)
    expect(ledger.dependsOn(ledger.add(on(3, layersOf(1)[0].id)), first)).toBe(false)
    expect(ledger.dependsOn(ledger.add(copy), first)).toBe(true)
  })

  describe('a press over one that took palettes off', () => {
    const palette = (id: number) => ({ id, uuid: `p${id}`, name: `P${id}`, family: 'COLOUR', isGeneric: true, kind: 'fx' as const, rows: [] })
    const RIG: PredictContext = {
      rig: {
        members: (group) => (group === 'hexes' ? ['hex-1', 'hex-2'] : undefined),
        cellsOf: (key) => (key === 'bar' ? ['bar.1', 'bar.2'] : undefined),
        parentOf: (key) => (key.startsWith('bar.') ? 'bar' : undefined),
      },
      palette,
      look: () => undefined,
    }
    const HEXES = { type: 'group' as const, key: 'hexes' }
    const amber = (targets: TimelineLayer['targets'], heads: string[]) =>
      layer(11, { source: { kind: 'PALETTE', id: 8, uuid: 'p8', name: 'P8', families: ['COLOUR'] }, targets, heads })
    const press = (id: number, target: TimelineLayer['targets'][number]) =>
      ledger.add([{ op: 'layerPress', cueId: 1, source: { kind: 'PALETTE', id }, targets: [target], families: ['COLOUR'] }])
    const drawn = () => layersOf(1).map((l) => [l.source.id, l.heads])

    it('goes with it where it turns back on what that one released', () => {
      ledger.saw(reads(1, { 1: [amber([HEX], ['hex-1'])] }), RIG)
      const first = press(7, HEX)
      expect(ledger.view().unsaved).toEqual(new Set([timelineCellKey(1, ON_HEX), timelineCellKey(1, 'palette:8:fixture:hex-1')]))
      const second = press(8, HEX)
      expect(drawn()).toEqual([[8, ['hex-1']]])
      expect(ledger.dependsOn(second, first)).toBe(true)
    })

    it('whichever cell held it: its group’s, or its whole fixture’s', () => {
      ledger.saw(reads(1, { 1: [amber([HEXES], ['hex-1', 'hex-2'])] }), RIG)
      const first = press(7, HEX)
      expect(ledger.dependsOn(press(8, HEX), first)).toBe(true)

      const bar = { type: 'fixture' as const, key: 'bar' }
      const cell = { type: 'fixture' as const, key: 'bar.1' }
      ledger = new TimelineLedger()
      ledger.saw(reads(1, { 1: [amber([bar], ['bar'])] }), RIG)
      const onCell = press(7, cell)
      expect(ledger.dependsOn(press(8, cell), onCell)).toBe(true)
    })

    it('stays where it is of another palette, or on other heads', () => {
      ledger.saw(reads(1, { 1: [amber([HEXES], ['hex-1', 'hex-2'])] }), RIG)
      const first = press(7, HEX)
      expect(ledger.dependsOn(press(9, HEX), first)).toBe(false)
      expect(ledger.dependsOn(press(8, { type: 'fixture', key: 'hex-3' }), first)).toBe(false)
    })
  })
})

describe('a desk that forgot the id', () => {
  it('learns the ids of the rows an edit made from the state that showed it saved', () => {
    const first = ledger.add(on(2))
    const made = layersOf(2)[0].id
    ledger.sending(first)
    ledger.saw(reads(5, { 1: [layer(11)], 2: [layer(42)] }), CTX)
    ledger.saved(first, null)
    expect(ledger.resolve({ layerId: made })).toEqual({ layerId: 42 })
  })

  it('names them for every other stack in the window', () => {
    const first = ledger.add(on(2))
    const made = layersOf(2)[0].id
    const other = new TimelineLedger()
    expect(other.resolve([made])).toBeNull()
    ledger.saved(first, { changed: [2], after: after(2, [layer(42)]), revision: 2 })
    expect(other.resolve([made])).toEqual([42])
  })

  it('has the edit where its state shows it, never had it where nothing moved, and is unclear between', () => {
    const edit = ledger.add(on(2))
    ledger.sending(edit)
    ledger.saw(reads(9))
    expect(ledger.compare(edit)).toBe('unsaved')
    ledger.saw(reads(9, { 1: [layer(11)], 2: [layer(42)] }))
    expect(ledger.compare(edit)).toBe('saved')
    ledger.saw(reads(9, { 1: [layer(11)], 2: [layer(42, { amount: 0.2 })] }))
    expect(ledger.compare(edit)).toBe('unclear')
  })

  describe('where what an edit writes may not show in a read', () => {
    const pulse = (cueId: number, runUuid: string | null, settings: TimelineFx['settings'] = { size: 1 }): TimelineFx => ({
      id: 50 + cueId,
      uuid: `fx-${cueId}`,
      runUuid,
      fxType: 'Pulse',
      attribute: 'dimmer',
      targetType: 'fixture',
      targetKey: 'hex-1',
      family: 'INTENSITY',
      heads: ['hex-1'],
      settings,
    })
    /** Pulse in Q1 to Q3 on [runs], its rig cell in Q2 landing [signature]. */
    const running = (revision: number, runs: (string | null)[], signature = 's1') => {
      const now = reads(revision)
      return {
        ...now,
        timeline: { ...now.timeline, entries: now.timeline.entries.map((e, i) => (i < runs.length ? { ...e, fx: [pulse(e.cueId!, runs[i])] } : e)) },
        rig: {
          ...now.rig,
          entries: now.rig.entries.map((e) =>
            e.cueId === 2 ? { ...e, cells: [{ columnId: 'rig-hex', own: false, uniform: true, dark: false, signature, families: [], fx: [], heads: [] } satisfies TimelineRigCell] } : e,
          ),
        },
      }
    }
    const ONE_RUN = ['run-a', 'run-a', 'run-a']
    const breakRun: TimelineEditOp = { op: 'breakRun', cueId: 2, fxUuid: 'fx-2' }

    it.each<[string, TimelineEditOp[], (string | null)[], (string | null)[]]>([
      [
        'a state copied that writes only a run key',
        [{ op: 'stateCopy', from: { cueId: 1, target: HEX }, to: { cueId: 2, target: HEX } }],
        ['run-a', 'run-b'],
        ['run-a', 'run-a'],
      ],
      ['an own row that shows nothing', [{ op: 'stateSet', cueId: 2, target: HEX, attribute: 'gobo', value: '0' }], ONE_RUN, ONE_RUN],
      ['own rows cleared that showed nothing', [{ op: 'stateClear', cueId: 2, target: HEX }], ONE_RUN, ONE_RUN],
      ['an effect copied over its like, its timing apart', [{ op: 'fxOn', cueId: 2, fromFxUuid: 'fx-1' }], ONE_RUN, ONE_RUN],
      ['a cue restored', [{ op: 'restore', cueId: 2, layers: [], adHocFx: [], scenery: [] }], ONE_RUN, ONE_RUN],
      ['a batch of these', [breakRun, { op: 'stateClear', cueId: 2, target: HEX }], ONE_RUN, ['run-a', 'run-b', 'run-b']],
    ])('cannot tell %s, saved or not', (_, ops, before, saved) => {
      ledger.saw(running(1, before), CTX)
      const edit = ledger.add(ops)
      ledger.sending(edit)
      for (const now of [running(9, before), running(9, saved), running(9, before, 's2'), running(9, saved, 's2')]) {
        ledger.saw(now)
        expect(ledger.compare(edit)).toBe('unclear')
      }
    })

    it.each<[string, TimelineEditOp, (string | null)[], (string | null)[]]>([
      ['broken', breakRun, ONE_RUN, ['run-a', 'run-b', 'run-b']],
      ['joined', { op: 'joinRun', cueId: 2, fxUuid: 'fx-2' }, ['run-a', 'run-b', 'run-b'], ONE_RUN],
      ['joined where neither cell had a run', { op: 'joinRun', cueId: 2, fxUuid: 'fx-2' }, [null, null, null], ['run-a', 'run-a', null]],
    ])('tells a run %s by which cells share a run, whatever its keys', (_, op, before, saved) => {
      ledger.saw(running(1, before), CTX)
      const edit = ledger.add([op])
      ledger.sending(edit)
      ledger.saw(running(9, before))
      expect(ledger.compare(edit)).toBe('unsaved')
      ledger.saw(running(9, saved))
      expect(ledger.compare(edit)).toBe('saved')
      // Every key given afresh, as by an import.
      ledger.saw(running(9, saved.map((run) => run && `new-${run}`)))
      expect(ledger.compare(edit)).toBe('saved')
      // Something else of its cue has moved, and the run has not.
      ledger.saw(running(9, before, 's2'))
      expect(ledger.compare(edit)).toBe('unclear')
    })

    it.each<[string, TimelineEditOp[], boolean]>([
      ['a run broken or joined', [breakRun, { op: 'joinRun', cueId: 3, fxUuid: 'fx-3' }], true],
      ['own rows set and cleared', [{ op: 'stateSet', cueId: 2, target: HEX, attribute: 'dimmer', value: '0' }, { op: 'stateClear', cueId: 3, target: HEX }], true],
      ['a cue restored', [{ op: 'restore', cueId: 2, layers: [], adHocFx: [], scenery: [] }], true],
      ['an effect filled down', [2, 3].map((cueId) => ({ op: 'fxOn', cueId, fromFxUuid: 'fx-1' })), true],
      ['effects moved down a cue', [2, 3].map((cueId) => ({ op: 'fxOn', cueId, fromFxUuid: `fx-${cueId - 1}` })), false],
      ['an effect cut and pasted', [{ op: 'fxOn', cueId: 3, fromFxUuid: 'fx-1' }, { op: 'fxOff', cueId: 1, fxUuid: 'fx-1' }], false],
      ['a state filled down', [2, 3].map((cueId) => ({ op: 'stateCopy', from: { cueId: 1, target: HEX }, to: { cueId, target: HEX } })), true],
      ['states moved down a cue', [2, 3].map((cueId) => ({ op: 'stateCopy', from: { cueId: cueId - 1, target: HEX }, to: { cueId, target: HEX } })), false],
      [
        'a state cut and pasted',
        [
          { op: 'stateCopy', from: { cueId: 1, target: HEX }, to: { cueId: 2, target: HEX } },
          { op: 'stateClear', cueId: 1, target: HEX },
        ],
        false,
      ],
      ['a state copied along its cue', [{ op: 'stateCopy', from: { cueId: 1, target: HEX }, to: { cueId: 1, target: { type: 'fixture', key: 'hex-2' } } }], true],
      ['a press', [{ op: 'layerPress', cueId: 2, source: LAVENDER, targets: [HEX] }], false],
      [
        'scenery moved down a cue',
        [2, 3].map((cueId) => ({ op: 'scenerySet', cueId, elementUuid: 'tabs', from: { cueId: cueId - 1, elementUuid: 'tabs' } })),
        false,
      ],
    ])('knows whether %s may be sent again', (_, ops, repeatable) => {
      ledger.saw(running(1, ONE_RUN), CTX)
      expect(ledger.add(ops).repeatable).toBe(repeatable)
    })

    it('tells a batch by the part of it that does show', () => {
      ledger.saw(running(1, ONE_RUN), CTX)
      const edit = ledger.add([breakRun, ...on(2)])
      ledger.sending(edit)
      ledger.saw(running(9, ONE_RUN))
      expect(ledger.compare(edit)).toBe('unsaved')
      ledger.saw(running(9, ONE_RUN, 's2'))
      expect(ledger.compare(edit)).toBe('unclear')
      const now = running(9, ['run-a', 'run-b', 'run-b'], 's2')
      ledger.saw({ ...now, timeline: { ...now.timeline, entries: now.timeline.entries.map((e) => (e.cueId === 2 ? { ...e, layers: [layer(42)] } : e)) } })
      expect(ledger.compare(edit)).toBe('saved')
    })

    describe('in the queue', () => {
      beforeEach(() => void vi.useFakeTimers())
      afterEach(() => void vi.useRealTimers())

      /** [op] sent over one run and never answered, on a desk that then restarted with [runs] saved. */
      const restarted = async (op: TimelineEditOp, runs: string[], undone: boolean) => {
        ledger.saw(running(1, ONE_RUN), CTX)
        const edit = ledger.add([op])
        const queue = new SaveQueue()
        const log: string[] = []
        queue.add<null>({
          send: () => {
            ledger.sending(edit)
            log.push('sent')
            return new Promise(() => {})
          },
          onSaved: () => log.push('saved'),
          onRefused: (reason) => log.push(`refused ${reason}`),
          onDropped: (reason) => log.push(`dropped ${reason}`),
          undoSaved: async () => log.push('undid'),
          stateOf: async () => 'UNKNOWN',
          reread: async () => ledger.saw(running(9, runs)),
          compare: () => ledger.compare(edit),
        })
        if (undone) queue.undoNewest()
        await vi.advanceTimersByTimeAsync(NO_ANSWER_AFTER_MS + 1_000)
        return { log, queue }
      }
      const BROKEN = ['run-a', 'run-b', 'run-b']

      it.each([
        ['knows a run broken as saved, and asks nothing', BROKEN, false, ['sent', 'saved']],
        ['goes to the history for one undone while it waited', BROKEN, true, ['sent', 'saved', 'undid']],
        ['drops one undone that never saved', ONE_RUN, true, ['sent', 'dropped undone']],
      ])('%s', async (_, runs, undone, then) => {
        const { log, queue } = await restarted(breakRun, runs, undone)
        expect(log).toEqual(then)
        expect(queue.getSnapshot()).toEqual({ phase: 'idle', count: 0, paused: false })
      })

      it('asks about own rows cleared and undone while it waited, rather than dropping them', async () => {
        const { log, queue } = await restarted({ op: 'stateClear', cueId: 2, target: HEX }, ONE_RUN, true)
        expect(log).toEqual(['sent'])
        expect(queue.getSnapshot()).toMatchObject({ phase: 'ask', count: 1, unsure: true })
      })
    })
  })

  it('has no room for an edit of a cue that left the stack', () => {
    const edit = ledger.add(on(2))
    expect(ledger.unfit(edit)).toBeNull()
    const now = reads(9)
    ledger.saw({ ...now, timeline: { ...now.timeline, entries: now.timeline.entries.filter((e) => e.cueId !== 2) } })
    expect(ledger.unfit(edit)).toBe('Its cue is no longer in this stack')
  })
})
