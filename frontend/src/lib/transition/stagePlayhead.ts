import type { TransitionFrames } from '@/api/transitionApi'

/**
 * Where an open Transition tab's playhead stands, for this window's Stage view to draw while it shows that
 * cue. Outside React's state: a playhead moves sixty times a second.
 */
export interface StagePlayhead {
  entryId: number
  frames: TransitionFrames
  atMs: number
}

let current: { by: object; playhead: StagePlayhead } | null = null
const listeners = new Set<() => void>()

function put(next: typeof current) {
  current = next
  for (const listener of listeners) listener()
}

/** The last tab to move its playhead is the one drawn. */
export function putStagePlayhead(by: object, playhead: StagePlayhead): void {
  put({ by, playhead })
}

/** Lets go of the stage, unless another tab has it since. */
export function dropStagePlayhead(by: object): void {
  if (current?.by === by) put(null)
}

/** The playhead over [entryId]'s transition; null where no tab has one. */
export function stagePlayheadOver(entryId: number | null): StagePlayhead | null {
  return entryId != null && current?.playhead.entryId === entryId ? current.playhead : null
}

export function subscribeStagePlayhead(fn: () => void): () => void {
  listeners.add(fn)
  return () => {
    listeners.delete(fn)
  }
}
