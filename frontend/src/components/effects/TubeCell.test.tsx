// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { Cartridge } from '@/api/effectsApi'
import type { TriggerAttributeDescriptor } from '@/store/fixtures'
import { clock, TubeCell } from './TubeCell'

const A: TriggerAttributeDescriptor = {
  type: 'trigger', name: 'output1', displayName: 'Tube A', category: 'trigger', label: 'A',
  channel: { universe: 0, channelNo: 1 }, armChannel: { universe: 0, channelNo: 3 }, armName: 'master',
}

afterEach(cleanup)

function cell(cartridge: Cartridge | null, { armed = true, rehearsing = false, ready = true } = {}) {
  const onSwitch = vi.fn()
  render(
    <TubeCell trigger={A} cartridge={cartridge} armed={armed} rehearsing={rehearsing} ready={ready} switching={false} onSwitch={onSwitch} onFire={vi.fn()} />,
  )
  return { onSwitch, button: screen.getByRole('button', { name: /cartridge|fire|rehearse/i }) as HTMLButtonElement }
}

describe('TubeCell', () => {
  it('reads empty with an inert button, and its switch fits a cartridge', () => {
    const { onSwitch, button } = cell(null)
    expect(screen.getByText('empty')).toBeTruthy()
    expect(button.textContent).toBe('No cartridge')
    expect(button.disabled).toBe(true)
    const toggle = screen.getByRole('switch', { name: 'Cartridge in Tube A' })
    expect(toggle.getAttribute('aria-checked')).toBe('false')
    fireEvent.click(toggle)
    expect(onSwitch).toHaveBeenCalledWith(true)
  })

  it('reads cartridge, fires armed, and its switch empties it', () => {
    const { onSwitch, button } = cell({ fixture: 'c', trigger: 'output1', lastFiredAt: null })
    expect(screen.getByText('cartridge')).toBeTruthy()
    expect(button.textContent).toBe('Hold to fire A')
    expect(button.disabled).toBe(false)
    fireEvent.click(screen.getByRole('switch', { name: 'Cartridge in Tube A' }))
    expect(onSwitch).toHaveBeenCalledWith(false)
  })

  it('shows when a tube with a cartridge last fired, and fires it again', () => {
    const at = '2026-10-01T21:42:00Z'
    const { button } = cell({ fixture: 'c', trigger: 'output1', lastFiredAt: at })
    expect(screen.getByText(`cartridge · fired ${clock(at)}`)).toBeTruthy()
    expect(button.textContent).toBe('Hold to fire A again')
  })

  it('waits for the arm, and rehearses with neither arm nor cartridge', () => {
    expect(cell({ fixture: 'c', trigger: 'output1', lastFiredAt: null }, { armed: false }).button.disabled).toBe(true)
    cleanup()
    const { button } = cell(null, { armed: false, rehearsing: true })
    expect(button.textContent).toBe('Hold to rehearse A')
    expect(button.disabled).toBe(false)
  })

  it('is inert on a read-only surface', () => {
    const { button } = cell({ fixture: 'c', trigger: 'output1', lastFiredAt: null }, { ready: false })
    expect(button.disabled).toBe(true)
    expect((screen.getByRole('switch') as HTMLButtonElement).disabled).toBe(true)
  })
})
