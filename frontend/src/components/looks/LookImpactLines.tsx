import { plural } from '@/components/programmer/writeToasts'
import { cn } from '@/lib/utils'
import type { LookImpact, LookImpactCue } from '@/api/looksApi'

type Impact = Pick<LookImpact, 'changed' | 'kept'>

/** Whether any other cue has a stake in the write. */
export function reachesCues(impact: Impact): boolean {
  return impact.changed.length > 0 || impact.kept.length > 0
}

/** *3 other cues change, 1 of them running now. 2 keep what they have.* [every] where no cue was left out of the count. */
export function impactSummary({ changed, kept }: Impact, every = false): string {
  const noun = every ? 'cue' : 'other cue'
  const running = changed.filter((cue) => cue.running).length
  const changes =
    changed.length === 0
      ? `No ${noun} changes.`
      : `${plural(changed.length, noun)} ${changed.length === 1 ? 'changes' : 'change'}` +
        (running === 0 ? '.' : changed.length === 1 ? ', and it is running now.' : `, ${running} of them running now.`)
  if (kept.length === 0) return changes
  return `${changes} ${kept.length} ${kept.length === 1 ? 'keeps what it has' : 'keep what they have'}.`
}

/** Why a cue keeps what it has: *its own values*, *Special is above*. */
export function keptReason(cue: LookImpactCue): string {
  const above = cue.keptByLayers.length > 0 ? `${cue.keptByLayers.join(', ')} ${cue.keptByLayers.length === 1 ? 'is' : 'are'} above` : null
  return [cue.keptByOwn ? 'its own values' : null, above].filter((part) => part != null).join(' · ')
}

/** What a write to a Look does to the cues using it: the counts, then the cues by name. */
export function LookImpactLines({ impact, every, className }: { impact: Impact; every?: boolean; className?: string }) {
  return (
    <div data-look-impact className={cn('space-y-1.5 text-sm', className)}>
      <p>{impactSummary(impact, every)}</p>
      <CueNames title="Change" cues={impact.changed} detail={(cue) => [cue.values > 0 ? plural(cue.values, 'value') : null, cue.running ? 'running' : null]} />
      <CueNames title="Keep what they have" cues={impact.kept} detail={(cue) => [keptReason(cue)]} />
    </div>
  )
}

function CueNames({
  title,
  cues,
  detail,
}: {
  title: string
  cues: readonly LookImpactCue[]
  detail: (cue: LookImpactCue) => (string | null)[]
}) {
  if (cues.length === 0) return null
  return (
    <div>
      <p className="text-xs font-medium text-muted-foreground">{title}</p>
      <ul className="max-h-32 overflow-y-auto overscroll-contain text-xs">
        {cues.map((cue) => {
          const words = detail(cue).filter((part) => part)
          return (
            <li key={cue.cueId} className="flex min-w-0 items-baseline gap-1.5 py-0.5">
              {cue.cueNumber && <span className="shrink-0 tabular-nums">{cue.cueNumber}</span>}
              <span className="truncate">{cue.cueName}</span>
              {words.length > 0 && <span className="ml-auto shrink-0 text-muted-foreground">{words.join(' · ')}</span>}
            </li>
          )
        })}
      </ul>
    </div>
  )
}
