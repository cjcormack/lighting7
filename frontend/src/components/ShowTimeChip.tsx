import { useMemo, useState } from 'react'
import { useNavigate } from 'react-router'
import { CircleOff, Clock, Hourglass, Timer } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { cn } from '@/lib/utils'
import { useSecondTick } from '@/lib/secondTicker'
import { TONE_CLASS, actTitles, formatClock, nextActTitle, showTimeReadout } from '@/lib/showTime'
import { showRunsPath } from '@/lib/showRuns'
import {
  useNewShowRunMutation,
  useSetShowRecordingMutation,
  useShowActs,
  useShowTime,
  useStartActNowMutation,
} from '@/store/showTime'
import { ShowTimePanel, type ShowTimeAsk } from './ShowTimePanel'

const LABEL = 'text-[10px] font-semibold uppercase tracking-[.08em]'

/**
 * The **show time chip** (D1, D2, §4): current time on the left, show time on the right, in
 * `ShowHeader` after the view's actions on all four live views and the phone runner. It draws in a
 * slot of its own that takes only the room the header's other controls leave, so it gives way before
 * Start/Stop is pushed off the row; its rungs follow the slot's width: both readouts named from 320px,
 * glyphs from 272px, no seconds on the clock from 176px, stacked under that, the show half alone under
 * 96px, and nothing under 80px while counting (48px stopped, the clock alone). A press opens the
 * panel, which owns tonight's run.
 *
 * Every chip in the window reads one second tick (`useSecondTick`), so four mounted views run one timer.
 */
export function ShowTimeChip({ projectId, className }: { projectId: number; className?: string }) {
  const state = useShowTime(projectId)
  const acts = useShowActs(projectId)
  const nowMs = useSecondTick()
  const titles = useMemo(() => actTitles(acts), [acts])
  const r = showTimeReadout(state, nowMs, titles)
  const navigate = useNavigate()
  const [open, setOpen] = useState(false)
  const [ask, setAsk] = useState<ShowTimeAsk | null>(null)
  const [startAct, startingAct] = useStartActNowMutation()
  const [newRun, startingRun] = useNewShowRunMutation()
  const [setRecording, discarding] = useSetShowRecordingMutation()

  const running = state.running
  const unrecorded = state.kind != null && !state.recorded
  const clock = formatClock(nowMs)
  const clockShort = formatClock(nowMs, false)
  const label = `Current time ${clockShort}; show time: ${r.spoken}${unrecorded ? '; not recorded' : ''}`
  const tone = TONE_CLASS[r.tone]
  const Glyph = r.tone === 'down' || r.tone === 'over' ? Hourglass : Timer
  const nextAct = nextActTitle(state, acts)

  const onAllRuns = () => {
    setOpen(false)
    navigate(showRunsPath(projectId, state.runId ?? undefined))
  }
  const onAsk = (next: ShowTimeAsk) => {
    setOpen(false)
    setAsk(next)
  }
  const confirm = async () => {
    try {
      if (ask === 'start-act') await startAct(projectId).unwrap()
      if (ask === 'new-run') {
        await newRun(projectId).unwrap()
        toast('A new run is open')
      }
      if (ask === 'discard') await setRecording({ projectId, recorded: false }).unwrap()
      setAsk(null)
    } catch {
      // The middleware toasts the refusal; the dialog stays for a retry.
    }
  }
  const busy = startingAct.isLoading || startingRun.isLoading || discarding.isLoading

  return (
    <div data-show-time-slot="" className={cn('@container flex min-w-0 justify-end overflow-x-clip', className)}>
      <Popover open={open} onOpenChange={setOpen}>
        <PopoverTrigger asChild>
          <button
            type="button"
            data-show-time-chip=""
            data-tone={r.tone}
            aria-label={label}
            title={label}
            className={cn(
              'hidden h-7 min-w-0 max-w-full items-center gap-2 overflow-hidden rounded-md border bg-card px-2 tabular-nums shadow-sm hover:bg-muted/60 @[176px]:px-2.5',
              running ? '@[80px]:inline-flex' : '@[48px]:inline-flex',
            )}
          >
            {/* Stacked: the clock over the phase and its figure, the figure alone when narrower; stopped, the clock alone. */}
            <span data-rung="stacked" className="flex flex-col items-start text-[11px] font-semibold leading-[1.15] @[176px]:hidden">
              <span className={cn(running && 'hidden @[96px]:inline')}>{clockShort}</span>
              {running && (
                <span className={cn('flex items-center gap-1 whitespace-nowrap', tone)}>
                  {r.phaseShort} {r.signedValue}
                  {unrecorded && <CircleOff className="size-2.5" aria-hidden />}
                </span>
              )}
            </span>

            <span data-rung="clock" className="hidden shrink-0 items-center gap-1.5 @[176px]:flex">
              <span className={cn(LABEL, 'hidden text-muted-foreground @[320px]:inline')}>Time</span>
              <Clock className="hidden size-3.5 text-muted-foreground @[272px]:inline @[320px]:hidden" aria-hidden />
              <span className="hidden text-[13px] font-semibold @[272px]:inline">{clock}</span>
              <span className="text-[13px] font-semibold @[272px]:hidden">{clockShort}</span>
            </span>
            <span className="hidden h-3.5 w-px shrink-0 bg-border @[176px]:block" aria-hidden />
            {/* The show half keeps a width at each rung, so the chip holds its size as the phase changes. */}
            <span
              data-rung="show"
              className={cn(
                'hidden min-w-0 items-center gap-1.5 @[176px]:flex @[176px]:min-w-[4.5rem] @[272px]:min-w-[8.5rem] @[320px]:min-w-[11rem]',
                tone,
              )}
            >
              {running && <Glyph className="size-3.5 shrink-0 @[320px]:hidden" aria-hidden />}
              <span className={cn(LABEL, 'hidden min-w-0 truncate @[272px]:block')}>{r.phaseName}</span>
              <span className="hidden shrink-0 text-[13px] font-semibold @[320px]:inline">{r.full}</span>
              <span className="shrink-0 text-[13px] font-semibold @[320px]:hidden">{r.signedValue}</span>
              {unrecorded && <CircleOff data-not-recorded="" className="size-3.5 shrink-0 text-muted-foreground" aria-hidden />}
            </span>
          </button>
        </PopoverTrigger>
        <PopoverContent align="end" className="w-[26rem] max-w-[calc(100vw-1rem)] p-0">
          <ShowTimePanel projectId={projectId} state={state} readout={r} nowMs={nowMs} nextAct={nextAct} onAsk={onAsk} onAllRuns={onAllRuns} />
        </PopoverContent>
      </Popover>

      <Dialog open={ask != null} onOpenChange={(next) => !busy && !next && setAsk(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>
              {ask === 'start-act' && `Start ${nextAct ?? 'the next act'} now?`}
              {ask === 'new-run' && 'Start a new run?'}
              {ask === 'discard' && 'Discard this run’s times?'}
            </DialogTitle>
          </DialogHeader>
          <DialogDescription>
            {ask === 'start-act' &&
              `Show time moves to ${nextAct ?? 'the next act'} as though its first cue had been GOed. No cue fires.`}
            {ask === 'new-run' &&
              (state.phase === 'DOWN'
                ? 'Tonight’s run has come down. A new run starts now.'
                : 'Tonight’s run ends as stopped, and a new run starts now.')}
            {ask === 'discard' && 'The clock keeps counting, but nothing of this run is kept.'}
          </DialogDescription>
          <DialogFooter>
            <Button variant="outline" onClick={() => setAsk(null)} disabled={busy}>
              {ask === 'discard' ? 'Keep recording' : 'Cancel'}
            </Button>
            <Button variant={ask === 'discard' ? 'destructive' : 'default'} onClick={() => void confirm()} disabled={busy}>
              {ask === 'start-act' && `Start ${nextAct ?? 'act'}`}
              {ask === 'new-run' && 'New run'}
              {ask === 'discard' && 'Discard'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}
