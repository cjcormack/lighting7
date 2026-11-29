/**
 * The Prompt Book's find: a mirror of the desk's one match rule (`promptbook/ScriptTextMatcher.kt`,
 * prompt-book navigation plan P1), kept here so a search runs as the operator types. Both sides read
 * `src/test/resources/promptBook/textSearch.fixture.json`; change the rule there and in Kotlin first.
 *
 * Case, accents and quote style are ignored, each run of whitespace is one space, and a query may run
 * from the end of one line into the next, never from one page into the next.
 */
import type { Rect, ScriptTextIndex } from '../../api/promptBooksApi'

/** One place a query was found: its page and each line it touches, as `[start, end)` in that line. */
export interface TextHit {
  page: number
  spans: { line: number; start: number; end: number }[]
}

/** A page's lines folded into one string, each character traced to its line and source characters. */
export interface FoldedPage {
  text: string
  line: Int32Array
  char: Int32Array
  charEnd: Int32Array
}

// Java's `Character.isWhitespace || isSpaceChar`: the space, line and paragraph separators (a
// non-breaking space included), and the control whitespace, U+001C–U+001F among it.
const SEPARATOR = /^[\p{Zs}\p{Zl}\p{Zp}\t\n\v\f\r]$/u
const isWhitespace = (ch: string) => SEPARATOR.test(ch) || (ch >= '\u001C' && ch <= '\u001F')
const MARK = /^\p{Mn}$/u
const QUOTES = new Map<string, string>([
  ...[...'‘’‚‛′`´'].map((c) => [c, "'"] as [string, string]),
  ...[...'“”„‟″«»'].map((c) => [c, '"'] as [string, string]),
])

/** One code point as the rule reads it: `' '` for whitespace, `''` for a mark it drops. */
function foldCodePoint(cp: string): string {
  if (isWhitespace(cp)) return ' '
  const quote = QUOTES.get(cp)
  if (quote) return quote
  let out = ''
  // Per UTF-16 unit, as Kotlin's `for (ch in decomposed)` walks it.
  const decomposed = cp.normalize('NFKD')
  for (let i = 0; i < decomposed.length; i += 1) {
    const ch = decomposed[i]
    if (MARK.test(ch)) continue
    const q = QUOTES.get(ch)
    if (q) {
      out += q
      continue
    }
    if (isWhitespace(ch)) {
      out += ' '
      continue
    }
    out += ch.toLowerCase()
  }
  return out
}

/** A page's lines folded as the rule folds them, a single space at each line break. */
export function foldLines(lines: readonly string[]): FoldedPage {
  let out = ''
  const lineOf: number[] = []
  const charOf: number[] = []
  const endOf: number[] = []
  const space = (line: number, char: number, end: number) => {
    if (out.length === 0 || out.endsWith(' ')) return
    out += ' '
    lineOf.push(line)
    charOf.push(char)
    endOf.push(end)
  }
  lines.forEach((line, lineIndex) => {
    if (lineIndex > 0) space(lineIndex, -1, -1)
    let i = 0
    while (i < line.length) {
      const cp = String.fromCodePoint(line.codePointAt(i)!)
      const width = cp.length
      const folded = foldCodePoint(cp)
      if (folded === ' ') {
        space(lineIndex, i, i + width)
      } else {
        for (const c of folded) {
          // A folded character is always one UTF-16 unit here; a surrogate pair would be two pushes.
          for (let u = 0; u < c.length; u += 1) {
            out += c[u]
            lineOf.push(lineIndex)
            charOf.push(i)
            endOf.push(i + width)
          }
        }
      }
      i += width
    }
  })
  return { text: out, line: Int32Array.from(lineOf), char: Int32Array.from(charOf), charEnd: Int32Array.from(endOf) }
}

/** [text] folded as the rule folds it, for a query or a comparison. */
export function foldText(text: string): string {
  return foldLines([text]).text.trim()
}

function spansOf(folded: FoldedPage, start: number, end: number): TextHit['spans'] {
  const spans: TextHit['spans'] = []
  for (let i = start; i < end; i += 1) {
    // A space standing for a line break belongs to neither line.
    if (folded.char[i] < 0) continue
    const line = folded.line[i]
    const last = spans[spans.length - 1]
    if (last && last.line === line) last.end = folded.charEnd[i]
    else spans.push({ line, start: folded.char[i], end: folded.charEnd[i] })
  }
  return spans
}

/** Every non-overlapping hit of [query] in pages already folded, in page and reading order. */
export function searchFolded(pages: readonly FoldedPage[], query: string, onlyPage?: number): TextHit[] {
  const needle = foldText(query)
  if (needle === '') return []
  const hits: TextHit[] = []
  pages.forEach((folded, page) => {
    if (onlyPage != null && page !== onlyPage) return
    let from = 0
    for (;;) {
      const at = folded.text.indexOf(needle, from)
      if (at < 0) break
      hits.push({ page, spans: spansOf(folded, at, at + needle.length) })
      from = at + needle.length
    }
  })
  return hits
}

/** [searchFolded] over pages given as their lines. */
export function searchPages(pages: readonly (readonly string[])[], query: string, onlyPage?: number): TextHit[] {
  return searchFolded(pages.map(foldLines), query, onlyPage)
}

/** A hit's boxes in page coordinates, one per line it touches, from the index's character edges. */
export function hitRects(index: ScriptTextIndex, hit: TextHit): Rect[] {
  const page = index.pages[hit.page]
  return hit.spans.map((span) => {
    const line = page.lines[span.line]
    const left = line.cx[span.start] ?? line.x
    const right = line.cx[span.end] ?? line.x + line.w
    return { page: hit.page, x: left, y: line.y, w: Math.max(0, right - left), h: line.h }
  })
}
