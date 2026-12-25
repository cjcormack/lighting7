import { useCallback, useMemo } from 'react'
import type { CueStack } from '@/api/cueStacksApi'
import { drawnId, savedId } from '@/lib/showEdits/ledger'
import { useFollowShow } from './useFollowShow'
import { useLandCopies } from './useLandCopies'

const ROW_ID = 'entry:'

/** A sheet row's id for a stack entry: one made here keeps its first, so its row is not drawn again as another once the desk saves it. */
export function entryRowId(entryId: number): string {
  return `${ROW_ID}${drawnId('entry', entryId)}`
}

/** The entry [entryRowId] gave [rowId] for, or null for any other row. */
export function entryOfRow(rowId: string): number | null {
  const id = rowId.startsWith(ROW_ID) ? Number(rowId.slice(ROW_ID.length)) : NaN
  return Number.isFinite(id) ? savedId(id) : null
}

/** A sheet's scroller under [root]: `SheetTable` marks it. */
export function sheetScroller(root: HTMLElement | null): HTMLElement | null {
  return root?.querySelector<HTMLElement>('[data-sheet-scroller]') ?? null
}

interface SheetFollowOptions {
  stack: Pick<CueStack, 'id' | 'cues'>
  /** The rows the sheet draws, keyed by {@link entryRowId}. */
  rows: readonly { id: string }[]
  activeEntryId: number | null
  standbyEntryId?: number | null
  linkedEntryId?: number | null
  sheetRef: React.RefObject<HTMLElement | null>
  setRows: (ids: readonly string[]) => void
  scrollTo: (rowId: string) => void
}

/**
 * The Table's and the Timeline's {@link useFollowShow}, and Duplicate's copies selected and scrolled
 * to once the stack lists them (those the sheet draws). Returns the `onDuplicated` for `CueActions`.
 */
export function useSheetFollow({
  stack,
  rows,
  activeEntryId,
  standbyEntryId = null,
  linkedEntryId = null,
  sheetRef,
  setRows,
  scrollTo,
}: SheetFollowOptions): (entryIds: number[]) => void {
  const drawn = useMemo(() => new Set(rows.map((r) => r.id)), [rows])
  const scrollToEntry = useCallback(
    (entryId: number) => {
      const id = entryRowId(entryId)
      if (drawn.has(id)) scrollTo(id)
    },
    [drawn, scrollTo],
  )
  useFollowShow({
    stackId: stack.id,
    activeEntryId,
    standbyEntryId,
    linkedEntryId,
    getScroller: () => sheetScroller(sheetRef.current),
    getRow: (entryId) => sheetScroller(sheetRef.current)?.querySelector(`[data-row-id="${entryRowId(entryId)}"]`) ?? null,
    scrollTo: scrollToEntry,
  })
  const entries = useMemo(() => stack.cues.map((c) => c.entryId), [stack.cues])
  return useLandCopies(stack.id, entries, (entryIds) => {
    const ids = entryIds.map(entryRowId).filter((id) => drawn.has(id))
    if (ids.length === 0) return
    setRows(ids)
    scrollTo(ids[0])
  })
}
