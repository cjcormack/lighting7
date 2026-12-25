import type { CueStack } from '@/api/cueStacksApi'
import { sayNotSavedYet } from '@/components/saves/notSaved'

/** Whether [stack], as the desk has it, holds [entryId]: a cue moved or made here may be drawn in one that does not yet. */
export const deskHolds = (stack: CueStack | null | undefined, entryId: number): boolean =>
  stack?.cues.some((c) => c.entryId === entryId) ?? false

/**
 * The one check before a drawn row acts on the show (`docs/ui-saving.md`): an edit the desk has not saved
 * must not decide what plays. Says *Not saved yet* and answers true where [stack] does not hold [entryId].
 */
export function refuseUnsavedPlace(stack: CueStack | null | undefined, entryId: number): boolean {
  if (deskHolds(stack, entryId)) return false
  sayNotSavedYet()
  return true
}
