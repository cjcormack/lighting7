// @vitest-environment jsdom
import { fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { CellResolution } from '../columns'
import type { CellValue } from '../useRowValues'
import { chan, settingProp, sliderProp } from '@/test/fixtureFactories'
import { ControlsCell, controlsSummary } from './ControlsCell'
import { UNSET_CELL_TITLE } from '../../editor/UnsetCellMark'

beforeEach(() => {
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      disconnect() {}
      unobserve() {}
    },
  )
})
afterEach(() => vi.unstubAllGlobals())

const fog = sliderProp('fog', 'other', chan(1), { displayName: 'Fog' })
const macro = settingProp('macro', 'led_macro', chan(2), [
  { name: 'off', level: 0, displayName: 'Off' },
  { name: 'auto', level: 100, displayName: 'Auto' },
])
const JETT: NonNullable<CellResolution> = { kind: 'controls', attributes: [fog] }
const WASH: NonNullable<CellResolution> = { kind: 'controls', attributes: [fog, macro] }

type ControlsValue = Extract<CellValue, { kind: 'controls' }>
const held = (min: number, max = min, isUniform = min === max) => ({ min, max, isUniform })

describe('controlsSummary', () => {
  it('reads the one control set by name and value', () => {
    expect(controlsSummary({ kind: 'controls', isUniform: true, controls: [{ attribute: fog, level: held(255) }, { attribute: macro }] }).text).toBe('Fog 100%')
    expect(
      controlsSummary({
        kind: 'controls',
        isUniform: true,
        controls: [{ attribute: fog }, { attribute: macro, level: { ...held(100), option: macro.options[1] } }],
      }).text,
    ).toBe('macro Auto')
  })

  it('counts several set, and says what each is on its hover', () => {
    const summary = controlsSummary({
      kind: 'controls',
      isUniform: false,
      controls: [{ attribute: fog, level: held(0, 255, false) }, { attribute: macro, level: { ...held(100), option: macro.options[1] } }],
    })
    expect(summary.text).toBe('2 set')
    expect(summary.title).toBe('Fog 0–100% · macro Auto')
  })

  it('reads a lone control at 0 where none is set, and says none set otherwise', () => {
    expect(controlsSummary({ kind: 'controls', isUniform: true, controls: [{ attribute: fog }] })).toMatchObject({ text: 'Fog 0%', muted: true })
    expect(controlsSummary({ kind: 'controls', isUniform: true, controls: [{ attribute: fog }, { attribute: macro }] }).text).toBe('None set')
  })
})

function draw(value: ControlsValue, over: Partial<React.ComponentProps<typeof ControlsCell>> = {}) {
  const onCommit = vi.fn()
  render(
    <ControlsCell value={value} resolutions={[WASH]} autoOpen keyboardSeed={null} onCommit={onCommit} onBeginEdit={() => {}} {...over} />,
  )
  return { onCommit }
}

describe('ControlsCell', () => {
  it('lists every control and commits a typed level as that control alone', async () => {
    const { onCommit } = draw({ kind: 'controls', isUniform: true, controls: [{ attribute: fog }, { attribute: macro }] })
    const field = await screen.findByRole('spinbutton', { name: 'Fog percent' })
    fireEvent.change(field, { target: { value: '50' } })
    fireEvent.keyDown(field, { key: 'Enter' })
    expect(onCommit).toHaveBeenLastCalledWith({ kind: 'control', attribute: 'fog', level: 128 })
    expect(document.querySelector('[data-control="macro"]')).not.toBeNull()
  })

  it('commits a step picked from a setting control', async () => {
    const { onCommit } = draw({ kind: 'controls', isUniform: true, controls: [{ attribute: fog }, { attribute: macro }] })
    const row = await screen.findByText('macro', { selector: '[data-control="macro"] > div' })
    fireEvent.click(within(row.parentElement!).getByRole('button'))
    fireEvent.click(await screen.findByRole('option', { name: /Auto/ }))
    expect(onCommit).toHaveBeenLastCalledWith({ kind: 'control', attribute: 'macro', level: 100 })
  })

  it('opens at the scope\'s value where it holds one', async () => {
    draw({ kind: 'controls', isUniform: true, controls: [{ attribute: fog, level: held(255) }] }, { resolutions: [JETT] })
    expect(await screen.findByRole('spinbutton', { name: 'Fog percent' })).toHaveValue(100)
  })

  it('says a typed character needs a control to land in', async () => {
    draw({ kind: 'controls', isUniform: true, controls: [{ attribute: fog }] }, { resolutions: [JETT], keyboardSeed: '5' })
    expect(await screen.findByText(/A typed value needs a control/)).toBeInTheDocument()
  })

  it('draws an em-dash where the scope holds nothing', () => {
    draw({ kind: 'controls', isUniform: true, controls: [{ attribute: fog }] }, { resolutions: [JETT], placeholder: true, autoOpen: false })
    expect(screen.getByTitle(UNSET_CELL_TITLE)).toHaveTextContent('—')
    expect(document.querySelector('[data-controls-summary]')).toBeNull()
  })
})
