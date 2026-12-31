import { useState } from 'react'
import type { Cue, TransitionLane } from '@/api/cuesApi'
import type { TransitionEditOp, TransitionLaneEdit, TransitionShape } from '@/api/stackTimelineApi'
import { useSentValue, cueField } from '@/hooks/useSentValue'
import { secondsOf } from '@/lib/transition/transition'
import { withEdits, withoutLanes, type LaneName } from '@/lib/transition/edit'
import type { TimelineEditAnswer } from '@/store/cueStacks'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { gestureOf, savedCue, type CueSaved } from './queuedCueSave'
import { useTransitionSave } from './useTransitionSave'

const NO_LANES: readonly TransitionLane[] = []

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
  /** Puts a ready-made shape's lanes in place of the cue's; its [label] names it in a refusal. */
  shape: (shape: TransitionShape, label: string) => void
  /** A shape is waiting for the desk, which works its lanes out. */
  shaping: boolean
  clearAll: () => void
}

/** The write door of a cue's transition, through the window's save queue: one request a gesture. */
export function useTransitionEdits(projectId: number, stackId: number, cue: Cue): TransitionEdits {
  const { value: lanes, last, sent } = useSentValue<readonly TransitionLane[]>(cueField(projectId, cue.id, 'transition'), cue.transition ?? NO_LANES, cue.writesHeld)
  const [stretches, setStretches] = useState(0)
  const [shapes, setShapes] = useState(0)
  const saved = savedCue(projectId, cue)

  const send = useTransitionSave(projectId, stackId)
  const save = (what: string, ops: TransitionEditOp[], options?: Parameters<typeof send>[3]) => send(saved, what, ops, options)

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
    shape: (shape, label) => {
      setShapes((n) => n + 1)
      save(label.toLowerCase(), [{ op: 'transitionShape', cueId: cue.id, shape }])
        .catch(ignoreReportedError)
        .finally(() => setShapes((n) => n - 1))
    },
    shaping: shapes > 0,
    clearAll: () => {
      if (last().length > 0) write([], save('every lane', [{ op: 'transitionClear', cueId: cue.id }]))
    },
  }
}
