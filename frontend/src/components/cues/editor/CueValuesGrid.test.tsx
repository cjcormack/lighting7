// @vitest-environment jsdom
import { act, fireEvent, render as rtlRender, screen, waitFor, within } from '@testing-library/react'
import { Provider } from 'react-redux'
import { useRef, type ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { saveQueue, setChangeStateSource } from '@/lib/saveQueue'
import type { Cue, CookedRow, CueAdHocFx, CueAttributeAssignment } from '@/api/cuesApi'
import type { TimelineEditOp, TimelineEditResponse } from '@/api/stackTimelineApi'
import type { ColourAttributeDescriptor, Fixture } from '@/store/fixtures'

/**
 * The cue editor's Values grid (show-cue-editing plan session 5): the programmer's table over a
 * cue's `CueRowStore`, writing its own rows and **sending nothing to the stage** (P2).
 *
 * Mounted for real — `FixturesTable`, the four cells, the store, the writers and the real
 * `lightingApi` — over a fake socket that records every frame, so P2's test reads the wire itself:
 * no `programmer.*`, `channels.*` or `fx.*` frame leaves the browser on a full editing pass. The
 * data hooks are stubbed, the cue's PATCH is a recorded mutation.
 */

// ── The socket: every frame the real `lightingApi` would send ───────────────────────────────────
const socket = vi.hoisted(() => {
  const handlers: ((...args: unknown[]) => void)[] = []
  const sent: { type?: string }[] = []
  return {
    sent,
    conn: {
      baseUrl: '/api/',
      readyState: () => 1,
      send: (payload: string) => {
        sent.push(JSON.parse(payload))
        return true
      },
      reconnect: () => {},
      subscribe: (fn: (...args: unknown[]) => void) => {
        handlers.push(fn)
        return { unsubscribe: () => handlers.splice(handlers.indexOf(fn), 1) }
      },
    },
  }
})
vi.mock('@/api/internalApi', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/internalApi')>()),
  createInternalApiConnection: () => socket.conn,
}))

// ── The data ─────────────────────────────────────────────────────────────────────────────────────
const data = vi.hoisted(() => ({
  cues: new Map<number, Cue>(),
  cooked: new Map<number, CookedRow[]>(),
  cookAt: 1,
  cueAt: 1,
  /** The cue as the desk holds it, where it has moved past the cache (another client's edit). */
  desk: new Map<number, Cue>(),
  failNext: false,
  /** The next PATCH is never answered. */
  hangNext: false,
  patches: [] as { cueId: number; attributeAssignments: CueAttributeAssignment[] }[],
  presses: [] as Record<string, unknown>[],
  /** The desk's answers to the next presses, in order. */
  answers: [] as { action: 'applied' | 'removed'; cue: Cue }[],
}))
vi.mock('@/store/cues', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/cues')>()),
  useProjectCueQuery: ({ cueId }: { cueId: number }) => ({ data: data.cues.get(cueId), fulfilledTimeStamp: data.cueAt }),
  useProjectCueCookedQuery: ({ cueId }: { cueId: number }) => ({
    data: { cueId, rows: data.cooked.get(cueId) ?? [] },
    fulfilledTimeStamp: data.cookAt,
    isSuccess: true,
  }),
  // The store builds every save on the cue as the desk holds it: here, the map as it stands.
  fetchLatestCue: ({ cueId }: { cueId: number }) => {
    const found = data.desk.get(cueId) ?? data.cues.get(cueId)
    return found ? Promise.resolve(found) : Promise.reject(new Error('no cue'))
  },
  usePatchProjectCueMutation: () => [
    (arg: { cueId: number; attributeAssignments: CueAttributeAssignment[] }) => {
      if (data.failNext) {
        data.failNext = false
        return { unwrap: () => Promise.reject(new Error('refused')) }
      }
      data.patches.push({ cueId: arg.cueId, attributeAssignments: arg.attributeAssignments })
      if (data.hangNext) {
        data.hangNext = false
        return { unwrap: () => new Promise(() => {}) }
      }
      return { unwrap: () => Promise.resolve({}) }
    },
  ],
  usePressCueLayerMutation: () => [
    (arg: Record<string, unknown>) => {
      data.presses.push(arg)
      const answer = data.answers.shift()
      return { unwrap: () => (answer ? Promise.resolve(answer) : Promise.reject(new Error('refused'))) }
    },
  ],
}))
/** Every *Put into the Look* request, and the desk's answers to them in order. */
const puts = vi.hoisted(() => ({ sent: [] as Record<string, unknown>[], answers: [] as unknown[] }))
vi.mock('@/store/looks', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/looks')>()),
  usePutCueIntoLookMutation: () => [
    (arg: Record<string, unknown>) => {
      puts.sent.push(arg)
      const answer = puts.answers.shift()
      return { unwrap: () => (answer ? Promise.resolve(answer) : Promise.reject(new Error('refused'))) }
    },
  ],
}))
// The store's Undo is the save's entry in the history (undo plan D11), named by the requests it made.
const history = vi.hoisted(() => ({
  undo: vi.fn(async (..._args: unknown[]) => true),
  writes: 0,
  /** The endpoints each save listened on for its requests. */
  tracked: [] as string[][],
  moved: new Set<(projectId: number) => void>(),
}))
vi.mock('@/components/history/historyActions', () => ({
  undoHistoryRequests: history.undo,
  onHistoryMoved: (fn: (projectId: number) => void) => {
    history.moved.add(fn)
    return () => history.moved.delete(fn)
  },
}))
vi.mock('@/store/restApi', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/restApi')>()),
  trackHistoryWrites: (endpoints: readonly string[]) => {
    history.tracked.push([...endpoints])
    const id = `h-${++history.writes}`
    return { stop: () => [id] }
  },
}))
const spread = vi.hoisted(() => ({ calls: [] as Record<string, unknown>[] }))
vi.mock('@/store/programmerOps', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/programmerOps')>()),
  useSpreadMutation: () => [
    (body: Record<string, unknown>) => {
      spread.calls.push(body)
      return {
        unwrap: () =>
          Promise.resolve({
            written: [
              { target: { type: 'fixture', key: 'orbit-sr' }, attribute: 'dimmer', value: '0' },
              { target: { type: 'fixture', key: 'orbit-sl' }, attribute: 'dimmer', value: '255' },
            ],
            skipped: [],
          }),
      }
    },
  ],
}))
const palettes = vi.hoisted(() => ({ list: [] as unknown[] }))
vi.mock('@/store/palettes', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/palettes')>()),
  usePaletteListQuery: () => ({ data: palettes.list }),
}))
vi.mock('@/store/selection', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/selection')>()),
  usePressFamilies: (local: unknown) => local,
}))
vi.mock('@/store/status', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/status')>()),
  useIsDeskConnected: () => true,
}))
const rig = vi.hoisted(() => ({ fixtures: [] as unknown[], groups: null as unknown[] | null }))
vi.mock('@/hooks/useFixtureLookup', () => ({
  useFixtureLookup: () => ({ fixtures: rig.fixtures, fixtureByKey: new Map((rig.fixtures as { key: string }[]).map((f) => [f.key, f])) }),
}))
vi.mock('@/store/fixtures', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/fixtures')>()),
  useVisibleFixtureListQuery: () => ({ data: rig.fixtures }),
}))
vi.mock('@/store/groups', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/groups')>()),
  useGroupListQuery: () => ({
    data: rig.groups ?? [{ name: 'Front', memberCount: 2, capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL', memberKeys: ['orbit-sr', 'orbit-sl'] }],
  }),
}))
const toasts = vi.hoisted(() => ({ last: null as null | { message: string; undo?: () => void } }))
vi.mock('sonner', async (importOriginal) => {
  const actual = await importOriginal<typeof import('sonner')>()
  const toast = Object.assign(
    (message: string, opts?: { action?: { onClick: () => void } }) => {
      toasts.last = { message, undo: opts?.action?.onClick }
    },
    { ...actual.toast, dismiss: () => {}, error: () => {}, info: (message: string) => { toasts.last = { message } } },
  )
  return { ...actual, toast }
})
// jsdom lays nothing out: render every row.
vi.mock('@tanstack/react-virtual', () => ({
  useVirtualizer: ({ count, estimateSize }: { count: number; estimateSize: () => number }) => ({
    getTotalSize: () => count * estimateSize(),
    getVirtualItems: () => Array.from({ length: count }, (_, index) => ({ index, key: index, start: index * estimateSize(), size: estimateSize() })),
    scrollToIndex: () => {},
  }),
}))

import { chan, colourProp, makeFixture, makePixelBar, positionProp, settingProp, sliderProp } from '@/test/fixtureFactories'
import { store } from '@/store'
import { lightingApi } from '@/api/lightingApi'
import { CueRowStoreProvider, useCueRowStore, type CueTimelineSender } from './CueRowStore'
import { usePressCue, type PressCue } from '@/components/press/pressCue'
import { CueValuesGrid } from './CueValuesGrid'
import { CueValuesViewProvider } from './CueValuesView'
import { cueCellWriters, useCellWriters } from '@/components/fixtures-list/useCellWriters'
import { useMarqueeSpreadPlans } from '@/components/fixtures-list/SpreadPopover'
import { EditorContextProvider } from '@/components/programmer/EditorContext'
import { useSheetKeyboard } from '@/components/sheet/useSheetKeyboard'
import { resetKeyRegion } from '@/components/sheet/keyRegion'
import type { IntentSpreadPlan } from '@/components/editor/SpreadPanel'

const orbit = (key: string, first: number) =>
  makeFixture(
    key,
    [
      sliderProp('dimmer', 'dimmer', chan(first)),
      colourProp('rgbColour', chan(first + 1), chan(first + 2), chan(first + 3)),
      positionProp('position', chan(first + 4), chan(first + 5)),
    ],
    { name: key === 'orbit-sr' ? 'Orbit SR' : 'Orbit SL', groups: ['Front'] },
  )

function cue(id: number, attributeAssignments: CueAttributeAssignment[]): Cue {
  return {
    id,
    name: `Cue ${id}`,
    cueNumber: String(id),
    cueNumberAuto: false,
    layers: [],
    adHocFx: [],
    attributeAssignments,
    triggers: [],
    cueStackId: 7,
    cueStackName: 'Act 1',
    entryId: 100 + id,
    sortOrder: 0,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
    fadeDurationMs: null,
    fadeCurve: 'LINEAR',
    notes: null,
    cueType: 'STANDARD',
    canEdit: true,
    canDelete: true,
  } as Cue
}

const SCRIM = { kind: 'LOOK', id: 4, uuid: 'u4', name: 'Scrim · opaque' } as const
const layerRow = (key: string, attribute: string, value: string): CookedRow => ({
  targetType: 'fixture',
  targetKey: key,
  attribute,
  value,
  layerId: 4,
  layerSource: SCRIM,
  sourceTargetType: 'fixture',
  sourceTargetKey: key,
})

/** One editor: its key region, its store, its grid. */
function Editor({
  cueId,
  children,
  readOnly = false,
  paused = false,
  onRequestUnlock,
  focus,
  timeline,
}: {
  cueId: number
  children?: ReactNode
  readOnly?: boolean
  /** Saving has stopped: the grid is closed, and the store still takes what was typed. */
  paused?: boolean
  onRequestUnlock?: () => void
  focus?: { type: 'fixture' | 'group'; key: string }
  timeline?: CueTimelineSender
}) {
  const ref = useRef<HTMLDivElement | null>(null)
  return (
    <CueRowStoreProvider projectId={1} cueId={cueId} readOnly={readOnly} timeline={timeline}>
      <CueValuesViewProvider focus={focus}>
        <div ref={ref} data-key-region data-testid={`editor-${cueId}`} style={{ height: 600 }}>
          <CueValuesGrid region={ref} readOnlyReason={readOnly ? 'Locked' : paused ? 'The desk is not answering.' : null} onRequestUnlock={onRequestUnlock} />
          {children}
        </div>
      </CueValuesViewProvider>
    </CueRowStoreProvider>
  )
}

/** A host's door, as the rig popover's: every gesture's ops recorded, each answered as landed. */
function timelineHost(presses: TimelineEditResponse['presses'] = []) {
  const sent: { ops: TimelineEditOp[]; gesture: string }[] = []
  const host: CueTimelineSender = (ops, gesture) => {
    sent.push({ ops, gesture })
    return Promise.resolve({ changed: [1], released: [], before: [], edited: [], presses })
  }
  return { sent, host }
}

/** The cue arm of the press, as the FX picker reads it. */
function PressProbe({ into }: { into: { cue: PressCue | null } }) {
  into.cue = usePressCue()
  return null
}

const wave = (key: string, fxType = 'Wave', attribute = 'dimmer'): CueAdHocFx =>
  ({ targetType: 'fixture', targetKey: key, fxType, family: 'intensity', attribute, cycle: 1, blendMode: 'OVERRIDE', order: 'NORMAL' }) as CueAdHocFx

function render(ui: ReactNode) {
  return rtlRender(<Provider store={store}>{ui}</Provider>)
}

function editor(cueId: number) {
  return screen.getByTestId(`editor-${cueId}`)
}
function cell(cueId: number, rowId: string, col: string) {
  const row = editor(cueId).querySelector(`[data-row-id="${rowId}"]`)
  const found = row?.querySelector(`[data-cell="${col}"]`)
  if (!(found instanceof HTMLElement)) throw new Error(`no ${col} cell on ${rowId}`)
  return found
}
/** A press in the editor (the region takes the keys) and a click on the cell (selects it). */
function selectCell(cueId: number, rowId: string, col: string) {
  fireEvent.pointerDown(editor(cueId))
  fireEvent.click(within(cell(cueId, rowId, col)).getByRole('button'))
}
async function typeLevel(percent: string) {
  // Radix dismisses an open popover on a synthetic outside click a microtask later.
  await act(() => Promise.resolve())
  fireEvent.keyDown(window, { key: 'Enter' })
  fireEvent.change(await screen.findByRole('spinbutton', { name: 'Dimmer' }), { target: { value: percent } })
}
async function saved(count: number) {
  await waitFor(() => expect(data.patches).toHaveLength(count), { timeout: 3000 })
  return data.patches[count - 1].attributeAssignments
}

// jsdom has no `matchMedia`; a desk is tall and wide, so every query answers false (the popover form).
window.matchMedia ??= ((query: string) =>
  ({ matches: false, media: query, addEventListener: () => {}, removeEventListener: () => {}, addListener: () => {}, removeListener: () => {}, onchange: null, dispatchEvent: () => false }) as unknown as MediaQueryList) as typeof window.matchMedia
globalThis.ResizeObserver ??= class {
  observe() {}
  unobserve() {}
  disconnect() {}
} as unknown as typeof ResizeObserver

beforeEach(() => {
  rig.fixtures = [orbit('orbit-sr', 1), orbit('orbit-sl', 11)]
  rig.groups = null
  data.cues.clear()
  data.cooked.clear()
  data.desk.clear()
  data.failNext = false
  data.hangNext = false
  data.patches.length = 0
  data.presses.length = 0
  data.answers.length = 0
  puts.sent.length = 0
  puts.answers.length = 0
  palettes.list = []
  data.cookAt = 1
  data.cueAt = 1
  socket.sent.length = 0
  spread.calls.length = 0
  toasts.last = null
  history.tracked.length = 0
  resetKeyRegion()
})
afterEach(() => {
  vi.clearAllMocks()
})

describe('CueValuesGrid', () => {
  it('opens and closes every group and multi-head fixture shown with Expand all (programmer-fixes plan D13)', () => {
    rig.fixtures = [makePixelBar('bar-1', 2, [sliderProp('dimmer', 'dimmer', chan(90))], { name: 'Bar 1', groups: ['Bars'] })]
    rig.groups = [{ name: 'Bars', memberCount: 1, capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL', memberKeys: ['bar-1'] }]
    data.cues.set(1, cue(1, [{ targetType: 'group', targetKey: 'Bars', attribute: 'dimmer', value: '115', sortOrder: 0 }]))
    data.cooked.set(1, [
      { targetType: 'group', targetKey: 'bar-1', attribute: 'dimmer', value: '115', sourceTargetType: 'group', sourceTargetKey: 'Bars' },
    ])
    render(<Editor cueId={1} />)
    const rowCount = (id: string) => editor(1).querySelectorAll(`[data-row-id="${id}"]`).length
    fireEvent.click(within(editor(1)).getByRole('button', { name: 'Expand all' }))
    expect(rowCount('member:Bars:bar-1')).toBe(1)
    expect(rowCount('element:fixture:bar-1:bar-1.pixel-0')).toBe(1)
    expect(rowCount('element:member:Bars:bar-1:bar-1.pixel-0')).toBe(1)
    fireEvent.click(within(editor(1)).getByRole('button', { name: 'Collapse all' }))
    expect(rowCount('member:Bars:bar-1')).toBe(0)
    expect(rowCount('element:fixture:bar-1:bar-1.pixel-0')).toBe(0)
  })

  it('keeps a fixture the operator opened open once the cue comes to hold one of its cells', () => {
    rig.fixtures = [makePixelBar('bar-1', 2, [sliderProp('dimmer', 'dimmer', chan(90))], { name: 'Bar 1' })]
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'bar-1', attribute: 'dimmer', value: '115', sortOrder: 0 }]))
    const { rerender } = render(<Editor cueId={1} />)
    const rowCount = (id: string) => editor(1).querySelectorAll(`[data-row-id="${id}"]`).length
    fireEvent.click(within(editor(1)).getByRole('button', { name: 'Expand all' }))
    expect(rowCount('element:fixture:bar-1:bar-1.pixel-0')).toBe(1)
    data.cues.set(1, cue(1, [
      { targetType: 'fixture', targetKey: 'bar-1', attribute: 'dimmer', value: '115', sortOrder: 0 },
      { targetType: 'fixture', targetKey: 'bar-1.pixel-0', attribute: 'rgbColour', value: '#ff0000', sortOrder: 1 },
    ]))
    data.cueAt = 2
    rerender(<Provider store={store}><Editor cueId={1} /></Provider>)
    expect(rowCount('element:fixture:bar-1:bar-1.pixel-0')).toBe(1)
  })

  it('a typed value over a Look-won cell becomes own and wins; ⌫ shows the layer again', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255'), layerRow('orbit-sl', 'dimmer', '255')])
    render(<Editor cueId={1} />)

    expect(cell(1, 'fixture:orbit-sr', 'dimmer')).toHaveAttribute('title', '100%, from Scrim · opaque.')
    expect(cell(1, 'fixture:orbit-sr', 'dimmer').className).toContain('violet')

    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    // Own at once, over the Look it beats — and saved as an own row of 80 %.
    expect(cell(1, 'fixture:orbit-sr', 'dimmer')).toHaveAttribute('title', '80% here. Scrim · opaque has 100%.')
    expect(cell(1, 'fixture:orbit-sr', 'dimmer').className).toContain('blue')
    expect(await saved(1)).toEqual([{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '204', sortOrder: 0 }])

    // The save read back: the cue holds the row, the cook says own.
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '204', sortOrder: 0 }]))
    fireEvent.keyDown(window, { key: 'Escape' })
    fireEvent.keyDown(window, { key: 'Backspace' })
    // The own row is gone from the draft, so the Look under it shows again …
    expect(cell(1, 'fixture:orbit-sr', 'dimmer')).toHaveAttribute('title', '100%, from Scrim · opaque.')
    // … and the save takes the row away.
    expect(await saved(2)).toEqual([])
  })

  /** The cook's own row over a Look's value, as `/cooked` answers it after a save. */
  const ownOver = (key: string, value: string, under: string): CookedRow => ({
    targetType: 'fixture', targetKey: key, attribute: 'dimmer', value,
    sourceTargetType: 'fixture', sourceTargetKey: key,
    covers: { layerId: 4, layerSource: SCRIM, value: under },
  })

  it('a saved own row still names the Look under it, and Back to the Look takes it off', async () => {
    data.cues.set(1, cue(1, [
      { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '140', sortOrder: 0 },
      { targetType: 'fixture', targetKey: 'orbit-sl', attribute: 'dimmer', value: '51', sortOrder: 1 },
    ]))
    data.cooked.set(1, [
      ownOver('orbit-sr', '140', '191'),
      { targetType: 'fixture', targetKey: 'orbit-sl', attribute: 'dimmer', value: '51', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sl' },
    ])
    render(<Editor cueId={1} />)
    const over = cell(1, 'fixture:orbit-sr', 'dimmer')
    expect(over).toHaveAttribute('title', '55% here. Scrim · opaque has 75%.')
    expect(over.querySelector('[data-covered-corner]')).toBeTruthy()
    expect(over.querySelector('[data-covered-pill]')).toHaveTextContent('Scrim · opaque 75%')
    expect(cell(1, 'fixture:orbit-sl', 'dimmer').querySelector('[data-covered-corner]')).toBeNull()

    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await act(() => Promise.resolve())
    fireEvent.keyDown(window, { key: 'Enter' })
    fireEvent.click(await screen.findByRole('button', { name: 'Back to the Look' }))
    // The Look's value shows before the desk answers, and only that row goes.
    expect(cell(1, 'fixture:orbit-sr', 'dimmer')).toHaveAttribute('title', '75%, from Scrim · opaque.')
    expect(await saved(1)).toEqual([{ targetType: 'fixture', targetKey: 'orbit-sl', attribute: 'dimmer', value: '51', sortOrder: 1 }])
    expect(screen.queryByRole('button', { name: 'Back to the Look' })).toBeNull()
  })

  describe('Put into the Look…', () => {
    const LOOK_LAYER = { source: SCRIM } as unknown as Cue['layers'][number]
    const own = { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '140', sortOrder: 0 } as const
    const plan = {
      applied: false, token: 't1', stale: false, unset: null, refusals: [],
      looks: [{ lookId: 4, lookName: SCRIM.name, values: 1, changed: [], kept: [] }],
    }
    const withLook = (rows: CueAttributeAssignment[]) => ({ ...cue(1, rows), layers: [LOOK_LAYER] })
    const openEditorOn = async (rowId: string) => {
      selectCell(1, rowId, 'dimmer')
      await act(() => Promise.resolve())
      fireEvent.keyDown(window, { key: 'Enter' })
      await screen.findByRole('spinbutton', { name: 'Dimmer' })
    }

    it('plans the cell’s own row, then does it in one write with one Undo', async () => {
      data.cues.set(1, withLook([own]))
      data.cooked.set(1, [ownOver('orbit-sr', '140', '191')])
      puts.answers.push(plan, { ...plan, applied: true, token: null })
      render(<Editor cueId={1} />)
      await openEditorOn('fixture:orbit-sr')
      fireEvent.click(screen.getByRole('button', { name: 'Put into the Look…' }))
      const values = [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer' }]
      expect(await screen.findByText(`Put into ${SCRIM.name}?`)).toBeTruthy()
      expect(puts.sent).toEqual([{ projectId: 1, cueId: 1, values }])

      fireEvent.click(screen.getByRole('button', { name: 'Put into the Look' }))
      await waitFor(() => expect(puts.sent).toHaveLength(2))
      expect(puts.sent[1]).toMatchObject({ projectId: 1, cueId: 1, values, token: 't1' })
      expect(puts.sent[1].changeId).toBeTruthy()
      await waitFor(() => expect(toasts.last?.message).toContain(`1 value put into ${SCRIM.name}`))
      // The cue's own row went with the Look's write: no save of the grid's own follows it.
      expect(data.patches).toEqual([])
      act(() => toasts.last!.undo!())
      await waitFor(() => expect(history.undo).toHaveBeenCalledTimes(1))
    })

    it('keeps its Undo its own after a later edit has saved', async () => {
      data.cues.set(1, withLook([own]))
      data.cooked.set(1, [ownOver('orbit-sr', '140', '191'), layerRow('orbit-sl', 'dimmer', '191')])
      puts.answers.push(plan, { ...plan, applied: true, token: null })
      render(<Editor cueId={1} />)
      await openEditorOn('fixture:orbit-sr')
      fireEvent.click(screen.getByRole('button', { name: 'Put into the Look…' }))
      await screen.findByText(`Put into ${SCRIM.name}?`)
      fireEvent.click(screen.getByRole('button', { name: 'Put into the Look' }))
      await waitFor(() => expect(toasts.last?.undo).toBeDefined())
      const request = `h-${history.writes}`
      const undoPut = toasts.last!.undo!

      selectCell(1, 'fixture:orbit-sl', 'dimmer')
      await typeLevel('80')
      await saved(1)
      await waitFor(() => expect(toasts.last?.message).toContain('saved'))
      act(() => undoPut())
      await waitFor(() => expect(history.undo).toHaveBeenCalledWith(1, [request], expect.any(String)))
    })

    it('names the group whose row some of the heads selected show, and plans the rest', async () => {
      data.cues.set(1, withLook([{ targetType: 'group', targetKey: 'Front', attribute: 'dimmer', value: '102', sortOrder: 0 }, { ...own, sortOrder: 1 }]))
      data.cooked.set(1, [
        ownOver('orbit-sr', '140', '191'),
        { ...ownOver('orbit-sl', '102', '191'), sourceTargetType: 'group', sourceTargetKey: 'Front' },
      ])
      puts.answers.push(plan)
      render(<Editor cueId={1} />)
      selectCell(1, 'fixture:orbit-sr', 'dimmer')
      fireEvent.click(within(cell(1, 'fixture:orbit-sl', 'dimmer')).getByRole('button'), { metaKey: true, detail: 1 })
      await act(() => Promise.resolve())
      fireEvent.keyDown(window, { key: 'Enter' })
      fireEvent.click(await screen.findByRole('button', { name: 'Put into the Look…' }))
      await screen.findByText(`Put into ${SCRIM.name}?`)
      expect(puts.sent).toEqual([{ projectId: 1, cueId: 1, values: [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer' }] }])
      expect(toasts.last?.message).toContain('Left out the heads showing Front’s row')
    })

    it('is not offered in a cue with no Look, nor on a cell the Look sets', async () => {
      data.cues.set(1, cue(1, [own]))
      data.cooked.set(1, [ownOver('orbit-sr', '140', '191')])
      const { unmount } = render(<Editor cueId={1} />)
      await openEditorOn('fixture:orbit-sr')
      expect(screen.queryByRole('button', { name: 'Put into the Look…' })).toBeNull()
      unmount()

      data.cues.set(1, withLook([]))
      data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '191')])
      render(<Editor cueId={1} />)
      await openEditorOn('fixture:orbit-sr')
      expect(screen.queryByRole('button', { name: 'Put into the Look…' })).toBeNull()
    })
  })

  it('a removed fixture row uncovers the group’s own row before the Look’s', () => {
    data.cues.set(1, cue(1, [
      { targetType: 'group', targetKey: 'Front', attribute: 'dimmer', value: '102', sortOrder: 0 },
      { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '140', sortOrder: 1 },
    ]))
    data.cooked.set(1, [ownOver('orbit-sr', '140', '191')])
    render(<Editor cueId={1} />)
    const head = () => cell(1, 'fixture:orbit-sr', 'dimmer')
    // It goes back to the group's row, so the Look is not promised.
    expect(head()).toHaveAttribute('title', '55% here, over Front’s own row.')
    expect(head().querySelector('[data-covered-corner]')).toBeNull()
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(head()).toHaveAttribute('title', '40% here. Scrim · opaque has 75%. Front’s row.')

    // The group's row is not this head's to take off, and ⌫ says so.
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(toasts.last?.message).toBe('Nothing of these heads’ own to take off here — the value is Front’s row')
    expect(head()).toHaveAttribute('title', '40% here. Scrim · opaque has 75%. Front’s row.')
  })

  it('offers a group’s row no way back to a Look that sets only some of its heads', async () => {
    const groupRow = (key: string, covers?: CookedRow['covers']): CookedRow => ({
      targetType: 'group', targetKey: key, attribute: 'dimmer', value: '140', sourceTargetType: 'group', sourceTargetKey: 'Front', covers,
    })
    const covers = { layerId: 4, layerSource: SCRIM, value: '191' }
    data.cues.set(1, cue(1, [{ targetType: 'group', targetKey: 'Front', attribute: 'dimmer', value: '140', sortOrder: 0 }]))
    data.cooked.set(1, [groupRow('orbit-sr', covers), groupRow('orbit-sl')])
    const { unmount } = render(<Editor cueId={1} />)
    expect(cell(1, 'group:Front', 'dimmer')).toHaveAttribute('title', '55% here. Scrim · opaque has 75% on 1 of 2 heads. Front’s row.')
    selectCell(1, 'group:Front', 'dimmer')
    await act(() => Promise.resolve())
    fireEvent.keyDown(window, { key: 'Enter' })
    await screen.findByRole('spinbutton', { name: 'Dimmer' })
    expect(document.querySelector('[data-editor-covered]')).toHaveTextContent('on 1 of 2 heads')
    expect(screen.queryByRole('button', { name: 'Back to the Look' })).toBeNull()
    unmount()

    data.cooked.set(1, [groupRow('orbit-sr', covers), groupRow('orbit-sl', covers)])
    render(<Editor cueId={1} />)
    selectCell(1, 'group:Front', 'dimmer')
    await act(() => Promise.resolve())
    fireEvent.keyDown(window, { key: 'Enter' })
    fireEvent.click(await screen.findByRole('button', { name: 'Back to the Look' }))
    expect(await saved(1)).toEqual([])
  })

  it('a focus lists its one target until the Only chip lifts it (lighting7 timeline-rig plan D15)', () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255'), layerRow('orbit-sl', 'dimmer', '255')])
    render(<Editor cueId={1} focus={{ type: 'fixture', key: 'orbit-sl' }} />)
    expect(editor(1).querySelector('[data-row-id="fixture:orbit-sr"]')).toBeNull()
    expect(editor(1).querySelector('[data-row-id="fixture:orbit-sl"]')).toBeTruthy()
    fireEvent.click(within(editor(1)).getByRole('button', { name: /Only Orbit SL/ }))
    expect(editor(1).querySelector('[data-row-id="fixture:orbit-sr"]')).toBeTruthy()
  })

  it('a host carries a save as stateSet in place of the PATCH, with no toast of the store’s own', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    const { sent, host } = timelineHost()
    render(<Editor cueId={1} timeline={host} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    await waitFor(() => expect(sent).toHaveLength(1), { timeout: 3000 })
    expect(sent[0]).toEqual({
      gesture: 'values',
      ops: [{ op: 'stateSet', cueId: 1, target: { type: 'fixture', key: 'orbit-sr' }, attribute: 'dimmer', value: '204' }],
    })
    expect(data.patches).toHaveLength(0)
    expect(toasts.last).toBeNull()
  })

  it('through a host, a band’s palette press is a layerPress op — no press request, no PATCH', async () => {
    palettes.list = [
      { id: 1, uuid: 't1', name: 'Red', kind: 'value', family: 'COLOUR', isGeneric: true, rows: [{ targetType: 'deferred', targetKey: '', attribute: 'rgbColour', value: '#ff0000' }], requiredEmitters: [], fx: null },
    ]
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sortOrder: 0 }]))
    const { sent, host } = timelineHost([{ op: 0, action: 'applied' }])
    render(<Editor cueId={1} timeline={host} />)
    selectCell(1, 'fixture:orbit-sr', 'colour')
    fireEvent.keyDown(window, { key: 'Enter' })
    fireEvent.click((await waitFor(() => document.querySelector('[data-band-palette="1"]')!)) as HTMLElement)

    await waitFor(() => expect(sent).toHaveLength(1))
    expect(sent[0]).toEqual({
      gesture: 'press',
      ops: [{ op: 'layerPress', cueId: 1, source: { kind: 'PALETTE', id: 1 }, targets: [{ type: 'fixture', key: 'orbit-sr' }], families: ['COLOUR'] }],
    })
    expect(data.presses).toHaveLength(0)
    expect(data.patches).toHaveLength(0)
  })

  it('through a host, an FX pick is fxOn, taking the auditioned effect off where it sits in another column', async () => {
    const stored = { ...wave('orbit-sr'), uuid: 'fx-1' }
    data.cues.set(1, { ...cue(1, []), adHocFx: [stored] })
    const { sent, host } = timelineHost()
    const probe: { cue: PressCue | null } = { cue: null }
    render(
      <Editor cueId={1} timeline={host}>
        <PressProbe into={probe} />
      </Editor>,
    )

    await act(async () => void (await probe.cue!.pickFx(wave('orbit-sr', 'Pulse'), wave('orbit-sr'))))
    await act(async () => void (await probe.cue!.pickFx(wave('orbit-sl'), null)))

    expect(sent).toEqual([
      { gesture: 'fx', ops: [{ op: 'fxOff', cueId: 1, fxUuid: 'fx-1' }, { op: 'fxOn', cueId: 1, effect: wave('orbit-sr', 'Pulse') }] },
      { gesture: 'fx', ops: [{ op: 'fxOn', cueId: 1, effect: wave('orbit-sl') }] },
    ])
    expect(data.patches).toHaveLength(0)
  })

  it('through a host, a value still pending when an FX is picked lands first as stateSet, never in a PATCH', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    const { sent, host } = timelineHost()
    const probe: { cue: PressCue | null } = { cue: null }
    render(
      <Editor cueId={1} timeline={host}>
        <PressProbe into={probe} />
      </Editor>,
    )
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    expect(sent).toHaveLength(0)

    await act(async () => void (await probe.cue!.pickFx(wave('orbit-sr'), null)))

    expect(sent.map((s) => s.ops.map((op) => op.op))).toEqual([['stateSet'], ['fxOn']])
    await new Promise((resolve) => setTimeout(resolve, 500))
    expect(sent).toHaveLength(2)
    expect(data.patches).toHaveLength(0)
  })

  it('⌘-click adds a cell in another column, and a typed level reaches only the cells selected (programmer-fixes plan D1)', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255'), layerRow('orbit-sl', 'dimmer', '255')])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    fireEvent.click(within(cell(1, 'fixture:orbit-sl', 'colour')).getByRole('button'), { metaKey: true, detail: 1 })
    await typeLevel('80')
    // Orbit SL's dimmer sits in the gap: the level lands on Orbit SR's alone, the colour cell taking none.
    expect(await saved(1)).toEqual([{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '204', sortOrder: 0 }])
  })

  it('keeps every row’s fade and order through an edit', async () => {
    data.cues.set(
      1,
      cue(1, [
        { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'position', value: '100,150', fadeDurationMs: 1500, sortOrder: 3 },
        { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', fadeDurationMs: 800, sortOrder: 1 },
      ]),
    )
    data.cooked.set(1, [
      { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'position', value: '100,150', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' },
      { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' },
    ])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    expect(await saved(1)).toEqual([
      { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'position', value: '100,150', fadeDurationMs: 1500, sortOrder: 3 },
      { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '204', fadeDurationMs: 800, sortOrder: 1 },
    ])
  })

  it('draws a group’s own row on the group’s row and edits it there', async () => {
    data.cues.set(1, cue(1, [{ targetType: 'group', targetKey: 'Front', attribute: 'dimmer', value: '115', sortOrder: 0 }]))
    data.cooked.set(1, [
      { targetType: 'group', targetKey: 'orbit-sr', attribute: 'dimmer', value: '115', sourceTargetType: 'group', sourceTargetKey: 'Front' },
      { targetType: 'group', targetKey: 'orbit-sl', attribute: 'dimmer', value: '115', sourceTargetType: 'group', sourceTargetKey: 'Front' },
    ])
    render(<Editor cueId={1} />)
    expect(cell(1, 'group:Front', 'dimmer')).toHaveAttribute('title', '45%, this cue’s own. No Look sets it. Front’s row.')
    // Its members read it through the group.
    expect(cell(1, 'fixture:orbit-sl', 'dimmer')).toHaveAttribute('title', '45%, this cue’s own. No Look sets it. Front’s row.')

    selectCell(1, 'group:Front', 'dimmer')
    await typeLevel('80')
    // One group row, rewritten — not a row per member.
    expect(await saved(1)).toEqual([{ targetType: 'group', targetKey: 'Front', attribute: 'dimmer', value: '204', sortOrder: 0 }])
  })

  it('draws a group’s reference row per member from the desk’s resolution, named as the group’s (palette-references plan D18)', () => {
    const focus = { paletteId: 7, paletteUuid: 'dsr', name: 'DSR Focus' }
    data.cues.set(1, cue(1, [{
      targetType: 'group', targetKey: 'Front', attribute: 'dimmer', value: 'pal:dsr', sortOrder: 0,
      reference: focus, resolvedByHead: { 'orbit-sr': '51', 'orbit-sl': '102' },
    }]))
    data.cooked.set(1, [
      { targetType: 'group', targetKey: 'orbit-sr', attribute: 'dimmer', value: '51', sourceTargetType: 'group', sourceTargetKey: 'Front', reference: 'dsr' },
      { targetType: 'group', targetKey: 'orbit-sl', attribute: 'dimmer', value: '102', sourceTargetType: 'group', sourceTargetKey: 'Front', reference: 'dsr' },
    ])
    render(<Editor cueId={1} />)
    const group = cell(1, 'group:Front', 'dimmer')
    expect(group).toHaveAttribute('title', 'Own: DSR Focus, Front’s row')
    expect(group.querySelector('[data-reference-pill]')).toHaveTextContent('DSR Focus')
    // Its members read the group's reference through the cook, which names the palette by uuid.
    const member = cell(1, 'fixture:orbit-sl', 'dimmer')
    expect(member).toHaveAttribute('title', 'Own: DSR Focus, Orbit SL’s row')
    expect(member.className).toContain('var(--color-teal-400)')
    expect(member).toHaveTextContent('40%')
  })

  it('draws a group row only the cells its own row can take — not a colour its members hold on their cells', () => {
    rig.fixtures = [makePixelBar('bar-1', 2, [sliderProp('dimmer', 'dimmer', chan(90))], { name: 'Bar 1', groups: ['Bars'] })]
    rig.groups = [{ name: 'Bars', memberCount: 1, capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL', memberKeys: ['bar-1'] }]
    data.cues.set(1, cue(1, [{ targetType: 'group', targetKey: 'Bars', attribute: 'dimmer', value: '115', sortOrder: 0 }]))
    data.cooked.set(1, [
      { targetType: 'group', targetKey: 'bar-1', attribute: 'dimmer', value: '115', sourceTargetType: 'group', sourceTargetKey: 'Bars' },
      layerRow('bar-1.pixel-0', 'rgbColour', '#ff0000'),
    ])
    render(<Editor cueId={1} />)
    expect(cell(1, 'group:Bars', 'dimmer')).toHaveAttribute('title', '45%, this cue’s own. No Look sets it. Bars’s row.')
    // The bar's colour lives on its cells: its own row draws it, the group row draws no cell a
    // commit would land nowhere from.
    expect(cell(1, 'fixture:bar-1', 'colour')).toBeInTheDocument()
    expect(editor(1).querySelector('[data-row-id="group:Bars"] [data-cell="colour"]')).toBeNull()
  })

  it("the save toast's Undo takes back that save's own entry from the history, and ⌘Z is no longer the editor's", async () => {
    const before: CueAttributeAssignment[] = [
      { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', fadeDurationMs: 800, sortOrder: 1 },
    ]
    data.cues.set(1, cue(1, before))
    data.cooked.set(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' }])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    await saved(1)
    await waitFor(() => expect(toasts.last?.undo).toBeDefined())
    fireEvent.keyDown(window, { key: 'Escape' })
    fireEvent.keyDown(window, { key: 'z', metaKey: true })
    expect(history.undo).not.toHaveBeenCalled()
    const request = `h-${history.writes}`
    act(() => toasts.last!.undo!())
    await waitFor(() => expect(history.undo).toHaveBeenCalledWith(1, [request], 'Q1 · values put back'))
    expect(data.patches).toHaveLength(1)
  })

  it("a save's Undo collects its own writes, so a Timeline edit landing mid-save is never its", async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    await saved(1)
    expect(history.tracked).toHaveLength(1)
    expect(history.tracked[0]).toContain('patchProjectCue')
    expect(history.tracked[0]).not.toContain('editCueStackTimeline')
  })

  it('keeps a value typed as the desk stops, and sends it once it is back', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    act(() => saveQueue.setOnline(false))
    await waitFor(() => expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'stopped', count: 1 }), { timeout: 3000 })
    expect(data.patches).toHaveLength(0)
    expect(cell(1, 'fixture:orbit-sr', 'dimmer').textContent).toContain('80')
    setChangeStateSource(async () => 'UNSAVED')
    act(() => saveQueue.setOnline(true))
    expect(await saved(1)).toEqual([{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '204', sortOrder: 0 }])
  })

  it('asks about a value saved and then changed elsewhere, where the desk no longer knows of the save', async () => {
    const row = (value: string) => [{ targetType: 'fixture' as const, targetKey: 'orbit-sr', attribute: 'dimmer', value, sortOrder: 0 }]
    data.cues.set(1, cue(1, row('255')))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    data.hangNext = true
    await typeLevel('80')
    await saved(1)
    setChangeStateSource(async () => 'UNKNOWN')
    data.desk.set(1, cue(1, row('51')))
    act(() => {
      saveQueue.undoNewest()
      saveQueue.setOnline(false)
      saveQueue.setOnline(true)
    })
    await waitFor(() => expect(saveQueue.getSnapshot()).toMatchObject({ phase: 'ask', count: 1 }))
    expect(data.patches).toHaveLength(1)
    await act(async () => saveQueue.discard())
  })

  it.each([
    ['the docked editor', false],
    ['the rig popover', true],
  ])('a pause closes a cell’s editor and opens none, and keeps what was typed in it, in %s', async (_where, hosted) => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    const { sent, host } = timelineHost()
    const at = (paused: boolean) => (
      <Provider store={store}>
        <Editor cueId={1} paused={paused} timeline={hosted ? host : undefined} />
      </Provider>
    )
    const { rerender } = rtlRender(at(false))
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('60')
    // The second within the throttle's window, so it is still to be written as the pause comes.
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Dimmer' }), { target: { value: '80' } })
    rerender(at(true))
    await waitFor(() => expect(screen.queryByRole('spinbutton', { name: 'Dimmer' })).toBeNull())
    const trigger = within(cell(1, 'fixture:orbit-sr', 'dimmer')).getByRole('button')
    expect(trigger).toBeDisabled()
    fireEvent.doubleClick(trigger)
    fireEvent.keyDown(window, { key: 'Enter' })
    fireEvent.keyDown(window, { key: '5' })
    await act(() => Promise.resolve())
    expect(screen.queryByRole('spinbutton', { name: 'Dimmer' })).toBeNull()
    await waitFor(() => expect(cell(1, 'fixture:orbit-sr', 'dimmer').textContent).toContain('80'))
    if (hosted) await waitFor(() => expect(sent).toMatchObject([{ gesture: 'values', ops: [{ op: 'stateSet', value: '204' }] }]), { timeout: 3000 })
    else expect(await saved(1)).toMatchObject([{ targetKey: 'orbit-sr', attribute: 'dimmer', value: '204' }])
    rerender(at(false))
    expect(within(cell(1, 'fixture:orbit-sr', 'dimmer')).getByRole('button')).toBeEnabled()
  })

  it('an undo takes back a value still waiting to be sent', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    render(<Editor cueId={1} />)
    let answer!: () => void
    saveQueue.add<null>({
      send: () => new Promise((resolve) => (answer = () => resolve({ kind: 'saved', answer: null }))),
      onSaved: () => {},
      onRefused: () => {},
      onDropped: () => {},
      undoSaved: async () => {},
      stateOf: async () => 'UNSAVED',
    })
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    await waitFor(() => expect(saveQueue.getSnapshot().count).toBe(2), { timeout: 3000 })
    await act(async () => void saveQueue.undoNewest())
    expect(cell(1, 'fixture:orbit-sr', 'dimmer').textContent).not.toContain('80')
    await act(async () => answer())
    expect(saveQueue.getSnapshot().count).toBe(0)
    expect(data.patches).toHaveLength(0)
  })

  it('through a host, a value the Timeline does not take leaves the cell as the cue has it', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    let refuse!: () => void
    const host: CueTimelineSender = vi.fn(() => new Promise<null>((resolve) => (refuse = () => resolve(null))))
    render(<Editor cueId={1} timeline={host} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    await waitFor(() => expect(host).toHaveBeenCalledTimes(1), { timeout: 3000 })
    const dimmer = () => cell(1, 'fixture:orbit-sr', 'dimmer').textContent
    expect(dimmer()).toContain('80')
    await act(async () => refuse())
    expect(dimmer()).toContain('100')
    expect(dimmer()).not.toContain('80')
  })

  it('spends its Undo when an undo elsewhere in the window may have put the cue back', async () => {
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sortOrder: 0 }]))
    data.cooked.set(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' }])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    await saved(1)
    await waitFor(() => expect(toasts.last?.undo).toBeDefined())
    act(() => {
      for (const fn of history.moved) fn(1)
    })
    history.undo.mockClear()
    act(() => toasts.last!.undo!())
    expect(history.undo).not.toHaveBeenCalled()
  })

  it('takes a group\'s other axis from a member that has a position, not one that takes none of the row', async () => {
    rig.fixtures = [
      makeFixture('jett-1', [sliderProp('fog', 'atmosphere', chan(50))], { name: 'Jett', groups: ['Front'] }),
      orbit('orbit-sr', 1),
    ]
    rig.groups = [{ name: 'Front', memberCount: 2, capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL', memberKeys: ['jett-1', 'orbit-sr'] }]
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [{ ...layerRow('orbit-sr', 'position', '100,150'), targetType: 'group', sourceTargetType: 'group', sourceTargetKey: 'Front' }])
    const probe: { store?: ReturnType<typeof useCueRowStore> } = {}
    function Probe() {
      probe.store = useCueRowStore()
      return null
    }
    render(<Editor cueId={1}><Probe /></Editor>)
    act(() => cueCellWriters(probe.store!, 'group').writePosition('Front', chan(5), chan(6), 40, undefined))
    expect(await saved(1)).toEqual([
      { targetType: 'group', targetKey: 'Front', attribute: 'position', value: '40,150', sortOrder: expect.any(Number) },
    ])
  })

  it('sends no programmer, channel or effect frame over a full editing pass (P2)', async () => {
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sortOrder: 0 }]))
    data.cooked.set(1, [
      { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' },
      layerRow('orbit-sl', 'position', '100,150'),
    ])
    const probe: { writers?: ReturnType<typeof useCellWriters>; plans?: ReturnType<typeof useMarqueeSpreadPlans> } = {}
    function Probe() {
      probe.writers = useCellWriters()
      probe.plans = useMarqueeSpreadPlans({ columns: [{ col: 'dimmer', targets: rig.fixtures as never }], projectId: 1 })
      return null
    }
    render(
      <Editor cueId={1}>
        <EditorContextProvider value={{ kind: 'cue', cueId: 1 }}>
          <Probe />
        </EditorContextProvider>
      </Editor>,
    )
    // Set, through the grid.
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    // Colour and a single-axis position, through the writers the grid writes with.
    act(() => {
      probe.writers!.writeColour('orbit-sr', (rig.fixtures[0] as Fixture).attributes[1] as ColourAttributeDescriptor, 255, 128, 0)
      probe.writers!.writePosition('orbit-sl', chan(15), chan(16), 40, undefined)
    })
    // Spread: the desk resolves with `write: false`, and the literals land in the cue.
    const plan = probe.plans!.plans.find((p): p is IntentSpreadPlan => p.kind === 'intent')!
    expect(plan.write).toBe(false)
    await act(async () => {
      const answer = await plan.send({} as never)
      plan.onAnswer?.(answer as never, {} as never)
    })
    const assignments = await saved(1)
    expect(spread.calls).toHaveLength(1)
    // The position took its tilt from the composed cell (the Look's 150), never the wire.
    expect(assignments).toEqual(
      expect.arrayContaining([
        { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '0', sortOrder: 0 },
        { targetType: 'fixture', targetKey: 'orbit-sl', attribute: 'dimmer', value: '255', sortOrder: expect.any(Number) },
        { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'rgbColour', value: '#FF8000', sortOrder: expect.any(Number) },
        { targetType: 'fixture', targetKey: 'orbit-sl', attribute: 'position', value: '40,150', sortOrder: expect.any(Number) },
      ]),
    )
    // ⌫ and Undo, which is the history's (a REST call, never a frame).
    data.cues.set(1, cue(1, assignments))
    fireEvent.keyDown(window, { key: 'Escape' })
    fireEvent.keyDown(window, { key: 'Backspace' })
    await saved(2)
    await waitFor(() => expect(toasts.last?.undo).toBeDefined())
    act(() => toasts.last!.undo!())
    await waitFor(() => expect(history.undo).toHaveBeenCalledTimes(1))

    const banned = socket.sent.filter((frame) => /^(programmer|channels|fx)\./.test(frame.type ?? '') || frame.type === 'updateChannel')
    expect(banned).toEqual([])
    // And the socket is the one `lightingApi` writes to: a live write does reach it.
    lightingApi.programmer.set('fixture', 'orbit-sr', 'dimmer', '255')
    expect(socket.sent.some((frame) => frame.type?.startsWith('programmer.'))).toBe(true)
  })

  it('a palette pressed on cue cells puts a cue layer on, Blue replaces Red in the stored cue, and a second press takes it off — sending nothing', async () => {
    const colour = (id: number, name: string, hex: string) => ({
      id,
      uuid: `t${id}`,
      name,
      kind: 'value',
      family: 'COLOUR',
      isGeneric: true,
      rows: [{ targetType: 'deferred', targetKey: '', attribute: 'rgbColour', value: hex }],
      requiredEmitters: [],
      fx: null,
    })
    palettes.list = [colour(1, 'Red', '#ff0000'), colour(2, 'Blue', '#0000ff')]
    const RED = { kind: 'PALETTE', id: 1, uuid: 't1', name: 'Red' } as const
    const BLUE = { kind: 'PALETTE', id: 2, uuid: 't2', name: 'Blue' } as const
    // An own level on the head, so its row is in the grid.
    const own: CueAttributeAssignment[] = [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sortOrder: 0 }]
    const layered = (...sources: (typeof RED | typeof BLUE)[]): Cue => ({
      ...cue(1, own),
      layers: sources.map((source, i) => ({ paletteId: source.id, sortOrder: i, enabled: true, targets: [{ type: 'fixture', key: 'orbit-sr' }], attributeMask: 'COLOUR', source })),
    })
    data.cues.set(1, cue(1, own))
    const view = render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'colour')
    fireEvent.keyDown(window, { key: 'Enter' })
    const chip = async (id: number) => (await waitFor(() => document.querySelector(`[data-band-palette="${id}"]`)!)) as HTMLElement
    expect(document.querySelector('[data-palette-band-into]')?.textContent).toBe('Into Q1 · as references')

    data.answers.push({ action: 'applied', cue: layered(RED) })
    fireEvent.click(await chip(1))
    await waitFor(() => expect(data.presses).toHaveLength(1))
    expect(data.presses[0]).toEqual({ changeId: expect.any(String), projectId: 1, cueId: 1, paletteId: 1, targets: [{ type: 'fixture', key: 'orbit-sr' }], families: ['COLOUR'] })

    // The desk replaced Red with Blue on the pressed head; the chip rings where the cue layers it.
    data.answers.push({ action: 'applied', cue: layered(BLUE) })
    fireEvent.click(await chip(2))
    await waitFor(() => expect(data.presses).toHaveLength(2))
    expect(data.presses[1]).toEqual(expect.objectContaining({ paletteId: 2 }))
    data.cues.set(1, layered(BLUE))
    view.rerender(
      <Provider store={store}>
        <Editor cueId={1} />
      </Provider>,
    )
    await waitFor(() => expect((document.querySelector('[data-band-palette="2"]') as HTMLElement).getAttribute('aria-pressed')).toBe('true'))
    expect((document.querySelector('[data-band-palette="1"]') as HTMLElement).getAttribute('aria-pressed')).toBe('false')

    data.answers.push({ action: 'removed', cue: cue(1, own) })
    fireEvent.click(await chip(2))
    await waitFor(() => expect(data.presses).toHaveLength(3))
    expect(data.patches).toHaveLength(0)
    const banned = socket.sent.filter((frame) => /^(programmer|channels|fx)\./.test(frame.type ?? '') || frame.type === 'updateChannel')
    expect(banned).toEqual([])
  })

  it('takes keys only in its own region, and dims the other grid’s selection', async () => {
    const own = (key: string): CueAttributeAssignment => ({ targetType: 'fixture', targetKey: key, attribute: 'dimmer', value: '10', sortOrder: 0 })
    const ownCook = (key: string): CookedRow => ({ targetType: 'fixture', targetKey: key, attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: key })
    data.cues.set(1, cue(1, [own('orbit-sr')]))
    data.cooked.set(1, [ownCook('orbit-sr')])
    data.cues.set(2, cue(2, [own('orbit-sr')]))
    data.cooked.set(2, [ownCook('orbit-sr')])
    // A sheet outside both regions — the cue sheet behind the pane — whose ⌫ must not fire either.
    const sheetClear = vi.fn()
    function Sheet() {
      useSheetKeyboard({
        cellCount: 1,
        permission: { entry: true, clear: true },
        isCellSelected: () => true,
        onEscape: () => {},
        onOpen: () => {},
        onClear: sheetClear,
      })
      return null
    }
    render(
      <>
        <Sheet />
        <Editor cueId={1} />
        <Editor cueId={2} />
      </>,
    )
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    selectCell(2, 'fixture:orbit-sr', 'dimmer')
    // Cue 2 has the keys; cue 1 keeps its selection, drawn dimmed.
    expect(editor(2).querySelector('[data-cue-values-grid]')).toHaveAttribute('data-key-active')
    expect(editor(1).querySelector('[data-cue-values-grid]')).not.toHaveAttribute('data-key-active')
    expect(cell(1, 'fixture:orbit-sr', 'dimmer').className).toContain('after:bg-primary/10')
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(await saved(1)).toEqual([])
    expect(data.patches[0].cueId).toBe(2)
    expect(sheetClear).not.toHaveBeenCalled()

    // A press back in cue 1 hands it the keys.
    fireEvent.pointerDown(editor(1))
    fireEvent.keyDown(window, { key: 'Backspace' })
    await saved(2)
    expect(data.patches[1].cueId).toBe(1)
    expect(sheetClear).not.toHaveBeenCalled()

    // Outside every region, the sheet has its keys back.
    fireEvent.pointerDown(document.body)
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(sheetClear).toHaveBeenCalledTimes(1)
  })

  it('builds a save on the cue as the desk holds it, not the cache', async () => {
    const mine: CueAttributeAssignment = { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sortOrder: 0 }
    const theirs: CueAttributeAssignment = { targetType: 'fixture', targetKey: 'orbit-sl', attribute: 'dimmer', value: '50', sortOrder: 1 }
    data.cues.set(1, cue(1, [mine]))
    data.cooked.set(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' }])
    // Another client added a row; `cueListChanged` does not reach this cache.
    data.desk.set(1, cue(1, [mine, theirs]))
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('80')
    expect(await saved(1)).toEqual([{ ...mine, value: '204' }, theirs])

  })

  it('leaves the last Undo standing when a save fails, and sends the edit again', async () => {
    const before: CueAttributeAssignment = { targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sortOrder: 0 }
    data.cues.set(1, cue(1, [before]))
    data.cooked.set(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' }])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    data.failNext = true
    await typeLevel('80')
    await new Promise((r) => setTimeout(r, 600))
    expect(data.patches).toHaveLength(0)
    expect(toasts.last).toBeNull()
    // ⌘Z has nothing to undo: the refused save set none.
    fireEvent.keyDown(window, { key: 'Escape' })
    fireEvent.keyDown(window, { key: 'z', metaKey: true })
    await new Promise((r) => setTimeout(r, 50))
    expect(data.patches).toHaveLength(0)
    // The next edit carries the refused one with it.
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    await typeLevel('90')
    expect(await saved(1)).toEqual([{ ...before, value: '230' }])
  })

  it('shows a fog machine\'s fog in the Controls column, edits it as an own row, and ⌫ takes it away', async () => {
    rig.fixtures = [makeFixture('jett-1', [sliderProp('fog', 'atmosphere', chan(40), { displayName: 'Fog' }), sliderProp('dimmer', 'dimmer', chan(41))], { name: 'Jett' })]
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'jett-1', attribute: 'fog', value: '255', sortOrder: 0 }]))
    data.cooked.set(1, [
      { targetType: 'fixture', targetKey: 'jett-1', attribute: 'fog', value: '255', sourceTargetType: 'fixture', sourceTargetKey: 'jett-1' },
    ])
    render(<Editor cueId={1} />)
    expect(cell(1, 'fixture:jett-1', 'controls')).toHaveTextContent('Fog 100%')

    selectCell(1, 'fixture:jett-1', 'controls')
    fireEvent.keyDown(window, { key: 'Enter' })
    const field = await screen.findByRole('spinbutton', { name: 'Fog percent' })
    fireEvent.change(field, { target: { value: '50' } })
    fireEvent.keyDown(field, { key: 'Enter' })
    expect(await saved(1)).toEqual([{ targetType: 'fixture', targetKey: 'jett-1', attribute: 'fog', value: '128', sortOrder: 0 }])

    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'jett-1', attribute: 'fog', value: '128', sortOrder: 0 }]))
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(await saved(2)).toEqual([])
  })

  it('a character typed at a Controls cell lands in its one control, and the editor offers FX', async () => {
    rig.fixtures = [makeFixture('jett-1', [sliderProp('fog', 'atmosphere', chan(40), { displayName: 'Fog' }), sliderProp('dimmer', 'dimmer', chan(41))], { name: 'Jett' })]
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'jett-1', attribute: 'fog', value: '255', sortOrder: 0 }]))
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:jett-1', 'controls')
    fireEvent.keyDown(window, { key: '5' })
    const field = await screen.findByRole('spinbutton', { name: 'Fog percent' })
    expect(field).toHaveValue(5)
    expect(document.querySelector('[data-effects-band="BEAM"]')).not.toBeNull()
    fireEvent.keyDown(field, { key: 'Enter' })
    expect(await saved(1)).toEqual([{ targetType: 'fixture', targetKey: 'jett-1', attribute: 'fog', value: '13', sortOrder: 0 }])
  })

  it('fans one control across cue rows', async () => {
    rig.fixtures = ['jett-1', 'jett-2'].map((key, i) => makeFixture(key, [sliderProp('fog', 'atmosphere', chan(40 + i), { displayName: 'Fog' })], { name: key }))
    data.cues.set(1, cue(1, []))
    const probe: { plans?: ReturnType<typeof useMarqueeSpreadPlans> } = {}
    function Probe() {
      probe.plans = useMarqueeSpreadPlans({ columns: [{ col: 'controls', targets: rig.fixtures as never }], projectId: 1 })
      return null
    }
    render(
      <Editor cueId={1}>
        <EditorContextProvider value={{ kind: 'cue', cueId: 1 }}>
          <Probe />
        </EditorContextProvider>
      </Editor>,
    )
    const plan = probe.plans!.plans[0]
    act(() => {
      if (plan.kind === 'raw') plan.apply([10, 200], 'HEADS')
    })
    expect(await saved(1)).toEqual([
      { targetType: 'fixture', targetKey: 'jett-1', attribute: 'fog', value: '10', sortOrder: 0 },
      { targetType: 'fixture', targetKey: 'jett-2', attribute: 'fog', value: '200', sortOrder: expect.any(Number) },
    ])
  })

  it('draws a group\'s Controls cell with every member\'s controls, writes one as the group\'s row, and ⌫ releases them', async () => {
    const macro = settingProp('macro', 'led_macro', chan(51), [
      { name: 'off', level: 0, displayName: 'Off' },
      { name: 'auto', level: 100, displayName: 'Auto' },
    ])
    rig.fixtures = [
      makeFixture('jett-1', [sliderProp('fog', 'atmosphere', chan(50), { displayName: 'Fog' })], { name: 'Jett', groups: ['Haze'] }),
      makeFixture('wash-1', [macro], { name: 'Wash', groups: ['Haze'] }),
    ]
    rig.groups = [{ name: 'Haze', memberCount: 2, capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL', memberKeys: ['jett-1', 'wash-1'] }]
    data.cues.set(1, cue(1, [{ targetType: 'group', targetKey: 'Haze', attribute: 'macro', value: '100', sortOrder: 0 }]))
    data.cooked.set(1, [
      { targetType: 'group', targetKey: 'wash-1', attribute: 'macro', value: '100', sourceTargetType: 'group', sourceTargetKey: 'Haze' },
    ])
    render(<Editor cueId={1} />)
    expect(cell(1, 'group:Haze', 'controls')).toHaveTextContent('macro Auto')

    // The first member has no macro, and the last no fog: each is still one row on the group.
    selectCell(1, 'group:Haze', 'controls')
    fireEvent.keyDown(window, { key: 'Enter' })
    const field = await screen.findByRole('spinbutton', { name: 'Fog percent' })
    expect(document.querySelector('[data-control="fog"] [data-control-takers]')).toHaveTextContent('Only Jett')
    expect(document.querySelector('[data-control="macro"] [data-control-takers]')).toHaveTextContent('Only Wash')
    fireEvent.change(field, { target: { value: '50' } })
    fireEvent.keyDown(field, { key: 'Enter' })
    const both: CueAttributeAssignment[] = [
      { targetType: 'group', targetKey: 'Haze', attribute: 'macro', value: '100', sortOrder: 0 },
      { targetType: 'group', targetKey: 'Haze', attribute: 'fog', value: '128', sortOrder: expect.any(Number) },
    ]
    expect(await saved(1)).toEqual(both)

    data.cues.set(1, cue(1, [{ ...both[0], sortOrder: 0 }, { ...both[1], sortOrder: 1 }]))
    fireEvent.keyDown(window, { key: 'Escape' })
    selectCell(1, 'group:Haze', 'controls')
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(await saved(2)).toEqual([])
  })

  it('names every member a group\'s control row plays on, one that shows it in another column too', async () => {
    rig.fixtures = [
      makeFixture('jett-1', [sliderProp('fog', 'atmosphere', chan(50), { displayName: 'Fog' })], { name: 'Jett', groups: ['Haze'] }),
      makeFixture('rev-1', [sliderProp('fanSpeed', 'other', chan(60), { displayName: 'Fan' })], { name: 'Revolution', groups: ['Haze'] }),
      makeFixture('hazer-1', [sliderProp('fanSpeed', 'speed', chan(70), { displayName: 'Fan' })], { name: 'Hazer', groups: ['Haze'] }),
    ]
    rig.groups = [{ name: 'Haze', memberCount: 3, capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL', memberKeys: ['jett-1', 'rev-1', 'hazer-1'] }]
    data.cues.set(1, cue(1, [{ targetType: 'group', targetKey: 'Haze', attribute: 'fanSpeed', value: '100', sortOrder: 0 }]))
    render(<Editor cueId={1} />)
    selectCell(1, 'group:Haze', 'controls')
    fireEvent.keyDown(window, { key: 'Enter' })
    await screen.findByRole('spinbutton', { name: 'Fan percent' })
    expect(document.querySelector('[data-control="fanSpeed"] [data-control-takers]')).toHaveTextContent('Only Revolution, Hazer')
  })

  it('writes nothing for ⌫ over a cell the cue holds no own row on, and says why', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    fireEvent.keyDown(window, { key: 'Backspace' })
    await new Promise((r) => setTimeout(r, 600))
    expect(data.patches).toHaveLength(0)
    expect(toasts.last).toEqual({ message: 'Nothing of this cue’s own to take off here — Scrim · opaque sets it' })
  })

  it('folds a white component into RGB on a head with no white channel', async () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    const probe: { writers?: ReturnType<typeof useCellWriters> } = {}
    function Probe() {
      probe.writers = useCellWriters()
      return null
    }
    render(
      <Editor cueId={1}>
        <EditorContextProvider value={{ kind: 'cue', cueId: 1 }}>
          <Probe />
        </EditorContextProvider>
      </Editor>,
    )
    act(() => {
      probe.writers!.writeColour('orbit-sr', (rig.fixtures[0] as Fixture).attributes[1] as ColourAttributeDescriptor, 0, 0, 0, 255)
    })
    expect(await saved(1)).toEqual([{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'rgbColour', value: '#FFFFFF', sortOrder: 0 }])
  })

  it('claims an Escape that clears its selection, so the sheet it opens in stays open', () => {
    data.cues.set(1, cue(1, []))
    data.cooked.set(1, [layerRow('orbit-sr', 'dimmer', '255')])
    render(<Editor cueId={1} />)
    selectCell(1, 'fixture:orbit-sr', 'dimmer')
    const first = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })
    act(() => {
      window.dispatchEvent(first)
    })
    expect(first.defaultPrevented).toBe(true)
    // Nothing left to clear: the next Escape is the sheet's.
    const second = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })
    act(() => {
      window.dispatchEvent(second)
    })
    expect(second.defaultPrevented).toBe(false)
  })

  it('locked, claims ⌫ in the editor and asks to unlock — the transport never sees it', async () => {
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sortOrder: 0 }]))
    data.cooked.set(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' }])
    const unlock = vi.fn()
    // The transport's BACK: a bubble listener standing aside from a claimed key, as `useTransportKeys` does.
    const back = vi.fn()
    const transport = (e: KeyboardEvent) => {
      if (!e.defaultPrevented && e.key === 'Backspace') back()
    }
    window.addEventListener('keydown', transport)
    try {
      // A marquee drawn before the show locked (a GO from elsewhere locks it under the operator).
      const { rerender } = render(<Editor cueId={1} onRequestUnlock={unlock} />)
      selectCell(1, 'fixture:orbit-sr', 'dimmer')
      rerender(
        <Provider store={store}>
          <Editor cueId={1} readOnly onRequestUnlock={unlock} />
        </Provider>,
      )
      fireEvent.keyDown(window, { key: 'Backspace' })
      expect(back).not.toHaveBeenCalled()
      fireEvent.click(await screen.findByRole('button', { name: /unlock/i }))
      expect(unlock).toHaveBeenCalledTimes(1)
      expect(data.patches).toHaveLength(0)
    } finally {
      window.removeEventListener('keydown', transport)
    }
  })

  it('reads and writes nothing while read-only', async () => {
    data.cues.set(1, cue(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sortOrder: 0 }]))
    data.cooked.set(1, [{ targetType: 'fixture', targetKey: 'orbit-sr', attribute: 'dimmer', value: '10', sourceTargetType: 'fixture', sourceTargetKey: 'orbit-sr' }])
    render(<Editor cueId={1} readOnly />)
    expect(within(cell(1, 'fixture:orbit-sr', 'dimmer')).getByRole('button')).toBeDisabled()
    fireEvent.pointerDown(editor(1))
    fireEvent.keyDown(window, { key: 'Backspace' })
    await new Promise((r) => setTimeout(r, 500))
    expect(data.patches).toHaveLength(0)
  })
})
