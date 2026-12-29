#!/usr/bin/env node
// The soak harness (docs/testing-engineering.md §"The soak harness"). It
// starts desks on copies of a data folder, presses GOs through REST, OSC and a pretend X-Touch, and
// times each to the first Art-Net frame its stack's probe channel answers in.
//
//   node scripts/soak/soak.mjs --project "Sleeping Beauty" [--source <lighting7.db>] [--stacks "Act 1,Act 2"]
//       [--scenarios warm,edit,...] [--doors rest,osc,xtouch] [--runs 3] [--seconds 60] [--starts 5]
//       [--build name=path/to/lighting7.jar ...] [--java <java>] [--work <dir>] [--soak <minutes>] [--json <file>]
//   node scripts/soak/soak.mjs --report <results.json>     the report of an earlier run again
//
// The source database is only read, through SQLite's backup. Each desk runs on a copy whose universes
// all unicast to 127.0.0.1, with no sync remote but a bare repo the harness makes, no cloud, no
// Sentry and ports of its own. Nothing else on the machine may hold 127.0.0.1:6454 while it runs.

import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { join, resolve } from 'node:path'
import { parseArgs } from 'node:util'
import { Capture, msBetween } from './lib/capture.mjs'
import { SOAK_PASSWORD, copyDatabase, copyPrepared, writeLocalConf } from './lib/copy.mjs'
import { Desk, freeTcpPort, freeUdpPort } from './lib/desk.mjs'
import { OscDoor, SurfaceDoor } from './lib/doors.mjs'
import { applyProbes, cueEntries, planProbes } from './lib/probe.mjs'
import { comparisonMarkdown, scenarioMarkdown, soakMarkdown, summariseSamples } from './lib/report.mjs'
import { goControls, rankStacks } from './lib/roles.mjs'
import { RUNNERS, Run, SCENARIOS } from './lib/scenarios.mjs'
import { SyncRuns, deskDelta, labelSyncs, markDuringSync } from './lib/stats.mjs'

const REPO = resolve(import.meta.dirname, '../..')
const SURFACE_TYPE = 'x-touch-compact-standard'
/** How often a sync scenario reads the desk's sync runs, of which the desk keeps the last 64. */
const SYNC_RUNS_EVERY_MS = 10_000

const { values: args } = parseArgs({
  options: {
    project: { type: 'string' },
    source: { type: 'string', default: join(homedir(), 'Library/Application Support/lighting7/lighting7.db') },
    stacks: { type: 'string' },
    scenarios: { type: 'string', default: SCENARIOS.join(',') },
    doors: { type: 'string', default: 'rest,osc,xtouch' },
    runs: { type: 'string', default: '3' },
    seconds: { type: 'string', default: '60' },
    starts: { type: 'string', default: '5' },
    build: { type: 'string', multiple: true },
    java: { type: 'string', default: process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin/java') : 'java' },
    work: { type: 'string' },
    soak: { type: 'string' },
    json: { type: 'string' },
    report: { type: 'string' },
  },
})

if (args.report) {
  const saved = JSON.parse(readFileSync(args.report, 'utf8'))
  for (const [name, results] of Object.entries(saved.byScenario)) console.log(scenarioMarkdown(name, results))
  if (saved.builds.length > 1) console.log(comparisonMarkdown(saved.byScenario, saved.builds.map((b) => b.name)))
  if (saved.args.soak) console.log(soakMarkdown(saved.raw[0].samples, saved.raw[0].gauges))
  process.exit(0)
}
if (!args.project) throw new Error('--project names the show to run')

const builds = (args.build ?? [`current=${join(REPO, 'build/libs/lighting7.jar')}`]).map((b) => {
  const [name, ...rest] = b.split('=')
  const jar = resolve(rest.join('='))
  if (!existsSync(jar)) throw new Error(`No jar at ${jar} for build ${name}`)
  return { name, jar }
})
const scenarios = args.scenarios.split(',').map((s) => s.trim())
for (const s of scenarios) if (!SCENARIOS.includes(s)) throw new Error(`No scenario ${s}; there are ${SCENARIOS.join(', ')}`)
const doors = args.doors.split(',').map((d) => d.trim())
const work = resolve(args.work ?? join(REPO, 'build/soak', new Date().toISOString().replace(/[:.]/g, '-')))
const log = (m) => console.error(`[${new Date().toISOString().slice(11, 19)}] ${m}`)

/** Starts a desk for `build` on a fresh copy at `dir`, signed in, OSC listening for the harness with replies on. */
async function startDesk(build, dir, { prepared }) {
  if (prepared) await copyPrepared(prepared, dir)
  const httpPort = await freeTcpPort()
  const surfacePort = await freeUdpPort()
  writeLocalConf(dir, { httpPort, surfacePort, scriptCache: join(work, 'script-cache', build.name) })
  const desk = new Desk({ jar: build.jar, java: args.java, dataDir: dir, httpPort })
  desk.surfacePort = surfacePort
  desk.start()
  try {
    desk.readyMs = await desk.ready()
  } catch (e) {
    await desk.stop()
    throw e
  }
  return desk
}

async function signIn(desk, username, oscPort) {
  await desk.login(username, SOAK_PASSWORD)
  await desk.api('PUT', '/install/osc', {
    enabled: true,
    bindAddress: '127.0.0.1',
    port: oscPort,
    senders: [{ name: 'Soak harness', address: '127.0.0.1', replies: true }],
  })
}

/** The show as the harness drives it: the project, the stacks under test with their probes and controls, and the surface's roles. */
async function readShow(desk, plan) {
  const { id } = await desk.api('GET', '/projects/current')
  const all = (await desk.api('GET', `/projects/${id}/cue-stacks`)).filter((s) => s.type === 'STACK')
  const patches = await desk.api('GET', `/projects/${id}/patches`)
  const bindings = (await desk.api('GET', `/projects/${id}/surface-bindings`)).filter((b) => b.deviceTypeKey === SURFACE_TYPE)
  const type = (await desk.api('GET', '/control-surface-types')).find((t) => t.typeKey === SURFACE_TYPE)
  const ranked = rankStacks(bindings, type, all, patches)
  let chosen
  if (args.stacks) {
    chosen = args.stacks.split(',').map((name) => {
      const s = all.find((x) => x.name === name.trim())
      if (!s) throw new Error(`No stack named ${name}`)
      return s
    })
  } else if (plan) {
    chosen = plan.probes.map((p) => all.find((s) => s.id === p.stackId))
  } else {
    // The second stack is started by its own GO, never the show's, so the playhead stays on the first.
    const first = ranked[0]?.stack ?? [...all].sort((a, b) => cueEntries(b).length - cueEntries(a).length)[0]
    const busk = (s) => s.id !== first.id && !s.inRunningOrder && cueEntries(s).length
    const second =
      ranked.find((r) => busk(r.stack))?.stack ?? all.filter(busk).sort((a, b) => cueEntries(b).length - cueEntries(a).length)[0]
    chosen = second ? [first, second] : [first]
  }
  const lead = ranked.find((r) => r.stack.id === chosen[0].id)
  const stacks = chosen.map((s, i) => {
    const probe = plan?.probes.find((p) => p.stackId === s.id)
    const inRunningOrder = i === 0 && s.inRunningOrder
    return {
      id: s.id,
      uuid: s.uuid,
      name: s.name,
      entries: s.cues,
      cues: s.cues,
      probeKey: probe ? `${probe.subnet}.${probe.universe}:${probe.channel}` : null,
      goControls: goControls(bindings, type, { ...s, inRunningOrder }),
      inRunningOrder,
    }
  })
  const crossTo = all.find((s) => s.inRunningOrder && s.id !== stacks[0].id && cueEntries(s).length) ?? null
  // What another desk changes: cues past the few a scenario edits here, so the two never conflict.
  const editedHere = new Set(cueEntries(stacks[0]).slice(0, 3).map((e) => e.cueUuid))
  const spareCues = [...new Set(all.flatMap(cueEntries).map((e) => e.cueUuid))].filter((uuid) => uuid && !editedHere.has(uuid))
  const venueId = (await desk.api('GET', `/projects/${id}`)).venue?.id ?? null
  return { id, stacks, crossTo, spareCues, venueId, all, patches, type, roles: lead?.roles ?? { bank: null, fader: null, flash: null } }
}

/** Waits until the desk has opened the pretend surface. */
async function surfaceAttached(desk) {
  const deadline = Date.now() + 30_000
  while (Date.now() < deadline) {
    const perf = await desk.api('GET', '/perf/midi-latency')
    if (perf.ports.length) return
    await new Promise((done) => setTimeout(done, 100))
  }
  throw new Error('The desk never opened the pretend X-Touch')
}

/** One desk for one scenario (or a soak): start, sign in, run, read the desk's figures, stop. */
async function runOne(build, name, n, ctx) {
  const dir = join(work, 'runs', build.name, `${name}-${n}`)
  log(`${build.name}: ${name} ${n}`)
  const desk = await startDesk(build, dir, ctx)
  const osc = await OscDoor.open(ctx.oscPort)
  let surface
  let reader
  try {
    await signIn(desk, ctx.username, ctx.oscPort)
    const show = await readShow(desk, ctx.plan)
    await desk.api('PUT', `/projects/${show.id}/grand-master`, { level: 100 })
    surface = await SurfaceDoor.open(desk.surfacePort, show.type)
    await surfaceAttached(desk)
    ctx.capture.watch(show.stacks.map((s) => s.probeKey))
    const run = new Run({ desk, capture: ctx.capture, osc, surface, projectId: show.id, stacks: show.stacks, crossTo: show.crossTo, spareCues: show.spareCues, venueId: show.venueId, roles: show.roles, doors, log })
    await ctx.capture.frames(true)
    const before = await desk.perf()
    const runs = new SyncRuns(before)
    if (name.startsWith('sync')) reader = setInterval(() => desk.perf().then((perf) => runs.add(perf), () => {}), SYNC_RUNS_EVERY_MS)
    const gauges = []
    if (name === 'soak') await soak(run, desk, dir, gauges)
    else await RUNNERS[name](run, { seconds: Number(args.seconds), workDir: join(dir, 'sync') })
    const after = await desk.perf()
    runs.add(after)
    const syncRuns = runs.all
    if (run.syncWindows) markDuringSync(run.samples, labelSyncs(syncRuns, run.syncWindows, show.venueId), run.startedEpochMs)
    return { samples: run.samples, desk: deskDelta(before, after), frames: await ctx.capture.frames(), problems: desk.logProblems(), syncRuns, gauges }
  } finally {
    clearInterval(reader)
    surface?.close()
    osc.close()
    await desk.stop()
  }
}

/** The first GO after a start, `starts` times: a fresh desk each time, the GO pressed as soon as it is ready. */
async function firstGo(build, n, ctx) {
  const samples = []
  const problems = { errors: 0, sqliteBusy: 0 }
  for (let s = 1; s <= Number(args.starts); s++) {
    const dir = join(work, 'runs', build.name, `first-go-${n}-${s}`)
    log(`${build.name}: first-go ${n}.${s}`)
    const desk = await startDesk(build, dir, ctx)
    const osc = await OscDoor.open(ctx.oscPort)
    let surface
    try {
      // Before the GO come only a sign-in (with the OSC door, its PUT of the OSC listener) and the poll
      // of `/perf/midi-latency` that waits for the surface: the show was read from the prepared copy, so
      // no REST read runs any of the GO's code first.
      const show = ctx.show
      const stack = show.stacks.find((x) => x.goControls.has(null)) ?? show.stacks[0]
      const door = doors.includes('xtouch') && stack.goControls.size ? 'xtouch' : doors[0]
      if (door === 'osc') await signIn(desk, ctx.username, ctx.oscPort)
      else await desk.login(ctx.username, SOAK_PASSWORD)
      surface = await SurfaceDoor.open(desk.surfacePort, show.type)
      await surfaceAttached(desk)
      ctx.capture.watch(show.stacks.map((x) => x.probeKey))
      const run = new Run({ desk, capture: ctx.capture, osc, surface, projectId: show.id, stacks: show.stacks, crossTo: show.crossTo, spareCues: show.spareCues, venueId: show.venueId, roles: show.roles, doors, log })
      const press = await run.sendGo(door, stack)
      const change = await ctx.capture.nextChange(stack.probeKey, press.at, 5000)
      await press.done
      samples.push({ kind: 'go', door, stack: stack.name, ms: change ? msBetween(press.at, change.at) : null, at: 0, readyMs: desk.readyMs })
      const p = desk.logProblems()
      problems.errors += p.errors
      problems.sqliteBusy += p.sqliteBusy
    } finally {
      surface?.close()
      osc.close()
      await desk.stop()
    }
  }
  return { samples, desk: {}, problems }
}

/** Every scenario but the first GO and the syncs in turn on one desk until `--soak` minutes are up, with heap, threads and WAL every 30 s. */
async function soak(run, desk, dir, gauges) {
  const end = Date.now() + Number(args.soak) * 60_000
  const mix = scenarios.filter((s) => s !== 'first-go' && !s.startsWith('sync'))
  const sampler = setInterval(async () => {
    try {
      const perf = await desk.perf()
      const walPath = join(dir, 'lighting7.db-wal')
      gauges.push({ at: msBetween(run.started, process.hrtime.bigint()), heap: perf.heapUsedBytes, threads: perf.threads, wal: existsSync(walPath) ? statSync(walPath).size : 0 })
    } catch {}
  }, 30_000)
  try {
    for (let i = 0; Date.now() < end; i++) {
      await RUNNERS[mix[i % mix.length]](run, { seconds: Math.min(Number(args.seconds), Math.max(5, (end - Date.now()) / 1000)) })
      run.capture.forget(process.hrtime.bigint() - 60_000_000_000n)
    }
  } finally {
    clearInterval(sampler)
  }
}

async function main() {
  mkdirSync(work, { recursive: true })
  log(`Work folder ${work}`)
  const capture = await Capture.open()
  const oscPort = await freeUdpPort()
  const ctx = { capture, oscPort }
  try {
    // One prepared copy, probes patched by the first build's desk; every run copies it afresh.
    const prepared = join(work, 'prepared')
    ctx.username = await copyDatabase(args.source, prepared, { project: args.project })
    log('Preparing the copy: probes and cue rows')
    const desk = await startDesk(builds[0], prepared, ctx)
    try {
      await signIn(desk, ctx.username, oscPort)
      const show = await readShow(desk, null)
      const plan = planProbes(show.stacks, show.patches)
      await applyProbes(desk, show.id, plan)
      // Every copy then starts with the playhead on the first stack and nothing live, so the show's GO
      // is the first stack's first cue.
      await desk.api('PUT', `/projects/${show.id}/grand-master`, { level: 100 })
      if (show.stacks[0].inRunningOrder) {
        await desk.api('POST', `/projects/${show.id}/show/go-to`, { stackId: show.stacks[0].id, mode: 'STANDBY' })
        await desk.api('POST', `/projects/${show.id}/cue-stacks/${show.stacks[0].id}/deactivate`, { snap: true })
      }
      ctx.plan = plan
      ctx.show = await readShow(desk, plan)
      writeFileSync(join(work, 'probes.json'), JSON.stringify(plan, null, 2))
      log(`Probes: ${plan.probes.map((p) => `${show.stacks.find((s) => s.id === p.stackId).name} → ${p.subnet}.${p.universe}:${p.channel}`).join(', ')}`)
    } finally {
      await desk.stop()
    }
    ctx.prepared = prepared

    const byScenario = {}
    const raw = []
    const list = args.soak ? ['soak'] : scenarios
    for (const name of list) {
      byScenario[name] = {}
      for (let n = 1; n <= (args.soak ? 1 : Number(args.runs)); n++) {
        for (const build of builds) {
          const result = name === 'first-go' ? await firstGo(build, n, ctx) : await runOne(build, name, n, ctx)
          raw.push({ build: build.name, scenario: name, run: n, ...result })
        }
      }
      for (const build of builds) {
        const mine = raw.filter((r) => r.build === build.name && r.scenario === name)
        byScenario[name][build.name] = {
          summary: summariseSamples(mine.flatMap((r) => r.samples)),
          perRun: mine.map((r) => summariseSamples(r.samples)),
          desk: mine.at(-1)?.desk,
          frames: mine.at(-1)?.frames,
          problems: mine.reduce((p, r) => ({ errors: p.errors + (r.problems?.errors ?? 0), sqliteBusy: p.sqliteBusy + (r.problems?.sqliteBusy ?? 0) }), { errors: 0, sqliteBusy: 0 }),
          syncRuns: mine.flatMap((r) => r.syncRuns ?? []),
        }
      }
      console.log(scenarioMarkdown(name, byScenario[name]))
      writeFileSync(resolve(args.json ?? join(work, 'results.json')), JSON.stringify({ args, builds, byScenario, raw }, null, 2))
    }
    if (builds.length > 1) console.log(comparisonMarkdown(byScenario, builds.map((b) => b.name)))
    if (args.soak) console.log(soakMarkdown(raw[0].samples, raw[0].gauges))
    const out = resolve(args.json ?? join(work, 'results.json'))
    writeFileSync(out, JSON.stringify({ args, builds, byScenario, raw }, null, 2))
    log(`Results: ${out}`)
  } finally {
    await capture.close()
  }
}

await main()
