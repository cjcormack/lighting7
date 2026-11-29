import type { PointerEvent } from 'react'
import { cn } from '@/lib/utils'
import type { BookmarkDto, BookmarkKind } from '../../api/promptBooksApi'
import { BOOKMARK_KIND_LABEL, bookmarkText } from '../../lib/promptBook/bookmarks'

/** A kind's colour: the design's acts and scenes in violet, numbers in amber. */
export const BOOKMARK_KIND_CLASS: Record<BookmarkKind, string> = {
  ACT: 'bg-violet-800 text-white',
  SCENE: 'bg-violet-600 text-white',
  NUMBER: 'bg-amber-700 text-white',
  OTHER: 'bg-slate-600 text-white',
}

/**
 * A bookmark on the script (prompt-book navigation plan D3): a flag in the left margin, its top at
 * the line the section starts on, above the cue markers' lane. Unlocked it is the drag handle and a
 * click opens its sheet; locked it only names itself.
 */
export function BookmarkFlag({
  bookmark,
  y,
  inGutter,
  locked,
  dragging,
  onPointerDown,
}: {
  bookmark: BookmarkDto
  /** The flag's height down the page, a drag's when one is under way. */
  y: number
  /** Whether the sheet has a left paper gutter to hang the flag in; else it sits over the page's edge. */
  inGutter: boolean
  locked: boolean
  dragging: boolean
  onPointerDown: (e: PointerEvent<HTMLDivElement>) => void
}) {
  const name = `${BOOKMARK_KIND_LABEL[bookmark.kind]}: ${bookmarkText(bookmark)}`
  return (
    <div
      data-bookmark-flag={bookmark.id}
      title={name}
      aria-label={name}
      role={locked ? undefined : 'button'}
      onPointerDown={locked ? undefined : onPointerDown}
      style={{ top: `${y * 100}%`, ...(inGutter ? { right: '100%', marginRight: 4 } : { left: 2 }) }}
      className={cn(
        'absolute z-[4] flex h-[18px] max-w-[52px] items-center rounded-[3px_9px_9px_3px] px-1.5 text-[9.5px] font-semibold whitespace-nowrap shadow-sm select-none',
        BOOKMARK_KIND_CLASS[bookmark.kind],
        locked ? 'pointer-events-auto cursor-default' : 'pointer-events-auto cursor-ns-resize',
        dragging && 'ring-2 ring-violet-300',
      )}
    >
      <span className="truncate">{bookmark.label ?? bookmark.title}</span>
    </div>
  )
}
