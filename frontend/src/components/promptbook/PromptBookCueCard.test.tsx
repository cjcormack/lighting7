// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { ComponentProps, ReactNode } from 'react'
import type { CueStackCueRow } from '@/api/cueStacksApi'

vi.mock('@/hooks/useCueFade', () => ({ useCueFade: () => ({ fadeProgress: null, fadeRemainMs: null }) }))
// The open card's body is the runner's; here it only has to place the slots the card fills.
vi.mock('@/components/runner/mobile/CueCardBody', () => ({
  CueCardBody: ({ location, afterIdentity, footer }: { location?: string; afterIdentity?: ReactNode; footer?: ReactNode }) => (
    <section>
      <p>{location}</p>
      {afterIdentity}
      {footer}
    </section>
  ),
}))
vi.mock('@/components/scenery/CueSceneryEditor', () => ({
  CueSceneryEditor: ({ cue }: { cue: { id: number } | null }) =>
    cue == null ? null : <div data-testid="scenery-editor">editing {cue.id}</div>,
}))

import { PromptBookCueCard } from './PromptBookCueCard'

afterEach(cleanup)

const noop = () => {}
const entry: CueStackCueRow = {
  id: 2, entryId: 102, name: 'Moon rise', sortOrder: 2, layerCount: 0, adHocFxCount: 0, autoAdvance: false,
  autoAdvanceDelayMs: null, fadeDurationMs: 3000, fadeCurve: 'LINEAR', cueNumber: '2', cueNumberAuto: false,
  notes: null, cueType: 'STANDARD',
}
const props = (over: Partial<ComponentProps<typeof PromptBookCueCard>> = {}): ComponentProps<typeof PromptBookCueCard> => ({
  cue: { entryId: 102, cueId: 2, label: 'Q2', name: 'Moon rise', fadeMs: 3000, fadeCurve: 'LINEAR', stackId: 1, stackName: 'Act 1' },
  status: 'next', anchor: undefined, anchorHint: null, follow: null, cueEntry: entry, projectId: 1, warnings: [], locked: false,
  placing: false, expanded: true, mode: null, onModeChange: noop, fadeStackId: null, canSetNext: false, coverPages: 0,
  onCueClick: noop, onToggleExpanded: noop, onSetStandby: noop, onRemoveAnchor: noop, onEditCue: noop,
  onRenameCue: noop, onRenumberCue: noop, onRenoteCue: noop,
  ...over,
})

/** A rail card's scenery: no lines of it (prompt-book navigation plan D11), and *Scenery…* unlocked. */
describe('PromptBookCueCard · scenery', () => {

  it('offers Scenery… only while unlocked', () => {
    const { rerender } = render(<PromptBookCueCard {...props()} />)
    expect(screen.getByRole('button', { name: 'Scenery…' })).toBeInTheDocument()
    rerender(<PromptBookCueCard {...props({ locked: true })} />)
    expect(screen.queryByRole('button', { name: 'Scenery…' })).toBeNull()
  })

  it('an editor open when the card collapses does not come back with the next expand', () => {
    const { rerender } = render(<PromptBookCueCard {...props()} />)
    fireEvent.click(screen.getByRole('button', { name: 'Scenery…' }))
    expect(screen.getByTestId('scenery-editor')).toHaveTextContent('editing 2')
    rerender(<PromptBookCueCard {...props({ expanded: false })} />)
    expect(screen.queryByTestId('scenery-editor')).toBeNull()
    rerender(<PromptBookCueCard {...props({ expanded: true })} />)
    expect(screen.queryByTestId('scenery-editor')).toBeNull()
  })
})

describe('PromptBookCueCard · an edit not saved yet', () => {
  it.each([true, false])('dashes the card, open %s', (expanded) => {
    const { container, rerender } = render(<PromptBookCueCard {...props({ expanded, unsaved: true })} />)
    expect(container.querySelector('[data-rail-entry]')).toHaveClass('outline-dashed')
    rerender(<PromptBookCueCard {...props({ expanded })} />)
    expect(container.querySelector('[data-rail-entry]')).not.toHaveClass('outline-dashed')
  })
})

describe('PromptBookCueCard · a follower', () => {
  const follow = { headEntryId: 101, afterLabel: 'Q1', delayMs: 3000 }

  it('shows its delay on the row and offers no anchor', () => {
    render(<PromptBookCueCard {...props({ follow, expanded: false, status: 'standby' })} />)
    expect(screen.getByTitle('Follows Q1')).toHaveTextContent('+3.0s')
    expect(screen.queryByText('place anchor')).toBeNull()
  })

  it('names what it follows on the open card, not a missing anchor', () => {
    render(<PromptBookCueCard {...props({ follow })} />)
    expect(screen.getByText('Follows Q1 · +3.0s')).toBeInTheDocument()
    expect(screen.queryByText(/No anchor/)).toBeNull()
    expect(screen.queryByText('place anchor')).toBeNull()
  })

  it('still offers an ordinary unanchored cue its anchor', () => {
    render(<PromptBookCueCard {...props({ expanded: false, status: 'standby' })} />)
    expect(screen.getByText('place anchor')).toBeInTheDocument()
  })
})
