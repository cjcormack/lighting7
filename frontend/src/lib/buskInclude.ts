import { useSyncExternalStore } from 'react'
import { createSyncStore, sessionStorageArea } from './syncStore'

/**
 * The busk view's **Include key** (lighting7 hall-notes D9), this window's own: one press arms it for
 * the next pad press the desk accepts; a second press within {@link DOUBLE_PRESS_MS} latches it until
 * pressed again. Armed, a pad press loads the pad into the programmer (`include: true`, D8) rather
 * than holding it. Only a latch survives a reload. A bound controller's key is the desk's own
 * (`armInclude`) and never reads this.
 */
export type BuskIncludeMode = 'off' | 'armed' | 'latched'

/** A second press this soon after arming latches. */
export const DOUBLE_PRESS_MS = 400

const includeStore = createSyncStore<BuskIncludeMode>({
  key: 'busk.include',
  fallback: 'off',
  parse: (parsed) => (parsed === 'latched' ? 'latched' : 'off'),
  storage: sessionStorageArea,
})

let armedAt = Number.NEGATIVE_INFINITY

export function useBuskInclude(): BuskIncludeMode {
  return useSyncExternalStore(includeStore.subscribe, includeStore.getSnapshot, includeStore.getServerSnapshot)
}

/** The Include key pressed at [now]: arm, latch on a double press, or disarm. */
export function pressIncludeKey(now: number = Date.now()): BuskIncludeMode {
  const mode = includeStore.getSnapshot()
  const next: BuskIncludeMode =
    mode === 'off' ? 'armed' : mode === 'armed' && now - armedAt <= DOUBLE_PRESS_MS ? 'latched' : 'off'
  if (next === 'armed') armedAt = now
  includeStore.set(next)
  return next
}

/** Whether a pad pressed now is an Include. Reads only: {@link spendIncludeArm} once the desk accepts it. */
export function includeArmed(): boolean {
  return includeStore.getSnapshot() !== 'off'
}

/** An Include press was accepted: a one-shot arm is spent, a latch stays. */
export function spendIncludeArm(): void {
  if (includeStore.getSnapshot() === 'armed') includeStore.set('off')
}

/** Test seam. */
export function resetBuskInclude(): void {
  includeStore.reset()
  armedAt = Number.NEGATIVE_INFINITY
}
