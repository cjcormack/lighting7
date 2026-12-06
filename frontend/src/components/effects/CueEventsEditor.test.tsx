// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import type { CueEvent, CueTubeEvent } from '@/api/cuesApi'
import type { TriggerAttributeDescriptor } from '@/store/fixtures'

const trigger = (name: string, label: string, ch: number): TriggerAttributeDescriptor => ({
  type: 'trigger', name, displayName: `Tube ${label}`, category: 'trigger', label,
  channel: { universe: 0, channelNo: ch }, armChannel: { universe: 0, channelNo: 3 }, armName: 'master',
})

vi.mock('@/store/patches', () => ({
  useVisiblePatchListQuery: () => ({
    data: [
      { id: 7, key: 'adv1', displayName: 'ADV1 Twin Shot', fixtureTypeKey: 'equinox-twin-shot-mkii' },
      { id: 8, key: 'par', displayName: 'Par', fixtureTypeKey: 'generic-dimmer' },
    ],
  }),
}))
vi.mock('@/store/fixtures', async (orig) => ({
  ...(await orig<typeof import('@/store/fixtures')>()),
  useFixtureTypeListQuery: () => ({
    data: [
      { typeKey: 'equinox-twin-shot-mkii', attributes: [trigger('output1', 'A', 1), trigger('output2', 'B', 2)] },
      { typeKey: 'generic-dimmer', attributes: [] },
    ],
  }),
}))

import { CueEventsEditor, CueEventsReadout } from './CueEventsEditor'

const event = (over: Partial<CueTubeEvent>): CueEvent => ({
  uuid: 'u', all: false, patchId: 7, patchUuid: 'p', fixtureKey: 'adv1', fixtureName: 'ADV1 Twin Shot',
  trigger: 'output1', triggerLabel: 'A', offsetMs: 600, sortOrder: 0, ...over,
})

const allLoaded = (offsetMs = 0): CueEvent => ({
  uuid: 'a', all: true, patchId: null, patchUuid: null, fixtureKey: null, fixtureName: null,
  trigger: null, triggerLabel: null, offsetMs, sortOrder: 0,
})

/** Opens *Add event*, a menu: Radix opens on a key, not a click, under jsdom. */
function openAdd() {
  fireEvent.keyDown(screen.getByRole('button', { name: /Add event/ }), { key: 'Enter' })
}

beforeEach(() => {
  vi.useFakeTimers()
})
afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe('CueEventsEditor', () => {
  it('offers only fixtures with triggers, and adds the first free tube as a whole-list save', () => {
    const onSave = vi.fn(() => Promise.resolve())
    render(<CueEventsEditor projectId={1} events={[event({})]} idPrefix="t" onSave={onSave} />)
    openAdd()
    fireEvent.click(screen.getByRole('menuitem', { name: 'One tube' }))
    expect(onSave).toHaveBeenCalledWith([
      { patchId: 7, trigger: 'output1', offsetMs: 600 },
      { patchId: 7, trigger: 'output2', offsetMs: 600 },
    ])
  })

  it('offers all loaded tubes first, saves it naming no patch, and offers it no more once the cue has it', () => {
    const onSave = vi.fn(() => Promise.resolve())
    render(<CueEventsEditor projectId={1} events={[event({})]} idPrefix="t" onSave={onSave} />)
    openAdd()
    const items = screen.getAllByRole('menuitem')
    expect(items.map((i) => i.textContent)).toEqual(['All loaded tubes', 'One tube'])
    fireEvent.click(items[0])
    expect(onSave).toHaveBeenCalledWith([
      { patchId: null, offsetMs: 0 },
      { patchId: 7, trigger: 'output1', offsetMs: 600 },
    ])
    cleanup()

    render(<CueEventsEditor projectId={1} events={[allLoaded(250)]} idPrefix="t" onSave={onSave} />)
    expect(screen.getByText('All cannons · All loaded tubes')).toBeTruthy()
    openAdd()
    expect(screen.getByRole('menuitem', { name: 'All loaded tubes' }).getAttribute('aria-disabled')).toBe('true')
  })

  it('edits and removes the all loaded tubes row like any other', () => {
    const onSave = vi.fn(() => Promise.resolve())
    render(<CueEventsEditor projectId={1} events={[allLoaded(250), event({ sortOrder: 1 })]} idPrefix="t" onSave={onSave} />)
    const [offset] = screen.getAllByLabelText('Offset after GO (ms)')
    fireEvent.focus(offset)
    fireEvent.change(offset, { target: { value: '500' } })
    fireEvent.blur(offset)
    expect(onSave).toHaveBeenLastCalledWith([
      { patchId: null, offsetMs: 500 },
      { patchId: 7, trigger: 'output1', offsetMs: 600 },
    ])
    fireEvent.click(screen.getByRole('button', { name: 'Remove all loaded tubes' }))
    expect(onSave).toHaveBeenLastCalledWith([{ patchId: 7, trigger: 'output1', offsetMs: 600 }])
  })

  it('saves a typed offset once, on blur', () => {
    const onSave = vi.fn(() => Promise.resolve())
    render(<CueEventsEditor projectId={1} events={[event({})]} idPrefix="t" onSave={onSave} />)
    const offset = screen.getByLabelText('Offset after GO (ms)')
    fireEvent.focus(offset)
    fireEvent.change(offset, { target: { value: '750' } })
    fireEvent.blur(offset)
    expect(onSave).toHaveBeenCalledTimes(1)
    expect(onSave).toHaveBeenLastCalledWith([{ patchId: 7, trigger: 'output1', offsetMs: 750 }])
    act(() => {
      vi.advanceTimersByTime(2000)
    })
    expect(onSave).toHaveBeenCalledTimes(1)
  })

  it('keeps its own list over a refetch that lands while a save is in flight', () => {
    let release: () => void = () => {}
    const onSave = vi.fn(() => new Promise<void>((resolve) => { release = resolve }))
    const { rerender } = render(<CueEventsEditor projectId={1} events={[event({})]} idPrefix="t" onSave={onSave} />)
    fireEvent.click(screen.getByRole('button', { name: /Remove ADV1 Twin Shot/ }))
    expect(screen.queryByRole('button', { name: /Remove ADV1 Twin Shot/ })).toBeNull()
    rerender(<CueEventsEditor projectId={1} events={[event({ uuid: 'u2' })]} idPrefix="t" onSave={onSave} />)
    expect(screen.queryByRole('button', { name: /Remove ADV1 Twin Shot/ })).toBeNull()
    act(() => release())
  })

  it('shows a refusal and goes back to what the desk holds', async () => {
    const onSave = vi.fn(() => Promise.reject({ status: 400, data: { error: "events[0] ('ADV1 Twin Shot') fires A twice" } }))
    render(<CueEventsEditor projectId={1} events={[event({})]} idPrefix="t" onSave={onSave} />)
    fireEvent.click(screen.getByRole('button', { name: /Remove ADV1 Twin Shot/ }))
    await act(async () => {
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(screen.getByText(/fires A twice/)).toBeTruthy()
    expect(screen.getByRole('button', { name: /Remove ADV1 Twin Shot/ })).toBeTruthy()
  })

  it('reads a cannon per line with its tubes and offsets', () => {
    render(<CueEventsReadout events={[event({}), event({ uuid: 'v', trigger: 'output2', triggerLabel: 'B', offsetMs: 750, sortOrder: 1 })]} />)
    expect(screen.getByText('ADV1 Twin Shot')).toBeTruthy()
    expect(screen.getByText(/fire A · \+0\.6 s/)).toBeTruthy()
    expect(screen.getByText(/B · \+0\.75 s/)).toBeTruthy()
  })

  it('reads all loaded tubes on its own line, first', () => {
    render(<CueEventsReadout events={[event({ sortOrder: 1 }), allLoaded(1000)]} />)
    expect(screen.getByText('All cannons')).toBeTruthy()
    expect(screen.getByText(/fire all loaded tubes · \+1\.0 s/)).toBeTruthy()
    expect(screen.getByText('ADV1 Twin Shot')).toBeTruthy()
  })
})
