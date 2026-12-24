import { changeHeaders, restApi } from './restApi'
import { lightingApi } from '../api/lightingApi'
import { DISARMED, type EffectsArmState } from '../api/effectsApi'
import type { CueEvent, CueEventWriteItem } from '../api/cuesApi'

/**
 * One-shot effects over REST (stage-view plan session 9, P2) — see `api/effectsApi.ts`.
 *
 * Arm, fire, fire all loaded and cartridges are the **current project's** and are REST, never socket
 * frames, so the socket gains no operation. The `effects.armed` frame that follows on every window is
 * what the chip and the panels draw: a mutation's answer is only there for the caller's error
 * handling. On the desk's public listener they are refused unless an
 * admin has allowed arming and firing (`REMOTE_EFFECTS_DISABLED`).
 *
 * A cue's events are a **whole-list write** (`PUT cues/{id}/events`), every problem at once; the
 * cue's own read carries them, so a write invalidates the cue entries.
 *
 * **The live arm is form 3** (CLAUDE.md §"Where a WS bridge subscribes"): `effects.armed` is a
 * stream with nothing to refetch, so it lives in one cache entry fed by the WS layer, seeded from
 * its last frame.
 */
export interface EffectsStateResponse {
  armed: boolean
  armedUntil?: string | null
  remainingMs?: number | null
  rehearsal?: boolean
}

export interface FiredTube {
  fixture: string
  fixtureName: string
  trigger: string
  label: string
  at: string
  rehearsed: boolean
}

export interface FireResponse {
  fired: FiredTube
  /** A held fire's id, for `releaseFire`; absent for a rehearsal or a fire that ends by itself. */
  holdId?: number | null
}

export interface FireLoadedResponse {
  fired: FiredTube[]
  holdId?: number | null
}

const effectsApiSlice = restApi.injectEndpoints({
  endpoints: (build) => ({
    armEffects: build.mutation<EffectsStateResponse, { projectId: number; on: boolean; seconds?: number }>({
      query: ({ projectId, on, seconds }) => ({
        url: `projects/${projectId}/effects/arm`,
        method: 'POST',
        body: seconds != null ? { on, seconds } : { on },
      }),
    }),
    /** One tube; [hold] keeps a real fire open until `releaseFire` names the answer's `holdId`. */
    fireTrigger: build.mutation<FireResponse, { projectId: number; patchId: number; trigger: string; rehearse?: boolean; hold?: boolean }>({
      query: ({ projectId, patchId, trigger, rehearse, hold }) => ({
        url: `projects/${projectId}/patches/${patchId}/fire`,
        method: 'POST',
        body: { trigger, ...(rehearse ? { rehearse: true } : {}), ...(hold ? { hold: true } : {}) },
      }),
    }),
    /** Every tube holding a cartridge, together; rehearsed, every tube of every cannon. [hold] as for one tube. */
    fireLoaded: build.mutation<FireLoadedResponse, { projectId: number; rehearse?: boolean; hold?: boolean }>({
      query: ({ projectId, rehearse, hold }) => ({
        url: `projects/${projectId}/effects/fire-loaded`,
        method: 'POST',
        body: { ...(rehearse ? { rehearse: true } : {}), ...(hold ? { hold: true } : {}) },
      }),
    }),
    /** End a held fire; the desk keeps it open for its minimum whatever the timing. */
    releaseFire: build.mutation<{ released: boolean }, { projectId: number; holdId: number }>({
      query: ({ projectId, holdId }) => ({
        url: `projects/${projectId}/effects/release`,
        method: 'POST',
        body: { holdId },
      }),
    }),
    /** One tube's cartridge on or off; with no [trigger], every tube of the cannon. */
    setCartridge: build.mutation<EffectsStateResponse, { projectId: number; patchId: number; trigger?: string; fitted: boolean }>({
      query: ({ projectId, patchId, trigger, fitted }) => ({
        url: `projects/${projectId}/patches/${patchId}/cartridges`,
        method: 'PUT',
        body: trigger != null ? { trigger, fitted } : { fitted },
      }),
    }),
    setCueEvents: build.mutation<CueEvent[], { projectId: number; cueId: number; events: CueEventWriteItem[]; changeId?: string; gesture?: string }>({
      query: ({ projectId, cueId, events, changeId, gesture }) => ({
        url: `projects/${projectId}/cues/${cueId}/events`,
        method: 'PUT',
        body: { events },
        headers: changeHeaders(changeId, gesture),
      }),
      invalidatesTags: (_result, error, { projectId }) => (error ? [] : ['Cue', { type: 'CueList', id: projectId }]),
    }),
    effectsArm: build.query<EffectsArmState, void>({
      queryFn: () => ({ data: lightingApi.effects.getArmed() }),
      async onCacheEntryAdded(_, { cacheDataLoaded, updateCachedData, cacheEntryRemoved }) {
        await cacheDataLoaded
        const subscription = lightingApi.effects.subscribeArmed((state) => {
          updateCachedData(() => state)
        })
        await cacheEntryRemoved
        subscription.unsubscribe()
      },
    }),
  }),
  overrideExisting: false,
})

export const {
  useArmEffectsMutation,
  useFireTriggerMutation,
  useFireLoadedMutation,
  useReleaseFireMutation,
  useSetCartridgeMutation,
  useSetCueEventsMutation,
  useEffectsArmQuery,
} = effectsApiSlice

/** The desk's arm and the tubes with a cartridge, as the desk last said; disarmed before the first frame. */
export function useEffectsArm(): EffectsArmState {
  const { data } = useEffectsArmQuery()
  return data ?? DISARMED
}
