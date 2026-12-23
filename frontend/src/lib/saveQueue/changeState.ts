import type { ChangeState, QueuedSave } from './saveQueue'

type ChangeStateSource = (projectId: number, id: string, ageMs: number, signal: AbortSignal) => Promise<ChangeState>

let source: ChangeStateSource = () => Promise.reject(new Error('No desk to ask'))

/** `store/saves.ts` supplies it: the queue's callers sit below the store as often as above it. */
export function setChangeStateSource(next: ChangeStateSource): void {
  source = next
}

/** A change's `stateOf` in one project. */
export function changeStateIn(projectId: number): QueuedSave<unknown>['stateOf'] {
  return (id, ageMs, signal) => source(projectId, id, ageMs, signal)
}
