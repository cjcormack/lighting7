// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { PaletteSummary } from '@/api/palettesApi'

/**
 * Record ▾'s *An existing palette*: the value palettes the selection fits, and the write it sends.
 */
const mocks = vi.hoisted(() => ({
  update: vi.fn(),
  palettes: [] as unknown[],
  announce: vi.fn(),
  reset: () => {},
}))

vi.mock('@/store/palettes', () => ({
  usePaletteListQuery: () => ({ data: mocks.palettes }),
  useUpdatePaletteFromProgrammerMutation: () => [mocks.update, { isLoading: false, error: undefined, reset: mocks.reset }],
}))
vi.mock('@/store/restApi', () => ({ trackHistoryWrites: () => ({ stop: () => [] }) }))
vi.mock('@/components/history/historyActions', () => ({ entryUndoAction: () => undefined }))
vi.mock('./writeToasts', () => ({
  announceWrite: mocks.announce,
  plural: (n: number, noun: string) => `${n} ${noun}${n === 1 ? '' : 's'}`,
}))

import { UpdatePaletteFromSelectionSheet, offeredPalettes } from './UpdatePaletteFromSelectionSheet'

function palette(id: number, name: string, family: PaletteSummary['family'], kind: 'value' | 'fx' = 'value', isGeneric = true) {
  return { id, uuid: `u${id}`, name, family, kind, isGeneric } as PaletteSummary
}

const PALETTES = [
  palette(1, 'DSR Focus', 'POSITION', 'value', false),
  palette(2, 'Centre', 'POSITION'),
  palette(3, 'Amber', 'COLOUR'),
  palette(4, 'Sweep', 'POSITION', 'fx'),
]

const TARGETS = ['spot-1', 'spot-2'].map((key) => ({ type: 'fixture' as const, key }))

beforeEach(() => {
  mocks.palettes = PALETTES
  mocks.announce.mockReset()
  mocks.update.mockReset().mockReturnValue({
    unwrap: async () => ({ palette: { id: 1, name: 'DSR Focus' }, changed: true, heads: 2, skipped: [], referenced: 2 }),
  })
})
afterEach(cleanup)

describe('offeredPalettes', () => {
  it('offers the value palettes of the selection’s families, by name', () => {
    expect(offeredPalettes(PALETTES, ['POSITION'], '').map((p) => p.name)).toEqual(['Centre', 'DSR Focus'])
  })

  it('offers every family when the selection named none, and narrows by the filter', () => {
    expect(offeredPalettes(PALETTES, null, '').map((p) => p.name)).toEqual(['Amber', 'Centre', 'DSR Focus'])
    expect(offeredPalettes(PALETTES, null, 'foc').map((p) => p.name)).toEqual(['DSR Focus'])
  })
})

describe('UpdatePaletteFromSelectionSheet', () => {
  it('records the selection into the chosen palette and says what it did', async () => {
    render(
      <UpdatePaletteFromSelectionSheet open onOpenChange={() => {}} projectId={7} families={['POSITION']} targets={TARGETS} />,
    )
    const submit = screen.getByRole('button', { name: 'Update palette' })
    expect(submit).toBeDisabled()
    fireEvent.click(screen.getByRole('option', { name: /DSR Focus/ }))
    expect(screen.getByText(/The 2 selected heads’ position values become references to DSR Focus/)).toBeTruthy()
    fireEvent.click(submit)
    await waitFor(() => expect(mocks.update).toHaveBeenCalled())
    expect(mocks.update.mock.calls[0][0]).toEqual({ projectId: 7, paletteId: 1, targets: TARGETS, asReference: true })
    await waitFor(() => expect(mocks.announce).toHaveBeenCalled())
    expect(mocks.announce.mock.calls[0][0]).toMatchObject({ title: 'Updated “DSR Focus” from 2 heads', warn: false })
  })

  it('does not write into a chosen palette the filter has hidden', () => {
    render(
      <UpdatePaletteFromSelectionSheet open onOpenChange={() => {}} projectId={7} families={['POSITION']} targets={TARGETS} />,
    )
    fireEvent.click(screen.getByRole('option', { name: /DSR Focus/ }))
    const submit = screen.getByRole('button', { name: 'Update palette' })
    expect(submit).toBeEnabled()
    fireEvent.change(screen.getByLabelText('Palette'), { target: { value: 'Cent' } })
    expect(submit).toBeDisabled()
  })

  it('says so when the palette already held what the heads hold', async () => {
    mocks.update.mockReturnValue({
      unwrap: async () => ({ palette: { id: 2, name: 'Centre' }, changed: false, heads: 1, skipped: [] }),
    })
    render(
      <UpdatePaletteFromSelectionSheet open onOpenChange={() => {}} projectId={7} families={null} targets={TARGETS.slice(0, 1)} />,
    )
    fireEvent.click(screen.getByRole('checkbox', { name: /Use it on these heads/ }))
    fireEvent.click(screen.getByRole('option', { name: /Centre/ }))
    fireEvent.click(screen.getByRole('button', { name: 'Update palette' }))
    await waitFor(() => expect(mocks.announce).toHaveBeenCalled())
    expect(mocks.update.mock.calls[0][0]).toMatchObject({ asReference: false })
    expect(mocks.announce.mock.calls[0][0]).toMatchObject({ title: '“Centre” already holds what that head holds' })
  })
})
