// @vitest-environment jsdom
import { act, cleanup, fireEvent, render } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('@/hooks/useMediaQuery', () => ({ useMediaQuery: () => false }))
vi.mock('@tanstack/react-virtual', () => ({
  useVirtualizer: ({ count, estimateSize }: { count: number; estimateSize: () => number }) => ({
    getTotalSize: () => count * estimateSize(),
    getVirtualItems: () =>
      Array.from({ length: count }, (_, index) => ({ index, key: index, start: index * estimateSize(), size: estimateSize() })),
    scrollToIndex: () => {},
  }),
}))

import { SheetTable } from './SheetTable'
import { columnsInView } from './useColumnWindow'
import { useSheet } from './useSheet'
import type { SheetColumn, SheetRow } from './sheetModel'

/** What a sheet draws again: a row for its own data or its own selection, and only the columns near the view. */

interface Row extends SheetRow {
  values: number[]
}

const FIRST_PX = 100
const COLUMN_PX = 100
const VIEW_PX = 500

const rowsOf = (change?: { id: string; value: number }): Row[] =>
  ['a', 'b', 'c', 'd'].map((id) => ({ id, values: [change?.id === id ? change.value : 0] }))

const columnsOf = (windowed: boolean): SheetColumn<Row, string>[] =>
  Array.from({ length: 20 }, (_, index) => ({
    key: `c${index}`,
    label: `C${index}`,
    width: `${COLUMN_PX}px`,
    pinned: index === 0,
    windowed: windowed && index > 0,
    value: (row: Row) => row.values[0],
    cell: (row: Row) => <span>{row.values[0]}</span>,
  }))
const PLAIN = columnsOf(false)
const WINDOWED = columnsOf(true)

/** Each row's draws since the last [drawsOf]. */
let drawn: string[] = []
const drawsOf = (act: () => void) => {
  drawn = []
  act()
  return [...drawn].sort()
}
const FIRST = {
  label: 'Row',
  width: `${FIRST_PX}px`,
  render: (row: Row) => {
    drawn.push(row.id)
    return row.id
  },
}

let api: ReturnType<typeof useSheet<Row, string>> | null = null

function Harness({ rows, columns = PLAIN, keep }: { rows: Row[]; columns?: SheetColumn<Row, string>[]; keep?: ReadonlySet<string> }) {
  const sheet = useSheet<Row, string>({
    rows,
    columns,
    permission: { entry: true, clear: true },
    copy: () => ({ setTitle: '', clearTitle: '' }),
  })
  api = sheet
  return <SheetTable<Row, string> {...sheet.tableProps} firstColumn={FIRST} keepColumns={keep} />
}

const cellAt = (rowId: string, col: string) => document.querySelector<HTMLElement>(`[data-row-id="${rowId}"] [data-cell="${col}"]`)
const mountedColumns = () => [...document.querySelectorAll('[data-row-id="a"] [data-cell]')].map((c) => c.getAttribute('data-cell'))
const select = (...cells: [string, string][]) =>
  act(() =>
    api!.tableProps.cellSelection.select(
      cells.map(([rowId, col]) => ({ rowId, col })),
      'replace',
    ),
  )

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  api = null
})

describe('a row redraws for its own change', () => {
  it('draws only the rows a selection reaches or leaves, the first one included', () => {
    render(<Harness rows={rowsOf()} />)
    expect(drawsOf(() => select(['b', 'c1']))).toEqual(['b'])
    expect(drawsOf(() => select(['c', 'c1']))).toEqual(['b', 'c'])
    expect(drawsOf(() => act(() => api!.tableProps.cellSelection.clear()))).toEqual(['c'])
    expect(drawsOf(() => act(() => api!.setRows(['d'])))).toEqual(['d'])
  })

  it('draws only the row whose data changed, however the list was rebuilt', () => {
    const { rerender } = render(<Harness rows={rowsOf()} />)
    expect(drawsOf(() => rerender(<Harness rows={rowsOf()} />))).toEqual([])
    expect(drawsOf(() => rerender(<Harness rows={rowsOf({ id: 'c', value: 7 })} />))).toEqual(['c'])
    expect(cellAt('c', 'c0')?.textContent).toBe('7')
  })
})

describe('a cell whose column says what it draws of its row', () => {
  it('redraws for its own value alone, and writes to the row as it is now', () => {
    interface Pair extends SheetRow {
      left: number
      right: number
    }
    const cells: string[] = []
    const wrote: Pair[] = []
    const column = (key: 'left' | 'right'): SheetColumn<Pair, string> => ({
      key,
      label: key,
      width: '100px',
      value: (row) => row[key],
      sameRow: (before, now) => before[key] === now[key],
      cell: (row, props) => {
        cells.push(`${row.id}.${key}`)
        return <button type="button" onClick={() => props.onCommit(row[key] + 1)}>{`${row.id} ${key}`}</button>
      },
      write: (rows) => {
        wrote.push(...rows)
        return true
      },
    })
    const columns = [column('left'), column('right')]
    const first = { label: 'Row', width: '100px', render: (row: Pair) => row.id }
    function Pairs({ rows }: { rows: Pair[] }) {
      const sheet = useSheet<Pair, string>({ rows, columns, permission: { entry: true, clear: true }, copy: () => ({ setTitle: '', clearTitle: '' }) })
      return <SheetTable<Pair, string> {...sheet.tableProps} firstColumn={first} />
    }
    const { rerender, getByText } = render(<Pairs rows={[{ id: 'a', left: 0, right: 0 }, { id: 'b', left: 0, right: 0 }]} />)
    cells.length = 0
    rerender(<Pairs rows={[{ id: 'a', left: 0, right: 5 }, { id: 'b', left: 0, right: 0 }]} />)
    expect(cells).toEqual(['a.right'])
    fireEvent.click(getByText('a left'))
    expect(wrote).toEqual([{ id: 'a', left: 0, right: 5 }])
  })
})

describe('columnsInView', () => {
  const columns = [
    { key: 'pin', width: '100px' },
    ...Array.from({ length: 10 }, (_, i) => ({ key: `w${i}`, width: '200px', windowed: true })),
    { key: 'last', width: '100px' },
  ]

  it('keeps every plain column, and the windowed ones near the view', () => {
    expect(columnsInView('100px', columns, { left: 0, width: 400 })).toEqual([0, 1, 2, 3, 11])
    expect(columnsInView('100px', columns, { left: 1600, width: 400 })).toEqual([0, 7, 8, 9, 10, 11])
    expect(columnsInView('100px', columns, { left: 1600, width: 400 }, new Set(['w0']))).toContain(1)
  })

  it('draws every column where it cannot tell which are in view', () => {
    expect(columnsInView('100px', columns, null)).toBeNull()
    expect(columnsInView('100px', columns, { left: 0, width: 0 })).toBeNull()
    expect(columnsInView('minmax(100px, 1fr)', columns, { left: 0, width: 400 })).toBeNull()
    expect(columnsInView('100px', [{ key: 'a', width: '1fr', windowed: true }], { left: 0, width: 400 })).toBeNull()
  })
})

describe('columns out of view', () => {
  const scroller = () => document.querySelector<HTMLElement>('[data-sheet-scroller]')!
  const scrollTo = (left: number) =>
    act(() => {
      scroller().scrollLeft = left
      fireEvent.scroll(scroller())
    })

  beforeEach(() => {
    vi.spyOn(Element.prototype, 'clientWidth', 'get').mockReturnValue(VIEW_PX)
    vi.spyOn(Element.prototype, 'clientHeight', 'get').mockReturnValue(400)
    // Rows of 36px under a 30px header; the first column and c0 stay put as the rest scroll.
    vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (this: Element) {
      const at = (left: number, width: number, top = 0, height = 30) =>
        ({ left, top, width, height, right: left + width, bottom: top + height, x: left, y: top, toJSON: () => ({}) }) as DOMRect
      if (this.hasAttribute('data-grid-name-header')) return at(0, FIRST_PX)
      const col = this.getAttribute('data-column-header') ?? this.getAttribute('data-cell')
      if (col == null) return at(0, VIEW_PX, 0, this.hasAttribute('data-grid-header') ? 30 : 400)
      const index = Number(col.slice(1))
      const left = FIRST_PX + index * COLUMN_PX - (index === 0 ? 0 : scroller().scrollLeft)
      const row = this.closest('[data-row-id]')?.getAttribute('data-row-id')
      return row == null ? at(left, COLUMN_PX) : at(left, COLUMN_PX, 30 + 'abcd'.indexOf(row) * 36, 36)
    })
  })

  it('mounts the cells near the view, and every header', () => {
    render(<Harness rows={rowsOf()} columns={WINDOWED} />)
    expect(mountedColumns()).toEqual(['c0', 'c1', 'c2', 'c3', 'c4', 'c5', 'c6', 'c7'])
    expect(document.querySelectorAll('[data-column-header]')).toHaveLength(20)
    scrollTo(1500)
    expect(mountedColumns()[0]).toBe('c0')
    expect(mountedColumns()).toContain('c15')
    expect(mountedColumns()).not.toContain('c5')
    // In its own track, whatever is missing before it.
    expect(cellAt('a', 'c15')!.style.gridColumn).toBe('17')
  })

  it('redraws nothing for a scroll that brings no column near', () => {
    render(<Harness rows={rowsOf()} columns={WINDOWED} />)
    expect(drawsOf(() => scrollTo(100))).toEqual([])
  })

  it('keeps a column it is asked to', () => {
    render(<Harness rows={rowsOf()} columns={WINDOWED} keep={new Set(['c18'])} />)
    expect(cellAt('a', 'c18')).not.toBeNull()
  })

  it('keeps a selection in a column that scrolls away', () => {
    render(<Harness rows={rowsOf()} columns={WINDOWED} />)
    select(['a', 'c2'])
    scrollTo(1500)
    expect(cellAt('a', 'c2')).toBeNull()
    expect(api!.cellCount).toBe(1)
    scrollTo(0)
    expect(cellAt('a', 'c2')!.className).toContain('after:ring')
  })

  it('walks the arrow keys onto columns that are not mounted, scrolling to each', () => {
    render(<Harness rows={rowsOf()} columns={WINDOWED} />)
    act(() => {
      const at = { rowId: 'a', col: 'c7' }
      api!.tableProps.cellSelection.place([at], { anchor: at, head: at })
    })
    expect(cellAt('a', 'c8')).toBeNull()
    fireEvent.keyDown(document.body, { key: 'ArrowRight' })
    expect(api!.tableProps.cellSelection.cells).toEqual([{ rowId: 'a', col: 'c8' }])
    // c8 is 900..1000 in the sheet, and the view 500 wide.
    expect(scroller().scrollLeft).toBe(500)
    fireEvent.scroll(scroller())
    expect(cellAt('a', 'c8')).not.toBeNull()
  })

  it('drags a selection across columns that were not mounted when it began', () => {
    render(<Harness rows={rowsOf()} columns={WINDOWED} />)
    const row = document.querySelector('[data-row-id="a"]')!
    fireEvent.pointerDown(cellAt('a', 'c1')!, { button: 0, clientX: 250, clientY: 40 })
    fireEvent.pointerMove(row, { buttons: 1, clientX: 450, clientY: 60 })
    scrollTo(1500)
    fireEvent.pointerUp(row, { clientX: 450, clientY: 60 })
    const cols = api!.tableProps.cellSelection.cells.filter((c) => c.rowId === 'a').map((c) => c.col)
    expect(cols).toEqual(Array.from({ length: 18 }, (_, i) => `c${i + 1}`))
  })
})
