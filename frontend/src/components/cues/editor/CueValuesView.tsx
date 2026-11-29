import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode } from 'react'
import { buildRows, paletteTargetsFor, selectedRowTargets, type Row, type RowId } from '@/components/fixtures-list/rowModel'
import type { ColumnKey } from '@/components/fixtures-list/columns'
import { useCellSelection, type CellSelection } from '@/components/sheet/useCellSelection'
import { useLocalListSelection, type LocalListSelection } from '@/components/sheet/useLocalListSelection'
import type { ListSelectIntent } from '@/components/sheet/listSelectionModel'
import type { CellRef } from '@/components/sheet/cellSelectionModel'
import { useFixtureLookup } from '@/hooks/useFixtureLookup'
import { useVisibleFixtureListQuery } from '@/store/fixtures'
import { useGroupListQuery } from '@/store/groups'
import type { CueTarget } from '@/api/cuesApi'
import { useCueRowStore, type CueRowStoreValue } from './CueRowStore'
import { anyClosed, applyExpandAll, heldOpen, shownExpandable, type ExpandLevel } from '@/components/fixtures-list/expandAll'

/**
 * The Values grid's rows, view toggles and selection, held by the editor rather than the grid
 * (show-cue-editing plan §4.1): the Looks tab's *+ Look*, *+ Palette* and *Targets* and the FX tab's
 * *+ Effect* act on the Values selection, and a tab switch unmounts the grid. Local state, never the
 * desk's selection (P2).
 */
export interface CueValuesView {
  rows: Row[]
  wholeRig: boolean
  setWholeRig: (next: boolean | ((prev: boolean) => boolean)) => void
  ownOnly: boolean
  setOwnOnly: (next: boolean | ((prev: boolean) => boolean)) => void
  addTarget: (target: CueTarget) => void
  toggleGroupExpanded: (name: string) => void
  toggleFixtureExpanded: (key: string) => void
  /** Expand all (`open`) or Collapse all over [level] of the rows shown (programmer-fixes D13). */
  expandAll: (level: ExpandLevel, open: boolean) => void
  /** Something shown is closed, so the button reads *Expand all*. */
  expandClosed: boolean
  /** Nothing shown opens or closes. */
  expandDisabled: boolean
  rowSelection: LocalListSelection
  cellSelection: CellSelection<ColumnKey>
  /** A marquee's cells, clearing a row selection first — the one selection in two shapes. */
  selectCells: (hits: readonly CellRef<ColumnKey>[], intent: ListSelectIntent) => void
  selectRow: (id: RowId, intent?: ListSelectIntent) => void
  setRows: (ids: readonly RowId[]) => void
  /** Escape's ladder — cells, then rows — answering whether it cleared anything. */
  clearByLadder: () => boolean
  rowById: ReadonlyMap<RowId, Row>
  /**
   * What the selection stands for, in row order: a group row as its group, a fixture as itself, a
   * cell by its element key — the rows a marquee covers, else the selected rows.
   */
  selectionTargets: readonly CueTarget[]
  /** The heads the selection stands for: a group row's shown members, a fixture and its cells, a cell. */
  selectionHeads: readonly string[]
  /** The one fixture or group the rows are narrowed to, or null. */
  focus: CueTarget | null
  /** Lift the narrowing until the host asks for another target. */
  dropFocus: () => void
}

const CueValuesViewContext = createContext<CueValuesView | null>(null)

export function useCueValuesView(): CueValuesView | null {
  return useContext(CueValuesViewContext)
}

const NO_TARGETS: readonly CueTarget[] = []
const NO_HEADS: readonly string[] = []

/**
 * [focus] narrows the rows to one fixture or group, whatever the cue holds elsewhere: a fixture's
 * row, its cells open; a group's row, its members open (lighting7 timeline-rig plan D15).
 */
export function CueValuesViewProvider({ focus, children }: { focus?: CueTarget | null; children: ReactNode }) {
  const store = useCueRowStore()
  if (store == null) return <>{children}</>
  return <ViewProvider store={store} focus={focus ?? null}>{children}</ViewProvider>
}

function ViewProvider({ store, focus: asked, children }: { store: CueRowStoreValue; focus: CueTarget | null; children: ReactNode }) {
  const askedKey = asked == null ? null : `${asked.type}\u0000${asked.key}`
  const [dropped, setDropped] = useState<string | null>(null)
  const focus = useMemo<CueTarget | null>(() => {
    if (askedKey == null || askedKey === dropped) return null
    const [type, key] = askedKey.split('\u0000')
    return { type: type as CueTarget['type'], key: key! }
  }, [askedKey, dropped])
  const dropFocus = useCallback(() => setDropped(askedKey), [askedKey])
  const { fixtures: allFixtures } = useFixtureLookup()
  const { data: visibleFixtures } = useVisibleFixtureListQuery()
  const { data: groups } = useGroupListQuery()
  const [wholeRig, setWholeRig] = useState(false)
  const [ownOnly, setOwnOnly] = useState(false)
  const [added, setAdded] = useState<ReadonlySet<string>>(new Set())
  const [addedGroups, setAddedGroups] = useState<ReadonlySet<string>>(new Set())
  const focusGroup = focus?.type === 'group' ? focus.key : null
  const [expandedGroups, setExpandedGroups] = useState<ReadonlySet<string>>(() => new Set(focusGroup == null ? [] : [focusGroup]))
  // A focused group opens once, when the focus arrives, so the operator can still fold it.
  const [openedFor, setOpenedFor] = useState(focusGroup)
  if (openedFor !== focusGroup) {
    setOpenedFor(focusGroup)
    if (focusGroup != null) setExpandedGroups((open) => new Set([...open, focusGroup]))
  }
  // The operator's word on a fixture, open or shut, over the cue's own rule (it opens where the cue
  // holds one of its elements). Explicit rather than a toggle, so a value written into a cell — the
  // cue now holding it — never folds the fixture under the operator.
  const [expandChosen, setExpandChosen] = useState<ReadonlyMap<string, boolean>>(new Map())

  /** Fixtures the cue holds an element of, which open by themselves. */
  const autoOpen = useMemo(() => {
    const open = new Set<string>()
    for (const f of allFixtures ?? []) if ((f.elements ?? []).some((e) => store.heads.has(e.key))) open.add(f.key)
    return open
  }, [allFixtures, store.heads])

  // ── The rows (D14) ─────────────────────────────────────────────────────────────────────────────
  const rows = useMemo<Row[]>(() => {
    const fixtures = allFixtures ?? []
    const visible = new Set((visibleFixtures ?? []).map((f) => f.key))
    const holds = (key: string) => store.heads.has(key)
    const ownHolds = (key: string) => store.ownTargets.has(key)
    const elementKeysOf = (f: (typeof fixtures)[number]) => (f.elements ?? []).map((e) => e.key)
    const held = (f: (typeof fixtures)[number]) => holds(f.key) || elementKeysOf(f).some(holds)
    const ownHeld = (f: (typeof fixtures)[number]) => ownHolds(f.key) || elementKeysOf(f).some(ownHolds)
    const focusOn = (f: (typeof fixtures)[number]) => f.key === focus?.key || elementKeysOf(f).includes(focus?.key ?? '')
    const shown =
      focus != null
        ? focus.type === 'fixture'
          ? fixtures.filter(focusOn)
          : []
        : fixtures.filter((f) => (ownOnly ? ownHeld(f) : held(f) || added.has(f.key) || (wholeRig && visible.has(f.key))))
    // Cells under a multi-head fixture where the cue holds them, unless the operator chose otherwise.
    const expandedFixtures = new Set<string>()
    for (const f of [...shown, ...(visibleFixtures ?? [])]) {
      if (expandChosen.get(f.key) ?? (autoOpen.has(f.key) || (focus?.type === 'fixture' && focusOn(f)))) expandedFixtures.add(f.key)
    }
    const groupNames =
      focus != null ? new Set(focus.type === 'group' ? [focus.key] : []) : new Set([...store.ownGroups, ...(ownOnly ? [] : addedGroups)])
    const groupSummaries = (groups ?? []).filter((g) => groupNames.has(g.name))
    // A group row's members are the ones the rig shows — never an infrastructure fixture.
    const groupRows = buildRows({
      fixtures: visibleFixtures ?? [],
      groups: groupSummaries,
      expandedGroups,
      expandedFixtures,
      textFilter: '',
    }).filter((row) => row.kind === 'group' || (row.kind !== 'divider' && row.parentGroup !== undefined))
    const fixtureRows = buildRows({
      fixtures: shown,
      groups: [],
      expandedGroups: new Set(),
      expandedFixtures,
      textFilter: '',
      groupByGroups: false,
    })
    if (groupRows.length > 0 && fixtureRows.length > 0) {
      return [...groupRows, { kind: 'divider', id: 'divider:cue-fixtures', label: 'Fixtures' }, ...fixtureRows]
    }
    return [...groupRows, ...fixtureRows]
  }, [allFixtures, visibleFixtures, groups, store.heads, store.ownTargets, store.ownGroups, ownOnly, wholeRig, added, addedGroups, expandedGroups, expandChosen, autoOpen, focus])

  // ── One selection, two shapes ──────────────────────────────────────────────────────────────────
  const selectableOrder = useMemo(() => rows.filter((row) => row.kind !== 'divider').map((row) => row.id), [rows])
  const visibleRowIds = useMemo(() => new Set(rows.map((row) => row.id)), [rows])
  const rowSelection = useLocalListSelection(selectableOrder)
  const cellSelection = useCellSelection<ColumnKey>(visibleRowIds)
  const { count: cellCount, clear: clearCells } = cellSelection
  const rowCountRef = useRef(rowSelection.count)
  rowCountRef.current = rowSelection.count
  const { select: selectRowRaw, setSelection: setRowsRaw, clear: clearRows } = rowSelection
  const selectCells = useCallback(
    (hits: readonly CellRef<ColumnKey>[], intent: ListSelectIntent) => {
      if (hits.length > 0 && rowCountRef.current > 0) clearRows()
      cellSelection.select(hits, intent)
    },
    [cellSelection, clearRows],
  )
  const selectRow = useCallback(
    (id: RowId, intent?: ListSelectIntent) => {
      clearCells()
      selectRowRaw(id, intent)
    },
    [clearCells, selectRowRaw],
  )
  const setRows = useCallback(
    (ids: readonly RowId[]) => {
      clearCells()
      setRowsRaw(ids)
    },
    [clearCells, setRowsRaw],
  )
  const clearByLadder = useCallback(() => {
    if (cellCount > 0) {
      clearCells()
      return true
    }
    if (rowSelection.count > 0) {
      clearRows()
      return true
    }
    return false
  }, [cellCount, clearCells, clearRows, rowSelection.count])
  const rowById = useMemo(() => new Map(rows.map((row) => [row.id, row])), [rows])

  const selectedIds = useMemo(
    () => (cellCount > 0 ? new Set(cellSelection.cells.map((cell) => cell.rowId)) : rowSelection.selectedIds),
    [cellCount, cellSelection.cells, rowSelection.selectedIds],
  )
  const selectionTargets = useMemo(
    () => (selectedIds.size === 0 ? NO_TARGETS : (selectedRowTargets(rows, selectedIds) as CueTarget[])),
    [selectedIds, rows],
  )
  const selectionHeads = useMemo(() => {
    if (selectedIds.size === 0) return NO_HEADS
    const cellsOf = new Map((allFixtures ?? []).map((f) => [f.key, (f.elements ?? []).map((e) => e.key)]))
    return paletteTargetsFor(rows, selectedIds).flatMap((target) => [target.key, ...(cellsOf.get(target.key) ?? [])])
  }, [selectedIds, rows, allFixtures])

  const shownTree = useMemo(() => shownExpandable(rows), [rows])
  const isFixtureOpen = useCallback((key: string) => expandChosen.get(key) ?? autoOpen.has(key), [autoOpen, expandChosen])
  const expandClosed = anyClosed(shownTree, (name) => expandedGroups.has(name), isFixtureOpen)
  const expandDisabled = shownTree.groups.length === 0 && shownTree.fixtures.length === 0
  const expandAll = useCallback(
    (level: ExpandLevel, open: boolean) => {
      const openFixtures = new Set(shownTree.fixtures.filter(isFixtureOpen))
      const next = applyExpandAll(
        { groups: expandedGroups, fixtures: openFixtures },
        shownTree,
        heldOpen(rows, selectedIds),
        level,
        open,
      )
      if (next.groups !== expandedGroups) setExpandedGroups(next.groups)
      if (next.fixtures !== openFixtures) {
        setExpandChosen((prev) => {
          const chosen = new Map(prev)
          for (const key of shownTree.fixtures) chosen.set(key, next.fixtures.has(key))
          return chosen
        })
      }
    },
    [shownTree, isFixtureOpen, expandedGroups, rows, selectedIds],
  )

  const addTarget = useCallback((target: CueTarget) => {
    if (target.type === 'group') setAddedGroups((prev) => new Set(prev).add(target.key))
    else setAdded((prev) => new Set(prev).add(target.key))
  }, [])
  const toggleGroupExpanded = useCallback((name: string) => setExpandedGroups((prev) => toggled(prev, name)), [])
  const toggleFixtureExpanded = useCallback(
    (key: string) => setExpandChosen((prev) => new Map(prev).set(key, !isFixtureOpen(key))),
    [isFixtureOpen],
  )

  const value = useMemo<CueValuesView>(
    () => ({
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
      selectionTargets,
      selectionHeads,
      focus,
      dropFocus,
    }),
    [focus, dropFocus, rows, wholeRig, ownOnly, addTarget, toggleGroupExpanded, toggleFixtureExpanded, expandAll, expandClosed, expandDisabled, rowSelection, cellSelection, selectCells, selectRow, setRows, clearByLadder, rowById, selectionTargets, selectionHeads],
  )
  return <CueValuesViewContext.Provider value={value}>{children}</CueValuesViewContext.Provider>
}

function toggled(prev: ReadonlySet<string>, key: string): ReadonlySet<string> {
  const next = new Set(prev)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  return next
}
