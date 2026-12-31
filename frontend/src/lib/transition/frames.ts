import type { LiveScenery } from '@/api/sceneryApi'
import type { TransitionFrames } from '@/api/transitionApi'
import { previewScenery, sceneryAt } from '@/lib/scenery'

/** The stage at each moment of a transition, as the desk's frames hold it. */

const levels = new WeakMap<TransitionFrames, Uint8Array>()

function levelsOf(frames: TransitionFrames): Uint8Array {
  let bytes = levels.get(frames)
  if (bytes == null) {
    bytes = Uint8Array.from(atob(frames.levels), (c) => c.charCodeAt(0))
    levels.set(frames, bytes)
  }
  return bytes
}

/** The frame nearest [atMs] after the GO. */
export function frameAt({ lengthMs, frameCount }: TransitionFrames, atMs: number): number {
  if (lengthMs <= 0) return frameCount - 1
  return Math.round(Math.min(Math.max(atMs / lengthMs, 0), 1) * (frameCount - 1))
}

/** Every channel the two cues set, at [frame]. */
export function channelsAt(frames: TransitionFrames, frame: number): { universe: number; channel: number; value: number }[] {
  const bytes = levelsOf(frames)
  const start = frame * frames.moving.length
  return [...frames.still, ...frames.moving.map((channel, i) => ({ ...channel, value: bytes[start + i] }))]
}

/** Each piece held where it is [atMs] after the GO; null where the transition has none. */
export function sceneryHeldAt(frames: TransitionFrames, projectId: number | null, atMs: number): LiveScenery | null {
  if (frames.scenery.length === 0) return null
  const moving = previewScenery(frames.scenery, projectId, 0)
  const entries = Object.fromEntries(
    Object.entries(moving.entries).map(([uuid, entry]) => {
      const state = sceneryAt(entry, atMs)
      return [uuid, { ...entry, state, from: state, durationMs: 0 }]
    }),
  )
  return { projectId, entries }
}
