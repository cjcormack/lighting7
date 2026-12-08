// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('sonner', () => ({ toast: { error: vi.fn(), info: vi.fn(), warning: vi.fn(), success: vi.fn() } }))
vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

/** The desk's channels and parks, as the sheet's reads see them. */
const wire = vi.hoisted(() => ({
  values: new Map<string, number>(),
  parked: new Set<string>(),
  connected: true,
  effects: [] as unknown[],
  blind: false,
}))

vi.mock('@/hooks/useAttributeValues', async (importOriginal) => {
  const real = await importOriginal<typeof import('@/hooks/useAttributeValues')>()
  const at = (ref: { universe: number; channelNo: number } | null) => (ref ? (wire.values.get(`${ref.universe}:${ref.channelNo}`) ?? 0) : 0)
  return {
    ...real,
    useChannelValue: at,
    useSliderValue: (p: { channel: { universe: number; channelNo: number } }) => at(p.channel),
    useSettingValue: (p: { channel: { universe: number; channelNo: number }; options: { level: number }[] }) => {
      const level = at(p.channel)
      return { level, option: real.resolveSettingOption(p.options as never, level) }
    },
  }
})
vi.mock('@/hooks/useAttributeParkStatus', () => ({
  useAttributeParkStatus: (p: { name: string }) => ({ isAnyParked: wire.parked.has(p.name) }),
}))
vi.mock('@/hooks/useColourAppearance', () => ({
  useColourAppearance: () => ({ r: 255, g: 138, b: 61, combinedCss: '#ff8a3d', appearanceCss: '#ff8a3d' }),
}))
vi.mock('@/store/status', () => ({ useIsDeskConnected: () => wire.connected }))
vi.mock('@/hooks/useProgrammerBlind', () => ({ useProgrammerBlind: () => wire.blind }))
vi.mock('@/store/programmer', () => ({ useProgrammerRevision: () => 0 }))
vi.mock('@/store/fixtureFx', () => ({
  useActiveFxQuery: () => ({ data: wire.effects }),
  usePauseFxMutation: () => [vi.fn()],
  useResumeFxMutation: () => [vi.fn()],
  useSetFxBypassMutation: () => [vi.fn()],
  useRemoveFxMutation: () => [vi.fn()],
}))
const removeGroupFx = vi.hoisted(() => vi.fn(() => ({ unwrap: () => Promise.resolve() })))
vi.mock('@/store/groups', () => ({
  usePauseGroupFxMutation: () => [vi.fn()],
  useResumeGroupFxMutation: () => [vi.fn()],
  useRemoveGroupFxMutation: () => [removeGroupFx],
}))
vi.mock('@/store/fixtures', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/fixtures')>()),
  useFixtureTypeListQuery: () => ({ data: [] }),
}))
vi.mock('@/hooks/useGelIndex', () => ({ useGelIndex: () => new Map() }))
const sheetColours = vi.hoisted(() => ({ current: new Map<string, string>() }))
vi.mock('@/hooks/useFixtureColourIndex', () => ({ useFixtureColourIndex: () => sheetColours.current }))
vi.mock('./fxLabels', () => ({
  useFxDetail: () => (_effect: unknown, what?: string) => (what === 'seconds' ? '2 s a cycle at 120 BPM' : '¼ · M1'),
  useCueLabel: () => (id: number) => `Q${id}`,
  usePaletteNameByUuid: () => () => undefined,
}))
vi.mock('../surfaces/SurfaceAssignRow', () => ({ SurfaceAssignRow: () => null }))
vi.mock('../fixtures/LocateButton', () => ({
  LocateButton: () => <button type="button">Locate</button>,
  LocateTargetsButton: () => <button type="button">Locate</button>,
}))
vi.mock('../fixtures/FixtureParkButton', () => ({
  FixtureParkButton: () => <button type="button">Park</button>,
  ParkButton: () => <button type="button">Park</button>,
}))
const picker = vi.hoisted(() => ({ props: null as null | Record<string, unknown> }))
vi.mock('../fx/FxPicker', () => ({
  FxPicker: (props: Record<string, unknown>) => {
    picker.props = props
    return <div data-testid="fx-picker" />
  },
}))
vi.mock('../fx/FxEditor', () => ({ FxEditor: () => <div data-testid="fx-editor" /> }))
vi.mock('@/store/projects', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/projects')>()),
  useCurrentProjectQuery: () => ({ data: { id: 7 } }),
}))
/** The desk's notes against fixtures, and the patch uuid the sheet resolves its key to. */
const notesWire = vi.hoisted(() => ({
  notes: [] as unknown[],
  update: vi.fn(() => ({ unwrap: () => Promise.resolve() })),
}))
vi.mock('@/store/patches', () => ({
  usePatchListQuery: (
    _projectId: number,
    options: { selectFromResult: (r: { data: { key: string; uuid: string }[] }) => unknown },
  ) => options.selectFromResult({ data: [{ key: 'spot-3', uuid: 'patch-spot-3' }] }),
}))
vi.mock('@/store/fixtureNotes', () => ({
  useFixtureNotes: () => notesWire.notes,
  useUpdateFixtureNoteMutation: () => [notesWire.update, { isLoading: false }],
}))
/** What the tray's cue button opens: the owner editor the Stage view's *Moves with* opens. */
const ownerEditor = vi.hoisted(() => ({ props: null as null | { projectId: number; entry: { kind: string; id: number } | null; onClose: () => void } }))
vi.mock('../stage/OwnerEditor', () => ({
  OwnerEditor: (props: { projectId: number; entry: { kind: string; id: number } | null; onClose: () => void }) => {
    ownerEditor.props = props
    return props.entry ? <div data-testid="owner-editor">{`${props.entry.kind} ${props.entry.id} in ${props.projectId}`}</div> : null
  },
}))

import { toast } from 'sonner'
import { lightingApi } from '@/api/lightingApi'
import type { RecentValuesState } from '@/api/recentValuesApi'
import { programmerWs } from '@/test/backendMock'
import { chan, makeActiveFx, makeFixture, positionProp, settingProp, sliderProp } from '@/test/fixtureFactories'
import type { ProgrammerEntry, ProvenanceEntry } from '@/api/programmerWsApi'
import type { Fixture } from '@/store/fixtures'
import { resetProgrammerFadeStore, setProgrammerFade } from '@/lib/programmerFade'
import { FixtureSheet } from './FixtureSheet'
import { PhoneSheet, SAFE_BOTTOM_CLASS } from './PhoneSheet'
import { SheetTitle } from '@/components/ui/sheet'

/**
 * The fixture sheet as a host draws it (fixture-fx-sheets plan §5, session 2's tests). Every write
 * is asserted as the frame the desk would receive.
 */

const SPOT: Fixture = makeFixture(
  'spot-3',
  [
    sliderProp('dimmer', 'dimmer', chan(1)),
    sliderProp('pan', 'pan', chan(2), { axis: 'PAN', degMin: 0, degMax: 540 }),
    sliderProp('tilt', 'tilt', chan(3), { axis: 'TILT', degMin: 0, degMax: 270 }),
    settingProp('gobo', 'gobo', chan(4), [
      { name: 'open', level: 0, displayName: 'Open' },
      { name: 'breakup', level: 20, displayName: 'Breakup' },
    ]),
    sliderProp('zoom', 'zoom', chan(5)),
  ],
  { name: 'Spot 3', universe: 0, firstChannel: 1, channelCount: 5, manufacturer: 'Robe', model: 'ColorSpot' },
)

function entry(attribute: string, over: Partial<ProgrammerEntry> = {}): ProgrammerEntry {
  return { targetKey: 'spot-3', attribute, value: '200', owner: 'web', touched: true, owners: ['web'], ...over }
}
function prov(attribute: string, over: Partial<ProvenanceEntry>): ProvenanceEntry {
  return { targetKey: 'spot-3', attribute, source: 'PROGRAMMER', ...over }
}

function hold(entries: ProgrammerEntry[], provenance: ProvenanceEntry[]) {
  programmerWs.push({
    entries: new Map(entries.map((e) => [`${e.targetKey}|${e.attribute}`, e])),
    provenance: new Map(provenance.map((p) => [`${p.targetKey}|${p.attribute}`, p])),
  })
}

const row = (id: string) => document.querySelector(`[data-row="${id}"]`) as HTMLElement

beforeEach(() => {
  sheetColours.current = new Map()
  notesWire.notes = []
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      disconnect() {}
      unobserve() {}
    },
  )
  wire.values = new Map([
    ['0:1', 204],
    ['0:2', 128],
    ['0:3', 64],
  ])
  wire.parked = new Set()
  wire.connected = true
  wire.effects = []
  wire.blind = false
  picker.props = null
  programmerWs.reset()
  resetProgrammerFadeStore()
  localStorage.clear()
  vi.clearAllMocks()
})
afterEach(() => vi.unstubAllGlobals())

describe('FixtureSheet — rows', () => {
  it('groups the rows by family: Intensity, Position, Beam', () => {
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const families = [...document.querySelectorAll('[data-family]')].map((el) => el.getAttribute('data-family'))
    expect(families).toEqual(['INTENSITY', 'POSITION', 'BEAM'])
    expect(within(document.querySelector('[data-family="BEAM"]') as HTMLElement).getByText('gobo')).toBeTruthy()
  })

  it('draws each source kind as a chip and an edge', () => {
    const pulse = makeActiveFx({ id: 7, fxType: 'Pulse', targetKey: 'spot-3', attribute: 'zoom', programmerOwned: false })
    wire.effects = [pulse]
    hold(
      [entry('dimmer')],
      [
        prov('dimmer', {}),
        prov('zoom', { source: 'FX', fxId: 7 }),
        prov('gobo', { source: 'CUE', cueId: 12, layerSource: { kind: 'LOOK', id: 3, name: 'Night' } as never }),
        prov('position', { source: 'PARKED' }),
      ],
    )
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const chip = (id: string) => row(id).querySelector('button[data-source]') as HTMLElement
    expect(row('dimmer').dataset.source).toBe('programmer')
    expect(chip('dimmer').textContent).toBe('Programmer')
    expect(row('dimmer').className).toContain('before:bg-primary')
    expect(chip('zoom').textContent).toBe('Pulse · ¼ · M1')
    expect(row('zoom').className).toContain('before:bg-violet-500')
    expect(chip('gobo').textContent).toBe('Q12 · Night')
    expect(row('gobo').className).toContain('before:bg-sky-500')
    expect(chip('position').textContent).toBe('Parked')
    expect(row('position').className).toContain('before:bg-amber-500')
  })

  it('draws a palette reference as the palette’s chip with the glyph and a teal edge (palette-references plan D18)', () => {
    const reference = { paletteId: 7, paletteUuid: 'dsr', name: 'DSR Focus' }
    hold([entry('dimmer', { reference })], [prov('dimmer', { reference: 'dsr' })])
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const chip = row('dimmer').querySelector('button[data-source]') as HTMLElement
    expect(chip.textContent).toBe('DSR Focus')
    expect(chip).toHaveAttribute('data-reference', 'true')
    expect(chip.querySelector('svg.lucide-palette')).not.toBeNull()
    expect(chip.getAttribute('title')).toBe('Yours: DSR Focus — show what is underneath')
    expect(row('dimmer').className).toContain('before:bg-teal-400')
  })

  it('draws Base for a row nothing asserts', () => {
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect((row('zoom').querySelector('button[data-source]') as HTMLElement).textContent).toBe('Base')
    expect(row('zoom').dataset.source).toBe('base')
  })

  it('marks a row whose value holds a cue effect back with the amber dot', () => {
    wire.effects = [makeActiveFx({ id: 9, targetKey: 'spot-3', attribute: 'dimmer', programmerOwned: false, cueId: 12 })]
    hold([entry('dimmer')], [prov('dimmer', {})])
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect(within(row('dimmer')).getByTestId('held-back-dot')).toBeTruthy()
    expect(row('zoom').querySelector('[data-testid="held-back-dot"]')).toBeNull()
  })
})

describe('FixtureSheet — clearing', () => {
  it('draws × only while the programmer holds the property, and clears it at the programmer fade', () => {
    setProgrammerFade('2000')
    const clearEntry = vi.spyOn(lightingApi.programmer, 'clearEntry')
    hold([entry('dimmer')], [prov('dimmer', {})])
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect(row('zoom').querySelector('[data-row-clear]')).toBeNull()
    const x = within(row('dimmer')).getByRole('button', { name: 'Clear your dimmer' })
    expect(x.getAttribute('title')).toBe('Clear your dimmer — it falls to what is underneath')
    fireEvent.click(x)
    expect(clearEntry).toHaveBeenCalledWith('fixture', 'spot-3', 'dimmer', 2000)
  })

  it("reserves the ×'s height on every name line, so taking a row moves nothing below it", () => {
    hold([entry('dimmer')], [prov('dimmer', {})])
    const { unmount } = render(<FixtureSheet fixture={SPOT} host="popup" />)
    for (const name of ['dimmer', 'zoom']) expect(row(name).firstElementChild!.className).toContain('min-h-[22px]')
    unmount()

    render(<FixtureSheet fixture={SPOT} host="phone" />)
    for (const name of ['dimmer', 'zoom']) expect(row(name).firstElementChild!.className).toContain('min-h-8')
  })

  it('clears the position entry from the Position row', () => {
    const clearEntry = vi.spyOn(lightingApi.programmer, 'clearEntry')
    hold([entry('position', { value: '128,64' })], [prov('position', {})])
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    fireEvent.click(within(row('position')).getByRole('button', { name: 'Clear your position' }))
    expect(clearEntry).toHaveBeenCalledWith('fixture', 'spot-3', 'position', 0)
  })

  it('sends Release as one clearTarget and toasts the reply, naming effects left running', async () => {
    setProgrammerFade('1500')
    const clearTarget = vi.spyOn(lightingApi.programmer, 'clearTarget').mockResolvedValue({
      targetType: 'fixture',
      targetKey: 'spot-3',
      values: 2,
      fx: 1,
      partial: [{ fxId: 4, fxType: 'Pulse', targetKey: 'Front wash', isGroupTarget: true, attribute: 'dimmer' }],
    })
    hold([entry('dimmer'), entry('zoom')], [prov('dimmer', {}), prov('zoom', {})])
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const release = screen.getByRole('button', { name: 'Release 2' })
    await act(async () => {
      fireEvent.click(release)
    })
    expect(clearTarget).toHaveBeenCalledWith('fixture', 'spot-3', 1500)
    expect(toast.success).toHaveBeenCalledWith('Released 2 values and 1 FX on Spot 3')
    expect(toast.warning).toHaveBeenCalledWith(expect.stringContaining('1 FX left running — it drives heads outside this fixture'))
  })
})

describe('FixtureSheet — writes', () => {
  it('commits a typed value on Enter, in the row unit, at the programmer fade', () => {
    setProgrammerFade('2000')
    const set = vi.spyOn(lightingApi.programmer, 'set')
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const field = within(row('dimmer')).getByLabelText('dimmer percent') as HTMLInputElement
    expect(field.value).toBe('80')
    expect(row('dimmer').querySelector('[data-editor-unit]')?.textContent).toBe('%')
    fireEvent.change(field, { target: { value: '5' } })
    fireEvent.change(field, { target: { value: '50' } })
    // Nothing goes out per keystroke: `5` on the way to `50` would be a fade of its own.
    expect(set).not.toHaveBeenCalled()
    fireEvent.keyDown(field, { key: 'Enter' })
    expect(set).toHaveBeenCalledTimes(1)
    expect(set).toHaveBeenCalledWith('fixture', 'spot-3', 'dimmer', '128', 2000, undefined)
  })

  it('writes Position as one setPosition centre-relative — never channels.update', () => {
    const setPosition = vi.spyOn(lightingApi.programmer, 'setPosition')
    const update = vi.fn()
    ;(lightingApi as unknown as { channels: Record<string, unknown> }).channels = {
      update,
      get: (universe: number, channelNo: number) => wire.values.get(`${universe}:${channelNo}`) ?? 0,
    }
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    fireEvent.click(within(row('position')).getByRole('button', { name: 'Open the position editor' }))
    const pan = within(row('position')).getByLabelText('Pan value') as HTMLInputElement
    // The wire's byte 128 reads as the centre of travel (venue-visit plan D3).
    expect(pan.value).toBe('0')
    fireEvent.change(pan, { target: { value: '-20' } })
    fireEvent.keyDown(pan, { key: 'Enter' })
    // -20 is byte 108 on any 0–255 pan; tilt is kept from the wire.
    expect(setPosition).toHaveBeenCalledWith('fixture', 'spot-3', 108, 64, 0, undefined)
    expect(update).not.toHaveBeenCalled()
  })

  it('types centre-relative on a head whose position descriptor sits over annotated axes', () => {
    // The Robe ColorSpot 575's shape: a `position` descriptor beside pan 0–530° and tilt 0–280°.
    const robe = makeFixture(
      'robe-1',
      [
        sliderProp('dimmer', 'dimmer', chan(10)),
        positionProp('position', chan(11), chan(13)),
        sliderProp('pan', 'pan', chan(11), { axis: 'PAN', degMin: 0, degMax: 530 }),
        sliderProp('panFine', 'pan_fine', chan(12)),
        sliderProp('tilt', 'tilt', chan(13), { axis: 'TILT', degMin: 0, degMax: 280 }),
        sliderProp('tiltFine', 'tilt_fine', chan(14)),
      ],
      { name: 'Robe 1', universe: 0, firstChannel: 10, channelCount: 5, manufacturer: 'Robe', model: 'ColorSpot 575' },
    )
    const setPosition = vi.spyOn(lightingApi.programmer, 'setPosition')
    const update = vi.fn()
    ;(lightingApi as unknown as { channels: Record<string, unknown> }).channels = {
      update,
      get: (universe: number, channelNo: number) => wire.values.get(`${universe}:${channelNo}`) ?? 0,
    }
    render(<FixtureSheet fixture={robe} host="popup" />)
    fireEvent.click(within(row('position')).getByRole('button', { name: 'Open the position editor' }))
    const pan = within(row('position')).getByLabelText('Pan value') as HTMLInputElement
    fireEvent.change(pan, { target: { value: '0' } })
    fireEvent.keyDown(pan, { key: 'Enter' })
    // 0 is byte 128, through the descriptor's entry, never the axes.
    expect(setPosition).toHaveBeenCalledWith('fixture', 'robe-1', 128, 0, 0, undefined)
    expect(update).not.toHaveBeenCalled()
  })
})

describe('FixtureSheet — the shape', () => {
  it('pins the FX tray outside the properties scroller', () => {
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const body = document.querySelector('[data-sheet-body]') as HTMLElement
    const tray = document.querySelector('[data-fx-tray]') as HTMLElement
    expect(body.className).toContain('overflow-y-auto')
    expect(body.contains(tray)).toBe(false)
    expect(tray.parentElement).toBe(body.parentElement)
  })

  it("asks before stopping a group's effect from a fixture's tray, which stops it on every member", () => {
    wire.effects = [
      makeActiveFx({ id: 4, fxType: 'Pulse', targetKey: 'Front wash', isGroupTarget: true, attribute: 'dimmer' }),
    ]
    const fixture = { ...SPOT, groups: ['Front wash'] }
    const confirm = vi.fn(() => false)
    vi.stubGlobal('confirm', confirm)
    render(<FixtureSheet fixture={fixture} host="popup" />)
    fireEvent.click(screen.getByRole('button', { name: 'Open the FX' }))
    expect(screen.getByText(/via Front wash/)).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Stop Pulse' }))
    expect(confirm).toHaveBeenCalledWith('Stop Pulse on every fixture in Front wash?')
    expect(removeGroupFx).not.toHaveBeenCalled()
    confirm.mockReturnValue(true)
    fireEvent.click(screen.getByRole('button', { name: 'Stop Pulse' }))
    expect(removeGroupFx).toHaveBeenCalledWith({ id: 4, groupName: 'Front wash' })
  })

  it('opens + Effect as the picker in the tray, on the family of the row open on the sheet', () => {
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    fireEvent.click(screen.getByRole('button', { name: 'Open the position editor' }))
    fireEvent.click(screen.getByRole('button', { name: 'FX' }))
    const tray = document.querySelector('[data-fx-tray]') as HTMLElement
    expect(within(tray).getByTestId('fx-picker')).toBeTruthy()
    expect(picker.props).toMatchObject({ target: { type: 'fixture', fixture: SPOT }, initialFamily: 'POSITION', preferredAttribute: 'position' })
  })

  it("opens a row's effect in the live editor inline, under its row", () => {
    wire.effects = [makeActiveFx({ id: 5, fxType: 'Circle', targetKey: 'spot-3', attribute: 'position' })]
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    fireEvent.click(screen.getByRole('button', { name: /^Circle/ }))
    const tray = document.querySelector('[data-fx-tray]') as HTMLElement
    expect(tray.getAttribute('data-open')).toBe('true')
    expect(within(tray).getByTestId('fx-editor')).toBeTruthy()
  })

  it('marks a programmer effect held · Blind in the tray while blind — the chip and the row — and a cue’s not (D7)', () => {
    wire.blind = true
    wire.effects = [
      makeActiveFx({ id: 5, fxType: 'Circle', targetKey: 'spot-3', attribute: 'position' }),
      makeActiveFx({ id: 9, fxType: 'Pulse', targetKey: 'spot-3', attribute: 'dimmer', programmerOwned: false, cueId: 12 }),
    ]
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    // Folded: the chip's hover says so, and only the programmer's.
    expect(screen.getByTitle('Circle on position · 2 s a cycle at 120 BPM — held · Blind — edit').hasAttribute('data-held-blind')).toBe(true)
    expect(screen.getByTitle('Pulse on dimmer · 2 s a cycle at 120 BPM — the cue’s').hasAttribute('data-held-blind')).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: 'Open the FX' }))
    const circle = document.querySelector('[data-effect-row="5"]') as HTMLElement
    const pulse = document.querySelector('[data-effect-row="9"]') as HTMLElement
    expect(within(circle).getByText('held · Blind')).toBeTruthy()
    expect(within(pulse).queryByText('held · Blind')).toBeNull()
  })

  it("shows a cue's effect read-only in the tray — its cue named, no editor, pause or stop (session 5) — and its cue opens the cue", () => {
    wire.effects = [makeActiveFx({ id: 9, fxType: 'Pulse', targetKey: 'spot-3', attribute: 'dimmer', programmerOwned: false, cueId: 12 })]
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    // Its folded chip opens the tray, where the row names the cue — never the cue itself.
    fireEvent.click(screen.getByTitle('Pulse on dimmer · 2 s a cycle at 120 BPM — the cue’s'))
    expect(document.querySelector('[data-fx-tray]')?.getAttribute('data-open')).toBe('true')
    expect(screen.queryByTestId('owner-editor')).toBeNull()
    const row = document.querySelector('[data-effect-row="9"]') as HTMLElement
    expect(within(row).getByText(/on Q12/)).toBeTruthy()
    expect(within(row).queryByRole('button', { name: /^Pulse/ })).toBeNull()
    expect(within(row).queryByRole('button', { name: 'Pause Pulse' })).toBeNull()
    expect(within(row).queryByRole('button', { name: 'Stop Pulse' })).toBeNull()
    expect(screen.queryByTestId('fx-editor')).toBeNull()
    // Its home opens it: the cue's naming is a button onto that cue's editor, in place.
    expect(screen.queryByTestId('owner-editor')).toBeNull()
    // Named by its visible text (WCAG 2.5.3), so "click on Q12" reaches it.
    fireEvent.click(within(row).getByRole('button', { name: 'on Q12' }))
    expect(screen.getByTestId('owner-editor').textContent).toBe('cue 12 in 7')
    expect(screen.queryByTestId('fx-editor')).toBeNull()
    // Closing it closes only the cue sheet: the tray, and the sheet around it, stay open.
    act(() => ownerEditor.props?.onClose())
    expect(screen.queryByTestId('owner-editor')).toBeNull()
    expect(document.querySelector('[data-fx-tray]')?.getAttribute('data-open')).toBe('true')
    expect(document.querySelector('[data-effect-row="9"]')).not.toBeNull()
  })

  it('carries the fixture’s colour beside its name, and nothing without one (tables-colours plan D8)', () => {
    sheetColours.current = new Map([[SPOT.key, 'red']])
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const mark = document.querySelector<HTMLElement>('[data-sheet-colour]')
    expect(mark?.dataset.sheetColour).toBe('red')
    expect(mark?.className).toContain('fixture-tag-red')
    expect(mark?.querySelector('[data-tag-mark]')).toHaveAttribute('aria-label', 'Colour: Red')
    cleanup()
    sheetColours.current = new Map()
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect(document.querySelector('[data-sheet-colour]')).toBeNull()
  })

  it('has no Edit toggle', () => {
    render(<FixtureSheet fixture={SPOT} host="stage" focus={<div>focus</div>} />)
    expect(screen.queryByRole('button', { name: /^(edit|done)$/i })).toBeNull()
    expect(screen.getByRole('tab', { name: 'Focus' })).toBeTruthy()
  })

  it('draws the card host unscrolled, without the header, with its tray and no Edit toggle', () => {
    render(<FixtureSheet fixture={SPOT} host="card" />)
    expect(document.querySelector('[data-fixture-sheet]')?.getAttribute('data-host')).toBe('card')
    expect(screen.queryByRole('tablist')).toBeNull()
    expect(document.querySelector('[data-scope-line]')).toBeNull()
    expect((document.querySelector('[data-sheet-body]') as HTMLElement).className).not.toContain('overflow-y-auto')
    expect(document.querySelector('[data-fx-tray]')).not.toBeNull()
    expect(row('dimmer')).not.toBeNull()
    expect(screen.queryByRole('button', { name: /^(edit|done)$/i })).toBeNull()
  })

  it('is read-only while the desk is offline', () => {
    wire.connected = false
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect((within(row('dimmer')).getByLabelText('dimmer percent') as HTMLInputElement).disabled).toBe(true)
    expect(row('dimmer').dataset.readOnly).toBe('true')
    expect(screen.getByText('Offline — read-only until the desk is back')).toBeTruthy()
  })

  it('is read-only on a parked row, and live on the others', () => {
    wire.parked = new Set(['zoom'])
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect((within(row('zoom')).getByLabelText('zoom percent') as HTMLInputElement).disabled).toBe(true)
    expect((within(row('dimmer')).getByLabelText('dimmer percent') as HTMLInputElement).disabled).toBe(false)
  })
})

/** Session 6: the phone host (D14, §4) — finger sizes, in the bottom sheet that holds it. */
describe('FixtureSheet — the phone host', () => {
  it('takes finger sizes: a 36px field, a 32px ×, 32px tray chips — and the desk hosts keep theirs', () => {
    hold([entry('dimmer')], [prov('dimmer', {})])
    wire.effects = [makeActiveFx({ id: 5, fxType: 'Circle', targetKey: 'spot-3', attribute: 'position' })]
    const { unmount } = render(<FixtureSheet fixture={SPOT} host="phone" />)
    const field = within(row('dimmer')).getByLabelText('dimmer percent')
    expect(field.className).toContain('h-9')
    // 16px text: below it iOS zooms the page on a field's focus.
    expect(field.className).toContain('text-base')
    expect(within(row('dimmer')).getByRole('button', { name: 'Clear your dimmer' }).className).toContain('size-8')
    expect(screen.getByRole('button', { name: /^Circle/ }).className).toContain('h-8')
    expect(screen.getByRole('button', { name: 'FX' }).className).toContain('h-8')
    unmount()

    render(<FixtureSheet fixture={SPOT} host="stage" />)
    expect(within(row('dimmer')).getByLabelText('dimmer percent').className).toContain('h-7')
    expect(within(row('dimmer')).getByRole('button', { name: 'Clear your dimmer' }).className).not.toContain('size-8')
    expect(screen.getByRole('button', { name: /^Circle/ }).className).toContain('h-6')
  })

  it('keeps the tray outside the scroller, at the foot of the bottom sheet, above the home indicator', () => {
    render(
      <PhoneSheet open onClose={() => {}} form="bottom-sheet" modal={false} description="Spot 3">
        <FixtureSheet fixture={SPOT} host="phone" titleComponent={SheetTitle} />
      </PhoneSheet>,
    )
    const content = document.querySelector('[data-phone-sheet]') as HTMLElement
    const body = content.querySelector('[data-sheet-body]') as HTMLElement
    const tray = content.querySelector('[data-fx-tray]') as HTMLElement
    expect(body.className).toContain('overflow-y-auto')
    expect(body.contains(tray)).toBe(false)
    // The tray is the column's last child, and the column the sheet's foot: nothing lies between
    // the tray and the sheet's bottom edge but the safe-area padding.
    expect(tray.parentElement?.lastElementChild).toBe(tray)
    expect(content.className).toContain(SAFE_BOTTOM_CLASS)
    expect(screen.getByRole('dialog', { name: 'Spot 3' })).toBeTruthy()
    // The grabber sits above the sheet, the peek folding its rows away.
    const grabber = content.querySelector('[data-sheet-grabber]') as HTMLElement
    fireEvent.click(grabber)
    fireEvent.click(grabber)
    expect(content.dataset.height).toBe('peek')
    expect(content.contains(tray)).toBe(true)
  })
})

describe('FixtureSheet — recent values (programmer-fixes plan D20)', () => {
  let desk: RecentValuesState
  let record: ReturnType<typeof vi.spyOn>
  beforeEach(() => {
    desk = { projectId: 1, lists: {} }
    vi.spyOn(lightingApi.recentValues, 'get').mockImplementation(() => desk)
    record = vi.spyOn(lightingApi.recentValues, 'record').mockImplementation(() => {})
  })
  afterEach(() => vi.restoreAllMocks())

  const band = (id: string, key: string) => row(id).querySelector(`[data-recent-values="${key}"]`) as HTMLElement | null

  it('draws a level row’s band only once the row is engaged, one row at a time', () => {
    desk = { projectId: 1, lists: { 'level:dimmer': ['pct:50'], 'level:zoom': ['pct:20'] } }
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect(band('dimmer', 'level:dimmer')).toBeNull()
    fireEvent.pointerDown(row('dimmer'))
    expect(band('dimmer', 'level:dimmer')).not.toBeNull()
    fireEvent.focus(within(row('zoom')).getByLabelText('zoom percent'))
    expect(band('dimmer', 'level:dimmer')).toBeNull()
    expect(band('zoom', 'level:zoom')).not.toBeNull()
  })

  it('keeps the field and the slider it was pressed in when the band appears', () => {
    desk = { projectId: 1, lists: { 'level:dimmer': ['pct:50'] } }
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const field = within(row('dimmer')).getByLabelText('dimmer percent')
    const slider = within(row('dimmer')).getByRole('slider')
    act(() => field.focus())
    expect(band('dimmer', 'level:dimmer')).not.toBeNull()
    expect(field.isConnected).toBe(true)
    expect(document.activeElement).toBe(field)
    expect(within(row('dimmer')).getByRole('slider')).toBe(slider)
  })

  it('records a typed level on Enter, once, and a slider step on its commit', async () => {
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const field = within(row('dimmer')).getByLabelText('dimmer percent')
    fireEvent.change(field, { target: { value: '5' } })
    fireEvent.change(field, { target: { value: '50' } })
    expect(record).not.toHaveBeenCalled()
    fireEvent.keyDown(field, { key: 'Enter' })
    expect(record).toHaveBeenCalledExactlyOnceWith('level:dimmer', 'pct:50')

    fireEvent.keyDown(within(row('zoom')).getByRole('slider'), { key: 'ArrowRight' })
    await act(async () => {})
    expect(record).toHaveBeenCalledTimes(2)
    expect(record).toHaveBeenLastCalledWith('level:zoom', 'pct:0')
  })

  it('a tap on a recent level writes it as a typed value, at the programmer fade', () => {
    setProgrammerFade('2000')
    desk = { projectId: 1, lists: { 'level:dimmer': ['pct:50'] } }
    const set = vi.spyOn(lightingApi.programmer, 'set')
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    fireEvent.pointerDown(row('dimmer'))
    fireEvent.click(within(band('dimmer', 'level:dimmer')!).getByRole('button', { name: 'Recent 50%' }))
    expect(set).toHaveBeenCalledExactlyOnceWith('fixture', 'spot-3', 'dimmer', '128', 2000, undefined)
    expect(record).toHaveBeenCalledExactlyOnceWith('level:dimmer', 'pct:50')
  })

  it('records a typed position as the pair, and draws the band in the open editor', () => {
    desk = { projectId: 1, lists: { position: ['pos:10,-5'] } }
    ;(lightingApi as unknown as { channels: Record<string, unknown> }).channels = {
      update: vi.fn(),
      get: (universe: number, channelNo: number) => wire.values.get(`${universe}:${channelNo}`) ?? 0,
    }
    const setPosition = vi.spyOn(lightingApi.programmer, 'setPosition')
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect(band('position', 'position')).toBeNull()
    fireEvent.click(within(row('position')).getByRole('button', { name: 'Open the position editor' }))
    const pan = within(row('position')).getByLabelText('Pan value')
    fireEvent.change(pan, { target: { value: '-20' } })
    fireEvent.keyDown(pan, { key: 'Enter' })
    // Tilt is the wire's byte 64, centre-relative −64.
    expect(record).toHaveBeenCalledExactlyOnceWith('position', 'pos:-20,-64')

    fireEvent.click(within(band('position', 'position')!).getByRole('button', { name: 'Recent 10, −5' }))
    expect(setPosition).toHaveBeenLastCalledWith('fixture', 'spot-3', 138, 123, expect.any(Number), undefined)
    expect(record).toHaveBeenLastCalledWith('position', 'pos:10,-5')
  })
})

describe('FixtureSheet — notes (phone-views plan D24)', () => {
  const note = (id: number, over: Record<string, unknown> = {}) => ({
    id,
    patchUuid: 'patch-spot-3',
    fixtureLabel: 'Spot 3',
    kind: 'LAMP',
    text: 'flickers',
    createdAt: '2026-12-01T10:00:00Z',
    createdBy: 'Sam',
    resolvedAt: null,
    ...over,
  })

  it('draws no badge for a fixture with no open notes', () => {
    notesWire.notes = [note(1, { resolvedAt: '2026-12-02T10:00:00Z' }), note(2, { patchUuid: 'other' })]
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    expect(document.querySelector('[data-sheet-notes]')).toBeNull()
  })

  it('counts the open notes in the header, and a tick in the popover marks one done', async () => {
    notesWire.notes = [note(1), note(2, { kind: 'FOCUS', text: null }), note(3, { resolvedAt: '2026-12-02T10:00:00Z' })]
    render(<FixtureSheet fixture={SPOT} host="popup" />)
    const badge = screen.getByRole('button', { name: '2 open notes' })
    expect(badge.getAttribute('data-sheet-notes')).toBe('2')
    await act(async () => fireEvent.click(badge))
    const popover = document.querySelector('[data-sheet-notes-popover]') as HTMLElement
    expect(within(popover).getByText('Lamp · flickers')).toBeTruthy()
    fireEvent.click(within(popover).getByRole('button', { name: 'Done: Focus' }))
    expect(notesWire.update).toHaveBeenCalledWith({ id: 2, resolved: true })
  })
})
