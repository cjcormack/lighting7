import { useCallback } from 'react'
import { Flame } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { formatError } from '@/lib/formatError'
import { cartridgeOf, MAX_ARM_SECONDS } from '@/api/effectsApi'
import { useCurrentProjectQuery } from '@/store/projects'
import { useVisiblePatchListQuery } from '@/store/patches'
import { useArmEffectsMutation, useEffectsArm, useFireTriggerMutation, useSetCartridgeMutation } from '@/store/effects'
import { useVisSource } from '@/hooks/useVisSource'
import type { TriggerAttributeDescriptor } from '@/store/fixtures'
import { useArmCountdown } from './useArmCountdown'
import { TubeCell } from './TubeCell'

/**
 * The cannon's panel (stage-view plan session 9; pyro plan §4): the fixture panel of a one-shot
 * fixture, drawn wherever a fixture's controls are — the Stage view's docked panel, the fixture
 * sheet, the Fixtures view.
 *
 * - **A cell per tube** ([TubeCell]): the cartridge switch, the tube's state and its hold-to-fire
 *   button. Machine-local: the physical cannon in this hall, from `effects.armed`.
 * - **Arm / disarm** — desk-wide, so arming here arms every cannon and every window shows ARMED.
 *   While armed, **+60 s** arms again for what is left plus a minute (the desk holds 10 min at most),
 *   never dropping or shortening the arm.
 *
 * **Rehearsal**: while the programmer is blind — or in a window whose vis source is the programmer —
 * a fire is rehearsed: every window draws the burst, nothing reaches the wire, and no arm or cartridge
 * is needed. That is how a cue event gets plotted before the night.
 */
export function CannonPanel({
  fixtureKey,
  triggers,
  canFire,
}: {
  fixtureKey: string
  triggers: readonly TriggerAttributeDescriptor[]
  /** False on a read-only surface or with the desk unreachable. */
  canFire: boolean
}) {
  const arm = useEffectsArm()
  const seconds = useArmCountdown(arm)
  const source = useVisSource()
  const { data: project } = useCurrentProjectQuery()
  const projectId = project?.id ?? 0
  const { data: patches } = useVisiblePatchListQuery(projectId, { skip: project == null })
  const patch = patches?.find((p) => p.key === fixtureKey)
  const [setArm, { isLoading: arming }] = useArmEffectsMutation()
  const [fire] = useFireTriggerMutation()
  const [setCartridge, { isLoading: switching }] = useSetCartridgeMutation()

  const rehearsing = arm.rehearsal || source === 'programmer'
  const ready = canFire && project != null && patch != null

  const armFor = (on: boolean, seconds?: number) => {
    if (!ready) return
    setArm(seconds == null ? { projectId, on } : { projectId, on, seconds })
      .unwrap()
      .catch((e: unknown) => toast.error(`Couldn't ${on ? 'arm' : 'disarm'}: ${formatError(e)}`))
  }

  const extend = () => {
    if (arm.armedUntilMs == null) return
    const left = Math.max(0, Math.ceil((arm.armedUntilMs - performance.now()) / 1000))
    armFor(true, Math.min(left + 60, MAX_ARM_SECONDS))
  }

  const fireTube = useCallback(
    (trigger: TriggerAttributeDescriptor) => {
      if (project == null || patch == null) return
      fire({ projectId: project.id, patchId: patch.id, trigger: trigger.name, rehearse: source === 'programmer' })
        .unwrap()
        .catch((e: unknown) => toast.error(`${trigger.displayName}: ${formatError(e)}`))
    },
    [fire, project, patch, source],
  )

  const switchTube = (trigger: TriggerAttributeDescriptor, fitted: boolean) => {
    if (project == null || patch == null) return
    setCartridge({ projectId: project.id, patchId: patch.id, trigger: trigger.name, fitted })
      .unwrap()
      .catch((e: unknown) => toast.error(`${trigger.displayName}: ${formatError(e)}`))
  }

  return (
    <div className="space-y-3" data-testid="cannon-panel">
      <div className="grid grid-cols-2 gap-2">
        {triggers.map((t) => (
          <TubeCell
            key={t.name}
            trigger={t}
            cartridge={cartridgeOf(arm, fixtureKey, t.name)}
            armed={arm.armed}
            rehearsing={rehearsing}
            ready={ready}
            switching={switching}
            onSwitch={(fitted) => switchTube(t, fitted)}
            onFire={() => fireTube(t)}
          />
        ))}
      </div>

      <div className="flex gap-2">
        <Button
          type="button"
          variant={arm.armed ? 'destructive' : 'outline'}
          className="h-10 flex-1 font-bold uppercase tracking-wider"
          disabled={!ready || arming}
          onClick={() => armFor(!arm.armed)}
          title={arm.armed ? 'Disarm the desk: every cannon, every window' : 'Arm the desk for 60 s: every cannon, every window'}
        >
          <Flame className="size-4" />
          {arm.armed ? `Disarm · ${seconds ?? 0} s` : 'Arm · 60 s'}
        </Button>
        {arm.armed && (
          <Button
            type="button"
            variant="outline"
            className="h-10 font-bold"
            disabled={!ready || arming}
            onClick={extend}
            title="Add 60 s to the arm, keeping it held"
          >
            +60 s
          </Button>
        )}
      </div>

      <p className="text-[11px] leading-snug text-muted-foreground">
        The fire channels are triggers: no Look, palette, FX or Record can hold them. A tube fires only
        with its cartridge switched on, and a fire leaves it on. Arming is desk-wide, for every
        signed-in role at the desk; in Blind, or with this window&apos;s vis source on the programmer, a
        fire is rehearsed — confetti on every window, nothing on the wire.
      </p>
    </div>
  )
}
