import { createElement } from 'react'
import { describe, expect, it } from 'vitest'
import { reuseById, sameValue } from './sameValue'

describe('sameValue', () => {
  it('compares plain data by content', () => {
    expect(sameValue({ a: [1, { b: null }] }, { a: [1, { b: null }] })).toBe(true)
    expect(sameValue({ a: 1 }, { a: 1, b: undefined })).toBe(false)
    expect(sameValue([1, 2], [2, 1])).toBe(false)
    expect(sameValue([], {})).toBe(false)
  })

  it('compares maps and sets by content', () => {
    expect(sameValue(new Map([['a', { n: 1 }]]), new Map([['a', { n: 1 }]]))).toBe(true)
    expect(sameValue(new Map([['a', 1]]), new Map([['a', 2]]))).toBe(false)
    expect(sameValue(new Set([1]), new Set([2]))).toBe(false)
    expect(sameValue(new Map(), {})).toBe(false)
  })

  it('compares functions, elements and class instances by identity', () => {
    expect(sameValue(() => 1, () => 1)).toBe(false)
    expect(sameValue(createElement('i'), createElement('i'))).toBe(false)
    expect(sameValue(new Date(0), new Date(0))).toBe(false)
  })
})

describe('reuseById', () => {
  it('keeps each unchanged item, and the list where nothing moved', () => {
    const before = [{ id: 'a', n: 1 }, { id: 'b', n: 1 }]
    expect(reuseById(before, [{ id: 'a', n: 1 }, { id: 'b', n: 1 }])).toBe(before)
    const after = reuseById(before, [{ id: 'a', n: 1 }, { id: 'b', n: 2 }])
    expect(after[0]).toBe(before[0])
    expect(after[1]).toEqual({ id: 'b', n: 2 })
    expect(reuseById(before, [{ id: 'b', n: 1 }, { id: 'a', n: 1 }])).toEqual([before[1], before[0]])
  })

  it('takes an item given again as it was kept, though the kept one is another object', () => {
    const kept = [{ id: 'a', parts: [1] }]
    const parts = [1]
    const given = [{ id: 'a', parts }]
    expect(reuseById(kept, [{ id: 'a', parts }], given)[0]).toBe(kept[0])
    expect(reuseById(kept, [{ id: 'a', parts: [2] }], given)[0]).toEqual({ id: 'a', parts: [2] })
    expect(reuseById(kept, given, given)).toBe(kept)
  })
})
