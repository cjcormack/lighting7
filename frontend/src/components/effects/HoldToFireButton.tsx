import { useCallback, useEffect, useRef, useState } from 'react'
import { cn } from '@/lib/utils'

/** How long a fire button must be held before it fires. Long enough that a brush is not a fire. */
export const HOLD_TO_FIRE_MS = 700

/**
 * A button that fires only when held for [HOLD_TO_FIRE_MS], filling as it is held; releasing early,
 * or the pointer leaving, cancels. Keyboard: Space/Enter held does the same.
 */
export function HoldToFireButton({
  label,
  disabled,
  armed,
  onFire,
}: {
  label: string
  disabled: boolean
  /** Draws the red, live border. */
  armed: boolean
  onFire: () => void
}) {
  const [progress, setProgress] = useState(0)
  const started = useRef<number | null>(null)
  const raf = useRef<number | null>(null)
  const fired = useRef(false)

  const stop = useCallback(() => {
    started.current = null
    if (raf.current != null) cancelAnimationFrame(raf.current)
    raf.current = null
    setProgress(0)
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
        onFire()
      }
      started.current = null
      raf.current = null
      return
    }
    raf.current = requestAnimationFrame(tick)
  }, [onFire])

  const start = () => {
    if (disabled || started.current != null) return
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
        className="absolute inset-y-0 left-0 bg-red-500/30"
        style={{ width: `${progress * 100}%` }}
      />
      <span className="relative">{label}</span>
    </button>
  )
}
