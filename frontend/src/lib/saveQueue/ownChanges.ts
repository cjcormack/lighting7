/**
 * The changes this window has sent by id, and whether each one's answer already told it everything the
 * desk's messages about it would: those can come before the answer does, and are then held for it.
 */
type State = 'sent' | 'waiting' | 'told' | 'untold'

/** Far more than are ever unanswered at once. */
const REMEMBERED = 500

const changes = new Map<string, State>()
const held = new Map<string, (() => void)[]>()

function note(id: string, state: State): void {
  changes.delete(id)
  changes.set(id, state)
  for (const oldest of changes.keys()) {
    if (changes.size <= REMEMBERED) break
    changes.delete(oldest)
  }
}

export const ownChanges = {
  /** Sent under [id], by an endpoint that reads its cue again itself and leaves the rest to the desk's message. */
  sent(id: string): void {
    if (!changes.has(id)) note(id, 'sent')
  },

  /** Sent under [id], and its answer is to say what changed. */
  awaits(id: string): void {
    note(id, 'waiting')
  },

  /** [id] is answered or given up; [told] is whether its answer said what changed. */
  settled(id: string, told: boolean): void {
    if (changes.get(id) !== 'waiting') return
    note(id, told ? 'told' : 'untold')
    const messages = held.get(id) ?? []
    held.delete(id)
    if (!told) for (const message of messages) message()
  },

  /** Whether [id]'s endpoint reads its own cue again. */
  readsItsCue: (id: string): boolean => changes.get(id) === 'sent',

  /** Runs [message], which the desk sent for [id] or for no window's change, unless the answer tells it all: at once, or when that is known. */
  hear(id: string | null, message: () => void): void {
    const state = id == null ? undefined : changes.get(id)
    if (id != null && state === 'waiting') held.set(id, [...(held.get(id) ?? []), message])
    else if (state !== 'told') message()
  },

  /** For tests, which share the window's. */
  reset(): void {
    changes.clear()
    held.clear()
  },
}
