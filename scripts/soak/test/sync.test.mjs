import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { Peer, git, withNotes } from '../lib/peer.mjs'
import { Run, sync, syncAuto, syncVenue } from '../lib/scenarios.mjs'
import { SyncRuns, labelSyncs, markDuringSync, summariseSyncRuns } from '../lib/stats.mjs'

const CUES = Array.from({ length: 12 }, (_, i) => `cue-${i}`)
const cueJson = (uuid) => `{\n  "fadeCurve": "LINEAR",\n  "level": 1.0,\n  "name": "${uuid}",\n  "uuid": "${uuid}"\n}\n`

/** Pushes a small show, or venue, to `bare` as a desk's first sync does. */
async function firstPush(bare, dir) {
  await git('clone', '-q', bare, dir)
  mkdirSync(join(dir, 'cues'), { recursive: true })
  for (const uuid of CUES) writeFileSync(join(dir, 'cues', `${uuid}.json`), cueJson(uuid))
  writeFileSync(join(dir, 'venueVersion.json'), '{\n  "number": 1\n}\n')
  await git('-C', dir, 'add', '-A')
  await git('-C', dir, '-c', 'user.name=Desk', '-c', 'user.email=desk@localhost', 'commit', '-q', '-m', 'first')
  await git('-C', dir, 'push', '-q', 'origin', 'HEAD:main')
}

const log = async (bare) => (await git('-C', bare, 'log', '--format=%s', 'main')).stdout.trim().split('\n')
const show = async (bare, ref) => (await git('-C', bare, 'show', ref)).stdout

async function inTemp(fn) {
  const dir = mkdtempSync(join(tmpdir(), 'soak-sync-'))
  try {
    await fn(dir)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
}

test("notes go into a record in the order of its keys, and leave every other byte", () => {
  const noted = withNotes(cueJson('a'), 'one')
  assert.equal(noted, '{\n  "fadeCurve": "LINEAR",\n  "level": 1.0,\n  "name": "a",\n  "notes": "one",\n  "uuid": "a"\n}\n')
  assert.equal(withNotes(noted, 'a "b" $&'), noted.replace('"one"', () => '"a \\"b\\" $&"'))
  assert.equal(withNotes('{\n  "name": "a"\n}\n', 'x'), '{\n  "name": "a",\n  "notes": "x"\n}\n')
})

test('another desk changes cues and publishes a venue version on the remote, though the desk pushed since', () =>
  inTemp(async (dir) => {
    const bare = join(dir, 'remote.git')
    await git('init', '-q', '--bare', '-b', 'main', bare)
    await firstPush(bare, join(dir, 'desk'))
    const peer = await Peer.clone(bare, join(dir, 'peer'))

    writeFileSync(join(dir, 'desk', 'mine.json'), '{}\n')
    await git('-C', join(dir, 'desk'), 'add', '-A')
    await git('-C', join(dir, 'desk'), '-c', 'user.name=Desk', '-c', 'user.email=desk@localhost', 'commit', '-q', '-m', 'second')
    await git('-C', join(dir, 'desk'), 'push', '-q', 'origin', 'HEAD:main')
    await peer.changeCues(['cue-1', 'cue-2'])

    assert.deepEqual(await log(bare), ['Soak harness change', 'second', 'first'])
    assert.match(await show(bare, 'main:cues/cue-2.json'), /"notes": "soak \d+"/)
    assert.equal(await show(bare, 'main:cues/cue-3.json'), cueJson('cue-3'))

    assert.equal(await peer.publishVersion(), 2)
    assert.equal(JSON.parse(await show(bare, 'v2:venueVersion.json')).number, 2)
    await assert.rejects(peer.changeCues(['no-such-cue']), /no cue no-such-cue/)
  }))

test("a sample counts as during a sync when any of it fell in one, a hand sync's or auto-sync's", () => {
  const requests = [{ label: 'nothing new', projectId: 1, fromEpochMs: 1000, toEpochMs: 2000 }]
  const run = (trigger, projectId, startedAtEpochMs, ms, hold) => ({
    trigger, projectId, startedAtEpochMs, durationNanos: ms * 1e6, outcome: 'NO_OP', longestHoldNanos: { finish: hold * 1e6 },
  })
  const runs = [run('MANUAL', 1, 1010, 900, 2), run('AUTO', 1, 5000, 100, 1), run('AUTO', 1, 7000, 300, 3), run('AUTO', 9, 9000, 100, 4)]
  const windows = labelSyncs(runs, requests, 9)
  assert.deepEqual(runs.map((r) => r.label), ['nothing new', 'auto-sync, show', 'auto-sync, show', 'auto-sync, venue'])

  const sample = (from, ms) => ({ kind: 'go', from, ms, at: from + (ms ?? 0) })
  const samples = [sample(900, 50), sample(950, 60), sample(1990, 40), sample(5050, 10), sample(9101, 10)]
  markDuringSync(samples, windows, 0)
  assert.deepEqual(samples.map((s) => s.duringSync), [undefined, 'nothing new', 'nothing new', 'auto-sync, show', undefined])

  const summary = summariseSyncRuns(runs)
  assert.deepEqual([summary['auto-sync, show'].n, summary['auto-sync, show'].worst, summary['auto-sync, show'].longestHold], [2, 300, 3])
})

test("a scenario's sync runs are all kept, though each read of the desk lists only its last 64", () => {
  const all = Array.from({ length: 200 }, (_, i) => ({ projectId: 1, startedAtEpochMs: 1000 + i }))
  const read = (upTo) => ({ syncRuns: all.slice(Math.max(0, upTo - 64), upTo) })
  const runs = new SyncRuns(read(10))
  for (const upTo of [40, 90, 150, 200]) runs.add(read(upTo))
  assert.deepEqual(runs.all, all.slice(10))
})

/** A desk with one stack of three cues whose syncs push nothing after the first, and what was asked of it. */
function fakeDesk(dir) {
  const calls = []
  const remotes = new Map()
  let live = 0
  return {
    calls,
    api: async (method, path, body) => {
      calls.push([method, path.replace(/^\/projects\//, '')])
      const project = path.split('/')[2]
      if (body?.repoUrl) remotes.set(project, { bare: body.repoUrl.replace('file://', ''), pushed: false })
      if (path.includes('/sync/run')) {
        const remote = remotes.get(project)
        if (!remote.pushed) await firstPush(remote.bare, join(dir, `desk-${project}`))
        remote.pushed = true
        return { outcome: path.includes('take=true') ? 'FAST_FORWARDED' : 'NO_OP' }
      }
      if (path.endsWith('/waiting/review')) return { count: 1, token: 'a b' }
      if (path.endsWith('/advance')) live = (live + 1) % 2
      if (method === 'GET') return { activeEntryId: 10 + live, nextEntryId: 11 + live }
      return {}
    },
  }
}

const cues = [10, 11, 12].map((entryId, i) => ({ entryId, id: 100 + i, cueUuid: CUES[i], sortOrder: i, cueType: 'STANDARD' }))
const smallShow = (desk, fields = {}) =>
  new Run({
    desk,
    capture: { nextChange: async (_key, after) => ({ at: after + 5_000_000n }) },
    projectId: 1,
    stacks: [{ id: 7, name: 'Act 1', entries: cues, cues, probeKey: '0.0:512', goControls: new Map(), inRunningOrder: true }],
    crossTo: { id: 8, name: 'Act 2' },
    spareCues: CUES.slice(3),
    venueId: 2,
    doors: ['rest'],
    log: () => {},
    ...fields,
  })
const syncsOf = (run) => run.samples.filter((s) => s.kind === 'sync').map((s) => s.label)

test('the sync scenario sends an edit, syncs with nothing new, leaves a change waiting and takes it by its token', () =>
  inTemp(async (dir) => {
    const desk = fakeDesk(dir)
    const run = smallShow(desk)
    await sync(run, { seconds: 0, workDir: dir })
    assert.deepEqual(syncsOf(run), ['first push, setting up', 'an edit to send', 'nothing new', 'an edit to send, changes left waiting', '1 change taken'])
    assert.ok(desk.calls.some(([method, path]) => method === 'POST' && path === '1/sync/run?take=true&expect=a%20b'))
    assert.deepEqual(await log(join(dir, 'show', 'remote.git')), ['Soak harness change', 'first'])
    const kinds = new Set(run.samples.map((s) => s.kind))
    assert.ok(['go', 'edit-save', 'crossing'].every((kind) => kinds.has(kind)), `GOs, edits and crossings beside it: ${[...kinds]}`)
  }))

test("the venue scenario does the same with a venue's version", () =>
  inTemp(async (dir) => {
    const run = smallShow(fakeDesk(dir))
    await syncVenue(run, { seconds: 0, workDir: dir })
    assert.deepEqual(syncsOf(run), ['first push, setting up', 'venue, nothing new', 'venue, a version left waiting', 'venue, a version taken'])
    assert.equal(JSON.parse(await show(join(dir, 'venue', 'remote.git'), 'v2:venueVersion.json')).number, 2)
  }))

test("a show with no spare cue is synced without another desk's changes, and one on no venue has none to sync", () =>
  inTemp(async (dir) => {
    const logged = []
    const run = smallShow(fakeDesk(dir), { spareCues: [], venueId: null, log: (m) => logged.push(m) })
    await sync(run, { seconds: 0, workDir: dir })
    assert.deepEqual(syncsOf(run), ['first push, setting up', 'an edit to send', 'nothing new'])
    await syncVenue(run, { seconds: 0, workDir: dir })
    assert.equal(run.samples.filter((s) => s.kind === 'sync').length, 3)
    assert.match(logged.join('\n'), /no cue that is not edited here[^]*no venue/)
  }))

for (const [name, scenario] of Object.entries({ sync, syncVenue, syncAuto })) {
  test(`${name} ends at once with the error when a go-to beside its syncs fails`, { timeout: 30_000 }, () =>
    inTemp(async (dir) => {
      const desk = fakeDesk(dir)
      const { api } = desk
      desk.api = async (method, path, body) => {
        if (path.endsWith('/show/go-to') && body.mode === 'STANDBY') throw new Error('no go-to')
        return api(method, path, body)
      }
      await assert.rejects(scenario(smallShow(desk), { seconds: 600, workDir: dir }), /no go-to/)
    }))
}
