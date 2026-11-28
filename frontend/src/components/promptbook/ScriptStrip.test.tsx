// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render } from '@testing-library/react'
import type { AnnotationDto, BookmarkDto } from '../../api/promptBooksApi'
import { createViewportStore } from '../../lib/promptBook/placeStore'
import { placeAtFraction, ScriptStrip, stripFraction } from './ScriptStrip'

afterEach(cleanup)

/** A ten-page book: an act and a number, two cues one of them live, a hit, and a warn and a plain note. */
const bookmarks: BookmarkDto[] = [
  { id: 1, kind: 'ACT', title: 'Act 1', label: null, page: 0, y: 0 },
  { id: 2, kind: 'NUMBER', title: 'Waltz', label: '#1', page: 5, y: 0.5 },
]
const note = (id: number, tone: AnnotationDto['tone'], page: number): AnnotationDto => ({
  id,
  kind: 'NOTE',
  tone,
  text: 'x',
  color: null,
  region: [{ page, x: 0.1, y: 0.5, w: 0.2, h: 0.02 }],
})

function strip(onSeek = vi.fn()) {
  const viewport = createViewportStore()
  const view = render(
    <ScriptStrip
      pageCount={10}
      bookmarks={bookmarks}
      cues={[
        { entryId: 11, place: { page: 2, y: 0 } },
        { entryId: 12, place: { page: 7, y: 0.5 } },
      ]}
      liveEntryId={12}
      hits={[[{ page: 9, x: 0, y: 0, w: 0.1, h: 0.02 }]]}
      annotations={[note(1, 'WARN', 4), note(2, 'NOTE', 6)]}
      viewport={viewport}
      onSeek={onSeek}
    />,
  )
  const el = view.container.querySelector<HTMLElement>('[data-script-strip]')!
  el.getBoundingClientRect = () => ({ top: 0, height: 1000, left: 0, width: 22, right: 22, bottom: 1000, x: 0, y: 0, toJSON: () => ({}) })
  return { el, viewport, onSeek }
}

const ticks = (el: HTMLElement, kind: string) =>
  [...el.querySelectorAll<HTMLElement>(`[data-strip-tick="${kind}"]`)].map((t) => t.style.top)

describe('ScriptStrip', () => {
  let frames: FrameRequestCallback[]
  beforeEach(() => {
    frames = []
    vi.spyOn(window, 'requestAnimationFrame').mockImplementation((cb) => frames.push(cb))
    vi.spyOn(window, 'cancelAnimationFrame').mockImplementation(() => {})
  })

  it('maps a place to its share of the whole book and back', () => {
    expect(stripFraction({ page: 5, y: 0.5 }, 10)).toBe(0.55)
    expect(placeAtFraction(0.55, 10)).toEqual({ page: 5, y: expect.closeTo(0.5, 6) })
    expect(placeAtFraction(1, 10)).toEqual({ page: 9, y: 1 })
  })

  it('draws a tick per bookmark, cue, hit and warn or safety note, and the live cue apart', () => {
    const { el } = strip()
    expect(ticks(el, 'bookmark')).toEqual(['0%', '55%'])
    expect(ticks(el, 'cue')).toEqual(['20%'])
    expect(ticks(el, 'live')).toEqual(['75%'])
    expect(ticks(el, 'hit')).toEqual(['90%'])
    expect(ticks(el, 'note')).toEqual(['45%'])
  })

  it('draws the viewport as a box from the viewer’s report', () => {
    const { el, viewport } = strip()
    expect(el.querySelector('[data-strip-viewport]')).toBeNull()
    act(() => viewport.set({ page: 2, y: 0 }, { page: 3, y: 0 }))
    const box = el.querySelector<HTMLElement>('[data-strip-viewport]')!
    expect(box.style.top).toBe('20%')
    expect(box.style.height).toBe('10%')
  })

  it('a press seeks there, and a drag straight to the end seeks once a frame, not through the pages between', () => {
    const { el, onSeek } = strip()
    fireEvent.pointerDown(el, { clientY: 100, button: 0, pointerId: 1 })
    expect(onSeek).toHaveBeenCalledWith({ page: 1, y: 0 }, 'start')
    fireEvent.pointerMove(el, { clientY: 500, pointerId: 1 })
    fireEvent.pointerMove(el, { clientY: 950, pointerId: 1 })
    expect(onSeek).toHaveBeenCalledTimes(1)
    frames.forEach((f) => f(0))
    expect(onSeek).toHaveBeenCalledTimes(2)
    expect(onSeek).toHaveBeenLastCalledWith({ page: 9, y: expect.closeTo(0.5, 6) }, 'move')
    fireEvent.pointerUp(el, { pointerId: 1 })
    fireEvent.pointerMove(el, { clientY: 10, pointerId: 1 })
    expect(onSeek).toHaveBeenCalledTimes(2)
  })
})
