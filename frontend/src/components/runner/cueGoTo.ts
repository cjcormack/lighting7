import { createContext, useCallback, useContext } from 'react'
import { cueArmLabel } from '@/components/cues/CueRowParts'
import type { CueStack } from '@/api/cueStacksApi'
import { isInRunningOrder } from '@/lib/runningOrder'

/**
 * Reaching a cue in a running-order stack that is not the playhead while the show runs: its standby
 * action is *Next: Act 2 Q8*, and its menu has *Go to this cue now*. The page that owns the
 * transport provides it (`useCueGoTo`); a row reads it, so the cards, the cue sheet, the Timeline,
 * the phone runner and the Prompt Book's rail offer the same two actions without each being handed
 * them.
 */
export interface CueGoTo {
  /** Whether a row of [stackId] is reached this way: a stack in the running order, off a running playhead. */
  reaches: (stackId: number | null | undefined) => boolean
  /** The row's standby label — `Next: Act 2 Q8`. */
  nextLabel: (stackId: number, cue: { cueNumber?: string | null; name: string }) => string
  /** Move the playhead to [stackId] with [entryId] armed; asks first when a cue is live. */
  next: (stackId: number, entryId: number) => void
  /** Move the playhead to [stackId] and fire [entryId]; asks first when a cue is live. */
  goNow: (stackId: number, entryId: number) => void
}

/**
 * The running-order stack with a cue on stage, [exceptId] aside: the playhead's when it is live, else
 * one the playhead left on stage until its next GO.
 */
export function stackOnStage(
  stacks: CueStack[] | undefined,
  activeStackId: number | null,
  exceptId?: number | null,
): CueStack | null {
  const live = (stacks ?? []).filter((s) => s.id !== exceptId && isInRunningOrder(s) && s.activeCueId != null)
  return live.find((s) => s.id === activeStackId) ?? live[0] ?? null
}

export const CueGoToContext = createContext<CueGoTo | null>(null)

export function useCueGoToContext(): CueGoTo | null {
  return useContext(CueGoToContext)
}

/** A row's arm label: *Next: Act 2 Q8* off the playhead, else *Arm Q8 as the next GO*. */
export function useCueArmLabel(stackId: number): (cue: { cueNumber?: string | null; name: string }) => string {
  const goTo = useCueGoToContext()
  return useCallback(
    (cue) => (goTo?.reaches(stackId) ? goTo.nextLabel(stackId, cue) : cueArmLabel(cue)),
    [goTo, stackId],
  )
}
