import { useEffect, useRef } from 'react'
import { sameEditTarget, useEditTarget, useVisSource } from '@/hooks/useVisSource'
import type { TransitionFrames } from '@/api/transitionApi'
import { dropStagePlayhead, putStagePlayhead } from '@/lib/transition/stagePlayhead'
import { useCueTransitionFramesQuery } from '@/store/cueStacks'

interface TransitionArgs {
  projectId: number
  stackId: number
  entryId: number
  fromEntryId: number | null
  rigLoaded: boolean
}

/** The transition's frames while *Show on stage* is lit for its cue in this window. */
export function useStageFrames({ projectId, stackId, entryId, fromEntryId, rigLoaded }: TransitionArgs): TransitionFrames | undefined {
  const source = useVisSource()
  const target = useEditTarget()
  const isLit = rigLoaded && source === 'edit' && sameEditTarget(target, { kind: 'entry', entryId })
  const { currentData } = useCueTransitionFramesQuery({ projectId, stackId, entryId, fromEntryId }, { skip: !isLit })
  return isLit ? currentData : undefined
}

/** Puts this window's Stage view at [atMs] of [entryId]'s transition while there are [frames] of it. */
export function useStagePlayhead({ entryId, frames, atMs }: { entryId: number; frames: TransitionFrames | undefined; atMs: number }): void {
  const tab = useRef({})
  useEffect(() => {
    if (frames != null) putStagePlayhead(tab.current, { entryId, frames, atMs })
    else dropStagePlayhead(tab.current)
  }, [atMs, entryId, frames])
  useEffect(() => {
    const by = tab.current
    return () => dropStagePlayhead(by)
  }, [])
}
