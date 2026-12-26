import type { GroupDetail, GroupSummary } from '@/api/groupsApi'
import type { LookDetails, LookSummary } from '@/api/looksApi'
import type { PaletteSummary } from '@/api/palettesApi'
import type { FixturePatch, PatchGroup, PatchGroupDetail } from '@/api/patchApi'
import type { ProjectScriptDetail } from '@/api/projectApi'
import type { SpeedMaster } from '@/api/speedMastersApi'

/** Each list of records an edit can be drawn in before the desk has it. */
export interface RecordLists {
  palettes: PaletteSummary
  looks: LookSummary
  /** A Look with its contents, one read each. */
  lookDetails: LookDetails
  speedMasters: SpeedMaster
  scripts: ProjectScriptDetail
  patches: FixturePatch
  patchGroups: PatchGroup
  /** A patch group with its members, one read each. */
  patchGroupDetails: PatchGroupDetail
  /** The running rig's groups, which have names and no ids. */
  liveGroups: GroupSummary
  liveGroupDetails: GroupDetail
}
export type RecordList = keyof RecordLists
export type RecordId = number | string

export const RECORD_LISTS: readonly RecordList[] = [
  'palettes', 'looks', 'lookDetails', 'speedMasters', 'scripts', 'patches', 'patchGroups', 'patchGroupDetails', 'liveGroups', 'liveGroupDetails',
]

/** What an edit makes of one record; null takes it out of the list. */
export type RecordChange<T> = (record: T) => T | null

export type RecordChanges = { [L in RecordList]?: ReadonlyMap<RecordId, RecordChange<RecordLists[L]>> }

/** The read cache's tags for what an edit moves that its answer does not say: read again by the views that draw it. */
export type AlsoMoves =
  | 'Cue' | 'CueList' | 'Fixture' | 'FxLibrary' | 'GroupList' | 'Patch' | 'PatchDerived' | 'PatchGroupMembers' | 'PatchHidden' | 'SpeedMasterList' | 'UniverseConfig'

/** One edit of a project's records, as one request. */
export interface RecordEdit {
  /** The records the request is of: one that has gone refuses the edit, where another in [changes] does not. */
  needs: readonly (readonly [RecordList, RecordId])[]
  /** What is drawn at once. A value only the desk can work out is left as it is until the answer. */
  changes: RecordChanges
  /** What the desk's answer says of the records, over [changes]. */
  answered?: (answer: unknown) => RecordChanges
  alsoMoves?: readonly AlsoMoves[]
  /** Under `projects/{id}/`. */
  request: { url: string; method: 'PUT' | 'POST' | 'DELETE'; body?: unknown }
  /** What a toast calls it. */
  words: string
  /** The values it sets, named by [valueOf], and those it was worked out from: refused, an edit takes with it the later ones built on what it set. */
  sets?: readonly string[]
  builtOn?: readonly string[]
}

/** The name one record's value goes by in an edit's `sets` and `builtOn`. */
export const valueOf = (list: RecordList, id: RecordId, field: string): string => `${list}|${id}|${field}`

export const idOf = <L extends RecordList>(list: L, record: RecordLists[L]): RecordId =>
  list === 'liveGroups' || list === 'liveGroupDetails' ? (record as { name: string }).name : (record as { id: number }).id

/** [records] as [edited] leaves them; the same array where it changes none of them. */
export function applyRecordChanges<L extends RecordList>(list: L, records: readonly RecordLists[L][], edited: RecordChanges): readonly RecordLists[L][] {
  const changes = edited[list] as ReadonlyMap<RecordId, RecordChange<RecordLists[L]>> | undefined
  if (changes == null || !records.some((r) => changes.has(idOf(list, r)))) return records
  return records.flatMap((record) => {
    const change = changes.get(idOf(list, record))
    const next = change == null ? record : change(record)
    return next == null ? [] : [next]
  })
}

/** A change that sets [fields] and leaves the rest. */
export const setFields =
  <T extends object>(fields: Partial<T>): RecordChange<T> =>
  (record) => ({ ...record, ...fields })
