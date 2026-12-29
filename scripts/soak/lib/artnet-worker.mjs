// The Art-Net receiver, on a thread of its own so a busy main thread never delays a timestamp. It binds
// 127.0.0.1:6454 before the desk starts (the desk's shared socket then falls back to an ephemeral port
// and sends here), and posts each change on a watched channel, and on request each universe's frame
// count and longest gap.

import { createSocket } from 'node:dgram'
import { parentPort, workerData } from 'node:worker_threads'

const ART_DMX = 0x5000
const watched = new Map() // `${universe}:${channel}` → last value (undefined before the first frame)
const frames = new Map() // universe → { count, last, worstGapNs }

const socket = createSocket({ type: 'udp4', reuseAddr: false })
socket.on('error', (e) => parentPort.postMessage({ type: 'error', message: e.message }))
socket.on('message', (msg) => {
  const at = process.hrtime.bigint()
  if (msg.length < 18 || msg.toString('latin1', 0, 7) !== 'Art-Net' || msg.readUInt16LE(8) !== ART_DMX) return
  // Port-Address: SubUni (subnet high nibble, universe low nibble) then Net.
  const subUni = msg[14]
  const universe = `${subUni >> 4}.${subUni & 0x0f}`
  const length = msg.readUInt16BE(16)
  const f = frames.get(universe) ?? { count: 0, last: 0n, worstGapNs: 0n }
  if (f.count > 0 && at - f.last > f.worstGapNs) f.worstGapNs = at - f.last
  f.count++
  f.last = at
  frames.set(universe, f)
  for (const [key, before] of watched) {
    const [u, ch] = key.split(':')
    if (u !== universe) continue
    const c = Number(ch)
    if (c < 1 || c > length) continue
    const value = msg[17 + c]
    if (value !== before) {
      watched.set(key, value)
      if (before !== undefined) parentPort.postMessage({ type: 'change', at, key, value, before })
    }
  }
})

parentPort.on('message', (m) => {
  if (m.type === 'watch') for (const key of m.keys) if (!watched.has(key)) watched.set(key, undefined)
  if (m.type === 'values') parentPort.postMessage({ type: 'values', id: m.id, values: Object.fromEntries(watched) })
  if (m.type === 'frames') {
    const out = {}
    for (const [u, f] of frames) out[u] = { count: f.count, worstGapMs: Number(f.worstGapNs) / 1e6 }
    if (m.reset) for (const f of frames.values()) f.worstGapNs = 0n
    parentPort.postMessage({ type: 'frames', id: m.id, frames: out })
  }
  if (m.type === 'close') socket.close(() => process.exit(0))
})

socket.bind(workerData.port ?? 6454, '127.0.0.1', () => parentPort.postMessage({ type: 'ready' }))
