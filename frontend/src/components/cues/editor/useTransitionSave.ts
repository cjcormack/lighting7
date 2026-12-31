import type { TimelineEditRefusal, TransitionEditOp } from '@/api/stackTimelineApi'
import { formatError } from '@/lib/formatError'
import { sendOutcome } from '@/lib/saveQueue'
import { ownChanges } from '@/lib/saveQueue/ownChanges'
import { editedCues } from '@/lib/stackTimeline/edits'
import { useEditCueStackTimelineMutation, type TimelineEditAnswer } from '@/store/cueStacks'
import { landStackCues, openCuesOf } from '@/store/stackCues'
import { queueCueSave, type CueSaved, type SavedCue } from './queuedCueSave'

const editRefusal = (error: unknown): string => {
  const problems = (error as { data?: Partial<TimelineEditRefusal> } | null)?.data?.problems
  return problems?.length ? problems.map((p) => p.message).join('; ') : formatError(error)
}

interface TransitionSaveOptions {
  gesture?: boolean
  partOf?: string
  repeatable?: () => boolean
}

/** Sends edits of cues' transitions through the window's save queue, one request a call, and lands what the desk answers. */
export function useTransitionSave(projectId: number, stackId: number) {
  const [edit] = useEditCueStackTimelineMutation()
  return (saved: SavedCue, what: string, ops: TransitionEditOp[], { gesture = true, partOf, repeatable }: TransitionSaveOptions = {}): Promise<CueSaved<TimelineEditAnswer>> =>
    queueCueSave<TimelineEditAnswer>(saved, {
      what,
      gesture,
      partOf,
      repeatable,
      endpoints: ['editCueStackTimeline'],
      send: async (changeId, signal) => {
        ownChanges.awaits(changeId)
        const outcome = await sendOutcome(edit({ projectId, stackId, ops, open: openCuesOf(editedCues(ops)), changeId, gesture: partOf }), signal, editRefusal)
        const answer = outcome.kind === 'saved' ? outcome.answer : null
        if (answer?.after != null) {
          const { after, revision, writesHeld, changed } = answer
          landStackCues(projectId, stackId, { ...after, revision, writesHeld }, { changed })
        }
        ownChanges.settled(changeId, answer?.after != null)
        return outcome
      },
    })
}
