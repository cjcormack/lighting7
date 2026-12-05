import { describe, expect, it } from 'vitest'
import type { RiggingDto } from '@/api/riggingApi'
import { parseCheckState, NO_CHECK } from '@/api/checkWsApi'
import { barStartOf } from './checkCard'

const bar = (extra: Partial<RiggingDto>): RiggingDto =>
  ({ id: 1, uuid: 'r', name: 'LX1', kind: 'BAR', positionX: 0, positionY: 0, positionZ: 6, yawDeg: null, pitchDeg: null, rollDeg: null, ...extra }) as RiggingDto

describe('barStartOf', () => {
  it('reads a bar across the stage from stage left, whichever way it was turned', () => {
    expect(barStartOf(bar({}))).toBe('from SL')
    expect(barStartOf(bar({ yawDeg: 180 }))).toBe('from SL')
  })

  it('reads a bar running up and down stage from downstage', () => {
    expect(barStartOf(bar({ yawDeg: 90 }))).toBe('from downstage')
    expect(barStartOf(bar({ yawDeg: -90 }))).toBe('from downstage')
  })

  it('reads a bar standing on end from the bottom, whichever way it was rolled', () => {
    expect(barStartOf(bar({ rollDeg: 90 }))).toBe('from the bottom')
    expect(barStartOf(bar({ rollDeg: -90 }))).toBe('from the bottom')
  })
})

describe('parseCheckState', () => {
  it('reads the desk’s defaults for the fields its Json drops', () => {
    expect(parseCheckState({ projectId: 3 })).toEqual({ ...NO_CHECK, projectId: 3 })
    expect(parseCheckState({ active: true, reasons: ['BLIND', 'LATER'], level: 10 }).reasons).toEqual(['BLIND'])
  })
})
