// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router'

/** Open in FX editor under the stay-put rule (timeline-rig plan D1, D2). */

let elsewhere: { id: string; name: string; view: string } | null = null
const viewOptions = vi.fn()
vi.mock('@/store/windows', () => ({
  programmerElsewhereNow: () => elsewhere,
  setWindowViewOptions: (...args: unknown[]) => viewOptions(...args),
}))
const replaceTargets = vi.fn()
vi.mock('@/store/selection', () => ({ replaceDeskSelectionTargets: (t: unknown) => replaceTargets(t) }))
const toastPlain = vi.fn()
vi.mock('sonner', () => ({ toast: (m: string, o?: unknown) => toastPlain(m, o) }))

import { useOpenInFxEditor } from './openInFxEditor'
import { getPickedFx } from '@/lib/fxEditorView'

function Probe() {
  const open = useOpenInFxEditor()
  const { pathname, search } = useLocation()
  return (
    <>
      <span data-testid="where">{pathname + search}</span>
      <button onClick={() => open(1, 42, [{ type: 'group', key: 'Wash' }])}>open</button>
    </>
  )
}

function draw() {
  render(
    <MemoryRouter initialEntries={['/projects/1/busk']}>
      <Probe />
    </MemoryRouter>,
  )
  fireEvent.click(screen.getByRole('button', { name: 'open' }))
}

afterEach(() => {
  cleanup()
  vi.clearAllMocks()
  elsewhere = null
})

describe('useOpenInFxEditor', () => {
  it('navigates to the FX tab with no programmer open elsewhere', () => {
    draw()
    expect(screen.getByTestId('where').textContent).toBe('/projects/1/programmer?table=fx')
    expect(getPickedFx()).toBe(42)
    expect(viewOptions).not.toHaveBeenCalled()
    expect(replaceTargets).not.toHaveBeenCalled()
    expect(toastPlain).not.toHaveBeenCalled()
  })

  it('with one, stays, selects the heads, turns that window to its FX table on the FX and names it, Open here navigating', () => {
    elsewhere = { id: 'row-2', name: 'Screen 2', view: '/projects/1/programmer' }
    draw()
    expect(screen.getByTestId('where').textContent).toBe('/projects/1/busk')
    expect(replaceTargets).toHaveBeenCalledWith([{ type: 'group', key: 'Wash' }])
    expect(viewOptions).toHaveBeenCalledWith('row-2', '/projects/1/programmer', {
      table: 'fx',
      fxView: 'selection',
      fxPicked: '42',
    })
    expect(toastPlain.mock.calls[0][0]).toBe('FX editor open on Screen 2')
    const options = toastPlain.mock.calls[0][1] as { action: { label: string; onClick: () => void } }
    expect(options.action.label).toBe('Open here')
    act(() => options.action.onClick())
    expect(screen.getByTestId('where').textContent).toBe('/projects/1/programmer?table=fx')
  })
})
