import { createContext, useContext, useEffect, useState } from 'react'
import { KEEP_AWAKE_CLIP } from '@/lib/keepAwakeClip'

/**
 * Keeping a phone's screen on while a phone view is open.
 *
 * - **`lock`**: the Wake Lock API holds a screen lock. Only in a secure context: a remote session,
 *   or `localhost`. Taken again whenever the page comes back into view, since the browser releases
 *   it on hide.
 * - **`fallback`**: over the hall's plain http, where the API is absent, a muted inline video loops
 *   out of sight, started at once and again on the first tap (Safari may hold a play until one).
 *   The foot line does not claim it.
 * - **`none`**: neither is holding.
 */
export type KeepAwake = 'lock' | 'fallback' | 'none'

/** What `PhoneShell` holds, for the line at Phone home's foot. */
export const KeepAwakeContext = createContext<KeepAwake>('none')

export function useKeepAwakeState(): KeepAwake {
  return useContext(KeepAwakeContext)
}

/** The foot line. Only a held lock is claimed; otherwise it says how to keep the screen on. */
export function keepAwakeLine(state: KeepAwake): string {
  return state === 'lock' ? 'Screen stays awake' : 'Set Auto-Lock to Never'
}

function canLock(): boolean {
  return typeof window !== 'undefined' && window.isSecureContext && typeof navigator.wakeLock?.request === 'function'
}

/** Holds the screen on for the life of the caller; mounted once, by `PhoneShell`. */
export function useKeepAwake(): KeepAwake {
  const [state, setState] = useState<KeepAwake>('none')

  useEffect(() => {
    if (typeof document === 'undefined') return
    return canLock() ? holdLock(setState) : playFallback(setState)
  }, [])

  return state
}

function holdLock(setState: (state: KeepAwake) => void): () => void {
  let sentinel: WakeLockSentinel | null = null
  let pending = false
  let disposed = false

  const request = () => {
    if (document.visibilityState !== 'visible' || sentinel != null || pending) return
    pending = true
    navigator.wakeLock.request('screen').then(
      (held) => {
        pending = false
        if (disposed) {
          void held.release()
          return
        }
        sentinel = held
        setState('lock')
        held.addEventListener('release', () => {
          if (sentinel !== held) return
          sentinel = null
          if (!disposed) setState('none')
        })
      },
      () => {
        pending = false
        if (!disposed) setState('none')
      },
    )
  }

  request()
  document.addEventListener('visibilitychange', request)
  return () => {
    disposed = true
    document.removeEventListener('visibilitychange', request)
    void sentinel?.release()
  }
}

function playFallback(setState: (state: KeepAwake) => void): () => void {
  const video = document.createElement('video')
  video.muted = true
  video.loop = true
  video.playsInline = true
  video.setAttribute('playsinline', '')
  video.setAttribute('aria-hidden', 'true')
  video.dataset.keepAwake = ''
  Object.assign(video.style, { position: 'fixed', width: '1px', height: '1px', opacity: '0', pointerEvents: 'none' })
  video.src = KEEP_AWAKE_CLIP
  document.body.appendChild(video)

  const onPlaying = () => setState('fallback')
  const onPause = () => setState('none')
  video.addEventListener('playing', onPlaying)
  video.addEventListener('pause', onPause)

  const play = () => {
    if (document.visibilityState !== 'visible' || !video.paused) return
    // A refusal before a tap is expected; the next tap tries again.
    Promise.resolve(video.play()).catch(() => {})
  }

  play()
  document.addEventListener('pointerdown', play, true)
  document.addEventListener('visibilitychange', play)
  return () => {
    document.removeEventListener('pointerdown', play, true)
    document.removeEventListener('visibilitychange', play)
    video.removeEventListener('playing', onPlaying)
    video.removeEventListener('pause', onPause)
    video.pause()
    video.remove()
  }
}
