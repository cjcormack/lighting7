import { useSyncExternalStore } from 'react'
import type { HistoryTop } from '@/api/historyApi'
import { saveQueue, saveWords, type SaveState } from '@/lib/saveQueue'

/** What this window has not saved yet, whichever view made it. Redraws on every edit: a view that edits reads one of the answers below. */
export function useSaveState(): SaveState {
  return useSyncExternalStore(saveQueue.subscribe, saveQueue.getSnapshot, saveQueue.getSnapshot)
}

function useSaveAnswer<T extends string | boolean | null>(read: (state: SaveState) => T): T {
  const get = () => read(saveQueue.getSnapshot())
  return useSyncExternalStore(saveQueue.subscribe, get, get)
}

const pausedReason = (state: SaveState) => (state.paused ? saveWords(state) : null)
const keepingUp = ({ phase }: SaveState) => phase === 'idle' || phase === 'saving'
const anyUnsaved = ({ count }: SaveState) => count > 0

/** Why nothing may be edited while saves are stopped or too far behind; null while it may be. */
export const useSavesPaused = (): string | null => useSaveAnswer(pausedReason)

/** Whether saves keep up, so nothing is drawn as not saved. */
export const useSavesKeepUp = (): boolean => useSaveAnswer(keepingUp)

/** Whether this window has any change not saved yet. */
export const useAnyUnsaved = (): boolean => useSaveAnswer(anyUnsaved)

const UNSAVED: HistoryTop = { id: 'unsaved', label: 'the last change, not saved yet', kind: 'SHOW' }

/** What Undo takes next: a change not saved yet before [top], the history's own. */
export function useUndoTop(top: HistoryTop | null): HistoryTop | null {
  return useAnyUnsaved() ? UNSAVED : top
}
