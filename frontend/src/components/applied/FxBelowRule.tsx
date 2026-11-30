import type { ReactNode } from 'react'
import { ArrowDownUp } from 'lucide-react'

/**
 * The boundary between the stack and the effects, and the rule across it (hall-notes D2–D4): the
 * programmer's value and its Replace FX, latest takes it; Add, Within, Max and Min FX ride on the
 * value; a cue's FX is under every programmer value.
 */
export function FxBelowRule({ children }: { children?: ReactNode }) {
  return (
    <div
      data-effects-rule
      className="flex h-7 shrink-0 items-center gap-1.5 border-b border-amber-800/70 bg-amber-950/40 px-3"
      title="A value and a Replace FX on one attribute: whichever you set later takes it, and Bring to front gives it back to the FX. Add, Within, Max and Min FX ride on the value. A cue's FX is under every programmer value; inside a cue or Look the FX is over its values, and stomp is the way round it."
    >
      <ArrowDownUp className="size-3 shrink-0 text-amber-300" />
      <span className="text-[9px] font-bold uppercase tracking-[0.06em] text-amber-300">Later of value and FX wins</span>
      {children}
    </div>
  )
}
