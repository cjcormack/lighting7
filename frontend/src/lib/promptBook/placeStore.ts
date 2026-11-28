import type { Place } from './bookmarks'

/**
 * The place the book is being read at, kept outside React state: the viewer writes it on every
 * scroll frame and only the breadcrumb reads it (`useSyncExternalStore`), so the page around them
 * does not re-render as the book scrolls.
 */
export interface PlaceStore {
  get: () => Place | null
  set: (place: Place) => void
  subscribe: (listener: () => void) => () => void
}

export function createPlaceStore(): PlaceStore {
  let current: Place | null = null
  const listeners = new Set<() => void>()
  return {
    get: () => current,
    set: (place) => {
      if (current != null && current.page === place.page && current.y === place.y) return
      current = place
      listeners.forEach((l) => l())
    },
    subscribe: (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
  }
}
