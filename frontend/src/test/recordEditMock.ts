import type { RecordEdit } from '@/lib/recordEdits/recordEdits'

/** One edit as a sheet's test reads it: its project, the record its route names, and what it sends. */
export function sentEdit(projectId: number, { request }: RecordEdit, idName: string): Record<string, unknown> {
  const id = Number(request.url.split('/')[1])
  return { projectId, ...(Number.isNaN(id) ? {} : { [idName]: id }), ...(request.body as object | undefined) }
}

/** `components/saves/sendRecordEdit` for a test of what a sheet sends: each edit goes to [save], which answers for the desk. */
export function sendRecordEditMock(save: (projectId: number, edit: RecordEdit) => unknown) {
  const send = async (projectId: number, edit: RecordEdit) => ({ answer: await save(projectId, edit), requestIds: [] })
  return {
    sendRecordEdit: send,
    makeRecordEdit: (projectId: number, edit: RecordEdit) => void send(projectId, edit).catch(() => undefined),
  }
}
