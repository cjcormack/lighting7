import { useEffect, useState, type KeyboardEvent } from 'react'
import { ArrowRight, ClipboardCopy, Play, RotateCcw } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Select, SelectContent, SelectItem, SelectSeparator, SelectTrigger, SelectValue } from '@/components/ui/select'
import { cn } from '@/lib/utils'
import type { ShowRun, ShowRunKind, ShowTimeState } from '@/api/showTimeApi'
import {
  RUN_KINDS,
  TONE_CLASS,
  curtainOnShowDay,
  formatClock,
  formatDuration,
  showLogRows,
  showReportText,
  type ShowLogRow,
  type ShowTimeReadout,
} from '@/lib/showTime'
import {
  useNewShowRunMutation,
  useSetShowRecordingMutation,
  useShowRunQuery,
  useShowSettingsQuery,
  useUpdateShowRunMutation,
  useUpdateShowSettingsMutation,
} from '@/store/showTime'

/** A press in the panel that asks first, which the chip's confirm takes over from the closing panel. */
export type ShowTimeAsk = 'start-act' | 'new-run' | 'discard'

const NOT_RECORDED = 'NOT_RECORDED'
const MAX_INTERVAL_MINUTES = 240

/**
 * **Tonight** (show-time plan §4, D9–D11, D16, D17): the run's type, the big figure, a bar of the
 * evening and its log, the run's curtain and the show's interval, *Copy show report*, *Start act
 * now…*, *New run* and *All runs →*. Every write is an operator's. A run not recorded has no rows to read, so its
 * log is a line saying so; the clock still counts.
 */
export function ShowTimePanel({
  projectId,
  state,
  readout,
  nowMs,
  nextAct,
  onAsk,
  onAllRuns,
}: {
  projectId: number
  state: ShowTimeState
  readout: ShowTimeReadout
  nowMs: number
  /** The act *Start act now* would move to, null when none is left. */
  nextAct: string | null
  onAsk: (ask: ShowTimeAsk) => void
  onAllRuns: () => void
}) {
  const { currentData: run } = useShowRunQuery({ projectId, uuid: state.runId ?? '' }, { skip: state.runId == null })
  const { data: settings } = useShowSettingsQuery(projectId)
  const [updateRun] = useUpdateShowRunMutation()
  const [updateSettings] = useUpdateShowSettingsMutation()
  const [setRecording] = useSetShowRecordingMutation()
  const [newRun] = useNewShowRunMutation()

  // Down holds while the show runs, so a new run after Down still opens at once.
  const running = state.running
  const runOpen = running && state.phase !== 'DOWN'
  // A stopped run is still live, since the next Start resumes it. Once a run has come down, *Not
  // recorded* is the next Start's choice and the type is the finished run's.
  const live = state.kind != null && !state.cameDown
  const recording = live ? state.recorded : state.nextRecorded
  const selected = state.kind == null ? undefined : recording ? state.kind : NOT_RECORDED

  const onKind = (value: string) => {
    if (value === selected) return
    if (value === NOT_RECORDED) {
      if (live && state.recorded) onAsk('discard')
      else void setRecording({ projectId, recorded: false })
      return
    }
    const kind = value as ShowRunKind
    if (live && (!state.recorded || state.runId == null)) {
      void setRecording({ projectId, recorded: true, kind })
      return
    }
    // A run with no row that came down: the type is the next Start's, held by the desk.
    if (!live && state.runId == null) {
      void setRecording({ projectId, recorded: true, kind })
      return
    }
    if (state.runId != null && kind !== state.kind) void updateRun({ projectId, uuid: state.runId, kind })
    if (!live && !state.nextRecorded) void setRecording({ projectId, recorded: true })
  }

  const hasRun = state.kind != null
  const runCurtainAt = run != null ? (run.curtainAt ?? null) : state.curtainAt
  const curtain = hasRun
    ? runCurtainAt != null
      ? formatClock(Date.parse(runCurtainAt), false)
      : ''
    : (settings?.curtainTime ?? '')
  const onCurtain = (value: string) => {
    if (value === curtain) return
    if (hasRun) {
      if (run == null) return
      const at = value === '' ? null : curtainOnShowDay(Date.parse(run.startedAt), value)
      if (value !== '' && at == null) return
      void updateRun({ projectId, uuid: run.uuid, curtainAt: at == null ? '' : new Date(at).toISOString() })
    } else if (settings != null) {
      void updateSettings({ projectId, curtainTime: value === '' ? null : value, intervalLengthMs: settings.intervalLengthMs })
    }
  }

  const interval = settings?.intervalLengthMs != null ? String(Math.round(settings.intervalLengthMs / 60_000)) : ''
  const onInterval = (value: string) => {
    if (settings == null || value === interval) return
    const minutes = value === '' ? null : Number(value)
    if (minutes != null && (!Number.isInteger(minutes) || minutes <= 0 || minutes > MAX_INTERVAL_MINUTES)) {
      toast.error(`An interval is 1 to ${MAX_INTERVAL_MINUTES} minutes`)
      return
    }
    void updateSettings({ projectId, curtainTime: settings.curtainTime, intervalLengthMs: minutes == null ? null : minutes * 60_000 })
  }

  const copyReport = async () => {
    if (run == null) return
    try {
      await navigator.clipboard.writeText(showReportText(run, nowMs))
      toast.success('Show report copied')
    } catch {
      toast.error('Could not copy the show report')
    }
  }

  const onNewRun = async () => {
    if (running) return onAsk('new-run')
    try {
      await newRun(projectId).unwrap()
      toast('The next Start opens a new run')
    } catch {
      // Toasted by the middleware.
    }
  }

  return (
    <div data-show-time-panel="" className="flex flex-col">
      <div className="flex items-center gap-2 border-b px-3 py-2">
        <span className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Tonight</span>
        <div className="flex-1" />
        <Select value={selected ?? ''} onValueChange={onKind} disabled={state.kind == null}>
          <SelectTrigger size="sm" aria-label="Run type" className="min-w-40">
            <SelectValue placeholder="No run yet" />
          </SelectTrigger>
          <SelectContent align="end">
            {RUN_KINDS.map(({ kind, label }) => (
              <SelectItem key={kind} value={kind}>
                {label}
              </SelectItem>
            ))}
            <SelectSeparator />
            <SelectItem value={NOT_RECORDED}>Not recorded</SelectItem>
          </SelectContent>
        </Select>
      </div>

      <div className={cn('flex items-baseline gap-3 px-3 pt-3 tabular-nums', TONE_CLASS[readout.tone])}>
        <span className="text-xs font-semibold uppercase tracking-[.08em]">{readout.phaseName}</span>
        <span data-show-time-figure="" className="text-3xl font-semibold">
          {readout.full}
        </span>
      </div>

      {run != null ? (
        <>
          <EveningBar run={run} nowMs={nowMs} />
          <ShowLog rows={showLogRows(run)} nowMs={nowMs} />
        </>
      ) : (
        <p className="px-3 py-3 text-xs text-muted-foreground">
          {state.kind != null && !state.recorded
            ? 'Not recorded: the clock counts, and nothing of this run is kept.'
            : 'No run yet. Start the show to begin one.'}
        </p>
      )}

      <div className="grid grid-cols-2 gap-3 border-t px-3 py-3">
        <CommitField
          id="show-time-curtain"
          label={hasRun ? 'Curtain up · this performance' : 'Curtain up · kept with the show'}
          type="time"
          value={curtain}
          disabled={hasRun ? run == null : settings == null}
          onCommit={onCurtain}
        />
        <CommitField
          id="show-time-interval"
          label="Interval length · kept with the show"
          type="number"
          suffix="min"
          value={interval}
          disabled={settings == null}
          onCommit={onInterval}
        />
      </div>

      <div className="flex flex-wrap items-center gap-2 border-t px-3 py-2">
        <Button variant="outline" size="sm" onClick={() => void copyReport()} disabled={run == null}>
          <ClipboardCopy className="size-3.5" />
          Copy show report
        </Button>
        <Button variant="outline" size="sm" onClick={() => onAsk('start-act')} disabled={!runOpen || nextAct == null}>
          <Play className="size-3.5" />
          Start act now…
        </Button>
        <Button variant="outline" size="sm" onClick={() => void onNewRun()}>
          <RotateCcw className="size-3.5" />
          New run
        </Button>
        <div className="flex-1" />
        <Button variant="ghost" size="sm" onClick={onAllRuns}>
          All runs
          <ArrowRight className="size-3.5" />
        </Button>
      </div>
    </div>
  )
}

/** A field that writes when it loses focus or on Enter, not per keystroke. */
function CommitField({
  id,
  label,
  type,
  value,
  suffix,
  disabled,
  onCommit,
}: {
  id: string
  label: string
  type: 'time' | 'number'
  value: string
  suffix?: string
  disabled: boolean
  onCommit: (value: string) => void
}) {
  const [draft, setDraft] = useState(value)
  useEffect(() => setDraft(value), [value])
  const onKey = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter') e.currentTarget.blur()
  }
  return (
    <div className="flex flex-col gap-1 text-[11px] text-muted-foreground">
      <label htmlFor={id}>{label}</label>
      <span className="flex items-center gap-1.5">
        <Input
          id={id}
          type={type}
          min={type === 'number' ? 1 : undefined}
          max={type === 'number' ? MAX_INTERVAL_MINUTES : undefined}
          value={draft}
          disabled={disabled}
          onChange={(e) => setDraft(e.target.value)}
          onBlur={() => onCommit(draft.trim())}
          onKeyDown={onKey}
          className="h-8 tabular-nums"
        />
        {suffix != null && <span>{suffix}</span>}
      </span>
    </div>
  )
}

const BAR_CLASS: Record<string, string> = {
  PRE_SHOW: 'bg-blue-500/60',
  INTERVAL: 'bg-blue-500/60',
  ACT: 'bg-green-500/70',
  STOP: 'bg-muted-foreground/30',
}

/** The evening from Start to now or its end, a segment per phase and stop. */
function EveningBar({ run, nowMs }: { run: ShowRun; nowMs: number }) {
  const start = Date.parse(run.startedAt)
  const end = run.endedAt != null ? Date.parse(run.endedAt) : Math.max(nowMs, start + 1)
  const span = Math.max(1, end - start)
  const segments = run.marks.filter((m) => (m.kind === 'PHASE' && m.phase !== 'DOWN') || m.kind === 'STOP')
  return (
    <div data-evening-bar="" className="relative mx-3 mt-3 h-2 overflow-hidden rounded-full bg-muted" aria-hidden>
      {segments.map((m) => {
        const from = Date.parse(m.startedAt)
        const to = m.endedAt != null ? Date.parse(m.endedAt) : end
        return (
          <span
            key={m.uuid}
            className={cn('absolute inset-y-0', BAR_CLASS[m.kind === 'STOP' ? 'STOP' : (m.phase ?? 'ACT')])}
            style={{ left: `${((from - start) / span) * 100}%`, width: `${(Math.max(0, to - from) / span) * 100}%` }}
          />
        )
      })}
    </div>
  )
}

/** Tonight's log: each phase and stop, its scenes under its act. */
function ShowLog({ rows, nowMs }: { rows: ShowLogRow[]; nowMs: number }) {
  if (rows.length === 0) return <p className="px-3 py-3 text-xs text-muted-foreground">Nothing timed yet.</p>
  return (
    <div className="max-h-64 overflow-y-auto overscroll-contain px-3 pt-2 pb-3">
      <table className="w-full text-xs tabular-nums">
        <thead className="text-[10px] uppercase tracking-wide text-muted-foreground">
          <tr>
            <th className="py-1 text-left font-semibold">Phase</th>
            <th className="py-1 text-left font-semibold">Start</th>
            <th className="py-1 text-left font-semibold">End</th>
            <th className="py-1 text-right font-semibold">Length</th>
            <th className="py-1 pl-2 text-left font-semibold">Against</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => {
            const scene = row.kind === 'SCENE'
            const isDown = row.kind === 'PHASE' && row.phase === 'DOWN'
            return (
              <tr key={row.uuid} data-log-row={row.kind} className={cn(scene && 'text-muted-foreground')}>
                <td className={cn('py-0.5 pr-2', scene ? 'pl-3' : 'font-medium')}>{row.name}</td>
                <td className="py-0.5 pr-2">{formatClock(row.startedAtMs, false)}</td>
                <td className="py-0.5 pr-2">{isDown ? '' : row.endedAtMs != null ? formatClock(row.endedAtMs, false) : '—'}</td>
                <td className="py-0.5 text-right">{isDown ? '' : formatDuration((row.endedAtMs ?? nowMs) - row.startedAtMs)}</td>
                <td className="py-0.5 pl-2 text-muted-foreground">{row.against ?? (row.endedAtMs == null && !isDown ? 'running' : '')}</td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </div>
  )
}
