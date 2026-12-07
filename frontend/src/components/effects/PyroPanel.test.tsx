// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { EffectsArmState, EffectsFired, EffectsSkipped } from '@/api/effectsApi'
import type { VenueHoldState } from '@/api/venueHoldApi'
import type { TriggerAttributeDescriptor } from '@/store/fixtures'

const trigger = (name: string, label: string, ch: number): TriggerAttributeDescriptor => ({
  type: 'trigger', name, displayName: `Tube ${label}`, category: 'trigger', label,
  channel: { universe: 0, channelNo: ch }, armChannel: { universe: 0, channelNo: 3 }, armName: 'master',
})

let arm: EffectsArmState
let visSource = 'output'
let hold: VenueHoldState
let stacks: unknown[] | undefined
let cues: unknown[] | undefined
let onSkipped: ((s: EffectsSkipped) => void) | null = null
let onFired: ((f: EffectsFired) => void) | null = null
const fire = vi.fn(() => ({ unwrap: () => Promise.resolve({ holdId: null }) }))
const releaseFire = vi.fn(() => Promise.resolve())
const fireLoaded = vi.fn(() => ({ unwrap: () => Promise.resolve({ holdId: null }) }))
const setArm = vi.fn(() => ({ unwrap: () => Promise.resolve() }))
const setCartridge = vi.fn(() => ({ unwrap: () => Promise.resolve() }))

vi.mock('@/store/effects', () => ({
  useEffectsArm: () => arm,
  useArmEffectsMutation: () => [setArm, { isLoading: false }],
  useFireTriggerMutation: () => [fire],
  useReleaseFireMutation: () => [releaseFire],
  useFireLoadedMutation: () => [fireLoaded],
  useSetCartridgeMutation: () => [setCartridge, { isLoading: false }],
}))
vi.mock('@/store/projects', () => ({ useCurrentProjectQuery: () => ({ data: { id: 1 } }) }))
vi.mock('@/store/patches', () => ({
  useVisiblePatchListQuery: () => ({
    data: [
      { id: 7, key: 'cannon-sl', displayName: 'Cannon SL', fixtureTypeKey: 'equinox-twin-shot-mkii', universe: 2, startChannel: 101 },
      { id: 8, key: 'cannon-sr', displayName: 'Cannon SR', fixtureTypeKey: 'equinox-twin-shot-mkii', universe: 2, startChannel: 104 },
      { id: 9, key: 'par', displayName: 'Par', fixtureTypeKey: 'generic-dimmer', universe: 1, startChannel: 1 },
    ],
  }),
}))
vi.mock('@/store/fixtures', () => ({
  triggersOf: (attributes: { type: string }[] | undefined) => (attributes ?? []).filter((a) => a.type === 'trigger'),
  useFixtureTypeListQuery: () => ({
    data: [
      { typeKey: 'equinox-twin-shot-mkii', attributes: [trigger('output1', 'A', 1), trigger('output2', 'B', 2)] },
      { typeKey: 'generic-dimmer', attributes: [] },
    ],
  }),
}))
vi.mock('@/store/cueStacks', () => ({ useProjectCueStackListQuery: () => ({ data: stacks }) }))
vi.mock('@/store/cues', () => ({ useProjectCueListQuery: () => ({ data: cues }) }))
vi.mock('@/store/venueHold', () => ({ useVenueHold: () => hold }))
vi.mock('@/store/status', () => ({ useIsDeskConnected: () => true }))
vi.mock('@/hooks/useVisSource', () => ({ useVisSource: () => visSource }))
vi.mock('@/api/lightingApi', () => ({
  lightingApi: {
    effects: {
      subscribeSkipped: (fn: (s: EffectsSkipped) => void) => {
        onSkipped = fn
        return { unsubscribe: () => { onSkipped = null } }
      },
      subscribeFired: (fn: (f: EffectsFired) => void) => {
        onFired = fn
        return { unsubscribe: () => { onFired = null } }
      },
    },
  },
}))

import { PyroPanel } from './PyroPanel'
import { HOLD_TO_FIRE_MS } from './HoldToFireButton'

const NOT_HELD: VenueHoldState = { projectId: null, held: false, pinned: null, installed: null, runAgainst: false }
const LOADED = [
  { fixture: 'cannon-sl', trigger: 'output1', lastFiredAt: '2026-12-05T21:42:00Z' },
  { fixture: 'cannon-sr', trigger: 'output2', lastFiredAt: null },
]

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['requestAnimationFrame', 'cancelAnimationFrame', 'performance', 'setInterval', 'clearInterval', 'Date'] })
  for (const m of [fire, fireLoaded, setArm, setCartridge]) m.mockClear()
  arm = { armed: false, armedUntilMs: null, rehearsal: false, tubes: LOADED, projectId: 1 }
  visSource = 'output'
  hold = NOT_HELD
  stacks = []
  cues = []
})
afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

function press(button: HTMLElement, ms: number) {
  fireEvent.pointerDown(button, { pointerId: 1 })
  act(() => {
    vi.advanceTimersByTime(ms)
  })
  fireEvent.pointerUp(button, { pointerId: 1 })
}

describe('PyroPanel', () => {
  it('lists every cannon with its tubes and the loaded count, and waits for the arm', () => {
    render(<PyroPanel canFire />)
    expect(screen.getByText('2 loaded')).toBeTruthy()
    expect(screen.getByTestId('pyro-cannon-cannon-sl').textContent).toContain('cannon-sl · 2.101')
    expect(screen.getByTestId('pyro-cannon-cannon-sr').textContent).toContain('cannon-sr · 2.104')
    expect(screen.queryByTestId('pyro-cannon-par')).toBeNull()
    expect(screen.queryByText(/Armed ·/)).toBeNull()
    expect(screen.getByText(/fired/)).toBeTruthy()
    const all = screen.getByRole('button', { name: 'Arm to fire all loaded (2)' }) as HTMLButtonElement
    expect(all.disabled).toBe(true)
    fireEvent.click(screen.getByRole('button', { name: /Arm · 60 s/ }))
    expect(setArm).toHaveBeenCalledWith({ projectId: 1, on: true })
  })

  it('armed, shows the countdown and +60 s, and fires all loaded on a hold, never a brush', () => {
    arm = { ...arm, armed: true, armedUntilMs: performance.now() + 42_000 }
    render(<PyroPanel canFire />)
    expect(screen.getByText('Armed · 42s')).toBeTruthy()
    expect(screen.getByRole('button', { name: /Disarm · 42 s/ })).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: '+60 s' }))
    expect(setArm).toHaveBeenCalledWith({ projectId: 1, on: true, seconds: 102 })
    const all = screen.getByRole('button', { name: 'Hold to fire all loaded (2)' })
    press(all, 200)
    expect(fireLoaded).not.toHaveBeenCalled()
    press(all, HOLD_TO_FIRE_MS + 50)
    expect(fireLoaded).toHaveBeenCalledWith({ projectId: 1, rehearse: false, hold: true })
  })

  it('disables fire all with nothing loaded', () => {
    arm = { ...arm, armed: true, armedUntilMs: performance.now() + 42_000, tubes: [] }
    render(<PyroPanel canFire />)
    expect(screen.getByText('0 loaded')).toBeTruthy()
    expect((screen.getByRole('button', { name: 'No cartridges loaded' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('switches a tube on its own cannon', () => {
    render(<PyroPanel canFire />)
    const sr = screen.getByTestId('pyro-cannon-cannon-sr')
    fireEvent.click(sr.querySelector('[aria-label="Cartridge in Tube A"]')!)
    expect(setCartridge).toHaveBeenCalledWith({ projectId: 1, patchId: 8, trigger: 'output1', fitted: true })
    fireEvent.click(screen.getByTestId('pyro-cannon-cannon-sl').querySelector('[aria-label="Cartridge in Tube A"]')!)
    expect(setCartridge).toHaveBeenLastCalledWith({ projectId: 1, patchId: 7, trigger: 'output1', fitted: false })
  })

  it('in Blind reads Rehearsing, and rehearses every tube with nothing loaded and no arm', () => {
    arm = { ...arm, rehearsal: true, tubes: [] }
    render(<PyroPanel canFire />)
    expect(screen.getByText('Rehearsing')).toBeTruthy()
    press(screen.getByRole('button', { name: 'Hold to rehearse every tube' }), HOLD_TO_FIRE_MS + 50)
    expect(fireLoaded).toHaveBeenCalledWith({ projectId: 1, rehearse: false, hold: true })
  })

  it('asks the desk to rehearse from a window whose vis source is the programmer', () => {
    visSource = 'programmer'
    render(<PyroPanel canFire />)
    press(screen.getByRole('button', { name: 'Hold to rehearse every tube' }), HOLD_TO_FIRE_MS + 50)
    expect(fireLoaded).toHaveBeenCalledWith({ projectId: 1, rehearse: true, hold: true })
  })

  it('is read-only on a surface that cannot fire', () => {
    arm = { ...arm, armed: true, armedUntilMs: performance.now() + 42_000 }
    render(<PyroPanel canFire={false} />)
    for (const s of screen.getAllByRole('switch')) expect((s as HTMLButtonElement).disabled).toBe(true)
    expect((screen.getByRole('button', { name: 'Hold to fire all loaded (2)' }) as HTMLButtonElement).disabled).toBe(true)
    expect((screen.getByRole('button', { name: /Disarm/ }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('says when the venue holds the show, else the last skip until a real fire', () => {
    render(<PyroPanel canFire />)
    expect(screen.queryByTestId('pyro-status')).toBeNull()
    act(() => onSkipped?.({ reason: 'UNARMED', message: "Not armed: Q14's event skipped", tubes: [], source: 'cue', cueId: 3, cueLabel: 'Q14' }))
    expect(screen.getByTestId('pyro-status').textContent).toBe("Not armed: Q14's event skipped")
    const fired: EffectsFired = { fixture: 'cannon-sl', fixtureName: 'Cannon SL', trigger: 'output1', label: 'A', at: '', rehearsed: true, source: 'panel', cueId: null }
    act(() => onFired?.(fired))
    expect(screen.getByTestId('pyro-status')).toBeTruthy()
    act(() => onFired?.({ ...fired, rehearsed: false }))
    expect(screen.queryByTestId('pyro-status')).toBeNull()
    cleanup()

    hold = { projectId: 1, held: true, pinned: 2, installed: 3, runAgainst: false }
    render(<PyroPanel canFire />)
    expect(screen.getByTestId('pyro-status').textContent).toMatch(/Output held/)
  })

  it('names the next cue ahead in a running stack that fires', () => {
    const row = (id: number, number: string, name: string) => ({ id, entryId: id + 100, name, cueNumber: number, cueType: 'STANDARD' })
    stacks = [{ id: 1, name: 'Act 2', type: 'STACK', sortOrder: 0, loop: false, activeCueId: 12, activeEntryId: 112, cues: [row(12, '12', 'Storm'), row(13, '13', 'Calm'), row(14, '14', 'Finale')] }]
    cues = [{ id: 12, events: [{}] }, { id: 13 }, { id: 14, events: [{}, {}] }]
    render(<PyroPanel canFire />)
    expect(screen.getByTestId('pyro-next').textContent).toBe('Next: Q14 Finale (Act 2) fires 2 tubes at GO.')
    cleanup()

    cues = [{ id: 13 }, { id: 14, events: [{ all: true }] }]
    render(<PyroPanel canFire />)
    expect(screen.getByTestId('pyro-next').textContent).toBe('Next: Q14 Finale (Act 2) fires all loaded tubes at GO.')
  })
})
