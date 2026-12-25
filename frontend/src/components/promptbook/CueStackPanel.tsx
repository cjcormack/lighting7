import { useCallback, useEffect, useMemo, useRef, type CSSProperties } from 'react'
import { X } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { SpeedMastersChip } from '@/components/SpeedMasters'
import { cn } from '@/lib/utils'
import { cueNumberColumnChars } from '@/lib/cueNumber'
import { MarkerRow } from '@/components/runner/MarkerRow'
import type { ExpansionMode } from '@/components/runner/mobile/CueCardBody'
import type { CueAnchorDto } from '../../api/promptBooksApi'
import type { CueStackCueRow } from '../../api/cueStacksApi'
import type { DesyncWarning, FlatCue } from '../../lib/promptBook/desync'
import type { FollowLink } from '../../lib/promptBook/followers'
import { bookmarkText, type BookRailRow } from '../../lib/promptBook/bookmarks'
import type { BookmarkDto, BookmarkKind } from '../../api/promptBooksApi'
import type { CueRunStatus } from './AnchorOverlay'
import { DesyncWarningsPanel } from './DesyncWarningsPanel'
import { PromptBookCueCard } from './PromptBookCueCard'
import { useCueGoToContext } from '@/components/runner/cueGoTo'
import { useFollowShow } from '@/components/runner/useFollowShow'
import { centreInScroller } from '@/components/sheet/revealCell'

// Stable identity for the common case (a cue with no warnings) — a fresh `[]` literal here
// would be a new prop value every render and defeat `PromptBookCueCard`'s memo for almost
// every row, almost every time.
const NO_WARNINGS: DesyncWarning[] = []

/** The rail is every stack at once, so following never sees a stack change as entering a view. */
const RAIL_STACK = 0
const STICKY_HEADING = '[data-rail-bookmark]'

/** A heading's indent and edge by kind, as the script's flags colour them. */
const HEADING_CLASS: Record<BookmarkKind, string> = {
  ACT: 'border-l-violet-700 pl-2 font-semibold',
  SCENE: 'border-l-violet-500 pl-4',
  NUMBER: 'border-l-amber-600 pl-6 font-normal',
  OTHER: 'border-l-slate-500 pl-4',
}

interface CueStackPanelProps {
  /** Rail rows in show order — headers, bookmark headings, cue cards, and separators (markers). */
  rows: BookRailRow[]
  /** A bookmark heading clicked: the book goes to the bookmark. */
  onBookmarkClick?: (bookmark: BookmarkDto) => void
  /** Everything keyed by entry: a shared cue is a card per entry, each with its own anchor. */
  anchorByEntry: Map<number, CueAnchorDto>
  /** Per-unanchored-entry hint naming the neighbour the book borrows, e.g. "after Q12". */
  anchorHintByEntry: Map<number, string>
  /** Followers, drawn attached to the cue that starts their sequence. */
  followByEntry: Map<number, FollowLink>
  /** Full stack entries by entry id — feeds each expanded card's palette/notes/auto. */
  entryRowByEntry: Map<number, CueStackCueRow>
  /** The entries a change not saved yet is on, where saves have fallen behind. */
  unsavedEntries?: ReadonlySet<number>
  statusOf: (entryId: number) => CueRunStatus
  warningsByEntry: Map<number, DesyncWarning[]>
  warnings: DesyncWarning[]
  showWarnings: boolean
  locked: boolean
  /** Entry currently armed for click-to-place on the script. */
  placingEntryId: number | null
  /** Whether an entry's card is open — a predicate, because several can be. See `useCueExpansion`. */
  isExpanded: (entryId: number) => boolean
  onToggleExpanded: (entryId: number) => void
  /** Details open or not, per entry — the page owns it so it persists across cue changes. */
  modeOf: (entryId: number, status: CueRunStatus) => ExpansionMode | null
  onCueModeChange: (entryId: number, status: CueRunStatus, mode: ExpansionMode | null) => void
  /**
   * The stack the transport acts on — its cues are armed as the next GO, another stack's are made
   * next there (`CueGoTo`), and it is also the id each card gates its own `useCueFade`
   * subscription on (only a live-stack cue can be the one fading in).
   */
  activeStackId: number | null
  /** The live and next entries, which the rail keeps in view as the Show view's Table does (D5). */
  liveEntryId: number | null
  nextEntryId: number | null
  /** The card the script's margin glyph last opened, brought into view; a new object each tap. */
  openedCard?: { entryId: number } | null
  onCueClick: (cue: FlatCue) => void
  onRemoveAnchor: (entryId: number) => void
  onWarningClick: (warning: DesyncWarning) => void
  /** Arm an entry as the next GO (sets standby). */
  onSetStandby: (entryId: number) => void
  /** Jump to the entry's cue in Show. */
  onEditCue: (entryId: number) => void
  /** Lift the show-editing lock, where it is the operator's — a card's locked ⋯ action asks first. */
  onRequestUnlock?: () => void
  /** Rename a cue in place (unlocked only — the cards gate on `locked` themselves). */
  onRenameCue: (cueId: number, name: string) => void
  /** Set or clear an entry's number in place (unlocked only). */
  onRenumberCue: (entryId: number, cueNumber: string | null) => void
  /** Set or clear a cue's note in place (unlocked only). */
  onRenoteCue: (cueId: number, notes: string | null) => void
  goDisabled: boolean
  /** Whether the show is running — drives the drawer header dot colour + a "Stopped" label. */
  showActive: boolean
  stackName: string | null
  projectId: number
  /** Front-matter page count, offsets each cue's page label to the script's numbering. */
  coverPages: number
  /** Rendered inside the tablet/phone drawer — shows a close affordance, drops the
   *  border and the transport (the narrow layout carries its own bottom transport). */
  inDrawer?: boolean
  onClose?: () => void
}

/**
 * Right pane: the running order as one list of Run-style cue cards, with no scenery and no busk
 * stack (prompt-book navigation plan D11), under sticky headings for the book's bookmarks (D4),
 * each a jump to its bookmark. The live
 * (green) and next (blue) cues expand by default into full cards; every other cue is
 * a compact row that can be expanded on demand, with MARKER separators between them.
 * A follower hangs off the cue before it on a connecting line, indented, in the same order.
 * Clicking a card/row navigates to that cue's anchor — it never fires a cue; a per-card
 * "Set next" arms the next GO. Transport (stack · BPM · TAP · BACK/GO) lives in the
 * shared Row 3 show bar above the view; only the narrow drawer variant keeps its own header.
 */
export function CueStackPanel({
  rows,
  onBookmarkClick,
  anchorByEntry,
  anchorHintByEntry,
  followByEntry,
  entryRowByEntry,
  unsavedEntries,
  statusOf,
  warningsByEntry,
  warnings,
  showWarnings,
  locked,
  placingEntryId,
  isExpanded,
  onToggleExpanded,
  modeOf,
  onCueModeChange,
  activeStackId,
  liveEntryId,
  nextEntryId,
  openedCard = null,
  onCueClick,
  onRemoveAnchor,
  onWarningClick,
  onSetStandby,
  onEditCue,
  onRequestUnlock,
  onRenameCue,
  onRenumberCue,
  onRenoteCue,
  goDisabled,
  showActive,
  stackName,
  projectId,
  coverPages,
  inDrawer,
  onClose,
}: CueStackPanelProps) {
  const hasCues = rows.some((r) => r.type === 'cue')
  const goTo = useCueGoToContext()

  const listRef = useRef<HTMLDivElement>(null)
  const cardOf = useCallback(
    (entryId: number) => listRef.current?.querySelector(`[data-rail-entry="${entryId}"]`) ?? null,
    [],
  )
  // A frame later, so a card that opens as it goes live is measured open.
  const frame = useRef(0)
  useEffect(() => () => cancelAnimationFrame(frame.current), [])
  const centreCard = useCallback(
    (entryId: number) => {
      cancelAnimationFrame(frame.current)
      frame.current = requestAnimationFrame(() => {
        const list = listRef.current
        const card = cardOf(entryId)
        if (list != null && card != null) centreInScroller(list, card, { stickySelector: STICKY_HEADING })
      })
    },
    [cardOf],
  )
  // A rail mounted across the narrow breakpoint gets the page's last tap; only a tap since it mounted counts.
  const openedAtMount = useRef(openedCard)
  const tappedCard = openedCard === openedAtMount.current ? null : openedCard
  useFollowShow({
    stackId: RAIL_STACK,
    activeEntryId: liveEntryId,
    standbyEntryId: nextEntryId,
    linkedEntryId: tappedCard?.entryId ?? null,
    getScroller: () => listRef.current,
    getRow: cardOf,
    scrollTo: centreCard,
    stickySelector: STICKY_HEADING,
  })
  useEffect(() => {
    if (tappedCard == null) return
    const id = requestAnimationFrame(() => {
      const card = cardOf(tappedCard.entryId)
      if (card instanceof HTMLElement) card.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
    })
    return () => cancelAnimationFrame(id)
  }, [tappedCard, cardOf])

  // One number-column width for the whole rail — it spans every stack in the show, so the
  // widest number anywhere sets it and each row's name still starts at the same x.
  const cueNumChars = useMemo(
    () =>
      cueNumberColumnChars(
        [...entryRowByEntry.values()]
          .filter((c) => c.cueType === 'STANDARD')
          .map((c) => c.cueNumber),
      ),
    [entryRowByEntry],
  )

  return (
    <div
      className={cn(
        'flex h-full min-h-0 w-full flex-col bg-muted/20',
        inDrawer ? '' : 'max-w-[380px] min-w-[300px] border-l',
      )}
    >
      {/* Header (drawer only) — stack name · BPM · TAP · close. On desktop these controls
          live in the shared Row 3 show bar above the whole view, so the rail is a pure cue list. */}
      {inDrawer && (
        <div className="flex h-12 shrink-0 items-center gap-1 border-b bg-card px-2">
          <span
            className={cn(
              'size-1.5 shrink-0 rounded-full',
              showActive ? 'bg-emerald-500 shadow-[0_0_6px_#22c55e]' : 'bg-muted-foreground/40',
            )}
          />
          <span className="truncate text-sm font-medium">{stackName ?? 'Cue stack'}</span>
          {!showActive && (
            <span className="shrink-0 rounded bg-muted px-1.5 py-px text-[10px] font-semibold tracking-wide text-muted-foreground uppercase">
              Stopped
            </span>
          )}
          <span className="flex-1" />
          {/* Every master, master 1 included — this was a bare M1 readout + TAP, so the drawer
              could neither see nor tap any other master. No `@container` ancestor here, so the
              phone-width arm is asked for by name. */}
          <SpeedMastersChip />
          {onClose && (
            <Button variant="ghost" size="icon-sm" aria-label="Close cues" onClick={onClose}>
              <X className="size-4" />
            </Button>
          )}
        </div>
      )}

      {showWarnings && <DesyncWarningsPanel warnings={warnings} onWarningClick={onWarningClick} />}

      <div
        ref={listRef}
        className="min-h-0 flex-1 overflow-y-auto px-2 py-2"
        style={{ '--cue-num-chars': cueNumChars } as CSSProperties}
      >
        {!hasCues && (
          <p className="px-2 py-4 text-sm text-muted-foreground">
            No cues in the show yet. Build the show in Program first.
          </p>
        )}
        {rows.map((row) => {
          if (row.type === 'header') {
            return (
              <div
                key={`h-${row.stackId}`}
                className="px-2 pt-3 pb-1 text-[11px] font-semibold tracking-wide text-muted-foreground/80 uppercase"
              >
                {row.stackName}
              </div>
            )
          }
          if (row.type === 'bookmark') {
            const { bookmark, cueCount } = row
            return (
              <button
                key={`b-${bookmark.id}`}
                type="button"
                data-rail-bookmark={bookmark.id}
                onClick={() => onBookmarkClick?.(bookmark)}
                className={cn(
                  'sticky top-0 z-10 -mx-2 flex w-[calc(100%+1rem)] items-center gap-2 border-b border-l-[3px] bg-card py-1.5 pr-3 text-left text-[11.5px] hover:bg-muted',
                  HEADING_CLASS[bookmark.kind],
                )}
              >
                <span className="min-w-0 flex-1 truncate">{bookmarkText(bookmark)}</span>
                <small className="shrink-0 font-mono text-[10px] font-normal text-muted-foreground">
                  {cueCount === 0 ? 'no cues' : cueCount === 1 ? '1 cue' : `${cueCount} cues`}
                </small>
              </button>
            )
          }
          if (row.type === 'separator') {
            // Key on source+id: a SEPARATOR stack and a MARKER cue can share a numeric id.
            return <MarkerRow key={`s-${row.source}-${row.id}`} name={row.name} />
          }
          const entryId = row.cue.entryId
          const status = statusOf(entryId)
          // Both facts below are the same underlying question — "is this row on the live
          // stack?" — computed once so they can't drift apart under a future edit.
          const isLiveStack = row.cue.stackId === activeStackId
          const reached = !isLiveStack && goTo?.reaches(row.cue.stackId) === true
          const follow = followByEntry.get(entryId) ?? null
          const card = (
            <PromptBookCueCard
              key={entryId}
              cue={row.cue}
              status={status}
              anchor={anchorByEntry.get(entryId)}
              anchorHint={anchorHintByEntry.get(entryId) ?? null}
              follow={follow}
              cueEntry={entryRowByEntry.get(entryId)}
              projectId={projectId}
              warnings={warningsByEntry.get(entryId) ?? NO_WARNINGS}
              locked={locked}
              unsaved={unsavedEntries?.has(entryId)}
              placing={placingEntryId === entryId}
              expanded={isExpanded(entryId)}
              mode={modeOf(entryId, status)}
              onModeChange={onCueModeChange}
              fadeStackId={isLiveStack ? activeStackId : null}
              canSetNext={!goDisabled && (isLiveStack || reached)}
              setNextLabel={reached ? `Next: ${row.cue.stackName} ${row.cue.label}` : undefined}
              coverPages={coverPages}
              onCueClick={onCueClick}
              onToggleExpanded={onToggleExpanded}
              onSetStandby={onSetStandby}
              onRemoveAnchor={onRemoveAnchor}
              onEditCue={onEditCue}
              onRequestUnlock={onRequestUnlock}
              onRenameCue={onRenameCue}
              onRenumberCue={onRenumberCue}
              onRenoteCue={onRenoteCue}
            />
          )
          // flow-root keeps each card's margins inside, so the line runs unbroken down the tail.
          return follow == null ? (
            card
          ) : (
            <div key={entryId} data-follow-tail className="ml-3 flow-root border-l-2 border-border pl-1.5">
              {card}
            </div>
          )
        })}
      </div>
    </div>
  )
}
