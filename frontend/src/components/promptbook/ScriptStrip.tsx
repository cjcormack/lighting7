import { memo, useMemo, useRef, useSyncExternalStore, type PointerEvent } from 'react'
import { clamp, cn } from '@/lib/utils'
import type { AnnotationDto, BookmarkDto, Region } from '../../api/promptBooksApi'
import { bookmarkText, type Place } from '../../lib/promptBook/bookmarks'
import { scriptPosition } from '../../lib/promptBook/desync'
import type { ViewportStore } from '../../lib/promptBook/placeStore'

/** A cue's mark on the strip: its anchor's place. */
export interface StripCue {
  entryId: number
  place: Place
}

/** How far down the whole book [place] is, 0–1, with every page counted the same height. */
export function stripFraction(place: Place, pageCount: number): number {
  return pageCount <= 0 ? 0 : clamp((place.page + clamp(place.y, 0, 1)) / pageCount, 0, 1)
}

/** The place at [fraction] down the whole book: [stripFraction]'s inverse. */
export function placeAtFraction(fraction: number, pageCount: number): Place {
  const at = clamp(fraction, 0, 1) * Math.max(pageCount, 1)
  const page = Math.min(Math.floor(at), Math.max(pageCount - 1, 0))
  return { page, y: clamp(at - page, 0, 1) }
}

const LEGEND =
  'The whole script: violet an act or scene, amber a number, blue a cue, green the live cue, yellow a find hit, ' +
  'orange or red a warn or safety note, and the box what is on screen. Click or drag to move.'

/**
 * The strip (prompt-book navigation plan D9): a thin column beside the script drawing the whole book,
 * with a tick per bookmark, cue, find hit and warn or safety note, the live cue, and the viewport as a
 * box. A click or a drag moves the book there. It draws from the book's data alone and mounts no page;
 * a page counts as one length of the strip whatever its height.
 */
export const ScriptStrip = memo(function ScriptStrip({
  pageCount,
  bookmarks,
  cues,
  liveEntryId,
  hits,
  annotations,
  viewport,
  onSeek,
}: {
  pageCount: number
  bookmarks: readonly BookmarkDto[]
  cues: readonly StripCue[]
  /** The live sequence's anchored entry, drawn green. */
  liveEntryId: number | null
  hits: readonly Region[]
  annotations: readonly AnnotationDto[]
  viewport: ViewportStore
  /** Move the book to [place]: `start` on the press, `move` while the drag goes on. */
  onSeek: (place: Place, phase: 'start' | 'move') => void
}) {
  const top = (place: Place) => `${stripFraction(place, pageCount) * 100}%`

  const viewportKey = useSyncExternalStore(viewport.subscribe, () => {
    const v = viewport.get()
    return v == null ? '' : `${stripFraction(v.top, pageCount)},${stripFraction(v.bottom, pageCount)}`
  })
  const [vpTop, vpBottom] = viewportKey === '' ? [null, null] : viewportKey.split(',').map(Number)

  const notes = useMemo(
    () => annotations.filter((a) => a.kind === 'NOTE' && (a.tone === 'WARN' || a.tone === 'SAFETY') && a.region.length > 0),
    [annotations],
  )

  const dragRef = useRef<{ frame: number | null; fraction: number } | null>(null)
  const fractionOf = (e: PointerEvent<HTMLDivElement>) => {
    const box = e.currentTarget.getBoundingClientRect()
    return box.height > 0 ? (e.clientY - box.top) / box.height : 0
  }
  const onPointerDown = (e: PointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return
    e.preventDefault()
    e.currentTarget.setPointerCapture?.(e.pointerId)
    dragRef.current = { frame: null, fraction: fractionOf(e) }
    onSeek(placeAtFraction(dragRef.current.fraction, pageCount), 'start')
  }
  const onPointerMove = (e: PointerEvent<HTMLDivElement>) => {
    const drag = dragRef.current
    if (drag == null) return
    drag.fraction = fractionOf(e)
    // At most one scroll a frame: a drag straight to the end lands there without passing the pages between.
    if (drag.frame != null) return
    drag.frame = requestAnimationFrame(() => {
      drag.frame = null
      onSeek(placeAtFraction(drag.fraction, pageCount), 'move')
    })
  }
  const endDrag = () => {
    const drag = dragRef.current
    if (drag?.frame != null) {
      cancelAnimationFrame(drag.frame)
      onSeek(placeAtFraction(drag.fraction, pageCount), 'move')
    }
    dragRef.current = null
  }

  return (
    <div
      data-script-strip
      title={LEGEND}
      aria-label={LEGEND}
      onPointerDown={onPointerDown}
      onPointerMove={onPointerMove}
      onPointerUp={endDrag}
      onPointerCancel={endDrag}
      className="relative w-[22px] shrink-0 cursor-pointer touch-none border-x bg-card select-none"
    >
      {vpTop != null && vpBottom != null && (
        <i
          data-strip-viewport
          className="pointer-events-none absolute inset-x-0 rounded-sm border border-muted-foreground/70 bg-white/5"
          style={{ top: `${vpTop * 100}%`, height: `${Math.max(vpBottom - vpTop, 0.004) * 100}%` }}
        />
      )}
      {notes.map((note) => (
        <i
          key={`n-${note.id}`}
          data-strip-tick="note"
          className={cn(
            'pointer-events-none absolute left-0 h-[3px] w-[5px] rounded-r-sm',
            note.tone === 'SAFETY' ? 'bg-red-500' : 'bg-orange-500',
          )}
          style={{ top: top(scriptPosition(note.region)) }}
        />
      ))}
      {cues.map((cue) => (
        <i
          key={`c-${cue.entryId}`}
          data-strip-tick={cue.entryId === liveEntryId ? 'live' : 'cue'}
          className={cn(
            'pointer-events-none absolute',
            cue.entryId === liveEntryId ? 'inset-x-0 z-[2] h-1 bg-emerald-500' : 'inset-x-[7px] h-0.5 rounded-sm bg-blue-500',
          )}
          style={{ top: top(cue.place) }}
        />
      ))}
      {hits.map((hit, i) => (
        <i
          key={`h-${i}`}
          data-strip-tick="hit"
          className="pointer-events-none absolute right-px left-3 h-0.5 rounded-sm bg-yellow-400"
          style={{ top: top(scriptPosition(hit)) }}
        />
      ))}
      {bookmarks.map((bookmark) => (
        <i
          key={`b-${bookmark.id}`}
          data-strip-tick="bookmark"
          title={bookmarkText(bookmark)}
          className={cn(
            'absolute inset-x-px z-[1] h-[3px] rounded-sm',
            bookmark.kind === 'NUMBER' ? 'bg-amber-500' : bookmark.kind === 'OTHER' ? 'bg-slate-400' : 'bg-violet-500',
          )}
          style={{ top: top(bookmark) }}
        />
      ))}
    </div>
  )
})
