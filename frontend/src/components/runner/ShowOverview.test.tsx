// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { CueStack, CueStackInput } from '@/api/cueStacksApi'
import type { ShowEdit } from '@/lib/showEdits/showEdits'

const sendEdit = vi.fn((_edit: ShowEdit) => Promise.resolve<{ answer: unknown; requestIds: string[] }>({ answer: null, requestIds: [] }))
vi.mock('./sendShowEdit', () => ({
  sendShowEdit: (_projectId: number, edit: ShowEdit) => sendEdit(edit),
  sendShowEdits: (_projectId: number, edits: ShowEdit[]) => Promise.all(edits.map((edit) => sendEdit(edit))),
}))
// The list's drag ends here; the test calls it as dnd-kit would.
let dragEnd: ((event: { active: { id: number }; over: { id: number } | null }) => void) | undefined
vi.mock('@dnd-kit/core', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@dnd-kit/core')>()
  return {
    ...actual,
    DndContext: ({ onDragEnd, children }: { onDragEnd: typeof dragEnd; children: React.ReactNode }) => {
      dragEnd = onDragEnd
      return children
    },
  }
})

// The stack form saves here; the test calls it as the form would.
let form: { open: boolean; onSave: (input: CueStackInput) => Promise<void> }
vi.mock('@/components/cues/CueStackForm', () => ({
  CueStackForm: (props: typeof form) => {
    form = props
    return null
  },
}))
vi.mock('./DeleteStackDialog', () => ({ DeleteStackDialog: () => null }))
vi.mock('./StackFxAmountControl', () => ({ StackFxAmountControl: () => null }))
vi.mock('@/components/cues/StackMovingChip', () => ({ StackMovingChip: () => null }))

import { SaveDropped, saveQueue } from '@/lib/saveQueue'
import { ShowOverview } from './ShowOverview'
import { assignTargetNow, closeAssignToSurface } from '@/components/surfaces/AssignToSurface'

const mkStack = (over: Partial<CueStack>): CueStack => ({
  id: 10,
  name: 'Act 1',
  loop: false,
  sortOrder: 0,
  type: 'STACK',
  label: null,
  cues: [],
  activeCueId: null,
  nextCueId: null,
  activeEntryId: null,
  nextEntryId: null,
  standbyEntryId: null,
  canEdit: true,
  canDelete: true,
  ...over,
})

afterEach(() => {
  cleanup()
  sendEdit.mockClear()
  dragEnd = undefined
})

describe('ShowOverview', () => {
  it('opens Assign to surface… on a stack from its menu', async () => {
    render(<ShowOverview projectId={1} stacks={[mkStack({ id: 2, uuid: 'st-2', name: 'Act 1' })]} activeStackId={null} onDrillStack={vi.fn()} />)
    fireEvent.keyDown(screen.getByRole('button', { name: 'Stack actions' }), { key: 'Enter' })
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Assign to surface…' }))
    expect(assignTargetNow()).toEqual({ name: 'Act 1', subjects: [{ type: 'record', kind: 'STACK', uuid: 'st-2' }], projectId: 1 })
    closeAssignToSurface()
  })

  it('lists the busk stacks after a Busk divider, whatever their place in the order', () => {
    const stacks = [
      mkStack({ id: 1, name: 'Song 3', sortOrder: 0, inRunningOrder: false }),
      mkStack({ id: 2, name: 'Act 1', sortOrder: 1 }),
      mkStack({ id: 3, name: 'Act 2', sortOrder: 2 }),
    ]
    render(<ShowOverview projectId={1} stacks={stacks} activeStackId={null} onDrillStack={vi.fn()} />)
    const text = document.body.textContent ?? ''
    const at = (word: string) => text.indexOf(word)
    expect(screen.getByLabelText('Busk stacks')).toBeInTheDocument()
    expect(at('Act 1')).toBeLessThan(at('Act 2'))
    expect(at('Act 2')).toBeLessThan(at('Busk'))
    expect(at('Busk')).toBeLessThan(at('Song 3'))
  })

  it('numbers the running order and leaves busk stacks unnumbered', () => {
    const stacks = [
      mkStack({ id: 1, name: 'Act 1', sortOrder: 0 }),
      mkStack({ id: 2, name: 'Song', sortOrder: 1, inRunningOrder: false }),
    ]
    const { container } = render(<ShowOverview projectId={1} stacks={stacks} activeStackId={null} onDrillStack={vi.fn()} />)
    const numbers = Array.from(container.querySelectorAll('span.font-mono.w-6')).map((n) => n.textContent)
    expect(numbers).toEqual(['1', ''])
  })

  it('marks a running busk stack Live with its cue, and only the playhead among the show stacks (D7)', () => {
    const cue = { entryId: 4, id: 40, cueType: 'STANDARD', name: 'Blue sweep', cueNumber: '2' } as unknown as CueStack['cues'][number]
    const stacks = [
      mkStack({ id: 1, name: 'Act 1', sortOrder: 0, activeCueId: 9, activeEntryId: 9 }),
      mkStack({ id: 2, name: 'Act 2', sortOrder: 1 }),
      mkStack({ id: 3, name: 'Chase A', sortOrder: 2, inRunningOrder: false, cues: [cue], activeCueId: 40, activeEntryId: 4 }),
      mkStack({ id: 4, name: 'Storm', sortOrder: 3, inRunningOrder: false, cues: [cue] }),
    ]
    render(<ShowOverview projectId={1} stacks={stacks} activeStackId={2} onDrillStack={vi.fn()} />)
    const live = screen.getAllByText('Live').map((b) => b.closest('[role="button"], div.flex')?.textContent ?? '')
    expect(live).toHaveLength(2)
    expect(live[0]).toContain('Act 2')
    expect(live[1]).toContain('Chase A')
    expect(live[1]).toContain('Q2')
  })

  it('draws no divider when every stack is in the running order', () => {
    render(<ShowOverview projectId={1} stacks={[mkStack({ id: 1 })]} activeStackId={null} onDrillStack={vi.fn()} />)
    expect(screen.queryByLabelText('Busk stacks')).toBeNull()
  })

  it('a drag within a side sends the whole order, show part then busk part, and one across the divider sends nothing', () => {
    const stacks = [
      mkStack({ id: 1, name: 'Song A', sortOrder: 0, inRunningOrder: false }),
      mkStack({ id: 2, name: 'Act 1', sortOrder: 1 }),
      mkStack({ id: 3, name: 'Song B', sortOrder: 2, inRunningOrder: false }),
      mkStack({ id: 4, name: 'Act 2', sortOrder: 3 }),
    ]
    render(<ShowOverview projectId={1} stacks={stacks} activeStackId={null} onDrillStack={vi.fn()} />)

    act(() => dragEnd!({ active: { id: 4 }, over: { id: 2 } }))
    expect(sendEdit).toHaveBeenCalledWith({ op: 'orderStacks', stackIds: [4, 2, 1, 3] })

    sendEdit.mockClear()
    act(() => dragEnd!({ active: { id: 3 }, over: { id: 1 } }))
    expect(sendEdit).toHaveBeenCalledWith({ op: 'orderStacks', stackIds: [2, 4, 3, 1] })

    sendEdit.mockClear()
    act(() => dragEnd!({ active: { id: 1 }, over: { id: 2 } }))
    expect(sendEdit).not.toHaveBeenCalled()
  })

  describe('the stack form', () => {
    const input: CueStackInput = { name: 'Act 9', loop: false }
    const create = () => fireEvent.click(screen.getByRole('button', { name: 'Create stack' }))
    /** Saves a new stack, and answers with what the desk's word of it does. */
    async function saveNew() {
      let land = () => {}
      sendEdit.mockReturnValueOnce(new Promise((resolve) => (land = () => resolve({ answer: { id: 77 }, requestIds: [] }))))
      create()
      await act(() => form.onSave(input))
      return () => act(async () => land())
    }

    it.each(['a new stack', 'a stack’s settings'])('stays open on %s typed while saves are paused', async (what) => {
      render(<ShowOverview projectId={1} stacks={[mkStack({ id: 2 })]} activeStackId={null} onDrillStack={vi.fn()} />)
      if (what === 'a new stack') create()
      else {
        fireEvent.keyDown(screen.getByRole('button', { name: 'Stack actions' }), { key: 'Enter' })
        fireEvent.click(await screen.findByRole('menuitem', { name: 'Stack settings' }))
      }
      act(() => saveQueue.setOnline(false))
      sendEdit.mockReturnValueOnce(Promise.reject(new SaveDropped('paused')))
      await act(() => expect(form.onSave(input)).rejects.toBeInstanceOf(SaveDropped))
      act(() => saveQueue.setOnline(true))
      await act(() => expect(form.onSave(input)).resolves.toBeUndefined())
    })

    it('opens a new stack once the desk has it', async () => {
      const onDrill = vi.fn()
      render(<ShowOverview projectId={1} stacks={[]} activeStackId={null} onDrillStack={onDrill} />)
      const land = await saveNew()
      expect(onDrill).not.toHaveBeenCalled()
      await land()
      expect(onDrill).toHaveBeenCalledExactlyOnceWith(77)
    })

    it('opens no new stack over another view or form opened since', async () => {
      const onDrill = vi.fn()
      const view = render(<ShowOverview projectId={1} stacks={[]} activeStackId={null} onDrillStack={onDrill} />)
      const landUnderForm = await saveNew()
      create()
      await landUnderForm()
      const landAfterLeaving = await saveNew()
      view.unmount()
      await landAfterLeaving()
      expect(onDrill).not.toHaveBeenCalled()
    })
  })
})
