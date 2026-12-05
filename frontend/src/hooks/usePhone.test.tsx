// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { renderHook } from '@testing-library/react'
import { usePhone } from './usePhone'

/**
 * The phone rule, against the real query: a screen is described by its pointer
 * and size, and a small evaluator answers `matchMedia` for the three features the query uses, so the
 * test reads the string the browser will read rather than a copy of its logic.
 */

interface Screen {
  coarse: boolean
  width: number
  height: number
}

function matches(query: string, screen: Screen): boolean {
  return query.split(',').some((clause) =>
    clause
      .trim()
      .split(/\s+and\s+/)
      .every((feature) => {
        const [name, value] = feature.replace(/[()]/g, '').split(':').map((part) => part.trim())
        if (name === 'pointer') return (value === 'coarse') === screen.coarse
        if (name === 'max-width') return screen.width <= parseFloat(value)
        if (name === 'max-height') return screen.height <= parseFloat(value)
        throw new Error(`unexpected feature ${name}`)
      }),
  )
}

function onScreen(screen: Screen) {
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: matches(query, screen),
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  }))
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('usePhone', () => {
  it('is a phone held upright and on its side', () => {
    onScreen({ coarse: true, width: 375, height: 812 })
    expect(renderHook(() => usePhone()).result.current).toBe(true)
    onScreen({ coarse: true, width: 812, height: 375 })
    expect(renderHook(() => usePhone()).result.current).toBe(true)
  })

  it('is not an iPad, either way up', () => {
    onScreen({ coarse: true, width: 820, height: 1180 })
    expect(renderHook(() => usePhone()).result.current).toBe(false)
    onScreen({ coarse: true, width: 1180, height: 820 })
    expect(renderHook(() => usePhone()).result.current).toBe(false)
  })

  it('is not a narrow window on the desk’s monitor', () => {
    onScreen({ coarse: false, width: 375, height: 900 })
    expect(renderHook(() => usePhone()).result.current).toBe(false)
  })

  it('draws the line at 600', () => {
    onScreen({ coarse: true, width: 600, height: 960 })
    expect(renderHook(() => usePhone()).result.current).toBe(false)
    onScreen({ coarse: true, width: 599, height: 960 })
    expect(renderHook(() => usePhone()).result.current).toBe(true)
  })

  it('is false where nothing can say (no matchMedia)', () => {
    expect(renderHook(() => usePhone()).result.current).toBe(false)
  })
})
