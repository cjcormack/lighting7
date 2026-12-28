import assert from 'node:assert/strict'
import { createSocket } from 'node:dgram'
import { test } from 'node:test'
import { Capture, msBetween } from '../lib/capture.mjs'
import { freeUdpPort } from '../lib/desk.mjs'
import { oscMessage, oscStrings } from '../lib/doors.mjs'
import { summariseSamples } from '../lib/report.mjs'
import { deskDelta, histogramDelta, lightTimes, summarise, windows } from '../lib/stats.mjs'

const pause = (ms) => new Promise((done) => setTimeout(done, ms))

/** One ArtDMX frame for `subnet.universe`, `channels` 1-based. */
function artDmx(subnet, universe, channels) {
  const data = Buffer.alloc(512)
  for (const [c, v] of Object.entries(channels)) data[Number(c) - 1] = v
  const header = Buffer.alloc(18)
  header.write('Art-Net\0', 0, 'latin1')
  header.writeUInt16LE(0x5000, 8)
  header.writeUInt16BE(14, 10)
  header[14] = (subnet << 4) | universe
  header[15] = 0
  header.writeUInt16BE(512, 16)
  return Buffer.concat([header, data])
}

test('a recorded capture gives each press its light time: the first changed frame on its probe after it', async () => {
  const port = await freeUdpPort()
  const capture = await Capture.open(port)
  const sender = createSocket('udp4')
  const send = (frame) => new Promise((done) => sender.send(frame, port, '127.0.0.1', done))
  try {
    capture.watch(['0.1:512', '0.1:511'])
    await send(artDmx(0, 1, { 512: 0 }))
    await send(artDmx(0, 0, { 512: 255 }))
    await pause(20)
    const press = process.hrtime.bigint()
    await pause(10)
    await send(artDmx(0, 1, { 512: 0 }))
    await pause(15)
    await send(artDmx(0, 1, { 512: 255, 511: 40 }))
    const change = await capture.nextChange('0.1:512', press, 1000)
    assert.equal(change.value, 255)
    const ms = msBetween(press, change.at)
    assert.ok(ms >= 20 && ms < 500, `light time ${ms} ms`)

    const fader = await capture.nextChange('0.1:511', press, 1000, (v) => v === 40)
    assert.equal(fader.value, 40)
    assert.equal(await capture.nextChange('0.1:512', change.at, 50), null)

    const recorded = capture.changes.map((c) => ({ ...c, at: Number(c.at - press) }))
    const [time] = lightTimes([{ id: 'go', at: 0, key: '0.1:512' }], recorded)
    assert.ok(Math.abs(time.ms - ms) < 0.001)

    const frames = await capture.frames()
    assert.equal(frames['0.1'].count, 3)
    assert.equal(frames['0.0'].count, 1)
  } finally {
    sender.close()
    await capture.close()
  }
})

test('light times leave a press that changed nothing in time as null', () => {
  const changes = [
    { at: 5_000_000, key: '0.1:512', value: 255 },
    { at: 50_000_000, key: '0.1:511', value: 0 },
    { at: 4_000_000_000, key: '0.1:512', value: 0 },
  ]
  const times = lightTimes(
    [
      { id: 1, at: 1_000_000, key: '0.1:512' },
      { id: 2, at: 10_000_000, key: '0.1:512' },
      { id: 3, at: 10_000_000, key: '0.1:510' },
    ],
    changes,
  )
  assert.deepEqual(times, [
    { id: 1, ms: 4 },
    { id: 2, ms: null },
    { id: 3, ms: null },
  ])
})

test('samples summarise per kind and door, with misses and the share of GOs within 55 ms', () => {
  const samples = [
    ...[10, 20, 30, 40, 60].map((ms, i) => ({ kind: 'go', door: i % 2 ? 'osc' : 'rest', ms, at: i * 1000 })),
    { kind: 'go', door: 'xtouch', ms: null, at: 6000 },
    { kind: 'fader', door: 'xtouch', ms: 12, at: 7000, duringSync: 'nothing new' },
    { kind: 'fader', door: 'xtouch', ms: 8, at: 8000 },
  ]
  const s = summariseSamples(samples)
  assert.deepEqual({ n: s.go.n, p50: s.go.p50, p95: s.go.p95, worst: s.go.worst }, { n: 5, p50: 30, p95: 60, worst: 60 })
  assert.equal(s.go.missed, 1)
  assert.equal(s.go.within55, 0.8)
  assert.equal(s.go.byDoor.rest.n, 3)
  assert.equal(s.go.byDoor.xtouch.n, 0)
  assert.equal(s.fader.duringSync.worst, 12)
  assert.equal(s.fader.outsideSync.worst, 8)
  assert.deepEqual(summarise([]), { n: 0, p50: null, p95: null, worst: null })
  assert.deepEqual(
    windows([{ at: 0, ms: 5 }, { at: 599_999, ms: 7 }, { at: 600_000, ms: 9 }], 600_000).map((w) => [w.fromMs, w.n, w.worst]),
    [[0, 2, 7], [600_000, 1, 9]],
  )
})

test('a desk histogram between two reads gives the bucket deltas, and the worst exactly only when the max rose', () => {
  const ms = 1_000_000
  const before = { maxNanos: 8 * ms, buckets: [{ upperBoundNanos: 1 * ms, count: 10 }, { upperBoundNanos: 2 * ms, count: 0 }, { upperBoundNanos: 16 * ms, count: 1 }] }
  const after = { maxNanos: 12 * ms, buckets: [{ upperBoundNanos: 1 * ms, count: 100 }, { upperBoundNanos: 2 * ms, count: 9 }, { upperBoundNanos: 16 * ms, count: 2 }] }
  const d = histogramDelta(before, after)
  assert.equal(d.count, 100)
  assert.equal(d.p50, 1)
  assert.equal(d.p95, 2)
  assert.equal(d.p99, 2)
  assert.equal(d.worst, 12)
  assert.equal(d.worstApprox, false)
  const same = histogramDelta(after, { ...after, buckets: after.buckets.map((b, i) => ({ ...b, count: b.count + (i === 1 ? 1 : 0) })) })
  assert.deepEqual([same.count, same.worst, same.worstApprox], [1, 2, true])
  assert.deepEqual(histogramDelta(after, after), { count: 0 })
})

test("the desk's running counts between two reads are their differences", () => {
  const before = { histograms: {}, counts: { 'surface.presses': 10, 'surface.press.writer_takes': 70 } }
  const after = { histograms: {}, counts: { 'surface.presses': 14, 'surface.press.writer_takes': 98 } }
  assert.deepEqual(deskDelta(before, after).counts, { 'surface.presses': 4, 'surface.press.writer_takes': 28 })
  assert.equal(deskDelta({ histograms: {} }, { histograms: {} }).counts, undefined)
})

test('an OSC message with no arguments is its padded address and an empty type tag', () => {
  const m = oscMessage('/lighting7/stack/act-1/go')
  assert.equal(m.length % 4, 0)
  assert.deepEqual(oscStrings(m), ['/lighting7/stack/act-1/go'])
  assert.equal(oscMessage('/abc').length, 12)
})
