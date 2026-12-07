import type { ShowRun } from '@/api/showTimeApi'
import { runBar, type RunBarSegment } from '@/lib/showRuns'
import { cn } from '@/lib/utils'

const TONE: Record<RunBarSegment['tone'], string> = {
  house: 'bg-blue-500/60',
  act: 'bg-green-500/70',
  stop: 'bg-muted-foreground/40',
}

/**
 * A run from its Start to its end, or now: the house open, its acts and its stops; in the report
 * ([detailed]) taller, with each scene's start as a tick and the booked curtain as a line.
 */
export function RunBarView({ run, nowMs, detailed = false }: { run: ShowRun; nowMs: number; detailed?: boolean }) {
  const bar = runBar(run, nowMs)
  const pct = (f: number) => `${f * 100}%`
  return (
    <div
      data-run-bar=""
      className={cn('relative w-full rounded-full bg-muted', detailed ? 'h-4 overflow-visible' : 'h-1.5 overflow-hidden')}
      aria-hidden
    >
      {bar.segments.map((s) => (
        <span
          key={s.uuid}
          data-segment={s.tone}
          className={cn('absolute inset-y-0', TONE[s.tone])}
          style={{ left: pct(s.from), width: pct(s.width) }}
        />
      ))}
      {detailed &&
        bar.sceneTicks.map((at, i) => (
          <span key={i} data-scene-tick="" className="absolute inset-y-0.5 w-px bg-background/80" style={{ left: pct(at) }} />
        ))}
      {detailed && bar.curtainAt != null && (
        <span data-curtain="" className="absolute -inset-y-1 w-0.5 bg-foreground" style={{ left: pct(bar.curtainAt) }} />
      )}
    </div>
  )
}
