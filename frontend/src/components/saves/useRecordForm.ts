import { useCallback, useLayoutEffect, useRef, useState } from 'react'
import type { RecordEdit } from '@/lib/recordEdits/recordEdits'
import { SaveDropped } from '@/lib/saveQueue'
import { sendRecordEdit } from './sendRecordEdit'

/** Whether a record is still the one a form is open on; [open] is that record's id, null while the form is closed. */
export function useStillOpen(open: number | null): (id: number | null) => boolean {
  const now = useRef<number | null>(null)
  useLayoutEffect(() => {
    now.current = open
    return () => {
      now.current = null
    }
  }, [open])
  return useCallback((id) => id != null && now.current === id, [])
}

/**
 * A form's Save of one record: its list draws the change at once, and the form stays open until the desk
 * has it, so a refusal is shown beside what was typed. It is toasted where the form has closed or moved to another
 * record since. [open] is as [useStillOpen]'s, and [save] answers whether it was saved.
 */
export function useRecordForm(projectId: number, open: number | null): { saving: boolean; error: unknown; save: (edit: RecordEdit) => Promise<boolean> } {
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState<unknown>(null)
  const stillOpen = useStillOpen(open)
  const save = useCallback(
    async (edit: RecordEdit) => {
      setSaving(true)
      setError(null)
      try {
        await sendRecordEdit(projectId, edit, { quiet: () => stillOpen(open) })
        return true
      } catch (err) {
        // Undone, discarded or never taken: said where that happened.
        if (!(err instanceof SaveDropped) && stillOpen(open)) setError(err)
        return false
      } finally {
        setSaving(false)
      }
    },
    [open, projectId, stillOpen],
  )
  return { saving, error, save }
}
