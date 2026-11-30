import { givenWindowName, onWindowRename } from './windowIdentity'

/**
 * A module-level, localStorage-backed value that every reader sees the same version of.
 *
 * `usePersistentState` deliberately does not do this: it reads its key once in a `useState`
 * initialiser and never listens for changes, so two components sharing a key hold two snapshots and
 * drift apart the moment one of them writes. That is fine for a preference with one mounted owner
 * and wrong for one with two — which is how the programmer's fade time came to reach the picker but
 * not the ShowBar's Blind, and why the stage vis source became a store before it.
 *
 * The shape is the `useSyncExternalStore` contract plus a persisted read: the value is parsed
 * lazily on first read, written back JSON-encoded on every set, and every storage access is
 * wrapped — `localStorage` throws on quota exhaustion and in some private-browsing modes, and a UI
 * preference is never worth taking the app down for.
 *
 * `parse` narrows rather than casts, because a value written by a later build (or junk typed into
 * devtools) must not reach code that has no case for it. It receives the already-`JSON.parse`d
 * value and returns the fallback for anything it doesn't recognise.
 *
 * Each caller declares its own `use…` hook over `subscribe` / `getSnapshot` — the factory can't,
 * because a hook has to be named for the linter to check it as one.
 */
/** What a store reads and writes its one key through. */
export type StorageArea = Pick<Storage, 'getItem' | 'setItem'>

/** The default storage area: shared by every tab of the origin. */
export const localStorageArea = (): Storage => window.localStorage

/** One area per tab, surviving a reload of that tab and nothing else. */
export const sessionStorageArea = (): Storage => window.sessionStorage

/** The `localStorage` prefix a named window's settings are kept under: `desk.window.{name}.{key}`. */
export const windowSettingPrefix = (name: string): string => `desk.window.${name}.`

/**
 * **A named window's area** (hall-notes plan D13): `localStorage` under the window's name, so
 * *Screen 2* closed and reopened from the tray finds its settings again, where `sessionStorage`
 * died with the tab. A tab whose name was minted rather than given keeps `sessionStorage`: its name
 * is not one anything will open again. The name is read at each access, so a store first read after
 * `main.tsx` has taken `?window=` sees it.
 *
 * The area is the *name's*, not the tab's: two open windows given the same name share one set of
 * settings, and each reads the other's writes on its next load. A rename copies this window's
 * settings under the new name, replacing whatever was kept there ([carryWindowSettings]).
 */
export function windowStorageArea(): StorageArea {
  const name = givenWindowName()
  if (name == null) return window.sessionStorage
  const prefix = windowSettingPrefix(name)
  const local = window.localStorage
  return {
    getItem: (key) => local.getItem(prefix + key),
    setItem: (key, value) => local.setItem(prefix + key, value),
  }
}

/** Each window-scoped store's current value, by key, captured for a rename. */
const windowStores = new Map<string, () => () => void>()

/**
 * A rename's carry: the window's settings under the old name — every `localStorage` key under a
 * given name's prefix, then every loaded store's current value over them — replace whatever the
 * new name held, so the window looks the same after a rename and a reload.
 */
function carryWindowSettings(): () => void {
  const from = givenWindowName()
  const kept = from == null ? [] : prefixedEntries(windowSettingPrefix(from))
  const writes = [...windowStores.values()].map((capture) => capture())
  return () => {
    const to = givenWindowName()
    if (to == null) return
    const prefix = windowSettingPrefix(to)
    try {
      for (const [key] of prefixedEntries(prefix)) window.localStorage.removeItem(prefix + key)
      for (const [key, value] of kept) window.localStorage.setItem(prefix + key, value)
    } catch {
      // Storage unavailable — the stores' writes below still try.
    }
    for (const write of writes) write()
  }
}

function prefixedEntries(prefix: string): [string, string][] {
  if (typeof window === 'undefined') return []
  try {
    const local = window.localStorage
    const entries: [string, string][] = []
    for (let i = 0; i < local.length; i++) {
      const full = local.key(i)
      if (full == null || !full.startsWith(prefix)) continue
      const value = local.getItem(full)
      if (value != null) entries.push([full.slice(prefix.length), value])
    }
    return entries
  } catch {
    return []
  }
}

onWindowRename(carryWindowSettings)

export interface SyncStore<T> {
  /** `useSyncExternalStore`'s first argument. */
  subscribe: (onStoreChange: () => void) => () => void
  /** The current value, read from storage on first call and cached after. */
  getSnapshot: () => T
  /** `useSyncExternalStore`'s server snapshot — always the fallback. */
  getServerSnapshot: () => T
  /** Store a new value and re-render every reader. A no-op when it hasn't changed. */
  set: (next: T) => void
  /** Test seam: drop the cached value and any listeners so each test starts clean. */
  reset: () => void
}

export function createSyncStore<T>({
  key,
  fallback,
  parse,
  storage = localStorageArea,
}: {
  key: string
  fallback: T
  /** Narrow the parsed JSON, returning the fallback for anything unrecognised. */
  parse: (parsed: unknown) => T
  /**
   * Which storage area holds the key: `localStorage` by default, which every existing store means.
   * A *per-tab* fact — follow/local, the window's name (multi-screen plan D8, D10) — passes
   * `sessionStorageArea`: `localStorage` is one value per origin per profile, and the two desk
   * screens are two windows of one profile, so a per-window flag kept there would be one flag for
   * both. A thunk rather than the area itself, so a module can be imported where `window` does not
   * exist (a node-environment test) without touching storage at import time. A setting a named
   * window should keep across a relaunch passes [windowStorageArea].
   */
  storage?: () => StorageArea
}): SyncStore<T> {
  // `hasRead` rather than `current == null` as the "not read yet" sentinel. A store whose value is
  // legitimately `null` — `lib/buskPageFollow.ts`'s tri-state flag and its local page are the first
  // — would otherwise re-read and re-parse storage on *every* `getSnapshot`, which
  // `useSyncExternalStore` calls on every render and every notification. That is the whole life of
  // a window that never unlinks, and it quietly breaks the "cached after" contract above.
  let current: T = fallback
  let hasRead = false
  const listeners = new Set<() => void>()

  function readStored(): T {
    if (typeof window === 'undefined') return fallback
    try {
      const raw = storage().getItem(key)
      if (raw == null) return fallback
      return parse(JSON.parse(raw))
    } catch {
      // Absent, unparseable, or written by an incompatible build.
      return fallback
    }
  }

  function getSnapshot(): T {
    if (!hasRead) {
      current = readStored()
      hasRead = true
    }
    return current
  }

  if (storage === windowStorageArea) {
    windowStores.set(key, () => {
      const value = getSnapshot()
      return () => {
        try {
          storage().setItem(key, JSON.stringify(value))
        } catch {
          // Storage unavailable — the in-memory value still works.
        }
      }
    })
  }

  return {
    subscribe(onStoreChange) {
      listeners.add(onStoreChange)
      return () => listeners.delete(onStoreChange)
    },
    getSnapshot,
    getServerSnapshot: () => fallback,
    set(next) {
      if (getSnapshot() === next) return
      current = next
      hasRead = true
      try {
        storage().setItem(key, JSON.stringify(next))
      } catch {
        // Quota exhausted or storage unavailable — the in-memory value still works.
      }
      listeners.forEach((fn) => fn())
    },
    reset() {
      current = fallback
      hasRead = false
      listeners.clear()
    },
  }
}
