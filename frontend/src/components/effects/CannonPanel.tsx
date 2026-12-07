import { useCallback } from 'react'
import { toast } from 'sonner'
import { formatError } from '@/lib/formatError'
import { cartridgeOf } from '@/api/effectsApi'
import { useCurrentProjectQuery } from '@/store/projects'
import { useVisiblePatchListQuery } from '@/store/patches'
import { useEffectsArm, useFireTriggerMutation, useReleaseFireMutation, useSetCartridgeMutation } from '@/store/effects'
import { useVisSource } from '@/hooks/useVisSource'
import type { TriggerAttributeDescriptor } from '@/store/fixtures'
import { ArmButtons } from './ArmButtons'
import { TubeCell } from './TubeCell'

/**
 * The cannon's panel (stage-view plan session 9; pyro plan §4): the fixture panel of a one-shot
 * fixture, drawn wherever a fixture's controls are — the Stage view's docked panel, the fixture
 * sheet, the Fixtures view.
 *
 * - **A cell per tube** ([TubeCell]): the cartridge switch, the tube's state and its hold-to-fire
 *   button, which keeps the fire open for as long as it is held. Machine-local: the physical cannon in this hall, from `effects.armed`.
 * - **Arm / disarm** ([ArmButtons]) — desk-wide, so arming here arms every cannon and every window
 *   shows ARMED; **+60 s** extends it.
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
  const source = useVisSource()
  const { data: project } = useCurrentProjectQuery()
  const projectId = project?.id ?? 0
  const { data: patches } = useVisiblePatchListQuery(projectId, { skip: project == null })
  const patch = patches?.find((p) => p.key === fixtureKey)
  const [fire] = useFireTriggerMutation()
  const [releaseFire] = useReleaseFireMutation()
  const [setCartridge, { isLoading: switching }] = useSetCartridgeMutation()

  const rehearsing = arm.rehearsal || source === 'programmer'
  const ready = canFire && project != null && patch != null

  const fireTube = useCallback(
    (trigger: TriggerAttributeDescriptor) => {
      if (project == null || patch == null) return
      return fire({ projectId: project.id, patchId: patch.id, trigger: trigger.name, rehearse: source === 'programmer', hold: true })
        .unwrap()
        .then((r) => r.holdId)
        .catch((e: unknown) => {
          toast.error(`${trigger.displayName}: ${formatError(e)}`)
          return null
        })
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
            onRelease={(holdId) => {
              if (project != null) void releaseFire({ projectId: project.id, holdId })
            }}
          />
        ))}
      </div>

      <ArmButtons projectId={projectId} ready={ready} />

      <p className="text-[11px] leading-snug text-muted-foreground">
        The fire channels are triggers: no Look, palette, FX or Record can hold them. A tube fires only
        with its cartridge switched on, and a fire leaves it on. Arming is desk-wide, for every
        signed-in role at the desk; in Blind, or with this window&apos;s vis source on the programmer, a
        fire is rehearsed — confetti on every window, nothing on the wire.
      </p>
    </div>
  )
}
