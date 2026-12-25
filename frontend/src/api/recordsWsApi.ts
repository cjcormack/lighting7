import { InternalApiConnection, InternalEventType } from './internalApi'
import { createWsSubscribable, type WsSubscribable } from './wsSubscriptionFactory'

/** One stored record a change touched. */
export interface ChangedRecord {
  /** The record's kind, as the project's export names its folder: `cues`, `cueLayers`, `palettes`. */
  folder: string
  id: number
  uuid: string
  change: 'added' | 'removed' | 'changed'
  /** What moved in one that changed; empty where the desk cannot say. */
  fields: string[]
  /** The cue it belongs to or places. */
  cueId: number | null
  /** The stack it is in. */
  stackId: number | null
}

/**
 * `records.changed`: what a stored change, by any door, left different. `everything` stands for a change
 * too large to name or that the desk could not follow, in [projectId] or, where that is null, any project.
 */
export interface RecordsChanged {
  projectId: number | null
  everything: boolean
  records: ChangedRecord[]
  /** The `windows.state` id of the window that made it. */
  window: string | null
  /** The id its save was sent under (`lib/saveQueue`). */
  changeId: string | null
}

export type RecordsWsApi = WsSubscribable<RecordsChanged>

export function createRecordsWsApi(conn: InternalApiConnection): RecordsWsApi {
  const changed = createWsSubscribable<RecordsChanged>()
  conn.subscribe((evType, _ev, frame) => {
    if (evType !== InternalEventType.message) return
    const message = frame as (Partial<RecordsChanged> & { type?: string }) | null
    if (message?.type !== 'records.changed') return
    changed.notify({
      projectId: message.projectId ?? null,
      everything: message.everything ?? false,
      window: message.window ?? null,
      changeId: message.changeId ?? null,
      records: (message.records ?? []).map((r) => ({ ...r, fields: r.fields ?? [], cueId: r.cueId ?? null, stackId: r.stackId ?? null })),
    })
  })
  return changed.api
}
