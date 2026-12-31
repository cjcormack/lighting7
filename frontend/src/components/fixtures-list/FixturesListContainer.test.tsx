// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { StrictMode } from 'react'
import { toast } from 'sonner'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ReactNode } from 'react'
import type { CellSelection } from '../sheet/useCellSelection'
import type { ColumnKey } from './columns'
import type { Row, RowId } from './rowModel'
import type { ProgrammerScope } from '../programmer/ProgrammerScope'
import { chan, colourProp, makeFixture, makePixelBar, sliderProp } from '../../test/fixtureFactories'
import type { CellOpenRequest } from '../sheet/useCellEditorRequests'
import type { CellClickEvent } from '../sheet/cellSelectionModel'
import type { CellCommit } from './rowModel'

/**
 * What the three lists now share, asserted at the seam where they used to differ.
 *
 * `FixturesTable`'s own suite pins the *gestures* a grid with a cell selection has. This one pins
 * that the two plain list routes are given one at all — they were not until this session, which is
 * what made a click on a value cell mean "select this row and open its editor" there and "select
 * this cell" on the programmer — and that the effect sweep behind ⌫ is mounted with it.
 *
 * Everything store-connected is a fake: the subject is the container's wiring, not the data.
 */
const rowSelection = vi.hoisted(() => {
  const state = {
    ids: new Set<RowId>(),
    /** The rows the last render showed, which the slice's row door keeps the selection to. */
    visibleOrder: [] as readonly RowId[],
    select: vi.fn(),
    clear: vi.fn(),
    // The row door, faked the way the slice behaves: it replaces the selection with the ids that are
    // shown, so a later render reads back what was set. The scope-switch test below needs that.
    setSelection: vi.fn((ids: readonly RowId[]) => {
      state.ids = new Set(ids.filter((id) => state.visibleOrder.includes(id)))
    }),
  }
  return state
})
vi.mock('./useListSelection', async () => {
  const actual = await vi.importActual<typeof import('./useListSelection')>('./useListSelection')
  const { useEffect } = await import('react')
  return {
    listSelectionIntentFor: actual.listSelectionIntentFor,
    usePublishSelectionTargets: () => {},
    usePublishRowTargets: () => {},
    useListSelection: (visibleOrder: readonly RowId[]) => {
      rowSelection.visibleOrder = visibleOrder
      // The hook drops its scope when the list goes away.
      useEffect(
        () => () => {
          rowSelection.ids = new Set()
        },
        [],
      )
      return {
        selectedIds: rowSelection.ids,
        orderedSelected: [...rowSelection.ids],
        // The last id set, as the slice's range pivot is — what the tree keys open and close.
        anchor: [...rowSelection.ids].at(-1) ?? null,
        count: rowSelection.ids.size,
        isSelected: (id: RowId) => rowSelection.ids.has(id),
        select: rowSelection.select,
        selectAll: vi.fn(),
        clear: rowSelection.clear,
        setSelection: rowSelection.setSelection,
      }
    },
  }
})

/** The programmer's scope, flipped by the test rather than by a band. `null` on the plain lists. */
const programmerScope = vi.hoisted(() => ({ value: null as ProgrammerScope | null }))
vi.mock('../programmer/ProgrammerScope', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../programmer/ProgrammerScope')>()),
  useProgrammerScope: () => programmerScope.value,
}))

// Through the shared factory, like every other suite in this directory: a hand-rolled partial
// would not carry the fields a real `Fixture` always has, so a render path that started reading
// one would find `undefined` here and a value on the rig.
// `a` resolves a Dimmer and a Colour cell, which is what the claimed-open tests below open; the
// rest of the suite only needs rows to exist.
const FIXTURES = [
  makeFixture('a', [sliderProp('dimmer', 'dimmer', chan(1)), colourProp('rgbColour', chan(2), chan(3), chan(4))], { name: 'SL Wash 1' }),
  makeFixture('b', [], { name: 'SL Wash 2' }),
  // A multi-head fixture, so a row can be opened by → — the tree keys the cell arrows must not take.
  makePixelBar('c', 2, [], { name: 'Pixel Bar' }),
  // Infrastructure: the raw list carries it and the visible one does not, so the list must read
  // the visible one to leave it out.
  makeFixture('hazer-power', [sliderProp('dimmer', 'dimmer', chan(40))], { name: 'Hazer power', infrastructure: true }),
  // Two Intensity columns, Dimmer and Strobe: what Set on rows must not put under one editor.
  makeFixture('d', [sliderProp('dimmer', 'dimmer', chan(50)), sliderProp('strobe', 'strobe', chan(51))], { name: 'Strobe wash', groups: ['Front'] }),
]
vi.mock('../../store/fixtures', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../store/fixtures')>()),
  useFixtureListQuery: () => ({ data: FIXTURES, isLoading: false }),
  useVisibleFixtureListQuery: () => ({ data: FIXTURES.filter((f) => !f.infrastructure), isLoading: false }),
}))
/** The desk's current project, which judges stored expansion against the rig; the route's by default. */
const currentProject = vi.hoisted(() => ({ id: 1 }))
vi.mock('@/store/projects', () => ({ useCurrentProjectQuery: () => ({ data: { id: currentProject.id } }) }))
/** The groups a test patches in; none by default. */
const groupList = vi.hoisted(() => ({ value: [] as unknown[] }))
vi.mock('../../store/groups', () => ({ useGroupListQuery: () => ({ data: groupList.value, isLoading: false }) }))
// Release stops a selection effect it released whole through the REST delete; nothing here runs one.
vi.mock('@/store/fixtureFx', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/fixtureFx')>()),
  useRemoveFxMutation: () => [() => ({ unwrap: () => Promise.resolve() })],
}))
/** Every `programmer.clearTarget` *Release n* sent — the frame the desk's W2 answers. */
const releaseFrames = vi.hoisted(() => ({ calls: [] as unknown[][] }))
/** What the programmer holds, by `target·property`. */
const held = vi.hoisted(() => ({ entries: new Map<string, unknown>() }))
/** The channel store *Lit* reads, which a test drives; empty and silent by default. */
const channels = vi.hoisted(() => ({
  values: new Map<string, number>(),
  listeners: new Set<(updates: Map<string, number>) => void>(),
  set(key: string, value: number) {
    this.values.set(key, value)
    for (const listener of this.listeners) listener(new Map([[key, value]]))
  },
}))
vi.mock('@/api/lightingApi', async () => {
  const { lightingApiMock } = await import('@/test/backendMock')
  const base = lightingApiMock().lightingApi as Record<string, unknown>
  const programmer = new Proxy(base.programmer as Record<string, unknown>, {
    get: (target, prop: string) =>
      prop === 'clearTarget'
        ? (...args: unknown[]) => {
            releaseFrames.calls.push(args)
            return Promise.resolve({ targetType: args[0], targetKey: args[1], values: 1, fx: 0, partial: [] })
          }
        : prop === 'getKeyState'
          ? (key: string, attribute: string) => ({ entry: held.entries.get(`${key}·${attribute}`) })
          : target[prop],
  })
  const channelApi = {
    getAll: () => channels.values,
    subscribe: (listener: (updates: Map<string, number>) => void) => {
      channels.listeners.add(listener)
      return { unsubscribe: () => channels.listeners.delete(listener) }
    },
  }
  return {
    lightingApi: new Proxy(base, {
      get: (target, prop: string) => (prop === 'programmer' ? programmer : prop === 'channels' ? channelApi : target[prop]),
    }),
  }
})
vi.mock('sonner', () => ({ toast: { success: vi.fn(), warning: vi.fn(), error: vi.fn(), info: vi.fn() } }))
/** Whether *Lit* is the real hook over `channels`; a test sets it before it renders, never after. */
const lit = vi.hoisted(() => ({ real: false }))
vi.mock('./useLitFixtureKeys', async (importOriginal) => {
  const actual = await importOriginal<typeof import('./useLitFixtureKeys')>()
  return {
    useLitFixtureKeys: (fixtures: Parameters<typeof actual.useLitFixtureKeys>[0]) =>
      lit.real ? actual.useLitFixtureKeys(fixtures) : new Set<string>(),
  }
})
vi.mock('@/hooks/useFixtureColourIndex', () => ({ useFixtureColourIndex: () => new Map() }))
vi.mock('./useDeskSelectionBridge', () => ({ useDeskSelectionBridge: () => {} }))
// The plain lists' row C reads the press mask through the store; there is no Provider here, and
// on these routes the answer is the marquee's own families anyway (they never bridge).
vi.mock('@/store/selection', () => ({
  usePressFamilies: (local: unknown) => local,
  useDeskSelectionSnapshot: () => ({ targets: [], families: null, source: null }),
  unlinkFromDeskNow: () => {},
}))
// The plain lists draw the kit's selection bar as their row C (CLAUDE.md §List shell), and it asks
// the viewport's height; jsdom has no `matchMedia`, and a desk is tall.
vi.mock('../../hooks/useMediaQuery', () => ({ useMediaQuery: () => false }))
/** Every planned write the container applied, as `target key · commit kind`. */
const writes = vi.hoisted(() => ({ list: [] as string[], cleared: [] as string[] }))
vi.mock('./useCellWriters', () => ({
  useCellWriters: () => ({ clearValue: (key: string, attribute: string) => writes.cleared.push(`${key}·${attribute}`) }),
  applyInOneStep: (_writers: unknown, planned: { target: { key: string }; commit: { kind: string } }[]) => {
    for (const write of planned) writes.list.push(`${write.target.key}·${write.commit.kind}`)
  },
  clearCellsStep: () => ({ key: 'clear', label: 'Release' }),
  sheetCellName: (key: string) => key,
}))
/** Whether the primary pointer is a finger, which is where the *Add* latch is drawn. */
const pointer = vi.hoisted(() => ({ coarse: false }))
vi.mock('@/hooks/useCoarsePointer', () => ({ useCoarsePointer: () => pointer.coarse }))
/** The gate under test: `enabled`, which decides whether the FX subscription is mounted at all. */
const clearCellFx = vi.hoisted(() => ({ enabled: undefined as boolean | undefined, found: false }))
vi.mock('./useClearCellFx', () => ({
  useClearCellFx: (enabled: boolean) => {
    clearCellFx.enabled = enabled
    return () => clearCellFx.found
  },
}))
// The selection toolbar and the cell verbs are store-connected and have suites of their own;
// what matters here is only that selecting a cell is what summons them.
vi.mock('./SelectionToolbar', () => ({
  SelectionToolbar: ({ actions }: { actions: ReactNode }) => (
    <div data-testid="toolbar">{actions}</div>
  ),
}))
vi.mock('../sheet/CellSelectionActions', () => ({
  CellSelectionActions: () => <span data-testid="cell-verbs" />,
}))
/** What *Put into the Look…* was opened over. */
const putting = vi.hoisted(() => ({ values: null as null | readonly unknown[] }))
vi.mock('../programmer/ProgrammerPutIntoLook', () => ({
  ProgrammerPutIntoLook: ({ values }: { values: readonly unknown[] | null }) => {
    putting.values = values
    return null
  },
}))
vi.mock('./SpreadPopover', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./SpreadPopover')>()),
  SpreadPopover: ({ seed, columns }: { seed?: { key: number } | null; columns?: readonly { col: string; targets: readonly { key: string }[] }[] }) => (
    <span
      data-testid="row-spread"
      data-seed={seed == null ? '' : JSON.stringify(seed)}
      data-columns={JSON.stringify((columns ?? []).map((c) => [c.col, c.targets.map((t) => t.key)]))}
    />
  ),
}))
// Row C's FX reads the window's pair and opens the picker; `ProgrammerAddFx.test.tsx` has it. The
// stand-in opens and closes as the real one does, holding *Lit* while open (D21).
vi.mock('../programmer/ProgrammerAddFxButton', async () => {
  const { useState } = await import('react')
  const { useLitHold } = await import('../../lib/litHold')
  return {
    ProgrammerAddFxButton: function ProgrammerAddFxButton({ projectId }: { projectId: number }) {
      const [open, setOpen] = useState(false)
      useLitHold(open)
      return (
        <span data-testid="row-fx" data-project={projectId}>
          <button data-testid="row-fx-toggle" onClick={() => setOpen(!open)} />
          {open && <span data-testid="fx-picker" />}
        </span>
      )
    },
  }
})
// Row C's rig verbs and the heads chip's writes are store-connected, with suites of their own.
const rigRelease = vi.hoisted(() => vi.fn())
vi.mock('./RigVerbs', () => ({
  useRigVerbs: () => ({ highlight: { release: rigRelease } }),
  LocateControl: () => <span data-testid="locate" />,
  HighlightButton: () => <span data-testid="highlight" />,
}))
/** The landing the container hands the heads chip's writes, which a test calls as they would. */
const listWrites = vi.hoisted(() => ({ land: null as ((targets: { type: 'fixture' | 'group'; key: string }[]) => void) | null }))
vi.mock('./useListSelectionWrites', () => ({
  useListSelectionWrites: (args: { land: (targets: { type: 'fixture' | 'group'; key: string }[]) => void }) => {
    listWrites.land = args.land
    return { subselect: vi.fn(), pickColour: vi.fn() }
  },
}))
vi.mock('../groups/FixtureDetailModal', () => ({ FixtureDetailModal: () => null }))
vi.mock('../fixtures/GroupDetailModal', () => ({ GroupDetailModal: () => null }))
const router = vi.hoisted(() => ({ search: '', setSearchParams: vi.fn(), searchParamReads: 0 }))
vi.mock('react-router', () => ({
  useNavigate: () => vi.fn(),
  useSearchParams: () => {
    router.searchParamReads++
    return [new URLSearchParams(router.search), router.setSearchParams]
  },
}))

/**
 * The table, stubbed down to the two things this suite asks about: whether it was handed a cell
 * selection, and what the container does with a click on one of its cells.
 */
const table = vi.hoisted(() => ({
  cellSelection: undefined as CellSelection<ColumnKey> | undefined,
  rows: [] as readonly Row[],
  toggleExpand: null as ((row: Row, options?: { level?: boolean }) => void) | null,
  closeEditorCell: null as { rowId: string; col: ColumnKey } | null,
  /** Draw the DOM shape of an open cell editor, which is how the container finds one to close. */
  editorOpen: false,
  /** Every open request the container handed the table — what would have opened a popover. */
  keyboardOpens: [] as CellOpenRequest<ColumnKey>[],
  /** The last cell the container asked the table to bring into view. */
  revealCell: null as { rowId: string; col: ColumnKey } | null,
  /** The table's two cell doors and the commit, for a test that clicks any cell with any modifier. */
  beginCellEdit: null as ((row: Row, col: ColumnKey, event?: CellClickEvent) => void) | null,
  rowClick: null as ((id: RowId, e: React.MouseEvent) => void) | null,
  /** The scroller's own empty-space clear, which passes no event. */
  backgroundClear: null as (() => void) | null,
  backToLook: null as ((row: Row, col: ColumnKey) => void) | null,
  putIntoLook: null as ((row: Row, col: ColumnKey) => void) | null,
  cellCommit: null as ((row: Row, col: ColumnKey, commit: CellCommit) => void) | null,
  /** The *Add* latch the container handed the table's marquee. */
  addLatch: undefined as boolean | undefined,
}))
vi.mock('./FixturesTable', () => ({
  FixturesTable: (props: {
    rows: readonly Row[]
    cellSelection: CellSelection<ColumnKey>
    onBeginCellEdit: (row: Row, col: ColumnKey, event?: CellClickEvent) => void
    onCellCommit: (row: Row, col: ColumnKey, commit: CellCommit) => void
    onBackToLook?: (row: Row, col: ColumnKey) => void
    onPutIntoLook?: (row: Row, col: ColumnKey) => void
    onRowClick: (id: RowId, e: React.MouseEvent) => void
    onToggleExpand: (row: Row, options?: { level?: boolean }) => void
    onBackgroundClick?: (event?: CellClickEvent) => void
    addLatch?: boolean
    closeEditorCell?: { rowId: string; col: ColumnKey } | null
    keyboardOpen?: CellOpenRequest<ColumnKey> | null
    revealCell?: { rowId: string; col: ColumnKey } | null
  }) => {
    table.cellSelection = props.cellSelection
    if (props.revealCell) table.revealCell = props.revealCell
    table.rows = props.rows
    table.toggleExpand = props.onToggleExpand
    table.beginCellEdit = props.onBeginCellEdit
    table.cellCommit = props.onCellCommit
    table.backToLook = props.onBackToLook ?? null
    table.putIntoLook = props.onPutIntoLook ?? null
    table.rowClick = props.onRowClick
    table.backgroundClear = () => props.onBackgroundClick?.()
    table.addLatch = props.addLatch
    if (props.closeEditorCell) table.closeEditorCell = props.closeEditorCell
    if (props.keyboardOpen) table.keyboardOpens.push(props.keyboardOpen)
    return (
      <>
        <button
          data-testid="cell"
          onClick={(e) => props.onBeginCellEdit(props.rows[0], 'dimmer', e)}
        >
          {props.cellSelection.count} cells
        </button>
        <button data-testid="colour-cell" onClick={(e) => props.onBeginCellEdit(props.rows[0], 'colour', e)} />
        {/* What the real table renders for a column a row resolves nothing for, and for the
            empty space under the last row: both call `onBackgroundClick`. */}
        <button data-testid="blank-cell" onClick={(e) => props.onBackgroundClick?.(e)} />
        {/* The real grid's addressing contract, which `openCellEditorTarget` reads to find the
            open editor: a `data-state="open"` anchor inside a `[data-cell]` inside a
            `[data-row-id]`. Rendered only when this stub is told an editor is open. */}
        {table.editorOpen && (
          <div data-row-id="fixture:a">
            <div data-cell="dimmer">
              <span data-state="open" />
            </div>
          </div>
        )}
      </>
    )
  },
}))

const { FixturesListContainer } = await import('./FixturesListContainer')
import { createMarqueeStore, MarqueeStoreContext, type MarqueeStore } from './marqueeContext'
import { readProgrammerCommands } from '../programmer/commandDoors'
import { getProgrammerTable, resetProgrammerTableStore, setProgrammerTable } from '@/lib/programmerTables'
import { publishIncludeSelection, resetIncludeSelection } from '../../store/includeSelection'
import { resetListExpansionStores } from '../../lib/listExpansion'

/** The programmer's row C, drawn bare: its two right-hand clusters, in order. */
const programmerToolbar = (parts: { actions: ReactNode; selection: ReactNode }) => (
  <>
    {parts.actions}
    {parts.selection}
  </>
)

beforeEach(() => {
  groupList.value = []
  router.search = ''
  router.setSearchParams.mockClear()
  router.searchParamReads = 0
  releaseFrames.calls = []
  rowSelection.ids = new Set()
  rowSelection.visibleOrder = []
  rowSelection.select.mockClear()
  rowSelection.clear.mockClear()
  rowSelection.setSelection.mockClear()
  programmerScope.value = null
  clearCellFx.enabled = undefined
  table.cellSelection = undefined
  table.closeEditorCell = null
  table.editorOpen = false
  table.keyboardOpens = []
  table.revealCell = null
  table.beginCellEdit = null
  table.rowClick = null
  table.backgroundClear = null
  table.cellCommit = null
  table.addLatch = undefined
  writes.list = []
  pointer.coarse = false
  currentProject.id = 1
  resetIncludeSelection()
  resetListExpansionStores()
  window.sessionStorage.clear()
  window.history.replaceState(null, '', '/projects/1/programmer')
  resetProgrammerTableStore()
  lit.real = false
  channels.values.clear()
  channels.listeners.clear()
  window.localStorage.removeItem('fixturesList.onlyLit')
})
afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe('the ?select= deep link', () => {
  it('selects the fixture a plain list is linked to, and consumes the param', () => {
    router.search = '?select=fixture:a'
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(rowSelection.select).toHaveBeenCalledWith('fixture:a', 'replace')
    expect(router.setSearchParams).toHaveBeenCalled()
  })

  it('holds no router subscription where the list takes no deep links — the programmer’s grid', () => {
    router.search = '?select=fixture:a'
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" enableDeepLinkSelect={false} />)
    expect(router.searchParamReads).toBe(0)
    expect(rowSelection.select).not.toHaveBeenCalled()
  })
})

describe('Include’s request (programmer-fixes plan D10)', () => {
  const grid = (projectId = 1) => (
    <FixturesListContainer projectId={projectId} grouped={false} selectionScope="programmer" respondToIncludeSelection enableDeepLinkSelect={false} />
  )
  const landings = () => rowSelection.setSelection.mock.calls.filter(([ids]) => [...ids].includes('fixture:a')).length
  /** Let the deferred spend run. */
  const settle = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 0)))

  it('is applied after StrictMode’s simulated remount, whose unmount clears the selection', () => {
    publishIncludeSelection(['a'])
    render(<StrictMode>{grid()}</StrictMode>)
    expect([...rowSelection.ids]).toEqual(['fixture:a'])
  })

  it('lands once: a grid mounting later neither re-selects nor turns Lit off', async () => {
    const { unmount } = render(grid())
    act(() => publishIncludeSelection(['a']))
    expect(landings()).toBe(1)
    await settle()
    unmount()
    window.localStorage.setItem('fixturesList.onlyLit', 'true')
    render(grid())
    await settle()
    expect(landings()).toBe(1)
    expect(window.localStorage.getItem('fixturesList.onlyLit')).toBe('true')
    fireEvent.change(screen.getByPlaceholderText('Filter fixtures…'), { target: { value: 'Wash' } })
    await settle()
    expect(screen.getByPlaceholderText('Filter fixtures…')).toHaveValue('Wash')
    expect(landings()).toBe(1)
  })

  it('lands on the next grid of its project to mount within five seconds, and not after', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(10_000)
    publishIncludeSelection(['a'])
    vi.setSystemTime(14_000)
    const first = render(grid())
    expect(landings()).toBe(1)
    await settle()
    first.unmount()

    publishIncludeSelection(['a'])
    vi.setSystemTime(19_001)
    render(grid())
    expect(landings()).toBe(1)
  })

  describe('lands on the fixture (venue-rig-fixes plan D14)', () => {
    const stored = () => window.sessionStorage.getItem('fixturesList.expansion.1.programmer')
    const elementRows = () => table.rows.filter((row) => row.kind === 'element').map((row) => row.id)
    // What the row door kept: only rows that are shown, as the slice keeps them.
    const selected = () => [...rowSelection.ids]

    it('selects a multi-head fixture all of whose heads came in, collapsed, writing no expansion', () => {
      publishIncludeSelection(['c.pixel-0', 'c.pixel-1'])
      render(grid())
      expect(selected()).toEqual(['fixture:c'])
      expect(elementRows()).toHaveLength(0)
      expect(stored()).toBeNull()
    })

    it('opens a fixture only some of whose heads came in for this landing alone', async () => {
      publishIncludeSelection(['c.pixel-1'])
      const { unmount } = render(grid())
      expect(selected()).toEqual(['element:fixture:c:c.pixel-1'])
      expect(elementRows()).toHaveLength(2)
      expect(stored()).toBeNull()
      await settle()
      unmount()
      render(grid())
      expect(elementRows()).toHaveLength(0)
    })

    it('opens the group a fixture is listed under in the grouped view without storing it', () => {
      groupList.value = [{ name: 'Front', memberCount: 1, memberKeys: ['d'] }]
      publishIncludeSelection(['d'])
      render(
        <FixturesListContainer projectId={1} grouped selectionScope="programmer" respondToIncludeSelection enableDeepLinkSelect={false} />,
      )
      expect(selected()).toEqual(['member:Front:d'])
      const front = table.rows.find((row) => row.kind === 'group' && row.name === 'Front') as Extract<Row, { kind: 'group' }>
      expect(front.isExpanded).toBe(true)
      expect(stored()).toBeNull()
    })

    it('stores a fixture the landing opened once Expand all covers it', async () => {
      groupList.value = [{ name: 'Front', memberCount: 1, memberKeys: ['d'] }]
      publishIncludeSelection(['c.pixel-1'])
      const sheet = () => (
        <FixturesListContainer projectId={1} grouped selectionScope="programmer" respondToIncludeSelection enableDeepLinkSelect={false} />
      )
      const { unmount } = render(sheet())
      expect(stored()).toBeNull()
      fireEvent.click(screen.getByRole('button', { name: 'Expand all' }))
      expect(JSON.parse(stored()!)).toEqual({ groups: ['Front'], fixtures: ['c'] })
      await settle()
      unmount()
      render(sheet())
      expect(elementRows()).toHaveLength(2)
    })
  })

  it('never lands on another project’s grid', async () => {
    window.history.replaceState(null, '', '/projects/2/show')
    publishIncludeSelection(['a'])
    window.history.replaceState(null, '', '/projects/1/programmer')
    render(grid(1))
    await settle()
    expect(landings()).toBe(0)
  })
})

describe('the rows a list has open (programmer-fixes plan D9)', () => {
  const elementRows = () => table.rows.filter((row) => row.kind === 'element').map((row) => row.id)
  const fixtureRow = (key: string) =>
    table.rows.find((row) => row.kind === 'fixture' && row.fixture.key === key) as Extract<Row, { kind: 'fixture' }>
  const groupRow = (name: string) =>
    table.rows.find((row) => row.kind === 'group' && row.name === name) as Extract<Row, { kind: 'group' }>

  it('keeps a fixture open across an unmount', () => {
    const { unmount } = render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" />)
    act(() => table.toggleExpand!(fixtureRow('c')))
    expect(elementRows()).toHaveLength(2)
    unmount()
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" />)
    expect(elementRows()).toHaveLength(2)
  })

  it('judges nothing stale while the rig loaded is another project’s', () => {
    window.sessionStorage.setItem('fixturesList.expansion.1.programmer', JSON.stringify({ groups: ['Gone'], fixtures: [] }))
    currentProject.id = 2
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" />)
    act(() => table.toggleExpand!(fixtureRow('c')))
    expect(JSON.parse(window.sessionStorage.getItem('fixturesList.expansion.1.programmer')!)).toEqual({ groups: ['Gone'], fixtures: ['c'] })
  })

  it('keeps each project’s and each list’s apart', () => {
    groupList.value = [{ name: 'Front', memberCount: 1, memberKeys: ['d'] }]
    const { unmount } = render(<FixturesListContainer projectId={1} grouped selectionScope="groups" />)
    act(() => table.toggleExpand!(groupRow('Front')))
    expect(groupRow('Front').isExpanded).toBe(true)
    unmount()
    const other = render(<FixturesListContainer projectId={2} grouped selectionScope="groups" />)
    expect(groupRow('Front').isExpanded).toBe(false)
    other.unmount()
    render(<FixturesListContainer projectId={1} grouped selectionScope="programmer" />)
    expect(groupRow('Front').isExpanded).toBe(false)
  })
})

describe('Expand all / Collapse all (programmer-fixes plan D12)', () => {
  const button = () => screen.getByRole('button', { name: /^(Expand|Collapse) all$/ })
  const elementRows = () => table.rows.filter((row) => row.kind === 'element').map((row) => row.id)
  const groupRow = (name: string) =>
    table.rows.find((row) => row.kind === 'group' && row.name === name) as Extract<Row, { kind: 'group' }> | undefined
  const PIXEL_0 = 'element:fixture:c:c.pixel-0'

  it('reads Expand all while anything shown is closed, and Collapse all once nothing is', () => {
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(button()).toHaveAccessibleName('Expand all')
    fireEvent.click(button())
    expect(elementRows()).toHaveLength(2)
    expect(button()).toHaveAccessibleName('Collapse all')
    fireEvent.click(button())
    expect(elementRows()).toHaveLength(0)
  })

  it('is bounded by the filter', () => {
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    fireEvent.change(screen.getByPlaceholderText('Filter fixtures…'), { target: { value: 'Wash' } })
    expect(button()).toBeDisabled()
    fireEvent.change(screen.getByPlaceholderText('Filter fixtures…'), { target: { value: '' } })
    expect(button()).toBeEnabled()
  })

  it('leaves open the fixture whose element row holds the selection', () => {
    const props = { projectId: 1, grouped: false, selectionScope: 'fixtures' as const }
    const { rerender } = render(<FixturesListContainer {...props} />)
    fireEvent.click(button())
    rowSelection.ids = new Set([PIXEL_0])
    rerender(<FixturesListContainer {...props} />)
    fireEvent.click(button())
    expect(elementRows()).toContain(PIXEL_0)
  })

  it('in grouped mode leaves open the group holding a selected member row', () => {
    groupList.value = [{ name: 'Front', memberCount: 1, memberKeys: ['d'] }]
    const props = { projectId: 1, grouped: true, selectionScope: 'groups' as const }
    const { rerender } = render(<FixturesListContainer {...props} />)
    fireEvent.click(button())
    expect(groupRow('Front')?.isExpanded).toBe(true)
    rowSelection.ids = new Set(['member:Front:d'])
    rerender(<FixturesListContainer {...props} />)
    fireEvent.click(button())
    expect(groupRow('Front')?.isExpanded).toBe(true)
    expect(elementRows()).toHaveLength(0)
  })

  it('⌥-click on a chevron opens or closes that row’s level alone', () => {
    groupList.value = [{ name: 'Front', memberCount: 1, memberKeys: ['d'] }]
    render(<FixturesListContainer projectId={1} grouped selectionScope="groups" />)
    act(() => table.toggleExpand!(groupRow('Front')!, { level: true }))
    expect(groupRow('Front')?.isExpanded).toBe(true)
    expect(elementRows()).toHaveLength(0)
    const pixelBar = table.rows.find((row) => row.kind === 'fixture' && row.fixture.key === 'c')!
    act(() => table.toggleExpand!(pixelBar, { level: true }))
    expect(elementRows()).toHaveLength(2)
    act(() => table.toggleExpand!(groupRow('Front')!, { level: true }))
    expect(groupRow('Front')?.isExpanded).toBe(false)
    expect(elementRows()).toHaveLength(2)
  })
})

describe('FixturesListContainer on the plain list routes', () => {
  it('lists no infrastructure fixture', () => {
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    const keys = (table.rows ?? []).flatMap((row) => ('fixture' in row ? [row.fixture.key] : []))
    expect(keys).toContain('a')
    expect(keys).not.toContain('hazer-power')
  })

  it('hands the table a cell selection, the way the programmer sheet always was', () => {
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(table.cellSelection).toBeDefined()
    expect(table.cellSelection!.count).toBe(0)
  })

  it('answers a click on a value cell by selecting that cell, not its row', () => {
    // The row rule this replaced: a click there used to select the clicked *row*, because there
    // was no cell selection for the toolbar, `commitNow` or `batchCountFor` to read.
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    fireEvent.click(screen.getByTestId('cell'))
    expect(screen.getByTestId('cell')).toHaveTextContent('1 cells')
    expect(rowSelection.select).not.toHaveBeenCalled()
  })

  it('swaps the row Spread for the cell verbs once a cell is selected', () => {
    rowSelection.ids = new Set(['fixture:a'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(screen.getByTestId('row-spread')).toBeInTheDocument()
    fireEvent.click(screen.getByTestId('cell'))
    expect(screen.getByTestId('cell-verbs')).toBeInTheDocument()
  })

  it('offers the whole-selection row Fan over a rows-only selection, on the programmer beside Release', () => {
    // A row selection is made by dragging the name column, by ⌘A or from another surface, and
    // fanning across eight whole heads without first drawing a rectangle over one of their columns
    // is worth keeping.
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    const { rerender } = render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(screen.getByTestId('row-spread')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^Release/ })).toBeNull()
    rerender(
      <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />,
    )
    expect(screen.getByTestId('row-spread')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Release the 2 heads' })).toBeInTheDocument()
  })

  it('clears a rows-only selection when a blank cell is clicked — the programmer\'s answer, now theirs', () => {
    // The one part of the unification that *removes* something. `onEmptyCellClick` was withheld on
    // these two routes while their ladder had only a row rung, so a click on a dimmer-only par's
    // Colour cell did nothing; it has both rungs now, and a blank cell is grid background wearing a
    // cell's position. Pinned because the refusal was explicit, so its reversal should be too.
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    fireEvent.click(screen.getByTestId('blank-cell'))
    expect(rowSelection.clear).toHaveBeenCalled()
  })

  it('drops the cells first, leaving the rows, when a marquee is what is selected', () => {
    // The other rung: with cells selected the same click narrows rather than clearing the rows,
    // which is what makes `clearByLadder` a ladder and not a blanket deselect.
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    fireEvent.click(screen.getByTestId('cell'))
    expect(screen.getByTestId('cell')).toHaveTextContent('1 cells')
    fireEvent.click(screen.getByTestId('blank-cell'))
    expect(screen.getByTestId('cell')).toHaveTextContent('0 cells')
    expect(rowSelection.clear).not.toHaveBeenCalled()
  })

  it('leaves the plain lists alone: no scope, so nothing to switch', () => {
    // `useProgrammerScope` is null on these two routes, so the scope effect fires once on mount and
    // finds no marquee. Pinned because the conversion below writes through the row door, and a
    // mount-time write there would be a `set([])` published to the desk by the programmer's bridge.
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(rowSelection.setSelection).not.toHaveBeenCalled()
  })

  it("mounts the cell clear's effect sweep, so ⌫ means one thing on every list", () => {
    // Gated on `showOwnership` until this session, which would have left ⌫ here clearing the
    // values while the effect driving them kept running — indistinguishable, on the rig, from the
    // key having done nothing.
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(clearCellFx.enabled).toBe(true)
  })
})

/**
 * The arrows over a cell marquee (CLAUDE.md §Sheet kit): the programmer's own listener, stepping by
 * the kit's `cellArrowStep` over the visible rows and columns. ↑ / ↓ over cells used to drop them
 * and step the rows, and ← / → looked for a tree row to open; over a marquee both now move it.
 */
describe('FixturesListContainer cell arrows', () => {
  const cells = () =>
    table.cellSelection!.cells.map((c) => `${c.rowId}·${c.col}`).sort()
  const press = (key: string, init: KeyboardEventInit = {}) => fireEvent.keyDown(window, { key, ...init })

  it('moves a selected cell with every arrow and brings it into view, without touching the rows', () => {
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)
    fireEvent.click(screen.getByTestId('cell'))
    expect(cells()).toEqual(['fixture:a·dimmer'])
    press('ArrowRight')
    expect(cells()).toEqual(['fixture:a·colour'])
    // `b` has no properties, so every cell on its row is blank: ↓ steps past it to the pixel bar.
    press('ArrowDown')
    expect(cells()).toEqual(['fixture:c·colour'])
    expect(table.revealCell).toEqual({ rowId: 'fixture:c', col: 'colour' })
    press('ArrowUp')
    press('ArrowLeft')
    expect(cells()).toEqual(['fixture:a·dimmer'])
    expect(rowSelection.select).not.toHaveBeenCalled()
  })

  it('hears no key while the grid sits inside an inert ancestor — the programmer’s other tables', () => {
    render(
      <div inert>
        <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />
      </div>,
    )
    fireEvent.click(screen.getByTestId('cell'))
    expect(cells()).toEqual(['fixture:a·dimmer'])
    press('ArrowRight')
    press('Enter')
    press('Backspace')
    press('Escape')
    expect(cells()).toEqual(['fixture:a·dimmer'])
    expect(table.keyboardOpens).toEqual([])
  })

  it('extends a rectangle with Shift and shrinks it back towards the anchor', () => {
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)
    fireEvent.click(screen.getByTestId('cell'))
    press('ArrowRight', { shiftKey: true })
    // The head steps past `b`'s blank row, but the rectangle still covers it, as a marquee's does.
    press('ArrowDown', { shiftKey: true })
    expect(cells()).toEqual([
      'fixture:a·colour',
      'fixture:a·dimmer',
      'fixture:b·colour',
      'fixture:b·dimmer',
      'fixture:c·colour',
      'fixture:c·dimmer',
    ])
    press('ArrowUp', { shiftKey: true })
    expect(cells()).toEqual(['fixture:a·colour', 'fixture:a·dimmer'])
    press('ArrowLeft', { shiftKey: true })
    expect(cells()).toEqual(['fixture:a·dimmer'])
  })

  it('leaves → and ← over a row selection to the tree: they open and close a multi-head fixture', () => {
    rowSelection.ids = new Set(['fixture:c'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)
    const closed = table.rows.length
    press('ArrowRight')
    expect(table.rows.length).toBe(closed + 2)
    expect(table.cellSelection!.count).toBe(0)
    press('ArrowLeft')
    expect(table.rows.length).toBe(closed)
  })

  it('leaves ⌥ / ⌘ / Ctrl arrows alone, and an arrow with no cells selected to the rows', () => {
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)
    press('ArrowRight')
    expect(table.cellSelection!.count).toBe(0)
    press('ArrowDown')
    expect(rowSelection.select).toHaveBeenCalledWith('fixture:a', 'replace')
    fireEvent.click(screen.getByTestId('cell'))
    press('ArrowRight', { altKey: true })
    press('ArrowRight', { metaKey: true })
    press('ArrowRight', { ctrlKey: true })
    expect(cells()).toEqual(['fixture:a·dimmer'])
  })
})

/**
 * A control a click left focused (`focusedByPointer`): a toolbar button pressed with the mouse
 * keeps the focus, and the Enter after it is meant for the selection. A menu trigger toggles its
 * menu from its own keydown handler, so the grid has to take the key before it — the capture arm.
 */
describe('FixturesListContainer with a toolbar control focused', () => {
  function Trigger({ onToggle }: { onToggle: () => void }) {
    // A Radix menu trigger's shape: Enter toggles and ↓ opens from the trigger's keydown, unless
    // already claimed.
    return (
      <button
        data-testid="trigger"
        onKeyDown={(e) => {
          if (e.defaultPrevented || (e.key !== 'Enter' && e.key !== 'ArrowDown')) return
          e.preventDefault()
          onToggle()
        }}
      />
    )
  }

  function setUp() {
    const onToggle = vi.fn()
    // The row the request names must be on screen, or the container scrolls rather than opens.
    table.editorOpen = true
    render(
      <>
        <Trigger onToggle={onToggle} />
        <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />
      </>,
    )
    fireEvent.click(screen.getByTestId('cell'))
    return { onToggle, trigger: screen.getByTestId('trigger') }
  }

  it('opens the cell editor on Enter when a click left the focus on the control', () => {
    const { onToggle, trigger } = setUp()
    fireEvent.pointerDown(trigger)
    act(() => trigger.focus())
    fireEvent.keyDown(trigger, { key: 'Enter' })
    expect(onToggle).not.toHaveBeenCalled()
    expect(table.keyboardOpens.map((open) => open.col)).toEqual(['dimmer'])
  })

  it('leaves Enter to a control the keyboard reached', () => {
    const { onToggle, trigger } = setUp()
    fireEvent.pointerDown(trigger)
    fireEvent.keyDown(document.body, { key: 'Tab' })
    act(() => trigger.focus())
    fireEvent.keyDown(trigger, { key: 'Enter' })
    expect(onToggle).toHaveBeenCalledTimes(1)
    expect(table.keyboardOpens).toEqual([])
  })

  it('steps the cell marquee on ↓ rather than opening the menu', () => {
    const { onToggle, trigger } = setUp()
    fireEvent.click(screen.getByTestId('colour-cell'))
    fireEvent.pointerDown(trigger)
    act(() => trigger.focus())
    fireEvent.keyDown(trigger, { key: 'ArrowDown' })
    expect(onToggle).not.toHaveBeenCalled()
    // `b` has no properties, so ↓ steps past its blank row to the pixel bar.
    expect(table.cellSelection!.cells.map((c) => `${c.rowId}·${c.col}`)).toEqual(['fixture:c·colour'])
  })

  it('opens the tree on → from a clicked toolbar control', () => {
    rowSelection.ids = new Set(['fixture:c'])
    const trigger = document.createElement('button')
    document.body.append(trigger)
    try {
      render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)
      const closed = table.rows.length
      fireEvent.pointerDown(trigger)
      act(() => trigger.focus())
      fireEvent.keyDown(trigger, { key: 'ArrowRight' })
      expect(table.rows.length).toBe(closed + 2)
    } finally {
      trigger.remove()
    }
  })

  it('opens the tree on → from a control inside the anchor row a click left focused', () => {
    rowSelection.ids = new Set(['fixture:c'])
    // The anchor row's own rename button, which a click on the name leaves focused.
    const row = document.createElement('div')
    row.setAttribute('data-row-id', 'fixture:c')
    const name = document.createElement('button')
    row.appendChild(name)
    document.body.append(row)
    try {
      render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)
      const closed = table.rows.length
      fireEvent.keyDown(document.body, { key: 'Tab' })
      act(() => name.focus())
      fireEvent.keyDown(name, { key: 'ArrowRight' })
      expect(table.rows.length).toBe(closed)
      act(() => name.blur())
      fireEvent.pointerDown(name)
      act(() => name.focus())
      fireEvent.keyDown(name, { key: 'ArrowRight' })
      expect(table.rows.length).toBe(closed + 2)
    } finally {
      row.remove()
    }
  })

  it('leaves → to a clicked control in another row — its chevron toggles that row, not the anchor', () => {
    rowSelection.ids = new Set(['fixture:c'])
    const row = document.createElement('div')
    row.setAttribute('data-row-id', 'fixture:a')
    const chevron = document.createElement('button')
    row.appendChild(chevron)
    document.body.append(row)
    try {
      render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)
      const closed = table.rows.length
      fireEvent.pointerDown(chevron)
      act(() => chevron.focus())
      fireEvent.keyDown(chevron, { key: 'ArrowRight' })
      expect(table.rows.length).toBe(closed)
    } finally {
      row.remove()
    }
  })

  it('leaves the arrows to a clicked radio, whose arrows move it within its group', () => {
    const { trigger } = setUp()
    trigger.setAttribute('role', 'radio')
    fireEvent.pointerDown(trigger)
    act(() => trigger.focus())
    fireEvent.keyDown(trigger, { key: 'ArrowRight' })
    expect(table.cellSelection!.cells.map((c) => `${c.rowId}·${c.col}`)).toEqual(['fixture:a·dimmer'])
  })

  it('lets ⇧F reach the full-screen toggle first, and seeds the editor with any other ⇧ letter', () => {
    // `useWindowsBridge`'s ⇧F handler: `document`, capture, claiming the key.
    const fullScreen = vi.fn((e: KeyboardEvent) => {
      if (e.key === 'F' && e.shiftKey && !e.defaultPrevented) e.preventDefault()
    })
    document.addEventListener('keydown', fullScreen, true)
    try {
      const { trigger } = setUp()
      fireEvent.pointerDown(trigger)
      act(() => trigger.focus())
      fireEvent.keyDown(trigger, { key: 'F', shiftKey: true })
      expect(fullScreen).toHaveBeenCalled()
      expect(table.keyboardOpens).toEqual([])
      fireEvent.keyDown(trigger, { key: 'G', shiftKey: true })
      expect(table.keyboardOpens.map((open) => open.seed)).toEqual(['G'])
    } finally {
      document.removeEventListener('keydown', fullScreen, true)
    }
  })
})

/**
 * A scope switch under a marquee (multi-screen session 1 follow-up A).
 *
 * The cells are scope-local and must go — eight cells in All are eight of *your* values, and in a
 * layer they are eight of a Look's rows. The *heads* are not, and since the two selections became
 * one, clearing the cells outright emptied `selectedRowIds`: the bridge published `set([])` and
 * every other screen's target band and family pill went with it. So the switch converts the
 * marquee to its rows through the row door, and only the mask is dropped.
 */
describe('FixturesListContainer across a programmer scope switch', () => {
  it('drops a marquee to its rows rather than to nothing', () => {
    programmerScope.value = { kind: 'all' }
    const { rerender } = render(
      <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />,
    )
    fireEvent.click(screen.getByTestId('cell'))
    expect(screen.getByTestId('cell')).toHaveTextContent('1 cells')
    expect(rowSelection.setSelection).not.toHaveBeenCalled()

    programmerScope.value = { kind: 'output' }
    rerender(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)

    expect(rowSelection.setSelection).toHaveBeenCalledWith(['fixture:a'])
    expect(rowSelection.clear).not.toHaveBeenCalled()
    expect(screen.getByTestId('cell')).toHaveTextContent('0 cells')
    expect([...rowSelection.ids]).toEqual(['fixture:a'])
  })

  it('does not re-mint the cells on the way back', () => {
    // The reverse direction: with the marquee already converted there is nothing left to convert,
    // so switching back to All leaves the rows exactly as they are and writes nothing.
    // A fresh element each time: React bails out of re-rendering a reference-equal one, and the
    // scope here is read through a mocked hook rather than through context, so a bail-out would
    // mean the switch never reached the component at all and the test would pass vacuously.
    const view = () => (
      <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />
    )
    const { rerender } = render(view())
    fireEvent.click(screen.getByTestId('cell'))
    programmerScope.value = { kind: 'output' }
    rerender(view())
    expect(screen.getByTestId('cell')).toHaveTextContent('0 cells')
    rowSelection.setSelection.mockClear()

    programmerScope.value = { kind: 'all' }
    rerender(view())

    expect(rowSelection.setSelection).not.toHaveBeenCalled()
    expect(screen.getByTestId('cell')).toHaveTextContent('0 cells')
    expect([...rowSelection.ids]).toEqual(['fixture:a'])
  })
})

/**
 * The other half of a scope switch: an editor that was already open when it happened.
 *
 * `selectionEmpty` (this row is outside the selection) closes an editor on its false→true edge.
 * Converting the marquee to rows keeps the editor's row selected, so the edge never comes — and an
 * open panel is *not* inert in a read-only scope: `disabled` reaches the cell's trigger, never the
 * fields inside an open popover, and `useCellWriters` has no Output or template arm, so a commit falls through to a live write.
 * The close has to be said rather than fall out of the selection going away.
 */
describe('FixturesListContainer closes an open cell editor on a scope switch', () => {
  it('asks the table to close whichever editor is open', () => {
    programmerScope.value = { kind: 'all' }
    table.editorOpen = true
    const view = () => (
      <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />
    )
    const { rerender } = render(view())
    fireEvent.click(screen.getByTestId('cell'))
    expect(table.closeEditorCell).toBeNull()

    programmerScope.value = { kind: 'output' }
    rerender(view())

    expect(table.closeEditorCell).toEqual({ rowId: 'fixture:a', col: 'dimmer' })
  })

  it('asks for no close when the switch happens with no editor open', () => {
    // The request is a one-shot the table drops on the next commit, and a standing one re-opens
    // the editor it names — so a scope switch must not mint one for a cell nobody was editing.
    programmerScope.value = { kind: 'all' }
    table.editorOpen = false
    const view = () => (
      <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />
    )
    const { rerender } = render(view())
    fireEvent.click(screen.getByTestId('cell'))

    programmerScope.value = { kind: 'output' }
    rerender(view())

    expect(table.closeEditorCell).toBeNull()
  })
})

describe('FixturesListContainer — a Colour cell on the programmer', () => {
  it('opens its own popover on Enter', () => {
    programmerScope.value = { kind: 'all' }
    // The row the request names must be on screen, or the container scrolls rather than opens.
    table.editorOpen = true
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />)
    fireEvent.click(screen.getByTestId('colour-cell'))
    fireEvent.keyDown(window, { key: 'Enter' })
    expect(table.keyboardOpens.map((open) => open.col)).toEqual(['colour'])
  })
})

describe('own values over a Look on the programmer', () => {
  const look = { layerId: 4, layerSource: { kind: 'LOOK', id: 9, uuid: 'u9', name: 'Whole Stage' }, value: '191' }
  const layerOnly = { value: '191', owner: 'layers', layer: look }
  const grid = () => <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership />
  beforeEach(() => {
    held.entries.clear()
    writes.cleared.length = 0
    clearCellFx.found = false
    vi.mocked(toast.info).mockClear()
    programmerScope.value = { kind: 'all' }
  })
  afterEach(() => held.entries.clear())

  it('⌫ on a cell only a Look sets sends nothing and says why', () => {
    held.entries.set('a·dimmer', layerOnly)
    render(grid())
    fireEvent.click(screen.getByTestId('cell'))
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(writes.cleared).toEqual([])
    expect(toast.info).toHaveBeenCalledWith('Nothing of your own to take off here — Whole Stage sets it')
  })

  it('⌫ says nothing where it stopped an effect of yours', () => {
    held.entries.set('a·dimmer', layerOnly)
    clearCellFx.found = true
    render(grid())
    fireEvent.click(screen.getByTestId('cell'))
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(toast.info).not.toHaveBeenCalled()
  })

  it('⌫ takes an own value off, and leaves the Look’s cells beside it alone', () => {
    held.entries.set('a·dimmer', { value: '140', owner: 'web', layer: look })
    held.entries.set('a·rgbColour', { ...layerOnly, value: '#ff0000' })
    render(grid())
    fireEvent.click(screen.getByTestId('cell'))
    fireEvent.keyDown(window, { key: 'ArrowRight', shiftKey: true })
    fireEvent.keyDown(window, { key: 'Backspace' })
    expect(writes.cleared).toEqual(['a·dimmer'])
    expect(toast.info).not.toHaveBeenCalled()
  })

  it('Back to the Look clears the selection’s own values that cover one, and only those', () => {
    held.entries.set('a·dimmer', { value: '140', owner: 'web', layer: look })
    held.entries.set('a·rgbColour', { value: '#ff0000', owner: 'web' })
    render(grid())
    fireEvent.click(screen.getByTestId('cell'))
    fireEvent.keyDown(window, { key: 'ArrowRight', shiftKey: true })
    act(() => table.backToLook!(table.rows[0], 'dimmer'))
    expect(writes.cleared).toEqual(['a·dimmer'])
  })

  it('Put into the Look takes the selection’s own values, over a Look or not, and no Look’s own', () => {
    held.entries.set('a·dimmer', { value: '140', owner: 'web', layer: look })
    held.entries.set('d·dimmer', layerOnly)
    const looksGrid = () => (
      <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership holdsLooks renderToolbar={programmerToolbar} />
    )
    render(looksGrid())
    const dimmerOf = (key: string) => ({ targetType: 'fixture', targetKey: key, attribute: 'dimmer' })
    const rowOf = (key: string) => table.rows.find((row) => row.id === `fixture:${key}`)!
    act(() => table.putIntoLook!(rowOf('a'), 'dimmer'))
    expect(putting.values).toEqual([dimmerOf('a')])
    act(() => table.putIntoLook!(rowOf('d'), 'dimmer'))
    expect(putting.values).toEqual([dimmerOf('a')])
    expect(toast.info).toHaveBeenCalledWith('Nothing of your own here to put into a Look')
    cleanup()

    // The bar's button, over the selected heads' every column.
    held.entries.set('d·dimmer', { value: '10', owner: 'web' })
    rowSelection.ids = new Set(['fixture:a', 'fixture:d'])
    render(looksGrid())
    fireEvent.click(screen.getByRole('button', { name: 'Put into the Look' }))
    expect(putting.values).toEqual([dimmerOf('a'), dimmerOf('d')])
    expect(writes.cleared).toEqual([])
  })

  it('offers no Put into the Look with no Look in the programmer, or while a layer is focused', () => {
    render(grid())
    expect(table.putIntoLook).toBeNull()
    cleanup()
    programmerScope.value = { kind: 'layer', layerId: 4 } as ProgrammerScope
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership holdsLooks />)
    expect(table.putIntoLook).toBeNull()
  })
})

describe('Release over a row selection on the programmer (fixture-fx-sheets plan D18)', () => {
  it('sends one programmer.clearTarget per selected row, at the programmer fade', async () => {
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    // A rows-only selection on the programmer: Release's face releases the whole heads.
    fireEvent.click(screen.getByRole('button', { name: 'Release the 2 heads' }))
    await vi.waitFor(() => expect(releaseFrames.calls).toHaveLength(2))
    expect(releaseFrames.calls.map(([type, key]) => `${type}:${key}`)).toEqual(['fixture:a', 'fixture:b'])
  })

  it('is refused, with its reason, while a Look or palette layer is focused — live in Output (Chris’s call)', () => {
    rowSelection.ids = new Set(['fixture:a'])
    programmerScope.value = { kind: 'layer', layerId: 3 } as ProgrammerScope
    const { unmount } = render(
      <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />,
    )
    const release = screen.getByRole('button', { name: 'Release the 1 head' })
    expect(release).toBeDisabled()
    expect(release.getAttribute('title')).toMatch(/Release takes your own values off/)
    unmount()
    // The unmount dropped the list's selection.
    rowSelection.ids = new Set(['fixture:a'])
    programmerScope.value = { kind: 'output' } as ProgrammerScope
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    expect(screen.getByRole('button', { name: 'Release the 1 head' })).toBeEnabled()
  })

  it('is not on the plain lists — the programmer is what it releases', () => {
    rowSelection.ids = new Set(['fixture:a'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(screen.queryByRole('button', { name: /^Release/ })).toBeNull()
  })
})

describe('row C on the programmer (programmer-toolbar plan D3, D6, D7)', () => {
  const openMenu = (name: string) =>
    fireEvent.pointerDown(screen.getByRole('button', { name }), { button: 0, ctrlKey: false, pointerType: 'mouse' })

  it('draws Set, Fan, FX and Release over a marquee, and no cell Clear — Release’s cell arm is ⌫', () => {
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    fireEvent.click(screen.getByTestId('cell'))
    const verbs = [
      screen.getByRole('button', { name: 'Set the 1 cell' }),
      screen.getByTestId('row-spread'),
      screen.getByTestId('row-fx'),
      screen.getByRole('button', { name: 'Release the 1 cell' }),
    ]
    for (let i = 1; i < verbs.length; i++) {
      expect(verbs[i - 1].compareDocumentPosition(verbs[i]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    }
    expect(screen.getByTestId('row-fx')).toHaveAttribute('data-project', '1')
    expect(screen.queryByRole('button', { name: 'Clear cells' })).toBeNull()
    expect(screen.queryByTestId('cell-verbs')).toBeNull()
  })

  it('opens Set on whole rows by asking the family, then selects that family’s cells and opens the popup', () => {
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    render(
      <>
        {/* The grid's addressing contract: the row is on screen, so the request opens rather than scrolls. */}
        <div data-row-id="fixture:a" />
        <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />
      </>,
    )
    openMenu('Set an attribute on the 2 heads')
    // `b` has no Colour and `a` does: Colour is offered, Position — no head has one — is not.
    expect(screen.getByRole('menuitem', { name: 'Position' })).toHaveAttribute('data-disabled')
    fireEvent.click(screen.getByRole('menuitem', { name: 'Colour' }))
    expect(table.cellSelection!.cells).toEqual([{ rowId: 'fixture:a', col: 'colour' }])
    expect(table.keyboardOpens.at(-1)).toMatchObject({ rowId: 'fixture:a', col: 'colour', atButton: true })
  })

  it('lets go of a held Highlight when the selection empties — its button is gone before the release', () => {
    rowSelection.ids = new Set(['fixture:a'])
    const props = { projectId: 1, grouped: false, selectionScope: 'programmer' as const, showOwnership: true, renderToolbar: programmerToolbar }
    const { rerender } = render(<FixturesListContainer {...props} />)
    rigRelease.mockClear()
    rowSelection.ids = new Set()
    rerender(<FixturesListContainer {...props} />)
    expect(rigRelease).toHaveBeenCalled()
  })

  it('refuses Set with the scope’s words in Output, whatever the selection’s shape', () => {
    rowSelection.ids = new Set(['fixture:a'])
    programmerScope.value = { kind: 'output' } as ProgrammerScope
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    const set = screen.getByRole('button', { name: 'Set an attribute on the 1 head' })
    expect(set).toBeDisabled()
    expect(set.getAttribute('title')).toMatch(/Output is a read/)
  })
})

describe('⌘K’s Selection group from the programmer’s list (programmer-toolbar plan D13)', () => {
  const command = (id: string) => readProgrammerCommands().find((c) => c.id === id)

  it('opens Set on the marquee from another table, bringing Values back first', () => {
    render(
      <>
        <div data-row-id="fixture:a" />
        <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />
      </>,
    )
    fireEvent.click(screen.getByTestId('cell'))
    act(() => setProgrammerTable('fx'))
    expect(command('selection.set')).toMatchObject({ hint: '1 cell', canAct: true })
    act(() => command('selection.set')!.run!())
    expect(getProgrammerTable()).toBe('values')
    expect(table.keyboardOpens.at(-1)).toMatchObject({ atButton: true })
  })

  it('opens Fan on the selection as its trigger would', () => {
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    expect(command('selection.fan')).toMatchObject({ hint: '2 heads', canAct: true })
    act(() => command('selection.fan')!.run!())
    expect(screen.getByTestId('row-spread').dataset.seed).toContain('"open":true')
  })

  it('releases the whole heads as Release’s face does', async () => {
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    expect(command('selection.releaseHeads')).toMatchObject({ hint: '2 heads · values and Local FX', canAct: true })
    act(() => command('selection.releaseHeads')!.run!())
    await vi.waitFor(() => expect(releaseFrames.calls).toHaveLength(2))
  })

  it('runs Set and Fan against the selection as it is when run, not as ⌘K read it', () => {
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    const props = { projectId: 1, grouped: false, selectionScope: 'programmer' as const, showOwnership: true, renderToolbar: programmerToolbar }
    const { rerender } = render(<FixturesListContainer {...props} />)
    const fan = command('selection.fan')!
    rowSelection.ids = new Set()
    rerender(<FixturesListContainer {...props} />)
    act(() => fan.run!())
    expect(screen.queryByTestId('row-spread')).toBeNull()
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    rerender(<FixturesListContainer {...props} />)
    // Nothing was left armed for the next selection.
    expect(screen.getByTestId('row-spread').dataset.seed).toBe('')
  })

  it('registers nothing on the plain lists', () => {
    rowSelection.ids = new Set(['fixture:a'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
    expect(readProgrammerCommands().filter((c) => c.group === 'selection')).toEqual([])
  })
})

describe('row C’s writes, as session 1’s review found them', () => {
  const FRONT = { name: 'Front', memberCount: 8, memberKeys: ['d'], capabilities: [], symmetricMode: 'NONE', defaultOrder: 'NORMAL' }

  it('sets Intensity on whole rows in Dimmer alone, never Strobe beside it', () => {
    rowSelection.ids = new Set(['fixture:d'])
    render(
      <>
        <div data-row-id="fixture:d" />
        <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />
      </>,
    )
    fireEvent.pointerDown(screen.getByRole('button', { name: 'Set an attribute on the 1 head' }), {
      button: 0,
      ctrlKey: false,
      pointerType: 'mouse',
    })
    fireEvent.click(screen.getByRole('menuitem', { name: 'Intensity' }))
    expect(table.cellSelection!.cells).toEqual([{ rowId: 'fixture:d', col: 'dimmer' }])
  })

  it('counts a group row’s every member on Release, shown or not, since that is what it releases', () => {
    groupList.value = [FRONT]
    rowSelection.ids = new Set(['group:Front'])
    render(<FixturesListContainer projectId={1} grouped selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    expect(screen.getByRole('button', { name: 'Release the 8 heads' })).toBeInTheDocument()
  })

  it('opens the collapsed group a landed fixture is listed under, then selects its row', () => {
    groupList.value = [FRONT]
    render(<FixturesListContainer projectId={1} grouped selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    expect(table.rows.some((row) => row.kind === 'fixture' && row.fixture.key === 'd')).toBe(false)
    act(() => listWrites.land!([{ type: 'fixture', key: 'd' }]))
    expect(table.rows.some((row) => row.kind === 'fixture' && row.fixture.key === 'd')).toBe(true)
    expect(rowSelection.setSelection).toHaveBeenLastCalledWith([expect.stringContaining('d')])
  })

  it('leaves the selection be when none of the landed targets has a row', () => {
    rowSelection.ids = new Set(['fixture:a'])
    render(<FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />)
    rowSelection.setSelection.mockClear()
    act(() => listWrites.land!([{ type: 'fixture', key: 'nowhere' }]))
    expect(rowSelection.setSelection).not.toHaveBeenCalled()
  })
})

describe('FixturesListContainer — what a palette press lands on (venue-visit plan S1)', () => {
  const press = (key: string) => fireEvent.keyDown(window, { key })
  type ToolbarParts = { paletteTargets: readonly { type: string; key: string }[] }

  function renderWithToolbar(): { parts: () => ToolbarParts; marquee: MarqueeStore } {
    let last: ToolbarParts | null = null
    const renderToolbar = (parts: ToolbarParts) => {
      last = parts
      return null
    }
    const marquee = createMarqueeStore()
    const props = { projectId: 1, grouped: false, selectionScope: 'programmer' as const, showOwnership: true, renderToolbar }
    const wrap = (ui: React.ReactElement) => <MarqueeStoreContext.Provider value={marquee}>{ui}</MarqueeStoreContext.Provider>
    const { rerender } = render(wrap(<FixturesListContainer {...props} />))
    // Open the pixel bar so its cells have rows, then select one cell alone.
    rowSelection.ids = new Set(['fixture:c'])
    rerender(wrap(<FixturesListContainer {...props} />))
    press('ArrowRight')
    rowSelection.ids = new Set(['element:fixture:c:c.pixel-0'])
    rerender(wrap(<FixturesListContainer {...props} />))
    return { parts: () => last!, marquee }
  }

  it('sends a cell by its element key and offers the families the cell can take', () => {
    const { parts, marquee } = renderWithToolbar()
    expect(parts().paletteTargets).toEqual([{ type: 'fixture', key: 'c.pixel-0' }])
    // The cell's own colour: keyed by fixture alone, the map dropped the cell and offered nothing.
    expect(marquee.get()?.press.targetFamilies).toEqual(['COLOUR'])
  })
})

describe('Lit under an open FX picker (programmer-fixes plan D21)', () => {
  /** Row B's filter and Lit beside row C, as the programmer draws them. */
  const toolbar = (parts: { filter: ReactNode; lit: ReactNode; actions: ReactNode; selection: ReactNode }) => (
    <>
      {parts.filter}
      {parts.lit}
      {parts.actions}
      {parts.selection}
    </>
  )
  // The grid is not drawn at all over no rows, so its last props say nothing once the list empties.
  const rowKeys = () =>
    screen.queryByTestId('cell') == null ? [] : table.rows.flatMap((row) => ('fixture' in row ? [row.fixture.key] : []))
  const renderLit = () => {
    lit.real = true
    window.localStorage.setItem('fixturesList.onlyLit', 'true')
    channels.values.set('0:1', 255)
    rowSelection.ids = new Set(['fixture:a'])
    render(
      <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={toolbar} />,
    )
  }

  it('keeps the selected row, row C and the picker while its dimmer goes to 0, and drops the row once it closes', () => {
    renderLit()
    expect(rowKeys()).toEqual(['a'])
    fireEvent.click(screen.getByTestId('row-fx-toggle'))
    expect(screen.getByTestId('fx-picker')).toBeInTheDocument()

    act(() => channels.set('0:1', 0))
    expect(rowKeys()).toEqual(['a'])
    expect(screen.getByTestId('fx-picker')).toBeInTheDocument()

    fireEvent.click(screen.getByTestId('row-fx-toggle'))
    expect(rowKeys()).toEqual([])
    expect(screen.queryByTestId('row-fx')).toBeNull()
  })

  it('still takes row C away when a typed filter hides every selected row', () => {
    renderLit()
    fireEvent.click(screen.getByTestId('row-fx-toggle'))
    fireEvent.change(screen.getByPlaceholderText('Filter fixtures…'), { target: { value: 'Wash 2' } })
    expect(rowKeys()).not.toContain('a')
    expect(screen.queryByTestId('row-fx')).toBeNull()
  })
})

describe('cells with gaps (programmer-fixes plan D1–D8)', () => {
  const rowOf = (id: string) => table.rows.find((row) => row.id === id)!
  /** A pointer click on a cell: [detail] 1, as a real click is, with the modifiers given. */
  const click = (id: string, col: ColumnKey, mods: Partial<CellClickEvent> = {}) =>
    act(() => table.beginCellEdit!(rowOf(id), col, { metaKey: false, ctrlKey: false, shiftKey: false, detail: 1, ...mods }))
  const cells = () => table.cellSelection!.cells.map((c) => `${c.rowId}·${c.col}`).sort()
  const programmer = () => (
    <FixturesListContainer projectId={1} grouped={false} selectionScope="programmer" showOwnership renderToolbar={programmerToolbar} />
  )

  it('⌘-clicks build a selection with gaps that a commit and Spread reach exactly', () => {
    render(programmer())
    click('fixture:a', 'dimmer')
    click('fixture:d', 'dimmer', { metaKey: true })
    click('fixture:a', 'colour', { metaKey: true })
    expect(cells()).toEqual(['fixture:a·colour', 'fixture:a·dimmer', 'fixture:d·dimmer'])
    // A level lands on the two dimmers and nowhere between them; the colour cell takes no level.
    act(() => table.cellCommit!(rowOf('fixture:a'), 'dimmer', { kind: 'slider', value: 128 }))
    expect(writes.list.sort()).toEqual(['a·slider', 'd·slider'])
    // Spread runs each column over its selected heads in row order, skipping b and c.
    const spread = JSON.parse(screen.getAllByTestId('row-spread').at(-1)!.getAttribute('data-columns')!)
    expect(Object.fromEntries(spread)).toEqual({ dimmer: ['a', 'd'], colour: ['a'] })
  })

  it('⇧-click selects the rectangle from the last cell clicked', () => {
    render(programmer())
    click('fixture:a', 'dimmer')
    click('fixture:c', 'colour', { shiftKey: true })
    expect(cells()).toEqual([
      'fixture:a·colour',
      'fixture:a·dimmer',
      'fixture:b·colour',
      'fixture:b·dimmer',
      'fixture:c·colour',
      'fixture:c·dimmer',
    ])
    // ⌘ takes one out, leaving the gap; ⌘⇧ adds a rectangle beside the rest.
    click('fixture:b', 'colour', { metaKey: true })
    click('fixture:d', 'dimmer', { metaKey: true, shiftKey: true })
    expect(cells()).toContain('fixture:d·dimmer')
    expect(cells()).toContain('fixture:c·colour')
  })

  it('a ⌘-click on a cell drops a row selection first', () => {
    rowSelection.ids = new Set(['fixture:a', 'fixture:b'])
    render(programmer())
    click('fixture:d', 'dimmer', { metaKey: true })
    expect(rowSelection.clear).toHaveBeenCalled()
    expect(cells()).toEqual(['fixture:d·dimmer'])
  })

  it('a ⌘-click on a blank cell keeps the selection, and a plain one clears it', () => {
    render(programmer())
    click('fixture:a', 'dimmer')
    click('fixture:d', 'dimmer', { metaKey: true })
    fireEvent.click(screen.getByTestId('blank-cell'), { metaKey: true })
    fireEvent.click(screen.getByTestId('blank-cell'), { shiftKey: true })
    expect(cells()).toHaveLength(2)
    fireEvent.click(screen.getByTestId('blank-cell'))
    expect(cells()).toHaveLength(0)
  })

  it('a click with no pointer behind it — Enter on a focused cell — stays a plain click', () => {
    render(programmer())
    click('fixture:a', 'dimmer')
    click('fixture:d', 'dimmer', { metaKey: true, detail: 0 })
    expect(cells()).toEqual(['fixture:d·dimmer'])
  })

  describe('the Add latch (D7)', () => {
    const addButton = () => screen.queryByRole('button', { name: 'Add' })

    it('is not drawn for a mouse', () => {
      render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
      expect(addButton()).toBeNull()
    })

    it('on a touch screen, turns a tap into a ⌘-click and a drag into an accumulating one', () => {
      pointer.coarse = true
      render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
      click('fixture:a', 'dimmer')
      fireEvent.click(addButton()!)
      expect(addButton()).toHaveAttribute('aria-pressed', 'true')
      expect(table.addLatch).toBe(true)
      click('fixture:d', 'dimmer')
      click('fixture:a', 'colour')
      expect(cells()).toEqual(['fixture:a·colour', 'fixture:a·dimmer', 'fixture:d·dimmer'])
      // A tap takes a cell back out, and a tap on a blank cell leaves the rest.
      click('fixture:a', 'colour')
      fireEvent.click(screen.getByTestId('blank-cell'))
      expect(cells()).toEqual(['fixture:a·dimmer', 'fixture:d·dimmer'])
    })

    it('turns off on Escape and on a clear, and stays on when a tap takes out the last cell', () => {
      pointer.coarse = true
      render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
      click('fixture:a', 'dimmer')
      fireEvent.click(addButton()!)
      fireEvent.keyDown(window, { key: 'Escape' })
      expect(addButton()).toHaveAttribute('aria-pressed', 'false')
      expect(cells()).toHaveLength(0)

      click('fixture:a', 'dimmer')
      fireEvent.click(addButton()!)
      // A double-tap on the one selected cell: the first tap takes it out, the second puts it back
      // (and opens its editor), with Add still on.
      click('fixture:a', 'dimmer')
      expect(cells()).toHaveLength(0)
      expect(addButton()).toHaveAttribute('aria-pressed', 'true')
      click('fixture:a', 'dimmer', { detail: 2 })
      expect(cells()).toEqual(['fixture:a·dimmer'])
      expect(addButton()).toHaveAttribute('aria-pressed', 'true')
      // A tap on the empty space under the rows clears, latch and all.
      act(() => table.backgroundClear!())
      expect(cells()).toHaveLength(0)
      expect(addButton()).toHaveAttribute('aria-pressed', 'false')
    })

    it('turns off when the primary pointer stops being a finger', () => {
      pointer.coarse = true
      const { rerender } = render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
      click('fixture:a', 'dimmer')
      fireEvent.click(addButton()!)
      expect(table.addLatch).toBe(true)
      pointer.coarse = false
      rerender(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
      expect(table.addLatch).toBe(false)
      // A plain click is a plain click again, though nothing on screen said the latch was on.
      click('fixture:d', 'dimmer')
      expect(cells()).toEqual(['fixture:d·dimmer'])
    })

    it('makes a tap on a row’s name a ⌘-click on the row', () => {
      pointer.coarse = true
      render(<FixturesListContainer projectId={1} grouped={false} selectionScope="fixtures" />)
      click('fixture:a', 'dimmer')
      fireEvent.click(addButton()!)
      act(() => table.rowClick!('fixture:b', { metaKey: false, ctrlKey: false, shiftKey: false } as React.MouseEvent))
      expect(rowSelection.select).toHaveBeenCalledWith('fixture:b', 'toggle')
    })
  })
})
