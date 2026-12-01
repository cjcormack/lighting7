// @vitest-environment jsdom
import { afterEach, describe, expect, it } from 'vitest'
import { DOUBLE_PRESS_MS, includeArmed, pressIncludeKey, resetBuskInclude, spendIncludeArm } from './buskInclude'

describe('the busk Include key (lighting7 hall-notes D9)', () => {
  afterEach(() => {
    resetBuskInclude()
    window.sessionStorage.clear()
  })

  it('arms until an accepted pad spends it', () => {
    expect(pressIncludeKey(1000)).toBe('armed')
    expect(includeArmed()).toBe(true)
    expect(includeArmed()).toBe(true)
    spendIncludeArm()
    expect(includeArmed()).toBe(false)
  })

  it('latches on a double press, and lets go on the next', () => {
    pressIncludeKey(1000)
    expect(pressIncludeKey(1000 + DOUBLE_PRESS_MS)).toBe('latched')
    spendIncludeArm()
    expect(includeArmed()).toBe(true)
    expect(pressIncludeKey(5000)).toBe('off')
    expect(includeArmed()).toBe(false)
  })

  it('disarms on a second press after the window', () => {
    pressIncludeKey(1000)
    expect(pressIncludeKey(1001 + DOUBLE_PRESS_MS)).toBe('off')
  })

  it('keeps a latch across a reload but not a one-shot arm', () => {
    pressIncludeKey(1000)
    resetBuskInclude()
    expect(includeArmed()).toBe(false)

    pressIncludeKey(1000)
    pressIncludeKey(1000 + DOUBLE_PRESS_MS)
    resetBuskInclude()
    expect(includeArmed()).toBe(true)
  })
})
