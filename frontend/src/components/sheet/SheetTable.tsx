import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useVirtualizer } from '@tanstack/react-virtual'
import {
  DndContext,
  KeyboardSensor,
  PointerSensor,
  closestCenter,
  useSensor,
  useSensors,
  type DragEndEvent,
  type DragOverEvent,
  type DragStartEvent,
} from '@dnd-kit/core'
import { SortableContext, useSortable, verticalListSortingStrategy } from '@dnd-kit/sortable'
import { ArrowDown, ArrowUp, GripVertical, Pencil } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'
import { cn } from '@/lib/utils'
import { useScrollEdges } from '@/hooks/useScrollEdges'
import { useReused } from '@/hooks/useReused'
import { useStableCallback } from '@/hooks/useStableCallback'
import { cellSelectionClass } from './cellSelection'
import { describeCellScope, type CellClickEvent, type CellRef, type RowId } from './cellSelectionModel'
import { useCellMarquee } from './useCellMarquee'
import type { CellSelection } from './useCellSelection'
import { useRevealCell } from './revealCell'
import { pxOf, useColumnWindow } from './useColumnWindow'
import type { CellOpenRequest } from './useCellEditorRequests'
import { batchLabelOf, moveRows, takesValue, type SheetCellProps, type SheetColumn, type SheetColumnGroup, type SheetRow } from './sheetModel'

const POINTER_SENSOR_OPTIONS = { activationConstraint: { distance: 5 } }

/** Every row of every sheet is 36px, the DMX sheet's 56 — see `rowHeight`. */
export const SHEET_ROW_HEIGHT = 36
import {
  SHEET_DIVIDER_CLASS,
  SHEET_HEADER_CELL_CLASS,
  SHEET_HEADER_ROW_CLASS,
  SHEET_ROW_CLASS,
  SHEET_SCROLLER_CLASS,
  SHEET_STICKY_CELL_CLASS,
} from './sheetFrame'

/**
 * What a row hands its grip: dnd-kit's activator, spread onto the handle button.
 *
 * `attributes` and `listeners` go on the **handle** rather than the row, which is what makes the
 * drag handle-based — a press anywhere else on the row is still a selection or a marquee.
 */
export interface SheetDragHandle {
  ref: (el: HTMLElement | null) => void
  listeners: Record<string, unknown>
  attributes: Record<string, unknown>
  isDragging: boolean
  /** While dragging, how many other rows travel with this one (`rowDrag.group`) — its **+n**. */
  carrying?: number
}

export interface SheetTableProps<Row extends SheetRow, C extends string> {
  rows: readonly Row[]
  columns: readonly SheetColumn<Row, C>[]
  /**
   * The sticky first column: its header label, its track, what it draws for a row, and whether a
   * drag from it selects rows. The DMX sheet's row head is a label only — that grid is all cells,
   * so it has no row axis and a press on the head is a press on nothing.
   */
  firstColumn: {
    label: string
    width: string
    render: (row: Row, selected: boolean) => React.ReactNode
    /**
     * Open the row's record — the patch editor, a library record's sheet. Given, the column draws a
     * **pencil** after [render] (shown on hover, focus and selection) and a sheet mounting
     * `useSheet` with the same callback as `onOpenRow` opens it from **⏎ over one row** too
     * (library-sheets plan D4). The patch list hand-rolled this pencil until the library sheets.
     */
    onOpen?: (row: Row) => void
    /** The pencil's accessible name and tooltip — `Edit Front PAR`. Defaults to `Open`. */
    openLabel?: (row: Row) => string
  }
  /**
   * The sheet has a row axis: a click or a drag on the first column selects rows, and the first
   * column hangs `data-grid-name-header`. `useSheet`'s `tableProps` carries it from the one place a
   * surface states it — `useSheet`'s own `selectsRows`, which also decides whether ⌘A and ↑ / ↓
   * are heard — so the pointer and the keyboard cannot disagree about whether rows are selectable.
   * False is the DMX sheet, where every press is a cell press. Defaults to true.
   */
  selectsRows?: boolean
  /** The height of every row, dividers included. 36 everywhere but the DMX sheet's 56. */
  rowHeight?: number
  /** Below this the table needs its columns' minimum widths; the sum of the tracks' floors. */
  minWidth?: string
  isSelected: (id: RowId) => boolean
  /** First-column click — the caller derives the intent from the mouse event. */
  onRowClick: (id: RowId, e: React.MouseEvent) => void
  /** A click landed on this cell: the caller selects the one cell. */
  onBeginCellEdit: (row: Row, col: C, event?: CellClickEvent) => void
  /** A cell's editor committed: the caller fans it over the selection. */
  onCellCommit: (row: Row, col: C, value: unknown) => void
  /** How many rows a commit from this cell lands on. */
  batchCountFor: (row: Row, col: C) => number
  /** Those rows, in visible order — for an editor that previews its landing. */
  batchRowsFor: (row: Row, col: C) => readonly Row[]
  /** The batch's skipped rows as a read-out sentence, or null — `SheetCellProps.skipped`. */
  skippedFor?: (row: Row, col: C) => string | null
  /**
   * What a row is called on this sheet — `cue`, `fixture`, `channel` — for the editors' label
   * line (`SheetCellProps.batchLabel`). Defaults to `row`.
   */
  batchNoun?: string
  /** The surface has made this cell inert — a locked show, an offline desk. */
  cellDisabled?: (row: Row, col: C) => boolean
  /** Classes on the whole row, a divider's too — the cue sheet's live green and next blue, a fixture's colour (`tagClass`). */
  rowClass?: (row: Row) => string | undefined
  /**
   * Reorder rows by dragging a grip in the first column. Present makes this sheet sortable; the
   * grip is drawn (and the drag armed) only while [enabled], so a surface with a read-only mode
   * keeps the `DndContext` mounted and turns the rows off through dnd-kit's own `disabled` — see
   * `StackDetail`, which learned that unmounting the context breaks every row instead.
   *
   * `onReorder` gets **every** row id in its new order, dividers included: on the cue sheet a
   * separator is a row of the stack like any other and moves with them.
   */
  rowDrag?: {
    enabled: boolean
    onReorder: (ids: RowId[]) => void
    /** False pins a row in place: no grip, no drag, and no drop onto it. */
    canDrag?: (row: Row) => boolean
    /**
     * The rows that travel with [activeId] when it is dragged, itself included — asked once, as the
     * drag starts. Absent, or answering one row, is the single-row drag. The group lands together,
     * in row order, where the dragged row would (`moveRows`); its other rows dim while it moves, the
     * dragged row carries **+n** and a line marks the landing.
     */
    group?: (activeId: RowId) => readonly RowId[]
  }
  cellSelection: CellSelection<C>
  onRowMarquee?: (ids: RowId[]) => void
  keyboardOpen?: CellOpenRequest<C> | null
  closeEditorCell?: CellRef<C> | null
  editorAnchorRef?: React.RefObject<HTMLElement | null>
  onMarqueeDragChange?: (dragging: boolean) => void
  onBackgroundClick?: (event?: CellClickEvent) => void
  /** The selection bar's *Add* latch (touch): a held drag accumulates as a ⌘-drag does. */
  addLatch?: boolean
  /**
   * Columns to keep mounted while they are out of view (`SheetColumn.windowed`): one an open popover
   * is anchored in, or a drag began in.
   */
  keepColumns?: ReadonlySet<C>
  scrollToRowId?: RowId | null
  onScrolledToRow?: () => void
  /**
   * A cell to scroll into view by the least move — the arrow keys' target (`useRevealCell`),
   * cleared via [onRevealedCell]. Where [scrollToRowId] centres a row it was sent to, this leaves
   * the sheet still while the cell is already on screen, as a spreadsheet's arrows do.
   */
  revealCell?: CellRef<C> | null
  onRevealedCell?: () => void
  /**
   * Sortable headers: a press on a header in [keys] calls [onSort] with its key, and the sorted one
   * carries an arrow and `aria-sort`. The sheet sorts nothing itself — the caller hands it the rows
   * in the order it chose. The first column sorts as [firstKey].
   */
  sort?: SheetSort
  /**
   * Where the scroller starts, read once on mount, and its moves, at most once a frame — the
   * applied tables keep a window's place in each table this way.
   */
  scroll?: { initialTop: number; onScroll: (top: number) => void }
}

export interface SheetSort {
  key: string | null
  dir: 'asc' | 'desc'
  keys: ReadonlySet<string>
  firstKey?: string
  onSort: (key: string) => void
}

/**
 * The sheet every surface mounts: a 30px uppercase header, 36px rows, a sticky first column with
 * the selection bar in it, the marquee, the scope chip and the sideways-scroll fade
 * (CLAUDE.md §Sheet kit). It is `FixturesTable`'s anatomy with the fixture-specific half — the
 * row model, ownership, scope — left to that table; the two share `useCellMarquee`, the selection
 * models, the editor surface and the DOM contract (`data-grid-header`, `data-column-header`,
 * `data-grid-name-header`, `data-row-id`, `data-cell`) so the keyboard and the marquee address
 * cells on every sheet the same way.
 *
 * Plain CSS-grid divs rather than a `<table>` — table semantics fight row virtualization.
 */
export function SheetTable<Row extends SheetRow, C extends string>({
  rows,
  columns,
  firstColumn,
  selectsRows = true,
  rowHeight = SHEET_ROW_HEIGHT,
  minWidth,
  isSelected,
  onRowClick,
  onBeginCellEdit,
  onCellCommit,
  batchCountFor,
  batchRowsFor,
  skippedFor,
  batchNoun = 'row',
  cellDisabled,
  rowClass,
  rowDrag,
  cellSelection,
  onRowMarquee,
  keyboardOpen,
  closeEditorCell,
  editorAnchorRef,
  onMarqueeDragChange,
  onBackgroundClick,
  addLatch,
  keepColumns,
  scrollToRowId,
  onScrolledToRow,
  revealCell,
  onRevealedCell,
  sort,
  scroll,
}: SheetTableProps<Row, C>) {
  const scrollRef = useRef<HTMLDivElement>(null)
  const scrollFrame = useRef<number | null>(null)
  const onScrollMoved = useStableCallback(scroll?.onScroll)
  const initialTop = useRef(scroll?.initialTop ?? 0)
  useEffect(() => {
    const el = scrollRef.current
    if (el != null && initialTop.current > 0) el.scrollTop = initialTop.current
    return () => {
      if (scrollFrame.current != null) cancelAnimationFrame(scrollFrame.current)
    }
  }, [])

  const virtualizer = useVirtualizer({
    count: rows.length,
    getScrollElement: () => scrollRef.current,
    estimateSize: () => rowHeight,
    overscan: 8,
  })

  useEffect(() => {
    if (!scrollToRowId) return
    const index = rows.findIndex((row) => row.id === scrollToRowId)
    if (index >= 0) {
      virtualizer.scrollToIndex(index, { align: 'center' })
      onScrolledToRow?.()
    }
  }, [scrollToRowId, rows, virtualizer, onScrolledToRow])

  const gridTemplateColumns = useMemo(
    () => `${firstColumn.width} ${columns.map((c) => c.width).join(' ')}`,
    [firstColumn.width, columns],
  )
  const pinLeft = useMemo(() => pinnedOffsets(firstColumn.width, columns), [firstColumn.width, columns])
  const visibleColumns = useMemo(() => columns.map((c) => c.key), [columns])
  const bands = useMemo(() => headerBands(columns), [columns])
  const bandStarts = useMemo(() => new Set(bands.filter((band) => band.group != null).map((band) => band.first)), [bands])
  const dividerCells = useMemo(() => columns.some((c) => c.dividerCell != null), [columns])
  const columnByKey = useMemo(() => new Map(columns.map((c) => [c.key, c])), [columns])
  const labelFor = useCallback((col: C) => columnByKey.get(col)?.label ?? col, [columnByKey])

  // The one-shot open and close requests, dropped by this component rather than by the cell that
  // acts on them — see `FixturesTable`'s `autoOpenCell` for why a standing request is a trap.
  const [autoOpenCell, setAutoOpenCell] = useState<CellOpenRequest<C> | null>(null)
  useEffect(() => {
    if (autoOpenCell) setAutoOpenCell(null)
  }, [autoOpenCell])
  useEffect(() => {
    if (keyboardOpen) setAutoOpenCell({ ...keyboardOpen })
  }, [keyboardOpen])
  const [closeCell, setCloseCell] = useState<CellRef<C> | null>(null)
  useEffect(() => {
    if (closeCell) setCloseCell(null)
  }, [closeCell])
  useEffect(() => {
    if (closeEditorCell) setCloseCell({ ...closeEditorCell })
  }, [closeEditorCell])

  // A row redraws for its own data or its own selection, so what it calls keeps one identity, and only
  // a row the selection touches is handed the selection.
  const onEmptyCellClick = useStableCallback(onBackgroundClick)
  const onRowPress = useStableCallback(onRowClick)
  // A cell its row's change left alone (`SheetColumn.sameRow`) still holds the row it drew.
  const rowNow = (row: Row) => rows.find((r) => r.id === row.id) ?? row
  const onCellPress = useStableCallback((row: Row, col: C, event?: CellClickEvent) => onBeginCellEdit(rowNow(row), col, event))
  const onCommit = useStableCallback((row: Row, col: C, value: unknown) => onCellCommit(rowNow(row), col, value))
  const batchRowsOf = useStableCallback((row: Row, col: C) => batchRowsFor(rowNow(row), col)) as typeof batchRowsFor
  const selection = useMemo<SheetSelectionView<Row, C>>(
    () => ({ isCellSelected: cellSelection.isSelected, cells: cellSelection.cells, batchCountFor, skippedFor }),
    [batchCountFor, cellSelection.cells, cellSelection.isSelected, skippedFor],
  )
  const cellRowIds = useMemo(() => new Set(cellSelection.cells.map((cell) => cell.rowId)), [cellSelection.cells])
  const mounted = useColumnWindow(scrollRef, firstColumn.width, columns, keepColumns)

  const marquee = useCellMarquee<C, Row>({
    scrollRef,
    rows,
    rowHeight,
    isSelectableRow: (row) => row.divider == null,
    visibleColumns,
    cellSelection,
    isRowSelected: isSelected,
    onRowMarquee: selectsRows ? onRowMarquee : undefined,
    onDragChange: onMarqueeDragChange,
    addLatch,
  })

  const { right: moreColumnsRight, attach: attachScroller } = useScrollEdges(scrollRef, {
    horizontalOnly: true,
  })

  // A distance constraint, not a delay: the grip is its own target, so a press on it is never
  // ambiguous — but a click that moves a pixel should still be a click.
  const sensors = useSensors(
    useSensor(PointerSensor, POINTER_SENSOR_OPTIONS),
    useSensor(KeyboardSensor),
  )
  // A new list redraws every sortable row, so it is new only when the rows or their order are.
  const rowIds = useReused(useMemo(() => rows.map((row) => row.id), [rows]))
  const scrollToIndexAuto = useCallback(
    (index: number) => virtualizer.scrollToIndex(index, { align: 'auto' }),
    [virtualizer],
  )
  useRevealCell(scrollRef, rowIds, scrollToIndexAuto, revealCell, onRevealedCell)
  const onReorder = rowDrag?.onReorder
  const groupOf = useStableCallback(rowDrag?.group)
  // The group is taken as the drag starts and held in a ref for the drop; state only for a group
  // of several, so a single-row drag sets no state.
  const dragGroupRef = useRef<readonly RowId[]>([])
  const [groupDragState, setGroupDrag] = useState<GroupDrag | null>(null)
  // A drag the surface turned off mid-way (the lock) leaves nothing dimmed behind it.
  const groupDrag = rowDrag?.enabled ? groupDragState : null
  const handleDragStart = useCallback(
    (event: DragStartEvent) => {
      const activeId = String(event.active.id)
      const group = groupOf(activeId) ?? [activeId]
      dragGroupRef.current = group
      setGroupDrag(group.length > 1 ? { activeId, group: new Set(group), overId: null } : null)
    },
    [groupOf],
  )
  const handleDragOver = useCallback((event: DragOverEvent) => {
    const overId = event.over == null ? null : String(event.over.id)
    setGroupDrag((prev) => (prev == null || prev.overId === overId ? prev : { ...prev, overId }))
  }, [])
  const endDrag = useCallback(() => {
    dragGroupRef.current = []
    setGroupDrag(null)
  }, [])
  const handleDragEnd = useCallback(
    (event: DragEndEvent) => {
      const { active, over } = event
      const group = dragGroupRef.current
      endDrag()
      if (!over || !onReorder) return
      const next = moveRows(rowIds, group, String(active.id), String(over.id))
      if (next != null) onReorder(next)
    },
    [endDrag, onReorder, rowIds],
  )
  const dropEdgeOf = (id: RowId): 'top' | 'bottom' | null => {
    if (groupDrag == null || groupDrag.overId !== id || groupDrag.group.has(id)) return null
    return rowIds.indexOf(id) > rowIds.indexOf(groupDrag.activeId) ? 'bottom' : 'top'
  }

  return (
    // Always the fill arm: the sheet owns the remaining height of a full-height column
    // (`SheetPage`) and is the page's one scroller. There was a second arm — `rounded-md border`
    // capped at `calc(100vh - 14rem)` for a sheet embedded in a scrolling page — and nothing
    // embeds a sheet in a scrolling page any more.
    <div className="relative flex min-h-0 flex-1 flex-col">
      <div
        ref={attachScroller}
        data-sheet-scroller
        // The frame is `sheetFrame.ts`'s (CLAUDE.md §List shell): the sheet ground on the scroller,
        // so the sticky first column and the body are one colour, and no top line — the row
        // above owns it.
        className={SHEET_SCROLLER_CLASS}
        onScroll={
          scroll == null
            ? undefined
            : (e) => {
                const el = e.currentTarget
                if (scrollFrame.current != null) return
                scrollFrame.current = requestAnimationFrame(() => {
                  scrollFrame.current = null
                  onScrollMoved?.(el.scrollTop)
                })
              }
        }
        onClick={(e) => {
          if (!onBackgroundClick) return
          const target = e.target as Element
          // React bubbles a synthetic event up the *React* tree, portals included — and every
          // cell editor is portalled to `body`. The DOM subtree is the question here.
          if (!e.currentTarget.contains(target)) return
          if (target.closest('[data-row-id], [data-grid-header]')) return
          onBackgroundClick()
        }}
      >
        <div style={{ minWidth }}>
          <SheetHeader
            columns={columns}
            firstLabel={firstColumn.label}
            selectsRows={selectsRows}
            gridTemplateColumns={gridTemplateColumns}
            pinLeft={pinLeft}
            bands={bands}
            bandStarts={bandStarts}
            sort={sort}
          />

          <SheetRowsDnd
            enabled={rowDrag != null}
            sensors={sensors}
            rowIds={rowIds}
            onDragStart={handleDragStart}
            onDragOver={handleDragOver}
            onDragEnd={handleDragEnd}
            onDragCancel={endDrag}
          >
          <div
            className="select-none touch-manipulation [-webkit-touch-callout:none]"
            style={{ height: `${virtualizer.getTotalSize()}px`, position: 'relative' }}
            onPointerDown={marquee.onPointerDown}
            onPointerMove={marquee.onPointerMove}
            onPointerUp={marquee.onPointerUp}
            onPointerCancel={marquee.onPointerUp}
            onPointerLeave={marquee.onPointerLeave}
          >
            {marquee.band && (
              <div
                aria-hidden="true"
                data-testid="cell-marquee"
                className="pointer-events-none absolute z-30 rounded-sm border-2 border-foreground bg-foreground/5 shadow-[0_0_0_1px_var(--background)]"
                style={marquee.band}
              >
                <span className="absolute -left-px -top-px size-[7px] rounded-[1px] bg-foreground" />
                <span className="absolute -bottom-px -right-px size-[7px] rounded-[1px] bg-foreground" />
              </div>
            )}
            {virtualizer.getVirtualItems().map((virtualRow) => {
              const row = rows[virtualRow.index]
              const above = rows[virtualRow.index - 1]
              const below = rows[virtualRow.index + 1]
              const rowSelected = row.divider == null && isSelected(row.id)
              const touched = rowSelected || cellRowIds.has(row.id)
              const view: SheetRowViewProps<Row, C> = {
                row,
                columns,
                firstColumn,
                selectsRows,
                gridTemplateColumns,
                mounted,
                selected: rowSelected,
                rowClass: rowClass?.(row),
                onRowClick: onRowPress,
                onBeginCellEdit: onCellPress,
                onCellCommit: onCommit,
                batchNoun,
                batchRowsFor: batchRowsOf,
                cellDisabled,
                selection: touched ? selection : null,
                aboveRow: touched ? (above ?? null) : null,
                belowRow: touched ? (below ?? null) : null,
                bandStarts,
                pinLeft,
                dividerCells,
                autoOpenCol: autoOpenCell?.rowId === row.id ? autoOpenCell.col : null,
                autoOpenSeed: autoOpenCell?.rowId === row.id ? autoOpenCell.seed : null,
                autoOpenAtButton: autoOpenCell?.rowId === row.id && autoOpenCell.atButton === true,
                autoCloseCol: closeCell?.rowId === row.id ? closeCell.col : null,
                editorAnchorRef,
                onEmptyCellClick,
              }
              // The branch is the *sheet's*, not the row's — `rowDrag` is either given for the life
              // of this table or never — so the hooks inside `SortableSheetRow` keep a stable
              // order across every render and every row.
              return rowDrag ? (
                <SortableSheetRow
                  key={row.id}
                  {...view}
                  start={virtualRow.start}
                  height={rowHeight}
                  dragOff={!rowDrag.enabled}
                  held={rowDrag.canDrag?.(row) === false}
                  carrying={groupDrag?.activeId === row.id ? groupDrag.group.size - 1 : 0}
                  dimmed={groupDrag != null && groupDrag.activeId !== row.id && groupDrag.group.has(row.id)}
                  dropEdge={dropEdgeOf(row.id)}
                />
              ) : (
                <div
                  key={row.id}
                  className="absolute inset-x-0"
                  // The virtualiser's own recommendation, and untouched: a sheet with no row drag
                  // has nothing else competing for `transform`. See `SortableSheetRow` for why the
                  // sortable branch cannot use it.
                  style={{ height: `${rowHeight}px`, transform: `translateY(${virtualRow.start}px)` }}
                >
                  <SheetRowView {...view} />
                </div>
              )
            })}
          </div>
          </SheetRowsDnd>
        </div>

        {/* The scope chip, following the pointer. Portalled to `body` so a `@container` ancestor
            cannot become its containing block — see `FixturesTable`. */}
        {marquee.chip &&
          (marquee.rowCount != null ? marquee.rowCount > 0 : cellSelection.count > 0) &&
          createPortal(
            <div
              className="pointer-events-none fixed z-50 flex items-center gap-1.5 rounded-full bg-primary px-2.5 py-1 text-[11px] font-medium text-primary-foreground shadow-lg"
              style={{ left: marquee.chip.x + 12, top: marquee.chip.y + 12 }}
            >
              {marquee.rowCount != null ? (
                <span className="font-mono tabular-nums">
                  {marquee.rowCount} row{marquee.rowCount === 1 ? '' : 's'}
                </span>
              ) : (
                <>
                  <span className="font-mono tabular-nums">
                    {cellSelection.count} cell{cellSelection.count === 1 ? '' : 's'}
                  </span>
                  <span className="opacity-60">·</span>
                  <span>{describeCellScope(cellSelection.cells, labelFor)}</span>
                </>
              )}
            </div>,
            document.body,
          )}
      </div>
      {moreColumnsRight && (
        <div
          aria-hidden="true"
          data-testid="column-scroll-fade"
          className="pointer-events-none absolute inset-y-0 right-0 w-6 bg-gradient-to-l from-background to-transparent"
        />
      )}
    </div>
  )
}

interface SheetHeaderProps<Row extends SheetRow, C extends string> {
  columns: readonly SheetColumn<Row, C>[]
  firstLabel: string
  selectsRows: boolean
  gridTemplateColumns: string
  pinLeft: ReadonlyMap<C, number>
  bands: readonly HeaderBand<C>[]
  bandStarts: ReadonlySet<C>
  sort?: SheetSort
}

/**
 * The header row and its bands. Every column's header is mounted, a windowed one's too: the marquee
 * and the reveal measure columns from them.
 */
function SheetHeaderInner<Row extends SheetRow, C extends string>({
  columns,
  firstLabel,
  selectsRows,
  gridTemplateColumns,
  pinLeft,
  bands,
  bandStarts,
  sort,
}: SheetHeaderProps<Row, C>) {
  const bandPinned = leadingPinned(columns, pinLeft, (c) => c.group == null)
  return (
    <div
      data-grid-header
      className={SHEET_HEADER_ROW_CLASS}
      style={{ gridTemplateColumns }}
    >
      {bands.length > 0 && (
        <>
          <div
            aria-hidden="true"
            className={cn(SHEET_STICKY_CELL_CLASS, 'h-[22px]')}
            style={bandPinned > 0 ? { gridColumn: `span ${1 + bandPinned}` } : undefined}
          />
          {bands.map((band, index) =>
            band.group == null ? (
              index === 0 && band.span <= bandPinned ? null : (
                <div
                  key={`gap-${band.first}`}
                  aria-hidden="true"
                  style={{ gridColumn: `span ${index === 0 ? band.span - bandPinned : band.span}` }}
                />
              )
            ) : (
              <div
                key={`band-${band.first}`}
                data-header-band={band.group.key}
                className="flex h-[22px] min-w-0 items-center gap-1.5 overflow-hidden whitespace-nowrap border-l border-border px-2 text-[11px] text-muted-foreground"
                style={{ gridColumn: `span ${band.span}` }}
              >
                {band.group.label}
              </div>
            ),
          )}
        </>
      )}
      <div
        // The marquee measures the first column from this — see `useCellMarquee`. A sheet
        // whose first column selects no rows hangs no name header, and every press is a cell
        // press.
        {...(selectsRows ? { 'data-grid-name-header': true } : {})}
        // `px-2` *after* the header class — `cn` is tailwind-merge and the header class carries
        // `px-1.5`, so this order is what keeps the label on the row cells' 8px inset.
        className={cn(SHEET_STICKY_CELL_CLASS, SHEET_HEADER_CELL_CLASS, 'px-2')}
        aria-sort={ariaSort(sort, sort?.firstKey)}
      >
        <HeaderLabel label={firstLabel} sortKey={sort?.firstKey} sort={sort} />
      </div>
      {columns.map((column) => (
        <div
          key={column.key}
          // The marquee measures its bands from this mark — see `useCellMarquee` — so a
          // read-out column hangs none: a rectangle over Book or Type selects nothing there,
          // rather than cells with no editor that inflate the count and refuse Clear.
          {...(column.cell != null ? { 'data-column-header': column.key } : {})}
          className={cn(
            SHEET_HEADER_CELL_CLASS,
            column.align === 'right' && 'text-right',
            column.header != null && 'min-w-0 normal-case tracking-normal',
            bandStarts.has(column.key) && 'border-l border-border',
            pinLeft.has(column.key) && SHEET_PINNED_CELL_CLASS,
          )}
          {...pinProps(pinLeft, column.key)}
          aria-sort={ariaSort(sort, column.key)}
        >
          {column.header ?? <HeaderLabel label={column.label} sortKey={column.key} sort={sort} />}
        </div>
      ))}
    </div>
  )
}

const SheetHeader = React.memo(SheetHeaderInner) as typeof SheetHeaderInner

/** A drag of several rows (`rowDrag.group`): who is dragged, who travels with it, where it is over. */
interface GroupDrag {
  activeId: RowId
  group: ReadonlySet<RowId>
  overId: RowId | null
}

interface HeaderBand<C extends string> {
  group: SheetColumnGroup | null
  span: number
  first: C
}

/** The header's bands (`SheetColumn.group`): consecutive columns of one group, and the gaps between. */
function headerBands<Row extends SheetRow, C extends string>(columns: readonly SheetColumn<Row, C>[]): HeaderBand<C>[] {
  if (!columns.some((c) => c.group != null)) return []
  const bands: HeaderBand<C>[] = []
  for (const column of columns) {
    const last = bands[bands.length - 1]
    const key = column.group?.key ?? null
    if (last != null && (last.group?.key ?? null) === key) last.span += 1
    else bands.push({ group: column.group ?? null, span: 1, first: column.key })
  }
  return bands
}

function ariaSort(sort: SheetSort | undefined, key: string | undefined): 'ascending' | 'descending' | undefined {
  if (sort == null || key == null || sort.key !== key) return undefined
  return sort.dir === 'desc' ? 'descending' : 'ascending'
}

/** A header's label — a button where the column sorts, with the arrow on the sorted one. */
function HeaderLabel({ label, sortKey, sort }: { label: string; sortKey: string | undefined; sort: SheetSort | undefined }) {
  if (sort == null || sortKey == null || !sort.keys.has(sortKey)) return <>{label}</>
  const on = sort.key === sortKey
  const Arrow = sort.dir === 'desc' ? ArrowDown : ArrowUp
  return (
    <button
      type="button"
      className={cn(
        'inline-flex max-w-full items-center gap-0.5 rounded-sm uppercase tracking-wider hover:text-foreground focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring',
        on && 'text-foreground',
      )}
      title={on ? (sort.dir === 'asc' ? `Sorted by ${label} — press for descending` : `Sorted by ${label}, descending — press to unsort`) : `Sort by ${label}`}
      onClick={() => sort.onSort(sortKey)}
    >
      <span className="truncate">{label}</span>
      {on && <Arrow className="size-3 shrink-0" aria-hidden />}
    </button>
  )
}

/**
 * The sortable half, mounted only where a surface asked for it.
 *
 * A component rather than a branch inside the table's body, so the `DndContext` is absent entirely
 * for the sheets that do not reorder — the patch list and the DMX sheet have no row order of their
 * own to change, and a context they never use is a context that can still swallow a pointer event.
 */
function SheetRowsDnd({
  enabled,
  sensors,
  rowIds,
  onDragStart,
  onDragOver,
  onDragEnd,
  onDragCancel,
  children,
}: {
  enabled: boolean
  sensors: ReturnType<typeof useSensors>
  rowIds: readonly RowId[]
  onDragStart: (event: DragStartEvent) => void
  onDragOver: (event: DragOverEvent) => void
  onDragEnd: (event: DragEndEvent) => void
  onDragCancel: () => void
  children: React.ReactNode
}) {
  if (!enabled) return <>{children}</>
  return (
    <DndContext
      sensors={sensors}
      collisionDetection={closestCenter}
      onDragStart={onDragStart}
      onDragOver={onDragOver}
      onDragEnd={onDragEnd}
      onDragCancel={onDragCancel}
    >
      {/* Every row id, not just the virtualised window: a drag that scrolls past the window's edge
          still has to land somewhere dnd-kit knows about. */}
      <SortableContext items={rowIds as string[]} strategy={verticalListSortingStrategy}>
        {children}
      </SortableContext>
    </DndContext>
  )
}

/**
 * One virtualised row, sortable.
 *
 * The virtualiser positions the row with `translateY`, and dnd-kit wants to move it too, so the two
 * are **composed on one element** rather than nested — the sortable node has to be the element
 * dnd-kit measures, and that is the positioned wrapper. Order matters: the virtualiser's offset is
 * where the row lives, the sortable transform is where the drag has taken it from there.
 */
function SortableSheetRowInner<Row extends SheetRow, C extends string>({
  start,
  height,
  dragOff,
  held,
  carrying,
  dimmed,
  dropEdge,
  ...view
}: SheetRowViewProps<Row, C> & {
  start: number
  height: number
  /** The sheet's drag is off for now. */
  dragOff: boolean
  /** This row never drags (`rowDrag.canDrag`). */
  held: boolean
  carrying: number
  dimmed: boolean
  dropEdge: 'top' | 'bottom' | null
}) {
  const fixed = dragOff || held
  const { setNodeRef, setActivatorNodeRef, listeners, attributes, transform, transition, isDragging } =
    useSortable({ id: view.row.id, disabled: { draggable: fixed, droppable: fixed } })
  const handle = useMemo<SheetDragHandle | undefined>(
    () =>
      fixed
        ? undefined
        : {
            ref: setActivatorNodeRef,
            listeners: (listeners ?? {}) as Record<string, unknown>,
            attributes: attributes as unknown as Record<string, unknown>,
            isDragging,
            carrying,
          },
    [attributes, carrying, fixed, isDragging, listeners, setActivatorNodeRef],
  )
  return (
    <div
      ref={setNodeRef}
      className={cn('absolute inset-x-0', isDragging && 'z-30')}
      style={{
        height: `${height}px`,
        // **`top`, not the virtualiser's usual `translateY`.** This is the node dnd-kit measures,
        // and it measures droppables with transforms discounted — so rows positioned *only* by a
        // transform all measure at the container's origin, every centre-distance ties, and
        // `closestCenter`'s stable sort hands back the rows in DOM order on every frame. The
        // symptom is not "no drag": dragging *up* still lands, because for an upward drag DOM order
        // and distance order agree; dragging down picks the row you started on and drops nothing.
        // Positioning with `top` leaves `transform` to the sortable alone, which is what it wants.
        top: `${start}px`,
        transform: transform ? `translate3d(0, ${transform.y}px, 0)` : undefined,
        transition,
        opacity: isDragging ? 0.85 : dimmed ? 0.35 : undefined,
      }}
      data-drag-dimmed={dimmed || undefined}
    >
      {/* No handle while the drag is off: a grip that cannot be dragged is worse than no grip, and
          `disabled` on the sortable is what makes the drag genuinely impossible rather than merely
          unadvertised — both halves are needed, as `StackDetail` found. */}
      <SheetRowView {...view} dragHandle={handle} />
      {dropEdge && (
        <div
          aria-hidden="true"
          data-drop-line={dropEdge}
          className={cn('pointer-events-none absolute inset-x-0 z-20 h-0.5 bg-primary', dropEdge === 'top' ? 'top-0' : 'bottom-0')}
        />
      )}
    </div>
  )
}

const SortableSheetRow = React.memo(SortableSheetRowInner) as typeof SortableSheetRowInner

/**
 * The grip. Only where the surface armed the drag — a disabled sortable renders none at all, since
 * a handle that cannot be dragged is worse than no handle.
 *
 * `stopPropagation` on the press: the rows wrapper above is the marquee's `pointerdown` target, and
 * React bubbles a synthetic event whatever the DOM says, so without it starting a drag would also
 * start a rectangle. While a group moves, the dragged row's grip carries its **+n**, centred on the
 * first cell's right edge, clear of whatever the cell draws beside the grip (the cue sheet's pip).
 */
function RowGrip({ handle }: { handle: SheetDragHandle }) {
  const carrying = handle.carrying ?? 0
  return (
    <>
      <button
        type="button"
        ref={handle.ref}
        {...handle.attributes}
        {...handle.listeners}
        onPointerDown={(e) => {
          e.stopPropagation()
          ;(handle.listeners.onPointerDown as ((e: React.PointerEvent) => void) | undefined)?.(e)
        }}
        onClick={(e) => e.stopPropagation()}
        aria-label="Reorder row"
        title="Drag to reorder"
        className="relative -ml-1 flex h-full w-4 shrink-0 cursor-grab touch-none items-center justify-center text-muted-foreground/50 hover:text-foreground active:cursor-grabbing"
      >
        <GripVertical className="size-3.5" />
      </button>
      {carrying > 0 && (
        <span
          data-drag-carrying
          className="pointer-events-none absolute right-0 top-1/2 z-10 -translate-y-1/2 translate-x-1/2 rounded-full bg-primary px-1.5 font-mono text-[10px] leading-4 tabular-nums text-primary-foreground"
        >
          +{carrying}
        </span>
      )}
    </>
  )
}

/**
 * The first column's pencil: opens the row's record (`firstColumn.onOpen`). Drawn on hover and
 * focus, as the patch list's hand-rolled one was, **and while the row is selected**, so a touch
 * screen — which has no hover — reaches it by tapping the row first.
 *
 * `data-row-open` is what keeps it out of the ⏎-opens-row arm's exemption (Enter on the pencil is
 * its own press), and the click stops at it so the press does not also select the row. The label is a
 * Radix tooltip, as the patch list's hand-rolled pencil had — themed, and shown on keyboard focus as
 * well as hover, which a native `title` is not.
 */
function RowOpenButton({ label, selected, onOpen }: { label: string; selected: boolean; onOpen: () => void }) {
  return (
    <span
      className={cn(
        'relative shrink-0 items-center',
        selected ? 'inline-flex' : 'hidden group-hover/row:inline-flex group-focus-within/row:inline-flex',
      )}
      onClick={(e) => e.stopPropagation()}
    >
      <Tooltip>
        <TooltipTrigger asChild>
          <Button data-row-open variant="outline" size="icon" className="size-7" onClick={onOpen} aria-label={label}>
            <Pencil className="size-3.5" />
          </Button>
        </TooltipTrigger>
        <TooltipContent>{label}</TooltipContent>
      </Tooltip>
    </span>
  )
}

/** The selection as a row it touches draws it. A new one each time the selection moves. */
interface SheetSelectionView<Row extends SheetRow, C extends string> {
  isCellSelected: (rowId: RowId, col: C) => boolean
  /** Not read by a row: `isCellSelected` keeps one identity, so this is what makes the view a new one. */
  cells: readonly CellRef<C>[]
  batchCountFor: (row: Row, col: C) => number
  skippedFor?: (row: Row, col: C) => string | null
}

interface SheetRowViewProps<Row extends SheetRow, C extends string> {
  row: Row
  columns: readonly SheetColumn<Row, C>[]
  firstColumn: SheetTableProps<Row, C>['firstColumn']
  selectsRows: boolean
  gridTemplateColumns: string
  /** The columns to draw, by index, or null for every one (`useColumnWindow`). */
  mounted: readonly number[] | null
  selected: boolean
  rowClass?: string
  onRowClick: (id: RowId, e: React.MouseEvent) => void
  onBeginCellEdit: (row: Row, col: C, event?: CellClickEvent) => void
  onCellCommit: (row: Row, col: C, value: unknown) => void
  batchRowsFor: (row: Row, col: C) => readonly Row[]
  batchNoun: string
  cellDisabled?: (row: Row, col: C) => boolean
  /** The selection, where it holds this row or a cell of it, else null. */
  selection: SheetSelectionView<Row, C> | null
  /**
   * The rows directly above and below — what a selected cell joins its outline to, where the
   * neighbour draws a selected cell there too (`CellSelectionJoin`). A divider, or a blank cell the
   * marquee swept up, breaks the ring.
   */
  aboveRow: Row | null
  belowRow: Row | null
  /** The columns that open a header band, which draw the band's rule down the sheet. */
  bandStarts: ReadonlySet<C>
  /** Each pinned column's sticky offset in px (`pinnedOffsets`). */
  pinLeft: ReadonlyMap<C, number>
  /** Some column draws on divider rows (`SheetColumn.dividerCell`): dividers are rows of cells. */
  dividerCells: boolean
  autoOpenCol: C | null
  autoOpenSeed: string | null
  autoOpenAtButton: boolean
  autoCloseCol: C | null
  editorAnchorRef?: React.RefObject<HTMLElement | null>
  onEmptyCellClick: (event?: CellClickEvent) => void
  dragHandle?: SheetDragHandle
}

function SheetRowViewInner<Row extends SheetRow, C extends string>({
  row,
  columns,
  firstColumn,
  selectsRows,
  gridTemplateColumns,
  mounted,
  selected,
  rowClass,
  onRowClick,
  onBeginCellEdit,
  onCellCommit,
  batchRowsFor,
  batchNoun,
  cellDisabled,
  selection,
  aboveRow,
  belowRow,
  bandStarts,
  pinLeft,
  dividerCells,
  autoOpenCol,
  autoOpenSeed,
  autoOpenAtButton,
  autoCloseCol,
  editorAnchorRef,
  onEmptyCellClick,
  dragHandle,
}: SheetRowViewProps<Row, C>) {
  const indices = mounted ?? columns.map((_, index) => index)
  if (row.divider != null && dividerCells) {
    // The label spans the pinned columns that draw nothing of their own, so it stays readable.
    const dividerPinned = leadingPinned(columns, pinLeft, (c) => c.dividerCell == null)
    return (
      <div
        className={cn(SHEET_ROW_CLASS, 'auto-rows-[minmax(0,1fr)] bg-muted/30', rowClass)}
        style={{ gridTemplateColumns }}
        data-row-id={row.id}
        data-divider
      >
        <div
          className={cn(SHEET_STICKY_CELL_CLASS, 'flex h-full min-w-0 items-center gap-2 bg-muted px-2')}
          style={dividerPinned > 0 ? { gridColumn: `span ${1 + dividerPinned}` } : undefined}
        >
          {dragHandle && <RowGrip handle={dragHandle} />}
          <span className="truncate text-xs font-medium text-muted-foreground">{row.divider}</span>
          <span className="h-px min-w-3 flex-1 bg-border" />
        </div>
        {indices.map((index) => {
          if (index < dividerPinned) return null
          const column = columns[index]
          return (
            <div
              key={column.key}
              data-divider-cell={column.key}
              className={cn(
                'relative h-full min-w-0',
                bandStarts.has(column.key) && 'border-l border-border',
                pinLeft.has(column.key) && cn(SHEET_PINNED_CELL_CLASS, 'bg-muted'),
              )}
              {...placeProps(pinLeft, column.key, mounted == null ? null : index)}
            >
              {column.dividerCell?.(row)}
            </div>
          )
        })}
      </div>
    )
  }
  if (row.divider != null) {
    return (
      // `data-row-id` here too: a divider is a row of the sheet, not empty space — a tap on it must
      // not drop the selection.
      <div
        className={cn(SHEET_DIVIDER_CLASS, 'gap-3 px-3', rowClass)}
        data-row-id={row.id}
      >
        {dragHandle && <RowGrip handle={dragHandle} />}
        <span className="h-px flex-1 bg-border" />
        <span className="rounded border bg-card px-2 py-px text-xs font-medium text-muted-foreground">
          {row.divider}
        </span>
        <span className="h-px flex-1 bg-border" />
      </div>
    )
  }

  return (
    <div
      className={cn(
        // `auto-rows-[minmax(0,1fr)]`: the row is a fixed height the virtualiser positions, so the
        // track has to be that height and not the tallest cell's min-content. Without the floor of
        // zero a single cell with an outsized intrinsic height grows the track past the row box and
        // every cell in the row is laid out below the row's own centre.
        SHEET_ROW_CLASS,
        'auto-rows-[minmax(0,1fr)]',
        selected ? 'bg-foreground/[0.06]' : 'hover:bg-accent/30',
        rowClass,
      )}
      style={{ gridTemplateColumns }}
      data-state={selected ? 'selected' : undefined}
      data-row-id={row.id}
    >
      <div
        // The ⏎-opens-row arm's exemption reads this mark — see `firstColumnOwnsKeyTarget`.
        data-first-column
        // A colour's wash, under a row a surface marks with `tagClass` (`index.css`).
        data-name-cell
        className={cn(
          SHEET_STICKY_CELL_CLASS,
          'flex h-full items-center gap-1.5 px-2',
          selectsRows && 'cursor-pointer',
        )}
        onClick={selectsRows ? (e) => onRowClick(row.id, e) : undefined}
      >
        {/* The selection tint and the 3px edge survive the opaque sticky background by being
            drawn on this overlay rather than on the row — see `FixturesTable`. */}
        <div
          className={cn(
            'pointer-events-none absolute inset-0',
            selected ? 'bg-foreground/[0.06] shadow-[inset_3px_0_0_var(--foreground)]' : 'group-hover/row:bg-accent/30',
          )}
        />
        {dragHandle && <RowGrip handle={dragHandle} />}
        {firstColumn.render(row, selected)}
        {firstColumn.onOpen && (
          <RowOpenButton
            label={firstColumn.openLabel?.(row) ?? 'Open'}
            selected={selected}
            onOpen={() => firstColumn.onOpen?.(row)}
          />
        )}
      </div>

      {indices.map((index) => {
        const column = columns[index]
        const place = placeProps(pinLeft, column.key, mounted == null ? null : index)
        const value = column.value(row)
        if (value === undefined || column.cell == null) {
          // A read-out, or nothing here to set. A blank cell clears the selection the way the
          // grid's own background does; a read-out is the column's own control.
          return (
            <div
              key={column.key}
              // `overflow-hidden`: a read-out draws whatever the column hands it, and a wrapped
              // line pushes the grid row past its fixed height and paints over the row below
              // (the cue sheet's "top of p. 8"). It cannot go on the *row* — an `overflow` there
              // makes it a scroll container and the sticky first column would stick to it.
              className={cn(
                'flex h-full min-w-0 items-center',
                column.bleed ? 'relative' : 'overflow-hidden',
                column.align === 'right' && 'justify-end',
                bandStarts.has(column.key) && 'border-l border-border',
                pinLeft.has(column.key) && pinnedRowCellClass(selected),
              )}
              {...place}
              onClick={column.display == null ? onEmptyCellClick : undefined}
            >
              {pinLeft.has(column.key) && <PinnedRowTint rowClass={rowClass} />}
              {column.display?.(row)}
            </div>
          )
        }
        const selectedCell = selection?.isCellSelected(row.id, column.key) ?? false
        const disabled = cellDisabled?.(row, column.key) ?? false
        // Only a selected cell has a batch, and rows to skip from it; the rest are a batch of themselves.
        const inBatch = selectedCell || selected
        const batchCount = inBatch ? (selection?.batchCountFor(row, column.key) ?? 1) : 1
        const skipped = inBatch ? (selection?.skippedFor?.(row, column.key) ?? null) : null
        const drawsSelected = (neighbour: Row | null) =>
          neighbour != null && takesValue(column, neighbour) && selection?.isCellSelected(neighbour.id, column.key) === true
        const pinned = pinLeft.has(column.key)
        return (
          <SheetCellView
            key={column.key}
            row={row}
            column={column}
            value={value}
            index={mounted == null ? null : index}
            pinLeft={pinLeft}
            bandStart={bandStarts.has(column.key)}
            selected={selectedCell}
            joinAbove={selectedCell && drawsSelected(aboveRow)}
            joinBelow={selectedCell && drawsSelected(belowRow)}
            rowSelected={pinned && selected}
            rowClass={pinned ? rowClass : undefined}
            batchCount={batchCount}
            batchNoun={batchNoun}
            skipped={skipped}
            disabled={disabled}
            selectionEmpty={selection == null}
            autoOpen={autoOpenCol === column.key}
            autoClose={autoCloseCol === column.key}
            anchorAtButton={autoOpenCol === column.key && autoOpenAtButton}
            keyboardSeed={autoOpenCol === column.key ? autoOpenSeed : null}
            editorAnchorRef={editorAnchorRef}
            onBeginCellEdit={onBeginCellEdit}
            onCellCommit={onCellCommit}
            batchRowsFor={batchRowsFor}
          />
        )
      })}
    </div>
  )
}

const SheetRowView = React.memo(SheetRowViewInner) as typeof SheetRowViewInner

interface SheetCellViewProps<Row extends SheetRow, C extends string>
  extends Pick<SheetCellProps<unknown>, 'batchCount' | 'disabled' | 'autoOpen' | 'autoClose' | 'anchorAtButton' | 'keyboardSeed' | 'selectionEmpty' | 'editorAnchorRef'>,
    Pick<SheetRowViewProps<Row, C>, 'row' | 'rowClass' | 'pinLeft' | 'batchNoun' | 'batchRowsFor' | 'onBeginCellEdit' | 'onCellCommit'> {
  column: SheetColumn<Row, C>
  value: unknown
  /** The column's index where only some are mounted, else null (`placeProps`). */
  index: number | null
  bandStart: boolean
  selected: boolean
  joinAbove: boolean
  joinBelow: boolean
  /** Whether its row is selected, which a pinned cell draws for itself. */
  rowSelected: boolean
  skipped: string | null
}

function SheetCellViewInner<Row extends SheetRow, C extends string>({
  row,
  column,
  value,
  index,
  pinLeft,
  bandStart,
  selected,
  joinAbove,
  joinBelow,
  rowSelected,
  rowClass,
  batchCount,
  batchNoun,
  skipped,
  disabled,
  selectionEmpty,
  autoOpen,
  autoClose,
  anchorAtButton,
  keyboardSeed,
  editorAnchorRef,
  onBeginCellEdit,
  onCellCommit,
  batchRowsFor,
}: SheetCellViewProps<Row, C>) {
  const pinned = pinLeft.has(column.key)
  return (
    <div
      data-cell={column.key}
      className={cn(
        // The marks gutter: 18px on the right for the corner glyphs, the same number the
        // programmer's cells reserve — see `FixturesTable`. A column that draws no glyph
        // asks for none and is padded evenly instead, so its own border and the selection
        // overlay are one box — see `SheetColumn.gutter`.
        'relative h-full min-w-0',
        column.gutter === false ? 'p-0.5' : 'py-0.5 pr-[18px]',
        column.cellClass?.(row),
        bandStart && 'border-l border-border',
        cellSelectionClass(selected, column.gutter !== false, false, selected ? { above: joinAbove, below: joinBelow } : undefined),
        // Read-only for the pointer; the cell's trigger takes `disabled` for the keyboard.
        disabled && 'pointer-events-none',
        pinned && pinnedRowCellClass(rowSelected),
      )}
      {...placeProps(pinLeft, column.key, index)}
      title={column.cellTitle?.(row)}
    >
      {pinned && <PinnedRowTint rowClass={rowClass} />}
      {column.cell?.(row, {
        value,
        label: column.label,
        batchCount,
        batchLabel: batchLabelOf(batchCount, batchNoun),
        batchRows: () => batchRowsFor(row, column.key),
        skipped,
        disabled,
        autoOpen,
        autoClose,
        anchorAtButton,
        keyboardSeed,
        selectionEmpty,
        editorAnchorRef,
        onBeginEdit: (event) => onBeginCellEdit(row, column.key, event),
        onCommit: (next) => onCellCommit(row, column.key, next),
      })}
    </div>
  )
}

/** Every prop the same, a row that draws the same in this column counting as one ([SheetColumn.sameRow]). */
function sameCellProps<Row extends SheetRow, C extends string>(
  before: Readonly<SheetCellViewProps<Row, C>>,
  now: Readonly<SheetCellViewProps<Row, C>>,
): boolean {
  return (Object.keys(now) as (keyof typeof now)[]).every(
    (key) =>
      Object.is(before[key], now[key]) ||
      (key === 'row' && before.column === now.column && now.column.sameRow?.(before.row, now.row) === true),
  )
}

const SheetCellView = React.memo(SheetCellViewInner, sameCellProps) as typeof SheetCellViewInner

/** A pinned column's cell: opaque over the columns scrolling under it. */
const SHEET_PINNED_CELL_CLASS = 'sticky z-10 bg-background'

/**
 * A pinned row cell. Its opaque background hides the row's selection wash and hover, so it draws
 * them again on a `-z-10` layer: inside the cell's own stacking context, under its content.
 */
function pinnedRowCellClass(selected: boolean): string {
  return cn(
    SHEET_PINNED_CELL_CLASS,
    'before:pointer-events-none before:absolute before:inset-0 before:-z-10',
    selected ? 'before:bg-foreground/[0.06]' : 'group-hover/row:before:bg-accent/30',
  )
}

/** The row's own tint (`rowClass`) under a pinned cell's content, without its edge shadow. */
function PinnedRowTint({ rowClass }: { rowClass: string | undefined }) {
  if (!rowClass) return null
  return <span aria-hidden data-pinned-tint className={cn('pointer-events-none absolute inset-0 -z-10', rowClass, 'shadow-none')} />
}

/** The sticky `left` of each column in the leading run of [SheetColumn.pinned] ones. */
export function pinnedOffsets<C extends string>(
  firstWidth: string,
  columns: readonly { key: C; width: string; pinned?: boolean }[],
): ReadonlyMap<C, number> {
  const offsets = new Map<C, number>()
  let left = pxOf(firstWidth)
  for (const column of columns) {
    if (!column.pinned || left == null) break
    offsets.set(column.key, left)
    const width = pxOf(column.width)
    left = width == null ? null : left + width
  }
  return offsets
}

/** How many leading columns are pinned and pass [test]. */
function leadingPinned<T extends { key: C }, C extends string>(
  columns: readonly T[],
  pinLeft: ReadonlyMap<C, number>,
  test: (column: T) => boolean,
): number {
  let n = 0
  while (n < columns.length && pinLeft.has(columns[n].key) && test(columns[n])) n += 1
  return n
}

/**
 * A pinned cell's `left`, and `data-pinned` carrying it in px: the content-space left the marquee
 * and the reveal read (`useCellMarquee`, `revealCell`), since a stuck cell's rect is not.
 */
function pinProps<C extends string>(
  pinLeft: ReadonlyMap<C, number>,
  key: C,
): { style?: React.CSSProperties; 'data-pinned'?: number } {
  const left = pinLeft.get(key)
  return left == null ? {} : { style: { left: `${left}px` }, 'data-pinned': left }
}

/** [pinProps], with the cell put in its own track when some of the columns before it are not mounted. */
function placeProps<C extends string>(
  pinLeft: ReadonlyMap<C, number>,
  key: C,
  index: number | null,
): { style?: React.CSSProperties; 'data-pinned'?: number } {
  const pin = pinProps(pinLeft, key)
  return index == null ? pin : { ...pin, style: { ...pin.style, gridColumn: index + 2, gridRow: 1 } }
}
