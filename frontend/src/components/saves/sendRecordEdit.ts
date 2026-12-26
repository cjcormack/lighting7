import { toast } from 'sonner'
import { sayNoEntry, undoSavedRequests } from '@/components/history/historyActions'
import { formatError } from '@/lib/formatError'
import { recordLedger, type PendingRecordEdit } from '@/lib/recordEdits/ledger'
import type { RecordEdit } from '@/lib/recordEdits/recordEdits'
import { changeStateIn, isNoAnswer, newChangeId, SaveDropped, saveQueue, saveWords, sendOutcome, type QueuedSave } from '@/lib/saveQueue'
import { ownChanges } from '@/lib/saveQueue/ownChanges'
import { landRecordEdit, readAgain, recordsRead, sendRecordEditRequest, type RecordEditAnswer } from '@/store/recordEdits'
import { sayNotSaved, sayNotSentAgain, wentWith } from './notSaved'

/** What a saved edit came to. */
export interface RecordEditSaved {
  /** What its route answers; null where it answers nothing, or the answer was lost. */
  answer: unknown
  /** The requests that wrote it, for its Undo. */
  requestIds: string[]
}

interface SendOptions {
  /** Part of a gesture already let past a pause. */
  held?: boolean
  /** The gesture this is one of several saves of. */
  gesture?: string
  /** Asked on a refusal: whether the form it was made in is still there to show it, so it is not toasted. */
  quiet?: () => boolean
}

/** The edit each queued save is of, for one to know another it was built on. */
const editOf = new WeakMap<QueuedSave<unknown>, PendingRecordEdit>()

/**
 * Makes one edit of a project's library, patch or groups (`docs/ui-saving.md`): drawn at once by
 * `useRecords`, sent in its turn through the window's save queue, and taken out again where the desk
 * refuses it, which is toasted here. Rejects where it was not saved, with the desk's own answer where it
 * gave one.
 */
export function sendRecordEdit(projectId: number, edit: RecordEdit, { held = false, gesture, quiet }: SendOptions = {}): Promise<RecordEditSaved> {
  if (saveQueue.getSnapshot().paused && !held) {
    toast.error(saveWords(saveQueue.getSnapshot()), { id: 'saves-paused' })
    return Promise.reject(new SaveDropped('paused'))
  }
  const ledger = recordLedger(projectId)
  const pending = ledger.add(edit)
  let changeId: string | null = null
  let refusal: unknown
  const takeBack = () => {
    if (changeId != null) ownChanges.settled(changeId, false)
    ledger.drop(pending)
  }

  return new Promise<RecordEditSaved>((resolve, reject) => {
    const save: QueuedSave<RecordEditAnswer> = {
      send: (id, signal) => {
        ledger.sending(pending, recordsRead(projectId))
        changeId = id
        ownChanges.awaits(id)
        return sendOutcome(sendRecordEditRequest(projectId, edit.request, id, gesture), signal, (error) => {
          refusal = error
          return formatError(error)
        })
      },
      onSaved: (saved) => {
        const told = landRecordEdit(projectId, edit, saved)
        ledger.drop(pending)
        if (changeId != null) ownChanges.settled(changeId, told)
        // Known saved, with nothing to land and maybe no message still to come.
        if (!told) void readAgain(projectId, edit).catch(() => undefined)
        resolve({ answer: saved?.answer ?? null, requestIds: saved?.requestId == null ? [] : [saved.requestId] })
      },
      onRefused: (reason, taken) => {
        takeBack()
        if (!quiet?.() || taken > 0) sayNotSaved(edit.words, reason, ...wentWith(taken))
        reject(refusal ?? new Error(reason))
      },
      onDropped: (reason, taken = 0) => {
        takeBack()
        if (reason === 'unsure') sayNotSentAgain(edit.words, taken)
        if (reason === 'undone') toast('Undone', { id: 'record-edit-undone' })
        reject(new SaveDropped(reason))
      },
      undoSaved: async (saved) => {
        if (saved?.requestId != null) return undoSavedRequests(projectId, [saved.requestId])
        // Answered with no entry, it changed nothing.
        return saved == null || saved.lost ? sayNoEntry() : undefined
      },
      stateOf: changeStateIn(projectId),
      gesture,
      dependsOn: (earlier) => {
        const made = editOf.get(earlier)
        return made != null && ledger.dependsOn(pending, made)
      },
      reread: () => readAgain(projectId, edit).catch((error: unknown) => (isNoAnswer(error) ? Promise.reject(error) : undefined)),
      compare: () => ledger.compare(pending, recordsRead(projectId)),
      unfit: () => ledger.unfit(pending, recordsRead(projectId)),
      repeatable: () => true,
    }
    editOf.set(save as QueuedSave<unknown>, pending)
    saveQueue.add(save, true)
  })
}

/** The commit being made now: a sheet writes one value over its marquee a row at a time, in one go. */
let commit: { gesture: string; held: boolean } | null = null

/**
 * [sendRecordEdit] for a gesture nobody waits on: what was refused has been said. The edits one commit
 * makes are taken back together while they wait, and are refused whole where it starts in a pause and
 * taken whole where it does not, though its own length may bring one on.
 */
export function makeRecordEdit(projectId: number, edit: RecordEdit): void {
  if (commit == null) {
    commit = { gesture: newChangeId(), held: !saveQueue.getSnapshot().paused }
    queueMicrotask(() => {
      commit = null
    })
  }
  sendRecordEdit(projectId, edit, commit).catch(() => undefined)
}
