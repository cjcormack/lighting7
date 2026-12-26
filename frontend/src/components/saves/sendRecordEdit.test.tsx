// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { LookSummary } from '@/api/looksApi'
import type { PaletteSummary } from '@/api/palettesApi'
import type { FixturePatch, PatchGroup } from '@/api/patchApi'
import type { ProjectScriptDetail } from '@/api/projectApi'
import type { SpeedMaster } from '@/api/speedMastersApi'
import type { RecordEdit, RecordList, RecordLists } from '@/lib/recordEdits/recordEdits'
import { installFakeDesk } from '@/test/fakeDesk'

/**
 * The library's, the patch's and the groups' edits over the real store and socket, against a desk that
 * is quick, slow, silent or refuses: what is drawn and when, and every request each edit costs.
 */
interface Sent {
  method: string
  path: string
  body: Record<string, unknown>
  changeId: string | null
  gesture: string | null
}
const desk = {
  mode: 'answer' as 'answer' | 'hang' | 'lose',
  delay: 0,
  revision: 100,
  /** The paths of the writes it refuses. */
  refuse: new Set<string>(),
  sent: [] as Sent[],
  /** What it answered each change it saved, by id. */
  saved: new Map<string, unknown>(),
  records: {} as Record<string, { id: number }[]>,
}
const later = <T,>(value: T): Promise<T> => new Promise((done) => setTimeout(() => done(value), desk.delay))
const never = new Promise(() => {})

function write({ method, path, body }: Sent): unknown {
  const [name, id, rest] = path.split('/')
  const list = desk.records[name]
  if (method === 'DELETE') {
    desk.records[name] = list.filter((r) => r.id !== Number(id))
    return null
  }
  const put = (recordId: number, fields: object) => {
    desk.records[name] = desk.records[name].map((r) => (r.id === recordId ? { ...r, ...fields } : r))
    return desk.records[name].find((r) => r.id === recordId)!
  }
  if (id === 'placements') return { updated: (body.updates as { patchId: number }[]).map(({ patchId, ...fields }) => put(patchId, fields)), failed: [], warnings: [] }
  if (rest === 'hidden') {
    desk.records[name] = list.filter((r) => r.id !== Number(id))
    return null
  }
  if ('addToGroup' in body) {
    desk.records['patch-groups'] = desk.records['patch-groups'].map((g) => ({ ...g, memberCount: (g as PatchGroup).memberCount + 1 }))
    return put(Number(id), { groups: [...(list.find((r) => r.id === Number(id)) as FixturePatch).groups, { id: 2, name: body.addToGroup }] })
  }
  const saved = put(Number(id), body)
  return name === 'patch-groups' ? { ...saved, members: PATCHES } : saved
}

const wire = installFakeDesk(
  (method, path, body, { headers }) => {
    if (path.startsWith('/projects/1/history/changes/')) return desk.mode === 'hang' ? never : { state: desk.saved.has(path.split('/').pop()!) ? 'SAVED' : 'UNSAVED' }
    const name = path.replace('/projects/1/', '')
    if (method === 'GET') return desk.mode === 'hang' ? never : later(desk.records[name] ?? [])
    const sent: Sent = { method, path: name, body: body as Sent['body'], changeId: headers.get('X-Change-Id'), gesture: headers.get('X-Change-Gesture') }
    desk.sent.push(sent)
    if (desk.mode === 'hang') return never
    if (desk.refuse.has(name)) return later(undefined)
    const again = desk.saved.has(sent.changeId!)
    if (!again) desk.revision++
    const answer = again ? desk.saved.get(sent.changeId!) : write(sent)
    desk.saved.set(sent.changeId!, answer)
    return desk.mode === 'lose' ? never : later(answer)
  },
  () => ({ 'X-Saved-Revision': String(desk.revision), 'X-History-Entry': 'h-1' }),
)

const toast = vi.hoisted(() => Object.assign(vi.fn(), { error: vi.fn(), dismiss: vi.fn() }))
vi.mock('sonner', () => ({ toast }))

const { store } = await import('@/store')
await import('@/store/saves')
const { restApi } = await import('@/store/restApi')
const { palettesApi } = await import('@/store/palettes')
const { looksApi } = await import('@/store/looks')
const { speedMastersApi } = await import('@/store/speedMasters')
const { projectsApi } = await import('@/store/projects')
const { patchesApi } = await import('@/store/patches')
const { useRecords, useUnsavedEdge } = await import('@/hooks/useRecords')
const { SaveDropped, saveQueue } = await import('@/lib/saveQueue')
const { resetNotSaved } = await import('./notSaved')
const { makeRecordEdit, sendRecordEdit } = await import('./sendRecordEdit')
const { useRecordForm } = await import('./useRecordForm')
const { cuesApi } = await import('@/store/cues')
const { venuesApi } = await import('@/store/venues')
const edits = await import('@/lib/recordEdits/edits')

const PALETTE = { id: 1, name: 'Amber', notes: null, fadeDurationMs: null, rows: [], fx: null, lastPressedAt: null } as unknown as PaletteSummary
const LOOK = { id: 1, name: 'Warm', notes: null } as unknown as LookSummary
const MASTER = { id: 1, name: 'M2', bpm: 120 } as unknown as SpeedMaster
const SCRIPT = { id: 1, name: 'Chase', script: 'x', scriptType: 'GENERAL' } as unknown as ProjectScriptDetail
const patch = (id: number, over: Partial<FixturePatch> = {}) =>
  ({ id, key: `par-${id}`, displayName: `PAR ${id}`, startChannel: id * 10, owner: 'SHOW', colour: null, groups: [{ id: 1, name: 'Wash' }], ...over }) as unknown as FixturePatch
const PATCHES = [patch(1), patch(2), patch(3)]
const GROUP = { id: 1, name: 'Wash', memberCount: 3, owner: 'SHOW', colour: null } as unknown as PatchGroup

const READS = {
  palettes: () => palettesApi.endpoints.paletteList.initiate({ projectId: 1 }),
  looks: () => looksApi.endpoints.lookList.initiate({ projectId: 1 }),
  speedMasters: () => speedMastersApi.endpoints.speedMasterList.initiate({ projectId: 1 }),
  scripts: () => projectsApi.endpoints.projectScripts.initiate(1),
  patches: () => patchesApi.endpoints.patchList.initiate(1),
  patchGroups: () => patchesApi.endpoints.patchGroupList.initiate(1),
} as const
type Listed = keyof typeof READS

const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms))
const open: { unsubscribe(): void }[] = []

/** Opens [list] as its sheet does; the rows drawn, and each one's edge. */
async function sheet<L extends Listed>(list: L) {
  const query = store.dispatch(READS[list]() as never) as unknown as { unsubscribe(): void }
  open.push(query)
  await pass(100)
  wire.clear()
  const cached = () => (selectors[list](store.getState() as never) as { data?: RecordLists[L][] }).data
  const view = renderHook(() => ({ rows: useRecords(1, list as RecordList, cached() as never) as unknown as RecordLists[L][], edge: useUnsavedEdge(1, list) }))
  const stop = store.subscribe(() => act(() => view.rerender()))
  open.push({ unsubscribe: stop })
  return { rows: () => view.result.current.rows, edge: (id: number) => view.result.current.edge(id) }
}
const selectors: Record<Listed, (state: never) => unknown> = {
  palettes: palettesApi.endpoints.paletteList.select({ projectId: 1 }) as never,
  looks: looksApi.endpoints.lookList.select({ projectId: 1 }) as never,
  speedMasters: speedMastersApi.endpoints.speedMasterList.select({ projectId: 1 }) as never,
  scripts: projectsApi.endpoints.projectScripts.select(1) as never,
  patches: patchesApi.endpoints.patchList.select(1) as never,
  patchGroups: patchesApi.endpoints.patchGroupList.select(1) as never,
}
const make = (edit: RecordEdit) => act(() => makeRecordEdit(1, edit))

beforeEach(() => {
  vi.useFakeTimers()
  Object.assign(desk, {
    mode: 'answer',
    delay: 0,
    sent: [],
    records: { palettes: [PALETTE], looks: [LOOK], 'speed-masters': [MASTER], scripts: [SCRIPT], patches: PATCHES, 'patch-groups': [GROUP] },
  })
  desk.refuse.clear()
  localStorage.clear()
  toast.mockClear()
  toast.error.mockClear()
  resetNotSaved()
})
afterEach(async () => {
  desk.mode = 'answer'
  await pass(20_000)
  open.splice(0).forEach((read) => read.unsubscribe())
  act(() => void store.dispatch(restApi.util.resetApiState()))
  vi.useRealTimers()
})

/** Each kind of edit: its list, itself, what one field of the first row (or the row count) becomes, and what it asks. */
const EDITS: [string, Listed, RecordEdit, (rows: never[]) => unknown, unknown, string][] = [
  ['a palette’s fade', 'palettes', edits.paletteEdit(PALETTE, { fadeDurationMs: 500, fadeDurationMsPresent: true }), ([p]: PaletteSummary[]) => p.fadeDurationMs, 500, 'PUT /projects/1/palettes/1'],
  ['a Look’s name', 'looks', edits.lookEdit(LOOK, { name: 'Cold' }), ([l]: LookSummary[]) => l.name, 'Cold', 'PUT /projects/1/looks/1'],
  ['a master’s tempo', 'speedMasters', edits.speedMasterEdit(MASTER, { bpm: 90 }), ([m]: SpeedMaster[]) => m.bpm, 90, 'PUT /projects/1/speed-masters/1'],
  ['a script’s name', 'scripts', edits.scriptEdit(SCRIPT, { name: 'Sweep', script: 'x', scriptType: SCRIPT.scriptType }), ([s]: ProjectScriptDetail[]) => s.name, 'Sweep', 'PUT /projects/1/scripts/1'],
  ['a fixture’s address', 'patches', edits.patchEdit(PATCHES[0], { startChannel: 300 }), ([p]: FixturePatch[]) => p.startChannel, 300, 'PUT /projects/1/patches/1'],
  ['a colour over three fixtures', 'patches', edits.patchesEdit(PATCHES.map((p) => ({ patchId: p.id, colour: 'red' })), 'the colour'), (rows: FixturePatch[]) => rows.map((p) => p.colour), ['red', 'red', 'red'], 'PUT /projects/1/patches/placements'],
  ['a fixture unpatched', 'patches', edits.unpatchEdit(PATCHES[0]), (rows: FixturePatch[]) => rows.map((p) => p.id), [2, 3], 'DELETE /projects/1/patches/1'],
  ['a venue’s fixture hidden', 'patches', edits.hidePatchEdit(PATCHES[1]), (rows: FixturePatch[]) => rows.map((p) => p.id), [1, 3], 'PUT /projects/1/patches/2/hidden'],
  ['a fixture put in a group', 'patches', edits.memberEdit(PATCHES[0], { id: 2, name: 'Back' }, true), ([p]: FixturePatch[]) => p.groups.map((g) => g.name), ['Wash', 'Back'], 'PUT /projects/1/patches/1'],
  ['a group’s colour', 'patchGroups', edits.groupEdit(GROUP, { colour: 'lime' }), ([g]: PatchGroup[]) => g.colour, 'lime', 'PUT /projects/1/patch-groups/1'],
  ['a group deleted', 'patchGroups', edits.deleteGroupEdit({ ...GROUP, members: [] }), (rows: PatchGroup[]) => rows.length, 0, 'DELETE /projects/1/patch-groups/1'],
] as never

describe('a desk that keeps up', () => {
  it.each(EDITS)('draws %s before its answer, keeps it after, and asks for nothing else', async (_what, list, edit, field, drawn, request) => {
    const { rows } = await sheet(list)
    desk.delay = 200
    make(edit)
    expect(field(rows() as never)).toEqual(drawn)
    await pass(1_000)
    expect(field(rows() as never)).toEqual(drawn)
    expect(saveQueue.getSnapshot().count).toBe(0)
    expect(wire.requests()).toEqual([request])
    expect(toast.error).not.toHaveBeenCalled()
  })

  it.each(EDITS)('takes %s back where the desk refuses it, with its reason', async (_what, list, edit, field, drawn, request) => {
    const { rows } = await sheet(list)
    const before = field(rows() as never)
    desk.refuse.add(request.split('/projects/1/')[1])
    make(edit)
    expect(field(rows() as never)).toEqual(drawn)
    await pass(100)
    expect(field(rows() as never)).toEqual(before)
    expect(toast.error).toHaveBeenCalledOnce()
    expect(toast.error.mock.calls[0][0]).toContain(`No /projects/1/${request.split('/projects/1/')[1]} here`)
  })

  it('reads nothing again for its own change’s message, before its answer or after, and reads for another’s', async () => {
    await sheet('patches')
    desk.delay = 200
    make(edits.patchEdit(PATCHES[0], { startChannel: 300 }))
    await pass(50)
    const { changeId } = desk.sent[0]
    const say = (id: string | null) => act(() => wire.frame({ type: 'patchListChanged', ...(id == null ? {} : { changeId: id }) }))
    say(changeId)
    await pass(1_000)
    say(changeId)
    await pass(500)
    expect(wire.requests()).toEqual(['PUT /projects/1/patches/1'])
    say('another-window')
    await pass(500)
    expect(wire.requests()).toEqual(['PUT /projects/1/patches/1', 'GET /projects/1/patches'])
  })

  it('draws what the desk made of the value over what was drawn', async () => {
    const { rows } = await sheet('palettes')
    make(edits.paletteEdit(PALETTE, { name: 'Straw' }))
    desk.records.palettes = [{ ...PALETTE, name: 'Straw', requiredEmitters: ['AMBER'] } as never]
    await pass(100)
    expect(rows()[0]).toMatchObject({ name: 'Straw', requiredEmitters: ['AMBER'] })
  })

  it('keeps an answer over a list the desk read before it, which came after', async () => {
    const { rows } = await sheet('patches')
    desk.delay = 300
    void store.dispatch(patchesApi.endpoints.patchList.initiate(1, { forceRefetch: true, subscribe: false }))
    await pass(10)
    desk.delay = 0
    make(edits.patchEdit(PATCHES[0], { startChannel: 300 }))
    await pass(1_000)
    expect(rows()[0].startChannel).toBe(300)
  })

  it('leaves a venue’s own colour, given back, to the desk', async () => {
    const recoloured = patch(1, { owner: 'VENUE', colour: 'red', colourOwner: 'SHOW' })
    desk.records.patches = [recoloured]
    const { rows } = await sheet('patches')
    make(edits.patchesEdit([{ patchId: 1, colour: null }], 'the colour'))
    expect(rows()[0].colour).toBe('red')
    await pass(100)
    expect(rows()[0].colour).toBeNull()
  })

  it('sends one commit over a marquee as one gesture, and the next as another', async () => {
    await sheet('patches')
    act(() => PATCHES.forEach((p, i) => makeRecordEdit(1, edits.patchEdit(p, { startChannel: 100 + i }))))
    await pass(0)
    make(edits.patchEdit(PATCHES[0], { startChannel: 200 }))
    await pass(200)
    const gestures = desk.sent.map((s) => s.gesture)
    expect(gestures[0]).not.toBeNull()
    expect(gestures).toEqual([gestures[0], gestures[0], gestures[0], expect.not.stringMatching(gestures[0]!)])
  })

  it('makes an edit on a page opened over plain HTTP, which has no `crypto.randomUUID`', async () => {
    const { rows } = await sheet('patches')
    const { randomUUID } = crypto
    Object.defineProperty(crypto, 'randomUUID', { value: undefined, configurable: true })
    try {
      make(edits.patchEdit(PATCHES[0], { startChannel: 300 }))
    } finally {
      Object.defineProperty(crypto, 'randomUUID', { value: randomUUID, configurable: true })
    }
    await pass(200)
    expect(rows()[0].startChannel).toBe(300)
  })

  it('takes a key built on a refused one back with it, and leaves the edit between them', async () => {
    const { rows } = await sheet('patches')
    desk.refuse.add('patches/2')
    act(() => {
      makeRecordEdit(1, edits.patchEdit(PATCHES[1], { key: 'par-9' }))
      makeRecordEdit(1, edits.patchEdit(PATCHES[2], { displayName: 'Spare' }))
      makeRecordEdit(1, edits.patchEdit(PATCHES[0], { key: 'par-2' }, ['patches|2|key']))
    })
    expect(rows().map((p) => p.key)).toEqual(['par-2', 'par-9', 'par-3'])
    await pass(200)
    expect(rows().map((p) => [p.key, p.displayName])).toEqual([['par-1', 'PAR 1'], ['par-2', 'PAR 2'], ['par-3', 'Spare']])
    expect(desk.sent.map((s) => s.path)).toEqual(['patches/2', 'patches/3'])
  })

  it('answers a form with the refusal, and toasts nothing', async () => {
    await sheet('palettes')
    desk.refuse.add('palettes/1')
    const came = sendRecordEdit(1, edits.paletteEdit(PALETTE, { name: 'Straw' }), { quiet: () => true }).catch((e: unknown) => e)
    await pass(100)
    expect(await came).toMatchObject({ status: 404 })
    expect(toast.error).not.toHaveBeenCalled()
  })
})

describe('what an answer does not say', () => {
  /** Opens [query] beside [list]'s, and answers what [edit] makes the window ask for. */
  async function asked(list: Listed, edit: RecordEdit, query?: unknown): Promise<string[]> {
    if (query != null) open.push(store.dispatch(query as never) as unknown as { unsubscribe(): void })
    await sheet(list)
    make(edit)
    await pass(1_000)
    return wire.requests()
  }

  it.each([
    ['followed at a ratio', { followNum: 1, followDen: 2, followTargetUuid: null }],
    ['unlinked', { followNum: null, followDen: null, followTargetUuid: null }],
  ])('reads the masters’ counts again where one is %s', async (_what, body) => {
    expect(await asked('speedMasters', edits.speedMasterEdit(MASTER, body))).toEqual(['PUT /projects/1/speed-masters/1', 'GET /projects/1/speed-masters'])
  })

  it('reads an open cue again where a fixture it may fire is unpatched', async () => {
    const cue = cuesApi.endpoints.projectCue.initiate({ projectId: 1, cueId: 7 })
    expect(await asked('patches', edits.unpatchEdit(PATCHES[0]), cue)).toEqual(['DELETE /projects/1/patches/1', 'GET /projects/1/cues/7'])
  })

  it('reads a venue’s draft again after an edit of its patch', async () => {
    const history = venuesApi.endpoints.venueHistory.initiate(1)
    expect(await asked('patches', edits.patchEdit(PATCHES[0], { startChannel: 300 }), history)).toEqual(['PUT /projects/1/patches/1', 'GET /venues/1/versions'])
  })

  it.each([
    ['renamed', edits.groupEdit({ id: 1, name: 'Wash' }, { name: 'Front' }), 'PUT'],
    ['deleted', edits.deleteGroupEdit({ id: 1, name: 'Wash' }), 'DELETE'],
  ])('reads the patch again where a group is %s before its members are read', async (_what, edit, method) => {
    expect(await asked('patches', edit)).toEqual([`${method} /projects/1/patch-groups/1`, 'GET /projects/1/patches'])
  })
})

describe('a form', () => {
  const name = edits.speedMasterEdit(MASTER, { name: 'M1' })
  const formOn = () => renderHook(({ id }: { id: number | null }) => useRecordForm(1, id), { initialProps: { id: 1 as number | null } })

  it('shows its own refusal while it is open', async () => {
    desk.refuse.add('speed-masters/1')
    const form = formOn()
    act(() => void form.result.current.save(name))
    await pass(100)
    expect(form.result.current.error).toMatchObject({ status: 404 })
    expect(toast.error).not.toHaveBeenCalled()
  })

  it.each([
    ['closed', null],
    ['opened on another record', 2],
  ])('is toasted where it was %s meanwhile', async (_what, id) => {
    desk.refuse.add('speed-masters/1')
    const form = formOn()
    act(() => void form.result.current.save(name))
    form.rerender({ id })
    await pass(100)
    expect(form.result.current.error).toBeNull()
    expect(toast.error).toHaveBeenCalledOnce()
  })
})

describe('a desk that does not', () => {
  it('marks what is unsaved past a second, and only then', async () => {
    const { edge } = await sheet('patches')
    desk.delay = 1_500
    make(edits.patchEdit(PATCHES[0], { startChannel: 300 }))
    await pass(500)
    expect(edge(1)).toBeUndefined()
    await pass(700)
    expect([edge(1), edge(2)]).toEqual([expect.any(String), undefined])
    await pass(1_000)
    expect(edge(1)).toBeUndefined()
  })

  it('stops, then sends two edits of one record in order, each a step of its own to undo', async () => {
    const { rows } = await sheet('patches')
    desk.mode = 'hang'
    make(edits.patchEdit(PATCHES[0], { startChannel: 300 }))
    await pass(10)
    make(edits.patchEdit(PATCHES[0], { startChannel: 400 }))
    await pass(5_100)
    expect(saveQueue.getSnapshot()).toEqual({ phase: 'stopped', count: 2, paused: true })
    expect(rows()[0].startChannel).toBe(400)
    // No more is taken meanwhile.
    make(edits.patchEdit(PATCHES[1], { startChannel: 500 }))
    expect(rows()[1].startChannel).toBe(20)
    await expect(sendRecordEdit(1, edits.patchEdit(PATCHES[1], { startChannel: 500 }))).rejects.toBeInstanceOf(SaveDropped)
    desk.sent = []
    desk.mode = 'answer'
    await pass(3_000)
    expect(saveQueue.getSnapshot().count).toBe(0)
    expect(desk.sent.map((s) => s.body)).toEqual([{ startChannel: 300 }, { startChannel: 400 }])
    expect(new Set(desk.sent.map((s) => s.changeId)).size).toBe(2)
    expect(new Set(desk.sent.map((s) => s.gesture)).size).toBe(2)
    expect(rows()[0].startChannel).toBe(400)
  })

  it('counts a new member once where only the answer was lost', async () => {
    const { rows } = await sheet('patchGroups')
    desk.mode = 'lose'
    make(edits.memberEdit(PATCHES[0], GROUP, true))
    await pass(5_100)
    desk.mode = 'answer'
    await pass(3_000)
    expect(saveQueue.getSnapshot().count).toBe(0)
    expect(rows()[0].memberCount).toBe(4)
  })

  it('still renames a group one of whose fixtures has been unpatched meanwhile', async () => {
    await sheet('patches')
    const { rows } = await sheet('patchGroups')
    desk.mode = 'hang'
    make(edits.unpatchEdit(PATCHES[0]))
    make(edits.groupEdit({ ...GROUP, members: PATCHES.map((p) => ({ patchId: p.id })) } as never, { name: 'Front' }))
    await pass(5_100)
    desk.sent = []
    desk.mode = 'answer'
    await pass(3_000)
    expect(desk.sent.map((s) => s.path)).toEqual(['patches/1', 'patch-groups/1'])
    expect(toast.error).not.toHaveBeenCalled()
    expect(rows()[0].name).toBe('Front')
  })

  it('refuses a held edit whose own record has gone', async () => {
    await sheet('patches')
    desk.mode = 'hang'
    make(edits.patchEdit(PATCHES[1], { startChannel: 300 }))
    make(edits.patchEdit(PATCHES[0], { startChannel: 400 }))
    await pass(5_100)
    desk.records.patches = PATCHES.slice(1)
    desk.sent = []
    desk.mode = 'answer'
    await pass(3_000)
    expect(desk.sent.map((s) => s.path)).toEqual(['patches/2'])
    expect(toast.error).toHaveBeenCalledOnce()
  })

  it('saves once where only the answer was lost', async () => {
    const { rows } = await sheet('patches')
    desk.mode = 'lose'
    make(edits.unpatchEdit(PATCHES[0]))
    await pass(5_100)
    desk.mode = 'answer'
    await pass(3_000)
    expect(new Set(desk.sent.map((s) => s.changeId)).size).toBe(1)
    expect(toast.error).not.toHaveBeenCalled()
    expect(rows().map((p) => p.id)).toEqual([2, 3])
    expect(saveQueue.getSnapshot().count).toBe(0)
  })
})
