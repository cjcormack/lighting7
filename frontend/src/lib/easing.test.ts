import { describe, expect, it } from 'vitest'
import vectors from '../../../src/test/resources/dmx/easingCurves.fixture.json'
import { ease, EASING_CURVES } from './easing'

describe('the fade curves, held to the desk’s vector', () => {
  it('names the same curves in the same order', () => {
    expect(EASING_CURVES).toEqual(Object.keys(vectors.curves))
  })

  it.each(EASING_CURVES)('%s', (curve) => {
    vectors.t.forEach((t, i) => expect(ease(curve, t)).toBeCloseTo(vectors.curves[curve][i], 8))
  })
})
