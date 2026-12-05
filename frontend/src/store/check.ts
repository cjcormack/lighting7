import { useSyncExternalStore } from 'react'
import { restApi } from './restApi'
import { lightingApi } from '../api/lightingApi'
import { parseCheckState, type CheckState } from '../api/checkWsApi'

export type { CheckReason, CheckState } from '../api/checkWsApi'

export type CheckDirection = 'NEXT' | 'LAST'

/**
 * The desk's check, one light at a time (phone-views plan §3) — see `api/checkWsApi.ts`.
 *
 * `check.state` moves at frame rate while a level strip drags, so it is read from the WS layer
 * through `useSyncExternalStore` ([useCheck]) rather than through a cache entry (CLAUDE.md §"Where a
 * WS bridge subscribes", form 3's exception).
 *
 * The commands are REST and current project only. Each answer is the new state, offered to the WS
 * layer unless a `check.state` frame has arrived since the press, which is newer.
 */
const checkApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    /** Start, or resume where the check left off or at [at]. 409 `CHECK_BLIND` under Blind. */
    startCheck: build.mutation<CheckState, { projectId: number; at?: string }>({
      query: ({ projectId, at }) => ({ url: `projects/${projectId}/check/start`, method: 'POST', body: { at } }),
      transformResponse: parseCheckState,
      onQueryStarted: (_, api) => cacheAnswer(api),
    }),

    /** NEXT or LAST: let the fixture up go and bring its neighbour up. */
    stepCheck: build.mutation<CheckState, { projectId: number; direction: CheckDirection }>({
      query: ({ projectId, direction }) => ({ url: `projects/${projectId}/check/step`, method: 'POST', body: { direction } }),
      transformResponse: parseCheckState,
      onQueryStarted: (_, api) => cacheAnswer(api),
    }),

    setCheckAlone: build.mutation<CheckState, { projectId: number; alone: boolean }>({
      query: ({ projectId, alone }) => ({ url: `projects/${projectId}/check`, method: 'PUT', body: { alone } }),
      transformResponse: parseCheckState,
      onQueryStarted: (_, api) => cacheAnswer(api),
    }),

    /** Put the stage back. Anyone's, whoever started it. */
    endCheck: build.mutation<CheckState, { projectId: number }>({
      query: ({ projectId }) => ({ url: `projects/${projectId}/check/end`, method: 'POST' }),
      transformResponse: parseCheckState,
      onQueryStarted: (_, api) => cacheAnswer(api),
    }),
  }),
  overrideExisting: false,
})

async function cacheAnswer({ queryFulfilled }: { queryFulfilled: Promise<{ data: CheckState }> }) {
  const framesBefore = lightingApi.check.frames()
  try {
    const { data } = await queryFulfilled
    if (lightingApi.check.frames() !== framesBefore) return
    lightingApi.check.offer(data)
  } catch {
    // A refusal changed nothing, and is toasted by `errorToastMiddleware`.
  }
}

export const {
  useStartCheckMutation,
  useStepCheckMutation,
  useSetCheckAloneMutation,
  useEndCheckMutation,
} = checkApi

const subscribeCheck = (onChange: () => void) => {
  const subscription = lightingApi.check.subscribe(onChange)
  return () => subscription.unsubscribe()
}
const checkSnapshot = () => lightingApi.check.get()

/** The desk's check; [NO_CHECK] before the first frame. */
export function useCheck(): CheckState {
  return useSyncExternalStore(subscribeCheck, checkSnapshot, checkSnapshot)
}

/** Set the check's level, 0–255, over WS: the strip moves at frame rate. */
export function setCheckLevel(level: number) {
  lightingApi.check.setLevel(level)
}
