// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { ComponentProps } from 'react'

vi.mock('@/components/SpeedMasters', () => ({ SpeedMastersChip: () => null }))
vi.mock('@/hooks/useCueFade', () => ({ useCueFade: () => ({ fadeProgress: null, fadeRemainMs: null }) }))

import { CueStackPanel } from './CueStackPanel'

afterEach(cleanup)

const noop = () => {}
const base: ComponentProps<typeof CueStackPanel> = {
  rows: [],
  anchorByEntry: new Map(),
  anchorHintByEntry: new Map(),
  followByEntry: new Map(),
  entryRowByEntry: new Map(),
  statusOf: () => 'standby',
  warningsByEntry: new Map(),
  warnings: [],
  showWarnings: false,
  locked: true,
  placingEntryId: null,
  isExpanded: () => false,
  onToggleExpanded: noop,
  modeOf: () => null,
  onCueModeChange: noop,
  activeStackId: null,
  onCueClick: noop,
  onRemoveAnchor: noop,
  onWarningClick: noop,
  onSetStandby: noop,
  onEditCue: noop,
  onRenameCue: noop,
  onRenumberCue: noop,
  onRenoteCue: noop,
  goDisabled: false,
  showActive: true,
  stackName: 'Act 1',
  projectId: 1,
  coverPages: 0,
}

/** The rail carries the show's cues and nothing else (prompt-book navigation plan D11). */
describe('CueStackPanel · no scenery', () => {
  it('draws no On GO line and no scenery on a card, even for a cue that moves scenery', () => {
    const row = {
      type: 'cue' as const,
      cue: { entryId: 1, cueId: 1, label: 'Q1', name: 'Moon rise', fadeMs: null, fadeCurve: 'LINEAR', stackId: 1, stackName: 'Act 1' },
    }
    render(<CueStackPanel {...base} rows={[row]} />)
    expect(document.querySelector('[data-on-go]')).toBeNull()
    expect(document.querySelector('[data-card-scenery]')).toBeNull()
    expect(screen.queryByText(/On GO/)).toBeNull()
  })
})

describe('CueStackPanel · follow sequences', () => {
  const cue = (entryId: number, label: string) => ({
    type: 'cue' as const,
    cue: { entryId, cueId: entryId, label, name: label, fadeMs: null, fadeCurve: 'LINEAR', stackId: 1, stackName: 'Act 1' },
  })

  it('hangs a follower off the rail, in order, and leaves its head on the rail edge', () => {
    render(
      <CueStackPanel
        {...base}
        rows={[cue(1, 'Q1'), cue(2, 'Q2')]}
        followByEntry={new Map([[2, { headEntryId: 1, afterLabel: 'Q1', delayMs: 2000 }]])}
      />,
    )
    const entries = [...document.querySelectorAll('[data-rail-entry]')].map((e) => e.getAttribute('data-rail-entry'))
    expect(entries).toEqual(['1', '2'])
    const tail = document.querySelector('[data-follow-tail]')!
    expect(tail.querySelector('[data-rail-entry="2"]')).not.toBeNull()
    expect(tail.querySelector('[data-rail-entry="1"]')).toBeNull()
  })
})

describe('CueStackPanel · bookmark headings (D4)', () => {
  it('draws a sticky heading per bookmark row with its cue count, and a click goes to the bookmark', () => {
    const kitchen = { id: 7, kind: 'SCENE' as const, title: 'The Kitchen', label: 'I.2', page: 3, y: 0.2 }
    const onBookmarkClick = vi.fn()
    render(
      <CueStackPanel
        {...base}
        rows={[
          { type: 'bookmark', bookmark: kitchen, cueCount: 1 },
          { type: 'bookmark', bookmark: { ...kitchen, id: 8, title: 'Garden', label: null }, cueCount: 0 },
        ]}
        onBookmarkClick={onBookmarkClick}
      />,
    )
    const heading = document.querySelector<HTMLElement>('[data-rail-bookmark="7"]')!
    expect(heading.textContent).toBe('I.2 The Kitchen1 cue')
    expect(heading.className).toContain('sticky')
    expect(document.querySelector('[data-rail-bookmark="8"]')!.textContent).toBe('Gardenno cues')
    fireEvent.click(heading)
    expect(onBookmarkClick).toHaveBeenCalledWith(kitchen)
  })
})
