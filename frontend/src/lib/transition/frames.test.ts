import { describe, expect, it } from 'vitest'
import { transitionFrames } from '@/test/transition'
import { channelsAt, frameAt, sceneryHeldAt } from './frames'

describe('a transition’s frames', () => {
  it('reads the frame nearest a moment, and holds at either end', () => {
    const frames = transitionFrames()
    expect([-50, 0, 1_700, 3_500, 7_000, 9_000].map((ms) => frameAt(frames, ms))).toEqual([0, 0, 0, 1, 2, 2])
    expect(frameAt({ ...frames, lengthMs: 0, frameCount: 1 }, 0)).toBe(0)
  })

  it('puts each byte on its channel, beside those that hold', () => {
    const frames = transitionFrames()
    const at = (frame: number) => channelsAt(frames, frame).map(({ channel, value }) => [channel, value])
    expect(at(0)).toEqual([[9, 77], [1, 51], [2, 255]])
    expect(at(1)).toEqual([[9, 77], [1, 128], [2, 127]])
    expect(at(2)).toEqual([[9, 77], [1, 204], [2, 0]])
  })

  it('holds scenery where its own time has it, past the last lane too', () => {
    const frames = transitionFrames({ scenery: [{ elementUuid: 'tabs', from: { open: 0 }, state: { open: 1 }, durationMs: 10_000 }] })
    const open = (ms: number) => sceneryHeldAt(frames, 1, ms)!.entries.tabs.state.open
    expect(open(0)).toBe(0)
    expect(open(5_000)).toBeCloseTo(0.5)
    expect(open(8_000)).toBeLessThan(1)
    expect(open(10_000)).toBe(1)
    expect(sceneryHeldAt(transitionFrames(), 1, 0)).toBeNull()
  })
})
