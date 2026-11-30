// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { currentHistoryStep, type HistoryStep } from '../../lib/historyStep'
import { applyInOneStep, clearCellsStep, sheetCellName, type CellWriters } from './useCellWriters'
import type { PlannedWrite } from './rowModel'

function recordingWriters(steps: (HistoryStep | null)[]): CellWriters {
  const record = () => void steps.push(currentHistoryStep())
  return {
    writeSlider: record,
    writeColour: record,
    writePosition: record,
    writeSetting: record,
    clearValue: record,
  }
}

const dimmerOn = (key: string, value: number) =>
  ({
    target: { key },
    resolution: { kind: 'slider', attribute: { name: 'dimmer', channel: { universe: 0, channelNo: 1 } } },
    commit: { kind: 'slider', value },
  }) as unknown as PlannedWrite

describe('a commit to many cells', () => {
  it('is one history step, the same for the same cells whatever the value', () => {
    const steps: (HistoryStep | null)[] = []
    const writers = recordingWriters(steps)
    applyInOneStep(writers, [dimmerOn('hex-1', 10), dimmerOn('hex-2', 10)])
    applyInOneStep(writers, [dimmerOn('hex-2', 90), dimmerOn('hex-1', 90)])
    expect(steps[0]).toEqual({ key: expect.any(String), label: 'Set 2 cells' })
    expect(new Set(steps.map((step) => step?.key)).size).toBe(1)
    expect(currentHistoryStep()).toBeNull()
  })

  const aim = (key: string) =>
    ({
      target: { key },
      resolution: {
        kind: 'position',
        panAttribute: { name: 'pan', channel: { universe: 0, channelNo: 1 } },
        tiltAttribute: { name: 'tilt', channel: { universe: 0, channelNo: 2 } },
      },
      commit: { kind: 'position', pan: 0.5, tilt: 0.5 },
    }) as unknown as PlannedWrite

  it('counts a paired pan/tilt position as one cell, as a clear of it does', () => {
    const steps: (HistoryStep | null)[] = []
    applyInOneStep(recordingWriters(steps), [aim('spot-1'), aim('spot-2'), dimmerOn('spot-1', 10)])
    expect(steps[0]?.label).toBe('Set 3 cells')
    const cleared = ['spot-1|pan', 'spot-1|tilt', 'spot-2|pan', 'spot-2|tilt', 'spot-1|dimmer']
    const cells = ['spot-1 position', 'spot-2 position', 'spot-1 dimmer']
    expect(clearCellsStep(new Set(cleared), new Set(cells)).label).toBe('Release 3 cells')
  })

  it('makes one paired pan/tilt write one step, named by its cell', () => {
    const steps: (HistoryStep | null)[] = []
    applyInOneStep(recordingWriters(steps), [aim('spot-1')])
    expect(steps.length).toBeGreaterThan(0)
    expect(steps.every((step) => step?.label === 'Set spot-1 position')).toBe(true)
  })

  it('leaves one cell its own step', () => {
    const steps: (HistoryStep | null)[] = []
    applyInOneStep(recordingWriters(steps), [dimmerOn('hex-1', 10)])
    expect(steps).toEqual([null])
  })

  it('names a clear by its cell, or by how many', () => {
    expect(clearCellsStep(new Set(['hex-1|dimmer']), new Set(['hex-1 dimmer'])).label).toBe('Release hex-1 dimmer')
    expect(
      clearCellsStep(new Set(['spot-1|pan', 'spot-1|tilt']), new Set(['spot-1 position'])).label,
    ).toBe('Release spot-1 position')
    expect(
      clearCellsStep(new Set(['hex-1|dimmer', 'hex-2|dimmer']), new Set(['hex-1 dimmer', 'hex-2 dimmer'])).label,
    ).toBe('Release 2 cells')
  })

  it('names a cell as the sheet shows it', () => {
    expect(sheetCellName('spot-1', aim('spot-1').resolution)).toBe('spot-1 position')
    expect(sheetCellName('hex-1', dimmerOn('hex-1', 0).resolution)).toBe('hex-1 dimmer')
  })
})
