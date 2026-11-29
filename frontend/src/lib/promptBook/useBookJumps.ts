import { useCallback, useRef, useState, type RefObject } from 'react'
import { useStableCallback } from '@/hooks/useStableCallback'
import type { BookPlace, ScriptViewerHandle } from '../../components/promptbook/ScriptViewer'

export interface JumpOptions {
  /** A step through a search's hits: after its first, Back stays where the search began. */
  search?: boolean
  /** False for an arrival, which is no jump to come back from. */
  recordBack?: boolean
  /** A drag's later step, as on the strip: Back stays where the drag began. */
  dragging?: boolean
}

/**
 * Every jump the operator asks for in the Prompt Book, and Back (prompt-book navigation plan D9, D10).
 *
 * `jump` is the one door: it cancels a follow scroll still waiting on a hold, so the book stays where
 * the operator took it, and remembers the place jumped from as Back. Back is one step deep: the next
 * jump replaces it, unless it is a search stepping on from its first hit (until `endSearch`, Back, or
 * any other jump) or a drag moving on from its press, and it goes once the book is scrolled more than
 * a page from where the jump landed. A jump with nowhere to land moves nothing and offers no Back.
 * Each function keeps one identity for the life of the page.
 */
export function useBookJumps({
  viewerRef,
  cancelFollow,
}: {
  viewerRef: RefObject<ScriptViewerHandle | null>
  cancelFollow: () => void
}) {
  const [back, setBack] = useState<BookPlace | null>(null)
  // The page a jump lands on, and whether the book has reached it yet: a smooth scroll passes
  // through every page between, which must not read as the operator scrolling away.
  const landingRef = useRef<{ page: number; settled: boolean } | null>(null)
  // Whether the search under way has jumped yet.
  const searchJumpedRef = useRef(false)

  const jump = useStableCallback((landingPage: number | null, scroll: () => void, options?: JumpOptions) => {
    cancelFollow()
    const keepBack = ((options?.search === true && searchJumpedRef.current) || options?.dragging === true) && back != null
    searchJumpedRef.current = options?.search === true
    if (landingPage == null) {
      scroll()
      return
    }
    const from = viewerRef.current?.currentPlace() ?? null
    if (options?.recordBack !== false && from != null && !keepBack) setBack(from)
    landingRef.current = { page: landingPage, settled: from != null && Math.abs(from.page - landingPage) <= 1 }
    scroll()
  }) as (landingPage: number | null, scroll: () => void, options?: JumpOptions) => void

  /** The search's query changed or it ended: its next step is a first one. */
  const endSearch = useCallback(() => {
    searchJumpedRef.current = false
  }, [])

  /** The viewer's report of the page at the top of the viewport. */
  const onTopPageChange = useStableCallback((page: number) => {
    const landing = landingRef.current
    if (landing == null) return
    const near = Math.abs(page - landing.page) <= 1
    if (!landing.settled) {
      if (near) landing.settled = true
      return
    }
    if (!near) {
      landingRef.current = null
      setBack(null)
    }
  }) as (page: number) => void

  const goBack = useCallback(() => {
    if (back == null) return
    cancelFollow()
    landingRef.current = null
    searchJumpedRef.current = false
    setBack(null)
    viewerRef.current?.scrollToPlace(back)
  }, [back, cancelFollow, viewerRef])

  return { back, jump, goBack, endSearch, onTopPageChange }
}
