import { describe, expect, it } from 'vitest'
import type { ShowRun, ShowRunKind, ShowRunMark } from '@/api/showTimeApi'
import { againstAverage, filterRuns, runAverages, runBar, runDate, runReportRows, runSlot, runTitle, runTotals, runsCsv } from './showRuns'

/** A local time on 6 December 2026. */
const t = (h: number, m: number, s = 0) => new Date(2026, 11, 6, h, m, s).toISOString()

let seq = 0
const mark = (over: Partial<ShowRunMark> & Pick<ShowRunMark, 'kind' | 'startedAt'>): ShowRunMark => ({ uuid: `m${++seq}`, ...over })

/** An evening: pre-show, Act 1 (two scenes), interval, Act 2 of [act2Minutes], Down. */
function evening(uuid: string, kind: ShowRunKind, act2Minutes = 50, act2Title = 'Act 2'): ShowRun {
  const act2End = new Date(2026, 11, 6, 21, act2Minutes).toISOString()
  return {
    uuid,
    kind,
    startedAt: t(19, 0),
    endedAt: act2End,
    endedBy: 'DOWN',
    curtainAt: t(19, 30),
    intervalLengthMs: 20 * 60_000,
    marks: [
      mark({ kind: 'PHASE', phase: 'PRE_SHOW', startedAt: t(19, 0), endedAt: t(19, 33) }),
      mark({ kind: 'PHASE', phase: 'ACT', bookmarkUuid: 'b-act1', title: 'Act 1', cueNumber: '1', startedAt: t(19, 33), endedAt: t(20, 33) }),
      mark({ kind: 'SCENE', bookmarkUuid: 'b-s1', label: '1', title: 'The kitchen', startedAt: t(19, 33), endedAt: t(20, 3) }),
      mark({ kind: 'SCENE', bookmarkUuid: 'b-s2', label: '2', title: 'The garden', startedAt: t(20, 3), endedAt: t(20, 33) }),
      mark({ kind: 'PHASE', phase: 'INTERVAL', startedAt: t(20, 33), endedAt: t(21, 0) }),
      mark({ kind: 'PHASE', phase: 'ACT', bookmarkUuid: 'b-act2', title: act2Title, cueNumber: '40', startedAt: t(21, 0), endedAt: act2End }),
      mark({ kind: 'PHASE', phase: 'DOWN', startedAt: act2End }),
    ],
  }
}

const rowNamed = (run: ShowRun, others: ShowRun[], name: string) =>
  runReportRows(run, runAverages(others, run.uuid), 0).find((r) => r.name === name)!

describe('runAverages', () => {
  it('averages only the previews and performances that came down', () => {
    const tonight = evening('tonight', 'PERFORMANCE', 50)
    const runs = [
      tonight,
      evening('p1', 'PERFORMANCE', 40),
      evening('p2', 'PREVIEW', 44),
      evening('tech', 'TECH', 59),
      evening('dress', 'DRESS', 59),
      { ...evening('stopped', 'PERFORMANCE', 59), endedBy: 'STOPPED' as const },
    ]
    expect(rowNamed(tonight, runs, 'Act 2').averageMs).toBe(42 * 60_000)
    expect(againstAverage(50 * 60_000, 42 * 60_000)).toBe('+8:00')
  })

  it('never measures a run against itself', () => {
    const tonight = evening('tonight', 'PERFORMANCE')
    expect(rowNamed(tonight, [tonight], 'Act 2').averageMs).toBeNull()
  })

  it('matches a renamed bookmark by its uuid', () => {
    const tonight = evening('tonight', 'PERFORMANCE', 50, 'The second act')
    const runs = [tonight, evening('p1', 'PERFORMANCE', 40, 'Act 2')]
    expect(rowNamed(tonight, runs, 'The second act').averageMs).toBe(40 * 60_000)
  })

  it('matches scenes by bookmark and the interval by its place', () => {
    const tonight = evening('tonight', 'PERFORMANCE')
    const runs = [tonight, evening('p1', 'PERFORMANCE')]
    expect(rowNamed(tonight, runs, '2 The garden').averageMs).toBe(30 * 60_000)
    expect(rowNamed(tonight, runs, 'Interval').averageMs).toBe(27 * 60_000)
  })
})

describe('a stop', () => {
  const stopped: ShowRun = {
    ...evening('s', 'PERFORMANCE'),
    marks: [
      mark({ kind: 'PHASE', phase: 'ACT', bookmarkUuid: 'b-act1', title: 'Act 1', startedAt: t(19, 30), endedAt: t(20, 0) }),
      mark({ kind: 'STOP', startedAt: t(20, 0), endedAt: t(20, 10) }),
      mark({ kind: 'PHASE', phase: 'ACT', bookmarkUuid: 'b-act1', title: 'Act 1', startedAt: t(20, 10), endedAt: t(20, 40) }),
      mark({ kind: 'PHASE', phase: 'DOWN', startedAt: t(20, 40) }),
    ],
    startedAt: t(19, 30),
    endedAt: t(20, 40),
    curtainAt: t(19, 30),
  }

  it('shows in the bar, and the running time leaves it out', () => {
    const bar = runBar(stopped, 0)
    expect(bar.segments.map((s) => s.tone)).toEqual(['act', 'stop', 'act'])
    expect(bar.segments[1].from).toBeCloseTo(30 / 70)
    expect(bar.segments[1].width).toBeCloseTo(10 / 70)
    expect(runTotals(stopped, 0)).toMatchObject({ runningMs: 60 * 60_000, actingMs: 60 * 60_000, curtainLateMs: 0 })
  })

  it('shows in the table, and an act split by it is matched as one act', () => {
    const other = { ...stopped, uuid: 'p1' }
    const rows = runReportRows(stopped, runAverages([stopped, other], stopped.uuid), 0)
    expect(rows.map((r) => r.name)).toEqual(['Act 1', 'Stop', 'Act 1', 'Down'])
    expect(rows[0].averageMs).toBe(60 * 60_000)
    expect(rows.map((r) => r.measuredMs)).toEqual([null, null, 60 * 60_000, null])
  })
})

describe('the report', () => {
  it('puts each scene under the act open when it began', () => {
    const run = evening('r', 'PERFORMANCE')
    const rows = runReportRows(run, new Map(), 0)
    const act1 = rows.find((r) => r.name === 'Act 1')!
    expect(rows.filter((r) => r.kind === 'SCENE').map((r) => r.actUuid)).toEqual([act1.uuid, act1.uuid])
  })

  it('counts an open run to now', () => {
    const run: ShowRun = {
      uuid: 'live',
      kind: 'PERFORMANCE',
      startedAt: t(19, 0),
      curtainAt: t(19, 30),
      marks: [
        mark({ kind: 'PHASE', phase: 'PRE_SHOW', startedAt: t(19, 0), endedAt: t(19, 35) }),
        mark({ kind: 'PHASE', phase: 'ACT', title: 'Act 1', startedAt: t(19, 35) }),
      ],
    }
    const now = Date.parse(t(19, 45, 30))
    expect(runTotals(run, now)).toMatchObject({ runningMs: 630_000, actingMs: 630_000, curtainLateMs: 5 * 60_000 })
    expect(runReportRows(run, new Map(), now).map((r) => [r.name, r.lengthMs, r.open])).toEqual([
      ['Pre-show', 35 * 60_000, false],
      ['Act 1', 630_000, true],
    ])
  })

  it('names a matinee and an evening by the run’s start', () => {
    expect(runSlot({ ...evening('m', 'PERFORMANCE'), startedAt: t(14, 0) })).toBe('Matinee')
    expect(runSlot(evening('e', 'PERFORMANCE'))).toBe('Evening')
  })

  it('titles a run started after midnight by the show day before, as an evening', () => {
    const late = { ...evening('l', 'PERFORMANCE'), startedAt: new Date(2026, 11, 6, 0, 30).toISOString() }
    const friday = new Date(2026, 11, 5).toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short' })
    expect(runDate(late)).toBe(friday)
    expect(runSlot(late)).toBe('Evening')
    expect(runTitle(late)).toBe(`Performance · ${friday} · Evening`)
    const morning = { ...late, startedAt: new Date(2026, 11, 6, 4, 0).toISOString() }
    expect(runDate(morning)).not.toBe(friday)
    expect(runSlot(morning)).toBe('Matinee')
  })

  it('filters performances with previews, rehearsals and tech', () => {
    const runs = (['TECH', 'DRESS', 'PREVIEW', 'PERFORMANCE', 'OTHER'] as const).map((k) => evening(k, k))
    expect(filterRuns(runs, 'performances').map((r) => r.kind)).toEqual(['PREVIEW', 'PERFORMANCE'])
    expect(filterRuns(runs, 'rehearsals').map((r) => r.kind)).toEqual(['DRESS'])
    expect(filterRuns(runs, 'tech').map((r) => r.kind)).toEqual(['TECH'])
    expect(filterRuns(runs, 'all')).toHaveLength(5)
  })
})

describe('runsCsv', () => {
  it('writes a header, then a row per run and phase, stop or scene', () => {
    const run = { ...evening('r1', 'PERFORMANCE'), marks: evening('x', 'PERFORMANCE').marks.slice(0, 3) }
    run.marks[2] = { ...run.marks[2], title: 'The kitchen, "upstairs"' }
    const lines = runsCsv([run], 0).trimEnd().split('\r\n')
    expect(lines[0]).toBe('run,type,date,started,ended by,curtain,row,phase,label,title,cue,up,down,length')
    expect(lines).toHaveLength(4)
    expect(lines[2]).toBe('r1,Performance,2026-12-06,19:00:00,Down,19:30,Phase,Act,,Act 1,1,19:33:00,20:33:00,1:00:00')
    expect(lines[3]).toBe('r1,Performance,2026-12-06,19:00:00,Down,19:30,Scene,,1,"The kitchen, ""upstairs""",,19:33:00,20:03:00,0:30:00')
  })

  it('makes text a spreadsheet would read as a formula inert', () => {
    const run = { ...evening('r1', 'PERFORMANCE'), marks: evening('x', 'PERFORMANCE').marks.slice(2, 3) }
    for (const [title, cell] of [
      ['=HYPERLINK("x")', `"'=HYPERLINK(""x"")"`],
      ['+1', "'+1"],
      ['-Act', "'-Act"],
      ['@here', "'@here"],
    ]) {
      run.marks[0] = { ...run.marks[0], title }
      expect(runsCsv([run], 0).split('\r\n')[1].split(',').at(-5)).toBe(cell)
    }
  })
})
