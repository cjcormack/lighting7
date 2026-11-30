import { useSyncExternalStore } from 'react'
import { createSyncStore, windowStorageArea } from '../syncStore'

/**
 * **The prompt book's zoom** (hall-notes plan D14): *Fit*, or a step from 50% to 300% of the fit
 * width. Fit is the page as the pane draws it unzoomed — the pane's width less its gutters, capped
 * at 1000 px — so 100% would be Fit and is not a step of its own; a step scales that width, and
 * above Fit the cap is lifted and the book scrolls sideways.
 *
 * It is this window's (`promptBook.zoom` in `windowStorageArea`): a named desk screen keeps its zoom
 * across a relaunch. The Screens sheet sets it on another window through `windows.viewOptions
 * {zoom}`, and the announce carries it.
 */

export type PromptBookZoom = 'fit' | number

/** The steps either side of Fit, which sits between 90 and 110. */
export const ZOOM_STEPS: readonly number[] = [50, 67, 80, 90, 110, 125, 150, 175, 200, 250, 300]

/** The `viewOptions` key the announce carries and `windows.viewOptions` sets. */
export const VIEW_OPTION_PROMPT_BOOK_ZOOM = 'zoom'

/**
 * Most device pixels one page's canvas holds: 16 M, a 64 MB backing store. A 300% page on a
 * high-density screen is several times that, so past it the page is drawn at a lower density and
 * scaled up rather than exhausting the browser's canvas memory.
 */
export const MAX_PAGE_CANVAS_PIXELS = 16 * 1024 * 1024

/** A stored or sent zoom, narrowed: `'fit'`, or a step as a number or its string. */
export function parseZoom(raw: unknown): PromptBookZoom | null {
  if (raw === 'fit') return 'fit'
  const n = typeof raw === 'number' ? raw : typeof raw === 'string' && raw.trim() !== '' ? Number(raw) : NaN
  return ZOOM_STEPS.includes(n) ? n : null
}

/** The zoom as a multiple of the fit width. */
export function zoomFactor(zoom: PromptBookZoom): number {
  return zoom === 'fit' ? 1 : zoom / 100
}

export function zoomLabel(zoom: PromptBookZoom): string {
  return zoom === 'fit' ? 'Fit' : `${zoom}%`
}

/** One step larger, Fit counting as 100%; the largest step stays put. */
export function zoomIn(zoom: PromptBookZoom): PromptBookZoom {
  const at = zoom === 'fit' ? 100 : zoom
  return ZOOM_STEPS.find((step) => step > at) ?? ZOOM_STEPS[ZOOM_STEPS.length - 1]!
}

/** One step smaller, Fit counting as 100%; the smallest step stays put. */
export function zoomOut(zoom: PromptBookZoom): PromptBookZoom {
  const at = zoom === 'fit' ? 100 : zoom
  return [...ZOOM_STEPS].reverse().find((step) => step < at) ?? ZOOM_STEPS[0]!
}

/** What `⌘+` (or `⌘=`), `⌘−` and `⌘0` set the zoom to from [zoom], or null for any other [key]. */
export function zoomForKey(key: string, zoom: PromptBookZoom): PromptBookZoom | null {
  if (key === '=' || key === '+') return zoomIn(zoom)
  if (key === '-' || key === '_') return zoomOut(zoom)
  if (key === '0') return 'fit'
  return null
}

/** The zoom nearest [percent] of the fit width: Fit where 100% is nearest, else the nearest step. */
export function zoomNearest(percent: number): PromptBookZoom {
  let best: PromptBookZoom = 'fit'
  let bestDistance = Math.abs(Math.log(percent / 100))
  for (const step of ZOOM_STEPS) {
    const distance = Math.abs(Math.log(percent / step))
    if (distance < bestDistance) {
      best = step
      bestDistance = distance
    }
  }
  return best
}

/**
 * The density to draw a [width] × [height] CSS-pixel page at: the screen's [devicePixelRatio], or
 * less where that would put more than [cap] pixels in its canvas.
 */
export function pageDevicePixelRatio(
  width: number,
  height: number,
  devicePixelRatio: number,
  cap: number = MAX_PAGE_CANVAS_PIXELS,
): number {
  const area = width * height
  if (area <= 0) return devicePixelRatio
  return Math.min(devicePixelRatio, Math.sqrt(cap / area))
}

const zoomStore = createSyncStore<PromptBookZoom>({
  key: 'promptBook.zoom',
  fallback: 'fit',
  parse: (parsed) => parseZoom(parsed) ?? 'fit',
  storage: windowStorageArea,
})

export function usePromptBookZoom(): PromptBookZoom {
  return useSyncExternalStore(zoomStore.subscribe, zoomStore.getSnapshot, zoomStore.getServerSnapshot)
}

export function getPromptBookZoom(): PromptBookZoom {
  return zoomStore.getSnapshot()
}

export function setPromptBookZoom(zoom: PromptBookZoom): void {
  zoomStore.set(zoom)
}

/** What a window on the prompt book announces: `{zoom}`. */
export function promptBookViewOptions(zoom: PromptBookZoom): Record<string, string> {
  return { [VIEW_OPTION_PROMPT_BOOK_ZOOM]: String(zoom) }
}

/** A `windows.viewOptions` frame aimed at this window's prompt book: `{zoom}`, ignored when unknown. */
export function applyPromptBookViewOptions(options: Readonly<Record<string, string>>): void {
  const zoom = parseZoom(options[VIEW_OPTION_PROMPT_BOOK_ZOOM])
  if (zoom != null) setPromptBookZoom(zoom)
}

/** Test seam. */
export function resetPromptBookZoomStore(): void {
  zoomStore.reset()
}
