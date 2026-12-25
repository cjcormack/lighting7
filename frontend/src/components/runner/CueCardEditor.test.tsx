// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { CueStackCueRow } from '@/api/cueStacksApi'
import type { ShowEdit } from '@/lib/showEdits/showEdits'

/**
 * The cue row serves a show being *run* and a show being *edited*, and which of those it is doing
 * is the lock. These pin the part that is easy to get wrong in exactly one direction: making the
 * row safe while locked and, in doing so, making it unusable.
 */

vi.mock('@dnd-kit/sortable', () => ({
  useSortable: (args: { disabled?: boolean }) => {
    sortableArgs.disabled = args.disabled
    return {
      attributes: {},
      listeners: { onPointerDown: vi.fn() },
      setNodeRef: vi.fn(),
      transform: null,
      transition: undefined,
      isDragging: false,
    }
  },
}))
const sortableArgs: { disabled?: boolean } = {}
vi.mock('@dnd-kit/utilities', () => ({ CSS: { Transform: { toString: () => undefined } } }))
const sendEdit = vi.fn((_edit: ShowEdit) => Promise.resolve<{ answer: unknown; requestIds: string[] }>({ answer: null, requestIds: [] }))
vi.mock('./sendShowEdit', () => ({
  sendShowEdit: (_projectId: number, edit: ShowEdit) => sendEdit(edit),
  sendShowEdits: (_projectId: number, edits: ShowEdit[]) => Promise.all(edits.map((edit) => sendEdit(edit))),
}))
/** What the card hands its action set — the actions themselves are `CueActions.test.tsx`'s. */
const actionProps: { last?: Record<string, unknown> } = {}
vi.mock('./CueActions', () => ({
  CueActions: (props: Record<string, unknown>) => {
    actionProps.last = props
    return <div data-testid="cue-actions" />
  },
}))
/** A mutation trigger's result: `unwrap` resolves, as a landed request does. */
vi.mock('@/store/cueStacks', () => ({
  // The Move in dark plan: none here (its cells are `CueSheet.test.tsx`'s).
  useCueStackMoveInDarkQuery: (_arg: unknown, opts?: { selectFromResult?: (r: { data: undefined }) => unknown }) =>
    opts?.selectFromResult ? opts.selectFromResult({ data: undefined }) : { data: undefined },
}))
vi.mock('@/components/cues/CueRowParts', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/components/cues/CueRowParts')>()
  return {
    // The real pip, inside a box the row-body tests click.
    CueStatePip: (props: React.ComponentProps<typeof actual.CueStatePip>) => (
      <div data-testid="pip">
        <actual.CueStatePip {...props} />
      </div>
    ),
    cueArmLabel: actual.cueArmLabel,
    CueTargetChip: () => <div />,
    useExpandedCue: () => ({
      cueData: { id: 1, name: 'Q1', adHocFx: [], triggers: [], layers: [] },
      targets: [],
      isFetching: false,
    }),
  }
})
vi.mock('@/hooks/useCueFade', () => ({
  useCueFade: () => ({ fadeProgress: null, fadeRemainMs: null }),
  useCueAutoProgress: () => null,
  useCueAutoSpan: () => null,
}))
/** What the card hands its editor — the editor itself is `CueEditor.test.tsx`'s. */
const editorProps: { last?: Record<string, unknown> } = {}
vi.mock('@/components/cues/editor/CueEditor', () => ({
  CueEditor: (props: Record<string, unknown>) => {
    editorProps.last = props
    return <div data-testid="cue-editor" data-cue-editor={String(props.cueId)} data-cue-editor-host={String(props.host)} />
  },
}))

import { CueCardEditor } from './CueCardEditor'

const cue: CueStackCueRow = {
  id: 1,
  entryId: 101,
  name: 'Q1',
  sortOrder: 1,
  layerCount: 0,
  adHocFxCount: 0,
  autoAdvance: false,
  autoAdvanceDelayMs: null,
  fadeDurationMs: 2000,
  fadeCurve: 'LINEAR',
  cueNumber: '1',
  cueNumberAuto: false,
  notes: null,
  cueType: 'STANDARD',
}

function draw(over: Partial<React.ComponentProps<typeof CueCardEditor>> = {}) {
  const onToggleExpanded = vi.fn()
  const onSetStandby = vi.fn()
  const utils = render(
    <CueCardEditor
      cue={cue}
      stackId={7}
      projectId={1}
      expanded={false}
      onToggleExpanded={onToggleExpanded}
      onSetStandby={onSetStandby}
      {...over}
    />,
  )
  return { ...utils, onToggleExpanded, onSetStandby }
}

afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

describe('CueCardEditor', () => {
  it('expands from the chevron while locked', () => {
    // The regression this suite exists for. Locked, the row body arms the cue rather than expanding
    // it — so if the chevron is not its own target there is no way to open a card during a show.
    const { onToggleExpanded, onSetStandby } = draw({ locked: true })
    fireEvent.click(screen.getByLabelText('Expand cue'))

    expect(onToggleExpanded).toHaveBeenCalledTimes(1)
    expect(onSetStandby).not.toHaveBeenCalled()
  })

  it('expands from the chevron while unlocked', () => {
    const { onToggleExpanded } = draw({ locked: false })
    fireEvent.click(screen.getByLabelText('Expand cue'))
    expect(onToggleExpanded).toHaveBeenCalledTimes(1)
  })

  it('arms the cue from the row body while locked', () => {
    // Locked is the running state, where reaching for a cue means "go there next".
    const { onToggleExpanded, onSetStandby } = draw({ locked: true })
    fireEvent.click(screen.getByTestId('pip'))

    expect(onSetStandby).toHaveBeenCalledTimes(1)
    expect(onToggleExpanded).not.toHaveBeenCalled()
  })

  it('expands from the row body while unlocked', () => {
    // Unlocked means editing, where reaching for a cue means "let me look at it". Arming is
    // deliberately unavailable: it changes what GO fires, which is the show.
    const { onToggleExpanded, onSetStandby } = draw({ locked: false })
    fireEvent.click(screen.getByTestId('pip'))

    expect(onToggleExpanded).toHaveBeenCalledTimes(1)
    expect(onSetStandby).not.toHaveBeenCalled()
  })

  it('expands the row body of the live cue rather than re-arming it', () => {
    const { onToggleExpanded, onSetStandby } = draw({ locked: true, isActive: true })
    fireEvent.click(screen.getByTestId('pip'))

    expect(onToggleExpanded).toHaveBeenCalledTimes(1)
    expect(onSetStandby).not.toHaveBeenCalled()
  })

  it.each([false, true])('locked %s: the grey pip arms the cue and does not expand it', (locked) => {
    const { onToggleExpanded, onSetStandby } = draw({ locked })
    const pip = screen.getByRole('button', { name: 'Arm Q1 as the next GO' })
    fireEvent.click(pip)
    expect(onSetStandby).toHaveBeenCalledTimes(1)
    expect(onToggleExpanded).not.toHaveBeenCalled()
  })

  it('the live and next pips are read-outs', () => {
    draw({ isActive: true })
    expect(screen.getByTitle('On stage').tagName).toBe('SPAN')
    expect(screen.queryByRole('button', { name: /as the next GO/ })).toBeNull()
    cleanup()
    draw({ isStandby: true })
    expect(screen.getByTitle('Next GO').tagName).toBe('SPAN')
    expect(screen.queryByRole('button', { name: /as the next GO/ })).toBeNull()
  })

  it('unlocked, the grip has its own slot before the pip, so the pip stays visible; locked, there is no grip', () => {
    const { container } = draw({ locked: false })
    const grip = container.querySelector('[data-cue-card-grip]')!
    expect(grip).not.toBeNull()
    expect(grip.nextElementSibling).toBe(screen.getByTestId('pip'))
    expect(grip.contains(screen.getByTestId('pip'))).toBe(false)
    expect(screen.getByTestId('pip').className).not.toContain('opacity-0')
    cleanup()
    const locked = draw({ locked: true })
    expect(locked.container.querySelector('[data-cue-card-grip]')).toBeNull()
  })

  it('reports the open state to assistive tech', () => {
    draw({ expanded: true })
    expect(screen.getByLabelText('Collapse cue').getAttribute('aria-expanded')).toBe('true')
  })

  it('makes dragging impossible while locked', () => {
    // Through dnd-kit's own `disabled`, not by unmounting the context — the row needs its
    // `SortableContext` ancestor either way.
    draw({ locked: true })
    expect(sortableArgs.disabled).toBe(true)
    expect(screen.queryByLabelText(/drag/i)).toBeNull()
  })

  it('allows dragging while unlocked', () => {
    draw({ locked: false })
    expect(sortableArgs.disabled).toBe(false)
  })

  it('draws the whole action set under the row while locked, and the editor read-only below it', () => {
    // D8: locked, the strip is drawn whole — Blind edit works, the rest ask to unlock — and the
    // editor under it reads (§4.6).
    const unlock = vi.fn()
    draw({ locked: true, expanded: true, onRequestUnlock: unlock })
    expect(screen.getByTestId('cue-editor')).toBeTruthy()
    expect(editorProps.last).toMatchObject({ cueId: 1, entryId: 101, locked: true, host: 'card' })
    expect(screen.getByTestId('cue-actions')).toBeTruthy()
    expect(actionProps.last).toMatchObject({
      host: 'strip',
      locked: true,
      onRequestUnlock: unlock,
      rows: [{ cueId: 1, name: 'Q1', cueNumber: '1', entryId: 101, stackId: 7 }],
    })
  })

  it('draws the action set, then the editor, while unlocked — and no Cue properties door', () => {
    draw({ locked: false, expanded: true })
    const strip = screen.getByTestId('cue-actions')
    const editor = screen.getByTestId('cue-editor')
    expect(actionProps.last).toMatchObject({ locked: false, fromShowView: true })
    expect(editorProps.last).toMatchObject({ locked: false, host: 'card' })
    // The strip directly under the row, then the editor (§4.2).
    expect(strip.compareDocumentPosition(editor) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(screen.queryByText(/Cue properties/)).toBeNull()
  })

  it('draws no actions and no editor on a closed card', () => {
    draw({ expanded: false })
    expect(screen.queryByTestId('cue-actions')).toBeNull()
    expect(screen.queryByTestId('cue-editor')).toBeNull()
  })

  it('writes a number edit to the entry, not the cue', () => {
    sendEdit.mockClear()
    draw()
    fireEvent.click(screen.getByRole('button', { name: /^cue number:/ }))
    const input = screen.getByRole('textbox', { name: 'cue number' })
    fireEvent.change(input, { target: { value: '14.50' } })
    fireEvent.keyDown(input, { key: 'Enter' })
    expect(sendEdit).toHaveBeenCalledWith({ op: 'entry', stackId: 7, entryId: 101, cueId: 1, patch: { cueNumber: '14.5', placement: 'ASK' } })
    expect(sendEdit).toHaveBeenCalledTimes(1)
  })

  it('marks a cue in two stacks and names the other place', () => {
    draw({
      places: [
        { stackId: 7, stackName: 'Act 1', entryId: 101, cueNumber: '1' },
        { stackId: 8, stackName: 'Act 2', entryId: 205, cueNumber: '14' },
      ],
    })
    const chip = screen.getByRole('button', { name: /in 2 stacks/ })
    expect(chip.getAttribute('title')).toBe('Also Act 2 · Q14')
  })

  it('draws no mark for a cue in one place', () => {
    draw({ places: [{ stackId: 7, stackName: 'Act 1', entryId: 101, cueNumber: '1' }] })
    expect(document.querySelector('[data-shared-cue]')).toBeNull()
  })
})
