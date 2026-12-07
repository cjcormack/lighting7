import { Timer } from 'lucide-react'
import { cn } from '@/lib/utils'

export const ACT_STARTS = 'act starts — show time counts up from the next GO'

/**
 * Where an act starts in a stack (show-time plan §4): the act's name and what its next GO does to
 * show time, before the act's first entry. Read only: the act is the Prompt Book's bookmark.
 */
export function ActDivider({ title, className }: { title: string; className?: string }) {
  return (
    <div
      data-act-divider={title}
      className={cn('flex items-center gap-2 border-y border-violet-500/20 bg-violet-500/5 px-4 py-1.5', className)}
    >
      <Timer className="size-3.5 shrink-0 text-violet-600 dark:text-violet-300" aria-hidden />
      <span className="shrink-0 text-[11px] font-bold uppercase tracking-[.08em] text-violet-700 dark:text-violet-300">{title}</span>
      <span className="min-w-0 truncate text-xs text-violet-700/80 dark:text-violet-300/70">{ACT_STARTS}</span>
    </div>
  )
}

/** The same words under a stack marker that already names the act, so the stack draws one divider, not two. */
export function ActStartCaption() {
  return (
    <div data-act-caption="" className="flex items-center justify-center gap-1.5 pb-1 text-xs text-violet-700/80 dark:text-violet-300/70">
      <Timer className="size-3 shrink-0 text-violet-600 dark:text-violet-300" aria-hidden />
      {ACT_STARTS}
    </div>
  )
}
