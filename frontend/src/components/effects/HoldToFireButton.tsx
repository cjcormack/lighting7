import { useCallback, useEffect, useRef, useState } from 'react'
import { cn } from '@/lib/utils'

/** How long a fire button must be held before it fires. Long enough that a brush is not a fire. */
export const HOLD_TO_FIRE_MS = 700

/** The desk's cap on a held fire (`EffectsService.FireTiming.DEFAULT.maxHold`): past it the fire has ended. */
export const DESK_MAX_HOLD_MS = 10_000

/** A press that has fired: the hold id once the desk answers with one, and whether it has been let go. */
interface Press {
  holdId: number | null
  released: boolean
}

/**
 * A button that fires only when held for [HOLD_TO_FIRE_MS], filling as it is held; releasing early,
 * or the pointer leaving, cancels. Keyboard: Space/Enter held does the same.
 *
 * **Held past the fire, it keeps the fire open.** [onFire] may resolve to the desk's hold id; letting
 * go — or the button losing focus, going away or being disabled — hands it to [onRelease]. A release
 * before the answer arrives is sent when it does. The desk caps a held fire, so a release that never
 * comes ends it anyway. A second press while one holds a fire is ignored.
 */
export function HoldToFireButton({
  label,
  disabled,
  armed,
  onFire,
  onRelease,
}: {
  label: string
  disabled: boolean
  /** Draws the red, live border. */
  armed: boolean
  onFire: () => Promise<number | null | undefined> | void
  onRelease?: (holdId: number) => void
}) {
  const [progress, setProgress] = useState(0)
  const [holding, setHolding] = useState(false)
  const started = useRef<number | null>(null)
  const raf = useRef<number | null>(null)
  const fired = useRef(false)
  const press = useRef<Press | null>(null)
  const cap = useRef<ReturnType<typeof setTimeout> | null>(null)
  // A ref, so a new callback each render does not re-run the unmount effect and end the hold early.
  const releaseRef = useRef(onRelease)
  useEffect(() => {
    releaseRef.current = onRelease
  }, [onRelease])

  const stop = useCallback(() => {
    started.current = null
    if (raf.current != null) cancelAnimationFrame(raf.current)
    raf.current = null
    setProgress(0)
    if (cap.current != null) clearTimeout(cap.current)
    cap.current = null
    const p = press.current
    press.current = null
    setHolding(false)
    if (p != null) {
      p.released = true
      if (p.holdId != null) releaseRef.current?.(p.holdId)
    }
  }, [])

  useEffect(() => stop, [stop])
  useEffect(() => {
    if (disabled) stop()
  }, [disabled, stop])

  const tick = useCallback(() => {
    if (started.current == null) return
    const p = Math.min(1, (performance.now() - started.current) / HOLD_TO_FIRE_MS)
    setProgress(p)
    if (p >= 1) {
      if (!fired.current) {
        fired.current = true
        const held: Press = { holdId: null, released: false }
        press.current = held
        setHolding(true)
        cap.current = setTimeout(() => {
          if (press.current === held) setHolding(false)
        }, DESK_MAX_HOLD_MS)
        void Promise.resolve(onFire())
          .then((holdId) => {
            if (holdId == null) {
              if (press.current === held) setHolding(false)
              return
            }
            if (held.released) releaseRef.current?.(holdId)
            else held.holdId = holdId
          })
          .catch(() => {
            if (press.current === held) setHolding(false)
          })
      }
      started.current = null
      raf.current = null
      return
    }
    raf.current = requestAnimationFrame(tick)
  }, [onFire])

  const start = () => {
    if (disabled || started.current != null || press.current != null) return
    fired.current = false
    started.current = performance.now()
    raf.current = requestAnimationFrame(tick)
  }

  return (
    <button
      type="button"
      disabled={disabled}
      onPointerDown={(e) => {
        // Captured so a finger sliding off the button still delivers its release; optional because
        // a synthetic or already-ended pointer has nothing to capture.
        try {
          e.currentTarget.setPointerCapture?.(e.pointerId)
        } catch {
          // Nothing to capture: the release will still arrive on the button.
        }
        start()
      }}
      onPointerUp={stop}
      onPointerCancel={stop}
      onLostPointerCapture={stop}
      onKeyDown={(e) => {
        if ((e.key === ' ' || e.key === 'Enter') && !e.repeat) {
          e.preventDefault()
          start()
        }
      }}
      onKeyUp={(e) => {
        if (e.key === ' ' || e.key === 'Enter') stop()
      }}
      onBlur={stop}
      onContextMenu={(e) => e.preventDefault()}
      className={cn(
        'relative h-12 select-none overflow-hidden rounded-md border text-sm font-bold transition-colors',
        'disabled:cursor-not-allowed disabled:opacity-50',
        armed ? 'border-red-500 text-foreground' : 'border-input text-muted-foreground',
      )}
      style={{ touchAction: 'none' }}
    >
      <span
        aria-hidden
        className={cn('absolute inset-y-0 left-0 bg-red-500/30', holding && 'animate-pulse')}
        style={{ width: `${(holding ? 1 : progress) * 100}%` }}
      />
      <span className="relative">{holding ? 'Firing — release to end' : label}</span>
    </button>
  )
}
