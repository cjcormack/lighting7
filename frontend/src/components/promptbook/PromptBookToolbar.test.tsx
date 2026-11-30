// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen } from '@testing-library/react'
import { PromptBookToolbar } from './PromptBookToolbar'
import { getPromptBookZoom, resetPromptBookZoomStore, setPromptBookZoom } from '@/lib/promptBook/zoom'

const base = {
  scriptFileName: 'script.pdf',
  canUndo: false,
  onUndo: () => {},
  coverPages: 0,
  pageCount: 10,
  onCoverPagesChange: () => {},
  activeLabel: null,
  onJumpToLive: () => {},
  warningCount: 0,
  onToggleWarnings: () => {},
}

/**
 * This bar used to own the lock chrome: the toggle, the pulsing EDITING badge and an amber wash for
 * "you unlocked a running show". All of it moved in session 2b — the control and badge into
 * `ShowLockControl`, the wash into `ShowHeader`'s `unlockedWarning` — so the signal sits in the same
 * place on Show as on the Prompt Book instead of in this page's own chrome. What is left here is the
 * document chrome, plus the affordances the bar genuinely owns.
 */
describe('PromptBookToolbar', () => {
  it('draws no lock control, in any state', () => {
    render(<PromptBookToolbar {...base} locked />)
    expect(screen.queryByRole('button', { name: /lock/i })).toBeNull()

    render(<PromptBookToolbar {...base} locked={false} />)
    expect(screen.queryByRole('button', { name: /lock/i })).toBeNull()
  })

  it('washes amber when told the show is unlocked, and not on its own account', () => {
    // The flag comes from the page, not from `locked`: a *stopped* show is unlocked too and
    // warrants no warning. Every bar in the band takes the same flag, or the result is a stripe of
    // amber, a stripe of standard, a stripe of amber.
    const unlockedStopped = render(<PromptBookToolbar {...base} locked={false} />)
    expect(unlockedStopped.container.firstElementChild!.className).not.toContain('amber')
    unlockedStopped.unmount()

    const running = render(<PromptBookToolbar {...base} locked={false} unlockedWarning />)
    expect(running.container.firstElementChild!.className).toContain('bg-amber-400/15')
  })

  it('offers the cover-page control only while unlocked', () => {
    // One of the affordances this bar does own — it shifts every cue's page label, so it is an edit.
    const { unmount } = render(<PromptBookToolbar {...base} locked />)
    expect(screen.queryByLabelText('More front-matter pages')).toBeNull()
    unmount()

    render(<PromptBookToolbar {...base} locked={false} />)
    expect(screen.getByLabelText('More front-matter pages')).toBeTruthy()
  })

  it('offers Undo only while unlocked and there is something to undo', () => {
    const { unmount } = render(<PromptBookToolbar {...base} locked canUndo />)
    expect(screen.queryByText(/Undo/)).toBeNull()
    unmount()

    render(<PromptBookToolbar {...base} locked={false} canUndo />)
    expect(screen.getByText(/Undo/)).toBeTruthy()
  })

  it('in drawer mode, the Cues toggle carries no scenery dot (D11)', () => {
    render(<PromptBookToolbar {...base} locked onOpenCues={() => {}} />)
    expect(screen.getByRole('button', { name: /Cues/ }).querySelector('[data-on-go-dot]')).toBeNull()
  })

  it('names the page Back returns to, and never offers it without one', () => {
    const onBack = vi.fn()
    const { unmount } = render(<PromptBookToolbar {...base} locked backLabel="p.12" onBack={onBack} />)
    fireEvent.click(screen.getByRole('button', { name: 'Back to p.12' }))
    expect(onBack).toHaveBeenCalled()
    unmount()
    render(<PromptBookToolbar {...base} locked backLabel={null} onBack={onBack} />)
    expect(document.querySelector('[data-back-chip]')).toBeNull()
  })
})

describe('PromptBookToolbar · zoom (hall-notes D14)', () => {
  beforeEach(() => {
    window.sessionStorage.clear()
    resetPromptBookZoomStore()
  })

  it('reads Fit, steps out and in, and goes back to Fit from the percentage', () => {
    render(<PromptBookToolbar {...base} locked />)
    const level = () => screen.getByRole('button', { name: /^Zoom:/ })
    expect(level()).toHaveTextContent('Fit')
    expect(level()).toBeDisabled()

    fireEvent.click(screen.getByRole('button', { name: 'Zoom in' }))
    expect(getPromptBookZoom()).toBe(110)
    expect(level()).toHaveTextContent('110%')
    // Fit sits between 90% and 110%, so one step out from 110% passes it.
    fireEvent.click(screen.getByRole('button', { name: 'Zoom out' }))
    expect(level()).toHaveTextContent('90%')

    fireEvent.click(level())
    expect(getPromptBookZoom()).toBe('fit')
  })

  it('disables the step past either end', () => {
    render(<PromptBookToolbar {...base} locked />)
    act(() => setPromptBookZoom(300))
    expect(screen.getByRole('button', { name: 'Zoom in' })).toBeDisabled()
    act(() => setPromptBookZoom(50))
    expect(screen.getByRole('button', { name: 'Zoom out' })).toBeDisabled()
  })

  it('draws no zoom without a script', () => {
    render(<PromptBookToolbar {...base} scriptFileName={null} locked />)
    expect(screen.queryByRole('group', { name: 'Zoom' })).toBeNull()
  })
})
