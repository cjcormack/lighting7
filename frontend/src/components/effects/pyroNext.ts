import { isCueRow, type CueStack } from '@/api/cueStacksApi'
import type { Cue } from '@/api/cuesApi'
import { liveCueIndex } from '@/components/busking/stackPad'

/** The first cue ahead with an event: the Pyro panel's *Next* line. */
export interface NextPyroCue {
  cueId: number
  /** `Q14 Finale`. */
  label: string
  stackName: string
  /** How many single-tube events the cue fires on GO into it. */
  events: number
  /** Whether the cue also fires all loaded tubes. */
  allLoaded: boolean
}

/**
 * The nearest cue ahead of a running stack's live cue that has an event: what the arm is
 * for. Counted in entries from each stack's live entry, wrapping only where the stack loops; the nearer
 * wins, and of two as near the earlier stack in the show order. Null when no running stack has one
 * ahead, or before the lists have answered.
 */
export function nextPyroCue(stacks: readonly CueStack[] | undefined, cues: readonly Cue[] | undefined): NextPyroCue | null {
  if (stacks == null || cues == null) return null
  const eventsOf = new Map(cues.map((c) => [c.id, c.events ?? []]))
  let best: { distance: number; sortOrder: number; next: NextPyroCue } | null = null
  for (const stack of stacks) {
    if (stack.type !== 'STACK') continue
    const live = liveCueIndex(stack)
    if (live < 0) continue
    const rows = stack.cues.filter(isCueRow)
    const ahead = stack.loop ? rows.length - 1 : rows.length - 1 - live
    for (let step = 1; step <= ahead; step++) {
      const row = rows[(live + step) % rows.length]
      const events = eventsOf.get(row.id) ?? []
      if (events.length === 0) continue
      const allLoaded = events.some((e) => e.all)
      if (best == null || step < best.distance || (step === best.distance && stack.sortOrder < best.sortOrder)) {
        best = { distance: step, sortOrder: stack.sortOrder, next: { cueId: row.id, label: row.cueNumber ? `Q${row.cueNumber} ${row.name}` : row.name, stackName: stack.name, events: events.length - (allLoaded ? 1 : 0), allLoaded } }
      }
      break
    }
  }
  return best?.next ?? null
}

/** What the *Next* line says the cue fires: `2 tubes`, `all loaded tubes`, `all loaded tubes and 1 tube`. */
export function pyroNextFires(next: NextPyroCue): string {
  const tubes = next.events === 1 ? '1 tube' : `${next.events} tubes`
  if (!next.allLoaded) return tubes
  return next.events === 0 ? 'all loaded tubes' : `all loaded tubes and ${tubes}`
}
