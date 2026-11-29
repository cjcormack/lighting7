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

/** The places at the viewport's top and foot. */
export interface Viewport {
  top: Place
  bottom: Place
}

/** The viewport the book shows, kept outside React state as [PlaceStore] is: only the strip reads it. */
export interface ViewportStore {
  get: () => Viewport | null
  set: (top: Place, bottom: Place) => void
  subscribe: (listener: () => void) => () => void
}

export function createViewportStore(): ViewportStore {
  let current: Viewport | null = null
  const listeners = new Set<() => void>()
  const same = (a: Place, b: Place) => a.page === b.page && a.y === b.y
  return {
    get: () => current,
    set: (top, bottom) => {
      if (current != null && same(current.top, top) && same(current.bottom, bottom)) return
      current = { top, bottom }
      listeners.forEach((l) => l())
    },
    subscribe: (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
  }
}
