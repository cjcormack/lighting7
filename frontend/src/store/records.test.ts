// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act } from '@testing-library/react'
import type { ChangedRecord } from '@/api/recordsWsApi'
import { cueRow } from '@/test/cueEntries'
import { installFakeDesk } from '@/test/fakeDesk'

/** What the desk's stored changes make this window read, over the real store and socket. */

let revision = 1
/** Each test's revisions are past the last one's, as the window remembers what it has landed. */
let base = 0
let fail: string | null = null
let currentProject = 5
/** Holds the next answer to this path, as it stood when asked, until [release]. */
let slow: string | null = null
let release = () => {}
const stack = (id: number, cueIds: number[]) => ({ id, name: `Act ${id}`, cues: cueIds.map((cueId) => cueRow(cueId, { layerCount: revision })) })
const entry = (cueId: number) => ({ entryId: cueId + 100, kind: 'CUE', cueId, layers: [], fx: [], scenery: [], trackedScenery: [], readAt: revision })
const cueRead = (cueId: number) => ({ id: cueId, name: `Cue at ${revision}`, layers: [], entryId: null, cueStackId: null })

const desk = installFakeDesk(
  (method, path, _body, { query }) => {
    if (path === fail) return undefined
    if (path === slow) {
      slow = null
      const answer = answerTo(method, path, query)
      return new Promise((done) => (release = () => done(answer)))
    }
    return answerTo(method, path, query)
  },
  () => ({ 'X-Saved-Revision': String(base + revision) }),
)

function answerTo(method: string, path: string, query: URLSearchParams): unknown {
  if (method === 'PATCH' && path === '/projects/1/cues/2') return cueRead(2)
  if (path.endsWith('/timeline/cues')) {
    const stackId = Number(path.split('/')[4])
    const ids = query.get('ids')!.split(',').map(Number)
    const open = (query.get('open') ?? '').split(',').filter(Boolean).map(Number)
    return {
      rows: stack(stackId, ids).cues,
      entries: (query.get('scenery') ? [1, 2, 3] : ids).map(entry),
      rigEntries: [],
      moveInDark: { stackId, entries: [], readAt: revision },
      cues: open.map((id) => ({ cue: cueRead(id), cooked: { readAt: revision } })),
    }
  }
  switch (path) {
    case '/projects/current':
      return { id: currentProject, name: 'Open' }
    case '/projects/1/cue-stacks':
      return [stack(10, [1, 2, 3]), stack(20, [3, 4])]
    case '/projects/1/cue-stacks/10/timeline':
      return { stackId: 10, entries: [1, 2, 3].map(entry) }
    case '/projects/1/cue-stacks/10/move-in-dark':
      return { stackId: 10, entries: [], readAt: revision }
    case '/projects/1/cues/2':
    case '/projects/1/cues/9':
      return { ...cueRead(Number(path.split('/').pop())), entryId: 102, cueStackId: 10, cueNumber: '2' }
    case '/projects/1/cues/2/cooked':
      return { readAt: revision }
    case '/projects/1/stage-elements/5/scenery':
      return { cues: [], stacks: [], looks: [] }
    case '/projects/1/cues':
    case '/projects/1/looks':
    case '/projects/1/palettes':
    case '/projects/1/cue-slots':
    case '/projects/1/cue-locations':
    case '/projects/1/universe-configs':
      return []
  }
  return undefined
}

const { store } = await import('./index')
const { changeHeaders, restApi } = await import('./restApi')
const { cuesApi } = await import('./cues')
const { cueStacksApi } = await import('./cueStacks')
const { looksApi } = await import('./looks')
const { palettesApi } = await import('./palettes')
const { cueSlotsApi } = await import('./cueSlots')
const { stageElementsApi } = await import('./stageElements')
const { projectsApi } = await import('./projects')
const { patchesApi } = await import('./patches')
const { startRecordsBridge, toRead } = await import('./records')
const { landStackCues } = await import('./stackCues')
const { ownChanges } = await import('@/lib/saveQueue/ownChanges')
startRecordsBridge()

function record(folder: string, id: number, over: Partial<ChangedRecord> = {}): ChangedRecord {
  return { folder, id, uuid: `${folder}-${id}`, change: 'changed', fields: [], cueId: null, stackId: null, ...over }
}
const layerOn = (cueId: number) => record('cueLayers', cueId * 10, { change: 'added', cueId })
const say = (records: ChangedRecord[], over: object = {}) => act(() => desk.frame({ type: 'records.changed', projectId: 1, records, ...over }))
const recomposed = (...cueIds: number[]) => act(() => desk.frame({ type: 'cuesRecomposed', cueIds }))
const args = { projectId: 1, stackId: 10 }
const open: { unsubscribe(): void }[] = []

/** Opens reads as a view would, and forgets that it asked. */
async function reading(...reads: ('list' | 'timeline' | 'dark' | 'cue' | 'cooked' | 'cues' | 'looks' | 'palettes' | 'slots' | 'moves')[]) {
  const start = {
    list: () => store.dispatch(cueStacksApi.endpoints.projectCueStackList.initiate(1)),
    timeline: () => store.dispatch(cueStacksApi.endpoints.cueStackTimeline.initiate(args)),
    dark: () => store.dispatch(cueStacksApi.endpoints.cueStackMoveInDark.initiate(args)),
    cue: () => store.dispatch(cuesApi.endpoints.projectCue.initiate({ projectId: 1, cueId: 2, entryId: 102 })),
    cooked: () => store.dispatch(cuesApi.endpoints.projectCueCooked.initiate({ projectId: 1, cueId: 2 })),
    cues: () => store.dispatch(cuesApi.endpoints.projectCueList.initiate(1)),
    looks: () => store.dispatch(looksApi.endpoints.lookList.initiate({ projectId: 1 })),
    palettes: () => store.dispatch(palettesApi.endpoints.paletteList.initiate({ projectId: 1 })),
    slots: () => store.dispatch(cueSlotsApi.endpoints.projectCueSlots.initiate(1)),
    moves: () => store.dispatch(stageElementsApi.endpoints.stageElementScenery.initiate({ projectId: 1, elementId: 5 })),
  }
  for (const read of reads) open.push(start[read]())
  await desk.settled()
  desk.clear()
}
const requested = async () => {
  await desk.settled()
  return desk.requests().map((r) => r.replace('/projects/1', '')).sort()
}
const cachedRow = (cueId: number, stackId = 10) =>
  cueStacksApi.endpoints.projectCueStackList.select(1)(store.getState()).data!.find((s) => s.id === stackId)!.cues.find((c) => c.id === cueId)!
const cachedCue = () => cuesApi.endpoints.projectCue.select({ projectId: 1, cueId: 2, entryId: 102 })(store.getState()).data!

beforeEach(() => {
  revision = 1
  base += 1000
  fail = null
  currentProject = 5
  slow = null
  desk.clear()
  ownChanges.reset()
})
afterEach(() => {
  open.splice(0).forEach((read) => read.unsubscribe())
  act(() => void store.dispatch(restApi.util.resetApiState()))
})

describe('a change made elsewhere', () => {
  it('is one read of the cues it names, landed in every read this window has of them', async () => {
    await reading('list', 'timeline', 'dark', 'cue', 'cooked')
    const untouched = cachedRow(3)
    revision = 2
    say([layerOn(2)])
    say([layerOn(1)])
    expect(await requested()).toEqual(['GET /cue-stacks/10/timeline/cues?ids=1%2C2&open=2'])
    expect([1, 2, 3].map((id) => cachedRow(id).layerCount)).toEqual([2, 2, 1])
    expect(cachedRow(3), 'a row it does not name is not drawn again').toBe(untouched)
    expect(cachedCue()).toMatchObject({ name: 'Cue at 2', entryId: 102, cueStackId: 10, cueNumber: '2' })
    expect(cuesApi.endpoints.projectCueCooked.select({ projectId: 1, cueId: 2 })(store.getState()).data).toMatchObject({ readAt: 2 })
    expect(cueStacksApi.endpoints.cueStackMoveInDark.select(args)(store.getState()).data).toMatchObject({ readAt: 2 })
  })

  it('to a cue in several stacks reads each of them', async () => {
    await reading('list')
    revision = 2
    say([layerOn(3)])
    expect(await requested()).toEqual(['GET /cue-stacks/10/timeline/cues?ids=3', 'GET /cue-stacks/20/timeline/cues?ids=3'])
    expect([cachedRow(3).layerCount, cachedRow(3, 20).layerCount]).toEqual([2, 2])
  })

  it('to a loose cue reads the cue itself, and to one this window has not read nothing', async () => {
    await reading('list')
    open.push(store.dispatch(cuesApi.endpoints.projectCue.initiate({ projectId: 1, cueId: 9 })))
    await desk.settled()
    desk.clear()
    say([layerOn(9), layerOn(77)])
    expect(await requested()).toEqual(['GET /cues/9'])
  })

  it('made while the last is being read is read after it', async () => {
    await reading('list')
    say([layerOn(1)])
    await vi.waitFor(() => expect(desk.requests()).toHaveLength(1))
    revision = 2
    say([layerOn(1)])
    expect(await requested()).toHaveLength(2)
    expect(cachedRow(1).layerCount).toBe(2)
  })

  it('that cannot be read alone is read whole', async () => {
    await reading('list', 'timeline')
    fail = '/projects/1/cue-stacks/10/timeline/cues'
    revision = 2
    say([layerOn(1)])
    expect(await requested()).toEqual(['GET /cue-stacks', 'GET /cue-stacks/10/timeline', 'GET /cue-stacks/10/timeline/cues?ids=1'])
    expect(cachedRow(1).layerCount).toBe(2)
  })

  it('never puts back an older answer over an edit made here since', async () => {
    await reading('list')
    landStackCues(1, 10, { rows: [cueRow(1, { layerCount: 9 })], entries: [], rigEntries: [], moveInDark: {} as never, revision: base + 5 }, { changed: [1] })
    revision = 4
    say([layerOn(1), layerOn(2)])
    await desk.settled()
    expect([cachedRow(1).layerCount, cachedRow(2).layerCount]).toEqual([9, 4])
  })

  it('lands the row below too, and leaves an older answer about that cue its other reads', async () => {
    await reading('list', 'timeline')
    const answer = { entries: [], rigEntries: [], moveInDark: {} as never }
    act(() => {
      landStackCues(1, 10, { ...answer, rows: [cueRow(1)], rowsBelow: [cueRow(2, { transitionDurationMs: 9_000 })], revision: base + 5 }, { changed: [1] })
      landStackCues(1, 10, { ...answer, rows: [cueRow(2, { transitionDurationMs: 4_000 })], entries: [{ ...entry(2), layers: ['new'] } as never], revision: base + 4 }, { changed: [2] })
    })
    expect(cachedRow(2)).toMatchObject({ transitionDurationMs: 9_000 })
    const timeline = cueStacksApi.endpoints.cueStackTimeline.select(args)(store.getState()).data!
    expect(timeline.entries.find((e) => e.entryId === entry(2).entryId)).toMatchObject({ layers: ['new'] })
  })

  it('to scenery reads what tracks from it down the stack', async () => {
    await reading('timeline', 'cue')
    say([record('cues', 1, { fields: ['scenery'] })])
    expect(await requested()).toEqual(['GET /cue-stacks/10/timeline/cues?ids=1&scenery=true', 'GET /cues/2?entryId=102'])
  })

  it('to an open cue’s scenery reads the cue by its place, which says what tracks into it', async () => {
    await reading('timeline', 'cue')
    say([record('cues', 2, { fields: ['scenery'] })])
    expect(await requested()).toEqual(['GET /cue-stacks/10/timeline/cues?ids=2&open=2&scenery=true', 'GET /cues/2?entryId=102'])
  })

  it.each([
    ['a loose cue made', record('cues', 9, { change: 'added' })],
    ['a loose cue deleted', record('cues', 9, { change: 'removed' })],
    ['a Look made', record('looks', 3, { change: 'added' })],
    ['a cue renamed', record('cues', 1, { fields: ['name'] })],
    ['a cue numbered', record('cueStackEntries', 101, { cueId: 1, stackId: 10, fields: ['cueNumber'] })],
  ])('to what moves an element reads it: %s', async (_name, made) => {
    await reading('moves')
    say([made])
    expect(await requested()).toEqual(['GET /stage-elements/5/scenery'])
  })

  it('to one cue’s number reads the list, whose auto numbers follow it, and every open cue', async () => {
    await reading('list', 'timeline', 'cue')
    revision = 2
    say([record('cueStackEntries', 101, { cueId: 1, stackId: 10, fields: ['cueNumber'] })])
    expect(await requested()).toEqual(['GET /cue-stacks', 'GET /cues/2?entryId=102'])
    expect(cachedRow(3).layerCount).toBe(2)
  })

  it('never puts back what a read made since the answer was asked for has', async () => {
    await reading('list', 'timeline', 'dark', 'cue', 'cooked')
    slow = '/projects/1/cue-stacks/10/timeline/cues'
    say([layerOn(2)])
    await vi.waitFor(() => expect(slow).toBeNull())
    revision = 2
    await act(() => Promise.all(open.map((read) => (read as unknown as { refetch(): Promise<unknown> }).refetch())))
    release()
    await desk.settled()
    expect(cachedRow(2).layerCount).toBe(2)
    expect(cachedCue()).toMatchObject({ name: 'Cue at 2', revision: base + 2 })
    expect(cuesApi.endpoints.projectCueCooked.select({ projectId: 1, cueId: 2 })(store.getState()).data).toMatchObject({ readAt: 2 })
    expect(cueStacksApi.endpoints.cueStackTimeline.select(args)(store.getState()).data!.entries[1]).toMatchObject({ readAt: 2 })
    expect(cueStacksApi.endpoints.cueStackMoveInDark.select(args)(store.getState()).data).toMatchObject({ readAt: 2 })
  })

  it.each([
    ['the stack list', '/projects/1/cue-stacks', () => cueStacksApi.endpoints.projectCueStackList.initiate(1), () => say([layerOn(1)])],
    ['the timeline', '/projects/1/cue-stacks/10/timeline', () => cueStacksApi.endpoints.cueStackTimeline.initiate(args), () => recomposed(1)],
    ['the dark plan', '/projects/1/cue-stacks/10/move-in-dark', () => cueStacksApi.endpoints.cueStackMoveInDark.initiate(args), () => recomposed(1)],
  ])('while %s is first read is read after it', async (_name, path, read, change) => {
    slow = path
    open.push(store.dispatch(read() as never))
    await vi.waitFor(() => expect(slow).toBeNull())
    revision = 2
    change()
    await act(() => new Promise((done) => setTimeout(done, 50)))
    release()
    const asked = `GET ${path.replace('/projects/1', '')}`
    expect(await requested()).toEqual([asked, asked])
  })

  it('to a Look or palette’s contents reads its list, and the cues the desk names', async () => {
    await reading('list', 'timeline', 'looks', 'palettes')
    say([record('palettes', 7, { fields: ['rows'] })])
    recomposed(1, 4)
    expect(await requested()).toEqual(['GET /cue-stacks/10/timeline/cues?ids=1', 'GET /palettes'])
  })

  it('to a Look’s contents in a project that is not the open one reads the cues, which the desk does not name', async () => {
    open.push(store.dispatch(projectsApi.endpoints.currentProject.initiate()))
    await reading('timeline', 'cooked')
    const retuned = [record('looks', 3, { fields: ['rows'] })]
    say(retuned, { projectId: 5 })
    expect(await requested(), 'the open project').toEqual([])
    currentProject = 6
    void store.dispatch(projectsApi.endpoints.currentProject.initiate(undefined, { subscribe: false, forceRefetch: true }))
    await desk.settled()
    desk.clear()
    say(retuned, { projectId: 5 })
    expect(await requested()).toEqual(['GET /cue-stacks/10/timeline', 'GET /cues/2/cooked'])
  })

  it('to this window’s own cue’s name reads what moves an element too', async () => {
    await reading('moves')
    changeHeaders('change-0003')
    say([record('cues', 1, { fields: ['name'] })], { changeId: 'change-0003' })
    expect(await requested()).toEqual(['GET /stage-elements/5/scenery'])
  })

  it('too large to name reads everything', async () => {
    await reading('list', 'timeline', 'looks', 'cues')
    say([], { everything: true, projectId: undefined })
    expect(await requested()).toEqual(['GET /cue-stacks', 'GET /cue-stacks/10/timeline', 'GET /cues', 'GET /looks'])
  })

  it('told only by the older messages is not followed twice', async () => {
    await reading('list', 'timeline', 'looks', 'palettes', 'cues', 'slots')
    act(() => {
      for (const type of ['cueListChanged', 'cueStackListChanged', 'lookListChanged', 'paletteListChanged', 'cueSlotListChanged']) desk.frame({ type })
    })
    expect(await requested()).toEqual([])
  })

  it('to a universe’s address is followed by its own message', async () => {
    open.push(store.dispatch(patchesApi.endpoints.universeConfigList.initiate(1)))
    await desk.settled()
    desk.clear()
    act(() => desk.frame({ type: 'patchListChanged' }))
    expect(await requested()).toEqual(['GET /universe-configs'])
  })
})

describe('the echo of this window’s own change', () => {
  it('waits for the answer, and is dropped where that said it all', async () => {
    await reading('list')
    ownChanges.awaits('change-0001')
    say([layerOn(1)], { changeId: 'change-0001' })
    expect(await requested()).toEqual([])
    ownChanges.settled('change-0001', true)
    say([layerOn(1)], { changeId: 'change-0001' })
    expect(await requested()).toEqual([])
  })

  it('is followed where the answer never came', async () => {
    await reading('list', 'cue')
    ownChanges.awaits('change-0001')
    say([layerOn(2)], { changeId: 'change-0001' })
    ownChanges.settled('change-0001', false)
    expect(await requested()).toEqual(['GET /cue-stacks/10/timeline/cues?ids=2&open=2'])
  })

  it('leaves out the cue a save has read again itself', async () => {
    await reading('list', 'cue')
    changeHeaders('change-0002')
    say([record('cues', 2, { fields: ['name'] })], { changeId: 'change-0002' })
    expect(await requested()).toEqual(['GET /cue-stacks/10/timeline/cues?ids=2'])
  })
})

describe('this window’s own Timeline edit', () => {
  const answered = (cueIds: number[]) => ({ rows: stack(10, cueIds).cues, entries: cueIds.map(entry) as never[], rigEntries: [], moveInDark: {} as never, revision: base + revision })
  const landed = (cueIds: number[], scenery = false) => act(() => landStackCues(1, 10, answered(cueIds), { scenery, changed: cueIds }))

  it('is read again only in the other stacks its cue is in', async () => {
    await reading('list')
    revision = 2
    landed([2, 3])
    expect(await requested()).toEqual(['GET /cue-stacks/20/timeline/cues?ids=3'])
    expect([cachedRow(3).layerCount, cachedRow(3, 20).layerCount]).toEqual([2, 2])
  })

  it('to an open cue it did not name reads that cue', async () => {
    await reading('list', 'cue', 'cooked')
    landed([1, 2])
    expect(await requested()).toEqual(['GET /cues/2/cooked', 'GET /cues/2?entryId=102'])
  })

  it('to every cue’s scenery reads what moves each element', async () => {
    await reading('timeline', 'moves')
    landed([1, 2, 3])
    expect(await requested()).toEqual([])
    landed([1, 2, 3], true)
    expect(await requested()).toEqual(['GET /stage-elements/5/scenery'])
  })
})

describe('what a record moves', () => {
  const tagsOf = (...records: ChangedRecord[]) =>
    toRead(records).tags.map((t) => (typeof t === 'string' ? t : `${t.type} ${t.id}`)).sort()

  it.each([
    ['an entry’s follow', [record('cueStackEntries', 1, { cueId: 2, stackId: 10, fields: ['autoAdvance'] })], ['CueDetail 2', 'CuePlaces', 'CueRows'], [2]],
    ['an entry’s number', [record('cueStackEntries', 1, { cueId: 2, stackId: 10, fields: ['cueNumber'] })], ['CueDetail', 'CuePlaces', 'CueRows', 'CueStackRows', 'ElementScenery'], []],
    ['a cue renamed', [record('cues', 2, { fields: ['name'] })], ['CueRows', 'ElementScenery'], [2]],
    ['a cue’s fade', [record('cues', 2, { fields: ['fadeDurationMs'] })], ['CueRows'], [2]],
    ['an entry moved', [record('cueStackEntries', 1, { cueId: 2, stackId: 10, fields: ['ordinal'] })], ['CueDetail 2', 'CueRows', 'CueStackList'], []],
    ['a stack renamed', [record('cueStacks', 10, { fields: ['name'] })], ['CueRows', 'CueStackList'], []],
    ['a stack looped', [record('cueStacks', 10, { fields: ['loop'] })], ['CueStackList'], []],
    ['a cue deleted with its layers', [record('cues', 2, { change: 'removed' }), record('cueLayers', 5, { change: 'removed', cueId: 2 })], ['CueDetail 2', 'CueRows', 'ElementScenery'], []],
    ['a Look renamed', [record('looks', 3, { fields: ['name'] })], ['Cue', 'CueList', 'Look 3', 'LookList'], []],
    ['a palette made', [record('palettes', 7, { change: 'added' })], ['PaletteRows'], []],
    ['a slot', [record('cueSlots', 1)], ['CueRows', 'CueSlotList'], []],
    ['a fixture moved, which `patchListChanged` tells of', [record('fixturePatches', 1, { fields: ['stageX'] })], [], []],
  ])('%s', (_name, records, tags, cues) => {
    expect(tagsOf(...records)).toEqual(tags)
    expect([...toRead(records).cues.keys()]).toEqual(cues)
  })
})
