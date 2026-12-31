import { describe, expect, it } from 'vitest'
import { crossHex, pathGradient } from './colourPath'

// The same colours as the desk's ColourPathsTest.
describe('crossHex', () => {
  it('goes from blue to amber straight, round through red, or the other way through green', () => {
    expect(crossHex('#0000ff', '#ff8000', 0.5, 'STRAIGHT').toLowerCase()).toBe('#7f407f')
    expect(crossHex('#0000ff', '#ff8000', 0.5, 'SHORT').toLowerCase()).toBe('#ff00bf')
    expect(crossHex('#0000ff', '#ff8000', 0.5, 'LONG').toLowerCase()).toBe('#00ff40')
  })

  it('gives a black or white end the other’s hue', () => {
    for (const path of ['SHORT', 'LONG'] as const) {
      expect(crossHex('#000000', '#0000ff', 0.5, path).toLowerCase()).toBe('#000080')
      expect(crossHex('#ffffff', '#0000ff', 0.5, path).toLowerCase()).toBe('#8080ff')
    }
  })
})

it('draws a path from one end to the other', () => {
  const gradient = pathGradient('#0000ff', '#ff8000', 'SHORT')
  expect(gradient.startsWith('linear-gradient(to right, #0000ff, ')).toBe(true)
  expect(gradient.endsWith(', #ff8000)')).toBe(true)
})
