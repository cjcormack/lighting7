import { useCallback, useEffect, useMemo, useRef, useSyncExternalStore } from 'react'
import { onHistoryMoved } from '@/components/history/historyActions'
import { sentValues, type SentEntry } from '@/lib/saveQueue/sentValues'

/** What a field's saves will leave it holding. */
export interface SentValue<T> {
  /** The newest value sent, until the desk's own word since, else the stored one: what the field draws. */
  value: T
  /** [value] as it is this moment, not as last drawn: what an edit is compared with, or built on. */
  last: () => T
  /** Notes [value] as sent until [saving] ends, and [holds] what its answer says the field holds. A rejection takes it back out. */
  sent: <A>(value: T, saving: Promise<A>, holds?: (answer: A) => T | undefined) => void
  /** Whether the last save to end was of [value], and the desk refused it. */
  refused: (value: T) => boolean
}

/** A cue's field, or one of its lists, by name: every control of it shares what has been sent. */
export function cueField(projectId: number, cueId: number, field: string): string {
  return `${projectId}|cue ${cueId}|${field}`
}

/**
 * A field or a whole list that saves behind the screen (`docs/ui-saving.md`): several of its saves can
 * be on their way while [stored] still says what it held before the first of them. Each is drawn, and
 * built on, until it ends; one taken back leaves the one before it. The last to be saved stands until a
 * read that holds it: [writesHeld] is what [stored]'s read does (`Cue.writesHeld`). Without it any new
 * [stored] is taken to, though it may have been asked for before that save.
 */
export function useSentValue<T>(field: string, stored: T, writesHeld: number | undefined): SentValue<T> {
  // `caughtUp` is the save [stored] changed after.
  const held = useRef<{ field: string; stored: T; writesHeld?: number; caughtUp: SentEntry | null } | null>(null)
  if (held.current == null || held.current.field !== field || held.current.stored !== stored) {
    held.current = { field, stored, caughtUp: sentValues.saved(field) }
  }
  held.current.writesHeld = writesHeld

  // Put back, the field may never be seen to have changed.
  useEffect(() => onHistoryMoved(() => sentValues.forgetSaved(field)), [field])

  const methods = useMemo(
    () => ({
      last: (): T => {
        const now = held.current!
        const newest = sentValues.newest(now.field)
        if (newest == null) return now.stored
        const holds = newest.savedAt != null && now.writesHeld != null ? now.writesHeld >= newest.savedAt : newest === now.caughtUp
        return holds ? now.stored : (newest.value as T)
      },
      sent: <A>(value: T, saving: Promise<A>, holds?: (answer: A) => T | undefined) =>
        sentValues.send(held.current!.field, value, saving, holds),
      refused: (value: T) => {
        const refused = sentValues.refused(held.current!.field)
        return refused != null && refused.value === value
      },
    }),
    [],
  )
  const subscribe = useCallback((reader: () => void) => sentValues.subscribe(field, reader), [field])
  const value = useSyncExternalStore(subscribe, methods.last)
  return useMemo(() => ({ value, ...methods }), [value, methods])
}
