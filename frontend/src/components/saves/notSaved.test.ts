import { beforeEach, describe, expect, it, vi } from 'vitest'

const error = vi.hoisted(() => vi.fn())
vi.mock('sonner', () => ({ toast: { error } }))

import { resetNotSaved, sayNotSaved } from './notSaved'

const last = () => error.mock.lastCall as [string, { id: string; description?: string; duration: number; onAutoClose: () => void }]

beforeEach(() => {
  error.mockClear()
  resetNotSaved()
})

describe('the toast of what was not saved', () => {
  it('names one change and says why', () => {
    sayNotSaved('Q5 · notes', 'Cue not found')
    expect(last()).toEqual(['Not saved: Q5 · notes. Cue not found.', expect.objectContaining({ description: undefined })])
  })

  it('lists every change refused while it is up, one saved as it was typed once, and stays longer to be read', () => {
    sayNotSaved('Q5 · notes', 'Cue not found')
    const [, one] = last()
    sayNotSaved('Q5 · notes', 'Cue not found')
    sayNotSaved('Lavender on Hex 1 in Q2.', 'Its cue is no longer in this stack')
    const [title, several] = last()
    expect(title).toBe('3 changes not saved')
    expect(several.description).toBe('Q5 · notes. Cue not found. (2 times)\nLavender on Hex 1 in Q2. Its cue is no longer in this stack.')
    expect(several.id).toBe(one.id)
    expect(several.duration).toBeGreaterThan(one.duration)
  })

  it('starts again once it has closed', () => {
    sayNotSaved('Q5 · notes', 'Cue not found')
    const [, first] = last()
    first.onAutoClose()
    sayNotSaved('Q6 · fade', 'Cue not found')
    const [title, second] = last()
    expect(title).toBe('Not saved: Q6 · fade. Cue not found.')
    expect(second.id).not.toBe(first.id)
  })
})
