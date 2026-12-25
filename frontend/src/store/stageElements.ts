import { restApi } from "./restApi"
import { lightingApi } from "../api/lightingApi"
import { store } from "./index"
import {
  parseElementScenery,
  type ElementScenery,
  type StageElementDto,
  type CreateStageElementRequest,
  type UpdateStageElementRequest,
} from "../api/stageElementApi"

// An element write is also how a new scene image comes to matter — `upload_scene_image` then
// `set_scene`, or a sync pull that hydrated the store — so the image list goes stale with it.
lightingApi.stageElements.subscribe(() => {
  store.dispatch(restApi.util.invalidateTags(['StageElement', 'SceneImage']))
})

/**
 * The scene document's elements (stage-view plan session 2). Invalidated by
 * `stageElementListChanged`, which REST and `set_scene` both fire. Deleting a seating that seat views
 * still name answers 409 `STAGE_ELEMENT_IN_USE`; `force` goes ahead and leaves them dangling.
 */
export const stageElementsApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    stageElementList: build.query<StageElementDto[], number>({
      query: (projectId) => `projects/${projectId}/stage-elements`,
      providesTags: ['StageElement'],
    }),

    /**
     * What moves one element (scenery-programmer plan D11) — its *Moves with*. Read from the three
     * owner tables, and stale once any of them changes. `ElementScenery` follows a cue's scenery, name
     * and number, and a cue or a Look made or deleted; the stack and Look lists follow a stack's set, an
     * entry's place and every other change to a Look; the element list, the element itself.
     */
    stageElementScenery: build.query<ElementScenery, { projectId: number; elementId: number }>({
      query: ({ projectId, elementId }) => `projects/${projectId}/stage-elements/${elementId}/scenery`,
      transformResponse: (raw: unknown) => parseElementScenery(raw),
      providesTags: (_result, _error, { projectId }) => [
        'StageElement',
        'ElementScenery',
        'LookList',
        { type: 'CueList', id: projectId },
        { type: 'CueStackList', id: projectId },
      ],
    }),

    createStageElement: build.mutation<StageElementDto, { projectId: number } & CreateStageElementRequest>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/stage-elements`,
        method: 'POST',
        body,
      }),
      invalidatesTags: ['StageElement'],
    }),

    updateStageElement: build.mutation<
      StageElementDto,
      { projectId: number; elementId: number; force?: boolean } & UpdateStageElementRequest
    >({
      query: ({ projectId, elementId, force, ...body }) => ({
        url: `projects/${projectId}/stage-elements/${elementId}${force ? '?force=true' : ''}`,
        method: 'PUT',
        body,
      }),
      invalidatesTags: ['StageElement'],
    }),

    deleteStageElement: build.mutation<void, { projectId: number; elementId: number; force?: boolean }>({
      query: ({ projectId, elementId, force }) => ({
        url: `projects/${projectId}/stage-elements/${elementId}${force ? '?force=true' : ''}`,
        method: 'DELETE',
      }),
      invalidatesTags: ['StageElement'],
    }),
  }),
  overrideExisting: false,
})

export const {
  useStageElementListQuery,
  useStageElementSceneryQuery,
  useCreateStageElementMutation,
  useUpdateStageElementMutation,
  useDeleteStageElementMutation,
} = stageElementsApi
