import { describe, expect, it } from 'vitest'
import vectors from '../../../../src/test/resources/promptBook/textSearch.fixture.json'
import type { ScriptTextIndex } from '../../api/promptBooksApi'
import { foldText, hitRects, searchPages, type TextHit } from './textSearch'

interface SearchCase {
  name: string
  pages: string[][]
  query: string
  page?: number
  hits: TextHit[]
}

describe('the match rule, held to the desk’s vector', () => {
  it.each(vectors.fold)('folds $in', ({ in: input, out }) => {
    expect(foldText(input)).toBe(out)
  })

  it.each(vectors.search as SearchCase[])('$name', ({ pages, query, page, hits }) => {
    expect(searchPages(pages, query, page)).toEqual(hits)
  })
})

describe('hitRects', () => {
  it('boxes a hit that starts mid-line on its own characters, one box per line', () => {
    const index: ScriptTextIndex = {
      version: 1,
      scriptHash: 'h',
      pageCount: 1,
      pages: [
        {
          page: 0,
          scanned: false,
          lines: [
            { text: 'ab cd', x: 0.1, y: 0.2, w: 0.5, h: 0.02, cx: [0.1, 0.2, 0.3, 0.4, 0.5, 0.6] },
            { text: 'ef', x: 0.1, y: 0.25, w: 0.2, h: 0.02, cx: [0.1, 0.2, 0.3] },
          ],
        },
      ],
    }
    const [hit] = searchPages([['ab cd', 'ef']], 'cd e')
    expect(hitRects(index, hit)).toEqual([
      { page: 0, x: 0.4, y: 0.2, w: expect.closeTo(0.2, 9), h: 0.02 },
      { page: 0, x: 0.1, y: 0.25, w: expect.closeTo(0.1, 9), h: 0.02 },
    ])
  })
})
