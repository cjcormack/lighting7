// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { EffectsArmState } from '@/api/effectsApi'
import type { TriggerAttributeDescriptor } from '@/store/fixtures'

let arm: EffectsArmState = { armed: false, armedUntilMs: null, rehearsal: false, tubes: [], projectId: 1 }
let visSource = 'output'
const fire = vi.fn(() => ({ unwrap: () => Promise.resolve({ holdId: null }) }))
const releaseFire = vi.fn(() => Promise.resolve())
const setArm = vi.fn(() => ({ unwrap: () => Promise.resolve() }))
const setCartridge = vi.fn(() => ({ unwrap: () => Promise.resolve() }))

vi.mock('@/store/effects', () => ({
  useEffectsArm: () => arm,
  useArmEffectsMutation: () => [setArm, { isLoading: false }],
  useFireTriggerMutation: () => [fire],
  useReleaseFireMutation: () => [releaseFire],
  useSetCartridgeMutation: () => [setCartridge, { isLoading: false }],
}))
vi.mock('@/store/projects', () => ({ useCurrentProjectQuery: () => ({ data: { id: 1 } }) }))
vi.mock('@/store/patches', () => ({ useVisiblePatchListQuery: () => ({ data: [{ id: 7, key: 'cannon' }] }) }))
vi.mock('@/hooks/useVisSource', () => ({ useVisSource: () => visSource }))

import { CannonPanel } from './CannonPanel'
import { HOLD_TO_FIRE_MS } from './HoldToFireButton'

const trigger = (name: string, label: string): TriggerAttributeDescriptor => ({
  type: 'trigger', name, displayName: `Tube ${label}`, category: 'trigger', label,
  channel: { universe: 0, channelNo: 1 }, armChannel: { universe: 0, channelNo: 3 }, armName: 'master',
})
const TUBES = [trigger('output1', 'A'), trigger('output2', 'B')]

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['requestAnimationFrame', 'cancelAnimationFrame', 'performance', 'setInterval', 'clearInterval', 'Date'] })
  fire.mockClear()
  setArm.mockClear()
  setCartridge.mockClear()
  arm = { armed: false, armedUntilMs: null, rehearsal: false, tubes: [], projectId: 1 }
  visSource = 'output'
})
afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

function hold(button: HTMLElement, ms: number) {
  fireEvent.pointerDown(button, { pointerId: 1 })
  act(() => {
    vi.advanceTimersByTime(ms)
  })
  fireEvent.pointerUp(button, { pointerId: 1 })
}

describe('CannonPanel', () => {
  it('waits for the arm: disarmed, a tube with a cartridge says so and nothing fires', () => {
    arm = { ...arm, tubes: [{ fixture: 'cannon', trigger: 'output1', lastFiredAt: null }] }
    render(<CannonPanel fixtureKey="cannon" triggers={TUBES} canFire />)
    const a = screen.getByRole('button', { name: 'Arm to fire A' })
    expect((a as HTMLButtonElement).disabled).toBe(true)
    expect(screen.queryByRole('button', { name: '+60 s' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: /Arm · 60 s/ }))
    expect(setArm).toHaveBeenCalledWith({ projectId: 1, on: true })
  })

  it('fires a tube with a cartridge only on a hold, never a brush, and an empty tube is inert', () => {
    arm = { armed: true, armedUntilMs: performance.now() + 42_000, rehearsal: false, tubes: [{ fixture: 'cannon', trigger: 'output1', lastFiredAt: null }], projectId: 1 }
    render(<CannonPanel fixtureKey="cannon" triggers={TUBES} canFire />)
    expect(screen.getByText(/Disarm · 42 s/)).toBeTruthy()
    const a = screen.getByRole('button', { name: 'Hold to fire A' })
    hold(a, 200)
    expect(fire).not.toHaveBeenCalled()
    hold(a, HOLD_TO_FIRE_MS + 50)
    expect(fire).toHaveBeenCalledTimes(1)
    expect(fire).toHaveBeenCalledWith({ projectId: 1, patchId: 7, trigger: 'output1', rehearse: false, hold: true })
    const b = screen.getByRole('button', { name: 'No cartridge' })
    expect((b as HTMLButtonElement).disabled).toBe(true)
    expect(screen.getByText('empty')).toBeTruthy()
  })

  it('switches a cartridge on and off with no confirm, armed or not', () => {
    arm = { ...arm, tubes: [{ fixture: 'cannon', trigger: 'output2', lastFiredAt: '2026-10-01T21:42:00Z' }] }
    render(<CannonPanel fixtureKey="cannon" triggers={TUBES} canFire />)
    fireEvent.click(screen.getByRole('switch', { name: 'Cartridge in Tube A' }))
    expect(setCartridge).toHaveBeenCalledWith({ projectId: 1, patchId: 7, trigger: 'output1', fitted: true })
    fireEvent.click(screen.getByRole('switch', { name: 'Cartridge in Tube B' }))
    expect(setCartridge).toHaveBeenLastCalledWith({ projectId: 1, patchId: 7, trigger: 'output2', fitted: false })
    expect(screen.queryByRole('button', { name: /Reload/ })).toBeNull()
  })

  it('offers +60 s while armed, which adds a minute to what is left rather than disarming', () => {
    arm = { ...arm, armed: true, armedUntilMs: performance.now() + 10_000 }
    render(<CannonPanel fixtureKey="cannon" triggers={TUBES} canFire />)
    fireEvent.click(screen.getByRole('button', { name: '+60 s' }))
    expect(setArm).toHaveBeenCalledWith({ projectId: 1, on: true, seconds: 70 })
    fireEvent.click(screen.getByRole('button', { name: /Disarm · 10 s/ }))
    expect(setArm).toHaveBeenLastCalledWith({ projectId: 1, on: false })
  })

  it('never shortens a longer arm, and stops at the most the desk holds', () => {
    arm = { ...arm, armed: true, armedUntilMs: performance.now() + 300_000 }
    render(<CannonPanel fixtureKey="cannon" triggers={TUBES} canFire />)
    fireEvent.click(screen.getByRole('button', { name: '+60 s' }))
    expect(setArm).toHaveBeenLastCalledWith({ projectId: 1, on: true, seconds: 360 })
    cleanup()
    arm = { ...arm, armedUntilMs: performance.now() + 580_000 }
    render(<CannonPanel fixtureKey="cannon" triggers={TUBES} canFire />)
    fireEvent.click(screen.getByRole('button', { name: '+60 s' }))
    expect(setArm).toHaveBeenLastCalledWith({ projectId: 1, on: true, seconds: 600 })
  })

  it('rehearses from a window whose vis source is the programmer, with no arm or cartridge', () => {
    visSource = 'programmer'
    render(<CannonPanel fixtureKey="cannon" triggers={TUBES} canFire />)
    hold(screen.getByRole('button', { name: 'Hold to rehearse A' }), HOLD_TO_FIRE_MS + 50)
    expect(fire).toHaveBeenCalledWith({ projectId: 1, patchId: 7, trigger: 'output1', rehearse: true, hold: true })
  })

  it('is read-only on a surface that cannot fire', () => {
    arm = { ...arm, armed: true, armedUntilMs: performance.now() + 10_000, tubes: [{ fixture: 'cannon', trigger: 'output1', lastFiredAt: null }] }
    render(<CannonPanel fixtureKey="cannon" triggers={TUBES} canFire={false} />)
    expect((screen.getByRole('switch', { name: 'Cartridge in Tube A' }) as HTMLButtonElement).disabled).toBe(true)
    expect((screen.getByRole('button', { name: 'Hold to fire A' }) as HTMLButtonElement).disabled).toBe(true)
  })
})
