// @vitest-environment jsdom
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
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

const fog = sliderProp('fog', 'atmosphere', chan(1), { displayName: 'Fog' })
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
  const { unmount } = render(
    <ControlsCell value={value} resolutions={[WASH]} autoOpen keyboardSeed={null} onCommit={onCommit} onBeginEdit={() => {}} {...over} />,
  )
  return { onCommit, unmount }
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

  it('lists what any head has, naming the members that take a control not all do', async () => {
    const TIMER: NonNullable<CellResolution> = { kind: 'controls', attributes: [macro] }
    const { onCommit, unmount } = draw(
      { kind: 'controls', isUniform: true, controls: [{ attribute: fog }, { attribute: macro }] },
      { resolutions: [JETT, TIMER], takenBy: new Map([['fog', ['Jett']]]) },
    )
    const field = await screen.findByRole('spinbutton', { name: 'Fog percent' })
    expect(document.querySelector('[data-control="fog"] [data-control-takers]')).toHaveTextContent('Only Jett')
    expect(document.querySelector('[data-control="macro"] [data-control-takers]')).toBeNull()
    fireEvent.change(field, { target: { value: '50' } })
    fireEvent.keyDown(field, { key: 'Enter' })
    expect(onCommit).toHaveBeenLastCalledWith({ kind: 'control', attribute: 'fog', level: 128 })
    unmount()
  })

  describe('a typed character', () => {
    const both: ControlsValue = { kind: 'controls', isUniform: true, controls: [{ attribute: fog }, { attribute: macro }] }
    const batchOf = (...resolutions: NonNullable<CellResolution>[]) => ({ count: resolutions.length, skipped: 0, resolutions })
    const TIMER: NonNullable<CellResolution> = { kind: 'controls', attributes: [macro] }
    const LINE = /A typed value needs a control/

    it('lands in the one control every head has, and Enter closes the editor on it', async () => {
      const { onCommit } = draw(both, { resolutions: [JETT], batch: batchOf(JETT, JETT), keyboardSeed: '5' })
      const field = await screen.findByRole('spinbutton', { name: 'Fog percent' })
      expect(field).toHaveValue(5)
      expect(field).toHaveFocus()
      expect(screen.queryByText(LINE)).toBeNull()
      expect(onCommit).not.toHaveBeenCalled()
      fireEvent.change(field, { target: { value: '50' } })
      fireEvent.keyDown(field, { key: 'Enter' })
      expect(onCommit).toHaveBeenCalledTimes(1)
      expect(onCommit).toHaveBeenCalledWith({ kind: 'control', attribute: 'fog', level: 128 })
      await waitFor(() => expect(screen.queryByRole('spinbutton', { name: 'Fog percent' })).toBeNull())
    })

    it('lands in the control the batch shares, not the first this head lists', async () => {
      const strobeRate = sliderProp('rate', 'other', chan(9), { displayName: 'Rate' })
      const RATE_FIRST: NonNullable<CellResolution> = { kind: 'controls', attributes: [strobeRate, fog] }
      draw(both, { resolutions: [RATE_FIRST], batch: batchOf(RATE_FIRST, JETT), keyboardSeed: '7' })
      const field = await screen.findByRole('spinbutton', { name: 'Fog percent' })
      expect(field).toHaveValue(7)
      expect(field).toHaveFocus()
      expect(screen.getByRole('spinbutton', { name: 'Rate percent' })).not.toHaveValue(7)
    })

    it('starts a lone step control’s list, whose pick closes the editor', async () => {
      const { onCommit } = draw(both, { resolutions: [TIMER], batch: batchOf(TIMER, TIMER), keyboardSeed: 'a' })
      fireEvent.click(await screen.findByRole('option', { name: /Auto/ }))
      expect(onCommit).toHaveBeenCalledWith({ kind: 'control', attribute: 'macro', level: 100 })
      await waitFor(() => expect(document.querySelector('[data-control]')).toBeNull())
    })

    it('filters a two-option step control by the character, for Enter to take the match', async () => {
      const { onCommit } = draw(both, { resolutions: [TIMER], batch: batchOf(TIMER, TIMER), keyboardSeed: 'a' })
      const filter = await screen.findByRole('combobox', { name: 'Filter macro options' })
      expect(filter).toHaveValue('a')
      expect(filter).toHaveFocus()
      expect(screen.getAllByRole('option')).toHaveLength(1)
      fireEvent.keyDown(filter, { key: 'Enter' })
      expect(onCommit).toHaveBeenCalledWith({ kind: 'control', attribute: 'macro', level: 100 })
    })

    it('leaves the character unselected for the next key, and selects a value it did not seed', async () => {
      const select = vi.spyOn(HTMLInputElement.prototype, 'select')
      const { unmount } = draw(both, { resolutions: [JETT], batch: batchOf(JETT, JETT), keyboardSeed: '7' })
      expect(await screen.findByRole('spinbutton', { name: 'Fog percent' })).toHaveFocus()
      expect(select).not.toHaveBeenCalled()
      unmount()
      draw(both, { resolutions: [JETT], batch: batchOf(JETT, JETT), keyboardSeed: '' })
      expect(await screen.findByRole('spinbutton', { name: 'Fog percent' })).toHaveFocus()
      expect(select).toHaveBeenCalledTimes(1)
      select.mockRestore()
    })

    it('says it needs a control where the heads share several, and seeds none', async () => {
      draw(both, { batch: batchOf(WASH, WASH), keyboardSeed: '5' })
      expect(await screen.findByText(LINE)).toBeInTheDocument()
      expect(screen.getByRole('spinbutton', { name: 'Fog percent' })).not.toHaveValue(5)
    })

    it('says so where the heads share none', async () => {
      draw(both, { resolutions: [JETT], batch: batchOf(JETT, TIMER), keyboardSeed: '5' })
      expect(await screen.findByText('These heads share no control to type a value into')).toBeInTheDocument()
      expect(screen.getByRole('spinbutton', { name: 'Fog percent' })).not.toHaveValue(5)
    })
  })

  it('draws an em-dash where the scope holds nothing', () => {
    draw({ kind: 'controls', isUniform: true, controls: [{ attribute: fog }] }, { resolutions: [JETT], placeholder: true, autoOpen: false })
    expect(screen.getByTitle(UNSET_CELL_TITLE)).toHaveTextContent('—')
    expect(document.querySelector('[data-controls-summary]')).toBeNull()
  })
})
