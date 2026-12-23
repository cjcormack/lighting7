// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { Provider } from 'react-redux'
import { installRelativeUrlRequest } from '@/test/backendMock'
import { cueRow } from '@/test/cueEntries'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())
vi.mock('@/hooks/useFixtureLookup', () => ({ useFixtureLookup: () => ({ fixtures: HEADS.map((key) => ({ key, name: key })) }) }))
vi.mock('@/store/moveInDark', () => ({ useMoveInDarkHeads: () => [] }))

import { CueMoveInDarkSection } from '@/components/cues/editor/CueMoveInDarkSection'
import { notifyHistoryMoved } from '@/components/history/historyActions'
import { sentValues } from '@/lib/saveQueue/sentValues'
import { store } from '@/store'
import { useProjectCueQuery } from '@/store/cues'
import { restApi } from '@/store/restApi'
import type { Cue } from '@/api/cuesApi'
import { cueField } from './useSentValue'

const HEADS = ['a', 'b', 'c']
const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } })

/** The desk's one cue. A read answers what the cue held when it was asked, however long it is held for. */
const desk = { live: [] as string[], sent: [] as string[][], holding: false, reads: [] as (() => void)[] }

/** Lets the oldest held read through. */
const answerRead = async () => {
  await waitFor(() => expect(desk.reads.length).toBeGreaterThan(0))
  await act(async () => {
    desk.reads.shift()!()
    await new Promise((resolve) => setTimeout(resolve, 5))
  })
}

async function answer(request: Request): Promise<Response> {
  const cue = () => ({ id: 1, entryId: 101, cueStackId: 7, moveInDark: { mode: 'STACK', live: [...desk.live] } })
  if (request.method === 'PATCH') {
    const { moveInDark } = (await request.json()) as { moveInDark: { live: string[] } }
    desk.live = moveInDark.live
    desk.sent.push(moveInDark.live)
    return json(cue())
  }
  if (request.url.includes('/move-in-dark')) {
    const heads = HEADS.map((target) => ({ target, fromEntryId: 100, families: ['POSITION'] }))
    return json({ stackId: 7, rigLoaded: true, entries: [{ entryId: 101, cueId: 1, heads, live: [] }], summary: {} })
  }
  if (request.url.includes('/cue-stacks')) return json([{ id: 7, name: 'Main', cues: [cueRow(1, { entryId: 101 })] }])
  const read = json(cue())
  if (desk.holding) await new Promise<void>((resolve) => desk.reads.push(resolve))
  return read
}

function Section() {
  const { data } = useProjectCueQuery({ projectId: 1, cueId: 1, entryId: 101 })
  return data == null ? null : <CueMoveInDarkSection cue={data as Cue} projectId={1} locked={false} idBase="t" />
}

const draw = () => render(<Section />, { wrapper: ({ children }) => <Provider store={store}>{children}</Provider> })
const toggle = (head: string) => within(document.querySelector<HTMLElement>(`[data-head="${head}"]`)!).getByRole('radio', { name: 'Live' })
const drawnLive = () => HEADS.filter((head) => toggle(head).getAttribute('data-state') === 'on')
/** Keeps [head] live, and has the desk answer it. */
const keepLive = async (head: string) => {
  const saves = desk.sent.length
  fireEvent.click(toggle(head))
  await waitFor(() => expect(desk.sent).toHaveLength(saves + 1))
  await act(() => new Promise((resolve) => setTimeout(resolve, 5)))
}
const readAgain = () => act(async () => void store.dispatch(restApi.util.invalidateTags([{ type: 'Cue', id: 1 }])))

describe('a read asked for before the last save', () => {
  beforeEach(async () => {
    installRelativeUrlRequest()
    vi.stubGlobal('fetch', vi.fn((input: Request) => answer(input)))
    Object.assign(desk, { live: [], sent: [], holding: false, reads: [] })
    draw()
    await waitFor(() => expect(screen.getByText('Heads this cue lights')).toBeInTheDocument())
    desk.holding = true
    await keepLive('a')
    await keepLive('b')
  })
  afterEach(() => {
    cleanup()
    for (const read of desk.reads.splice(0)) read()
    store.dispatch(restApi.util.resetApiState())
    vi.unstubAllGlobals()
  })

  it('is not drawn over that save, nor built on', async () => {
    await answerRead()
    expect(drawnLive()).toEqual(['a', 'b'])
    await keepLive('c')
    expect(desk.sent).toEqual([['a'], ['a', 'b'], ['a', 'b', 'c']])
  })

  it('is not drawn by a control opened since', async () => {
    cleanup()
    draw()
    await answerRead()
    await waitFor(() => expect(drawnLive()).toEqual(['a', 'b']))
  })

  it('gives way to the next read, which has another window’s edit', async () => {
    await answerRead()
    desk.live = ['c']
    desk.holding = false
    await answerRead()
    // That one was asked for before the other window's edit.
    expect(drawnLive()).toEqual(['a', 'b'])
    await readAgain()
    await waitFor(() => expect(drawnLive()).toEqual(['c']))
  })

  it('shows what an undo put back, though the list reads as it did', async () => {
    await answerRead()
    desk.live = ['a']
    act(() => notifyHistoryMoved(1))
    expect(drawnLive()).toEqual(['a'])
    desk.holding = false
    await answerRead()
    await readAgain()
    await waitFor(() => expect(drawnLive()).toEqual(['a']))
    await keepLive('c')
    expect(desk.sent.at(-1)).toEqual(['a', 'c'])
  })

  it('gives way to what a write of another kind left', async () => {
    await answerRead()
    act(() => sentValues.landed(cueField(1, 1, 'moveInDark live'), ['c']))
    expect(drawnLive()).toEqual(['c'])
  })
})
