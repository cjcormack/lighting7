// The report: per build and scenario, the light and act times by kind and door, with the desk's own
// figures beside them. Two builds are set side by side.

import { summarise, summariseSyncRuns, within, windows } from './stats.mjs'

const fmt = (x) => (x == null ? '–' : x >= 100 ? x.toFixed(0) : x.toFixed(1))
const signed = (x) => `${x < 0 ? '' : '+'}${x.toFixed(1)}`
const pct = (x) => (x == null ? '–' : `${Math.round(x * 100)}%`)

/** What each kind of sample is, in the report's words. */
export const KIND_LABELS = {
  go: 'GO, to changed Art-Net',
  fader: 'Fader behind a GO, until its channel moves',
  flash: 'Flash or pad behind a GO, until the desk answers on its LED',
  'other-go': "Another stack's GO behind a GO, to its probe",
  'edit-save': 'Cue edit saved (REST round trip)',
  crossing: "Show go-to, which writes the playhead (REST round trip)",
  'screen-read': 'Screen read (REST round trip)',
  sync: 'Manual sync (REST round trip)',
}

/** The figures of one build's samples for one scenario: per kind, all doors and each door. */
export function summariseSamples(samples) {
  const out = {}
  for (const kind of new Set(samples.map((s) => s.kind))) {
    const of = samples.filter((s) => s.kind === kind)
    const timed = of.filter((s) => s.ms != null).map((s) => s.ms)
    const byDoor = {}
    for (const door of new Set(of.map((s) => s.door))) {
      byDoor[door] = summarise(of.filter((s) => s.door === door && s.ms != null).map((s) => s.ms))
    }
    const entry = { ...summarise(timed), missed: of.length - timed.length, byDoor }
    if (kind === 'go') {
      entry.within55 = within(timed, 55)
      entry.within20 = within(timed, 20)
    }
    if (of.some((s) => s.duringSync)) {
      entry.duringSync = summarise(of.filter((s) => s.duringSync && s.ms != null).map((s) => s.ms))
      entry.outsideSync = summarise(of.filter((s) => !s.duringSync && s.ms != null).map((s) => s.ms))
      entry.bySync = {}
      for (const label of new Set(of.map((s) => s.duringSync).filter(Boolean))) {
        entry.bySync[label] = summarise(of.filter((s) => s.duringSync === label && s.ms != null).map((s) => s.ms))
      }
    }
    out[kind] = entry
  }
  return out
}

/** The desk figures the report names: the snap-write wait (D7), the writer's queue, and the surface's input queue. */
const DESK_FIGURES = [
  ['dmx.apply.wait', 'Snap-write wait inside apply() (D7)'],
  ['db.connection.wait', "Wait for the writer"],
  ['midi.queue_wait', 'Surface input queue wait'],
  ['midi.latency:ingressButton', 'Surface press handled'],
  ['midi.latency:ingressButtonToCue', '  until its cue was on stage'],
  ['midi.latency:ingressButtonAfterCue', '  after its cue was on stage'],
  ['midi.latency:ingressContinuous', 'Surface fader handled'],
  ['midi.latency:egressLedSent', 'Surface light, queued to sent'],
  ['midi.latency:egressMotorSent', 'Surface motor, queued to sent'],
]

function line(label, s) {
  return `| ${label} | ${s.n} | ${fmt(s.p50)} | ${fmt(s.p95)} | ${fmt(s.worst)} |`
}

/** Markdown for one scenario's results, every build's runs pooled. */
export function scenarioMarkdown(name, results) {
  const out = [`### ${name}`, '']
  for (const [build, r] of Object.entries(results)) {
    if (Object.keys(results).length > 1) out.push(`**${build}**`, '')
    out.push('| Figure | n | p50 ms | p95 ms | worst ms |', '|---|---|---|---|---|')
    for (const [kind, s] of Object.entries(r.summary)) {
      out.push(line(KIND_LABELS[kind] ?? kind, s))
      for (const [door, d] of Object.entries(s.byDoor)) if (Object.keys(s.byDoor).length > 1) out.push(line(`  via ${door}`, d))
      if (s.missed) out.push(`| ${KIND_LABELS[kind] ?? kind}: no answer within 3 s | ${s.missed} | | | |`)
      if (s.duringSync) {
        out.push(line(`  during a sync`, s.duringSync))
        for (const [label, d] of Object.entries(s.bySync ?? {})) out.push(line(`    ${label}`, d))
        out.push(line(`  outside a sync`, s.outsideSync))
      }
    }
    for (const [key, label] of DESK_FIGURES) {
      const d = r.desk?.[key]
      if (d?.count) out.push(`| ${label} (desk, last run, p99 ${fmt(d.p99)}) | ${d.count} | ${fmt(d.p50)} | ${fmt(d.p95)} | ${d.worstApprox ? '≤' : ''}${fmt(d.worst)} |`)
    }
    const presses = r.desk?.counts?.['surface.presses']
    if (presses) out.push('', `Writer taken per surface press (desk, last run): ${fmt(r.desk.counts['surface.press.writer_takes'] / presses)} over ${presses} presses.`)
    if (r.summary.go) out.push('', `GOs within 55 ms: ${pct(r.summary.go.within55)}.`)
    if (r.perRun?.length > 1 && r.summary.go) {
      const p95s = r.perRun.map((p) => p.go?.p95)
      const spread = Math.max(...p95s) - Math.min(...p95s)
      out.push('', `GO p95 by run: ${p95s.map(fmt).join(' / ')} ms (spread ${fmt(spread)} ms${spread > 10 ? ', over the 10 ms two runs should agree within' : ''}).`)
    }
    if (r.desk?.['dmx.apply.wait']?.worst > 20) out.push('', '**A snap write waited over 20 ms: D7 reopens.**')
    if (r.problems?.errors || r.problems?.sqliteBusy) out.push('', `Desk log: ${r.problems.errors} ERROR lines, ${r.problems.sqliteBusy} SQLITE_BUSY.`)
    if (r.frames) out.push('', `Longest gap between Art-Net frames: ${Object.entries(r.frames).map(([u, f]) => `${u} ${fmt(f.worstGapMs)} ms`).join(', ')}.`)
    const beside = Object.entries(r.summary).filter(([, s]) => s.duringSync?.n && s.outsideSync.n)
    if (beside.length) {
      out.push('', `p95 during a sync, less p95 outside one: ${beside.map(([kind, s]) => `${kind} ${signed(s.duringSync.p95 - s.outsideSync.p95)} ms`).join(', ')}.`)
    }
    if (r.syncRuns?.length) {
      out.push('', '| Sync runs | n | outcomes | p50 ms | worst ms | writer held at most, by phase (ms) |', '|---|---|---|---|---|---|')
      for (const [label, s] of Object.entries(summariseSyncRuns(r.syncRuns))) {
        const outcomes = Object.entries(s.outcomes).map(([o, n]) => `${o} ${n}`).join(', ')
        const holds = Object.entries(s.holds).map(([phase, ms]) => `${phase} ${fmt(ms)}`).join(', ')
        out.push(`| ${label} | ${s.n} | ${outcomes} | ${fmt(s.p50)} | ${fmt(s.worst)} | ${holds} |`)
      }
    }
    out.push('')
  }
  return out.join('\n')
}

/** Two builds' headline figures side by side, scenario by scenario. */
export function comparisonMarkdown(byScenario, builds) {
  const out = ['## Side by side', '', `| Scenario · figure | ${builds.map((b) => `${b} p50 / p95 / worst`).join(' | ')} |`, `|---|${builds.map(() => '---').join('|')}|`]
  for (const [scenario, results] of Object.entries(byScenario)) {
    const kinds = new Set(Object.values(results).flatMap((r) => Object.keys(r.summary)))
    for (const kind of kinds) {
      const cells = builds.map((b) => {
        const s = results[b]?.summary?.[kind]
        return s ? `${fmt(s.p50)} / ${fmt(s.p95)} / ${fmt(s.worst)}` : '–'
      })
      out.push(`| ${scenario} · ${kind} | ${cells.join(' | ')} |`)
    }
  }
  return out.join('\n')
}

/** A soak's GOs and desk samples by ten-minute window. */
export function soakMarkdown(samples, gauges, windowMs = 600_000) {
  const out = ['## By ten minutes', '', '| From min | GOs | p50 ms | p95 ms | worst ms |', '|---|---|---|---|---|']
  for (const w of windows(samples.filter((s) => s.kind === 'go' && s.ms != null), windowMs)) {
    out.push(`| ${w.fromMs / 60_000} | ${w.n} | ${fmt(w.p50)} | ${fmt(w.p95)} | ${fmt(w.worst)} |`)
  }
  if (gauges.length) {
    out.push('', '| Min | heap MB | threads | WAL MB |', '|---|---|---|---|')
    for (const g of gauges.filter((_, i) => i % 20 === 0 || i === gauges.length - 1)) {
      out.push(`| ${(g.at / 60_000).toFixed(0)} | ${(g.heap / 2 ** 20).toFixed(0)} | ${g.threads} | ${(g.wal / 2 ** 20).toFixed(1)} |`)
    }
  }
  return out.join('\n')
}
