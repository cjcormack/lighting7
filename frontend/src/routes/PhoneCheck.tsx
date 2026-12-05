import { useState } from 'react'
import { useParams } from 'react-router'
import { Check, ChevronDown, ChevronLeft, ChevronRight, Loader2 } from 'lucide-react'
import { PhoneShell } from '@/components/phone/PhoneShell'
import { CheckListBody, CheckResetConfirm } from '@/components/check/CheckList'
import { CheckPadPanel } from '@/components/check/CheckPad'
import { Button } from '@/components/ui/button'
import { Slider } from '@/components/ui/slider'
import { useLiveFader } from '@/components/editor/useLiveFader'
import { CHECK_FULL, type CheckState } from '@/api/checkWsApi'
import { useLanternIndex } from '@/hooks/useLanternIndex'
import {
  CHECK_ORDER_LABEL,
  CHECK_REASON_LABEL,
  checkFixtureName,
  checkLevelPercent,
  checkTally,
  checkTallyLine,
} from '@/lib/check'
import { checkCardOf, type CheckCard } from '@/lib/checkCard'
import { cn } from '@/lib/utils'
import {
  setCheckLevel,
  useCheck,
  useEndCheckMutation,
  useMarkCheckMutation,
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
 * start, or to resume where the last check stopped. The fixture's name, or the order under the
 * header, opens the list, drawn in the same shell so the screen stays awake across the swap. A
 * fixture that pans and tilts gets the pad under its card.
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
  const [listOpen, setListOpen] = useState(false)
  const [confirmReset, setConfirmReset] = useState(false)
  if (listOpen && !check.active) setListOpen(false)

  const card = check.active ? checkCardOf(check, patches, riggings, lanterns) : null
  const name = checkFixtureName(check, patches)
  const tally = checkTally(check)
  const position = tally.seen
  const atStart = position <= 1
  const atEnd = position === check.list.length
  const canStep = check.active && connected && !stepping
  const showList = listOpen && check.active
  const closeList = () => setListOpen(false)

  return (
    <PhoneShell
      checkChip={false}
      title={showList ? 'List' : 'Check'}
      back={showList ? { label: 'Check', onClick: closeList } : undefined}
      action={
        showList && (
          <Button variant="ghost" size="sm" disabled={!connected} onClick={() => setConfirmReset(true)}>
            New check
          </Button>
        )
      }
      lostLine={check.active && name != null ? `${name} stays up.` : null}
      footer={
        check.active &&
        !showList && (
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
      {showList ? (
        <CheckListBody
          projectId={projectId}
          check={check}
          patches={patches}
          riggings={riggings}
          connected={connected}
          onJumped={closeList}
        />
      ) : (
        <div className="flex min-h-full flex-col gap-3 p-3" data-check-view="">
          {check.active ? (
            <>
              <CheckSub
                projectId={projectId}
                check={check}
                tallyLine={checkTallyLine(tally)}
                connected={connected}
                onOpenList={() => setListOpen(true)}
              />
              {card != null ? (
                <>
                  <CheckCardView
                    projectId={projectId}
                    card={card}
                    ok={check.marks[card.key] === 'OK'}
                    connected={connected}
                    onOpenList={() => setListOpen(true)}
                  />
                  {check.pad != null && (
                    <CheckPadPanel
                      key={card.key}
                      projectId={projectId}
                      fixtureKey={card.key}
                      pad={check.pad}
                      nudge={check.nudge}
                      connected={connected}
                    />
                  )}
                  {check.reasons.length > 0 ? (
                    <CheckReason check={check} />
                  ) : (
                    <LevelStrip level={check.level} connected={connected} />
                  )}
                  <AloneRow projectId={projectId} alone={check.alone} connected={connected} />
                  <Button
                    className="mt-auto h-12 bg-green-600 text-base text-white hover:bg-green-700"
                    disabled={!canStep}
                    onClick={() => void step({ projectId, direction: 'NEXT', mark: 'OK' })}
                  >
                    OK <Check className="size-5" /> and next
                  </Button>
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
      )}
      <CheckResetConfirm
        projectId={projectId}
        check={check}
        open={confirmReset}
        onOpenChange={setConfirmReset}
        onReset={closeList}
      />
    </PhoneShell>
  )
}

/** The tally, the order, which opens the list, and *End*. */
function CheckSub({
  projectId,
  check,
  tallyLine,
  connected,
  onOpenList,
}: {
  projectId: number
  check: CheckState
  tallyLine: string
  connected: boolean
  onOpenList: () => void
}) {
  const [end, { isLoading }] = useEndCheckMutation()
  return (
    <div className="flex items-center gap-2 text-xs text-muted-foreground">
      <span data-check-position="">{tallyLine}</span>
      <button
        type="button"
        className="flex items-center gap-0.5 rounded px-1 py-0.5 hover:bg-accent"
        onClick={onOpenList}
        data-check-order=""
      >
        {check.order === 'GROUP' && check.group != null ? check.group : CHECK_ORDER_LABEL[check.order]}
        <ChevronDown className="size-3.5" />
      </button>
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

/**
 * The fixture up. Its edge flashes on every step (D8): the card is keyed by the fixture. Its name opens
 * the list; an *OK* on it takes the mark back.
 */
function CheckCardView({
  projectId,
  card,
  ok,
  connected,
  onOpenList,
}: {
  projectId: number
  card: CheckCard
  ok: boolean
  connected: boolean
  onOpenList: () => void
}) {
  const [mark, { isLoading }] = useMarkCheckMutation()
  return (
    <section
      key={card.key}
      data-check-card={card.key}
      className="flex flex-col gap-1 rounded-lg border bg-card p-4 animate-[check-step-flash_0.6s_ease-out]"
    >
      <div className="flex items-start gap-2">
        {card.place !== '' && <span className="min-w-0 flex-1 text-xs text-muted-foreground">{card.place}</span>}
        {ok && (
          <button
            type="button"
            aria-label="Clear OK"
            disabled={!connected || isLoading}
            onClick={() => void mark({ projectId, key: card.key, mark: null })}
            className="ml-auto flex shrink-0 items-center gap-0.5 rounded-full bg-green-600/15 px-2 py-0.5 text-xs font-semibold text-green-700 disabled:opacity-50 dark:text-green-400"
            data-check-ok=""
          >
            <Check className="size-3.5" /> OK
          </button>
        )}
      </div>
      <button type="button" className="text-left text-xl font-semibold" onClick={onOpenList} data-check-name="">
        {card.name}
      </button>
      {card.details.length > 0 && <span className="text-sm text-muted-foreground">{card.details.join(' · ')}</span>}
    </section>
  )
}

/** Why the fixture up does not show, in place of the level (D20): the first, which is the widest. */
function CheckReason({ check }: { check: CheckState }) {
  const reason = check.reasons[0]
  return (
    <div role="status" className="rounded-lg bg-amber-500/15 px-3 py-2 text-sm text-amber-800 dark:text-amber-300" data-check-reasons="">
      {reason != null && <p>{CHECK_REASON_LABEL[reason]}</p>}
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
          : 'Bring up one light at a time, with the rest of the rig out.'}
      </p>
      <Button size="lg" className="w-full" disabled={!connected || isLoading} onClick={() => void start({ projectId })}>
        {resuming && resumeName != null ? `Carry on from ${resumeName}` : 'Start check'}
      </Button>
    </div>
  )
}
