import { restApi } from './restApi'
import { lightingApi } from '../api/lightingApi'
import { store } from './index'
import type {
  PromptBookDetails,
  NewPromptBookRequest,
  UpsertAnchorRequest,
  AnnotationRequest,
  CueAnchorDto,
  CueLocationDto,
  AnnotationDto,
  ScriptUploadResponse,
  ScriptTextResponse,
  BookmarkDto,
  BookmarkRequest,
  BookmarkMarkerDto,
  BookmarkMarkersResponse,
} from '../api/promptBooksApi'
export type {
  BookmarkDto,
  BookmarkKind,
  PromptBookDetails,
  CueAnchorDto,
  CueLocationDto,
  AnnotationDto,
  Rect,
  Region,
  AnnotationKind,
  NoteTone,
} from '../api/promptBooksApi'

// Subscribe to WebSocket prompt book changes - invalidate the prompt book cache
lightingApi.promptBooks.subscribe(function () {
  store.dispatch(restApi.util.invalidateTags(['PromptBook']))
})

export const promptBooksApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    // The project's single prompt book. A 404 means "no book imported yet" — the
    // viewer treats that as its empty/import state.
    projectPromptBook: build.query<PromptBookDetails, number>({
      query: (projectId) => `projects/${projectId}/prompt-book`,
      providesTags: ['PromptBook'],
    }),

    // Per-cue reading positions from the project's prompt book, for the Run view.
    // Tagged PromptBook so it rides the same invalidation as anchor edits (both the
    // anchor mutations and the WS promptBookChanged echo refresh it), and CueStackList
    // because a follower reads at the head of its sequence, which a follow or a reorder moves.
    projectCueLocations: build.query<CueLocationDto[], number>({
      query: (projectId) => `projects/${projectId}/cue-locations`,
      providesTags: (_result, _error, projectId) => ['PromptBook', { type: 'CueStackList', id: projectId }, 'CuePlaces'],
    }),

    /**
     * The desk's reading of the book's script (prompt-book navigation plan D1), for find. Keyed by
     * the script's hash, so a new script refetches and an edit to the book does not; a `BUILDING`
     * answer is polled by the caller. Untagged: the index changes only with the hash.
     */
    projectScriptText: build.query<ScriptTextResponse, { projectId: number; scriptHash: string }>({
      query: ({ projectId }) => `projects/${projectId}/prompt-book/text`,
    }),

    // Create or replace the project's prompt book (idempotent PUT — the show has one).
    setPromptBook: build.mutation<PromptBookDetails, { projectId: number } & NewPromptBookRequest>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/prompt-book`,
        method: 'PUT',
        body,
      }),
      // Optimistic update for in-place edits (e.g. the front-matter stepper) so the
      // page label reflects immediately. A no-op on first import (nothing cached yet);
      // the invalidation below still refetches the authoritative book.
      async onQueryStarted({ projectId, coverPages }, { dispatch, queryFulfilled }) {
        if (coverPages == null) return
        const patchResult = dispatch(
          promptBooksApi.util.updateQueryData('projectPromptBook', projectId, (draft) => {
            draft.coverPages = coverPages
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: ['PromptBook'],
    }),

    uploadScriptDoc: build.mutation<ScriptUploadResponse, { projectId: number; bytes: ArrayBuffer }>({
      query: ({ projectId, bytes }) => ({
        url: `projects/${projectId}/prompt-book/scripts`,
        method: 'POST',
        body: bytes,
        headers: { 'Content-Type': 'application/octet-stream' },
      }),
    }),

    /** Anchors are addressed by stack entry; `cueId` is the entry's cue, for the optimistic row. */
    upsertAnchor: build.mutation<
      CueAnchorDto,
      { projectId: number; entryId: number; cueId: number } & UpsertAnchorRequest
    >({
      query: ({ projectId, entryId, cueId: _cueId, ...body }) => ({
        url: `projects/${projectId}/prompt-book/anchors/${entryId}`,
        method: 'PUT',
        body,
      }),
      // Optimistic update: patch the anchor into the book cache immediately so a
      // drag commit doesn't snap back while waiting for the server.
      async onQueryStarted({ projectId, entryId, cueId, region, label }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          promptBooksApi.util.updateQueryData('projectPromptBook', projectId, (draft) => {
            const existing = draft.anchors.find((a) => a.entryId === entryId)
            if (existing) {
              existing.region = region
              existing.label = label ?? null
            } else {
              draft.anchors.push({ cueId, entryId, region, label: label ?? null })
            }
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: ['PromptBook'],
    }),

    deleteAnchor: build.mutation<void, { projectId: number; entryId: number }>({
      query: ({ projectId, entryId }) => ({
        url: `projects/${projectId}/prompt-book/anchors/${entryId}`,
        method: 'DELETE',
      }),
      async onQueryStarted({ projectId, entryId }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          promptBooksApi.util.updateQueryData('projectPromptBook', projectId, (draft) => {
            draft.anchors = draft.anchors.filter((a) => a.entryId !== entryId)
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: ['PromptBook'],
    }),

    createAnnotation: build.mutation<
      AnnotationDto,
      { projectId: number } & AnnotationRequest
    >({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/prompt-book/annotations`,
        method: 'POST',
        body,
      }),
      invalidatesTags: ['PromptBook'],
    }),

    updateAnnotation: build.mutation<
      AnnotationDto,
      { projectId: number; annotationId: number } & AnnotationRequest
    >({
      query: ({ projectId, annotationId, ...body }) => ({
        url: `projects/${projectId}/prompt-book/annotations/${annotationId}`,
        method: 'PUT',
        body,
      }),
      invalidatesTags: ['PromptBook'],
    }),

    deleteAnnotation: build.mutation<void, { projectId: number; annotationId: number }>({
      query: ({ projectId, annotationId }) => ({
        url: `projects/${projectId}/prompt-book/annotations/${annotationId}`,
        method: 'DELETE',
      }),
      async onQueryStarted({ projectId, annotationId }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          promptBooksApi.util.updateQueryData('projectPromptBook', projectId, (draft) => {
            draft.annotations = draft.annotations.filter((n) => n.id !== annotationId)
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: ['PromptBook'],
    }),

    createBookmark: build.mutation<BookmarkDto, { projectId: number } & BookmarkRequest>({
      query: ({ projectId, ...body }) => ({
        url: `projects/${projectId}/prompt-book/bookmarks`,
        method: 'POST',
        body,
      }),
      invalidatesTags: ['PromptBook'],
    }),

    /** Optimistic, so a dragged flag does not snap back while the write is in flight. */
    updateBookmark: build.mutation<BookmarkDto, { projectId: number; bookmarkId: number } & BookmarkRequest>({
      query: ({ projectId, bookmarkId, ...body }) => ({
        url: `projects/${projectId}/prompt-book/bookmarks/${bookmarkId}`,
        method: 'PUT',
        body,
      }),
      async onQueryStarted({ projectId, bookmarkId, kind, title, label, page, y }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          promptBooksApi.util.updateQueryData('projectPromptBook', projectId, (draft) => {
            const bookmark = draft.bookmarks.find((b) => b.id === bookmarkId)
            if (bookmark) Object.assign(bookmark, { kind, title, label: label ?? null, page, y })
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: ['PromptBook'],
    }),

    deleteBookmark: build.mutation<void, { projectId: number; bookmarkId: number }>({
      query: ({ projectId, bookmarkId }) => ({
        url: `projects/${projectId}/prompt-book/bookmarks/${bookmarkId}`,
        method: 'DELETE',
      }),
      async onQueryStarted({ projectId, bookmarkId }, { dispatch, queryFulfilled }) {
        const patchResult = dispatch(
          promptBooksApi.util.updateQueryData('projectPromptBook', projectId, (draft) => {
            draft.bookmarks = draft.bookmarks.filter((b) => b.id !== bookmarkId)
          }),
        )
        try {
          await queryFulfilled
        } catch {
          patchResult.undo()
        }
      },
      invalidatesTags: ['PromptBook'],
    }),

    /** The whole outline in one write: the PDF outline's import. */
    /** With `ifEmpty`, refused (409) when the book has any bookmark, so it can delete none. */
    replaceBookmarks: build.mutation<
      BookmarkDto[],
      { projectId: number; bookmarks: BookmarkRequest[]; ifEmpty?: boolean }
    >({
      query: ({ projectId, bookmarks, ifEmpty }) => ({
        url: `projects/${projectId}/prompt-book/bookmarks`,
        method: 'PUT',
        body: ifEmpty ? { bookmarks, ifEmpty } : { bookmarks },
      }),
      invalidatesTags: ['PromptBook'],
    }),

    /** *Add as stack marker* for one bookmark (D4); 409 when no cue is anchored after it. */
    addBookmarkMarker: build.mutation<BookmarkMarkerDto, { projectId: number; bookmarkId: number; stackId?: number }>({
      query: ({ projectId, bookmarkId, stackId }) => ({
        url: `projects/${projectId}/prompt-book/bookmarks/${bookmarkId}/marker`,
        method: 'POST',
        body: stackId == null ? {} : { stackId },
      }),
      invalidatesTags: (_result, _error, { projectId }) => [{ type: 'CueStackList', id: projectId }, 'CueStackList'],
    }),

    /** *Add as stack marker* for several bookmarks in one write, as Contents does for a kind. */
    addBookmarkMarkers: build.mutation<BookmarkMarkersResponse, { projectId: number; bookmarkIds: number[] }>({
      query: ({ projectId, bookmarkIds }) => ({
        url: `projects/${projectId}/prompt-book/bookmarks/markers`,
        method: 'POST',
        body: { bookmarkIds },
      }),
      invalidatesTags: (_result, _error, { projectId }) => [{ type: 'CueStackList', id: projectId }, 'CueStackList'],
    }),
  }),
  overrideExisting: false,
})

export const {
  useProjectPromptBookQuery,
  useProjectCueLocationsQuery,
  useProjectScriptTextQuery,
  useSetPromptBookMutation,
  useUploadScriptDocMutation,
  useUpsertAnchorMutation,
  useDeleteAnchorMutation,
  useCreateAnnotationMutation,
  useUpdateAnnotationMutation,
  useDeleteAnnotationMutation,
  useCreateBookmarkMutation,
  useUpdateBookmarkMutation,
  useDeleteBookmarkMutation,
  useReplaceBookmarksMutation,
  useAddBookmarkMarkerMutation,
  useAddBookmarkMarkersMutation,
} = promptBooksApi
