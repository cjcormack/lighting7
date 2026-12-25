import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { installRelativeUrlRequest } from '@/test/backendMock'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

import type { CueStack } from '@/api/cueStacksApi'
import type { ShowEdit } from '@/lib/showEdits/showEdits'
import { entryField, sentValues } from '@/lib/saveQueue/sentValues'
import { cueRow, stackRow } from '@/test/cueEntries'
import { cuesApi } from './cues'
import { cueStacksApi, stackListOf } from './cueStacks'
import { store } from './index'
import { restApi } from './restApi'
import { landShowEdit, mergeStacks, runMarks, sendShowEditRequest, type ShowEditAnswer } from './showEdits'

/** The show's edits on the wire, and what an answer does to the stack list this window has. */
let requests: Request[] = []
let revision = 100
let stored: CueStack[] = []
/** What a read of anything but the list answers, by the end of its path; one [held] waits for its release. */
let others: Record<string, unknown> = {}
let held: Promise<void> | null = null

beforeEach(() => {
  requests = []
  others = {}
  held = null
  stored = [
    stackRow({ id: 7, name: 'Act 1', sortOrder: 0, cues: [cueRow(1), cueRow(2)] }),
    stackRow({ id: 8, name: 'Act 2', sortOrder: 1, cues: [cueRow(3)] }),
  ]
  installRelativeUrlRequest()
  vi.stubGlobal('fetch', async (request: Request) => {
    requests.push(request)
    const other = Object.entries(others).find(([path]) => request.url.includes(path))
    const body = JSON.stringify(request.method !== 'GET' ? { answer: null } : other != null ? other[1] : stored)
    if (other != null) await held
    return new Response(body, {
      headers: { 'Content-Type': 'application/json', 'X-Saved-Revision': String(revision), 'X-History-Entry': 'h-1' },
    })
  })
})
afterEach(() => {
  store.dispatch(restApi.util.resetApiState())
  vi.unstubAllGlobals()
})

const read = () => store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1, { forceRefetch: true })).unwrap()
const list = () => stackListOf(1)!
const answer = (changed: CueStack[], at: number, order = stored): ShowEditAnswer => ({
  answer: null,
  requestId: null,
  revision: at,
  stacks: { changed, order: order.map(({ id, sortOrder }) => ({ id, sortOrder })) },
})

describe('what each edit asks', () => {
  it.each<[ShowEdit, string, string, unknown]>([
    [{ op: 'cue', stackId: 7, cueId: 1, patch: { name: 'Storm' } }, 'PATCH', 'cues/1?after=cues&stack=7', { name: 'Storm' }],
    [{ op: 'entry', stackId: 7, entryId: 101, cueId: 1, patch: { autoAdvance: false } }, 'PATCH', 'cue-stacks/7/entries/101?after=cues&stack=7', { autoAdvance: false }],
    [{ op: 'entry', stackId: 7, entryId: 101, cueId: 1, patch: { cueNumber: '4.5' } }, 'PATCH', 'cue-stacks/7/entries/101?after=stacks', { cueNumber: '4.5' }],
    [{ op: 'removeEntry', stackId: 7, entryId: 101, cueId: 1 }, 'DELETE', 'cue-stacks/7/entries/101?after=stacks', null],
    [{ op: 'addCue', stackId: 8, cueId: 1 }, 'POST', 'cue-stacks/8/add-cue?after=stacks', { cueId: 1 }],
    [{ op: 'moveEntry', stackId: 7, entryId: 101, cueId: 1, toStackId: 8 }, 'POST', 'cue-stacks/7/entries/101/move?after=stacks', { toStackId: 8 }],
    [{ op: 'duplicateCue', stackId: null, entryId: null, cueId: 1 }, 'POST', 'cues/1/duplicate?after=stacks', {}],
    [{ op: 'deleteCues', cueIds: [1] }, 'POST', 'cues/delete?after=stacks', { cueIds: [1], force: true }],
    [{ op: 'orderStacks', stackIds: [8, 7] }, 'POST', 'cue-stacks/reorder?after=stacks', { stackIds: [8, 7] }],
    [{ op: 'deleteStack', stackId: 7 }, 'DELETE', 'cue-stacks/7?after=stacks', null],
    [{ op: 'deleteStack', stackId: 7, deleteLooseCues: true }, 'DELETE', 'cue-stacks/7?deleteLooseCues=true&after=stacks', null],
    [{ op: 'saveStack', stackId: 7, input: { name: 'A', loop: false }, force: true }, 'PUT', 'cue-stacks/7?force=true&after=stacks', { name: 'A', loop: false }],
  ])('%j', async (edit, method, url, body) => {
    const saved = await sendShowEditRequest({ projectId: 1, edit, changeId: 'c-1', gesture: 'g-1' }).unwrap()
    const [request] = requests
    expect([request.method, request.url.split('/projects/1/')[1]]).toEqual([method, url])
    const sent = await request.text()
    expect(sent === '' ? null : JSON.parse(sent)).toEqual(body)
    expect([request.headers.get('X-Change-Id'), request.headers.get('X-Change-Gesture')]).toEqual(['c-1', 'g-1'])
    expect(saved).toMatchObject({ answer: null, requestId: 'h-1', revision })
  })
})

describe('landing an answer', () => {
  const edit: ShowEdit = { op: 'removeEntry', stackId: 7, entryId: 101, cueId: 1 }

  it('puts the stacks it names in the list, and leaves the rest the same objects', async () => {
    await read()
    const before = list()
    expect(landShowEdit(1, edit, answer([{ ...before[0], cues: [before[0].cues[1]] }], revision + 1), runMarks(1))).toBe(true)
    expect(list()[0].cues.map((c) => c.entryId)).toEqual([102])
    expect(list()[0].cues[0]).toBe(before[0].cues[1])
    expect(list()[1]).toBe(before[1])
  })

  it('leaves a list read after the desk saved it', async () => {
    revision = 200
    await read()
    landShowEdit(1, edit, answer([{ ...list()[0], cues: [] }], 150), runMarks(1))
    expect(list()[0].cues).toHaveLength(2)
  })

  it('goes over a list still on its way that the desk read before it', async () => {
    revision = 200
    await read()
    const reading = read()
    landShowEdit(1, edit, answer([{ ...list()[0], cues: [] }], 201), runMarks(1))
    await reading
    expect(list()[0].cues).toHaveLength(0)
  })

  it('works the edit out again where the desk could not say what it left, and says it did not', async () => {
    await read()
    expect(landShowEdit(1, edit, { answer: null, requestId: null }, runMarks(1))).toBe(false)
    expect(list()[0].cues.map((c) => c.entryId)).toEqual([102])
  })

  it('keeps a playhead a GO moved while the edit was on its way', () => {
    const marks = new Map(stored.map((s) => [s.id, s]))
    const now = [{ ...stored[0], activeCueId: 2, activeEntryId: 102 }, stored[1]]
    const merged = mergeStacks(now, [{ ...stored[0], name: 'Act one' }], stored, marks)
    expect(merged[0]).toMatchObject({ name: 'Act one', activeCueId: 2, activeEntryId: 102 })
    // With no GO between, the desk's is the newer.
    const answered = mergeStacks(stored, [{ ...stored[0], activeCueId: 2 }], stored, marks)
    expect(answered[0].activeCueId).toBe(2)
  })

  const renumber: ShowEdit = { op: 'renumber', stackId: 7, entryIds: [101, 102], start: 20, step: 1 }
  const renumbered = (at: number) => answer([{ ...stored[0], cues: [cueRow(1, { cueNumber: '20' }), cueRow(2, { cueNumber: '21' })] }], at)

  it('moves a number typed before on to the one the edit left it', async () => {
    await read()
    const [number, follow, elsewhere] = [entryField(1, 101, 'number'), entryField(1, 101, 'follow'), entryField(1, 103, 'number')]
    sentValues.landed(number, '4')
    sentValues.landed(follow, 500)
    sentValues.landed(elsewhere, '9')
    landShowEdit(1, renumber, renumbered(revision + 1), runMarks(1))
    expect([number, follow, elsewhere].map((name) => sentValues.saved(name)?.value)).toEqual(['20', null, '9'])
    expect(sentValues.saved(entryField(1, 102, 'number'))).toBeNull()
  })

  it.each([
    ['an open cue', '/cues/1', () => cuesApi.endpoints.projectCue.initiate({ projectId: 1, cueId: 1, entryId: 101 }), { id: 1, entryId: 101 }],
    ['a dark plan', '/move-in-dark', () => cueStacksApi.endpoints.cueStackMoveInDark.initiate({ projectId: 1, stackId: 7 }), { stackId: 7, entries: [] }],
  ])('asks again for %s whose read was on its way as the edit landed', async (_what, path, ask, body) => {
    await read()
    others = { [path]: body }
    let release = () => {}
    held = new Promise((resolve) => (release = resolve))
    const reading = store.dispatch(ask() as ReturnType<typeof cuesApi.endpoints.projectCue.initiate>)
    const asked = () => requests.filter((r) => r.url.includes(path)).length
    await vi.waitFor(() => expect(asked()).toBe(1))
    landShowEdit(1, renumber, renumbered(revision + 1), runMarks(1))
    release()
    await reading
    await vi.waitFor(() => expect(asked()).toBe(2))
    reading.unsubscribe()
  })

  it('asks again for a dark plan that came, from before the edit, after the edit was sent', async () => {
    await read()
    others = { '/move-in-dark': { stackId: 7, entries: [] } }
    const reading = store.dispatch(cueStacksApi.endpoints.cueStackMoveInDark.initiate({ projectId: 1, stackId: 7 }))
    await reading
    landShowEdit(1, renumber, renumbered(revision + 1), runMarks(1))
    await vi.waitFor(() => expect(requests.filter((r) => r.url.includes('/move-in-dark'))).toHaveLength(2))
    reading.unsubscribe()
  })
})
