import { describe, expect, it, vi } from 'vitest'
import type { StackTimeline, TimelineRig, TimelineEditOp } from '@/api/stackTimelineApi'
import { cueRow, markerRow } from '@/test/cueEntries'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

const { timelineEditDrawn } = await import('./TimelineEditing')
const { fieldsDrawn } = await import('./cueFieldColumns')

/** What counts as an edit's result being drawn, which `edit.drawn` times to. */
describe('timelineEditDrawn', () => {
  const read = <T,>(...cueIds: number[]) => ({ entries: cueIds.map((cueId) => ({ cueId })) }) as T
  const timeline = read<StackTimeline>(1, 2)
  const rig = read<TimelineRig>(1, 2)
  const before = { timeline, rig }
  /** [read] with a new object for [cueId]'s entry, as a re-read that changed it. */
  const changed = <T extends { entries: readonly { cueId?: number | null }[] }>(read: T, cueId: number) =>
    ({ ...read, entries: read.entries.map((e) => (e.cueId === cueId ? { ...e } : e)) }) as T

  const layer: TimelineEditOp = { op: 'layerOn', cueId: 2, source: { kind: 'PALETTE', id: 7 } }
  const target = { type: 'fixture', key: 'hex-1' } as const
  const state: TimelineEditOp = { op: 'stateClear', cueId: 2, target }

  it('is a changed entry of an edited cue, not another cue’s', () => {
    const drawn = timelineEditDrawn([layer])
    expect(drawn(before, before)).toBe(false)
    expect(drawn({ timeline: changed(timeline, 1), rig }, before)).toBe(false)
    expect(drawn({ timeline: changed(timeline, 2), rig }, before)).toBe(true)
  })

  it('is read off the rig’s cells for a state edit, and off the Timeline’s for the rest', () => {
    expect(timelineEditDrawn([state])({ timeline: changed(timeline, 2), rig }, before)).toBe(false)
    expect(timelineEditDrawn([state])({ timeline, rig: changed(rig, 2) }, before)).toBe(true)
    expect(timelineEditDrawn([layer])({ timeline, rig: changed(rig, 2) }, before)).toBe(false)
  })
})

describe('fieldsDrawn', () => {
  const rows = [cueRow(1), markerRow(150), cueRow(2)]
  const edit = (over: object) => rows.map((row) => (row.id === 2 ? { ...row, ...over } : row)) as typeof rows

  it('is the written field changing on the written entry', () => {
    const drawn = fieldsDrawn((entry) => entry.id === 2, { name: 'Storm' })
    expect(drawn(edit({ fadeDurationMs: 5000 }), rows)).toBe(false)
    expect(drawn(edit({ name: 'Storm' }), rows)).toBe(true)
  })

  it('counts a number typed over the same automatic one', () => {
    const drawn = fieldsDrawn((entry) => entry.entryId === 102, { cueNumber: '2' })
    expect(drawn(edit({ cueNumberAuto: true }), rows)).toBe(true)
  })
})
