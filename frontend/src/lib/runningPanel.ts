import { useSyncExternalStore } from 'react'

/**
 * What the *Running* overview panel and the busk view tell each other, per window and in memory:
 * whether `Layout` can draw the panel here at all (not while chromeless), whether the busk view is
 * drawing a Running bank (the panel then stays shut there, so the cards are drawn once), and a
 * request to open the panel at a stack's card, which a cue pad's *in Chase A* line makes when its
 * page has neither a card for the stack nor the stack's own pad.
 *
 * None is a preference or the desk's. A request is made only while the panel can answer it, is
 * dropped once it cannot, and lapses after [RUNNING_REVEAL_MS] if the card never appears.
 */

export interface RunningRevealRequest {
  stackId: number
  /** Distinguishes two requests for one stack, so the second scrolls again. */
  seq: number
}

/** How long a request waits for its card to render before it lapses, ms. */
export const RUNNING_REVEAL_MS = 2000

let panelDrawable = true
let showsRunningBank = false
let reveal: RunningRevealRequest | null = null
let revealTimer: ReturnType<typeof setTimeout> | null = null
let seq = 0
const listeners = new Set<() => void>()

function notify() {
  for (const listener of listeners) listener()
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

function setReveal(next: RunningRevealRequest | null) {
  if (revealTimer != null) clearTimeout(revealTimer)
  revealTimer = null
  reveal = next
  if (next != null) revealTimer = setTimeout(() => setReveal(null), RUNNING_REVEAL_MS)
  notify()
}

function canReveal(): boolean {
  return panelDrawable && !showsRunningBank
}

/** `Layout` says whether this window draws the overview panels right now. */
export function setRunningPanelDrawable(drawable: boolean): void {
  if (drawable === panelDrawable) return
  panelDrawable = drawable
  if (!canReveal() && reveal != null) setReveal(null)
  else notify()
}

export function useRunningPanelDrawable(): boolean {
  return useSyncExternalStore(subscribe, () => panelDrawable, () => true)
}

/** The busk view says whether it draws a Running bank right now. */
export function setBuskShowsRunningBank(shows: boolean): void {
  if (shows === showsRunningBank) return
  showsRunningBank = shows
  if (!canReveal() && reveal != null) setReveal(null)
  else notify()
}

export function useBuskShowsRunningBank(): boolean {
  return useSyncExternalStore(subscribe, () => showsRunningBank, () => false)
}

/**
 * Open the Running overview panel and scroll it to [stackId]'s card. False, asking nothing, while
 * the panel cannot be drawn or the busk view's Running bank keeps it shut.
 */
export function requestRunningReveal(stackId: number): boolean {
  if (!canReveal()) return false
  seq += 1
  setReveal({ stackId, seq })
  return true
}

export function useRunningRevealRequest(): RunningRevealRequest | null {
  return useSyncExternalStore(subscribe, () => reveal, () => null)
}

/** The panel has scrolled to [request]'s card; a newer request is left standing. */
export function spendRunningReveal(request: RunningRevealRequest): void {
  if (reveal?.seq !== request.seq) return
  setReveal(null)
}

/** Test seam. */
export function resetRunningPanel(): void {
  panelDrawable = true
  showsRunningBank = false
  setReveal(null)
}
