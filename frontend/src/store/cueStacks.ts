import type { FetchBaseQueryMeta } from '@reduxjs/toolkit/query'
import { editedCues } from '../lib/stackTimeline/edits'
import { changeHeaders, HISTORY_ENTRY_HEADER, restApi, savedRevisionOf, withRevision, withWritesHeld } from './restApi'
import { lightingApi } from '../api/lightingApi'
import { store } from './index'
import { applyServerRunState } from './runnerSlice'
import { isCueRow } from '../api/cueStacksApi'
import type {
  CueStack,
  CueStackInput,
  CueStackCueEntry,
  ReorderCuesRequest,
  MarkerEntryRequest,
  ReorderCueStacksRequest,
  ActivateCueStackRequest,
  AdvanceCueStackRequest,
  CueRunStateEvent,
  CueStackRunState,
  PreviewCueResponse,
  CueStackActivateResponse,
  CueStackDeactivateResponse,
  ProgramState,
  AdvanceProgramRequest,
  GoToStackRequest,
  ProgramActivateResponse,
  SortByCueNumberResponse,
  CueEntryPatch,
  RenumberEntriesRequest,
  DeleteCueStackResponse,
  StackMoveInDarkPlan,
} from '../api/cueStacksApi'
import type { StackTimeline, TimelineEditOp, TimelineEditResponse, TimelineRig, TimelineRigColumns, TimelineRigColumnWrite } from '../api/stackTimelineApi'
import { PENDING_RIG_COLUMN } from '../lib/stackTimeline/rig'
export type { CueStack, CueStackCueEntry } from '../api/cueStacksApi'
export type { CueType, StackType } from '../api/cueStacksApi'

/**
 * A `timeline/edit` answer with the request's id, which names the History entry its writes made (null
 * where none came back), and the desk's count of saves once it was in.
 */
export type TimelineEditAnswer = TimelineEditResponse & {
  requestId: string | null
  revision?: number
  /** How many of this window's writes it holds at least (`Cue.writesHeld`). */
  writesHeld?: number
  /** The desk saved the edit but could not send its answer again: `changed` is the cues it named, and the rest is empty. */
  lost?: true
}

/** Each stack's latest rig column write: only its answer lands in the cache, not an earlier one's. */
const rigColumnWrites = new Map<number, number>()
let pendingRigColumns = 0

/**
 * The latest run state of each stack to arrive since a project's stack list was last asked for. The
 * desk may have read that list before the frame, so the frame goes over the answer.
 */
const runStatesSinceRead = new Map<number, Map<number, CueRunStateEvent>>()

/** Each project's stack list's `X-Saved-Revision`: a list has no field to carry its own, as the other reads do. */
const stackListRevisions = new Map<number, number | undefined>()
export const stackListRevision = (projectId: number): number | undefined => stackListRevisions.get(projectId)

function putRunState(stacks: CueStack[], event: CueRunStateEvent) {
  const stack = stacks.find((s) => s.id === event.stackId)
  if (!stack) return
  stack.activeCueId = event.activeCueId
  stack.nextCueId = event.nextCueId
  stack.activeEntryId = event.activeEntryId
  stack.nextEntryId = event.nextEntryId
  stack.standbyEntryId = event.standbyEntryId
}

export const cueStacksApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    projectCueStackList: build.query<CueStack[], number>({
      query: (projectId) => `projects/${projectId}/cue-stacks`,
      onQueryStarted: (projectId) => {
        runStatesSinceRead.set(projectId, new Map())
      },
      transformResponse: (stacks: CueStack[], meta, projectId) => {
        stackListRevisions.set(projectId, savedRevisionOf(meta as FetchBaseQueryMeta | undefined))
        runStatesSinceRead.get(projectId)?.forEach((event) => putRunState(stacks, event))
        return stacks
      },
      providesTags: (_result, _error, projectId) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        'CueStackRows',
      ],
    }),

    /**
     * A stack's timeline (stack-timeline plan §3.5). A change to its cues is patched in from a read of
     * those alone (`store/stackCues.ts`); one to its list, to the Looks and palettes it draws from, to
     * the scene, or to the rig its heads and families are read off refetches it whole.
     */
    cueStackTimeline: build.query<StackTimeline, { projectId: number; stackId: number }>({
      query: ({ projectId, stackId }) => `projects/${projectId}/cue-stacks/${stackId}/timeline`,
      transformResponse: withRevision<StackTimeline>,
      providesTags: (result, _error, { projectId, stackId }) => [
        { type: 'CueStackTimeline', id: stackId },
        'CueStackTimeline',
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        'CueList',
        ...(result?.entries ?? []).flatMap((e) => (e.cueId != null ? [{ type: 'Cue' as const, id: e.cueId }] : [])),
        { type: 'LookList', id: projectId },
        'LookList',
        { type: 'PaletteList', id: projectId },
        'PaletteList',
        'StageElement',
        'Fixture',
        'GroupList',
        'Patch',
      ],
    }),

    /**
     * A stack's stored Timeline rig columns (lighting7 timeline-rig plan §3.1). A write names
     * its stack in `records.changed`; a patch or group delete sweeps a column, so the rig's lists refetch it.
     */
    cueStackRigColumns: build.query<TimelineRigColumns, { projectId: number; stackId: number }>({
      query: ({ projectId, stackId }) => `projects/${projectId}/cue-stacks/${stackId}/timeline/rig-columns`,
      providesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        'Fixture',
        'GroupList',
        'Patch',
      ],
    }),

    /**
     * The whole list, in order (§3.1): a column without an id is new. The list lands in the cache at
     * once, a new column under a pending id, so the next gesture builds on it rather than on the list
     * before this one; the answer replaces it, and a refusal takes it back.
     */
    setCueStackRigColumns: build.mutation<TimelineRigColumns, { projectId: number; stackId: number; columns: TimelineRigColumnWrite[] }>({
      query: ({ projectId, stackId, columns }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/timeline/rig-columns`,
        method: 'PUT',
        body: { columns },
      }),
      async onQueryStarted({ projectId, stackId, columns }, { dispatch, queryFulfilled }) {
        const write = (rigColumnWrites.get(stackId) ?? 0) + 1
        rigColumnWrites.set(stackId, write)
        const patch = dispatch(
          cueStacksApi.util.updateQueryData('cueStackRigColumns', { projectId, stackId }, (draft) => {
            const byId = new Map(draft.columns.map((c) => [c.id, c]))
            draft.columns = columns.map((c) => {
              const was = c.id == null ? undefined : byId.get(c.id)
              return {
                id: c.id ?? `${PENDING_RIG_COLUMN}${++pendingRigColumns}`,
                targetType: c.targetType,
                targetKey: c.targetKey,
                name: was?.name ?? c.targetKey,
                showHeads: c.showHeads,
                hidden: was?.hidden ?? false,
              }
            })
          }),
        )
        try {
          const { data } = await queryFulfilled
          if (rigColumnWrites.get(stackId) === write) {
            dispatch(cueStacksApi.util.updateQueryData('cueStackRigColumns', { projectId, stackId }, () => data))
          }
        } catch {
          patch.undo()
        }
      },
      invalidatesTags: (_result, error, { projectId }) => (error ? [] : [{ type: 'CueStackList', id: projectId }]),
    }),

    /**
     * Each rig column's cell in each cue, cooked by the desk (§3.2). It rides what the timeline
     * rides, since a cue's rows, its layers' records and the rig all move a cell.
     */
    cueStackTimelineRig: build.query<TimelineRig, { projectId: number; stackId: number }>({
      query: ({ projectId, stackId }) => `projects/${projectId}/cue-stacks/${stackId}/timeline/rig`,
      transformResponse: withRevision<TimelineRig>,
      providesTags: (result, _error, { projectId, stackId }) => [
        { type: 'CueStackTimeline', id: stackId },
        'CueStackTimeline',
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        'CueList',
        ...(result?.entries ?? []).map((e) => ({ type: 'Cue' as const, id: e.cueId })),
        { type: 'LookList', id: projectId },
        'LookList',
        { type: 'PaletteList', id: projectId },
        'PaletteList',
        'Fixture',
        'GroupList',
        'Patch',
      ],
    }),

    /**
     * A stack's static Move in dark plan (lighting7 move-in-dark plan §3): the stack sheet's
     * read-out, the cue table's *Dark* column and the Cue tab's head list. No frame of its own: it
     * comes with every read of some of the stack's cues (`store/stackCues.ts`), and is re-read whole on
     * the stack list, the Looks and palettes, and the rig its heads are read off.
     */
    cueStackMoveInDark: build.query<StackMoveInDarkPlan, { projectId: number; stackId: number }>({
      query: ({ projectId, stackId }) => `projects/${projectId}/cue-stacks/${stackId}/move-in-dark`,
      transformResponse: withRevision<StackMoveInDarkPlan>,
      providesTags: (result, _error, { projectId, stackId }) => [
        { type: 'MoveInDark', id: stackId },
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        'CueList',
        ...(result?.entries ?? []).map((e) => ({ type: 'Cue' as const, id: e.cueId })),
        { type: 'LookList', id: projectId },
        'LookList',
        { type: 'PaletteList', id: projectId },
        'PaletteList',
        'Fixture',
        'GroupList',
        'Patch',
      ],
    }),

    /**
     * One Timeline gesture (stack-timeline plan §3.6, C3): a batch of ops, one transaction, nothing
     * sent to the stage. The desk makes it a History entry of its own, and its answer carries the
     * request's `X-History-Entry`, which the gesture's Undo names it by (timeline-rig plan D23). An
     * answer with `after` holds what the stack's reads would (`landStackCues`), and the cues of [open]
     * whole, so only one without it reads them again.
     */
    editCueStackTimeline: build.mutation<
      TimelineEditAnswer,
      { projectId: number; stackId: number; ops: TimelineEditOp[]; open?: number[]; changeId?: string }
    >({
      query: ({ projectId, stackId, ops, open, changeId }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/timeline/edit`,
        method: 'POST',
        body: { ops, ...(open?.length ? { open } : {}) },
        headers: changeHeaders(changeId),
      }),
      transformResponse: (response: TimelineEditResponse | null, meta, { ops }) => {
        const { response: http } = (meta as FetchBaseQueryMeta | undefined) ?? {}
        const revision = savedRevisionOf(meta as FetchBaseQueryMeta | undefined)
        return withWritesHeld({
          ...(response ?? { changed: [...editedCues(ops)], released: [], before: [], edited: [], lost: true as const }),
          requestId: http?.headers.get(HISTORY_ENTRY_HEADER) ?? null,
          ...(revision == null ? {} : { revision }),
        }, meta)
      },
      invalidatesTags: (result, error, { projectId, stackId }) => {
        if (error != null || result == null || result.changed.length === 0) return []
        if (result.after != null) return ['CueRows']
        return [
          { type: 'CueStackTimeline', id: stackId },
          { type: 'CueStackList', id: projectId },
          ...result.changed.map((id) => ({ type: 'Cue' as const, id })),
        ]
      },
    }),

    /**
     * The same batch as a dry run, for a gesture's check before it is made — a paste's and a drag's
     * ghosts (lighting7 timeline-rig plan §3.3). It writes nothing, so it invalidates nothing, and its
     * refusal is drawn where it was asked rather than toasted.
     */
    checkCueStackTimelineEdit: build.mutation<TimelineEditResponse, { projectId: number; stackId: number; ops: TimelineEditOp[] }>({
      query: ({ projectId, stackId, ops }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/timeline/edit`,
        method: 'POST',
        body: { ops, dryRun: true },
      }),
    }),

    // A single-stack read stood here. Every surface drills into `projectCueStackList` instead
    // — the list carries each stack's cues in full, so a second cache entry for one of them was
    // only ever a way for the two to disagree.

    // The project's playhead — which stack is currently live. The ordered stack list itself
    // comes from projectCueStackList; this is just the transport state.
    projectProgramState: build.query<ProgramState, number>({
      query: (projectId) => `projects/${projectId}/show`,
      providesTags: (_result, _error, projectId) => [{ type: 'ProgramState', id: projectId }],
    }),

    createProjectCueStack: build.mutation<CueStack, { projectId: number } & CueStackInput>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/cue-stacks`,
        method: 'POST',
        body,
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
      ],
    }),

    saveProjectCueStack: build.mutation<
      CueStack,
      // `force` puts a busk stack with pads back into the running order, taking its pads off (D11).
      { projectId: number; stackId: number; force?: boolean } & CueStackInput
    >({
      query: ({ projectId, stackId, force, ...body }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}${force ? '?force=true' : ''}`,
        method: 'PUT',
        body,
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
      ],
    }),

    /**
     * Deleting a stack deletes its entries and never its cues: those it was the last place of are
     * left loose, unless `deleteLooseCues` deletes them too (everything naming them with them).
     */
    deleteProjectCueStack: build.mutation<
      DeleteCueStackResponse,
      { projectId: number; stackId: number; deleteLooseCues?: boolean }
    >({
      query: ({ projectId, stackId, deleteLooseCues }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}${deleteLooseCues ? '?deleteLooseCues=true' : ''}`,
        method: 'DELETE',
      }),
      invalidatesTags: (_result, _error, { projectId, deleteLooseCues }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        'CueList',
        'PromptBook',
        ...(deleteLooseCues ? (['BuskPage', 'CueSlotList'] as const) : []),
      ],
    }),

    // Reorder the project's stacks + separators (the show order).
    reorderCueStacks: build.mutation<
      void,
      { projectId: number } & ReorderCueStacksRequest
    >({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/cue-stacks/reorder`,
        method: 'POST',
        body,
      }),
      // Optimistically rewrite sortOrder so the list doesn't snap back mid-drag.
      async onQueryStarted({ projectId, stackIds }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          cueStacksApi.util.updateQueryData('projectCueStackList', projectId, (draft) => {
            for (const stack of draft) {
              const newIndex = stackIds.indexOf(stack.id)
              if (newIndex !== -1) stack.sortOrder = newIndex
            }
            draft.sort((a, b) => a.sortOrder - b.sortOrder)
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
      ],
    }),

    reorderCueStackCues: build.mutation<
      CueStackCueEntry[],
      { projectId: number; stackId: number } & ReorderCuesRequest
    >({
      query: ({ projectId, stackId, ...body }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/reorder`,
        method: 'POST',
        body,
      }),
      // Optimistically reorder the stack's cues so the dragged row stays where it was
      // dropped instead of springing back until the refetch lands.
      //
      // This has to patch `projectCueStackList` — that's the query the Program table renders
      // from (`StackDetail` reads `stack.cues`). An earlier version patched
      // `cuesApi.projectCueList`, which nothing in Program reads, so the drag had no optimism
      // at all. Mirrors `reorderCueStacks` above.
      async onQueryStarted({ projectId, stackId, entryIds }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          cueStacksApi.util.updateQueryData('projectCueStackList', projectId, (draft) => {
            const stack = draft.find((s) => s.id === stackId)
            if (!stack) return
            // Rows are entries, keyed by entry id — a marker has no cue id at all.
            const byId = new Map(stack.cues.map((cue) => [cue.entryId, cue]))
            const reordered = entryIds
              .map((id) => byId.get(id))
              .filter((cue): cue is CueStackCueEntry => cue != null)
            // Anything the request didn't name keeps its relative order at the end, matching
            // the server, which appends the entries a request leaves out.
            const named = new Set(entryIds)
            for (const cue of stack.cues) {
              if (!named.has(cue.entryId)) reordered.push(cue)
            }
            reordered.forEach((cue, index) => {
              cue.sortOrder = index
            })
            stack.cues = reordered
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        'CueList',
      ],
    }),

    /**
     * A marker entry — a labelled divider in a stack's list, not a cue (lighting7 cue model plan
     * D12). Created, renamed and removed on the stack, never through the cue routes.
     */
    createMarkerEntry: build.mutation<
      CueStackCueEntry,
      { projectId: number; stackId: number } & MarkerEntryRequest
    >({
      query: ({ projectId, stackId, ...body }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/markers`,
        method: 'POST',
        body,
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
      ],
    }),

    renameMarkerEntry: build.mutation<
      CueStackCueEntry,
      { projectId: number; stackId: number; entryId: number; label: string }
    >({
      query: ({ projectId, stackId, entryId, label }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/markers/${entryId}`,
        method: 'PUT',
        body: { label },
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
      ],
    }),

    deleteMarkerEntry: build.mutation<void, { projectId: number; stackId: number; entryId: number }>({
      query: ({ projectId, stackId, entryId }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/markers/${entryId}`,
        method: 'DELETE',
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'PromptBook', id: projectId },
      ],
    }),

    /**
     * *Add to stack…*: a new entry naming the cue, appended and auto-numbered. The cue's other
     * entries are untouched — it is shared, not moved.
     */
    addCueToStack: build.mutation<CueStack, { projectId: number; stackId: number; cueId: number }>({
      query: ({ projectId, stackId, cueId }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/add-cue`,
        method: 'POST',
        body: { cueId },
      }),
      invalidatesTags: (_result, _error, { projectId, cueId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        { type: 'Cue', id: cueId },
      ],
    }),

    /**
     * *Move to stack…*: the entry moves whole to the end of `toStackId` — its number, follow and
     * prompt-book anchor go with it — rather than being added there and removed here.
     */
    moveCueStackEntry: build.mutation<
      { stackId: number; entryId: number },
      { projectId: number; stackId: number; entryId: number; cueId: number; toStackId: number }
    >({
      query: ({ projectId, stackId, entryId, toStackId }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/entries/${entryId}/move`,
        method: 'POST',
        body: { toStackId },
      }),
      invalidatesTags: (_result, _error, { projectId, cueId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        { type: 'Cue', id: cueId },
        'PromptBook',
      ],
    }),

    /**
     * *Remove from stack*: deletes the entry, never the cue — a cue whose last entry this was is
     * left loose. The entry's anchor goes with it. `cueId` only keys the cue's caches.
     */
    removeCueStackEntry: build.mutation<
      void,
      { projectId: number; stackId: number; entryId: number; cueId: number }
    >({
      query: ({ projectId, stackId, entryId }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/entries/${entryId}`,
        method: 'DELETE',
      }),
      async onQueryStarted({ projectId, stackId, entryId }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          cueStacksApi.util.updateQueryData('projectCueStackList', projectId, (draft) => {
            const stack = draft.find((s) => s.id === stackId)
            if (stack) stack.cues = stack.cues.filter((c) => c.entryId !== entryId)
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: (_result, _error, { projectId, cueId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        { type: 'Cue', id: cueId },
        'PromptBook',
      ],
    }),

    /**
     * An entry's number and follow — the entry's, not the cue's, so a shared cue numbers each place
     * on its own. `cueId` keys the cue's own read and the save indicator.
     */
    patchCueStackEntry: build.mutation<
      CueStackCueEntry,
      { projectId: number; stackId: number; entryId: number; cueId: number; changeId?: string } & CueEntryPatch
    >({
      query: ({ projectId, stackId, entryId, cueId: _cueId, changeId, ...body }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/entries/${entryId}`,
        method: 'PATCH',
        body,
        headers: changeHeaders(changeId),
      }),
      invalidatesTags: (_result, _error, { cueId }) => [{ type: 'CueDetail', id: cueId }],
    }),

    activateCueStack: build.mutation<
      CueStackActivateResponse,
      { projectId: number; stackId: number } & ActivateCueStackRequest
    >({
      query: ({ projectId, stackId, ...body }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/activate`,
        method: 'POST',
        body,
      }),
      // Optimistic update: immediately set the live entry so the UI highlights correctly
      async onQueryStarted({ projectId, stackId, entryId }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          cueStacksApi.util.updateQueryData('projectCueStackList', projectId, (draft) => {
            const stack = draft.find((s) => s.id === stackId)
            if (stack) {
              const row = stack.cues.filter(isCueRow).find((c) => entryId == null || c.entryId === entryId)
              stack.activeEntryId = row?.entryId ?? null
              stack.activeCueId = row?.id ?? null
            }
          }),
        )
        try {
          const { data } = await queryFulfilled
          dispatch(
            cueStacksApi.util.updateQueryData('projectCueStackList', projectId, (draft) => {
              const stack = draft.find((s) => s.id === stackId)
              if (stack) {
                stack.activeEntryId = data.entryId
                stack.activeCueId = data.cueId
              }
            }),
          )
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: () => [
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),

    deactivateCueStack: build.mutation<
      CueStackDeactivateResponse,
      // `snap` lets go at once; without it the stack fades over its release time (busk-stack plan D6).
      { projectId: number; stackId: number; snap?: boolean }
    >({
      query: ({ projectId, stackId, snap }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/deactivate`,
        method: 'POST',
        body: snap ? { snap: true } : {},
      }),
      // Optimistic update: clear the live entry and its cue immediately
      async onQueryStarted({ projectId, stackId }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          cueStacksApi.util.updateQueryData('projectCueStackList', projectId, (draft) => {
            const stack = draft.find((s) => s.id === stackId)
            if (stack) {
              stack.activeCueId = null
              stack.activeEntryId = null
            }
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: () => [
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),

    advanceCueStack: build.mutation<
      // A GO past the last cue of a Release stack answers the stack stopped (busk-stack plan D3).
      CueStackActivateResponse | CueStackDeactivateResponse,
      { projectId: number; stackId: number } & AdvanceCueStackRequest
    >({
      query: ({ projectId, stackId, ...body }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/advance`,
        method: 'POST',
        body,
      }),
      // Optimistic update: compute next cue locally for instant feedback
      async onQueryStarted({ projectId, stackId, direction }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          cueStacksApi.util.updateQueryData('projectCueStackList', projectId, (draft) => {
            const stack = draft.find((s) => s.id === stackId)
            if (!stack || stack.cues.length === 0) return
            // Markers are never gone to, so the walk is over the cue entries alone — by entry, since
            // a stack may name one cue twice.
            const cues = stack.cues.filter(isCueRow)
            if (cues.length === 0) return
            const currentIdx = cues.findIndex((c) => c.entryId === stack.activeEntryId)
            const delta = direction === 'FORWARD' ? 1 : -1
            const pastEnd = delta === 1 && !stack.loop && currentIdx === cues.length - 1
            // Past the last cue of a Release stack the desk stops it.
            if (pastEnd && stack.releaseAtEnd) {
              stack.activeCueId = null
              stack.activeEntryId = null
              return
            }
            // A Continue stack hands over to the next stack, which the answer names.
            if (pastEnd && stack.continueAtEnd) return
            let nextIdx = currentIdx + delta
            if (stack.loop) {
              nextIdx = ((nextIdx % cues.length) + cues.length) % cues.length
            } else {
              nextIdx = Math.max(0, Math.min(cues.length - 1, nextIdx))
            }
            const next = cues[nextIdx]
            if (next) {
              stack.activeCueId = next.id
              stack.activeEntryId = next.entryId
            }
          }),
        )
        try {
          const { data } = await queryFulfilled
          dispatch(
            cueStacksApi.util.updateQueryData('projectCueStackList', projectId, (draft) => {
              // A Continue stack's GO past its end answers the next stack's GO; the stack it left
              // goes as that cue lands, which the run-state frames report.
              const stack = draft.find((s) => s.id === data.stackId)
              if (stack) {
                const live = 'cueId' in data ? data : null
                stack.activeCueId = live?.cueId ?? null
                stack.activeEntryId = live?.entryId ?? null
              }
            }),
          )
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: () => [
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),

    // `goToCueInStack` stood here, with the same optimistic cache patch `activateCueStack`
    // carries. Jumping to a cue *is* `activateCueStack({ entryId })` — one endpoint whether the
    // stack was already live or not — so the go-to POST had no caller.

    /**
     * Arm the next GO. No optimistic cache patch: the instant row highlight is the runner slice's
     * `setStandby` dispatch in `useShowTransport`, and the server's `cueRunStateChanged` frame is
     * what every session (this one included) ends up believing.
     */
    /** `entryId` names the stack entry to arm (lighting7 cue model plan P2); null disarms. */
    setCueStackStandby: build.mutation<
      CueStackRunState,
      { projectId: number; stackId: number; entryId: number | null }
    >({
      query: ({ projectId, stackId, entryId }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/standby`,
        method: 'POST',
        body: { entryId },
      }),
    }),

    /**
     * What a cue *would* look like on stage, composed by the backend's own resolver. Layer 4
     * only — see `PreviewCueResponse`.
     *
     * A plain GET: the backend sweep's F4 moved this off POST since it only reads (see
     * `docs/api-conventions.md` §"POST-for-read" in the backend repo). Several stage surfaces can
     * be mounted at once (the Stage route's canvas and the globally-mounted overview panel), and
     * RTK Query collapses their identical args into one request; the subscribers all see the same
     * `isError`, so the View menu can say a preview failed rather than describing a look nobody is
     * being shown.
     *
     * `entryId` (the stack entry, cue model plan P2) is required rather than "null means the
     * effective next": under a query the arg *is* the cache key, and a key meaning "whatever the
     * server currently thinks" would serve one cue's look under another cue's identity. The caller
     * knows the id — the server broadcasts it.
     */
    previewCueLook: build.query<
      PreviewCueResponse,
      { projectId: number; stackId: number; entryId: number }
    >({
      query: ({ projectId, stackId, entryId }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/preview`,
        params: { entryId },
      }),
    }),

    /**
     * [previewCueLook] for a cue with no entry — composed as a loose press would land it, above
     * every stack (show-cue-editing plan §3.7): the Stage view's *Cue in edit* for a loose cue, or
     * one in several places opened from none. Same answer, same three limits.
     */
    previewLooseCue: build.query<PreviewCueResponse, { projectId: number; cueId: number }>({
      query: ({ projectId, cueId }) => ({ url: `projects/${projectId}/cues/${cueId}/preview` }),
    }),

    sortCueStackByCueNumber: build.mutation<
      SortByCueNumberResponse,
      { projectId: number; stackId: number }
    >({
      query: ({ projectId, stackId }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/sort-by-cue-number`,
        method: 'POST',
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        'CueList',
      ],
    }),

    /** Number the named entries `start`, `start + step`, … in stack order, as explicit whole numbers. */
    renumberCueStackEntries: build.mutation<CueStack, { projectId: number; stackId: number } & RenumberEntriesRequest>({
      query: ({ projectId, stackId, ...body }) => ({
        url: `projects/${projectId}/cue-stacks/${stackId}/renumber`,
        method: 'POST',
        body,
      }),
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'CueStackList', id: projectId },
        'CueStackList',
        { type: 'CueList', id: projectId },
        'CueList',
        'Cue',
      ],
    }),

    // ─── Program transport (project playhead over the ordered stacks) ─────────
    // `activateProgram`, `advanceProgram` and `goToStack` leave the stack list alone: each stack they
    // move sends its own `cueRunStateChanged`, which the bridge below patches into it.

    activateProgram: build.mutation<ProgramActivateResponse, { projectId: number }>({
      query: ({ projectId }) => ({ url: `projects/${projectId}/show/activate`, method: 'POST' }),
      // Patch the playhead as soon as the server confirms so `isShowActive` flips immediately.
      async onQueryStarted({ projectId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(
            cueStacksApi.util.updateQueryData('projectProgramState', projectId, (draft) => {
              draft.activeStackId = data.activeStackId
            }),
          )
        } catch {
          // Mutation failed — nothing to patch
        }
      },
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'ProgramState', id: projectId },
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),

    deactivateProgram: build.mutation<void, { projectId: number }>({
      query: ({ projectId }) => ({ url: `projects/${projectId}/show/deactivate`, method: 'POST' }),
      async onQueryStarted({ projectId }, { dispatch, queryFulfilled }) {
        try {
          await queryFulfilled
          dispatch(
            cueStacksApi.util.updateQueryData('projectProgramState', projectId, (draft) => {
              draft.activeStackId = null
            }),
          )
        } catch {
          // Mutation failed — nothing to patch
        }
      },
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'ProgramState', id: projectId },
        'CueStackList',
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),

    advanceProgram: build.mutation<
      ProgramActivateResponse,
      { projectId: number } & AdvanceProgramRequest
    >({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/show/advance`,
        method: 'POST',
        body,
      }),
      async onQueryStarted({ projectId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(
            cueStacksApi.util.updateQueryData('projectProgramState', projectId, (draft) => {
              draft.activeStackId = data.activeStackId
            }),
          )
        } catch {
          // Mutation failed — nothing to patch
        }
      },
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'ProgramState', id: projectId },
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),

    goToStack: build.mutation<
      ProgramActivateResponse,
      { projectId: number } & GoToStackRequest
    >({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/show/go-to`,
        method: 'POST',
        body,
      }),
      async onQueryStarted({ projectId, stackId }, { dispatch, queryFulfilled }) {
        // The playhead only: which cue a bare go-to lands on is the server's decision, and this
        // side must not guess it.
        const patch = dispatch(
          cueStacksApi.util.updateQueryData('projectProgramState', projectId, (draft) => {
            draft.activeStackId = stackId
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patch.undo()
        }
      },
      invalidatesTags: (_result, _error, { projectId }) => [
        { type: 'ProgramState', id: projectId },
        'FixtureFx',
        'GroupActiveFxList',
      ],
    }),
  }),
  overrideExisting: false,
})

// Subscribe to WebSocket program-state changes (activate/deactivate/advance/go-to). Patches
// activeStackId directly so the playhead updates immediately in other browsers without a refetch.
lightingApi.cueStacks.subscribeToProgramState(function (event) {
  store.dispatch(
    cueStacksApi.util.updateQueryData('projectProgramState', event.projectId, (draft) => {
      draft.activeStackId = event.activeStackId
    }),
  )
})

// Subscribe to per-stack run state (live cue, armed next, fade). Two jobs: keep the runner
// slice — which drives the NEXT pill and the fade animation — following whichever surface moved
// the show, and patch the cached stack, along with any read of the list still on its way.
lightingApi.cueStacks.subscribeToRunState(function (event: CueRunStateEvent) {
  store.dispatch(applyServerRunState(event))
  runStatesSinceRead.get(event.projectId)?.set(event.stackId, event)
  store.dispatch(
    cueStacksApi.util.updateQueryData('projectCueStackList', event.projectId, (draft) => putRunState(draft, event)),
  )
})

export const {
  useProjectCueStackListQuery,
  useProjectProgramStateQuery,
  useCreateProjectCueStackMutation,
  useSaveProjectCueStackMutation,
  useDeleteProjectCueStackMutation,
  useReorderCueStacksMutation,
  useReorderCueStackCuesMutation,
  useActivateCueStackMutation,
  useDeactivateCueStackMutation,
  useAdvanceCueStackMutation,
  useSetCueStackStandbyMutation,
  useCreateMarkerEntryMutation,
  useRenameMarkerEntryMutation,
  useAddCueToStackMutation,
  useRemoveCueStackEntryMutation,
  useMoveCueStackEntryMutation,
  usePatchCueStackEntryMutation,
  useDeleteMarkerEntryMutation,
  usePreviewCueLookQuery,
  useCueStackTimelineQuery,
  useCueStackRigColumnsQuery,
  useSetCueStackRigColumnsMutation,
  useCueStackTimelineRigQuery,
  useCueStackMoveInDarkQuery,
  useEditCueStackTimelineMutation,
  useCheckCueStackTimelineEditMutation,
  usePreviewLooseCueQuery,
  useSortCueStackByCueNumberMutation,
  useRenumberCueStackEntriesMutation,
  useActivateProgramMutation,
  useDeactivateProgramMutation,
  useAdvanceProgramMutation,
  useGoToStackMutation,
} = cueStacksApi

/** A stack's three Timeline reads as the desk holds them now, past the cache; each lands in the entry the view draws from. */
export async function readCueStackTimeline(projectId: number, stackId: number): Promise<{ timeline: StackTimeline; rig: TimelineRig; dark: StackMoveInDarkPlan }> {
  const args = { projectId, stackId }
  const now = { forceRefetch: true, subscribe: false }
  const { cueStackTimeline, cueStackTimelineRig, cueStackMoveInDark } = cueStacksApi.endpoints
  const [timeline, rig, dark] = await Promise.all([
    store.dispatch(cueStackTimeline.initiate(args, now)).unwrap(),
    store.dispatch(cueStackTimelineRig.initiate(args, now)).unwrap(),
    store.dispatch(cueStackMoveInDark.initiate(args, now)).unwrap(),
  ])
  return { timeline, rig, dark }
}
