import type { CheckOrder, CheckReason, CheckState } from '@/api/checkWsApi'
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
  VENUE_HOLD: 'Held: the show is behind its venue, so the desk sends nothing',
  RIG_SAFE: 'Rig safe: the blackout from Make rig safe holds',
  BLACKOUT: 'Blackout is on: nothing reaches the stage',
  GRAND_MASTER: 'Grand master at 0: nothing reaches the stage',
  BLIND: 'Blind: the programmer is hidden from the stage',
  PARKED: 'Parked: a channel it needs is parked',
}

export const CHECK_ORDER_LABEL: Record<CheckOrder, string> = {
  BAR: 'By bar',
  ADDRESS: 'By address',
  GROUP: 'A group',
  SELECTION: 'Selection',
}

export interface CheckTally {
  /** The list's length. */
  total: number
  /** How far along the list the check is: the place of the fixture up, 0 before the first step. */
  seen: number
  /** How many fixtures in the list are marked OK. */
  ok: number
}

export function checkTally(check: Pick<CheckState, 'list' | 'current' | 'marks'>): CheckTally {
  return {
    total: check.list.length,
    seen: check.current != null ? check.list.indexOf(check.current) + 1 : 0,
    ok: check.list.filter((key) => check.marks[key] === 'OK').length,
  }
}

/** The tally under Check's header: "14 of 58 · 12 OK", or the list's length before the first step. */
export function checkTallyLine(tally: CheckTally): string {
  const where = tally.seen > 0 ? `${tally.seen} of ${tally.total}` : `${tally.total} ${tally.total === 1 ? 'fixture' : 'fixtures'}`
  return `${where} · ${tally.ok} OK`
}

/** The fixture up by name, else its key; null when nothing is up. */
export function checkFixtureName(check: Pick<CheckState, 'current'>, patches: readonly FixturePatch[] | undefined): string | null {
  if (check.current == null) return null
  return patches?.find((p) => p.key === check.current)?.displayName ?? check.current
}
