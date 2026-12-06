import { useSyncExternalStore } from 'react'
import { restApi } from './restApi'
import { lightingApi } from '../api/lightingApi'
import { parseCheckState, type CheckMark, type CheckNudge, type CheckOrder, type CheckState } from '../api/checkWsApi'

export type { CheckAxis, CheckMark, CheckNudge, CheckOrder, CheckPad, CheckReason, CheckState } from '../api/checkWsApi'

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
    /**
     * Start, or resume where the check left off or at [at]; an [order] builds its list afresh. 409
     * `CHECK_BLIND` under Blind.
     */
    startCheck: build.mutation<CheckState, { projectId: number; at?: string; order?: CheckOrder; group?: string }>({
      query: ({ projectId, ...body }) => ({ url: `projects/${projectId}/check/start`, method: 'POST', body }),
      transformResponse: parseCheckState,
      onQueryStarted: (_, api) => cacheAnswer(api),
    }),

    /** NEXT or LAST: let the fixture up go and bring its neighbour up, marking it [mark] as it goes. */
    stepCheck: build.mutation<CheckState, { projectId: number; direction: CheckDirection; mark?: CheckMark }>({
      query: ({ projectId, ...body }) => ({ url: `projects/${projectId}/check/step`, method: 'POST', body }),
      transformResponse: parseCheckState,
      onQueryStarted: (_, api) => cacheAnswer(api),
    }),

    /** Bring [key] up, from the list. */
    goToCheck: build.mutation<CheckState, { projectId: number; key: string }>({
      query: ({ projectId, key }) => ({ url: `projects/${projectId}/check/go-to`, method: 'POST', body: { key } }),
      transformResponse: parseCheckState,
      onQueryStarted: (_, api) => cacheAnswer(api),
    }),

    /** Mark [key], or clear its mark with null, without stepping. */
    markCheck: build.mutation<CheckState, { projectId: number; key: string; mark: CheckMark | null }>({
      query: ({ projectId, key, mark }) => ({ url: `projects/${projectId}/check/mark`, method: 'POST', body: { key, mark } }),
      transformResponse: parseCheckState,
      onQueryStarted: (_, api) => cacheAnswer(api),
    }),

    /** Rebuild the list in [order], [group]'s for `GROUP`, keeping the fixture up where it can. */
    setCheckOrder: build.mutation<CheckState, { projectId: number; order: CheckOrder; group?: string }>({
      query: ({ projectId, order, group }) => ({ url: `projects/${projectId}/check`, method: 'PUT', body: { order, group } }),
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

    /** *New check*: end, and clear the list, the place and the marks. */
    resetCheck: build.mutation<CheckState, { projectId: number }>({
      query: ({ projectId }) => ({ url: `projects/${projectId}/check/reset`, method: 'POST' }),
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
  useGoToCheckMutation,
  useMarkCheckMutation,
  useSetCheckOrderMutation,
  useSetCheckAloneMutation,
  useEndCheckMutation,
  useResetCheckMutation,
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

/** The desk's check as it stands now, for a callback that must not act on the state of an earlier render. */
export function checkNow(): CheckState {
  return checkSnapshot()
}

/** Set the check's level, 0–255, over WS: the strip moves at frame rate. */
export function setCheckLevel(level: number) {
  lightingApi.check.setLevel(level)
}

/** Nudge [key], the fixture up, off [locate] over WS: the pad moves at frame rate. */
export function setCheckNudge(projectId: number, key: string, nudge: CheckNudge, locate: CheckNudge) {
  lightingApi.check.setNudge(projectId, key, nudge, locate)
}
