import { useSyncExternalStore } from 'react'
import { remoteSessionStatus, subscribeRemoteSessionStatus, type RemoteSessionStatus } from './remoteMode'

/** The remote session's path and round-trip time, null outside remote mode or before the shell says. */
export function useRemoteSessionStatus(): RemoteSessionStatus | null {
  return useSyncExternalStore(subscribeRemoteSessionStatus, remoteSessionStatus)
}

/** `Relayed · 42 ms`, or the path alone before it is measured. */
export function remoteSessionLabel(status: RemoteSessionStatus): string {
  const path = status.path === 'DIRECT' ? 'Direct' : 'Relayed'
  return status.rttMs === undefined ? path : `${path} · ${status.rttMs} ms`
}
