import { memo } from 'react'
import { ease, type EasingCurve } from '@/lib/easing'
import { cn } from '@/lib/utils'

const WIDTH = 16
const HEIGHT = 12
const PAD = 1
const STEPS = 32

function pathOf(curve: EasingCurve): string {
  return Array.from({ length: STEPS + 1 }, (_, i) => {
    const t = i / STEPS
    const x = PAD + t * (WIDTH - 2 * PAD)
    const y = HEIGHT - PAD - ease(curve, t) * (HEIGHT - 2 * PAD)
    return `${i === 0 ? 'M' : 'L'}${x.toFixed(2)} ${y.toFixed(2)}`
  }).join('')
}

/** A fade curve's shape, time across and level up, drawn beside its name. */
export const CurveGlyph = memo(function CurveGlyph({ curve, className }: { curve: EasingCurve; className?: string }) {
  return (
    <svg
      viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
      data-curve={curve}
      aria-hidden
      className={cn('h-3 w-4 shrink-0', className)}
      fill="none"
      stroke="currentColor"
      strokeWidth={1.25}
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path d={pathOf(curve)} />
    </svg>
  )
})
