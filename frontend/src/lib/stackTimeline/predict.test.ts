import { describe, expect, it } from 'vitest'
import type { CueTarget } from '@/api/cuesApi'
import type { StackTimeline, TimelineEditOp, TimelineEntry, TimelineFx, TimelineLayer } from '@/api/stackTimelineApi'
import cases from '../../../../src/test/resources/stackTimeline/edits.fixture.json'
import { fxColumnId } from './columns'
import { predictEdit, type PredictContext, type PredictIds } from './predict'

/**
 * The window's side of the shared Timeline cases (lighting7 ui-latency plan P4): the desk runs the
 * same steps through `timeline/edit` in `CueStackTimelineSharedCasesTest.kt`.
 */
interface CaseLayer {
  look?: string
  palette?: string
  on?: string[]
  amount?: number
  blendMode?: string
  attributeMask?: string
  delayMs?: number
}
interface CaseCue {
  name: string
  layers?: CaseLayer[]
  fx?: { on: string; fxType: string; attribute: string; cycle: number }[]
}
interface CaseStep {
  ops: Record<string, unknown>[]
  changed: string[]
  released?: string[]
  after: Record<string, string[]>
}

const paletteIds = new Map(cases.palettes.map((p, i) => [p.name, i + 1]))
const lookIds = new Map(cases.looks.map((name, i) => [name, i + 1]))
const target = (spelled: string): CueTarget => {
  const at = spelled.indexOf(':')
  return { type: spelled.slice(0, at) as CueTarget['type'], key: spelled.slice(at + 1) }
}

const cellsOf = new Map<string, string[]>(cases.fixtures.map((f) => [f.key, 'cells' in f ? (f.cells ?? []) : []]))
const parents = new Map([...cellsOf].flatMap(([key, cells]) => cells.map((cell) => [cell, key] as const)))
const members = new Map(cases.groups.map((g) => [g.name, g.members]))
const palettes = cases.palettes.map((p) => {
  const own = (('rows' in p ? p.rows : null) ?? []) as { on?: string }[]
  const rows = own.map((r) => {
    const on = r.on != null ? target(r.on) : { type: 'target', key: '' }
    return { targetType: on.type, targetKey: on.key }
  })
  return {
    id: paletteIds.get(p.name)!,
    uuid: `palette-${p.name}`,
    name: p.name,
    family: p.family,
    isGeneric: rows.every((r) => r.targetType !== 'fixture'),
    kind: 'fx' in p ? ('fx' as const) : ('value' as const),
    rows,
  }
})
const CONTEXT: PredictContext = {
  rig: { members: (g) => members.get(g), cellsOf: (f) => cellsOf.get(f), parentOf: (k) => parents.get(k) },
  palette: (id) => palettes.find((p) => p.id === id),
  look: (id) => ({ id, uuid: `look-${id}`, name: cases.looks[id - 1], families: [] }),
}

let made = 1000
/** Ids as the window gives them, one set per change. */
function idsFor(change: string): PredictIds {
  const layers = new Map<string, number>()
  return {
    layer: (cueId, source, nth) => {
      const key = `${cueId}|${source.kind}|${source.id}|${nth}`
      if (!layers.has(key)) layers.set(key, made++)
      return layers.get(key)!
    },
    fx: (cueId, columnId) => `${change}|${cueId}|${columnId}`,
    run: (name) => `${change}|run|${name}`,
  }
}

const heads = (targets: CueTarget[]) => targets.flatMap((t) => (t.type === 'group' ? members.get(t.key)! : [t.key]))

function startOf(cues: CaseCue[]): StackTimeline {
  let id = 1
  return {
    stackId: 1,
    entries: cues.map((cue, i): TimelineEntry => ({
      entryId: 100 + i,
      kind: 'CUE',
      cueId: 10 + i,
      layers: (cue.layers ?? []).map((l, n): TimelineLayer => {
        const targets = (l.on ?? []).map(target)
        const recordId = l.look != null ? lookIds.get(l.look)! : paletteIds.get(l.palette!)!
        return {
          id: id++,
          source: { kind: l.look != null ? 'LOOK' : 'PALETTE', id: recordId, uuid: '', name: (l.look ?? l.palette)!, families: [] },
          targets,
          heads: heads(targets),
          sortOrder: n,
          rank: n + 1,
          enabled: true,
          amount: l.amount ?? 1,
          blendMode: l.blendMode ?? 'OVERRIDE',
          attributeMask: l.attributeMask ?? null,
          stomp: false,
          timed: l.delayMs != null,
          delayMs: l.delayMs ?? null,
          speedMasterUuid: null,
          rateSpeedMasterUuid: null,
        }
      }),
      fx: (cue.fx ?? []).map((fx) => ({
        id: id++,
        uuid: `fx-${id}`,
        runUuid: null,
        fxType: fx.fxType,
        attribute: fx.attribute,
        targetType: target(fx.on).type,
        targetKey: target(fx.on).key,
        family: 'INTENSITY',
        heads: heads([target(fx.on)]),
        settings: { cycle: fx.cycle },
      })),
      scenery: [],
      trackedScenery: [],
    })),
  }
}

class CaseStack {
  private readonly letters = new Map<number, string>()
  constructor(private readonly cues: CaseCue[]) {}

  nameOf(cueId: number): string {
    return this.cues[cueId - 10].name
  }

  wire(value: unknown, timeline: StackTimeline, key = '', kind?: string): unknown {
    if (Array.isArray(value)) return value.map((v) => this.wire(v, timeline, key))
    if (value != null && typeof value === 'object') {
      const record = value as Record<string, unknown>
      return Object.fromEntries(Object.entries(record).map(([k, v]) => [k, this.wire(v, timeline, k, record.kind as string)]))
    }
    if (typeof value !== 'string') return value
    const [cue, at] = value.split('/')
    const entry = () => timeline.entries[this.cues.findIndex((c) => c.name === cue)]
    switch (key) {
      case 'cueId':
      case 'cueIds':
        return entry().cueId
      case 'id':
        return (kind === 'LOOK' ? lookIds : paletteIds).get(value)
      case 'target':
      case 'targets':
        return target(value)
      case 'layerId':
      case 'settingsFrom':
        return entry().layers.find((l) => l.rank === Number(at) && l.reference !== true)!.id
      case 'fxUuid':
      case 'fromFxUuid':
        return entry().fx[Number(at)].uuid
      default:
        return value
    }
  }

  written(timeline: StackTimeline): Record<string, string[]> {
    const runs = new Map<string, string>()
    const letter = <K,>(map: Map<K, string>, key: K) => {
      if (!map.has(key)) map.set(key, String.fromCharCode(97 + map.size))
      return map.get(key)!
    }
    const state = (s: object) => Object.entries(s).map(([k, v]) => `${k} ${v}`).join(' ')
    const out: Record<string, string[]> = {}
    for (const entry of timeline.entries) {
      const lines = [
        ...entry.layers.map((l) => {
          const id = l.reference ? 'rows' : `#${letter(this.letters, l.id)}`
          const on = l.source.kind === 'LOOK' ? '' : ` on ${l.targets.map((t) => `${t.type}:${t.key}`).join(' ') || 'its own'} (${[...l.heads].sort().join(' ')})`
          const settings = [l.amount !== 1 && l.amount, l.blendMode !== 'OVERRIDE' && l.blendMode, l.attributeMask, l.stomp && 'stomp', l.timed && `timed ${l.delayMs}`, !l.enabled && 'off']
          return [`${l.rank} ${l.source.name} ${id}${on}`, ...settings.filter(Boolean)].join(', ')
        }),
        ...entry.fx.map((fx) => {
          const run = fx.runUuid == null ? 'none' : letter(runs, fx.runUuid)
          return `${fx.fxType} ${fx.attribute} on ${fx.targetType}:${fx.targetKey} (${[...fx.heads].sort().join(' ')}), cycle ${String(fx.settings.cycle)}, run ${run}`
        }),
        ...entry.scenery.map((s) => `${s.elementUuid} to ${state(s.state)}${s.transitionMs == null ? '' : ` in ${s.transitionMs}`}`),
        ...entry.trackedScenery.map((s) => `${s.elementUuid} still ${state(s.state)} from ${s.fromCueId == null ? 'the set' : this.nameOf(s.fromCueId)}`),
      ]
      if (lines.length > 0) out[this.nameOf(entry.cueId!)] = lines
    }
    return out
  }
}

describe('the shared Timeline cases', () => {
  for (const shared of cases.cases as unknown as { name: string; cues: CaseCue[]; steps: CaseStep[] }[]) {
    it(shared.name, () => {
      const stack = new CaseStack(shared.cues)
      let timeline = startOf(shared.cues)
      stack.written(timeline)
      shared.steps.forEach((step, i) => {
        const ops = step.ops.map((op) => stack.wire(op, timeline)) as TimelineEditOp[]
        const drawn = predictEdit(timeline, ops, CONTEXT, idsFor(`change-${i}`))
        expect(stack.written(drawn.timeline), `step ${i + 1}`).toEqual(step.after)
        expect(drawn.waiting).toEqual([])
        expect(drawn.answer!.changed.map((id) => stack.nameOf(id)).sort(), `step ${i + 1}: changed`).toEqual(step.changed)
        expect(drawn.answer!.released.map((r) => `${r.source.name} in ${stack.nameOf(r.cueId)}`).sort(), `step ${i + 1}: released`).toEqual(step.released ?? [])
        timeline = drawn.timeline
      })
    })
  }
})

describe('what only the desk can work out', () => {
  const hex1 = target('fixture:hex-1')
  const stack = (cues: CaseCue[]) => startOf(cues)
  const lavender = paletteIds.get('Lavender')!
  const pulse = paletteIds.get('Pulse')!
  const run = (timeline: StackTimeline, ...ops: TimelineEditOp[]) => predictEdit(timeline, ops, CONTEXT, idsFor('change'))

  it('a copied state leaves the cells as they are and names what waits', () => {
    const start = run(stack([{ name: 'Q1' }, { name: 'Q2' }]), { op: 'layerOn', cueId: 10, source: { kind: 'PALETTE', id: lavender }, target: hex1 }).timeline
    const drawn = run(start, { op: 'stateCopy', from: { cueId: 10, target: hex1 }, to: { cueId: 11, target: hex1 } })
    expect(drawn.timeline).toBe(start)
    expect(drawn.waiting).toEqual([{ cueId: 11, columnId: `palette:${lavender}:fixture:hex-1` }])
    expect(drawn.touched).toEqual(new Map([[11, new Set(['hex-1'])]]))
    expect(drawn.answer).toBeNull()
  })

  it('a fresh FX waits in its own column, since the desk fills its settings in', () => {
    const effect = { targetType: 'fixture', targetKey: 'hex-1', fxType: 'Wave', family: 'intensity', attribute: 'dimmer', cycle: 1, blendMode: 'OVERRIDE', order: 'NORMAL' }
    const drawn = run(stack([{ name: 'Q1' }]), { op: 'fxOn', cueId: 10, effect: effect as never })
    expect(drawn.waiting).toEqual([{ cueId: 10, columnId: fxColumnId({ ...effect, attribute: 'dimmer' }) }])
    expect(drawn.touched).toEqual(new Map([[10, new Set(['hex-1'])]]))
  })

  it('a palette this window has not read, and settings from a layer it has not', () => {
    const cue = stack([{ name: 'Q1' }])
    expect(run(cue, { op: 'layerOn', cueId: 10, source: { kind: 'PALETTE', id: 99 }, target: hex1 }).waiting).toEqual([
      { cueId: 10, columnId: 'palette:99:fixture:hex-1' },
    ])
    const lent = run(cue, { op: 'layerOn', cueId: 10, source: { kind: 'PALETTE', id: pulse }, target: hex1, settingsFrom: 4242 })
    expect(lent.timeline.entries[0].layers).toHaveLength(1)
    expect(lent.waiting).toEqual([{ cueId: 10, columnId: `palette:${pulse}:fixture:hex-1` }])
  })

  it('what tracks once the first change is cleared, where the stack may have a set of its own', () => {
    const cues = stack([{ name: 'Q1' }, { name: 'Q2' }])
    const set = run(cues, { op: 'scenerySet', cueId: 10, elementUuid: 'tabs', state: { open: 0 } })
    expect(set.waiting).toEqual([])
    const cleared = run(set.timeline, { op: 'sceneryClear', cueId: 10, elementUuid: 'tabs' })
    expect(cleared.waiting.map((w) => w.cueId)).toEqual([10, 11])
  })
})

it('a cue placed twice changes at both its places, and a marker at none', () => {
  const start = startOf([{ name: 'Q1' }])
  const marker: TimelineEntry = { entryId: 150, kind: 'MARKER', label: 'Scene 2', layers: [], fx: [], scenery: [], trackedScenery: [] }
  const twice: StackTimeline = { ...start, entries: [start.entries[0], marker, { ...start.entries[0], entryId: 101 }] }
  const drawn = predictEdit(twice, [{ op: 'layerOn', cueId: 10, source: { kind: 'LOOK', id: 1 } }], CONTEXT, idsFor('change'))
  expect(drawn.timeline.entries.map((e) => e.layers.length)).toEqual([1, 0, 1])
  expect(drawn.timeline.entries[1]).toBe(marker)
  expect(drawn.answer!.changed).toEqual([10])
  expect(drawn.touched.get(10)).toBe('all')
})

it('a break between two places of one cue parts it from the place above, once', () => {
  const fx = (uuid: string): TimelineFx => ({
    id: 1, uuid, runUuid: 'run', fxType: 'Wave', attribute: 'dimmer', targetType: 'fixture', targetKey: 'hex-1', family: 'INTENSITY', heads: ['hex-1'], settings: {},
  })
  const [q1, q2] = startOf([{ name: 'Q1' }, { name: 'Q2' }]).entries.map((e, i) => ({ ...e, fx: [fx(`fx-${i}`)] }))
  const twice: StackTimeline = { ...startOf([{ name: 'Q1' }]), entries: [q1, q2, { ...q1, entryId: 102 }] }
  const runs = (timeline: StackTimeline) => timeline.entries.map((e) => e.fx[0].runUuid)
  const cut = (timeline: StackTimeline) => predictEdit(timeline, [{ op: 'breakRun', cueId: 11, fxUuid: 'fx-1' }], CONTEXT, idsFor('change'))
  const once = cut(twice)
  expect(runs(once.timeline)).toEqual(['run', expect.not.stringMatching(/^run$/), 'run'])
  expect(cut(once.timeline).timeline).toBe(once.timeline)
})

it('an op the desk would refuse changes nothing here', () => {
  const start = startOf([{ name: 'Q1' }])
  const drawn = predictEdit(start, [{ op: 'fxOff', cueId: 10, fxUuid: 'gone' }, { op: 'layerSettings', cueId: 10, layerId: 77, fields: { amount: 0.5 } }], CONTEXT, idsFor('change'))
  expect(drawn.timeline).toBe(start)
  expect(drawn.answer!.changed).toEqual([])
})
