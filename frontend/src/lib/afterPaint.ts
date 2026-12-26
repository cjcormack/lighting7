/** The most a frame is waited for: a covered window may draw none. */
const NO_FRAME_AFTER_MS = 100

/** Resolves once the browser has painted what is drawn now, or at once where the page is hidden or becomes so. */
export function afterPaint(): Promise<void> {
  if (document.visibilityState === 'hidden') return Promise.resolve()
  return new Promise((resolve) => {
    const done = () => {
      document.removeEventListener('visibilitychange', onVisibility)
      clearTimeout(timer)
      resolve()
    }
    const onVisibility = () => {
      if (document.visibilityState === 'hidden') done()
    }
    document.addEventListener('visibilitychange', onVisibility)
    const timer = setTimeout(done, NO_FRAME_AFTER_MS)
    requestAnimationFrame(() => setTimeout(done, 0))
  })
}
