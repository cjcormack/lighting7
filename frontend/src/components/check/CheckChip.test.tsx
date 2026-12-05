// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { FixturePatch } from '@/api/patchApi'
import { NO_CHECK, type CheckState } from '@/api/checkWsApi'

let check: CheckState = NO_CHECK
let connected = true
const end = vi.fn()

vi.mock('@/store/check', () => ({
  useCheck: () => check,
  useEndCheckMutation: () => [end, { isLoading: false }],
}))
vi.mock('@/store/status', () => ({ useIsDeskConnected: () => connected }))
vi.mock('@/store/patches', () => ({
  useVisiblePatchListQuery: () => ({ data: [{ key: 'lx1-c', displayName: 'LX1 Fresnel C' }] as FixturePatch[] }),
}))

const { CheckChip } = await import('./CheckChip')

const running = (extra: Partial<CheckState> = {}): CheckState => ({
  ...NO_CHECK,
  projectId: 18,
  active: true,
  list: ['lx1-c'],
  current: 'lx1-c',
  startedBy: 'Chris',
  ...extra,
})

beforeEach(() => {
  check = NO_CHECK
  connected = true
  end.mockReset()
})

afterEach(cleanup)

describe('the Check chip', () => {
  it('draws nothing while no check runs', () => {
    render(<CheckChip />)
    expect(document.querySelector('[data-check-chip]')).toBeNull()
  })

  it('names the fixture, Alone and who started it, and ends the check', () => {
    check = running()
    render(<CheckChip />)
    expect(document.querySelector('[data-check-chip]')).toHaveTextContent('Check · LX1 Fresnel C · Alone · Chris')
    fireEvent.click(screen.getByRole('button', { name: 'End the check on LX1 Fresnel C' }))
    expect(end).toHaveBeenCalledWith({ projectId: 18 })
  })

  it('leaves Alone out when it is off, and says a check not yet stepped is starting', () => {
    check = running({ alone: false, current: null })
    render(<CheckChip />)
    expect(document.querySelector('[data-check-chip]')).toHaveTextContent('Check · starting · Chris')
  })

  it('cannot end while the desk is lost', () => {
    check = running()
    connected = false
    render(<CheckChip />)
    expect(screen.getByRole('button', { name: /End the check/ })).toBeDisabled()
  })
})
