// @vitest-environment jsdom
import { forwardRef, useImperativeHandle } from 'react'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { MemoryRouter, Route, Routes } from 'react-router'
import { Provider } from 'react-redux'
import type { CueStack } from '@/api/cueStacksApi'
import type { PromptBookDetails, Region, ScriptTextResponse } from '@/api/promptBooksApi'
import { cueRow } from '@/test/cueEntries'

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
const regionOf = (page: number): Region => [{ page, x: 0.1, y: 0.2, w: 0.6, h: 0.02 }]
const book: PromptBookDetails = {
  scriptHash: 'a'.repeat(64),
  scriptFileName: 'script.pdf',
  pageCount: 8,
  coverPages: 0,
  anchors: [1, 2, 3].map((id) => ({ cueId: id, entryId: id + 100, label: `Q${id}`, region: regionOf(id) })),
  annotations: [],
  canEdit: true,
}

const transport = { activeEntryId: 101 as number | null }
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

vi.mock('../store/promptBooks', () => ({
  useProjectPromptBookQuery: () => ({ data: book, isLoading: false, error: undefined, refetch: vi.fn() }),
  useUpsertAnchorMutation: () => mutation(),
  useDeleteAnchorMutation: () => mutation(),
  useProjectScriptTextQuery: () => ({ data: scriptText, isError: false }),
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
  useProjectCueStackListQuery: () => ({ data: [stack] }),
  useActivateProgramMutation: () => mutation(),
  useDeactivateProgramMutation: () => mutation(),
  usePatchCueStackEntryMutation: () => mutation(),
  useCreateProjectCueStackMutation: () => mutation(),
  useReorderCueStackCuesMutation: () => mutation(),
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
      setStandby: vi.fn(),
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
  onHoldChange: undefined as ((held: boolean, unmounted?: boolean) => void) | undefined,
  onTopPageChange: undefined as ((page: number) => void) | undefined,
  findHits: undefined as Region[] | undefined,
}
vi.mock('../components/promptbook/ScriptViewer', () => ({
  ScriptViewer: forwardRef(function FakeViewer(
    props: {
      onHoldChange?: (held: boolean, unmounted?: boolean) => void
      onTopPageChange?: (page: number) => void
      findHits?: Region[]
    },
    ref: React.Ref<unknown>,
  ) {
    viewer.onHoldChange = props.onHoldChange
    viewer.onTopPageChange = props.onTopPageChange
    viewer.findHits = props.findHits
    useImperativeHandle(
      ref,
      () => ({
        scrollToRegion: (region: Region) => viewer.scrolledTo.push(region[0].page),
        scrollToPage: (page: number) => viewer.scrolledTo.push(page),
        scrollToPlace: (place: Place) => viewer.placedTo.push(place),
        currentPlace: () => viewer.at,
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
const rail = { cueClick: undefined as ((cue: { entryId: number }) => void) | undefined }
vi.mock('../components/promptbook/CueStackPanel', () => ({
  CueStackPanel: (props: { onCueClick: (cue: { entryId: number }) => void }) => {
    rail.cueClick = props.onCueClick
    return null
  },
}))
vi.mock('../components/promptbook/ScriptUploadCard', () => ({ ScriptUploadCard: () => null }))
vi.mock('@/components/ImmersiveEscape', () => ({ ImmersiveEscape: () => null }))

import { store } from '../store'
import { PromptBookViewerPage } from './PromptBookPage'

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
  viewer.at = { page: 0, y: 0 }
  viewer.onHoldChange = undefined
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
