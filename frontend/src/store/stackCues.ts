import type { Cue, CueCookedResponse } from '../api/cuesApi'
import type { StackCues } from '../api/stackTimelineApi'
import { timelineLedger } from '../lib/stackTimeline/pendingEdits'
import { store } from './index'
import { cuesApi } from './cues'
import { cueStacksApi, landOnStackList } from './cueStacks'
import { restApi, withRevision, withWritesHeld } from './restApi'

/**
 * Some of a stack's cues, in place of every read a window draws the stack from. `GET …/timeline/cues`
 * answers them for a change made elsewhere, and a Timeline edit's own answer holds the same body; either
 * way [landStackCues] puts them into the reads this window has.
 */
type StackCuesAnswer = StackCues & { revision?: number; writesHeld?: number }

interface StackCuesAsk {
  projectId: number
  stackId: number
  ids: number[]
  open: number[]
  scenery: boolean
}

const stackCuesApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    stackCues: build.query<StackCuesAnswer, StackCuesAsk>({
      query: ({ projectId, stackId, ids, open, scenery }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/timeline/cues`,
        params: { ids: ids.join(','), ...(open.length > 0 ? { open: open.join(',') } : {}), ...(scenery ? { scenery } : {}) },
      }),
      transformResponse: (answer: StackCues, meta) => withWritesHeld(withRevision(answer, meta), meta),
      keepUnusedDataFor: 0,
    }),
  }),
  overrideExisting: false,
})

// ─── The reads this window has ───────────────────────────────────────────────

type Tag = Parameters<typeof restApi.util.invalidateTags>[0][number]

interface CachedRead {
  endpointName?: string
  status: string
  originalArgs?: unknown
  data?: unknown
}

export function cachedReads(): CachedRead[] {
  return Object.values(store.getState().api.queries).flatMap((read) => (read == null ? [] : [read as CachedRead]))
}

const CUE_DETAILS = new Set(['projectCue', 'projectCueCooked'])
const STACK_READS = new Set(['cueStackTimeline', 'cueStackTimelineRig', 'cueStackMoveInDark'])

/** Those of [cueIds] this window has read whole: open in an editor, or just closed. [pending], those with a read on its way. */
export function openCuesOf(cueIds: Iterable<number>, pending = false): number[] {
  const read = new Set(
    cachedReads().flatMap((r) => (CUE_DETAILS.has(r.endpointName ?? '') && (!pending || r.status === 'pending') ? [(r.originalArgs as { cueId: number }).cueId] : [])),
  )
  return [...cueIds].filter((id) => read.has(id))
}

/** The stacks this window has read that hold each cue: by their timeline, rig or dark plan, and by the stack list where [listed]. */
function stacksOf(cueIds: ReadonlySet<number>, listed: boolean): Map<number, { projectId: number; cues: Set<number> }> {
  const found = new Map<number, { projectId: number; cues: Set<number> }>()
  const note = (projectId: number, stackId: number, cueId: number | null | undefined) => {
    if (cueId == null || !cueIds.has(cueId)) return
    const stack = found.get(stackId) ?? { projectId, cues: new Set() }
    stack.cues.add(cueId)
    found.set(stackId, stack)
  }
  for (const { endpointName, originalArgs, data } of cachedReads()) {
    if (data == null) continue
    if (STACK_READS.has(endpointName ?? '')) {
      const { projectId, stackId } = originalArgs as { projectId: number; stackId: number }
      for (const entry of (data as { entries: { cueId?: number | null }[] }).entries) note(projectId, stackId, entry.cueId)
    } else if (listed && endpointName === 'projectCueStackList') {
      for (const stack of data as { id: number; cues: { id: number | null }[] }[]) {
        for (const row of stack.cues) note(originalArgs as number, stack.id, row.id)
      }
    }
  }
  return found
}

/** Those of a stack's reads on their first way here: whether a change is in one, or which cues it has, nothing can say yet. */
function firstReads(listed: boolean): Tag[] {
  return cachedReads().flatMap(({ endpointName, status, originalArgs, data }): Tag[] => {
    if (status !== 'pending' || data != null) return []
    if (endpointName === 'projectCueStackList') return listed ? ['CueStackRows'] : []
    if (!STACK_READS.has(endpointName ?? '')) return []
    return [{ type: endpointName === 'cueStackMoveInDark' ? 'MoveInDark' : 'CueStackTimeline', id: (originalArgs as { stackId: number }).stackId }]
  })
}

// ─── Landing an answer ───────────────────────────────────────────────────────

/** What a cue's read says of its place, which an answer about the cue by no entry cannot. */
const PLACE = ['cueStackId', 'cueStackName', 'entryId', 'sortOrder', 'autoAdvance', 'autoAdvanceDelayMs', 'cueNumber', 'cueNumberAuto', 'trackedScenery'] as const

/** The newest save each cue, each row of the list, and each stack's dark plan, has landed from: an answer read before it is older. */
const landed = new Map<string, number>()

/** The newest save each stack's whole list has landed from (`store/showEdits.ts`). */
const stacksLanded = new Map<number, number>()

export function noteStackLanded(stackId: number, revision: number | undefined): void {
  if (revision != null) stacksLanded.set(stackId, revision)
}

/** Whether a cue of [cueIds] has landed in [stackId]'s rows from a save after [revision]. */
export const cuesLandedPast = (stackId: number, cueIds: Iterable<number>, revision: number | undefined): boolean =>
  revision != null && [...cueIds].some((id) => (landed.get(`${stackId}|${id}`) ?? -1) > revision)

function newest(key: string, revision: number | undefined): boolean {
  if (revision == null) return true
  if ((landed.get(key) ?? -1) > revision) return false
  landed.set(key, revision)
  return true
}

/** Whether [read] was made after every save an answer of [revision] holds, so has more in it. */
export function isPast(read: { revision?: number } | undefined, revision: number | undefined): boolean {
  return revision != null && (read?.revision ?? 0) > revision
}

interface LandOptions {
  /** Scenery may have moved, so [StackCuesAnswer.entries] is every entry it tracks down to. */
  scenery?: boolean
  /** The cues an edit made here changed: its ledger has the answer, and the desk's message of it is dropped. */
  changed?: readonly number[]
}

/** Puts [answer] into every read this window has of the stack that is no newer. */
export function landStackCues(projectId: number, stackId: number, answer: StackCuesAnswer, { scenery = false, changed }: LandOptions = {}): void {
  const { revision } = answer
  const cueIds = new Set([...answer.rows.map((r) => r.id), ...answer.entries.map((e) => e.cueId), ...answer.rigEntries.map((e) => e.cueId)])
  const stale = new Set([...cueIds].filter((id) => id != null && !newest(`${stackId}|${id}`, revision)))
  const fresh = <E>(entries: readonly E[], cueOf: (entry: E) => number | null | undefined) => entries.filter((e) => !stale.has(cueOf(e) ?? null))
  // By row as well: a row below lands without its cue's other reads, so says nothing of how new those are.
  const rows = [...fresh(answer.rows, (r) => r.id), ...(answer.rowsBelow ?? [])].filter((r) => newest(`${stackId}|row|${r.entryId}`, revision))
  const entries = fresh(answer.entries, (e) => e.cueId)
  const rigEntries = fresh(answer.rigEntries, (e) => e.cueId)
  const dark = newest(`${stackId}|dark`, revision) ? answer.moveInDark : null

  // A read on its way was asked for before this answer's save, so it is asked again rather than patched.
  const again: Tag[] = []
  const asking = (name: string, matches: (args: { stackId: number; cueId: number }) => boolean) =>
    cachedReads().some((r) => r.endpointName === name && r.status === 'pending' && matches(r.originalArgs as { stackId: number; cueId: number }))
  const ofStack = (args: { stackId: number }) => args.stackId === stackId
  if (asking('projectCueStackList', () => true)) again.push('CueStackRows')
  if (asking('cueStackTimeline', ofStack) || asking('cueStackTimelineRig', ofStack)) again.push({ type: 'CueStackTimeline', id: stackId })
  if (asking('cueStackMoveInDark', ofStack)) again.push({ type: 'MoveInDark', id: stackId })

  if (!isPast({ revision: stacksLanded.get(stackId) }, revision)) {
    const byEntry = new Map(rows.map((row) => [row.entryId, row]))
    landOnStackList(projectId, revision, (stacks) =>
      rows.length === 0 ? stacks : stacks.map((s) => (s.id === stackId ? { ...s, cues: s.cues.map((row) => byEntry.get(row.entryId) ?? row) } : s)),
    )
  }
  const patches = [
    cueStacksApi.util.updateQueryData('cueStackTimeline', { projectId, stackId }, (read) => {
      if (!isPast(read, revision)) replaceIn(read.entries, entries)
    }),
    cueStacksApi.util.updateQueryData('cueStackTimelineRig', { projectId, stackId }, (read) => {
      if (!isPast(read, revision)) replaceIn(read.entries, rigEntries)
    }),
    ...(dark == null ? [] : [cueStacksApi.util.updateQueryData('cueStackMoveInDark', { projectId, stackId }, (read) => (isPast(read, revision) ? read : { ...dark, revision: read.revision }))]),
  ]
  for (const patch of patches) store.dispatch(patch)
  if (changed == null && revision != null) timelineLedger(projectId, stackId).landed({ entries, rigEntries, moveInDark: dark }, revision)

  for (const { cue, cooked } of answer.cues ?? []) {
    if (stale.has(cue.id)) continue
    if (['projectCue', 'projectCueCooked'].some((name) => asking(name, (args) => args.cueId === cue.id))) again.push({ type: 'CueDetail', id: cue.id })
    landCue(cue, cooked ?? null, answer)
  }
  const detail = (cueIds: Iterable<number>) => again.push(...openCuesOf(cueIds).map((id) => ({ type: 'CueDetail' as const, id })))
  // What tracks into a cue comes of its place, which its own scenery and any above it move.
  if (scenery) detail(new Set(answer.entries.flatMap((e) => (e.cueId == null ? [] : [e.cueId]))))
  if (changed != null) {
    if (scenery) again.push('ElementScenery')
    // The edit names the open cues it expects to change, and the desk can change another.
    const whole = new Set((answer.cues ?? []).map(({ cue }) => cue.id))
    detail(changed.filter((id) => !whole.has(id)))
    refreshCues(changed, { scenery, detail: false, besides: stackId })
  }
  if (again.length > 0) store.dispatch(restApi.util.invalidateTags(again))
}

function landCue(cue: Cue, cooked: CueCookedResponse | null, { revision, writesHeld }: StackCuesAnswer): void {
  for (const { endpointName, originalArgs, data } of cachedReads()) {
    if (data == null || isPast(data as { revision?: number }, revision)) continue
    const args = originalArgs as { projectId: number; cueId: number; entryId?: number | null }
    if (endpointName === 'projectCue' && args.cueId === cue.id) {
      store.dispatch(
        cuesApi.util.updateQueryData('projectCue', args, (was) => ({
          ...cue,
          ...Object.fromEntries(PLACE.flatMap((key) => (key in was ? [[key, was[key]]] : []))),
          revision,
          writesHeld: Math.max(was.writesHeld ?? 0, writesHeld ?? 0),
        })),
      )
    } else if (endpointName === 'projectCueCooked' && args.cueId === cue.id && cooked != null) {
      store.dispatch(cuesApi.util.updateQueryData('projectCueCooked', args, () => ({ ...cooked, revision })))
    }
  }
}

/** One at a time: a patch that puts in a whole new list makes a new object of every entry, and every row draws again. */
function replaceIn<E extends { entryId?: number | null }>(held: E[], entries: readonly E[]): void {
  const at = new Map(held.map((e, i) => [e.entryId, i]))
  for (const entry of entries) {
    const i = at.get(entry.entryId)
    if (i != null) held[i] = entry
  }
}

// ─── Reading some cues again ─────────────────────────────────────────────────

/** Changes this close together are read as one. */
const GATHER_MS = 10

/** Past these, reading everything again costs no more. */
const MOST_CUES = 100
const MOST_STACKS = 4

export interface RefreshOptions {
  /** The cue's own records changed, so the stack list's row of it may have; not where only a Look or a palette it uses did. */
  rows?: boolean
  /** Its scenery moved, which tracks down the stack. */
  scenery?: boolean
  /** Its own reads are already being asked for. */
  detail?: boolean
  /** A stack that has the change already, by the answer of the edit that made it. */
  besides?: number | null
}

type Wanted = Required<RefreshOptions>
type StackWanted = { projectId: number; cues: Map<number, Wanted> }

let gathered = new Map<number, Wanted>()
let timer: ReturnType<typeof setTimeout> | null = null
const waiting = new Map<number, StackWanted>()
const reading = new Set<number>()

function wantMore(wanted: Map<number, Wanted>, cueId: number, next: Wanted): void {
  const was = wanted.get(cueId)
  wanted.set(cueId, {
    rows: next.rows || (was?.rows ?? false),
    scenery: next.scenery || (was?.scenery ?? false),
    detail: next.detail || (was?.detail ?? false),
    besides: was == null || was.besides === next.besides ? next.besides : null,
  })
}

/** Reads [cueIds] again, and what is drawn from them, wherever this window has them. */
export function refreshCues(cueIds: Iterable<number>, { rows = true, scenery = false, detail = true, besides = null }: RefreshOptions = {}): void {
  for (const id of cueIds) wantMore(gathered, id, { rows, scenery, detail, besides })
  timer ??= setTimeout(ask, GATHER_MS)
}

function ask(): void {
  timer = null
  const cues = gathered
  gathered = new Map()
  const rows = new Set([...cues].filter(([, w]) => w.rows).map(([id]) => id))
  const first = firstReads(rows.size > 0)
  if (first.length > 0) store.dispatch(restApi.util.invalidateTags(first))
  const stacks = stacksOf(new Set(cues.keys()), false)
  for (const [stackId, stack] of stacksOf(rows, true)) {
    const cuesOfStack = stacks.get(stackId)?.cues ?? new Set()
    stacks.set(stackId, { projectId: stack.projectId, cues: new Set([...cuesOfStack, ...stack.cues]) })
  }
  const placed = new Set([...stacks.values()].flatMap((s) => [...s.cues]))
  for (const [stackId, stack] of stacks) {
    for (const id of stack.cues) if (cues.get(id)!.besides === stackId) stack.cues.delete(id)
    if (stack.cues.size === 0) stacks.delete(stackId)
  }
  if (stacks.size > MOST_STACKS || (stacks.size > 0 && cues.size > MOST_CUES)) return readWhole(cues)
  const loose = [...cues].filter(([id, w]) => w.detail && !placed.has(id)).map(([id]) => ({ type: 'CueDetail' as const, id }))
  if (loose.length > 0) store.dispatch(restApi.util.invalidateTags(loose))
  for (const [stackId, { projectId, cues: ids }] of stacks) {
    const stack = waiting.get(stackId) ?? { projectId, cues: new Map() }
    for (const id of ids) wantMore(stack.cues, id, cues.get(id)!)
    waiting.set(stackId, stack)
    void readStack(stackId)
  }
}

/** One read of a stack at a time, so a change made during one is read by the next. */
async function readStack(stackId: number): Promise<void> {
  if (reading.has(stackId)) return
  reading.add(stackId)
  try {
    for (let next = waiting.get(stackId); next != null; next = waiting.get(stackId)) {
      waiting.delete(stackId)
      const { projectId, cues } = next
      const ids = [...cues.keys()].sort((a, b) => a - b)
      const args: StackCuesAsk = {
        projectId,
        stackId,
        ids,
        open: openCuesOf(ids.filter((id) => cues.get(id)!.detail)),
        scenery: [...cues.values()].some((w) => w.scenery),
      }
      const answer = await store.dispatch(stackCuesApi.endpoints.stackCues.initiate(args, { subscribe: false, forceRefetch: true }))
      if (answer.data == null) readWhole(cues)
      else landStackCues(projectId, stackId, answer.data, { scenery: args.scenery })
    }
  } finally {
    reading.delete(stackId)
  }
}

function readWhole(cues: ReadonlyMap<number, Wanted>): void {
  store.dispatch(
    restApi.util.invalidateTags([
      ...[...cues.keys()].map((id) => ({ type: 'Cue' as const, id })),
      ...([...cues.values()].some((w) => w.rows) ? (['CueStackRows'] as const) : []),
      ...([...cues.values()].some((w) => w.scenery) ? (['CueStackTimeline', 'CueDetail'] as const) : []),
    ]),
  )
}
