import { describe, expect, it } from 'vitest'
import { isShadeOf, isUvGlow, NO_UV_GLOW, UV_GLOW_PRESETS, uvGlowAt, uvGlowColour, uvGlowStrength } from './uvGlow'

describe('a UV glow as a colour and a strength', () => {
  it('reads every preset back from what it stores, at every step of the slider', () => {
    for (const { colour } of UV_GLOW_PRESETS) {
      expect(uvGlowStrength(colour)).toBe(100)
      for (let strength = 5; strength <= 100; strength += 5) {
        const stored = uvGlowAt(colour, strength)
        expect(isShadeOf(stored, colour), `${colour} at ${strength}`).toBe(true)
        expect(uvGlowStrength(stored), `${colour} at ${strength}`).toBe(strength)
        if (strength >= 20) expect(uvGlowColour(stored), `${colour} at ${strength}`).toBe(colour)
      }
    }
  })

  it('brightens a colour that is no preset’s shade to its own full strength', () => {
    expect(uvGlowColour('#400080')).toBe('#8000ff')
    expect(uvGlowStrength('#400080')).toBe(50)
  })

  it('takes black, empty and malformed as no glow', () => {
    expect([NO_UV_GLOW, '', 'green', '#39ff14'].map(isUvGlow)).toEqual([false, false, false, true])
  })
})
