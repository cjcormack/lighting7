// The scenarios. Each runs against one started, signed-in desk and adds samples to `run.samples`:
// `{kind, door, stack, ms, from, at}`, `ms` null for a press that changed nothing within the timeout, `from`
// and `at` when it began and when it was recorded, in ms of the run. A GO is timed from the moment its
// message leaves the harness to the first Art-Net frame in which its stack's probe moved towards the new
// cue's value.

import { mkdirSync } from 'node:fs'
import { join } from 'node:path'
import { setTimeout as abortablePause } from 'node:timers/promises'
import { msBetween } from './capture.mjs'
import { slugOf } from './doors.mjs'
import { Peer, git } from './peer.mjs'
import { cueEntries, towards } from './probe.mjs'

const pause = (ms) => new Promise((done) => setTimeout(done, ms))
const jitter = (ms, spread = 0.2) => ms * (1 - spread + Math.random() * 2 * spread)

/** A second GO on one stack inside this is refused (`show.goCooldown`), so no GO is pressed in it. */
const COOLDOWN_MS = 400
/** Long enough for a refused or lost press to be counted as such rather than waited for. */
const LIGHT_TIMEOUT_MS = 3000

export const SCENARIOS = ['first-go', 'warm', 'edit', 'behind', 'sweep', 'screens', 'sync', 'sync-venue', 'sync-auto']

/**
 * What one desk run needs: the desk, the capture, the doors, the stacks under test with their probes
 * and surface controls, and where samples go. `stacks[i]` is `{id, uuid, name, entries, probeKey,
 * goControls, inRunningOrder}`, `goControls` the control that GOes it on each layer (null for none
 * chosen); `crossTo` another stack in the running order the sync scenarios move the playhead to; `spareCues` the
 * uuids of cues no scenario edits here, for another desk to change; `venueId` the venue the show sits on, or null;
 * `roles` is `{bank, fader, flash}`, the layer the first stack's GO, a fader and a flash share.
 */
export class Run {
  constructor({ desk, capture, osc, surface, projectId, stacks, crossTo, spareCues, venueId, roles, doors, log }) {
    Object.assign(this, { desk, capture, osc, surface, projectId, stacks, crossTo, spareCues, venueId, roles, doors, log })
    this.samples = []
    this.startedEpochMs = Date.now()
    this.started = process.hrtime.bigint()
    this.bank = undefined
    this.lastGo = new Map()
  }

  sample(kind, fields) {
    const at = msBetween(this.started, process.hrtime.bigint())
    this.samples.push({ kind, at, from: at - (fields.ms ?? 0), ...fields })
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

  /** Starts `stack` again, unmeasured, when it has no next cue; returns the state its next GO is pressed in. */
  async ready(stack) {
    const state = await this.stackState(stack)
    if (state.activeEntryId != null && state.nextEntryId != null) return state
    await this.restart(stack)
    return this.stackState(stack)
  }

  /** The first change that a GO sent at `after` to `entryId` made to the stack's probe, or null. */
  async probeChange(stack, entryId, after) {
    return this.capture.nextChange(stack.probeKey, after, LIGHT_TIMEOUT_MS, towards(stack, entryId))
  }

  /**
   * One measured GO, then the wait until the stack is still: past any automatic follow and its
   * cooldown. A stack at its last cue is started again first, unmeasured.
   */
  async go(door, stack, kind = 'go', extra = {}) {
    const { nextEntryId } = await this.ready(stack)
    const press = await this.sendGo(door, stack)
    const change = await this.probeChange(stack, nextEntryId, press.at)
    await press.done
    this.sample(kind, { door, stack: stack.name, ms: change ? msBetween(press.at, change.at) : null, from: msBetween(this.started, press.at), ...extra })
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
    const secondNext = follower === 'other-go' ? (await run.ready(second)).nextEntryId : null
    const { nextEntryId } = await run.ready(first)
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
      answer = run.probeChange(second, secondNext, sent)
    }
    const [light, acted] = await Promise.all([run.probeChange(first, nextEntryId, press.at), answer])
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

/** How long each sync scenario waits between two syncs, so that as much is timed outside them as inside. */
const BETWEEN_SYNCS_MS = 4000
/** The most changes taken by hand that the dialog does not say may hold a GO (`WaitingChanges.SLOW_ABOVE`). */
const LARGE_TAKE = 10
/** The desk's shortest auto-sync interval (`AutoSyncScheduler.MIN_INTERVAL_MS`). */
const AUTO_SYNC_MS = 60_000
/** The shortest `sync-auto` in which the show and its venue each tick more than once. */
const AUTO_SYNC_LEAST_SECONDS = (3 * AUTO_SYNC_MS) / 1000

/** One project attached to a bare repo the harness makes (P10), with its other desk, and its syncs by hand timed. */
class SyncedProject {
  static async attach(run, projectId, name, workDir) {
    const dir = join(workDir, name)
    const bare = join(dir, 'remote.git')
    mkdirSync(dir, { recursive: true })
    await git('init', '-q', '--bare', '-b', 'main', bare)
    const project = new SyncedProject(run, projectId, name)
    await run.desk.api('PUT', `${project.path}/config`, { repoUrl: `file://${bare}`, branch: 'main', autoSyncEnabled: false })
    await project.sync('first push, setting up')
    project.peer = await Peer.clone(bare, join(dir, 'peer'))
    return project
  }

  constructor(run, projectId, name) {
    Object.assign(this, { run, projectId, name, path: `/projects/${projectId}/sync` })
  }

  /** One sync by hand, timed as `label`; `query` is the route's. */
  async sync(label, query = '') {
    const { run } = this
    const fromEpochMs = Date.now()
    const from = process.hrtime.bigint()
    let result
    try {
      result = await run.desk.api('POST', `${this.path}/run${query}`, {}, { allow: [409] })
    } catch (e) {
      result = { error: e.message }
    }
    const ms = msBetween(from, process.hrtime.bigint())
    run.syncWindows.push({ label, projectId: this.projectId, fromEpochMs, toEpochMs: Date.now() })
    run.sample('sync', { door: 'rest', label, ms, outcome: result.outcome ?? result.code ?? result.error })
    return result
  }

  /** Takes what waits with its review's token, as *Take them now* does. */
  async take(label) {
    const review = await this.run.desk.api('GET', `${this.path}/waiting/review`)
    if (!review.count) this.run.log(`${label}: nothing is waiting, so the take has nothing to take`)
    return this.sync(label, `?take=true&expect=${encodeURIComponent(review.token)}`)
  }

  autoSync() {
    return this.run.desk.api('PUT', `${this.path}/config`, { autoSyncEnabled: true, autoSyncIntervalMs: AUTO_SYNC_MS })
  }
}

/**
 * GOs through each door, cue edits and the show's go-to (which writes the playhead) in turn until `work`
 * is done. `work` is given `edits`: `save()` saves one now, and none is saved while `edits.held`; `nextStep`,
 * which waits for the next GO, edit or go-to to begin, for a sync too short for one to fall in by chance; and
 * `rest`, a pause. If one of them fails, `nextStep` and `rest` reject, so `work` ends too.
 */
async function besideSyncs(run, work) {
  const stack = run.stacks[0]
  let saved = 0
  const edits = {
    held: false,
    async save() {
      const state = await run.stackState(stack)
      const target = cueEntries(stack).find((e) => e.entryId !== state.activeEntryId && e.entryId !== state.nextEntryId)
      if (!target) return
      const at = process.hrtime.bigint()
      await run.desk.api('PATCH', `/projects/${run.projectId}/cues/${target.id}`, { notes: `soak edit ${++saved}` }, { allow: [409] })
      run.sample('edit-save', { door: 'rest', stack: stack.name, ms: msBetween(at, process.hrtime.bigint()) })
    },
  }
  const failed = new AbortController()
  const rest = (ms) => abortablePause(ms, undefined, { signal: failed.signal })
  const stepping = []
  const nextStep = () =>
    new Promise((begin, fail) => {
      failed.signal.throwIfAborted()
      stepping.push({ begin, fail })
    })
  let busy = true
  const working = work({ edits, nextStep, rest }).finally(() => (busy = false))
  working.catch(() => {})
  try {
    for (let i = 0, goes = 0; busy; i++) {
      const kind = i % 4
      for (const { begin } of stepping.splice(0)) begin()
      if (kind === 3 && run.crossTo) {
        // There and back, so the show's GO still lands on the stack under test.
        const state = await run.stackState(stack)
        for (const [to, entryId] of [[run.crossTo, null], [stack, state.nextEntryId]]) {
          const at = process.hrtime.bigint()
          await run.desk.api('POST', `/projects/${run.projectId}/show/go-to`, { stackId: to.id, mode: 'STANDBY', ...(entryId ? { entryId } : {}) }, { allow: [409] })
          run.sample('crossing', { door: 'rest', stack: to.name, ms: msBetween(at, process.hrtime.bigint()) })
        }
      } else if (kind === 2 && !edits.held) {
        await edits.save()
      } else {
        await run.go(run.doors[goes++ % run.doors.length], stack)
      }
      await pause(jitter(300))
    }
  } catch (e) {
    failed.abort(e)
    for (const { fail } of stepping) fail(e)
    await working.catch(() => {})
    throw e
  }
  await working
}

/** Runs `cycle(n, { edits, nextStep, rest })` beside GOs, edits and crossings until `seconds` have passed, at least once. */
async function cycles(run, seconds, cycle) {
  const end = Date.now() + seconds * 1000
  await besideSyncs(run, async (beside) => {
    for (let n = 0; n === 0 || Date.now() < end; n++) await cycle(n, beside)
  })
}

/**
 * The show synced by hand beside GOs, cue edits and the show's go-to, over and over, the warm-up's GOs
 * having turned the show on: an edit sent, nothing new, another desk's change left waiting while this
 * desk's go out, and that change taken with its review's token. The other desk changes one cue and ten by
 * turns; with no spare cue for it, only the first two are timed. The show's own run record goes out with any
 * of them, so a sync with nothing new may push.
 */
export async function sync(run, { seconds, workDir }) {
  run.syncWindows = []
  const show = await SyncedProject.attach(run, run.projectId, 'show', workDir)
  if (!run.spareCues.length) run.log('The show has no cue that is not edited here, so no other desk changes one')
  await run.warmUp()
  await cycles(run, seconds, async (n, { edits, rest }) => {
    const count = Math.min(n % 2 ? LARGE_TAKE : 1, run.spareCues.length)
    const changes = count === 1 ? '1 change' : `${count} changes`
    await rest(jitter(BETWEEN_SYNCS_MS))
    await edits.save()
    await show.sync('an edit to send')
    edits.held = true
    await rest(jitter(BETWEEN_SYNCS_MS))
    await show.sync('nothing new')
    edits.held = false
    if (!count) return
    await show.peer.changeCues(run.spareCues.slice(0, count))
    await rest(jitter(BETWEEN_SYNCS_MS))
    await edits.save()
    await show.sync('an edit to send, changes left waiting')
    await rest(jitter(BETWEEN_SYNCS_MS))
    await show.take(`${changes} taken`)
  })
}

/**
 * The show's venue synced by hand beside the same: nothing new, another desk's version left waiting, and that
 * version taken. Against a repo on this machine each lasts under a quarter of a second, so each starts with a
 * GO, an edit or a go-to. A show on no venue has nothing to time.
 */
export async function syncVenue(run, { seconds, workDir }) {
  if (run.venueId == null) return run.log('The show sits on no venue, so sync-venue has nothing to sync')
  run.syncWindows = []
  const venue = await SyncedProject.attach(run, run.venueId, 'venue', workDir)
  await run.warmUp()
  await cycles(run, seconds, async (_, { nextStep, rest }) => {
    const beside = async (sync) => {
      await rest(jitter(1000, 0.5))
      await nextStep()
      await sync()
    }
    await beside(() => venue.sync('venue, nothing new'))
    await venue.peer.publishVersion()
    await beside(() => venue.sync('venue, a version left waiting'))
    await beside(() => venue.take('venue, a version taken'))
  })
}

/**
 * The show and its venue on auto-sync at its shortest interval, half of one apart, while another desk pushes
 * a cue change and a venue version to them. Nothing is synced by hand, so nothing may come in. It lasts at
 * least `AUTO_SYNC_LEAST_SECONDS`, whatever `seconds` says.
 */
export async function syncAuto(run, { seconds, workDir }) {
  run.syncWindows = []
  const show = await SyncedProject.attach(run, run.projectId, 'show', workDir)
  const venue = run.venueId == null ? null : await SyncedProject.attach(run, run.venueId, 'venue', workDir)
  await run.warmUp()
  if (seconds < AUTO_SYNC_LEAST_SECONDS) run.log(`Auto-sync ticks once a minute at most, so sync-auto lasts ${AUTO_SYNC_LEAST_SECONDS} s`)
  await show.autoSync()
  await cycles(run, Math.max(seconds, AUTO_SYNC_LEAST_SECONDS), async (n, { rest }) => {
    await rest(AUTO_SYNC_MS / 2)
    if (n === 0) await venue?.autoSync()
    if (run.spareCues.length) await show.peer.changeCues(run.spareCues.slice(0, 1))
    await rest(AUTO_SYNC_MS / 2)
    await venue?.peer.publishVersion()
  })
  for (const project of [run.spareCues.length ? show : null, venue].filter(Boolean)) {
    const { count } = await run.desk.api('GET', `${project.path}/waiting`)
    if (!count) run.log(`Auto-sync, ${project.name}: nothing is waiting, so no tick ran after the other desk pushed, or one took what it pushed`)
  }
}

export const RUNNERS = { warm, edit, behind, sweep, screens, sync, 'sync-venue': syncVenue, 'sync-auto': syncAuto }
