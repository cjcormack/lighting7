import { describe, expect, it } from 'vitest'
import { parseShowTimeFrame, type ShowRun, type ShowTimeState } from '@/api/showTimeApi'
import {
  curtainOnShowDay,
  formatClock,
  nextActTitle,
  showLogRows,
  showReportText,
  showTimeReadout,
  stackActDividers,
} from './showTime'

const T0 = Date.parse('2026-12-07T19:00:00Z')
const frame = (over: Record<string, unknown>, at = T0): ShowTimeState =>
  parseShowTimeFrame({ type: 'showTime.state', projectId: 1, recorded: true, kind: 'PERFORMANCE', ...over }, at)

describe('showTimeReadout (D2)', () => {
  it('counts an act up from its first GO, in green', () => {
    const r = showTimeReadout(frame({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 2_530_000 }), T0 + 1_000, ['Act 1', 'Act 2'])
    expect(r).toMatchObject({ tone: 'up', phaseName: 'Act 1', phaseShort: 'A1', value: '0:42:11', full: '0:42:11' })
  })

  it('counts the interval down to the act it waits for, then turns amber and counts on past zero', () => {
    const state = frame({ phase: 'INTERVAL', targetLabel: 'Act 2', elapsedMs: 0, remainingMs: 511_000, intervalLengthMs: 1_200_000 })
    expect(showTimeReadout(state, T0)).toMatchObject({ tone: 'down', phaseShort: 'Int', full: 'Act 2 in 8:31', signedValue: '−8:31' })
    expect(showTimeReadout(state, T0 + 511_000 + 134_000)).toMatchObject({ tone: 'over', full: 'Act 2 +2:14', signedValue: '+2:14' })
  })

  it('counts the pre-show down to curtain up, an hour or more as h:mm:ss', () => {
    const r = showTimeReadout(frame({ phase: 'PRE_SHOW', targetLabel: 'Act 1', elapsedMs: 0, remainingMs: 3_725_000 }), T0)
    expect(r).toMatchObject({ tone: 'down', phaseName: 'Pre-show', phaseShort: 'Pre', full: 'Act 1 in 1:02:05' })
  })

  it('counts the house time up when nothing is booked to count down to', () => {
    const r = showTimeReadout(frame({ phase: 'PRE_SHOW', targetLabel: 'Act 1', elapsedMs: 65_000 }), T0)
    expect(r).toMatchObject({ tone: 'down', value: '0:01:05' })
  })

  it('holds the total at Down, in grey', () => {
    const r = showTimeReadout(frame({ phase: 'DOWN', totalMs: 9_660_000 }), T0 + 60_000)
    expect(r).toMatchObject({ tone: 'done', phaseName: 'Down', full: '2:41:00 total' })
  })

  it('reads stopped as dashes, with no phase', () => {
    expect(showTimeReadout(frame({}), T0)).toMatchObject({ tone: 'stopped', value: '–:––:––', spoken: 'show stopped' })
  })

  it('anchors to this browser’s clock on receipt, so a browser hours wrong still counts right (D15)', () => {
    const skewed = T0 + 3 * 3_600_000 + 17_000
    const state = frame({ phase: 'ACT', actLabel: 'Act 2', elapsedMs: 600_000 }, skewed)
    expect(showTimeReadout(state, skewed + 5_000).value).toBe('0:10:05')
    const interval = frame({ phase: 'INTERVAL', elapsedMs: 0, remainingMs: 60_000, targetLabel: 'Act 2' }, skewed)
    expect(showTimeReadout(interval, skewed + 30_000).full).toBe('Act 2 in 0:30')
  })

  it('reads running between phases, not stopped, when the show runs with no phase open', () => {
    expect(showTimeReadout(frame({ running: true }), T0)).toMatchObject({ tone: 'running', phaseName: 'Show', full: 'Running' })
  })

  it('names an act the map does not know by its title’s start', () => {
    expect(showTimeReadout(frame({ phase: 'ACT', actLabel: 'Prologue', elapsedMs: 0 }), T0, []).phaseShort).toBe('Pro')
  })
})

describe('nextActTitle', () => {
  const acts = [
    { stackId: 1, firstActEntryId: 1, title: 'Act 1' },
    { stackId: 2, firstActEntryId: 5, title: 'Act 2' },
  ]
  it('is the countdown’s target, else the act after the one running', () => {
    expect(nextActTitle(frame({ phase: 'INTERVAL', targetLabel: 'Act 2' }), acts)).toBe('Act 2')
    expect(nextActTitle(frame({ phase: 'ACT', actLabel: 'Act 1' }), acts)).toBe('Act 2')
    expect(nextActTitle(frame({ phase: 'ACT', actLabel: 'Act 2' }), acts)).toBeNull()
  })

  it('running between phases is the desk’s target; stopped, none', () => {
    expect(nextActTitle(frame({ running: true, targetLabel: 'Act 1' }), acts)).toBe('Act 1')
    expect(nextActTitle(frame({ targetLabel: 'Act 1' }), acts)).toBeNull()
  })

  it('names no act in an interval or pre-show whose countdown has no target, rather than guess the first', () => {
    expect(nextActTitle(frame({ phase: 'INTERVAL' }), acts)).toBeNull()
    expect(nextActTitle(frame({ phase: 'PRE_SHOW' }), acts)).toBeNull()
    expect(nextActTitle(frame({ phase: 'PRE_SHOW', targetLabel: 'Act 1' }), acts)).toBe('Act 1')
  })
})

describe('stackActDividers (§4)', () => {
  const entries = [
    { entryId: 1, cueType: 'STANDARD', name: 'House open' },
    { entryId: 2, cueType: 'MARKER', name: 'II Act 2' },
    { entryId: 3, cueType: 'MARKER', name: 'Beginners' },
    { entryId: 4, cueType: 'STANDARD', name: 'House to half' },
  ]
  it('folds an act into a marker among those just before its first entry that says its label and title', () => {
    const { before, folded } = stackActDividers(9, entries, [{ stackId: 9, firstActEntryId: 4, title: 'Act 2', label: 'II' }])
    expect(before.size).toBe(0)
    expect(folded.get(2)?.title).toBe('Act 2')
  })
  it('draws a divider before the entry otherwise, and nothing for another stack’s act', () => {
    const { before, folded } = stackActDividers(9, entries, [
      { stackId: 9, firstActEntryId: 1, title: 'Act 1' },
      { stackId: 8, firstActEntryId: 4, title: 'Act 2' },
    ])
    expect([...before.keys()]).toEqual([1])
    expect(folded.size).toBe(0)
  })
})

describe('the log and the show report', () => {
  const at = (hhmm: string) => new Date(`2026-12-07T${hhmm}:00`).toISOString()
  const run: ShowRun = {
    uuid: 'r',
    kind: 'PERFORMANCE',
    startedAt: at('19:00'),
    curtainAt: at('19:30'),
    intervalLengthMs: 1_200_000,
    showReport: 'Smooth night.',
    marks: [
      { uuid: 'a', kind: 'PHASE', phase: 'PRE_SHOW', startedAt: at('19:00'), endedAt: at('19:33') },
      { uuid: 'b', kind: 'PHASE', phase: 'ACT', title: 'Act 1', startedAt: at('19:33'), endedAt: at('20:42') },
      { uuid: 'c', kind: 'SCENE', label: 'I.1', title: 'On a ship', startedAt: at('19:33'), endedAt: at('19:50') },
      { uuid: 'd', kind: 'PHASE', phase: 'INTERVAL', startedAt: at('20:42'), endedAt: at('21:05') },
      { uuid: 'e', kind: 'PHASE', phase: 'ACT', title: 'Act 2', startedAt: at('21:05') },
    ],
  }

  it('says each phase against its booking: the curtain and the interval length', () => {
    const rows = showLogRows(run)
    expect(rows.map((r) => r.name)).toEqual(['Pre-show', 'Act 1', 'I.1 On a ship', 'Interval', 'Act 2'])
    expect(rows[0].against).toBe('curtain 19:30 · +3:00')
    expect(rows[3].against).toBe('20 min · +3:00')
    expect(rows[4].endedAtMs).toBeNull()
  })

  it('copies one line per phase and scene, scenes indented, then the show report', () => {
    const text = showReportText(run, Date.parse(at('21:15')))
    const lines = text.split('\n')
    expect(lines[0]).toMatch(/^Performance · .* · Start 19:00$/)
    expect(lines).toContain('Pre-show 19:00–19:33 0:33:00 (curtain 19:30 · +3:00)')
    expect(lines).toContain('  I.1 On a ship 19:33–19:50 0:17:00')
    expect(lines).toContain('Act 2 21:05–now 0:10:00')
    expect(lines.at(-1)).toBe('Smooth night.')
  })

  it('knows Down by its phase, not its name: an act titled Down is an act', () => {
    const titled: ShowRun = {
      ...run,
      marks: [
        { uuid: 'x', kind: 'PHASE', phase: 'ACT', title: 'Down', startedAt: at('19:33'), endedAt: at('20:00') },
        { uuid: 'y', kind: 'PHASE', phase: 'DOWN', startedAt: at('20:00') },
      ],
    }
    expect(showLogRows(titled).map((r) => [r.name, r.phase])).toEqual([
      ['Down', 'ACT'],
      ['Down', 'DOWN'],
    ])
    const lines = showReportText(titled, Date.parse(at('21:00'))).split('\n')
    expect(lines).toContain('Down 19:33–20:00 0:27:00')
    expect(lines).toContain('Down 20:00')
  })
})

describe('curtainOnShowDay', () => {
  it('books the time on the run’s show day, which turns at 04:00, and a time before 04:00 on the next date', () => {
    const started = new Date(2026, 11, 7, 18, 0).getTime()
    expect(formatClock(curtainOnShowDay(started, '19:30')!, false)).toBe('19:30')
    expect(new Date(curtainOnShowDay(started, '19:30')!).getDate()).toBe(7)
    expect(new Date(curtainOnShowDay(started, '00:30')!).getDate()).toBe(8)
    // A run started at 01:00 belongs to the 7th's show day.
    expect(new Date(curtainOnShowDay(new Date(2026, 11, 8, 1, 0).getTime(), '23:00')!).getDate()).toBe(7)
    expect(curtainOnShowDay(started, '25:00')).toBeNull()
  })
})
