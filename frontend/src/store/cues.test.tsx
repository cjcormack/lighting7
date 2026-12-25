// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, renderHook } from '@testing-library/react'
import type { ReactNode } from 'react'
import { Provider } from 'react-redux'
import { cueHoldsWs, failWith, installRecordingFetch, installRelativeUrlRequest } from '@/test/backendMock'

// lightingApi opens a real WebSocket at import; mock it (also stubs the cues /
// cueStacks WS subscriptions the store registers at module load).
vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

import { store } from './index'
import { restApi } from './restApi'
import { useCueRings } from './cueHolds'
import { cuesApi } from './cues'
import { toRead } from './records'
import type { ChangedRecord } from '@/api/recordsWsApi'

/**
 * FS-BUG-CUESLOT-LIVENESS, and the cue model plan's holds: "is this cue on stage?" comes from
 * `cueHolds.state` — every cue a stack or a press holds — never from the FX effect stream. A rows-only
 * cue spawns no FxInstance, so an effect-derived answer reads it as never running; and a cue a pad
 * holds loose is live with no stack behind it, so the stacks' playheads are not the answer either.
 */
describe('active cue liveness', () => {
  beforeEach(() => {
    installRelativeUrlRequest()
    installRecordingFetch({})
    cueHoldsWs.frame = { projectId: null, cues: [] }
  })

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  const wrapper = ({ children }: { children: ReactNode }) => <Provider store={store}>{children}</Provider>

  it('seeds from the last frame, with no effects anywhere', async () => {
    cueHoldsWs.frame = {
      projectId: 1,
      cues: [{ cueId: 7, priority: 1000, holds: [{ kind: 'STACK', stackId: 2, entryId: 70 }] }],
    }
    const cues = renderHook(() => useCueRings(1), { wrapper })
    await vi.waitFor(() => expect(cues.result.current.has(7)).toBe(true))
    expect(cues.result.current.has(9)).toBe(false)
  })

  it('follows cueHolds.state frames — a loose hold on, then off', async () => {
    const cues = renderHook(() => useCueRings(1), { wrapper })
    await vi.waitFor(() => expect(cueHoldsWs.callback).not.toBeNull())

    act(() => {
      cueHoldsWs.callback?.({ projectId: 1, cues: [{ cueId: 9, priority: 2_000_000_001, holds: [{ kind: 'LOOSE', seq: 1 }] }] })
    })
    await vi.waitFor(() => expect(cues.result.current.has(9)).toBe(true))

    act(() => {
      cueHoldsWs.callback?.({ projectId: 1, cues: [] })
    })
    await vi.waitFor(() => expect(cues.result.current.has(9)).toBe(false))
  })

  it('reads another project’s frame as nothing live', async () => {
    cueHoldsWs.frame = { projectId: 2, cues: [{ cueId: 7, priority: 1000, holds: [{ kind: 'LOOSE', seq: 1 }] }] }
    const cues = renderHook(() => useCueRings(1), { wrapper })
    await vi.waitFor(() => expect(cueHoldsWs.callback).not.toBeNull())
    expect(cues.result.current.size).toBe(0)
  })

  it('subscribes nothing without a project id', () => {
    const { result } = renderHook(() => useCueRings(undefined), { wrapper })
    expect(result.current.size).toBe(0)
  })
})

/** D11: a cue a press holds draws solid, one only a stack holds draws an outline. */
describe('cue rings', () => {
  beforeEach(() => {
    installRelativeUrlRequest()
    installRecordingFetch({})
  })

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  const wrapper = ({ children }: { children: ReactNode }) => <Provider store={store}>{children}</Provider>

  it('is loose wherever a press holds the cue, stack where only stacks do', async () => {
    cueHoldsWs.frame = {
      projectId: 1,
      cues: [
        { cueId: 7, priority: 1000, holds: [{ kind: 'STACK', stackId: 2, entryId: 70 }] },
        {
          cueId: 8,
          priority: 2_000_000_002,
          holds: [
            { kind: 'STACK', stackId: 2, entryId: 80 },
            { kind: 'LOOSE', seq: 2 },
          ],
        },
      ],
    }
    const rings = renderHook(() => useCueRings(1), { wrapper })
    await vi.waitFor(() => expect(rings.result.current.size).toBe(2))
    expect(rings.result.current.get(7)).toBe('stack')
    expect(rings.result.current.get(8)).toBe('loose')
    expect(rings.result.current.get(9)).toBeUndefined()
  })
})

/** The reads for a view that wants one cue's name, or the number of cues, and not the whole list. */
describe('the small cue reads', () => {
  beforeEach(() => installRelativeUrlRequest())

  afterEach(() => {
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  const nameOf = (cueId: number) => store.dispatch(cuesApi.endpoints.projectCueName.initiate({ projectId: 1, cueId }))

  it('names one cue, and says null for one the project does not have', async () => {
    installRecordingFetch({
      'projects/1/cues/7': { id: 7, uuid: 'u7', name: 'Storm', notes: 'long' },
      'projects/1/cues/8': failWith(404),
      'projects/1/cues/9': failWith(500),
    })
    expect((await nameOf(7)).data).toEqual({ id: 7, uuid: 'u7', name: 'Storm' })
    expect((await nameOf(8)).data).toBeNull()
    const failed = await nameOf(9)
    expect(failed.data).toBeUndefined()
    expect(failed.isError).toBe(true)
  })

  it('reads both again when a cue changes', async () => {
    const routes: Record<string, unknown> = { 'projects/1/cues/7': { id: 7, uuid: 'u7', name: 'Storm' }, 'projects/1': { id: 1, cueCount: 3 } }
    installRecordingFetch(routes)
    const name = nameOf(7)
    const count = store.dispatch(cuesApi.endpoints.projectCueCount.initiate(1))
    expect((await name).data?.name).toBe('Storm')
    expect((await count).data).toBe(3)

    routes['projects/1/cues/7'] = { id: 7, uuid: 'u7', name: 'Thunder' }
    routes['projects/1'] = { id: 1, cueCount: 4 }
    const renamed: ChangedRecord = { folder: 'cues', id: 7, uuid: 'u7', change: 'changed', fields: ['name'], cueId: null, stackId: null }
    store.dispatch(restApi.util.invalidateTags(toRead([renamed]).tags))
    await vi.waitFor(() => {
      expect(cuesApi.endpoints.projectCueName.select({ projectId: 1, cueId: 7 })(store.getState()).data?.name).toBe('Thunder')
      expect(cuesApi.endpoints.projectCueCount.select(1)(store.getState()).data).toBe(4)
    })
    name.unsubscribe()
    count.unsubscribe()
  })
})
