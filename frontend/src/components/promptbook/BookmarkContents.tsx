import { useCallback, useMemo, useState, useSyncExternalStore, type KeyboardEvent } from 'react'
import { ChevronDown, FileDown, ListPlus, Timer } from 'lucide-react'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { Input } from '@/components/ui/input'
import { cn } from '@/lib/utils'
import type { BookmarkDto, BookmarkKind } from '../../api/promptBooksApi'
import { bookmarkText, crumbText, sectionsAt, type ContentsRow } from '../../lib/promptBook/bookmarks'
import { printedPageLabel } from '../../lib/promptBook/geometry'
import type { PlaceStore } from '../../lib/promptBook/placeStore'
import { foldText } from '../../lib/promptBook/textSearch'

type KindFilter = 'all' | 'sections' | 'numbers' | 'other'

const FILTERS: { id: KindFilter; label: string; kinds: readonly BookmarkKind[] }[] = [
  { id: 'all', label: 'All', kinds: ['ACT', 'SCENE', 'NUMBER', 'OTHER'] },
  { id: 'sections', label: 'Acts & scenes', kinds: ['ACT', 'SCENE'] },
  { id: 'numbers', label: 'Numbers', kinds: ['NUMBER'] },
  { id: 'other', label: 'Other', kinds: ['OTHER'] },
]

const INDENT: Record<BookmarkKind, string> = { ACT: 'pl-2', SCENE: 'pl-5', NUMBER: 'pl-8', OTHER: 'pl-5' }

/** A row's cues: *Q5–Q9*, *Q3*, or *no cues*. */
export function cueRange(entryIds: readonly number[], labelByEntry: Map<number, string>): string {
  const labels = entryIds.map((id) => labelByEntry.get(id)).filter((l): l is string => l != null)
  if (labels.length === 0) return 'no cues'
  return labels.length === 1 ? labels[0] : `${labels[0]}–${labels[labels.length - 1]}`
}

/**
 * The toolbar's breadcrumb and Contents (prompt-book navigation plan D5): where the reading place
 * is, *Act 1 › I.2 The Kitchen › #2*, opening a filterable list of every bookmark with its page and
 * the cues anchored inside it. Type to filter, `Enter` goes to the first row. Navigation, so it
 * works locked (D7).
 */
export function BookmarkContents({
  ordered,
  rows,
  labelByEntry,
  coverPages,
  places,
  onGo,
  outlineCount,
  onImportOutline,
  onAddMarkers,
}: {
  /** The bookmarks in script order. */
  ordered: readonly BookmarkDto[]
  rows: readonly ContentsRow[]
  labelByEntry: Map<number, string>
  coverPages: number
  places: PlaceStore
  onGo: (bookmark: BookmarkDto) => void
  /** Items in the PDF's own outline, offered while the book has no bookmarks. */
  outlineCount: number
  /** Absent where the book cannot be edited now. */
  onImportOutline?: () => void
  /** *Add as stack marker* for every bookmark a kind's filter shows (D4); absent where the show cannot be edited now. */
  onAddMarkers?: (bookmarks: BookmarkDto[]) => void
}) {
  const sectionKey = useCallback(() => {
    const place = places.get()
    return place == null ? '' : sectionsAt(ordered, place).map((b) => b.id).join(',')
  }, [places, ordered])
  const key = useSyncExternalStore(places.subscribe, sectionKey)
  const crumbs = useMemo(() => {
    const byId = new Map(ordered.map((b) => [b.id, b]))
    return key === '' ? [] : key.split(',').map((id) => byId.get(Number(id))).filter((b): b is BookmarkDto => b != null)
  }, [key, ordered])
  const currentIds = useMemo(() => new Set(crumbs.map((b) => b.id)), [crumbs])

  const [open, setOpen] = useState(false)
  const [filter, setFilter] = useState<KindFilter>('all')
  const [query, setQuery] = useState('')
  const kinds = FILTERS.find((f) => f.id === filter)!.kinds
  const needle = foldText(query)
  const shown = rows.filter(
    (row) => kinds.includes(row.bookmark.kind) && (needle === '' || foldText(bookmarkText(row.bookmark)).includes(needle)),
  )
  const filters = FILTERS.filter((f) => f.id !== 'other' || ordered.some((b) => b.kind === 'OTHER'))

  const go = (bookmark: BookmarkDto) => {
    setOpen(false)
    onGo(bookmark)
  }
  const onFilterKey = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter' && shown.length > 0) {
      e.preventDefault()
      go(shown[0].bookmark)
    }
  }

  return (
    <Popover
      open={open}
      onOpenChange={(next) => {
        setOpen(next)
        if (!next) setQuery('')
      }}
    >
      <PopoverTrigger asChild>
        <button
          type="button"
          data-bookmark-crumb
          title="Contents"
          className="inline-flex h-7 min-w-0 max-w-[22rem] shrink items-center gap-1.5 rounded-md border bg-muted/30 px-2.5 text-[12.5px] hover:bg-muted"
        >
          <span className="truncate">{crumbs.length > 0 ? crumbs.map(crumbText).join(' › ') : 'Contents'}</span>
          <ChevronDown className="size-3 shrink-0 text-muted-foreground" />
        </button>
      </PopoverTrigger>
      <PopoverContent align="start" className="w-80 p-0">
        {ordered.length === 0 ? (
          <div className="space-y-3 p-3 text-sm">
            <p className="text-muted-foreground">
              No bookmarks yet. Select a heading in the script and choose <b>Bookmark</b>, or ask Claude to mark the acts, scenes and numbers.
            </p>
            {outlineCount > 0 && onImportOutline && (
              <button
                type="button"
                data-import-outline
                onClick={() => {
                  setOpen(false)
                  onImportOutline()
                }}
                className="inline-flex items-center gap-1.5 rounded-md border px-2.5 py-1 text-xs font-semibold hover:bg-muted"
              >
                <FileDown className="size-3.5" />
                Import the PDF&rsquo;s outline ({outlineCount})
              </button>
            )}
          </div>
        ) : (
          <>
            <div className="space-y-2 border-b p-2">
              <Input
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                onKeyDown={onFilterKey}
                placeholder="Go to bookmark…"
                aria-label="Filter bookmarks"
                className="h-8"
                autoFocus
              />
              <div className="flex gap-1">
                {filters.map((f) => (
                  <button
                    key={f.id}
                    type="button"
                    onClick={() => setFilter(f.id)}
                    className={cn(
                      'rounded-full px-2 py-0.5 text-[11px]',
                      filter === f.id ? 'bg-primary/15 text-primary' : 'text-muted-foreground hover:bg-muted',
                    )}
                  >
                    {f.label}
                  </button>
                ))}
              </div>
            </div>
            <div className="max-h-80 overflow-y-auto overscroll-contain py-1" role="list">
              {shown.length === 0 && <p className="px-3 py-2 text-xs text-muted-foreground">No bookmark matches.</p>}
              {shown.map(({ bookmark, entryIds }) => (
                <button
                  key={bookmark.id}
                  type="button"
                  role="listitem"
                  data-contents-row={bookmark.id}
                  onClick={() => go(bookmark)}
                  className={cn(
                    'flex w-full items-baseline gap-2 py-1 pr-3 text-left text-sm hover:bg-muted',
                    INDENT[bookmark.kind],
                    currentIds.has(bookmark.id) && 'bg-violet-500/10',
                  )}
                >
                  <span className={cn('min-w-0 flex-1 truncate', bookmark.kind === 'ACT' && 'font-semibold')}>
                    {bookmarkText(bookmark)}
                  </span>
                  {bookmark.kind === 'ACT' && (
                    <span data-times-show-time="" title="Times show time: an act counts up from its first cue's GO" className="shrink-0 self-center">
                      <Timer className="size-3 text-violet-600 dark:text-violet-300" aria-label="Times show time" />
                    </span>
                  )}
                  <small className="shrink-0 text-[11px] text-muted-foreground">
                    {printedPageLabel(bookmark.page, coverPages)} · {cueRange(entryIds, labelByEntry)}
                  </small>
                </button>
              ))}
            </div>
            {onAddMarkers && filter !== 'all' && shown.length > 0 && (
              <div className="border-t p-2">
                <button
                  type="button"
                  data-add-stack-markers
                  onClick={() => {
                    setOpen(false)
                    onAddMarkers(shown.map((row) => row.bookmark))
                  }}
                  className="inline-flex items-center gap-1.5 rounded-md border px-2.5 py-1 text-xs font-semibold hover:bg-muted"
                >
                  <ListPlus className="size-3.5" />
                  Add {shown.length === 1 ? 'this' : `these ${shown.length}`} as stack markers
                </button>
              </div>
            )}
          </>
        )}
      </PopoverContent>
    </Popover>
  )
}
