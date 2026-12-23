import { useSyncExternalStore } from 'react'
import type { HistoryTop } from '@/api/historyApi'
import { saveQueue, type SaveState } from '@/lib/saveQueue'

/** What this window has not saved yet, whichever view made it. */
export function useSaveState(): SaveState {
  return useSyncExternalStore(saveQueue.subscribe, saveQueue.getSnapshot, saveQueue.getSnapshot)
}

const UNSAVED: HistoryTop = { id: 'unsaved', label: 'the last change, not saved yet', kind: 'SHOW' }

/** What Undo takes next: a change not saved yet before [top], the history's own. */
export function useUndoTop(top: HistoryTop | null): HistoryTop | null {
  return useSaveState().count > 0 ? UNSAVED : top
}
