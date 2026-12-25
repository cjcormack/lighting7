import { placeInList } from './placeInList'
import type { CueTarget } from '@/api/cuesApi'
import type {
  TimelineRig,
  TimelineRigCell,
  TimelineRigColumnRef,
  TimelineRigColumnWrite,
  TimelineRigFamily,
  TimelineRigFamilyName,
} from '@/api/stackTimelineApi'
import type { TimelineColumn } from './model'

/**
 * The Timeline's **rig columns** (lighting7 timeline-rig plan D4–D10): a fixture or group each,
 * stored on the stack in the operator's order, one cell per cue showing the state that cue lands the
 * target in. The desk cooks every cell and says which equal their neighbours (P3); this only turns its
 * answer into columns, faces and joins, and a column change into the whole list a write sends.
 */

export const RIG_FAMILIES: readonly TimelineRigFamilyName[] = ['INTENSITY', 'COLOUR', 'POSITION', 'BEAM']

export function rigColumnId(id: string): string {
  return `rig:${id}`
}

interface RigColumnSource extends TimelineRigColumnRef {
  typeName?: string | null
  heads?: { key: string; name: string }[]
}

/**
 * The rig columns, in the stack's stored order: the read's, which carry each target's heads, else the
 * stored list's while the read is on its way. A column reaches its target, and each of its heads, for
 * *Selection only*; it carries every family, since the family segment narrows its cells, not it. Its
 * second line says why it draws nothing: a record the show hides, or a project that is not running.
 */
export function rigColumns(rig: TimelineRig | undefined, stored: readonly TimelineRigColumnRef[] | undefined): TimelineColumn[] {
  const source: readonly RigColumnSource[] = rig?.columns ?? stored ?? []
  return source.map((c) => {
    const heads = c.heads ?? []
    const target: CueTarget = { type: c.targetType, key: c.targetKey }
    return {
      id: rigColumnId(c.id),
      kind: 'rig',
      name: c.name,
      sub: c.hidden
        ? 'hidden in this show'
        : rig?.rigLoaded === false
          ? 'not the running show'
          : (c.typeName ?? (c.targetType === 'group' ? `group · ${heads.length}` : 'fixture')),
      families: [...RIG_FAMILIES],
      heads: [...new Set([c.targetKey, ...heads.map((h) => h.key)])],
      sourceId: null,
      target,
      rig: {
        columnId: c.id,
        target,
        showHeads: c.showHeads,
        hidden: c.hidden,
        typeName: c.typeName ?? null,
        heads: heads.map((h) => ({ key: h.key, name: h.name })),
      },
    }
  })
}

/** Each cue entry's rig cells, by entry id then column id (`rig:<uuid>`). A column a cue lands nothing on is absent. */
export type TimelineRigCells = Map<number, Map<string, TimelineRigCell>>

export function rigCells(rig: TimelineRig | undefined): TimelineRigCells {
  const out: TimelineRigCells = new Map()
  for (const entry of rig?.entries ?? []) {
    out.set(entry.entryId, new Map(entry.cells.map((cell) => [rigColumnId(cell.columnId), cell])))
  }
  return out
}

/** What one rig cell draws under the family segment (D10): every family, or the one picked. */
export interface RigFace {
  families: TimelineRigFamily[]
  /** The FX marks, drawn under *All* only: an FX's family is the desk's to say, not the cell's. */
  fx: TimelineRigCell['fx']
  /** Equal between two cells exactly when they draw the same: the desk's signature, narrowed. */
  signature: string
}

/** [cell] as drawn under [family], or null where it shows nothing of it. */
export function rigFace(cell: TimelineRigCell | undefined, family: string | null): RigFace | null {
  if (cell == null) return null
  if (family == null) return { families: cell.families, fx: cell.fx, signature: cell.signature }
  const one = cell.families.find((f) => f.family === family)
  return one == null ? null : { families: [one], fx: [], signature: one.signature }
}

/** How one rig cell draws against the cue above and below (D8). */
export interface RigRunMark {
  /** Not joined to the cell above: the bar's top. */
  start: boolean
  /** Not joined to the cell below: the bar's foot. */
  end: boolean
  /** The cell above shows something else: ◆. */
  changed: boolean
}

const NO_MARK: RigRunMark = { start: true, end: true, changed: false }

/**
 * Each cue entry's mark in rig column [columnId] under [family] (D8): cells equal to the cue above
 * join into one bar, and a cell that differs from a filled one above is a change. Markers are passed
 * over, as a GO passes them; [order] is the cue entries in list order.
 */
export function rigRuns(order: readonly number[], cells: TimelineRigCells, columnId: string, family: string | null): Map<number, RigRunMark> {
  const signatures = order.map((entryId) => rigFace(cells.get(entryId)?.get(columnId), family)?.signature ?? null)
  const out = new Map<number, RigRunMark>()
  order.forEach((entryId, i) => {
    const here = signatures[i]
    if (here == null) return
    const above = i > 0 ? signatures[i - 1] : null
    const below = i < order.length - 1 ? signatures[i + 1] : null
    out.set(entryId, { start: above !== here, end: below !== here, changed: above != null && above !== here })
  })
  return out
}

export function rigRunMarkAt(marks: ReadonlyMap<number, RigRunMark> | undefined, entryId: number): RigRunMark {
  return marks?.get(entryId) ?? NO_MARK
}

/** The level `0..255` as the cell writes it, a range where the heads differ. */
export function rigLevelWords(family: TimelineRigFamily | undefined): string | null {
  if (family?.level == null) return null
  const pct = (level: number) => Math.round((level / 255) * 100)
  return family.levelMax == null ? `${pct(family.level)}%` : `${pct(family.level)}–${pct(family.levelMax)}%`
}

/** What a family lands, in a word: a level, a slot's name or the colours, a position's palette or *set*. */
export function rigValueWords(family: TimelineRigFamily): string {
  if (family.family === 'INTENSITY') return rigLevelWords(family) ?? 'set'
  if (family.family === 'COLOUR') return family.label ?? (family.colours.join(' ') || 'set')
  return family.label ?? 'set'
}

/** The controls a face sets, by name and value, in the desk's order: a fog machine's output first. */
export function rigControls(face: RigFace): NonNullable<TimelineRigFamily['controls']> {
  return face.families.flatMap((f) => f.controls ?? [])
}

/** Whether a face sets a beam attribute that is no control, which [rigControls] leaves unnamed. */
export function rigSetsBeam(face: RigFace): boolean {
  return face.families.some((f) => f.family === 'BEAM' && f.attributes.some((a) => !f.controls?.some((c) => c.attribute === a)))
}

/** Where a family's value comes from, as a cell's title says it. */
export function rigSourceWords(family: TimelineRigFamily): string {
  const name = family.source.name ?? ''
  const from = (() => {
    switch (family.source.kind) {
      case 'OWN':
        return 'own'
      case 'GROUP':
        return `from group ${name}`
      case 'MEMBER':
        return `from ${name}'s own row`
      case 'LOOK':
        return `from Look ${name}`
      case 'PALETTE':
        return `from palette ${name}`
    }
  })()
  return family.reference ? `${from} · pal: ${family.reference}` : from
}

/** The id a new column holds in the cache until its write answers with the desk's. */
export const PENDING_RIG_COLUMN = 'pending:'

/** The stored list as a write sends it: every column, in order, ids kept, a pending column's left off. */
export function rigWrite(columns: readonly TimelineRigColumnRef[]): TimelineRigColumnWrite[] {
  return columns.map((c) => {
    const column = { targetType: c.targetType, targetKey: c.targetKey, showHeads: c.showHeads }
    return c.id.startsWith(PENDING_RIG_COLUMN) ? column : { id: c.id, ...column }
  })
}

/** [columns] with [targets] added at the end, those already a column left out. */
export function addRigColumns(columns: readonly TimelineRigColumnRef[], targets: readonly CueTarget[]): TimelineRigColumnWrite[] {
  const has = new Set(columns.map((c) => `${c.targetType}:${c.targetKey}`))
  const added: TimelineRigColumnWrite[] = []
  for (const t of targets) {
    if (t.type !== 'fixture' && t.type !== 'group') continue
    const key = `${t.type}:${t.key}`
    if (has.has(key)) continue
    has.add(key)
    added.push({ targetType: t.type, targetKey: t.key, showHeads: false })
  }
  return [...rigWrite(columns), ...added]
}

/** [columns] less the one with [id]. */
export function removeRigColumn(columns: readonly TimelineRigColumnRef[], id: string): TimelineRigColumnWrite[] {
  return rigWrite(columns.filter((c) => c.id !== id))
}

/**
 * [columns] with [id] moved one place left (-1) or right (+1) past its neighbour in [visible] — the
 * ids of the rig columns the filters leave, every column by default — the two trading places, so a
 * hidden column stays where it was. Unchanged at an end.
 */
export function moveRigColumn(
  columns: readonly TimelineRigColumnRef[],
  id: string,
  direction: -1 | 1,
  visible: readonly string[] = columns.map((c) => c.id),
): TimelineRigColumnWrite[] {
  const list = [...columns]
  const neighbour = visible[visible.indexOf(id) + direction]
  const at = list.findIndex((c) => c.id === id)
  const to = list.findIndex((c) => c.id === neighbour)
  if (!visible.includes(id) || at < 0 || to < 0) return rigWrite(list)
  ;[list[at], list[to]] = [list[to], list[at]]
  return rigWrite(list)
}

/** [columns] with [id] dropped onto [overId]'s place (D20): after it when it was to its left, else before it. */
export function placeRigColumn(columns: readonly TimelineRigColumnRef[], id: string, overId: string): TimelineRigColumnWrite[] {
  return rigWrite(placeInList(columns, (c) => c.id, id, overId))
}

/** [columns] with [id]'s heads opened or closed. */
export function setRigShowHeads(columns: readonly TimelineRigColumnRef[], id: string, showHeads: boolean): TimelineRigColumnWrite[] {
  return rigWrite(columns.map((c) => (c.id === id ? { ...c, showHeads } : c)))
}

/**
 * The desk selection's targets a rig column can be (D5 *+ Selection*): fixtures and groups as they
 * are, a cell as its fixture, each once.
 */
export function rigTargetsOf(selection: readonly CueTarget[], parentOf: (key: string) => string | undefined): CueTarget[] {
  const out: CueTarget[] = []
  const seen = new Set<string>()
  for (const t of selection) {
    const target: CueTarget = t.type === 'fixture' ? { type: 'fixture', key: parentOf(t.key) ?? t.key } : t
    if (target.type !== 'fixture' && target.type !== 'group') continue
    const key = `${target.type}:${target.key}`
    if (seen.has(key)) continue
    seen.add(key)
    out.push(target)
  }
  return out
}
