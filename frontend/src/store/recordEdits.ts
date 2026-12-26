import type { FetchBaseQueryMeta } from '@reduxjs/toolkit/query'
import type { RecordReads } from '../lib/recordEdits/ledger'
import { applyRecordChanges, RECORD_LISTS, type RecordEdit, type RecordList, type RecordLists } from '../lib/recordEdits/recordEdits'
import { store } from './index'
import { recordReads, type LandingReads } from './landingReads'
import { changeHeaders, HISTORY_ENTRY_HEADER, restApi, savedRevisionOf } from './restApi'
import { cachedReads } from './stackCues'

export interface RecordEditAnswer {
  /** What the route answers; null where it answers nothing. */
  answer: unknown
  /** The desk saved it and could not say again what it answered. */
  lost?: true
  /** Names the History entry it made. */
  requestId: string | null
  revision?: number
}

const recordEditsApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    /** One edit of a project's library, patch or groups. */
    recordEdit: build.mutation<RecordEditAnswer, { projectId: number; request: RecordEdit['request']; changeId: string; gesture?: string }>({
      query: ({ projectId, request, changeId, gesture }) => ({ ...request, url: `projects/${projectId}/${request.url}`, headers: changeHeaders(changeId, gesture) }),
      transformResponse: (answer: unknown, meta, { request }) => {
        const http = meta as FetchBaseQueryMeta | undefined
        const revision = savedRevisionOf(http)
        return {
          answer: answer ?? null,
          ...(answer == null && request.method !== 'DELETE' ? { lost: true as const } : {}),
          requestId: http?.response?.headers.get(HISTORY_ENTRY_HEADER) ?? null,
          ...(revision == null ? {} : { revision }),
        }
      },
    }),
  }),
  overrideExisting: false,
})

export const sendRecordEditRequest = (projectId: number, request: RecordEdit['request'], changeId: string, gesture?: string) =>
  store.dispatch(recordEditsApi.endpoints.recordEdit.initiate({ projectId, request, changeId, gesture }, { track: false }))

/** The read each list is drawn from. */
const ENDPOINTS: Record<RecordList, string> = {
  palettes: 'paletteList',
  looks: 'lookList',
  lookDetails: 'look',
  speedMasters: 'speedMasterList',
  scripts: 'projectScripts',
  patches: 'patchList',
  patchGroups: 'patchGroupList',
  patchGroupDetails: 'patchGroupDetail',
  liveGroups: 'groupList',
  liveGroupDetails: 'group',
}
/** Reads of one record each, where the rest answer a list. */
const SINGLE: ReadonlySet<RecordList> = new Set(['lookDetails', 'patchGroupDetails', 'liveGroupDetails'])
/** The running rig's, whose arguments name no project. */
const LIVE: ReadonlySet<RecordList> = new Set(['liveGroups', 'liveGroupDetails'])

type Records = readonly RecordLists[RecordList][]

/** Each read of [list] this window has or is waiting for, as records. */
function readsOf(list: RecordList, projectId: number): { arg: unknown; records: Records | undefined }[] {
  return cachedReads().flatMap(({ endpointName, originalArgs, data }) => {
    if (endpointName !== ENDPOINTS[list]) return []
    const project = typeof originalArgs === 'number' ? originalArgs : (originalArgs as { projectId?: number } | undefined)?.projectId
    if (!LIVE.has(list) && project !== projectId) return []
    return [{ arg: originalArgs, records: data == null ? undefined : ((SINGLE.has(list) ? [data] : data) as Records) }]
  })
}

/** What this window has read of a project's records, without its own edits; a list read by family is not the whole of it. */
export function recordsRead(projectId: number): RecordReads {
  return Object.fromEntries(
    RECORD_LISTS.flatMap((list) => {
      const reads = readsOf(list, projectId).flatMap(({ arg, records }) => ((arg as { family?: unknown } | undefined)?.family == null ? (records ?? []) : []))
      return reads.length === 0 ? [] : [[list, reads]]
    }),
  ) as RecordReads
}

/** Reads again each of the lists [edit] changes that this window has. */
export function readAgain(projectId: number, edit: RecordEdit): Promise<unknown> {
  const asked = (Object.keys(edit.changes) as RecordList[]).flatMap((list) =>
    readsOf(list, projectId).map(({ arg }) => {
      const endpoint = (restApi.endpoints as Record<string, unknown>)[ENDPOINTS[list]] as {
        initiate: (arg: unknown, options: { forceRefetch: true; subscribe: false }) => never
      }
      return (store.dispatch(endpoint.initiate(arg, { forceRefetch: true, subscribe: false })) as { unwrap: () => Promise<unknown> }).unwrap()
    }),
  )
  return Promise.all(asked)
}

/**
 * Puts a saved [edit] into the reads this window has: what it predicted, then what the desk answered.
 * False where the answer was lost, so the desk's message about it is to be read.
 */
export function landRecordEdit(projectId: number, edit: RecordEdit, saved: RecordEditAnswer | null): boolean {
  if (saved == null || saved.lost) return false
  const answered = edit.answered?.(saved.answer) ?? {}
  for (const list of RECORD_LISTS) {
    if (edit.changes[list] == null && answered[list] == null) continue
    const change = (records: Records) => applyRecordChanges(list, applyRecordChanges(list, records as never, edit.changes), answered) as Records
    const single = SINGLE.has(list)
    for (const { arg, records } of readsOf(list, projectId)) {
      const held = single ? records?.[0] : records
      const landing = recordReads[list] as LandingReads<unknown>
      const next = landing.land(arg, held, saved.revision, (data) => (single ? (change([data as never])[0] ?? data) : change(data as Records)))
      if (next !== held) store.dispatch(restApi.util.updateQueryData(ENDPOINTS[list] as never, arg as never, () => next as never))
    }
  }
  if (edit.alsoMoves != null) store.dispatch(restApi.util.invalidateTags([...edit.alsoMoves]))
  return true
}
