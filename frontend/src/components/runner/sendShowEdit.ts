import { toast } from 'sonner'
import { isCueRow, type CueNumberOutOfOrder, type CueStack } from '@/api/cueStacksApi'
import { sayNoEntry, undoSavedRequests } from '@/components/history/historyActions'
import { sayNotSaved, sayNotSentAgain, wentWith } from '@/components/saves/notSaved'
import { cueField } from '@/hooks/useSentValue'
import { formatError } from '@/lib/formatError'
import { changeStateIn, isNoAnswer, SaveDropped, saveQueue, saveWords, sendOutcome, type QueuedSave } from '@/lib/saveQueue'
import { ownChanges } from '@/lib/saveQueue/ownChanges'
import { entryField, sentValues } from '@/lib/saveQueue/sentValues'
import { isUnsavedId, numberOutOfOrder, showEditWords, type ShowEdit, type ShowEditIds } from '@/lib/showEdits/showEdits'
import { showLedger, type PendingShowEdit } from '@/lib/showEdits/ledger'
import { readStackList, stackListOf } from '@/store/cueStacks'
import { SILENT_CODES } from '@/store/errorToastMiddleware'
import { landShowEdit, runMarks, sendShowEditRequest, type AnswerOf, type RunMarks, type ShowEditAnswer } from '@/store/showEdits'

/** What a saved edit came to. */
export interface ShowEditSaved<E extends ShowEdit = ShowEdit> {
  /** What its route answers; null where it answers nothing, or the answer was lost. */
  answer: AnswerOf<E> | null
  /** The requests that wrote it, for its Undo. */
  requestIds: string[]
}

interface SendOptions {
  /** A value typed before a pause, whose save was still to come: a pause does not refuse it. */
  held?: boolean
  /** The gesture this is one of several saves of. */
  gesture?: string
}

/** The edit each queued save is of, for one to know another it was built on. */
const editOf = new WeakMap<QueuedSave<unknown>, PendingShowEdit>()

/** One recovery's read of the list, shared by every edit of it held. */
const rereads = new Map<number, () => Promise<unknown>>()

function rereadOf(projectId: number): () => Promise<unknown> {
  let reread = rereads.get(projectId)
  if (reread == null) {
    reread = () => readStackList(projectId).catch((error: unknown) => (isNoAnswer(error) ? Promise.reject(error) : undefined))
    rereads.set(projectId, reread)
  }
  return reread
}

/**
 * Makes one edit of a project's stacks (`docs/ui-saving.md`): drawn at once by `useShowStacks`, sent in
 * its turn through the window's save queue, and taken out again where the desk refuses it, which is
 * toasted here. Rejects where it was not saved: with the desk's own answer for a refusal its caller asks
 * about ([SILENT_CODES]).
 */
export function sendShowEdit<E extends ShowEdit>(projectId: number, edit: E, { held = false, gesture }: SendOptions = {}): Promise<ShowEditSaved<E>> {
  if (saveQueue.getSnapshot().paused && !held) {
    toast.error(saveWords(saveQueue.getSnapshot()), { id: 'saves-paused' })
    return Promise.reject(new SaveDropped('paused'))
  }
  const ledger = showLedger(projectId)
  const { stacks } = ledger.view(stackListOf(projectId) ?? [])
  if (edit.op === 'entry' && edit.patch.placement === 'ASK' && edit.patch.cueNumber != null) {
    const number = edit.patch.cueNumber
    const stack = stacks.find((s) => s.id === edit.stackId)
    const between = stack == null ? null : numberOutOfOrder(stack, edit.entryId, number)
    if (between != null) {
      const data: CueNumberOutOfOrder = { error: `Q${number} is out of order here`, code: 'CUE_NUMBER_OUT_OF_ORDER', number, ...between }
      return Promise.reject({ status: 409, data })
    }
  }

  const words = showEditWords(edit, stacks)
  const pending = ledger.add(edit)
  let changeId: string | null = null
  let sent = edit
  let marks: RunMarks = new Map()
  let refusal: unknown
  const takeBack = () => {
    if (changeId != null) ownChanges.settled(changeId, false)
    ledger.drop(pending)
  }

  const saving = new Promise<ShowEditSaved<E>>((resolve, reject) => {
    const save: QueuedSave<ShowEditAnswer> = {
      send: (id, signal) => {
        const known = ledger.resolve(edit)
        if (known == null) return Promise.resolve({ kind: 'refused', reason: 'What it was made on was not saved' })
        sent = known
        ledger.sending(pending, stackListOf(projectId))
        marks = runMarks(projectId)
        changeId = id
        ownChanges.awaits(id)
        return sendOutcome(sendShowEditRequest({ projectId, edit: known, changeId: id, gesture }), signal, (error) => {
          refusal = error
          return formatError(error)
        })
      },
      onSaved: (saved) => {
        ledger.learn(pending, madeBy(edit, saved))
        const told = landShowEdit(projectId, sent, saved, marks)
        ledger.drop(pending)
        if (changeId != null) ownChanges.settled(changeId, told)
        resolve({ answer: (saved?.answer ?? null) as AnswerOf<E> | null, requestIds: saved?.requestId == null ? [] : [saved.requestId] })
      },
      onRefused: (reason, taken) => {
        takeBack()
        const code = (refusal as { data?: { code?: unknown } } | undefined)?.data?.code
        if (typeof code === 'string' && SILENT_CODES.has(code)) {
          reject(refusal)
          return
        }
        sayNotSaved(words, reason, ...wentWith(taken))
        reject(new Error(reason))
      },
      onDropped: (reason, taken = 0) => {
        takeBack()
        if (reason === 'unsure') sayNotSentAgain(words, taken)
        if (reason === 'undone') toast('Undone', { id: 'show-edit-undone' })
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
      reread: rereadOf(projectId),
      compare: () => ledger.compare(pending, stackListOf(projectId)),
      unfit: () => ledger.unfit(pending, stackListOf(projectId)),
      repeatable: () => ledger.repeatable(pending),
    }
    editOf.set(save as QueuedSave<unknown>, pending)
    saveQueue.add(save, true)
  })
  noteSentValues(projectId, edit, saving)
  if (edit.op !== 'cue') noteSentNumbers(projectId, stacks, saving)
  return saving
}

/**
 * [sendShowEdit] for each of [edits], one gesture over several cues: refused whole where it starts in a
 * pause, and taken whole where it does not, though its own length may bring one on.
 */
export function sendShowEdits<E extends ShowEdit>(projectId: number, edits: readonly E[], { held = false }: Pick<SendOptions, 'held'> = {}): Promise<ShowEditSaved<E>[]> {
  if (edits.length === 0) return Promise.resolve([])
  if (saveQueue.getSnapshot().paused && !held) return sendShowEdit(projectId, edits[0]).then((saved) => [saved])
  return Promise.all(edits.map((edit) => sendShowEdit(projectId, edit, { held: true })))
}

/** The desk's ids for what [edit] made, from its answer. */
function madeBy(edit: ShowEdit, saved: ShowEditAnswer | null): Partial<ShowEditIds> {
  if (saved?.answer == null) return {}
  switch (edit.op) {
    case 'addMarker':
      return { entry: (saved.answer as AnswerOf<typeof edit>).entryId }
    case 'duplicateCue': {
      const { cueId, entryId } = saved.answer as AnswerOf<typeof edit>
      return { cue: cueId, entry: entryId ?? undefined }
    }
    case 'addCue':
      return { entry: (saved.answer as AnswerOf<typeof edit>).cues.at(-1)?.entryId }
    case 'createStack':
      return { stack: (saved.answer as AnswerOf<typeof edit>).id }
    default:
      return {}
  }
}

const SENT_AS = { name: 'name', fadeDurationMs: 'fade', fadeCurve: 'curve', notes: 'notes' } as const

/** A cue editor open on the same cue shows what was sent here, as this shows what is sent there. */
function noteSentValues(projectId: number, edit: ShowEdit, saving: Promise<unknown>): void {
  // The promise is its caller's to catch; these copies of it are nobody's.
  if (edit.op === 'cue' && !isUnsavedId(edit.cueId)) {
    for (const [field, name] of Object.entries(SENT_AS)) {
      if (field in edit.patch) sentValues.send(cueField(projectId, edit.cueId, name), edit.patch[field as keyof typeof SENT_AS], saving)
    }
  }
  if (edit.op === 'entry' && !isUnsavedId(edit.entryId)) {
    const { autoAdvance, autoAdvanceDelayMs } = edit.patch
    if (autoAdvance !== undefined) sentValues.send(entryField(projectId, edit.entryId, 'follow'), autoAdvance ? (autoAdvanceDelayMs ?? 0) : null, saving)
  }
}

/** Every place whose number an edit moves, auto numbers among them, over the list as it [was] drawn: an open editor shows what its row does. */
function noteSentNumbers(projectId: number, was: readonly CueStack[], saving: Promise<unknown>): void {
  const before = numbersOf(was)
  for (const [entryId, number] of numbersOf(showLedger(projectId).view(stackListOf(projectId) ?? []).stacks)) {
    if (isUnsavedId(entryId) || before.get(entryId) === number) continue
    sentValues.send(entryField(projectId, entryId, 'number'), number, saving, () => numbersOf(stackListOf(projectId) ?? []).get(entryId))
  }
}

const numbersOf = (stacks: readonly CueStack[]): Map<number, string | null> =>
  new Map(stacks.flatMap((s) => s.cues.filter(isCueRow).map((c) => [c.entryId, c.cueNumber ?? null] as const)))
