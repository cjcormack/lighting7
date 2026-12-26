import type { Comparison } from '@/lib/saveQueue'
import { applyRecordChanges, idOf, RECORD_LISTS, type RecordEdit, type RecordId, type RecordList, type RecordLists } from './recordEdits'

/** The lists as this window last read them; a list it has not read is missing. */
export type RecordReads = { [L in RecordList]?: readonly RecordLists[L][] }

/** One edit, from when it was made until the lists it changes hold it. */
export interface PendingRecordEdit {
  readonly edit: RecordEdit
  /** Its records as the desk had them when it was first sent, and as it would leave them. */
  sentOver: { before: string; after: string } | null
}

/**
 * One project's edits of its library, patch and groups that the desk has not confirmed
 * (`frontend/docs/ui-saving.md`). A list is drawn as last read, then each edit in the order it was made,
 * so a refused edit is taken out by leaving it out.
 */
export class RecordLedger {
  private edits: PendingRecordEdit[] = []
  private readonly listeners = new Set<() => void>()
  private version = 0

  readonly subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn)
    return () => {
      this.listeners.delete(fn)
    }
  }

  /** Moves whenever a view would. */
  readonly getVersion = (): number => this.version

  add(edit: RecordEdit): PendingRecordEdit {
    const pending: PendingRecordEdit = { edit, sentOver: null }
    this.edits = [...this.edits, pending]
    this.changed()
    return pending
  }

  /** Takes an edit out: refused, undone or discarded, or in the lists now. */
  drop(pending: PendingRecordEdit): void {
    if (!this.edits.includes(pending)) return
    this.edits = this.edits.filter((e) => e !== pending)
    this.changed()
  }

  dependsOn(later: PendingRecordEdit, earlier: PendingRecordEdit): boolean {
    return later.edit.builtOn?.some((value) => earlier.edit.sets?.includes(value)) ?? false
  }

  /** [records] with every edit over them; the same array while none changes them. */
  view<L extends RecordList>(list: L, records: readonly RecordLists[L][]): readonly RecordLists[L][] {
    return this.edits.reduce((held, { edit }) => applyRecordChanges(list, held, edit.changes), records)
  }

  /** The records of [list] an edit not saved yet changes. */
  unsaved(list: RecordList): ReadonlySet<RecordId> {
    return new Set(this.edits.flatMap(({ edit }) => [...(edit.changes[list]?.keys() ?? [])]))
  }

  /** Notes what [compare] will tell a save by, as [pending] is first sent over [reads]. */
  sending(pending: PendingRecordEdit, reads: RecordReads): void {
    pending.sentOver ??= { before: contentOf(pending.edit, reads, false), after: contentOf(pending.edit, reads, true) }
  }

  /** Whether [reads], just made again, have [pending], where the desk no longer knows its id. */
  compare(pending: PendingRecordEdit, reads: RecordReads): Comparison {
    const { before, after } = pending.sentOver ?? {}
    if (before == null || before === after) return 'unclear'
    const now = contentOf(pending.edit, reads, false)
    return now === after ? 'saved' : now === before ? 'unsaved' : 'unclear'
  }

  /** Why [pending] can no longer be made on [reads], just made again, or null. */
  unfit(pending: PendingRecordEdit, reads: RecordReads): string | null {
    const gone = pending.edit.needs.some(([list, id]) => reads[list]?.every((r) => idOf(list, r) !== id))
    return gone ? 'It has been deleted' : null
  }

  private changed(): void {
    this.version++
    for (const fn of [...this.listeners]) fn()
  }
}

/** The records [edit] changes, with or without it: only those, since the rest of a list can move meanwhile. */
function contentOf(edit: RecordEdit, reads: RecordReads, changed: boolean): string {
  const content = <L extends RecordList>(list: L): unknown => {
    const records = reads[list] as readonly RecordLists[L][] | undefined
    const ids = edit.changes[list]
    if (records == null || ids == null) return null
    const named = records.filter((r) => ids.has(idOf(list, r)))
    return changed ? applyRecordChanges(list, named, edit.changes) : named
  }
  return JSON.stringify(RECORD_LISTS.map(content), (_key, value: unknown) =>
    typeof value !== 'object' || value == null || Array.isArray(value)
      ? value
      : Object.fromEntries(Object.entries(value).filter(([, v]) => v != null).sort(([a], [b]) => (a < b ? -1 : 1))),
  )
}

const ledgers = new Map<number, RecordLedger>()

/** The window's one ledger of [projectId], whichever views are mounted. */
export function recordLedger(projectId: number): RecordLedger {
  let ledger = ledgers.get(projectId)
  if (ledger == null) {
    ledger = new RecordLedger()
    ledgers.set(projectId, ledger)
  }
  return ledger
}

/** For tests, which share the window's. */
export function resetRecordLedgers(): void {
  ledgers.clear()
}
