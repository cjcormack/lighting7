// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { DESK_MAX_HOLD_MS, HOLD_TO_FIRE_MS, HoldToFireButton } from './HoldToFireButton'

beforeEach(() => {
  vi.useFakeTimers({
    toFake: ['requestAnimationFrame', 'cancelAnimationFrame', 'performance', 'setTimeout', 'clearTimeout'],
  })
})
afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

function setup(onFire: () => Promise<number | null> | void) {
  const onRelease = vi.fn()
  const view = render(<HoldToFireButton label="Hold to fire A" disabled={false} armed onFire={onFire} onRelease={onRelease} />)
  const button = screen.getByRole('button')
  const down = () => fireEvent.pointerDown(button, { pointerId: 1 })
  const up = () => fireEvent.pointerUp(button, { pointerId: 1 })
  const past = async () => {
    await act(async () => {
      vi.advanceTimersByTime(HOLD_TO_FIRE_MS + 50)
      await Promise.resolve()
    })
  }
  return { onRelease, button, down, up, past, view }
}

describe('HoldToFireButton', () => {
  it('keeps a held fire open until let go, then releases it', async () => {
    const t = setup(() => Promise.resolve(41))
    t.down()
    await t.past()
    expect(t.button.textContent).toContain('Firing — release to end')
    expect(t.onRelease).not.toHaveBeenCalled()
    t.up()
    expect(t.onRelease).toHaveBeenCalledWith(41)
    expect(t.button.textContent).toContain('Hold to fire A')
  })

  it('sends a release that came before the desk answered as soon as it does', async () => {
    let answer: (id: number) => void = () => {}
    const t = setup(() => new Promise<number>((resolve) => (answer = resolve)))
    t.down()
    await t.past()
    t.up()
    expect(t.onRelease).not.toHaveBeenCalled()
    await act(async () => {
      answer(7)
      await Promise.resolve()
    })
    expect(t.onRelease).toHaveBeenCalledTimes(1)
    expect(t.onRelease).toHaveBeenCalledWith(7)
  })

  it('releases nothing for a fire with no hold, or a press let go before it fired', async () => {
    const t = setup(() => Promise.resolve(null))
    t.down()
    await t.past()
    expect(t.button.textContent).toContain('Hold to fire A')
    t.up()
    t.down()
    t.up()
    expect(t.onRelease).not.toHaveBeenCalled()
  })

  it('releases a held fire when the button goes away mid-hold', async () => {
    const t = setup(() => Promise.resolve(3))
    t.down()
    await t.past()
    t.view.unmount()
    expect(t.onRelease).toHaveBeenCalledWith(3)
  })

  it('ignores a second press while one holds a fire, so the first is still released', async () => {
    let next = 41
    const onFire = vi.fn(() => Promise.resolve(next++))
    const t = setup(onFire)
    t.down()
    await t.past()
    fireEvent.pointerDown(t.button, { pointerId: 2 })
    await t.past()
    expect(onFire).toHaveBeenCalledTimes(1)
    t.up()
    expect(t.onRelease).toHaveBeenCalledTimes(1)
    expect(t.onRelease).toHaveBeenCalledWith(41)
  })

  it('stops reading as firing once the desk has capped the fire, and still releases on let go', async () => {
    const t = setup(() => Promise.resolve(5))
    t.down()
    await t.past()
    expect(t.button.textContent).toContain('Firing — release to end')
    act(() => {
      vi.advanceTimersByTime(DESK_MAX_HOLD_MS)
    })
    expect(t.button.textContent).toContain('Hold to fire A')
    t.up()
    expect(t.onRelease).toHaveBeenCalledWith(5)
  })

  it('releases a keyboard-held fire when the button loses focus', async () => {
    const t = setup(() => Promise.resolve(9))
    fireEvent.keyDown(t.button, { key: ' ' })
    await t.past()
    fireEvent.blur(t.button)
    expect(t.onRelease).toHaveBeenCalledWith(9)
  })
})
