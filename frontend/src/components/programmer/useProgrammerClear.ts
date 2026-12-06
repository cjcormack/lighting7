import { toast } from 'sonner'
import { awaitHistoryStep } from '@/store/history'
import { programmerClearAll } from '@/store/programmer'
import { useProgrammerUndo } from './ProgrammerUndoRedo'

/** One Clear toast at a time: a second Clear replaces the first's Undo. */
const CLEAR_TOAST_ID = 'programmer-cleared'

/**
 * The programmer's Clear over [fadeMs], for the action bar and Phone home: no confirmation, since it is
 * a step undo takes back, and a toast whose Undo names the Clear's own step once the history has it,
 * so it undoes the Clear however many steps come after (undo plan §4.3).
 */
export function useProgrammerClear(projectId: number): (fadeMs: number) => void {
  const { revision, undo } = useProgrammerUndo(projectId)
  return (fadeMs) => {
    const step = awaitHistoryStep(revision, 'Clear')
    programmerClearAll(fadeMs)
    void step.then((id) => {
      if (id == null) return
      toast('Programmer cleared', { id: CLEAR_TOAST_ID, action: { label: 'Undo', onClick: () => undo(id) } })
    })
  }
}
