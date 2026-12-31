// @vitest-environment jsdom
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { cueRow, markerRow, stackRow } from '@/test/cueEntries'
import type { TransitionEditOp } from '@/api/stackTimelineApi'

const sent: { stackId: number; cue: string; what: string; ops: TransitionEditOp[] }[] = []
let changed: number[] = []
const STACKS = [
  stackRow({ id: 7, name: 'Act 1', cues: [cueRow(1), markerRow(150), cueRow(2)] }),
  stackRow({ id: 8, name: 'Act 2', cues: [cueRow(2, { cueNumber: '20' }), cueRow(3), cueRow(4)] }),
]
vi.mock('@/store/cueStacks', () => ({ useProjectCueStackListQuery: () => ({ data: STACKS }) }))
vi.mock('@/store/errorToastMiddleware', () => ({ ignoreReportedError: () => {} }))
vi.mock('@/components/history/historyActions', () => ({ entryUndoAction: (_: number, ids: string[]) => ({ label: 'Undo', ids }) }))
vi.mock('./editor/queuedCueSave', () => ({ savedCue: (_: number, cue: { name: string }) => cue.name }))
vi.mock('./editor/useTransitionSave', () => ({
  useTransitionSave: (_: number, stackId: number) => async (cue: string, what: string, ops: TransitionEditOp[]) => {
    sent.push({ stackId, cue, what, ops })
    return { answer: { changed }, requestIds: ['h-1'], undone: false }
  },
}))
const toasts = vi.hoisted(() => ({ plain: vi.fn(), success: vi.fn() }))
vi.mock('sonner', () => ({ toast: Object.assign(toasts.plain, { success: toasts.success }) }))
// Radix's Select opens on pointer capture, which jsdom lacks.
vi.mock('@/components/ui/select', () => {
  const pass = ({ children }: { children: React.ReactNode }) => <>{children}</>
  return {
    Select: ({ value, onValueChange, children }: { value: string; onValueChange: (v: string) => void; children: React.ReactNode }) => (
      <select aria-label="Copy timing from" value={value} onChange={(e) => onValueChange(e.target.value)}>
        {children}
      </select>
    ),
    SelectTrigger: () => null,
    SelectValue: () => null,
    SelectLabel: () => null,
    SelectContent: pass,
    SelectGroup: pass,
    SelectItem: ({ value, children }: { value: string; children: React.ReactNode }) => <option value={value}>{children}</option>,
  }
})

import { CopyTimingSheet, type TimingCue } from './CopyTimingSheet'

const timing = (cueId: number, stackId: number | null, cueNumber = stackId == null ? null : String(cueId)): TimingCue => ({ cueId, name: `Cue ${cueId}`, cueNumber, stackId })
const onClose = vi.fn()
const draw = (...cues: TimingCue[]) => render(<CopyTimingSheet target={{ projectId: 1, cues }} onClose={onClose} />)
const boxes = (name: string) => screen.getAllByRole('checkbox', { name })
const press = (name: RegExp) => act(async () => void fireEvent.click(screen.getByRole('button', { name })))

beforeEach(() => {
  sent.length = 0
  changed = [2, 3, 4]
  onClose.mockReset()
  toasts.plain.mockReset()
  toasts.success.mockReset()
})

describe('CopyTimingSheet', () => {
  it('copies from the cue it opened on to a whole other stack, as one change', async () => {
    draw(timing(1, 7))
    expect(screen.queryByRole('checkbox', { name: 'Q1 Cue 1' })).toBeNull()
    expect(screen.getByRole('button', { name: 'Copy' })).toBeDisabled()
    fireEvent.click(boxes('Every cue of Act 2')[0])
    for (const name of ['Q2 Cue 2', 'Q20 Cue 2']) expect(boxes(name)[0]).toBeChecked()
    await press(/^Copy to 3 cues$/)
    expect(sent).toEqual([{ stackId: 7, cue: 'Cue 1', what: 'timing to 3 cues', ops: [{ op: 'transitionCopy', fromCueId: 1, cueIds: [2, 3, 4] }] }])
    expect(onClose).toHaveBeenCalled()
    await waitFor(() => expect(toasts.success).toHaveBeenCalledWith('Copied timing from Q1 to 3 cues', { action: { label: 'Undo', ids: ['h-1'] } }))
  })

  it('takes the first of several as the source and starts with the rest ticked, a loose one too', async () => {
    draw(timing(3, 8), timing(4, 8), timing(9, null))
    fireEvent.change(screen.getByLabelText('Copy timing from'), { target: { value: '8/4' } })
    fireEvent.click(boxes('Q3 Cue 3')[0])
    await press(/^Copy to 2 cues$/)
    expect(sent[0]).toMatchObject({ stackId: 8, ops: [{ op: 'transitionCopy', fromCueId: 4, cueIds: [3, 9] }] })
  })

  it('names a cue two stacks share by its number where it was pressed, as source and as target', async () => {
    const { unmount } = draw(timing(2, 8, '20'))
    expect(screen.getByLabelText('Copy timing from')).toHaveDisplayValue('Q20 Cue 2')
    fireEvent.click(boxes('Q1 Cue 1')[0])
    await press(/^Copy to 1 cue$/)
    expect(sent[0].stackId).toBe(8)
    await waitFor(() => expect(toasts.success).toHaveBeenLastCalledWith('Copied timing from Q20 to Q1', expect.anything()))
    unmount()
    draw(timing(1, 7))
    fireEvent.click(boxes('Q2 Cue 2')[0])
    await press(/^Copy to 1 cue$/)
    await waitFor(() => expect(toasts.success).toHaveBeenLastCalledWith('Copied timing from Q1 to Q2', expect.anything()))
  })

  it('says so where nothing changed', async () => {
    changed = []
    draw(timing(1, 7), timing(2, 7))
    await press(/^Copy to 1 cue$/)
    await waitFor(() => expect(toasts.plain).toHaveBeenCalledWith('Q2 has that timing already'))
  })
})
