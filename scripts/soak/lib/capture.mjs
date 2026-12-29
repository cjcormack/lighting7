// The main thread's side of the Art-Net receiver (artnet-worker.mjs): what to watch, the changes seen,
// and a way to wait for the next change on a channel.

import { Worker } from 'node:worker_threads'

export class Capture {
  /** Binds 127.0.0.1:6454 (another port only in tests); throws if something else holds it, since the desk would then send there instead. */
  static async open(port = 6454) {
    const worker = new Worker(new URL('./artnet-worker.mjs', import.meta.url), { workerData: { port } })
    const capture = new Capture(worker)
    await new Promise((resolve, reject) => {
      worker.once('error', reject)
      capture.onReady = resolve
      capture.onError = (m) => reject(new Error(`Art-Net receiver: ${m} (is another program on 127.0.0.1:6454?)`))
    })
    return capture
  }

  constructor(worker) {
    this.worker = worker
    /** Every change seen, `{at (ns, bigint), key, value, before}`, in order. */
    this.changes = []
    this.waiters = []
    this.replies = new Map()
    this.nextId = 1
    worker.on('message', (m) => {
      if (m.type === 'ready') this.onReady?.()
      else if (m.type === 'error') this.onError?.(m.message)
      else if (m.type === 'change') {
        this.changes.push(m)
        for (const w of [...this.waiters]) if (w.key === m.key && m.at > w.after && w.accept(m.value, m.before)) w.resolve(m)
      } else this.replies.get(m.id)?.(m)
    })
  }

  watch(keys) {
    this.worker.postMessage({ type: 'watch', keys })
  }

  async #ask(message) {
    const id = this.nextId++
    return new Promise((resolve) => {
      this.replies.set(id, (m) => {
        this.replies.delete(id)
        resolve(m)
      })
      this.worker.postMessage({ ...message, id })
    })
  }

  /** The last value seen on each watched channel. */
  async values() {
    return (await this.#ask({ type: 'values' })).values
  }

  /** Each universe's frame count and longest gap since the last reset. */
  async frames(reset = false) {
    return (await this.#ask({ type: 'frames', reset })).frames
  }

  /** The first change on `key` after `after` (ns) `accept(value, before)` takes, or null after `timeoutMs`. */
  nextChange(key, after, timeoutMs = 3000, accept = () => true) {
    const seen = this.changes.find((c) => c.key === key && c.at > after && accept(c.value, c.before))
    if (seen) return Promise.resolve(seen)
    return new Promise((resolve) => {
      const waiter = { key, after, accept, resolve: (c) => done(c) }
      const timer = setTimeout(() => done(null), timeoutMs)
      const done = (c) => {
        clearTimeout(timer)
        this.waiters = this.waiters.filter((w) => w !== waiter)
        resolve(c)
      }
      this.waiters.push(waiter)
    })
  }

  /** Drops changes older than `before` (ns), so a soak's list stays bounded. */
  forget(before) {
    this.changes = this.changes.filter((c) => c.at >= before)
  }

  async close() {
    this.worker.postMessage({ type: 'close' })
    await new Promise((resolve) => this.worker.once('exit', resolve))
  }
}

/** Milliseconds between two hrtime readings. */
export const msBetween = (from, to) => Number(to - from) / 1e6
