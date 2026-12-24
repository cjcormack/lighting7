import { describe, expect, it, vi } from 'vitest'
import { sendOutcome } from './sendOutcome'

const signal = () => new AbortController().signal
const failing = (error: unknown) => ({ unwrap: () => Promise.reject(error) })

describe('sendOutcome', () => {
  it("answers the desk's answer", async () => {
    expect(await sendOutcome({ unwrap: () => Promise.resolve(7) }, signal())).toEqual({ kind: 'saved', answer: 7 })
  })

  it("answers the desk's refusal in its words", async () => {
    expect(await sendOutcome(failing({ status: 400, data: { error: 'No such cue' } }), signal())).toEqual({ kind: 'refused', reason: 'No such cue' })
    expect(await sendOutcome(failing({ status: 500, data: { error: 'Failed' } }), signal())).toEqual({ kind: 'refused', reason: 'Failed' })
  })

  it.each([{ status: 'FETCH_ERROR' }, { status: 'TIMEOUT_ERROR' }, { status: 'PARSING_ERROR', originalStatus: 200 }, { status: 401 }, { status: 503 }, { name: 'AbortError' }])(
    'reads %o as no answer',
    async (error) => {
      expect(await sendOutcome(failing(error), signal())).toEqual({ kind: 'silent' })
    },
  )

  it('stops the request when the queue gives up on it', () => {
    const abort = vi.fn()
    const giveUp = new AbortController()
    void sendOutcome({ unwrap: () => new Promise(() => {}), abort }, giveUp.signal)
    giveUp.abort()
    expect(abort).toHaveBeenCalledTimes(1)
  })

  it('stops at once a request made after the queue gave up', () => {
    const abort = vi.fn()
    void sendOutcome({ unwrap: () => new Promise(() => {}), abort }, AbortSignal.abort())
    expect(abort).toHaveBeenCalledTimes(1)
  })
})
