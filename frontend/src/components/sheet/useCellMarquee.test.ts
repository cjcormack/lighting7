// @vitest-environment jsdom
import { act, cleanup, renderHook } from '@testing-library/react'
import type React from 'react'
import { afterEach, describe, expect, it } from 'vitest'
import { useCellMarquee } from './useCellMarquee'
import type { CellRef } from './cellSelectionModel'
import type { CellSelection } from './useCellSelection'

afterEach(() => {
  cleanup()
  document.body.replaceChildren()
})

const HEADER = 32
const ROW = 36
const NAME_WIDTH = 100
type Col = 'dimmer' | 'colour'
const COLS: Col[] = ['dimmer', 'colour']
const ROWS = Array.from({ length: 40 }, (_, i) => ({ id: `r${i}` }))

function rectAt(left: number, top: number, width: number, height: number): DOMRect {
  return { left, top, width, height, right: left + width, bottom: top + height, x: left, y: top, toJSON: () => ({}) }
}

/**
 * A 300px-tall scroller at the viewport's origin, with the three marks the marquee reads. The
 * column header sits in the sticky header, so its client rect moves left as the grid scrolls
 * sideways but not as it scrolls down.
 */
function buildScroller() {
  const scroller = document.createElement('div')
  scroller.getBoundingClientRect = () => rectAt(0, 0, 400, 300)
  Object.defineProperty(scroller, 'clientHeight', { value: 300 })
  Object.defineProperty(scroller, 'clientWidth', { value: 400 })
  // jsdom lays nothing out, so it keeps no scroll offset of its own.
  Object.defineProperty(scroller, 'scrollTop', { value: 0, writable: true })
  Object.defineProperty(scroller, 'scrollLeft', { value: 0, writable: true })
  const header = document.createElement('div')
  header.setAttribute('data-grid-header', '')
  header.getBoundingClientRect = () => rectAt(0, 0, 400, HEADER)
  const name = document.createElement('div')
  name.setAttribute('data-grid-name-header', '')
  name.getBoundingClientRect = () => rectAt(0, 0, NAME_WIDTH, HEADER)
  const cols = COLS.map((key, i) => {
    const col = document.createElement('div')
    col.setAttribute('data-column-header', key)
    col.getBoundingClientRect = () => rectAt(NAME_WIDTH + i * 100 - scroller.scrollLeft, 0, 100, HEADER)
    return col
  })
  header.append(name, ...cols)
  const rowsEl = document.createElement('div')
  rowsEl.setPointerCapture = () => {}
  rowsEl.releasePointerCapture = () => {}
  scroller.append(header, rowsEl)
  document.body.append(scroller)
  return { scroller, rowsEl }
}

function pointer(el: HTMLElement, clientX: number, clientY: number, buttons = 1): React.PointerEvent {
  return {
    currentTarget: el,
    target: el,
    clientX,
    clientY,
    button: 0,
    buttons,
    pointerId: 1,
    pointerType: 'mouse',
    shiftKey: false,
    metaKey: false,
    ctrlKey: false,
    preventDefault: () => {},
  } as unknown as React.PointerEvent
}

function setup() {
  const { scroller, rowsEl } = buildScroller()
  let selected: readonly CellRef<Col>[] = []
  const cellSelection = {
    select: (hits: readonly CellRef<Col>[]) => {
      selected = hits
    },
  } as unknown as CellSelection<Col>
  const { result } = renderHook(() =>
    useCellMarquee<Col>({
      scrollRef: { current: scroller },
      rows: ROWS,
      rowHeight: ROW,
      visibleColumns: COLS,
      cellSelection,
      isRowSelected: () => false,
    }),
  )
  return {
    scroller,
    rowsEl,
    result,
    rows: () => [...new Set(selected.map((c) => c.rowId))],
    cols: () => [...new Set(selected.map((c) => c.col))],
  }
}

/** The client y of the middle of row [i] at scroll offset [scrollTop]. */
const rowY = (i: number, scrollTop = 0) => HEADER + i * ROW + ROW / 2 - scrollTop

describe('useCellMarquee', () => {
  it('keeps the rows a drag has scrolled past', () => {
    const { scroller, rowsEl, result, rows } = setup()
    act(() => result.current.onPointerDown(pointer(rowsEl, 150, rowY(1))))
    act(() => result.current.onPointerMove(pointer(rowsEl, 150, rowY(5))))
    expect(rows()).toEqual(['r1', 'r2', 'r3', 'r4', 'r5'])

    // The list scrolls by ten rows under the held drag; the pointer stays where it was.
    scroller.scrollTop = 10 * ROW
    act(() => {
      scroller.dispatchEvent(new Event('scroll'))
    })
    expect(rows()).toEqual(ROWS.slice(1, 16).map((r) => r.id))
  })

  it('stretches across the columns a sideways scroll brings under the pointer', () => {
    const { scroller, rowsEl, result, cols } = setup()
    act(() => result.current.onPointerDown(pointer(rowsEl, 150, rowY(1))))
    act(() => result.current.onPointerMove(pointer(rowsEl, 160, rowY(2))))
    expect(cols()).toEqual(['dimmer'])

    // Scrolled 80px sideways, the press stays on dimmer and the pointer is over colour.
    scroller.scrollLeft = 80
    act(() => {
      scroller.dispatchEvent(new Event('scroll'))
    })
    expect(cols()).toEqual(['dimmer', 'colour'])
  })

  it('does not arm from a scroll alone, with the pointer still', () => {
    const { scroller, rowsEl, result, rows } = setup()
    act(() => result.current.onPointerDown(pointer(rowsEl, 150, rowY(1))))
    scroller.scrollTop = 10 * ROW
    act(() => result.current.onPointerMove(pointer(rowsEl, 150, rowY(1))))
    act(() => {
      scroller.dispatchEvent(new Event('scroll'))
    })
    expect(result.current.dragging).toBe(false)
    expect(rows()).toEqual([])
  })

  it('keeps the band inside the scroller when the pointer is past its far edges', () => {
    const { scroller, rowsEl, result, rows } = setup()
    act(() => result.current.onPointerDown(pointer(rowsEl, 150, rowY(1))))
    act(() => result.current.onPointerMove(pointer(rowsEl, 600, 450)))
    // A band reaching past the content would grow the scroll extent the edge loop chases.
    const band = () => result.current.band as { left: number; top: number; width: number; height: number }
    const bottom = () => band().top + band().height
    expect(bottom()).toBeLessThanOrEqual(scroller.scrollTop + 300 - HEADER)
    expect(band().left + band().width).toBeLessThanOrEqual(400)
    expect(rows()).toEqual(ROWS.slice(1, 8).map((r) => r.id))

    scroller.scrollTop = 10 * ROW
    act(() => {
      scroller.dispatchEvent(new Event('scroll'))
    })
    expect(bottom()).toBeLessThanOrEqual(scroller.scrollTop + 300 - HEADER)
    expect(rows()).toEqual(ROWS.slice(1, 18).map((r) => r.id))
  })

  it('does not select columns hidden behind the sticky name column', () => {
    const { scroller, rowsEl, result, cols } = setup()
    scroller.scrollLeft = 150
    act(() => result.current.onPointerDown(pointer(rowsEl, 300, rowY(1))))
    act(() => result.current.onPointerMove(pointer(rowsEl, 20, rowY(2))))
    // Dimmer (content 100-200) is under the name column; the pointer counts as at its edge.
    expect(cols()).toEqual(['colour'])
  })
})

describe('useCellMarquee over a pinned column', () => {
  type PinCol = 'cue' | 'dimmer' | 'colour'
  const PIN_COLS: PinCol[] = ['cue', 'dimmer', 'colour']

  /** The name column at 0–100, `cue` pinned at 100–180, then `dimmer` and `colour` 100 wide each. */
  function pinnedSetup() {
    const { scroller, rowsEl } = buildScroller()
    const header = scroller.querySelector('[data-grid-header]')!
    header.querySelectorAll('[data-column-header]').forEach((el) => el.remove())
    const cue = document.createElement('div')
    cue.setAttribute('data-column-header', 'cue')
    cue.setAttribute('data-pinned', String(NAME_WIDTH))
    cue.getBoundingClientRect = () => rectAt(NAME_WIDTH, 0, 80, HEADER)
    const scrolled = (['dimmer', 'colour'] as const).map((key, i) => {
      const col = document.createElement('div')
      col.setAttribute('data-column-header', key)
      col.getBoundingClientRect = () => rectAt(NAME_WIDTH + 80 + i * 100 - scroller.scrollLeft, 0, 100, HEADER)
      return col
    })
    header.append(cue, ...scrolled)
    let selected: readonly CellRef<PinCol>[] = []
    const cellSelection = {
      select: (hits: readonly CellRef<PinCol>[]) => {
        selected = hits
      },
    } as unknown as CellSelection<PinCol>
    const { result } = renderHook(() =>
      useCellMarquee<PinCol>({
        scrollRef: { current: scroller },
        rows: ROWS,
        rowHeight: ROW,
        visibleColumns: PIN_COLS,
        cellSelection,
        isRowSelected: () => false,
      }),
    )
    return { scroller, rowsEl, result, cols: () => [...new Set(selected.map((c) => c.col))] }
  }

  it('selects the pinned column a press lands on, not the column scrolled under it', () => {
    const { scroller, rowsEl, result, cols } = pinnedSetup()
    scroller.scrollLeft = 150
    act(() => result.current.onPointerDown(pointer(rowsEl, 120, rowY(1))))
    act(() => result.current.onPointerMove(pointer(rowsEl, 160, rowY(2))))
    expect(cols()).toEqual(['cue'])
    // Drawn where the pinned column is stuck, not off-screen at its content position.
    const band = result.current.band as { left: number; width: number }
    expect(band.left).toBe(120 + 150)
    expect(band.left + band.width).toBe(160 + 150)
  })

  it('counts the pointer under the name column as at the pinned column', () => {
    const { scroller, rowsEl, result, cols } = pinnedSetup()
    scroller.scrollLeft = 150
    act(() => result.current.onPointerDown(pointer(rowsEl, 150, rowY(1))))
    act(() => result.current.onPointerMove(pointer(rowsEl, 20, rowY(2))))
    expect(cols()).toEqual(['cue'])
  })

  it('reaches from a scrolled column back to the pinned one across the columns scrolled out of sight', () => {
    const { scroller, rowsEl, result, cols } = pinnedSetup()
    scroller.scrollLeft = 150
    // Client 200 is content 350, in colour (280–380); dimmer (180–280) is scrolled under the pin.
    act(() => result.current.onPointerDown(pointer(rowsEl, 200, rowY(1))))
    act(() => result.current.onPointerMove(pointer(rowsEl, 205, rowY(2))))
    expect(cols()).toEqual(['colour'])
    act(() => result.current.onPointerMove(pointer(rowsEl, 140, rowY(2))))
    expect(cols()).toEqual(['cue', 'dimmer', 'colour'])
  })
})
