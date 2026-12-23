import { changeHeaders, restApi, withWritesHeld } from './restApi'
import { lightingApi } from '../api/lightingApi'
import { store } from './index'
import type {
  Cue,
  CueInput,
  CuePatchInput,
  ApplyCueResponse,
  StopCueResponse,
  CueCookedResponse,
  DeleteCuesRequest,
  DeleteCuesResponse,
  DuplicateCueResponse,
  CopyCuesFromRequest,
  CopyCuesFromResponse,
  UpdateStageResponse,
  CueLayerPressRequest,
  CueLayerPressResponse,
} from '../api/cuesApi'
import type { HardenRequest, HardenResponse } from '../api/looksApi'
import type { ProjectDetail } from '../api/projectApi'

/** What a view needs of a cue it only names. */
export type CueName = Pick<Cue, 'id' | 'uuid' | 'name'>

// Subscribe to WebSocket cue list changes - invalidate all cue caches
lightingApi.cues.subscribe(function () {
  store.dispatch(restApi.util.invalidateTags(['CueList']))
})

// A Look or template contents edit elsewhere changed what these cues compose to. Keyed, so this
// re-reads the named cues rather than dropping every cue cache — see `projectCueCooked` below for
// what this closes, and `cuesWsApi` for why the CRUD signals cannot carry it.
lightingApi.cues.subscribeRecomposed(function (cueIds) {
  if (cueIds.length === 0) return
  store.dispatch(
    restApi.util.invalidateTags(cueIds.map((id) => ({ type: 'Cue' as const, id }))),
  )
})

export const cuesApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    projectCueList: build.query<Cue[], number>({
      query: (projectId) => `projects/${projectId}/cues`,
      providesTags: (_result, _error, projectId) => [
        { type: 'CueList', id: projectId },
        'CueList',
      ],
    }),

    /**
     * How many cues the project has, loose ones included. Tagged as the cue list is, so a cue write
     * re-reads it.
     */
    projectCueCount: build.query<number, number>({
      query: (projectId) => `projects/${projectId}`,
      transformResponse: (project: ProjectDetail) => project.cueCount,
      providesTags: (_result, _error, projectId) => [
        { type: 'CueList', id: projectId },
        'CueList',
      ],
    }),

    /**
     * One cue's name and uuid, or null when the project has no such cue: for a view that names a cue
     * the stack list does not place.
     */
    projectCueName: build.query<CueName | null, { projectId: number; cueId: number }>({
      queryFn: async ({ projectId, cueId }, _api, _extraOptions, baseQuery) => {
        const answer = await baseQuery(`projects/${projectId}/cues/${cueId}`)
        if (answer.error) return answer.error.status === 404 ? { data: null } : { error: answer.error }
        const { id, uuid, name } = answer.data as Cue
        return { data: { id, uuid, name } }
      },
      providesTags: (_result, _error, { projectId, cueId }) => [
        { type: 'Cue', id: cueId },
        { type: 'CueDetail', id: cueId },
        { type: 'CueList', id: projectId },
        'CueList',
      ],
    }),

    /**
     * `entryId` names the context entry — whose number, follow and stack the answer describes. Tagged
     * `CueDetail` beside `Cue`, for a Timeline edit whose answer already holds the stack's reads: it
     * re-reads the one cue and not them.
     */
    projectCue: build.query<Cue, { projectId: number; cueId: number; entryId?: number | null }>({
      query: ({ projectId, cueId, entryId }) =>
        entryId == null
          ? `projects/${projectId}/cues/${cueId}`
          : { url: `projects/${projectId}/cues/${cueId}`, params: { entryId } },
      transformResponse: withWritesHeld<Cue>,
      providesTags: (_result, _error, { cueId }) => [{ type: 'Cue', id: cueId }, { type: 'CueDetail', id: cueId }],
    }),

    /**
     * What a cue actually asserts, per (target, property), and which layer won each value.
     *
     * The read behind the cue surface: since session 2a a cue is drawn as the *same* value grid the
     * programmer uses, drawn read-only, so there is no second way to express a cue's values and
     * nothing to keep in step.
     *
     * Server-side, and that is the point — composing this here would mean reimplementing layer
     * order, masks, per-layer amount and blend, group expansion and specificity in the browser,
     * and every one of those is a place for the desk and the display to disagree.
     *
     * Tagged `Cue`, and it is worth being exact about what actually invalidates that tag, because
     * the answer is narrower than it looks:
     *
     * - **This client's own writes** — a PATCH or PUT to the cue, `recordProgrammer`, and
     *   `recordLook` (which invalidates each id in the response's `cuesRepublished`).
     * - **Another client's Look or template CRUD** — `lookListChanged` / `paletteListChanged`
     *   carry `Cue` through the two bridges in `looks.ts` / `palettes.ts`. Load-bearing on the
     *   delete path in particular: deleting a Look changes what every cue layering it composes to,
     *   and a delete that took no cue layers fires only the list signal. One that took some also
     *   republishes and fires `cuesRecomposed`, `cueListChanged` and `cueStackListChanged`.
     * - **Another client's Look or template *retune*** — the `cuesRecomposed` frame, which names
     *   the affected cue ids. The CRUD signals deliberately don't fire for a contents edit (they
     *   drop every cached expansion, and a colour retune would be a storm), so this is its own
     *   keyed frame; the bridge is at the top of this file.
     * - **Reconnect** — `Cue` is in `RECONNECT_RESYNC_TAGS`, and in the first wave.
     *
     * That is the whole set, and it is deliberately exhaustive: before the `cuesRecomposed` frame
     * existed, a second tab with this cue expanded held pre-edit composed values indefinitely on a
     * perfectly healthy socket, because a retune moves the rig without touching any signal this
     * read was subscribed to.
     *
     * Effects are **not** here: an effect has no static value to report, so a cue whose look is
     * carried by a chase reads as whatever its values say. They are listed separately.
     */
    projectCueCooked: build.query<CueCookedResponse, { projectId: number; cueId: number }>({
      query: ({ projectId, cueId }) => `projects/${projectId}/cues/${cueId}/cooked`,
      providesTags: (_result, _error, { cueId }) => [{ type: 'Cue', id: cueId }, { type: 'CueDetail', id: cueId }],
    }),

    createProjectCue: build.mutation<Cue, { projectId: number } & CueInput>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/cues`,
        method: 'POST',
        body,
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueList', id: projectId },
        'CueList',
      ],
    }),

    // `saveProjectCue` (the whole-cue PUT) stood here. A cue's values became read-only in
    // session 2a — they are composed server-side from its layers — so every write left is a
    // field-level `patchProjectCue`, and nothing had sent a full-body PUT since.

    patchProjectCue: build.mutation<
      Cue,
      { projectId: number; cueId: number; changeId?: string; gesture?: string } & CuePatchInput
    >({
      query: ({ projectId, cueId, changeId, gesture, ...body }) => ({
        url: `projects/${projectId}/cues/${cueId}`,
        method: 'PATCH',
        body,
        headers: changeHeaders(changeId, gesture),
      }),
      // Don't invalidate the project-wide CueList on PATCH — that query carries every
      // cue's full children, and keystroke-driven edits would refetch the lot. The WS
      // `cues.subscribe` invalidates CueList for changes that affect list-level fields.
      //
      // CueStackList is different: it's the lightweight entries list that the Program
      // table and Prompt Book rail render name/cue#/fade from, so it has to reflect an
      // inline edit at once. Invalidating on our own response (rather than waiting for
      // the WS echo) also guarantees the refetch sees the committed write — the echo
      // races the commit and lands a refresh one event behind.
      invalidatesTags: (_result, _error, { projectId, cueId }) => [
        { type: 'Cue', id: cueId },
        { type: 'CueStackList', id: projectId },
      ],
    }),

    deleteProjectCue: build.mutation<void, { projectId: number; cueId: number }>({
      query: ({ projectId, cueId }) => ({
        url: `projects/${projectId}/cues/${cueId}`,
        method: 'DELETE',
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueList', id: projectId },
        'CueList',
      ],
    }),

    /**
     * Everything that names these cues, from a dry run of `POST cues/delete` — what a delete's
     * confirm lists. A POST, but it deletes nothing, so it is read as a query.
     */
    cueDeletePreview: build.query<DeleteCuesResponse, { projectId: number; cueIds: number[] }>({
      query: ({ projectId, cueIds }) => ({
        url: `projects/${projectId}/cues/delete`,
        method: 'POST',
        body: { cueIds, dryRun: true } satisfies DeleteCuesRequest,
      }),
      keepUnusedDataFor: 0,
    }),

    /**
     * Delete cues after the confirm has listed every use (lighting7 cue model plan D8): `force`, so
     * the entries, pads, slots and anchors go with them. A `FireCue` binding is left reporting its
     * cue missing (`FU-CUE-BINDING-SWEEP`).
     */
    deleteCues: build.mutation<DeleteCuesResponse, { projectId: number; cueIds: number[] }>({
      query: ({ projectId, cueIds }) => ({
        url: `projects/${projectId}/cues/delete`,
        method: 'POST',
        body: { cueIds, force: true } satisfies DeleteCuesRequest,
      }),
      invalidatesTags: (_result, _error, { projectId, cueIds }) => [
        { type: 'CueList', id: projectId },
        'CueList',
        { type: 'CueStackList', id: projectId },
        ...cueIds.map((id) => ({ type: 'Cue' as const, id })),
        'PromptBook',
      ],
    }),

    /**
     * *Duplicate*: a full copy of the cue — its rows, layers, effects, hooks, scenery and events —
     * appended to the end of `stackId`'s list with `entryId`'s follow, or loose without one
     * (show-cue-editing plan D12, show-view-fixes plan D1). `entryId` is the place duplicated from.
     */
    duplicateCue: build.mutation<
      DuplicateCueResponse,
      { projectId: number; cueId: number; stackId: number | null; entryId: number | null }
    >({
      query: ({ projectId, cueId, stackId, entryId }) => ({
        url: `projects/${projectId}/cues/${cueId}/duplicate`,
        method: 'POST',
        body: stackId == null ? {} : { stackId, entryId },
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueList', id: projectId },
        'CueList',
        { type: 'CueStackList', id: projectId },
      ],
    }),

    /**
     * *Copy from another show…*: cues of `fromProjectId` copied into this project, each loose or a
     * new entry at the end of `stackId`. A dry run writes nothing and invalidates nothing.
     */
    copyCuesFrom: build.mutation<CopyCuesFromResponse, { projectId: number } & CopyCuesFromRequest>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/cues/copy-from`,
        method: 'POST',
        body: body satisfies CopyCuesFromRequest,
      }),
      invalidatesTags: (result, _error, { projectId, dryRun }) =>
        result == null || dryRun
          ? []
          : [
              { type: 'CueList', id: projectId },
              'CueList',
              { type: 'CueStackList', id: projectId },
              'LookList',
              'PaletteList',
            ],
    }),

    applyCue: build.mutation<
      ApplyCueResponse,
      { projectId: number; cueId: number; replaceAll?: boolean }
    >({
      query: ({ projectId, cueId, replaceAll }) => ({
        url: `projects/${projectId}/cues/${cueId}/apply${replaceAll ? '?replaceAll=true' : ''}`,
        method: 'POST',
      }),
      invalidatesTags: () => [
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),

    stopCue: build.mutation<
      StopCueResponse,
      { projectId: number; cueId: number }
    >({
      query: ({ projectId, cueId }) => ({
        url: `projects/${projectId}/cues/${cueId}/stop`,
        method: 'POST',
      }),
      invalidatesTags: () => [
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),

    /**
     * *Update stage* (show-cue-editing plan §3.5, D11): a live cue's stored rows and effects to the
     * stage over its own fade. `dryRun` answers the counts and sends nothing. Stores nothing, so it
     * invalidates nothing: `cueHolds.state` clears the mark.
     */
    updateCueStage: build.mutation<UpdateStageResponse, { projectId: number; cueId: number; dryRun: boolean }>({
      query: ({ projectId, cueId, dryRun }) => ({
        url: `projects/${projectId}/cues/${cueId}/update-stage`,
        method: 'POST',
        body: { dryRun },
      }),
    }),

    /**
     * A palette or a Look pressed into the stored cue (apply-model plan §3.6): the desk applies the
     * programmer's press rule to the cue's layers and writes them, sending nothing to the stage. The
     * cue editor's `CueRowStore` sends it in its save chain and lands the answer's layers itself; the
     * `Cue` tag re-reads the cook, which a new layer changes.
     */
    pressCueLayer: build.mutation<CueLayerPressResponse, { projectId: number; cueId: number; changeId?: string } & CueLayerPressRequest>({
      query: ({ projectId, cueId, changeId, ...body }) => ({
        url: `projects/${projectId}/cues/${cueId}/layers/press`,
        method: 'POST',
        body,
        headers: changeHeaders(changeId),
      }),
      invalidatesTags: (_result, _error, { projectId, cueId }) => [
        { type: 'Cue', id: cueId },
        { type: 'CueStackList', id: projectId },
      ],
    }),

    /** *Copy the values* on a cue (palette-references plan D9): its references, or the rows named, made literal per head. */
    hardenCue: build.mutation<HardenResponse, { projectId: number; cueId: number; changeId?: string } & HardenRequest>({
      query: ({ projectId, cueId, changeId, ...body }) => ({
        url: `projects/${projectId}/cues/${cueId}/harden`,
        method: 'POST',
        body,
        headers: changeHeaders(changeId),
      }),
      invalidatesTags: (result, _error, { projectId, cueId }) =>
        // Null for a save the desk made but could not answer.
        result === undefined || result?.hardened === 0
          ? []
          : [
              { type: 'Cue', id: cueId },
              { type: 'CueStackList', id: projectId },
            ],
    }),

    // `snapshotCueFromLive` lived here until Session 3. Capturing the stage is now
    // `recordProgrammer({ source: 'STAGE_SNAPSHOT' })` in `programmerOps.ts` — the same
    // capture, plus the programmer overlay it used to miss, as one Record source among
    // several rather than an endpoint of its own.
  }),
  overrideExisting: false,
})

export const {
  useProjectCueListQuery,
  useProjectCueCountQuery,
  useProjectCueNameQuery,
  useProjectCueQuery,
  useProjectCueCookedQuery,
  useLazyProjectCueQuery,
  useCreateProjectCueMutation,
  usePatchProjectCueMutation,
  useDeleteProjectCueMutation,
  useCueDeletePreviewQuery,
  useDeleteCuesMutation,
  useDuplicateCueMutation,
  useCopyCuesFromMutation,
  useApplyCueMutation,
  useStopCueMutation,
  useUpdateCueStageMutation,
  usePressCueLayerMutation,
  useHardenCueMutation,
} = cuesApi

/**
 * The cue as the desk holds it **now**, read past the cache — what a whole-list write builds on.
 *
 * `cueListChanged`, the frame a cue PATCH from another client or an MCP tool fires, invalidates
 * only `CueList`, so a cached `projectCue` can hold a list someone else has since rewritten; a
 * PATCH built on it would put their rows back as this client last saw them. The cue editor's
 * `CueRowStore` reads through this at every flush and Undo instead. A plain function over the store,
 * not a lazy hook, because a flush also runs as the editor unmounts. The fresh answer lands in the
 * cache entry the editor already holds.
 */
export function fetchLatestCue(args: { projectId: number; cueId: number; entryId?: number | null }): Promise<Cue> {
  return store
    .dispatch(cuesApi.endpoints.projectCue.initiate(args, { forceRefetch: true, subscribe: false }))
    .unwrap()
}
