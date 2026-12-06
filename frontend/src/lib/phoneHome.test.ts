import { describe, expect, it } from 'vitest'
import { controlFaceOf, controllersLineOf, outputLineOf, programmerLineOf, stacksFaceOf } from './phoneHome'

describe('Phone home’s lines', () => {
  it('counts the controllers that answer', () => {
    const reachable = { address: '10.0.0.1', state: 'REACHABLE' as const }
    const silent = { address: '10.0.0.2', state: 'UNREACHABLE' as const }
    expect(controllersLineOf(null)).toBeNull()
    expect(controllersLineOf({ polling: false, controllers: [reachable] })).toBe('Art-Net not polled')
    expect(controllersLineOf({ polling: true, controllers: [] })).toBe('No controllers')
    expect(controllersLineOf({ polling: true, controllers: [reachable] })).toBe('1 of 1 controller')
    expect(controllersLineOf({ polling: true, controllers: [reachable, silent, reachable, reachable] })).toBe(
      '3 of 4 controllers',
    )
  })

  it('reads the output as the page draws it', () => {
    const four = { polling: true, controllers: Array.from({ length: 4 }, (_, i) => ({ address: `a${i}`, state: 'REACHABLE' as const })) }
    expect(outputLineOf('sending', 100, four)).toBe('Sending · GM 100% · 4 of 4 controllers')
    expect(outputLineOf('held', 62.4, null)).toBe('Held by its venue · GM 62%')
    expect(outputLineOf('blackout', 0, null)).toBe('Blacked out · GM 0%')
  })

  it('says what the programmer holds', () => {
    expect(programmerLineOf(0, false)).toBe('Empty')
    expect(programmerLineOf(1, false)).toBe('1 value')
    expect(programmerLineOf(3, true)).toBe('3 values · Blind')
  })

  it('counts Show’s stacks only when read', () => {
    expect(stacksFaceOf(undefined)).toBeUndefined()
    expect(stacksFaceOf(8)).toBe('8 stacks')
  })

  it('counts Control’s fixtures and groups only once both are read', () => {
    expect(controlFaceOf(58, undefined)).toBeUndefined()
    expect(controlFaceOf(58, 24)).toBe('58 fixtures · 24 groups')
    expect(controlFaceOf(1, 1)).toBe('1 fixture · 1 group')
  })
})
