import { useSyncExternalStore } from 'react'

/**
 * One 1 s tick for the whole window, on the second's boundary, running only while something reads
 * it: four mounted live views share it rather than run four timers.
 */
const listeners = new Set<() => void>()
let timer: ReturnType<typeof setTimeout> | null = null
let second = Math.floor(Date.now() / 1000)

function schedule() {
  const now = Date.now()
  timer = setTimeout(() => {
    second = Math.floor(Date.now() / 1000)
    listeners.forEach((fn) => fn())
    schedule()
  }, 1000 - (now % 1000))
}

function subscribe(fn: () => void): () => void {
  listeners.add(fn)
  if (timer == null) {
    second = Math.floor(Date.now() / 1000)
    schedule()
  }
  return () => {
    listeners.delete(fn)
    if (listeners.size === 0 && timer != null) {
      clearTimeout(timer)
      timer = null
    }
  }
}

const getSecond = () => second

/** How many ticks are running: 0 or 1, for the tests. */
export function runningTickers(): number {
  return timer == null ? 0 : 1
}

/** This browser's time in ms, refreshed once a second. */
export function useSecondTick(): number {
  return useSyncExternalStore(subscribe, getSecond) * 1000
}

const subscribeNothing = () => () => {}

/** [useSecondTick] while [active]; otherwise no timer runs for this reader and the time stands. */
export function useSecondTickWhile(active: boolean): number {
  return useSyncExternalStore(active ? subscribe : subscribeNothing, getSecond) * 1000
}
