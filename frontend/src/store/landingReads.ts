import type { FetchBaseQueryMeta } from '@reduxjs/toolkit/query'
import type { RecordList, RecordLists } from '../lib/recordEdits/recordEdits'
import { savedRevisionOf } from './restApi'

/** What a read on its way is to have over it: a save the desk may have made after it read. */
interface Landed<T> {
  revision: number | undefined
  change: (data: T) => T
}

/**
 * One endpoint's reads by argument, for a save's answer to be put into: never into a read made after
 * that save, and into one still on its way, which may have been made before it. A change can be relative, so it is never made twice. A list has no field to
 * carry its own `X-Saved-Revision`, so they are kept here.
 */
export class LandingReads<T> {
  private readonly revisions = new Map<string, number | undefined>()
  private readonly since = new Map<string, Landed<T>[]>()

  /** For the endpoint's `onQueryStarted`. */
  readonly asked = (arg: unknown): void => {
    this.since.set(keyOf(arg), [])
  }

  /** For the endpoint's `transformResponse`. */
  readonly read = (data: T, meta: unknown, arg: unknown): T => {
    const key = keyOf(arg)
    const revision = savedRevisionOf(meta as FetchBaseQueryMeta | undefined)
    this.revisions.set(key, revision)
    const landed = this.since.get(key) ?? []
    this.since.delete(key)
    return landed.reduce((held, l) => (revision != null && l.revision != null && revision >= l.revision ? held : l.change(held)), data)
  }

  /** [held], the read of [arg] in the cache, with what a save of [revision] says; [held] itself where that read has it. */
  land(arg: unknown, held: T | undefined, revision: number | undefined, change: (data: T) => T): T | undefined {
    const key = keyOf(arg)
    this.since.get(key)?.push({ revision, change })
    return held == null || (revision != null && (this.revisions.get(key) ?? 0) >= revision) ? held : change(held)
  }
}

const keyOf = (arg: unknown): string => JSON.stringify(arg) ?? ''

type ReadOf<L extends RecordList> = L extends 'lookDetails' | 'patchGroupDetails' | 'liveGroupDetails' ? RecordLists[L] : RecordLists[L][]

/** The reads `store/recordEdits.ts` lands an edit's answer in. */
export const recordReads: { [L in RecordList]: LandingReads<ReadOf<L>> } = {
  palettes: new LandingReads(),
  looks: new LandingReads(),
  lookDetails: new LandingReads(),
  speedMasters: new LandingReads(),
  scripts: new LandingReads(),
  patches: new LandingReads(),
  patchGroups: new LandingReads(),
  patchGroupDetails: new LandingReads(),
  liveGroups: new LandingReads(),
  liveGroupDetails: new LandingReads(),
}
