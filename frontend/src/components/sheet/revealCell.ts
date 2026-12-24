import { useEffect } from 'react'
import type { CellRef, RowId } from './cellSelectionModel'

/** How many frames a reveal waits for a virtualised row to render before giving up. */
const REVEAL_FRAMES = 6

/**
 * Scroll [scroller] the least distance that shows [cell] whole, clear of the sticky header row, the
 * sticky first column and any pinned columns beside it — the arrow keys' scroll, as a spreadsheet's is: nothing moves while the
 * cell is already in view, and a step off an edge scrolls by about one cell.
 *
 * Answers false when the cell's row is not in the DOM (virtualised away), so the caller can ask the
 * virtualiser for it first. A column out of view is not mounted either (`SheetColumn.windowed`): its
 * header says where it lies, and the scroll mounts it. Read through the grid's addressing contract — `data-row-id`,
 * `data-cell`, `data-grid-header` — which `SheetTable` and `FixturesTable` both hang, so the two
 * tables reveal a cell alike; a row id carries operator-typed names, hence `CSS.escape`, as
 * `useCellEditorRequests` does. The sticky column is the header's **first child**, not
 * `[data-grid-name-header]`: that mark is hung only where the sheet selects rows, and the DMX
 * sheet's 48px row head is sticky all the same. Pinned columns (`SheetColumn.pinned`) mark their
 * header cells `data-pinned`, and the clearance runs to the last one's right edge; a pinned cell is
 * always in view sideways, so it only ever scrolls up or down.
 */
export function revealCellInScroller(scroller: HTMLElement, cell: CellRef<string>): boolean {
  const row = scroller.querySelector(`[data-row-id="${CSS.escape(cell.rowId)}"]`)
  const element = row?.querySelector(`[data-cell="${CSS.escape(cell.col)}"]`) ?? null
  const across = element ?? scroller.querySelector(`[data-column-header="${CSS.escape(cell.col)}"]`)
  if (row == null || across == null) return false
  const box = scroller.getBoundingClientRect()
  const header = scroller.querySelector('[data-grid-header]')
  let left = box.left + (header?.firstElementChild?.getBoundingClientRect().width ?? 0)
  for (const pinned of header?.querySelectorAll('[data-pinned]') ?? []) {
    left = Math.max(left, pinned.getBoundingClientRect().right)
  }
  const down = (element ?? row).getBoundingClientRect()
  const rect = across.getBoundingClientRect()
  const { top, bottom } = rowBand(scroller)
  const right = box.left + scroller.clientWidth
  if (down.top < top) scroller.scrollTop -= top - down.top
  else if (down.bottom > bottom) scroller.scrollTop += down.bottom - bottom
  if (across.hasAttribute('data-pinned')) return true
  if (rect.left < left) scroller.scrollLeft -= left - rect.left
  else if (rect.right > right) scroller.scrollLeft += rect.right - right
  return true
}

export interface BandOptions {
  /** Sticky headings inside the scroller; one stuck at the top covers the band beneath it. */
  stickySelector?: string
}

/**
 * Where a row shows whole in [scroller]: below its sticky header, and below any [stickySelector]
 * heading stuck over its top, above a horizontal scrollbar.
 */
export function rowBand(scroller: HTMLElement, { stickySelector }: BandOptions = {}): { top: number; bottom: number } {
  const box = scroller.getBoundingClientRect()
  const header = scroller.querySelector('[data-grid-header]')
  let top = box.top + (header?.getBoundingClientRect().height ?? 0)
  if (stickySelector != null) {
    for (const heading of scroller.querySelectorAll(stickySelector)) {
      const rect = heading.getBoundingClientRect()
      if (rect.top <= top + 1 && rect.bottom > top) top = rect.bottom
    }
  }
  return { top, bottom: box.top + scroller.clientHeight }
}

/** Whether [row] shows whole in [scroller]. */
export function rowInView(row: Element, scroller: HTMLElement, options?: BandOptions): boolean {
  const { top, bottom } = rowBand(scroller, options)
  const rect = row.getBoundingClientRect()
  return rect.top >= top && rect.bottom <= bottom
}

/**
 * Scroll [scroller] so [el] sits in the middle of its band, or at the band's top when [el] is taller
 * than the band, so a tall card is read from its start.
 */
export function centreInScroller(scroller: HTMLElement, el: Element, options?: BandOptions): void {
  const { top, bottom } = rowBand(scroller, options)
  const rect = el.getBoundingClientRect()
  const room = bottom - top
  scroller.scrollTop += rect.top - top - (rect.height > room ? 0 : (room - rect.height) / 2)
}

/**
 * The tables' half of a reveal request: show [request] once, then report it done. A cell whose row
 * is virtualised away is scrolled to by the virtualiser (`align: 'auto'`, the least move) and
 * revealed once the row has rendered — asked again each frame, up to `REVEAL_FRAMES`, because the
 * virtualiser renders the row from its own scroll listener and one frame is not a promise.
 */
export function useRevealCell(
  scrollRef: React.RefObject<HTMLElement | null>,
  rowIds: readonly RowId[],
  scrollToIndex: (index: number) => void,
  request: CellRef<string> | null | undefined,
  onDone: (() => void) | undefined,
): void {
  useEffect(() => {
    if (request == null) return
    const scroller = scrollRef.current
    if (scroller == null) return
    if (revealCellInScroller(scroller, request)) {
      onDone?.()
      return
    }
    const index = rowIds.indexOf(request.rowId)
    if (index < 0) {
      onDone?.()
      return
    }
    scrollToIndex(index)
    // Reported done only once the frames have run: reporting first would clear the request, and
    // this effect's cleanup would cancel the frame that was about to reveal it.
    let frame = 0
    let tries = 0
    const attempt = () => {
      tries += 1
      const current = scrollRef.current
      if ((current != null && revealCellInScroller(current, request)) || tries >= REVEAL_FRAMES) {
        onDone?.()
        return
      }
      frame = requestAnimationFrame(attempt)
    }
    frame = requestAnimationFrame(attempt)
    return () => cancelAnimationFrame(frame)
  }, [request, rowIds, scrollRef, scrollToIndex, onDone])
}
