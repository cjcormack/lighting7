import { useCallback, useEffect, useLayoutEffect, useMemo, useState } from 'react'
import { useReused } from '@/hooks/useReused'

/** How far the sheet scrolls sideways before its window of columns is worked out again. */
const STEP_PX = 160
/** How far past each edge of the view columns are drawn, so a step's scroll never shows a gap. */
const MARGIN_PX = 160

interface WindowedColumn<C extends string> {
  key: C
  width: string
  windowed?: boolean
}

/** The scroller's sideways view, its left rounded down to a step. */
interface SidewaysView {
  left: number
  width: number
}

/** A track's width where it is a plain `px` one, or null. */
export function pxOf(width: string): number | null {
  const m = /^\s*(\d+(?:\.\d+)?)px\s*$/.exec(width)
  return m ? Number(m[1]) : null
}

/**
 * The indices of the columns to draw for [view]: every one that is not `windowed`, each windowed one
 * near the view, and those in [keep]. Null, every column, where a width is not a `px` one or the
 * view has no width.
 */
export function columnsInView<C extends string>(
  firstWidth: string,
  columns: readonly WindowedColumn<C>[],
  view: SidewaysView | null,
  keep?: ReadonlySet<C>,
): readonly number[] | null {
  if (view == null || view.width === 0 || !columns.some((c) => c.windowed)) return null
  let left = pxOf(firstWidth)
  if (left == null) return null
  const from = view.left - MARGIN_PX
  const to = view.left + STEP_PX + view.width + MARGIN_PX
  const out: number[] = []
  for (const [index, column] of columns.entries()) {
    const width = pxOf(column.width)
    if (width == null) return null
    if (!column.windowed || keep?.has(column.key) || (left + width > from && left < to)) out.push(index)
    left += width
  }
  return out
}

/** [columnsInView] for a scroller, followed as it scrolls and resizes. */
export function useColumnWindow<C extends string>(
  scrollRef: React.RefObject<HTMLElement | null>,
  firstWidth: string,
  columns: readonly WindowedColumn<C>[],
  keep?: ReadonlySet<C>,
): readonly number[] | null {
  const on = columns.some((c) => c.windowed)
  const [view, setView] = useState<SidewaysView | null>(null)
  const measure = useCallback(() => {
    const el = scrollRef.current
    if (el == null) return
    const left = Math.floor(el.scrollLeft / STEP_PX) * STEP_PX
    const width = el.clientWidth
    setView((prev) => (prev != null && prev.left === left && prev.width === width ? prev : { left, width }))
  }, [scrollRef])

  useLayoutEffect(() => {
    if (on) measure()
  }, [measure, on])
  useEffect(() => {
    const el = scrollRef.current
    if (!on || el == null) return
    el.addEventListener('scroll', measure, { passive: true })
    const resize = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(measure)
    resize?.observe(el)
    return () => {
      el.removeEventListener('scroll', measure)
      resize?.disconnect()
    }
  }, [measure, on, scrollRef])

  return useReused(useMemo(() => columnsInView(firstWidth, columns, view, keep), [columns, firstWidth, keep, view]))
}
