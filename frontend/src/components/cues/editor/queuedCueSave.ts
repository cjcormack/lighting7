import { toast } from 'sonner'
import { sayNotSaved, sayNotSentAgain } from '@/components/saves/notSaved'
import { sayNoEntry, undoSavedRequests } from '@/components/history/historyActions'
import { cueLabel } from '@/lib/cueUtils'
import { formatError } from '@/lib/formatError'
import {
  changeStateIn,
  isNoAnswer,
  newChangeId,
  SaveDropped,
  saveQueue,
  saveWords,
  sendOutcome,
  type Comparison,
  type SendOutcome,
  type Sent,
} from '@/lib/saveQueue'
import { fetchLatestCue } from '@/store/cues'
import { SILENT_CODES } from '@/store/errorToastMiddleware'
import { trackHistoryWrites } from '@/store/restApi'
import type { Cue } from '@/api/cuesApi'

/** The cue a save is of, and the place it was opened from. */
export interface SavedCue {
  projectId: number
  cueId: number
  entryId?: number | null
  /** What a refusal calls it, taken as the edit is made: by then the cue may be gone. */
  label: string
}

/** [cue] as its editor's saves name it. */
export function savedCue(projectId: number, cue: { id: number; name: string; cueNumber?: string | null; entryId?: number | null }): SavedCue {
  return { projectId, cueId: cue.id, entryId: cue.entryId, label: cueLabel(cue) }
}

/** What a save came to. */
export interface CueSaved<A> {
  /** Null where the desk said it was saved and could not say what it answered. */
  answer: A | null
  /** The requests that wrote it, for its Undo. */
  requestIds: string[]
  /** It was undone on its way, so its own undo follows. */
  undone: boolean
}

interface CueSave<A> {
  /** What it changes in the cue, as a refusal names it: *notes*. */
  what: string
  /** Sends it under [changeId]; [landed] is a second sending of one the desk has, for its lost answer. */
  send: (changeId: string, signal: AbortSignal, landed: boolean) => Promise<SendOutcome<A>>
  /** Whether the cue, read again, has it. */
  compare?: (cue: Cue) => Comparison
  /** Whether sending it again leaves a cue that has it as it was; without this, it does. */
  repeatable?: () => boolean
  /** Refused while the queue is paused, unlike a value typed before the pause. */
  gesture?: boolean
  /** The gesture it is one of several saves of ([gestureOf]). */
  partOf?: string
  /** The endpoints it writes by, where they are not the editor's usual ones. */
  endpoints?: string[]
}

/** Two saves of one field no further apart than this are one gesture that paused, as the desk's own merge has it. */
const GESTURE_PAUSE_MS = 1_500

let lastGesture: { key: string; id: string; at: number } | null = null

/**
 * The gesture a save of [field] is part of: the last save's, where that was of the same field and ended
 * just before this one began. Timed as the edits are made, so a backlog sent together keeps its gestures apart.
 */
export function gestureOf(cue: Pick<SavedCue, 'projectId' | 'cueId'>, field: string, began = Date.now(), ended = began): string {
  const key = `${cue.projectId}|${cue.cueId}|${field}`
  const id = lastGesture?.key === key && began - lastGesture.at < GESTURE_PAUSE_MS ? lastGesture.id : newChangeId()
  lastGesture = { key, id, at: ended }
  return id
}

/** Every write a cue editor makes but its Transition tab's, whose requests its Undo names. */
const CUE_SAVE_ENDPOINTS = ['patchProjectCue', 'pressCueLayer', 'hardenCue', 'putCueIntoLook', 'patchCueStackEntry', 'setCueScenery', 'setCueEvents']

/** By its ids alone: the read is cached under what it is asked with. */
const readAgain = ({ projectId, cueId, entryId }: SavedCue) => fetchLatestCue({ projectId, cueId, entryId })

/** One recovery's read of a cue, shared by every save of it held. */
const rereads = new Map<string, () => Promise<Cue | undefined>>()

function rereadOf(cue: SavedCue): () => Promise<Cue | undefined> {
  const key = `${cue.projectId}|${cue.cueId}|${cue.entryId ?? ''}`
  let reread = rereads.get(key)
  if (reread == null) {
    // A cue that is gone is an answer: the save is refused by name when it is sent.
    reread = () => readAgain(cue).catch((error: unknown) => (isNoAnswer(error) ? Promise.reject(error) : undefined))
    rereads.set(key, reread)
  }
  return reread
}

/**
 * One save of a cue through the window's queue (`docs/ui-saving.md`), in one order and one pause with the
 * Timeline's edits of the same cues. A refusal is toasted here, and rejects; so does [SaveDropped].
 */
export function queueCueSave<A>(cue: SavedCue, { what, send, compare, repeatable, gesture = false, partOf, endpoints = CUE_SAVE_ENDPOINTS }: CueSave<A>): Promise<CueSaved<A>> {
  return new Promise((resolve, reject) => {
    const { projectId } = cue
    const stateOf = changeStateIn(projectId)
    let landed = false
    let requestIds: string[] = []
    let answered = false
    let saved: CueSaved<A> | null = null
    const ticket = saveQueue.add<A>(
      {
        send: async (id, signal) => {
          const writes = trackHistoryWrites(endpoints)
          try {
            const outcome = await send(id, signal, landed)
            if (!signal.aborted) answered = outcome.kind === 'saved'
            return outcome
          } finally {
            const seen = writes.stop()
            // A send given up on finds nothing, and may end after the one that took its place.
            if (!signal.aborted) requestIds = seen
          }
        },
        onSaved: (answer) => {
          saved = { answer, requestIds, undone: false }
          resolve(saved)
        },
        onRefused: (reason) => {
          sayNotSaved(`${cue.label} · ${what}`, reason)
          reject(new Error(reason))
        },
        onDropped: (reason, taken = 0) => {
          if (reason === 'unsure') sayNotSentAgain(`${cue.label} · ${what}`, taken)
          if (reason === 'undone') toast('Undone', { id: `cue-undone-${cue.cueId}` })
          reject(new SaveDropped(reason))
        },
        undoSaved: async () => {
          if (saved != null) saved.undone = true
          if (requestIds.length > 0) await undoSavedRequests(projectId, requestIds)
          // Answered with no request made, it had nothing to write.
          else if (!answered) sayNoEntry()
        },
        gesture: partOf,
        stateOf: async (id, ageMs, signal) => {
          const state = await stateOf(id, ageMs, signal)
          landed = state === 'SAVED'
          return state
        },
        reread: rereadOf(cue),
        compare: async () => {
          const latest = compare == null ? undefined : await rereadOf(cue)()
          return compare == null || latest == null ? 'unclear' : compare(latest)
        },
        repeatable,
      },
      !gesture,
    )
    if (ticket == null) {
      toast.error(saveWords(saveQueue.getSnapshot()), { id: 'saves-paused' })
      reject(new SaveDropped('paused'))
    }
  })
}

/**
 * One mutation of a cue as a queued save, answering as its `unwrap` does: [what] names it, [sent] makes the call, with the
 * id it is saved under and, for a [field] that saves as it is typed, its gesture. A refusal its caller asks
 * about ([SILENT_CODES]) is an answer to the caller, and says nothing here.
 */
export async function saveCueWrite<A>(cue: SavedCue, what: string, sent: (changeId: string, gesture?: string) => Sent<A>, field?: string): Promise<A | null> {
  const partOf = field == null ? undefined : gestureOf(cue, field)
  const { answer } = await queueCueSave<A | { asked: unknown }>(cue, {
    what,
    partOf,
    send: async (id, signal) => {
      let refusal: unknown
      const outcome = await sendOutcome<A | { asked: unknown }>(sent(id, partOf), signal, (error) => {
        refusal = error
        return formatError(error)
      })
      const code = (refusal as { data?: { code?: unknown } } | undefined)?.data?.code
      return typeof code === 'string' && SILENT_CODES.has(code) ? { kind: 'saved', answer: { asked: refusal } } : outcome
    },
  })
  if (answer != null && typeof answer === 'object' && 'asked' in answer) throw answer.asked
  return answer as A | null
}
