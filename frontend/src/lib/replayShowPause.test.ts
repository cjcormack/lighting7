import { describe, expect, it, vi } from 'vitest'
import { type PausableReplay, ReplayShowPause } from './replayShowPause'

type Mode = 'session' | 'buffer' | undefined

function fakeReplay(initial: Mode) {
  let mode: Mode = initial
  let finishStop: () => void = () => {}
  const replay = {
    getRecordingMode: () => mode,
    stop: vi.fn(
      () =>
        new Promise<void>((resolve) => {
          mode = undefined
          finishStop = resolve
        })
    ),
    start: vi.fn(() => {
      mode = 'session'
    }),
    startBuffering: vi.fn(() => {
      mode = 'buffer'
    }),
  } satisfies PausableReplay
  return { replay, finishStop: async () => finishStop() }
}

function setUp(initial: Mode) {
  const fake = fakeReplay(initial)
  const add = vi.fn()
  const pause = new ReplayShowPause<typeof fake.replay>(add)
  return { ...fake, add, pause }
}

describe('ReplayShowPause', () => {
  it.each(['session', 'buffer'] as const)('stops a %s replay while the show runs and resumes it in that mode', async (mode) => {
    const { replay, finishStop, add, pause } = setUp(mode)
    pause.enable(() => replay)
    expect(add).toHaveBeenCalledWith(replay)

    pause.setShowRunning(true)
    expect(replay.stop).toHaveBeenCalledTimes(1)
    await finishStop()

    pause.setShowRunning(false)
    await vi.waitFor(() => expect(replay.getRecordingMode()).toBe(mode))
    expect(mode === 'session' ? replay.start : replay.startBuffering).toHaveBeenCalledTimes(1)
  })

  it('leaves an unsampled replay alone', async () => {
    const { replay, pause } = setUp(undefined)
    pause.enable(() => replay)

    pause.setShowRunning(true)
    pause.setShowRunning(false)
    await Promise.resolve()

    expect(replay.stop).not.toHaveBeenCalled()
    expect(replay.start).not.toHaveBeenCalled()
    expect(replay.startBuffering).not.toHaveBeenCalled()
  })

  it('adds a replay that arrives mid-show only once the show stops', () => {
    const { replay, add, pause } = setUp('buffer')
    pause.setShowRunning(true)
    pause.enable(() => replay)
    expect(add).not.toHaveBeenCalled()

    pause.setShowRunning(false)
    expect(add).toHaveBeenCalledWith(replay)
  })

  it('resumes only after the pause has finished stopping', async () => {
    const { replay, finishStop, pause } = setUp('session')
    pause.enable(() => replay)

    pause.setShowRunning(true)
    pause.setShowRunning(false)
    expect(replay.start).not.toHaveBeenCalled()

    await finishStop()
    await vi.waitFor(() => expect(replay.start).toHaveBeenCalledTimes(1))
  })

  it('stays paused when the show starts again before the stop settles', async () => {
    const { replay, finishStop, pause } = setUp('session')
    pause.enable(() => replay)

    pause.setShowRunning(true)
    pause.setShowRunning(false)
    pause.setShowRunning(true)
    await finishStop()
    await Promise.resolve()
    await Promise.resolve()

    expect(replay.start).not.toHaveBeenCalled()
    expect(replay.stop).toHaveBeenCalledTimes(1)
  })

  it('forgets the paused mode when telemetry stops, and stops without flushing', async () => {
    const { replay, finishStop, pause } = setUp('session')
    pause.enable(() => replay)
    pause.setShowRunning(true)
    await finishStop()

    pause.disable()
    pause.setShowRunning(false)
    pause.enable(() => replay)
    await Promise.resolve()

    expect(replay.stop).toHaveBeenLastCalledWith({ flush: false })
    expect(replay.start).not.toHaveBeenCalled()
  })

  it('adds a replay held through a telemetry restart to the new client', () => {
    const { replay, add, pause } = setUp('buffer')
    const create = vi.fn(() => replay)
    pause.setShowRunning(true)
    pause.enable(create)
    pause.disable()
    pause.setShowRunning(false)
    expect(add).not.toHaveBeenCalled()

    pause.enable(create)
    expect(add).toHaveBeenCalledTimes(1)
    expect(create).toHaveBeenCalledTimes(1)
  })
})
