import { toast } from 'sonner'
import { saveQueue } from '@/lib/saveQueue'

/**
 * A toast's Undo, without hooks or the store (undo plan D11): `HistoryHost` registers this window's
 * `undoRequests` here, so a store module or a sheet can offer Undo for the writes it just made.
 */
type RequestsUndo = (projectId: number, requestIds: readonly string[], message?: string) => Promise<boolean>

let requestsUndo: RequestsUndo | null = null

/** Registers the host's undo; answers the unregister. */
export function registerRequestsUndo(undo: RequestsUndo): () => void {
  requestsUndo = undo
  return () => {
    if (requestsUndo === undo) requestsUndo = null
  }
}

/**
 * Undo the entries [requestIds] made, through the mounted host: its lock, questions and toasts.
 * Answers false with no host, or when nothing came back. It goes behind the changes this window has
 * not saved, which the desk has yet to make.
 */
export function undoHistoryRequests(projectId: number, requestIds: readonly string[], message?: string): Promise<boolean> {
  return saveQueue.after(() => undoSavedRequests(projectId, requestIds, message)).then((undone) => undone ?? sayNotRun('undo'))
}

/** [undoHistoryRequests] without the wait: for the queue itself, undoing a change that has just saved. */
export function undoSavedRequests(projectId: number, requestIds: readonly string[], message?: string): Promise<boolean> {
  return requestsUndo ? requestsUndo(projectId, requestIds, message) : Promise.resolve(false)
}

/** An undo or redo the save queue did not run: the desk has stopped answering, or the window is asking about what it holds. */
export function sayNotRun(direction: 'undo' | 'redo'): false {
  const why = saveQueue.getSnapshot().phase === 'ask' ? 'choose Save now or Discard first.' : 'the desk is not answering.'
  toast.error(`Not ${direction === 'undo' ? 'undone' : 'redone'}: ${why}`, { id: 'history-not-run' })
  return false
}

/** An undo of a change known saved only by the desk's state, which has no entry of it: the desk restarted, or cleared its history, since. */
export function sayNoEntry(): false {
  toast.error('Not undone: the change was saved, but the desk’s history no longer has it.', { id: 'history-no-entry' })
  return false
}

/**
 * A toast's **Undo** for the changes [requestIds] made: undone from the history by entry, so it takes
 * back the right thing however much has happened since. None for a gesture that wrote nothing.
 */
export function entryUndoAction(projectId: number, requestIds: readonly string[]) {
  return requestIds.length === 0
    ? undefined
    : { label: 'Undo', onClick: () => void undoHistoryRequests(projectId, requestIds) }
}

export interface HistoryKeys {
  undo: () => Promise<unknown>
  redo: () => Promise<unknown>
}

let keys: HistoryKeys | null = null

/** Registers what ⌘Z and ⇧⌘Z do; answers the unregister. */
export function registerHistoryKeys(next: HistoryKeys): () => void {
  keys = next
  return () => {
    if (keys === next) keys = null
  }
}

/** What ⌘Z or ⇧⌘Z does, for a button: through the mounted host, so the button follows none of what the move reads. */
export function pressHistoryKey(direction: 'undo' | 'redo'): void {
  void keys?.[direction]()
}

const movedListeners = new Set<(projectId: number) => void>()

/** Hear every show entry an undo or redo from this window moves — a store whose draft it may have overtaken. */
export function onHistoryMoved(fn: (projectId: number) => void): () => void {
  movedListeners.add(fn)
  return () => {
    movedListeners.delete(fn)
  }
}

export function notifyHistoryMoved(projectId: number): void {
  for (const fn of [...movedListeners]) fn(projectId)
}
