import { describe, expect, it } from 'vitest'
import {
  MAX_PAGE_CANVAS_PIXELS,
  ZOOM_STEPS,
  pageDevicePixelRatio,
  parseZoom,
  promptBookViewOptions,
  zoomFactor,
  zoomForKey,
  zoomIn,
  zoomLabel,
  zoomNearest,
  zoomOut,
} from './zoom'

describe('the prompt book zoom (hall-notes D14)', () => {
  it('runs from 50% to 300%, Fit between 90% and 110%', () => {
    expect(ZOOM_STEPS[0]).toBe(50)
    expect(ZOOM_STEPS.at(-1)).toBe(300)
    expect(ZOOM_STEPS).not.toContain(100)
    expect(zoomIn('fit')).toBe(110)
    expect(zoomOut('fit')).toBe(90)
    expect(zoomIn(90)).toBe(110)
    expect(zoomOut(110)).toBe(90)
  })

  it('reads ⌘+ (or ⌘=), ⌘− and ⌘0, and nothing else', () => {
    expect(zoomForKey('=', 'fit')).toBe(110)
    expect(zoomForKey('+', 110)).toBe(125)
    expect(zoomForKey('-', 'fit')).toBe(90)
    expect(zoomForKey('_', 90)).toBe(80)
    expect(zoomForKey('0', 200)).toBe('fit')
    expect(zoomForKey('f', 200)).toBeNull()
  })

  it('stops at either end', () => {
    expect(zoomIn(300)).toBe(300)
    expect(zoomOut(50)).toBe(50)
  })

  it('scales the fit width, and labels itself', () => {
    expect(zoomFactor('fit')).toBe(1)
    expect(zoomFactor(250)).toBe(2.5)
    expect(zoomLabel('fit')).toBe('Fit')
    expect(zoomLabel(150)).toBe('150%')
  })

  it('narrows what storage or another window sends', () => {
    expect(parseZoom('fit')).toBe('fit')
    expect(parseZoom(150)).toBe(150)
    expect(parseZoom('150')).toBe(150)
    expect(parseZoom(100)).toBeNull()
    expect(parseZoom('120')).toBeNull()
    expect(parseZoom('')).toBeNull()
    expect(parseZoom(null)).toBeNull()
    expect(promptBookViewOptions(200)).toEqual({ zoom: '200' })
    expect(parseZoom(promptBookViewOptions('fit').zoom)).toBe('fit')
  })

  it('snaps a pinch to the nearest step, or to Fit', () => {
    expect(zoomNearest(102)).toBe('fit')
    expect(zoomNearest(140)).toBe(150)
    expect(zoomNearest(20)).toBe(50)
    expect(zoomNearest(900)).toBe(300)
  })

  it('caps a page’s canvas pixels by drawing it at a lower density', () => {
    expect(pageDevicePixelRatio(900, 1270, 2)).toBe(2)
    const dpr = pageDevicePixelRatio(3000, 4240, 2)
    expect(dpr).toBeLessThan(2)
    expect(3000 * dpr * 4240 * dpr).toBeCloseTo(MAX_PAGE_CANVAS_PIXELS, -2)
    expect(pageDevicePixelRatio(0, 0, 2)).toBe(2)
  })
})
