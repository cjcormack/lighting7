// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'

vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

import { COLUMN_DEFS, resolveCell, resolutionAttributeNames, resolutionChannels } from './columns'
import { clampCommitToResolution, commitKeySuffix, planBatchWrites, type GroupRow, type PlannedWrite } from './rowModel'
import { aggregateCellValue, buildCueRowCells, buildRowCells, controlTakers } from './useRowValues'
import { cellValueFromParts, stagedPartFor } from './scopedCellValue'
import { applyStagedValue } from './ownership'
import { applyInOneStep, applyPlannedWrite, type CellWriters } from './useCellWriters'
import { buildSheetRows } from '../fixtureSheet/sheetRows'
import { currentHistoryStep, type HistoryStep } from '../../lib/historyStep'
import { chan, makeFixture, settingProp, sliderProp } from '@/test/fixtureFactories'
import type { StagedValue } from './useRowOwnership'
import type { Fixture } from '../../store/fixtures'

/**
 * The Controls column: the channels no other column covers — the Fog Fury Jett's fog among them —
 * held in one cell, each set by a commit that names it.
 */

const fog = sliderProp('fog', 'atmosphere', chan(1), { displayName: 'Fog' })
const fog2 = sliderProp('fog', 'atmosphere', chan(7), { displayName: 'Fog' })
const macro = settingProp('macro', 'led_macro', chan(2), [
  { name: 'off', level: 0, displayName: 'Off' },
  { name: 'auto', level: 100, displayName: 'Auto' },
])
const timing = sliderProp('focusTiming', 'zoom', chan(3), { timing: 'BEAM' })
const dimmer = sliderProp('dimmer', 'dimmer', chan(4))
const zoom = sliderProp('zoom', 'zoom', chan(6))
const fogJett = makeFixture('jett-1', [fog, dimmer])
const wash = makeFixture('wash-1', [dimmer, zoom, macro, timing])

function recording(): { writers: CellWriters; calls: unknown[][] } {
  const calls: unknown[][] = []
  const record = (name: string) => (...args: unknown[]) => void calls.push([name, ...args])
  return {
    calls,
    writers: {
      writeSlider: record('slider'),
      writeColour: record('colour'),
      writePosition: record('position'),
      writeSetting: record('setting'),
      clearValue: record('clear'),
    },
  }
}

describe('the Controls column', () => {
  it('is offered and hidden by default', () => {
    expect(COLUMN_DEFS.find((d) => d.key === 'controls')).toEqual({ key: 'controls', label: 'Controls', defaultVisible: false })
  })

  it('holds what the fixture sheet files under Controls, and nothing else', () => {
    const res = resolveCell(wash.attributes, 'controls')
    expect(res).toEqual({ kind: 'controls', attributes: [macro, timing] })
    const sheetControls = buildSheetRows(wash.attributes)
      .find((g) => g.family === 'CONTROLS')!
      .rows.map((r) => r.id)
    expect(resolutionAttributeNames(res)).toEqual(sheetControls)
    expect(resolutionChannels(res)).toEqual([chan(2), chan(3)])
    expect(resolveCell([dimmer], 'controls')).toBeNull()
  })

  it('leaves a channel another column resolves to that column, though the sheet files it under Controls', () => {
    const speed = sliderProp('speed', 'speed', chan(5))
    const spot = makeFixture('spot-1', [speed, macro])
    expect(resolveCell(spot.attributes, 'speed')).toEqual({ kind: 'slider', attribute: speed })
    expect(resolveCell(spot.attributes, 'controls')).toEqual({ kind: 'controls', attributes: [macro] })
    expect(buildSheetRows(spot.attributes).find((g) => g.family === 'CONTROLS')!.rows.map((r) => r.id)).toEqual(['speed', 'macro'])
    expect(resolveCell([speed], 'controls')).toBeNull()
  })

  it('plans a control commit onto the heads that have that control, clamped to its range', () => {
    const narrow = makeFixture('jett-2', [sliderProp('fog', 'atmosphere', chan(9), { min: 10, max: 200 })])
    const planned = planBatchWrites([fogJett, narrow, wash], 'controls', { kind: 'control', attribute: 'fog', level: 255 })
    expect(planned.map((p) => [p.target.key, p.commit])).toEqual([
      ['jett-1', { kind: 'control', attribute: 'fog', level: 255 }],
      ['jett-2', { kind: 'control', attribute: 'fog', level: 200 }],
    ])
    expect(planBatchWrites([fogJett], 'controls', { kind: 'slider', value: 10 })).toEqual([])
  })

  it('writes a slider control as a level and a setting control as a step', () => {
    const { writers, calls } = recording()
    const res = resolveCell(wash.attributes, 'controls')!
    applyPlannedWrite(writers, { target: wash, resolution: res, commit: { kind: 'control', attribute: 'macro', level: 100 } })
    applyPlannedWrite(writers, { target: wash, resolution: res, commit: { kind: 'control', attribute: 'focusTiming', level: 30 } })
    expect(calls).toEqual([
      ['setting', 'wash-1', 'macro', chan(2), 100],
      ['slider', 'wash-1', 'focusTiming', chan(3), 30],
    ])
  })

  it('keys a commit by its control, so the throttle keeps two controls\' commits apart', () => {
    expect(commitKeySuffix({ kind: 'control', attribute: 'fog', level: 1 })).not.toBe(
      commitKeySuffix({ kind: 'control', attribute: 'macro', level: 1 }),
    )
    expect(commitKeySuffix({ kind: 'slider', value: 1 })).toBe('')
  })

  it('names the one control a commit sets in its history step', () => {
    const steps: (HistoryStep | null)[] = []
    const record = () => void steps.push(currentHistoryStep())
    const writers = { writeSlider: record, writeColour: record, writePosition: record, writeSetting: record, clearValue: record }
    const res = resolveCell(fogJett.attributes, 'controls')!
    const other = makeFixture('jett-3', [fog])
    const write = (key: string): PlannedWrite => ({
      target: { key, attributes: fogJett.attributes },
      resolution: res,
      commit: clampCommitToResolution({ kind: 'control', attribute: 'fog', level: 128 }, res),
    })
    applyInOneStep(writers, [write('jett-1'), write(other.key)])
    expect(steps[0]?.label).toBe('Set 2 cells')
  })

  describe('its value', () => {
    it('on the wire, counts a control as set where it is off 0', () => {
      const res = resolveCell(wash.attributes, 'controls')!
      const levels = new Map([[2, 100], [3, 0]])
      const value = aggregateCellValue([res], (ref) => levels.get(ref.channelNo) ?? 0)
      expect(value).toMatchObject({
        kind: 'controls',
        controls: [
          { attribute: macro, level: { min: 100, max: 100, isUniform: true, option: macro.options[1] } },
          { attribute: timing },
        ],
      })
      expect(value?.kind === 'controls' && value.controls[1].level).toBeUndefined()
    })

    it('on the wire, counts a setting control at 0 as set where 0 selects an option', () => {
      const res = resolveCell(wash.attributes, 'controls')!
      const value = aggregateCellValue([res], () => 0)
      expect(value).toMatchObject({
        kind: 'controls',
        controls: [{ attribute: macro, level: { min: 0, max: 0, isUniform: true, option: macro.options[0] } }, { attribute: timing }],
      })
      expect(value?.kind === 'controls' && value.controls[1].level).toBeUndefined()
    })

    it('in a scope, holds only what the scope set — at 0 too — and nothing where it set none', () => {
      const res = resolveCell(wash.attributes, 'controls')!
      const rows = new Map<string, StagedValue>([['wash-1|focusTiming', { kind: 'level', value: 0 }]])
      const lookup = (key: string, attribute: string) => rows.get(`${key}|${attribute}`)
      const part = stagedPartFor(res, 'wash-1', lookup)
      expect(cellValueFromParts([res], [part])).toMatchObject({
        kind: 'controls',
        isUniform: true,
        controls: [{ attribute: macro }, { attribute: timing, level: { min: 0, max: 0 } }],
      })
      expect(stagedPartFor(res, 'wash-1', () => undefined)).toBeUndefined()
    })

    it('lists every head\'s controls, each settled by the heads that have it', () => {
      const a = resolveCell(fogJett.attributes, 'controls')!
      const b = resolveCell([fog2, macro], 'controls')!
      const levels = new Map([[1, 255], [2, 100]])
      const value = aggregateCellValue([a, b], (ref) => levels.get(ref.channelNo) ?? 0)
      expect(value).toMatchObject({
        kind: 'controls',
        isUniform: false,
        controls: [
          { attribute: fog, level: { min: 0, max: 255, isUniform: false } },
          { attribute: macro, level: { min: 100, isUniform: true, option: macro.options[1] } },
        ],
      })
      const scoped = cellValueFromParts([a, b], [{ controls: new Map([['fog', 255]]), complete: true }, undefined])
      expect(scoped).toMatchObject({ kind: 'controls', isUniform: false })
    })

    it('in a scope, reads a control only one head has as settled, and nothing where none is set', () => {
      const a = resolveCell(fogJett.attributes, 'controls')!
      const b = resolveCell(wash.attributes, 'controls')!
      expect(cellValueFromParts([a, b], [undefined, { controls: new Map([['macro', 100]]), complete: true }])).toMatchObject({
        isUniform: true,
        controls: [{ attribute: fog }, { attribute: macro, level: { min: 100, isUniform: true } }, { attribute: timing }],
      })
      expect(cellValueFromParts([a, b], [undefined, undefined])).toBeUndefined()
    })

    it('shows a blind-staged level on a cell with one control', () => {
      const res = resolveCell(fogJett.attributes, 'controls')!
      const live = aggregateCellValue([res], () => 0)!
      expect(applyStagedValue(live, { kind: 'level', value: 200 }, [res])).toMatchObject({
        controls: [{ attribute: fog, level: { min: 200, max: 200 } }],
      })
    })
  })

  describe('a group whose members\' controls differ', () => {
    const group = (...members: Fixture[]): GroupRow => ({ kind: 'group', id: 'group:Haze', name: 'Haze', members, isExpanded: false })
    const controlsCell = (row: GroupRow, build = buildRowCells) => build(row, ['controls'])[0]
    const mixed = group(fogJett, wash)

    it('names the members that take a control not all of them have', () => {
      expect(controlTakers(mixed, controlsCell(mixed))).toEqual(
        new Map([['fog', ['jett-1']], ['macro', ['wash-1']], ['focusTiming', ['wash-1']]]),
      )
      const plain = group(fogJett, makeFixture('par-1', [dimmer]))
      expect(controlTakers(plain, controlsCell(plain))).toEqual(new Map([['fog', ['jett-1']]]))
    })

    it('names nobody where every member shares the controls', () => {
      const same = group(fogJett, makeFixture('jett-2', [fog2]))
      expect(controlTakers(same, controlsCell(same))).toBeUndefined()
    })

    it('counts a control on a member\'s cells as that member\'s, and leaves it out of a cue\'s group row', () => {
      const bar = makeFixture('bar-1', [dimmer], {
        elements: [{ index: 0, key: 'bar-1.head-0', displayName: 'Head 1', attributes: [macro] }] as Fixture['elements'],
      })
      const row = group(fogJett, bar)
      expect(controlTakers(row, controlsCell(row))).toEqual(new Map([['fog', ['jett-1']], ['macro', ['bar-1']]]))
      expect(controlsCell(row, buildCueRowCells)).toMatchObject({
        targetKeys: ['jett-1'],
        keys: [{ targetKey: 'jett-1', attribute: 'fog' }],
      })
    })

    it('names, for a cue\'s group row, a member whose control another column shows', () => {
      const revolution = makeFixture('rev-1', [sliderProp('fanSpeed', 'other', chan(20))])
      const hazer = makeFixture('hazer-1', [sliderProp('fanSpeed', 'speed', chan(30))])
      const row = group(fogJett, revolution, hazer)
      expect(controlTakers(row, controlsCell(row))?.get('fanSpeed')).toEqual(['rev-1'])
      expect(controlTakers(row, controlsCell(row, buildCueRowCells), true)?.get('fanSpeed')).toEqual(['rev-1', 'hazer-1'])
      const both = group(revolution, hazer)
      expect(controlTakers(both, controlsCell(both, buildCueRowCells), true)).toBeUndefined()
    })

    it('writes each control to the members that have it, and releases every one', () => {
      const written = (attribute: string, level: number) =>
        planBatchWrites(mixed.members, 'controls', { kind: 'control', attribute, level }).map((p) => p.target.key)
      expect(written('fog', 10)).toEqual(['jett-1'])
      expect(written('macro', 100)).toEqual(['wash-1'])
      expect(controlsCell(mixed).keys).toEqual([
        { targetKey: 'jett-1', attribute: 'fog' },
        { targetKey: 'wash-1', attribute: 'macro' },
        { targetKey: 'wash-1', attribute: 'focusTiming' },
      ])
    })
  })
})
