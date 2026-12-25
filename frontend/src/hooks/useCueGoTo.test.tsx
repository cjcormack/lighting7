// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { CueStack } from '@/api/cueStacksApi'
import type { CueGoTo } from '@/components/runner/cueGoTo'

const goToStack = vi.fn((_body: unknown) => ({ unwrap: () => Promise.resolve({}) }))
vi.mock('../store/cueStacks', () => ({
  useGoToStackMutation: () => [goToStack],
}))

const toast = vi.hoisted(() => vi.fn())
vi.mock('sonner', () => ({ toast }))

import { useCueGoTo } from './useCueGoTo'

const mkStack = (over: Partial<CueStack> = {}): CueStack => ({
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

const q8 = { id: 8, entryId: 80, name: 'Ball', cueNumber: '8' } as CueStack['cues'][number]

const probe: { goTo?: CueGoTo } = {}
function Host({ stacks, activeStackId }: { stacks: CueStack[]; activeStackId: number | null }) {
  const { goTo, dialog } = useCueGoTo({ projectId: 1, stacks, activeStackId, transport: { cancelAnimations: vi.fn() } })
  probe.goTo = goTo
  return <>{dialog}</>
}

afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

describe('useCueGoTo', () => {
  const act2 = mkStack({ id: 11, name: 'Act 2', sortOrder: 1, cues: [q8] })
  const song = mkStack({ id: 12, name: 'Song', inRunningOrder: false, cues: [q8] })

  it('reaches a running-order stack off the playhead, and labels its rows Next', () => {
    render(<Host stacks={[mkStack(), act2, song]} activeStackId={10} />)
    expect(probe.goTo!.reaches(11)).toBe(true)
    expect(probe.goTo!.reaches(10)).toBe(false)
    expect(probe.goTo!.reaches(12)).toBe(false)
    expect(probe.goTo!.nextLabel(11, q8)).toBe('Next: Act 2 Q8')
  })

  it('with nothing on stage, Next goes straight through as STANDBY', () => {
    render(<Host stacks={[mkStack(), act2]} activeStackId={10} />)
    act(() => probe.goTo!.next(11, 80))
    expect(goToStack).toHaveBeenCalledWith({ projectId: 1, stackId: 11, entryId: 80, mode: 'STANDBY' })
  })

  it('with a cue on stage, Next and Go now ask first', () => {
    render(<Host stacks={[mkStack({ activeCueId: 1 }), act2]} activeStackId={10} />)
    act(() => probe.goTo!.next(11, 80))
    expect(goToStack).not.toHaveBeenCalled()
    expect(screen.getByText('Make Act 2 Q8 next?')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Make it next' }))
    expect(goToStack).toHaveBeenCalledWith({ projectId: 1, stackId: 11, entryId: 80, mode: 'STANDBY' })

    act(() => probe.goTo!.goNow(11, 80))
    expect(screen.getByText('Go to Act 2 Q8 now?')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Go now' }))
    expect(goToStack).toHaveBeenLastCalledWith({ projectId: 1, stackId: 11, entryId: 80, mode: 'FIRE' })
  })

  it('reaches nothing while the show is stopped', () => {
    render(<Host stacks={[mkStack(), act2]} activeStackId={null} />)
    expect(probe.goTo!.reaches(11)).toBe(false)
    act(() => probe.goTo!.next(11, 80))
    expect(goToStack).not.toHaveBeenCalled()
  })

  it('names the stack truly on stage, never the target', () => {
    const act3 = mkStack({ id: 13, name: 'Act 3', sortOrder: 2, cues: [q8] })
    // Act 1 is held on stage after a stand-by onto a dark Act 3; Act 2 is the target and live itself.
    render(<Host stacks={[{ ...act2, activeCueId: 5 }, mkStack({ activeCueId: 1 }), act3]} activeStackId={13} />)
    act(() => probe.goTo!.next(11, 80))
    expect(screen.getByText(/Act 1 stays on stage/)).toBeTruthy()
  })

  it('goes nowhere to a place the desk does not have there yet, though its cue is there already', () => {
    render(<Host stacks={[mkStack({ activeCueId: 1 }), act2]} activeStackId={10} />)
    act(() => probe.goTo!.next(11, 81))
    act(() => probe.goTo!.goNow(11, 81))
    expect(toast).toHaveBeenCalledTimes(2)
    expect(toast).toHaveBeenLastCalledWith('Not saved yet', { id: 'not-saved-yet' })
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(goToStack).not.toHaveBeenCalled()
  })

  it('Cancel sends nothing', () => {
    render(<Host stacks={[mkStack({ activeCueId: 1 }), act2]} activeStackId={10} />)
    act(() => probe.goTo!.goNow(11, 80))
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(goToStack).not.toHaveBeenCalled()
  })
})
