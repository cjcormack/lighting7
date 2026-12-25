import { restApi } from './restApi'
import { lightingApi } from '../api/lightingApi'
import { store } from './index'
import {
  SHOW_STOPPED,
  type ShowRun,
  type ShowRunKind,
  type ShowSettings,
  type ShowTimeActBoundary,
  type ShowTimeMap,
  type ShowTimeState,
} from '../api/showTimeApi'

/**
 * Show time (lighting7 show-time plan D15, D16) — see `api/showTimeApi.ts`.
 *
 * The clock is **form 3** (CLAUDE.md §"Where a WS bridge subscribes"): one cache entry fed by the
 * socket and seeded from its last frame. `showRuns.changed` is a **form 1** bridge that refetches
 * the runs. The show settings ride the `Project` tag, which `projectDetailsChanged` invalidates, and
 * the timing map the stacks', cues' and book's tags, which move it.
 */
lightingApi.showTime.subscribeRunsChanged(function () {
  store.dispatch(restApi.util.invalidateTags(['ShowRun']))
})

const NO_ACTS: ShowTimeActBoundary[] = []

const showTimeSlice = restApi.injectEndpoints({
  endpoints: (build) => ({
    showTime: build.query<ShowTimeState, void>({
      queryFn: () => ({ data: lightingApi.showTime.get() }),
      async onCacheEntryAdded(_, { cacheDataLoaded, updateCachedData, cacheEntryRemoved }) {
        await cacheDataLoaded
        const subscription = lightingApi.showTime.subscribe((state) => {
          updateCachedData(() => state)
        })
        await cacheEntryRemoved
        subscription.unsubscribe()
      },
    }),

    /** `GET …/show-time`'s act boundaries and Down; its clock is the socket's. */
    showTimeMap: build.query<ShowTimeMap, number>({
      query: (projectId) => `projects/${projectId}/show-time`,
      transformResponse: (raw: { acts?: ShowTimeActBoundary[]; down?: ShowTimeMap['down'] }) => ({
        acts: raw.acts ?? [],
        down: raw.down ?? null,
      }),
      providesTags: (_r, _e, projectId) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        'CueList',
        'CuePlaces',
        'PromptBook',
      ],
    }),

    /** The show's stored runs, newest first, each with its marks. */
    showRuns: build.query<ShowRun[], number>({
      query: (projectId) => `projects/${projectId}/show-runs`,
      providesTags: ['ShowRun'],
    }),

    showRun: build.query<ShowRun, { projectId: number; uuid: string }>({
      query: ({ projectId, uuid }) => `projects/${projectId}/show-runs/${uuid}`,
      providesTags: (_r, _e, { uuid }) => [{ type: 'ShowRun', id: uuid }, 'ShowRun'],
    }),

    updateShowRun: build.mutation<
      ShowRun,
      { projectId: number; uuid: string; kind?: ShowRunKind; showReport?: string; curtainAt?: string }
    >({
      query: ({ projectId, uuid, ...body }) => ({ url: `projects/${projectId}/show-runs/${uuid}`, method: 'PATCH', body }),
      invalidatesTags: ['ShowRun'],
    }),

    /** Admin only (D16). */
    deleteShowRun: build.mutation<void, { projectId: number; uuid: string }>({
      query: ({ projectId, uuid }) => ({ url: `projects/${projectId}/show-runs/${uuid}`, method: 'DELETE' }),
      invalidatesTags: ['ShowRun'],
    }),

    showSettings: build.query<ShowSettings, number>({
      query: (projectId) => `projects/${projectId}/show-settings`,
      providesTags: (_r, _e, projectId) => [{ type: 'Project', id: projectId }],
    }),

    updateShowSettings: build.mutation<ShowSettings, { projectId: number } & ShowSettings>({
      query: ({ projectId, ...body }) => ({ url: `projects/${projectId}/show-settings`, method: 'PUT', body }),
      invalidatesTags: (_r, _e, { projectId }) => [{ type: 'Project', id: projectId }],
    }),

    startActNow: build.mutation<void, number>({
      query: (projectId) => ({ url: `projects/${projectId}/show-time/start-act`, method: 'POST' }),
      invalidatesTags: ['ShowRun'],
    }),

    newShowRun: build.mutation<void, number>({
      query: (projectId) => ({ url: `projects/${projectId}/show-time/new-run`, method: 'POST' }),
      invalidatesTags: ['ShowRun'],
    }),

    setShowRecording: build.mutation<void, { projectId: number; recorded: boolean; kind?: ShowRunKind }>({
      query: ({ projectId, ...body }) => ({ url: `projects/${projectId}/show-time/recording`, method: 'PUT', body }),
      invalidatesTags: ['ShowRun'],
    }),
  }),
  overrideExisting: false,
})

export const {
  useShowTimeQuery,
  useShowTimeMapQuery,
  useShowRunsQuery,
  useShowRunQuery,
  useUpdateShowRunMutation,
  useDeleteShowRunMutation,
  useShowSettingsQuery,
  useUpdateShowSettingsMutation,
  useStartActNowMutation,
  useNewShowRunMutation,
  useSetShowRecordingMutation,
} = showTimeSlice

/** [projectId]'s show time: the live show's clock, or stopped for any other project. */
export function useShowTime(projectId: number): ShowTimeState {
  const { data } = useShowTimeQuery()
  const state = data ?? SHOW_STOPPED
  return state.projectId === projectId ? state : SHOW_STOPPED
}

/** [projectId]'s act boundaries, none until they load. */
export function useShowActs(projectId: number): ShowTimeActBoundary[] {
  const { acts } = useShowTimeMapQuery(projectId, { selectFromResult: ({ data }) => ({ acts: data?.acts ?? NO_ACTS }) })
  return acts
}
