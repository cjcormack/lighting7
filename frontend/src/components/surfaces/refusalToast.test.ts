import { beforeEach, describe, expect, it, vi } from 'vitest'

const toasts = vi.hoisted(() => ({ error: vi.fn() }))
vi.mock('sonner', () => ({ toast: toasts }))

import { toastRefusal } from './refusalToast'

beforeEach(() => toasts.error.mockClear())

describe('toastRefusal', () => {
  it.each([
    ['a 4xx with the desk\'s reason', { status: 400, data: { error: ' Nope ', code: 'X' } }, 'Nope'],
    ['a 5xx', { status: 500, data: { error: 'Database error: [SQLITE_BUSY]' } }, 'fallback'],
    ['a 4xx with no reason', { status: 404, data: {} }, 'fallback'],
    ['a 4xx with a blank reason', { status: 400, data: { error: '  ' } }, 'fallback'],
    ['a 4xx with a plain-text body', { status: 400, data: 'Nope' }, 'fallback'],
    ['a network failure', { status: 'FETCH_ERROR', error: 'TypeError' }, 'fallback'],
    ['a serialized error', { name: 'Error', message: 'boom' }, 'fallback'],
    ['a reason that starts "Request failed"', { status: 409, data: { error: 'Request failed validation' } }, 'Request failed validation'],
    ['nothing', undefined, 'fallback'],
  ])('toasts %s', (_name, error, shown) => {
    toastRefusal(error, 'fallback')
    expect(toasts.error).toHaveBeenCalledWith(shown)
  })
})
