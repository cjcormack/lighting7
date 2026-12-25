import type { FetchArgs, FetchBaseQueryMeta } from '@reduxjs/toolkit/query'
import type { Cue, CueEntryPlace, DeleteCuesRequest, DeleteCuesResponse, DuplicateCueResponse } from '../api/cuesApi'
import {
  isCueRow,
  type CueStack,
  type CueStackCueEntry,
  type DeleteCueStackResponse,
  type MarkerEntryRequest,
  type RenumberEntriesRequest,
  type ReorderCueStacksRequest,
  type ReorderCuesRequest,
  type SortByCueNumberResponse,
  type StackMoveInDarkPlan,
} from '../api/cueStacksApi'
import type { StackCues } from '../api/stackTimelineApi'
import { entryField, sentValues } from '../lib/saveQueue/sentValues'
import { applyShowEdit, newShowEditIds, type ShowEdit } from '../lib/showEdits/showEdits'
import { cuesApi } from './cues'
import { cueStacksApi, landOnStackList, stackListOf } from './cueStacks'
import { store } from './index'
import { changeHeaders, HISTORY_ENTRY_HEADER, restApi, savedRevisionOf, withWritesHeld } from './restApi'
import { cachedReads, cuesLandedPast, isPast, landStackCues, noteStackLanded, openCuesOf } from './stackCues'

/** The desk's `StacksAfterDto`: the stacks a write changed, and every stack's place. */
interface StacksAfter {
  changed: CueStack[]
  order: { id: number; sortOrder: number }[]
  moveInDark?: StackMoveInDarkPlan[]
}

/** What each edit's own route answers, for its caller. */
interface Answers {
  addMarker: CueStackCueEntry
  addCue: CueStack
  duplicateCue: DuplicateCueResponse
  moveEntry: { stackId: number; entryId: number }
  deleteCues: DeleteCuesResponse
  createStack: CueStack
  deleteStack: DeleteCueStackResponse
  sortEntries: SortByCueNumberResponse
}
export type AnswerOf<E extends ShowEdit> = E['op'] extends keyof Answers ? Answers[E['op']] : unknown

export interface ShowEditAnswer<A = unknown> {
  /** Null where the route answers nothing, or its answer was lost. */
  answer: A | null
  stacks?: StacksAfter | null
  cues?: StackCues | null
  /** The desk saved it and could not say again what it answered. */
  lost?: true
  /** Names the History entry it made. */
  requestId: string | null
  revision?: number
  writesHeld?: number
}

export interface ShowEditRequest {
  projectId: number
  /** With the desk's ids throughout. */
  edit: ShowEdit
  changeId: string
  gesture?: string
}

const showEditsApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    /** One edit of the stack list, answered with what it leaves (`ShowEditAnswer` on the desk). */
    showEdit: build.mutation<ShowEditAnswer, ShowEditRequest>({
      query: ({ projectId, edit, changeId, gesture }) => {
        const { url, params, ...request } = requestOf(edit)
        return { ...request, url: `projects/${projectId}/${url}`, params: { ...params, ...asked(edit) }, headers: changeHeaders(changeId, gesture) }
      },
      transformResponse: (response: Partial<ShowEditAnswer> | null, meta) => {
        const http = meta as FetchBaseQueryMeta | undefined
        const revision = savedRevisionOf(http)
        return withWritesHeld(
          {
            ...(response == null ? { answer: null, lost: true as const } : { ...response, answer: response.answer ?? null }),
            requestId: http?.response?.headers.get(HISTORY_ENTRY_HEADER) ?? null,
            ...(revision == null ? {} : { revision }),
          },
          meta,
        )
      },
    }),
  }),
  overrideExisting: false,
})

/** [request]'s mutation, sent. */
export const sendShowEditRequest = (request: ShowEditRequest) => store.dispatch(showEditsApi.endpoints.showEdit.initiate(request, { track: false }))

function requestOf(edit: ShowEdit): FetchArgs {
  const stack = 'stackId' in edit ? `cue-stacks/${edit.stackId}` : 'cue-stacks'
  switch (edit.op) {
    case 'cue':
      return { url: `cues/${edit.cueId}`, method: 'PATCH', body: edit.patch }
    case 'entry':
      return { url: `${stack}/entries/${edit.entryId}`, method: 'PATCH', body: edit.patch }
    case 'orderEntries':
      return { url: `${stack}/reorder`, method: 'POST', body: { entryIds: edit.entryIds } satisfies ReorderCuesRequest }
    case 'sortEntries':
      return { url: `${stack}/sort-by-cue-number`, method: 'POST' }
    case 'renumber':
      return { url: `${stack}/renumber`, method: 'POST', body: { entryIds: edit.entryIds, start: edit.start, step: edit.step } satisfies RenumberEntriesRequest }
    case 'addMarker':
      return { url: `${stack}/markers`, method: 'POST', body: { label: edit.label } satisfies MarkerEntryRequest }
    case 'renameMarker':
      return { url: `${stack}/markers/${edit.entryId}`, method: 'PUT', body: { label: edit.label } satisfies MarkerEntryRequest }
    case 'removeMarker':
      return { url: `${stack}/markers/${edit.entryId}`, method: 'DELETE' }
    case 'addCue':
      return { url: `${stack}/add-cue`, method: 'POST', body: { cueId: edit.cueId } }
    case 'duplicateCue':
      return { url: `cues/${edit.cueId}/duplicate`, method: 'POST', body: edit.stackId == null ? {} : { stackId: edit.stackId, entryId: edit.entryId } }
    case 'moveEntry':
      return { url: `${stack}/entries/${edit.entryId}/move`, method: 'POST', body: { toStackId: edit.toStackId } }
    case 'removeEntry':
      return { url: `${stack}/entries/${edit.entryId}`, method: 'DELETE' }
    case 'deleteCues':
      return { url: 'cues/delete', method: 'POST', body: { cueIds: edit.cueIds, force: true } satisfies DeleteCuesRequest }
    case 'createStack':
      return { url: stack, method: 'POST', body: edit.input }
    case 'saveStack':
      return { url: stack, method: 'PUT', body: edit.input, params: edit.force ? { force: true } : undefined }
    case 'orderStacks':
      return { url: `${stack}/reorder`, method: 'POST', body: { stackIds: edit.stackIds } satisfies ReorderCueStacksRequest }
    case 'deleteStack':
      return { url: stack, method: 'DELETE', params: edit.deleteLooseCues ? { deleteLooseCues: true } : undefined }
  }
}

/** An edit of one cue's own fields, or its follow in one place: nothing else in the stack moves. */
function ofOneCue(edit: ShowEdit): edit is Extract<ShowEdit, { op: 'cue' | 'entry' }> {
  return edit.op === 'cue' || (edit.op === 'entry' && edit.patch.cueNumber === undefined)
}

function asked(edit: ShowEdit): Record<string, string | number> {
  if (ofOneCue(edit)) {
    const open = openCuesOf([edit.cueId])
    return { after: 'cues', stack: edit.stackId, ...(open.length > 0 ? { open: open.join(',') } : {}) }
  }
  const dark = cachedReads().flatMap((r) =>
    r.endpointName === 'cueStackMoveInDark' && r.data != null ? [(r.originalArgs as { stackId: number }).stackId] : [],
  )
  return { after: 'stacks', ...(dark.length > 0 ? { dark: dark.join(',') } : {}) }
}

// ─── Landing an answer ───────────────────────────────────────────────────────

const RUN_STATE = ['activeCueId', 'nextCueId', 'activeEntryId', 'nextEntryId', 'standbyEntryId'] as const
export type RunMarks = ReadonlyMap<number, Pick<CueStack, (typeof RUN_STATE)[number]>>

/** Each stack's run as an edit is sent: one that moves before the answer comes has moved since the desk read it. */
export const runMarks = (projectId: number): RunMarks => new Map((stackListOf(projectId) ?? []).map((stack) => [stack.id, stack]))

/**
 * Puts what [edit] came to into every read this window has, and reads again only what the answer cannot
 * say. Whether the answer said it all: the desk's own message of the change is then dropped.
 */
export function landShowEdit(projectId: number, edit: ShowEdit, saved: ShowEditAnswer | null, marks: RunMarks): boolean {
  const { revision, writesHeld } = saved ?? {}
  if (saved?.cues != null && ofOneCue(edit)) {
    // The cue's other places show the same fields, and are not in the answer.
    landOnStackList(projectId, revision, (stacks) => applyShowEdit(stacks, edit, newShowEditIds()))
    landStackCues(projectId, edit.stackId, { ...saved.cues, revision, writesHeld }, { changed: [edit.cueId] })
    const places = edit.op === 'entry' ? landPlaces(projectId, revision) : []
    invalidate(['CueRows', ...(edit.op === 'entry' ? (['CuePlaces'] as const) : 'name' in edit.patch ? (['ElementScenery'] as const) : []), ...places])
    return true
  }
  if (saved?.stacks == null) {
    // Made again on the list as it is, which is what the desk did.
    if (!MAKES_IDS.has(edit.op)) landOnStackList(projectId, revision, (stacks) => applyShowEdit(stacks, edit, newShowEditIds()))
    invalidate(['CueStackList', 'CueRows', 'CuePlaces', 'CueDetail', 'ElementScenery', 'CueSlotList'])
    return false
  }
  const { changed, order, moveInDark = [] } = saved.stacks
  const before = stackListOf(projectId)
  const known = new Set([...(before ?? []), ...changed].map((s) => s.id))
  const reread: Tag[] = ['CueRows']
  // Where the acts start follows from the script's anchors and the separators above a stack's first cue.
  if (edit.op !== 'createStack') reread.push('CuePlaces')
  if (order.some(({ id }) => !known.has(id))) reread.push('CueStackRows')
  if (changed.some((s) => cuesLandedPast(s.id, s.cues.flatMap((c) => c.id ?? []), revision))) reread.push('CueStackRows')
  landOnStackList(projectId, revision, (stacks) => mergeStacks(stacks, changed, order, marks))
  for (const { id } of changed) {
    noteStackLanded(id, revision)
    reread.push({ type: 'CueStackTimeline', id })
  }
  for (const plan of moveInDark) {
    store.dispatch(
      cueStacksApi.util.updateQueryData('cueStackMoveInDark', { projectId, stackId: plan.stackId }, (read) => (isPast(read, revision) ? read : { ...plan, revision })),
    )
  }
  const changedIds = new Set(changed.map((s) => s.id))
  // A plan on its way, or that came since the edit was sent, may be from before it.
  const planned = new Set(moveInDark.map((plan) => plan.stackId))
  for (const { endpointName, status, originalArgs, data } of cachedReads()) {
    if (endpointName !== 'cueStackMoveInDark') continue
    const { stackId } = originalArgs as { stackId: number }
    if (changedIds.has(stackId) && (status === 'pending' || (!planned.has(stackId) && !isPast(data as StackMoveInDarkPlan | undefined, revision)))) {
      reread.push({ type: 'MoveInDark', id: stackId })
    }
  }
  if (!SCENERY_STAYS.has(edit.op)) reread.push('ElementScenery')
  if (edit.op === 'deleteCues' || edit.op === 'deleteStack') reread.push('CueSlotList')
  const cueIds = new Set([...(before ?? []).filter((s) => changedIds.has(s.id) || !order.some((o) => o.id === s.id)), ...changed].flatMap((s) => s.cues.flatMap((c) => c.id ?? [])))
  // [landPlaces] puts the rest in, but for a read still on its way, which may be from before the edit.
  const open = movesPlaces(edit) ? openCuesOf(cueIds) : openCuesOf(cueIds, true)
  reread.push(...open.map((id) => ({ type: 'CueDetail' as const, id })))
  landSentPlaces(projectId, changedIds)
  invalidate([...reread, ...landPlaces(projectId, revision)])
  return true
}

type Tag = Parameters<typeof restApi.util.invalidateTags>[0][number]

const invalidate = (tags: Tag[]) => void store.dispatch(restApi.util.invalidateTags(tags))

/** Their rows are under ids only a lost answer had. */
const MAKES_IDS: ReadonlySet<ShowEdit['op']> = new Set(['addMarker', 'addCue', 'duplicateCue', 'createStack'])

const SCENERY_STAYS: ReadonlySet<ShowEdit['op']> = new Set(['addMarker', 'renameMarker', 'removeMarker', 'createStack', 'orderStacks'])

/** Whether [edit] can change which places a cue has, or what comes above one of them. */
function movesPlaces(edit: ShowEdit): boolean {
  switch (edit.op) {
    case 'entry':
      return edit.patch.placement === 'BY_NUMBER'
    case 'orderEntries':
    case 'sortEntries':
    case 'addCue':
    case 'moveEntry':
    case 'removeEntry':
    case 'deleteCues':
    case 'deleteStack':
      return true
    default:
      return false
  }
}

const same = (a: unknown, b: unknown) => a === b || JSON.stringify(a) === JSON.stringify(b)

/** [stacks] with [changed] in, in [order]; a row or stack that comes back the same keeps its object, so nothing draws it again. */
export function mergeStacks(stacks: readonly CueStack[], changed: readonly CueStack[], order: StacksAfter['order'], marks: RunMarks): CueStack[] {
  const held = new Map(stacks.map((s) => [s.id, s]))
  const answered = new Map(changed.map((s) => [s.id, s]))
  return order.flatMap(({ id, sortOrder }): CueStack[] => {
    const was = held.get(id)
    const now = answered.get(id)
    if (now == null) return was == null ? [] : [was.sortOrder === sortOrder ? was : { ...was, sortOrder }]
    if (was == null) return [now]
    const rows = new Map(was.cues.map((row) => [row.entryId, row]))
    const next: CueStack = {
      ...now,
      cues: now.cues.map((row) => {
        const old = rows.get(row.entryId)
        return old != null && same(old, row) ? old : row
      }),
    }
    const mark = marks.get(id)
    if (mark != null && RUN_STATE.some((key) => mark[key] !== was[key])) for (const key of RUN_STATE) Object.assign(next, { [key]: was[key] })
    return [same(was, next) ? was : next]
  })
}

/** What was sent of a number or follow in [stackIds] gives way to what the list has now, which a later edit of the stack may have moved. */
function landSentPlaces(projectId: number, stackIds: ReadonlySet<number>): void {
  for (const stack of stackListOf(projectId) ?? []) {
    if (!stackIds.has(stack.id)) continue
    for (const { entryId, cueNumber, autoAdvance, autoAdvanceDelayMs } of stack.cues.filter(isCueRow)) {
      const values = { number: cueNumber ?? null, follow: autoAdvance ? (autoAdvanceDelayMs ?? 0) : null }
      for (const field of ['number', 'follow'] as const) {
        const name = entryField(projectId, entryId, field)
        const saved = sentValues.saved(name)
        if (saved != null && saved.value !== values[field]) sentValues.landed(name, values[field])
      }
    }
  }
}

/** Puts each open cue's places, as the stack list has them now, into its own read; answers what that cannot say. */
function landPlaces(projectId: number, revision: number | undefined): Tag[] {
  const places = new Map<number, CueEntryPlace>()
  for (const stack of stackListOf(projectId) ?? []) {
    for (const row of stack.cues.filter(isCueRow)) {
      const { entryId, sortOrder, cueNumber, cueNumberAuto, autoAdvance, autoAdvanceDelayMs } = row
      places.set(entryId, { entryId, stackId: stack.id, stackName: stack.name, sortOrder, cueNumber, cueNumberAuto, autoAdvance, autoAdvanceDelayMs })
    }
  }
  const again: Tag[] = []
  for (const { endpointName, originalArgs, data } of cachedReads()) {
    if (endpointName !== 'projectCue' || data == null) continue
    const cue = data as Cue
    if (isPast(cue, revision)) continue
    const place = cue.entryId == null ? undefined : places.get(cue.entryId)
    // What it tracks names the cue it comes from by its number.
    if ((cue.trackedScenery?.length ?? 0) > 0) again.push({ type: 'CueDetail', id: cue.id })
    const { stackId, stackName, ...own } = place ?? {}
    const next: Cue = {
      ...cue,
      ...own,
      ...(place == null ? {} : { cueStackId: stackId ?? null, cueStackName: stackName ?? null }),
      ...(cue.entries == null ? {} : { entries: cue.entries.map((e) => places.get(e.entryId) ?? e) }),
    }
    if (!same(cue, next)) store.dispatch(cuesApi.util.updateQueryData('projectCue', originalArgs as Parameters<typeof cuesApi.endpoints.projectCue.initiate>[0], () => next))
  }
  return again
}
