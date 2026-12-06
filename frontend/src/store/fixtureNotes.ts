import { restApi } from './restApi'
import { lightingApi } from '../api/lightingApi'
import { store } from './index'

export type FixtureNoteKind = 'LAMP' | 'GEL' | 'FOCUS' | 'DATA' | 'OTHER'

/**
 * A note against a fixture (phone-views plan D22, D23): the desk's, keyed by the patch's uuid, never
 * synced. Open while [resolvedAt] is null.
 */
export interface FixtureNote {
  id: number
  patchUuid: string
  /** The fixture's name when the note was written, for a note whose fixture is not in the rig. */
  fixtureLabel: string
  kind: FixtureNoteKind
  text?: string | null
  createdAt: string
  createdBy: string
  resolvedAt?: string | null
  resolvedBy?: string | null
}

export interface CreateFixtureNoteRequest {
  patchUuid: string
  fixtureLabel: string
  kind: FixtureNoteKind
  text?: string
}

export interface UpdateFixtureNoteRequest {
  id: number
  kind?: FixtureNoteKind
  /** `''` clears the text. */
  text?: string
  /** True ticks the note off, false reopens it. */
  resolved?: boolean
}

const NO_NOTES: FixtureNote[] = []

/** `GET /fixture-notes` and its writes, desk-level and for both roles. */
export const fixtureNotesApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    fixtureNoteList: build.query<FixtureNote[], void>({
      query: () => 'fixture-notes',
      providesTags: ['FixtureNotes'],
    }),
    createFixtureNote: build.mutation<FixtureNote, CreateFixtureNoteRequest>({
      query: (body) => ({ url: 'fixture-notes', method: 'POST', body }),
      invalidatesTags: ['FixtureNotes'],
    }),
    updateFixtureNote: build.mutation<FixtureNote, UpdateFixtureNoteRequest>({
      query: ({ id, ...body }) => ({ url: `fixture-notes/${id}`, method: 'PUT', body }),
      invalidatesTags: ['FixtureNotes'],
    }),
    deleteFixtureNote: build.mutation<void, number>({
      query: (id) => ({ url: `fixture-notes/${id}`, method: 'DELETE' }),
      invalidatesTags: ['FixtureNotes'],
    }),
  }),
  overrideExisting: false,
})

export const {
  useFixtureNoteListQuery,
  useCreateFixtureNoteMutation,
  useUpdateFixtureNoteMutation,
  useDeleteFixtureNoteMutation,
} = fixtureNotesApi

/** Every note, or an empty list until they load. */
export function useFixtureNotes(options?: { skip?: boolean }): FixtureNote[] {
  const { data } = useFixtureNoteListQuery(undefined, options)
  return data ?? NO_NOTES
}

// Another client wrote a note. Machine-scoped, so it arrives beside the install's frame rather than on
// the per-project fixtures bus — see `plugins/MachineSocket.kt`.
lightingApi.fixtureNotes.subscribe(() => {
  store.dispatch(restApi.util.invalidateTags(['FixtureNotes']))
})
