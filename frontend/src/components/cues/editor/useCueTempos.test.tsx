// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { act, renderHook } from '@testing-library/react'

const patchCue = vi.fn()
vi.mock('@/store/cues', () => ({ usePatchProjectCueMutation: () => [patchCue] }))
vi.mock('@/store/errorToastMiddleware', () => ({ ignoreReportedError: () => {}, SILENT_CODES: new Set() }))

import { saveQueue } from '@/lib/saveQueue'
import type { Cue } from '@/api/cuesApi'
import { withTempoRow } from './cueListEdits'
import { useCueTempos } from './useCueTempos'

/** The Cue tab's *Tempo on GO* and the FX tab's Tap write one list. */
describe('useCueTempos', () => {
  it('builds a Tap on the rows the Cue tab has sent, and leaves those when it is taken back', async () => {
    const answers: (() => void)[] = []
    patchCue.mockImplementation(() => ({ unwrap: () => new Promise<void>((resolve) => answers.push(resolve)) }))
    const cue = { id: 1, entryId: 101 } as Cue
    const cueTab = renderHook(() => useCueTempos(cue, 1))
    const fxTab = renderHook(() => useCueTempos(cue, 1))
    const tap = (uuid: string, bpm: number) => act(() => fxTab.result.current.save((rows) => withTempoRow(rows, uuid, bpm)))

    act(() => cueTab.result.current.save((rows) => [...rows, { speedMasterUuid: 'm1', bpm: 120 }]))
    tap('m2', 90)
    tap('m2', 100)
    expect(cueTab.result.current.rows).toEqual([{ speedMasterUuid: 'm1', bpm: 120 }, { speedMasterUuid: 'm2', bpm: 100 }])
    await act(async () => void saveQueue.undoNewest())
    expect(cueTab.result.current.rows).toEqual([{ speedMasterUuid: 'm1', bpm: 120 }, { speedMasterUuid: 'm2', bpm: 90 }])
    await act(async () => void saveQueue.undoNewest())
    expect(fxTab.result.current.rows).toEqual([{ speedMasterUuid: 'm1', bpm: 120 }])
  })
})
