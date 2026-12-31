import { useCallback } from 'react'
import { toast } from 'sonner'
import { PutIntoLookDialog, putNote } from '@/components/looks/PutIntoLookDialog'
import { entryUndoAction } from '@/components/history/historyActions'
import { trackHistoryWrites } from '@/store/restApi'
import { usePutProgrammerIntoLookMutation } from '@/store/looks'
import type { PutIntoLookRequest, PutIntoLookValue } from '@/api/looksApi'

/** *Put into the Look…* over the programmer's own [values], with an Undo on its toast. */
export function ProgrammerPutIntoLook({
  projectId,
  values,
  onClose,
}: {
  projectId: number
  values: readonly PutIntoLookValue[] | null
  onClose: () => void
}) {
  const [put] = usePutProgrammerIntoLookMutation()
  const send = useCallback(
    async (request: PutIntoLookRequest) => {
      const writes = trackHistoryWrites(['putProgrammerIntoLook'])
      try {
        const response = await put({ projectId, ...request }).unwrap()
        if (response.applied) toast.success(putNote(response), { action: entryUndoAction(projectId, writes.stop()) })
        return response
      } finally {
        writes.stop()
      }
    },
    [projectId, put],
  )
  return <PutIntoLookDialog values={values} send={send} onClose={onClose} />
}
