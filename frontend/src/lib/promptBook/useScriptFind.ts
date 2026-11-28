import { useCallback, useEffect, useMemo, useState } from 'react'
import type { AnnotationDto, BookmarkDto, Region, ScriptTextIndex } from '../../api/promptBooksApi'
import { bookmarkText, type Place } from './bookmarks'
import { useProjectScriptTextQuery } from '../../store/promptBooks'
import type { FlatCue } from './desync'
import { foldLines, foldText, hitRects, searchFolded } from './textSearch'

/** How often a script still being read is asked for again, as the route's `Retry-After` says. */
const BUILDING_POLL_MS = 2000
/** Rows of the list above the script's hits; a query that common is narrowed by typing on. */
const MAX_OTHER_HITS = 8

/** The index's state as the view names it: never an empty index or a count of 0 (D1, D8). */
export type ScriptTextStatus = 'loading' | 'ready' | 'building' | 'missing' | 'unreadable' | 'error'

/** A hit outside the script's text: a cue's name or note, a script note or a bookmark's title (D2). */
export interface OtherHit {
  key: string
  kind: 'Bookmark' | 'Cue' | 'Cue note' | 'Note'
  /** The cue's label, for a cue or its note. */
  label: string | null
  text: string
  /** Where it goes: a cue by its entry, a note by its region, a bookmark by its place. */
  entryId?: number
  region?: Region
  place?: Place
}

export interface ScriptFind {
  status: ScriptTextStatus
  /** The desk's message for a state that is not ready. */
  message: string | null
  /** The book's pages the index names as scans, null until it is read. */
  scannedPages: ReadonlySet<number> | null
  query: string
  setQuery: (query: string) => void
  /** Each script hit's boxes on the book's pages, in page and reading order. */
  hits: Region[]
  /** The hit stepped to, or -1 before the first step of these hits. */
  current: number
  setCurrent: (index: number) => void
  otherHits: OtherHit[]
  /** The PDF's own outline, once the index is read. */
  outline: NonNullable<ScriptTextIndex['outline']>
}

/**
 * Find in the Prompt Book (prompt-book navigation plan D2): the desk's index of the script, fetched
 * once per script and polled while the desk is still reading it, searched as the operator types by
 * the mirror of the desk's match rule, beside the cue names, cue notes and script notes. Only the
 * book's [pageCount] pages are searched or counted, as on the desk.
 */
export function useScriptFind({
  projectId,
  scriptHash,
  pageCount,
  cueOrder,
  cueNotesByCue,
  annotations,
  bookmarks,
}: {
  projectId: number
  scriptHash: string | null
  pageCount: number
  cueOrder: FlatCue[]
  cueNotesByCue: Map<number, string>
  annotations: AnnotationDto[]
  /** In script order. */
  bookmarks: readonly BookmarkDto[]
}): ScriptFind {
  const [polling, setPolling] = useState(0)
  const { data, isError } = useProjectScriptTextQuery(
    { projectId, scriptHash: scriptHash ?? '' },
    { skip: scriptHash == null, pollingInterval: polling },
  )
  const building = data?.state === 'BUILDING'
  useEffect(() => setPolling(building ? BUILDING_POLL_MS : 0), [building])

  const index: ScriptTextIndex | null = data?.state === 'READY' ? data.index : null
  const status: ScriptTextStatus =
    data == null
      ? isError
        ? 'error'
        : 'loading'
      : data.state === 'READY'
        ? 'ready'
        : data.state === 'BUILDING'
          ? 'building'
          : data.state === 'SCRIPT_MISSING'
            ? 'missing'
            : 'unreadable'
  const message = data != null && data.state !== 'READY' ? data.message : null

  const folded = useMemo(() => index?.pages.map((p) => foldLines(p.lines.map((l) => l.text))) ?? [], [index])
  const scannedPages = useMemo(
    () => (index ? new Set(index.pages.filter((p) => p.scanned && p.page < pageCount).map((p) => p.page)) : null),
    [index, pageCount],
  )

  const [query, setQuery] = useState('')

  const hits = useMemo(
    () =>
      index
        ? searchFolded(folded, query)
            .filter((hit) => hit.page < pageCount)
            .map((hit) => hitRects(index, hit))
        : [],
    [index, folded, query, pageCount],
  )
  // A step belongs to the hits it was taken in: new hits (a new query, script or index) start unstepped.
  const [step, setStep] = useState<{ hits: Region[]; index: number } | null>(null)
  const current = step != null && step.hits === hits ? step.index : -1
  const setCurrent = useCallback((next: number) => setStep({ hits, index: next }), [hits])

  const otherHits = useMemo(() => {
    const needle = foldText(query)
    if (needle === '') return []
    const out: OtherHit[] = []
    for (const bookmark of bookmarks) {
      const text = bookmarkText(bookmark)
      if (foldText(text).includes(needle)) {
        out.push({ key: `bookmark-${bookmark.id}`, kind: 'Bookmark', label: null, text, place: { page: bookmark.page, y: bookmark.y } })
      }
    }
    const seenCues = new Set<number>()
    for (const cue of cueOrder) {
      if (seenCues.has(cue.cueId)) continue
      seenCues.add(cue.cueId)
      if (cue.name && foldText(cue.name).includes(needle)) {
        out.push({ key: `cue-${cue.cueId}`, kind: 'Cue', label: cue.label, text: cue.name, entryId: cue.entryId })
      }
      const notes = cueNotesByCue.get(cue.cueId)
      if (notes && foldText(notes).includes(needle)) {
        out.push({ key: `cue-note-${cue.cueId}`, kind: 'Cue note', label: cue.label, text: notes, entryId: cue.entryId })
      }
    }
    for (const note of annotations) {
      if (note.text && foldText(note.text).includes(needle)) {
        out.push({ key: `note-${note.id}`, kind: 'Note', label: null, text: note.text, region: note.region })
      }
    }
    return out.slice(0, MAX_OTHER_HITS)
  }, [query, cueOrder, cueNotesByCue, annotations, bookmarks])

  const outline = useMemo(() => index?.outline ?? [], [index])

  return { status, message, scannedPages, query, setQuery, hits, current, setCurrent, otherHits, outline }
}
