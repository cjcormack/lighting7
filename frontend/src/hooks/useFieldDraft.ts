import { useEffect, useRef, useState, type RefObject } from 'react'

/**
 * A text field's own text over the value it edits, [shown]. It follows that value, a save of its own
 * taken back included, unless the operator is in the field and has typed something else since; [read]
 * is what a text comes to. [keep] holds the text over a value that has just gone, such as one refused.
 */
export function useFieldDraft(
  shown: string,
  field: RefObject<HTMLElement | null>,
  read: (text: string) => unknown,
  keep?: (gone: string) => boolean,
): [string, (text: string) => void] {
  const [text, setText] = useState(shown)
  const before = useRef(shown)
  const latest = useRef({ read, keep })
  latest.current = { read, keep }
  useEffect(() => {
    const gone = before.current
    if (gone === shown) return
    before.current = shown
    if (latest.current.keep?.(gone)) return
    const { read } = latest.current
    const typing = field.current != null && document.activeElement === field.current
    setText((typed) => (typing && read(typed) !== read(gone) ? typed : shown))
  }, [shown, field])
  return [text, setText]
}
