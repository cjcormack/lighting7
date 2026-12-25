import { useCallback, useState } from 'react'
import type { CueStack, CueStackInput } from '@/api/cueStacksApi'
import { saveQueue } from '@/lib/saveQueue'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { sendShowEdit } from './sendShowEdit'

/**
 * The stack form's save of a stack that exists. It resolves at once, and the list draws the settings;
 * but a busk stack going back into the running order waits for the desk, which may ask about its pads.
 * Rejects while saves are paused, for the form to stay open on what was typed.
 */
export function useStackSave(projectId: number): { save: (stack: CueStack, input: CueStackInput, options?: { force?: boolean }) => Promise<void>; isSaving: boolean } {
  const [isSaving, setSaving] = useState(false)
  const save = useCallback(
    async (stack: CueStack, input: CueStackInput, options?: { force?: boolean }) => {
      const { paused } = saveQueue.getSnapshot()
      const saving = sendShowEdit(projectId, { op: 'saveStack', stackId: stack.id, input, ...(options?.force ? { force: true } : {}) })
      if (!paused && (stack.inRunningOrder !== false || input.inRunningOrder !== true)) {
        saving.catch(ignoreReportedError)
        return
      }
      setSaving(true)
      try {
        await saving
      } finally {
        setSaving(false)
      }
    },
    [projectId],
  )
  return { save, isSaving }
}
