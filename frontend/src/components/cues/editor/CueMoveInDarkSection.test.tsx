// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Cue } from '@/api/cuesApi'
import type { CueStack, StackMoveInDarkPlan } from '@/api/cueStacksApi'
import type { MoveInDarkHead } from '@/api/moveInDarkApi'
import { cueRow } from '@/test/cueEntries'

/**
 * The Cue tab's *Move in dark* section (move-in-dark plan session 4, design §5.3): the segment and
 * its first option, the delay and move time over the stack's, the head list from the plan merged
 * with what the stack is doing now, the per-head *In dark · Live*, and locked.
 */
const patchCue = vi.fn((_arg: Record<string, unknown>) => ({ unwrap: () => Promise.resolve() }))
vi.mock('@/store/cues', () => ({ usePatchProjectCueMutation: () => [patchCue] }))
vi.mock('@/store/errorToastMiddleware', () => ({ ignoreReportedError: () => {} }))
const world: { stacks: CueStack[]; plan: StackMoveInDarkPlan | undefined; heads: MoveInDarkHead[] } = { stacks: [], plan: undefined, heads: [] }
vi.mock('@/store/cueStacks', () => ({
  useProjectCueStackListQuery: () => ({ data: world.stacks }),
  useCueStackMoveInDarkQuery: (_arg: unknown, opts?: { skip?: boolean }) => ({ data: opts?.skip ? undefined : world.plan }),
}))
vi.mock('@/store/moveInDark', () => ({ useMoveInDarkHeads: () => world.heads }))
vi.mock('@/hooks/useFixtureLookup', () => ({
  useFixtureLookup: () => ({
    fixtures: [
      { key: 'spot-1', name: 'Spot 1' },
      { key: 'spot-2', name: 'Spot 2' },
      { key: 'bar', name: 'Bar', elements: [{ key: 'bar.head-1', displayName: 'Head 1' }, { key: 'bar.head-2', displayName: 'Head 2' }] },
    ],
  }),
}))

import { saveQueue } from '@/lib/saveQueue'
import { CueMoveInDarkSection } from './CueMoveInDarkSection'

const STACK: CueStack = {
  id: 7,
  name: 'Main',
  loop: false,
  sortOrder: 0,
  type: 'STACK',
  label: null,
  cues: [cueRow(10, { entryId: 110, cueNumber: '10' }), cueRow(11, { entryId: 111, cueNumber: '11' }), cueRow(12, { entryId: 112, cueNumber: '12' })],
  activeCueId: null,
  nextCueId: null,
  activeEntryId: null,
  nextEntryId: null,
  standbyEntryId: null,
  canEdit: true,
  canDelete: true,
  moveInDark: { on: true, when: 'EARLY', delayMs: 1000, timeMs: 2000, families: ['POSITION', 'COLOUR', 'BEAM'] },
}

function cue(over: Partial<Cue> = {}): Cue {
  return {
    id: 12,
    name: 'Singer special',
    layers: [],
    adHocFx: [],
    attributeAssignments: [],
    triggers: [],
    cueStackId: 7,
    cueStackName: 'Main',
    entryId: 112,
    sortOrder: 2,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
    fadeDurationMs: 3000,
    fadeCurve: 'SINE_IN_OUT',
    cueNumber: '12',
    cueNumberAuto: false,
    notes: null,
    cueType: 'STANDARD',
    canEdit: true,
    canDelete: true,
    moveInDark: { mode: 'STACK', delayMs: null, timeMs: null, live: [] },
    ...over,
  }
}

function draw(c: Cue = cue(), locked = false) {
  return render(<CueMoveInDarkSection cue={c} projectId={1} locked={locked} idBase="t" />)
}

const headRow = (key: string) => document.querySelector(`[data-head="${key}"]`) as HTMLElement

beforeEach(() => {
  patchCue.mockClear()
  world.stacks = [STACK]
  world.heads = []
  world.plan = {
    stackId: 7,
    rigLoaded: true,
    summary: { heads: 2, cues: 1, live: 1, off: 0 },
    entries: [
      {
        entryId: 112,
        cueId: 12,
        heads: [
          { target: 'spot-1', fromEntryId: 110, families: ['POSITION'] },
          { target: 'bar.head-1', fromEntryId: 111, families: ['POSITION', 'COLOUR'] },
        ],
        live: [{ target: 'spot-2', reason: 'LIT_BEFORE', families: ['POSITION'] }],
      },
    ],
  }
})
afterEach(cleanup)

/** Each save goes out under an id of its own (`docs/ui-saving.md`). */
const SENT = expect.any(String)

describe('CueMoveInDarkSection', () => {
  it('paused, takes no new choice, and saves the delay typed before', () => {
    const c = cue()
    const { rerender } = draw(c)
    const delay = screen.getByLabelText<HTMLInputElement>('Delay')
    fireEvent.change(delay, { target: { value: '2' } })
    rerender(<CueMoveInDarkSection cue={c} projectId={1} locked={false} paused idBase="t" />)
    expect(delay).toHaveAttribute('readonly')
    expect(screen.getByLabelText('Move time')).toHaveAttribute('readonly')
    for (const choice of screen.getAllByRole('radio')) expect(choice).toBeDisabled()
    fireEvent.blur(delay)
    expect(patchCue).toHaveBeenCalledWith({ changeId: SENT, projectId: 1, cueId: 12, moveInDark: { delayMs: 2000 } })
  })

  it('the segment’s first option reads the stack’s setting, and a pick writes the mode alone', () => {
    draw()
    expect(screen.getByRole('radio', { name: 'Stack · Early' })).toHaveAttribute('data-state', 'on')
    fireEvent.click(screen.getByRole('radio', { name: 'Off' }))
    expect(patchCue).toHaveBeenCalledWith({ changeId: SENT, projectId: 1, cueId: 12, moveInDark: { mode: 'OFF' } })
  })

  it('reads Stack · Off on a stack that is off', () => {
    world.stacks = [{ ...STACK, moveInDark: { ...STACK.moveInDark!, on: false } }]
    draw()
    expect(screen.getByRole('radio', { name: 'Stack · Off' })).toBeInTheDocument()
  })

  it('shows the stack’s times until typed over, and blank gives them back', async () => {
    draw(cue({ moveInDark: { mode: 'STACK', delayMs: 1250, timeMs: null, live: [] } }))
    const delay = screen.getByLabelText('Delay')
    const time = screen.getByLabelText('Move time')
    expect(time).toHaveValue('')
    expect(time).toHaveAttribute('placeholder', 'Stack · 2s')
    // A blur with nothing typed writes nothing, though the field shows 1.25 s in tenths.
    fireEvent.blur(delay)
    expect(patchCue).not.toHaveBeenCalled()
    time.focus()
    fireEvent.change(time, { target: { value: '4' } })
    fireEvent.keyDown(time, { key: 'Enter' })
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 12, moveInDark: { timeMs: 4000 } }),
    )
    // Enter commits by leaving the field; back in and out again before the cue reads back sends nothing more.
    expect(patchCue).toHaveBeenCalledTimes(1)
    time.focus()
    fireEvent.blur(time)
    expect(patchCue).toHaveBeenCalledTimes(1)
    fireEvent.change(delay, { target: { value: '' } })
    fireEvent.blur(delay)
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 12, moveInDark: { delayMs: null } }),
    )
    fireEvent.change(delay, { target: { value: '99' } })
    fireEvent.blur(delay)
    expect(screen.getByText(/A delay is 0 to 30 seconds/)).toBeInTheDocument()
    expect(patchCue).toHaveBeenCalledTimes(2)
  })

  it('lists each head it lights: where it moves from, what moves, and how it stands now', () => {
    world.heads = [
      { target: 'spot-1', entryId: 112, cueId: 12, label: 'Q12', state: 'SET', endsAtMs: null, families: ['POSITION'], position: null },
      { target: 'bar.head-1', entryId: 112, cueId: 12, label: 'Q12', state: 'MOVING', endsAtMs: Date.now() + 1000, families: ['POSITION'], position: null },
      // Moving for another cue: not this cue's.
      { target: 'spot-2', entryId: 111, cueId: 11, label: 'Q11', state: 'WAITING', endsAtMs: null, families: ['POSITION'], position: null },
    ]
    draw()
    expect(within(headRow('spot-1')).getByText('Spot 1')).toBeInTheDocument()
    expect(within(headRow('spot-1')).getByText('Q10')).toBeInTheDocument()
    expect(within(headRow('spot-1')).getByText('Set')).toBeInTheDocument()
    expect(within(headRow('bar.head-1')).getByText('Bar Head 1')).toBeInTheDocument()
    expect(within(headRow('bar.head-1')).getByText('Q11')).toBeInTheDocument()
    expect(within(headRow('bar.head-1')).getByText('Position · Colour')).toBeInTheDocument()
    expect(within(headRow('bar.head-1')).getByRole('progressbar')).toBeInTheDocument()
    // Lit before is lit in the entry played before this one, by its number; and it says what moves.
    expect(within(headRow('spot-2')).getByText('Lit in Q11')).toBeInTheDocument()
    expect(within(headRow('spot-2')).getByText('Position')).toBeInTheDocument()
    expect(within(headRow('spot-2')).queryByText('Waiting')).toBeNull()
    expect(screen.getByText('Heads this cue lights')).toBeInTheDocument()
    expect(screen.getByText(/^From: the cue the move happens in\./)).toBeInTheDocument()
  })

  it('Live keeps one head lit; In dark again takes it back, and a head live with its fixture leaves the rest live', async () => {
    const { rerender } = draw()
    fireEvent.click(within(headRow('spot-1')).getByRole('radio', { name: 'Live' }))
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 12, moveInDark: { live: ['spot-1'] } }),
    )
    // A second toggle before the cue reads back builds on the first.
    fireEvent.click(within(headRow('bar.head-1')).getByRole('radio', { name: 'Live' }))
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 12, moveInDark: { live: ['spot-1', 'bar.head-1'] } }),
    )
    rerender(<CueMoveInDarkSection cue={cue({ moveInDark: { mode: 'STACK', live: ['spot-1', 'bar.head-1'] } })} projectId={1} locked={false} idBase="t" />)
    world.plan!.entries[0].live.push({ target: 'bar.head-1', reason: 'KEPT_LIVE' })
    world.plan!.entries[0].heads = world.plan!.entries[0].heads.filter((h) => h.target !== 'bar.head-1')
    rerender(<CueMoveInDarkSection cue={cue({ moveInDark: { mode: 'STACK', live: ['bar'] } })} projectId={1} locked={false} idBase="t" />)
    const bar = within(headRow('bar.head-1'))
    expect(bar.getByRole('radio', { name: 'Live' })).toHaveAttribute('data-state', 'on')
    fireEvent.click(bar.getByRole('radio', { name: 'In dark' }))
    await waitFor(() =>
      expect(patchCue).toHaveBeenLastCalledWith({ changeId: SENT, projectId: 1, cueId: 12, moveInDark: { live: ['bar.head-2'] } }),
    )
  })

  describe('a change taken back before it was sent', () => {
    let answers: (() => void)[]
    beforeEach(() => {
      answers = []
      patchCue.mockImplementation(() => ({ unwrap: () => new Promise<void>((resolve) => answers.push(resolve)) }))
    })
    afterEach(() => {
      patchCue.mockImplementation(() => ({ unwrap: () => Promise.resolve() }))
    })
    const toggle = (head: string, to: 'Live' | 'In dark') => within(headRow(head)).getByRole('radio', { name: to })
    const sentLive = () => patchCue.mock.calls.map(([arg]) => (arg.moveInDark as { live: string[] }).live)

    it('leaves the Live toggle before it on, and the next toggle builds on that one', async () => {
      draw()
      fireEvent.click(toggle('spot-1', 'Live'))
      fireEvent.click(toggle('bar.head-1', 'Live'))
      await act(async () => void saveQueue.undoNewest())
      expect(toggle('spot-1', 'Live')).toHaveAttribute('data-state', 'on')
      expect(toggle('bar.head-1', 'Live')).toHaveAttribute('data-state', 'off')
      fireEvent.click(toggle('bar.head-1', 'Live'))
      await act(async () => answers[0]())
      expect(sentLive()).toEqual([['spot-1'], ['spot-1', 'bar.head-1']])
    })

    it('keeps a Live toggle on its way through the section being drawn again', async () => {
      const { unmount } = draw()
      fireEvent.click(toggle('spot-1', 'Live'))
      unmount()
      draw()
      expect(toggle('spot-1', 'Live')).toHaveAttribute('data-state', 'on')
      fireEvent.click(toggle('bar.head-1', 'Live'))
      await act(async () => answers[0]())
      expect(sentLive()).toEqual([['spot-1'], ['spot-1', 'bar.head-1']])
    })

    it('takes a Delay back out of its field, which can be typed again', async () => {
      draw()
      fireEvent.click(screen.getByRole('radio', { name: 'Off' }))
      const delay = screen.getByLabelText<HTMLInputElement>('Delay')
      const type = (value: string) => {
        act(() => delay.focus())
        fireEvent.change(delay, { target: { value } })
        fireEvent.keyDown(delay, { key: 'Enter' })
      }
      type('4')
      expect(delay).toHaveValue('4s')
      expect(saveQueue.getSnapshot().count).toBe(2)
      await act(async () => void saveQueue.undoNewest())
      expect(delay).toHaveValue('')
      type('4')
      expect(saveQueue.getSnapshot().count).toBe(2)
    })

    it('goes back to the time sent before it, and a time typed back to the stored one is sent', async () => {
      draw()
      const time = screen.getByLabelText<HTMLInputElement>('Move time')
      const type = (value: string) => {
        fireEvent.change(time, { target: { value } })
        fireEvent.blur(time)
      }
      type('4')
      type('5')
      await act(async () => void saveQueue.undoNewest())
      expect(time).toHaveValue('4s')
      type('')
      await act(async () => answers[0]())
      expect(patchCue).toHaveBeenLastCalledWith(expect.objectContaining({ moveInDark: { timeMs: null } }))
    })

    it('draws the mode picked before it', async () => {
      draw()
      fireEvent.click(screen.getByRole('radio', { name: 'Off' }))
      fireEvent.click(screen.getByRole('radio', { name: 'Late' }))
      await act(async () => void saveQueue.undoNewest())
      expect(screen.getByRole('radio', { name: 'Off' })).toHaveAttribute('data-state', 'on')
    })
  })

  it('locked, the controls go and the list stays', () => {
    draw(cue(), true)
    expect(screen.queryByRole('radio', { name: 'Off' })).toBeNull()
    expect(screen.queryByLabelText('Delay')).toBeNull()
    expect(screen.getByText(/Stack · Early · delay Stack · 1s/)).toBeInTheDocument()
    expect(headRow('spot-1')).not.toBeNull()
    expect(within(headRow('spot-1')).queryByRole('radio')).toBeNull()
  })

  it('a loose cue says nothing moves its heads in the dark', () => {
    draw(cue({ cueStackId: null, entryId: null, entries: [] }))
    expect(screen.getByText(/in no stack/)).toBeInTheDocument()
  })

  it('a cue opened from no place reads its first stack', () => {
    draw(cue({ cueStackId: null, entryId: null, entries: [{ entryId: 112, stackId: 7, stackName: 'Main', sortOrder: 2, cueNumber: '12', cueNumberAuto: false, autoAdvance: false, autoAdvanceDelayMs: null }] }))
    expect(headRow('spot-1')).not.toBeNull()
  })
})
