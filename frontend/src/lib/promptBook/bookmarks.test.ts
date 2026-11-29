import { describe, expect, it } from 'vitest'
import type { BookmarkDto, CueAnchorDto } from '../../api/promptBooksApi'
import {
  bookmarksInOrder,
  contentsRows,
  crumbText,
  guessBookmarkKind,
  outlineBookmarks,
  sectionEnds,
  sectionsAt,
  titleFromSelection,
  withBookmarkHeadings,
  type Place,
} from './bookmarks'
import type { ShowRailRow } from './geometry'

const mark = (id: number, kind: BookmarkDto['kind'], page: number, y: number, label: string | null = null): BookmarkDto => ({
  id,
  kind,
  title: `B${id}`,
  label,
  page,
  y,
})

// The cases `BookmarkSectionsTest` holds the desk's rule to.
const act1 = mark(1, 'ACT', 0, 0.1)
const scene1 = mark(2, 'SCENE', 0, 0.1)
const number = mark(3, 'NUMBER', 1, 0.5)
const scene2 = mark(4, 'SCENE', 2, 0.2)
const other = mark(5, 'OTHER', 2, 0.6)
const act2 = mark(6, 'ACT', 4, 0)
const ordered = bookmarksInOrder([act2, other, scene2, number, scene1, act1])
const under = (page: number, y: number) => sectionsAt(ordered, { page, y }).map((b) => b.id)

describe('the book’s sections (prompt-book navigation plan D3)', () => {
  it('names the act, then its other sections in script order, at a section’s edges', () => {
    expect(under(0, 0.05)).toEqual([])
    expect(under(0, 0.1)).toEqual([1, 2])
    expect(under(1, 0.9)).toEqual([1, 2, 3])
    expect(under(2, 0.19)).toEqual([1, 2, 3])
    expect(under(2, 0.2)).toEqual([1, 3, 4])
    expect(under(3, 0)).toEqual([1, 3, 4, 5])
    expect(under(4, 0)).toEqual([6])
  })

  it('orders an act before a scene at one place', () => {
    expect(bookmarksInOrder([mark(1, 'SCENE', 0, 0), mark(2, 'ACT', 0, 0)]).map((b) => b.id)).toEqual([2, 1])
  })

  it('ends a run at the next bookmark of its kind or an act', () => {
    const ends = sectionEnds(ordered)
    expect(ends.get(1)).toEqual({ page: 4, y: 0 })
    expect(ends.get(2)).toEqual({ page: 2, y: 0.2 })
    expect(ends.get(3)).toEqual({ page: 4, y: 0 })
    expect(ends.get(6)).toBeNull()
  })

  it('lists the cues anchored inside each bookmark', () => {
    const anchor = (entryId: number, page: number, y: number): CueAnchorDto => ({
      cueId: entryId,
      entryId,
      label: null,
      region: [{ page, x: 0.1, y, w: 0.5, h: 0.02 }],
    })
    const rows = contentsRows(ordered, [anchor(12, 2, 0.3), anchor(11, 0, 0.5), anchor(13, 4, 0.1)])
    expect(Object.fromEntries(rows.map((r) => [r.bookmark.id, r.entryIds]))).toEqual({
      1: [11, 12],
      2: [11],
      3: [12],
      4: [12],
      5: [],
      6: [13],
    })
  })
})

describe('a bookmark’s words', () => {
  it('names a crumb by its label and title, a number by its label alone', () => {
    expect(crumbText({ ...act1, title: 'Act 1' })).toBe('Act 1')
    expect(crumbText({ ...scene1, title: 'The Kitchen', label: 'I.2' })).toBe('I.2 The Kitchen')
    expect(crumbText({ ...number, title: 'Salt and Tallow', label: '#2' })).toBe('#2')
  })

  it('guesses a kind from a heading', () => {
    expect(guessBookmarkKind('ACT ONE')).toBe('ACT')
    expect(guessBookmarkKind('Scene 3: The Kitchen')).toBe('SCENE')
    expect(guessBookmarkKind('No. 7 Salt and Tallow')).toBe('NUMBER')
    expect(guessBookmarkKind('#12 Finale')).toBe('NUMBER')
    expect(guessBookmarkKind('Prologue')).toBe('OTHER')
    expect(guessBookmarkKind('Actor’s note')).toBe('OTHER')
    expect(guessBookmarkKind('Scenery change')).toBe('OTHER')
  })

  it('tidies a selection into a title', () => {
    expect(titleFromSelection('  SCENE 2\n  The   Kitchen ')).toBe('SCENE 2 The Kitchen')
  })

  it('reads the PDF’s outline as bookmarks on the book’s pages, the kind from the words or else the level', () => {
    const outline = [
      { title: 'Act One', level: 0, page: 0 },
      { title: 'The Battlements', level: 1, page: 1, y: 0.2 },
      { title: 'Lament', level: 2, page: 2 },
      { title: 'Appendix', level: 0, page: 9 },
    ]
    expect(outlineBookmarks(outline, 5)).toEqual([
      { kind: 'ACT', title: 'Act One', page: 0, y: 0 },
      { kind: 'SCENE', title: 'The Battlements', page: 1, y: 0.2 },
      { kind: 'NUMBER', title: 'Lament', page: 2, y: 0 },
    ])
    expect(outlineBookmarks([{ title: 'Opening', level: 0, page: 0 }], 5)[0].kind).toBe('SCENE')
  })
})

describe('withBookmarkHeadings', () => {
  const cueRow = (entryId: number, stackId = 1): ShowRailRow => ({
    type: 'cue',
    cue: { entryId, cueId: entryId, label: `Q${entryId}`, name: '', fadeMs: null, fadeCurve: 'LINEAR', stackId, stackName: 'S' },
  })
  const marker = (id: number, name: string): ShowRailRow => ({ type: 'separator', source: 'cue', id, name })
  const read = (rows: ReturnType<typeof withBookmarkHeadings>) =>
    rows.map((r) =>
      r.type === 'bookmark' ? `[${r.bookmark.title}:${r.cueCount}]` : r.type === 'cue' ? `Q${r.cue.entryId}` : r.type === 'separator' ? `|${r.name}|` : `#${r.stackName}`,
    )
  const act = { ...mark(1, 'ACT', 0, 0), title: 'Act 1' }
  const kitchen = { ...mark(2, 'SCENE', 3, 0.5), title: 'The Kitchen', label: 'I.2' }

  it('puts each heading before the first cue placed at or after it, and moves a cue with its anchor', () => {
    const places = new Map<number, Place>([[1, { page: 1, y: 0.1 }], [2, { page: 2, y: 0.9 }], [3, { page: 4, y: 0 }]])
    const rows = [cueRow(1), cueRow(2), cueRow(3)]
    expect(read(withBookmarkHeadings(rows, [act, kitchen], (id) => places.get(id) ?? null))).toEqual([
      '[Act 1:3]', 'Q1', 'Q2', '[The Kitchen:1]', 'Q3',
    ])
    places.set(2, { page: 3, y: 0.5 })
    expect(read(withBookmarkHeadings(rows, [act, kitchen], (id) => places.get(id) ?? null))).toEqual([
      '[Act 1:3]', 'Q1', '[The Kitchen:2]', 'Q2', 'Q3',
    ])
  })

  it('closes the rail with the headings no cue reaches, and leaves a placeless cue above them', () => {
    expect(read(withBookmarkHeadings([cueRow(1)], [act, kitchen], () => null))).toEqual(['Q1', '[Act 1:0]', '[The Kitchen:0]'])
  })

  it('hides a stack marker only directly under a heading that says the same', () => {
    const places = new Map<number, Place>([[1, { page: 0, y: 0.5 }], [2, { page: 3, y: 0.6 }], [3, { page: 3, y: 0.7 }]])
    const rows = [marker(10, 'act 1 '), cueRow(1), marker(11, 'I.2 The Kitchen'), cueRow(2), marker(12, 'The Kitchen'), cueRow(3)]
    expect(read(withBookmarkHeadings(rows, [act, kitchen], (id) => places.get(id) ?? null))).toEqual([
      '[Act 1:3]', 'Q1', '[The Kitchen:2]', 'Q2', '|The Kitchen|', 'Q3',
    ])
    const other = [marker(13, 'Interval'), cueRow(1)]
    expect(read(withBookmarkHeadings(other, [act], (id) => places.get(id) ?? null))).toEqual(['[Act 1:1]', '|Interval|', 'Q1'])
  })

  it('hides a marker the desk put before the first anchored cue, below an unanchored one under the heading', () => {
    const places = new Map<number, Place>([[1, { page: 3, y: 0.6 }], [2, { page: 3, y: 0.6 }], [3, { page: 3, y: 0.7 }]])
    const rows = [cueRow(1), marker(11, 'The Kitchen'), cueRow(2), marker(12, 'The Kitchen'), cueRow(3)]
    expect(read(withBookmarkHeadings(rows, [kitchen], (id) => places.get(id) ?? null, (id) => id !== 1))).toEqual([
      '[The Kitchen:3]', 'Q1', 'Q2', '|The Kitchen|', 'Q3',
    ])
  })

  it('keeps a stack header above the headings of its first cue', () => {
    const rows: ShowRailRow[] = [{ type: 'header', stackId: 2, stackName: 'Two' }, marker(14, 'Act 1'), cueRow(1, 2)]
    expect(read(withBookmarkHeadings(rows, [act], () => ({ page: 0, y: 0.5 })))).toEqual(['#Two', '[Act 1:1]', 'Q1'])
  })

  it('with no bookmarks is the rail as it was', () => {
    const rows = [marker(1, 'Act 1'), cueRow(1)]
    expect(withBookmarkHeadings(rows, [], () => null)).toEqual(rows)
  })
})
