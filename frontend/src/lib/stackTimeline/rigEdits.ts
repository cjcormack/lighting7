import type { CueTarget } from '@/api/cuesApi'
import type { TimelineEditOp, TimelineEditResponse } from '@/api/stackTimelineApi'
import type { TimelineCellAddress, TimelineCueRef } from './edits'
import type { TimelineColumn } from './model'
import type { TimelineRigCells } from './rig'

/**
 * A rig cell's state dragged and filled (lighting7 timeline-rig plan §3.3, D11–D16) as op lists: pure,
 * one list per gesture, every op a `stateCopy` the desk resolves when it lands (P3, P4); copy and paste
 * are every cell's (`paste.ts`). The family segment is the mask a copy carries (D10).
 */

/** A stateCopy's `families`: the one family the segment picks, or every family. */
function familiesOf(family: string | null): string[] | undefined {
  return family == null ? undefined : [family]
}

function stateCopy(fromCue: number, from: CueTarget, toCue: number, to: CueTarget, family: string | null): TimelineEditOp {
  const families = familiesOf(family)
  return { op: 'stateCopy', from: { cueId: fromCue, target: from }, to: { cueId: toCue, target: to }, ...(families ? { families } : {}) }
}

function targetOf(column: TimelineColumn | undefined): CueTarget | null {
  return column?.kind === 'rig' ? (column.rig?.target ?? null) : null
}

/** [selected]'s rig cells, in the stack's row order and then the columns' order in [shown]. */
export function rigAddresses(
  order: readonly TimelineCueRef[],
  shown: readonly TimelineColumn[],
  selected: readonly TimelineCellAddress[],
): TimelineCellAddress[] {
  const row = new Map(order.map((c, i) => [c.entryId, i]))
  const col = new Map(shown.map((c, i) => [c.id, i]))
  return selected
    .filter((a) => row.has(a.entryId) && shown[col.get(a.columnId) ?? -1]?.kind === 'rig')
    .sort((a, b) => row.get(a.entryId)! - row.get(b.entryId)! || col.get(a.columnId)! - col.get(b.columnId)!)
}

/**
 * A rig cell's edge dragged from [fromEntryId] to [toEntryId] (D14): down, its state pasted into each
 * cue crossed; up, into each earlier cue up to the pointer's. The cue entries in the order they are
 * crossed.
 */
export function rigDragCrossed(order: readonly TimelineCueRef[], fromEntryId: number, toEntryId: number): TimelineCueRef[] {
  const from = order.findIndex((c) => c.entryId === fromEntryId)
  const to = order.findIndex((c) => c.entryId === toEntryId)
  if (from < 0 || to < 0 || from === to) return []
  return to > from ? order.slice(from + 1, to + 1) : order.slice(to, from).reverse()
}

export function rigDragOps(
  order: readonly TimelineCueRef[],
  column: TimelineColumn,
  fromEntryId: number,
  toEntryId: number,
  family: string | null,
): TimelineEditOp[] {
  const target = targetOf(column)
  const from = order.find((c) => c.entryId === fromEntryId)
  if (target == null || from == null) return []
  const seen = new Set<number>([from.cueId])
  const ops: TimelineEditOp[] = []
  for (const cue of rigDragCrossed(order, fromEntryId, toEntryId)) {
    if (seen.has(cue.cueId)) continue
    seen.add(cue.cueId)
    ops.push(stateCopy(from.cueId, target, cue.cueId, target, family))
  }
  return ops
}

/** *Fill ↓* (⌘D) over rig cells: each rig column's top selected cell's state pasted into the rest of its selection. */
export function rigFillDownOps(
  order: readonly TimelineCueRef[],
  shown: readonly TimelineColumn[],
  selected: readonly TimelineCellAddress[],
  family: string | null,
): TimelineEditOp[] {
  const byColumn = new Map<string, TimelineCellAddress[]>()
  for (const address of rigAddresses(order, shown, selected)) {
    byColumn.set(address.columnId, [...(byColumn.get(address.columnId) ?? []), address])
  }
  const ops: TimelineEditOp[] = []
  for (const [columnId, group] of byColumn) {
    const target = targetOf(shown.find((c) => c.id === columnId))
    const top = order.find((c) => c.entryId === group[0].entryId)
    if (target == null || top == null || group.length < 2) continue
    const seen = new Set<number>([top.cueId])
    for (const { entryId } of group.slice(1)) {
      const cue = order.find((c) => c.entryId === entryId)
      if (cue == null || seen.has(cue.cueId)) continue
      seen.add(cue.cueId)
      ops.push(stateCopy(top.cueId, target, cue.cueId, target, family))
    }
  }
  return ops
}

/**
 * *Clear own rows* over rig cells (D15): each selected cell whose cue holds rows of its target's own
 * handed back to its group and the cue's Looks, for the family segment's family or every one. A cue
 * placed twice is cleared once.
 */
export function rigClearOps(
  order: readonly TimelineCueRef[],
  shown: readonly TimelineColumn[],
  cells: TimelineRigCells,
  selected: readonly TimelineCellAddress[],
  family: string | null,
): TimelineEditOp[] {
  const seen = new Set<string>()
  const ops: TimelineEditOp[] = []
  for (const address of rigAddresses(order, shown, selected)) {
    const column = shown.find((c) => c.id === address.columnId)
    const target = targetOf(column)
    const cue = order.find((c) => c.entryId === address.entryId)
    const cell = cells.get(address.entryId)?.get(address.columnId)
    if (target == null || cue == null || cell == null) continue
    const own = family == null ? cell.own : cell.families.some((f) => f.family === family && f.own)
    const key = `${cue.cueId}|${target.type}:${target.key}`
    if (!own || seen.has(key)) continue
    seen.add(key)
    const families = familiesOf(family)
    ops.push({ op: 'stateClear', cueId: cue.cueId, target, ...(families ? { families } : {}) })
  }
  return ops
}

/**
 * Which crossed cues a drag's dry run says would change (D14's ghosts): a cue whose copy writes or
 * removes anything. A cue placed twice is changed at each of its places.
 */
export function rigGhosts(ops: readonly TimelineEditOp[], answer: TimelineEditResponse | null): Set<number> {
  const changed = new Set<number>()
  for (const state of answer?.states ?? []) {
    const op = ops[state.op]
    if (op?.op === 'stateCopy' && state.written + state.removed > 0) changed.add(op.to.cueId)
  }
  return changed
}

/**
 * What a gesture of state copies did, as its toast says it (§4): *Spot 2 in Q5: 3 rows written. Not
 * copied: Wave over Spots.* A copy that changed nothing says so.
 */
export function describeStateCopies(
  ops: readonly TimelineEditOp[],
  answer: TimelineEditResponse,
  targetName: (target: CueTarget) => string,
  cues: (cueIds: readonly number[]) => string,
): string | null {
  const copies = ops.flatMap((op, index) => (op.op === 'stateCopy' ? [{ op, index }] : []))
  if (copies.length === 0) return null
  const outcomes = answer.states
  const states = new Map((outcomes ?? []).map((s) => [s.op, s]))
  const byTarget = new Map<string, { name: string; cueIds: number[]; written: number; removed: number }>()
  const kept = new Set<string>()
  const notCopied = new Set<string>()
  for (const { op, index } of copies) {
    const state = states.get(index)
    const key = `${op.to.target.type}:${op.to.target.key}`
    const group = byTarget.get(key) ?? { name: targetName(op.to.target), cueIds: [], written: 0, removed: 0 }
    if (outcomes == null || (state != null && state.written + state.removed > 0)) group.cueIds.push(op.to.cueId)
    group.written += state?.written ?? 0
    group.removed += state?.removed ?? 0
    byTarget.set(key, group)
    for (const k of state?.kept ?? []) kept.add(`${FAMILY_WORD[k.family] ?? k.family} from ${k.source.name ?? k.source.kind.toLowerCase()}`)
    for (const fx of state?.notCopied ?? []) notCopied.add(`${fx.fxType} ${fx.via ? `from ${fx.via}` : `over ${fx.over}`}`)
  }
  const sentences = [...byTarget.values()]
    .filter((g) => g.cueIds.length > 0)
    .map((g) => `${g.name} in ${cues(g.cueIds)}${outcomes == null ? '' : `: ${countWords(g.written, g.removed)}`}.`)
  if (sentences.length === 0) sentences.push('Nothing changed.')
  if (kept.size > 0) sentences.push(`Still arriving: ${[...kept].join(', ')}.`)
  if (notCopied.size > 0) sentences.push(`Not copied: ${[...notCopied].join(', ')}.`)
  return sentences.join(' ')
}

const FAMILY_WORD: Record<string, string> = { INTENSITY: 'Intensity', COLOUR: 'Colour', POSITION: 'Position', BEAM: 'Beam' }

function countWords(written: number, removed: number): string {
  const parts: string[] = []
  if (written > 0) parts.push(`${written} ${written === 1 ? 'row' : 'rows'} written`)
  if (removed > 0) parts.push(`${removed} removed`)
  return parts.join(', ')
}
