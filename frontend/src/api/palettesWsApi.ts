import { InternalApiConnection, InternalEventType } from './internalApi'
import { Subscription } from './subscription'
import { createWsSubscribable } from './wsSubscriptionFactory'

/** What `palettePressed` carries: which template, and the stamp the **server** wrote. */
export interface PalettePressedEvent {
  paletteId: number
  lastPressedAt: string
}

export interface PalettesWsApi {
  /**
   * `palettePressed` — a template was applied, from any of its four doors, and now carries
   * `lastPressedAt`.
   *
   * A press happens at busking rate, and this frame carries the whole of what moved, so the bridge
   * patches the cached list and makes no request at all.
   *
   * The stamp is the server's, deliberately: this frame and the next refetch must agree, and two
   * clients ordering a burst of presses by their own clocks would not. The acting client's
   * optimistic patch in `store/palettes.ts` is the **one** reading of a local clock, and a
   * deliberate one — a provisional value for the tab that made the press, overwritten by this frame
   * within the same breath. It is what every client keeps; the local reading never leaves that tab.
   */
  subscribePressed(fn: (event: PalettePressedEvent) => void): Subscription
}

interface PalettePressedMessage {
  type: 'palettePressed'
  paletteId?: number
  lastPressedAt?: string
}

/** Palette presses. A change to a palette itself is a stored record's (`recordsWsApi`). */
export function createPalettesWsApi(conn: InternalApiConnection): PalettesWsApi {
  const pressed = createWsSubscribable<PalettePressedEvent>()

  // A frame missing either field is dropped rather than notified with a
  // `NaN` id — this is the one place that can tell.
  conn.subscribe((evType, _ev, frame) => {
    if (evType !== InternalEventType.message) return
    const message = frame as PalettePressedMessage | null
    if (message?.type !== 'palettePressed') return
    if (typeof message.paletteId !== 'number' || typeof message.lastPressedAt !== 'string') return
    pressed.notify({ paletteId: message.paletteId, lastPressedAt: message.lastPressedAt })
  })

  return { subscribePressed: pressed.api.subscribe }
}
