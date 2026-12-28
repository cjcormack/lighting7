// The doors a GO comes through (go-latency plan D5): REST, OSC with replies on, and the desk's pretend
// X-Touch Compact over loopback (`soak.surfacePort`).

import { createSocket } from 'node:dgram'

/** One OSC message with no arguments: the address, then an empty type tag, each padded to four bytes. */
export function oscMessage(address) {
  const pad = (s) => {
    const b = Buffer.from(`${s}\0`, 'utf8')
    return Buffer.concat([b, Buffer.alloc((4 - (b.length % 4)) % 4)])
  }
  return Buffer.concat([pad(address), pad(',')])
}

/** The strings of an OSC message (its address, then any `s` arguments). */
export function oscStrings(buffer) {
  const out = []
  let at = 0
  const read = () => {
    const end = buffer.indexOf(0, at)
    const s = buffer.toString('utf8', at, end)
    at = end + 1
    at += (4 - (at % 4)) % 4
    return s
  }
  const address = read()
  const tags = read()
  out.push(address)
  for (const t of tags.slice(1)) if (t === 's') out.push(read())
  return out
}

/** The name the desk addresses a record by over OSC (`models/slug.kt`). */
export const slugOf = (name) => name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 100)

export class OscDoor {
  static async open(deskPort) {
    const socket = createSocket('udp4')
    await new Promise((resolve) => socket.bind(0, '127.0.0.1', resolve))
    return new OscDoor(socket, deskPort)
  }

  constructor(socket, deskPort) {
    Object.assign(this, { socket, deskPort })
    this.replies = []
    socket.on('message', (msg) => this.replies.push({ at: process.hrtime.bigint(), strings: oscStrings(msg) }))
  }

  send(address) {
    const at = process.hrtime.bigint()
    this.socket.send(oscMessage(address), this.deskPort, '127.0.0.1')
    return at
  }

  close() {
    this.socket.close()
  }
}

/** The pretend X-Touch's harness end: sends MIDI as the surface would and hears what the desk sends back. */
export class SurfaceDoor {
  static async open(deskPort, type) {
    const socket = createSocket('udp4')
    await new Promise((resolve) => socket.bind(0, '127.0.0.1', resolve))
    return new SurfaceDoor(socket, deskPort, type)
  }

  /** `type` is the desk's `ControlSurfaceTypeDto` for the X-Touch, which gives each control's MIDI. */
  constructor(socket, deskPort, type) {
    Object.assign(this, { socket, deskPort })
    this.controls = new Map(type.controls.map((c) => [c.controlId, c]))
    this.banks = type.controls.filter((c) => c.bankId)
    this.heard = []
    socket.on('message', (msg) => this.heard.push({ at: process.hrtime.bigint(), bytes: [...msg] }))
  }

  #send(bytes) {
    const at = process.hrtime.bigint()
    this.socket.send(Buffer.from(bytes), this.deskPort, '127.0.0.1')
    return at
  }

  #control(id) {
    const c = this.controls.get(id)
    if (!c) throw new Error(`The X-Touch has no control ${id}`)
    return c
  }

  /** Switches the surface to a layer, as its own layer button does. */
  layer(bankId) {
    const button = this.banks.find((b) => b.bankId === bankId)
    if (!button) throw new Error(`The X-Touch has no layer ${bankId}`)
    const ch = button.channel ?? 0
    return this.#send(button.programChange != null ? [0xc0 | ch, button.programChange] : [0x90 | ch, button.note, 127])
  }

  press(id) {
    const c = this.#control(id)
    return this.#send([0x90 | (c.channel ?? 0), c.note ?? c.pushNote, 127])
  }

  release(id) {
    const c = this.#control(id)
    return this.#send([0x90 | (c.channel ?? 0), c.note ?? c.pushNote, 0])
  }

  touch(id, on) {
    const c = this.#control(id)
    if (c.touchCc != null) return this.#send([0xb0 | (c.channel ?? 0), c.touchCc, on ? 127 : 0])
    if (c.touchNote != null) return this.#send([0x90 | (c.channel ?? 0), c.touchNote, on ? 127 : 0])
    return null
  }

  move(id, value) {
    const c = this.#control(id)
    return this.#send([0xb0 | (c.channel ?? 0), c.cc, value & 0x7f])
  }

  /** The first message the desk sent back after `after` (ns) for which `match(bytes)` holds, or null after `timeoutMs`. */
  async heardAfter(after, match, timeoutMs = 1000) {
    const deadline = Date.now() + timeoutMs
    while (Date.now() < deadline) {
      const m = this.heard.find((h) => h.at > after && match(h.bytes))
      if (m) return m
      await new Promise((done) => setTimeout(done, 2))
    }
    return null
  }

  close() {
    this.socket.close()
  }
}
