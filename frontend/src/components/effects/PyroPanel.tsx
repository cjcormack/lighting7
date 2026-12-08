import { useEffect, useState } from 'react'
import { toast } from 'sonner'
import { formatError } from '@/lib/formatError'
import { errorCode } from '@/lib/venueSyncRefusal'
import { cartridgeOf } from '@/api/effectsApi'
import { lightingApi } from '@/api/lightingApi'
import { CollapsiblePanel } from '@/components/CollapsiblePanel'
import { useVisSource } from '@/hooks/useVisSource'
import { useProjectCueListQuery } from '@/store/cues'
import { useProjectCueStackListQuery } from '@/store/cueStacks'
import { useEffectsArm, useFireLoadedMutation, useFireTriggerMutation, useReleaseFireMutation, useSetCartridgeMutation } from '@/store/effects'
import { useCurrentProjectQuery } from '@/store/projects'
import { useIsDeskConnected } from '@/store/status'
import { useVenueHold } from '@/store/venueHold'
import type { TriggerAttributeDescriptor } from '@/store/fixtures'
import { ArmButtons } from './ArmButtons'
import { HoldToFireButton } from './HoldToFireButton'
import { TubeCell } from './TubeCell'
import { nextPyroCue, pyroNextFires } from './pyroNext'
import { useArmCountdown } from './useArmCountdown'
import { useCannons, type CannonOption } from './useCannons'

/** The Pyro overview panel: Layout mounts it under the header, behind its toolbar button. */
export function PyroOverviewPanel({ isVisible }: { isVisible: boolean }) {
  return (
    <CollapsiblePanel isVisible={isVisible}>
      <PyroOverviewPanelBody />
    </CollapsiblePanel>
  )
}

/** Below the collapse boundary, so a shut panel holds no cue-list or stack subscription. */
function PyroOverviewPanelBody() {
  const connected = useIsDeskConnected()
  return (
    <div className="border-b bg-background px-4 py-3">
      <PyroPanel canFire={connected} />
    </div>
  )
}

/**
 * Every cannon on the rig in one place: how many tubes are loaded and the arm, *Arm* / *Disarm* with
 * *+60 s*, a card per cannon of [TubeCell]s (the cells its own panel draws), *Hold to fire all
 * loaded*, the next cue ahead that fires, and a line for a venue hold or the last skip.
 *
 * Rehearsing — Blind, or this window's vis source on the programmer — every fire is drawn and never
 * sent, and *fire all* draws every tube of every cannon, cartridge or not.
 */
export function PyroPanel({ canFire }: { canFire: boolean }) {
  const arm = useEffectsArm()
  const seconds = useArmCountdown(arm)
  const source = useVisSource()
  const hold = useVenueHold()
  const { data: project } = useCurrentProjectQuery()
  const projectId = project?.id ?? null
  const cannons = useCannons(projectId)
  const { data: stacks } = useProjectCueStackListQuery(projectId ?? 0, { skip: projectId == null })
  const { data: cues } = useProjectCueListQuery(projectId ?? 0, { skip: projectId == null })
  const [fireLoaded] = useFireLoadedMutation()
  const [releaseFire] = useReleaseFireMutation()
  const lastSkip = useLastSkip()

  const rehearsing = arm.rehearsal || source === 'programmer'
  const ready = canFire && projectId != null
  const keys = new Set(cannons.map((c) => c.key))
  const loaded = arm.tubes.filter((t) => keys.has(t.fixture)).length
  const next = nextPyroCue(stacks, cues)
  const held = projectId != null && hold.projectId === projectId && (hold.held || hold.runAgainst)

  const fireAll = () => {
    if (projectId == null) return
    return fireLoaded({ projectId, rehearse: source === 'programmer', hold: true })
      .unwrap()
      .then((r) => r.holdId)
      .catch((e: unknown) => {
        // The desk announces an empty rig to every window, so a toast here would say it twice.
        if (errorCode(e) !== 'TRIGGER_NO_CARTRIDGE') toast.error(`Fire all loaded: ${formatError(e)}`)
        return null
      })
  }

  const fireAllLabel = rehearsing
    ? 'Hold to rehearse every tube'
    : loaded === 0
      ? 'No cartridges loaded'
      : !arm.armed
        ? `Arm to fire all loaded (${loaded})`
        : `Hold to fire all loaded (${loaded})`

  return (
    <div className="space-y-3" data-testid="pyro-panel">
      <div className="flex items-center gap-2">
        <span className="text-sm font-semibold">Pyro</span>
        <span className="mr-auto text-xs text-muted-foreground">{loaded} loaded</span>
        {rehearsing ? (
          <span className="rounded-md border border-amber-500/60 bg-amber-500/15 px-2 py-0.5 text-[11px] font-bold uppercase tracking-wider text-amber-700 dark:text-amber-300">
            Rehearsing
          </span>
        ) : arm.armed && seconds != null ? (
          <span className="rounded-md bg-red-600 px-2 py-0.5 text-[11px] font-bold uppercase tracking-wider text-white">
            Armed · {seconds}s
          </span>
        ) : null}
      </div>

      {held ? (
        <p className="text-xs text-red-600 dark:text-red-400" data-testid="pyro-status">
          {hold.held
            ? 'Output held: this show is behind its venue, so nothing fires.'
            : `Running against v${hold.pinned ?? '?'}: the cannons stay idle until the show is updated.`}
        </p>
      ) : lastSkip != null ? (
        <p className="text-xs text-amber-600 dark:text-amber-400" data-testid="pyro-status">
          {lastSkip}
        </p>
      ) : null}

      {projectId != null && <ArmButtons projectId={projectId} ready={ready} />}

      {cannons.length === 0 ? (
        <p className="text-xs text-muted-foreground">No cannon is patched in this project.</p>
      ) : (
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {cannons.map((cannon) => (
            <CannonCard key={cannon.patchId} projectId={projectId ?? 0} cannon={cannon} ready={ready} rehearsing={rehearsing} />
          ))}
        </div>
      )}

      <HoldToFireButton
        label={fireAllLabel}
        disabled={!ready || cannons.length === 0 || (!rehearsing && (loaded === 0 || !arm.armed))}
        armed={arm.armed && !rehearsing && loaded > 0}
        onFire={fireAll}
        onRelease={(holdId) => {
          if (projectId != null) void releaseFire({ projectId, holdId })
        }}
      />

      {next != null && (
        <p className="text-xs text-muted-foreground" data-testid="pyro-next">
          Next: <span className="font-medium text-foreground">{next.label}</span> ({next.stackName}) fires{' '}
          {pyroNextFires(next)} at GO.
        </p>
      )}
    </div>
  )
}

/** One cannon's card: its name, key and address, and a [TubeCell] per tube. */
function CannonCard({
  projectId,
  cannon,
  ready,
  rehearsing,
}: {
  projectId: number
  cannon: CannonOption
  ready: boolean
  rehearsing: boolean
}) {
  const arm = useEffectsArm()
  const source = useVisSource()
  const [fire] = useFireTriggerMutation()
  const [releaseFire] = useReleaseFireMutation()
  const [setCartridge, { isLoading: switching }] = useSetCartridgeMutation()

  const fireTube = (trigger: TriggerAttributeDescriptor) =>
    fire({ projectId, patchId: cannon.patchId, trigger: trigger.name, rehearse: source === 'programmer', hold: true })
      .unwrap()
      .then((r) => r.holdId)
      .catch((e: unknown) => {
        toast.error(`${cannon.name} ${trigger.displayName}: ${formatError(e)}`)
        return null
      })

  const switchTube = (trigger: TriggerAttributeDescriptor, fitted: boolean) => {
    setCartridge({ projectId, patchId: cannon.patchId, trigger: trigger.name, fitted })
      .unwrap()
      .catch((e: unknown) => toast.error(`${cannon.name} ${trigger.displayName}: ${formatError(e)}`))
  }

  return (
    <div className="space-y-2 rounded-md border p-2" data-testid={`pyro-cannon-${cannon.key}`}>
      <div className="flex items-baseline gap-2">
        <span className="truncate text-sm font-semibold">{cannon.name}</span>
        <span className="ml-auto shrink-0 font-mono text-[11px] text-muted-foreground">
          {cannon.key} · {cannon.universe}.{cannon.startChannel}
        </span>
      </div>
      <div className="grid grid-cols-2 gap-2">
        {cannon.triggers.map((t) => (
          <TubeCell
            key={t.name}
            trigger={t}
            cartridge={cartridgeOf(arm, cannon.key, t.name)}
            armed={arm.armed}
            rehearsing={rehearsing}
            ready={ready}
            switching={switching}
            onSwitch={(fitted) => switchTube(t, fitted)}
            onFire={() => fireTube(t)}
            onRelease={(holdId) => void releaseFire({ projectId, holdId })}
          />
        ))}
      </div>
    </div>
  )
}

/** The last skip the desk announced, while the panel is open; cleared by the next real fire. */
function useLastSkip(): string | null {
  const [message, setMessage] = useState<string | null>(null)
  useEffect(() => {
    const skipped = lightingApi.effects.subscribeSkipped((s) => setMessage(s.message))
    const fired = lightingApi.effects.subscribeFired((f) => {
      if (!f.rehearsed) setMessage(null)
    })
    return () => {
      skipped.unsubscribe()
      fired.unsubscribe()
    }
  }, [])
  return message
}
