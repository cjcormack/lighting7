// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { ProgrammerLayer } from '@/api/programmerWsApi'
import type { ProgrammerScope } from './ProgrammerScope'
import type { LookSaveState } from './LookRowStore'

/**
 * The phone arm of row B's left end (`programmer-chrome-design`): below `@[600px]` the layer
 * pill is capped at 88 and carries `Unsaved` / `Saving…` as a dot, with the word kept `sr-only`
 * — and `Save failed` keeps its word at every width, because a failed write must never be a
 * casualty of width and a dot cannot say *failed*. jsdom lays nothing out, so what is pinned is
 * the classes each arm is written in.
 */
const state = {
  scope: { kind: 'layer', layerId: 7 } as ProgrammerScope,
  save: 'clean' as LookSaveState,
  setScope: vi.fn(),
}
const LAYER: ProgrammerLayer = {
  layerId: 7,
  source: { kind: 'LOOK', id: 7, uuid: 'u7', name: 'Warm Wash' },
  sortOrder: 1,
  enabled: true,
  targets: [],
  blendMode: 'OVERRIDE',
  amount: 1,
  stomp: false,
}

vi.mock('@/store/programmer', () => ({
  useProgrammerLayersQuery: () => ({ data: [LAYER] }),
}))
vi.mock('./LookRowStore', () => ({ useLookSaveState: () => state.save }))
vi.mock('./FocusedPaletteLayer', () => ({ useFocusedPaletteLayer: () => null }))
vi.mock('./useLocalFamilyCounts', () => ({ useLocalValueCount: () => 0 }))
vi.mock('./ProgrammerScope', () => ({
  useProgrammerScope: () => state.scope,
  useProgrammerScopeActions: () => ({ setScope: state.setScope }),
}))

const { ProgrammerScopeBand } = await import('./ProgrammerScopeBand')
const { readProgrammerCommands } = await import('./commandDoors')

afterEach(() => {
  cleanup()
  state.scope = { kind: 'layer', layerId: 7 }
  state.save = 'clean'
})

describe('ProgrammerScopeBand — the phone arm', () => {
  it('caps the layer pill at 88 below 600 and 220 above', () => {
    render(<ProgrammerScopeBand />)
    const pill = screen.getByRole('radio', { name: 'Show the focused layer' })
    expect(pill.className).toContain('max-w-[88px]')
    expect(pill.className).toContain('@[600px]:max-w-[220px]')
    expect(pill.className).toContain('relative')
  })

  it('shows Unsaved as a dot on the pill below 600, keeping the word for assistive tech', () => {
    state.save = 'dirty'
    render(<ProgrammerScopeBand />)
    const pill = screen.getByRole('radio', { name: 'Show the focused layer' })
    const dot = pill.querySelector('span[aria-hidden]')!
    expect(dot).not.toBeNull()
    expect(dot.className).toContain('@[600px]:hidden')
    const status = screen.getByRole('status')
    expect(status.textContent).toContain('Unsaved')
    expect(screen.getByText('Unsaved', { selector: '.sr-only' })).toBeTruthy()
    expect(screen.getByText('Unsaved', { selector: '[aria-hidden]' }).className).toContain(
      'hidden',
    )
  })

  it('does the same for Saving…', () => {
    state.save = 'saving'
    render(<ProgrammerScopeBand />)
    const pill = screen.getByRole('radio', { name: 'Show the focused layer' })
    expect(pill.querySelector('span[aria-hidden]')).not.toBeNull()
    expect(screen.getByText('Saving…', { selector: '.sr-only' })).toBeTruthy()
  })

  it('keeps the word for Save failed at every width, and draws no dot', () => {
    state.save = 'error'
    render(<ProgrammerScopeBand />)
    const pill = screen.getByRole('radio', { name: 'Show the focused layer' })
    expect(pill.querySelector('span[aria-hidden]')).toBeNull()
    const status = screen.getByRole('status')
    expect(status.className).toContain('text-destructive')
    expect(status.textContent).toBe('Save failed — the look is unchanged on the desk')
    expect(status.querySelector('.hidden')).toBeNull()
    expect(status.querySelector('.sr-only')).toBeNull()
  })

  it('takes the phone arm at every width when the row is folded', () => {
    // `compact` is the caller saying "the column is wide and the row is not" — the folded row
    // shares one 40px line with the whole of row A — so it wins over the query here for exactly
    // the reason the pills give way to the menu.
    state.save = 'dirty'
    render(<ProgrammerScopeBand compact />)
    expect(screen.queryByRole('radio')).toBeNull()
    const menu = screen.getByRole('button', { name: 'Scope: Warm Wash' })
    expect(menu.className).not.toContain('@[464px]:hidden')
    expect(menu.querySelector(':scope > span[aria-hidden]')!.className).not.toContain('@[600px]:hidden')
    expect(screen.getByText('Unsaved', { selector: '[aria-hidden]' }).className).not.toContain(
      '@[600px]:inline',
    )
    // Still announced: the dot is what a sighted operator sees, never what anyone is told.
    expect(screen.getByText('Unsaved', { selector: '.sr-only' })).toBeTruthy()
  })

  it('draws the pills only where row B holds them, and one menu below, whose button gives', () => {
    const { rerender } = render(<ProgrammerScopeBand />)
    const pills = () => screen.getByRole('radio', { name: 'Show the composed output' }).parentElement!
    expect(pills().className).toMatch(/(^| )hidden .*@\[464px\]:inline-flex/)
    expect(screen.getByRole('button', { name: 'Scope: Warm Wash' }).className).toMatch(/min-w-0 .*@\[464px\]:hidden/)
    state.scope = { kind: 'yours' }
    rerender(<ProgrammerScopeBand />)
    expect(pills().className).toMatch(/(^| )hidden .*@\[414px\]:inline-flex/)
    expect(screen.getByRole('button', { name: 'Scope: Yours' }).className).toContain('@[414px]:hidden')
  })

  it('switches scope from the menu', () => {
    render(<ProgrammerScopeBand compact />)
    fireEvent.keyDown(screen.getByRole('button', { name: 'Scope: Warm Wash' }), { key: 'Enter' })
    expect(screen.getAllByRole('menuitemradio').map((item) => item.textContent)).toEqual(['All', 'Yours', 'Output', 'Warm Wash'])
    fireEvent.click(screen.getByRole('menuitemradio', { name: 'Output' }))
    expect(state.setScope).toHaveBeenLastCalledWith({ kind: 'output' })
  })

  it('says nothing at all when the layer is clean', () => {
    render(<ProgrammerScopeBand />)
    expect(screen.queryByRole('status')).toBeNull()
    const pill = screen.getByRole('radio', { name: 'Show the focused layer' })
    expect(pill.querySelector('span[aria-hidden]')).toBeNull()
  })
})

describe('⌘K’s Show All, Show Yours and Show Output (programmer-toolbar plan D13)', () => {
  const command = (id: string) => readProgrammerCommands().find((c) => c.id === id)

  it('offers the pills not on, and presses them', () => {
    state.scope = { kind: 'all' }
    render(<ProgrammerScopeBand />)
    expect(command('programmer.scope.all')?.canAct).toBe(false)
    expect(command('programmer.scope.output')?.canAct).toBe(true)
    command('programmer.scope.output')!.run!()
    expect(state.setScope).toHaveBeenCalledWith({ kind: 'output' })
    command('programmer.scope.yours')!.run!()
    expect(state.setScope).toHaveBeenLastCalledWith({ kind: 'yours' })
  })

  it('offers all three from a focused layer', () => {
    render(<ProgrammerScopeBand />)
    expect(command('programmer.scope.all')?.canAct).toBe(true)
    expect(command('programmer.scope.yours')).toMatchObject({ canAct: true, hint: '0 values you set' })
    expect(command('programmer.scope.output')?.canAct).toBe(true)
  })
})

