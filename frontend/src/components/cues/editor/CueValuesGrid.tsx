import { useCallback, useEffect, useMemo, useRef, useState, type RefObject } from 'react'
import { Filter, Grid3x3, Plus, X } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { cn } from '@/lib/utils'
import { CueTargetPicker } from '@/components/cues/CueTargetPicker'
import { FixturesTable } from '@/components/fixtures-list/FixturesTable'
import { SpreadPopover, type SpreadColumn } from '@/components/fixtures-list/SpreadPopover'
import { COLUMN_DEFS, cellFamilies, resolutionAttributeNames, resolveCell } from '@/components/fixtures-list/columns'
import {
  batchForTargets,
  clampCommitToResolution,
  commitMatchesResolution,
  expandSelectionToTargets,
  commitKeySuffix,
  mergePositionCommits,
  planBatchWrites,
  resolveTargetCells,
  rowWriteTargets,
  type CellBatch,
  type CellCommit,
  type FixtureRow,
  type GroupRow,
  type Row,
  type RowId,
} from '@/components/fixtures-list/rowModel'
import { groupRowMessage, nothingOwnMessage } from '@/components/fixtures-list/ownership'
import { buildCueRowCells } from '@/components/fixtures-list/useRowValues'
import { applyPlannedWrite, cueCellWriters, useCellWriters } from '@/components/fixtures-list/useCellWriters'
import { EditorContextProvider } from '@/components/programmer/EditorContext'
import { SelectionBar } from '@/components/sheet/SelectionBar'
import { CellSelectionActions } from '@/components/sheet/CellSelectionActions'
import { orderedSelectedCells, type CellActionCopy, type CellKeyboardPermission } from '@/components/sheet/cellEntry'
import { arrowStepTarget, cellClickIntent, latchedIntent, listSelectionIntentFor } from '@/components/sheet/listSelectionModel'
import { blankClickKeepsSelection, useAddLatch } from '@/components/sheet/useAddLatch'
import { stepCellSelection, type CellSelection } from '@/components/sheet/useCellSelection'
import { useCellEditorRequests } from '@/components/sheet/useCellEditorRequests'
import { useSheetKeyboard, type SheetCellKeys, type SheetKeyRefusal, type SheetRowKeys } from '@/components/sheet/useSheetKeyboard'
import { useCueActionDialogs } from '@/components/runner/cueActionDialogs'
import { useActiveKeyRegion } from '@/components/sheet/keyRegion'
import { FAMILY_LABELS } from '@/lib/attributeFamily'
import type { CellClickEvent, CellRef } from '@/components/sheet/cellSelectionModel'
import type { ColumnKey } from '@/components/fixtures-list/columns'
import type { CueTarget } from '@/api/cuesApi'
import type { PutIntoLookRequest, PutIntoLookValue } from '@/api/looksApi'
import { ExpandAllButton } from '@/components/fixtures-list/ExpandAllButton'
import { useCueRowStore, type CueRowStoreValue } from './CueRowStore'
import { useCueValuesView, type CueValuesView } from './CueValuesView'
import { CueEditorIsolation } from './editorIsolation'
import { PutIntoLookButton } from '@/components/looks/PutIntoLookButton'
import { PutIntoLookDialog } from '@/components/looks/PutIntoLookDialog'
import { CopyTheValues } from '@/components/looks/CopyTheValues'
import { cueReferencesIn } from './cueReferences'
import { useFixtureColourIndex } from '@/hooks/useFixtureColourIndex'

type CueCellRef = CellRef<ColumnKey>

const ALL_COLUMNS: readonly ColumnKey[] = COLUMN_DEFS.map((d) => d.key)

/**
 * The cue editor's **Values** tab (show-cue-editing plan D2, D14, §3.3, §4.1, §4.5): the
 * programmer's `FixturesTable` over the cue's `CueRowStore`, with the sheet kit's gestures.
 *
 * - **What it shows** is what GO lands — the cue's cook with the draft over it — each cell edged
 *   blue for one of the cue's own rows and violet for the Look that won it, the Look named on the
 *   hover. A typed value becomes an own row, which beats every layer; over a Look's cell it names the
 *   Look and its value, before and after a save. ⌫ and *Back to the Look* take the own row away and
 *   the layer shows again.
 * - **Which rows** (D14): every head an own row or a layer reaches, in rig order, a multi-head
 *   fixture's cells under it where the cue holds them, and a **group row** for each group the cue
 *   holds an own row on — drawn and edited there, as one group row. *+ Fixtures…* adds a fixture
 *   or a group, *Whole rig* lists every fixture, *Own only* narrows to the rows the cue holds itself.
 * - **It sends nothing** (P2). The grid mounts none of the surfaces that reach the rig or the desk —
 *   no desk-selection bridge, no Release, Locate or Highlight, no heads chip, no effect sweep on
 *   ⌫, no live writer: its `EditorContext` is the `cue` arm, whose writers land in the store and
 *   have no live fallback, and its rows and selection are the editor's (`CueValuesView`), never the
 *   desk's. It draws nothing outside a `CueRowStoreProvider` and a `CueValuesViewProvider`.
 * - **Keys are the region's** (§4.5): the editor root is a key region, and this grid's listener
 *   hears a key only while that region holds focus or took the last press. A grid that is not the
 *   region draws its selection dimmed.
 * - **Read-only** — locked, another project's cue, or saving paused — the cells are inert and Set · Clear · Spread
 *   say why; the marquee still selects, as the cue sheet's does.
 */
export function CueValuesGrid({
  region,
  readOnlyReason,
  onRequestUnlock,
  compact = false,
}: {
  /** The editor root, the key region this grid's keys belong to. */
  region: RefObject<HTMLElement | null>
  /** Why the grid is read-only, or null where it edits. */
  readOnlyReason: string | null
  /** Lift the show's lock, where it is the operator's: a refused ⌫ or Enter asks to. */
  onRequestUnlock?: () => void
  /** Drawn inside another surface (the Timeline's rig popover): no view verbs and no *Copy the values*. */
  compact?: boolean
}) {
  const store = useCueRowStore()
  const view = useCueValuesView()
  if (store == null || view == null) return null
  // The programmer's scope and focused layers would dim this grid's columns or refuse its Spread
  // (P2): `CueEditorIsolation` clears them.
  return (
    <CueEditorIsolation>
      <EditorContextProvider value={{ kind: 'cue', cueId: store.cueId, readOnly: readOnlyReason != null }}>
        <CueValuesGridBody
          store={store}
          view={view}
          region={region}
          readOnlyReason={readOnlyReason}
          onRequestUnlock={onRequestUnlock}
          compact={compact}
        />
      </EditorContextProvider>
    </CueEditorIsolation>
  )
}

function CueValuesGridBody({
  store,
  view,
  region,
  readOnlyReason,
  onRequestUnlock,
  compact,
}: {
  store: CueRowStoreValue
  view: CueValuesView
  region: RefObject<HTMLElement | null>
  readOnlyReason: string | null
  onRequestUnlock?: () => void
  compact: boolean
}) {
  const {
    rows,
    wholeRig,
    setWholeRig,
    ownOnly,
    setOwnOnly,
    addTarget,
    toggleGroupExpanded,
    toggleFixtureExpanded,
    expandAll,
    expandClosed,
    expandDisabled,
    rowSelection,
    cellSelection,
    selectCells,
    selectRow,
    setRows,
    clearByLadder,
    rowById,
  } = view
  const [pickerOpen, setPickerOpen] = useState(false)
  const fixtureColours = useFixtureColourIndex(store.projectId)
  const visibleColumns = useMemo(() => {
    const taken = new Set<ColumnKey>()
    for (const row of rows) {
      if (row.kind === 'divider') continue
      for (const cell of buildCueRowCells(row, ALL_COLUMNS)) taken.add(cell.col)
    }
    return ALL_COLUMNS.filter((col) => taken.has(col))
  }, [rows])
  const selectableOrder = useMemo(() => rows.filter((row) => row.kind !== 'divider').map((row) => row.id), [rows])
  const { count: cellCount, clear: clearCells, isSelected: isCellSelected } = cellSelection
  const rowCountRef = useRef(rowSelection.count)
  rowCountRef.current = rowSelection.count
  const { selectAll: selectAllRaw, clear: clearRows } = rowSelection
  const tableCellSelection = useMemo<CellSelection<ColumnKey>>(() => ({ ...cellSelection, select: selectCells }), [cellSelection, selectCells])

  // ── Writes ─────────────────────────────────────────────────────────────────────────────────────
  const writers = useCellWriters()
  const groupWriters = useMemo(() => cueCellWriters(store, 'group'), [store])
  const readOnly = readOnlyReason != null

  /**
   * One commit over these rows in one column: a group row writes the group's own row, every other row its
   * heads. One a pause overtook is still written, and held with the rest; locked, the store takes none.
   */
  const writeRows = useCallback(
    (targetRows: readonly Row[], col: ColumnKey, commit: CellCommit) => {
      const plain = new Set<RowId>()
      for (const row of targetRows) {
        if (row.kind === 'group') writeGroupRow(groupWriters, row, col, commit)
        else if (row.kind !== 'divider') plain.add(row.id)
      }
      if (plain.size === 0) return
      for (const planned of planBatchWrites(expandSelectionToTargets(rows, plain), col, commit)) {
        applyPlannedWrite(writers, planned)
      }
    },
    [groupWriters, rows, writers],
  )

  const marqueeByColumn = useMemo(
    () =>
      cellSelection.byColumn().map(({ col, rowIds }) => ({
        col,
        rows: rowIds.map((id) => rowById.get(id)).filter((row): row is Row => row != null),
      })),
    [cellSelection, rowById],
  )

  /** The cells an edit from this one reaches: the marquee, else the selected rows, else its own. */
  const reachOf = useCallback(
    (row: Row, col: ColumnKey): readonly { col: ColumnKey; rows: readonly Row[] }[] => {
      if (isCellSelected(row.id, col)) return marqueeByColumn
      const targetRows =
        row.kind !== 'divider' && rowSelection.isSelected(row.id)
          ? rowSelection.orderedSelected.map((id) => rowById.get(id)).filter((r): r is Row => r != null)
          : [row]
      return [{ col, rows: targetRows }]
    },
    [isCellSelected, marqueeByColumn, rowSelection, rowById],
  )
  const commitNow = useCallback(
    (row: Row, col: ColumnKey, commit: CellCommit) => {
      for (const column of reachOf(row, col)) writeRows(column.rows, column.col, commit)
    },
    [reachOf, writeRows],
  )
  const onCellCommit = useThrottledCommit(commitNow)

  /** Every own row these cells stand for: a group row's own, and one per head and property elsewhere. */
  const eachProperty = useCallback(
    (
      columns: readonly { col: ColumnKey; rows: readonly Row[] }[],
      visit: { group: (row: GroupRow, attribute: string) => void; head: (key: string, attribute: string) => void },
    ) => {
      for (const { col, rows: colRows } of columns) {
        const plain = new Set<RowId>()
        for (const row of colRows) {
          if (row.kind === 'group') for (const name of groupAttributeNames(row, col)) visit.group(row, name)
          else if (row.kind !== 'divider') plain.add(row.id)
        }
        for (const outer of expandSelectionToTargets(rows, plain)) {
          for (const { target, resolution } of resolveTargetCells(outer, col)) {
            for (const name of resolutionAttributeNames(resolution)) visit.head(target.key, name)
          }
        }
      }
    },
    [rows],
  )

  const clearSelectedCells = useCallback(() => {
    if (readOnly) return
    const layerNames = new Set<string | null>()
    const groupNames = new Set<string>()
    let found = false
    eachProperty(marqueeByColumn, {
      group: (row, name) => {
        found = true
        groupWriters.clearValue(row.name, name)
      },
      head: (key, name) => {
        const source = store.lookup(key, name)?.source
        if (source?.kind === 'layer') {
          layerNames.add(source.name)
          return
        }
        if (source?.targetType === 'group') {
          groupNames.add(source.targetKey)
          return
        }
        if (source) found = true
        writers.clearValue(key, name)
      },
    })
    if (found) return
    if (groupNames.size > 0) toast.info(groupRowMessage(groupNames))
    else if (layerNames.size > 0) toast.info(nothingOwnMessage(layerNames, 'Own'))
  }, [readOnly, marqueeByColumn, eachProperty, groupWriters, store, writers])

  const batches = useMemo(
    () => new Map(marqueeByColumn.map(({ col, rows: colRows }) => [col, batchForTargets(expandRows(colRows), col)] as const)),
    [marqueeByColumn],
  )
  const batchFor = useCallback(
    (row: Row, col: ColumnKey): CellBatch => {
      const marquee = isCellSelected(row.id, col) ? batches.get(col) : undefined
      return marquee ?? batchForTargets(rowWriteTargets(row), col)
    },
    [batches, isCellSelected],
  )

  // ── The keyboard, in the region (§4.5) ───────────────────────────────────────────────────────────
  const permission = useMemo<CellKeyboardPermission>(() => ({ entry: !readOnly, clear: !readOnly }), [readOnly])
  const copy = useMemo<CellActionCopy>(
    () =>
      readOnlyReason != null
        ? { setTitle: readOnlyReason, clearTitle: readOnlyReason }
        : {
            setTitle: `Set the selected cells — writes ${store.cueLabel}’s own rows, nothing on stage (⏎)`,
            clearTitle: `Take the selected cells’ own rows away, so the Looks under them show (⌫)`,
          },
    [readOnlyReason, store.cueLabel],
  )
  const firstEditableCell = useCallback((): CueCellRef | undefined => {
    const ordered = orderedSelectedCells(cellSelection.cells, rows.map((row) => row.id), visibleColumns)
    return ordered.find((cell) => {
      const row = rowById.get(cell.rowId)
      return row != null && row.kind !== 'divider' && buildCueRowCells(row, [cell.col]).length > 0
    })
  }, [cellSelection.cells, rows, rowById, visibleColumns])
  const [scrollToRowId, setScrollToRowId] = useState<RowId | null>(null)
  const { keyboardOpen, closeEditorCell, openCellEditor, toggleCellEditor, closeCellEditor } = useCellEditorRequests<ColumnKey>({
    firstEditableCell,
    onScrollTo: setScrollToRowId,
  })
  /**
   * *Back to the Look* in a cell's editor: take away the own rows that cover a layer's value — a group's,
   * one row for all its heads, only where a layer sets every one.
   */
  const backToLook = useCallback(
    (row: Row, col: ColumnKey) => {
      const coversLayer = (key: string, name: string, group?: string) => {
        const source = store.lookup(key, name, group)?.source
        return source?.kind === 'own' && source.covers != null && (group != null || source.targetType === 'fixture')
      }
      if (!readOnly) {
        eachProperty(reachOf(row, col), {
          group: (groupRow, name) => {
            const heads = buildCueRowCells(groupRow, visibleColumns)
              .flatMap((cell) => cell.keys)
              .filter((head) => head.attribute === name && store.lookup(head.targetKey, name, groupRow.name) != null)
            if (heads.length > 0 && heads.every((head) => coversLayer(head.targetKey, name, groupRow.name))) groupWriters.clearValue(groupRow.name, name)
          },
          head: (key, name) => {
            if (coversLayer(key, name)) writers.clearValue(key, name)
          },
        })
      }
      closeCellEditor()
    },
    [closeCellEditor, eachProperty, groupWriters, reachOf, readOnly, store, visibleColumns, writers],
  )
  const [putting, setPutting] = useState<PutIntoLookValue[] | null>(null)
  const closePutting = useCallback(() => setPutting(null), [])
  const { putIntoLook } = store
  /** *Put into the Look…*: the cue's own rows these cells stand for, for the desk to plan. */
  const putReach = useCallback(
    (reach: readonly { col: ColumnKey; rows: readonly Row[] }[]) => {
      const values: PutIntoLookValue[] = []
      const throughGroups: { name: string; attribute: string }[] = []
      eachProperty(reach, {
        group: (row, attribute) => {
          if (store.ownGroups.has(row.name)) values.push({ targetType: 'group', targetKey: row.name, attribute })
        },
        head: (key, attribute) => {
          const source = store.lookup(key, attribute)?.source
          if (source?.kind !== 'own') return
          if (source.targetType === 'group') throughGroups.push({ name: source.targetKey, attribute })
          else values.push({ targetType: 'fixture', targetKey: key, attribute })
        },
      })
      closeCellEditor()
      const left = throughGroups.filter((g) => !values.some((v) => v.targetType === 'group' && v.targetKey === g.name && v.attribute === g.attribute))
      const groups = [...new Set(left.map((g) => g.name))].join(', ')
      if (values.length > 0) {
        setPutting(values)
        if (groups) toast.info(`Left out the heads showing ${groups}’s row. Put it into the Look from there.`)
      } else if (groups) toast.info(`The value is ${groups}’s row. Put it into the Look from there.`)
      else toast.info('Nothing of this cue’s own here to put into a Look')
    },
    [closeCellEditor, eachProperty, store],
  )
  const sendPut = useCallback(
    async (request: PutIntoLookRequest) => {
      if (putIntoLook == null) throw new Error('This cue holds no Look')
      return putIntoLook(request)
    },
    [putIntoLook],
  )
  const puts = putIntoLook != null && !readOnly
  const selectedRows = useMemo(
    () => rowSelection.orderedSelected.map((id) => rowById.get(id)).filter((row): row is Row => row != null),
    [rowById, rowSelection.orderedSelected],
  )
  // An editor open as the grid closes to edits would go on offering its slider.
  useEffect(() => {
    if (readOnly) closeCellEditor()
  }, [readOnly, closeCellEditor])
  const [revealCell, setRevealCell] = useState<CueCellRef | null>(null)
  const cellGrid = useMemo(() => {
    const byRow = new Map<RowId, ReadonlySet<ColumnKey>>()
    const takes = (rowId: RowId, col: ColumnKey) => {
      let cols = byRow.get(rowId)
      if (!cols) {
        const row = rowById.get(rowId)
        cols = new Set(row == null || row.kind === 'divider' ? [] : buildCueRowCells(row, visibleColumns).map((c) => c.col))
        byRow.set(rowId, cols)
      }
      return cols.has(col)
    }
    return { rows: selectableOrder, cols: visibleColumns, takes }
  }, [rowById, selectableOrder, visibleColumns])
  const { anchor: rowAnchor, orderedSelected: rowsOrdered } = rowSelection
  const rowKeys = useMemo<SheetRowKeys>(
    () => ({
      onSelectAll: () => {
        clearCells()
        selectAllRaw()
      },
      onStep: (direction, extend) => {
        const next = arrowStepTarget(selectableOrder, { anchor: rowAnchor, orderedSelected: rowsOrdered }, direction, extend)
        if (next == null) return false
        selectRow(next, extend ? 'range' : 'replace')
        setScrollToRowId(next)
        return true
      },
    }),
    [clearCells, selectAllRaw, selectableOrder, rowAnchor, rowsOrdered, selectRow],
  )
  const cellKeys = useMemo<SheetCellKeys>(
    () => ({
      onStep: (direction, extend) => {
        const head = stepCellSelection(cellSelection, cellGrid, 'grid', direction, extend, () => {
          if (rowCountRef.current > 0) clearRows()
        })
        if (head == null) return false
        setRevealCell(head)
        return true
      },
    }),
    [cellSelection, cellGrid, clearRows],
  )
  // **A refused ⌫ or Enter in the editor is the editor's, never the transport's.** Locked, the show
  // binds ⌫ to BACK (`useTransportKeys`, which stands aside from a claimed key), and a cell
  // selected in the editor is the operator pointing at the cue, not at the running show: so both
  // are claimed here and ask to unlock, as the cue action set's refused actions do — or, where the
  // lock is not the operator's (another project's cue), are swallowed with the reason on the cells.
  // A typed `l` is left alone: it is the keyboard's own way back to editing.
  const dialogs = useCueActionDialogs()
  const { openUnlock } = dialogs
  const onRefused = useCallback(
    ({ key }: SheetKeyRefusal) => {
      if (key !== 'Backspace' && key !== 'Delete' && key !== 'Enter') return false
      if (onRequestUnlock != null) openUnlock(onRequestUnlock)
      return true
    },
    [onRequestUnlock, openUnlock],
  )
  // The Add latch (D7), touch's ⌘: every clear — Escape, Deselect, a tap on blank space — turns it off.
  const { control: addLatch, ref: addLatchRef, off: addLatchOff } = useAddLatch()
  const clearSelection = useCallback(() => {
    addLatchOff()
    return clearByLadder()
  }, [addLatchOff, clearByLadder])
  /** A click on a blank cell clears, unless it is building a selection (D1). */
  const onBackgroundClick = useCallback(
    (event?: CellClickEvent) => {
      if (!blankClickKeepsSelection(event, addLatchRef.current)) clearSelection()
    },
    [addLatchRef, clearSelection],
  )
  useSheetKeyboard<ColumnKey>({
    cellCount,
    permission,
    isCellSelected,
    onEscape: clearSelection,
    onOpen: openCellEditor,
    onClear: clearSelectedCells,
    onRefused,
    rowKeys,
    cellKeys,
    region,
  })
  const activeRegion = useActiveKeyRegion()
  const isRegion = activeRegion != null && activeRegion === region.current

  // ── Rows' gestures ─────────────────────────────────────────────────────────────────────────────
  const onRowClick = useCallback(
    (id: RowId, e: React.MouseEvent) => selectRow(id, latchedIntent(listSelectionIntentFor(e), addLatchRef.current)),
    [addLatchRef, selectRow],
  )
  const onToggleExpand = useCallback(
    (row: GroupRow | FixtureRow, options?: { level?: boolean }) => {
      if (options?.level) expandAll(row.kind === 'group' ? 'groups' : 'fixtures', !row.isExpanded)
      else if (row.kind === 'group') toggleGroupExpanded(row.name)
      else toggleFixtureExpanded(row.fixture.key)
    },
    [toggleGroupExpanded, toggleFixtureExpanded, expandAll],
  )
  /** A cell's click, by its modifiers (D1): the rows go first, since rows and cells are one selection. */
  const onBeginCellEdit = useCallback(
    (row: Row, col: ColumnKey, event?: CellClickEvent) => {
      if (row.kind === 'divider') return
      const { intent, detail } = cellClickIntent(event, addLatchRef.current)
      if (rowCountRef.current > 0) clearRows()
      cellSelection.click({ rowId: row.id, col }, intent, cellGrid, detail)
    },
    [addLatchRef, cellGrid, cellSelection, clearRows],
  )
  const onAdd = useCallback(
    (target: CueTarget) => {
      addTarget(target)
      setPickerOpen(false)
    },
    [addTarget],
  )

  const setRef = useRef<HTMLButtonElement | null>(null)
  const [marqueeDragging, setMarqueeDragging] = useState(false)
  const spreadColumns = useMemo<SpreadColumn[]>(
    () => marqueeByColumn.map(({ col, rows: colRows }) => ({ col, targets: expandRows(colRows) })),
    [marqueeByColumn],
  )
  const families = useMemo(() => cellFamilies(cellSelection.cells), [cellSelection.cells])
  const hasSelection = cellCount > 0 || rowSelection.count > 0
  const scopeLabel = `${store.cueLabel} own`

  const focus = view.focus
  const focusName =
    focus == null
      ? null
      : focus.type === 'group'
        ? focus.key
        : (rows.find((row): row is FixtureRow => row.kind === 'fixture' && row.fixture.key === focus.key)?.fixture.name ?? focus.key)
  const viewVerbs = compact ? null : focus != null ? (
    <Button variant="secondary" size="sm" onClick={view.dropFocus} title="List the cue's other rows too" data-cue-values-focus>
      <Filter className="size-3.5" />
      Only {focusName}
      <X className="size-3.5" />
    </Button>
  ) : (
    <>
      <Button
        variant={ownOnly ? 'secondary' : 'outline'}
        size="sm"
        aria-pressed={ownOnly}
        onClick={() => setOwnOnly((v) => !v)}
        title="List only the rows this cue holds itself"
      >
        <Filter className="size-3.5" />
        <span className="hidden @[700px]:inline">Own only</span>
      </Button>
      <Popover open={pickerOpen} onOpenChange={setPickerOpen}>
        <PopoverTrigger asChild>
          <Button variant="outline" size="sm" title="Add a fixture or a group to the grid" aria-label="Add fixtures">
            <Plus className="size-3.5" />
            <span className="hidden @[700px]:inline">Fixtures…</span>
          </Button>
        </PopoverTrigger>
        <PopoverContent align="end" className="max-h-[min(24rem,60vh)] w-64 overflow-y-auto p-0">
          <CueTargetPicker onSelect={onAdd} />
        </PopoverContent>
      </Popover>
      <Button
        variant={wholeRig ? 'secondary' : 'outline'}
        size="sm"
        aria-pressed={wholeRig}
        onClick={() => setWholeRig((v) => !v)}
        title="List every fixture in the rig"
      >
        <Grid3x3 className="size-3.5" />
        <span className="hidden @[700px]:inline">Whole rig</span>
      </Button>
      <ExpandAllButton
        closed={expandClosed}
        disabled={expandDisabled}
        onPress={(open) => expandAll('all', open)}
        labelClassName="hidden @[700px]:inline"
      />
    </>
  )

  return (
    <div className="flex min-h-0 flex-1 flex-col" data-cue-values-grid data-key-active={isRegion ? '' : undefined}>
      {dialogs.local}
      {putIntoLook != null && <PutIntoLookDialog values={putting} send={sendPut} onClose={closePutting} />}
      <div className="@container">
        <SelectionBar
          rowLabel={rowSelection.count > 0 ? `${rowSelection.count} ${rowSelection.count === 1 ? 'row' : 'rows'}` : null}
          cellLabel={cellCount > 0 ? `${cellCount} ${cellCount === 1 ? 'cell' : 'cells'}` : null}
          family={families.length === 1 ? FAMILY_LABELS[families[0]].singular : null}
          hints={{ entry: !readOnly && cellCount > 0, clear: !readOnly && cellCount > 0 }}
          strip={readOnlyReason != null ? <span className="truncate text-xs text-muted-foreground">{readOnlyReason}</span> : undefined}
          foldForStrip={false}
          marqueeDragging={marqueeDragging}
          addLatch={addLatch}
          // With nothing selected the bar is the kit's reserved row, which draws no verbs — so the
          // three view verbs ride its chip slot there, and the verbs slot once something is.
          chip={hasSelection ? undefined : <div className="ml-auto flex shrink-0 items-center gap-2">{viewVerbs}</div>}
          verbs={
            !hasSelection ? null : (
            <div className="ml-auto flex shrink-0 items-center gap-2">
              {cellCount > 0 && (
                <CellSelectionActions
                  copy={copy}
                  permission={permission}
                  setRef={setRef}
                  onSet={toggleCellEditor}
                  onClear={clearSelectedCells}
                  spread={<SpreadPopover columns={spreadColumns} projectId={store.projectId} scopeLabel={scopeLabel} />}
                />
              )}
              {puts && (
                <PutIntoLookButton
                  onPress={() => putReach(cellCount > 0 ? marqueeByColumn : visibleColumns.map((col) => ({ col, rows: selectedRows })))}
                />
              )}
              {cellCount > 0 && <span aria-hidden className="h-5 w-px bg-border" />}
              {viewVerbs}
              {hasSelection && (
                <Button variant="ghost" size="sm" onClick={clearSelection} title="Deselect all">
                  <X className="size-3.5" />
                  <span className="hidden @[700px]:inline">Deselect</span>
                </Button>
              )}
            </div>
            )
          }
        />
      </div>
      {!compact && <CueCopyTheValues store={store} selection={view.selectionTargets} heads={view.selectionHeads} readOnlyReason={readOnlyReason} />}
      {store.cookFailed ? (
        <p className="px-3 py-4 text-xs text-muted-foreground">
          The cue’s composed values could not be read. The desk composes the current project’s cues
          only.
        </p>
      ) : !store.loaded ? (
        <p className="px-3 py-4 text-xs text-muted-foreground">Reading the cue…</p>
      ) : rows.length === 0 ? (
        <p className="px-3 py-4 text-xs text-muted-foreground">
          This cue holds no values. <span className="font-medium">+ Fixtures…</span> or{' '}
          <span className="font-medium">Whole rig</span> to give it some.
        </p>
      ) : (
        <div className={cn('flex min-h-[12rem] flex-1 flex-col', readOnly && 'cursor-default')}>
          <FixturesTable
            rows={rows}
            visibleColumns={visibleColumns}
            isSelected={rowSelection.isSelected}
            onRowClick={onRowClick}
            onToggleExpand={onToggleExpand}
            onBeginCellEdit={onBeginCellEdit}
            onCellCommit={onCellCommit}
            onBackToLook={backToLook}
            onPutIntoLook={puts ? (row, col) => putReach(reachOf(row, col)) : undefined}
            batchFor={batchFor}
            scopeLabel={scopeLabel}
            onShowInfo={noop}
            fixtureColours={fixtureColours}
            scrollToRowId={scrollToRowId}
            onScrolledToRow={() => setScrollToRowId(null)}
            revealCell={revealCell}
            onRevealedCell={() => setRevealCell(null)}
            cellSelection={tableCellSelection}
            onRowMarquee={setRows}
            keyboardOpen={keyboardOpen}
            closeEditorCell={closeEditorCell}
            editorAnchorRef={setRef}
            onMarqueeDragChange={setMarqueeDragging}
            onBackgroundClick={onBackgroundClick}
            addLatch={addLatch.on}
            selectionDimmed={!isRegion}
          />
        </div>
      )}
    </div>
  )
}

function noop() {}

/**
 * The cue's line about its references and *Copy the values…* (palette-references plan D22), over
 * the reference rows the Values selection reaches ([cueReferencesIn]) else all of them.
 */
function CueCopyTheValues({
  store,
  selection,
  heads,
  readOnlyReason,
}: {
  store: CueRowStoreValue
  selection: readonly CueTarget[]
  heads: readonly string[]
  readOnlyReason: string | null
}) {
  const selected = useMemo(() => cueReferencesIn(store.referenceRows, selection, heads), [selection, heads, store.referenceRows])
  if (store.referenceRows.length === 0) return null
  return (
    <div className="border-b px-3 py-1.5">
      <CopyTheValues
        rows={store.referenceRows}
        selected={selected}
        owner={store.cueLabel}
        disabled={readOnlyReason}
        onCopy={store.hardenRows}
      />
    </div>
  )
}

/**
 * A drag's commits at ~30 Hz with a trailing call — the programmer container's throttle
 * (`FixturesListContainer`'s `scheduleCommit`), for its reason: an editor fires per pointer move, and
 * every commit here re-renders the rows that read the draft. A commit for another cell lands the
 * pending one first, per-axis position commits merge within a window, and an unmount lands what is
 * pending, so nothing is dropped.
 */
function useThrottledCommit(commitNow: (row: Row, col: ColumnKey, commit: CellCommit) => void) {
  const commitNowRef = useRef(commitNow)
  commitNowRef.current = commitNow
  const pendingRef = useRef<{ key: string; row: Row; col: ColumnKey; commit: CellCommit } | null>(null)
  const timerRef = useRef<number | null>(null)
  const flush = useCallback(function flush() {
    const pending = pendingRef.current
    pendingRef.current = null
    if (pending) {
      commitNowRef.current(pending.row, pending.col, pending.commit)
      timerRef.current = window.setTimeout(flush, COMMIT_FLOOR_MS)
    } else {
      timerRef.current = null
    }
  }, [])
  useEffect(
    () => () => {
      if (timerRef.current != null) window.clearTimeout(timerRef.current)
      timerRef.current = null
      const pending = pendingRef.current
      pendingRef.current = null
      if (pending) commitNowRef.current(pending.row, pending.col, pending.commit)
    },
    [],
  )
  return useCallback(
    (row: Row, col: ColumnKey, next: CellCommit) => {
      const key = `${row.id}\u0000${col}${commitKeySuffix(next)}`
      const pending = pendingRef.current
      if (pending && pending.key !== key) {
        pendingRef.current = null
        commitNowRef.current(pending.row, pending.col, pending.commit)
      }
      if (timerRef.current == null) {
        commitNowRef.current(row, col, next)
        timerRef.current = window.setTimeout(flush, COMMIT_FLOOR_MS)
        return
      }
      const prev = pendingRef.current
      const commit =
        prev && prev.commit.kind === 'position' && next.kind === 'position' ? mergePositionCommits(prev.commit, next) : next
      pendingRef.current = { key, row, col, commit }
    },
    [flush],
  )
}

/** The throttle's floor — the programmer grid's 33 ms. */
const COMMIT_FLOOR_MS = 33

/** Every head a set of rows stands for — a group row its members. */
function expandRows(rows: readonly Row[]) {
  return expandSelectionToTargets(rows, new Set(rows.map((row) => row.id)))
}

/**
 * A group row's commit, as **one group own row**: the value clamped against the first member that
 * takes the column, written under the group's name. A group whose members cannot take the commit's
 * shape writes nothing.
 *
 * A colour with a white component is written against a member **without** a white channel where
 * the group has one, so the writer folds the white into RGB: the desk writes a group's colour row
 * verbatim on every member and drops the white on a head that has none, so pure white written as
 * `w 255` over a mixed group would black out its RGB heads. The RGBW heads take the fold as an
 * RGB white, the live arm's answer for a mixed group too.
 *
 * A control some members lack is still one row: the desk plays a group row on the members that have
 * its attribute and skips the rest.
 */
function writeGroupRow(writers: ReturnType<typeof cueCellWriters>, row: GroupRow, col: ColumnKey, commit: CellCommit) {
  const foldsWhite = (member: GroupRow['members'][number]) => {
    const resolution = resolveCell(member.attributes, col)
    return resolution?.kind === 'colour' && !resolution.attribute.whiteChannel
  }
  const members =
    commit.kind === 'colour' && (commit.w ?? 0) > 0
      ? [...row.members.filter(foldsWhite), ...row.members.filter((m) => !foldsWhite(m))]
      : row.members
  for (const member of members) {
    const resolution = resolveCell(member.attributes, col)
    if (resolution == null || !commitMatchesResolution(commit, resolution)) continue
    applyPlannedWrite(writers, {
      target: { key: row.name, attributes: member.attributes },
      resolution,
      commit: clampCommitToResolution(commit, resolution),
    })
    return
  }
}

/**
 * The property names a group row's own row is stored under in this column. For Controls, every
 * member's, so ⌫ releases a control row however it came to be stored.
 */
function groupAttributeNames(row: GroupRow, col: ColumnKey): string[] {
  if (col === 'controls') {
    return [...new Set(row.members.flatMap((member) => resolutionAttributeNames(resolveCell(member.attributes, col))))]
  }
  for (const member of row.members) {
    const resolution = resolveCell(member.attributes, col)
    if (resolution != null) return resolutionAttributeNames(resolution)
  }
  return []
}

