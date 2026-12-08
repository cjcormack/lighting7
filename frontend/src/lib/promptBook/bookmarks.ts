// The script's contents (prompt-book navigation plan D3, D5): how bookmarks divide the book, what
// sits inside each, and the words the view shows for them. The division is the desk's rule,
// `promptbook/BookmarkSections.kt`: a section runs from its bookmark to the next of its kind or an
// ACT, so a number may start in one scene and end in the next.

import type { BookmarkDto, BookmarkKind, BookmarkRequest, CueAnchorDto, ScriptTextIndex } from '../../api/promptBooksApi'
import { scriptPosition } from './desync'
import type { ShowRailRow } from './geometry'

export const BOOKMARK_KINDS: readonly BookmarkKind[] = ['ACT', 'SCENE', 'NUMBER', 'OTHER']

export const BOOKMARK_KIND_LABEL: Record<BookmarkKind, string> = {
  ACT: 'Act',
  SCENE: 'Scene',
  NUMBER: 'Number',
  OTHER: 'Other',
}

/** A place in the book: a page counted from 0 and a height down it. */
export interface Place {
  page: number
  y: number
}

function before(a: Place, b: Place): boolean {
  return a.page < b.page || (a.page === b.page && a.y < b.y)
}

/** [bookmarks] in script order; at one place an act first, then id order. */
export function bookmarksInOrder(bookmarks: readonly BookmarkDto[]): BookmarkDto[] {
  return [...bookmarks].sort(
    (a, b) =>
      a.page - b.page || a.y - b.y || Number(a.kind !== 'ACT') - Number(b.kind !== 'ACT') || a.id - b.id,
  )
}

/** Whether a bookmark of [next] ends a section begun by one of [kind]. */
export function closes(next: BookmarkKind, kind: BookmarkKind): boolean {
  return next === 'ACT' || next === kind
}

/** The sections open at [place]: the act, then the others in script order. A bookmark's own place is inside it. */
export function sectionsAt(ordered: readonly BookmarkDto[], place: Place): BookmarkDto[] {
  const open = new Map<BookmarkKind, BookmarkDto>()
  for (const bookmark of ordered) {
    if (before(place, bookmark)) break
    if (bookmark.kind === 'ACT') open.clear()
    open.delete(bookmark.kind)
    open.set(bookmark.kind, bookmark)
  }
  const act = open.get('ACT')
  open.delete('ACT')
  return [...(act ? [act] : []), ...open.values()]
}

/** Each bookmark's run's end, by id: the place of the next bookmark that closes it, or null for the script's end. */
export function sectionEnds(ordered: readonly BookmarkDto[]): Map<number, Place | null> {
  const out = new Map<number, Place | null>()
  ordered.forEach((bookmark, i) => {
    const next = ordered.slice(i + 1).find((b) => closes(b.kind, bookmark.kind))
    out.set(bookmark.id, next ? { page: next.page, y: next.y } : null)
  })
  return out
}

/** Whether [place] falls in [bookmark]'s run, which ends at [end]. */
export function insideSection(bookmark: Place, end: Place | null, place: Place): boolean {
  return !before(place, bookmark) && (end == null || before(place, end))
}

/** One bookmark as Contents lists it: the cue entries anchored inside it, in script order. */
export interface ContentsRow {
  bookmark: BookmarkDto
  entryIds: number[]
}

/** Every bookmark in script order with the entries whose anchors fall in its run ([anchors] in force only). */
export function contentsRows(bookmarks: readonly BookmarkDto[], anchors: readonly CueAnchorDto[]): ContentsRow[] {
  const ordered = bookmarksInOrder(bookmarks)
  const ends = sectionEnds(ordered)
  const placed = anchors
    .map((a) => ({ entryId: a.entryId, place: scriptPosition(a.region) }))
    .sort((a, b) => a.place.page - b.place.page || a.place.y - b.place.y)
  return ordered.map((bookmark) => ({
    bookmark,
    entryIds: placed.filter((p) => insideSection(bookmark, ends.get(bookmark.id) ?? null, p.place)).map((p) => p.entryId),
  }))
}

/** How a crumb names a bookmark: *Act 1*, *I.2 The Kitchen*, *#2*. */
export function crumbText(bookmark: BookmarkDto): string {
  if (bookmark.label == null) return bookmark.title
  return bookmark.kind === 'NUMBER' ? bookmark.label : `${bookmark.label} ${bookmark.title}`
}

/** A row's words in Contents and ⌘K: the label before the title. */
export function bookmarkText(bookmark: Pick<BookmarkDto, 'title' | 'label'>): string {
  return bookmark.label == null ? bookmark.title : `${bookmark.label} ${bookmark.title}`
}

const KIND_PATTERNS: readonly [RegExp, BookmarkKind][] = [
  [/^\s*(act|part)\b/i, 'ACT'],
  [/^\s*(scene\b|sc\.)/i, 'SCENE'],
  [/^\s*(#\s*\d|no\.?\s*\d|number\s+\d|song\b|reprise\b|finale\b|overture\b|entr'?acte\b)/i, 'NUMBER'],
]

/** The kind a heading's words suggest — *ACT ONE*, *Scene 3*, *No. 7* — else OTHER. */
export function guessBookmarkKind(title: string): BookmarkKind {
  return KIND_PATTERNS.find(([pattern]) => pattern.test(title))?.[1] ?? 'OTHER'
}

/** A selection's words tidied into a title: one line, its runs of space collapsed, at most 200 characters. */
export function titleFromSelection(text: string): string {
  return text.replace(/\s+/g, ' ').trim().slice(0, 200)
}

/**
 * The PDF's own outline as bookmarks: each item's kind guessed from its title, else from its level
 * (the top level an act where there are deeper ones, the next a scene, deeper a number). Only the
 * book's pages; an item with no height marks its page's top.
 */
export function outlineBookmarks(outline: ScriptTextIndex['outline'], pageCount: number): BookmarkRequest[] {
  const items = (outline ?? []).filter((item) => item.page >= 0 && item.page < pageCount && item.title.trim() !== '')
  const deep = items.some((item) => item.level > 0)
  return items.map((item) => {
    const guessed = guessBookmarkKind(item.title)
    const byLevel: BookmarkKind = item.level === 0 ? (deep ? 'ACT' : 'SCENE') : item.level === 1 ? 'SCENE' : 'NUMBER'
    return {
      kind: guessed === 'OTHER' ? byLevel : guessed,
      title: titleFromSelection(item.title),
      page: item.page,
      y: Math.min(1, Math.max(0, item.y ?? 0)),
    }
  })
}

/** A rail row: the show's own, or a bookmark's heading over the cues placed inside it (D4). */
export type BookRailRow = ShowRailRow | { type: 'bookmark'; bookmark: BookmarkDto; cueCount: number }

/** Whether a stack marker says what [bookmark]'s heading already says: its title, or its label and title. */
export function markerMatches(name: string, bookmark: Pick<BookmarkDto, 'title' | 'label'>): boolean {
  const fold = (text: string) => text.replace(/\s+/g, ' ').trim().toLowerCase()
  const n = fold(name)
  return n === fold(bookmark.title) || n === fold(bookmarkText(bookmark))
}

/**
 * The rail's rows with the book's headings (prompt-book navigation plan D4). The rail keeps the show's
 * order; each bookmark's heading is drawn before the first cue placed at or after it ([placeOf]: a
 * cue's anchor, else the neighbour's the book borrows; null for a cue with neither), above the stack
 * markers directly before that cue, and the headings no cue reaches close the rail. A stack marker
 * is left out where its name matches a heading drawn since the last [anchored] cue, since the desk
 * puts a bookmark's marker before the first anchored cue after it. Each heading counts the cues
 * placed inside its section.
 */
export function withBookmarkHeadings(
  rows: readonly ShowRailRow[],
  ordered: readonly BookmarkDto[],
  placeOf: (entryId: number) => Place | null,
  anchored: (entryId: number) => boolean = (entryId) => placeOf(entryId) != null,
): BookRailRow[] {
  if (ordered.length === 0) return [...rows]
  const ends = sectionEnds(ordered)
  const counts = new Map<number, number>()
  for (const row of rows) {
    if (row.type !== 'cue') continue
    const place = placeOf(row.cue.entryId)
    if (place == null) continue
    for (const bookmark of ordered) {
      if (before(place, bookmark)) break
      if (insideSection(bookmark, ends.get(bookmark.id) ?? null, place)) counts.set(bookmark.id, (counts.get(bookmark.id) ?? 0) + 1)
    }
  }

  const out: BookRailRow[] = []
  let next = 0
  let pending: ShowRailRow[] = []
  // The headings drawn since the last anchored cue or stack header: what a marker below them would repeat.
  let run: BookmarkDto[] = []
  const heading = (bookmark: BookmarkDto) => {
    out.push({ type: 'bookmark', bookmark, cueCount: counts.get(bookmark.id) ?? 0 })
    run.push(bookmark)
  }
  const flushPending = () => {
    for (const row of pending) {
      if (row.type === 'separator' && row.source === 'cue' && run.some((b) => markerMatches(row.name, b))) continue
      out.push(row)
    }
    pending = []
  }
  for (const row of rows) {
    if (row.type === 'separator') {
      pending.push(row)
      continue
    }
    if (row.type === 'header') {
      flushPending()
      out.push(row)
      run = []
      continue
    }
    const place = placeOf(row.cue.entryId)
    if (place != null) {
      while (next < ordered.length && !before(place, ordered[next])) heading(ordered[next++])
    }
    flushPending()
    out.push(row)
    if (anchored(row.cue.entryId)) run = []
  }
  flushPending()
  while (next < ordered.length) heading(ordered[next++])
  return out
}
