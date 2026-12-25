// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { CueStack, CueStackCueRow } from '@/api/cueStacksApi'

/**
 * The phone runner's cards since venue-visit plan S3 took the cards' 2D `MiniStage` away: each
 * card's toggle is Details alone, and both cards open collapsed — on the phone as in the busk
 * view's Show tab, which mounts this same component.
 */

vi.mock('@/store/cueHolds', () => ({ useCueEdited: () => false }))
vi.mock('@/store/cues', () => ({
  useProjectCueQuery: () => ({ data: { id: 1 } }),
}))
vi.mock('@/components/cues/CueDetailContent', () => ({
  CueDetailContent: () => <div data-testid="details" />,
}))
// The Up next card's Move in dark chip reads the store; its words are `StackMovingChip.test.tsx`'s.
vi.mock('@/components/cues/StackMovingChip', () => ({
  StackMovingChip: ({ stackId }: { stackId: number }) => <span data-testid="moving-chip" data-stack={stackId} />,
}))
vi.mock('@/hooks/useCueFade', () => ({
  useCueFade: () => ({ fadeProgress: null, fadeRemainMs: null }),
  useCueAutoProgress: () => null,
  useCueAutoSpan: () => null,
}))
vi.mock('../../SpeedMasters', () => ({ SpeedMastersChip: () => null }))
vi.mock('../StackPickerSheet', () => ({ StackPickerSheet: () => null }))
const list = { entryIds: [] as number[], pick: undefined as ((cueId: number, entryId: number) => void) | undefined }
vi.mock('../MobileCueListSheet', () => ({
  MobileCueListSheet: (p: { cues: { entryId: number }[]; onSelectCue: (cueId: number, entryId: number) => void }) => {
    list.entryIds = p.cues.map((c) => c.entryId)
    list.pick = p.onSelectCue
    return null
  },
}))
vi.mock('../StackFxAmountControl', () => ({ MobileStackFxAmount: () => null }))

import { RunMobile, type RunnerDisplayState } from './RunMobile'
import { resetShowLedgers, showLedger } from '@/lib/showEdits/ledger'

function entry(id: number, cueNumber: string): CueStackCueRow {
  return {
    id,
    entryId: id + 100,
    name: `Q${cueNumber}`,
    sortOrder: id,
    layerCount: 0,
    adHocFxCount: 0,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
    fadeDurationMs: 2000,
    fadeCurve: 'LINEAR',
    cueNumber,
    cueNumberAuto: true,
    notes: null,
    cueType: 'STANDARD',
  }
}

const cues = [entry(1, '1'), entry(2, '2')]
const stack = {
  id: 10,
  name: 'Act 1',
  loop: false,
  sortOrder: 0,
  type: 'STACK',
  label: null,
  cues,
  activeCueId: 1,
  nextCueId: 2,
  canEdit: true,
  canDelete: true,
} as CueStack

const onRequeueCue = vi.fn()

function draw(display: Partial<RunnerDisplayState> = {}) {
  return render(
    <RunMobile
      stacks={[stack]}
      selectedStackId={10}
      stack={stack}
      multiStack={false}
      display={{ activeCue: cues[0], standbyCue: cues[1], nextStack: null, nothingOnDeck: false, goReleases: false, ...display } as unknown as RunnerDisplayState}
      onGo={vi.fn()}
      onBack={vi.fn()}
      onSelectStack={vi.fn()}
      onRequeueCue={onRequeueCue}
      projectId={1}
      fadeStackId={10}
      activeLocation={null}
      standbyLocation={null}
    />,
  )
}

afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

describe('RunMobile cards (venue-visit S3)', () => {
  it('opens both cards collapsed, each with a Details toggle and no Stage', () => {
    draw()
    expect(screen.getAllByRole('button', { name: 'Details' })).toHaveLength(2)
    expect(screen.queryByRole('button', { name: 'Stage' })).toBeNull()
    expect(screen.queryByTestId('details')).toBeNull()
  })

  it('opens one card’s details at a time', () => {
    draw()
    const [current, next] = screen.getAllByRole('button', { name: 'Details' })
    fireEvent.click(current)
    expect(screen.getAllByTestId('details')).toHaveLength(1)
    fireEvent.click(next)
    expect(screen.getAllByTestId('details')).toHaveLength(1)
    fireEvent.click(next)
    expect(screen.queryByTestId('details')).toBeNull()
  })
})

describe('RunMobile with an edit of the show not saved yet', () => {
  afterEach(resetShowLedgers)

  it('takes a cue out of the list at once, and leaves the cards and GO the desk’s', () => {
    draw()
    expect(list.entryIds).toEqual([101, 102])
    act(() => void showLedger(1).add({ op: 'removeEntry', stackId: 10, entryId: 102, cueId: 2 }))
    expect(list.entryIds).toEqual([101])
    expect(screen.getAllByRole('button', { name: 'Details' })).toHaveLength(2)
    expect(screen.getByText('1 / 2')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'GO' })).toBeEnabled()
  })

  it('arms only a cue the desk has in the stack', () => {
    draw()
    list.pick!(2, 102)
    list.pick!(3, 999)
    expect(onRequeueCue).toHaveBeenCalledExactlyOnceWith(2, 102)
  })
})

describe('RunMobile GO / END (busk-stack plan §3 "Release")', () => {
  const goButton = () => screen.getByRole('button', { name: /^(GO|END)$/ })

  it('reads GO with a cue on deck', () => {
    draw()
    expect(goButton()).toHaveTextContent('GO')
    expect(goButton()).toBeEnabled()
  })

  it('reads GO on a Release stack’s last cue, since that GO releases it', () => {
    draw({ activeCue: cues[1], standbyCue: null, nothingOnDeck: true, goReleases: true })
    expect(goButton()).toHaveTextContent('GO')
    expect(goButton()).toBeEnabled()
  })

  it('reads END once the last stack has released, though the desk names its first cue as next', () => {
    draw({ activeCue: null, standbyCue: cues[0], nothingOnDeck: true, goReleases: false })
    expect(goButton()).toHaveTextContent('END')
    expect(goButton()).toBeDisabled()
  })

  it('reads GO after a release when another stack follows in the running order', () => {
    draw({ activeCue: null, standbyCue: cues[0], nothingOnDeck: true, nextStack: { ...stack, id: 11, name: 'Act 2' } })
    expect(goButton()).toHaveTextContent('GO')
  })
})
