import type { CheckReason, CheckState } from '@/api/checkWsApi'
import type { FixturePatch } from '@/api/patchApi'

/**
 * What the phone's Check view and the desk's chip say about the desk's check (phone-views plan §4).
 * The order is the desk's; this only names it. The card is `lib/checkCard.ts`, which reads the
 * rigging's pose and so stays off the app header's path.
 */

/** The level as the strip shows it, a percentage of 0–255. */
export function checkLevelPercent(level: number): number {
  return Math.round((Math.max(0, Math.min(255, level)) / 255) * 100)
}

export const CHECK_REASON_LABEL: Record<CheckReason, string> = {
  PARKED: 'Parked: a channel it needs is parked',
  BLIND: 'Blind: the programmer is hidden from the stage',
}

/** The fixture up by name, else its key; null when nothing is up. */
export function checkFixtureName(check: Pick<CheckState, 'current'>, patches: readonly FixturePatch[] | undefined): string | null {
  if (check.current == null) return null
  return patches?.find((p) => p.key === check.current)?.displayName ?? check.current
}
