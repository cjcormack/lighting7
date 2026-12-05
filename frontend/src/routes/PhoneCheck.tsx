import { useParams } from 'react-router'
import { ChevronLeft, ChevronRight, Loader2 } from 'lucide-react'
import { PhoneShell } from '@/components/phone/PhoneShell'
import { Button } from '@/components/ui/button'
import { Slider } from '@/components/ui/slider'
import { useLiveFader } from '@/components/editor/useLiveFader'
import { CHECK_FULL, type CheckState } from '@/api/checkWsApi'
import { useLanternIndex } from '@/hooks/useLanternIndex'
import { CHECK_REASON_LABEL, checkFixtureName, checkLevelPercent } from '@/lib/check'
import { checkCardOf, type CheckCard } from '@/lib/checkCard'
import { cn } from '@/lib/utils'
import {
  setCheckLevel,
  useCheck,
  useEndCheckMutation,
  useSetCheckAloneMutation,
  useStartCheckMutation,
  useStepCheckMutation,
} from '@/store/check'
import { useVisiblePatchListQuery } from '@/store/patches'
import { useProjectListQuery } from '@/store/projects'
import { useRiggingListQuery } from '@/store/riggings'
import { useIsDeskConnected } from '@/store/status'

/**
 * `/projects/:id/phone/check`, Check: one light at a time (phone-views plan §4, D10 to D20). The desk
 * holds the check, so this view only reads its state and sends its commands: a second phone shows the
 * same one, and the light stays up when this phone goes (D17). Before the first step it offers to
 * start, or to resume where the last check stopped.
 */
export function PhoneCheck() {
  const { projectId } = useParams<{ projectId: string }>()
  const id = Number(projectId)
  const { data: projects, isError } = useProjectListQuery()
  const project = projects?.find((p) => p.id === id)

  if (projects == null || project == null) {
    return (
      <PhoneShell title="Check" checkChip={false}>
        {projects == null && !isError ? (
          <div className="flex justify-center py-8">
            <Loader2 className="size-6 animate-spin text-muted-foreground" />
          </div>
        ) : (
          <p className="py-8 text-center text-sm text-destructive">
            {isError ? 'Couldn’t load the projects' : 'Project not found'}
          </p>
        )}
      </PhoneShell>
    )
  }
  if (!project.isCurrent) {
    return (
      <PhoneShell title="Check" checkChip={false}>
        <p className="p-6 text-center text-sm text-muted-foreground" data-not-on-rig="">
          {project.name} isn&rsquo;t on the rig. Check brings up the rig that&rsquo;s live.
        </p>
      </PhoneShell>
    )
  }
  return <CheckOnRig projectId={id} />
}

function CheckOnRig({ projectId }: { projectId: number }) {
  const check = useCheck()
  const connected = useIsDeskConnected()
  const { data: patches } = useVisiblePatchListQuery(projectId)
  const { data: riggings } = useRiggingListQuery(projectId)
  const lanterns = useLanternIndex()
  const [step, { isLoading: stepping }] = useStepCheckMutation()

  const card = check.active ? checkCardOf(check, patches, riggings, lanterns) : null
  const name = checkFixtureName(check, patches)
  const position = check.current != null ? check.list.indexOf(check.current) + 1 : 0
  const atStart = position <= 1
  const atEnd = position === check.list.length
  const canStep = check.active && connected && !stepping

  return (
    <PhoneShell
      checkChip={false}
      title="Check"
      lostLine={check.active && name != null ? `${name} stays up.` : null}
      footer={
        check.active && (
          <div className="flex gap-2 p-2" data-check-foot="">
            <Button
              variant="outline"
              className="h-14 flex-1 text-base"
              disabled={!canStep || (check.current != null && atStart)}
              onClick={() => void step({ projectId, direction: 'LAST' })}
            >
              <ChevronLeft className="size-5" /> LAST
            </Button>
            <Button
              className="h-14 flex-[2] text-base"
              disabled={!canStep || (check.current != null && atEnd)}
              onClick={() => void step({ projectId, direction: 'NEXT' })}
            >
              NEXT <ChevronRight className="size-5" />
            </Button>
          </div>
        )
      }
    >
      <div className="flex min-h-full flex-col gap-3 p-3" data-check-view="">
        {check.active ? (
          <>
            <CheckSub projectId={projectId} check={check} position={position} connected={connected} />
            {card != null ? (
              <>
                <CheckCardView card={card} />
                {check.reasons.length > 0 ? (
                  <CheckReasons check={check} />
                ) : (
                  <LevelStrip level={check.level} connected={connected} />
                )}
                <AloneRow projectId={projectId} alone={check.alone} connected={connected} />
              </>
            ) : (
              <>
                <p className="rounded-lg border bg-card p-4 text-sm text-muted-foreground" data-check-started="">
                  The check is running. NEXT brings up the first light.
                </p>
                <AloneRow projectId={projectId} alone={check.alone} connected={connected} />
              </>
            )}
          </>
        ) : (
          <CheckStart projectId={projectId} check={check} resumeName={name} connected={connected} />
        )}
      </div>
    </PhoneShell>
  )
}

/** Where the check is, its order, and *End*. */
function CheckSub({
  projectId,
  check,
  position,
  connected,
}: {
  projectId: number
  check: CheckState
  position: number
  connected: boolean
}) {
  const [end, { isLoading }] = useEndCheckMutation()
  return (
    <div className="flex items-center gap-2 text-xs text-muted-foreground">
      <span data-check-position="">
        {position > 0 ? `${position} of ${check.list.length}` : `${check.list.length} fixtures`}
      </span>
      <span>· By bar</span>
      <Button
        variant="outline"
        size="sm"
        className="ml-auto"
        disabled={!connected || isLoading}
        onClick={() => void end({ projectId })}
      >
        End
      </Button>
    </div>
  )
}

/** The fixture up. Its edge flashes on every step (D8): the card is keyed by the fixture. */
function CheckCardView({ card }: { card: CheckCard }) {
  return (
    <section
      key={card.key}
      data-check-card={card.key}
      className="flex flex-col gap-1 rounded-lg border bg-card p-4 animate-[check-step-flash_0.6s_ease-out]"
    >
      {card.place !== '' && <span className="text-xs text-muted-foreground">{card.place}</span>}
      <span className="text-xl font-semibold">{card.name}</span>
      {card.details.length > 0 && <span className="text-sm text-muted-foreground">{card.details.join(' · ')}</span>}
    </section>
  )
}

/** Why the fixture up does not show, in place of the level (D20). */
function CheckReasons({ check }: { check: CheckState }) {
  return (
    <div role="status" className="rounded-lg bg-amber-500/15 px-3 py-2 text-sm text-amber-800 dark:text-amber-300" data-check-reasons="">
      {check.reasons.map((reason) => (
        <p key={reason}>{CHECK_REASON_LABEL[reason]}</p>
      ))}
    </div>
  )
}

/** The check's level between OUT and FULL, sent as it moves (`check.level`). */
function LevelStrip({ level, connected }: { level: number; connected: boolean }) {
  const fader = useLiveFader(level, setCheckLevel)
  return (
    <div className="flex items-center gap-3" data-check-level="">
      <span className="text-[10.5px] text-muted-foreground">OUT</span>
      <Slider
        className="flex-1"
        min={0}
        max={CHECK_FULL}
        step={1}
        value={[fader.shown]}
        disabled={!connected}
        onValueChange={fader.onValueChange}
        onValueCommit={fader.onValueCommit}
        aria-label="Level"
      />
      <span className="text-[10.5px] text-muted-foreground">FULL</span>
      <span className="w-10 text-right text-sm font-semibold tabular-nums">{checkLevelPercent(fader.shown)}%</span>
    </div>
  )
}

function AloneRow({ projectId, alone, connected }: { projectId: number; alone: boolean; connected: boolean }) {
  const [setAlone, { isLoading }] = useSetCheckAloneMutation()
  return (
    <div className="flex items-center gap-2 text-sm">
      <span className="font-semibold">Alone</span>
      <span className="min-w-0 flex-1 truncate text-muted-foreground">
        {alone ? 'everything else is out' : 'the rest stays as it was'}
      </span>
      <button
        type="button"
        role="switch"
        aria-checked={alone}
        aria-label="Alone"
        disabled={!connected || isLoading}
        onClick={() => void setAlone({ projectId, alone: !alone })}
        className={cn(
          'relative inline-flex h-6 w-11 shrink-0 items-center rounded-full border-2 border-transparent transition-colors',
          'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:cursor-not-allowed disabled:opacity-50',
          alone ? 'bg-primary' : 'bg-input',
        )}
      >
        <span
          className={cn(
            'pointer-events-none block size-5 rounded-full bg-background shadow-lg transition-transform',
            alone ? 'translate-x-5' : 'translate-x-0',
          )}
        />
      </button>
    </div>
  )
}

/** No check running: start one, or carry on from where the last one stopped. */
function CheckStart({
  projectId,
  check,
  resumeName,
  connected,
}: {
  projectId: number
  check: CheckState
  resumeName: string | null
  connected: boolean
}) {
  const [start, { isLoading }] = useStartCheckMutation()
  const resuming = check.list.length > 0
  return (
    <div className="flex flex-1 flex-col items-center justify-center gap-3 p-4 text-center" data-check-start="">
      <p className="text-sm text-muted-foreground">
        {resuming && resumeName != null
          ? `The last check stopped at ${resumeName}.`
          : 'Bring up one light at a time, by bar, with the rest of the rig out.'}
      </p>
      <Button size="lg" className="w-full" disabled={!connected || isLoading} onClick={() => void start({ projectId })}>
        {resuming && resumeName != null ? `Carry on from ${resumeName}` : 'Start check'}
      </Button>
    </div>
  )
}
