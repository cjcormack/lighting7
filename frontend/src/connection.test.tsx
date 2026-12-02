// @vitest-environment jsdom
import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { RemoteSessionStatus } from './lib/remoteMode'

const state = vi.hoisted(() => ({ remote: null as RemoteSessionStatus | null }))

vi.mock('./store/status', () => ({
  useStatusQuery: () => ({ data: 1 }),
  useReconnectMutation: () => [() => {}],
}))
vi.mock('@/lib/remoteSession', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/remoteSession')>()),
  useRemoteSessionStatus: () => state.remote,
}))

import { ConnectionStatus } from './connection'

afterEach(() => {
  cleanup()
  state.remote = null
})

describe('ConnectionStatus', () => {
  it('reads Connected on the LAN', () => {
    render(<ConnectionStatus />)
    expect(screen.getByText('Connected')).toBeInTheDocument()
  })

  it('reads a short, fixed Remote in a remote session, whatever the path and round trip', () => {
    state.remote = { path: 'RELAYED', rttMs: 1234 }
    render(<ConnectionStatus />)
    expect(screen.getByText('Remote')).toBeInTheDocument()
    expect(screen.queryByText(/Relayed/)).toBeNull()
  })
})
