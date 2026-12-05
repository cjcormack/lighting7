import { describe, expect, it } from 'vitest'
import type { CheckPad } from '@/api/checkWsApi'
import { CHECK_PAD_FINE, centreNudge, dragNudge, keepNudge, padPoint, sameNudge } from './checkPad'

const PAD: CheckPad = {
  pan: { locate: 100, min: 0, max: 255, centre: 128 },
  tilt: { locate: 128, min: 0, max: 255, centre: 128 },
}

describe('Check pad', () => {
  it('a drag across the pad is the whole travel, and Fine makes it finer', () => {
    expect(dragNudge(PAD, null, 255, 0, 255, 255, false)).toEqual({ pan: 155, tilt: 0 })
    expect(dragNudge(PAD, null, 10, 0, 255, 255, false).pan).toBeCloseTo(10)
    expect(dragNudge(PAD, null, 10, 0, 255, 255, true).pan).toBeCloseTo(10 / CHECK_PAD_FINE)
  })

  it('up the screen is up the tilt, and a drag goes on from the nudge it started at', () => {
    expect(dragNudge(PAD, { pan: 5, tilt: 2 }, 0, -20, 255, 255, false)).toEqual({ pan: 5, tilt: 22 })
  })

  it('keeps the unit inside its range', () => {
    expect(keepNudge(PAD, { pan: -500, tilt: 500 })).toEqual({ pan: -100, tilt: 127 })
  })

  it('Centre lands both axes at their centre', () => {
    expect(centreNudge(PAD)).toEqual({ pan: 28, tilt: 0 })
  })

  it('says where the unit points, the nudge included', () => {
    expect(padPoint(PAD, null)).toEqual({ x: 100 / 255, y: 128 / 255 })
    expect(padPoint(PAD, { pan: 155, tilt: -128 })).toEqual({ x: 1, y: 0 })
  })

  it('two nudges are the same write to a fine step', () => {
    expect(sameNudge(null, { pan: 0, tilt: 0 })).toBe(true)
    expect(sameNudge({ pan: 1, tilt: 0 }, { pan: 1 + 1 / 1024, tilt: 0 })).toBe(true)
    expect(sameNudge({ pan: 1, tilt: 0 }, { pan: 1 + 1 / 256, tilt: 0 })).toBe(false)
  })
})
