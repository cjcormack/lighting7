import { useCallback, useEffect, useRef, useState } from 'react'
import { useStableCallback } from '@/hooks/useStableCallback'
import { newChangeId } from '@/lib/saveQueue'

/** Typing that stops this long is saved. */
export const TYPED_NAME_PAUSE_MS = 400
/** Two saves of a name no further apart than this are one gesture, as the desk's own merge has it. */
const GESTURE_PAUSE_MS = 1_500

/**
 * A name saved as it is typed: what the field shows, and its change handler. [save] is given the text
 * once the typing pauses, or the field goes, with the gesture every save of one bout of typing shares.
 * A blank is never saved, and
 * `forget` is for a name that goes with what it names.
 */
export function useTypedName(stored: string, save: (name: string, gesture: string) => void): { text: string; change: (next: string) => void; forget: () => void } {
  const [text, setText] = useState(stored)
  const typed = useRef<{ text: string; timer: ReturnType<typeof setTimeout> } | null>(null)
  const gesture = useRef<{ id: string; at: number } | null>(null)
  const send = useStableCallback(save)

  const flush = useCallback(() => {
    const waiting = typed.current
    if (waiting == null) return
    clearTimeout(waiting.timer)
    typed.current = null
    const name = waiting.text.trim()
    if (name === '') return
    const now = Date.now()
    const id = gesture.current != null && now - gesture.current.at < GESTURE_PAUSE_MS ? gesture.current.id : newChangeId()
    gesture.current = { id, at: now }
    send(name, id)
  }, [send])

  // What is still being typed is newer than any save of it.
  useEffect(() => {
    if (typed.current == null) setText(stored)
  }, [stored])
  useEffect(() => flush, [flush])

  const change = useCallback(
    (next: string) => {
      setText(next)
      if (typed.current != null) clearTimeout(typed.current.timer)
      typed.current = { text: next, timer: setTimeout(flush, TYPED_NAME_PAUSE_MS) }
    },
    [flush],
  )
  const forget = useCallback(() => {
    if (typed.current != null) clearTimeout(typed.current.timer)
    typed.current = null
  }, [])
  return { text, change, forget }
}
