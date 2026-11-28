import { useState, type Ref } from 'react'
import { ChevronDown, ChevronUp, Search, X } from 'lucide-react'
import { cn } from '@/lib/utils'
import type { OtherHit, ScriptTextStatus } from '../../lib/promptBook/useScriptFind'

interface FindFieldProps {
  inputRef: Ref<HTMLInputElement>
  query: string
  onQueryChange: (query: string) => void
  status: ScriptTextStatus
  hitCount: number
  /** The hit stepped to, -1 before the first step. */
  current: number
  scannedCount: number
  otherHits: OtherHit[]
  onStep: (direction: 1 | -1) => void
  onPickOther: (hit: OtherHit) => void
  /** Esc, or the clear button: the search ends, its Back kept. */
  onClose: () => void
}

/** What the count says. A script whose text is not read yet is never answered as no hits (D1, D8). */
function countText(status: ScriptTextStatus, hitCount: number, current: number, scannedCount: number): string {
  switch (status) {
    case 'loading':
    case 'building':
      return 'Reading the script…'
    case 'missing':
      return 'Script PDF missing'
    case 'unreadable':
      return 'Can’t read its text'
    case 'error':
      return 'Couldn’t load its text'
    case 'ready':
      // Not plain "no hits" where scans may hold it unread; the list under the field names them.
      if (hitCount === 0) return scannedCount > 0 ? 'None in the text' : 'No hits'
      if (current >= 0) return `${current + 1} of ${hitCount}`
      return hitCount === 1 ? '1 hit' : `${hitCount} hits`
  }
}

/** `12 pages have little or no text (likely scans)` (D8). */
export function scansLine(count: number): string {
  return count === 1
    ? '1 page has little or no text (likely a scan)'
    : `${count} pages have little or no text (likely scans)`
}

/**
 * The Prompt Book's find (prompt-book navigation plan D2): the field in the toolbar, its count and
 * step buttons, and, while it has a query and focus, a list under it of the hits in cue names, cue
 * notes and script notes, then the scans the script's text cannot reach. `Enter` and `⇧Enter` step
 * through the script's hits; `Esc` ends the search.
 */
export function FindField({
  inputRef,
  query,
  onQueryChange,
  status,
  hitCount,
  current,
  scannedCount,
  otherHits,
  onStep,
  onPickOther,
  onClose,
}: FindFieldProps) {
  const [focused, setFocused] = useState(false)
  const hasQuery = query.trim() !== ''
  const showList = focused && hasQuery && (otherHits.length > 0 || (status === 'ready' && scannedCount > 0))

  return (
    <div
      className="relative flex h-7 min-w-0 max-w-[340px] flex-[1_1_200px] items-center gap-1.5 rounded-md border bg-background pr-1 pl-2 focus-within:border-violet-500"
      onFocus={() => setFocused(true)}
      onBlur={(e) => {
        if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setFocused(false)
      }}
    >
      <Search className="size-3.5 shrink-0 text-muted-foreground" />
      <input
        ref={inputRef}
        value={query}
        onChange={(e) => onQueryChange(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            e.preventDefault()
            onStep(e.shiftKey ? -1 : 1)
          } else if (e.key === 'Escape') {
            e.preventDefault()
            e.stopPropagation()
            onClose()
            e.currentTarget.blur()
          }
        }}
        aria-label="Find in script"
        placeholder="Find in script"
        className="min-w-0 flex-1 bg-transparent text-[12.5px] outline-none placeholder:text-muted-foreground"
      />
      {hasQuery && (
        <>
          <span
            data-find-count
            title={status === 'ready' && scannedCount > 0 ? scansLine(scannedCount) : undefined}
            className="shrink-0 font-mono text-[11px] whitespace-nowrap text-muted-foreground">
            {countText(status, hitCount, current, scannedCount)}
          </span>
          <button
            type="button"
            aria-label="Previous hit"
            disabled={hitCount === 0}
            onClick={() => onStep(-1)}
            className="inline-flex size-5 shrink-0 items-center justify-center rounded hover:bg-muted disabled:opacity-40"
          >
            <ChevronUp className="size-3.5" />
          </button>
          <button
            type="button"
            aria-label="Next hit"
            disabled={hitCount === 0}
            onClick={() => onStep(1)}
            className="inline-flex size-5 shrink-0 items-center justify-center rounded hover:bg-muted disabled:opacity-40"
          >
            <ChevronDown className="size-3.5" />
          </button>
          <button
            type="button"
            aria-label="End the search"
            onClick={onClose}
            className="inline-flex size-5 shrink-0 items-center justify-center rounded hover:bg-muted"
          >
            <X className="size-3.5" />
          </button>
        </>
      )}
      {showList && (
        <div
          data-find-list
          // The field keeps focus, so the list is still there for the click: a click takes no focus in Safari.
          onMouseDown={(e) => e.preventDefault()}
          className="absolute top-full right-0 left-0 z-50 mt-1 overflow-hidden rounded-md border bg-popover text-popover-foreground shadow-lg"
        >
          {otherHits.map((hit) => (
            <button
              key={hit.key}
              type="button"
              onClick={() => onPickOther(hit)}
              className="flex w-full min-w-0 items-baseline gap-2 px-2.5 py-1.5 text-left text-xs hover:bg-muted"
            >
              <span className="shrink-0 text-[10px] font-semibold tracking-wide text-muted-foreground uppercase">
                {hit.kind}
              </span>
              {hit.label && <span className="shrink-0 font-mono text-[11px]">{hit.label}</span>}
              <span className="truncate">{hit.text}</span>
            </button>
          ))}
          {status === 'ready' && scannedCount > 0 && (
            <p
              data-find-scans
              className={cn('px-2.5 py-1.5 text-[11px] text-muted-foreground', otherHits.length > 0 && 'border-t')}
            >
              {scansLine(scannedCount)}
            </p>
          )}
        </div>
      )}
    </div>
  )
}
