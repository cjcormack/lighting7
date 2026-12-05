import { useMemo } from 'react'
import { triggersOf, useFixtureTypeListQuery, type TriggerAttributeDescriptor } from '@/store/fixtures'
import { useVisiblePatchListQuery } from '@/store/patches'
import { useCurrentProjectQuery } from '@/store/projects'

/** A patch that carries one-shot triggers — what an event row can name, and a card of the Pyro panel. */
export interface CannonOption {
  patchId: number
  key: string
  name: string
  universe: number
  startChannel: number
  triggers: readonly TriggerAttributeDescriptor[]
}

/** The project's patched fixtures with one-shot triggers, by name; empty while [projectId] is null. */
export function useCannons(projectId: number | null): CannonOption[] {
  const { data: patches } = useVisiblePatchListQuery(projectId ?? 0, { skip: projectId == null })
  const { data: types } = useFixtureTypeListQuery()
  return useMemo(() => {
    if (projectId == null) return []
    const byType = new Map((types ?? []).map((t) => [t.typeKey, triggersOf(t.attributes)]))
    return (patches ?? [])
      .map((p) => ({
        patchId: p.id,
        key: p.key,
        name: p.displayName,
        universe: p.universe,
        startChannel: p.startChannel,
        triggers: byType.get(p.fixtureTypeKey) ?? [],
      }))
      .filter((c) => c.triggers.length > 0)
      .sort((a, b) => a.name.localeCompare(b.name))
  }, [projectId, patches, types])
}

/** Whether the current project's rig has a fixture with a one-shot trigger: the Pyro panel's toolbar button waits for one. */
export function useRigHasTriggers(): boolean {
  const { data: project } = useCurrentProjectQuery()
  return useCannons(project?.id ?? null).length > 0
}
