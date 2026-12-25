// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, render as rtlRender, screen } from '@testing-library/react'
import { Provider } from 'react-redux'
import { configureStore } from '@reduxjs/toolkit'
import type { CueStack } from '@/api/cueStacksApi'
import { runnerSlice } from '@/store/runnerSlice'

/**
 * Characterisation suite written before session 2b (`desk-simplification-plan.md` §Session 2b,
 * phase 0). `ShowView` is the switch between the stack list and one stack's cues, and 2b changes
 * both sides of it — so the two rules it enforces today need pinning first.
 */

const detail: { props?: Record<string, unknown> } = {}
vi.mock('./StackDetail', () => ({
  StackDetail: (p: Record<string, unknown>) => {
    detail.props = p
    return <div data-testid="stack-detail" />
  },
}))
vi.mock('./ShowOverview', () => ({
  ShowOverview: () => <div data-testid="show-overview" />,
}))

const toast = vi.hoisted(() => vi.fn())
vi.mock('sonner', () => ({ toast }))

import { showLedger } from '@/lib/showEdits/ledger'
import { cueRow } from '@/test/cueEntries'
import { ShowView } from './ShowView'
import { CueGoToContext, type CueGoTo } from './cueGoTo'

// `useStackRun` reads the runner slice for a stack off the playhead.
const render = (ui: React.ReactElement) =>
  rtlRender(<Provider store={configureStore({ reducer: { runner: runnerSlice.reducer } })}>{ui}</Provider>)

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

const STACKS = [mkStack(), mkStack({ id: 11, name: 'Act 2', sortOrder: 1 })]

function draw(over: Partial<React.ComponentProps<typeof ShowView>> = {}) {
  return render(
    <ShowView
      projectId={1}
      stacks={STACKS}
      drillStackId={null}
      onDrillStack={vi.fn()}
      activeStackId={null}
      activeEntryId={null}
      isExpanded={() => false}
      onToggleExpanded={vi.fn()}
      {...over}
    />,
  )
}

afterEach(() => {
  cleanup()
  detail.props = undefined
  vi.clearAllMocks()
})

describe('ShowView', () => {
  it('shows the stack list when nothing is drilled', () => {
    draw()
    expect(screen.getByTestId('show-overview')).toBeTruthy()
    expect(screen.queryByTestId('stack-detail')).toBeNull()
  })

  it('shows one stack when drilled in', () => {
    draw({ drillStackId: 11 })
    expect(screen.getByTestId('stack-detail')).toBeTruthy()
    expect((detail.props!.stack as CueStack).id).toBe(11)
  })

  it('falls back to the stack list when the drilled stack is unknown', () => {
    draw({ drillStackId: 404 })
    expect(screen.getByTestId('show-overview')).toBeTruthy()
  })

  it('passes the active cue only while drilled into the live stack', () => {
    // The green marker belongs to the stack that is actually running. Showing it in a stack the
    // operator is merely reading would claim a cue is on stage when it is not.
    draw({ drillStackId: 10, activeStackId: 10, activeEntryId: 5 })
    expect(detail.props!.activeEntryId).toBe(5)
  })

  it('nulls the active cue when drilled into a stack that is not live', () => {
    draw({ drillStackId: 11, activeStackId: 10, activeEntryId: 5 })
    expect(detail.props!.activeEntryId).toBeNull()
  })

  it('passes the armed cue through in the live stack', () => {
    // Was "supplies no standby cue at all" — the gap phase 3 closed. `StackDetail` had accepted
    // this prop and `CueCardEditor` had drawn a blue "next" accent from it since 2a, with nothing
    // supplying it, so the affordance was unreachable in Show while Run had it.
    draw({ drillStackId: 10, activeStackId: 10, activeEntryId: 5, standbyEntryId: 6 })
    expect(detail.props!.standbyEntryId).toBe(6)
  })

  it('withholds the arming callback in a stack that is not live', () => {
    // Show-critical. `transport.setStandby` acts on the *playhead*, so handing a browsed stack's row
    // an arming callback would arm a cue id that is not in the live stack — the next GO fires the
    // wrong thing, or the POST 4xxs. Exactly the stray click the browse/arm split exists to stop,
    // and it must be gated like the three sibling props beside it.
    draw({ drillStackId: 11, activeStackId: 10, onSetStandby: vi.fn() })
    expect(detail.props!.onSetStandby).toBeUndefined()
  })

  it('passes the arming callback through in the live stack', () => {
    const onSetStandby = vi.fn()
    draw({ drillStackId: 10, activeStackId: 10, onSetStandby })
    const arm = detail.props!.onSetStandby as (cueId: number, entryId: number) => void
    arm(7, 70)
    expect(onSetStandby).toHaveBeenCalledExactlyOnceWith(7, 70)
  })

  it('opens no card in a stack the desk has not moved its cue to, though the cue is there already', () => {
    const onToggleExpanded = vi.fn()
    const stacks = [mkStack({ cues: [cueRow(1), cueRow(2)] }), mkStack({ id: 11, name: 'Act 2', sortOrder: 1, cues: [cueRow(2, { entryId: 202 })] })]
    act(() => void showLedger(1).add({ op: 'moveEntry', stackId: 10, entryId: 102, cueId: 2, toStackId: 11 }))
    draw({ stacks, drillStackId: 11, onToggleExpanded })
    expect((detail.props!.stack as CueStack).cues.map((c) => c.entryId)).toEqual([202, 102])
    const toggle = detail.props!.onToggleExpanded as (entryId: number) => void
    toggle(102)
    expect(toast).toHaveBeenCalledExactlyOnceWith('Not saved yet', { id: 'not-saved-yet' })
    toggle(202)
    expect(onToggleExpanded).toHaveBeenCalledExactlyOnceWith(202)
  })

  it('withholds the armed cue in a stack that is not live', () => {
    // Same reasoning as the active cue: "next GO" is a fact about the running stack, and drawing
    // it on a stack being read would claim a cue was queued when it was not.
    draw({ drillStackId: 11, activeStackId: 10, activeEntryId: 5, standbyEntryId: 6 })
    expect(detail.props!.standbyEntryId).toBeNull()
  })

  describe('drilled into a running stack off the playhead (a busk stack)', () => {
    const row = (entryId: number, id: number) => ({
      entryId, id, cueType: 'STANDARD', name: `Q${id}`, cueNumber: String(id), fadeDurationMs: 500,
    }) as unknown as CueStack['cues'][number]
    const chase = mkStack({
      id: 12, name: 'Chase A', inRunningOrder: false, loop: true,
      cues: [row(1, 21), row(2, 22), row(3, 23)],
      activeCueId: 22, activeEntryId: 2, nextCueId: 23, nextEntryId: 3,
    })

    it('lights its live and next rows, the played cues before them, and reads its fade from the server', () => {
      draw({ stacks: [...STACKS, chase], drillStackId: 12, activeStackId: 10, activeEntryId: 5, standbyEntryId: 6 })
      expect(detail.props!.activeEntryId).toBe(2)
      expect(detail.props!.standbyEntryId).toBe(3)
      expect(detail.props!.completedCueIds).toEqual([21])
      expect(detail.props!.fadeStackId).toBe(12)
      expect(detail.props!.fadeSource).toBe('server')
    })

    it('keeps standby the playhead’s: no arming callback', () => {
      draw({ stacks: [...STACKS, chase], drillStackId: 12, activeStackId: 10, onSetStandby: vi.fn() })
      expect(detail.props!.onSetStandby).toBeUndefined()
    })

    it('lights nothing once it stops', () => {
      const stopped = { ...chase, activeCueId: null, activeEntryId: null, nextCueId: 21, nextEntryId: 1 }
      draw({ stacks: [...STACKS, stopped], drillStackId: 12, activeStackId: 10 })
      expect(detail.props!.activeEntryId).toBeNull()
      expect(detail.props!.standbyEntryId).toBeNull()
      expect(detail.props!.fadeStackId).toBeNull()
    })
  })

  describe('off the playhead, with the page offering Next', () => {
    const goTo = (reached: number[]): CueGoTo => ({
      reaches: (id) => id != null && reached.includes(id),
      nextLabel: (_id, cue) => `Next: Act 2 ${cue.name}`,
      next: vi.fn(),
      goNow: vi.fn(),
    })
    const drawWith = (value: CueGoTo, over: Partial<React.ComponentProps<typeof ShowView>> = {}) =>
      render(
        <CueGoToContext.Provider value={value}>
          <ShowView
            projectId={1}
            stacks={STACKS}
            drillStackId={11}
            onDrillStack={vi.fn()}
            activeStackId={10}
            activeEntryId={null}
            isExpanded={() => false}
            onToggleExpanded={vi.fn()}
            {...over}
          />
        </CueGoToContext.Provider>,
      )

    it('a row of a running-order stack makes its cue next there, never through the live transport', () => {
      const value = goTo([11])
      const onSetStandby = vi.fn()
      drawWith(value, { onSetStandby })
      const arm = detail.props!.onSetStandby as (cueId: number, entryId: number) => void
      expect(arm).toBeDefined()
      arm(7, 70)
      expect(value.next).toHaveBeenCalledWith(11, 70)
      expect(onSetStandby).not.toHaveBeenCalled()
    })

    it('a stack the page does not reach (a busk stack) still gets no arming callback', () => {
      drawWith(goTo([]), { onSetStandby: vi.fn() })
      expect(detail.props!.onSetStandby).toBeUndefined()
    })

    it('the live stack keeps the transport’s own arming', () => {
      const onSetStandby = vi.fn()
      const value = goTo([11])
      drawWith(value, { drillStackId: 10, onSetStandby })
      ;(detail.props!.onSetStandby as (cueId: number, entryId: number) => void)(7, 70)
      expect(onSetStandby).toHaveBeenCalledWith(7, 70)
      expect(value.next).not.toHaveBeenCalled()
    })
  })
})
