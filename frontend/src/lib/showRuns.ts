import type { ShowPhase, ShowRun, ShowRunKind, ShowRunMark } from '@/api/showTimeApi'
import { curtainOnShowDay, formatClock, formatCountdown, formatDuration, runKindLabel } from '@/lib/showTime'

/**
 * The run list and the run report, pure: what a stored run says when it is read back, against the
 * show's other runs. The marks are the desk's; this only sums.
 */

export type RunFilter = 'all' | 'performances' | 'rehearsals' | 'tech'

export const RUN_FILTERS: readonly { filter: RunFilter; label: string }[] = [
  { filter: 'all', label: 'All' },
  { filter: 'performances', label: 'Performances' },
  { filter: 'rehearsals', label: 'Rehearsals' },
  { filter: 'tech', label: 'Tech' },
]

/** The types the averages are over, which the *Performances* filter lists too. */
export const AVERAGED_KINDS: ReadonlySet<ShowRunKind> = new Set(['PREVIEW', 'PERFORMANCE'])

const FILTER_KINDS: Record<Exclude<RunFilter, 'all'>, ReadonlySet<ShowRunKind>> = {
  performances: AVERAGED_KINDS,
  rehearsals: new Set(['DRESS']),
  tech: new Set(['TECH']),
}

export function filterRuns(runs: readonly ShowRun[], filter: RunFilter): ShowRun[] {
  return filter === 'all' ? [...runs] : runs.filter((r) => FILTER_KINDS[filter].has(r.kind))
}

const ms = (iso: string) => Date.parse(iso)

/** When [run] ended, or [nowMs] while it is open. */
export function runEndMs(run: ShowRun, nowMs: number): number {
  return run.endedAt != null ? ms(run.endedAt) : Math.max(nowMs, ms(run.startedAt))
}

function markEndMs(mark: ShowRunMark, run: ShowRun, nowMs: number): number {
  return mark.endedAt != null ? ms(mark.endedAt) : runEndMs(run, nowMs)
}

function markLengthMs(mark: ShowRunMark, run: ShowRun, nowMs: number): number {
  return Math.max(0, markEndMs(mark, run, nowMs) - ms(mark.startedAt))
}

/** A matinee starts before 17:00 on this browser's clock, an evening from then. */
const EVENING_FROM_HOUR = 17

/** Noon on [run]'s show day, which turns at 04:00, so a run started after midnight is the day before's. */
function showDayNoon(run: ShowRun): Date {
  return new Date(curtainOnShowDay(ms(run.startedAt), '12:00') ?? ms(run.startedAt))
}

export function runSlot(run: ShowRun): 'Matinee' | 'Evening' {
  const started = new Date(ms(run.startedAt))
  if (started.getDate() !== showDayNoon(run).getDate()) return 'Evening'
  return started.getHours() < EVENING_FROM_HOUR ? 'Matinee' : 'Evening'
}

/** The show day's date: `Sat 6 Dec`. */
export function runDate(run: ShowRun): string {
  return showDayNoon(run).toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short' })
}

/** The report's title: *Performance · Sat 6 Dec · Evening*. */
export function runTitle(run: ShowRun): string {
  return `${runKindLabel(run.kind)} · ${runDate(run)} · ${runSlot(run)}`
}

export interface RunTotals {
  /** From the first act's start to Down (or the run's end, or now), less the stops after it. */
  runningMs: number | null
  /** Every act's length, its stops left out. */
  actingMs: number
  /** Every interval's length. */
  intervalMs: number
  /** When the first act began, null before one has. */
  curtainUpMs: number | null
  /** The first act's start against the booked curtain, null without both. */
  curtainLateMs: number | null
}

export function runTotals(run: ShowRun, nowMs: number): RunTotals {
  const firstAct = run.marks.find((m) => m.kind === 'PHASE' && m.phase === 'ACT')
  const down = run.marks.find((m) => m.kind === 'PHASE' && m.phase === 'DOWN')
  let actingMs = 0
  let intervalMs = 0
  for (const m of run.marks) {
    if (m.kind !== 'PHASE') continue
    if (m.phase === 'ACT') actingMs += markLengthMs(m, run, nowMs)
    if (m.phase === 'INTERVAL') intervalMs += markLengthMs(m, run, nowMs)
  }
  const curtainUpMs = firstAct != null ? ms(firstAct.startedAt) : null
  let runningMs: number | null = null
  if (curtainUpMs != null) {
    const end = down != null ? ms(down.startedAt) : runEndMs(run, nowMs)
    const stopped = run.marks
      .filter((m) => m.kind === 'STOP' && ms(m.startedAt) >= curtainUpMs)
      .reduce((sum, m) => sum + Math.max(0, Math.min(markEndMs(m, run, nowMs), end) - ms(m.startedAt)), 0)
    runningMs = Math.max(0, end - curtainUpMs - stopped)
  }
  const curtainLateMs = curtainUpMs != null && run.curtainAt != null ? curtainUpMs - ms(run.curtainAt) : null
  return { runningMs, actingMs, intervalMs, curtainUpMs, curtainLateMs }
}

/** A stretch of the run's bar: the house open, an act, or a stop. */
export interface RunBarSegment {
  uuid: string
  tone: 'house' | 'act' | 'stop'
  /** Where it starts and how wide it is, each a fraction of the run. */
  from: number
  width: number
}

export interface RunBar {
  segments: RunBarSegment[]
  /** Each scene's start, a fraction of the run. */
  sceneTicks: number[]
  /** The booked curtain, a fraction of the run; null unbooked or outside it. */
  curtainAt: number | null
}

/** [run] as a bar from its Start to its end (or now): house, acts and stops, scenes as ticks. */
export function runBar(run: ShowRun, nowMs: number): RunBar {
  const start = ms(run.startedAt)
  const span = Math.max(1, runEndMs(run, nowMs) - start)
  const at = (t: number) => Math.min(1, Math.max(0, (t - start) / span))
  const segments: RunBarSegment[] = []
  const sceneTicks: number[] = []
  for (const m of run.marks) {
    if (m.kind === 'SCENE') {
      sceneTicks.push(at(ms(m.startedAt)))
      continue
    }
    if (m.kind === 'PHASE' && m.phase === 'DOWN') continue
    const tone = m.kind === 'STOP' ? 'stop' : m.phase === 'ACT' ? 'act' : 'house'
    const from = at(ms(m.startedAt))
    segments.push({ uuid: m.uuid, tone, from, width: Math.max(0, at(markEndMs(m, run, nowMs)) - from) })
  }
  const curtain = run.curtainAt != null ? (ms(run.curtainAt) - start) / span : null
  return { segments, sceneTicks, curtainAt: curtain != null && curtain >= 0 && curtain <= 1 ? curtain : null }
}

/**
 * What a phase or scene is matched by across runs: its bookmark's uuid, so a renamed or moved
 * bookmark still matches; an act with no bookmark by its title; a pre-show or interval by its
 * place among its kind, the second interval with the second.
 */
function markKeys(run: ShowRun): Map<string, string> {
  const keys = new Map<string, string>()
  const seen: Partial<Record<ShowPhase, number>> = {}
  let lastPhase: ShowPhase | null = null
  for (const m of run.marks) {
    if (m.kind !== 'PHASE') {
      if (m.kind === 'SCENE') keys.set(m.uuid, m.bookmarkUuid != null ? `SCENE:${m.bookmarkUuid}` : `SCENE:title:${m.title ?? ''}`)
      continue
    }
    const phase = m.phase ?? 'ACT'
    // A phase resumed after a stop is a second mark of the phase before the stop: the same one.
    if (phase !== lastPhase) seen[phase] = (seen[phase] ?? 0) + 1
    lastPhase = phase
    if (phase === 'DOWN') continue
    if (phase === 'ACT') keys.set(m.uuid, m.bookmarkUuid != null ? `ACT:${m.bookmarkUuid}` : `ACT:title:${m.title ?? ''}`)
    else keys.set(m.uuid, `${phase}:${seen[phase]}`)
  }
  return keys
}

/** Each matched phase's and scene's length in [run], an act split by a stop summed. */
function lengthsByKey(run: ShowRun, nowMs: number): Map<string, number> {
  const keys = markKeys(run)
  const lengths = new Map<string, number>()
  for (const m of run.marks) {
    const key = keys.get(m.uuid)
    if (key != null) lengths.set(key, (lengths.get(key) ?? 0) + markLengthMs(m, run, nowMs))
  }
  return lengths
}

/**
 * The average length of each phase and scene over the previews and performances that came down,
 * [except] left out so a run is never measured against itself.
 */
export function runAverages(runs: readonly ShowRun[], except?: string): Map<string, number> {
  const sums = new Map<string, { total: number; n: number }>()
  for (const run of runs) {
    if (run.uuid === except || !AVERAGED_KINDS.has(run.kind) || run.endedBy !== 'DOWN') continue
    for (const [key, length] of lengthsByKey(run, 0)) {
      const s = sums.get(key) ?? { total: 0, n: 0 }
      sums.set(key, { total: s.total + length, n: s.n + 1 })
    }
  }
  return new Map([...sums].map(([key, { total, n }]) => [key, total / n]))
}

/** One row of the report's table: a phase, a stop, or a scene under its act. */
export interface RunReportRow {
  uuid: string
  kind: ShowRunMark['kind']
  phase: ShowPhase | null
  name: string
  cueNumber: string | null
  startedAtMs: number
  lengthMs: number
  /** Still running. */
  open: boolean
  /** The previews' and performances' average for the same phase or scene; null without one. */
  averageMs: number | null
  /**
   * On the last row of its phase or scene, what is set against the average: every row of it summed,
   * so an act split by a stop is measured whole. Null on the rows before.
   */
  measuredMs: number | null
  /** The act a scene sits under, by its row's uuid. */
  actUuid: string | null
}

const PHASE_NAMES: Record<ShowPhase, string> = { PRE_SHOW: 'Pre-show', ACT: 'Act', INTERVAL: 'Interval', DOWN: 'Down' }

function rowName(m: ShowRunMark): string {
  if (m.kind === 'STOP') return 'Stop'
  const titled = m.label != null && m.label !== '' && m.title != null ? `${m.label} ${m.title}` : m.title
  if (m.kind === 'SCENE') return titled ?? 'Scene'
  if (m.phase === 'ACT') return m.title ?? 'Act'
  return PHASE_NAMES[m.phase ?? 'ACT']
}

/**
 * [run]'s rows in the order they opened, each scene under the act open when it began, each row
 * against [averages] (`runAverages`). An act resumed after a stop is a second row of the same name,
 * as the desk keeps it, and the act is measured whole on that row.
 */
export function runReportRows(run: ShowRun, averages: ReadonlyMap<string, number>, nowMs: number): RunReportRow[] {
  const keys = markKeys(run)
  const lengths = lengthsByKey(run, nowMs)
  const last = new Map<string, string>()
  for (const m of run.marks) {
    const key = keys.get(m.uuid)
    if (key != null) last.set(key, m.uuid)
  }
  let act: string | null = null
  return run.marks.map((m) => {
    if (m.kind === 'PHASE') act = m.phase === 'ACT' ? m.uuid : null
    const key = keys.get(m.uuid)
    return {
      uuid: m.uuid,
      kind: m.kind,
      phase: m.phase ?? null,
      name: rowName(m),
      cueNumber: m.cueNumber ?? null,
      startedAtMs: ms(m.startedAt),
      lengthMs: markLengthMs(m, run, nowMs),
      open: m.endedAt == null && !(m.kind === 'PHASE' && m.phase === 'DOWN'),
      averageMs: key != null ? (averages.get(key) ?? null) : null,
      measuredMs: key != null && last.get(key) === m.uuid ? (lengths.get(key) ?? null) : null,
      actUuid: m.kind === 'SCENE' ? act : null,
    }
  })
}

/** A length against its average: `+1:12`, `−0:40`. */
export function againstAverage(lengthMs: number, averageMs: number): string {
  const d = lengthMs - averageMs
  return `${d < 0 ? '−' : '+'}${formatCountdown(Math.abs(d))}`
}

const CSV_HEADER = [
  'run',
  'type',
  'date',
  'started',
  'ended by',
  'curtain',
  'row',
  'phase',
  'label',
  'title',
  'cue',
  'up',
  'down',
  'length',
] as const

/** Quoted where it must be, and text a spreadsheet would read as a formula made inert with `'`. */
function csvCell(value: string): string {
  const safe = /^[=+\-@\t\r]/.test(value) ? `'${value}` : value
  return /[",\n\r]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe
}

/** Local `yyyy-mm-dd`. */
function isoDate(t: number): string {
  const d = new Date(t)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

/** *Export all runs (CSV)*: a header, then one row per run and phase, stop or scene, in local time. */
export function runsCsv(runs: readonly ShowRun[], nowMs: number): string {
  const lines = [CSV_HEADER.join(',')]
  for (const run of runs) {
    const started = ms(run.startedAt)
    const head = [
      run.uuid,
      runKindLabel(run.kind),
      isoDate(started),
      formatClock(started),
      run.endedBy == null ? '' : run.endedBy === 'DOWN' ? 'Down' : 'Stop',
      run.curtainAt != null ? formatClock(ms(run.curtainAt), false) : '',
    ]
    for (const m of run.marks) {
      const isDown = m.kind === 'PHASE' && m.phase === 'DOWN'
      const row = [
        ...head,
        m.kind === 'STOP' ? 'Stop' : m.kind === 'SCENE' ? 'Scene' : 'Phase',
        m.phase != null ? PHASE_NAMES[m.phase] : '',
        m.label ?? '',
        m.title ?? '',
        m.cueNumber ?? '',
        formatClock(ms(m.startedAt)),
        isDown || m.endedAt == null ? '' : formatClock(ms(m.endedAt)),
        isDown ? '' : formatDuration(markLengthMs(m, run, nowMs)),
      ]
      lines.push(row.map(csvCell).join(','))
    }
  }
  return `${lines.join('\r\n')}\r\n`
}

/** The run list, or one run's report. */
export function showRunsPath(projectId: number, runUuid?: string): string {
  return `/projects/${projectId}/show/runs${runUuid != null ? `/${runUuid}` : ''}`
}
