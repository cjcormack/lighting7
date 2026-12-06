import { InternalApiConnection } from './internalApi'
import { Subscription } from './subscription'
import { createChangeSignalApi } from './wsSubscriptionFactory'

// A note against a fixture was written, changed, ticked off or deleted on some client. Machine-scoped:
// notes are the desk's, not a project's, so this arrives from `State.machineEventsFlow`.
export interface FixtureNotesWsApi {
  subscribe(fn: () => void): Subscription
}

export function createFixtureNotesWsApi(conn: InternalApiConnection): FixtureNotesWsApi {
  return createChangeSignalApi(conn, 'fixtureNotes.changed')
}
