import { describe, expect, it } from 'vitest'
import { currentHistoryStep, historyStepHeaders, historyStepKey, inHistoryStep } from './historyStep'

describe('a history step', () => {
  it('names the same cells by the same short key, in any order', () => {
    const cells = Array.from({ length: 300 }, (_, i) => `fixture-${i}|dimmer`)
    const key = historyStepKey('set', cells)
    expect(key).toBe(historyStepKey('set', [...cells].reverse()))
    expect(key.length).toBeLessThanOrEqual(64)
    expect(key).not.toBe(historyStepKey('set', cells.slice(1)))
    expect(key).not.toBe(historyStepKey('clear', cells))
  })

  it('holds only while its gesture runs, and nests', () => {
    const outer = { key: 'a', label: 'A' }
    const inner = { key: 'b', label: 'B' }
    inHistoryStep(outer, () => {
      inHistoryStep(inner, () => expect(currentHistoryStep()).toBe(inner))
      expect(currentHistoryStep()).toBe(outer)
    })
    expect(currentHistoryStep()).toBeNull()
  })

  it('travels on a REST write as key;label, the label encoded', () => {
    expect(historyStepHeaders({ key: 'clear|2|q', label: 'Release 2 cells' })).toEqual({
      headers: { 'X-History-Step': 'clear|2|q;Release%202%20cells' },
    })
    expect(historyStepHeaders(undefined)).toEqual({})
  })
})
