// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import type { ConflictDto, ConflictsResponse } from '@/store/cloudSync'

function conflict(recordUuid: string, over: Partial<ConflictDto> = {}): ConflictDto {
  return {
    tableName: 'cueStacks',
    recordUuid,
    conflictKind: 'EDIT_EDIT',
    resolution: null,
    localJson: '{"name":"Mine"}',
    remoteJson: '{"name":"Theirs"}',
    baseJson: '{"name":"Base"}',
    ...over,
  }
}

function session(...conflicts: ConflictDto[]): ConflictsResponse {
  return { activeSession: true, sessionId: 1, state: 'CONFLICTS_PENDING', conflicts }
}

let data: ConflictsResponse
const applyCalls = vi.fn()
let applyAnswer: () => Promise<unknown> = () => Promise.resolve({ outcome: 'MERGED', message: 'Merged.' })
vi.mock('@/store/cloudSync', () => ({
  useCloudSyncConflictsQuery: () => ({ data, isLoading: false }),
  useCloudSyncResolveMutation: () => [vi.fn()],
  useCloudSyncApplyMutation: () => [
    (arg: unknown) => {
      applyCalls(arg)
      return { unwrap: applyAnswer }
    },
    { isLoading: false },
  ],
  useCloudSyncAbortMutation: () => [vi.fn(), { isLoading: false }],
}))
let dialogApply: ((expect: string) => Promise<unknown>) | undefined
vi.mock('./WaitingChanges', () => ({
  useWaitingCount: () => undefined,
  WaitingChangesDialog: ({ open, onApply }: { open: boolean; onApply: (expect: string) => Promise<unknown> }) => {
    dialogApply = onApply
    return open ? <div>confirm what comes in</div> : null
  },
}))
vi.mock('@/store/restApi', () => ({ restApi: { util: { invalidateTags: vi.fn() } } }))
vi.mock('@/api/lightingApi', () => ({
  lightingApi: { cloudSync: { subscribeConflictsPending: () => ({ unsubscribe: vi.fn() }) } },
}))
vi.mock('react-redux', () => ({ useDispatch: () => vi.fn() }))
vi.mock('sonner', () => ({ toast: Object.assign(vi.fn(), { success: vi.fn(), warning: vi.fn(), error: vi.fn() }) }))

import { ConflictPanel } from './ConflictPanel'

afterEach(cleanup)

const FIRST = 'aaaaaaaa-0000-0000-0000-000000000000'
const SECOND = 'bbbbbbbb-0000-0000-0000-000000000000'
const DRAFT = '{"name":"Half typed"}'

const editor = () => screen.getByRole<HTMLTextAreaElement>('textbox')

/** The panel with the first row's manual editor open on a draft, then given [next] by a refetch. */
function draftThenRefetch(next: ConflictsResponse) {
  data = session(conflict(FIRST), conflict(SECOND))
  const view = render(<ConflictPanel projectId={4} />)
  fireEvent.click(screen.getByRole('button', { name: /aaaaaaaa/ }))
  fireEvent.change(editor(), { target: { value: DRAFT } })
  data = next
  view.rerender(<ConflictPanel projectId={4} />)
}

describe("ConflictPanel's manual editor", () => {
  it('keeps a draft when another row is resolved', () => {
    draftThenRefetch(session(conflict(FIRST), conflict(SECOND, { resolution: 'LOCAL' })))
    expect(editor().value).toBe(DRAFT)
  })

  it.each([
    ['this desk', { localJson: '{"name":"Newer"}' }, 'Newer'],
    ['the other desk', { remoteJson: '{"name":"Newer"}' }, 'Mine'],
  ])('starts again when its record is asked about again after an edit on %s', (_, over, name) => {
    draftThenRefetch(session(conflict(FIRST, over), conflict(SECOND)))
    expect(JSON.parse(editor().value)).toEqual({ name })
  })
})

describe("ConflictPanel's apply", () => {
  it('asks first when the desk refuses it because a show is on, and confirms with the take', async () => {
    data = session(conflict(FIRST, { resolution: 'REMOTE' }))
    applyAnswer = () => Promise.reject({ status: 409, data: { code: 'WAITING_UNCONFIRMED', error: 'A show is on' } })
    render(<ConflictPanel projectId={4} />)
    fireEvent.click(screen.getByRole('button', { name: 'Apply' }))
    await waitFor(() => expect(screen.getByText('confirm what comes in')).toBeTruthy())
    expect(applyCalls).toHaveBeenCalledWith({ projectId: 4 })

    applyAnswer = () => Promise.resolve({ outcome: 'MERGED', message: 'Merged.' })
    await dialogApply?.('token-1')
    expect(applyCalls).toHaveBeenLastCalledWith({ projectId: 4, take: true, expect: 'token-1' })
  })
})
