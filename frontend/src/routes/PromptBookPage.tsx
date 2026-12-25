import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { runningOrder } from '@/lib/runningOrder'
import { useStableCallback } from '@/hooks/useStableCallback'
import { useNavigate, useParams, useSearchParams } from 'react-router'
import { Loader2, Trash2, X } from 'lucide-react'
import { toast } from 'sonner'
import { Card } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import {
  Sheet,
  SheetBody,
  SheetContent,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Textarea } from '@/components/ui/textarea'
import { useCurrentProjectQuery, useProjectQuery } from '../store/projects'
import { useVenueMode } from '../store/venues'
import { useProgrammerContent } from '../components/programmer/useProgrammerContent'
import {
  useProjectProgramStateQuery,
  useActivateProgramMutation,
  useDeactivateProgramMutation,
  useProjectCueStackListQuery,
} from '../store/cueStacks'
import { usePatchProjectCueMutation } from '../store/cues'
import { usePatchCueStackEntryMutation } from '../store/cueStacks'
import { useNarrowContainer } from '../hooks/useContainerBand'
import { useShowBarProps } from '../hooks/useShowBarProps'
import { useCueGoTo } from '../hooks/useCueGoTo'
import { CueGoToContext } from '../components/runner/cueGoTo'
import {
  useAddBookmarkMarkerMutation,
  useAddBookmarkMarkersMutation,
  useCreateBookmarkMutation,
  useDeleteBookmarkMutation,
  useProjectPromptBookQuery,
  useReplaceBookmarksMutation,
  useUpdateBookmarkMutation,
} from '../store/promptBooks'
import { scriptDocUrl, type NoteTone } from '../api/promptBooksApi'
import { cn } from '@/lib/utils'
import { computeWarnings, type DesyncWarning, type FlatCue } from '../lib/promptBook/desync'
import { sequenceScenery, sequenceStatus } from '../lib/promptBook/followers'
import { useCueIndex } from '../lib/promptBook/useCueIndex'
import { useCueRunStatus } from '../lib/promptBook/useCueRunStatus'
import { useRailExpansion } from '../lib/promptBook/useRailExpansion'
import { useCardViewMode } from '../lib/promptBook/useCardViewMode'
import { useBookAnchors } from '../lib/promptBook/useBookAnchors'
import { useAnnotationEditor } from '../lib/promptBook/useAnnotationEditor'
import { useScriptDocument } from '../lib/promptBook/useScriptDocument'
import { useHeldFollow } from '../lib/promptBook/useHeldFollow'
import { MARK_TOP_PX, ScriptViewer, type BookPlace, type ScriptViewerHandle } from '../components/promptbook/ScriptViewer'
import { getPromptBookZoom, setPromptBookZoom, zoomForKey } from '../lib/promptBook/zoom'
import { BookmarkContents, cueRange } from '../components/promptbook/BookmarkContents'
import { BookmarkSheet, type BookmarkFields, type BookmarkSheetTarget } from '../components/promptbook/BookmarkSheet'
import {
  bookmarkText,
  bookmarksInOrder,
  contentsRows,
  guessBookmarkKind,
  outlineBookmarks,
  titleFromSelection,
  withBookmarkHeadings,
  type Place,
} from '../lib/promptBook/bookmarks'
import { createPlaceStore, createViewportStore } from '../lib/promptBook/placeStore'
import { ScriptStrip, type StripCue } from '../components/promptbook/ScriptStrip'
import { useCommandDoor } from '../components/programmer/commandDoors'
import { CueAnchorPickerSheet } from '../components/promptbook/CueAnchorPickerSheet'
import { ShowHeader } from '../components/ShowHeader'
import { ImmersiveEscape } from '@/components/ImmersiveEscape'
import { ShowBar } from '../components/ShowBar'
import { PromptBookToolbar } from '../components/promptbook/PromptBookToolbar'
import { NotInProductionLabel, ShowLockControl } from '../components/runner/ShowLockControl'
import { ToolPalette, type PromptBookTool } from '../components/promptbook/ToolPalette'
import { CueStackPanel } from '../components/promptbook/CueStackPanel'
import { ScriptUploadCard } from '../components/promptbook/ScriptUploadCard'
import { useEditLock } from '../hooks/useEditLock'
import { useTransportKeys } from '../hooks/useTransportKeys'
import { useStageElementListQuery } from '../store/stageElements'
import { cueSceneryLines } from '../lib/scenery'
import { isEditableTarget } from '../lib/domUtils'
import { printedPageLabel } from '../lib/promptBook/geometry'
import { scriptPosition } from '../lib/promptBook/desync'
import { useScriptFind, type OtherHit } from '../lib/promptBook/useScriptFind'
import { useBookJumps, type JumpOptions } from '../lib/promptBook/useBookJumps'
import { FindField } from '../components/promptbook/FindField'
import { PageField } from '../components/promptbook/PageField'
import type { AnnotationDto, BookmarkDto, Region } from '../api/promptBooksApi'
import type { CueStack } from '../api/cueStacksApi'
import { refuseUnsavedPlace } from '../components/runner/deskPlace'
import { useListedStacks, useMarkedUnsaved } from '../hooks/useShowStacks'
import { CurrentProjectRedirect } from '../components/CurrentProjectRedirect'
import { useCueNumberPlacement } from '@/components/cues/CueNumberPlacement'

const NO_STACKS: CueStack[] = []
const NO_ANNOTATIONS: AnnotationDto[] = []
const NO_BOOKMARKS: BookmarkDto[] = []
/** How long the book must sit still after a step's scroll before the next step measures the viewport again. */
const STEP_SETTLE_MS = 200

/** Where a book's one offer of its PDF's outline is remembered as declined or taken, per script. */
const outlineOfferKey = (scriptHash: string) => `promptBook.outlineOffered.${scriptHash}`

function outlineOffered(scriptHash: string): boolean {
  try {
    return window.localStorage.getItem(outlineOfferKey(scriptHash)) != null
  } catch {
    return false
  }
}

function markOutlineOffered(scriptHash: string) {
  try {
    window.localStorage.setItem(outlineOfferKey(scriptHash), '1')
  } catch {
    // Storage refused (a private window): the offer comes back next time, which is harmless.
  }
}

export function PromptBookRedirect() {
  return <CurrentProjectRedirect to="prompt-book" />
}

// ─── Viewer ──────────────────────────────────────────────────────────────

/**
 * The Prompt Book: the show's script PDF with cues anchored into it.
 *
 * The page composes six hooks under `lib/promptBook/` and owns only what genuinely spans them —
 * the lock, the transport, the desync advisories and the layout. The hooks are ordered by a real
 * dependency knot rather than by taste: anchors before the lock (its `onLock` stands the placing
 * cursor down), the lock before the transport (`onBeforeGo` re-locks), and the transport before
 * the playhead-derived state. `useBookAnchors` deliberately knows nothing about the lock so that
 * knot stays a line — see its docblock.
 */
export function PromptBookViewerPage() {
  const { projectId } = useParams()
  const projectIdNum = Number(projectId)

  const navigate = useNavigate()
  const { data: book, isLoading: bookLoading, error: bookError, refetch: refetchBook } = useProjectPromptBookQuery(projectIdNum)
  const { data: project } = useProjectQuery(projectIdNum)
  const { data: programState } = useProjectProgramStateQuery(projectIdNum)
  const { data: stacks } = useProjectCueStackListQuery(projectIdNum)

  const [activateShow] = useActivateProgramMutation()
  const [deactivateShow] = useDeactivateProgramMutation()
  const [patchCue] = usePatchProjectCueMutation()
  const [patchEntry] = usePatchCueStackEntryMutation()

  const activeStackId = programState?.activeStackId ?? null
  const isShowActive = activeStackId != null

  // ── Runtime view state — NEVER persisted. ──
  const [tool, setTool] = useState<PromptBookTool>('move')
  const [showWarnings, setShowWarnings] = useState(true)
  // Tablet/phone drawer.
  const [drawerOpen, setDrawerOpen] = useState(false)
  // Below this container width the side rail becomes a drawer + bottom transport.
  const [bodyRef, isNarrow] = useNarrowContainer(1040)

  const viewerRef = useRef<ScriptViewerHandle>(null)

  // ── Upstream running state — subscribed, never owned. ──
  const {
    cueOrder,
    cueOrderIndex,
    labelByEntry,
    followByEntry,
    followTailByHead,
    firstEntryByCue,
    existingCueNames,
    entryRowByEntry,
    cueNotesByCue,
    defaultStackId,
  } = useCueIndex(stacks, activeStackId)
  // The rail alone draws this window's own edits (`docs/ui-saving.md`): GO, what is next, *Go to this cue*
  // and the script read the stacks as the desk has them.
  const drawn = useCueIndex(useListedStacks(projectIdNum, stacks), activeStackId)
  const { unsavedEntries } = useMarkedUnsaved(projectIdNum, stacks ?? NO_STACKS)

  const {
    anchors,
    anchorByEntry,
    anchorHintByEntry,
    scrollToEntry,
    resolveScrollRegion,
    placingEntryId,
    clearPlacing,
    togglePlacing,
    anchorPicker,
    overlapEntryId,
    requestAnchor,
    requestRecord,
    closePicker,
    undoSnapshot,
    undo,
    moveAnchor,
    placeAnchor,
    anchorCue,
    removeAnchor,
    createCueFromSelection,
  } = useBookAnchors({ projectId: projectIdNum, book, stacks, cueOrder, labelByEntry, followByEntry, viewerRef })

  const doc = useScriptDocument(projectIdNum, book)
  const ann = useAnnotationEditor(projectIdNum)

  const canEdit = book?.canEdit ?? false

  // Record writes the current project's programmer, and is off in a venue (venue plan D11).
  const { data: currentProject } = useCurrentProjectQuery()
  const { isVenue } = useVenueMode(projectIdNum)
  const { hasContent: programmerHasContent } = useProgrammerContent(projectIdNum)
  const recordUnavailable =
    currentProject?.id !== projectIdNum
      ? 'Only the current project’s programmer can be recorded.'
      : isVenue
        ? 'Record is off in a venue.'
        : !programmerHasContent
          ? 'The programmer is empty.'
          : null

  /**
   * The shared show-editing lock. `onLock` stands the annotation tools down with it — a selected
   * tool that cannot be used reads as breakage rather than as protection.
   */
  const relock = useEditLock({
    canEdit,
    isShowActive,
    onLock: () => {
      setTool('move')
      clearPlacing()
    },
  })
  const { locked, toggleLock, noteEdit, noteGo, unlockedWarning } = relock

  /**
   * One transport and one show bar, from the same hook every other live view uses.
   *
   * This page used to call `useShowTransport` directly and hand-wire twelve `ShowBar` props, which
   * is how it ended up as the only view whose bar lacked a tile the others had (Blind, at the time)
   * and the only one deriving the stack name differently. `canOperate` and `onBeforeGo` are the
   * two things that are genuinely this page's — book-level permission, and re-locking on GO.
   */
  // `frameRateProgress: false` — the rail's live card reads its own fade via `useCueFade`
  // (see `railProps`/`CueStackPanel` below), so this page never needs `fadeProgress`/
  // `fadeRemainMs`; without the flag every fade frame re-rendered this page and, through
  // `railProps`, every card in the whole show.
  const { transport, showBarProps } = useShowBarProps(projectIdNum, {
    canOperate: canEdit,
    onBeforeGo: noteGo,
    frameRateProgress: false,
  })
  // The book is keyed by entry, as the transport's entry cursors are.
  const {
    activeStack,
    activeEntryId,
    standbyEntryId,
    goDisabled,
    go: fireGo,
    back: fireBack,
  } = transport

  const { nextEntryId, statusOf } = useCueRunStatus({
    isShowActive,
    activeEntryId,
    standbyEntryId,
    activeStackId,
    cueOrder,
    cueOrderIndex,
  })

  // A sequence has one anchor, which stays lit until its last follower is through.
  const anchorStatusOf = useCallback(
    (entryId: number) => {
      const tail = followTailByHead.get(entryId)
      return tail ? sequenceStatus([entryId, ...tail.entryIds].map(statusOf)) : statusOf(entryId)
    },
    [statusOf, followTailByHead],
  )

  const { isExpanded, toggleExpanded } = useRailExpansion(activeEntryId, nextEntryId)
  const { modeOf, onCueModeChange } = useCardViewMode()

  // ── Scenery on the page (scenery-programmer plan D14) ──
  // Every cue's own changes off the stack list (`CueStackCueEntry.scenery`), read once into lines
  // for the script's margin glyph and its hover; the rail draws no scenery (prompt-book navigation D11).
  const { data: elements } = useStageElementListQuery(projectIdNum)
  const sceneryLinesByCue = useMemo(() => {
    const byUuid = elements == null ? null : new Map(elements.map((e) => [e.uuid, e]))
    const out = new Map<number, readonly string[]>()
    for (const entry of entryRowByEntry.values()) {
      if (out.has(entry.id)) continue
      const lines = cueSceneryLines(entry.scenery, byUuid)
      if (lines.length > 0) out.set(entry.id, lines)
    }
    return out
  }, [entryRowByEntry, elements])
  // The script shows one glyph a sequence, on its anchor, so a head's carries its followers' moves.
  const sceneryByEntry = useMemo(() => {
    const linesOf = (entryId: number) => sceneryLinesByCue.get(entryRowByEntry.get(entryId)?.id ?? -1) ?? []
    const out = new Map<number, string>()
    for (const entryId of entryRowByEntry.keys()) {
      if (followByEntry.has(entryId)) continue
      const scenery = sequenceScenery(entryId, followTailByHead.get(entryId), linesOf, labelByEntry)
      if (scenery != null) out.set(entryId, scenery)
    }
    return out
  }, [sceneryLinesByCue, entryRowByEntry, followByEntry, followTailByHead, labelByEntry])

  // ── Desync — advisory only; recomputed on every edit and on load. ──
  const warnings: DesyncWarning[] = useMemo(
    () => (book ? computeWarnings(anchors, book.annotations, cueOrder) : []),
    [book, anchors, cueOrder],
  )
  const warningsByEntry = useMemo(() => {
    const map = new Map<number, DesyncWarning[]>()
    for (const w of warnings) map.set(w.entryId, [...(map.get(w.entryId) ?? []), w])
    return map
  }, [warnings])
  const warningEntryIds = useMemo(() => new Set(warnings.map((w) => w.entryId)), [warnings])

  /**
   * **`?cue=` is the arrival contract, the mirror of the one this page mints for Show.** The cue
   * sheet's Book column asks "where is this cue in the book?", so it lands here at that cue's
   * anchor rather than on page one — or on the live cue, which is a different cue entirely and is
   * what `jumpToLive` below would otherwise do a beat later.
   *
   * Consumed **once per id**, by the same rule and for the same reason as `CueSheet`'s: the book
   * and its anchors are refetched on every edit and every WS echo, so a plain dependency on
   * `cueOrderIndex` would drag the viewport back here while the operator read ahead. The id is
   * left in the URL — it is a deep link, not a command — and the ref remembers it has been acted
   * on; a cue not in the book yet is consumed when its anchors arrive.
   */
  const [searchParams] = useSearchParams()
  // `cueParam ? Number(…) : null`, the idiom `ShowPage` parses this same contract with — not
  // `Number(…) || null`, which would read a cue id of 0 as "no link" and leave the two consumers of
  // one arrival contract disagreeing about it. An unparseable id is NaN, which `cueOrderIndex` has
  // no entry for, so the effect below simply never fires.
  const cueParam = searchParams.get('cue')
  const linkedCueId = cueParam ? Number(cueParam) : null
  // A cue in several places lands on its first.
  const linkedEntryId = linkedCueId != null ? (firstEntryByCue.get(linkedCueId) ?? null) : null

  // ── Runtime emphasis: scroll the live cue into view on advance. ──
  // The same operation the toolbar's "jump to live" performs, so the two cannot drift. Keyed on the
  // sequence, not the cue: a follower firing has no line to go to, and must not pull a reader back
  // to its head.
  // `scrollToCue` holds one identity for the session, so an unrelated book refetch (edit, WS echo)
  // can't re-run this and yank the viewport while the operator reads ahead.
  // Not while a `?cue=` link is being honoured — the two would fight over the viewport, and the
  // one the operator asked for is the link. Held while the operator selects in the script.
  const liveSequenceEntryId =
    activeEntryId != null ? (followByEntry.get(activeEntryId)?.headEntryId ?? activeEntryId) : null
  const jumpToLiveUnlessLinked = useCallback(() => {
    if (linkedCueId != null || liveSequenceEntryId == null) return
    scrollToEntry(liveSequenceEntryId)
  }, [liveSequenceEntryId, linkedCueId, scrollToEntry])
  const { onHoldChange: handleScriptHold, cancel: cancelFollow } = useHeldFollow(jumpToLiveUnlessLinked)

  // ── Jumps (prompt-book navigation plan D9, D10) ──
  // Every move the operator asks for goes through `jump`: it drops a follow still waiting on a hold,
  // so the book stays where they took it, and offers Back to where they were.
  const { back, jump, goBack, endSearch, onTopPageChange } = useBookJumps({ viewerRef, cancelFollow })
  const [topPage, setTopPage] = useState(0)
  const handleTopPageChange = useStableCallback((page: number) => {
    setTopPage(page)
    onTopPageChange(page)
  })
  const jumpToRegion = useCallback(
    (region: Region, options?: JumpOptions) =>
      jump(scriptPosition(region).page, () => viewerRef.current?.scrollToRegion(region), options),
    [jump],
  )
  // Stable, as `scrollToEntry` is: the `?cue=` effect below must not re-run on a book refetch.
  // An arrival (`recordBack: false`) is no jump to come back from.
  const scrollForOperator = useStableCallback((entryId: number, options?: { recordBack?: boolean }) => {
    const region = resolveScrollRegion(entryId)
    jump(region ? scriptPosition(region).page : null, () => scrollToEntry(entryId), options)
  }) as (entryId: number, options?: { recordBack?: boolean }) => void
  const jumpToLive = useCallback(() => {
    if (activeEntryId != null) scrollForOperator(activeEntryId)
  }, [activeEntryId, scrollForOperator])
  const goToPage = useCallback(
    (page: number) => jump(page, () => viewerRef.current?.scrollToPage(page)),
    [jump],
  )
  /** A bookmark's place, left just below the viewport's top where the breadcrumb reads it. */
  const goToPlace = useCallback(
    ({ page, y }: BookPlace) => jump(page, () => viewerRef.current?.scrollToPlace({ page, y }, MARK_TOP_PX)),
    [jump],
  )

  // ── Bookmarks (D3, D5) ──
  const bookmarks = useMemo(() => bookmarksInOrder(book?.bookmarks ?? NO_BOOKMARKS), [book?.bookmarks])
  const contents = useMemo(() => contentsRows(bookmarks, anchors), [bookmarks, anchors])
  // The breadcrumb's place: written by the viewer as it scrolls, read by the breadcrumb alone.
  const [places] = useState(createPlaceStore)
  // The viewport, for the strip alone, the same way.
  const [viewport] = useState(createViewportStore)
  // The mark a key last stepped to, while the scroll to it is still moving: the next step goes on from there.
  const stepTargetRef = useRef<Place | null>(null)
  const stepSettleRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const settleStepSoon = useCallback(() => {
    if (stepTargetRef.current == null) return
    if (stepSettleRef.current != null) clearTimeout(stepSettleRef.current)
    stepSettleRef.current = setTimeout(() => {
      stepSettleRef.current = null
      stepTargetRef.current = null
    }, STEP_SETTLE_MS)
  }, [])
  useEffect(
    () => () => {
      if (stepSettleRef.current != null) clearTimeout(stepSettleRef.current)
    },
    [],
  )
  const reportViewport = useCallback(
    (top: BookPlace, bottom: BookPlace) => {
      viewport.set(top, bottom)
      settleStepSoon()
    },
    [viewport, settleStepSoon],
  )

  // ── The rail's headings and the strip (D4, D9) ──
  // A cue sits under the heading its anchor falls in; an unanchored one where the book places it by its neighbour.
  const bookRailRows = useMemo(
    () =>
      withBookmarkHeadings(
        drawn.railRows,
        bookmarks,
        (entryId) => {
          const region = resolveScrollRegion(entryId)
          return region ? scriptPosition(region) : null
        },
        (entryId) => anchorByEntry.has(entryId),
      ),
    [drawn.railRows, bookmarks, resolveScrollRegion, anchorByEntry],
  )
  const stripCues: StripCue[] = useMemo(
    () => anchors.map((a) => ({ entryId: a.entryId, place: scriptPosition(a.region) })),
    [anchors],
  )
  const seekStrip = useCallback(
    (place: Place, phase: 'start' | 'move') =>
      jump(place.page, () => viewerRef.current?.centreOnPlace(place, true), { dragging: phase === 'move' }),
    [jump],
  )

  // ── Find (D2, D8) ──
  const find = useScriptFind({
    projectId: projectIdNum,
    scriptHash: book?.scriptHash ?? null,
    pageCount: book?.pageCount ?? 0,
    cueOrder,
    cueNotesByCue,
    annotations: book?.annotations ?? NO_ANNOTATIONS,
    bookmarks,
  })
  const findInputRef = useRef<HTMLInputElement>(null)
  const pageInputRef = useRef<HTMLInputElement>(null)
  const { hits: findHits, current: findCurrent, setCurrent: setFindCurrent } = find
  const stepFind = useCallback(
    (direction: 1 | -1) => {
      if (findHits.length === 0) return
      let next: number
      if (findCurrent < 0) {
        // The first step goes to the first hit from the page being read, either way.
        const ahead = findHits.findIndex((region) => scriptPosition(region).page >= topPage)
        next = direction > 0 ? (ahead < 0 ? 0 : ahead) : (ahead <= 0 ? findHits.length : ahead) - 1
      } else {
        next = (findCurrent + direction + findHits.length) % findHits.length
      }
      setFindCurrent(next)
      jumpToRegion(findHits[next], { search: true })
    },
    [findHits, findCurrent, setFindCurrent, jumpToRegion, topPage],
  )
  const { setQuery: setFindQuery } = find
  const changeFindQuery = useCallback(
    (query: string) => {
      setFindQuery(query)
      endSearch()
    },
    [setFindQuery, endSearch],
  )
  const closeFind = useCallback(() => changeFindQuery(''), [changeFindQuery])
  const pickOtherHit = useCallback(
    (hit: OtherHit) => {
      if (hit.entryId != null) scrollForOperator(hit.entryId)
      else if (hit.place) goToPlace(hit.place)
      else if (hit.region) jumpToRegion(hit.region)
    },
    [scrollForOperator, jumpToRegion, goToPlace],
  )

  // A bookmark's sheet, and the writes behind it. A new one is asked for by the selection toolbar's
  // *Bookmark* (titled from the words, its kind guessed from them) or the Bookmark tool's click.
  const [createBookmark] = useCreateBookmarkMutation()
  const [updateBookmark] = useUpdateBookmarkMutation()
  const [deleteBookmark] = useDeleteBookmarkMutation()
  const [replaceBookmarks] = useReplaceBookmarksMutation()
  const [bookmarkSheet, setBookmarkSheet] = useState<{ key: number; target: BookmarkSheetTarget } | null>(null)
  const sheetSeqRef = useRef(0)
  const openBookmarkSheet = (target: BookmarkSheetTarget) => setBookmarkSheet({ key: ++sheetSeqRef.current, target })
  const requestBookmark = useStableCallback((place: BookPlace, text: string) => {
    const title = titleFromSelection(text)
    openBookmarkSheet({ mode: 'create', page: place.page, y: place.y, title, kind: guessBookmarkKind(title) })
  })
  const openBookmark = useStableCallback((bookmark: BookmarkDto) => openBookmarkSheet({ mode: 'edit', bookmark }))
  const moveBookmark = useStableCallback((bookmark: BookmarkDto, y: number) => {
    updateBookmark({ projectId: projectIdNum, bookmarkId: bookmark.id, ...bookmark, y })
  })
  const saveBookmark = (fields: BookmarkFields) => {
    const target = bookmarkSheet?.target
    if (target == null) return
    if (target.mode === 'create') createBookmark({ projectId: projectIdNum, ...fields, page: target.page, y: target.y })
    else {
      const current = bookmarks.find((b) => b.id === target.bookmark.id) ?? target.bookmark
      updateBookmark({ projectId: projectIdNum, bookmarkId: current.id, ...current, ...fields })
    }
    setBookmarkSheet(null)
  }
  const removeBookmark = () => {
    const target = bookmarkSheet?.target
    if (target?.mode === 'edit') deleteBookmark({ projectId: projectIdNum, bookmarkId: target.bookmark.id })
    setBookmarkSheet(null)
  }

  // *Add as stack marker* (D4): a copy of the title in a stack, once; the desk says where.
  const [addBookmarkMarker] = useAddBookmarkMarkerMutation()
  const [addBookmarkMarkers] = useAddBookmarkMarkersMutation()
  const addMarker = () => {
    const target = bookmarkSheet?.target
    if (target?.mode !== 'edit') return
    addBookmarkMarker({ projectId: projectIdNum, bookmarkId: target.bookmark.id })
      .unwrap()
      .then((marker) => {
        const cue = labelByEntry.get(marker.beforeEntryId) ?? 'its first cue'
        if (marker.added) toast.success(`Marker “${marker.title}” added to ${marker.stackName}, before ${cue}`)
        else toast.info(`“${marker.title}” is already a marker before ${cue} in ${marker.stackName}`)
      })
      .catch(() => {
        // Reported by errorToastMiddleware: 409 when no cue is anchored after the bookmark.
      })
  }
  const addMarkers = (chosen: BookmarkDto[]) => {
    addBookmarkMarkers({ projectId: projectIdNum, bookmarkIds: chosen.map((b) => b.id) })
      .unwrap()
      .then(({ markers, noCueAfter }) => {
        const added = markers.filter((m) => m.added).length
        const parts = [`${added} stack marker${added === 1 ? '' : 's'} added`]
        if (markers.length > added) parts.push(`${markers.length - added} already there`)
        if (noCueAfter.length > 0) parts.push(`${noCueAfter.length} with no cue after`)
        if (added > 0) toast.success(parts.join(', '))
        else toast.info(['No stack markers added', ...parts.slice(1)].join(', '))
      })
      .catch(() => {
        // Reported by errorToastMiddleware.
      })
  }

  // The PDF's own outline, offered once to a book with no bookmarks (§4).
  const outlineRows = useMemo(() => outlineBookmarks(find.outline, book?.pageCount ?? 0), [find.outline, book?.pageCount])
  const [outlineDeclined, setOutlineDeclined] = useState<string | null>(null)
  const scriptHash = book?.scriptHash ?? null
  const offerOutline =
    canEdit &&
    bookmarks.length === 0 &&
    outlineRows.length > 0 &&
    scriptHash != null &&
    outlineDeclined !== scriptHash &&
    !outlineOffered(scriptHash)
  const dismissOutline = () => {
    if (scriptHash == null) return
    markOutlineOffered(scriptHash)
    setOutlineDeclined(scriptHash)
  }
  const importOutline = () => {
    dismissOutline()
    replaceBookmarks({ projectId: projectIdNum, bookmarks: outlineRows, ifEmpty: true })
  }

  // ⌘K's *Go to bookmark…* (D5), Contents' list as a sub-page.
  useCommandDoor('prompt-book', () => [
    {
      id: 'promptBook.goToBookmark',
      group: 'prompt-book',
      label: 'Go to bookmark…',
      keywords: ['bookmark', 'contents', 'act', 'scene', 'number', 'prompt book'],
      canAct: true,
      page: () => ({
        title: 'Go to bookmark',
        footer: '↵ go',
        empty: 'This prompt book has no bookmarks.',
        sections: [
          {
            heading: 'Bookmarks',
            items: contents.map(({ bookmark, entryIds }) => ({
              id: `bookmark-${bookmark.id}`,
              label: bookmarkText(bookmark),
              hint: `${printedPageLabel(bookmark.page, book?.coverPages ?? 0)} · ${cueRange(entryIds, labelByEntry)}`,
              press: () => goToPlace(bookmark),
            })),
          },
        ],
      }),
    },
  ])

  /**
   * `[` and `]`, `⌥↑` and `⌥↓` (§4 "Keys"): the previous or next bookmark or anchored cue. The next is
   * the first below the reading place, and the previous the last above the viewport's top, so the
   * mark just landed on, which sits between the two, is neither.
   */
  const stepMark = useStableCallback((marks: 'bookmark' | 'cue', direction: 1 | -1) => {
    const candidates: Place[] =
      marks === 'bookmark'
        ? bookmarks.map((b) => ({ page: b.page, y: b.y }))
        : stripCues.map((c) => c.place).sort((a, b) => a.page - b.page || a.y - b.y)
    const after = (a: Place, b: Place) => a.page > b.page || (a.page === b.page && a.y > b.y)
    const from = stepTargetRef.current ?? (direction > 0 ? places.get() : viewerRef.current?.currentPlace())
    if (from == null) return
    const target =
      direction > 0 ? candidates.find((p) => after(p, from)) : [...candidates].reverse().find((p) => after(from, p))
    if (target == null) return
    goToPlace(target)
    stepTargetRef.current = target
    settleStepSoon()
  }) as (marks: 'bookmark' | 'cue', direction: 1 | -1) => void

  /**
   * The view's own keys (§4 "Keys"): `⌘F` or `/` the find field, in place of the browser's find,
   * which cannot see the pages not drawn; `⌘+`, `⌘−` and `⌘0` the book's zoom while there is a
   * script to zoom; `G` the page field; `[`, `]`, `⌥↑` and `⌥↓` through [stepMark]. Never while a
   * field or a dialog has the keyboard, and none is a transport key.
   */
  const zoomable = Boolean(book?.scriptFileName)
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.defaultPrevented) return
      const target = e.target as HTMLElement | null
      // A sheet or dialog over the book keeps the keyboard, the browser's find included.
      if (target?.closest?.('[role="dialog"], [role="alertdialog"], [role="menu"]')) return
      const findKey = (e.metaKey || e.ctrlKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'f'
      if (findKey) {
        e.preventDefault()
        findInputRef.current?.focus()
        findInputRef.current?.select()
        return
      }
      // The book's zoom in place of the browser's, which would scale the whole desk (hall-notes D14).
      if (zoomable && (e.metaKey || e.ctrlKey) && !e.altKey) {
        const next = zoomForKey(e.key, getPromptBookZoom())
        if (next != null) {
          e.preventDefault()
          setPromptBookZoom(next)
          return
        }
      }
      // Ctrl with Alt is Windows' AltGr, which types `[` and `]` on many layouts, as Option does on a Mac's.
      if (e.metaKey || (e.ctrlKey && !e.altKey)) return
      if (isEditableTarget(target)) return
      if (target?.closest?.('[contenteditable=""], [contenteditable="true"]')) return
      if (e.key === '[' || e.key === ']') {
        e.preventDefault()
        stepMark('bookmark', e.key === ']' ? 1 : -1)
        return
      }
      if (e.altKey) {
        if (!e.ctrlKey && !e.shiftKey && (e.key === 'ArrowUp' || e.key === 'ArrowDown')) {
          e.preventDefault()
          stepMark('cue', e.key === 'ArrowDown' ? 1 : -1)
        }
        return
      }
      if (e.key === '/') {
        e.preventDefault()
        findInputRef.current?.focus()
        findInputRef.current?.select()
      } else if (e.key === 'g' || e.key === 'G') {
        e.preventDefault()
        pageInputRef.current?.focus()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [stepMark, zoomable])

  // The `?cue=` link's own scroll, consumed once per id as above.
  const consumedLinkRef = useRef<number | null>(null)
  useEffect(() => {
    if (linkedCueId == null) {
      consumedLinkRef.current = null
      return
    }
    if (consumedLinkRef.current === linkedCueId) return
    if (linkedEntryId == null) return
    consumedLinkRef.current = linkedCueId
    scrollForOperator(linkedEntryId, { recordBack: false })
  }, [linkedEntryId, linkedCueId, scrollForOperator])

  /**
   * …and the one case that stability makes unreachable: **opening the book while the show runs**.
   * The playhead lands first — the program state is a far smaller query than the book — so the
   * follow above fires while `viewerRef` is still null (the guards below are still rendering a
   * spinner), and then never again, because neither `activeCueId` nor `scrollToCue` moves when the
   * book finally arrives. The book sat at page one until the next GO.
   *
   * So the viewer says when its sheets exist and we jump then. Through a ref because this is a
   * prop of the memoized viewer: it must keep one identity while still reading the playhead as it
   * is at that moment rather than as it was at mount.
   */
  const handlePagesReady = useStableCallback(() => {
    if (linkedCueId != null && linkedEntryId != null) {
      consumedLinkRef.current = linkedCueId
      scrollForOperator(linkedEntryId, { recordBack: false })
      return
    }
    if (activeEntryId != null) scrollForOperator(activeEntryId, { recordBack: false })
  })

  /**
   * The margin glyph's tap: the cue's card, opened in the rail — the drawer slid in where the rail is
   * one — and brought into view there. Never collapses one already open; the book stays where it is,
   * since the glyph is already at the cue. Stable for the memoized viewer.
   */
  const railEntryIds = useMemo(
    () => new Set(drawn.railRows.flatMap((row) => (row.type === 'cue' ? [row.cue.entryId] : []))),
    [drawn.railRows],
  )
  const [openedCard, setOpenedCard] = useState<{ entryId: number } | null>(null)
  const openCueCard = useStableCallback((entryId: number) => {
    // A busk cue has no card in the rail (D11).
    if (!railEntryIds.has(entryId)) return
    if (!isExpanded(entryId)) toggleExpanded(entryId)
    if (isNarrow) setDrawerOpen(true)
    setOpenedCard({ entryId })
  })

  const { goTo, dialog: goToDialog } = useCueGoTo({ projectId: projectIdNum, stacks, activeStackId, transport })

  // Arm a cue as the next GO (mirrors the Run page's standby). Does NOT fire it. The
  // transport ignores the live cue; we just also close the narrow drawer here. A cue in another
  // stack is made next there, which moves the playhead.
  const handleSetStandby = useCallback(
    (entryId: number) => {
      const flat = drawn.cueOrder[drawn.cueOrderIndex.get(entryId) ?? -1]
      if (flat == null || refuseUnsavedPlace(stacks?.find((s) => s.id === flat.stackId), entryId)) return
      if (flat.stackId !== activeStackId) goTo.next(flat.stackId, entryId)
      else transport.setStandby(flat.cueId, entryId)
      setDrawerOpen(false)
    },
    [transport, stacks, drawn.cueOrder, drawn.cueOrderIndex, activeStackId, goTo],
  )

  // Jump to the cue's editor in Program, deep-linking to the exact cue (mirrors Run's
  // "Edit cue"). Show's ?stack=&cue= handler requires the stack, so resolve it first.
  const handleEditCue = useCallback(
    (entryId: number) => {
      const flat = cueOrder[cueOrderIndex.get(entryId) ?? -1]
      if (flat?.stackId != null) {
        navigate(`/projects/${projectIdNum}/show/stacks/${flat.stackId}?cue=${flat.cueId}`)
      } else {
        navigate(`/projects/${projectIdNum}/show`)
      }
    },
    [cueOrder, cueOrderIndex, navigate, projectIdNum],
  )

  // Inline cue identity edits from the rail, unlocked only. PATCH so we touch one field and
  // leave the cue's children alone; the WS echo refreshes the rail and the script's cue pills.
  // Existing anchors keep their cached label, which the rail/viewer already override with the
  // live cue labels — so a renumber shows up immediately without re-saving anchors.
  const handleRenameCue = useCallback(
    (cueId: number, name: string) => patchCue({ projectId: projectIdNum, cueId, name }),
    [patchCue, projectIdNum],
  )
  // The number is the entry's, written on the entry — canonical, from the field, and asking first
  // whether it lands out of order.
  const { writeNumber, dialog: numberDialog } = useCueNumberPlacement()
  const handleRenumberCue = useCallback(
    (entryId: number, cueNumber: string | null) => {
      const flat = cueOrder[cueOrderIndex.get(entryId) ?? -1]
      if (!flat) return
      writeNumber((placement) =>
        patchEntry({ projectId: projectIdNum, stackId: flat.stackId, entryId, cueId: flat.cueId, cueNumber, placement }).unwrap(),
      )
    },
    [patchEntry, projectIdNum, cueOrder, cueOrderIndex, writeNumber],
  )
  const handleRenoteCue = useCallback(
    (cueId: number, notes: string | null) => patchCue({ projectId: projectIdNum, cueId, notes }),
    [patchCue, projectIdNum],
  )

  // Primary rail click: always move the book as close to the cue as we can — its own
  // anchor, or a borrowed neighbour position. Unlocked, an unanchored cue that isn't a
  // follower ALSO arms click-to-place, so you land near where the anchor belongs and can
  // select the line.
  const handleCueClick = useCallback(
    (cue: FlatCue) => {
      scrollForOperator(cue.entryId)
      if (!anchorByEntry.has(cue.entryId) && !followByEntry.has(cue.entryId) && !locked) togglePlacing(cue.entryId)
    },
    [scrollForOperator, anchorByEntry, followByEntry, locked, togglePlacing],
  )

  const handleWarningClick = useCallback(
    (warning: DesyncWarning) => scrollForOperator(warning.entryId),
    [scrollForOperator],
  )

  // Start/Stop the show in place from the header (parity with Program/Run). State is
  // derived from the program playhead, so no local entry tracking is needed here.
  // `/show/activate` starts the running order's first stack, so a show of busk stacks alone cannot start.
  const runnableStackCount = runningOrder(stacks).length
  const canStart = !isShowActive && runnableStackCount > 0
  const handleStartShow = useCallback(() => {
    activateShow({ projectId: projectIdNum })
      .unwrap()
      .catch(() => {
        // Reported by errorToastMiddleware; caught here only to stop the unhandled rejection.
      })
  }, [activateShow, projectIdNum])
  const handleStopShow = useCallback(async () => {
    await deactivateShow({ projectId: projectIdNum }).unwrap()
  }, [deactivateShow, projectIdNum])

  /**
   * Space=GO, Backspace=Back, L toggles the lock — see `useTransportKeys` for the guards, three of
   * which this page used to carry inline and one of which it was missing.
   *
   * Gated on `locked`, matching Show. Unlocked means the operator is editing — anchors, annotations,
   * inline cue identities — and in an editing surface Space is a space. `L` stays bound either way,
   * so there is always a keyboard route back to a safe desk. The two surfaces share one lock, so
   * they had better agree about what it does to the keyboard.
   */
  useTransportKeys({
    enabled: locked && !goDisabled,
    onGo: fireGo,
    onBack: fireBack,
    onToggleLock: toggleLock,
  })

  // ── Guards ──

  // Every guard arm draws the immersive glyph over its card: with no header there would otherwise
  // be no way back on a touch screen (`ImmersiveEscape`).
  if (bookLoading) {
    return (
      <>
        <ImmersiveEscape />
        <Card className="m-4 p-4 flex items-center justify-center">
          <Loader2 className="size-6 animate-spin" />
        </Card>
      </>
    )
  }

  if (!book) {
    // Only a genuine 404 means "no book yet". Any other failure (backend restarting,
    // 500, network blip) must NOT show the import card — otherwise a transient blip
    // during a show tempts the operator into re-importing, and setPromptBook (PUT
    // upsert) would replace the real book. Show a retry instead.
    const noBook = bookError != null && 'status' in bookError && bookError.status === 404
    if (!noBook && bookError != null) {
      return (
        <>
          <ImmersiveEscape />
          <div className="flex flex-1 flex-col items-center justify-center gap-3 p-8 text-center">
          <p className="font-medium">Couldn&rsquo;t load the prompt book</p>
          <p className="max-w-md text-sm text-muted-foreground">
            The backend may be restarting or the connection blipped. Your prompt book is untouched.
          </p>
          <Button variant="outline" onClick={() => refetchBook()}>
            Retry
          </Button>
          </div>
        </>
      )
    }
    // No book yet → offer the import. Importing sets the show's one book and this
    // same route re-renders as the reader.
    return (
      <>
        <ImmersiveEscape />
        <div className="mx-auto mt-8 w-full max-w-md p-4">
        <ScriptUploadCard
          title="Import a script PDF"
          description="The PDF becomes the spatial backbone of the show's prompt book — cue anchors pin cues to it. Identity is the file's content, so re-importing the same PDF re-attaches cleanly."
          uploading={doc.uploading || doc.settingBook}
          error={doc.importError}
          onUpload={doc.importBook}
        />
        </div>
      </>
    )
  }

  // O(1) lookups via the existing cueOrderIndex map.
  const liveCue = activeEntryId != null ? (cueOrder[cueOrderIndex.get(activeEntryId) ?? -1] ?? null) : null
  const activeCueLabel = liveCue?.label ?? null
  const railStackName = activeStack?.name ?? cueOrder[0]?.stackName ?? null
  // Shared rail props — the same panel serves the desktop side rail and the drawer.
  const railProps = {
    rows: bookRailRows,
    onBookmarkClick: goToPlace,
    anchorByEntry,
    anchorHintByEntry,
    followByEntry: drawn.followByEntry,
    entryRowByEntry: drawn.entryRowByEntry,
    unsavedEntries,
    statusOf,
    warningsByEntry,
    warnings,
    showWarnings,
    locked,
    placingEntryId,
    isExpanded,
    onToggleExpanded: toggleExpanded,
    modeOf,
    onCueModeChange,
    activeStackId,
    liveEntryId: activeEntryId,
    nextEntryId,
    openedCard,
    onCueClick: handleCueClick,
    onRemoveAnchor: removeAnchor,
    onWarningClick: handleWarningClick,
    onSetStandby: handleSetStandby,
    onEditCue: handleEditCue,
    onRequestUnlock: relock.lockRelevant ? toggleLock : undefined,
    onRenameCue: handleRenameCue,
    onRenumberCue: handleRenumberCue,
    onRenoteCue: handleRenoteCue,
    goDisabled,
    showActive: isShowActive,
    stackName: railStackName,
    projectId: projectIdNum,
    coverPages: book.coverPages,
  }

  const toneBtnActive: Record<NoteTone, string> = {
    NOTE: 'border-sky-600 bg-sky-500/15 text-sky-400',
    WARN: 'border-amber-600 bg-amber-500/15 text-amber-500',
    SAFETY: 'border-red-600 bg-red-500/15 text-red-400',
  }

  return (
    /* One boundary, not fifteen hand-placed calls: `noteEdit` on any pointer/key interaction
       anywhere in the page is what keeps the idle re-lock from firing at an operator who is
       mid-edit. The affordances that edit this page are spread across the toolbar, the tool
       palette, the script overlay, the rail's inline fields, the annotation sheet and the anchor
       picker — catching it once here means a new one cannot forget to feed the timer, which is
       exactly what the scattered call sites could not guarantee. The dialogs are Radix portals but
       still React children of this div, and React propagates through the React tree, so they are
       covered too. A no-op while locked (and while the show is stopped), so it costs nothing in the
       normal running state. Mirrors `ShowPage`, which does the same at its body boundary.

       `input` is the third handler because it is the only one that catches a value arriving without
       a keystroke — a dictated phrase, an IME commit, text dropped into a field. Those are exactly
       the slow, hands-off edits the idle timer would otherwise tear down mid-sentence. */
    <div
      className="flex h-full min-h-0 flex-col"
      onPointerDownCapture={noteEdit}
      onKeyDownCapture={noteEdit}
      onInputCapture={noteEdit}
    >
      {numberDialog}
      {goToDialog}
      <ShowHeader
        view="prompt-book"
        projectId={projectIdNum}
        projectName={project?.name ?? ''}
        isShowActive={isShowActive}
        canStart={canStart}
        onStart={handleStartShow}
        onStop={handleStopShow}
        unlockedWarning={unlockedWarning}
        // Same slot, same control, same position as Show — the lock is shared between the two
        // views, so having it in two different places was the inconsistency.
        actions={
          relock.lockRelevant || !canEdit ? (
            <ShowLockControl
              locked={locked}
              onToggle={toggleLock}
              countdownSecondsLeft={relock.countdownSecondsLeft}
              onStayUnlocked={relock.stayUnlocked}
              disabled={!canEdit}
            />
          ) : relock.notInProduction ? (
            <NotInProductionLabel projectId={projectIdNum} />
          ) : undefined
        }
      />
      {/* Not gated on the show running, and not hand-wired: the same bar the other two views get,
          from the same hook. It carries blackout, the speed masters and the programmer chip, all of
          which mean something with the show down. */}
      <ShowBar {...showBarProps} showShortcuts={locked} unlockedWarning={unlockedWarning} />
      <PromptBookToolbar
        scriptFileName={book.scriptFileName}
        locked={locked}
        unlockedWarning={unlockedWarning}
        canUndo={undoSnapshot != null}
        onUndo={undo}
        coverPages={book.coverPages}
        pageCount={book.pageCount}
        onCoverPagesChange={doc.setCoverPages}
        activeLabel={activeCueLabel}
        onJumpToLive={jumpToLive}
        warningCount={warnings.length}
        onToggleWarnings={() => setShowWarnings((s) => !s)}
        onOpenCues={isNarrow ? () => setDrawerOpen((o) => !o) : undefined}
        navigation={
          <>
            <BookmarkContents
              ordered={bookmarks}
              rows={contents}
              labelByEntry={labelByEntry}
              coverPages={book.coverPages}
              places={places}
              onGo={goToPlace}
              outlineCount={outlineRows.length}
              onImportOutline={canEdit && !locked ? importOutline : undefined}
              onAddMarkers={canEdit && !locked ? addMarkers : undefined}
            />
            {offerOutline && !locked && (
              <span className="inline-flex h-7 shrink-0 items-center rounded-md border border-violet-500/40 bg-violet-500/10 text-[11.5px]">
                <button type="button" data-offer-outline onClick={importOutline} className="px-2.5 hover:underline">
                  Import the PDF&rsquo;s outline
                </button>
                <button type="button" aria-label="Don't import the outline" onClick={dismissOutline} className="px-1.5 text-muted-foreground hover:text-foreground">
                  <X className="size-3" />
                </button>
              </span>
            )}
            <PageField
              inputRef={pageInputRef}
              page={topPage}
              pageCount={book.pageCount}
              coverPages={book.coverPages}
              onGoToPage={goToPage}
            />
            <FindField
              inputRef={findInputRef}
              query={find.query}
              onQueryChange={changeFindQuery}
              status={find.status}
              hitCount={find.hits.length}
              current={find.current}
              scannedCount={find.scannedPages?.size ?? 0}
              otherHits={find.otherHits}
              onStep={stepFind}
              onPickOther={pickOtherHit}
              onClose={closeFind}
            />
          </>
        }
        backLabel={back ? printedPageLabel(back.page, book.coverPages) : null}
        onBack={goBack}
      />

      {!locked && (
        <ToolPalette
          tool={tool}
          // Amber is the "you unlocked a running show" signal — with the show stopped, or not in
          // production, the bar is just the normal way to annotate, so it wears the normal chrome.
          warn={unlockedWarning}
          placingLabel={placingEntryId != null ? (labelByEntry.get(placingEntryId) ?? null) : null}
          onSelectTool={(t) => {
            setTool(t)
            clearPlacing()
          }}
        />
      )}

      <div
        ref={bodyRef}
        className={cn(
          // Unlocking a guarded show must be visually unmistakable: the whole script pane gets an
          // inset amber ring. Editing a stopped show, or one not in production, is unremarkable.
          'relative flex min-h-0 flex-1 overflow-hidden',
          unlockedWarning && 'shadow-[inset_0_0_0_2px_rgba(245,158,11,0.55)]',
        )}
      >
        <div className="relative flex min-w-0 flex-1 flex-col">
          {doc.loadState === 'missing' ? (
            <div className="flex flex-1 items-center justify-center p-8">
              <div className="max-w-md">
                <ScriptUploadCard
                  title="Script PDF missing on this install"
                  description={`The prompt-book references ${book.scriptFileName ?? 'a PDF'} by content hash, but the file isn't in this backend's store. Re-import the same PDF to re-attach — anchors and annotations are untouched.`}
                  uploading={doc.uploading}
                  error={doc.reuploadError}
                  onUpload={doc.reupload}
                />
                {doc.hashMismatch && (
                  <p className="mt-3 text-sm text-red-500">
                    That PDF&rsquo;s content doesn&rsquo;t match this prompt-book&rsquo;s script (different hash). If the
                    script was revised, open the book settings to swap it in and re-anchor.
                  </p>
                )}
              </div>
            </div>
          ) : doc.loadState === 'error' ? (
            <div className="flex flex-1 flex-col items-center justify-center gap-3 p-8 text-center">
              <p className="font-medium">Couldn&rsquo;t load the script PDF</p>
              <p className="max-w-md text-sm text-muted-foreground">
                The backend may be restarting or the connection blipped. The script itself is untouched.
              </p>
              <Button variant="outline" onClick={doc.retry}>
                Retry
              </Button>
            </div>
          ) : (
            <ScriptViewer
              // Remount on a script change (different book/PDF) as well as on retry,
              // so per-page text-bounds/scanned classification never carry over stale.
              key={`${book.scriptHash}:${doc.retryNonce}`}
              ref={viewerRef}
              fileUrl={scriptDocUrl(projectIdNum, book.scriptHash)}
              anchors={anchors}
              annotations={book.annotations}
              statusOf={anchorStatusOf}
              cueLabels={labelByEntry}
              followTails={followTailByHead}
              cueNotes={cueNotesByCue}
              onRenoteCue={handleRenoteCue}
              warningEntryIds={warningEntryIds}
              locked={locked}
              tool={tool}
              placingEntryId={placingEntryId}
              onMoveAnchor={moveAnchor}
              onPlaceAnchor={placeAnchor}
              onAnchorRequest={requestAnchor}
              onRecordRequest={recordUnavailable == null ? requestRecord : undefined}
              onCreateAnnotation={ann.create}
              onAnnotationClick={ann.open}
              onDocumentError={doc.onDocumentError}
              onPagesReady={handlePagesReady}
              onHoldChange={handleScriptHold}
              sceneryByEntry={sceneryByEntry}
              onOpenCueCard={openCueCard}
              scannedPages={find.scannedPages}
              findHits={find.hits}
              currentFindHit={find.current}
              onTopPageChange={handleTopPageChange}
              onPlaceChange={places.set}
              onViewportChange={reportViewport}
              bookmarks={bookmarks}
              onMoveBookmark={moveBookmark}
              onOpenBookmark={openBookmark}
              onBookmarkRequest={canEdit ? requestBookmark : undefined}
            />
          )}
        </div>

        {/* Beside the script on every layout, the narrow one included, where the rail is a drawer. */}
        {doc.loadState !== 'missing' && doc.loadState !== 'error' && book.pageCount > 0 && (
          <ScriptStrip
            pageCount={book.pageCount}
            bookmarks={bookmarks}
            cues={stripCues}
            liveEntryId={isShowActive ? liveSequenceEntryId : null}
            hits={find.hits}
            annotations={book.annotations}
            viewport={viewport}
            onSeek={seekStrip}
          />
        )}

        {!isNarrow && (
          <CueGoToContext.Provider value={goTo}>
            <CueStackPanel {...railProps} />
          </CueGoToContext.Provider>
        )}

        {/* Tablet / phone: rail slides in from the right over a scrim. */}
        {isNarrow && (
          <>
            <div
              className={cn(
                'absolute inset-0 z-30 bg-black/50 transition-opacity',
                drawerOpen ? 'opacity-100' : 'pointer-events-none opacity-0',
              )}
              onClick={() => setDrawerOpen(false)}
            />
            <div
              className={cn(
                'absolute inset-y-0 right-0 z-40 flex w-[min(380px,88%)] flex-col border-l bg-background shadow-2xl transition-transform',
                drawerOpen ? 'translate-x-0' : 'translate-x-full',
              )}
            >
              <CueGoToContext.Provider value={goTo}>
                <CueStackPanel {...railProps} inDrawer onClose={() => setDrawerOpen(false)} />
              </CueGoToContext.Provider>
            </div>
          </>
        )}
      </div>

      {/* Note / freetext text entry — a form, so a Sheet per the app's Sheet-vs-Dialog rule.
          A clicked strikethrough has nothing to edit; it gets a delete confirmation Dialog. */}
      <Sheet open={ann.sheetOpen} onOpenChange={(open) => !open && ann.close()}>
        <SheetContent className="flex flex-col sm:max-w-md">
          <SheetHeader>
            <SheetTitle>
              {ann.mode === 'create' ? `New ${ann.kindLabel}` : `Edit ${ann.kindLabel}`}
            </SheetTitle>
          </SheetHeader>
          <SheetBody>
            {ann.kind === 'NOTE' && (
              <div>
                <span className="mb-1.5 block text-[10.5px] font-medium tracking-wide text-muted-foreground uppercase">
                  Tone
                </span>
                <div className="flex gap-2">
                  {(['NOTE', 'WARN', 'SAFETY'] as NoteTone[]).map((t) => (
                    <button
                      key={t}
                      type="button"
                      onClick={() => ann.setTone(t)}
                      className={cn(
                        'flex-1 rounded-md border px-2 py-1.5 text-xs font-semibold capitalize',
                        ann.tone === t
                          ? toneBtnActive[t]
                          : 'text-muted-foreground hover:bg-muted/40',
                      )}
                    >
                      {t.toLowerCase()}
                    </button>
                  ))}
                </div>
              </div>
            )}
            <Textarea
              value={ann.text}
              onChange={(e) => ann.setText(e.target.value)}
              placeholder="e.g. slow build, 5s — watch conductor"
              autoFocus
            />
          </SheetBody>
          {ann.mode === 'edit' ? (
            <SheetFooter className="flex-row justify-between">
              <Button variant="destructive" onClick={ann.remove}>
                <Trash2 className="size-3.5" />
                Delete
              </Button>
              <div className="flex gap-2">
                <Button variant="outline" onClick={ann.close}>
                  Cancel
                </Button>
                <Button onClick={ann.commit}>Save</Button>
              </div>
            </SheetFooter>
          ) : (
            <SheetFooter className="flex-row justify-end gap-2">
              <Button variant="outline" onClick={ann.close}>
                Cancel
              </Button>
              <Button onClick={ann.commit}>Save</Button>
            </SheetFooter>
          )}
        </SheetContent>
      </Sheet>

      <Dialog open={ann.cutConfirmOpen} onOpenChange={(open) => !open && ann.close()}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Remove this cut?</DialogTitle>
          </DialogHeader>
          <DialogDescription>
            The strikethrough will be removed from the script. Anchors and the cue stack are untouched.
          </DialogDescription>
          <DialogFooter>
            <Button variant="outline" onClick={ann.close}>
              Cancel
            </Button>
            <Button variant="destructive" onClick={ann.remove}>
              <Trash2 className="size-3.5" />
              Remove cut
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <BookmarkSheet
        key={bookmarkSheet?.key ?? 0}
        target={bookmarkSheet?.target ?? null}
        pageLabel={
          bookmarkSheet == null
            ? ''
            : printedPageLabel(
                bookmarkSheet.target.mode === 'edit' ? bookmarkSheet.target.bookmark.page : bookmarkSheet.target.page,
                book.coverPages,
              )
        }
        onSave={saveBookmark}
        onDelete={removeBookmark}
        onAddMarker={canEdit && !locked ? addMarker : undefined}
        onClose={() => setBookmarkSheet(null)}
      />

      <CueAnchorPickerSheet
        open={anchorPicker != null}
        cueOrder={cueOrder}
        anchorByEntry={anchorByEntry}
        followByEntry={followByEntry}
        stacks={stacks ?? []}
        defaultStackId={defaultStackId}
        existingCueNames={existingCueNames}
        preselectEntryId={placingEntryId ?? overlapEntryId}
        openOnRecord={anchorPicker?.record ?? false}
        recordUnavailable={recordUnavailable}
        onPick={(entryId) => {
          if (anchorPicker) anchorCue(entryId, anchorPicker.region)
        }}
        onCreateCue={createCueFromSelection}
        onEditCue={handleEditCue}
        onClose={closePicker}
      />
    </div>
  )
}
