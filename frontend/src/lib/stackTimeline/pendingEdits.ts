import type { StackMoveInDarkPlan } from '@/api/cueStacksApi'
import type { CueTarget } from '@/api/cuesApi'
import type { StackCues, StackTimeline, TimelineEditOp, TimelineEntry, TimelineFx, TimelineLayer, TimelineRig, TimelineRigEntry, TimelineSourceRef } from '@/api/stackTimelineApi'
import { fxColumnId, layerColumnId, layerTargets, recordColumnId, sceneryColumnId } from './columns'
import { Coverage, targetKeyOf } from './coverage'
import { editedCues } from './edits'
import { kept } from './kept'
import { isLayerOf } from './layerPress'
import { predictEdit, type PredictContext, type PredictIds, type Prediction } from './predict'
import { rigColumnId } from './rig'

/** The desk's three reads of one stack that the Timeline draws from. */
export interface TimelineReads {
  timeline: StackTimeline | undefined
  rig: TimelineRig | undefined
  dark: StackMoveInDarkPlan | undefined
}

/** The reads with this window's changes over them. Cells are named by [timelineCellKey]. */
export interface TimelineView extends TimelineReads {
  /** Cells whose content only the desk can work out, until it answers. */
  waiting: ReadonlySet<string>
  /** Cells a change not saved yet writes. */
  unsaved: ReadonlySet<string>
}

export function timelineCellKey(cueId: number, columnId: string): string {
  return `${cueId}|${columnId}`
}

/** One gesture's edit, from when it was made until the desk's reads hold it. */
export interface PendingEdit {
  readonly ops: readonly TimelineEditOp[]
  readonly ids: EditIds
  /** The cells its ops name. */
  readonly named: ReadonlySet<string>
  /** Those, and the cells a press takes the family's other palettes off or splits a group into. */
  readonly cells: ReadonlySet<string>
  /** The heads each record gains or loses, whichever cell they are drawn in. */
  readonly heads: ReadonlySet<string>
  /** Those of the records its ops press. */
  readonly pressed: ReadonlySet<string>
  readonly cues: ReadonlySet<number>
  /** Whether a desk that has it is left as it was by having it again. */
  readonly repeatable: boolean
  /** Saved with no word of what it left: drawn as predicted until a read holds this revision. */
  savedAt: number | null
  /** What its cues held when it was first sent, and what it would leave: null where that cannot be told, or shows no difference. */
  sentOver: { timeline: string; rig: string; left: string | null } | null
  prediction: Prediction | null
}

/** What an answer says of the stack; [moveInDark] is null where it says nothing newer. */
type StackSaid = Pick<StackCues, 'entries' | 'rigEntries'> & { moveInDark: StackMoveInDarkPlan | null }

/** That, until each read has caught up with it. */
type Answered = StackSaid & { revision: number }

const NOTHING: ReadonlySet<string> = new Set()

/** Far above any row id the desk gives, and still whole numbers. */
const FIRST_LAYER_ID = 2 ** 40
const NEW_ID = 'new:'
/** This window's own, so an id it gives, which a copy can carry to another, is never one of the other's. */
const WINDOW = Math.floor(Math.random() * 2 ** 31)
let lastId = 0
/** The desk's ids for rows this window's edits have made, on whichever stack. */
const made = new Map<number | string, number | string>()
/** Moves with [made]. */
let knownIds = 0

function madeRow(id: number | string, real: number | string) {
  if (made.get(id) === real) return
  made.set(id, real)
  knownIds++
}

/** The ids of the rows an edit makes, the same ones however often it is worked out. */
class EditIds implements PredictIds {
  readonly layers = new Map<number, { cueId: number; kind: string; sourceId: number; nth: number }>()
  readonly effects = new Map<string, { cueId: number; columnId: string }>()
  private readonly known = new Map<string, number | string>()

  layer: PredictIds['layer'] = (cueId, source, nth) =>
    this.once(`layer|${cueId}|${source.kind}|${source.id}|${nth}`, () => {
      const id = FIRST_LAYER_ID + WINDOW * 2 ** 20 + ++lastId
      this.layers.set(id, { cueId, kind: source.kind, sourceId: source.id, nth })
      return id
    })

  fx: PredictIds['fx'] = (cueId, columnId) =>
    this.once(`fx|${cueId}|${columnId}`, () => {
      const id = `${NEW_ID}${WINDOW}-${++lastId}`
      this.effects.set(id, { cueId, columnId })
      return id
    })

  run: PredictIds['run'] = (name) => this.once(`run|${name}`, () => `${NEW_ID}${WINDOW}-${++lastId}`)

  private once<T extends number | string>(key: string, make: () => T): T {
    const known = this.known.get(key) as T | undefined
    if (known != null) return known
    const id = make()
    this.known.set(key, id)
    return id
  }
}

function isNewId(value: unknown): value is number | string {
  return typeof value === 'number' ? value >= FIRST_LAYER_ID : typeof value === 'string' && value.startsWith(NEW_ID)
}

/**
 * One stack's Timeline edits not yet in the desk's reads (`frontend/docs/ui-saving.md`), and what the
 * answered ones left. The view is always the desk's last read, then the answers it has not caught up
 * with, then each edit in the order it was made; so a refused edit is taken out by leaving it out,
 * and a late read never puts back what an answer moved on from.
 */
export class TimelineLedger {
  private edits: PendingEdit[] = []
  private answers: Answered[] = []
  private reads: TimelineReads = { timeline: undefined, rig: undefined, dark: undefined }
  private ctx: PredictContext | null = null
  private readonly listeners = new Set<() => void>()
  private version = 0
  private drawn: TimelineView | null = null
  /** [drawn]'s timeline before its entries were swapped for those last drawn: what the next edit is worked out over. */
  private edited: StackTimeline | undefined
  private readonly predictions = kept<EditIds, Prediction>()
  /** What [base] last answered, and for which reads and answers. */
  private basis: { reads: TimelineReads; answers: Answered[]; value: TimelineReads } | null = null

  readonly subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn)
    return () => {
      this.listeners.delete(fn)
    }
  }

  /** Moves whenever the view would. */
  readonly getVersion = (): number => this.version

  /** Whether an edit is not saved yet, so the desk cannot be asked about what is drawn. */
  get hasUnsaved(): boolean {
    return this.edits.some((e) => e.savedAt == null)
  }

  /** The desk's latest reads, as the view or a recovery has them; drops what they have caught up with. */
  saw(reads: TimelineReads, ctx: PredictContext | null = this.ctx): void {
    this.reads = reads
    this.ctx = ctx
    const caughtUp = this.edits.filter((e) => e.savedAt != null && has(reads.timeline, e.savedAt))
    for (const edit of caughtUp) this.learnIds(edit, reads.timeline?.entries ?? [])
    const edits = this.edits.filter((e) => !caughtUp.includes(e))
    const answers = this.answers.filter((a) => !(has(reads.timeline, a.revision) && has(reads.rig, a.revision) && has(reads.dark, a.revision)))
    if (edits.length === this.edits.length && answers.length === this.answers.length) return
    this.edits = edits
    this.answers = answers
    this.changed()
  }

  /** Adds an edit over what is drawn. */
  add(ops: readonly TimelineEditOp[]): PendingEdit {
    const { rig } = this.view()
    const timeline = this.edited
    const cues = editedCues(ops)
    const ids = new EditIds()
    const named = new Set(ops.flatMap((op) => cellsOf(op, timeline, rig)))
    const layerHeads = (cueId: number, layer: TimelineLayer) =>
      layer.heads
        .flatMap((head) => [head, ...(this.ctx?.rig.cellsOf(head) ?? [])])
        .map((head) => `${cueId}|${layer.source.kind}:${layer.source.id}|${head}`)
    const left = timeline == null || this.ctx == null ? timeline : this.predict(ops, ids, timeline, this.ctx).timeline
    const cells = new Set([...named, ...layersMoved(cues, timeline, left, layerCells)])
    const heads = new Set(layersMoved(cues, timeline, left, layerHeads))
    const pressed = new Set(layersMoved(cues, timeline, left, layerHeads, ops.flatMap(pressedBy)))
    const repeatable = isRepeatable(ops, cells, timeline, this.ctx)
    const edit: PendingEdit = { ops, ids, named, cells, heads, pressed, cues, repeatable, savedAt: null, sentOver: null, prediction: null }
    this.edits = [...this.edits, edit]
    this.changed()
    this.view()
    return edit
  }

  /** Takes an edit back: refused, undone or discarded. */
  drop(edit: PendingEdit): void {
    if (!this.edits.includes(edit)) return
    this.edits = this.edits.filter((e) => e !== edit)
    this.changed()
  }

  /** The desk saved an edit: what it answered stands in for the prediction until its reads say so themselves. */
  saved(edit: PendingEdit, answer: { changed: readonly number[]; after?: StackSaid | null; revision?: number } | null): void {
    const { after, revision } = answer ?? {}
    if (revision == null || (after == null && answer!.changed.length === 0)) {
      // Known by the state just read, which has the rows it made.
      if (answer == null) this.learnIds(edit, this.base().timeline?.entries ?? [])
      return this.drop(edit)
    }
    if (after == null) {
      edit.savedAt = revision
      return this.saw(this.reads)
    }
    this.learnIds(edit, after.entries)
    this.edits = this.edits.filter((e) => e !== edit)
    this.landed(after, revision)
  }

  /** The desk said this of the stack, for an edit here or a change made elsewhere. */
  landed(said: StackSaid, revision: number): void {
    const { entries, rigEntries, moveInDark } = said
    // Each entry, and the plan, from its newest answer alone, so what is held never outgrows the stack.
    const without = <E extends { entryId: number }>(held: E[], newer: readonly E[]) => {
      const ids = new Set(newer.map((e) => e.entryId))
      return held.filter((e) => !ids.has(e.entryId))
    }
    const [older, newer] = [this.answers.filter((a) => a.revision <= revision), this.answers.filter((a) => a.revision > revision)]
    const next: Answered = {
      revision,
      entries: without(entries, newer.flatMap((a) => a.entries)),
      rigEntries: without(rigEntries, newer.flatMap((a) => a.rigEntries)),
      moveInDark: newer.some((a) => a.moveInDark != null) ? null : moveInDark,
    }
    const kept = older.map((a) => ({
      ...a,
      entries: without(a.entries, entries),
      rigEntries: without(a.rigEntries, rigEntries),
      moveInDark: moveInDark == null ? a.moveInDark : null,
    }))
    this.answers = [...kept, next, ...newer].filter((a) => a.entries.length + a.rigEntries.length > 0 || a.moveInDark != null)
    this.changed()
    this.saw(this.reads)
  }

  /** [ops], or a copy, with the desk's ids for the rows edits here made, or null where one never came to be. */
  readonly resolve = <T>(ops: T): T | null => {
    const { value, missing } = this.withKnownIds(ops)
    return missing ? null : value
  }

  private withKnownIds<T>(ops: T): { value: T; missing: boolean } {
    let missing = false
    const walk = (value: unknown): unknown => {
      if (isNewId(value)) {
        const real = made.get(value)
        if (real == null) missing = true
        return real ?? value
      }
      if (Array.isArray(value)) return value.map(walk)
      if (typeof value === 'object' && value != null) return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, walk(v)]))
      return value
    }
    return { value: walk(ops) as T, missing }
  }

  /** Notes what [compare] will tell a save by, as [edit] is first sent. */
  sending(edit: PendingEdit): void {
    if (edit.sentOver != null) return
    const { timeline, rig } = this.base()
    const after = timeline == null || this.ctx == null ? null : this.predict(edit.ops, edit.ids, timeline, this.ctx)
    const held = contentOf(edit.cues, withJoins(timeline?.entries))
    const left = after?.answer == null ? null : contentOf(edit.cues, withJoins(after.timeline.entries))
    edit.sentOver = { timeline: held, rig: contentOf(edit.cues, rig?.entries), left: left === held ? null : left }
  }

  /**
   * Whether [later] was made over [earlier]: it names a cell the earlier one wrote, turns on or off a
   * record on heads the earlier one put it on or took it off, or reads a row or a cue the earlier one left.
   */
  dependsOn(later: PendingEdit, earlier: PendingEdit): boolean {
    for (const cell of later.named) if (earlier.cells.has(cell)) return true
    for (const head of later.pressed) if (earlier.heads.has(head)) return true
    for (const op of later.ops) {
      if ((op.op === 'stateCopy' || op.op === 'scenerySet') && op.from != null && earlier.cues.has(op.from.cueId)) return true
      if (op.op === 'restore' && earlier.cues.has(op.cueId)) return true
    }
    const rows = new Set<unknown>([...earlier.ids.layers.keys(), ...earlier.ids.effects.keys()])
    let named = false
    JSON.stringify(later.ops, (_key, value: unknown) => {
      if (rows.has(value)) named = true
      return value
    })
    return named
  }

  /** After a read: whether the desk's state has [edit], where it no longer knows the edit's id. */
  compare(edit: PendingEdit): 'saved' | 'unsaved' | 'unclear' {
    if (edit.sentOver == null) return 'unsaved'
    const { left } = edit.sentOver
    // It may write what a read does not show, such as an effect's delay, so a read that has not moved says nothing of it.
    if (left == null) return 'unclear'
    const { timeline, rig } = this.base()
    const now = contentOf(edit.cues, withJoins(timeline?.entries))
    if (now === left) return 'saved'
    return now === edit.sentOver.timeline && contentOf(edit.cues, rig?.entries) === edit.sentOver.rig ? 'unsaved' : 'unclear'
  }

  /** After a read: why [edit] can no longer be sent, or null. */
  unfit(edit: PendingEdit): string | null {
    const entries = this.base().timeline?.entries
    if (entries == null) return null
    const inStack = new Set(entries.map((e) => e.cueId))
    if ([...edit.cues].some((id) => !inStack.has(id))) return 'Its cue is no longer in this stack'
    const layers = new Set(entries.flatMap((e) => e.layers.map((l) => l.id)))
    const effects = new Set(entries.flatMap((e) => e.fx.map((fx) => fx.uuid)))
    for (const op of edit.ops) {
      if (op.op === 'layerSettings' && op.layerId != null && !isNewId(op.layerId) && !layers.has(op.layerId)) return 'Its layer has gone'
      if ((op.op === 'fxOff' || op.op === 'breakRun' || op.op === 'joinRun') && !isNewId(op.fxUuid) && !effects.has(op.fxUuid)) return 'Its effect has gone'
    }
    return null
  }

  /** What the Timeline draws; the same object, and the same entries, until something in it changes. */
  view(reads: TimelineReads = this.reads, ctx: PredictContext | null = this.ctx): TimelineView {
    const base = this.base(reads)
    let { timeline } = base
    const { rig, dark } = base
    const waiting = new Set<string>()
    const unsaved = new Set<string>()
    for (const edit of this.edits) {
      if (edit.savedAt != null && has(reads.timeline, edit.savedAt)) continue
      if (edit.savedAt == null) for (const cell of edit.cells) unsaved.add(cell)
      if (timeline == null || ctx == null) continue
      const prediction = this.predict(edit.ops, edit.ids, timeline, ctx)
      edit.prediction = prediction
      timeline = prediction.timeline
      for (const { cueId, columnId } of prediction.waiting) waiting.add(timelineCellKey(cueId, columnId))
      for (const column of rig?.columns ?? []) {
        const reach = [column.targetKey, ...column.heads.map((h) => h.key)]
        for (const [cueId, heads] of prediction.touched) {
          if (heads === 'all' || reach.some((key) => heads.has(key))) waiting.add(timelineCellKey(cueId, rigColumnId(column.id)))
        }
      }
    }
    this.edited = timeline
    const last = this.drawn
    const next: TimelineView = {
      timeline: timeline && sameEntries(last?.timeline, timeline),
      rig: rig && sameEntries(last?.rig, rig),
      dark,
      waiting: sameSet(last?.waiting, waiting),
      unsaved: sameSet(last?.unsaved, unsaved),
    }
    if (last != null && (Object.keys(next) as (keyof TimelineView)[]).every((key) => next[key] === last[key])) return last
    this.drawn = next
    return next
  }

  // ──────────────────────────────────────────────────────────────────────────────────────────────

  /** What an edit leaves of [timeline], worked out once however often it is asked. */
  private predict(ops: readonly TimelineEditOp[], ids: EditIds, timeline: StackTimeline, ctx: PredictContext): Prediction {
    return this.predictions(ids, [timeline, ctx, knownIds], () => predictEdit(timeline, this.withKnownIds(ops).value, ctx, ids))
  }

  private changed(): void {
    this.version++
    for (const fn of [...this.listeners]) fn()
  }

  /** The reads, with every answer each has not caught up with. */
  private base(reads: TimelineReads = this.reads): TimelineReads {
    const held = this.basis
    if (held != null && held.answers === this.answers && (['timeline', 'rig', 'dark'] as const).every((k) => held.reads[k] === reads[k])) return held.value
    let { timeline, rig, dark } = reads
    for (const answer of this.answers) {
      if (timeline != null && !has(timeline, answer.revision)) timeline = withEntries(timeline, answer.entries)
      if (rig != null && !has(rig, answer.revision)) rig = withEntries(rig, answer.rigEntries)
      if (dark != null && answer.moveInDark != null && !has(reads.dark, answer.revision)) dark = answer.moveInDark
    }
    const value = { timeline, rig, dark }
    this.basis = { reads, answers: this.answers, value }
    return value
  }

  private learnIds(edit: PendingEdit, entries: readonly TimelineEntry[]): void {
    const cue = new Map(entries.map((e) => [e.cueId, e]))
    for (const [id, { cueId, kind, sourceId, nth }] of edit.ids.layers) {
      const layer = cue.get(cueId)?.layers.filter((l) => l.reference !== true && l.source.kind === kind && l.source.id === sourceId)[nth]
      if (layer != null) madeRow(id, layer.id)
    }
    for (const [id, { cueId, columnId }] of edit.ids.effects) {
      const effect = cue.get(cueId)?.fx.find((fx) => fxColumnId(fx) === columnId)
      if (effect != null) madeRow(id, effect.uuid)
    }
  }
}

/** Whether a read holds every save up to [revision]; one with no count of its own is taken as it is. */
function has(read: { revision?: number } | undefined, revision: number): boolean {
  return read?.revision == null || read.revision >= revision
}

function withEntries<E extends { entryId: number }, R extends { entries: E[] }>(read: R, entries: readonly E[]): R {
  const byId = new Map(entries.map((e) => [e.entryId, e]))
  return { ...read, entries: read.entries.map((e) => byId.get(e.entryId) ?? e) }
}

/** [next], keeping each entry of [last] that says the same, and [last] itself where all of it does. */
function sameEntries<E extends { entryId: number }, R extends { stackId: number; entries: E[]; revision?: number }>(last: R | undefined, next: R): R {
  if (last == null || last === next || last.stackId !== next.stackId) return next
  const known = new Map(last.entries.map((e) => [e.entryId, e]))
  const entries = next.entries.map((e) => {
    const was = known.get(e.entryId)
    return was != null && was !== e && JSON.stringify(was) === JSON.stringify(e) ? was : e
  })
  const { entries: _was, revision: _then, ...lastRest } = last
  const { entries: _now, revision: _since, ...nextRest } = next
  const rest = nextRest as Record<string, unknown>
  const same = entries.length === last.entries.length && entries.every((e, i) => e === last.entries[i])
  return same && Object.entries(lastRest).every(([key, value]) => rest[key] === value) ? last : { ...next, entries }
}

function sameSet(last: ReadonlySet<string> | undefined, next: ReadonlySet<string>): ReadonlySet<string> {
  if (next.size === 0) return NOTHING
  return last?.size === next.size && [...next].every((v) => last.has(v)) ? last : next
}

/** Given by a save rather than by the edit: a row's place is its place in the list. */
const GIVEN: ReadonlySet<string> = new Set(['fxUuid', 'runUuid', 'uuid', 'rank', 'sortOrder'])

/**
 * [entries], each effect saying whether it is in one run with the cell above it: what a run key means,
 * where the key itself is the desk's to give.
 */
function withJoins(entries: readonly TimelineEntry[] | undefined): TimelineEntry[] | undefined {
  let above: readonly TimelineFx[] = []
  return entries?.map((entry) => {
    if (entry.kind !== 'CUE') return entry
    const run = (fx: TimelineFx) => {
      const columnId = fxColumnId(fx)
      return above.find((f) => fxColumnId(f) === columnId)?.runUuid
    }
    const fx = entry.fx.map((f) => ({ ...f, joined: f.runUuid != null && f.runUuid === run(f) }))
    above = entry.fx
    return { ...entry, fx }
  })
}

/** What [cues] hold in [entries], comparable between a prediction and a read. */
function contentOf(cues: ReadonlySet<number>, entries: readonly (TimelineEntry | TimelineRigEntry)[] | undefined): string {
  return JSON.stringify(
    (entries ?? []).filter((e) => e.cueId != null && cues.has(e.cueId)),
    (key, value: unknown) => {
      // An absent field and a null one say the same, and so do two orders of one object's fields.
      if (value == null || GIVEN.has(key) || (key === 'id' && typeof value === 'number')) return undefined
      if (typeof value !== 'object' || Array.isArray(value)) return value
      return Object.fromEntries(Object.entries(value).sort(([a], [b]) => (a < b ? -1 : 1)))
    },
  )
}

/** The records [op] turns on or off. */
function pressedBy(op: TimelineEditOp): TimelineSourceRef[] {
  switch (op.op) {
    case 'layerOn':
    case 'layerOff':
    case 'layerPress':
      return [op.source]
    case 'replace':
      return [op.from.source, op.to.source]
    default:
      return []
  }
}

/** What the layers of [cues] hold on one side of an edit and not the other, by [keysOf]; those of [only], or of any record. */
function layersMoved(
  cues: ReadonlySet<number>,
  before: StackTimeline | undefined,
  after: StackTimeline | undefined,
  keysOf: (cueId: number, layer: TimelineLayer) => string[],
  only?: readonly TimelineSourceRef[],
): string[] {
  if (before === after) return []
  const held = (timeline: StackTimeline | undefined) =>
    new Set(
      (timeline?.entries ?? []).flatMap(({ cueId, layers }) =>
        cueId == null || !cues.has(cueId)
          ? []
          : layers.filter((l) => only == null || only.some((source) => isLayerOf(l, source))).flatMap((l) => keysOf(cueId, l)),
      ),
    )
  const was = held(before)
  const now = held(after)
  return [...[...was].filter((key) => !now.has(key)), ...[...now].filter((key) => !was.has(key))]
}

const layerCells = (cueId: number, layer: TimelineLayer) => layerTargets(layer).map((target) => timelineCellKey(cueId, layerColumnId(layer, target)))

/** The cells [op] names to write, over the stack as drawn. */
function cellsOf(op: TimelineEditOp, timeline: StackTimeline | undefined, rig: TimelineRig | undefined): string[] {
  const entries = timeline?.entries ?? []
  const at = (cueId: number, columnId: string) => timelineCellKey(cueId, columnId)
  const record = (cueId: number, source: { kind: 'LOOK' | 'PALETTE'; id: number }, target: CueTarget | null) =>
    at(cueId, recordColumnId(source.kind === 'LOOK' ? 'look' : 'palette', source.id, source.kind === 'LOOK' ? null : target))
  const rigCell = (cueId: number, target: CueTarget) =>
    (rig?.columns ?? [])
      .filter((c) => c.targetType === target.type && c.targetKey === target.key)
      .map((c) => at(cueId, rigColumnId(c.id)))
      .concat(at(cueId, `target:${targetKeyOf(target)}`))
  const effect = (uuid: string | undefined) => entries.flatMap((e) => e.fx).find((fx) => fx.uuid === uuid)
  switch (op.op) {
    case 'layerOn':
    case 'layerOff':
      return [record(op.cueId, op.source, op.target ?? null)]
    case 'layerPress':
      return op.source.kind === 'LOOK' || !op.targets?.length ? [record(op.cueId, op.source, null)] : op.targets.map((t) => record(op.cueId, op.source, t))
    case 'layerSettings': {
      if (op.cell != null) return [record(op.cueId, op.cell.source, op.cell.target ?? null)]
      const layer = entries.find((e) => e.cueId === op.cueId)?.layers.find((l) => l.id === op.layerId)
      return layer == null ? [] : layerTargets(layer).map((target) => at(op.cueId, layerColumnId(layer, target)))
    }
    case 'replace':
      return op.cueIds.flatMap((cueId) => [op.from, op.to].map((ref) => record(cueId, ref.source, ref.target ?? null)))
    case 'fxOn': {
      const from = op.effect ?? effect(op.fromFxUuid)
      if (from == null) return []
      return [
        at(
          op.cueId,
          fxColumnId({
            fxType: from.fxType,
            attribute: from.attribute ?? null,
            targetType: op.target?.type ?? from.targetType,
            targetKey: op.target?.key ?? from.targetKey,
          }),
        ),
      ]
    }
    case 'fxOff':
    case 'breakRun':
    case 'joinRun': {
      const fx = effect(op.fxUuid)
      return fx == null ? [] : [at(op.cueId, fxColumnId(fx))]
    }
    case 'scenerySet':
    case 'sceneryClear':
      return [at(op.cueId, sceneryColumnId(op.elementUuid))]
    case 'stateCopy':
      return rigCell(op.to.cueId, op.to.target)
    case 'stateSet':
    case 'stateClear':
      return rigCell(op.cueId, op.target)
    case 'restore':
      return []
  }
}

/**
 * Whether [ops] made twice come to the same as made once: not a toggle, nor a copy from a cell of
 * [written], those the batch writes, which the second time copies what the first left there.
 */
function isRepeatable(
  ops: readonly TimelineEditOp[],
  written: ReadonlySet<string>,
  timeline: StackTimeline | undefined,
  ctx: PredictContext | null,
): boolean {
  const cues = (timeline?.entries ?? []).filter((e) => e.cueId != null)
  const layerWritten = (id: number) =>
    cues.some((e) => e.layers.some((l) => l.id === id && layerTargets(l).some((target) => written.has(timelineCellKey(e.cueId!, layerColumnId(l, target))))))
  const effectWritten = (uuid: string) => cues.some((e) => e.fx.some((fx) => fx.uuid === uuid && written.has(timelineCellKey(e.cueId!, fxColumnId(fx)))))
  // A state is worked out from all the target has, so any other kind of write to its cue may move it.
  const headsOf = (target: CueTarget) => (ctx == null ? null : new Coverage(ctx.rig).keysOf([target]).flatMap((key) => [key, ...(ctx.rig.cellsOf(key) ?? [])]))
  const stateWritten = (cueId: number, target: CueTarget) =>
    ops.some((op) => {
      if (!editedCues([op]).has(cueId)) return false
      const onto = op.op === 'stateCopy' ? op.to.target : op.op === 'stateSet' || op.op === 'stateClear' ? op.target : null
      const [from, to] = [headsOf(target), onto && headsOf(onto)]
      return from == null || to == null || from.some((head) => to.includes(head))
    })
  // What these leave in their cue is more than the cells they name.
  const whole = new Set(ops.flatMap((op) => (op.op === 'restore' ? [op.cueId] : op.op === 'stateCopy' ? [op.to.cueId] : [])))
  const cueOf = (uuid: string) => cues.find((e) => e.fx.some((fx) => fx.uuid === uuid))?.cueId
  return ops.every((op) => {
    switch (op.op) {
      case 'layerPress':
        return false
      case 'layerOn':
      case 'layerSettings':
        return op.settingsFrom == null || !layerWritten(op.settingsFrom)
      case 'fxOn': {
        if (op.fromFxUuid == null) return true
        const cueId = cueOf(op.fromFxUuid)
        return !effectWritten(op.fromFxUuid) && (cueId == null || !whole.has(cueId))
      }
      case 'scenerySet':
        return op.from == null || (!written.has(timelineCellKey(op.from.cueId, sceneryColumnId(op.from.elementUuid))) && !whole.has(op.from.cueId))
      case 'stateCopy':
        return !stateWritten(op.from.cueId, op.from.target)
      default:
        return true
    }
  })
}

const ledgers = new Map<string, TimelineLedger>()

/** This window's ledger for a stack: it outlives the view, so leaving it mid-save loses nothing. */
export function timelineLedger(projectId: number, stackId: number): TimelineLedger {
  const key = `${projectId}:${stackId}`
  let ledger = ledgers.get(key)
  if (ledger == null) {
    ledger = new TimelineLedger()
    ledgers.set(key, ledger)
  }
  return ledger
}

/** For tests, which share the window's ledgers. */
export function resetTimelineLedgers(): void {
  ledgers.clear()
  made.clear()
  knownIds++
}
