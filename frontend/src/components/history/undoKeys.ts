import { useEffect, useRef } from 'react'

/** Whether [event] is ⌘Z or ⇧⌘Z (Ctrl on Windows and Linux): `'undo'`, `'redo'` or null. */
export function undoKeyOf(event: Pick<KeyboardEvent, 'key' | 'metaKey' | 'ctrlKey' | 'altKey' | 'shiftKey'>): 'undo' | 'redo' | null {
  if (!(event.metaKey || event.ctrlKey) || event.altKey || event.key.toLowerCase() !== 'z') return null
  return event.shiftKey ? 'redo' : 'undo'
}

function inTextField(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false
  return target.isContentEditable || target.closest('input, textarea, select, [contenteditable=""], [contenteditable="true"]') != null
}

function dialogOpen(doc: Document): boolean {
  return doc.querySelector('[role="alertdialog"], [role="dialog"]:not([data-slot="sheet-content"])') != null
}

/**
 * Whether ⌘Z belongs to something else where [target] is (undo plan §4.6): a text field or a
 * contenteditable, whose own undo is the browser's, or an open dialog, which has its own keys. A
 * sheet is not such a dialog — the History sheet and an editor in a sheet take the key.
 */
export function undoKeyBlocked(target: EventTarget | null, doc: Document = document): boolean {
  return inTextField(target) || dialogOpen(doc)
}

/** ⌘Z keydowns `useUndoKeys` prevented, and whether another handler has since taken the key. */
const preventedByDesk = new WeakMap<Event, { taken: boolean }>()

/**
 * Whether another handler has taken ⌘Z [event]. `useUndoKeys` prevents the browser's own ⌘Z
 * (Safari's Undo Close Tab) as soon as it sees the key, so a handler that wants the key calls
 * `preventDefault()` and must test this, not `defaultPrevented`, before standing aside.
 */
export function undoKeyTaken(event: Event): boolean {
  if (!event.defaultPrevented) return false
  return preventedByDesk.get(event)?.taken ?? true
}

/**
 * ⌘Z and ⇧⌘Z on `window` (undo plan §4.6). Outside a text field the browser's own ⌘Z is prevented
 * at once, a held key's repeats and a key with a dialog open included, but only a first press with
 * no dialog open moves the history. A handler that calls `preventDefault()` on the key, before or
 * after this one, takes it instead: the history moves once the event has finished dispatching.
 */
export function useUndoKeys(onUndo: () => void, onRedo: () => void) {
  const latest = useRef({ onUndo, onRedo })
  latest.current = { onUndo, onRedo }
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.defaultPrevented) return
      const key = undoKeyOf(event)
      if (key == null || inTextField(event.target)) return
      const claim = { taken: false }
      preventedByDesk.set(event, claim)
      const preventDefault = event.preventDefault.bind(event)
      event.preventDefault = () => {
        claim.taken = true
        preventDefault()
      }
      preventDefault()
      if (event.repeat || dialogOpen(document)) return
      // A task, not a microtask: a browser runs microtasks between one listener and the next.
      setTimeout(() => {
        if (claim.taken) return
        if (key === 'undo') latest.current.onUndo()
        else latest.current.onRedo()
      })
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [])
}

/** `⌘Z` on a Mac, `Ctrl+Z` elsewhere. */
export function undoShortcutLabel(direction: 'undo' | 'redo', platform: string = navigator.platform): string {
  const mac = /Mac|iPhone|iPad/.test(platform)
  if (mac) return direction === 'undo' ? '⌘Z' : '⇧⌘Z'
  return direction === 'undo' ? 'Ctrl+Z' : 'Ctrl+Shift+Z'
}
