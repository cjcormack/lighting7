// Type definitions for the prompt-book API — the operator's script view.
//
// A prompt-book binds one imported PDF script to the project's show:
//   • the script is identified by content hash (never filename),
//   • cue anchors pin cues to normalized regions on script pages,
//   • free annotations carry operator commentary (notes, cuts, freetext).
// The cue's lighting payload stays in the cue stack — anchors store only the binding.

/** A rectangle on a single script page, normalized to [0,1]. y grows downward. */
export interface Rect {
  /** 0-based page index within the PDF. */
  page: number
  x: number
  y: number
  w: number
  h: number
}

/** One-or-more rects — multiple rects span page breaks / wrapped lines. */
export type Region = Rect[]

export type AnnotationKind = 'NOTE' | 'STRIKETHROUGH' | 'FREETEXT'

/**
 * Severity/intent of a NOTE — drives the callout colour in the reader
 * (NOTE=blue, WARN=amber, SAFETY=red). Only meaningful for NOTE annotations;
 * null (or on non-NOTE kinds) reads as NOTE.
 */
export type NoteTone = 'NOTE' | 'WARN' | 'SAFETY'

/** An anchor pins a stack **entry** to the script: a shared cue has one per entry it is anchored by. */
export interface CueAnchorDto {
  cueId: number
  entryId: number
  region: Region
  /** Cached display label ("LX 12") — rendering convenience, not identity. */
  label: string | null
}

/**
 * A cue's reading position in the project's prompt book — the anchor region reduced
 * server-side to its earliest rect (topmost line on the lowest page). Served by
 * GET projects/{id}/cue-locations for the Run view; the frontend turns `{page, y}`
 * into a "top of p. 9"-style label. Project-scoped and book-agnostic.
 */
export interface CueLocationDto {
  cueId: number
  /** The entry at this position: an anchored one, or a follower at its head's. A shared cue has one per place. */
  entryId: number
  page: number
  y: number
}

export interface AnnotationDto {
  id: number
  kind: AnnotationKind
  region: Region
  text: string | null
  color: string | null
  tone: NoteTone | null
}

/** What a bookmark marks (prompt-book navigation plan D3). */
export type BookmarkKind = 'ACT' | 'SCENE' | 'NUMBER' | 'OTHER'

/** A point on the script naming an act, scene or number: a page counted from 0 and a height down it. */
export interface BookmarkDto {
  id: number
  kind: BookmarkKind
  title: string
  /** A short label, *I.3* or *#7*. */
  label: string | null
  page: number
  y: number
}

export interface BookmarkRequest {
  kind: BookmarkKind
  title: string
  label?: string | null
  page: number
  y: number
  /** On the whole-outline write only: the bookmark this row updates. */
  id?: number
}

/** *Add as stack marker* (D4): a bookmark's marker, added now or found already directly before the cue. */
export interface BookmarkMarkerDto {
  bookmarkId: number
  title: string
  added: boolean
  stackId: number
  stackName: string
  markerEntryId: number
  /** The cue entry the marker sits before. */
  beforeEntryId: number
}

export interface BookmarkMarkersResponse {
  markers: BookmarkMarkerDto[]
  /** Bookmarks with no cue anchored after them, which have no marker. */
  noCueAfter: { bookmarkId: number; title: string; message: string }[]
}

export interface PromptBookDetails {
  scriptHash: string
  scriptFileName: string | null
  pageCount: number
  /**
   * Leading front-matter (cover/title) PDF pages before the script's printed page 1.
   * Cue page labels subtract this so the number shown matches the script's own
   * numbering. 0 = no cover page (the raw PDF index + 1).
   */
  coverPages: number
  anchors: CueAnchorDto[]
  annotations: AnnotationDto[]
  /** In script order. */
  bookmarks: BookmarkDto[]
  canEdit: boolean
}

export interface NewPromptBookRequest {
  scriptHash: string
  pageCount: number
  scriptFileName?: string
  /** Leading front-matter pages; omitted on import (defaults to 0), set later in the toolbar. */
  coverPages?: number
}

export interface UpsertAnchorRequest {
  region: Region
  label?: string
}

export interface AnnotationRequest {
  kind: AnnotationKind
  region: Region
  text?: string
  color?: string
  tone?: NoteTone
}

export interface ScriptUploadResponse {
  scriptHash: string
  sizeBytes: number
}

/**
 * URL for the stored script PDF. Content-addressed, so the response is served
 * immutable — feed this straight to react-pdf's `file` prop and let HTTP caching
 * do the rest. Kept out of RTK Query on purpose: it's binary, not state.
 */
export function scriptDocUrl(projectId: number, scriptHash: string): string {
  return `/api/rest/projects/${projectId}/prompt-book/scripts/${scriptHash}`
}

/** A line of the script as the desk read it, in the book's page fractions (`docs/prompt-book-engineering.md`). */
export interface ScriptTextLine {
  text: string
  x: number
  y: number
  w: number
  h: number
  /** Each character's left edge, then the last one's right edge: `text.length + 1` values. */
  cx: number[]
}

export interface ScriptTextPage {
  /** Counted from 0, as the book's rects are. */
  page: number
  /** Too little text to be a typed page, likely a scan (no OCR). */
  scanned: boolean
  lines: ScriptTextLine[]
}

/** The desk's per-page reading of the script (prompt-book navigation plan D1). */
export interface ScriptTextIndex {
  version: number
  scriptHash: string
  pageCount: number
  pages: ScriptTextPage[]
  outline?: { title: string; level: number; page: number; y?: number }[]
}

/**
 * `GET …/prompt-book/text`: the index once read, or why not yet. `BUILDING` is answered with a 202
 * and asks to be retried; none of the four is ever an empty index.
 */
export type ScriptTextResponse =
  | { state: 'READY'; scriptHash: string; index: ScriptTextIndex }
  | { state: 'BUILDING' | 'SCRIPT_MISSING' | 'UNREADABLE'; scriptHash: string; message: string }
