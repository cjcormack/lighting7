import { describe, expect, it } from 'vitest'
import type { ProgrammerEntry } from '@/api/programmerWsApi'
import { diffAgainstBaseline, snapshotEntries, withLayerChanges, withSceneryChanges, withTempoChanges } from './includeBaseline'

const snap = (o: Record<string, string>) => new Map(Object.entries(o))

describe('diffAgainstBaseline', () => {
  it('counts added, removed and changed values', () => {
    const before = snap({ a: '1', b: '2', gone: '3' })
    const after = snap({ a: '1', b: '9', added: '4' })
    // b changed, `added` added, `gone` removed. `a` is untouched.
    expect(diffAgainstBaseline(before, after)).toBe(3)
  })

  it('is 0 when nothing moved', () => {
    const before = snap({ a: '1' })
    expect(diffAgainstBaseline(before, snap({ a: '1' }))).toBe(0)
  })

  it('is null — NOT 0 — with no baseline', () => {
    // The distinction is the load-bearing one: `0` licenses an "in sync" badge, `null` must not.
    // A tab that reloaded mid-edit, or opened after the Include, has no baseline and cannot know.
    expect(diffAgainstBaseline(null, snap({ a: '1' }))).toBeNull()
    expect(diffAgainstBaseline(null, snap({}))).toBeNull()
  })
})

describe('snapshotEntries', () => {
  it('keeps only the value, keyed as the programmer keys it', () => {
    const entry = (value: string): ProgrammerEntry => ({
      targetKey: 'f:1',
      attribute: 'dimmer',
      value,
      owner: 'web',
      touched: true,
      owners: ['web'],
    })
    const result = snapshotEntries(new Map([['f:1|dimmer', entry('255')]]))
    expect([...result]).toEqual([['f:1|dimmer', '255']])
  })

  it('tells a palette reference from the literal it resolves to, so pressing the palette un-greys Update', () => {
    const literal: ProgrammerEntry = {
      targetKey: 'f:1',
      attribute: 'colour',
      value: '#ff0000',
      owner: 'web',
      touched: true,
      owners: ['web'],
    }
    const referenced: ProgrammerEntry = {
      ...literal,
      reference: { paletteId: 3, paletteUuid: 'uuid-red', name: 'Red' },
    }
    const before = snapshotEntries(new Map([['f:1|colour', literal]]))
    const after = snapshotEntries(new Map([['f:1|colour', referenced]]))
    expect(diffAgainstBaseline(before, after)).toBe(1)
    expect(diffAgainstBaseline(after, before)).toBe(1)
    const edited = snapshotEntries(new Map([['f:1|colour', { ...referenced, value: '#00ff00' }]]))
    expect(diffAgainstBaseline(after, edited)).toBe(0)
  })

  it('leaves out a value a layer holds, since Update writes the layer and not its values', () => {
    const held: ProgrammerEntry = {
      targetKey: 'f:1', attribute: 'dimmer', value: '200', owner: 'layers', touched: false, owners: ['layers'],
    }
    expect(snapshotEntries(new Map([['f:1|dimmer', held]])).size).toBe(0)
  })
})

describe('withLayerChanges', () => {
  it('adds the layers Update would write, so a Look of scenery alone un-greys Update', () => {
    expect(withLayerChanges(0, 1)).toBe(1)
    expect(withLayerChanges(2, 1)).toBe(3)
  })

  it('adds nothing for an absent count, and keeps an unknown value count unknown', () => {
    expect(withLayerChanges(0, undefined)).toBe(0)
    expect(withLayerChanges(null, 1)).toBeNull()
  })
})

describe('withTempoChanges', () => {
  it('adds the held tempos the included cue does not say, and keeps an unknown count unknown', () => {
    expect(withTempoChanges(0, 2)).toBe(2)
    expect(withTempoChanges(1, undefined)).toBe(1)
    expect(withTempoChanges(null, 2)).toBeNull()
  })
})

describe('withSceneryChanges', () => {
  it('adds the held scenery Update would write, so moving the tabs after Include un-greys Update', () => {
    expect(withSceneryChanges(0, 1)).toBe(1)
    expect(withSceneryChanges(3, 2)).toBe(5)
  })

  it('adds nothing for an absent count, and never turns an unknown value count into a number', () => {
    expect(withSceneryChanges(0, undefined)).toBe(0)
    expect(withSceneryChanges(null, 2)).toBeNull()
  })
})
