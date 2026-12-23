import { useCallback, useEffect, useLayoutEffect, useRef } from 'react'
import { recordEditDrawn, type EditView } from '../lib/sentryMetrics'

/** A result not drawn by then is dropped, so a later edit to the same record cannot answer for it. */
export const EDIT_DRAWN_LIMIT_MS = 30_000

/** Whether what is drawn now shows the edit, given what was drawn when it was made. */
export type DrawnTest<T> = (shown: T, before: T) => boolean

interface Gesture<T> {
  startedAt: number
  before: T
  /** One per record the gesture edits; it is drawn once every one is. */
  tests: Set<DrawnTest<T>>
}

/** When the input event being handled happened, so time it spent queued counts; now, outside one. */
function gestureStart(): number {
  const now = performance.now()
  const at = window.event?.timeStamp
  return at != null && at > 0 && at <= now ? at : now
}

function afterPaint(run: () => void): void {
  requestAnimationFrame(() => setTimeout(run, 0))
}

/**
 * Times each edit from its gesture to the frame that shows its result, as the `edit.drawn` metric.
 * [shown] is the data the view draws from; the caller says what the edit changes in it, so the
 * timing holds however the change arrives — a re-read, an answer, or drawn ahead of the desk.
 *
 * The answered function starts one: edits begun under a single input event are one gesture. It
 * answers a function that forgets that edit, for one the desk refused or that changed nothing.
 */
export function useEditDrawn<T>(view: EditView, shown: T): (test: DrawnTest<T>) => () => void {
  const waiting = useRef<Gesture<T>[]>([])
  const latest = useRef(shown)

  useLayoutEffect(() => {
    latest.current = shown
    if (waiting.current.length === 0) return
    const now = performance.now()
    const drawn: Gesture<T>[] = []
    waiting.current = waiting.current.filter((gesture) => {
      if (now - gesture.startedAt > EDIT_DRAWN_LIMIT_MS) return false
      for (const test of gesture.tests) if (test(shown, gesture.before)) gesture.tests.delete(test)
      if (gesture.tests.size > 0) return true
      drawn.push(gesture)
      return false
    })
    // A hidden page paints nothing until it is shown again.
    if (drawn.length === 0 || document.visibilityState !== 'visible') return
    afterPaint(() => {
      const painted = performance.now()
      for (const gesture of drawn) recordEditDrawn(view, painted - gesture.startedAt)
    })
  }, [shown, view])

  useEffect(
    () => () => {
      waiting.current = []
    },
    [],
  )

  return useCallback((test: DrawnTest<T>) => {
    const startedAt = gestureStart()
    let gesture = waiting.current.find((g) => g.startedAt === startedAt)
    if (gesture == null) {
      gesture = { startedAt, before: latest.current, tests: new Set() }
      waiting.current.push(gesture)
    }
    const { tests } = gesture
    tests.add(test)
    return () => {
      tests.delete(test)
      // Nothing left to wait for, and nothing drawn: not a sample.
      if (tests.size === 0) waiting.current = waiting.current.filter((g) => g.tests !== tests)
    }
  }, [])
}
