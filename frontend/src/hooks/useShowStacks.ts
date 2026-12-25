import { useMemo, useSyncExternalStore } from 'react'
import type { CueStack } from '@/api/cueStacksApi'
import { showLedger, type ShowEditsView } from '@/lib/showEdits/ledger'
import { isUnsavedId } from '@/lib/showEdits/showEdits'
import { useSaveState } from './useSaveState'

/**
 * A project's stack list with this window's edits drawn over it (`docs/ui-saving.md`). For what lists
 * the show: whatever runs it reads the list itself, which only the desk's word moves.
 */
export function useShowStacks(projectId: number, stacks: readonly CueStack[]): ShowEditsView {
  const ledger = showLedger(projectId)
  const version = useSyncExternalStore(ledger.subscribe, ledger.getVersion)
  return useMemo(() => {
    void version
    return ledger.view(stacks)
  }, [ledger, stacks, version])
}

const NO_STACKS: CueStack[] = []

/**
 * [useShowStacks] for a list beside the show's transport: what the desk has not given an id yet is left
 * out, since nothing there could open or arm it.
 */
export function useListedStacks(projectId: number, stacks: readonly CueStack[] | undefined): CueStack[] {
  const { stacks: drawn } = useShowStacks(projectId, stacks ?? NO_STACKS)
  return useMemo(() => {
    const listed = drawn.filter((s) => !isUnsavedId(s.id))
    return listed.map((s) => (s.cues.some((e) => isUnsavedId(e.entryId)) ? { ...s, cues: s.cues.filter((e) => !isUnsavedId(e.entryId)) } : s))
  }, [drawn])
}

const NONE: ReadonlySet<number> = new Set()

/** The entries and stacks to draw as not saved: none while saves keep up. */
export function useMarkedUnsaved(projectId: number, stacks: readonly CueStack[]): Pick<ShowEditsView, 'unsavedEntries' | 'unsavedStacks'> {
  const { phase } = useSaveState()
  const { unsavedEntries, unsavedStacks } = useShowStacks(projectId, stacks)
  const quiet = phase === 'idle' || phase === 'saving'
  return useMemo(
    () => (quiet ? { unsavedEntries: NONE, unsavedStacks: NONE } : { unsavedEntries, unsavedStacks }),
    [quiet, unsavedEntries, unsavedStacks],
  )
}

/** The dashed edge of an edit not saved, as the Timeline's cells draw it. */
export const UNSAVED_EDGE_CLASS = 'outline outline-1 -outline-offset-1 outline-dashed outline-amber-400'
