import type { PointerEvent } from 'react'
import { Blinds } from 'lucide-react'
import { cn } from '@/lib/utils'
import type { CueAnchorDto, Rect } from '../../api/promptBooksApi'
import type { FollowTail } from '../../lib/promptBook/followers'
import { MARKER_LANE_X, isLineRegion, marginRailStyle, rectToStyle } from '../../lib/promptBook/geometry'

/**
 * A cue's run status, driving the anchor's colour language (mirrors the Run view):
 * live=green, next=blue, standby=amber, done=grey. `next` is the cue armed to fire
 * on the next GO; everything after it that hasn't fired is `standby`.
 */
export type CueRunStatus = 'live' | 'next' | 'standby' | 'done'

/** Per-status treatment. Wash reads as a highlighter over the white PDF page. */
const statusStyles: Record<CueRunStatus, { band: string; wash: string; chip: string; glyph: string }> = {
  live: { band: 'bg-emerald-500', wash: 'bg-emerald-400/20', chip: 'bg-emerald-500 text-white', glyph: 'text-emerald-600' },
  next: { band: 'bg-sky-500', wash: 'bg-sky-400/20', chip: 'bg-sky-500 text-white', glyph: 'text-sky-600' },
  standby: { band: 'bg-amber-500', wash: 'bg-amber-400/15', chip: 'bg-amber-500 text-white', glyph: 'text-amber-600' },
  done: { band: 'bg-slate-400', wash: 'bg-slate-400/10', chip: 'bg-slate-500 text-white', glyph: 'text-slate-500' },
}

const followerCount = (count: number) => (count === 1 ? '1 cue follows' : `${count} cues follow`)

/**
 * On-page highlighter wash over the cued line(s). Non-interactive — the drag
 * handle and label live in the margin (see {@link CueMarginMarker}). A line anchor
 * (one rect of height 0, prompt-book navigation plan D12) draws as a rule in the
 * status colour across the text block instead.
 */
export function CueWash({
  rects,
  status,
  isLive,
}: {
  rects: Rect[]
  status: CueRunStatus
  isLive: boolean
}) {
  const s = statusStyles[status]
  if (isLineRegion(rects)) {
    return (
      <div
        data-anchor-line
        style={{ ...rectToStyle(rects[0]), height: 2, marginTop: -1 }}
        className={cn(
          'rounded-full',
          s.band,
          isLive && 'shadow-[0_0_0_1px_rgba(16,185,129,0.5),0_0_10px_rgba(16,185,129,0.45)]',
        )}
      />
    )
  }
  return (
    <>
      {rects.map((rect, i) => (
        <div
          key={i}
          style={rectToStyle(rect)}
          className={cn(
            'rounded-sm',
            s.wash,
            isLive && 'shadow-[0_0_0_1px_rgba(16,185,129,0.5),0_0_14px_rgba(16,185,129,0.3)]',
          )}
        />
      ))}
    </>
  )
}

/**
 * Cue marker in the fixed left-margin rail: a solid colour accent band the height
 * of the cued region, with the cue chip beside it (overflowing left into the paper
 * gutter). Anchored to {@link MARKER_LANE_X} so every cue/cut marker lines up
 * vertically, independent of where each region's text starts. This is the drag
 * handle when unlocked; the live cue's chip pulses and shows a status dot.
 *
 * **A cue that moves scenery carries a `Blinds` glyph** between its chip and its band
 * (scenery-programmer plan D14) — the DSM reads *LX 14 + fly* where the call is written. Hovering
 * it lists the changes ([scenery], one per line, the rail card's own lines, its followers' named by
 * cue); a tap opens the cue's card in the rail ([onSceneryClick]). It takes its press whether the
 * marker is locked or not, and never starts the marker's drag; [inert], a drawing tool or a placing
 * armed, lets a press through to the page.
 *
 * **A cue that starts a follow sequence counts its followers** on the chip, `Q12 +2`: they have no
 * anchors of their own. Hovering lists them with their delays and a tap opens the cue's card, the
 * same press rules as the glyph.
 */
export function CueMarginMarker({
  anchor,
  label,
  rects,
  status,
  hasWarning,
  locked,
  inert,
  dragging,
  laneX = MARKER_LANE_X,
  onPointerDown,
  scenery,
  onSceneryClick,
  followers,
  onFollowersClick,
}: {
  anchor: CueAnchorDto
  /** Live cue label from the cue stack; falls back to the anchor's cached label. */
  label: string | null
  rects: Rect[]
  status: CueRunStatus
  hasWarning: boolean
  locked: boolean
  /** The page is being drawn on, so the marker's own buttons stand aside as well. */
  inert: boolean
  dragging: boolean
  /** Normalized x of the shared margin rail (just left of the page's text block). */
  laneX?: number
  onPointerDown: (e: PointerEvent<HTMLDivElement>) => void
  /** The cue's scenery changes, one per line — present only when it moves something. */
  scenery?: string
  /** Open the cue's card in the rail: the glyph's tap. */
  onSceneryClick?: () => void
  /** The cues that follow this one — present only when it starts a sequence. */
  followers?: FollowTail
  /** Open the cue's card in the rail: the follower count's tap. */
  onFollowersClick?: () => void
}) {
  const s = statusStyles[status]
  const isLive = status === 'live'
  return (
    <div
      data-anchor-cue={anchor.cueId}
      data-anchor-entry={anchor.entryId}
      onPointerDown={onPointerDown}
      title={locked ? undefined : 'Drag to nudge — re-anchor by selecting the new text'}
      // Right edge sits in the shared margin lane just left of the text; the box
      // grows leftward to fit the chip, overflowing into the paper gutter.
      style={marginRailStyle(rects, laneX)}
      className={cn(
        'flex items-start',
        locked ? 'pointer-events-none' : 'pointer-events-auto cursor-grab',
        dragging && 'cursor-grabbing',
      )}
    >
      <span className="relative mr-1 inline-flex">
        {isLive && (
          <span
            aria-hidden
            className="pointer-events-none absolute -inset-[3px] rounded-[calc(var(--radius-md)+3px)] bg-green-400/20"
            style={{ animation: 'r-chip-pulse 1.6s ease-in-out infinite' }}
          />
        )}
        <span
          className={cn(
            'relative inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 font-mono text-[11px] leading-none font-bold whitespace-nowrap',
            hasWarning ? 'bg-red-500 text-white' : s.chip,
            !isLive && 'shadow-sm',
          )}
        >
          {isLive && <span className="size-1 rounded-full bg-white/90" />}
          {label ?? `#${anchor.cueId}`}
          {followers != null && (
            <button
              type="button"
              data-follow-count={anchor.cueId}
              title={`Follows on:\n${followers.summary}`}
              aria-label={`${followerCount(followers.entryIds.length)} ${label ?? `cue ${anchor.cueId}`}: ${followers.summary.split('\n').join(', ')} — open its card`}
              onPointerDown={(e) => e.stopPropagation()}
              onClick={(e) => {
                e.stopPropagation()
                onFollowersClick?.()
              }}
              className={cn(
                inert ? 'pointer-events-none' : 'pointer-events-auto',
                '-my-0.5 cursor-pointer rounded px-0.5 py-0.5 font-medium opacity-90 hover:bg-white/20',
              )}
            >
              +{followers.entryIds.length}
            </button>
          )}
          {hasWarning && ' ▲'}
        </span>
      </span>
      {scenery != null && (
        <button
          type="button"
          data-scenery-glyph={anchor.cueId}
          title={`Scenery on GO:\n${scenery}`}
          aria-label={`${label ?? `Cue ${anchor.cueId}`} moves scenery: ${scenery.split('\n').join(', ')} — open its card`}
          // Its own press in every state: the marker is click-through while locked, and a drag
          // handle while unlocked, and neither is what a tap on the glyph means.
          onPointerDown={(e) => e.stopPropagation()}
          onClick={(e) => {
            e.stopPropagation()
            onSceneryClick?.()
          }}
          className={cn(
            inert ? 'pointer-events-none' : 'pointer-events-auto',
            'mr-0.5 -my-0.5 inline-flex shrink-0 cursor-pointer items-center rounded p-0.5 hover:bg-black/10',
            s.glyph,
          )}
        >
          <Blinds className="size-3" />
        </button>
      )}
      <span
        className={cn(
          'h-full w-[3px] shrink-0 rounded-full',
          hasWarning ? 'bg-red-500' : s.band,
          isLive && 'shadow-[0_0_8px_rgba(16,185,129,0.6)]',
        )}
      />
    </div>
  )
}
