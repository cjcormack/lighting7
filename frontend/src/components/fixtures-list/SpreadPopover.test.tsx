// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, renderHook, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { SpreadRequest, SpreadResponse } from '@/store/programmerOps'

/**
 * The programmer's Spread (editor-kit plan D3–D6, D15): the marquee's heads as the request's
 * targets — a group row to its **visible** members, an element row as a cell — with the press's
 * families; the family answered from the column and the Property row from what the heads can take;
 * Over defaulting to Heads and offering Cells with the count; Local sending **no** `write` key; a
 * focused Look layer sending `write: false` and landing the answered literals in the layer's draft
 * — and refusing an intent-shaped answer from an older desk; Output and a focused template layer
 * refusing with the words Set and Clear use; Speed as a raw client walk; Gobo and Prism as no plan.
 */

vi.mock('sonner', () => ({ toast: { error: vi.fn(), info: vi.fn(), warning: vi.fn(), success: vi.fn() } }))
import { toast } from 'sonner'

// The raw arm writes through `useCellWriters`, which reaches `lightingApi` — and the socket opens at import.
vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())
const writers = vi.hoisted(() => ({ writeSlider: vi.fn(), writeColour: vi.fn(), writePosition: vi.fn(), writeSetting: vi.fn(), clearValue: vi.fn() }))
vi.mock('./useCellWriters', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./useCellWriters')>()),
  useCellWriters: () => writers,
}))

const focusedPalette = vi.hoisted(() => ({ current: null as unknown }))
vi.mock('../programmer/FocusedPaletteLayer', () => ({ useFocusedPaletteLayer: () => focusedPalette.current }))
const scopeState = vi.hoisted(() => ({ current: null as null | { kind: 'all' | 'yours' | 'output' } | { kind: 'layer'; layerId: number } }))
vi.mock('../programmer/ProgrammerScope', () => ({ useProgrammerScope: () => scopeState.current }))
const lookStore = vi.hoisted(() => ({
  current: null as null | {
    setValue: (targetKey: string, attribute: string, value: string) => void
    lookName?: string
    draft?: { get: (targetKey: string, attribute: string) => string | undefined }
    serverRows?: Map<string, unknown>
  },
}))
vi.mock('../programmer/LookRowStore', () => ({ useLookRowStore: () => lookStore.current, lookRowKey: (t: string, p: string) => `${t}|${p}` }))
// The desk's mask, distinguishable from the marquee's so the test can see which one a request carries.
const deskMask = vi.hoisted(() => ({ current: ['POSITION'] as string[] | null }))
vi.mock('../../store/selection', () => ({ usePressFamilies: () => deskMask.current }))
vi.mock('../../store/palettes', () => ({ usePaletteListQuery: () => ({ data: [] }) }))
// Store-bound; the endpoint picker is not under test here.
vi.mock('../editor/ColourEditor', () => ({ ColourEditor: () => <div data-testid="colour-endpoint" /> }))

let pending: { resolve: (value: SpreadResponse) => void }[] = []
const spread = vi.fn((_request: SpreadRequest) => ({
  unwrap: () =>
    new Promise<SpreadResponse>((resolve) => {
      pending.push({ resolve })
    }),
}))
vi.mock('../../store/programmerOps', () => ({ useSpreadMutation: () => [spread] }))
vi.mock('../../lib/programmerFade', () => ({ getProgrammerFadeMs: () => 0 }))

import { SpreadPopover, isIntentString, spreadColumnsForTargets, useMarqueeSpreadPlans, type SpreadColumn } from './SpreadPopover'
import { buildRows, expandSelectionToTargets, spreadTargetsFor, wholeGroupOf, type Row } from './rowModel'
import { chan, colourProp, groupSummary, makeFixture, makePixelBar, positionProp, settingProp, sliderProp } from '@/test/fixtureFactories'
import type { RawSpreadPlan } from '../editor/SpreadPanel'
import { resetSpreadOverStore } from '@/lib/spreadOver'
import { resetSpreadFanStore } from '@/lib/spreadFan'

const rgb = (n: number) => colourProp('rgbColour', chan(n), chan(n + 1), chan(n + 2))
const rgbw = (n: number) => colourProp('rgbColour', chan(n), chan(n + 1), chan(n + 2), { whiteChannel: chan(n + 3) })
/** Two pars in a group (one RGBW), a lone mover with zoom and speed, and a two-cell bar. */
const FIXTURES = [
  makeFixture('par-1', [sliderProp('dimmer', 'dimmer', chan(10)), rgb(11)], { groups: ['Front wash'] }),
  makeFixture('par-2', [sliderProp('dimmer', 'dimmer', chan(20)), rgbw(21), sliderProp('strobe', 'strobe', chan(25))], { groups: ['Front wash'] }),
  makeFixture('mover', [sliderProp('dimmer', 'dimmer', chan(30)), sliderProp('zoom', 'zoom', chan(31)), sliderProp('speed', 'speed', chan(32)), sliderProp('gobo', 'gobo', chan(33))]),
  makePixelBar('bar', 2, [sliderProp('dimmer', 'dimmer', chan(40)), sliderProp('speed', 'speed', chan(41))]),
]

function rowsOf(textFilter = '', expandedFixtures = new Set<string>()): Row[] {
  return buildRows({
    fixtures: FIXTURES,
    groups: [{ name: 'Front wash', memberCount: 2, capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL' }],
    expandedGroups: new Set(['Front wash']),
    expandedFixtures,
    textFilter,
  })
}

function column(col: SpreadColumn['col'], rowIds: string[], rows = rowsOf()): SpreadColumn {
  return { col, targets: expandSelectionToTargets(rows, new Set(rowIds)) }
}

const draw = (columns: SpreadColumn[], props: Partial<React.ComponentProps<typeof SpreadPopover>> = {}) =>
  render(<SpreadPopover columns={columns} projectId={6} desk {...props} />)
const open = () => fireEvent.click(screen.getByRole('button', { name: 'Fan' }))
const apply = () => fireEvent.click(screen.getByRole('button', { name: 'Apply' }))
const lastRequest = () => spread.mock.calls.at(-1)![0]
const radio = (group: string, name: string | RegExp) => within(screen.getByRole('radiogroup', { name: group })).getByRole('radio', { name })
async function answer(value: SpreadResponse) {
  await act(async () => {
    pending.at(-1)?.resolve(value)
    await Promise.resolve()
  })
}

beforeEach(() => {
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      disconnect() {}
      unobserve() {}
    },
  )
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: false,
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
    addListener: () => {},
    removeListener: () => {},
    onchange: null,
    dispatchEvent: () => false,
  }))
  pending = []
})

afterEach(() => {
  resetSpreadOverStore()
  resetSpreadFanStore()
  window.sessionStorage.clear()
  cleanup()
  vi.clearAllMocks()
  vi.unstubAllGlobals()
  focusedPalette.current = null
  scopeState.current = null
  lookStore.current = null
})

describe('the targets (D4)', () => {
  it('a group row lands on its visible members, and an element row lands as a cell — never folded onto its fixture', () => {
    // Filter to par-2: the group row survives with one visible member, and that is all it spreads to.
    const filtered = rowsOf('par-2')
    expect(spreadTargetsFor(filtered, new Set(['group:Front wash']))).toEqual([{ type: 'fixture', key: 'par-2' }])
    const rows = rowsOf('', new Set(['bar']))
    expect(spreadTargetsFor(rows, new Set(['group:Front wash', 'element:fixture:bar:bar.pixel-1']))).toEqual([
      { type: 'fixture', key: 'par-1' },
      { type: 'fixture', key: 'par-2' },
      { type: 'fixture', key: 'bar.pixel-1' },
    ])
    // A cell under its selected parent is the parent's, once.
    expect(spreadTargetsFor(rows, new Set(['fixture:bar', 'element:fixture:bar:bar.pixel-1']))).toEqual([{ type: 'fixture', key: 'bar' }])
  })

  it('sends the marquee’s heads and the press’s families, with the family answered from the column and no `write` key for Local', () => {
    draw([column('dimmer', ['group:Front wash', 'fixture:mover'])])
    open()
    expect(radio('Family', 'Intensity')).toHaveAttribute('aria-checked', 'true')
    // The heads can take Colour too, but the marquee is Dimmer: offered, not pressable.
    expect(radio('Family', 'Colour')).toBeDisabled()
    apply()
    expect(spread).toHaveBeenCalledTimes(1)
    expect(lastRequest()).toEqual({
      projectId: 6,
      targets: [
        { type: 'fixture', key: 'par-1' },
        { type: 'fixture', key: 'par-2' },
        { type: 'fixture', key: 'mover' },
      ],
      // The press pair's mask — the desk's while following — not the marquee's.
      families: ['POSITION'],
      attribute: 'dimmer',
      from: 'pct:0',
      to: 'pct:100',
      curve: 'LINE',
      order: 'NORMAL',
      runs: 1,
      over: 'HEADS',
      seed: 0,
      fadeMs: 0,
    })
    expect('write' in lastRequest()).toBe(false)
  })

  it('names one whole group as the group, so the desk spreads it in its member order (venue-visit plan S7)', () => {
    const ordered = (textFilter = '') =>
      buildRows({
        fixtures: FIXTURES,
        groups: [{ ...groupSummary('Front wash', 2), memberKeys: ['par-2', 'par-1'] }],
        expandedGroups: new Set(['Front wash']),
        textFilter,
      })
    const rows = ordered()
    expect(wholeGroupOf(rows, new Set(['group:Front wash']))).toBe('Front wash')
    // A filter hiding a member, or anything beside the group row, spreads over the heads instead.
    expect(wholeGroupOf(ordered('par-2'), new Set(['group:Front wash']))).toBeUndefined()
    expect(wholeGroupOf(rows, new Set(['group:Front wash', 'fixture:mover']))).toBeUndefined()

    const ids = ['group:Front wash']
    draw([{ col: 'dimmer', targets: expandSelectionToTargets(rows, new Set(ids)), group: wholeGroupOf(rows, new Set(ids)) }])
    open()
    apply()
    expect(lastRequest().targets).toEqual([{ type: 'group', key: 'Front wash' }])
  })

  it('sends the marquee’s own families on a surface that does not bridge — the two plain lists', () => {
    draw([column('dimmer', ['group:Front wash'])], { desk: false })
    open()
    apply()
    expect(lastRequest()).toMatchObject({ families: ['INTENSITY'] })
  })

  it('offers the Attribute row from what the heads can take: Level · Strobe over a Dimmer marquee whose heads include a strobe', () => {
    draw([column('dimmer', ['group:Front wash'])])
    open()
    const attributes = within(screen.getByRole('radiogroup', { name: 'Attribute' })).getAllByRole('radio')
    expect(attributes.map((r) => r.textContent)).toEqual(['Level', 'Strobe'])
    fireEvent.click(radio('Attribute', 'Strobe'))
    apply()
    expect(lastRequest()).toMatchObject({ attribute: 'strobe' })
  })

  it('offers both families live when the marquee spans two, with the first column’s answered', () => {
    draw([column('dimmer', ['group:Front wash']), column('colour', ['group:Front wash'])])
    open()
    expect(radio('Family', 'Intensity')).toHaveAttribute('aria-checked', 'true')
    expect(radio('Family', 'Colour')).toBeEnabled()
    fireEvent.click(radio('Family', 'Colour'))
    // The Colour family over an RGB and an RGBW head: Colour · White.
    expect(within(screen.getByRole('radiogroup', { name: 'Attribute' })).getAllByRole('radio').map((r) => r.textContent)).toEqual(['Colour', 'White'])
    apply()
    expect(lastRequest()).toMatchObject({ attribute: 'rgbColour', families: ['POSITION'] })
  })

  it('Over defaults to Heads, and offers Elements with the count where a selected fixture has cells', () => {
    const { unmount } = draw([column('dimmer', ['group:Front wash'])])
    open()
    expect(radio('Over', 'Heads')).toHaveAttribute('aria-checked', 'true')
    // Pressable with nothing to split: the desk spreads it as Heads.
    expect(radio('Over', /^Elements/)).toBeEnabled()
    expect(radio('Over', /^Elements/)).toHaveTextContent(/^Elements$/)
    unmount()
    draw([column('dimmer', ['group:Front wash', 'fixture:bar'])])
    open()
    const cells = radio('Over', /^Elements/)
    expect(cells).toBeEnabled()
    // The bar's two cells, and each par as one.
    expect(cells).toHaveTextContent('Elements4')
    fireEvent.click(cells)
    apply()
    expect(lastRequest()).toMatchObject({ over: 'CELLS' })
  })
})

describe('the scope arm (D6)', () => {
  it('a focused Look layer sends write: false and lands the answered literals through setValue, in the layer’s grammar', async () => {
    const setValue = vi.fn()
    scopeState.current = { kind: 'layer', layerId: 3 }
    lookStore.current = { setValue, lookName: 'Warm Wash' }
    draw([column('dimmer', ['group:Front wash'])], { scopeLabel: 'Warm Wash' })
    open()
    expect(screen.getByText(/into Warm Wash · 2 heads/)).toBeInTheDocument()
    expect(screen.getByText(/written to the layer’s draft/)).toBeInTheDocument()
    apply()
    expect(lastRequest()).toMatchObject({ write: false })
    await answer({
      written: [
        { target: { type: 'fixture', key: 'par-1' }, attribute: 'dimmer', value: '0' },
        { target: { type: 'fixture', key: 'par-2' }, attribute: 'dimmer', value: '255' },
      ],
    })
    expect(setValue).toHaveBeenCalledTimes(2)
    expect(setValue).toHaveBeenNthCalledWith(1, 'par-1', 'dimmer', '0')
    expect(setValue).toHaveBeenNthCalledWith(2, 'par-2', 'dimmer', '255')
    expect(toast.error).not.toHaveBeenCalled()
  })

  it('a fan in a focused Look layer starts from the layer’s own positions, and says so (venue-visit plan S12)', async () => {
    const spots = [
      makeFixture('spot-1', [positionProp('position', chan(50), chan(51))]),
      makeFixture('spot-2', [positionProp('position', chan(60), chan(61))]),
    ]
    const rows = buildRows({ fixtures: spots, groups: [], expandedGroups: new Set(), expandedFixtures: new Set(), textFilter: '' })
    scopeState.current = { kind: 'layer', layerId: 3 }
    lookStore.current = {
      setValue: vi.fn(),
      lookName: 'Warm Wash',
      draft: { get: (key, attribute) => (key === 'spot-1' && attribute === 'position' ? '100,90' : undefined) },
      serverRows: new Map(),
    }
    draw([{ col: 'position', targets: expandSelectionToTargets(rows, new Set(['fixture:spot-1', 'fixture:spot-2'])) }], { scopeLabel: 'Warm Wash' })
    open()
    fireEvent.click(radio('Fan mode', 'About each position'))
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Pan amount' }), { target: { value: '10' } })
    apply()
    expect(lastRequest()).toMatchObject({
      mode: 'ABOUT',
      write: false,
      fan: { pan: 10 },
      base: [{ target: { type: 'fixture', key: 'spot-1' }, value: '100,90' }],
    })
    expect(lastRequest()).not.toHaveProperty('from')
  })

  it('refuses an intent-shaped answer from an older desk rather than landing it in a Look row', async () => {
    const setValue = vi.fn()
    scopeState.current = { kind: 'layer', layerId: 3 }
    lookStore.current = { setValue, lookName: 'Warm Wash' }
    draw([column('dimmer', ['group:Front wash'])])
    open()
    apply()
    await answer({
      written: [
        { target: { type: 'fixture', key: 'par-1' }, attribute: 'dimmer', value: '0' },
        { target: { type: 'fixture', key: 'par-2' }, attribute: 'dimmer', value: 'pct:100' },
      ],
    })
    expect(setValue).not.toHaveBeenCalled()
    expect(toast.error).toHaveBeenCalledWith(expect.stringMatching(/pct:100.*update lighting7/), expect.objectContaining({ id: expect.any(String) }))
    // A colour intent parses as a colour through the literal parser (it splits on `;` and tests
    // the head), so the guard is by shape: the exact string an older desk answered is refused.
    vi.clearAllMocks()
    open()
    apply()
    await answer({ written: [{ target: { type: 'fixture', key: 'par-1' }, attribute: 'rgbColour', value: '#FF0000;policy=extract' }] })
    expect(setValue).not.toHaveBeenCalled()
    expect(toast.error).toHaveBeenCalledWith(expect.stringMatching(/#FF0000;policy=extract/), expect.anything())
  })

  it('tells an intent string from a literal by shape', () => {
    for (const intent of ['pct:50', 'pos:-12,30', 'deg:240,135', 'dmx:40', 'pal:0b2a4c6e-1111-2222-3333-444455556666', '#FF0000;policy=extract', '#ff0000;policy=rgbonly']) {
      expect(isIntentString(intent)).toBe(true)
    }
    for (const literal of ['0', '128', '255', '#ff0000', '#bb4400;w68', '#0044bb;w68;a10;uv200', '128,64']) {
      expect(isIntentString(literal)).toBe(false)
    }
  })

  it('refuses in Output scope — a read of the cook — with the reason Set and Clear give', () => {
    scopeState.current = { kind: 'output' }
    draw([column('dimmer', ['group:Front wash'])])
    const button = screen.getByRole('button', { name: 'Fan' })
    expect(button).toBeDisabled()
    expect(button).toHaveAttribute('title', expect.stringContaining('read of the cook'))
  })

  it('refuses onto a focused palette layer, and says why', () => {
    focusedPalette.current = { layerId: 7, paletteId: 4, kind: 'fx' }
    draw([column('dimmer', ['group:Front wash'])])
    const button = screen.getByRole('button', { name: 'Fan' })
    expect(button).toBeDisabled()
    expect(button).toHaveAttribute('title', expect.stringContaining('switch to All'))
  })
})

describe('the plan kinds', () => {
  it('Speed builds a raw plan walked here, applied in visible order through the cell writers (D15)', () => {
    draw([column('speed', ['fixture:mover', 'fixture:bar'])])
    open()
    expect(screen.queryByRole('radiogroup', { name: 'Family' })).toBeNull()
    expect(screen.getByRole('spinbutton', { name: 'From, 0–255' })).toBeInTheDocument()
    fireEvent.change(screen.getByRole('spinbutton', { name: 'To, 0–255' }), { target: { value: '100' } })
    apply()
    expect(spread).not.toHaveBeenCalled()
    expect(writers.writeSlider).toHaveBeenCalledTimes(2)
    expect(writers.writeSlider).toHaveBeenNthCalledWith(1, 'mover', 'speed', { universe: 0, channelNo: 32 }, 0)
    expect(writers.writeSlider).toHaveBeenNthCalledWith(2, 'bar', 'speed', { universe: 0, channelNo: 41 }, 100)
  })

  describe('the Controls column', () => {
    const fog = (n: number) => sliderProp('fog', 'atmosphere', chan(n), { displayName: 'Fog' })
    const macro = (n: number) =>
      settingProp('macro', 'led_macro', chan(n), [
        { name: 'off', level: 0, displayName: 'Off' },
        { name: 'auto', level: 100, displayName: 'Auto' },
      ])
    const JETT_1 = makeFixture('jett-1', [fog(60)])
    const JETT_2 = makeFixture('jett-2', [fog(70)])
    const WASH_1 = makeFixture('wash-1', [fog(80), macro(81)])
    const WASH_2 = makeFixture('wash-2', [macro(91)])
    const controls = (...targets: SpreadColumn['targets']): SpreadColumn => ({ col: 'controls', targets })

    it('one shared control: names it, and spreads it as raw bytes', () => {
      draw([controls(JETT_1, JETT_2)])
      open()
      expect(screen.queryByRole('combobox', { name: 'Column to fan' })).toBeNull()
      expect(document.querySelector('[data-spread-panel]')).toHaveTextContent('Fog marquee')
      fireEvent.change(screen.getByRole('spinbutton', { name: 'To, 0–255' }), { target: { value: '100' } })
      apply()
      expect(spread).not.toHaveBeenCalled()
      expect(writers.writeSlider.mock.calls).toEqual([
        ['jett-1', 'fog', { universe: 0, channelNo: 60 }, 0],
        ['jett-2', 'fog', { universe: 0, channelNo: 70 }, 100],
      ])
    })

    it('several: asks which, and skips the heads without the one chosen', () => {
      const { result } = renderHook(() => useMarqueeSpreadPlans({ columns: [controls(JETT_1, WASH_1, WASH_2)], projectId: 6 }))
      const plans = result.current.plans.filter((p): p is RawSpreadPlan => p.kind === 'raw')
      expect(plans.map((p) => [p.col, p.label, p.count])).toEqual([
        ['control:fog', 'Fog', 2],
        ['control:macro', 'macro', 2],
      ])
      draw([controls(JETT_1, WASH_1, WASH_2)])
      open()
      expect(screen.getByRole('combobox', { name: 'Column to fan' })).toBeInTheDocument()
      plans[1].apply([0, 100], 'HEADS')
      const written = [...writers.writeSlider.mock.calls, ...writers.writeSetting.mock.calls]
      expect(written.map((call) => [call[0], call[1], call.at(-1)])).toEqual([
        ['wash-1', 'macro', 0],
        ['wash-2', 'macro', 100],
      ])
    })

    it('none held by two heads: no plan', () => {
      draw([controls(JETT_1, WASH_2)])
      expect(screen.getByRole('button', { name: 'Fan' })).toBeDisabled()
    })
  })

  it('Gobo and Prism build no plan, and the button says which columns can', () => {
    draw([column('gobo', ['fixture:mover'])])
    const button = screen.getByRole('button', { name: 'Fan' })
    expect(button).toBeDisabled()
    expect(button).toHaveAttribute('title', expect.stringContaining('in a column it can drive'))
    expect(button).not.toHaveAttribute('title', expect.stringContaining('Select cells'))
  })

  it('is disabled with nothing selected, and says so', () => {
    draw([])
    const button = screen.getByRole('button', { name: 'Fan' })
    expect(button).toBeDisabled()
    expect(button).toHaveAttribute('title', expect.stringContaining('Select cells'))
  })

  it('the plain lists’ row arm offers every spreadable column over the whole selection', () => {
    const targets = expandSelectionToTargets(rowsOf(), new Set(['group:Front wash']))
    expect(spreadColumnsForTargets(targets).map((c) => c.col)).toEqual(['dimmer', 'colour', 'position', 'zoom', 'focus', 'iris', 'strobe', 'speed', 'controls'])
  })

  it('a Dimmer + Speed marquee draws a chooser between the desk-resolved plan and the raw one', () => {
    draw([column('dimmer', ['fixture:mover']), column('speed', ['fixture:mover', 'fixture:bar'])])
    open()
    expect(screen.getByRole('combobox', { name: 'Column to fan' })).toBeInTheDocument()
  })
})

describe('the seed', () => {
  it('opens on Colour with From set to the colour editor’s RGB, and asks the host to drop it', () => {
    const onSeedConsumed = vi.fn()
    draw([column('colour', ['group:Front wash'])], { seed: { from: { r: 255, g: 0, b: 7 }, key: 1 }, onSeedConsumed })
    expect(onSeedConsumed).toHaveBeenCalledTimes(1)
    expect(document.querySelector('[data-spread-panel]')).not.toBeNull()
    expect(radio('Family', 'Colour')).toHaveAttribute('aria-checked', 'true')
    apply()
    expect(lastRequest()).toMatchObject({ attribute: 'rgbColour', from: '#FF0007;policy=extract', to: '#2456FF;policy=extract' })
  })
})
