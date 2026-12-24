import type { CueTarget } from '@/api/cuesApi'
import type { SceneryState } from '@/api/sceneryApi'
import type {
  StackTimeline,
  TimelineCellRef,
  TimelineEditOp,
  TimelineEditResponse,
  TimelineEntry,
  TimelineFx,
  TimelineLayer,
  TimelineScenery,
  TimelineSourceRef,
  TimelineTrackedScenery,
} from '@/api/stackTimelineApi'
import { fxColumnId, layerColumnId, layerTargets, recordColumnId, sceneryColumnId } from './columns'
import { Coverage, type CoverageRig, targetKeyOf } from './coverage'
import {
  isLayerOf,
  layerFills,
  LayerPresser,
  layerSettingsOf,
  NEW_LAYER_ID,
  withLayerSettings,
  type LayerSettings,
  type PressLook,
  type PressRecords,
} from './layerPress'

/**
 * What a timeline edit will leave, worked out in the window so a gesture draws before the desk has
 * answered. The rules are the desk's (`routes/cueStackTimelineEdit.kt`), and both sides run one list
 * of cases, `src/test/resources/stackTimeline/edits.fixture.json`. What only the desk can work out is
 * left as it stands and named in `waiting`; an op the desk would refuse changes nothing here.
 */
export interface PredictContext {
  rig: CoverageRig
  palette: PressRecords['palette']
  look: (id: number) => Omit<PressLook, 'heads'> | undefined
  /** An effect row of another stack, as the clipboard names one. */
  fxNamed?: (uuid: string) => FxAddress | undefined
}

type FxAddress = Pick<TimelineFx, 'fxType' | 'attribute' | 'targetType' | 'targetKey'>

/** Ids for rows the desk has not made yet: the same ones each time a change is worked out again. */
export interface PredictIds {
  layer: (cueId: number, source: TimelineSourceRef, nth: number) => number
  fx: (cueId: number, columnId: string) => string
  run: (name: string) => string
}

export interface Prediction {
  timeline: StackTimeline
  /** The cells whose content waits for the desk, by cue and column. */
  waiting: { cueId: number; columnId: string }[]
  /** The fixtures and heads whose state each cue changes, for its rig cells; `'all'` where unknown. */
  touched: ReadonlyMap<number, ReadonlySet<string> | 'all'>
  /** The answer as far as it can be told, for the gesture's words; null where some of it waits. */
  answer: Pick<TimelineEditResponse, 'changed' | 'released'> | null
}

interface CueState {
  layers: TimelineLayer[]
  fx: TimelineFx[]
  scenery: TimelineScenery[]
}

export function predictEdit(timeline: StackTimeline, ops: readonly TimelineEditOp[], ctx: PredictContext, ids: PredictIds): Prediction {
  return new Batch(timeline, ctx, ids).run(ops)
}

class Batch {
  private readonly coverage: Coverage
  private readonly presser: LayerPresser
  private readonly cues = new Map<number, CueState>()
  /** Each cue as the batch found it, which a copy reads. */
  private readonly start = new Map<number, CueState>()
  private readonly places: { entryId: number; cueId: number }[] = []
  private readonly waiting = new Map<string, { cueId: number; columnId: string }>()
  private readonly touched = new Map<number, Set<string> | 'all'>()
  private readonly released: TimelineEditResponse['released'] = []
  private runs = 0
  private unknown = false

  constructor(
    private readonly timeline: StackTimeline,
    private readonly ctx: PredictContext,
    private readonly ids: PredictIds,
  ) {
    for (const entry of timeline.entries) {
      if (entry.kind !== 'CUE' || entry.cueId == null) continue
      this.places.push({ entryId: entry.entryId, cueId: entry.cueId })
      if (this.cues.has(entry.cueId)) continue
      const state = { layers: entry.layers, fx: entry.fx, scenery: entry.scenery }
      this.cues.set(entry.cueId, state)
      this.start.set(entry.cueId, { ...state })
    }
    this.coverage = new Coverage(ctx.rig)
    this.presser = new LayerPresser(this.coverage, { palette: ctx.palette, look: (id) => this.look(id) })
  }

  run(ops: readonly TimelineEditOp[]): Prediction {
    for (const op of ops) this.apply(op)
    const changed = new Set<number>()
    for (const [cueId, now] of this.cues) {
      const was = this.start.get(cueId)!
      if (now.layers === was.layers && now.fx === was.fx && now.scenery === was.scenery) continue
      if (JSON.stringify(now) === JSON.stringify(was)) continue
      changed.add(cueId)
      this.touchDifference(cueId, was, now)
    }
    return {
      timeline: changed.size === 0 ? this.timeline : { ...this.timeline, entries: this.entries(changed) },
      waiting: [...this.waiting.values()],
      touched: this.touched,
      answer: this.unknown ? null : { changed: [...changed], released: this.released.filter((r) => changed.has(r.cueId)) },
    }
  }

  private apply(op: TimelineEditOp): void {
    switch (op.op) {
      case 'layerOn':
        return this.pressTo(op.cueId, op.source, op.target ?? null, true, this.lentSettings(op))
      case 'layerOff':
        return this.pressTo(op.cueId, op.source, op.target ?? null, false)
      case 'layerPress':
        return this.toggle(op)
      case 'layerSettings':
        return this.layerSettings(op)
      case 'replace':
        return op.cueIds.forEach((cueId) => this.replace(cueId, op.from, op.to, op.keepSettings))
      case 'fxOn':
        return this.fxOn(op)
      case 'fxOff': {
        const cue = this.cues.get(op.cueId)
        if (cue?.fx.some((fx) => fx.uuid === op.fxUuid)) cue.fx = cue.fx.filter((fx) => fx.uuid !== op.fxUuid)
        return
      }
      case 'breakRun':
      case 'joinRun':
        return this.moveRun(op)
      case 'scenerySet':
        return this.scenerySet(op)
      case 'sceneryClear': {
        const cue = this.cues.get(op.cueId)
        if (cue?.scenery.some((s) => s.elementUuid === op.elementUuid)) {
          cue.scenery = cue.scenery.filter((s) => s.elementUuid !== op.elementUuid)
        }
        return
      }
      case 'restore':
        this.waitForCue(op.cueId, () => true)
        this.touch(op.cueId, 'all')
        return
      case 'stateSet':
        return this.ownRow(op.cueId, op.target)
      case 'stateClear':
        return this.ownRow(op.cueId, op.target)
      case 'stateCopy':
        return this.stateCopy(op)
    }
  }

  // ── Layers ──────────────────────────────────────────────────────────────────────────────────────

  private lentSettings(op: Extract<TimelineEditOp, { op: 'layerOn' }>): LayerSettings | null {
    if (op.settingsFrom == null) return null
    const from = this.startLayer(op.settingsFrom)
    if (from == null) this.wait(op.cueId, recordColumn(op.source, op.target ?? null))
    return from == null ? null : layerSettingsOf(from)
  }

  private startLayer(id: number): TimelineLayer | undefined {
    for (const cue of this.start.values()) {
      const layer = cue.layers.find((l) => l.id === id && l.reference !== true)
      if (layer != null) return layer
    }
    return undefined
  }

  /** The press where it lands on the arm asked for; the cue as it is where it is there already. */
  private pressTo(cueId: number, source: TimelineSourceRef, target: CueTarget | null, on: boolean, settings: LayerSettings | null = null): void {
    const cue = this.cues.get(cueId)
    if (cue == null) return
    const pressed = this.presser.press(cue.layers, source, target == null ? [] : [target], settings)
    if (pressed == null) return this.wait(cueId, recordColumn(source, target))
    if (pressed.result.applied !== on) return
    this.write(cueId, cue, pressed.result.layers)
    this.noteReleased(cueId, pressed.result.released)
  }

  private toggle(op: Extract<TimelineEditOp, { op: 'layerPress' }>): void {
    const cue = this.cues.get(op.cueId)
    if (cue == null) return
    const targets = op.source.kind === 'LOOK' ? [] : (op.targets ?? [])
    const pressed = this.presser.press(cue.layers, op.source, targets)
    if (pressed == null) {
      for (const target of targets.length === 0 ? [null] : targets) this.wait(op.cueId, recordColumn(op.source, target))
      return
    }
    const family = op.source.kind === 'PALETTE' ? this.ctx.palette(op.source.id)?.family : null
    if (pressed.result.applied && op.families != null && op.families.length > 0 && family != null && !op.families.includes(family)) return
    this.write(op.cueId, cue, pressed.result.layers)
    this.noteReleased(op.cueId, pressed.result.released)
  }

  private layerSettings(op: Extract<TimelineEditOp, { op: 'layerSettings' }>): void {
    const cue = this.cues.get(op.cueId)
    if (cue == null) return
    const stored = (layer: TimelineLayer) => layer.reference !== true
    const at =
      op.layerId != null
        ? cue.layers.findIndex((l) => l.id === op.layerId && stored(l))
        : cue.layers.findLastIndex((l) => stored(l) && layerFills(l, op.cell!.source, op.cell!.target ?? null))
    if (at < 0) return
    let layer = cue.layers[at]
    if (op.settingsFrom != null) {
      const from = this.startLayer(op.settingsFrom)
      if (from == null) return layerTargets(layer).forEach((target) => this.wait(op.cueId, layerColumnId(layer, target)))
      const { amount, blendMode, attributeMask, stomp, delayMs, intervalMs, randomWindowMs } = layerSettingsOf(from)
      layer = withLayerSettings(layer, { amount, blendMode, attributeMask, stomp, delayMs, intervalMs, randomWindowMs })
    }
    if (op.fields != null) layer = withLayerSettings(layer, op.fields)
    this.write(op.cueId, cue, cue.layers.map((l, i) => (i === at ? layer : l)))
  }

  private replace(cueId: number, from: TimelineCellRef, to: TimelineCellRef, keepSettings: boolean): void {
    const cue = this.cues.get(cueId)
    if (cue == null) return
    const fromTarget = from.target ?? null
    const toTarget = to.target ?? null
    const fills = (ref: TimelineCellRef) => cue.layers.some((l) => layerFills(l, ref.source, ref.target ?? null))
    if (!fills(from)) return
    if (fills(to)) return this.pressTo(cueId, from.source, fromTarget, false)
    const fromLayer = cue.layers.findLast((l) => l.reference !== true && layerFills(l, from.source, fromTarget))
    const toPalette = to.source.kind === 'PALETTE' ? this.ctx.palette(to.source.id) : undefined
    if (!keepSettings || fromLayer == null || toPalette?.kind === 'value') {
      this.pressTo(cueId, from.source, fromTarget, false)
      this.pressTo(cueId, to.source, toTarget, true)
      return
    }
    const off = this.presser.press(cue.layers, from.source, fromTarget == null ? [] : [fromTarget])
    const afterOff = off != null && !off.result.applied ? off.result.layers : cue.layers
    const attributeMask = toPalette != null ? toPalette.family : from.source.kind === 'PALETTE' ? null : fromLayer.attributeMask
    const on = this.presser.press(afterOff, to.source, toTarget == null ? [] : [toTarget], { ...layerSettingsOf(fromLayer), attributeMask })
    if (on == null) return this.wait(cueId, recordColumn(to.source, toTarget))
    if (!on.result.applied) return this.write(cueId, cue, afterOff)
    const below = new Set(cue.layers.slice(0, cue.layers.indexOf(fromLayer)).map((l) => l.id))
    const rest = on.result.layers.filter((l) => l !== on.arriving)
    const placed = on.arriving != null && on.arriving.id === NEW_LAYER_ID ? inPlace(rest, on.arriving, below) : on.result.layers
    this.write(cueId, cue, placed)
    this.noteReleased(cueId, on.result.released)
  }

  /**
   * [layers] as the cue's, numbered as the desk numbers them. A record's layers keep its stored ids
   * in order, whichever of them stayed, as `writeCueChildren` pairs them.
   */
  private write(cueId: number, cue: CueState, layers: readonly TimelineLayer[]): void {
    const before = cue.layers.filter((l) => l.reference !== true)
    const stored = layers.filter((l) => l.reference !== true)
    const references = layers.filter((l) => l.reference === true)
    const moved = stored.length !== before.length || stored.some((l, i) => l !== before[i])
    const used = new Map<string, number>()
    const numbered = !moved
      ? stored
      : stored.map((layer, i) => {
          const key = `${layer.source.kind}:${layer.source.id}`
          const nth = used.get(key) ?? 0
          used.set(key, nth + 1)
          const id = before.filter((l) => isLayerOf(l, layer.source))[nth]?.id ?? this.ids.layer(cueId, layer.source, nth)
          return { ...layer, id, sortOrder: i, rank: i + 1 }
        })
    const top = numbered.length === 0 ? 0 : (numbered[numbered.length - 1].rank ?? numbered.length)
    cue.layers = [...numbered, ...references.map((layer, i) => (layer.rank === top + i + 1 ? layer : { ...layer, rank: top + i + 1 }))]
  }

  private noteReleased(cueId: number, released: readonly TimelineLayer[]): void {
    for (const layer of released) {
      const { kind, id, uuid, name } = layer.source
      this.released.push({ cueId, source: { kind, id, uuid, name }, targets: layer.targets })
    }
  }

  private look(id: number): PressLook | undefined {
    const look = this.ctx.look(id)
    if (look == null) return undefined
    for (const cue of this.start.values()) {
      const drawn = cue.layers.find((l) => isLayerOf(l, { kind: 'LOOK', id }))
      if (drawn != null) return { ...look, heads: drawn.heads }
    }
    return { ...look, heads: null }
  }

  // ── Effects ─────────────────────────────────────────────────────────────────────────────────────

  private fxOn(op: Extract<TimelineEditOp, { op: 'fxOn' }>): void {
    const cue = this.cues.get(op.cueId)
    if (cue == null) return
    if (op.effect != null) return this.waitForFx(op.cueId, { ...op.effect, attribute: op.effect.attribute ?? null })
    const source = [...this.start].flatMap(([cueId, c]) => c.fx.map((fx) => ({ cueId, fx }))).find((s) => s.fx.uuid === op.fromFxUuid)
    if (source == null) {
      const named = op.fromFxUuid == null ? undefined : this.ctx.fxNamed?.(op.fromFxUuid)
      if (named == null) this.unknown = true
      else this.waitForFx(op.cueId, op.target == null ? named : { ...named, targetType: op.target.type, targetKey: op.target.key })
      return
    }
    const elsewhere = op.target != null && (op.target.type !== source.fx.targetType || op.target.key !== source.fx.targetKey)
    const placed: TimelineFx = elsewhere
      ? { ...source.fx, targetType: op.target!.type, targetKey: op.target!.key, heads: this.fxHeads(op.target!.type, op.target!.key) }
      : source.fx
    const columnId = fxColumnId(placed)
    const stored = cue.fx.find((fx) => fxColumnId(fx) === columnId)
    if (stored != null) {
      if (JSON.stringify(stored.settings) === JSON.stringify(placed.settings)) return
      cue.fx = cue.fx.map((fx) => (fx === stored ? { ...stored, settings: placed.settings } : fx))
      return
    }
    let runUuid: string
    const live = this.cues.get(source.cueId)?.fx.find((fx) => fx.uuid === source.fx.uuid)
    if (elsewhere || op.newRun) runUuid = this.newRun()
    else if (live?.runUuid != null) runUuid = live.runUuid
    else {
      runUuid = source.fx.runUuid ?? this.newRun()
      if (live != null) this.setRun(source.cueId, live, runUuid)
    }
    cue.fx = [...cue.fx, { ...placed, id: 0, uuid: this.ids.fx(op.cueId, columnId), runUuid }]
  }

  private fxHeads(targetType: string, targetKey: string): string[] {
    if (targetType !== 'selection') return this.coverage.keysOf([{ type: targetType as CueTarget['type'], key: targetKey }])
    try {
      return this.coverage.keysOf(JSON.parse(targetKey) as CueTarget[])
    } catch {
      return []
    }
  }

  private newRun(): string {
    return this.ids.run(String(this.runs++))
  }

  private setRun(cueId: number, row: TimelineFx, runUuid: string): void {
    const cue = this.cues.get(cueId)!
    cue.fx = cue.fx.map((fx) => (fx.uuid === row.uuid ? { ...fx, runUuid } : fx))
  }

  private moveRun(op: Extract<TimelineEditOp, { op: 'breakRun' | 'joinRun' }>): void {
    const row = this.cues.get(op.cueId)?.fx.find((fx) => fx.uuid === op.fxUuid)
    const at = this.places.findIndex((p) => p.cueId === op.cueId && (op.entryId == null || p.entryId === op.entryId))
    if (row == null || at < 0) return
    const columnId = fxColumnId(row)
    const inColumn = (cueId: number) => this.cues.get(cueId)?.fx.find((fx) => fxColumnId(fx) === columnId)
    let key: string
    // The cell a break leaves its run in, wherever else its cue is placed.
    let above: TimelineFx | undefined
    if (op.op === 'breakRun') {
      if (row.runUuid == null) return
      let place = at - 1
      while (place >= 0 && inColumn(this.places[place].cueId)?.uuid === row.uuid) place--
      above = place < 0 ? undefined : inColumn(this.places[place].cueId)
      // It starts its run already.
      if (above?.runUuid !== row.runUuid) return
      key = this.newRun()
    } else {
      const joined = at === 0 ? undefined : inColumn(this.places[at - 1].cueId)
      if (joined == null || (joined.runUuid != null && joined.runUuid === row.runUuid)) return
      key = joined.runUuid ?? this.newRun()
      if (joined.runUuid == null) this.setRun(this.places[at - 1].cueId, joined, key)
    }
    const old = row.runUuid
    this.setRun(op.cueId, row, key)
    if (old == null) return
    for (const { cueId } of this.places.slice(at + 1)) {
      const below = inColumn(cueId)
      if (below == null || below.uuid === above?.uuid) return
      if (below.uuid === row.uuid) continue
      if (below.runUuid !== old) return
      this.setRun(cueId, below, key)
    }
  }

  // ── Scenery ─────────────────────────────────────────────────────────────────────────────────────

  private scenerySet(op: Extract<TimelineEditOp, { op: 'scenerySet' }>): void {
    const cue = this.cues.get(op.cueId)
    if (cue == null) return
    const from = op.from == null ? undefined : this.start.get(op.from.cueId)?.scenery.find((s) => s.elementUuid === op.from!.elementUuid)
    const state = op.state ?? from?.state
    if (state == null) return this.wait(op.cueId, sceneryColumnId(op.elementUuid))
    const change: TimelineScenery = { elementUuid: op.elementUuid, state, transitionMs: op.transitionMs ?? from?.transitionMs ?? null }
    cue.scenery = cue.scenery.some((s) => s.elementUuid === op.elementUuid)
      ? cue.scenery.map((s) => (s.elementUuid === op.elementUuid ? change : s))
      : [...cue.scenery, change]
  }

  /**
   * What each place tracks of the elements a scenery change moved. Where walking the stack as it was
   * does not give what the desk drew, or the state would come from a stack's set no place shows, the
   * cells below wait for the desk.
   */
  private track(): Map<number, TimelineTrackedScenery[]> {
    const elements = new Set<string>()
    for (const [cueId, now] of this.cues) {
      const was = this.start.get(cueId)!
      if (now.scenery === was.scenery) continue
      for (const s of [...now.scenery, ...was.scenery]) elements.add(s.elementUuid)
    }
    const out = new Map<number, TimelineTrackedScenery[]>()
    if (elements.size === 0) return out
    const entries = this.timeline.entries.filter((e) => e.kind === 'CUE' && e.cueId != null)
    for (const entry of entries) out.set(entry.entryId, entry.trackedScenery)
    for (const elementUuid of elements) {
      const drawn = entries.map((e) => e.trackedScenery.find((t) => t.elementUuid === elementUuid) ?? null)
      const set = drawn.find((t) => t != null && t.fromCueId == null)?.state ?? null
      const walk = (cues: ReadonlyMap<number, CueState>) =>
        trackedDown(entries.map((e) => ({ cueId: e.cueId!, own: cues.get(e.cueId!)!.scenery.find((s) => s.elementUuid === elementUuid)?.state ?? null })), set)
      const same = JSON.stringify(walk(this.start).map(trackedKey)) === JSON.stringify(drawn.map(trackedKey))
      // The first cue sets it, so a stack's own set, if there is one, is nowhere to be read.
      const hidden = set == null && this.start.get(entries[0].cueId!)!.scenery.some((s) => s.elementUuid === elementUuid)
      const next = walk(this.cues)
      entries.forEach((entry, i) => {
        const own = this.cues.get(entry.cueId!)!.scenery.some((s) => s.elementUuid === elementUuid)
        if (!own && (!same || (hidden && next[i] == null))) return this.wait(entry.cueId!, sceneryColumnId(elementUuid))
        const tracked = next[i] == null ? null : { elementUuid, ...next[i] }
        const list = out.get(entry.entryId)!
        const at = list.findIndex((t) => t.elementUuid === elementUuid)
        out.set(
          entry.entryId,
          tracked == null ? list.filter((_, n) => n !== at) : at < 0 ? [...list, tracked] : list.map((t, n) => (n === at ? tracked : t)),
        )
      })
    }
    return out
  }

  // ── States, which the desk works out ────────────────────────────────────────────────────────────

  private ownRow(cueId: number, target: CueTarget): void {
    this.unknown = true
    this.touch(cueId, this.coverage.keysOf([target]))
    this.waitForCue(cueId, (columnTarget, kind) => kind === 'reference' && targetKeyOf(columnTarget) === targetKeyOf(target))
  }

  private stateCopy(op: Extract<TimelineEditOp, { op: 'stateCopy' }>): void {
    this.ownRow(op.to.cueId, op.to.target)
    const on = (target: CueTarget) => (at: CueTarget) => targetKeyOf(at) === targetKeyOf(target)
    this.waitForCue(op.to.cueId, on(op.to.target))
    const source = this.start.get(op.from.cueId)
    if (source == null) return
    for (const layer of source.layers) {
      if (layer.reference === true && layer.targets.some(on(op.from.target))) this.wait(op.to.cueId, layerColumnId(layer, op.to.target))
    }
    for (const fx of source.fx) {
      if (!on(op.from.target)({ type: fx.targetType as CueTarget['type'], key: fx.targetKey })) continue
      this.wait(op.to.cueId, fxColumnId({ ...fx, targetType: op.to.target.type, targetKey: op.to.target.key }))
    }
  }

  // ── What waits, and what a cue's rig cells hang on ──────────────────────────────────────────────

  private wait(cueId: number, columnId: string): void {
    this.unknown = true
    this.waiting.set(`${cueId}|${columnId}`, { cueId, columnId })
  }

  private waitForFx(cueId: number, fx: FxAddress): void {
    this.wait(cueId, fxColumnId(fx))
    this.touch(cueId, this.fxHeads(fx.targetType, fx.targetKey))
  }

  /** Every drawn palette, FX and scenery cell of a cue on a target [on] names. */
  private waitForCue(cueId: number, on: (target: CueTarget, kind: 'reference' | 'layer' | 'fx') => boolean): void {
    const cue = this.cues.get(cueId)
    if (cue == null) return
    for (const layer of cue.layers) {
      if (layer.source.kind === 'LOOK') continue
      for (const target of layer.targets) if (on(target, layer.reference ? 'reference' : 'layer')) this.wait(cueId, layerColumnId(layer, target))
    }
    for (const fx of cue.fx) {
      if (on({ type: fx.targetType as CueTarget['type'], key: fx.targetKey }, 'fx')) this.wait(cueId, fxColumnId(fx))
    }
  }

  private touch(cueId: number, heads: readonly string[] | 'all'): void {
    const known = this.touched.get(cueId)
    if (known === 'all') return
    if (heads === 'all') this.touched.set(cueId, 'all')
    else this.touched.set(cueId, new Set([...(known ?? []), ...heads]))
  }

  private touchDifference(cueId: number, was: CueState, now: CueState): void {
    // A layer's id and rank, and an effect's run, land nothing of their own.
    const layerKey = (l: TimelineLayer) => JSON.stringify({ ...l, id: 0, rank: 0, sortOrder: 0 })
    const fxKey = (fx: TimelineFx) => JSON.stringify({ ...fx, id: 0, uuid: '', runUuid: '' })
    const touch = (rows: readonly (TimelineLayer | TimelineFx)[]) => {
      for (const row of rows) {
        const whole = 'source' in row && row.source.kind === 'LOOK' && row.heads.length === 0
        this.touch(cueId, whole ? 'all' : row.heads)
      }
    }
    const without = <R,>(rows: readonly R[], others: readonly R[], keyOf: (row: R) => string) => {
      const keys = new Set(others.map(keyOf))
      return rows.filter((row) => !keys.has(keyOf(row)))
    }
    touch([...without(was.layers, now.layers, layerKey), ...without(now.layers, was.layers, layerKey)])
    touch([...without(was.fx, now.fx, fxKey), ...without(now.fx, was.fx, fxKey)])
  }

  private entries(changed: ReadonlySet<number>): TimelineEntry[] {
    const tracked = this.track()
    return this.timeline.entries.map((entry) => {
      const trackedScenery = tracked.get(entry.entryId) ?? entry.trackedScenery
      const moved = JSON.stringify(trackedScenery) !== JSON.stringify(entry.trackedScenery)
      if (entry.cueId == null || (!changed.has(entry.cueId) && !moved)) return entry
      const cue = this.cues.get(entry.cueId)!
      return { ...entry, layers: cue.layers, fx: cue.fx, scenery: cue.scenery, trackedScenery: moved ? trackedScenery : entry.trackedScenery }
    })
  }
}

interface Tracked {
  state: SceneryState
  fromCueId: number | null
}

/** One element's tracked state at each place: every value an earlier cue, else the stack's [set], gave it that the cue there does not. */
function trackedDown(places: readonly { cueId: number; own: SceneryState | null }[], set: SceneryState | null): (Tracked | null)[] {
  const held = new Map<string, { value: unknown; place: number }>(Object.entries(set ?? {}).map(([key, value]) => [key, { value, place: -1 }]))
  return places.map(({ own }, place) => {
    const tracked = [...held].filter(([key]) => own == null || !(key in own))
    for (const [key, value] of Object.entries(own ?? {})) held.set(key, { value, place })
    if (tracked.length === 0) return null
    const newest = Math.max(...tracked.map(([, from]) => from.place))
    return {
      state: Object.fromEntries(tracked.map(([key, from]) => [key, from.value])) as SceneryState,
      fromCueId: newest < 0 ? null : places[newest].cueId,
    }
  })
}

function trackedKey(tracked: Tracked | null): string | null {
  return tracked == null ? null : JSON.stringify([Object.entries(tracked.state).sort(([a], [b]) => (a < b ? -1 : 1)), tracked.fromCueId])
}

function recordColumn(source: TimelineSourceRef, target: CueTarget | null): string {
  return recordColumnId(source.kind === 'LOOK' ? 'look' : 'palette', source.id, source.kind === 'LOOK' ? null : target)
}

/** [layer] put above the stored layers named in [below], where the one it replaces was. */
function inPlace(rest: readonly TimelineLayer[], layer: TimelineLayer, below: ReadonlySet<number>): TimelineLayer[] {
  const at = rest.filter((l) => below.has(l.id)).length
  return [...rest.slice(0, at), layer, ...rest.slice(at)]
}
