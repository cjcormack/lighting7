import { useMemo } from 'react'
import { cueField, useSentValue } from '@/hooks/useSentValue'
import { usePatchProjectCueMutation } from '@/store/cues'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { savedCue, saveCueWrite } from './queuedCueSave'
import type { Cue, CueSpeedMaster } from '@/api/cuesApi'

const NONE: readonly CueSpeedMaster[] = []

export interface CueTempos {
  rows: readonly CueSpeedMaster[]
  /** Saves the whole list as [change] leaves it. [field] names a tempo that saves as it is typed. */
  save: (change: (rows: readonly CueSpeedMaster[]) => CueSpeedMaster[], field?: string) => void
}

/** A cue's *Tempo on GO*, as the Cue tab and a Tap in the FX tab both write it: each on what the other has sent. */
export function useCueTempos(cue: Cue, projectId: number): CueTempos {
  const [patchCue] = usePatchProjectCueMutation()
  const { value: rows, last, sent } = useSentValue(cueField(projectId, cue.id, 'speedMasters'), cue.speedMasters ?? NONE, cue.writesHeld)
  return useMemo(
    () => ({
      rows,
      save: (change, field) => {
        const next = change(last())
        const saving = saveCueWrite(
          savedCue(projectId, cue),
          'tempo on GO',
          (changeId, gesture) => patchCue({ projectId, cueId: cue.id, changeId, gesture, speedMasters: next }),
          field,
        )
        sent(next, saving, (saved) => saved?.speedMasters)
        saving.catch(ignoreReportedError)
      },
    }),
    [rows, last, sent, patchCue, projectId, cue],
  )
}
