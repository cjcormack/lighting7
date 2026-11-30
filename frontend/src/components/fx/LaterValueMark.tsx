import { ArrowUpToLine } from 'lucide-react'
import { cn } from '@/lib/utils'
import { bringFxToFront, type ActiveFx } from '@/store/fixtureFx'

/**
 * The heads a value written after this programmer FX holds it back on (hall-notes D5): the desk's
 * `heldBackHeads`, each head once. Empty while Blind, when the programmer's values hold nothing back.
 */
export function laterValueHeads(effect: Pick<ActiveFx, 'heldBackHeads'>, blind: boolean): readonly string[] {
  if (blind) return []
  return [...new Set((effect.heldBackHeads ?? []).map((h) => h.head))]
}

/** *held back on 3 heads by a later value* — one statement for the card and the table. */
export function laterValueWords(count: number): string {
  return `held back on ${count} ${count === 1 ? 'head' : 'heads'} by a later value`
}

export const BRING_TO_FRONT_TITLE = 'Bring to front — this FX takes those heads back until a value is set after it'

/**
 * The FX card's line: the words, then *Bring to front* (`programmer.fxToFront`), which dates the FX
 * now. A reporter with one verb; the host draws it only for a held-back FX.
 */
export function LaterValueLine({ effect, count, connected, className }: { effect: ActiveFx; count: number; connected: boolean; className?: string }) {
  return (
    <span data-later-value={count} className={cn('flex min-w-0 flex-wrap items-center gap-x-1.5 text-[10.5px] text-amber-700 dark:text-amber-300', className)}>
      <span className="min-w-0">{laterValueWords(count)}</span>
      <button
        type="button"
        disabled={!connected}
        title={BRING_TO_FRONT_TITLE}
        onClick={() => bringFxToFront(effect.id)}
        className="inline-flex shrink-0 items-center gap-0.5 rounded border border-amber-500/60 px-1 font-semibold hover:bg-amber-500/15 disabled:opacity-50"
      >
        <ArrowUpToLine className="size-2.5" aria-hidden />
        Bring to front
      </button>
    </span>
  )
}

/** The table's mark: *held back · 3*, the words in its hover. */
export function LaterValueMark({ count, className }: { count: number; className?: string }) {
  return (
    <span
      data-later-value={count}
      title={`${laterValueWords(count)} — Bring to front from its menu`}
      className={cn(
        'inline-flex h-4 shrink-0 items-center rounded border border-dashed border-amber-500/60 px-1 text-[9.5px] font-semibold whitespace-nowrap text-amber-700 dark:text-amber-300',
        className,
      )}
    >
      held back · {count}
    </span>
  )
}
