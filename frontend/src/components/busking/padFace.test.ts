import { describe, expect, it } from 'vitest'
import type { LookSummary } from '@/api/looksApi'
import type { PaletteSummary } from '@/api/palettesApi'
import { armPadState, cueNumbersLabel, cueStacksLabel, describeLookContents, describePalette, padFaceOf } from './padFace'

function look(over: Partial<LookSummary>): LookSummary {
  return {
    id: 1, uuid: 'l1', name: 'L', notes: null, families: [], rowCount: 0, fxCount: 0, targetCount: 0,
    preview: [], layerCount: 0, buskPageCount: 0, ...over,
  }
}

describe('describeLookContents (pad face)', () => {
  it('counts effects and values, and says empty when there are none', () => {
    expect(describeLookContents(look({ fxCount: 2, rowCount: 3 }))).toBe('2 FX · 3 values')
    expect(describeLookContents(look({}))).toBe('empty')
  })

  it('says how many of its values follow a palette (palette-references plan D22)', () => {
    expect(describeLookContents(look({ rowCount: 3, referenceCount: 2 }))).toBe('3 values (2 follow a palette)')
    expect(describeLookContents(look({ rowCount: 1, referenceCount: 1 }))).toBe('1 value (1 follows a palette)')
  })

  it('counts scenery, so a Look that only flies the moon is not an empty pad (scenery-programmer D10)', () => {
    const moon = { elementUuid: 'moon', elementName: 'Moon', state: { trimM: 3 } }
    expect(describeLookContents(look({ scenery: [moon] }))).toBe('1 scenery')
    expect(describeLookContents(look({ rowCount: 1, scenery: [moon, { ...moon, elementUuid: 'tabs' }] }))).toBe('1 value · 2 scenery')
  })
})

describe('describePalette — around (fixture-fx-sheets plan D16)', () => {
  const circle = (blendMode: string, centre: string): PaletteSummary =>
    ({
      id: 1,
      uuid: 'u',
      name: 'Big circle',
      kind: 'fx',
      family: 'POSITION',
      isGeneric: true,
      fx: {
        fxType: 'Circle',
        family: 'position',
        cycle: 0.5,
        blendMode,
        order: 'NORMAL',
        parameters: { panCentre: centre, tiltCentre: centre, panRadius: '64', tiltRadius: '64' },
        timingSource: 'BEAT',
      },
    }) as unknown as PaletteSummary

  it('says around for a movement palette spelled Around, and nothing for an Absolute one', () => {
    expect(describePalette(circle('ADDITIVE', '128'))).toMatch(/· around$/)
    // A stored Override movement template reads as Absolute (call 6): no word.
    expect(describePalette(circle('OVERRIDE', '128'))).not.toMatch(/around/)
    // Additive with a centre of its own is neither question's answer.
    expect(describePalette(circle('ADDITIVE', '90'))).not.toMatch(/around/)
  })

  it('says the FX’s Speed, and its Own tempo beside it (fx-speed plan D2)', () => {
    const base = circle('OVERRIDE', '90')
    expect(describePalette(base)).toBe('Circle · ½ beat/cycle')
    expect(describePalette({ ...base, fx: { ...base.fx!, cycle: 8, ownBpm: 96 } } as PaletteSummary)).toBe('Circle · 8 beats/cycle · Own 96')
    expect(describePalette({ ...base, fx: { ...base.fx!, cycle: 1, timing: 'HEAD' } } as PaletteSummary)).toBe('Circle · 1 beat/head')
  })

  it('adds ← or ↔ for a non-forward palette and the size where it is under 100 % (effects plan §4.1)', () => {
    const shaped = (over: object): PaletteSummary => {
      const base = circle('OVERRIDE', '128')
      return { ...base, fx: { ...base.fx!, ...over } } as PaletteSummary
    }
    expect(describePalette(shaped({ direction: 'BACKWARD', amount: 0.6 }))).toMatch(/· ← · 60 %$/)
    expect(describePalette(shaped({ direction: 'BOUNCE' }))).toMatch(/· ↔$/)
    expect(describePalette(shaped({ direction: 'FORWARD', amount: 1 }))).not.toMatch(/[←↔%]/)
  })
})

describe('a cue pad names its entries', () => {
  const at = (stackId: number, stackName: string, cueNumber: string | null) => ({
    stackId,
    stackName,
    entryId: stackId * 100,
    cueNumber,
  })

  it('draws one number and stack for a cue in one place', () => {
    const face = padFaceOf({ kind: 'CUE', cue: { id: 1, name: 'Verse', entries: [at(1, 'Main', '12')] } })
    expect(face).toMatchObject({ name: 'Verse', cueNumber: '12', stackName: 'Main' })
  })

  it('joins two numbers and counts past them, so the line stays legible', () => {
    expect(cueNumbersLabel([at(1, 'Main', '14'), at(2, 'Encore', '3')])).toBe('14 · 3')
    expect(cueNumbersLabel([at(1, 'Main', '14'), at(2, 'Encore', '3'), at(3, 'Reprise', '1')])).toBe('14 +2')
    expect(cueStacksLabel([at(1, 'Main', '14'), at(2, 'Encore', '3')])).toBe('Main +1')
  })

  it('draws a loose cue by its name, with no number', () => {
    const face = padFaceOf({ kind: 'CUE', cue: { id: 1, name: 'Loose', entries: [] } })
    expect(face).toMatchObject({ name: 'Loose', cueNumber: null, stackName: 'No stack' })
  })
})

describe('the arm pad (pyro plan §4)', () => {
  it('is named by its function, and its frozen line is the tap’s verb', () => {
    const face = padFaceOf({ kind: 'DESK_FUNCTION', deskFunction: 'EFFECTS_ARM' })
    expect([face.kind, face.name, face.detail]).toEqual(['DESK_FUNCTION', 'Arm pyro', 'Arm'])
  })

  it('reads the loaded count disarmed, red with the countdown armed, and amber in Blind', () => {
    expect(armPadState(false, false, null, 3)).toEqual({ tone: 'idle', detail: '3 loaded' })
    expect(armPadState(true, false, 41, 3)).toEqual({ tone: 'armed', detail: '41 s · tap to disarm' })
    expect(armPadState(false, true, null, 3)).toEqual({ tone: 'blind', detail: 'Blind: rehearsing' })
    expect(armPadState(true, true, 12, 3)).toEqual({ tone: 'blind', detail: 'Blind: rehearsing · 12 s' })
  })
})
