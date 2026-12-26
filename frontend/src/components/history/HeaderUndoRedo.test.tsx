// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'

vi.mock('@/store/history', () => ({ useHistoryState: () => ({ undo: { id: 'e-1', label: 'Delete cue Q12', kind: 'SHOW' }, redo: null }) }))

import { HeaderUndoRedo } from './HeaderUndoRedo'
import { registerHistoryKeys } from './historyActions'

afterEach(cleanup)

it('presses undo through the mounted host, and leaves redo off with nothing to redo', () => {
  const undo = vi.fn(() => Promise.resolve())
  const redo = vi.fn(() => Promise.resolve())
  const unregister = registerHistoryKeys({ undo, redo })
  render(<HeaderUndoRedo />)
  fireEvent.click(screen.getByRole('button', { name: 'Undo Delete cue Q12' }))
  expect(undo).toHaveBeenCalledTimes(1)
  expect(screen.getByRole('button', { name: 'Redo' })).toBeDisabled()

  unregister()
  fireEvent.click(screen.getByRole('button', { name: 'Undo Delete cue Q12' }))
  expect(undo).toHaveBeenCalledTimes(1)
})
