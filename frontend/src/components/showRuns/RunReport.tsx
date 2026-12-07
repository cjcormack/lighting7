import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { ChevronRight, ClipboardCopy, Trash2 } from 'lucide-react'
import { toast } from 'sonner'
import type { ShowRun, ShowRunKind } from '@/api/showTimeApi'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Textarea } from '@/components/ui/textarea'
import { RUN_KINDS, formatClock, formatCountdown, formatDuration, showReportText } from '@/lib/showTime'
import {
  againstAverage,
  runAverages,
  runReportRows,
  runTitle,
  runTotals,
  showRunsPath,
  type RunReportRow,
} from '@/lib/showRuns'
import { cn } from '@/lib/utils'
import { useIsNavAdmin } from '@/navigation'
import { useDeleteShowRunMutation, useUpdateShowRunMutation } from '@/store/showTime'
import { RunBarView } from './RunBarView'

const MAX_REPORT = 20_000

/**
 * The **run report**: the run's type, its four totals, the
 * evening's timeline, each phase with its scenes against the previews' and performances' average,
 * and the show report. Any operator sets the type and the report; deleting is an admin's.
 */
export function RunReport({
  projectId,
  run,
  runs,
  nowMs,
  live,
  phone = false,
}: {
  projectId: number
  run: ShowRun
  /** Every stored run of the show, for the averages. */
  runs: readonly ShowRun[]
  nowMs: number
  /** The run the live show is holding. */
  live: boolean
  phone?: boolean
}) {
  const navigate = useNavigate()
  const [updateRun] = useUpdateShowRunMutation()
  const [deleteRun, deleting] = useDeleteShowRunMutation()
  const isAdmin = useIsNavAdmin()
  const [asking, setAsking] = useState(false)

  const averages = useMemo(() => runAverages(runs, run.uuid), [runs, run.uuid])
  const rows = runReportRows(run, averages, nowMs)
  const totals = runTotals(run, nowMs)

  const onKind = (kind: string) => {
    if (kind !== run.kind) void updateRun({ projectId, uuid: run.uuid, kind: kind as ShowRunKind })
  }

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(showReportText(run, nowMs))
      toast.success('Run report copied')
    } catch {
      toast.error('Could not copy the run report')
    }
  }

  const remove = async () => {
    try {
      await deleteRun({ projectId, uuid: run.uuid }).unwrap()
      setAsking(false)
      navigate(showRunsPath(projectId), { replace: true })
    } catch {
      // The middleware toasts the refusal; the dialog stays.
    }
  }

  const curtain =
    totals.curtainUpMs == null
      ? '—'
      : totals.curtainLateMs == null
        ? formatClock(totals.curtainUpMs, false)
        : `${formatClock(totals.curtainUpMs, false)} ${totals.curtainLateMs < 0 ? '−' : '+'}${formatCountdown(Math.abs(totals.curtainLateMs))}`

  return (
    <section aria-label="Run report" className={cn('flex flex-col gap-4', phone ? 'p-3' : 'p-5')}>
      <header className="flex flex-wrap items-center gap-2">
        <h1 className="mr-auto text-lg font-semibold">{runTitle(run)}</h1>
        {live && <span className="text-xs font-semibold uppercase tracking-wide text-green-600 dark:text-green-400">Live</span>}
        <Select value={run.kind} onValueChange={onKind}>
          <SelectTrigger size="sm" aria-label="Run type" className="min-w-40">
            <SelectValue />
          </SelectTrigger>
          <SelectContent align="end">
            {RUN_KINDS.map(({ kind, label }) => (
              <SelectItem key={kind} value={kind}>
                {label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </header>

      <dl className={cn('grid gap-3', phone ? 'grid-cols-2' : 'grid-cols-4')}>
        <Total label="Running time" value={totals.runningMs != null ? formatDuration(totals.runningMs) : '—'} />
        <Total label="Acting time" value={formatDuration(totals.actingMs)} />
        <Total label="Interval" value={formatDuration(totals.intervalMs)} />
        <Total label="Curtain up" value={curtain} />
      </dl>

      <div className="space-y-1">
        <RunBarView run={run} nowMs={nowMs} detailed />
        <div className="flex justify-between text-[11px] tabular-nums text-muted-foreground">
          <span>Start {formatClock(Date.parse(run.startedAt), false)}</span>
          {run.curtainAt != null && <span>Curtain {formatClock(Date.parse(run.curtainAt), false)}</span>}
          <span>{run.endedAt != null ? `${run.endedBy === 'DOWN' ? 'Down' : 'Stop'} ${formatClock(Date.parse(run.endedAt), false)}` : 'Running'}</span>
        </div>
      </div>

      <PhaseTable rows={rows} phone={phone} />

      <ShowReportField
        value={run.showReport ?? ''}
        onCommit={(showReport) => void updateRun({ projectId, uuid: run.uuid, showReport })}
      />

      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" size="sm" onClick={() => void copy()}>
          <ClipboardCopy className="size-3.5" />
          Copy report
        </Button>
        <div className="flex-1" />
        {isAdmin && (
          <Button variant="outline" size="sm" className="text-destructive" onClick={() => setAsking(true)}>
            <Trash2 className="size-3.5" />
            Delete run
          </Button>
        )}
      </div>

      <Dialog open={asking} onOpenChange={(next) => !deleting.isLoading && setAsking(next)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Delete this run?</DialogTitle>
          </DialogHeader>
          <DialogDescription>{runTitle(run)} and its times are deleted on this desk and, at the next sync, everywhere.</DialogDescription>
          <DialogFooter>
            <Button variant="outline" onClick={() => setAsking(false)} disabled={deleting.isLoading}>
              Cancel
            </Button>
            <Button variant="destructive" onClick={() => void remove()} disabled={deleting.isLoading}>
              Delete
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </section>
  )
}

function Total({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-md border bg-card px-3 py-2">
      <dt className="text-[10px] font-semibold uppercase tracking-wide text-muted-foreground">{label}</dt>
      <dd className="text-xl font-semibold tabular-nums">{value}</dd>
    </div>
  )
}

/**
 * Each phase and stop, its scenes under its act, against the average. On a phone an act folds its
 * scenes until it is pressed.
 */
function PhaseTable({ rows, phone }: { rows: RunReportRow[]; phone: boolean }) {
  const [open, setOpen] = useState<ReadonlySet<string>>(new Set())
  const toggle = (uuid: string) =>
    setOpen((prev) => {
      const next = new Set(prev)
      if (next.has(uuid)) next.delete(uuid)
      else next.add(uuid)
      return next
    })
  const scale = Math.max(1, ...rows.filter((r) => r.kind !== 'SCENE').flatMap((r) => [r.lengthMs, r.averageMs ?? 0]))
  const scenesOf = (uuid: string) => rows.some((r) => r.actUuid === uuid)
  if (rows.length === 0) return <p className="text-sm text-muted-foreground">Nothing timed yet.</p>
  return (
    <table className="w-full text-sm tabular-nums">
      <thead className="text-[10px] uppercase tracking-wide text-muted-foreground">
        <tr>
          <th className="py-1 text-left font-semibold">Phase</th>
          <th className="py-1 text-left font-semibold">Cue</th>
          <th className="py-1 text-left font-semibold">Up</th>
          <th className="py-1 text-right font-semibold">Length</th>
          {!phone && <th className="w-1/4 py-1 pl-3" aria-label="Against the average" />}
          <th className="py-1 pl-3 text-right font-semibold">Against average</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => {
          const scene = row.kind === 'SCENE'
          if (scene && phone && (row.actUuid == null || !open.has(row.actUuid))) return null
          const isDown = row.kind === 'PHASE' && row.phase === 'DOWN'
          const folds = phone && row.phase === 'ACT' && scenesOf(row.uuid)
          return (
            <tr key={row.uuid} data-report-row={row.kind} className={cn('border-t', scene && 'text-muted-foreground', row.kind === 'STOP' && 'italic')}>
              <td className={cn('py-1 pr-2', scene ? 'pl-4' : 'font-medium')}>
                {folds ? (
                  <button type="button" aria-expanded={open.has(row.uuid)} onClick={() => toggle(row.uuid)} className="flex items-center gap-1">
                    <ChevronRight className={cn('size-3.5 transition-transform', open.has(row.uuid) && 'rotate-90')} aria-hidden />
                    {row.name}
                  </button>
                ) : (
                  row.name
                )}
              </td>
              <td className="py-1 pr-2">{row.cueNumber ?? ''}</td>
              <td className="py-1 pr-2">{formatClock(row.startedAtMs, false)}</td>
              <td className="py-1 text-right">{isDown ? '' : formatDuration(row.lengthMs)}</td>
              {!phone && (
                <td className="py-1 pl-3">
                  {!isDown && !scene && (
                    <div className="relative h-2 rounded-full bg-muted" aria-hidden>
                      <span
                        className={cn('absolute inset-y-0 left-0 rounded-full', row.kind === 'STOP' ? 'bg-muted-foreground/40' : row.phase === 'ACT' ? 'bg-green-500/70' : 'bg-blue-500/60')}
                        style={{ width: `${(row.lengthMs / scale) * 100}%` }}
                      />
                      {row.averageMs != null && (
                        <span data-average-tick="" className="absolute -inset-y-0.5 w-0.5 bg-foreground" style={{ left: `${(row.averageMs / scale) * 100}%` }} />
                      )}
                    </div>
                  )}
                </td>
              )}
              <td className="py-1 pl-3 text-right text-muted-foreground">
                {row.averageMs == null || row.measuredMs == null ? '' : row.open ? 'running' : againstAverage(row.measuredMs, row.averageMs)}
              </td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}

/**
 * The show report, written when it loses focus or leaves the page. While it is being edited the
 * server's value does not replace the draft.
 */
function ShowReportField({ value, onCommit }: { value: string; onCommit: (value: string) => void }) {
  const [draft, setDraft] = useState(value)
  const editing = useRef(false)
  const committed = useRef(value)
  useEffect(() => {
    committed.current = value
    if (!editing.current) setDraft(value)
  }, [value])
  const commit = (text: string) => {
    if (text === value || text === committed.current) return
    committed.current = text
    onCommit(text)
  }
  const latest = useRef(() => {})
  useEffect(() => {
    latest.current = () => commit(draft)
  })
  useEffect(() => () => latest.current(), [])
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor="show-report" className="text-xs font-semibold text-muted-foreground">
        Show report
      </label>
      <Textarea
        id="show-report"
        value={draft}
        maxLength={MAX_REPORT}
        placeholder="What happened tonight, for the next performance."
        onFocus={() => {
          editing.current = true
        }}
        onChange={(e) => setDraft(e.target.value)}
        onBlur={() => {
          editing.current = false
          commit(draft)
        }}
        className="min-h-24"
      />
    </div>
  )
}
