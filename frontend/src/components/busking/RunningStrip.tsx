import { useMemo, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { Play, Square, StepBack } from 'lucide-react'
import { cn } from '@/lib/utils'
import { Button } from '@/components/ui/button'
import type { CueStack } from '@/api/cueStacksApi'
import { isBuskStack } from '@/lib/runningOrder'
import { useAnimatedProgress, useFadeRemainMs } from '@/hooks/useAnimatedProgress'
import { nextShortLabel, remainLabel, stackRunPositionLabel, useStackRun, type StackRun } from '@/hooks/useStackRun'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { useShowViewPath } from '@/lib/showPosition'
import {
  useActivateCueStackMutation,
  useAdvanceCueStackMutation,
  useDeactivateCueStackMutation,
  useProjectCueStackListQuery,
  useProjectProgramStateQuery,
} from '@/store/cueStacks'
import { stackPadCueLabel } from './stackPad'

/**
 * The **Running** strip: one card per live stack, busk stacks first and the playhead last, so
 * "what is running?" has one answer. The *Running* overview panel draws it, and so does the busk
 * view where that panel cannot be drawn (Immersive, a phone) on a page without a Running bank; a
 * Running bank draws the same cards (`RunningBank`). Each card reads its stack through
 * `useStackRun`, the run state the backend already broadcasts (P3).
 *
 * Nothing is drawn while nothing runs.
 */
export function RunningStrip({
  projectId,
  className,
  whenEmpty,
}: {
  projectId: number
  className?: string
  /** Drawn in the strip's place while nothing runs: an overview panel the operator opened says so. */
  whenEmpty?: ReactNode
}) {
  const controls = useRunningControls(projectId)
  return <RunningStripView className={className} whenEmpty={whenEmpty} {...controls} />
}

/** The live stacks and what a card's buttons send, for a host drawing cards. */
export interface RunningControls {
  stacks: readonly CueStack[]
  playheadStackId: number | null
  onGo: (stackId: number) => void
  onBack: (stackId: number) => void
  onRelease: (stackId: number) => void
  onShowView: () => void
}

/**
 * A card's GO, Back and Release are the stack's own. GO starts the stack if the list has it stopped
 * and advances it otherwise, the branch the Show view's GO makes; Back and Release are the requests a
 * stack pad's menu sends. The playhead's card carries no transport (P2): it links to the Show view,
 * where the show's GO is.
 */
export function useRunningControls(projectId: number): RunningControls {
  const navigate = useNavigate()
  const showPath = useShowViewPath(projectId)
  const { data: stacks } = useProjectCueStackListQuery(projectId)
  const { data: programState } = useProjectProgramStateQuery(projectId)
  const [activateStack] = useActivateCueStackMutation()
  const [advanceStack] = useAdvanceCueStackMutation()
  const [deactivateStack] = useDeactivateCueStackMutation()
  const playheadStackId = programState?.activeStackId ?? null

  return useMemo(
    () => ({
      stacks: stacks ?? NO_STACKS,
      playheadStackId,
      onGo: (stackId: number) => {
        const running = stacks?.find((s) => s.id === stackId)?.activeCueId != null
        const go = running
          ? advanceStack({ projectId, stackId, direction: 'FORWARD' })
          : activateStack({ projectId, stackId })
        void go.unwrap().catch(ignoreReportedError)
      },
      onBack: (stackId: number) =>
        void advanceStack({ projectId, stackId, direction: 'BACKWARD' }).unwrap().catch(ignoreReportedError),
      onRelease: (stackId: number) =>
        void deactivateStack({ projectId, stackId }).unwrap().catch(ignoreReportedError),
      onShowView: () => navigate(showPath),
    }),
    [stacks, playheadStackId, projectId, activateStack, advanceStack, deactivateStack, navigate, showPath],
  )
}

const NO_STACKS: CueStack[] = []

export interface RunningStripViewProps extends RunningControls {
  className?: string
  whenEmpty?: ReactNode
}

/** The strip over a stack list, for a host that already holds one (and for its tests). */
export function RunningStripView({
  stacks,
  playheadStackId,
  onGo,
  onBack,
  onRelease,
  onShowView,
  className,
  whenEmpty = null,
}: RunningStripViewProps) {
  const live = useMemo(() => runningStacks(stacks, playheadStackId), [stacks, playheadStackId])
  if (live.length === 0) return whenEmpty
  return (
    <div
      data-running-strip
      aria-label="Running"
      role="region"
      className={cn('flex gap-2 overflow-x-auto overscroll-contain', className)}
    >
      {live.map((stack) => (
        <RunningCard
          key={stack.id}
          stack={stack}
          playhead={stack.id === playheadStackId}
          onGo={() => onGo(stack.id)}
          onBack={() => onBack(stack.id)}
          onRelease={() => onRelease(stack.id)}
          onShowView={onShowView}
        />
      ))}
    </div>
  )
}

/** Every live stack: busk stacks in list order, then show stacks off the playhead, then the playhead. */
export function runningStacks(stacks: readonly CueStack[], playheadStackId: number | null): CueStack[] {
  const live = stacks.filter((s) => s.type === 'STACK' && s.activeCueId != null)
  const rank = (s: CueStack) => (s.id === playheadStackId ? 2 : isBuskStack(s) ? 0 : 1)
  return live.map((s, i) => ({ s, i })).sort((a, b) => rank(a.s) - rank(b.s) || a.i - b.i).map(({ s }) => s)
}

/** Scroll [stackId]'s card under [root] into view; false when it has none. */
export function revealRunningCard(root: ParentNode | null, stackId: number): boolean {
  const card = root?.querySelector<HTMLElement>(`[data-running-stack="${stackId}"]`)
  if (card == null) return false
  card.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' })
  return true
}

/** One live stack's card: six one-line rows in a fixed 148 px, so no state resizes the strip. */
export function RunningCard({
  stack,
  playhead,
  onGo,
  onBack,
  onRelease,
  onShowView,
}: {
  stack: CueStack
  playhead: boolean
  onGo: () => void
  onBack: () => void
  onRelease: () => void
  onShowView: () => void
}) {
  const run = useStackRun(stack)
  if (run == null) return null
  const position = stackRunPositionLabel(run.position)
  const atEndGlyph = run.loop ? 'loop' : run.releaseAtEnd ? 'release at end' : run.continueAtEnd ? 'continue at end' : 'stay at end'
  return (
    <div
      data-running-stack={stack.id}
      className={cn(
        'flex h-[148px] w-[230px] shrink-0 flex-col gap-1 overflow-hidden rounded-lg border bg-card px-3 py-2',
        !playhead && 'border-green-500',
      )}
    >
      <div className="flex min-w-0 items-center gap-2 text-[13px] leading-[18px] font-semibold">
        <span
          aria-hidden
          className={cn('size-2 shrink-0 rounded-full', playhead ? 'bg-muted-foreground/50' : 'bg-green-500')}
        />
        <span className="truncate">{stack.name}</span>
      </div>
      <div className="truncate font-mono text-xs leading-4">
        {run.live != null ? stackPadCueLabel(run.live) : '—'}
        {position != null && <span className="text-muted-foreground"> · {position}</span>}
      </div>
      <div className="truncate font-mono text-[11px] leading-4 text-muted-foreground">
        {run.next != null
          ? `→ ${stackPadCueLabel(run.next)}`
          : run.atEnd === 'RELEASE'
            ? '→ release'
            : run.atEnd === 'CONTINUE' && playhead
              ? '→ next stack'
              : 'last cue'}
      </div>
      <div data-run-row className="grid h-3.5 shrink-0 grid-cols-[1fr_66px] items-center gap-2">
        <RunBar fade={run.fade} auto={run.auto} />
        <RunTime fade={run.fade} auto={run.auto} />
      </div>
      <div data-run-settings className="flex gap-1.5 overflow-hidden">
        {playhead && <Glyph>playhead</Glyph>}
        <Glyph hot={run.loop}>{atEndGlyph}</Glyph>
        {isBuskStack(stack) && <Glyph hot={run.overShow === 'REPLACES'}>{run.overShow === 'REPLACES' ? 'replaces' : 'adds'}</Glyph>}
      </div>
      <div className="mt-auto flex shrink-0 gap-1">
        {playhead ? (
          <Button size="sm" variant="outline" className="h-7 px-2.5 text-xs" onClick={onShowView}>
            Show view
          </Button>
        ) : (
          <>
            <Button size="sm" variant="outline" className="h-7 min-w-0 flex-auto shrink gap-0.5 px-1.5 has-[>svg]:px-1.5 text-xs" disabled={!run.canBack} onClick={onBack}>
              <StepBack className="size-3.5" /> Back
            </Button>
            <Button
              size="sm"
              className="h-7 min-w-0 flex-auto shrink gap-0.5 bg-green-600 px-1.5 has-[>svg]:px-1.5 text-xs text-white hover:bg-green-600/90"
              disabled={!run.canGo}
              onClick={onGo}
            >
              <Play className="size-3.5" /> GO
            </Button>
            <Button size="sm" variant="outline" className="h-7 min-w-0 flex-auto shrink gap-0.5 px-1.5 has-[>svg]:px-1.5 text-xs" onClick={onRelease}>
              <Square className="size-3.5" /> Release
            </Button>
          </>
        )}
      </div>
    </div>
  )
}

function Glyph({ hot = false, children }: { hot?: boolean; children: React.ReactNode }) {
  return (
    <span
      className={cn(
        'shrink-0 rounded border px-1.5 font-mono text-[10.5px] leading-3 whitespace-nowrap text-muted-foreground',
        hot && 'border-amber-500 text-amber-500',
      )}
    >
      {children}
    </span>
  )
}

type Spans = Pick<StackRun, 'fade' | 'auto'>

/** The live cue's fade (green) while it runs, else the auto-advance countdown (amber). */
function RunBar({ fade, auto }: Spans) {
  const fadeProgress = useAnimatedProgress(fade)
  const autoProgress = useAnimatedProgress(auto)
  const fading = fadeProgress != null && fadeProgress < 1
  const progress = fading ? fadeProgress : autoProgress != null && autoProgress < 1 ? autoProgress : null
  return (
    <div aria-hidden className="h-[3px] overflow-hidden rounded-full bg-muted">
      {progress != null && (
        <span
          data-run-bar={fading ? 'fade' : 'countdown'}
          className={cn('block h-full', fading ? 'bg-green-500' : 'bg-amber-500')}
          style={{ width: `${progress * 100}%` }}
        />
      )}
    </div>
  )
}

/**
 * The bar's slot: *2.1 s* in green while the fade runs, else *next 1.2 s* in amber while a follow
 * counts, else blank. Always drawn, so the bar keeps its width.
 */
function RunTime({ fade, auto }: Spans) {
  const fadeRemain = useFadeRemainMs(fade)
  const autoRemain = useFadeRemainMs(auto)
  const [text, tone] =
    fadeRemain != null
      ? [remainLabel(fadeRemain), 'text-green-500']
      : autoRemain != null
        ? [nextShortLabel(autoRemain), 'text-amber-500']
        : ['', '']
  return (
    <span data-run-time className={cn('truncate text-right font-mono text-[10px] tabular-nums', tone)}>
      {text}
    </span>
  )
}
