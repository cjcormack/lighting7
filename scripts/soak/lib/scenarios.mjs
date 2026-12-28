// The scenarios. Each runs against one started, signed-in desk and adds
// samples to `run.samples`: `{kind, door, stack, ms, at}`, `ms` null for a press that changed nothing
// within the timeout. A GO is timed from the moment its message leaves the harness to the first Art-Net
// frame in which its stack's probe changed.

import { execFileSync } from 'node:child_process'
import { mkdirSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { msBetween } from './capture.mjs'
import { slugOf } from './doors.mjs'
import { cueEntries } from './probe.mjs'

/** The harness's own git, which none of the user's configuration (signing, hooks) reaches. */
const git = (...args) => execFileSync('git', args, { env: { ...process.env, GIT_CONFIG_GLOBAL: '/dev/null', GIT_CONFIG_NOSYSTEM: '1' } })
const pause = (ms) => new Promise((done) => setTimeout(done, ms))
const jitter = (ms, spread = 0.2) => ms * (1 - spread + Math.random() * 2 * spread)

/** A second GO on one stack inside this is refused (`show.goCooldown`), so no GO is pressed in it. */
const COOLDOWN_MS = 400
/** Long enough for a refused or lost press to be counted as such rather than waited for. */
const LIGHT_TIMEOUT_MS = 3000

export const SCENARIOS = ['first-go', 'warm', 'edit', 'behind', 'sweep', 'screens', 'sync']

/**
 * What one desk run needs: the desk, the capture, the doors, the stacks under test with their probes
 * and surface controls, and where samples go. `stacks[i]` is `{id, uuid, name, entries, probeKey,
 * goControls, inRunningOrder}`, `goControls` the control that GOes it on each layer (null for none
 * chosen); `crossTo` another stack in the running order the sync scenario moves the playhead to; `roles` is
 * `{bank, fader, flash}`, the layer the first stack's GO, a fader and a flash share.
 */
export class Run {
  constructor({ desk, capture, osc, surface, projectId, stacks, crossTo, roles, doors, log }) {
    Object.assign(this, { desk, capture, osc, surface, projectId, stacks, crossTo, roles, doors, log })
    this.samples = []
    this.started = process.hrtime.bigint()
    this.bank = undefined
    this.lastGo = new Map()
  }

  sample(kind, fields) {
    this.samples.push({ kind, at: msBetween(this.started, process.hrtime.bigint()), ...fields })
  }

  async stackState(stack) {
    return this.desk.api('GET', `/projects/${this.projectId}/cue-stacks/${stack.id}`)
  }

  /** Puts the surface on `bank` (null leaves it where it is: a binding on no layer answers on both). */
  async useBank(bank) {
    if (bank == null || this.bank === bank) return
    this.surface.layer(bank)
    this.bank = bank
    await pause(150)
  }

  /**
   * The surface control that GOes `stack` on the layer the surface is on, switching layer first when
   * none does there. A binding on no layer answers only until a layer is chosen whose own binding
   * for that control overrides it, so a run that has moved to a layer never goes back to none.
   */
  async goControl(stack) {
    const here = stack.goControls.get(this.bank ?? null)
    if (here) return here
    const bank = [...stack.goControls.keys()].find((b) => b !== null)
    if (bank === undefined) throw new Error(`No layer the surface is on GOes ${stack.name}`)
    await this.useBank(bank)
    return stack.goControls.get(bank)
  }

  /**
   * Stops the stack where it is and starts it from its first cue again, unmeasured: a stack in the
   * running order by the show's go-to, which also puts the playhead on it for the show's GO.
   */
  async restart(stack) {
    await this.desk.api('POST', `/projects/${this.projectId}/cue-stacks/${stack.id}/deactivate`, { snap: true })
    if (stack.inRunningOrder) await this.desk.api('POST', `/projects/${this.projectId}/show/go-to`, { stackId: stack.id, mode: 'FIRE' })
    else await this.desk.api('POST', `/projects/${this.projectId}/cue-stacks/${stack.id}/activate`, {})
    this.lastGo.set(stack.id, Date.now())
    await pause(800)
  }

  /** Sends one GO through `door` and returns when it left, in hrtime ns; a REST GO's answer is awaited after. */
  async sendGo(door, stack) {
    const since = Date.now() - (this.lastGo.get(stack.id) ?? 0)
    if (since < COOLDOWN_MS + 50) await pause(COOLDOWN_MS + 50 - since)
    this.lastGo.set(stack.id, Date.now())
    if (door === 'rest') {
      const at = process.hrtime.bigint()
      const answer = this.desk.api('POST', `/projects/${this.projectId}/cue-stacks/${stack.id}/advance`, { direction: 'FORWARD' }, { allow: [409] })
      return { at, done: answer.catch((e) => this.log(`REST GO failed: ${e.message}`)) }
    }
    if (door === 'osc') return { at: this.osc.send(`/lighting7/stack/${slugOf(stack.name)}/go`), done: Promise.resolve() }
    if (door === 'xtouch') {
      const control = await this.goControl(stack)
      const at = this.surface.press(control)
      const done = pause(30).then(() => this.surface.release(control))
      return { at, done }
    }
    throw new Error(`No door ${door}`)
  }

  /**
   * One measured GO, then the wait until the stack is still: past any automatic follow and its
   * cooldown. A stack at its last cue is started again first, unmeasured.
   */
  async go(door, stack, kind = 'go', extra = {}) {
    let state = await this.stackState(stack)
    if (state.activeEntryId == null || state.nextEntryId == null) {
      await this.restart(stack)
      state = await this.stackState(stack)
    }
    const press = await this.sendGo(door, stack)
    const change = await this.capture.nextChange(stack.probeKey, press.at, LIGHT_TIMEOUT_MS)
    await press.done
    this.sample(kind, { door, stack: stack.name, ms: change ? msBetween(press.at, change.at) : null, ...extra })
    await this.settle(stack)
    return press
  }

  /** Waits out an automatic follow, so no GO lands inside one. */
  async settle(stack) {
    const deadline = Date.now() + 30_000
    for (;;) {
      const state = await this.stackState(stack)
      const live = stack.entries.find((e) => e.entryId === state.activeEntryId)
      if (!live?.autoAdvance || Date.now() > deadline) return
      await pause((live.autoAdvanceDelayMs ?? 0) + 500)
      const after = await this.stackState(stack)
      if (after.activeEntryId === state.activeEntryId) return
    }
  }

  /** Unmeasured GOs through every door, so what runs first in a desk does not count (all but `first-go`). */
  async warmUp(stack = this.stacks[0], perDoor = 3) {
    for (const door of this.doors) for (let i = 0; i < perDoor; i++) await this.go(door, stack, 'warm-up')
    this.samples = this.samples.filter((s) => s.kind !== 'warm-up')
  }
}

/** Runs `fn(door, i)` until `seconds` have passed, the doors taken in turn, `spacingMs` apart. */
async function forDuration(run, seconds, spacingMs, fn) {
  const end = Date.now() + seconds * 1000
  for (let i = 0; Date.now() < end; i++) {
    await fn(run.doors[i % run.doors.length], i)
    await pause(jitter(spacingMs))
  }
}

/** Warm GOs: one stack, every door in turn. */
export async function warm(run, { seconds }) {
  await run.warmUp()
  await forDuration(run, seconds, 1200, (door) => run.go(door, run.stacks[0]))
}

/**
 * A GO 10 to 120 ms after a cue edit is saved. The edit moves one row of a cue in the stack that was
 * neither live nor next, a level strictly between 0 and 255, up one step; the next edit moves that same
 * row back, so the cue is unchanged after every pair. A cue with no such row is saved unchanged.
 */
export async function edit(run, { seconds }) {
  await run.warmUp()
  const stack = run.stacks[0]
  const sameRow = (a, b) => a.targetType === b.targetType && a.targetKey === b.targetKey && a.attribute === b.attribute
  let raised = null
  await forDuration(run, seconds, 1200, async (door) => {
    let cueId = raised?.cueId
    if (cueId == null) {
      const state = await run.stackState(stack)
      const cues = cueEntries(stack).filter((e) => e.entryId !== state.activeEntryId && e.entryId !== state.nextEntryId)
      cueId = cues[Math.floor(Math.random() * cues.length)]?.id
      if (cueId == null) return run.go(door, stack)
    }
    const cue = await run.desk.api('GET', `/projects/${run.projectId}/cues/${cueId}`)
    const rows = cue.attributeAssignments.map(({ targetType, targetKey, attribute, value, fadeDurationMs, sortOrder }) => ({
      targetType, targetKey, attribute, value, ...(fadeDurationMs != null ? { fadeDurationMs } : {}), sortOrder,
    }))
    let row
    if (raised) {
      row = rows.find((r) => sameRow(r, raised.row))
      if (row) row.value = String(Number(row.value) - 1)
      raised = null
    } else {
      row = rows.find((r) => /^\d+$/.test(r.value) && Number(r.value) > 0 && Number(r.value) < 255 && !r.targetKey.startsWith('soak-probe-'))
      if (row) {
        row.value = String(Number(row.value) + 1)
        raised = { cueId, row }
      }
    }
    const saveAt = process.hrtime.bigint()
    await run.desk.api('PATCH', `/projects/${run.projectId}/cues/${cueId}`, row ? { attributeAssignments: rows } : { notes: cue.notes ?? '' })
    const saved = process.hrtime.bigint()
    run.sample('edit-save', { door: 'rest', stack: stack.name, ms: msBetween(saveAt, saved) })
    const gap = 10 + Math.random() * 110
    await pause(gap)
    await run.go(door, stack, 'go', { afterEditMs: Math.round(gap) })
  })
}

/**
 * A fader, a flash and another stack's GO, each pressed on the surface 4 ms after a GO, in turn. Each
 * is timed until it acts: the fader to its fixture's channel changing, the other stack's GO to its
 * probe, the flash to the desk lighting its button.
 */
export async function behind(run, { seconds }) {
  await run.warmUp()
  const [first, second] = run.stacks
  const { fader, flash } = run.roles
  const followers = [fader && 'fader', flash && 'flash', second && 'other-go'].filter(Boolean)
  if (!followers.length) throw new Error('The show binds no fader, flash or second GO on the surface to press behind a GO')
  if (fader?.key) run.capture.watch([fader.key])
  await run.useBank(run.roles.bank)
  let level = 40
  await forDuration(run, seconds, 1500, async (_, i) => {
    const follower = followers[i % followers.length]
    if (follower === 'fader') run.surface.touch(fader.control, true)
    if (follower === 'other-go') {
      const state = await run.stackState(second)
      if (state.activeEntryId == null || state.nextEntryId == null) await run.restart(second)
    }
    const state = await run.stackState(first)
    if (state.activeEntryId == null || state.nextEntryId == null) await run.restart(first)
    const press = await run.sendGo('xtouch', first)
    await pause(4)
    let sent
    let answer
    let followerDoor = 'xtouch'
    let otherControl = null
    if (follower === 'fader') {
      level = level === 40 ? 90 : 40
      sent = run.surface.move(fader.control, level)
      const target = Math.round((level * 255) / 127)
      answer = fader.key ? run.capture.nextChange(fader.key, sent, LIGHT_TIMEOUT_MS, (v) => Math.abs(v - target) <= 3) : Promise.resolve(null)
    } else if (follower === 'flash') {
      sent = run.surface.press(flash.control)
      const led = (b) => (b[0] & 0xe0) === 0x80 && (b[0] & 0x0f) === (flash.channel ?? 0) && b[1] === flash.note
      answer = run.surface.heardAfter(sent, led, LIGHT_TIMEOUT_MS)
    } else {
      otherControl = second.goControls.get(run.bank ?? null)
      if (otherControl) {
        sent = run.surface.press(otherControl)
      } else {
        followerDoor = 'osc'
        sent = run.osc.send(`/lighting7/stack/${slugOf(second.name)}/go`)
      }
      answer = run.capture.nextChange(second.probeKey, sent, LIGHT_TIMEOUT_MS)
    }
    const [light, acted] = await Promise.all([run.capture.nextChange(first.probeKey, press.at, LIGHT_TIMEOUT_MS), answer])
    await press.done
    if (follower === 'flash') run.surface.release(flash.control)
    if (otherControl) run.surface.release(otherControl)
    if (follower === 'fader') run.surface.touch(fader.control, false)
    run.sample('go', { door: 'xtouch', stack: first.name, ms: light ? msBetween(press.at, light.at) : null })
    run.sample(follower, { door: followerDoor, stack: follower === 'other-go' ? second.name : first.name, ms: acted ? msBetween(sent, acted.at) : null })
    await run.settle(first)
    if (follower === 'other-go') {
      run.lastGo.set(second.id, Date.now())
      await run.settle(second)
    }
  })
}

/** A fader swept through its travel every 10 ms, touched, while GOs crossfade. The fader's handling is the desk's own figure. */
export async function sweep(run, { seconds }) {
  await run.warmUp()
  const { fader } = run.roles
  if (!fader) throw new Error('The show binds no fader on the surface to sweep')
  const stack = run.stacks[0]
  let sweeping = true
  await run.useBank(run.roles.bank)
  run.surface.touch(fader.control, true)
  const mover = (async () => {
    for (let step = 0; sweeping; step++) {
      const phase = step % 254
      run.surface.move(fader.control, phase < 127 ? phase : 254 - phase)
      await pause(10)
    }
  })()
  try {
    await forDuration(run, seconds, 1200, (door) => run.go(door, stack))
  } finally {
    sweeping = false
    await mover
    run.surface.touch(fader.control, false)
  }
}

/** Four screens re-reading what a show screen polls, each with a socket open, beside warm GOs. */
export async function screens(run, { seconds }) {
  const stack = run.stacks[0]
  const paths = [
    `/projects/${run.projectId}/show-time`,
    `/projects/${run.projectId}/cue-stacks`,
    `/projects/${run.projectId}/cue-stacks/${stack.id}`,
    `/projects/${run.projectId}/cue-stacks/${stack.id}/timeline`,
    `/projects/${run.projectId}/looks`,
    `/projects/${run.projectId}/palettes`,
  ]
  let reading = true
  const sockets = []
  const readers = Array.from({ length: 4 }, async (_, n) => {
    try {
      const ws = new WebSocket(run.desk.base.replace(/^http/, 'ws').replace(/\/rest$/, ''), { headers: { cookie: run.desk.cookie } })
      sockets.push(ws)
    } catch (e) {
      run.log(`Screen ${n + 1}'s socket did not open: ${e.message}`)
    }
    await pause(n * 250)
    while (reading) {
      for (const path of paths) {
        const at = process.hrtime.bigint()
        try {
          await run.desk.api('GET', path, undefined, { allow: [404] })
          run.sample('screen-read', { door: 'rest', ms: msBetween(at, process.hrtime.bigint()) })
        } catch (e) {
          run.log(`Screen read ${path} failed: ${e.message}`)
        }
      }
      await pause(1000)
    }
  })
  try {
    await run.warmUp()
    await forDuration(run, seconds, 1200, (door) => run.go(door, stack))
  } finally {
    reading = false
    await Promise.all(readers)
    for (const ws of sockets) ws.close()
  }
}

/** The first file under `dir` (recursively) for which `test` holds. */
function findFile(dir, test) {
  for (const name of readdirSync(dir).sort()) {
    if (name === '.git') continue
    const path = join(dir, name)
    if (statSync(path).isDirectory()) {
      const found = findFile(path, test)
      if (found) return found
    } else if (test(path)) return path
  }
  return null
}

/**
 * A manual sync beside GOs, cue edits and the show's go-to (which writes the playhead), against a bare
 * repo the harness makes (P10): once with nothing new, then with a change pushed from a clone, which the
 * warm-up's GOs leave the show on for. A run without `take` fetches it and leaves it waiting, so it is
 * timed twice: that run, and the one that takes it with its review's token, as an operator's *Take them
 * now* does. Each run's length, and its holds of the writer by phase, are the desk's own record
 * (`/perf/desk`), matched to these by `run.syncWindows`.
 */
export async function sync(run, { seconds, workDir }) {
  const stack = run.stacks[0]
  const bare = join(workDir, 'remote.git')
  const clone = join(workDir, 'clone')
  const project = `/projects/${run.projectId}/sync`
  run.syncWindows = []
  mkdirSync(workDir, { recursive: true })
  git('init', '-q', '--bare', '-b', 'main', bare)
  await run.desk.api('PUT', `${project}/config`, { repoUrl: `file://${bare}`, branch: 'main', autoSyncEnabled: false })
  const setupFrom = Date.now()
  await run.desk.api('POST', `${project}/run`, {})
  run.syncWindows.push({ label: 'first push, setting up', fromEpochMs: setupFrom, toEpochMs: Date.now() })
  git('clone', '-q', bare, clone)
  await run.warmUp()

  const windows = []
  const timed = async (label, path) => {
    const fromEpochMs = Date.now()
    const from = msBetween(run.started, process.hrtime.bigint())
    const t0 = process.hrtime.bigint()
    let result = null
    try {
      result = await run.desk.api('POST', path, {}, { allow: [409] })
    } catch (e) {
      result = { error: e.message }
    }
    const to = msBetween(run.started, process.hrtime.bigint())
    windows.push({ label, fromMs: from, toMs: to })
    run.syncWindows.push({ label, fromEpochMs, toEpochMs: Date.now() })
    run.sample('sync', { door: 'rest', label, ms: msBetween(t0, process.hrtime.bigint()), outcome: result?.outcome ?? result?.code ?? result?.error })
  }
  const pushChange = () => {
    git('-C', clone, 'pull', '-q')
    const file = findFile(clone, (p) => p.endsWith('.json') && /"notes"|"name"/.test(readFileSync(p, 'utf8')))
    if (!file) throw new Error('The synced tree has no record to change')
    const record = JSON.parse(readFileSync(file, 'utf8'))
    record.notes = `${record.notes ?? ''} (soak ${Date.now()})`.trim()
    writeFileSync(file, `${JSON.stringify(record, null, 2)}\n`)
    git('-C', clone, '-c', 'user.name=Soak harness', '-c', 'user.email=soak@localhost', 'commit', '-q', '-am', 'Soak harness change')
    git('-C', clone, 'push', '-q')
  }

  let busy = true
  const syncs = (async () => {
    try {
      const quarter = (seconds * 1000) / 4
      await pause(quarter)
      await timed('nothing new', `${project}/run`)
      await pause(quarter)
      pushChange()
      await timed('a change, left waiting', `${project}/run`)
      const review = await run.desk.api('GET', `${project}/waiting/review`)
      if (!review.count) run.log('The pushed change is not waiting: the take below has nothing to take')
      await pause(quarter / 2)
      await timed('a change to take', `${project}/run?take=true&expect=${encodeURIComponent(review.token)}`)
    } finally {
      busy = false
    }
  })()
  syncs.catch(() => {})

  try {
    let i = 0
    while (busy) {
      const door = run.doors[i % run.doors.length]
      const kind = i % 4
      if (kind === 3 && run.crossTo) {
        // There and back, so the show's GO still lands on the stack under test.
        const state = await run.stackState(stack)
        for (const [to, entryId] of [[run.crossTo, null], [stack, state.nextEntryId]]) {
          const at = process.hrtime.bigint()
          await run.desk.api('POST', `/projects/${run.projectId}/show/go-to`, { stackId: to.id, mode: 'STANDBY', ...(entryId ? { entryId } : {}) }, { allow: [409] })
          run.sample('crossing', { door: 'rest', stack: to.name, ms: msBetween(at, process.hrtime.bigint()) })
        }
      } else if (kind >= 2) {
        const state = await run.stackState(stack)
        const target = cueEntries(stack).find((e) => e.entryId !== state.activeEntryId && e.entryId !== state.nextEntryId)
        if (target) {
          const at = process.hrtime.bigint()
          await run.desk.api('PATCH', `/projects/${run.projectId}/cues/${target.id}`, { notes: `soak ${i}` }, { allow: [409] })
          run.sample('edit-save', { door: 'rest', stack: stack.name, ms: msBetween(at, process.hrtime.bigint()) })
        }
      } else {
        await run.go(door, stack)
      }
      i++
      await pause(jitter(500))
    }
  } finally {
    busy = false
    await syncs
  }
  for (const s of run.samples) {
    const w = windows.find((w) => s.at >= w.fromMs && s.at <= w.toMs)
    if (w) s.duringSync = w.label
  }
}

export const RUNNERS = { warm, edit, behind, sweep, screens, sync }
