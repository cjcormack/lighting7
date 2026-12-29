import { createApi, fetchBaseQuery } from "@reduxjs/toolkit/query/react"
import type { BaseQueryFn, FetchArgs, FetchBaseQueryError, FetchBaseQueryMeta } from "@reduxjs/toolkit/query/react"
import { ownChanges } from '@/lib/saveQueue/ownChanges'
import { noteWriteAnswered, writesAnswered } from '@/lib/saveQueue/writeOrder'

// Same-origin is fetch's default, but the session cookie is the whole auth mechanism
// here, so state it rather than leaving it to a default someone could change.
const rawBaseQuery = fetchBaseQuery({
  baseUrl: '/api/rest',
  credentials: 'same-origin',
  prepareHeaders: (headers) => {
    const window = deskWindowOf()
    if (window) headers.set(DESK_WINDOW_HEADER, window)
    return headers
  },
})

/**
 * The desk window a REST call comes from (undo plan §3.2): this window's `windows.state` row id, which
 * the desk's history shows beside the source (*You · Desk left*). `store/windows.ts` supplies it, since
 * this module is below the WS layer and must not import it.
 */
export const DESK_WINDOW_HEADER = 'X-Desk-Window'

let deskWindowOf: () => string | null = () => null

export function setDeskWindowSource(source: () => string | null): void {
  deskWindowOf = source
}

// Endpoints whose 401 means "wrong password", not "your session died". All three
// take a password the user typed: `login`/`setup` answer 401 for bad credentials,
// and `changePassword` answers 401 for a wrong *current* password (lighting7 throws
// AuthenticationException, which ErrorHandling.kt maps to 401). Each renders the
// message inline, so invalidating Auth would only churn a refetch of a status we
// already know.
//
// `authStatus` is here for a different reason: it is the query the invalidation
// refetches. The backend keeps it auth-exempt so it should never 401 — but that is
// a hand-maintained path list in another repo, and if it ever stops matching, a
// 401 here would refetch itself forever. One string buys immunity from that.
const NOT_A_SESSION_LOSS: ReadonlySet<string> = new Set([
  'login',
  'setup',
  'changePassword',
  'authStatus',
  // A wrong password while proving a cloud link (lighting7 `routes/cloudLink.kt`): the session is fine.
  'proveCloudLink',
])

/**
 * The history's request id every REST write answers (undo plan §3.2): the entry holding the write
 * lists it in `requestIds`, which is how a toast's Undo names the change it made.
 */
export const HISTORY_ENTRY_HEADER = 'X-History-Entry'

/** A save's id (`lib/saveQueue`): the desk applies one it has seen before no second time, and answers as it did. */
export const CHANGE_ID_HEADER = 'X-Change-Id'

/** The gesture a save is part of (`lib/saveQueue`): the desk folds one gesture's saves into one history entry. */
const CHANGE_GESTURE_HEADER = 'X-Change-Gesture'

/** On a read, the desk's count of the saves it holds at least; on a save sent with an id, the count that save made. */
const SAVED_REVISION_HEADER = 'X-Saved-Revision'

/** The headers of a save sent under [changeId], as part of [gesture] where it is one of several, or none. */
export function changeHeaders(changeId: string | undefined, gesture?: string): Record<string, string> | undefined {
  if (changeId == null) return undefined
  ownChanges.sent(changeId)
  return { [CHANGE_ID_HEADER]: changeId, ...(gesture == null ? {} : { [CHANGE_GESTURE_HEADER]: gesture }) }
}

/** The [SAVED_REVISION_HEADER] an answer came with, from its `transformResponse` meta. */
export function savedRevisionOf(meta: FetchBaseQueryMeta | undefined): number | undefined {
  const revision = Number(meta?.response?.headers.get(SAVED_REVISION_HEADER) ?? NaN)
  return Number.isFinite(revision) ? revision : undefined
}

/** [answer] with the revision it was read at, where the desk said one. */
export function withRevision<T extends object>(answer: T, meta: unknown): T & { revision?: number } {
  const revision = savedRevisionOf(meta as FetchBaseQueryMeta | undefined)
  return revision == null ? answer : { ...answer, revision }
}

/** [answer] with how many of this window's writes it holds at least, for `useSentValue` to order the two by. */
export function withWritesHeld<T extends object>(answer: T, meta: unknown): T & { writesHeld?: number } {
  const { writesHeld } = (meta ?? {}) as { writesHeld?: number }
  return writesHeld == null ? answer : { ...answer, writesHeld }
}

const historyTrackers = new Set<{ endpoints: ReadonlySet<string>; seen: string[] }>()

/**
 * Collect the `X-History-Entry` of every answer to [endpoints] — the mutations a gesture sends — until
 * `stop()`, in order: the requests it made, for its Undo. Named by endpoint so another write this
 * window makes meanwhile, a cue editor's flush or a sheet's edit, is not taken back with it.
 */
export function trackHistoryWrites(endpoints: readonly string[]): { stop(): string[] } {
  const tracker = { endpoints: new Set(endpoints), seen: [] as string[] }
  historyTrackers.add(tracker)
  return {
    stop: () => {
      historyTrackers.delete(tracker)
      return tracker.seen
    },
  }
}

/**
 * Wraps the base query so that a 401 anywhere flips the app back to the login screen, and hands each
 * answer's `X-History-Entry` to the trackers listening for its endpoint. Counts the writes answered, and
 * notes on each answer's meta how many had been when it was asked for ([withWritesHeld]).
 *
 * This is the entire logout mechanism: invalidating `Auth` refetches
 * `GET /auth/status`, which now answers `authenticated: false`, and `AuthGate` swaps
 * in the login screen.
 *
 * `restApi` is read inside the async body, not at module-eval time, so the binding is
 * populated by the time any request runs. `api.dispatch` rather than importing the
 * store, which would be a genuine import cycle (store/index.ts imports this module).
 */
const baseQueryWithAuthCheck: BaseQueryFn<string | FetchArgs, unknown, FetchBaseQueryError> =
  async (args, api, extraOptions) => {
    const writesHeld = writesAnswered()
    const result = await rawBaseQuery(args, api, extraOptions)
    if (api.type === 'mutation' && result.error == null) noteWriteAnswered()
    const requestId = result.meta?.response?.headers.get(HISTORY_ENTRY_HEADER)
    if (requestId) for (const tracker of historyTrackers) if (tracker.endpoints.has(api.endpoint)) tracker.seen.push(requestId)
    if (result.error?.status === 401 && !NOT_A_SESSION_LOSS.has(api.endpoint)) {
      api.dispatch(restApi.util.invalidateTags(['Auth']))
    }
    return { ...result, meta: { ...result.meta, writesHeld } }
  }

/**
 * Every REST cache tag in the app.
 *
 * Exported because the reconnect resync in `./status.ts` derives its invalidation set from
 * this array rather than restating it: the previous hand-maintained list had drifted to 15 of
 * these, leaving twenty tags — `ProgramState` and `Patch` among them — with no path back to the
 * server after a laptop sleep or a lighting7 restart.
 */
export const REST_TAG_TYPES = ['Channel', 'Fixture', 'Script', 'Project', 'ProjectList', 'GroupList', 'GroupActiveFxList', 'FixtureFx', 'FxLibrary', 'Look', 'LookList', 'PaletteList', 'SpeedMaster', 'SpeedMasterList', 'Cue', 'CueDetail', 'CueList', 'CueStackList', 'CueStackTimeline', 'CueStackRows', 'CueRows', 'CuePlaces', 'MoveInDark', 'ElementScenery', 'LookRows', 'PaletteRows', 'CueSlotList', 'BuskPage', 'BuskRig', 'Patch', 'PatchDerived', 'PatchGroupMembers', 'PatchHidden', 'UniverseConfig', 'ProgramState', 'ControlSurfaceType', 'SurfaceBinding', 'PerfMidi', 'Install', 'Telemetry', 'CloudSyncConfig', 'CloudSyncStatus', 'CloudSyncLog', 'CloudSyncActivity', 'CloudSyncConflicts', 'CloudSyncWaiting', 'CloudRepos', 'CloudMove', 'Rigging', 'StageRegion', 'StageElement', 'SceneImage', 'StageViewpoint', 'PromptBook', 'BootStatus', 'Locate', 'Auth', 'AuthSessions', 'UserList', 'User', 'ResetToken', 'ResetTokenList', 'DeviceLogin', 'Update', 'OscSettings', 'Cloud', 'CloudRemoteAccess', 'CloudRemoteSessions', 'CloudRestore', 'CloudLink', 'Venue', 'VenueUpdate', 'History', 'FixtureNotes', 'ShowRun'] as const

export type RestTagType = (typeof REST_TAG_TYPES)[number]

/** The caches a project's stored records sit in: refetched when an undo, a redo or a snapshot restore puts some back. */
export const SHOW_RECORD_TAGS = [
  'Cue',
  'CueList',
  'CueStackList',
  'CueStackTimeline',
  'CueSlotList',
  'Look',
  'LookList',
  'PaletteList',
  'BuskPage',
  'BuskRig',
  'Patch',
  'UniverseConfig',
  'GroupList',
  'Fixture',
  'SpeedMaster',
  'SpeedMasterList',
  'Script',
  'PromptBook',
  'Rigging',
  'StageRegion',
  'StageElement',
  'StageViewpoint',
  'SurfaceBinding',
  'Project',
] as const

export const restApi = createApi({
  baseQuery: baseQueryWithAuthCheck,
  tagTypes: REST_TAG_TYPES,
  endpoints: () => ({}),
})
