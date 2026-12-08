import { useMemo, useState } from 'react'
import { useNavigate } from 'react-router'
import { Download } from 'lucide-react'
import { toast } from 'sonner'
import type { ShowRun } from '@/api/showTimeApi'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { SheetPage } from '@/components/sheet/SheetPage'
import { Button } from '@/components/ui/button'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { useNarrowContainer } from '@/hooks/useContainerBand'
import { useSecondTickWhile } from '@/lib/secondTicker'
import { formatDuration, runKindLabel } from '@/lib/showTime'
import {
  RUN_FILTERS,
  filterRuns,
  runDate,
  runSlot,
  runTitle,
  runTotals,
  runsCsv,
  showRunsPath,
  type RunFilter,
} from '@/lib/showRuns'
import { cn } from '@/lib/utils'
import { useShowRunsQuery, useShowTime } from '@/store/showTime'
import { RunBarView } from './RunBarView'
import { RunReport } from './RunReport'

/** Below this width the list is a picker above the report. */
const PHONE_WIDTH = 600

/**
 * **Runs**: the show's stored runs, newest first, filtered by type,
 * beside the selected run's report. A run not recorded has no row, so it is never listed. On a
 * phone the list is a picker over the report.
 */
export function ShowRunsView({
  projectId,
  projectName,
  runUuid,
}: {
  projectId: number
  projectName: string
  runUuid: string | null
}) {
  const navigate = useNavigate()
  const { data: runs, isLoading, isError } = useShowRunsQuery(projectId)
  const live = useShowTime(projectId)
  const [filter, setFilter] = useState<RunFilter>('all')
  const [setWidthRef, phone] = useNarrowContainer(PHONE_WIDTH)

  const all = useMemo(() => runs ?? [], [runs])
  const listed = useMemo(() => filterRuns(all, filter), [all, filter])
  const selected = listed.find((r) => r.uuid === runUuid) ?? listed[0] ?? null
  const isLive = (run: ShowRun) => live.runId === run.uuid && live.running && !live.cameDown
  const nowMs = useSecondTickWhile(all.some((r) => r.endedAt == null))
  const select = (uuid: string) => navigate(showRunsPath(projectId, uuid), { replace: runUuid == null })

  const exportCsv = () => {
    const blob = new Blob([runsCsv(all, nowMs)], { type: 'text/csv' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `${projectName} runs.csv`
    a.style.display = 'none'
    document.body.appendChild(a)
    a.click()
    a.remove()
    // Safari reads the blob after click() returns.
    setTimeout(() => URL.revokeObjectURL(url), 40_000)
    toast.success(`Exported ${all.length} run${all.length === 1 ? '' : 's'}`)
  }

  const filters = (
    <div role="radiogroup" aria-label="Run types" className="flex flex-wrap gap-1">
      {RUN_FILTERS.map(({ filter: f, label }) => (
        <Button
          key={f}
          role="radio"
          aria-checked={filter === f}
          size="sm"
          variant={filter === f ? 'secondary' : 'ghost'}
          className="h-7 px-2.5"
          onClick={() => setFilter(f)}
        >
          {label}
        </Button>
      ))}
    </div>
  )

  return (
    <SheetPage>
      <SheetPage.Header>
        <Breadcrumbs projectName={projectName} currentPage="Show runs" onCurrentPageClick={() => navigate(`/projects/${projectId}/show`)} />
        <div className="flex-1" />
        <Button variant="outline" size="sm" onClick={exportCsv} disabled={all.length === 0}>
          <Download className="size-3.5" />
          Export all runs (CSV)
        </Button>
      </SheetPage.Header>
      <div ref={setWidthRef} className="flex min-h-0 flex-1">
        {isLoading ? (
          <SheetPage.Empty loading />
        ) : isError ? (
          <SheetPage.Empty className="text-destructive">Could not load the runs</SheetPage.Empty>
        ) : all.length === 0 ? (
          <SheetPage.Empty>No runs yet. Each Start of the show records one, unless it is not recorded.</SheetPage.Empty>
        ) : phone ? (
          <div className="relative flex min-h-0 flex-1 flex-col overflow-y-auto overscroll-contain">
            <div className="space-y-2 border-b px-3 py-2">
              {filters}
              <Select value={selected?.uuid ?? ''} onValueChange={select}>
                <SelectTrigger aria-label="Run" className="w-full">
                  <SelectValue placeholder="No runs of this type" />
                </SelectTrigger>
                <SelectContent>
                  {listed.map((run) => (
                    <SelectItem key={run.uuid} value={run.uuid}>
                      {runTitle(run)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>
            {selected != null && (
              <RunReport key={selected.uuid} projectId={projectId} run={selected} runs={all} nowMs={nowMs} live={isLive(selected)} phone />
            )}
          </div>
        ) : (
          <>
            <nav aria-label="Runs" className="flex w-80 shrink-0 flex-col border-r">
              <div className="border-b px-3 py-2">{filters}</div>
              <ul className="relative min-h-0 flex-1 overflow-y-auto overscroll-contain">
                {listed.length === 0 && <li className="px-3 py-4 text-xs text-muted-foreground">No runs of this type.</li>}
                {listed.map((run) => (
                  <RunListItem
                    key={run.uuid}
                    run={run}
                    nowMs={nowMs}
                    selected={run.uuid === selected?.uuid}
                    live={isLive(run)}
                    onSelect={() => select(run.uuid)}
                  />
                ))}
              </ul>
            </nav>
            <div className="relative min-h-0 flex-1 overflow-y-auto overscroll-contain">
              {selected != null && (
                <RunReport key={selected.uuid} projectId={projectId} run={selected} runs={all} nowMs={nowMs} live={isLive(selected)} />
              )}
            </div>
          </>
        )}
      </div>
    </SheetPage>
  )
}

function RunListItem({
  run,
  nowMs,
  selected,
  live,
  onSelect,
}: {
  run: ShowRun
  nowMs: number
  selected: boolean
  live: boolean
  onSelect: () => void
}) {
  const { runningMs } = runTotals(run, nowMs)
  return (
    <li>
      <button
        type="button"
        data-run={run.uuid}
        aria-current={selected ? 'true' : undefined}
        onClick={onSelect}
        className={cn('flex w-full flex-col gap-1.5 border-b px-3 py-2 text-left hover:bg-muted/60', selected && 'bg-muted')}
      >
        <span className="flex items-baseline gap-2 text-sm">
          <span className="font-medium">{runDate(run)}</span>
          <span className="text-muted-foreground">{runSlot(run)}</span>
          <span className="flex-1" />
          <span className="tabular-nums">{runningMs != null ? formatDuration(runningMs) : '—'}</span>
        </span>
        <span className="flex items-center gap-2 text-xs text-muted-foreground">
          <span>{runKindLabel(run.kind)}</span>
          {live && <span className="font-semibold text-green-600 dark:text-green-400">Live</span>}
          {run.endedBy === 'STOPPED' && <span>Stopped</span>}
        </span>
        <RunBarView run={run} nowMs={nowMs} />
      </button>
    </li>
  )
}
