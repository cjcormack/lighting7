// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, renderHook } from '@testing-library/react'
import { keepAwakeLine, useKeepAwake } from './useKeepAwake'

/**
 * Keep-awake: a screen lock where the context is secure, a looping muted
 * video where it is not, and the foot line claims only the lock.
 */

class FakeSentinel extends EventTarget {
  released = false
  async release() {
    this.released = true
    this.dispatchEvent(new Event('release'))
  }
}

const secure = { value: false }
let sentinels: FakeSentinel[] = []
const play = vi.fn()

beforeEach(() => {
  sentinels = []
  secure.value = false
  Object.defineProperty(window, 'isSecureContext', { configurable: true, get: () => secure.value })
  Object.defineProperty(navigator, 'wakeLock', {
    configurable: true,
    value: {
      request: vi.fn(async () => {
        const sentinel = new FakeSentinel()
        sentinels.push(sentinel)
        return sentinel
      }),
    },
  })
  play.mockReset()
  play.mockResolvedValue(undefined)
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockImplementation(play)
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {})
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('useKeepAwake', () => {
  it('holds a screen lock in a secure context, and takes it again on coming back into view', async () => {
    secure.value = true
    const { result, unmount } = renderHook(() => useKeepAwake())
    await act(async () => {})
    expect(result.current).toBe('lock')
    expect(document.querySelector('video')).toBeNull()

    // The browser lets go on hide; the page takes it back when it shows again.
    await act(async () => sentinels[0].release())
    expect(result.current).toBe('none')
    await act(async () => {
      document.dispatchEvent(new Event('visibilitychange'))
    })
    expect(sentinels).toHaveLength(2)
    expect(result.current).toBe('lock')

    unmount()
    expect(sentinels[1].released).toBe(true)
  })

  it('takes one lock when the page hides and shows while the first request is pending', async () => {
    secure.value = true
    let resolveFirst: (sentinel: FakeSentinel) => void = () => {}
    const request = vi.mocked(navigator.wakeLock.request)
    request.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolveFirst = (sentinel) => {
            sentinels.push(sentinel)
            resolve(sentinel as unknown as WakeLockSentinel)
          }
        }),
    )
    const { result, unmount } = renderHook(() => useKeepAwake())
    document.dispatchEvent(new Event('visibilitychange'))
    expect(request).toHaveBeenCalledTimes(1)

    await act(async () => resolveFirst(new FakeSentinel()))
    expect(result.current).toBe('lock')
    expect(sentinels).toHaveLength(1)

    unmount()
    expect(sentinels[0].released).toBe(true)
  })

  it('releases a lock that arrives after unmount', async () => {
    secure.value = true
    let resolveFirst: (sentinel: FakeSentinel) => void = () => {}
    vi.mocked(navigator.wakeLock.request).mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolveFirst = (sentinel) => {
            sentinels.push(sentinel)
            resolve(sentinel as unknown as WakeLockSentinel)
          }
        }),
    )
    const { unmount } = renderHook(() => useKeepAwake())
    unmount()
    await act(async () => resolveFirst(new FakeSentinel()))
    expect(sentinels[0].released).toBe(true)
  })

  it('loops a muted inline video over plain http, and plays it again on a tap', async () => {
    const { result, unmount } = renderHook(() => useKeepAwake())
    const video = document.querySelector<HTMLVideoElement>('video[data-keep-awake]')
    expect(video).not.toBeNull()
    expect(video!.muted).toBe(true)
    expect(video!.loop).toBe(true)
    expect(video!.hasAttribute('playsinline')).toBe(true)
    expect(video!.src.startsWith('data:video/mp4;base64,')).toBe(true)
    expect(play).toHaveBeenCalledTimes(1)
    expect(result.current).toBe('none')

    fireEvent.pointerDown(document.body)
    expect(play).toHaveBeenCalledTimes(2)
    act(() => {
      video!.dispatchEvent(new Event('playing'))
    })
    expect(result.current).toBe('fallback')

    unmount()
    expect(document.querySelector('video')).toBeNull()
  })

  it('claims only a held lock at Phone home’s foot', () => {
    expect(keepAwakeLine('lock')).toBe('Screen stays awake')
    expect(keepAwakeLine('fallback')).toBe('Set Auto-Lock to Never')
    expect(keepAwakeLine('none')).toBe('Set Auto-Lock to Never')
  })
})
