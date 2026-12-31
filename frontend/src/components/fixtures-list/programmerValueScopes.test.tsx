// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { ProgrammerScope } from '../programmer/ProgrammerScope'

/**
 * *All* and *Yours* as they read the programmer's own frames: the real `createProgrammerApi` over a
 * fake socket, so a cell is judged on what the desk sends and on the local echo.
 */
const wire = await vi.hoisted(async () => {
  const { fakeWsConnection } = await import('@/test/fakeWsConnection')
  const { createProgrammerApi } = await import('@/api/programmerWsApi')
  const socket = fakeWsConnection()
  return { frame: socket.frame, programmer: createProgrammerApi(socket.conn) }
})
vi.mock('@/api/lightingApi', async () => {
  const base = (await import('@/test/backendMock')).lightingApiMock().lightingApi as Record<string, unknown>
  return { lightingApi: new Proxy(base, { get: (target, prop: string) => (prop === 'programmer' ? wire.programmer : target[prop]) }) }
})
const view = vi.hoisted(() => ({ scope: null as ProgrammerScope | null }))
vi.mock('../programmer/ProgrammerScope', () => ({ useProgrammerScope: () => view.scope }))
vi.mock('../programmer/FocusedPaletteLayer', () => ({ useFocusedPaletteLayer: () => null }))

import type { ProgrammerEntry } from '@/api/programmerWsApi'
import type { LayerValue } from '@/api/cuesApi'
import { chan, colourProp, makeFixture, makePixelBar, sliderProp } from '@/test/fixtureFactories'
import { cellSourceTitle } from './ownership'
import { buildRows } from './rowModel'
import type { CellState } from './scopedCellValue'
import { buildRowCells } from './useRowValues'
import { useScopedRowValues } from './useScopedRowValues'
import type { ColumnKey } from './columns'

const FIXTURES = [
  makeFixture('spot-1', [sliderProp('dimmer', 'dimmer', chan(1))], { name: 'Spot 1', groups: ['Front'] }),
  makeFixture('spot-2', [sliderProp('dimmer', 'dimmer', chan(2))], { name: 'Spot 2', groups: ['Front'] }),
  makePixelBar('bar', 2, [], { name: 'Bar' }),
  makeFixture('hex', [colourProp('rgbColour', chan(20), chan(21), chan(22))], { name: 'Hex' }),
]
const GROUP = { name: 'Front', memberCount: 2, capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL', memberKeys: ['spot-1', 'spot-2'] }

const under = (name: string, value: string, layerId = 4, kind: 'LOOK' | 'PALETTE' = 'LOOK'): LayerValue => ({
  layerId,
  layerSource: { kind, id: layerId, uuid: `u${layerId}`, name },
  value,
})
const own = (targetKey: string, attribute: string, value: string, layer?: LayerValue): ProgrammerEntry => ({
  targetKey, attribute, value, owner: 'web', touched: true, owners: layer ? ['web', 'layers'] : ['web'], layer,
})
const fromLayer = (targetKey: string, attribute: string, layer: LayerValue): ProgrammerEntry => ({
  targetKey, attribute, value: layer.value, owner: 'layers', touched: false, owners: ['layers'], layer,
})
const state = (entries: ProgrammerEntry[], blind = false) =>
  act(() => wire.frame({ type: 'programmer.state', blind, entries, channels: [] }))

/** One cell of the row whose id is [rowId], in the scope set, live over the frames. */
function draw(rowId: string, col: ColumnKey) {
  const rows = buildRows({
    fixtures: FIXTURES,
    groups: [GROUP] as unknown as Parameters<typeof buildRows>[0]['groups'],
    expandedGroups: new Set(['Front']),
    expandedFixtures: new Set(['bar']),
    textFilter: '',
  } as Parameters<typeof buildRows>[0])
  const row = rows.find((r) => r.id === rowId)
  if (!row) throw new Error(`no row ${rowId} in ${rows.map((r) => r.id).join(', ')}`)
  const cells = buildRowCells(row, [col])
  const { result, rerender } = renderHook(() => useScopedRowValues(cells, {}))
  return { cell: () => result.current[col] as CellState, rerender }
}
const titleOf = (cell: CellState) => cellSourceTitle(cell.source, { value: cell.value, own: 'Yours' })

beforeEach(() => {
  view.scope = { kind: 'all' }
  state([])
})

describe('All', () => {
  it('draws a Look’s value, an own value and an own value over a Look, all editable', () => {
    const { cell } = draw('group:Front', 'dimmer')
    expect(cell()).toEqual({ value: undefined, editable: true })

    state([fromLayer('spot-1', 'dimmer', under('Whole Stage', '191')), fromLayer('spot-2', 'dimmer', under('Whole Stage', '191'))])
    expect(cell()).toMatchObject({ value: { min: 191, max: 191 }, editable: true, source: { kind: 'layer', name: 'Whole Stage' } })

    state([own('spot-1', 'dimmer', '140', under('Whole Stage', '191')), own('spot-2', 'dimmer', '140', under('Whole Stage', '191'))])
    expect(cell()).toMatchObject({ value: { min: 140, max: 140 }, source: { kind: 'own', covers: { name: 'Whole Stage', value: { min: 191 } } } })
    expect(titleOf(cell())).toBe('55% here. Whole Stage has 75%.')

    state([own('spot-1', 'dimmer', '140'), own('spot-2', 'dimmer', '140')])
    expect(titleOf(cell())).toBe('55%, your own. No Look sets it.')
  })

  it('says a group mixes own values and a Look’s, and what the own ones cover', () => {
    state([own('spot-1', 'dimmer', '140', under('Whole Stage', '191')), fromLayer('spot-2', 'dimmer', under('Whole Stage', '191'))])
    const { cell } = draw('group:Front', 'dimmer')
    expect(cell().source).toMatchObject({ kind: 'mixed', covers: { name: 'Whole Stage' } })
  })

  it('reads a cell of a head over a Look', () => {
    state([own('bar.pixel-0', 'rgbColour', '#ff0000', under('Warm', '#0000ff'))])
    const { cell } = draw('element:fixture:bar:bar.pixel-0', 'colour')
    expect(titleOf(cell())).toBe('255,0,0 here. Warm has 0,0,255.')
  })

  it('names a palette layer as it does a Look', () => {
    state([fromLayer('hex', 'rgbColour', under('Amber', '#ffbf00', 6, 'PALETTE'))])
    const { cell } = draw('fixture:hex', 'colour')
    expect(cell().source).toEqual({ kind: 'layer', name: 'Amber' })
  })

  it('takes the value and name underneath as they change, and shows the Look’s when the own value goes', () => {
    state([own('hex', 'rgbColour', '#ff0000', under('Warm', '#0000ff'))])
    const { cell } = draw('fixture:hex', 'colour')
    state([own('hex', 'rgbColour', '#ff0000', under('Warmer', '#00ff00'))])
    expect(titleOf(cell())).toBe('255,0,0 here. Warmer has 0,255,0.')
    act(() => wire.frame({ type: 'programmer.entryCleared', targetType: 'fixture', targetKey: 'hex', attribute: 'rgbColour' }))
    expect(titleOf(cell())).toBe('0,255,0, from Warmer.')
  })

  it('reads a check’s cell as Record does: the own value under it, else the Look’s', () => {
    const stage = under('Whole Stage', '191')
    const checked = (entry: ProgrammerEntry, underCheck?: ProgrammerEntry['underCheck']): ProgrammerEntry => ({
      ...entry, value: '255', owner: 'check', touched: false, owners: ['check', ...entry.owners], underCheck,
    })
    state([
      checked(own('spot-1', 'dimmer', '140', stage), { value: '140', owner: 'web', touched: true }),
      checked(fromLayer('spot-2', 'dimmer', stage)),
    ])
    expect(titleOf(draw('member:Front:spot-1', 'dimmer').cell())).toBe('55% here. Whole Stage has 75%.')
    expect(titleOf(draw('member:Front:spot-2', 'dimmer').cell())).toBe('75%, from Whole Stage.')
    view.scope = { kind: 'yours' }
    expect(draw('member:Front:spot-1', 'dimmer').cell().value).toMatchObject({ min: 140 })
    expect(draw('member:Front:spot-2', 'dimmer').cell().value).toBeUndefined()

    // ⌫ takes the own value from under the check, which stays.
    view.scope = { kind: 'all' }
    act(() => wire.frame({ type: 'programmer.entryCleared', targetType: 'fixture', targetKey: 'spot-1', attribute: 'dimmer' }))
    expect(titleOf(draw('member:Front:spot-1', 'dimmer').cell())).toBe('75%, from Whole Stage.')
  })

  it('says on how many heads a Look lies under a row’s own values', () => {
    state([own('spot-1', 'dimmer', '140', under('Whole Stage', '191')), own('spot-2', 'dimmer', '140')])
    expect(titleOf(draw('group:Front', 'dimmer').cell())).toBe('55% here. Whole Stage has 75% on 1 of 2 heads.')
  })

  it('says a row mixes two Looks where nothing in it is yours', () => {
    state([fromLayer('spot-1', 'dimmer', under('Whole Stage', '191')), fromLayer('spot-2', 'dimmer', under('Special', '230', 5))])
    expect(titleOf(draw('group:Front', 'dimmer').cell())).toBe('Mixed across this row — more than one Look')
  })

  it('keeps a palette reference of yours beside a Look’s head', () => {
    const reference = { paletteId: 7, paletteUuid: 'dsr', name: 'DSR Focus' }
    state([{ ...own('spot-1', 'dimmer', '140'), reference }, fromLayer('spot-2', 'dimmer', under('Whole Stage', '191'))])
    const { cell } = draw('group:Front', 'dimmer')
    expect(cell().source).toMatchObject({ kind: 'mixed', reference: { name: 'DSR Focus', count: 1, of: 2 } })
    expect(titleOf(cell())).toBe('Mixed across this row — your values and Looks. Yours: DSR Focus on 1 of 2 heads')
  })

  it('reads the programmer and not the rig while blind', () => {
    state([fromLayer('hex', 'rgbColour', under('Warm', '#0000ff'))], true)
    expect(draw('fixture:hex', 'colour').cell()).toMatchObject({ value: { r: 0, g: 0, b: 255 }, editable: true })
  })
})

describe('Yours', () => {
  it('draws only the operator’s own values, still saying what each covers', () => {
    view.scope = { kind: 'yours' }
    state([own('spot-1', 'dimmer', '140', under('Whole Stage', '191')), fromLayer('spot-2', 'dimmer', under('Whole Stage', '191'))])
    expect(titleOf(draw('member:Front:spot-1', 'dimmer').cell())).toBe('55% here. Whole Stage has 75%.')
    expect(draw('member:Front:spot-2', 'dimmer').cell()).toEqual({ value: undefined, editable: true })
  })
})
