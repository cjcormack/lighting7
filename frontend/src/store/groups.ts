import { restApi } from "./restApi"
import { lightingApi } from "../api/lightingApi"
import { store } from "./index"
import { recordReads } from "./landingReads"
import {
  GroupSummary,
  GroupDetail,
  ApplyFxRequest,
  ApplyFxResponse,
  GroupActiveFx,
  GroupAttributeDescriptor,
} from "../api/groupsApi"
import { historyStepHeaders, type HistoryStep } from '../lib/historyStep'

// `GroupList` freshness is not wired here: the group register only changes inside
// `Fixtures.register {}`, whose tail fires `fixturesChanged`, so `store/fixtures.ts` carries the
// tag. The groups WS layer that used to claim this job was deleted along with the backend's
// `GroupSocket` — it had been announcing frames the server never sent.

// Invalidate GroupActiveFxList when any FX changes (shared /fx/{id} endpoints)
lightingApi.fx.subscribe(() => {
  store.dispatch(restApi.util.invalidateTags(['GroupActiveFxList']))
})

// === Types ===

export const groupsApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    // List all groups
    groupList: build.query<GroupSummary[], void>({
      query: () => 'groups',
      onQueryStarted: recordReads.liveGroups.asked,
      transformResponse: recordReads.liveGroups.read,
      providesTags: ['GroupList'],
    }),

    // Get single group with members
    group: build.query<GroupDetail, string>({
      query: (name) => `groups/${encodeURIComponent(name)}`,
      onQueryStarted: recordReads.liveGroupDetails.asked,
      transformResponse: recordReads.liveGroupDetails.read,
      providesTags: (_result, _error, name) => [{ type: 'GroupList', id: name }],
    }),

    // Get group properties (aggregated property descriptors for all members)
    groupAttributes: build.query<GroupAttributeDescriptor[], string>({
      query: (name) => `groups/${encodeURIComponent(name)}/attributes`,
      providesTags: (_result, _error, name) => [{ type: 'GroupList', id: name }],
    }),

    // The distribution-strategy vocabulary is not fetched: `SpreadOrder` is a closed
    // union in `api/groupsApi.ts` and the pickers render it directly, so the route's list would
    // only be a second spelling of the same set.

    // Get active effects for a group
    groupActiveFx: build.query<GroupActiveFx[], string>({
      query: (groupName) => `groups/${encodeURIComponent(groupName)}/fx/active`,
      providesTags: (_result, _error, groupName) => [
        { type: 'GroupActiveFxList', id: groupName },
      ],
    }),

    // Apply effect to group
    applyGroupFx: build.mutation<ApplyFxResponse, { groupName: string } & ApplyFxRequest>({
      query: ({ groupName, ...request }) => ({
        url: `groups/${encodeURIComponent(groupName)}/fx`,
        method: 'POST',
        body: request,
      }),
      invalidatesTags: (_result, _error, { groupName }) => [
        { type: 'GroupList', id: groupName },
        { type: 'GroupActiveFxList', id: groupName },
        'GroupList',
      ],
    }),

    // `clearGroupFx` (DELETE the whole group's effects) stood here. Every surface removes
    // effects one at a time through `removeGroupFx`, so the bulk delete had no caller.

    // Pause a single group effect (shared /fx/{id} endpoint)
    pauseGroupFx: build.mutation<void, { id: number; groupName: string }>({
      query: ({ id }) => ({
        url: `fx/${id}/pause`,
        method: 'POST',
      }),
      invalidatesTags: (_result, _error, { groupName }) => [
        { type: 'GroupActiveFxList', id: groupName },
        'FixtureFx',
      ],
    }),

    // Resume a single group effect
    resumeGroupFx: build.mutation<void, { id: number; groupName: string }>({
      query: ({ id }) => ({
        url: `fx/${id}/resume`,
        method: 'POST',
      }),
      invalidatesTags: (_result, _error, { groupName }) => [
        { type: 'GroupActiveFxList', id: groupName },
        'FixtureFx',
      ],
    }),

    // Remove a single group effect
    removeGroupFx: build.mutation<void, { id: number; groupName: string; historyStep?: HistoryStep }>({
      query: ({ id, historyStep }) => ({
        url: `fx/${id}`,
        method: 'DELETE',
        ...historyStepHeaders(historyStep),
      }),
      invalidatesTags: (_result, _error, { groupName }) => [
        { type: 'GroupActiveFxList', id: groupName },
        { type: 'GroupList', id: groupName },
        'GroupList',
        'FixtureFx',
      ],
    }),
  }),
  overrideExisting: false,
})

export const {
  useGroupListQuery,
  useGroupQuery,
  useGroupAttributesQuery,
  useGroupActiveFxQuery,
  useApplyGroupFxMutation,
  usePauseGroupFxMutation,
  useResumeGroupFxMutation,
  useRemoveGroupFxMutation,
} = groupsApi
