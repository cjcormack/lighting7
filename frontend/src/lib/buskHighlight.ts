import { useSyncExternalStore } from 'react'

/**
 * What this window's busk page is pointing at: a short-lived ring on the stack pads a Running
 * bank's *N on this page* names, or on the stack pad a cue pad's *in Chase A* line sends the operator
 * to, or on the page's running cards when the line finds no card there. Per window and in memory: it
 * is a gesture's answer, not a fact anyone else reads.
 *
 * Each call is a new generation, so a host keys its ring on it and a second tap flashes again.
 */

/** How long a highlight stays on, ms. */
export const STACK_PAD_HIGHLIGHT_MS = 1600

interface Highlight {
  stackIds: ReadonlySet<number>
  runningCards: boolean
  generation: number
}

const NONE: ReadonlySet<number> = new Set()
let highlight: Highlight = { stackIds: NONE, runningCards: false, generation: 0 }
let timer: ReturnType<typeof setTimeout> | null = null
const listeners = new Set<() => void>()

function publish(stackIds: ReadonlySet<number>, runningCards: boolean) {
  highlight = { stackIds, runningCards, generation: highlight.generation + 1 }
  for (const listener of listeners) listener()
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

function flash(stackIds: ReadonlySet<number>, runningCards: boolean) {
  if (timer != null) clearTimeout(timer)
  publish(stackIds, runningCards)
  timer = setTimeout(() => {
    timer = null
    publish(NONE, false)
  }, STACK_PAD_HIGHLIGHT_MS)
}

/** Ring these stacks' pads for [STACK_PAD_HIGHLIGHT_MS], replacing any highlight already on. */
export function highlightStackPads(stackIds: Iterable<number>): void {
  flash(new Set(stackIds), false)
}

/** Ring the page's Running bank, or the strip drawn in its place, the same way. */
export function highlightRunningCards(): void {
  flash(NONE, true)
}

/** The generation of the ring on [stackId]'s pads, or null while they have none. */
export function useStackPadHighlight(stackId: number | null | undefined): number | null {
  return useSyncExternalStore(
    subscribe,
    () => (stackId != null && highlight.stackIds.has(stackId) ? highlight.generation : null),
    () => null,
  )
}

/** The generation of the ring on the page's running cards, or null while they have none. */
export function useRunningCardsHighlight(): number | null {
  return useSyncExternalStore(
    subscribe,
    () => (highlight.runningCards ? highlight.generation : null),
    () => null,
  )
}

/** Test seam: no highlight and no pending timer. */
export function resetStackPadHighlight(): void {
  if (timer != null) clearTimeout(timer)
  timer = null
  publish(NONE, false)
}
