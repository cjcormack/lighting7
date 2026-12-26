import { useMemo, useSyncExternalStore } from 'react'
import { UNSAVED_EDGE_CLASS } from './useShowStacks'
import { useSaveState } from './useSaveState'
import { recordLedger } from '@/lib/recordEdits/ledger'
import type { RecordId, RecordList, RecordLists } from '@/lib/recordEdits/recordEdits'

/**
 * A project's palettes, Looks, speed masters, scripts, patch or groups with this window's edits drawn
 * over them (`docs/ui-saving.md`): for the views that edit them. What runs the show reads the list
 * itself, which only the desk's word moves.
 */
export function useRecords<L extends RecordList>(projectId: number, list: L, records: RecordLists[L][] | undefined): RecordLists[L][] | undefined {
  const ledger = recordLedger(projectId)
  const version = useSyncExternalStore(ledger.subscribe, ledger.getVersion)
  return useMemo(() => {
    void version
    return records == null ? undefined : (ledger.view(list, records) as RecordLists[L][])
  }, [ledger, list, records, version])
}

/** [useRecords] for one record, read on its own; undefined once an edit has taken it out. */
export function useRecord<L extends RecordList>(projectId: number, list: L, record: RecordLists[L] | undefined): RecordLists[L] | undefined {
  const records = useMemo(() => (record == null ? undefined : [record]), [record])
  return useRecords(projectId, list, records)?.[0]
}

const NONE: ReadonlySet<RecordId> = new Set()

/** The edge of a record's row while an edit of it is not saved; none while saves keep up. */
export function useUnsavedEdge(projectId: number, list: RecordList): (id: RecordId | undefined) => string | undefined {
  const { phase } = useSaveState()
  const ledger = recordLedger(projectId)
  const version = useSyncExternalStore(ledger.subscribe, ledger.getVersion)
  const quiet = phase === 'idle' || phase === 'saving'
  return useMemo(() => {
    void version
    const unsaved = quiet ? NONE : ledger.unsaved(list)
    return (id) => (id != null && unsaved.has(id) ? UNSAVED_EDGE_CLASS : undefined)
  }, [ledger, list, quiet, version])
}
