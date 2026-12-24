import { lightingApi } from '../api/lightingApi'
import { Status } from '../api/statusApi'
import { isNoAnswer, saveQueue, setChangeStateSource, type ChangeState } from '../lib/saveQueue'
import { store } from './index'
import { restApi } from './restApi'

/**
 * This window's save queue (`lib/saveQueue`) joined to the desk: how a change it never heard back
 * about is asked after, when the connection drops and comes back, and the question a window asks
 * before it closes on changes it has not saved. `Layout` loads it.
 */
const savesApi = restApi.injectEndpoints({
  endpoints: (build) => ({
    savedChange: build.query<{ state: ChangeState }, { projectId: number; id: string; ageMs: number }>({
      query: ({ projectId, id, ageMs }) => `projects/${projectId}/history/changes/${id}?ageMs=${Math.max(0, Math.round(ageMs))}`,
      keepUnusedDataFor: 0,
    }),
  }),
  overrideExisting: false,
})

setChangeStateSource((projectId, id, ageMs, signal) => {
  const asked = store.dispatch(savesApi.endpoints.savedChange.initiate({ projectId, id, ageMs }, { forceRefetch: true, subscribe: false }))
  signal.addEventListener('abort', () => asked.abort())
  return asked.unwrap().then(
    (answer) => answer.state,
    (error: unknown) => {
      if (isNoAnswer(error)) throw error
      return 'UNKNOWN' as const
    },
  )
})

// The page's own first connection is not one that dropped.
let seenOpen = false
lightingApi.status.subscribe((status) => {
  if (status === Status.OPEN) seenOpen = true
  if (seenOpen) saveQueue.setOnline(status === Status.OPEN)
})

window.addEventListener('beforeunload', (e) => {
  if (saveQueue.getSnapshot().count > 0) e.preventDefault()
})
