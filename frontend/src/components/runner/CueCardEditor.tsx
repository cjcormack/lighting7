import { ChevronRight, Check, GripVertical } from 'lucide-react'
import { useSortable } from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import { Badge } from '@/components/ui/badge'
import { cn } from '@/lib/utils'
import { targetKey } from '@/lib/targetKey'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { UNSAVED_EDGE_CLASS } from '@/hooks/useShowStacks'
import { isUnsavedId, type CueRowPatch } from '@/lib/showEdits/showEdits'
import { sendShowEdit } from './sendShowEdit'
import type { CuePlace } from '@/lib/cuePlaces'
import { SharedCueChip } from './SharedCueChip'
import { CueDarkGlyph } from '@/components/cues/CueDarkGlyph'
import { CueActions } from './CueActions'
import { useCueArmLabel } from './cueGoTo'
import { InlineEditField } from '@/components/InlineEditField'
import type { CueStackCueRow } from '@/api/cueStacksApi'
import {
  formatFadeCurve,
  formatFadeDuration,
  parseFadeDuration,
} from '@/lib/cueUtils'
import {
  CueStatePip,
  CueTargetChip,
  useExpandedCue,
} from '@/components/cues/CueRowParts'
import { AUTO_CUE_NUMBER_CLASS, cueNumberCellWidth } from '@/lib/cueNumber'
import { TruncateStart } from '@/components/TruncateStart'
import { CueEditor } from '@/components/cues/editor/CueEditor'
import { useCueAutoSpan, useCueFade, type FadeSource } from '@/hooks/useCueFade'
import { useFadeRemainMs } from '@/hooks/useAnimatedProgress'
import { nextInLabel } from '@/hooks/useStackRun'
import { readTypedCueNumber, useCueNumberPlacement } from '@/components/cues/CueNumberPlacement'

interface CueCardEditorProps {
  /** A cue entry — a marker is drawn by `ShowMarkerRow`, never as a card. */
  cue: CueStackCueRow
  /** The stack the entry is in — what the actions and the entry's number and follow address. */
  stackId: number
  projectId: number
  /** Every place the cue sits, this entry's included — the shared chip reads it. */
  places?: readonly CuePlace[]
  expanded: boolean
  onToggleExpanded: () => void
  isActive?: boolean
  isStandby?: boolean
  /** This session has already run the cue — the "done" tick. */
  isDone?: boolean
  /**
   * The stack whose runner owns this row's fade — the project playhead or another running stack, or
   * null when this stack is not running.
   *
   * The row reads its own fade from that rather than being handed one: the fade is the only
   * frame-rate value on a cue row, and passing it down would re-render every row in the stack to
   * animate one. See `useCueFade`.
   */
  fadeStackId?: number | null
  /** Who times that fade: the playhead's animator, or the server for any other running stack. */
  fadeSource?: FadeSource
  /** Prompt-book reading position, e.g. "top of p. 9". */
  location?: string | null
  /** Arm this cue as the next GO. Absent where there is no transport to arm against. */
  onSetStandby?: () => void
  /**
   * Show-safe mode: no dragging, no inline edits, no destructive actions.
   *
   * Passed `disabled` straight into `useSortable` rather than unmounting the dnd context — the row
   * needs its `SortableContext` ancestor either way, and dnd-kit's own `disabled` makes a drag
   * genuinely impossible rather than merely discouraged.
   */
  locked?: boolean
  /** Lift the lock, where it is the operator's to lift — a locked cue action asks first. */
  onRequestUnlock?: () => void
  /** Duplicate's copies, by entry: the list brings the first into view. */
  onDuplicated?: (entryIds: number[]) => void
  /** Why nothing can be edited just now, though the show is unlocked: the desk has fallen behind. */
  pausedReason?: string | null
  /** A change to it is not saved yet, and saves have fallen behind. */
  unsaved?: boolean
}

/**
 * Inline-expanding cue card — the cards view's host of the cue editor (show-cue-editing plan §4.2).
 * The collapsed row is the cue summary (Q# · name · target chips · fade); opened, the cue's action
 * set sits directly under that row (`CueActions`, §5) and then `CueEditor`, the one editor the cue
 * sheet's bottom pane mounts too.
 */
export function CueCardEditor({
  cue,
  stackId,
  projectId,
  places,
  expanded,
  onToggleExpanded,
  isActive = false,
  isStandby = false,
  isDone = false,
  fadeStackId = null,
  fadeSource = 'playhead',
  location = null,
  onSetStandby,
  locked = false,
  onRequestUnlock,
  onDuplicated,
  pausedReason = null,
  unsaved = false,
}: CueCardEditorProps) {
  const readOnly = locked || pausedReason != null
  // Sorted by entry id, as the list's `SortableContext` is: rows are entries.
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
    id: cue.entryId,
    disabled: readOnly,
  })

  const sortableStyle = {
    transform: CSS.Transform.toString(transform),
    transition,
    zIndex: isDragging ? 50 : undefined,
    opacity: isDragging ? 0.5 : undefined,
  }

  const { cueData, targets } = useExpandedCue(projectId, cue.id, expanded && !isUnsavedId(cue.id), cue.entryId)
  const armLabel = useCueArmLabel(stackId)
  // An open field was typed in before any pause, so none refuses it.
  const patchCue = (patch: CueRowPatch) => {
    sendShowEdit(projectId, { op: 'cue', stackId, cueId: cue.id, patch }, { held: true }).catch(ignoreReportedError)
  }

  const targetCount = targets.length

  // Inline edits from the collapsed row — the editor header's contract: the number is the entry's,
  // the name and fade the cue's, and every field auto-saves.
  const commitName = (next: string) => {
    const trimmed = next.trim()
    if (trimmed === '') return false
    if (trimmed !== cue.name) patchCue({ name: trimmed })
  }

  const { writeNumber, dialog: numberDialog } = useCueNumberPlacement()
  const commitCueNumber = (next: string) => {
    const number = readTypedCueNumber(next)
    if (number === undefined) return false
    if (number !== (cue.cueNumber ?? null)) {
      writeNumber((placement) =>
        sendShowEdit(
          projectId,
          { op: 'entry', stackId, entryId: cue.entryId, cueId: cue.id, patch: { cueNumber: number, placement } },
          { held: true },
        ),
      )
    }
  }

  const commitFade = (next: string) => {
    const parsed = parseFadeDuration(next)
    if (parsed === undefined) return false
    if (parsed !== (cue.fadeDurationMs ?? null)) {
      patchCue({ fadeDurationMs: parsed })
    }
  }

  const fadeCurveLabel =
    cue.fadeDurationMs != null && cue.fadeDurationMs > 0 ? formatFadeCurve(cue.fadeCurve) : ''

  const { fadeProgress, fadeRemainMs } = useCueFade(fadeStackId, cue.id, cue.fadeDurationMs, cue.entryId, fadeSource)
  const isFading = fadeProgress != null
  const autoRemainMs = useFadeRemainMs(useCueAutoSpan(fadeStackId, cue.id, fadeSource, cue.entryId))

  /**
   * The row body and the chevron do different things, which is what lets one row serve a show being
   * run and a show being edited.
   *
   * The chevron always expands. The body **arms the cue for the next GO while locked** — locked is
   * the running state, where reaching for a cue means "go there next" — and expands while unlocked,
   * where reaching for a cue means "let me look at it". Unlocked, the pip is the one way to arm, so
   * a click meant to look at a cue never changes what GO fires.
   */
  const handleBodyClick = () => {
    if (locked && onSetStandby && !isActive) {
      onSetStandby()
      return
    }
    onToggleExpanded()
  }

  return (
    // The sortable's `attributes` (`role="button"`, and `aria-disabled` while locked) go on the grip,
    // the drag's activator, not on the card: on the card they made the whole of it one disabled
    // button, the action strip included, which works locked.
    <div ref={setNodeRef} style={sortableStyle} data-cue-row={cue.id} data-entry-row={cue.entryId}>
      {numberDialog}
      <div
        className={cn(
          // `@container`: the header's columns below query THIS box. They used to be viewport
          // `max-[…]:` queries against a container-measured body, and the two disagree by exactly
          // the sidebar width — so a card in the sidebar broke its columns at the wrong point.
          '@container rounded-lg border bg-muted overflow-hidden transition-colors mx-2 my-1',
          isActive && 'border-green-500/70 shadow-[0_0_0_1px_rgba(34,197,94,0.3)]',
          isStandby && !isActive && 'border-blue-500/60',
          expanded && !isActive && !isStandby && 'border-primary/40',
          unsaved && UNSAVED_EDGE_CLASS,
        )}
      >
        <div
          className={cn(
            'grid items-center gap-3 px-3 py-2.5 cursor-pointer hover:bg-muted/30 transition-colors',
            // The Q# track is `auto`, sized by the fixed-width cell inside it — see
            // `cueNumberCellWidth`. Every row in a stack resolves the same width, so the column
            // still lines up, but a stack of "Q1"–"Q40" no longer reserves room it never uses.
            'group/cue',
            // One track per child, and the child list changes with the width: the target chips are
            // hidden at/below 1000px, so that range needs its own five-track template. A template
            // with more tracks than children slides every cell one column left — which is what a
            // stale track did to the cue name when the palette bar was removed from this row.
            // Unlocked, the grip leads in its own 14px track before the pip.
            locked
              ? [
                  'grid-cols-[22px_auto_minmax(0,1fr)_auto_auto_18px]',
                  '@max-[1000px]:grid-cols-[22px_auto_minmax(0,1fr)_auto_18px]',
                  '@max-[800px]:grid-cols-[22px_auto_minmax(0,1fr)_auto_18px] @max-[800px]:gap-2',
                ]
              : [
                  'grid-cols-[14px_22px_auto_minmax(0,1fr)_auto_auto_18px]',
                  '@max-[1000px]:grid-cols-[14px_22px_auto_minmax(0,1fr)_auto_18px]',
                  '@max-[800px]:grid-cols-[14px_22px_auto_minmax(0,1fr)_auto_18px] @max-[800px]:gap-2',
                ],
          )}
          onClick={handleBodyClick}
        >
          {!locked && (
            <div
              className="grid h-full w-[14px] cursor-grab place-items-center text-muted-foreground/50 hover:text-foreground"
              data-cue-card-grip
              {...attributes}
              {...listeners}
              onClick={(e) => e.stopPropagation()}
            >
              <GripVertical className="size-4" />
            </div>
          )}
          <CueStatePip
            isActive={isActive}
            isStandby={isStandby}
            onArm={onSetStandby}
            label={armLabel(cue)}
          />

          <div
            className="font-mono text-sm font-semibold flex items-center gap-1.5 min-w-0"
            // Play icon (12px) + gap (6px) + the inline field's border/padding (6px).
            style={cueNumberCellWidth('1.5rem')}
          >
            {isDone && !isActive && (
              <Check className="size-3 shrink-0 text-muted-foreground/60" aria-label="Played" />
            )}
            <InlineEditField
              value={cue.cueNumber ?? ''}
              // Clipped at the START: the tail is what tells "Q12.25" from "Q12.5", so it is the
              // end worth keeping.
              formatDisplay={(v) => <TruncateStart text={v ? `Q${v}` : '—'} />}
              onCommit={commitCueNumber}
              ariaLabel="cue number"
              disabled={readOnly}
              placeholder="14.5"
              title={
                pausedReason != null
                  ? pausedReason
                  : cue.cueNumberAuto
                  ? 'Auto-numbered from position — click to set an explicit cue number'
                  : 'Click to edit the cue number'
              }
              // Wraps the number rather than filling the cell, so only the text itself opens the
              // editor; the rest of the cell belongs to the row and expands the cue.
              className={cn(
                'min-w-0 max-w-full px-0.5',
                cue.cueNumberAuto && AUTO_CUE_NUMBER_CLASS,
              )}
            />
          </div>

          <div className="flex min-w-0 items-center gap-1.5">
            <InlineEditField
              value={cue.name}
              onCommit={commitName}
              ariaLabel="cue name"
              disabled={readOnly}
              title={pausedReason ?? 'Click to rename'}
              // The width of the name it holds: stretched over the column, a click on the empty
              // space beside a short cue name opened the editor instead of expanding the cue.
              className={cn(
                'min-w-0 max-w-full truncate text-sm',
                isActive ? 'text-green-300 font-semibold' : isStandby ? 'text-blue-300 font-semibold' : 'font-medium',
              )}
            />
            <SharedCueChip places={places} entryId={cue.entryId} />
            <CueDarkGlyph projectId={projectId} stackId={stackId} entryId={cue.entryId} />
          </div>

          <div className="flex items-center gap-1 flex-nowrap @max-[1000px]:hidden">
            {/* Prompt-book reading position — where in the script this cue is called. Sits with the
                other row metadata rather than beside the name, which is an edit field. */}
            {location && (
              <span className="shrink-0 font-mono text-[10px] text-muted-foreground/70">
                {location}
              </span>
            )}
            {targets.slice(0, 4).map((t) => (
              <CueTargetChip key={targetKey(t)} target={t} />
            ))}
            {targetCount > 4 && (
              <Badge variant="outline" className="text-[10px] px-1.5 py-0">
                +{targetCount - 4}
              </Badge>
            )}
            {(cueData?.adHocFx.length ?? 0) > 0 && (
              <Badge
                variant="outline"
                className="text-[10px] px-1.5 py-0 border-amber-500/40 text-amber-500 bg-amber-500/10"
              >
                {cueData!.adHocFx.length} FX
              </Badge>
            )}
          </div>

          <div className="flex flex-col items-end font-mono text-xs gap-0 leading-tight shrink-0">
            {isFading ? (
              <span className="inline-flex items-center gap-1.5 rounded-full border border-amber-900 bg-amber-950/40 px-2 py-px font-mono text-[10px] font-bold tracking-[0.08em] uppercase text-amber-400">
                <span
                  className="size-1.5 rounded-full bg-amber-400"
                  style={{ animation: 'r-fade-pulse 0.9s ease-in-out infinite' }}
                />
                {((fadeRemainMs ?? 0) / 1000).toFixed(1)}s
              </span>
            ) : (
            <span className="flex items-center gap-1 text-foreground">
              <InlineEditField
                value={formatFadeDuration(cue.fadeDurationMs)}
                formatDisplay={(v) => v || 'SNAP'}
                onCommit={commitFade}
                ariaLabel="fade duration"
                placeholder="2s"
                title="Fade duration — e.g. 2s, 500ms (a bare number is seconds)"
                className="w-14 text-right"
                disabled={readOnly}
              />
              {fadeCurveLabel && (
                <span className="text-muted-foreground">{fadeCurveLabel}</span>
              )}
            </span>
            )}
            {autoRemainMs != null && !isFading ? (
              <span className="text-[9px] text-blue-500 tracking-wide tabular-nums">{nextInLabel(autoRemainMs)}</span>
            ) : (
              cue.autoAdvance && (
                <span className="text-[9px] text-blue-500 uppercase tracking-wide">
                  auto
                </span>
              )
            )}
          </div>

          {/* The chevron is its own target and always expands, in both lock modes. It has to be:
              while locked the row body arms the cue instead of expanding, so without this there is
              no way to open a card at all during a show. */}
          <button
            type="button"
            aria-label={expanded ? 'Collapse cue' : 'Expand cue'}
            aria-expanded={expanded}
            onClick={(e) => {
              e.stopPropagation()
              onToggleExpanded()
            }}
            className="flex items-center justify-center text-muted-foreground hover:text-foreground"
          >
            <ChevronRight
              className={cn('size-4 transition-transform', expanded && 'rotate-90')}
            />
          </button>
        </div>

        {/* The action set, directly under the row it acts on (show-cue-editing plan §5, §4.2),
            drawn whole whether or not the show is locked: locked, Blind edit works and the rest
            ask to unlock (D8). */}
        {expanded && (
          <div className="flex items-center border-t bg-muted/20 px-3 py-1.5" data-cue-strip={cue.entryId}>
            <CueActions
              projectId={projectId}
              host="strip"
              rows={[{ cueId: cue.id, name: cue.name, cueNumber: cue.cueNumber ?? null, entryId: cue.entryId, stackId }]}
              locked={locked}
              onRequestUnlock={onRequestUnlock}
              fromShowView
              onDuplicated={onDuplicated}
              className="min-w-0"
            />
          </div>
        )}
        {/* Then the editor (§4.2): the same `CueEditor` the cue sheet's pane mounts, so the two
            hosts cannot drift. Two cards can be open, each with its own. */}
        {expanded && (
          <div className="border-t bg-background">
            <CueEditor
              projectId={projectId}
              cueId={cue.id}
              entryId={cue.entryId}
              locked={locked}
              host="card"
              onRequestUnlock={onRequestUnlock}
            />
          </div>
        )}
      </div>
    </div>
  )
}

