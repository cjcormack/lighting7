import { useState } from 'react'
import type { Cue, TransitionLane } from '@/api/cuesApi'
import type { TimelineEditRefusal, TransitionEditOp, TransitionLaneEdit } from '@/api/stackTimelineApi'
import { useSentValue, cueField } from '@/hooks/useSentValue'
import { formatError } from '@/lib/formatError'
import { sendOutcome } from '@/lib/saveQueue'
import { ownChanges } from '@/lib/saveQueue/ownChanges'
import { secondsOf } from '@/lib/transition/transition'
import { withEdits, withoutLanes, type LaneName } from '@/lib/transition/edit'
import { useEditCueStackTimelineMutation, type TimelineEditAnswer } from '@/store/cueStacks'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { landStackCues, openCuesOf } from '@/store/stackCues'
import { gestureOf, queueCueSave, savedCue, type CueSaved } from './queuedCueSave'

const NO_LANES: readonly TransitionLane[] = []

const editRefusal = (error: unknown): string => {
  const problems = (error as { data?: Partial<TimelineEditRefusal> } | null)?.data?.problems
  return problems?.length ? problems.map((p) => p.message).join('; ') : formatError(error)
}

export interface TransitionEdits {
  /** The cue's lanes, with every edit not saved yet. */
  lanes: readonly TransitionLane[]
  /** Writes [edits], [what] naming them in a refusal. Edits of one [series] close together are one gesture. */
  set: (what: string, edits: readonly TransitionLaneEdit[], how?: { series?: string; typed?: boolean }) => void
  /** Takes lanes away, so each is timed as the wider lane or the cue is. */
  clear: (what: string, cleared: readonly LaneName[]) => void
  /** Scales the whole transition from [fromEntryId], or the entry above, to take [toMs]. */
  stretch: (toMs: number, fromEntryId: number | null) => void
  /** A stretch is waiting for the desk, which alone knows how long the transition is. */
  stretching: boolean
}

/** The write door of a cue's transition, through the window's save queue: one request a gesture. */
export function useTransitionEdits(projectId: number, stackId: number, cue: Cue): TransitionEdits {
  const [edit] = useEditCueStackTimelineMutation()
  const { value: lanes, last, sent } = useSentValue<readonly TransitionLane[]>(cueField(projectId, cue.id, 'transition'), cue.transition ?? NO_LANES, cue.writesHeld)
  const [stretches, setStretches] = useState(0)
  const saved = savedCue(projectId, cue)

  const save = (what: string, ops: TransitionEditOp[], { gesture = true, partOf, repeatable }: { gesture?: boolean; partOf?: string; repeatable?: () => boolean } = {}) =>
    queueCueSave<TimelineEditAnswer>(saved, {
      what,
      gesture,
      partOf,
      repeatable,
      endpoints: ['editCueStackTimeline'],
      send: async (changeId, signal) => {
        ownChanges.awaits(changeId)
        const outcome = await sendOutcome(edit({ projectId, stackId, ops, open: openCuesOf([cue.id]), changeId, gesture: partOf }), signal, editRefusal)
        const answer = outcome.kind === 'saved' ? outcome.answer : null
        if (answer?.after != null) {
          const { after, revision, writesHeld, changed } = answer
          landStackCues(projectId, stackId, { ...after, revision, writesHeld }, { changed })
        }
        ownChanges.settled(changeId, answer?.after != null)
        return outcome
      },
    })

  const write = (next: TransitionLane[], saving: Promise<CueSaved<TimelineEditAnswer>>) => {
    sent(next, saving, ({ answer }) => answer?.after?.cues?.find((c) => c.cue.id === cue.id)?.cue.transition)
    saving.catch(ignoreReportedError)
  }

  return {
    lanes,
    set: (what, edits, { series, typed = false } = {}) => {
      if (edits.length === 0) return
      const partOf = series == null ? undefined : gestureOf(saved, `transition|${series}`)
      write(withEdits(last(), edits), save(what, [{ op: 'transitionSet', cueId: cue.id, lanes: [...edits] }], { gesture: !typed, partOf }))
    },
    clear: (what, cleared) => {
      if (cleared.length === 0) return
      const ops = cleared.map(({ kind, target }): TransitionEditOp => ({ op: 'transitionClear', cueId: cue.id, kind, ...(target == null ? {} : { target }) }))
      write(withoutLanes(last(), cleared), save(what, ops))
    },
    stretch: (toMs, fromEntryId) => {
      setStretches((n) => n + 1)
      const op: TransitionEditOp = { op: 'transitionStretch', cueId: cue.id, toMs, entryId: cue.entryId ?? undefined, fromEntryId: fromEntryId ?? undefined }
      save(`transition to ${secondsOf(toMs)}`, [op], { repeatable: () => false })
        .catch(ignoreReportedError)
        .finally(() => setStretches((n) => n - 1))
    },
    stretching: stretches > 0,
  }
}
