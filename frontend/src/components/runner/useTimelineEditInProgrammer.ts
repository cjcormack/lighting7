import { useCallback } from 'react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'
import type { CueTarget } from '@/api/cuesApi'
import { useInclude } from '@/components/programmer/useInclude'
import { publishIncludeSelection } from '@/store/includeSelection'
import { replaceDeskSelectionTargets } from '@/store/selection'
import { useProjectCueStackListQuery } from '@/store/cueStacks'
import { useProgrammerElsewhere } from '@/store/windows'
import { setShowInclude } from '@/lib/showInclude'
import { PROGRAMMER_ELSEWHERE_TOAST_ID } from './CueActions'
import { refuseUnsavedPlace } from './deskPlace'

export interface TimelineEditCue {
  /** The stack the cell is drawn in. */
  stackId: number
  cueId: number
  entryId: number
  name: string
  cueNumber: string | null
}

/**
 * *Edit in programmer* from a Timeline cell — a rig cell's popover and the cell's context menu
 * (lighting7 timeline-rig plan D15, D17): the cue Included, and a rig cell's fixture or group
 * selected; staying put with an *Open here* toast where another window already shows the programmer
 * (D1–D3), else opening it here. Answers the press, which resolves once the Include has landed.
 */
export function useTimelineEditInProgrammer(projectId: number) {
  const navigate = useNavigate()
  const { includeCue } = useInclude(projectId)
  const elsewhere = useProgrammerElsewhere(projectId)
  const { data: stacks } = useProjectCueStackListQuery(projectId)
  return {
    elsewhere,
    edit: useCallback(
      async (cue: TimelineEditCue, target: CueTarget | null, targetName?: string) => {
        if (stacks != null && refuseUnsavedPlace(stacks.find((s) => s.id === cue.stackId), cue.entryId)) return false
        const there = elsewhere
        const response = await includeCue(cue.cueId, cue.entryId)
        if (response == null) return false
        setShowInclude({ projectId, cueId: cue.cueId, entryId: cue.entryId })
        const programmer = `/projects/${projectId}/programmer`
        if (there == null) {
          if (target != null) publishIncludeSelection(target.type === 'fixture' ? [target.key] : [], target.type === 'group' ? [target.key] : [])
          navigate(programmer)
          return true
        }
        replaceDeskSelectionTargets(
          target != null
            ? [target]
            : [
                ...response.fixtureKeys.map((key) => ({ type: 'fixture' as const, key })),
                ...response.groupKeys.map((key) => ({ type: 'group' as const, key })),
              ],
        )
        const name = cue.cueNumber ? `Q${cue.cueNumber} ${cue.name}` : cue.name
        toast(`${name} loaded into the programmer on ${there.name}${target != null ? `, ${targetName ?? target.key} selected` : ''}`, {
          id: PROGRAMMER_ELSEWHERE_TOAST_ID,
          action: { label: 'Open here', onClick: () => navigate(programmer) },
        })
        return true
      },
      [elsewhere, includeCue, navigate, projectId, stacks],
    ),
  }
}
