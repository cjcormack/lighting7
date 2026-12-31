// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { LookImpactCue, PutIntoLookRequest, PutIntoLookResponse, PutIntoLookValue } from '@/api/looksApi'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())
vi.mock('@/store/stageElements', () => ({}))

import { impactSummary, keptReason } from './LookImpactLines'
import { PutIntoLookDialog, putNote } from './PutIntoLookDialog'

const cue = (cueId: number, over: Partial<LookImpactCue> = {}): LookImpactCue => ({
  cueId, cueName: `Cue ${cueId}`, cueNumber: String(cueId), running: false, values: 1, keptByOwn: false, keptByLayers: [], ...over,
})
const VALUES: PutIntoLookValue[] = [
  { targetType: 'fixture', targetKey: 'par-1', attribute: 'dimmer' },
  { targetType: 'fixture', targetKey: 'par-1', attribute: 'rgbColour' },
]
const plan = (over: Partial<PutIntoLookResponse> = {}): PutIntoLookResponse => ({
  applied: false,
  token: 't1',
  stale: false,
  looks: [{ lookId: 4, lookName: 'Whole Stage', values: 2, changed: [cue(5), cue(6, { running: true })], kept: [] }],
  unset: null,
  refusals: [],
  ...over,
})

function open(...answers: PutIntoLookResponse[]) {
  const send = vi.fn((_: PutIntoLookRequest) => Promise.resolve(answers.shift()!))
  const onClose = vi.fn()
  render(<PutIntoLookDialog values={VALUES} send={send} onClose={onClose} />)
  return { send, onClose }
}
const button = (name: string | RegExp) => screen.getByRole('button', { name })

afterEach(cleanup)

describe('PutIntoLookDialog', () => {
  it('says what it would do first, and does it with that plan’s token', async () => {
    const { send, onClose } = open(plan(), plan({ applied: true, token: null }))
    expect(button(/Put into/)).toBeDisabled()
    expect(await screen.findByText('Put into Whole Stage?')).toBeTruthy()
    expect(screen.getByText('2 other cues change, 1 of them running now.')).toBeTruthy()
    expect(send.mock.calls).toEqual([[{ values: VALUES }]])
    fireEvent.click(button('Put into the Look'))
    await vi.waitFor(() => expect(onClose).toHaveBeenCalled())
    expect(send).toHaveBeenLastCalledWith({ values: VALUES, addToLookId: undefined, token: 't1' })
  })

  it('lists several Looks each with its own count', async () => {
    open(plan({
      looks: [
        { lookId: 4, lookName: 'Whole Stage', values: 1, changed: [cue(5)], kept: [cue(7, { keptByOwn: true })] },
        { lookId: 8, lookName: 'Special', values: 1, changed: [], kept: [] },
      ],
    }))
    expect(await screen.findByRole('button', { name: 'Put into 2 Looks' })).toBeEnabled()
    const part = (id: number) => within(document.querySelector<HTMLElement>(`[data-put-look="${id}"]`)!)
    expect(part(4).getByText('takes 1 value')).toBeTruthy()
    expect(part(4).getByText('1 other cue changes. 1 keeps what it has.')).toBeTruthy()
    expect(part(8).getByText('No other cue changes.')).toBeTruthy()
  })

  it('asks which Look takes a value none sets, and plans again with the one chosen', async () => {
    const candidates = [{ lookId: 8, lookName: 'Special' }, { lookId: 4, lookName: 'Whole Stage' }]
    const { send } = open(
      plan({ token: null, looks: [], unset: { values: 2, candidates, chosenLookId: null } }),
      plan({ token: 't2', unset: { values: 2, candidates, chosenLookId: 4 } }),
      plan({ applied: true }),
    )
    fireEvent.click(await screen.findByRole('radio', { name: 'Whole Stage' }))
    expect(send).toHaveBeenLastCalledWith({ values: VALUES, addToLookId: 4 })
    await vi.waitFor(() => expect(button('Put into the Look')).toBeEnabled())
    fireEvent.click(button('Put into the Look'))
    expect(send).toHaveBeenLastCalledWith({ values: VALUES, addToLookId: 4, token: 't2' })
  })

  it('says why it is refused, and offers nothing to press', async () => {
    open(plan({ token: null, looks: [], refusals: [{ code: 'UNDER_LAYER', message: 'Special is above Whole Stage there.' }] }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Special is above Whole Stage there.')
    expect(screen.queryByRole('button', { name: /Put into/ })).toBeNull()
  })

  it('keeps the choice of Look beside a refusal of the one chosen', async () => {
    const candidates = [{ lookId: 8, lookName: 'Special' }, { lookId: 4, lookName: 'Whole Stage' }]
    const { send } = open(
      plan({ token: null, looks: [], unset: { values: 2, candidates, chosenLookId: null } }),
      plan({
        token: null, looks: [], unset: { values: 2, candidates, chosenLookId: 8 },
        refusals: [{ code: 'UNDER_LAYER', message: 'Whole Stage is above Special there.' }],
      }),
      plan({ token: 't2', unset: { values: 2, candidates, chosenLookId: 4 } }),
    )
    fireEvent.click(await screen.findByRole('radio', { name: 'Special' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Whole Stage is above Special there.')
    fireEvent.click(screen.getByRole('radio', { name: 'Whole Stage' }))
    expect(send).toHaveBeenLastCalledWith({ values: VALUES, addToLookId: 4 })
    await vi.waitFor(() => expect(button('Put into the Look')).toBeEnabled())
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('stays open on a plan overtaken since, showing it afresh', async () => {
    const { send, onClose } = open(plan(), plan({ stale: true, token: 't2' }), plan({ applied: true }))
    await screen.findByText('Put into Whole Stage?')
    fireEvent.click(button('Put into the Look'))
    expect(await screen.findByRole('status')).toHaveTextContent('Something has changed since')
    expect(onClose).not.toHaveBeenCalled()
    fireEvent.click(button('Put into the Look'))
    await vi.waitFor(() => expect(onClose).toHaveBeenCalled())
    expect(send).toHaveBeenLastCalledWith(expect.objectContaining({ token: 't2' }))
  })
})

describe('what a write to a Look says', () => {
  it.each([
    [{ changed: [], kept: [] }, 'No other cue changes.'],
    [{ changed: [cue(1, { running: true })], kept: [] }, '1 other cue changes, and it is running now.'],
    [{ changed: [cue(1), cue(2)], kept: [cue(3), cue(4)] }, '2 other cues change. 2 keep what they have.'],
  ])('%#', (impact, words) => {
    expect(impactSummary(impact)).toBe(words)
  })

  it('says cues where none was left out of the count', () => {
    expect(impactSummary({ changed: [cue(1), cue(2)], kept: [] }, true)).toBe('2 cues change.')
    expect(impactSummary({ changed: [], kept: [] }, true)).toBe('No cue changes.')
  })

  it('names what a cue keeps its value by', () => {
    expect(keptReason(cue(1, { keptByOwn: true, keptByLayers: ['Special'] }))).toBe('its own values · Special is above')
    expect(keptReason(cue(1, { keptByLayers: ['Special', 'Haze'] }))).toBe('Special, Haze are above')
  })

  it('names the Looks a put landed in', () => {
    expect(putNote(plan())).toBe('2 values put into Whole Stage')
  })
})
