// @vitest-environment jsdom
import { StrictMode, Suspense, type ComponentProps } from 'react'
import { act, fireEvent, render, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { BookmarkDto, CueAnchorDto, Region } from '../../api/promptBooksApi'
import {
  MAX_PAGE_CANVAS_PIXELS,
  getPromptBookZoom,
  resetPromptBookZoomStore,
  setPromptBookZoom,
} from '../../lib/promptBook/zoom'

/**
 * The render window, which is most of what this file is about.
 *
 * A `<Page>` canvas is sized at `devicePixelRatio`, so an 84-page panto script rendered whole
 * held ~1.5 GB of canvas — slow to build, and seconds to hand back when the operator navigated
 * away and the browser had to reclaim all of it at once. Pages are therefore mounted by
 * proximity to the scroller.
 *
 * Two halves have to hold together, and each is silently wrong on its own:
 *  • only the windowed pages mount a `<Page>` — the saving;
 *  • *every* sheet is laid out at its true height regardless — what keeps the scroll height
 *    honest, `scrollToRegion` exact, and the normalized overlays resolving against the same
 *    box on a page whose canvas is not currently there.
 * Testing the first alone passes just as happily with a book that collapses to nothing.
 *
 * The last two cases are what the window then took *away* from the rest of the component, and
 * had to be given back: a page's text-vs-scanned classification, which used to settle at load
 * because every page mounted at load, and the fact that a scroll is answerable at all.
 */

// ── react-pdf, stubbed ─────────────────────────────────────────────────────────
// jsdom has no canvas, and the document under test is the layout rather than the raster.
const PAGE_COUNT = 84
const PDF_W = 596
const PDF_H = 842
/** Comfortably over the component's `MIN_TEXT_ITEMS` floor for "this page has real text". */
const TEXT_ITEMS = 120

vi.mock('react-pdf', async () => {
  const { use } = await import('react')
  /** A page load that has not come back — what a page the book has never drawn waits on. */
  const pageLoad = new Promise<never>(() => {})
  return {
    pdfjs: { GlobalWorkerOptions: {} },
    Document: ({
      onLoadSuccess,
      children,
      suspense,
    }: {
      onLoadSuccess: (pdf: unknown) => void
      children: React.ReactNode
      suspense?: boolean
    }) => {
      documentSuspense = suspense
      loadDocument = () => onLoadSuccess({ numPages: PAGE_COUNT, getPage })
      return <div>{children}</div>
    },
    // react-pdf 11's default: a page loads through Suspense unless it, or the document it inherits
    // the setting from, says `suspense={false}`.
    Page: ({
      pageIndex,
      suspense,
      width,
      devicePixelRatio,
    }: {
      pageIndex: number
      suspense?: boolean
      width?: number
      devicePixelRatio?: number
    }) => {
      if ((suspense ?? documentSuspense) !== false) use(pageLoad)
      return (
        <div data-testid={`pdf-page-${pageIndex}`} data-width={width} data-dpr={devicePixelRatio}>
          Text on page {pageIndex}
          {textLayerLines && (
            <div className="textLayer">
              {textLayerLines.map((line) => (
                <span key={line}>{line}</span>
              ))}
            </div>
          )}
        </div>
      )
    },
  }
})

// jsdom lays nothing out, so a selection's region is supplied rather than measured, by the tests
// that set one.
const selectionRegion = vi.hoisted(() => ({ current: null as Region | null }))
vi.mock('../../lib/promptBook/geometry', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../lib/promptBook/geometry')>()
  return {
    ...actual,
    rangeToRegion: (...args: Parameters<typeof actual.rangeToRegion>) =>
      selectionRegion.current ?? actual.rangeToRegion(...args),
  }
})

let loadDocument: (() => void) | null = null
/** The `suspense` the component handed `<Document>`, which every `<Page>` inherits. */
let documentSuspense: boolean | undefined
/** Page *indices* the fake document has no selectable text on — i.e. scans. */
let scannedPages = new Set<number>()
/** The spans each mounted page's text layer holds; null draws no text layer. */
let textLayerLines: string[] | null = null

type FakePage = {
  getViewport: () => { width: number; height: number }
  getTextContent: () => Promise<{ items: unknown[] }>
}
/** Swapped by the failure test; every other test measures every page happily. */
let getPage: (n: number) => Promise<FakePage>

// ── Observers ──────────────────────────────────────────────────────────────────
/** Every render-window observer built by a render, newest last. */
const windows: { root: Element | null; rootMargin: string; targets: Set<Element> }[] = []

class FakeIntersectionObserver {
  root: Element | null
  rootMargin: string
  targets = new Set<Element>()
  /** Call counts, because re-registering a target React never detached is the bug below. */
  observeCalls = 0
  unobserveCalls = 0
  constructor(
    private cb: (entries: { target: Element; isIntersecting: boolean }[]) => void,
    options?: { root?: Element | null; rootMargin?: string },
  ) {
    this.root = options?.root ?? null
    this.rootMargin = options?.rootMargin ?? '0px'
    windows.push(this)
  }
  observe(el: Element) {
    this.observeCalls += 1
    this.targets.add(el)
  }
  unobserve(el: Element) {
    this.unobserveCalls += 1
    this.targets.delete(el)
  }
  disconnect() {
    this.targets.clear()
  }
  /** Report a set of page indices as inside the window and the rest as outside. */
  report(inside: number[]) {
    const wanted = new Set(inside)
    this.cb(
      [...this.targets].map((target) => ({
        target,
        isIntersecting: wanted.has(Number((target as HTMLElement).dataset.pageIndex)),
      })),
    )
  }
}

const CONTAINER_WIDTH = 1200
/** Mirrors the component: width less both paper gutters and the sheet padding. */
const PAGE_WIDTH = CONTAINER_WIDTH - 56 - 200 - 48
const SHEET_HEIGHT = Math.floor(PAGE_WIDTH * (PDF_H / PDF_W))

/** The document the fixture describes: every page A4, and text-bearing unless `scannedPages` says. */
const wholeBook = async (n: number): Promise<FakePage> => ({
  getViewport: () => ({ width: PDF_W, height: PDF_H }),
  // pdf.js numbers pages from 1; every index in this file is 0-based, as the component's are.
  getTextContent: async () => ({ items: new Array(scannedPages.has(n - 1) ? 1 : TEXT_ITEMS).fill(null) }),
})

beforeEach(() => {
  window.sessionStorage.clear()
  resetPromptBookZoomStore()
  windows.length = 0
  loadDocument = null
  scannedPages = new Set()
  textLayerLines = null
  getPage = wholeBook
  vi.stubGlobal('IntersectionObserver', FakeIntersectionObserver)
  // jsdom lays nothing out, so the width the sheets are sized from has to be supplied.
  vi.stubGlobal(
    'ResizeObserver',
    class {
      constructor(private cb: () => void) {}
      observe() {
        this.cb()
      }
      disconnect() {}
    },
  )
  Object.defineProperty(HTMLElement.prototype, 'clientWidth', {
    configurable: true,
    value: CONTAINER_WIDTH,
  })
})

const anchors: CueAnchorDto[] = [
  { cueId: 1, entryId: 101, label: 'Q1', region: [{ page: 2, x: 0.1, y: 0.4, w: 0.6, h: 0.02 }] },
]

type ViewerProps = ComponentProps<typeof import('./ScriptViewer').ScriptViewer>

const noop = () => {}
const baseProps: ViewerProps = {
  fileUrl: '/script.pdf',
  anchors,
  annotations: [],
  statusOf: () => 'done',
  cueLabels: new Map([[101, 'Q1']]),
  cueNotes: new Map<number, string>(),
  onRenoteCue: noop,
  warningEntryIds: new Set<number>(),
  locked: true,
  tool: 'move',
  placingEntryId: null,
  onMoveAnchor: noop,
  onPlaceAnchor: noop,
  onAnchorRequest: noop,
  onCreateAnnotation: noop,
  onAnnotationClick: noop,
  onDocumentError: noop,
  onPagesReady: noop,
}

async function renderViewer(overrides: Partial<ViewerProps> = {}, { strict = false } = {}) {
  const { ScriptViewer } = await import('./ScriptViewer')
  const props = { ...baseProps, ...overrides }
  const view = render(<ScriptViewer {...props} />, strict ? { wrapper: StrictMode } : undefined)
  // The document's page dimensions are read asynchronously; the sheets appear with them.
  await act(async () => {
    loadDocument?.()
  })
  const observer = windows.at(-1) as FakeIntersectionObserver | undefined
  const sheets = () => [...view.container.querySelectorAll<HTMLElement>('[data-page-index]')]
  const mounted = () =>
    [...view.container.querySelectorAll('[data-testid^="pdf-page-"]')].map((el) =>
      Number(el.getAttribute('data-testid')!.replace('pdf-page-', '')),
    )
  // Re-render through a prop the component actually uses, so the memo does not swallow it.
  // Internal state (`setDragOverride` at frame rate through a drag) re-renders it the same way.
  const rerender = async () => {
    await act(async () => {
      view.rerender(<ScriptViewer {...props} tool="note" />)
    })
  }
  return { view, observer: observer!, sheets, mounted, rerender }
}

describe('ScriptViewer render window', () => {
  it('lays out every sheet at its true height, with no page mounted until the window reports', async () => {
    const { sheets, mounted } = await renderViewer()

    expect(sheets()).toHaveLength(PAGE_COUNT)
    for (const sheet of sheets()) {
      expect(sheet.style.width).toBe(`${PAGE_WIDTH}px`)
      // The sheet's own height, not the canvas's — it holds while the page is unmounted.
      expect(sheet.style.height).toBe(`${SHEET_HEIGHT}px`)
    }
    expect(mounted()).toEqual([])
  })

  it('watches every sheet from the scroller, with a buffer beyond it', async () => {
    const { observer, sheets } = await renderViewer()

    expect(observer.targets.size).toBe(PAGE_COUNT)
    expect(observer.root).toBe(sheets()[0].closest('.overflow-auto'))
    // A page is drawn before it is scrolled to, or a flick lands on a blank sheet.
    expect(observer.rootMargin).toBe('100% 0px')
  })

  it('mounts only the reported pages, and drops them again when they leave', async () => {
    const { observer, mounted, sheets } = await renderViewer()

    await act(async () => observer.report([0, 1, 2]))
    expect(mounted().sort((a, b) => a - b)).toEqual([0, 1, 2])
    // The sheets themselves never went anywhere.
    expect(sheets()).toHaveLength(PAGE_COUNT)

    await act(async () => observer.report([40, 41]))
    expect(mounted().sort((a, b) => a - b)).toEqual([40, 41])
  })

  it('a strip drag lands far down the book at once, mounting none of the pages between', async () => {
    const { createRef } = await import('react')
    const ref = createRef<import('./ScriptViewer').ScriptViewerHandle>()
    const { sheets, mounted } = await renderViewer({ ref } as Partial<ViewerProps>)
    const scroller = sheets()[0].closest<HTMLElement>('.overflow-auto')!
    const scrollTo = vi.fn()
    scroller.scrollTo = scrollTo as unknown as typeof scroller.scrollTo
    Object.defineProperty(scroller, 'clientHeight', { configurable: true, value: 800 })
    Object.defineProperty(sheets()[70], 'offsetTop', { configurable: true, value: 70_000 })
    Object.defineProperty(sheets()[70], 'clientHeight', { configurable: true, value: 1000 })

    act(() => ref.current!.centreOnPlace({ page: 70, y: 0.5 }, true))
    expect(scrollTo).toHaveBeenCalledExactlyOnceWith({ top: 70_000 + 500 - 400, behavior: 'instant' })
    expect(mounted()).toEqual([])
  })

  it('never hands a page that mounts for the first time to the route\'s Suspense boundary', async () => {
    // The reported bug: scroll well away, click a cue far ahead, and the book is back at page one.
    // react-pdf 11 loads a page through Suspense by default, and the nearest boundary above this
    // pane is `Layout`'s, around the whole route — so a page the book had never drawn (every page a
    // far jump lands among) could swap the route for its fallback. That hides the scroller with
    // `display: none`, and it comes back at the top.
    const { ScriptViewer } = await import('./ScriptViewer')
    const view = render(
      <Suspense fallback={<div data-testid="route-fallback" />}>
        <ScriptViewer {...baseProps} />
      </Suspense>,
    )
    await act(async () => {
      loadDocument?.()
    })
    const observer = windows.at(-1) as FakeIntersectionObserver

    await act(async () => observer.report([80, 81]))

    expect(view.queryByTestId('route-fallback')).toBeNull()
    expect(view.getByTestId('pdf-page-80')).toBeTruthy()
    expect(view.getByTestId('pdf-page-81')).toBeTruthy()
  })

  it('re-registers nothing with the observer when the component merely re-renders', async () => {
    // An inline ref callback in the render loop gets a fresh identity every render, and React
    // answers that by detaching and re-attaching the ref on the *same* node — so an
    // observe/unobserve pair in its body runs once per sheet per render. `setDragOverride`
    // re-renders this component at frame rate through an anchor nudge, which would make that
    // ~84 observer round-trips a frame for no change in what is on screen. The sheets stay put
    // across a re-render, so the correct number of new registrations is zero.
    const { observer, rerender, sheets } = await renderViewer()
    await act(async () => observer.report([0, 1, 2]))

    const before = { observe: observer.observeCalls, unobserve: observer.unobserveCalls }
    await rerender()
    await rerender()

    expect(observer.observeCalls).toBe(before.observe)
    expect(observer.unobserveCalls).toBe(before.unobserve)
    // …and the sheets really are still there and still watched, so this isn't passing by
    // having stopped tracking them.
    expect(sheets()).toHaveLength(PAGE_COUNT)
    expect(observer.targets.size).toBe(PAGE_COUNT)
  })

  it('reports a page that will not measure, rather than showing an empty book', async () => {
    // The measuring walk is all-or-nothing, so one unreadable page object leaves `pageRatios`
    // empty and the pane blank — where the whole-book render this replaced would still have
    // drawn the other eighty-three. It has to reach `onDocumentError`, which is what puts the
    // Retry card on screen.
    const onDocumentError = vi.fn()
    const onPagesReady = vi.fn()
    getPage = async (n: number) => {
      if (n === 43) throw new Error('corrupt page object')
      return wholeBook(n)
    }
    const { sheets } = await renderViewer({ onDocumentError, onPagesReady })

    expect(onDocumentError).toHaveBeenCalledTimes(1)
    expect(sheets()).toHaveLength(0)
    // …and with no sheets, nothing has anywhere to scroll to: the readiness signal below must
    // not fire off the back of a book that failed to lay out.
    expect(onPagesReady).not.toHaveBeenCalled()
  })

  it('draws a page’s cue markers whether or not its canvas is mounted', async () => {
    // The overlays are normalized against the sheet, so an anchor on an unrendered page still
    // has somewhere correct to sit — which is what makes the marker rail continuous.
    const { view, observer } = await renderViewer()

    await act(async () => observer.report([0]))
    expect(view.queryByTestId('pdf-page-2')).toBeNull()
    expect(view.getByText('Q1')).toBeVisible()
  })

  it('classifies every page at load, so a scanned page answers a gesture before it is windowed', async () => {
    // `<Page>`'s `onGetTextSuccess` only fires for a page inside the window, so left to it a page's
    // text-vs-scanned classification settles when you *scroll* to it rather than at load. An
    // unclassified page defaults to "has text", and on a **scanned** page that default waits for a
    // text selection that can never come: the click is swallowed, taking both of the scanned-page
    // fallbacks with it — placing an armed cue, and dragging a note/cut box.
    scannedPages = new Set([3])
    const onPlaceAnchor = vi.fn()
    const { sheets, mounted } = await renderViewer({
      locked: false,
      placingEntryId: 101,
      onPlaceAnchor,
    })

    // Nothing has ever been reported inside the window, so no `<Page>` has classified anything —
    // which is the whole point: the answer has to come from the document itself.
    expect(mounted()).toEqual([])
    await waitFor(() => expect(sheets()[3].className).toContain('cursor-crosshair'))

    fireEvent.pointerDown(sheets()[3], { clientX: 100, clientY: 200 })
    expect(onPlaceAnchor).toHaveBeenCalledTimes(1)

    // …and a text page still waits for the press's release (a selection, or a line between two
    // lines) rather than dropping a line on it at once, which flipping the default would have bought.
    expect(sheets()[4].className).not.toContain('cursor-crosshair')
    fireEvent.pointerDown(sheets()[4], { clientX: 100, clientY: 200 })
    expect(onPlaceAnchor).toHaveBeenCalledTimes(1)
  })

  it('classifies under StrictMode too, whose remount latches the mounted flag off', async () => {
    // The walk stops when the component has gone away, and "has it gone away" was a ref written
    // only by the unmount cleanup — so StrictMode's mount/teardown/remount left it `false` for the
    // whole life of the component on screen and the walk gave up after its first page. Caught on
    // the desk, against the real 84-page book, and invisible to a plain `render()`: this same case
    // passes without the fix if it is not wrapped. (It also silently disabled the `onDocumentError`
    // report that the failed-measure test above covers.)
    scannedPages = new Set([3, 71])
    const { sheets } = await renderViewer({ locked: false, placingEntryId: 101 }, { strict: true })

    // Both, and the far one is what bites: a walk that gives up part-way still classifies the
    // pages it reached before it did.
    await waitFor(() => expect(sheets()[71].className).toContain('cursor-crosshair'))
    expect(sheets()[3].className).toContain('cursor-crosshair')
    expect(sheets()[40].className).not.toContain('cursor-crosshair')
  })

  it('says once, when its sheets exist, that a scroll can be honoured', async () => {
    // Opening the book mid-show, the playhead is known long before the PDF is, so the effect that
    // jumps to the live cue fires into an empty pane and nothing re-runs it. Hence this signal —
    // and hence *once*: a jump that repeated on every book refetch is exactly the viewport yank
    // that `scrollToCue`'s stable identity exists to prevent.
    const onPagesReady = vi.fn()
    const { observer, rerender } = await renderViewer({ onPagesReady })

    expect(onPagesReady).toHaveBeenCalledTimes(1)

    await act(async () => observer.report([0, 1, 2]))
    await rerender()
    expect(onPagesReady).toHaveBeenCalledTimes(1)
  })

  it("draws a scenery glyph beside a cue that moves something, and its tap opens the cue's card — locked or not", async () => {
    const onOpenCueCard = vi.fn()
    const sceneryByEntry = new Map([[101, 'House tabs → closed · 4 s\nMoon → in']])
    const { view } = await renderViewer({ sceneryByEntry, onOpenCueCard })
    const glyph = view.container.querySelector<HTMLElement>('[data-scenery-glyph="1"]')!
    expect(glyph).not.toBeNull()
    // Hovering it lists the changes, as the cue's card does.
    expect(glyph.title).toBe('Scenery on GO:\nHouse tabs → closed · 4 s\nMoon → in')
    // Locked, the marker is click-through; the glyph still takes its own press.
    expect(glyph.className).toContain('pointer-events-auto')
    fireEvent.click(glyph)
    expect(onOpenCueCard).toHaveBeenCalledWith(101)
  })

  it('unlocked, the glyph never starts the marker\'s drag', async () => {
    const capture = vi.fn()
    Object.defineProperty(HTMLElement.prototype, 'setPointerCapture', { configurable: true, value: capture })
    const onOpenCueCard = vi.fn()
    const { view } = await renderViewer({ locked: false, sceneryByEntry: new Map([[101, 'Moon → in']]), onOpenCueCard })
    const glyph = view.container.querySelector<HTMLElement>('[data-scenery-glyph="1"]')!
    fireEvent.pointerDown(glyph, { pointerId: 1 })
    expect(capture).not.toHaveBeenCalled()
    fireEvent.click(glyph)
    expect(onOpenCueCard).toHaveBeenCalledWith(101)
    // The chip beside it still is the drag handle.
    fireEvent.pointerDown(view.getByText('Q1'), { pointerId: 1 })
    expect(capture).toHaveBeenCalled()
  })

  it('counts a sequence on its head\'s chip, and a tap opens the head\'s card', async () => {
    const onOpenCueCard = vi.fn()
    const followTails = new Map([[101, { entryIds: [102], summary: 'Q2 · +3.0s' }]])
    const { view } = await renderViewer({ followTails, onOpenCueCard })
    const count = view.container.querySelector<HTMLElement>('[data-follow-count="1"]')!
    expect(count).toHaveTextContent('+1')
    expect(count.title).toBe('Follows on:\nQ2 · +3.0s')
    expect(count).toHaveAccessibleName('1 cue follows Q1: Q2 · +3.0s — open its card')
    expect(count.className).toContain('pointer-events-auto')
    fireEvent.click(count)
    expect(onOpenCueCard).toHaveBeenCalledWith(101)
  })

  it('lets a press through the marker\'s buttons to the page while a drawing tool is armed', async () => {
    const { view } = await renderViewer({
      tool: 'note',
      followTails: new Map([[101, { entryIds: [102], summary: 'Q2 · +3.0s' }]]),
      sceneryByEntry: new Map([[101, 'Moon → in']]),
    })
    for (const selector of ['[data-follow-count="1"]', '[data-scenery-glyph="1"]']) {
      expect(view.container.querySelector(selector)!.className).toContain('pointer-events-none')
    }
  })

  it('draws no glyph for a cue that moves nothing', async () => {
    const { view } = await renderViewer({ sceneryByEntry: new Map(), onOpenCueCard: vi.fn() })
    expect(view.container.querySelector('[data-scenery-glyph]')).toBeNull()
    expect(view.getByText('Q1')).toBeVisible()
  })
})

describe('ScriptViewer while the operator selects', () => {
  let rangeRect: PropertyDescriptor | undefined
  beforeEach(() => {
    window.getSelection()?.removeAllRanges()
    selectionRegion.current = [{ page: 1, x: 0.1, y: 0.2, w: 0.5, h: 0.02 }]
    rangeRect = Object.getOwnPropertyDescriptor(Range.prototype, 'getBoundingClientRect')
    Object.defineProperty(Range.prototype, 'getBoundingClientRect', {
      configurable: true,
      value: () => ({ left: 100, top: 200, width: 50, height: 10, right: 150, bottom: 210, x: 100, y: 200 }),
    })
  })
  afterEach(() => {
    selectionRegion.current = null
    window.getSelection()?.removeAllRanges()
    if (rangeRect) Object.defineProperty(Range.prototype, 'getBoundingClientRect', rangeRect)
    else delete (Range.prototype as { getBoundingClientRect?: unknown }).getBoundingClientRect
  })

  /**
   * Select the text mounted pages draw, from the start of one to the end of another, as a drag
   * across them would, and let the document say so.
   */
  async function selectOnPage(view: ReturnType<typeof render>, page: number, toPage = page) {
    const range = document.createRange()
    range.setStartBefore(view.getByTestId(`pdf-page-${page}`).firstChild!)
    range.setEndAfter(view.getByTestId(`pdf-page-${toPage}`).lastChild!)
    await act(async () => {
      const selection = window.getSelection()!
      selection.removeAllRanges()
      selection.addRange(range)
      document.dispatchEvent(new Event('selectionchange'))
    })
  }

  async function dropSelection() {
    await act(async () => {
      window.getSelection()!.removeAllRanges()
      document.dispatchEvent(new Event('selectionchange'))
    })
  }

  it('keeps a page holding the selection mounted outside the render window, and lets it go once the selection is dropped', async () => {
    const { view, observer, mounted } = await renderViewer()
    await act(async () => observer.report([0, 1, 2]))
    await selectOnPage(view, 1)

    await act(async () => observer.report([40, 41]))
    expect(mounted().sort((a, b) => a - b)).toEqual([1, 40, 41])
    expect(window.getSelection()!.toString()).toBe('Text on page 1')

    await dropSelection()
    expect(mounted().sort((a, b) => a - b)).toEqual([40, 41])
  })

  it('keeps only the pages a selection starts and ends on mounted outside the render window', async () => {
    const { view, observer, mounted } = await renderViewer()
    const span = Array.from({ length: 40 }, (_, i) => i + 1)
    await act(async () => observer.report(span))
    await selectOnPage(view, 1, 40)

    await act(async () => observer.report([60, 61]))
    expect(mounted().sort((a, b) => a - b)).toEqual([1, 40, 60, 61])
  })

  it('holds a selection whose drag came up outside the pane, until it is dropped', async () => {
    const onHoldChange = vi.fn()
    const { view, observer, sheets } = await renderViewer({ locked: false, onHoldChange })
    await act(async () => observer.report([0, 1, 2]))

    fireEvent.pointerDown(sheets()[1])
    await selectOnPage(view, 1)
    fireEvent.pointerUp(window)
    expect(onHoldChange.mock.calls).toEqual([[true]])

    await dropSelection()
    expect(onHoldChange.mock.calls).toEqual([[true], [false]])
  })

  it('holds from a pointer down until the selection it made is used', async () => {
    const onHoldChange = vi.fn()
    const onCreateAnnotation = vi.fn()
    const { view, observer, sheets } = await renderViewer({ locked: false, onHoldChange, onCreateAnnotation })
    await act(async () => observer.report([0, 1, 2]))
    expect(onHoldChange).not.toHaveBeenCalled()

    fireEvent.pointerDown(sheets()[1])
    expect(onHoldChange.mock.calls).toEqual([[true]])

    // The release opens the toolbar on the selection, and the hold passes to it without lapsing.
    await selectOnPage(view, 1)
    fireEvent.pointerUp(sheets()[1])
    expect(view.getByRole('toolbar')).toBeVisible()
    expect(onHoldChange.mock.calls).toEqual([[true]])

    // The toolbar is portalled out of the script, so a press on it is no pointer in the script.
    fireEvent.pointerDown(view.getByRole('button', { name: /Mark cut/ }))
    fireEvent.click(view.getByRole('button', { name: /Mark cut/ }))
    expect(onCreateAnnotation).toHaveBeenCalledWith('STRIKETHROUGH', expect.any(Array))
    expect(onHoldChange.mock.calls).toEqual([[true], [false]])
  })

  it('ends the hold when the selection is dropped, and when a press ends outside the pane', async () => {
    const onHoldChange = vi.fn()
    const { view, observer, sheets } = await renderViewer({ locked: false, onHoldChange })
    await act(async () => observer.report([0, 1, 2]))

    fireEvent.pointerDown(sheets()[1])
    await selectOnPage(view, 1)
    fireEvent.pointerUp(sheets()[1])
    await dropSelection()
    expect(onHoldChange.mock.calls).toEqual([[true], [false]])

    // A drag that leaves the pane comes up somewhere else.
    fireEvent.pointerDown(sheets()[2])
    fireEvent.pointerUp(window)
    expect(onHoldChange.mock.calls).toEqual([[true], [false], [true], [false]])
  })

  it('drops a hold when it unmounts mid-gesture', async () => {
    const onHoldChange = vi.fn()
    const { view, sheets } = await renderViewer({ locked: false, onHoldChange })
    fireEvent.pointerDown(sheets()[0])
    view.unmount()
    expect(onHoldChange.mock.calls).toEqual([[true], [false, true]])
  })

  it('with a cue armed, a selection anchors it at once: no toolbar, no picker (D12)', async () => {
    const onPlaceAnchor = vi.fn()
    const onAnchorRequest = vi.fn()
    const { view, observer, sheets } = await renderViewer({ locked: false, placingEntryId: 101, onPlaceAnchor, onAnchorRequest })
    await act(async () => observer.report([0, 1, 2]))

    fireEvent.pointerDown(sheets()[1], { clientX: 100, clientY: 200 })
    await selectOnPage(view, 1)
    fireEvent.pointerUp(sheets()[1], { clientX: 400, clientY: 260 })

    expect(onPlaceAnchor).toHaveBeenCalledWith(selectionRegion.current)
    expect(onAnchorRequest).not.toHaveBeenCalled()
    expect(view.queryByRole('toolbar')).toBeNull()
    expect(window.getSelection()!.isCollapsed).toBe(true)
  })

  it('with a cue armed, a double-click anchors it to the word and leaves no line', async () => {
    const onPlaceAnchor = vi.fn()
    const { view, observer, sheets } = await renderViewer({ locked: false, placingEntryId: 101, onPlaceAnchor })
    await act(async () => observer.report([0, 1, 2]))
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      fireEvent.pointerDown(sheets()[1], { clientX: 100, clientY: 200, detail: 1 })
      fireEvent.pointerUp(sheets()[1], { clientX: 100, clientY: 200, detail: 1 })
      // The second press selects the word under it, as the browser's double-click does.
      fireEvent.pointerDown(sheets()[1], { clientX: 100, clientY: 200, detail: 2 })
      await selectOnPage(view, 1)
      fireEvent.pointerUp(sheets()[1], { clientX: 100, clientY: 200, detail: 2 })
      fireEvent.dblClick(sheets()[1])
      act(() => vi.advanceTimersByTime(1000))
    } finally {
      vi.useRealTimers()
    }

    expect(onPlaceAnchor).toHaveBeenCalledTimes(1)
    expect(onPlaceAnchor).toHaveBeenCalledWith(selectionRegion.current)
  })

  it('locked, holds nothing and opens no toolbar', async () => {
    const onHoldChange = vi.fn()
    const { view, observer, sheets } = await renderViewer({ locked: true, onHoldChange })
    await act(async () => observer.report([0, 1, 2]))

    fireEvent.pointerDown(sheets()[1])
    await selectOnPage(view, 1)
    fireEvent.pointerUp(sheets()[1])

    expect(onHoldChange).not.toHaveBeenCalled()
    expect(view.queryByRole('toolbar')).toBeNull()
  })

  it('unlocked, the selection toolbar bookmarks the words selected, at where they start (D3)', async () => {
    const onBookmarkRequest = vi.fn()
    const { view, observer, sheets } = await renderViewer({ locked: false, onBookmarkRequest })
    await act(async () => observer.report([0, 1, 2]))

    fireEvent.pointerDown(sheets()[1])
    await selectOnPage(view, 1)
    fireEvent.pointerUp(sheets()[1])
    fireEvent.click(view.getByRole('button', { name: /Bookmark/ }))

    expect(onBookmarkRequest).toHaveBeenCalledWith({ page: 1, y: 0.2 }, 'Text on page 1')
    expect(view.queryByRole('toolbar')).toBeNull()
  })

  it('offers no Bookmark where bookmarks cannot be placed', async () => {
    const { view, observer, sheets } = await renderViewer({ locked: false })
    await act(async () => observer.report([0, 1, 2]))
    fireEvent.pointerDown(sheets()[1])
    await selectOnPage(view, 1)
    fireEvent.pointerUp(sheets()[1])
    expect(view.getByRole('toolbar')).toBeTruthy()
    expect(view.queryByRole('button', { name: /Bookmark/ })).toBeNull()
  })
})

describe('ScriptViewer · bookmarks (D3)', () => {
  const bookmarks: BookmarkDto[] = [
    { id: 7, kind: 'SCENE', title: 'The Kitchen', label: 'I.2', page: 3, y: 0.25 },
    { id: 8, kind: 'NUMBER', title: 'Salt and Tallow', label: null, page: 3, y: 0.6 },
  ]
  function sized(sheet: HTMLElement) {
    Object.defineProperty(sheet, 'getBoundingClientRect', {
      configurable: true,
      value: () => ({ left: 0, top: 0, width: 800, height: 1000, right: 800, bottom: 1000, x: 0, y: 0 }),
    })
    Object.defineProperty(sheet, 'clientHeight', { configurable: true, value: 1000 })
    return sheet
  }
  beforeEach(() => {
    Object.defineProperty(HTMLElement.prototype, 'setPointerCapture', { configurable: true, value: vi.fn() })
  })

  it('flags each bookmark on its sheet, label first, whether or not its page is drawn', async () => {
    const { view, sheets } = await renderViewer({ bookmarks })
    const flags = sheets()[3].querySelectorAll<HTMLElement>('[data-bookmark-flag]')
    expect([...flags].map((f) => f.textContent)).toEqual(['I.2', 'Salt and Tallow'])
    expect(flags[0].style.top).toBe('25%')
    expect(view.container.querySelectorAll('[data-bookmark-flag]')).toHaveLength(2)
  })

  it('locked, a flag is neither opened nor dragged', async () => {
    const onOpenBookmark = vi.fn()
    const onMoveBookmark = vi.fn()
    const { view, sheets } = await renderViewer({ bookmarks, locked: true, onOpenBookmark, onMoveBookmark })
    sized(sheets()[3])
    const flag = view.container.querySelector<HTMLElement>('[data-bookmark-flag="7"]')!
    fireEvent.pointerDown(flag, { pointerId: 1, clientY: 250 })
    fireEvent.pointerMove(flag, { pointerId: 1, clientY: 400 })
    fireEvent.pointerUp(flag, { pointerId: 1, clientY: 400 })
    expect(onOpenBookmark).not.toHaveBeenCalled()
    expect(onMoveBookmark).not.toHaveBeenCalled()
  })

  it('unlocked, a click opens the flag and a drag moves it down its page', async () => {
    const onOpenBookmark = vi.fn()
    const onMoveBookmark = vi.fn()
    const { view, sheets } = await renderViewer({ bookmarks, locked: false, onOpenBookmark, onMoveBookmark })
    sized(sheets()[3])
    const flag = () => view.container.querySelector<HTMLElement>('[data-bookmark-flag="7"]')!

    fireEvent.pointerDown(flag(), { pointerId: 1, clientY: 250 })
    fireEvent.pointerUp(flag(), { pointerId: 1, clientY: 251 })
    expect(onOpenBookmark).toHaveBeenCalledWith(bookmarks[0])
    expect(onMoveBookmark).not.toHaveBeenCalled()

    fireEvent.pointerDown(flag(), { pointerId: 1, clientY: 250 })
    fireEvent.pointerMove(flag(), { pointerId: 1, clientY: 400 })
    fireEvent.pointerUp(flag(), { pointerId: 1, clientY: 400 })
    expect(onMoveBookmark).toHaveBeenCalledWith(bookmarks[0], expect.closeTo(0.4, 9))
    expect(onOpenBookmark).toHaveBeenCalledTimes(1)
  })

  it('the Bookmark tool asks for a bookmark where a page is clicked, scanned or not', async () => {
    const onBookmarkRequest = vi.fn()
    scannedPages = new Set([4])
    const { sheets } = await renderViewer({ locked: false, tool: 'bookmark', onBookmarkRequest })
    fireEvent.pointerDown(sized(sheets()[4]), { clientX: 100, clientY: 300 })
    fireEvent.pointerDown(sized(sheets()[2]), { clientX: 100, clientY: 700 })
    expect(onBookmarkRequest.mock.calls).toEqual([
      [{ page: 4, y: 0.3 }, ''],
      [{ page: 2, y: 0.7 }, ''],
    ])
  })

  it('locked, the Bookmark tool asks for nothing', async () => {
    const onBookmarkRequest = vi.fn()
    const { sheets } = await renderViewer({ locked: true, tool: 'bookmark', onBookmarkRequest })
    fireEvent.pointerDown(sized(sheets()[2]), { clientX: 100, clientY: 700 })
    expect(onBookmarkRequest).not.toHaveBeenCalled()
  })
})

describe('ScriptViewer · a line anchor (D12)', () => {
  /** jsdom lays nothing out: give a sheet a box, so a click has a height on it. */
  function sized(sheet: HTMLElement) {
    Object.defineProperty(sheet, 'getBoundingClientRect', {
      configurable: true,
      value: () => ({ left: 0, top: 0, width: 800, height: 1000, right: 800, bottom: 1000, x: 0, y: 0 }),
    })
    return sheet
  }

  afterEach(() => {
    vi.useRealTimers()
  })

  it('with a cue armed, a click without a drag leaves a line where it was clicked, across the text column, once no second press follows', async () => {
    const onPlaceAnchor = vi.fn()
    const { observer, sheets } = await renderViewer({ locked: false, placingEntryId: 101, onPlaceAnchor })
    await act(async () => observer.report([0, 1, 2]))
    const sheet = sized(sheets()[1])
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })

    fireEvent.pointerDown(sheet, { clientX: 100, clientY: 300 })
    fireEvent.pointerUp(sheet, { clientX: 101, clientY: 301 })
    act(() => vi.advanceTimersByTime(250))
    expect(onPlaceAnchor).not.toHaveBeenCalled()
    act(() => vi.advanceTimersByTime(100))

    // The fake page draws no text layer, so there is no gap to snap to: the line is the click's.
    expect(onPlaceAnchor).toHaveBeenCalledWith([{ page: 1, x: 0.04, y: 0.3, w: 0.92, h: 0 }])
  })

  it('snaps the line to the gap between the two text-layer lines nearest the click', async () => {
    textLayerLines = ['BERNARDO: Who’s there?', 'FRANCISCO: Nay, answer me.']
    const onPlaceAnchor = vi.fn()
    const { observer, sheets } = await renderViewer({ locked: false, placingEntryId: 101, onPlaceAnchor })
    await act(async () => observer.report([0, 1, 2]))
    const sheet = sized(sheets()[1])
    // On a sheet 1000px tall: one line at 280–300px, the next at 340–360px.
    sheet.querySelectorAll('.textLayer span').forEach((span, i) => {
      const top = 280 + i * 60
      Object.defineProperty(span, 'getBoundingClientRect', {
        configurable: true,
        value: () => ({ left: 40, right: 700, width: 660, top, bottom: top + 20, height: 20, x: 40, y: top }),
      })
    })
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })

    fireEvent.pointerDown(sheet, { clientX: 100, clientY: 305 })
    fireEvent.pointerUp(sheet, { clientX: 100, clientY: 305 })
    act(() => vi.advanceTimersByTime(300))

    expect(onPlaceAnchor).toHaveBeenCalledWith([{ page: 1, x: 0.04, y: expect.closeTo(0.32, 9), w: 0.92, h: 0 }])
  })

  it('moves a line by its margin marker, keeping it a line', async () => {
    const line: CueAnchorDto = { cueId: 1, entryId: 101, label: 'Q1', region: [{ page: 2, x: 0.1, y: 0.4, w: 0.8, h: 0 }] }
    Object.defineProperty(HTMLElement.prototype, 'setPointerCapture', { configurable: true, value: vi.fn() })
    const onMoveAnchor = vi.fn()
    const { view, sheets } = await renderViewer({ anchors: [line], locked: false, tool: 'move', onMoveAnchor })
    Object.defineProperty(sheets()[2], 'clientHeight', { configurable: true, value: 1000 })
    const marker = view.container.querySelector<HTMLElement>('[data-anchor-entry="101"]')!

    fireEvent.pointerDown(marker, { pointerId: 1, clientX: 20, clientY: 400 })
    fireEvent.pointerMove(marker, { pointerId: 1, clientX: 20, clientY: 500 })
    fireEvent.pointerUp(marker, { pointerId: 1, clientX: 20, clientY: 500 })

    expect(onMoveAnchor).toHaveBeenCalledTimes(1)
    const [entryId, region, original] = onMoveAnchor.mock.calls[0]
    expect(entryId).toBe(101)
    expect(region).toEqual([{ page: 2, x: 0.1, y: expect.closeTo(0.5, 9), w: 0.8, h: 0 }])
    expect(original).toEqual(line.region)
  })

  it('drops a waiting line when placing is disarmed', async () => {
    const onPlaceAnchor = vi.fn()
    const { view, observer, sheets } = await renderViewer({ locked: false, placingEntryId: 101, onPlaceAnchor })
    await act(async () => observer.report([0, 1, 2]))
    const sheet = sized(sheets()[1])
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })

    fireEvent.pointerDown(sheet, { clientX: 100, clientY: 300 })
    fireEvent.pointerUp(sheet, { clientX: 100, clientY: 300 })
    const { ScriptViewer } = await import('./ScriptViewer')
    view.rerender(<ScriptViewer {...baseProps} locked={false} placingEntryId={null} onPlaceAnchor={onPlaceAnchor} />)
    act(() => vi.advanceTimersByTime(1000))
    expect(onPlaceAnchor).not.toHaveBeenCalled()
  })

  it('a press that travels is no click, and leaves no line', async () => {
    const onPlaceAnchor = vi.fn()
    const { observer, sheets } = await renderViewer({ locked: false, placingEntryId: 101, onPlaceAnchor })
    await act(async () => observer.report([0, 1, 2]))
    const sheet = sized(sheets()[1])

    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    fireEvent.pointerDown(sheet, { clientX: 100, clientY: 300 })
    fireEvent.pointerUp(sheet, { clientX: 100, clientY: 340 })
    act(() => vi.advanceTimersByTime(1000))
    expect(onPlaceAnchor).not.toHaveBeenCalled()
  })

  it('on a scanned page the click is the line, at once', async () => {
    scannedPages = new Set([3])
    const onPlaceAnchor = vi.fn()
    const { sheets } = await renderViewer({ locked: false, placingEntryId: 101, onPlaceAnchor })
    await waitFor(() => expect(sheets()[3].className).toContain('cursor-crosshair'))

    fireEvent.pointerDown(sized(sheets()[3]), { clientX: 100, clientY: 450 })
    expect(onPlaceAnchor).toHaveBeenCalledWith([{ page: 3, x: 0.04, y: 0.45, w: 0.92, h: 0 }])
  })

  it('draws a line anchor as a rule, not a wash', async () => {
    const line: CueAnchorDto = { cueId: 1, entryId: 101, label: 'Q1', region: [{ page: 2, x: 0.1, y: 0.4, w: 0.8, h: 0 }] }
    const { sheets } = await renderViewer({ anchors: [line] })
    expect(sheets()[2].querySelector('[data-anchor-line]')).not.toBeNull()
  })
})

describe('ScriptViewer · find and the desk’s index (D1, D2)', () => {
  it('washes every hit on its sheet, the current one stronger, whether or not its page is drawn', async () => {
    const findHits: Region[] = [
      [{ page: 40, x: 0.1, y: 0.2, w: 0.3, h: 0.02 }],
      [
        { page: 41, x: 0.6, y: 0.9, w: 0.3, h: 0.02 },
        { page: 41, x: 0.1, y: 0.93, w: 0.2, h: 0.02 },
      ],
    ]
    const { view, sheets } = await renderViewer({ findHits, currentFindHit: 1 })
    expect(view.queryByTestId('pdf-page-40')).toBeNull()
    expect(sheets()[40].querySelectorAll('[data-find-hit="hit"]')).toHaveLength(1)
    expect(sheets()[41].querySelectorAll('[data-find-hit="current"]')).toHaveLength(2)
  })

  it('takes a page as text where either its own count or the index says so', async () => {
    // The index counts lines, so a typed page of a few lines (5) is a scan to it; pdf.js counts items.
    scannedPages = new Set([3, 7])
    const { sheets } = await renderViewer({ locked: false, placingEntryId: 101, scannedPages: new Set([5, 7]) })
    await waitFor(() => expect(sheets()[5].className).not.toContain('cursor-crosshair'))
    expect(sheets()[3].className).not.toContain('cursor-crosshair')
    expect(sheets()[7].className).toContain('cursor-crosshair')
  })

  it('reports the page being read once its sheets are laid out', async () => {
    const onTopPageChange = vi.fn()
    await renderViewer({ onTopPageChange })
    await waitFor(() => expect(onTopPageChange).toHaveBeenCalledWith(0))
  })
})

describe('ScriptViewer · zoom (hall-notes D14)', () => {
  const heightAt = (width: number) => Math.floor(width * (PDF_H / PDF_W))
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('draws every sheet at the fit width until zoomed', async () => {
    const { sheets } = await renderViewer()
    expect(sheets()[0].style.width).toBe(`${PAGE_WIDTH}px`)
  })

  it('scales the fit width by the zoom, below it at 50% and past the 1000 px cap at 300%', async () => {
    setPromptBookZoom(50)
    const { sheets } = await renderViewer()
    expect(sheets()[0].style.width).toBe(`${Math.round(PAGE_WIDTH * 0.5)}px`)
    expect(sheets()[0].style.height).toBe(`${heightAt(Math.round(PAGE_WIDTH * 0.5))}px`)

    await act(async () => setPromptBookZoom(300))
    expect(sheets()[0].style.width).toBe(`${PAGE_WIDTH * 3}px`)
    expect(sheets()[0].style.height).toBe(`${heightAt(PAGE_WIDTH * 3)}px`)
  })

  it('scrolls sideways: the pane scrolls both ways, and the column grows with the sheets', async () => {
    const { sheets } = await renderViewer()
    const scroller = sheets()[0].closest<HTMLElement>('.overflow-auto')!
    expect(scroller.style.touchAction).toBe('pan-x pan-y')
    expect(sheets()[0].parentElement!.parentElement!.className).toContain('w-max min-w-full')
  })

  it('draws at the screen’s density until a page would pass the canvas cap, then lower', async () => {
    vi.stubGlobal('devicePixelRatio', 2)
    const { observer, view } = await renderViewer()
    await act(async () => observer.report([0]))
    const page = () => view.container.querySelector<HTMLElement>('[data-testid="pdf-page-0"]')!
    expect(Number(page().dataset.dpr)).toBe(2)

    await act(async () => setPromptBookZoom(300))
    const width = PAGE_WIDTH * 3
    const dpr = Number(page().dataset.dpr)
    expect(dpr).toBeLessThan(2)
    expect(width * dpr * (width * (PDF_H / PDF_W)) * dpr).toBeCloseTo(MAX_PAGE_CANVAS_PIXELS, -3)
  })

  it('follows a pinch whose touches started on an element its first step redraws away', async () => {
    const { sheets } = await renderViewer()
    const drawn = document.createElement('span')
    sheets()[0].appendChild(drawn)
    const touches = (apart: number) => [
      { target: drawn, clientX: 400 - apart / 2, clientY: 300 },
      { target: drawn, clientX: 400 + apart / 2, clientY: 300 },
    ]
    fireEvent.touchStart(drawn, { touches: touches(100) })
    await act(async () => {
      fireEvent.touchMove(drawn, { touches: touches(150) })
    })
    expect(getPromptBookZoom()).toBe(150)

    drawn.remove()
    await act(async () => {
      fireEvent.touchMove(drawn, { touches: touches(200) })
    })
    expect(getPromptBookZoom()).toBe(200)

    fireEvent.touchEnd(drawn, { touches: [] })
    await act(async () => {
      fireEvent.touchMove(drawn, { touches: touches(300) })
    })
    expect(getPromptBookZoom()).toBe(200)
  })

  it('keeps the reading place through a zoom', async () => {
    const onViewportChange = vi.fn()
    const { sheets } = await renderViewer({ onViewportChange })
    const scroller = sheets()[0].closest<HTMLElement>('.overflow-auto')!
    // jsdom lays nothing out: each sheet sits below the last with the column's 16 px gap.
    for (const sheet of sheets()) {
      const index = Number(sheet.dataset.pageIndex)
      Object.defineProperty(sheet, 'clientHeight', { configurable: true, get: () => parseFloat(sheet.style.height) })
      Object.defineProperty(sheet, 'offsetTop', {
        configurable: true,
        get: () => index * (parseFloat(sheet.style.height) + 16),
      })
    }
    let top = 0
    let left = 0
    Object.defineProperty(scroller, 'scrollTop', { configurable: true, get: () => top, set: (v: number) => (top = v) })
    Object.defineProperty(scroller, 'scrollLeft', { configurable: true, get: () => left, set: (v: number) => (left = v) })
    Object.defineProperty(scroller, 'clientHeight', { configurable: true, value: 800 })
    Object.defineProperty(scroller, 'scrollWidth', {
      configurable: true,
      get: () => Math.max(CONTAINER_WIDTH, parseFloat(sheets()[0].style.width) + 56 + 200 + 48),
    })

    const h = SHEET_HEIGHT
    top = 10 * (h + 16) + 0.25 * h
    fireEvent.scroll(scroller)
    await waitFor(() => expect(onViewportChange.mock.lastCall?.[0]).toEqual({ page: 10, y: 0.25 }))

    await act(async () => setPromptBookZoom(200))
    const h2 = heightAt(PAGE_WIDTH * 2)
    expect(top).toBeCloseTo(10 * (h2 + 16) + 0.25 * h2, 0)
  })
})
