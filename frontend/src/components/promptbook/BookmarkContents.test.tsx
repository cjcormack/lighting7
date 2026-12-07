// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import type { BookmarkDto } from '@/api/promptBooksApi'
import { createPlaceStore } from '@/lib/promptBook/placeStore'
import { BookmarkContents } from './BookmarkContents'

const act: BookmarkDto = { id: 1, kind: 'ACT', title: 'Act 1', label: null, page: 1, y: 0 }
const scene: BookmarkDto = { id: 2, kind: 'SCENE', title: 'The island', label: 'I.2', page: 6, y: 0 }

describe('Contents (show-time plan §4)', () => {
  it('marks an act row with the stopwatch, whose tooltip says it times show time; a scene row has none', () => {
    render(
      <BookmarkContents
        ordered={[act, scene]}
        rows={[
          { bookmark: act, entryIds: [] },
          { bookmark: scene, entryIds: [] },
        ]}
        labelByEntry={new Map()}
        coverPages={0}
        places={createPlaceStore()}
        onGo={vi.fn()}
        outlineCount={0}
      />,
    )
    fireEvent.click(screen.getByTitle('Contents'))
    const actRow = document.querySelector('[data-contents-row="1"]')!
    const glyph = actRow.querySelector('[data-times-show-time]')!
    expect(glyph.getAttribute('title')).toMatch(/^Times show time/)
    expect(document.querySelector('[data-contents-row="2"] [data-times-show-time]')).toBeNull()
  })
})
