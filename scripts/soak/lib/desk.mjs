// One harness desk: a build's jar started on a data folder copy, signed in, and stopped again. It only
// ever stops the process it started.

import { spawn } from 'node:child_process'
import { createWriteStream, mkdirSync, readFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { createSocket } from 'node:dgram'
import { join } from 'node:path'

const pause = (ms) => new Promise((done) => setTimeout(done, ms))

/** A TCP port free on loopback now; the desk binds it a moment later. */
export async function freeTcpPort() {
  return new Promise((resolve, reject) => {
    const server = createServer()
    server.once('error', reject)
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address()
      server.close(() => resolve(port))
    })
  })
}

/** A UDP port free on loopback now. */
export async function freeUdpPort() {
  return new Promise((resolve, reject) => {
    const socket = createSocket('udp4')
    socket.once('error', reject)
    socket.bind(0, '127.0.0.1', () => {
      const { port } = socket.address()
      socket.close(() => resolve(port))
    })
  })
}

export class Desk {
  constructor({ jar, java, dataDir, httpPort, heap = '2g' }) {
    Object.assign(this, { jar, java, dataDir, httpPort, heap })
    this.base = `http://127.0.0.1:${httpPort}/api/rest`
    this.cookie = null
    this.logPath = join(dataDir, 'desk.log')
  }

  /** Starts the jar with its data folder as the working directory, so the copy's local.conf is the one read. */
  start() {
    const log = createWriteStream(this.logPath)
    this.startedAt = process.hrtime.bigint()
    const tmp = join(this.dataDir, 'tmp')
    mkdirSync(tmp, { recursive: true })
    this.process = spawn(this.java, [`-Xmx${this.heap}`, `-Dlighting7.dataDir=${this.dataDir}`, `-Djava.io.tmpdir=${tmp}`, '-jar', this.jar], {
      cwd: this.dataDir,
      // JGit keeps its own config under XDG_CONFIG_HOME, which is the copy's too.
      env: { ...process.env, XDG_CONFIG_HOME: join(this.dataDir, 'config') },
      stdio: ['ignore', 'pipe', 'pipe'],
    })
    this.process.stdout.pipe(log)
    this.process.stderr.pipe(log)
    this.exited = new Promise((resolve) => this.process.once('exit', (code, signal) => resolve({ code, signal })))
  }

  /** Waits for `GET /status` to say the show is ready; the time from start in ms. */
  async ready(timeoutMs = 600_000) {
    const deadline = Date.now() + timeoutMs
    let running = true
    this.exited.then(() => (running = false))
    while (Date.now() < deadline) {
      if (!running) throw new Error(`The desk exited before it was ready; see ${this.logPath}`)
      try {
        const answer = await fetch(`${this.base}/status`, { signal: AbortSignal.timeout(2000) })
        if (answer.ok && (await answer.json()).ready) return Number(process.hrtime.bigint() - this.startedAt) / 1e6
      } catch {}
      await pause(250)
    }
    throw new Error(`The desk was not ready after ${timeoutMs / 1000} s; see ${this.logPath}`)
  }

  async login(username, password) {
    const answer = await fetch(`${this.base}/auth/login`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ username, password }),
    })
    if (!answer.ok) throw new Error(`Sign-in as ${username} failed: ${answer.status} ${await answer.text()}`)
    this.cookie = answer.headers.getSetCookie().map((c) => c.split(';')[0]).join('; ')
  }

  /** A REST call; the body as JSON, or null. Throws on anything but 2xx unless `allow` lists the status. */
  async api(method, path, body, { allow = [] } = {}) {
    if (this.process?.exitCode != null || this.process?.signalCode) throw new Error(`The desk has exited; see ${this.logPath}`)
    const answer = await fetch(`${this.base}${path}`, {
      method,
      headers: { 'content-type': 'application/json', ...(this.cookie ? { cookie: this.cookie } : {}) },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(120_000),
    })
    const text = await answer.text()
    if (!answer.ok && !allow.includes(answer.status)) throw new Error(`${method} ${path}: ${answer.status} ${text.slice(0, 300)}`)
    return text ? JSON.parse(text) : null
  }

  /** The desk's own recorders (`GET /perf/desk`). */
  perf() {
    return this.api('GET', '/perf/desk')
  }

  /** Quits through the desk's own route, then, if it lingers, signals the process this desk started. */
  async stop() {
    if (!this.process || this.process.exitCode !== null) return
    try {
      await this.api('POST', '/install/quit', { force: true, skipBackup: true })
    } catch {}
    const quit = await Promise.race([this.exited, pause(15_000).then(() => null)])
    if (quit) return
    this.process.kill('SIGTERM')
    if (await Promise.race([this.exited, pause(10_000).then(() => null)])) return
    this.process.kill('SIGKILL')
    await this.exited
  }

  /** Lines of the desk's log at ERROR, and `SQLITE_BUSY` anywhere in it. */
  logProblems() {
    const text = readFileSync(this.logPath, 'utf8')
    const lines = text.split('\n')
    return {
      errors: lines.filter((l) => /\bERROR\b/.test(l)).length,
      sqliteBusy: lines.filter((l) => l.includes('SQLITE_BUSY')).length,
      firstErrors: lines.filter((l) => /\bERROR\b/.test(l)).slice(0, 5),
    }
  }
}
