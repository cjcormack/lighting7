// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { createSyncStore, windowStorageArea } from './syncStore'
import { WINDOW_NAME_KEY, renameWindow, resetWindowIdentity } from './windowIdentity'

/**
 * `windowStorageArea` (hall-notes plan D13): a named window keeps its settings in `localStorage`
 * under `desk.window.{name}.`, so a desk screen reopened from the tray finds them; a tab whose name
 * was minted keeps `sessionStorage`, as every per-window store did before.
 */

const store = () =>
  createSyncStore<boolean>({
    key: 'cueSheet.paneOpen',
    fallback: true,
    parse: (parsed) => (typeof parsed === 'boolean' ? parsed : true),
    storage: windowStorageArea,
  })

/** A fresh tab booted from [url]: no session storage, no cached identity. */
function boot(url: string) {
  window.sessionStorage.clear()
  resetWindowIdentity()
  window.history.replaceState(null, '', url)
}

beforeEach(() => {
  window.localStorage.clear()
})

afterEach(() => {
  window.sessionStorage.clear()
  window.localStorage.clear()
  resetWindowIdentity()
})

describe('windowStorageArea', () => {
  it('keeps a named window’s setting under its name, across a relaunch', () => {
    boot('/?window=Screen%202')
    store().set(false)
    expect(window.localStorage.getItem('desk.window.Screen 2.cueSheet.paneOpen')).toBe('false')
    expect(window.sessionStorage.getItem('cueSheet.paneOpen')).toBeNull()

    // Closed and reopened from the tray: a new tab, launched with the same name.
    boot('/?window=Screen%202')
    expect(store().getSnapshot()).toBe(false)
  })

  it('keeps an unnamed tab’s setting for the tab alone', () => {
    boot('/projects/1/show')
    store().set(false)
    expect(window.sessionStorage.getItem('cueSheet.paneOpen')).toBe('false')
    expect(window.localStorage.length).toBe(0)

    boot('/projects/1/show')
    expect(store().getSnapshot()).toBe(true)
  })

  it('keeps two named windows apart', () => {
    boot('/?window=Screen%201')
    store().set(false)
    boot('/?window=Screen%202')
    expect(store().getSnapshot()).toBe(true)
    store().set(true)
    boot('/?window=Screen%201')
    expect(store().getSnapshot()).toBe(false)
  })

  it('takes a reloaded named tab’s name from session storage, the parameter long stripped', () => {
    boot('/?window=Screen%201')
    store().set(false)
    resetWindowIdentity()
    window.history.replaceState(null, '', '/projects/1/show')
    expect(window.sessionStorage.getItem(WINDOW_NAME_KEY)).toBe('Screen 1')
    expect(store().getSnapshot()).toBe(false)
  })

  it('moves a minted tab onto its name once it is renamed', () => {
    boot('/projects/1/show')
    renameWindow('Booth')
    store().set(false)
    expect(window.localStorage.getItem('desk.window.Booth.cueSheet.paneOpen')).toBe('false')
  })

  it('copies a named window’s settings under its new name on a rename, replacing what was there', () => {
    boot('/?window=Screen%201')
    store().set(false)
    window.localStorage.setItem('desk.window.Screen 1.promptBook.zoom', '"200"')
    window.localStorage.setItem('desk.window.Booth.cueSheet.paneOpen', 'true')
    window.localStorage.setItem('desk.window.Booth.stale', '1')

    renameWindow('Booth')
    expect(window.localStorage.getItem('desk.window.Booth.cueSheet.paneOpen')).toBe('false')
    expect(window.localStorage.getItem('desk.window.Booth.promptBook.zoom')).toBe('"200"')
    expect(window.localStorage.getItem('desk.window.Booth.stale')).toBeNull()

    // Reloaded under the new name: the window looks the same.
    resetWindowIdentity()
    expect(store().getSnapshot()).toBe(false)
  })

  it('copies a minted tab’s settings under the name it is given', () => {
    boot('/projects/1/show')
    store().set(false)
    window.localStorage.setItem('desk.window.Booth.cueSheet.paneOpen', 'true')

    renameWindow('Booth')
    expect(window.localStorage.getItem('desk.window.Booth.cueSheet.paneOpen')).toBe('false')
    resetWindowIdentity()
    expect(store().getSnapshot()).toBe(false)
  })
})
