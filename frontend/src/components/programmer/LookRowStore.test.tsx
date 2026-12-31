// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { LookImpact, LookImpactCue } from '@/api/looksApi'

const saveLook = vi.hoisted(() => vi.fn(() => ({ unwrap: () => Promise.resolve({}) })))
const pressLook = vi.hoisted(() => vi.fn(() => ({ unwrap: () => Promise.resolve({ action: 'applied', look: { id: 3, rows: [] } }) })))
const absorbFx = vi.hoisted(() => vi.fn((_: unknown) => ({ unwrap: () => Promise.resolve({ absorbed: 1 }) })))
/** The desk's counts for a save, a press and an absorb: no other cue uses the Look, unless a test says so. */
const impact = vi.hoisted(() => ({ current: null as unknown as LookImpact }))
const askSave = vi.hoisted(() => vi.fn((_: unknown) => ({ unwrap: (): Promise<unknown> => Promise.resolve(impact.current) })))
const askPress = vi.hoisted(() => vi.fn((_: unknown) => ({ unwrap: () => Promise.resolve(impact.current) })))
const askAbsorb = vi.hoisted(() => vi.fn((_: unknown) => ({ unwrap: () => Promise.resolve(impact.current) })))
const askScenery = vi.hoisted(() => vi.fn((_: unknown) => ({ unwrap: () => Promise.resolve(impact.current) })))
const included = vi.hoisted(() => ({ current: null as null | Record<string, unknown> }))
const programmerSet = vi.hoisted(() => vi.fn())
const scopeActions = vi.hoisted(() => ({ setScope: vi.fn() }))
const toast = vi.hoisted(() => ({ warning: vi.fn() }))
const LOOKS = vi.hoisted(() => ({
  3: {
    id: 3,
    rows: [{ targetType: 'fixture', targetKey: 'a', attribute: 'dimmer', value: '10' }],
  },
  4: {
    id: 4,
    rows: [{ targetType: 'fixture', targetKey: 'b', attribute: 'dimmer', value: '20' }],
  },
  // Reference rows (palette-references plan D18): one fanned onto a Shehds's zones, one landing on a
  // MAC 250's colour wheel — the desk's `resolvedByHead` keys and `resolvedAttributeByHead`.
  5: {
    id: 5,
    rows: [
      {
        targetType: 'fixture',
        targetKey: 'shehds',
        attribute: 'rgbColour',
        value: 'pal:red',
        reference: { paletteId: 2, paletteUuid: 'red', name: 'Red' },
        resolvedByHead: { 'shehds.zone-1': '#ff0000', 'shehds.zone-2': '#ff0000' },
      },
      {
        targetType: 'fixture',
        targetKey: 'mac',
        attribute: 'rgbColour',
        value: 'pal:red',
        reference: { paletteId: 2, paletteUuid: 'red', name: 'Red' },
        resolvedByHead: { mac: '24' },
        resolvedAttributeByHead: { mac: 'colourWheel' },
      },
    ],
  },
}))
/** Which layer the grid is pointed at — mutable, because moving the focus is a scenario. */
const focused = vi.hoisted(() => ({ current: 7 }))
/** The last `useLookQuery` call, so the palette case can assert the fetch was skipped. */
const lookQuery = vi.hoisted(() => ({ last: null as { lookId: number; skip?: boolean } | null }))

vi.mock('sonner', () => ({ toast }))
vi.mock('@/api/lightingApi', async () => {
  const { lightingApi } = (await import('@/test/backendMock')).lightingApiMock()
  return { lightingApi: { ...lightingApi, programmer: { ...(lightingApi.programmer as object), set: programmerSet } } }
})
vi.mock('@/store/programmer', () => ({
  useProgrammerSummaryQuery: () => ({ data: { lastIncluded: included.current } }),
  useProgrammerLayersQuery: () => ({
    data: [
      {
        layerId: 7,
        source: { kind: 'LOOK', id: 3, uuid: 'u3', name: 'Warm Wash' },
        targets: [],
        attributeMask: null,
      },
      {
        layerId: 8,
        source: { kind: 'LOOK', id: 4, uuid: 'u4', name: 'Cold Wash' },
        targets: [],
        attributeMask: null,
      },
      {
        layerId: 9,
        source: { kind: 'LOOK', id: 4, uuid: 'u4', name: 'Cold Wash' },
        targets: [{ type: 'fixture', key: 'b' }],
        attributeMask: null,
      },
      {
        layerId: 11,
        source: { kind: 'LOOK', id: 5, uuid: 'u5', name: 'Follows Red' },
        targets: [],
        attributeMask: null,
      },
      // A palette layer whose `source.id` **collides with LOOK 3** on purpose: the two live in
      // different tables and share an int PK space, so a gate written against `source.id` alone
      // would hand this layer Warm Wash's rows and let the grid edit them.
      {
        layerId: 10,
        source: { kind: 'PALETTE', id: 3, uuid: 't3', name: 'Warm Tilt' },
        targets: [],
        attributeMask: null,
      },
    ],
  }),
}))
vi.mock('@/store/looks', () => ({
  // Keyed on the argument, like the real query: a focus change hands back the *new* Look's rows,
  // which is precisely what a teardown flush must not write the outgoing draft into.
  useLookQuery: ({ lookId }: { lookId: number }, opts?: { skip?: boolean }) => {
    lookQuery.last = { lookId, skip: opts?.skip }
    return { data: LOOKS[lookId as keyof typeof LOOKS], isSuccess: true }
  },
  useSaveLookMutation: () => [saveLook],
  usePressLookMutation: () => [pressLook],
  useAbsorbLookFxMutation: () => [absorbFx],
  useLookImpactMutation: () => [askSave],
  usePressLookImpactMutation: () => [askPress],
  useAbsorbLookFxImpactMutation: () => [askAbsorb],
  useLookSceneryImpactMutation: () => [askScenery],
}))
vi.mock('@/store/stageElements', () => ({}))
vi.mock('@/store/fixtures', () => ({ useFixtureListQuery: () => ({ data: [] }) }))
vi.mock('./ProgrammerScope', () => ({
  useProgrammerScope: () => ({ kind: 'layer', layerId: focused.current }),
  useProgrammerScopeActions: () => scopeActions,
  focusedLayerId: (scope: { kind: string; layerId?: number } | null) =>
    scope?.kind === 'layer' ? (scope.layerId ?? null) : null,
}))

import { LookRowStoreProvider, useLookRowStore, useLookSaveState } from './LookRowStore'
import { lookRowKey } from './lookRowKey'

let captured: ReturnType<typeof useLookRowStore> = null
let saveState = 'clean'

function Probe() {
  captured = useLookRowStore()
  saveState = useLookSaveState()
  return null
}

function draw() {
  return render(
    <LookRowStoreProvider projectId={1}>
      <Probe />
    </LookRowStoreProvider>,
  )
}

const NOBODY: LookImpact = { lookId: 3, lookName: 'Warm Wash', changed: [], kept: [] }
const cue = (cueId: number, over: Partial<LookImpactCue> = {}): LookImpactCue => ({
  cueId, cueName: `Cue ${cueId}`, cueNumber: String(cueId), running: false, values: 1, keptByOwn: false, keptByLayers: [], ...over,
})
const SHARED: LookImpact = { ...NOBODY, changed: [cue(5, { running: true })], kept: [cue(6, { keptByOwn: true })] }
const IN_A_CUE = { kind: 'CUE', cueId: 9, cueStackId: 4, name: 'Storm', cueNumber: '9' }

/** Let time pass and every answer land. */
const wait = (ms = 0) => act(async () => void (await vi.advanceTimersByTimeAsync(ms)))
const question = () => document.querySelector('[data-held-look-edit]')
const answerWith = async (name: string) => {
  fireEvent.click(screen.getByRole('button', { name }))
  await wait()
}

beforeEach(() => {
  vi.useFakeTimers()
  impact.current = NOBODY
  included.current = null
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.clearAllMocks()
  captured = null
  focused.current = 7
  lookQuery.last = null
})

describe('LookRowStoreProvider', () => {
  it('exposes the focused layer and its committed rows', () => {
    draw()
    expect(captured?.lookId).toBe(3)
    expect(captured?.lookName).toBe('Warm Wash')
  })

  it('draws a reference row where the desk says it lands: a parent’s zones, a wheel’s property', () => {
    focused.current = 11
    draw()
    const red = { paletteId: 2, paletteUuid: 'red', name: 'Red' }
    expect(captured?.serverRows.get(lookRowKey('shehds.zone-1', 'rgbColour'))).toMatchObject({ kind: 'colour', r: 255 })
    expect(captured?.serverReferences?.get(lookRowKey('shehds.zone-2', 'rgbColour'))).toEqual(red)
    expect(captured?.serverRows.has(lookRowKey('shehds', 'rgbColour'))).toBe(false)
    expect(captured?.serverRows.get(lookRowKey('mac', 'colourWheel'))).toEqual({ kind: 'level', value: 24 })
    expect(captured?.serverReferences?.get(lookRowKey('mac', 'colourWheel'))).toEqual(red)
    expect(captured?.serverRows.has(lookRowKey('mac', 'rgbColour'))).toBe(false)
  })

  it('coalesces a burst of commits into one save', async () => {
    // A cell drag commits at ~30 Hz. Each save invalidates the fixture and group lists *and*
    // republishes the Look's live consumers, so the cadence is how often the rig moves — not just
    // how much traffic there is.
    draw()
    act(() => {
      for (let i = 0; i < 20; i++) captured?.setValue('a', 'dimmer', String(100 + i))
    })
    expect(saveLook).not.toHaveBeenCalled()

    await wait(400)
    expect(saveLook).toHaveBeenCalledTimes(1)
    expect(saveLook).toHaveBeenCalledWith({
      projectId: 1,
      lookId: 3,
      rows: [{ targetType: 'fixture', targetKey: 'a', attribute: 'dimmer', value: '119' }],
    })
  })

  it('persists progressively through a long drag rather than only at the end', async () => {
    // The ceiling. Without it a slow, continuous drag would hold everything back until the
    // operator let go, and a page closed mid-gesture would lose the lot.
    draw()
    act(() => {
      for (let tick = 0; tick < 12; tick++) {
        captured?.setValue('a', 'dimmer', String(100 + tick))
        vi.advanceTimersByTime(200)
      }
    })
    await wait()
    expect(saveLook).toHaveBeenCalled()
  })

  it('presses a palette into the Look only once the pending edit has saved (palette-references D23)', async () => {
    let landSave: () => void = () => {}
    saveLook.mockImplementationOnce(() => ({ unwrap: () => new Promise<object>((resolve) => (landSave = () => resolve({}))) }))
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    let answer: unknown
    let pressing!: Promise<void>
    act(() => {
      pressing = captured!.pressPalette({ paletteId: 6, targets: [{ type: 'fixture', key: 'a' }] }).then((a) => {
        answer = a
      })
    })
    await wait()
    // The draft went out at once, and the press waits behind it: it reads the Look's stored rows.
    expect(saveLook).toHaveBeenCalledTimes(1)
    expect(pressLook).not.toHaveBeenCalled()
    await act(async () => {
      landSave()
      await pressing
    })
    expect(pressLook).toHaveBeenCalledWith({ projectId: 1, lookId: 3, paletteId: 6, targets: [{ type: 'fixture', key: 'a' }] })
    expect(answer).toMatchObject({ action: 'applied' })
  })

  it('does not press when the draft’s save fails, which would land the press under its next save', async () => {
    saveLook.mockImplementationOnce(() => ({ unwrap: () => Promise.reject(new Error('refused')) }))
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    let answer: unknown = 'unset'
    await act(async () => {
      answer = await captured!.pressPalette({ paletteId: 6, targets: [{ type: 'fixture', key: 'a' }] })
    })
    expect(answer).toBeNull()
    expect(pressLook).not.toHaveBeenCalled()
  })

  it('forgets the saved edit once the press lands, so no later save puts it back over the reference', async () => {
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await act(async () => {
      await captured!.pressPalette({ paletteId: 6, targets: [{ type: 'fixture', key: 'a' }] })
    })
    expect(captured?.draft.size).toBe(0)
    saveLook.mockClear()
    // The next flush (here, the teardown) has nothing to send.
    cleanup()
    expect(saveLook).not.toHaveBeenCalled()
  })

  it('answers null for a refused press', async () => {
    pressLook.mockImplementationOnce(() => ({ unwrap: () => Promise.reject(new Error('refused')) }))
    draw()
    let answer: unknown = 'unset'
    await act(async () => {
      answer = await captured!.pressPalette({ paletteId: 6, targets: [] })
    })
    expect(answer).toBeNull()
  })

  it('reports dirty before the save and clean after it', async () => {
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    expect(saveState).toBe('dirty')
    await act(async () => {
      vi.advanceTimersByTime(400)
      await Promise.resolve()
    })
    // Clean, even though the draft still holds the entry: it is retired against *server* rows, so
    // it stays full until the refetch lands, and reading its size here would report a
    // freshly-saved Look as unsaved.
    expect(saveState).toBe('clean')
  })

  it('flushes a pending edit against the look it was made in, not the one just focused', async () => {
    // The teardown flush runs *after* the render that moved the focus, so anything reading "the
    // current look" at that point is already reading the next one — and would write this draft into
    // a Look the operator never touched. Both halves are asserted: it saves, and it saves to 3.
    const { rerender } = draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    expect(saveLook).not.toHaveBeenCalled()

    focused.current = 8
    act(() => {
      rerender(
        <LookRowStoreProvider projectId={1}>
          <Probe />
        </LookRowStoreProvider>,
      )
    })
    await wait()

    expect(saveLook).toHaveBeenCalledTimes(1)
    expect(saveLook).toHaveBeenCalledWith({
      projectId: 1,
      lookId: 3,
      rows: [{ targetType: 'fixture', targetKey: 'a', attribute: 'dimmer', value: '200' }],
    })
  })

  it('lands every write in the Look, whatever the layer once named', async () => {
    // A Look's layer names no targets (absolute-looks plan D1), so there is no head outside it:
    // layer 9 still carries a target list from an older desk, and the write to `a` lands anyway.
    focused.current = 9
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    expect(saveLook).toHaveBeenCalledTimes(1)
  })

  it('stays disengaged for a focused palette layer, whatever id it carries', async () => {
    // **The LOOK-only gate.** A template is one family of intents edited in its own family-native
    // editor; projecting its generic row onto every targeted row would silently convert it to a
    // per-fixture one on the first edit. `LayerRowNotices` explains that in the grid — it does not
    // enforce it, this does. Asserted on the store's own output rather than on the notice, so the
    // pin survives any rewording there.
    //
    // Layer 10 names palette 3 while layer 7 names LOOK 3, so the tempting simplification of
    // `layer?.source.kind === 'LOOK' ? layer.source.id : undefined` to `layer?.source.id` fails
    // here and nowhere else in this file.
    focused.current = 10
    draw()
    expect(captured).toBeNull()
    expect(lookQuery.last).toEqual({ lookId: 0, skip: true })

    // …and no write can reach a Look through it: there is no `setValue` to call, and nothing is
    // saved when the debounce would have fired.
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(2500)
    expect(saveLook).not.toHaveBeenCalled()
  })

  it('flushes a pending edit on unmount rather than dropping it', async () => {
    // Leaving the layer — or the page — must not discard a value the operator set.
    const { unmount } = draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    expect(saveLook).not.toHaveBeenCalled()
    act(() => unmount())
    await wait()
    expect(saveLook).toHaveBeenCalledTimes(1)
  })
})

describe('an edit to a Look other cues use', () => {
  beforeEach(() => {
    impact.current = SHARED
    included.current = IN_A_CUE
  })

  it('is held with its counts, and sends nothing to the desk before the answer', async () => {
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    expect(askSave).toHaveBeenCalledWith({
      projectId: 1,
      lookId: 3,
      exceptCueId: 9,
      rows: [{ targetType: 'fixture', targetKey: 'a', attribute: 'dimmer', value: '200' }],
    })
    expect(question()).toHaveTextContent('1 other cue changes, and it is running now. 1 keeps what it has.')
    await wait(5000)
    expect(saveLook).not.toHaveBeenCalled()
    expect(programmerSet).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: 'Keep it in this cue' })).toHaveFocus()
  })

  it('kept in this cue, lands as the operator’s own value and goes back to All', async () => {
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    await answerWith('Keep it in this cue')
    expect(programmerSet.mock.calls).toEqual([['fixture', 'a', 'dimmer', '200']])
    expect(scopeActions.setScope).toHaveBeenCalledWith({ kind: 'all' })
    expect(captured?.draft.size).toBe(0)
    await wait(5000)
    cleanup()
    await wait()
    expect(saveLook).not.toHaveBeenCalled()
  })

  it('agreed, is sent, and the Look is not asked about again until it is next opened', async () => {
    const { rerender } = draw()
    const redraw = () =>
      act(() =>
        rerender(
          <LookRowStoreProvider projectId={1}>
            <Probe />
          </LookRowStoreProvider>,
        ),
      )
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    await answerWith('Change the Look')
    expect(saveLook).toHaveBeenCalledTimes(1)
    expect(programmerSet).not.toHaveBeenCalled()

    act(() => captured?.setValue('a', 'dimmer', '210'))
    await wait(400)
    expect(saveLook).toHaveBeenCalledTimes(2)
    expect(askSave).toHaveBeenCalledTimes(1)

    focused.current = 8
    redraw()
    focused.current = 7
    redraw()
    await wait()
    saveLook.mockClear()
    act(() => captured?.setValue('a', 'dimmer', '220'))
    await wait(400)
    expect(question()).toBeTruthy()
    expect(saveLook).not.toHaveBeenCalled()
  })

  it('cancelled, is forgotten', async () => {
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    await answerWith('Cancel')
    expect(captured?.draft.size).toBe(0)
    expect(saveLook).not.toHaveBeenCalled()
    expect(programmerSet).not.toHaveBeenCalled()
    expect(scopeActions.setScope).not.toHaveBeenCalled()
  })

  it.each([
    ['nothing is included', null],
    ['a Look is', { kind: 'LOOK', lookId: 3, lookName: 'Warm Wash' }],
  ])('offers no cue to keep it in where %s', async (_, target) => {
    included.current = target
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    expect(question()).toHaveTextContent('1 cue changes')
    expect(screen.queryByRole('button', { name: 'Keep it in this cue' })).toBeNull()
    expect(askSave).toHaveBeenCalledWith(expect.objectContaining({ exceptCueId: undefined }))
  })

  it('saves nothing when the desk cannot count the cues', async () => {
    askSave.mockImplementationOnce(() => ({ unwrap: () => Promise.reject(new Error('refused')) }))
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    expect(saveLook).not.toHaveBeenCalled()
    expect(saveState).toBe('error')
  })

  it('says so when the operator leaves with the question unanswered', async () => {
    const { unmount } = draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    act(() => unmount())
    await wait()
    expect(saveLook).not.toHaveBeenCalled()
    expect(toast.warning).toHaveBeenCalledWith(expect.stringContaining('Warm Wash was not changed'), expect.anything())
  })

  it('hands a palette press back to be landed on the programmer when the edit before it is kept in the cue', async () => {
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    let pressed: unknown = 'waiting'
    void captured!.pressPalette({ paletteId: 6, targets: [] }).then((a) => (pressed = a))
    await wait()
    await answerWith('Keep it in this cue')
    expect(programmerSet.mock.calls).toEqual([['fixture', 'a', 'dimmer', '200']])
    expect(pressed).toBe('keep')
    expect(askPress).not.toHaveBeenCalled()
    expect(pressLook).not.toHaveBeenCalled()
  })

  it('holds scenery by the same question and the same agreement', async () => {
    const scenery = [{ elementUuid: 'sofa', state: { visible: false } }]
    draw()
    let answered: unknown
    act(() => void captured!.holdScenery(scenery, true)!.then((a) => (answered = a)))
    await wait()
    expect(askScenery).toHaveBeenCalledWith({ projectId: 1, lookId: 3, exceptCueId: 9, scenery })
    await answerWith('Change the Look')
    expect(answered).toBe('change')
    expect(captured!.holdScenery(scenery, true)).toBeNull()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    expect(askSave).not.toHaveBeenCalled()
    expect(saveLook).toHaveBeenCalledTimes(1)
  })

  it('offers no cue to keep a scenery release in', async () => {
    draw()
    act(() => void captured!.holdScenery([], false))
    await wait()
    expect(question()).toHaveTextContent('1 other cue changes')
    expect(screen.queryByRole('button', { name: 'Keep it in this cue' })).toBeNull()
  })

  it('holds a palette press and an FX the same way', async () => {
    draw()
    let pressed: unknown
    void captured!.pressPalette({ paletteId: 6, targets: [] }).then((a) => (pressed = a))
    await wait()
    expect(askPress).toHaveBeenCalledWith({ projectId: 1, lookId: 3, exceptCueId: 9, paletteId: 6, targets: [] })
    expect(pressLook).not.toHaveBeenCalled()
    await answerWith('Keep it in this cue')
    expect(pressed).toBe('keep')
    expect(pressLook).not.toHaveBeenCalled()

    let absorbed: unknown
    void captured!.absorbFx([31]).then((a) => (absorbed = a))
    await wait()
    expect(absorbFx).not.toHaveBeenCalled()
    await answerWith('Change the Look')
    expect(absorbFx).toHaveBeenCalledWith({ projectId: 1, lookId: 3, fxIds: [31] })
    expect(absorbed).toBe('absorbed')
  })
})

describe('an edit made while the one before it is being saved', () => {
  const FIRST = [expect.objectContaining({ value: '200' })]
  const SECOND = [expect.objectContaining({ value: '210' })]
  let land: (() => void)[] = []

  beforeEach(() => {
    land = []
    saveLook.mockImplementation(() => ({ unwrap: () => new Promise((resolve) => land.push(() => resolve({}))) }))
  })
  afterEach(() => {
    saveLook.mockImplementation(() => ({ unwrap: () => Promise.resolve({}) }))
  })

  it('is saved to its own Look when the focus has moved on', async () => {
    const { rerender } = draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    expect(saveLook).toHaveBeenLastCalledWith({ projectId: 1, lookId: 3, rows: FIRST })
    act(() => captured?.setValue('a', 'dimmer', '210'))
    focused.current = 8
    act(() =>
      rerender(
        <LookRowStoreProvider projectId={1}>
          <Probe />
        </LookRowStoreProvider>,
      ),
    )
    expect(saveLook).toHaveBeenCalledTimes(1)
    act(() => land[0]())
    await wait()
    expect(saveLook).toHaveBeenCalledTimes(2)
    expect(saveLook).toHaveBeenLastCalledWith({ projectId: 1, lookId: 3, rows: SECOND })
  })

  it('lands before a palette press', async () => {
    draw()
    act(() => captured?.setValue('a', 'dimmer', '200'))
    await wait(400)
    act(() => captured?.setValue('a', 'dimmer', '210'))
    void captured!.pressPalette({ paletteId: 6, targets: [] })
    act(() => land[0]())
    await wait()
    expect(saveLook).toHaveBeenLastCalledWith({ projectId: 1, lookId: 3, rows: SECOND })
    expect(pressLook).not.toHaveBeenCalled()
    act(() => land[1]())
    await wait()
    expect(pressLook).toHaveBeenCalledTimes(1)
  })
})
