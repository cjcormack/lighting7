import type { ShowPhase, ShowRun, ShowRunKind, ShowRunMark, ShowTimeActBoundary, ShowTimeState } from '@/api/showTimeApi'
import { markerMatches } from '@/lib/promptBook/bookmarks'

/**
 * Show time drawn from the desk's clock (lighting7 show-time plan D2, D15, §4): what the chip and
 * its panel say at a moment, from a `showTime.state` already anchored to this browser's clock. The
 * phase and its labels are the desk's (P2); this only counts.
 */

/** The run types in the select's order, with their words (D11). */
export const RUN_KINDS: readonly { kind: ShowRunKind; label: string }[] = [
  { kind: 'PERFORMANCE', label: 'Performance' },
  { kind: 'PREVIEW', label: 'Preview' },
  { kind: 'DRESS', label: 'Dress rehearsal' },
  { kind: 'TECH', label: 'Tech run' },
  { kind: 'OTHER', label: 'Other' },
]

export function runKindLabel(kind: ShowRunKind): string {
  return RUN_KINDS.find((k) => k.kind === kind)?.label ?? kind
}

/**
 * How the show half reads: counting an act up (`up`), the house open down to a target (`down`),
 * past that target (`over`), the total at Down (`done`), running between phases (`running`), or the
 * show stopped.
 */
export type ShowTimeTone = 'stopped' | 'running' | 'up' | 'down' | 'over' | 'done'

/** Green counting up, blue counting down, amber over, grey at Down and while stopped (§4). */
export const TONE_CLASS: Record<ShowTimeTone, string> = {
  running: 'text-foreground',
  up: 'text-green-600 dark:text-green-400',
  down: 'text-blue-600 dark:text-blue-300',
  over: 'text-amber-600 dark:text-amber-400',
  done: 'text-muted-foreground',
  stopped: 'text-muted-foreground',
}

export interface ShowTimeReadout {
  tone: ShowTimeTone
  /** *Pre-show*, the act's title, *Interval*, *Down*; *Show* while stopped or between phases. */
  phaseName: string
  /** The phase as the narrowest chip says it: *Pre*, *A1*, *Int*, *Down*. */
  phaseShort: string
  /** A countdown's target, *Act 2*. */
  target: string | null
  /** The figure: `0:42:10`, `8:31`, `2:41:00`; dashes while stopped, *On* between phases. */
  value: string
  /** The figure with its sign, for the narrower rungs: `−8:31`, `+2:14`. */
  signedValue: string
  /** The widest rung's words: `0:42:10`, `Act 2 in 8:31`, `Act 2 +2:14`, `2:41:00 total`. */
  full: string
  /** Both halves in words, for the tooltip and the aria label. */
  spoken: string
}

export const STOPPED_FIGURE = '–:––:––'

const pad = (n: number) => String(n).padStart(2, '0')

/** `h:mm:ss` of whole seconds. */
export function formatDuration(ms: number): string {
  const s = Math.max(0, Math.floor(ms / 1000))
  return `${Math.floor(s / 3600)}:${pad(Math.floor(s / 60) % 60)}:${pad(s % 60)}`
}

/** `m:ss`, or `h:mm:ss` from an hour: a countdown's figure. */
export function formatCountdown(ms: number): string {
  const s = Math.max(0, Math.floor(ms / 1000))
  return s >= 3600 ? formatDuration(s * 1000) : `${Math.floor(s / 60)}:${pad(s % 60)}`
}

/** The local 24-hour time of [ms]: `20:14:22`, or `20:14` without seconds. */
export function formatClock(ms: number, seconds = true): string {
  const d = new Date(ms)
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  return seconds ? `${hm}:${pad(d.getSeconds())}` : hm
}

/** Spoken lengths: *42 minutes 10 seconds*. */
function spokenLength(ms: number): string {
  const s = Math.max(0, Math.floor(ms / 1000))
  const h = Math.floor(s / 3600)
  const m = Math.floor(s / 60) % 60
  const parts = [h > 0 ? `${h} hour${h === 1 ? '' : 's'}` : null, m > 0 ? `${m} minute${m === 1 ? '' : 's'}` : null, `${s % 60} seconds`]
  return parts.filter((p): p is string => p != null).join(' ')
}

/** The acts in show order, once each, for an act's short name. */
export function actTitles(acts: readonly ShowTimeActBoundary[]): string[] {
  const titles: string[] = []
  for (const act of acts) if (!titles.includes(act.title)) titles.push(act.title)
  return titles
}

function actShort(title: string | null, titles: readonly string[]): string {
  const n = title == null ? -1 : titles.indexOf(title)
  if (n >= 0) return `A${n + 1}`
  return (title ?? 'Act').slice(0, 3)
}

/** Show time at [nowMs] (D2). [titles] are the show's acts in order, for *A1*. */
export function showTimeReadout(state: ShowTimeState, nowMs: number, titles: readonly string[] = []): ShowTimeReadout {
  const stopped: ShowTimeReadout = {
    tone: 'stopped',
    phaseName: 'Show',
    phaseShort: 'Show',
    target: null,
    value: STOPPED_FIGURE,
    signedValue: STOPPED_FIGURE,
    full: STOPPED_FIGURE,
    spoken: 'show stopped',
  }
  switch (state.phase) {
    case null:
      if (!state.running) return stopped
      return {
        tone: 'running',
        phaseName: 'Show',
        phaseShort: 'Show',
        target: null,
        value: 'On',
        signedValue: 'On',
        full: 'Running',
        spoken: 'show running, between phases',
      }
    case 'DOWN': {
      const value = formatDuration(state.totalMs ?? 0)
      return {
        tone: 'done',
        phaseName: 'Down',
        phaseShort: 'Down',
        target: null,
        value,
        signedValue: value,
        full: `${value} total`,
        spoken: `down, ${spokenLength(state.totalMs ?? 0)} in all`,
      }
    }
    case 'ACT': {
      const name = state.actLabel ?? 'Act'
      const elapsed = state.phaseStartedAtMs == null ? 0 : nowMs - state.phaseStartedAtMs
      const value = formatDuration(elapsed)
      return {
        tone: 'up',
        phaseName: name,
        phaseShort: actShort(state.actLabel, titles),
        target: null,
        value,
        signedValue: value,
        full: value,
        spoken: `${name}, ${spokenLength(elapsed)} in`,
      }
    }
    case 'PRE_SHOW':
    case 'INTERVAL': {
      const name = state.phase === 'PRE_SHOW' ? 'Pre-show' : 'Interval'
      const short = state.phase === 'PRE_SHOW' ? 'Pre' : 'Int'
      const target = state.targetLabel
      if (state.endsAtMs == null) {
        // Nothing booked to count down to (no curtain, no interval length): the house time counts up.
        const elapsed = state.phaseStartedAtMs == null ? 0 : nowMs - state.phaseStartedAtMs
        const value = formatDuration(elapsed)
        return { tone: 'down', phaseName: name, phaseShort: short, target, value, signedValue: value, full: value, spoken: `${name}, ${spokenLength(elapsed)} so far` }
      }
      const left = state.endsAtMs - nowMs
      const to = target ?? (state.phase === 'PRE_SHOW' ? 'Curtain' : 'End')
      if (left >= 0) {
        const value = formatCountdown(left)
        return { tone: 'down', phaseName: name, phaseShort: short, target, value, signedValue: `−${value}`, full: `${to} in ${value}`, spoken: `${name}, ${to} in ${spokenLength(left)}` }
      }
      const value = formatCountdown(-left)
      return { tone: 'over', phaseName: name, phaseShort: short, target, value, signedValue: `+${value}`, full: `${to} +${value}`, spoken: `${name}, ${spokenLength(-left)} over` }
    }
  }
}

/** One line of the panel's log and the show report: a phase, a stop, or a scene under its act. */
export interface ShowLogRow {
  uuid: string
  kind: ShowRunMark['kind']
  phase: ShowPhase | null
  name: string
  startedAtMs: number
  endedAtMs: number | null
  /** Against the booked curtain or interval, where the phase has one: `curtain 19:30 · +3:12`. */
  against: string | null
}

const PHASE_NAMES: Record<ShowPhase, string> = { PRE_SHOW: 'Pre-show', ACT: 'Act', INTERVAL: 'Interval', DOWN: 'Down' }

function markName(mark: ShowRunMark): string {
  if (mark.kind === 'STOP') return 'Stop'
  const titled = mark.label != null && mark.label !== '' && mark.title != null ? `${mark.label} ${mark.title}` : mark.title
  if (mark.kind === 'SCENE') return titled ?? 'Scene'
  if (mark.phase === 'ACT') return mark.title ?? 'Act'
  return PHASE_NAMES[mark.phase ?? 'ACT']
}

function signed(ms: number): string {
  return `${ms < 0 ? '−' : '+'}${formatCountdown(Math.abs(ms))}`
}

/** [run]'s marks as the log lists them, in the order they opened (the desk's order). */
export function showLogRows(run: ShowRun): ShowLogRow[] {
  return run.marks.map((mark) => {
    const startedAtMs = Date.parse(mark.startedAt)
    const endedAtMs = mark.endedAt != null ? Date.parse(mark.endedAt) : null
    let against: string | null = null
    if (mark.kind === 'PHASE' && mark.phase === 'PRE_SHOW' && run.curtainAt != null && endedAtMs != null) {
      const curtain = Date.parse(run.curtainAt)
      against = `curtain ${formatClock(curtain, false)} · ${signed(endedAtMs - curtain)}`
    }
    if (mark.kind === 'PHASE' && mark.phase === 'INTERVAL' && run.intervalLengthMs != null && endedAtMs != null) {
      const minutes = Math.round(run.intervalLengthMs / 60_000)
      against = `${minutes} min · ${signed(endedAtMs - startedAtMs - run.intervalLengthMs)}`
    }
    return { uuid: mark.uuid, kind: mark.kind, phase: mark.phase ?? null, name: markName(mark), startedAtMs, endedAtMs, against }
  })
}

/** The run as plain text, one line per phase, stop and scene: *Copy show report*. */
export function showReportText(run: ShowRun, nowMs: number): string {
  const started = Date.parse(run.startedAt)
  const lines = [`${runKindLabel(run.kind)} · ${new Date(started).toLocaleDateString()} · Start ${formatClock(started, false)}`]
  for (const row of showLogRows(run)) {
    if (row.kind === 'PHASE' && row.phase === 'DOWN') {
      lines.push(`Down ${formatClock(row.startedAtMs, false)}`)
      continue
    }
    const end = row.endedAtMs ?? nowMs
    const span = `${formatClock(row.startedAtMs, false)}–${row.endedAtMs != null ? formatClock(row.endedAtMs, false) : 'now'}`
    const indent = row.kind === 'SCENE' ? '  ' : ''
    lines.push(`${indent}${row.name} ${span} ${formatDuration(end - row.startedAtMs)}${row.against != null ? ` (${row.against})` : ''}`)
  }
  if (run.showReport != null && run.showReport.trim() !== '') lines.push('', run.showReport.trim())
  return lines.join('\n')
}

/** The day a run belongs to turns at 04:00 desk time (D9), here this browser's. */
const SHOW_DAY_TURNS_AT_HOUR = 4

/**
 * The instant of [hhmm] on the show day of [startedAtMs]: a curtain before 04:00 is booked on the
 * next date, as the desk books it.
 */
export function curtainOnShowDay(startedAtMs: number, hhmm: string): number | null {
  const m = /^(\d{2}):(\d{2})$/.exec(hhmm)
  if (m == null) return null
  const hours = Number(m[1])
  const minutes = Number(m[2])
  if (hours > 23 || minutes > 59) return null
  const day = new Date(startedAtMs - SHOW_DAY_TURNS_AT_HOUR * 3_600_000)
  const at = new Date(day.getFullYear(), day.getMonth(), day.getDate(), hours, minutes)
  if (hours < SHOW_DAY_TURNS_AT_HOUR) at.setDate(at.getDate() + 1)
  return at.getTime()
}

/**
 * The act *Start act now* would move to: in a pre-show or interval, or running between phases, the
 * desk's target, null when it names none; in an act the one after it by title; otherwise none.
 */
export function nextActTitle(state: ShowTimeState, acts: readonly ShowTimeActBoundary[]): string | null {
  if (state.phase === 'PRE_SHOW' || state.phase === 'INTERVAL') return state.targetLabel
  if (state.phase == null) return state.running ? state.targetLabel : null
  if (state.phase !== 'ACT' || state.actLabel == null) return null
  const titles = actTitles(acts)
  const i = titles.indexOf(state.actLabel)
  return i >= 0 ? (titles[i + 1] ?? null) : null
}

/** Where a stack draws an act's start: a divider before its first entry, or a marker that already says it. */
export interface StackActDividers {
  /** Entry id → the act whose divider goes before it. */
  before: Map<number, ShowTimeActBoundary>
  /** Marker entry id → the act it names, drawn as the act's divider instead of a second one. */
  folded: Map<number, ShowTimeActBoundary>
}

/**
 * The act boundaries of [stackId] placed in its [entries] (§4 "In the stack"). A stack marker
 * directly before the act's first entry, among the markers there, that says the act's name takes
 * the divider, as the Prompt Book's rail folds a heading into the marker under it.
 */
export function stackActDividers(
  stackId: number,
  entries: readonly { entryId: number; cueType: string; name: string }[],
  acts: readonly ShowTimeActBoundary[],
): StackActDividers {
  const before = new Map<number, ShowTimeActBoundary>()
  const folded = new Map<number, ShowTimeActBoundary>()
  for (const act of acts) {
    if (act.stackId !== stackId) continue
    const at = entries.findIndex((e) => e.entryId === act.firstActEntryId)
    if (at < 0) continue
    let marker: number | null = null
    for (let i = at - 1; i >= 0 && entries[i].cueType === 'MARKER'; i--) {
      if (markerMatches(entries[i].name, { title: act.title, label: act.label ?? null })) {
        marker = entries[i].entryId
        break
      }
    }
    if (marker != null) folded.set(marker, act)
    else before.set(act.firstActEntryId, act)
  }
  return { before, folded }
}
