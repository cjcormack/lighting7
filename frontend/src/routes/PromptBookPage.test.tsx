// @vitest-environment jsdom
import { forwardRef, useImperativeHandle } from 'react'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { MemoryRouter, Route, Routes } from 'react-router'
import { Provider } from 'react-redux'
import type { CueStack } from '@/api/cueStacksApi'
import type { BookmarkDto, PromptBookDetails, Region, ScriptTextResponse } from '@/api/promptBooksApi'
import { cueRow } from '@/test/cueEntries'
import { getPromptBookZoom, resetPromptBookZoomStore } from '@/lib/promptBook/zoom'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

/**
 * The page's follow scroll against a selection in the script. The viewer is stubbed to what the page reads of it — its `scrollToRegion` and its hold — so what is
 * under test is when the page asks it to scroll.
 */

// ── A show of three cues, each anchored on its own page. ──
const stack: CueStack = {
  id: 1,
  name: 'Act 1',
  loop: false,
  sortOrder: 0,
  type: 'STACK',
  label: null,
  cues: [cueRow(1), cueRow(2), cueRow(3)],
  activeCueId: null,
  nextCueId: null,
  activeEntryId: null,
  nextEntryId: null,
} as unknown as CueStack
const actTwo = { ...stack, id: 2, name: 'Act 2', sortOrder: 1, cues: [cueRow(4)] } as CueStack
let stacks = [stack]
const regionOf = (page: number): Region => [{ page, x: 0.1, y: 0.2, w: 0.6, h: 0.02 }]
const book: PromptBookDetails = {
  scriptHash: 'a'.repeat(64),
  scriptFileName: 'script.pdf',
  pageCount: 8,
  coverPages: 0,
  anchors: [1, 2, 3].map((id) => ({ cueId: id, entryId: id + 100, label: `Q${id}`, region: regionOf(id) })),
  annotations: [],
  bookmarks: [],
  canEdit: true,
}

const transport = { activeEntryId: 101 as number | null }
const setStandby = vi.fn()
const project = { inProduction: false }
/** The desk's reading of the script: "lamp" on pages 2 and 5, as the book numbers them. */
const line = (text: string, y: number) => ({ text, x: 0.1, y, w: 0.5, h: 0.02, cx: Array.from({ length: text.length + 1 }, (_, i) => 0.1 + i * 0.01) })
const scriptText: ScriptTextResponse = {
  state: 'READY',
  scriptHash: book.scriptHash,
  index: {
    version: 1,
    scriptHash: book.scriptHash,
    pageCount: 8,
    pages: Array.from({ length: 8 }, (_, page) => ({
      page,
      scanned: page === 7,
      lines: page === 2 || page === 5 ? [line('Who lit the lamp?', 0.3)] : [line(`Page ${page}`, 0.1)],
    })),
  },
}
const mutation = () => [vi.fn(() => ({ unwrap: () => Promise.resolve({}) }))]
const bookmarkWrites = {
  create: vi.fn(),
  update: vi.fn(),
  remove: vi.fn(),
  replace: vi.fn(),
  marker: vi.fn(() => ({ unwrap: () => Promise.resolve({ title: 'x', added: true, stackName: 'Act 1', beforeEntryId: 102 }) })),
  markers: vi.fn(() => ({ unwrap: () => Promise.resolve({ markers: [], noCueAfter: [] }) })),
}

vi.mock('../store/promptBooks', () => ({
  useProjectPromptBookQuery: () => ({ data: book, isLoading: false, error: undefined, refetch: vi.fn() }),
  useUpsertAnchorMutation: () => mutation(),
  useDeleteAnchorMutation: () => mutation(),
  useProjectScriptTextQuery: () => ({ data: scriptText, isError: false }),
  useCreateBookmarkMutation: () => [bookmarkWrites.create],
  useUpdateBookmarkMutation: () => [bookmarkWrites.update],
  useDeleteBookmarkMutation: () => [bookmarkWrites.remove],
  useReplaceBookmarksMutation: () => [bookmarkWrites.replace],
  useAddBookmarkMarkerMutation: () => [bookmarkWrites.marker],
  useAddBookmarkMarkersMutation: () => [bookmarkWrites.markers],
}))
vi.mock('../store/projects', () => ({
  useCurrentProjectQuery: () => ({ data: { id: 1, inProduction: project.inProduction } }),
  useProjectQuery: () => ({ data: { id: 1, name: 'Show' } }),
}))
vi.mock('../store/venues', () => ({ useVenueMode: () => ({ isVenue: false }) }))
vi.mock('../components/programmer/useProgrammerContent', () => ({
  useProgrammerContent: () => ({ hasContent: false }),
}))
vi.mock('../store/cueStacks', () => ({
  useProjectProgramStateQuery: () => ({ data: { activeStackId: 1, canEdit: true } }),
  useProjectCueStackListQuery: () => ({ data: stacks }),
  useActivateProgramMutation: () => mutation(),
  useDeactivateProgramMutation: () => mutation(),
  usePatchCueStackEntryMutation: () => mutation(),
  useCreateProjectCueStackMutation: () => mutation(),
  useReorderCueStackCuesMutation: () => mutation(),
  useGoToStackMutation: () => mutation(),
}))
vi.mock('../store/cues', () => ({
  usePatchProjectCueMutation: () => mutation(),
  useCreateProjectCueMutation: () => mutation(),
}))
vi.mock('../store/programmerOps', () => ({ useRecordProgrammerMutation: () => mutation() }))
vi.mock('../store/stageElements', () => ({ useStageElementListQuery: () => ({ data: [] }) }))
vi.mock('../hooks/useContainerBand', () => ({ useNarrowContainer: () => [vi.fn(), false] }))
vi.mock('@/components/cues/CueNumberPlacement', () => ({
  useCueNumberPlacement: () => ({ writeNumber: vi.fn(), dialog: null }),
}))
vi.mock('../hooks/useShowBarProps', () => ({
  useShowBarProps: () => ({
    transport: {
      activeStackId: 1,
      activeStack: stack,
      activeEntryId: transport.activeEntryId,
      standbyEntryId: null,
      goDisabled: false,
      go: vi.fn(),
      back: vi.fn(),
      setStandby,
    },
    showBarProps: {},
  }),
}))
vi.mock('../lib/promptBook/useScriptDocument', () => ({
  useScriptDocument: () => ({
    loadState: 'ready',
    retryNonce: 0,
    hashMismatch: false,
    onDocumentError: vi.fn(),
    retry: vi.fn(),
    reupload: vi.fn(),
    reuploadError: null,
    setCoverPages: vi.fn(),
    importBook: vi.fn(),
    importError: null,
    uploading: false,
    settingBook: false,
  }),
}))
vi.mock('../lib/promptBook/useAnnotationEditor', () => ({
  useAnnotationEditor: () => ({
    sheetOpen: false,
    cutConfirmOpen: false,
    mode: 'create',
    kind: 'NOTE',
    kindLabel: 'Note',
    text: '',
    tone: 'NOTE',
    setText: vi.fn(),
    setTone: vi.fn(),
    create: vi.fn(),
    open: vi.fn(),
    close: vi.fn(),
    commit: vi.fn(),
    remove: vi.fn(),
  }),
}))

// ── The viewer, as the page sees it. ──
type Place = { page: number; y: number }
const viewer = {
  scrolledTo: [] as number[],
  /** Where the book is read, as `currentPlace` answers. */
  at: { page: 0, y: 0 } as Place,
  placedTo: [] as Place[],
  centredOn: [] as { place: Place; instant?: boolean }[],
  onViewportChange: undefined as ((top: Place, bottom: Place) => void) | undefined,
  onHoldChange: undefined as ((held: boolean, unmounted?: boolean) => void) | undefined,
  onTopPageChange: undefined as ((page: number) => void) | undefined,
  findHits: undefined as Region[] | undefined,
  locked: undefined as boolean | undefined,
  onPlaceChange: undefined as ((place: Place) => void) | undefined,
  onBookmarkRequest: undefined as ((place: Place, text: string) => void) | undefined,
  onOpenBookmark: undefined as ((bookmark: BookmarkDto) => void) | undefined,
  onMoveBookmark: undefined as ((bookmark: BookmarkDto, y: number) => void) | undefined,
}
vi.mock('../components/promptbook/ScriptViewer', () => ({
  MARK_TOP_PX: 12,
  ScriptViewer: forwardRef(function FakeViewer(
    props: {
      onHoldChange?: (held: boolean, unmounted?: boolean) => void
      onTopPageChange?: (page: number) => void
      findHits?: Region[]
      locked: boolean
      onPlaceChange?: (place: Place) => void
      onBookmarkRequest?: (place: Place, text: string) => void
      onOpenBookmark?: (bookmark: BookmarkDto) => void
      onMoveBookmark?: (bookmark: BookmarkDto, y: number) => void
      onViewportChange?: (top: Place, bottom: Place) => void
    },
    ref: React.Ref<unknown>,
  ) {
    viewer.onViewportChange = props.onViewportChange
    viewer.onHoldChange = props.onHoldChange
    viewer.onTopPageChange = props.onTopPageChange
    viewer.findHits = props.findHits
    viewer.locked = props.locked
    viewer.onPlaceChange = props.onPlaceChange
    viewer.onBookmarkRequest = props.onBookmarkRequest
    viewer.onOpenBookmark = props.onOpenBookmark
    viewer.onMoveBookmark = props.onMoveBookmark
    useImperativeHandle(
      ref,
      () => ({
        scrollToRegion: (region: Region) => viewer.scrolledTo.push(region[0].page),
        scrollToPage: (page: number) => viewer.scrolledTo.push(page),
        scrollToPlace: (place: Place) => viewer.placedTo.push(place),
        currentPlace: () => viewer.at,
        centreOnPlace: (place: Place, instant?: boolean) => viewer.centredOn.push({ place, instant }),
      }),
      [],
    )
    return <div data-testid="viewer" />
  }),
}))
vi.mock('../components/promptbook/CueAnchorPickerSheet', () => ({ CueAnchorPickerSheet: () => null }))
vi.mock('../components/ShowHeader', () => ({ ShowHeader: () => null }))
vi.mock('../components/ShowBar', () => ({ ShowBar: () => null }))
const toolbar = { jumpToLive: undefined as (() => void) | undefined }
vi.mock('../components/promptbook/PromptBookToolbar', () => ({
  PromptBookToolbar: (props: {
    onJumpToLive: () => void
    navigation?: React.ReactNode
    backLabel?: string | null
    onBack?: () => void
  }) => {
    toolbar.jumpToLive = props.onJumpToLive
    return (
      <div>
        {props.navigation}
        {props.backLabel && <button onClick={props.onBack}>Back to {props.backLabel}</button>}
      </div>
    )
  },
}))
vi.mock('../components/runner/ShowLockControl', () => ({ ShowLockControl: () => null, NotInProductionLabel: () => null }))
vi.mock('../components/promptbook/ToolPalette', () => ({ ToolPalette: () => null }))
const rail = {
  cueClick: undefined as ((cue: { entryId: number }) => void) | undefined,
  rows: [] as { type: string; bookmark?: BookmarkDto; cueCount?: number; cue?: { entryId: number }; name?: string }[],
  nextEntryId: null as number | null,
  setNext: undefined as ((entryId: number) => void) | undefined,
  bookmarkClick: undefined as ((bookmark: BookmarkDto) => void) | undefined,
}
vi.mock('../components/promptbook/CueStackPanel', () => ({
  CueStackPanel: (props: {
    onCueClick: (cue: { entryId: number }) => void
    rows: typeof rail.rows
    onBookmarkClick?: (bookmark: BookmarkDto) => void
    nextEntryId: number | null
    onSetStandby: (entryId: number) => void
  }) => {
    rail.nextEntryId = props.nextEntryId
    rail.setNext = props.onSetStandby
    rail.cueClick = props.onCueClick
    rail.rows = props.rows
    rail.bookmarkClick = props.onBookmarkClick
    return null
  },
}))
vi.mock('../components/promptbook/ScriptUploadCard', () => ({ ScriptUploadCard: () => null }))
vi.mock('@/components/ImmersiveEscape', () => ({ ImmersiveEscape: () => null }))

import { store } from '../store'
import { PromptBookViewerPage } from './PromptBookPage'
import { resetShowLedgers, showLedger, type PendingShowEdit } from '../lib/showEdits/ledger'

const page = () => (
  <Provider store={store}>
    <MemoryRouter initialEntries={['/projects/1/prompt-book']}>
      <Routes>
        <Route path="/projects/:projectId/prompt-book" element={<PromptBookViewerPage />} />
      </Routes>
    </MemoryRouter>
  </Provider>
)

beforeEach(() => {
  transport.activeEntryId = 101
  project.inProduction = false
  viewer.scrolledTo = []
  viewer.placedTo = []
  viewer.centredOn = []
  viewer.at = { page: 0, y: 0 }
  viewer.onHoldChange = undefined
  book.bookmarks = []
  book.scriptFileName = 'script.pdf'
  resetPromptBookZoomStore()
  window.sessionStorage.clear()
  if (scriptText.state === 'READY') scriptText.index.outline = undefined
  Object.values(bookmarkWrites).forEach((fn) => fn.mockClear())
  try {
    window.localStorage.clear()
  } catch {
    // No storage in this environment: the outline offer is shown afresh, as in a private window.
  }
})
afterEach(cleanup)

/** A GO: the live entry moves, and the page re-renders on it. */
function go(view: ReturnType<typeof render>, entryId: number) {
  transport.activeEntryId = entryId
  view.rerender(page())
}

describe('PromptBookPage follow scroll', () => {
  it('follows the live cue on every GO', () => {
    const view = render(page())
    expect(viewer.scrolledTo).toEqual([1])
    go(view, 102)
    go(view, 103)
    expect(viewer.scrolledTo).toEqual([1, 2, 3])
  })

  it('waits while the script holds a selection, then scrolls once to where the show is', () => {
    const view = render(page())
    act(() => viewer.onHoldChange!(true))

    go(view, 102)
    go(view, 103)
    expect(viewer.scrolledTo).toEqual([1])

    act(() => viewer.onHoldChange!(false))
    expect(viewer.scrolledTo).toEqual([1, 3])
  })

  it('drops a waiting follow when the operator moves the book themselves', () => {
    const view = render(page())
    act(() => viewer.onHoldChange!(true))
    go(view, 102)
    act(() => rail.cueClick!({ entryId: 103 }))
    act(() => viewer.onHoldChange!(false))
    expect(viewer.scrolledTo).toEqual([1, 3])

    act(() => viewer.onHoldChange!(true))
    go(view, 103)
    act(() => toolbar.jumpToLive!())
    act(() => viewer.onHoldChange!(false))
    expect(viewer.scrolledTo).toEqual([1, 3, 3])
  })

  it('drops a waiting follow when the viewer unmounts', () => {
    const view = render(page())
    act(() => viewer.onHoldChange!(true))
    go(view, 102)
    act(() => viewer.onHoldChange!(false, true))
    expect(viewer.scrolledTo).toEqual([1])
  })

  it('scrolls nothing when a hold ends with no GO behind it', () => {
    render(page())
    act(() => viewer.onHoldChange!(true))
    act(() => viewer.onHoldChange!(false))
    expect(viewer.scrolledTo).toEqual([1])
  })
})

/** Find, Go to page and Back (prompt-book navigation plan D2, D7, D9, D10). */
describe('PromptBookPage with an edit of the show not saved yet', () => {
  beforeEach(() => {
    stacks = [stack, actTwo]
  })
  afterEach(() => {
    stacks = [stack]
    resetShowLedgers()
  })
  const railEntries = () => rail.rows.flatMap((row) => (row.type === 'cue' ? [row.cue!.entryId] : []))

  it('takes a cue out of the rail at once, and puts it back where the desk refuses', () => {
    render(page())
    expect(railEntries()).toEqual([101, 102, 103, 104])
    let removal!: PendingShowEdit
    act(() => {
      removal = showLedger(1).add({ op: 'removeEntry', stackId: 1, entryId: 102, cueId: 2 })
    })
    expect(railEntries()).toEqual([101, 103, 104])
    // The transport's side is still the desk's: the next GO fires what it holds.
    expect(rail.nextEntryId).toBe(102)
    act(() => showLedger(1).drop(removal))
    expect(railEntries()).toEqual([101, 102, 103, 104])
  })

  it('arms nothing in a stack the desk has not moved it to', () => {
    setStandby.mockClear()
    render(page())
    act(() => rail.setNext!(103))
    expect(setStandby).toHaveBeenCalledExactlyOnceWith(3, 103)
    act(() => void showLedger(1).add({ op: 'moveEntry', stackId: 1, entryId: 103, cueId: 3, toStackId: 2 }))
    expect(railEntries()).toEqual([101, 102, 104, 103])
    act(() => rail.setNext!(103))
    expect(setStandby).toHaveBeenCalledTimes(1)
  })

  it('leaves out a copy until the desk has given it an id', () => {
    render(page())
    act(() => void showLedger(1).add({ op: 'duplicateCue', stackId: 1, entryId: 102, cueId: 2 }))
    expect(railEntries()).toEqual([101, 102, 103, 104])
  })
})

describe('PromptBookPage navigation', () => {
  const findField = () => screen.getByRole('textbox', { name: 'Find in script' })
  const pageField = () => screen.getByRole('textbox', { name: 'Go to page' })
  const key = (init: KeyboardEventInit) => {
    const event = new KeyboardEvent('keydown', { bubbles: true, cancelable: true, ...init })
    act(() => {
      window.dispatchEvent(event)
    })
    return event
  }

  it('takes ⌘F for its own find, and only while the book is open', () => {
    const view = render(page())
    expect(key({ key: 'f', metaKey: true }).defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(findField())
    view.unmount()
    expect(key({ key: 'f', metaKey: true }).defaultPrevented).toBe(false)
  })

  it('takes ⌘+, ⌘− and ⌘0 for the book’s zoom, and only while there is a script to zoom (D14)', () => {
    const view = render(page())
    expect(key({ key: '=', metaKey: true }).defaultPrevented).toBe(true)
    expect(getPromptBookZoom()).toBe(110)
    expect(key({ key: '-', ctrlKey: true }).defaultPrevented).toBe(true)
    expect(getPromptBookZoom()).toBe(90)
    expect(key({ key: '0', metaKey: true }).defaultPrevented).toBe(true)
    expect(getPromptBookZoom()).toBe('fit')

    book.scriptFileName = null
    view.rerender(page())
    expect(key({ key: '=', metaKey: true }).defaultPrevented).toBe(false)
    expect(key({ key: '0', metaKey: true }).defaultPrevented).toBe(false)
    expect(getPromptBookZoom()).toBe('fit')
  })

  it('/ opens find and G the page field, but not while a field has the keyboard', () => {
    render(page())
    key({ key: '/' })
    expect(document.activeElement).toBe(findField())
    fireEvent.keyDown(findField(), { key: 'g' })
    expect(document.activeElement).toBe(findField())
    act(() => findField().blur())
    key({ key: 'g' })
    expect(document.activeElement).toBe(pageField())
  })

  it('finds as it is typed, steps with Enter, and its jump drops a follow waiting on a hold', () => {
    const view = render(page())
    fireEvent.change(findField(), { target: { value: 'LAMP' } })
    expect(viewer.findHits?.map((hit) => hit[0].page)).toEqual([2, 5])
    expect(screen.getByText('2 hits')).toBeInTheDocument()

    act(() => viewer.onHoldChange!(true))
    go(view, 102)
    fireEvent.keyDown(findField(), { key: 'Enter' })
    expect(screen.getByText('1 of 2')).toBeInTheDocument()
    act(() => viewer.onHoldChange!(false))
    // The hit, and no follow to the live cue after it.
    expect(viewer.scrolledTo).toEqual([1, 2])

    fireEvent.keyDown(findField(), { key: 'Enter' })
    fireEvent.keyDown(findField(), { key: 'Enter', shiftKey: true })
    expect(viewer.scrolledTo).toEqual([1, 2, 5, 2])
  })

  it('names the scans beside a search that finds nothing, never plain no results', () => {
    render(page())
    act(() => findField().focus())
    fireEvent.change(findField(), { target: { value: 'nowhere' } })
    expect(screen.getByText('None in the text')).toBeInTheDocument()
    expect(screen.getByText('1 page has little or no text (likely a scan)')).toBeInTheDocument()
  })

  it('offers Back to where a search began, not to the hit before', () => {
    render(page())
    viewer.at = { page: 0, y: 0.25 }
    fireEvent.change(findField(), { target: { value: 'lamp' } })
    fireEvent.keyDown(findField(), { key: 'Enter' })
    viewer.at = { page: 2, y: 0.1 }
    fireEvent.keyDown(findField(), { key: 'Enter' })
    fireEvent.keyDown(findField(), { key: 'Escape' })

    fireEvent.click(screen.getByRole('button', { name: 'Back to p.1' }))
    expect(viewer.placedTo).toEqual([{ page: 0, y: 0.25 }])
    expect(screen.queryByRole('button', { name: /Back to/ })).toBeNull()
  })

  it('offers Back after a page jump and after a rail click, one step deep', () => {
    render(page())
    viewer.at = { page: 1, y: 0.5 }
    act(() => pageField().focus())
    fireEvent.change(pageField(), { target: { value: '6' } })
    fireEvent.keyDown(pageField(), { key: 'Enter' })
    expect(viewer.scrolledTo).toEqual([1, 5])
    expect(screen.getByRole('button', { name: 'Back to p.2' })).toBeInTheDocument()

    viewer.at = { page: 5, y: 0 }
    act(() => rail.cueClick!({ entryId: 103 }))
    fireEvent.click(screen.getByRole('button', { name: 'Back to p.6' }))
    expect(viewer.placedTo).toEqual([{ page: 5, y: 0 }])
  })

  it('starts a new Back when the query changes or another jump comes between steps', () => {
    render(page())
    fireEvent.change(findField(), { target: { value: 'lamp' } })
    fireEvent.keyDown(findField(), { key: 'Enter' })
    expect(screen.getByRole('button', { name: 'Back to p.1' })).toBeInTheDocument()

    viewer.at = { page: 2, y: 0 }
    fireEvent.change(findField(), { target: { value: 'page' } })
    fireEvent.keyDown(findField(), { key: 'Enter' })
    expect(screen.getByRole('button', { name: 'Back to p.3' })).toBeInTheDocument()

    viewer.at = { page: 4, y: 0 }
    act(() => pageField().focus())
    fireEvent.change(pageField(), { target: { value: '7' } })
    fireEvent.keyDown(pageField(), { key: 'Enter' })
    viewer.at = { page: 6, y: 0 }
    fireEvent.keyDown(findField(), { key: 'Enter' })
    expect(screen.getByRole('button', { name: 'Back to p.7' })).toBeInTheDocument()
  })

  it('offers no Back for a jump with nowhere to land, and still drops a waiting follow', () => {
    const view = render(page())
    act(() => viewer.onHoldChange!(true))
    go(view, 102)
    act(() => rail.cueClick!({ entryId: 999 }))
    act(() => viewer.onHoldChange!(false))
    expect(viewer.scrolledTo).toEqual([1])
    expect(screen.queryByRole('button', { name: /Back to/ })).toBeNull()
  })

  it('keeps the field focused through a press on the list, so the click still picks the hit', () => {
    render(page())
    act(() => findField().focus())
    fireEvent.change(findField(), { target: { value: 'cue 3' } })
    const row = screen.getByText('Cue 3').closest('button')!
    expect(fireEvent.mouseDown(row)).toBe(false)
    fireEvent.click(row)
    expect(viewer.scrolledTo).toEqual([1, 3])
  })

  it('lets Back go once the book is scrolled more than a page from where the jump landed', () => {
    render(page())
    act(() => rail.cueClick!({ entryId: 103 }))
    // The smooth scroll passes the pages between on its way: not a scroll away.
    act(() => viewer.onTopPageChange!(1))
    act(() => viewer.onTopPageChange!(3))
    expect(screen.getByRole('button', { name: 'Back to p.1' })).toBeInTheDocument()
    act(() => viewer.onTopPageChange!(6))
    expect(screen.queryByRole('button', { name: /Back to/ })).toBeNull()
  })

  it('works with the show locked: nothing here is disabled (D7)', () => {
    project.inProduction = true
    render(page())
    expect(findField()).not.toBeDisabled()
    expect(pageField()).not.toBeDisabled()
    fireEvent.change(findField(), { target: { value: 'lamp' } })
    fireEvent.keyDown(findField(), { key: 'Enter' })
    expect(viewer.scrolledTo).toEqual([1, 2])
  })
})

describe('PromptBookPage bookmarks (D3, D5)', () => {
  const kitchen: BookmarkDto = { id: 7, kind: 'SCENE', title: 'The Kitchen', label: 'I.2', page: 3, y: 0.25 }
  const act1: BookmarkDto = { id: 6, kind: 'ACT', title: 'Act 1', label: null, page: 0, y: 0 }
  const song: BookmarkDto = { id: 8, kind: 'NUMBER', title: 'Salt and Tallow', label: '#2', page: 4, y: 0.5 }
  const crumb = () => document.querySelector<HTMLElement>('[data-bookmark-crumb]')!

  it('a selection asks for a bookmark titled from its words, its kind guessed, and Add writes it there', () => {
    render(page())
    act(() => viewer.onBookmarkRequest!({ page: 3, y: 0.4 }, 'SCENE 2\n The Kitchen'))
    expect(screen.getByDisplayValue('SCENE 2 The Kitchen')).toBeTruthy()
    expect(screen.getByRole('radio', { name: 'Scene' })).toHaveAttribute('aria-checked', 'true')
    fireEvent.change(screen.getByPlaceholderText(/I\.2 or #7/), { target: { value: 'I.2' } })
    fireEvent.click(screen.getByRole('button', { name: 'Add bookmark' }))
    expect(bookmarkWrites.create).toHaveBeenCalledWith({ projectId: 1, kind: 'SCENE', title: 'SCENE 2 The Kitchen', label: 'I.2', page: 3, y: 0.4 })
  })

  it('a click on the page asks for a bookmark with no title, which cannot be added until it has one', () => {
    render(page())
    act(() => viewer.onBookmarkRequest!({ page: 7, y: 0.1 }, ''))
    const add = screen.getByRole('button', { name: 'Add bookmark' })
    expect(add).toBeDisabled()
    fireEvent.change(screen.getByPlaceholderText(/The Kitchen/), { target: { value: 'Interval' } })
    fireEvent.click(add)
    expect(bookmarkWrites.create).toHaveBeenCalledWith({ projectId: 1, kind: 'OTHER', title: 'Interval', label: null, page: 7, y: 0.1 })
  })

  it('a flag opens its sheet to rename or delete it, and a drag moves it', () => {
    book.bookmarks = [kitchen]
    render(page())
    act(() => viewer.onOpenBookmark!(kitchen))
    fireEvent.change(screen.getByDisplayValue('The Kitchen'), { target: { value: 'The Scullery' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save' }))
    expect(bookmarkWrites.update).toHaveBeenCalledWith({ projectId: 1, bookmarkId: 7, ...kitchen, title: 'The Scullery' })

    act(() => viewer.onOpenBookmark!(kitchen))
    fireEvent.click(screen.getByRole('button', { name: 'Delete' }))
    expect(bookmarkWrites.remove).toHaveBeenCalledWith({ projectId: 1, bookmarkId: 7 })

    act(() => viewer.onMoveBookmark!(kitchen, 0.6))
    expect(bookmarkWrites.update).toHaveBeenLastCalledWith({ projectId: 1, bookmarkId: 7, ...kitchen, y: 0.6 })
  })

  it('a save writes the bookmark where it is now, not where it was when its sheet opened', () => {
    book.bookmarks = [kitchen]
    const view = render(page())
    act(() => viewer.onOpenBookmark!(kitchen))
    const moved = { ...kitchen, page: 5, y: 0.7 }
    book.bookmarks = [moved]
    view.rerender(page())
    fireEvent.change(screen.getByDisplayValue('The Kitchen'), { target: { value: 'The Scullery' } })
    fireEvent.click(screen.getByRole('button', { name: 'Save' }))
    expect(bookmarkWrites.update).toHaveBeenCalledWith({ projectId: 1, bookmarkId: 7, ...moved, title: 'The Scullery' })
  })

  it('names where the book is read in the breadcrumb, at a section’s edges', () => {
    book.bookmarks = [song, kitchen, act1]
    render(page())
    expect(crumb().textContent).toBe('Contents')
    act(() => viewer.onPlaceChange!({ page: 0, y: 0 }))
    expect(crumb().textContent).toBe('Act 1')
    act(() => viewer.onPlaceChange!({ page: 3, y: 0.24 }))
    expect(crumb().textContent).toBe('Act 1')
    act(() => viewer.onPlaceChange!({ page: 3, y: 0.25 }))
    expect(crumb().textContent).toBe('Act 1 › I.2 The Kitchen')
    act(() => viewer.onPlaceChange!({ page: 4, y: 0.5 }))
    expect(crumb().textContent).toBe('Act 1 › I.2 The Kitchen › #2')
  })

  it('Contents lists each bookmark with its page and cues, and goes to one, locked or not (D7)', () => {
    project.inProduction = true
    book.bookmarks = [act1, kitchen, song]
    render(page())
    expect(viewer.locked).toBe(true)
    fireEvent.click(crumb())
    const row = (id: number) => document.querySelector<HTMLElement>(`[data-contents-row="${id}"]`)!
    expect(row(6).textContent).toBe('Act 1p.1 · Q1–Q3')
    expect(row(7).textContent).toBe('I.2 The Kitchenp.4 · no cues')
    fireEvent.click(row(7))
    expect(viewer.placedTo).toEqual([{ page: 3, y: 0.25 }])

    fireEvent.click(crumb())
    const filter = screen.getByRole('textbox', { name: 'Filter bookmarks' })
    fireEvent.change(filter, { target: { value: 'salt' } })
    expect(document.querySelectorAll('[data-contents-row]')).toHaveLength(1)
    fireEvent.keyDown(filter, { key: 'Enter' })
    expect(viewer.placedTo.at(-1)).toEqual({ page: 4, y: 0.5 })
  })

  it('finds a bookmark by its title, and goes to it', () => {
    book.bookmarks = [kitchen]
    render(page())
    const field = screen.getByRole('textbox', { name: 'Find in script' })
    act(() => field.focus())
    fireEvent.change(field, { target: { value: 'kitchen' } })
    fireEvent.click(screen.getByText('I.2 The Kitchen'))
    expect(viewer.placedTo).toEqual([{ page: 3, y: 0.25 }])
  })

  it('offers the PDF’s outline once to a book with none, and imports it as one write', () => {
    if (scriptText.state === 'READY') scriptText.index.outline = [{ title: 'Act One', level: 0, page: 0 }, { title: 'The Kitchen', level: 1, page: 3, y: 0.2 }]
    const view = render(page())
    fireEvent.click(document.querySelector<HTMLElement>('[data-offer-outline]')!)
    expect(bookmarkWrites.replace).toHaveBeenCalledWith({
      projectId: 1,
      bookmarks: [
        { kind: 'ACT', title: 'Act One', page: 0, y: 0 },
        { kind: 'SCENE', title: 'The Kitchen', page: 3, y: 0.2 },
      ],
      ifEmpty: true,
    })
    view.unmount()
    render(page())
    expect(document.querySelector('[data-offer-outline]')).toBeNull()
  })

  it('locked, offers no outline import and no bookmark sheet writes (D7)', () => {
    project.inProduction = true
    if (scriptText.state === 'READY') scriptText.index.outline = [{ title: 'Act One', level: 0, page: 0 }]
    render(page())
    expect(document.querySelector('[data-offer-outline]')).toBeNull()
    fireEvent.click(crumb())
    expect(document.querySelector('[data-import-outline]')).toBeNull()
  })
})

describe('PromptBookPage headings, the strip and the keys (D4, D9)', () => {
  const act1: BookmarkDto = { id: 6, kind: 'ACT', title: 'Act 1', label: null, page: 0, y: 0 }
  const kitchen: BookmarkDto = { id: 7, kind: 'SCENE', title: 'The Kitchen', label: 'I.2', page: 2, y: 0.1 }
  const finale: BookmarkDto = { id: 9, kind: 'NUMBER', title: 'Finale', label: null, page: 6, y: 0.5 }
  const headings = () =>
    rail.rows.map((r) => (r.type === 'bookmark' ? `[${r.bookmark!.title} ${r.cueCount}]` : r.type === 'cue' ? `Q${r.cue!.entryId - 100}` : r.type))

  it('groups the rail’s cues under the headings their anchors fall in, and a heading goes to its bookmark', () => {
    book.bookmarks = [act1, kitchen, finale]
    render(page())
    // Q1 is on page 1, Q2 and Q3 on pages 2 and 3, after the kitchen's start.
    expect(headings()).toEqual(['[Act 1 3]', 'Q1', '[The Kitchen 2]', 'Q2', 'Q3', '[Finale 0]'])
    act(() => rail.bookmarkClick!(kitchen))
    expect(viewer.placedTo).toEqual([{ page: 2, y: 0.1 }])
  })

  it('a click on the strip moves the book there at once, and a drag keeps Back where it began', () => {
    render(page())
    const strip = document.querySelector<HTMLElement>('[data-script-strip]')!
    strip.getBoundingClientRect = () => ({ top: 0, height: 800, left: 0, width: 22, right: 22, bottom: 800, x: 0, y: 0, toJSON: () => ({}) })
    viewer.at = { page: 1, y: 0.5 }
    fireEvent.pointerDown(strip, { clientY: 100, button: 0, pointerId: 1 })
    expect(viewer.centredOn).toEqual([{ place: { page: 1, y: 0 }, instant: true }])
    expect(screen.getByRole('button', { name: 'Back to p.2' })).toBeTruthy()
  })

  it('[ and ] step between bookmarks and ⌥↑ ⌥↓ between cues, never from a field', () => {
    book.bookmarks = [act1, kitchen, finale]
    render(page())
    act(() => viewer.onPlaceChange!({ page: 2, y: 0.12 }))
    viewer.at = { page: 2, y: 0.09 }
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    // The fake viewer never scrolls, so each step waits for the book to sit still before the next.
    const settle = () => act(() => vi.advanceTimersByTime(1000))
    try {
      fireEvent.keyDown(window, { key: ']' })
      expect(viewer.placedTo.at(-1)).toEqual({ page: 6, y: 0.5 })
      settle()
      fireEvent.keyDown(window, { key: '[' })
      expect(viewer.placedTo.at(-1)).toEqual({ page: 0, y: 0 })
      settle()
      fireEvent.keyDown(window, { key: 'ArrowDown', altKey: true })
      expect(viewer.placedTo.at(-1)).toEqual({ page: 2, y: 0.2 })
      settle()
      fireEvent.keyDown(window, { key: 'ArrowUp', altKey: true })
      expect(viewer.placedTo.at(-1)).toEqual({ page: 1, y: 0.2 })
      settle()
    } finally {
      vi.useRealTimers()
    }

    const count = viewer.placedTo.length
    const field = screen.getByRole('textbox', { name: 'Find in script' })
    fireEvent.keyDown(field, { key: ']' })
    expect(viewer.placedTo).toHaveLength(count)
  })

  it('a step pressed while the last one is still scrolling goes on from where that one lands', () => {
    book.bookmarks = [act1, kitchen, finale]
    render(page())
    act(() => viewer.onPlaceChange!({ page: 0, y: 0.05 }))
    viewer.at = { page: 0, y: 0.02 }
    fireEvent.keyDown(window, { key: ']' })
    expect(viewer.placedTo.at(-1)).toEqual({ page: 2, y: 0.1 })
    // Mid-scroll: the reading place has not reached the kitchen yet.
    act(() => viewer.onViewportChange!({ page: 1, y: 0.5 }, { page: 1, y: 0.9 }))
    fireEvent.keyDown(window, { key: ']' })
    expect(viewer.placedTo.at(-1)).toEqual({ page: 6, y: 0.5 })
    fireEvent.keyDown(window, { key: '[' })
    expect(viewer.placedTo.at(-1)).toEqual({ page: 2, y: 0.1 })
  })

  it('[ and ] typed with Option or AltGr still step, and a ⌘ shortcut is left alone', () => {
    book.bookmarks = [act1, kitchen, finale]
    render(page())
    act(() => viewer.onPlaceChange!({ page: 0, y: 0.05 }))
    viewer.at = { page: 0, y: 0.02 }
    fireEvent.keyDown(window, { key: ']', altKey: true })
    expect(viewer.placedTo.at(-1)).toEqual({ page: 2, y: 0.1 })
    fireEvent.keyDown(window, { key: ']', altKey: true, ctrlKey: true })
    expect(viewer.placedTo.at(-1)).toEqual({ page: 6, y: 0.5 })
    const count = viewer.placedTo.length
    fireEvent.keyDown(window, { key: ']', metaKey: true })
    fireEvent.keyDown(window, { key: ']', ctrlKey: true })
    expect(viewer.placedTo).toHaveLength(count)
  })

  it('a bookmark’s sheet adds it as a stack marker, unlocked only', () => {
    book.bookmarks = [kitchen]
    render(page())
    act(() => viewer.onOpenBookmark!(kitchen))
    fireEvent.click(screen.getByRole('button', { name: 'Add as stack marker' }))
    expect(bookmarkWrites.marker).toHaveBeenCalledWith({ projectId: 1, bookmarkId: 7 })
  })

  it('Contents adds every bookmark of a kind as stack markers in one write', () => {
    book.bookmarks = [act1, kitchen, finale]
    render(page())
    fireEvent.click(document.querySelector<HTMLElement>('[data-bookmark-crumb]')!)
    fireEvent.click(screen.getByRole('button', { name: 'Acts & scenes' }))
    fireEvent.click(document.querySelector<HTMLElement>('[data-add-stack-markers]')!)
    expect(bookmarkWrites.markers).toHaveBeenCalledWith({ projectId: 1, bookmarkIds: [6, 7] })
  })

  it('locked, offers no stack marker from Contents', () => {
    project.inProduction = true
    book.bookmarks = [act1, kitchen]
    render(page())
    fireEvent.click(document.querySelector<HTMLElement>('[data-bookmark-crumb]')!)
    fireEvent.click(screen.getByRole('button', { name: 'Acts & scenes' }))
    expect(document.querySelector('[data-add-stack-markers]')).toBeNull()
  })
})
