import type { CueTarget, TransitionKind } from '@/api/cuesApi'
import type { CueTransition, TransitionChange, TransitionRow, TransitionSource, TransitionTimes } from '@/api/transitionApi'
import { shortSceneryWords } from '@/lib/scenery'
import type { SceneryState } from '@/api/sceneryApi'
import type { StageElementDto } from '@/api/stageElementApi'
import { familyLabel } from '@/lib/moveInDark'
import type { MoveInDarkFamily } from '@/api/moveInDarkApi'
import { KIND_COLOUR, KIND_LABEL, SCENERY_COLOUR } from './transition'

/** One lane as the tab lists it: a kind's, a group's or a fixture's, or a move that keeps a clock of its own. */
export interface LaneRow {
  id: string
  label: string
  /** What it goes between, or why nothing does. */
  sub: string
  depth: 0 | 1 | 2 | 3
  /** The first head's, where they start one after another. */
  times: TransitionTimes
  /** Each head's place among those that start one after another. */
  steps?: readonly number[]
  /** Set by a lane of exactly this, so its bar is solid. */
  own: boolean
  /** Null for scenery and Move in dark, whose times no lane sets. */
  kind: TransitionKind | null
  target: CueTarget | null
  colour: string
  changes: readonly TransitionChange[]
}

const moved = (change: TransitionChange): string => {
  if (change.how === 'IN_PLACE') return `${change.to?.text ?? change.name} · set in the dark`
  const from = change.from?.text ?? '—'
  const to = change.to?.text ?? '—'
  return from === to ? `${change.name} moves` : `${from} → ${to}`
}

/** Every change of [changes] in full, for a hover. */
export const changesInFull = (changes: readonly TransitionChange[]): string => changes.map((c) => `${c.name}: ${moved(c)}`).join('\n')

function subOf(row: TransitionRow): string {
  const [first, ...more] = row.changes ?? []
  if (row.missing) return 'Not in this rig'
  if (first == null) return 'Nothing changes'
  const partly = row.heads != null && row.of != null && row.heads < row.of ? ` · ${row.heads} of ${row.of}` : ''
  return `${moved(first)}${more.length > 0 ? ` +${more.length}` : ''}${partly}`
}

/** What [from] going to [to] does to a piece, leaving out what stays as it was. */
function sceneryMove(element: StageElementDto | undefined, from: SceneryState, to: SceneryState): string {
  const keys = (['open', 'trimM', 'visible'] as const).filter((key) => from[key] !== to[key])
  const words = (state: SceneryState) => shortSceneryWords(element, Object.fromEntries(keys.map((key) => [key, state[key]])))
  return `${words(from)} → ${words(to)}`
}

const cueClock = (startMs: number, timeMs: number): TransitionTimes => ({ startMs, timeMs, curve: 'SINE_IN_OUT', settingsAt: 'HALF', perHeadMs: 0, order: 'NORMAL', colourPath: 'STRAIGHT' })

/** Whether a lane sets any of a kind's [times]; an FX lane's are stored but not played, so they are the cue's. */
const isSetHere = (times: TransitionTimes): boolean => [times.startFrom, times.timeFrom, times.curveFrom, times.settingsFrom, times.perHeadFrom, times.orderFrom, times.pathFrom].some((source) => source != null)

/** The lanes [read] draws, top to bottom: what the two cues change, and any kind with a lane of its own. */
export function laneRowsOf(read: CueTransition, elements: ReadonlyMap<string, StageElementDto>): LaneRow[] {
  const rows: LaneRow[] = []
  for (const { kind, own: stored, times, steps, rows: targets = [], fx = [] } of read.kinds) {
    if (!stored && targets.length === 0 && fx.length === 0) continue
    const own = stored && isSetHere(times)
    const base = { kind, colour: KIND_COLOUR[kind] }
    rows.push({ ...base, id: kind, label: KIND_LABEL[kind], sub: targets.length + fx.length === 0 ? 'Nothing changes' : '', depth: 0, times, steps, own, target: null, changes: [] })
    const add = (row: TransitionRow, depth: 1 | 2 | 3) => {
      const id = `${kind}|${row.target.type}|${row.target.key}`
      rows.push({ ...base, id, label: row.name, sub: subOf(row), depth, times: row.times, steps: row.steps, own: row.own === true, target: row.target, changes: row.changes ?? [] })
      for (const head of row.rows ?? []) add(head, depth === 1 ? 2 : 3)
    }
    for (const row of targets) add(row, 1)
    fx.forEach(({ name, on }, i) => rows.push({ ...base, id: `${kind}|${i}`, label: name, sub: on, depth: 1, times, own: false, target: null, changes: [] }))
  }
  const apart = { kind: null, own: true, target: null, changes: [], colour: SCENERY_COLOUR }
  for (const { elementUuid, name, from, to, timeMs } of read.scenery) {
    const element = elements.get(elementUuid)
    rows.push({ ...apart, id: `scenery|${elementUuid}`, label: name, sub: sceneryMove(element, from, to), depth: 0, times: cueClock(0, timeMs) })
  }
  read.dark.forEach(({ heads, families, startMs, timeMs, forLabel }, i) =>
    rows.push({
      ...apart,
      id: `dark|${i}`,
      label: heads.length === 1 ? heads[0] : `${heads.length} heads`,
      sub: `${families.map((f) => familyLabel(f as MoveInDarkFamily)).join(', ')} in the dark for ${forLabel}`,
      depth: 0,
      times: { ...cueClock(startMs, timeMs), curve: 'LINEAR' },
    }),
  )
  return rows
}

/** Where a field of [row] comes from, in words. */
export function sourceWords(source: TransitionSource | null | undefined, row: Pick<LaneRow, 'target' | 'kind'>): string {
  if (source == null) return 'the cue'
  const target = source.target ?? null
  if (target?.type === row.target?.type && target?.key === row.target?.key) return 'set here'
  return target == null ? KIND_LABEL[row.kind!] : target.key
}
