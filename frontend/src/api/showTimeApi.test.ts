import { describe, expect, it, vi } from 'vitest'
import { fakeWsConnection } from '../test/fakeWsConnection'
import { createShowTimeWsApi, parseShowTimeFrame, SHOW_STOPPED } from './showTimeApi'

describe('showTime.state', () => {
  it('anchors the phase’s start and a countdown’s end to when the frame arrived', () => {
    const state = parseShowTimeFrame(
      { type: 'showTime.state', projectId: 3, runId: 'r1', recorded: true, kind: 'PREVIEW', phase: 'INTERVAL', targetLabel: 'Act 2', elapsedMs: 4_000, remainingMs: 1_196_000, intervalLengthMs: 1_200_000 },
      50_000,
    )
    expect(state).toMatchObject({ projectId: 3, runId: 'r1', kind: 'PREVIEW', phase: 'INTERVAL', phaseStartedAtMs: 46_000, endsAtMs: 1_246_000 })
  })

  it('reads an unknown phase or type as none, and a frame without a phase as stopped', () => {
    const state = parseShowTimeFrame({ projectId: 3, recorded: false, kind: 'GALA', phase: 'ENCORE' }, 0)
    expect(state).toMatchObject({ kind: null, phase: null, recorded: false, running: false, nextRecorded: true, phaseStartedAtMs: null, cameDown: false })
    expect(parseShowTimeFrame({ projectId: 3, running: true, recorded: true, nextRecorded: false, cameDown: true }, 0)).toMatchObject({
      running: true,
      nextRecorded: false,
      cameDown: true,
    })
  })

  it('keeps the last frame for a late subscriber, and passes on which show’s runs changed', () => {
    const { conn, frame } = fakeWsConnection()
    const api = createShowTimeWsApi(conn)
    expect(api.get()).toBe(SHOW_STOPPED)
    frame({ type: 'showTime.state', projectId: 3, recorded: true, phase: 'ACT', actLabel: 'Act 1', elapsedMs: 0 })
    const seen = vi.fn()
    api.subscribe(seen)
    expect(seen.mock.calls[0][0]).toMatchObject({ phase: 'ACT', actLabel: 'Act 1' })

    const runs = vi.fn()
    api.subscribeRunsChanged(runs)
    frame({ type: 'showRuns.changed', projectId: 3 })
    expect(runs).toHaveBeenCalledWith(3)
  })
})
